package com.example.shoppinghub.data.importer

import com.example.shoppinghub.data.capture.ScreenBounds
import com.example.shoppinghub.data.integration.WebOrderPageParser
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import java.time.*
import java.time.format.DateTimeFormatter
import kotlin.math.abs

data class OcrTextLine(val text: String, val bounds: ScreenBounds? = null)

data class ParsedScreenshotOrder(
    val platform: ShoppingPlatform, val platformAutoDetected: Boolean, val platformHint: String,
    val orderNumber: String, val title: String, val variant: String, val quantity: Int,
    val totalAmountFen: Long?, val status: OrderStatus, val createdAt: Instant,
    val shippingAddress: String, val carrier: String, val trackingNo: String,
    val pickupCode: String, val pickupStation: String, val events: List<ShipmentEvent>,
    val rawText: String, val productImageCropRect: ScreenBounds? = null,
) {
    val filledFieldCount: Int
        get() = listOf(
            orderNumber.isNotBlank(), title.isNotBlank(), variant.isNotBlank(),
            totalAmountFen != null && totalAmountFen > 0L, shippingAddress.isNotBlank(),
            trackingNo.isNotBlank(), carrier.isNotBlank(), pickupCode.isNotBlank(), events.isNotEmpty(),
        ).count { it }
}

/** 纯 Kotlin 截图 OCR 文本解析器：按坐标聚类行序并抽取订单、地址与物流轨迹。 */
object ScreenshotOrderParser {
    private val pddOrderSnPattern = Regex("\\b(\\d{6}-\\d{12,18})\\b")
    private val orderIdLabelPattern = Regex("(?:订单编号|订单号|交易单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{8,28})")
    private val longNumericOrderPattern = Regex("\\b(\\d{14,22})\\b")
    private val trackingLabelPattern = Regex("(?:运单号码|运单号|快递单号|物流单号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,26})")
    private val carrierColonTrackingPattern = Regex("(顺丰(?:速运)?|中通(?:快递)?|圆通(?:速递)?|申通(?:快递)?|韵达(?:快递)?|极兔(?:速递)?|百世(?:快递)?|德邦(?:快递|物流)?|京东(?:物流|快递)?|中国邮政|邮政(?:快递)?|EMS|菜鸟(?:速递|裹裹)?)\\s*[:：]?\\s*([A-Za-z0-9-]{8,24})")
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
    private val traceDateFormats = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm").map(DateTimeFormatter::ofPattern)
    private val ignoredTitleExactOrShort = listOf(
        "订单详情", "查看物流", "物流详情", "确认收货", "申请售后", "申请退款", "延长收货",
        "联系商家", "联系卖家", "联系客服", "官方客服", "再次购买", "再来一单", "去评价",
        "评价", "删除订单", "复制", "复制单号", "修改地址", "隐私保护", "退换/售后",
        "买家已付款", "卖家已发货", "等待买家付款", "等待卖家发货", "交易成功", "交易关闭",
        "已签收", "待签收", "待取件", "运输中", "待发货", "待收货", "待付款", "拼单成功", "官方旗舰店", "京东自营",
        "实付款", "实付", "商品总价", "运费", "优惠", "店铺优惠", "平台优惠", "订单信息",
    )

    private data class ClusteredLine(val text: String, val bounds: ScreenBounds?)

