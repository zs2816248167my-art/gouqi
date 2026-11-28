package com.example.shoppinghub.data.integration

import android.content.Context
import com.example.shoppinghub.data.model.ShoppingPlatform

object PlatformSessionStore {
    private const val PREFERENCES = "shopping_hub"
    const val DEFAULT_SYNC_COOLDOWN_MS = 3 * 60 * 1_000L
    const val DEFAULT_BACKGROUND_INTERVAL_MS = 2 * 60 * 1_000L
    val SUPPORTED_INTERVALS_MS = listOf(
        60 * 1_000L,
        2 * 60 * 1_000L,
        5 * 60 * 1_000L,
        15 * 60 * 1_000L,
    )

    private const val KEY_BACKGROUND_SYNC_ENABLED = "background_sync_enabled"
    private const val KEY_BACKGROUND_INTERVAL_MS = "background_sync_interval_ms"

    fun isConnected(context: Context, platform: ShoppingPlatform): Boolean =
        preferences(context).getBoolean(connectedKey(platform), false)

    fun connectedPlatforms(context: Context): Set<ShoppingPlatform> =
        ShoppingPlatform.entries.filterTo(linkedSetOf()) { isConnected(context, it) }

    fun markConnected(context: Context, platform: ShoppingPlatform) {
        preferences(context).edit()
            .putBoolean(connectedKey(platform), true)
            .putBoolean(needsReloginKey(platform), false)
            .putString(lastStatusKey(platform), "已连接，后台自动同步中")
            .apply()
    }

    fun disconnect(context: Context, platform: ShoppingPlatform) {
        preferences(context).edit()
            .putBoolean(connectedKey(platform), false)
            .remove(needsReloginKey(platform))
            .remove(lastSyncKey(platform))
            .remove(lastStatusKey(platform))
            .apply()
    }

    fun lastSyncAt(context: Context, platform: ShoppingPlatform): Long =
        preferences(context).getLong(lastSyncKey(platform), 0L)

    fun recordSync(context: Context, platform: ShoppingPlatform, timestamp: Long = System.currentTimeMillis()) {
        preferences(context).edit()
            .putLong(lastSyncKey(platform), timestamp)
            .putBoolean(needsReloginKey(platform), false)
            .apply()
    }

    fun shouldAutoSync(
        context: Context,
        platform: ShoppingPlatform,
        nowMillis: Long = System.currentTimeMillis(),
        cooldownMillis: Long = DEFAULT_SYNC_COOLDOWN_MS,
    ): Boolean {
        if (!isConnected(context, platform) || needsRelogin(context, platform)) return false
        val last = lastSyncAt(context, platform)
        return last <= 0L || nowMillis - last >= cooldownMillis
    }

    fun isBackgroundSyncEnabled(context: Context): Boolean =
        preferences(context).getBoolean(KEY_BACKGROUND_SYNC_ENABLED, true)

    fun setBackgroundSyncEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_BACKGROUND_SYNC_ENABLED, enabled).apply()
    }

    fun syncIntervalMs(context: Context): Long {
        val saved = preferences(context).getLong(KEY_BACKGROUND_INTERVAL_MS, DEFAULT_BACKGROUND_INTERVAL_MS)
        return if (saved in SUPPORTED_INTERVALS_MS) saved else DEFAULT_BACKGROUND_INTERVAL_MS
    }

    fun setSyncIntervalMs(context: Context, intervalMs: Long) {
        val valid = if (intervalMs in SUPPORTED_INTERVALS_MS) intervalMs else DEFAULT_BACKGROUND_INTERVAL_MS
        preferences(context).edit().putLong(KEY_BACKGROUND_INTERVAL_MS, valid).apply()
    }

    fun needsRelogin(context: Context, platform: ShoppingPlatform): Boolean =
        preferences(context).getBoolean(needsReloginKey(platform), false)

    fun setNeedsRelogin(context: Context, platform: ShoppingPlatform, needed: Boolean) {
        preferences(context).edit().putBoolean(needsReloginKey(platform), needed).apply()
    }

    fun lastStatus(context: Context, platform: ShoppingPlatform): String =
        preferences(context).getString(lastStatusKey(platform), "").orEmpty()

    fun setLastStatus(context: Context, platform: ShoppingPlatform, status: String) {
        preferences(context).edit().putString(lastStatusKey(platform), status).apply()
    }

    private fun connectedKey(platform: ShoppingPlatform): String =
        if (platform == ShoppingPlatform.PDD) "pdd_session_connected" else "platform_connected_${platform.name}"

    private fun lastSyncKey(platform: ShoppingPlatform): String =
        if (platform == ShoppingPlatform.PDD) "pdd_last_sync_at" else "platform_last_sync_${platform.name}"

    private fun needsReloginKey(platform: ShoppingPlatform): String =
        "platform_needs_relogin_${platform.name}"

    private fun lastStatusKey(platform: ShoppingPlatform): String =
        "platform_last_status_${platform.name}"

    private fun preferences(context: Context) =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}