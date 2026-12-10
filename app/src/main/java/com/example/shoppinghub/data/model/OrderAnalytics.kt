package com.example.shoppinghub.data.model

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.EnumMap

data class PlatformBreakdown(val platform: ShoppingPlatform, val orderCount: Int, val totalAmountFen: Long, val shareRatio: Float)

data class DashboardMetrics(
    val recent30DaysAmountFen: Long, val totalAmountFen: Long, val totalCount: Int, val realCount: Int, val demoCount: Int,
    val toPayCount: Int, val toShipCount: Int, val shippingCount: Int, val deliveredCount: Int, val afterSaleCount: Int,
    val pendingPickupCount: Int, val pendingPickupOrders: List<Order>, val platformBreakdowns: List<PlatformBreakdown>,
    val recent7DaysAmountFen: Long = 0L, val recent30DaysCount: Int = 0, val averageOrderAmountFen: Long = 0L,
    val activeInProgressCount: Int = 0, val fulfillmentRate: Float = 0f,
    val realPlatformBreakdowns: List<PlatformBreakdown> = emptyList(), val refundedCount: Int = 0, val canceledCount: Int = 0,
)

object OrderAnalytics {
    /** 按时间范围（天，0 表示不限）与最大数量（0 表示不限）裁剪用于展示的订单列表。 */
    fun applyDisplayWindow(orders: List<Order>, maxAgeDays: Int, maxCount: Int, now: Instant = Instant.now(), includeCanceled: Boolean = false): List<Order> {
        val sorted = (if (includeCanceled) orders else orders.filterNot { it.status == OrderStatus.CANCELED }).sortedByDescending(Order::createdAt)
        val filtered = if (maxAgeDays > 0) sorted.filter { !it.createdAt.isBefore(now.minus(maxAgeDays.toLong(), ChronoUnit.DAYS)) } else sorted
        return if (maxCount > 0) filtered.take(maxCount) else filtered
    }

    fun filterAndSort(
        orders: List<Order>, query: String = "", platform: ShoppingPlatform? = null,
        status: OrderStatus? = null, sortOption: OrderSortOption = OrderSortOption.TIME_DESC,
    ): List<Order> {
        val q = query.trim().lowercase()
        val filtered = orders.filter { o -> (platform == null || o.platform == platform) && (status == null || o.status == status) && (q.isEmpty() || matchesQuery(o, q)) }
        return when (sortOption) {
            OrderSortOption.TIME_DESC -> filtered.sortedByDescending(Order::createdAt)
            OrderSortOption.TIME_ASC -> filtered.sortedBy(Order::createdAt)
            OrderSortOption.AMOUNT_DESC -> filtered.sortedWith(compareByDescending<Order> { it.totalAmountFen }.thenByDescending { it.createdAt })
            OrderSortOption.AMOUNT_ASC -> filtered.sortedWith(compareBy<Order> { it.totalAmountFen }.thenByDescending { it.createdAt })
        }
    }

