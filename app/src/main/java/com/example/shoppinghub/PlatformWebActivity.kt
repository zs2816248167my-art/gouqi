package com.example.shoppinghub

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.example.shoppinghub.data.integration.PlatformOrderPageScript
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.integration.PlatformWebConfig
import com.example.shoppinghub.data.integration.SyncPolicy
import com.example.shoppinghub.data.integration.WebSyncPayloadDecoder
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.service.BackgroundOrderSyncManager
import org.json.JSONObject
import java.time.ZoneId
import java.util.concurrent.Executors

class PlatformWebActivity : ComponentActivity() {
    private val cookieFlushExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "shoppinghub-cookie-flush").apply { isDaemon = true }
    }
    private lateinit var platform: ShoppingPlatform
    private lateinit var startUrl: String
    private var inspectOnly: Boolean = false
    private lateinit var webView: WebView
    private lateinit var addressInput: EditText
    private lateinit var pageStatus: TextView
    private val scanHandler = Handler(Looper.getMainLooper())
    private val scanRunnable = Runnable { scanCurrentPlatform() }
    private val loginSessionToken = java.util.UUID.randomUUID().toString()
    private var scanActive = false
    private var scanEvaluationPending = false
    private var scanGeneration = 0
    private var autoNavAttempts = 0
    private var lastAutoNavAtMs = 0L
    private var desktopUaMode = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        platform = intent.getStringExtra(EXTRA_PLATFORM)
            ?.let { runCatching { ShoppingPlatform.valueOf(it) }.getOrNull() }
            ?: run {
                finish()
                return
            }

        startUrl = intent.getStringExtra(EXTRA_OVERRIDE_URL)
            ?.takeIf(String::isNotBlank)
            ?: PlatformOrderPageScript.ORDER_URLS[platform]
            ?: "https://www.douyin.com/"
        inspectOnly = intent.getBooleanExtra(EXTRA_INSPECT_ONLY, false)
        desktopUaMode = PlatformSessionStore.isDesktopUaPreferred(this, platform)

        if (!inspectOnly) {
            BackgroundOrderSyncManager.getInstance(applicationContext).acquireInteractiveLogin(loginSessionToken)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(246, 248, 252))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, systemBars.top, 0, systemBars.bottom)
            insets
        }
        val header = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.WHITE)
        }
        header.addView(Button(this).apply {
            text = "返回"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(72), dp(48)))
        header.addView(TextView(this).apply {
            text = if (inspectOnly) "实时快递查询" else "${platform.label}登录授权"
            textSize = 18f
            setTextColor(Color.rgb(23, 37, 58))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(header)

        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(6), dp(12), dp(4))
        }
        addressInput = EditText(this).apply {
            setSingleLine(true)
            textSize = 14f
            hint = "输入 HTTPS 网页地址"
            imeOptions = EditorInfo.IME_ACTION_GO
            setText(startUrl)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    openAddress()
                    true
                } else false
            }
        }
        addressRow.addView(addressInput, LinearLayout.LayoutParams(0, dp(48), 1f))
        addressRow.addView(Button(this).apply {
            text = "打开"
            setOnClickListener { openAddress() }
        }, LinearLayout.LayoutParams(dp(72), dp(48)).apply { leftMargin = dp(8) })
        root.addView(addressRow)

        pageStatus = TextView(this).apply {
            text = when {
                inspectOnly -> "正在加载物流查询页面…"
                platform == ShoppingPlatform.PDD -> "当前为网页浏览器模式（避免挤掉手机端拼多多），可登录或导入浏览器 Cookie…"
                else -> "请完成${platform.label}登录，登录后将自动开启后台实时同步…"
            }
            textSize = 12f
            setTextColor(Color.rgb(116, 129, 152))
            setPadding(dp(16), dp(2), dp(16), dp(8))
        }
        root.addView(pageStatus)

        webView = WebView(this).apply {
            PlatformWebConfig.configure(this, platform, desktopMode = desktopUaMode)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val blocked = PlatformWebConfig.shouldOverrideUrlLoading(view, request, platform)
                    if (isDebugBuild && request.isForMainFrame && blocked) {
                        Log.i(TAG, "Blocked scheme=${request.url.scheme} host=${request.url.host}")
                    }
                    return blocked
                }

                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                    addressInput.setText(url)
                    pageStatus.text = "正在加载页面…"
                    if (!inspectOnly) {
                        if (url != "about:blank") {
                            scanGeneration++
                            scanEvaluationPending = false
                            if (scanActive) {
                                scheduleScan()
                            }
                        }
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    val host = Uri.parse(url).host.orEmpty()
                    if (!inspectOnly) {
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                        if (!scanActive) {
                            startAutomaticLoginMonitor()
                        } else {
                            pageStatus.text = "页面已加载 · $host，正在检测登录态…"
                        }
                    } else {
                        pageStatus.text = if (host.isBlank()) "页面已加载" else "页面已加载 · $host"
                    }
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.WHITE)
        }
        controls.addView(Button(this).apply {
            text = "‹"
            contentDescription = "后退"
            setOnClickListener { if (webView.canGoBack()) webView.goBack() }
        }, controlParams())
        controls.addView(Button(this).apply {
            text = "›"
            contentDescription = "前进"
            setOnClickListener { if (webView.canGoForward()) webView.goForward() }
        }, controlParams())
        controls.addView(Button(this).apply {
            text = "刷新"
            setOnClickListener { webView.reload() }
        }, controlParams())
        controls.addView(Button(this).apply {
            text = "订单页"
            setOnClickListener { webView.loadUrl(startUrl) }
        }, controlParams())
        if (!inspectOnly) {
            controls.addView(Button(this).apply {
                text = if (desktopUaMode) "网页版" else "触屏版"
                setOnClickListener { buttonView ->
                    desktopUaMode = !desktopUaMode
                    PlatformSessionStore.setDesktopUaPreferred(this@PlatformWebActivity, platform, desktopUaMode)
                    webView.settings.userAgentString = if (desktopUaMode) {
                        PlatformWebConfig.DESKTOP_CHROME_UA
                    } else {
                        PlatformWebConfig.MOBILE_CHROME_UA
                    }
                    (buttonView as? Button)?.text = if (desktopUaMode) "网页版" else "触屏版"
                    Toast.makeText(
                        this@PlatformWebActivity,
                        if (desktopUaMode) "已切换为桌面网页浏览器模式" else "已切换为手机触屏浏览器模式",
                        Toast.LENGTH_SHORT,
                    ).show()
                    webView.loadUrl(startUrl)
                }
            }, LinearLayout.LayoutParams(0, dp(48), 0.9f).apply { leftMargin = dp(4) })
            controls.addView(Button(this).apply {
                text = "导Cookie"
                setOnClickListener { showImportCookieDialog() }
            }, LinearLayout.LayoutParams(0, dp(48), 1.0f).apply { leftMargin = dp(4) })
            controls.addView(Button(this).apply {
                text = "读取"
                setOnClickListener { readVisibleOrdersOnce() }
            }, LinearLayout.LayoutParams(0, dp(48), 0.9f).apply { leftMargin = dp(4) })
        }
        root.addView(controls)

        setContentView(root)
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        webView.loadUrl(startUrl)
    }

    private fun openAddress() {
        val input = addressInput.text.toString().trim()
        val normalized = if (input.startsWith("https://", ignoreCase = true)) input else "https://$input"
        val uri = runCatching { Uri.parse(normalized) }.getOrNull()
        if (uri?.scheme != "https" || uri.host.isNullOrBlank()) {
            Toast.makeText(this, "请输入完整的 HTTPS 网页地址", Toast.LENGTH_SHORT).show()
            return
        }
        webView.loadUrl(uri.toString())
    }

    private fun showImportCookieDialog() {
        val input = EditText(this).apply {
            hint = "粘贴从外部网页浏览器复制的 Cookie（如 key1=val1; key2=val2）"
            minLines = 3
            maxLines = 6
            textSize = 13f
        }
        AlertDialog.Builder(this)
            .setTitle("导入${platform.label}浏览器 Cookie")
            .setMessage("使用电脑或手机浏览器网页版登录${platform.label}后复制 Cookie 粘贴至此，可避免重复登录挤掉手机端。")
            .setView(input)
            .setPositiveButton("注入并刷新") { _, _ ->
                val raw = input.text?.toString().orEmpty()
                val count = PlatformWebConfig.importRawCookieString(platform, raw)
                if (count > 0) {
                    Toast.makeText(this, "已注入 $count 项 Cookie，正在检测订单页…", Toast.LENGTH_SHORT).show()
                    webView.loadUrl(startUrl)
                } else {
                    Toast.makeText(this, "未识别到有效的 Cookie 键值对", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun readVisibleOrdersOnce() {
        val host = Uri.parse(webView.url.orEmpty()).host.orEmpty().lowercase()
        val allowedDomains = PlatformOrderPageScript.ORDER_DOMAINS[platform].orEmpty()
        if (allowedDomains.none { host == it || host.endsWith(".$it") }) {
            Toast.makeText(this, "当前页面不属于${platform.label}，无法读取", Toast.LENGTH_LONG).show()
            return
        }

        webView.evaluateJavascript(PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false)) { encoded ->
            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            if (payload == null) {
                Toast.makeText(this, "暂未提取到页面内容，请等待页面加载完成", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }

            val parsed = WebSyncPayloadDecoder.parseImmediateOrders(platform, payload, ZoneId.systemDefault())
            if (parsed.parsedCount == 0) {
                AlertDialog.Builder(this)
                    .setTitle("没有识别到可导入订单")
                    .setMessage("请确认当前已登录并打开${platform.label}订单列表页；若已登录，后台也会继续自动同步。")
                    .setPositiveButton("返回网页", null)
                    .show()
                return@evaluateJavascript
            }
            finishConnected(parsed.csv, parsed.parsedCount)
        }
    }

    private fun startAutomaticLoginMonitor() {
        scanGeneration++
        scanHandler.removeCallbacks(scanRunnable)
        scanEvaluationPending = false
        autoNavAttempts = 0
        lastAutoNavAtMs = 0L
        scanActive = true
        pageStatus.text = "请完成${platform.label}登录，登录成功后将自动开启后台实时同步…"
        scanHandler.postDelayed(scanRunnable, SCAN_INITIAL_DELAY_MS)
    }

    private fun scanCurrentPlatform() {
        if (!scanActive || isFinishing || isDestroyed || !::webView.isInitialized) return
        if (scanEvaluationPending) return

        val host = Uri.parse(webView.url.orEmpty()).host.orEmpty().lowercase()
        val allowedDomains = PlatformOrderPageScript.ORDER_DOMAINS[platform].orEmpty()
        if (allowedDomains.none { host == it || host.endsWith(".$it") }) {
            pageStatus.text = "正在等待跳转至${platform.label}页面…"
            scheduleScan()
            return
        }
        if (webView.progress < 100) {
            pageStatus.text = "正在加载${platform.label}页面…"
            scheduleScan()
            return
        }

        val currentGeneration = scanGeneration
        scanEvaluationPending = true
        val evalTimeoutRunnable = Runnable {
            if (currentGeneration == scanGeneration && scanEvaluationPending && scanActive && !isFinishing && !isDestroyed) {
                scanEvaluationPending = false
                scheduleScan()
            }
        }
        scanHandler.postDelayed(evalTimeoutRunnable, EVAL_CALLBACK_TIMEOUT_MS)
        webView.evaluateJavascript(PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false)) { encoded ->
            scanHandler.removeCallbacks(evalTimeoutRunnable)
            if (currentGeneration != scanGeneration) return@evaluateJavascript
            scanEvaluationPending = false
            if (!scanActive || isFinishing || isDestroyed) return@evaluateJavascript

            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            if (payload == null) {
                pageStatus.text = "正在检测${platform.label}登录状态…"
                scheduleScan()
                return@evaluateJavascript
            }

            handleLoginDetectionPayload(payload)
        }
    }

    private fun handleLoginDetectionPayload(payload: JSONObject) {
        val isLoginPage = payload.optBoolean("isLoginPage")
        val loginRequired = payload.optBoolean("loginRequired")
        val isOrderPage = payload.optBoolean("orderPage")
        val authenticated = payload.optBoolean("authenticated")
        val loggedIn = payload.optBoolean("loggedIn")
        val hasCookie = PlatformWebConfig.hasPlatformSessionCookie(platform)
        val hasAuthSignal = loggedIn || hasCookie

        if (loginRequired || isLoginPage) {
            pageStatus.text = "请完成${platform.label}登录，登录成功后将自动开启后台实时同步…"
            scheduleScan()
            return
        }

        if (authenticated) {
            val parsed = WebSyncPayloadDecoder.parseImmediateOrders(platform, payload, ZoneId.systemDefault())
            finishConnected(
                csv = parsed.csv.takeIf { parsed.parsedCount > 0 },
                immediateCount = parsed.parsedCount,
            )
            return
        }

        val now = System.currentTimeMillis()
        if (SyncPolicy.shouldAutoNavigateToOrders(
                isLoginPage = isLoginPage,
                loginRequired = loginRequired,
                isOrderPage = isOrderPage,
                hasAuthSignal = hasAuthSignal,
                attempts = autoNavAttempts,
                lastAttemptMs = lastAutoNavAtMs,
                nowMs = now,
            )
        ) {
            autoNavAttempts++
            lastAutoNavAtMs = now
            pageStatus.text = "已检测到登录成功，正在验证${platform.label}订单权限…"
            webView.loadUrl(startUrl)
            scheduleScan()
            return
        }

        if (platform == ShoppingPlatform.DOUYIN && hasAuthSignal) {
            finishConnected(csv = null, immediateCount = 0)
            return
        }

        pageStatus.text = if (hasAuthSignal) {
            "已检测到${platform.label}账号态，正在确认订单页面…"
        } else {
            "正在等待${platform.label}登录完成…"
        }
        scheduleScan()
    }

    private fun finishConnected(csv: String?, immediateCount: Int) {
        scanActive = false
        scanHandler.removeCallbacks(scanRunnable)
        runCatching { CookieManager.getInstance().flush() }
        PlatformSessionStore.markConnected(this, platform)
        // 在 setResult 与 finish() 之前立即释放交互锁，防止 ActivityResult 与 ON_RESUME 早于 onDestroy 导致首次全量同步被吞
        BackgroundOrderSyncManager.getInstance(applicationContext)
            .releaseInteractiveLogin(loginSessionToken, resumeDueSyncs = false)
        setResult(
            Activity.RESULT_OK,
            Intent().apply {
                putExtra(EXTRA_CONNECTED_PLATFORM, platform.name)
                if (platform == ShoppingPlatform.PDD) {
                    putExtra(EXTRA_PDD_SESSION_CONNECTED, true)
                }
                if (!csv.isNullOrBlank()) {
                    putExtra(EXTRA_CSV, csv)
                }
            },
        )
        val message = if (immediateCount > 0) {
            "${platform.label}已连接（先导入 $immediateCount 笔），后台正在自动实时同步"
        } else {
            "${platform.label}已连接，后台正在自动实时同步订单"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun scheduleScan() {
        if (scanActive && !isFinishing && !isDestroyed) {
            scanHandler.removeCallbacks(scanRunnable)
            scanHandler.postDelayed(scanRunnable, SCAN_INTERVAL_MS)
        }
    }

    override fun onPause() {
        super.onPause()
        flushCookies()
    }

    private fun flushCookies() {
        runCatching {
            cookieFlushExecutor.execute {
                runCatching { CookieManager.getInstance().flush() }
            }
        }
    }

    private val isDebugBuild: Boolean
        get() = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

    override fun onDestroy() {
        scanActive = false
        scanGeneration++
        scanHandler.removeCallbacksAndMessages(null)
        if (!inspectOnly) {
            BackgroundOrderSyncManager.getInstance(applicationContext)
                .releaseInteractiveLogin(loginSessionToken, resumeDueSyncs = true)
        }
        flushCookies()
        if (::webView.isInitialized) {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.removeAllViews()
            webView.destroy()
        }
        cookieFlushExecutor.shutdown()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun controlParams() = LinearLayout.LayoutParams(0, dp(48), 0.62f).apply {
        rightMargin = dp(4)
    }

    companion object {
        private const val TAG = "PlatformWebActivity"
        const val EXTRA_CSV = "com.example.shoppinghub.extra.WEB_ORDER_CSV"
        const val EXTRA_PDD_SESSION_CONNECTED = "com.example.shoppinghub.extra.PDD_SESSION_CONNECTED"
        const val EXTRA_CONNECTED_PLATFORM = "com.example.shoppinghub.extra.CONNECTED_PLATFORM"
        private const val EXTRA_PLATFORM = "com.example.shoppinghub.extra.PLATFORM"
        private const val EXTRA_OVERRIDE_URL = "com.example.shoppinghub.extra.OVERRIDE_URL"
        private const val EXTRA_INSPECT_ONLY = "com.example.shoppinghub.extra.INSPECT_ONLY"

        private const val SCAN_INITIAL_DELAY_MS = 900L
        private const val SCAN_INTERVAL_MS = 1_000L
        private const val EVAL_CALLBACK_TIMEOUT_MS = 6_000L

        fun createIntent(context: Context, platform: ShoppingPlatform): Intent =
            Intent(context, PlatformWebActivity::class.java).putExtra(EXTRA_PLATFORM, platform.name)

        fun createTrackingLookupIntent(context: Context, platform: ShoppingPlatform, trackingNo: String): Intent =
            Intent(context, PlatformWebActivity::class.java)
                .putExtra(EXTRA_PLATFORM, platform.name)
                .putExtra(EXTRA_OVERRIDE_URL, "https://m.kuaidi100.com/result.jsp?nu=${Uri.encode(trackingNo)}")
                .putExtra(EXTRA_INSPECT_ONLY, true)
    }
}
