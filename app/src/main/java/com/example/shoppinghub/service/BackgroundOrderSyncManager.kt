package com.example.shoppinghub.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import com.example.shoppinghub.PlatformAutoSyncWebView
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.integration.SyncMode
import com.example.shoppinghub.data.integration.SyncPolicy
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.EnumMap

data class BackgroundSyncState(
    val connectedPlatforms: Set<ShoppingPlatform>,
    val syncStatuses: Map<ShoppingPlatform, String>,
    val lastSyncAt: Map<ShoppingPlatform, Long>,
    val needsRelogin: Set<ShoppingPlatform>,
    val activePlatforms: Set<ShoppingPlatform>,
    val backgroundSyncEnabled: Boolean,
    val syncIntervalMs: Long,
    val serviceRunning: Boolean,
) {
    val activePlatform: ShoppingPlatform?
        get() = activePlatforms.firstOrNull()
}

/**
 * 进程级多平台并行无头 WebView 同步管理器。
 * 每个平台持有独立的 PlatformAutoSyncWebView 工作实例以并行抓取订单，
 * 共用同一淘宝域名的淘宝/天猫同时触发时轻微错峰以防风控滑块。
 */
class BackgroundOrderSyncManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val repository = LocalOrderRepository.getInstance(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val syncWorkers = EnumMap<ShoppingPlatform, PlatformAutoSyncWebView>(ShoppingPlatform::class.java)
    private val pendingStaggerRunnables = EnumMap<ShoppingPlatform, Runnable>(ShoppingPlatform::class.java)
    private var periodicLoopActive = false
    private val activeLoginTokens = linkedSetOf<String>()
    private val interactiveLoginActive: Boolean
        get() = activeLoginTokens.isNotEmpty()
    private val lastNotificationSyncAt = mutableMapOf<ShoppingPlatform, Long>()
    private var lastAppResumeScanAtMs = 0L
    private val oneShotCallbacks = mutableListOf<() -> Unit>()

    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<BackgroundSyncState> = _state.asStateFlow()

    private val periodicTickRunnable = object : Runnable {
        override fun run() {
            if (!periodicLoopActive) return
            val snapshot = _state.value
            if (snapshot.backgroundSyncEnabled &&
                !interactiveLoginActive &&
                snapshot.connectedPlatforms.isNotEmpty()
            ) {
                triggerDueSyncs(forceImmediate = false)
            }
            mainHandler.postDelayed(this, _state.value.syncIntervalMs)
        }
    }

    private val oneShotSafetyTimeoutRunnable = Runnable {
        completeOneShotCallbacks()
    }

    fun acquireInteractiveLogin(token: String) {
        runOnMain {
            activeLoginTokens.add(token)
            pauseAllWorkersLocked()
            _state.update { it.copy(activePlatforms = emptySet()) }
        }
    }

    fun releaseInteractiveLogin(token: String, resumeDueSyncs: Boolean = true) {
        runOnMain {
            val removed = activeLoginTokens.remove(token)
            if (!removed) return@runOnMain
            if (activeLoginTokens.isEmpty() &&
                resumeDueSyncs &&
                _state.value.backgroundSyncEnabled &&
                _state.value.connectedPlatforms.isNotEmpty()
            ) {
                triggerDueSyncs(forceImmediate = false)
            }
        }
    }

    fun setServiceRunning(running: Boolean) {
        _state.update { it.copy(serviceRunning = running) }
    }

    fun startPeriodicLoop() {
        // 同步策略已调整为“每次进入购齐软件时自动扫描”，不再启动后台常驻定时轮询
        stopPeriodicLoop()
    }

    fun stopPeriodicLoop() {
        runOnMain {
            periodicLoopActive = false
            mainHandler.removeCallbacks(periodicTickRunnable)
        }
    }

    fun onPlatformConnected(platform: ShoppingPlatform, immediateFullSync: Boolean = true) {
        if (platform !in ShoppingPlatform.syncablePlatforms) return
        PlatformSessionStore.markConnected(appContext, platform)
        refreshFromStore()
        OrderAutoSyncService.syncServiceState(appContext)
        if (immediateFullSync) {
            syncPlatformNow(platform, forceFull = true)
        }
    }

    fun disconnectPlatform(platform: ShoppingPlatform) {
        PlatformSessionStore.disconnect(appContext, platform)
        runOnMain {
            cancelStagger(platform)
            syncWorkers.remove(platform)?.dispose()
            _state.update { current ->
                current.copy(activePlatforms = current.activePlatforms - platform)
            }
            refreshFromStore()
            if (_state.value.connectedPlatforms.isEmpty()) {
                stopPeriodicLoop()
                pauseAllWorkersLocked()
            }
        }
        OrderAutoSyncService.syncServiceState(appContext)
    }

    fun setBackgroundSyncEnabled(enabled: Boolean) {
        PlatformSessionStore.setBackgroundSyncEnabled(appContext, enabled)
        _state.update { it.copy(backgroundSyncEnabled = enabled) }
        runOnMain {
            stopPeriodicLoop()
            if (!enabled) {
                pauseAllWorkersLocked()
                _state.update { it.copy(activePlatforms = emptySet()) }
            } else if (_state.value.connectedPlatforms.isNotEmpty() && !interactiveLoginActive) {
                syncAllConnectedNow(forceFull = false, prioritize = false)
            }
        }
        OrderAutoSyncService.syncServiceState(appContext)
    }

    fun setSyncIntervalMs(intervalMs: Long) {
        PlatformSessionStore.setSyncIntervalMs(appContext, intervalMs)
        val saved = PlatformSessionStore.syncIntervalMs(appContext)
        _state.update { it.copy(syncIntervalMs = saved) }
    }

    fun onAppResumed() {
        refreshFromStore()
        OrderAutoSyncService.syncServiceState(appContext)
        val snapshot = _state.value
        if (snapshot.connectedPlatforms.isNotEmpty() && snapshot.backgroundSyncEnabled && !interactiveLoginActive) {
            val now = System.currentTimeMillis()
            if (now - lastAppResumeScanAtMs >= APP_RESUME_SCAN_DEBOUNCE_MS) {
                lastAppResumeScanAtMs = now
                syncAllConnectedNow(forceFull = false, prioritize = false)
            }
        }
    }

    fun syncPlatformNow(platform: ShoppingPlatform, forceFull: Boolean = true) {
        runOnMain {
            if (platform !in ShoppingPlatform.syncablePlatforms) return@runOnMain
            if (!PlatformSessionStore.isConnected(appContext, platform)) return@runOnMain
            if (interactiveLoginActive) return@runOnMain
            if (!isNetworkAvailable()) {
                updatePlatformStatus(platform, "当前无网络，联网后自动同步")
                return@runOnMain
            }
            val mode = SyncPolicy.resolveSyncMode(
                lastSyncAt = PlatformSessionStore.lastSyncAt(appContext, platform),
                forceFull = forceFull,
            )
            launchWorkerSync(platform, mode, prioritize = true, delayMs = 0L)
        }
    }

    /** 静默调度单笔订单的平台详情页与物流轨迹页补全查询，供打开订单详情或手动查询时自动调用。 */
    fun enrichOrderDetailsInBackground(
        order: Order,
        refreshLogistics: Boolean = false,
        onComplete: (Boolean, Boolean, String, Boolean) -> Unit,
    ) {
        runOnMain {
            val platform = order.platform
            val orderNo = order.displayOrderNumber().trim()
            if (platform !in ShoppingPlatform.syncablePlatforms || platform == ShoppingPlatform.DOUYIN) {
                onComplete(false, false, "${platform.label}不支持自动网页详情同步", false)
                return@runOnMain
            }
            if (!PlatformSessionStore.isConnected(appContext, platform)) {
                onComplete(false, false, "${platform.label}未连接网页自动同步", false)
                return@runOnMain
            }
            if (interactiveLoginActive) {
                onComplete(false, false, "正在进行登录操作，请稍后再试", false)
                return@runOnMain
            }
            if (!isNetworkAvailable()) {
                onComplete(false, false, "当前无网络连接", false)
                return@runOnMain
            }
            if (orderNo.isBlank() ||
                orderNo.startsWith("AUTO-") ||
                orderNo.startsWith("TRACK-") ||
                orderNo.startsWith("PICKUP-")
            ) {
                onComplete(false, false, "缺少正式平台订单号，无法从平台补全详情", false)
                return@runOnMain
            }

            val missing = repository.getOrderMissingInfo(order)
            var finished = false
            val safetyTimeout = Runnable {
                if (!finished) {
                    finished = true
                    onComplete(false, false, "平台详情查询超时", true)
                }
            }
            mainHandler.postDelayed(safetyTimeout, SINGLE_ENRICH_SAFETY_TIMEOUT_MS)

            _state.update { it.copy(activePlatforms = it.activePlatforms + platform) }
            ensureWorker(platform).enrichSingleOrder(
                orderNumber = orderNo,
                needAddress = missing.needAddress,
                needLogistics = missing.needLogistics || refreshLogistics,
                needImage = missing.needImage,
            ) { updated, logisticsProvided ->
                if (!finished) {
                    finished = true
                    mainHandler.removeCallbacks(safetyTimeout)
                    val msg = if (updated) {
                        "已自动从${platform.label}补全详情与物流信息"
                    } else {
                        "暂未从${platform.label}获取到新的详情或物流"
                    }
                    onComplete(updated, logisticsProvided, msg, false)
                }
            }
        }
    }

    fun syncAllConnectedNow(forceFull: Boolean = false, prioritize: Boolean = true) {
        runOnMain {
            if (interactiveLoginActive) return@runOnMain
            val connected = PlatformSessionStore.connectedPlatforms(appContext)
            if (connected.isEmpty()) return@runOnMain
            if (!isNetworkAvailable()) {
                connected.forEach { updatePlatformStatus(it, "当前无网络，联网后自动同步") }
                return@runOnMain
            }
            val targets = connected
                .filter { !PlatformSessionStore.needsRelogin(appContext, it) }
                .map { platform ->
                    val mode = SyncPolicy.resolveSyncMode(
                        lastSyncAt = PlatformSessionStore.lastSyncAt(appContext, platform),
                        forceFull = forceFull,
                    )
                    platform to mode
                }
            launchParallelBatch(targets, prioritize = prioritize)
        }
    }

    fun triggerDueSyncs(forceImmediate: Boolean = false) {
        runOnMain {
            if (interactiveLoginActive) return@runOnMain
            val snapshot = _state.value
            if (!snapshot.backgroundSyncEnabled && !forceImmediate) return@runOnMain
            val connected = PlatformSessionStore.connectedPlatforms(appContext)
            if (connected.isEmpty()) return@runOnMain
            if (!isNetworkAvailable()) {
                connected.forEach { platform ->
                    if (!PlatformSessionStore.needsRelogin(appContext, platform)) {
                        updatePlatformStatus(platform, "等待网络连接后自动同步")
                    }
                }
                return@runOnMain
            }

            val now = System.currentTimeMillis()
            val interval = PlatformSessionStore.syncIntervalMs(appContext)
            val targets = connected.mapNotNull { platform ->
                val needsRelogin = PlatformSessionStore.needsRelogin(appContext, platform)
                val lastSync = PlatformSessionStore.lastSyncAt(appContext, platform)
                val isDue = if (forceImmediate) {
                    !needsRelogin
                } else {
                    SyncPolicy.isSyncDue(
                        isConnected = true,
                        needsRelogin = needsRelogin,
                        lastSyncAt = lastSync,
                        nowMillis = now,
                        intervalMs = interval,
                    )
                }
                if (isDue) {
                    platform to SyncPolicy.resolveSyncMode(lastSync, forceFull = false)
                } else {
                    null
                }
            }
            launchParallelBatch(targets)
        }
    }

    fun onOrderNotificationCaptured(platform: ShoppingPlatform) {
        // 同步策略已改为每次进入购齐软件时扫描同步，不在后台监听通知时拉起无头 WebView 扫描
    }

    fun runOneShotBackgroundSync(onComplete: () -> Unit) {
        runOnMain {
            val connected = PlatformSessionStore.connectedPlatforms(appContext)
            if (connected.isEmpty() ||
                !PlatformSessionStore.isBackgroundSyncEnabled(appContext) ||
                interactiveLoginActive ||
                !isNetworkAvailable()
            ) {
                onComplete()
                return@runOnMain
            }

            oneShotCallbacks += onComplete
            mainHandler.removeCallbacks(oneShotSafetyTimeoutRunnable)
            mainHandler.postDelayed(oneShotSafetyTimeoutRunnable, ONE_SHOT_TIMEOUT_MS)

            val now = System.currentTimeMillis()
            val interval = PlatformSessionStore.syncIntervalMs(appContext)
            val targets = connected.mapNotNull { platform ->
                val needsRelogin = PlatformSessionStore.needsRelogin(appContext, platform)
                val lastSync = PlatformSessionStore.lastSyncAt(appContext, platform)
                if (SyncPolicy.isSyncDue(true, needsRelogin, lastSync, now, interval)) {
                    platform to SyncPolicy.resolveSyncMode(lastSync, forceFull = false)
                } else {
                    null
                }
            }

            if (targets.isNotEmpty()) {
                launchParallelBatch(targets)
            } else if (!anyWorkerBusy()) {
                completeOneShotCallbacks()
            }
        }
    }

    private fun launchParallelBatch(
        targets: List<Pair<ShoppingPlatform, SyncMode>>,
        prioritize: Boolean = false,
    ) {
        if (targets.isEmpty()) return
        val hasTaobao = targets.any { it.first == ShoppingPlatform.TAOBAO } ||
            ShoppingPlatform.TAOBAO in _state.value.activePlatforms
        targets.forEach { (platform, mode) ->
            // 淘宝与天猫共用 buyertrade.taobao.com，若同时发起同步，天猫轻微错峰 1.8 秒避免风控并发拦截
            val delayMs = if (platform == ShoppingPlatform.TMALL && hasTaobao) ALIBABA_STAGGER_DELAY_MS else 0L
            launchWorkerSync(platform, mode, prioritize = prioritize, delayMs = delayMs)
        }
    }

    private fun launchWorkerSync(
        platform: ShoppingPlatform,
        mode: SyncMode,
        prioritize: Boolean,
        delayMs: Long,
    ) {
        if (!prioritize && (syncWorkers[platform]?.isBusy() == true || platform in pendingStaggerRunnables)) {
            return
        }
        cancelStagger(platform)
        _state.update { it.copy(activePlatforms = it.activePlatforms + platform) }
        if (delayMs <= 0L) {
            ensureWorker(platform).triggerSync(mode, prioritize = prioritize)
        } else {
            updatePlatformStatus(platform, "正在排队避峰同步${platform.label}…")
            val runnable = Runnable {
                pendingStaggerRunnables.remove(platform)
                if (!interactiveLoginActive && PlatformSessionStore.isConnected(appContext, platform)) {
                    ensureWorker(platform).triggerSync(mode, prioritize = prioritize)
                } else {
                    _state.update { it.copy(activePlatforms = it.activePlatforms - platform) }
                }
            }
            pendingStaggerRunnables[platform] = runnable
            mainHandler.postDelayed(runnable, delayMs)
        }
    }

    private fun cancelStagger(platform: ShoppingPlatform) {
        pendingStaggerRunnables.remove(platform)?.let { mainHandler.removeCallbacks(it) }
    }

    private fun pauseAllWorkersLocked() {
        pendingStaggerRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        pendingStaggerRunnables.clear()
        syncWorkers.values.forEach { it.pauseSync() }
    }

    private fun anyWorkerBusy(): Boolean =
        pendingStaggerRunnables.isNotEmpty() || syncWorkers.values.any { it.isBusy() }

    private fun ensureWorker(platform: ShoppingPlatform): PlatformAutoSyncWebView {
        syncWorkers[platform]?.let { return it }
        return PlatformAutoSyncWebView(
            context = appContext,
            platform = platform,
            repository = repository,
            onStatusChanged = { target, status ->
                updatePlatformStatus(target, status)
            },
            onAuthExpired = { target ->
                _state.update { current ->
                    current.copy(needsRelogin = current.needsRelogin + target)
                }
            },
            onSyncFinished = { target, _ ->
                val lastSync = PlatformSessionStore.lastSyncAt(appContext, target)
                val relogin = PlatformSessionStore.needsRelogin(appContext, target)
                _state.update { current ->
                    current.copy(
                        lastSyncAt = current.lastSyncAt + (target to lastSync),
                        needsRelogin = if (relogin) current.needsRelogin + target else current.needsRelogin - target,
                        activePlatforms = current.activePlatforms - target,
                    )
                }
            },
            onIdle = { target ->
                _state.update { it.copy(activePlatforms = it.activePlatforms - target) }
                if (!anyWorkerBusy()) {
                    completeOneShotCallbacks()
                }
            },
        ).also { syncWorkers[platform] = it }
    }

    private fun updatePlatformStatus(platform: ShoppingPlatform, status: String) {
        PlatformSessionStore.setLastStatus(appContext, platform, status)
        val lastSync = PlatformSessionStore.lastSyncAt(appContext, platform)
        val relogin = PlatformSessionStore.needsRelogin(appContext, platform)
        _state.update { current ->
            current.copy(
                syncStatuses = current.syncStatuses + (platform to status),
                lastSyncAt = current.lastSyncAt + (platform to lastSync),
                needsRelogin = if (relogin) current.needsRelogin + platform else current.needsRelogin - platform,
            )
        }
    }

    private fun completeOneShotCallbacks() {
        mainHandler.removeCallbacks(oneShotSafetyTimeoutRunnable)
        val callbacks = oneShotCallbacks.toList()
        oneShotCallbacks.clear()
        callbacks.forEach { runCatching { it() } }
    }

    private fun refreshFromStore() {
        val loaded = loadInitialState()
        _state.update { current ->
            loaded.copy(
                activePlatforms = current.activePlatforms,
                serviceRunning = current.serviceRunning,
            )
        }
    }

    private fun loadInitialState(): BackgroundSyncState {
        val connected = PlatformSessionStore.connectedPlatforms(appContext)
        val needsRelogin = connected.filterTo(linkedSetOf()) {
            PlatformSessionStore.needsRelogin(appContext, it)
        }
        val statuses = ShoppingPlatform.syncablePlatforms.associateWith { platform ->
            when {
                platform !in connected -> "未连接"
                platform in needsRelogin -> "登录态已过期，请重新登录一次"
                else -> PlatformSessionStore.lastStatus(appContext, platform)
                    .ifBlank { "已连接，进入软件时自动扫描" }
            }
        }
        val lastSync = ShoppingPlatform.syncablePlatforms.associateWith { platform ->
            PlatformSessionStore.lastSyncAt(appContext, platform)
        }
        return BackgroundSyncState(
            connectedPlatforms = connected,
            syncStatuses = statuses,
            lastSyncAt = lastSync,
            needsRelogin = needsRelogin,
            activePlatforms = emptySet(),
            backgroundSyncEnabled = PlatformSessionStore.isBackgroundSyncEnabled(appContext),
            syncIntervalMs = PlatformSessionStore.syncIntervalMs(appContext),
            serviceRunning = false,
        )
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    companion object {
        private const val ONE_SHOT_TIMEOUT_MS = 65_000L
        private const val SINGLE_ENRICH_SAFETY_TIMEOUT_MS = 26_000L
        private const val ALIBABA_STAGGER_DELAY_MS = 1_800L
        private const val APP_RESUME_SCAN_DEBOUNCE_MS = 10_000L

        @Volatile
        private var instance: BackgroundOrderSyncManager? = null

        fun getInstance(context: Context): BackgroundOrderSyncManager =
            instance ?: synchronized(this) {
                instance ?: BackgroundOrderSyncManager(context.applicationContext).also { instance = it }
            }
    }
}
