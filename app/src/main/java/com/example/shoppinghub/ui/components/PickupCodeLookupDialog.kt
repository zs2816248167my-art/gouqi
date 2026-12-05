package com.example.shoppinghub.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.Order
import com.example.shoppinghub.ui.PickupCodeLookupUiResult
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme

@Composable
fun PickupCodeLookupDialog(
    orders: List<Order>,
    apiConfigured: Boolean,
    isQuerying: Boolean,
    result: PickupCodeLookupUiResult?,
    onDismiss: () -> Unit,
    onQuery: (trackingNo: String, carrierName: String, orderId: String?) -> Unit,
) {
    val colors = LinearTheme.colors
    val view = androidx.compose.ui.platform.LocalView.current
    val candidates = remember(orders) {
        orders
            .filter { !it.isDemo && !it.shipment?.trackingNo.isNullOrBlank() }
            .sortedByDescending { it.createdAt }
    }
    var selectedOrderId by remember { mutableStateOf<String?>(null) }
    var trackingNo by remember { mutableStateOf("") }
    var carrierName by remember { mutableStateOf("") }
    var menuExpanded by remember { mutableStateOf(false) }
    val selectedOrder = remember(candidates, selectedOrderId) {
        selectedOrderId?.let { id -> candidates.firstOrNull { it.id == id } }
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.ink,
        unfocusedTextColor = colors.ink,
        focusedBorderColor = colors.accentBright,
        unfocusedBorderColor = colors.borderStrong,
        focusedLabelColor = colors.accentBright,
        unfocusedLabelColor = colors.mutedInk,
        cursorColor = colors.accentBright,
    )

    LaunchedEffect(selectedOrderId, selectedOrder?.shipment?.trackingNo, selectedOrder?.shipment?.displayCarrier) {
        selectedOrder?.let { order ->
            trackingNo = order.shipment?.trackingNo.orEmpty()
            carrierName = order.shipment?.displayCarrier.orEmpty()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.sheetBg,
        titleContentColor = colors.ink,
        textContentColor = colors.secondaryInk,
        shape = RoundedCornerShape(22.dp),
        title = { Text("查询取件码", fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    if (apiConfigured) {
                        "可选择已导入包裹，或手动输入运单号。查询到取件码后会自动写回对应商品。"
                    } else {
                        "请先在设置中配置快递100或快递鸟 API；手动查询结果不会创建新商品。"
                    },
                    color = colors.mutedInk,
                    fontSize = 12.sp,
                )

                Box {
                    LinearGhostButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            selectedOrder?.let { "已选：${it.title}" } ?: "选择已导入包裹（可选）",
                            color = colors.ink,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("手动输入单号") },
                            onClick = {
                                selectedOrderId = null
                                menuExpanded = false
                            },
                        )
                        candidates.forEach { order ->
                            DropdownMenuItem(
                                text = {
                                    Column {
                                        Text(order.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "${order.shipment?.displayCarrier ?: "承运商待识别"} · ${order.shipment?.trackingNo}",
                                            color = colors.mutedInk,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                                onClick = {
                                    selectedOrderId = order.id
                                    menuExpanded = false
                                },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = trackingNo,
                    onValueChange = { trackingNo = it.trimStart() },
                    label = { Text("运单号") },
                    singleLine = true,
                    enabled = !isQuerying,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = carrierName,
                    onValueChange = { carrierName = it },
                    label = { Text("快递公司（可选）") },
                    singleLine = true,
                    enabled = !isQuerying,
                    colors = fieldColors,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )

                if (isQuerying) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accentBright,
                        trackColor = colors.divider,
                    )
                }

                result?.let { lookup ->
                    val resultColor = if (lookup.success) colors.mint else colors.rose
                    LinearCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(lookup.message, color = resultColor, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            if (lookup.success) {
                                Text("快递：${lookup.carrierName.ifBlank { "未知" }}", color = colors.secondaryInk, fontSize = 12.sp)
                                Text("单号：${lookup.trackingNo}", color = colors.secondaryInk, fontSize = 12.sp)
                                Text(
                                    "取件码：${lookup.pickupCode ?: "暂未从轨迹中获取"}",
                                    color = colors.ink,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                )
                                lookup.pickupStation?.takeIf(String::isNotBlank)?.let {
                                    Text("位置：$it", color = colors.secondaryInk, fontSize = 12.sp)
                                }
                                lookup.latestEvent?.takeIf(String::isNotBlank)?.let {
                                    Text("最新动态：$it", color = colors.mutedInk, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                                lookup.linkedOrderTitle?.let {
                                    Text("已写回商品：$it", color = colors.mint, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(2.dp))
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = {
                        LinearHaptics.tick(view)
                        onQuery(trackingNo.trim(), carrierName.trim(), selectedOrderId)
                    },
                    enabled = !isQuerying && trackingNo.trim().length >= 6 && apiConfigured,
                ) {
                    Text("查询", color = colors.accentBright, fontWeight = FontWeight.SemiBold)
                }
                TextButton(onClick = onDismiss, enabled = !isQuerying) {
                    Text("关闭", color = colors.mutedInk, fontWeight = FontWeight.SemiBold)
                }
            }
        },
    )
}
