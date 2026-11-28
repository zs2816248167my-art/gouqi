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
    private val platformCookieUrls: Map<ShoppingPlatform, List<String>> = mapOf(
        ShoppingPlatform.JD to listOf(
            "https://order.jd.com/center/list.action",
            "https://home.m.jd.com/",
            "https://m.jd.com/",
            "https://www.jd.com/",
        ),
        ShoppingPlatform.PDD to listOf(
            "https://mobile.yangkeduo.com/orders.html",
            "https://mobile.yangkeduo.com/",
            "https://yangkeduo.com/",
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
    fun configure(webView: WebView) {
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
}