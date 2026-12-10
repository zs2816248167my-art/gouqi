package com.example.shoppinghub.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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
import androidx.compose.ui.unit.*
import com.example.shoppinghub.data.integration.BuyerOrderAccess
import com.example.shoppinghub.data.integration.PlatformIntegrationCatalog
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.data.tracking.*
import com.example.shoppinghub.ui.components.*
import com.example.shoppinghub.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val SyncTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")
private data class StatusTileSpec(val icon: ImageVector, val title: String, val value: String, val hint: String, val accent: Color, val active: Boolean, val onClick: () -> Unit)

@Composable
fun SettingsScreen(
    metrics: DashboardMetrics,
    connectedPlatforms: Set<ShoppingPlatform>,
    platformSyncStatuses: Map<ShoppingPlatform, String>,
    platformLastSyncAt: Map<ShoppingPlatform, Long>,
    platformNeedsRelogin: Set<ShoppingPlatform>,
    activeSyncPlatforms: Set<ShoppingPlatform>,
    backgroundSyncEnabled: Boolean,
    syncIntervalMs: Long = 0L,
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
    onSelectSyncInterval: (Long) -> Unit = {},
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
    onTestTrackingConfig: (ExpressTrackingConfig, String, String, (Boolean, String) -> Unit) -> Unit = { _, _, _, cb -> cb(false, "暂不支持测试") },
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
    val realBreakdownMap = remember(metrics.realPlatformBreakdowns) { metrics.realPlatformBreakdowns.associateBy(PlatformBreakdown::platform) }
    val isMedium = LocalConfiguration.current.screenWidthDp >= 720
    val switchColors = linearSwitchColors(colors)

    @Composable
    fun linearSwitch(checked: Boolean, onToggle: (Boolean) -> Unit) = Switch(
        checked = checked, onCheckedChange = { LinearHaptics.tick(view); onToggle(it) }, colors = switchColors,
    )

    val statusTiles = listOf(
        StatusTileSpec(
            Icons.Filled.Bolt, "下单自动导入",
            if (accessibilityServiceEnabled && accessibilityCaptureEnabled) "已开启" else if (accessibilityServiceEnabled) "已暂停" else "未开启",
            if (accessibilityCaptureCount > 0) "已自动导入 $accessibilityCaptureCount 笔" else "免登录读购物软件",
            if (accessibilityServiceEnabled && accessibilityCaptureEnabled) colors.mint else colors.amber,
            accessibilityServiceEnabled && accessibilityCaptureEnabled, onOpenAccessibilitySettings,
        ),
        StatusTileSpec(
            Icons.Filled.Sync, "网页订单同步", if (backgroundSyncEnabled) "已开启" else "已暂停",
            "已连 ${connectedPlatforms.size}/5 平台",
            if (backgroundSyncEnabled && connectedPlatforms.isNotEmpty()) colors.mint else colors.blue,
            backgroundSyncEnabled && connectedPlatforms.isNotEmpty(), if (connectedPlatforms.isNotEmpty()) onSyncAllNow else ({}),
        ),
        StatusTileSpec(
            Icons.Filled.NotificationsActive, "快递通知识别", if (notificationPermissionGranted) "已授权" else "待授权",
            if (notificationCaptureEnabled) "自动识别取件码" else "已关闭",
            if (notificationPermissionGranted) colors.mint else colors.amber,
            notificationPermissionGranted && notificationCaptureEnabled, onOpenNotificationSettings,
        ),
        StatusTileSpec(
            Icons.Filled.LocalShipping, "物流查询方式", if (trackingConfig.isConfigured()) "接口查询" else "网页查询",
            trackingConfig.provider.label, if (trackingConfig.isConfigured()) colors.blue else colors.mutedInk,
            trackingConfig.isConfigured(), { showTrackingConfigDialog = true },
        ),
    )

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, top = 14.dp, end = 16.dp, bottom = 14.dp + bottomOverlayPadding),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            statusTiles.chunked(if (isMedium) 4 else 2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    row.forEach { t -> SystemStatusTile(t, Modifier.weight(1f)) }
                }
            }
        }

        val displayScopePanel: @Composable (Modifier) -> Unit = { mod ->
            val ageOptions = listOf(7 to "近7天", 30 to "近30天", 90 to "近3个月", 180 to "近半年", 365 to "近1年", 0 to "全部时间")
            val countOptions = listOf(20 to "前20个", 50 to "前50个", 100 to "前100个", 200 to "前200个", 500 to "前500个", 0 to "不限数量")
            val isCustomCount = countOptions.none { it.first == orderMaxCount }
            DashboardPanel(
                title = "订单显示与同步范围",
                subtitle = if (totalStoredOrderCount > metrics.totalCount) "当前展示 ${metrics.totalCount} 笔 / 本地共 $totalStoredOrderCount 笔 · 超出范围的久远订单自动跳过" else "仅识别并展示设定范围内的订单，跳过久远旧单加速同步",
                modifier = mod,
            ) {
                Text("显示与同步时间范围", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    ageOptions.forEach { (days, label) -> LinearFilterPill(label, orderMaxAgeDays == days, colors.accentBright, onClick = { onSelectOrderMaxAgeDays(days) }) }
                }
                Text("显示与单轮同步前多少个", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    countOptions.forEach { (count, label) -> LinearFilterPill(label, orderMaxCount == count, colors.accentBright, onClick = { onSelectOrderMaxCount(count) }) }
                    if (isCustomCount && orderMaxCount > 0) LinearFilterPill("前${orderMaxCount}个(自定义)", true, colors.accentBright, onClick = { showCustomCountDialog = true })
                    LinearFilterPill("自定义…", false, colors.accentBright, onClick = { showCustomCountDialog = true })
                }
            }
        }

        val syncMatrixPanel: @Composable (Modifier) -> Unit = { mod ->
            DashboardPanel("网页登录同步历史订单", "进入应用自动扫描 · 打开购齐时并行扫描已连接平台订单与物流", action = { linearSwitch(backgroundSyncEnabled, onToggleBackgroundSync) }, modifier = mod) {
                if (connectedPlatforms.isNotEmpty()) {
                    LinearGhostButton(onSyncAllNow, Modifier.fillMaxWidth(), accentBorder = colors.accentBright.copy(alpha = 0.45f)) {
                        SpinningSyncIcon(activeSyncPlatforms.isNotEmpty(), colors.accentBright, 15.dp)
                        Spacer(Modifier.width(7.dp))
                        Text("并行同步全部已连接平台（${connectedPlatforms.size} 个）", color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceSubtle).border(1.dp, colors.border, RoundedCornerShape(14.dp))) {
                    ShoppingPlatform.syncablePlatforms.forEachIndexed { index, platform ->
                        val connected = platform in connectedPlatforms
                        val needsRelogin = platform in platformNeedsRelogin
                        val isSyncing = platform in activeSyncPlatforms
                        val stats = realBreakdownMap[platform]
                        val statusText = platformSyncStatuses[platform] ?: if (connected) "已连接，进入软件时自动扫描" else "未连接"
                        val statusColor = when { needsRelogin -> colors.amber; isSyncing -> colors.blue; connected -> colors.mint; else -> colors.mutedInk }
                        val lastSyncAt = platformLastSyncAt[platform] ?: 0L
                        val accent = platformColor(platform, colors.isDark)

                        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(accent.copy(alpha = if (colors.isDark) 0.18f else 0.14f)).border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                    Text(platform.label.take(1), color = accent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                                }
                                Spacer(Modifier.width(9.dp))
                                Text(platform.label, color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f))
                                if (isSyncing) { SpinningSyncIcon(true, statusColor, 13.dp); Spacer(Modifier.width(5.dp)) }
                                else if (connected && !needsRelogin) { LivePulseDot(statusColor, backgroundSyncEnabled, 5.dp); Spacer(Modifier.width(5.dp)) }
                                Text(statusText, color = statusColor, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Column(Modifier.padding(start = 35.dp)) {
                                val summary = if ((stats?.orderCount ?: 0) > 0) "已同步 ${stats!!.orderCount} 笔 · ¥${stats.totalAmountFen.toYuan()}" else "暂无已同步订单"
                                val timeText = if (connected && lastSyncAt > 0L) " · 上次同步 ${Instant.ofEpochMilli(lastSyncAt).atZone(ZoneId.systemDefault()).format(SyncTimeFormatter)}" else ""
                                Text("$summary$timeText", color = colors.mutedInk, fontSize = 11.sp, style = TabularNumberStyle, modifier = Modifier.padding(top = 3.dp))
                                val note = when (platform) {
                                    ShoppingPlatform.PDD -> "采用网页浏览器模式登录与同步，避免把手机端拼多多 App 挤下线。"
                                    ShoppingPlatform.DOUYIN -> "抖音无独立网页个人订单中心，建议配合通知/剪贴板抓取获取物流与取件码。"
                                    else -> null
                                }
                                note?.let { Text(it, color = colors.subtleInk, fontSize = 11.sp, modifier = Modifier.padding(top = 2.dp)) }
                                val primaryActions: @Composable () -> Unit = {
                                    when {
                                        !connected -> LinearGhostButton({ onConnectPlatform(platform) }) { Text("登录开启同步", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                                        needsRelogin -> LinearButton({ onConnectPlatform(platform) }) { Text("重新登录", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                                        else -> {
                                            LinearGhostButton({ onSyncPlatformNow(platform) }) { Text("立即同步", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                                            LinearGhostButton({ onConnectPlatform(platform) }) { Text("重新登录", color = colors.secondaryInk, fontSize = 12.sp) }
                                        }
                                    }
                                }
                                val browseAction: @Composable () -> Unit = { LinearGhostButton({ onOpenPlatformPage(platform) }) { Text("进入网页", color = colors.secondaryInk, fontSize = 12.sp) } }
                                val disconnectAction: @Composable () -> Unit = { if (connected) TextButton({ onDisconnectPlatform(platform) }) { Text("断开", color = colors.rose, fontSize = 12.sp) } }
                                BoxWithConstraints(Modifier.padding(top = 9.dp)) {
                                    when {
                                        maxWidth < 240.dp -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { primaryActions() }
                                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                                browseAction(); if (connected) { Spacer(Modifier.weight(1f)); disconnectAction() }
                                            }
                                        }
                                        maxWidth < 280.dp -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { primaryActions(); browseAction() }
                                            if (connected) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { disconnectAction() }
                                        }
                                        else -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            primaryActions(); browseAction(); if (connected) { Spacer(Modifier.weight(1f)); disconnectAction() }
                                        }
                                    }
                                }
                            }
                        }
                        if (index < ShoppingPlatform.syncablePlatforms.lastIndex) Box(Modifier.fillMaxWidth().padding(start = 47.dp).height(1.dp).background(colors.divider))
                    }
                }
            }
        }

        val instantCapturePanel: @Composable (Modifier) -> Unit = { mod ->
            DashboardPanel("买完自动导入订单（免登录）", "在淘宝/京东/拼多多/抖音付款后自动保存订单", action = { linearSwitch(accessibilityCaptureEnabled, onToggleAccessibilityCapture) }, modifier = mod) {
                Text(
                    when {
                        accessibilityServiceEnabled && accessibilityCaptureEnabled -> "无障碍权限已开启（已累计自动导入 $accessibilityCaptureCount 笔）"
                        accessibilityServiceEnabled -> "系统无障碍已开启，但自动导入开关已暂停"
                        else -> "尚未开启“购齐下单即刻自动导入”无障碍服务，点击下方按钮前往开启"
                    },
                    color = if (accessibilityServiceEnabled && accessibilityCaptureEnabled) colors.mint else colors.amber, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                )
                Text("下单前记录商品名称、规格和金额，付款成功瞬间自动加入“待发货”列表；之后打开订单详情或收到发货通知时会自动补齐单号与物流。", color = colors.mutedInk, fontSize = 12.sp)
                if (lastAccessibilityCapture.isNotBlank()) Text("最近导入：$lastAccessibilityCapture", color = colors.secondaryInk, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (accessibilityServiceEnabled) LinearGhostButton(onOpenAccessibilitySettings) { Text("无障碍服务设置", color = colors.ink, fontSize = 12.sp) }
                    else LinearButton(onOpenAccessibilitySettings) { Text("去开启无障碍权限", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }

        val notificationPanel: @Composable (Modifier) -> Unit = { mod ->
            DashboardPanel("快递通知与取件码识别", "自动识别抖音、菜鸟、丰巢与快递短信", action = { linearSwitch(notificationCaptureEnabled, onToggleNotificationCapture) }, modifier = mod) {
                Text(if (notificationPermissionGranted) "系统通知监听权限已授予" else "尚未授予系统通知读取权限，点击下方按钮前往开启", color = if (notificationPermissionGranted) colors.mint else colors.amber, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Text("自动解析发货通知、运单号、驿站名称与取件码，并在首页置顶看板提醒。", color = colors.mutedInk, fontSize = 12.sp)
                if (lastNotificationCapture.isNotBlank()) Text("最近捕获：$lastNotificationCapture", color = colors.secondaryInk, fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearGhostButton(onOpenNotificationSettings) { Text(if (notificationPermissionGranted) "通知权限设置" else "开启通知权限", color = colors.ink, fontSize = 12.sp) }
                    LinearGhostButton(onCaptureFromClipboard) { Text("识别剪切板", color = colors.ink, fontSize = 12.sp) }
                    TextButton({ showPasteCaptureDialog = true }) { Text("粘贴识别", color = colors.accentBright, fontSize = 12.sp) }
                }
            }
        }

        val trackingAndDataPanel: @Composable (Modifier) -> Unit = { mod ->
            Column(mod, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                DashboardPanel(
                    "个人手机号与各大快递查件",
                    if (trackingConfig.userPhone.length >= 4) "已绑定 ${ExpressPhoneLookup.maskPhone(trackingConfig.userPhone)} · 联动顺丰/中通/京东尾号校验" else "绑定手机号后，可一键打开十大快递公司查名下快件",
                ) {
                    Text("设置个人常用收件手机号后，可直达菜鸟裹裹、快递100、顺丰、京东物流、中通、圆通、申通、韵达、极兔、邮政官网查件页并自动预填号码提取运单。", color = colors.mutedInk, fontSize = 12.sp)
                    LinearButton(onOpenPhoneLookup, Modifier.fillMaxWidth()) {
                        Text(if (trackingConfig.userPhone.isNotBlank()) "打开手机号查快递工作台" else "设置手机号并查各大快递", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                DashboardPanel("快递物流查询接口（可选）", trackingConfig.provider.label) {
                    val desc = if (trackingConfig.isConfigured()) {
                        val extra = buildString {
                            if (trackingConfig.provider == ExpressTrackingProvider.KDNIAO) append(" · 接口 ${trackingConfig.kdniaoRequestType}")
                            if (trackingConfig.effectivePhoneLast4.isNotBlank()) append(" · 尾号 ${trackingConfig.effectivePhoneLast4}")
                        }
                        "已配置（ID：${trackingConfig.customerId.take(6)}…$extra）。点击首页“刷新物流进度”或订单详情“实时查件”即可按运单号拉取最新轨迹。"
                    } else "配置快递100或快递鸟企业/个人密钥后可批量按单号查轨迹（支持弹窗内一键测试连接）；未配置时点击订单详情“实时查件”仍可直接打开内置网页查单。"
                    Text(desc, color = colors.mutedInk, fontSize = 12.sp)
                    LinearGhostButton({ showTrackingConfigDialog = true }) { Text(if (trackingConfig.isConfigured()) "修改 / 测试快递 API 配置" else "配置快递100 / 快递鸟 Key", color = colors.ink, fontSize = 12.sp) }
                }
                DashboardPanel("导入、导出与本机存储", "截图导入 · UTF-8 CSV · 数据仅保存在设备私有目录") {
                    LinearButton(onImportScreenshot, Modifier.fillMaxWidth()) { Text("上传截图自动导入订单", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    LinearGhostButton(onImport, Modifier.fillMaxWidth()) { Text("选择订单 CSV 文件", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                    LinearGhostButton(onExportOrders, Modifier.fillMaxWidth(), enabled = metrics.realCount > 0) {
                        Text(if (metrics.realCount > 0) "导出我的订单 CSV（${metrics.realCount} 笔）" else "导出我的订单 CSV（暂无真实订单）", color = if (metrics.realCount > 0) colors.ink else colors.subtleInk, fontSize = 12.sp)
                    }
                    LinearGhostButton(onExportTemplate, Modifier.fillMaxWidth()) { Text("导出 CSV 导入模板", color = colors.ink, fontSize = 12.sp) }
                    LinearGhostButton({ showApiCatalog = true }, Modifier.fillMaxWidth()) { Text("查看各平台官方接入现状", color = colors.secondaryInk, fontSize = 12.sp) }
                    Text("订单与运单数据仅存储于本地文件，不上传至任何第三方服务器。", color = colors.subtleInk, fontSize = 11.sp)
                }
            }
        }

        val appearancePanel: @Composable (Modifier) -> Unit = { mod ->
            DashboardPanel("界面动效与开机动画", "Liquid Glass 毛玻璃、数字滚轮与冷启动品牌动效", action = { linearSwitch(splashAnimEnabled, onToggleSplashAnim) }, modifier = mod) {
                Text(if (splashAnimEnabled) "已开启冷启动品牌动画：打开应用时将描绘购物袋矢量路径并掠过流光进入首页（支持点击跳过）。" else "已关闭冷启动品牌动画：冷启动后将直接进入概览首页。", color = colors.mutedInk, fontSize = 12.sp)
                LinearGhostButton({ LinearHaptics.confirm(view); onReplaySplashAnim() }, Modifier.fillMaxWidth()) {
                    Text("重播开机动画", color = colors.accentBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        val updatePanel: @Composable (Modifier) -> Unit = { mod ->
            DashboardPanel("软件更新", "GitHub Releases", modifier = mod) {
                Text("当前版本 v$appVersionName", color = colors.secondaryInk, fontSize = 12.sp)
                Text(updateStatus, color = colors.mutedInk, fontSize = 12.sp)
                if (availableUpdateVersion != null) {
                    Text("发现新版本 v$availableUpdateVersion", color = colors.mint, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    if (updateReleaseNotes.isNotBlank()) Text(updateReleaseNotes, color = colors.mutedInk, fontSize = 11.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
                if (isCheckingForUpdates || (isDownloadingUpdate && (downloadProgressPercent == null || downloadProgressPercent < 0))) {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accentBright, trackColor = colors.surfacePressed)
                } else if (isDownloadingUpdate && downloadProgressPercent != null) {
                    LinearProgressIndicator({ downloadProgressPercent / 100f }, Modifier.fillMaxWidth(), color = colors.accentBright, trackColor = colors.surfacePressed)
                    Text("下载进度 $downloadProgressPercent%", color = colors.secondaryInk, fontSize = 11.sp)
                }
                val action = when { isUpdateDownloaded -> onInstallUpdate; availableUpdateVersion != null -> onDownloadUpdate; else -> onCheckForUpdates }
                val label = when { isUpdateDownloaded -> "安装 v$availableUpdateVersion"; availableUpdateVersion != null -> "下载 v$availableUpdateVersion"; isCheckingForUpdates -> "正在检查…"; else -> "检查更新" }
                LinearButton(action, Modifier.fillMaxWidth(), enabled = !isCheckingForUpdates && !isDownloadingUpdate) { Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                if (availableUpdateVersion != null) {
                    LinearGhostButton(onCheckForUpdates, Modifier.fillMaxWidth(), enabled = !isCheckingForUpdates && !isDownloadingUpdate) { Text("重新检查", color = colors.ink, fontSize = 12.sp) }
                }
            }
        }

        if (isMedium) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(14.dp)) { displayScopePanel(Modifier.fillMaxWidth()); syncMatrixPanel(Modifier.fillMaxWidth()) }
                Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    instantCapturePanel(Modifier.fillMaxWidth()); notificationPanel(Modifier.fillMaxWidth())
                    trackingAndDataPanel(Modifier.fillMaxWidth()); appearancePanel(Modifier.fillMaxWidth()); updatePanel(Modifier.fillMaxWidth())
                }
            }
        } else {
            displayScopePanel(Modifier.fillMaxWidth()); instantCapturePanel(Modifier.fillMaxWidth()); syncMatrixPanel(Modifier.fillMaxWidth())
            notificationPanel(Modifier.fillMaxWidth()); trackingAndDataPanel(Modifier.fillMaxWidth()); appearancePanel(Modifier.fillMaxWidth()); updatePanel(Modifier.fillMaxWidth())
        }
    }

    if (showCustomCountDialog) {
        var countInput by remember { mutableStateOf(if (orderMaxCount > 0) orderMaxCount.toString() else "100") }
        var countError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showCustomCountDialog = false }, containerColor = colors.sheetBg, titleContentColor = colors.ink, textContentColor = colors.secondaryInk, shape = RoundedCornerShape(22.dp),
            title = { Text("自定义显示与同步数量上限", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("设置首页与订单列表最多展示最新多少笔订单（1~5000，填 0 表示不限）：", fontSize = 12.sp, color = colors.mutedInk)
                    LinearInputField(countInput, { countInput = it.filter(Char::isDigit).take(4); countError = null }, "前 N 个订单", keyboardType = KeyboardType.Number)
                    countError?.let { Text(it, color = colors.rose, fontSize = 12.sp) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val parsed = countInput.trim().toIntOrNull()
                    if (parsed == null || parsed !in 0..5000) countError = "请输入 0 到 5000 之间的整数"
                    else { LinearHaptics.confirm(view); showCustomCountDialog = false; onSelectOrderMaxCount(parsed) }
                }) { Text("确定", color = colors.accentBright, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton({ showCustomCountDialog = false }) { Text("取消", color = colors.mutedInk) } },
        )
    }

    if (showPasteCaptureDialog) {
        var rawText by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showPasteCaptureDialog = false }, containerColor = colors.sheetBg, titleContentColor = colors.ink, textContentColor = colors.secondaryInk, shape = RoundedCornerShape(22.dp),
            title = { Text("粘贴快递短信或通知文本", fontWeight = FontWeight.SemiBold) },
            text = { LinearInputField(rawText, { rawText = it }, "例如：菜鸟驿站取件码 12-3-4567 / 顺丰 SF1234567890", singleLine = false, minLines = 3, maxLines = 6) },
            confirmButton = {
                TextButton(onClick = { LinearHaptics.confirm(view); showPasteCaptureDialog = false; if (rawText.isNotBlank()) onCaptureFromText(rawText) }) {
                    Text("识别并导入", color = colors.accentBright, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton({ showPasteCaptureDialog = false }) { Text("取消", color = colors.mutedInk) } },
        )
    }

    if (showTrackingConfigDialog) {
        TrackingConfigDialog(trackingConfig, latestSampleTrackingNo, { showTrackingConfigDialog = false }, onTestTrackingConfig) {
            onSaveTrackingConfig(it); showTrackingConfigDialog = false
        }
    }

    if (showApiCatalog) {
        AlertDialog(
            onDismissRequest = { showApiCatalog = false }, containerColor = colors.sheetBg, titleContentColor = colors.ink, textContentColor = colors.secondaryInk, shape = RoundedCornerShape(22.dp),
            title = { Text("平台官方 API 接入说明", fontWeight = FontWeight.SemiBold) },
            text = {
                Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    PlatformIntegrationCatalog.all.forEach { spec ->
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(spec.platform.label, fontWeight = FontWeight.Bold, color = colors.ink, modifier = Modifier.weight(1f))
                                Text(if (spec.buyerOrderAccess == BuyerOrderAccess.DOCUMENTED) "有公开买家文档" else "权限待确认", color = colors.accentBright, fontSize = 12.sp)
                            }
                            Text(spec.capabilitySummary, color = colors.secondaryInk, fontSize = 12.sp)
                            Text("下一步：${spec.nextStep}", color = colors.mutedInk, fontSize = 11.sp)
                        }
                        HorizontalDivider(color = colors.divider)
                    }
                }
            },
            confirmButton = { TextButton({ showApiCatalog = false }) { Text("知道了", color = colors.accentBright, fontWeight = FontWeight.SemiBold) } },
        )
    }
}

@Composable
private fun SystemStatusTile(spec: StatusTileSpec, modifier: Modifier = Modifier) {
    val colors = LinearTheme.colors
    LinearCard(modifier = modifier, shape = RoundedCornerShape(LinearTokens.CardRadius), glowColor = if (spec.active) spec.accent else null, onClick = spec.onClick) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                AppleIconBadge(spec.icon, spec.accent, size = 24.dp, iconSize = 13.dp, cornerRadius = 7.dp)
                Text(spec.title, color = colors.mutedInk, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (spec.active) LivePulseDot(spec.accent, true, 5.dp)
            }
            Text(spec.value, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1)
            Text(spec.hint, color = spec.accent, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun TrackingConfigDialog(
    initial: ExpressTrackingConfig, defaultTestTrackingNo: String = "", onDismiss: () -> Unit,
    onTest: (ExpressTrackingConfig, String, String, (Boolean, String) -> Unit) -> Unit, onSave: (ExpressTrackingConfig) -> Unit,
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

    val buildDraft = {
        val digits = phoneLast4.filter(Char::isDigit)
        ExpressTrackingConfig(provider, customerId, apiKey, digits.takeLast(4), if (digits.length == 11) digits else initial.userPhone, kdniaoRequestType).sanitized()
    }

    AlertDialog(
        onDismissRequest = onDismiss, containerColor = colors.sheetBg, titleContentColor = colors.ink, textContentColor = colors.secondaryInk, shape = RoundedCornerShape(22.dp),
        title = { Text("配置实时快递查询 API", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. 选择服务商", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ExpressTrackingProvider.entries.forEach { option ->
                        LinearFilterPill(option.label, provider == option, colors.accentBright, onClick = { provider = option; testResult = null })
                    }
                }
                if (provider != ExpressTrackingProvider.NONE) {
                    Text(
                        if (provider == ExpressTrackingProvider.KUAIDI100) "说明：在快递100开放平台控制台获取 Customer（授权码）与 Key（API 密钥）；将用于首页与详情页“按运单号实时查轨迹”。"
                        else "说明：在快递鸟控制台获取 用户ID（EBusinessID）与 API Key；顺丰/中通/京东等需传入收件手机后 4 位。若 8001/1002 权限不匹配会自动切换重试。",
                        color = colors.mutedInk, fontSize = 11.sp,
                    )
                    LinearInputField(customerId, { customerId = it; testResult = null }, if (provider == ExpressTrackingProvider.KUAIDI100) "Customer 授权码" else "EBusinessID 用户ID")
                    LinearInputField(apiKey, { apiKey = it; testResult = null }, if (provider == ExpressTrackingProvider.KUAIDI100) "API Key 密钥" else "AppKey 密钥")
                    if (provider == ExpressTrackingProvider.KDNIAO) {
                        Text("接口版本（RequestType）", color = colors.ink, fontWeight = FontWeight.Medium, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(ExpressTrackingConfig.DEFAULT_KDNIAO_REQUEST_TYPE to "8001 全量即时查询(推荐)", ExpressTrackingConfig.KDNIAO_FREE_REQUEST_TYPE to "1002 免费基础版").forEach { (reqType, label) ->
                                LinearFilterPill(label, kdniaoRequestType == reqType, colors.accentBright, onClick = { kdniaoRequestType = reqType; testResult = null })
                            }
                        }
                    }
                    LinearInputField(phoneLast4, { phoneLast4 = it.filter(Char::isDigit).take(11); testResult = null }, "收件手机号后4位（顺丰/中通/京东查件用）", keyboardType = KeyboardType.Number)
                    HorizontalDivider(color = colors.divider)
                    Text("2. 测试接口可用性", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        LinearInputField(testTrackingNo, { testTrackingNo = it; testResult = null }, "输入测试运单号", Modifier.weight(1f))
                        LinearGhostButton(
                            onClick = {
                                LinearHaptics.tick(view); isTesting = true; testResult = null
                                onTest(buildDraft(), testTrackingNo, "") { ok, msg -> isTesting = false; testResult = ok to msg }
                            },
                            enabled = !isTesting,
                        ) { Text(if (isTesting) "测试中…" else "测试查单", color = colors.accentBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    testResult?.let { (ok, msg) ->
                        val detail = if (!ok && msg.contains("签名")) "$msg（请检查授权码/ID 与 Key 是否填反或有误）" else msg
                        Text(if (ok) "测试成功 · $detail" else "测试失败 · $detail", color = if (ok) colors.mint else colors.rose, fontSize = 11.sp)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { LinearHaptics.confirm(view); onSave(buildDraft()) }) { Text("保存配置", color = colors.accentBright, fontWeight = FontWeight.SemiBold) } },
        dismissButton = { TextButton(onDismiss) { Text("取消", color = colors.mutedInk) } },
    )
}
