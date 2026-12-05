package com.example.shoppinghub

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ContentPasteSearch
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.tracking.ExpressPhoneLookup
import com.example.shoppinghub.data.update.AppUpdate
import com.example.shoppinghub.data.update.GithubReleaseUpdater
import com.example.shoppinghub.ui.PickupCodeLookupUiResult
import com.example.shoppinghub.ui.ShoppingHubViewModel
import com.example.shoppinghub.ui.components.DynamicStatusPill
import com.example.shoppinghub.ui.components.FloatingGlassBottomBar
import com.example.shoppinghub.ui.components.LinearNavTabSpec
import com.example.shoppinghub.ui.components.LinearSideNavRail
import com.example.shoppinghub.ui.components.LivePulseDot
import com.example.shoppinghub.ui.components.OrderDetailDialog
import com.example.shoppinghub.ui.components.OrderEditorDialog
import com.example.shoppinghub.ui.components.PhoneExpressLookupDialog
import com.example.shoppinghub.ui.components.PickupCodeLookupDialog
import com.example.shoppinghub.ui.components.ScreenshotImportDialog
import com.example.shoppinghub.ui.components.linearPressScale
import com.example.shoppinghub.ui.components.readPlainClipboard
import com.example.shoppinghub.ui.screens.DashboardScreen
import com.example.shoppinghub.ui.screens.OrdersScreen
import com.example.shoppinghub.ui.screens.SettingsScreen
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.LinearThemePrefs
import com.example.shoppinghub.ui.theme.LinearTokens
import com.example.shoppinghub.ui.theme.ShoppingHubTheme
import com.example.shoppinghub.ui.theme.appleGlassBorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ShoppingHubApp() }
    }
}

private data class UpdateUiState(
    val status: String = "尚未检查",
    val isChecking: Boolean = false,
    val update: AppUpdate? = null,
    val isDownloading: Boolean = false,
    val progressPercent: Int? = null,
    val downloadedApkPath: String? = null,
)

private const val UPDATE_PREFERENCES = "app_updates"
private const val UPDATE_CHECKED_AT_KEY = "last_checked_at"
private const val UPDATE_STATUS_KEY = "last_status"
private const val UPDATE_VERSION_KEY = "version_name"
private const val UPDATE_TAG_KEY = "tag_name"
private const val UPDATE_URL_KEY = "apk_url"
private const val UPDATE_NOTES_KEY = "release_notes"
private const val AUTO_UPDATE_CHECK_INTERVAL_MS = 6 * 60 * 60 * 1000L

@Suppress("DEPRECATION")
private fun installedVersionName(context: Context): String =
    context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()

