package com.example.shoppinghub.data.integration

import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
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
        val normalizedId = orderId.trim()
        val normalizedTitle = title.replace(Regex("\\s+"), " ").trim().take(MAX_TITLE_LENGTH)
        val normalizedStatus = normalizeStatus(statusPrompt) ?: return null
        val amount = amountFen ?: return null
        val timestamp = orderTime?.takeIf { it > 0 } ?: return null
        if (!ORDER_ID_PATTERN.matches(normalizedId) || normalizedTitle.length < 2) return null

        val instant = if (timestamp < MILLIS_TIMESTAMP_THRESHOLD) {
            Instant.ofEpochSecond(timestamp)
        } else {
            Instant.ofEpochMilli(timestamp)
        }
        val date = DATE_FORMATTER.withZone(zoneId).format(instant)
        val amountText = BigDecimal.valueOf(amount, 2).setScale(2).toPlainString()
        val normalizedImg = imageUrl.trim().let { raw ->
            when {
                raw.startsWith("//") -> "https:$raw"
                raw.startsWith("http://", ignoreCase = true) -> "https://${raw.substring(7)}"
                raw.startsWith("https://", ignoreCase = true) -> raw
                else -> ""
            }
        }
        val normalizedVariant = variant.replace(Regex("\\s+"), " ").trim().take(60)
        return buildList {
            add("订单号: $normalizedId")
            add("下单时间: $date")
            add(normalizedTitle)
            if (normalizedVariant.isNotEmpty()) add("规格: $normalizedVariant")
            if (quantity > 1) add("数量: $quantity")
            add("实付款: ¥$amountText")
            add(normalizedStatus)
            trackingNo.trim().takeIf(String::isNotEmpty)?.let { add("快递单号: $it") }
            carrier.trim().takeIf(String::isNotEmpty)?.let { add("承运: $it") }
            normalizedImg.takeIf(String::isNotEmpty)?.let { add("图片: $it") }
            shippingAddress.trim().takeIf(String::isNotEmpty)?.let { add("收货地址: $it") }
        }.joinToString("\n")
    }

    private fun normalizeStatus(value: String): String? =
        WebOrderPageParser.normalizeStatusText(value)

    private companion object {
        const val MAX_TITLE_LENGTH = 100
        const val MILLIS_TIMESTAMP_THRESHOLD = 100_000_000_000L
        val ORDER_ID_PATTERN = Regex("[A-Za-z0-9-]{6,}")
        val DATE_FORMATTER = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)
    }
}
