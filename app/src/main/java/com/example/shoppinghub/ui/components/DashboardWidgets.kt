package com.example.shoppinghub.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentPasteSearch
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.DashboardMetrics
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PlatformBreakdown
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.ui.theme.AppColors
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.platformColor
import com.example.shoppinghub.ui.theme.statusColor
import kotlin.math.roundToInt

/** 统一仪表盘面板容器，提供微边框、统一圆角及标题动作栏。 */
@Composable
fun DashboardPanel(
    title: String,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = AppColors.CardWhite,
        border = BorderStroke(1.dp, AppColors.CardBorder),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, color = AppColors.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, color = AppColors.MutedInk, fontSize = 11.sp)
                    }
                }
                action?.invoke()
            }
            content()
        }
    }
}

/** 仪表盘顶部深色主消费驾驶舱卡片，展示近 30 天支出、实时同步状态与核心子指标。 */
@Composable
fun SpendingHeroBanner(
    metrics: DashboardMetrics,
    connectedCount: Int,
    activeSyncPlatforms: Set<ShoppingPlatform>,
    backgroundSyncEnabled: Boolean,
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(Brush.linearGradient(listOf(AppColors.HeroStart, AppColors.HeroEnd))),
    ) {
        Box(
            modifier = Modifier
                .size(160.dp)
                .align(Alignment.TopEnd)
                .offset(x = 42.dp, y = (-42).dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.06f)),
        )
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("近 30 天消费概览", color = Color(0xFFBFDBFE), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "${metrics.recent30DaysCount} 笔近月订单 · 共 ${metrics.totalCount} 笔",
                        color = Color(0xFF93C5FD),
                        fontSize = 11.sp,
                        style = TabularNumberStyle,
                    )
                }
                val badgeText = when {
                    activeSyncPlatforms.size > 1 -> "并行同步 ${activeSyncPlatforms.size} 平台"
                    activeSyncPlatforms.size == 1 -> "同步 ${activeSyncPlatforms.first().label}"
                    connectedCount > 0 && backgroundSyncEnabled -> "已连 $connectedCount 平台"
                    connectedCount > 0 -> "同步已暂停"
                    else -> "全部订单"
                }
                val dotColor = when {
                    activeSyncPlatforms.isNotEmpty() -> Color(0xFF60A5FA)
                    connectedCount > 0 && backgroundSyncEnabled -> Color(0xFF34D399)
                    else -> Color(0xFF94A3B8)
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onResetFilters)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(dotColor))
                    Text(badgeText, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }

            Row(verticalAlignment = Alignment.Bottom) {
                Text("¥", color = Color(0xFFDBEAFE), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                Spacer(Modifier.width(3.dp))
                Text(
                    metrics.recent30DaysAmountFen.toYuan(),
                    color = Color.White,
                    fontSize = 34.sp,
                    fontWeight = FontWeight.Bold,
                    style = TabularNumberStyle,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HeroMiniStat(
                    label = "近 7 天",
                    value = "¥${metrics.recent7DaysAmountFen.toYuan()}",
                    modifier = Modifier.weight(1f),
                )
                HeroMiniStat(
                    label = "累计消费",
                    value = "¥${metrics.totalAmountFen.toYuan()}",
                    modifier = Modifier.weight(1f),
                )
                HeroMiniStat(
                    label = "平均每单",
                    value = "¥${metrics.averageOrderAmountFen.toYuan()}",
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun HeroMiniStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.11f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, color = Color(0xFFCBD5E1), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, style = TabularNumberStyle)
    }
}

/** 2×2 或 4 列响应式 Bento KPI 指标卡，点击联动筛选订单状态。 */
@Composable
fun BentoKpiGrid(
    metrics: DashboardMetrics,
    selectedStatus: OrderStatus?,
    columns: Int = 2,
    onStatusToggle: (OrderStatus) -> Unit,
    modifier: Modifier = Modifier,
) {
    val showAfterSale = metrics.afterSaleCount > 0
    val cards = listOf(
        KpiCardSpec(
            status = OrderStatus.SHIPPING,
            title = "运输中包裹",
            value = "${metrics.shippingCount}",
            hint = if (metrics.pendingPickupCount > 0) "${metrics.pendingPickupCount} 个待取件" else "实时跟踪",
            icon = Icons.Filled.LocalShipping,
            accent = AppColors.Blue,
        ),
        KpiCardSpec(
            status = OrderStatus.TO_SHIP,
            title = "待商家发货",
            value = "${metrics.toShipCount}",
            hint = "等待揽收出库",
            icon = Icons.Filled.Schedule,
            accent = AppColors.Amber,
        ),
        KpiCardSpec(
            status = OrderStatus.TO_PAY,
            title = "待付款订单",
            value = "${metrics.toPayCount}",
            hint = if (metrics.toPayCount > 0) "需确认支付" else "暂无待付",
            icon = Icons.Filled.Payment,
            accent = AppColors.Rose,
        ),
        if (showAfterSale) {
            KpiCardSpec(
                status = OrderStatus.AFTER_SALE,
                title = "售后处理中",
                value = "${metrics.afterSaleCount}",
                hint = "退款 / 售后单",
                icon = Icons.Filled.Build,
                accent = AppColors.Violet,
            )
        } else {
            KpiCardSpec(
                status = OrderStatus.DELIVERED,
                title = "已签收完成",
                value = "${metrics.deliveredCount}",
                hint = "签收率 ${(metrics.fulfillmentRate * 100).roundToInt()}%",
                icon = Icons.Filled.CheckCircle,
                accent = AppColors.Mint,
            )
        },
    )

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.chunked(columns.coerceAtLeast(1)).forEach { rowItems ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                rowItems.forEach { spec ->
                    BentoKpiCard(
                        spec = spec,
                        selected = selectedStatus == spec.status,
                        onClick = { onStatusToggle(spec.status) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

private data class KpiCardSpec(
    val status: OrderStatus,
    val title: String,
    val value: String,
    val hint: String,
    val icon: ImageVector,
    val accent: Color,
)

@Composable
private fun BentoKpiCard(
    spec: KpiCardSpec,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .clickable(onClick = onClick),
        color = if (selected) spec.accent.copy(alpha = 0.08f) else AppColors.CardWhite,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) spec.accent else AppColors.CardBorder),
        shape = shape,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(spec.title, color = AppColors.MutedInk, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                Box(
                    Modifier
                        .size(28.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(spec.accent.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(spec.icon, contentDescription = null, tint = spec.accent, modifier = Modifier.size(16.dp))
                }
            }
            Text(
                spec.value,
                color = AppColors.Ink,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                style = TabularNumberStyle,
            )
            Text(spec.hint, color = if (selected) spec.accent else AppColors.MutedInk, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** 高亮驿站待取件票据看板。 */
@Composable
fun PriorityPickupBoard(
    orders: List<Order>,
    totalPickupCount: Int,
    onMarkPickedUp: (Order) -> Unit,
    onCopied: (String) -> Unit,
    onOrderClick: (Order) -> Unit,
) {
    val context = LocalContext.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AppColors.PickupBg,
        border = BorderStroke(1.dp, AppColors.PickupBorder),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.QrCode2, contentDescription = null, tint = AppColors.Amber, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("驿站待取件", color = AppColors.Ink, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text("$totalPickupCount 个包裹待取", color = AppColors.Amber, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, style = TabularNumberStyle)
            }
            orders.take(5).forEach { order ->
                val shipment = order.shipment
                val code = shipment?.pickupCode.orEmpty()
                val station = shipment?.pickupStation?.takeIf(String::isNotBlank)
                    ?: shipment?.displayCarrier
                    ?: "快递驿站"
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White)
                        .border(1.dp, AppColors.PickupBorder.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                        .clickable { onOrderClick(order) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProductThumbnail(
                        imageUrl = order.items.firstOrNull()?.imageUrl,
                        title = order.title,
                        platform = order.platform,
                        size = 44.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            code,
                            color = AppColors.Amber,
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            style = TabularNumberStyle,
                        )
                        Text(
                            "$station · ${order.title}",
                            color = AppColors.SecondaryInk,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = {
                        context.copyPlainText(code)
                        onCopied("已复制取件码 $code")
                    }) { Text("复制", fontSize = 12.sp) }
                    TextButton(onClick = { onMarkPickedUp(order) }) {
                        Text("已取", color = AppColors.Mint, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

/** 平台消费占比圆环图与交互式图例面板。 */
@Composable
fun PlatformDonutChartPanel(
    metrics: DashboardMetrics,
    selectedPlatform: ShoppingPlatform?,
    onPlatformSelected: (ShoppingPlatform?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val breakdownMap = remember(metrics.platformBreakdowns) {
        metrics.platformBreakdowns.associateBy(PlatformBreakdown::platform)
    }
    val selectedBreakdown = selectedPlatform?.let { breakdownMap[it] }
    val centerTitle = selectedPlatform?.label ?: "全平台"
    val centerAmount = selectedBreakdown?.totalAmountFen ?: metrics.totalAmountFen
    val centerCount = selectedBreakdown?.orderCount ?: metrics.totalCount

    DashboardPanel(
        title = "平台消费占比",
        subtitle = "点击图例快速筛选对应平台",
        action = {
            if (selectedPlatform != null) {
                TextButton(onClick = { onPlatformSelected(null) }) {
                    Text("重置", fontSize = 12.sp)
                }
            }
        },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier.size(116.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize().padding(6.dp)) {
                    val stroke = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Butt)
                    val activeBreakdowns = metrics.platformBreakdowns.filter { it.totalAmountFen > 0L }
                    if (activeBreakdowns.isEmpty()) {
                        drawArc(
                            color = AppColors.DividerLight,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = stroke,
                        )
                    } else {
                        var startAngle = -90f
                        val gapAngle = if (activeBreakdowns.size > 1) 3f else 0f
                        activeBreakdowns.forEach { item ->
                            val sweep = (item.shareRatio * 360f - gapAngle).coerceAtLeast(2f)
                            val dimmed = selectedPlatform != null && selectedPlatform != item.platform
                            val color = platformColor(item.platform).copy(alpha = if (dimmed) 0.25f else 1f)
                            drawArc(
                                color = color,
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = false,
                                style = stroke,
                            )
                            startAngle += item.shareRatio * 360f
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(centerTitle, color = AppColors.MutedInk, fontSize = 10.sp)
                    Text(
                        "¥${centerAmount.toYuan()}",
                        color = AppColors.Ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        maxLines = 1,
                        style = TabularNumberStyle,
                    )
                    Text("$centerCount 笔", color = AppColors.MutedInk, fontSize = 10.sp, style = TabularNumberStyle)
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                ShoppingPlatform.entries.forEach { platform ->
                    val item = breakdownMap[platform]
                    val accent = platformColor(platform)
                    val isSelected = selectedPlatform == platform
                    val ratio = item?.shareRatio ?: 0f
                    val pct = (ratio * 100).roundToInt()

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) accent.copy(alpha = 0.08f) else Color.Transparent)
                            .clickable { onPlatformSelected(if (isSelected) null else platform) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                platform.label,
                                color = AppColors.Ink,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (item != null) "${item.orderCount}笔 · $pct%" else "0笔",
                                color = AppColors.MutedInk,
                                fontSize = 11.sp,
                                style = TabularNumberStyle,
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(AppColors.DividerLight),
                        ) {
                            if (ratio > 0f) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(ratio.coerceAtLeast(0.04f))
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(accent),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 订单履约分段条 + 快捷控制台 + 后台同步状态横幅。 */
@Composable
fun FulfillmentAndQuickControlPanel(
    metrics: DashboardMetrics,
    connectedPlatforms: Set<ShoppingPlatform>,
    platformNeedsRelogin: Set<ShoppingPlatform>,
    activeSyncPlatforms: Set<ShoppingPlatform>,
    backgroundSyncEnabled: Boolean,
    onCaptureClipboard: () -> Unit,
    onRefreshAllTracking: () -> Unit,
    onSyncAllNow: () -> Unit,
    onImport: () -> Unit,
    onConnectPlatform: (ShoppingPlatform) -> Unit,
    onOpenSyncSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val total = metrics.totalCount.coerceAtLeast(1)
    val segments = buildList {
        add(OrderStatus.DELIVERED to metrics.deliveredCount)
        add(OrderStatus.SHIPPING to metrics.shippingCount)
        add(OrderStatus.TO_SHIP to metrics.toShipCount)
        add(OrderStatus.TO_PAY to metrics.toPayCount)
        if (metrics.afterSaleCount > 0 || (metrics.refundedCount == 0 && metrics.canceledCount == 0)) {
            add(OrderStatus.AFTER_SALE to metrics.afterSaleCount)
        }
        if (metrics.refundedCount > 0) add(OrderStatus.REFUNDED to metrics.refundedCount)
        if (metrics.canceledCount > 0) add(OrderStatus.CANCELED to metrics.canceledCount)
    }

    DashboardPanel(
        title = "订单进度与常用功能",
        subtitle = if (metrics.activeInProgressCount > 0) "${metrics.activeInProgressCount} 笔订单进行中" else "全部订单已完结",
        modifier = modifier,
    ) {
        // 水平分段进度条
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(AppColors.DividerLight),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (metrics.totalCount > 0) {
                segments.forEach { (status, count) ->
                    if (count > 0) {
                        Box(
                            Modifier
                                .weight(count.toFloat() / total.toFloat())
                                .fillMaxHeight()
                                .background(statusColor(status)),
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            segments.forEach { (status, count) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor(status)))
                    Text("${status.label.take(2)} $count", color = AppColors.MutedInk, fontSize = 10.sp, style = TabularNumberStyle)
                }
            }
        }

        if (platformNeedsRelogin.isNotEmpty()) {
            val expiredNames = platformNeedsRelogin.joinToString("、") { it.label }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppColors.PickupBg)
                    .border(1.dp, AppColors.PickupBorder, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = AppColors.Amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "$expiredNames 登录态过期",
                    color = AppColors.Ink,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "重新登录",
                    color = AppColors.Amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onConnectPlatform(platformNeedsRelogin.first()) }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        } else if (connectedPlatforms.isNotEmpty()) {
            val syncText = when {
                activeSyncPlatforms.size > 1 ->
                    "正在并行同步 ${activeSyncPlatforms.joinToString("、") { it.label }}…"
                activeSyncPlatforms.size == 1 ->
                    "正在同步 ${activeSyncPlatforms.first().label} 订单…"
                !backgroundSyncEnabled -> "后台自动同步已暂停 · 已连 ${connectedPlatforms.size} 个平台"
                else -> "后台实时同步运行中 · 已连 ${connectedPlatforms.size} 个平台"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(AppColors.LogisticsTint)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.Sync,
                    contentDescription = null,
                    tint = if (activeSyncPlatforms.isNotEmpty()) AppColors.Blue else if (backgroundSyncEnabled) AppColors.Mint else AppColors.MutedInk,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(syncText, color = AppColors.SecondaryInk, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        // 2×2 快捷操作矩阵
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickControlButton(
                    icon = Icons.Filled.ContentPasteSearch,
                    label = "识别复制的快递",
                    accent = AppColors.Blue,
                    onClick = onCaptureClipboard,
                    modifier = Modifier.weight(1f),
                )
                QuickControlButton(
                    icon = Icons.Filled.Refresh,
                    label = "刷新物流进度",
                    accent = AppColors.Mint,
                    onClick = onRefreshAllTracking,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickControlButton(
                    icon = Icons.Filled.Sync,
                    label = if (connectedPlatforms.isNotEmpty()) "同步平台订单" else "登录平台同步",
                    accent = AppColors.Violet,
                    onClick = if (connectedPlatforms.isNotEmpty()) onSyncAllNow else onOpenSyncSettings,
                    modifier = Modifier.weight(1f),
                )
                QuickControlButton(
                    icon = Icons.Filled.UploadFile,
                    label = "导入订单表格",
                    accent = AppColors.Amber,
                    onClick = onImport,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun QuickControlButton(
    icon: ImageVector,
    label: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(AppColors.LogisticsTint)
            .border(1.dp, AppColors.CardBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(label, color = AppColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
