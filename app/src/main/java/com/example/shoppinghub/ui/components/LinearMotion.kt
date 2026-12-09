package com.example.shoppinghub.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.toYuan
import com.example.shoppinghub.ui.theme.LinearColors
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.LinearTokens
import com.example.shoppinghub.ui.theme.TabularNumberStyle
import com.example.shoppinghub.ui.theme.appleGlassBorder
import dev.chrisbanes.haze.HazeDefaults
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.delay
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val IntegerGroupingFormatter = DecimalFormat("#,##0", DecimalFormatSymbols(Locale.US))

/**
 * 统一 Apple Liquid Glass 背景模糊修饰符：
 * 当提供 [hazeState] 时叠加 Haze 实时背景磨砂与玻璃质感；独立预览或无源时平滑回退为 [fallbackColor]。
 */
fun Modifier.liquidGlassSurface(
    hazeState: HazeState?,
    colors: LinearColors,
    shape: Shape = RectangleShape,
    fallbackColor: Color = colors.glassBg,
    blurRadius: Dp = 22.dp,
): Modifier {
    if (hazeState == null) {
        return this
            .clip(shape)
            .background(fallbackColor)
    }
    val tintColor = colors.glassBg.copy(alpha = if (colors.isDark) 0.72f else 0.78f)
    val style = HazeDefaults.style(
        backgroundColor = colors.canvasBg,
        tint = HazeTint(tintColor),
        blurRadius = blurRadius,
        noiseFactor = 0.06f,
    )
    return this
        .clip(shape)
        .hazeChild(
            state = hazeState,
            style = style,
        )
}

/**
 * 液态玻璃质感下拉刷新容器：顶部拉出胶囊流光同步环，触发刷新时联动触觉反馈。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinearPullToRefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val pullState = rememberPullToRefreshState()

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            LinearHaptics.confirm(view)
            onRefresh()
        },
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
                        .align(Alignment.TopCenter)
                        .padding(top = 6.dp)
                        .graphicsLayer {
                            translationY = translateY.toPx()
                            scaleX = scale
                            scaleY = scale
                            this.alpha = alpha
                        }
                        .shadow(10.dp, CircleShape, ambientColor = colors.accent.copy(alpha = 0.25f))
                        .clip(CircleShape)
                        .background(colors.glassBg)
                        .border(appleGlassBorder(colors, accentBorder = colors.accentBright.copy(alpha = 0.45f)), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isRefreshing) {
                        SpinningSyncIcon(isSpinning = true, tint = colors.accentBright, size = 14.dp)
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Sync,
                            contentDescription = null,
                            tint = if (fraction >= 1f) colors.mint else colors.accentBright,
                            modifier = Modifier
                                .size(14.dp)
                                .graphicsLayer { rotationZ = fraction * 220f },
                        )
                    }
                    Text(
                        text = when {
                            isRefreshing -> "正在同步…"
                            fraction >= 1f -> "松手立即刷新"
                            else -> "下拉同步订单"
                        },
                        color = colors.ink,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        },
        content = content,
    )
}

/**
 * 物理弹簧按压缩放修饰符：按下时微缩并顺滑回弹。
 */
fun Modifier.linearPressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.975f,
    enabled: Boolean = true,
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (enabled && pressed) pressedScale else 1f,
        animationSpec = LinearTokens.SpringBouncy,
        label = "pressScale",
    )
    this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * 轻柔交错入场容器：用于首页看板模块，首次挂载时按序号轻盈上浮淡入。
 */
@Composable
fun StaggeredReveal(
    index: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val delayMs = (index * 38L).coerceAtMost(220L)
        if (delayMs > 0L) delay(delayMs)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
        )
    }
    Box(
        modifier = modifier.graphicsLayer {
            val v = progress.value
            alpha = v.coerceIn(0f, 1f)
            translationY = (1f - v) * 14.dp.toPx()
        },
    ) {
        content()
    }
}

/**
 * Linear × Apple 融合玻璃卡片：斜向镜面高光描边、温润超椭圆圆角、可选选中光晕与触觉回弹。
 */
