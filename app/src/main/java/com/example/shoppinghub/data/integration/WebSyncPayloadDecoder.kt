package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.ShoppingPlatform
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.ZoneId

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
}
