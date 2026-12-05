package com.example.shoppinghub.data.capture

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

private class MutableTestClock(
    private var current: Instant,
) : Clock() {
    override fun getZone(): ZoneId = ZoneId.of("UTC")
    override fun withZone(zone: ZoneId): Clock = this
    override fun instant(): Instant = current
    fun advanceSeconds(seconds: Long) {
        current = current.plusSeconds(seconds)
    }
}

class CheckoutCaptureEngineTest {

    @Test
    fun capturesCheckoutSnapshotAndCommitsImmediatelyOnWeChatPaySuccess() {
        val clock = MutableTestClock(Instant.parse("2026-11-28T10:00:00Z"))
        val engine = CheckoutCaptureEngine(clock)

        // 阶段 1：拼多多确认订单页只暂存内存，不直接入库
        val checkoutResult = engine.onScreenContent(
            packageName = "com.xunmeng.pinduoduo",
            className = "com.xunmeng.pinduoduo.ui.activity.OrderConfirmActivity",
            rawLines = listOf(
                "确认订单",
                "收货地址：浙江省杭州市西湖区文三路100号1号楼201室",
                "张三 138****1234",
                "官方旗舰店",
                "降噪蓝牙无线耳机主动降噪版",
                "规格：黑色; 标配版",
                "x2",
                "运费险已赠送",
                "实付款 ¥199.00",
                "立即支付",
            ),
        )
        assertNull(checkoutResult)
        assertEquals(1, engine.pendingCountForTest())

        // 阶段 2：10 秒后微信支付成功页出现，立即配对并生成待发货订单
        clock.advanceSeconds(10)
        val paidOrder = engine.onScreenContent(
            packageName = "com.tencent.mm",
            className = "com.tencent.mm.plugin.wallet_core.ui.WalletPaySuccessUI",
            rawLines = listOf(
                "支付成功",
                "拼多多平台商户",
                "¥199.00",
                "交易单号：420000249920261128123456",
                "完成",
            ),
        )

        assertNotNull(paidOrder)
        assertEquals(ShoppingPlatform.PDD, paidOrder!!.platform)
        assertEquals("降噪蓝牙无线耳机主动降噪版", paidOrder.title)
        assertEquals("黑色; 标配版", paidOrder.items.single().variant)
        assertEquals(2, paidOrder.items.single().quantity)
        assertEquals(19900L, paidOrder.totalAmountFen)
        assertEquals(OrderStatus.TO_SHIP, paidOrder.status)
        assertEquals("浙江省杭州市西湖区文三路100号1号楼201室", paidOrder.shippingAddress)
        assertEquals("420000249920261128123456", paidOrder.transactionId)
        assertEquals(0, engine.pendingCountForTest())

        // 重复的支付通知和同页重刷应被幂等防重过滤
        clock.advanceSeconds(3)
        val dupNotify = engine.onPaymentNotification(
            packageName = "com.tencent.mm",
            title = "微信支付",
            text = "微信支付收款199.00元（拼多多平台商户）付款成功 交易单号：420000249920261128123456",
        )
        assertNull(dupNotify)
    }

    @Test
    fun paymentNotificationCommitsPendingCheckoutWhenCashierScreenWasMissed() {
        val clock = MutableTestClock(Instant.parse("2026-11-28T11:00:00Z"))
        val engine = CheckoutCaptureEngine(clock)

        assertNull(
            engine.onScreenContent(
                packageName = "com.taobao.taobao",
                className = "com.taobao.android.purchase.TBBuyActivity",
                rawLines = listOf(
                    "确认订单",
                    "机械键盘客制化无线三模",
                    "颜色分类：白灰茶轴",
                    "合计：¥299.00",
                    "提交订单",
                ),
            ),
        )

        clock.advanceSeconds(15)
        val notifiedOrder = engine.onPaymentNotification(
            packageName = "com.eg.android.AlipayGphone",
            title = "支付宝通知",
            text = "你已成功付款299.00元给淘宝网商户",
        )

        assertNotNull(notifiedOrder)
        assertEquals(ShoppingPlatform.TAOBAO, notifiedOrder!!.platform)
        assertEquals("机械键盘客制化无线三模", notifiedOrder.title)
        assertEquals("白灰茶轴", notifiedOrder.items.single().variant)
        assertEquals(29900L, notifiedOrder.totalAmountFen)
        assertEquals(OrderStatus.TO_SHIP, notifiedOrder.status)
    }

