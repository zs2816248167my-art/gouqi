package com.example.shoppinghub.data.model

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.EnumMap

data class PlatformBreakdown(
    val platform: ShoppingPlatform,
    val orderCount: Int,
    val totalAmountFen: Long,
    val shareRatio: Float,
)

data class DashboardMetrics(
    val recent30DaysAmountFen: Long,
    val totalAmountFen: Long,
    val totalCount: Int,
    val realCount: Int,
    val demoCount: Int,
    val toPayCount: Int,
    val toShipCount: Int,
    val shippingCount: Int,
    val deliveredCount: Int,
    val afterSaleCount: Int,
    val pendingPickupCount: Int,
    val pendingPickupOrders: List<Order>,
    val platformBreakdowns: List<PlatformBreakdown>,
    val recent7DaysAmountFen: Long = 0L,
    val recent30DaysCount: Int = 0,
    val averageOrderAmountFen: Long = 0L,
    val activeInProgressCount: Int = 0,
    val fulfillmentRate: Float = 0f,
    val realPlatformBreakdowns: List<PlatformBreakdown> = emptyList(),
    val refundedCount: Int = 0,
    val canceledCount: Int = 0,
)

object OrderAnalytics {
    /** 按时间范围（天，0 表示不限）与最大数量（0 表示不限）裁剪用于展示的订单列表 */
    fun applyDisplayWindow(
        orders: List<Order>,
        maxAgeDays: Int,
        maxCount: Int,
        now: Instant = Instant.now(),
        includeCanceled: Boolean = false,
    ): List<Order> {
        val base = if (includeCanceled) orders else orders.filterNot { it.status == OrderStatus.CANCELED }
        val sorted = base.sortedByDescending(Order::createdAt)
        val timeFiltered = if (maxAgeDays > 0) {
            val cutoff = now.minus(maxAgeDays.toLong(), ChronoUnit.DAYS)
            sorted.filter { !it.createdAt.isBefore(cutoff) }
        } else {
            sorted
        }
        return if (maxCount > 0) timeFiltered.take(maxCount) else timeFiltered
    }

    fun filterAndSort(
        orders: List<Order>,
        query: String = "",
        platform: ShoppingPlatform? = null,
        status: OrderStatus? = null,
        sortOption: OrderSortOption = OrderSortOption.TIME_DESC,
    ): List<Order> {
        val normalizedQuery = query.trim().lowercase()
        val filtered = orders.filter { order ->
            val platformMatches = platform == null || order.platform == platform
            val statusMatches = status == null || order.status == status
            val queryMatches = normalizedQuery.isEmpty() || matchesQuery(order, normalizedQuery)
            platformMatches && statusMatches && queryMatches
        }
        return when (sortOption) {
            OrderSortOption.TIME_DESC -> filtered.sortedByDescending(Order::createdAt)
            OrderSortOption.TIME_ASC -> filtered.sortedBy(Order::createdAt)
            OrderSortOption.AMOUNT_DESC -> filtered.sortedWith(
                compareByDescending<Order> { it.totalAmountFen }.thenByDescending { it.createdAt },
            )
            OrderSortOption.AMOUNT_ASC -> filtered.sortedWith(
                compareBy<Order> { it.totalAmountFen }.thenByDescending { it.createdAt },
            )
        }
    }

