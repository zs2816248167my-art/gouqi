package com.example.shoppinghub.service

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.app.*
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
import com.example.shoppinghub.data.capture.*
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.data.repository.LocalOrderRepository
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.*

class OrderAccessibilityService : AccessibilityService() {
    private val scheduler = Executors.newSingleThreadScheduledExecutor { Thread(it, "shoppinghub-accessibility-capture").apply { isDaemon = true } }
    private val screenshotExecutor = Executors.newSingleThreadExecutor { Thread(it, "shoppinghub-accessibility-shot").apply { isDaemon = true } }
    private val pendingLock = Any()
    private var pendingTask: ScheduledFuture<*>? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !AccessibilityCaptureStore.isEnabled(applicationContext)) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isEmpty() || pkg == packageName) return
        val cls = event.className?.toString()
        synchronized(pendingLock) {
            pendingTask?.cancel(false)
            pendingTask = scheduler.schedule({ processActiveWindow(pkg, cls) }, DEBOUNCE_MS, TimeUnit.MILLISECONDS)
        }
    }

    override fun onInterrupt() { synchronized(pendingLock) { pendingTask?.cancel(false); pendingTask = null } }

    override fun onDestroy() {
        onInterrupt(); scheduler.shutdownNow(); screenshotExecutor.shutdownNow(); super.onDestroy()
    }

    private fun processActiveWindow(eventPkg: String, eventClass: String?) {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val pkg = root.packageName?.toString()?.takeIf(String::isNotBlank) ?: eventPkg
        val nodes = ArrayList<CapturedScreenNode>(120)
        collectScreenNodes(root, nodes, 0)
        if (nodes.isEmpty()) return
        val dm = applicationContext.resources.displayMetrics
        val captured = CheckoutCaptureEngine.getInstance().onScreenNodes(pkg, eventClass, nodes, dm.widthPixels, dm.heightPixels) ?: return

        runCatching {
            val repo = LocalOrderRepository.getInstance(applicationContext)
            val (savedOrder, isNew) = repo.upsertCapturedOrderWithMeta(captured)
            if (repo.findOrderById(savedOrder.id) == null) return@runCatching
            if (isNew) {
                val price = if (captured.totalAmountFen > 0L) " ¥${captured.totalAmountFen.toYuan()}" else ""
                AccessibilityCaptureStore.recordCapture(applicationContext, "${captured.platform.label} · ${captured.title.take(18)}$price")
                postCapturedNotification(captured)
            }
            val bounds = captured.productImageBounds
            if (savedOrder.items.firstOrNull()?.imageUrl.isNullOrBlank() && bounds != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                captureProductThumbnailApi30(savedOrder.id, captured.dedupeKey, bounds)
            }
            if (PlatformSessionStore.isConnected(applicationContext, captured.platform)) {
                BackgroundOrderSyncManager.getInstance(applicationContext).onOrderNotificationCaptured(captured.platform)
            }
        }
    }

    private fun collectScreenNodes(node: AccessibilityNodeInfo?, out: MutableList<CapturedScreenNode>, depth: Int) {
        if (node == null || depth > MAX_TREE_DEPTH || out.size >= MAX_COLLECTED_NODES || !node.isVisibleToUser) return
        val rect = Rect().also(node::getBoundsInScreen)
        val bounds = if (rect.width() > 0 && rect.height() > 0) ScreenBounds(rect.left, rect.top, rect.right, rect.bottom) else null
        val cls = node.className?.toString()
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.isNotEmpty()) out.add(CapturedScreenNode(text, bounds, cls, false))
        if (desc.isNotEmpty() && desc != text && out.size < MAX_COLLECTED_NODES) out.add(CapturedScreenNode(desc, bounds, cls, false))
        if (cls?.contains("Image", true) == true && bounds != null && out.size < MAX_COLLECTED_NODES) out.add(CapturedScreenNode("", bounds, cls, true))
        for (i in 0 until node.childCount) {
            if (out.size >= MAX_COLLECTED_NODES) break
            runCatching { node.getChild(i) }.getOrNull()?.let { collectScreenNodes(it, out, depth + 1) }
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun captureProductThumbnailApi30(orderId: String, dedupeKey: String, bounds: ScreenBounds) {
        val safeKey = dedupeKey.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40).ifBlank { "thumb" }
        runCatching {
            takeScreenshot(Display.DEFAULT_DISPLAY, screenshotExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    var hw: Bitmap? = null; var sw: Bitmap? = null; var cropped: Bitmap? = null; var scaled: Bitmap? = null
                    try {
                        val buffer = screenshot.hardwareBuffer
                        hw = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace); buffer.close()
                        sw = hw?.copy(Bitmap.Config.ARGB_8888, false) ?: return
                        val left = bounds.left.coerceIn(0, (sw.width - 1).coerceAtLeast(0))
                        val top = bounds.top.coerceIn(0, (sw.height - 1).coerceAtLeast(0))
                        val w = bounds.right.coerceIn(left + 1, sw.width) - left
                        val h = bounds.bottom.coerceIn(top + 1, sw.height) - top
                        if (w < 24 || h < 24) return
                        cropped = Bitmap.createBitmap(sw, left, top, w, h)
                        val maxEdge = maxOf(cropped.width, cropped.height)
                        val target = if (maxEdge > MAX_THUMB_EDGE_PX) {
                            val r = MAX_THUMB_EDGE_PX.toFloat() / maxEdge
                            Bitmap.createScaledBitmap(cropped, (cropped.width * r).toInt().coerceAtLeast(1), (cropped.height * r).toInt().coerceAtLeast(1), true).also { scaled = it }
                        } else cropped
                        val outFile = File(File(applicationContext.filesDir, "captured_thumbs").apply { mkdirs() }, "$safeKey.jpg")
                        FileOutputStream(outFile).use { target.compress(Bitmap.CompressFormat.JPEG, 84, it) }
                        if (outFile.exists() && outFile.length() >= 32) {
                            LocalOrderRepository.getInstance(applicationContext).updateCapturedThumbnail(orderId, "file://${outFile.absolutePath}")
                        }
                    } catch (_: Throwable) {
                    } finally {
                        scaled?.takeIf { it !== cropped }?.recycle(); cropped?.recycle(); sw?.recycle(); hw?.recycle()
                    }
                }
                override fun onFailure(errorCode: Int) = Unit
            })
        }
    }

    private fun postCapturedNotification(order: CapturedCheckoutOrder) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "下单即刻导入提醒", NotificationManager.IMPORTANCE_DEFAULT).apply { description = "在购物软件付款成功后即时提醒已自动导入本机" })
        }
        val pi = PendingIntent.getActivity(
            applicationContext, NOTIFICATION_REQUEST_CODE,
            Intent(applicationContext, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val priceText = if (order.totalAmountFen > 0L) " · ¥${order.totalAmountFen.toYuan()}" else ""
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("已自动导入${order.platform.label}订单")
            .setContentText("${order.title}$priceText")
            .setContentIntent(pi).setAutoCancel(true).setPriority(NotificationCompat.PRIORITY_DEFAULT).build()
        runCatching { manager.notify((System.currentTimeMillis() and 0x7FFF).toInt() + NOTIFICATION_BASE_ID, notif) }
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
