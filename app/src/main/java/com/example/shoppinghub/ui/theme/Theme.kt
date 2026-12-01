package com.example.shoppinghub.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform

/** 兼容保留的旧版常量色板，实际新 UI 统一使用 LinearTheme.colors。 */
object AppColors {
    val CanvasBg = LinearDarkColors.canvasBg
    val Ink = LinearDarkColors.ink
    val SecondaryInk = LinearDarkColors.secondaryInk
    val MutedInk = LinearDarkColors.mutedInk
    val SurfaceTint = LinearDarkColors.canvasBg
    val CardWhite = LinearDarkColors.surface
    val CardBorder = LinearDarkColors.border
    val DividerLight = LinearDarkColors.divider
    val LogisticsTint = LinearDarkColors.surfaceSubtle
    val HeroStart = Color(0xFF0D0F18)
    val HeroEnd = Color(0xFF14172B)
    val Mint = LinearDarkColors.mint
    val Amber = LinearDarkColors.amber
    val Rose = LinearDarkColors.rose
    val Blue = LinearDarkColors.blue
    val Violet = LinearDarkColors.violet
    val Teal = LinearDarkColors.teal
    val PickupBg = LinearDarkColors.pickupBg
    val PickupBorder = LinearDarkColors.pickupBorder
}

const val TABULAR_NUMS_FEATURE = "tnum"
val TabularNumberStyle = TextStyle(fontFeatureSettings = TABULAR_NUMS_FEATURE)

val LocalLinearColors = staticCompositionLocalOf { LinearDarkColors }

object LinearTheme {
    val colors: LinearColors
        @Composable
        @ReadOnlyComposable
        get() = LocalLinearColors.current
}

private val LinearTypography = Typography(
    headlineMedium = TextStyle(
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
    ),
    titleLarge = TextStyle(
        fontSize = 18.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.2).sp,
    ),
    bodyMedium = TextStyle(
        fontSize = 13.sp,
        letterSpacing = (-0.1).sp,
    ),
    labelMedium = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.sp,
    ),
)

fun platformColor(platform: ShoppingPlatform, isDark: Boolean = true): Color = when (platform) {
    ShoppingPlatform.JD -> if (isDark) Color(0xFFF87171) else Color(0xFFE53935)
    ShoppingPlatform.PDD -> if (isDark) Color(0xFFFB923C) else Color(0xFFE35C3E)
    ShoppingPlatform.TAOBAO -> if (isDark) Color(0xFFFF8533) else Color(0xFFFF6A00)
    ShoppingPlatform.TMALL -> if (isDark) Color(0xFFF472B6) else Color(0xFFE53975)
    ShoppingPlatform.DOUYIN -> if (isDark) Color(0xFF22D3EE) else Color(0xFF1E293B)
    ShoppingPlatform.OTHER -> if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
}

fun statusColor(status: OrderStatus, colors: LinearColors = LinearDarkColors): Color = when (status) {
    OrderStatus.SHIPPING -> colors.blue
    OrderStatus.PENDING_PICKUP -> colors.amber
    OrderStatus.DELIVERED -> colors.mint
    OrderStatus.TO_PAY -> colors.rose
    OrderStatus.TO_SHIP -> colors.amber
    OrderStatus.AFTER_SALE -> colors.violet
    OrderStatus.REFUNDED -> colors.teal
    OrderStatus.CANCELED -> colors.mutedInk
}

