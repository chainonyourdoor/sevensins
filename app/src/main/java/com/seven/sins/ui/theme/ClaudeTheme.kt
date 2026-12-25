package com.seven.sins.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.seven.sins.R
import com.seven.sins.engine.ColorPalette
import com.seven.sins.engine.FontChoice
import com.seven.sins.engine.ThemeMode

/**
 * Material 3 Expressive (Android 15/16 Monet / Tonal Spot) color system.
 * Uses borderless tonal surface hierarchy + soft pastel primaries + optional live
 * system Dynamic Color (Monet) on Android 12+.
 */
@Immutable
data class ClaudeColors(
    val isDark: Boolean,
    val bgPrimary: Color,          // M3 surface
    val bgSecondary: Color,        // M3 surfaceContainerLow
    val bgSurface: Color,          // M3 surfaceContainer (main segmented card fill)
    val bgElevated: Color,         // M3 surfaceContainerHigh
    val bgHover: Color,            // M3 surfaceContainerHighest
    val borderSubtle: Color,       // M3 outlineVariant (used sparingly for dividers)
    val borderDefault: Color,      // M3 outline
    val textPrimary: Color,        // M3 onSurface
    val textSecondary: Color,      // M3 onSurfaceVariant
    val textTertiary: Color,       // M3 outline / muted hint
    val accent: Color,             // M3 primary (soft pastel in dark, calm deep in light)
    val accentPressed: Color,      // M3 primaryContainer
    val accentSurface: Color,      // M3 primaryContainer (soft tonal badge/card fill)
    val onAccent: Color,           // M3 onPrimary
    val accentSecondary: Color,    // M3 secondary / muted companion
    val heroContainer: Color,      // M3 primaryContainer (hero status card)
    val onHeroContainer: Color,    // M3 onPrimaryContainer
    val success: Color,
    val warning: Color,
    val danger: Color,
    val info: Color,
    val codeBg: Color,
    val codeHeaderBg: Color,
    val inlineCodeBg: Color,
    val inlineCodeText: Color,
    val userBubbleBg: Color,       // M3 secondaryContainer
    val userBubbleText: Color,     // M3 onSecondaryContainer
    val scrim: Color
)

// 01 · Periwinkle Monet (Default M3 Expressive · Tonal Spot)
val PeriwinkleDarkColors = ClaudeColors(
    isDark = true,
    bgPrimary = Color(0xFF111318),
    bgSecondary = Color(0xFF191B21),
    bgSurface = Color(0xFF1F2128),
    bgElevated = Color(0xFF272A32),
    bgHover = Color(0xFF313540),
    borderSubtle = Color(0xFF2C2F39),
    borderDefault = Color(0xFF424654),
    textPrimary = Color(0xFFE3E5EC),
    textSecondary = Color(0xFFA6ABB9),
    textTertiary = Color(0xFF767B89),
    accent = Color(0xFFB8C6F0),
    accentPressed = Color(0xFFA4B5E8),
    accentSurface = Color(0xFF394668),
    onAccent = Color(0xFF212E4F),
    accentSecondary = Color(0xFF9EAAC9),
    heroContainer = Color(0xFF394668),
    onHeroContainer = Color(0xFFDCE3FC),
    success = Color(0xFF8CC4A3),
    warning = Color(0xFFDFC086),
    danger = Color(0xFFE09898),
    info = Color(0xFFB8C6F0),
    codeBg = Color(0xFF17191F),
    codeHeaderBg = Color(0xFF23262F),
    inlineCodeBg = Color(0xFF272A34),
    inlineCodeText = Color(0xFFC5D1F5),
    userBubbleBg = Color(0xFF39445E),
    userBubbleText = Color(0xFFDCE3F8),
    scrim = Color(0x99000000)
)

