package com.example.shoppinghub.data.update

import android.content.Context

/** 更新提示决策不依赖 Android，可直接进行 JVM 单元测试。 */
object AppUpdatePromptPolicy {
    fun shouldAutoPrompt(update: AppUpdate?, ignoredTag: String?) =
        update != null && ignoredTag != update.tagName

    fun shouldPostNotification(update: AppUpdate?, ignoredTag: String?, notifiedTag: String?) =
        shouldAutoPrompt(update, ignoredTag) && notifiedTag != update?.tagName

    fun ignoredTagAfterCheck(update: AppUpdate?, ignoredTag: String?): String? =
        if (update != null && ignoredTag != null && AppVersionComparator.isNewer(update.versionName, ignoredTag)) null else ignoredTag
}

class AppUpdateStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    val ignoredTag: String? get() = prefs.getString("ignored_tag", null)
    val notifiedTag: String? get() = prefs.getString("notified_tag", null)
    val lastStatus: String get() = prefs.getString("last_status", "尚未检查").orEmpty()
    val lastCheckedAt: Long get() = prefs.getLong("last_checked_at", 0L)

    fun ignoreVersion(tagName: String) { prefs.edit().putString("ignored_tag", tagName).apply() }
    fun markNotified(tagName: String) { prefs.edit().putString("notified_tag", tagName).apply() }
    fun clearIgnored() { prefs.edit().remove("ignored_tag").apply() }
    fun shouldAutoPrompt(update: AppUpdate?) = shouldAutoPrompt(update, ignoredTag)
    fun shouldPostNotification(update: AppUpdate?) = shouldPostNotification(update, ignoredTag, notifiedTag)

    fun loadCachedUpdate(): AppUpdate? {
        val version = prefs.getString("version_name", null)?.takeIf(String::isNotBlank) ?: return null
        val tag = prefs.getString("tag_name", null)?.takeIf(String::isNotBlank) ?: return null
        val url = prefs.getString("apk_url", null)?.takeIf(String::isNotBlank) ?: return null
        return AppUpdate(version, tag, url, prefs.getString("release_notes", "").orEmpty())
    }

    fun saveCheckResult(update: AppUpdate?, status: String, checkedAt: Long = System.currentTimeMillis()) {
        prefs.edit().apply {
            putLong("last_checked_at", checkedAt)
            putString("last_status", status)
            if (AppUpdatePromptPolicy.ignoredTagAfterCheck(update, ignoredTag) != ignoredTag) remove("ignored_tag")
            if (update == null) {
                remove("version_name"); remove("tag_name"); remove("apk_url"); remove("release_notes")
            } else {
                putString("version_name", update.versionName); putString("tag_name", update.tagName)
                putString("apk_url", update.apkUrl); putString("release_notes", update.releaseNotes)
            }
        }.apply()
    }

    companion object {
        fun shouldAutoPrompt(update: AppUpdate?, ignoredTag: String?) = AppUpdatePromptPolicy.shouldAutoPrompt(update, ignoredTag)
        fun shouldPostNotification(update: AppUpdate?, ignoredTag: String?, notifiedTag: String?) =
            AppUpdatePromptPolicy.shouldPostNotification(update, ignoredTag, notifiedTag)

        /** 前后台共享通知去重锁，避免同时检查时重复投递。 */
        val notificationLock = Any()
    }
}
