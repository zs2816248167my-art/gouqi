package com.example.shoppinghub.data.model

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate

const val PLACEHOLDER_CARRIER = "承运商待补充"

enum class ShoppingPlatform(val label: String) {
    JD("京东"),
    PDD("拼多多"),
    TAOBAO("淘宝"),
    TMALL("天猫"),
    DOUYIN("抖音商城"),
    OTHER("快递/其他");

    companion object {
        val syncablePlatforms: List<ShoppingPlatform> = listOf(JD, PDD, TAOBAO, TMALL, DOUYIN)
    }
}

enum class OrderStatus(val label: String) {
    TO_PAY("待付款"),
    TO_SHIP("待发货"),
    SHIPPING("运输中"),
    PENDING_PICKUP("待签收"),
    DELIVERED("已签收"),
    AFTER_SALE("售后中"),
    REFUNDED("已退款"),
    CANCELED("已取消");

    /** 订单是否已进入终结态，终结态订单不再计入进行中数量且增量同步遇到即可停止回溯 */
    val isTerminal: Boolean
        get() = this == DELIVERED || this == REFUNDED || this == CANCELED

    /** 已退款或已取消订单不应参与消费统计，也不应从导入文件写入订单库。 */
    val isRefundedOrCanceled: Boolean
        get() = this == REFUNDED || this == CANCELED
}

data class OrderItem(
    val title: String,
    val variant: String? = null,
    val quantity: Int = 1,
    val imageUrl: String? = null,
)

data class ShipmentEvent(
    val description: String,
    val location: String? = null,
    val occurredAt: Instant,
)

data class Shipment(
    val company: String,
    val trackingNo: String,
    val state: String,
    val eta: LocalDate? = null,
    val events: List<ShipmentEvent> = emptyList(),
    val pickupCode: String? = null,
    val pickupStation: String? = null,
) {
    /** 过滤占位符后的可展示承运商名称。 */
    val displayCarrier: String?
        get() = company.trim().takeUnless { it.isEmpty() || it == PLACEHOLDER_CARRIER }
}

enum class OrderSortOption(val label: String) {
    TIME_DESC("最新下单"),
    TIME_ASC("最早下单"),
    AMOUNT_DESC("金额从高到低"),
    AMOUNT_ASC("金额从低到高"),
}

data class Order(
    val id: String,
    val platform: ShoppingPlatform,
    val title: String,
    val items: List<OrderItem>,
    val totalAmountFen: Long,
    val status: OrderStatus,
    val createdAt: Instant,
    val shipment: Shipment? = null,
    val isDemo: Boolean = false,
    val shippingAddress: String? = null,
) {
    fun displayOrderNumber(): String = id
        .removePrefix("ORDER-${platform.name}-")
        .removePrefix("MANUAL-${platform.name}-")
        .removePrefix("AUTO-")
}

fun Long.toYuan(): String = String.format(java.util.Locale.US, "%.2f", this / 100.0)

/** 将带人民币符号或千分位逗号的金额文本安全解析为分（四舍五入），无效格式返回 null。 */
fun parseYuanToFenOrNull(raw: String): Long? = runCatching {
    val cleaned = raw.trim()
        .removePrefix("¥")
        .removePrefix("￥")
        .replace(",", "")
        .trim()
    if (cleaned.isEmpty()) return null
    BigDecimal(cleaned)
        .multiply(BigDecimal(100))
        .setScale(0, RoundingMode.HALF_UP)
        .longValueExact()
}.getOrNull()
