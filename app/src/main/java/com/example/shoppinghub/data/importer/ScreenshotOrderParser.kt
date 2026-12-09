package com.example.shoppinghub.data.importer

import com.example.shoppinghub.data.capture.ScreenBounds
import com.example.shoppinghub.data.integration.WebOrderPageParser
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.parseYuanToFenOrNull
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

data class OcrTextLine(
    val text: String,
    val bounds: ScreenBounds? = null,
)

data class ParsedScreenshotOrder(
    val platform: ShoppingPlatform,
    val platformAutoDetected: Boolean,
    val platformHint: String,
    val orderNumber: String,
    val title: String,
    val variant: String,
    val quantity: Int,
    val totalAmountFen: Long?,
    val status: OrderStatus,
    val createdAt: Instant,
    val shippingAddress: String,
    val carrier: String,
    val trackingNo: String,
    val pickupCode: String,
    val pickupStation: String,
    val events: List<ShipmentEvent>,
    val rawText: String,
    val productImageCropRect: ScreenBounds? = null,
) {
    val filledFieldCount: Int
        get() = listOf(
            orderNumber.isNotBlank(),
            title.isNotBlank(),
            variant.isNotBlank(),
            totalAmountFen != null && totalAmountFen > 0L,
            shippingAddress.isNotBlank(),
            trackingNo.isNotBlank(),
            carrier.isNotBlank(),
            pickupCode.isNotBlank(),
            events.isNotEmpty(),
        ).count { it }
}

/**
 * 纯 Kotlin 截图 OCR 文本解析器：
 * 按坐标聚类行序，自动识别电商平台/快递包裹并结构化抽取订单号、商品名、规格、金额、收货地址与物流轨迹。
 */
object ScreenshotOrderParser {
    private val pddOrderSnPattern = Regex("\\b(\\d{6}-\\d{12,18})\\b")
    private val orderIdLabelPattern = Regex("(?:订单编号|订单号|交易单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{8,28})")
    private val longNumericOrderPattern = Regex("\\b(\\d{14,22})\\b")
    private val trackingLabelPattern = Regex("(?:运单号码|运单号|快递单号|物流单号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,26})")
    private val carrierColonTrackingPattern = Regex(
        "(顺丰(?:速运)?|中通(?:快递)?|圆通(?:速递)?|申通(?:快递)?|韵达(?:快递)?|极兔(?:速递)?|百世(?:快递)?|德邦(?:快递|物流)?|京东(?:物流|快递)?|中国邮政|邮政(?:快递)?|EMS|菜鸟(?:速递|裹裹)?)\\s*[:：]?\\s*([A-Za-z0-9-]{8,24})",
    )
    private val knownTrackingPrefixPattern = Regex("\\b((?:SF|JD|JDV|JDX|JT|YT|ZT|ST|YD|DPK|DBL|EA|EB)[A-Za-z0-9]{8,20})\\b", RegexOption.IGNORE_CASE)
    private val phoneRegex = Regex("(1\\d{2}\\*{2,4}\\d{3,4}|1[3-9]\\d{9})")

    private val priorityAmountPatterns = listOf(
        Regex("(?:实付款|实付金额|实付|实际支付|已付款|合计|应付金额|应付)\\s*[:：]?\\s*[¥￥]?\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)\\s*元?"),
        Regex("[¥￥]\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)\\.\\d{1,2})"),
    )
    private val generalCurrencyPattern = Regex("[¥￥]\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)")
    private val splitPrefixRegex = Regex("^(?:实付款|实付金额|实付|合计|总价|应付)[:：]?$")
    private val splitBodyRegex = Regex("^[¥￥]\\s*\\d{1,6}$")
    private val splitFracRegex = Regex("^\\.\\d{1,2}$")

