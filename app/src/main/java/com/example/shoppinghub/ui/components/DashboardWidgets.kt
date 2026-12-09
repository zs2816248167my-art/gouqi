package com.example.shoppinghub.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPasteSearch
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.PhoneAndroid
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.integration.PlatformSessionStore
import com.example.shoppinghub.data.model.DashboardMetrics
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PlatformBreakdown
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.LinearTokens
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.platformColor
import com.example.shoppinghub.ui.theme.statusColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/** 统一 Linear × Apple 仪表盘面板容器，提供斜向镜面玻璃描边与温润圆角。 */
@Composable
fun DashboardPanel(
    title: String,
    subtitle: String? = null,
    action: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LinearTheme.colors
    LinearCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LinearTokens.CardRadius),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        color = colors.ink,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        letterSpacing = (-0.2).sp,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(subtitle, color = colors.mutedInk, fontSize = 11.sp)
                    }
                }
                action?.invoke()
            }
            content()
        }
    }
}

private fun orderAgeRangeLabel(days: Int): String = when (days) {
    7 -> "近 7 天"
    30 -> "近 30 天"
    90 -> "近 3 个月"
    180 -> "近半年"
    365 -> "近 1 年"
    0 -> "全部时间"
    else -> "近 $days 天"
}

/** 主页概览时间窗口快捷切换条，支持近7天至全部时间并持久化同步到设置。 */
@Composable
fun DashboardTimeRangeBar(
    selectedDays: Int,
    onSelectDays: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val options = remember {
        listOf(
            7 to "近7天",
            30 to "近30天",
            90 to "近3个月",
            180 to "近半年",
            365 to "近1年",
            0 to "全部",
        )
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "查看范围",
            color = colors.mutedInk,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEach { (days, label) ->
                LinearFilterPill(
                    label = label,
                    selected = selectedDays == days,
                    accentColor = colors.accentBright,
                    onClick = { onSelectDays(days) },
                )
            }
        }
    }
}

/** 主页购物 App 选择条，支持按淘宝、天猫、京东、拼多多、抖音或全部平台实时切换查看。 */
@Composable
fun DashboardPlatformBar(
    selectedPlatform: ShoppingPlatform?,
    platformOrderCounts: Map<ShoppingPlatform, Int>,
    onSelectPlatform: (ShoppingPlatform?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val totalCount = remember(platformOrderCounts) { platformOrderCounts.values.sum() }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = "购物软件",
            color = colors.mutedInk,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinearFilterPill(
                label = if (totalCount > 0) "全部 ($totalCount)" else "全部",
                selected = selectedPlatform == null,
                accentColor = colors.accentBright,
                onClick = { onSelectPlatform(null) },
            )
            ShoppingPlatform.entries.forEach { platform ->
                val accent = platformColor(platform, colors.isDark)
                val count = platformOrderCounts[platform] ?: 0
                LinearFilterPill(
                    label = if (count > 0) "${platform.label} ($count)" else platform.label,
                    selected = selectedPlatform == platform,
                    accentColor = accent,
                    leadingDotColor = accent,
                    onClick = {
                        onSelectPlatform(if (selectedPlatform == platform) null else platform)
                    },
                )
            }
        }
    }
}

