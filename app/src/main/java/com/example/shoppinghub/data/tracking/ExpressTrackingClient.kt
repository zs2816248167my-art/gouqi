package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.*
import java.net.*
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.Base64

data class ExpressQueryResult(
    val success: Boolean, val shipment: Shipment? = null, val suggestedStatus: OrderStatus? = null, val errorMessage: String? = null,
)

object ExpressTrackingClient {
    private val timeFormats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm").map(DateTimeFormatter::ofPattern)
    private val phoneRequiredKdniaoCodes = setOf("SF", "ZTO", "JD")
    private const val KDNIAO_URL = "https://api.kdniao.com/Ebusiness/EbusinessOrderHandle.aspx"

    fun query(config: ExpressTrackingConfig, carrierName: String, trackingNo: String, zoneId: ZoneId = ZoneId.systemDefault()): ExpressQueryResult {
        val cfg = config.sanitized()
        if (!cfg.isConfigured()) return ExpressQueryResult(false, errorMessage = "尚未配置快递查询 API Key 或商户 ID")
        val no = trackingNo.trim()
        if (no.length < 6) return ExpressQueryResult(false, errorMessage = "运单号格式无效")
        val detected = ExpressCarrierDetector.detect(carrierName, no) ?: autoDetectCarrierRemote(cfg, no)
            ?: return ExpressQueryResult(false, errorMessage = "暂未识别该运单号对应的快递公司，请先在订单中补充快递公司名称")
        if ((detected.kdniaoCode == "SF" || detected.kuaidi100Code == "shunfeng") && cfg.effectivePhoneLast4.isBlank()) {
            return ExpressQueryResult(false, errorMessage = "顺丰查件需校验手机号后 4 位，请先在设置或手机号查件中填写收件手机号")
        }
        return when (cfg.provider) {
            ExpressTrackingProvider.NONE -> ExpressQueryResult(false, errorMessage = "未启用实时 API 查询")
            ExpressTrackingProvider.KUAIDI100 -> queryKuaidi100(cfg, detected, no, zoneId)
            ExpressTrackingProvider.KDNIAO -> queryKdniaoWithFallback(cfg, detected, no, zoneId)
        }
    }

    fun signKuaidi100(paramJson: String, apiKey: String, customerId: String): String = md5Hex(paramJson + apiKey + customerId).uppercase()
    fun signKdniao(requestData: String, appKey: String): String =
        Base64.getEncoder().encodeToString(md5Hex(requestData + appKey).lowercase().toByteArray(StandardCharsets.UTF_8))

    private fun buildSuccessResult(carrierName: String, trackingNo: String, stateCode: String, events: List<ShipmentEvent>): ExpressQueryResult {
        val rawStatus = when (stateCode.trim()) { "3" -> OrderStatus.DELIVERED; "4" -> OrderStatus.AFTER_SALE; else -> OrderStatus.SHIPPING }
        val pickup = ParcelMessageParser.extractPickupInfo(events, isDelivered = rawStatus == OrderStatus.DELIVERED)
        val status = ParcelMessageParser.resolveShipmentStatus(rawStatus, events, pickup.pickupCode)
        return ExpressQueryResult(true, Shipment(carrierName, trackingNo, status.label, events = events, pickupCode = pickup.pickupCode, pickupStation = pickup.pickupStation), status)
    }