    fun parse(
        lines: List<OcrTextLine>, selectedPlatform: ShoppingPlatform? = null,
        imageWidth: Int = 0, imageHeight: Int = 0, now: Instant = Instant.now(), zoneId: ZoneId = ZoneId.systemDefault(),
    ): ParsedScreenshotOrder {
        val clustered = clusterIntoReadingLines(lines, imageHeight)
        val lineTexts = clustered.map { it.text }
        val rawText = lineTexts.joinToString("\n")
        val orderNumber = extractOrderNumber(lineTexts, rawText)
        val parcel = ParcelMessageParser.parse(rawText)
        val trackingNo = extractTrackingNo(rawText, orderNumber, parcel?.trackingNo.orEmpty())
        val (detectedPlatform, hint) = detectPlatform(rawText, orderNumber, trackingNo)
        val platform = selectedPlatform ?: detectedPlatform
        val carrier = parcel?.carrier?.takeIf { it.isNotBlank() && it != "承运商待补充" } ?: ExpressCarrierDetector.detect(rawText, trackingNo)?.displayName.orEmpty()
        val events = extractShipmentEvents(lineTexts, now, zoneId)
        val status = detectOrderStatus(rawText, parcel?.status, events)
        val address = extractShippingAddress(lineTexts, rawText)
        val titleCandidate = extractBestProductTitle(clustered, orderNumber, trackingNo, address, carrier)
        val title = titleCandidate?.text ?: when {
            carrier.isNotBlank() -> "${carrier}包裹"
            orderNumber.isNotBlank() -> "${platform.label}订单 $orderNumber"
            else -> ""
        }
        val (variant, quantity) = extractVariantAndQuantity(clustered, titleCandidate)
        return ParsedScreenshotOrder(
            platform = platform, platformAutoDetected = selectedPlatform == null,
            platformHint = if (selectedPlatform == null) hint else "已手动选择 ${platform.label}",
            orderNumber = orderNumber, title = title.take(80), variant = variant.take(60), quantity = quantity,
            totalAmountFen = extractAmountFen(mergeSplitPriceLines(lineTexts), rawText),
            status = status, createdAt = extractCreatedAt(rawText, now, zoneId), shippingAddress = address.take(120),
            carrier = carrier, trackingNo = trackingNo,
            pickupCode = if (status == OrderStatus.DELIVERED) "" else parcel?.pickupCode ?: ParcelMessageParser.extractPickupCode(rawText).orEmpty(),
            pickupStation = parcel?.pickupStation ?: ParcelMessageParser.extractPickupStation(rawText).orEmpty(),
            events = events, rawText = rawText,
            productImageCropRect = computeProductImageCropRect(titleCandidate?.bounds, imageWidth, imageHeight),
        )
    }

    internal fun detectPlatform(text: String, orderNumber: String, trackingNo: String): Pair<ShoppingPlatform, String> {
        val scores = linkedMapOf(ShoppingPlatform.PDD to 0, ShoppingPlatform.TMALL to 0, ShoppingPlatform.TAOBAO to 0, ShoppingPlatform.JD to 0, ShoppingPlatform.DOUYIN to 0)
        fun add(p: ShoppingPlatform, w: Int, cond: Boolean) { if (cond) scores[p] = (scores[p] ?: 0) + w }
        add(ShoppingPlatform.PDD, 60, "拼多多" in text)
        add(ShoppingPlatform.PDD, 45, listOf("多多支付", "多多买菜", "百亿补贴").any(text::contains))
        add(ShoppingPlatform.PDD, 30, listOf("拼单成功", "拼单详情", "极速退款").any(text::contains))
        add(ShoppingPlatform.PDD, 50, pddOrderSnPattern.matches(orderNumber) || pddOrderSnPattern.containsMatchIn(text))
        add(ShoppingPlatform.TMALL, 65, "天猫" in text)
        add(ShoppingPlatform.TMALL, 40, "天猫超市" in text || "猫享" in text)
        add(ShoppingPlatform.TAOBAO, 60, "淘宝" in text)
        add(ShoppingPlatform.TAOBAO, 35, listOf("淘金币", "淘宝币", "88VIP").any(text::contains))
        add(ShoppingPlatform.TAOBAO, 20, listOf("买家已付款", "卖家已发货", "确认收货", "延长收货").any(text::contains))
        add(ShoppingPlatform.TAOBAO, 15, "颜色分类" in text)
        add(ShoppingPlatform.TAOBAO, 15, Regex("^\\d{18,20}$").matches(orderNumber))
        add(ShoppingPlatform.TAOBAO, 15, "菜鸟" in text && "拼多多" !in text && "京东" !in text)
        add(ShoppingPlatform.JD, 60, "京东" in text)
        add(ShoppingPlatform.JD, 50, listOf("京东自营", "京东物流", "京豆", "白条").any(text::contains))
        add(ShoppingPlatform.JD, 45, trackingNo.startsWith("JD", ignoreCase = true))
        add(ShoppingPlatform.DOUYIN, 70, "抖音商城" in text)
        add(ShoppingPlatform.DOUYIN, 55, listOf("抖音", "抖店", "抖音支付", "安心购").any(text::contains))
        val best = scores.maxByOrNull { it.value }
        return if (best != null && best.value >= 30) best.key to "已自动识别为 ${best.key.label}"
        else ShoppingPlatform.OTHER to "未匹配特定电商界面，归类为快递/其他"
    }