    @Test
    fun ignoresExpiredCheckoutSnapshotAndNonEcommercePaymentNotification() {
        val clock = MutableTestClock(Instant.parse("2026-11-28T12:00:00Z"))
        val engine = CheckoutCaptureEngine(clock)

        engine.onScreenContent(
            packageName = "com.jingdong.app.mall",
            className = "com.jd.lib.settlement.SettlementActivity",
            rawLines = listOf(
                "填写订单",
                "固体硬盘NVMe 2TB",
                "应付总额：¥699.00",
                "提交订单",
            ),
        )
        assertEquals(1, engine.pendingCountForTest())

        // 超过 5 分钟未支付，快照过期失效
        clock.advanceSeconds(360)
        assertEquals(0, engine.pendingCountForTest())

        // 普通线下扫码付款通知不应误记为网购订单
        val offlinePay = engine.onPaymentNotification(
            packageName = "com.tencent.mm",
            title = "微信支付",
            text = "付款成功 ¥28.50 楼下便利店",
        )
        assertNull(offlinePay)
    }

    @Test
    fun ignoresWeChatChatSurfaceEvenWithPriceAndOrderWords() {
        val clock = MutableTestClock(Instant.parse("2026-11-28T13:00:00Z"))
        val engine = CheckoutCaptureEngine(clock)

        val chatResult = engine.onScreenContent(
            packageName = "com.tencent.mm",
            className = "com.tencent.mm.ui.chatting.ChattingUI",
            rawLines = listOf(
                "张三",
                "我刚在淘宝付款成功买了东西 ¥199.00",
                "你要不要也买一个？",
            ),
        )
        assertNull(chatResult)
    }

    @Test
    fun stationDeliveryIsPendingPickupEvenWhenPlatformSaysDelivered() {
        val engine = CheckoutCaptureEngine(MutableTestClock(Instant.parse("2026-12-01T03:00:00Z")))
        val captured = engine.onScreenContent(
            packageName = "com.taobao.taobao",
            className = "com.taobao.OrderDetailActivity",
            rawLines = listOf(
                "订单详情",
                "已签收",
                "包裹已暂存至西安市科技路100号菜鸟驿站，请及时取件",
                "无线蓝牙耳机",
                "实付款 ¥199.00",
                "订单编号：TB202612010001",
                "快递公司：中通快递",
                "运单号：78123456789012",
            ),
        )

        assertNotNull(captured)
        assertEquals("待签收", captured!!.status.label)
        assertEquals("西安市科技路100号菜鸟驿站", captured.pickupStation)
        assertNull(captured.pickupCode)
    }

    @Test
    fun ordinaryAwaitingReceiptIsStillShipping() {
        val engine = CheckoutCaptureEngine(MutableTestClock(Instant.parse("2026-12-01T03:00:00Z")))
        val captured = engine.onScreenContent(
            packageName = "com.taobao.taobao",
            className = "com.taobao.OrderDetailActivity",
            rawLines = listOf(
                "订单详情",
                "待收货",
                "快件已到达西安转运中心",
                "无线蓝牙耳机",
                "实付款 ¥199.00",
                "订单编号：TB202612010002",
                "快递公司：中通快递",
                "运单号：78123456789013",
            ),
        )

        assertNotNull(captured)
        assertEquals(OrderStatus.SHIPPING, captured!!.status)
    }

    @Test
    fun extractsOrderNumberAndTrackingFromOrderDetailScreen() {
        val clock = MutableTestClock(Instant.parse("2026-11-28T14:00:00Z"))
        val engine = CheckoutCaptureEngine(clock)

        val detailOrder = engine.onScreenContent(
            packageName = "com.ss.android.ugc.aweme",
            className = "com.bytedance.ecommerce.OrderDetailActivity",
            rawLines = listOf(
                "订单详情",
                "卖家已发货",
                "便携咖啡手摇磨豆机",
                "规格：钛金磨芯",
                "实付款 ¥158.00",
                "订单编号：DY20261128990011",
                "快递公司：顺丰速运",
                "运单号：SF1234567890123",
            ),
        )

        assertNotNull(detailOrder)
        assertEquals(ShoppingPlatform.DOUYIN, detailOrder!!.platform)
        assertEquals("DY20261128990011", detailOrder.orderNumber)
        assertEquals("便携咖啡手摇磨豆机", detailOrder.title)
        assertEquals("顺丰速运", detailOrder.carrier)
        assertEquals("SF1234567890123", detailOrder.trackingNo)
        assertEquals(OrderStatus.SHIPPING, detailOrder.status)
    }

