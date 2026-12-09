package com.example.shoppinghub.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.LinearTokens
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.platformColor
import com.example.shoppinghub.ui.theme.statusColor
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val CompactDateFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

fun Context.copyPlainText(text: String, label: String = "购齐") {
    val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    manager.setPrimaryClip(ClipData.newPlainText(label, text))
}

fun Context.readPlainClipboard(): String {
    val manager = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return ""
    val clip = manager.primaryClip ?: return ""
    if (clip.itemCount <= 0) return ""
    return clip.getItemAt(0).coerceToText(this)?.toString().orEmpty()
}

@Composable
fun SectionTitle(
    title: String,
    trailing: String,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            color = colors.ink,
            fontWeight = FontWeight.SemiBold,
            fontSize = 16.sp,
            modifier = Modifier.weight(1f),
        )
        Text(trailing, color = colors.mutedInk, fontSize = 12.sp, style = TabularNumberStyle)
    }
}

@Composable
fun PlatformFilterRow(
    selectedPlatform: ShoppingPlatform?,
    onSelected: (ShoppingPlatform?) -> Unit,
) {
    val colors = LinearTheme.colors
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LinearFilterPill(
            label = "全部平台",
            selected = selectedPlatform == null,
            accentColor = colors.accentBright,
            onClick = { onSelected(null) },
        )
        ShoppingPlatform.entries.forEach { platform ->
            val accent = platformColor(platform, colors.isDark)
            LinearFilterPill(
                label = platform.label,
                selected = selectedPlatform == platform,
                accentColor = accent,
                leadingDotColor = accent,
                onClick = { onSelected(if (selectedPlatform == platform) null else platform) },
            )
        }
    }
}

@Composable
fun StatusFilterRow(
    selectedStatus: OrderStatus?,
    onSelected: (OrderStatus?) -> Unit,
) {
    val colors = LinearTheme.colors
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LinearFilterPill(
            label = "全部状态",
            selected = selectedStatus == null,
            accentColor = colors.accentBright,
            onClick = { onSelected(null) },
        )
        OrderStatus.entries
            .filterNot { it == OrderStatus.CANCELED }
            .forEach { status ->
                val accent = statusColor(status, colors)
                LinearFilterPill(
                    label = status.label,
                    selected = selectedStatus == status,
                    accentColor = accent,
                    leadingContent = {
                        LinearStatusIcon(status = status, color = accent, size = 12.dp)
                    },
                    onClick = { onSelected(if (selectedStatus == status) null else status) },
                )
            }
    }
}