val PeriwinkleLightColors = ClaudeColors(
    isDark = false,
    bgPrimary = Color(0xFFF9F9FF),
    bgSecondary = Color(0xFFF3F3FA),
    bgSurface = Color(0xFFEDEEF6),
    bgElevated = Color(0xFFE5E7F0),
    bgHover = Color(0xFFDDE0EC),
    borderSubtle = Color(0xFFDCE0EC),
    borderDefault = Color(0xFFC2C6D6),
    textPrimary = Color(0xFF1A1B21),
    textSecondary = Color(0xFF45464F),
    textTertiary = Color(0xFF757780),
    accent = Color(0xFF475A8B),
    accentPressed = Color(0xFF394A76),
    accentSurface = Color(0xFFDAE2FF),
    onAccent = Color(0xFFFFFFFF),
    accentSecondary = Color(0xFF5A6582),
    heroContainer = Color(0xFFDAE2FF),
    onHeroContainer = Color(0xFF1D2F5E),
    success = Color(0xFF2E6B4B),
    warning = Color(0xFF7D5F24),
    danger = Color(0xFF9E3E3E),
    info = Color(0xFF475A8B),
    codeBg = Color(0xFFF1F2F9),
    codeHeaderBg = Color(0xFFE5E7F0),
    inlineCodeBg = Color(0xFFE3E7F5),
    inlineCodeText = Color(0xFF364875),
    userBubbleBg = Color(0xFFDDE2F2),
    userBubbleText = Color(0xFF222C45),
    scrim = Color(0x66000000)
)

// 02 · Sage Monet
val SageDarkColors = ClaudeColors(
    isDark = true,
    bgPrimary = Color(0xFF111412),
    bgSecondary = Color(0xFF181C19),
    bgSurface = Color(0xFF1D221F),
    bgElevated = Color(0xFF252B27),
    bgHover = Color(0xFF303732),
    borderSubtle = Color(0xFF2A312C),
    borderDefault = Color(0xFF3F4942),
    textPrimary = Color(0xFFE1E5E2),
    textSecondary = Color(0xFFA2ACA5),
    textTertiary = Color(0xFF737D76),
    accent = Color(0xFFA8CEB6),
    accentPressed = Color(0xFF93BEA3),
    accentSurface = Color(0xFF2E4739),
    onAccent = Color(0xFF153423),
    accentSecondary = Color(0xFF95AFA0),
    heroContainer = Color(0xFF2E4739),
    onHeroContainer = Color(0xFFC8EAD4),
    success = Color(0xFF92CFA9),
    warning = Color(0xFFDFC286),
    danger = Color(0xFFDF9A9A),
    info = Color(0xFFA8CEB6),
    codeBg = Color(0xFF161A17),
    codeHeaderBg = Color(0xFF212723),
    inlineCodeBg = Color(0xFF252D28),
    inlineCodeText = Color(0xFFBBDAC6),
    userBubbleBg = Color(0xFF324339),
    userBubbleText = Color(0xFFD0E5D7),
    scrim = Color(0x99000000)
)

val SageLightColors = ClaudeColors(
    isDark = false,
    bgPrimary = Color(0xFFF6FBF7),
    bgSecondary = Color(0xFFF0F5F1),
    bgSurface = Color(0xFFEAEFE9),
    bgElevated = Color(0xFFE2E9E3),
    bgHover = Color(0xFFD9E1DA),
    borderSubtle = Color(0xFFD7E0D9),
    borderDefault = Color(0xFFBAC6BD),
    textPrimary = Color(0xFF181D1A),
    textSecondary = Color(0xFF414943),
    textTertiary = Color(0xFF717973),
    accent = Color(0xFF3B664E),
    accentPressed = Color(0xFF2E543F),
    accentSurface = Color(0xFFC4ECD3),
    onAccent = Color(0xFFFFFFFF),
    accentSecondary = Color(0xFF536B5D),
    heroContainer = Color(0xFFC4ECD3),
    onHeroContainer = Color(0xFF113824),
    success = Color(0xFF2D6B4A),
    warning = Color(0xFF7D5F24),
    danger = Color(0xFF9E3E3E),
    info = Color(0xFF3B664E),
    codeBg = Color(0xFFEEF3EF),
    codeHeaderBg = Color(0xFFE2E9E3),
    inlineCodeBg = Color(0xFFDDEAE1),
    inlineCodeText = Color(0xFF2A523B),
    userBubbleBg = Color(0xFFD4E5D9),
    userBubbleText = Color(0xFF22382B),
    scrim = Color(0x66000000)
)

