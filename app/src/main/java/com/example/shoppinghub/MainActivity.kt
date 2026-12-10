package com.example.shoppinghub

import android.Manifest
import android.animation.ObjectAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.activity.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.integration.WebSyncPayloadDecoder
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.detectOrderAlerts
import com.example.shoppinghub.data.repository.LocalOrderRepository
import com.example.shoppinghub.data.update.*
import com.example.shoppinghub.ui.PickupCodeLookupUiResult
import com.example.shoppinghub.ui.ShoppingHubViewModel
import com.example.shoppinghub.ui.components.*
import com.example.shoppinghub.ui.screens.*
import com.example.shoppinghub.ui.theme.*
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import java.io.File
import java.nio.charset.StandardCharsets
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import org.json.JSONObject
import android.graphics.Color as AndroidColor

class MainActivity : ComponentActivity() {
    private var updateDialogSignal by mutableIntStateOf(0)
    private var requestedOrderId by mutableStateOf<String?>(null)
    private var orderOpenSignal by mutableIntStateOf(0)

    private fun consumeUpdateIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_UPDATE_DIALOG, false) == true) {
            intent.removeExtra(EXTRA_OPEN_UPDATE_DIALOG)
            updateDialogSignal++
        }
    }

    private fun consumeOpenOrderIntent(intent: Intent?) {
        val orderId = intent?.getStringExtra(EXTRA_OPEN_ORDER_ID)?.takeIf(String::isNotBlank) ?: return
        intent.removeExtra(EXTRA_OPEN_ORDER_ID)
        requestedOrderId = orderId
        orderOpenSignal++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeUpdateIntent(intent)
        consumeOpenOrderIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        val startUptime = SystemClock.uptimeMillis()
        val repo = LocalOrderRepository.getInstance(applicationContext)
        splashScreen.setKeepOnScreenCondition { !repo.isInitialLoaded() && SystemClock.uptimeMillis() - startUptime < 350L }
        splashScreen.setOnExitAnimationListener { provider ->
            ObjectAnimator.ofFloat(provider.view, View.ALPHA, 1f, 0f).apply {
                interpolator = AccelerateDecelerateInterpolator(); duration = 180L
                doOnEnd { provider.remove() }; start()
            }
        }
        AppUpdateCheckJobService.schedulePeriodicCheck(applicationContext)
        consumeUpdateIntent(intent)
        consumeOpenOrderIntent(intent)
        enableEdgeToEdge()
        setContent { ShoppingHubApp(updateDialogSignal = updateDialogSignal, requestedOrderId = requestedOrderId, orderOpenSignal = orderOpenSignal, onOrderOpened = { id -> if (requestedOrderId == id) requestedOrderId = null }) }
    }
}

const val EXTRA_OPEN_ORDER_ID = "com.example.shoppinghub.extra.OPEN_ORDER_ID"

private data class UpdateUiState(
    val status: String = "尚未检查", val isChecking: Boolean = false, val update: AppUpdate? = null,
    val isDownloading: Boolean = false, val progressPercent: Int? = null, val downloadedApkPath: String? = null,
)

private const val AUTO_UPDATE_CHECK_DEBOUNCE_MS = 20_000L

@Suppress("DEPRECATION")
private fun installedVersionName(context: Context): String = context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

