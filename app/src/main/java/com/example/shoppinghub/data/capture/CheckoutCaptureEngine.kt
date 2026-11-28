package com.example.shoppinghub.data.capture

import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.parseYuanToFenOrNull
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant

data class CapturedCheckoutOrder(
    val platform: ShoppingPlatform,
    val orderNumber: String? = null,
    val transactionId: String? = null,
    val title: String,
    val items: List<OrderItem>,
    val totalAmountFen: Long,
    val status: OrderStatus = OrderStatus.TO_SHIP,
    val createdAt: Instant,
    val shippingAddress: String? = null,
    val carrier: String? = null,
    val trackingNo: String? = null,
    val pickupCode: String? = null,
    val pickupStation: String? = null,
    val dedupeKey: String,
)

private data class PendingCheckoutSnapshot(
    val platform: ShoppingPlatform,
    val title: String,
    val items: List<OrderItem>,
    val amountFen: Long,
    val shippingAddress: String?,
    val capturedAt: Instant,
)

private data class CommittedOrderRecord(
    val platform: ShoppingPlatform,
    val orderNumber: String?,
    val transactionId: String?,
    val amountFen: Long,
    val committedAt: Instant,
)

/**
 * 三段式下单即刻捕获状态机：
 * 1. 确认订单页内存预捕获（不直接入库）
 * 2. 支付成功页或支付扣款通知信号触发即刻入库
 * 3. 电商订单详情页补全真实订单号与物流单号
 */