// 03 · Sand Monet
val SandDarkColors = ClaudeColors(
    isDark = true,
    bgPrimary = Color(0xFF141311),
    bgSecondary = Color(0xFF1B1917),
    bgSurface = Color(0xFF211F1C),
    bgElevated = Color(0xFF2A2723),
    bgHover = Color(0xFF35312C),
    borderSubtle = Color(0xFF302D28),
    borderDefault = Color(0xFF48433C),
    textPrimary = Color(0xFFE6E2DC),
    textSecondary = Color(0xFFAEA79E),
    textTertiary = Color(0xFF7D766E),
    accent = Color(0xFFD8C4AA),
    accentPressed = Color(0xFFC7B093),
    accentSurface = Color(0xFF4B3F31),
    onAccent = Color(0xFF382C1D),
    accentSecondary = Color(0xFFB5A796),
    heroContainer = Color(0xFF4B3F31),
    onHeroContainer = Color(0xFFF1E1CB),
    success = Color(0xFF9AC2A2),
    warning = Color(0xFFE0C086),
    danger = Color(0xFFDF9A94),
    info = Color(0xFFD8C4AA),
    codeBg = Color(0xFF191715),
    codeHeaderBg = Color(0xFF25221E),
    inlineCodeBg = Color(0xFF2C2824),
    inlineCodeText = Color(0xFFE2D2BC),
    userBubbleBg = Color(0xFF453D34),
    userBubbleText = Color(0xFFEAE0D4),
    scrim = Color(0x99000000)
)

val SandLightColors = ClaudeColors(
    isDark = false,
    bgPrimary = Color(0xFFFCF9F4),
    bgSecondary = Color(0xFFF6F2EC),
    bgSurface = Color(0xFFEFEBE4),
    bgElevated = Color(0xFFE8E3DB),
    bgHover = Color(0xFFE0D9D0),
    borderSubtle = Color(0xFFE0DAD0),
    borderDefault = Color(0xFFC6BEB3),
    textPrimary = Color(0xFF1E1B18),
    textSecondary = Color(0xFF4C463F),
    textTertiary = Color(0xFF7C756C),
    accent = Color(0xFF6E5B43),
    accentPressed = Color(0xFF5A4934),
    accentSurface = Color(0xFFF2DEC5),
    onAccent = Color(0xFFFFFFFF),
    accentSecondary = Color(0xFF7C6E5D),
    heroContainer = Color(0xFFF2DEC5),
    onHeroContainer = Color(0xFF342716),
    success = Color(0xFF3A6B4A),
    warning = Color(0xFF805E22),
    danger = Color(0xFF9E403B),
    info = Color(0xFF6E5B43),
    codeBg = Color(0xFFF3EFE8),
    codeHeaderBg = Color(0xFFE8E3DA),
    inlineCodeBg = Color(0xFFEAE3D8),
    inlineCodeText = Color(0xFF554530),
    userBubbleBg = Color(0xFFE8DED1),
    userBubbleText = Color(0xFF3A3126),
    scrim = Color(0x66000000)
)

// 04 · Dusk Mauve
val MauveDarkColors = ClaudeColors(
    isDark = true,
    bgPrimary = Color(0xFF141214),
    bgSecondary = Color(0xFF1B181B),
    bgSurface = Color(0xFF211E21),
    bgElevated = Color(0xFF2A262A),
    bgHover = Color(0xFF353035),
    borderSubtle = Color(0xFF302B30),
    borderDefault = Color(0xFF484148),
    textPrimary = Color(0xFFE6E1E5),
    textSecondary = Color(0xFFABA3AA),
    textTertiary = Color(0xFF7B737A),
    accent = Color(0xFFD9BCD1),
    accentPressed = Color(0xFFC8A6BF),
    accentSurface = Color(0xFF4B3846),
    onAccent = Color(0xFF3D2537),
    accentSecondary = Color(0xFFB5A3B1),
    heroContainer = Color(0xFF4B3846),
    onHeroContainer = Color(0xFFF2DCEB),
    success = Color(0xFF95C3A8),
    warning = Color(0xFFDFC08A),
    danger = Color(0xFFE0979F),
    info = Color(0xFFD9BCD1),
    codeBg = Color(0xFF191619),
    codeHeaderBg = Color(0xFF252125),
    inlineCodeBg = Color(0xFF2C262B),
    inlineCodeText = Color(0xFFE4CCDD),
    userBubbleBg = Color(0xFF433841),
    userBubbleText = Color(0xFFE9DCE6),
    scrim = Color(0x99000000)
)

