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
    private var singleEnrichMode = false
    private var detailNavGeneration = 0
    private var detailNavReachedLimit = false
    private var detailNavPaginationFailed = false
    private var currentDetailTask: DetailNavTask? = null
    private val detailNavQueue = ArrayDeque<DetailNavTask>()
    private val pendingSingleEnrichRequests = mutableListOf<SingleEnrichRequest>()
    private val singleEnrichCallbacks = linkedMapOf<String, MutableList<(Boolean) -> Unit>>()
    private val singleEnrichUpdated = mutableMapOf<String, Boolean>()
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
    private val enrichCooldownUntilMs = ConcurrentHashMap<String, Long>()
    private var unimportableOrderCount = 0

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
                view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                if (detailNavActive) {
                    scheduleDetailNavPoll(0, detailNavGeneration)
                    return
                }
                if (!scanCycleActive) {
                    beginScanCycle()
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (!request.isForMainFrame) return
                if (detailNavActive) {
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
        onComplete: (Boolean) -> Unit,
    ) {
        val cleanNo = orderNumber.trim()
        if (cleanNo.isBlank() || platform == ShoppingPlatform.DOUYIN || platform == ShoppingPlatform.OTHER) {
            onComplete(false)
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
            onComplete(false)
            return
        }

        if (isSyncing) {
            singleEnrichCallbacks.getOrPut(cleanNo) { mutableListOf() }.add(onComplete)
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
                onStatusChanged(platform, "已扫描更新 $importedCount 笔${platform.label}订单")
                onSyncFinished(platform, true)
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
        unimportableOrderCount = 0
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
        preferredStructuredOrderIds += structuredBlockIds
        val blocks = if (structuredStateAvailable && totalOrderCount > 0) {
            val domFallback = domBlocks.filter { block ->
                PddOrderBlockMerger.orderId(block)?.let { it !in preferredStructuredOrderIds } == true
            }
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
            if (parsed.parsedCount > 0) OrderCsvImporter.parse(parsed.csv, localZone).orders else emptyList()
        } else {
            emptyList()
        }
        val canceledBatchIds = parsedBatchOrders
            .filter { it.status == OrderStatus.CANCELED }
            .map { it.displayOrderNumber() }
            .toSet()
        val eval = evaluateBatchAndFilter(parsedOrders = parsedBatchOrders)

        val validIds = if (eval.filteredCsv != null) {
            OrderCsvImporter.parse(eval.filteredCsv, localZone).orders.map { it.displayOrderNumber() }.toSet()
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
                if (id !in canceledBatchIds) discoveredOrderIds.add(id)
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
            parserExecutor.execute {
                if (scanGeneration != generation || !isSyncing) return@execute
                val imported = repository.importCsv(csv, fromWebSync = true)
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
            if (parsed.parsedCount > 0) OrderCsvImporter.parse(parsed.csv, localZone).orders else emptyList()
        } else {
            emptyList()
        }
        val eval = evaluateBatchAndFilter(batchOrders)

        batchOrders.forEach { order ->
            if (order.status != OrderStatus.CANCELED && (cutoffInstant == null || !order.createdAt.isBefore(cutoffInstant))) {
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
            parserExecutor.execute {
                if (scanGeneration != generation || !isSyncing) return@execute
                val imported = repository.importCsv(csv, fromWebSync = true)
                imported.orders.forEach { liveImportedOrderIds.add(it.id) }
            }
        }

        val count = maxOf(discoveredOrderIds.size, scanProgress.orderCount)
        onStatusChanged(platform, "正在同步${platform.label}（已识别 $count 笔）…")

        val maxTicks = if (activeMode == SyncMode.FULL) GENERIC_FULL_MAX_TICKS else GENERIC_INCREMENTAL_MAX_TICKS
        val reachedOrderCap = scanProgress.reachedLimit || discoveredOrderIds.size >= effectiveMaxOrders
        if (payload.optBoolean("emptyOrders") ||
            eval.reachedTimeCutoff ||
            eval.reachedKnownHistory ||
            reachedOrderCap ||
            scanProgress.isComplete ||
            genericScanTicks >= maxTicks
        ) {
            completeScanWithEnrich(scanGeneration, reachedOrderCap)
        } else {
            scheduleScan(PAGE_POLL_DELAY_MS)
        }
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
        scanCycleActive = false
        handler.removeCallbacks(scanRunnable)
        // 单线程串行队列保证此前所有 importCsv 已全部落盘后再查缺地址/单号订单
        val hasPendingSingle = pendingSingleEnrichRequests.isNotEmpty()
        parserExecutor.execute {
            if (!syncEnabled || !isSyncing || scanGeneration != generation) return@execute
            val nowMs = System.currentTimeMillis()
            val candidates = repository.findOrdersMissingDetails(platform, limit = DETAIL_ENRICH_MAX_ORDERS)
                .filter { id ->
                    activeMode == SyncMode.FULL || (enrichCooldownUntilMs[id] ?: 0L) <= nowMs
                }
            if ((candidates.isEmpty() && !hasPendingSingle) || platform == ShoppingPlatform.DOUYIN) {
                post {
                    flushAllSingleEnrichCallbacks(defaultSuccess = false)
                    finalizeSyncSuccess(scanGeneration, reachedLimit, paginationFailed)
                }
                return@execute
            }
            // 京东/淘宝/天猫详情页存在跨域或反爬限制，直接进入无头详情页导航提取地址与图片
            if (platform != ShoppingPlatform.PDD) {
                post {
                    continueWithDetailPageNavigationOrFinish(
                        attemptedOrderIds = candidates,
                        scanGeneration = scanGeneration,
                        reachedLimit = reachedLimit,
                        paginationFailed = paginationFailed,
                    )
                }
                return@execute
            }
            post {
                if (!syncEnabled || !isSyncing || scanGeneration != generation) return@post
                onStatusChanged(platform, "正在补全${platform.label}收货地址与物流详情…")
                runDetailEnrichPhase(candidates, scanGeneration, reachedLimit, paginationFailed)
            }
        }
    }

    private fun runDetailEnrichPhase(
        orderIds: List<String>,
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean,
    ) {
        val script = PlatformOrderPageScript.startDetailEnrichScript(platform, orderIds)
        evaluateJavascript(script) {
            if (!syncEnabled || !isSyncing || scanGeneration != generation) return@evaluateJavascript
            pollDetailEnrichResult(
                attempts = 0,
                attemptedOrderIds = orderIds,
                scanGeneration = scanGeneration,
                reachedLimit = reachedLimit,
                paginationFailed = paginationFailed,
            )
        }
    }

    private fun pollDetailEnrichResult(
        attempts: Int,
        attemptedOrderIds: List<String>,
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean,
    ) {
        if (!syncEnabled || !isSyncing || scanGeneration != generation) return
        if (attempts >= DETAIL_ENRICH_MAX_POLLS) {
            continueWithDetailPageNavigationOrFinish(
                attemptedOrderIds = attemptedOrderIds,
                scanGeneration = scanGeneration,
                reachedLimit = reachedLimit,
                paginationFailed = paginationFailed,
            )
            return
        }
        cancelEnrichPoll()
        val runnable = Runnable {
            if (!syncEnabled || !isSyncing || scanGeneration != generation) return@Runnable
            evaluateJavascript(PlatformOrderPageScript.POLL_DETAIL_ENRICH_SCRIPT) { encoded ->
                if (!syncEnabled || !isSyncing || scanGeneration != generation) return@evaluateJavascript
                val json = WebSyncPayloadDecoder.parsePayload(encoded)
                val done = json?.optBoolean("done", true) ?: true
                if (!done && attempts + 1 < DETAIL_ENRICH_MAX_POLLS) {
                    pollDetailEnrichResult(
                        attempts = attempts + 1,
                        attemptedOrderIds = attemptedOrderIds,
                        scanGeneration = scanGeneration,
                        reachedLimit = reachedLimit,
                        paginationFailed = paginationFailed,
                    )
                    return@evaluateJavascript
                }
                val patches = parseDetailPatches(json?.optJSONArray("patches"))
                parserExecutor.execute {
                    if (patches.isNotEmpty()) {
                        repository.applyDetailPatches(platform, patches)
                        patches.filter { !it.shippingAddress.isNullOrBlank() }.forEach {
                            enrichCooldownUntilMs.remove(it.orderNumber)
                        }
                    }
                    post {
                        continueWithDetailPageNavigationOrFinish(
                            attemptedOrderIds = attemptedOrderIds,
                            scanGeneration = scanGeneration,
                            reachedLimit = reachedLimit,
                            paginationFailed = paginationFailed,
                        )
                    }
                }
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
        val pendingSnapshots = pendingSingleEnrichRequests.toList()
        pendingSingleEnrichRequests.clear()
        parserExecutor.execute {
            if (!syncEnabled || !isSyncing || scanGeneration != generation) return@execute

            val tasks = mutableListOf<DetailNavTask>()
            val seenBatchOrders = hashSetOf<String>()

            pendingSnapshots.forEach { req ->
                seenBatchOrders.add(req.orderNumber)
                tasks += buildDetailTasksForOrder(
                    orderNumber = req.orderNumber,
                    needAddress = req.needAddress,
                    needLogistics = req.needLogistics,
                    needImage = req.needImage,
                    isSingleLookup = true,
                )
            }

            val stillMissing = repository.findOrdersMissingDetails(platform, limit = DETAIL_ENRICH_MAX_ORDERS)
                .filter { id -> id in attemptedOrderIds && id !in seenBatchOrders }
                .take(DETAIL_NAV_MAX_ORDERS)

            stillMissing.forEach { id ->
                val order = repository.findOrderById("ORDER-${platform.name}-$id")
                val missing = order?.let { repository.getOrderMissingInfo(it) }
                tasks += buildDetailTasksForOrder(
                    orderNumber = id,
                    needAddress = missing?.needAddress ?: true,
                    needLogistics = missing?.needLogistics ?: true,
                    needImage = missing?.needImage ?: (platform == ShoppingPlatform.JD),
                    isSingleLookup = false,
                )
            }

            if (tasks.isEmpty()) {
                val failUntil = System.currentTimeMillis() + ENRICH_FAIL_COOLDOWN_MS
                val unresolved = repository.findOrdersMissingDetails(platform, limit = DETAIL_ENRICH_MAX_ORDERS).toSet()
                attemptedOrderIds.forEach { id ->
                    if (id in unresolved) enrichCooldownUntilMs[id] = failUntil else enrichCooldownUntilMs.remove(id)
                }
                post {
                    flushAllSingleEnrichCallbacks(defaultSuccess = false)
                    finalizeSyncSuccess(scanGeneration, reachedLimit, paginationFailed)
                }
                return@execute
            }
            post {
                startDetailPageNavigation(
                    tasks = tasks,
                    scanGeneration = scanGeneration,
                    reachedLimit = reachedLimit,
                    paginationFailed = paginationFailed,
                    singleMode = false,
                )
            }
        }
    }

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
                enrichCooldownUntilMs[nextTask.orderId] = System.currentTimeMillis() + ENRICH_FAIL_COOLDOWN_MS
                advanceDetailNavQueue()
            }
        }
        detailNavStepTimeoutRunnable = stepTimeout
        handler.postDelayed(stepTimeout, DETAIL_NAV_STEP_TIMEOUT_MS)
        loadUrl(nextTask.url)
    }

    private fun scheduleDetailNavPoll(attempt: Int, expectedGen: Int) {
        if (!syncEnabled || !isSyncing || !detailNavActive || expectedGen != generation) return
        detailNavPollRunnable?.let { handler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!syncEnabled || !isSyncing || !detailNavActive || expectedGen != generation) return@Runnable
            val task = currentDetailTask ?: return@Runnable
            val orderId = task.orderId
            evaluateJavascript(PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT) { encoded ->
                if (!syncEnabled || !isSyncing || !detailNavActive || expectedGen != generation) return@evaluateJavascript
                val json = WebSyncPayloadDecoder.parsePayload(encoded)
                val addr = json?.optString("shippingAddress").orEmpty().trim()
                val track = json?.optString("trackingNo").orEmpty().trim()
                val pCode = json?.optString("pickupCode").orEmpty().trim()
                val pStation = json?.optString("pickupStation").orEmpty().trim()
                val imgUrl = json?.optString("imageUrl").orEmpty().trim()
                val eventsArray = json?.optJSONArray("events")
                val hasEvents = eventsArray != null && eventsArray.length() > 0

                val satisfied = (!task.needAddress || addr.isNotEmpty()) &&
                    (!task.needLogistics || track.isNotEmpty() || hasEvents || pCode.isNotEmpty()) &&
                    (!task.needImage || imgUrl.isNotEmpty())

                if (!satisfied && attempt + 1 < DETAIL_NAV_MAX_POLLS) {
                    scheduleDetailNavPoll(attempt + 1, expectedGen)
                    return@evaluateJavascript
                }
                val patch = json?.let { WebSyncPayloadDecoder.parseDetailPatch(it, fallbackOrderNumber = orderId) }
                if (patch != null && (
                        patch.shippingAddress != null || patch.trackingNo != null ||
                            patch.imageUrl != null || patch.pickupCode != null ||
                            patch.pickupStation != null || patch.events.isNotEmpty() || patch.etaHint != null
                        )
                ) {
                    if (patch.shippingAddress != null && (patch.trackingNo != null || patch.events.isNotEmpty())) {
                        enrichCooldownUntilMs.remove(orderId)
                    } else {
                        enrichCooldownUntilMs[orderId] = System.currentTimeMillis() + ENRICH_FAIL_COOLDOWN_MS
                    }
                    parserExecutor.execute {
                        val updated = repository.applyDetailPatches(platform, listOf(patch))
                        if (updated > 0) {
                            singleEnrichUpdated[orderId] = true
                        }
                        post { advanceDetailNavQueue() }
                    }
                } else {
                    enrichCooldownUntilMs[orderId] = System.currentTimeMillis() + ENRICH_FAIL_COOLDOWN_MS
                    advanceDetailNavQueue()
                }
            }
        }
        detailNavPollRunnable = runnable
        handler.postDelayed(runnable, DETAIL_NAV_POLL_MS)
    }

    private fun skipCurrentDetailNavOrder() {
        currentDetailTask?.orderId?.let { id ->
            enrichCooldownUntilMs[id] = System.currentTimeMillis() + ENRICH_FAIL_COOLDOWN_MS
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
        callbacks.forEach { cb -> runCatching { cb(anyUpdated) } }
    }

    private fun flushAllSingleEnrichCallbacks(defaultSuccess: Boolean) {
        currentDetailTask?.orderId?.let { completeSingleEnrichCallbackIfNeeded(it) }
        val keys = singleEnrichCallbacks.keys.toList()
        keys.forEach { key ->
            val callbacks = singleEnrichCallbacks.remove(key).orEmpty()
            val updated = singleEnrichUpdated.remove(key) ?: defaultSuccess
            callbacks.forEach { cb -> runCatching { cb(updated) } }
        }
        pendingSingleEnrichRequests.clear()
        singleEnrichUpdated.clear()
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
                if (paginationFailed) append("；下一页未响应")
            },
        )
        onSyncFinished(platform, true)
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
        enrichPollRunnable?.let { handler.removeCallbacks(it) }
        enrichPollRunnable = null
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

        const val DETAIL_ENRICH_MAX_ORDERS = 12
        const val DETAIL_ENRICH_POLL_MS = 500L
        const val DETAIL_ENRICH_MAX_POLLS = 10
        const val DETAIL_NAV_MAX_ORDERS = 8
        const val DETAIL_NAV_POLL_MS = 950L
        const val DETAIL_NAV_MAX_POLLS = 6
        const val DETAIL_NAV_STEP_TIMEOUT_MS = 9_000L
        const val ENRICH_FAIL_COOLDOWN_MS = 10 * 60_000L
    }
}