    private fun clusterIntoReadingLines(lines: List<OcrTextLine>, imageHeight: Int): List<ClusteredLine> {
        val cleaned = lines.mapNotNull { line ->
            val text = line.text.replace(Regex("\\s+"), " ").trim()
            val b = line.bounds
            if (text.isEmpty() || statusBarNoise.matches(text) || (b != null && imageHeight > 0 && b.bottom in 1..(imageHeight * 0.045f).toInt())) null
            else ClusteredLine(text, b)
        }
        if (cleaned.isEmpty()) return emptyList()
        val sorted = if (cleaned.count { it.bounds?.isValid() == true } >= cleaned.size / 2) {
            cleaned.sortedWith(compareBy<ClusteredLine>({ it.bounds?.centerY ?: Int.MAX_VALUE }, { it.bounds?.left ?: Int.MAX_VALUE }))
        } else cleaned
        val merged = mutableListOf<ClusteredLine>()
        for (item in sorted) {
            val prev = merged.lastOrNull()
            val pb = prev?.bounds; val cb = item.bounds
            if (prev != null && pb != null && cb != null && abs(pb.centerY - cb.centerY) <= maxOf(10, minOf(pb.height, cb.height) / 2) && cb.left >= pb.left) {
                val joined = (if (item.text.startsWith(".") || prev.text.endsWith("¥") || prev.text.endsWith("￥")) "${prev.text}${item.text}" else "${prev.text} ${item.text}").trim()
                merged[merged.lastIndex] = ClusteredLine(joined, ScreenBounds(minOf(pb.left, cb.left), minOf(pb.top, cb.top), maxOf(pb.right, cb.right), maxOf(pb.bottom, cb.bottom)))
            } else merged.add(item)
        }
        val cut = merged.indexOfFirst { l -> recommendCutoffMarkers.any { l.text == it || (l.text.length <= 12 && it in l.text) } }
        return if (cut > 0) merged.subList(0, cut) else merged
    }

    private fun extractOrderNumber(lines: List<String>, rawText: String): String {
        pddOrderSnPattern.find(rawText)?.groupValues?.getOrNull(1)?.let { return it }
        orderIdLabelPattern.find(rawText)?.groupValues?.getOrNull(1)?.takeIf { it.any(Char::isDigit) }?.let { return it }
        for (i in 0 until lines.lastIndex) {
            if (Regex("^(?:订单编号|订单号|交易单号|订单ID)[:：]?$").matches(lines[i])) {
                Regex("([A-Za-z0-9-]{8,28})").find(lines[i + 1].trim())?.groupValues?.getOrNull(1)?.takeIf { it.any(Char::isDigit) }?.let { return it }
            }
        }
        return longNumericOrderPattern.findAll(rawText).map { it.groupValues[1] }.firstOrNull { !phoneRegex.matches(it) }.orEmpty()
    }

    private fun extractTrackingNo(rawText: String, orderNumber: String, parcelTracking: String): String {
        if (parcelTracking.isNotBlank() && parcelTracking != orderNumber) return parcelTracking
        fun valid(cand: String?) = cand?.takeIf { it != orderNumber && !phoneRegex.matches(it) }
        return valid(trackingLabelPattern.find(rawText)?.groupValues?.getOrNull(1))
            ?: valid(carrierColonTrackingPattern.find(rawText)?.groupValues?.getOrNull(2))
            ?: knownTrackingPrefixPattern.findAll(rawText).map { it.groupValues[1] }.firstOrNull { valid(it) != null }.orEmpty()
    }