@Composable
private fun ShoppingHubApp(
    viewModel: ShoppingHubViewModel = viewModel(),
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val updatePreferences = remember(context) {
        context.getSharedPreferences(UPDATE_PREFERENCES, Context.MODE_PRIVATE)
    }
    val appVersionName = remember(context) { installedVersionName(context) }
    val releaseUpdater = remember(context) { GithubReleaseUpdater(context.applicationContext) }
    val savedUpdate = remember(updatePreferences) {
        updatePreferences.getString(UPDATE_VERSION_KEY, null)?.let { version ->
            val tag = updatePreferences.getString(UPDATE_TAG_KEY, null)
            val url = updatePreferences.getString(UPDATE_URL_KEY, null)
            if (tag != null && url != null) {
                AppUpdate(
                    versionName = version,
                    tagName = tag,
                    apkUrl = url,
                    releaseNotes = updatePreferences.getString(UPDATE_NOTES_KEY, "").orEmpty(),
                )
            } else null
        }
    }
    var updateUiState by remember {
        mutableStateOf(
            UpdateUiState(
                status = updatePreferences.getString(UPDATE_STATUS_KEY, "尚未检查").orEmpty(),
                update = savedUpdate,
                downloadedApkPath = savedUpdate?.let { update ->
                    File(
                        context.cacheDir,
                        "${GithubReleaseUpdater.UPDATE_DIRECTORY}/gouqi-${update.tagName}-android.apk",
                    ).takeIf(File::isFile)?.absolutePath
                },
            ),
        )
    }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val useRail = screenWidthDp >= 640

    var isDarkTheme by remember { mutableStateOf(LinearThemePrefs.isDarkTheme(context)) }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var showOrderEditor by rememberSaveable { mutableStateOf(false) }
    var showScreenshotImportDialog by rememberSaveable { mutableStateOf(false) }
    var showPhoneLookupDialog by rememberSaveable { mutableStateOf(false) }
    var showPickupCodeDialog by rememberSaveable { mutableStateOf(false) }
    var pickupCodeLookupLoading by remember { mutableStateOf(false) }
    var pickupCodeLookupResult by remember { mutableStateOf<PickupCodeLookupUiResult?>(null) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedNotificationPerm by rememberSaveable { mutableStateOf(false) }

    SideEffect {
        val activity = context as? ComponentActivity ?: return@SideEffect
        if (isDarkTheme) {
            activity.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            )
        } else {
            activity.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            )
        }
    }

    val selectedOrder = remember(uiState.orders, selectedOrderId) {
        selectedOrderId?.let { id -> uiState.orders.firstOrNull { it.id == id } }
    }
    val editorOrder = remember(uiState.orders, editorOrderId) {
        editorOrderId?.let { id -> uiState.orders.firstOrNull { it.id == id } }
    }
    val pendingDelete = remember(uiState.orders, pendingDeleteId) {
        pendingDeleteId?.let { id -> uiState.orders.firstOrNull { it.id == id } }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val csv = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)
                            ?.bufferedReader(StandardCharsets.UTF_8)
                            ?.use { it.readText() }
                            ?: error("无法读取所选文件")
                    }
                    viewModel.importCsv(csv)
                }.onSuccess { result ->
                    val detail = result.errors.firstOrNull()?.let { "；$it" }.orEmpty()
                    val added = result.orders.size - result.updatedCount
                    snackbarHostState.showSnackbar("新增 $added 笔，更新 ${result.updatedCount} 笔，跳过 ${result.skippedRows} 行$detail")
                }.onFailure { error ->
                    snackbarHostState.showSnackbar("导入失败：${error.message ?: "文件格式无效"}")
                }
            }
        }
    }

    val webOrderReader = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val data = result.data ?: return@rememberLauncherForActivityResult

        val connectedPlatform = data.getStringExtra(PlatformWebActivity.EXTRA_CONNECTED_PLATFORM)
            ?.let { runCatching { ShoppingPlatform.valueOf(it) }.getOrNull() }
            ?: if (data.getBooleanExtra(PlatformWebActivity.EXTRA_PDD_SESSION_CONNECTED, false)) ShoppingPlatform.PDD else null

        val csv = data.getStringExtra(PlatformWebActivity.EXTRA_CSV)
        if (!csv.isNullOrBlank()) {
            scope.launch {
                runCatching { viewModel.importCsv(csv, fromWebSync = true) }
                    .onSuccess { imported ->
                        if (connectedPlatform == null) {
                            val added = imported.orders.size - imported.updatedCount
                            val detail = imported.errors.firstOrNull()?.let { "；$it" }.orEmpty()
                            snackbarHostState.showSnackbar(
                                "自动读取：新增 $added 笔，更新 ${imported.updatedCount} 笔，跳过 ${imported.skippedRows} 行$detail",
                            )
                        }
                    }.onFailure { error ->
                        snackbarHostState.showSnackbar("订单导入失败：${error.message ?: "未知错误"}")
                    }
            }
        }

        if (connectedPlatform != null) {
            viewModel.markPlatformConnected(connectedPlatform)
            scope.launch {
                snackbarHostState.showSnackbar("${connectedPlatform.label}已连接，正在扫描最新订单并开启进入应用自动同步")
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !requestedNotificationPerm &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                requestedNotificationPerm = true
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val templateExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use {
                            it.write(OrderCsvImporter.TEMPLATE.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("无法写入所选位置")
                    }
                }.onSuccess {
                    snackbarHostState.showSnackbar("导入模板已保存")
                }.onFailure { error ->
                    snackbarHostState.showSnackbar("模板保存失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    val ordersExporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching {
                    val csv = viewModel.exportCsv(includeDemo = false)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri)?.use {
                            it.write(csv.toByteArray(StandardCharsets.UTF_8))
                        } ?: error("无法写入所选位置")
                    }
                }.onSuccess {
                    snackbarHostState.showSnackbar("订单 CSV 已导出")
                }.onFailure { error ->
                    snackbarHostState.showSnackbar("导出失败：${error.message ?: "未知错误"}")
                }
            }
        }
    }

    fun checkForUpdates(force: Boolean) {
        val now = System.currentTimeMillis()
        val lastCheckedAt = updatePreferences.getLong(UPDATE_CHECKED_AT_KEY, 0L)
        if (!force && now - lastCheckedAt < AUTO_UPDATE_CHECK_INTERVAL_MS) return
        if (updateUiState.isChecking || updateUiState.isDownloading) return

        updateUiState = updateUiState.copy(isChecking = true, status = "正在检查 GitHub 最新版本…")
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) { releaseUpdater.checkLatest(appVersionName) }
            }.onSuccess { update ->
                val status = if (update == null) "当前已是最新版本" else "已发现新版本 v${update.versionName}，可下载更新"
                updatePreferences.edit()
                    .putLong(UPDATE_CHECKED_AT_KEY, System.currentTimeMillis())
                    .putString(UPDATE_STATUS_KEY, status)
                    .putString(UPDATE_VERSION_KEY, update?.versionName)
                    .putString(UPDATE_TAG_KEY, update?.tagName)
                    .putString(UPDATE_URL_KEY, update?.apkUrl)
                    .putString(UPDATE_NOTES_KEY, update?.releaseNotes?.take(4_000))
                    .apply()
                val newlyAvailable = update != null && updateUiState.update?.tagName != update.tagName
                updateUiState = updateUiState.copy(
                    status = status,
                    isChecking = false,
                    update = update,
                    downloadedApkPath = updateUiState.downloadedApkPath
                        ?.takeIf { update?.tagName == updateUiState.update?.tagName },
                )
                if (newlyAvailable) {
                    snackbarHostState.showSnackbar("发现新版本 v${update?.versionName}，可在设置中下载")
                }
            }.onFailure { error ->
                updateUiState = updateUiState.copy(
                    status = "检查失败：${error.message ?: "网络连接异常"}",
                    isChecking = false,
                )
            }
        }
    }

    fun downloadUpdate() {
        val update = updateUiState.update ?: return
        if (updateUiState.isDownloading) return
        updateUiState = updateUiState.copy(
            isDownloading = true,
            progressPercent = -1,
            status = "正在下载 v${update.versionName}…",
        )
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    releaseUpdater.download(update) { progress ->
                        (context as? Activity)?.runOnUiThread {
                            updateUiState = updateUiState.copy(progressPercent = progress)
                        }
                    }
                }
            }.onSuccess { apkFile ->
                updateUiState = updateUiState.copy(
                    isDownloading = false,
                    progressPercent = 100,
                    downloadedApkPath = apkFile.absolutePath,
                    status = "v${update.versionName} 已下载，安装前需确认系统提示",
                )
                snackbarHostState.showSnackbar("更新包已下载，可在设置中安装")
            }.onFailure { error ->
                updateUiState = updateUiState.copy(
                    isDownloading = false,
                    progressPercent = null,
                    status = "下载失败：${error.message ?: "请检查网络后重试"}",
                )
            }
        }
    }

    fun installDownloadedUpdate() {
        val apkFile = updateUiState.downloadedApkPath?.let(::File)?.takeIf(File::isFile)
        if (apkFile == null) {
            updateUiState = updateUiState.copy(downloadedApkPath = null, status = "安装包已清理，请重新下载")
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
                )
            }.onFailure {
                scope.launch { snackbarHostState.showSnackbar("请在系统设置中允许购齐安装未知应用") }
            }
            return
        }
        runCatching {
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile,
            )
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                },
            )
        }.onFailure { error ->
            scope.launch { snackbarHostState.showSnackbar("无法打开系统安装器：${error.message ?: "未知错误"}") }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
                checkForUpdates(force = false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        checkForUpdates(force = false)
    }

    val captureFromClipboardAction = {
        val clipText = context.readPlainClipboard()
        if (clipText.isBlank()) {
            scope.launch { snackbarHostState.showSnackbar("剪切板为空，请先复制快递短信或通知文本") }
            Unit
        } else {
            viewModel.captureFromText(clipText) { _, message ->
                scope.launch { snackbarHostState.showSnackbar(message) }
            }
        }
    }

    val tabs = listOf(
        LinearNavTabSpec("概览", Icons.Filled.Home, uiState.metrics.pendingPickupCount),
        LinearNavTabSpec("订单", Icons.AutoMirrored.Filled.List, uiState.metrics.activeInProgressCount),
        LinearNavTabSpec("控制", Icons.Filled.Settings, uiState.platformNeedsRelogin.size),
    )

    val pageTitle = when (selectedTab) {
        0 -> "购齐"
        1 -> "全部订单"
        else -> "控制中心"
    }
    val instantCaptureActive = uiState.accessibilityServiceEnabled && uiState.accessibilityCaptureEnabled
    val isSyncing = uiState.activeSyncPlatforms.isNotEmpty()
    val syncSubtitle = when {
        uiState.activeSyncPlatforms.size > 1 ->
            "并行同步 ${uiState.activeSyncPlatforms.joinToString("、") { it.label }}…"
        uiState.activeSyncPlatforms.size == 1 ->
            "正在同步 ${uiState.activeSyncPlatforms.first().label}…"
        uiState.platformNeedsRelogin.isNotEmpty() -> "${uiState.platformNeedsRelogin.size} 个平台需重新登录"
        uiState.metrics.pendingPickupCount > 0 -> "${uiState.metrics.pendingPickupCount} 个驿站包裹待取"
        uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled && instantCaptureActive ->
            "自动导入与进店扫描已开启"
        uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled ->
            "进入应用自动扫描（${uiState.connectedPlatforms.size} 平台）"
        instantCaptureActive -> "下单自动导入已开启"
        uiState.connectedPlatforms.isNotEmpty() -> "进店自动扫描已暂停"
        else -> "多平台订单与物流聚合"
    }

    val bottomOverlayPadding = if (useRail) 16.dp else 96.dp

    ShoppingHubTheme(darkTheme = isDarkTheme) {
        val colors = LinearTheme.colors
        val statusDotColor = when {
            isSyncing -> colors.blue
            uiState.platformNeedsRelogin.isNotEmpty() -> colors.amber
            uiState.metrics.pendingPickupCount > 0 -> colors.amber
            (uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled) || instantCaptureActive -> colors.mint
            else -> colors.mutedInk
        }
        val statusDotActive = isSyncing ||
            uiState.platformNeedsRelogin.isNotEmpty() ||
            uiState.metrics.pendingPickupCount > 0 ||
            (uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled) ||
            instantCaptureActive

        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.canvasBg),
        ) {
            if (useRail) {
                LinearSideNavRail(
                    tabs = tabs,
                    selectedIndex = selectedTab,
                    onSelect = { selectedTab = it },
                    onAddClick = {
                        editorOrderId = null
                        showOrderEditor = true
                    },
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                Scaffold(
                    containerColor = colors.canvasBg,
                    contentWindowInsets = WindowInsets.safeDrawing,
                    topBar = {
                        AppleLinearTopBar(
                            title = pageTitle,
                            statusText = syncSubtitle,
                            statusDotColor = statusDotColor,
                            statusDotActive = statusDotActive,
                            isSyncing = isSyncing,
                            isDarkTheme = isDarkTheme,
                            showAddButton = !useRail,
                            onStatusPillClick = {
                                when {
                                    uiState.platformNeedsRelogin.isNotEmpty() -> selectedTab = 2
                                    uiState.metrics.pendingPickupCount > 0 -> selectedTab = 0
                                    else -> selectedTab = 2
                                }
                            },
                            onToggleTheme = {
                                LinearHaptics.impact(view)
                                val next = !isDarkTheme
                                isDarkTheme = next
                                LinearThemePrefs.setDarkTheme(context, next)
                            },
                            onCaptureClipboard = {
                                LinearHaptics.tick(view)
                                captureFromClipboardAction()
                            },
                            onImportScreenshot = {
                                LinearHaptics.tick(view)
                                showScreenshotImportDialog = true
                            },
                            onImportCsv = {
                                LinearHaptics.tick(view)
                                importPicker.launch(CSV_MIME_TYPES)
                            },
                            onAddOrder = {
                                LinearHaptics.impact(view)
                                editorOrderId = null
                                showOrderEditor = true
                            },
                        )
                    },
                ) { padding ->
                    AnimatedContent(
                        targetState = selectedTab,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding),
                        transitionSpec = {
                            val direction = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(
                                animationSpec = tween(260),
                                initialOffsetX = { fullWidth -> direction * (fullWidth / 10) },
                            ) + fadeIn(tween(240)))
                                .togetherWith(
                                    slideOutHorizontally(
                                        animationSpec = tween(200),
                                        targetOffsetX = { fullWidth -> -direction * (fullWidth / 12) },
                                    ) + fadeOut(tween(150)),
                                )
                        },
                        label = "tabTransition",
                    ) { tab ->
                        when (tab) {
                            0 -> DashboardScreen(
                                metrics = uiState.metrics,
                                viewMetrics = uiState.dashboardViewMetrics,
                                platformOrderCounts = uiState.platformOrderCounts,
                                filteredOrders = uiState.dashboardFilteredOrders,
                                selectedPlatform = uiState.dashboardPlatform,
                                selectedStatus = uiState.dashboardStatus,
                                connectedPlatforms = uiState.connectedPlatforms,
                                platformNeedsRelogin = uiState.platformNeedsRelogin,
                                activeSyncPlatforms = uiState.activeSyncPlatforms,
                                backgroundSyncEnabled = uiState.backgroundSyncEnabled,
                                orderMaxAgeDays = uiState.orderMaxAgeDays,
                                userPhone = uiState.trackingConfig.userPhone,
                                bottomOverlayPadding = bottomOverlayPadding,
                                onPlatformSelected = viewModel::setDashboardPlatform,
                                onStatusSelected = viewModel::setDashboardStatus,
                                onSelectOrderMaxAgeDays = viewModel::setOrderMaxAgeDays,
                                onImport = { importPicker.launch(CSV_MIME_TYPES) },
                                onImportScreenshot = { showScreenshotImportDialog = true },
                                onCaptureClipboard = captureFromClipboardAction,
                                onRefreshAllTracking = {
                                    viewModel.refreshAllShippingTracking { message ->
                                        scope.launch { snackbarHostState.showSnackbar(message) }
                                    }
                                },
                                onSyncAllNow = {
                                    viewModel.syncAllPlatformsNow()
                                    scope.launch { snackbarHostState.showSnackbar("已触发全部已连接平台后台同步") }
                                },
                                onConnectPlatform = { platform ->
                                    webOrderReader.launch(PlatformWebActivity.createIntent(context, platform))
                                },
                                onOpenSyncSettings = { selectedTab = 2 },
                                onOpenPhoneLookup = { showPhoneLookupDialog = true },
                                onOpenPickupCodeLookup = {
                                    pickupCodeLookupResult = null
                                    showPickupCodeDialog = true
                                },
                                onNavigateToOrders = {
                                    viewModel.navigateFilterToOrders(uiState.dashboardPlatform, uiState.dashboardStatus)
                                    selectedTab = 1
                                },
                                onMarkPickedUp = { order ->
                                    LinearHaptics.confirm(view)
                                    viewModel.updateOrderStatus(
                                        orderId = order.id,
                                        newStatus = OrderStatus.DELIVERED,
                                        eventDescription = "已取件签收",
                                    ) { updated ->
                                        if (updated) {
                                            scope.launch { snackbarHostState.showSnackbar("已标记为已签收") }
                                        }
                                    }
                                },
                                onCopied = { message -> scope.launch { snackbarHostState.showSnackbar(message) } },
                                onOrderClick = { selectedOrderId = it.id },
                            )
                            1 -> OrdersScreen(
                                filteredOrders = uiState.ordersFilteredList,
                                filteredAmountFen = uiState.ordersFilteredAmountFen,
                                totalOrderCount = uiState.orders.size,
                                searchQuery = uiState.ordersSearchQuery,
                                selectedPlatform = uiState.ordersPlatform,
                                selectedStatus = uiState.ordersStatus,
                                sortOption = uiState.ordersSort,
                                bottomOverlayPadding = bottomOverlayPadding,
                                onSearchQueryChange = viewModel::setOrdersSearchQuery,
                                onPlatformSelected = viewModel::setOrdersPlatform,
                                onStatusSelected = viewModel::setOrdersStatus,
                                onSortChanged = viewModel::setOrdersSort,
                                onResetFilters = viewModel::clearOrdersFilters,
                                onImport = { importPicker.launch(CSV_MIME_TYPES) },
                                onImportScreenshot = { showScreenshotImportDialog = true },
                                onCopied = { message -> scope.launch { snackbarHostState.showSnackbar(message) } },
                                onOrderClick = { selectedOrderId = it.id },
                            )
                            else -> SettingsScreen(
                                metrics = uiState.metrics,
                                connectedPlatforms = uiState.connectedPlatforms,
                                platformSyncStatuses = uiState.platformSyncStatuses,
                                platformLastSyncAt = uiState.platformLastSyncAt,
                                platformNeedsRelogin = uiState.platformNeedsRelogin,
                                activeSyncPlatforms = uiState.activeSyncPlatforms,
                                backgroundSyncEnabled = uiState.backgroundSyncEnabled,
                                syncIntervalMs = uiState.syncIntervalMs,
                                orderMaxAgeDays = uiState.orderMaxAgeDays,
                                orderMaxCount = uiState.orderMaxCount,
                                totalStoredOrderCount = uiState.totalStoredOrderCount,
                                notificationCaptureEnabled = uiState.notificationCaptureEnabled,
                                notificationPermissionGranted = uiState.notificationPermissionGranted,
                                lastNotificationCapture = uiState.lastNotificationCapture,
                                accessibilityCaptureEnabled = uiState.accessibilityCaptureEnabled,
                                accessibilityServiceEnabled = uiState.accessibilityServiceEnabled,
                                lastAccessibilityCapture = uiState.lastAccessibilityCapture,
                                accessibilityCaptureCount = uiState.accessibilityCaptureCount,
                                trackingConfig = uiState.trackingConfig,
                                latestSampleTrackingNo = uiState.orders.firstNotNullOfOrNull {
                                    it.shipment?.trackingNo?.takeIf(String::isNotBlank)
                                }.orEmpty(),
                                appVersionName = appVersionName,
                                updateStatus = updateUiState.status,
                                isCheckingForUpdates = updateUiState.isChecking,
                                availableUpdateVersion = updateUiState.update?.versionName,
                                updateReleaseNotes = updateUiState.update?.releaseNotes.orEmpty(),
                                isDownloadingUpdate = updateUiState.isDownloading,
                                downloadProgressPercent = updateUiState.progressPercent,
                                isUpdateDownloaded = updateUiState.downloadedApkPath != null,
                                bottomOverlayPadding = bottomOverlayPadding,
                                onImport = { importPicker.launch(CSV_MIME_TYPES) },
                                onImportScreenshot = { showScreenshotImportDialog = true },
                                onExportOrders = { ordersExporter.launch("购齐订单导出.csv") },
                                onExportTemplate = { templateExporter.launch("购齐订单导入模板.csv") },
                                onConnectPlatform = { platform ->
                                    webOrderReader.launch(PlatformWebActivity.createIntent(context, platform))
                                },
                                onOpenPlatformPage = { platform ->
                                    webOrderReader.launch(PlatformWebActivity.createBrowseIntent(context, platform))
                                },
                                onSyncPlatformNow = { platform ->
                                    viewModel.syncPlatformNow(platform)
                                    scope.launch { snackbarHostState.showSnackbar("正在后台同步${platform.label}订单…") }
                                },
                                onSyncAllNow = {
                                    viewModel.syncAllPlatformsNow()
                                    scope.launch { snackbarHostState.showSnackbar("已启动全部已连接平台后台同步") }
                                },
                                onToggleBackgroundSync = viewModel::setBackgroundSyncEnabled,
                                onSelectSyncInterval = viewModel::setSyncIntervalMs,
                                onSelectOrderMaxAgeDays = viewModel::setOrderMaxAgeDays,
                                onSelectOrderMaxCount = viewModel::setOrderMaxCount,
                                onDisconnectPlatform = { platform ->
                                    viewModel.disconnectPlatform(platform)
                                    scope.launch { snackbarHostState.showSnackbar("已断开${platform.label}自动同步") }
                                },
                                onOpenNotificationSettings = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                    }.onFailure {
                                        scope.launch { snackbarHostState.showSnackbar("无法直接打开系统通知权限页，请在系统设置中搜索“通知使用权”") }
                                    }
                                },
                                onToggleNotificationCapture = viewModel::setNotificationCaptureEnabled,
                                onOpenAccessibilitySettings = {
                                    runCatching {
                                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                    }.onFailure {
                                        scope.launch { snackbarHostState.showSnackbar("无法直接打开系统无障碍页，请在系统设置中搜索“无障碍”") }
                                    }
                                },
                                onToggleAccessibilityCapture = viewModel::setAccessibilityCaptureEnabled,
                                onCaptureFromClipboard = captureFromClipboardAction,
                                onCaptureFromText = { text ->
                                    viewModel.captureFromText(text) { _, message ->
                                        scope.launch { snackbarHostState.showSnackbar(message) }
                                    }
                                },
                                onSaveTrackingConfig = { config ->
                                    viewModel.saveTrackingConfig(config)
                                    scope.launch { snackbarHostState.showSnackbar("快递查询 API 配置已保存") }
                                },
                                onTestTrackingConfig = { config, trackingNo, carrierName, cb ->
                                    viewModel.testTrackingConfig(config, trackingNo, carrierName, cb)
                                },
                                onOpenPhoneLookup = { showPhoneLookupDialog = true },
                                onCheckForUpdates = { checkForUpdates(force = true) },
                                onDownloadUpdate = ::downloadUpdate,
                                onInstallUpdate = ::installDownloadedUpdate,
                            )
                        }
                    }
                }

                // 窄屏：悬浮液态玻璃胶囊底栏叠放底部，滚动内容可从后方穿透
                if (!useRail) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(106.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        colors.canvasBg.copy(alpha = 0.72f),
                                        colors.canvasBg.copy(alpha = 0.94f),
                                    ),
                                ),
                            ),
                    )
                    FloatingGlassBottomBar(
                        tabs = tabs,
                        selectedIndex = selectedTab,
                        onSelect = { selectedTab = it },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }

                // 灵动全圆角玻璃胶囊通知浮条，位于悬浮底栏上方
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = if (useRail) 18.dp else 94.dp),
                ) { data ->
                    Surface(
                        modifier = Modifier
                            .padding(horizontal = 24.dp)
                            .fillMaxWidth(),
                        color = colors.glassBg,
                        border = appleGlassBorder(colors, accentBorder = colors.accentBright.copy(alpha = 0.45f)),
                        shape = CircleShape,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            LivePulseDot(color = colors.accentBright, active = true, size = 6.dp)
                            Text(
                                text = data.visuals.message,
                                color = colors.ink,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        selectedOrder?.let { order ->
            val openOrderWebFallback = {
                val trackingNo = order.shipment?.trackingNo.orEmpty()
                val carrier = order.shipment?.displayCarrier.orEmpty()
                context.startActivity(
                    PlatformWebActivity.createPlatformOrderLogisticsIntent(
                        context = context,
                        platform = order.platform,
                        orderId = order.id,
                        orderNumber = order.displayOrderNumber(),
                        trackingNo = trackingNo,
                        carrier = carrier,
                        preferDetailPage = order.shippingAddress.isNullOrBlank(),
                    ),
                )
            }
            OrderDetailDialog(
                order = order,
                isAutoEnriching = order.id in uiState.enrichingOrderIds,
                onDismiss = { selectedOrderId = null },
                onEdit = {
                    editorOrderId = order.id
                    selectedOrderId = null
                    showOrderEditor = true
                },
                onDelete = {
                    pendingDeleteId = order.id
                    selectedOrderId = null
                },
                onQuickStatusChange = { newStatus ->
                    LinearHaptics.tick(view)
                    viewModel.updateOrderStatus(
                        orderId = order.id,
                        newStatus = newStatus,
                        eventDescription = "状态更新为${newStatus.label}",
                    ) { updated ->
                        if (updated) {
                            scope.launch { snackbarHostState.showSnackbar("订单状态已更新为${newStatus.label}") }
                        }
                    }
                },
                onAutoEnrich = {
                    viewModel.autoEnrichOrder(order, force = false)
                },
                onRefreshTracking = {
                    viewModel.refreshOrderTracking(order) { success, message ->
                        if (!success && (message == "OPEN_WEB_FALLBACK" || message == "NO_API_CONFIG")) {
                            openOrderWebFallback()
                        } else {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (success) message else message,
                                )
                            }
                        }
                    }
                },
                onOpenWebLogistics = openOrderWebFallback,
                onCopied = { message ->
                    scope.launch { snackbarHostState.showSnackbar(message) }
                },
            )
        }

        if (showScreenshotImportDialog) {
            ScreenshotImportDialog(
                onDismiss = { showScreenshotImportDialog = false },
                onImportOrder = { importedOrder ->
                    viewModel.importScreenshotOrder(importedOrder) { saved, merged ->
                        showScreenshotImportDialog = false
                        val savedTitle = saved?.title.orEmpty()
                        val savedPlatform = saved?.platform?.label.orEmpty()
                        val tip = when {
                            saved == null -> "已退款或已取消订单不会导入"
                            merged -> "已将截图信息合并更新到「$savedTitle」"
                            else -> "已从截图导入 $savedPlatform 订单「$savedTitle」"
                        }
                        scope.launch { snackbarHostState.showSnackbar(tip) }
                    }
                },
            )
        }

        if (showOrderEditor) {
            OrderEditorDialog(
                order = editorOrder,
                existingOrders = uiState.orders,
                onDismiss = { showOrderEditor = false },
                onSave = { order ->
                    LinearHaptics.confirm(view)
                    viewModel.saveOrder(order) { saved ->
                        showOrderEditor = false
                        val tip = if (saved) "订单已保存" else "已退款或已取消订单不会导入"
                        scope.launch { snackbarHostState.showSnackbar(tip) }
                    }
                },
            )
        }

        if (showPhoneLookupDialog) {
            val activeShipmentCount = remember(uiState.orders) {
                uiState.orders.count { !it.status.isTerminal && !it.shipment?.trackingNo.isNullOrBlank() }
            }
            PhoneExpressLookupDialog(
                initialPhone = uiState.trackingConfig.userPhone,
                activeShipmentCount = activeShipmentCount,
                apiConfigured = uiState.trackingConfig.isConfigured(),
                onDismiss = { showPhoneLookupDialog = false },
                onSavePhone = { phone ->
                    viewModel.saveUserPhone(phone)
                    val tail = if (phone.length >= 4) "（已同步尾号 ${phone.takeLast(4)}）" else ""
                    scope.launch { snackbarHostState.showSnackbar("个人手机号已保存$tail") }
                },
                onRefreshApiAll = {
                    showPhoneLookupDialog = false
                    viewModel.refreshAllShippingTracking { message ->
                        scope.launch { snackbarHostState.showSnackbar(message) }
                    }
                },
                onOpenChannel = { channel, phone ->
                    showPhoneLookupDialog = false
                    context.startActivity(
                        PlatformWebActivity.createPhoneCarrierLookupIntent(
                            context = context,
                            carrierName = channel.name,
                            lookupUrl = channel.url,
                            userPhone = phone.ifBlank { uiState.trackingConfig.userPhone },
                        ),
                    )
                },
            )
        }

        if (showPickupCodeDialog) {
            PickupCodeLookupDialog(
                orders = uiState.shipmentLookupOrders,
                apiConfigured = uiState.trackingConfig.isConfigured(),
                isQuerying = pickupCodeLookupLoading,
                result = pickupCodeLookupResult,
                onDismiss = {
                    if (!pickupCodeLookupLoading) showPickupCodeDialog = false
                },
                onQuery = { trackingNo, carrierName, orderId ->
                    pickupCodeLookupLoading = true
                    pickupCodeLookupResult = null
                    viewModel.queryPickupCode(
                        trackingNo = trackingNo,
                        carrierName = carrierName,
                        targetOrderId = orderId,
                    ) { result ->
                        pickupCodeLookupLoading = false
                        pickupCodeLookupResult = result
                    }
                },
            )
        }

        pendingDelete?.let { order ->
            AlertDialog(
                onDismissRequest = { pendingDeleteId = null },
                containerColor = colors.sheetBg,
                titleContentColor = colors.ink,
                textContentColor = colors.secondaryInk,
                shape = RoundedCornerShape(22.dp),
                title = { Text("删除这笔订单？", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                text = { Text("${order.title}及其物流记录将从本机移除。", fontSize = 13.sp) },
                confirmButton = {
                    TextButton(onClick = {
                        LinearHaptics.confirm(view)
                        viewModel.deleteOrder(order.id) {
                            pendingDeleteId = null
                            scope.launch { snackbarHostState.showSnackbar("订单已删除") }
                        }
                    }) { Text("删除", color = colors.rose, fontWeight = FontWeight.SemiBold) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteId = null }) {
                        Text("取消", color = colors.mutedInk)
                    }
                },
            )
        }
    }
}

