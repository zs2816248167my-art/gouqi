package com.example.shoppinghub.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.ui.theme.AppColors
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.platformColor
import com.example.shoppinghub.ui.theme.statusColor
import java.time.ZoneId
import java.time.format.DateTimeFormatter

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
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            color = AppColors.Ink,
            fontWeight = FontWeight.Bold,
            fontSize = 17.sp,
            modifier = Modifier.weight(1f),
        )
        Text(trailing, color = AppColors.MutedInk, fontSize = 12.sp, style = TabularNumberStyle)
    }
}

@Composable
fun PlatformFilterRow(
    selectedPlatform: ShoppingPlatform?,
    onSelected: (ShoppingPlatform?) -> Unit,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selectedPlatform == null,
            onClick = { onSelected(null) },
            label = { Text("全部平台", fontSize = 12.sp) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = AppColors.Blue.copy(alpha = 0.12f),
                selectedLabelColor = AppColors.Blue,
            ),
        )
        ShoppingPlatform.entries.forEach { platform ->
            val accent = platformColor(platform)
            FilterChip(
                selected = selectedPlatform == platform,
                onClick = { onSelected(if (selectedPlatform == platform) null else platform) },
                leadingIcon = {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(accent))
                },
                label = { Text(platform.label, fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = accent.copy(alpha = 0.12f),
                    selectedLabelColor = AppColors.Ink,
                ),
            )
        }
    }
}

@Composable
fun StatusFilterRow(
    selectedStatus: OrderStatus?,
    onSelected: (OrderStatus?) -> Unit,
) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selectedStatus == null,
            onClick = { onSelected(null) },
            label = { Text("全部状态", fontSize = 12.sp) },
            colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = AppColors.Blue.copy(alpha = 0.12f),
                selectedLabelColor = AppColors.Blue,
            ),
        )
        OrderStatus.entries.forEach { status ->
            val accent = statusColor(status)
            FilterChip(
                selected = selectedStatus == status,
                onClick = { onSelected(if (selectedStatus == status) null else status) },
                label = { Text(status.label, fontSize = 12.sp) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = accent.copy(alpha = 0.12f),
                    selectedLabelColor = accent,
                ),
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
    val accent = platformColor(order.platform)
    val context = LocalContext.current
    var expanded by remember(order.id) { mutableStateOf(false) }
    val createdText = remember(order.createdAt) {
        order.createdAt.atZone(ZoneId.systemDefault()).format(CompactDateFormatter)
    }
    val firstItem = order.items.firstOrNull()

    Surface(
        modifier = modifier.fillMaxWidth().clickable { onClick(order) },
        color = AppColors.CardWhite,
        border = BorderStroke(1.dp, AppColors.CardBorder),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(22.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(order.platform.label.take(1), color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                }
                Spacer(Modifier.width(7.dp))
                Text(order.platform.label, color = AppColors.Ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Spacer(Modifier.width(6.dp))
                Text(createdText, color = AppColors.MutedInk, fontSize = 11.sp, style = TabularNumberStyle)
                if (order.isDemo) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "示例",
                        color = AppColors.MutedInk,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(AppColors.DividerLight)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                order.shipment?.pickupCode?.takeIf { order.status != OrderStatus.DELIVERED }?.let { code ->
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "取件 $code",
                        color = AppColors.Amber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TabularNumberStyle,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(AppColors.Amber.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
                Spacer(Modifier.weight(1f))
                StatusBadge(order.status)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                ProductThumbnail(
                    imageUrl = firstItem?.imageUrl,
                    title = order.title,
                    platform = order.platform,
                    size = 68.dp,
                    quantity = firstItem?.quantity ?: 1,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        order.title,
                        color = AppColors.Ink,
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
                        color = AppColors.MutedInk,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("¥", color = AppColors.Ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(1.dp))
                        Text(
                            order.totalAmountFen.toYuan(),
                            color = AppColors.Ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            style = TabularNumberStyle,
                        )
                    }
                }
            }

            val receiptSummary = remember(order.status, order.shipment) {
                val shipment = order.shipment
                when {
                    shipment?.events?.firstOrNull()?.description != null ->
                        "${order.status.label} · ${shipment.events.first().description}"
                    shipment?.displayCarrier != null ->
                        "${order.status.label} · ${shipment.displayCarrier}"
                    order.status == OrderStatus.DELIVERED -> "已签收 · 包裹已送达"
                    order.status == OrderStatus.TO_SHIP -> "待发货 · 等待商家发出"
                    order.status == OrderStatus.TO_PAY -> "待付款 · 请尽快完成支付"
                    order.status == OrderStatus.AFTER_SALE -> "售后中 · 正在处理"
                    else -> "运输中 · 暂无最新节点"
                }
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
                    imageVector = Icons.Filled.LocalShipping,
                    contentDescription = null,
                    tint = statusColor(order.status),
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    receiptSummary,
                    color = AppColors.SecondaryInk,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (expanded) "收起" else "单号/地址",
                        color = AppColors.Blue,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = AppColors.Blue,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(AppColors.LogisticsTint)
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
                    order.shipment?.pickupCode?.takeIf(String::isNotBlank)?.let { pickupCode ->
                        val station = order.shipment.pickupStation?.takeIf(String::isNotBlank)
                        CopyableFieldRow(
                            label = "取件码",
                            value = listOfNotNull(pickupCode, station).joinToString(" · "),
                            onCopy = {
                                context.copyPlainText(pickupCode)
                                onCopied("已复制取件码")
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
                    HorizontalDivider(color = AppColors.CardBorder)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "复制全部信息",
                            color = AppColors.MutedInk,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    val summary = buildList {
                                        add("平台：${order.platform.label}")
                                        add("商品：${order.title}")
                                        add("状态：${order.status.label}")
                                        add("订单号：${order.displayOrderNumber()}")
                                        order.shipment?.trackingNo?.takeIf(String::isNotBlank)?.let { add("运单号：$it") }
                                        order.shipment?.pickupCode?.takeIf(String::isNotBlank)?.let { add("取件码：$it") }
                                        order.shippingAddress?.takeIf(String::isNotBlank)?.let { add("收货地址：$it") }
                                    }.joinToString("\n")
                                    context.copyPlainText(summary)
                                    onCopied("已复制全部订单信息")
                                }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                        Text(
                            "完整详情与物流轨迹 ›",
                            color = AppColors.Blue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onClick(order) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = AppColors.MutedInk,
            fontSize = 12.sp,
            modifier = Modifier.width(62.dp),
        )
        Text(
            value,
            color = if (copyEnabled) AppColors.Ink else AppColors.MutedInk,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        if (copyEnabled) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(AppColors.Blue.copy(alpha = 0.1f))
                    .clickable(onClick = onCopy)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = "复制$label",
                    tint = AppColors.Blue,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text("复制", color = AppColors.Blue, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
fun StatusBadge(status: OrderStatus) {
    val color = statusColor(status)
    Text(
        status.label,
        color = color,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.12f))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun EmptyOrders(
    onImport: () -> Unit,
    title: String = "还没有符合条件的订单",
    subtitle: String = "导入订单文件、登录同步或识别快递短信后，这里会显示订单和物流进度",
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = AppColors.CardWhite,
        border = BorderStroke(1.dp, AppColors.CardBorder),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(title, color = AppColors.Ink, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            Text(subtitle, color = AppColors.MutedInk, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            OutlinedButton(onClick = onImport, modifier = Modifier.padding(top = 14.dp)) { Text("导入订单 CSV") }
        }
    }
}