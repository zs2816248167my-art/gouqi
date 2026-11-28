package com.example.shoppinghub.data.integration

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import com.example.shoppinghub.data.model.ShoppingPlatform

/**
 * Shared WebView configuration, navigation guard, and cookie-based session checks
 * used by both interactive login (PlatformWebActivity) and headless sync (PlatformAutoSyncWebView).
 */
object PlatformWebConfig {
    /** 桌面网页版 Chrome UA（去除 Android / wv 标识，避免拼多多等平台将网页登录判定为移动端设备挤掉手机端 App） */
    const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** 移动浏览器 Chrome UA（保留常规浏览器特征，不含 WebView ; wv 标识） */
    const val MOBILE_CHROME_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    private val platformCookieUrls: Map<ShoppingPlatform, List<String>> = mapOf(
        ShoppingPlatform.JD to listOf(
            "https://order.jd.com/center/list.action",
            "https://home.m.jd.com/",
            "https://m.jd.com/",
            "https://www.jd.com/",
        ),
        ShoppingPlatform.PDD to listOf(
            "https://yangkeduo.com/orders.html",
            "https://yangkeduo.com/",
            "https://mobile.yangkeduo.com/orders.html",
            "https://mobile.yangkeduo.com/",
            "https://www.pinduoduo.com/",
        ),
        ShoppingPlatform.TAOBAO to listOf(
            "https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm",
            "https://h5.m.taobao.com/",
            "https://www.taobao.com/",
            "https://www.tmall.com/",
        ),
        ShoppingPlatform.TMALL to listOf(
            "https://buyertrade.taobao.com/trade/itemlist/list_bought_items.htm",
            "https://www.tmall.com/",
            "https://h5.m.taobao.com/",
            "https://www.taobao.com/",
        ),
        ShoppingPlatform.DOUYIN to listOf(
            "https://www.douyin.com/",
            "https://haohuo.jinritemai.com/",
        ),
    )

    @SuppressLint("SetJavaScriptEnabled")
    fun configure(
        webView: WebView,
        platform: ShoppingPlatform? = null,
        desktopMode: Boolean = true,
    ) {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            useWideViewPort = true
            loadWithOverviewMode = true
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            userAgentString = if (desktopMode) DESKTOP_CHROME_UA else MOBILE_CHROME_UA
        }
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)
    }

    fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
        platform: ShoppingPlatform,
    ): Boolean {
        val uri = request.url
        val scheme = uri.scheme.orEmpty()
        val host = uri.host.orEmpty()
        val isPlatformHost = PlatformOrderPageScript.ORDER_DOMAINS[platform].orEmpty().any {
            host.equals(it, ignoreCase = true) || host.endsWith(".$it", ignoreCase = true)
        }
        if (scheme.equals("http", ignoreCase = true) && isPlatformHost) {
            val secureUrl = uri.buildUpon().scheme("https").build().toString()
            view.loadUrl(secureUrl)
            return true
        }
        // 避免拼多多误跳至 www.yangkeduo.com 商家入驻宣传页
        if (platform == ShoppingPlatform.PDD &&
            request.isForMainFrame &&
            host.equals("www.yangkeduo.com", ignoreCase = true)
        ) {
            view.loadUrl(PddOrderPageScript.ORDER_URL)
            return true
        }
        // Block non-HTTPS schemes (e.g., taobao://, tbopen://, openapp.jdmobile://, pinduoduo://, intent://)
        // so external app deep-links never hijack the WebView or trigger ERR_UNKNOWN_URL_SCHEME.
        return !scheme.equals("https", ignoreCase = true) && uri.toString() != "about:blank"
    }

    fun hasPlatformSessionCookie(platform: ShoppingPlatform): Boolean {
        val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return false
        val urls = platformCookieUrls[platform].orEmpty()
        return urls.any { url ->
            val raw = runCatching { cookieManager.getCookie(url) }.getOrNull()
            PlatformCookieAuthChecker.hasAuthCookie(platform, raw)
        }
    }

    /** 将外部浏览器复制的 Cookie 字符串注入到对应平台域名，方便用户复用浏览器登录态 */
    fun importRawCookieString(platform: ShoppingPlatform, rawCookieInput: String): Int {
        val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return 0
        cookieManager.setAcceptCookie(true)
        val cleaned = rawCookieInput
            .trim()
            .removePrefix("Cookie:")
            .removePrefix("cookie:")
            .trim()
        if (cleaned.isEmpty()) return 0

        val pairs = cleaned.split(';', '\n', '\r')
            .map(String::trim)
            .filter { it.contains('=') }
            .mapNotNull { segment ->
                val idx = segment.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val name = segment.substring(0, idx).trim()
                val value = segment.substring(idx + 1).trim()
                if (name.isEmpty() || name.equals("path", ignoreCase = true) ||
                    name.equals("domain", ignoreCase = true) ||
                    name.equals("expires", ignoreCase = true) ||
                    name.equals("max-age", ignoreCase = true)
                ) {
                    return@mapNotNull null
                }
                name to value
            }
        if (pairs.isEmpty()) return 0

        val targetUrls = platformCookieUrls[platform].orEmpty()
        targetUrls.forEach { url ->
            pairs.forEach { (name, value) ->
                val cookieLine = if (platform == ShoppingPlatform.PDD) {
                    "$name=$value; Domain=.yangkeduo.com; Path=/; Secure"
                } else {
                    "$name=$value; Path=/; Secure"
                }
                runCatching { cookieManager.setCookie(url, cookieLine) }
            }
        }
        runCatching { cookieManager.flush() }
        return pairs.size
    }
}
