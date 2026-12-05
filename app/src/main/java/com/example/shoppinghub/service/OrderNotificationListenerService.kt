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
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "shoppinghub-notification-capture").apply { isDaemon = true }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val posted = sbn ?: return
        if (posted.packageName == packageName) return

        val extras = posted.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val body = bigText.ifBlank { text }
        if (body.isBlank() && title.isBlank()) return

        if (AccessibilityCaptureStore.isEnabled(applicationContext)) {
            val capturedOrder = CheckoutCaptureEngine.getInstance().onPaymentNotification(
                packageName = posted.packageName,
                title = title,
                text = body,
            )
            if (capturedOrder != null) {
                executor.execute {
                    runCatching {
                        LocalOrderRepository.getInstance(applicationContext).upsertCapturedOrder(capturedOrder)
                        BackgroundOrderSyncManager.getInstance(applicationContext)
                            .onOrderNotificationCaptured(capturedOrder.platform)
                        val price = if (capturedOrder.totalAmountFen > 0L) " ¥${capturedOrder.totalAmountFen.toYuan()}" else ""
                        AccessibilityCaptureStore.recordCapture(
                            applicationContext,
                            "${capturedOrder.platform.label} · ${capturedOrder.title.take(18)}$price",
                        )
                    }
                }
            }
        }

        if (!NotificationCaptureStore.isEnabled(applicationContext)) return

        val parcel = ParcelMessageParser.parse(
            text = body,
            packageName = posted.packageName,
            titleHint = title,
        ) ?: return

        executor.execute {
            runCatching {
                LocalOrderRepository.getInstance(applicationContext).upsertCapturedParcel(parcel)
                BackgroundOrderSyncManager.getInstance(applicationContext)
                    .onOrderNotificationCaptured(parcel.platform)
                val summary = buildString {
                    append(parcel.platform.label)
                    if (!parcel.pickupCode.isNullOrBlank()) append(" · 取件码 ${parcel.pickupCode}")
                    else if (parcel.trackingNo.isNotBlank()) append(" · ${parcel.trackingNo}")
                }
                NotificationCaptureStore.recordCapture(applicationContext, summary)
            }
        }
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }
}
