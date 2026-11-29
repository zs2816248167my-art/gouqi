package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.OrderDetailPatch
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 统一解析内置网页与后台无头 WebView 注入脚本返回的 JSON 载荷，
 * 避免前后台同步引擎重复维护结构化订单与拼多多块提取逻辑。
 */
internal object WebSyncPayloadDecoder {
    fun parsePayload(encoded: String?): JSONObject? = runCatching {
        val json = JSONTokener(encoded ?: "null").nextValue() as? String ?: return@runCatching null
        JSONObject(json)
    }.getOrNull()

    fun readStringArray(payload: JSONObject, key: String): List<String> = runCatching {
        val array = payload.optJSONArray(key) ?: JSONArray()
        (0 until array.length()).map(array::getString)
    }.getOrDefault(emptyList())

    fun readStructuredOrders(
        payload: JSONObject,
        key: String = "structuredOrders",
    ): List<StructuredWebOrder> = runCatching {
        val array = payload.optJSONArray(key) ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            runCatching {
                val obj = array.getJSONObject(index)
                StructuredWebOrder(
                    orderId = obj.optString("orderId"),
                    title = obj.optString("title"),
                    amount = obj.optString("amount"),
                    status = obj.optString("status"),
                    createdAt = obj.optString("createdAt"),
                    variant = obj.optString("variant"),
                    quantity = obj.optInt("quantity", 1),
                    carrier = obj.optString("carrier"),
                    trackingNo = obj.optString("trackingNo"),
                    event = obj.optString("event"),
                    location = obj.optString("location"),
                    imageUrl = obj.optString("imageUrl"),
                    shippingAddress = obj.optString("shippingAddress"),
                    detailUrl = obj.optString("detailUrl"),
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun readPddStructuredBlocks(
        payload: JSONObject,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<String> = runCatching {
        val array = payload.optJSONArray("orders") ?: JSONArray()
        (0 until array.length()).mapNotNull { index ->
            runCatching {
                val order = array.getJSONObject(index)
                PddPageOrder(
                    orderId = order.optString("orderId"),
                    title = order.optString("title"),
                    amountFen = order.optLong("amountFen").takeIf { !order.isNull("amountFen") },
                    orderTime = order.optLong("orderTime").takeIf { !order.isNull("orderTime") },
                    statusPrompt = order.optString("status"),
                    carrier = order.optString("carrier"),
                    trackingNo = order.optString("trackingNo"),
                    imageUrl = order.optString("imageUrl"),
                    shippingAddress = order.optString("shippingAddress"),
                    variant = order.optString("variant"),
                    quantity = order.optInt("quantity", 1),
                ).toWebOrderBlock(zoneId)
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun parseImmediateOrders(
        platform: ShoppingPlatform,
        payload: JSONObject,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): WebOrderParseResult = if (platform == ShoppingPlatform.PDD) {
        val structuredBlocks = readPddStructuredBlocks(payload, zoneId)
        val domBlocks = readStringArray(payload, "blocks")
        val merged = PddOrderBlockMerger.merge(structuredBlocks, domBlocks)
        WebOrderPageParser.parse(ShoppingPlatform.PDD, merged, zoneId)
    } else {
        val structured = readStructuredOrders(payload)
        val blocks = readStringArray(payload, "blocks")
        WebOrderPageParser.parseCombined(platform, structured, blocks, zoneId)
    }

    private val fullTimeFormats = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
    )
    private val relTimeRegex = Regex("(今天|昨天)\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val shortTimeRegex = Regex("(?<!\\d)(\\d{1,2})[-/](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")

    fun parseDetailPatch(obj: JSONObject, fallbackOrderNumber: String? = null): OrderDetailPatch? {
        val number = obj.optString("orderNumber").trim().ifBlank { fallbackOrderNumber.orEmpty().trim() }
        if (number.isEmpty()) return null
        return OrderDetailPatch(
            orderNumber = number,
            title = obj.optString("title").takeIf(String::isNotBlank),
            shippingAddress = obj.optString("shippingAddress").takeIf(String::isNotBlank),
            carrier = obj.optString("carrier").takeIf(String::isNotBlank),
            trackingNo = obj.optString("trackingNo").takeIf(String::isNotBlank),
            variant = obj.optString("variant").takeIf(String::isNotBlank),
            imageUrl = obj.optString("imageUrl").takeIf(String::isNotBlank),
            pickupCode = obj.optString("pickupCode").takeIf(String::isNotBlank),
            pickupStation = obj.optString("pickupStation").takeIf(String::isNotBlank),
            events = parseShipmentEvents(obj.optJSONArray("events")),
            etaHint = obj.optString("etaHint").takeIf(String::isNotBlank),
        )
    }

    fun parseShipmentEvents(
        array: JSONArray?,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<ShipmentEvent> {
        if (array == null || array.length() == 0) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            val obj = array.optJSONObject(idx) ?: return@mapNotNull null
            val desc = obj.optString("context").ifBlank { obj.optString("description") }.trim()
            if (desc.length < 4) return@mapNotNull null
            val timeRaw = obj.optString("time").trim()
            val location = obj.optString("location").trim().takeIf(String::isNotEmpty)
            ShipmentEvent(
                description = desc,
                location = location,
                occurredAt = parseTraceTimestamp(timeRaw, zoneId),
            )
        }.sortedByDescending(ShipmentEvent::occurredAt)
    }

    fun parseTraceTimestamp(raw: String, zoneId: ZoneId = ZoneId.systemDefault()): Instant {
        val text = raw.trim()
        if (text.isEmpty()) return Instant.now()
        text.toLongOrNull()?.let { num ->
            return if (num > 100_000_000_000L) Instant.ofEpochMilli(num) else Instant.ofEpochSecond(num)
        }
        for (formatter in fullTimeFormats) {
            runCatching { return LocalDateTime.parse(text, formatter).atZone(zoneId).toInstant() }
        }
        relTimeRegex.find(text)?.let { m ->
            runCatching {
                val base = LocalDate.now(zoneId)
                val date = if (m.groupValues[1] == "昨天") base.minusDays(1) else base
                val time = LocalTime.of(
                    m.groupValues[2].toInt(),
                    m.groupValues[3].toInt(),
                    m.groupValues[4].ifBlank { "0" }.toInt(),
                )
                return LocalDateTime.of(date, time).atZone(zoneId).toInstant()
            }
        }
        shortTimeRegex.find(text)?.let { m ->
            runCatching {
                val base = LocalDate.now(zoneId)
                val date = LocalDate.of(base.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                val time = LocalTime.of(
                    m.groupValues[3].toInt(),
                    m.groupValues[4].toInt(),
                    m.groupValues[5].ifBlank { "0" }.toInt(),
                )
                return LocalDateTime.of(date, time).atZone(zoneId).toInstant()
            }
        }
        return Instant.now()
    }
}