    @Test
    fun filtersPddMarketingNoiseAndBindsProductImageBoundsAndCutsRecommendations() {
        val clock = MutableTestClock(Instant.parse("2026-11-29T06:00:00Z"))
        val engine = CheckoutCaptureEngine(clock)

        val nodes = listOf(
            CapturedScreenNode("订单详情", ScreenBounds(20, 120, 300, 170)),
            CapturedScreenNode("待发货", ScreenBounds(20, 180, 200, 230)),
            CapturedScreenNode("订单号：261129-1234567890123", ScreenBounds(20, 240, 700, 280)),
            CapturedScreenNode("发起了拼单，在等你一起拼哦", ScreenBounds(20, 290, 800, 340)),
            CapturedScreenNode("", ScreenBounds(30, 360, 210, 540), className = "android.widget.ImageView", isImage = true),
            CapturedScreenNode("认养一头牛全脂纯牛奶250ml*24盒整箱", ScreenBounds(230, 360, 960, 420)),
            CapturedScreenNode("规格：24盒整箱装", ScreenBounds(230, 430, 600, 470)),
            CapturedScreenNode("x1", ScreenBounds(900, 430, 980, 470)),
            CapturedScreenNode("实付款 ¥58.90", ScreenBounds(600, 480, 980, 530)),
            CapturedScreenNode("34.29万人评价#常温乳制品是正品", ScreenBounds(40, 560, 820, 600)),
            CapturedScreenNode("1小时内下单最快明天达", ScreenBounds(40, 610, 700, 650)),
            CapturedScreenNode(", 后天未送达必赔", ScreenBounds(40, 660, 600, 700)),
            CapturedScreenNode("3天内热销445件", ScreenBounds(40, 710, 500, 750)),
            CapturedScreenNode("猜你喜欢", ScreenBounds(300, 820, 700, 870)),
            CapturedScreenNode("底部推荐干扰商品不要抓取", ScreenBounds(40, 900, 800, 960)),
            CapturedScreenNode("¥19.90", ScreenBounds(40, 970, 200, 1010)),
        )

        val result = engine.onScreenNodes(
            packageName = "com.xunmeng.pinduoduo",
            className = "com.xunmeng.pinduoduo.ui.activity.OrderDetailActivity",
            nodes = nodes,
            screenWidth = 1080,
            screenHeight = 2400,
        )

        assertNotNull(result)
        assertEquals(1, result!!.items.size)
        assertEquals("认养一头牛全脂纯牛奶250ml*24盒整箱", result.title)
        assertEquals("24盒整箱装", result.items.single().variant)
        assertEquals(5890L, result.totalAmountFen)
        assertEquals(ScreenBounds(30, 360, 210, 540), result.productImageBounds)

        // 纯营销噪音且无金额与有效商品时不入库
        clock.advanceSeconds(20)
        val noiseOnly = engine.onScreenNodes(
            packageName = "com.xunmeng.pinduoduo",
            className = "com.xunmeng.pinduoduo.ui.activity.ShareActivity",
            nodes = listOf(
                CapturedScreenNode("拼单成功"),
                CapturedScreenNode("发起了拼单，在等你一起拼哦"),
                CapturedScreenNode("34.29万人评价#常温乳制品是正品"),
                CapturedScreenNode("1小时内下单最快明天达"),
                CapturedScreenNode(", 后天未送达必赔"),
                CapturedScreenNode("3天内热销445件"),
            ),
        )
        assertNull(noiseOnly)
    }