@Composable
fun LinearCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(LinearTokens.CardRadius),
    backgroundColor: Color = LinearTheme.colors.surface,
    accentBorder: Color? = null,
    selected: Boolean = false,
    glowColor: Color? = null,
    hapticOnClick: Boolean = true,
    onClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit,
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
        animationSpec = tween(160),
        label = "cardBg",
    )
    val resolvedAccentBorder = when {
        selected && accentBorder != null -> accentBorder
        pressed && onClick != null -> colors.accentBright.copy(alpha = 0.65f)
        else -> accentBorder
    }
    val border = appleGlassBorder(
        colors = colors,
        accentBorder = resolvedAccentBorder,
        width = if (selected) 1.25.dp else 1.dp,
    )

    val clickModifier = if (onClick != null) {
        Modifier
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.98f)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    if (hapticOnClick) LinearHaptics.tick(view)
                    onClick()
                },
            )
    } else {
        Modifier
    }

    Surface(
        modifier = modifier.then(clickModifier),
        color = resolvedBg,
        border = border,
        shape = shape,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val glow = glowColor
                    if (glow != null) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(glow.copy(alpha = if (colors.isDark) 0.17f else 0.11f), Color.Transparent),
                                center = Offset(size.width * 0.85f, size.height * 0.15f),
                                radius = size.maxDimension * 0.65f,
                            ),
                            center = Offset(size.width * 0.85f, size.height * 0.15f),
                            radius = size.maxDimension * 0.65f,
                        )
                    }
                },
            content = content,
        )
    }
}

/**
 * Apple 设置风格圆角微光彩色图标徽章。
 */