@Composable
private fun ShoppingHubApp(updateDialogSignal: Int = 0, requestedOrderId: String? = null, orderOpenSignal: Int = 0, onOrderOpened: (String) -> Unit = {}, viewModel: ShoppingHubViewModel = viewModel()) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val orders = uiState.orders
    val orderAlerts = remember(orders) { detectOrderAlerts(orders) }
    val orderAlertMap = remember(orderAlerts) { orderAlerts.associateBy { it.order.id } }
    val isTrackingRefreshing by viewModel.isTrackingRefreshing.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    fun showTip(msg: String) { scope.launch { snackbarHostState.showSnackbar(msg) } }

    val updateStore = remember(context) { AppUpdateStore(context) }
    val appVersionName = remember(context) { installedVersionName(context) }
    val releaseUpdater = remember(context) { GithubReleaseUpdater(context.applicationContext) }
    val savedUpdate = remember(updateStore) { updateStore.loadCachedUpdate()?.takeIf { AppVersionComparator.isNewer(it.versionName, appVersionName) } }
    var showUpdateDialog by rememberSaveable { mutableStateOf(false) }
    var dismissedUpdateTag by rememberSaveable { mutableStateOf<String?>(null) }
    var forceUpdatePrompt by rememberSaveable { mutableStateOf(false) }
    var lastAutoUpdateCheck by remember { mutableStateOf<Long?>(null) }
    var updateUiState by remember {
        mutableStateOf(
            UpdateUiState(
                status = updateStore.lastStatus,
                update = savedUpdate,
                downloadedApkPath = savedUpdate?.let { File(context.cacheDir, "${GithubReleaseUpdater.UPDATE_DIRECTORY}/gouqi-${it.tagName}-android.apk").takeIf(File::isFile)?.absolutePath },
            ),
        )
    }

    val useRail = LocalConfiguration.current.screenWidthDp >= 640
    var isDarkTheme by remember { mutableStateOf(LinearThemePrefs.isDarkTheme(context)) }
    var splashAnimEnabled by remember { mutableStateOf(LinearThemePrefs.isSplashAnimEnabled(context)) }
    var hasPlayedColdSplash by rememberSaveable { mutableStateOf(false) }
    var showBrandSplash by remember { mutableStateOf(!hasPlayedColdSplash && splashAnimEnabled) }
    val hazeState = remember { HazeState() }
    val captureLayer = rememberGraphicsLayer()
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var themeToggleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var revealSnapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    var revealOrigin by remember { mutableStateOf(Offset.Zero) }
    val revealProgress = remember { Animatable(0f) }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var showOrderEditor by rememberSaveable { mutableStateOf(false) }
    var showScreenshotImportDialog by rememberSaveable { mutableStateOf(false) }
    var showPhoneLookupDialog by rememberSaveable { mutableStateOf(false) }
    var showPickupCodeDialog by rememberSaveable { mutableStateOf(false) }
    var pickupCodeLoading by remember { mutableStateOf(false) }
    var pickupCodeResult by remember { mutableStateOf<PickupCodeLookupUiResult?>(null) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedNotificationPerm by rememberSaveable { mutableStateOf(false) }

    SideEffect {
        val act = context as? ComponentActivity ?: return@SideEffect
        val style = if (isDarkTheme) SystemBarStyle.dark(AndroidColor.TRANSPARENT) else SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
        act.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    val selectedOrder = remember(uiState.orders, selectedOrderId) { selectedOrderId?.let { id -> uiState.orders.firstOrNull { it.id == id } } }
    val editorOrder = remember(uiState.orders, editorOrderId) { editorOrderId?.let { id -> uiState.orders.firstOrNull { it.id == id } } }
    val pendingDelete = remember(uiState.orders, pendingDeleteId) { pendingDeleteId?.let { id -> uiState.orders.firstOrNull { it.id == id } } }

    val notificationPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { _ -> }

    LaunchedEffect(orderOpenSignal, requestedOrderId, orders) {
        val id = requestedOrderId ?: return@LaunchedEffect
        if (orders.any { it.id == id }) {
            selectedTab = 1
            selectedOrderId = id
            onOrderOpened(id)
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            runCatching {
                val csv = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(StandardCharsets.UTF_8)?.use { it.readText() } ?: error("无法读取所选文件")
                }
                viewModel.importCsv(csv)
            }.onSuccess { res ->
                val detail = res.errors.firstOrNull()?.let { "；$it" }.orEmpty()
                showTip("新增 ${res.orders.size - res.updatedCount} 笔，更新 ${res.updatedCount} 笔，跳过 ${res.skippedRows} 行$detail")
            }.onFailure { showTip("导入失败：${it.message ?: "文件格式无效"}") }
        }
    }

    val webOrderReader = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult
        val connectedPlatform = data.getStringExtra(PlatformWebActivity.EXTRA_CONNECTED_PLATFORM)?.let { runCatching { ShoppingPlatform.valueOf(it) }.getOrNull() }
            ?: if (data.getBooleanExtra(PlatformWebActivity.EXTRA_PDD_SESSION_CONNECTED, false)) ShoppingPlatform.PDD else null
        val csv = data.getStringExtra(PlatformWebActivity.EXTRA_CSV)
        val detailPatch = data.getStringExtra(PlatformWebActivity.EXTRA_DETAIL_PATCH_JSON)?.let { runCatching { WebSyncPayloadDecoder.parseDetailPatch(JSONObject(it)) }.getOrNull() }
        if (!csv.isNullOrBlank() || detailPatch != null) {
            scope.launch {
                val imported = if (csv.isNullOrBlank()) null else runCatching { viewModel.importCsv(csv, fromWebSync = true) }.onFailure { showTip("订单导入失败：${it.message ?: "未知错误"}") }.getOrElse { return@launch }
                if (imported != null && connectedPlatform == null) {
                    val detail = imported.errors.firstOrNull()?.let { "；$it" }.orEmpty()
                    showTip("自动读取：新增 ${imported.orders.size - imported.updatedCount} 笔，更新 ${imported.updatedCount} 笔，跳过 ${imported.skippedRows} 行$detail")
                }
                if (detailPatch != null && connectedPlatform != null) {
                    val patched = withContext(Dispatchers.IO) { viewModel.repository.applyDetailPatches(connectedPlatform, listOf(detailPatch)) }
                    if (csv.isNullOrBlank() && patched > 0) showTip("已同步京东订单详情与 ${detailPatch.events.size} 条物流轨迹")
                }
            }
        }
        if (connectedPlatform != null) {
            viewModel.markPlatformConnected(connectedPlatform)
            showTip("${connectedPlatform.label}已连接，正在扫描最新订单并开启进入应用自动同步")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !requestedNotificationPerm &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                requestedNotificationPerm = true
                notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    fun writeCsvUri(uri: Uri?, successMsg: String, failPrefix: String, contentProvider: suspend () -> String) {
        if (uri == null) return
        scope.launch {
            runCatching {
                val csv = contentProvider()
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(csv.toByteArray(StandardCharsets.UTF_8)) } ?: error("无法写入所选位置")
                }
            }.onSuccess { showTip(successMsg) }.onFailure { showTip("$failPrefix：${it.message ?: "未知错误"}") }
        }
    }
    val templateExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { writeCsvUri(it, "导入模板已保存", "模板保存失败") { OrderCsvImporter.TEMPLATE } }
    val ordersExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { writeCsvUri(it, "订单 CSV 已导出", "导出失败") { viewModel.exportCsv(includeDemo = false) } }

    fun checkForUpdates(force: Boolean) {
        if (force) forceUpdatePrompt = true
        if (updateUiState.isChecking || updateUiState.isDownloading) return
        val now = SystemClock.elapsedRealtime()
        if (!force && lastAutoUpdateCheck?.let { now - it < AUTO_UPDATE_CHECK_DEBOUNCE_MS } == true) return
        lastAutoUpdateCheck = now
        updateUiState = updateUiState.copy(isChecking = true, status = "正在检查 GitHub 最新版本…")
        scope.launch {
            try {
                val update = withContext(Dispatchers.IO) { releaseUpdater.checkLatest(appVersionName) }
                val status = if (update == null) "当前已是最新版本" else "已发现新版本 v${update.versionName}，可下载更新"
                updateStore.saveCheckResult(update, status)
                updateUiState = updateUiState.copy(
                    status = status, isChecking = false, update = update,
                    downloadedApkPath = updateUiState.downloadedApkPath?.takeIf { update != null && update.tagName == updateUiState.update?.tagName },
                )
                synchronized(AppUpdateStore.notificationLock) {
                    if (update != null && updateStore.shouldPostNotification(update) && AppUpdateNotifier.notifyUpdateAvailable(context, update)) updateStore.markNotified(update.tagName)
                }
                if (update == null) {
                    forceUpdatePrompt = false
                    showUpdateDialog = false
                    if (force) showTip(status)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                updateUiState = updateUiState.copy(status = "检查失败：${error.message ?: "网络连接异常"}", isChecking = false)
                if (force) showTip(updateUiState.status)
            }
        }
    }

    fun installDownloadedUpdate() {
        val apkFile = updateUiState.downloadedApkPath?.let(::File)?.takeIf(File::isFile)
            ?: return run { updateUiState = updateUiState.copy(downloadedApkPath = null, status = "安装包已清理，请重新下载") }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            runCatching { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))) }
                .onFailure { showTip("请在系统设置中允许购齐安装未知应用") }
            return
        }
        runCatching {
            val apkUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            context.startActivity(Intent(Intent.ACTION_VIEW).apply { setDataAndType(apkUri, "application/vnd.android.package-archive"); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) })
        }.onFailure { showTip("无法打开系统安装器：${it.message ?: "未知错误"}") }
    }

    fun downloadUpdate() {
        val update = updateUiState.update ?: return
        if (updateUiState.isDownloading) return
        updateUiState = updateUiState.copy(isDownloading = true, progressPercent = -1, status = "正在下载 v${update.versionName}…")
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    releaseUpdater.download(update) { p -> (context as? Activity)?.runOnUiThread { updateUiState = updateUiState.copy(progressPercent = p) } }
                }
            }.onSuccess { apk ->
                updateUiState = updateUiState.copy(isDownloading = false, progressPercent = 100, downloadedApkPath = apk.absolutePath, status = "v${update.versionName} 已下载，安装前需确认系统提示")
                if (showUpdateDialog && !showBrandSplash) installDownloadedUpdate() else showTip("更新包已下载，可在设置中安装")
            }.onFailure { if (it is CancellationException) throw it; updateUiState = updateUiState.copy(isDownloading = false, progressPercent = null, status = "下载失败：${it.message ?: "请检查网络后重试"}") }
        }
    }

    // 生命周期观察器读取最新回调，避免捕获过期的开机动画与弹窗状态。
    val currentCheckForUpdates by rememberUpdatedState<(Boolean) -> Unit> { checkForUpdates(it) }
    LaunchedEffect(updateDialogSignal) {
        if (updateDialogSignal > 0) {
            forceUpdatePrompt = true
            val cached = updateStore.loadCachedUpdate()?.takeIf { AppVersionComparator.isNewer(it.versionName, appVersionName) }
            if (cached != null && !updateUiState.isDownloading) {
                updateUiState = updateUiState.copy(update = cached,
                    downloadedApkPath = File(context.cacheDir, "${GithubReleaseUpdater.UPDATE_DIRECTORY}/gouqi-${cached.tagName}-android.apk").takeIf(File::isFile)?.absolutePath)
            }
            if (cached == null) checkForUpdates(true)
        }
    }
    LaunchedEffect(showBrandSplash, updateUiState.update, forceUpdatePrompt, dismissedUpdateTag) {
        val update = updateUiState.update
        if (!showBrandSplash && update != null &&
            (forceUpdatePrompt || (dismissedUpdateTag != update.tagName && updateStore.shouldAutoPrompt(update)))) {
            showUpdateDialog = true
            forceUpdatePrompt = false
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) { viewModel.onAppResumed(); currentCheckForUpdates(false) } }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(Unit) { checkForUpdates(false) }

    val captureFromClipboard = {
        val clip = context.readPlainClipboard()
        if (clip.isBlank()) showTip("剪切板为空，请先复制快递短信或通知文本")
        else viewModel.captureFromText(clip) { _, msg -> showTip(msg) }
    }
    val triggerRefreshAll = {
        if (uiState.connectedPlatforms.isNotEmpty()) viewModel.syncAllPlatformsNow()
        viewModel.refreshAllShippingTracking(::showTip)
    }

    val tabs = listOf(
        LinearNavTabSpec("概览", Icons.Filled.Home, uiState.metrics.pendingPickupCount),
        LinearNavTabSpec("订单", Icons.AutoMirrored.Filled.List, uiState.metrics.activeInProgressCount),
        LinearNavTabSpec("控制", Icons.Filled.Settings, uiState.platformNeedsRelogin.size),
    )
    val pageTitle = when (selectedTab) { 0 -> "购齐"; 1 -> "全部订单"; else -> "控制中心" }
    val instantCaptureActive = uiState.accessibilityServiceEnabled && uiState.accessibilityCaptureEnabled
    val isSyncing = uiState.activeSyncPlatforms.isNotEmpty()
    val isRefreshing = isSyncing || isTrackingRefreshing
    val syncSubtitle = when {
        uiState.activeSyncPlatforms.size > 1 -> "并行同步 ${uiState.activeSyncPlatforms.joinToString("、") { it.label }}…"
        uiState.activeSyncPlatforms.size == 1 -> "正在同步 ${uiState.activeSyncPlatforms.first().label}…"
        uiState.platformNeedsRelogin.isNotEmpty() -> "${uiState.platformNeedsRelogin.size} 个平台需重新登录"
        uiState.metrics.pendingPickupCount > 0 -> "${uiState.metrics.pendingPickupCount} 个驿站包裹待取"
        uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled && instantCaptureActive -> "自动导入与进店扫描已开启"
        uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled -> "进入应用自动扫描（${uiState.connectedPlatforms.size} 平台）"
        instantCaptureActive -> "下单自动导入已开启"
        uiState.connectedPlatforms.isNotEmpty() -> "进店自动扫描已暂停"
        else -> "多平台订单与物流聚合"
    }
    val bottomOverlayPadding = if (useRail) 16.dp else 96.dp

    ShoppingHubTheme(darkTheme = isDarkTheme) {
        val colors = LinearTheme.colors
        val statusDotColor = when {
            isSyncing -> colors.blue
            uiState.platformNeedsRelogin.isNotEmpty() || uiState.metrics.pendingPickupCount > 0 -> colors.amber
            (uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled) || instantCaptureActive -> colors.mint
            else -> colors.mutedInk
        }
        val statusDotActive = isSyncing || uiState.platformNeedsRelogin.isNotEmpty() || uiState.metrics.pendingPickupCount > 0 ||
            (uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled) || instantCaptureActive

        Box(Modifier.fillMaxSize().onGloballyPositioned { rootCoords = it }) {
            Row(
                Modifier.fillMaxSize().drawWithContent { captureLayer.record { this@drawWithContent.drawContent() }; drawLayer(captureLayer) }.background(colors.canvasBg),
            ) {
                if (useRail) {
                    LinearSideNavRail(tabs, selectedTab, { selectedTab = it }, { editorOrderId = null; showOrderEditor = true })
                }
                Box(Modifier.weight(1f).fillMaxSize()) {
                    Scaffold(
                        containerColor = colors.canvasBg,
                        contentWindowInsets = WindowInsets.safeDrawing,
                        topBar = {
                            AppleLinearTopBar(
                                title = pageTitle, statusText = syncSubtitle, statusDotColor = statusDotColor, statusDotActive = statusDotActive,
                                isSyncing = isSyncing, isDarkTheme = isDarkTheme, showAddButton = !useRail, hazeState = hazeState,
                                onThemeTogglePositioned = { themeToggleCoords = it },
                                onStatusPillClick = { selectedTab = if (uiState.platformNeedsRelogin.isEmpty() && uiState.metrics.pendingPickupCount > 0) 0 else 2 },
                                onToggleTheme = {
                                    LinearHaptics.impact(view)
                                    val next = !isDarkTheme
                                    if (revealSnapshot == null) {
                                        val r = rootCoords; val t = themeToggleCoords
                                        val center = if (r != null && t != null && r.isAttached && t.isAttached) r.localPositionOf(t, Offset(t.size.width / 2f, t.size.height / 2f)) else Offset.Zero
                                        scope.launch {
                                            val bmp = runCatching { captureLayer.toImageBitmap() }.getOrNull()
                                            revealOrigin = center; revealSnapshot = bmp; isDarkTheme = next; LinearThemePrefs.setDarkTheme(context, next)
                                            if (bmp != null) { revealProgress.snapTo(0f); revealProgress.animateTo(1f, tween(460, easing = FastOutSlowInEasing)); revealSnapshot = null }
                                        }
                                    } else { isDarkTheme = next; LinearThemePrefs.setDarkTheme(context, next) }
                                },
                                onCaptureClipboard = { LinearHaptics.tick(view); captureFromClipboard() },
                                onImportScreenshot = { LinearHaptics.tick(view); showScreenshotImportDialog = true },
                                onImportCsv = { LinearHaptics.tick(view); importPicker.launch(CSV_MIME_TYPES) },
                                onAddOrder = { LinearHaptics.impact(view); editorOrderId = null; showOrderEditor = true },
                            )
                        },
                    ) { padding ->
                        AnimatedContent(
                            targetState = selectedTab,
                            modifier = Modifier.fillMaxSize().padding(padding).haze(state = hazeState),
                            transitionSpec = {
                                val dir = if (targetState > initialState) 1 else -1
                                (slideInHorizontally(tween(280, easing = FastOutSlowInEasing)) { dir * (it / 7) } + scaleIn(tween(280, easing = FastOutSlowInEasing), 0.96f) + fadeIn(tween(240))) togetherWith
                                    (slideOutHorizontally(tween(210, easing = FastOutSlowInEasing)) { -dir * (it / 9) } + scaleOut(tween(200), 0.98f) + fadeOut(tween(150)))
                            },
                            label = "tabTransition",
                        ) { tab ->
                            when (tab) {
                                0 -> DashboardScreen(
                                    metrics = uiState.metrics, viewMetrics = uiState.dashboardViewMetrics, platformOrderCounts = uiState.platformOrderCounts,
                                    orderAlerts = orderAlerts,
                                    filteredOrders = uiState.dashboardFilteredOrders, selectedPlatform = uiState.dashboardPlatform, selectedStatus = uiState.dashboardStatus,
                                    connectedPlatforms = uiState.connectedPlatforms, platformNeedsRelogin = uiState.platformNeedsRelogin, activeSyncPlatforms = uiState.activeSyncPlatforms,
                                    backgroundSyncEnabled = uiState.backgroundSyncEnabled, orderMaxAgeDays = uiState.orderMaxAgeDays, userPhone = uiState.trackingConfig.userPhone,
                                    isRefreshing = isRefreshing, bottomOverlayPadding = bottomOverlayPadding,
                                    onPlatformSelected = viewModel::setDashboardPlatform, onStatusSelected = viewModel::setDashboardStatus, onSelectOrderMaxAgeDays = viewModel::setOrderMaxAgeDays,
                                    onRefresh = triggerRefreshAll, onImport = { importPicker.launch(CSV_MIME_TYPES) }, onImportScreenshot = { showScreenshotImportDialog = true },
                                    onCaptureClipboard = captureFromClipboard, onRefreshAllTracking = { viewModel.refreshAllShippingTracking(::showTip) },
                                    onSyncAllNow = { viewModel.syncAllPlatformsNow(); showTip("已触发全部已连接平台后台同步") },
                                    onConnectPlatform = { webOrderReader.launch(PlatformWebActivity.createIntent(context, it)) },
                                    onOpenSyncSettings = { selectedTab = 2 }, onOpenPhoneLookup = { showPhoneLookupDialog = true },
                                    onOpenPickupCodeLookup = { pickupCodeResult = null; showPickupCodeDialog = true },
                                    onNavigateToOrders = { viewModel.navigateFilterToOrders(uiState.dashboardPlatform, uiState.dashboardStatus); selectedTab = 1 },
                                    onMarkPickedUp = { order ->
                                        LinearHaptics.confirm(view)
                                        viewModel.updateOrderStatus(order.id, OrderStatus.DELIVERED, "已取件签收") { if (it) showTip("已标记为已签收") }
                                    },
                                    onCopied = ::showTip, onOrderClick = { selectedOrderId = it.id },
                                )
                                1 -> OrdersScreen(
                                    filteredOrders = uiState.ordersFilteredList, filteredAmountFen = uiState.ordersFilteredAmountFen, totalOrderCount = uiState.orders.size,
                                    orderAlertMap = orderAlertMap,
                                    searchQuery = uiState.ordersSearchQuery, selectedPlatform = uiState.ordersPlatform, selectedStatus = uiState.ordersStatus, sortOption = uiState.ordersSort,
                                    isRefreshing = isRefreshing, bottomOverlayPadding = bottomOverlayPadding,
                                    onSearchQueryChange = viewModel::setOrdersSearchQuery, onPlatformSelected = viewModel::setOrdersPlatform, onStatusSelected = viewModel::setOrdersStatus,
                                    onSortChanged = viewModel::setOrdersSort, onResetFilters = viewModel::clearOrdersFilters, onRefresh = triggerRefreshAll,
                                    onImport = { importPicker.launch(CSV_MIME_TYPES) }, onImportScreenshot = { showScreenshotImportDialog = true },
                                    onCopied = ::showTip, onOrderClick = { selectedOrderId = it.id },
                                )
                                else -> SettingsScreen(
                                    metrics = uiState.metrics, connectedPlatforms = uiState.connectedPlatforms, platformSyncStatuses = uiState.platformSyncStatuses,
                                    platformLastSyncAt = uiState.platformLastSyncAt, platformNeedsRelogin = uiState.platformNeedsRelogin, activeSyncPlatforms = uiState.activeSyncPlatforms,
                                    backgroundSyncEnabled = uiState.backgroundSyncEnabled, orderMaxAgeDays = uiState.orderMaxAgeDays, orderMaxCount = uiState.orderMaxCount,
                                    totalStoredOrderCount = uiState.totalStoredOrderCount, notificationCaptureEnabled = uiState.notificationCaptureEnabled,
                                    notificationPermissionGranted = uiState.notificationPermissionGranted, lastNotificationCapture = uiState.lastNotificationCapture,
                                    accessibilityCaptureEnabled = uiState.accessibilityCaptureEnabled, accessibilityServiceEnabled = uiState.accessibilityServiceEnabled,
                                    lastAccessibilityCapture = uiState.lastAccessibilityCapture, accessibilityCaptureCount = uiState.accessibilityCaptureCount,
                                    trackingConfig = uiState.trackingConfig,
                                    latestSampleTrackingNo = uiState.orders.firstNotNullOfOrNull { it.shipment?.trackingNo?.takeIf(String::isNotBlank) }.orEmpty(),
                                    appVersionName = appVersionName, updateStatus = updateUiState.status, isCheckingForUpdates = updateUiState.isChecking,
                                    availableUpdateVersion = updateUiState.update?.versionName, updateReleaseNotes = updateUiState.update?.releaseNotes.orEmpty(),
                                    isDownloadingUpdate = updateUiState.isDownloading, downloadProgressPercent = updateUiState.progressPercent,
                                    isUpdateDownloaded = updateUiState.downloadedApkPath != null, splashAnimEnabled = splashAnimEnabled, bottomOverlayPadding = bottomOverlayPadding,
                                    onToggleSplashAnim = { splashAnimEnabled = it; LinearThemePrefs.setSplashAnimEnabled(context, it) },
                                    onReplaySplashAnim = { showBrandSplash = true },
                                    onImport = { importPicker.launch(CSV_MIME_TYPES) }, onImportScreenshot = { showScreenshotImportDialog = true },
                                    onExportOrders = { ordersExporter.launch("购齐订单导出.csv") }, onExportTemplate = { templateExporter.launch("购齐订单导入模板.csv") },
                                    onConnectPlatform = { webOrderReader.launch(PlatformWebActivity.createIntent(context, it)) },
                                    onOpenPlatformPage = { webOrderReader.launch(PlatformWebActivity.createBrowseIntent(context, it)) },
                                    onSyncPlatformNow = { viewModel.syncPlatformNow(it); showTip("正在后台同步${it.label}订单…") },
                                    onSyncAllNow = { viewModel.syncAllPlatformsNow(); showTip("已启动全部已连接平台后台同步") },
                                    onToggleBackgroundSync = viewModel::setBackgroundSyncEnabled, onSelectOrderMaxAgeDays = viewModel::setOrderMaxAgeDays,
                                    onSelectOrderMaxCount = viewModel::setOrderMaxCount,
                                    onDisconnectPlatform = { viewModel.disconnectPlatform(it); showTip("已断开${it.label}自动同步") },
                                    onOpenNotificationSettings = { runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }.onFailure { showTip("无法直接打开系统通知权限页，请在系统设置中搜索“通知使用权”") } },
                                    onToggleNotificationCapture = viewModel::setNotificationCaptureEnabled,
                                    onOpenAccessibilitySettings = { runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }.onFailure { showTip("无法直接打开系统无障碍页，请在系统设置中搜索“无障碍”") } },
                                    onToggleAccessibilityCapture = viewModel::setAccessibilityCaptureEnabled,
                                    onCaptureFromClipboard = captureFromClipboard,
                                    onCaptureFromText = { text -> viewModel.captureFromText(text) { _, msg -> showTip(msg) } },
                                    onSaveTrackingConfig = { viewModel.saveTrackingConfig(it); showTip("快递查询 API 配置已保存") },
                                    onTestTrackingConfig = viewModel::testTrackingConfig,
                                    onOpenPhoneLookup = { showPhoneLookupDialog = true },
                                    onCheckForUpdates = { checkForUpdates(true) }, onDownloadUpdate = ::downloadUpdate, onInstallUpdate = ::installDownloadedUpdate,
                                )
                            }
                        }
                    }

                    if (!useRail) {
                        Box(
                            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(106.dp)
                                .background(Brush.verticalGradient(listOf(Color.Transparent, colors.canvasBg.copy(alpha = 0.72f), colors.canvasBg.copy(alpha = 0.94f)))),
                        )
                        FloatingGlassBottomBar(tabs, selectedTab, { selectedTab = it }, Modifier.align(Alignment.BottomCenter), hazeState)
                    }

                    SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter).padding(bottom = if (useRail) 18.dp else 94.dp)) { data ->
                        Surface(
                            modifier = Modifier.padding(horizontal = 24.dp).fillMaxWidth().liquidGlassSurface(hazeState, colors, CircleShape, colors.glassBg),
                            color = Color.Transparent, border = appleGlassBorder(colors, colors.accentBright.copy(alpha = 0.45f)), shape = CircleShape,
                        ) {
                            Row(Modifier.padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                LivePulseDot(colors.accentBright, true, 6.dp)
                                Text(data.visuals.message, color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            selectedOrder?.let { order ->
                val openWebFallback = {
                    context.startActivity(
                        PlatformWebActivity.createPlatformOrderLogisticsIntent(
                            context, order.platform, order.id, order.displayOrderNumber(),
                            order.shipment?.trackingNo.orEmpty(), order.shipment?.displayCarrier.orEmpty(), order.shippingAddress.isNullOrBlank(),
                        ),
                    )
                }
                OrderDetailDialog(
                    order = order, isAutoEnriching = order.id in uiState.enrichingOrderIds,
                    onDismiss = { selectedOrderId = null },
                    onEdit = { editorOrderId = order.id; selectedOrderId = null; showOrderEditor = true },
                    onDelete = { pendingDeleteId = order.id; selectedOrderId = null },
                    onQuickStatusChange = { status ->
                        LinearHaptics.tick(view)
                        viewModel.updateOrderStatus(order.id, status, "状态更新为${status.label}") { if (it) showTip("订单状态已更新为${status.label}") }
                    },
                    onAutoEnrich = { viewModel.autoEnrichOrder(order, false) },
                    onRefreshTracking = {
                        viewModel.refreshOrderTracking(order) { ok, msg ->
                            if (!ok && (msg == "OPEN_WEB_FALLBACK" || msg == "NO_API_CONFIG")) openWebFallback() else showTip(msg)
                        }
                    },
                    onOpenWebLogistics = openWebFallback, onCopied = ::showTip,
                )
            }

            if (showScreenshotImportDialog) {
                ScreenshotImportDialog({ showScreenshotImportDialog = false }) { imported ->
                    viewModel.importScreenshotOrder(imported) { saved, merged ->
                        showScreenshotImportDialog = false
                        showTip(when { saved == null -> "已退款或已取消订单不会导入"; merged -> "已将截图信息合并更新到「${saved.title}」"; else -> "已从截图导入 ${saved.platform.label} 订单「${saved.title}」" })
                    }
                }
            }

            if (showOrderEditor) {
                OrderEditorDialog(editorOrder, uiState.orders, { showOrderEditor = false }) { order ->
                    LinearHaptics.confirm(view)
                    viewModel.saveOrder(order) { saved -> showOrderEditor = false; showTip(if (saved) "订单已保存" else "已退款或已取消订单不会导入") }
                }
            }

            if (showPhoneLookupDialog) {
                val activeCount = remember(uiState.orders) { uiState.orders.count { !it.status.isTerminal && !it.shipment?.trackingNo.isNullOrBlank() } }
                PhoneExpressLookupDialog(
                    initialPhone = uiState.trackingConfig.userPhone, activeShipmentCount = activeCount, apiConfigured = uiState.trackingConfig.isConfigured(),
                    onDismiss = { showPhoneLookupDialog = false },
                    onSavePhone = { phone -> viewModel.saveUserPhone(phone); showTip("个人手机号已保存${if (phone.length >= 4) "（已同步尾号 ${phone.takeLast(4)}）" else ""}") },
                    onRefreshApiAll = { showPhoneLookupDialog = false; viewModel.refreshAllShippingTracking(::showTip) },
                    onOpenChannel = { ch, phone ->
                        showPhoneLookupDialog = false
                        context.startActivity(PlatformWebActivity.createPhoneCarrierLookupIntent(context, ch.name, ch.url, phone.ifBlank { uiState.trackingConfig.userPhone }))
                    },
                )
            }

            if (showPickupCodeDialog) {
                PickupCodeLookupDialog(
                    orders = uiState.shipmentLookupOrders, apiConfigured = uiState.trackingConfig.isConfigured(),
                    isQuerying = pickupCodeLoading, result = pickupCodeResult,
                    onDismiss = { if (!pickupCodeLoading) showPickupCodeDialog = false },
                    onQuery = { no, carrier, orderId ->
                        pickupCodeLoading = true; pickupCodeResult = null
                        viewModel.queryPickupCode(no, carrier, orderId) { res -> pickupCodeLoading = false; pickupCodeResult = res }
                    },
                )
            }

            pendingDelete?.let { order ->
                AlertDialog(
                    onDismissRequest = { pendingDeleteId = null }, containerColor = colors.sheetBg, titleContentColor = colors.ink, textContentColor = colors.secondaryInk, shape = RoundedCornerShape(22.dp),
                    title = { Text("删除这笔订单？", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                    text = { Text("${order.title}及其物流记录将从本机移除。", fontSize = 13.sp) },
                    confirmButton = {
                        TextButton(onClick = { LinearHaptics.confirm(view); viewModel.deleteOrder(order.id) { pendingDeleteId = null; showTip("订单已删除") } }) {
                            Text("删除", color = colors.rose, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    dismissButton = { TextButton({ pendingDeleteId = null }) { Text("取消", color = colors.mutedInk) } },
                )
            }

            revealSnapshot?.let { snapshot ->
                Canvas(Modifier.fillMaxSize()) {
                    val c = if (revealOrigin != Offset.Zero) revealOrigin else Offset(size.width * 0.85f, 48.dp.toPx())
                    val maxR = maxOf(hypot(c.x, c.y), hypot(size.width - c.x, c.y), hypot(c.x, size.height - c.y), hypot(size.width - c.x, size.height - c.y)).coerceAtLeast(1f)
                    val r = maxR * revealProgress.value.coerceIn(0f, 1f)
                    clipPath(Path().apply { addOval(Rect(c.x - r, c.y - r, c.x + r, c.y + r)) }, ClipOp.Difference) {
                        drawImage(snapshot, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
                    }
                }
            }

            updateUiState.update?.let { update ->
                if (showUpdateDialog && !showBrandSplash) AppUpdateDialog(
                    update = update, currentVersionName = appVersionName,
                    isDownloading = updateUiState.isDownloading, progressPercent = updateUiState.progressPercent,
                    isDownloaded = updateUiState.downloadedApkPath != null, status = updateUiState.status,
                    onDownload = ::downloadUpdate, onInstall = ::installDownloadedUpdate,
                    onDismiss = { dismissedUpdateTag = update.tagName; forceUpdatePrompt = false; showUpdateDialog = false },
                    onIgnore = { updateStore.ignoreVersion(update.tagName); dismissedUpdateTag = update.tagName; forceUpdatePrompt = false; showUpdateDialog = false },
                )
            }
            if (showBrandSplash) BrandSplashOverlay(onFinished = { hasPlayedColdSplash = true; showBrandSplash = false })
        }
    }
}

@Composable
private fun AppleLinearTopBar(
    title: String, statusText: String, statusDotColor: Color, statusDotActive: Boolean, isSyncing: Boolean,
    isDarkTheme: Boolean, showAddButton: Boolean, hazeState: HazeState? = null, onThemeTogglePositioned: (LayoutCoordinates) -> Unit = {},
    onStatusPillClick: () -> Unit, onToggleTheme: () -> Unit, onCaptureClipboard: () -> Unit,
    onImportScreenshot: () -> Unit, onImportCsv: () -> Unit, onAddOrder: () -> Unit,
) {
    val colors = LinearTheme.colors
    Column(Modifier.fillMaxWidth().liquidGlassSurface(hazeState, colors, fallbackColor = colors.chromeBg)) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AnimatedContent(title, Modifier.weight(1f), transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) }, label = "topBarTitle") { text ->
                    Text(text, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 23.sp, letterSpacing = (-0.6).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    TopBarCircleChip(Icons.Filled.ContentPasteSearch, "识别剪切板快递", colors.accentBright, onCaptureClipboard)
                    TopBarCircleChip(Icons.Filled.AddPhotoAlternate, "截图导入订单", colors.amber, onImportScreenshot)
                    TopBarCircleChip(Icons.Filled.UploadFile, "导入 CSV", colors.secondaryInk, onImportCsv)
                    TopBarThemeToggleChip(isDarkTheme, onThemeTogglePositioned, onToggleTheme)
                    if (showAddButton) {
                        val addSource = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier.size(34.dp).linearPressScale(addSource, 0.90f).clip(CircleShape)
                                .background(Brush.verticalGradient(listOf(colors.accent.copy(alpha = 0.96f), colors.accent)))
                                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape).clickable(addSource, null, onClick = onAddOrder),
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.Add, "新增订单", tint = Color.White, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
            DynamicStatusPill(statusText, statusDotColor, statusDotActive, isSyncing, onStatusPillClick)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.border))
    }
}

@Composable
private fun TopBarCircleChip(icon: ImageVector, contentDescription: String, tint: Color, onClick: () -> Unit) {
    val colors = LinearTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.size(34.dp).linearPressScale(source, 0.90f).clip(CircleShape).background(colors.glassBg)
            .border(appleGlassBorder(colors), CircleShape).clickable(source, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription, tint = tint, modifier = Modifier.size(16.dp)) }
}

@Composable
private fun TopBarThemeToggleChip(isDarkTheme: Boolean, onPositioned: (LayoutCoordinates) -> Unit = {}, onClick: () -> Unit) {
    val colors = LinearTheme.colors
    val source = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.size(34.dp).onGloballyPositioned(onPositioned).linearPressScale(source, 0.90f).clip(CircleShape)
            .background(colors.glassBg).border(appleGlassBorder(colors), CircleShape).clickable(source, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isDarkTheme,
            transitionSpec = { (scaleIn(LinearTokens.SpringBouncy, 0.6f) + fadeIn(tween(150))) togetherWith (scaleOut(targetScale = 0.6f) + fadeOut(tween(120))) },
            label = "themeIcon",
        ) { dark ->
            Icon(if (dark) Icons.Filled.LightMode else Icons.Filled.DarkMode, if (dark) "切换为浅色主题" else "切换为深色主题", tint = if (dark) colors.amber else colors.accentBright, modifier = Modifier.size(16.dp))
        }
    }
}

private val CSV_MIME_TYPES = arrayOf("text/csv", "text/comma-separated-values", "text/plain", "application/csv", "application/vnd.ms-excel")
