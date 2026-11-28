package com.example.shoppinghub.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.example.shoppinghub.data.model.OrderStatus
import com.example.shoppinghub.data.model.ShoppingPlatform

object AppColors {
    val CanvasBg = Color(0xFFF1F5F9)
    val Ink = Color(0xFF0F172A)
    val SecondaryInk = Color(0xFF334155)
    val MutedInk = Color(0xFF64748B)
    val SurfaceTint = CanvasBg
    val CardWhite = Color.White
    val CardBorder = Color(0xFFE2E8F0)
    val DividerLight = Color(0xFFF1F5F9)
    val LogisticsTint = Color(0xFFF8FAFC)
    val HeroStart = Color(0xFF0F172A)
    val HeroEnd = Color(0xFF1E3A8A)
    val Mint = Color(0xFF059669)
    val Amber = Color(0xFFD97706)
    val Rose = Color(0xFFE11D48)
    val Blue = Color(0xFF2563EB)
    val Violet = Color(0xFF7C3AED)
    val Teal = Color(0xFF0D9488)
    val PickupBg = Color(0xFFFFFBEB)
    val PickupBorder = Color(0xFFFDE68A)
}

const val TABULAR_NUMS_FEATURE = "tnum"
val TabularNumberStyle = TextStyle(fontFeatureSettings = TABULAR_NUMS_FEATURE)

private val LightColorScheme = lightColorScheme(
    primary = AppColors.Blue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = AppColors.Ink,
    secondary = AppColors.Mint,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = AppColors.Ink,
    background = AppColors.CanvasBg,
    onBackground = AppColors.Ink,
    surface = AppColors.CardWhite,
    onSurface = AppColors.Ink,
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = AppColors.MutedInk,
    outline = AppColors.CardBorder,
)

fun platformColor(platform: ShoppingPlatform): Color = when (platform) {
    ShoppingPlatform.JD -> Color(0xFFE53935)
    ShoppingPlatform.PDD -> Color(0xFFE35C3E)
    ShoppingPlatform.TAOBAO -> Color(0xFFFF6A00)
    ShoppingPlatform.TMALL -> Color(0xFFE53975)
    ShoppingPlatform.DOUYIN -> Color(0xFF1E293B)
}

fun statusColor(status: OrderStatus): Color = when (status) {
    OrderStatus.SHIPPING -> AppColors.Blue
    OrderStatus.DELIVERED -> AppColors.Mint
    OrderStatus.TO_PAY -> AppColors.Rose
    OrderStatus.TO_SHIP -> AppColors.Amber
    OrderStatus.AFTER_SALE -> AppColors.Violet
    OrderStatus.REFUNDED -> AppColors.Teal
    OrderStatus.CANCELED -> AppColors.MutedInk
}

@Composable
fun ShoppingHubTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        content = content,
    )
}
