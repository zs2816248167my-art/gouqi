package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.OrderDetailPatch
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import org.json.*

/** 统一解析前后台 WebView 注入脚本返回的 JSON 载荷。 */
internal object WebSyncPayloadDecoder {
    private val fullTimeFormats = listOf("uuuu-MM-dd HH:mm:ss", "uuuu-MM-dd HH:mm", "uuuu/MM/dd HH:mm:ss", "uuuu/MM/dd HH:mm")
        .map { DateTimeFormatter.ofPattern(it).withResolverStyle(ResolverStyle.STRICT) }
    private val relTimeRegex = Regex("(今天|昨天)\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val shortTimeRegex = Regex("(?<!\\d)(\\d{1,2})[-/](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val logisticsActionPattern = Regex("揽收|揽件|签收|派送|投递|转运|分拣|装车|卸车|发往|已到达|已离开|已发出|已发货|已送达|已取件|暂存|存入|入库|出库|(?:快件|包裹|快递|邮件).{0,30}(?:到达|离开|运输|发出|配送|退回|异常)|\\b(?:delivered|shipment|parcel|transit|dispatched|collected|courier|delivery|tracking)\\b", RegexOption.IGNORE_CASE)
    private val productSpecPattern = Regex("\\d+(?:\\.\\d+)?\\s*(?:kg|ml|mg|g|毫升|千克|公斤|克)(?![A-Za-z])|\\d+\\s*(?:罐|瓶|盒|袋|桶|提|双)(?:装)?|整箱|桶装|箱装", RegexOption.IGNORE_CASE)
    private val productCategoryPattern = Regex("速食|即食|水果|酸奶|汽水|草莓|火锅面")
    private val promotionPattern = Regex("包邮|百亿补贴|限时|特价|抢购|新口味|新货|整箱|(?:\\d+天内|承诺|预计).{0,8}(?:发货|送达)")
    private val recommendationLabelPattern = Regex("^(?:猜你喜欢|为你推荐|为您推荐|商品推荐|相关推荐|推荐商品|看了又看|大家都在买|热卖推荐|更多好物)(?:\\s|[：:]|$)")
    private val logisticsContextPattern = Regex("客服|收件人|寄件人|快递员|配送员|派件员|破损|拒收|拒签|请.{0,12}(?:联系|留意|冷藏|取件)|^【[^】]*(?:省|市|区|县|镇|站|中心|提示|备注|说明|异常|通知)[^】]*】")

    fun parsePayload(encoded: String?): JSONObject? = runCatching {
        (JSONTokener(encoded ?: "null").nextValue() as? String)?.let(::JSONObject)
    }.getOrNull()

    fun readStringArray(payload: JSONObject, key: String): List<String> = runCatching {
        val arr = payload.optJSONArray(key) ?: JSONArray()
        (0 until arr.length()).map(arr::getString)
    }.getOrDefault(emptyList())

    fun readStructuredOrders(payload: JSONObject, key: String = "structuredOrders"): List<StructuredWebOrder> = runCatching {
        val arr = payload.optJSONArray(key) ?: JSONArray()
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                StructuredWebOrder(
                    o.optString("orderId"), o.optString("title"), o.optString("amount"), o.optString("status"), o.optString("createdAt"),
                    o.optString("variant"), o.optInt("quantity", 1), o.optString("carrier"), o.optString("trackingNo"),
                    o.optString("event"), o.optString("location"), o.optString("imageUrl"), o.optString("shippingAddress"), o.optString("detailUrl"),
                )
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun readPddStructuredBlocks(payload: JSONObject, zoneId: ZoneId = ZoneId.systemDefault()): List<String> = runCatching {
        val arr = payload.optJSONArray("orders") ?: JSONArray()
        (0 until arr.length()).mapNotNull { i ->
            runCatching {
                val o = arr.getJSONObject(i)
                PddPageOrder(
                    o.optString("orderId"), o.optString("title"), o.optLong("amountFen").takeIf { !o.isNull("amountFen") },
                    o.optLong("orderTime").takeIf { !o.isNull("orderTime") }, o.optString("status"), o.optString("carrier"),
                    o.optString("trackingNo"), o.optString("imageUrl"), o.optString("shippingAddress"), o.optString("variant"), o.optInt("quantity", 1),
                ).toWebOrderBlock(zoneId)
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    fun parseImmediateOrders(platform: ShoppingPlatform, payload: JSONObject, zoneId: ZoneId = ZoneId.systemDefault()): WebOrderParseResult =
        if (platform == ShoppingPlatform.PDD) {
            WebOrderPageParser.parse(ShoppingPlatform.PDD, PddOrderBlockMerger.merge(readPddStructuredBlocks(payload, zoneId), readStringArray(payload, "blocks")), zoneId)
        } else {
            WebOrderPageParser.parseCombined(platform, readStructuredOrders(payload), readStringArray(payload, "blocks"), zoneId)
        }

    /** 只识别高置信商品推荐，保留城市括号轨迹、客服说明及人工物流备注。 */
    fun isRecommendationText(text: String): Boolean {
        val n = text.trim()
        if (recommendationLabelPattern.containsMatchIn(n)) return true
        if (logisticsActionPattern.containsMatchIn(n) || logisticsContextPattern.containsMatchIn(n)) return false
        val hasPromo = promotionPattern.containsMatchIn(n)
        return (productSpecPattern.containsMatchIn(n) && (n.startsWith("【") || hasPromo)) || (hasPromo && productCategoryPattern.containsMatchIn(n))
    }

    fun parseDetailPatch(obj: JSONObject, fallbackOrderNumber: String? = null): OrderDetailPatch? {
        val number = obj.optString("orderNumber").trim().ifBlank { fallbackOrderNumber.orEmpty().trim() }
        if (number.isEmpty()) return null
        fun opt(k: String) = obj.optString(k).takeIf(String::isNotBlank)
        return OrderDetailPatch(number, opt("title"), opt("shippingAddress"), opt("carrier"), opt("trackingNo"), opt("variant"), opt("imageUrl"), opt("pickupCode"), opt("pickupStation"), parseShipmentEvents(obj.optJSONArray("events")), opt("etaHint"))
    }

    fun parseShipmentEvents(array: JSONArray?, zoneId: ZoneId = ZoneId.systemDefault()): List<ShipmentEvent> {
        if (array == null || array.length() == 0) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            val obj = array.optJSONObject(idx) ?: return@mapNotNull null
            val desc = obj.optString("context").ifBlank { obj.optString("description") }.trim()
            if (desc.length < 4 || isRecommendationText(desc)) return@mapNotNull null
            val occurredAt = parseTraceTimestamp(obj.optString("time").trim(), zoneId) ?: return@mapNotNull null
            ShipmentEvent(desc, obj.optString("location").trim().takeIf(String::isNotEmpty), occurredAt)
        }.sortedByDescending(ShipmentEvent::occurredAt)
    }

    fun parseTraceTimestamp(raw: String, zoneId: ZoneId = ZoneId.systemDefault()): Instant? {
        val text = raw.trim().ifEmpty { return null }
        runCatching { return Instant.parse(text) }
        text.toLongOrNull()?.let { num ->
            return if (num <= 0L) null else runCatching { if (num > 100_000_000_000L) Instant.ofEpochMilli(num) else Instant.ofEpochSecond(num) }.getOrNull()
        }
        fullTimeFormats.forEach { fmt -> runCatching { return LocalDateTime.parse(text, fmt).atZone(zoneId).toInstant() } }
        relTimeRegex.matchEntire(text)?.groupValues?.let { v ->
            return runCatching {
                val base = LocalDate.now(zoneId)
                LocalDateTime.of(if (v[1] == "昨天") base.minusDays(1) else base, LocalTime.of(v[2].toInt(), v[3].toInt(), v[4].ifBlank { "0" }.toInt())).atZone(zoneId).toInstant()
            }.getOrNull()
        }
        shortTimeRegex.matchEntire(text)?.groupValues?.let { v ->
            return runCatching {
                LocalDateTime.of(LocalDate.of(LocalDate.now(zoneId).year, v[1].toInt(), v[2].toInt()), LocalTime.of(v[3].toInt(), v[4].toInt(), v[5].ifBlank { "0" }.toInt())).atZone(zoneId).toInstant()
            }.getOrNull()
        }
        return null
    }
}
