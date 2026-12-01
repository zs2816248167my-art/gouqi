package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PLACEHOLDER_CARRIER
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import java.security.MessageDigest

data class CapturedParcel(
    val platform: ShoppingPlatform,
    val title: String,
    val carrier: String,
    val trackingNo: String,
    val pickupCode: String?,
    val pickupStation: String?,
    val status: OrderStatus,
    val eventDescription: String,
    val dedupeKey: String,
)

data class ExtractedPickupInfo(
    val pickupCode: String?,
    val pickupStation: String?,
)

object ParcelMessageParser {
    private val packagePlatformMap = mapOf(
        "com.ss.android.ugc.aweme" to ShoppingPlatform.DOUYIN,
        "com.ss.android.ugc.aweme.lite" to ShoppingPlatform.DOUYIN,
        "com.taobao.taobao" to ShoppingPlatform.TAOBAO,
        "com.tmall.wireless" to ShoppingPlatform.TMALL,
        "com.jingdong.app.mall" to ShoppingPlatform.JD,
        "com.jd.jrapp" to ShoppingPlatform.JD,
        "com.xunmeng.pinduoduo" to ShoppingPlatform.PDD,
    )

    private val trackingKeywords = listOf(
        "取件码", "提货码", "凭码取件", "凭取件码", "驿站", "快递柜", "丰巢", "菜鸟",
        "兔喜", "妈妈驿站", "熊猫快收", "快宝驿站", "快递", "包裹", "运单号", "快递单号",
        "物流单号", "已发货", "派送中", "正在派送", "已签收", "已揽收", "待取件",
    )

    private val otpRejectPattern = Regex("(?:登录|注册|安全|动态|校验|支付)?验证码\\s*[:：]?\\s*\\d{4,8}")
    private val trackingNumberPattern = Regex(
        "(?:运单号|快递单号|物流单号|(?<![订交易账退售后手])单号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,24})" +
            "|(?:顺丰(?:速运)?|中通(?:快递)?|圆通(?:速递)?|申通(?:快递)?|韵达(?:快递)?|极兔(?:速递)?|百世(?:快递)?|德邦(?:快递|物流)?|京东(?:物流|快递)?|中国邮政|邮政(?:快递)?|EMS|菜鸟(?:速递|裹裹)?)\\s*[:：]\\s*([A-Za-z0-9-]{8,24})" +
            "|\\b((?:SF|JD|JDV|JDX|JT|YT|ZT|ST|YD|DPK|DBL|EA|EB)[A-Za-z0-9]{8,20})\\b" +
            "|\\b(7[3578]\\d{10,14}|4[36]\\d{11,13}|31\\d{11,13}|9[78]\\d{11,13})\\b",
    )
    private val phoneLikeNumberPattern = Regex("^1[3-9]\\d{9}$")
    private val pickupCodePattern = Regex(
        "(?:取件码|提货码|取货码|取件密码|凭证码|开箱码|取件号|凭码)\\s*(?:为|是|:|：)?\\s*([A-Za-z0-9]{1,4}(?:-[A-Za-z0-9]{1,6}){1,3}|[0-9]{4,8}|[A-Za-z]\\d{3,6})",
    )
    private val stationSuffixKeywords = "菜鸟驿站|丰巢快递柜|丰巢智能柜|丰巢柜|丰巢|兔喜生活|兔喜超市|兔喜|妈妈驿站|熊猫快收|快宝驿站|京东自提柜|京东帮|快递驿站|快递柜|智能柜|自提柜|驿站|自提点|代收点|服务站"
    private val specificStationActionPattern = Regex(
        "(?:暂存至|暂存于|已存入|存入|已放入|放入|投递至|投递到|送达至|已到达|到达|代收点为|已代收于|已由|放至|放到)\\s*[【\\[]?([^，。,！!；;\\n（）()]{2,52}?(?:$stationSuffixKeywords)[^，。,！!；;\\n（）()]{0,16})[】\\]]?",
    )
    private val specificStationLabelPattern = Regex(
        "(?:取件地址|取件地点|驿站地址|自提点|代收点|签收人)\\s*[:：为是]?\\s*[【\\[]?([^，。,！!；;\\n（）()]{3,52}?(?:$stationSuffixKeywords)[^，。,！!；;\\n（）()]{0,16})[】\\]]?",
    )
    private val pickupAddressPattern = Regex(
        "(?:取件地址|取件地点|驿站地址|自提地址)\\s*[:：为是]\\s*[【\\[]?([^，。,！!；;\\n（）()】\\]]{3,80})",
    )
    private val bracketSpecificStationPattern = Regex(
        "[【\\[]([^】\\]]{4,48}?(?:$stationSuffixKeywords)[^】\\]]{0,12})[】\\]]",
    )
    private val stationPattern = Regex("($stationSuffixKeywords)")
    private val bracketTitlePattern = Regex("[「【\\[《]([^」】\\]》]{2,40})[」】\\]》]")
    private val quotedGoodsPattern = Regex("(?:购买的|您购买的|商品)\\s*[:：]?\\s*[「【\"']?([^，。,！!\\n]{2,36})")
    private val phoneTrimPattern = Regex("\\s*(?:电话|手机|联系|Tel|tel)?\\s*1[3-9]\\d[\\d*\\-]{4,10}.*$")
    private val stationBrandOnlySet = setOf(
        "菜鸟驿站", "丰巢快递柜", "丰巢智能柜", "丰巢柜", "丰巢",
        "兔喜生活", "兔喜超市", "兔喜", "妈妈驿站", "熊猫快收", "快宝驿站",
        "京东自提柜", "京东帮", "快递驿站", "快递柜", "智能柜", "自提柜", "驿站", "自提点", "代收点", "服务站",
    )

