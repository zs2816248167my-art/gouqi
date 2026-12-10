package com.example.shoppinghub.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.ui.theme.*
import kotlin.math.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 统一 Linear × Apple 仪表盘面板容器。 */
@Composable
fun DashboardPanel(
    title: String, subtitle: String? = null, action: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LinearTheme.colors
    LinearCard(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(LinearTokens.CardRadius)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, letterSpacing = (-0.2).sp)
                    if (!subtitle.isNullOrBlank()) Text(subtitle, color = colors.mutedInk, fontSize = 11.sp)
                }
                action?.invoke()
            }
            content()
        }
    }
}

private fun orderAgeRangeLabel(days: Int): String = when (days) {
    7 -> "近 7 天"; 30 -> "近 30 天"; 90 -> "近 3 个月"; 180 -> "近半年"; 365 -> "近 1 年"; 0 -> "全部时间"; else -> "近 $days 天"
}

/** 主页概览时间窗口快捷切换条。 */
@Composable
fun DashboardTimeRangeBar(selectedDays: Int, onSelectDays: (Int) -> Unit, modifier: Modifier = Modifier) {
    val colors = LinearTheme.colors
    val options = remember { listOf(7 to "近7天", 30 to "近30天", 90 to "近3个月", 180 to "近半年", 365 to "近1年", 0 to "全部") }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("查看范围", color = colors.mutedInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            options.forEach { (days, label) -> LinearFilterPill(label, selectedDays == days, colors.accentBright, onClick = { onSelectDays(days) }) }
        }
    }
}

/** 主页购物 App 选择条。 */
@Composable
fun DashboardPlatformBar(
    selectedPlatform: ShoppingPlatform?, platformOrderCounts: Map<ShoppingPlatform, Int>,
    onSelectPlatform: (ShoppingPlatform?) -> Unit, modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val totalCount = remember(platformOrderCounts) { platformOrderCounts.values.sum() }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("购物软件", color = colors.mutedInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            LinearFilterPill(if (totalCount > 0) "全部 ($totalCount)" else "全部", selectedPlatform == null, colors.accentBright, onClick = { onSelectPlatform(null) })
            ShoppingPlatform.entries.forEach { p ->
                val accent = platformColor(p, colors.isDark)
                val count = platformOrderCounts[p] ?: 0
                LinearFilterPill(
                    label = if (count > 0) "${p.label} ($count)" else p.label,
                    selected = selectedPlatform == p, accentColor = accent, leadingDotColor = accent,
                    onClick = { onSelectPlatform(if (selectedPlatform == p) null else p) },
                )
            }
        }
    }
}

