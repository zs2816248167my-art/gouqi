package com.example.shoppinghub.ui.components

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.ui.theme.*
import dev.chrisbanes.haze.*
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val IntegerGroupingFormatter = DecimalFormat("#,##0", DecimalFormatSymbols(Locale.US))

/** 统一 Apple Liquid Glass 背景模糊修饰符：提供 hazeState 时叠加实时磨砂，否则回退 fallbackColor。 */
fun Modifier.liquidGlassSurface(
    hazeState: HazeState?, colors: LinearColors, shape: Shape = RectangleShape,
    fallbackColor: Color = colors.glassBg, blurRadius: Dp = 22.dp,
): Modifier {
    if (hazeState == null) return clip(shape).background(fallbackColor)
    val style = HazeDefaults.style(
        backgroundColor = colors.canvasBg,
        tint = HazeTint(colors.glassBg.copy(alpha = if (colors.isDark) 0.72f else 0.78f)),
        blurRadius = blurRadius,
        noiseFactor = 0.06f,
    )
    return clip(shape).hazeChild(state = hazeState, style = style)
}

/** 液态玻璃质感下拉刷新容器。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinearPullToRefreshBox(
    isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val pullState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = { LinearHaptics.confirm(view); onRefresh() },
        state = pullState,
        modifier = modifier,
        indicator = {
            val fraction = pullState.distanceFraction.coerceIn(0f, 1.35f)
            if (fraction > 0.02f || isRefreshing) {
                val scale = if (isRefreshing) 1f else (0.65f + 0.35f * fraction.coerceAtMost(1f))
                val alpha = if (isRefreshing) 1f else fraction.coerceIn(0f, 1f)
                val translateY = if (isRefreshing) 14.dp else (fraction.coerceAtMost(1.2f) * 26f - 10f).dp
                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter).padding(top = 6.dp)
                        .graphicsLayer { translationY = translateY.toPx(); scaleX = scale; scaleY = scale; this.alpha = alpha }
                        .shadow(10.dp, CircleShape, ambientColor = colors.accent.copy(alpha = 0.25f))
                        .clip(CircleShape).background(colors.glassBg)
                        .border(appleGlassBorder(colors, accentBorder = colors.accentBright.copy(alpha = 0.45f)), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isRefreshing) SpinningSyncIcon(true, colors.accentBright, 14.dp)
                    else Icon(Icons.Filled.Sync, null, tint = if (fraction >= 1f) colors.mint else colors.accentBright, modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = fraction * 220f })
                    Text(when { isRefreshing -> "正在同步…"; fraction >= 1f -> "松手立即刷新"; else -> "下拉同步订单" }, color = colors.ink, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        },
        content = content,
    )
}

/** 物理弹簧按压缩放修饰符。 */
fun Modifier.linearPressScale(interactionSource: MutableInteractionSource, pressedScale: Float = 0.975f, enabled: Boolean = true): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(if (enabled && pressed) pressedScale else 1f, LinearTokens.SpringBouncy, label = "pressScale")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** 轻柔交错入场容器。 */
@Composable
fun StaggeredReveal(index: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val delayMs = (index * 38L).coerceAtMost(220L)
        if (delayMs > 0L) delay(delayMs)
        progress.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = 360f))
    }
    Box(modifier.graphicsLayer { val v = progress.value; alpha = v.coerceIn(0f, 1f); translationY = (1f - v) * 14.dp.toPx() }) { content() }
}

