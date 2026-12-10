package com.example.shoppinghub.data.integration

import java.math.BigDecimal
import java.time.*
import java.time.format.DateTimeFormatter

data class PddPageOrder(
    val orderId: String,
    val title: String,
    val amountFen: Long?,
    val orderTime: Long?,
    val statusPrompt: String,
    val carrier: String = "",
    val trackingNo: String = "",
    val imageUrl: String = "",
    val shippingAddress: String = "",
    val variant: String = "",
    val quantity: Int = 1,
) {
    fun toWebOrderBlock(zoneId: ZoneId = ZoneOffset.UTC): String? {
        val id = orderId.trim()
        val normTitle = title.replace(WS_REGEX, " ").trim().take(MAX_TITLE_LENGTH)
        val normStatus = WebOrderPageParser.normalizeStatusText(statusPrompt) ?: return null
        val amount = amountFen ?: return null
        val ts = orderTime?.takeIf { it > 0 } ?: return null
        if (!ORDER_ID_PATTERN.matches(id) || normTitle.length < 2) return null
        val instant = if (ts < MILLIS_THRESHOLD) Instant.ofEpochSecond(ts) else Instant.ofEpochMilli(ts)
        val date = DATE_FORMATTER.withZone(zoneId).format(instant)
        val amountText = BigDecimal.valueOf(amount, 2).setScale(2).toPlainString()
        val img = imageUrl.trim().let { raw ->
            when {
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("http://", true) -> "https://${raw.substring(7)}"
                raw.startsWith("https://", true) -> raw
                else -> ""
            }
        }
        val normVariant = variant.replace(WS_REGEX, " ").trim().take(60)
        return buildList {
            add("订单号: $id"); add("下单时间: $date"); add(normTitle)
            if (normVariant.isNotEmpty()) add("规格: $normVariant")
            if (quantity > 1) add("数量: $quantity")
            add("实付款: ¥$amountText"); add(normStatus)
            trackingNo.trim().takeIf(String::isNotEmpty)?.let { add("快递单号: $it") }
            carrier.trim().takeIf(String::isNotEmpty)?.let { add("承运: $it") }
            img.takeIf(String::isNotEmpty)?.let { add("图片: $it") }
            shippingAddress.trim().takeIf(String::isNotEmpty)?.let { add("收货地址: $it") }
        }.joinToString("\n")
    }

    private companion object {
        const val MAX_TITLE_LENGTH = 100
        const val MILLIS_THRESHOLD = 100_000_000_000L
        val WS_REGEX = Regex("\\s+")
        val ORDER_ID_PATTERN = Regex("[A-Za-z0-9-]{6,}")
        val DATE_FORMATTER = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)
    }
}
