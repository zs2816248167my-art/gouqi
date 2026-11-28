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
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class BackgroundSyncState(
    val connectedPlatforms: Set<ShoppingPlatform>,
    val syncStatuses: Map<ShoppingPlatform, String>,
    val lastSyncAt: Map<ShoppingPlatform, Long>,
    val needsRelogin: Set<ShoppingPlatform>,
    val activePlatform: ShoppingPlatform?,
    val backgroundSyncEnabled: Boolean,
    val syncIntervalMs: Long,
    val serviceRunning: Boolean,
)

/**
 * Process-wide coordinator for headless background WebView order syncing.
 * Survives Activity pauses/finishes and is driven by OrderAutoSyncService, OrderSyncJobService,
 * notification captures, and explicit user actions.
 */
class BackgroundOrderSyncManager private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val repository = LocalOrderRepository.getInstance(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var syncWebView: PlatformAutoSyncWebView? = null
    private var periodicLoopActive = false
    private val activeLoginTokens = linkedSetOf<String>()
    private val interactiveLoginActive: Boolean
        get() = activeLoginTokens.isNotEmpty()
    private val lastNotificationSyncAt = mutableMapOf<ShoppingPlatform, Long>()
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
            syncWebView?.pauseSync()
            _state.update { it.copy(activePlatform = null) }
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
        runOnMain {
            if (periodicLoopActive) return@runOnMain
            periodicLoopActive = true
            mainHandler.removeCallbacks(periodicTickRunnable)
            mainHandler.postDelayed(periodicTickRunnable, _state.value.syncIntervalMs)
        }
    }

    fun stopPeriodicLoop() {
        runOnMain {
            periodicLoopActive = false
            mainHandler.removeCallbacks(periodicTickRunnable)
        }
    }

    fun onPlatformConnected(platform: ShoppingPlatform, immediateFullSync: Boolean = true) {
        PlatformSessionStore.markConnected(appContext, platform)
        refreshFromStore()
        OrderAutoSyncService.syncServiceState(appContext)
        startPeriodicLoop()
        if (immediateFullSync) {
            syncPlatformNow(platform, forceFull = true)
        }
    }

    fun disconnectPlatform(platform: ShoppingPlatform) {
        PlatformSessionStore.disconnect(appContext, platform)
        runOnMain {
            syncWebView?.cancelPlatform(platform)
            _state.update { current ->
                if (current.activePlatform == platform) current.copy(activePlatform = null) else current
            }
            refreshFromStore()
            if (_state.value.connectedPlatforms.isEmpty()) {
                stopPeriodicLoop()
                syncWebView?.pauseSync()
            }
        }
        OrderAutoSyncService.syncServiceState(appContext)
    }

    fun setBackgroundSyncEnabled(enabled: Boolean) {
        PlatformSessionStore.setBackgroundSyncEnabled(appContext, enabled)
        _state.update { it.copy(backgroundSyncEnabled = enabled) }
        runOnMain {
            if (!enabled) {
                stopPeriodicLoop()
                syncWebView?.pauseSync()
                _state.update { it.copy(activePlatform = null) }
            } else if (_state.value.connectedPlatforms.isNotEmpty()) {
                startPeriodicLoop()
                triggerDueSyncs(forceImmediate = false)
            }
        }
        OrderAutoSyncService.syncServiceState(appContext)
    }

    fun setSyncIntervalMs(intervalMs: Long) {
        PlatformSessionStore.setSyncIntervalMs(appContext, intervalMs)
        val saved = PlatformSessionStore.syncIntervalMs(appContext)
        _state.update { it.copy(syncIntervalMs = saved) }
        runOnMain {
            if (periodicLoopActive) {
                mainHandler.removeCallbacks(periodicTickRunnable)
                mainHandler.postDelayed(periodicTickRunnable, saved)
            }
        }
    }

    fun onAppResumed() {
        refreshFromStore()
        val snapshot = _state.value
        if (snapshot.connectedPlatforms.isNotEmpty() && snapshot.backgroundSyncEnabled) {
            OrderAutoSyncService.syncServiceState(appContext)
            startPeriodicLoop()
            triggerDueSyncs(forceImmediate = false)
        }
    }

    fun syncPlatformNow(platform: ShoppingPlatform, forceFull: Boolean = true) {
        runOnMain {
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
            _state.update { it.copy(activePlatform = it.activePlatform ?: platform) }
            ensureWebView().enqueueSync(platform, mode, prioritize = true)
        }
    }

    fun syncAllConnectedNow(forceFull: Boolean = false) {
        runOnMain {
            if (interactiveLoginActive) return@runOnMain
            val connected = PlatformSessionStore.connectedPlatforms(appContext)
            if (connected.isEmpty()) return@runOnMain
            if (!isNetworkAvailable()) {
                connected.forEach { updatePlatformStatus(it, "当前无网络，联网后自动同步") }
                return@runOnMain
            }
            val webView = ensureWebView()
            connected.forEach { platform ->
                if (!PlatformSessionStore.needsRelogin(appContext, platform)) {
                    val mode = SyncPolicy.resolveSyncMode(
                        lastSyncAt = PlatformSessionStore.lastSyncAt(appContext, platform),
                        forceFull = forceFull,
                    )
                    webView.enqueueSync(platform, mode, prioritize = false)
                }
            }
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
            val webView = ensureWebView()
            connected.forEach { platform ->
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
                    val mode = SyncPolicy.resolveSyncMode(lastSync, forceFull = false)
                    webView.enqueueSync(platform, mode, prioritize = false)
                }
            }
        }
    }

    fun onOrderNotificationCaptured(platform: ShoppingPlatform) {
        runOnMain {
            if (interactiveLoginActive) return@runOnMain
            if (!PlatformSessionStore.isBackgroundSyncEnabled(appContext)) return@runOnMain
            if (!PlatformSessionStore.isConnected(appContext, platform)) return@runOnMain
            if (PlatformSessionStore.needsRelogin(appContext, platform)) return@runOnMain

            val now = System.currentTimeMillis()
            val lastTrigger = lastNotificationSyncAt[platform] ?: 0L
            if (now - lastTrigger < SyncPolicy.NOTIFICATION_SYNC_DEBOUNCE_MS) return@runOnMain
            lastNotificationSyncAt[platform] = now
            syncPlatformNow(platform, forceFull = false)
        }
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

            val webView = ensureWebView()
            val now = System.currentTimeMillis()
            val interval = PlatformSessionStore.syncIntervalMs(appContext)
            var enqueuedAny = false
            connected.forEach { platform ->
                val needsRelogin = PlatformSessionStore.needsRelogin(appContext, platform)
                val lastSync = PlatformSessionStore.lastSyncAt(appContext, platform)
                if (SyncPolicy.isSyncDue(true, needsRelogin, lastSync, now, interval)) {
                    enqueuedAny = true
                    webView.enqueueSync(
                        platform = platform,
                        mode = SyncPolicy.resolveSyncMode(lastSync, forceFull = false),
                        prioritize = false,
                    )
                }
            }

            if (!enqueuedAny && !webView.isBusy()) {
                completeOneShotCallbacks()
            }
        }
    }

    private fun ensureWebView(): PlatformAutoSyncWebView {
        syncWebView?.let { return it }
        return PlatformAutoSyncWebView(
            context = appContext,
            repository = repository,
            onStatusChanged = { platform, status ->
                updatePlatformStatus(platform, status)
                _state.update { it.copy(activePlatform = platform) }
            },
            onAuthExpired = { platform ->
                _state.update { current ->
                    current.copy(needsRelogin = current.needsRelogin + platform)
                }
            },
            onSyncFinished = { platform, success ->
                val lastSync = PlatformSessionStore.lastSyncAt(appContext, platform)
                val relogin = PlatformSessionStore.needsRelogin(appContext, platform)
                _state.update { current ->
                    current.copy(
                        lastSyncAt = current.lastSyncAt + (platform to lastSync),
                        needsRelogin = if (relogin) current.needsRelogin + platform else current.needsRelogin - platform,
                        activePlatform = if (current.activePlatform == platform && !success) null else current.activePlatform,
                    )
                }
            },
            onIdle = {
                _state.update { it.copy(activePlatform = null) }
                completeOneShotCallbacks()
            },
        ).also { syncWebView = it }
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
                activePlatform = current.activePlatform,
                serviceRunning = current.serviceRunning,
            )
        }
    }

    private fun loadInitialState(): BackgroundSyncState {
        val connected = PlatformSessionStore.connectedPlatforms(appContext)
        val needsRelogin = connected.filterTo(linkedSetOf()) {
            PlatformSessionStore.needsRelogin(appContext, it)
        }
        val statuses = ShoppingPlatform.entries.associateWith { platform ->
            when {
                platform !in connected -> "未连接"
                platform in needsRelogin -> "登录态已过期，请重新登录一次"
                else -> PlatformSessionStore.lastStatus(appContext, platform)
                    .ifBlank { "已连接，后台自动同步中" }
            }
        }
        val lastSync = ShoppingPlatform.entries.associateWith { platform ->
            PlatformSessionStore.lastSyncAt(appContext, platform)
        }
        return BackgroundSyncState(
            connectedPlatforms = connected,
            syncStatuses = statuses,
            lastSyncAt = lastSync,
            needsRelogin = needsRelogin,
            activePlatform = null,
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
        private const val ONE_SHOT_TIMEOUT_MS = 50_000L

        @Volatile
        private var instance: BackgroundOrderSyncManager? = null

        fun getInstance(context: Context): BackgroundOrderSyncManager =
            instance ?: synchronized(this) {
                instance ?: BackgroundOrderSyncManager(context.applicationContext).also { instance = it }
            }
    }
}