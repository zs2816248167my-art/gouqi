package com.example.shoppinghub.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.shoppinghub.data.capture.AccessibilityCaptureStore
import com.example.shoppinghub.data.capture.CheckoutCaptureEngine
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.tracking.NotificationCaptureStore
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import java.util.concurrent.Executors

class OrderNotificationListenerService : NotificationListenerService() {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "shoppinghub-notification-capture").apply { isDaemon = true } }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        if (posted.packageName == packageName) return
        val extras = posted.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
            .ifBlank { extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty() }
        if (body.isBlank() && title.isBlank()) return
        if (AccessibilityCaptureStore.isEnabled(applicationContext)) {
            CheckoutCaptureEngine.getInstance().onPaymentNotification(posted.packageName, title, body)?.let { order ->
                executor.execute {
                    runCatching {
                        LocalOrderRepository.getInstance(applicationContext).upsertCapturedOrder(order)
                        BackgroundOrderSyncManager.getInstance(applicationContext).onOrderNotificationCaptured(order.platform)
                        val price = if (order.totalAmountFen > 0L) " ¥${order.totalAmountFen.toYuan()}" else ""
                        AccessibilityCaptureStore.recordCapture(applicationContext, "${order.platform.label} · ${order.title.take(18)}$price")
                    }
                }
            }
        }
        if (!NotificationCaptureStore.isEnabled(applicationContext)) return
        val parcel = ParcelMessageParser.parse(text = body, packageName = posted.packageName, titleHint = title) ?: return
        executor.execute {
            runCatching {
                LocalOrderRepository.getInstance(applicationContext).upsertCapturedParcel(parcel)
                BackgroundOrderSyncManager.getInstance(applicationContext).onOrderNotificationCaptured(parcel.platform)
                val detail = when {
                    !parcel.pickupCode.isNullOrBlank() -> " · 取件码 ${parcel.pickupCode}"
                    parcel.trackingNo.isNotBlank() -> " · ${parcel.trackingNo}"
                    else -> ""
                }
                NotificationCaptureStore.recordCapture(applicationContext, "${parcel.platform.label}$detail")
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