val MauveLightColors = ClaudeColors(
    isDark = false,
    bgPrimary = Color(0xFFFDF8FB),
    bgSecondary = Color(0xFFF6F1F4),
    bgSurface = Color(0xFFF0EBEF),
    bgElevated = Color(0xFFE9E3E7),
    bgHover = Color(0xFFE0D9DE),
    borderSubtle = Color(0xFFE2DAE0),
    borderDefault = Color(0xFFC7BCC4),
    textPrimary = Color(0xFF1E1A1D),
    textSecondary = Color(0xFF4B4449),
    textTertiary = Color(0xFF7B7379),
    accent = Color(0xFF6D5166),
    accentPressed = Color(0xFF5A4054),
    accentSurface = Color(0xFFF2D9EB),
    onAccent = Color(0xFFFFFFFF),
    accentSecondary = Color(0xFF786272),
    heroContainer = Color(0xFFF2D9EB),
    onHeroContainer = Color(0xFF351E30),
    success = Color(0xFF336B4E),
    warning = Color(0xFF7D5E24),
    danger = Color(0xFF9E3E48),
    info = Color(0xFF6D5166),
    codeBg = Color(0xFFF4EEF2),
    codeHeaderBg = Color(0xFFE9E2E7),
    inlineCodeBg = Color(0xFFECE2E9),
    inlineCodeText = Color(0xFF573C50),
    userBubbleBg = Color(0xFFE8DCE5),
    userBubbleText = Color(0xFF3A2D37),
    scrim = Color(0x66000000)
)

// 05 · Monochrome Tonal
val NeutralDarkColors = ClaudeColors(
    isDark = true,
    bgPrimary = Color(0xFF121212),
    bgSecondary = Color(0xFF1A1A1A),
    bgSurface = Color(0xFF202020),
    bgElevated = Color(0xFF292929),
    bgHover = Color(0xFF333333),
    borderSubtle = Color(0xFF2E2E2E),
    borderDefault = Color(0xFF454545),
    textPrimary = Color(0xFFE4E4E4),
    textSecondary = Color(0xFFA3A3A3),
    textTertiary = Color(0xFF737373),
    accent = Color(0xFFD4D4D4),
    accentPressed = Color(0xFFC0C0C0),
    accentSurface = Color(0xFF383838),
    onAccent = Color(0xFF1D1D1D),
    accentSecondary = Color(0xFFA8A8A8),
    heroContainer = Color(0xFF383838),
    onHeroContainer = Color(0xFFECECEC),
    success = Color(0xFF8EC2A2),
    warning = Color(0xFFD9BC84),
    danger = Color(0xFFD99494),
    info = Color(0xFFD4D4D4),
    codeBg = Color(0xFF171717),
    codeHeaderBg = Color(0xFF242424),
    inlineCodeBg = Color(0xFF2A2A2A),
    inlineCodeText = Color(0xFFDCDCDC),
    userBubbleBg = Color(0xFF333333),
    userBubbleText = Color(0xFFE2E2E2),
    scrim = Color(0x99000000)
)

val NeutralLightColors = ClaudeColors(
    isDark = false,
    bgPrimary = Color(0xFFFAFAFA),
    bgSecondary = Color(0xFFF4F4F4),
    bgSurface = Color(0xFFEEEEEE),
    bgElevated = Color(0xFFE7E7E7),
    bgHover = Color(0xFFDFDFDF),
    borderSubtle = Color(0xFFE0E0E0),
    borderDefault = Color(0xFFC4C4C4),
    textPrimary = Color(0xFF1A1A1A),
    textSecondary = Color(0xFF525252),
    textTertiary = Color(0xFF7D7D7D),
    accent = Color(0xFF333333),
    accentPressed = Color(0xFF222222),
    accentSurface = Color(0xFFDFDFDF),
    onAccent = Color(0xFFFFFFFF),
    accentSecondary = Color(0xFF5C5C5C),
    heroContainer = Color(0xFFDFDFDF),
    onHeroContainer = Color(0xFF181818),
    success = Color(0xFF336B4D),
    warning = Color(0xFF7D5F24),
    danger = Color(0xFF9E3E3E),
    info = Color(0xFF333333),
    codeBg = Color(0xFFF2F2F2),
    codeHeaderBg = Color(0xFFE6E6E6),
    inlineCodeBg = Color(0xFFE8E8E8),
    inlineCodeText = Color(0xFF2B2B2B),
    userBubbleBg = Color(0xFFE4E4E4),
    userBubbleText = Color(0xFF242424),
    scrim = Color(0x66000000)
)

val ClaudeDarkColors = PeriwinkleDarkColors
val ClaudeLightColors = PeriwinkleLightColors

