package com.example.shoppinghub.data.repository

import com.example.shoppinghub.data.capture.CapturedCheckoutOrder
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.tracking.CapturedParcel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class LocalOrderRepositoryTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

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
}
