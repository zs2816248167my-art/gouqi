package com.example.shoppinghub.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.example.shoppinghub.data.integration.PlatformSessionStore

/**
 * System JobScheduler fallback that wakes periodic order synchronization when the OS stops
 * the process or a dataSync foreground service reaches its system time limit.
 */
class OrderSyncJobService : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val connected = PlatformSessionStore.connectedPlatforms(applicationContext)
        val enabled = PlatformSessionStore.isBackgroundSyncEnabled(applicationContext)
        if (connected.isEmpty() || !enabled) {
            return false
        }
        BackgroundOrderSyncManager.getInstance(applicationContext).runOneShotBackgroundSync {
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 4102
        private const val PERIODIC_INTERVAL_MS = 15 * 60 * 1_000L

        fun scheduleOrCancel(context: Context) {
            val appContext = context.applicationContext
            val scheduler = appContext.getSystemService(JobScheduler::class.java) ?: return
            val hasConnected = PlatformSessionStore.connectedPlatforms(appContext).isNotEmpty()
            val enabled = PlatformSessionStore.isBackgroundSyncEnabled(appContext)

            if (!hasConnected || !enabled) {
                scheduler.cancel(JOB_ID)
                return
            }

            if (scheduler.getPendingJob(JOB_ID) != null) return

            val jobInfo = JobInfo.Builder(
                JOB_ID,
                ComponentName(appContext, OrderSyncJobService::class.java),
            )
                .setPeriodic(PERIODIC_INTERVAL_MS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(false)
                .build()

            runCatching { scheduler.schedule(jobInfo) }
        }
    }
}
