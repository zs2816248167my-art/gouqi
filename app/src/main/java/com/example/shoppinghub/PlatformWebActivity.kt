package com.example.shoppinghub
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.core.view.*
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.service.BackgroundOrderSyncManager
import com.example.shoppinghub.ui.theme.LinearThemePrefs
import java.util.concurrent.Executors
import org.json.JSONObject
import android.os.*
import android.webkit.*
import android.widget.*
import com.example.shoppinghub.data.integration.*
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.data.tracking.*
import java.time.*
class PlatformWebActivity : ComponentActivity() {
    private val cookieFlushExecutor = Executors.newSingleThreadExecutor { task -> Thread(task, "shoppinghub-cookie-flush").apply { isDaemon = true } }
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
    private var zhengZaiDaoRu = false
    private var scanEvaluationPending = false
    private var scanGeneration = 0
    private var autoNavAttempts = 0
    private var lastAutoNavAtMs = 0L
    private var desktopUaMode = true
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState)
        platform = intent.getStringExtra(EXTRA_PLATFORM) ?.let { runCatching { ShoppingPlatform.valueOf(it) }.getOrNull() } ?: run { return finish() }
        startUrl = intent.getStringExtra(EXTRA_OVERRIDE_URL) ?.takeIf(String::isNotBlank) ?: PlatformOrderPageScript.ORDER_URLS[platform] ?: "https://www.douyin.com/"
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
        if (!inspectOnly) BackgroundOrderSyncManager.getInstance(applicationContext).acquireInteractiveLogin(loginSessionToken)
        val isDark = LinearThemePrefs.isDarkTheme(this)
        val canvasColor = if (isDark) Color.rgb(8, 9, 10) else Color.rgb(246, 247, 249)
        val chromeColor = if (isDark) Color.rgb(17, 18, 22) else Color.WHITE
        val elevatedColor = if (isDark) Color.rgb(23, 24, 30) else Color.rgb(241, 243, 246)
        val inkColor = if (isDark) Color.rgb(247, 248, 248) else Color.rgb(14, 17, 22)
        val mutedColor = if (isDark) Color.rgb(138, 143, 152) else Color.rgb(100, 116, 139)
        val borderColor = if (isDark) Color.argb(32, 255, 255, 255) else Color.argb(26, 15, 23, 42)
        val accentColor = Color.rgb(94, 106, 210)
        fun linearBtnBg(fill: Int = elevatedColor, stroke: Int = borderColor) = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(9).toFloat()
            setColor(fill)
            setStroke(1.coerceAtLeast(dp(1)), stroke) }
        fun row(top: Int, bottom: Int, horizontal: Int = 12, centered: Boolean = false, color: Int? = null) = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (centered) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setPadding(dp(horizontal), dp(top), dp(horizontal), dp(bottom))
            color?.let(::setBackgroundColor) }
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasColor) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets -> val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, systemBars.top, 0, systemBars.bottom)
            insets }
        val header = row(8, 8, color = chromeColor)
        header.addView(Button(this).apply { text = "返回"
                isAllCaps = false
                setTextColor(inkColor)
                background = linearBtnBg()
                setOnClickListener { finish() } }, LinearLayout.LayoutParams(dp(72), dp(40)))
        header.addView(TextView(this).apply { text = when {
                    phoneLookup && lookupTitle.isNotBlank() -> "$lookupTitle · 手机号查件"
                    inspectOnly -> "实时快递查询"
                    browseMode -> "${platform.label}网页"
                    else -> "${platform.label}登录授权" }
                textSize = 17f
                setTextColor(inkColor)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, 0, 0) }, LinearLayout.LayoutParams(0, dp(40), 1f))
        root.addView(header)
        val addressRow = row(6, 4)
        addressInput = EditText(this).apply { setSingleLine(true)
            textSize = 13f
            hint = "输入 HTTPS 网页地址"
            setTextColor(inkColor)
            setHintTextColor(mutedColor)
            background = linearBtnBg(fill = elevatedColor)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            imeOptions = EditorInfo.IME_ACTION_GO
            setText(startUrl)
            setOnEditorActionListener { _, actionId, _ -> if (actionId == EditorInfo.IME_ACTION_GO) { openAddress()
                    true } else false } }
        addressRow.addView(addressInput, LinearLayout.LayoutParams(0, dp(40), 1f))
        addressRow.addView(Button(this).apply { text = "打开"
                isAllCaps = false
                setTextColor(Color.WHITE)
                background = linearBtnBg(fill = accentColor, stroke = Color.argb(48, 255, 255, 255))
                setOnClickListener { openAddress() } }, LinearLayout.LayoutParams(dp(68), dp(40)).apply { leftMargin = dp(8) })
        root.addView(addressRow)
        pageStatus = TextView(this).apply { text = when {
                phoneLookup && userPhone.isNotBlank() -> "正在加载$lookupTitle · 将自动预填手机号 ${ExpressPhoneLookup.maskPhone(userPhone)}，登录后自动同步快件"
                phoneLookup -> "正在加载$lookupTitle · 登录后可点击下方“提取快件”同步到购齐"
                inspectOnly -> "正在加载物流查询页面…"
                browseMode -> "打开${platform.label}订单页 · 可直接浏览，网页不会自动关闭"
                platform == ShoppingPlatform.PDD -> "当前为网页浏览器模式（避免挤掉手机端拼多多），可登录或导入浏览器 Cookie…"
                else -> "请完成${platform.label}登录，登录后每次进入购齐将自动扫描同步…" }
            textSize = 12f
            setTextColor(mutedColor)
            setPadding(dp(16), dp(2), dp(16), dp(8)) }
        root.addView(pageStatus)
        webView = WebView(this).apply { PlatformWebConfig.configure(this, platform, desktopMode = desktopUaMode)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val blocked = PlatformWebConfig.shouldOverrideUrlLoading(view, request, platform)
                    if (isDebugBuild && request.isForMainFrame && blocked) { Log.i(TAG, "Blocked scheme=${request.url.scheme} host=${request.url.host}") }
                    return blocked }
                override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) { addressInput.setText(url)
                    pageStatus.text = "正在加载页面…"
                    inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
                    phoneExtractRunnable?.let { scanHandler.removeCallbacks(it) }
                    if (!inspectOnly) { if (url != "about:blank") { scanGeneration++
                            scanEvaluationPending = false
                            if (scanActive) scheduleScan() }
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null) } else if (platformLogisticsInspect && url != "about:blank") { inspectExtracted = false
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null) } }
                override fun onPageFinished(view: WebView, url: String) { val host = Uri.parse(url).host.orEmpty()
                    if (!inspectOnly) { installLoginPageHorizontalPan(view)
                        view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                        if (browseMode) { if (!scanActive) startAutomaticLoginMonitor() else pageStatus.text = "网页已加载 · $host，正在确认登录状态…" } else if (!scanActive) { startAutomaticLoginMonitor()
                        } else { pageStatus.text = "页面已加载 · $host，正在检测登录态…" } } else { pageStatus.text = if (host.isBlank()) "页面已加载" else "页面已加载 · $host"
                        if (phoneLookup) {
                            if (userPhone.isNotBlank()) view.evaluateJavascript(ExpressPhoneLookup.buildPhoneAutofillScript(userPhone), null)
                            schedulePhoneParcelExtraction() } else if (platformLogisticsInspect) { view.evaluateJavascript(PlatformOrderPageScript.NETWORK_HOOK_SCRIPT, null)
                            schedulePlatformLogisticsExtraction(0) } else if (!inspectExtracted && !inspectOrderId.isNullOrBlank() && !inspectTrackingNo.isNullOrBlank()) { scheduleInspectExtraction(0) }
                } }
        } }
        root.addView(webView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val controls = row(8, 8, horizontal = 10, centered = true, color = chromeColor)
        fun weighted(weight: Float) = LinearLayout.LayoutParams(0, dp(40), weight).apply { leftMargin = dp(4) }
        fun actionBtn(label: String, accent: Boolean = false, params: LinearLayout.LayoutParams = controlParams(), description: String? = null, action: (android.view.View) -> Unit) {
            controls.addView(Button(this).apply { text = label
                    if (description != null) contentDescription = description
                    setOnClickListener(action)
                    isAllCaps = false
                    textSize = 12f
                    setPadding(dp(4), 0, dp(4), 0)
                    setTextColor(if (accent) Color.WHITE else inkColor)
                    background = if (accent) { linearBtnBg(fill = accentColor, stroke = Color.argb(48, 255, 255, 255)) } else { linearBtnBg() } }, params) }
        actionBtn("‹", description = "后退") { if (webView.canGoBack()) webView.goBack() }
        actionBtn("›", description = "前进") { if (webView.canGoForward()) webView.goForward() }
        actionBtn("刷新") { webView.reload() }
        actionBtn(if (inspectOnly) "查件页" else "订单页") { webView.loadUrl(startUrl) }
        if (platformLogisticsInspect && !inspectOrderNumber.isNullOrBlank()) {
            val detailPageUrl = PlatformOrderPageScript.detailUrlFor(platform, inspectOrderNumber!!)
            val logisticsPageUrl = PlatformOrderPageScript.logisticsUrlFor(platform, inspectOrderNumber!!)
            if (detailPageUrl != null && logisticsPageUrl != null && detailPageUrl != logisticsPageUrl) {
                actionBtn("订单详情", params = weighted(0.85f)) { inspectExtracted = false
                    webView.loadUrl(detailPageUrl) }
                actionBtn("物流轨迹", accent = true, params = weighted(0.85f)) { inspectExtracted = false
                    webView.loadUrl(logisticsPageUrl) } } }
        if (phoneLookup) { if (userPhone.isNotBlank()) { actionBtn("填手机号", params = weighted(0.95f)) {
                    webView.evaluateJavascript(ExpressPhoneLookup.buildPhoneAutofillScript(userPhone)) { result ->
                        val msg = if (result?.trim() == "true") "已填入手机号" else "当前页未找到手机号输入框，可手动输入"
                        Toast.makeText(this@PlatformWebActivity, msg, Toast.LENGTH_SHORT).show() } } }
            actionBtn("提取快件", accent = true, params = weighted(0.95f)) { extractPhoneParcelsFromPage(showEmptyToast = true) } }
        if (!inspectOnly) { actionBtn(if (desktopUaMode) "网页版" else "触屏版", params = weighted(0.9f)) { buttonView -> desktopUaMode = !desktopUaMode
                PlatformSessionStore.setDesktopUaPreferred(this@PlatformWebActivity, platform, desktopUaMode)
                PlatformWebShared.setUserAgent(webView, desktopUaMode)
                (buttonView as? Button)?.text = if (desktopUaMode) "网页版" else "触屏版"
                Toast.makeText( this@PlatformWebActivity, if (desktopUaMode) "已切换为桌面网页浏览器模式" else "已切换为手机触屏浏览器模式", Toast.LENGTH_SHORT, ).show()
                webView.loadUrl(startUrl) }
            actionBtn("导Cookie", params = weighted(1.0f)) { showImportCookieDialog() }
            actionBtn("读取", accent = true, params = weighted(0.9f)) { readVisibleOrdersOnce() } }
        root.addView(controls)
        setContentView(root)
        WindowInsetsControllerCompat(window, root).apply { isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark }
        webView.loadUrl(startUrl) }
    private fun openAddress() { val input = addressInput.text.toString().trim()
        val normalized = if (input.startsWith("https://", ignoreCase = true)) input else "https://$input"
        val uri = runCatching { Uri.parse(normalized) }.getOrNull()
        if (uri?.scheme != "https" || uri.host.isNullOrBlank()) return Toast.makeText(this, "请输入完整的 HTTPS 网页地址", Toast.LENGTH_SHORT).show()
        webView.loadUrl(uri.toString()) }
    private fun installLoginPageHorizontalPan(view: WebView) { if (desktopUaMode && platform in setOf(ShoppingPlatform.TAOBAO, ShoppingPlatform.TMALL)) { view.evaluateJavascript("""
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
                """.trimIndent(), null, ) } }
    private fun showImportCookieDialog() {
        if (zhengZaiDaoRu) return
        val input = EditText(this).apply { hint = "粘贴从外部网页浏览器复制的 Cookie（如 key1=val1; key2=val2）"
            minLines = 3
            maxLines = 6
            textSize = 13f }
        AlertDialog.Builder(this) .setTitle("导入${platform.label}浏览器 Cookie") .setMessage("使用电脑或手机浏览器网页版登录${platform.label}后复制 Cookie 粘贴至此，可避免重复登录挤掉手机端。") .setView(input)
            .setPositiveButton("注入并刷新") { _, _ -> daoRuCookie(input.text.toString()) }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun daoRuCookie(wenBen: String) {
        if (zhengZaiDaoRu || isFinishing || isDestroyed) return
        zhengZaiDaoRu = true
        scanGeneration++
        scanEvaluationPending = false
        scanHandler.removeCallbacks(scanRunnable)
        pageStatus.text = "正在导入 Cookie…"
        cookieFlushExecutor.execute {
            val jieGuo = runCatching { PlatformWebConfig.importRawCookieString(platform, wenBen) }.getOrNull()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                zhengZaiDaoRu = false
                val tiShi = when {
                    jieGuo == null -> "导入失败，请重试"
                    jieGuo.zongShu == 0 -> "未识别到有效的 Cookie 键值对"
                    jieGuo.keDu == 0 -> "未能写入 Cookie，请检查内容后重试"
                    !jieGuo.wanZheng -> "已读回 ${jieGuo.keDu}/${jieGuo.zongShu} 项 Cookie，部分写入或保存未确认"
                    else -> "已导入 ${jieGuo.keDu} 项 Cookie，正在检测订单页…"
                }
                pageStatus.text = tiShi
                Toast.makeText(this, tiShi, Toast.LENGTH_SHORT).show()
                if (jieGuo != null && jieGuo.keDu > 0) {
                    scanActive = false
                    webView.loadUrl(startUrl)
                } else scheduleScan()
            }
        }
    }
    private fun readVisibleOrdersOnce() {
        if (zhengZaiDaoRu) return
        val duQuPiCi = scanGeneration
        val host = Uri.parse(webView.url.orEmpty()).host.orEmpty().lowercase()
        val allowedDomains = PlatformOrderPageScript.ORDER_DOMAINS[platform].orEmpty()
        if (allowedDomains.none { host == it || host.endsWith(".$it") }) { return Toast.makeText(this, "当前页面不属于${platform.label}，无法读取", Toast.LENGTH_LONG).show() }
        val detailUri = Uri.parse(webView.url.orEmpty())
        val jdDetailOrderNumber = if (platform == ShoppingPlatform.JD && detailUri.host.orEmpty().endsWith("jd.com") && detailUri.path.orEmpty().contains("item.action") ) {
            detailUri.getQueryParameter("orderid") ?: detailUri.getQueryParameter("orderId") } else { null }
        webView.evaluateJavascript(PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false)) { encoded ->
            if (duQuPiCi != scanGeneration || isFinishing || isDestroyed) return@evaluateJavascript
            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            if (payload == null && jdDetailOrderNumber == null) return@evaluateJavascript Toast.makeText(this, "暂未提取到页面内容，请等待页面加载完成", Toast.LENGTH_SHORT).show()
            val parsed = payload?.let { WebSyncPayloadDecoder.parseImmediateOrders(platform, it, ZoneId.systemDefault()) }
            if (jdDetailOrderNumber != null) {
                readJdDetailForResult( orderNumber = jdDetailOrderNumber, csv = parsed?.csv?.takeIf { parsed.parsedCount > 0 },
                    immediateCount = parsed?.parsedCount ?: 0, attempt = 0, duQuPiCi = duQuPiCi)
                return@evaluateJavascript }
            val orderResult = parsed ?: run { return@evaluateJavascript Toast.makeText(this, "暂未提取到页面内容，请等待页面加载完成", Toast.LENGTH_SHORT).show() }
            if (orderResult.parsedCount == 0) {
                AlertDialog.Builder(this) .setTitle("没有识别到可导入订单") .setMessage("请确认当前已登录并打开${platform.label}订单列表页；若已登录，后台也会继续自动同步。") .setPositiveButton("返回网页", null) .show()
                return@evaluateJavascript }
            finishConnected(orderResult.csv, orderResult.parsedCount) } }
    private fun readJdDetailForResult(orderNumber: String, csv: String?, immediateCount: Int, attempt: Int, duQuPiCi: Int) {
        if (duQuPiCi != scanGeneration || isFinishing || isDestroyed || !::webView.isInitialized) return
        pageStatus.text = "正在读取京东订单详情与完整物流轨迹…"
        webView.evaluateJavascript(PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT) { encoded ->
            if (duQuPiCi != scanGeneration || isFinishing || isDestroyed) return@evaluateJavascript
            val json = WebSyncPayloadDecoder.parsePayload(encoded)
            val timelineComplete = json?.optBoolean("timelineComplete", false) ?: false
            if (!timelineComplete && attempt + 1 < JD_DETAIL_READ_MAX_POLLS) {
                scanHandler.postDelayed({ readJdDetailForResult(orderNumber, csv, immediateCount, attempt + 1, duQuPiCi) }, JD_DETAIL_READ_INTERVAL_MS)
                return@evaluateJavascript }
            val patch = json?.let { WebSyncPayloadDecoder.parseDetailPatch(it, fallbackOrderNumber = orderNumber) } ?.takeIf { it.orderNumber == orderNumber }
            val hasUsefulPatch = PlatformWebShared.useful(patch)
            if (immediateCount == 0 && !hasUsefulPatch) {
                AlertDialog.Builder(this) .setTitle("没有识别到可导入订单") .setMessage("京东详情页暂未提取到订单或物流信息；登录后的后台仍会继续自动同步。") .setPositiveButton("返回网页", null) .show()
                return@evaluateJavascript }
            finishConnected(csv = csv, immediateCount = immediateCount, detailPatchJson = json?.takeIf { hasUsefulPatch }?.toString()) } }
    private fun startAutomaticLoginMonitor() { scanGeneration++
        scanHandler.removeCallbacks(scanRunnable)
        scanEvaluationPending = false
        autoNavAttempts = 0
        lastAutoNavAtMs = 0L
        scanActive = true
        pageStatus.text = if (browseMode) { "请完成${platform.label}登录；登录状态确认后网页仍会保持打开…" } else { "请完成${platform.label}登录，登录成功后将自动开启后台实时同步…" }
        scanHandler.postDelayed(scanRunnable, SCAN_INITIAL_DELAY_MS) }
    private fun scanCurrentPlatform() { if (zhengZaiDaoRu || !scanActive || isFinishing || isDestroyed || !::webView.isInitialized) return
        if (scanEvaluationPending) return
        if (!PlatformWebShared.isPlatformPage(webView.url.orEmpty(), platform)) { pageStatus.text = "正在等待跳转至${platform.label}页面…"
            return scheduleScan() }
        if (webView.progress < 100) { pageStatus.text = "正在加载${platform.label}页面…"
            return scheduleScan() }
        val currentGeneration = scanGeneration
        scanEvaluationPending = true
        val evalTimeoutRunnable = Runnable {
            if (currentGeneration == scanGeneration && scanEvaluationPending && scanActive && !isFinishing && !isDestroyed) { scanEvaluationPending = false
                scheduleScan() } }
        scanHandler.postDelayed(evalTimeoutRunnable, EVAL_CALLBACK_TIMEOUT_MS)
        webView.evaluateJavascript(PlatformOrderPageScript.scanScriptFor(platform, autoScroll = false)) { encoded ->
            scanHandler.removeCallbacks(evalTimeoutRunnable)
            if (currentGeneration != scanGeneration) return@evaluateJavascript
            scanEvaluationPending = false
            if (!scanActive || isFinishing || isDestroyed) return@evaluateJavascript
            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            if (payload == null) { pageStatus.text = "正在检测${platform.label}登录状态…"
                return@evaluateJavascript scheduleScan() }
            handleLoginDetectionPayload(payload) } }
    private fun handleLoginDetectionPayload(payload: JSONObject) { val riskChallenge = payload.optBoolean("riskChallenge")
        if (riskChallenge) { pageStatus.text = "${platform.label}需要完成安全验证；完成后会继续检测登录状态…"
            return scheduleScan() }
        val login = PlatformWebShared.Login(payload, platform)
        if (login.loginRequired || login.isLoginPage) {
            pageStatus.text = if (browseMode) { "请完成${platform.label}登录；登录后网页会继续保持打开…" } else { "请完成${platform.label}登录，登录成功后将自动开启后台实时同步…" }
            return scheduleScan() }
        if (browseMode && (login.authenticated || login.hasAuthSignal)) { scanActive = false
            scanHandler.removeCallbacks(scanRunnable)
            PlatformWebShared.flushCookies()
            PlatformSessionStore.markConnected(this, platform)
            setConnectedResult()
            pageStatus.text = "${platform.label}已登录 · 可继续浏览网页"
            return }
        if (login.authenticated) { val parsed = WebSyncPayloadDecoder.parseImmediateOrders(platform, payload, ZoneId.systemDefault())
            return finishConnected(csv = parsed.csv.takeIf { parsed.parsedCount > 0 }, immediateCount = parsed.parsedCount) }
        val now = System.currentTimeMillis()
        if (SyncPolicy.shouldAutoNavigateToOrders(isLoginPage = login.isLoginPage, loginRequired = login.loginRequired, isOrderPage = login.isOrderPage,
            hasAuthSignal = login.hasAuthSignal, attempts = autoNavAttempts, lastAttemptMs = lastAutoNavAtMs, nowMs = now, riskChallenge = riskChallenge) ) {
            autoNavAttempts++
            lastAutoNavAtMs = now
            pageStatus.text = "已检测到登录成功，正在验证${platform.label}订单权限…"
            webView.loadUrl(startUrl)
            return scheduleScan() }
        if (platform == ShoppingPlatform.DOUYIN && login.hasAuthSignal) return finishConnected(csv = null, immediateCount = 0)
        pageStatus.text = if (login.hasAuthSignal) { "已检测到${platform.label}账号态，正在确认订单页面…" } else { "正在等待${platform.label}登录完成…" }
        scheduleScan() }
    private fun finishConnected(csv: String?, immediateCount: Int, detailPatchJson: String? = null) { scanActive = false
        scanHandler.removeCallbacks(scanRunnable)
        PlatformWebShared.flushCookies()
        PlatformSessionStore.markConnected(this, platform)
        // 在 setResult 与 finish() 之前立即释放交互锁，防止 ActivityResult 与 ON_RESUME 早于 onDestroy 导致首次全量同步被吞
        BackgroundOrderSyncManager.getInstance(applicationContext) .releaseInteractiveLogin(loginSessionToken, resumeDueSyncs = false)
        setConnectedResult(csv, detailPatchJson)
        val message = if (immediateCount > 0) { "${platform.label}已连接（先导入 $immediateCount 笔），进入软件时将自动扫描同步" } else { "${platform.label}已连接，每次进入软件将自动扫描同步订单" }
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        finish() }
    private fun setConnectedResult(csv: String? = null, detailPatchJson: String? = null) { setResult( Activity.RESULT_OK, Intent().apply { putExtra(EXTRA_CONNECTED_PLATFORM, platform.name)
                if (platform == ShoppingPlatform.PDD) putExtra(EXTRA_PDD_SESSION_CONNECTED, true)
                if (!csv.isNullOrBlank()) putExtra(EXTRA_CSV, csv)
                if (!detailPatchJson.isNullOrBlank()) putExtra(EXTRA_DETAIL_PATCH_JSON, detailPatchJson) }, ) }
    private fun schedulePlatformLogisticsExtraction(attempt: Int) { if (!platformLogisticsInspect || inspectExtracted || isFinishing || isDestroyed) return
        val maxAttempts = if (platform == ShoppingPlatform.JD) JD_TIMELINE_INSPECT_MAX_ATTEMPTS else INSPECT_EXTRACT_MAX_ATTEMPTS
        if (attempt >= maxAttempts) return
        inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        val runnable = Runnable {
            if (!platformLogisticsInspect || inspectExtracted || isFinishing || isDestroyed || !::webView.isInitialized) return@Runnable
            val orderNo = inspectOrderNumber ?: return@Runnable
            webView.evaluateJavascript(PlatformOrderPageScript.EXTRACT_ACTIVE_DETAIL_PAGE_SCRIPT) { encoded ->
                if (!platformLogisticsInspect || inspectExtracted || isFinishing || isDestroyed) return@evaluateJavascript
                val json = WebSyncPayloadDecoder.parsePayload(encoded)
                val timelineComplete = PlatformWebShared.Detail(json, platform).complete
                if (platform == ShoppingPlatform.JD && !timelineComplete && attempt + 1 < JD_TIMELINE_INSPECT_MAX_ATTEMPTS) {
                    return@evaluateJavascript schedulePlatformLogisticsExtraction(attempt + 1) }
                val patch = json?.let { WebSyncPayloadDecoder.parseDetailPatch(it, fallbackOrderNumber = orderNo) }
                val hasUseful = PlatformWebShared.useful(patch)
                if (!hasUseful || (patch?.trackingNo.isNullOrBlank() && patch?.events.isNullOrEmpty() && attempt + 1 < 4)) {
                    schedulePlatformLogisticsExtraction(attempt + 1)
                    if (!hasUseful) return@evaluateJavascript } else { inspectExtracted = true }
                val validPatch = patch ?: return@evaluateJavascript
                persistInspection({ it.applyDetailPatches(platform, listOf(validPatch)) > 0 }) { append("已从${platform.label}同步最新信息")
                    validPatch.trackingNo?.let { append(" · 单号 $it") }
                    if (validPatch.events.isNotEmpty()) append(" · ${validPatch.events.size} 条轨迹")
                    if (!validPatch.shippingAddress.isNullOrBlank()) append(" · 已更新地址") } } }
        inspectExtractRunnable = runnable
        scanHandler.postDelayed(runnable, INSPECT_EXTRACT_INTERVAL_MS) }
    private fun scheduleInspectExtraction(attempt: Int) { if (!inspectOnly || inspectExtracted || isFinishing || isDestroyed) return
        if (attempt >= INSPECT_EXTRACT_MAX_ATTEMPTS) return
        inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        val runnable = Runnable { if (!inspectOnly || inspectExtracted || isFinishing || isDestroyed || !::webView.isInitialized) return@Runnable
            webView.evaluateJavascript(TRACKING_PAGE_EXTRACT_SCRIPT) { encoded ->
                if (!inspectOnly || inspectExtracted || isFinishing || isDestroyed) return@evaluateJavascript
                val payload = WebSyncPayloadDecoder.parsePayload(encoded)
                val traces = payload?.optJSONArray("traces")
                if (traces == null || traces.length() == 0) return@evaluateJavascript scheduleInspectExtraction(attempt + 1)
                val zone = ZoneId.systemDefault()
                val events = (0 until traces.length()).mapNotNull { idx -> val item = traces.optJSONObject(idx) ?: return@mapNotNull null
                    val desc = item.optString("context").trim()
                    if (desc.length < 4) return@mapNotNull null
                    val timeRaw = item.optString("time").trim()
                    ShipmentEvent( description = desc, location = null, occurredAt = parseInspectTime(timeRaw, zone), ) }.sortedByDescending(ShipmentEvent::occurredAt)
                if (events.isEmpty()) return@evaluateJavascript scheduleInspectExtraction(attempt + 1)
                inspectExtracted = true
                val orderId = inspectOrderId ?: return@evaluateJavascript
                val trackingNo = inspectTrackingNo ?: return@evaluateJavascript
                val pageCarrier = payload.optString("carrier").trim()
                val combinedText = events.joinToString("\n") { it.description }
                val resolvedCarrier = ExpressCarrierDetector.detect( carrierName = inspectCarrier.ifBlank { pageCarrier }.ifBlank { combinedText },
                    trackingNo = trackingNo, )?.displayName ?: inspectCarrier.ifBlank { pageCarrier }.ifBlank { PLACEHOLDER_CARRIER }
                val latestDesc = events.first().description
                val isProxyPending = ParcelMessageParser.isProxyPickupDelivered(latestDesc)
                val isSignedBySelf = !isProxyPending && listOf("已签收", "签收人", "已取件", "已取出", "派送成功").any(latestDesc::contains)
                val suggestedStatus = if (isSignedBySelf) OrderStatus.DELIVERED else OrderStatus.SHIPPING
                val pickupInfo = ParcelMessageParser.extractPickupInfo(events, isDelivered = isSignedBySelf)
                val shipment = Shipment(company = resolvedCarrier, trackingNo = trackingNo, state = suggestedStatus.label, events = events,
                    pickupCode = pickupInfo.pickupCode, pickupStation = pickupInfo.pickupStation)
                persistInspection({ it.updateOrderShipment(orderId, shipment, suggestedStatus) }) { append("已同步 ${events.size} 条轨迹")
                    pickupInfo.pickupCode?.let { append(" · 取件码 $it") }
                    pickupInfo.pickupStation?.let { append(" · $it") } } } }
        inspectExtractRunnable = runnable
        scanHandler.postDelayed(runnable, INSPECT_EXTRACT_INTERVAL_MS) }
    private fun persistInspection(save: (LocalOrderRepository) -> Boolean, message: StringBuilder.() -> Unit) { cookieFlushExecutor
        .execute { if (runCatching { save(LocalOrderRepository.getInstance(applicationContext)) }.getOrDefault(false)) {
                runOnUiThread { if (!isFinishing && !isDestroyed) pageStatus.text = buildString(message) } } } }
    private fun parseInspectTime(raw: String, zoneId: ZoneId): Instant = PlatformWebShared.parseInspectTime(raw, zoneId)
    private fun schedulePhoneParcelExtraction() { if (!phoneLookup || isFinishing || isDestroyed) return
        phoneExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        val runnable = Runnable { if (!phoneLookup || isFinishing || isDestroyed || !::webView.isInitialized) return@Runnable
            extractPhoneParcelsFromPage(showEmptyToast = false) { schedulePhoneParcelExtraction() } }
        phoneExtractRunnable = runnable
        scanHandler.postDelayed(runnable, PHONE_EXTRACT_INTERVAL_MS) }
    private fun extractPhoneParcelsFromPage(showEmptyToast: Boolean, onComplete: (Int) -> Unit = {}) {
        if (!::webView.isInitialized || isFinishing || isDestroyed) return
        val carrierHint = inspectCarrier.ifBlank { lookupTitle }
        webView.evaluateJavascript(ExpressPhoneLookup.buildParcelExtractScript(carrierHint, userPhone)) { encoded ->
            if (isFinishing || isDestroyed) return@evaluateJavascript
            val payload = WebSyncPayloadDecoder.parsePayload(encoded)
            val items = payload?.optJSONArray("items")
            if (items == null || items.length() == 0) {
                if (showEmptyToast) Toast.makeText(this, "当前页暂未发现快件单号，请先完成登录验证", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript onComplete(0) }
            val parsedParcels = (0 until items.length()).mapNotNull { idx -> val obj = items.optJSONObject(idx) ?: return@mapNotNull null
                val trackingNo = obj.optString("trackingNo").trim().uppercase()
                if (trackingNo.length < 10 || trackingNo in capturedTrackingNumbers) return@mapNotNull null
                val snippet = obj.optString("snippet").trim()
                val rawCarrier = obj.optString("carrier").trim().ifBlank { carrierHint }
                val resolvedCarrier = ExpressCarrierDetector.detect(rawCarrier, trackingNo)?.displayName ?: rawCarrier.ifBlank { PLACEHOLDER_CARRIER }
                val inferredPlatform = when {
                    resolvedCarrier.contains("京东") || snippet.contains("京东") || trackingNo.startsWith("JD") -> ShoppingPlatform.JD
                    snippet.contains("拼多多") -> ShoppingPlatform.PDD
                    snippet.contains("抖音") -> ShoppingPlatform.DOUYIN
                    snippet.contains("天猫") -> ShoppingPlatform.TMALL
                    snippet.contains("淘宝") -> ShoppingPlatform.TAOBAO
                    else -> ShoppingPlatform.OTHER }
                val pickupCode = obj.optString("pickupCode").trim().takeIf(String::isNotEmpty)
                val pickupStation = obj.optString("pickupStation").trim().takeIf(String::isNotEmpty)
                val isDelivered = pickupCode == null && !ParcelMessageParser.isProxyPickupDelivered(snippet) && listOf("已签收", "签收人", "已取件", "已取出").any(snippet::contains)
                val status = if (isDelivered) OrderStatus.DELIVERED else OrderStatus.SHIPPING
                capturedTrackingNumbers.add(trackingNo)
                CapturedParcel( platform = inferredPlatform, title = "${resolvedCarrier}包裹（$trackingNo）", carrier = resolvedCarrier,
                    trackingNo = trackingNo, pickupCode = pickupCode, pickupStation = pickupStation, status = status,
                    eventDescription = snippet.ifBlank { "$resolvedCarrier · $trackingNo" }, dedupeKey = "PHONE-$trackingNo", ) }
            if (parsedParcels.isEmpty()) {
                if (showEmptyToast) Toast.makeText(this, "未发现新增快件（已识别过或暂无单号）", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript onComplete(0) }
            cookieFlushExecutor.execute { val repo = LocalOrderRepository.getInstance(applicationContext)
                parsedParcels.forEach { repo.upsertCapturedParcel(it) }
                runOnUiThread { if (!isFinishing && !isDestroyed) {
                        pageStatus.text = "已自动同步 ${parsedParcels.size} 笔快件到购齐（累计 ${capturedTrackingNumbers.size} 笔）"
                        if (showEmptyToast) { Toast.makeText(this, "已导入 ${parsedParcels.size} 笔快件", Toast.LENGTH_SHORT).show() } } } }
            onComplete(parsedParcels.size) } }
    private fun scheduleScan() { if (scanActive && !isFinishing && !isDestroyed) { scanHandler.removeCallbacks(scanRunnable)
            scanHandler.postDelayed(scanRunnable, SCAN_INTERVAL_MS) } }
    override fun onResume() { super.onResume()
        if (phoneLookup && ::webView.isInitialized) schedulePhoneParcelExtraction() }
    override fun onPause() { inspectExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        phoneExtractRunnable?.let { scanHandler.removeCallbacks(it) }
        super.onPause()
        PlatformWebShared.flushCookies() }
    private val isDebugBuild: Boolean get() = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    override fun onDestroy() { scanActive = false
        scanGeneration++
        scanHandler.removeCallbacksAndMessages(null)
        if (!inspectOnly) BackgroundOrderSyncManager.getInstance(applicationContext) .releaseInteractiveLogin(loginSessionToken, resumeDueSyncs = true)
        PlatformWebShared.flushCookies()
        if (::webView.isInitialized) { webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.removeAllViews()
            webView.destroy() }
        cookieFlushExecutor.shutdown()
        super.onDestroy() }
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun controlParams() = LinearLayout.LayoutParams(0, dp(40), 0.62f).apply { rightMargin = dp(4) }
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
        private val TRACKING_PAGE_EXTRACT_SCRIPT get() = PlatformWebShared.TRACKING_PAGE_EXTRACT_SCRIPT
        private fun inspectIntent(context: Context, platform: ShoppingPlatform, url: String?): Intent =
            createIntent(context, platform).putExtra(EXTRA_OVERRIDE_URL, url).putExtra(EXTRA_INSPECT_ONLY, true)
        fun createIntent(context: Context, platform: ShoppingPlatform): Intent = Intent(context, PlatformWebActivity::class.java).putExtra(EXTRA_PLATFORM, platform.name)
        fun createBrowseIntent(context: Context, platform: ShoppingPlatform): Intent = createIntent(context, platform).putExtra(EXTRA_BROWSE_MODE, true)
        fun createTrackingLookupIntent(context: Context, platform: ShoppingPlatform, trackingNo: String, orderId: String? = null,
             carrier: String = ""): Intent = inspectIntent(context, platform, "https://m.kuaidi100.com/result.jsp?nu=${Uri.encode(trackingNo)}")
                 .putExtra(EXTRA_ORDER_ID, orderId) .putExtra(EXTRA_TRACKING_NO, trackingNo) .putExtra(EXTRA_CARRIER, carrier)
        fun createPlatformOrderLogisticsIntent(context: Context, platform: ShoppingPlatform, orderId: String, orderNumber: String, trackingNo: String = "",
             carrier: String = "", preferDetailPage: Boolean = false): Intent {
            val detailUrl = PlatformOrderPageScript.detailUrlFor(platform, orderNumber)
            val logisticsUrl = PlatformOrderPageScript.logisticsUrlFor(platform, orderNumber)
            val platformUrl = if (preferDetailPage) { detailUrl ?: logisticsUrl } else { logisticsUrl ?: detailUrl }
            val usePlatformPage = platformUrl != null && (PlatformSessionStore.isConnected(context, platform) || trackingNo.isBlank())
            return if (usePlatformPage) {
                inspectIntent(context, platform, platformUrl).putExtra(EXTRA_PLATFORM_ORDER_LOGISTICS, true).putExtra(EXTRA_ORDER_ID, orderId)
                    .putExtra(EXTRA_ORDER_NUMBER, orderNumber) .putExtra(EXTRA_TRACKING_NO, trackingNo) .putExtra(EXTRA_CARRIER, carrier) }
                    else { createTrackingLookupIntent(context, platform, trackingNo, orderId, carrier) } }
        fun createPhoneCarrierLookupIntent(context: Context, carrierName: String, lookupUrl: String, userPhone: String): Intent =
            inspectIntent(context, ShoppingPlatform.TAOBAO, lookupUrl).putExtra(EXTRA_PHONE_LOOKUP, true)
                .putExtra(EXTRA_CARRIER, carrierName) .putExtra(EXTRA_LOOKUP_TITLE, carrierName) .putExtra(EXTRA_USER_PHONE, userPhone)
    }
}
