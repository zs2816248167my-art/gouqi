package com.example.shoppinghub.data.integration

import android.content.Context
import android.webkit.CookieManager
import com.example.shoppinghub.data.model.ShoppingPlatform
import java.security.MessageDigest

object PlatformSessionStore {
    private const val PREFERENCES = "shopping_hub"
    const val DEFAULT_SYNC_COOLDOWN_MS = 3 * 60 * 1_000L
    const val DEFAULT_BACKGROUND_INTERVAL_MS = 2 * 60 * 1_000L
    val SUPPORTED_INTERVALS_MS = listOf(60_000L, 120_000L, 300_000L, 900_000L)
    const val DEFAULT_ORDER_MAX_AGE_DAYS = 90
    val SUPPORTED_ORDER_MAX_AGE_DAYS = listOf(7, 30, 90, 180, 365, 0)
    const val DEFAULT_ORDER_MAX_COUNT = 100
    val SUPPORTED_ORDER_MAX_COUNTS = listOf(20, 50, 100, 200, 500, 0)
    private const val KEY_BACKGROUND_SYNC_ENABLED = "background_sync_enabled"
    private const val KEY_BACKGROUND_INTERVAL_MS = "background_sync_interval_ms"
    private const val KEY_ORDER_MAX_AGE_DAYS = "order_max_age_days"
    private const val KEY_ORDER_MAX_COUNT = "order_max_count"
    private const val KEY_DESKTOP_UA_PREFIX = "platform_desktop_ua_"

    fun isConnected(context: Context, platform: ShoppingPlatform): Boolean =
        prefs(context).getBoolean(connectedKey(platform), false)

    fun connectedPlatforms(context: Context): Set<ShoppingPlatform> =
        ShoppingPlatform.syncablePlatforms.filterTo(linkedSetOf()) { isConnected(context, it) }

    fun markConnected(context: Context, platform: ShoppingPlatform) {
        prefs(context).edit()
            .putBoolean(connectedKey(platform), true)
            .putBoolean(reloginKey(platform), false)
            .remove(yuanYinKey(platform))
            .putString(statusKey(platform), "已连接，进入软件时自动扫描")
            .apply()
    }

    fun disconnect(context: Context, platform: ShoppingPlatform) {
        prefs(context).edit()
            .putBoolean(connectedKey(platform), false)
            .remove(reloginKey(platform))
            .remove(yuanYinKey(platform))
            .remove(lastSyncKey(platform))
            .remove(statusKey(platform))
            .apply()
    }

    fun lastSyncAt(context: Context, platform: ShoppingPlatform): Long = prefs(context).getLong(lastSyncKey(platform), 0L)
    fun recordSync(context: Context, platform: ShoppingPlatform, timestamp: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong(lastSyncKey(platform), timestamp).putBoolean(reloginKey(platform), false)
            .remove(yuanYinKey(platform)).apply()
    }

    fun lastReconciledAt(context: Context, platform: ShoppingPlatform): Long =
        prefs(context).getLong("platform_reconciled_${platform.name}", 0L)

    fun recordReconciliation(context: Context, platform: ShoppingPlatform, timestamp: Long = System.currentTimeMillis()) {
        prefs(context).edit().putLong("platform_reconciled_${platform.name}", timestamp).apply()
    }

