package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.concurrent.atomic.AtomicInteger

class TrackingRefreshCoordinatorTest {
    @Test
    fun activeOrdersRemainCandidatesEvenWithCompleteHistoricalTracking() {
        val active = order("active", OrderStatus.SHIPPING)
        val targets = TrackingRefreshPolicy.selectTargets(
            listOf(active, order("delivered", OrderStatus.DELIVERED),
                order("canceled", OrderStatus.CANCELED), order("refunded", OrderStatus.REFUNDED),
                order("unpaid", OrderStatus.TO_PAY), order("unshipped", OrderStatus.TO_SHIP),
                order("demo", OrderStatus.SHIPPING).copy(isDemo = true)),
        )
        assertEquals(listOf(active), targets)
    }

    @Test
    fun pickupOrdersAreRefreshedBeforeNewerInTransitOrders() {
        val pickup = order("pickup", OrderStatus.PENDING_PICKUP)
        val shipping = order("shipping", OrderStatus.SHIPPING).copy(createdAt = pickup.createdAt.plusSeconds(60))
        assertEquals(listOf(pickup, shipping), TrackingRefreshPolicy.selectTargets(listOf(shipping, pickup)))
    }

    @Test
    fun missingPickupCodeOnActiveTrackedOrdersNeedsLookup() {
        val missingCode = order("missing-code", OrderStatus.SHIPPING)
        val withCode = missingCode.copy(shipment = missingCode.shipment?.copy(pickupCode = "1234"))
        val delivered = missingCode.copy(status = OrderStatus.DELIVERED)
        val noTrackingNumber = missingCode.copy(shipment = missingCode.shipment?.copy(trackingNo = ""))

        assertTrue(TrackingRefreshPolicy.needsPickupCodeLookup(missingCode))
        assertFalse(TrackingRefreshPolicy.needsPickupCodeLookup(withCode))
        assertFalse(TrackingRefreshPolicy.needsPickupCodeLookup(delivered))
        assertFalse(TrackingRefreshPolicy.needsPickupCodeLookup(noTrackingNumber))
    }

    @Test
    fun requestsRunConcurrentlyWithinDefaultFiveRequestLimit() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = TrackingRequestCoordinator<Int>(scope)
            val active = AtomicInteger()
            val maximum = AtomicInteger()
            val firstFiveStarted = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val queries = (1..8).map { number ->
                async {
                    coordinator.query(number.toString()) {
                        val count = active.incrementAndGet()
                        maximum.updateAndGet { maxOf(it, count) }
                        if (count == 5) firstFiveStarted.complete(Unit)
                        try {
                            release.await()
                            number
                        } finally {
                            active.decrementAndGet()
                        }
                    }
                }
            }
            withTimeout(5_000L) { firstFiveStarted.await() }
            assertEquals(5, maximum.get())
            release.complete(Unit)
            assertEquals((1..8).toList(), queries.awaitAll())
            assertEquals(5, maximum.get())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun simultaneousRequestsForSameWaybillShareOneQuery() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = TrackingRequestCoordinator<Int>(scope)
            val calls = AtomicInteger()
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val first = async {
                coordinator.query("SF1234567890") {
                    calls.incrementAndGet()
                    started.complete(Unit)
                    release.await()
                    42
                }
            }
            started.await()
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.query("SF1234567890") {
                    calls.incrementAndGet()
                    -1
                }
            }
            release.complete(Unit)
            assertEquals(listOf(42, 42), listOf(first, second).awaitAll())
            assertEquals(1, calls.get())
            assertEquals(43, coordinator.query("SF1234567890") { 43 })
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedRequestDoesNotCancelOtherWaybillsOrBlockRetry() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = TrackingRequestCoordinator<Int>(scope)
            val failed = async {
                runCatching { coordinator.query("bad") { error("测试注入：查询失败") } }.isFailure
            }
            val healthy = async { coordinator.query("good") { 7 } }
            assertTrue(failed.await())
            assertEquals(7, healthy.await())
            assertEquals(8, coordinator.query("bad") { 8 })
            assertFalse(healthy.isCancelled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cancellingOneWaiterDoesNotCancelSharedQuery() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val coordinator = TrackingRequestCoordinator<Int>(scope)
            val started = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.query("shared") {
                    started.complete(Unit)
                    release.await()
                    9
                }
            }
            started.await()
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                coordinator.query("shared") { -1 }
            }
            first.cancel()
            yield()
            assertFalse(second.isCancelled)
            release.complete(Unit)
            assertEquals(9, second.await())
        } finally {
            scope.cancel()
        }
    }

    private fun order(id: String, status: OrderStatus) = Order(
        id = id,
        platform = ShoppingPlatform.TAOBAO,
        title = "测试商品",
        items = listOf(OrderItem("测试商品", imageUrl = "https://example.com/item.png")),
        totalAmountFen = 100,
        status = status,
        createdAt = Instant.parse("2026-11-01T00:00:00Z"),
        shippingAddress = "测试收货地址",
        shipment = Shipment(
            "顺丰速运", "SF1234567890", status.label,
            events = listOf(ShipmentEvent("包裹已发出", occurredAt = Instant.parse("2026-11-01T01:00:00Z"))),
        ),
    )
}