/** Linear × Apple 融合玻璃卡片。 */
@Composable
fun LinearCard(
    modifier: Modifier = Modifier, shape: RoundedCornerShape = RoundedCornerShape(LinearTokens.CardRadius),
    backgroundColor: Color = LinearTheme.colors.surface, accentBorder: Color? = null,
    selected: Boolean = false, glowColor: Color? = null, hapticOnClick: Boolean = true,
    onClick: (() -> Unit)? = null, content: @Composable BoxScope.() -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val resolvedBg by animateColorAsState(
        targetValue = when {
            pressed && onClick != null -> colors.surfacePressed
            selected && accentBorder != null -> accentBorder.copy(alpha = if (colors.isDark) 0.11f else 0.08f)
            else -> backgroundColor
        },
        animationSpec = tween(160), label = "cardBg",
    )
    val resolvedAccent = when {
        selected && accentBorder != null -> accentBorder
        pressed && onClick != null -> colors.accentBright.copy(alpha = 0.65f)
        else -> accentBorder
    }
    val clickMod = if (onClick != null) {
        Modifier.linearPressScale(interactionSource, 0.98f).clickable(interactionSource, null, role = Role.Button) {
            if (hapticOnClick) LinearHaptics.tick(view); onClick()
        }
    } else Modifier
    Surface(modifier = modifier.then(clickMod), color = resolvedBg, border = appleGlassBorder(colors, resolvedAccent, if (selected) 1.25.dp else 1.dp), shape = shape) {
        Box(
            modifier = Modifier.fillMaxWidth().drawBehind {
                glowColor?.let { glow ->
                    val center = Offset(size.width * 0.85f, size.height * 0.15f)
                    val radius = size.maxDimension * 0.65f
                    drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = if (colors.isDark) 0.17f else 0.11f), Color.Transparent), center, radius), radius, center)
                }
            },
            content = content,
        )
    }
}

/** 共享 Sheet 顶部拖拽条。 */
@Composable
internal fun AppleSheetDragHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.width(38.dp).height(4.dp).clip(CircleShape).background(LinearTheme.colors.subtleInk.copy(alpha = 0.65f)))
    }
}

/** 共享 Apple Inset Grouped 卡片容器。 */
@Composable
internal fun GroupedSheetCard(modifier: Modifier = Modifier, spacing: Dp = 10.dp, content: @Composable ColumnScope.() -> Unit) {
    val colors = LinearTheme.colors
    Column(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.groupedRowBg)
            .border(appleGlassBorder(colors), RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

/** 共享紧凑表单输入框。 */
@Composable
internal fun LinearInputField(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true, readOnly: Boolean = false, singleLine: Boolean = true,
    minLines: Int = 1, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) }, enabled = enabled, readOnly = readOnly,
        singleLine = singleLine, minLines = minLines, maxLines = maxLines,
        colors = linearOutlinedFieldColors(), shape = RoundedCornerShape(12.dp),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType), modifier = modifier,
    )
}

/** 共享下拉选择按钮。 */
@Composable
internal fun <T> DropdownSelectorButton(
    text: String, items: List<T>, itemLabel: (T) -> String, onSelect: (T) -> Unit,
    modifier: Modifier = Modifier, fontSize: TextUnit = 12.sp,
) {
    val colors = LinearTheme.colors
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        LinearGhostButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
            Text(text, color = colors.ink, fontSize = fontSize, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }, containerColor = colors.surfaceElevated) {
            items.forEach { choice ->
                DropdownMenuItem(text = { Text(itemLabel(choice), color = colors.ink) }, onClick = { onSelect(choice); expanded = false })
            }
        }
    }
}

/** Apple 设置风格圆角微光彩色图标徽章。 */
@Composable
fun AppleIconBadge(icon: ImageVector, tint: Color, modifier: Modifier = Modifier, size: Dp = 28.dp, iconSize: Dp = 15.dp, cornerRadius: Dp = 8.dp) {
    val isDark = LinearTheme.colors.isDark
    val shape = RoundedCornerShape(cornerRadius)
    Box(
        modifier = modifier.size(size).clip(shape)
            .background(Brush.linearGradient(listOf(tint.copy(alpha = if (isDark) 0.22f else 0.16f), tint.copy(alpha = if (isDark) 0.12f else 0.08f))))
            .border(1.dp, tint.copy(alpha = 0.28f), shape),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize)) }
}