@Composable
fun AppleIconBadge(
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    iconSize: Dp = 15.dp,
    cornerRadius: Dp = 8.dp,
) {
    val colors = LinearTheme.colors
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    listOf(
                        tint.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                        tint.copy(alpha = if (colors.isDark) 0.12f else 0.08f),
                    ),
                ),
            )
            .border(1.dp, tint.copy(alpha = 0.28f), RoundedCornerShape(cornerRadius)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/**
 * Apple Wallet 风格逐位数字滚轮内部行：按从右向左槽位对齐，仅对变化数位执行方向感知垂直滚动。
 */
@Composable
private fun RollingNumericText(
    formattedText: String,
    numericValue: Long,
    color: Color,
    style: TextStyle,
    modifier: Modifier = Modifier,
    letterSpacing: TextUnit = TextUnit.Unspecified,
) {
    var previousValue by remember { mutableLongStateOf(numericValue) }
    val isIncreasing = remember(numericValue) {
        val inc = numericValue >= previousValue
        previousValue = numericValue
        inc
    }
    val resolvedStyle = style.merge(TabularNumberStyle).let { merged ->
        if (letterSpacing != TextUnit.Unspecified) merged.copy(letterSpacing = letterSpacing) else merged
    }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val totalLen = formattedText.length
        for (i in formattedText.indices) {
            val ch = formattedText[i]
            val slotKey = totalLen - 1 - i
            key(slotKey) {
                if (ch.isDigit()) {
                    AnimatedContent(
                        targetState = ch,
                        transitionSpec = {
                            val enterOffset: (Int) -> Int = { h ->
                                if (isIncreasing) (h * 0.72f).roundToInt() else -(h * 0.72f).roundToInt()
                            }
                            val exitOffset: (Int) -> Int = { h ->
                                if (isIncreasing) -(h * 0.72f).roundToInt() else (h * 0.72f).roundToInt()
                            }
                            (slideInVertically(
                                animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                                initialOffsetY = enterOffset,
                            ) + fadeIn(tween(170))) togetherWith (slideOutVertically(
                                animationSpec = tween(durationMillis = 190, easing = FastOutSlowInEasing),
                                targetOffsetY = exitOffset,
                            ) + fadeOut(tween(130))) using SizeTransform(clip = true)
                        },
                        label = "digitSlot_$slotKey",
                    ) { targetDigit ->
                        Text(
                            text = targetDigit.toString(),
                            color = color,
                            style = resolvedStyle,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                } else {
                    Text(
                        text = ch.toString(),
                        color = color,
                        style = resolvedStyle,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

/**
 * 金额逐位滚轮数字文本，使用等宽数字排版并保持最终分值精度无误差。
 */
@Composable
fun AnimatedCurrencyText(
    amountFen: Long,
    modifier: Modifier = Modifier,
    prefix: String = "",
    color: Color = LinearTheme.colors.ink,
    style: TextStyle = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold),
    maxLines: Int = 1,
) {
    val yuanText = remember(amountFen) { amountFen.toYuan() }
    val fullText = "$prefix$yuanText"
    Row(
        modifier = modifier.clearAndSetSemantics {
            text = AnnotatedString(fullText)
            contentDescription = fullText
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (prefix.isNotEmpty()) {
            Text(
                text = prefix,
                color = color,
                style = style.merge(TabularNumberStyle),
                maxLines = maxLines,
                softWrap = false,
            )
        }
        RollingNumericText(
            formattedText = yuanText,
            numericValue = amountFen,
            color = color,
            style = style,
        )
    }
}

/**
 * Apple Wallet 风格大小字号分离逐位滚轮金额：整数千分位大字号紧字距 + 小数部分精致微缩半透明。
 */
@Composable
fun AnimatedSplitCurrencyText(
    amountFen: Long,
    modifier: Modifier = Modifier,
    color: Color = Color.White,
    integerFontSize: TextUnit = 38.sp,
    fractionFontSize: TextUnit = 22.sp,
    fontWeight: FontWeight = FontWeight.Bold,
) {
    val sign = if (amountFen < 0) "-" else ""
    val absFen = abs(amountFen)
    val integerPart = remember(absFen) { IntegerGroupingFormatter.format(absFen / 100L) }
    val fractionPart = remember(absFen) { ".%02d".format(Locale.US, absFen % 100L) }
    val fullText = "$sign$integerPart$fractionPart"

    Row(
        modifier = modifier.clearAndSetSemantics {
            text = AnnotatedString(fullText)
            contentDescription = fullText
        },
        verticalAlignment = Alignment.Bottom,
    ) {
        if (sign.isNotEmpty()) {
            Text(
                text = sign,
                color = color,
                fontSize = integerFontSize,
                fontWeight = fontWeight,
                letterSpacing = (-0.8).sp,
                style = TabularNumberStyle,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.alignByBaseline(),
            )
        }
        RollingNumericText(
            formattedText = integerPart,
            numericValue = amountFen / 100L,
            color = color,
            style = TextStyle(fontSize = integerFontSize, fontWeight = fontWeight),
            letterSpacing = (-0.8).sp,
            modifier = Modifier.alignByBaseline(),
        )
        RollingNumericText(
            formattedText = fractionPart,
            numericValue = amountFen,
            color = color.copy(alpha = 0.72f),
            style = TextStyle(fontSize = fractionFontSize, fontWeight = FontWeight.SemiBold),
            letterSpacing = (-0.2).sp,
            modifier = Modifier.alignByBaseline(),
        )
    }
}

/**
 * 整数逐位滚轮计数文本。
 */
@Composable
fun AnimatedCountText(
    count: Int,
    modifier: Modifier = Modifier,
    suffix: String = "",
    color: Color = LinearTheme.colors.ink,
    style: TextStyle = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold),
    maxLines: Int = 1,
) {
    val countText = count.toString()
    val fullText = "$countText$suffix"
    Row(
        modifier = modifier.clearAndSetSemantics {
            text = AnnotatedString(fullText)
            contentDescription = fullText
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RollingNumericText(
            formattedText = countText,
            numericValue = count.toLong(),
            color = color,
            style = style,
        )
        if (suffix.isNotEmpty()) {
            Text(
                text = suffix,
                color = color,
                style = style.merge(TabularNumberStyle),
                maxLines = maxLines,
                softWrap = false,
            )
        }
    }
}

/**
 * 呼吸脉冲状态圆点：active 为 true 时向外扩散柔和脉冲波纹。
 */
@Composable
fun LivePulseDot(
    color: Color,
    active: Boolean = true,
    size: Dp = 7.dp,
    modifier: Modifier = Modifier,
) {
    if (!active) {
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(color),
        )
        return
    }
    val transition = rememberInfiniteTransition(label = "pulseDot")
    val ringScale by transition.animateFloat(
        initialValue = 1f,
        targetValue = 2.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseScale",
    )
    val ringAlpha by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pulseAlpha",
    )
    Box(
        modifier = modifier.size(size * 2.2f),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = ringScale
                    scaleY = ringScale
                    alpha = ringAlpha
                }
                .clip(CircleShape)
                .background(color),
        )
        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(color),
        )
    }
}

/**
 * 同步状态旋转图标：isSpinning 为 true 时平滑连续旋转。
 */
@Composable
fun SpinningSyncIcon(
    isSpinning: Boolean,
    tint: Color,
    size: Dp = 15.dp,
    modifier: Modifier = Modifier,
) {
    val angle = if (isSpinning) {
        val transition = rememberInfiniteTransition(label = "syncSpin")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "syncAngle",
        )
        value
    } else {
        0f
    }
    Icon(
        imageVector = Icons.Filled.Sync,
        contentDescription = null,
        tint = tint,
        modifier = modifier
            .size(size)
            .graphicsLayer { rotationZ = angle },
    )
}

/**
 * 灵动岛式自适应弹性状态胶囊：随状态文案自适应形变，同步或提醒时伴随脉冲/微光描边。
 */
@Composable
fun DynamicStatusPill(
    text: String,
    dotColor: Color,
    isActive: Boolean,
    isSyncing: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val borderColor by animateColorAsState(
        targetValue = if (isSyncing || isActive) dotColor.copy(alpha = 0.34f) else colors.border,
        animationSpec = tween(220),
        label = "pillBorder",
    )

    Row(
        modifier = modifier
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.96f)
            .animateContentSize(
                animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
            )
            .clip(CircleShape)
            .background(colors.glassBg)
            .border(1.dp, borderColor, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = {
                    LinearHaptics.tick(view)
                    onClick()
                },
            )
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isSyncing) {
            SpinningSyncIcon(isSpinning = true, tint = dotColor, size = 12.dp)
        } else {
            LivePulseDot(color = dotColor, active = isActive, size = 6.dp)
        }
        Text(
            text = text,
            color = colors.secondaryInk,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Apple 风格带实体液态玻璃滑块的分段控制器（Segmented Control）。
 */
@Composable
fun <T> AppleSegmentedControl(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (items.isEmpty()) return
    val colors = LinearTheme.colors
    val view = LocalView.current
    val selectedIndex = items.indexOf(selectedItem).coerceAtLeast(0)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceSubtle)
            .border(1.dp, colors.border, RoundedCornerShape(12.dp))
            .padding(3.dp),
    ) {
        val segmentWidth = maxWidth / items.size
        val indicatorOffset by animateDpAsState(
            targetValue = segmentWidth * selectedIndex,
            animationSpec = spring(dampingRatio = 0.74f, stiffness = 430f),
            label = "segmentIndicator",
        )

        Box(
            modifier = Modifier
                .offset(x = indicatorOffset)
                .width(segmentWidth)
                .height(32.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(if (enabled) colors.surfaceElevated else colors.surfaceElevated.copy(alpha = 0.5f))
                .border(
                    width = 1.dp,
                    brush = Brush.verticalGradient(
                        listOf(colors.glassHighlight, colors.border),
                    ),
                    shape = RoundedCornerShape(9.dp),
                ),
        )

        Row(modifier = Modifier.fillMaxWidth()) {
            items.forEach { item ->
                val isSelected = item == selectedItem
                val interactionSource = remember(item) { MutableInteractionSource() }
                val textColor by animateColorAsState(
                    targetValue = when {
                        !enabled -> colors.subtleInk
                        isSelected -> colors.ink
                        else -> colors.mutedInk
                    },
                    animationSpec = tween(150),
                    label = "segText",
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(32.dp)
                        .linearPressScale(interactionSource = interactionSource, pressedScale = 0.96f, enabled = enabled)
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            enabled = enabled,
                        ) {
                            if (!isSelected) {
                                LinearHaptics.tick(view)
                                onSelect(item)
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = labelProvider(item),
                        color = textColor,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Linear 标志性几何状态微图标（空心虚线环 / 半环 / 进度双弧 / 实心勾等）。
 */
@Composable
fun LinearStatusIcon(
    status: OrderStatus,
    color: Color,
    size: Dp = 13.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.size(size)) {
        val strokeWidth = (this.size.minDimension * 0.14f).coerceAtLeast(1.4.dp.toPx())
        val radius = (this.size.minDimension - strokeWidth) / 2f
        val center = Offset(this.size.width / 2f, this.size.height / 2f)

        when (status) {
            OrderStatus.TO_PAY -> {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = center,
                    style = Stroke(
                        width = strokeWidth,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(strokeWidth * 2.2f, strokeWidth * 1.8f)),
                    ),
                )
            }
            OrderStatus.TO_SHIP -> {
                drawCircle(
                    color = color.copy(alpha = 0.35f),
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth),
                )
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(center.x - radius * 0.68f, center.y - radius * 0.68f),
                    size = androidx.compose.ui.geometry.Size(radius * 1.36f, radius * 1.36f),
                )
            }
            OrderStatus.SHIPPING -> {
                drawCircle(
                    color = color.copy(alpha = 0.28f),
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth),
                )
                drawArc(
                    color = color,
                    startAngle = -90f,
                    sweepAngle = 240f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                drawCircle(
                    color = color,
                    radius = radius * 0.34f,
                    center = center,
                )
            }
            OrderStatus.PENDING_PICKUP -> {
                drawCircle(color = color, radius = radius, center = center, style = Stroke(width = strokeWidth))
                drawLine(
                    color = color,
                    start = center,
                    end = Offset(center.x, center.y - radius * 0.55f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = color,
                    start = center,
                    end = Offset(center.x + radius * 0.40f, center.y),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
            OrderStatus.DELIVERED -> {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = center,
                )
                val checkPath = Path().apply {
                    moveTo(center.x - radius * 0.42f, center.y + radius * 0.02f)
                    lineTo(center.x - radius * 0.10f, center.y + radius * 0.36f)
                    lineTo(center.x + radius * 0.45f, center.y - radius * 0.30f)
                }
                drawPath(
                    path = checkPath,
                    color = Color.White,
                    style = Stroke(width = strokeWidth * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            OrderStatus.AFTER_SALE -> {
                drawCircle(
                    color = color,
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth),
                )
                drawLine(
                    color = color,
                    start = Offset(center.x, center.y - radius * 0.42f),
                    end = Offset(center.x, center.y + radius * 0.08f),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
                drawCircle(
                    color = color,
                    radius = strokeWidth * 0.6f,
                    center = Offset(center.x, center.y + radius * 0.40f),
                )
            }
            OrderStatus.REFUNDED -> {
                drawArc(
                    color = color,
                    startAngle = -60f,
                    sweepAngle = 260f,
                    useCenter = false,
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round),
                )
                drawCircle(
                    color = color.copy(alpha = 0.7f),
                    radius = radius * 0.3f,
                    center = center,
                )
            }
            OrderStatus.CANCELED -> {
                drawCircle(
                    color = color.copy(alpha = 0.65f),
                    radius = radius,
                    center = center,
                    style = Stroke(width = strokeWidth),
                )
                val delta = radius * 0.45f
                drawLine(
                    color = color,
                    start = Offset(center.x - delta, center.y - delta),
                    end = Offset(center.x + delta, center.y + delta),
                    strokeWidth = strokeWidth,
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

/**
 * 全圆角胶囊即刻对勾复制按钮，点击触发触觉确认并弹跳变绿。
 */
@Composable
fun CopyActionButton(
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "复制",
    copiedLabel: String = "已复制",
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    var copied by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1200)
            copied = false
        }
    }

    val bgColor by animateColorAsState(
        targetValue = if (copied) colors.mint.copy(alpha = 0.18f) else colors.accent.copy(alpha = 0.14f),
        animationSpec = tween(180),
        label = "copyBg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (copied) colors.mint else colors.accentBright,
        animationSpec = tween(180),
        label = "copyTint",
    )

    Row(
        modifier = modifier
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.93f)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, contentColor.copy(alpha = 0.30f), CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                LinearHaptics.confirm(view)
                copied = true
                onCopy()
            }
            .padding(horizontal = 9.dp, vertical = 4.5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AnimatedContent(
            targetState = copied,
            transitionSpec = {
                (scaleIn(initialScale = 0.72f, animationSpec = LinearTokens.SpringBouncy) + fadeIn(tween(140)))
                    .togetherWith(scaleOut(targetScale = 0.72f) + fadeOut(tween(100)))
            },
            label = "copyContent",
        ) { isCopied ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isCopied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                    contentDescription = label,
                    tint = contentColor,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = if (isCopied) copiedLabel else label,
                    color = contentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

/**
 * 全圆角胶囊筛选芯片，支持颜色平滑过渡、斜向玻璃边与触觉按压回弹。
 */
@Composable
fun LinearFilterPill(
    label: String,
    selected: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingDotColor: Color? = null,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val bgColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceSubtle.copy(alpha = 0.5f)
            selected -> accentColor.copy(alpha = if (colors.isDark) 0.18f else 0.12f)
            else -> colors.surfaceElevated
        },
        animationSpec = tween(160),
        label = "pillBg",
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.border.copy(alpha = 0.5f)
            selected -> accentColor.copy(alpha = 0.65f)
            else -> colors.border
        },
        animationSpec = tween(160),
        label = "pillBorder",
    )
    val textColor by animateColorAsState(
        targetValue = when {
            !enabled -> colors.subtleInk
            selected -> if (colors.isDark) colors.ink else accentColor
            else -> colors.secondaryInk
        },
        animationSpec = tween(160),
        label = "pillText",
    )

    Row(
        modifier = modifier
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.94f, enabled = enabled)
            .clip(CircleShape)
            .background(bgColor)
            .border(1.dp, borderColor, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = {
                    LinearHaptics.tick(view)
                    onClick()
                },
            )
            .padding(horizontal = 11.dp, vertical = 6.5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (leadingContent != null) {
            leadingContent()
        } else if (leadingDotColor != null) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(leadingDotColor),
            )
        }
        Text(
            text = label,
            color = textColor,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/**
 * Linear × Apple 主操作按钮（Indigo 渐变底色 + 镜面顶高光 + 按压弹性 + 触觉反馈）。
 */
@Composable
fun LinearButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = LinearTheme.colors.accent,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(LinearTokens.ButtonRadius)
    val bgBrush = if (enabled) {
        Brush.verticalGradient(listOf(accent.copy(alpha = 0.96f), accent))
    } else {
        Brush.verticalGradient(listOf(colors.surfaceElevated, colors.surfaceElevated))
    }
    val borderColor = if (enabled) Color.White.copy(alpha = 0.25f) else colors.border

    Row(
        modifier = modifier
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.97f, enabled = enabled)
            .clip(shape)
            .background(bgBrush)
            .border(1.dp, borderColor, shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = {
                    LinearHaptics.impact(view)
                    onClick()
                },
            )
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content,
    )
}

/**
 * Linear × Apple 次级线框按钮（斜向玻璃描边 + 按压缩放 + 触觉反馈）。
 */
@Composable
fun LinearGhostButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accentBorder: Color? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(LinearTokens.ButtonRadius)
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> colors.surfaceSubtle.copy(alpha = 0.5f)
            pressed -> colors.surfacePressed
            else -> colors.surfaceElevated
        },
        animationSpec = tween(150),
        label = "ghostBg",
    )

    Row(
        modifier = modifier
            .linearPressScale(interactionSource = interactionSource, pressedScale = 0.97f, enabled = enabled)
            .clip(shape)
            .background(bg)
            .border(
                appleGlassBorder(colors, accentBorder = accentBorder?.takeIf { enabled }),
                shape,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = {
                    LinearHaptics.tick(view)
                    onClick()
                },
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        content = content,
    )
}

data class LinearNavTabSpec(
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
)

/**
 * Apple Liquid Glass 悬浮胶囊底栏：
 * 支持 Haze 实时背景毛玻璃折射、斜向玻璃镜面描边，以及按住胶囊横向拖拽跟手切换 Tab。
 */
@Composable
fun FloatingGlassBottomBar(
    tabs: List<LinearNavTabSpec>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val density = LocalDensity.current
    val dockShape = RoundedCornerShape(30.dp)
    val currentSelectedIndex by rememberUpdatedState(selectedIndex)
    val currentOnSelect by rememberUpdatedState(onSelect)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(
                    elevation = if (colors.isDark) 20.dp else 14.dp,
                    shape = dockShape,
                    ambientColor = Color.Black.copy(alpha = if (colors.isDark) 0.55f else 0.16f),
                    spotColor = Color.Black.copy(alpha = if (colors.isDark) 0.55f else 0.16f),
                )
                .liquidGlassSurface(
                    hazeState = hazeState,
                    colors = colors,
                    shape = dockShape,
                    fallbackColor = colors.glassBg,
                ),
            color = Color.Transparent,
            border = appleGlassBorder(colors),
            shape = dockShape,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(horizontal = 6.dp, vertical = 5.dp),
            ) {
                val tabWidth = maxWidth / tabs.size.coerceAtLeast(1)
                val tabWidthPx = with(density) { tabWidth.toPx() }.coerceAtLeast(1f)
                val maxOffsetPx = (tabWidthPx * (tabs.size - 1).coerceAtLeast(0)).coerceAtLeast(0f)
                var dragOffsetPx by remember { mutableStateOf<Float?>(null) }

                val targetIndicatorPx = dragOffsetPx ?: (tabWidthPx * selectedIndex)
                val animatedIndicatorPx by animateFloatAsState(
                    targetValue = targetIndicatorPx,
                    animationSpec = if (dragOffsetPx != null) {
                        spring(dampingRatio = 0.92f, stiffness = 1200f)
                    } else {
                        spring(dampingRatio = 0.72f, stiffness = 390f)
                    },
                    label = "glassDockIndicatorPx",
                )

                // 液态玻璃流体滑动选中胶囊
                Box(
                    modifier = Modifier
                        .offset { IntOffset(animatedIndicatorPx.roundToInt(), 0) }
                        .width(tabWidth)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    colors.accentBright.copy(alpha = if (colors.isDark) 0.26f else 0.18f),
                                    colors.accent.copy(alpha = if (colors.isDark) 0.15f else 0.10f),
                                ),
                            ),
                        )
                        .border(
                            width = 1.dp,
                            brush = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = if (colors.isDark) 0.28f else 0.58f),
                                    colors.accentBright.copy(alpha = 0.26f),
                                ),
                            ),
                            shape = CircleShape,
                        ),
                )

                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(tabs.size, tabWidthPx) {
                            if (tabs.size <= 1) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = { startOffset ->
                                    val initialPx = (startOffset.x - tabWidthPx / 2f).coerceIn(0f, maxOffsetPx)
                                    dragOffsetPx = initialPx
                                    val hovered = ((initialPx + tabWidthPx / 2f) / tabWidthPx)
                                        .toInt()
                                        .coerceIn(0, tabs.lastIndex)
                                    if (hovered != currentSelectedIndex) {
                                        LinearHaptics.tick(view)
                                        currentOnSelect(hovered)
                                    }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    val currentPx = dragOffsetPx ?: (tabWidthPx * currentSelectedIndex)
                                    val nextPx = (currentPx + dragAmount).coerceIn(0f, maxOffsetPx)
                                    dragOffsetPx = nextPx
                                    val hovered = ((nextPx + tabWidthPx / 2f) / tabWidthPx)
                                        .toInt()
                                        .coerceIn(0, tabs.lastIndex)
                                    if (hovered != currentSelectedIndex) {
                                        LinearHaptics.tick(view)
                                        currentOnSelect(hovered)
                                    }
                                },
                                onDragEnd = { dragOffsetPx = null },
                                onDragCancel = { dragOffsetPx = null },
                            )
                        },
                ) {
                    tabs.forEachIndexed { index, spec ->
                        val isSelected = index == selectedIndex
                        val interactionSource = remember { MutableInteractionSource() }
                        val itemColor by animateColorAsState(
                            targetValue = if (isSelected) colors.accentBright else colors.mutedInk,
                            animationSpec = tween(180),
                            label = "dockItemColor",
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (isSelected) 1.09f else 1f,
                            animationSpec = LinearTokens.SpringBouncy,
                            label = "dockIconScale",
                        )

                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .linearPressScale(interactionSource = interactionSource, pressedScale = 0.93f)
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    onClick = {
                                        if (!isSelected) {
                                            LinearHaptics.tick(view)
                                            onSelect(index)
                                        }
                                    },
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            LinearNavIcon(spec = spec, tint = itemColor, iconScale = iconScale)
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = spec.label,
                                color = if (isSelected) colors.ink else colors.mutedInk,
                                fontSize = 10.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 兼容保留别名，代理至悬浮液态玻璃胶囊底栏。 */
@Composable
fun LinearFloatingBottomBar(
    tabs: List<LinearNavTabSpec>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    hazeState: HazeState? = null,
) = FloatingGlassBottomBar(
    tabs = tabs,
    selectedIndex = selectedIndex,
    onSelect = onSelect,
    modifier = modifier,
    hazeState = hazeState,
)

/**
 * 宽屏模式 Linear × Apple 玻璃侧边导航栏：带发光指示竖条、快速新建按钮与触觉反馈。
 */
@Composable
fun LinearSideNavRail(
    tabs: List<LinearNavTabSpec>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onAddClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    Row(modifier = modifier.fillMaxHeight().background(colors.chromeBg)) {
        Column(
            modifier = Modifier
                .width(78.dp)
                .fillMaxHeight()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            LinearButton(
                onClick = onAddClick,
                modifier = Modifier.size(46.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = "新增订单", tint = Color.White, modifier = Modifier.size(20.dp))
            }

            Spacer(Modifier.height(6.dp))

            tabs.forEachIndexed { index, spec ->
                val isSelected = index == selectedIndex
                val interactionSource = remember { MutableInteractionSource() }
                val bg by animateColorAsState(
                    targetValue = if (isSelected) colors.accent.copy(alpha = 0.16f) else Color.Transparent,
                    animationSpec = tween(160),
                    label = "railBg",
                )
                val itemColor by animateColorAsState(
                    targetValue = if (isSelected) colors.accentBright else colors.mutedInk,
                    animationSpec = tween(160),
                    label = "railTint",
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .linearPressScale(interactionSource = interactionSource, pressedScale = 0.94f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(bg)
                        .border(
                            1.dp,
                            if (isSelected) colors.accentBright.copy(alpha = 0.30f) else Color.Transparent,
                            RoundedCornerShape(14.dp),
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = {
                                if (!isSelected) {
                                    LinearHaptics.tick(view)
                                    onSelect(index)
                                }
                            },
                        )
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isSelected) {
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .width(2.5.dp)
                                .height(18.dp)
                                .clip(CircleShape)
                                .background(colors.accentBright),
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        LinearNavIcon(spec = spec, tint = itemColor, iconScale = if (isSelected) 1.06f else 1f)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = spec.label,
                            color = if (isSelected) colors.ink else colors.mutedInk,
                            fontSize = 10.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        )
                    }
                }
            }
        }
        Box(
            Modifier
                .width(1.dp)
                .fillMaxHeight()
                .background(colors.border),
        )
    }
}

@Composable
private fun LinearNavIcon(
    spec: LinearNavTabSpec,
    tint: Color,
    iconScale: Float,
) {
    val colors = LinearTheme.colors
    Box(contentAlignment = Alignment.TopEnd) {
        Icon(
            imageVector = spec.icon,
            contentDescription = spec.label,
            tint = tint,
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 2.dp)
                .size(20.dp)
                .graphicsLayer {
                    scaleX = iconScale
                    scaleY = iconScale
                },
        )
        if (spec.badgeCount > 0) {
            AnimatedContent(
                targetState = spec.badgeCount,
                transitionSpec = {
                    (slideInVertically { -it / 2 } + fadeIn(tween(160)))
                        .togetherWith(slideOutVertically { it / 2 } + fadeOut(tween(120)))
                },
                label = "navBadge",
            ) { count ->
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.amber)
                        .border(1.dp, colors.chromeBg, CircleShape)
                        .padding(horizontal = 4.5.dp, vertical = 0.5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (count > 99) "99+" else "$count",
                        color = Color(0xFF0A0B0D),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        style = TabularNumberStyle,
                    )
                }
            }
        }
    }
}
