package com.example.shoppinghub.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.ui.theme.*
import kotlinx.coroutines.*

/** “购齐”品牌接力开机动画：Canvas + PathMeasure 描绘购物袋、滑入订单条、弹出翡翠绿对勾徽章并掠过流光，点击任意处或“跳过”立即结束。 */
@Composable
fun BrandSplashOverlay(onFinished: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LinearTheme.colors
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val currentOnFinished by rememberUpdatedState(onFinished)
    var finishedNotified by remember { mutableStateOf(false) }
    var skipping by remember { mutableStateOf(false) }

    val bagStroke = remember { Animatable(0f) }
    val bagFill = remember { Animatable(0f) }
    val bars = remember { Animatable(0f) }
    val badge = remember { Animatable(0f) }
    val check = remember { Animatable(0f) }
    val shimmer = remember { Animatable(0f) }
    val title = remember { Animatable(0f) }
    val exit = remember { Animatable(0f) }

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
            exit.animateTo(1f, tween(140, easing = FastOutSlowInEasing))
            finishOnce()
        }
    }

    fun CoroutineScope.schedule(
        delayMs: Long,
        target: Animatable<Float, *>,
        spec: AnimationSpec<Float>,
        before: (() -> Unit)? = null,
    ) = launch {
        if (delayMs > 0L) delay(delayMs)
        before?.invoke()
        target.animateTo(1f, spec)
    }

    LaunchedEffect(Unit) {
        val ease = FastOutSlowInEasing
        schedule(0L, bagStroke, tween(360, easing = ease))
        schedule(160L, bagFill, tween(260, easing = ease))
        schedule(250L, bars, tween(250, easing = ease))
        schedule(360L, title, spring(dampingRatio = 0.78f, stiffness = 360f))
        schedule(390L, badge, spring(dampingRatio = 0.56f, stiffness = 420f))
        schedule(470L, check, tween(210, easing = ease)) { LinearHaptics.confirm(view) }
        schedule(500L, shimmer, tween(280, easing = ease))
        delay(760L)
        if (!skipping) {
            exit.animateTo(1f, tween(160, easing = ease))
            finishOnce()
        }
    }

    val exitValue = exit.value.coerceIn(0f, 1f)
    val bgInteraction = remember { MutableInteractionSource() }
    val skipInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = 1f - exitValue }
            .background(colors.canvasBg)
            .clickable(interactionSource = bgInteraction, indication = null, onClick = ::triggerSkip)
            .semantics { contentDescription = "购齐开机动画" },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            fun radialGlow(color: Color, center: Offset, radius: Float) = drawCircle(
                brush = Brush.radialGradient(listOf(color, Color.Transparent), center = center, radius = radius),
                center = center,
                radius = radius,
            )
            radialGlow(colors.accent.copy(alpha = (1f - exitValue) * (0.28f + 0.14f * bagFill.value)), Offset(size.width * 0.5f, size.height * 0.44f), size.minDimension * 0.62f)
            radialGlow(colors.mint.copy(alpha = (badge.value * 0.16f).coerceIn(0f, 0.2f)), Offset(size.width * 0.60f, size.height * 0.52f), size.minDimension * 0.42f)
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 14.dp, end = 16.dp)
                .clip(CircleShape)
                .background(colors.glassBg)
                .border(appleGlassBorder(colors), CircleShape)
                .clickable(interactionSource = skipInteraction, indication = null, onClick = ::triggerSkip)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text("跳过", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .graphicsLayer {
                    val s = 1f + exitValue * 0.05f
                    scaleX = s; scaleY = s; translationY = -exitValue * 20f
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val badgeShape = RoundedCornerShape(30.dp)
            Box(
                modifier = Modifier
                    .size(116.dp)
                    .shadow(22.dp, badgeShape, ambientColor = colors.accent.copy(alpha = 0.42f), spotColor = Color.Black.copy(alpha = 0.45f))
                    .clip(badgeShape)
                    .background(Brush.linearGradient(listOf(Color(0xFF0F172A), Color(0xFF1E3A8A), Color(0xFF2563EB)), Offset.Zero, Offset(320f, 320f)))
                    .border(1.2.dp, Color.White.copy(alpha = 0.24f), badgeShape),
                contentAlignment = Alignment.Center,
            ) {
                BrandLogoVectorCanvas(bagStroke.value, bagFill.value, bars.value, badge.value, check.value, shimmer.value, Modifier.size(104.dp))
            }
            Spacer(Modifier.height(22.dp))
            val t = title.value.coerceIn(0f, 1f)
            Column(
                modifier = Modifier.graphicsLayer { alpha = t; translationY = (1f - t) * 16.dp.toPx() },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("购齐", color = colors.ink, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
                Row(
                    modifier = Modifier.clip(CircleShape).background(colors.glassBg).border(appleGlassBorder(colors), CircleShape).padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(colors.mint))
                    Text("多平台订单与物流聚合", color = colors.secondaryInk, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** 与 ic_launcher_foreground.xml 对齐的 108×108 坐标系矢量路径描绘画布。 */
@Composable
private fun BrandLogoVectorCanvas(
    bagStrokeProgress: Float, bagFillAlpha: Float, barsProgress: Float,
    badgeScale: Float, checkProgress: Float, shimmerProgress: Float, modifier: Modifier = Modifier,
) {
    val handlePath = remember { Path() }
    val bagPath = remember { Path() }
    val checkPath = remember { Path() }
    val partial = remember { Path() }
    val measure = remember { PathMeasure() }

    Canvas(modifier = modifier) {
        val sx = size.width / 108f
        val sy = size.height / 108f
        fun px(x: Float) = x * sx
        fun py(y: Float) = y * sy
        fun DrawScope.drawSegment(src: Path, progress: Float, color: Color, stroke: Stroke) {
            partial.reset()
            measure.setPath(src, false)
            measure.getSegment(0f, measure.length * progress, partial, true)
            drawPath(partial, color, style = stroke)
        }

        handlePath.apply {
            reset(); moveTo(px(43f), py(40f)); lineTo(px(43f), py(35f))
            cubicTo(px(43f), py(28.9f), px(47.9f), py(24f), px(54f), py(24f))
            cubicTo(px(60.1f), py(24f), px(65f), py(28.9f), px(65f), py(35f)); lineTo(px(65f), py(40f))
        }
        bagPath.apply {
            reset(); moveTo(px(34f), py(40f)); lineTo(px(74f), py(40f))
            cubicTo(px(76.2f), py(40f), px(78f), py(41.8f), px(78f), py(44f)); lineTo(px(75.4f), py(74.2f))
            cubicTo(px(75.1f), py(77.5f), px(72.3f), py(80f), px(69f), py(80f)); lineTo(px(39f), py(80f))
            cubicTo(px(35.7f), py(80f), px(32.9f), py(77.5f), px(32.6f), py(74.2f)); lineTo(px(30f), py(44f))
            cubicTo(px(30f), py(41.8f), px(31.8f), py(40f), px(34f), py(40f)); close()
        }

        val strokeP = bagStrokeProgress.coerceIn(0f, 1f)
        if (strokeP > 0f) {
            drawSegment(handlePath, strokeP, Color.White, Stroke(4.6f * sx, cap = StrokeCap.Round))
            drawSegment(bagPath, strokeP, Color.White.copy(alpha = 0.92f), Stroke(2.6f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val fillA = bagFillAlpha.coerceIn(0f, 1f)
        if (fillA > 0f) drawPath(bagPath, Color.White.copy(alpha = fillA))

        val barP = barsProgress.coerceIn(0f, 1f)
        if (barP > 0f) clipPath(bagPath) {
            drawRoundRect(Color(0xFF1E3A8A).copy(alpha = barP), Offset(px(40f) - (1f - barP) * 14f * sx, py(51f)), Size(px(23f), py(4f)), CornerRadius(px(2f), py(2f)))
            drawRoundRect(Color(0xFF93C5FD).copy(alpha = barP), Offset(px(40f) - (1f - barP) * 20f * sx, py(60f)), Size(px(15f), py(4f)), CornerRadius(px(2f), py(2f)))
        }
        val shimmerP = shimmerProgress.coerceIn(0f, 1f)
        if (shimmerP in 0.01f..0.99f) clipPath(bagPath) {
            val startX = -size.width * 0.45f + shimmerP * (size.width * 1.9f)
            drawRect(Brush.linearGradient(listOf(Color.Transparent, Color(0xFF93C5FD).copy(alpha = 0.48f), Color.Transparent), Offset(startX, 0f), Offset(startX + size.width * 0.48f, size.height * 0.55f)))
        }
        val badgeCenter = Offset(px(69f), py(71f))
        val badgeRadius = px(12f)
        if (badgeScale > 0.01f) scale(badgeScale.coerceAtLeast(0f), pivot = badgeCenter) {
            drawCircle(Color(0xFF1E3A8A), badgeRadius + px(1.5f), badgeCenter)
            drawCircle(Color(0xFF10B981), badgeRadius, badgeCenter)
        }
        val checkP = checkProgress.coerceIn(0f, 1f)
        if (checkP > 0f) {
            checkPath.apply { reset(); moveTo(px(64f), py(71f)); lineTo(px(67.6f), py(74.6f)); lineTo(px(74.5f), py(67.5f)) }
            drawSegment(checkPath, checkP, Color.White, Stroke(3.4f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
