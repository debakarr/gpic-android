package com.gpic.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle

val LocalGpicDarkTheme = staticCompositionLocalOf { false }

/**
 * Mintday-inspired Pastel Bento color tokens for Light and Dark themes.
 * Preserves high contrast in both modes while harmonizing with Material You dynamic color.
 */
@Immutable
data class GpicBentoColors(
    val canvas: Color,
    // Sage-Mint hero (Library & Upload Telemetry)
    val sageStart: Color,
    val sageEnd: Color,
    val sageInk: Color,
    val sageSubtleInk: Color,
    val sageAccent: Color,
    val sageChipSurface: Color,
    val sageMeterTrack: Color,
    // Sky-Blue rhythm & telemetry (Activity 7-day chart)
    val skyStart: Color,
    val skyEnd: Color,
    val skyCobalt: Color,
    val skyBar: Color,
    val skyBarMuted: Color,
    val skySelectedBar: Color,
    val skySelectedText: Color,
    val skyInk: Color,
    val skySubtleInk: Color,
    val skyHighlightSurface: Color,
    // Warm-Peach camera hero (DJI Camera Import)
    val peachStart: Color,
    val peachEnd: Color,
    val peachInk: Color,
    val peachSubtleInk: Color,
    val peachAccent: Color,
    val peachChipSurface: Color,
    // Primary tactile CTA (Deep Forest Charcoal in Light, Sage-Mint in Dark)
    val ctaContainer: Color,
    val ctaContent: Color,
    val ctaBadgeContainer: Color,
    // Subtle hairline border for pastel bento cards
    val bentoBorder: Color,
) {
    val sageBrush: Brush
        get() = Brush.linearGradient(colors = listOf(sageStart, sageEnd))

    val skyBrush: Brush
        get() = Brush.verticalGradient(colors = listOf(skyStart, skyEnd))

    val peachBrush: Brush
        get() = Brush.linearGradient(colors = listOf(peachStart, peachEnd))

    companion object {
        val current: GpicBentoColors
            @Composable get() = LocalGpicBentoColors.current
    }
}

val GpicBentoLightColors = GpicBentoColors(
    canvas = Color(0xFFF7F8F5),
    sageStart = Color(0xFFD7EBC0),
    sageEnd = Color(0xFFC7E5A4),
    sageInk = Color(0xFF14241E),
    sageSubtleInk = Color(0xFF395243),
    sageAccent = Color(0xFF23663E),
    sageChipSurface = Color(0xB8FFFFFF),
    sageMeterTrack = Color(0x2E14241E),
    skyStart = Color(0xFFD6E8FC),
    skyEnd = Color(0xFFE6F1FD),
    skyCobalt = Color(0xFF3467C4),
    skyBar = Color(0xFF4C7ED9),
    skyBarMuted = Color(0xFF9AC0F0),
    skySelectedBar = Color(0xFFFFFFFF),
    skySelectedText = Color(0xFFFFFFFF),
    skyInk = Color(0xFF112340),
    skySubtleInk = Color(0xFF425E88),
    skyHighlightSurface = Color(0xFFEAF3FE),
    peachStart = Color(0xFFF6DEC9),
    peachEnd = Color(0xFFFBECE0),
    peachInk = Color(0xFF2B1C12),
    peachSubtleInk = Color(0xFF6B4D39),
    peachAccent = Color(0xFFB35B28),
    peachChipSurface = Color(0xC2FFFFFF),
    ctaContainer = Color(0xFF14241E),
    ctaContent = Color(0xFFFFFFFF),
    ctaBadgeContainer = Color(0x2EFFFFFF),
    bentoBorder = Color(0x1614241E),
)

val GpicBentoDarkColors = GpicBentoColors(
    canvas = Color(0xFF0E1411),
    sageStart = Color(0xFF1A261E),
    sageEnd = Color(0xFF223328),
    sageInk = Color(0xFFECF6E8),
    sageSubtleInk = Color(0xFFA9C3B0),
    sageAccent = Color(0xFFA4DF84),
    sageChipSurface = Color(0x24CBE8A8),
    sageMeterTrack = Color(0x33CBE8A8),
    skyStart = Color(0xFF172230),
    skyEnd = Color(0xFF1E2D40),
    skyCobalt = Color(0xFF79AEFF),
    skyBar = Color(0xFF4B76B8),
    skyBarMuted = Color(0xFF2D4669),
    skySelectedBar = Color(0xFFEBF4FF),
    skySelectedText = Color(0xFF102340),
    skyInk = Color(0xFFE8F1FF),
    skySubtleInk = Color(0xFF99B4D8),
    skyHighlightSurface = Color(0xFF1C2B3D),
    peachStart = Color(0xFF2A201A),
    peachEnd = Color(0xFF352820),
    peachInk = Color(0xFFFBECE0),
    peachSubtleInk = Color(0xFFCBB19D),
    peachAccent = Color(0xFFF2AA7C),
    peachChipSurface = Color(0x24F6DEC9),
    ctaContainer = Color(0xFFCBE8A8),
    ctaContent = Color(0xFF14241E),
    ctaBadgeContainer = Color(0x2614241E),
    bentoBorder = Color(0x1FFFFFFF),
)

