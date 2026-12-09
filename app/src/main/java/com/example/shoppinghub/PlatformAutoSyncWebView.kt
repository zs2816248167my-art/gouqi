package com.example.shoppinghub

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.integration.PddOrderBlockMerger
import com.example.shoppinghub.data.integration.PddOrderPageScript
import com.example.shoppinghub.data.integration.PlatformOrderPageScript
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.integration.PlatformWebConfig
import com.example.shoppinghub.data.integration.StructuredWebOrder
import com.example.shoppinghub.data.integration.SyncMode
import com.example.shoppinghub.data.integration.PlatformSnapshotEvidence
import com.example.shoppinghub.data.integration.SyncPolicy
import com.example.shoppinghub.data.integration.WebOrderPageParser
import com.example.shoppinghub.data.integration.WebOrderScanAccumulator
import com.example.shoppinghub.data.integration.WebSyncPayloadDecoder
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.repository.OrderDetailPatch
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 单平台独立无头 WebView 订单同步引擎。
 * 每个已连接平台拥有独立实例以实现真正的多平台并行抓取；
 * 支持按配置的时间与数量上限早停、遇本地已完结旧单自动停止回溯，以及同源详情页补全收货地址。
 */
class PlatformAutoSyncWebView(
    context: Context,
    val platform: ShoppingPlatform,
    private val repository: LocalOrderRepository,
    private val onStatusChanged: (ShoppingPlatform, String) -> Unit,
    private val onAuthExpired: (ShoppingPlatform) -> Unit = {},
    private val onSyncFinished: (ShoppingPlatform, Boolean) -> Unit = { _, _ -> },
    private val onIdle: (ShoppingPlatform) -> Unit = {},
    private val accountKeyProvider: () -> String? = { PlatformSessionStore.currentAccountKey(platform) },
) : WebView(context.applicationContext) {

    private data class BatchEvaluation(
        val filteredCsv: String?,
        val validCount: Int,
        val reachedTimeCutoff: Boolean,
        val reachedKnownHistory: Boolean,
    )

    private data class DetailNavTask(
        val orderId: String,
        val url: String,
        val needAddress: Boolean,
        val needLogistics: Boolean,
        val needImage: Boolean,
        val isSingleLookup: Boolean = false,
        var logisticsNavigationAttempted: Boolean = false,
    )

    private data class SingleEnrichRequest(
        val orderNumber: String,
        val needAddress: Boolean,
        val needLogistics: Boolean,
        val needImage: Boolean,
        val onComplete: (Boolean) -> Unit,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val scanRunnable = Runnable { scanCurrentPlatform() }
    private val timeoutRunnable = Runnable { handleSyncTimeout() }
    private var enrichPollRunnable: Runnable? = null
    private var enrichTimeoutRunnable: Runnable? = null
    private var enrichBatchToken = 0
    private var detailNavPollRunnable: Runnable? = null
    private var detailNavStepTimeoutRunnable: Runnable? = null
    private val parserExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "shoppinghub-sync-${platform.name.lowercase()}").apply { isDaemon = true }
    }

    private var activeMode: SyncMode = SyncMode.INCREMENTAL
    private var syncEnabled = false
    private var isSyncing = false
    private var scanCycleActive = false
    private var evaluationPending = false
    private var mainFrameLoadFailed = false
    private var detailNavActive = false
    private var detailEnrichActive = false
    private var singleEnrichMode = false
    private var detailNavGeneration = 0
    private var detailNavReachedLimit = false
    private var detailNavPaginationFailed = false
    private var currentDetailTask: DetailNavTask? = null
    private val detailNavQueue = ArrayDeque<DetailNavTask>()
    private val pendingSingleEnrichRequests = mutableListOf<SingleEnrichRequest>()
    private val singleEnrichCallbacks = linkedMapOf<String, MutableList<(Boolean, Boolean) -> Unit>>()
    private val singleEnrichUpdated = mutableMapOf<String, Boolean>()
    private val singleEnrichLogisticsProvided = mutableMapOf<String, Boolean>()
    private var generation = 0
    private var consecutiveAuthFailures = 0
    private var autoNavAttempts = 0
    private var lastAutoNavAtMs = 0L
    private var emptyPageChecks = 0
    private var progressWaitTicks = 0
    private var genericScanTicks = 0
    private var pddPaginationSteps = 0

    private var effectiveMaxOrders = 100
    private var cutoffInstant: Instant? = null
    private var knownTerminalIds: Set<String> = emptySet()
    private var accumulator = WebOrderScanAccumulator()

    private val preferredStructuredOrderIds = mutableSetOf<String>()
    private val structuredOrdersById = linkedMapOf<String, StructuredWebOrder>()
    private val detailUrlsByOrderId = ConcurrentHashMap<String, String>()
    private val flushedGenericHashes = mutableMapOf<String, Int>()
    private val flushedPddHashes = mutableMapOf<String, Int>()
    private val liveImportedOrderIds = ConcurrentHashMap.newKeySet<String>()
    private val discoveredOrderIds = linkedSetOf<String>()
    private val detailFailedOrderIds = linkedSetOf<String>()
    private val refreshedLogisticsOrderIds = linkedSetOf<String>()
    private var unimportableOrderCount = 0
    private val presentOrderNumbers = linkedSetOf<String>()
    private var scanAccountKey: String? = null
    private var scanAllOrdersScope = true
    private var scanReachedEnd = false
    private var scanTruncated = false
    private var scanAccountChanged = false
    private var scanParseFailed = false
    private var reconciledOrderCount = 0
    private var snapshotReconciled = false
    private var scanProcessingFailed = false

    init {
        val desktopMode = PlatformSessionStore.isDesktopUaPreferred(this.context, platform)
        PlatformWebConfig.configure(this, platform, desktopMode = desktopMode)
        measure(
            MeasureSpec.makeMeasureSpec(VIRTUAL_WIDTH_PX, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(VIRTUAL_HEIGHT_PX, MeasureSpec.EXACTLY),
        )
        layout(0, 0, VIRTUAL_WIDTH_PX, VIRTUAL_HEIGHT_PX)

        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                PlatformWebConfig.shouldOverrideUrlLoading(view, request, platform)

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                mainFrameLoadFailed = false
                if (!syncEnabled || !isSyncing || url == "about:blank") return
                if (detailNavActive) {
                    // 仅清理轮询定时器，保留 detailNavStepTimeoutRunnable 以防慢加载或风控页面无限卡死
                    cancelDetailNavPollOnly()
                    view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                    return
                }
                if (detailEnrichActive) return
                if (scanCycleActive) {
                    // 列表翻页导航保留本轮累计的订单和覆盖证据，不能重新从空集合开始。
                    evaluationPending = false
                    handler.removeCallbacks(scanRunnable)
                    view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                    return
                }
                generation++
                scanCycleActive = false
                evaluationPending = false
                handler.removeCallbacks(scanRunnable)
                cancelEnrichPoll()
                view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (mainFrameLoadFailed) return
                if (!syncEnabled || !isSyncing || url == "about:blank") return
                if (url != view.url) return
                view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                if (detailNavActive) {
                    scheduleDetailNavPoll(0, detailNavGeneration)
                    return
                }
                if (detailEnrichActive) return
                if (!scanCycleActive) {
                    beginScanCycle()
                } else {
                    scheduleScan(INITIAL_SCAN_DELAY_MS)
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (!request.isForMainFrame) return
                if (detailNavActive) {
                    if (request.url.toString() != view.url) return
                    skipCurrentDetailNavOrder()
                } else {
                    reportMainFrameLoadFailure()
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                response: WebResourceResponse,
            ) {
                if (!request.isForMainFrame || response.statusCode < 400) return
                if (detailNavActive) {
                    if (request.url.toString() != view.url) return
                    skipCurrentDetailNavOrder()
                } else {
                    reportMainFrameLoadFailure()
                }
            }
        }
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun isBusy(): Boolean = isSyncing

    fun triggerSync(mode: SyncMode, prioritize: Boolean = false) {
        syncEnabled = true
        onResume()
        runCatching { CookieManager.getInstance().flush() }

        val desktopMode = PlatformSessionStore.isDesktopUaPreferred(context, platform)
        settings.userAgentString = if (desktopMode) {
            PlatformWebConfig.DESKTOP_CHROME_UA
        } else {
            PlatformWebConfig.MOBILE_CHROME_UA
        }

        if (isSyncing) {
            if (prioritize) {
                activeMode = mode
                generation++
                scanCycleActive = false
                evaluationPending = false
                resetDetailNavState()
                handler.removeCallbacks(scanRunnable)
                cancelEnrichPoll()
                loadPlatformOrderPage()
            } else if (mode == SyncMode.FULL && activeMode != SyncMode.FULL) {
                activeMode = SyncMode.FULL
            }
            return
        }

        isSyncing = true
        activeMode = mode
        autoNavAttempts = 0
        lastAutoNavAtMs = 0L
        consecutiveAuthFailures = 0
        progressWaitTicks = 0
        resetDetailNavState()
        loadPlatformOrderPage()
    }

    fun enrichSingleOrder(
        orderNumber: String,
        needAddress: Boolean,
        needLogistics: Boolean,
        needImage: Boolean,
        onComplete: (Boolean, Boolean) -> Unit,
    ) {
        val cleanNo = orderNumber.trim()
        if (cleanNo.isBlank() || platform == ShoppingPlatform.DOUYIN || platform == ShoppingPlatform.OTHER) {
            onComplete(false, false)
            return
        }
        val tasks = buildDetailTasksForOrder(
            orderNumber = cleanNo,
            needAddress = needAddress,
            needLogistics = needLogistics,
            needImage = needImage,
            isSingleLookup = true,
        )
        if (tasks.isEmpty()) {
            onComplete(false, false)
            return
        }

        if (isSyncing) {
            singleEnrichCallbacks.getOrPut(cleanNo) { mutableListOf() }.add(onComplete)
            singleEnrichUpdated.getOrPut(cleanNo) { false }
            singleEnrichLogisticsProvided.getOrPut(cleanNo) { false }
            if (detailNavActive) {
                for (task in tasks.asReversed()) {
                    detailNavQueue.addFirst(task)
                }
            } else {
                pendingSingleEnrichRequests.add(
                    SingleEnrichRequest(cleanNo, needAddress, needLogistics, needImage) { },
                )
            }
            return
        }

        syncEnabled = true
        isSyncing = true
        singleEnrichMode = true
        mainFrameLoadFailed = false
        onResume()
        runCatching { CookieManager.getInstance().flush() }

        val desktopMode = PlatformSessionStore.isDesktopUaPreferred(context, platform)
        settings.userAgentString = if (desktopMode) {
            PlatformWebConfig.DESKTOP_CHROME_UA
        } else {
            PlatformWebConfig.MOBILE_CHROME_UA
        }

        generation++
        val scanGen = generation
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, SINGLE_ENRICH_TIMEOUT_MS)

        singleEnrichCallbacks.getOrPut(cleanNo) { mutableListOf() }.add(onComplete)
        singleEnrichUpdated[cleanNo] = false
        singleEnrichLogisticsProvided[cleanNo] = false
        startDetailPageNavigation(
            tasks = tasks,
            scanGeneration = scanGen,
            reachedLimit = false,
            paginationFailed = false,
            singleMode = true,
        )
    }

    fun pauseSync() {
        syncEnabled = false
        isSyncing = false
        singleEnrichMode = false
        generation++
        scanCycleActive = false
        evaluationPending = false
        flushAllSingleEnrichCallbacks(defaultSuccess = false)
        resetDetailNavState()
        cancelEnrichPoll()
        handler.removeCallbacksAndMessages(null)
        stopLoading()
        loadUrl("about:blank")
        onPause()
    }

    fun dispose() {
        pauseSync()
        generation++
        handler.removeCallbacksAndMessages(null)
        parserExecutor.shutdownNow()
        removeAllViews()
        destroy()
    }

    private fun transitionToIdle() {
        isSyncing = false
        scanCycleActive = false
        evaluationPending = false
        resetDetailNavState()
        cancelEnrichPoll()
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        stopLoading()
        loadUrl("about:blank")
        onPause()
        onIdle(platform)
    }

    private fun loadPlatformOrderPage() {
        if (!syncEnabled || !isSyncing) return
        mainFrameLoadFailed = false
        resetDetailNavState()
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, PLATFORM_SYNC_TIMEOUT_MS)
        scanCycleActive = false
        evaluationPending = false
        cancelEnrichPoll()
        onStatusChanged(platform, "正在同步${platform.label}订单…")
        onResume()
        loadUrl(PlatformOrderPageScript.ORDER_URLS[platform] ?: PddOrderPageScript.ORDER_URL)
    }

    private fun handleSyncTimeout() {
        if (!isSyncing) return
        if (!singleEnrichMode && scanCycleActive && discoveredOrderIds.isNotEmpty()) {
            // 列表扫描超时后仍补全已发现订单，详情队列使用各自的超时预算。
            completeScanWithEnrich(generation, reachedLimit = false, paginationFailed = true)
            return
        }
        val wasSingleMode = singleEnrichMode
        singleEnrichMode = false
        generation++
        scanCycleActive = false
        evaluationPending = false
        flushAllSingleEnrichCallbacks(defaultSuccess = false)
        resetDetailNavState()
        cancelEnrichPoll()
        handler.removeCallbacks(scanRunnable)

        if (!wasSingleMode) {
            val importedCount = liveImportedOrderIds.size
            PlatformSessionStore.recordSync(context, platform, System.currentTimeMillis())
            if (importedCount > 0) {
                onStatusChanged(platform, "已读取 $importedCount 笔${platform.label}订单，详情未完成，下次自动补查")
                onSyncFinished(platform, false)
            } else {
                onStatusChanged(platform, "${platform.label}扫描超时，下次进入将重试")
                onSyncFinished(platform, false)
            }
        }
        transitionToIdle()
    }

    private fun reportMainFrameLoadFailure() {
        if (!isSyncing) return
        val wasSingleMode = singleEnrichMode
        singleEnrichMode = false
        mainFrameLoadFailed = true
        generation++
        scanCycleActive = false
        evaluationPending = false
        flushAllSingleEnrichCallbacks(defaultSuccess = false)
        resetDetailNavState()
        cancelEnrichPoll()
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        if (!wasSingleMode) {
            onStatusChanged(platform, "${platform.label}订单页连接失败，联网后自动重试")
            onSyncFinished(platform, false)
        }
        transitionToIdle()
    }

    private fun beginScanCycle() {
        if (!syncEnabled || !isSyncing) return
        generation++

        val configuredAgeDays = PlatformSessionStore.orderMaxAgeDays(context)
        val configuredCount = PlatformSessionStore.orderMaxCount(context)
        effectiveMaxOrders = when (activeMode) {
            SyncMode.INCREMENTAL -> if (configuredCount > 0) minOf(configuredCount, INCREMENTAL_MAX_CAP) else INCREMENTAL_MAX_CAP
            SyncMode.FULL -> if (configuredCount > 0) configuredCount.coerceIn(1, FULL_HARD_CAP) else DEFAULT_UNLIMITED_FULL_CAP
        }
        cutoffInstant = if (configuredAgeDays > 0) {
            Instant.now().minus(configuredAgeDays.toLong(), ChronoUnit.DAYS)
        } else {
            null
        }
        knownTerminalIds = repository.getTerminalOrderNumbers(platform)

        val idleRounds = when {
            platform == ShoppingPlatform.PDD && activeMode == SyncMode.FULL -> 3
            platform == ShoppingPlatform.PDD -> 2
            activeMode == SyncMode.FULL -> 3
            else -> 2
        }
        accumulator = WebOrderScanAccumulator(
            maxOrders = effectiveMaxOrders,
            idleBottomRoundsToFinish = idleRounds,
        )
        preferredStructuredOrderIds.clear()
        structuredOrdersById.clear()
        flushedGenericHashes.clear()
        flushedPddHashes.clear()
        liveImportedOrderIds.clear()
        discoveredOrderIds.clear()
        detailFailedOrderIds.clear()
        refreshedLogisticsOrderIds.clear()
        unimportableOrderCount = 0
        presentOrderNumbers.clear()
        scanAccountKey = accountKeyProvider()
        scanAllOrdersScope = true
        scanReachedEnd = false
        scanTruncated = false
        scanAccountChanged = false
        scanParseFailed = false
        reconciledOrderCount = 0
        snapshotReconciled = false
        scanProcessingFailed = false
        emptyPageChecks = 0
        progressWaitTicks = 0
        genericScanTicks = 0
        pddPaginationSteps = 0
        evaluationPending = false
        scanCycleActive = true
        onStatusChanged(platform, "正在扫描${platform.label}订单…")
        handler.removeCallbacks(scanRunnable)
        handler.postDelayed(scanRunnable, INITIAL_SCAN_DELAY_MS)
    }

    private fun scanCurrentPlatform() {
        if (!syncEnabled || !isSyncing || !scanCycleActive || evaluationPending) return
        if (progress < 100 && progressWaitTicks < MAX_PROGRESS_WAIT_TICKS) {
            progressWaitTicks++
            scheduleScan(PAGE_POLL_DELAY_MS)
            return
        }
        progressWaitTicks = 0

        val scanGeneration = generation
        evaluationPending = true
        val evalTimeoutRunnable = Runnable {
            if (scanGeneration == generation && isSyncing && evaluationPending && syncEnabled && scanCycleActive) {
                evaluationPending = false
                scheduleScan(PAGE_POLL_DELAY_MS)
            }
        }
        handler.postDelayed(evalTimeoutRunnable, EVAL_CALLBACK_TIMEOUT_MS)
        val script = PlatformOrderPageScript.scanScriptFor(platform, autoScroll = true)
        evaluateJavascript(script) { encoded ->
            handler.removeCallbacks(evalTimeoutRunnable)
            if (scanGeneration != generation || !isSyncing) return@evaluateJavascript
            evaluationPending = false
            if (!syncEnabled || !scanCycleActive) return@evaluateJavascript

            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            if (payload == null) {
                onStatusChanged(platform, "正在读取${platform.label}订单页…")
                scheduleScan(PAGE_POLL_DELAY_MS)
                return@evaluateJavascript
            }

            if (platform == ShoppingPlatform.PDD) {
                handlePddScanPayload(payload, scanGeneration)
            } else {
                handleGenericScanPayload(payload, scanGeneration)
            }
        }
    }

    private fun handlePddScanPayload(
        payload: JSONObject,
        scanGeneration: Int,
    ) {
        val domBlocks = WebSyncPayloadDecoder.readStringArray(payload, "blocks")
        val structuredStateAvailable = payload.optBoolean("structuredStateAvailable")
        val totalOrderCount = payload.optInt("totalOrderCount")
        val batchOrderIds = WebSyncPayloadDecoder.readStringArray(payload, "batchOrderIds")
        val localZone = ZoneId.systemDefault()
        val structuredBlocks = WebSyncPayloadDecoder.readPddStructuredBlocks(payload, localZone)
        val structuredBlockIds = structuredBlocks.mapNotNullTo(linkedSetOf(), PddOrderBlockMerger::orderId)
        val blocks = if (structuredStateAvailable && totalOrderCount > 0) {
            val domFallback = domBlocks.filter { block ->
                PddOrderBlockMerger.orderId(block)?.let {
                    it in structuredBlockIds || it !in preferredStructuredOrderIds
                } == true
            }
            preferredStructuredOrderIds += structuredBlockIds
            PddOrderBlockMerger.merge(structuredBlocks, domFallback)
        } else {
            domBlocks
        }

        val isLoginPage = payload.optBoolean("isLoginPage")
        val loginRequired = payload.optBoolean("loginRequired")
        val isOrderPage = payload.optBoolean("orderPage")
        val authenticated = payload.optBoolean("authenticated")
        val loggedIn = payload.optBoolean("loggedIn")
        val riskChallenge = payload.optBoolean("riskChallenge")
        val hasCookie = PlatformWebConfig.hasPlatformSessionCookie(platform)

        if (riskChallenge) {
            handleRiskChallenge()
            return
        }

        if (!isOrderPage && !loginRequired && !isLoginPage && (loggedIn || hasCookie)) {
            val now = System.currentTimeMillis()
            if (SyncPolicy.shouldAutoNavigateToOrders(
                    isLoginPage = isLoginPage,
                    loginRequired = loginRequired,
                    isOrderPage = isOrderPage,
                    hasAuthSignal = true,
                    attempts = autoNavAttempts,
                    lastAttemptMs = lastAutoNavAtMs,
                    nowMs = now,
                )
            ) {
                autoNavAttempts++
                lastAutoNavAtMs = now
                scanCycleActive = false
                loadUrl(PddOrderPageScript.ORDER_URL)
                return
            }
        }

        if (loginRequired || isLoginPage || !authenticated) {
            consecutiveAuthFailures++
            if (SyncPolicy.shouldConfirmAuthFailure(consecutiveAuthFailures)) {
                handleConfirmedAuthFailure()
            } else {
                onStatusChanged(platform, "正在确认拼多多登录状态…")
                scheduleScan(PAGE_POLL_DELAY_MS)
            }
            return
        }

        consecutiveAuthFailures = 0
        PlatformSessionStore.setNeedsRelogin(context, platform, false)
        observeSnapshotCoverage(payload)
        presentOrderNumbers += batchOrderIds
        presentOrderNumbers += blocks.mapNotNull(PddOrderBlockMerger::orderId)

        if (blocks.isEmpty() && totalOrderCount == 0 && !payload.optBoolean("emptyOrders") &&
            !payload.optBoolean("paginationFailed")
        ) {
            if (payload.optBoolean("loading") || payload.optBoolean("paginationTriggered")) {
                emptyPageChecks = 0
                onStatusChanged(platform, "拼多多订单列表正在加载…")
                scheduleScan(PAGE_POLL_DELAY_MS)
                return
            }
            emptyPageChecks++
            if (emptyPageChecks >= EMPTY_PAGE_CHECK_LIMIT) {
                scanCycleActive = false
                handler.removeCallbacks(timeoutRunnable)
                onStatusChanged(platform, "当前订单页没有可识别订单")
                onSyncFinished(platform, false)
                transitionToIdle()
                return
            }
            scheduleScan(PAGE_POLL_DELAY_MS)
            return
        }
        emptyPageChecks = 0

        if (payload.optBoolean("paginationTriggered")) {
            pddPaginationSteps++
        }

        val changedBlocks = blocks.filter { block ->
            val id = PddOrderBlockMerger.orderId(block) ?: return@filter false
            val hash = block.hashCode()
            if (flushedPddHashes[id] == hash) return@filter false
            flushedPddHashes[id] = hash
            true
        }
        val parsedBatchOrders = if (changedBlocks.isNotEmpty()) {
            val parsed = WebOrderPageParser.parse(ShoppingPlatform.PDD, changedBlocks, localZone)
            if (parsed.csv.contains('\n')) {
                val imported = OrderCsvImporter.parse(parsed.csv, localZone)
                imported.orders + imported.terminalOrders
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        val terminalBatchIds = parsedBatchOrders
            .filter { it.status.isRefundedOrCanceled }
            .map { it.displayOrderNumber() }
            .toSet()
        val eval = evaluateBatchAndFilter(parsedOrders = parsedBatchOrders)

        val validIds = if (eval.filteredCsv != null) {
            val imported = OrderCsvImporter.parse(eval.filteredCsv, localZone)
            (imported.orders + imported.terminalOrders).map { it.displayOrderNumber() }.toSet()
        } else {
            emptySet()
        }
        val blocksToAccumulate = if (eval.reachedTimeCutoff) {
            blocks.filter { block ->
                val id = PddOrderBlockMerger.orderId(block)
                id != null && (id in validIds || id in discoveredOrderIds)
            }
        } else {
            blocks
        }
        blocksToAccumulate.forEach { block ->
            PddOrderBlockMerger.orderId(block)?.let { id ->
                if (id !in terminalBatchIds) discoveredOrderIds.add(id)
            }
        }

        val loading = payload.optBoolean("loading") || payload.optBoolean("paginationTriggered")
        val scanProgress = accumulator.addBatch(
            blocks = blocksToAccumulate,
            atBottom = payload.optBoolean("atBottom"),
            isLoading = loading,
            contentExtent = payload.optInt("contentExtent", -1).takeIf { it >= 0 },
            preferredOrderIds = structuredBlockIds,
        )
        val representedIds = blocks.mapNotNullTo(hashSetOf(), PddOrderBlockMerger::orderId)
        unimportableOrderCount += batchOrderIds.count { it !in representedIds }

        eval.filteredCsv?.let { csv ->
            executeDetailParserTask(scanGeneration) {
                val imported = repository.importCsv(csv, fromWebSync = true, syncAccountKey = scanAccountKey)
                imported.orders.forEach { liveImportedOrderIds.add(it.id) }
            }
        }

        val discoveredCount = maxOf(liveImportedOrderIds.size, scanProgress.orderCount)
        onStatusChanged(platform, "已实时发现 $discoveredCount 笔拼多多订单…")

        val reachedOrderCap = scanProgress.reachedLimit || discoveredOrderIds.size >= effectiveMaxOrders
        val reachedIncrementalCap = activeMode == SyncMode.INCREMENTAL &&
            pddPaginationSteps >= PDD_INCREMENTAL_MAX_PAGINATION_STEPS &&
            discoveredCount > 0
        val shouldStopNow = eval.reachedTimeCutoff ||
            eval.reachedKnownHistory ||
            scanProgress.isComplete ||
            reachedOrderCap ||
            reachedIncrementalCap
        if (shouldStopNow) {
            scanTruncated = scanTruncated || eval.reachedTimeCutoff || eval.reachedKnownHistory ||
                reachedOrderCap || reachedIncrementalCap
        }
        if (payload.optBoolean("paginationFailed")) scanTruncated = true

        acknowledgePddBatch(batchOrderIds, scanGeneration) {
            when {
                payload.optBoolean("paginationFailed") ->
                    completeScanWithEnrich(scanGeneration, reachedOrderCap, paginationFailed = true)
                shouldStopNow ->
                    completeScanWithEnrich(scanGeneration, reachedOrderCap)
                else -> scheduleScan(PAGE_POLL_DELAY_MS)
            }
        }
    }

    private fun handleGenericScanPayload(
        payload: JSONObject,
        scanGeneration: Int,
    ) {
        val isLoginPage = payload.optBoolean("isLoginPage")
        val loginRequired = payload.optBoolean("loginRequired")
        val isOrderPage = payload.optBoolean("orderPage")
        val authenticated = payload.optBoolean("authenticated")
        val loggedIn = payload.optBoolean("loggedIn")
        val riskChallenge = payload.optBoolean("riskChallenge")
        val hasCookie = PlatformWebConfig.hasPlatformSessionCookie(platform)

        if (riskChallenge) {
            handleRiskChallenge()
            return
        }

        if (!isOrderPage && !loginRequired && !isLoginPage && (loggedIn || hasCookie)) {
            val now = System.currentTimeMillis()
            if (SyncPolicy.shouldAutoNavigateToOrders(
                    isLoginPage = isLoginPage,
                    loginRequired = loginRequired,
                    isOrderPage = isOrderPage,
                    hasAuthSignal = true,
                    attempts = autoNavAttempts,
                    lastAttemptMs = lastAutoNavAtMs,
                    nowMs = now,
                )
            ) {
                autoNavAttempts++
                lastAutoNavAtMs = now
                scanCycleActive = false
                loadUrl(PlatformOrderPageScript.ORDER_URLS[platform] ?: PddOrderPageScript.ORDER_URL)
                return
            }
        }

        if (loginRequired || isLoginPage || !authenticated || !isOrderPage) {
            if (platform == ShoppingPlatform.DOUYIN && !loginRequired && !isLoginPage && hasCookie) {
                scanCycleActive = false
                handler.removeCallbacks(timeoutRunnable)
                PlatformSessionStore.recordSync(context, platform, System.currentTimeMillis())
                onStatusChanged(platform, "已连接 · 抖音商城依托通知与后台检查同步")
                onSyncFinished(platform, true)
                transitionToIdle()
                return
            }
            consecutiveAuthFailures++
            if (SyncPolicy.shouldConfirmAuthFailure(consecutiveAuthFailures)) {
                handleConfirmedAuthFailure()
            } else {
                onStatusChanged(platform, "正在确认${platform.label}登录状态…")
                scheduleScan(PAGE_POLL_DELAY_MS)
            }
            return
        }

        consecutiveAuthFailures = 0
        PlatformSessionStore.setNeedsRelogin(context, platform, false)
        observeSnapshotCoverage(payload)
        emptyPageChecks = 0
        genericScanTicks++

        val localZone = ZoneId.systemDefault()
        val structuredBatch = WebSyncPayloadDecoder.readStructuredOrders(payload)
        structuredBatch.forEach {
            structuredOrdersById[it.orderId] = it
            if (it.detailUrl.isNotBlank()) {
                detailUrlsByOrderId[it.orderId] = it.detailUrl
            }
        }
        val domBlocks = WebSyncPayloadDecoder.readStringArray(payload, "blocks")
        presentOrderNumbers += structuredBatch.map { it.orderId }.filter(String::isNotBlank)
        presentOrderNumbers += domBlocks.mapNotNull(PddOrderBlockMerger::orderId)

        val changedStructured = structuredBatch.filter { order ->
            val hash = order.hashCode()
            if (flushedGenericHashes[order.orderId] == hash) return@filter false
            flushedGenericHashes[order.orderId] = hash
            true
        }
        val changedDom = domBlocks.filter { block ->
            val id = PddOrderBlockMerger.orderId(block) ?: return@filter false
            val hash = block.hashCode()
            if (flushedGenericHashes[id] == hash) return@filter false
            flushedGenericHashes[id] = hash
            true
        }

        val batchOrders = if (changedStructured.isNotEmpty() || changedDom.isNotEmpty()) {
            val parsed = WebOrderPageParser.parseCombined(
                platform = platform,
                structuredOrders = changedStructured,
                domBlocks = changedDom,
                zoneId = localZone,
            )
            if (parsed.csv.contains('\n')) {
                val imported = OrderCsvImporter.parse(parsed.csv, localZone)
                imported.orders + imported.terminalOrders
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }
        val eval = evaluateBatchAndFilter(batchOrders)
        val changedIds = changedStructured.map { it.orderId }.toSet() + changedDom.mapNotNull(PddOrderBlockMerger::orderId)
        if (batchOrders.map { it.displayOrderNumber() }.toSet().containsAll(changedIds).not()) scanParseFailed = true

        batchOrders.forEach { order ->
            if (!order.status.isRefundedOrCanceled &&
                (cutoffInstant == null || !order.createdAt.isBefore(cutoffInstant))
            ) {
                discoveredOrderIds.add(order.displayOrderNumber())
            }
        }

        val scanProgress = accumulator.addBatch(
            blocks = domBlocks,
            atBottom = payload.optBoolean("atBottom"),
            isLoading = payload.optBoolean("loading"),
            contentExtent = payload.optInt("contentExtent", -1).takeIf { it >= 0 },
        )

        eval.filteredCsv?.let { csv ->
            executeDetailParserTask(scanGeneration) {
                val imported = repository.importCsv(csv, fromWebSync = true, syncAccountKey = scanAccountKey)
                imported.orders.forEach { liveImportedOrderIds.add(it.id) }
            }
        }

        val count = maxOf(discoveredOrderIds.size, scanProgress.orderCount)
        onStatusChanged(platform, "正在同步${platform.label}（已识别 $count 笔）…")

        val maxTicks = if (activeMode == SyncMode.FULL) GENERIC_FULL_MAX_TICKS else GENERIC_INCREMENTAL_MAX_TICKS
        val reachedOrderCap = scanProgress.reachedLimit || discoveredOrderIds.size >= effectiveMaxOrders
        if (payload.optBoolean("paginationFailed") || payload.optBoolean("emptyOrders") ||
            eval.reachedTimeCutoff ||
            eval.reachedKnownHistory ||
            reachedOrderCap ||
            scanProgress.isComplete ||
            genericScanTicks >= maxTicks
        ) {
            scanTruncated = scanTruncated || eval.reachedTimeCutoff || eval.reachedKnownHistory ||
                reachedOrderCap || (genericScanTicks >= maxTicks && !scanReachedEnd) || payload.optBoolean("paginationFailed")
            completeScanWithEnrich(scanGeneration, reachedOrderCap, paginationFailed = payload.optBoolean("paginationFailed"))
        } else {
            scheduleScan(PAGE_POLL_DELAY_MS)
        }
    }

    private fun observeSnapshotCoverage(payload: JSONObject) {
        scanAllOrdersScope = scanAllOrdersScope && payload.optBoolean("allOrdersScope")
        scanReachedEnd = payload.optBoolean("reachedEnd")
        scanTruncated = scanTruncated || payload.optBoolean("payloadTruncated")
        if (accountKeyProvider() != scanAccountKey) scanAccountChanged = true
    }

    private fun evaluateBatchAndFilter(parsedOrders: List<Order>): BatchEvaluation {
        if (parsedOrders.isEmpty()) {
            return BatchEvaluation(
                filteredCsv = null,
                validCount = 0,
                reachedTimeCutoff = false,
                reachedKnownHistory = false,
            )
        }

        val cutoff = cutoffInstant
        val withinRange = if (cutoff != null) {
            parsedOrders.filter { !it.createdAt.isBefore(cutoff) }
        } else {
            parsedOrders
        }
        val reachedTimeCutoff = cutoff != null && withinRange.size < parsedOrders.size

        var terminalHits = 0
        var nonTerminalOrNew = 0
        withinRange.forEach { order ->
            val num = order.displayOrderNumber()
            if (num in knownTerminalIds && order.status.isTerminal) {
                terminalHits++
            } else {
                nonTerminalOrNew++
            }
        }
        val reachedKnownHistory = activeMode == SyncMode.INCREMENTAL &&
            discoveredOrderIds.size >= 4 &&
            nonTerminalOrNew == 0 &&
            terminalHits >= 3

        val filteredCsv = if (withinRange.isNotEmpty()) {
            OrderCsvImporter.export(withinRange, ZoneId.systemDefault())
        } else {
            null
        }
        return BatchEvaluation(
            filteredCsv = filteredCsv,
            validCount = withinRange.size,
            reachedTimeCutoff = reachedTimeCutoff,
            reachedKnownHistory = reachedKnownHistory,
        )
    }

    private fun completeScanWithEnrich(
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean = false,
    ) {
        if (!syncEnabled || !isSyncing || scanGeneration != generation) return
        scanCycleActive = false
        evaluationPending = false
        detailEnrichActive = true
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        val scannedOrderIds = discoveredOrderIds.toSet()
        val snapshotNumbers = presentOrderNumbers.toSet()
        val snapshotEvidence = PlatformSnapshotEvidence(
            accountKey = scanAccountKey.orEmpty(),
            authenticated = !scanAccountChanged,
            allOrdersScope = scanAllOrdersScope,
            reachedEnd = scanReachedEnd,
            truncated = scanTruncated || reachedLimit || paginationFailed,
            parseFailed = scanParseFailed || unimportableOrderCount > 0,
        )
        val historicalCandidateLimit = effectiveMaxOrders
        val detailCutoff = cutoffInstant
        // 单线程队列保证列表先落盘；历史缺字段订单单独限量，不截断本轮订单的完整刷新。
        executeDetailParserTask(scanGeneration) {
            if (scanProcessingFailed) return@executeDetailParserTask
            // 与列表导入使用同一单线程队列，确保本轮已识别的订单先全部落盘，再执行差集。
            reconciledOrderCount = repository.reconcilePlatformSnapshot(platform, snapshotNumbers, snapshotEvidence)
            snapshotReconciled = snapshotEvidence.permitsReconciliation
            if (snapshotReconciled) PlatformSessionStore.recordReconciliation(context, platform)
            val historicalOrderIds = repository.findOrdersMissingDetails(
                platform = platform,
                limit = historicalCandidateLimit,
                cutoff = detailCutoff,
            )
            val candidates = repository.findOrdersForDetailSync(platform, scannedOrderIds + historicalOrderIds)
                .map(Order::displayOrderNumber)
            handler.post {
                if (!syncEnabled || !isSyncing || scanGeneration != generation) return@post
                if (platform == ShoppingPlatform.DOUYIN) {
                    flushAllSingleEnrichCallbacks(defaultSuccess = false)
                    finalizeSyncSuccess(scanGeneration, reachedLimit, paginationFailed)
                } else if (platform != ShoppingPlatform.PDD || candidates.isEmpty()) {
                    continueWithDetailPageNavigationOrFinish(
                        attemptedOrderIds = candidates,
                        scanGeneration = scanGeneration,
                        reachedLimit = reachedLimit,
                        paginationFailed = paginationFailed,
                    )
                } else {
                    onStatusChanged(platform, "正在补全${platform.label} ${candidates.size} 笔订单详情与物流…")
                    runDetailEnrichPhase(candidates, scanGeneration, reachedLimit, paginationFailed)
                }
            }
        }
    }

    private fun runDetailEnrichPhase(
        orderIds: List<String>,
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean,
    ) {
        detailEnrichActive = true
        val batches = orderIds.chunked(DETAIL_ENRICH_BATCH_SIZE)
        fun runBatch(index: Int) {
            if (!syncEnabled || !isSyncing || scanGeneration != generation) return
            if (index >= batches.size) {
                continueWithDetailPageNavigationOrFinish(orderIds, scanGeneration, reachedLimit, paginationFailed)
                return
            }
            cancelEnrichPoll()
            val token = enrichBatchToken
            val batch = batches[index]
            var handled = false
            var latestPatches = emptyList<OrderDetailPatch>()
            fun finishBatch() {
                if (handled || token != enrichBatchToken || scanGeneration != generation || !isSyncing || !syncEnabled) return
                handled = true
                cancelEnrichPoll()
                val patches = latestPatches.filter { it.orderNumber in batch }
                executeDetailParserTask(scanGeneration) {
                    repository.applyDetailPatches(platform, patches)
                    handler.post {
                        if (!syncEnabled || !isSyncing || scanGeneration != generation) return@post
                        refreshedLogisticsOrderIds += patches.filter {
                            !it.trackingNo.isNullOrBlank() && it.events.isNotEmpty()
                        }.map(OrderDetailPatch::orderNumber)
                        runBatch(index + 1)
                    }
                }
            }
            // 每批至多三单并行；四次请求各有五秒超时，等待完整结果再进入下一批。
            enrichTimeoutRunnable = Runnable { finishBatch() }.also {
                handler.postDelayed(it, DETAIL_ENRICH_BATCH_TIMEOUT_MS)
            }
            val script = PlatformOrderPageScript.startDetailEnrichScript(platform, batch, refreshLogistics = true)
            evaluateJavascript(script) {
                if (handled || token != enrichBatchToken || scanGeneration != generation) return@evaluateJavascript
                pollDetailEnrichResult(scanGeneration, token) { patches, done ->
                    latestPatches = patches
                    if (done) finishBatch()
                }
            }
        }
        runBatch(0)
    }

    private fun pollDetailEnrichResult(
        scanGeneration: Int,
        batchToken: Int,
        onResult: (List<OrderDetailPatch>, Boolean) -> Unit,
    ) {
        if (!syncEnabled || !isSyncing || scanGeneration != generation || batchToken != enrichBatchToken) return
        val runnable = Runnable {
            if (!syncEnabled || !isSyncing || scanGeneration != generation || batchToken != enrichBatchToken) return@Runnable
            evaluateJavascript(PlatformOrderPageScript.POLL_DETAIL_ENRICH_SCRIPT) { encoded ->
                if (!syncEnabled || !isSyncing || scanGeneration != generation || batchToken != enrichBatchToken) return@evaluateJavascript
                val json = WebSyncPayloadDecoder.parsePayload(encoded)
                val done = json?.optBoolean("done", false) ?: false
                val patches = parseDetailPatches(json?.optJSONArray("patches"))
                onResult(patches, done)
                if (!done) pollDetailEnrichResult(scanGeneration, batchToken, onResult)
            }
        }
        enrichPollRunnable = runnable
        handler.postDelayed(runnable, DETAIL_ENRICH_POLL_MS)
    }

    private fun continueWithDetailPageNavigationOrFinish(
        attemptedOrderIds: List<String>,
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean,
    ) {
        if (!syncEnabled || !isSyncing || scanGeneration != generation) return
        val refreshedOrderIds = refreshedLogisticsOrderIds.toSet()
        executeDetailParserTask(scanGeneration) {
            val tasks = mutableListOf<DetailNavTask>()
            repository.findOrdersForDetailSync(platform, attemptedOrderIds.toSet()).forEach { order ->
                val id = order.displayOrderNumber()
                val missing = repository.getOrderMissingInfo(order)
                tasks += buildDetailTasksForOrder(
                    orderNumber = id,
                    needAddress = missing.needAddress,
                    needLogistics = missing.needLogistics || (shouldRefreshLogistics(order) && id !in refreshedOrderIds),
                    needImage = missing.needImage,
                    isSingleLookup = false,
                )
            }
            handler.post {
                if (!syncEnabled || !isSyncing || scanGeneration != generation) return@post
                // 在主线程取出请求，包含等待解析期间用户新增的单笔查询。
                val requests = pendingSingleEnrichRequests.toList()
                pendingSingleEnrichRequests.clear()
                val singleTasks = requests.flatMap { req ->
                    buildDetailTasksForOrder(req.orderNumber, req.needAddress, req.needLogistics, req.needImage, true)
                }
                val singleOrderIds = requests.map(SingleEnrichRequest::orderNumber).toSet()
                val allTasks = singleTasks + tasks.filter { it.orderId !in singleOrderIds }
                if (allTasks.isEmpty()) {
                    flushAllSingleEnrichCallbacks(defaultSuccess = false)
                    finalizeSyncSuccess(scanGeneration, reachedLimit, paginationFailed)
                } else {
                    startDetailPageNavigation(allTasks, scanGeneration, reachedLimit, paginationFailed)
                }
            }
        }
    }

    /** 详情读取和落盘失败也必须回到主线程结束队列，避免同步永久停留在忙碌状态。 */
    private fun executeDetailParserTask(scanGeneration: Int, task: () -> Unit) {
        try {
            parserExecutor.execute {
                if (!syncEnabled || !isSyncing || scanGeneration != generation) return@execute
                try {
                    task()
                } catch (_: Exception) {
                    scanProcessingFailed = true
                    handler.post { handleDetailProcessingFailure(scanGeneration) }
                }
            }
        } catch (_: Exception) {
            handler.post { handleDetailProcessingFailure(scanGeneration) }
        }
    }

    private fun handleDetailProcessingFailure(scanGeneration: Int) {
        if (!syncEnabled || !isSyncing || scanGeneration != generation) return
        val wasSingleMode = singleEnrichMode
        singleEnrichMode = false
        generation++
        scanCycleActive = false
        evaluationPending = false
        resetDetailNavState()
        cancelEnrichPoll()
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        singleEnrichUpdated.clear()
        singleEnrichLogisticsProvided.clear()
        flushAllSingleEnrichCallbacks(defaultSuccess = false)
        onStatusChanged(platform, "${platform.label}订单详情处理失败，下次同步将自动重试")
        if (!wasSingleMode) onSyncFinished(platform, false)
        transitionToIdle()
    }

    private fun shouldRefreshLogistics(order: Order): Boolean =
        !order.status.isTerminal && order.status != OrderStatus.TO_PAY && order.status != OrderStatus.TO_SHIP

    private fun startDetailPageNavigation(
        tasks: List<DetailNavTask>,
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean,
        singleMode: Boolean = false,
    ) {
        if (!syncEnabled || !isSyncing || scanGeneration != generation) return
        resetDetailNavState()
        detailNavActive = true
        singleEnrichMode = singleMode
        detailNavGeneration = scanGeneration
        detailNavReachedLimit = reachedLimit
        detailNavPaginationFailed = paginationFailed
        detailNavQueue.addAll(tasks)
        if (!singleMode) {
            onStatusChanged(platform, "正在打开${platform.label}详情页补全收货地址与物流…")
        }
        advanceDetailNavQueue()
    }

    private fun advanceDetailNavQueue() {
        if (!syncEnabled || !isSyncing || !detailNavActive || detailNavGeneration != generation) return
        cancelDetailNavAllTimers()
        val prevOrderId = currentDetailTask?.orderId
        if (prevOrderId != null && detailNavQueue.none { it.orderId == prevOrderId }) {
            completeSingleEnrichCallbackIfNeeded(prevOrderId)
        }

        val nextTask = detailNavQueue.removeFirstOrNull()
        if (nextTask == null) {
            finishDetailPageNavigation()
            return
        }
        currentDetailTask = nextTask
        mainFrameLoadFailed = false
        val stepTimeout = Runnable {
            if (detailNavActive && detailNavGeneration == generation && currentDetailTask === nextTask) {
                detailFailedOrderIds += nextTask.orderId
                stopLoading()
                advanceDetailNavQueue()
            }
        }
        detailNavStepTimeoutRunnable = stepTimeout
        val stepTimeoutMs = when {
            platform == ShoppingPlatform.JD && nextTask.needLogistics && nextTask.isSingleLookup -> JD_SINGLE_DETAIL_NAV_STEP_TIMEOUT_MS
            platform == ShoppingPlatform.JD && nextTask.needLogistics -> JD_DETAIL_NAV_STEP_TIMEOUT_MS
            singleEnrichMode -> SINGLE_DETAIL_NAV_STEP_TIMEOUT_MS
            else -> DETAIL_NAV_STEP_TIMEOUT_MS
        }
        handler.postDelayed(stepTimeout, stepTimeoutMs)
        loadUrl(nextTask.url)
    }

    private fun scheduleDetailNavPoll(attempt: Int, expectedGen: Int) {
        if (!syncEnabled || !isSyncing || !detailNavActive || expectedGen != generation) return
        val task = currentDetailTask ?: return
        detailNavPollRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!syncEnabled || !isSyncing || !detailNavActive || expectedGen != generation || currentDetailTask !== task) return@Runnable
            val orderId = task.orderId
            evaluateJavascript(PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT) { encoded ->
                if (!syncEnabled || !isSyncing || !detailNavActive || expectedGen != generation || currentDetailTask !== task) return@evaluateJavascript
                val json = WebSyncPayloadDecoder.parsePayload(encoded)
                val addr = json?.optString("shippingAddress").orEmpty().trim()
                val track = json?.optString("trackingNo").orEmpty().trim()
                val pCode = json?.optString("pickupCode").orEmpty().trim()
                val pStation = json?.optString("pickupStation").orEmpty().trim()
                val imgUrl = json?.optString("imageUrl").orEmpty().trim()
                val etaHint = json?.optString("etaHint").orEmpty().trim()
                val logisticsUrl = json?.optString("logisticsUrl").orEmpty().trim()
                val timelineComplete = json?.optBoolean("timelineComplete", platform != ShoppingPlatform.JD) ?: false
                val maxPolls = when {
                    platform == ShoppingPlatform.JD && task.needLogistics && task.isSingleLookup -> JD_SINGLE_DETAIL_NAV_MAX_POLLS
                    platform == ShoppingPlatform.JD && task.needLogistics -> JD_DETAIL_NAV_MAX_POLLS
                    singleEnrichMode -> SINGLE_DETAIL_NAV_MAX_POLLS
                    else -> DETAIL_NAV_MAX_POLLS
                }
                val patch = json?.let { WebSyncPayloadDecoder.parseDetailPatch(it, fallbackOrderNumber = orderId) }
                    ?.takeIf { it.orderNumber == orderId }
                if (platform == ShoppingPlatform.JD && task.needLogistics && !timelineComplete && attempt + 1 < maxPolls) {
                    scheduleDetailNavPoll(attempt + 1, expectedGen)
                    return@evaluateJavascript
                }
                if (platform == ShoppingPlatform.JD && task.needLogistics && timelineComplete && !task.logisticsNavigationAttempted &&
                    (track.isEmpty() || patch?.events.isNullOrEmpty())
                ) {
                    val logisticsUri = android.net.Uri.parse(logisticsUrl)
                    val logisticsHost = logisticsUri.host.orEmpty().lowercase()
                    if (logisticsUri.scheme.equals("https", ignoreCase = true) &&
                        (logisticsHost == "jd.com" || logisticsHost.endsWith(".jd.com"))
                    ) {
                        task.logisticsNavigationAttempted = true
                        loadUrl(logisticsUri.toString())
                        return@evaluateJavascript
                    }
                }
                val hasLogistics = patch != null && (patch.events.isNotEmpty() ||
                    pCode.isNotEmpty() || pStation.isNotEmpty() || etaHint.isNotEmpty())
                if (task.isSingleLookup && hasLogistics) {
                    singleEnrichLogisticsProvided[orderId] = true
                }

                val satisfied = patch != null && (!task.needAddress || addr.isNotEmpty()) &&
                    (!task.needLogistics || (track.isNotEmpty() && patch.events.isNotEmpty() && timelineComplete)) &&
                    (!task.needImage || imgUrl.isNotEmpty())
                if (!satisfied && attempt + 1 < maxPolls) {
                    scheduleDetailNavPoll(attempt + 1, expectedGen)
                    return@evaluateJavascript
                }
                // 防止已解析结果仍在落盘时，页面超时推进到下一单并接收过期回调。
                cancelDetailNavAllTimers()
                if (!satisfied) detailFailedOrderIds += orderId
                if (patch != null && (
                        patch.shippingAddress != null || patch.trackingNo != null ||
                            patch.imageUrl != null || patch.pickupCode != null ||
                            patch.pickupStation != null || patch.events.isNotEmpty() || patch.etaHint != null
                        )
                ) {
                    executeDetailParserTask(expectedGen) {
                        if (!detailNavActive || currentDetailTask !== task) return@executeDetailParserTask
                        val updated = repository.applyDetailPatches(platform, listOf(patch))
                        handler.post {
                            if (!syncEnabled || !isSyncing || expectedGen != generation || currentDetailTask !== task) return@post
                            if (updated > 0) singleEnrichUpdated[orderId] = true
                            advanceDetailNavQueue()
                        }
                    }
                } else {
                    advanceDetailNavQueue()
                }
            }
        }
        detailNavPollRunnable = runnable
        val pollDelay = if (platform == ShoppingPlatform.JD && task.needLogistics) JD_DETAIL_NAV_POLL_MS else DETAIL_NAV_POLL_MS
        handler.postDelayed(runnable, pollDelay)
    }

    private fun skipCurrentDetailNavOrder() {
        currentDetailTask?.orderId?.let { id ->
            detailFailedOrderIds += id
        }
        advanceDetailNavQueue()
    }

    private fun finishDetailPageNavigation() {
        val gen = detailNavGeneration
        val reached = detailNavReachedLimit
        val pagFailed = detailNavPaginationFailed
        val wasSingleMode = singleEnrichMode
        singleEnrichMode = false
        flushAllSingleEnrichCallbacks(defaultSuccess = false)
        resetDetailNavState()
        if (wasSingleMode) {
            handler.removeCallbacks(timeoutRunnable)
            transitionToIdle()
        } else {
            finalizeSyncSuccess(gen, reached, pagFailed)
        }
    }

    private fun buildDetailTasksForOrder(
        orderNumber: String,
        needAddress: Boolean,
        needLogistics: Boolean,
        needImage: Boolean,
        isSingleLookup: Boolean,
    ): List<DetailNavTask> {
        val detailUrl = detailUrlsByOrderId[orderNumber]?.takeIf(String::isNotBlank)
            ?: PlatformOrderPageScript.detailUrlFor(platform, orderNumber)
        val logisticsUrl = PlatformOrderPageScript.logisticsUrlFor(platform, orderNumber)
        val result = mutableListOf<DetailNavTask>()

        val sameTargetUrl = detailUrl != null && detailUrl == logisticsUrl
        if (detailUrl != null && (needAddress || needImage || (needLogistics && (logisticsUrl == null || sameTargetUrl)))) {
            result += DetailNavTask(
                orderId = orderNumber,
                url = detailUrl,
                needAddress = needAddress,
                needLogistics = needLogistics && (logisticsUrl == null || sameTargetUrl),
                needImage = needImage,
                isSingleLookup = isSingleLookup,
            )
        }
        if (needLogistics && logisticsUrl != null && !sameTargetUrl) {
            result += DetailNavTask(
                orderId = orderNumber,
                url = logisticsUrl,
                needAddress = false,
                needLogistics = true,
                needImage = false,
                isSingleLookup = isSingleLookup,
            )
        }
        return result
    }

    private fun completeSingleEnrichCallbackIfNeeded(orderNumber: String) {
        val callbacks = singleEnrichCallbacks.remove(orderNumber) ?: return
        val anyUpdated = singleEnrichUpdated.remove(orderNumber) == true
        val logisticsProvided = singleEnrichLogisticsProvided.remove(orderNumber) == true
        callbacks.forEach { cb -> runCatching { cb(anyUpdated, logisticsProvided) } }
    }

    private fun flushAllSingleEnrichCallbacks(defaultSuccess: Boolean) {
        currentDetailTask?.orderId?.let { completeSingleEnrichCallbackIfNeeded(it) }
        val keys = singleEnrichCallbacks.keys.toList()
        keys.forEach { key ->
            val callbacks = singleEnrichCallbacks.remove(key).orEmpty()
            val updated = singleEnrichUpdated.remove(key) ?: defaultSuccess
            val logisticsProvided = singleEnrichLogisticsProvided.remove(key) == true
            callbacks.forEach { cb -> runCatching { cb(updated, logisticsProvided) } }
        }
        pendingSingleEnrichRequests.clear()
        singleEnrichUpdated.clear()
        singleEnrichLogisticsProvided.clear()
    }

    private fun cancelDetailNavPollOnly() {
        detailNavPollRunnable?.let { handler.removeCallbacks(it) }
        detailNavPollRunnable = null
    }

    private fun cancelDetailNavAllTimers() {
        cancelDetailNavPollOnly()
        detailNavStepTimeoutRunnable?.let { handler.removeCallbacks(it) }
        detailNavStepTimeoutRunnable = null
    }

    private fun resetDetailNavState() {
        detailNavActive = false
        detailEnrichActive = false
        currentDetailTask = null
        detailNavQueue.clear()
        cancelDetailNavAllTimers()
    }

    private fun parseDetailPatches(array: JSONArray?): List<OrderDetailPatch> {
        if (array == null || array.length() == 0) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            val obj = array.optJSONObject(idx) ?: return@mapNotNull null
            WebSyncPayloadDecoder.parseDetailPatch(obj)
        }
    }

    private fun finalizeSyncSuccess(
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean,
    ) {
        if (!syncEnabled || !isSyncing || scanGeneration != generation) return
        handler.removeCallbacks(timeoutRunnable)
        val count = liveImportedOrderIds.size
        val discovered = discoveredOrderIds.size
        PlatformSessionStore.recordSync(context, platform, System.currentTimeMillis())
        val status = when {
            count == 0 && discovered == 0 -> "本次扫描暂无${platform.label}新订单"
            count == 0 -> "已扫描${platform.label}订单页，暂无新增数据"
            reachedLimit -> "已扫描 $count 笔最新${platform.label}订单（达到设置上限）"
            else -> "已扫描更新 $count 笔${platform.label}订单"
        }
        onStatusChanged(
            platform,
            buildString {
                append(status)
                if (unimportableOrderCount > 0) append("；$unimportableOrderCount 笔信息不完整")
                if (detailFailedOrderIds.isNotEmpty()) append("；${detailFailedOrderIds.size} 笔详情或物流未完整读取，下次自动补查")
                if (paginationFailed) append("；下一页未响应")
                if (snapshotReconciled) append("；平台删除对账完成，移除 $reconciledOrderCount 笔")
                else if (activeMode == SyncMode.FULL) append("；本轮覆盖不完整，保留未确认删除的订单")
            },
        )
        onSyncFinished(platform, detailFailedOrderIds.isEmpty())
        transitionToIdle()
    }

    private fun handleRiskChallenge() {
        val wasSingleMode = singleEnrichMode
        singleEnrichMode = false
        scanCycleActive = false
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        flushAllSingleEnrichCallbacks(defaultSuccess = false)
        resetDetailNavState()
        PlatformSessionStore.setNeedsRelogin(context, platform, true)
        onStatusChanged(platform, "${platform.label}触发安全验证，请点击重新登录完成验证")
        onAuthExpired(platform)
        if (!wasSingleMode) onSyncFinished(platform, false)
        transitionToIdle()
    }

    private fun handleConfirmedAuthFailure() {
        val wasSingleMode = singleEnrichMode
        singleEnrichMode = false
        scanCycleActive = false
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        flushAllSingleEnrichCallbacks(defaultSuccess = false)
        resetDetailNavState()
        PlatformSessionStore.setNeedsRelogin(context, platform, true)
        onStatusChanged(platform, "${platform.label}登录态已过期，请重新登录一次")
        onAuthExpired(platform)
        if (!wasSingleMode) onSyncFinished(platform, false)
        transitionToIdle()
    }

    private fun acknowledgePddBatch(orderIds: List<String>, scanGeneration: Int, onAcknowledged: () -> Unit) {
        if (orderIds.isEmpty()) {
            onAcknowledged()
            return
        }
        val ids = JSONArray(orderIds).toString()
        val script = """
            (() => {
              const sent = window.__shoppingHubPddSentOrderIds || (window.__shoppingHubPddSentOrderIds = new Set());
              $ids.forEach((id) => sent.add(id));
              return true;
            })()
        """.trimIndent()
        var callbackHandled = false
        val callbackTimeout = Runnable {
            if (callbackHandled) return@Runnable
            callbackHandled = true
            if (scanGeneration == generation && syncEnabled && scanCycleActive) onAcknowledged()
        }
        handler.postDelayed(callbackTimeout, ACK_CALLBACK_TIMEOUT_MS)
        runCatching {
            evaluateJavascript(script) { result ->
                if (callbackHandled) return@evaluateJavascript
                callbackHandled = true
                handler.removeCallbacks(callbackTimeout)
                if (scanGeneration != generation || !syncEnabled || !scanCycleActive) return@evaluateJavascript
                if (result?.trim() == "true") onAcknowledged() else scheduleScan(PAGE_POLL_DELAY_MS)
            }
        }.onFailure {
            if (!callbackHandled) {
                callbackHandled = true
                handler.removeCallbacks(callbackTimeout)
                scheduleScan(PAGE_POLL_DELAY_MS)
            }
        }
    }

    private fun scheduleScan(delayMs: Long) {
        if (syncEnabled && isSyncing && scanCycleActive) {
            handler.removeCallbacks(scanRunnable)
            handler.postDelayed(scanRunnable, delayMs)
        }
    }

    private fun cancelEnrichPoll() {
        enrichBatchToken++
        enrichPollRunnable?.let { handler.removeCallbacks(it) }
        enrichPollRunnable = null
        enrichTimeoutRunnable?.let { handler.removeCallbacks(it) }
        enrichTimeoutRunnable = null
    }

    private companion object {
        const val VIRTUAL_WIDTH_PX = 1080
        const val VIRTUAL_HEIGHT_PX = 1920
        const val INITIAL_SCAN_DELAY_MS = 750L
        const val PAGE_POLL_DELAY_MS = 750L
        const val MAX_PROGRESS_WAIT_TICKS = 4
        const val ACK_CALLBACK_TIMEOUT_MS = 5_000L
        const val EVAL_CALLBACK_TIMEOUT_MS = 6_000L
        const val PLATFORM_SYNC_TIMEOUT_MS = 60_000L
        const val SINGLE_ENRICH_TIMEOUT_MS = 24_000L
        const val EMPTY_PAGE_CHECK_LIMIT = 40
        const val GENERIC_FULL_MAX_TICKS = 14
        const val GENERIC_INCREMENTAL_MAX_TICKS = 4
        const val PDD_INCREMENTAL_MAX_PAGINATION_STEPS = 3

        const val INCREMENTAL_MAX_CAP = 50
        const val DEFAULT_UNLIMITED_FULL_CAP = 200
        const val FULL_HARD_CAP = 1000

        const val DETAIL_ENRICH_BATCH_SIZE = 3
        const val DETAIL_ENRICH_POLL_MS = 500L
        const val DETAIL_ENRICH_BATCH_TIMEOUT_MS = 30_000L
        const val DETAIL_NAV_POLL_MS = 950L
        const val DETAIL_NAV_MAX_POLLS = 10
        const val DETAIL_NAV_STEP_TIMEOUT_MS = 15_000L
        const val SINGLE_DETAIL_NAV_MAX_POLLS = 6
        const val JD_DETAIL_NAV_POLL_MS = 300L
        const val JD_DETAIL_NAV_MAX_POLLS = 42
        const val JD_SINGLE_DETAIL_NAV_MAX_POLLS = 26
        const val JD_DETAIL_NAV_STEP_TIMEOUT_MS = 18_000L
        const val JD_SINGLE_DETAIL_NAV_STEP_TIMEOUT_MS = 12_000L
        const val SINGLE_DETAIL_NAV_STEP_TIMEOUT_MS = 9_000L
    }
}
