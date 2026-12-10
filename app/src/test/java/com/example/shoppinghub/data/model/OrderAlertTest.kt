package com.example.shoppinghub.data.model

import com.example.shoppinghub.widget.PickupWidgetItem
import com.example.shoppinghub.widget.buildPickupWidgetSnapshot
import com.example.shoppinghub.widget.mapItemsToBentoSlots
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OrderAlertTest {

    private val now = Instant.parse("2026-12-10T12:00:00Z")

    private fun order(
        id: String,
        status: OrderStatus,
        createdHoursAgo: Long,
        lastEventHoursAgo: Long? = null,
        pickupCode: String? = null,
        pickupStation: String? = null,
        isDemo: Boolean = false,
        title: String = "测试商品-$id",
    ): Order {
        val events = lastEventHoursAgo?.let {
            listOf(ShipmentEvent("轨迹更新", "上海", now.minus(it, ChronoUnit.HOURS)))
        } ?: emptyList()
        val shipment = if (lastEventHoursAgo != null || pickupCode != null || pickupStation != null) {
            Shipment(
                company = "顺丰速运",
                trackingNo = "SF$id",
                state = status.label,
                events = events,
                pickupCode = pickupCode,
                pickupStation = pickupStation,
            )
        } else {
            null
        }
        return Order(
            id = id,
            platform = ShoppingPlatform.JD,
            title = title,
            items = listOf(OrderItem(title)),
            totalAmountFen = 9900L,
            status = status,
            createdAt = now.minus(createdHoursAgo, ChronoUnit.HOURS),
            shipment = shipment,
            isDemo = isDemo,
        )
    }

    @Test
    fun detectOrderAlerts_pickupOverdueThresholds() {
        val o23 = order("P23", OrderStatus.PENDING_PICKUP, createdHoursAgo = 30, lastEventHoursAgo = 23, pickupCode = "1-2-3")
        val o24 = order("P24", OrderStatus.PENDING_PICKUP, createdHoursAgo = 40, lastEventHoursAgo = 24, pickupCode = "2-3-4")
        val o48 = order("P48", OrderStatus.SHIPPING, createdHoursAgo = 60, lastEventHoursAgo = 48, pickupCode = "3-4-5")

        val alerts = detectOrderAlerts(listOf(o23, o24, o48), now)
        assertEquals(2, alerts.size)
        assertEquals("P48", alerts[0].order.id)
        assertEquals(OrderAlertType.PICKUP_OVERDUE, alerts[0].type)
        assertEquals(OrderAlertSeverity.URGENT, alerts[0].severity)
        assertEquals("超期2天", alerts[0].badgeText)

        assertEquals("P24", alerts[1].order.id)
        assertEquals(OrderAlertType.PICKUP_OVERDUE, alerts[1].type)
        assertEquals(OrderAlertSeverity.WARNING, alerts[1].severity)
        assertEquals("待取24h", alerts[1].badgeText)
    }

    @Test
    fun detectOrderAlerts_shippingStalledThresholds() {
        val o71 = order("S71", OrderStatus.SHIPPING, createdHoursAgo = 100, lastEventHoursAgo = 71)
        val o72 = order("S72", OrderStatus.SHIPPING, createdHoursAgo = 100, lastEventHoursAgo = 72)
        val o120 = order("S120", OrderStatus.SHIPPING, createdHoursAgo = 140, lastEventHoursAgo = 120)

        val alerts = detectOrderAlerts(listOf(o71, o72, o120), now)
        assertEquals(2, alerts.size)
        assertEquals("S120", alerts[0].order.id)
        assertEquals(OrderAlertType.SHIPPING_STALLED, alerts[0].type)
        assertEquals(OrderAlertSeverity.URGENT, alerts[0].severity)
        assertEquals("滞留5天", alerts[0].badgeText)

        assertEquals("S72", alerts[1].order.id)
        assertEquals(OrderAlertType.SHIPPING_STALLED, alerts[1].type)
        assertEquals(OrderAlertSeverity.WARNING, alerts[1].severity)
        assertEquals("滞留3天", alerts[1].badgeText)
    }

    @Test
    fun detectOrderAlerts_shipmentDelayedThresholds() {
        val o71 = order("D71", OrderStatus.TO_SHIP, createdHoursAgo = 71)
        val o72 = order("D72", OrderStatus.TO_SHIP, createdHoursAgo = 72)
        val o120 = order("D120", OrderStatus.TO_SHIP, createdHoursAgo = 120)

        val alerts = detectOrderAlerts(listOf(o71, o72, o120), now)
        assertEquals(2, alerts.size)
        assertEquals("D120", alerts[0].order.id)
        assertEquals(OrderAlertType.SHIPMENT_DELAYED, alerts[0].type)
        assertEquals(OrderAlertSeverity.URGENT, alerts[0].severity)
        assertEquals("未发5天", alerts[0].badgeText)

        assertEquals("D72", alerts[1].order.id)
        assertEquals(OrderAlertType.SHIPMENT_DELAYED, alerts[1].type)
        assertEquals(OrderAlertSeverity.WARNING, alerts[1].severity)
        assertEquals("未发3天", alerts[1].badgeText)
    }

    @Test
    fun detectOrderAlerts_excludesTerminalAndDemoOrders() {
        val orders = listOf(
            order("T1", OrderStatus.DELIVERED, createdHoursAgo = 200, lastEventHoursAgo = 150),
            order("T2", OrderStatus.REFUNDED, createdHoursAgo = 200),
            order("T3", OrderStatus.CANCELED, createdHoursAgo = 200),
            order("DEMO1", OrderStatus.PENDING_PICKUP, createdHoursAgo = 200, lastEventHoursAgo = 100, pickupCode = "9-9-9", isDemo = true),
        )
        assertTrue(detectOrderAlerts(orders, now).isEmpty())
    }

    @Test
    fun detectOrderAlerts_sortsBySeverityTypeAndDuration() {
        val orders = listOf(
            order("W_DELAY", OrderStatus.TO_SHIP, createdHoursAgo = 90),
            order("W_STALL", OrderStatus.SHIPPING, createdHoursAgo = 100, lastEventHoursAgo = 80),
            order("W_PICK", OrderStatus.PENDING_PICKUP, createdHoursAgo = 40, lastEventHoursAgo = 30, pickupCode = "1-1-1"),
            order("U_DELAY", OrderStatus.TO_SHIP, createdHoursAgo = 130),
            order("U_STALL", OrderStatus.SHIPPING, createdHoursAgo = 150, lastEventHoursAgo = 140),
            order("U_PICK_SHORT", OrderStatus.PENDING_PICKUP, createdHoursAgo = 60, lastEventHoursAgo = 50, pickupCode = "2-2-2"),
            order("U_PICK_LONG", OrderStatus.PENDING_PICKUP, createdHoursAgo = 90, lastEventHoursAgo = 72, pickupCode = "3-3-3"),
        )
        val ids = detectOrderAlerts(orders, now).map { it.order.id }
        assertEquals(
            listOf("U_PICK_LONG", "U_PICK_SHORT", "U_STALL", "U_DELAY", "W_PICK", "W_STALL", "W_DELAY"),
            ids,
        )
    }

    @Test
    fun buildPickupWidgetSnapshot_filtersDemoPrioritizesCodeAndCapsAtThree() {
        val orders = listOf(
            order("DEMO", OrderStatus.PENDING_PICKUP, createdHoursAgo = 1, lastEventHoursAgo = 1, pickupCode = "0-0-0", isDemo = true),
            order("NO_CODE", OrderStatus.PENDING_PICKUP, createdHoursAgo = 2, lastEventHoursAgo = 2, pickupStation = "菜鸟驿站"),
            order("CODE_OLD", OrderStatus.PENDING_PICKUP, createdHoursAgo = 60, lastEventHoursAgo = 50, pickupCode = "11-2-3", pickupStation = "丰巢"),
            order("CODE_MID", OrderStatus.PENDING_PICKUP, createdHoursAgo = 30, lastEventHoursAgo = 25, pickupCode = "22-3-4", pickupStation = "菜鸟A区"),
            order("CODE_NEW", OrderStatus.SHIPPING, createdHoursAgo = 5, lastEventHoursAgo = 2, pickupCode = "33-4-5", pickupStation = "菜鸟B区"),
        )
        val snapshot = buildPickupWidgetSnapshot(orders, now, maxItems = 3)
        assertEquals(4, snapshot.pendingCount)
        assertEquals(2, snapshot.overdueCount)
        assertEquals(listOf("CODE_NEW", "CODE_MID", "CODE_OLD"), snapshot.items.map { it.orderId })
        assertEquals("33-4-5", snapshot.items.first().pickupCode)
        assertEquals("菜鸟B区", snapshot.items.first().station)
    }

    @Test
    fun buildPickupWidgetSnapshot_emptyWhenOnlyDemoOrNoPending() {
        val orders = listOf(
            order("DEMO", OrderStatus.PENDING_PICKUP, createdHoursAgo = 5, pickupCode = "1-2-3", isDemo = true),
            order("SHIP", OrderStatus.SHIPPING, createdHoursAgo = 5),
        )
        val snapshot = buildPickupWidgetSnapshot(orders, now)
        assertEquals(0, snapshot.pendingCount)
        assertEquals(0, snapshot.overdueCount)
        assertEquals(0, snapshot.pageIndex)
        assertEquals(1, snapshot.totalPages)
        assertTrue(snapshot.items.isEmpty())
    }

    @Test
    fun buildPickupWidgetSnapshot_paginatesFourPerPageAndClampsOutOfRange() {
        val orders = (1..6).map { i ->
            order("P$i", OrderStatus.PENDING_PICKUP, createdHoursAgo = i.toLong(), lastEventHoursAgo = i.toLong(), pickupCode = "10-$i")
        }
        val page0 = buildPickupWidgetSnapshot(orders, now, maxItems = 4, pageIndex = 0)
        assertEquals(6, page0.pendingCount)
        assertEquals(0, page0.pageIndex)
        assertEquals(2, page0.totalPages)
        assertEquals(listOf("P1", "P2", "P3", "P4"), page0.items.map { it.orderId })

        val page1 = buildPickupWidgetSnapshot(orders, now, maxItems = 4, pageIndex = 1)
        assertEquals(1, page1.pageIndex)
        assertEquals(2, page1.totalPages)
        assertEquals(listOf("P5", "P6"), page1.items.map { it.orderId })

        val clampedHigh = buildPickupWidgetSnapshot(orders, now, maxItems = 4, pageIndex = 99)
        assertEquals(1, clampedHigh.pageIndex)
        assertEquals(listOf("P5", "P6"), clampedHigh.items.map { it.orderId })

        val clampedLow = buildPickupWidgetSnapshot(orders, now, maxItems = 4, pageIndex = -3)
        assertEquals(0, clampedLow.pageIndex)
        assertEquals(4, clampedLow.items.size)
    }

    @Test
    fun mapItemsToBentoSlots_fillsFullSquareForOneTwoThreeAndFourItems() {
        val items = (1..4).map { PickupWidgetItem("O$it", "C$it", "驿站$it", "商品$it", "京东") }
        assertEquals(listOf(null, null, null, null), mapItemsToBentoSlots(emptyList()))
        assertEquals(listOf(items[0], null, null, null), mapItemsToBentoSlots(items.take(1)))
        assertEquals(listOf(items[0], null, items[1], null), mapItemsToBentoSlots(items.take(2)))
        assertEquals(listOf(items[0], null, items[1], items[2]), mapItemsToBentoSlots(items.take(3)))
        assertEquals(listOf(items[0], items[1], items[2], items[3]), mapItemsToBentoSlots(items))
    }
}