/** Apple Wallet 质感 × Linear 流光消费驾驶舱卡片。 */
@Composable
fun SpendingHeroBanner(
    metrics: DashboardMetrics, connectedCount: Int, activeSyncPlatforms: Set<ShoppingPlatform>,
    backgroundSyncEnabled: Boolean, orderMaxAgeDays: Int = PlatformSessionStore.DEFAULT_ORDER_MAX_AGE_DAYS,
    selectedPlatform: ShoppingPlatform? = null, onResetFilters: () -> Unit, modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val shape = RoundedCornerShape(LinearTokens.HeroRadius)
    val driftPhase by rememberInfiniteTransition(label = "heroAmbient").animateFloat(
        0f, 1f, infiniteRepeatable(tween(7600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "heroDrift",
    )
    val sweepAnim = remember { Animatable(0f) }
    LaunchedEffect(orderMaxAgeDays, selectedPlatform) {
        while (true) {
            sweepAnim.snapTo(0f)
            sweepAnim.animateTo(1f, tween(920, easing = FastOutSlowInEasing))
            delay(6500L)
        }
    }
    val badgeInteraction = remember { MutableInteractionSource() }
    val heroStart = Color(0xFF0C0E16)
    val heroEnd = Color(0xFF14182D)

    Surface(
        modifier = modifier.fillMaxWidth().shadow(if (colors.isDark) 14.dp else 18.dp, shape, ambientColor = colors.accent.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.35f)),
        shape = shape, color = heroStart,
        border = BorderStroke(1.dp, Brush.linearGradient(listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.08f), Color.White.copy(alpha = 0.16f)), Offset.Zero, Offset(600f, 450f))),
    ) {
        Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(heroStart, heroEnd)))) {
            Canvas(Modifier.matchParentSize()) {
                val step = 18.dp.toPx()
                val dotColor = Color.White.copy(alpha = 0.05f)
                var x = step * 0.6f
                while (x < size.width) {
                    var y = step * 0.6f
                    while (y < size.height) { drawCircle(dotColor, 0.9.dp.toPx(), Offset(x, y)); y += step }
                    x += step
                }
                fun glow(c: Color, center: Offset, r: Float) = drawCircle(Brush.radialGradient(listOf(c, Color.Transparent), center, r), r, center)
                glow(colors.accent.copy(alpha = 0.36f), Offset(size.width * (0.82f - driftPhase * 0.14f), size.height * (0.14f + driftPhase * 0.12f)), size.maxDimension * 0.56f)
                glow(Color(0xFF38BDF8).copy(alpha = 0.15f), Offset(size.width * (0.18f + driftPhase * 0.16f), size.height * (0.88f - driftPhase * 0.10f)), size.maxDimension * 0.45f)
                drawRect(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.07f), Color.Transparent), Offset.Zero, Offset(size.width * 0.6f, size.height * 0.48f)))
                val sweepP = sweepAnim.value
                if (sweepP in 0.01f..0.99f) {
                    val xStart = -size.width * 0.35f + sweepP * (size.width * 1.7f)
                    drawRect(Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.09f), Color.Transparent), Offset(xStart, 0f), Offset(xStart + size.width * 0.36f, size.height * 0.72f)))
                }
            }
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                val rangeLabel = orderAgeRangeLabel(orderMaxAgeDays)
                val platformSuffix = selectedPlatform?.let { " · ${it.label}" }.orEmpty()
                val subtitleText = if (orderMaxAgeDays == 30 || orderMaxAgeDays == 7) "共 ${metrics.totalCount} 笔有效订单" else "近 30 天 ${metrics.recent30DaysCount} 笔 · 共 ${metrics.totalCount} 笔"
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${rangeLabel}消费概览$platformSuffix", color = Color(0xFFD6DCFF), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(subtitleText, color = Color(0xFF94A3B8), fontSize = 11.sp, style = TabularNumberStyle)
                    }
                    val badgeText = when {
                        activeSyncPlatforms.size > 1 -> "并行同步 ${activeSyncPlatforms.size} 平台"
                        activeSyncPlatforms.size == 1 -> "同步 ${activeSyncPlatforms.first().label}"
                        connectedCount > 0 && backgroundSyncEnabled -> "已连 $connectedCount 平台"
                        connectedCount > 0 -> "同步已暂停"
                        else -> "重置筛选"
                    }
                    val dotColor = when {
                        activeSyncPlatforms.isNotEmpty() -> Color(0xFF60A5FA)
                        connectedCount > 0 && backgroundSyncEnabled -> Color(0xFF34D399)
                        else -> Color(0xFF94A3B8)
                    }
                    Row(
                        modifier = Modifier.linearPressScale(badgeInteraction, 0.94f).clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.09f)).border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                            .clickable(badgeInteraction, null) { LinearHaptics.tick(view); onResetFilters() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LivePulseDot(dotColor, activeSyncPlatforms.isNotEmpty() || (connectedCount > 0 && backgroundSyncEnabled), 6.dp)
                        Text(badgeText, color = Color(0xFFF1F5F9), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("¥", color = Color(0xFFA5B4FC), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 5.dp))
                    Spacer(Modifier.width(4.dp))
                    AnimatedSplitCurrencyText(metrics.totalAmountFen, color = Color.White, integerFontSize = 38.sp, fractionFontSize = 22.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("近 7 天" to metrics.recent7DaysAmountFen, "近 30 天" to metrics.recent30DaysAmountFen, "平均每单" to metrics.averageOrderAmountFen).forEach { (label, fen) ->
                        Column(
                            modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.06f))
                                .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(14.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(label, color = Color(0xFF94A3B8), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            AnimatedCurrencyText(fen, prefix = "¥", color = Color(0xFFF8FAFC), style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold))
                        }
                    }
                }
            }
        }
    }
}

