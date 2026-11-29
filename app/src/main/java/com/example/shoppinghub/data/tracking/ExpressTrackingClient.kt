package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64

data class ExpressQueryResult(
    val success: Boolean,
    val shipment: Shipment? = null,
    val suggestedStatus: OrderStatus? = null,
    val errorMessage: String? = null,
)

object ExpressTrackingClient {
    private val timeFormats = listOf(
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
        DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
    )

    fun query(
        config: ExpressTrackingConfig,
        carrierName: String,
        trackingNo: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ExpressQueryResult {
        if (!config.isConfigured()) {
            return ExpressQueryResult(false, errorMessage = "尚未配置快递查询 API Key")
        }
        val cleanTracking = trackingNo.trim()
        if (cleanTracking.length < 6) {
            return ExpressQueryResult(false, errorMessage = "运单号格式无效")
        }
        val carrier = ExpressCarrierDetector.detect(carrierName, cleanTracking)
            ?: return ExpressQueryResult(false, errorMessage = "暂未识别该运单号对应的快递公司，请先补充快递公司名称")

        return when (config.provider) {
            ExpressTrackingProvider.NONE -> ExpressQueryResult(false, errorMessage = "未启用实时 API 查询")
            ExpressTrackingProvider.KUAIDI100 -> queryKuaidi100(config, carrier, cleanTracking, zoneId)
            ExpressTrackingProvider.KDNIAO -> queryKdniao(config, carrier, cleanTracking, zoneId)
        }
    }

    fun signKuaidi100(paramJson: String, apiKey: String, customerId: String): String =
        md5Hex(paramJson + apiKey + customerId).uppercase()

    fun signKdniao(requestData: String, appKey: String): String {
        val hex = md5Hex(requestData + appKey).lowercase()
        return Base64.getEncoder().encodeToString(hex.toByteArray(StandardCharsets.UTF_8))
    }

    @Suppress("UNCHECKED_CAST")
    fun parseKuaidi100Response(
        jsonText: String,
        carrierName: String,
        trackingNo: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ExpressQueryResult {
        val root = SimpleJson.parseObject(jsonText)
            ?: return ExpressQueryResult(false, errorMessage = "快递100返回格式异常")
        val statusCode = root["status"]?.toString().orEmpty()
        val returnCode = root["returnCode"]?.toString().orEmpty()
        if ((statusCode.isNotEmpty() && statusCode != "200") || (returnCode.isNotEmpty() && returnCode != "200")) {
            val msg = root["message"]?.toString().orEmpty().ifBlank { "快递100查询失败" }
            return ExpressQueryResult(false, errorMessage = msg)
        }

        val stateCode = root["state"]?.toString().orEmpty()
        val data = root["data"] as? List<Any?> ?: emptyList()
        val events = data.mapNotNull { item ->
            val obj = item as? Map<String, Any?> ?: return@mapNotNull null
            val desc = obj["context"]?.toString()?.trim().orEmpty()
            if (desc.isEmpty()) return@mapNotNull null
            val timeStr = obj["ftime"]?.toString().orEmpty().ifBlank { obj["time"]?.toString().orEmpty() }
            val occurredAt = parseTime(timeStr, zoneId)
            val area = obj["areaName"]?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ShipmentEvent(description = desc, location = area, occurredAt = occurredAt)
        }.sortedByDescending(ShipmentEvent::occurredAt)

        val rawStatus = mapExpressState(stateCode)
        val latestDesc = events.firstOrNull()?.description.orEmpty()
        val suggestedStatus = if (rawStatus == OrderStatus.DELIVERED && ParcelMessageParser.isProxyPickupDelivered(latestDesc)) {
            OrderStatus.SHIPPING
        } else {
            rawStatus
        }
        val pickupInfo = ParcelMessageParser.extractPickupInfo(events, isDelivered = suggestedStatus == OrderStatus.DELIVERED)

        return ExpressQueryResult(
            success = true,
            shipment = Shipment(
                company = carrierName,
                trackingNo = trackingNo,
                state = suggestedStatus.label,
                events = events,
                pickupCode = pickupInfo.pickupCode,
                pickupStation = pickupInfo.pickupStation,
            ),
            suggestedStatus = suggestedStatus,
        )
    }

    @Suppress("UNCHECKED_CAST")
    fun parseKdniaoResponse(
        jsonText: String,
        carrierName: String,
        trackingNo: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ExpressQueryResult {
        val root = SimpleJson.parseObject(jsonText)
            ?: return ExpressQueryResult(false, errorMessage = "快递鸟返回格式异常")
        if (root["Success"] != true) {
            val reason = root["Reason"]?.toString().orEmpty().ifBlank { "快递鸟查询失败" }
            return ExpressQueryResult(false, errorMessage = reason)
        }

        val stateCode = root["State"]?.toString().orEmpty()
        val traces = root["Traces"] as? List<Any?> ?: emptyList()
        val events = traces.mapNotNull { item ->
            val obj = item as? Map<String, Any?> ?: return@mapNotNull null
            val desc = obj["AcceptStation"]?.toString()?.trim().orEmpty()
            if (desc.isEmpty()) return@mapNotNull null
            val occurredAt = parseTime(obj["AcceptTime"]?.toString().orEmpty(), zoneId)
            val location = obj["Location"]?.toString()?.trim()?.takeIf(String::isNotEmpty)
            ShipmentEvent(description = desc, location = location, occurredAt = occurredAt)
        }.sortedByDescending(ShipmentEvent::occurredAt)

        val rawStatus = mapExpressState(stateCode)
        val latestDesc = events.firstOrNull()?.description.orEmpty()
        val suggestedStatus = if (rawStatus == OrderStatus.DELIVERED && ParcelMessageParser.isProxyPickupDelivered(latestDesc)) {
            OrderStatus.SHIPPING
        } else {
            rawStatus
        }
        val pickupInfo = ParcelMessageParser.extractPickupInfo(events, isDelivered = suggestedStatus == OrderStatus.DELIVERED)

        return ExpressQueryResult(
            success = true,
            shipment = Shipment(
                company = carrierName,
                trackingNo = trackingNo,
                state = suggestedStatus.label,
                events = events,
                pickupCode = pickupInfo.pickupCode,
                pickupStation = pickupInfo.pickupStation,
            ),
            suggestedStatus = suggestedStatus,
        )
    }

    private fun queryKuaidi100(
        config: ExpressTrackingConfig,
        carrier: CarrierInfo,
        trackingNo: String,
        zoneId: ZoneId,
    ): ExpressQueryResult = runCatching {
        val paramMap = linkedMapOf(
            "com" to carrier.kuaidi100Code,
            "num" to trackingNo,
        ).apply {
            if (config.phoneLast4.isNotBlank()) put("phone", config.phoneLast4)
        }
        val paramJson = SimpleJson.stringifyObject(paramMap)
        val sign = signKuaidi100(paramJson, config.apiKey, config.customerId)
        val body = postForm(
            endpoint = "https://poll.kuaidi100.com/poll/query.do",
            params = mapOf(
                "customer" to config.customerId,
                "sign" to sign,
                "param" to paramJson,
            ),
        )
        parseKuaidi100Response(body, carrier.displayName, trackingNo, zoneId)
    }.getOrElse { error ->
        ExpressQueryResult(false, errorMessage = "请求失败：${error.message ?: "网络异常"}")
    }

    private fun queryKdniao(
        config: ExpressTrackingConfig,
        carrier: CarrierInfo,
        trackingNo: String,
        zoneId: ZoneId,
    ): ExpressQueryResult = runCatching {
        val requestMap = linkedMapOf(
            "ShipperCode" to carrier.kdniaoCode,
            "LogisticCode" to trackingNo,
        ).apply {
            if (carrier.kdniaoCode == "SF" && config.phoneLast4.isNotBlank()) {
                put("CustomerName", config.phoneLast4)
            }
        }
        val requestData = SimpleJson.stringifyObject(requestMap)
        val dataSign = signKdniao(requestData, config.apiKey)
        val body = postForm(
            endpoint = "https://api.kdniao.com/Ebusiness/EbusinessOrderHandle.aspx",
            params = mapOf(
                "RequestData" to requestData,
                "EBusinessID" to config.customerId,
                "RequestType" to "1002",
                "DataSign" to dataSign,
                "DataType" to "2",
            ),
        )
        parseKdniaoResponse(body, carrier.displayName, trackingNo, zoneId)
    }.getOrElse { error ->
        ExpressQueryResult(false, errorMessage = "请求失败：${error.message ?: "网络异常"}")
    }

    private fun postForm(endpoint: String, params: Map<String, String>): String {
        val encoded = params.entries.joinToString("&") { (key, value) ->
            "${URLEncoder.encode(key, "UTF-8")}=${URLEncoder.encode(value, "UTF-8")}"
        }
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 10_000
            readTimeout = 12_000
            doOutput = true
            setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
        }
        return try {
            connection.outputStream.use { it.write(encoded.toByteArray(StandardCharsets.UTF_8)) }
            val stream = if (connection.responseCode in 200..299) connection.inputStream else connection.errorStream
            stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
        } finally {
            connection.disconnect()
        }
    }

    private fun mapExpressState(stateCode: String): OrderStatus = when (stateCode.trim()) {
        "3" -> OrderStatus.DELIVERED
        "4" -> OrderStatus.AFTER_SALE
        else -> OrderStatus.SHIPPING
    }

    private fun parseTime(raw: String, zoneId: ZoneId): Instant {
        val text = raw.trim()
        for (formatter in timeFormats) {
            runCatching {
                return LocalDateTime.parse(text, formatter).atZone(zoneId).toInstant()
            }
        }
        return Instant.now()
    }

    private fun md5Hex(input: String): String {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