/** Apple Wallet 风格逐位数字滚轮内部行。 */
@Composable
private fun RollingNumericText(
    formattedText: String, numericValue: Long, color: Color, style: TextStyle,
    modifier: Modifier = Modifier, letterSpacing: TextUnit = TextUnit.Unspecified,
) {
    var previousValue by remember { mutableLongStateOf(numericValue) }
    val isIncreasing = remember(numericValue) { (numericValue >= previousValue).also { previousValue = numericValue } }
    val resolvedStyle = style.merge(TabularNumberStyle).let { if (letterSpacing != TextUnit.Unspecified) it.copy(letterSpacing = letterSpacing) else it }
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        val totalLen = formattedText.length
        for (i in formattedText.indices) {
            val ch = formattedText[i]
            val slotKey = totalLen - 1 - i
            key(slotKey) {
                if (ch.isDigit()) {
                    AnimatedContent(
                        targetState = ch,
                        transitionSpec = {
                            val dir = if (isIncreasing) 1 else -1
                            (slideInVertically(spring(0.82f, 420f)) { (it * 0.72f * dir).roundToInt() } + fadeIn(tween(170))) togetherWith
                                (slideOutVertically(tween(190, easing = FastOutSlowInEasing)) { (-it * 0.72f * dir).roundToInt() } + fadeOut(tween(130))) using SizeTransform(clip = true)
                        },
                        label = "digitSlot_$slotKey",
                    ) { d -> Text(d.toString(), color = color, style = resolvedStyle, maxLines = 1, softWrap = false) }
                } else Text(ch.toString(), color = color, style = resolvedStyle, maxLines = 1, softWrap = false)
            }
        }
    }
}

/** 金额逐位滚轮数字文本（保留连续无障碍语义）。 */
@Composable
fun AnimatedCurrencyText(
    amountFen: Long, modifier: Modifier = Modifier, prefix: String = "",
    color: Color = LinearTheme.colors.ink, style: TextStyle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold), maxLines: Int = 1,
) {
    val yuanText = remember(amountFen) { amountFen.toYuan() }
    val fullText = "$prefix$yuanText"
    Row(modifier.clearAndSetSemantics { text = AnnotatedString(fullText); contentDescription = fullText }, verticalAlignment = Alignment.CenterVertically) {
        if (prefix.isNotEmpty()) Text(prefix, color = color, style = style.merge(TabularNumberStyle), maxLines = maxLines, softWrap = false)
        RollingNumericText(yuanText, amountFen, color, style)
    }
}

/** Apple Wallet 风格大小字号分离逐位滚轮金额。 */
@Composable
fun AnimatedSplitCurrencyText(
    amountFen: Long, modifier: Modifier = Modifier, color: Color = Color.White,
    integerFontSize: TextUnit = 38.sp, fractionFontSize: TextUnit = 22.sp, fontWeight: FontWeight = FontWeight.Bold,
) {
    val sign = if (amountFen < 0) "-" else ""
    val absFen = abs(amountFen)
    val integerPart = remember(absFen) { IntegerGroupingFormatter.format(absFen / 100L) }
    val fractionPart = remember(absFen) { ".%02d".format(Locale.US, absFen % 100L) }
    val fullText = "$sign$integerPart$fractionPart"
    Row(modifier.clearAndSetSemantics { text = AnnotatedString(fullText); contentDescription = fullText }, verticalAlignment = Alignment.Bottom) {
        if (sign.isNotEmpty()) {
            Text(sign, color = color, fontSize = integerFontSize, fontWeight = fontWeight, letterSpacing = (-0.8).sp, style = TabularNumberStyle, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline())
        }
        RollingNumericText(integerPart, amountFen / 100L, color, TextStyle(fontSize = integerFontSize, fontWeight = fontWeight), Modifier.alignByBaseline(), (-0.8).sp)
        RollingNumericText(fractionPart, amountFen, color.copy(alpha = 0.72f), TextStyle(fontSize = fractionFontSize, fontWeight = FontWeight.SemiBold), Modifier.alignByBaseline(), (-0.2).sp)
    }
}