    /** 只使用稳定的用户标识；登录令牌可能轮换，不能充当账号。落盘仅保存散列值。 */
    fun currentAccountKey(platform: ShoppingPlatform): String? {
        val url = PlatformOrderPageScript.ORDER_URLS[platform] ?: return null
        val cookies = runCatching {
            PlatformCookieAuthChecker.parseCookies(CookieManager.getInstance().getCookie(url))
        }.getOrDefault(emptyMap())
        val names = when (platform) {
            ShoppingPlatform.JD -> listOf("pt_pin", "pin")
            ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL -> listOf("unb")
            ShoppingPlatform.PDD -> listOf("pdd_user_id")
            ShoppingPlatform.DOUYIN -> listOf("uid_tt")
            ShoppingPlatform.OTHER -> emptyList()
        }
        val account = names.firstNotNullOfOrNull { name ->
            cookies[name]?.takeIf { it.isNotBlank() && it != "null" && it != "undefined" }?.let { "$name:$it" }
        } ?: return null
        return MessageDigest.getInstance("SHA-256").digest(account.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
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

    fun isBackgroundSyncEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_BACKGROUND_SYNC_ENABLED, true)
    fun setBackgroundSyncEnabled(context: Context, enabled: Boolean) = prefs(context).edit().putBoolean(KEY_BACKGROUND_SYNC_ENABLED, enabled).apply()
    fun syncIntervalMs(context: Context): Long =
        prefs(context).getLong(KEY_BACKGROUND_INTERVAL_MS, DEFAULT_BACKGROUND_INTERVAL_MS).takeIf { it in SUPPORTED_INTERVALS_MS } ?: DEFAULT_BACKGROUND_INTERVAL_MS
    fun setSyncIntervalMs(context: Context, intervalMs: Long) =
        prefs(context).edit().putLong(KEY_BACKGROUND_INTERVAL_MS, intervalMs.takeIf { it in SUPPORTED_INTERVALS_MS } ?: DEFAULT_BACKGROUND_INTERVAL_MS).apply()
    fun orderMaxAgeDays(context: Context): Int = prefs(context).getInt(KEY_ORDER_MAX_AGE_DAYS, DEFAULT_ORDER_MAX_AGE_DAYS).coerceAtLeast(0)
    fun setOrderMaxAgeDays(context: Context, days: Int) = prefs(context).edit().putInt(KEY_ORDER_MAX_AGE_DAYS, days.coerceAtLeast(0)).apply()
    fun orderMaxCount(context: Context): Int = prefs(context).getInt(KEY_ORDER_MAX_COUNT, DEFAULT_ORDER_MAX_COUNT).coerceAtLeast(0)
    fun setOrderMaxCount(context: Context, count: Int) = prefs(context).edit().putInt(KEY_ORDER_MAX_COUNT, count.coerceAtLeast(0)).apply()
    fun isDesktopUaPreferred(context: Context, platform: ShoppingPlatform): Boolean = prefs(context).getBoolean("$KEY_DESKTOP_UA_PREFIX${platform.name}", true)
    fun setDesktopUaPreferred(context: Context, platform: ShoppingPlatform, desktop: Boolean) = prefs(context).edit().putBoolean("$KEY_DESKTOP_UA_PREFIX${platform.name}", desktop).apply()
    fun needsRelogin(context: Context, platform: ShoppingPlatform): Boolean = prefs(context).getBoolean(reloginKey(platform), false)
    fun setNeedsRelogin(context: Context, platform: ShoppingPlatform, needed: Boolean, yuanYin: String? = null) {
        if (!needed && !needsRelogin(context, platform)) return
        prefs(context).edit().putBoolean(reloginKey(platform), needed)
            .putString(yuanYinKey(platform), if (needed) yuanYin else null).apply()
    }
    fun chongDengYuanYin(context: Context, platform: ShoppingPlatform): String =
        prefs(context).getString(yuanYinKey(platform), null).orEmpty()
    fun lastStatus(context: Context, platform: ShoppingPlatform): String = prefs(context).getString(statusKey(platform), "").orEmpty()
    fun setLastStatus(context: Context, platform: ShoppingPlatform, status: String) = prefs(context).edit().putString(statusKey(platform), status).apply()

    private fun connectedKey(p: ShoppingPlatform) = if (p == ShoppingPlatform.PDD) "pdd_session_connected" else "platform_connected_${p.name}"
    private fun lastSyncKey(p: ShoppingPlatform) = if (p == ShoppingPlatform.PDD) "pdd_last_sync_at" else "platform_last_sync_${p.name}"
    private fun reloginKey(p: ShoppingPlatform) = "platform_needs_relogin_${p.name}"
    private fun yuanYinKey(p: ShoppingPlatform) = "platform_relogin_reason_${p.name}"
    private fun statusKey(p: ShoppingPlatform) = "platform_last_status_${p.name}"
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
}