private fun resolveStaticPalette(palette: ColorPalette, isDark: Boolean): ClaudeColors = when (palette) {
    ColorPalette.PERIWINKLE -> if (isDark) PeriwinkleDarkColors else PeriwinkleLightColors
    ColorPalette.SAGE -> if (isDark) SageDarkColors else SageLightColors
    ColorPalette.SAND -> if (isDark) SandDarkColors else SandLightColors
    ColorPalette.MAUVE -> if (isDark) MauveDarkColors else MauveLightColors
    ColorPalette.NEUTRAL -> if (isDark) NeutralDarkColors else NeutralLightColors
}

private fun fromDynamicScheme(scheme: ColorScheme, isDark: Boolean): ClaudeColors {
    val semBase = if (isDark) PeriwinkleDarkColors else PeriwinkleLightColors
    return ClaudeColors(
        isDark = isDark,
        bgPrimary = scheme.surface,
        bgSecondary = scheme.surfaceContainerLow,
        bgSurface = scheme.surfaceContainer,
        bgElevated = scheme.surfaceContainerHigh,
        bgHover = scheme.surfaceContainerHighest,
        borderSubtle = scheme.outlineVariant,
        borderDefault = scheme.outline,
        textPrimary = scheme.onSurface,
        textSecondary = scheme.onSurfaceVariant,
        textTertiary = scheme.onSurfaceVariant.copy(alpha = 0.72f),
        accent = scheme.primary,
        accentPressed = scheme.primary.copy(alpha = 0.85f),
        accentSurface = scheme.primaryContainer,
        onAccent = scheme.onPrimary,
        accentSecondary = scheme.secondary,
        heroContainer = scheme.primaryContainer,
        onHeroContainer = scheme.onPrimaryContainer,
        success = semBase.success,
        warning = semBase.warning,
        danger = scheme.error,
        info = scheme.primary,
        codeBg = scheme.surfaceContainerLow,
        codeHeaderBg = scheme.surfaceContainerHigh,
        inlineCodeBg = scheme.surfaceContainerHigh,
        inlineCodeText = scheme.primary,
        userBubbleBg = scheme.secondaryContainer,
        userBubbleText = scheme.onSecondaryContainer,
        scrim = if (isDark) Color(0x99000000) else Color(0x66000000)
    )
}

/**
 * Material 3 Expressive segmented list item shape (outer 20dp, inner touching 5dp).
 */
fun m3SegmentedShape(index: Int, count: Int): RoundedCornerShape {
    if (count <= 1) return RoundedCornerShape(20.dp)
    return when (index) {
        0 -> RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomStart = 5.dp, bottomEnd = 5.dp)
        count - 1 -> RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 20.dp, bottomEnd = 20.dp)
        else -> RoundedCornerShape(5.dp)
    }
}

/**
 * Native Material 3 Expressive Switch with Check / Close icon inside the thumb
 * (matching Android 15/16 & BakaSU Theme settings).
 */
@Composable
fun M3ExpressiveSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalClaudeColors.current
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
        thumbContent = {
            Icon(
                imageVector = if (checked) Icons.Rounded.Check else Icons.Rounded.Close,
                contentDescription = null,
                modifier = Modifier.size(if (checked) 15.dp else 13.dp)
            )
        },
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.onAccent,
            checkedTrackColor = colors.accent,
            checkedIconColor = colors.accent,
            uncheckedThumbColor = colors.textTertiary,
            uncheckedTrackColor = colors.bgElevated,
            uncheckedBorderColor = colors.borderDefault,
            uncheckedIconColor = colors.bgSurface
        )
    )
}

val LocalClaudeColors = staticCompositionLocalOf { PeriwinkleDarkColors }
val LocalAppFontFamily = staticCompositionLocalOf<FontFamily> { FontFamily.Default }

@OptIn(ExperimentalTextApi::class)
val AnthropicSansFamily = FontFamily(
    Font(
        resId = R.font.anthropic_sans,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.anthropic_sans,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = R.font.anthropic_sans,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = R.font.anthropic_sans,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    ),
    Font(
        resId = R.font.anthropic_sans_italic,
        weight = FontWeight.Normal,
        style = FontStyle.Italic,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    )
)

