package com.example.shoppinghub.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.integration.BuyerOrderAccess
import com.example.shoppinghub.data.integration.PlatformIntegrationCatalog
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.DashboardMetrics
import com.example.shoppinghub.data.model.PlatformBreakdown
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.data.tracking.ExpressTrackingConfig
import com.example.shoppinghub.data.tracking.ExpressTrackingProvider
import com.example.shoppinghub.ui.components.DashboardPanel
import com.example.shoppinghub.ui.theme.AppColors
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
    onImport: () -> Unit,
    onExportOrders: () -> Unit,
    onExportTemplate: () -> Unit,
    onConnectPlatform: (ShoppingPlatform) -> Unit,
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
    modifier: Modifier = Modifier,
) {
    var showApiCatalog by remember { mutableStateOf(false) }
    var showTrackingConfigDialog by remember { mutableStateOf(false) }
    var showPasteCaptureDialog by remember { mutableStateOf(false) }
    var showCustomCountDialog by remember { mutableStateOf(false) }
    val realBreakdownMap = remember(metrics.realPlatformBreakdowns) {
        metrics.realPlatformBreakdowns.associateBy(PlatformBreakdown::platform)
    }
    val screenWidthDp = LocalConfiguration.current.screenWidthDp
    val isMedium = screenWidthDp >= 720

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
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
                    accent = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) AppColors.Mint else AppColors.Amber,
                    modifier = Modifier.weight(1f),
                )
                SystemStatusTile(
                    icon = Icons.Filled.Sync,
                    title = "网页订单同步",
                    value = if (backgroundSyncEnabled) "已开启" else "已暂停",
                    hint = "已连 ${connectedPlatforms.size}/5 平台",
                    accent = if (backgroundSyncEnabled && connectedPlatforms.isNotEmpty()) AppColors.Mint else AppColors.Blue,
                    modifier = Modifier.weight(1f),
                )
                SystemStatusTile(
                    icon = Icons.Filled.NotificationsActive,
                    title = "快递通知识别",
                    value = if (notificationPermissionGranted) "已授权" else "待授权",
                    hint = if (notificationCaptureEnabled) "自动识别取件码" else "已关闭",
                    accent = if (notificationPermissionGranted) AppColors.Mint else AppColors.Amber,
                    modifier = Modifier.weight(1f),
                )
                SystemStatusTile(
                    icon = Icons.Filled.LocalShipping,
                    title = "物流查询方式",
                    value = if (trackingConfig.isConfigured()) "接口查询" else "网页查询",
                    hint = trackingConfig.provider.label,
                    accent = if (trackingConfig.isConfigured()) AppColors.Blue else AppColors.MutedInk,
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
                        accent = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) AppColors.Mint else AppColors.Amber,
                        modifier = Modifier.weight(1f),
                    )
                    SystemStatusTile(
                        icon = Icons.Filled.Sync,
                        title = "网页订单同步",
                        value = if (backgroundSyncEnabled) "已开启" else "已暂停",
                        hint = "已连 ${connectedPlatforms.size}/5 平台",
                        accent = if (backgroundSyncEnabled && connectedPlatforms.isNotEmpty()) AppColors.Mint else AppColors.Blue,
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
                        accent = if (notificationPermissionGranted) AppColors.Mint else AppColors.Amber,
                        modifier = Modifier.weight(1f),
                    )
                    SystemStatusTile(
                        icon = Icons.Filled.LocalShipping,
                        title = "物流查询方式",
                        value = if (trackingConfig.isConfigured()) "接口查询" else "网页查询",
                        hint = trackingConfig.provider.label,
                        accent = if (trackingConfig.isConfigured()) AppColors.Blue else AppColors.MutedInk,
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
                Text("显示与同步时间范围", color = AppColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ageOptions.forEach { (days, label) ->
                        FilterChip(
                            selected = orderMaxAgeDays == days,
                            onClick = { onSelectOrderMaxAgeDays(days) },
                            label = { Text(label, fontSize = 11.sp) },
                        )
                    }
                }
                Text("显示与单轮同步前多少个", color = AppColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    countOptions.forEach { (count, label) ->
                        FilterChip(
                            selected = orderMaxCount == count,
                            onClick = { onSelectOrderMaxCount(count) },
                            label = { Text(label, fontSize = 11.sp) },
                        )
                    }
                    if (isCustomCount && orderMaxCount > 0) {
                        FilterChip(
                            selected = true,
                            onClick = { showCustomCountDialog = true },
                            label = { Text("前${orderMaxCount}个(自定义)", fontSize = 11.sp) },
                        )
                    }
                    FilterChip(
                        selected = false,
                        onClick = { showCustomCountDialog = true },
                        label = { Text("自定义…", fontSize = 11.sp) },
                    )
                }
            }
        }

        val syncMatrixPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            DashboardPanel(
                title = "网页登录同步历史订单",
                subtitle = "多平台并行同步 · 登录电商网页版自动同步订单与物流",
                action = {
                    Switch(checked = backgroundSyncEnabled, onCheckedChange = onToggleBackgroundSync)
                },
                modifier = panelModifier,
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlatformSessionStore.SUPPORTED_INTERVALS_MS.forEach { interval ->
                        val minutes = (interval / 60_000L).toInt()
                        FilterChip(
                            selected = syncIntervalMs == interval,
                            enabled = backgroundSyncEnabled,
                            onClick = { onSelectSyncInterval(interval) },
                            label = { Text("${minutes}分钟", fontSize = 11.sp) },
                        )
                    }
                }
                if (connectedPlatforms.isNotEmpty()) {
                    OutlinedButton(onClick = onSyncAllNow, modifier = Modifier.fillMaxWidth()) {
                        Text("并行同步全部已连接平台（${connectedPlatforms.size} 个）")
                    }
                }
                HorizontalDivider(color = AppColors.DividerLight)
                ShoppingPlatform.entries.forEachIndexed { index, platform ->
                    val connected = platform in connectedPlatforms
                    val needsRelogin = platform in platformNeedsRelogin
                    val isSyncing = platform in activeSyncPlatforms
                    val realStats = realBreakdownMap[platform]
                    val realCount = realStats?.orderCount ?: 0
                    val realAmountFen = realStats?.totalAmountFen ?: 0L
                    val statusText = platformSyncStatuses[platform]
                        ?: if (connected) "已连接，后台自动同步中" else "未连接"
                    val statusColor = when {
                        needsRelogin -> AppColors.Amber
                        isSyncing -> AppColors.Blue
                        connected -> AppColors.Mint
                        else -> AppColors.MutedInk
                    }
                    val lastSyncAt = platformLastSyncAt[platform] ?: 0L
                    val accent = platformColor(platform)

                    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(accent))
                            Spacer(Modifier.width(7.dp))
                            Text(platform.label, color = AppColors.Ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(
                                statusText,
                                color = statusColor,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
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
                            color = AppColors.MutedInk,
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                        if (platform == ShoppingPlatform.PDD) {
                            Text(
                                "采用网页浏览器模式登录与同步，避免把手机端拼多多 App 挤下线。",
                                color = AppColors.MutedInk,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        } else if (platform == ShoppingPlatform.DOUYIN) {
                            Text(
                                "抖音无独立网页个人订单中心，建议配合通知/剪贴板抓取获取物流与取件码。",
                                color = AppColors.MutedInk,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!connected) {
                                OutlinedButton(onClick = { onConnectPlatform(platform) }) {
                                    Text("登录开启同步")
                                }
                            } else if (needsRelogin) {
                                Button(onClick = { onConnectPlatform(platform) }) {
                                    Text("重新登录")
                                }
                                TextButton(onClick = { onDisconnectPlatform(platform) }) { Text("断开", color = AppColors.Rose) }
                            } else {
                                OutlinedButton(onClick = { onSyncPlatformNow(platform) }) { Text("立即同步") }
                                OutlinedButton(onClick = { onConnectPlatform(platform) }) { Text("重新登录") }
                                TextButton(onClick = { onDisconnectPlatform(platform) }) { Text("断开", color = AppColors.Rose) }
                            }
                        }
                    }
                    if (index < ShoppingPlatform.entries.lastIndex) {
                        HorizontalDivider(color = AppColors.DividerLight)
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
                        onCheckedChange = onToggleAccessibilityCapture,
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
                    color = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) AppColors.Mint else AppColors.Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "下单前记录商品名称、规格和金额，付款成功瞬间自动加入“待发货”列表；之后打开订单详情或收到发货通知时会自动补齐单号与物流。",
                    color = AppColors.MutedInk,
                    fontSize = 12.sp,
                )
                if (lastAccessibilityCapture.isNotBlank()) {
                    Text("最近导入：$lastAccessibilityCapture", color = AppColors.SecondaryInk, fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (accessibilityServiceEnabled) {
                        OutlinedButton(onClick = onOpenAccessibilitySettings) {
                            Text("无障碍服务设置")
                        }
                    } else {
                        Button(onClick = onOpenAccessibilitySettings) {
                            Text("去开启无障碍权限")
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
                        onCheckedChange = onToggleNotificationCapture,
                    )
                },
                modifier = panelModifier,
            ) {
                Text(
                    if (notificationPermissionGranted) "系统通知监听权限已授予" else "尚未授予系统通知读取权限，点击下方按钮前往开启",
                    color = if (notificationPermissionGranted) AppColors.Mint else AppColors.Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    "自动解析发货通知、运单号、驿站名称与取件码，并在首页置顶看板提醒。",
                    color = AppColors.MutedInk,
                    fontSize = 12.sp,
                )
                if (lastNotificationCapture.isNotBlank()) {
                    Text("最近捕获：$lastNotificationCapture", color = AppColors.SecondaryInk, fontSize = 12.sp)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(onClick = onOpenNotificationSettings) {
                        Text(if (notificationPermissionGranted) "通知权限设置" else "开启通知权限")
                    }
                    OutlinedButton(onClick = onCaptureFromClipboard) { Text("识别剪切板") }
                    TextButton(onClick = { showPasteCaptureDialog = true }) { Text("粘贴识别") }
                }
            }
        }

        val trackingAndDataPanel: @Composable (Modifier) -> Unit = { panelModifier ->
            Column(modifier = panelModifier, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                DashboardPanel(
                    title = "快递物流查询接口（可选）",
                    subtitle = trackingConfig.provider.label,
                ) {
                    Text(
                        if (trackingConfig.isConfigured()) {
                            "已配置（ID：${trackingConfig.customerId.take(6)}…），可在首页或订单详情一键刷新物流轨迹。"
                        } else {
                            "未配置第三方 API Key 时，点击订单详情“实时查件”仍可通过内置网页直接查询运单轨迹。"
                        },
                        color = AppColors.MutedInk,
                        fontSize = 12.sp,
                    )
                    OutlinedButton(onClick = { showTrackingConfigDialog = true }) {
                        Text(if (trackingConfig.isConfigured()) "修改快递 API 配置" else "配置快递100 / 快递鸟 Key")
                    }
                }

                DashboardPanel(
                    title = "导入、导出与本机存储",
                    subtitle = "UTF-8 CSV · 数据仅保存在设备私有目录",
                ) {
                    Button(onClick = onImport, modifier = Modifier.fillMaxWidth()) { Text("选择订单 CSV 文件") }
                    OutlinedButton(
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
                        )
                    }
                    OutlinedButton(onClick = onExportTemplate, modifier = Modifier.fillMaxWidth()) {
                        Text("导出 CSV 导入模板")
                    }
                    OutlinedButton(onClick = { showApiCatalog = true }, modifier = Modifier.fillMaxWidth()) {
                        Text("查看各平台官方接入现状")
                    }
                    Text(
                        "订单与运单数据仅存储于本地文件，不上传至任何第三方服务器。",
                        color = AppColors.MutedInk,
                        fontSize = 11.sp,
                    )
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
                }
            }
        } else {
            displayScopePanel(Modifier.fillMaxWidth())
            instantCapturePanel(Modifier.fillMaxWidth())
            syncMatrixPanel(Modifier.fillMaxWidth())
            notificationPanel(Modifier.fillMaxWidth())
            trackingAndDataPanel(Modifier.fillMaxWidth())
        }
    }

    if (showCustomCountDialog) {
        var countInput by remember { mutableStateOf(if (orderMaxCount > 0) orderMaxCount.toString() else "100") }
        var countError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showCustomCountDialog = false },
            title = { Text("自定义显示与同步数量上限") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("设置首页与订单列表最多展示最新多少笔订单（1~5000，填 0 表示不限）：", fontSize = 12.sp, color = AppColors.MutedInk)
                    OutlinedTextField(
                        value = countInput,
                        onValueChange = {
                            countInput = it.filter(Char::isDigit).take(4)
                            countError = null
                        },
                        label = { Text("前 N 个订单") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    countError?.let { Text(it, color = AppColors.Rose, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = countInput.trim().toIntOrNull()
                    if (parsed == null || parsed < 0 || parsed > 5000) {
                        countError = "请输入 0 到 5000 之间的整数"
                    } else {
                        showCustomCountDialog = false
                        onSelectOrderMaxCount(parsed)
                    }
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { showCustomCountDialog = false }) { Text("取消") } },
        )
    }

    if (showPasteCaptureDialog) {
        var rawText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteCaptureDialog = false },
            title = { Text("粘贴快递短信或通知文本") },
            text = {
                OutlinedTextField(
                    value = rawText,
                    onValueChange = { rawText = it },
                    label = { Text("例如：菜鸟驿站取件码 12-3-4567 / 顺丰 SF1234567890") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showPasteCaptureDialog = false
                    if (rawText.isNotBlank()) onCaptureFromText(rawText)
                }) { Text("识别并导入") }
            },
            dismissButton = { TextButton(onClick = { showPasteCaptureDialog = false }) { Text("取消") } },
        )
    }

    if (showTrackingConfigDialog) {
        TrackingConfigDialog(
            initial = trackingConfig,
            onDismiss = { showTrackingConfigDialog = false },
            onSave = { updated ->
                onSaveTrackingConfig(updated)
                showTrackingConfigDialog = false
            },
        )
    }

    if (showApiCatalog) {
        AlertDialog(
            onDismissRequest = { showApiCatalog = false },
            title = { Text("平台官方 API 接入说明") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PlatformIntegrationCatalog.all.forEach { spec ->
                        val accessLabel = if (spec.buyerOrderAccess == BuyerOrderAccess.DOCUMENTED) "有公开买家文档" else "权限待确认"
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(spec.platform.label, fontWeight = FontWeight.Bold, color = AppColors.Ink, modifier = Modifier.weight(1f))
                                Text(accessLabel, color = AppColors.Blue, fontSize = 12.sp)
                            }
                            Text(spec.capabilitySummary, color = AppColors.Ink, fontSize = 12.sp)
                            Text("下一步：${spec.nextStep}", color = AppColors.MutedInk, fontSize = 11.sp)
                        }
                        HorizontalDivider(color = AppColors.DividerLight)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showApiCatalog = false }) { Text("知道了") } },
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
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        color = AppColors.CardWhite,
        border = BorderStroke(1.dp, AppColors.CardBorder),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                Text(title, color = AppColors.MutedInk, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(value, color = AppColors.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
            Text(hint, color = accent, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TrackingConfigDialog(
    initial: ExpressTrackingConfig,
    onDismiss: () -> Unit,
    onSave: (ExpressTrackingConfig) -> Unit,
) {
    var provider by remember { mutableStateOf(initial.provider) }
    var customerId by remember { mutableStateOf(initial.customerId) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var phoneLast4 by remember { mutableStateOf(initial.phoneLast4) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("配置实时快递查询 API") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("选择服务商", color = AppColors.Ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ExpressTrackingProvider.entries.forEach { option ->
                        FilterChip(
                            selected = provider == option,
                            onClick = { provider = option },
                            label = { Text(option.label, fontSize = 12.sp) },
                        )
                    }
                }
                if (provider != ExpressTrackingProvider.NONE) {
                    OutlinedTextField(
                        value = customerId,
                        onValueChange = { customerId = it },
                        label = {
                            Text(if (provider == ExpressTrackingProvider.KUAIDI100) "Customer 授权码" else "EBusinessID 商户ID")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = {
                            Text(if (provider == ExpressTrackingProvider.KUAIDI100) "API Key" else "AppKey")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = phoneLast4,
                        onValueChange = { phoneLast4 = it.take(11) },
                        label = { Text("收件手机号或后4位（顺丰查件需要）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(
                    ExpressTrackingConfig(
                        provider = provider,
                        customerId = customerId,
                        apiKey = apiKey,
                        phoneLast4 = phoneLast4,
                    ),
                )
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
