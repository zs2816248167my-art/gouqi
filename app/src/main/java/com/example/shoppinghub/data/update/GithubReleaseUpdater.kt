package com.example.shoppinghub.data.update

import android.content.Context
import com.example.shoppinghub.data.tracking.SimpleJson
import java.io.*
import java.net.HttpURLConnection
import java.net.URL

data class AppUpdate(val versionName: String, val tagName: String, val apkUrl: String, val releaseNotes: String)

object AppVersionComparator {
    private val versionRegex = Regex("\\d+(\\.\\d+){1,3}")
    fun isNewer(candidate: String, current: String): Boolean {
        val c = parse(candidate) ?: return false
        val cur = parse(current) ?: return false
        for (i in 0 until maxOf(c.size, cur.size)) {
            val a = c.getOrElse(i) { 0 }; val b = cur.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }
    private fun parse(value: String): List<Int>? {
        val norm = value.trim().removePrefix("v")
        return if (norm.matches(versionRegex)) norm.split('.').map { it.toIntOrNull() ?: return null } else null
    }
}

object GithubReleaseParser {
    private val tagRegex = Regex("v\\d+(\\.\\d+){1,3}")
    fun parseLatestRelease(payload: String, currentVersionName: String): AppUpdate? {
        val release = SimpleJson.parseObject(payload) ?: throw IOException("GitHub 返回的版本信息格式无效")
        val tagName = release["tag_name"] as? String ?: throw IOException("版本信息缺少 tag_name")
        if (!tagName.matches(tagRegex)) throw IOException("GitHub Release 版本号格式无效")
        val versionName = tagName.removePrefix("v")
        if (!AppVersionComparator.isNewer(versionName, currentVersionName)) return null
        val assets = release["assets"] as? List<*> ?: throw IOException("版本信息中没有安装包")
        val asset = assets.asSequence().mapNotNull { it as? Map<*, *> }
            .firstOrNull { it["name"] == "gouqi-$tagName-android.apk" }
            ?: throw IOException("新版本 $versionName 暂无 Android 安装包")
        val apkUrl = asset["browser_download_url"] as? String ?: throw IOException("版本信息缺少安装包下载地址")
        val url = runCatching { URL(apkUrl) }.getOrNull()
        if (url?.protocol != "https" || !url.host.equals("github.com", true)) throw IOException("安装包下载地址无效")
        return AppUpdate(versionName, tagName, apkUrl, (release["body"] as? String).orEmpty().trim())
    }
}

class GithubReleaseUpdater(private val context: Context) {
    fun checkLatest(currentVersionName: String): AppUpdate? {
        val conn = openConn(LATEST_RELEASE_API, READ_TIMEOUT_MS, acceptJson = true)
        return try {
            if (conn.responseCode !in 200..299) throw IOException("GitHub 请求失败（HTTP ${conn.responseCode}）")
            val payload = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            GithubReleaseParser.parseLatestRelease(payload, currentVersionName)
        } finally {
            conn.disconnect()
        }
    }

    fun download(update: AppUpdate, onProgress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, UPDATE_DIRECTORY)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("无法创建更新下载目录")
        val outFile = File(dir, "gouqi-${update.tagName}-android.apk")
        val partFile = File(dir, "${outFile.name}.part")
        if (outFile.exists() && !outFile.delete()) throw IOException("无法替换已有安装包")
        val conn = openConn(update.apkUrl, DOWNLOAD_TIMEOUT_MS, acceptJson = false)
        try {
            if (conn.responseCode !in 200..299) throw IOException("安装包下载失败（HTTP ${conn.responseCode}）")
            val total = conn.contentLengthLong
            if (total > MAX_APK_SIZE_BYTES) throw IOException("安装包大小异常，已取消下载")
            var downloaded = 0L; var lastProgress = -1
            conn.inputStream.use { input ->
                FileOutputStream(partFile).use { output ->
                    val buf = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        downloaded += n
                        if (downloaded > MAX_APK_SIZE_BYTES) throw IOException("安装包超过大小限制")
                        output.write(buf, 0, n)
                        if (total > 0) {
                            val p = ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                            if (p != lastProgress) { onProgress(p); lastProgress = p }
                        }
                    }
                }
            }
            if (downloaded == 0L) throw IOException("下载到的安装包为空")
            if (!partFile.renameTo(outFile)) throw IOException("无法保存下载的安装包")
            onProgress(100)
            return outFile
        } catch (e: Exception) {
            partFile.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun openConn(url: String, readTimeoutMs: Int, acceptJson: Boolean) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"; connectTimeout = CONNECTION_TIMEOUT_MS; readTimeout = readTimeoutMs
            instanceFollowRedirects = !acceptJson
            if (acceptJson) setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "GouQi-Android-Updater")
        }

    companion object {
        const val UPDATE_DIRECTORY = "updates"
        private const val LATEST_RELEASE_API = "https://api.github.com/repos/zs2816248167my-art/gouqi/releases/latest"
        private const val CONNECTION_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val DOWNLOAD_TIMEOUT_MS = 120_000
        private const val MAX_APK_SIZE_BYTES = 200L * 1024 * 1024
    }
}
