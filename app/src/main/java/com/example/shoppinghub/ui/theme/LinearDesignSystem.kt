package com.example.shoppinghub.ui.theme

import android.content.Context
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Linear × Apple 融合语义色板，包含精密发丝边框、液态玻璃表面、底部抽屉与分组行表面层级。
 */
@Immutable
data class LinearColors(
    val isDark: Boolean,
    val canvasBg: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceSubtle: Color,
    val surfacePressed: Color,
    val chromeBg: Color,
    val glassBg: Color,
    val glassHighlight: Color,
    val sheetBg: Color,
    val groupedRowBg: Color,
    val border: Color,
    val borderTopHighlight: Color,
    val borderStrong: Color,
    val divider: Color,
    val ink: Color,
    val secondaryInk: Color,
    val mutedInk: Color,
    val subtleInk: Color,
    val accent: Color,
    val accentBright: Color,
    val accentGlow: Color,
    val mint: Color,
    val amber: Color,
    val rose: Color,
    val blue: Color,
    val violet: Color,
    val teal: Color,
    val pickupBg: Color,
    val pickupBorder: Color,
    val pickupItemBg: Color,
)

val LinearDarkColors = LinearColors(
    isDark = true,
    canvasBg = Color(0xFF08090A),
    surface = Color(0xFF111216),
    surfaceElevated = Color(0xFF17181E),
    surfaceSubtle = Color(0xFF121319),
    surfacePressed = Color(0xFF1E2029),
    chromeBg = Color(0xEB0B0C10),
    glassBg = Color(0xCC15171F),
    glassHighlight = Color(0x38FFFFFF),
    sheetBg = Color(0xFF13151B),
    groupedRowBg = Color(0xFF15171E),
    border = Color(0x14FFFFFF),
    borderTopHighlight = Color(0x28FFFFFF),
    borderStrong = Color(0x2EFFFFFF),
    divider = Color(0x10FFFFFF),
    ink = Color(0xFFF7F8F8),
    secondaryInk = Color(0xFFC2C6CE),
    mutedInk = Color(0xFF8A8F98),
    subtleInk = Color(0xFF5F646D),
    accent = Color(0xFF5E6AD2),
    accentBright = Color(0xFF7C85F2),
    accentGlow = Color(0x335E6AD2),
    mint = Color(0xFF34D399),
    amber = Color(0xFFF59E0B),
    rose = Color(0xFFF43F5E),
    blue = Color(0xFF60A5FA),
    violet = Color(0xFFA78BFA),
    teal = Color(0xFF2DD4BF),
    pickupBg = Color(0xFF17130A),
    pickupBorder = Color(0x4DF59E0B),
    pickupItemBg = Color(0xFF1D180E),
)

val LinearLightColors = LinearColors(
    isDark = false,
    canvasBg = Color(0xFFF5F6F8),
    surface = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF0F2F6),
    surfacePressed = Color(0xFFE7EAF1),
    chromeBg = Color(0xEBFFFFFF),
    glassBg = Color(0xDBFFFFFF),
    glassHighlight = Color(0xCCFFFFFF),
    sheetBg = Color(0xFFFDFDFE),
    groupedRowBg = Color(0xFFFFFFFF),
    border = Color(0x140F172A),
    borderTopHighlight = Color(0x240F172A),
    borderStrong = Color(0x290F172A),
    divider = Color(0x0D0F172A),
    ink = Color(0xFF0E1116),
    secondaryInk = Color(0xFF374151),
    mutedInk = Color(0xFF64748B),
    subtleInk = Color(0xFF94A3B8),
    accent = Color(0xFF5E6AD2),
    accentBright = Color(0xFF4F5BD5),
    accentGlow = Color(0x1A5E6AD2),
    mint = Color(0xFF059669),
    amber = Color(0xFFD97706),
    rose = Color(0xFFE11D48),
    blue = Color(0xFF2563EB),
    violet = Color(0xFF7C3AED),
    teal = Color(0xFF0D9488),
    pickupBg = Color(0xFFFFFBEB),
    pickupBorder = Color(0xFFFDE68A),
    pickupItemBg = Color(0xFFFFFFFF),
)

/**
 * Linear × Apple 温润超椭圆圆角阶梯与流体弹簧动画规格。
 */
object LinearTokens {
    val HeroRadius: Dp = 24.dp
    val CardRadius: Dp = 18.dp
    val SheetRadius: Dp = 26.dp
    val InnerRadius: Dp = 13.dp
    val ChipRadius: Dp = 999.dp
    val ButtonRadius: Dp = 12.dp

    val SpringBouncy = spring<Float>(
        dampingRatio = 0.65f,
        stiffness = 480f,
    )

    val SpringSnappy = spring<Float>(
        dampingRatio = 0.78f,
        stiffness = 560f,
    )

    val AppleFluidSpring = spring<Float>(
        dampingRatio = 0.74f,
        stiffness = 380f,
    )

    val SpringSmooth = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )
}

/**
 * 构造 Linear 纵向渐变发丝高光边框（顶边微亮、底边沉稳）。
 */
fun linearBevelBorder(
    colors: LinearColors,
    accentBorder: Color? = null,
    width: Dp = 1.dp,
): BorderStroke {
    val brush = if (accentBorder != null) {
        Brush.verticalGradient(
            listOf(
                accentBorder.copy(alpha = 0.7f),
                accentBorder.copy(alpha = 0.28f),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                colors.borderTopHighlight,
                colors.border,
            ),
        )
    }
    return BorderStroke(width, brush)
}

/**
 * 构造 Apple Liquid Glass 135° 斜向镜面高光玻璃描边（左上亮边 -> 通透中段 -> 右下收敛）。
 */
fun appleGlassBorder(
    colors: LinearColors,
    accentBorder: Color? = null,
    width: Dp = 1.dp,
): BorderStroke {
    val brush = if (accentBorder != null) {
        Brush.linearGradient(
            colors = listOf(
                accentBorder.copy(alpha = 0.78f),
                accentBorder.copy(alpha = 0.34f),
                accentBorder.copy(alpha = 0.52f),
            ),
            start = Offset.Zero,
            end = Offset(480f, 480f),
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                colors.glassHighlight,
                colors.border,
                colors.borderTopHighlight.copy(alpha = 0.45f),
            ),
            start = Offset.Zero,
            end = Offset(480f, 480f),
        )
    }
    return BorderStroke(width, brush)
}

/**
 * 原生触觉反馈工具，提供类似 Taptic Engine 的细腻刻度、确认与轻击手感。
 */
object LinearHaptics {
    fun tick(view: View) {
        runCatching { view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    }

    fun confirm(view: View) {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.VIRTUAL_KEY
        }
        runCatching { view.performHapticFeedback(code) }
    }

    fun impact(view: View) {
        runCatching { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
    }
}

/**
 * 本地持久化深/浅主题偏好，默认开启 Linear Dark。
 */
object LinearThemePrefs {
    private const val PREFS_NAME = "shoppinghub_ui_prefs"
    private const val KEY_IS_DARK_THEME = "is_dark_theme"
    private const val KEY_SPLASH_ANIM_ENABLED = "is_splash_anim_enabled"

    fun isDarkTheme(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_IS_DARK_THEME, true)
    }

    fun setDarkTheme(context: Context, isDark: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_IS_DARK_THEME, isDark).apply()
    }

    fun isSplashAnimEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_SPLASH_ANIM_ENABLED, true)
    }

    fun setSplashAnimEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_SPLASH_ANIM_ENABLED, enabled).apply()
    }
}