val LocalGpicBentoColors = staticCompositionLocalOf { GpicBentoLightColors }

/**
 * GPic brand tokens shared across themes (including Material You dynamic mode)
 * for brand progress tracks, primary upload CTAs, verified emerald badges, and subtle hairlines.
 */
object GpicBrandColors {
    val IndigoDeep = Color(0xFF2F2E7A)
    val Indigo = Color(0xFF4F5BD5)
    val Sapphire = Color(0xFF3467C4)
    val SapphireLight = Color(0xFF6BA5F7)
    val Emerald = Color(0xFF23663E)
    val EmeraldBright = Color(0xFF6DD496)

    val BadgeBackdrop = Color(0xB80B1118)
    val BadgeBorder = Color(0x28FFFFFF)

    /** Cobalt-to-sage gradient for active upload progress tracks. */
    val ProgressGradient: Brush = Brush.horizontalGradient(
        colors = listOf(Sapphire, SapphireLight, EmeraldBright),
    )

    /** Deep forest-to-cobalt gradient for primary upload accents. */
    val BrandCtaGradient: Brush = Brush.horizontalGradient(
        colors = listOf(Color(0xFF14241E), Sapphire, Emerald),
    )

    /** Deep indigo-to-teal gradient for brand header accents. */
    val BrandDeepGradient: Brush = Brush.horizontalGradient(
        colors = listOf(IndigoDeep, Sapphire, Emerald),
    )

    @Composable
    fun emeraldAccent(): Color = if (LocalGpicDarkTheme.current) EmeraldBright else Emerald

    @Composable
    fun emeraldContainer(): Color =
        if (LocalGpicDarkTheme.current) Color(0xFF1A2E22) else Color(0xFFD7EBC0)

    @Composable
    fun onEmeraldContainer(): Color =
        if (LocalGpicDarkTheme.current) Color(0xFFCBE8A8) else Color(0xFF14241E)

    @Composable
    fun hairlineBorder(): Color = MaterialTheme.colorScheme.outlineVariant.copy(
        alpha = if (LocalGpicDarkTheme.current) 0.55f else 0.72f,
    )
}

/** Alias brush for brand upload accents and primary progress treatments. */
val GpicBrandGradient: Brush = GpicBrandColors.BrandCtaGradient

/** Enables tabular monospaced figures (`tnum`) so live percentages, speeds, ETAs, and counts never jitter. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFCBE8A8),
    onPrimary = Color(0xFF14241E),
    primaryContainer = Color(0xFF203528),
    onPrimaryContainer = Color(0xFFDDF4C4),
    secondary = Color(0xFF79AEFF),
    onSecondary = Color(0xFF0A2242),
    secondaryContainer = Color(0xFF1B2E47),
    onSecondaryContainer = Color(0xFFD6E8FC),
    tertiary = Color(0xFFF2AA7C),
    onTertiary = Color(0xFF331B0E),
    tertiaryContainer = Color(0xFF3A2920),
    onTertiaryContainer = Color(0xFFFBECE0),
    background = Color(0xFF0E1411),
    surface = Color(0xFF141B17),
    surfaceVariant = Color(0xFF1F2A24),
    surfaceContainerLowest = Color(0xFF0A0F0C),
    surfaceContainerLow = Color(0xFF141B17),
    surfaceContainer = Color(0xFF19221D),
    surfaceContainerHigh = Color(0xFF212D26),
    surfaceContainerHighest = Color(0xFF2B3931),
    onBackground = Color(0xFFECF2EC),
    onSurface = Color(0xFFECF2EC),
    onSurfaceVariant = Color(0xFFA7B8AD),
    outline = Color(0xFF47594E),
    outlineVariant = Color(0xFF2B3A31),
)

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF23663E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD7EBC0),
    onPrimaryContainer = Color(0xFF14241E),
    secondary = Color(0xFF3467C4),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD6E8FC),
    onSecondaryContainer = Color(0xFF112340),
    tertiary = Color(0xFFB35B28),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF6DEC9),
    onTertiaryContainer = Color(0xFF2B1C12),
    background = Color(0xFFF7F8F5),
    surface = Color(0xFFF7F8F5),
    surfaceVariant = Color(0xFFECEFE8),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFDFDFB),
    surfaceContainer = Color(0xFFF1F3EE),
    surfaceContainerHigh = Color(0xFFE9ECE5),
    surfaceContainerHighest = Color(0xFFE0E5DC),
    onBackground = Color(0xFF14241E),
    onSurface = Color(0xFF14241E),
    onSurfaceVariant = Color(0xFF4D5E54),
    outline = Color(0xFF839288),
    outlineVariant = Color(0xFFD5DDD6),
)

@Composable
fun GpicTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Material You wallpaper colors on Android 12+; Mintday pastel bento palette elsewhere.
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    val bentoColors = if (darkTheme) GpicBentoDarkColors else GpicBentoLightColors
    CompositionLocalProvider(
        LocalGpicDarkTheme provides darkTheme,
        LocalGpicBentoColors provides bentoColors,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