    private fun extractAmountFen(mergedText: String, rawText: String): Long? {
        for (source in listOf(mergedText, rawText)) {
            for (p in priorityAmountPatterns) {
                val fen = p.find(source)?.groupValues?.getOrNull(1)?.let(::parseYuanToFenOrNull)
                if (fen != null && fen > 0L) return fen
            }
        }
        return generalCurrencyPattern.findAll(mergedText).mapNotNull { parseYuanToFenOrNull(it.groupValues[1]) }.filter { it in 10L..100_000_000L }.maxOrNull()
    }

    private fun mergeSplitPriceLines(lines: List<String>): String {
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val cur = lines[i].trim()
            val n1 = lines.getOrNull(i + 1)?.trim().orEmpty()
            val n2 = lines.getOrNull(i + 2)?.trim().orEmpty()
            when {
                splitPrefixRegex.matches(cur) && splitBodyRegex.matches(n1) && splitFracRegex.matches(n2) -> { out += "$cur $n1$n2"; i += 3 }
                splitBodyRegex.matches(cur) && splitFracRegex.matches(n1) -> { out += "$cur$n1"; i += 2 }
                else -> { out += cur; i++ }
            }
        }
        return out.joinToString("\n").replace(Regex("([¥￥]\\s*\\d{1,6})\\s+(\\.\\d{1,2})"), "$1$2")
    }

    private fun extractShippingAddress(lines: List<String>, rawText: String): String {
        Regex("(?:收货地址|收货信息|配送地址|地址)\\s*[:：]\\s*([^\\n]{6,110})").find(rawText)?.groupValues?.getOrNull(1)?.trim()
            ?.takeIf { it.isNotBlank() && WebOrderPageParser.isValidShippingAddress(it) }?.let { return it.take(120) }
        for (i in lines.indices) {
            val cur = lines[i].replace(Regex("(?:修改地址|修改|复制|隐私保护中|号码保护中)\\s*$"), "").trim()
            if (phoneRegex.containsMatchIn(cur) && cur.length <= 45) {
                val next1 = lines.getOrNull(i + 1).orEmpty().trim()
                val next2 = lines.getOrNull(i + 2).orEmpty().trim().takeUnless { "订单" in it || "实付" in it }
                val prev1 = lines.getOrNull(i - 1).orEmpty().trim()
                val nextCombined = listOfNotNull(next1, next2).joinToString(" ").trim()
                listOf(nextCombined, next1, prev1).firstOrNull(WebOrderPageParser::isValidShippingAddress)?.let { return "$it（$cur）".take(120) }
            }
            if (cur.length in 7..110 && WebOrderPageParser.isValidShippingAddress(cur) && "订单号" !in cur && "客服" !in cur && "发票" !in cur) return cur.take(120)
        }
        return ""
    }

    private fun extractCreatedAt(rawText: String, now: Instant, zoneId: ZoneId): Instant {
        fullDatePattern.find(rawText)?.let { m ->
            runCatching {
                val d = LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
                return LocalDateTime.of(d, LocalTime.of(m.groupValues[4].toIntOrNull() ?: 0, m.groupValues[5].toIntOrNull() ?: 0, m.groupValues[6].toIntOrNull() ?: 0)).atZone(zoneId).toInstant()
            }
        }
        shortDatePattern.find(rawText)?.let { m -> parseShortDate(m, LocalDate.now(zoneId), zoneId)?.let { return it } }
        return now
    }

    private fun parseShortDate(m: MatchResult, base: LocalDate, zoneId: ZoneId): Instant? = runCatching {
        val cand = LocalDate.of(base.year, m.groupValues[1].toInt(), m.groupValues[2].toInt())
        val date = if (cand.isAfter(base.plusDays(1))) cand.minusYears(1) else cand
        LocalDateTime.of(date, LocalTime.of(m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toIntOrNull() ?: 0)).atZone(zoneId).toInstant()
    }.getOrNull()

    private fun extractShipmentEvents(lines: List<String>, now: Instant, zoneId: ZoneId): List<ShipmentEvent> {
        val result = mutableListOf<ShipmentEvent>()
        val seen = hashSetOf<Pair<String, Instant>>()
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.length !in 6..180 || !isTraceEventLine(line)) continue
            val parts = mutableListOf(line)
            var timeStr = findTraceTimestamp(line)
            var nextIdx = i + 1
            while (timeStr == null && nextIdx < lines.size && nextIdx <= i + 4) {
                val nextLine = lines[nextIdx].trim()
                val nextTime = findTraceTimestamp(nextLine)
                if (nextTime != null) { timeStr = nextTime; break }
                if (isTraceEventLine(nextLine)) break
                if (nextLine.isNotBlank()) parts += nextLine
                nextIdx++
            }
            if (timeStr == null && i > 0) {
                val prevNear = (maxOf(0, i - 4) until i - 1).any { isTraceEventLine(lines[it].trim()) }
                if (!prevNear) timeStr = findTraceTimestamp(lines[i - 1].trim())
            }
            val occurredAt = timeStr?.let { parseTraceTime(it, now, zoneId) } ?: continue
            val desc = parts.joinToString(" ") { p -> findTraceTimestamp(p)?.let { ts -> p.replace(ts, "").trim() } ?: p }
                .replace(Regex("\\s+"), " ")
                .replace(Regex("(?<=\\p{IsHan})\\s+(?=[\\p{IsHan}，。！？、；：（）【】《》])"), "").trim()
            if (desc.length >= 6 && seen.add(desc to occurredAt)) result += ShipmentEvent(desc, null, occurredAt)
        }
        return result.sortedByDescending(ShipmentEvent::occurredAt).take(15)
    }

    private fun isTraceEventLine(line: String): Boolean = traceActionHint.containsMatchIn(line) || bracketTraceStatusPattern.containsMatchIn(line)
    private fun findTraceTimestamp(line: String): String? = traceTimeRegex.find(line.substringBefore("预计"))?.groupValues?.getOrNull(1)

    private fun parseTraceTime(raw: String, now: Instant, zoneId: ZoneId): Instant? {
        val text = raw.trim()
        traceDateFormats.forEach { fmt -> runCatching { return LocalDateTime.parse(text, fmt).atZone(zoneId).toInstant() } }
        Regex("(今天|昨天)\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?").find(text)?.let { m ->
            runCatching {
                val base = now.atZone(zoneId).toLocalDate()
                val date = if (m.groupValues[1] == "昨天") base.minusDays(1) else base
                return LocalDateTime.of(date, LocalTime.of(m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toIntOrNull() ?: 0)).atZone(zoneId).toInstant()
            }
        }
        return shortDatePattern.find(text)?.let { parseShortDate(it, now.atZone(zoneId).toLocalDate(), zoneId) }
    }

    private fun detectOrderStatus(rawText: String, parcelStatus: OrderStatus?, events: List<ShipmentEvent>): OrderStatus {
        val mapped = WebOrderPageParser.normalizeStatusText(rawText)?.let { label -> OrderStatus.entries.firstOrNull { it.label == label } ?: OrderStatus.SHIPPING }
        return ParcelMessageParser.resolveShipmentStatus(mapped ?: parcelStatus ?: OrderStatus.SHIPPING, events)
    }

    private fun extractBestProductTitle(clustered: List<ClusteredLine>, orderNo: String, trackNo: String, addr: String, carrier: String): ClusteredLine? {
        val lines = clustered.map { it.text }
        var best: ClusteredLine? = null; var bestScore = Int.MIN_VALUE
        for (i in clustered.indices) {
            val line = clustered[i].text.replace(Regex("^(?:新品|爆款|热销|官方|自营|品牌|旗舰店|包邮|百亿补贴|顺丰包邮)\\s+"), "").trim()
            if (!isLikelyTitleLine(line, orderNo, trackNo, addr, carrier)) continue
            var score = (if (Regex("[\\u4e00-\\u9fff]").containsMatchIn(line)) 20 else 0) + (if (line.length in 6..55) 15 else 0) -
                if (line.endsWith("店") || line.endsWith("旗舰店") || line.endsWith("专营店")) 25 else 0
            for (j in (i + 1)..minOf(lines.lastIndex, i + 4)) {
                val next = lines[j]
                if (generalCurrencyPattern.containsMatchIn(next)) score += 30
                if (quantityPattern.containsMatchIn(next)) score += 20
                if (explicitVariantPattern.containsMatchIn(next) || variantKeywordPattern.containsMatchIn(next)) score += 20
            }
            if (score > bestScore) { bestScore = score; best = clustered[i].copy(text = line) }
        }
        return best
    }

    private fun isLikelyTitleLine(line: String, orderNo: String, trackNo: String, addr: String, carrier: String): Boolean =
        line.length in 4..90 &&
            (orderNo.isBlank() || orderNo !in line) && (trackNo.isBlank() || trackNo !in line) &&
            (addr.isBlank() || (line != addr && line !in addr)) && (carrier.isBlank() || line != carrier) &&
            !purePriceLine.matches(line) && !pureQtyLine.matches(line) && !phoneRegex.containsMatchIn(line) &&
            !orderIdLabelPattern.containsMatchIn(line) && !trackingLabelPattern.containsMatchIn(line) &&
            !fullDatePattern.containsMatchIn(line) && !traceTimeRegex.containsMatchIn(line) &&
            !traceActionHint.containsMatchIn(line) && !explicitVariantPattern.containsMatchIn(line) &&
            !WebOrderPageParser.isValidShippingAddress(line) && !Regex("^[A-Za-z0-9\\-_.:/\\s]+$").matches(line) &&
            ignoredTitleExactOrShort.none { line == it || (line.length <= 14 && it in line) }

    private fun extractVariantAndQuantity(clustered: List<ClusteredLine>, titleCandidate: ClusteredLine?): Pair<String, Int> {
        val lines = clustered.map { it.text }
        val start = titleCandidate?.let { c -> clustered.indexOfFirst { c.text in it.text || it.text in c.text }.takeIf { it >= 0 } } ?: 0
        var variant = ""; var quantity = 1
        for (i in start..minOf(lines.lastIndex, start + 6)) {
            val line = lines[i]
            if (quantity == 1) {
                quantityPattern.find(line)?.let { m ->
                    (1..3).firstNotNullOfOrNull { m.groupValues.getOrNull(it)?.toIntOrNull() }?.takeIf { it in 1..999 }?.let { quantity = it }
                }
            }
            if (variant.isEmpty()) {
                val explicit = explicitVariantPattern.find(line)?.groupValues?.getOrNull(1)?.trim()
                val raw = when {
                    !explicit.isNullOrBlank() -> explicit
                    i > start && line.length in 2..40 && !purePriceLine.matches(line) && !pureQtyLine.matches(line) &&
                        variantKeywordPattern.containsMatchIn(line) && "订单" !in line && "实付" !in line -> line
                    else -> ""
                }
                if (raw.isNotEmpty()) variant = raw.replace(Regex("\\s*(?:[x×X*]\\s*\\d{1,3}|数量\\s*[:：]?\\s*\\d{1,3})$"), "").trim()
            }
        }
        return variant to quantity
    }

    private fun computeProductImageCropRect(b: ScreenBounds?, w: Int, h: Int): ScreenBounds? {
        if (b == null || !b.isValid() || w <= 0 || h <= 0 || b.left < (w * 0.18f).toInt()) return null
        val size = (b.left * 0.78f).toInt().coerceIn(72, minOf(w / 2, (h * 0.28f).toInt()))
        val left = ((b.left - size) * 0.55f).toInt().coerceIn(0, w - size)
        val top = (b.top - (size * 0.12f).toInt()).coerceIn(0, h - size)
        return ScreenBounds(left, top, (left + size).coerceAtMost(w), (top + size).coerceAtMost(h))
    }
}
