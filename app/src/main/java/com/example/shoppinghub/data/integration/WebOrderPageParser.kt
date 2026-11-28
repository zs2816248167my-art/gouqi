package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class StructuredWebOrder(
    val orderId: String,
    val title: String,
    val amount: String,
    val status: String,
    val createdAt: String,
    val variant: String = "",
    val quantity: Int = 1,
    val carrier: String = "",
    val trackingNo: String = "",
    val event: String = "",
    val location: String = "",
    val imageUrl: String = "",
    val shippingAddress: String = "",
)

data class WebOrderParseResult(
    val csv: String,
    val parsedCount: Int,
    val skippedCount: Int,
    val previews: List<String>,
)

object WebOrderPageParser {
    private val orderIdPattern = Regex("(?:订单号|订单编号|交易单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{6,})")
    private val amountNumber = "((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)"
    private val amountPatterns = listOf(
        Regex("(?:实付款|实付金额|付款金额|订单金额|订单总额|商品总价|合计|应付|实付)\\s*[:：]?\\s*[¥￥]?\\s*$amountNumber\\s*元?"),
        Regex("[¥￥]\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)\\.\\d{1,2})"),
    )
    private val fullDatePattern = Regex("(20\\d{2})[-/.年](\\d{1,2})[-/.月](\\d{1,2})日?(?:\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?")
    private val monthDayChinesePattern = Regex("(?<!\\d)(\\d{1,2})月(\\d{1,2})日?(?:\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?)?")
    private val shortDateWithTimePattern = Regex("(?<!\\d)(\\d{1,2})[-/.](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val relativeDatePattern = Regex("(今天|昨天)\\s*(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
    private val trackingPattern = Regex("(?:运单号|物流单号|快递单号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,})")
    private val carrierPattern = Regex("(顺丰速运|顺丰|中通快递|中通|圆通速递|圆通|申通快递|申通|韵达快递|韵达|百世快递|百世|中国邮政|邮政|京东物流|京东快递|极兔速递|极兔|菜鸟裹裹|德邦快递|德邦)")
    private val explicitTitlePattern = Regex("^(?:商品名称|商品标题|商品)\\s*[:：]\\s*(.+)$")
    private val explicitVariantPattern = Regex("^(?:规格|商品规格|颜色分类|型号)\\s*[:：]\\s*(.+)$")
    private val explicitCarrierPattern = Regex("^(?:承运|承运商|快递公司|物流公司)\\s*[:：]?\\s*(.*)$")
    private val explicitImagePattern = Regex("^(?:图片|商品图片)\\s*[:：]\\s*(https?://\\S+|//\\S+)$", RegexOption.IGNORE_CASE)
    private val explicitAddressPattern = Regex("^(?:收货地址|配送地址|地址)\\s*[:：]\\s*(.+)$")
    private val quantityPattern = Regex("(?:^|\\s)(?:[x×X*]\\s*(\\d{1,3})|数量\\s*[:：]?\\s*(\\d{1,3})|共\\s*(\\d{1,3})\\s*件)")
    private val pureCodePattern = Regex("^[#A-Za-z0-9\\-_.:/\\s]+$")
    private val pureQuantityLinePattern = Regex("^(?:[x×X*]\\s*\\d+|共\\s*\\d+\\s*件(?:商品)?|数量\\s*[:：]?\\s*\\d+)$")
    private val purePriceLinePattern = Regex("^[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?\\s*元?$")
    private val cjkPattern = Regex("[\\u4e00-\\u9fff]")

    private val statusPatterns = listOf(
        "待付款" to "待付款",
        "等待买家付款" to "待付款",
        "等待付款" to "待付款",
        "未付款" to "待付款",
        "待发货" to "待发货",
        "买家已付款" to "待发货",
        "等待卖家发货" to "待发货",
        "等待发货" to "待发货",
        "待出库" to "待发货",
        "正在出库" to "待发货",
        "待收货" to "运输中",
        "已发货" to "运输中",
        "卖家已发货" to "运输中",
        "运输中" to "运输中",
        "派送中" to "运输中",
        "正在派送" to "运输中",
        "已揽件" to "运输中",
        "已签收" to "已签收",
        "交易成功" to "已签收",
        "交易完成" to "已签收",
        "已完成" to "已签收",
        "待评价" to "已签收",
        "已评价" to "已签收",
        "退款中" to "售后中",
        "售后中" to "售后中",
        "退款成功" to "售后中",
        "退货退款" to "售后中",
        "仅退款" to "售后中",
    )

    private val ignoredTitleLines = listOf(
        "订单号", "订单编号", "交易单号", "订单ID", "实付款", "实付金额", "付款金额",
        "订单金额", "订单总额", "商品总价", "总金额", "合计", "实付", "应付", "总额",
        "在线支付", "货到付款", "白条支付", "微信支付", "支付宝", "云闪付",
        "付款", "取消订单", "确认付款", "查看物流", "物流跟踪", "跟踪", "申请退款",
        "申请售后", "退换/售后", "延长收货", "确认收货", "联系卖家", "联系客服",
        "查看详情", "订单详情", "查看订单", "查看发票", "我要买", "再次购买", "再来一单",
        "复制", "删除订单", "更多操作", "官方客服", "淘宝订单", "天猫订单",
        "京东订单", "拼多多订单", "抖音订单", "评价晒单", "去评价", "评价", "晒单",
        "加入购物车", "物流单号", "快递单号", "运单号", "收货人", "运费", "优惠",
        "普通快递", "京东自营", "京东超市", "官方旗舰店", "店铺",
    )

    fun parse(
        platform: ShoppingPlatform,
        blocks: List<String>,
        zoneId: ZoneId = ZoneId.systemDefault(),
        clock: Clock = Clock.system(zoneId),
    ): WebOrderParseResult = parseCombined(
        platform = platform,
        structuredOrders = emptyList(),
        domBlocks = blocks,
        zoneId = zoneId,
        clock = clock,
    )

    fun parseCombined(
        platform: ShoppingPlatform,
        structuredOrders: List<StructuredWebOrder>,
        domBlocks: List<String>,
        zoneId: ZoneId = ZoneId.systemDefault(),
        clock: Clock = Clock.system(zoneId),
    ): WebOrderParseResult {
        val rows = linkedMapOf<String, List<String>>()
        val previews = mutableListOf<String>()
        var skipped = 0

        structuredOrders.forEach { order ->
            val orderId = order.orderId.trim()
            if (orderId.length < 6 || rows.containsKey(orderId)) return@forEach

            val title = order.title.replace(Regex("\\s+"), " ").trim().take(100)
            val amount = normalizeAmount(order.amount)
            val createdAt = parseStructuredCreatedAt(order.createdAt, zoneId, clock)
                ?: DateTimeFormatter.ISO_INSTANT.format(clock.instant())
            val status = normalizeStatus(order.status)
            if (title.length < 2 || title == orderId || amount == null || status == null) {
                skipped++
                return@forEach
            }

            val trackingNo = order.trackingNo.trim()
            val carrier = order.carrier.trim().ifBlank {
                ExpressCarrierDetector.detect(order.event, trackingNo)?.displayName.orEmpty()
            }
            val qty = order.quantity.coerceAtLeast(1)
            val variant = order.variant.replace(Regex("\\s+"), " ").trim().take(60)
            val event = order.event.replace(Regex("\\s+"), " ").trim().take(120)
            val location = order.location.trim().take(40)
            val imageUrl = normalizeImageUrl(order.imageUrl)
            val shippingAddress = order.shippingAddress.replace(Regex("\\s+"), " ").trim().take(120)

            rows[orderId] = listOf(
                platform.name,
                orderId,
                title,
                variant,
                qty.toString(),
                imageUrl,
                amount,
                status,
                createdAt,
                carrier,
                trackingNo,
                shippingAddress,
                event,
                location,
                if (event.isNotEmpty()) createdAt else "",
            )
            previews += "$title · ¥$amount · $status · $orderId"
        }

        domBlocks.forEach { block ->
            val orderId = orderIdPattern.find(block)?.groupValues?.getOrNull(1)
            if (orderId == null || rows.containsKey(orderId)) return@forEach

            val amount = amountPatterns.firstNotNullOfOrNull { it.find(block)?.groupValues?.getOrNull(1) }
                ?.replace(",", "")
            val createdAt = parseCreatedAt(block, zoneId, clock)
            val status = normalizeStatus(block)
            val trackingNo = trackingPattern.find(block)?.groupValues?.getOrNull(1).orEmpty()
            val carrier = carrierPattern.find(block)?.groupValues?.getOrNull(1).orEmpty().ifBlank {
                ExpressCarrierDetector.detect(block, trackingNo)?.displayName.orEmpty()
            }
            val title = extractDomTitle(block, orderId, trackingNo)
            if (amount == null || createdAt == null || status == null || title == null) {
                skipped++
                return@forEach
            }

            val variant = block.lineSequence()
                .map(String::trim)
                .firstNotNullOfOrNull { explicitVariantPattern.find(it)?.groupValues?.getOrNull(1)?.trim() }
                .orEmpty()
                .take(60)
            val imageUrl = block.lineSequence()
                .map(String::trim)
                .firstNotNullOfOrNull { explicitImagePattern.find(it)?.groupValues?.getOrNull(1) }
                ?.let(::normalizeImageUrl)
                .orEmpty()
            val shippingAddress = block.lineSequence()
                .map(String::trim)
                .firstNotNullOfOrNull { explicitAddressPattern.find(it)?.groupValues?.getOrNull(1)?.trim() }
                .orEmpty()
                .take(120)
            val quantity = extractDomQuantity(block)

            rows[orderId] = listOf(
                platform.name,
                orderId,
                title,
                variant,
                quantity.toString(),
                imageUrl,
                amount,
                status,
                createdAt,
                carrier,
                trackingNo,
                shippingAddress,
                "",
                "",
                "",
            )
            previews += "$title · ¥$amount · $status · $orderId"
        }

        val header = "platform,orderId,title,variant,quantity,imageUrl,amount,status,createdAt,carrier,trackingNo,shippingAddress,event,location,eventAt"
        val csv = (listOf(header) + rows.values.map { row -> row.joinToString(",") { it.toCsvCell() } }).joinToString("\n")
        return WebOrderParseResult(csv, rows.size, skipped, previews.take(5))
    }

    private fun normalizeImageUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("data:", ignoreCase = true)) return ""
        val normalized = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) -> "https://${trimmed.substring(7)}"
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            else -> return ""
        }
        return normalized.take(512)
    }

    private fun normalizeAmount(raw: String): String? {
        val cleaned = raw.replace(",", "")
        return amountPatterns.firstNotNullOfOrNull { it.find(cleaned)?.groupValues?.getOrNull(1) }
            ?: Regex("((?:\\d+)(?:\\.\\d{1,2})?)").find(cleaned)?.groupValues?.getOrNull(1)
    }

    private fun normalizeStatus(text: String): String? =
        statusPatterns.firstOrNull { text.contains(it.first) }?.second

    private fun extractDomTitle(block: String, orderId: String, trackingNo: String): String? {
        val lines = block.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()

        lines.firstNotNullOfOrNull { explicitTitlePattern.find(it)?.groupValues?.getOrNull(1)?.trim() }
            ?.takeIf { it.length in 2..100 && it != orderId }
            ?.let { return it }

        val candidates = lines.filter { line ->
            isValidDomTitleCandidate(line, orderId, trackingNo)
        }
        return candidates.maxByOrNull { scoreTitleCandidate(it) }
    }

    private fun isValidDomTitleCandidate(line: String, orderId: String, trackingNo: String): Boolean {
        if (line.length !in 2..100) return false
        if (line == orderId || line.contains(orderId)) return false
        if (trackingNo.isNotEmpty() && line.contains(trackingNo)) return false
        if (pureCodePattern.matches(line)) return false
        if (pureQuantityLinePattern.matches(line)) return false
        if (purePriceLinePattern.matches(line)) return false
        if (explicitVariantPattern.containsMatchIn(line)) return false
        if (explicitCarrierPattern.containsMatchIn(line)) return false
        if (explicitImagePattern.containsMatchIn(line)) return false
        if (explicitAddressPattern.containsMatchIn(line)) return false
        if (carrierPattern.matches(line)) return false
        if (orderIdPattern.containsMatchIn(line)) return false
        if (fullDatePattern.containsMatchIn(line)) return false
        if (relativeDatePattern.containsMatchIn(line)) return false
        if (amountPatterns.any { it.containsMatchIn(line) }) return false
        if (trackingPattern.containsMatchIn(line)) return false
        if (statusPatterns.any { line == it.first || (line.length <= 12 && line.contains(it.first)) }) return false
        if (ignoredTitleLines.any { line == it || (line.length <= 16 && line.contains(it)) }) return false
        return true
    }

    private fun scoreTitleCandidate(line: String): Int {
        var score = 0
        if (cjkPattern.containsMatchIn(line)) score += 20
        if (line.length >= 6) score += 10
        if (line.length in 8..60) score += 10
        if (line.endsWith("店") || line.endsWith("专营") || line.endsWith("自营")) score -= 12
        return score + line.length.coerceAtMost(40)
    }

    private fun extractDomQuantity(block: String): Int {
        block.lineSequence().map(String::trim).forEach { line ->
            val match = quantityPattern.find(line) ?: return@forEach
            val value = (1..3).firstNotNullOfOrNull { idx ->
                match.groupValues.getOrNull(idx)?.toIntOrNull()
            }
            if (value != null && value in 1..999) return value
        }
        return 1
    }

    private fun parseStructuredCreatedAt(raw: String, zoneId: ZoneId, clock: Clock): String? {
        val trimmed = raw.trim()
        if (trimmed.matches(Regex("^\\d{10}$"))) {
            val seconds = trimmed.toLongOrNull() ?: return null
            if (seconds > 0L) {
                return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(seconds))
            }
        }
        if (trimmed.matches(Regex("^\\d{13}$"))) {
            val millis = trimmed.toLongOrNull() ?: return null
            if (millis > 0L) {
                return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(millis))
            }
        }
        return parseCreatedAt(trimmed, zoneId, clock)
    }

    private fun parseCreatedAt(block: String, zoneId: ZoneId, clock: Clock): String? {
        val trimmed = block.trim()
        runCatching { return DateTimeFormatter.ISO_INSTANT.format(Instant.parse(trimmed)) }

        fullDatePattern.find(block)?.let { match ->
            val values = match.groupValues
            return runCatching {
                val date = LocalDate.of(values[1].toInt(), values[2].toInt(), values[3].toInt())
                val time = parseTime(values[4], values[5], values[6])
                DateTimeFormatter.ISO_INSTANT.format(LocalDateTime.of(date, time).atZone(zoneId).toInstant())
            }.getOrNull()
        }

        relativeDatePattern.find(block)?.let { match ->
            val values = match.groupValues
            return runCatching {
                val today = LocalDate.now(clock.withZone(zoneId))
                val date = if (values[1] == "昨天") today.minusDays(1) else today
                val time = parseTime(values[2], values[3], values[4])
                DateTimeFormatter.ISO_INSTANT.format(LocalDateTime.of(date, time).atZone(zoneId).toInstant())
            }.getOrNull()
        }

        monthDayChinesePattern.find(block)?.let { match ->
            val values = match.groupValues
            return parseYearlessDate(values[1].toInt(), values[2].toInt(), values[3], values[4], values[5], zoneId, clock)
        }

        shortDateWithTimePattern.find(block)?.let { match ->
            val values = match.groupValues
            return parseYearlessDate(values[1].toInt(), values[2].toInt(), values[3], values[4], values[5], zoneId, clock)
        }

        return null
    }

    private fun parseYearlessDate(
        month: Int,
        day: Int,
        hour: String,
        minute: String,
        second: String,
        zoneId: ZoneId,
        clock: Clock,
    ): String? = runCatching {
        val today = LocalDate.now(clock.withZone(zoneId))
        val candidate = LocalDate.of(today.year, month, day)
        val date = if (candidate.isAfter(today.plusDays(1))) candidate.minusYears(1) else candidate
        val time = parseTime(hour, minute, second)
        DateTimeFormatter.ISO_INSTANT.format(LocalDateTime.of(date, time).atZone(zoneId).toInstant())
    }.getOrNull()

    private fun parseTime(hour: String, minute: String, second: String): LocalTime =
        if (hour.isBlank()) {
            LocalTime.MIDNIGHT
        } else {
            LocalTime.of(hour.toInt(), minute.toInt(), second.ifBlank { "0" }.toInt())
        }

    private fun String.toCsvCell(): String = "\"${replace("\"", "\"\"")}\""
}