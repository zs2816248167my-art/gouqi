package com.example.shoppinghub.data.importer

import com.example.shoppinghub.data.capture.ScreenBounds
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class ScreenshotOrderParserTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val fixedNow = Instant.parse("2026-11-29T10:00:00Z")

    @Test
    fun autoDetectsPddScreenshotWithSplitPriceAndMultiLineMaskedAddress() {
        val lines = listOf(
            OcrTextLine("拼单成功，等待卖家发货", ScreenBounds(40, 180, 500, 230)),
            OcrTextLine("张**", ScreenBounds(80, 290, 160, 330)),
            OcrTextLine("138****5678", ScreenBounds(180, 290, 420, 330)),
            OcrTextLine("广东省广州市天河区", ScreenBounds(80, 340, 480, 385)),
            OcrTextLine("天河路100号****", ScreenBounds(80, 390, 450, 430)),
            OcrTextLine("全脂纯牛奶250ml整箱24盒装", ScreenBounds(260, 520, 950, 580)),
            OcrTextLine("原味24盒装", ScreenBounds(260, 595, 520, 635)),
            OcrTextLine("×2", ScreenBounds(920, 595, 980, 635)),
            OcrTextLine("实付:", ScreenBounds(560, 720, 650, 765)),
            OcrTextLine("¥58", ScreenBounds(665, 720, 740, 765)),
            OcrTextLine(".81", ScreenBounds(745, 728, 810, 765)),
            OcrTextLine("订单编号：261129-123456789012345", ScreenBounds(60, 860, 720, 900)),
            OcrTextLine("下单时间：2026-11-29 14:20:05", ScreenBounds(60, 910, 660, 950)),
            OcrTextLine("拼多多官方客服", ScreenBounds(80, 1020, 400, 1060)),
        )

        val parsed = ScreenshotOrderParser.parse(
            lines = lines,
            selectedPlatform = null,
            imageWidth = 1080,
            imageHeight = 2400,
            now = fixedNow,
            zoneId = zone,
        )

        assertEquals(ShoppingPlatform.PDD, parsed.platform)
        assertTrue(parsed.platformAutoDetected)
        assertEquals("261129-123456789012345", parsed.orderNumber)
        assertEquals("全脂纯牛奶250ml整箱24盒装", parsed.title)
        assertEquals("原味24盒装", parsed.variant)
        assertEquals(2, parsed.quantity)
        assertEquals(5881L, parsed.totalAmountFen)
        assertEquals(OrderStatus.TO_SHIP, parsed.status)
        assertEquals("广东省广州市天河区 天河路100号****（张** 138****5678）", parsed.shippingAddress)
        assertNotNull(parsed.productImageCropRect)
    }

    @Test
    fun respectsManualPlatformOverrideAndExtractsTaobaoLogistics() {
        val lines = listOf(
            OcrTextLine("卖家已发货"),
            OcrTextLine("无线降噪蓝牙耳机"),
            OcrTextLine("颜色分类：曜石黑 降噪版"),
            OcrTextLine("实付款 ¥299.00"),
            OcrTextLine("订单编号：298877665544332211"),
            OcrTextLine("中通快递：78123456789012"),
            OcrTextLine("2026-11-28 19:30:00 快件已到达杭州转运中心"),
            OcrTextLine("收货地址：浙江省杭州市西湖区文三路100号"),
        )

        val autoParsed = ScreenshotOrderParser.parse(lines, selectedPlatform = null, now = fixedNow, zoneId = zone)
        assertEquals(ShoppingPlatform.TAOBAO, autoParsed.platform)
        assertTrue(autoParsed.platformAutoDetected)

        val manualParsed = ScreenshotOrderParser.parse(
            lines = lines,
            selectedPlatform = ShoppingPlatform.TMALL,
            now = fixedNow,
            zoneId = zone,
        )
        assertEquals(ShoppingPlatform.TMALL, manualParsed.platform)
        assertFalse(manualParsed.platformAutoDetected)
        assertEquals("298877665544332211", manualParsed.orderNumber)
        assertEquals("78123456789012", manualParsed.trackingNo)
        assertEquals("中通快递", manualParsed.carrier)
        assertEquals(29900L, manualParsed.totalAmountFen)
        assertEquals(OrderStatus.SHIPPING, manualParsed.status)
        assertEquals(1, manualParsed.events.size)
        assertEquals("浙江省杭州市西湖区文三路100号", manualParsed.shippingAddress)
    }

    @Test
    fun detectsRefundedAndCanceledScreenshotOrderStatuses() {
        val refunded = ScreenshotOrderParser.parse(
            lines = listOf(
                OcrTextLine("京东自营"),
                OcrTextLine("无线鼠标"),
                OcrTextLine("实付款：¥99.00"),
                OcrTextLine("订单编号：JDREFUND123456"),
                OcrTextLine("已退款"),
            ),
            selectedPlatform = ShoppingPlatform.JD,
            now = fixedNow,
            zoneId = zone,
        )
        val canceled = ScreenshotOrderParser.parse(
            lines = listOf(
                OcrTextLine("京东商城"),
                OcrTextLine("手机支架"),
                OcrTextLine("实付款：¥29.00"),
                OcrTextLine("订单编号：JDCANCEL123456"),
                OcrTextLine("交易关闭"),
            ),
            selectedPlatform = ShoppingPlatform.JD,
            now = fixedNow,
            zoneId = zone,
        )

        assertEquals(OrderStatus.REFUNDED, refunded.status)
        assertEquals(OrderStatus.CANCELED, canceled.status)
    }

    @Test
    fun classifiesStandaloneExpressScreenshotAsOtherInsteadOfTaobao() {
        val lines = listOf(
            OcrTextLine("顺丰速运物流详情"),
            OcrTextLine("运单号：SF1234567890123"),
            OcrTextLine("包裹已暂存至阳光花园3栋菜鸟驿站，取件码：12-3-4567"),
        )

        val parsed = ScreenshotOrderParser.parse(lines, selectedPlatform = null, now = fixedNow, zoneId = zone)
        assertEquals(ShoppingPlatform.OTHER, parsed.platform)
        assertEquals("顺丰速运", parsed.carrier)
        assertEquals("SF1234567890123", parsed.trackingNo)
        assertEquals("12-3-4567", parsed.pickupCode)
        assertEquals("阳光花园3栋菜鸟驿站", parsed.pickupStation)
        assertEquals(OrderStatus.PENDING_PICKUP, parsed.status)
    }

    @Test
    fun autoDetectsJdAndDouyinScreenshots() {
        val jdParsed = ScreenshotOrderParser.parse(
            listOf(
                OcrTextLine("京东自营"),
                OcrTextLine("机械键盘 87键"),
                OcrTextLine("实付 ¥199.00"),
                OcrTextLine("订单号：3644290000998095"),
                OcrTextLine("京东物流 JDX1234567890"),
                OcrTextLine("已完成"),
            ),
            selectedPlatform = null,
            now = fixedNow,
            zoneId = zone,
        )
        assertEquals(ShoppingPlatform.JD, jdParsed.platform)
        assertEquals(OrderStatus.DELIVERED, jdParsed.status)
        assertEquals("JDX1234567890", jdParsed.trackingNo)

        val dyParsed = ScreenshotOrderParser.parse(
            listOf(
                OcrTextLine("抖音商城 · 安心购"),
                OcrTextLine("防晒冰袖两双装"),
                OcrTextLine("实付：¥19.90"),
                OcrTextLine("订单号：6988776655443322"),
                OcrTextLine("待收货"),
            ),
            selectedPlatform = null,
            now = fixedNow,
            zoneId = zone,
        )
        assertEquals(ShoppingPlatform.DOUYIN, dyParsed.platform)
        assertEquals(OrderStatus.SHIPPING, dyParsed.status)
        assertEquals(1990L, dyParsed.totalAmountFen)
    }
}
