package com.example.shoppinghub.data.capture

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.example.shoppinghub.service.OrderAccessibilityService

object AccessibilityCaptureStore {
    private const val PREFERENCES = "shopping_hub"
    private const val KEY_ENABLED = "accessibility_capture_enabled"
    private const val KEY_LAST_CAPTURE_AT = "accessibility_last_capture_at"
    private const val KEY_LAST_CAPTURE_SUMMARY = "accessibility_last_capture_summary"
    private const val KEY_CAPTURE_COUNT = "accessibility_capture_count"

    fun isEnabled(context: Context): Boolean = preferences(context).getBoolean(KEY_ENABLED, true)

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun recordCapture(context: Context, summary: String, timestamp: Long = System.currentTimeMillis()) {
        val prefs = preferences(context)
        val currentCount = prefs.getInt(KEY_CAPTURE_COUNT, 0)
        prefs.edit()
            .putLong(KEY_LAST_CAPTURE_AT, timestamp)
            .putString(KEY_LAST_CAPTURE_SUMMARY, summary)
            .putInt(KEY_CAPTURE_COUNT, currentCount + 1)
            .apply()
    }

    fun lastCaptureSummary(context: Context): String =
        preferences(context).getString(KEY_LAST_CAPTURE_SUMMARY, "").orEmpty()

    fun captureCount(context: Context): Int =
        preferences(context).getInt(KEY_CAPTURE_COUNT, 0)

    fun isSystemServiceEnabled(context: Context): Boolean {
        val appContext = context.applicationContext
        val accessibilityOn = runCatching {
            Settings.Secure.getInt(appContext.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED)
        }.getOrDefault(0) == 1
        if (!accessibilityOn) return false

        val enabledServices = Settings.Secure.getString(
            appContext.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
        ).orEmpty()
        val component = ComponentName(appContext, OrderAccessibilityService::class.java)
        val flatName = component.flattenToString()
        val shortName = component.flattenToShortString()
        return enabledServices.split(':').any {
            it.equals(flatName, ignoreCase = true) || it.equals(shortName, ignoreCase = true)
        }
    }

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
