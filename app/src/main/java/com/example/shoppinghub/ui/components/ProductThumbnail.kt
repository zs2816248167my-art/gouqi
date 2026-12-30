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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.ui.window.Dialog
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
import com.example.shoppinghub.data.integration.WebOrderPageParser
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.platformColor
import java.io.File
import java.net.*
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private object ThumbnailCache {
    private const val TAG = "ProductThumbnail"
    private const val MOBILE_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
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

    private val yiJiaZai = MutableSharedFlow<String>()

    // 同一商品可同时出现在标题和明细中，重试成功后通知仍在显示失败状态的视图。
    suspend fun dengDaiHuanCun(rawUrl: String): ImageBitmap? {
        val url = normalizeUrl(rawUrl) ?: return null
        yiJiaZai.onSubscription { if (memory.get(url) != null) emit(url) }.first { it == url }
        return memory.get(url)
    }

    fun getFromMemory(url: String): ImageBitmap? = normalizeUrl(url)?.let(memory::get)

    suspend fun load(context: Context, rawUrl: String, platform: ShoppingPlatform): ImageBitmap? {
        val url = normalizeUrl(rawUrl) ?: return null.also { Log.d(TAG, "thumbnail_failed platform=${platform.name} stage=normalize reason=invalid_url") }
        memory.get(url)?.let { return it }
        val appContext = context.applicationContext
        val deferred = inFlightMutex.withLock {
            memory.get(url)?.let { return it }
            inFlight.getOrPut(url) {
                cacheScope.async {
                    try {
                        loadFromDiskOrNetwork(appContext, url, platform)?.also { yiJiaZai.emit(url) }
                    } finally {
                        inFlightMutex.withLock { inFlight.remove(url) }
                    }
                }
            }
        }
        return deferred.await()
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
        val jieZhi = android.os.SystemClock.elapsedRealtime() + 15_000L
        for ((idx, candidate) in buildCandidateUrls(url).withIndex()) {
            for (sendReferer in listOf(true, false)) {
                if (android.os.SystemClock.elapsedRealtime() >= jieZhi) return null
                val res = downloadBytes(candidate, sendReferer)
                val summary = "candidate=$idx${if (sendReferer) "r" else "n"}:http=${res.statusCode ?: "io"}:type=${res.contentType ?: "unknown"}:bytes=${res.byteCount ?: res.bytes?.size ?: 0}"
                val bytes = res.bytes
                if (bytes == null) {
                    attempts += "$summary:result=${res.failure ?: "request_failed"}"
                    if (res.statusCode == 429 || res.failure == "UnknownHostException") return null
                    if (res.statusCode !in listOf(401, 403)) break
                    continue
                }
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
        if (t.startsWith("file://", true)) return t
        return WebOrderPageParser.normalizeImageUrl(t).takeIf(String::isNotBlank)
    }

    suspend fun yuLan(context: Context, raw: String, platform: ShoppingPlatform): ImageBitmap? = withContext(Dispatchers.IO) {
        val url = normalizeUrl(raw) ?: return@withContext null
        val ziJie = if (url.startsWith("file://", true)) loadVerifiedLocalFileBytes(context.applicationContext, url)
        else runCatching {
            val wenJian = File(File(context.applicationContext.cacheDir, "product_thumbs"), sha256(url))
            if (wenJian.length() in 32..2_000_000) wenJian.readBytes() else null
        }.getOrNull()
        ziJie?.let { decodeSampledBitmap(it, platform, 1440) }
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
                    if (host != null) refererRules.firstOrNull { (keys, _) -> keys.any { host == it || host.endsWith(".$it") } }?.second?.let { setRequestProperty("Referer", it) }
                }
                runCatching { CookieManager.getInstance().getCookie(urlString) }.getOrNull()?.takeIf(String::isNotBlank)?.let { setRequestProperty("Cookie", it) }
            }
            val status = conn.responseCode
            val contentType = conn.contentType?.substringBefore(';')?.trim()?.lowercase()?.take(48)?.takeIf(String::isNotBlank)
            if (status !in 200..299) DownloadResult(statusCode = status, contentType = contentType)
            else {
                if (conn.contentLength > 2_000_000) return DownloadResult(statusCode = status, failure = "too_large")
                val bytes = conn.inputStream.use { input ->
                    val huanChong = ByteArray(8192)
                    val shuChu = java.io.ByteArrayOutputStream()
                    while (true) {
                        val n = input.read(huanChong)
                        if (n < 0) break
                        if (shuChu.size() + n > 2_000_000) return DownloadResult(statusCode = status, failure = "too_large")
                        shuChu.write(huanChong, 0, n)
                    }
                    shuChu.toByteArray()
                }
                if (bytes.size in 32..2_000_000) DownloadResult(bytes, status, contentType, bytes.size)
                else DownloadResult(statusCode = status, contentType = contentType, byteCount = bytes.size, failure = "bytes_rejected")
            }
        } catch (e: Exception) { DownloadResult(failure = e.javaClass.simpleName) } finally { conn?.disconnect() }
    }

    private fun decodeSampledBitmap(bytes: ByteArray, platform: ShoppingPlatform, shangXian: Int = 384): ImageBitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            if (bounds.outWidth < 2 || bounds.outHeight < 2) return null
            while (maxDim / sample > shangXian) sample *= 2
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
    modifier: Modifier = Modifier, size: Dp = 76.dp, quantity: Int = 1, keYuLan: Boolean = false,
) {
    val context = LocalContext.current
    val colors = LinearTheme.colors
    val normalized = remember(imageUrl) { imageUrl?.trim()?.takeIf(String::isNotEmpty) }
    var bitmap by remember(normalized) { mutableStateOf(normalized?.let(ThumbnailCache::getFromMemory)) }
    var chongShi by remember(normalized) { mutableIntStateOf(0) }
    var jiaZaiZhong by remember(normalized) { mutableStateOf(normalized != null && bitmap == null) }
    var daTu by remember(normalized) { mutableStateOf(false) }
    LaunchedEffect(normalized, chongShi) {
        if (normalized != null && bitmap == null) {
            jiaZaiZhong = true
            bitmap = ThumbnailCache.load(context, normalized, platform)
            jiaZaiZhong = false
            if (bitmap == null) bitmap = ThumbnailCache.dengDaiHuanCun(normalized)
        }
    }
    if (daTu && normalized != null) {
        Dialog(onDismissRequest = { daTu = false }) {
            var yuLanTu by remember(normalized) { mutableStateOf(bitmap) }
            LaunchedEffect(normalized) {
                ThumbnailCache.yuLan(context, normalized, platform)?.let { yuLanTu = it }
            }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.sheetBg)) {
                Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, color = colors.ink, fontSize = 14.sp, maxLines = 2,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    IconButton(onClick = { daTu = false }) { Icon(Icons.Filled.Close, "关闭预览", tint = colors.ink) }
                }
                yuLanTu?.let { Image(it, "商品大图", Modifier.fillMaxWidth().aspectRatio(1f), contentScale = ContentScale.Fit) }
            }
        }
    }

    val imageAlpha by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(260), label = "thumbFade")
    val accent = platformColor(platform, colors.isDark)
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .then(when {
                keYuLan && bitmap != null -> Modifier.clickable(onClickLabel = "放大商品图") { daTu = true }
                normalized != null && !jiaZaiZhong && bitmap == null -> Modifier.clickable(onClickLabel = "重新加载商品图") { chongShi++ }
                else -> Modifier
            })
            .border(BorderStroke(1.dp, colors.border), shape)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f), colors.surfaceSubtle))),
        contentAlignment = Alignment.Center,
    ) {
        val icon = CategoryIcons.firstOrNull { (keys, _) -> keys.any(title::contains) }?.second ?: Icons.Filled.Inventory2
        if (bitmap == null) {
            when {
                jiaZaiZhong -> CircularProgressIndicator(Modifier.size(size * 0.32f), color = accent, strokeWidth = 2.dp)
                normalized != null -> Icon(Icons.Filled.Refresh, "重新加载商品图", tint = accent, modifier = Modifier.size(size * 0.42f))
                else -> Icon(icon, contentDescription = title, tint = accent.copy(alpha = 0.85f), modifier = Modifier.size(size * 0.42f))
            }
        }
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