    @Test
    fun capturesFullDetailsAndLogisticsTracesFromPddDetailAndExpressPages() {
        val clock = MutableTestClock(Instant.parse("2026-11-29T09:31:00Z"))
        val engine = CheckoutCaptureEngine(clock)

        // 模拟图 1：拼多多订单详情页（含角标、拆行实付、无标签跨行地址、物流动态）
        val detailCaptured = engine.onScreenNodes(
            packageName = "com.xunmeng.pinduoduo",
            className = "com.xunmeng.pinduoduo.ui.activity.OrderDetailActivity",
            nodes = listOf(
                CapturedScreenNode("运输中 承诺后天送达"),
                CapturedScreenNode("【黔南布依族苗族自治州】快件已发往 西安市"),
                CapturedScreenNode("今天 17:06:03"),
                CapturedScreenNode("张伟 156****6129 陕西省西安市未央区"),
                CapturedScreenNode("凤城八路100号阳光小区3栋1单元101室"),
                CapturedScreenNode("伊利志纯乳业专卖店"),
                CapturedScreenNode("百亿补贴 品牌 伊利【2提】11月伊利安慕希黄桃燕麦酸奶200g*8盒整箱"),
                CapturedScreenNode("11月安慕希黄桃燕麦200g*8盒*2提"),
                CapturedScreenNode("¥62"),
                CapturedScreenNode("x1"),
                CapturedScreenNode("7天价保"),
                CapturedScreenNode("实付:"),
                CapturedScreenNode("¥58"),
                CapturedScreenNode(".81"),
                CapturedScreenNode("订单编号: 261129-590987654321"),
            ),
        )

        assertNotNull(detailCaptured)
        assertEquals(ShoppingPlatform.PDD, detailCaptured!!.platform)
        assertEquals("261129-590987654321", detailCaptured.orderNumber)
        assertEquals(5881L, detailCaptured.totalAmountFen)
        assertEquals("伊利【2提】11月伊利安慕希黄桃燕麦酸奶200g*8盒整箱", detailCaptured.title)
        assertEquals("11月安慕希黄桃燕麦200g*8盒*2提", detailCaptured.items.single().variant)
        assertEquals(
            "陕西省西安市未央区凤城八路100号阳光小区3栋1单元101室（张伟 156****6129）",
            detailCaptured.shippingAddress,
        )
        assertEquals(OrderStatus.SHIPPING, detailCaptured.status)
        assertEquals(1, detailCaptured.events.size)
        assertEquals(
            "【黔南布依族苗族自治州】快件已发往 西安市（承诺后天送达）",
            detailCaptured.events.single().description,
        )

        // 模拟图 2：拼多多查看物流页（无商品与价格，仅包含中通单号、轨迹、明文地址与订单编号）
        clock.advanceSeconds(20)
        val expressCaptured = engine.onScreenNodes(
            packageName = "com.xunmeng.pinduoduo",
            className = "com.xunmeng.pinduoduo.ui.activity.ExpressDetailActivity",
            nodes = listOf(
                CapturedScreenNode("物流服务"),
                CapturedScreenNode("预计19小时内到西安市"),
                CapturedScreenNode("中通快递: 79164123456789"),
                CapturedScreenNode("运输中 今天 17:06:03"),
                CapturedScreenNode("【黔南布依族苗族自治州】快件已发往 西安市转运中心"),
                CapturedScreenNode("收货地址: 陕西省西安市未央区凤城八路100号"),
                CapturedScreenNode("订单编号: 261129-590987654321"),
            ),
        )

        assertNotNull(expressCaptured)
        assertEquals("261129-590987654321", expressCaptured!!.orderNumber)
        assertEquals("中通快递", expressCaptured.carrier)
        assertEquals("79164123456789", expressCaptured.trackingNo)
        assertEquals("陕西省西安市未央区凤城八路100号", expressCaptured.shippingAddress)
        assertEquals(1, expressCaptured.events.size)
        assertEquals("【黔南布依族苗族自治州】快件已发往 西安市转运中心（预计19小时内到西安市）", expressCaptured.events.single().description)
    }

    @Test
    fun doesNotTreatAddressLikeLogisticsTraceAsShippingAddress() {
        val engine = CheckoutCaptureEngine(MutableTestClock(Instant.parse("2026-12-01T09:00:00Z")))

        val captured = engine.onScreenContent(
            packageName = "com.jingdong.app.mall",
            className = "com.jd.mrd.mobile.orderdetail.OrderDetailActivity",
            rawLines = listOf(
                "订单详情",
                "订单编号：JD2026120100123456",
                "订单状态：运输中",
                "无线降噪耳机保护壳",
                "实付款：¥29.90",
                "陕西省西安市未央区凤城八路100号，包裹已到达转运中心",
            ),
        )

        assertNotNull(captured)
        assertEquals("无线降噪耳机保护壳", captured!!.title)
        assertEquals(null, captured.shippingAddress)
    }

    @Test
    fun doesNotGuessPaidAmountFromSeveralUnlabeledPrices() {
        val engine = CheckoutCaptureEngine(MutableTestClock(Instant.parse("2026-12-01T10:00:00Z")))

        engine.onScreenContent(
            packageName = "com.xunmeng.pinduoduo",
            className = "com.xunmeng.pinduoduo.ui.activity.OrderConfirmActivity",
            rawLines = listOf(
                "确认订单",
                "无线耳机保护壳",
                "¥128.00",
                "优惠券 -¥29.00",
                "¥99.00",
                "提交订单",
            ),
        )

        assertEquals(0, engine.pendingCountForTest())
    }
}
