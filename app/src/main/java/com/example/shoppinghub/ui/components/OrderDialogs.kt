package com.example.shoppinghub.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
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
import com.example.shoppinghub.ui.theme.AppColors
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.platformColor
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

private val OrderDateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
private val EventDateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

@Composable
fun OrderDetailDialog(
    order: Order,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onQuickStatusChange: (OrderStatus) -> Unit,
    onRefreshTracking: () -> Unit,
    onCopied: (String) -> Unit,
) {
    val context = LocalContext.current
    val createdText = remember(order.createdAt) {
        order.createdAt.atZone(ZoneId.systemDefault()).format(OrderDateTimeFormatter)
    }
    val firstItem = order.items.firstOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ProductThumbnail(
                    imageUrl = firstItem?.imageUrl,
                    title = order.title,
                    platform = order.platform,
                    size = 56.dp,
                    quantity = firstItem?.quantity ?: 1,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(order.platform.label, color = platformColor(order.platform), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        order.title,
                        color = AppColors.Ink,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CopyableFieldRow(
                    label = "订单号",
                    value = order.displayOrderNumber(),
                    onCopy = {
                        context.copyPlainText(order.displayOrderNumber())
                        onCopied("已复制订单号")
                    },
                )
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
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("下单时间", color = AppColors.MutedInk, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text(createdText, color = AppColors.Ink, fontSize = 13.sp, style = TabularNumberStyle)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("订单金额", color = AppColors.MutedInk, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    Text("¥${order.totalAmountFen.toYuan()}", color = AppColors.Ink, fontWeight = FontWeight.Bold, style = TabularNumberStyle)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("当前状态", color = AppColors.MutedInk, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    StatusBadge(order.status)
                }
                if (order.items.isNotEmpty()) {
                    HorizontalDivider(color = AppColors.DividerLight)
                    Text("商品明细", color = AppColors.Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    order.items.forEach { item ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(item.title, color = AppColors.Ink, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            Text(
                                "${item.variant ?: "默认"} × ${item.quantity}",
                                color = AppColors.MutedInk,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                HorizontalDivider(color = AppColors.DividerLight)
                Text("快捷更新状态", color = AppColors.Ink, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OrderStatus.entries.forEach { candidate ->
                        AssistChip(
                            onClick = { if (candidate != order.status) onQuickStatusChange(candidate) },
                            enabled = candidate != order.status,
                            label = { Text(candidate.label, fontSize = 12.sp) },
                        )
                    }
                }
                order.shipment?.let { shipment ->
                    HorizontalDivider(color = AppColors.DividerLight)
                    if (!shipment.pickupCode.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AppColors.PickupBg)
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "取件码：${shipment.pickupCode}",
                                    color = AppColors.Amber,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    style = TabularNumberStyle,
                                )
                                shipment.pickupStation?.let { station ->
                                    Text(station, color = AppColors.MutedInk, fontSize = 12.sp)
                                }
                            }
                            TextButton(onClick = {
                                context.copyPlainText(shipment.pickupCode)
                                onCopied("已复制取件码")
                            }) { Text("复制", fontSize = 12.sp) }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("物流轨迹", color = AppColors.Ink, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (shipment.trackingNo.isNotBlank()) {
                            TextButton(onClick = onRefreshTracking) { Text("实时查件", fontSize = 12.sp) }
                        }
                    }
                    if (shipment.trackingNo.isNotBlank()) {
                        CopyableFieldRow(
                            label = "运单号",
                            value = listOfNotNull(shipment.displayCarrier, shipment.trackingNo).joinToString(" · "),
                            onCopy = {
                                context.copyPlainText(shipment.trackingNo)
                                onCopied("已复制运单号")
                            },
                        )
                    } else {
                        Text(shipment.company.ifBlank { PLACEHOLDER_CARRIER }, color = AppColors.MutedInk, fontSize = 12.sp)
                    }
                    if (shipment.events.isEmpty()) {
                        Text("暂无详细物流节点", color = AppColors.MutedInk, fontSize = 12.sp)
                    } else {
                        val sortedEvents = remember(shipment.events) {
                            shipment.events.sortedByDescending { it.occurredAt }
                        }
                        sortedEvents.forEachIndexed { index, event ->
                            Row(verticalAlignment = Alignment.Top) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Box(
                                        Modifier
                                            .size(if (index == 0) 10.dp else 7.dp)
                                            .clip(CircleShape)
                                            .background(if (index == 0) AppColors.Blue else Color(0xFFB9C2D0)),
                                    )
                                    if (index < sortedEvents.lastIndex) {
                                        Box(Modifier.width(1.dp).height(28.dp).background(Color(0xFFDDE3EB)))
                                    }
                                }
                                Spacer(Modifier.width(9.dp))
                                Column {
                                    Text(event.description, color = AppColors.Ink, fontSize = 13.sp)
                                    Text(
                                        listOfNotNull(
                                            event.location,
                                            event.occurredAt.atZone(ZoneId.systemDefault()).format(EventDateTimeFormatter),
                                        ).joinToString(" · "),
                                        color = AppColors.MutedInk,
                                        fontSize = 11.sp,
                                        style = TabularNumberStyle,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } },
        dismissButton = {
            Row {
                TextButton(onClick = onEdit) { Text("编辑") }
                TextButton(onClick = onDelete) { Text("删除", color = AppColors.Rose) }
            }
        },
    )
}

@Composable
fun OrderEditorDialog(
    order: Order?,
    existingOrders: List<Order>,
    onDismiss: () -> Unit,
    onSave: (Order) -> Unit,
) {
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

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (order == null) "新增订单" else "编辑订单") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { platformMenu = true }, enabled = order == null, modifier = Modifier.fillMaxWidth()) {
                            Text(platform.label, maxLines = 1)
                        }
                        DropdownMenu(expanded = platformMenu, onDismissRequest = { platformMenu = false }) {
                            ShoppingPlatform.entries.forEach { choice ->
                                DropdownMenuItem(
                                    text = { Text(choice.label) },
                                    onClick = { platform = choice; platformMenu = false },
                                )
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        OutlinedButton(onClick = { statusMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(status.label, maxLines = 1)
                        }
                        DropdownMenu(expanded = statusMenu, onDismissRequest = { statusMenu = false }) {
                            OrderStatus.entries.forEach { choice ->
                                DropdownMenuItem(
                                    text = { Text(choice.label) },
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
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("商品名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = variant,
                        onValueChange = { variant = it },
                        label = { Text("规格（可选）") },
                        singleLine = true,
                        modifier = Modifier.weight(1.4f),
                    )
                    OutlinedTextField(
                        value = quantityText,
                        onValueChange = { quantityText = it },
                        label = { Text("数量") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(0.8f),
                    )
                }
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it },
                    label = { Text("订单金额（元）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = shippingAddress,
                    onValueChange = { shippingAddress = it },
                    label = { Text("收货地址（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = imageUrl,
                    onValueChange = { imageUrl = it },
                    label = { Text("商品图片链接（可选）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("物流与取件信息", color = AppColors.Ink, fontWeight = FontWeight.SemiBold)
                if (order?.shipment != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = removeShipment, onCheckedChange = { removeShipment = it })
                        Text("移除物流信息和轨迹", color = AppColors.MutedInk, fontSize = 13.sp)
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
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = carrier,
                    onValueChange = { carrier = it },
                    label = { Text("快递公司") },
                    enabled = !removeShipment,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pickupCode,
                        onValueChange = { pickupCode = it },
                        label = { Text("取件码（可选）") },
                        enabled = !removeShipment,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = pickupStation,
                        onValueChange = { pickupStation = it },
                        label = { Text("驿站/柜（可选）") },
                        enabled = !removeShipment,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = latestEvent,
                    onValueChange = { latestEvent = it },
                    label = { Text("最新物流动态") },
                    enabled = !removeShipment,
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
                    modifier = Modifier.fillMaxWidth(),
                )
                errorText?.let { Text(it, color = AppColors.Rose, fontSize = 12.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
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
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}