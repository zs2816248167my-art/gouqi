package com.example.shoppinghub.data.update

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import com.example.shoppinghub.data.tracking.SimpleJson

data class AppUpdate(
    val versionName: String,
    val tagName: String,
    val apkUrl: String,
    val releaseNotes: String,
)

object AppVersionComparator {
    fun isNewer(candidate: String, current: String): Boolean {
        val candidateParts = parseVersion(candidate) ?: return false
        val currentParts = parseVersion(current) ?: return false
        val partCount = maxOf(candidateParts.size, currentParts.size)
        for (index in 0 until partCount) {
            val candidatePart = candidateParts.getOrElse(index) { 0 }
            val currentPart = currentParts.getOrElse(index) { 0 }
            if (candidatePart != currentPart) return candidatePart > currentPart
        }
        return false
    }

    private fun parseVersion(value: String): List<Int>? {
        val normalized = value.trim().removePrefix("v")
        if (!normalized.matches(Regex("\\d+(\\.\\d+){1,3}"))) return null
        return normalized.split('.').map { it.toIntOrNull() ?: return null }
    }
}

object GithubReleaseParser {
    fun parseLatestRelease(payload: String, currentVersionName: String): AppUpdate? {
        val release = SimpleJson.parseObject(payload) ?: throw IOException("GitHub 返回的版本信息格式无效")
        val tagName = release["tag_name"] as? String ?: throw IOException("版本信息缺少 tag_name")
        if (!tagName.matches(Regex("v\\d+(\\.\\d+){1,3}"))) {
            throw IOException("GitHub Release 版本号格式无效")
        }
        val versionName = tagName.removePrefix("v")
        if (!AppVersionComparator.isNewer(versionName, currentVersionName)) return null

        val assets = release["assets"] as? List<*> ?: throw IOException("版本信息中没有安装包")
        val expectedAssetName = "gouqi-$tagName-android.apk"
        val asset = assets.asSequence()
            .mapNotNull { it as? Map<*, *> }
            .firstOrNull { it["name"] == expectedAssetName }
            ?: throw IOException("新版本 $versionName 暂无 Android 安装包")
        val apkUrl = asset["browser_download_url"] as? String
            ?: throw IOException("版本信息缺少安装包下载地址")
        val downloadUrl = runCatching { URL(apkUrl) }.getOrNull()
        if (downloadUrl?.protocol != "https" || !downloadUrl.host.equals("github.com", ignoreCase = true)) {
            throw IOException("安装包下载地址无效")
        }

        return AppUpdate(
            versionName = versionName,
            tagName = tagName,
            apkUrl = apkUrl,
            releaseNotes = (release["body"] as? String).orEmpty().trim(),
        )
    }
}

class GithubReleaseUpdater(private val context: Context) {
    fun checkLatest(currentVersionName: String): AppUpdate? {
        val connection = (URL(LATEST_RELEASE_API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECTION_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "GouQi-Android-Updater")
        }
        return try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("GitHub 请求失败（HTTP $status）")
            val payload = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            GithubReleaseParser.parseLatestRelease(payload, currentVersionName)
        } finally {
            connection.disconnect()
        }
    }

    fun download(update: AppUpdate, onProgress: (Int) -> Unit): File {
        val updateDirectory = File(context.cacheDir, UPDATE_DIRECTORY)
        if (!updateDirectory.exists() && !updateDirectory.mkdirs()) {
            throw IOException("无法创建更新下载目录")
        }
        val outputFile = File(updateDirectory, "gouqi-${update.tagName}-android.apk")
        val partialFile = File(updateDirectory, "${outputFile.name}.part")
        if (outputFile.exists() && !outputFile.delete()) throw IOException("无法替换已有安装包")
        val connection = (URL(update.apkUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECTION_TIMEOUT_MS
            readTimeout = DOWNLOAD_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "GouQi-Android-Updater")
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) throw IOException("安装包下载失败（HTTP $status）")
            val totalBytes = connection.contentLengthLong
            if (totalBytes > MAX_APK_SIZE_BYTES) throw IOException("安装包大小异常，已取消下载")
            var downloadedBytes = 0L
            var lastReportedProgress = -1
            connection.inputStream.use { input ->
                FileOutputStream(partialFile).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloadedBytes += count
                        if (downloadedBytes > MAX_APK_SIZE_BYTES) throw IOException("安装包超过大小限制")
                        output.write(buffer, 0, count)
                        if (totalBytes > 0) {
                            val progress = ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
                            if (progress != lastReportedProgress) {
                                onProgress(progress)
                                lastReportedProgress = progress
                            }
                        }
                    }
                }
            }
            if (downloadedBytes == 0L) throw IOException("下载到的安装包为空")
            if (!partialFile.renameTo(outputFile)) throw IOException("无法保存下载的安装包")
            onProgress(100)
            return outputFile
        } catch (error: Exception) {
            partialFile.delete()
            throw error
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val UPDATE_DIRECTORY = "updates"
        private const val LATEST_RELEASE_API =
            "https://api.github.com/repos/zs2816248167my-art/gouqi/releases/latest"
        private const val CONNECTION_TIMEOUT_MS = 10_000
        private const val READ_TIMEOUT_MS = 15_000
        private const val DOWNLOAD_TIMEOUT_MS = 120_000
        private const val MAX_APK_SIZE_BYTES = 200L * 1024 * 1024
    }
}