@Composable
fun ShoppingHubTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit,
) {
    val target = if (darkTheme) LinearDarkColors else LinearLightColors
    val animSpec = tween<Color>(durationMillis = 240)

    val canvasBg by animateColorAsState(target.canvasBg, animSpec, label = "canvasBg")
    val surface by animateColorAsState(target.surface, animSpec, label = "surface")
    val surfaceElevated by animateColorAsState(target.surfaceElevated, animSpec, label = "surfaceElevated")
    val surfaceSubtle by animateColorAsState(target.surfaceSubtle, animSpec, label = "surfaceSubtle")
    val surfacePressed by animateColorAsState(target.surfacePressed, animSpec, label = "surfacePressed")
    val chromeBg by animateColorAsState(target.chromeBg, animSpec, label = "chromeBg")
    val glassBg by animateColorAsState(target.glassBg, animSpec, label = "glassBg")
    val sheetBg by animateColorAsState(target.sheetBg, animSpec, label = "sheetBg")
    val groupedRowBg by animateColorAsState(target.groupedRowBg, animSpec, label = "groupedRowBg")
    val ink by animateColorAsState(target.ink, animSpec, label = "ink")
    val secondaryInk by animateColorAsState(target.secondaryInk, animSpec, label = "secondaryInk")
    val mutedInk by animateColorAsState(target.mutedInk, animSpec, label = "mutedInk")
    val pickupBg by animateColorAsState(target.pickupBg, animSpec, label = "pickupBg")
    val pickupItemBg by animateColorAsState(target.pickupItemBg, animSpec, label = "pickupItemBg")

    val animatedColors = target.copy(
        canvasBg = canvasBg,
        surface = surface,
        surfaceElevated = surfaceElevated,
        surfaceSubtle = surfaceSubtle,
        surfacePressed = surfacePressed,
        chromeBg = chromeBg,
        glassBg = glassBg,
        sheetBg = sheetBg,
        groupedRowBg = groupedRowBg,
        ink = ink,
        secondaryInk = secondaryInk,
        mutedInk = mutedInk,
        pickupBg = pickupBg,
        pickupItemBg = pickupItemBg,
    )

    val materialScheme = if (darkTheme) {
        darkColorScheme(
            primary = animatedColors.accentBright,
            onPrimary = Color.White,
            primaryContainer = animatedColors.accentGlow,
            onPrimaryContainer = animatedColors.ink,
            secondary = animatedColors.mint,
            onSecondary = Color(0xFF062318),
            secondaryContainer = animatedColors.mint.copy(alpha = 0.16f),
            onSecondaryContainer = animatedColors.ink,
            background = animatedColors.canvasBg,
            onBackground = animatedColors.ink,
            surface = animatedColors.surface,
            onSurface = animatedColors.ink,
            surfaceVariant = animatedColors.surfaceElevated,
            onSurfaceVariant = animatedColors.mutedInk,
            surfaceContainer = animatedColors.surfaceElevated,
            surfaceContainerHigh = animatedColors.surfaceElevated,
            surfaceContainerHighest = animatedColors.surfacePressed,
            surfaceContainerLow = animatedColors.surface,
            surfaceContainerLowest = animatedColors.canvasBg,
            outline = animatedColors.borderStrong,
            outlineVariant = animatedColors.border,
            error = animatedColors.rose,
        )
    } else {
        lightColorScheme(
            primary = animatedColors.accent,
            onPrimary = Color.White,
            primaryContainer = animatedColors.accentGlow,
            onPrimaryContainer = animatedColors.ink,
            secondary = animatedColors.mint,
            onSecondary = Color.White,
            secondaryContainer = animatedColors.mint.copy(alpha = 0.14f),
            onSecondaryContainer = animatedColors.ink,
            background = animatedColors.canvasBg,
            onBackground = animatedColors.ink,
            surface = animatedColors.surface,
            onSurface = animatedColors.ink,
            surfaceVariant = animatedColors.surfaceSubtle,
            onSurfaceVariant = animatedColors.mutedInk,
            surfaceContainer = animatedColors.surfaceElevated,
            surfaceContainerHigh = animatedColors.surfaceElevated,
            surfaceContainerHighest = animatedColors.surfacePressed,
            surfaceContainerLow = animatedColors.surface,
            surfaceContainerLowest = animatedColors.canvasBg,
            outline = animatedColors.borderStrong,
            outlineVariant = animatedColors.border,
            error = animatedColors.rose,
        )
    }

    CompositionLocalProvider(LocalLinearColors provides animatedColors) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = LinearTypography,
            content = content,
        )
    }
}
