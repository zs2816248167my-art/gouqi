package com.example.shoppinghub.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform

/** 兼容保留的旧版常量色板，实际新 UI 统一使用 LinearTheme.colors。 */
object AppColors {
    val CanvasBg = LinearDarkColors.canvasBg; val Ink = LinearDarkColors.ink; val SecondaryInk = LinearDarkColors.secondaryInk
    val MutedInk = LinearDarkColors.mutedInk; val SurfaceTint = LinearDarkColors.canvasBg; val CardWhite = LinearDarkColors.surface
    val CardBorder = LinearDarkColors.border; val DividerLight = LinearDarkColors.divider; val LogisticsTint = LinearDarkColors.surfaceSubtle
    val HeroStart = Color(0xFF0D0F18); val HeroEnd = Color(0xFF14172B)
    val Mint = LinearDarkColors.mint; val Amber = LinearDarkColors.amber; val Rose = LinearDarkColors.rose
    val Blue = LinearDarkColors.blue; val Violet = LinearDarkColors.violet; val Teal = LinearDarkColors.teal
    val PickupBg = LinearDarkColors.pickupBg; val PickupBorder = LinearDarkColors.pickupBorder
}

const val TABULAR_NUMS_FEATURE = "tnum"
val TabularNumberStyle = TextStyle(fontFeatureSettings = TABULAR_NUMS_FEATURE)
val LocalLinearColors = staticCompositionLocalOf { LinearDarkColors }

object LinearTheme {
    val colors: LinearColors @Composable @ReadOnlyComposable get() = LocalLinearColors.current
}

private val LinearTypography = Typography(
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    bodyMedium = TextStyle(fontSize = 13.sp, letterSpacing = (-0.1).sp),
    labelMedium = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.sp),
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
    OrderStatus.PENDING_PICKUP, OrderStatus.TO_SHIP -> colors.amber
    OrderStatus.DELIVERED -> colors.mint
    OrderStatus.TO_PAY -> colors.rose
    OrderStatus.AFTER_SALE -> colors.violet
    OrderStatus.REFUNDED -> colors.teal
    OrderStatus.CANCELED -> colors.mutedInk
}

@Composable
fun linearOutlinedFieldColors(colors: LinearColors = LinearTheme.colors): TextFieldColors = OutlinedTextFieldDefaults.colors(
    focusedTextColor = colors.ink, unfocusedTextColor = colors.ink,
    focusedBorderColor = colors.accentBright, unfocusedBorderColor = colors.borderStrong,
    focusedLabelColor = colors.accentBright, unfocusedLabelColor = colors.mutedInk, cursorColor = colors.accentBright,
)

@Composable
fun linearSwitchColors(colors: LinearColors = LinearTheme.colors) = SwitchDefaults.colors(
    checkedThumbColor = Color.White, checkedTrackColor = colors.accent,
    uncheckedThumbColor = colors.mutedInk, uncheckedTrackColor = colors.surfacePressed, uncheckedBorderColor = colors.borderStrong,
)

@Composable
fun ShoppingHubTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    val target = if (darkTheme) LinearDarkColors else LinearLightColors
    val spec = tween<Color>(durationMillis = 240)
    @Composable fun a(color: Color, label: String) = animateColorAsState(color, spec, label = label).value
    val c = target.copy(
        canvasBg = a(target.canvasBg, "canvasBg"), surface = a(target.surface, "surface"),
        surfaceElevated = a(target.surfaceElevated, "surfaceElevated"), surfaceSubtle = a(target.surfaceSubtle, "surfaceSubtle"),
        surfacePressed = a(target.surfacePressed, "surfacePressed"), chromeBg = a(target.chromeBg, "chromeBg"),
        glassBg = a(target.glassBg, "glassBg"), sheetBg = a(target.sheetBg, "sheetBg"),
        groupedRowBg = a(target.groupedRowBg, "groupedRowBg"), ink = a(target.ink, "ink"),
        secondaryInk = a(target.secondaryInk, "secondaryInk"), mutedInk = a(target.mutedInk, "mutedInk"),
        pickupBg = a(target.pickupBg, "pickupBg"), pickupItemBg = a(target.pickupItemBg, "pickupItemBg"),
    )
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = c.accentBright, onPrimary = Color.White, primaryContainer = c.accentGlow, onPrimaryContainer = c.ink,
            secondary = c.mint, onSecondary = Color(0xFF062318), secondaryContainer = c.mint.copy(alpha = 0.16f), onSecondaryContainer = c.ink,
            background = c.canvasBg, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
            surfaceVariant = c.surfaceElevated, onSurfaceVariant = c.mutedInk, surfaceContainer = c.surfaceElevated,
            surfaceContainerHigh = c.surfaceElevated, surfaceContainerHighest = c.surfacePressed, surfaceContainerLow = c.surface,
            surfaceContainerLowest = c.canvasBg, outline = c.borderStrong, outlineVariant = c.border, error = c.rose,
        )
    } else {
        lightColorScheme(
            primary = c.accent, onPrimary = Color.White, primaryContainer = c.accentGlow, onPrimaryContainer = c.ink,
            secondary = c.mint, onSecondary = Color.White, secondaryContainer = c.mint.copy(alpha = 0.14f), onSecondaryContainer = c.ink,
            background = c.canvasBg, onBackground = c.ink, surface = c.surface, onSurface = c.ink,
            surfaceVariant = c.surfaceSubtle, onSurfaceVariant = c.mutedInk, surfaceContainer = c.surfaceElevated,
            surfaceContainerHigh = c.surfaceElevated, surfaceContainerHighest = c.surfacePressed, surfaceContainerLow = c.surface,
            surfaceContainerLowest = c.canvasBg, outline = c.borderStrong, outlineVariant = c.border, error = c.rose,
        )
    }
    CompositionLocalProvider(LocalLinearColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = LinearTypography, content = content)
    }
}
