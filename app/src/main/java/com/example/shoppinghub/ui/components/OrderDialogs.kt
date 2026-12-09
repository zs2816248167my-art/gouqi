package com.example.shoppinghub.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderItem
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.PLACEHOLDER_CARRIER
import com.example.shoppinghub.data.model.Shipment
import com.example.shoppinghub.data.model.ShipmentEvent
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.parseYuanToFenOrNull
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.data.tracking.ExpressLookupChannel
import com.example.shoppinghub.data.tracking.ExpressPhoneLookup
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.LinearTokens
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.appleGlassBorder
import com.example.shoppinghub.ui.theme.platformColor
import com.example.shoppinghub.ui.theme.statusColor
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val OrderDateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val EventDateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Composable
private fun AppleSheetDragHandle() {
    val colors = LinearTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(38.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.subtleInk.copy(alpha = 0.65f)),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderDetailDialog(
    order: Order,
    isAutoEnriching: Boolean = false,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onQuickStatusChange: (OrderStatus) -> Unit,
    onAutoEnrich: () -> Unit = {},
    onRefreshTracking: () -> Unit,
    onOpenWebLogistics: () -> Unit = {},
    onCopied: (String) -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = LinearTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val createdText = remember(order.createdAt) {
        order.createdAt.atZone(ZoneId.systemDefault()).format(OrderDateTimeFormatter)
    }
    val firstItem = order.items.firstOrNull()

    LaunchedEffect(order.id) {
        onAutoEnrich()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = LinearTokens.SheetRadius, topEnd = LinearTokens.SheetRadius),
        containerColor = colors.sheetBg,
        contentColor = colors.ink,
        dragHandle = { AppleSheetDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部商品头卡
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ProductThumbnail(
                    imageUrl = firstItem?.imageUrl,
                    title = order.title,
                    platform = order.platform,
                    size = 58.dp,
                    quantity = firstItem?.quantity ?: 1,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        order.platform.label,
                        color = platformColor(order.platform, colors.isDark),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        order.title,
                        color = colors.ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("¥", color = colors.mutedInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(1.dp))
                        AnimatedSplitCurrencyText(
                            amountFen = order.totalAmountFen,
                            color = colors.ink,
                            integerFontSize = 20.sp,
                            fractionFontSize = 13.sp,
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    StatusBadge(order.status)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OrderPickupInfo(order = order, onCopied = onCopied)

                // Apple Inset Grouped 基础信息块
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(colors.groupedRowBg)
                        .border(appleGlassBorder(colors), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CopyableFieldRow(
                        label = "订单号",
                        value = order.displayOrderNumber(),
                        onCopy = {
                            context.copyPlainText(order.displayOrderNumber())
                            onCopied("已复制订单号")
                        },
                    )
                    HorizontalDivider(color = colors.divider)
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
                    HorizontalDivider(color = colors.divider)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("下单时间", color = colors.mutedInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(createdText, color = colors.ink, fontSize = 12.sp, style = TabularNumberStyle)
                    }
                }

                if (order.items.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.groupedRowBg)
                            .border(appleGlassBorder(colors), RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("商品明细", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        order.items.forEachIndexed { idx, item ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.title, color = colors.secondaryInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text(
                                    "${item.variant ?: "默认"} × ${item.quantity}",
                                    color = colors.mutedInk,
                                    fontSize = 12.sp,
                                )
                            }
                            if (idx < order.items.lastIndex) {
                                HorizontalDivider(color = colors.divider)
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("快捷更新状态", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OrderStatus.entries.forEach { candidate ->
                            val accent = statusColor(candidate, colors)
                            LinearFilterPill(
                                label = candidate.label,
                                selected = candidate == order.status,
                                accentColor = accent,
                                enabled = candidate != order.status,
                                leadingContent = {
                                    LinearStatusIcon(status = candidate, color = accent, size = 11.dp)
                                },
                                onClick = { if (candidate != order.status) onQuickStatusChange(candidate) },
                            )
                        }
                    }
                }

                val activeShipment = order.shipment
                if (order.status != OrderStatus.CANCELED || activeShipment != null) {
                    val canOpenWeb = order.platform in ShoppingPlatform.syncablePlatforms &&
                        order.platform != ShoppingPlatform.DOUYIN ||
                        !activeShipment?.trackingNo.isNullOrBlank()
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(colors.groupedRowBg)
                            .border(appleGlassBorder(colors), RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("物流轨迹", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(
                                enabled = !isAutoEnriching,
                                onClick = {
                                    LinearHaptics.tick(view)
                                    onRefreshTracking()
                                },
                            ) {
                                Text(
                                    if (isAutoEnriching) "查询中…" else "重新查询",
                                    color = if (isAutoEnriching) colors.mutedInk else colors.accentBright,
                                    fontSize = 12.sp,
                                )
                            }
                            if (canOpenWeb) {
                                TextButton(onClick = {
                                    LinearHaptics.tick(view)
                                    onOpenWebLogistics()
                                }) {
                                    Text("网页查看", color = colors.secondaryInk, fontSize = 12.sp)
                                }
                            }
                        }
                        if (isAutoEnriching) {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().height(2.dp),
                                    color = colors.accentBright,
                                    trackColor = colors.divider,
                                )
                                Text("正在自动查询完整详情与物流轨迹…", color = colors.mutedInk, fontSize = 11.sp)
                            }
                        }
                        if (!activeShipment?.trackingNo.isNullOrBlank()) {
                            CopyableFieldRow(
                                label = "运单号",
                                value = listOfNotNull(activeShipment!!.displayCarrier, activeShipment.trackingNo).joinToString(" · "),
                                onCopy = {
                                    context.copyPlainText(activeShipment.trackingNo)
                                    onCopied("已复制运单号")
                                },
                            )
                        } else {
                            Text(
                                activeShipment?.company?.takeIf { it.isNotBlank() && it != PLACEHOLDER_CARRIER }
                                    ?: "暂未获取运单号（将自动同步，或点击“网页查看”手动提取）",
                                color = colors.mutedInk,
                                fontSize = 12.sp,
                            )
                        }
                        val events = activeShipment?.events.orEmpty()
                        if (events.isEmpty()) {
                            Text("暂无详细物流节点", color = colors.mutedInk, fontSize = 12.sp)
                        } else {
                            val sortedEvents = remember(events) {
                                events.sortedByDescending { it.occurredAt }
                            }
                            val isActiveTransit = !order.status.isTerminal && sortedEvents.size >= 2
                            val flowPhase = if (isActiveTransit) {
                                val flowTransition = rememberInfiniteTransition(label = "logisticsFlow")
                                val phase by flowTransition.animateFloat(
                                    initialValue = 1f,
                                    targetValue = 0f,
                                    animationSpec = infiniteRepeatable(
                                        animation = tween(durationMillis = 1500, easing = LinearEasing),
                                        repeatMode = RepeatMode.Restart,
                                    ),
                                    label = "logisticsFlowPhase",
                                )
                                phase
                            } else {
                                0f
                            }
                            sortedEvents.forEachIndexed { index, event ->
                                val nodeReveal = remember(order.id, index) {
                                    Animatable(if (index >= 10) 1f else 0f)
                                }
                                LaunchedEffect(order.id, index) {
                                    if (index < 10) {
                                        val delayMs = index * 32L
                                        if (delayMs > 0L) delay(delayMs)
                                        nodeReveal.animateTo(
                                            targetValue = 1f,
                                            animationSpec = spring(dampingRatio = 0.80f, stiffness = 380f),
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.graphicsLayer {
                                        val v = nodeReveal.value.coerceIn(0f, 1f)
                                        alpha = v
                                        translationY = (1f - v) * 10.dp.toPx()
                                    },
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier.width(16.dp),
                                    ) {
                                        if (index == 0) {
                                            LivePulseDot(color = colors.accentBright, active = true, size = 7.dp)
                                        } else {
                                            Box(
                                                Modifier
                                                    .padding(top = 4.dp)
                                                    .size(7.dp)
                                                    .clip(CircleShape)
                                                    .background(colors.subtleInk),
                                            )
                                        }
                                        if (index < sortedEvents.lastIndex) {
                                            if (index == 0 && isActiveTransit) {
                                                Canvas(
                                                    modifier = Modifier
                                                        .width(8.dp)
                                                        .height(28.dp),
                                                ) {
                                                    val xMid = size.width / 2f
                                                    drawLine(
                                                        color = colors.borderStrong,
                                                        start = Offset(xMid, 0f),
                                                        end = Offset(xMid, size.height),
                                                        strokeWidth = 1.dp.toPx(),
                                                    )
                                                    val particleY = size.height * flowPhase
                                                    drawCircle(
                                                        brush = Brush.radialGradient(
                                                            colors = listOf(colors.accentBright, Color.Transparent),
                                                            center = Offset(xMid, particleY),
                                                            radius = 4.dp.toPx(),
                                                        ),
                                                        radius = 4.dp.toPx(),
                                                        center = Offset(xMid, particleY),
                                                    )
                                                    drawCircle(
                                                        color = colors.accentBright,
                                                        radius = 1.6.dp.toPx(),
                                                        center = Offset(xMid, particleY),
                                                    )
                                                }
                                            } else {
                                                Box(
                                                    Modifier
                                                        .width(1.dp)
                                                        .height(28.dp)
                                                        .background(colors.borderStrong),
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.padding(bottom = 6.dp)) {
                                        Text(
                                            event.description,
                                            color = if (index == 0) colors.ink else colors.secondaryInk,
                                            fontSize = 13.sp,
                                            fontWeight = if (index == 0) FontWeight.Medium else FontWeight.Normal,
                                        )
                                        Text(
                                            listOfNotNull(
                                                event.location,
                                                event.occurredAt.atZone(ZoneId.systemDefault()).format(EventDateTimeFormatter),
                                            ).joinToString(" · "),
                                            color = colors.mutedInk,
                                            fontSize = 11.sp,
                                            style = TabularNumberStyle,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 底部大拇指友好操作栏
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LinearGhostButton(
                    onClick = onDelete,
                    accentBorder = colors.rose.copy(alpha = 0.45f),
                    modifier = Modifier.weight(0.8f),
                ) {
                    Text("删除", color = colors.rose, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                LinearGhostButton(
                    onClick = onEdit,
                    modifier = Modifier.weight(0.9f),
                ) {
                    Text("编辑", color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
                LinearButton(
                    onClick = onDismiss,
                    modifier = Modifier.weight(1.2f),
                ) {
                    Text("完成", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderEditorDialog(
    order: Order?,
    existingOrders: List<Order>,
    onDismiss: () -> Unit,
    onSave: (Order) -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var platform by remember(order?.id) { mutableStateOf(order?.platform ?: ShoppingPlatform.JD) }
    var status by remember(order?.id) { mutableStateOf(order?.status ?: OrderStatus.TO_SHIP) }
    var platformMenu by remember { mutableStateOf(false) }
    var statusMenu by remember { mutableStateOf(false) }
    var orderNumber by remember(order?.id) { mutableStateOf(order?.displayOrderNumber().orEmpty()) }
    var title by remember(order?.id) { mutableStateOf(order?.title.orEmpty()) }
    var variant by remember(order?.id) { mutableStateOf(order?.items?.firstOrNull()?.variant.orEmpty()) }
    var quantityText by remember(order?.id) { mutableStateOf((order?.items?.firstOrNull()?.quantity ?: 1).toString()) }
    var imageUrl by remember(order?.id) { mutableStateOf(order?.items?.firstOrNull()?.imageUrl.orEmpty()) }
    var amount by remember(order?.id) { mutableStateOf(order?.totalAmountFen?.toYuan().orEmpty()) }
    var shippingAddress by remember(order?.id) { mutableStateOf(order?.shippingAddress.orEmpty()) }
    var carrier by remember(order?.id) { mutableStateOf(order?.shipment?.displayCarrier.orEmpty()) }
    var trackingNo by remember(order?.id) { mutableStateOf(order?.shipment?.trackingNo.orEmpty()) }
    var pickupCode by remember(order?.id) { mutableStateOf(order?.shipment?.pickupCode.orEmpty()) }
    var pickupStation by remember(order?.id) { mutableStateOf(order?.shipment?.pickupStation.orEmpty()) }
    var latestEvent by remember(order?.id) { mutableStateOf(order?.shipment?.events?.firstOrNull()?.description.orEmpty()) }
    var location by remember(order?.id) { mutableStateOf(order?.shipment?.events?.firstOrNull()?.location.orEmpty()) }
    var removeShipment by remember(order?.id) { mutableStateOf(false) }
    var errorText by remember(order?.id) { mutableStateOf<String?>(null) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.ink,
        unfocusedTextColor = colors.ink,
        disabledTextColor = colors.mutedInk,
        focusedBorderColor = colors.accentBright,
        unfocusedBorderColor = colors.borderStrong,
        focusedLabelColor = colors.accentBright,
        unfocusedLabelColor = colors.mutedInk,
        cursorColor = colors.accentBright,
    )

    val attemptSave = {
        val amountFen = parseYuanToFenOrNull(amount)
        val parsedQuantity = quantityText.trim().toIntOrNull()
        val normalizedNumber = orderNumber.trim()
        when {
            title.isBlank() -> errorText = "请填写商品名称"
            parsedQuantity == null || parsedQuantity <= 0 -> errorText = "请输入有效的商品数量"
            amountFen == null || amountFen < 0 -> errorText = "请输入有效的订单金额"
            order == null && normalizedNumber.isNotEmpty() && existingOrders.any { existing ->
                existing.platform == platform && existing.displayOrderNumber() == normalizedNumber
            } -> errorText = "该平台下的订单号已存在"
            else -> {
                LinearHaptics.confirm(view)
                val event = latestEvent.trim()
                val previousEvents = order?.shipment?.events.orEmpty()
                val previousLatest = previousEvents.maxByOrNull { it.occurredAt }
                val normalizedLocation = location.trim().takeIf(String::isNotEmpty)
                val eventChanged = event.isNotEmpty() &&
                    (event != previousLatest?.description || normalizedLocation != previousLatest?.location)
                val events = (previousEvents + if (eventChanged) {
                    listOf(
                        ShipmentEvent(
                            description = event,
                            location = normalizedLocation,
                            occurredAt = Instant.now(),
                        ),
                    )
                } else {
                    emptyList()
                }).distinctBy { it.occurredAt to it.description }
                    .sortedByDescending { it.occurredAt }
                val normalizedPickup = pickupCode.trim().takeIf(String::isNotEmpty)
                val normalizedStation = pickupStation.trim().takeIf(String::isNotEmpty)
                val shipment = if (removeShipment) {
                    null
                } else if (
                    carrier.isNotBlank() || trackingNo.isNotBlank() || events.isNotEmpty() ||
                    normalizedPickup != null || normalizedStation != null || order?.shipment != null
                ) {
                    Shipment(
                        company = carrier.trim().ifBlank { PLACEHOLDER_CARRIER },
                        trackingNo = trackingNo.trim(),
                        state = status.label,
                        eta = order?.shipment?.eta,
                        events = events,
                        pickupCode = normalizedPickup,
                        pickupStation = normalizedStation,
                    )
                } else {
                    null
                }
                val firstItem = OrderItem(
                    title = title.trim(),
                    variant = variant.trim().takeIf(String::isNotEmpty),
                    quantity = parsedQuantity,
                    imageUrl = imageUrl.trim().takeIf(String::isNotEmpty),
                )
                val items = order?.items?.let { existing ->
                    if (existing.isEmpty()) listOf(firstItem) else listOf(firstItem) + existing.drop(1)
                } ?: listOf(firstItem)
                onSave(
                    Order(
                        id = order?.id ?: "ORDER-${platform.name}-${normalizedNumber.ifBlank { UUID.randomUUID().toString() }}",
                        platform = platform,
                        title = title.trim(),
                        items = items,
                        totalAmountFen = amountFen,
                        status = status,
                        createdAt = order?.createdAt ?: Instant.now(),
                        shipment = shipment,
                        isDemo = false,
                        shippingAddress = shippingAddress.trim().takeIf(String::isNotEmpty),
                    ),
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = LinearTokens.SheetRadius, topEnd = LinearTokens.SheetRadius),
        containerColor = colors.sheetBg,
        contentColor = colors.ink,
        dragHandle = { AppleSheetDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Apple 风格 Sheet 顶部导航栏：取消 / 标题 / 保存
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = colors.mutedInk, fontSize = 14.sp)
                }
                Text(
                    text = if (order == null) "新增订单" else "编辑订单",
                    color = colors.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 16.sp,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                TextButton(onClick = attemptSave) {
                    Text("保存", color = colors.accentBright, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        LinearGhostButton(
                            onClick = { platformMenu = true },
                            enabled = true,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                platform.label,
                                color = colors.ink,
                                fontSize = 13.sp,
                                maxLines = 1,
                            )
                        }
                        DropdownMenu(
                            expanded = platformMenu,
                            onDismissRequest = { platformMenu = false },
                            containerColor = colors.surfaceElevated,
                        ) {
                            ShoppingPlatform.entries.forEach { choice ->
                                DropdownMenuItem(
                                    text = { Text(choice.label, color = colors.ink) },
                                    onClick = { platform = choice; platformMenu = false },
                                )
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        LinearGhostButton(
                            onClick = { statusMenu = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(status.label, color = colors.ink, fontSize = 13.sp, maxLines = 1)
                        }
                        DropdownMenu(
                            expanded = statusMenu,
                            onDismissRequest = { statusMenu = false },
                            containerColor = colors.surfaceElevated,
                        ) {
                            OrderStatus.entries.forEach { choice ->
                                DropdownMenuItem(
                                    text = { Text(choice.label, color = colors.ink) },
                                    onClick = { status = choice; statusMenu = false },
                                )
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = orderNumber,
                    onValueChange = { orderNumber = it },
                    label = { Text("平台订单号（留空自动生成）") },
                    singleLine = true,
                    readOnly = order != null,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("商品名称") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = variant,
                        onValueChange = { variant = it },
                        label = { Text("规格（可选）") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1.4f),
                    )
                    OutlinedTextField(
                        value = quantityText,
                        onValueChange = { quantityText = it },
                        label = { Text("数量") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.8f),
                    )
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("订单金额（元）") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = shippingAddress,
                    onValueChange = { shippingAddress = it },
                    label = { Text("收货地址（可选）") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = imageUrl,
                    onValueChange = { imageUrl = it },
                    label = { Text("商品图片链接（可选）") },
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("物流与取件信息", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (order?.shipment != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = removeShipment, onCheckedChange = { removeShipment = it })
                        Text("移除物流信息和轨迹", color = colors.mutedInk, fontSize = 13.sp)
                    }
                }
                OutlinedTextField(
                    value = trackingNo,
                    onValueChange = { next ->
                        trackingNo = next
                        if (carrier.isBlank()) {
                            ExpressCarrierDetector.detect(trackingNo = next)?.let { detected ->
                                carrier = detected.displayName
                            }
                        }
                    },
                    label = { Text("运单号（输入可自动识别快递）") },
                    enabled = !removeShipment,
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = carrier,
                    onValueChange = { carrier = it },
                    label = { Text("快递公司") },
                    enabled = !removeShipment,
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pickupCode,
                        onValueChange = { pickupCode = it },
                        label = { Text("取件码（可选）") },
                        enabled = !removeShipment,
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = pickupStation,
                        onValueChange = { pickupStation = it },
                        label = { Text("驿站/柜（可选）") },
                        enabled = !removeShipment,
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = latestEvent,
                    onValueChange = { latestEvent = it },
                    label = { Text("最新物流动态") },
                    enabled = !removeShipment,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 3,
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("物流地点（可选）") },
                    enabled = !removeShipment,
                    singleLine = true,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                errorText?.let { Text(it, color = colors.rose, fontSize = 12.sp) }
            }
        }
    }
}

/** 个人手机号绑定与各大运输公司实时查件工作台弹窗 */
@Composable
fun PhoneExpressLookupDialog(
    initialPhone: String,
    activeShipmentCount: Int,
    apiConfigured: Boolean,
    onDismiss: () -> Unit,
    onSavePhone: (String) -> Unit,
    onRefreshApiAll: () -> Unit,
    onOpenChannel: (ExpressLookupChannel, String) -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    var phoneInput by remember(initialPhone) { mutableStateOf(initialPhone) }
    val cleanPhone = remember(phoneInput) { phoneInput.filter(Char::isDigit).take(11) }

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
        title = { Text("手机号查询各大快递快件", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "绑定个人常用收件手机号后，会自动同步尾号至顺丰/中通/京东查件接口，并在打开各快递官方查件页时自动预填号码、提取快件回写购齐。",
                    color = colors.mutedInk,
                    fontSize = 12.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = phoneInput,
                        onValueChange = { phoneInput = it.filter(Char::isDigit).take(11) },
                        label = { Text("收件手机号（11位）") },
                        singleLine = true,
                        colors = fieldColors,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.weight(1f),
                    )
                    LinearButton(
                        onClick = {
                            LinearHaptics.confirm(view)
                            onSavePhone(cleanPhone)
                        },
                        enabled = cleanPhone.length >= 4,
                    ) {
                        Text("保存", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (cleanPhone.length == 11) {
                    Text(
                        "当前号段：${ExpressPhoneLookup.maskPhone(cleanPhone)}（后4位 ${cleanPhone.takeLast(4)} 已联动快递查询）",
                        color = colors.mint,
                        fontSize = 11.sp,
                    )
                }

                LinearGhostButton(
                    onClick = {
                        LinearHaptics.tick(view)
                        if (cleanPhone.length >= 4) onSavePhone(cleanPhone)
                        onRefreshApiAll()
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        if (apiConfigured) {
                            "用 API 实时刷新本机 $activeShipmentCount 笔在途快件"
                        } else {
                            "刷新本机在途快件（点击各运输公司查全网新包裹）"
                        },
                        color = colors.ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }

                HorizontalDivider(color = colors.divider)
                Text("各大运输公司官方查件（内置网页自动填号与提取）", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

                ExpressPhoneLookup.channels.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        pair.forEach { channel ->
                            LinearCard(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                onClick = {
                                    LinearHaptics.tick(view)
                                    if (cleanPhone.length >= 4) onSavePhone(cleanPhone)
                                    onOpenChannel(channel, cleanPhone)
                                },
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        channel.name,
                                        color = colors.ink,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        channel.shortLabel,
                                        color = colors.mutedInk,
                                        fontSize = 10.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (pair.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("关闭", color = colors.accentBright, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}
