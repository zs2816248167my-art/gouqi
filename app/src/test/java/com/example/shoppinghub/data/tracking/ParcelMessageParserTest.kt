package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ParcelMessageParserTest {
    @Test
    fun parsesDouyinAppNotificationWithTrackingAndProductName() {
        val parcel = ParcelMessageParser.parse(
            text = "您在抖音商城购买的「防晒冰袖两双装」已发货，极兔速递运单号：JT556677889900",
            packageName = "com.ss.android.ugc.aweme",
            titleHint = "订单发货通知",
        )

        assertNotNull(parcel)
        assertEquals(ShoppingPlatform.DOUYIN, parcel!!.platform)
        assertEquals("防晒冰袖两双装", parcel.title)
        assertEquals("极兔速递", parcel.carrier)
        assertEquals("JT556677889900", parcel.trackingNo)
        assertEquals(OrderStatus.SHIPPING, parcel.status)
    }

    @Test
    fun parsesPickupCodeSmsWithStationAndCarrier() {
        val parcel = ParcelMessageParser.parse(
            text = "【菜鸟驿站】您的淘宝顺丰包裹已到站，取件码：12-3-4567，运单号SF123456789012，请凭码取件。",
        )

        assertNotNull(parcel)
        assertEquals(ShoppingPlatform.TAOBAO, parcel!!.platform)
        assertEquals("12-3-4567", parcel.pickupCode)
        assertEquals("菜鸟驿站", parcel.pickupStation)
        assertEquals("顺丰速运", parcel.carrier)
        assertEquals("SF123456789012", parcel.trackingNo)
        assertEquals("待签收", parcel.status.label)
    }

    @Test
    fun recognizesStationArrivalWithoutPickupCodeAndKeepsSortingCenterInTransit() {
        val pending = ParcelMessageParser.parse(
            text = "您的淘宝包裹已到达杭州市文三路100号菜鸟驿站，运单号 ZT123456789012，请及时领取。",
        )!!
        assertEquals("待签收", pending.status.label)
        assertNull(pending.pickupCode)
        assertEquals("杭州市文三路100号菜鸟驿站", pending.pickupStation)

        val inTransit = ParcelMessageParser.parse(
            text = "中通快递单号 ZT123456789012，包裹已到达杭州分拣中心并入库。",
        )!!
        assertEquals(OrderStatus.SHIPPING, inTransit.status)
    }

    @Test
    fun latestPersonalPickupClearsHistoricalCodeEvenWhenDeliveryFlagIsMissing() {
        val now = java.time.Instant.parse("2026-12-01T04:00:00Z")
        val events = listOf(
            com.example.shoppinghub.data.model.ShipmentEvent(
                description = "包裹已存入阳光花园丰巢智能柜，取件码667788",
                occurredAt = now.minusSeconds(3600),
            ),
            com.example.shoppinghub.data.model.ShipmentEvent(
                description = "收件人已取件，取件成功",
                occurredAt = now,
            ),
        )
        assertNull(ParcelMessageParser.extractPickupInfo(events).pickupCode)
    }

    @Test
    fun resolvesLatestShipmentStatusWithoutTreatingCourierCollectionAsDelivery() {
        val now = java.time.Instant.parse("2026-12-01T04:00:00Z")
        fun event(text: String, secondsBefore: Long = 0) = com.example.shoppinghub.data.model.ShipmentEvent(
            description = text,
            occurredAt = now.minusSeconds(secondsBefore),
        )
        for (text in listOf("快递员已取件，运往分拣中心", "上门取件成功，包裹开始运输")) {
            assertEquals(OrderStatus.SHIPPING, ParcelMessageParser.resolveShipmentStatus(OrderStatus.SHIPPING, listOf(event(text))))
        }
        val history = listOf(event("已签收，签收人：本人"), event("快件已存入阳光花园丰巢柜，取件码667788", 3600))
        assertEquals(OrderStatus.DELIVERED, ParcelMessageParser.resolveShipmentStatus(OrderStatus.SHIPPING, history, "667788"))
        assertEquals(OrderStatus.DELIVERED, ParcelMessageParser.resolveShipmentStatus(OrderStatus.DELIVERED, emptyList(), "667788"))
        assertEquals(OrderStatus.PENDING_PICKUP, ParcelMessageParser.resolveShipmentStatus(OrderStatus.DELIVERED, listOf(event("快件已到达阳光花园菜鸟驿站"))))
        assertEquals(OrderStatus.REFUNDED, ParcelMessageParser.resolveShipmentStatus(OrderStatus.REFUNDED, history, "667788"))
    }

    @Test
    fun recognizesDeliveredNotificationAndRejectsLoginOtp() {
        val delivered = ParcelMessageParser.parse(
            text = "您的拼多多包裹已签收，快递单号 78123456789012。",
            packageName = "com.xunmeng.pinduoduo",
        )
        assertEquals(OrderStatus.DELIVERED, delivered?.status)
        assertEquals("中通快递", delivered?.carrier)

        assertNull(ParcelMessageParser.parse(text = "【抖音】验证码 482910，用于手机登录，5分钟内有效。"))
    }

    @Test
    fun doesNotMistakeOrderIdForTrackingNumberWhenBothPresent() {
        val parcel = ParcelMessageParser.parse(
            text = "您的京东订单号：298877665544 已发货，顺丰速运单号 SF1234567890123，请注意查收。",
            packageName = "com.jingdong.app.mall",
        )

        assertNotNull(parcel)
        assertEquals(ShoppingPlatform.JD, parcel!!.platform)
        assertEquals("顺丰速运", parcel.carrier)
        assertEquals("SF1234567890123", parcel.trackingNo)
    }

    @Test
    fun extractsDetailedPickupAddressAndCodeFromTraceEvents() {
        val t1 = java.time.Instant.parse("2026-11-29T04:00:00Z")
        val events = listOf(
            com.example.shoppinghub.data.model.ShipmentEvent(
                description = "快件已暂存至杭州市西湖区文三路100号菜鸟驿站，凭取件码5-2-3018取件",
                location = "杭州市",
                occurredAt = t1,
            ),
            com.example.shoppinghub.data.model.ShipmentEvent(
                description = "杭州西湖派件员正在派件",
                location = "杭州市",
                occurredAt = t1.minusSeconds(3600),
            ),
        )

        val info = ParcelMessageParser.extractPickupInfo(events, isDelivered = false)
        assertEquals("5-2-3018", info.pickupCode)
        assertEquals("杭州市西湖区文三路100号菜鸟驿站", info.pickupStation)

        val lockerStation = ParcelMessageParser.extractPickupStation("包裹已存入阳光花园3栋丰巢智能柜，取件码884920")
        assertEquals("阳光花园3栋丰巢智能柜", lockerStation)
        assertEquals("文三路100号一楼便利店", ParcelMessageParser.extractPickupStation("取件地址：文三路100号一楼便利店，取件码884920"))
    }

    @Test
    fun parsesDirectCarrierColonTrackingFormatAndIgnoresPhoneNumbers() {
        val direct = ParcelMessageParser.parse(
            text = "中通快递: 79164123456789 预计明天送达 张伟 15612346129",
            packageName = "com.xunmeng.pinduoduo",
        )
        assertNotNull(direct)
        assertEquals(ShoppingPlatform.PDD, direct!!.platform)
        assertEquals("中通快递", direct.carrier)
        assertEquals("79164123456789", direct.trackingNo)

        val phoneOnly = ParcelMessageParser.parse(
            text = "您的包裹已发货 联系电话 15612346129",
        )
        assertNotNull(phoneOnly)
        assertEquals(ShoppingPlatform.OTHER, phoneOnly!!.platform)
        assertEquals("", phoneOnly.trackingNo)
    }

    @Test
    fun classifiesPlainExpressMessagesAsOtherAndJdTrackingAsJd() {
        val plainExpress = ParcelMessageParser.parse(
            text = "【菜鸟驿站】您的包裹已到站，取件码：6-1-2088，韵达快递单号 4312345678901，请及时取件。",
        )
        assertNotNull(plainExpress)
        assertEquals(ShoppingPlatform.OTHER, plainExpress!!.platform)
        assertEquals("韵达快递包裹", plainExpress.title)

        val jdTracking = ParcelMessageParser.parse(
            text = "您的包裹已由顺丰转京东派送，运单号 JDX9988776655。",
        )
        assertNotNull(jdTracking)
        assertEquals(ShoppingPlatform.JD, jdTracking!!.platform)
    }
}