private data class KpiCardSpec(val status: OrderStatus, val title: String, val count: Int, val hint: String, val icon: ImageVector, val accent: Color)

/** 响应式状态指标卡，点击联动筛选订单状态。 */
@Composable
fun BentoKpiGrid(
    metrics: DashboardMetrics, selectedStatus: OrderStatus?, columns: Int = 2,
    onStatusToggle: (OrderStatus) -> Unit, modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val cards = listOf(
        KpiCardSpec(OrderStatus.SHIPPING, "运输中包裹", metrics.shippingCount, "实时跟踪", Icons.Filled.LocalShipping, colors.blue),
        KpiCardSpec(OrderStatus.PENDING_PICKUP, "待签收包裹", metrics.pendingPickupCount, "到站 / 投柜待领取", Icons.Filled.Inventory2, colors.amber),
        KpiCardSpec(OrderStatus.TO_SHIP, "待商家发货", metrics.toShipCount, "等待揽收出库", Icons.Filled.Schedule, colors.amber),
        KpiCardSpec(OrderStatus.TO_PAY, "待付款订单", metrics.toPayCount, if (metrics.toPayCount > 0) "需确认支付" else "暂无待付", Icons.Filled.Payment, colors.rose),
        if (metrics.afterSaleCount > 0) KpiCardSpec(OrderStatus.AFTER_SALE, "售后处理中", metrics.afterSaleCount, "退款 / 售后单", Icons.Filled.Build, colors.violet)
        else KpiCardSpec(OrderStatus.DELIVERED, "已签收完成", metrics.deliveredCount, "签收率 ${(metrics.fulfillmentRate * 100).roundToInt()}%", Icons.Filled.CheckCircle, colors.mint),
    )
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.chunked(columns.coerceAtLeast(1)).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                rowItems.forEach { spec ->
                    val selected = selectedStatus == spec.status
                    LinearCard(
                        modifier = Modifier.weight(1f), shape = RoundedCornerShape(LinearTokens.CardRadius),
                        accentBorder = if (selected) spec.accent else null, selected = selected,
                        glowColor = if (selected) spec.accent else null, onClick = { onStatusToggle(spec.status) },
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(spec.title, color = colors.mutedInk, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                AppleIconBadge(spec.icon, spec.accent)
                            }
                            AnimatedCountText(spec.count, color = colors.ink, style = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp))
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                LinearStatusIcon(spec.status, spec.accent, 11.dp)
                                Text(spec.hint, color = if (selected) spec.accent else colors.mutedInk, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OrderAlertBoard(alerts: List<OrderAlert>, onOrderClick: (Order) -> Unit, modifier: Modifier = Modifier) {
    if (alerts.isEmpty()) return
    val colors = LinearTheme.colors
    var expanded by remember(alerts) { mutableStateOf(false) }
    val visibleAlerts = if (expanded) alerts else alerts.take(3)
    Surface(modifier.fillMaxWidth(), color = colors.surface, border = BorderStroke(1.dp, colors.border), shape = RoundedCornerShape(LinearTokens.CardRadius)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppleIconBadge(Icons.Filled.Warning, colors.amber, size = 26.dp, iconSize = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text("物流预警", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Text("${alerts.size} 条", color = colors.mutedInk, fontSize = 11.sp)
            }
            visibleAlerts.forEach { alert ->
                val accent = if (alert.severity == OrderAlertSeverity.URGENT) colors.rose else colors.amber
                val icon = when (alert.type) {
                    OrderAlertType.PICKUP_OVERDUE -> Icons.Filled.QrCode2
                    OrderAlertType.SHIPPING_STALLED -> Icons.Filled.LocalShipping
                    OrderAlertType.SHIPMENT_DELAYED -> Icons.Filled.Schedule
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceSubtle)
                        .clickable { onOrderClick(alert.order) }.padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(alert.order.title, color = colors.ink, fontWeight = FontWeight.Medium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(alert.message, color = colors.mutedInk, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(alert.badgeText, color = accent, fontWeight = FontWeight.SemiBold, fontSize = 10.sp,
                        modifier = Modifier.clip(CircleShape).background(accent.copy(alpha = 0.13f)).padding(horizontal = 7.dp, vertical = 4.dp))
                }
            }
            if (alerts.size > 3) {
                TextButton(onClick = { expanded = !expanded }, modifier = Modifier.align(Alignment.End)) {
                    Text(if (expanded) "收起" else "查看全部 ${alerts.size} 条", color = colors.accentBright, fontSize = 11.sp)
                }
            }
        }
    }
}

/** 高亮驿站待取件票据看板：呼吸琥珀边框 + 左右弹性滑动与快捷操作。 */
@Composable
fun PriorityPickupBoard(
    orders: List<Order>, totalPickupCount: Int, onMarkPickedUp: (Order) -> Unit,
    onCopied: (String) -> Unit, onOrderClick: (Order) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = LinearTheme.colors
    val borderAlpha by rememberInfiniteTransition(label = "pickupBorderPulse").animateFloat(
        0.32f, 0.72f, infiniteRepeatable(tween(1900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pickupAlpha",
    )
    Surface(Modifier.fillMaxWidth(), color = colors.pickupBg, border = BorderStroke(1.dp, colors.amber.copy(alpha = borderAlpha)), shape = RoundedCornerShape(LinearTokens.CardRadius)) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppleIconBadge(Icons.Filled.QrCode2, colors.amber, size = 26.dp, iconSize = 15.dp)
                Spacer(Modifier.width(8.dp))
                Text("驿站待取件", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    LivePulseDot(colors.amber, true, 5.dp)
                    Text("$totalPickupCount 个包裹待取", color = colors.amber, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, style = TabularNumberStyle)
                }
            }
            orders.take(5).forEach { order ->
                val code = order.shipment?.pickupCode?.takeIf(String::isNotBlank)
                val station = order.shipment?.pickupStation?.takeIf(String::isNotBlank) ?: "暂未获取取件地址"
                val rowSource = remember(order.id) { MutableInteractionSource() }
                val pickupSource = remember(order.id) { MutableInteractionSource() }
                val density = LocalDensity.current
                val maxDragPx = with(density) { 82.dp.toPx() }
                val triggerPx = with(density) { 54.dp.toPx() }
                val dragOffsetX = remember(order.id) { Animatable(0f) }
                val rowScope = rememberCoroutineScope()
                var hapticFired by remember(order.id) { mutableStateOf(false) }
                val offset = dragOffsetX.value
                val swipeProgress = (abs(offset) / triggerPx).coerceIn(0f, 1f)
                val swipingRight = offset > 2f
                val swipingLeft = offset < -2f && code != null

                Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))) {
                    if (swipingRight || swipingLeft) {
                        val tint = if (swipingRight) colors.mint else colors.amber
                        Row(
                            modifier = Modifier.matchParentSize().background(tint.copy(alpha = 0.16f + 0.12f * swipeProgress)).padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (swipingRight) Arrangement.Start else Arrangement.End,
                        ) {
                            if (swipingRight) {
                                Icon(Icons.Filled.Check, null, tint = tint, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(5.dp))
                                Text(if (swipeProgress >= 1f) "松手标为已取" else "右滑已取件", color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            } else {
                                Text(if (swipeProgress >= 1f) "松手复制取件码" else "左滑复制", color = tint, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                Spacer(Modifier.width(5.dp))
                                Icon(Icons.Filled.ContentCopy, null, tint = tint, modifier = Modifier.size(15.dp))
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(dragOffsetX.value.roundToInt(), 0) }
                            .pointerInput(order.id, code) {
                                detectHorizontalDragGestures(
                                    onDragStart = { hapticFired = false },
                                    onHorizontalDrag = { change, drag ->
                                        change.consume()
                                        val next = (dragOffsetX.value + drag).coerceIn(if (code != null) -maxDragPx else 0f, maxDragPx)
                                        rowScope.launch { dragOffsetX.snapTo(next) }
                                        val past = abs(next) >= triggerPx
                                        if (past && !hapticFired) { hapticFired = true; LinearHaptics.tick(view) } else if (!past) hapticFired = false
                                    },
                                    onDragEnd = {
                                        val v = dragOffsetX.value
                                        if (v >= triggerPx) { LinearHaptics.confirm(view); onMarkPickedUp(order) }
                                        else if (v <= -triggerPx && code != null) { LinearHaptics.confirm(view); context.copyPlainText(code); onCopied("已复制取件码 $code") }
                                        rowScope.launch { dragOffsetX.animateTo(0f, LinearTokens.SpringBouncy) }
                                    },
                                    onDragCancel = { rowScope.launch { dragOffsetX.animateTo(0f, LinearTokens.SpringBouncy) } },
                                )
                            }
                            .linearPressScale(rowSource, 0.985f)
                            .clip(RoundedCornerShape(14.dp)).background(colors.pickupItemBg)
                            .border(1.dp, colors.pickupBorder.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                            .clickable(rowSource, null) { LinearHaptics.tick(view); onOrderClick(order) }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ProductThumbnail(order.items.firstOrNull()?.imageUrl, order.title, order.platform, size = 44.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(code ?: "暂未获取取件码", color = colors.amber, fontWeight = FontWeight.Bold, fontSize = if (code == null) 13.sp else 18.sp, style = TabularNumberStyle)
                            Text(order.title, color = colors.secondaryInk, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("取件地址：$station", color = colors.secondaryInk, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (code != null) CopyActionButton(onCopy = { context.copyPlainText(code); onCopied("已复制取件码 $code") })
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier.linearPressScale(pickupSource, 0.93f).clip(CircleShape)
                                .background(colors.mint.copy(alpha = 0.14f)).border(1.dp, colors.mint.copy(alpha = 0.30f), CircleShape)
                                .clickable(pickupSource, null) { LinearHaptics.confirm(view); onMarkPickedUp(order) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) { Text("已取", color = colors.mint, fontWeight = FontWeight.SemiBold, fontSize = 11.sp) }
                    }
                }
            }
        }
    }
}

/** 平台消费占比圆环图与交互式图例面板。 */
@Composable
fun PlatformDonutChartPanel(
    metrics: DashboardMetrics, selectedPlatform: ShoppingPlatform?,
    onPlatformSelected: (ShoppingPlatform?) -> Unit, modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val breakdownMap = remember(metrics.platformBreakdowns) { metrics.platformBreakdowns.associateBy(PlatformBreakdown::platform) }
    val selectedBreakdown = selectedPlatform?.let { breakdownMap[it] }
    val centerTitle = selectedPlatform?.label ?: "全平台"
    val centerAmount = if (selectedPlatform != null) selectedBreakdown?.totalAmountFen ?: 0L else metrics.totalAmountFen
    val centerCount = if (selectedPlatform != null) selectedBreakdown?.orderCount ?: 0 else metrics.totalCount

    val sweepProgress = remember { Animatable(0f) }
    LaunchedEffect(metrics.platformBreakdowns) {
        sweepProgress.snapTo(0.15f)
        sweepProgress.animateTo(1f, tween(680, easing = FastOutSlowInEasing))
    }
    val activeBreakdowns = remember(metrics.platformBreakdowns) { metrics.platformBreakdowns.filter { it.totalAmountFen > 0L } }
    val segmentAlphas = activeBreakdowns.associate { it.platform to animateFloatAsState(if (selectedPlatform == null || selectedPlatform == it.platform) 1f else 0.22f, tween(220), label = "donutA_${it.platform.name}").value }
    val segmentWidths = activeBreakdowns.associate { it.platform to animateDpAsState(if (selectedPlatform == it.platform) 18.dp else 13.dp, spring(0.65f, 460f), label = "donutW_${it.platform.name}").value }
    val segmentPops = activeBreakdowns.associate { it.platform to animateFloatAsState(if (selectedPlatform == it.platform) 1f else 0f, spring(0.62f, 420f), label = "donutP_${it.platform.name}").value }
    val segmentColors = activeBreakdowns.associate { it.platform to platformColor(it.platform, colors.isDark) }

    DashboardPanel(
        title = "平台消费占比", subtitle = "点击扇区或图例快速筛选平台",
        action = {
            if (selectedPlatform != null) TextButton(onClick = { LinearHaptics.tick(view); onPlatformSelected(null) }) {
                Text("重置", color = colors.accentBright, fontSize = 12.sp)
            }
        },
        modifier = modifier,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(Modifier.size(124.dp), contentAlignment = Alignment.Center) {
                val trackColor = colors.divider
                Canvas(
                    Modifier.fillMaxSize().padding(10.dp).pointerInput(activeBreakdowns, selectedPlatform) {
                        if (activeBreakdowns.isEmpty()) return@pointerInput
                        detectTapGestures { tap ->
                            val dx = tap.x - size.width / 2f; val dy = tap.y - size.height / 2f
                            val dist = hypot(dx, dy); val half = minOf(size.width, size.height) / 2f
                            if (dist in (half - 24.dp.toPx()).coerceAtLeast(8f)..(half + 10.dp.toPx())) {
                                val norm = (((atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat() + 90f) % 360f + 360f) % 360f
                                var acc = 0f
                                for (item in activeBreakdowns) {
                                    val span = item.shareRatio * 360f
                                    if (norm in acc..(acc + span)) {
                                        LinearHaptics.tick(view)
                                        onPlatformSelected(if (selectedPlatform == item.platform) null else item.platform)
                                        break
                                    }
                                    acc += span
                                }
                            }
                        }
                    },
                ) {
                    if (activeBreakdowns.isEmpty()) {
                        drawArc(trackColor, -90f, 360f, false, style = Stroke(13.dp.toPx(), cap = StrokeCap.Butt))
                    } else {
                        var startAngle = -90f
                        val gap = if (activeBreakdowns.size > 1) 3.5f else 0f
                        val p = sweepProgress.value
                        val popDist = 3.5.dp.toPx()
                        activeBreakdowns.forEach { item ->
                            val full = item.shareRatio * 360f
                            val sweep = ((full - gap) * p).coerceAtLeast(1.5f)
                            val midRad = (startAngle + sweep / 2f) * PI / 180.0
                            val pop = segmentPops[item.platform] ?: 0f
                            drawArc(
                                color = (segmentColors[item.platform] ?: Color.Gray).copy(alpha = segmentAlphas[item.platform] ?: 1f),
                                startAngle = startAngle, sweepAngle = sweep, useCenter = false,
                                topLeft = Offset((cos(midRad) * popDist * pop).toFloat(), (sin(midRad) * popDist * pop).toFloat()),
                                size = Size(size.width, size.height),
                                style = Stroke((segmentWidths[item.platform] ?: 13.dp).toPx(), cap = StrokeCap.Round),
                            )
                            startAngle += full * p
                        }
                    }
                }
                AnimatedContent(
                    targetState = Triple(centerTitle, centerAmount, centerCount),
                    transitionSpec = { (scaleIn(initialScale = 0.90f, animationSpec = tween(200)) + fadeIn(tween(180))) togetherWith (scaleOut(targetScale = 0.92f) + fadeOut(tween(140))) },
                    label = "donutCenter",
                ) { (t, amount, cnt) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(t, color = colors.mutedInk, fontSize = 10.sp)
                        AnimatedCurrencyText(amount, prefix = "¥", color = colors.ink, style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp))
                        Text("$cnt 笔", color = colors.mutedInk, fontSize = 10.sp, style = TabularNumberStyle)
                    }
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                val legendPlatforms = remember(breakdownMap, selectedPlatform) {
                    ShoppingPlatform.entries.filter { p -> p != ShoppingPlatform.OTHER || breakdownMap.containsKey(p) || selectedPlatform == p }
                }
                legendPlatforms.forEach { platform ->
                    val item = breakdownMap[platform]
                    val accent = platformColor(platform, colors.isDark)
                    val isSelected = selectedPlatform == platform
                    val ratio = item?.shareRatio ?: 0f
                    val animatedRatio by animateFloatAsState(ratio, tween(520, easing = FastOutSlowInEasing), label = "barR_${platform.name}")
                    val rowSource = remember(platform) { MutableInteractionSource() }
                    val rowBg by animateColorAsState(if (isSelected) accent.copy(alpha = if (colors.isDark) 0.14f else 0.10f) else Color.Transparent, tween(160), label = "legBg_${platform.name}")
                    Column(
                        modifier = Modifier.fillMaxWidth().linearPressScale(rowSource, 0.97f).clip(RoundedCornerShape(10.dp)).background(rowBg)
                            .border(1.dp, if (isSelected) accent.copy(alpha = 0.38f) else Color.Transparent, RoundedCornerShape(10.dp))
                            .clickable(rowSource, null) { LinearHaptics.tick(view); onPlatformSelected(if (isSelected) null else platform) }
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                            Spacer(Modifier.width(6.dp))
                            Text(platform.label, color = if (isSelected) colors.ink else colors.secondaryInk, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(if (item != null) "${item.orderCount}笔 · ${(ratio * 100).roundToInt()}%" else "0笔", color = colors.mutedInk, fontSize = 11.sp, style = TabularNumberStyle)
                        }
                        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.divider)) {
                            if (animatedRatio > 0f) Box(Modifier.fillMaxWidth(animatedRatio.coerceAtLeast(0.04f)).fillMaxHeight().clip(CircleShape).background(accent))
                        }
                    }
                }
            }
        }
    }
}

private data class QuickActionSpec(val icon: ImageVector, val label: String, val accent: Color, val onClick: () -> Unit)

/** 订单履约分段条 + 快捷控制台 + 后台同步动态状态条。 */
@Composable
fun FulfillmentAndQuickControlPanel(
    metrics: DashboardMetrics, connectedPlatforms: Set<ShoppingPlatform>, platformNeedsRelogin: Set<ShoppingPlatform>,
    activeSyncPlatforms: Set<ShoppingPlatform>, backgroundSyncEnabled: Boolean, userPhone: String = "",
    onCaptureClipboard: () -> Unit, onRefreshAllTracking: () -> Unit, onSyncAllNow: () -> Unit,
    onImport: () -> Unit, onImportScreenshot: () -> Unit = {}, onConnectPlatform: (ShoppingPlatform) -> Unit,
    onOpenSyncSettings: () -> Unit = {}, onOpenPhoneLookup: () -> Unit = {}, onOpenPickupCodeLookup: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val total = metrics.totalCount.coerceAtLeast(1)
    val segments = buildList {
        add(OrderStatus.DELIVERED to metrics.deliveredCount)
        add(OrderStatus.SHIPPING to metrics.shippingCount)
        add(OrderStatus.PENDING_PICKUP to metrics.pendingPickupOrders.count { it.status == OrderStatus.PENDING_PICKUP })
        add(OrderStatus.TO_SHIP to metrics.toShipCount)
        add(OrderStatus.TO_PAY to metrics.toPayCount)
        if (metrics.afterSaleCount > 0 || (metrics.refundedCount == 0 && metrics.canceledCount == 0)) add(OrderStatus.AFTER_SALE to metrics.afterSaleCount)
        if (metrics.refundedCount > 0) add(OrderStatus.REFUNDED to metrics.refundedCount)
        if (metrics.canceledCount > 0) add(OrderStatus.CANCELED to metrics.canceledCount)
    }

    DashboardPanel(
        title = "订单进度与常用功能",
        subtitle = if (metrics.activeInProgressCount > 0) "${metrics.activeInProgressCount} 笔订单进行中" else "全部订单已完结",
        modifier = modifier,
    ) {
        Row(Modifier.fillMaxWidth().height(9.dp).clip(CircleShape).background(colors.divider), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (metrics.totalCount > 0) segments.forEach { (status, count) ->
                val w by animateFloatAsState(if (count > 0) count.toFloat() / total else 0f, tween(480, easing = FastOutSlowInEasing), label = "seg_${status.name}")
                if (w > 0.001f) Box(Modifier.weight(w).fillMaxHeight().clip(CircleShape).background(statusColor(status, colors)))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            segments.forEach { (status, count) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor(status, colors)))
                    Text("${status.label.take(2)} $count", color = colors.mutedInk, fontSize = 10.sp, style = TabularNumberStyle)
                }
            }
        }

        if (platformNeedsRelogin.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.pickupBg)
                    .border(1.dp, colors.pickupBorder, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.WarningAmber, null, tint = colors.amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("${platformNeedsRelogin.joinToString("、") { it.label }} 登录态过期", color = colors.ink, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "重新登录", color = colors.amber, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(CircleShape).clickable { LinearHaptics.tick(view); onConnectPlatform(platformNeedsRelogin.first()) }.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        } else if (connectedPlatforms.isNotEmpty()) {
            val isSyncing = activeSyncPlatforms.isNotEmpty()
            val syncText = when {
                activeSyncPlatforms.size > 1 -> "正在并行同步 ${activeSyncPlatforms.joinToString("、") { it.label }}…"
                activeSyncPlatforms.size == 1 -> "正在同步 ${activeSyncPlatforms.first().label} 订单…"
                !backgroundSyncEnabled -> "进店自动扫描已暂停 · 可手动点击同步"
                else -> "进入应用自动扫描 · 已连 ${connectedPlatforms.size} 个平台"
            }
            val syncTint = if (isSyncing) colors.blue else if (backgroundSyncEnabled) colors.mint else colors.mutedInk
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceSubtle)
                    .border(1.dp, colors.border, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpinningSyncIcon(isSyncing, syncTint, 15.dp)
                Spacer(Modifier.width(7.dp))
                Text(syncText, color = colors.secondaryInk, fontSize = 11.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (backgroundSyncEnabled && !isSyncing) LivePulseDot(colors.mint, true, 5.dp)
            }
        }

        val actions = listOf(
            QuickActionSpec(Icons.Filled.ContentPasteSearch, "识别复制的快递", colors.blue, onCaptureClipboard),
            QuickActionSpec(Icons.Filled.Refresh, "刷新物流进度", colors.mint, onRefreshAllTracking),
            QuickActionSpec(Icons.Filled.Sync, if (connectedPlatforms.isNotEmpty()) "同步平台订单" else "登录平台同步", colors.violet, if (connectedPlatforms.isNotEmpty()) onSyncAllNow else onOpenSyncSettings),
            QuickActionSpec(Icons.Filled.AddPhotoAlternate, "截图导入订单", colors.amber, onImportScreenshot),
            QuickActionSpec(Icons.Filled.UploadFile, "导入订单表格", colors.teal, onImport),
            QuickActionSpec(Icons.Filled.PhoneAndroid, if (userPhone.length >= 4) "手机号查件（${userPhone.takeLast(4)}）" else "手机号查各大快递", colors.blue, onOpenPhoneLookup),
            QuickActionSpec(Icons.Filled.QrCode2, "查询取件码", colors.blue, onOpenPickupCodeLookup),
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { a -> QuickControlButton(a.icon, a.label, a.accent, a.onClick, Modifier.weight(1f)) }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun QuickControlButton(icon: ImageVector, label: String, accent: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier.linearPressScale(source, 0.96f).clip(shape).background(colors.surfaceElevated)
            .border(1.dp, colors.border, shape).clickable(source, null) { LinearHaptics.tick(view); onClick() }
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        AppleIconBadge(icon, accent, size = 22.dp, iconSize = 13.dp, cornerRadius = 6.dp)
        Spacer(Modifier.width(7.dp))
        Text(label, color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
