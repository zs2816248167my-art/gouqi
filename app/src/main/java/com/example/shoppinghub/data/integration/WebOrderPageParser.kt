package com.example.shoppinghub.data.integration

import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import java.time.*
import java.time.format.DateTimeFormatter

data class StructuredWebOrder(
    val orderId: String, val title: String, val amount: String, val status: String, val createdAt: String,
    val variant: String = "", val quantity: Int = 1, val carrier: String = "", val trackingNo: String = "",
    val event: String = "", val location: String = "", val imageUrl: String = "", val shippingAddress: String = "", val detailUrl: String = "",
)

data class WebOrderParseResult(val csv: String, val parsedCount: Int, val skippedCount: Int, val previews: List<String>)

object WebOrderPageParser {
    private val orderIdPattern = Regex("(?:订单号|订单编号|交易单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{6,})")
    private val amountNumber = "((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)"
    private val shiFuJinE = Regex("(?:实付款|实付金额|实际支付|实付|付款金额)\\s*[:：]?\\s*[¥￥]?\\s*$amountNumber(?![\\d.,])")
    private val amountPatterns = listOf(
        shiFuJinE,
        Regex("(?:订单金额|订单总额|商品总价|合计|应付)\\s*[:：]?\\s*[¥￥]?\\s*$amountNumber\\s*元?"),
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
    private val explicitAddressPattern = Regex("^(?:收货地址|收货人信息|收货信息|配送地址|收件地址|寄送地址|寄送至|送至|地址)\\s*[:：]?\\s*(.*)$")
    private val productAddressLabelPattern = Regex("^(?:收货地址|收货人信息|收货人|配送地址|寄送地址|收件地址|地址)\\s*[:：]?")
    private val productAddressPattern = Regex("(?:[\\u4e00-\\u9fff]{2,}(?:省|市|自治区|自治州)[\\u4e00-\\u9fff]{1,}(?:市|区|县|旗)|(?:北京|上海|天津|重庆)[\\u4e00-\\u9fff]{2,}(?:区|县)|[\\u4e00-\\u9fff]{2,}(?:路|街|道|巷|弄)\\s*[\\d*＊-]+\\s*号)")
    private val logisticsTitlePattern = Regex("(?:您的订单|订单已|包裹已|快件已|物流(?:详情|信息|轨迹|跟踪)|快递(?:详情|信息|轨迹)|查看物流|已(?:成功)?送达|已签收|正在派送|正在配送|派送中|配送中|正在运输|到达(?:转运中心|分拣中心|驿站)|揽收成功)")
    private val logisticsAddressPattern = Regex("(?:(?:快件|包裹|快递|物流|邮件).*(?:发往|到达|离开|揽收|签收|派送|投递|暂存|存入|发出|转运)|(?:您的订单|订单).{0,24}(?:已送达|送达至|已签收|正在派送|派送中|配送中|发往|已发往|已到达)|(?:已签收|派送中|正在派送|配送中|已揽收|已发出)|(?:运单号|物流单号|快递单号|物流详情|物流信息|查看物流))")
    private val quantityPattern = Regex("(?:^|\\s)(?:[x×X*]\\s*(\\d{1,3})|数量\\s*[:：]?\\s*(\\d{1,3})|共\\s*(\\d{1,3})\\s*件)")
    private val pureCodePattern = Regex("^[#A-Za-z0-9\\-_.:/\\s]+$")
    private val pureQuantityLinePattern = Regex("^(?:[x×X*]\\s*\\d+|共\\s*\\d+\\s*件(?:商品)?|数量\\s*[:：]?\\s*\\d+)$")
    private val purePriceLinePattern = Regex("^[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?\\s*元?$")
    private val cjkPattern = Regex("[\\u4e00-\\u9fff]")
    private val maskedPhonePattern = Regex("1\\d{2}[*＊]{2,4}\\d{3,4}|1[3-9]\\d{9}")
    private val municipalityPattern = Regex("^(?:北京|上海|天津|重庆)")
    private val jdRelativeJfsPath = Regex("^(?:/)?(?:(?:[Nn]\\d+|pop|mobilecms)/)?(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE)
    private val jdHasBucketPrefix = Regex("^(?:[Nn]\\d+|pop|mobilecms)/", RegexOption.IGNORE_CASE)
    private val placeholderImagePattern = Regex("^(?:done|null|undefined)$|blank\\.gif|spacer\\.gif|placeholder|loading\\.gif", RegexOption.IGNORE_CASE)
    private val imageCleaners = listOf(
        Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE) to ".$1",
        Regex("\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
        Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE) to ".$1",
        Regex("\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
        Regex("!cc_\\d+x\\d+(?:[^/?#]*)?(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
        Regex("!q\\d+(?:\\.dpg)?(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
    )
    private val feiShangPinTu = Regex("""(?:^|[/_.-])(?:shop[-_]?logo|logo|avatar|icon|badge|banner|qrcode|sprite|default|transparent|1x1)(?:[/_.?-]|$)""", RegexOption.IGNORE_CASE)
    private val wuLiuJieDian = Regex("转运中心|分拨中心|分拣中心|配送站|已到达|已离开|已发往|派件中|揽件|取件码|签收人|驿站代收|已入库|发货地址|发件地址|退回地址|退换货地址|店铺地址")
    private val diZhiXuHang = Regex("""(?:街道|社区|小区|大厦|公寓|村|镇|乡|[路街巷弄号栋幢座楼层室]|单元)[\d一二三四五六七八九十*＊-]*""")
    private val feiDiZhiZiDuan = Regex("""^(?:商品|规格|型号|订单|店铺|物流|快递|图片|数量|下单|支付|实付|合计|运费|优惠|查看|联系商家|退货|售后|寄件|商家|发货|发件|卖家)|https?://|[¥￥]""")
    private val lianXiRen = Regex("""^(?:收货人|收件人|联系电话|手机号码|手机(?=\s*[:：\d])|电话(?=\s*[:：\d]))\s*[:：]?\s*""")
    private val addressTokens = listOf("省", "市", "区", "县", "镇", "乡", "村", "路", "街", "道", "巷", "弄", "号", "栋", "楼", "单元", "室", "园", "苑", "小区", "广场", "大厦", "座", "层")
    private val invalidAddressKeywords = listOf("退货地址", "寄件地址", "商家地址", "售后地址", "卖家地址", "发票抬头", "营业执照", "运费险", "隐私保护")

    private val refundedKeywords = listOf("已退款", "退款成功", "退货退款成功", "极速退款成功", "退款完成", "退货完成", "售后完成")
    private val afterSaleKeywords = listOf("退款中", "退货中", "换货中", "售后中", "售后处理中", "退款待处理", "退货待处理", "等待商家处理", "请退货", "待商家收货", "退货退款", "仅退款", "申请退款中")
    private val canceledKeywords = listOf("交易关闭", "交易取消", "已取消", "订单已取消", "订单取消", "超时关闭", "超时未支付", "拼单失败")
    private val toPayKeywords = listOf("等待买家付款", "等待付款", "待付款", "待支付", "未付款")
    private val toShipKeywords = listOf("待发货", "买家已付款", "等待卖家发货", "等待发货", "待出库", "正在出库", "待成团", "待分享", "拼单成功", "已成团")
    private val pickupKeywords = listOf("待签收", "待取件", "等待取件", "已到达驿站", "已到站", "已入柜", "已投柜", "驿站代收")
    private val shippingKeywords = listOf("待收货", "已发货", "卖家已发货", "运输中", "派送中", "正在派送", "已揽件", "已揽收")
    private val deliveredKeywords = listOf("已签收", "交易成功", "交易完成", "已完成", "待评价", "已评价")
    private val statusKeywordsForTitleFilter = refundedKeywords + afterSaleKeywords + canceledKeywords + toPayKeywords + toShipKeywords + listOf("待签收", "待取件", "已到达驿站", "代收点") + shippingKeywords + deliveredKeywords

    private val ignoredTitleLines = listOf(
        "订单号", "订单编号", "交易单号", "订单ID", "实付款", "实付金额", "付款金额", "订单金额", "订单总额", "商品总价", "总金额", "合计", "实付", "应付", "总额",
        "在线支付", "货到付款", "白条支付", "微信支付", "支付宝", "云闪付", "付款", "取消订单", "确认付款", "查看物流", "物流跟踪", "跟踪", "申请退款",
        "申请售后", "退换/售后", "延长收货", "确认收货", "联系卖家", "联系客服", "查看详情", "订单详情", "查看订单", "查看发票", "我要买", "再次购买", "再来一单",
        "复制", "删除订单", "更多操作", "官方客服", "淘宝订单", "天猫订单", "京东订单", "拼多多订单", "抖音订单", "评价晒单", "去评价", "评价", "晒单",
        "加入购物车", "物流单号", "快递单号", "运单号", "收货人", "运费", "优惠", "普通快递", "京东自营", "京东超市", "官方旗舰店", "店铺",
    )

    /** 统一将平台原始订单状态文本规范化为应用内标准状态标签。 */
    fun normalizeStatusText(raw: String): String? {
        val text = raw.replace(Regex("\\s+"), "")
        if (text.isEmpty()) return null
        val personallyDelivered = listOf("本人签收", "已取件", "已取出", "取件成功", "已领取").any(text::contains) &&
            !Regex("(?:快递员|揽件员|上门).{0,12}(?:已取件|取件成功)").containsMatchIn(text)
        val pendingPickup = pickupKeywords.any(text::contains) || ParcelMessageParser.isProxyPickupDelivered(text)
        if ("退款关闭" in text || "售后关闭" in text) {
            return when {
                personallyDelivered || deliveredKeywords.any(text::contains) -> "已签收"
                pendingPickup -> "待签收"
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

    fun parse(platform: ShoppingPlatform, blocks: List<String>, zoneId: ZoneId = ZoneId.systemDefault(), clock: Clock = Clock.system(zoneId)): WebOrderParseResult =
        parseCombined(platform, emptyList(), blocks, zoneId, clock)

    fun parseCombined(
        platform: ShoppingPlatform, structuredOrders: List<StructuredWebOrder>, domBlocks: List<String>,
        zoneId: ZoneId = ZoneId.systemDefault(), clock: Clock = Clock.system(zoneId),
    ): WebOrderParseResult {
        val rows = linkedMapOf<String, List<String>>()
        val terminalOrderIds = mutableSetOf<String>()
        var skipped = 0

        structuredOrders.forEach { order ->
            val orderId = order.orderId.trim()
            if (orderId.length < 6 || rows.containsKey(orderId)) return@forEach
            val title = order.title.replace(Regex("\\s+"), " ").trim().take(100)
            val amount = normalizeAmount(order.amount)
            val createdAt = parseStructuredCreatedAt(order.createdAt, zoneId, clock) ?: DateTimeFormatter.ISO_INSTANT.format(clock.instant())
            val status = normalizeStatusText(order.status)
            if (!isValidProductTitle(title, orderId, order.trackingNo) || amount == null || status == null) { skipped++; return@forEach }
            val trackingNo = order.trackingNo.trim()
            val carrier = order.carrier.trim().ifBlank { ExpressCarrierDetector.detect(order.event, trackingNo)?.displayName.orEmpty() }
            val event = order.event.replace(Regex("\\s+"), " ").trim().take(120)
            val shippingAddress = order.shippingAddress.replace(Regex("\\s+"), " ").trim().take(120).takeIf(::isValidShippingAddress).orEmpty()
            rows[orderId] = listOf(
                platform.name, orderId, title, order.variant.replace(Regex("\\s+"), " ").trim().take(60),
                order.quantity.coerceAtLeast(1).toString(), normalizeImageUrl(order.imageUrl), amount, status, createdAt,
                carrier, trackingNo, shippingAddress, event, order.location.trim().take(40), if (event.isNotEmpty()) createdAt else "",
            )
            if (isExcludedOrderStatus(status)) terminalOrderIds += orderId
        }

        if (platform == ShoppingPlatform.JD) {
            val sharedImages = rows.values.filter { it[5].isNotBlank() }.groupBy { it[5] }.filterValues { g -> g.map { it[2] }.distinct().size > 1 }.keys
            if (sharedImages.isNotEmpty()) rows.entries.toList().forEach { (id, row) -> if (row[5] in sharedImages) rows[id] = row.toMutableList().also { it[5] = "" } }
        }

        domBlocks.forEach { block ->
            val orderId = orderIdPattern.find(block)?.groupValues?.getOrNull(1) ?: return@forEach
            val status = normalizeStatusText(block)
            if (isExcludedOrderStatus(status)) terminalOrderIds += orderId
            val imageUrl = extractDomImageUrl(block)
            val trackingNo = trackingPattern.find(block)?.groupValues?.getOrNull(1).orEmpty()
            val shippingAddress = extractDomShippingAddress(block, orderId, trackingNo).replace(Regex("\\s+"), " ").trim().take(120).takeIf(::isValidShippingAddress).orEmpty()

            rows[orderId]?.let { structuredRow ->
                val merged = structuredRow.toMutableList()
                if (status != null && (orderId !in terminalOrderIds || isExcludedOrderStatus(status))) merged[7] = status
                if (merged[5].isBlank() && imageUrl.isNotBlank()) merged[5] = imageUrl
                merged[11] = heBingDiZhi(merged[11], shippingAddress).orEmpty()
                if (merged[3].isBlank()) merged[3] = tiQuGuiGe(block)
                if (merged[4] == "1") merged[4] = extractDomQuantity(block).toString()
                if (merged[10].isBlank() && trackingNo.isNotBlank()) {
                    merged[10] = trackingNo
                    if (merged[9].isBlank()) merged[9] = ExpressCarrierDetector.detect(block, trackingNo)?.displayName.orEmpty()
                }
                shiFuJinE.find(block)?.let { merged[6] = it.groupValues[1].replace(",", "") }
                if (merged != structuredRow) rows[orderId] = merged
                return@forEach
            }

            val amount = amountPatterns.firstNotNullOfOrNull { it.find(block)?.groupValues?.getOrNull(1) }?.replace(",", "")
            val createdAt = parseCreatedAt(block, zoneId, clock)
            val title = extractDomTitle(block, orderId, trackingNo)
            if (amount == null || createdAt == null || status == null || title == null) { skipped++; return@forEach }
            val carrier = carrierPattern.find(block)?.groupValues?.getOrNull(1).orEmpty().ifBlank { ExpressCarrierDetector.detect(block, trackingNo)?.displayName.orEmpty() }
            val variant = tiQuGuiGe(block)
            rows[orderId] = listOf(platform.name, orderId, title, variant, extractDomQuantity(block).toString(), imageUrl, amount, status, createdAt, carrier, trackingNo, shippingAddress, "", "", "")
        }

        val header = "platform,orderId,title,variant,quantity,imageUrl,amount,status,createdAt,carrier,trackingNo,shippingAddress,event,location,eventAt"
        val csv = (listOf(header) + rows.values.map { row -> row.joinToString(",") { "\"${it.replace("\"", "\"\"")}\"" } }).joinToString("\n")
        val terminalCount = terminalOrderIds.count { it in rows }
        val previews = rows.filterKeys { it !in terminalOrderIds }.values.take(5).map { "${it[2]} · ¥${it[6]} · ${it[7]} · ${it[1]}" }
        return WebOrderParseResult(csv, rows.size - terminalCount, skipped + terminalCount, previews)
    }

    internal fun normalizeImageUrl(raw: String): String {
        val t = raw.trim().replace("&amp;", "&")
        if (feiShangPinTu.containsMatchIn(t.substringBefore('?').substringBefore('#')) || t.any(Char::isWhitespace)) return ""
        if (t.isEmpty() || t.startsWith("data:", true) || placeholderImagePattern.containsMatchIn(t)) return ""
        val withHost = when {
            t.startsWith("//") -> "https:$t"
            t.startsWith("http://", true) -> "https://${t.substring(7)}"
            t.startsWith("https://", true) -> t
            jdRelativeJfsPath.containsMatchIn(t) -> {
                val clean = t.removePrefix("/")
                if (jdHasBucketPrefix.containsMatchIn(clean)) "https://img10.360buyimg.com/$clean" else "https://img10.360buyimg.com/n1/$clean"
            }
            else -> return ""
        }
        if (withHost.length > 2048 || runCatching { java.net.URI(withHost).host }.getOrNull().isNullOrBlank()) return ""
        return imageCleaners.fold(withHost) { acc, (re, rep) -> acc.replace(re, rep) }
    }

    internal fun isValidShippingAddress(raw: String): Boolean {
        val text = raw.replace(Regex("\\s+"), " ").trim()
        if (text.length < 6 || feiDiZhiZiDuan.containsMatchIn(text) || wuLiuJieDian.containsMatchIn(text) || invalidAddressKeywords.any(text::contains) || logisticsAddressPattern.containsMatchIn(text)) return false
        val hits = addressTokens.count(text::contains)
        if (hits >= 2) return true
        val hasAdmin = listOf("省", "市", "区", "县").any(text::contains) || municipalityPattern.containsMatchIn(text)
        val hasNumOrMask = maskedPhonePattern.containsMatchIn(text) || text.any(Char::isDigit) || '*' in text
        return (hasAdmin && (hasNumOrMask || text.length >= 8)) || ('*' in text && hits >= 1 && text.length >= 7)
    }

    internal fun extractDomImageUrl(block: String): String =
        block.lineSequence().map(String::trim).firstNotNullOfOrNull { line ->
            explicitImagePattern.find(line)?.groupValues?.getOrNull(1)?.let(::normalizeImageUrl)?.takeIf(String::isNotBlank)
        }.orEmpty()

    internal fun mergeMissingDomFields(primary: String, fallback: String, orderId: String): String {
        val additions = buildList {
            if (tiQuGuiGe(primary).isBlank()) tiQuGuiGe(fallback).takeIf(String::isNotBlank)?.let { add("规格: $it") }
            if (primary.lineSequence().none { pureQuantityLinePattern.matches(it.trim()) } && extractDomQuantity(primary) == 1) extractDomQuantity(fallback).takeIf { it > 1 }?.let { add("数量: $it") }
            if (extractDomImageUrl(primary).isBlank()) extractDomImageUrl(fallback).takeIf(String::isNotBlank)?.let { add("图片: $it") }
            val pTrack = trackingPattern.find(primary)?.groupValues?.getOrNull(1).orEmpty()
            val fTrack = trackingPattern.find(fallback)?.groupValues?.getOrNull(1).orEmpty()
            if (pTrack.isEmpty() && fTrack.isNotBlank()) add("运单号: $fTrack")
            if (extractDomShippingAddress(primary, orderId, pTrack).takeIf(::isValidShippingAddress).isNullOrBlank()) {
                extractDomShippingAddress(fallback, orderId, fTrack).takeIf(::isValidShippingAddress)?.let { add("收货地址: $it") }
            }
        }
        return if (additions.isEmpty()) primary else "$primary\n${additions.joinToString("\n")}"
    }

    private fun normalizeAmount(raw: String): String? {
        val cleaned = raw.replace(",", "")
        return amountPatterns.firstNotNullOfOrNull { it.find(cleaned)?.groupValues?.getOrNull(1) }
            ?: cleaned.takeIf { Regex("^(?:\\d+)(?:\\.\\d{1,2})?$").matches(it) }
    }

    private fun isExcludedOrderStatus(status: String?): Boolean = status == OrderStatus.REFUNDED.label || status == OrderStatus.CANCELED.label

    internal fun extractDomShippingAddress(block: String, orderId: String, trackingNo: String): String {
        val hang = block.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        fun keYong(wenBen: String) = wenBen.length in 2..120 &&
            (orderId.isBlank() || orderId !in wenBen) && (trackingNo.isBlank() || trackingNo !in wenBen) &&
            !feiDiZhiZiDuan.containsMatchIn(wenBen) && !wuLiuJieDian.containsMatchIn(wenBen) &&
            !logisticsAddressPattern.containsMatchIn(wenBen) && !fullDatePattern.containsMatchIn(wenBen) &&
            !orderIdPattern.containsMatchIn(wenBen) && !trackingPattern.containsMatchIn(wenBen) &&
            amountPatterns.none { it.containsMatchIn(wenBen) } && invalidAddressKeywords.none(wenBen::contains)
        for ((i, biaoQian) in hang.withIndex()) {
            val shouHang = explicitAddressPattern.matchEntire(biaoQian)?.groupValues?.get(1) ?: continue
            val diZhi = mutableListOf<String>()
            val shouJianRen = mutableListOf<String>()
            val qianHang = hang.getOrNull(i - 1).orEmpty()
            if (qianHang.length in 2..36 && lianXiRen.containsMatchIn(qianHang) && keYong(qianHang)) {
                shouJianRen += qianHang.replace(lianXiRen, "")
            }
            for (duan in listOf(shouHang) + hang.subList(i + 1, minOf(i + 6, hang.size))) {
                val neiRong = duan.removeSuffix("复制").trim()
                if (neiRong.isEmpty()) continue
                if (!keYong(neiRong) || explicitAddressPattern.matches(neiRong) || explicitTitlePattern.matches(neiRong)) break
                if (neiRong.length <= 36 && (lianXiRen.containsMatchIn(neiRong) ||
                        (maskedPhonePattern.containsMatchIn(neiRong) && addressTokens.none(neiRong::contains)))) {
                    shouJianRen += neiRong.replace(lianXiRen, "")
                } else if (isValidShippingAddress(neiRong) || diZhiXuHang.containsMatchIn(neiRong) ||
                    neiRong.endsWith("省") || neiRong.endsWith("市") || neiRong.endsWith("区") || neiRong.endsWith("县")) {
                    diZhi += neiRong
                } else break
            }
            val xiangQing = diZhi.distinct().joinToString(" ")
            if (isValidShippingAddress(xiangQing)) {
                val ren = shouJianRen.distinct().filterNot(xiangQing::contains).joinToString(" ")
                return (if (ren.isBlank()) xiangQing else "$xiangQing（$ren）").take(120)
            }
        }
        // 无标签时仅接受具有明确行政区划或街道门牌结构的文本。
        if (hang.any { line -> invalidAddressKeywords.any(line::contains) || wuLiuJieDian.containsMatchIn(line) }) return ""
        return hang.firstOrNull {
            keYong(it) && isValidShippingAddress(it) && productAddressPattern.containsMatchIn(it.filterNot(Char::isWhitespace))
        }.orEmpty()
    }

    internal fun heBingDiZhi(jiu: String?, xin: String?): String? {
        val houXuan = xin?.trim()?.takeIf(::isValidShippingAddress) ?: return jiu
        if (jiu.isNullOrBlank() || !isValidShippingAddress(jiu)) return houXuan
        fun jingHua(zhi: String) = zhi.filterNot { it.isWhitespace() || it in "*＊" }
        val yuanDiZhi = jingHua(jiu.substringBefore('（'))
        val xinDiZhi = jingHua(houXuan.substringBefore('（'))
        if (yuanDiZhi.isEmpty() || !xinDiZhi.startsWith(yuanDiZhi)) return jiu
        // 收件人与地址分开比较。仅补全同一地址，保留已有的姓名和脱敏信息。
        val yuanRen = jiu.substringAfter('（', "").removeSuffix("）")
        val xinRen = houXuan.substringAfter('（', "").removeSuffix("）")
        if (yuanRen.isNotBlank() && xinRen.isNotBlank() && jingHua(yuanRen) != jingHua(xinRen)) return jiu
        if (xinDiZhi.length == yuanDiZhi.length) {
            return if (yuanRen.isBlank() && xinRen.isNotBlank()) houXuan else jiu
        }
        return if (yuanRen.isNotBlank() && xinRen.isBlank()) {
            (houXuan + "（" + yuanRen + "）").take(120)
        } else houXuan
    }

    private fun tiQuGuiGe(block: String): String = block.lineSequence().map(String::trim)
        .firstNotNullOfOrNull { explicitVariantPattern.find(it)?.groupValues?.getOrNull(1)?.trim() }.orEmpty().take(60)

    private fun extractDomTitle(block: String, orderId: String, trackingNo: String): String? {
        val lines = block.lineSequence().map(String::trim).filter(String::isNotEmpty).toList()
        lines.firstNotNullOfOrNull { explicitTitlePattern.find(it)?.groupValues?.getOrNull(1)?.trim()?.takeIf { t -> isValidProductTitle(t, orderId, trackingNo) } }?.let { return it }
        return lines.filter { !pureCodePattern.matches(it) && isValidProductTitle(it, orderId, trackingNo) }.maxByOrNull { line ->
            (if (cjkPattern.containsMatchIn(line)) 20 else 0) + (if (line.length >= 6) 10 else 0) + (if (line.length in 8..60) 10 else 0) -
                (if (line.endsWith("店") || line.endsWith("专营") || line.endsWith("自营")) 12 else 0) + line.length.coerceAtMost(40)
        }
    }

    private fun isValidProductTitle(raw: String, orderId: String, trackingNo: String): Boolean {
        val title = raw.replace(Regex("\\s+"), " ").trim()
        return title.length in 2..100 && title != orderId && orderId !in title && (trackingNo.isEmpty() || trackingNo !in title) &&
            !explicitAddressPattern.matches(title) && !lianXiRen.containsMatchIn(title) &&
            !maskedPhonePattern.containsMatchIn(title) && !wuLiuJieDian.containsMatchIn(title) &&
            !productAddressLabelPattern.containsMatchIn(title) && !productAddressPattern.containsMatchIn(title) &&
            !logisticsTitlePattern.containsMatchIn(title) && !pureQuantityLinePattern.matches(title) && !purePriceLinePattern.matches(title) &&
            !explicitVariantPattern.containsMatchIn(title) && !explicitCarrierPattern.containsMatchIn(title) &&
            !explicitImagePattern.containsMatchIn(title) && !explicitAddressPattern.containsMatchIn(title) && !carrierPattern.matches(title) &&
            !orderIdPattern.containsMatchIn(title) && !fullDatePattern.containsMatchIn(title) &&
            !monthDayChinesePattern.containsMatchIn(title) && !shortDateWithTimePattern.containsMatchIn(title) && !relativeDatePattern.containsMatchIn(title) &&
            amountPatterns.none { it.containsMatchIn(title) } && !trackingPattern.containsMatchIn(title) &&
            statusKeywordsForTitleFilter.none { title == it || (title.length <= 16 && it in title) } &&
            ignoredTitleLines.none { title == it || (title.length <= 16 && it in title) }
    }

    private fun extractDomQuantity(block: String): Int {
        val hang = block.lineSequence().map(String::trim).filter { pureQuantityLinePattern.matches(it) }.toList()
        fun shuLiang(wenBen: String): Int? = quantityPattern.find(wenBen)?.let { m ->
            m.groupValues.drop(1).firstNotNullOfOrNull(String::toIntOrNull)?.takeIf { it in 1..999 }
        }
        hang.firstOrNull { it.startsWith("共") }?.let(::shuLiang)?.let { return it }
        if (hang.isNotEmpty()) {
            val biaoZhu = hang.filter { it.startsWith("数量") }
            return biaoZhu.ifEmpty { hang }.mapNotNull(::shuLiang).sum().takeIf { it in 1..999 } ?: 1
        }
        return block.lineSequence().map(String::trim).filterNot {
            explicitVariantPattern.matches(it) || explicitImagePattern.matches(it) || maskedPhonePattern.containsMatchIn(it)
        }.firstNotNullOfOrNull(::shuLiang) ?: 1
    }

    private fun parseStructuredCreatedAt(raw: String, zoneId: ZoneId, clock: Clock): String? {
        val t = raw.trim()
        if (t.matches(Regex("^\\d{10}$"))) t.toLongOrNull()?.takeIf { it > 0L }?.let { return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochSecond(it)) }
        if (t.matches(Regex("^\\d{13}$"))) t.toLongOrNull()?.takeIf { it > 0L }?.let { return DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(it)) }
        return parseCreatedAt(t, zoneId, clock)
    }

    private fun parseCreatedAt(block: String, zoneId: ZoneId, clock: Clock): String? {
        runCatching { return DateTimeFormatter.ISO_INSTANT.format(Instant.parse(block.trim())) }
        fullDatePattern.find(block)?.groupValues?.let { v ->
            return runCatching { DateTimeFormatter.ISO_INSTANT.format(LocalDateTime.of(LocalDate.of(v[1].toInt(), v[2].toInt(), v[3].toInt()), parseTime(v[4], v[5], v[6])).atZone(zoneId).toInstant()) }.getOrNull()
        }
        relativeDatePattern.find(block)?.groupValues?.let { v ->
            return runCatching {
                val today = LocalDate.now(clock.withZone(zoneId))
                DateTimeFormatter.ISO_INSTANT.format(LocalDateTime.of(if (v[1] == "昨天") today.minusDays(1) else today, parseTime(v[2], v[3], v[4])).atZone(zoneId).toInstant())
            }.getOrNull()
        }
        val yearless = monthDayChinesePattern.find(block)?.groupValues ?: shortDateWithTimePattern.find(block)?.groupValues ?: return null
        return runCatching {
            val today = LocalDate.now(clock.withZone(zoneId))
            val cand = LocalDate.of(today.year, yearless[1].toInt(), yearless[2].toInt())
            val date = if (cand.isAfter(today.plusDays(1))) cand.minusYears(1) else cand
            DateTimeFormatter.ISO_INSTANT.format(LocalDateTime.of(date, parseTime(yearless[3], yearless[4], yearless[5])).atZone(zoneId).toInstant())
        }.getOrNull()
    }

    private fun parseTime(h: String, m: String, s: String): LocalTime = if (h.isBlank()) LocalTime.MIDNIGHT else LocalTime.of(h.toInt(), m.toInt(), s.ifBlank { "0" }.toInt())
}
