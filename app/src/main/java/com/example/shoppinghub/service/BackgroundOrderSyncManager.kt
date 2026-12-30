package com.example.shoppinghub.service
import android.content.Context
import com.example.shoppinghub.PlatformAutoSyncWebView
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicBoolean
import android.net.*
import android.os.*
import com.example.shoppinghub.data.integration.*
import kotlinx.coroutines.flow.*
data class BackgroundSyncState(val connectedPlatforms: Set<ShoppingPlatform>, val syncStatuses: Map<ShoppingPlatform, String>,
    val lastSyncAt: Map<ShoppingPlatform, Long>, val needsRelogin: Set<ShoppingPlatform>, val activePlatforms: Set<ShoppingPlatform>,
    val backgroundSyncEnabled: Boolean, val syncIntervalMs: Long = 0L, val serviceRunning: Boolean = false) {
    val activePlatform: ShoppingPlatform? get() = activePlatforms.firstOrNull()
}
class BackgroundOrderSyncManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val repository = LocalOrderRepository.getInstance(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val syncWorkers = EnumMap<ShoppingPlatform, PlatformAutoSyncWebView>(ShoppingPlatform::class.java)
    private val pendingStaggerRunnables = EnumMap<ShoppingPlatform, Runnable>(ShoppingPlatform::class.java)
    private val daiChongShi = EnumMap<ShoppingPlatform, Runnable>(ShoppingPlatform::class.java)
    private class DetailRequest(val order: Order, val refreshLogistics: Boolean, val callbacks: MutableList<(Boolean, Boolean, String, Boolean) -> Unit>)
    private class DetailWorkerSlot(val platform: ShoppingPlatform, val worker: PlatformAutoSyncWebView) {
        var request: DetailRequest? = null
        var timeout: Runnable? = null
    }
    private val detailWorkers = EnumMap<ShoppingPlatform, MutableList<DetailWorkerSlot>>(ShoppingPlatform::class.java)
    private val pendingDetails = linkedMapOf<String, DetailRequest>()
    private val activeDetails = mutableMapOf<String, DetailWorkerSlot>()
    private var detailPoolPaused = false
    private val activeLoginTokens = linkedSetOf<String>()
    private val interactiveLoginActive: Boolean get() = activeLoginTokens.isNotEmpty()
    private val lastNotificationSyncAt = mutableMapOf<ShoppingPlatform, Long>()
    private val pendingNotificationSyncPlatforms = linkedSetOf<ShoppingPlatform>()
    private var lastAppResumeScanAtMs = 0L
    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<BackgroundSyncState> = _state.asStateFlow()
    fun acquireInteractiveLogin(token: String) = runOnMain { activeLoginTokens.add(token)
        pauseAllWorkersLocked()
        _state.update { it.copy(activePlatforms = emptySet()) } }
    fun releaseInteractiveLogin(token: String, resumeDueSyncs: Boolean = true) = runOnMain { val removed = activeLoginTokens.remove(token)
        if (!removed) return@runOnMain
        if (activeLoginTokens.isEmpty() && resumeDueSyncs && _state.value.backgroundSyncEnabled && _state.value.connectedPlatforms.isNotEmpty()
        ) { triggerDueSyncs(forceImmediate = false) } }
    fun onPlatformConnected(platform: ShoppingPlatform, immediateFullSync: Boolean = true) { if (platform !in ShoppingPlatform.syncablePlatforms) return
        PlatformSessionStore.markConnected(appContext, platform)
        refreshFromStore()
        if (immediateFullSync) syncPlatformNow(platform, forceFull = true) }
    fun disconnectPlatform(platform: ShoppingPlatform) { PlatformSessionStore.disconnect(appContext, platform)
        runOnMain { cancelStagger(platform)
            quXiaoChongShi(platform)
            syncWorkers.remove(platform)?.dispose()
            cancelDetailRequests(platform)
            detailWorkers.remove(platform)?.forEach { it.worker.dispose() }
            _state.update { current -> current.copy(activePlatforms = current.activePlatforms - platform) }
            refreshFromStore()
            if (_state.value.connectedPlatforms.isEmpty()) { pauseAllWorkersLocked() } else {
                // 断开淘宝释放共享名额后，仍连接的天猫请求需要继续出队。
                drainDetailRequests() } } }
    fun setBackgroundSyncEnabled(enabled: Boolean) { PlatformSessionStore.setBackgroundSyncEnabled(appContext, enabled)
        _state.update { it.copy(backgroundSyncEnabled = enabled) }
        runOnMain { if (!enabled) { pauseAllWorkersLocked()
                _state.update { it.copy(activePlatforms = emptySet()) } } else if (_state.value.connectedPlatforms.isNotEmpty()
                    && !interactiveLoginActive) { syncAllConnectedNow(forceFull = false, prioritize = false) }
    } }
    fun setSyncIntervalMs(intervalMs: Long) { PlatformSessionStore.setSyncIntervalMs(appContext, intervalMs)
        _state.update { it.copy(syncIntervalMs = PlatformSessionStore.syncIntervalMs(appContext)) } }
    fun onAppResumed() = runOnMain { refreshFromStore()
        val snapshot = _state.value
        if (snapshot.connectedPlatforms.isNotEmpty() && snapshot.backgroundSyncEnabled && !interactiveLoginActive) { val now = System.currentTimeMillis()
            if (now - lastAppResumeScanAtMs >= APP_RESUME_SCAN_DEBOUNCE_MS) {
                val targets = snapshot.connectedPlatforms.filterNot { PlatformSessionStore.needsRelogin(appContext, it) }.map { platform ->
                    val mode = if (SyncPolicy.isFullReconciliationDue(
                            lastReconciledAt = PlatformSessionStore.lastReconciledAt(appContext, platform),
                            nowMillis = now,
                        )) SyncMode.FULL else SyncMode.INCREMENTAL
                    platform to mode
                }
                if (!isNetworkAvailable()) {
                    targets.forEach { (platform, mode) -> dengDaiWangLuo(platform, mode) }
                    return@runOnMain
                }
                lastAppResumeScanAtMs = now
                launchParallelBatch(targets, prioritize = false) } } }
    fun syncPlatformNow(platform: ShoppingPlatform, forceFull: Boolean = true) = runOnMain {
        if (platform !in ShoppingPlatform.syncablePlatforms || !PlatformSessionStore.isConnected(appContext, platform) || interactiveLoginActive) return@runOnMain
        val mode = SyncPolicy.resolveSyncMode( lastSyncAt = PlatformSessionStore.lastSyncAt(appContext, platform), forceFull = forceFull, )
        if (!isNetworkAvailable()) return@runOnMain dengDaiWangLuo(platform, mode)
        launchWorkerSync(platform, mode, prioritize = true, delayMs = 0L) }
    fun enrichOrderDetailsInBackground(order: Order, refreshLogistics: Boolean = false, onComplete: (Boolean, Boolean, String, Boolean) -> Unit): () -> Unit {
        val cancelled = AtomicBoolean(false)
        runOnMain { if (cancelled.get()) return@runOnMain
            val platform = order.platform
            val orderNo = order.displayOrderNumber().trim()
            if (platform !in ShoppingPlatform.syncablePlatforms || platform == ShoppingPlatform.DOUYIN) {
                return@runOnMain onComplete(false, false, "${platform.label}不支持自动网页详情同步", false) }
            if (!PlatformSessionStore.isConnected(appContext, platform)) { return@runOnMain onComplete(false, false, "${platform.label}未连接网页自动同步", false) }
            if (interactiveLoginActive) return@runOnMain onComplete(false, false, "正在进行登录操作，请稍后再试", false)
            if (!isNetworkAvailable()) return@runOnMain onComplete(false, false, "当前无网络连接", false)
            if (orderNo.isBlank() || orderNo.startsWith("AUTO-") || orderNo.startsWith("TRACK-") || orderNo.startsWith("PICKUP-") ) {
                return@runOnMain onComplete(false, false, "缺少正式平台订单号，无法从平台补全详情", false) }
            val existing = pendingDetails[order.id] ?: activeDetails[order.id]?.request
            if (existing != null) { existing.callbacks += onComplete
                return@runOnMain }
            pendingDetails[order.id] = DetailRequest(order, refreshLogistics, mutableListOf(onComplete))
            refreshPlatformActivity(platform)
            drainDetailRequests() }
        return { cancelled.set(true)
            runOnMain { val request = pendingDetails[order.id] ?: activeDetails[order.id]?.request
                if (request != null) { request.callbacks.remove(onComplete)
                    // 每个等待者仅撤销自己的订阅，其他等待者继续共享本次查询。
                    if (request.callbacks.isEmpty()) cancelOrderDetailEnrichment(order.id) } } } }
    fun cancelOrderDetailEnrichment(orderId: String) = runOnMain { pendingDetails.remove(orderId)?.let { request ->
            request.callbacks.forEach { callback -> runCatching { callback(false, false, "详情查询已取消", false) } }
            refreshPlatformActivity(request.order.platform) }
        activeDetails[orderId]?.let { slot -> val request = slot.request ?: return@let
            slot.worker.pauseSync()
            finishDetailRequest(slot, request, false, false, "详情查询已取消", false) } }
    private fun detailGroup(platform: ShoppingPlatform): Set<ShoppingPlatform> =
        if (platform == ShoppingPlatform.TAOBAO || platform == ShoppingPlatform.TMALL) { setOf(ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL) } else setOf(platform)
    private fun detailWorkerLimit(platform: ShoppingPlatform): Int =
        if (platform == ShoppingPlatform.TAOBAO || platform == ShoppingPlatform.TMALL) 2 else 3
    private fun enqueueBatchDetailEnrichment(platform: ShoppingPlatform, orders: List<Order>): Boolean {
        if (orders.isEmpty() || platform !in ShoppingPlatform.syncablePlatforms || platform == ShoppingPlatform.DOUYIN) return false
        orders.filter { it.platform == platform && !it.status.isTerminal }.forEach { order ->
            if (order.id !in pendingDetails && order.id !in activeDetails) {
                val refreshLogistics = order.status != OrderStatus.TO_PAY && order.status != OrderStatus.TO_SHIP
                pendingDetails[order.id] = DetailRequest(order, refreshLogistics, mutableListOf())
                refreshPlatformActivity(platform)
            }
        }
        drainDetailRequests()
        return orders.any { it.platform == platform && !it.status.isTerminal }
    }
    private fun drainDetailRequests() { if (detailPoolPaused || interactiveLoginActive) return
        while (true) { val request = pendingDetails.values.firstOrNull { candidate -> val group = detailGroup(candidate.order.platform)
                activeDetails.values.count { it.platform in group } < detailWorkerLimit(candidate.order.platform) } ?: return
            pendingDetails.remove(request.order.id)
            val platform = request.order.platform
            val slots = detailWorkers.getOrPut(platform) { mutableListOf() }
            val slot = slots.firstOrNull { it.request == null } ?: createDetailWorker(platform).also(slots::add)
            slot.request = request
            activeDetails[request.order.id] = slot
            val timeout = Runnable { if (slot.request === request) { slot.worker.pauseSync()
                    finishDetailRequest(slot, request, false, false, "平台详情查询超时", true) } }
            slot.timeout = timeout
            mainHandler.postDelayed(timeout, SINGLE_ENRICH_SAFETY_TIMEOUT_MS)
            val missing = repository.getOrderMissingInfo(request.order)
            try { slot.worker.enrichSingleOrder(orderNumber = request.order.displayOrderNumber(), needAddress = missing.needAddress,
                    needLogistics = missing.needLogistics || request.refreshLogistics, needImage = missing.needImage) { updated, logisticsProvided ->
                    // WebView 完成回调先于自身转为空闲；下一轮消息再复用，避免新任务被旧队列清理。
                    mainHandler.post {
                        val message = if (updated) "已自动从${platform.label}补全详情与物流信息" else "暂未从${platform.label}获取到新的详情或物流"
                        finishDetailRequest(slot, request, updated, logisticsProvided, message, false) } } } catch (error: Exception) { slot.worker.pauseSync()
                finishDetailRequest(slot, request, false, false, error.message ?: "平台详情查询失败", false) } } }
    private fun createDetailWorker(platform: ShoppingPlatform): DetailWorkerSlot = DetailWorkerSlot( platform, PlatformAutoSyncWebView(
        context = appContext, platform = platform, repository = repository,
        onStatusChanged = { target, status -> updatePlatformStatus(target, status) },
        onAuthExpired = { target -> _state.update { it.copy(needsRelogin = it.needsRelogin + target) } },
         onIdle = { target -> refreshPlatformActivity(target) }, ), )
    private fun finishDetailRequest(slot: DetailWorkerSlot, request: DetailRequest, updated: Boolean, logisticsProvided: Boolean, message: String, timedOut: Boolean) {
        if (slot.request !== request) return
        slot.timeout?.let(mainHandler::removeCallbacks)
        slot.timeout = null
        slot.request = null
        activeDetails.remove(request.order.id)
        refreshPlatformActivity(slot.platform)
        request.callbacks.forEach { callback -> runCatching { callback(updated, logisticsProvided, message, timedOut) } }
        drainDetailRequests() }
    private fun cancelDetailRequests(platform: ShoppingPlatform? = null) { detailPoolPaused = true
        try { val pending = pendingDetails.values.filter { platform == null || it.order.platform == platform }
            pending.forEach { request -> pendingDetails.remove(request.order.id)
                request.callbacks.forEach { callback -> runCatching { callback(false, false, "详情查询已暂停", false) } } }
            activeDetails.values.toList().filter { platform == null || it.platform == platform }.forEach { slot ->
                val request = slot.request ?: return@forEach
                slot.worker.pauseSync()
                finishDetailRequest(slot, request, false, false, "详情查询已暂停", false) } } finally { detailPoolPaused = false } }
    private fun refreshPlatformActivity(platform: ShoppingPlatform) {
        val busy = syncWorkers[platform]?.isBusy() == true || platform in pendingStaggerRunnables || activeDetails.values.any { it.platform == platform } || pendingDetails
            .values.any { it.order.platform == platform }
        _state.update { current -> current.copy(activePlatforms = if (busy) current.activePlatforms + platform else current.activePlatforms - platform) }
    }
    fun syncAllConnectedNow(forceFull: Boolean = false, prioritize: Boolean = true) = runOnMain { if (interactiveLoginActive) return@runOnMain
        val connected = PlatformSessionStore.connectedPlatforms(appContext)
        if (connected.isEmpty()) return@runOnMain
        val targets = connected .filter { !PlatformSessionStore.needsRelogin(appContext, it) } .map { platform -> val mode = SyncPolicy
            .resolveSyncMode(lastSyncAt = PlatformSessionStore.lastSyncAt(appContext, platform), forceFull = forceFull)
            platform to mode }
        if (!isNetworkAvailable()) return@runOnMain targets.forEach { (platform, mode) -> dengDaiWangLuo(platform, mode) }
        launchParallelBatch(targets, prioritize = prioritize) }
    fun triggerDueSyncs(forceImmediate: Boolean = false) = runOnMain { if (interactiveLoginActive) return@runOnMain
        val snapshot = _state.value
        if (!snapshot.backgroundSyncEnabled && !forceImmediate) return@runOnMain
        val connected = PlatformSessionStore.connectedPlatforms(appContext)
        if (connected.isEmpty()) return@runOnMain
        val now = System.currentTimeMillis()
        val interval = PlatformSessionStore.syncIntervalMs(appContext)
        val targets = connected.mapNotNull { platform -> val needsRelogin = PlatformSessionStore.needsRelogin(appContext, platform)
            val lastSync = PlatformSessionStore.lastSyncAt(appContext, platform)
            val isDue = if (forceImmediate) { !needsRelogin } else { SyncPolicy.isSyncDue(isConnected = true, needsRelogin = needsRelogin, lastSyncAt = lastSync, nowMillis = now, intervalMs = interval) }
            if (isDue) { platform to SyncPolicy.resolveSyncMode(lastSync, forceFull = false) } else { null } }
        if (!isNetworkAvailable()) return@runOnMain targets.forEach { (platform, mode) -> dengDaiWangLuo(platform, mode) }
        launchParallelBatch(targets) }
    fun onOrderNotificationCaptured(platform: ShoppingPlatform) { if (platform !in ShoppingPlatform.syncablePlatforms) return
        runOnMain { if (interactiveLoginActive || !PlatformSessionStore.isBackgroundSyncEnabled(appContext)) return@runOnMain
            val connected = PlatformSessionStore.isConnected(appContext, platform)
            val needsRelogin = PlatformSessionStore.needsRelogin(appContext, platform)
            val now = System.currentTimeMillis()
            if (!SyncPolicy.isNotificationSyncDue(isConnected = connected, needsRelogin = needsRelogin,
                lastNotificationSyncAt = lastNotificationSyncAt[platform] ?: 0L, nowMillis = now) ) { return@runOnMain }
            lastNotificationSyncAt[platform] = now
            if (syncWorkers[platform]?.isBusy() == true || platform in pendingStaggerRunnables) { pendingNotificationSyncPlatforms += platform
                return@runOnMain }
            val mode = SyncPolicy.resolveSyncMode( lastSyncAt = PlatformSessionStore.lastSyncAt(appContext, platform), forceFull = false, )
            if (!isNetworkAvailable()) return@runOnMain dengDaiWangLuo(platform, mode)
            launchWorkerSync(platform, mode, prioritize = false, delayMs = 0L) } }
    private fun launchParallelBatch(targets: List<Pair<ShoppingPlatform, SyncMode>>, prioritize: Boolean = false) { if (targets.isEmpty()) return
        val hasTaobao = targets.any { it.first == ShoppingPlatform.TAOBAO } || ShoppingPlatform.TAOBAO in _state.value.activePlatforms
        targets.forEach { (platform, mode) ->
            // 淘宝与天猫共用 buyertrade.taobao.com，若同时发起同步，天猫轻微错峰 1.8 秒避免风控并发拦截
            val delayMs = if (platform == ShoppingPlatform.TMALL && hasTaobao) ALIBABA_STAGGER_DELAY_MS else 0L
            launchWorkerSync(platform, mode, prioritize = prioritize, delayMs = delayMs) } }
    private fun launchWorkerSync(platform: ShoppingPlatform, mode: SyncMode, prioritize: Boolean, delayMs: Long) {
        if (!prioritize && (syncWorkers[platform]?.isBusy() == true || platform in pendingStaggerRunnables)) return
        quXiaoChongShi(platform)
        cancelStagger(platform)
        _state.update { it.copy(activePlatforms = it.activePlatforms + platform) }
        if (delayMs <= 0L) { ensureWorker(platform).triggerSync(mode, prioritize = prioritize) } else {
            updatePlatformStatus(platform, "正在排队避峰同步${platform.label}…")
            val runnable = Runnable { pendingStaggerRunnables.remove(platform)
                if (!interactiveLoginActive && PlatformSessionStore.isConnected(appContext, platform) &&
                    !PlatformSessionStore.needsRelogin(appContext, platform)) {
                    if (isNetworkAvailable()) {
                        ensureWorker(platform).triggerSync(mode, prioritize = prioritize)
                    } else { dengDaiWangLuo(platform, mode) }
                }
                refreshPlatformActivity(platform) }
            pendingStaggerRunnables[platform] = runnable
            mainHandler.postDelayed(runnable, delayMs) } }
    private fun cancelStagger(platform: ShoppingPlatform) { pendingStaggerRunnables.remove(platform)?.let { mainHandler.removeCallbacks(it) } }
    private fun dengDaiWangLuo(platform: ShoppingPlatform, mode: SyncMode) {
        if (PlatformSessionStore.needsRelogin(appContext, platform)) return
        if (!PlatformSessionStore.isBackgroundSyncEnabled(appContext)) {
            updatePlatformStatus(platform, "当前无网络，请联网后重试")
            return
        }
        updatePlatformStatus(platform, "等待网络连接后自动同步")
        anPaiChongShi(platform, mode)
    }
    private fun quXiaoChongShi(platform: ShoppingPlatform) {
        daiChongShi.remove(platform)?.let { mainHandler.removeCallbacks(it) }
    }
    private fun anPaiChongShi(platform: ShoppingPlatform, mode: SyncMode) {
        if (platform in daiChongShi || !PlatformSessionStore.isBackgroundSyncEnabled(appContext)) return
        // 离线时只检查网络。恢复后最多补扫一次，新任务或手动登录会取消等待。
        val jianGe = longArrayOf(5_000L, 15_000L, 45_000L)
        var ciShu = 0
        val renWu = object : Runnable {
            fun dengDai() {
                val cuoFeng = if (platform == ShoppingPlatform.TMALL) ALIBABA_STAGGER_DELAY_MS else 0L
                daiChongShi[platform] = this
                mainHandler.postDelayed(this, jianGe[ciShu++] + cuoFeng)
            }
            override fun run() {
                daiChongShi.remove(platform)
                if (interactiveLoginActive || !PlatformSessionStore.isBackgroundSyncEnabled(appContext) ||
                    !PlatformSessionStore.isConnected(appContext, platform) || PlatformSessionStore.needsRelogin(appContext, platform) ||
                    syncWorkers[platform]?.isBusy() == true || platform in pendingStaggerRunnables) return
                if (!isNetworkAvailable()) {
                    if (ciShu < jianGe.size) dengDai()
                    else updatePlatformStatus(platform, "网络未恢复，下次进入时重试")
                    return
                }
                ensureWorker(platform).triggerSync(mode, chongShi = true)
                refreshPlatformActivity(platform)
            }
        }
        renWu.dengDai()
    }
    private fun pauseAllWorkersLocked() { pendingStaggerRunnables.values.forEach { mainHandler.removeCallbacks(it) }
        daiChongShi.values.forEach { mainHandler.removeCallbacks(it) }
        daiChongShi.clear()
        pendingStaggerRunnables.clear()
        pendingNotificationSyncPlatforms.clear()
        syncWorkers.values.forEach { it.pauseSync() }
        cancelDetailRequests() }
    private fun ensureWorker(platform: ShoppingPlatform): PlatformAutoSyncWebView { syncWorkers[platform]?.let { return it }
        return PlatformAutoSyncWebView( context = appContext, platform = platform, repository = repository, onStatusChanged = { target, status ->
                updatePlatformStatus(target, status) }, onAuthExpired = { target -> _state.update { current -> current.copy(needsRelogin = current.needsRelogin + target) } },
            anPaiChongShi = ::anPaiChongShi,
            onSyncFinished = { target, _ -> val lastSync = PlatformSessionStore.lastSyncAt(appContext, target)
                val relogin = PlatformSessionStore.needsRelogin(appContext, target)
                _state.update { current -> current.copy(lastSyncAt = current.lastSyncAt + (target to lastSync),
                    needsRelogin = if (relogin) current.needsRelogin + target else current.needsRelogin - target) }
                refreshPlatformActivity(target) }, onIdle = { target -> refreshPlatformActivity(target)
                launchPendingNotificationSync(target) },
            onDispatchDetailOrders = { target, orders -> enqueueBatchDetailEnrichment(target, orders) }, ).also { syncWorkers[platform] = it } }
    private fun updatePlatformStatus(platform: ShoppingPlatform, status: String) {
        if (PlatformSessionStore.lastStatus(appContext, platform) != status) PlatformSessionStore.setLastStatus(appContext, platform, status)
        val lastSync = PlatformSessionStore.lastSyncAt(appContext, platform)
        val relogin = PlatformSessionStore.needsRelogin(appContext, platform)
        val snapshot = _state.value
        if (snapshot.syncStatuses[platform] == status && snapshot.lastSyncAt[platform] == lastSync &&
            (platform in snapshot.needsRelogin) == relogin) return
        _state.update { current -> current.copy(syncStatuses = current.syncStatuses + (platform to status),
                lastSyncAt = current.lastSyncAt + (platform to lastSync),
                needsRelogin = if (relogin) current.needsRelogin + platform else current.needsRelogin - platform) } }
    private fun launchPendingNotificationSync(platform: ShoppingPlatform) { if (!pendingNotificationSyncPlatforms.remove(platform)) return
        if (interactiveLoginActive || !PlatformSessionStore.isBackgroundSyncEnabled(appContext) || !PlatformSessionStore.isConnected(appContext, platform) ||
        PlatformSessionStore.needsRelogin(appContext, platform)) { return }
        val mode = SyncPolicy.resolveSyncMode( lastSyncAt = PlatformSessionStore.lastSyncAt(appContext, platform), forceFull = false, )
        if (!isNetworkAvailable()) return dengDaiWangLuo(platform, mode)
        launchWorkerSync(platform, mode, prioritize = false, delayMs = 0L) }
    private fun refreshFromStore() { val loaded = loadInitialState()
        _state.update { current -> loaded.copy(activePlatforms = current.activePlatforms, serviceRunning = false) } }
    private fun loadInitialState(): BackgroundSyncState { val connected = PlatformSessionStore.connectedPlatforms(appContext)
        val needsRelogin = connected.filterTo(linkedSetOf()) { PlatformSessionStore.needsRelogin(appContext, it) }
        val statuses = ShoppingPlatform.syncablePlatforms.associateWith { platform -> when {
                platform !in connected -> "未连接"
                platform in needsRelogin -> PlatformSessionStore.chongDengYuanYin(appContext, platform).ifBlank { "请重新登录一次" }
                else -> PlatformSessionStore.lastStatus(appContext, platform) .ifBlank { "已连接，进入软件时自动扫描" } } }
        val lastSync = ShoppingPlatform.syncablePlatforms.associateWith { platform -> PlatformSessionStore.lastSyncAt(appContext, platform) }
        return BackgroundSyncState(connectedPlatforms = connected, syncStatuses = statuses, lastSyncAt = lastSync, needsRelogin = needsRelogin,
            activePlatforms = emptySet(), backgroundSyncEnabled = PlatformSessionStore.isBackgroundSyncEnabled(appContext), syncIntervalMs = 0L) }
    private fun isNetworkAvailable(): Boolean { val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) }
    private fun runOnMain(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) { block() } else { mainHandler.post(block) } }
    companion object {
        private const val SINGLE_ENRICH_SAFETY_TIMEOUT_MS = 26_000L
        private const val ALIBABA_STAGGER_DELAY_MS = 1_800L
        private const val APP_RESUME_SCAN_DEBOUNCE_MS = 10_000L
        @Volatile private var instance: BackgroundOrderSyncManager? = null
        fun getInstance(context: Context): BackgroundOrderSyncManager = instance ?: synchronized(this) {
            instance ?: BackgroundOrderSyncManager(context.applicationContext).also { instance = it } }
    }
}
