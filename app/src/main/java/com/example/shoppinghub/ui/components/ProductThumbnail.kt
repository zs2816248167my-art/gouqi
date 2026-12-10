package com.example.shoppinghub.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Log
import android.util.LruCache
import android.webkit.CookieManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.platformColor
import java.io.File
import java.net.*
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private object ThumbnailCache {
    private const val TAG = "ProductThumbnail"
    private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    private val jfsPathRe = Regex("^(?:/)?(?:(?:[Nn]\\d+|pop|mobilecms)/)?(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE)
    private val jfsPrefixRe = Regex("^(?:[Nn]\\d+|pop|mobilecms)/", RegexOption.IGNORE_CASE)
    private val jdSizeRe = Regex("(https?://[^/]*360buyimg\\.com/)[^/]+/(?:s\\d+x\\d+_)?jfs/", RegexOption.IGNORE_CASE)
    private val formatStrippers = listOf(
        Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE) to ".$1",
        Regex("\\.avif(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
        Regex("\\.(jpe?g|png|webp)(?:![^/?#]*)?\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE) to ".$1",
        Regex("\\.dpg(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
        Regex("!cc_\\d+x\\d+(?:[^/?#]*)?(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
        Regex("!q\\d+(?:\\.dpg)?(?:\\.webp)?(?=$|[?#])", RegexOption.IGNORE_CASE) to "",
    )
    private val refererRules = listOf(
        listOf("360buyimg.com", "jd.com") to "https://order.jd.com/",
        listOf("alicdn.com", "taobao.com", "tmall.com") to "https://buyertrade.taobao.com/",
        listOf("pddpic.com", "yangkeduo.com", "pinduoduo.com") to "https://yangkeduo.com/",
        listOf("byteimg.com", "douyinpic.com", "douyin.com") to "https://www.douyin.com/",
    )

    private data class DownloadResult(val bytes: ByteArray? = null, val statusCode: Int? = null, val contentType: String? = null, val byteCount: Int? = null, val failure: String? = null)

    private val memory = object : LruCache<String, ImageBitmap>(12 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = maxOf(1, (value.width * value.height * 4) / 1024)
    }
    private val cacheScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightMutex = Mutex()
    private val inFlight = mutableMapOf<String, Deferred<ImageBitmap?>>()

    fun getFromMemory(url: String): ImageBitmap? = normalizeUrl(url)?.let(memory::get)

    suspend fun load(context: Context, rawUrl: String, platform: ShoppingPlatform): ImageBitmap? {
        val url = normalizeUrl(rawUrl) ?: return null.also { Log.d(TAG, "thumbnail_failed platform=${platform.name} stage=normalize reason=invalid_url") }
        memory.get(url)?.let { return it }
        val appContext = context.applicationContext
        val deferred = inFlightMutex.withLock {
            memory.get(url)?.let { return it }
            inFlight.getOrPut(url) { cacheScope.async { loadFromDiskOrNetwork(appContext, url, platform) } }
        }
        return try { deferred.await() } finally {
            inFlightMutex.withLock { if (inFlight[url] === deferred) inFlight.remove(url) }
        }
    }

    private fun loadFromDiskOrNetwork(appContext: Context, url: String, platform: ShoppingPlatform): ImageBitmap? {
        memory.get(url)?.let { return it }
        if (url.startsWith("file://", ignoreCase = true)) {
            val localBytes = loadVerifiedLocalFileBytes(appContext, url)
                ?: return null.also { Log.d(TAG, "thumbnail_failed platform=${platform.name} stage=local_file reason=unavailable") }
            return decodeSampledBitmap(localBytes, platform)?.also { memory.put(url, it) }
        }
        val cacheDir = File(appContext.cacheDir, "product_thumbs")
        val diskFile = File(cacheDir, sha256(url))
        if (diskFile.exists() && diskFile.length() in 32..2_000_000) {
            runCatching { diskFile.readBytes() }.getOrNull()?.let { decodeSampledBitmap(it, platform) }?.let {
                memory.put(url, it)
                return it
            }
            runCatching { diskFile.delete() }
        }

        val attempts = mutableListOf<String>()
        for ((idx, candidate) in buildCandidateUrls(url).withIndex()) {
            for (sendReferer in listOf(true, false)) {
                val res = downloadBytes(candidate, sendReferer)
                val summary = "candidate=$idx${if (sendReferer) "r" else "n"}:http=${res.statusCode ?: "io"}:type=${res.contentType ?: "unknown"}:bytes=${res.byteCount ?: res.bytes?.size ?: 0}"
                val bytes = res.bytes
                if (bytes == null) { attempts += "$summary:result=${res.failure ?: "request_failed"}"; continue }
                val bitmap = decodeSampledBitmap(bytes, platform)
                if (bitmap == null) { attempts += "$summary:result=decode_failed"; continue }
                if (attempts.isNotEmpty()) Log.d(TAG, "thumbnail_recovered platform=${platform.name} attempts=${(attempts + "$summary:result=decoded").joinToString(";")}")
                runCatching { cacheDir.mkdirs(); diskFile.writeBytes(bytes) }
                memory.put(url, bitmap)
                return bitmap
            }
        }
        if (attempts.isNotEmpty()) Log.d(TAG, "thumbnail_failed platform=${platform.name} stage=network attempts=${attempts.joinToString(";")}")
        return null
    }

    private fun loadVerifiedLocalFileBytes(appContext: Context, fileUrl: String): ByteArray? = runCatching {
        val target = File(URI(fileUrl)).canonicalFile
        val inSandbox = listOf(appContext.filesDir, appContext.cacheDir).any { target.path.startsWith(it.canonicalPath + File.separator) }
        if (!inSandbox || !target.isFile || target.length() !in 32..4_000_000) null else target.readBytes()
    }.getOrNull()

    private fun normalizeUrl(raw: String): String? {
        val t = raw.trim()
        if (t.isEmpty() || t.equals("done", true) || t.equals("null", true) || t.equals("undefined", true)) return null
        return when {
            t.startsWith("//") -> "https:$t"
            t.startsWith("http://", true) -> "https://${t.substring(7)}"
            t.startsWith("https://", true) || t.startsWith("file://", true) -> t
            jfsPathRe.containsMatchIn(t) -> {
                val clean = t.removePrefix("/")
                if (jfsPrefixRe.containsMatchIn(clean)) "https://img10.360buyimg.com/$clean" else "https://img10.360buyimg.com/n1/$clean"
            }
            else -> null
        }
    }

    private fun buildCandidateUrls(url: String): List<String> {
        val stripped = formatStrippers.fold(url) { acc, (re, rep) -> acc.replace(re, rep) }
        val noCrop = stripped.replace(Regex("![^/?#]+(?=$|[?#])"), "")
        val jdN1 = noCrop.replace(jdSizeRe, "$1n1/jfs/")
        val jdN0 = noCrop.replace(jdSizeRe, "$1n0/jfs/")
        val jdHost = if (jdN1.contains("360buyimg.com", true)) jdN1.replace(Regex("https?://[^/]*360buyimg\\.com/", RegexOption.IGNORE_CASE), "https://img10.360buyimg.com/") else ""
        return listOf(stripped, noCrop, jdN1, jdN0, jdHost, url).filter(String::isNotBlank).distinct()
    }

    private fun downloadBytes(urlString: String, sendReferer: Boolean): DownloadResult {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                connectTimeout = 6_000; readTimeout = 8_000; instanceFollowRedirects = true
                setRequestProperty("User-Agent", MOBILE_UA)
                setRequestProperty("Accept", "image/jpeg,image/png,image/webp,*/*;q=0.8")
                if (sendReferer) {
                    val host = runCatching { URL(urlString).host.lowercase() }.getOrNull()
                    if (host != null) refererRules.firstOrNull { (keys, _) -> keys.any(host::contains) }?.second?.let { setRequestProperty("Referer", it) }
                }
                runCatching { CookieManager.getInstance().getCookie(urlString) }.getOrNull()?.takeIf(String::isNotBlank)?.let { setRequestProperty("Cookie", it) }
            }
            val status = conn.responseCode
            val contentType = conn.contentType?.substringBefore(';')?.trim()?.lowercase()?.take(48)?.takeIf(String::isNotBlank)
            if (status !in 200..299) DownloadResult(statusCode = status, contentType = contentType)
            else {
                val bytes = conn.inputStream.use { it.readBytes() }
                if (bytes.size in 32..2_000_000) DownloadResult(bytes, status, contentType, bytes.size)
                else DownloadResult(statusCode = status, contentType = contentType, byteCount = bytes.size, failure = "bytes_rejected")
            }
        } catch (e: Exception) { DownloadResult(failure = e.javaClass.simpleName) } finally { conn?.disconnect() }
    }

    private fun decodeSampledBitmap(bytes: ByteArray, platform: ShoppingPlatform): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            while (maxDim / sample > 256) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }.onFailure { Log.d(TAG, "thumbnail_decode_exception platform=${platform.name} type=${it.javaClass.simpleName} bytes=${bytes.size}") }.getOrNull()
        if (decoded == null) Log.d(TAG, "thumbnail_decode_failed platform=${platform.name} mime=${bounds.outMimeType ?: "unknown"} dimensions=${bounds.outWidth}x${bounds.outHeight} bytes=${bytes.size}")
        return decoded?.asImageBitmap()
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
}

private val CategoryIcons: List<Pair<List<String>, ImageVector>> = listOf(
    listOf("键盘", "键帽", "轴体") to Icons.Filled.Keyboard,
    listOf("耳机", "音响", "音箱", "耳麦") to Icons.Filled.Headphones,
    listOf("外套", "衣", "裤", "鞋", "帽", "防晒", "袜", "T恤") to Icons.Filled.Checkroom,
    listOf("咖啡", "茶", "饮", "奶", "水", "杯") to Icons.Filled.LocalCafe,
    listOf("果", "莓", "零食", "粮", "食品", "肉", "面包", "坚果") to Icons.Filled.ShoppingBasket,
    listOf("扩展", "鼠标", "手机", "电脑", "数码", "充电", "线", "表") to Icons.Filled.Devices,
    listOf("纸", "巾", "衣液", "日用", "护肤", "洗") to Icons.Filled.ShoppingBag,
)

@Composable
fun ProductThumbnail(
    imageUrl: String?, title: String, platform: ShoppingPlatform,
    modifier: Modifier = Modifier, size: Dp = 76.dp, quantity: Int = 1,
) {
    val context = LocalContext.current
    val colors = LinearTheme.colors
    val normalized = remember(imageUrl) { imageUrl?.trim()?.takeIf(String::isNotEmpty) }
    var bitmap by remember(normalized) { mutableStateOf(normalized?.let(ThumbnailCache::getFromMemory)) }
    LaunchedEffect(normalized) { if (normalized != null && bitmap == null) bitmap = ThumbnailCache.load(context, normalized, platform) }

    val imageAlpha by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(260), label = "thumbFade")
    val accent = platformColor(platform, colors.isDark)
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .border(BorderStroke(1.dp, colors.border), shape)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f), colors.surfaceSubtle))),
        contentAlignment = Alignment.Center,
    ) {
        val icon = CategoryIcons.firstOrNull { (keys, _) -> keys.any(title::contains) }?.second ?: Icons.Filled.Inventory2
        Icon(icon, contentDescription = title, tint = accent.copy(alpha = 0.85f), modifier = Modifier.size(size * 0.42f))
        bitmap?.let { Image(it, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = imageAlpha }) }
        if (quantity > 1) {
            Text(
                text = "×$quantity", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp).clip(RoundedCornerShape(5.dp))
                    .background(Color(0xCC0C0E14)).border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}
