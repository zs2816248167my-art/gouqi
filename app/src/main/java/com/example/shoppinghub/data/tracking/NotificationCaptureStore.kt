package com.example.shoppinghub.data.tracking

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.example.shoppinghub.service.OrderNotificationListenerService

object NotificationCaptureStore {
    private const val PREFERENCES = "shopping_hub"
    private const val KEY_ENABLED = "notification_capture_enabled"
    private const val KEY_LAST_CAPTURE_AT = "notification_last_capture_at"
    private const val KEY_LAST_CAPTURE_SUMMARY = "notification_last_capture_summary"

    fun isEnabled(context: Context): Boolean = preferences(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun recordCapture(context: Context, summary: String, timestamp: Long = System.currentTimeMillis()) {
        preferences(context).edit()
            .putLong(KEY_LAST_CAPTURE_AT, timestamp)
            .putString(KEY_LAST_CAPTURE_SUMMARY, summary)
            .apply()
    }

    fun lastCaptureSummary(context: Context): String =
        preferences(context).getString(KEY_LAST_CAPTURE_SUMMARY, "").orEmpty()

    fun isSystemPermissionGranted(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.applicationContext.contentResolver,
            "enabled_notification_listeners",
        ).orEmpty()
        val flatName = ComponentName(context.applicationContext, OrderNotificationListenerService::class.java).flattenToString()
        val shortName = ComponentName(context.applicationContext, OrderNotificationListenerService::class.java).flattenToShortString()
        return enabled.split(':').any { it.equals(flatName, ignoreCase = true) || it.equals(shortName, ignoreCase = true) }
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
