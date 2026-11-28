package com.example.shoppinghub.data.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExpressCarrierDetectorTest {
    @Test
    fun detectsCarrierFromTrackingNumberPrefix() {
        assertEquals("shunfeng", ExpressCarrierDetector.detect(trackingNo = "SF1234567890123")?.kuaidi100Code)
        assertEquals("jd", ExpressCarrierDetector.detect(trackingNo = "JDX0012345678")?.kuaidi100Code)
        assertEquals("jtexpress", ExpressCarrierDetector.detect(trackingNo = "JT556677889900")?.kuaidi100Code)
        assertEquals("zhongtong", ExpressCarrierDetector.detect(trackingNo = "78123456789012")?.kuaidi100Code)
        assertEquals("shentong", ExpressCarrierDetector.detect(trackingNo = "77323456789012")?.kuaidi100Code)
        assertEquals("yunda", ExpressCarrierDetector.detect(trackingNo = "43123456789012")?.kuaidi100Code)
    }

    @Test
    fun detectsCarrierFromChineseAlias() {
        val info = ExpressCarrierDetector.detect(carrierName = "极兔快递")
        assertEquals("极兔速递", info?.displayName)
        assertEquals("JTSD", info?.kdniaoCode)
        assertNull(ExpressCarrierDetector.detect(trackingNo = "12345"))
    }
}
