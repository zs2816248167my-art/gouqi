package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class PddPageOrderTest {
    @Test
    fun convertsStructuredOrderFieldsIntoAnImportableOrder() {
        val createdAt = Instant.parse("2026-11-26T08:15:30Z")
        val pageOrder = PddPageOrder(
            orderId = "PDD-20261126-001",
            title = "无线耳机 黑色",
            amountFen = 1129,
            orderTime = createdAt.epochSecond,
            statusPrompt = "待评价",
            carrier = "中通快递",
            trackingNo = "ZTO123456789",
        )

        val block = pageOrder.toWebOrderBlock()
        assertNotNull(block)

        val parsed = WebOrderPageParser.parse(ShoppingPlatform.PDD, listOf(block!!), ZoneOffset.UTC)
        val imported = OrderCsvImporter.parse(parsed.csv, ZoneOffset.UTC).orders.single()

        assertEquals(1, parsed.parsedCount)
        assertTrue(imported.id.endsWith("PDD-20261126-001"))
        assertEquals("无线耳机 黑色", imported.title)
        assertEquals(1129L, imported.totalAmountFen)
        assertEquals(OrderStatus.DELIVERED, imported.status)
        assertEquals(createdAt, imported.createdAt)
        assertEquals("中通快递", imported.shipment?.company)
        assertEquals("ZTO123456789", imported.shipment?.trackingNo)
    }

    @Test
    fun skipsRecordsWithoutReliableStatusOrRequiredFields() {
        assertNull(
            PddPageOrder(
                orderId = "PDD-20261126-002",
                title = "商品",
                amountFen = 899,
                orderTime = 1_795_000_000,
                statusPrompt = "拼单处理中",
            ).toWebOrderBlock(),
        )
        assertNull(
            PddPageOrder(
                orderId = "PDD-20261126-003",
                title = "商品",
                amountFen = null,
                orderTime = 1_795_000_000,
                statusPrompt = "待发货",
            ).toWebOrderBlock(),
        )
    }

    @Test
    fun formatsStructuredOrderInTargetZoneToMatchDomFallbackOrders() {
        val shanghai = ZoneId.of("Asia/Shanghai")
        val createdAt = Instant.parse("2026-11-26T08:15:30Z")
        val pageOrder = PddPageOrder(
            orderId = "PDD-20261126-004",
            title = "保温杯",
            amountFen = 5900,
            orderTime = createdAt.epochSecond,
            statusPrompt = "待收货",
            imageUrl = "//img.pddpic.com/mms-material-img/test.jpg",
            shippingAddress = "浙江省杭州市西湖区",
        )

        val block = pageOrder.toWebOrderBlock(shanghai)!!
        val parsed = WebOrderPageParser.parse(ShoppingPlatform.PDD, listOf(block), shanghai)
        val imported = OrderCsvImporter.parse(parsed.csv, shanghai).orders.single()

        assertEquals(createdAt, imported.createdAt)
        assertEquals(OrderStatus.SHIPPING, imported.status)
        assertEquals("https://img.pddpic.com/mms-material-img/test.jpg", imported.items.single().imageUrl)
        assertEquals("浙江省杭州市西湖区", imported.shippingAddress)
    }
}
