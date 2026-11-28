package com.example.shoppinghub

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentPasteSearch
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.shoppinghub.data.importer.OrderCsvImporter
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.ShoppingHubViewModel
import com.example.shoppinghub.ui.components.OrderDetailDialog
import com.example.shoppinghub.ui.components.OrderEditorDialog
import com.example.shoppinghub.ui.components.readPlainClipboard
import com.example.shoppinghub.ui.screens.DashboardScreen
import com.example.shoppinghub.ui.screens.OrdersScreen
import com.example.shoppinghub.ui.screens.SettingsScreen
import com.example.shoppinghub.ui.theme.AppColors
import com.example.shoppinghub.ui.theme.ShoppingHubTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ShoppingHubApp() }
    }
}

private data class NavTabSpec(
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ShoppingHubApp(
    viewModel: ShoppingHubViewModel = viewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val useRail = screenWidthDp >= 640

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorOrderId by rememberSaveable { mutableStateOf<String?>(null) }
    var showOrderEditor by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    var requestedNotificationPerm by rememberSaveable { mutableStateOf(false) }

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
                snackbarHostState.showSnackbar("${connectedPlatform.label}已连接，后台正在实时自动同步")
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

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onAppResumed()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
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
        NavTabSpec("首页", Icons.Filled.Home, uiState.metrics.pendingPickupCount),
        NavTabSpec("订单", Icons.AutoMirrored.Filled.List, uiState.metrics.activeInProgressCount),
        NavTabSpec("设置", Icons.Filled.Settings, uiState.platformNeedsRelogin.size),
    )

    val pageTitle = when (selectedTab) {
        0 -> "首页"
        1 -> "全部订单"
        else -> "设置"
    }
    val instantCaptureActive = uiState.accessibilityServiceEnabled && uiState.accessibilityCaptureEnabled
    val syncSubtitle = when {
        uiState.activeSyncPlatforms.size > 1 ->
            "正在并行同步 ${uiState.activeSyncPlatforms.joinToString("、") { it.label }}…"
        uiState.activeSyncPlatforms.size == 1 ->
            "正在同步 ${uiState.activeSyncPlatforms.first().label}…"
        uiState.platformNeedsRelogin.isNotEmpty() -> "${uiState.platformNeedsRelogin.size} 个平台登录已过期"
        uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled && instantCaptureActive ->
            "自动导入与网页同步已开启"
        uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled ->
            "网页同步已开启（${uiState.connectedPlatforms.size} 个平台）"
        instantCaptureActive -> "自动导入新订单已开启"
        uiState.connectedPlatforms.isNotEmpty() -> "后台同步已暂停"
        else -> "多平台订单与物流聚合"
    }
    val statusDotColor = when {
        uiState.activeSyncPlatforms.isNotEmpty() -> AppColors.Blue
        uiState.platformNeedsRelogin.isNotEmpty() -> AppColors.Amber
        (uiState.connectedPlatforms.isNotEmpty() && uiState.backgroundSyncEnabled) || instantCaptureActive -> AppColors.Mint
        else -> AppColors.MutedInk
    }

    ShoppingHubTheme {
        Row(Modifier.fillMaxSize().background(AppColors.CanvasBg)) {
            if (useRail) {
                NavigationRail(
                    containerColor = Color.White,
                    header = {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(top = 8.dp, bottom = 12.dp),
                        ) {
                            FloatingActionButton(
                                onClick = {
                                    editorOrderId = null
                                    showOrderEditor = true
                                },
                                containerColor = AppColors.Blue,
                                contentColor = Color.White,
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Icon(Icons.Filled.Add, contentDescription = "新增订单")
                            }
                        }
                    },
                    modifier = Modifier.fillMaxHeight(),
                ) {
                    tabs.forEachIndexed { index, spec ->
                        NavigationRailItem(
                            selected = selectedTab == index,
                            onClick = { selectedTab = index },
                            icon = { NavTabIcon(spec) },
                            label = { Text(spec.label, fontSize = 11.sp) },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                }
            }

            Scaffold(
                containerColor = AppColors.CanvasBg,
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    Column {
                        TopAppBar(
                            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White),
                            title = {
                                Column {
                                    Text(pageTitle, fontWeight = FontWeight.Bold, color = AppColors.Ink, fontSize = 18.sp)
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Box(Modifier.size(6.dp).clip(CircleShape).background(statusDotColor))
                                        Text(syncSubtitle, fontSize = 11.sp, color = AppColors.MutedInk)
                                    }
                                }
                            },
                            actions = {
                                IconButton(onClick = captureFromClipboardAction) {
                                    Icon(Icons.Filled.ContentPasteSearch, contentDescription = "识别剪切板快递", tint = AppColors.Blue)
                                }
                                IconButton(onClick = { importPicker.launch(CSV_MIME_TYPES) }) {
                                    Icon(Icons.Filled.UploadFile, contentDescription = "导入 CSV", tint = AppColors.SecondaryInk)
                                }
                                if (!useRail) {
                                    IconButton(onClick = {
                                        editorOrderId = null
                                        showOrderEditor = true
                                    }) {
                                        Icon(Icons.Filled.Add, contentDescription = "新增订单", tint = AppColors.Ink)
                                    }
                                }
                            },
                        )
                        HorizontalDivider(color = AppColors.CardBorder)
                    }
                },
                bottomBar = {
                    if (!useRail) {
                        Column {
                            HorizontalDivider(color = AppColors.CardBorder)
                            NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                                tabs.forEachIndexed { index, spec ->
                                    NavigationBarItem(
                                        selected = selectedTab == index,
                                        onClick = { selectedTab = index },
                                        icon = { NavTabIcon(spec) },
                                        label = { Text(spec.label, fontSize = 11.sp) },
                                    )
                                }
                            }
                        }
                    }
                },
            ) { padding ->
                when (selectedTab) {
                    0 -> DashboardScreen(
                        metrics = uiState.metrics,
                        filteredOrders = uiState.dashboardFilteredOrders,
                        selectedPlatform = uiState.dashboardPlatform,
                        selectedStatus = uiState.dashboardStatus,
                        connectedPlatforms = uiState.connectedPlatforms,
                        platformNeedsRelogin = uiState.platformNeedsRelogin,
                        activeSyncPlatforms = uiState.activeSyncPlatforms,
                        backgroundSyncEnabled = uiState.backgroundSyncEnabled,
                        onPlatformSelected = viewModel::setDashboardPlatform,
                        onStatusSelected = viewModel::setDashboardStatus,
                        onImport = { importPicker.launch(CSV_MIME_TYPES) },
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
                        onNavigateToOrders = {
                            viewModel.navigateFilterToOrders(uiState.dashboardPlatform, uiState.dashboardStatus)
                            selectedTab = 1
                        },
                        onMarkPickedUp = { order ->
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
                        modifier = Modifier.padding(padding),
                    )
                    1 -> OrdersScreen(
                        filteredOrders = uiState.ordersFilteredList,
                        filteredAmountFen = uiState.ordersFilteredAmountFen,
                        totalOrderCount = uiState.orders.size,
                        searchQuery = uiState.ordersSearchQuery,
                        selectedPlatform = uiState.ordersPlatform,
                        selectedStatus = uiState.ordersStatus,
                        sortOption = uiState.ordersSort,
                        onSearchQueryChange = viewModel::setOrdersSearchQuery,
                        onPlatformSelected = viewModel::setOrdersPlatform,
                        onStatusSelected = viewModel::setOrdersStatus,
                        onSortChanged = viewModel::setOrdersSort,
                        onResetFilters = viewModel::clearOrdersFilters,
                        onImport = { importPicker.launch(CSV_MIME_TYPES) },
                        onCopied = { message -> scope.launch { snackbarHostState.showSnackbar(message) } },
                        onOrderClick = { selectedOrderId = it.id },
                        modifier = Modifier.padding(padding),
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
                        onImport = { importPicker.launch(CSV_MIME_TYPES) },
                        onExportOrders = { ordersExporter.launch("购齐订单导出.csv") },
                        onExportTemplate = { templateExporter.launch("购齐订单导入模板.csv") },
                        onConnectPlatform = { platform ->
                            webOrderReader.launch(PlatformWebActivity.createIntent(context, platform))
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
                        modifier = Modifier.padding(padding),
                    )
                }
            }
        }

        selectedOrder?.let { order ->
            OrderDetailDialog(
                order = order,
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
                onRefreshTracking = {
                    viewModel.refreshOrderTracking(order) { success, message ->
                        if (!success && message == "NO_API_CONFIG") {
                            val trackingNo = order.shipment?.trackingNo.orEmpty()
                            if (trackingNo.isNotBlank()) {
                                context.startActivity(
                                    PlatformWebActivity.createTrackingLookupIntent(context, order.platform, trackingNo),
                                )
                            }
                        } else {
                            scope.launch {
                                snackbarHostState.showSnackbar(
                                    if (success) "物流已更新：$message" else message,
                                )
                            }
                        }
                    }
                },
                onCopied = { message ->
                    scope.launch { snackbarHostState.showSnackbar(message) }
                },
            )
        }

        if (showOrderEditor) {
            OrderEditorDialog(
                order = editorOrder,
                existingOrders = uiState.orders,
                onDismiss = { showOrderEditor = false },
                onSave = { order ->
                    viewModel.saveOrder(order) {
                        showOrderEditor = false
                        scope.launch { snackbarHostState.showSnackbar("订单已保存") }
                    }
                },
            )
        }

        pendingDelete?.let { order ->
            AlertDialog(
                onDismissRequest = { pendingDeleteId = null },
                title = { Text("删除这笔订单？") },
                text = { Text("${order.title}及其物流记录将从本机移除。") },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.deleteOrder(order.id) {
                            pendingDeleteId = null
                            scope.launch { snackbarHostState.showSnackbar("订单已删除") }
                        }
                    }) { Text("删除", color = AppColors.Rose) }
                },
                dismissButton = { TextButton(onClick = { pendingDeleteId = null }) { Text("取消") } },
            )
        }
    }
}

@Composable
private fun NavTabIcon(spec: NavTabSpec) {
    if (spec.badgeCount > 0) {
        BadgedBox(
            badge = {
                Badge(containerColor = AppColors.Amber, contentColor = Color.White) {
                    Text(if (spec.badgeCount > 99) "99+" else "${spec.badgeCount}", fontSize = 10.sp)
                }
            },
        ) {
            Icon(imageVector = spec.icon, contentDescription = spec.label)
        }
    } else {
        Icon(imageVector = spec.icon, contentDescription = spec.label)
    }
}

private val CSV_MIME_TYPES = arrayOf(
    "text/csv",
    "text/comma-separated-values",
    "text/plain",
    "application/csv",
    "application/vnd.ms-excel",
)