    private val fullDatePattern = Regex("(20\\d{2})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?(?:\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?")
    private val shortDatePattern = Regex("(?<!\\d)(\\d{1,2})[-/.](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val traceTimeRegex = Regex("((?:20\\d{2}[-/])?\\d{1,2}[-/]\\d{1,2}\\s+\\d{1,2}:\\d{2}(?::\\d{2})?|(?:今天|昨天)\\s+\\d{1,2}:\\d{2}(?::\\d{2})?)")
    private val traceActionHint = Regex(
        "(?:您的订单|订单).{0,48}(?:已送达|送达至|已签收|正在派送|派送中|配送中|正在运输|已发往|发往|已到达|到达|已离开|离开|揽收|转运|进入|出库)|" +
            "(?:快件|包裹|快递|物流|邮件).*(?:发往|到达|离开|揽收|签收|派送|投递|暂存|存入|发出|转运|送达)|" +
            "(?:已签收|派送中|正在派送|已揽收|已发出|已入库|已暂存|已出库)",
    )
    private val bracketTraceStatusPattern = Regex("【[^】]*(?:已签收|签收|派送|运输|到达|离开|揽收|转运|发往|送达|投递|入库|出库)[^】]*】")

    private val quantityPattern = Regex("(?:^|\\s)(?:[x×X*]\\s*(\\d{1,3})|数量\\s*[:：]?\\s*(\\d{1,3})|共\\s*(\\d{1,3})\\s*件)")
    private val explicitVariantPattern = Regex("^(?:规格|商品规格|颜色分类|已选|型号|款式)\\s*[:：]\\s*(.+)$")
    private val variantKeywordPattern = Regex("(?:黑色|白色|灰色|红色|蓝色|绿色|粉色|紫色|金色|银色|米色|卡其|深灰|浅蓝|标配|套装|官方标配|基础版|升级版|旗舰版|标准版|ml|ML|g|kg|G|L|斤|包|袋|盒|瓶|支|件|片|寸|码|XL|XXL|XS|[SML]\\b)")
    private val purePriceLine = Regex("^[¥￥]?\\s*\\d+(?:\\.\\d{1,2})?\\s*元?$")
    private val pureQtyLine = Regex("^(?:[x×X*]\\s*\\d+|共\\s*\\d+\\s*件.*|数量\\s*[:：]?\\s*\\d+)$")
    private val statusBarNoise = Regex("^(?:\\d{1,2}:\\d{2}|[45]G\\+?.*|Wi-?Fi.*|HD|\\d{1,3}%)$", RegexOption.IGNORE_CASE)
    private val recommendCutoffMarkers = setOf("为你推荐", "猜你喜欢", "更多推荐", "热卖推荐", "看了又看", "大家都在买")

    private val ignoredTitleExactOrShort = listOf(
        "订单详情", "查看物流", "物流详情", "确认收货", "申请售后", "申请退款", "延长收货",
        "联系商家", "联系卖家", "联系客服", "官方客服", "再次购买", "再来一单", "去评价",
        "评价", "删除订单", "复制", "复制单号", "修改地址", "隐私保护", "退换/售后",
        "买家已付款", "卖家已发货", "等待买家付款", "等待卖家发货", "交易成功", "交易关闭",
        "已签收", "待签收", "待取件", "运输中", "待发货", "待收货", "待付款", "拼单成功", "官方旗舰店", "京东自营",
        "实付款", "实付", "商品总价", "运费", "优惠", "店铺优惠", "平台优惠", "订单信息",
    )

    private data class ClusteredLine(
        val text: String,
        val bounds: ScreenBounds?,
    )

    fun parse(
        lines: List<OcrTextLine>,
        selectedPlatform: ShoppingPlatform? = null,
        imageWidth: Int = 0,
        imageHeight: Int = 0,
        now: Instant = Instant.now(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): ParsedScreenshotOrder {
        val clustered = clusterIntoReadingLines(lines, imageHeight)
        val lineTexts = clustered.map { it.text }
        val rawText = lineTexts.joinToString("\n")
        val mergedPriceText = mergeSplitPriceLines(lineTexts)

        val orderNumber = extractOrderNumber(lineTexts, rawText)
        val parcel = ParcelMessageParser.parse(rawText)
        val trackingNo = extractTrackingNo(rawText, orderNumber, parcel?.trackingNo.orEmpty())

        val (detectedPlatform, hint) = detectPlatform(rawText, orderNumber, trackingNo)
        val platform = selectedPlatform ?: detectedPlatform
        val platformAutoDetected = selectedPlatform == null

        val carrier = parcel?.carrier?.takeIf { it.isNotBlank() && it != "承运商待补充" }
            ?: ExpressCarrierDetector.detect(rawText, trackingNo)?.displayName
            ?: ""

        val events = extractShipmentEvents(lineTexts, now, zoneId)
        val status = detectOrderStatus(rawText, parcel?.status, events)
        val createdAt = extractCreatedAt(rawText, now, zoneId)
        val amountFen = extractAmountFen(mergedPriceText, rawText)
        val address = extractShippingAddress(lineTexts, rawText)
        val pickupCode = if (status == OrderStatus.DELIVERED) "" else
            parcel?.pickupCode ?: ParcelMessageParser.extractPickupCode(rawText).orEmpty()
        val pickupStation = parcel?.pickupStation ?: ParcelMessageParser.extractPickupStation(rawText).orEmpty()

        val titleCandidate = extractBestProductTitle(clustered, orderNumber, trackingNo, address, carrier)
        val title = titleCandidate?.text ?: when {
            carrier.isNotBlank() -> "${carrier}包裹"
            orderNumber.isNotBlank() -> "${platform.label}订单 $orderNumber"
            else -> ""
        }
        val (variant, quantity) = extractVariantAndQuantity(clustered, titleCandidate)
        val cropRect = computeProductImageCropRect(titleCandidate?.bounds, imageWidth, imageHeight)

        return ParsedScreenshotOrder(
            platform = platform,
            platformAutoDetected = platformAutoDetected,
            platformHint = if (platformAutoDetected) hint else "已手动选择 ${platform.label}",
            orderNumber = orderNumber,
            title = title.take(80),
            variant = variant.take(60),
            quantity = quantity,
            totalAmountFen = amountFen,
            status = status,
            createdAt = createdAt,
            shippingAddress = address.take(120),
            carrier = carrier,
            trackingNo = trackingNo,
            pickupCode = pickupCode,
            pickupStation = pickupStation,
            events = events,
            rawText = rawText,
            productImageCropRect = cropRect,
        )
    }

    internal fun detectPlatform(
        text: String,
        orderNumber: String,
        trackingNo: String,
    ): Pair<ShoppingPlatform, String> {
        val scores = linkedMapOf(
            ShoppingPlatform.PDD to 0,
            ShoppingPlatform.TMALL to 0,
            ShoppingPlatform.TAOBAO to 0,
            ShoppingPlatform.JD to 0,
            ShoppingPlatform.DOUYIN to 0,
        )

        fun add(platform: ShoppingPlatform, weight: Int) {
            scores[platform] = (scores[platform] ?: 0) + weight
        }

        if (text.contains("拼多多")) add(ShoppingPlatform.PDD, 60)
        if (text.contains("多多支付") || text.contains("多多买菜") || text.contains("百亿补贴")) add(ShoppingPlatform.PDD, 45)
        if (text.contains("拼单成功") || text.contains("拼单详情") || text.contains("极速退款")) add(ShoppingPlatform.PDD, 30)
        if (pddOrderSnPattern.matches(orderNumber) || pddOrderSnPattern.containsMatchIn(text)) add(ShoppingPlatform.PDD, 50)

        if (text.contains("天猫")) add(ShoppingPlatform.TMALL, 65)
        if (text.contains("天猫超市") || text.contains("猫享")) add(ShoppingPlatform.TMALL, 40)

        if (text.contains("淘宝")) add(ShoppingPlatform.TAOBAO, 60)
        if (text.contains("淘金币") || text.contains("淘宝币") || text.contains("88VIP")) add(ShoppingPlatform.TAOBAO, 35)
        if (text.contains("买家已付款") || text.contains("卖家已发货") || text.contains("确认收货") || text.contains("延长收货")) {
            add(ShoppingPlatform.TAOBAO, 20)
        }
        if (text.contains("颜色分类")) add(ShoppingPlatform.TAOBAO, 15)
        if (Regex("^\\d{18,20}$").matches(orderNumber)) add(ShoppingPlatform.TAOBAO, 15)
        if (text.contains("菜鸟") && !text.contains("拼多多") && !text.contains("京东")) add(ShoppingPlatform.TAOBAO, 15)

        if (text.contains("京东")) add(ShoppingPlatform.JD, 60)
        if (text.contains("京东自营") || text.contains("京东物流") || text.contains("京豆") || text.contains("白条")) add(ShoppingPlatform.JD, 50)
        if (trackingNo.startsWith("JD", ignoreCase = true)) add(ShoppingPlatform.JD, 45)

        if (text.contains("抖音商城")) add(ShoppingPlatform.DOUYIN, 70)
        if (text.contains("抖音") || text.contains("抖店") || text.contains("抖音支付") || text.contains("安心购")) add(ShoppingPlatform.DOUYIN, 55)

        val best = scores.maxByOrNull { it.value }
        return if (best != null && best.value >= 30) {
            best.key to "已自动识别为 ${best.key.label}"
        } else {
            ShoppingPlatform.OTHER to "未匹配特定电商界面，归类为快递/其他"
        }
    }

    private fun clusterIntoReadingLines(
        lines: List<OcrTextLine>,
        imageHeight: Int,
    ): List<ClusteredLine> {
        val cleaned = lines.mapNotNull { line ->
            val text = line.text.replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty() || statusBarNoise.matches(text)) return@mapNotNull null
            val b = line.bounds
            if (b != null && imageHeight > 0 && b.bottom in 1..(imageHeight * 0.045f).toInt()) {
                return@mapNotNull null
            }
            ClusteredLine(text, b)
        }
        if (cleaned.isEmpty()) return emptyList()

        val withBounds = cleaned.filter { it.bounds != null && it.bounds.isValid() }
        val sorted = if (withBounds.size >= cleaned.size / 2) {
            cleaned.sortedWith(
                compareBy<ClusteredLine>(
                    { it.bounds?.centerY ?: Int.MAX_VALUE },
                    { it.bounds?.left ?: Int.MAX_VALUE },
                ),
            )
        } else {
            cleaned
        }

        // 同一水平基线且水平间距合理的小碎片合并为同一行，提升多栏文本（如收件人+手机号、价格+小数）的提取准确率
        val merged = mutableListOf<ClusteredLine>()
        for (item in sorted) {
            val prev = merged.lastOrNull()
            val pb = prev?.bounds
            val cb = item.bounds
            if (prev != null && pb != null && cb != null &&
                abs(pb.centerY - cb.centerY) <= maxOf(10, minOf(pb.height, cb.height) / 2) &&
                cb.left >= pb.left
            ) {
                val unionBounds = ScreenBounds(
                    left = minOf(pb.left, cb.left),
                    top = minOf(pb.top, cb.top),
                    right = maxOf(pb.right, cb.right),
                    bottom = maxOf(pb.bottom, cb.bottom),
                )
                val joined = if (item.text.startsWith(".") || prev.text.endsWith("¥") || prev.text.endsWith("￥")) {
                    "${prev.text}${item.text}"
                } else {
                    "${prev.text} ${item.text}"
                }.trim()
                merged[merged.lastIndex] = ClusteredLine(joined, unionBounds)
            } else {
                merged.add(item)
            }
        }

        val cutIndex = merged.indexOfFirst { line ->
            recommendCutoffMarkers.any { marker -> line.text == marker || (line.text.length <= 12 && line.text.contains(marker)) }
        }
        return if (cutIndex > 0) merged.subList(0, cutIndex) else merged
    }

    private fun extractOrderNumber(lines: List<String>, rawText: String): String {
        pddOrderSnPattern.find(rawText)?.groupValues?.getOrNull(1)?.let { return it }
        orderIdLabelPattern.find(rawText)?.groupValues?.getOrNull(1)?.let { candidate ->
            if (candidate.any(Char::isDigit)) return candidate
        }
        for (i in lines.indices) {
            if (Regex("^(?:订单编号|订单号|交易单号|订单ID)[:：]?$").matches(lines[i]) && i + 1 < lines.size) {
                val next = lines[i + 1].trim()
                val m = Regex("([A-Za-z0-9-]{8,28})").find(next)
                if (m != null && m.groupValues[1].any(Char::isDigit)) return m.groupValues[1]
            }
        }
        longNumericOrderPattern.findAll(rawText)
            .map { it.groupValues[1] }
            .firstOrNull { !phoneRegex.matches(it) }
            ?.let { return it }
        return ""
    }

    private fun extractTrackingNo(rawText: String, orderNumber: String, parcelTracking: String): String {
        if (parcelTracking.isNotBlank() && parcelTracking != orderNumber) return parcelTracking
        trackingLabelPattern.find(rawText)?.groupValues?.getOrNull(1)?.let { cand ->
            if (cand != orderNumber && !phoneRegex.matches(cand)) return cand
        }
        carrierColonTrackingPattern.find(rawText)?.groupValues?.getOrNull(2)?.let { cand ->
            if (cand != orderNumber && !phoneRegex.matches(cand)) return cand
        }
        knownTrackingPrefixPattern.findAll(rawText)
            .map { it.groupValues[1] }
            .firstOrNull { it != orderNumber && !phoneRegex.matches(it) }
            ?.let { return it }
        return ""
    }

    private fun extractAmountFen(mergedText: String, rawText: String): Long? {
        for (source in listOf(mergedText, rawText)) {
            for (pattern in priorityAmountPatterns) {
                val num = pattern.find(source)?.groupValues?.getOrNull(1) ?: continue
                val fen = parseYuanToFenOrNull(num)
                if (fen != null && fen > 0L) return fen
            }
        }
        val candidates = generalCurrencyPattern.findAll(mergedText)
            .mapNotNull { parseYuanToFenOrNull(it.groupValues[1]) }
            .filter { it in 10L..100_000_000L }
            .toList()
        return candidates.maxOrNull()
    }

    private fun mergeSplitPriceLines(lines: List<String>): String {
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val cur = lines[i].trim()
            if (splitPrefixRegex.matches(cur) && i + 1 < lines.size) {
                val next1 = lines[i + 1].trim()
                val next2 = lines.getOrNull(i + 2)?.trim().orEmpty()
                if (splitBodyRegex.matches(next1) && splitFracRegex.matches(next2)) {
                    out.add("$cur $next1$next2")
                    i += 3
                    continue
                }
            } else if (splitBodyRegex.matches(cur) && i + 1 < lines.size && splitFracRegex.matches(lines[i + 1].trim())) {
                out.add("$cur${lines[i + 1].trim()}")
                i += 2
                continue
            }
            out.add(cur)
            i++
        }
        return out.joinToString("\n")
            .replace(Regex("([¥￥]\\s*\\d{1,6})\\s+(\\.\\d{1,2})"), "$1$2")
    }

