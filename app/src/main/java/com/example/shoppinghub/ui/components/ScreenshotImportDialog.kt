package com.example.shoppinghub.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.importer.*
import com.example.shoppinghub.data.model.*
import com.example.shoppinghub.data.tracking.ExpressCarrierDetector
import com.example.shoppinghub.ui.theme.*
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.launch

/** 截图导入订单弹窗：支持选平台或自动识别，离线 OCR 解析后填充可编辑表单。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScreenshotImportDialog(onDismiss: () -> Unit, onImportOrder: (Order) -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = LinearTheme.colors
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var selectedSource by remember { mutableStateOf<ShoppingPlatform?>(null) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var ocrPayload by remember { mutableStateOf<ScreenshotOcrPayload?>(null) }
    var draft by remember { mutableStateOf<ParsedScreenshotOrder?>(null) }
    var isRecognizing by remember { mutableStateOf(false) }
    var ocrError by remember { mutableStateOf<String?>(null) }

    var platform by remember { mutableStateOf(ShoppingPlatform.OTHER) }
    var status by remember { mutableStateOf(OrderStatus.SHIPPING) }
    var orderNumber by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var variant by remember { mutableStateOf("") }
    var quantityText by remember { mutableStateOf("1") }
    var amountText by remember { mutableStateOf("") }
    var shippingAddress by remember { mutableStateOf("") }
    var carrier by remember { mutableStateOf("") }
    var trackingNo by remember { mutableStateOf("") }
    var pickupCode by remember { mutableStateOf("") }
    var pickupStation by remember { mutableStateOf("") }
    var latestEvent by remember { mutableStateOf("") }
    var useCroppedThumb by remember { mutableStateOf(true) }
    var formError by remember { mutableStateOf<String?>(null) }

    fun applyParsed(parsed: ParsedScreenshotOrder, thumbUri: String?) {
        draft = parsed; platform = parsed.platform; status = parsed.status; orderNumber = parsed.orderNumber
        title = parsed.title; variant = parsed.variant; quantityText = parsed.quantity.toString()
        amountText = parsed.totalAmountFen?.takeIf { it > 0L }?.toYuan().orEmpty()
        shippingAddress = parsed.shippingAddress; carrier = parsed.carrier; trackingNo = parsed.trackingNo
        pickupCode = parsed.pickupCode; pickupStation = parsed.pickupStation
        latestEvent = parsed.events.firstOrNull()?.description.orEmpty()
        useCroppedThumb = !thumbUri.isNullOrBlank(); formError = null
    }

    fun reparseWith(source: ShoppingPlatform?) {
        selectedSource = source
        if (source != null) platform = source
        ocrPayload?.let { p -> applyParsed(ScreenshotOrderParser.parse(p.lines, source, p.imageWidth, p.imageHeight), p.croppedThumbUri) }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        pickedUri = uri; isRecognizing = true; ocrError = null; formError = null
        scope.launch {
            runCatching { ScreenshotOcrImporter.recognizeAndParse(context, uri, selectedSource) }
                .onSuccess { (payload, parsed) ->
                    ocrPayload = payload
                    applyParsed(parsed, payload.croppedThumbUri)
                    if (parsed.rawText.isBlank()) ocrError = "未从截图中识别到有效文字，请更换清晰截图或手动补填"
                }
                .onFailure { ocrError = "识别失败：${it.message ?: "请更换截图重试"}" }
            isRecognizing = false
        }
    }

    val attemptImport = {
        val parsedAmountFen = if (amountText.isBlank()) 0L else parseYuanToFenOrNull(amountText)
        val parsedQty = quantityText.trim().toIntOrNull()
        val cleanNo = orderNumber.trim()
        val cleanTrack = trackingNo.trim()
        val cleanTitle = title.trim().ifBlank {
            when {
                carrier.isNotBlank() -> "${carrier.trim()}包裹"
                cleanNo.isNotBlank() -> "${platform.label}订单 $cleanNo"
                else -> ""
            }
        }
        when {
            cleanTitle.isBlank() -> formError = "请先上传截图或填写商品名称"
            parsedQty == null || parsedQty <= 0 -> formError = "请输入有效的商品数量"
            parsedAmountFen == null || parsedAmountFen < 0L -> formError = "请输入有效的金额格式"
            else -> {
                LinearHaptics.confirm(view)
                val thumbUri = if (useCroppedThumb) ocrPayload?.croppedThumbUri else null
                val draftEvents = draft?.events.orEmpty()
                val cleanEvent = latestEvent.trim()
                val finalEvents = when {
                    cleanEvent.isNotEmpty() && draftEvents.none { it.description == cleanEvent } -> listOf(ShipmentEvent(cleanEvent, occurredAt = Instant.now())) + draftEvents
                    else -> draftEvents
                }.sortedByDescending(ShipmentEvent::occurredAt)
                val pCode = pickupCode.trim().takeIf(String::isNotEmpty)
                val pStation = pickupStation.trim().takeIf(String::isNotEmpty)
                val cleanCarrier = carrier.trim().ifBlank { ExpressCarrierDetector.detect("", cleanTrack)?.displayName.orEmpty() }
                val shipment = if (cleanTrack.isNotEmpty() || cleanCarrier.isNotEmpty() || finalEvents.isNotEmpty() || pCode != null || pStation != null) {
                    Shipment(cleanCarrier.ifBlank { PLACEHOLDER_CARRIER }, cleanTrack, status.label, events = finalEvents, pickupCode = pCode, pickupStation = pStation)
                } else null
                val generatedId = when {
                    cleanNo.isNotEmpty() -> "ORDER-${platform.name}-$cleanNo"
                    cleanTrack.isNotEmpty() -> "ORDER-${platform.name}-TRACK-$cleanTrack"
                    else -> "ORDER-${platform.name}-SHOT-${UUID.randomUUID().toString().take(8)}"
                }
                onImportOrder(
                    Order(
                        id = generatedId, platform = platform, title = cleanTitle.take(80),
                        items = listOf(OrderItem(cleanTitle.take(80), variant.trim().takeIf(String::isNotEmpty), parsedQty, thumbUri)),
                        totalAmountFen = parsedAmountFen, status = status, createdAt = draft?.createdAt ?: Instant.now(),
                        shipment = shipment, isDemo = false, shippingAddress = shippingAddress.trim().takeIf(String::isNotEmpty),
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
            val canConfirm = !isRecognizing && (draft != null || title.isNotBlank())
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onDismiss) { Text("取消", color = colors.mutedInk, fontSize = 14.sp) }
                Text("截图导入订单", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                TextButton(enabled = canConfirm, onClick = attemptImport) {
                    Text("确认导入", color = if (canConfirm) colors.accentBright else colors.subtleInk, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("1. 选择对应软件（可不选，自动识别）", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    LinearFilterPill("自动识别", selectedSource == null, colors.accentBright, onClick = { reparseWith(null) })
                    ShoppingPlatform.entries.forEach { choice ->
                        val accent = platformColor(choice, colors.isDark)
                        LinearFilterPill(choice.label, selectedSource == choice, accent, onClick = { reparseWith(choice) }, leadingDotColor = accent)
                    }
                }
                GroupedSheetCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        AppleIconBadge(Icons.Filled.AddPhotoAlternate, colors.accentBright, size = 36.dp, iconSize = 18.dp, cornerRadius = 10.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(if (pickedUri == null) "2. 上传订单或物流截图" else "已选择截图，可更换重识", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text("端侧离线 OCR 自动识别平台、商品、金额、地址与运单号", color = colors.mutedInk, fontSize = 11.sp)
                        }
                        LinearButton(onClick = { imagePicker.launch("image/*") }, enabled = !isRecognizing) {
                            Text(if (pickedUri == null) "选择截图" else "重选", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (isRecognizing) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = colors.accentBright, trackColor = colors.divider)
                        Text("正在离线识别截图文字并填充信息…", color = colors.accentBright, fontSize = 12.sp)
                    }
                    draft?.let { d ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.accent.copy(alpha = 0.12f))
                                .border(1.dp, colors.accentBright.copy(alpha = 0.3f), RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(if (d.platformAutoDetected) Icons.Filled.AutoAwesome else Icons.Filled.CheckCircle, null, tint = colors.accentBright, modifier = Modifier.size(16.dp))
                            Text("${d.platformHint} · 自动填充 ${d.filledFieldCount} 项信息（可手动微调）", color = colors.ink, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    ocrPayload?.croppedThumbUri?.let { thumb ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ProductThumbnail(thumb, title.ifBlank { "截图商品图" }, platform, size = 46.dp)
                            Text("已从截图自动裁剪商品缩略图", color = colors.secondaryInk, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Checkbox(useCroppedThumb, { useCroppedThumb = it })
                        }
                    }
                    ocrError?.let { Text(it, color = colors.rose, fontSize = 12.sp) }
                }
                Text("3. 核对或微调识别结果", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DropdownSelectorButton("平台：${platform.label}", ShoppingPlatform.entries, ShoppingPlatform::label, { platform = it }, Modifier.weight(1f))
                    DropdownSelectorButton("状态：${status.label}", OrderStatus.entries, OrderStatus::label, { status = it }, Modifier.weight(1f))
                }
                LinearInputField(orderNumber, { orderNumber = it }, "订单号（留空自动生成）")
                LinearInputField(title, { title = it; formError = null }, "商品名称")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearInputField(variant, { variant = it }, "规格（可选）", Modifier.weight(1.4f))
                    LinearInputField(quantityText, { quantityText = it }, "数量", Modifier.weight(0.8f), keyboardType = KeyboardType.Number)
                }
                LinearInputField(amountText, { amountText = it }, "实付金额（元，纯物流截图可留空）", keyboardType = KeyboardType.Decimal)
                LinearInputField(shippingAddress, { shippingAddress = it }, "收货地址（可选）")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearInputField(
                        trackingNo,
                        { next -> trackingNo = next; if (carrier.isBlank()) ExpressCarrierDetector.detect(trackingNo = next)?.let { carrier = it.displayName } },
                        "运单号（可选）", Modifier.weight(1.2f),
                    )
                    LinearInputField(carrier, { carrier = it }, "快递公司", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LinearInputField(pickupCode, { pickupCode = it }, "取件码（可选）", Modifier.weight(1f))
                    LinearInputField(pickupStation, { pickupStation = it }, "驿站/柜（可选）", Modifier.weight(1f))
                }
                LinearInputField(latestEvent, { latestEvent = it }, "最新物流动态（可选）", singleLine = false, minLines = 2, maxLines = 3)
                formError?.let { Text(it, color = colors.rose, fontSize = 12.sp) }
            }
        }
    }
}
