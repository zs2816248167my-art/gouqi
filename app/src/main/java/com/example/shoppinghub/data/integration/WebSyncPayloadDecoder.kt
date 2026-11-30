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
import java.time.format.ResolverStyle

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
        DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT),
        DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT),
        DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm:ss").withResolverStyle(ResolverStyle.STRICT),
        DateTimeFormatter.ofPattern("uuuu/MM/dd HH:mm").withResolverStyle(ResolverStyle.STRICT),
    )
    private val relTimeRegex = Regex("(今天|昨天)\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val shortTimeRegex = Regex("(?<!\\d)(\\d{1,2})[-/](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val logisticsActionPattern = Regex(
        "揽收|揽件|签收|派送|投递|转运|分拣|装车|卸车|发往|已到达|已离开|已发出|已发货|已送达|已取件|暂存|存入|入库|出库|" +
            "(?:快件|包裹|快递|邮件).{0,30}(?:到达|离开|运输|发出|配送|退回|异常)|" +
            "\\b(?:delivered|shipment|parcel|transit|dispatched|collected|courier|delivery|tracking)\\b",
        RegexOption.IGNORE_CASE,
    )
    private val productSpecPattern = Regex(
        "\\d+(?:\\.\\d+)?\\s*(?:kg|ml|mg|g|毫升|千克|公斤|克)(?![A-Za-z])|" +
            "\\d+\\s*(?:罐|瓶|盒|袋|桶|提|双)(?:装)?|整箱|桶装|箱装",
        RegexOption.IGNORE_CASE,
    )
    private val productCategoryPattern = Regex("速食|即食|水果|酸奶|汽水|草莓|火锅面")
    private val promotionPattern = Regex("包邮|百亿补贴|限时|特价|抢购|新口味|新货|整箱|(?:\\d+天内|承诺|预计).{0,8}(?:发货|送达)")
    private val recommendationLabelPattern = Regex("^(?:猜你喜欢|为你推荐|为您推荐|商品推荐|相关推荐|推荐商品|看了又看|大家都在买|热卖推荐|更多好物)(?:\\s|[：:]|$)")
    private val logisticsContextPattern = Regex(
        "客服|收件人|寄件人|快递员|配送员|派件员|破损|拒收|拒签|" +
            "请.{0,12}(?:联系|留意|冷藏|取件)|^【[^】]*(?:省|市|区|县|镇|站|中心|提示|备注|说明|异常|通知)[^】]*】",
    )

    /** 只识别高置信商品推荐，保留城市括号轨迹、客服说明及人工物流备注。 */
    fun isRecommendationText(text: String): Boolean {
        val normalized = text.trim()
        if (recommendationLabelPattern.containsMatchIn(normalized)) return true
        if (logisticsActionPattern.containsMatchIn(normalized) || logisticsContextPattern.containsMatchIn(normalized)) return false
        val productSignals = productSpecPattern.containsMatchIn(normalized)
        val hasPromotion = promotionPattern.containsMatchIn(normalized)
        return (productSignals && (normalized.startsWith("【") || hasPromotion)) ||
            (hasPromotion && productCategoryPattern.containsMatchIn(normalized))
    }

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
            if (desc.length < 4 || isRecommendationText(desc)) return@mapNotNull null
            val timeRaw = obj.optString("time").trim()
            // 无平台时间的内容不能伪装成刚发生的物流；预计送达由独立字段保留。
            val occurredAt = parseTraceTimestamp(timeRaw, zoneId) ?: return@mapNotNull null
            val location = obj.optString("location").trim().takeIf(String::isNotEmpty)
            ShipmentEvent(
                description = desc,
                location = location,
                occurredAt = occurredAt,
            )
        }.sortedByDescending(ShipmentEvent::occurredAt)
    }

    fun parseTraceTimestamp(raw: String, zoneId: ZoneId = ZoneId.systemDefault()): Instant? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        runCatching { return Instant.parse(text) }
        text.toLongOrNull()?.let { num ->
            if (num <= 0L) return null
            return runCatching {
                if (num > 100_000_000_000L) Instant.ofEpochMilli(num) else Instant.ofEpochSecond(num)
            }.getOrNull()
        }
        for (formatter in fullTimeFormats) {
            runCatching { return LocalDateTime.parse(text, formatter).atZone(zoneId).toInstant() }
        }
        relTimeRegex.matchEntire(text)?.let { m ->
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
        shortTimeRegex.matchEntire(text)?.let { m ->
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
        return null
    }
}