    fun parse(
        text: String,
        packageName: String? = null,
        titleHint: String? = null,
    ): CapturedParcel? {
        val combined = listOfNotNull(titleHint?.trim(), text.trim())
            .filter(String::isNotEmpty)
            .joinToString("\n")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (combined.length < 6) return null

        val hasTrackingKeyword = trackingKeywords.any { combined.contains(it, ignoreCase = true) }
        if (otpRejectPattern.containsMatchIn(combined) && !hasTrackingKeyword) return null

        val trackingNo = extractTrackingNo(combined)
        val pickupCode = extractPickupCode(combined)
        val pickupStation = extractPickupStation(combined)

        if (trackingNo.isEmpty() && pickupCode == null && !isExplicitShipmentMessage(combined)) {
            return null
        }

        val platform = detectPlatform(combined, packageName, trackingNo)
        val detectedCarrier = ExpressCarrierDetector.detect(combined, trackingNo)?.displayName.orEmpty()
        val status = detectStatus(combined, pickupCode)
        val title = extractProductTitle(combined, titleHint, platform, detectedCarrier, pickupStation)
        val dedupeSeed = when {
            trackingNo.isNotEmpty() -> trackingNo
            pickupCode != null -> "${platform.name}-${pickupStation.orEmpty()}-$pickupCode"
            else -> sha256Short("${platform.name}-$combined")
        }

        return CapturedParcel(
            platform = platform,
            title = title,
            carrier = detectedCarrier.ifBlank { pickupStation ?: PLACEHOLDER_CARRIER },
            trackingNo = trackingNo,
            pickupCode = if (status == OrderStatus.DELIVERED) null else pickupCode,
            pickupStation = pickupStation,
            status = status,
            eventDescription = combined.take(120),
            dedupeKey = dedupeSeed,
        )
    }

    /**
     * 从物流轨迹列表中自动提取取件码和具体取件地址/驿站。
     * 按时间倒序扫描前 5 条最新节点，确保优先取到最近一次投柜/暂存记录。
     */
    fun extractPickupInfo(
        events: List<ShipmentEvent>,
        isDelivered: Boolean = false,
    ): ExtractedPickupInfo {
        if (events.isEmpty()) return ExtractedPickupInfo(null, null)
        val recent = events.sortedByDescending(ShipmentEvent::occurredAt).take(5)
        val latestDesc = recent.firstOrNull()?.description.orEmpty()
        val proxyPending = isPendingPickupEvent(latestDesc)

        var bestCode: String? = null
        var bestStation: String? = null

        for (event in recent) {
            val fullText = listOfNotNull(event.location?.trim(), event.description.trim())
                .filter(String::isNotEmpty)
                .joinToString(" ")
            if (bestCode == null) {
                bestCode = extractPickupCode(fullText)
            }
            val station = extractPickupStation(fullText)
            if (station != null) {
                if (bestStation == null ||
                    (bestStation in stationBrandOnlySet && station !in stationBrandOnlySet) ||
                    (station.length > bestStation.length && station.contains(bestStation))
                ) {
                    bestStation = station
                }
            }
        }

        val finalCode = if (isDeliveredEvent(latestDesc) || (isDelivered && !proxyPending)) null else bestCode
        return ExtractedPickupInfo(
            pickupCode = finalCode,
            pickupStation = bestStation,
        )
    }

