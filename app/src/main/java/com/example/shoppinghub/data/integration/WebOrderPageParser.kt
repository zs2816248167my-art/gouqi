package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ParcelMessageParser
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
    val detailUrl: String = "",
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
    private val productAddressLabelPattern = Regex("^(?:收货地址|收货人信息|收货人|配送地址|寄送地址|收件地址|地址)\\s*[:：]?")
    private val productAddressPattern = Regex(
        "(?:[\\u4e00-\\u9fff]{2,}(?:省|市|自治区|自治州)[\\u4e00-\\u9fff]{1,}(?:市|区|县|旗)|" +
            "(?:北京|上海|天津|重庆)[\\u4e00-\\u9fff]{2,}(?:区|县)|" +
            "[\\u4e00-\\u9fff]{2,}(?:路|街|道|巷|弄)\\s*[\\d*＊-]+\\s*号)",
    )
    private val logisticsTitlePattern = Regex(
        "(?:您的订单|订单已|包裹已|快件已|物流(?:详情|信息|轨迹|跟踪)|快递(?:详情|信息|轨迹)|查看物流|已(?:成功)?送达|已签收|正在派送|正在配送|派送中|配送中|正在运输|到达(?:转运中心|分拣中心|驿站)|揽收成功)",
    )
    private val logisticsAddressPattern = Regex(
        "(?:(?:快件|包裹|快递|物流|邮件).*(?:发往|到达|离开|揽收|签收|派送|投递|暂存|存入|发出|转运)|" +
            "(?:您的订单|订单).{0,24}(?:已送达|送达至|已签收|正在派送|派送中|配送中|发往|已发往|已到达)|" +
            "(?:已签收|派送中|正在派送|配送中|已揽收|已发出)|(?:运单号|物流单号|快递单号|物流详情|物流信息|查看物流))",
    )
    private val quantityPattern = Regex("(?:^|\\s)(?:[x×X*]\\s*(\\d{1,3})|数量\\s*[:：]?\\s*(\\d{1,3})|共\\s*(\\d{1,3})\\s*件)")
    private val pureCodePattern = Regex("^[#A-Za-z0-9\\-_.:/\\s]+$")
    private val pureQuantityLinePattern = Regex("^(?:[x×X*]\\s*\\d+|共\\s*\\d+\\s*件(?:商品)?|数量\\s*[:：]?\\s*\\d+)$")
    private val purePriceLinePattern = Regex("^[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?\\s*元?$")
    private val cjkPattern = Regex("[\\u4e00-\\u9fff]")
    private val addressTokens = listOf(
        "省", "市", "区", "县", "镇", "乡", "村", "路", "街", "道", "巷", "弄",
        "号", "栋", "楼", "单元", "室", "园", "苑", "小区", "广场", "大厦", "座", "层",
    )
    private val maskedPhonePattern = Regex("1\\d{2}\\*{2,4}\\d{3,4}|1[3-9]\\d{9}")
    private val avifWithFormatSuffix = Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE)
    private val plainAvifSuffix = Regex("\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE)
    private val jdDpgWithFormatSuffix = Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE)
    private val plainDpgSuffix = Regex("\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE)
    private val jdQualityParamSuffix = Regex("!q\\d+(?:\\.dpg)?(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE)
    private val jdCropParamSuffix = Regex("!cc_\\d+x\\d+(?:[^/?#]*)?(?=$|[?#])", RegexOption.IGNORE_CASE)
    private val jdRelativeJfsPath = Regex("^(?:/)?(?:(?:[Nn]\\d+|pop|mobilecms)/)?(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE)
    private val jdHasBucketPrefix = Regex("^(?:[Nn]\\d+|pop|mobilecms)/", RegexOption.IGNORE_CASE)
    private val placeholderImagePattern = Regex("^(?:done|null|undefined)$|blank\\.gif|spacer\\.gif|placeholder|loading\\.gif", RegexOption.IGNORE_CASE)
    private val invalidAddressKeywords = listOf("退货地址", "寄件地址", "商家地址", "售后地址", "卖家地址", "发票抬头", "营业执照", "运费险", "隐私保护")
    private val municipalityPattern = Regex("^(?:北京|上海|天津|重庆)")

    private val statusKeywordsForTitleFilter = listOf(
        "已退款", "退款成功", "退货退款成功", "极速退款成功", "退款完成", "退货完成", "售后完成",
        "退款中", "退货中", "换货中", "售后中", "售后处理中", "退款待处理", "退货待处理",
        "等待商家处理", "请退货", "待商家收货", "退货退款", "仅退款", "申请退款中",
        "交易关闭", "交易取消", "已取消", "订单已取消", "订单取消", "超时关闭", "超时未支付", "拼单失败",
        "待付款", "等待买家付款", "等待付款", "待支付", "未付款",
        "待发货", "买家已付款", "等待卖家发货", "等待发货", "待出库", "正在出库", "待成团", "待分享", "拼单成功", "已成团",
        "待收货", "待签收", "待取件", "已发货", "卖家已发货", "运输中", "派送中", "正在派送", "已揽件", "已揽收", "已到达驿站", "代收点",
        "已签收", "交易成功", "交易完成", "已完成", "待评价", "已评价",
    )

    private val refundedKeywords = listOf("已退款", "退款成功", "退货退款成功", "极速退款成功", "退款完成", "退货完成", "售后完成")
    private val afterSaleKeywords = listOf(
        "退款中", "退货中", "换货中", "售后中", "售后处理中", "退款待处理",
        "退货待处理", "等待商家处理", "请退货", "待商家收货", "退货退款", "仅退款", "申请退款中",
    )
    private val canceledKeywords = listOf("交易关闭", "交易取消", "已取消", "订单已取消", "订单取消", "超时关闭", "超时未支付", "拼单失败")
    private val toPayKeywords = listOf("等待买家付款", "等待付款", "待付款", "待支付", "未付款")
    private val toShipKeywords = listOf("待发货", "买家已付款", "等待卖家发货", "等待发货", "待出库", "正在出库", "待成团", "待分享", "拼单成功", "已成团")
    private val pickupKeywords = listOf("待签收", "待取件", "等待取件", "已到达驿站", "已到站", "已入柜", "已投柜", "驿站代收")
    private val shippingKeywords = listOf("待收货", "已发货", "卖家已发货", "运输中", "派送中", "正在派送", "已揽件", "已揽收")
    private val deliveredKeywords = listOf("已签收", "交易成功", "交易完成", "已完成", "待评价", "已评价")

    /** 统一将平台原始订单状态文本规范化为应用内标准状态标签 */
    fun normalizeStatusText(raw: String): String? {
        val text = raw.replace(Regex("\\s+"), "")
        if (text.isEmpty()) return null
        val personallyDelivered = listOf("本人签收", "已取件", "已取出", "取件成功", "已领取").any(text::contains) &&
            !Regex("(?:快递员|揽件员|上门).{0,12}(?:已取件|取件成功)").containsMatchIn(text)
        val pendingPickup = pickupKeywords.any(text::contains) || ParcelMessageParser.isProxyPickupDelivered(text)

        if (text.contains("退款关闭") || text.contains("售后关闭")) {
            return when {
                personallyDelivered -> "已签收"
                pendingPickup -> "待签收"
                deliveredKeywords.any(text::contains) -> "已签收"
                shippingKeywords.any(text::contains) -> "运输中"
                toShipKeywords.any(text::contains) -> "待发货"
                else -> "已签收"
            }
        }

        return when {
            refundedKeywords.any(text::contains) -> "已退款"
            afterSaleKeywords.any(text::contains) -> "售后中"
            canceledKeywords.any(text::contains) -> "已取消"
            personallyDelivered -> "已签收"
            toPayKeywords.any(text::contains) -> "待付款"
            toShipKeywords.any(text::contains) -> "待发货"
            pendingPickup -> "待签收"
            shippingKeywords.any(text::contains) -> "运输中"
            deliveredKeywords.any(text::contains) -> "已签收"
            else -> null
        }
    }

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
        val terminalOrderIds = mutableSetOf<String>()
        var skipped = 0

        structuredOrders.forEach { order ->
            val orderId = order.orderId.trim()
            if (orderId.length < 6) return@forEach

            val title = order.title.replace(Regex("\\s+"), " ").trim().take(100)
            val amount = normalizeAmount(order.amount)
            val createdAt = parseStructuredCreatedAt(order.createdAt, zoneId, clock)
                ?: DateTimeFormatter.ISO_INSTANT.format(clock.instant())
            val status = normalizeStatus(order.status)
            if (rows.containsKey(orderId)) return@forEach
            if (!isValidProductTitle(title, orderId, order.trackingNo) || amount == null || status == null) {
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
            val rawAddress = order.shippingAddress.replace(Regex("\\s+"), " ").trim().take(120)
            val shippingAddress = if (isValidShippingAddress(rawAddress)) rawAddress else ""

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
            if (isExcludedOrderStatus(status)) terminalOrderIds += orderId
        }

        if (platform == ShoppingPlatform.JD) {
            val sharedImages = rows.values
                .filter { it[5].isNotBlank() }
                .groupBy { it[5] }
                .filterValues { grouped -> grouped.map { it[2] }.distinct().size > 1 }
                .keys
            if (sharedImages.isNotEmpty()) {
                rows.entries.toList().forEach { (orderId, row) ->
                    if (row[5] in sharedImages) {
                        rows[orderId] = row.toMutableList().also { it[5] = "" }
                    }
                }
            }
        }

        domBlocks.forEach { block ->
            val orderId = orderIdPattern.find(block)?.groupValues?.getOrNull(1)
            if (orderId == null) return@forEach

            val status = normalizeStatus(block)
            if (isExcludedOrderStatus(status)) terminalOrderIds += orderId

            val imageUrl = extractDomImageUrl(block)
            val trackingNo = trackingPattern.find(block)?.groupValues?.getOrNull(1).orEmpty()
            val rawDomAddress = extractDomShippingAddress(block, orderId, trackingNo)
            val shippingAddress = rawDomAddress
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(120)
                .takeIf(::isValidShippingAddress)
                .orEmpty()

            val structuredRow = rows[orderId]
            if (structuredRow != null) {
                val mergedRow = structuredRow.toMutableList()
                if (status != null && (orderId !in terminalOrderIds || isExcludedOrderStatus(status))) {
                    mergedRow[7] = status
                }
                if (mergedRow[5].isBlank() && imageUrl.isNotBlank()) mergedRow[5] = imageUrl
                if (mergedRow[11].isBlank() && shippingAddress.isNotBlank()) mergedRow[11] = shippingAddress
                if (mergedRow != structuredRow) rows[orderId] = mergedRow
                return@forEach
            }

            val amount = amountPatterns.firstNotNullOfOrNull { it.find(block)?.groupValues?.getOrNull(1) }
                ?.replace(",", "")
            val createdAt = parseCreatedAt(block, zoneId, clock)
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
        }

        val header = "platform,orderId,title,variant,quantity,imageUrl,amount,status,createdAt,carrier,trackingNo,shippingAddress,event,location,eventAt"
        val csv = (listOf(header) + rows.values.map { row -> row.joinToString(",") { it.toCsvCell() } }).joinToString("\n")
        val terminalCount = terminalOrderIds.count { it in rows }
        val previews = rows.filterKeys { it !in terminalOrderIds }.values.take(5)
            .map { row -> "${row[2]} · ¥${row[6]} · ${row[7]} · ${row[1]}" }
        return WebOrderParseResult(csv, rows.size - terminalCount, skipped + terminalCount, previews)
    }

    internal fun normalizeImageUrl(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() ||
            trimmed.startsWith("data:", ignoreCase = true) ||
            placeholderImagePattern.containsMatchIn(trimmed)
        ) {
            return ""
        }
        val withHost = when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) -> "https://${trimmed.substring(7)}"
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            jdRelativeJfsPath.containsMatchIn(trimmed) -> {
                val cleanPath = trimmed.removePrefix("/")
                if (jdHasBucketPrefix.containsMatchIn(cleanPath)) {
                    "https://img10.360buyimg.com/$cleanPath"
                } else {
                    "https://img10.360buyimg.com/n1/$cleanPath"
                }
            }
            else -> return ""
        }
        val cleaned = withHost
            .replace(avifWithFormatSuffix, ".$1")
            .replace(plainAvifSuffix, "")
            .replace(jdDpgWithFormatSuffix, ".$1")
            .replace(plainDpgSuffix, "")
            .replace(jdCropParamSuffix, "")
            .replace(jdQualityParamSuffix, "")
        return cleaned.take(512)
    }

    internal fun isValidShippingAddress(raw: String): Boolean {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (text.length < 6) return false
        if (invalidAddressKeywords.any(text::contains)) return false
        if (logisticsAddressPattern.containsMatchIn(text)) return false
        val tokenHits = addressTokens.count { text.contains(it) }
        if (tokenHits >= 2) return true
        val hasAdminDivision = text.contains("省") || text.contains("市") || text.contains("区") || text.contains("县") ||
            municipalityPattern.containsMatchIn(text)
        val hasNumberOrMask = maskedPhonePattern.containsMatchIn(text) || text.any(Char::isDigit) || text.contains('*')
        if (hasAdminDivision && (hasNumberOrMask || text.length >= 8)) return true
        return text.contains('*') && tokenHits >= 1 && text.length >= 7
    }

    internal fun extractDomImageUrl(block: String): String = block.lineSequence()
        .map(String::trim)
        .firstNotNullOfOrNull { line ->
            explicitImagePattern.find(line)?.groupValues?.getOrNull(1)
                ?.let(::normalizeImageUrl)
                ?.takeIf(String::isNotBlank)
        }
        .orEmpty()

    internal fun mergeMissingDomFields(primary: String, fallback: String, orderId: String): String {
        val additions = buildList {
            if (extractDomImageUrl(primary).isBlank()) {
                extractDomImageUrl(fallback).takeIf(String::isNotBlank)?.let { add("图片: $it") }
            }

            val primaryTrackingNo = trackingPattern.find(primary)?.groupValues?.getOrNull(1).orEmpty()
            val primaryAddress = extractDomShippingAddress(primary, orderId, primaryTrackingNo)
                .takeIf(::isValidShippingAddress)
            if (primaryAddress.isNullOrBlank()) {
                val fallbackTrackingNo = trackingPattern.find(fallback)?.groupValues?.getOrNull(1).orEmpty()
                extractDomShippingAddress(fallback, orderId, fallbackTrackingNo)
                    .takeIf(::isValidShippingAddress)
                    ?.let { add("收货地址: $it") }
            }
        }
        return if (additions.isEmpty()) primary else "$primary\n${additions.joinToString("\n")}"
    }

    private fun normalizeAmount(raw: String): String? {
        val cleaned = raw.replace(",", "")
        amountPatterns.firstNotNullOfOrNull { it.find(cleaned)?.groupValues?.getOrNull(1) }
            ?.let { return it }
        return cleaned.takeIf {
            Regex("^(?:\\d+)(?:\\.\\d{1,2})?$").matches(it)
        }
    }

    private fun normalizeStatus(text: String): String? = normalizeStatusText(text)

    private fun isExcludedOrderStatus(status: String?): Boolean =
        status == OrderStatus.REFUNDED.label || status == OrderStatus.CANCELED.label

    internal fun extractDomShippingAddress(block: String, orderId: String, trackingNo: String): String {
        val explicit = block.lineSequence()
            .map(String::trim)
            .firstNotNullOfOrNull { explicitAddressPattern.find(it)?.groupValues?.getOrNull(1)?.trim() }
        if (!explicit.isNullOrBlank()) return explicit.take(120)

        return block.lineSequence()
            .map(String::trim)
            .firstOrNull { line ->
                line.length in 8..100 &&
                    !line.contains(orderId) &&
                    (trackingNo.isEmpty() || !line.contains(trackingNo)) &&
                    !orderIdPattern.containsMatchIn(line) &&
                    !trackingPattern.containsMatchIn(line) &&
                    !logisticsAddressPattern.containsMatchIn(line) &&
                    !amountPatterns.any { it.containsMatchIn(line) } &&
                    !fullDatePattern.containsMatchIn(line) &&
                    addressTokens.count { line.contains(it) } >= 2
            }
            .orEmpty()
            .take(120)
    }

    private fun extractDomTitle(block: String, orderId: String, trackingNo: String): String? {
        val lines = block.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()

        lines.firstNotNullOfOrNull {
            explicitTitlePattern.find(it)?.groupValues?.getOrNull(1)?.trim()
                ?.takeIf { title -> isValidProductTitle(title, orderId, trackingNo) }
        }
            ?.let { return it }

        val candidates = lines.filter { line ->
            isValidDomTitleCandidate(line, orderId, trackingNo)
        }
        return candidates.maxByOrNull { scoreTitleCandidate(it) }
    }

    private fun isValidProductTitle(raw: String, orderId: String, trackingNo: String): Boolean {
        val title = raw.replace(Regex("\\s+"), " ").trim()
        if (title.length !in 2..100 || title == orderId || title.contains(orderId)) return false
        if (trackingNo.isNotEmpty() && title.contains(trackingNo)) return false
        if (productAddressLabelPattern.containsMatchIn(title) || productAddressPattern.containsMatchIn(title)) return false
        if (logisticsTitlePattern.containsMatchIn(title)) return false
        if (pureQuantityLinePattern.matches(title) || purePriceLinePattern.matches(title)) return false
        if (explicitVariantPattern.containsMatchIn(title) || explicitCarrierPattern.containsMatchIn(title)) return false
        if (explicitImagePattern.containsMatchIn(title) || explicitAddressPattern.containsMatchIn(title)) return false
        if (carrierPattern.matches(title)) return false
        if (orderIdPattern.containsMatchIn(title) || fullDatePattern.containsMatchIn(title) ||
            monthDayChinesePattern.containsMatchIn(title) || shortDateWithTimePattern.containsMatchIn(title) ||
            relativeDatePattern.containsMatchIn(title)
        ) return false
        if (amountPatterns.any { it.containsMatchIn(title) } || trackingPattern.containsMatchIn(title)) return false
        if (statusKeywordsForTitleFilter.any { title == it || (title.length <= 16 && title.contains(it)) }) return false
        if (ignoredTitleLines.any { title == it || (title.length <= 16 && title.contains(it)) }) return false
        return true
    }

    private fun isValidDomTitleCandidate(line: String, orderId: String, trackingNo: String): Boolean {
        return !pureCodePattern.matches(line) && isValidProductTitle(line, orderId, trackingNo)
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