    private fun extractShippingAddress(lines: List<String>, rawText: String): String {
        val labeled = Regex("(?:收货地址|收货信息|配送地址|地址)\\s*[:：]\\s*([^\\n]{6,110})").find(rawText)
            ?.groupValues?.getOrNull(1)?.trim()
        if (!labeled.isNullOrBlank() && WebOrderPageParser.isValidShippingAddress(labeled)) {
            return labeled.take(120)
        }
        for (i in lines.indices) {
            val cur = lines[i].replace(Regex("(?:修改地址|修改|复制|隐私保护中|号码保护中)\\s*$"), "").trim()
            val hasPhone = phoneRegex.find(cur)
            if (hasPhone != null && cur.length <= 45) {
                val next1 = lines.getOrNull(i + 1).orEmpty().trim()
                val next2 = lines.getOrNull(i + 2).orEmpty().trim()
                val prev1 = lines.getOrNull(i - 1).orEmpty().trim()
                val nextCombined = listOf(next1, next2.takeUnless { it.contains("订单") || it.contains("实付") }).filterNotNull().joinToString(" ").trim()
                when {
                    WebOrderPageParser.isValidShippingAddress(nextCombined) ->
                        return "$nextCombined（$cur）".take(120)
                    WebOrderPageParser.isValidShippingAddress(next1) ->
                        return "$next1（$cur）".take(120)
                    WebOrderPageParser.isValidShippingAddress(prev1) ->
                        return "$prev1（$cur）".take(120)
                }
            }
            if (cur.length in 7..110 && WebOrderPageParser.isValidShippingAddress(cur) &&
                !cur.contains("订单号") && !cur.contains("客服") && !cur.contains("发票")
            ) {
                return cur.take(120)
            }
        }
        return ""
    }

