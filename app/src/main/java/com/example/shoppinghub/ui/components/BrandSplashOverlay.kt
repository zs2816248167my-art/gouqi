package com.example.shoppinghub.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.ui.theme.LinearHaptics
import com.example.shoppinghub.ui.theme.LinearTheme
import com.example.shoppinghub.ui.theme.appleGlassBorder
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * “购齐”品牌接力开机动画：
 * 系统冷启动后无缝承接，通过 Canvas + PathMeasure 描绘购物袋、滑入订单横条、弹出翡翠绿对勾徽章，
 * 掠过 135° 斜向镜面流光后轻盈收敛进入首页；支持点击任意处或右上角按钮立即跳过。
 */
@Composable
fun BrandSplashOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val currentOnFinished by rememberUpdatedState(onFinished)

    var finishedNotified by remember { mutableStateOf(false) }
    var skipping by remember { mutableStateOf(false) }

    val bagStrokeProgress = remember { Animatable(0f) }
    val bagFillAlpha = remember { Animatable(0f) }
    val barsProgress = remember { Animatable(0f) }
    val badgeScale = remember { Animatable(0f) }
    val checkProgress = remember { Animatable(0f) }
    val shimmerProgress = remember { Animatable(0f) }
    val titleProgress = remember { Animatable(0f) }
    val exitProgress = remember { Animatable(0f) }

    fun finishOnce() {
        if (!finishedNotified) {
            finishedNotified = true
            currentOnFinished()
        }
    }

    fun triggerSkip() {
        if (skipping || finishedNotified) return
        skipping = true
        LinearHaptics.tick(view)
        scope.launch {
            exitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 140, easing = FastOutSlowInEasing),
            )
            finishOnce()
        }
    }

    LaunchedEffect(Unit) {
        launch {
            bagStrokeProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            )
        }
        launch {
            delay(160L)
            bagFillAlpha.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing),
            )
        }
        launch {
            delay(250L)
            barsProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 250, easing = FastOutSlowInEasing),
            )
        }
        launch {
            delay(360L)
            titleProgress.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 360f),
            )
        }
        launch {
            delay(390L)
            badgeScale.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.56f, stiffness = 420f),
            )
        }
        launch {
            delay(470L)
            LinearHaptics.confirm(view)
            checkProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 210, easing = FastOutSlowInEasing),
            )
        }
        launch {
            delay(500L)
            shimmerProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
            )
        }
        delay(760L)
        if (!skipping) {
            exitProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing),
            )
            finishOnce()
        }
    }

    val exitValue = exitProgress.value.coerceIn(0f, 1f)
    val overlayAlpha = 1f - exitValue
    val contentScale = 1f + exitValue * 0.05f
    val contentShiftY = -exitValue * 20f

    val bgInteraction = remember { MutableInteractionSource() }
    val skipInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha }
            .background(colors.canvasBg)
            .clickable(
                interactionSource = bgInteraction,
                indication = null,
                onClick = ::triggerSkip,
            )
            .semantics { contentDescription = "购齐开机动画" },
    ) {
        // 环境径向光晕层
        Canvas(modifier = Modifier.fillMaxSize()) {
            val glowCenter = Offset(size.width * 0.5f, size.height * 0.44f)
            val glowAlpha = (1f - exitValue) * (0.28f + 0.14f * bagFillAlpha.value)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.accent.copy(alpha = glowAlpha), Color.Transparent),
                    center = glowCenter,
                    radius = size.minDimension * 0.62f,
                ),
                center = glowCenter,
                radius = size.minDimension * 0.62f,
            )
            val mintCenter = Offset(size.width * 0.60f, size.height * 0.52f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(colors.mint.copy(alpha = (badgeScale.value * 0.16f).coerceIn(0f, 0.2f)), Color.Transparent),
                    center = mintCenter,
                    radius = size.minDimension * 0.42f,
                ),
                center = mintCenter,
                radius = size.minDimension * 0.42f,
            )
        }

        // 右上角跳过胶囊
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 14.dp, end = 16.dp)
                .clip(CircleShape)
                .background(colors.glassBg)
                .border(appleGlassBorder(colors), CircleShape)
                .clickable(
                    interactionSource = skipInteraction,
                    indication = null,
                    onClick = ::triggerSkip,
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text(
                text = "跳过",
                color = colors.secondaryInk,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }

        // 中心品牌标志与文案
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .graphicsLayer {
                    scaleX = contentScale
                    scaleY = contentScale
                    translationY = contentShiftY
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val badgeShape = RoundedCornerShape(30.dp)
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .shadow(
                        elevation = 22.dp,
                        shape = badgeShape,
                        ambientColor = colors.accent.copy(alpha = 0.42f),
                        spotColor = Color.Black.copy(alpha = 0.45f),
                    )
                    .clip(badgeShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(
                                Color(0xFF0F172A),
                                Color(0xFF1E3A8A),
                                Color(0xFF2563EB),
                            ),
                            start = Offset.Zero,
                            end = Offset(320f, 320f),
                        ),
                    )
                    .border(1.2.dp, Color.White.copy(alpha = 0.24f), badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                BrandLogoVectorCanvas(
                    bagStrokeProgress = bagStrokeProgress.value,
                    bagFillAlpha = bagFillAlpha.value,
                    barsProgress = barsProgress.value,
                    badgeScale = badgeScale.value,
                    checkProgress = checkProgress.value,
                    shimmerProgress = shimmerProgress.value,
                    modifier = Modifier.size(104.dp),
                )
            }

            Spacer(Modifier.height(22.dp))

            val t = titleProgress.value.coerceIn(0f, 1f)
            Column(
                modifier = Modifier.graphicsLayer {
                    alpha = t
                    translationY = (1f - t) * 16.dp.toPx()
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "购齐",
                    color = colors.ink,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp,
                )
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.glassBg)
                        .border(appleGlassBorder(colors), CircleShape)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(colors.mint),
                    )
                    Text(
                        text = "多平台订单与物流聚合",
                        color = colors.secondaryInk,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * 与 ic_launcher_foreground.xml 严格对齐的 108×108 坐标系矢量路径描绘画布。
 */
@Composable
private fun BrandLogoVectorCanvas(
    bagStrokeProgress: Float,
    bagFillAlpha: Float,
    barsProgress: Float,
    badgeScale: Float,
    checkProgress: Float,
    shimmerProgress: Float,
    modifier: Modifier = Modifier,
) {
    val handlePath = remember { Path() }
    val bagPath = remember { Path() }
    val checkPath = remember { Path() }
    val partialHandle = remember { Path() }
    val partialBag = remember { Path() }
    val partialCheck = remember { Path() }
    val pathMeasure = remember { PathMeasure() }

    Canvas(modifier = modifier) {
        val sx = size.width / 108f
        val sy = size.height / 108f

        fun px(x: Float) = x * sx
        fun py(y: Float) = y * sy

        // 1. 购物袋提手（对应 M43,40 V35 C43,28.9 47.9,24 54,24 C60.1,24 65,28.9 65,35 V40）
        handlePath.reset()
        handlePath.moveTo(px(43f), py(40f))
        handlePath.lineTo(px(43f), py(35f))
        handlePath.cubicTo(
            px(43f), py(28.9f),
            px(47.9f), py(24f),
            px(54f), py(24f),
        )
        handlePath.cubicTo(
            px(60.1f), py(24f),
            px(65f), py(28.9f),
            px(65f), py(35f),
        )
        handlePath.lineTo(px(65f), py(40f))

        // 2. 购物袋主体轮廓
        bagPath.reset()
        bagPath.moveTo(px(34f), py(40f))
        bagPath.lineTo(px(74f), py(40f))
        bagPath.cubicTo(px(76.2f), py(40f), px(78f), py(41.8f), px(78f), py(44f))
        bagPath.lineTo(px(75.4f), py(74.2f))
        bagPath.cubicTo(px(75.1f), py(77.5f), px(72.3f), py(80f), px(69f), py(80f))
        bagPath.lineTo(px(39f), py(80f))
        bagPath.cubicTo(px(35.7f), py(80f), px(32.9f), py(77.5f), px(32.6f), py(74.2f))
        bagPath.lineTo(px(30f), py(44f))
        bagPath.cubicTo(px(30f), py(41.8f), px(31.8f), py(40f), px(34f), py(40f))
        bagPath.close()

        // 描边阶段
        val strokeP = bagStrokeProgress.coerceIn(0f, 1f)
        if (strokeP > 0f) {
            partialHandle.reset()
            pathMeasure.setPath(handlePath, false)
            pathMeasure.getSegment(0f, pathMeasure.length * strokeP, partialHandle, true)
            drawPath(
                path = partialHandle,
                color = Color.White,
                style = Stroke(width = 4.6f * sx, cap = StrokeCap.Round),
            )

            partialBag.reset()
            pathMeasure.setPath(bagPath, false)
            pathMeasure.getSegment(0f, pathMeasure.length * strokeP, partialBag, true)
            drawPath(
                path = partialBag,
                color = Color.White.copy(alpha = 0.92f),
                style = Stroke(width = 2.6f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // 填充购物袋
        val fillA = bagFillAlpha.coerceIn(0f, 1f)
        if (fillA > 0f) {
            drawPath(
                path = bagPath,
                color = Color.White.copy(alpha = fillA),
            )
        }

        // 3. 袋面两条订单抽象横条滑入
        val barP = barsProgress.coerceIn(0f, 1f)
        if (barP > 0f) {
            clipPath(bagPath) {
                val slideOffset1 = (1f - barP) * 14f * sx
                val slideOffset2 = (1f - barP) * 20f * sx
                drawRoundRect(
                    color = Color(0xFF1E3A8A).copy(alpha = barP),
                    topLeft = Offset(px(40f) - slideOffset1, py(51f)),
                    size = Size(px(23f), py(4f)),
                    cornerRadius = CornerRadius(px(2f), py(2f)),
                )
                drawRoundRect(
                    color = Color(0xFF93C5FD).copy(alpha = barP),
                    topLeft = Offset(px(40f) - slideOffset2, py(60f)),
                    size = Size(px(15f), py(4f)),
                    cornerRadius = CornerRadius(px(2f), py(2f)),
                )
            }
        }

        // 4. 135° 斜向镜面流光掠过购物袋
        val shimmerP = shimmerProgress.coerceIn(0f, 1f)
        if (shimmerP in 0.01f..0.99f) {
            clipPath(bagPath) {
                val bandStart = -size.width * 0.45f + shimmerP * (size.width * 1.9f)
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFF93C5FD).copy(alpha = 0.48f),
                            Color.Transparent,
                        ),
                        start = Offset(bandStart, 0f),
                        end = Offset(bandStart + size.width * 0.48f, size.height * 0.55f),
                    ),
                )
            }
        }

        // 5. 右下角翡翠绿完成徽章弹跳 + 对勾一笔画
        val badgeCenter = Offset(px(69f), py(71f))
        val badgeRadius = px(12f)
        if (badgeScale > 0.01f) {
            scale(scale = badgeScale.coerceAtLeast(0f), pivot = badgeCenter) {
                drawCircle(
                    color = Color(0xFF1E3A8A),
                    radius = badgeRadius + px(1.5f),
                    center = badgeCenter,
                )
                drawCircle(
                    color = Color(0xFF10B981),
                    radius = badgeRadius,
                    center = badgeCenter,
                )
            }
        }

        val checkP = checkProgress.coerceIn(0f, 1f)
        if (checkP > 0f) {
            checkPath.reset()
            checkPath.moveTo(px(64f), py(71f))
            checkPath.lineTo(px(67.6f), py(74.6f))
            checkPath.lineTo(px(74.5f), py(67.5f))

            partialCheck.reset()
            pathMeasure.setPath(checkPath, false)
            pathMeasure.getSegment(0f, pathMeasure.length * checkP, partialCheck, true)
            drawPath(
                path = partialCheck,
                color = Color.White,
                style = Stroke(width = 3.4f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
    }
}
