package com.example.shoppinghub.data.repository

import com.example.shoppinghub.data.capture.CapturedCheckoutOrder
import com.example.shoppinghub.data.capture.CheckoutCaptureEngine
import com.example.shoppinghub.data.integration.PlatformSnapshotEvidence
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.tracking.CapturedParcel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class LocalOrderRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun zhaiYaoTongBuBaoLiuMingXiHeWanZhengDiZhi() {
        var cunChu = emptyList<Order>()
        val cangKu = LocalOrderRepository(File(tempFolder.root, "zhaiyao.json"), asyncPreload = false,
            readOrdersOverride = { cunChu }, writeOrdersOverride = { cunChu = it })
        val tou = "platform,orderId,title,quantity,amount,status,createdAt,shippingAddress\n"
        val hang = "JD,JD123456,无线耳机,1,59.90,运输中,2026-12-12,"
        val diZhi = "浙江省杭州市西湖区文三路100号"
        cangKu.importCsv(tou + hang + "浙江省杭州市西湖区", fromWebSync = true)
        cangKu.importCsv(tou + hang + diZhi, fromWebSync = true)
        val dingDan = cangKu.snapshotOrders().single()
        assertEquals(diZhi, dingDan.shippingAddress)
        val mingXi = listOf(OrderItem("无线耳机", quantity = 2), OrderItem("充电线", quantity = 3))
        cangKu.saveOrder(dingDan.copy(items = mingXi))
        cangKu.importCsv(tou + hang + "浙江省杭州市西湖区****", fromWebSync = true)
        val jieGuo = cangKu.snapshotOrders().single()
        assertEquals(diZhi, jieGuo.shippingAddress)
        assertEquals(mingXi, jieGuo.items)
    }

    @Test
    fun doesNotPersistRefundedOrCanceledRowsFromCsvImport() = runBlocking {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "terminal_import.json"),
            asyncPreload = false,
            readOrdersOverride = { persisted },
            writeOrdersOverride = { persisted = it },
        )
        val csv = """platform,orderId,title,amount,status,createdAt
京东,JD-REFUND,无线鼠标,99.00,已退款,2026-12-01
京东,JD-CANCEL,手机支架,29.00,已取消,2026-12-01
京东,JD-ACTIVE,键盘腕托,39.00,运输中,2026-12-01
"""

        val result = repository.importCsv(csv)

        assertEquals(listOf("ORDER-JD-JD-ACTIVE"), result.orders.map { it.id })
        assertEquals(listOf("ORDER-JD-JD-ACTIVE"), repository.snapshotOrders().map { it.id })
        assertEquals(2, result.skippedRows)
    }

    @Test
    fun screenshotSaveRejectsNewRefundedOrCanceledOrdersButUpdatesExistingOrders() {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "screenshot_terminal.json"),
            asyncPreload = false,
            readOrdersOverride = { persisted },
            writeOrdersOverride = { persisted = it },
        )
        val refunded = detailSyncOrder("SCREENSHOT-REFUND", OrderStatus.REFUNDED).copy(
            id = "ORDER-PDD-SCREENSHOT-REFUND",
        )
        val canceled = detailSyncOrder("SCREENSHOT-CANCEL", OrderStatus.CANCELED).copy(
            id = "ORDER-PDD-SCREENSHOT-CANCEL",
        )

        assertEquals(false, repository.saveOrder(refunded))
        assertEquals(false, repository.saveOrder(canceled))
        assertEquals(emptyList<Order>(), repository.snapshotOrders())
        assertEquals(emptyList<Order>(), persisted)

        val existing = detailSyncOrder("SCREENSHOT-EXISTING")
        assertEquals(true, repository.saveOrder(existing))
        assertEquals(true, repository.saveOrder(existing.copy(status = OrderStatus.REFUNDED)))
        assertEquals(OrderStatus.REFUNDED, repository.findOrderById(existing.id)?.status)
    }

    @Test
    fun accessibilityCaptureRejectsNewTerminalOrdersAndUpdatesMatchingExistingOrder() {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "accessibility_terminal.json"),
            asyncPreload = false,
            readOrdersOverride = { persisted },
            writeOrdersOverride = { persisted = it },
        )
        val engine = CheckoutCaptureEngine(
            Clock.fixed(Instant.parse("2026-12-05T08:00:00Z"), ZoneOffset.UTC),
        )
        val capturedOrders = listOf(
            "JDREFUND123456" to ("已退款" to OrderStatus.REFUNDED),
            "JDCANCEL123456" to ("交易关闭" to OrderStatus.CANCELED),
        ).map { (number, status) ->
            val captured = engine.onScreenContent(
                packageName = "com.jingdong.app.mall",
                className = "com.jd.order.OrderDetailActivity",
                rawLines = listOf(
                    "京东订单详情",
                    "订单编号：$number",
                    "商品名称：无线鼠标",
                    "实付款：¥99.00",
                    status.first,
                ),
            )
            assertEquals(status.second, captured?.status)
            requireNotNull(captured)
        }

        capturedOrders.forEach { captured ->
            val (_, newlyCreated) = repository.upsertCapturedOrderWithMeta(captured)
            assertEquals(false, newlyCreated)
        }
        assertEquals(emptyList<Order>(), repository.snapshotOrders())
        assertEquals(emptyList<Order>(), persisted)

        val refunded = capturedOrders.first()
        val existing = Order(
            id = "ORDER-JD-${refunded.orderNumber}",
            platform = ShoppingPlatform.JD,
            title = "无线鼠标",
            items = listOf(OrderItem("无线鼠标")),
            totalAmountFen = 9900L,
            status = OrderStatus.TO_SHIP,
            createdAt = Instant.parse("2026-12-05T07:00:00Z"),
        )
        repository.saveOrder(existing)
        val (_, newlyCreated) = repository.upsertCapturedOrderWithMeta(refunded)

        assertEquals(false, newlyCreated)
        assertEquals(OrderStatus.REFUNDED, repository.findOrderById(existing.id)?.status)
        assertEquals(listOf(OrderStatus.REFUNDED), repository.snapshotOrders().map { it.status })
    }

    @Test
    fun updatesExistingOrderToRefundedWithoutAddingItAsANewImport() = runBlocking {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "terminal_transition.json"),
            asyncPreload = false,
            readOrdersOverride = { persisted },
            writeOrdersOverride = { persisted = it },
        )
        val activeCsv = """platform,orderId,title,amount,status,createdAt
京东,JD-REFUND-TRANSITION,无线鼠标,99.00,运输中,2026-12-01
"""
        val refundedCsv = """platform,orderId,title,amount,status,createdAt
京东,JD-REFUND-TRANSITION,无线鼠标,99.00,已退款,2026-12-01
"""
        val existing = repository.importCsv(activeCsv).orders.single()

        val terminalResult = repository.importCsv(refundedCsv)
        val stored = repository.observeOrders().first().single()

        assertEquals(emptyList<Order>(), terminalResult.orders)
        assertEquals(1, terminalResult.updatedCount)
        assertEquals(existing.id, stored.id)
        assertEquals(OrderStatus.REFUNDED, stored.status)
    }

    @Test
    fun completeAccountSnapshotRemovesOnlyItsPreviouslySyncedOrders() = runBlocking {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "reconcile.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
        )
        fun csv(number: String) = "platform,orderId,title,amount,status,createdAt\nTAOBAO,$number,测试商品,39.90,运输中,2026-11-28T08:00:00Z\n"
        repository.importCsv(csv("SYNC0001"), fromWebSync = true, syncAccountKey = "account-a")
        repository.importCsv(csv("SYNC0002"), fromWebSync = true, syncAccountKey = "account-b")
        repository.importCsv(csv("CSV00001"))

        val removed = repository.reconcilePlatformSnapshot(
            ShoppingPlatform.TAOBAO, emptySet(),
            PlatformSnapshotEvidence("account-a", authenticated = true, allOrdersScope = true, reachedEnd = true),
        )

        assertEquals(1, removed)
        assertEquals(setOf("SYNC0002", "CSV00001"), repository.snapshotOrders().map { it.displayOrderNumber() }.toSet())
    }

    @Test
    fun editingSyncedOrderKeepsAccountOwnershipWhileManualAndUnknownOrdersStayLocal() {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "edited_source.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
        )
        fun csv(number: String) = "platform,orderId,title,amount,status,createdAt\nTAOBAO,$number,测试商品,39.90,运输中,2026-11-28T08:00:00Z\n"
        repository.importCsv(csv("SYNC0001"), fromWebSync = true, syncAccountKey = "account-a")
        repository.importCsv(csv("LEGACY01"), fromWebSync = true)
        val synced = repository.snapshotOrders().first { it.displayOrderNumber() == "SYNC0001" }
        val legacy = repository.snapshotOrders().first { it.displayOrderNumber() == "LEGACY01" }
        repository.saveOrder(synced.copy(title = "已编辑的平台商品"))
        repository.saveOrder(legacy.copy(title = "已编辑的未知来源商品"))
        repository.saveOrder(synced.copy(id = "ORDER-TAOBAO-MANUAL01", title = "手动新增商品"))
        val full = PlatformSnapshotEvidence("account-a", authenticated = true, allOrdersScope = true, reachedEnd = true)

        assertEquals(0, repository.reconcilePlatformSnapshot(ShoppingPlatform.TAOBAO, setOf("SYNC0001", "LEGACY01"), full))
        assertEquals(1, repository.reconcilePlatformSnapshot(ShoppingPlatform.TAOBAO, emptySet(), full))
        assertEquals(setOf("LEGACY01", "MANUAL01"), repository.snapshotOrders().map { it.displayOrderNumber() }.toSet())
    }

    @Test
    fun partialOrUntrustedSnapshotsNeverDeleteOrders() {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "partial.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
        )
        repository.importCsv(
            "platform,orderId,title,amount,status,createdAt\nTAOBAO,SYNC0001,测试商品,39.90,运输中,2026-11-28T08:00:00Z\n",
            fromWebSync = true, syncAccountKey = "account-a",
        )
        val full = PlatformSnapshotEvidence("account-a", authenticated = true, allOrdersScope = true, reachedEnd = true)
        listOf(
            full.copy(authenticated = false), full.copy(allOrdersScope = false),
            full.copy(reachedEnd = false), full.copy(truncated = true),
            full.copy(parseFailed = true), full.copy(accountKey = ""),
        ).forEach { evidence ->
            assertEquals(0, repository.reconcilePlatformSnapshot(ShoppingPlatform.TAOBAO, emptySet(), evidence))
            assertEquals(1, repository.snapshotOrders().size)
        }
    }

    @Test
    fun snapshotReclaimsVisibleLegacyOrdersButPreservesUnidentifiedAndLocalOrders() {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "legacy.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
        )
        fun csv(number: String) = "platform,orderId,title,amount,status,createdAt\nTAOBAO,$number,测试商品,39.90,运输中,2026-11-28T08:00:00Z\n"
        repository.importCsv(csv("LEGACY01"), fromWebSync = true)
        repository.importCsv(csv("LOCAL001"))
        val full = PlatformSnapshotEvidence("account-a", authenticated = true, allOrdersScope = true, reachedEnd = true)
        assertEquals(0, repository.reconcilePlatformSnapshot(ShoppingPlatform.TAOBAO, setOf("LEGACY01", "LOCAL001"), full))
        assertEquals(1, repository.reconcilePlatformSnapshot(ShoppingPlatform.TAOBAO, emptySet(), full))
        assertEquals("LOCAL001", repository.snapshotOrders().single().displayOrderNumber())
    }

    @Test
    fun deletedPlatformOrderDoesNotReturnThroughAnOldParcelNotification() {
        var persisted = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "deleted_notification.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
        )
        repository.importCsv(
            "platform,orderId,title,amount,status,createdAt,carrier,trackingNo\nTAOBAO,SYNC0001,测试商品,39.90,运输中,2026-11-28T08:00:00Z,中通快递,789012345678\n",
            fromWebSync = true, syncAccountKey = "account-a",
        )
        repository.reconcilePlatformSnapshot(
            ShoppingPlatform.TAOBAO, emptySet(),
            PlatformSnapshotEvidence("account-a", authenticated = true, allOrdersScope = true, reachedEnd = true),
        )
        repository.upsertCapturedParcel(CapturedParcel(
            platform = ShoppingPlatform.TAOBAO, title = "旧包裹通知", carrier = "中通快递",
            trackingNo = "789012345678", pickupCode = "2-1-1234", pickupStation = "菜鸟驿站",
            status = OrderStatus.PENDING_PICKUP, eventDescription = "包裹已到菜鸟驿站，取件码2-1-1234", dedupeKey = "789012345678",
        ))
        assertEquals(emptyList<Order>(), repository.snapshotOrders())
    }

    @Test
    fun latestStationEventCorrectsPlatformSignedStatusAndManualPickupDoesNotRegress() {
        val original = detailSyncOrder("PROXY-SIGNED", status = OrderStatus.DELIVERED)
        var persisted = listOf(original)
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "proxy_signed.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
        )
        val stationEvent = ShipmentEvent(
            "包裹由菜鸟驿站代收，取件码2-1-1234，请及时领取", occurredAt = Instant.parse("2026-11-30T04:00:00Z"),
        )
        repository.applyDetailPatches(ShoppingPlatform.PDD, listOf(OrderDetailPatch(
            original.displayOrderNumber(), events = listOf(stationEvent), pickupCode = "2-1-1234",
        )))
        assertEquals(OrderStatus.PENDING_PICKUP, repository.snapshotOrders().single().status)
        repository.updateOrderStatus(original.id, OrderStatus.DELIVERED)
        repository.applyDetailPatches(ShoppingPlatform.PDD, listOf(OrderDetailPatch(
            original.displayOrderNumber(), events = listOf(stationEvent), pickupCode = "2-1-1234",
        )))
        val signed = repository.snapshotOrders().single()
        assertEquals(OrderStatus.DELIVERED, signed.status)
        assertNull(signed.shipment?.pickupCode)
        assertEquals(OrderStatus.DELIVERED, LocalOrderRepository(
            storageFile = File(tempFolder.root, "proxy_signed_reloaded.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = {},
        ).snapshotOrders().single().status)
    }

    @Test
    fun delayedStationNotificationDoesNotUndoManualPickupAfterReload() {
        listOf(null, "已取件签收", "状态更新为已签收").forEachIndexed { index, confirmation ->
            val original = detailSyncOrder("MANUAL-PICKUP-$index", status = OrderStatus.PENDING_PICKUP)
            var persisted = listOf(original)
            val repository = LocalOrderRepository(
                storageFile = File(tempFolder.root, "manual_pickup_$index.json"), asyncPreload = false,
                readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
            )
            repository.updateOrderStatus(original.id, OrderStatus.DELIVERED, eventDescription = confirmation)

            val result = repository.upsertCapturedParcel(CapturedParcel(
                platform = ShoppingPlatform.PDD, title = "测试商品", carrier = "顺丰速运",
                trackingNo = "SF1234567890", pickupCode = "2-1-1234", pickupStation = "科技路菜鸟驿站",
                status = OrderStatus.PENDING_PICKUP,
                eventDescription = "您的包裹仍在科技路菜鸟驿站，取件码2-1-1234，请及时领取",
                dedupeKey = "delayed-station-$index",
            ))

            assertEquals(OrderStatus.DELIVERED, result.status)
            assertNull(result.shipment?.pickupCode)
            val reloaded = LocalOrderRepository(
                storageFile = File(tempFolder.root, "manual_pickup_reloaded_$index.json"), asyncPreload = false,
                readOrdersOverride = { persisted }, writeOrdersOverride = {},
            ).snapshotOrders().single()
            assertEquals(OrderStatus.DELIVERED, reloaded.status)
            assertNull(reloaded.shipment?.pickupCode)
        }
    }

    @Test
    fun stationNotificationStillCorrectsPlatformSignedStatusWithoutManualPickup() {
        val original = detailSyncOrder("PLATFORM-SIGNED", status = OrderStatus.DELIVERED)
        var persisted = listOf(original)
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "platform_signed_notification.json"), asyncPreload = false,
            readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
        )

        val result = repository.upsertCapturedParcel(CapturedParcel(
            platform = ShoppingPlatform.PDD, title = "测试商品", carrier = "顺丰速运",
            trackingNo = "SF1234567890", pickupCode = "2-1-1234", pickupStation = "科技路菜鸟驿站",
            status = OrderStatus.PENDING_PICKUP, eventDescription = "包裹由菜鸟驿站代收，取件码2-1-1234",
            dedupeKey = "platform-signed-station",
        ))

        assertEquals(OrderStatus.PENDING_PICKUP, result.status)
        assertEquals("2-1-1234", result.shipment?.pickupCode)
    }

    @Test
    fun manuallyChangingPendingPickupToShippingClearsCodeAcrossReloads() {
        listOf(null, "状态更新为运输中").forEachIndexed { index, description ->
            val base = detailSyncOrder("MANUAL-SHIPPING-$index", status = OrderStatus.PENDING_PICKUP)
            val original = base.copy(shipment = base.shipment!!.copy(
                pickupCode = "2-1-1234",
                events = listOf(ShipmentEvent(
                    "包裹已到菜鸟驿站，取件码2-1-1234", occurredAt = Instant.parse("2026-11-30T04:00:00Z"),
                )),
            ))
            var persisted = listOf(original)
            fun repository(name: String) = LocalOrderRepository(
                storageFile = File(tempFolder.root, "manual_shipping_${index}_$name.json"), asyncPreload = false,
                readOrdersOverride = { persisted }, writeOrdersOverride = { persisted = it },
            )
            val initialRepository = repository("initial")
            initialRepository.updateOrderStatus(original.id, OrderStatus.SHIPPING, eventDescription = description)
            assertEquals(OrderStatus.SHIPPING, initialRepository.snapshotOrders().single().status)
            assertNull(initialRepository.snapshotOrders().single().shipment?.pickupCode)

            repeat(2) { reload ->
                val reloaded = repository("reload_$reload").snapshotOrders().single()
                assertEquals(OrderStatus.SHIPPING, reloaded.status)
                assertNull(reloaded.shipment?.pickupCode)
            }

            val newArrival = repository("new_arrival").upsertCapturedParcel(CapturedParcel(
                platform = ShoppingPlatform.PDD, title = "测试商品", carrier = "顺丰速运",
                trackingNo = "SF1234567890", pickupCode = "2-1-5678", pickupStation = "科技路菜鸟驿站",
                status = OrderStatus.PENDING_PICKUP, eventDescription = "包裹重新到达菜鸟驿站，取件码2-1-5678",
                dedupeKey = "new-arrival-$index",
            ))
            assertEquals(OrderStatus.PENDING_PICKUP, newArrival.status)
            assertEquals("2-1-5678", newArrival.shipment?.pickupCode)
        }
    }

    @Test
    fun mergesTemporaryNotificationParcelIntoOfficialOrderAndPreservesDeliveredAndVariant() = runBlocking {
        val storageFile = File(tempFolder.root, "orders_v1.json")
        var persistedOrders = emptyList<com.example.shoppinghub.data.model.Order>()
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            seedDemoOrders = { emptyList() },
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )

        repository.upsertCapturedParcel(
            CapturedParcel(
                platform = ShoppingPlatform.TAOBAO,
                title = "淘宝包裹（菜鸟驿站）",
                carrier = "顺丰速运",
                trackingNo = "SF9988776655",
                pickupCode = "8-2-1024",
                pickupStation = "菜鸟驿站",
                status = OrderStatus.SHIPPING,
                eventDescription = "包裹已入库，取件码 8-2-1024",
                dedupeKey = "SF9988776655",
            ),
        )

        val initialCsv = """platform,orderId,title,variant,quantity,imageUrl,amount,status,createdAt,carrier,trackingNo,shippingAddress,event,location,eventAt
TAOBAO,TB-2026001,机械键盘,茶轴 87键,1,,299.00,运输中,2026-11-27T08:00:00Z,顺丰速运,SF9988776655,,,
"""
        repository.importCsv(initialCsv, fromWebSync = true)

        val afterMerge = repository.observeOrders().first()
        assertEquals(1, afterMerge.size)
        val mergedOrder = afterMerge.single()
        assertEquals("ORDER-TAOBAO-TB-2026001", mergedOrder.id)
        assertEquals("8-2-1024", mergedOrder.shipment?.pickupCode)
        assertEquals("菜鸟驿站", mergedOrder.shipment?.pickupStation)
        assertEquals("茶轴 87键", mergedOrder.items.single().variant)

        repository.updateOrderStatus(mergedOrder.id, OrderStatus.DELIVERED, eventDescription = "已取件签收")

        val laterWebCsv = """platform,orderId,title,variant,quantity,imageUrl,amount,status,createdAt,carrier,trackingNo,shippingAddress,event,location,eventAt
TAOBAO,TB-2026001,机械键盘,,1,,299.00,运输中,2026-11-28T08:00:00Z,顺丰速运,SF9988776655,,,
"""
        repository.importCsv(laterWebCsv, fromWebSync = true)

        val finalOrder = repository.observeOrders().first().single()
        assertEquals(OrderStatus.DELIVERED, finalOrder.status)
        assertNull(finalOrder.shipment?.pickupCode)
        assertEquals(Instant.parse("2026-11-27T08:00:00Z"), finalOrder.createdAt)
        assertEquals("茶轴 87键", finalOrder.items.single().variant)
    }

    @Test
    fun upgradesAutoCapturedCheckoutOrderWithDetailOrderNumberAndShipmentNotification() = runBlocking {
        val storageFile = File(tempFolder.root, "orders_auto.json")
        var persistedOrders = emptyList<com.example.shoppinghub.data.model.Order>()
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            seedDemoOrders = { emptyList() },
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )

        val t0 = Instant.parse("2026-11-28T10:00:00Z")
        repository.upsertCapturedOrder(
            CapturedCheckoutOrder(
                platform = ShoppingPlatform.PDD,
                orderNumber = null,
                transactionId = "TX42000111",
                title = "降噪蓝牙耳机",
                items = listOf(OrderItem("降噪蓝牙耳机", variant = "黑色标配", quantity = 1)),
                totalAmountFen = 19900L,
                status = OrderStatus.TO_SHIP,
                createdAt = t0,
                shippingAddress = "浙江省杭州市西湖区文三路100号",
                dedupeKey = "TX42000111",
            ),
        )

        val afterCheckout = repository.observeOrders().first()
        assertEquals(1, afterCheckout.size)
        assertEquals("TX42000111", afterCheckout.single().displayOrderNumber())

        // 订单详情页补齐正式订单号，应自动合并取代临时 AUTO 单并保留收货地址
        repository.upsertCapturedOrder(
            CapturedCheckoutOrder(
                platform = ShoppingPlatform.PDD,
                orderNumber = "PDD261128889900",
                title = "降噪蓝牙耳机",
                items = listOf(OrderItem("降噪蓝牙耳机", variant = null, quantity = 1)),
                totalAmountFen = 19900L,
                status = OrderStatus.TO_SHIP,
                createdAt = t0.plusSeconds(30),
                dedupeKey = "PDD261128889900",
            ),
        )

        val afterUpgrade = repository.observeOrders().first()
        assertEquals(1, afterUpgrade.size)
        val upgraded = afterUpgrade.single()
        assertEquals("ORDER-PDD-PDD261128889900", upgraded.id)
        assertEquals("黑色标配", upgraded.items.single().variant)
        assertEquals("浙江省杭州市西湖区文三路100号", upgraded.shippingAddress)

        // 收到平台发货通知时，匹配待发货商品标题并合并运单号与状态
        repository.upsertCapturedParcel(
            CapturedParcel(
                platform = ShoppingPlatform.PDD,
                title = "降噪蓝牙耳机",
                carrier = "顺丰速运",
                trackingNo = "SF1234567890",
                pickupCode = null,
                pickupStation = null,
                status = OrderStatus.SHIPPING,
                eventDescription = "您的降噪蓝牙耳机已发货，运单号 SF1234567890",
                dedupeKey = "SF1234567890",
            ),
        )

        val afterShipment = repository.observeOrders().first()
        assertEquals(1, afterShipment.size)
        val shipped = afterShipment.single()
        assertEquals("ORDER-PDD-PDD261128889900", shipped.id)
        assertEquals(OrderStatus.SHIPPING, shipped.status)
        assertEquals("SF1234567890", shipped.shipment?.trackingNo)
        assertEquals("顺丰速运", shipped.shipment?.company)
    }

    @Test
    fun initializesEmptyWithoutDemoAndPurgesLegacyDemoOrders() = runBlocking {
        val storageFile = File(tempFolder.root, "empty_orders.json")
        val emptyRepo = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
        )
        assertEquals(0, emptyRepo.observeOrders().first().size)

        val seededFile = File(tempFolder.root, "legacy_with_demo.json")
        val persistedWithDemo = listOf(
            Order(
                id = "DEMO-1",
                platform = ShoppingPlatform.JD,
                title = "示例商品",
                items = listOf(OrderItem("示例商品")),
                totalAmountFen = 1000,
                status = OrderStatus.TO_SHIP,
                createdAt = Instant.parse("2026-11-28T00:00:00Z"),
                isDemo = true,
            ),
            Order(
                id = "ORDER-PDD-REAL001",
                platform = ShoppingPlatform.PDD,
                title = "真实商品",
                items = listOf(OrderItem("真实商品")),
                totalAmountFen = 5000,
                status = OrderStatus.SHIPPING,
                createdAt = Instant.parse("2026-11-28T01:00:00Z"),
                isDemo = false,
            ),
        )
        var writtenBack: List<Order> = emptyList()
        val migratedRepo = LocalOrderRepository(
            storageFile = seededFile,
            asyncPreload = false,
            readOrdersOverride = { persistedWithDemo },
            writeOrdersOverride = { writtenBack = it },
        )
        val loaded = migratedRepo.observeOrders().first()
        assertEquals(listOf("ORDER-PDD-REAL001"), loaded.map { it.id })
        assertEquals(listOf("ORDER-PDD-REAL001"), writtenBack.map { it.id })
    }

    @Test
    fun appliesDetailPatchesOnlyToMissingFieldsWithoutOverwritingExistingValues() = runBlocking {
        val storageFile = File(tempFolder.root, "detail_patch.json")
        var persistedOrders = listOf(
            Order(
                id = "ORDER-JD-JD20260001",
                platform = ShoppingPlatform.JD,
                title = "无线键盘",
                items = listOf(OrderItem("无线键盘", variant = "青轴", quantity = 1)),
                totalAmountFen = 19900,
                status = OrderStatus.SHIPPING,
                createdAt = Instant.parse("2026-11-28T02:00:00Z"),
                shippingAddress = null,
            ),
        )
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )

        val missingIds = repository.findOrdersMissingDetails(ShoppingPlatform.JD, limit = 5)
        assertEquals(listOf("JD20260001"), missingIds)

        val patchedCount = repository.applyDetailPatches(
            platform = ShoppingPlatform.JD,
            patches = listOf(
                OrderDetailPatch(
                    orderNumber = "JD20260001",
                    shippingAddress = "北京市海淀区中关村大街1号（王先生）",
                    carrier = "京东物流",
                    trackingNo = "JDX888999000",
                    variant = "红轴（不应覆盖已有青轴）",
                ),
            ),
        )
        assertEquals(1, patchedCount)
        val updated = repository.observeOrders().first().single()
        assertEquals("北京市海淀区中关村大街1号（王先生）", updated.shippingAddress)
        assertEquals("京东物流", updated.shipment?.company)
        assertEquals("JDX888999000", updated.shipment?.trackingNo)
        assertEquals("青轴", updated.items.single().variant)
    }

    @Test
    fun replacesInvalidJdTraceAddressAndPreservesRepeatedFullTimelineEvents() = runBlocking {
        val storageFile = File(tempFolder.root, "jd_trace_patch.json")
        var persistedOrders = listOf(
            Order(
                id = "ORDER-JD-JD2026120500012345",
                platform = ShoppingPlatform.JD,
                title = "智能物流收纳箱",
                items = listOf(OrderItem("智能物流收纳箱")),
                totalAmountFen = 4900,
                status = OrderStatus.SHIPPING,
                createdAt = Instant.parse("2026-12-03T13:26:00Z"),
                shippingAddress = "您的订单已送达至北京市海淀区中关村大街1号（张先生）",
                shipment = Shipment("京东物流", "", "运输中"),
            ),
        )
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )
        assertTrue(repository.getOrderMissingInfo(persistedOrders.single()).needAddress)
        val repeatedDescription = "您的订单正在派送中，请保持电话畅通"
        val firstEvent = ShipmentEvent(repeatedDescription, occurredAt = Instant.parse("2026-12-04T00:55:54Z"))
        val secondEvent = ShipmentEvent(repeatedDescription, occurredAt = Instant.parse("2026-12-03T23:55:28Z"))

        val patchedCount = repository.applyDetailPatches(
            platform = ShoppingPlatform.JD,
            patches = listOf(
                OrderDetailPatch(
                    orderNumber = "JD2026120500012345",
                    shippingAddress = "广东省深圳市南山区科技路88号（李先生 138****1234）",
                    carrier = "京东物流",
                    events = listOf(firstEvent, secondEvent),
                ),
            ),
        )

        assertEquals(1, patchedCount)
        val updated = repository.observeOrders().first().single()
        assertEquals("广东省深圳市南山区科技路88号（李先生 138****1234）", updated.shippingAddress)
        assertEquals(2, updated.shipment?.events?.size)
    }

    @Test
    fun preventsAccessibilityCaptureFromOverwritingAuthoritativeOrderAndUpgradesLocalThumb() = runBlocking {
        val storageFile = File(tempFolder.root, "protect_authoritative.json")
        var persistedOrders = listOf(
            Order(
                id = "ORDER-PDD-261129-998877",
                platform = ShoppingPlatform.PDD,
                title = "全脂纯牛奶250ml*24盒",
                items = listOf(
                    OrderItem(
                        title = "全脂纯牛奶250ml*24盒",
                        variant = "整箱24盒",
                        quantity = 1,
                        imageUrl = "https://img.pddpic.com/milk.jpg",
                    ),
                ),
                totalAmountFen = 5890,
                status = OrderStatus.TO_SHIP,
                createdAt = Instant.parse("2026-11-29T02:00:00Z"),
                shippingAddress = null,
            ),
        )
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )

        repository.upsertCapturedOrder(
            CapturedCheckoutOrder(
                platform = ShoppingPlatform.PDD,
                orderNumber = "261129-998877",
                title = "错误抓取标题不应覆盖",
                items = listOf(OrderItem("错误抓取标题不应覆盖")),
                totalAmountFen = 5890,
                status = OrderStatus.SHIPPING,
                createdAt = Instant.parse("2026-11-29T02:05:00Z"),
                shippingAddress = "浙江省杭州市西湖区文三路100号",
                dedupeKey = "261129-998877",
            ),
        )

        val protectedOrder = repository.observeOrders().first().single()
        assertEquals("全脂纯牛奶250ml*24盒", protectedOrder.title)
        assertEquals("https://img.pddpic.com/milk.jpg", protectedOrder.items.single().imageUrl)
        assertEquals(OrderStatus.SHIPPING, protectedOrder.status)
        assertEquals("浙江省杭州市西湖区文三路100号", protectedOrder.shippingAddress)

        // 本地截屏图应可被网页详情高清图替换，且取件地址应升级为更具体地址
        repository.saveOrder(
            Order(
                id = "ORDER-TAOBAO-TB998877",
                platform = ShoppingPlatform.TAOBAO,
                title = "蓝牙鼠标",
                items = listOf(OrderItem("蓝牙鼠标")),
                totalAmountFen = 9900,
                status = OrderStatus.SHIPPING,
                createdAt = Instant.parse("2026-11-29T03:00:00Z"),
                shipment = com.example.shoppinghub.data.model.Shipment(
                    company = "中通快递",
                    trackingNo = "781234567890",
                    state = "运输中",
                    pickupStation = "菜鸟驿站",
                ),
            ),
        )
        repository.updateCapturedThumbnail("ORDER-TAOBAO-TB998877", "file:///data/user/0/app/files/captured_thumbs/thumb.jpg")
        assertEquals(
            "file:///data/user/0/app/files/captured_thumbs/thumb.jpg",
            repository.observeOrders().first().first { it.id == "ORDER-TAOBAO-TB998877" }.items.single().imageUrl,
        )

        repository.applyDetailPatches(
            platform = ShoppingPlatform.TAOBAO,
            patches = listOf(
                OrderDetailPatch(
                    orderNumber = "TB998877",
                    imageUrl = "https://img.alicdn.com/mouse.jpg",
                    pickupCode = "3-2-108",
                    pickupStation = "杭州市西湖区文三路100号菜鸟驿站",
                ),
            ),
        )
        val upgraded = repository.observeOrders().first().first { it.id == "ORDER-TAOBAO-TB998877" }
        assertEquals("https://img.alicdn.com/mouse.jpg", upgraded.items.single().imageUrl)
        assertEquals("3-2-108", upgraded.shipment?.pickupCode)
        assertEquals("杭州市西湖区文三路100号菜鸟驿站", upgraded.shipment?.pickupStation)
    }

    @Test
    fun findOrdersMissingDetailsIgnoresCanceledIncludesMissingJdImageAndUpgradesAvifPatch() = runBlocking {
        val storageFile = File(tempFolder.root, "jd_img_address.json")
        var persistedOrders = listOf(
            Order(
                id = "ORDER-JD-JD_CANCELED",
                platform = ShoppingPlatform.JD,
                title = "已取消商品",
                items = listOf(OrderItem("已取消商品")),
                totalAmountFen = 5000,
                status = OrderStatus.CANCELED,
                createdAt = Instant.parse("2026-11-29T05:00:00Z"),
                shippingAddress = null,
            ),
            Order(
                id = "ORDER-JD-JD_AVIF",
                platform = ShoppingPlatform.JD,
                title = "AVIF图商品",
                items = listOf(OrderItem("AVIF图商品", imageUrl = "https://img10.360buyimg.com/n1/jfs/t1/old.jpg.avif")),
                totalAmountFen = 6000,
                status = OrderStatus.TO_SHIP,
                createdAt = Instant.parse("2026-11-29T04:00:00Z"),
                shippingAddress = "北京市海淀区中关村大街1号",
            ),
            Order(
                id = "ORDER-JD-JD_NO_ADDR",
                platform = ShoppingPlatform.JD,
                title = "缺地址商品",
                items = listOf(OrderItem("缺地址商品", imageUrl = "https://img10.360buyimg.com/n1/jfs/t1/ok.jpg")),
                totalAmountFen = 7000,
                status = OrderStatus.TO_SHIP,
                createdAt = Instant.parse("2026-11-29T03:00:00Z"),
                shippingAddress = null,
            ),
        )
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )

        val candidates = repository.findOrdersMissingDetails(ShoppingPlatform.JD, limit = 10)
        // 忽略已取消订单；缺地址订单优先于仅需升级 AVIF 图的订单
        assertEquals(listOf("JD_NO_ADDR", "JD_AVIF"), candidates)

        repository.applyDetailPatches(
            platform = ShoppingPlatform.JD,
            patches = listOf(
                OrderDetailPatch(
                    orderNumber = "JD_AVIF",
                    imageUrl = "https://img10.360buyimg.com/n1/jfs/t1/old.jpg.avif",
                ),
            ),
        )
        val upgraded = repository.observeOrders().first().first { it.id == "ORDER-JD-JD_AVIF" }
        assertEquals("https://img10.360buyimg.com/n1/jfs/t1/old.jpg", upgraded.items.single().imageUrl)
    }

    @Test
    fun findOrdersMissingDetailsRequestsImagesForTaobaoAndTmall() = runBlocking {
        val storageFile = File(tempFolder.root, "marketplace_missing_images.json")
        val orders = listOf(
            Order(
                id = "ORDER-TAOBAO-TB001",
                platform = ShoppingPlatform.TAOBAO,
                title = "淘宝商品",
                items = listOf(OrderItem("淘宝商品")),
                totalAmountFen = 3900,
                status = OrderStatus.TO_PAY,
                createdAt = Instant.parse("2026-11-29T05:00:00Z"),
                shippingAddress = "浙江省杭州市余杭区文一西路969号",
            ),
            Order(
                id = "ORDER-TMALL-TM001",
                platform = ShoppingPlatform.TMALL,
                title = "天猫商品",
                items = listOf(OrderItem("天猫商品")),
                totalAmountFen = 4900,
                status = OrderStatus.TO_PAY,
                createdAt = Instant.parse("2026-11-29T04:00:00Z"),
                shippingAddress = "广东省深圳市南山区科技路88号",
            ),
            Order(
                id = "ORDER-PDD-PDD001",
                platform = ShoppingPlatform.PDD,
                title = "拼多多商品",
                items = listOf(OrderItem("拼多多商品")),
                totalAmountFen = 2900,
                status = OrderStatus.TO_PAY,
                createdAt = Instant.parse("2026-11-29T03:00:00Z"),
                shippingAddress = "北京市海淀区中关村大街1号",
            ),
        )
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
            readOrdersOverride = { orders },
            writeOrdersOverride = {},
        )

        assertEquals(listOf("TB001"), repository.findOrdersMissingDetails(ShoppingPlatform.TAOBAO))
        assertEquals(listOf("TM001"), repository.findOrdersMissingDetails(ShoppingPlatform.TMALL))
        assertEquals(emptyList<String>(), repository.findOrdersMissingDetails(ShoppingPlatform.PDD))
    }

    @Test
    fun supportsOtherPlatformParcelsAndMatchesUniqueToShipOrderAcrossPlatforms() = runBlocking {
        val storageFile = File(tempFolder.root, "other_parcel.json")
        var persistedOrders = listOf(
            Order(
                id = "ORDER-PDD-261129-778899",
                platform = ShoppingPlatform.PDD,
                title = "纯棉浴巾两条装",
                items = listOf(OrderItem("纯棉浴巾两条装")),
                totalAmountFen = 3990,
                status = OrderStatus.TO_SHIP,
                createdAt = Instant.parse("2026-11-29T01:00:00Z"),
            ),
        )
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )

        val standalone = repository.upsertCapturedParcel(
            CapturedParcel(
                platform = ShoppingPlatform.OTHER,
                title = "顺丰速运包裹",
                carrier = "顺丰速运",
                trackingNo = "SF5566778899",
                pickupCode = "2-1-3005",
                pickupStation = "菜鸟驿站",
                status = OrderStatus.SHIPPING,
                eventDescription = "取件码 2-1-3005",
                dedupeKey = "SF5566778899",
            ),
        )
        assertEquals(ShoppingPlatform.OTHER, standalone.platform)

        val matched = repository.upsertCapturedParcel(
            CapturedParcel(
                platform = ShoppingPlatform.OTHER,
                title = "纯棉浴巾两条装",
                carrier = "中通快递",
                trackingNo = "781234560001",
                pickupCode = null,
                pickupStation = null,
                status = OrderStatus.SHIPPING,
                eventDescription = "已发出",
                dedupeKey = "781234560001",
            ),
        )
        assertEquals(ShoppingPlatform.PDD, matched.platform)
        assertEquals("ORDER-PDD-261129-778899", matched.id)
    }

    @Test
    fun clearsSharedJdPlaceholderImageOnSyncAndAllowsDetailImageReplacement() = runBlocking {
        val storageFile = File(tempFolder.root, "shared_jd_placeholder.json")
        val sharedImage = "https://img12.360buyimg.com/n1/jfs/t1/shared.png"
        var persistedOrders = (1..4).map { index ->
            val orderNumber = "JD2026113000$index"
            val title = "不同商品$index"
            Order(
                id = "ORDER-JD-$orderNumber",
                platform = ShoppingPlatform.JD,
                title = title,
                items = listOf(OrderItem(title, imageUrl = sharedImage)),
                totalAmountFen = 2990,
                status = OrderStatus.DELIVERED,
                createdAt = Instant.parse("2026-11-30T02:00:00Z"),
            )
        }
        val repository = LocalOrderRepository(
            storageFile = storageFile,
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )

        repository.applyDetailPatches(
            platform = ShoppingPlatform.JD,
            patches = listOf(
                OrderDetailPatch(
                    orderNumber = "JD20261130001",
                    imageUrl = "https://img12.360buyimg.com/n1/product-1.jpg",
                ),
            ),
        )
        val patched = repository.observeOrders().first().first { it.id == "ORDER-JD-JD20261130001" }
        assertEquals("https://img12.360buyimg.com/n1/product-1.jpg", patched.items.single().imageUrl)

        val csv = buildString {
            appendLine("platform,orderId,title,variant,quantity,imageUrl,amount,status,createdAt,carrier,trackingNo,shippingAddress,event,location,eventAt")
            (1..4).forEach { index ->
                appendLine("JD,JD2026113000$index,不同商品$index,,1,,29.90,已完成,2026-11-30T02:00:00Z,,,,,,")
            }
        }
        repository.importCsv(csv, fromWebSync = true)

        val updated = repository.observeOrders().first()
        assertEquals("https://img12.360buyimg.com/n1/product-1.jpg", updated.first { it.id == "ORDER-JD-JD20261130001" }.items.single().imageUrl)
        assertEquals(true, updated.filterNot { it.id == "ORDER-JD-JD20261130001" }.all { it.items.single().imageUrl == null })
    }

    @Test
    fun findsCurrentScanOrdersNeedingDetailsAndSkipsTerminalOrders() {
        val shippingOrders = (1..16).map { index -> detailSyncOrder("PDD-$index") }
        val delivered = detailSyncOrder("DELIVERED", status = OrderStatus.DELIVERED)
        val deliveredMissing = delivered.copy(id = "ORDER-PDD-DELIVERED-MISSING", shippingAddress = null)
        val refundedMissing = detailSyncOrder("REFUNDED-MISSING", status = OrderStatus.REFUNDED).copy(shippingAddress = null)
        val toShip = detailSyncOrder("TO-SHIP", status = OrderStatus.TO_SHIP)
        val toPay = detailSyncOrder("TO-PAY", status = OrderStatus.TO_PAY)
        val canceled = detailSyncOrder("CANCELED", status = OrderStatus.CANCELED).copy(shippingAddress = null)
        val temporary = detailSyncOrder("AUTO-TEMP").copy(shippingAddress = null)
        val otherPlatform = detailSyncOrder("OTHER-PLATFORM").copy(platform = ShoppingPlatform.JD)
        val notScanned = detailSyncOrder("NOT-SCANNED").copy(shippingAddress = null)
        val allOrders = shippingOrders + listOf(delivered, deliveredMissing, refundedMissing, toShip, toPay, canceled, temporary, otherPlatform, notScanned)
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "detail_sync_candidates.json"),
            asyncPreload = false,
            readOrdersOverride = { allOrders },
            writeOrdersOverride = {},
        )
        val scannedNumbers = allOrders.filterNot { it == notScanned }.map { it.displayOrderNumber() }.toSet()

        val candidates = repository.findOrdersForDetailSync(ShoppingPlatform.PDD, scannedNumbers)

        assertEquals(shippingOrders.map { it.id }.toSet(), candidates.map { it.id }.toSet())
        assertEquals(16, candidates.size)
        assertEquals(emptyList<Order>(), repository.findOrdersForDetailSync(ShoppingPlatform.PDD, emptySet()))
        assertEquals(false, repository.getOrderMissingInfo(shippingOrders.first()).needEvents)
        listOf(deliveredMissing, refundedMissing, canceled).forEach { terminal ->
            assertEquals(OrderMissingInfo(false, false, false, false), repository.getOrderMissingInfo(terminal))
        }
        val missingNumbers = repository.findOrdersMissingDetails(ShoppingPlatform.PDD, limit = 30).toSet()
        assertTrue(listOf(deliveredMissing, refundedMissing, canceled).none { it.displayOrderNumber() in missingNumbers })
    }

    @Test
    fun completedOrderWithFullFieldsDoesNotRefreshItsLogisticsOnEveryScan() {
        val delivered = detailSyncOrder("DELIVERED-SUMMARY", status = OrderStatus.DELIVERED).let { order ->
            order.copy(
                shipment = order.shipment!!.copy(
                    events = listOf(ShipmentEvent(description = "包裹已签收", occurredAt = Instant.parse("2026-11-30T02:00:00Z"))),
                ),
            )
        }
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "delivered_summary_candidates.json"),
            asyncPreload = false,
            readOrdersOverride = { listOf(delivered) },
            writeOrdersOverride = {},
        )

        assertEquals(false, repository.getOrderMissingInfo(delivered).hasAnyMissing)
        assertEquals(
            emptyList<Order>(),
            repository.findOrdersForDetailSync(ShoppingPlatform.PDD, setOf(delivered.displayOrderNumber())),
        )
    }

    @Test
    fun filtersHistoricalMissingDetailsByCutoffBeforeApplyingLimit() {
        val cutoff = Instant.parse("2026-11-29T00:00:00Z")
        val oldShipping = detailSyncOrder("OLD-SHIPPING").copy(
            shippingAddress = null,
            createdAt = cutoff.minusSeconds(1),
        )
        val boundary = detailSyncOrder("BOUNDARY").copy(
            shippingAddress = null,
            createdAt = cutoff,
        )
        val recent = detailSyncOrder("RECENT").copy(
            shippingAddress = null,
            createdAt = cutoff.plusSeconds(1),
        )
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "historical_missing_cutoff.json"),
            asyncPreload = false,
            readOrdersOverride = { listOf(oldShipping, boundary, recent) },
            writeOrdersOverride = {},
        )

        assertEquals(
            listOf("RECENT", "BOUNDARY"),
            repository.findOrdersMissingDetails(ShoppingPlatform.PDD, limit = 2, cutoff = cutoff),
        )
    }

    @Test
    fun limitsHistoricalMissingDetailsWithoutTruncatingOrDuplicatingCurrentScanRefresh() {
        val currentRefreshOrders = (1..16).map { index -> detailSyncOrder("CURRENT-$index") }
        val sharedMissing = detailSyncOrder("SHARED-MISSING").copy(
            shippingAddress = null,
            createdAt = Instant.parse("2026-11-30T03:00:00Z"),
        )
        val historicalMissing = detailSyncOrder("HISTORICAL-MISSING").copy(
            shippingAddress = null,
            createdAt = Instant.parse("2026-11-30T02:00:00Z"),
        )
        val overHistoricalLimit = detailSyncOrder("OVER-HISTORY-LIMIT").copy(shippingAddress = null)
        val currentOrders = currentRefreshOrders + sharedMissing
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "historical_missing_union.json"),
            asyncPreload = false,
            readOrdersOverride = { currentOrders + listOf(historicalMissing, overHistoricalLimit) },
            writeOrdersOverride = {},
        )
        val currentNumbers = currentOrders.map(Order::displayOrderNumber).toSet()

        val historicalNumbers = repository.findOrdersMissingDetails(ShoppingPlatform.PDD, limit = 2)
        val candidates = repository.findOrdersForDetailSync(ShoppingPlatform.PDD, currentNumbers + historicalNumbers)

        assertEquals(listOf("SHARED-MISSING", "HISTORICAL-MISSING"), historicalNumbers)
        assertEquals((currentOrders + historicalMissing).map { it.id }.toSet(), candidates.map { it.id }.toSet())
        assertEquals(18, candidates.size)
        assertEquals(1, candidates.count { it.id == sharedMissing.id })
        assertEquals(emptyList<String>(), repository.findOrdersMissingDetails(ShoppingPlatform.PDD, limit = 0))
    }

    @Test
    fun cleansHistoricalRecommendedProductsWhilePreservingCityTracesAndPersonalNotes() = runBlocking {
        val realDescriptions = listOf(
            "【西安市】您的快件已到达西安转运中心，正在安排下一程运输",
            "Shipment arrived at the destination facility",
            "下午再送到门口，已与值班人员确认",
        )
        val order = detailSyncOrder("HISTORY").copy(
            shipment = detailSyncOrder("HISTORY").shipment!!.copy(
                events = (recommendedProductDescriptions() + realDescriptions).map {
                    ShipmentEvent(description = it, occurredAt = Instant.parse("2026-11-30T02:00:00Z"))
                },
            ),
        )
        var writtenBack = emptyList<Order>()
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "historical_recommendations.json"),
            asyncPreload = false,
            readOrdersOverride = { listOf(order) },
            writeOrdersOverride = { writtenBack = it },
        )

        val loaded = repository.observeOrders().first().single()

        assertEquals(realDescriptions, loaded.shipment!!.events.map { it.description })
        assertEquals(listOf(loaded), writtenBack)
        assertEquals(false, repository.getOrderMissingInfo(loaded).needEvents)
        val pollutedOnly = order.copy(shipment = order.shipment!!.copy(events = order.shipment!!.events.take(4)))
        assertEquals(true, repository.getOrderMissingInfo(pollutedOnly).needEvents)
    }

    @Test
    fun filtersRecommendationsFromDetailPatchAndPersistsRealLogisticsImmediately() = runBlocking {
        val initial = detailSyncOrder("PATCH").copy(shipment = null)
        var persistedOrders = listOf(initial)
        val repository = LocalOrderRepository(
            storageFile = File(tempFolder.root, "detail_patch_recommendations.json"),
            asyncPreload = false,
            readOrdersOverride = { persistedOrders },
            writeOrdersOverride = { persistedOrders = it },
        )
        val descriptions = listOf(
            "【西安市】快件已由配送员揽收，正在送往西安转运中心",
            "Delivery instructions updated by the recipient",
        )

        val patched = repository.applyDetailPatches(
            ShoppingPlatform.PDD,
            listOf(
                OrderDetailPatch(
                    orderNumber = "PATCH",
                    carrier = "顺丰速运",
                    trackingNo = "SF1234567890",
                    events = (recommendedProductDescriptions() + descriptions).map {
                        ShipmentEvent(description = it, occurredAt = Instant.parse("2026-11-30T03:00:00Z"))
                    },
                ),
            ),
        )

        assertEquals(1, patched)
        assertEquals(descriptions, repository.observeOrders().first().single().shipment!!.events.map { it.description })
        assertEquals(descriptions, persistedOrders.single().shipment!!.events.map { it.description })
        assertEquals("SF1234567890", persistedOrders.single().shipment!!.trackingNo)
    }

    private fun detailSyncOrder(number: String, status: OrderStatus = OrderStatus.SHIPPING): Order = Order(
        id = "ORDER-PDD-$number",
        platform = ShoppingPlatform.PDD,
        title = "测试商品",
        items = listOf(OrderItem("测试商品")),
        totalAmountFen = 3990,
        status = status,
        createdAt = Instant.parse("2026-11-30T01:00:00Z"),
        shippingAddress = "陕西省西安市雁塔区科技路100号",
        shipment = Shipment(
            company = "顺丰速运",
            trackingNo = "SF1234567890",
            state = status.label,
            events = listOf(ShipmentEvent(description = "包裹运输中", occurredAt = Instant.parse("2026-11-30T02:00:00Z"))),
        ),
    )

    private fun recommendedProductDescriptions(): List<String> = listOf(
        "【海底捞】11月新货牛油火锅面127g桶装速食夜宵免煮冲泡即食速食（承诺明天送达）",
        "【新口味】百事可乐开心果巧克力味330ml*4罐无糖可乐汽水包邮",
        "【顺丰】四川大凉山草莓新鲜露天草莓新鲜水果红颜草莓鲜香甜软糯【15天内发货】",
        "【2提】11月伊利安慕希黄桃燕麦酸奶200g*8盒整箱营养",
    )
}
