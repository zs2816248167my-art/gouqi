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

    @Test
    fun extractsPickupCodeAndDetailedStationFromExpressTracesAndFixesProxyStatus() {
        val k100ProxyJson = """
            {
              "status": "200",
              "state": "3",
              "data": [
                {"ftime": "2026-11-29 11:30:00", "context": "快件已暂存至杭州市西湖区文三路100号菜鸟驿站，凭取件码12-3-4567取件", "areaName": "杭州"}
              ]
            }
        """.trimIndent()
        val k100Result = ExpressTrackingClient.parseKuaidi100Response(k100ProxyJson, "中通快递", "781234567890", zone)
        assertTrue(k100Result.success)
        assertEquals("待签收", k100Result.suggestedStatus?.label)
        assertEquals("12-3-4567", k100Result.shipment?.pickupCode)
        assertEquals("杭州市西湖区文三路100号菜鸟驿站", k100Result.shipment?.pickupStation)

        val kdniaoLockerJson = """
            {
              "Success": true,
              "State": "2",
              "Traces": [
                {"AcceptTime": "2026-11-29 12:00:00", "AcceptStation": "包裹已存入阳光花园3栋东门丰巢智能柜，取件码667788", "Location": "上海"}
              ]
            }
        """.trimIndent()
        val kdniaoResult = ExpressTrackingClient.parseKdniaoResponse(kdniaoLockerJson, "顺丰速运", "SF123456789012", zone)
        assertTrue(kdniaoResult.success)
        assertEquals("待签收", kdniaoResult.suggestedStatus?.label)
        assertEquals("667788", kdniaoResult.shipment?.pickupCode)
        assertEquals("阳光花园3栋东门丰巢智能柜", kdniaoResult.shipment?.pickupStation)
    }

    @Test
    fun recognizesStationArrivalWithoutCodeAndPersonalPickupAfterStationStorage() {
        val arrival = ExpressTrackingClient.parseKuaidi100Response(
            """{"status":"200","state":"3","data":[{"ftime":"2026-12-01 10:00:00","context":"快件已到达杭州市文三路100号菜鸟驿站，请及时领取"}]}""",
            "中通快递",
            "ZT123456789012",
            zone,
        )
        assertEquals("待签收", arrival.suggestedStatus?.label)
        assertEquals("杭州市文三路100号菜鸟驿站", arrival.shipment?.pickupStation)
        assertEquals(null, arrival.shipment?.pickupCode)

        val pickedUp = ExpressTrackingClient.parseKdniaoResponse(
            """{"Success":true,"State":"2","Traces":[{"AcceptTime":"2026-12-01 10:00:00","AcceptStation":"包裹已存入阳光花园丰巢智能柜，取件码667788"},{"AcceptTime":"2026-12-01 11:00:00","AcceptStation":"收件人已取件，取件成功"}]}""",
            "顺丰速运",
            "SF123456789012",
            zone,
        )
        assertEquals(OrderStatus.DELIVERED, pickedUp.suggestedStatus)
        assertEquals(null, pickedUp.shipment?.pickupCode)
    }

    @Test
    fun sanitizesTrackingConfigDerivesLast4FromPhoneAndFormatsErrors() {
        val raw = ExpressTrackingConfig(
            provider = ExpressTrackingProvider.KDNIAO,
            customerId = " 123456 ",
            apiKey = " abc-key \n",
            phoneLast4 = "",
            userPhone = "138-0013-8899",
            kdniaoRequestType = "8001",
        )
        val clean = raw.sanitized()
        assertEquals("123456", clean.customerId)
        assertEquals("abc-key", clean.apiKey)
        assertEquals("13800138899", clean.userPhone)
        assertEquals("8899", clean.effectivePhoneLast4)
        assertTrue(clean.isConfigured())
        assertEquals("138****8899", ExpressPhoneLookup.maskPhone(clean.userPhone))

        val signErr = ExpressTrackingClient.parseKuaidi100Response(
            """{"status":"501","returnCode":"501","message":"签名错误"}""",
            "顺丰速运",
            "SF123456",
            zone,
        )
        assertFalse(signErr.success)
        assertTrue(signErr.errorMessage.orEmpty().contains("签名错误"))

        val sfMissingPhone = ExpressTrackingClient.query(
            config = ExpressTrackingConfig(
                provider = ExpressTrackingProvider.KDNIAO,
                customerId = "123456",
                apiKey = "key123",
            ),
            carrierName = "顺丰速运",
            trackingNo = "SF1234567890123",
        )
        assertFalse(sfMissingPhone.success)
        assertTrue(sfMissingPhone.errorMessage.orEmpty().contains("手机号后 4 位"))
    }
}
