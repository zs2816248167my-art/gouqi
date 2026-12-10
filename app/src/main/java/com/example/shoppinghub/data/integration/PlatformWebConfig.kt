package com.example.shoppinghub.data.integration

import android.annotation.SuppressLint
import android.webkit.*
import com.example.shoppinghub.data.model.ShoppingPlatform

object PlatformWebConfig {
    /** 桌面网页版 Chrome UA（去除 Android/wv 标识，避免挤掉拼多多等移动端 App） */
    const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    /** 移动浏览器 Chrome UA（不含 WebView ; wv 标识） */
    const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val platformCookieUrls = mapOf(
        ShoppingPlatform.JD to listOf("https://order.jd.com/center/list.action", "https://home.m.jd.com/", "https://m.jd.com/", "https://www.jd.com/"),
        ShoppingPlatform.PDD to listOf("https://yangkeduo.com/orders.html", "https://yangkeduo.com/", "https://mobile.yangkeduo.com/orders.html", "https://mobile.yangkeduo.com/", "https://www.pinduoduo.com/"),
        ShoppingPlatform.TAOBAO to listOf("https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm", "https://h5.m.taobao.com/", "https://www.taobao.com/", "https://www.tmall.com/"),
        ShoppingPlatform.TMALL to listOf("https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm", "https://www.tmall.com/", "https://h5.m.taobao.com/", "https://www.taobao.com/"),
        ShoppingPlatform.DOUYIN to listOf("https://www.douyin.com/", "https://haohuo.jinritemai.com/"),
    )
    private val ignoredCookieAttrs = setOf("path", "domain", "expires", "max-age")

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(webView: WebView, platform: ShoppingPlatform? = null, desktopMode: Boolean = true) {
        webView.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true
            allowFileAccess = false; allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false; setSupportMultipleWindows(false)
            useWideViewPort = true; loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, true)
        }
    }

    fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest, platform: ShoppingPlatform): Boolean {
        val uri = request.url
        val scheme = uri.scheme.orEmpty()
        val host = uri.host.orEmpty()
        val isPlatformHost = PlatformOrderPageScript.ORDER_DOMAINS[platform].orEmpty().any {
            host.equals(it, true) || host.endsWith(".$it", true)
        }
        if (scheme.equals("http", true) && isPlatformHost) {
            view.loadUrl(uri.buildUpon().scheme("https").build().toString())
            return true
        }
        // 避免拼多多误跳至 www.yangkeduo.com 商家入驻宣传页
        if (platform == ShoppingPlatform.PDD && request.isForMainFrame && host.equals("www.yangkeduo.com", true)) {
            view.loadUrl(PddOrderPageScript.ORDER_URL)
            return true
        }
        return !scheme.equals("https", true) && uri.toString() != "about:blank"
    }

    fun hasPlatformSessionCookie(platform: ShoppingPlatform): Boolean {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return false
        return platformCookieUrls[platform].orEmpty().any { url ->
            PlatformCookieAuthChecker.hasAuthCookie(platform, runCatching { cm.getCookie(url) }.getOrNull())
        }
    }

    /** 将外部浏览器复制的 Cookie 字符串注入到对应平台域名 */
    fun importRawCookieString(platform: ShoppingPlatform, rawCookieInput: String): Int {
        val cm = runCatching { CookieManager.getInstance() }.getOrNull() ?: return 0
        cm.setAcceptCookie(true)
        val cleaned = rawCookieInput.trim().removePrefix("Cookie:").removePrefix("cookie:").trim()
        if (cleaned.isEmpty()) return 0
        val pairs = cleaned.split(';', '\n', '\r').mapNotNull { seg ->
            val trimmed = seg.trim()
            val idx = trimmed.indexOf('=')
            if (idx <= 0) return@mapNotNull null
            val name = trimmed.substring(0, idx).trim()
            val value = trimmed.substring(idx + 1).trim()
            if (name.isEmpty() || name.lowercase() in ignoredCookieAttrs) null else name to value
        }
        if (pairs.isEmpty()) return 0
        val suffix = if (platform == ShoppingPlatform.PDD) "; Domain=.yangkeduo.com; Path=/; Secure" else "; Path=/; Secure"
        platformCookieUrls[platform].orEmpty().forEach { url ->
            pairs.forEach { (k, v) -> runCatching { cm.setCookie(url, "$k=$v$suffix") } }
        }
        runCatching { cm.flush() }
        return pairs.size
    }
}
