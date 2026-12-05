package com.example.shoppinghub.data.importer

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class OrderCsvImporterTest {
    @Test
    fun skipsRefundedAndCanceledOrdersWhileKeepingOrdersInAfterSale() {
        val csv = """platform,orderId,title,amount,status,createdAt
京东,JD-REFUND,无线鼠标,99.00,已退款,2026-12-01
京东,JD-CANCEL,手机支架,29.00,已取消,2026-12-01
京东,JD-AFTERSALE,键盘腕托,39.00,售后中,2026-12-01
"""

        val result = OrderCsvImporter.parse(csv, ZoneId.of("Asia/Shanghai"))

        assertEquals(1, result.orders.size)
        assertEquals(2, result.skippedRows)
        assertEquals(OrderStatus.AFTER_SALE, result.orders.single().status)
        assertEquals(listOf(OrderStatus.REFUNDED, OrderStatus.CANCELED), result.terminalOrders.map { it.status })
        assertTrue(result.errors.all { it.contains("已退款") || it.contains("已取消") })
    }

    @Test
    fun preservesPendingPickupOnRoundTripAndUsesLatestTraceToClearHistoricalCode() {
        val csv = """platform,orderId,title,amount,status,createdAt,carrier,trackingNo,pickupCode,pickupStation,event,eventAt
淘宝,TB-PICKUP,待领取商品,19.90,待签收,2026-12-01,中通快递,ZT123456789012,,阳光花园菜鸟驿站,包裹已到达阳光花园菜鸟驿站,2026-12-01 10:00:00
淘宝,TB-DONE,已领取商品,19.90,运输中,2026-12-01,中通快递,ZT123456789013,12-3-4567,阳光花园菜鸟驿站,包裹已存入阳光花园菜鸟驿站取件码12-3-4567,2026-12-01 10:00:00
淘宝,TB-DONE,已领取商品,19.90,运输中,2026-12-01,中通快递,ZT123456789013,12-3-4567,阳光花园菜鸟驿站,收件人已取件取件成功,2026-12-01 11:00:00
"""
        val orders = OrderCsvImporter.parse(csv).orders
        assertEquals(2, orders.size)
        assertEquals(OrderStatus.PENDING_PICKUP, orders[0].status)
        assertEquals(OrderStatus.DELIVERED, orders[1].status)
        assertEquals(null, orders[1].shipment?.pickupCode)
        val roundTrip = OrderCsvImporter.parse(OrderCsvImporter.export(orders)).orders
        assertEquals(OrderStatus.PENDING_PICKUP, roundTrip[0].status)
        assertEquals("阳光花园菜鸟驿站", roundTrip[0].shipment?.pickupStation)
        assertEquals(OrderStatus.DELIVERED, roundTrip[1].status)
        assertEquals(null, roundTrip[1].shipment?.pickupCode)
    }

    @Test
    fun parsesQuotedCommasAndLogisticsEvents() {
        val csv = """platform,orderId,title,amount,status,createdAt,carrier,trackingNo,event,location,eventAt
京东,JD-1,"键盘, 深灰色",269.00,运输中,2026-11-24 10:30:00,京东物流,TRACK-1,"包裹已从杭州分拣中心发出",杭州,2026-11-24 16:20:00
"""

        val result = OrderCsvImporter.parse(csv, ZoneId.of("Asia/Shanghai"))

        assertTrue(result.errors.isEmpty())
        assertEquals(1, result.orders.size)
        assertEquals("键盘, 深灰色", result.orders.single().title)
        assertEquals(26900L, result.orders.single().totalAmountFen)
        assertEquals(ShoppingPlatform.JD, result.orders.single().platform)
        assertEquals(OrderStatus.SHIPPING, result.orders.single().status)
        assertEquals("包裹已从杭州分拣中心发出", result.orders.single().shipment?.events?.single()?.description)
    }

    @Test
    fun reportsInvalidRowsWithoutDiscardingValidOrders() {
        val csv = """platform,orderId,title,amount,status,createdAt
淘宝,TB-1,咖啡豆,38.50,待发货,2026-11-21
未知平台,X-2,无效订单,12.00,待发货,2026-11-21
"""

        val result = OrderCsvImporter.parse(csv, ZoneId.of("Asia/Shanghai"))

        assertEquals(1, result.orders.size)
        assertEquals(1, result.skippedRows)
        assertEquals(3850L, result.orders.single().totalAmountFen)
        assertEquals(1, result.errors.size)
    }

    @Test
    fun acceptsFenColumnAndPlatformCodes() {
        val csv = """platform,orderId,title,amountFen,status,createdAt
DOUYIN,DY-9,洗衣液,1299,TO_PAY,2026-11-23T10:00:00Z
"""

        val order = OrderCsvImporter.parse(csv).orders.single()

        assertEquals(ShoppingPlatform.DOUYIN, order.platform)
        assertEquals(OrderStatus.TO_PAY, order.status)
        assertEquals(1299L, order.totalAmountFen)
    }

    @Test
    fun groupsMultipleChineseRowsIntoOneOrderAndTimeline() {
        val csv = """平台,订单编号,商品名称,金额(分),订单状态,下单时间,快递公司,运单号,最新物流,地点,物流时间
拼多多,PDD-8,蓝莓,3990,运输中,2026-11-20 09:00:00,中通快递,ZT-8,快件已揽收,昆明,2026-11-20 11:00:00
拼多多,PDD-8,蓝莓,3990,运输中,2026-11-20 09:00:00,中通快递,ZT-8,快件到达转运中心,广州,2026-11-21 08:00:00
"""

        val result = OrderCsvImporter.parse(csv, ZoneId.of("Asia/Shanghai"))

        assertEquals(1, result.orders.size)
        assertEquals(2, result.orders.single().shipment?.events?.size)
        assertEquals("快件到达转运中心", result.orders.single().shipment?.events?.first()?.description)
    }

    @Test
    fun skipsRowsMissingAmountOrOrderTime() {
        val csv = """platform,orderId,title,amount,status,createdAt
京东,JD-1,耳机,,运输中,2026-11-24 10:00:00
淘宝,TB-2,咖啡豆,38.50,待发货,
"""

        val result = OrderCsvImporter.parse(csv, ZoneId.of("Asia/Shanghai"))

        assertTrue(result.orders.isEmpty())
        assertEquals(2, result.skippedRows)
        assertTrue(result.errors.any { it.contains("金额不能为空") })
        assertTrue(result.errors.any { it.contains("下单时间不能为空") })
    }

    @Test
    fun skipsConflictingDuplicateRowsInsteadOfMixingOrderFields() {
        val csv = """platform,orderId,title,amount,status,createdAt,carrier,trackingNo,event,location,eventAt
京东,JD-2,键盘,269.00,运输中,2026-11-24 10:00:00,京东物流,JD-2,包裹已发出,杭州,2026-11-24 11:00:00
京东,JD-2,鼠标,269.00,运输中,2026-11-24 10:00:00,京东物流,JD-2,到达转运中心,上海,2026-11-24 13:00:00
"""

        val result = OrderCsvImporter.parse(csv, ZoneId.of("Asia/Shanghai"))

        assertEquals(1, result.orders.size)
        assertEquals("键盘", result.orders.single().title)
        assertEquals(1, result.skippedRows)
        assertEquals(1, result.orders.single().shipment?.events?.size)
    }

    @Test
    fun exportsAndReimportsOrdersWithoutDoublePrefixingIdsOrLosingTimeline() {
        val zone = ZoneId.of("Asia/Shanghai")
        val csv = """platform,orderId,title,amount,status,createdAt,carrier,trackingNo,event,location,eventAt
京东,JD-900,降噪耳机,399.00,运输中,2026-11-24 10:00:00,京东物流,JD900,已揽收,北京,2026-11-24 12:00:00
京东,JD-900,降噪耳机,399.00,运输中,2026-11-24 10:00:00,京东物流,JD900,到达分拣中心,上海,2026-11-25 08:30:00
"""
        val original = OrderCsvImporter.parse(csv, zone).orders
        val exported = OrderCsvImporter.export(original, zone)
        val reimported = OrderCsvImporter.parse(exported, zone)

        assertTrue(reimported.errors.isEmpty())
        assertEquals(1, reimported.orders.size)
        val order = reimported.orders.single()
        assertEquals("ORDER-JD-JD-900", order.id)
        assertEquals("JD-900", order.displayOrderNumber())
        assertEquals(39900L, order.totalAmountFen)
        assertEquals(2, order.shipment?.events?.size)
        assertEquals("到达分拣中心", order.shipment?.events?.first()?.description)
    }

    @Test
    fun importsAndExportsVariantQuantityPickupCodeAndStation() {
        val zone = ZoneId.of("Asia/Shanghai")
        val csv = """平台,订单号,商品名称,规格,数量,商品图片,金额,订单状态,下单时间,快递公司,运单号,取件码,驿站,收货地址
抖音商城,DY-501,防晒冰袖,冰丝白,3,https://img.example.com/sleeve.jpg,39.90,运输中,2026-11-26 15:00:00,极兔速递,JT5566778899,12-3-4567,菜鸟驿站,上海市徐汇区漕河泾路88号
"""
        val parsed = OrderCsvImporter.parse(csv, zone)
        assertTrue(parsed.errors.isEmpty())
        val exported = OrderCsvImporter.export(parsed.orders, zone)
        val reimported = OrderCsvImporter.parse(exported, zone).orders.single()

        assertEquals("冰丝白", reimported.items.single().variant)
        assertEquals(3, reimported.items.single().quantity)
        assertEquals("https://img.example.com/sleeve.jpg", reimported.items.single().imageUrl)
        assertEquals("12-3-4567", reimported.shipment?.pickupCode)
        assertEquals("菜鸟驿站", reimported.shipment?.pickupStation)
        assertEquals("上海市徐汇区漕河泾路88号", reimported.shippingAddress)
    }
}