    private fun extractCreatedAt(rawText: String, now: Instant, zoneId: ZoneId): Instant {
        fullDatePattern.find(rawText)?.let { m ->
            runCatching {
                val date = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                val hour = m.groupValues[4].toIntOrNull() ?: 0
                val min = m.groupValues[5].toIntOrNull() ?: 0
                val sec = m.groupValues[6].toIntOrNull() ?: 0
                return LocalDateTime.of(date, LocalTime.of(hour, min, sec)).atZone(zoneId).toInstant()
            }
        }
        shortDatePattern.find(rawText)?.let { m ->
            runCatching {
                val today = LocalDate.now(zoneId)
                val cand = LocalDate.of(today.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                val date = if (cand.isAfter(today.plusDays(1))) cand.minusYears(1) else cand
                val time = LocalTime.of(
                    m.groupValues[3].toInt(),
                    m.groupValues[4].toInt(),
                    m.groupValues[5].toIntOrNull() ?: 0,
                )
                return LocalDateTime.of(date, time).atZone(zoneId).toInstant()
            }
        }
        return now
    }

    private fun extractShipmentEvents(lines: List<String>, now: Instant, zoneId: ZoneId): List<ShipmentEvent> {
        val result = mutableListOf<ShipmentEvent>()
        val seen = hashSetOf<Pair<String, Instant>>()
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.length < 6 || line.length > 180 || !isTraceEventLine(line)) continue

            val descriptionParts = mutableListOf(line)
            var timeStr = findTraceTimestamp(line)
            var nextIndex = i + 1
            while (timeStr == null && nextIndex < lines.size && nextIndex <= i + 4) {
                val nextLine = lines[nextIndex].trim()
                val nextTime = findTraceTimestamp(nextLine)
                if (nextTime != null) {
                    timeStr = nextTime
                    break
                }
                if (isTraceEventLine(nextLine)) break
                if (nextLine.isNotBlank()) descriptionParts += nextLine
                nextIndex++
            }

            if (timeStr == null && i > 0) {
                val previousTime = findTraceTimestamp(lines[i - 1].trim())
                val previousEventNearTime = (maxOf(0, i - 4) until i - 1).any { index ->
                    isTraceEventLine(lines[index].trim())
                }
                if (!previousEventNearTime) timeStr = previousTime
            }
            val occurredAt = timeStr?.let { parseTraceTime(it, now, zoneId) } ?: continue
            val desc = descriptionParts.joinToString(" ") { part ->
                findTraceTimestamp(part)?.let { timestamp -> part.replace(timestamp, "").trim() } ?: part
            }.replace(Regex("\\s+"), " ")
                .replace(Regex("(?<=\\p{IsHan})\\s+(?=[\\p{IsHan}，。！？、；：（）【】《》])"), "").trim()
            if (desc.length < 6 || !seen.add(desc to occurredAt)) continue
            result += ShipmentEvent(description = desc, location = null, occurredAt = occurredAt)
        }
        return result.sortedByDescending(ShipmentEvent::occurredAt).take(15)
    }

    private fun isTraceEventLine(line: String): Boolean =
        traceActionHint.containsMatchIn(line) || bracketTraceStatusPattern.containsMatchIn(line)

    private fun findTraceTimestamp(line: String): String? =
        traceTimeRegex.find(line.substringBefore("预计"))?.groupValues?.getOrNull(1)

    private fun parseTraceTime(raw: String, now: Instant, zoneId: ZoneId): Instant? {
        val text = raw.trim()
        for (fmt in listOf(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
        )) {
            runCatching { return LocalDateTime.parse(text, fmt).atZone(zoneId).toInstant() }
        }
        Regex("(今天|昨天)\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?").find(text)?.let { m ->
            runCatching {
                val base = now.atZone(zoneId).toLocalDate()
                val date = if (m.groupValues[1] == "昨天") base.minusDays(1) else base
                return LocalDateTime.of(
                    date,
                    LocalTime.of(m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toIntOrNull() ?: 0),
                ).atZone(zoneId).toInstant()
            }
        }
        shortDatePattern.find(text)?.let { m ->
            runCatching {
                val base = now.atZone(zoneId).toLocalDate()
                val candidate = LocalDate.of(base.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
                val date = if (candidate.isAfter(base.plusDays(1))) candidate.minusYears(1) else candidate
                return LocalDateTime.of(
                    date,
                    LocalTime.of(m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toIntOrNull() ?: 0),
                ).atZone(zoneId).toInstant()
            }
        }
        return null
    }

    private fun detectOrderStatus(
        rawText: String,
        parcelStatus: OrderStatus?,
        events: List<ShipmentEvent>,
    ): OrderStatus {
        val normalized = WebOrderPageParser.normalizeStatusText(rawText)
        if (normalized != null) {
            val fallback = when (normalized) {
                "待付款" -> OrderStatus.TO_PAY
                "待发货" -> OrderStatus.TO_SHIP
                "运输中" -> OrderStatus.SHIPPING
                "待签收" -> OrderStatus.PENDING_PICKUP
                "已签收" -> OrderStatus.DELIVERED
                "售后中" -> OrderStatus.AFTER_SALE
                "已退款" -> OrderStatus.REFUNDED
                "已取消" -> OrderStatus.CANCELED
                else -> OrderStatus.SHIPPING
            }
            return ParcelMessageParser.resolveShipmentStatus(fallback, events)
        }
        return ParcelMessageParser.resolveShipmentStatus(parcelStatus ?: OrderStatus.SHIPPING, events)
    }

    private fun extractBestProductTitle(
        clustered: List<ClusteredLine>,
        orderNumber: String,
        trackingNo: String,
        address: String,
        carrier: String,
    ): ClusteredLine? {
        val lines = clustered.map { it.text }
        var bestLine: ClusteredLine? = null
        var bestScore = Int.MIN_VALUE

        for (i in clustered.indices) {
            val line = clustered[i].text
                .replace(Regex("^(?:新品|爆款|热销|官方|自营|品牌|旗舰店|包邮|百亿补贴|顺丰包邮)\\s+"), "")
                .trim()
            if (!isLikelyTitleLine(line, orderNumber, trackingNo, address, carrier)) continue

            var score = 0
            if (Regex("[\\u4e00-\\u9fff]").containsMatchIn(line)) score += 20
            if (line.length in 6..55) score += 15
            if (line.endsWith("店") || line.endsWith("旗舰店") || line.endsWith("专营店")) score -= 25

            for (j in (i + 1)..minOf(lines.lastIndex, i + 4)) {
                val next = lines[j]
                if (generalCurrencyPattern.containsMatchIn(next)) score += 30
                if (quantityPattern.containsMatchIn(next)) score += 20
                if (explicitVariantPattern.containsMatchIn(next) || variantKeywordPattern.containsMatchIn(next)) score += 20
            }

            if (score > bestScore) {
                bestScore = score
                bestLine = clustered[i].copy(text = line)
            }
        }
        return bestLine
    }

    private fun isLikelyTitleLine(
        line: String,
        orderNumber: String,
        trackingNo: String,
        address: String,
        carrier: String,
    ): Boolean {
        if (line.length !in 4..90) return false
        if (orderNumber.isNotBlank() && line.contains(orderNumber)) return false
        if (trackingNo.isNotBlank() && line.contains(trackingNo)) return false
        if (address.isNotBlank() && (line == address || address.contains(line))) return false
        if (carrier.isNotBlank() && line == carrier) return false
        if (purePriceLine.matches(line) || pureQtyLine.matches(line)) return false
        if (phoneRegex.containsMatchIn(line)) return false
        if (orderIdLabelPattern.containsMatchIn(line) || trackingLabelPattern.containsMatchIn(line)) return false
        if (fullDatePattern.containsMatchIn(line) || traceTimeRegex.containsMatchIn(line)) return false
        if (traceActionHint.containsMatchIn(line)) return false
        if (explicitVariantPattern.containsMatchIn(line)) return false
        if (WebOrderPageParser.isValidShippingAddress(line)) return false
        if (Regex("^[A-Za-z0-9\\-_.:/\\s]+$").matches(line)) return false
        if (ignoredTitleExactOrShort.any { line == it || (line.length <= 14 && line.contains(it)) }) return false
        return true
    }

    private fun extractVariantAndQuantity(
        clustered: List<ClusteredLine>,
        titleCandidate: ClusteredLine?,
    ): Pair<String, Int> {
        val lines = clustered.map { it.text }
        val startIdx = titleCandidate?.let { cand ->
            clustered.indexOfFirst { it.text.contains(cand.text) || cand.text.contains(it.text) }.takeIf { it >= 0 }
        } ?: 0
        val endIdx = minOf(lines.lastIndex, startIdx + 6)

        var variant = ""
        var quantity = 1
        for (i in startIdx..endIdx) {
            val line = lines[i]
            if (quantity == 1) {
                quantityPattern.find(line)?.let { m ->
                    val q = (1..3).firstNotNullOfOrNull { idx -> m.groupValues.getOrNull(idx)?.toIntOrNull() }
                    if (q != null && q in 1..999) quantity = q
                }
            }
            if (variant.isEmpty()) {
                val explicit = explicitVariantPattern.find(line)?.groupValues?.getOrNull(1)?.trim()
                val rawVariant = when {
                    !explicit.isNullOrBlank() -> explicit
                    i > startIdx && line.length in 2..40 &&
                        !purePriceLine.matches(line) && !pureQtyLine.matches(line) &&
                        variantKeywordPattern.containsMatchIn(line) &&
                        !line.contains("订单") && !line.contains("实付") -> line
                    else -> ""
                }
                if (rawVariant.isNotEmpty()) {
                    variant = rawVariant
                        .replace(Regex("\\s*(?:[x×X*]\\s*\\d{1,3}|数量\\s*[:：]?\\s*\\d{1,3})$"), "")
                        .trim()
                }
            }
        }
        return variant to quantity
    }

    private fun computeProductImageCropRect(
        titleBounds: ScreenBounds?,
        imageWidth: Int,
        imageHeight: Int,
    ): ScreenBounds? {
        if (titleBounds == null || !titleBounds.isValid() || imageWidth <= 0 || imageHeight <= 0) return null
        if (titleBounds.left < (imageWidth * 0.18f).toInt()) return null
        val size = (titleBounds.left * 0.78f).toInt().coerceIn(72, minOf(imageWidth / 2, (imageHeight * 0.28f).toInt()))
        val left = ((titleBounds.left - size) * 0.55f).toInt().coerceIn(0, imageWidth - size)
        val top = (titleBounds.top - (size * 0.12f).toInt()).coerceIn(0, imageHeight - size)
        return ScreenBounds(
            left = left,
            top = top,
            right = (left + size).coerceAtMost(imageWidth),
            bottom = (top + size).coerceAtMost(imageHeight),
        )
    }
}