@Composable
fun OrderCard(
    order: Order,
    onClick: (Order) -> Unit,
    onCopied: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val accent = platformColor(order.platform, colors.isDark)
    val context = LocalContext.current
    var expanded by remember(order.id) { mutableStateOf(false) }
    val createdText = remember(order.createdAt) {
        order.createdAt.atZone(ZoneId.systemDefault()).format(CompactDateFormatter)
    }
    val firstItem = order.items.firstOrNull()
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = LinearTokens.SpringBouncy,
        label = "expandArrow",
    )
    val density = LocalDensity.current
    val swipeMaxPx = with(density) { 78.dp.toPx() }
    val swipeTriggerPx = with(density) { 52.dp.toPx() }
    val swipeOffsetX = remember(order.id) { Animatable(0f) }
    val swipeScope = rememberCoroutineScope()
    var swipeThresholdFired by remember(order.id) { mutableStateOf(false) }

    val quickCopyPayload = remember(order) {
        val pickup = order.shipment?.pickupCode?.takeIf(String::isNotBlank)
        val tracking = order.shipment?.trackingNo?.takeIf(String::isNotBlank)
        when {
            pickup != null -> Triple("取件码", pickup, "已复制取件码 $pickup")
            tracking != null -> Triple("运单号", tracking, "已复制运单号")
            else -> Triple("订单号", order.displayOrderNumber(), "已复制订单号")
        }
    }
    val swipeProgress = (swipeOffsetX.value / swipeTriggerPx).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(LinearTokens.CardRadius)),
    ) {
        if (swipeOffsetX.value > 2f) {
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .background(colors.accent.copy(alpha = 0.14f + 0.12f * swipeProgress))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = null,
                    tint = colors.accentBright,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (swipeProgress >= 1f) {
                        "松手复制${quickCopyPayload.first}"
                    } else {
                        "右滑复制${quickCopyPayload.first}"
                    },
                    color = colors.accentBright,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        LinearCard(
            modifier = Modifier
                .offset { IntOffset(swipeOffsetX.value.roundToInt(), 0) }
                .pointerInput(order.id, quickCopyPayload) {
                    detectHorizontalDragGestures(
                        onDragStart = { swipeThresholdFired = false },
                        onHorizontalDrag = { change, dragAmount ->
                            if (swipeOffsetX.value > 0f || dragAmount > 0f) {
                                change.consume()
                                val next = (swipeOffsetX.value + dragAmount).coerceIn(0f, swipeMaxPx)
                                swipeScope.launch { swipeOffsetX.snapTo(next) }
                                val reached = next >= swipeTriggerPx
                                if (reached && !swipeThresholdFired) {
                                    swipeThresholdFired = true
                                    LinearHaptics.tick(view)
                                } else if (!reached) {
                                    swipeThresholdFired = false
                                }
                            }
                        },
                        onDragEnd = {
                            if (swipeOffsetX.value >= swipeTriggerPx) {
                                LinearHaptics.confirm(view)
                                context.copyPlainText(quickCopyPayload.second)
                                onCopied(quickCopyPayload.third)
                            }
                            swipeScope.launch {
                                swipeOffsetX.animateTo(0f, LinearTokens.SpringBouncy)
                            }
                        },
                        onDragCancel = {
                            swipeScope.launch {
                                swipeOffsetX.animateTo(0f, LinearTokens.SpringBouncy)
                            }
                        },
                    )
                },
            shape = RoundedCornerShape(LinearTokens.CardRadius),
            accentBorder = if (expanded) colors.accentBright.copy(alpha = 0.55f) else null,
            glowColor = if (expanded) colors.accentBright else null,
            onClick = { onClick(order) },
        ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(accent.copy(alpha = if (colors.isDark) 0.18f else 0.14f))
                        .border(1.dp, accent.copy(alpha = 0.25f), RoundedCornerShape(7.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(order.platform.label.take(1), color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                Spacer(Modifier.width(7.dp))
                Text(order.platform.label, color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
                Text(createdText, color = colors.mutedInk, fontSize = 11.sp, style = TabularNumberStyle)
                Spacer(Modifier.weight(1f))
                StatusBadge(order.status)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                ProductThumbnail(
                    imageUrl = firstItem?.imageUrl,
                    title = order.title,
                    platform = order.platform,
                    size = 66.dp,
                    quantity = firstItem?.quantity ?: 1,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        order.title,
                        color = colors.ink,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val specText = firstItem?.let { item ->
                        val suffix = if (order.items.size > 1) " 等 ${order.items.size} 件" else ""
                        "${item.variant ?: "默认规格"} × ${item.quantity}$suffix"
                    } ?: "默认规格"
                    Text(
                        specText,
                        color = colors.mutedInk,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("¥", color = colors.mutedInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(2.dp))
                        Text(
                            order.totalAmountFen.toYuan(),
                            color = colors.ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }

            OrderPickupInfo(order = order, onCopied = onCopied)

            val receiptSummary = remember(order.status, order.shipment) {
                val shipment = order.shipment
                when {
                    shipment?.events?.firstOrNull()?.description != null ->
                        "${order.status.label} · ${shipment.events.first().description}"
                    shipment?.displayCarrier != null ->
                        "${order.status.label} · ${shipment.displayCarrier}"
                    order.status == OrderStatus.DELIVERED -> "已签收 · 包裹已送达"
                    order.status == OrderStatus.PENDING_PICKUP -> "待签收 · 包裹已到取件点"
                    order.status == OrderStatus.TO_SHIP -> "待发货 · 等待商家发出"
                    order.status == OrderStatus.TO_PAY -> "待付款 · 请尽快完成支付"
                    order.status == OrderStatus.AFTER_SALE -> "售后中 · 正在处理"
                    order.status == OrderStatus.REFUNDED -> "已退款 · 退款流程已完成"
                    order.status == OrderStatus.CANCELED -> "已取消 · 订单交易已关闭"
                    else -> "运输中 · 暂无最新节点"
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(LinearTokens.InnerRadius))
                    .background(colors.surfaceSubtle)
                    .border(1.dp, colors.border, RoundedCornerShape(LinearTokens.InnerRadius))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.LocalShipping,
                    contentDescription = null,
                    tint = statusColor(order.status, colors),
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    receiptSummary,
                    color = colors.secondaryInk,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.12f))
                        .clickable {
                            LinearHaptics.tick(view)
                            expanded = !expanded
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (expanded) "收起" else "单号/地址",
                        color = colors.accentBright,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Icon(
                        imageVector = Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.accentBright,
                        modifier = Modifier
                            .size(15.dp)
                            .graphicsLayer { rotationZ = arrowRotation },
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
                ) + fadeIn(tween(180)),
                exit = shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.85f, stiffness = 500f),
                ) + fadeOut(tween(140)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LinearTokens.InnerRadius))
                        .background(colors.surfaceSubtle)
                        .border(1.dp, colors.border, RoundedCornerShape(LinearTokens.InnerRadius))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CopyableFieldRow(
                        label = "订单号",
                        value = order.displayOrderNumber(),
                        onCopy = {
                            context.copyPlainText(order.displayOrderNumber())
                            onCopied("已复制订单号")
                        },
                    )
                    order.shipment?.trackingNo?.takeIf(String::isNotBlank)?.let { trackingNo ->
                        val display = listOfNotNull(order.shipment.displayCarrier, trackingNo).joinToString(" · ")
                        CopyableFieldRow(
                            label = "运单号",
                            value = display,
                            onCopy = {
                                context.copyPlainText(trackingNo)
                                onCopied("已复制运单号")
                            },
                        )
                    }
                    CopyableFieldRow(
                        label = "收货地址",
                        value = order.shippingAddress?.takeIf(String::isNotBlank) ?: "暂未获取收货地址",
                        copyEnabled = !order.shippingAddress.isNullOrBlank(),
                        onCopy = {
                            order.shippingAddress?.let { addr ->
                                context.copyPlainText(addr)
                                onCopied("已复制收货地址")
                            }
                        },
                    )
                    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "复制全部信息",
                            color = colors.mutedInk,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    LinearHaptics.confirm(view)
                                    val summary = buildList {
                                        add("平台：${order.platform.label}")
                                        add("商品：${order.title}")
                                        add("状态：${order.status.label}")
                                        add("订单号：${order.displayOrderNumber()}")
                                        order.shipment?.trackingNo?.takeIf(String::isNotBlank)?.let { add("运单号：$it") }
                                        order.shipment?.pickupCode?.takeIf(String::isNotBlank)?.let { add("取件码：$it") }
                                        order.shipment?.pickupStation?.takeIf(String::isNotBlank)?.let { add("取件地址：$it") }
                                        order.shippingAddress?.takeIf(String::isNotBlank)?.let { add("收货地址：$it") }
                                    }.joinToString("\n")
                                    context.copyPlainText(summary)
                                    onCopied("已复制全部订单信息")
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        Text(
                            "完整详情与物流轨迹 ›",
                            color = colors.accentBright,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable {
                                    LinearHaptics.tick(view)
                                    onClick(order)
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
fun OrderPickupInfo(
    order: Order,
    onCopied: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val shipment = order.shipment
    val code = shipment?.pickupCode?.takeIf(String::isNotBlank)
    val station = shipment?.pickupStation?.takeIf(String::isNotBlank)
    if (order.status.isTerminal ||
        (order.status != OrderStatus.PENDING_PICKUP && code == null && station == null)
    ) return

    val colors = LinearTheme.colors
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.pickupBg)
            .border(1.dp, colors.pickupBorder, RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = code?.let { "取件码：$it" } ?: "暂未获取取件码",
                color = colors.amber,
                fontWeight = FontWeight.Bold,
                fontSize = if (code == null) 14.sp else 20.sp,
                style = TabularNumberStyle,
                modifier = Modifier.weight(1f),
            )
            if (code != null) {
                CopyActionButton(onCopy = {
                    context.copyPlainText(code)
                    onCopied("已复制取件码")
                })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "取件地址：${station ?: "暂未获取"}",
                color = colors.secondaryInk,
                fontSize = 13.sp,
                modifier = Modifier.weight(1f).padding(end = 6.dp),
            )
            if (station != null) {
                CopyActionButton(onCopy = {
                    context.copyPlainText(station)
                    onCopied("已复制取件地址")
                })
            }
        }
    }
}

@Composable
fun CopyableFieldRow(
    label: String,
    value: String,
    copyEnabled: Boolean = true,
    onCopy: () -> Unit,
) {
    val colors = LinearTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = colors.mutedInk,
            fontSize = 12.sp,
            modifier = Modifier.width(62.dp),
        )
        Text(
            value,
            color = if (copyEnabled) colors.ink else colors.subtleInk,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        if (copyEnabled) {
            CopyActionButton(onCopy = onCopy)
        }
    }
}

@Composable
fun StatusBadge(status: OrderStatus) {
    val colors = LinearTheme.colors
    val color = statusColor(status, colors)
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = if (colors.isDark) 0.14f else 0.11f))
            .border(1.dp, color.copy(alpha = 0.28f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 3.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        LinearStatusIcon(status = status, color = color, size = 11.dp)
        Text(
            status.label,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
fun EmptyOrders(
    onImport: () -> Unit,
    onImportScreenshot: (() -> Unit)? = null,
    title: String = "还没有符合条件的订单",
    subtitle: String = "导入订单文件、上传截图识别或登录同步后，这里会显示订单和物流进度",
) {
    val colors = LinearTheme.colors
    LinearCard(
        shape = RoundedCornerShape(LinearTokens.CardRadius),
        glowColor = colors.accent,
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 34.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            AppleIconBadge(
                icon = Icons.Filled.Inbox,
                tint = colors.accentBright,
                size = 46.dp,
                iconSize = 22.dp,
                cornerRadius = 14.dp,
            )
            Spacer(Modifier.height(12.dp))
            Text(title, color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(subtitle, color = colors.mutedInk, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (onImportScreenshot != null) {
                    LinearGhostButton(onClick = onImportScreenshot) {
                        Text("截图导入订单", color = colors.accentBright, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                LinearGhostButton(onClick = onImport) {
                    Text("导入订单 CSV", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
