package com.example.shoppinghub.data.repository

import com.example.shoppinghub.data.capture.CapturedCheckoutOrder
import com.example.shoppinghub.data.model.Order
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
                status = OrderStatus.DELIVERED,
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
}
