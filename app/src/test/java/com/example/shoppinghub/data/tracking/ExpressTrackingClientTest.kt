package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.OrderStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class ExpressTrackingClientTest {
    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun computesExpectedKuaidi100AndKdniaoSignatures() {
        val k100 = ExpressTrackingClient.signKuaidi100("""{"com":"shunfeng","num":"SF123"}""", "secretKey", "cust123")
        assertEquals(32, k100.length)
        assertEquals(k100.uppercase(), k100)

        val kdniao = ExpressTrackingClient.signKdniao("""{"LogisticCode":"SF123"}""", "appKey")
        assertTrue(kdniao.isNotBlank())
    }

    @Test
    fun parsesKuaidi100AndKdniaoTimelines() {
        val k100Json = """
            {
              "status": "200",
              "state": "3",
              "data": [
                {"ftime": "2026-11-26 14:20:00", "context": "已签收，签收人：本人", "areaName": "杭州"},
                {"ftime": "2026-11-26 09:00:00", "context": "派送中", "areaName": "杭州"}
              ]
            }
        """.trimIndent()
        val k100Result = ExpressTrackingClient.parseKuaidi100Response(k100Json, "顺丰速运", "SF123", zone)
        assertTrue(k100Result.success)
        assertEquals(OrderStatus.DELIVERED, k100Result.suggestedStatus)
        assertEquals(2, k100Result.shipment?.events?.size)
        assertEquals("已签收，签收人：本人", k100Result.shipment?.events?.first()?.description)

        val kdniaoJson = """
            {
              "Success": true,
              "State": "2",
              "Traces": [
                {"AcceptTime": "2026-11-26 10:00:00", "AcceptStation": "到达分拣中心", "Location": "上海"}
              ]
            }
        """.trimIndent()
        val kdniaoResult = ExpressTrackingClient.parseKdniaoResponse(kdniaoJson, "中通快递", "781234567890", zone)
        assertTrue(kdniaoResult.success)
        assertEquals(OrderStatus.SHIPPING, kdniaoResult.suggestedStatus)
        assertEquals("到达分拣中心", kdniaoResult.shipment?.events?.single()?.description)

        val failed = ExpressTrackingClient.parseKdniaoResponse("""{"Success":false,"Reason":"签名错误"}""", "中通", "7812", zone)
        assertFalse(failed.success)
        assertEquals("签名错误", failed.errorMessage)
    }
}