    fun computeDashboardMetrics(
        orders: List<Order>,
        now: Instant = Instant.now(),
    ): DashboardMetrics {
        val cutoff30 = now.minus(30, ChronoUnit.DAYS)
        val cutoff7 = now.minus(7, ChronoUnit.DAYS)

        var totalAmountFen = 0L
        var recent30DaysAmountFen = 0L
        var recent7DaysAmountFen = 0L
        var recent30DaysCount = 0
        var realCount = 0
        var demoCount = 0
        var toPayCount = 0
        var toShipCount = 0
        var shippingCount = 0
        var pendingPickupStatusCount = 0
        var deliveredCount = 0
        var afterSaleCount = 0
        var refundedCount = 0
        var canceledCount = 0
        var realTotalAmountFen = 0L

        val countsByPlatform = EnumMap<ShoppingPlatform, Int>(ShoppingPlatform::class.java)
        val amountsByPlatform = EnumMap<ShoppingPlatform, Long>(ShoppingPlatform::class.java)
        val realCountsByPlatform = EnumMap<ShoppingPlatform, Int>(ShoppingPlatform::class.java)
        val realAmountsByPlatform = EnumMap<ShoppingPlatform, Long>(ShoppingPlatform::class.java)
        val pendingPickupOrders = mutableListOf<Order>()

        orders.forEach { order ->
            val countAmount = !order.status.isRefundedOrCanceled
            if (countAmount) {
                totalAmountFen += order.totalAmountFen
                if (order.createdAt >= cutoff30) {
                    recent30DaysAmountFen += order.totalAmountFen
                    recent30DaysCount++
                }
                if (order.createdAt >= cutoff7) {
                    recent7DaysAmountFen += order.totalAmountFen
                }
            }
            if (order.isDemo) {
                demoCount++
            } else {
                realCount++
                if (countAmount) {
                    realTotalAmountFen += order.totalAmountFen
                }
                realCountsByPlatform[order.platform] = (realCountsByPlatform[order.platform] ?: 0) + 1
                if (countAmount) {
                    realAmountsByPlatform[order.platform] =
                        (realAmountsByPlatform[order.platform] ?: 0L) + order.totalAmountFen
                }
            }
            when (order.status) {
                OrderStatus.TO_PAY -> toPayCount++
                OrderStatus.TO_SHIP -> toShipCount++
                OrderStatus.SHIPPING -> shippingCount++
                OrderStatus.PENDING_PICKUP -> pendingPickupStatusCount++
                OrderStatus.DELIVERED -> deliveredCount++
                OrderStatus.AFTER_SALE -> afterSaleCount++
                OrderStatus.REFUNDED -> refundedCount++
                OrderStatus.CANCELED -> canceledCount++
            }
            countsByPlatform[order.platform] = (countsByPlatform[order.platform] ?: 0) + 1
            if (countAmount) {
                amountsByPlatform[order.platform] = (amountsByPlatform[order.platform] ?: 0L) + order.totalAmountFen
            }
            if (order.status == OrderStatus.PENDING_PICKUP ||
                (order.status == OrderStatus.SHIPPING && !order.shipment?.pickupCode.isNullOrBlank())
            ) {
                pendingPickupOrders += order
            }
        }

        val breakdowns = buildBreakdowns(countsByPlatform, amountsByPlatform, totalAmountFen)
        val realBreakdowns = buildBreakdowns(realCountsByPlatform, realAmountsByPlatform, realTotalAmountFen)
        pendingPickupOrders.sortByDescending(Order::createdAt)

        val totalCount = orders.size
        val validSpendCount = orders.count { !it.status.isRefundedOrCanceled }
        val averageOrderAmountFen = if (validSpendCount > 0) totalAmountFen / validSpendCount else 0L
        val activeInProgressCount = toPayCount + toShipCount + shippingCount + pendingPickupStatusCount + afterSaleCount
        val fulfillmentRate = if (totalCount > 0) deliveredCount.toFloat() / totalCount.toFloat() else 0f

        return DashboardMetrics(
            recent30DaysAmountFen = recent30DaysAmountFen,
            totalAmountFen = totalAmountFen,
            totalCount = totalCount,
            realCount = realCount,
            demoCount = demoCount,
            toPayCount = toPayCount,
            toShipCount = toShipCount,
            shippingCount = shippingCount,
            deliveredCount = deliveredCount,
            afterSaleCount = afterSaleCount,
            pendingPickupCount = pendingPickupOrders.size,
            pendingPickupOrders = pendingPickupOrders,
            platformBreakdowns = breakdowns,
            recent7DaysAmountFen = recent7DaysAmountFen,
            recent30DaysCount = recent30DaysCount,
            averageOrderAmountFen = averageOrderAmountFen,
            activeInProgressCount = activeInProgressCount,
            fulfillmentRate = fulfillmentRate,
            realPlatformBreakdowns = realBreakdowns,
            refundedCount = refundedCount,
            canceledCount = canceledCount,
        )
    }

    private fun buildBreakdowns(
        counts: Map<ShoppingPlatform, Int>,
        amounts: Map<ShoppingPlatform, Long>,
        denominatorFen: Long,
    ): List<PlatformBreakdown> = ShoppingPlatform.entries.mapNotNull { platform ->
        val count = counts[platform] ?: 0
        if (count == 0) return@mapNotNull null
        val platformAmount = amounts[platform] ?: 0L
        val ratio = if (denominatorFen > 0L) {
            (platformAmount.toDouble() / denominatorFen.toDouble()).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        PlatformBreakdown(
            platform = platform,
            orderCount = count,
            totalAmountFen = platformAmount,
            shareRatio = ratio,
        )
    }.sortedByDescending { it.totalAmountFen }

    private fun matchesQuery(order: Order, normalizedQuery: String): Boolean {
        if (order.title.lowercase().contains(normalizedQuery)) return true
        if (order.displayOrderNumber().lowercase().contains(normalizedQuery)) return true
        if (order.platform.label.lowercase().contains(normalizedQuery)) return true
        if (order.status.label.lowercase().contains(normalizedQuery)) return true
        if (order.shipment?.company?.lowercase()?.contains(normalizedQuery) == true) return true
        if (order.shipment?.trackingNo?.lowercase()?.contains(normalizedQuery) == true) return true
        if (order.shipment?.pickupCode?.lowercase()?.contains(normalizedQuery) == true) return true
        if (order.shipment?.pickupStation?.lowercase()?.contains(normalizedQuery) == true) return true
        if (order.shippingAddress?.lowercase()?.contains(normalizedQuery) == true) return true
        return order.items.any { item ->
            item.title.lowercase().contains(normalizedQuery) ||
                item.variant?.lowercase()?.contains(normalizedQuery) == true
        }
    }
}
