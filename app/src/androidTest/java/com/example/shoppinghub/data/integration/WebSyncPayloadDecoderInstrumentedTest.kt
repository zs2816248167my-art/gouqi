package com.example.shoppinghub.data.integration

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class WebSyncPayloadDecoderInstrumentedTest {
    @Test
    fun decodingDropsRecommendedProductsAndUndatedTextButKeepsRealTraces() {
        val trace = "【西安市】快件已发往 西安北三环分部"
        val events = JSONArray()
            .put(event("【新口味】百事可乐330ml*4罐包邮", "2026-11-30 13:50:00"))
            .put(event("【顺丰】草莓新鲜水果【15天内发货】", "2026-11-30 13:50:00"))
            .put(event("【海底捞】火锅面127g桶装速食", ""))
            .put(event("请查看商品详情", ""))
            .put(event("包裹已到达转运中心", "无效时间"))
            .put(event(trace, "2026-11-30 13:48:19"))
            .put(event("Shipment departed from sorting center", "2026-11-30T05:00:00Z"))

        val decoded = WebSyncPayloadDecoder.parseShipmentEvents(events, ZoneId.of("Asia/Shanghai"))

        assertEquals(listOf(trace, "Shipment departed from sorting center"), decoded.map { it.description })
        assertEquals(Instant.parse("2026-11-30T05:48:19Z"), decoded.first().occurredAt)
    }

    private fun event(description: String, time: String): JSONObject = JSONObject()
        .put("context", description)
        .put("time", time)
}
