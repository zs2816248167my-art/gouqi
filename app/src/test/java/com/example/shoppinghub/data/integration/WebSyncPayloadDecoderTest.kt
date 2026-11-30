package com.example.shoppinghub.data.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class WebSyncPayloadDecoderTest {
    @Test
    fun missingAndMalformedTraceTimesAreNotInvented() {
        listOf(
            "", "时间待更新", "2026-13-30 12:30:00", "2026-02-30 12:30:00",
            "2025-11-30 12:30:001", "今天 12:30:001", "11-30 12:30:001", "-1", "0",
        ).forEach { raw ->
            assertNull("不应给无效时间补上当前时间：$raw", WebSyncPayloadDecoder.parseTraceTimestamp(raw, zone))
        }
    }

    @Test
    fun traceTimesKeepThePlatformsActualTimestamp() {
        assertEquals(
            Instant.parse("2026-11-30T05:48:19Z"),
            WebSyncPayloadDecoder.parseTraceTimestamp("2026-11-30 13:48:19", zone),
        )
        assertEquals(
            Instant.parse("2026-11-30T05:48:19Z"),
            WebSyncPayloadDecoder.parseTraceTimestamp("2026-11-30T05:48:19Z", zone),
        )
    }

    @Test
    fun productRecommendationsAreDistinguishedFromBracketedCityTraces() {
        listOf(
            "【海底捞】11月新货牛油火锅面127g桶装速食夜宵免煮冲泡即食速食（承诺明天送达）",
            "【新口味】百事可乐开心果巧克力味330ml*4罐无糖可乐汽水包邮",
            "【顺丰】四川大凉山草莓新鲜露天草莓新鲜水果红颜草莓鲜香甜软糯【15天内发货】",
            "【2提】11月伊利安慕希黄桃燕麦酸奶200g*8盒整箱营养",
            "猜你喜欢",
        ).forEach { text -> assertTrue(text, WebSyncPayloadDecoder.isRecommendationText(text)) }

        listOf(
            "【西安市】快件已发往 西安北三环分部，如遇问题请致电【客服热线：95311】",
            "【北京市】包裹已由家人签收",
            "Shipment departed from sorting center",
            "快递员说明：请在工作时间联系前台",
            "用户备注：周末到楼下取件",
            "【西安市】您的生鲜水果发生破损，客服正在联系收件人处理",
            "【温馨提示】酸奶请及时冷藏",
            "【备注】酸奶放在小区门口",
        ).forEach { text -> assertFalse(text, WebSyncPayloadDecoder.isRecommendationText(text)) }
    }

    private val zone = ZoneId.of("Asia/Shanghai")
}
