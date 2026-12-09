package com.example.shoppinghub

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PLACEHOLDER_CARRIER
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.tracking.CapturedParcel
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ExpressPhoneLookup
import com.example.shoppinghub.data.tracking.ParcelMessageParser
import com.example.shoppinghub.service.BackgroundOrderSyncManager
import com.example.shoppinghub.ui.theme.LinearThemePrefs
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.Executors

class PlatformWebActivity : ComponentActivity() {
    private val cookieFlushExecutor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "shoppinghub-cookie-flush").apply { isDaemon = true }
    }
    private lateinit var platform: ShoppingPlatform
    private lateinit var startUrl: String
    private var inspectOnly: Boolean = false
    private var browseMode: Boolean = false
    private var inspectOrderId: String? = null
    private var inspectOrderNumber: String? = null
    private var inspectTrackingNo: String? = null
    private var inspectCarrier: String = ""
    private var platformLogisticsInspect: Boolean = false
    private var phoneLookup: Boolean = false
    private var userPhone: String = ""
    private var lookupTitle: String = ""
    private var inspectExtracted: Boolean = false
    private var inspectExtractRunnable: Runnable? = null
    private var phoneExtractRunnable: Runnable? = null
    private val capturedTrackingNumbers = linkedSetOf<String>()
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
        browseMode = intent.getBooleanExtra(EXTRA_BROWSE_MODE, false)
        inspectOrderId = intent.getStringExtra(EXTRA_ORDER_ID)?.takeIf(String::isNotBlank)
        inspectOrderNumber = intent.getStringExtra(EXTRA_ORDER_NUMBER)?.takeIf(String::isNotBlank)
        inspectTrackingNo = intent.getStringExtra(EXTRA_TRACKING_NO)?.takeIf(String::isNotBlank)
        inspectCarrier = intent.getStringExtra(EXTRA_CARRIER).orEmpty().trim()
        platformLogisticsInspect = intent.getBooleanExtra(EXTRA_PLATFORM_ORDER_LOGISTICS, false)
        phoneLookup = intent.getBooleanExtra(EXTRA_PHONE_LOOKUP, false)
        userPhone = intent.getStringExtra(EXTRA_USER_PHONE).orEmpty().filter(Char::isDigit).take(11)
        lookupTitle = intent.getStringExtra(EXTRA_LOOKUP_TITLE).orEmpty().trim()
        desktopUaMode = if (phoneLookup) false else PlatformSessionStore.isDesktopUaPreferred(this, platform)

        if (!inspectOnly) {
            BackgroundOrderSyncManager.getInstance(applicationContext).acquireInteractiveLogin(loginSessionToken)
        }

        val isDark = LinearThemePrefs.isDarkTheme(this)
        val canvasColor = if (isDark) Color.rgb(8, 9, 10) else Color.rgb(246, 247, 249)
        val chromeColor = if (isDark) Color.rgb(17, 18, 22) else Color.WHITE
        val elevatedColor = if (isDark) Color.rgb(23, 24, 30) else Color.rgb(241, 243, 246)
        val inkColor = if (isDark) Color.rgb(247, 248, 248) else Color.rgb(14, 17, 22)
        val mutedColor = if (isDark) Color.rgb(138, 143, 152) else Color.rgb(100, 116, 139)
        val borderColor = if (isDark) Color.argb(32, 255, 255, 255) else Color.argb(26, 15, 23, 42)
        val accentColor = Color.rgb(94, 106, 210)

        fun linearBtnBg(fill: Int = elevatedColor, stroke: Int = borderColor) = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(9).toFloat()
            setColor(fill)
            setStroke(1.coerceAtLeast(dp(1)), stroke)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasColor)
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
            setBackgroundColor(chromeColor)
        }
        header.addView(Button(this).apply {
            text = "返回"
            isAllCaps = false
            setTextColor(inkColor)
            background = linearBtnBg()
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(72), dp(40)))
        header.addView(TextView(this).apply {
            text = when {
                phoneLookup && lookupTitle.isNotBlank() -> "$lookupTitle · 手机号查件"
                inspectOnly -> "实时快递查询"
                browseMode -> "${platform.label}网页"
                else -> "${platform.label}登录授权"
            }
            textSize = 17f
            setTextColor(inkColor)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        root.addView(header)

        val addressRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(6), dp(12), dp(4))
        }
        addressInput = EditText(this).apply {
            setSingleLine(true)
            textSize = 13f
            hint = "输入 HTTPS 网页地址"
            setTextColor(inkColor)
            setHintTextColor(mutedColor)
            background = linearBtnBg(fill = elevatedColor)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            imeOptions = EditorInfo.IME_ACTION_GO
            setText(startUrl)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    openAddress()
                    true
                } else false
            }
        }
        addressRow.addView(addressInput, LinearLayout.LayoutParams(0, dp(40), 1f))
        addressRow.addView(Button(this).apply {
            text = "打开"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = linearBtnBg(fill = accentColor, stroke = Color.argb(48, 255, 255, 255))
            setOnClickListener { openAddress() }
        }, LinearLayout.LayoutParams(dp(68), dp(40)).apply { leftMargin = dp(8) })
        root.addView(addressRow)

        pageStatus = TextView(this).apply {
            text = when {
                phoneLookup && userPhone.isNotBlank() ->
                    "正在加载$lookupTitle · 将自动预填手机号 ${ExpressPhoneLookup.maskPhone(userPhone)}，登录后自动同步快件"
                phoneLookup -> "正在加载$lookupTitle · 登录后可点击下方“提取快件”同步到购齐"
                inspectOnly -> "正在加载物流查询页面…"
                browseMode -> "打开${platform.label}订单页 · 可直接浏览，网页不会自动关闭"
                platform == ShoppingPlatform.PDD -> "当前为网页浏览器模式（避免挤掉手机端拼多多），可登录或导入浏览器 Cookie…"
                else -> "请完成${platform.label}登录，登录后每次进入购齐将自动扫描同步…"
            }
            textSize = 12f
            setTextColor(mutedColor)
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
                    inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
                    phoneExtractRunnable?.let { scanHandler.removeCallbacks(it) }
                    if (!inspectOnly) {
                        if (url != "about:blank") {
                            scanGeneration++
                            scanEvaluationPending = false
                            if (scanActive) {
                                scheduleScan()
                            }
                        }
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                    } else if (platformLogisticsInspect && url != "about:blank") {
                        inspectExtracted = false
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                    }
                }

                override fun onPageFinished(view: WebView, url: String) {
                    val host = Uri.parse(url).host.orEmpty()
                    if (!inspectOnly) {
                        installLoginPageHorizontalPan(view)
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                        if (browseMode) {
                            if (!scanActive) startAutomaticLoginMonitor()
                            else pageStatus.text = "网页已加载 · $host，正在确认登录状态…"
                        } else if (!scanActive) {
                            startAutomaticLoginMonitor()
                        } else {
                            pageStatus.text = "页面已加载 · $host，正在检测登录态…"
                        }
                    } else {
                        pageStatus.text = if (host.isBlank()) "页面已加载" else "页面已加载 · $host"
                        if (phoneLookup) {
                            if (userPhone.isNotBlank()) {
                                view.evaluateJavascript(ExpressPhoneLookup.buildPhoneAutofillScript(userPhone), null)
                            }
                            schedulePhoneParcelExtraction()
                        } else if (platformLogisticsInspect) {
                            view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                            schedulePlatformLogisticsExtraction(0)
                        } else if (!inspectExtracted && !inspectOrderId.isNullOrBlank() && !inspectTrackingNo.isNullOrBlank()) {
                            scheduleInspectExtraction(0)
                        }
                    }
                }
            }
        }
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setBackgroundColor(chromeColor)
        }
        fun styleControlButton(btn: Button, accent: Boolean = false) = btn.apply {
            isAllCaps = false
            textSize = 12f
            setPadding(dp(4), 0, dp(4), 0)
            setTextColor(if (accent) Color.WHITE else inkColor)
            background = if (accent) {
                linearBtnBg(fill = accentColor, stroke = Color.argb(48, 255, 255, 255))
            } else {
                linearBtnBg()
            }
        }
        controls.addView(styleControlButton(Button(this)).apply {
            text = "‹"
            contentDescription = "后退"
            setOnClickListener { if (webView.canGoBack()) webView.goBack() }
        }, controlParams())
        controls.addView(styleControlButton(Button(this)).apply {
            text = "›"
            contentDescription = "前进"
            setOnClickListener { if (webView.canGoForward()) webView.goForward() }
        }, controlParams())
        controls.addView(styleControlButton(Button(this)).apply {
            text = "刷新"
            setOnClickListener { webView.reload() }
        }, controlParams())
        controls.addView(styleControlButton(Button(this)).apply {
            text = if (inspectOnly) "查件页" else "订单页"
            setOnClickListener { webView.loadUrl(startUrl) }
        }, controlParams())
        if (platformLogisticsInspect && !inspectOrderNumber.isNullOrBlank()) {
            val detailPageUrl = PlatformOrderPageScript.detailUrlFor(platform, inspectOrderNumber!!)
            val logisticsPageUrl = PlatformOrderPageScript.logisticsUrlFor(platform, inspectOrderNumber!!)
            if (detailPageUrl != null && logisticsPageUrl != null && detailPageUrl != logisticsPageUrl) {
                controls.addView(styleControlButton(Button(this)).apply {
                    text = "订单详情"
                    setOnClickListener {
                        inspectExtracted = false
                        webView.loadUrl(detailPageUrl)
                    }
                }, LinearLayout.LayoutParams(0, dp(40), 0.85f).apply { leftMargin = dp(4) })
                controls.addView(styleControlButton(Button(this), accent = true).apply {
                    text = "物流轨迹"
                    setOnClickListener {
                        inspectExtracted = false
                        webView.loadUrl(logisticsPageUrl)
                    }
                }, LinearLayout.LayoutParams(0, dp(40), 0.85f).apply { leftMargin = dp(4) })
            }
        }
        if (phoneLookup) {
            if (userPhone.isNotBlank()) {
                controls.addView(styleControlButton(Button(this)).apply {
                    text = "填手机号"
                    setOnClickListener {
                        webView.evaluateJavascript(ExpressPhoneLookup.buildPhoneAutofillScript(userPhone)) { result ->
                            val msg = if (result?.trim() == "true") "已填入手机号" else "当前页未找到手机号输入框，可手动输入"
                            Toast.makeText(this@PlatformWebActivity, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }, LinearLayout.LayoutParams(0, dp(40), 0.95f).apply { leftMargin = dp(4) })
            }
            controls.addView(styleControlButton(Button(this), accent = true).apply {
                text = "提取快件"
                setOnClickListener { extractPhoneParcelsFromPage(showEmptyToast = true) }
            }, LinearLayout.LayoutParams(0, dp(40), 0.95f).apply { leftMargin = dp(4) })
        }
        if (!inspectOnly) {
            controls.addView(styleControlButton(Button(this)).apply {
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
            }, LinearLayout.LayoutParams(0, dp(40), 0.9f).apply { leftMargin = dp(4) })
            controls.addView(styleControlButton(Button(this)).apply {
                text = "导Cookie"
                setOnClickListener { showImportCookieDialog() }
            }, LinearLayout.LayoutParams(0, dp(40), 1.0f).apply { leftMargin = dp(4) })
            controls.addView(styleControlButton(Button(this), accent = true).apply {
                text = "读取"
                setOnClickListener { readVisibleOrdersOnce() }
            }, LinearLayout.LayoutParams(0, dp(40), 0.9f).apply { leftMargin = dp(4) })
        }
        root.addView(controls)

        setContentView(root)
        WindowInsetsControllerCompat(window, root).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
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

    private fun installLoginPageHorizontalPan(view: WebView) {
        if (desktopUaMode && platform in setOf(ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL)) {
            view.evaluateJavascript(
                """
                (() => {
                  const root = document.documentElement;
                  if (!root || root.dataset.shoppingHubPan === 'true') return;
                  root.dataset.shoppingHubPan = 'true';

                  const style = document.createElement('style');
                  style.textContent = 'html { transform: translate3d(var(--shoppinghub-pan-x, 0px), 0, 0) !important; transform-origin: 0 0 !important; }';
                  (document.head || root).appendChild(style);

                  let offsetX = 0;
                  let startX = 0;
                  let startY = 0;
                  let lastX = 0;
                  let dragging = false;
                  const maxPan = Math.max(window.innerWidth * 0.8, 240);
                  const clamp = (value) => Math.max(-maxPan, Math.min(maxPan, value));

                  document.addEventListener('touchstart', (event) => {
                    if (event.touches.length !== 1) {
                      dragging = false;
                      return;
                    }
                    startX = lastX = event.touches[0].clientX;
                    startY = event.touches[0].clientY;
                    dragging = false;
                  }, true);

                  document.addEventListener('touchmove', (event) => {
                    if (event.touches.length !== 1) return;
                    const touch = event.touches[0];
                    const dx = touch.clientX - startX;
                    const dy = touch.clientY - startY;
                    if (!dragging && Math.abs(dx) > 10 && Math.abs(dx) > Math.abs(dy) * 1.2) dragging = true;
                    if (!dragging) return;
                    event.preventDefault();
                    offsetX = clamp(offsetX + touch.clientX - lastX);
                    lastX = touch.clientX;
                    root.style.setProperty('--shoppinghub-pan-x', offsetX + 'px');
                  }, { capture: true, passive: false });

                  document.addEventListener('touchend', () => { dragging = false; }, true);
                  document.addEventListener('touchcancel', () => { dragging = false; }, true);
                })();
                """.trimIndent(),
                null,
            )
        }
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

        val detailUri = Uri.parse(webView.url.orEmpty())
        val jdDetailOrderNumber = if (platform == ShoppingPlatform.JD &&
            detailUri.host.orEmpty().endsWith("jd.com") && detailUri.path.orEmpty().contains("item.action")
        ) {
            detailUri.getQueryParameter("orderid") ?: detailUri.getQueryParameter("orderId")
        } else {
            null
        }
        webView.evaluateJavascript(PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false)) { encoded ->
            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            if (payload == null && jdDetailOrderNumber == null) {
                Toast.makeText(this, "暂未提取到页面内容，请等待页面加载完成", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }

            val parsed = payload?.let {
                WebSyncPayloadDecoder.parseImmediateOrders(platform, it, ZoneId.systemDefault())
            }
            if (jdDetailOrderNumber != null) {
                readJdDetailForResult(
                    orderNumber = jdDetailOrderNumber,
                    csv = parsed?.csv?.takeIf { parsed.parsedCount > 0 },
                    immediateCount = parsed?.parsedCount ?: 0,
                    attempt = 0,
                )
                return@evaluateJavascript
            }
            val orderResult = parsed ?: run {
                Toast.makeText(this, "暂未提取到页面内容，请等待页面加载完成", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            if (orderResult.parsedCount == 0) {
                AlertDialog.Builder(this)
                    .setTitle("没有识别到可导入订单")
                    .setMessage("请确认当前已登录并打开${platform.label}订单列表页；若已登录，后台也会继续自动同步。")
                    .setPositiveButton("返回网页", null)
                    .show()
                return@evaluateJavascript
            }
            finishConnected(orderResult.csv, orderResult.parsedCount)
        }
    }

    private fun readJdDetailForResult(orderNumber: String, csv: String?, immediateCount: Int, attempt: Int) {
        if (isFinishing || isDestroyed || !::webView.isInitialized) return
        pageStatus.text = "正在读取京东订单详情与完整物流轨迹…"
        webView.evaluateJavascript(PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT) { encoded ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val json = WebSyncPayloadDecoder.parsePayload(encoded)
            val timelineComplete = json?.optBoolean("timelineComplete", false) ?: false
            if (!timelineComplete && attempt + 1 < JD_DETAIL_READ_MAX_POLLS) {
                scanHandler.postDelayed(
                    { readJdDetailForResult(orderNumber, csv, immediateCount, attempt + 1) },
                    JD_DETAIL_READ_INTERVAL_MS,
                )
                return@evaluateJavascript
            }
            val patch = json?.let { WebSyncPayloadDecoder.parseDetailPatch(it, fallbackOrderNumber = orderNumber) }
                ?.takeIf { it.orderNumber == orderNumber }
            val hasUsefulPatch = patch != null && (
                !patch.shippingAddress.isNullOrBlank() || !patch.imageUrl.isNullOrBlank() ||
                    !patch.variant.isNullOrBlank() || !patch.trackingNo.isNullOrBlank() ||
                    patch.events.isNotEmpty() || !patch.etaHint.isNullOrBlank() ||
                    !patch.pickupCode.isNullOrBlank()
                )
            if (immediateCount == 0 && !hasUsefulPatch) {
                AlertDialog.Builder(this)
                    .setTitle("没有识别到可导入订单")
                    .setMessage("京东详情页暂未提取到订单或物流信息；登录后的后台仍会继续自动同步。")
                    .setPositiveButton("返回网页", null)
                    .show()
                return@evaluateJavascript
            }
            finishConnected(
                csv = csv,
                immediateCount = immediateCount,
                detailPatchJson = json?.takeIf { hasUsefulPatch }?.toString(),
            )
        }
    }

    private fun startAutomaticLoginMonitor() {
        scanGeneration++
        scanHandler.removeCallbacks(scanRunnable)
        scanEvaluationPending = false
        autoNavAttempts = 0
        lastAutoNavAtMs = 0L
        scanActive = true
        pageStatus.text = if (browseMode) {
            "请完成${platform.label}登录；登录状态确认后网页仍会保持打开…"
        } else {
            "请完成${platform.label}登录，登录成功后将自动开启后台实时同步…"
        }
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
        val riskChallenge = payload.optBoolean("riskChallenge")
        if (riskChallenge) {
            pageStatus.text = "${platform.label}需要完成安全验证；完成后会继续检测登录状态…"
            scheduleScan()
            return
        }

        val isLoginPage = payload.optBoolean("isLoginPage")
        val loginRequired = payload.optBoolean("loginRequired")
        val isOrderPage = payload.optBoolean("orderPage")
        val authenticated = payload.optBoolean("authenticated")
        val loggedIn = payload.optBoolean("loggedIn")
        val hasCookie = PlatformWebConfig.hasPlatformSessionCookie(platform)
        val hasAuthSignal = loggedIn || hasCookie

        if (loginRequired || isLoginPage) {
            pageStatus.text = if (browseMode) {
                "请完成${platform.label}登录；登录后网页会继续保持打开…"
            } else {
                "请完成${platform.label}登录，登录成功后将自动开启后台实时同步…"
            }
            scheduleScan()
            return
        }

        if (browseMode && (authenticated || hasAuthSignal)) {
            scanActive = false
            scanHandler.removeCallbacks(scanRunnable)
            runCatching { CookieManager.getInstance().flush() }
            PlatformSessionStore.markConnected(this, platform)
            setConnectedResult()
            pageStatus.text = "${platform.label}已登录 · 可继续浏览网页"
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
                riskChallenge = riskChallenge,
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

    private fun finishConnected(csv: String?, immediateCount: Int, detailPatchJson: String? = null) {
        scanActive = false
        scanHandler.removeCallbacks(scanRunnable)
        runCatching { CookieManager.getInstance().flush() }
        PlatformSessionStore.markConnected(this, platform)
        // 在 setResult 与 finish() 之前立即释放交互锁，防止 ActivityResult 与 ON_RESUME 早于 onDestroy 导致首次全量同步被吞
        BackgroundOrderSyncManager.getInstance(applicationContext)
            .releaseInteractiveLogin(loginSessionToken, resumeDueSyncs = false)
        setConnectedResult(csv, detailPatchJson)
        val message = if (immediateCount > 0) {
            "${platform.label}已连接（先导入 $immediateCount 笔），进入软件时将自动扫描同步"
        } else {
            "${platform.label}已连接，每次进入软件将自动扫描同步订单"
        }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun setConnectedResult(csv: String? = null, detailPatchJson: String? = null) {
        setResult(
            Activity.RESULT_OK,
            Intent().apply {
                putExtra(EXTRA_CONNECTED_PLATFORM, platform.name)
                if (platform == ShoppingPlatform.PDD) putExtra(EXTRA_PDD_SESSION_CONNECTED, true)
                if (!csv.isNullOrBlank()) putExtra(EXTRA_CSV, csv)
                if (!detailPatchJson.isNullOrBlank()) putExtra(EXTRA_DETAIL_PATCH_JSON, detailPatchJson)
            },
        )
    }

    private fun schedulePlatformLogisticsExtraction(attempt: Int) {
        if (!platformLogisticsInspect || inspectExtracted || isFinishing || isDestroyed) return
        val maxAttempts = if (platform == ShoppingPlatform.JD) JD_TIMELINE_INSPECT_MAX_ATTEMPTS else INSPECT_EXTRACT_MAX_ATTEMPTS
        if (attempt >= maxAttempts) return
        inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!platformLogisticsInspect || inspectExtracted || isFinishing || isDestroyed || !::webView.isInitialized) {
                return@Runnable
            }
            val orderNo = inspectOrderNumber ?: return@Runnable
            webView.evaluateJavascript(PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT) { encoded ->
                if (!platformLogisticsInspect || inspectExtracted || isFinishing || isDestroyed) return@evaluateJavascript
                val json = WebSyncPayloadDecoder.parsePayload(encoded)
                val timelineComplete = json?.optBoolean("timelineComplete", platform != ShoppingPlatform.JD) ?: false
                if (platform == ShoppingPlatform.JD && !timelineComplete && attempt + 1 < JD_TIMELINE_INSPECT_MAX_ATTEMPTS) {
                    schedulePlatformLogisticsExtraction(attempt + 1)
                    return@evaluateJavascript
                }
                val patch = json?.let { WebSyncPayloadDecoder.parseDetailPatch(it, fallbackOrderNumber = orderNo) }
                val hasUseful = patch != null && (
                    !patch.shippingAddress.isNullOrBlank() ||
                        !patch.imageUrl.isNullOrBlank() ||
                        !patch.variant.isNullOrBlank() ||
                        !patch.trackingNo.isNullOrBlank() ||
                        patch.events.isNotEmpty() ||
                        !patch.etaHint.isNullOrBlank() ||
                        !patch.pickupCode.isNullOrBlank()
                    )
                if (!hasUseful || (patch?.trackingNo.isNullOrBlank() && patch?.events.isNullOrEmpty() && attempt + 1 < 4)) {
                    schedulePlatformLogisticsExtraction(attempt + 1)
                    if (!hasUseful) return@evaluateJavascript
                } else {
                    inspectExtracted = true
                }
                val validPatch = patch ?: return@evaluateJavascript
                cookieFlushExecutor.execute {
                    val updated = runCatching {
                        LocalOrderRepository.getInstance(applicationContext)
                            .applyDetailPatches(platform, listOf(validPatch))
                    }.getOrDefault(0)
                    if (updated > 0) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                pageStatus.text = buildString {
                                    append("已从${platform.label}同步最新信息")
                                    validPatch.trackingNo?.let { append(" · 单号 $it") }
                                    if (validPatch.events.isNotEmpty()) append(" · ${validPatch.events.size} 条轨迹")
                                    if (!validPatch.shippingAddress.isNullOrBlank()) append(" · 已更新地址")
                                }
                            }
                        }
                    }
                }
            }
        }
        inspectExtractRunnable = runnable
        scanHandler.postDelayed(runnable, INSPECT_EXTRACT_INTERVAL_MS)
    }

    private fun scheduleInspectExtraction(attempt: Int) {
        if (!inspectOnly || inspectExtracted || isFinishing || isDestroyed) return
        if (attempt >= INSPECT_EXTRACT_MAX_ATTEMPTS) return
        inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!inspectOnly || inspectExtracted || isFinishing || isDestroyed || !::webView.isInitialized) return@Runnable
            webView.evaluateJavascript(TRACKING_PAGE_EXTRACT_SCRIPT) { encoded ->
                if (!inspectOnly || inspectExtracted || isFinishing || isDestroyed) return@evaluateJavascript
                val payload = WebSyncPayloadDecoder.parsePayload(encoded)
                val traces = payload?.optJSONArray("traces")
                if (traces == null || traces.length() == 0) {
                    scheduleInspectExtraction(attempt + 1)
                    return@evaluateJavascript
                }
                val zone = ZoneId.systemDefault()
                val events = (0 until traces.length()).mapNotNull { idx ->
                    val item = traces.optJSONObject(idx) ?: return@mapNotNull null
                    val desc = item.optString("context").trim()
                    if (desc.length < 4) return@mapNotNull null
                    val timeRaw = item.optString("time").trim()
                    ShipmentEvent(
                        description = desc,
                        location = null,
                        occurredAt = parseInspectTime(timeRaw, zone),
                    )
                }.sortedByDescending(ShipmentEvent::occurredAt)

                if (events.isEmpty()) {
                    scheduleInspectExtraction(attempt + 1)
                    return@evaluateJavascript
                }

                inspectExtracted = true
                val orderId = inspectOrderId ?: return@evaluateJavascript
                val trackingNo = inspectTrackingNo ?: return@evaluateJavascript
                val pageCarrier = payload.optString("carrier").trim()
                val combinedText = events.joinToString("\n") { it.description }
                val resolvedCarrier = ExpressCarrierDetector.detect(
                    carrierName = inspectCarrier.ifBlank { pageCarrier }.ifBlank { combinedText },
                    trackingNo = trackingNo,
                )?.displayName ?: inspectCarrier.ifBlank { pageCarrier }.ifBlank { PLACEHOLDER_CARRIER }

                val latestDesc = events.first().description
                val isProxyPending = ParcelMessageParser.isProxyPickupDelivered(latestDesc)
                val isSignedBySelf = !isProxyPending &&
                    listOf("已签收", "签收人", "已取件", "已取出", "派送成功").any(latestDesc::contains)
                val suggestedStatus = if (isSignedBySelf) OrderStatus.DELIVERED else OrderStatus.SHIPPING
                val pickupInfo = ParcelMessageParser.extractPickupInfo(events, isDelivered = isSignedBySelf)

                val shipment = Shipment(
                    company = resolvedCarrier,
                    trackingNo = trackingNo,
                    state = suggestedStatus.label,
                    events = events,
                    pickupCode = pickupInfo.pickupCode,
                    pickupStation = pickupInfo.pickupStation,
                )
                cookieFlushExecutor.execute {
                    val saved = runCatching {
                        LocalOrderRepository.getInstance(applicationContext)
                            .updateOrderShipment(orderId, shipment, suggestedStatus)
                    }.getOrDefault(false)
                    if (saved) {
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                pageStatus.text = buildString {
                                    append("已同步 ${events.size} 条轨迹")
                                    pickupInfo.pickupCode?.let { append(" · 取件码 $it") }
                                    pickupInfo.pickupStation?.let { append(" · $it") }
                                }
                            }
                        }
                    }
                }
            }
        }
        inspectExtractRunnable = runnable
        scanHandler.postDelayed(runnable, INSPECT_EXTRACT_INTERVAL_MS)
    }

    private fun parseInspectTime(raw: String, zoneId: ZoneId): Instant {
        val text = raw.trim()
        for (formatter in INSPECT_TIME_FORMATTERS) {
            runCatching { return LocalDateTime.parse(text, formatter).atZone(zoneId).toInstant() }
        }
        val shortMatch = Regex("(\\d{1,2})[-/](\\d{1,2})\\s+(\\d{1,2}):(\\d{2})").find(text)
        if (shortMatch != null) {
            runCatching {
                val now = LocalDate.now(zoneId)
                val date = LocalDate.of(now.year, shortMatch.groupValues[1].toInt(), shortMatch.groupValues[2].toInt())
                val dt = date.atTime(shortMatch.groupValues[3].toInt(), shortMatch.groupValues[4].toInt())
                return dt.atZone(zoneId).toInstant()
            }
        }
        return Instant.now()
    }

    private fun schedulePhoneParcelExtraction() {
        if (!phoneLookup || isFinishing || isDestroyed) return
        phoneExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!phoneLookup || isFinishing || isDestroyed || !::webView.isInitialized) return@Runnable
            extractPhoneParcelsFromPage(showEmptyToast = false) {
                schedulePhoneParcelExtraction()
            }
        }
        phoneExtractRunnable = runnable
        scanHandler.postDelayed(runnable, PHONE_EXTRACT_INTERVAL_MS)
    }

    private fun extractPhoneParcelsFromPage(
        showEmptyToast: Boolean,
        onComplete: (Int) -> Unit = {},
    ) {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        val carrierHint = inspectCarrier.ifBlank { lookupTitle }
        webView.evaluateJavascript(ExpressPhoneLookup.buildParcelExtractScript(carrierHint, userPhone)) { encoded ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            val items = payload?.optJSONArray("items")
            if (items == null || items.length() == 0) {
                if (showEmptyToast) {
                    Toast.makeText(this, "当前页暂未发现快件单号，请先完成登录验证", Toast.LENGTH_SHORT).show()
                }
                onComplete(0)
                return@evaluateJavascript
            }

            val parsedParcels = (0 until items.length()).mapNotNull { idx ->
                val obj = items.optJSONObject(idx) ?: return@mapNotNull null
                val trackingNo = obj.optString("trackingNo").trim().uppercase()
                if (trackingNo.length < 10 || trackingNo in capturedTrackingNumbers) return@mapNotNull null
                val snippet = obj.optString("snippet").trim()
                val rawCarrier = obj.optString("carrier").trim().ifBlank { carrierHint }
                val resolvedCarrier = ExpressCarrierDetector.detect(rawCarrier, trackingNo)?.displayName
                    ?: rawCarrier.ifBlank { PLACEHOLDER_CARRIER }
                val inferredPlatform = when {
                    resolvedCarrier.contains("京东") || snippet.contains("京东") || trackingNo.startsWith("JD") -> ShoppingPlatform.JD
                    snippet.contains("拼多多") -> ShoppingPlatform.PDD
                    snippet.contains("抖音") -> ShoppingPlatform.DOUYIN
                    snippet.contains("天猫") -> ShoppingPlatform.TMALL
                    snippet.contains("淘宝") -> ShoppingPlatform.TAOBAO
                    else -> ShoppingPlatform.OTHER
                }
                val pickupCode = obj.optString("pickupCode").trim().takeIf(String::isNotEmpty)
                val pickupStation = obj.optString("pickupStation").trim().takeIf(String::isNotEmpty)
                val isDelivered = pickupCode == null && !ParcelMessageParser.isProxyPickupDelivered(snippet) &&
                    listOf("已签收", "签收人", "已取件", "已取出").any(snippet::contains)
                val status = if (isDelivered) OrderStatus.DELIVERED else OrderStatus.SHIPPING
                capturedTrackingNumbers.add(trackingNo)
                CapturedParcel(
                    platform = inferredPlatform,
                    title = "${resolvedCarrier}包裹（$trackingNo）",
                    carrier = resolvedCarrier,
                    trackingNo = trackingNo,
                    pickupCode = pickupCode,
                    pickupStation = pickupStation,
                    status = status,
                    eventDescription = snippet.ifBlank { "$resolvedCarrier · $trackingNo" },
                    dedupeKey = "PHONE-$trackingNo",
                )
            }

            if (parsedParcels.isEmpty()) {
                if (showEmptyToast) {
                    Toast.makeText(this, "未发现新增快件（已识别过或暂无单号）", Toast.LENGTH_SHORT).show()
                }
                onComplete(0)
                return@evaluateJavascript
            }

            cookieFlushExecutor.execute {
                val repo = LocalOrderRepository.getInstance(applicationContext)
                parsedParcels.forEach { repo.upsertCapturedParcel(it) }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        pageStatus.text = "已自动同步 ${parsedParcels.size} 笔快件到购齐（累计 ${capturedTrackingNumbers.size} 笔）"
                        if (showEmptyToast) {
                            Toast.makeText(this, "已导入 ${parsedParcels.size} 笔快件", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            onComplete(parsedParcels.size)
        }
    }

    private fun scheduleScan() {
        if (scanActive && !isFinishing && !isDestroyed) {
            scanHandler.removeCallbacks(scanRunnable)
            scanHandler.postDelayed(scanRunnable, SCAN_INTERVAL_MS)
        }
    }

    override fun onResume() {
        super.onResume()
        if (phoneLookup && ::webView.isInitialized) {
            schedulePhoneParcelExtraction()
        }
    }

    override fun onPause() {
        inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        phoneExtractRunnable?.let { scanHandler.removeCallbacks(it) }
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

    private fun controlParams() = LinearLayout.LayoutParams(0, dp(40), 0.62f).apply {
        rightMargin = dp(4)
    }

    companion object {
        private const val TAG = "PlatformWebActivity"
        const val EXTRA_CSV = "com.example.shoppinghub.extra.WEB_ORDER_CSV"
        const val EXTRA_PDD_SESSION_CONNECTED = "com.example.shoppinghub.extra.PDD_SESSION_CONNECTED"
        const val EXTRA_CONNECTED_PLATFORM = "com.example.shoppinghub.extra.CONNECTED_PLATFORM"
        const val EXTRA_DETAIL_PATCH_JSON = "com.example.shoppinghub.extra.DETAIL_PATCH_JSON"
        private const val EXTRA_PLATFORM = "com.example.shoppinghub.extra.PLATFORM"
        private const val EXTRA_OVERRIDE_URL = "com.example.shoppinghub.extra.OVERRIDE_URL"
        private const val EXTRA_INSPECT_ONLY = "com.example.shoppinghub.extra.INSPECT_ONLY"
        private const val EXTRA_BROWSE_MODE = "com.example.shoppinghub.extra.BROWSE_MODE"
        private const val EXTRA_ORDER_ID = "com.example.shoppinghub.extra.ORDER_ID"
        private const val EXTRA_ORDER_NUMBER = "com.example.shoppinghub.extra.ORDER_NUMBER"
        private const val EXTRA_TRACKING_NO = "com.example.shoppinghub.extra.TRACKING_NO"
        private const val EXTRA_CARRIER = "com.example.shoppinghub.extra.CARRIER"
        private const val EXTRA_PLATFORM_ORDER_LOGISTICS = "com.example.shoppinghub.extra.PLATFORM_ORDER_LOGISTICS"
        private const val EXTRA_PHONE_LOOKUP = "com.example.shoppinghub.extra.PHONE_LOOKUP"
        private const val EXTRA_USER_PHONE = "com.example.shoppinghub.extra.USER_PHONE"
        private const val EXTRA_LOOKUP_TITLE = "com.example.shoppinghub.extra.LOOKUP_TITLE"

        private const val SCAN_INITIAL_DELAY_MS = 900L
        private const val SCAN_INTERVAL_MS = 1_000L
        private const val EVAL_CALLBACK_TIMEOUT_MS = 6_000L
        private const val INSPECT_EXTRACT_INTERVAL_MS = 1_000L
        private const val INSPECT_EXTRACT_MAX_ATTEMPTS = 8
        private const val JD_DETAIL_READ_INTERVAL_MS = 300L
        private const val JD_DETAIL_READ_MAX_POLLS = 48
        private const val JD_TIMELINE_INSPECT_MAX_ATTEMPTS = 48
        private const val PHONE_EXTRACT_INTERVAL_MS = 2_500L

        private val INSPECT_TIME_FORMATTERS = listOf(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm"),
        )

        private val TRACKING_PAGE_EXTRACT_SCRIPT = """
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

        fun createIntent(context: Context, platform: ShoppingPlatform): Intent =
            Intent(context, PlatformWebActivity::class.java).putExtra(EXTRA_PLATFORM, platform.name)

        fun createBrowseIntent(context: Context, platform: ShoppingPlatform): Intent =
            Intent(context, PlatformWebActivity::class.java)
                .putExtra(EXTRA_PLATFORM, platform.name)
                .putExtra(EXTRA_BROWSE_MODE, true)

        fun createTrackingLookupIntent(
            context: Context,
            platform: ShoppingPlatform,
            trackingNo: String,
            orderId: String? = null,
            carrier: String = "",
        ): Intent =
            Intent(context, PlatformWebActivity::class.java)
                .putExtra(EXTRA_PLATFORM, platform.name)
                .putExtra(EXTRA_OVERRIDE_URL, "https://m.kuaidi100.com/result.jsp?nu=${Uri.encode(trackingNo)}")
                .putExtra(EXTRA_INSPECT_ONLY, true)
                .putExtra(EXTRA_ORDER_ID, orderId)
                .putExtra(EXTRA_TRACKING_NO, trackingNo)
                .putExtra(EXTRA_CARRIER, carrier)

        /** 打开购物平台原生物流/订单详情页查看最新轨迹，并自动同步运单号、轨迹、地址回写本地订单 */
        fun createPlatformOrderLogisticsIntent(
            context: Context,
            platform: ShoppingPlatform,
            orderId: String,
            orderNumber: String,
            trackingNo: String = "",
            carrier: String = "",
            preferDetailPage: Boolean = false,
        ): Intent {
            val detailUrl = PlatformOrderPageScript.detailUrlFor(platform, orderNumber)
            val logisticsUrl = PlatformOrderPageScript.logisticsUrlFor(platform, orderNumber)
            val platformUrl = if (preferDetailPage) {
                detailUrl ?: logisticsUrl
            } else {
                logisticsUrl ?: detailUrl
            }
            val usePlatformPage = platformUrl != null &&
                (PlatformSessionStore.isConnected(context, platform) || trackingNo.isBlank())
            return if (usePlatformPage) {
                Intent(context, PlatformWebActivity::class.java)
                    .putExtra(EXTRA_PLATFORM, platform.name)
                    .putExtra(EXTRA_OVERRIDE_URL, platformUrl)
                    .putExtra(EXTRA_INSPECT_ONLY, true)
                    .putExtra(EXTRA_PLATFORM_ORDER_LOGISTICS, true)
                    .putExtra(EXTRA_ORDER_ID, orderId)
                    .putExtra(EXTRA_ORDER_NUMBER, orderNumber)
                    .putExtra(EXTRA_TRACKING_NO, trackingNo)
                    .putExtra(EXTRA_CARRIER, carrier)
            } else {
                createTrackingLookupIntent(context, platform, trackingNo, orderId, carrier)
            }
        }

        fun createPhoneCarrierLookupIntent(
            context: Context,
            carrierName: String,
            lookupUrl: String,
            userPhone: String,
        ): Intent =
            Intent(context, PlatformWebActivity::class.java)
                .putExtra(EXTRA_PLATFORM, ShoppingPlatform.TAOBAO.name)
                .putExtra(EXTRA_OVERRIDE_URL, lookupUrl)
                .putExtra(EXTRA_INSPECT_ONLY, true)
                .putExtra(EXTRA_PHONE_LOOKUP, true)
                .putExtra(EXTRA_CARRIER, carrierName)
                .putExtra(EXTRA_LOOKUP_TITLE, carrierName)
                .putExtra(EXTRA_USER_PHONE, userPhone)
    }
}