@Composable
private fun AppleLinearTopBar(
    title: String,
    statusText: String,
    statusDotColor: Color,
    statusDotActive: Boolean,
    isSyncing: Boolean,
    isDarkTheme: Boolean,
    showAddButton: Boolean,
    onStatusPillClick: () -> Unit,
    onToggleTheme: () -> Unit,
    onCaptureClipboard: () -> Unit,
    onImportScreenshot: () -> Unit,
    onImportCsv: () -> Unit,
    onAddOrder: () -> Unit,
) {
    val colors = LinearTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.chromeBg),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedContent(
                    targetState = title,
                    modifier = Modifier.weight(1f),
                    transitionSpec = {
                        fadeIn(tween(180)).togetherWith(fadeOut(tween(140)))
                    },
                    label = "topBarTitle",
                ) { text ->
                    Text(
                        text = text,
                        color = colors.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 23.sp,
                        letterSpacing = (-0.6).sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TopBarCircleChip(
                        icon = Icons.Filled.ContentPasteSearch,
                        contentDescription = "识别剪切板快递",
                        tint = colors.accentBright,
                        onClick = onCaptureClipboard,
                    )
                    TopBarCircleChip(
                        icon = Icons.Filled.AddPhotoAlternate,
                        contentDescription = "截图导入订单",
                        tint = colors.amber,
                        onClick = onImportScreenshot,
                    )
                    TopBarCircleChip(
                        icon = Icons.Filled.UploadFile,
                        contentDescription = "导入 CSV",
                        tint = colors.secondaryInk,
                        onClick = onImportCsv,
                    )
                    TopBarThemeToggleChip(
                        isDarkTheme = isDarkTheme,
                        onClick = onToggleTheme,
                    )
                    if (showAddButton) {
                        val addSource = remember { MutableInteractionSource() }
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .linearPressScale(interactionSource = addSource, pressedScale = 0.90f)
                                .clip(CircleShape)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(colors.accent.copy(alpha = 0.96f), colors.accent),
                                    ),
                                )
                                .border(1.dp, Color.White.copy(alpha = 0.25f), CircleShape)
                                .clickable(
                                    interactionSource = addSource,
                                    indication = null,
                                    onClick = onAddOrder,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = "新增订单",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // 自适应弹性形变的灵动状态胶囊
            DynamicStatusPill(
                text = statusText,
                dotColor = statusDotColor,
                isActive = statusDotActive,
                isSyncing = isSyncing,
                onClick = onStatusPillClick,
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.border),
        )
    }
}