    @Suppress("UNCHECKED_CAST")
    fun parseKuaidi100Response(jsonText: String, carrierName: String, trackingNo: String, zoneId: ZoneId = ZoneId.systemDefault()): ExpressQueryResult {
        val root = SimpleJson.parseObject(jsonText) ?: return ExpressQueryResult(false, errorMessage = "快递100返回格式异常")
        val statusCode = root["status"]?.toString().orEmpty()
        val returnCode = root["returnCode"]?.toString().orEmpty()
        if ((statusCode.isNotEmpty() && statusCode != "200") || (returnCode.isNotEmpty() && returnCode != "200") || (root["result"] == false && statusCode.isEmpty())) {
            val rawMsg = root["message"]?.toString().orEmpty().ifBlank { "快递100查询失败" }
            val formatted = when {
                rawMsg.contains("phone", true) || "手机" in rawMsg -> "$rawMsg（请先设置收件手机号或后 4 位）"
                returnCode == "501" -> "$rawMsg（请核对 Customer 授权码与 API Key）"
                returnCode == "400" -> "参数错误：$rawMsg"
                else -> rawMsg
            }
            return ExpressQueryResult(false, errorMessage = formatted)
        }
        val events = (root["data"] as? List<Any?>).orEmpty().mapNotNull { item ->
            val obj = item as? Map<String, Any?> ?: return@mapNotNull null
            val desc = obj["context"]?.toString()?.trim().orEmpty().ifEmpty { return@mapNotNull null }
            val timeStr = obj["ftime"]?.toString().orEmpty().ifBlank { obj["time"]?.toString().orEmpty() }
            ShipmentEvent(desc, obj["areaName"]?.toString()?.trim()?.takeIf(String::isNotEmpty), parseTime(timeStr, zoneId))
        }.sortedByDescending(ShipmentEvent::occurredAt)
        return buildSuccessResult(carrierName, trackingNo, root["state"]?.toString().orEmpty(), events)
    }

    @Suppress("UNCHECKED_CAST")
    fun parseKdniaoResponse(jsonText: String, carrierName: String, trackingNo: String, zoneId: ZoneId = ZoneId.systemDefault()): ExpressQueryResult {
        val root = SimpleJson.parseObject(jsonText) ?: return ExpressQueryResult(false, errorMessage = "快递鸟返回格式异常")
        if (root["Success"] != true) {
            val reason = root["Reason"]?.toString().orEmpty().ifBlank { "快递鸟查询失败" }
            val formatted = when {
                "手机号" in reason || reason.contains("CustomerName", true) -> "$reason（请设置收件手机号或后 4 位）"
                "1002" in reason || "8001" in reason -> "$reason（可在 API 设置中切换 8001/1002 接口版本）"
                else -> reason
            }
            return ExpressQueryResult(false, errorMessage = formatted)
        }
        val events = (root["Traces"] as? List<Any?>).orEmpty().mapNotNull { item ->
            val obj = item as? Map<String, Any?> ?: return@mapNotNull null
            val desc = obj["AcceptStation"]?.toString()?.trim().orEmpty().ifEmpty { return@mapNotNull null }
            ShipmentEvent(desc, obj["Location"]?.toString()?.trim()?.takeIf(String::isNotEmpty), parseTime(obj["AcceptTime"]?.toString().orEmpty(), zoneId))
        }.sortedByDescending(ShipmentEvent::occurredAt)
        return buildSuccessResult(carrierName, trackingNo, root["State"]?.toString().orEmpty(), events)
    }

    private fun autoDetectCarrierRemote(config: ExpressTrackingConfig, trackingNo: String): CarrierInfo? = runCatching {
        when (config.provider) {
            ExpressTrackingProvider.KUAIDI100 -> {
                val raw = request("https://www.kuaidi100.com/autonumber/auto?num=${URLEncoder.encode(trackingNo, "UTF-8")}&key=${URLEncoder.encode(config.apiKey, "UTF-8")}")
                val code = (SimpleJson.parseArray(raw)?.firstOrNull() as? Map<*, *>)?.get("comCode")?.toString()?.trim().orEmpty()
                if (code.isEmpty()) null else ExpressCarrierDetector.detect(code, trackingNo) ?: CarrierInfo(code.uppercase(), code, code.uppercase())
            }
            ExpressTrackingProvider.KDNIAO -> {
                val reqData = SimpleJson.stringifyObject(mapOf("LogisticCode" to trackingNo))
                val body = request(KDNIAO_URL, mapOf("RequestData" to reqData, "EBusinessID" to config.customerId, "RequestType" to "2002", "DataSign" to signKdniao(reqData, config.apiKey), "DataType" to "2"))
                val root = SimpleJson.parseObject(body)?.takeIf { it["Success"] == true } ?: return@runCatching null
                val first = (root["Shippers"] as? List<*>)?.firstOrNull() as? Map<*, *> ?: return@runCatching null
                val code = first["ShipperCode"]?.toString()?.trim().orEmpty()
                val name = first["ShipperName"]?.toString()?.trim().orEmpty()
                if (code.isEmpty()) null else ExpressCarrierDetector.detect(name.ifBlank { code }, trackingNo) ?: CarrierInfo(name.ifBlank { code }, code.lowercase(), code)
            }
            ExpressTrackingProvider.NONE -> null
        }
    }.getOrNull()

