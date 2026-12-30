package com.example.shoppinghub.data.integration

/** 只有同一账号的全部订单列表确实读到末页，才允许据此移除本地平台订单。 */
data class PlatformSnapshotEvidence(
    val accountKey: String,
    val authenticated: Boolean,
    val allOrdersScope: Boolean,
    val reachedEnd: Boolean,
    val truncated: Boolean = false,
    val parseFailed: Boolean = false,
) {
    val permitsReconciliation: Boolean
        get() = accountKey.isNotBlank() && authenticated && allOrdersScope && reachedEnd && !truncated && !parseFailed
}

enum class SyncMode { FULL, INCREMENTAL }

object SyncPolicy {
    const val AUTH_FAILURE_CONFIRM_TICKS = 4
    const val MAX_AUTO_NAV_TO_ORDERS = 2
    const val AUTO_NAV_COOLDOWN_MS = 2_500L
    const val NOTIFICATION_SYNC_DEBOUNCE_MS = 30_000L
    const val FULL_RECONCILIATION_INTERVAL_MS = 24L * 60L * 60L * 1_000L

    fun isSyncDue(isConnected: Boolean, needsRelogin: Boolean, lastSyncAt: Long, nowMillis: Long, intervalMs: Long): Boolean =
        isConnected && !needsRelogin && (lastSyncAt <= 0L || nowMillis - lastSyncAt >= intervalMs.coerceAtLeast(1_000L))

    fun isNotificationSyncDue(isConnected: Boolean, needsRelogin: Boolean, lastNotificationSyncAt: Long, nowMillis: Long): Boolean =
        isConnected && !needsRelogin && (lastNotificationSyncAt <= 0L || nowMillis - lastNotificationSyncAt >= NOTIFICATION_SYNC_DEBOUNCE_MS)

    fun isFullReconciliationDue(
        lastReconciledAt: Long,
        nowMillis: Long,
        intervalMs: Long = FULL_RECONCILIATION_INTERVAL_MS,
    ): Boolean = lastReconciledAt <= 0L || nowMillis - lastReconciledAt >= intervalMs.coerceAtLeast(1_000L)

    fun shouldConfirmAuthFailure(consecutiveFailures: Int): Boolean = consecutiveFailures >= AUTH_FAILURE_CONFIRM_TICKS

    fun dengLuShiBaiCiShu(previous: Int, isLoginPage: Boolean, loginRequired: Boolean, loading: Boolean): Int =
        if (!loading && (isLoginPage || loginRequired)) previous + 1 else 0

    fun shouldAutoNavigateToOrders(
        isLoginPage: Boolean,
        loginRequired: Boolean,
        isOrderPage: Boolean,
        hasAuthSignal: Boolean,
        attempts: Int,
        lastAttemptMs: Long,
        nowMs: Long,
        riskChallenge: Boolean = false,
    ): Boolean = !riskChallenge && !isLoginPage && !loginRequired && !isOrderPage && hasAuthSignal &&
        attempts < MAX_AUTO_NAV_TO_ORDERS && (lastAttemptMs <= 0L || nowMs - lastAttemptMs >= AUTO_NAV_COOLDOWN_MS)

    fun resolveSyncMode(lastSyncAt: Long, forceFull: Boolean): SyncMode =
        if (forceFull || lastSyncAt <= 0L) SyncMode.FULL else SyncMode.INCREMENTAL
}