@Composable
private fun TopBarCircleChip(
    icon: ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
) {
    val colors = LinearTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(34.dp)
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.90f)
            .clip(CircleShape)
            .background(colors.glassBg)
            .border(appleGlassBorder(colors), CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(16.dp),
        )
    }
}

@Composable
private fun TopBarThemeToggleChip(
    isDarkTheme: Boolean,
    onClick: () -> Unit,
) {
    val colors = LinearTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .size(34.dp)
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.90f)
            .clip(CircleShape)
            .background(colors.glassBg)
            .border(appleGlassBorder(colors), CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = isDarkTheme,
            transitionSpec = {
                (scaleIn(initialScale = 0.6f, animationSpec = LinearTokens.SpringBouncy) + fadeIn(tween(150)))
                    .togetherWith(scaleOut(targetScale = 0.6f) + fadeOut(tween(120)))
            },
            label = "themeIcon",
        ) { dark ->
            Icon(
                imageVector = if (dark) Icons.Filled.LightMode else Icons.Filled.DarkMode,
                contentDescription = if (dark) "切换为浅色主题" else "切换为深色主题",
                tint = if (dark) colors.amber else colors.accentBright,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private val CSV_MIME_TYPES = arrayOf(
    "text/csv",
    "text/comma-separated-values",
    "text/plain",
    "application/csv",
    "application/vnd.ms-excel",
)
