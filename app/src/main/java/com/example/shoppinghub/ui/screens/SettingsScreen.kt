package com.example.shoppinghub.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.integration.BuyerOrderAccess
import com.example.shoppinghub.data.integration.PlatformIntegrationCatalog
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.DashboardMetrics
import com.example.shoppinghub.data.model.PlatformBreakdown
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.data.tracking.ExpressPhoneLookup
import com.example.shoppinghub.data.tracking.ExpressTrackingConfig
import com.example.shoppinghub.data.tracking.ExpressTrackingProvider
import com.example.shoppinghub.ui.components.AppleIconBadge
import com.example.shoppinghub.ui.components.AppleSegmentedControl
import com.example.shoppinghub.ui.components.DashboardPanel
import com.example.shoppinghub.ui.components.LinearButton
import com.example.shoppinghub.ui.components.LinearCard
import com.example.shoppinghub.ui.components.LinearFilterPill
import com.example.shoppinghub.ui.components.LinearGhostButton
import com.example.shoppinghub.ui.components.LivePulseDot
import com.example.shoppinghub.ui.components.SpinningSyncIcon
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.LinearTokens
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.platformColor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SyncTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Composable
fun SettingsScreen(
    metrics: DashboardMetrics,
    connectedPlatforms: Set<ShoppingPlatform>,
    platformSyncStatuses: Map<ShoppingPlatform, String>,
    platformLastSyncAt: Map<ShoppingPlatform, Long>,
    platformNeedsRelogin: Set<ShoppingPlatform>,
    activeSyncPlatforms: Set<ShoppingPlatform>,
    backgroundSyncEnabled: Boolean,
    syncIntervalMs: Long,
    orderMaxAgeDays: Int,
    orderMaxCount: Int,
    totalStoredOrderCount: Int,
    notificationCaptureEnabled: Boolean,
    notificationPermissionGranted: Boolean,
    lastNotificationCapture: String,
    accessibilityCaptureEnabled: Boolean,
    accessibilityServiceEnabled: Boolean,
    lastAccessibilityCapture: String,
    accessibilityCaptureCount: Int,
    trackingConfig: ExpressTrackingConfig,
    latestSampleTrackingNo: String = "",
    appVersionName: String = "",
    updateStatus: String = "尚未检查",
    isCheckingForUpdates: Boolean = false,
    availableUpdateVersion: String? = null,
    updateReleaseNotes: String = "",
    isDownloadingUpdate: Boolean = false,
    downloadProgressPercent: Int? = null,
    isUpdateDownloaded: Boolean = false,
    splashAnimEnabled: Boolean = true,
    bottomOverlayPadding: Dp = 16.dp,
    onToggleSplashAnim: (Boolean) -> Unit = {},
    onReplaySplashAnim: () -> Unit = {},
    onImport: () -> Unit,
    onImportScreenshot: () -> Unit = {},
    onExportOrders: () -> Unit,
    onExportTemplate: () -> Unit,
    onConnectPlatform: (ShoppingPlatform) -> Unit,
    onOpenPlatformPage: (ShoppingPlatform) -> Unit,
    onSyncPlatformNow: (ShoppingPlatform) -> Unit,
    onSyncAllNow: () -> Unit,
    onToggleBackgroundSync: (Boolean) -> Unit,
    onSelectSyncInterval: (Long) -> Unit,
    onSelectOrderMaxAgeDays: (Int) -> Unit,
    onSelectOrderMaxCount: (Int) -> Unit,
    onDisconnectPlatform: (ShoppingPlatform) -> Unit,
    onOpenNotificationSettings: () -> Unit,
    onToggleNotificationCapture: (Boolean) -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onToggleAccessibilityCapture: (Boolean) -> Unit,
    onCaptureFromClipboard: () -> Unit,
    onCaptureFromText: (String) -> Unit,
    onSaveTrackingConfig: (ExpressTrackingConfig) -> Unit,
    onTestTrackingConfig: (ExpressTrackingConfig, String, String, (Boolean, String) -> Unit) -> Unit = { _, _, _, cb ->
        cb(false, "暂不支持测试")
    },
    onOpenPhoneLookup: () -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onDownloadUpdate: () -> Unit = {},
    onInstallUpdate: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    var showApiCatalog by remember { mutableStateOf(false) }
    var showTrackingConfigDialog by remember { mutableStateOf(false) }
    var showPasteCaptureDialog by remember { mutableStateOf(false) }
    var showCustomCountDialog by remember { mutableStateOf(false) }
    val realBreakdownMap = remember(metrics.realPlatformBreakdowns) {
        metrics.realPlatformBreakdowns.associateBy(PlatformBreakdown::platform)
    }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isMedium = screenWidthDp >= 720

    val switchColors = SwitchDefaults.colors(
        checkedThumbColor = Color.White,
        checkedTrackColor = colors.accent,
        uncheckedThumbColor = colors.mutedInk,
        uncheckedTrackColor = colors.surfacePressed,
        uncheckedBorderColor = colors.borderStrong,
    )

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.ink,
        unfocusedTextColor = colors.ink,
        focusedBorderColor = colors.accentBright,
        unfocusedBorderColor = colors.borderStrong,
        focusedLabelColor = colors.accentBright,
        unfocusedLabelColor = colors.mutedInk,
        cursorColor = colors.accentBright,
    )

    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                top = 14.dp,
                end = 16.dp,
                bottom = 14.dp + bottomOverlayPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 系统运行状态概览
        if (isMedium) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SystemStatusTile(
                    icon = Icons.Filled.Bolt,
                    title = "下单自动导入",
                    value = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) "已开启" else if (accessibilityServiceEnabled) "已暂停" else "未开启",
                    hint = if (accessibilityCaptureCount > 0) "已自动导入 $accessibilityCaptureCount 笔" else "免登录读购物软件",
                    accent = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) colors.mint else colors.amber,
                    active = accessibilityServiceEnabled && accessibilityCaptureEnabled,
                    onClick = onOpenAccessibilitySettings,
                    modifier = Modifier.weight(1f),
                )
                SystemStatusTile(
                    icon = Icons.Filled.Sync,
                    title = "网页订单同步",
                    value = if (backgroundSyncEnabled) "已开启" else "已暂停",
                    hint = "已连 ${connectedPlatforms.size}/5 平台",
                    accent = if (backgroundSyncEnabled && connectedPlatforms.isNotEmpty()) colors.mint else colors.blue,
                    active = backgroundSyncEnabled && connectedPlatforms.isNotEmpty(),
                    onClick = if (connectedPlatforms.isNotEmpty()) onSyncAllNow else ({}),
                    modifier = Modifier.weight(1f),
                )
                SystemStatusTile(
                    icon = Icons.Filled.NotificationsActive,
                    title = "快递通知识别",
                    value = if (notificationPermissionGranted) "已授权" else "待授权",
                    hint = if (notificationCaptureEnabled) "自动识别取件码" else "已关闭",
                    accent = if (notificationPermissionGranted) colors.mint else colors.amber,
                    active = notificationPermissionGranted && notificationCaptureEnabled,
                    onClick = onOpenNotificationSettings,
                    modifier = Modifier.weight(1f),
                )
                SystemStatusTile(
                    icon = Icons.Filled.LocalShipping,
                    title = "物流查询方式",
                    value = if (trackingConfig.isConfigured()) "接口查询" else "网页查询",
                    hint = trackingConfig.provider.label,
                    accent = if (trackingConfig.isConfigured()) colors.blue else colors.mutedInk,
                    active = trackingConfig.isConfigured(),
                    onClick = { showTrackingConfigDialog = true },
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SystemStatusTile(
                        icon = Icons.Filled.Bolt,
                        title = "下单自动导入",
                        value = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) "已开启" else if (accessibilityServiceEnabled) "已暂停" else "未开启",
                        hint = if (accessibilityCaptureCount > 0) "已自动导入 $accessibilityCaptureCount 笔" else "免登录读购物软件",
                        accent = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) colors.mint else colors.amber,
                        active = accessibilityServiceEnabled && accessibilityCaptureEnabled,
                        onClick = onOpenAccessibilitySettings,
                        modifier = Modifier.weight(1f),
                    )
                    SystemStatusTile(
                        icon = Icons.Filled.Sync,
                        title = "网页订单同步",
                        value = if (backgroundSyncEnabled) "已开启" else "已暂停",
                        hint = "已连 ${connectedPlatforms.size}/5 平台",
                        accent = if (backgroundSyncEnabled && connectedPlatforms.isNotEmpty()) colors.mint else colors.blue,
                        active = backgroundSyncEnabled && connectedPlatforms.isNotEmpty(),
                        onClick = if (connectedPlatforms.isNotEmpty()) onSyncAllNow else ({}),
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SystemStatusTile(
                        icon = Icons.Filled.NotificationsActive,
                        title = "快递通知识别",
                        value = if (notificationPermissionGranted) "已授权" else "待授权",
                        hint = if (notificationCaptureEnabled) "自动识别取件码" else "已关闭",
                        accent = if (notificationPermissionGranted) colors.mint else colors.amber,
                        active = notificationPermissionGranted && notificationCaptureEnabled,
                        onClick = onOpenNotificationSettings,
                        modifier = Modifier.weight(1f),
                    )
                    SystemStatusTile(
                        icon = Icons.Filled.LocalShipping,
                        title = "物流查询方式",
                        value = if (trackingConfig.isConfigured()) "接口查询" else "网页查询",
                        hint = trackingConfig.provider.label,
                        accent = if (trackingConfig.isConfigured()) colors.blue else colors.mutedInk,
                        active = trackingConfig.isConfigured(),
                        onClick = { showTrackingConfigDialog = true },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        val displayScopePanel: @Composable (Modifier) -> Unit = { panelModifier ->
            val ageOptions = listOf(
                7 to "近7天",
                30 to "近30天",
                90 to "近3个月",
                180 to "近半年",
                365 to "近1年",
                0 to "全部时间",
            )
            val countOptions = listOf(
                20 to "前20个",
                50 to "前50个",
                100 to "前100个",
                200 to "前200个",
                500 to "前500个",
                0 to "不限数量",
            )
            val isCustomCount = countOptions.none { it.first == orderMaxCount }
            DashboardPanel(
                title = "订单显示与同步范围",
                subtitle = if (totalStoredOrderCount > metrics.totalCount) {
                    "当前展示 ${metrics.totalCount} 笔 / 本地共 $totalStoredOrderCount 笔 · 超出范围的久远订单自动跳过"
                } else {
                    "仅识别并展示设定范围内的订单，跳过久远旧单加速同步"
                },
                modifier = panelModifier,
            ) {
                Text("显示与同步时间范围", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ageOptions.forEach { (days, label) ->
                        LinearFilterPill(
                            label = label,
                            selected = orderMaxAgeDays == days,
                            accentColor = colors.accentBright,
                            onClick = { onSelectOrderMaxAgeDays(days) },
                        )
                    }
                }
                Text("显示与单轮同步前多少个", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    countOptions.forEach { (count, label) ->
                        LinearFilterPill(
                            label = label,
                            selected = orderMaxCount == count,
                            accentColor = colors.accentBright,
                            onClick = { onSelectOrderMaxCount(count) },
                        )
                    }
                    if (isCustomCount && orderMaxCount > 0) {
                        LinearFilterPill(
                            label = "前${orderMaxCount}个(自定义)",
                            selected = true,
                            accentColor = colors.accentBright,
                            onClick = { showCustomCountDialog = true },
                        )
                    }
                    LinearFilterPill(
                        label = "自定义…",
                        selected = false,
                        accentColor = colors.accentBright,
                        onClick = { showCustomCountDialog = true },
                    )
                }
            }
        }

        val syncMatrixPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            DashboardPanel(
                title = "网页登录同步历史订单",
                subtitle = "进入应用自动扫描 · 打开购齐时并行扫描已连接平台订单与物流",
                action = {
                    Switch(
                        checked = backgroundSyncEnabled,
                        onCheckedChange = { enabled ->
                            LinearHaptics.tick(view)
                            onToggleBackgroundSync(enabled)
                        },
                        colors = switchColors,
                    )
                },
                modifier = panelModifier,
            ) {
                if (connectedPlatforms.isNotEmpty()) {
                    LinearGhostButton(
                        onClick = onSyncAllNow,
                        accentBorder = colors.accentBright.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SpinningSyncIcon(
                            isSpinning = activeSyncPlatforms.isNotEmpty(),
                            tint = colors.accentBright,
                            size = 15.dp,
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(
                            "并行同步全部已连接平台（${connectedPlatforms.size} 个）",
                            color = colors.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                // Apple Inset Grouped 分组列表容器
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceSubtle)
                        .border(1.dp, colors.border, RoundedCornerShape(14.dp)),
                ) {
                    ShoppingPlatform.syncablePlatforms.forEachIndexed { index, platform ->
                        val connected = platform in connectedPlatforms
                        val needsRelogin = platform in platformNeedsRelogin
                        val isSyncing = platform in activeSyncPlatforms
                        val realStats = realBreakdownMap[platform]
                        val realCount = realStats?.orderCount ?: 0
                        val realAmountFen = realStats?.totalAmountFen ?: 0L
                        val statusText = platformSyncStatuses[platform]
                            ?: if (connected) "已连接，进入软件时自动扫描" else "未连接"
                        val statusColor = when {
                            needsRelogin -> colors.amber
                            isSyncing -> colors.blue
                            connected -> colors.mint
                            else -> colors.mutedInk
                        }
                        val lastSyncAt = platformLastSyncAt[platform] ?: 0L
                        val accent = platformColor(platform, colors.isDark)

                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(accent.copy(alpha = if (colors.isDark) 0.18f else 0.14f))
                                        .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(8.dp)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        platform.label.take(1),
                                        color = accent,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                    )
                                }
                                Spacer(Modifier.width(9.dp))
                                Text(
                                    platform.label,
                                    color = colors.ink,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                if (isSyncing) {
                                    SpinningSyncIcon(isSpinning = true, tint = statusColor, size = 13.dp)
                                    Spacer(Modifier.width(5.dp))
                                } else if (connected && !needsRelogin) {
                                    LivePulseDot(color = statusColor, active = backgroundSyncEnabled, size = 5.dp)
                                    Spacer(Modifier.width(5.dp))
                                }
                                Text(
                                    statusText,
                                    color = statusColor,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(Modifier.padding(start = 35.dp)) {
                                val statsSummary = if (realCount > 0) {
                                    "已同步 $realCount 笔 · ¥${realAmountFen.toYuan()}"
                                } else {
                                    "暂无已同步订单"
                                }
                                val timeText = if (connected && lastSyncAt > 0L) {
                                    val formattedSync = Instant.ofEpochMilli(lastSyncAt)
                                        .atZone(ZoneId.systemDefault())
                                        .format(SyncTimeFormatter)
                                    " · 上次同步 $formattedSync"
                                } else {
                                    ""
                                }
                                Text(
                                    "$statsSummary$timeText",
                                    color = colors.mutedInk,
                                    fontSize = 11.sp,
                                    style = TabularNumberStyle,
                                    modifier = Modifier.padding(top = 3.dp),
                                )
                                if (platform == ShoppingPlatform.PDD) {
                                    Text(
                                        "采用网页浏览器模式登录与同步，避免把手机端拼多多 App 挤下线。",
                                        color = colors.subtleInk,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                } else if (platform == ShoppingPlatform.DOUYIN) {
                                    Text(
                                        "抖音无独立网页个人订单中心，建议配合通知/剪贴板抓取获取物流与取件码。",
                                        color = colors.subtleInk,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                                val primaryActions: @Composable () -> Unit = {
                                    if (!connected) {
                                        LinearGhostButton(onClick = { onConnectPlatform(platform) }) {
                                            Text("登录开启同步", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        }
                                    } else if (needsRelogin) {
                                        LinearButton(onClick = { onConnectPlatform(platform) }) {
                                            Text("重新登录", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    } else {
                                        LinearGhostButton(onClick = { onSyncPlatformNow(platform) }) {
                                            Text("立即同步", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                        }
                                        LinearGhostButton(onClick = { onConnectPlatform(platform) }) {
                                            Text("重新登录", color = colors.secondaryInk, fontSize = 12.sp)
                                        }
                                    }
                                }
                                val browseAction: @Composable () -> Unit = {
                                    LinearGhostButton(onClick = { onOpenPlatformPage(platform) }) {
                                        Text("进入网页", color = colors.secondaryInk, fontSize = 12.sp)
                                    }
                                }
                                val disconnectAction: @Composable () -> Unit = {
                                    if (connected) {
                                        TextButton(onClick = { onDisconnectPlatform(platform) }) {
                                            Text("断开", color = colors.rose, fontSize = 12.sp)
                                        }
                                    }
                                }
                                BoxWithConstraints(Modifier.padding(top = 9.dp)) {
                                    when {
                                        maxWidth < 240.dp -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { primaryActions() }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                browseAction()
                                                if (connected) {
                                                    Spacer(Modifier.weight(1f))
                                                    disconnectAction()
                                                }
                                            }
                                        }
                                        maxWidth < 280.dp -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                                primaryActions()
                                                browseAction()
                                            }
                                            if (connected) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.End,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    disconnectAction()
                                                }
                                            }
                                        }
                                        else -> Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            primaryActions()
                                            browseAction()
                                            if (connected) {
                                                Spacer(Modifier.weight(1f))
                                                disconnectAction()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        if (index < ShoppingPlatform.syncablePlatforms.lastIndex) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(start = 47.dp)
                                    .height(1.dp)
                                    .background(colors.divider),
                            )
                        }
                    }
                }
            }
        }

        val instantCapturePanel: @Composable (Modifier) -> Unit = { panelModifier ->
            DashboardPanel(
                title = "买完自动导入订单（免登录）",
                subtitle = "在淘宝/京东/拼多多/抖音付款后自动保存订单",
                action = {
                    Switch(
                        checked = accessibilityCaptureEnabled,
                        onCheckedChange = { enabled ->
                            LinearHaptics.tick(view)
                            onToggleAccessibilityCapture(enabled)
                        },
                        colors = switchColors,
                    )
                },
                modifier = panelModifier,
            ) {
                Text(
                    when {
                        accessibilityServiceEnabled && accessibilityCaptureEnabled ->
                            "无障碍权限已开启（已累计自动导入 $accessibilityCaptureCount 笔）"
                        accessibilityServiceEnabled ->
                            "系统无障碍已开启，但自动导入开关已暂停"
                        else ->
                            "尚未开启“购齐下单即刻自动导入”无障碍服务，点击下方按钮前往开启"
                    },
                    color = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) colors.mint else colors.amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "下单前记录商品名称、规格和金额，付款成功瞬间自动加入“待发货”列表；之后打开订单详情或收到发货通知时会自动补齐单号与物流。",
                    color = colors.mutedInk,
                    fontSize = 12.sp,
                )
                if (lastAccessibilityCapture.isNotBlank()) {
                    Text("最近导入：$lastAccessibilityCapture", color = colors.secondaryInk, fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (accessibilityServiceEnabled) {
                        LinearGhostButton(onClick = onOpenAccessibilitySettings) {
                            Text("无障碍服务设置", color = colors.ink, fontSize = 12.sp)
                        }
                    } else {
                        LinearButton(onClick = onOpenAccessibilitySettings) {
                            Text("去开启无障碍权限", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        val notificationPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            DashboardPanel(
                title = "快递通知与取件码识别",
                subtitle = "自动识别抖音、菜鸟、丰巢与快递短信",
                action = {
                    Switch(
                        checked = notificationCaptureEnabled,
                        onCheckedChange = { enabled ->
                            LinearHaptics.tick(view)
                            onToggleNotificationCapture(enabled)
                        },
                        colors = switchColors,
                    )
                },
                modifier = panelModifier,
            ) {
                Text(
                    if (notificationPermissionGranted) "系统通知监听权限已授予" else "尚未授予系统通知读取权限，点击下方按钮前往开启",
                    color = if (notificationPermissionGranted) colors.mint else colors.amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "自动解析发货通知、运单号、驿站名称与取件码，并在首页置顶看板提醒。",
                    color = colors.mutedInk,
                    fontSize = 12.sp,
                )
                if (lastNotificationCapture.isNotBlank()) {
                    Text("最近捕获：$lastNotificationCapture", color = colors.secondaryInk, fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinearGhostButton(onClick = onOpenNotificationSettings) {
                        Text(
                            if (notificationPermissionGranted) "通知权限设置" else "开启通知权限",
                            color = colors.ink,
                            fontSize = 12.sp,
                        )
                    }
                    LinearGhostButton(onClick = onCaptureFromClipboard) {
                        Text("识别剪切板", color = colors.ink, fontSize = 12.sp)
                    }
                    TextButton(onClick = { showPasteCaptureDialog = true }) {
                        Text("粘贴识别", color = colors.accentBright, fontSize = 12.sp)
                    }
                }
            }
        }

        val trackingAndDataPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            Column(modifier = panelModifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                DashboardPanel(
                    title = "个人手机号与各大快递查件",
                    subtitle = if (trackingConfig.userPhone.length >= 4) {
                        "已绑定 ${ExpressPhoneLookup.maskPhone(trackingConfig.userPhone)} · 联动顺丰/中通/京东尾号校验"
                    } else {
                        "绑定手机号后，可一键打开十大快递公司查名下快件"
                    },
                ) {
                    Text(
                        "设置个人常用收件手机号后，可直达菜鸟裹裹、快递100、顺丰、京东物流、中通、圆通、申通、韵达、极兔、邮政官网查件页并自动预填号码提取运单。",
                        color = colors.mutedInk,
                        fontSize = 12.sp,
                    )
                    LinearButton(onClick = onOpenPhoneLookup, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (trackingConfig.userPhone.isNotBlank()) "打开手机号查快递工作台" else "设置手机号并查各大快递",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                DashboardPanel(
                    title = "快递物流查询接口（可选）",
                    subtitle = trackingConfig.provider.label,
                ) {
                    Text(
                        if (trackingConfig.isConfigured()) {
                            val extra = buildString {
                                if (trackingConfig.provider == ExpressTrackingProvider.KDNIAO) {
                                    append(" · 接口 ${trackingConfig.kdniaoRequestType}")
                                }
                                if (trackingConfig.effectivePhoneLast4.isNotBlank()) {
                                    append(" · 尾号 ${trackingConfig.effectivePhoneLast4}")
                                }
                            }
                            "已配置（ID：${trackingConfig.customerId.take(6)}…$extra）。点击首页“刷新物流进度”或订单详情“实时查件”即可按运单号拉取最新轨迹。"
                        } else {
                            "配置快递100或快递鸟企业/个人密钥后可批量按单号查轨迹（支持弹窗内一键测试连接）；未配置时点击订单详情“实时查件”仍可直接打开内置网页查单。"
                        },
                        color = colors.mutedInk,
                        fontSize = 12.sp,
                    )
                    LinearGhostButton(onClick = { showTrackingConfigDialog = true }) {
                        Text(
                            if (trackingConfig.isConfigured()) "修改 / 测试快递 API 配置" else "配置快递100 / 快递鸟 Key",
                            color = colors.ink,
                            fontSize = 12.sp,
                        )
                    }
                }

                DashboardPanel(
                    title = "导入、导出与本机存储",
                    subtitle = "截图导入 · UTF-8 CSV · 数据仅保存在设备私有目录",
                ) {
                    LinearButton(onClick = onImportScreenshot, modifier = Modifier.fillMaxWidth()) {
                        Text("上传截图自动导入订单", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    LinearGhostButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                        Text("选择订单 CSV 文件", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    }
                    LinearGhostButton(
                        onClick = onExportOrders,
                        enabled = metrics.realCount > 0,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (metrics.realCount > 0) {
                                "导出我的订单 CSV（${metrics.realCount} 笔）"
                            } else {
                                "导出我的订单 CSV（暂无真实订单）"
                            },
                            color = if (metrics.realCount > 0) colors.ink else colors.subtleInk,
                            fontSize = 12.sp,
                        )
                    }
                    LinearGhostButton(onClick = onExportTemplate, modifier = Modifier.fillMaxWidth()) {
                        Text("导出 CSV 导入模板", color = colors.ink, fontSize = 12.sp)
                    }
                    LinearGhostButton(onClick = { showApiCatalog = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("查看各平台官方接入现状", color = colors.secondaryInk, fontSize = 12.sp)
                    }
                    Text(
                        "订单与运单数据仅存储于本地文件，不上传至任何第三方服务器。",
                        color = colors.subtleInk,
                        fontSize = 11.sp,
                    )
                }
            }
        }

        val appearanceAndMotionPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            DashboardPanel(
                title = "界面动效与开机动画",
                subtitle = "Liquid Glass 毛玻璃、数字滚轮与冷启动品牌动效",
                action = {
                    Switch(
                        checked = splashAnimEnabled,
                        onCheckedChange = { enabled ->
                            LinearHaptics.tick(view)
                            onToggleSplashAnim(enabled)
                        },
                        colors = switchColors,
                    )
                },
                modifier = panelModifier,
            ) {
                Text(
                    text = if (splashAnimEnabled) {
                        "已开启冷启动品牌动画：打开应用时将描绘购物袋矢量路径并掠过流光进入首页（支持点击跳过）。"
                    } else {
                        "已关闭冷启动品牌动画：冷启动后将直接进入概览首页。"
                    },
                    color = colors.mutedInk,
                    fontSize = 12.sp,
                )
                LinearGhostButton(
                    onClick = {
                        LinearHaptics.confirm(view)
                        onReplaySplashAnim()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("重播开机动画", color = colors.accentBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        val updatePanel: @Composable (Modifier) -> Unit = { panelModifier ->
            DashboardPanel(
                title = "软件更新",
                subtitle = "GitHub Releases",
                modifier = panelModifier,
            ) {
                Text("当前版本 v$appVersionName", color = colors.secondaryInk, fontSize = 12.sp)
                Text(updateStatus, color = colors.mutedInk, fontSize = 12.sp)
                if (availableUpdateVersion != null) {
                    Text(
                        "发现新版本 v$availableUpdateVersion",
                        color = colors.mint,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (updateReleaseNotes.isNotBlank()) {
                        Text(
                            updateReleaseNotes,
                            color = colors.mutedInk,
                            fontSize = 11.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (isCheckingForUpdates) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accentBright,
                        trackColor = colors.surfacePressed,
                    )
                }
                if (isDownloadingUpdate) {
                    if (downloadProgressPercent == null || downloadProgressPercent < 0) {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.accentBright,
                            trackColor = colors.surfacePressed,
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { downloadProgressPercent / 100f },
                            modifier = Modifier.fillMaxWidth(),
                            color = colors.accentBright,
                            trackColor = colors.surfacePressed,
                        )
                        Text("下载进度 $downloadProgressPercent%", color = colors.secondaryInk, fontSize = 11.sp)
                    }
                }
                val primaryAction = when {
                    isUpdateDownloaded -> onInstallUpdate
                    availableUpdateVersion != null -> onDownloadUpdate
                    else -> onCheckForUpdates
                }
                val primaryLabel = when {
                    isUpdateDownloaded -> "安装 v$availableUpdateVersion"
                    availableUpdateVersion != null -> "下载 v$availableUpdateVersion"
                    isCheckingForUpdates -> "正在检查…"
                    else -> "检查更新"
                }
                LinearButton(
                    onClick = primaryAction,
                    enabled = !isCheckingForUpdates && !isDownloadingUpdate,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(primaryLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                if (availableUpdateVersion != null) {
                    LinearGhostButton(
                        onClick = onCheckForUpdates,
                        enabled = !isCheckingForUpdates && !isDownloadingUpdate,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("重新检查", color = colors.ink, fontSize = 12.sp)
                    }
                }
            }
        }

        if (isMedium) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    displayScopePanel(Modifier.fillMaxWidth())
                    syncMatrixPanel(Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    instantCapturePanel(Modifier.fillMaxWidth())
                    notificationPanel(Modifier.fillMaxWidth())
                    trackingAndDataPanel(Modifier.fillMaxWidth())
                    appearanceAndMotionPanel(Modifier.fillMaxWidth())
                    updatePanel(Modifier.fillMaxWidth())
                }
            }
        } else {
            displayScopePanel(Modifier.fillMaxWidth())
            instantCapturePanel(Modifier.fillMaxWidth())
            syncMatrixPanel(Modifier.fillMaxWidth())
            notificationPanel(Modifier.fillMaxWidth())
            trackingAndDataPanel(Modifier.fillMaxWidth())
            appearanceAndMotionPanel(Modifier.fillMaxWidth())
            updatePanel(Modifier.fillMaxWidth())
        }
    }

    if (showCustomCountDialog) {
        var countInput by remember { mutableStateOf(if (orderMaxCount > 0) orderMaxCount.toString() else "100") }
        var countError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showCustomCountDialog = false },
            containerColor = colors.sheetBg,
            titleContentColor = colors.ink,
            textContentColor = colors.secondaryInk,
            shape = RoundedCornerShape(22.dp),
            title = { Text("自定义显示与同步数量上限", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("设置首页与订单列表最多展示最新多少笔订单（1~5000，填 0 表示不限）：", fontSize = 12.sp, color = colors.mutedInk)
                    OutlinedTextField(
                        value = countInput,
                        onValueChange = {
                            countInput = it.filter(Char::isDigit).take(4)
                            countError = null
                        },
                        label = { Text("前 N 个订单") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    countError?.let { Text(it, color = colors.rose, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = countInput.trim().toIntOrNull()
                    if (parsed == null || parsed < 0 || parsed > 5000) {
                        countError = "请输入 0 到 5000 之间的整数"
                    } else {
                        LinearHaptics.confirm(view)
                        showCustomCountDialog = false
                        onSelectOrderMaxCount(parsed)
                    }
                }) { Text("确定", color = colors.accentBright, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showCustomCountDialog = false }) {
                    Text("取消", color = colors.mutedInk)
                }
            },
        )
    }

    if (showPasteCaptureDialog) {
        var rawText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteCaptureDialog = false },
            containerColor = colors.sheetBg,
            titleContentColor = colors.ink,
            textContentColor = colors.secondaryInk,
            shape = RoundedCornerShape(22.dp),
            title = { Text("粘贴快递短信或通知文本", fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("例如：菜鸟驿站取件码 12-3-4567 / 顺丰 SF1234567890") },
                    minLines = 3,
                    maxLines = 6,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    LinearHaptics.confirm(view)
                    showPasteCaptureDialog = false
                    if (rawText.isNotBlank()) onCaptureFromText(rawText)
                }) { Text("识别并导入", color = colors.accentBright, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showPasteCaptureDialog = false }) {
                    Text("取消", color = colors.mutedInk)
                }
            },
        )
    }

    if (showTrackingConfigDialog) {
        TrackingConfigDialog(
            initial = trackingConfig,
            defaultTestTrackingNo = latestSampleTrackingNo,
            onDismiss = { showTrackingConfigDialog = false },
            onTest = onTestTrackingConfig,
            onSave = { updated ->
                onSaveTrackingConfig(updated)
                showTrackingConfigDialog = false
            },
        )
    }

    if (showApiCatalog) {
        AlertDialog(
            onDismissRequest = { showApiCatalog = false },
            containerColor = colors.sheetBg,
            titleContentColor = colors.ink,
            textContentColor = colors.secondaryInk,
            shape = RoundedCornerShape(22.dp),
            title = { Text("平台官方 API 接入说明", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PlatformIntegrationCatalog.all.forEach { spec ->
                        val accessLabel = if (spec.buyerOrderAccess == BuyerOrderAccess.DOCUMENTED) "有公开买家文档" else "权限待确认"
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(spec.platform.label, fontWeight = FontWeight.Bold, color = colors.ink, modifier = Modifier.weight(1f))
                                Text(accessLabel, color = colors.accentBright, fontSize = 12.sp)
                            }
                            Text(spec.capabilitySummary, color = colors.secondaryInk, fontSize = 12.sp)
                            Text("下一步：${spec.nextStep}", color = colors.mutedInk, fontSize = 11.sp)
                        }
                        HorizontalDivider(color = colors.divider)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showApiCatalog = false }) {
                    Text("知道了", color = colors.accentBright, fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }
}

@Composable
private fun SystemStatusTile(
    icon: ImageVector,
    title: String,
    value: String,
    hint: String,
    accent: Color,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    LinearCard(
        modifier = modifier,
        shape = RoundedCornerShape(LinearTokens.CardRadius),
        glowColor = if (active) accent else null,
        onClick = onClick,
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppleIconBadge(
                    icon = icon,
                    tint = accent,
                    size = 24.dp,
                    iconSize = 13.dp,
                    cornerRadius = 7.dp,
                )
                Text(
                    title,
                    color = colors.mutedInk,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (active) {
                    LivePulseDot(color = accent, active = true, size = 5.dp)
                }
            }
            Text(value, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
            Text(hint, color = accent, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TrackingConfigDialog(
    initial: ExpressTrackingConfig,
    defaultTestTrackingNo: String = "",
    onDismiss: () -> Unit,
    onTest: (ExpressTrackingConfig, String, String, (Boolean, String) -> Unit) -> Unit,
    onSave: (ExpressTrackingConfig) -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    var provider by remember { mutableStateOf(initial.provider) }
    var customerId by remember { mutableStateOf(initial.customerId) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var phoneLast4 by remember { mutableStateOf(initial.effectivePhoneLast4) }
    var kdniaoRequestType by remember { mutableStateOf(initial.kdniaoRequestType) }
    var testTrackingNo by remember { mutableStateOf(defaultTestTrackingNo) }
    var isTesting by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val buildDraftConfig = {
        val inputDigits = phoneLast4.filter(Char::isDigit)
        val resolvedUserPhone = if (inputDigits.length == 11) inputDigits else initial.userPhone
        ExpressTrackingConfig(
            provider = provider,
            customerId = customerId,
            apiKey = apiKey,
            phoneLast4 = inputDigits.takeLast(4),
            userPhone = resolvedUserPhone,
            kdniaoRequestType = kdniaoRequestType,
        ).sanitized()
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.ink,
        unfocusedTextColor = colors.ink,
        focusedBorderColor = colors.accentBright,
        unfocusedBorderColor = colors.borderStrong,
        focusedLabelColor = colors.accentBright,
        unfocusedLabelColor = colors.mutedInk,
        cursorColor = colors.accentBright,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheetBg,
        titleContentColor = colors.ink,
        textContentColor = colors.secondaryInk,
        shape = RoundedCornerShape(22.dp),
        title = { Text("配置实时快递查询 API", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("1. 选择服务商", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExpressTrackingProvider.entries.forEach { option ->
                        LinearFilterPill(
                            label = option.label,
                            selected = provider == option,
                            accentColor = colors.accentBright,
                            onClick = {
                                provider = option
                                testResult = null
                            },
                        )
                    }
                }
                if (provider != ExpressTrackingProvider.NONE) {
                    Text(
                        if (provider == ExpressTrackingProvider.KUAIDI100) {
                            "说明：在快递100开放平台控制台获取 Customer（授权码）与 Key（API 密钥）；将用于首页与详情页“按运单号实时查轨迹”。"
                        } else {
                            "说明：在快递鸟控制台获取 用户ID（EBusinessID）与 API Key；顺丰/中通/京东等需传入收件手机后 4 位。若 8001/1002 权限不匹配会自动切换重试。"
                        },
                        color = colors.mutedInk,
                        fontSize = 11.sp,
                    )
                    OutlinedTextField(
                        value = customerId,
                        onValueChange = {
                            customerId = it
                            testResult = null
                        },
                        label = {
                            Text(if (provider == ExpressTrackingProvider.KUAIDI100) "Customer 授权码" else "EBusinessID 用户ID")
                        },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = {
                            apiKey = it
                            testResult = null
                        },
                        label = {
                            Text(if (provider == ExpressTrackingProvider.KUAIDI100) "API Key 密钥" else "AppKey 密钥")
                        },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (provider == ExpressTrackingProvider.KDNIAO) {
                        Text("接口版本（RequestType）", color = colors.ink, fontWeight = FontWeight.Medium, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            LinearFilterPill(
                                label = "8001 全量即时查询(推荐)",
                                selected = kdniaoRequestType == ExpressTrackingConfig.DEFAULT_KDNIAO_REQUEST_TYPE,
                                accentColor = colors.accentBright,
                                onClick = {
                                    kdniaoRequestType = ExpressTrackingConfig.DEFAULT_KDNIAO_REQUEST_TYPE
                                    testResult = null
                                },
                            )
                            LinearFilterPill(
                                label = "1002 免费基础版",
                                selected = kdniaoRequestType == ExpressTrackingConfig.KDNIAO_FREE_REQUEST_TYPE,
                                accentColor = colors.accentBright,
                                onClick = {
                                    kdniaoRequestType = ExpressTrackingConfig.KDNIAO_FREE_REQUEST_TYPE
                                    testResult = null
                                },
                            )
                        }
                    }
                    OutlinedTextField(
                        value = phoneLast4,
                        onValueChange = {
                            phoneLast4 = it.filter(Char::isDigit).take(11)
                            testResult = null
                        },
                        label = { Text("收件手机号后4位（顺丰/中通/京东查件用）") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    HorizontalDivider(color = colors.divider)
                    Text("2. 测试接口可用性", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = testTrackingNo,
                            onValueChange = {
                                testTrackingNo = it
                                testResult = null
                            },
                            label = { Text("输入测试运单号") },
                            singleLine = true,
                            colors = fieldColors,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                        )
                        LinearGhostButton(
                            enabled = !isTesting,
                            onClick = {
                                LinearHaptics.tick(view)
                                isTesting = true
                                testResult = null
                                onTest(buildDraftConfig(), testTrackingNo, "") { ok, msg ->
                                    isTesting = false
                                    testResult = ok to msg
                                }
                            },
                        ) {
                            Text(
                                if (isTesting) "测试中…" else "测试查单",
                                color = colors.accentBright,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    testResult?.let { (ok, msg) ->
                        val detail = if (!ok && msg.contains("签名")) {
                            "$msg（请检查授权码/ID 与 Key 是否填反或有误）"
                        } else {
                            msg
                        }
                        Text(
                            text = if (ok) "测试成功 · $detail" else "测试失败 · $detail",
                            color = if (ok) colors.mint else colors.rose,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                LinearHaptics.confirm(view)
                onSave(buildDraftConfig())
            }) { Text("保存配置", color = colors.accentBright, fontWeight = FontWeight.SemiBold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = colors.mutedInk) }
        },
    )
}
