package com.example.shoppinghub.data.integration

enum class SyncMode {
    FULL,
    INCREMENTAL,
}

/**
 * Pure-Kotlin decision policy for background auto-sync scheduling, auth confirmation, and redirects.
 */
object SyncPolicy {
    const val AUTH_FAILURE_CONFIRM_TICKS = 4
    const val MAX_AUTO_NAV_TO_ORDERS = 2
    const val AUTO_NAV_COOLDOWN_MS = 2_500L
    const val NOTIFICATION_SYNC_DEBOUNCE_MS = 30_000L

    fun isSyncDue(
        isConnected: Boolean,
        needsRelogin: Boolean,
        lastSyncAt: Long,
        nowMillis: Long,
        intervalMs: Long,
    ): Boolean {
        if (!isConnected || needsRelogin) return false
        if (lastSyncAt <= 0L) return true
        return nowMillis - lastSyncAt >= intervalMs.coerceAtLeast(1_000L)
    }

    fun shouldConfirmAuthFailure(consecutiveFailures: Int): Boolean =
        consecutiveFailures >= AUTH_FAILURE_CONFIRM_TICKS

    fun shouldAutoNavigateToOrders(
        isLoginPage: Boolean,
        loginRequired: Boolean,
        isOrderPage: Boolean,
        hasAuthSignal: Boolean,
        attempts: Int,
        lastAttemptMs: Long,
        nowMs: Long,
        riskChallenge: Boolean = false,
    ): Boolean {
        if (riskChallenge || isLoginPage || loginRequired || isOrderPage || !hasAuthSignal) return false
        if (attempts >= MAX_AUTO_NAV_TO_ORDERS) return false
        return lastAttemptMs <= 0L || (nowMs - lastAttemptMs) >= AUTO_NAV_COOLDOWN_MS
    }

    fun resolveSyncMode(lastSyncAt: Long, forceFull: Boolean): SyncMode =
        if (forceFull || lastSyncAt <= 0L) SyncMode.FULL else SyncMode.INCREMENTAL
}
