package com.example.shoppinghub.data.integration

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPolicyTest {
    @Test
    fun zhiLeiJiMingQueDengLuTiShi() {
        assertEquals(0, SyncPolicy.dengLuShiBaiCiShu(3, false, false, false))
        assertEquals(0, SyncPolicy.dengLuShiBaiCiShu(3, true, true, true))
        assertEquals(4, SyncPolicy.dengLuShiBaiCiShu(3, true, false, false))
        assertEquals(4, SyncPolicy.dengLuShiBaiCiShu(3, false, true, false))
    }

    @Test
    fun isSyncDueRespectsConnectionExpiryAndInterval() {
        assertFalse(SyncPolicy.isSyncDue(isConnected = false, needsRelogin = false, lastSyncAt = 0L, nowMillis = 10_000L, intervalMs = 60_000L))
        assertFalse(SyncPolicy.isSyncDue(isConnected = true, needsRelogin = true, lastSyncAt = 0L, nowMillis = 10_000L, intervalMs = 60_000L))
        assertTrue(SyncPolicy.isSyncDue(isConnected = true, needsRelogin = false, lastSyncAt = 0L, nowMillis = 10_000L, intervalMs = 60_000L))
        assertFalse(SyncPolicy.isSyncDue(isConnected = true, needsRelogin = false, lastSyncAt = 50_000L, nowMillis = 90_000L, intervalMs = 60_000L))
        assertTrue(SyncPolicy.isSyncDue(isConnected = true, needsRelogin = false, lastSyncAt = 50_000L, nowMillis = 110_000L, intervalMs = 60_000L))
    }

    @Test
    fun fullReconciliationIsDueAfterTwentyFourHoursOrWhenNeverReconciled() {
        val interval = SyncPolicy.FULL_RECONCILIATION_INTERVAL_MS
        assertTrue(SyncPolicy.isFullReconciliationDue(lastReconciledAt = 0L, nowMillis = interval))
        assertFalse(SyncPolicy.isFullReconciliationDue(lastReconciledAt = 10_000L, nowMillis = 10_000L + interval - 1L))
        assertTrue(SyncPolicy.isFullReconciliationDue(lastReconciledAt = 10_000L, nowMillis = 10_000L + interval))
        assertTrue(SyncPolicy.isFullReconciliationDue(lastReconciledAt = 10_000L, nowMillis = 11_000L, intervalMs = 0L))
    }

    @Test
    fun notificationSyncRunsImmediatelyAndDebouncesRepeatedNotifications() {
        assertTrue(
            SyncPolicy.isNotificationSyncDue(
                isConnected = true,
                needsRelogin = false,
                lastNotificationSyncAt = 0L,
                nowMillis = 10_000L,
            ),
        )
        assertFalse(
            SyncPolicy.isNotificationSyncDue(
                isConnected = true,
                needsRelogin = false,
                lastNotificationSyncAt = 10_000L,
                nowMillis = 39_999L,
            ),
        )
        assertTrue(
            SyncPolicy.isNotificationSyncDue(
                isConnected = true,
                needsRelogin = false,
                lastNotificationSyncAt = 10_000L,
                nowMillis = 40_000L,
            ),
        )
        assertFalse(
            SyncPolicy.isNotificationSyncDue(
                isConnected = false,
                needsRelogin = false,
                lastNotificationSyncAt = 0L,
                nowMillis = 10_000L,
            ),
        )
        assertFalse(
            SyncPolicy.isNotificationSyncDue(
                isConnected = true,
                needsRelogin = true,
                lastNotificationSyncAt = 0L,
                nowMillis = 10_000L,
            ),
        )
    }

    @Test
    fun shouldConfirmAuthFailureRequiresMultipleConsecutiveTicks() {
        assertFalse(SyncPolicy.shouldConfirmAuthFailure(0))
        assertFalse(SyncPolicy.shouldConfirmAuthFailure(1))
        assertFalse(SyncPolicy.shouldConfirmAuthFailure(3))
        assertTrue(SyncPolicy.shouldConfirmAuthFailure(SyncPolicy.AUTH_FAILURE_CONFIRM_TICKS))
        assertTrue(SyncPolicy.shouldConfirmAuthFailure(SyncPolicy.AUTH_FAILURE_CONFIRM_TICKS + 1))
    }

    @Test
    fun shouldAutoNavigateToOrdersGuardsAgainstLoginPagesAndLoops() {
        assertTrue(
            SyncPolicy.shouldAutoNavigateToOrders(
                isLoginPage = false,
                loginRequired = false,
                isOrderPage = false,
                hasAuthSignal = true,
                attempts = 0,
                lastAttemptMs = 0L,
                nowMs = 10_000L,
            ),
        )
        assertFalse(
            SyncPolicy.shouldAutoNavigateToOrders(
                isLoginPage = true,
                loginRequired = false,
                isOrderPage = false,
                hasAuthSignal = true,
                attempts = 0,
                lastAttemptMs = 0L,
                nowMs = 10_000L,
            ),
        )
        assertFalse(
            SyncPolicy.shouldAutoNavigateToOrders(
                isLoginPage = false,
                loginRequired = false,
                isOrderPage = true,
                hasAuthSignal = true,
                attempts = 0,
                lastAttemptMs = 0L,
                nowMs = 10_000L,
            ),
        )
        assertFalse(
            SyncPolicy.shouldAutoNavigateToOrders(
                isLoginPage = false,
                loginRequired = false,
                isOrderPage = false,
                hasAuthSignal = true,
                attempts = 1,
                lastAttemptMs = 9_000L,
                nowMs = 10_000L,
            ),
        )
        assertFalse(
            SyncPolicy.shouldAutoNavigateToOrders(
                isLoginPage = false,
                loginRequired = false,
                isOrderPage = false,
                hasAuthSignal = true,
                attempts = SyncPolicy.MAX_AUTO_NAV_TO_ORDERS,
                lastAttemptMs = 1_000L,
                nowMs = 20_000L,
            ),
        )
    }

    @Test
    fun shouldAutoNavigateToOrdersDoesNotInterruptRiskChallenge() {
        assertFalse(
            SyncPolicy.shouldAutoNavigateToOrders(
                isLoginPage = false,
                loginRequired = false,
                isOrderPage = false,
                hasAuthSignal = true,
                attempts = 0,
                lastAttemptMs = 0L,
                nowMs = 10_000L,
                riskChallenge = true,
            ),
        )
    }

    @Test
    fun resolveSyncModeChoosesFullOnFirstSyncOrForce() {
        assertEquals(SyncMode.FULL, SyncPolicy.resolveSyncMode(lastSyncAt = 0L, forceFull = false))
        assertEquals(SyncMode.FULL, SyncPolicy.resolveSyncMode(lastSyncAt = 123_456L, forceFull = true))
        assertEquals(SyncMode.INCREMENTAL, SyncPolicy.resolveSyncMode(lastSyncAt = 123_456L, forceFull = false))
    }
}