    private fun queryKuaidi100(config: ExpressTrackingConfig, carrier: CarrierInfo, trackingNo: String, zoneId: ZoneId): ExpressQueryResult = runCatching {
        val paramMap = linkedMapOf("com" to carrier.kuaidi100Code, "num" to trackingNo).apply {
            config.effectivePhoneLast4.takeIf(String::isNotBlank)?.let { put("phone", it) }
        }
        val paramJson = SimpleJson.stringifyObject(paramMap)
        val body = request("https://poll.kuaidi100.com/poll/query.do", mapOf("customer" to config.customerId, "sign" to signKuaidi100(paramJson, config.apiKey, config.customerId), "param" to paramJson))
        parseKuaidi100Response(body, carrier.displayName, trackingNo, zoneId)
    }.getOrElse { ExpressQueryResult(false, errorMessage = "请求失败：${it.message ?: "网络异常"}") }

    private fun queryKdniaoWithFallback(config: ExpressTrackingConfig, carrier: CarrierInfo, trackingNo: String, zoneId: ZoneId): ExpressQueryResult {
        val primary = config.kdniaoRequestType
        val first = queryKdniaoSingle(config, carrier, trackingNo, primary, zoneId)
        if (first.success || listOf("权限", "未开通", "不支持", "接口", "RequestType", "套餐").none { it in first.errorMessage.orEmpty() }) return first
        val fallback = if (primary == ExpressTrackingConfig.DEFAULT_KDNIAO_REQUEST_TYPE) ExpressTrackingConfig.KDNIAO_FREE_REQUEST_TYPE else ExpressTrackingConfig.DEFAULT_KDNIAO_REQUEST_TYPE
        return queryKdniaoSingle(config, carrier, trackingNo, fallback, zoneId).takeIf { it.success } ?: first
    }

    private fun queryKdniaoSingle(config: ExpressTrackingConfig, carrier: CarrierInfo, trackingNo: String, requestType: String, zoneId: ZoneId): ExpressQueryResult = runCatching {
        val reqMap = linkedMapOf("ShipperCode" to carrier.kdniaoCode, "LogisticCode" to trackingNo).apply {
            if (carrier.kdniaoCode in phoneRequiredKdniaoCodes && config.effectivePhoneLast4.isNotBlank()) put("CustomerName", config.effectivePhoneLast4)
        }
        val reqData = SimpleJson.stringifyObject(reqMap)
        val body = request(KDNIAO_URL, mapOf("RequestData" to reqData, "EBusinessID" to config.customerId, "RequestType" to requestType, "DataSign" to signKdniao(reqData, config.apiKey), "DataType" to "2"))
        parseKdniaoResponse(body, carrier.displayName, trackingNo, zoneId)
    }.getOrElse { ExpressQueryResult(false, errorMessage = "请求失败：${it.message ?: "网络异常"}") }

    private fun request(endpoint: String, formParams: Map<String, String>? = null): String {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = if (formParams == null) "GET" else "POST"
            connectTimeout = if (formParams == null) 8_000 else 10_000
            readTimeout = if (formParams == null) 10_000 else 12_000
            if (formParams != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
            }
        }
        return try {
            formParams?.let { params ->
                val encoded = params.entries.joinToString("&") { (k, v) -> "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}" }
                conn.outputStream.use { it.write(encoded.toByteArray(StandardCharsets.UTF_8)) }
            }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            stream?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() }.orEmpty()
        } finally { conn.disconnect() }
    }

    private fun parseTime(raw: String, zoneId: ZoneId): Instant {
        val text = raw.trim()
        timeFormats.forEach { fmt -> runCatching { return LocalDateTime.parse(text, fmt).atZone(zoneId).toInstant() } }
        return Instant.now()
    }

    private fun md5Hex(input: String): String =
        MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
