package com.example.shoppinghub.data.capture

import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.parseYuanToFenOrNull
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

data class ScreenBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerY: Int get() = (top + bottom) / 2

    fun isValid(): Boolean = width > 0 && height > 0
}

data class CapturedScreenNode(
    val text: String,
    val bounds: ScreenBounds? = null,
    val className: String? = null,
    val isImage: Boolean = false,
)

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
    val events: List<ShipmentEvent> = emptyList(),
    val imageUrl: String? = null,
    val productImageBounds: ScreenBounds? = null,
    val confidence: Int = 100,
    val dedupeKey: String,
)

private data class NormalizedTextNode(
    val text: String,
    val bounds: ScreenBounds? = null,
)

private data class ExtractedItemsResult(
    val items: List<OrderItem>,
    val primaryImageBounds: ScreenBounds?,
    val confidence: Int,
)

private data class PendingCheckoutSnapshot(
    val platform: ShoppingPlatform,
    val title: String,
    val items: List<OrderItem>,
    val amountFen: Long,
    val shippingAddress: String?,
    val imageBounds: ScreenBounds? = null,
    val localThumbPath: String? = null,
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
        val nodes = rawLines.map { CapturedScreenNode(text = it) }
        return onScreenNodes(
            packageName = packageName,
            className = className,
            nodes = nodes,
        )
    }

    fun onScreenNodes(
        packageName: String?,
        className: String?,
        nodes: List<CapturedScreenNode>,
        screenWidth: Int = 0,
        screenHeight: Int = 0,
    ): CapturedCheckoutOrder? {
        val pkg = packageName?.trim()?.lowercase().orEmpty()
        if (pkg.isEmpty()) return null
        val ecommercePlatform = PACKAGE_PLATFORM_MAP[pkg]
        val isPaymentPackage = pkg in PAYMENT_PACKAGES
        if (ecommercePlatform == null && !isPaymentPackage) return null

        val (textNodes, imageNodes) = normalizeAndFilterNodes(nodes, screenHeight)
        if (textNodes.isEmpty()) return null
        val lines = textNodes.map { it.text }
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
                    textNodes = textNodes,
                    imageNodes = imageNodes,
                    lines = lines,
                    fullText = fullText,
                    now = now,
                )
            }

            if (ecommercePlatform != null && isCheckoutConfirmationScreen(fullText)) {
                capturePendingCheckoutLocked(ecommercePlatform, textNodes, imageNodes, lines, now)
                return null
            }

            if (ecommercePlatform != null) {
                return handleOrderDetailScreenLocked(
                    platform = ecommercePlatform,
                    textNodes = textNodes,
                    imageNodes = imageNodes,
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
                productImageBounds = matched?.imageBounds,
                confidence = if (matched != null) 95 else 75,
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
        textNodes: List<NormalizedTextNode>,
        imageNodes: List<ScreenBounds>,
        lines: List<String>,
        now: Instant,
    ) {
        val fullText = lines.joinToString("\n")
        val amountFen = extractAmountFen(fullText) ?: return
        if (amountFen <= 0L) return

        val extracted = extractOrderItems(textNodes, imageNodes)
        if (extracted.items.isEmpty()) return

        val address = extractShippingAddress(lines)
        val title = extracted.items.first().title

        // 30 秒内同平台确认页微调（例如切换规格、用券后金额变化）直接覆盖旧候选
        pendingCheckouts.removeAll {
            it.platform == platform && Duration.between(it.capturedAt, now).seconds <= 30
        }
        pendingCheckouts.add(
            0,
            PendingCheckoutSnapshot(
                platform = platform,
                title = title,
                items = extracted.items,
                amountFen = amountFen,
                shippingAddress = address,
                imageBounds = extracted.primaryImageBounds,
                capturedAt = now,
            ),
        )
        while (pendingCheckouts.size > MAX_PENDING_SNAPSHOTS) {
            pendingCheckouts.removeAt(pendingCheckouts.lastIndex)
        }
    }

    private fun handlePaymentSuccessScreenLocked(
        ecommercePlatform: ShoppingPlatform?,
        textNodes: List<NormalizedTextNode>,
        imageNodes: List<ScreenBounds>,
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

        val extracted = if (matched == null && ecommercePlatform != null) {
            extractOrderItems(textNodes, imageNodes)
        } else {
            null
        }
        val extractedItems = extracted?.items.orEmpty()
        val resolvedTitle = matched?.title
            ?: extractedItems.firstOrNull()?.title
            ?: "${resolvedPlatform.label}新购商品"
        val resolvedItems = matched?.items
            ?: extractedItems.ifEmpty { listOf(OrderItem(title = resolvedTitle)) }
        val resolvedAddress = matched?.shippingAddress ?: extractShippingAddress(lines)
        val resolvedBounds = matched?.imageBounds ?: extracted?.primaryImageBounds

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
            productImageBounds = resolvedBounds,
            confidence = if (matched != null || extractedItems.isNotEmpty()) 95 else 70,
            dedupeKey = dedupeSeed,
        )
    }

    private fun handleOrderDetailScreenLocked(
        platform: ShoppingPlatform,
        textNodes: List<NormalizedTextNode>,
        imageNodes: List<ScreenBounds>,
        lines: List<String>,
        fullText: String,
        now: Instant,
    ): CapturedCheckoutOrder? {
        val orderNumber = extractSingleOrderNumber(fullText) ?: return null
        val status = detectDetailStatus(fullText) ?: return null
        // 仅自动导入已付款/已发货/已签收/售后中订单，忽略“待付款”锁单
        if (status == OrderStatus.TO_PAY) return null

        val anchorCount = DETAIL_ANCHOR_KEYWORDS.count { fullText.contains(it) }
        if (anchorCount < 2) return null

        val detailFp = sha256Short("${platform.name}|$orderNumber|${status.name}|$fullText")
        if (detailFp == lastDetailFingerprint && Duration.between(lastDetailAt, now).seconds < DETAIL_THROTTLE_SECONDS) {
            return null
        }

        val extracted = extractOrderItems(textNodes, imageNodes)
        val items = extracted.items
        val amountFen = extractAmountFen(fullText, lines) ?: 0L
        val parcel = ParcelMessageParser.parse(fullText)
        val logisticsEvents = extractLogisticsEvents(lines, now)
        val resolvedAddress = extractShippingAddress(lines)
        val hasLogisticsSignal = !parcel?.trackingNo.isNullOrBlank() ||
            logisticsEvents.isNotEmpty() ||
            !resolvedAddress.isNullOrBlank()
        if (items.isEmpty() && amountFen <= 0L && !hasLogisticsSignal) {
            return null
        }

        lastDetailFingerprint = detailFp
        lastDetailAt = now
        val resolvedTitle = items.firstOrNull()?.title ?: "${platform.label}订单 $orderNumber"
        val resolvedItems = items.ifEmpty { listOf(OrderItem(title = resolvedTitle)) }
        val resolvedCarrier = parcel?.carrier ?: logisticsEvents.firstNotNullOfOrNull { ev ->
            ExpressCarrierDetector.detect(ev.description, parcel?.trackingNo.orEmpty())?.displayName
        }
        val confidence = if (items.isNotEmpty()) extracted.confidence else 60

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
            carrier = resolvedCarrier,
            trackingNo = parcel?.trackingNo?.takeIf { it.isNotBlank() },
            pickupCode = parcel?.pickupCode,
            pickupStation = parcel?.pickupStation,
            events = logisticsEvents,
            productImageBounds = extracted.primaryImageBounds,
            confidence = confidence,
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

    private fun normalizeAndFilterNodes(
        nodes: List<CapturedScreenNode>,
        screenHeight: Int,
    ): Pair<List<NormalizedTextNode>, List<ScreenBounds>> {
        val textNodes = ArrayList<NormalizedTextNode>(nodes.size.coerceAtMost(120))
        val imageNodes = ArrayList<ScreenBounds>(24)
        val seenTexts = HashSet<String>()
        val topStatusBarCutoff = if (screenHeight > 0) (screenHeight * 0.06f).toInt() else 0
        var recommendCutoffTop: Int? = null
        var hitRecommendMarker = false

        for (node in nodes) {
            val bounds = node.bounds
            if (bounds != null && topStatusBarCutoff > 0 && bounds.bottom in 1..topStatusBarCutoff) {
                continue
            }
            if (hitRecommendMarker) {
                if (recommendCutoffTop == null || bounds == null || bounds.top >= recommendCutoffTop) {
                    continue
                }
            }

            if (node.isImage) {
                if (bounds != null && isLikelyThumbnailBounds(bounds)) {
                    imageNodes.add(bounds)
                }
                continue
            }

            val segments = node.text.split('\n', '\r')
            for (segment in segments) {
                val cleaned = segment.replace(WHITESPACE_REGEX, " ").trim()
                if (cleaned.isEmpty() || cleaned.length > 160) continue

                if (RECOMMENDATION_SECTION_MARKERS.any { cleaned == it || (cleaned.length <= 16 && cleaned.contains(it)) }) {
                    hitRecommendMarker = true
                    if (bounds != null && bounds.isValid()) {
                        recommendCutoffTop = bounds.top
                    }
                    break
                }

                if (seenTexts.add(cleaned)) {
                    textNodes.add(NormalizedTextNode(text = cleaned, bounds = bounds))
                }
                if (textNodes.size >= 120) break
            }
            if (textNodes.size >= 120) break
        }

        val finalImages = if (recommendCutoffTop != null) {
            imageNodes.filter { it.bottom <= recommendCutoffTop + 16 }
        } else {
            imageNodes
        }
        return textNodes to finalImages
    }

    private fun isLikelyThumbnailBounds(bounds: ScreenBounds): Boolean {
        if (!bounds.isValid()) return false
        if (bounds.width !in 72..520 || bounds.height !in 72..520) return false
        val ratio = bounds.width.toFloat() / bounds.height.toFloat()
        return ratio in 0.65f..1.55f
    }

    private fun extractAmountFen(text: String, lines: List<String> = emptyList()): Long? {
        val mergedLinesText = if (lines.isNotEmpty()) mergeSplitPriceLines(lines) else text
        val searchTexts = if (mergedLinesText != text) listOf(mergedLinesText, text) else listOf(text)
        for (candidateText in searchTexts) {
            for (pattern in AMOUNT_PATTERNS) {
                val match = pattern.find(candidateText) ?: continue
                val rawNum = match.groupValues.getOrNull(1).orEmpty()
                val fen = parseYuanToFenOrNull(rawNum)
                if (fen != null && fen > 0L) return fen
            }
        }
        val unlabeledPrices = (
            CURRENCY_PRICE_PATTERN.findAll(mergedLinesText).map { it.groupValues[1] } +
                YUAN_UNIT_PRICE_PATTERN.findAll(mergedLinesText).map { it.groupValues[1] }
            )
            .mapNotNull(::parseYuanToFenOrNull)
            .filter { it in 10L..100_000_000L }
            .distinct()
            .toList()
        return unlabeledPrices.singleOrNull()
    }

    /** 把电商详情页因大字体/小数点拆成多节点的金额行（如 "实付:" + "¥58" + ".81"）还原为单行 */
    private fun mergeSplitPriceLines(lines: List<String>): String {
        val out = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val cur = lines[i].trim()
            if (SPLIT_PRICE_PREFIX_LINE.matches(cur) && i + 1 < lines.size) {
                val next1 = lines[i + 1].trim()
                val next2 = lines.getOrNull(i + 2)?.trim().orEmpty()
                if (SPLIT_PRICE_BODY_LINE.matches(next1)) {
                    if (SPLIT_PRICE_FRACTION_LINE.matches(next2)) {
                        out.add("$cur $next1$next2")
                        i += 3
                        continue
                    }
                    out.add("$cur $next1")
                    i += 2
                    continue
                }
            } else if (SPLIT_PRICE_BODY_LINE.matches(cur) && i + 1 < lines.size) {
                val next1 = lines[i + 1].trim()
                if (SPLIT_PRICE_FRACTION_LINE.matches(next1)) {
                    out.add("$cur$next1")
                    i += 2
                    continue
                }
            }
            out.add(cur)
            i++
        }
        return out.joinToString("\n")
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
        ParcelMessageParser.isProxyPickupDelivered(text) || text.contains("待签收") -> OrderStatus.PENDING_PICKUP
        listOf("已签收", "交易成功", "交易完成", "已完成", "待评价").any { text.contains(it) } -> OrderStatus.DELIVERED
        listOf("运输中", "派送中", "正在派送", "已发货", "卖家已发货", "待收货", "待取件").any { text.contains(it) } -> OrderStatus.SHIPPING
        listOf("待发货", "等待卖家发货", "买家已付款", "支付成功", "拼单成功", "待成团", "待分享").any { text.contains(it) } -> OrderStatus.TO_SHIP
        else -> null
    }

    private fun extractOrderItems(
        textNodes: List<NormalizedTextNode>,
        imageNodes: List<ScreenBounds>,
    ): ExtractedItemsResult {
        data class ScoredCandidate(
            val index: Int,
            val item: OrderItem,
            val score: Int,
            val hasIndependentAnchor: Boolean,
            val matchedImageBounds: ScreenBounds?,
        )

        val hasScreenStructure = textNodes.any {
            CURRENCY_PRICE_PATTERN.containsMatchIn(it.text) ||
                YUAN_UNIT_PRICE_PATTERN.containsMatchIn(it.text) ||
                QUANTITY_PATTERN.containsMatchIn(it.text) ||
                isLikelyVariantLine(it.text)
        } || imageNodes.isNotEmpty()

        val candidates = mutableListOf<ScoredCandidate>()
        for (i in textNodes.indices) {
            val node = textNodes[i]
            val line = stripLeadingProductBadges(node.text)
            if (!isLikelyProductTitle(line)) continue

            var variant: String? = null
            var quantity = 1
            var hasPriceNear = false
            var hasQuantityNear = false
            var hasVariantNear = false

            for (lookAhead in (i + 1)..minOf(textNodes.lastIndex, i + 5)) {
                val next = textNodes[lookAhead].text
                if (!hasPriceNear && (CURRENCY_PRICE_PATTERN.containsMatchIn(next) || YUAN_UNIT_PRICE_PATTERN.containsMatchIn(next))) {
                    hasPriceNear = true
                }
                if (lookAhead <= i + 4) {
                    if (quantity == 1) {
                        QUANTITY_PATTERN.find(next)?.let { m ->
                            val parsed = (1..3).firstNotNullOfOrNull { idx ->
                                m.groupValues.getOrNull(idx)?.toIntOrNull()
                            }
                            if (parsed != null && parsed in 1..999) {
                                quantity = parsed
                                hasQuantityNear = true
                            }
                        }
                    } else if (QUANTITY_PATTERN.containsMatchIn(next)) {
                        hasQuantityNear = true
                    }
                    if (variant == null && isLikelyVariantLine(next, nearTitle = lookAhead <= i + 3)) {
                        variant = next
                            .removePrefix("规格：").removePrefix("规格:")
                            .removePrefix("颜色分类：").removePrefix("颜色分类:")
                            .removePrefix("已选：").removePrefix("已选:")
                            .trim()
                            .takeIf { it.isNotEmpty() }
                        if (variant != null) hasVariantNear = true
                    }
                }
            }

            val matchedImage = findBestProductImageBounds(node.bounds, imageNodes)
            var score = 0
            if (hasPriceNear) score += 35
            if (hasQuantityNear) score += 25
            if (hasVariantNear) score += 25
            if (matchedImage != null) score += 30
            if (line.length in 8..55) score += 10
            if (COLLOQUIAL_MARKETING_PATTERN.containsMatchIn(line)) score -= 40

            if (hasScreenStructure && score < 20) continue
            if (!hasScreenStructure && score < 0) continue

            candidates.add(
                ScoredCandidate(
                    index = i,
                    item = OrderItem(title = line.take(64), variant = variant, quantity = quantity),
                    score = score,
                    hasIndependentAnchor = hasPriceNear || hasQuantityNear,
                    matchedImageBounds = matchedImage,
                ),
            )
        }

        if (candidates.isEmpty()) {
            return ExtractedItemsResult(emptyList(), null, 0)
        }

        val best = candidates.maxByOrNull { it.score }!!
        val selected = mutableListOf(best)

        // 仅当页面存在多组“独立价格/数量锚点”的强商品候选时，才收入多条商品，防止把同区块多句文案误拆成多件商品
        val strongMulti = candidates
            .filter { it.score >= 30 && it.hasIndependentAnchor }
            .distinctBy { it.item.title }
        if (strongMulti.size > 1) {
            selected.clear()
            var lastAcceptedIndex = -10
            for (cand in strongMulti) {
                if (cand.index - lastAcceptedIndex >= 3) {
                    selected.add(cand)
                    lastAcceptedIndex = cand.index
                }
                if (selected.size >= 5) break
            }
        }

        val finalItems = selected.map { it.item }.distinctBy { it.title }
        val primaryBounds = selected.firstOrNull { it.matchedImageBounds != null }?.matchedImageBounds
        val confidence = best.score.coerceIn(40, 100)
        return ExtractedItemsResult(finalItems, primaryBounds, confidence)
    }

    private fun findBestProductImageBounds(
        titleBounds: ScreenBounds?,
        imageNodes: List<ScreenBounds>,
    ): ScreenBounds? {
        if (titleBounds == null || !titleBounds.isValid() || imageNodes.isEmpty()) return null
        return imageNodes
            .filter { img ->
                val toLeft = img.right <= titleBounds.left + 40 || img.left < titleBounds.left
                val verticalDist = abs(img.centerY - titleBounds.centerY)
                toLeft && verticalDist <= maxOf(img.height, titleBounds.height) + 80
            }
            .minByOrNull { abs(it.centerY - titleBounds.centerY) }
    }

    private fun isLikelyProductTitle(line: String): Boolean {
        if (line.length < 5 || line.length > 90) return false
        if (!CJK_PATTERN.containsMatchIn(line)) return false
        if (PHONE_PATTERN.containsMatchIn(line)) return false
        if (PURE_PRICE_LINE.matches(line) || PURE_QUANTITY_LINE.matches(line)) return false
        if (line.startsWith("¥") || line.startsWith("￥")) return false
        if (LEADING_PUNCTUATION_PATTERN.containsMatchIn(line)) return false
        if (line.contains("#")) return false
        if (TITLE_NOISE_PREFIXES.any { line.startsWith(it) }) return false
        if (TITLE_NOISE_SUFFIXES.any { line.endsWith(it) }) return false
        if (TITLE_NOISE_KEYWORDS.any { line.contains(it) }) return false
        if (TITLE_NOISE_PATTERNS.any { it.containsMatchIn(line) }) return false
        if (isLogisticsTrace(line)) return false
        if (isLikelyAddressLine(line) || isLikelyVariantLine(line)) return false
        return true
    }

    private fun stripLeadingProductBadges(raw: String): String =
        raw.replace(LEADING_BADGE_PATTERN, "").trim()

    private fun isLikelyVariantLine(line: String, nearTitle: Boolean = false): Boolean {
        if (line.length < 2 || line.length > 48) return false
        if (PURE_PRICE_LINE.matches(line) || PURE_QUANTITY_LINE.matches(line)) return false
        if (line.startsWith("¥") || line.startsWith("￥")) return false
        if (TITLE_NOISE_KEYWORDS.any { line.contains(it) }) return false
        if (line.startsWith("规格") || line.startsWith("颜色") || line.startsWith("尺码") || line.startsWith("已选")) {
            return true
        }
        if (line.contains(";") || line.contains("；")) return true
        return nearTitle && line.length in 4..44 && SPEC_UNIT_PATTERN.containsMatchIn(line)
    }

    private fun extractShippingAddress(lines: List<String>): String? {
        for (i in lines.indices) {
            val raw = lines[i].trim()
            if (INVALID_ADDRESS_KEYWORDS.any { raw.contains(it) } || isLogisticsTrace(raw)) continue
            if (raw.startsWith("收货地址") || raw.startsWith("配送至")) {
                val cleaned = raw
                    .removePrefix("收货地址：").removePrefix("收货地址:")
                    .removePrefix("配送至：").removePrefix("配送至:")
                    .trim()
                if (isLikelyAddressLine(cleaned)) return cleaned.take(120)
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                val joined = listOf(cleaned, next).filter(String::isNotEmpty).joinToString(" ")
                if (isLikelyAddressLine(joined)) return joined.take(120)
            }
        }
        for (i in lines.indices) {
            val cur = lines[i].trim()
            if (INVALID_ADDRESS_KEYWORDS.any { cur.contains(it) } || isLogisticsTrace(cur)) continue
            val phoneMatch = PHONE_PATTERN.find(cur)
            if (phoneMatch != null) {
                val next = lines.getOrNull(i + 1)?.trim().orEmpty()
                    .takeUnless { line -> INVALID_ADDRESS_KEYWORDS.any(line::contains) || isNoiseAddressNeighbor(line) }
                    .orEmpty()
                val prev = lines.getOrNull(i - 1)?.trim().orEmpty()
                    .takeUnless { line -> INVALID_ADDRESS_KEYWORDS.any(line::contains) || isNoiseAddressNeighbor(line) }
                    .orEmpty()
                val afterPhone = cur.substring(phoneMatch.range.last + 1).trim()
                val receiverPrefix = cur.substring(0, phoneMatch.range.first).trim()
                val receiverDisplay = listOf(receiverPrefix, phoneMatch.value).filter(String::isNotEmpty).joinToString(" ")

                val combinedNext = listOf(afterPhone, next).filter(String::isNotEmpty).joinToString("")
                if (isLikelyAddressLine(combinedNext)) {
                    return if (receiverDisplay.isNotEmpty() && !combinedNext.contains(phoneMatch.value)) {
                        "$combinedNext（$receiverDisplay）".take(120)
                    } else {
                        combinedNext.take(120)
                    }
                }
                if (isLikelyAddressLine(prev)) {
                    return if (receiverDisplay.isNotEmpty()) {
                        "$prev（$receiverDisplay）".take(120)
                    } else {
                        prev.take(120)
                    }
                }
            }
            if (isLikelyAddressLine(cur) && !isNoiseAddressNeighbor(cur)) {
                return cur.take(120)
            }
        }
        return null
    }

    private fun isNoiseAddressNeighbor(line: String): Boolean =
        line.contains("订单号") || line.contains("订单编号") || line.contains("快件") ||
            line.contains("快递") || line.contains("专卖店") || line.contains("旗舰店") ||
            line.startsWith("¥") || line.startsWith("￥")

    private fun isLikelyAddressLine(line: String): Boolean {
        if (line.length < 6 || line.length > 120) return false
        if (INVALID_ADDRESS_KEYWORDS.any { line.contains(it) } || isLogisticsTrace(line)) return false
        val hasRegionToken = ADDRESS_TOKENS.count { line.contains(it) } >= 2
        val hasExplicitPrefix = line.startsWith("收货地址") || line.startsWith("配送至")
        val hasAdminAndMask = (line.contains("省") || line.contains("市") || line.contains("区") || line.contains("县")) &&
            (line.contains('*') || line.any(Char::isDigit))
        return hasRegionToken || (hasExplicitPrefix && line.length >= 6) || (hasAdminAndMask && line.length >= 7)
    }

    private fun isLogisticsTrace(line: String): Boolean = LOGISTICS_TRACE_PATTERN.containsMatchIn(line) ||
        listOf("运单号", "物流单号", "快递单号", "物流详情", "物流信息", "查看物流").any(line::contains)

    private fun extractLogisticsEvents(lines: List<String>, now: Instant): List<ShipmentEvent> {
        val zone = ZoneId.systemDefault()
        val etaHint = lines.firstNotNullOfOrNull { line ->
            ETA_HINT_PATTERN.find(line)?.value?.trim()?.takeIf { it.length in 4..28 }
        }
        val events = mutableListOf<ShipmentEvent>()
        val seenDesc = linkedSetOf<String>()

        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.length < 6 || line.length > 180) continue
            if (LOGISTICS_EVENT_EXCLUDE.any { line.contains(it) }) continue
            val looksLikeTrace = LOGISTICS_TRACE_PATTERN.containsMatchIn(line) ||
                (line.startsWith("【") && line.contains("】") && line.length >= 8)
            if (!looksLikeTrace) continue

            val cleanDesc = line.removePrefix("运输中 ").removePrefix("派送中 ").trim()
            if (cleanDesc.length < 6 || !seenDesc.add(cleanDesc)) continue

            val occurredAt = parseLogisticsTime(line, now, zone)
                ?: lines.getOrNull(i + 1)?.let { parseLogisticsTime(it, now, zone) }
                ?: lines.getOrNull(i - 1)?.let { parseLogisticsTime(it, now, zone) }
                ?: now
            val location = BRACKET_CITY_PATTERN.find(cleanDesc)?.groupValues?.getOrNull(1)?.trim()
            val finalDesc = if (events.isEmpty() && etaHint != null && !cleanDesc.contains(etaHint)) {
                "$cleanDesc（$etaHint）"
            } else {
                cleanDesc
            }
            events.add(ShipmentEvent(description = finalDesc, location = location, occurredAt = occurredAt))
            if (events.size >= 10) break
        }
        if (events.isEmpty() && etaHint != null) {
            events.add(ShipmentEvent(description = etaHint, occurredAt = now))
        }
        return events.sortedByDescending(ShipmentEvent::occurredAt)
    }

    private fun parseLogisticsTime(raw: String, now: Instant, zone: ZoneId): Instant? {
        val text = raw.trim()
        FULL_TRACE_TIME_PATTERN.find(text)?.let { match ->
            val v = match.groupValues
            return runCatching {
                val dt = LocalDateTime.of(
                    v[1].toInt(),
                    v[2].toInt(),
                    v[3].toInt(),
                    v[4].toInt(),
                    v[5].toInt(),
                    v[6].ifBlank { "0" }.toInt(),
                )
                dt.atZone(zone).toInstant()
            }.getOrNull()
        }
        REL_TRACE_TIME_PATTERN.find(text)?.let { match ->
            val v = match.groupValues
            return runCatching {
                val baseDate = now.atZone(zone).toLocalDate()
                val date = if (v[1] == "昨天") baseDate.minusDays(1) else baseDate
                val time = LocalTime.of(v[2].toInt(), v[3].toInt(), v[4].ifBlank { "0" }.toInt())
                LocalDateTime.of(date, time).atZone(zone).toInstant()
            }.getOrNull()
        }
        SHORT_TRACE_TIME_PATTERN.find(text)?.let { match ->
            val v = match.groupValues
            return runCatching {
                val baseDate = now.atZone(zone).toLocalDate()
                val date = LocalDate.of(baseDate.year, v[1].toInt(), v[2].toInt())
                val time = LocalTime.of(v[3].toInt(), v[4].toInt(), v[5].ifBlank { "0" }.toInt())
                LocalDateTime.of(date, time).atZone(zone).toInstant()
            }.getOrNull()
        }
        return null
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
        private val DETAIL_ANCHOR_KEYWORDS = listOf(
            "订单详情", "订单编号", "订单号", "实付款", "实付金额", "实付", "应付", "商品总价",
            "下单时间", "成交时间", "付款时间", "物流", "收货地址", "配送",
            "中通", "顺丰", "圆通", "申通", "韵达", "极兔", "邮政", "京东物流", "德邦",
            "快件", "派送", "发往", "收货地",
        )
        private val RECOMMENDATION_SECTION_MARKERS = listOf(
            "猜你喜欢", "为你推荐", "相似推荐", "大家都在买", "看了又看", "精选推荐", "更多好物", "发现好物",
        )

        private val WHITESPACE_REGEX = Regex("\\s+")
        private val CJK_PATTERN = Regex("[\\u4e00-\\u9fff]")
        private val PHONE_PATTERN = Regex("1[3-9]\\d\\*{2,4}\\d{3,4}|(?<!\\d)1[3-9]\\d{9}(?!\\d)")
        private val AMOUNT_NUMBER = "((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)"
        private val AMOUNT_PATTERNS = listOf(
            Regex("(?:实付款|实付金额|实付|付款金额|合计|应付|共计|需付款|总计|支付金额|订单金额|成功付款|成功支付)\\s*[:：]?\\s*[¥￥]?\\s*$AMOUNT_NUMBER\\s*元?"),
        )
        private val SPLIT_PRICE_PREFIX_LINE = Regex("^(?:实付款|实付金额|实付|付款金额|合计|应付|共计|需付款|总计|支付金额)\\s*[:：]?$")
        private val SPLIT_PRICE_BODY_LINE = Regex("^[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d+)$")
        private val SPLIT_PRICE_FRACTION_LINE = Regex("^\\.\\d{1,2}$")
        private val CURRENCY_PRICE_PATTERN = Regex("[¥￥]\\s*((?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?)")
        private val YUAN_UNIT_PRICE_PATTERN = Regex("((?:\\d{1,3}(?:,\\d{3})+|\\d+)\\.\\d{1,2})\\s*元")
        private val ORDER_ID_PATTERN = Regex("(?:订单编号|订单号|订单ID)\\s*[:：]?\\s*([A-Za-z0-9-]{8,36})")
        private val TRANSACTION_ID_PATTERN = Regex("(?:交易单号|支付单号|商户单号|流水号)\\s*[:：]?\\s*([A-Za-z0-9-]{8,40})")
        private val QUANTITY_PATTERN = Regex("(?:^|\\s)(?:[x×X*]\\s*(\\d{1,3})|数量\\s*[:：]?\\s*(\\d{1,3})|共\\s*(\\d{1,3})\\s*件)")
        private val PURE_PRICE_LINE = Regex("^[¥￥]?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d+)(?:\\.\\d{1,2})?\\s*元?$")
        private val PURE_QUANTITY_LINE = Regex("^(?:[x×X*]\\s*\\d+|共\\s*\\d+\\s*件(?:商品)?|数量\\s*[:：]?\\s*\\d+)$")
        private val ADDRESS_TOKENS = listOf("省", "市", "区", "县", "街道", "路", "街", "道", "镇", "乡", "村", "号", "栋", "单元", "室", "苑", "园", "小区", "广场", "大厦")
        private val INVALID_ADDRESS_KEYWORDS = listOf("退货地址", "寄件地址", "商家地址", "售后地址", "卖家地址", "营业执照")
        private val LEADING_BADGE_PATTERN = Regex("^(?:百亿补贴|品牌|黑标|官方|自营|秒杀|热卖|限时|拼团|立减|\\s)+")
        private val SPEC_UNIT_PATTERN = Regex("(?:\\d+\\s*(?:g|kg|ml|L|盒|提|包|袋|瓶|支|片|只|个|斤|两|寸|码|cm|mm)|[\\*×])", RegexOption.IGNORE_CASE)
        private val ETA_HINT_PATTERN = Regex("(?:承诺|预计)[^\\n，。]{2,18}(?:送达|到达|内到[^\\s>›]{0,8})")
        private val LOGISTICS_TRACE_PATTERN = Regex("(?:快件|包裹|快递|邮件).*(?:发往|到达|离开|揽收|签收|派送|投递|暂存|存入|发出|转运)|(?:已签收|派送中|正在派送|已揽收|已发出)")
        private val LOGISTICS_EVENT_EXCLUDE = listOf("若送达延迟赔付", "承诺达保障中", "超时赔付", "7天价保", "坏了包赔", "物流服务")
        private val BRACKET_CITY_PATTERN = Regex("^【([^】]{2,24})】")
        private val FULL_TRACE_TIME_PATTERN = Regex("(20\\d{2})[-/](\\d{1,2})[-/](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
        private val REL_TRACE_TIME_PATTERN = Regex("(今天|昨天)\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
        private val SHORT_TRACE_TIME_PATTERN = Regex("(?<!\\d)(\\d{1,2})[-/](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})(?::(\\d{2}))?")
        private val BRACKET_GOODS_PATTERN = Regex("[「【\\[《]([^」】\\]》]{2,40})[」】\\]》]")
        private val QUOTED_GOODS_PATTERN = Regex("(?:购买的|您购买的|商品)\\s*[:：]?\\s*[「【\"']?([^，。,！!\\n]{2,36})")
        private val LEADING_PUNCTUATION_PATTERN = Regex("^[,，、·.。!！?？:：;；~～\\-—]+")
        private val COLLOQUIAL_MARKETING_PATTERN = Regex("(?:哦|呀|呢|啦|吧|！)$|^[\\s\\S]*[，,][\\s\\S]*(?:一起|赶紧|快来|必赔|包赔)")

        private val TITLE_NOISE_PREFIXES = listOf(
            "确认订单", "提交订单", "订单编号", "订单号", "订单状态", "实付款", "实付", "合计", "应付",
            "共", "配送", "运费", "优惠", "支付方式", "微信支付", "支付宝", "收货人", "收货地址",
            "买家留言", "订单备注", "发票", "客服", "联系卖家", "店铺", "发起了拼单", "去拼单", "发起拼单",
        )
        private val TITLE_NOISE_SUFFIXES = listOf("旗舰店", "专卖店", "专营店", "自营店", "官方店", "小店")
        private val TITLE_NOISE_KEYWORDS = listOf(
            "立即支付", "去支付", "提交订单", "确认订单", "免密支付", "极速支付", "支付成功", "付款成功",
            "拼单成功", "发起了拼单", "等你一起拼", "一起拼", "去拼单", "发起拼单", "邀请好友",
            "万人评价", "人评价", "好评率", "回头客", "复购", "下单最快", "最快明天达", "最快明日达",
            "未送达必赔", "晚发必赔", "坏果包赔", "天内热销", "已拼", "全网低价",
            "先享后付", "退货包运费", "退换无忧", "假一赔", "正品险", "官方正品", "顺丰包邮",
            "极速发货", "小时内发货", "店铺评分", "物流服务", "服务态度", "商品描述",
            "运费险", "优惠券", "立减", "满减", "包邮", "7天无理由", "极速退款",
            "先用后付", "支付宝", "微信支付", "京东支付", "多多支付", "抖音支付", "花呗", "白条",
            "查看订单", "返回首页", "再来一单", "修改地址", "默认地址", "公司", "家", "学校",
            "平台优惠", "商品总价", "实付金额", "付款方式", "创建时间", "付款时间", "成交时间",
            "店铺优惠", "订单详情", "申请售后", "查看物流", "延长收货", "7天价保", "坏了包赔",
            "分享商品", "联系商家", "申请退款", "确认收货", "再次拼单", "商品快照",
        )
        private val TITLE_NOISE_PATTERNS = listOf(
            Regex("^\\d+(?:\\.\\d+)?万?人.*"),
            Regex("^\\d+(?:小时|天|分钟)内.*"),
            Regex(".*(?:必赔|包赔|明天达|明日达|次日达|热销\\d+|已售\\d+|月销\\d+).*"),
            Regex(".*还差\\d+人成团.*"),
        )

        @Volatile
        private var instance: CheckoutCaptureEngine? = null

        fun getInstance(): CheckoutCaptureEngine =
            instance ?: synchronized(this) {
                instance ?: CheckoutCaptureEngine().also { instance = it }
            }
    }
}
