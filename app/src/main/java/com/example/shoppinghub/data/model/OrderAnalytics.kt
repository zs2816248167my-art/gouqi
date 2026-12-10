package com.example.shoppinghub.data.model

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.time.Duration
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

enum class OrderAlertType(val label: String) { PICKUP_OVERDUE("待取超期"), SHIPPING_STALLED("运输滞留"), SHIPMENT_DELAYED("超时未发") }
enum class OrderAlertSeverity { WARNING, URGENT }
data class OrderAlert(
    val order: Order,
    val type: OrderAlertType,
    val severity: OrderAlertSeverity,
    val durationHours: Long,
    val message: String,
    val badgeText: String,
)

fun detectOrderAlerts(orders: List<Order>, now: Instant = Instant.now()): List<OrderAlert> = orders.asSequence()
    .filterNot { it.status.isTerminal || it.isDemo }
    .mapNotNull { order ->
        val hasPickupCode = !order.shipment?.pickupCode.isNullOrBlank()
        val type = when {
            order.status == OrderStatus.PENDING_PICKUP || (order.status == OrderStatus.SHIPPING && hasPickupCode) -> OrderAlertType.PICKUP_OVERDUE
            order.status == OrderStatus.SHIPPING -> OrderAlertType.SHIPPING_STALLED
            order.status == OrderStatus.TO_SHIP -> OrderAlertType.SHIPMENT_DELAYED
            else -> null
        } ?: return@mapNotNull null
        val baseTime = if (type == OrderAlertType.SHIPMENT_DELAYED) order.createdAt
        else order.shipment?.events?.maxByOrNull { it.occurredAt }?.occurredAt ?: order.createdAt
        val elapsed = Duration.between(baseTime, now).toHours().coerceAtLeast(0)
        val threshold = if (type == OrderAlertType.PICKUP_OVERDUE) 24L else 72L
        if (elapsed < threshold) return@mapNotNull null
        val urgent = elapsed >= if (type == OrderAlertType.PICKUP_OVERDUE) 48L else 120L
        val days = elapsed / 24
        val message = when (type) {
            OrderAlertType.PICKUP_OVERDUE -> if (urgent) "已到站 ${days} 天未取，注意防滞留费" else "已到站超过 ${elapsed} 小时，请尽快取件"
            OrderAlertType.SHIPPING_STALLED -> "物流已 ${days} 天无更新，建议核实快递进度"
            OrderAlertType.SHIPMENT_DELAYED -> "下单已 ${days} 天未发货，建议联系商家"
        }
        val badge = when (type) {
            OrderAlertType.PICKUP_OVERDUE -> if (urgent) "超期${days}天" else "待取${elapsed}h"
            OrderAlertType.SHIPPING_STALLED -> "滞留${days}天"
            OrderAlertType.SHIPMENT_DELAYED -> "未发${days}天"
        }
        OrderAlert(order, type, if (urgent) OrderAlertSeverity.URGENT else OrderAlertSeverity.WARNING, elapsed, message, badge)
    }
    .sortedWith(compareBy<OrderAlert> { if (it.severity == OrderAlertSeverity.URGENT) 0 else 1 }
        .thenBy { when (it.type) { OrderAlertType.PICKUP_OVERDUE -> 0; OrderAlertType.SHIPPING_STALLED -> 1; OrderAlertType.SHIPMENT_DELAYED -> 2 } }
        .thenByDescending { it.durationHours })
    .toList()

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