    /** 判断最新轨迹是否属于驿站/快递柜代收待取件（尚未由本人取走） */
    fun isProxyPickupDelivered(latestEventDesc: String): Boolean {
        val text = latestEventDesc.trim()
        if (text.isEmpty()) return false
        if (isPersonallyDelivered(text)) {
            return false
        }
        val hasStationMarker = stationPattern.containsMatchIn(text)
        val hasProxyAction = listOf("暂存", "存入", "已放入", "待取件", "代收", "签收", "取件码", "提货码", "凭码", "已到站", "已到达", "已入库", "已投柜", "已入柜", "请领取", "请及时领取")
            .any(text::contains)
        return hasStationMarker && hasProxyAction
    }

    /** 以最新轨迹区分驿站代收与本人领取，避免历史取件码覆盖已签收结果。 */
    fun resolveShipmentStatus(
        fallbackStatus: OrderStatus,
        events: List<ShipmentEvent>,
        pickupCode: String? = null,
    ): OrderStatus {
        if (fallbackStatus in setOf(OrderStatus.CANCELED, OrderStatus.REFUNDED, OrderStatus.AFTER_SALE)) {
            return fallbackStatus
        }
        val latest = events.maxByOrNull(ShipmentEvent::occurredAt)?.description.orEmpty()
        return when {
            isDeliveredEvent(latest) -> OrderStatus.DELIVERED
            isPendingPickupEvent(latest) -> OrderStatus.PENDING_PICKUP
            fallbackStatus == OrderStatus.DELIVERED -> OrderStatus.DELIVERED
            !pickupCode.isNullOrBlank() -> OrderStatus.PENDING_PICKUP
            else -> fallbackStatus
        }
    }

    private fun isPersonallyDelivered(text: String): Boolean {
        if (Regex("(?:快递员|揽件员|上门).{0,12}(?:已取件|取件成功)").containsMatchIn(text)) return false
        return listOf("本人签收", "签收人：本人", "签收人:本人", "收件人已签收", "已取件", "已取出", "取件成功", "已领取", "已自提").any(text::contains)
    }

    private fun isDeliveredEvent(text: String): Boolean = isPersonallyDelivered(text) ||
        (listOf("已签收", "签收成功").any(text::contains) && !isPendingPickupEvent(text))

    private fun isPendingPickupEvent(text: String): Boolean = !isPersonallyDelivered(text) &&
        (isProxyPickupDelivered(text) || text.contains("待取件") || text.contains("等待取件") || extractPickupCode(text) != null)

