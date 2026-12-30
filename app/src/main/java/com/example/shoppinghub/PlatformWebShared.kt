package com.example.shoppinghub
import android.net.Uri
import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.integration.*
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.repository.OrderDetailPatch
import java.time.format.DateTimeFormatter
import org.json.JSONObject
import android.webkit.*
import java.time.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
/** 前台授权和后台扫描共用登录信号与 UA，页面流程由调用方控制。 */
internal object PlatformWebShared {
    fun isPlatformPage(url: String, platform: ShoppingPlatform): Boolean { val host = Uri.parse(url).host.orEmpty().lowercase()
        return PlatformOrderPageScript.ORDER_DOMAINS[platform].orEmpty().any { host == it || host.endsWith(".$it") } }
    private val cookieXieRuDuiLie = Executors.newSingleThreadExecutor { task ->
        Thread(task, "shoppinghub-cookie-io").apply { isDaemon = true }
    }
    private val daiXieRu = AtomicBoolean(false)
    fun flushCookies() {
        if (!daiXieRu.compareAndSet(false, true)) return
        cookieXieRuDuiLie.execute {
            // 只合并尚未开始的请求，写入期间的新 Cookie 仍需再保存一次。
            daiXieRu.set(false)
            runCatching { CookieManager.getInstance().flush() }
        }
    }
    fun setUserAgent(view: WebView, desktop: Boolean) {
        view.settings.userAgentString = if (desktop) PlatformWebConfig.DESKTOP_CHROME_UA else PlatformWebConfig.MOBILE_CHROME_UA }
    class Login(payload: JSONObject, platform: ShoppingPlatform) {
        val isLoginPage = payload.optBoolean("isLoginPage")
        val loginRequired = payload.optBoolean("loginRequired")
        val isOrderPage = payload.optBoolean("orderPage")
        val authenticated = payload.optBoolean("authenticated")
        val loggedIn = payload.optBoolean("loggedIn")
        val riskChallenge = payload.optBoolean("riskChallenge")
        val hasCookie = PlatformWebConfig.hasPlatformSessionCookie(platform)
        val hasAuthSignal get() = loggedIn || hasCookie
        fun shouldNavigate(attempts: Int, lastAttemptMs: Long, nowMs: Long) =
            SyncPolicy.shouldAutoNavigateToOrders(isLoginPage, loginRequired, isOrderPage, true, attempts, lastAttemptMs, nowMs)
    }
    // 手动读取和详情查看沿用相同有效字段；后台仍保留更宽松的非 null 判定。
    fun useful(patch: OrderDetailPatch?) = patch != null && (
    !patch.shippingAddress.isNullOrBlank() || !patch.imageUrl.isNullOrBlank() || !patch.variant.isNullOrBlank() || !patch.trackingNo.isNullOrBlank() || patch.events
        .isNotEmpty() || !patch.etaHint.isNullOrBlank() ||
    !patch.pickupCode.isNullOrBlank())
    fun parseInspectTime(raw: String, zoneId: ZoneId): Instant { val text = raw.trim()
        for (formatter in INSPECT_TIME_FORMATTERS) { runCatching { return LocalDateTime.parse(text, formatter).atZone(zoneId).toInstant() } }
        val shortMatch = Regex("(\\d{1,2})[-/](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})").find(text)
        if (shortMatch != null) { runCatching { val now = LocalDate.now(zoneId)
                val date = LocalDate.of(now.year, shortMatch.groupValues[1].toInt(), shortMatch.groupValues[2].toInt())
                val dt = date.atTime(shortMatch.groupValues[3].toInt(), shortMatch.groupValues[4].toInt())
                return dt.atZone(zoneId).toInstant() } }
        return Instant.now() }
    val INSPECT_TIME_FORMATTERS = listOf("yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm", "yyyy/MM/dd HH:mm:ss", "yyyy/MM/dd HH:mm").map(DateTimeFormatter::ofPattern)
    val TRACKING_PAGE_EXTRACT_SCRIPT = """
            (() => {
              const traces = [];
              const seen = new Set();
              const clean = (s) => String(s || '').replace(/\u00a0/g, ' ').replace(/\s+/g, ' ').trim();
              const timeRegex = /((?:20\d{2}[-/])?\d{1,2}[-/]\d{1,2}\s+\d{1,2}:\d{2}(?::\d{2})?)/;
              const nodes = Array.from(document.querySelectorAll('li, tr, [class*="result"] div, [class*="trace"] div, [class*="step"]'));
              for (const el of nodes) {
                const txt = clean(el.innerText || '');
                if (txt.length < 8 || txt.length > 320) continue;
                const m = txt.match(timeRegex);
                if (!m) continue;
                const content = clean(txt.replace(m[1], ''));
                if (content.length < 4 || /快递100|查快递|广告|下载APP|打开APP/i.test(content)) continue;
                const key = m[1] + '|' + content;
                if (seen.has(key)) continue;
                seen.add(key);
                traces.push({ time: m[1], context: content });
                if (traces.length >= 25) break;
              }
              if (traces.length === 0) {
                const lines = (document.body?.innerText || '').split('\n').map(clean).filter(Boolean);
                for (let i = 0; i < lines.length; i++) {
                  const m = lines[i].match(timeRegex);
                  if (!m) continue;
                  const rest = clean(lines[i].replace(m[1], '')) || clean(lines[i + 1] || '');
                  if (rest.length >= 4 && !/快递100|下载APP|打开APP/i.test(rest)) {
                    const key = m[1] + '|' + rest;
                    if (!seen.has(key)) {
                      seen.add(key);
                      traces.push({ time: m[1], context: rest });
                    }
                  }
                  if (traces.length >= 25) break;
                }
              }
              const body = clean((document.body?.innerText || '').slice(0, 600));
              const carrierMatch = body.match(/(顺丰速运|顺丰|中通快递|中通|圆通速递|圆通|申通快递|申通|韵达快递|韵达|极兔速递|极兔|中国邮政|EMS|京东物流|德邦快递|菜鸟速递)/i);
              return JSON.stringify({ traces, carrier: carrierMatch ? carrierMatch[1] : '' });
            })()
        """.trimIndent()
    fun changed(cache: MutableMap<String, Int>, id: String, hash: Int): Boolean { if (cache[id] == hash) return false
        cache[id] = hash
        return true }
    fun ordersFromCsv(csv: String, zone: ZoneId): List<Order> = if (csv.contains('\n')) { val parsed = OrderCsvImporter.parse(csv, zone)
        parsed.orders + parsed.terminalOrders } else emptyList()
    fun <T> detailBudget(platform: ShoppingPlatform, logistics: Boolean, singleLookup: Boolean, singleMode: Boolean, jdSingle: T, jd: T, single: T, normal: T): T = when {
        platform == ShoppingPlatform.JD && logistics && singleLookup -> jdSingle
        platform == ShoppingPlatform.JD && logistics -> jd
        singleMode -> single
        else -> normal }
    class Detail(val json: JSONObject?, platform: ShoppingPlatform) {
        operator fun get(key: String) = json?.optString(key).orEmpty().trim()
        val complete = json?.optBoolean("timelineComplete", platform != ShoppingPlatform.JD) ?: false
    }
    data class DetailTarget(val url: String, val address: Boolean, val logistics: Boolean, val image: Boolean)
    fun detailTargets(platform: ShoppingPlatform, orderNumber: String, cachedUrl: String?, address: Boolean, logistics: Boolean, image: Boolean): List<DetailTarget> {
        val detailUrl = cachedUrl?.takeIf(String::isNotBlank) ?: PlatformOrderPageScript.detailUrlFor(platform, orderNumber)
        val logisticsUrl = PlatformOrderPageScript.logisticsUrlFor(platform, orderNumber)
        val same = detailUrl != null && detailUrl == logisticsUrl
        return buildList { if (detailUrl != null && (address || image || (logistics && (logisticsUrl == null || same))))
            add(DetailTarget(detailUrl, address, logistics && (logisticsUrl == null || same), image))
            if (logistics && logisticsUrl != null && !same) add(DetailTarget(logisticsUrl, false, true, false)) } }
}
