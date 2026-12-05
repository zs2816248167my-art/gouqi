package com.example.shoppinghub.service

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.shoppinghub.MainActivity
import com.example.shoppinghub.data.capture.AccessibilityCaptureStore
import com.example.shoppinghub.data.capture.CapturedCheckoutOrder
import com.example.shoppinghub.data.capture.CapturedScreenNode
import com.example.shoppinghub.data.capture.CheckoutCaptureEngine
import com.example.shoppinghub.data.capture.ScreenBounds
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.data.repository.LocalOrderRepository
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

class OrderAccessibilityService : AccessibilityService() {
    private val scheduler = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "shoppinghub-accessibility-capture").apply { isDaemon = true }
    }
    private val screenshotExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "shoppinghub-accessibility-shot").apply { isDaemon = true }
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
        screenshotExecutor.shutdownNow()
        super.onDestroy()
    }

    private fun processActiveWindow(eventPkg: String, eventClass: String?) {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val pkg = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: eventPkg
        val nodes = ArrayList<CapturedScreenNode>(120)
        collectScreenNodes(root, nodes, depth = 0)
        if (nodes.isEmpty()) return

        val metrics = applicationContext.resources.displayMetrics
        val captured = CheckoutCaptureEngine.getInstance().onScreenNodes(
            packageName = pkg,
            className = eventClass,
            nodes = nodes,
            screenWidth = metrics.widthPixels,
            screenHeight = metrics.heightPixels,
        ) ?: return

        runCatching {
            val repository = LocalOrderRepository.getInstance(applicationContext)
            val (savedOrder, isNewlyCreated) = repository.upsertCapturedOrderWithMeta(captured)
            if (repository.findOrderById(savedOrder.id) == null) return@runCatching
            if (isNewlyCreated) {
                val summary = buildSummary(captured)
                AccessibilityCaptureStore.recordCapture(applicationContext, summary)
                postCapturedNotification(captured)
            }

            val bounds = captured.productImageBounds
            val needsLocalThumb = savedOrder.items.firstOrNull()?.imageUrl.isNullOrBlank() && bounds != null
            if (needsLocalThumb && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                captureProductThumbnailApi30(savedOrder.id, captured.dedupeKey, bounds)
            }

            if (PlatformSessionStore.isConnected(applicationContext, captured.platform)) {
                BackgroundOrderSyncManager.getInstance(applicationContext)
                    .onOrderNotificationCaptured(captured.platform)
            }
        }
    }

    private fun collectScreenNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<CapturedScreenNode>,
        depth: Int,
    ) {
        if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_COLLECTED_NODES) return
        if (!node.isVisibleToUser) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val bounds = if (rect.width() > 0 && rect.height() > 0) {
            ScreenBounds(rect.left, rect.top, rect.right, rect.bottom)
        } else {
            null
        }
        val cls = node.className?.toString()
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val isImage = cls?.contains("Image", ignoreCase = true) == true

        if (text.isNotEmpty()) {
            out.add(CapturedScreenNode(text = text, bounds = bounds, className = cls, isImage = false))
        }
        if (desc.isNotEmpty() && desc != text && out.size < MAX_COLLECTED_NODES) {
            out.add(CapturedScreenNode(text = desc, bounds = bounds, className = cls, isImage = false))
        }
        if (isImage && bounds != null && out.size < MAX_COLLECTED_NODES) {
            out.add(CapturedScreenNode(text = "", bounds = bounds, className = cls, isImage = true))
        }

        val count = node.childCount
        for (i in 0 until count) {
            if (out.size >= MAX_COLLECTED_NODES) break
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectScreenNodes(child, out, depth + 1)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureProductThumbnailApi30(
        orderId: String,
        dedupeKey: String,
        bounds: ScreenBounds,
    ) {
        val safeKey = dedupeKey.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40).ifBlank { "thumb" }
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hardwareBitmap: Bitmap? = null
                        var softwareBitmap: Bitmap? = null
                        var cropped: Bitmap? = null
                        var scaled: Bitmap? = null
                        try {
                            val buffer = screenshot.hardwareBuffer
                            val colorSpace = screenshot.colorSpace
                            hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                            buffer.close()
                            val hw = hardwareBitmap ?: return
                            softwareBitmap = hw.copy(Bitmap.Config.ARGB_8888, false) ?: return

                            val left = bounds.left.coerceIn(0, (softwareBitmap.width - 1).coerceAtLeast(0))
                            val top = bounds.top.coerceIn(0, (softwareBitmap.height - 1).coerceAtLeast(0))
                            val right = bounds.right.coerceIn(left + 1, softwareBitmap.width)
                            val bottom = bounds.bottom.coerceIn(top + 1, softwareBitmap.height)
                            val cropWidth = right - left
                            val cropHeight = bottom - top
                            if (cropWidth < 24 || cropHeight < 24) return

                            cropped = Bitmap.createBitmap(softwareBitmap, left, top, cropWidth, cropHeight)
                            val maxEdge = maxOf(cropped.width, cropped.height)
                            val targetBitmap = if (maxEdge > MAX_THUMB_EDGE_PX) {
                                val ratio = MAX_THUMB_EDGE_PX.toFloat() / maxEdge.toFloat()
                                val targetW = (cropped.width * ratio).toInt().coerceAtLeast(1)
                                val targetH = (cropped.height * ratio).toInt().coerceAtLeast(1)
                                scaled = Bitmap.createScaledBitmap(cropped, targetW, targetH, true)
                                scaled
                            } else {
                                cropped
                            }

                            val thumbDir = File(applicationContext.filesDir, "captured_thumbs").apply { mkdirs() }
                            val outFile = File(thumbDir, "$safeKey.jpg")
                            FileOutputStream(outFile).use { fos ->
                                targetBitmap.compress(Bitmap.CompressFormat.JPEG, 84, fos)
                            }
                            if (outFile.exists() && outFile.length() >= 32) {
                                LocalOrderRepository.getInstance(applicationContext)
                                    .updateCapturedThumbnail(orderId, "file://${outFile.absolutePath}")
                            }
                        } catch (_: Throwable) {
                            // 截屏裁剪失败静默跳过，不影响订单主流程
                        } finally {
                            scaled?.takeIf { it !== cropped }?.recycle()
                            cropped?.recycle()
                            softwareBitmap?.recycle()
                            hardwareBitmap?.recycle()
                        }
                    }

                    override fun onFailure(errorCode: Int) {
                        // 忽略无障碍截屏偶发限流失败
                    }
                },
            )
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
        private const val MAX_THUMB_EDGE_PX = 256
        private const val CHANNEL_ID = "instant_order_capture"
        private const val NOTIFICATION_REQUEST_CODE = 3101
        private const val NOTIFICATION_BASE_ID = 4000
    }
}