/** Apple Wallet 质感 × Linear 流光消费驾驶舱卡片，含点阵网格、斜向镜面高光与大小字号分离金额。 */
@Composable
fun SpendingHeroBanner(
    metrics: DashboardMetrics,
    connectedCount: Int,
    activeSyncPlatforms: Set<ShoppingPlatform>,
    backgroundSyncEnabled: Boolean,
    orderMaxAgeDays: Int = PlatformSessionStore.DEFAULT_ORDER_MAX_AGE_DAYS,
    selectedPlatform: ShoppingPlatform? = null,
    onResetFilters: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val shape = RoundedCornerShape(LinearTokens.HeroRadius)
    val transition = rememberInfiniteTransition(label = "heroAmbient")
    val driftPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "heroDrift",
    )
    // 135° Apple Wallet 镜面流光掠过：切换维度即刻触发，并柔和周期重播
    val sweepAnim = remember { Animatable(0f) }
    LaunchedEffect(orderMaxAgeDays, selectedPlatform) {
        while (true) {
            sweepAnim.snapTo(0f)
            sweepAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 920, easing = FastOutSlowInEasing),
            )
            delay(6500L)
        }
    }

    val badgeInteraction = remember { MutableInteractionSource() }
    val heroStart = Color(0xFF0C0E16)
    val heroEnd = Color(0xFF14182D)
    val indigoGlow = colors.accent
    val cyanGlow = Color(0xFF38BDF8)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (colors.isDark) 14.dp else 18.dp,
                shape = shape,
                ambientColor = colors.accent.copy(alpha = 0.25f),
                spotColor = Color.Black.copy(alpha = 0.35f),
            ),
        shape = shape,
        color = heroStart,
        border = BorderStroke(
            width = 1.dp,
            brush = Brush.linearGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.28f),
                    Color.White.copy(alpha = 0.08f),
                    Color.White.copy(alpha = 0.16f),
                ),
                start = Offset.Zero,
                end = Offset(600f, 450f),
            ),
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.linearGradient(listOf(heroStart, heroEnd))),
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                // 极细点阵网格纹理
                val step = 18.dp.toPx()
                val dotColor = Color.White.copy(alpha = 0.05f)
                var x = step * 0.6f
                while (x < size.width) {
                    var y = step * 0.6f
                    while (y < size.height) {
                        drawCircle(color = dotColor, radius = 0.9.dp.toPx(), center = Offset(x, y))
                        y += step
                    }
                    x += step
                }

                // 缓慢呼吸漂移的双径向环境光晕
                val primaryCenter = Offset(
                    x = size.width * (0.82f - driftPhase * 0.14f),
                    y = size.height * (0.14f + driftPhase * 0.12f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(indigoGlow.copy(alpha = 0.36f), Color.Transparent),
                        center = primaryCenter,
                        radius = size.maxDimension * 0.56f,
                    ),
                    center = primaryCenter,
                    radius = size.maxDimension * 0.56f,
                )

                val secondaryCenter = Offset(
                    x = size.width * (0.18f + driftPhase * 0.16f),
                    y = size.height * (0.88f - driftPhase * 0.10f),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(cyanGlow.copy(alpha = 0.15f), Color.Transparent),
                        center = secondaryCenter,
                        radius = size.maxDimension * 0.45f,
                    ),
                    center = secondaryCenter,
                    radius = size.maxDimension * 0.45f,
                )

                // Apple 玻璃斜向柔和镜面高光带
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.07f),
                            Color.Transparent,
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width * 0.6f, size.height * 0.48f),
                    ),
                )

                // 周期性 135° 斜向镜面扫光
                val sweepP = sweepAnim.value
                if (sweepP in 0.01f..0.99f) {
                    val xStart = -size.width * 0.35f + sweepP * (size.width * 1.7f)
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.09f),
                                Color.Transparent,
                            ),
                            start = Offset(xStart, 0f),
                            end = Offset(xStart + size.width * 0.36f, size.height * 0.72f),
                        ),
                    )
                }
            }

            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(15.dp)) {
                val rangeLabel = orderAgeRangeLabel(orderMaxAgeDays)
                val platformSuffix = selectedPlatform?.let { " · ${it.label}" }.orEmpty()
                val subtitleText = if (orderMaxAgeDays == 30 || orderMaxAgeDays == 7) {
                    "共 ${metrics.totalCount} 笔有效订单"
                } else {
                    "近 30 天 ${metrics.recent30DaysCount} 笔 · 共 ${metrics.totalCount} 笔"
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            "${rangeLabel}消费概览$platformSuffix",
                            color = Color(0xFFD6DCFF),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            subtitleText,
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            style = TabularNumberStyle,
                        )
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
                    val dotActive = activeSyncPlatforms.isNotEmpty() || (connectedCount > 0 && backgroundSyncEnabled)

                    Row(
                        modifier = Modifier
                            .linearPressScale(interactionSource = badgeInteraction, pressedScale = 0.94f)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.09f))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                            .clickable(
                                interactionSource = badgeInteraction,
                                indication = null,
                                onClick = {
                                    LinearHaptics.tick(view)
                                    onResetFilters()
                                },
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LivePulseDot(color = dotColor, active = dotActive, size = 6.dp)
                        Text(badgeText, color = Color(0xFFF1F5F9), fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }

                // Apple Wallet 大小字号分离金额排版
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "¥",
                        color = Color(0xFFA5B4FC),
                        fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    AnimatedSplitCurrencyText(
                        amountFen = metrics.totalAmountFen,
                        color = Color.White,
                        integerFontSize = 38.sp,
                        fractionFontSize = 22.sp,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HeroMiniStat(
                        label = "近 7 天",
                        amountFen = metrics.recent7DaysAmountFen,
                        modifier = Modifier.weight(1f),
                    )
                    HeroMiniStat(
                        label = "近 30 天",
                        amountFen = metrics.recent30DaysAmountFen,
                        modifier = Modifier.weight(1f),
                    )
                    HeroMiniStat(
                        label = "平均每单",
                        amountFen = metrics.averageOrderAmountFen,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeroMiniStat(
    label: String,
    amountFen: Long,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(1.dp, Color.White.copy(alpha = 0.11f), RoundedCornerShape(14.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            label,
            color = Color(0xFF94A3B8),
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        AnimatedCurrencyText(
            amountFen = amountFen,
            prefix = "¥",
            color = Color(0xFFF8FAFC),
            style = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Bold),
        )
    }
}

/** 响应式状态指标卡，点击联动筛选订单状态并带触觉回弹。 */
@Composable
fun BentoKpiGrid(
    metrics: DashboardMetrics,
    selectedStatus: OrderStatus?,
    columns: Int = 2,
    onStatusToggle: (OrderStatus) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val showAfterSale = metrics.afterSaleCount > 0
    val cards = listOf(
        KpiCardSpec(
            status = OrderStatus.SHIPPING,
            title = "运输中包裹",
            count = metrics.shippingCount,
            hint = "实时跟踪",
            icon = Icons.Filled.LocalShipping,
            accent = colors.blue,
        ),
        KpiCardSpec(
            status = OrderStatus.PENDING_PICKUP,
            title = "待签收包裹",
            count = metrics.pendingPickupCount,
            hint = "到站 / 投柜待领取",
            icon = Icons.Filled.Inventory2,
            accent = colors.amber,
        ),
        KpiCardSpec(
            status = OrderStatus.TO_SHIP,
            title = "待商家发货",
            count = metrics.toShipCount,
            hint = "等待揽收出库",
            icon = Icons.Filled.Schedule,
            accent = colors.amber,
        ),
        KpiCardSpec(
            status = OrderStatus.TO_PAY,
            title = "待付款订单",
            count = metrics.toPayCount,
            hint = if (metrics.toPayCount > 0) "需确认支付" else "暂无待付",
            icon = Icons.Filled.Payment,
            accent = colors.rose,
        ),
        if (showAfterSale) {
            KpiCardSpec(
                status = OrderStatus.AFTER_SALE,
                title = "售后处理中",
                count = metrics.afterSaleCount,
                hint = "退款 / 售后单",
                icon = Icons.Filled.Build,
                accent = colors.violet,
            )
        } else {
            KpiCardSpec(
                status = OrderStatus.DELIVERED,
                title = "已签收完成",
                count = metrics.deliveredCount,
                hint = "签收率 ${(metrics.fulfillmentRate * 100).roundToInt()}%",
                icon = Icons.Filled.CheckCircle,
                accent = colors.mint,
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
    val count: Int,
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
    val colors = LinearTheme.colors
    LinearCard(
        modifier = modifier,
        shape = RoundedCornerShape(LinearTokens.CardRadius),
        accentBorder = if (selected) spec.accent else null,
        selected = selected,
        glowColor = if (selected) spec.accent else null,
        onClick = onClick,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    spec.title,
                    color = colors.mutedInk,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                AppleIconBadge(
                    icon = spec.icon,
                    tint = spec.accent,
                    size = 28.dp,
                    iconSize = 15.dp,
                    cornerRadius = 8.dp,
                )
            }
            AnimatedCountText(
                count = spec.count,
                color = colors.ink,
                style = TextStyle(
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.7).sp,
                ),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                LinearStatusIcon(status = spec.status, color = spec.accent, size = 11.dp)
                Text(
                    spec.hint,
                    color = if (selected) spec.accent else colors.mutedInk,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 高亮驿站待取件票据看板：呼吸琥珀边框 + 全圆角触觉复制与“已取”操作。 */
@Composable
fun PriorityPickupBoard(
    orders: List<Order>,
    totalPickupCount: Int,
    onMarkPickedUp: (Order) -> Unit,
    onCopied: (String) -> Unit,
    onOrderClick: (Order) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = LinearTheme.colors
    val pulse = rememberInfiniteTransition(label = "pickupBorderPulse")
    val borderAlpha by pulse.animateFloat(
        initialValue = 0.32f,
        targetValue = 0.72f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pickupAlpha",
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = colors.pickupBg,
        border = BorderStroke(1.dp, colors.amber.copy(alpha = borderAlpha)),
        shape = RoundedCornerShape(LinearTokens.CardRadius),
    ) {
        Column(Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AppleIconBadge(
                    icon = Icons.Filled.QrCode2,
                    tint = colors.amber,
                    size = 26.dp,
                    iconSize = 15.dp,
                    cornerRadius = 8.dp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    "驿站待取件",
                    color = colors.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    modifier = Modifier.weight(1f),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    LivePulseDot(color = colors.amber, active = true, size = 5.dp)
                    Text(
                        "$totalPickupCount 个包裹待取",
                        color = colors.amber,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        style = TabularNumberStyle,
                    )
                }
            }

            orders.take(5).forEach { order ->
                val shipment = order.shipment
                val code = shipment?.pickupCode?.takeIf(String::isNotBlank)
                val station = shipment?.pickupStation?.takeIf(String::isNotBlank)
                    ?: "暂未获取取件地址"
                val rowInteraction = remember(order.id) { MutableInteractionSource() }
                val pickupInteraction = remember(order.id) { MutableInteractionSource() }
                val density = LocalDensity.current
                val maxDragPx = with(density) { 82.dp.toPx() }
                val triggerThresholdPx = with(density) { 54.dp.toPx() }
                val dragOffsetX = remember(order.id) { Animatable(0f) }
                val rowScope = rememberCoroutineScope()
                var thresholdHapticFired by remember(order.id) { mutableStateOf(false) }

                val currentOffset = dragOffsetX.value
                val swipeProgress = (abs(currentOffset) / triggerThresholdPx).coerceIn(0f, 1f)
                val isSwipingRight = currentOffset > 2f
                val isSwipingLeft = currentOffset < -2f && code != null

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp)),
                ) {
                    // 滑动快捷底层操作槽
                    if (isSwipingRight || isSwipingLeft) {
                        Row(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    if (isSwipingRight) {
                                        colors.mint.copy(alpha = 0.16f + 0.12f * swipeProgress)
                                    } else {
                                        colors.amber.copy(alpha = 0.16f + 0.12f * swipeProgress)
                                    },
                                )
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = if (isSwipingRight) Arrangement.Start else Arrangement.End,
                        ) {
                            if (isSwipingRight) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = colors.mint,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (swipeProgress >= 1f) "松手标为已取" else "右滑已取件",
                                    color = colors.mint,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            } else {
                                Text(
                                    text = if (swipeProgress >= 1f) "松手复制取件码" else "左滑复制",
                                    color = colors.amber,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Spacer(Modifier.width(5.dp))
                                Icon(
                                    imageVector = Icons.Filled.ContentCopy,
                                    contentDescription = null,
                                    tint = colors.amber,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .offset { IntOffset(dragOffsetX.value.roundToInt(), 0) }
                            .pointerInput(order.id, code) {
                                detectHorizontalDragGestures(
                                    onDragStart = { thresholdHapticFired = false },
                                    onHorizontalDrag = { change, dragAmount ->
                                        change.consume()
                                        val minBound = if (code != null) -maxDragPx else 0f
                                        val next = (dragOffsetX.value + dragAmount).coerceIn(minBound, maxDragPx)
                                        rowScope.launch { dragOffsetX.snapTo(next) }
                                        val pastThreshold = abs(next) >= triggerThresholdPx
                                        if (pastThreshold && !thresholdHapticFired) {
                                            thresholdHapticFired = true
                                            LinearHaptics.tick(view)
                                        } else if (!pastThreshold) {
                                            thresholdHapticFired = false
                                        }
                                    },
                                    onDragEnd = {
                                        val finalOffset = dragOffsetX.value
                                        if (finalOffset >= triggerThresholdPx) {
                                            LinearHaptics.confirm(view)
                                            onMarkPickedUp(order)
                                        } else if (finalOffset <= -triggerThresholdPx && code != null) {
                                            LinearHaptics.confirm(view)
                                            context.copyPlainText(code)
                                            onCopied("已复制取件码 $code")
                                        }
                                        rowScope.launch {
                                            dragOffsetX.animateTo(
                                                targetValue = 0f,
                                                animationSpec = LinearTokens.SpringBouncy,
                                            )
                                        }
                                    },
                                    onDragCancel = {
                                        rowScope.launch {
                                            dragOffsetX.animateTo(
                                                targetValue = 0f,
                                                animationSpec = LinearTokens.SpringBouncy,
                                            )
                                        }
                                    },
                                )
                            }
                            .linearPressScale(interactionSource = rowInteraction, pressedScale = 0.985f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.pickupItemBg)
                            .border(1.dp, colors.pickupBorder.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                            .clickable(
                                interactionSource = rowInteraction,
                                indication = null,
                            ) {
                                LinearHaptics.tick(view)
                                onOrderClick(order)
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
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
                                code ?: "暂未获取取件码",
                                color = colors.amber,
                                fontWeight = FontWeight.Bold,
                                fontSize = if (code == null) 13.sp else 18.sp,
                                style = TabularNumberStyle,
                            )
                            Text(
                                order.title,
                                color = colors.secondaryInk,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "取件地址：$station",
                                color = colors.secondaryInk,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (code != null) {
                            CopyActionButton(
                                onCopy = {
                                    context.copyPlainText(code)
                                    onCopied("已复制取件码 $code")
                                },
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .linearPressScale(interactionSource = pickupInteraction, pressedScale = 0.93f)
                                .clip(CircleShape)
                                .background(colors.mint.copy(alpha = 0.14f))
                                .border(1.dp, colors.mint.copy(alpha = 0.30f), CircleShape)
                                .clickable(
                                    interactionSource = pickupInteraction,
                                    indication = null,
                                ) {
                                    LinearHaptics.confirm(view)
                                    onMarkPickedUp(order)
                                }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                        ) {
                            Text("已取", color = colors.mint, fontWeight = FontWeight.SemiBold, fontSize = 11.sp)
                        }
                    }
                }
            }
        }
    }
}

/** 平台消费占比圆环图与交互式图例面板，支持入场扫掠与选中弧段高亮放大。 */
@Composable
fun PlatformDonutChartPanel(
    metrics: DashboardMetrics,
    selectedPlatform: ShoppingPlatform?,
    onPlatformSelected: (ShoppingPlatform?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val breakdownMap = remember(metrics.platformBreakdowns) {
        metrics.platformBreakdowns.associateBy(PlatformBreakdown::platform)
    }
    val selectedBreakdown = selectedPlatform?.let { breakdownMap[it] }
    val centerTitle = selectedPlatform?.label ?: "全平台"
    val centerAmount = if (selectedPlatform != null) {
        selectedBreakdown?.totalAmountFen ?: 0L
    } else {
        metrics.totalAmountFen
    }
    val centerCount = if (selectedPlatform != null) {
        selectedBreakdown?.orderCount ?: 0
    } else {
        metrics.totalCount
    }

    val sweepProgress = remember { Animatable(0f) }
    LaunchedEffect(metrics.platformBreakdowns) {
        sweepProgress.snapTo(0.15f)
        sweepProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 680, easing = FastOutSlowInEasing),
        )
    }

    val activeBreakdowns = remember(metrics.platformBreakdowns) {
        metrics.platformBreakdowns.filter { it.totalAmountFen > 0L }
    }
    val segmentAlphas = activeBreakdowns.associate { item ->
        val alpha by animateFloatAsState(
            targetValue = if (selectedPlatform == null || selectedPlatform == item.platform) 1f else 0.22f,
            animationSpec = tween(220),
            label = "donutAlpha_${item.platform.name}",
        )
        item.platform to alpha
    }
    val segmentWidths = activeBreakdowns.associate { item ->
        val widthDp by animateDpAsState(
            targetValue = if (selectedPlatform == item.platform) 18.dp else 13.dp,
            animationSpec = spring(dampingRatio = 0.65f, stiffness = 460f),
            label = "donutWidth_${item.platform.name}",
        )
        item.platform to widthDp
    }
    val segmentPopOffsets = activeBreakdowns.associate { item ->
        val popPx by animateFloatAsState(
            targetValue = if (selectedPlatform == item.platform) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
            label = "donutPop_${item.platform.name}",
        )
        item.platform to popPx
    }
    val segmentColors = activeBreakdowns.associate { item ->
        item.platform to platformColor(item.platform, colors.isDark)
    }

    DashboardPanel(
        title = "平台消费占比",
        subtitle = "点击扇区或图例快速筛选平台",
        action = {
            if (selectedPlatform != null) {
                TextButton(onClick = {
                    LinearHaptics.tick(view)
                    onPlatformSelected(null)
                }) {
                    Text("重置", color = colors.accentBright, fontSize = 12.sp)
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
                modifier = Modifier.size(124.dp),
                contentAlignment = Alignment.Center,
            ) {
                val trackColor = colors.divider
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                        .pointerInput(activeBreakdowns, selectedPlatform) {
                            if (activeBreakdowns.isEmpty()) return@pointerInput
                            detectTapGestures { tap ->
                                val cx = size.width / 2f
                                val cy = size.height / 2f
                                val dx = tap.x - cx
                                val dy = tap.y - cy
                                val dist = hypot(dx, dy)
                                val minDim = minOf(size.width, size.height).toFloat()
                                val outerR = minDim / 2f + 10.dp.toPx()
                                val innerR = (minDim / 2f - 24.dp.toPx()).coerceAtLeast(8f)
                                if (dist in innerR..outerR) {
                                    // 以 -90°（12 点钟方向）为起点顺时针归一化角度 [0, 360)
                                    val rawDeg = (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat()
                                    val normalized = ((rawDeg + 90f) % 360f + 360f) % 360f
                                    var acc = 0f
                                    for (item in activeBreakdowns) {
                                        val span = item.shareRatio * 360f
                                        if (normalized in acc..(acc + span)) {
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
                    val defaultStroke = Stroke(width = 13.dp.toPx(), cap = StrokeCap.Butt)
                    if (activeBreakdowns.isEmpty()) {
                        drawArc(
                            color = trackColor,
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = defaultStroke,
                        )
                    } else {
                        var startAngle = -90f
                        val gapAngle = if (activeBreakdowns.size > 1) 3.5f else 0f
                        val progress = sweepProgress.value
                        val popDistancePx = 3.5.dp.toPx()
                        activeBreakdowns.forEach { item ->
                            val fullSlice = item.shareRatio * 360f
                            val sweep = ((fullSlice - gapAngle) * progress).coerceAtLeast(1.5f)
                            val baseColor = segmentColors[item.platform] ?: Color.Gray
                            val alpha = segmentAlphas[item.platform] ?: 1f
                            val strokeWidthPx = (segmentWidths[item.platform] ?: 13.dp).toPx()
                            val popRatio = segmentPopOffsets[item.platform] ?: 0f
                            val midAngleRad = ((startAngle + sweep / 2f) * PI / 180.0)
                            val shiftX = (cos(midAngleRad) * popDistancePx * popRatio).toFloat()
                            val shiftY = (sin(midAngleRad) * popDistancePx * popRatio).toFloat()
                            drawArc(
                                color = baseColor.copy(alpha = alpha),
                                startAngle = startAngle,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = Offset(shiftX, shiftY),
                                size = Size(size.width, size.height),
                                style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round),
                            )
                            startAngle += fullSlice * progress
                        }
                    }
                }
                AnimatedContent(
                    targetState = Triple(centerTitle, centerAmount, centerCount),
                    transitionSpec = {
                        (scaleIn(initialScale = 0.90f, animationSpec = tween(200)) + fadeIn(tween(180)))
                            .togetherWith(scaleOut(targetScale = 0.92f) + fadeOut(tween(140)))
                    },
                    label = "donutCenter",
                ) { (titleText, amountFen, countValue) ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(titleText, color = colors.mutedInk, fontSize = 10.sp)
                        AnimatedCurrencyText(
                            amountFen = amountFen,
                            prefix = "¥",
                            color = colors.ink,
                            style = TextStyle(fontWeight = FontWeight.Bold, fontSize = 13.sp),
                        )
                        Text(
                            "$countValue 笔",
                            color = colors.mutedInk,
                            fontSize = 10.sp,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                val legendPlatforms = remember(breakdownMap, selectedPlatform) {
                    ShoppingPlatform.entries.filter { p ->
                        p != ShoppingPlatform.OTHER || breakdownMap.containsKey(p) || selectedPlatform == p
                    }
                }
                legendPlatforms.forEach { platform ->
                    val item = breakdownMap[platform]
                    val accent = platformColor(platform, colors.isDark)
                    val isSelected = selectedPlatform == platform
                    val ratio = item?.shareRatio ?: 0f
                    val pct = (ratio * 100).roundToInt()
                    val animatedRatio by animateFloatAsState(
                        targetValue = ratio,
                        animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing),
                        label = "barRatio_${platform.name}",
                    )
                    val rowInteraction = remember(platform) { MutableInteractionSource() }
                    val rowBg by animateColorAsState(
                        targetValue = if (isSelected) accent.copy(alpha = if (colors.isDark) 0.14f else 0.10f) else Color.Transparent,
                        animationSpec = tween(160),
                        label = "legendBg_${platform.name}",
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .linearPressScale(interactionSource = rowInteraction, pressedScale = 0.97f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(rowBg)
                            .border(
                                1.dp,
                                if (isSelected) accent.copy(alpha = 0.38f) else Color.Transparent,
                                RoundedCornerShape(10.dp),
                            )
                            .clickable(
                                interactionSource = rowInteraction,
                                indication = null,
                            ) {
                                LinearHaptics.tick(view)
                                onPlatformSelected(if (isSelected) null else platform)
                            }
                            .padding(horizontal = 7.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                platform.label,
                                color = if (isSelected) colors.ink else colors.secondaryInk,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                if (item != null) "${item.orderCount}笔 · $pct%" else "0笔",
                                color = colors.mutedInk,
                                fontSize = 11.sp,
                                style = TabularNumberStyle,
                            )
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(colors.divider),
                        ) {
                            if (animatedRatio > 0f) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(animatedRatio.coerceAtLeast(0.04f))
                                        .fillMaxHeight()
                                        .clip(CircleShape)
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

/** 订单履约分段条 + 快捷控制台 + 后台同步动态状态条。 */
@Composable
fun FulfillmentAndQuickControlPanel(
    metrics: DashboardMetrics,
    connectedPlatforms: Set<ShoppingPlatform>,
    platformNeedsRelogin: Set<ShoppingPlatform>,
    activeSyncPlatforms: Set<ShoppingPlatform>,
    backgroundSyncEnabled: Boolean,
    userPhone: String = "",
    onCaptureClipboard: () -> Unit,
    onRefreshAllTracking: () -> Unit,
    onSyncAllNow: () -> Unit,
    onImport: () -> Unit,
    onImportScreenshot: () -> Unit = {},
    onConnectPlatform: (ShoppingPlatform) -> Unit,
    onOpenSyncSettings: () -> Unit = {},
    onOpenPhoneLookup: () -> Unit = {},
    onOpenPickupCodeLookup: () -> Unit = {},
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
        // 水平分段进度条（各段比例平滑动画）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(9.dp)
                .clip(CircleShape)
                .background(colors.divider),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (metrics.totalCount > 0) {
                segments.forEach { (status, count) ->
                    val targetWeight = if (count > 0) count.toFloat() / total.toFloat() else 0f
                    val animatedWeight by animateFloatAsState(
                        targetValue = targetWeight,
                        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
                        label = "segment_${status.name}",
                    )
                    if (animatedWeight > 0.001f) {
                        Box(
                            Modifier
                                .weight(animatedWeight)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(statusColor(status, colors)),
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(statusColor(status, colors)))
                    Text(
                        "${status.label.take(2)} $count",
                        color = colors.mutedInk,
                        fontSize = 10.sp,
                        style = TabularNumberStyle,
                    )
                }
            }
        }

        if (platformNeedsRelogin.isNotEmpty()) {
            val expiredNames = platformNeedsRelogin.joinToString("、") { it.label }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.pickupBg)
                    .border(1.dp, colors.pickupBorder, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = colors.amber, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "$expiredNames 登录态过期",
                    color = colors.ink,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "重新登录",
                    color = colors.amber,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable {
                            LinearHaptics.tick(view)
                            onConnectPlatform(platformNeedsRelogin.first())
                        }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        } else if (connectedPlatforms.isNotEmpty()) {
            val isSyncing = activeSyncPlatforms.isNotEmpty()
            val syncText = when {
                activeSyncPlatforms.size > 1 ->
                    "正在并行同步 ${activeSyncPlatforms.joinToString("、") { it.label }}…"
                activeSyncPlatforms.size == 1 ->
                    "正在同步 ${activeSyncPlatforms.first().label} 订单…"
                !backgroundSyncEnabled -> "进店自动扫描已暂停 · 可手动点击同步"
                else -> "进入应用自动扫描 · 已连 ${connectedPlatforms.size} 个平台"
            }
            val syncTint = if (isSyncing) colors.blue else if (backgroundSyncEnabled) colors.mint else colors.mutedInk

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surfaceSubtle)
                    .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SpinningSyncIcon(isSpinning = isSyncing, tint = syncTint, size = 15.dp)
                Spacer(Modifier.width(7.dp))
                Text(
                    syncText,
                    color = colors.secondaryInk,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (backgroundSyncEnabled && !isSyncing) {
                    LivePulseDot(color = colors.mint, active = true, size = 5.dp)
                }
            }
        }

        // 2×2 快捷操作矩阵
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickControlButton(
                    icon = Icons.Filled.ContentPasteSearch,
                    label = "识别复制的快递",
                    accent = colors.blue,
                    onClick = onCaptureClipboard,
                    modifier = Modifier.weight(1f),
                )
                QuickControlButton(
                    icon = Icons.Filled.Refresh,
                    label = "刷新物流进度",
                    accent = colors.mint,
                    onClick = onRefreshAllTracking,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickControlButton(
                    icon = Icons.Filled.Sync,
                    label = if (connectedPlatforms.isNotEmpty()) "同步平台订单" else "登录平台同步",
                    accent = colors.violet,
                    onClick = if (connectedPlatforms.isNotEmpty()) onSyncAllNow else onOpenSyncSettings,
                    modifier = Modifier.weight(1f),
                )
                QuickControlButton(
                    icon = Icons.Filled.AddPhotoAlternate,
                    label = "截图导入订单",
                    accent = colors.amber,
                    onClick = onImportScreenshot,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickControlButton(
                    icon = Icons.Filled.UploadFile,
                    label = "导入订单表格",
                    accent = colors.teal,
                    onClick = onImport,
                    modifier = Modifier.weight(1f),
                )
                QuickControlButton(
                    icon = Icons.Filled.PhoneAndroid,
                    label = if (userPhone.length >= 4) {
                        "手机号查件（${userPhone.takeLast(4)}）"
                    } else {
                        "手机号查各大快递"
                    },
                    accent = colors.blue,
                    onClick = onOpenPhoneLookup,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuickControlButton(
                    icon = Icons.Filled.QrCode2,
                    label = "查询取件码",
                    accent = colors.blue,
                    onClick = onOpenPickupCodeLookup,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.weight(1f))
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
    val colors = LinearTheme.colors
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(12.dp)
    Row(
        modifier = modifier
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.96f)
            .clip(shape)
            .background(colors.surfaceElevated)
            .border(1.dp, colors.border, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    LinearHaptics.tick(view)
                    onClick()
                },
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        AppleIconBadge(
            icon = icon,
            tint = accent,
            size = 22.dp,
            iconSize = 13.dp,
            cornerRadius = 6.dp,
        )
        Spacer(Modifier.width(7.dp))
        Text(
            label,
            color = colors.ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
