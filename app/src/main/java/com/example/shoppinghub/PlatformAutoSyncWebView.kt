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
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * Headless WebView order sync engine shared across the application process.
 * Supports full initial syncs, fast incremental background refreshes, real-time batch flushing,
 * anti-false-positive session checks, and idle power saving.
 */
class PlatformAutoSyncWebView(
    context: Context,
    private val repository: LocalOrderRepository,
    private val onStatusChanged: (ShoppingPlatform, String) -> Unit,
    private val onAuthExpired: (ShoppingPlatform) -> Unit = {},
    private val onSyncFinished: (ShoppingPlatform, Boolean) -> Unit = { _, _ -> },
    private val onIdle: () -> Unit = {},
) : WebView(context.applicationContext) {

    private data class QueuedSync(
        val platform: ShoppingPlatform,
        val mode: SyncMode,
    )

    private val handler = Handler(Looper.getMainLooper())
    private val parserExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "shoppinghub-platform-sync").apply { isDaemon = true }
    }
    private val scanRunnable = Runnable { scanCurrentPlatform() }
    private val timeoutRunnable = Runnable { handleSyncTimeout() }
    private val syncQueue = ArrayDeque<QueuedSync>()

    private var activePlatform: ShoppingPlatform? = null
    private var activeMode: SyncMode = SyncMode.INCREMENTAL
    private var syncEnabled = false
    private var scanCycleActive = false
    private var evaluationPending = false
    private var mainFrameLoadFailed = false
    private var generation = 0
    private var consecutiveAuthFailures = 0
    private var autoNavAttempts = 0
    private var lastAutoNavAtMs = 0L
    private var emptyPageChecks = 0
    private var genericScanTicks = 0
    private var pddPaginationSteps = 0
    private var accumulator = WebOrderScanAccumulator()
    private val preferredStructuredOrderIds = mutableSetOf<String>()
    private val structuredOrdersById = linkedMapOf<String, StructuredWebOrder>()
    private val flushedGenericHashes = mutableMapOf<String, Int>()
    private val flushedPddHashes = mutableMapOf<String, Int>()
    private val liveImportedOrderIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var unimportableOrderCount = 0

    init {
        PlatformWebConfig.configure(this)
        // Provide a realistic virtual viewport for headless rendering and scroll calculations.
        measure(
            MeasureSpec.makeMeasureSpec(VIRTUAL_WIDTH_PX, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(VIRTUAL_HEIGHT_PX, MeasureSpec.EXACTLY),
        )
        layout(0, 0, VIRTUAL_WIDTH_PX, VIRTUAL_HEIGHT_PX)

        webChromeClient = WebChromeClient()
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target = activePlatform ?: ShoppingPlatform.PDD
                return PlatformWebConfig.shouldOverrideUrlLoading(view, request, target)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                mainFrameLoadFailed = false
                if (syncEnabled && activePlatform != null && url != "about:blank") {
                    generation++
                    scanCycleActive = false
                    evaluationPending = false
                    handler.removeCallbacks(scanRunnable)
                    view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (mainFrameLoadFailed) return
                if (syncEnabled && activePlatform != null) {
                    view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                    if (!scanCycleActive) {
                        beginScanCycle()
                    }
                }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) reportMainFrameLoadFailure()
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                response: WebResourceResponse,
            ) {
                if (request.isForMainFrame && response.statusCode >= 400) reportMainFrameLoadFailure()
            }
        }
        isFocusable = false
        isFocusableInTouchMode = false
        isClickable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun isBusy(): Boolean = activePlatform != null || syncQueue.isNotEmpty()

    fun enqueueSync(
        platform: ShoppingPlatform,
        mode: SyncMode,
        prioritize: Boolean = false,
    ) {
        syncEnabled = true
        onResume()
        runCatching { CookieManager.getInstance().flush() }

        if (activePlatform == platform) {
            if (prioritize) {
                activeMode = mode
                generation++
                scanCycleActive = false
                evaluationPending = false
                handler.removeCallbacks(scanRunnable)
                loadPlatformOrderPage(platform)
            } else if (mode == SyncMode.FULL && activeMode != SyncMode.FULL) {
                activeMode = SyncMode.FULL
            }
            return
        }

        val existingIndex = syncQueue.indexOfFirst { it.platform == platform }
        if (existingIndex >= 0) {
            val existing = syncQueue.elementAt(existingIndex)
            val upgradedMode = if (existing.mode == SyncMode.FULL || mode == SyncMode.FULL) SyncMode.FULL else mode
            syncQueue.removeAt(existingIndex)
            val entry = QueuedSync(platform, upgradedMode)
            if (prioritize) syncQueue.addFirst(entry) else syncQueue.addLast(entry)
        } else {
            val entry = QueuedSync(platform, mode)
            if (prioritize) syncQueue.addFirst(entry) else syncQueue.addLast(entry)
        }

        if (activePlatform == null) {
            startNextPlatform()
        } else if (prioritize) {
            onStatusChanged(platform, "已加入优先同步队列…")
        }
    }

    fun cancelPlatform(platform: ShoppingPlatform) {
        syncQueue.removeAll { it.platform == platform }
        if (activePlatform == platform) {
            generation++
            scanCycleActive = false
            evaluationPending = false
            handler.removeCallbacks(scanRunnable)
            handler.removeCallbacks(timeoutRunnable)
            activePlatform = null
            stopLoading()
            startNextPlatform()
        }
    }

    fun pauseSync() {
        syncEnabled = false
        generation++
        scanCycleActive = false
        evaluationPending = false
        activePlatform = null
        syncQueue.clear()
        handler.removeCallbacksAndMessages(null)
        stopLoading()
        loadUrl("about:blank")
        onPause()
    }

    fun dispose() {
        pauseSync()
        generation++
        handler.removeCallbacksAndMessages(null)
        removeAllViews()
        destroy()
        parserExecutor.shutdown()
    }

    private fun startNextPlatform() {
        if (!syncEnabled) return
        val next = syncQueue.removeFirstOrNull()
        if (next == null) {
            activePlatform = null
            handler.removeCallbacks(timeoutRunnable)
            stopLoading()
            loadUrl("about:blank")
            onPause()
            onIdle()
            return
        }
        activePlatform = next.platform
        activeMode = next.mode
        autoNavAttempts = 0
        lastAutoNavAtMs = 0L
        consecutiveAuthFailures = 0
        loadPlatformOrderPage(next.platform)
    }

    private fun loadPlatformOrderPage(platform: ShoppingPlatform) {
        if (!syncEnabled) return
        mainFrameLoadFailed = false
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        handler.postDelayed(timeoutRunnable, PLATFORM_SYNC_TIMEOUT_MS)
        scanCycleActive = false
        evaluationPending = false
        onStatusChanged(platform, "后台正在同步${platform.label}订单…")
        onResume()
        loadUrl(PlatformOrderPageScript.ORDER_URLS[platform] ?: PddOrderPageScript.ORDER_URL)
    }

    private fun handleSyncTimeout() {
        val platform = activePlatform ?: return
        val currentGen = generation
        generation++
        scanCycleActive = false
        evaluationPending = false
        handler.removeCallbacks(scanRunnable)
        if (currentGen >= 0) {
            onStatusChanged(platform, "${platform.label}同步超时，稍后将自动重试")
            onSyncFinished(platform, false)
        }
        activePlatform = null
        startNextPlatform()
    }

    private fun reportMainFrameLoadFailure() {
        val platform = activePlatform ?: return
        mainFrameLoadFailed = true
        generation++
        scanCycleActive = false
        evaluationPending = false
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        onStatusChanged(platform, "${platform.label}订单页连接失败，联网后自动重试")
        onSyncFinished(platform, false)
        activePlatform = null
        startNextPlatform()
    }

    private fun beginScanCycle() {
        val platform = activePlatform ?: return
        generation++
        val idleRounds = when {
            platform == ShoppingPlatform.PDD && activeMode == SyncMode.FULL -> 5
            platform == ShoppingPlatform.PDD -> 2
            activeMode == SyncMode.FULL -> 3
            else -> 2
        }
        accumulator = WebOrderScanAccumulator(idleBottomRoundsToFinish = idleRounds)
        preferredStructuredOrderIds.clear()
        structuredOrdersById.clear()
        flushedGenericHashes.clear()
        flushedPddHashes.clear()
        liveImportedOrderIds.clear()
        unimportableOrderCount = 0
        emptyPageChecks = 0
        genericScanTicks = 0
        pddPaginationSteps = 0
        evaluationPending = false
        scanCycleActive = true
        onStatusChanged(platform, "后台正在同步${platform.label}订单…")
        handler.removeCallbacks(scanRunnable)
        handler.postDelayed(scanRunnable, INITIAL_SCAN_DELAY_MS)
    }

    private fun scanCurrentPlatform() {
        val platform = activePlatform ?: return
        if (!syncEnabled || !scanCycleActive || evaluationPending) return
        if (progress < 100) {
            scheduleScan(PAGE_POLL_DELAY_MS)
            return
        }

        val scanGeneration = generation
        evaluationPending = true
        val evalTimeoutRunnable = Runnable {
            if (scanGeneration == generation && activePlatform == platform && evaluationPending && syncEnabled && scanCycleActive) {
                evaluationPending = false
                scheduleScan(PAGE_POLL_DELAY_MS)
            }
        }
        handler.postDelayed(evalTimeoutRunnable, EVAL_CALLBACK_TIMEOUT_MS)
        val script = PlatformOrderPageScript.scanScriptFor(platform, autoScroll = true)
        evaluateJavascript(script) { encoded ->
            handler.removeCallbacks(evalTimeoutRunnable)
            if (scanGeneration != generation || activePlatform != platform) return@evaluateJavascript
            evaluationPending = false
            if (!syncEnabled || !scanCycleActive) return@evaluateJavascript

            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            if (payload == null) {
                onStatusChanged(platform, "正在读取${platform.label}订单页…")
                scheduleScan(PAGE_POLL_DELAY_MS)
                return@evaluateJavascript
            }

            if (platform == ShoppingPlatform.PDD) {
                handlePddScanPayload(platform, payload, scanGeneration)
            } else {
                handleGenericScanPayload(platform, payload, scanGeneration)
            }
        }
    }

    private fun handlePddScanPayload(
        platform: ShoppingPlatform,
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
        val hasCookie = PlatformWebConfig.hasPlatformSessionCookie(platform)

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
                handleConfirmedAuthFailure(platform)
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
                activePlatform = null
                startNextPlatform()
                return
            }
            scheduleScan(PAGE_POLL_DELAY_MS)
            return
        }
        emptyPageChecks = 0

        if (payload.optBoolean("paginationTriggered")) {
            pddPaginationSteps++
        }
        val loading = payload.optBoolean("loading") || payload.optBoolean("paginationTriggered")
        val progress = accumulator.addBatch(
            blocks = blocks,
            atBottom = payload.optBoolean("atBottom"),
            isLoading = loading,
            contentExtent = payload.optInt("contentExtent", -1).takeIf { it >= 0 },
            preferredOrderIds = structuredBlockIds,
        )
        val representedIds = blocks.mapNotNullTo(hashSetOf(), PddOrderBlockMerger::orderId)
        unimportableOrderCount += batchOrderIds.count { it !in representedIds }

        flushPddBatchIncremental(blocks, scanGeneration)
        onStatusChanged(platform, "已实时发现 ${progress.orderCount} 笔拼多多订单…")

        val reachedIncrementalCap = activeMode == SyncMode.INCREMENTAL &&
            pddPaginationSteps >= PDD_INCREMENTAL_MAX_PAGINATION_STEPS &&
            progress.orderCount > 0

        acknowledgePddBatch(batchOrderIds, scanGeneration) {
            when {
                payload.optBoolean("paginationFailed") ->
                    completePddScan(scanGeneration, progress.reachedLimit, paginationFailed = true)
                progress.isComplete || reachedIncrementalCap ->
                    completePddScan(scanGeneration, progress.reachedLimit)
                else -> scheduleScan(PAGE_POLL_DELAY_MS)
            }
        }
    }

    private fun handleGenericScanPayload(
        platform: ShoppingPlatform,
        payload: JSONObject,
        scanGeneration: Int,
    ) {
        val isLoginPage = payload.optBoolean("isLoginPage")
        val loginRequired = payload.optBoolean("loginRequired")
        val isOrderPage = payload.optBoolean("orderPage")
        val authenticated = payload.optBoolean("authenticated")
        val loggedIn = payload.optBoolean("loggedIn")
        val hasCookie = PlatformWebConfig.hasPlatformSessionCookie(platform)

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
                activePlatform = null
                startNextPlatform()
                return
            }
            consecutiveAuthFailures++
            if (SyncPolicy.shouldConfirmAuthFailure(consecutiveAuthFailures)) {
                handleConfirmedAuthFailure(platform)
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

        val structuredBatch = WebSyncPayloadDecoder.readStructuredOrders(payload)
        structuredBatch.forEach { structuredOrdersById[it.orderId] = it }
        val domBlocks = WebSyncPayloadDecoder.readStringArray(payload, "blocks")
        val progress = accumulator.addBatch(
            blocks = domBlocks,
            atBottom = payload.optBoolean("atBottom"),
            isLoading = payload.optBoolean("loading"),
            contentExtent = payload.optInt("contentExtent", -1).takeIf { it >= 0 },
        )

        flushGenericBatchIncremental(platform, structuredBatch, domBlocks, scanGeneration)
        val count = maxOf(structuredOrdersById.size, progress.orderCount)
        onStatusChanged(platform, "后台正在同步${platform.label}（已识别 $count 笔）…")

        val maxTicks = if (activeMode == SyncMode.FULL) GENERIC_FULL_MAX_TICKS else GENERIC_INCREMENTAL_MAX_TICKS
        if (payload.optBoolean("emptyOrders") || progress.isComplete || genericScanTicks >= maxTicks) {
            completeGenericScan(platform, scanGeneration)
        } else {
            scheduleScan(PAGE_POLL_DELAY_MS)
        }
    }

    private fun handleConfirmedAuthFailure(platform: ShoppingPlatform) {
        scanCycleActive = false
        handler.removeCallbacks(scanRunnable)
        handler.removeCallbacks(timeoutRunnable)
        PlatformSessionStore.setNeedsRelogin(context, platform, true)
        onStatusChanged(platform, "${platform.label}登录态已过期，请重新登录一次")
        onAuthExpired(platform)
        onSyncFinished(platform, false)
        activePlatform = null
        startNextPlatform()
    }

    private fun flushPddBatchIncremental(blocks: List<String>, scanGeneration: Int) {
        val changed = blocks.filter { block ->
            val id = PddOrderBlockMerger.orderId(block) ?: return@filter false
            val hash = block.hashCode()
            if (flushedPddHashes[id] == hash) return@filter false
            flushedPddHashes[id] = hash
            true
        }
        if (changed.isEmpty()) return
        parserExecutor.execute {
            if (scanGeneration != generation) return@execute
            val parsed = WebOrderPageParser.parse(ShoppingPlatform.PDD, changed, ZoneId.systemDefault())
            if (parsed.parsedCount > 0) {
                val imported = repository.importCsv(parsed.csv, fromWebSync = true)
                imported.orders.forEach { liveImportedOrderIds.add(it.id) }
            }
        }
    }

    private fun flushGenericBatchIncremental(
        platform: ShoppingPlatform,
        structuredBatch: List<StructuredWebOrder>,
        domBlocks: List<String>,
        scanGeneration: Int,
    ) {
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
        if (changedStructured.isEmpty() && changedDom.isEmpty()) return
        parserExecutor.execute {
            if (scanGeneration != generation) return@execute
            val parsed = WebOrderPageParser.parseCombined(
                platform = platform,
                structuredOrders = changedStructured,
                domBlocks = changedDom,
                zoneId = ZoneId.systemDefault(),
            )
            if (parsed.parsedCount > 0) {
                val imported = repository.importCsv(parsed.csv, fromWebSync = true)
                imported.orders.forEach { liveImportedOrderIds.add(it.id) }
            }
        }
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

    private fun completePddScan(
        scanGeneration: Int,
        reachedLimit: Boolean,
        paginationFailed: Boolean = false,
    ) {
        scanCycleActive = false
        handler.removeCallbacks(timeoutRunnable)
        val blocks = accumulator.snapshot()
        parserExecutor.execute {
            val parsed = WebOrderPageParser.parse(ShoppingPlatform.PDD, blocks, ZoneId.systemDefault())
            val imported = if (parsed.parsedCount > 0) repository.importCsv(parsed.csv, fromWebSync = true) else null
            imported?.orders?.forEach { liveImportedOrderIds.add(it.id) }
            val syncAt = System.currentTimeMillis()
            if (parsed.parsedCount > 0 || blocks.isEmpty()) {
                PlatformSessionStore.recordSync(context, ShoppingPlatform.PDD, syncAt)
            }

            post {
                if (!syncEnabled || scanGeneration != generation) return@post
                val count = liveImportedOrderIds.size
                val status = when {
                    count == 0 && blocks.isEmpty() -> "后台自动同步中 · 暂无拼多多订单"
                    count == 0 -> "已读取拼多多订单页，暂无可识别新数据"
                    reachedLimit -> "已同步 $count 笔拼多多订单（达到单轮上限）"
                    else -> "后台自动同步 · 已更新 $count 笔拼多多订单"
                }
                onStatusChanged(
                    ShoppingPlatform.PDD,
                    buildString {
                        append(status)
                        if (unimportableOrderCount > 0) append("；$unimportableOrderCount 笔信息不完整")
                        if (paginationFailed) append("；下一页未响应")
                    },
                )
                onSyncFinished(ShoppingPlatform.PDD, true)
                activePlatform = null
                startNextPlatform()
            }
        }
    }

    private fun completeGenericScan(platform: ShoppingPlatform, scanGeneration: Int) {
        scanCycleActive = false
        handler.removeCallbacks(timeoutRunnable)
        val structured = structuredOrdersById.values.toList()
        val domBlocks = accumulator.snapshot()
        parserExecutor.execute {
            val parsed = WebOrderPageParser.parseCombined(platform, structured, domBlocks, ZoneId.systemDefault())
            val imported = if (parsed.parsedCount > 0) repository.importCsv(parsed.csv, fromWebSync = true) else null
            imported?.orders?.forEach { liveImportedOrderIds.add(it.id) }
            PlatformSessionStore.recordSync(context, platform, System.currentTimeMillis())

            post {
                if (!syncEnabled || scanGeneration != generation) return@post
                val count = liveImportedOrderIds.size
                val status = when {
                    count > 0 -> "后台自动同步 · 已更新 $count 笔${platform.label}订单"
                    structured.isEmpty() && domBlocks.isEmpty() -> "后台自动同步中 · 暂无${platform.label}订单"
                    else -> "已读取${platform.label}订单页，暂无可识别新数据"
                }
                onStatusChanged(platform, status)
                onSyncFinished(platform, true)
                activePlatform = null
                startNextPlatform()
            }
        }
    }

    private fun scheduleScan(delayMs: Long) {
        if (syncEnabled && scanCycleActive) {
            handler.removeCallbacks(scanRunnable)
            handler.postDelayed(scanRunnable, delayMs)
        }
    }

    private companion object {
        const val VIRTUAL_WIDTH_PX = 1080
        const val VIRTUAL_HEIGHT_PX = 1920
        const val INITIAL_SCAN_DELAY_MS = 900L
        const val PAGE_POLL_DELAY_MS = 1_000L
        const val ACK_CALLBACK_TIMEOUT_MS = 5_000L
        const val EVAL_CALLBACK_TIMEOUT_MS = 6_000L
        const val PLATFORM_SYNC_TIMEOUT_MS = 45_000L
        const val EMPTY_PAGE_CHECK_LIMIT = 45
        const val GENERIC_FULL_MAX_TICKS = 12
        const val GENERIC_INCREMENTAL_MAX_TICKS = 4
        const val PDD_INCREMENTAL_MAX_PAGINATION_STEPS = 3
    }
}