    fun extractPickupCode(text: String): String? =
        pickupCodePattern.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }

    fun extractPickupStation(text: String): String? {
        val addressMatch = pickupAddressPattern.find(text)?.groupValues?.getOrNull(1)
            ?.let(::cleanStationName)
        if (!addressMatch.isNullOrBlank()) return addressMatch

        val actionMatch = specificStationActionPattern.find(text)?.groupValues?.getOrNull(1)
            ?.let(::cleanStationName)
        if (!actionMatch.isNullOrBlank()) return actionMatch

        val labelMatch = specificStationLabelPattern.find(text)?.groupValues?.getOrNull(1)
            ?.let(::cleanStationName)
        if (!labelMatch.isNullOrBlank()) return labelMatch

        val bracketMatch = bracketSpecificStationPattern.find(text)?.groupValues?.getOrNull(1)
            ?.let(::cleanStationName)
        if (!bracketMatch.isNullOrBlank()) return bracketMatch

        return stationPattern.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun cleanStationName(raw: String): String {
        return raw
            .replace(phoneTrimPattern, "")
            .replace(Regex("^(?:的|在|于|至|到)\\s*"), "")
            .replace(Regex("(?:保管|代收|待取件|请及时|凭码).*$"), "")
            .trim(' ', '，', '。', '、', ',', '.', '：', ':', '【', '】', '[', ']')
            .take(60)
    }

    private fun isExplicitShipmentMessage(text: String): Boolean {
        val shipmentAction = listOf("已发货", "派送中", "正在派送", "已签收", "已揽收", "待取件", "已到达", "已入库")
        return shipmentAction.any { text.contains(it) } &&
            (text.contains("包裹") || text.contains("快递") || text.contains("物流") || text.contains("订单"))
    }

    private fun extractTrackingNo(text: String): String {
        for (match in trackingNumberPattern.findAll(text)) {
            val candidate = (1..4).firstNotNullOfOrNull { idx ->
                match.groupValues.getOrNull(idx)?.takeIf(String::isNotBlank)
            }.orEmpty().trim()
            if (candidate.isNotEmpty() && !phoneLikeNumberPattern.matches(candidate)) {
                return candidate
            }
        }
        return ""
    }

    private fun detectPlatform(text: String, packageName: String?, trackingNo: String = ""): ShoppingPlatform {
        packageName?.trim()?.lowercase()?.let { pkg ->
            packagePlatformMap[pkg]?.let { return it }
        }
        val upperTrack = trackingNo.trim().uppercase()
        return when {
            text.contains("抖音商城") || text.contains("抖音") -> ShoppingPlatform.DOUYIN
            text.contains("天猫") -> ShoppingPlatform.TMALL
            text.contains("淘宝") -> ShoppingPlatform.TAOBAO
            text.contains("京东") || upperTrack.startsWith("JD") -> ShoppingPlatform.JD
            text.contains("拼多多") || text.contains("多多买菜") -> ShoppingPlatform.PDD
            else -> ShoppingPlatform.OTHER
        }
    }

    private fun detectStatus(text: String, pickupCode: String?): OrderStatus = when {
        listOf("已退款", "退款成功").any { text.contains(it) } -> OrderStatus.REFUNDED
        listOf("退款", "售后").any { text.contains(it) } -> OrderStatus.AFTER_SALE
        isPersonallyDelivered(text) -> OrderStatus.DELIVERED
        listOf("已签收", "已代收", "签收成功").any { text.contains(it) } &&
            !isProxyPickupDelivered(text) -> OrderStatus.DELIVERED
        isProxyPickupDelivered(text) || pickupCode != null || text.contains("待取件") -> OrderStatus.PENDING_PICKUP
        listOf("派送中", "正在派送", "已发货", "已揽收", "到达", "已入库", "包裹")
            .any { text.contains(it) } -> OrderStatus.SHIPPING
        else -> OrderStatus.SHIPPING
    }

    private fun extractProductTitle(
        text: String,
        titleHint: String?,
        platform: ShoppingPlatform,
        carrier: String,
        station: String?,
    ): String {
        val bracketMatches = bracketTitlePattern.findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { candidate ->
                candidate.length >= 2 &&
                    !listOf("菜鸟驿站", "丰巢", "兔喜", "顺丰", "中通", "圆通", "申通", "韵达", "极兔", "抖音", "淘宝", "京东", "拼多多")
                        .any { candidate.equals(it, ignoreCase = true) || candidate.contains("提醒") || candidate.contains("通知") }
            }
            .toList()
        if (bracketMatches.isNotEmpty()) {
            return bracketMatches.first().take(50)
        }

        quotedGoodsPattern.find(text)?.groupValues?.getOrNull(1)?.trim()?.let { goods ->
            if (goods.length >= 2) return goods.take(50)
        }

        val hint = titleHint?.trim().orEmpty()
        if (hint.length >= 3 && !hint.contains("取件") && !hint.contains("物流") && !hint.contains("通知")) {
            return hint.take(50)
        }

        val sourceLabel = when {
            carrier.isNotBlank() -> carrier
            station != null -> station
            else -> platform.label
        }
        return if (platform == ShoppingPlatform.OTHER) {
            if (sourceLabel == platform.label) "快递包裹" else "${sourceLabel}包裹"
        } else {
            "${platform.label}包裹（$sourceLabel）"
        }
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }
}
