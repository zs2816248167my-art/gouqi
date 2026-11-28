package com.example.shoppinghub.data.tracking

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PLACEHOLDER_CARRIER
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
        "(?:运单号|快递单号|物流单号|(?<![订交易账退售后])单号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,24})" +
            "|\\b((?:SF|JD|JDV|JDX|JT|YT|ZT|ST|YD|DPK|DBL|EA|EB)[A-Za-z0-9]{8,20})\\b" +
            "|\\b(7[3578]\\d{10,14}|4[36]\\d{11,13}|31\\d{11,13}|9[78]\\d{11,13})\\b",
    )
    private val pickupCodePattern = Regex(
        "(?:取件码|提货码|取货码|取件密码|凭码)\\s*(?:为|是|:|：)?\\s*([A-Za-z0-9]{1,4}(?:-[A-Za-z0-9]{1,6}){1,3}|[0-9]{4,8}|[A-Za-z]\\d{3,6})",
    )
    private val stationPattern = Regex("(菜鸟驿站|丰巢快递柜|丰巢柜|丰巢|兔喜生活|兔喜超市|兔喜|妈妈驿站|熊猫快收|快宝驿站|京东自提柜|京东帮|快递驿站|快递柜|自提点)")
    private val bracketTitlePattern = Regex("[「【\\[《]([^」】\\]》]{2,40})[」】\\]》]")
    private val quotedGoodsPattern = Regex("(?:购买的|您购买的|商品)\\s*[:：]?\\s*[「【\"']?([^，。,！!\\n]{2,36})")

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
        val pickupCode = pickupCodePattern.find(combined)?.groupValues?.getOrNull(1)?.trim()
        val pickupStation = stationPattern.find(combined)?.groupValues?.getOrNull(1)?.trim()

        if (trackingNo.isEmpty() && pickupCode == null && !isExplicitShipmentMessage(combined)) {
            return null
        }

        val platform = detectPlatform(combined, packageName)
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
            pickupCode = pickupCode,
            pickupStation = pickupStation,
            status = status,
            eventDescription = combined.take(120),
            dedupeKey = dedupeSeed,
        )
    }

    private fun isExplicitShipmentMessage(text: String): Boolean {
        val shipmentAction = listOf("已发货", "派送中", "正在派送", "已签收", "已揽收", "待取件", "已到达", "已入库")
        return shipmentAction.any { text.contains(it) } &&
            (text.contains("包裹") || text.contains("快递") || text.contains("物流") || text.contains("订单"))
    }

    private fun extractTrackingNo(text: String): String {
        val match = trackingNumberPattern.find(text) ?: return ""
        return (1..3).firstNotNullOfOrNull { idx ->
            match.groupValues.getOrNull(idx)?.takeIf(String::isNotBlank)
        }.orEmpty().trim()
    }

    private fun detectPlatform(text: String, packageName: String?): ShoppingPlatform {
        packageName?.trim()?.lowercase()?.let { pkg ->
            packagePlatformMap[pkg]?.let { return it }
        }
        return when {
            text.contains("抖音商城") || text.contains("抖音") -> ShoppingPlatform.DOUYIN
            text.contains("天猫") -> ShoppingPlatform.TMALL
            text.contains("淘宝") -> ShoppingPlatform.TAOBAO
            text.contains("京东") -> ShoppingPlatform.JD
            text.contains("拼多多") -> ShoppingPlatform.PDD
            else -> ShoppingPlatform.TAOBAO
        }
    }

    private fun detectStatus(text: String, pickupCode: String?): OrderStatus = when {
        listOf("已退款", "退款成功").any { text.contains(it) } -> OrderStatus.REFUNDED
        listOf("退款", "售后").any { text.contains(it) } -> OrderStatus.AFTER_SALE
        listOf("已签收", "已取件", "已代收", "签收成功").any { text.contains(it) } -> OrderStatus.DELIVERED
        pickupCode != null || listOf("待取件", "派送中", "正在派送", "已发货", "已揽收", "到达", "已入库", "包裹")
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
        return "${platform.label}包裹（$sourceLabel）"
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }
}
