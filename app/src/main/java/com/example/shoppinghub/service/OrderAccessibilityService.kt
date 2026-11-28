package com.example.shoppinghub.service

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.shoppinghub.MainActivity
import com.example.shoppinghub.data.capture.AccessibilityCaptureStore
import com.example.shoppinghub.data.capture.CapturedCheckoutOrder
import com.example.shoppinghub.data.capture.CheckoutCaptureEngine
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.data.repository.LocalOrderRepository
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class OrderAccessibilityService : AccessibilityService() {
    private val scheduler = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "shoppinghub-accessibility-capture").apply { isDaemon = true }
    }
    private val pendingLock = Any()
    private var pendingTask: ScheduledFuture<*>? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (!AccessibilityCaptureStore.isEnabled(applicationContext)) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        val cls = event.className?.toString()

        synchronized(pendingLock) {
            pendingTask?.cancel(false)
            pendingTask = scheduler.schedule(
                { processActiveWindow(pkg, cls) },
                DEBOUNCE_MS,
                TimeUnit.MILLISECONDS,
            )
        }
    }

    override fun onInterrupt() {
        synchronized(pendingLock) {
            pendingTask?.cancel(false)
            pendingTask = null
        }
    }

    override fun onDestroy() {
        synchronized(pendingLock) {
            pendingTask?.cancel(false)
            pendingTask = null
        }
        scheduler.shutdownNow()
        super.onDestroy()
    }

    private fun processActiveWindow(eventPkg: String, eventClass: String?) {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val pkg = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: eventPkg
        val lines = ArrayList<String>(96)
        collectNodeTexts(root, lines, depth = 0)
        if (lines.isEmpty()) return

        val captured = CheckoutCaptureEngine.getInstance().onScreenContent(
            packageName = pkg,
            className = eventClass,
            rawLines = lines,
        ) ?: return

        runCatching {
            LocalOrderRepository.getInstance(applicationContext).upsertCapturedOrder(captured)
            val summary = buildSummary(captured)
            AccessibilityCaptureStore.recordCapture(applicationContext, summary)
            postCapturedNotification(captured)
        }
    }

    private fun collectNodeTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_COLLECTED_NODES) return
        node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        if (out.size < MAX_COLLECTED_NODES) {
            node.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { out.add(it) }
        }
        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= MAX_COLLECTED_NODES) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectNodeTexts(child, out, depth + 1)
        }
    }

    private fun buildSummary(order: CapturedCheckoutOrder): String {
        val price = if (order.totalAmountFen > 0L) " ¥${order.totalAmountFen.toYuan()}" else ""
        return "${order.platform.label} · ${order.title.take(18)}$price"
    }

    private fun postCapturedNotification(order: CapturedCheckoutOrder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel()
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val launchIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_REQUEST_CODE,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val priceText = if (order.totalAmountFen > 0L) " · ¥${order.totalAmountFen.toYuan()}" else ""
        val contentText = "${order.title}$priceText"
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("已自动导入${order.platform.label}订单")
            .setContentText(contentText)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .build()

        runCatching {
            manager.notify((System.currentTimeMillis() and 0x7FFF).toInt() + NOTIFICATION_BASE_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "下单即刻导入提醒",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "在购物软件付款成功后即时提醒已自动导入本机"
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        private const val DEBOUNCE_MS = 300L
        private const val MAX_TREE_DEPTH = 30
        private const val MAX_COLLECTED_NODES = 600
        private const val CHANNEL_ID = "instant_order_capture"
        private const val NOTIFICATION_REQUEST_CODE = 3101
        private const val NOTIFICATION_BASE_ID = 4000
    }
}