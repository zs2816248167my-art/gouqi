package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class WebOrderPageParserTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun tongYiShouJianRenBuQuanMenPai() {
        val yuan = "浙江省杭州市西湖区****（张* 138****0000）"
        val wanZheng = "浙江省杭州市西湖区文三路100号（张* 138****0000）"
        assertEquals(wanZheng, WebOrderPageParser.heBingDiZhi(yuan, wanZheng))
        assertEquals(wanZheng, WebOrderPageParser.heBingDiZhi(wanZheng, yuan))
        assertEquals(yuan, WebOrderPageParser.heBingDiZhi(yuan, wanZheng.replace("张*", "李*")))
    }

    @Test
    fun shuLiangZhongFuBiaoZhuZhiJiYiCi() {
        val kuai = "订单号：JD123456\n2026-12-12 12:00\n商品：无线耳机\n×2\n数量：2\n实付金额 ¥129.00\n待发货"
        val jieGuo = WebOrderPageParser.parse(ShoppingPlatform.JD, listOf(kuai), zone)
        assertEquals(2, OrderCsvImporter.parse(jieGuo.csv, zone).orders.single().items.single().quantity)
    }

    @Test
    fun shouJianRenYuGuiGeShuLiangBuHunXiao() {
        val wenBen = "订单号：JD123456\n2026-12-12 12:00\n商品：抽纸\n规格：3层 * 24包\n收件人：李* 139＊＊＊＊0000\n收件地址：上海市浦东新区张江路88号\n实付款 ¥26.00\n已完成"
        val jieGuo = WebOrderPageParser.parse(ShoppingPlatform.JD, listOf(wenBen), zone)
        val dingDan = OrderCsvImporter.parse(jieGuo.csv, zone).orders.single()
        assertEquals(1, dingDan.items.single().quantity)
        assertEquals("上海市浦东新区张江路88号（李* 139＊＊＊＊0000）", dingDan.shippingAddress)
        assertEquals("上海市浦东新区张江路88号（李* 139＊＊＊＊0000）",
            WebOrderPageParser.heBingDiZhi("上海市浦东新区****（李* 139＊＊＊＊0000）", "上海市浦东新区张江路88号"))
        assertEquals(dingDan.shippingAddress, WebOrderPageParser.heBingDiZhi(dingDan.shippingAddress, "浙江省杭州市文三路100号"))
    }

    @Test
    fun distinguishesStationPickupFromInTransitAndPreservesRefundPriority() {
        assertEquals("待签收", WebOrderPageParser.normalizeStatusText("待取件"))
        assertEquals("待签收", WebOrderPageParser.normalizeStatusText("快件已到达阳光花园菜鸟驿站"))
        assertEquals("待签收", WebOrderPageParser.normalizeStatusText("菜鸟驿站已签收"))
        assertEquals("运输中", WebOrderPageParser.normalizeStatusText("待收货"))
        assertEquals("已签收", WebOrderPageParser.normalizeStatusText("驿站包裹已取件，取件成功"))
        assertEquals("已退款", WebOrderPageParser.normalizeStatusText("商品已签收，现退款成功"))
        assertEquals(null, WebOrderPageParser.normalizeStatusText("快递员已取件，运往分拣中心"))
    }

    @Test
    fun parsesLabeledAmountChineseDateAndShipmentDetails() {
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.TAOBAO,
            listOf(
                """订单编号：TB202611260001
2026年11月26日 09:15
无线降噪耳机 黑色
中通快递
物流单号：ZTO123456789
实付款：¥1,234.50
待收货""",
            ),
            zone,
        )

        assertEquals(1, result.parsedCount)
        assertEquals(0, result.skippedCount)
        assertTrue(result.previews.single().contains("¥1234.50"))

        val order = OrderCsvImporter.parse(result.csv, zone).orders.single()
        assertEquals("无线降噪耳机 黑色", order.title)
        assertEquals(123450L, order.totalAmountFen)
        assertEquals(OrderStatus.SHIPPING, order.status)
        assertEquals("中通快递", order.shipment?.company)
        assertEquals("ZTO123456789", order.shipment?.trackingNo)
    }

    @Test
    fun skipsOrdersMissingRequiredAmountOrDate() {
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.JD,
            listOf(
                "订单号 JD202611260001\n2026-11-26 09:00\n无线键盘\n待发货",
                "订单号 JD202611260002\n¥88.00\n无线鼠标\n待发货",
            ),
            zone,
        )

        assertEquals(0, result.parsedCount)
        assertEquals(2, result.skippedCount)
        assertTrue(OrderCsvImporter.parse(result.csv, zone).orders.isEmpty())
    }

    @Test
    fun deduplicatesRepeatedVisibleOrderBlocks() {
        val block = "订单号 PDD20261126001\n2026-11-26\n水果礼盒\n¥88.00\n已完成"

        val result = WebOrderPageParser.parse(ShoppingPlatform.PDD, listOf(block, block), zone)

        assertEquals(1, result.parsedCount)
        assertEquals(0, result.skippedCount)
        assertEquals(1, OrderCsvImporter.parse(result.csv, zone).orders.size)
    }

    @Test
    fun skipsOrdersWhenStatusCannotBeIdentified() {
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.DOUYIN,
            listOf("订单号 DY20261126001\n2026-11-26\n保温杯\n实付款 ¥39.90"),
            zone,
        )

        assertEquals(0, result.parsedCount)
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun parsesRelativeDatesYearlessChineseDatesAndAfterSaleStatus() {
        val fixedClock = Clock.fixed(Instant.parse("2026-11-27T04:00:00Z"), zone)
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.JD,
            listOf(
                "订单号 JD20261127001\n昨天 18:30\nUSB-C 3-1 扩展坞\n实付 128.00元\n退款成功",
                "订单号 JD20261126009\n11月25日 09:15\n机械键盘\n合计：¥299.00\n等待买家付款",
            ),
            zone,
            fixedClock,
        )

        assertEquals(1, result.parsedCount)
        assertEquals(1, result.skippedCount)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders
        assertEquals(1, orders.size)
        assertEquals("机械键盘", orders.single().title)
        assertEquals(OrderStatus.TO_PAY, orders.single().status)
        assertEquals(listOf(OrderStatus.REFUNDED), OrderCsvImporter.parse(result.csv, zone).terminalOrders.map { it.status })
    }

    @Test
    fun distinguishesRefundedCanceledAfterSaleAndRefundClosed() {
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.TAOBAO,
            listOf(
                "订单号 TB2026112801\n2026-11-28 09:00\n机械键盘\n¥299.00\n退款中",
                "订单号 TB2026112802\n2026-11-28 09:05\n无线鼠标\n¥99.00\n已退款",
                "订单号 TB2026112803\n2026-11-28 09:10\n手机支架\n¥29.00\n交易关闭",
                "订单号 TB2026112804\n2026-11-28 09:15\n显示器支架\n¥159.00\n退款关闭，交易成功",
            ),
            zone,
        )

        assertEquals(2, result.parsedCount)
        assertEquals(2, result.skippedCount)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders
        assertEquals(OrderStatus.AFTER_SALE, orders[0].status)
        assertEquals(OrderStatus.DELIVERED, orders[1].status)
        assertEquals(
            listOf(OrderStatus.REFUNDED, OrderStatus.CANCELED),
            OrderCsvImporter.parse(result.csv, zone).terminalOrders.map { it.status },
        )
    }

    @Test
    fun doesNotUseLogisticsTraceAsShippingAddress() {
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.JD,
            listOf(
                "订单号：JD202611280099\n2026-11-28 09:15\n智能物流收纳箱\n" +
                    "陕西省西安市未央区凤城八路100号，包裹已到达转运中心\n实付款 ¥49.00\n运输中",
            ),
            zone,
        )

        val order = OrderCsvImporter.parse(result.csv, zone).orders.single()
        assertEquals("智能物流收纳箱", order.title)
        assertEquals(null, order.shippingAddress)
    }

    @Test
    fun excludesRefundedAndCanceledStructuredOrdersButKeepsAfterSaleOrders() {
        val structured = listOf(
            StructuredWebOrder("TB202611280101", "无线鼠标", "99.00", "已退款", "2026-11-28 09:00:00"),
            StructuredWebOrder("TB202611280102", "手机支架", "29.00", "已取消", "2026-11-28 09:05:00"),
            StructuredWebOrder("TB202611280103", "键盘腕托", "39.00", "售后中", "2026-11-28 09:10:00"),
        )

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.TAOBAO, structured, emptyList(), zone)

        assertEquals(1, result.parsedCount)
        assertEquals(2, result.skippedCount)
        assertEquals(OrderStatus.AFTER_SALE, OrderCsvImporter.parse(result.csv, zone).orders.single().status)
    }

    @Test
    fun extractsUnprefixedChineseShippingAddressFromDomBlock() {
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.PDD,
            listOf(
                """订单号：261128-99887766
2026-11-28 10:00:00
纯棉四件套 灰色
浙江省杭州市余杭区文一西路969号（张先生 138****0001）
实付款 ¥168.00
待发货""",
            ),
            zone,
        )

        assertEquals(1, result.parsedCount)
        val order = OrderCsvImporter.parse(result.csv, zone).orders.single()
        assertEquals("浙江省杭州市余杭区文一西路969号（张先生 138****0001）", order.shippingAddress)
    }

    @Test
    fun doesNotMistakeHyphenatedNumbersInTitleForDate() {
        val fixedClock = Clock.fixed(Instant.parse("2026-11-27T04:00:00Z"), zone)
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.TAOBAO,
            listOf("订单号 TB20261127002\nUSB-C 3-1 扩展坞\n实付款 ¥88.00\n待发货"),
            zone,
            fixedClock,
        )

        assertEquals(0, result.parsedCount)
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun neverMistakesBareJdOrderIdOrShopBadgeForProductTitle() {
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.JD,
            listOf(
                """2026-10-07 05:02:11
订单号：
3644290000998095
京东自营
在线支付
维达抽纸 24包
规格：3层120抽*24包
x2
¥29.60
已完成""",
            ),
            zone,
        )

        assertEquals(1, result.parsedCount)
        val order = OrderCsvImporter.parse(result.csv, zone).orders.single()
        assertEquals("ORDER-JD-3644290000998095", order.id)
        assertEquals("维达抽纸 24包", order.title)
        assertEquals("3层120抽*24包", order.items.single().variant)
        assertEquals(2, order.items.single().quantity)
        assertEquals(2960L, order.totalAmountFen)
        assertEquals(OrderStatus.DELIVERED, order.status)
    }

    @Test
    fun parseCombinedPrefersStructuredOrdersAndDeduplicatesDomFallback() {
        val structured = listOf(
            StructuredWebOrder(
                orderId = "3644290000998095",
                title = "清风抽纸整箱装",
                amount = "¥29.60",
                status = "已完成",
                createdAt = "2026-10-07 05:02:11",
                variant = "3层*20包",
                quantity = 2,
                carrier = "京东物流",
                trackingNo = "JD1122334455",
                event = "包裹已签收",
                imageUrl = "//img10.360buyimg.com/n1/s120x120_jfs/t1/test.jpg",
                shippingAddress = "北京市海淀区中关村大街1号",
            ),
        )
        val domFallback = listOf(
            "订单号：3644290000998095\n2026-10-07 05:02:11\n错误标题\n¥29.60\n已完成",
            "订单号：3644290014272035\n2026-10-07 05:02:11\n得力中性笔 12支装\n¥27.90\n已发货",
        )

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, structured, domFallback, zone)

        assertEquals(2, result.parsedCount)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders
        assertEquals("清风抽纸整箱装", orders[0].title)
        assertEquals("3层*20包", orders[0].items.single().variant)
        assertEquals(2, orders[0].items.single().quantity)
        assertEquals("https://img10.360buyimg.com/n1/s120x120_jfs/t1/test.jpg", orders[0].items.single().imageUrl)
        assertEquals("北京市海淀区中关村大街1号", orders[0].shippingAddress)
        assertEquals("JD1122334455", orders[0].shipment?.trackingNo)
        assertEquals("得力中性笔 12支装", orders[1].title)
        assertEquals(OrderStatus.SHIPPING, orders[1].status)
    }

    @Test
    fun parseCombinedFillsMissingStructuredImageAndAddressFromDuplicateDomBlock() {
        val structured = listOf(
            StructuredWebOrder(
                orderId = "TB20261127003",
                title = "无线鼠标",
                amount = "¥39.90",
                status = "已完成",
                createdAt = "2026-10-07 05:02:11",
            ),
        )
        val domFallback = listOf(
            "订单号：TB20261127003\n图片：https://img.alicdn.com/mouse.jpg\n收货地址：浙江省杭州市余杭区文一西路969号",
        )

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.TAOBAO, structured, domFallback, zone)
        val order = OrderCsvImporter.parse(result.csv, zone).orders.single()

        assertEquals("https://img.alicdn.com/mouse.jpg", order.items.single().imageUrl)
        assertEquals("浙江省杭州市余杭区文一西路969号", order.shippingAddress)
    }

    @Test
    fun parseCombinedSupportsStructuredUnixEpochSecondsAndMillis() {
        val structured = listOf(
            StructuredWebOrder(
                orderId = "TB20261127001",
                title = "无线机械键盘",
                amount = "299.00",
                status = "待收货",
                createdAt = "1732612800",
            ),
            StructuredWebOrder(
                orderId = "JD20261127002",
                title = "降噪蓝牙耳机",
                amount = "499.00",
                status = "已完成",
                createdAt = "1732612800000",
            ),
        )

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.TAOBAO, structured, emptyList(), zone)

        assertEquals(2, result.parsedCount)
        assertEquals(0, result.skippedCount)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders
        assertEquals(Instant.ofEpochSecond(1732612800L), orders[0].createdAt)
        assertEquals(Instant.ofEpochMilli(1732612800000L), orders[1].createdAt)
    }

    @Test
    fun parseCombinedUsesClockFallbackWhenStructuredOrderOmitsCreatedAt() {
        val fixedClock = Clock.fixed(Instant.parse("2026-11-28T08:00:00Z"), zone)
        val structured = listOf(
            StructuredWebOrder(
                orderId = "JD20261128001",
                title = "移动端 H5 无线鼠标",
                amount = "¥99.00",
                status = "待收货",
                createdAt = "",
            ),
        )

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, structured, emptyList(), zone, fixedClock)

        assertEquals(1, result.parsedCount)
        assertEquals(0, result.skippedCount)
        val order = OrderCsvImporter.parse(result.csv, zone).orders.single()
        assertEquals("移动端 H5 无线鼠标", order.title)
        assertEquals(Instant.parse("2026-11-28T08:00:00Z"), order.createdAt)
    }

    @Test
    fun normalizesJdRelativeAndAvifImagesAndFiltersInvalidShortAddress() {
        val structured = listOf(
            StructuredWebOrder(
                orderId = "JD20261129001",
                title = "京东测试商品A",
                amount = "¥59.00",
                status = "待收货",
                createdAt = "2026-11-29 10:00:00",
                imageUrl = "jfs/t1/123/456/789.jpg.avif",
                shippingAddress = "张三",
            ),
            StructuredWebOrder(
                orderId = "JD20261129002",
                title = "京东测试商品B",
                amount = "¥89.00",
                status = "待发货",
                createdAt = "2026-11-29 09:00:00",
                imageUrl = "https://img12.360buyimg.com/n1/s120x120_jfs/t1/test.png!cc_100x100.avif",
                shippingAddress = "北京市海淀区中关村大街1号（张三）",
            ),
            StructuredWebOrder(
                orderId = "JD20261129003",
                title = "京东测试商品C",
                amount = "¥19.00",
                status = "已完成",
                createdAt = "2026-11-29 08:00:00",
                imageUrl = "done",
                shippingAddress = "",
            ),
        )

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, structured, emptyList(), zone)
        assertEquals(3, result.parsedCount)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders
        assertEquals("https://img10.360buyimg.com/n1/jfs/t1/123/456/789.jpg", orders[0].items.single().imageUrl)
        assertEquals(null, orders[0].shippingAddress)
        assertEquals("https://img12.360buyimg.com/n1/s120x120_jfs/t1/test.png", orders[1].items.single().imageUrl)
        assertEquals("北京市海淀区中关村大街1号（张三）", orders[1].shippingAddress)
        assertEquals(null, orders[2].items.single().imageUrl)
    }

    @Test
    fun stripsJdDpgImageSuffixesAndFiltersReturnAddresses() {
        assertEquals(
            "https://img10.360buyimg.com/n1/jfs/t1/123/456/789.jpg",
            WebOrderPageParser.normalizeImageUrl("//img10.360buyimg.com/n1/jfs/t1/123/456/789.jpg.dpg.webp"),
        )
        assertEquals(
            "https://img12.360buyimg.com/n1/s120x120_jfs/t1/abc.jpg",
            WebOrderPageParser.normalizeImageUrl("https://img12.360buyimg.com/n1/s120x120_jfs/t1/abc.jpg!q70.dpg"),
        )
        assertTrue(WebOrderPageParser.isValidShippingAddress("上海浦东新区张江路***号（李** 139****1234）"))
        assertTrue(WebOrderPageParser.isValidShippingAddress("广东省广州市天河区****"))
        assertTrue(!WebOrderPageParser.isValidShippingAddress("退货地址：浙江省杭州市余杭区某园区1号"))
    }

    @Test
    fun rejectsJdDeliveryAndTrackingSentencesAsShippingAddresses() {
        assertTrue(!WebOrderPageParser.isValidShippingAddress("您的订单已送达至北京市海淀区中关村大街1号（张先生）"))
        assertTrue(!WebOrderPageParser.isValidShippingAddress("您的订单正在派送至上海市浦东新区张江路88号"))
        assertTrue(WebOrderPageParser.isValidShippingAddress("广东省深圳市南山区科技路88号（李先生 138****1234）"))
    }

    @Test
    fun parsesJdRelativeBucketImageAndDomFallbackImageLine() {
        assertEquals(
            "https://img10.360buyimg.com/n0/jfs/t1/123/456/789.jpg",
            WebOrderPageParser.normalizeImageUrl("/n0/jfs/t1/123/456/789.jpg!cc_120x120.avif"),
        )
        val result = WebOrderPageParser.parse(
            ShoppingPlatform.JD,
            listOf(
                """订单号：3644290014272099
2026-11-29 10:00:00
得力中性笔 12支装
图片: //img10.360buyimg.com/n1/s120x120_jfs/t1/999/111/222.jpg.dpg
实付款 ¥27.90
已发货""",
            ),
            zone,
        )
        assertEquals(1, result.parsedCount)
        val order = OrderCsvImporter.parse(result.csv, zone).orders.single()
        assertEquals("https://img10.360buyimg.com/n1/s120x120_jfs/t1/999/111/222.jpg", order.items.single().imageUrl)
    }

    @Test
    fun parseCombinedUsesPerOrderDomImageWhenJdStructuredImageIsSharedAcrossProducts() {
        val sharedImage = "https://img12.360buyimg.com/n1/jfs/t1/shared.png"
        val structured = (1..3).map { index ->
            StructuredWebOrder(
                orderId = "JD2026113000$index",
                title = "不同商品$index",
                amount = "¥29.90",
                status = "已完成",
                createdAt = "2026-11-30 10:00:00",
                imageUrl = sharedImage,
            )
        }
        val domFallback = (1..3).map { index ->
            "订单号：JD2026113000$index\n图片：https://img12.360buyimg.com/n1/product$index.jpg"
        }

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, structured, domFallback, zone)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders

        assertEquals(3, orders.size)
        orders.forEachIndexed { index, order ->
            assertEquals("https://img12.360buyimg.com/n1/product${index + 1}.jpg", order.items.single().imageUrl)
        }
    }

    @Test
    fun parseCombinedClearsJdImageSharedAcrossDifferentProductsWhenDomImageIsMissing() {
        val sharedImage = "https://img12.360buyimg.com/n1/jfs/t1/shared.png"
        val structured = (1..3).map { index ->
            StructuredWebOrder(
                orderId = "JD2026113100$index",
                title = "不同商品$index",
                amount = "¥29.90",
                status = "已完成",
                createdAt = "2026-11-30 10:00:00",
                imageUrl = sharedImage,
            )
        }

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, structured, emptyList(), zone)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders

        assertEquals(3, orders.size)
        assertTrue(orders.all { it.items.single().imageUrl == null })
    }

    @Test
    fun rejectsAddressesAndDeliveryNoticesAsStructuredProductTitles() {
        val invalidTitles = listOf(
            "浙江省杭州市西湖区文三路100号",
            "您的订单已送达浙江省杭州市西湖区文三路100号",
            "收货地址：测试路100号",
            "测试路100号",
            "上海浦东新区测试路100号",
        )
        val structured = invalidTitles.mapIndexed { index, title ->
            StructuredWebOrder(
                orderId = "JD20261130010$index",
                title = title,
                amount = "¥29.90",
                status = "已完成",
                createdAt = "2026-11-30 10:00:00",
            )
        }

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, structured, emptyList(), zone)

        assertEquals(0, result.parsedCount)
        assertEquals(invalidTitles.size, result.skippedCount)
    }

    @Test
    fun keepsStructuredProductTitlesWithAddressCharactersAndEnglishNames() {
        val titles = listOf(
            "三层大号收纳盒",
            "双层大号保温杯",
            "路由器信号放大器",
            "小区室外监控摄像头",
            "iPhone 16 Pro",
            "Google Pixel 9",
        )
        val structured = titles.mapIndexed { index, title ->
            StructuredWebOrder(
                orderId = "TB20261201020$index",
                title = title,
                amount = "¥29.90",
                status = "已完成",
                createdAt = "2026-12-01 10:00:00",
            )
        }

        val result = WebOrderPageParser.parseCombined(ShoppingPlatform.TAOBAO, structured, emptyList(), zone)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders

        assertEquals(titles, orders.map { it.title })
        assertEquals(0, result.skippedCount)
    }

    @Test
    fun keepsDomProductTitlesWithAddressCharactersAndStillRejectsBareCodes() {
        val titles = listOf("三层大号收纳盒", "双层大号保温杯", "路由器信号放大器", "小区室外监控摄像头")
        val titleLines = titles.flatMap { listOf(it, "商品名称：$it") } + listOf("商品名称：iPhone 16 Pro", "ABC123456789")
        val blocks = titleLines.mapIndexed { index, title ->
            "订单号：TB20261201030$index\n2026-12-01 10:00:00\n$title\n实付款 ¥29.90\n已完成"
        }

        val result = WebOrderPageParser.parse(ShoppingPlatform.TAOBAO, blocks, zone)
        val orders = OrderCsvImporter.parse(result.csv, zone).orders

        assertEquals(titles.flatMap { listOf(it, it) } + "iPhone 16 Pro", orders.map { it.title })
        assertEquals(1, result.skippedCount)
    }

    @Test
    fun rejectsAddressAndDeliveryNoticeDomTitlesButKeepsNormalProductTitle() {
        val blocks = listOf(
            """订单号：JD202611300101
2026-11-30 10:00:00
商品名称：浙江省杭州市西湖区文三路100号
实付款 ¥29.90
已完成""",
            """订单号：JD202611300102
2026-11-30 10:00:00
您的订单已送达浙江省杭州市西湖区文三路100号
实付款 ¥39.90
已完成""",
            """订单号：JD202611300103
2026-11-30 10:00:00
智能物流收纳箱
实付款 ¥49.90
已完成""",
        )

        val result = WebOrderPageParser.parse(ShoppingPlatform.JD, blocks, zone)
        val imported = OrderCsvImporter.parse(result.csv, zone).orders

        assertEquals(1, imported.size)
        assertEquals("智能物流收纳箱", imported.single().title)
    }

    @Test
    fun fenHangShouHuoDiZhiYuTuiHuoDiZhiFenLi() {
        val wenBen = """
            退货地址：广东省深圳市南山区示例路5号
            收货信息
            张* 138****0000
            浙江省 杭州市 西湖区
            文三路100号 2栋302室
            复制
            商品总价 ¥159.00
        """.trimIndent()
        assertEquals("浙江省 杭州市 西湖区 文三路100号 2栋302室（张* 138****0000）",
            WebOrderPageParser.extractDomShippingAddress(wenBen, "JD123456", ""))
        for (hang in listOf("退货地址\n广东省深圳市南山区示例路5号", "商品：城市街道积木模型", "杭州市西湖区转运中心已到达", "退货地址：广东省深圳市南山区示例路5号")) {
            assertEquals("", WebOrderPageParser.extractDomShippingAddress(hang, "JD123456", ""))
        }
    }

    @Test
    fun shiFuYouXianBingBuQuanGuiGe() {
        val kuai = "订单号：JD123456\n2026-12-12 12:00\n商品：无线耳机\n规格：珍珠白\n数量：3\n商品总价 ¥159.00\n实付金额 ¥129.00\n待发货"
        val jieGuo = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, emptyList(), listOf(kuai), zone)
        assertEquals(12900L, OrderCsvImporter.parse(jieGuo.csv, zone).orders.single().totalAmountFen)
        val yuan = StructuredWebOrder(orderId = "JD123456", title = "无线耳机", amount = "159.00", status = "待发货", createdAt = "2026-12-12 12:00")
        val heBing = WebOrderPageParser.parseCombined(ShoppingPlatform.JD, listOf(yuan), listOf(kuai), zone)
        val dingDan = OrderCsvImporter.parse(heBing.csv, zone).orders.single()
        assertEquals(12900L, dingDan.totalAmountFen)
        assertEquals("珍珠白", dingDan.items.single().variant)
        assertEquals(3, dingDan.items.single().quantity)
    }

    @Test
    fun guoLvFeiShangPinTu() {
        val kuai = "图片：https://cdn.example/shop-logo.png\n图片：https://cdn.example/avatar/01.jpg\n图片：//cdn.example/item.jpg?a=1&amp;b=2"
        assertEquals("https://cdn.example/item.jpg?a=1&b=2", WebOrderPageParser.extractDomImageUrl(kuai))
    }
}
