package com.example.shoppinghub.data.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class OrderAnalyticsTest {
    private val now = Instant.parse("2026-11-27T12:00:00Z")

    @Test
    fun countsPendingPickupWithoutCodeAsActiveAndFiltersItSeparatelyFromShipping() {
        val pending = Order(
            id = "ORDER-TAOBAO-PICKUP",
            platform = ShoppingPlatform.TAOBAO,
            title = "到站无码包裹",
            items = listOf(OrderItem("到站无码包裹")),
            totalAmountFen = 1000,
            status = OrderStatus.PENDING_PICKUP,
            createdAt = now,
            shipment = Shipment("中通快递", "ZT123456789012", "待签收", pickupStation = "阳光花园菜鸟驿站"),
        )
        val shipping = pending.copy(id = "ORDER-TAOBAO-SHIPPING", status = OrderStatus.SHIPPING, shipment = null)
        val delivered = pending.copy(id = "ORDER-TAOBAO-DELIVERED", status = OrderStatus.DELIVERED)
        val metrics = OrderAnalytics.computeDashboardMetrics(listOf(pending, shipping, delivered), now)
        assertEquals(1, metrics.pendingPickupCount)
        assertEquals(listOf(pending), metrics.pendingPickupOrders)
        assertEquals(1, metrics.shippingCount)
        assertEquals(2, metrics.activeInProgressCount)
        assertEquals(listOf(pending), OrderAnalytics.filterAndSort(listOf(pending, shipping), status = OrderStatus.PENDING_PICKUP))
    }

    private val sampleOrders = listOf(
        Order(
            id = "ORDER-JD-1001",
            platform = ShoppingPlatform.JD,
            title = "无线降噪耳机",
            items = listOf(OrderItem("无线降噪耳机", "黑色 / 标准版", 1)),
            totalAmountFen = 50000,
            status = OrderStatus.SHIPPING,
            createdAt = now.minus(2, ChronoUnit.DAYS),
            shipment = Shipment("京东物流", "JDX0012345", "运输中", pickupCode = "12-3-4567", pickupStation = "菜鸟驿站"),
        ),
        Order(
            id = "ORDER-PDD-2002",
            platform = ShoppingPlatform.PDD,
            title = "精品咖啡豆",
            items = listOf(OrderItem("精品咖啡豆", "500g", 2)),
            totalAmountFen = 12000,
            status = OrderStatus.AFTER_SALE,
            createdAt = now.minus(40, ChronoUnit.DAYS),
            isDemo = true,
        ),
        Order(
            id = "ORDER-TAOBAO-3003",
            platform = ShoppingPlatform.TAOBAO,
            title = "机械键盘轴体",
            items = listOf(OrderItem("机械键盘轴体", "茶轴", 1)),
            totalAmountFen = 28000,
            status = OrderStatus.TO_PAY,
            createdAt = now.minus(5, ChronoUnit.DAYS),
        ),
        Order(
            id = "ORDER-TMALL-4004",
            platform = ShoppingPlatform.TMALL,
            title = "人体工学腕托",
            items = listOf(OrderItem("人体工学腕托", "深灰", 1)),
            totalAmountFen = 10000,
            status = OrderStatus.DELIVERED,
            createdAt = now.minus(10, ChronoUnit.DAYS),
        ),
    )

    @Test
    fun filtersByQueryAcrossTitleOrderNumberTrackingAndVariant() {
        assertEquals(
            listOf("ORDER-JD-1001"),
            OrderAnalytics.filterAndSort(sampleOrders, query = "JDX0012345").map { it.id },
        )
        assertEquals(
            listOf("ORDER-PDD-2002"),
            OrderAnalytics.filterAndSort(sampleOrders, query = "500g").map { it.id },
        )
        assertEquals(
            listOf("ORDER-TAOBAO-3003"),
            OrderAnalytics.filterAndSort(sampleOrders, query = "3003").map { it.id },
        )
        assertEquals(
            listOf("ORDER-JD-1001"),
            OrderAnalytics.filterAndSort(sampleOrders, query = "12-3-4567").map { it.id },
        )
    }

    @Test
    fun sortsByTimeAndAmount() {
        assertEquals(
            listOf("ORDER-JD-1001", "ORDER-TAOBAO-3003", "ORDER-TMALL-4004", "ORDER-PDD-2002"),
            OrderAnalytics.filterAndSort(sampleOrders, sortOption = OrderSortOption.TIME_DESC).map { it.id },
        )
        assertEquals(
            listOf("ORDER-JD-1001", "ORDER-TAOBAO-3003", "ORDER-PDD-2002", "ORDER-TMALL-4004"),
            OrderAnalytics.filterAndSort(sampleOrders, sortOption = OrderSortOption.AMOUNT_DESC).map { it.id },
        )
        assertEquals(
            listOf("ORDER-TMALL-4004", "ORDER-PDD-2002", "ORDER-TAOBAO-3003", "ORDER-JD-1001"),
            OrderAnalytics.filterAndSort(sampleOrders, sortOption = OrderSortOption.AMOUNT_ASC).map { it.id },
        )
    }

    @Test
    fun computesDashboardMetricsAndPlatformBreakdowns() {
        val metrics = OrderAnalytics.computeDashboardMetrics(sampleOrders, now)

        assertEquals(88000L, metrics.recent30DaysAmountFen)
        assertEquals(78000L, metrics.recent7DaysAmountFen)
        assertEquals(3, metrics.recent30DaysCount)
        assertEquals(100000L, metrics.totalAmountFen)
        assertEquals(25000L, metrics.averageOrderAmountFen)
        assertEquals(4, metrics.totalCount)
        assertEquals(3, metrics.realCount)
        assertEquals(1, metrics.demoCount)
        assertEquals(1, metrics.shippingCount)
        assertEquals(1, metrics.toPayCount)
        assertEquals(1, metrics.deliveredCount)
        assertEquals(1, metrics.afterSaleCount)
        assertEquals(3, metrics.activeInProgressCount)
        assertEquals(0.25f, metrics.fulfillmentRate, 0.0001f)
        assertEquals(1, metrics.pendingPickupCount)
        assertEquals("ORDER-JD-1001", metrics.pendingPickupOrders.single().id)
        assertEquals(ShoppingPlatform.JD, metrics.platformBreakdowns.first().platform)
        assertEquals(50000L, metrics.platformBreakdowns.first().totalAmountFen)
        // 真实平台统计应排除 PDD 示例单
        assertEquals(
            listOf(ShoppingPlatform.JD, ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL),
            metrics.realPlatformBreakdowns.map { it.platform },
        )
    }

    @Test
    fun parsesYuanAndNormalizesCarrierDisplay() {
        assertEquals(12990L, parseYuanToFenOrNull("¥129.90"))
        assertEquals(123456L, parseYuanToFenOrNull("￥1,234.56"))
        assertEquals(100L, parseYuanToFenOrNull("0.999"))
        assertNull(parseYuanToFenOrNull(""))
        assertNull(parseYuanToFenOrNull("abc"))

        val placeholderShipment = Shipment(PLACEHOLDER_CARRIER, "SF123", "运输中")
        val realShipment = Shipment(" 顺丰速运 ", "SF123", "运输中")
        assertNull(placeholderShipment.displayCarrier)
        assertEquals("顺丰速运", realShipment.displayCarrier)
    }

    @Test
    fun appliesDisplayWindowByAgeAndCountAndExcludesTerminalRefundedCanceledFromActiveCount() {
        val orders = sampleOrders + listOf(
            Order(
                id = "ORDER-PDD-5005",
                platform = ShoppingPlatform.PDD,
                title = "已退款商品",
                items = listOf(OrderItem("已退款商品")),
                totalAmountFen = 3000,
                status = OrderStatus.REFUNDED,
                createdAt = now.minus(1, ChronoUnit.DAYS),
            ),
            Order(
                id = "ORDER-JD-6006",
                platform = ShoppingPlatform.JD,
                title = "已取消商品",
                items = listOf(OrderItem("已取消商品")),
                totalAmountFen = 99900,
                status = OrderStatus.CANCELED,
                createdAt = now.minus(3, ChronoUnit.DAYS),
            ),
        )

        val metrics = OrderAnalytics.computeDashboardMetrics(orders, now)
        assertEquals(1, metrics.refundedCount)
        assertEquals(1, metrics.canceledCount)
        // 进行中仅包含待付款/待发货/运输中/售后中，不包含已签收、已退款、已取消
        assertEquals(3, metrics.activeInProgressCount)
        // 已退款和已取消订单均不计入消费金额与平均订单金额
        assertEquals(100000L, metrics.totalAmountFen)
        assertEquals(25000L, metrics.averageOrderAmountFen)
        assertEquals(3, metrics.recent30DaysCount)

        val windowed = OrderAnalytics.applyDisplayWindow(orders, maxAgeDays = 7, maxCount = 2, now = now)
        assertEquals(listOf("ORDER-PDD-5005", "ORDER-JD-1001"), windowed.map { it.id })

        // 默认隐藏已取消订单；显式传 includeCanceled = true 时保留
        val defaultVisible = OrderAnalytics.applyDisplayWindow(orders, maxAgeDays = 0, maxCount = 0, now = now)
        assertEquals(false, defaultVisible.any { it.id == "ORDER-JD-6006" })
        val withCanceled = OrderAnalytics.applyDisplayWindow(
            orders = orders,
            maxAgeDays = 0,
            maxCount = 0,
            now = now,
            includeCanceled = true,
        )
        assertEquals(true, withCanceled.any { it.id == "ORDER-JD-6006" })
    }

    @Test
    fun computesPerPlatformMetricsWhenFilteredForDashboardAppSwitch() {
        val jdOnly = sampleOrders.filter { it.platform == ShoppingPlatform.JD }
        val jdMetrics = OrderAnalytics.computeDashboardMetrics(jdOnly, now)
        assertEquals(1, jdMetrics.totalCount)
        assertEquals(50000L, jdMetrics.totalAmountFen)
        assertEquals(1, jdMetrics.pendingPickupCount)
    }
}
