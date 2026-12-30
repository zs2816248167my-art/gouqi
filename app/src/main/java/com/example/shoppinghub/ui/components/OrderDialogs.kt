package com.example.shoppinghub.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.data.tracking.*
import com.example.shoppinghub.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.delay

private val OrderDateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val EventDateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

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
    val createdText = remember(order.createdAt) { order.createdAt.atZone(ZoneId.systemDefault()).format(OrderDateTimeFormatter) }
    val firstItem = order.items.firstOrNull()
    LaunchedEffect(order.id) { onAutoEnrich() }

    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = sheetState,
        shape = RoundedCornerShape(topStart = LinearTokens.SheetRadius, topEnd = LinearTokens.SheetRadius),
        containerColor = colors.sheetBg, contentColor = colors.ink, dragHandle = { AppleSheetDragHandle() },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProductThumbnail(firstItem?.imageUrl, order.title, order.platform, size = 60.dp, keYuLan = true)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(order.platform.label, color = platformColor(order.platform, colors.isDark), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(order.title, color = colors.ink, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("¥", color = colors.mutedInk, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(1.dp))
                        AnimatedSplitCurrencyText(order.totalAmountFen, color = colors.ink, integerFontSize = 20.sp, fractionFontSize = 13.sp)
                    }
                    Spacer(Modifier.height(3.dp))
                    StatusBadge(order.status)
                }
            }

            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OrderPickupInfo(order = order, onCopied = onCopied)
                GroupedSheetCard {
                    CopyableFieldRow("订单号", order.displayOrderNumber()) { context.copyPlainText(order.displayOrderNumber()); onCopied("已复制订单号") }
                    HorizontalDivider(color = colors.divider)
                    CopyableFieldRow(
                        "收货地址", order.shippingAddress?.takeIf(String::isNotBlank) ?: "暂未获取收货地址",
                        copyEnabled = !order.shippingAddress.isNullOrBlank(),
                    ) { order.shippingAddress?.let { context.copyPlainText(it); onCopied("已复制收货地址") } }
                    HorizontalDivider(color = colors.divider)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("下单时间", color = colors.mutedInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(createdText, color = colors.ink, fontSize = 12.sp, style = TabularNumberStyle)
                    }
                }

                if (order.items.isNotEmpty()) {
                    GroupedSheetCard(spacing = 8.dp) {
                        Text("商品明细  ·  ${order.shangPinShuLiang()}", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        order.items.forEachIndexed { idx, item ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                ProductThumbnail(item.imageUrl, item.title, order.platform, size = 48.dp, keYuLan = true)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(item.title, color = colors.ink, fontSize = 13.sp, lineHeight = 18.sp)
                                    item.variant?.takeIf(String::isNotBlank)?.let {
                                        Text(it, color = colors.secondaryInk, fontSize = 12.sp, lineHeight = 16.sp)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Text("×${item.quantity}", color = colors.secondaryInk, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (idx < order.items.lastIndex) HorizontalDivider(color = colors.divider)
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("快捷更新状态", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OrderStatus.entries.forEach { candidate ->
                            val accent = statusColor(candidate, colors)
                            LinearFilterPill(
                                label = candidate.label, selected = candidate == order.status, accentColor = accent,
                                enabled = candidate != order.status,
                                leadingContent = { LinearStatusIcon(candidate, accent, 11.dp) },
                                onClick = { if (candidate != order.status) onQuickStatusChange(candidate) },
                            )
                        }
                    }
                }

                val activeShipment = order.shipment
                if (order.status != OrderStatus.CANCELED || activeShipment != null) {
                    val canOpenWeb = (order.platform in ShoppingPlatform.syncablePlatforms && order.platform != ShoppingPlatform.DOUYIN) || !activeShipment?.trackingNo.isNullOrBlank()
                    GroupedSheetCard {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("物流轨迹", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            TextButton(enabled = !isAutoEnriching, onClick = { LinearHaptics.tick(view); onRefreshTracking() }) {
                                Text(if (isAutoEnriching) "查询中…" else "重新查询", color = if (isAutoEnriching) colors.mutedInk else colors.accentBright, fontSize = 12.sp)
                            }
                            if (canOpenWeb) TextButton(onClick = { LinearHaptics.tick(view); onOpenWebLogistics() }) { Text("网页查看", color = colors.secondaryInk, fontSize = 12.sp) }
                        }
                        if (isAutoEnriching) {
                            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = colors.accentBright, trackColor = colors.divider)
                                Text("正在自动查询完整详情与物流轨迹…", color = colors.mutedInk, fontSize = 11.sp)
                            }
                        }
                        if (!activeShipment?.trackingNo.isNullOrBlank()) {
                            CopyableFieldRow("运单号", listOfNotNull(activeShipment!!.displayCarrier, activeShipment.trackingNo).joinToString(" · ")) {
                                context.copyPlainText(activeShipment.trackingNo); onCopied("已复制运单号")
                            }
                        } else {
                            Text(activeShipment?.company?.takeIf { it.isNotBlank() && it != PLACEHOLDER_CARRIER } ?: "暂未获取运单号（将自动同步，或点击“网页查看”手动提取）", color = colors.mutedInk, fontSize = 12.sp)
                        }
                        val events = activeShipment?.events.orEmpty()
                        if (events.isEmpty()) Text("暂无详细物流节点", color = colors.mutedInk, fontSize = 12.sp)
                        else {
                            val sortedEvents = remember(events) { events.sortedByDescending { it.occurredAt } }
                            val isActiveTransit = !order.status.isTerminal && sortedEvents.size >= 2
                            val flowPhase = if (isActiveTransit) {
                                rememberInfiniteTransition(label = "logisticsFlow").animateFloat(1f, 0f, infiniteRepeatable(tween(1500, easing = LinearEasing), RepeatMode.Restart), label = "logisticsFlowPhase").value
                            } else 0f
                            sortedEvents.forEachIndexed { index, event ->
                                val reveal = remember(order.id, index) { Animatable(if (index >= 10) 1f else 0f) }
                                LaunchedEffect(order.id, index) {
                                    if (index < 10) {
                                        if (index > 0) delay(index * 32L)
                                        reveal.animateTo(1f, spring(0.80f, 380f))
                                    }
                                }
                                Row(
                                    modifier = Modifier.graphicsLayer { val v = reveal.value.coerceIn(0f, 1f); alpha = v; translationY = (1f - v) * 10.dp.toPx() },
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(16.dp)) {
                                        if (index == 0) LivePulseDot(colors.accentBright, true, 7.dp)
                                        else Box(Modifier.padding(top = 4.dp).size(7.dp).clip(CircleShape).background(colors.subtleInk))
                                        if (index < sortedEvents.lastIndex) {
                                            if (index == 0 && isActiveTransit) {
                                                Canvas(Modifier.width(8.dp).height(28.dp)) {
                                                    val xMid = size.width / 2f
                                                    val y = size.height * flowPhase
                                                    drawLine(colors.borderStrong, Offset(xMid, 0f), Offset(xMid, size.height), 1.dp.toPx())
                                                    drawCircle(Brush.radialGradient(listOf(colors.accentBright, Color.Transparent), Offset(xMid, y), 4.dp.toPx()), 4.dp.toPx(), Offset(xMid, y))
                                                    drawCircle(colors.accentBright, 1.6.dp.toPx(), Offset(xMid, y))
                                                }
                                            } else Box(Modifier.width(1.dp).height(28.dp).background(colors.borderStrong))
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Column(Modifier.padding(bottom = 6.dp)) {
                                        Text(event.description, color = if (index == 0) colors.ink else colors.secondaryInk, fontSize = 13.sp, fontWeight = if (index == 0) FontWeight.Medium else FontWeight.Normal)
                                        Text(listOfNotNull(event.location, event.occurredAt.atZone(ZoneId.systemDefault()).format(EventDateTimeFormatter)).joinToString(" · "), color = colors.mutedInk, fontSize = 11.sp, style = TabularNumberStyle)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                LinearGhostButton(onDelete, Modifier.weight(0.8f), accentBorder = colors.rose.copy(alpha = 0.45f)) { Text("删除", color = colors.rose, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                LinearGhostButton(onEdit, Modifier.weight(0.9f)) { Text("编辑", color = colors.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                LinearButton(onDismiss, Modifier.weight(1.2f)) { Text("完成", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderEditorDialog(order: Order?, existingOrders: List<Order>, onDismiss: () -> Unit, onSave: (Order) -> Unit) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var platform by remember(order?.id) { mutableStateOf(order?.platform ?: ShoppingPlatform.JD) }
    var status by remember(order?.id) { mutableStateOf(order?.status ?: OrderStatus.TO_SHIP) }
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

    val attemptSave = {
        val amountFen = parseYuanToFenOrNull(amount)
        val parsedQty = quantityText.trim().toIntOrNull()
        val normalizedNo = orderNumber.trim()
        when {
            title.isBlank() -> errorText = "请填写商品名称"
            parsedQty == null || parsedQty <= 0 -> errorText = "请输入有效的商品数量"
            amountFen == null || amountFen < 0 -> errorText = "请输入有效的订单金额"
            order == null && normalizedNo.isNotEmpty() && existingOrders.any { it.platform == platform && it.displayOrderNumber() == normalizedNo } -> errorText = "该平台下的订单号已存在"
            else -> {
                LinearHaptics.confirm(view)
                val event = latestEvent.trim()
                val prevEvents = order?.shipment?.events.orEmpty()
                val prevLatest = prevEvents.maxByOrNull { it.occurredAt }
                val loc = location.trim().takeIf(String::isNotEmpty)
                val changed = event.isNotEmpty() && (event != prevLatest?.description || loc != prevLatest?.location)
                val events = (prevEvents + if (changed) listOf(ShipmentEvent(event, loc, Instant.now())) else emptyList())
                    .distinctBy { it.occurredAt to it.description }.sortedByDescending { it.occurredAt }
                val pCode = pickupCode.trim().takeIf(String::isNotEmpty)
                val pStation = pickupStation.trim().takeIf(String::isNotEmpty)
                val shipment = if (removeShipment) null
                else if (carrier.isNotBlank() || trackingNo.isNotBlank() || events.isNotEmpty() || pCode != null || pStation != null || order?.shipment != null) {
                    Shipment(carrier.trim().ifBlank { PLACEHOLDER_CARRIER }, trackingNo.trim(), status.label, order?.shipment?.eta, events, pCode, pStation)
                } else null
                val firstItem = OrderItem(title.trim(), variant.trim().takeIf(String::isNotEmpty), parsedQty, imageUrl.trim().takeIf(String::isNotEmpty))
                val items = order?.items?.let { if (it.isEmpty()) listOf(firstItem) else listOf(firstItem) + it.drop(1) } ?: listOf(firstItem)
                onSave(
                    Order(
                        id = order?.id ?: "ORDER-${platform.name}-${normalizedNo.ifBlank { UUID.randomUUID().toString() }}",
                        platform = platform, title = title.trim(), items = items, totalAmountFen = amountFen, status = status,
                        createdAt = order?.createdAt ?: Instant.now(), shipment = shipment, isDemo = false,
                        shippingAddress = shippingAddress.trim().takeIf(String::isNotEmpty),
                    ),
                )
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = sheetState,
        shape = RoundedCornerShape(topStart = LinearTokens.SheetRadius, topEnd = LinearTokens.SheetRadius),
        containerColor = colors.sheetBg, contentColor = colors.ink, dragHandle = { AppleSheetDragHandle() },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 18.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onDismiss) { Text("取消", color = colors.mutedInk, fontSize = 14.sp) }
                Text(if (order == null) "新增订单" else "编辑订单", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                TextButton(attemptSave) { Text("保存", color = colors.accentBright, fontWeight = FontWeight.SemiBold, fontSize = 14.sp) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownSelectorButton(platform.label, ShoppingPlatform.entries, ShoppingPlatform::label, { platform = it }, Modifier.weight(1f), 13.sp)
                    DropdownSelectorButton(status.label, OrderStatus.entries, OrderStatus::label, { status = it }, Modifier.weight(1f), 13.sp)
                }
                LinearInputField(orderNumber, { orderNumber = it }, "平台订单号（留空自动生成）", readOnly = order != null)
                LinearInputField(title, { title = it }, "商品名称")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearInputField(variant, { variant = it }, "规格（可选）", Modifier.weight(1.4f))
                    LinearInputField(quantityText, { quantityText = it }, "数量", Modifier.weight(0.8f), keyboardType = KeyboardType.Number)
                }
                LinearInputField(amount, { amount = it }, "订单金额（元）", keyboardType = KeyboardType.Decimal)
                LinearInputField(shippingAddress, { shippingAddress = it }, "收货地址（可选）")
                LinearInputField(imageUrl, { imageUrl = it }, "商品图片链接（可选）")
                Text("物流与取件信息", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                if (order?.shipment != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(removeShipment, { removeShipment = it })
                        Text("移除物流信息和轨迹", color = colors.mutedInk, fontSize = 13.sp)
                    }
                }
                LinearInputField(
                    trackingNo,
                    { next -> trackingNo = next; if (carrier.isBlank()) ExpressCarrierDetector.detect(trackingNo = next)?.let { carrier = it.displayName } },
                    "运单号（输入可自动识别快递）", enabled = !removeShipment,
                )
                LinearInputField(carrier, { carrier = it }, "快递公司", enabled = !removeShipment)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearInputField(pickupCode, { pickupCode = it }, "取件码（可选）", Modifier.weight(1f), enabled = !removeShipment)
                    LinearInputField(pickupStation, { pickupStation = it }, "驿站/柜（可选）", Modifier.weight(1f), enabled = !removeShipment)
                }
                LinearInputField(latestEvent, { latestEvent = it }, "最新物流动态", enabled = !removeShipment, singleLine = false, minLines = 2, maxLines = 3)
                LinearInputField(location, { location = it }, "物流地点（可选）", enabled = !removeShipment)
                errorText?.let { Text(it, color = colors.rose, fontSize = 12.sp) }
            }
        }
    }
}

/** 个人手机号绑定与各大运输公司实时查件工作台弹窗。 */
@Composable
fun PhoneExpressLookupDialog(
    initialPhone: String, activeShipmentCount: Int, apiConfigured: Boolean,
    onDismiss: () -> Unit, onSavePhone: (String) -> Unit, onRefreshApiAll: () -> Unit,
    onOpenChannel: (ExpressLookupChannel, String) -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    var phoneInput by remember(initialPhone) { mutableStateOf(initialPhone) }
    val cleanPhone = remember(phoneInput) { phoneInput.filter(Char::isDigit).take(11) }

    AlertDialog(
        onDismissRequest = onDismiss, containerColor = colors.sheetBg, titleContentColor = colors.ink,
        textContentColor = colors.secondaryInk, shape = RoundedCornerShape(22.dp),
        title = { Text("手机号查询各大快递快件", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("绑定个人常用收件手机号后，会自动同步尾号至顺丰/中通/京东查件接口，并在打开各快递官方查件页时自动预填号码、提取快件回写购齐。", color = colors.mutedInk, fontSize = 12.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    LinearInputField(phoneInput, { phoneInput = it.filter(Char::isDigit).take(11) }, "收件手机号（11位）", Modifier.weight(1f), keyboardType = KeyboardType.Phone)
                    LinearButton(onClick = { LinearHaptics.confirm(view); onSavePhone(cleanPhone) }, enabled = cleanPhone.length >= 4) {
                        Text("保存", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (cleanPhone.length == 11) {
                    Text("当前号段：${ExpressPhoneLookup.maskPhone(cleanPhone)}（后4位 ${cleanPhone.takeLast(4)} 已联动快递查询）", color = colors.mint, fontSize = 11.sp)
                }
                LinearGhostButton(onClick = { LinearHaptics.tick(view); if (cleanPhone.length >= 4) onSavePhone(cleanPhone); onRefreshApiAll() }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        if (apiConfigured) "用 API 实时刷新本机 $activeShipmentCount 笔在途快件" else "刷新本机在途快件（点击各运输公司查全网新包裹）",
                        color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    )
                }
                HorizontalDivider(color = colors.divider)
                Text("各大运输公司官方查件（内置网页自动填号与提取）", color = colors.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                ExpressPhoneLookup.channels.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { channel ->
                            LinearCard(
                                modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp),
                                onClick = { LinearHaptics.tick(view); if (cleanPhone.length >= 4) onSavePhone(cleanPhone); onOpenChannel(channel, cleanPhone) },
                            ) {
                                Column(Modifier.padding(horizontal = 10.dp, vertical = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(channel.name, color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(channel.shortLabel, color = colors.mutedInk, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text("关闭", color = colors.accentBright, fontWeight = FontWeight.SemiBold) } },
    )
}
