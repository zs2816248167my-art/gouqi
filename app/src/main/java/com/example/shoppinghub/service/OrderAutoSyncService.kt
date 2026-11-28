package com.example.shoppinghub.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.shoppinghub.MainActivity
import com.example.shoppinghub.data.integration.PlatformSessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Foreground service (dataSync) that keeps the headless WebView sync loop alive
 * while the user switches away from the app, updating a silent ongoing status notification.
 */
class OrderAutoSyncService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val syncManager by lazy { BackgroundOrderSyncManager.getInstance(applicationContext) }

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        val initial = syncManager.state.value
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        val started = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(initial), type)
        }.isSuccess
        if (!started) {
            syncManager.setServiceRunning(false)
            stopSelf()
            return
        }
        syncManager.setServiceRunning(true)
        syncManager.startPeriodicLoop()

        serviceScope.launch {
            syncManager.state.collect { state ->
                if (state.connectedPlatforms.isEmpty() || !state.backgroundSyncEnabled) {
                    stopSelf()
                } else {
                    val manager = getSystemService(NotificationManager::class.java)
                    runCatching { manager?.notify(NOTIFICATION_ID, buildNotification(state)) }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val state = syncManager.state.value
        if (state.connectedPlatforms.isEmpty() || !state.backgroundSyncEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_SYNC_NOW) {
            syncManager.triggerDueSyncs(forceImmediate = true)
        } else {
            syncManager.triggerDueSyncs(forceImmediate = false)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        syncManager.setServiceRunning(false)
        stopSelf()
    }

    override fun onDestroy() {
        syncManager.setServiceRunning(false)
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "订单后台自动同步",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "在后台实时保持已连接购物平台的订单和物流同步"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(state: BackgroundSyncState): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val syncNowIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OrderAutoSyncService::class.java).setAction(ACTION_SYNC_NOW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = when {
            state.activePlatforms.size > 1 -> "正在并行同步 ${state.activePlatforms.size} 个平台订单"
            state.activePlatform != null -> "正在自动同步${state.activePlatform!!.label}订单"
            state.needsRelogin.isNotEmpty() -> "部分平台登录态已过期"
            else -> "购齐后台自动同步运行中"
        }
        val content = when {
            state.needsRelogin.isNotEmpty() -> {
                val names = state.needsRelogin.joinToString("、") { it.label }
                "$names 登录已过期，点击打开购齐重新登录一次"
            }
            state.activePlatforms.size > 1 ->
                "${state.activePlatforms.joinToString("、") { it.label }} 正在同步最新订单与物流…"
            state.activePlatform != null ->
                state.syncStatuses[state.activePlatform] ?: "正在抓取最新订单与物流状态…"
            else -> {
                val names = state.connectedPlatforms.joinToString("、") { it.label }
                val minutes = (state.syncIntervalMs / 60_000L).coerceAtLeast(1L)
                "已连接 $names · 每 $minutes 分钟自动同步"
            }
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openAppIntent)
            .addAction(android.R.drawable.ic_popup_sync, "立即同步", syncNowIntent)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "shoppinghub_auto_sync"
        private const val NOTIFICATION_ID = 4101
        private const val ACTION_SYNC_NOW = "com.example.shoppinghub.action.SYNC_NOW"

        fun syncServiceState(context: Context) {
            val appContext = context.applicationContext
            val hasConnected = PlatformSessionStore.connectedPlatforms(appContext).isNotEmpty()
            val enabled = PlatformSessionStore.isBackgroundSyncEnabled(appContext)
            OrderSyncJobService.scheduleOrCancel(appContext)

            val serviceIntent = Intent(appContext, OrderAutoSyncService::class.java)
            if (hasConnected && enabled) {
                runCatching {
                    ContextCompat.startForegroundService(appContext, serviceIntent)
                }
            } else {
                runCatching {
                    appContext.stopService(serviceIntent)
                }
            }
        }
    }
}
