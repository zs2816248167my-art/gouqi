package com.example.shoppinghub.data.update

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.FutureTask

class AppUpdateCheckJobService : JobService() {
    private val handler = Handler(Looper.getMainLooper())
    private var task: FutureTask<Unit>? = null
    private var generation = 0

    override fun onStartJob(params: JobParameters): Boolean {
        val run = ++generation
        val context = applicationContext
        task = FutureTask {
            var failed = false
            try {
                @Suppress("DEPRECATION")
                val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
                val update = GithubReleaseUpdater(context).checkLatest(version)
                // 网络读取可能不响应中断，结果只在主线程且任务仍有效时落库。
                handler.post {
                    if (run == generation) {
                        val store = AppUpdateStore(context)
                        store.saveCheckResult(update, if (update == null) "当前已是最新版本" else "已发现新版本 v${update.versionName}，可下载更新")
                        synchronized(AppUpdateStore.notificationLock) {
                            if (update != null && store.shouldPostNotification(update) && AppUpdateNotifier.notifyUpdateAvailable(context, update)) store.markNotified(update.tagName)
                        }
                    }
                }
            } catch (_: Exception) {
                failed = true
            } finally {
                handler.post {
                    if (run == generation) { task = null; jobFinished(params, failed) }
                }
            }
        }
        Thread(task, "app-update-check").start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        generation++
        task?.cancel(true)
        task = null
        return true
    }

    override fun onDestroy() {
        generation++
        task?.cancel(true)
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    companion object {
        private const val JOB_ID = 7202
        fun schedulePeriodicCheck(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (scheduler.getPendingJob(JOB_ID) != null) return
            scheduler.schedule(JobInfo.Builder(JOB_ID, ComponentName(context, AppUpdateCheckJobService::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPeriodic(6 * 60 * 60 * 1000L).build())
        }
    }
}
