package com.gpic.android.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle

val LocalGpicDarkTheme = staticCompositionLocalOf { false }

/**
 * GPic Nano Banana 3 brand tokens shared across themes (including Material You dynamic mode)
 * for brand progress tracks, primary upload CTAs, verified emerald badges, and subtle hairlines.
 */
object GpicBrandColors {
    val IndigoDeep = Color(0xFF2F2E7A)
    val Indigo = Color(0xFF4F5BD5)
    val Sapphire = Color(0xFF167DBB)
    val SapphireLight = Color(0xFF38BDF8)
    val Emerald = Color(0xFF0E9F9A)
    val EmeraldBright = Color(0xFF2BC09F)

    val BadgeBackdrop = Color(0xB80B1118)
    val BadgeBorder = Color(0x28FFFFFF)

    /** Sapphire-to-emerald gradient for active upload progress tracks. */
    val ProgressGradient: Brush = Brush.horizontalGradient(
        colors = listOf(Sapphire, SapphireLight, EmeraldBright),
    )

    /** Royal-indigo through sapphire to emerald gradient for primary upload CTAs / FABs. */
    val BrandCtaGradient: Brush = Brush.horizontalGradient(
        colors = listOf(Indigo, Sapphire, EmeraldBright),
    )

    /** Deep indigo-to-teal gradient for brand header accents. */
    val BrandDeepGradient: Brush = Brush.horizontalGradient(
        colors = listOf(IndigoDeep, Sapphire, Emerald),
    )

    @Composable
    fun emeraldAccent(): Color = if (LocalGpicDarkTheme.current) EmeraldBright else Emerald

    @Composable
    fun emeraldContainer(): Color =
        if (LocalGpicDarkTheme.current) Color(0xFF10342F) else Color(0xFFDCF6F0)

    @Composable
    fun onEmeraldContainer(): Color =
        if (LocalGpicDarkTheme.current) Color(0xFF9BF2DD) else Color(0xFF0A665E)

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
    primary = GpicBrandColors.SapphireLight,
    onPrimary = Color(0xFF052033),
    primaryContainer = Color(0xFF1C2D4F),
    onPrimaryContainer = Color(0xFFD6EEFF),
    secondary = GpicBrandColors.EmeraldBright,
    onSecondary = Color(0xFF042922),
    secondaryContainer = Color(0xFF10342F),
    onSecondaryContainer = Color(0xFFBDF5E7),
    tertiary = Color(0xFF818CF8),
    onTertiary = Color(0xFF141747),
    tertiaryContainer = GpicBrandColors.IndigoDeep,
    onTertiaryContainer = Color(0xFFE0E4FF),
    background = Color(0xFF0D131A),
    surface = Color(0xFF141D26),
    surfaceVariant = Color(0xFF212D3A),
    surfaceContainerLowest = Color(0xFF090E14),
    surfaceContainerLow = Color(0xFF141D26),
    surfaceContainer = Color(0xFF18222D),
    surfaceContainerHigh = Color(0xFF212D3A),
    surfaceContainerHighest = Color(0xFF2A3847),
    onBackground = Color(0xFFE8EEF5),
    onSurface = Color(0xFFE8EEF5),
    onSurfaceVariant = Color(0xFF9FB0C2),
    outline = Color(0xFF425466),
    outlineVariant = Color(0xFF2B3948),
)

private val LightColorScheme = lightColorScheme(
    primary = GpicBrandColors.Sapphire,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEEFF),
    onPrimaryContainer = Color(0xFF0B2F4A),
    secondary = GpicBrandColors.Emerald,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD8F5EF),
    onSecondaryContainer = Color(0xFF073834),
    tertiary = GpicBrandColors.Indigo,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFE4E7FF),
    onTertiaryContainer = Color(0xFF1A1E5A),
    background = Color(0xFFF6F8FB),
    surface = Color.White,
    surfaceVariant = Color(0xFFEEF3F8),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F8FB),
    surfaceContainer = Color(0xFFEEF3F8),
    surfaceContainerHigh = Color(0xFFE5EDF5),
    surfaceContainerHighest = Color(0xFFDCE6F0),
    onBackground = Color(0xFF111827),
    onSurface = Color(0xFF111827),
    onSurfaceVariant = Color(0xFF4E5D6D),
    outline = Color(0xFF8494A6),
    outlineVariant = Color(0xFFD3DEE9),
)

@Composable
fun GpicTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Material You wallpaper colors on Android 12+; the GPic brand palette above elsewhere.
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
    CompositionLocalProvider(LocalGpicDarkTheme provides darkTheme) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