/** 整数逐位滚轮计数文本。 */
@Composable
fun AnimatedCountText(
    count: Int, modifier: Modifier = Modifier, suffix: String = "",
    color: Color = LinearTheme.colors.ink, style: TextStyle = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold), maxLines: Int = 1,
) {
    val countText = count.toString()
    val fullText = "$countText$suffix"
    Row(modifier.clearAndSetSemantics { text = AnnotatedString(fullText); contentDescription = fullText }, verticalAlignment = Alignment.CenterVertically) {
        RollingNumericText(countText, count.toLong(), color, style)
        if (suffix.isNotEmpty()) Text(suffix, color = color, style = style.merge(TabularNumberStyle), maxLines = maxLines, softWrap = false)
    }
}

/** 呼吸脉冲状态圆点。 */
@Composable
fun LivePulseDot(color: Color, active: Boolean = true, size: Dp = 7.dp, modifier: Modifier = Modifier) {
    if (!active) { Box(modifier.size(size).clip(CircleShape).background(color)); return }
    val transition = rememberInfiniteTransition(label = "pulseDot")
    val spec = infiniteRepeatable<Float>(tween(1600, easing = FastOutSlowInEasing), RepeatMode.Restart)
    val ringScale by transition.animateFloat(1f, 2.35f, spec, label = "pulseScale")
    val ringAlpha by transition.animateFloat(0.55f, 0f, spec, label = "pulseAlpha")
    Box(modifier.size(size * 2.2f), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size).graphicsLayer { scaleX = ringScale; scaleY = ringScale; alpha = ringAlpha }.clip(CircleShape).background(color))
        Box(Modifier.size(size).clip(CircleShape).background(color))
    }
}

/** 同步状态旋转图标。 */
@Composable
fun SpinningSyncIcon(isSpinning: Boolean, tint: Color, size: Dp = 15.dp, modifier: Modifier = Modifier) {
    val angle = if (isSpinning) {
        rememberInfiniteTransition(label = "syncSpin").animateFloat(0f, 360f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "syncAngle").value
    } else 0f
    Icon(Icons.Filled.Sync, contentDescription = null, tint = tint, modifier = modifier.size(size).graphicsLayer { rotationZ = angle })
}

