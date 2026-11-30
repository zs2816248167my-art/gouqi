package com.example.shoppinghub.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import android.webkit.CookieManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.LocalCafe
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.ShoppingBasket
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.platformColor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

private object ThumbnailCache {
    private const val TAG = "ProductThumbnail"

    private data class DownloadResult(
        val bytes: ByteArray? = null,
        val statusCode: Int? = null,
        val contentType: String? = null,
        val byteCount: Int? = null,
        val failure: String? = null,
    )

    // 按 12MB 内存上限管理缩略图，避免固定条数在高清大图下占用过高内存
    private val memory = object : LruCache<String, ImageBitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            maxOf(1, (value.width * value.height * 4) / 1024)
    }
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightMutex = Mutex()
    private val inFlight = mutableMapOf<String, Deferred<ImageBitmap?>>()

    fun getFromMemory(url: String): ImageBitmap? = normalizeUrl(url)?.let(memory::get)

    suspend fun load(context: Context, rawUrl: String, platform: ShoppingPlatform): ImageBitmap? {
        val url = normalizeUrl(rawUrl) ?: run {
            logDiagnostic("thumbnail_failed platform=${platform.name} stage=normalize reason=invalid_url")
            return null
        }
        memory.get(url)?.let { return it }

        val appContext = context.applicationContext
        val deferred = inFlightMutex.withLock {
            memory.get(url)?.let { return it }
            inFlight[url] ?: cacheScope.async {
                loadFromDiskOrNetwork(appContext, url, platform)
            }.also { inFlight[url] = it }
        }
        return try {
            deferred.await()
        } finally {
            inFlightMutex.withLock {
                if (inFlight[url] === deferred) {
                    inFlight.remove(url)
                }
            }
        }
    }

    private fun loadFromDiskOrNetwork(appContext: Context, url: String, platform: ShoppingPlatform): ImageBitmap? {
        memory.get(url)?.let { return it }
        if (url.startsWith("file://", ignoreCase = true)) {
            val localBytes = loadVerifiedLocalFileBytes(appContext, url) ?: run {
                logDiagnostic("thumbnail_failed platform=${platform.name} stage=local_file reason=unavailable")
                return null
            }
            return decodeSampledBitmap(localBytes, platform)?.also { bitmap ->
                memory.put(url, bitmap)
            }
        }
        val cacheDir = File(appContext.cacheDir, "product_thumbs")
        val diskFile = File(cacheDir, sha256(url))

        if (diskFile.exists() && diskFile.length() in 32..2_000_000) {
            val cachedBytes = runCatching { diskFile.readBytes() }.getOrNull()
            val cachedBitmap = cachedBytes?.let { decodeSampledBitmap(it, platform) }
            if (cachedBitmap != null) {
                memory.put(url, cachedBitmap)
                return cachedBitmap
            }
            // 旧版若误存了不可解码字节（如 AVIF），立即清理并按候选地址重新拉取
            runCatching { diskFile.delete() }
        }

        val attempts = mutableListOf<String>()
        for ((candidateIndex, candidate) in buildCandidateUrls(url).withIndex()) {
            for (sendReferer in listOf(true, false)) {
                val response = downloadBytes(candidate, sendReferer)
                val downloaded = response.bytes
                val responseSummary = buildString {
                    append("candidate=$candidateIndex")
                    append(if (sendReferer) "r" else "n")
                    append(":http=").append(response.statusCode ?: "io")
                    append(":type=").append(response.contentType ?: "unknown")
                    append(":bytes=").append(response.byteCount ?: downloaded?.size ?: 0)
                }
                if (downloaded == null) {
                    attempts += "$responseSummary:result=${response.failure ?: "request_failed"}"
                    continue
                }

                val bitmap = decodeSampledBitmap(downloaded, platform)
                if (bitmap == null) {
                    attempts += "$responseSummary:result=decode_failed"
                    continue
                }
                if (attempts.isNotEmpty()) {
                    logDiagnostic(
                        "thumbnail_recovered platform=${platform.name} attempts=${(attempts + "$responseSummary:result=decoded").joinToString(";")}",
                    )
                }
                runCatching {
                    cacheDir.mkdirs()
                    diskFile.writeBytes(downloaded)
                }
                memory.put(url, bitmap)
                return bitmap
            }
        }
        if (attempts.isNotEmpty()) {
            logDiagnostic("thumbnail_failed platform=${platform.name} stage=network attempts=${attempts.joinToString(";")}")
        }
        return null
    }

    private fun loadVerifiedLocalFileBytes(appContext: Context, fileUrl: String): ByteArray? = runCatching {
        val target = File(java.net.URI(fileUrl)).canonicalFile
        val filesRoot = appContext.filesDir.canonicalPath
        val cacheRoot = appContext.cacheDir.canonicalPath
        val targetPath = target.path
        val inSandbox = targetPath.startsWith(filesRoot + File.separator) ||
            targetPath.startsWith(cacheRoot + File.separator)
        if (!inSandbox || !target.isFile || target.length() !in 32..4_000_000) return@runCatching null
        target.readBytes()
    }.getOrNull()

    private fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() ||
            trimmed.equals("done", ignoreCase = true) ||
            trimmed.equals("null", ignoreCase = true) ||
            trimmed.equals("undefined", ignoreCase = true)
        ) {
            return null
        }
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) -> "https://${trimmed.substring(7)}"
            trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("file://", ignoreCase = true) -> trimmed
            Regex("^(?:/)?(?:(?:[Nn]\\d+|pop|mobilecms)/)?(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE).containsMatchIn(trimmed) -> {
                val cleanPath = trimmed.removePrefix("/")
                if (Regex("^(?:[Nn]\\d+|pop|mobilecms)/", RegexOption.IGNORE_CASE).containsMatchIn(cleanPath)) {
                    "https://img10.360buyimg.com/$cleanPath"
                } else {
                    "https://img10.360buyimg.com/n1/$cleanPath"
                }
            }
            else -> null
        }
    }

    private fun buildCandidateUrls(url: String): List<String> {
        val strippedFormat = url
            .replace(Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE), ".$1")
            .replace(Regex("\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE), ".$1")
            .replace(Regex("\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE), "")
            .replace(Regex("!cc_\\d+x\\d+(?:[^/?#]*)?(?=$|[?#])", RegexOption.IGNORE_CASE), "")
            .replace(Regex("!q\\d+(?:\\.dpg)?(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE), "")
        val strippedCrop = strippedFormat.replace(Regex("![^/?#]+(?=$|[?#])"), "")
        val jdN1Size = strippedCrop.replace(
            Regex("(https?://[^/]*360buyimg\\.com/)[^/]+/(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE),
            "$1n1/jfs/",
        )
        val jdN0Size = strippedCrop.replace(
            Regex("(https?://[^/]*360buyimg\\.com/)[^/]+/(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE),
            "$1n0/jfs/",
        )
        val jdHostFallback = if (jdN1Size.contains("360buyimg.com", ignoreCase = true)) {
            jdN1Size.replace(Regex("https?://[^/]*360buyimg\\.com/", RegexOption.IGNORE_CASE), "https://img10.360buyimg.com/")
        } else {
            ""
        }
        return listOf(strippedFormat, strippedCrop, jdN1Size, jdN0Size, jdHostFallback, url)
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun refererForUrl(urlString: String): String? {
        val host = runCatching { URL(urlString).host.lowercase() }.getOrNull() ?: return null
        return when {
            host.contains("360buyimg.com") || host.contains("jd.com") -> "https://order.jd.com/"
            host.contains("alicdn.com") || host.contains("taobao.com") || host.contains("tmall.com") ->
                "https://buyertrade.taobao.com/"
            host.contains("pddpic.com") || host.contains("yangkeduo.com") || host.contains("pinduoduo.com") ->
                "https://yangkeduo.com/"
            host.contains("byteimg.com") || host.contains("douyinpic.com") || host.contains("douyin.com") ->
                "https://www.douyin.com/"
            else -> null
        }
    }

    private fun downloadBytes(urlString: String, sendReferer: Boolean): DownloadResult {
        var connection: HttpURLConnection? = null
        return try {
            val activeConnection = URL(urlString).openConnection() as HttpURLConnection
            connection = activeConnection
            activeConnection.connectTimeout = 6_000
            activeConnection.readTimeout = 8_000
            activeConnection.instanceFollowRedirects = true
            activeConnection.setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
            )
            activeConnection.setRequestProperty("Accept", "image/jpeg,image/png,image/webp,*/*;q=0.8")
            if (sendReferer) {
                refererForUrl(urlString)?.let { activeConnection.setRequestProperty("Referer", it) }
            }
            runCatching { CookieManager.getInstance().getCookie(urlString) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?.let { activeConnection.setRequestProperty("Cookie", it) }

            val status = activeConnection.responseCode
            val contentType = activeConnection.contentType
                ?.substringBefore(';')
                ?.trim()
                ?.lowercase()
                ?.take(48)
                ?.takeIf(String::isNotBlank)
            if (status !in 200..299) {
                DownloadResult(statusCode = status, contentType = contentType)
            } else {
                val bytes = activeConnection.inputStream.use { it.readBytes() }
                if (bytes.size in 32..2_000_000) {
                    DownloadResult(bytes, status, contentType, bytes.size)
                } else {
                    DownloadResult(statusCode = status, contentType = contentType, byteCount = bytes.size, failure = "bytes_rejected")
                }
            }
        } catch (error: Exception) {
            DownloadResult(failure = error.javaClass.simpleName)
        } finally {
            connection?.disconnect()
        }
    }

    private fun decodeSampledBitmap(bytes: ByteArray, platform: ShoppingPlatform): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sampleSize > 256) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }.onFailure { error ->
            logDiagnostic("thumbnail_decode_exception platform=${platform.name} type=${error.javaClass.simpleName} bytes=${bytes.size}")
        }.getOrNull()

        if (decoded == null) {
            logDiagnostic(
                "thumbnail_decode_failed platform=${platform.name} mime=${bounds.outMimeType ?: "unknown"} " +
                    "dimensions=${bounds.outWidth}x${bounds.outHeight} bytes=${bytes.size}",
            )
        }
        return decoded?.asImageBitmap()
    }

    private fun logDiagnostic(message: String) {
        Log.d(TAG, message)
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}

@Composable
fun ProductThumbnail(
    imageUrl: String?,
    title: String,
    platform: ShoppingPlatform,
    modifier: Modifier = Modifier,
    size: Dp = 76.dp,
    quantity: Int = 1,
) {
    val context = LocalContext.current
    val colors = LinearTheme.colors
    val normalized = remember(imageUrl) { imageUrl?.trim()?.takeIf(String::isNotEmpty) }
    var bitmap by remember(normalized) {
        mutableStateOf(normalized?.let(ThumbnailCache::getFromMemory))
    }

    LaunchedEffect(normalized) {
        if (normalized != null && bitmap == null) {
            bitmap = ThumbnailCache.load(context, normalized, platform)
        }
    }

    val imageAlpha by animateFloatAsState(
        targetValue = if (bitmap != null) 1f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "thumbFade",
    )

    val accent = platformColor(platform, colors.isDark)
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(BorderStroke(1.dp, colors.border), shape)
            .background(
                Brush.linearGradient(
                    listOf(
                        accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                        colors.surfaceSubtle,
                    ),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = categoryIconFor(title),
            contentDescription = title,
            tint = accent.copy(alpha = 0.85f),
            modifier = Modifier.size(size * 0.42f),
        )
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = imageAlpha },
            )
        }

        if (quantity > 1) {
            Text(
                text = "×$quantity",
                color = Color.White,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color(0xCC0C0E14))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

private fun categoryIconFor(title: String): ImageVector = when {
    listOf("键盘", "键帽", "轴体").any(title::contains) -> Icons.Filled.Keyboard
    listOf("耳机", "音响", "音箱", "耳麦").any(title::contains) -> Icons.Filled.Headphones
    listOf("外套", "衣", "裤", "鞋", "帽", "防晒", "袜", "T恤").any(title::contains) -> Icons.Filled.Checkroom
    listOf("咖啡", "茶", "饮", "奶", "水", "杯").any(title::contains) -> Icons.Filled.LocalCafe
    listOf("果", "莓", "零食", "粮", "食品", "肉", "面包", "坚果").any(title::contains) -> Icons.Filled.ShoppingBasket
    listOf("扩展", "鼠标", "手机", "电脑", "数码", "充电", "线", "表").any(title::contains) -> Icons.Filled.Devices
    listOf("纸", "巾", "衣液", "日用", "护肤", "洗").any(title::contains) -> Icons.Filled.ShoppingBag
    else -> Icons.Filled.Inventory2
}