class CheckoutCaptureEngine(
    private val clock: Clock = Clock.systemUTC(),
) {
    private val lock = Any()
    private val pendingCheckouts = mutableListOf<PendingCheckoutSnapshot>()
    private val recentCommitted = mutableListOf<CommittedOrderRecord>()
    private var lastScreenFingerprint: String? = null
    private var lastScreenAt: Instant = Instant.EPOCH
    private var lastDetailFingerprint: String? = null
    private var lastDetailAt: Instant = Instant.EPOCH

    fun onScreenContent(
        packageName: String?,
        className: String?,
        rawLines: List<String>,
    ): CapturedCheckoutOrder? {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return null
        val ecommercePlatform = PACKAGE_PLATFORM_MAP[pkg]
        val isPaymentPackage = pkg in PAYMENT_PACKAGES
        if (ecommercePlatform == null && !isPaymentPackage) return null

        val lines = normalizeLines(rawLines)
        if (lines.isEmpty()) return null
        val fullText = lines.joinToString("\n")

        // 隐私硬边界：绝不解析微信聊天等非支付界面
        if (pkg == WECHAT_PACKAGE && !isWeChatPaymentSurface(className, fullText)) {
            return null
        }

        val now = clock.instant()
        val fingerprint = sha256Short("$pkg|$fullText")
        synchronized(lock) {
            pruneExpiredLocked(now)
            if (fingerprint == lastScreenFingerprint && Duration.between(lastScreenAt, now).seconds < SCREEN_THROTTLE_SECONDS) {
                return null
            }
            lastScreenFingerprint = fingerprint
            lastScreenAt = now

            if (isPaymentSuccessScreen(fullText)) {
                return handlePaymentSuccessScreenLocked(
                    ecommercePlatform = ecommercePlatform,
                    lines = lines,
                    fullText = fullText,
                    now = now,
                )
            }

            if (ecommercePlatform != null && isCheckoutConfirmationScreen(fullText)) {
                capturePendingCheckoutLocked(ecommercePlatform, lines, now)
                return null
            }

            if (ecommercePlatform != null) {
                return handleOrderDetailScreenLocked(
                    platform = ecommercePlatform,
                    lines = lines,
                    fullText = fullText,
                    now = now,
                )
            }
        }
        return null
    }

    fun onPaymentNotification(
        packageName: String?,
        title: String,
        text: String,
    ): CapturedCheckoutOrder? {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        val combined = listOf(title.trim(), text.trim())
            .filter(String::isNotEmpty)
            .joinToString("\n")
        if (combined.length < 4) return null

        if (!PAYMENT_NOTIFY_POSITIVE.any { combined.contains(it) }) return null
        if (PAYMENT_NOTIFY_NEGATIVE.any { combined.contains(it) }) return null

        val now = clock.instant()
        val amountFen = extractAmountFen(combined)
        val explicitPlatform = PACKAGE_PLATFORM_MAP[pkg] ?: detectPlatformFromText(combined)
        val transactionId = extractTransactionId(combined)
        val orderNumber = extractSingleOrderNumber(combined)

        synchronized(lock) {
            pruneExpiredLocked(now)
            val matched = findMatchingPendingLocked(explicitPlatform, amountFen, now)
            val isDirectEcommerceOrderNotify = pkg in PACKAGE_PLATFORM_MAP &&
                (combined.contains("下单成功") || combined.contains("购买成功") || combined.contains("拼单成功")) &&
                (amountFen != null && amountFen > 0L || extractNotificationGoodsTitle(combined) != null)

            if (matched == null && !isDirectEcommerceOrderNotify) {
                // 没有经过电商确认订单页且非电商自身下单通知时，避免把线下扫码付款误记为网购订单
                return null
            }

            val resolvedPlatform = matched?.platform ?: explicitPlatform ?: return null
            val resolvedAmountFen = amountFen?.takeIf { it > 0L } ?: matched?.amountFen ?: 0L
            val fallbackTitle = extractNotificationGoodsTitle(combined) ?: "${resolvedPlatform.label}新购商品"
            val resolvedTitle = matched?.title ?: fallbackTitle
            val resolvedItems = matched?.items ?: listOf(OrderItem(title = resolvedTitle))

            if (isDuplicateCommitLocked(resolvedPlatform, orderNumber, transactionId, resolvedAmountFen, now)) {
                return null
            }

            matched?.let { pendingCheckouts.remove(it) }
            recordCommittedLocked(resolvedPlatform, orderNumber, transactionId, resolvedAmountFen, now)

            val dedupeSeed = orderNumber ?: transactionId ?: sha256Short("${resolvedPlatform.name}|$resolvedTitle|$resolvedAmountFen|${now.epochSecond / 60}")
            return CapturedCheckoutOrder(
                platform = resolvedPlatform,
                orderNumber = orderNumber,
                transactionId = transactionId,
                title = resolvedTitle,
                items = resolvedItems,
                totalAmountFen = resolvedAmountFen,
                status = OrderStatus.TO_SHIP,
                createdAt = now,
                shippingAddress = matched?.shippingAddress,
                dedupeKey = dedupeSeed,
            )
        }
    }

    internal fun pendingCountForTest(): Int = synchronized(lock) {
        pruneExpiredLocked(clock.instant())
        pendingCheckouts.size
    }

    internal fun clearForTest() = synchronized(lock) {
        pendingCheckouts.clear()
        recentCommitted.clear()
        lastScreenFingerprint = null
        lastScreenAt = Instant.EPOCH
        lastDetailFingerprint = null
        lastDetailAt = Instant.EPOCH
    }

    private fun isWeChatPaymentSurface(className: String?, fullText: String): Boolean {
        val cls = className?.lowercase().orEmpty()
        if (cls.contains("chatting") || cls.contains("sns") || cls.contains("launcherui")) {
            return false
        }
        if (cls.contains("pay") || cls.contains("wallet") || cls.contains("mall")) {
            return true
        }
        val lines = fullText.split('\n')
        val hasStandalonePayHeader = lines.any { line ->
            val trimmed = line.trim()
            trimmed.length <= 12 && (trimmed.contains("支付成功") || trimmed.contains("付款成功"))
        }
        val hasPayFeature = fullText.contains("¥") || fullText.contains("￥") ||
            fullText.contains("收款方") || fullText.contains("商户")
        return hasStandalonePayHeader && hasPayFeature
    }

    private fun isCheckoutConfirmationScreen(fullText: String): Boolean {
        if (CHECKOUT_EXCLUDE_KEYWORDS.any { fullText.contains(it) }) return false
        val hasAction = CHECKOUT_ACTION_KEYWORDS.any { fullText.contains(it) }
        val hasConfirmTitle = fullText.contains("确认订单") || fullText.contains("核对订单") || fullText.contains("提交订单")
        return hasAction && (hasConfirmTitle || extractAmountFen(fullText) != null)
    }

    private fun isPaymentSuccessScreen(fullText: String): Boolean {
        if (PAYMENT_SUCCESS_EXCLUDE_KEYWORDS.any { fullText.contains(it) }) return false
        return PAYMENT_SUCCESS_KEYWORDS.any { fullText.contains(it) }
    }

    private fun capturePendingCheckoutLocked(
        platform: ShoppingPlatform,
        lines: List<String>,
        now: Instant,
    ) {
        val fullText = lines.joinToString("\n")
        val amountFen = extractAmountFen(fullText) ?: return
        if (amountFen <= 0L) return

        val items = extractOrderItems(lines)
        if (items.isEmpty()) return

        val address = extractShippingAddress(lines)
        val title = items.first().title

        // 30 秒内同平台确认页微调（例如切换规格、用券后金额变化）直接覆盖旧候选
        pendingCheckouts.removeAll {
            it.platform == platform && Duration.between(it.capturedAt, now).seconds <= 30
        }
        pendingCheckouts.add(
            0,
            PendingCheckoutSnapshot(
                platform = platform,
                title = title,
                items = items,
                amountFen = amountFen,
                shippingAddress = address,
                capturedAt = now,
            ),
        )
        while (pendingCheckouts.size > MAX_PENDING_SNAPSHOTS) {
            pendingCheckouts.removeAt(pendingCheckouts.lastIndex)
        }
    }

    private fun handlePaymentSuccessScreenLocked(
        ecommercePlatform: ShoppingPlatform?,
        lines: List<String>,
        fullText: String,
        now: Instant,
    ): CapturedCheckoutOrder? {
        val paidFen = extractAmountFen(fullText)
        val transactionId = extractTransactionId(fullText)
        val orderNumber = extractSingleOrderNumber(fullText)
        val inferredPlatform = ecommercePlatform ?: detectPlatformFromText(fullText)
        val matched = findMatchingPendingLocked(inferredPlatform, paidFen, now)

        val resolvedPlatform = matched?.platform ?: inferredPlatform ?: return null
        val resolvedAmountFen = paidFen?.takeIf { it > 0L } ?: matched?.amountFen ?: 0L
        if (resolvedAmountFen <= 0L && matched == null) return null

        val extractedItems = if (matched == null && ecommercePlatform != null) extractOrderItems(lines) else emptyList()
        val resolvedTitle = matched?.title
            ?: extractedItems.firstOrNull()?.title
            ?: "${resolvedPlatform.label}新购商品"
        val resolvedItems = matched?.items
            ?: extractedItems.ifEmpty { listOf(OrderItem(title = resolvedTitle)) }
        val resolvedAddress = matched?.shippingAddress ?: extractShippingAddress(lines)

        if (isDuplicateCommitLocked(resolvedPlatform, orderNumber, transactionId, resolvedAmountFen, now)) {
            return null
        }

        matched?.let { pendingCheckouts.remove(it) }
        recordCommittedLocked(resolvedPlatform, orderNumber, transactionId, resolvedAmountFen, now)

        val parcel = ParcelMessageParser.parse(fullText)
        val dedupeSeed = orderNumber
            ?: transactionId
            ?: sha256Short("${resolvedPlatform.name}|$resolvedTitle|$resolvedAmountFen|${now.epochSecond / 60}")

        return CapturedCheckoutOrder(
            platform = resolvedPlatform,
            orderNumber = orderNumber,
            transactionId = transactionId,
            title = resolvedTitle,
            items = resolvedItems,
            totalAmountFen = resolvedAmountFen,
            status = OrderStatus.TO_SHIP,
            createdAt = now,
            shippingAddress = resolvedAddress,
            carrier = parcel?.carrier,
            trackingNo = parcel?.trackingNo?.takeIf { it.isNotBlank() },
            pickupCode = parcel?.pickupCode,
            pickupStation = parcel?.pickupStation,
            dedupeKey = dedupeSeed,
        )
    }

    private fun handleOrderDetailScreenLocked(
        platform: ShoppingPlatform,
        lines: List<String>,
        fullText: String,
        now: Instant,
    ): CapturedCheckoutOrder? {
        val orderNumber = extractSingleOrderNumber(fullText) ?: return null
        val status = detectDetailStatus(fullText) ?: return null
        // 仅自动导入已付款/已发货/已签收/售后中订单，忽略“待付款”锁单
        if (status == OrderStatus.TO_PAY) return null

        val detailFp = sha256Short("${platform.name}|$orderNumber|${status.name}|$fullText")
        if (detailFp == lastDetailFingerprint && Duration.between(lastDetailAt, now).seconds < DETAIL_THROTTLE_SECONDS) {
            return null
        }

        val items = extractOrderItems(lines)
        val amountFen = extractAmountFen(fullText) ?: 0L
        val parcel = ParcelMessageParser.parse(fullText)
        if (items.isEmpty() && amountFen <= 0L && parcel?.trackingNo.isNullOrBlank()) {
            return null
        }

        lastDetailFingerprint = detailFp
        lastDetailAt = now
        val resolvedTitle = items.firstOrNull()?.title ?: "${platform.label}订单 $orderNumber"
        val resolvedItems = items.ifEmpty { listOf(OrderItem(title = resolvedTitle)) }
        val resolvedAddress = extractShippingAddress(lines)

        recordCommittedLocked(platform, orderNumber, null, amountFen, now)

        return CapturedCheckoutOrder(
            platform = platform,
            orderNumber = orderNumber,
            transactionId = null,
            title = resolvedTitle,
            items = resolvedItems,
            totalAmountFen = amountFen,
            status = status,
            createdAt = now,
            shippingAddress = resolvedAddress,
            carrier = parcel?.carrier,
            trackingNo = parcel?.trackingNo?.takeIf { it.isNotBlank() },
            pickupCode = parcel?.pickupCode,
            pickupStation = parcel?.pickupStation,
            dedupeKey = orderNumber,
        )
    }

    private fun findMatchingPendingLocked(
        platform: ShoppingPlatform?,
        paidFen: Long?,
        now: Instant,
    ): PendingCheckoutSnapshot? {
        val candidates = pendingCheckouts.filter { snapshot ->
            val ageMinutes = Duration.between(snapshot.capturedAt, now).toMinutes()
            ageMinutes in 0..PENDING_TTL_MINUTES && (platform == null || snapshot.platform == platform)
        }
        if (candidates.isEmpty()) return null

        if (paidFen != null && paidFen > 0L) {
            candidates.firstOrNull { it.amountFen == paidFen }?.let { return it }
            // 允许支付渠道红包/随机立减导致的轻微实付差异（实付略低于或等于确认页，差额 <= 20% 且 <= 50 元）
            candidates.firstOrNull { snapshot ->
                val diff = snapshot.amountFen - paidFen
                diff in 1..5_000L && diff * 5 <= snapshot.amountFen
            }?.let { return it }
        }

        // 若未识别到金额，但 3 分钟内同平台或全盘仅有唯一待支付候选，则匹配
        val fresh = candidates.filter { Duration.between(it.capturedAt, now).toMinutes() <= 3 }
        return if (paidFen == null && fresh.size == 1) fresh.single() else null
    }

    private fun isDuplicateCommitLocked(
        platform: ShoppingPlatform,
        orderNumber: String?,
        transactionId: String?,
        amountFen: Long,
        now: Instant,
    ): Boolean = recentCommitted.any { prev ->
        if (!orderNumber.isNullOrBlank() && prev.orderNumber.equals(orderNumber, ignoreCase = true)) {
            return@any true
        }
        if (!transactionId.isNullOrBlank() && prev.transactionId.equals(transactionId, ignoreCase = true)) {
            return@any true
        }
        prev.platform == platform &&
            amountFen > 0L &&
            prev.amountFen == amountFen &&
            Duration.between(prev.committedAt, now).seconds in 0..COMMIT_DEDUPE_SECONDS
    }

    private fun recordCommittedLocked(
        platform: ShoppingPlatform,
        orderNumber: String?,
        transactionId: String?,
        amountFen: Long,
        now: Instant,
    ) {
        recentCommitted.add(
            0,
            CommittedOrderRecord(
                platform = platform,
                orderNumber = orderNumber,
                transactionId = transactionId,
                amountFen = amountFen,
                committedAt = now,
            ),
        )
        while (recentCommitted.size > MAX_COMMITTED_RECORDS) {
            recentCommitted.removeAt(recentCommitted.lastIndex)
        }
    }

    private fun pruneExpiredLocked(now: Instant) {
        pendingCheckouts.removeAll { Duration.between(it.capturedAt, now).toMinutes() > PENDING_TTL_MINUTES }
        recentCommitted.removeAll { Duration.between(it.committedAt, now).toMinutes() > COMMITTED_TTL_MINUTES }
    }

    private fun normalizeLines(rawLines: List<String>): List<String> {
        val result = ArrayList<String>(rawLines.size.coerceAtMost(120))
        val seen = HashSet<String>()
        for (raw in rawLines) {
            raw.split('\n', '\r').forEach { segment ->
                val cleaned = segment.replace(WHITESPACE_REGEX, " ").trim()
                if (cleaned.isNotEmpty() && cleaned.length <= 160 && seen.add(cleaned)) {
                    result.add(cleaned)
                }
            }
            if (result.size >= 120) break
        }
        return result
    }

    private fun extractAmountFen(text: String): Long? {
        for (pattern in AMOUNT_PATTERNS) {
            val match = pattern.find(text) ?: continue
            val rawNum = match.groupValues.getOrNull(1).orEmpty()
            val fen = parseYuanToFenOrNull(rawNum)
            if (fen != null && fen > 0L) return fen
        }
        val fallbackPrices = CURRENCY_PRICE_PATTERN.findAll(text)
            .mapNotNull { parseYuanToFenOrNull(it.groupValues[1]) }
            .filter { it in 10L..100_000_000L }
            .toList()
        if (fallbackPrices.isNotEmpty()) return fallbackPrices.maxOrNull()

        val yuanPrices = YUAN_UNIT_PRICE_PATTERN.findAll(text)
            .mapNotNull { parseYuanToFenOrNull(it.groupValues[1]) }
            .filter { it in 10L..100_000_000L }
            .toList()
        return yuanPrices.maxOrNull()
    }

    private fun extractTransactionId(text: String): String? =
        TRANSACTION_ID_PATTERN.find(text)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.length >= 8 }

    private fun extractSingleOrderNumber(text: String): String? {
        val ids = ORDER_ID_PATTERN.findAll(text)
            .mapNotNull { it.groupValues.getOrNull(1)?.trim() }
            .filter { it.length >= 8 && it.any(Char::isDigit) }
            .distinct()
            .toList()
        return if (ids.size == 1) ids.single() else null
    }

    private fun detectPlatformFromText(text: String): ShoppingPlatform? = when {
        text.contains("拼多多") || text.contains("多多支付") -> ShoppingPlatform.PDD
        text.contains("天猫") -> ShoppingPlatform.TMALL
        text.contains("淘宝") -> ShoppingPlatform.TAOBAO
        text.contains("京东") -> ShoppingPlatform.JD
        text.contains("抖音") -> ShoppingPlatform.DOUYIN
        else -> null
    }

    private fun detectDetailStatus(text: String): OrderStatus? = when {
        listOf("等待买家付款", "等待付款", "待付款", "去付款").any { text.contains(it) } -> OrderStatus.TO_PAY
        listOf("已退款", "退款成功", "退货完成", "退款完成").any { text.contains(it) } -> OrderStatus.REFUNDED
        listOf("退款中", "售后中", "退货中", "换货中", "退货退款", "仅退款").any { text.contains(it) } -> OrderStatus.AFTER_SALE
        listOf("交易关闭", "已取消", "订单已取消").any { text.contains(it) } -> OrderStatus.CANCELED
        listOf("已签收", "交易成功", "交易完成", "已完成", "待评价").any { text.contains(it) } -> OrderStatus.DELIVERED
        listOf("运输中", "派送中", "正在派送", "已发货", "卖家已发货", "待收货", "待取件").any { text.contains(it) } -> OrderStatus.SHIPPING
        listOf("待发货", "等待卖家发货", "买家已付款", "支付成功", "拼单成功", "待成团", "待分享").any { text.contains(it) } -> OrderStatus.TO_SHIP
        else -> null
    }

    private fun extractOrderItems(lines: List<String>): List<OrderItem> {
        val candidates = mutableListOf<OrderItem>()
        for (i in lines.indices) {
            val line = lines[i]
            if (!isLikelyProductTitle(line)) continue

            var variant: String? = null
            var quantity = 1
            for (lookAhead in (i + 1)..minOf(lines.lastIndex, i + 4)) {
                val next = lines[lookAhead]
                if (quantity == 1) {
                    QUANTITY_PATTERN.find(next)?.let { m ->
                        val parsed = (1..3).firstNotNullOfOrNull { idx ->
                            m.groupValues.getOrNull(idx)?.toIntOrNull()
                        }
                        if (parsed != null && parsed in 1..999) quantity = parsed
                    }
                }
                if (variant == null && isLikelyVariantLine(next)) {
                    variant = next
                        .removePrefix("规格：").removePrefix("规格:")
                        .removePrefix("颜色分类：").removePrefix("颜色分类:")
                        .removePrefix("已选：").removePrefix("已选:")
                        .trim()
                        .takeIf { it.isNotEmpty() }
                }
            }
            candidates.add(OrderItem(title = line.take(64), variant = variant, quantity = quantity))
            if (candidates.size >= 5) break
        }
        return candidates.distinctBy { it.title }
    }

    private fun isLikelyProductTitle(line: String): Boolean {
        if (line.length < 5 || line.length > 90) return false
        if (!CJK_PATTERN.containsMatchIn(line)) return false
        if (PHONE_PATTERN.containsMatchIn(line)) return false
        if (PURE_PRICE_LINE.matches(line) || PURE_QUANTITY_LINE.matches(line)) return false
        if (line.startsWith("¥") || line.startsWith("￥")) return false
        if (TITLE_NOISE_PREFIXES.any { line.startsWith(it) }) return false
        if (TITLE_NOISE_SUFFIXES.any { line.endsWith(it) }) return false
        if (TITLE_NOISE_KEYWORDS.any { line.contains(it) }) return false
        if (isLikelyAddressLine(line) || isLikelyVariantLine(line)) return false
        return true
    }

    private fun isLikelyVariantLine(line: String): Boolean {
        if (line.length < 2 || line.length > 48) return false
        if (PURE_PRICE_LINE.matches(line) || PURE_QUANTITY_LINE.matches(line)) return false
        if (line.startsWith("规格") || line.startsWith("颜色") || line.startsWith("尺码") || line.startsWith("已选")) {
            return true
        }
        return line.contains(";") || line.contains("；")
    }

    private fun extractShippingAddress(lines: List<String>): String? {
        for (line in lines) {
            val cleaned = line
                .removePrefix("收货地址：").removePrefix("收货地址:")
                .removePrefix("配送至：").removePrefix("配送至:")
                .trim()
            if (isLikelyAddressLine(cleaned)) return cleaned.take(96)
        }
        return null
    }

    private fun isLikelyAddressLine(line: String): Boolean {
        if (line.length < 8 || line.length > 100) return false
        val hasRegionToken = ADDRESS_TOKENS.count { line.contains(it) } >= 2
        val hasExplicitPrefix = line.startsWith("收货地址") || line.startsWith("配送至")
        return hasRegionToken || (hasExplicitPrefix && line.length >= 8)
    }

    private fun extractNotificationGoodsTitle(text: String): String? {
        val bracket = BRACKET_GOODS_PATTERN.find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!bracket.isNullOrBlank() && bracket.length >= 2 && !TITLE_NOISE_KEYWORDS.any { bracket.contains(it) }) {
            return bracket.take(50)
        }
        val quoted = QUOTED_GOODS_PATTERN.find(text)?.groupValues?.getOrNull(1)?.trim()
        return quoted?.takeIf { it.length >= 2 }?.take(50)
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val WECHAT_PACKAGE = "com.tencent.mm"
        private const val PENDING_TTL_MINUTES = 5L
        private const val COMMITTED_TTL_MINUTES = 10L
        private const val SCREEN_THROTTLE_SECONDS = 2L
        private const val DETAIL_THROTTLE_SECONDS = 15L
        private const val COMMIT_DEDUPE_SECONDS = 90L
        private const val MAX_PENDING_SNAPSHOTS = 6
        private const val MAX_COMMITTED_RECORDS = 16

        private val PACKAGE_PLATFORM_MAP = mapOf(
            "com.taobao.taobao" to ShoppingPlatform.TAOBAO,
            "com.tmall.wireless" to ShoppingPlatform.TMALL,
            "com.jingdong.app.mall" to ShoppingPlatform.JD,
            "com.jd.jrapp" to ShoppingPlatform.JD,
            "com.xunmeng.pinduoduo" to ShoppingPlatform.PDD,
            "com.ss.android.ugc.aweme" to ShoppingPlatform.DOUYIN,
            "com.ss.android.ugc.aweme.lite" to ShoppingPlatform.DOUYIN,
        )

        private val PAYMENT_PACKAGES = setOf(
            WECHAT_PACKAGE,
            "com.eg.android.AlipayGphone",
            "com.unionpay",
        )

        private val CHECKOUT_ACTION_KEYWORDS = listOf(
            "确认订单", "提交订单", "立即支付", "去支付", "免密支付", "立即付款", "极速支付",
        )
        private val CHECKOUT_EXCLUDE_KEYWORDS = listOf(
            "全部订单", "我的订单", "购物车", "待评价", "交易关闭", "支付失败",
        )
        private val PAYMENT_SUCCESS_KEYWORDS = listOf(
            "支付成功", "付款成功", "下单成功", "购买成功", "拼单成功", "买家已付款", "等待卖家发货",
        )
        private val PAYMENT_SUCCESS_EXCLUDE_KEYWORDS = listOf(
            "支付失败", "取消支付", "等待买家付款", "待付款", "去付款", "账单详情", "交易记录", "我的订单", "全部订单",
        )
        private val PAYMENT_NOTIFY_POSITIVE = listOf(
            "支付成功", "付款成功", "成功付款", "成功支付", "扣款", "消费", "下单成功", "购买成功", "拼单成功",
        )
        private val PAYMENT_NOTIFY_NEGATIVE = listOf(
            "验证码", "退款", "失败", "撤销", "红包", "转账",
        )

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val CJK_PATTERN = Regex("[\\u4e00-\\u9fff]")
        private val PHONE_PATTERN = Regex("1[3-9]\\d\\*{4}\\d{4}|(?<!\\d)1[3-9]\\d{9}(?!\\d)")
        private val AMOUNT_NUMBER = "((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)"
        private val AMOUNT_PATTERNS = listOf(
            Regex("(?:实付款|实付金额|付款金额|合计|应付|共计|需付款|总计|支付金额|订单金额|成功付款|成功支付)\\s*[:：]?\\s*[¥￥]?\\s*$AMOUNT_NUMBER\\s*元?"),
        )
        private val CURRENCY_PRICE_PATTERN = Regex("[¥￥]\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)")
        private val YUAN_UNIT_PRICE_PATTERN = Regex("((?:\\d{1,3}(?:,\\d{3})+|\\d+)\\.\\d{1,2})\\s*元")
        private val ORDER_ID_PATTERN = Regex("(?:订单编号|订单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{8,36})")
        private val TRANSACTION_ID_PATTERN = Regex("(?:交易单号|支付单号|商户单号|流水号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,40})")
        private val QUANTITY_PATTERN = Regex("(?:^|\\s)(?:[x×X*]\\s*(\\d{1,3})|数量\\s*[:：]?\\s*(\\d{1,3})|共\\s*(\\d{1,3})\\s*件)")
        private val PURE_PRICE_LINE = Regex("^[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?\\s*元?$")
        private val PURE_QUANTITY_LINE = Regex("^(?:[x×X*]\\s*\\d+|共\\s*\\d+\\s*件(?:商品)?|数量\\s*[:：]?\\s*\\d+)$")
        private val ADDRESS_TOKENS = listOf("省", "市", "区", "县", "街道", "路", "镇", "号", "栋", "单元", "室")
        private val BRACKET_GOODS_PATTERN = Regex("[「【\\[《]([^」】\\]》]{2,40})[」】\\]》]")
        private val QUOTED_GOODS_PATTERN = Regex("(?:购买的|您购买的|商品)\\s*[:：]?\\s*[「【\"']?([^，。,！!\\n]{2,36})")

        private val TITLE_NOISE_PREFIXES = listOf(
            "确认订单", "提交订单", "订单编号", "订单号", "订单状态", "实付款", "合计", "应付",
            "共", "配送", "运费", "优惠", "支付方式", "微信支付", "支付宝", "收货人", "收货地址",
            "买家留言", "订单备注", "发票", "客服", "联系卖家", "店铺",
        )
        private val TITLE_NOISE_SUFFIXES = listOf("旗舰店", "专卖店", "自营店", "官方店", "小店")
        private val TITLE_NOISE_KEYWORDS = listOf(
            "立即支付", "去支付", "提交订单", "确认订单", "免密支付", "极速支付", "支付成功", "付款成功",
            "拼单成功", "运费险", "优惠券", "立减", "满减", "包邮", "7天无理由", "极速退款",
            "先用后付", "支付宝", "微信支付", "京东支付", "多多支付", "抖音支付", "花呗", "白条",
            "查看订单", "返回首页", "再来一单", "修改地址", "默认地址", "公司", "家", "学校",
            "平台优惠", "商品总价", "实付金额", "付款方式", "创建时间", "付款时间", "成交时间",
            "店铺优惠", "订单详情", "申请售后", "查看物流", "延长收货",
        )

        @Volatile
        private var instance: CheckoutCaptureEngine? = null

        fun getInstance(): CheckoutCaptureEngine =
            instance ?: synchronized(this) {
                instance ?: CheckoutCaptureEngine().also { instance = it }
            }
    }
}