/** 灵动岛式自适应弹性状态胶囊。 */
@Composable
fun DynamicStatusPill(text: String, dotColor: Color, isActive: Boolean, isSyncing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val borderColor by animateColorAsState(if (isSyncing || isActive) dotColor.copy(alpha = 0.34f) else colors.border, tween(220), label = "pillBorder")
    Row(
        modifier = modifier
            .linearPressScale(source, 0.96f)
            .animateContentSize(spring(0.72f, 420f))
            .clip(CircleShape).background(colors.glassBg).border(1.dp, borderColor, CircleShape)
            .clickable(source, null) { LinearHaptics.tick(view); onClick() }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isSyncing) SpinningSyncIcon(true, dotColor, 12.dp) else LivePulseDot(dotColor, isActive, 6.dp)
        Text(text, color = colors.secondaryInk, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Apple 风格带实体液态玻璃滑块的分段控制器。 */
@Composable
fun <T> AppleSegmentedControl(
    items: List<T>, selectedItem: T, labelProvider: (T) -> String, onSelect: (T) -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    if (items.isEmpty()) return
    val colors = LinearTheme.colors
    val view = LocalView.current
    val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(colors.surfaceSubtle)
            .border(1.dp, colors.border, RoundedCornerShape(12.dp)).padding(3.dp),
    ) {
        val segmentWidth = maxWidth / items.size
        val indicatorOffset by animateDpAsState(segmentWidth * selectedIndex, spring(0.74f, 430f), label = "segmentIndicator")
        Box(
            Modifier.offset(x = indicatorOffset).width(segmentWidth).height(32.dp).clip(RoundedCornerShape(9.dp))
                .background(if (enabled) colors.surfaceElevated else colors.surfaceElevated.copy(alpha = 0.5f))
                .border(1.dp, Brush.verticalGradient(listOf(colors.glassHighlight, colors.border)), RoundedCornerShape(9.dp)),
        )
        Row(Modifier.fillMaxWidth()) {
            items.forEach { item ->
                val isSelected = item == selectedItem
                val source = remember(item) { MutableInteractionSource() }
                val textColor by animateColorAsState(when { !enabled -> colors.subtleInk; isSelected -> colors.ink; else -> colors.mutedInk }, tween(150), label = "segText")
                Box(
                    modifier = Modifier.weight(1f).height(32.dp).linearPressScale(source, 0.96f, enabled)
                        .clickable(source, null, enabled = enabled) { if (!isSelected) { LinearHaptics.tick(view); onSelect(item) } },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(labelProvider(item), color = textColor, fontSize = 11.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Linear 标志性几何状态微图标。 */
@Composable
fun LinearStatusIcon(status: OrderStatus, color: Color, size: Dp = 13.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val sw = (this.size.minDimension * 0.14f).coerceAtLeast(1.4.dp.toPx())
        val r = (this.size.minDimension - sw) / 2f
        val c = Offset(this.size.width / 2f, this.size.height / 2f)
        val stroke = Stroke(sw)
        val roundStroke = Stroke(sw, cap = StrokeCap.Round)
        when (status) {
            OrderStatus.TO_PAY -> drawCircle(color, r, c, style = Stroke(sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 2.2f, sw * 1.8f))))
            OrderStatus.TO_SHIP -> {
                drawCircle(color.copy(alpha = 0.35f), r, c, style = stroke)
                drawArc(color, -90f, 180f, true, Offset(c.x - r * 0.68f, c.y - r * 0.68f), Size(r * 1.36f, r * 1.36f))
            }
            OrderStatus.SHIPPING -> {
                drawCircle(color.copy(alpha = 0.28f), r, c, style = stroke)
                drawArc(color, -90f, 240f, false, style = roundStroke)
                drawCircle(color, r * 0.34f, c)
            }
            OrderStatus.PENDING_PICKUP -> {
                drawCircle(color, r, c, style = stroke)
                drawLine(color, c, Offset(c.x, c.y - r * 0.55f), sw, StrokeCap.Round)
                drawLine(color, c, Offset(c.x + r * 0.40f, c.y), sw, StrokeCap.Round)
            }
            OrderStatus.DELIVERED -> {
                drawCircle(color, r, c)
                val check = Path().apply { moveTo(c.x - r * 0.42f, c.y + r * 0.02f); lineTo(c.x - r * 0.10f, c.y + r * 0.36f); lineTo(c.x + r * 0.45f, c.y - r * 0.30f) }
                drawPath(check, Color.White, style = Stroke(sw * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            OrderStatus.AFTER_SALE -> {
                drawCircle(color, r, c, style = stroke)
                drawLine(color, Offset(c.x, c.y - r * 0.42f), Offset(c.x, c.y + r * 0.08f), sw, StrokeCap.Round)
                drawCircle(color, sw * 0.6f, Offset(c.x, c.y + r * 0.40f))
            }
            OrderStatus.REFUNDED -> {
                drawArc(color, -60f, 260f, false, style = roundStroke)
                drawCircle(color.copy(alpha = 0.7f), r * 0.3f, c)
            }
            OrderStatus.CANCELED -> {
                drawCircle(color.copy(alpha = 0.65f), r, c, style = stroke)
                val d = r * 0.45f
                drawLine(color, Offset(c.x - d, c.y - d), Offset(c.x + d, c.y + d), sw, StrokeCap.Round)
            }
        }
    }
}

/** 全圆角胶囊即刻对勾复制按钮。 */
@Composable
fun CopyActionButton(onCopy: () -> Unit, modifier: Modifier = Modifier, label: String = "复制", copiedLabel: String = "已复制") {
    val colors = LinearTheme.colors
    val view = LocalView.current
    var copied by remember { mutableStateOf(false) }
    val source = remember { MutableInteractionSource() }
    LaunchedEffect(copied) { if (copied) { delay(1200); copied = false } }
    val bgColor by animateColorAsState(if (copied) colors.mint.copy(alpha = 0.18f) else colors.accent.copy(alpha = 0.14f), tween(180), label = "copyBg")
    val tint by animateColorAsState(if (copied) colors.mint else colors.accentBright, tween(180), label = "copyTint")
    Row(
        modifier = modifier.linearPressScale(source, 0.93f).clip(CircleShape).background(bgColor).border(1.dp, tint.copy(alpha = 0.30f), CircleShape)
            .clickable(source, null) { LinearHaptics.confirm(view); copied = true; onCopy() }.padding(horizontal = 9.dp, vertical = 4.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedContent(
            targetState = copied,
            transitionSpec = { (scaleIn(initialScale = 0.72f, animationSpec = LinearTokens.SpringBouncy) + fadeIn(tween(140))) togetherWith (scaleOut(targetScale = 0.72f) + fadeOut(tween(100))) },
            label = "copyContent",
        ) { isCopied ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(if (isCopied) Icons.Filled.Check else Icons.Filled.ContentCopy, contentDescription = label, tint = tint, modifier = Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (isCopied) copiedLabel else label, color = tint, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

/** 全圆角胶囊筛选芯片。 */
@Composable
fun LinearFilterPill(
    label: String, selected: Boolean, accentColor: Color, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, leadingDotColor: Color? = null, leadingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val bg by animateColorAsState(when { !enabled -> colors.surfaceSubtle.copy(alpha = 0.5f); selected -> accentColor.copy(alpha = if (colors.isDark) 0.18f else 0.12f); else -> colors.surfaceElevated }, tween(160), label = "pillBg")
    val border by animateColorAsState(when { !enabled -> colors.border.copy(alpha = 0.5f); selected -> accentColor.copy(alpha = 0.65f); else -> colors.border }, tween(160), label = "pillBorder")
    val textCol by animateColorAsState(when { !enabled -> colors.subtleInk; selected -> if (colors.isDark) colors.ink else accentColor; else -> colors.secondaryInk }, tween(160), label = "pillText")
    Row(
        modifier = modifier.linearPressScale(source, 0.94f, enabled).clip(CircleShape).background(bg).border(1.dp, border, CircleShape)
            .clickable(source, null, enabled = enabled) { LinearHaptics.tick(view); onClick() }.padding(horizontal = 11.dp, vertical = 6.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leadingContent != null) leadingContent()
        else if (leadingDotColor != null) Box(Modifier.size(6.dp).clip(CircleShape).background(leadingDotColor))
        Text(label, color = textCol, fontSize = 12.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

/** Linear × Apple 主操作按钮。 */
@Composable
fun LinearButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, accent: Color = LinearTheme.colors.accent, content: @Composable RowScope.() -> Unit) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(LinearTokens.ButtonRadius)
    val bg = Brush.verticalGradient(if (enabled) listOf(accent.copy(alpha = 0.96f), accent) else listOf(colors.surfaceElevated, colors.surfaceElevated))
    Row(
        modifier = modifier.linearPressScale(source, 0.97f, enabled).clip(shape).background(bg)
            .border(1.dp, if (enabled) Color.White.copy(alpha = 0.25f) else colors.border, shape)
            .clickable(source, null, enabled = enabled) { LinearHaptics.impact(view); onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, content = content,
    )
}

/** Linear × Apple 次级线框按钮。 */
@Composable
fun LinearGhostButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, accentBorder: Color? = null, content: @Composable RowScope.() -> Unit) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val shape = RoundedCornerShape(LinearTokens.ButtonRadius)
    val bg by animateColorAsState(when { !enabled -> colors.surfaceSubtle.copy(alpha = 0.5f); pressed -> colors.surfacePressed; else -> colors.surfaceElevated }, tween(150), label = "ghostBg")
    Row(
        modifier = modifier.linearPressScale(source, 0.97f, enabled).clip(shape).background(bg)
            .border(appleGlassBorder(colors, accentBorder = accentBorder?.takeIf { enabled }), shape)
            .clickable(source, null, enabled = enabled) { LinearHaptics.tick(view); onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, content = content,
    )
}

data class LinearNavTabSpec(val label: String, val icon: ImageVector, val badgeCount: Int = 0)

/** Apple Liquid Glass 悬浮胶囊底栏：支持 Haze 实时背景模糊与按住横向拖拽跟手切换 Tab。 */
@Composable
fun FloatingGlassBottomBar(
    tabs: List<LinearNavTabSpec>, selectedIndex: Int, onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier, hazeState: HazeState? = null,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val density = LocalDensity.current
    val dockShape = RoundedCornerShape(30.dp)
    val currentIdx by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)

    Box(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp, vertical = 12.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier = Modifier.fillMaxWidth()
                .shadow(if (colors.isDark) 20.dp else 14.dp, dockShape, ambientColor = Color.Black.copy(alpha = if (colors.isDark) 0.55f else 0.16f), spotColor = Color.Black.copy(alpha = if (colors.isDark) 0.55f else 0.16f))
                .liquidGlassSurface(hazeState, colors, dockShape, colors.glassBg),
            color = Color.Transparent, border = appleGlassBorder(colors), shape = dockShape,
        ) {
            BoxWithConstraints(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 6.dp, vertical = 5.dp)) {
                val tabWidth = maxWidth / tabs.size.coerceAtLeast(1)
                val tabWidthPx = with(density) { tabWidth.toPx() }.coerceAtLeast(1f)
                val maxOffsetPx = (tabWidthPx * (tabs.size - 1).coerceAtLeast(0)).coerceAtLeast(0f)
                var dragOffsetPx by remember { mutableStateOf<Float?>(null) }
                val animatedPx by animateFloatAsState(
                    targetValue = dragOffsetPx ?: (tabWidthPx * selectedIndex),
                    animationSpec = if (dragOffsetPx != null) spring(0.92f, 1200f) else spring(0.72f, 390f),
                    label = "glassDockIndicatorPx",
                )
                Box(
                    Modifier.offset { IntOffset(animatedPx.roundToInt(), 0) }.width(tabWidth).fillMaxHeight().clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(colors.accentBright.copy(alpha = if (colors.isDark) 0.26f else 0.18f), colors.accent.copy(alpha = if (colors.isDark) 0.15f else 0.10f))))
                        .border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = if (colors.isDark) 0.28f else 0.58f), colors.accentBright.copy(alpha = 0.26f))), CircleShape),
                )
                fun selectAt(px: Float) {
                    val hovered = ((px + tabWidthPx / 2f) / tabWidthPx).toInt().coerceIn(0, tabs.lastIndex)
                    if (hovered != currentIdx) { LinearHaptics.tick(view); currentOnSelect(hovered) }
                }
                Row(
                    Modifier.fillMaxSize().pointerInput(tabs.size, tabWidthPx) {
                        if (tabs.size <= 1) return@pointerInput
                        detectHorizontalDragGestures(
                            onDragStart = { start -> val p = (start.x - tabWidthPx / 2f).coerceIn(0f, maxOffsetPx); dragOffsetPx = p; selectAt(p) },
                            onHorizontalDrag = { change, drag ->
                                change.consume()
                                val next = ((dragOffsetPx ?: (tabWidthPx * currentIdx)) + drag).coerceIn(0f, maxOffsetPx)
                                dragOffsetPx = next; selectAt(next)
                            },
                            onDragEnd = { dragOffsetPx = null },
                            onDragCancel = { dragOffsetPx = null },
                        )
                    },
                ) {
                    tabs.forEachIndexed { index, spec ->
                        val isSelected = index == selectedIndex
                        val source = remember { MutableInteractionSource() }
                        val itemColor by animateColorAsState(if (isSelected) colors.accentBright else colors.mutedInk, tween(180), label = "dockItemColor")
                        val iconScale by animateFloatAsState(if (isSelected) 1.09f else 1f, LinearTokens.SpringBouncy, label = "dockIconScale")
                        Column(
                            modifier = Modifier.weight(1f).fillMaxHeight().linearPressScale(source, 0.93f)
                                .clickable(source, null) { if (!isSelected) { LinearHaptics.tick(view); onSelect(index) } },
                            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                        ) {
                            LinearNavIcon(spec, itemColor, iconScale)
                            Spacer(Modifier.height(1.dp))
                            Text(spec.label, color = if (isSelected) colors.ink else colors.mutedInk, fontSize = 10.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** 宽屏模式玻璃侧边导航栏。 */
@Composable
fun LinearSideNavRail(tabs: List<LinearNavTabSpec>, selectedIndex: Int, onSelect: (Int) -> Unit, onAddClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    Row(modifier.fillMaxHeight().background(colors.chromeBg)) {
        Column(
            modifier = Modifier.width(78.dp).fillMaxHeight().windowInsetsPadding(WindowInsets.statusBars).windowInsetsPadding(WindowInsets.navigationBars).padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LinearButton(onClick = onAddClick, modifier = Modifier.size(46.dp)) { Icon(Icons.Filled.Add, "新增订单", tint = Color.White, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.height(6.dp))
            tabs.forEachIndexed { index, spec ->
                val isSelected = index == selectedIndex
                val source = remember { MutableInteractionSource() }
                val bg by animateColorAsState(if (isSelected) colors.accent.copy(alpha = 0.16f) else Color.Transparent, tween(160), label = "railBg")
                val itemColor by animateColorAsState(if (isSelected) colors.accentBright else colors.mutedInk, tween(160), label = "railTint")
                Box(
                    modifier = Modifier.fillMaxWidth().linearPressScale(source, 0.94f).clip(RoundedCornerShape(14.dp)).background(bg)
                        .border(1.dp, if (isSelected) colors.accentBright.copy(alpha = 0.30f) else Color.Transparent, RoundedCornerShape(14.dp))
                        .clickable(source, null) { if (!isSelected) { LinearHaptics.tick(view); onSelect(index) } }.padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) Box(Modifier.align(Alignment.CenterStart).width(2.5.dp).height(18.dp).clip(CircleShape).background(colors.accentBright))
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LinearNavIcon(spec, itemColor, if (isSelected) 1.06f else 1f)
                        Spacer(Modifier.height(3.dp))
                        Text(spec.label, color = if (isSelected) colors.ink else colors.mutedInk, fontSize = 10.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium)
                    }
                }
            }
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(colors.border))
    }
}

@Composable
private fun LinearNavIcon(spec: LinearNavTabSpec, tint: Color, iconScale: Float) {
    val colors = LinearTheme.colors
    Box(contentAlignment = Alignment.TopEnd) {
        Icon(spec.icon, spec.label, tint = tint, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp).size(20.dp).graphicsLayer { scaleX = iconScale; scaleY = iconScale })
        if (spec.badgeCount > 0) {
            AnimatedContent(
                targetState = spec.badgeCount,
                transitionSpec = { (slideInVertically { -it / 2 } + fadeIn(tween(160))) togetherWith (slideOutVertically { it / 2 } + fadeOut(tween(120))) },
                label = "navBadge",
            ) { count ->
                Box(Modifier.clip(CircleShape).background(colors.amber).border(1.dp, colors.chromeBg, CircleShape).padding(horizontal = 4.5.dp, vertical = 0.5.dp), contentAlignment = Alignment.Center) {
                    Text(if (count > 99) "99+" else "$count", color = Color(0xFF0A0B0D), fontSize = 9.sp, fontWeight = FontWeight.Bold, style = TabularNumberStyle)
                }
            }
        }
    }
}