    fun computeDashboardMetrics(orders: List<Order>, now: Instant = Instant.now()): DashboardMetrics {
        val cutoff30 = now.minus(30, ChronoUnit.DAYS); val cutoff7 = now.minus(7, ChronoUnit.DAYS)
        var totalFen = 0L; var recent30Fen = 0L; var recent7Fen = 0L; var recent30Cnt = 0; var realTotalFen = 0L
        var realCnt = 0; var demoCnt = 0; var validSpendCnt = 0
        val statusCounts = EnumMap<OrderStatus, Int>(OrderStatus::class.java)
        val countsByPlat = EnumMap<ShoppingPlatform, Int>(ShoppingPlatform::class.java)
        val amountsByPlat = EnumMap<ShoppingPlatform, Long>(ShoppingPlatform::class.java)
        val realCountsByPlat = EnumMap<ShoppingPlatform, Int>(ShoppingPlatform::class.java)
        val realAmountsByPlat = EnumMap<ShoppingPlatform, Long>(ShoppingPlatform::class.java)
        val pendingPickup = mutableListOf<Order>()

        orders.forEach { o ->
            val countAmount = !o.status.isRefundedOrCanceled
            if (countAmount) {
                validSpendCnt++; totalFen += o.totalAmountFen
                if (o.createdAt >= cutoff30) { recent30Fen += o.totalAmountFen; recent30Cnt++ }
                if (o.createdAt >= cutoff7) recent7Fen += o.totalAmountFen
                amountsByPlat[o.platform] = (amountsByPlat[o.platform] ?: 0L) + o.totalAmountFen
            }
            if (o.isDemo) demoCnt++ else {
                realCnt++
                realCountsByPlat[o.platform] = (realCountsByPlat[o.platform] ?: 0) + 1
                if (countAmount) {
                    realTotalFen += o.totalAmountFen
                    realAmountsByPlat[o.platform] = (realAmountsByPlat[o.platform] ?: 0L) + o.totalAmountFen
                }
            }
            statusCounts[o.status] = (statusCounts[o.status] ?: 0) + 1
            countsByPlat[o.platform] = (countsByPlat[o.platform] ?: 0) + 1
            if (o.status == OrderStatus.PENDING_PICKUP || (o.status == OrderStatus.SHIPPING && !o.shipment?.pickupCode.isNullOrBlank())) pendingPickup += o
        }
        pendingPickup.sortByDescending(Order::createdAt)
        fun sc(s: OrderStatus) = statusCounts[s] ?: 0
        val toPay = sc(OrderStatus.TO_PAY); val toShip = sc(OrderStatus.TO_SHIP); val shipping = sc(OrderStatus.SHIPPING)
        val delivered = sc(OrderStatus.DELIVERED); val afterSale = sc(OrderStatus.AFTER_SALE)
        return DashboardMetrics(
            recent30DaysAmountFen = recent30Fen, totalAmountFen = totalFen, totalCount = orders.size, realCount = realCnt, demoCount = demoCnt,
            toPayCount = toPay, toShipCount = toShip, shippingCount = shipping, deliveredCount = delivered, afterSaleCount = afterSale,
            pendingPickupCount = pendingPickup.size, pendingPickupOrders = pendingPickup,
            platformBreakdowns = buildBreakdowns(countsByPlat, amountsByPlat, totalFen),
            recent7DaysAmountFen = recent7Fen, recent30DaysCount = recent30Cnt,
            averageOrderAmountFen = if (validSpendCnt > 0) totalFen / validSpendCnt else 0L,
            activeInProgressCount = toPay + toShip + shipping + sc(OrderStatus.PENDING_PICKUP) + afterSale,
            fulfillmentRate = if (orders.isNotEmpty()) delivered.toFloat() / orders.size else 0f,
            realPlatformBreakdowns = buildBreakdowns(realCountsByPlat, realAmountsByPlat, realTotalFen),
            refundedCount = sc(OrderStatus.REFUNDED), canceledCount = sc(OrderStatus.CANCELED),
        )
    }

    private fun buildBreakdowns(counts: Map<ShoppingPlatform, Int>, amounts: Map<ShoppingPlatform, Long>, denom: Long): List<PlatformBreakdown> =
        ShoppingPlatform.entries.mapNotNull { p ->
            val cnt = counts[p] ?: 0
            if (cnt == 0) return@mapNotNull null
            val amt = amounts[p] ?: 0L
            PlatformBreakdown(p, cnt, amt, if (denom > 0L) (amt.toDouble() / denom).toFloat().coerceIn(0f, 1f) else 0f)
        }.sortedByDescending { it.totalAmountFen }

    private fun matchesQuery(o: Order, q: String): Boolean = listOfNotNull(
        o.title, o.displayOrderNumber(), o.platform.label, o.status.label, o.shippingAddress,
        o.shipment?.company, o.shipment?.trackingNo, o.shipment?.pickupCode, o.shipment?.pickupStation,
    ).any { q in it.lowercase() } || o.items.any { q in it.title.lowercase() || (it.variant?.lowercase()?.contains(q) == true) }
}
