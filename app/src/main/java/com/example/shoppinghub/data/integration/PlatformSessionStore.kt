package com.example.shoppinghub.data.integration

import android.content.Context
import android.webkit.CookieManager
import com.example.shoppinghub.data.model.ShoppingPlatform
import java.security.MessageDigest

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
        preferences(context).getBoolean(connectedKey(platform), false)

    fun connectedPlatforms(context: Context): Set<ShoppingPlatform> =
        ShoppingPlatform.syncablePlatforms.filterTo(linkedSetOf()) { isConnected(context, it) }

    fun markConnected(context: Context, platform: ShoppingPlatform) {
        preferences(context).edit()
            .putBoolean(connectedKey(platform), true)
            .putBoolean(needsReloginKey(platform), false)
            .putString(lastStatusKey(platform), "已连接，进入软件时自动扫描")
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

    fun lastReconciledAt(context: Context, platform: ShoppingPlatform): Long =
        preferences(context).getLong("platform_reconciled_${platform.name}", 0L)

    fun recordReconciliation(context: Context, platform: ShoppingPlatform, timestamp: Long = System.currentTimeMillis()) {
        preferences(context).edit().putLong("platform_reconciled_${platform.name}", timestamp).apply()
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
            cookies[name]?.takeIf { it.isNotBlank() && it != "null" && it != "undefined" }
                ?.let { "$name:$it" }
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

    /** 订单显示与同步时间窗口（天），0 表示不限制时间 */
    fun orderMaxAgeDays(context: Context): Int =
        preferences(context).getInt(KEY_ORDER_MAX_AGE_DAYS, DEFAULT_ORDER_MAX_AGE_DAYS).coerceAtLeast(0)

    fun setOrderMaxAgeDays(context: Context, days: Int) {
        preferences(context).edit().putInt(KEY_ORDER_MAX_AGE_DAYS, days.coerceAtLeast(0)).apply()
    }

    /** 订单显示与单平台单轮同步最大数量，0 表示不限制数量 */
    fun orderMaxCount(context: Context): Int =
        preferences(context).getInt(KEY_ORDER_MAX_COUNT, DEFAULT_ORDER_MAX_COUNT).coerceAtLeast(0)

    fun setOrderMaxCount(context: Context, count: Int) {
        preferences(context).edit().putInt(KEY_ORDER_MAX_COUNT, count.coerceAtLeast(0)).apply()
    }

    /** 是否优先使用桌面浏览器 UA（默认开启，避免网页登录挤掉手机端拼多多等 App） */
    fun isDesktopUaPreferred(context: Context, platform: ShoppingPlatform): Boolean =
        preferences(context).getBoolean("$KEY_DESKTOP_UA_PREFIX${platform.name}", true)

    fun setDesktopUaPreferred(context: Context, platform: ShoppingPlatform, desktop: Boolean) {
        preferences(context).edit().putBoolean("$KEY_DESKTOP_UA_PREFIX${platform.name}", desktop).apply()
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