@OptIn(ExperimentalTextApi::class)
val AnthropicSerifFamily = FontFamily(
    Font(
        resId = R.font.anthropic_serif,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.anthropic_serif,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = R.font.anthropic_serif,
        weight = FontWeight.SemiBold,
        variationSettings = FontVariation.Settings(FontVariation.weight(600))
    ),
    Font(
        resId = R.font.anthropic_serif,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    ),
    Font(
        resId = R.font.anthropic_serif_italic,
        weight = FontWeight.Normal,
        style = FontStyle.Italic,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    )
)

@OptIn(ExperimentalTextApi::class)
val JetBrainsMonoFamily = FontFamily(
    Font(
        resId = R.font.jetbrains_mono,
        weight = FontWeight.Normal,
        variationSettings = FontVariation.Settings(FontVariation.weight(400))
    ),
    Font(
        resId = R.font.jetbrains_mono,
        weight = FontWeight.Medium,
        variationSettings = FontVariation.Settings(FontVariation.weight(500))
    ),
    Font(
        resId = R.font.jetbrains_mono,
        weight = FontWeight.Bold,
        variationSettings = FontVariation.Settings(FontVariation.weight(700))
    )
)

fun resolveFontFamily(choice: FontChoice): FontFamily = when (choice) {
    FontChoice.SYSTEM -> FontFamily.Default
    FontChoice.SANS -> AnthropicSansFamily
    FontChoice.SERIF -> AnthropicSerifFamily
}

private fun buildTypography(font: FontFamily) = Typography(
    displaySmall = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 33.sp,
        letterSpacing = (-0.4).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.2).sp
    ),
    titleMedium = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp,
        lineHeight = 23.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelLarge = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontFamily = font,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

@Composable
fun ClaudeTheme(
    themeMode: ThemeMode,
    dynamicColor: Boolean = false,
    colorPalette: ColorPalette = ColorPalette.PERIWINKLE,
    fontChoice: FontChoice = FontChoice.SYSTEM,
    content: @Composable () -> Unit
) {
    val isDark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val (claude, materialScheme) = remember(useDynamic, colorPalette, isDark) {
        if (useDynamic) {
            val dyn = if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            fromDynamicScheme(dyn, isDark) to dyn
        } else {
            val c = resolveStaticPalette(colorPalette, isDark)
            val m = if (isDark) {
                darkColorScheme(
                    primary = c.accent,
                    onPrimary = c.onAccent,
                    primaryContainer = c.heroContainer,
                    onPrimaryContainer = c.onHeroContainer,
                    secondary = c.accentSecondary,
                    secondaryContainer = c.userBubbleBg,
                    onSecondaryContainer = c.userBubbleText,
                    background = c.bgPrimary,
                    onBackground = c.textPrimary,
                    surface = c.bgPrimary,
                    onSurface = c.textPrimary,
                    surfaceContainerLow = c.bgSecondary,
                    surfaceContainer = c.bgSurface,
                    surfaceContainerHigh = c.bgElevated,
                    surfaceContainerHighest = c.bgHover,
                    surfaceVariant = c.bgElevated,
                    onSurfaceVariant = c.textSecondary,
                    outline = c.borderDefault,
                    outlineVariant = c.borderSubtle,
                    error = c.danger
                )
            } else {
                lightColorScheme(
                    primary = c.accent,
                    onPrimary = c.onAccent,
                    primaryContainer = c.heroContainer,
                    onPrimaryContainer = c.onHeroContainer,
                    secondary = c.accentSecondary,
                    secondaryContainer = c.userBubbleBg,
                    onSecondaryContainer = c.userBubbleText,
                    background = c.bgPrimary,
                    onBackground = c.textPrimary,
                    surface = c.bgPrimary,
                    onSurface = c.textPrimary,
                    surfaceContainerLow = c.bgSecondary,
                    surfaceContainer = c.bgSurface,
                    surfaceContainerHigh = c.bgElevated,
                    surfaceContainerHighest = c.bgHover,
                    surfaceVariant = c.bgElevated,
                    onSurfaceVariant = c.textSecondary,
                    outline = c.borderDefault,
                    outlineVariant = c.borderSubtle,
                    error = c.danger
                )
            }
            c to m
        }
    }

    val activeFont = remember(fontChoice) { resolveFontFamily(fontChoice) }
    val typography = remember(activeFont) { buildTypography(activeFont) }

    CompositionLocalProvider(
        LocalClaudeColors provides claude,
        LocalAppFontFamily provides activeFont
    ) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = typography,
            content = content
        )
    }
}
