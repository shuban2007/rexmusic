package com.rexmusic.app.ui.theme

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.effects.vibrancy
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.isRenderEffectSupported
import com.kyant.backdrop.isRuntimeShaderSupported
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.shapes.RoundedRectangle
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.rememberHazeState

object RexColors {
    val PureBlack = Color(0xFF000000)

    // Liquid Glass dedicated palettes (Deep Ocean dark • Lavender Cloud light)
    val DeepOceanBase = Color(0xFF071D2B)
    val DeepOceanMid = Color(0xFF102F48)
    val DeepOceanSurface = Color(0xFF172B49)
    val LavenderCloudBase = Color(0xFFF0EDFA)
    val LavenderCloudSecondary = Color(0xFFE8EEFA)
    val LavenderCloudSurface = Color(0xFFF7F3FC)
    val LavenderCloudInk = Color(0xFF1A152E)
    val LavenderCloudInkSecondary = Color(0xFF5A5470)

    var Obsidian by mutableStateOf(DeepOceanBase)
        private set
    var DeepSlate by mutableStateOf(DeepOceanMid)
        private set
    var GlassSurface by mutableStateOf(DeepOceanSurface)
        private set
    var ElectricBlue by mutableStateOf(Color(0xFF2D9CFF))
        private set
    var IceCyan by mutableStateOf(Color(0xFF63D2FF))
        private set
    var NeonViolet by mutableStateOf(Color(0xFF7B61FF))
        private set
    var EmeraldGlow by mutableStateOf(Color(0xFF2FE6A6))
        private set
    var WarmAmber by mutableStateOf(Color(0xFFFFB547))
        private set
    var CrimsonRose by mutableStateOf(Color(0xFFFF4D6D))
        private set
    var TextPrimary by mutableStateOf(Color(0xFFF6F9FF))
        private set
    var TextSecondary by mutableStateOf(Color(0xFFA2B1C8))
        private set
    var SpecularBorder by mutableStateOf(Color(0x36FFFFFF))
        private set
    var isLightVinylMode by mutableStateOf(false)
        private set

    fun applyPalette(
        themeStyle: RexAppThemeStyle,
        isLightTheme: Boolean,
        amoledPureBlack: Boolean = false
    ) {
        val nextLight = (themeStyle == RexAppThemeStyle.VINYL_STUDIO || themeStyle == RexAppThemeStyle.MATERIAL_3) && isLightTheme
        if (isLightVinylMode != nextLight) isLightVinylMode = nextLight

        when {
            themeStyle == RexAppThemeStyle.LIQUID_GLASS && isLightTheme -> {
                if (Obsidian != LavenderCloudBase) Obsidian = LavenderCloudBase
                if (DeepSlate != LavenderCloudSecondary) DeepSlate = LavenderCloudSecondary
                if (GlassSurface != LavenderCloudSurface) GlassSurface = LavenderCloudSurface
                if (ElectricBlue != Color(0xFF2B6FE8)) ElectricBlue = Color(0xFF2B6FE8)
                if (IceCyan != Color(0xFF0C7CA5)) IceCyan = Color(0xFF0C7CA5)
                if (NeonViolet != Color(0xFF6348DC)) NeonViolet = Color(0xFF6348DC)
                if (EmeraldGlow != Color(0xFF0D8F61)) EmeraldGlow = Color(0xFF0D8F61)
                if (WarmAmber != Color(0xFFC26900)) WarmAmber = Color(0xFFC26900)
                if (CrimsonRose != Color(0xFFD62B54)) CrimsonRose = Color(0xFFD62B54)
                if (TextPrimary != LavenderCloudInk) TextPrimary = LavenderCloudInk
                if (TextSecondary != LavenderCloudInkSecondary) TextSecondary = LavenderCloudInkSecondary
                if (SpecularBorder != Color(0x66FFFFFF)) SpecularBorder = Color(0x66FFFFFF)
            }
            themeStyle == RexAppThemeStyle.LIQUID_GLASS -> {
                val base = if (amoledPureBlack) PureBlack else DeepOceanBase
                val slate = if (amoledPureBlack) Color(0xFF05080D) else DeepOceanMid
                val glass = if (amoledPureBlack) Color(0xFF0A0F18) else DeepOceanSurface
                if (Obsidian != base) Obsidian = base
                if (DeepSlate != slate) DeepSlate = slate
                if (GlassSurface != glass) GlassSurface = glass
                if (ElectricBlue != Color(0xFF2D9CFF)) ElectricBlue = Color(0xFF2D9CFF)
                if (IceCyan != Color(0xFF63D2FF)) IceCyan = Color(0xFF63D2FF)
                if (NeonViolet != Color(0xFF7B61FF)) NeonViolet = Color(0xFF7B61FF)
                if (EmeraldGlow != Color(0xFF2FE6A6)) EmeraldGlow = Color(0xFF2FE6A6)
                if (WarmAmber != Color(0xFFFFB547)) WarmAmber = Color(0xFFFFB547)
                if (CrimsonRose != Color(0xFFFF4D6D)) CrimsonRose = Color(0xFFFF4D6D)
                if (TextPrimary != Color(0xFFF4F8FC)) TextPrimary = Color(0xFFF4F8FC)
                if (TextSecondary != Color(0xFFA8C2D4)) TextSecondary = Color(0xFFA8C2D4)
                if (SpecularBorder != Color(0x3CFFFFFF)) SpecularBorder = Color(0x3CFFFFFF)
            }
            themeStyle == RexAppThemeStyle.MATERIAL_3 && isLightTheme -> {
                if (Obsidian != Color(0xFFF7F9FC)) Obsidian = Color(0xFFF7F9FC)
                if (DeepSlate != Color(0xFFEDF1F7)) DeepSlate = Color(0xFFEDF1F7)
                if (GlassSurface != Color(0xFFFFFFFF)) GlassSurface = Color(0xFFFFFFFF)
                if (ElectricBlue != Color(0xFF1A73E8)) ElectricBlue = Color(0xFF1A73E8)
                if (IceCyan != Color(0xFF007B83)) IceCyan = Color(0xFF007B83)
                if (NeonViolet != Color(0xFF6750A4)) NeonViolet = Color(0xFF6750A4)
                if (EmeraldGlow != Color(0xFF137333)) EmeraldGlow = Color(0xFF137333)
                if (WarmAmber != Color(0xFFB06000)) WarmAmber = Color(0xFFB06000)
                if (CrimsonRose != Color(0xFFB3261E)) CrimsonRose = Color(0xFFB3261E)
                if (TextPrimary != Color(0xFF191C20)) TextPrimary = Color(0xFF191C20)
                if (TextSecondary != Color(0xFF5A616B)) TextSecondary = Color(0xFF5A616B)
                if (SpecularBorder != Color(0xFFDADEE5)) SpecularBorder = Color(0xFFDADEE5)
            }
            themeStyle == RexAppThemeStyle.MATERIAL_3 -> {
                val base = if (amoledPureBlack) PureBlack else Color(0xFF121316)
                val slate = if (amoledPureBlack) Color(0xFF08090C) else Color(0xFF181A1F)
                val surf = if (amoledPureBlack) Color(0xFF101216) else Color(0xFF1E2128)
                if (Obsidian != base) Obsidian = base
                if (DeepSlate != slate) DeepSlate = slate
                if (GlassSurface != surf) GlassSurface = surf
                if (ElectricBlue != Color(0xFF8AB4F8)) ElectricBlue = Color(0xFF8AB4F8)
                if (IceCyan != Color(0xFF78D9EC)) IceCyan = Color(0xFF78D9EC)
                if (NeonViolet != Color(0xFFD0BCFF)) NeonViolet = Color(0xFFD0BCFF)
                if (EmeraldGlow != Color(0xFF6DD58C)) EmeraldGlow = Color(0xFF6DD58C)
                if (WarmAmber != Color(0xFFFDD663)) WarmAmber = Color(0xFFFDD663)
                if (CrimsonRose != Color(0xFFF2B8B5)) CrimsonRose = Color(0xFFF2B8B5)
                if (TextPrimary != Color(0xFFE3E5E9)) TextPrimary = Color(0xFFE3E5E9)
                if (TextSecondary != Color(0xFF9EA5B0)) TextSecondary = Color(0xFF9EA5B0)
                if (SpecularBorder != Color(0x28FFFFFF)) SpecularBorder = Color(0x28FFFFFF)
            }
            isLightTheme -> {
                if (Obsidian != Color(0xFFF3F0EA)) Obsidian = Color(0xFFF3F0EA)
                if (DeepSlate != Color(0xFFEAE5DC)) DeepSlate = Color(0xFFEAE5DC)
                if (GlassSurface != Color(0xFFFCFBF7)) GlassSurface = Color(0xFFFCFBF7)
                if (ElectricBlue != Color(0xFF2563EB)) ElectricBlue = Color(0xFF2563EB)
                if (IceCyan != Color(0xFF0B729E)) IceCyan = Color(0xFF0B729E)
                if (NeonViolet != Color(0xFF5640CC)) NeonViolet = Color(0xFF5640CC)
                if (EmeraldGlow != Color(0xFF0D8F61)) EmeraldGlow = Color(0xFF0D8F61)
                if (WarmAmber != Color(0xFFC26900)) WarmAmber = Color(0xFFC26900)
                if (CrimsonRose != Color(0xFFD12848)) CrimsonRose = Color(0xFFD12848)
                if (TextPrimary != Color(0xFF1A1B1E)) TextPrimary = Color(0xFF1A1B1E)
                if (TextSecondary != Color(0xFF606268)) TextSecondary = Color(0xFF606268)
                if (SpecularBorder != Color(0xFFD5CFC4)) SpecularBorder = Color(0xFFD5CFC4)
            }
            else -> {
                val base = if (amoledPureBlack) PureBlack else Color(0xFF232426)
                val slate = if (amoledPureBlack) Color(0xFF09090B) else Color(0xFF1C1D20)
                val surf = if (amoledPureBlack) Color(0xFF111215) else Color(0xFF2D2E32)
                if (Obsidian != base) Obsidian = base
                if (DeepSlate != slate) DeepSlate = slate
                if (GlassSurface != surf) GlassSurface = surf
                if (ElectricBlue != Color(0xFF4B9EFF)) ElectricBlue = Color(0xFF4B9EFF)
                if (IceCyan != Color(0xFF7BD5FF)) IceCyan = Color(0xFF7BD5FF)
                if (NeonViolet != Color(0xFF9380FF)) NeonViolet = Color(0xFF9380FF)
                if (EmeraldGlow != Color(0xFF3BE0A4)) EmeraldGlow = Color(0xFF3BE0A4)
                if (WarmAmber != Color(0xFFFFB547)) WarmAmber = Color(0xFFFFB547)
                if (CrimsonRose != Color(0xFFFF5975)) CrimsonRose = Color(0xFFFF5975)
                if (TextPrimary != Color(0xFFF2F3F5)) TextPrimary = Color(0xFFF2F3F5)
                if (TextSecondary != Color(0xFF9EA2AA)) TextSecondary = Color(0xFF9EA2AA)
                if (SpecularBorder != Color(0x2EFFFFFF)) SpecularBorder = Color(0x2EFFFFFF)
            }
        }
    }
}

@Immutable
data class RexGlassEnvironment(
    val ambientBackdrop: LayerBackdrop?,
    val overlayBackdrop: LayerBackdrop?,
    val overlayHazeState: HazeState,
    val quality: LiquidGlassQuality,
    val reducedMotion: Boolean,
    val amoledPureBlack: Boolean,
    val accentColor: Color,
    val liveShadersEnabled: Boolean = true,
    val themeStyle: RexAppThemeStyle = RexAppThemeStyle.VINYL_STUDIO,
    val themeColorMode: RexThemeColorMode = RexThemeColorMode.SYSTEM,
    val isLightTheme: Boolean = false
) {
    val isVinylStudio: Boolean get() = themeStyle == RexAppThemeStyle.VINYL_STUDIO
    val isMaterial3: Boolean get() = themeStyle == RexAppThemeStyle.MATERIAL_3
    val isLiquidGlass: Boolean get() = themeStyle == RexAppThemeStyle.LIQUID_GLASS
    val isSolidNativeSurface: Boolean get() = themeStyle != RexAppThemeStyle.LIQUID_GLASS

    fun backdropFor(isOverlaySurface: Boolean): LayerBackdrop? =
        if (isOverlaySurface) overlayBackdrop ?: ambientBackdrop
        else ambientBackdrop ?: overlayBackdrop
}

val LocalRexGlassEnv = staticCompositionLocalOf {
    RexGlassEnvironment(
        ambientBackdrop = null,
        overlayBackdrop = null,
        overlayHazeState = HazeState(),
        quality = LiquidGlassQuality.PERFORMANCE,
        reducedMotion = false,
        amoledPureBlack = true,
        accentColor = RexColors.ElectricBlue
    )
}

private val RexTypography = Typography(
    displaySmall = TextStyle(fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = TextStyle(fontSize = 24.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.3).sp),
    headlineSmall = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Normal),
    bodyMedium = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Normal),
    labelLarge = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun RexMusicTheme(
    quality: LiquidGlassQuality = LiquidGlassQuality.FULL_REFRACTION,
    reducedMotion: Boolean = false,
    amoledPureBlack: Boolean = true,
    accentColor: Color = RexColors.ElectricBlue,
    liveShadersEnabled: Boolean = true,
    themeStyle: RexAppThemeStyle = RexAppThemeStyle.VINYL_STUDIO,
    themeColorMode: RexThemeColorMode = RexThemeColorMode.SYSTEM,
    content: @Composable (ambientBackdrop: LayerBackdrop, overlayBackdrop: LayerBackdrop, overlayHaze: HazeState) -> Unit
) {
    val ambientBackdrop = rememberLayerBackdrop()
    val overlayBackdrop = rememberLayerBackdrop()
    val overlayHaze = rememberHazeState()

    val systemInDark = isSystemInDarkTheme()
    val resolvedIsLight = when (themeColorMode) {
        RexThemeColorMode.SYSTEM -> !systemInDark
        RexThemeColorMode.LIGHT -> true
        RexThemeColorMode.DARK -> false
    }

    RexColors.applyPalette(themeStyle, resolvedIsLight, amoledPureBlack)
    SideEffect {
        RexColors.applyPalette(themeStyle, resolvedIsLight, amoledPureBlack)
    }

    val effectiveAccent = when {
        themeStyle == RexAppThemeStyle.VINYL_STUDIO -> if (resolvedIsLight) Color(0xFF222326) else Color(0xFFE8EAEE)
        themeStyle == RexAppThemeStyle.MATERIAL_3 && resolvedIsLight -> Color(0xFF1A73E8)
        themeStyle == RexAppThemeStyle.MATERIAL_3 -> Color(0xFF8AB4F8)
        themeStyle == RexAppThemeStyle.LIQUID_GLASS && resolvedIsLight -> Color(0xFF5B48D9)
        themeStyle == RexAppThemeStyle.LIQUID_GLASS -> Color(0xFF2D9CFF)
        else -> accentColor
    }

    val scheme = when {
        themeStyle == RexAppThemeStyle.LIQUID_GLASS && resolvedIsLight -> lightColorScheme(
            primary = effectiveAccent,
            onPrimary = Color.White,
            secondary = RexColors.IceCyan,
            onSecondary = Color.White,
            tertiary = RexColors.NeonViolet,
            background = RexColors.LavenderCloudBase,
            onBackground = RexColors.LavenderCloudInk,
            surface = RexColors.LavenderCloudSecondary,
            onSurface = RexColors.LavenderCloudInk,
            surfaceVariant = RexColors.LavenderCloudSurface,
            onSurfaceVariant = RexColors.LavenderCloudInkSecondary,
            outline = Color(0xFFCFC8E8),
            outlineVariant = Color(0xFFE0DAF2),
            error = RexColors.CrimsonRose
        )
        themeStyle == RexAppThemeStyle.LIQUID_GLASS -> darkColorScheme(
            primary = effectiveAccent,
            onPrimary = Color.White,
            secondary = RexColors.IceCyan,
            onSecondary = Color.Black,
            tertiary = RexColors.NeonViolet,
            background = if (amoledPureBlack) RexColors.PureBlack else RexColors.DeepOceanBase,
            onBackground = RexColors.TextPrimary,
            surface = if (amoledPureBlack) Color(0xFF05080D) else RexColors.DeepOceanMid,
            onSurface = RexColors.TextPrimary,
            surfaceVariant = if (amoledPureBlack) Color(0xFF0A0F18) else RexColors.DeepOceanSurface,
            onSurfaceVariant = RexColors.TextSecondary,
            error = RexColors.CrimsonRose
        )
        themeStyle == RexAppThemeStyle.MATERIAL_3 && resolvedIsLight -> lightColorScheme(
            primary = Color(0xFF1A73E8),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFDCE8FC),
            onPrimaryContainer = Color(0xFF062E6F),
            secondary = Color(0xFF4A607C),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFDDE7F5),
            onSecondaryContainer = Color(0xFF0E1D2F),
            tertiary = Color(0xFF006D77),
            background = Color(0xFFF7F9FC),
            onBackground = Color(0xFF191C20),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF191C20),
            surfaceVariant = Color(0xFFE9EEF5),
            onSurfaceVariant = Color(0xFF5A616B),
            outline = Color(0xFFCAD2DC),
            outlineVariant = Color(0xFFDADEE5),
            error = Color(0xFFB3261E)
        )
        themeStyle == RexAppThemeStyle.MATERIAL_3 -> darkColorScheme(
            primary = Color(0xFF8AB4F8),
            onPrimary = Color(0xFF062E6F),
            primaryContainer = if (amoledPureBlack) Color(0xFF102240) else Color(0xFF1C355E),
            onPrimaryContainer = Color(0xFFD3E3FD),
            secondary = Color(0xFFB6C6DF),
            onSecondary = Color(0xFF1F3047),
            secondaryContainer = if (amoledPureBlack) Color(0xFF141922) else Color(0xFF282E3A),
            onSecondaryContainer = Color(0xFFDCE4F2),
            tertiary = Color(0xFF6DD58C),
            background = if (amoledPureBlack) RexColors.PureBlack else Color(0xFF121316),
            onBackground = Color(0xFFE3E5E9),
            surface = if (amoledPureBlack) Color(0xFF0B0D11) else Color(0xFF1B1D22),
            onSurface = Color(0xFFE3E5E9),
            surfaceVariant = if (amoledPureBlack) Color(0xFF14171D) else Color(0xFF252830),
            onSurfaceVariant = Color(0xFF9EA5B0),
            outline = Color(0xFF3A3F4B),
            outlineVariant = Color(0x28FFFFFF),
            error = Color(0xFFF2B8B5)
        )
        resolvedIsLight -> lightColorScheme(
            primary = Color(0xFF232426),
            onPrimary = Color(0xFFFBF9F5),
            secondary = Color(0xFF0B729E),
            onSecondary = Color.White,
            tertiary = Color(0xFF0D8F61),
            background = Color(0xFFF3F0EA),
            onBackground = Color(0xFF1A1B1E),
            surface = Color(0xFFFCFBF7),
            onSurface = Color(0xFF1A1B1E),
            surfaceVariant = Color(0xFFEAE5DC),
            onSurfaceVariant = Color(0xFF606268),
            outline = Color(0xFFD5CFC4),
            error = Color(0xFFD12848)
        )
        else -> darkColorScheme(
            primary = Color(0xFFE8EAEE),
            onPrimary = Color(0xFF1B1C1F),
            secondary = Color(0xFF7BD5FF),
            onSecondary = Color(0xFF16181C),
            tertiary = Color(0xFF3BE0A4),
            background = if (amoledPureBlack) RexColors.PureBlack else Color(0xFF232426),
            onBackground = Color(0xFFF2F3F5),
            surface = if (amoledPureBlack) Color(0xFF0B0C0E) else Color(0xFF2D2E32),
            onSurface = Color(0xFFF2F3F5),
            surfaceVariant = if (amoledPureBlack) Color(0xFF15161A) else Color(0xFF35373C),
            onSurfaceVariant = Color(0xFF9EA2AA),
            outline = Color(0x2EFFFFFF),
            error = Color(0xFFFF5975)
        )
    }

    val env = RexGlassEnvironment(
        ambientBackdrop = ambientBackdrop,
        overlayBackdrop = overlayBackdrop,
        overlayHazeState = overlayHaze,
        quality = quality,
        reducedMotion = reducedMotion,
        amoledPureBlack = amoledPureBlack,
        accentColor = effectiveAccent,
        liveShadersEnabled = liveShadersEnabled,
        themeStyle = themeStyle,
        themeColorMode = themeColorMode,
        isLightTheme = resolvedIsLight
    )

    MaterialTheme(
        colorScheme = scheme,
        typography = RexTypography
    ) {
        CompositionLocalProvider(LocalRexGlassEnv provides env) {
            content(ambientBackdrop, overlayBackdrop, overlayHaze)
        }
    }
}

/**
 * Safe physical clamp for SDF lens refraction height so small chips, pills, buttons,
 * and slider/toggle thumbs (22-34dp) never invert, distort, or crash.
 * Returns a finite value in [0f, minDimensionPx * [RexLiquidGlassTokens.MAX_REFRACTION_HEIGHT_RATIO]].
 */
fun clampRefractionHeightPx(rawPx: Float, minDimensionPx: Float): Float {
    if (!rawPx.isFinite() || !minDimensionPx.isFinite() || minDimensionPx <= 0f || rawPx <= 0f) {
        return 0f
    }
    return rawPx.coerceAtMost(minDimensionPx * RexLiquidGlassTokens.MAX_REFRACTION_HEIGHT_RATIO)
}

/**
 * Shared optical tokens for RexMusic Liquid Glass v1.0.54 across both modes:
 * - QUALITY (`FULL_REFRACTION`): dock-grade crisp refraction (`6-10dp` blur, strong SDF lens,
 *   `depthEffect = true`, `chromaticAberration = true`, `0.90-0.94f` specular highlight, inner shadow,
 *   and calibrated translucent washes).
 * - PERFORMANCE: proper frosted glassmorphism with API 31+ `hazeBlur` (`22-24dp`, `0.02f` noise) on
 *   acyclic overlay surfaces, solid frosted density floors (`>= 0.68f` dark / `0.78f` AMOLED /
 *   `0.82f` light), soft inner sheen, and crisp `1dp` specular rim borders.
 */
object RexLiquidGlassTokens {
    const val MAX_REFRACTION_HEIGHT_RATIO = 0.48f

    // --- FULL_REFRACTION (Quality mode) ---
    const val CARD_BLUR_DP = 8f
    const val CARD_BLUR_MIN_DP = 6f
    const val CARD_BLUR_MAX_DP = 8f
    const val CARD_REFRACTION_HEIGHT_DP = 22f
    const val CARD_REFRACTION_AMOUNT_DP = 36f
    const val CARD_HIGHLIGHT_ALPHA = 0.90f
    const val CARD_INNER_SHADOW_RADIUS_DP = 5f
    const val CARD_INNER_SHADOW_ALPHA = 0.26f
    const val CARD_DEPTH_EFFECT = true
    const val CARD_CHROMATIC_ABERRATION = true

    const val OVERLAY_BLUR_DP = 8f
    const val OVERLAY_BLUR_MIN_DP = 6f
    const val OVERLAY_BLUR_MAX_DP = 10f
    const val OVERLAY_REFRACTION_HEIGHT_DP = 26f
    const val OVERLAY_REFRACTION_AMOUNT_DP = 44f
    const val OVERLAY_HIGHLIGHT_ALPHA = 0.94f
    const val OVERLAY_INNER_SHADOW_RADIUS_DP = 5f
    const val OVERLAY_INNER_SHADOW_ALPHA = 0.26f
    const val OVERLAY_DEPTH_EFFECT = true
    const val OVERLAY_CHROMATIC_ABERRATION = true

    // Buttons / pills (RexLiquidButton)
    const val BUTTON_BLUR_DP = 6f
    const val BUTTON_BLUR_OVERLAY_DP = 8f
    const val BUTTON_REFRACTION_HEIGHT_DP = 22f
    const val BUTTON_REFRACTION_AMOUNT_DP = 38f
    const val BUTTON_HIGHLIGHT_ALPHA = 0.92f
    const val BUTTON_INNER_SHADOW_REST_RADIUS_DP = 3f
    const val BUTTON_INNER_SHADOW_PRESS_DELTA_RADIUS_DP = 5f
    const val BUTTON_INNER_SHADOW_REST_ALPHA = 0.50f
    const val BUTTON_INNER_SHADOW_PRESS_DELTA_ALPHA = 0.42f
    const val BUTTON_TINT_ALPHA = 0.40f
    const val BUTTON_TOP_SHEEN_ALPHA = 0.16f
    const val BUTTON_BOTTOM_ANCHOR_ALPHA = 0.40f

    // Icon circles (RexLiquidIconCircle)
    const val ICON_CIRCLE_BLUR_DP = 6f
    const val ICON_CIRCLE_BLUR_OVERLAY_DP = 8f
    const val ICON_CIRCLE_REFRACTION_HEIGHT_DP = 20f
    const val ICON_CIRCLE_REFRACTION_AMOUNT_DP = 36f
    const val ICON_CIRCLE_HIGHLIGHT_ALPHA = 0.92f
    const val ICON_CIRCLE_INNER_SHADOW_REST_RADIUS_DP = 3f
    const val ICON_CIRCLE_INNER_SHADOW_PRESS_DELTA_RADIUS_DP = 5f
    const val ICON_CIRCLE_INNER_SHADOW_REST_ALPHA = 0.50f
    const val ICON_CIRCLE_INNER_SHADOW_PRESS_DELTA_ALPHA = 0.42f
    const val ICON_CIRCLE_TINT_ALPHA = 0.42f
    const val ICON_CIRCLE_TOP_SHEEN_ALPHA = 0.16f
    const val ICON_CIRCLE_BOTTOM_ANCHOR_ALPHA = 0.40f

    // Slider & Toggle thumbs (rest-state live liquid glass lens)
    const val SLIDER_THUMB_BLUR_REST_DP = 6f
    const val SLIDER_THUMB_BLUR_PRESS_DELTA_DP = 4f
    const val SLIDER_THUMB_REFRACTION_HEIGHT_REST_DP = 10f
    const val SLIDER_THUMB_REFRACTION_HEIGHT_PRESS_DELTA_DP = 2f
    const val SLIDER_THUMB_REFRACTION_AMOUNT_REST_DP = 22f
    const val SLIDER_THUMB_REFRACTION_AMOUNT_PRESS_DELTA_DP = 12f
    const val SLIDER_THUMB_HIGHLIGHT_REST_ALPHA = 0.90f
    const val SLIDER_THUMB_INNER_SHADOW_REST_ALPHA = 0.44f
    const val SLIDER_THUMB_WASH_REST_ALPHA = 0.42f
    const val SLIDER_THUMB_WASH_PRESS_MIN_ALPHA = 0.14f

    const val TOGGLE_THUMB_BLUR_REST_DP = 6f
    const val TOGGLE_THUMB_BLUR_PRESS_DELTA_DP = 4f
    const val TOGGLE_THUMB_REFRACTION_HEIGHT_REST_DP = 10f
    const val TOGGLE_THUMB_REFRACTION_HEIGHT_PRESS_DELTA_DP = 2.5f
    const val TOGGLE_THUMB_REFRACTION_AMOUNT_REST_DP = 20f
    const val TOGGLE_THUMB_REFRACTION_AMOUNT_PRESS_DELTA_DP = 12f
    const val TOGGLE_THUMB_HIGHLIGHT_REST_ALPHA = 0.90f
    const val TOGGLE_THUMB_INNER_SHADOW_REST_ALPHA = 0.44f
    const val TOGGLE_THUMB_WASH_REST_ALPHA = 0.42f
    const val TOGGLE_THUMB_WASH_PRESS_MIN_ALPHA = 0.14f

    // Calibrated FULL_REFRACTION washes (top 0.12-0.18f, mid 0.36-0.46f, bottom 0.38-0.44f)
    const val QUALITY_TOP_SHEEN_OVERLAY_ALPHA = 0.16f
    const val QUALITY_TOP_SHEEN_CARD_ALPHA = 0.14f
    const val QUALITY_MID_TINT_MIN_ALPHA = 0.36f
    const val QUALITY_MID_TINT_MAX_ALPHA = 0.46f
    const val QUALITY_MID_TINT_OVERLAY_FACTOR = 0.78f
    const val QUALITY_MID_TINT_CARD_FACTOR = 0.76f
    const val QUALITY_BOTTOM_ANCHOR_OVERLAY_ALPHA = 0.42f
    const val QUALITY_BOTTOM_ANCHOR_CARD_ALPHA = 0.40f

    // Shared surface tint tokens
    const val MODAL_TINT_QUALITY_ALPHA = 0.46f
    const val MODAL_TINT_PERFORMANCE_ALPHA = 0.86f
    const val SHEET_TINT_QUALITY_ALPHA = 0.44f
    const val SHEET_TINT_PERFORMANCE_ALPHA = 0.84f
    const val NOTICE_PILL_TINT_QUALITY_ALPHA = 0.44f
    const val NOTICE_PILL_TINT_PERFORMANCE_ALPHA = 0.82f

    // --- PERFORMANCE mode: proper frosted glassmorphism ---
    const val PERF_HAZE_BLUR_DP = 22f
    const val PERF_HAZE_BLUR_OVERLAY_DP = 24f
    const val PERF_HAZE_NOISE_FACTOR = 0.02f

    const val PERF_DARK_TOP_ALPHA = 0.70f
    const val PERF_DARK_MID_ALPHA = 0.76f
    const val PERF_DARK_BOTTOM_ALPHA = 0.84f

    const val PERF_AMOLED_TOP_ALPHA = 0.78f
    const val PERF_AMOLED_MID_ALPHA = 0.84f
    const val PERF_AMOLED_BOTTOM_ALPHA = 0.90f

    const val PERF_LIGHT_TOP_ALPHA = 0.84f
    const val PERF_LIGHT_MID_ALPHA = 0.88f
    const val PERF_LIGHT_BOTTOM_ALPHA = 0.92f

    const val PERF_HAZE_BG_DARK_ALPHA = 0.68f
    const val PERF_HAZE_BG_AMOLED_ALPHA = 0.78f
    const val PERF_HAZE_BG_LIGHT_ALPHA = 0.82f

    const val PERF_BORDER_WIDTH_DP = 1f
    const val PERF_BORDER_TOP_ALPHA = 0.34f
    const val PERF_BORDER_MID_ALPHA = 0.20f
    const val PERF_BORDER_BOTTOM_ALPHA = 0.12f
    const val PERF_BORDER_LIGHT_TOP_ALPHA = 0.82f
    const val PERF_BORDER_LIGHT_BOTTOM_ALPHA = 0.38f
    const val PERF_INNER_SHEEN_TOP_ALPHA = 0.14f
    const val PERF_INNER_SHEEN_BOTTOM_ALPHA = 0.04f

    val PERF_DARK_SLATE_TOP = Color(0xFF172B49)
    val PERF_DARK_SLATE_MID = Color(0xFF102F48)
    val PERF_DARK_SLATE_BOTTOM = Color(0xFF071D2B)

    val PERF_AMOLED_SLATE_TOP = Color(0xFF101620)
    val PERF_AMOLED_SLATE_MID = Color(0xFF070A0F)
    val PERF_AMOLED_SLATE_BOTTOM = Color(0xFF020305)

    val PERF_LIGHT_FROST_TOP = Color(0xFFF7F3FC)
    val PERF_LIGHT_FROST_MID = Color(0xFFF0EDFA)
    val PERF_LIGHT_FROST_BOTTOM = Color(0xFFE8EEFA)

    fun resolveQualityMidAlpha(tintAlpha: Float, isOverlaySurface: Boolean): Float {
        val factor = if (isOverlaySurface) QUALITY_MID_TINT_OVERLAY_FACTOR else QUALITY_MID_TINT_CARD_FACTOR
        return (tintAlpha * factor).coerceIn(QUALITY_MID_TINT_MIN_ALPHA, QUALITY_MID_TINT_MAX_ALPHA)
    }

    fun frostedSurfaceColors(
        tint: Color,
        amoledPureBlack: Boolean,
        isLightTheme: Boolean,
        isHazeBacked: Boolean = false
    ): List<Color> {
        val (baseTop, baseMid, baseBottom) = when {
            isLightTheme -> Triple(PERF_LIGHT_FROST_TOP, PERF_LIGHT_FROST_MID, PERF_LIGHT_FROST_BOTTOM)
            amoledPureBlack -> Triple(PERF_AMOLED_SLATE_TOP, PERF_AMOLED_SLATE_MID, PERF_AMOLED_SLATE_BOTTOM)
            else -> Triple(PERF_DARK_SLATE_TOP, PERF_DARK_SLATE_MID, PERF_DARK_SLATE_BOTTOM)
        }
        val (topFloor, midFloor, bottomFloor) = when {
            isLightTheme && isHazeBacked -> Triple(PERF_HAZE_BG_LIGHT_ALPHA, 0.85f, 0.88f)
            isLightTheme -> Triple(PERF_LIGHT_TOP_ALPHA, PERF_LIGHT_MID_ALPHA, PERF_LIGHT_BOTTOM_ALPHA)
            amoledPureBlack && isHazeBacked -> Triple(PERF_HAZE_BG_AMOLED_ALPHA, 0.80f, 0.84f)
            amoledPureBlack -> Triple(PERF_AMOLED_TOP_ALPHA, PERF_AMOLED_MID_ALPHA, PERF_AMOLED_BOTTOM_ALPHA)
            isHazeBacked -> Triple(PERF_HAZE_BG_DARK_ALPHA, 0.72f, 0.76f)
            else -> Triple(PERF_DARK_TOP_ALPHA, PERF_DARK_MID_ALPHA, PERF_DARK_BOTTOM_ALPHA)
        }
        val topTintMix = if (tint != Color.Transparent && tint.alpha > 0.01f) {
            tint.copy(alpha = (tint.alpha * if (isLightTheme) 0.14f else 0.24f).coerceIn(0.06f, 0.22f))
                .compositeOver(baseTop)
        } else baseTop
        val midTintMix = if (tint != Color.Transparent && tint.alpha > 0.01f) {
            tint.copy(alpha = (tint.alpha * if (isLightTheme) 0.22f else 0.36f).coerceIn(0.10f, 0.34f))
                .compositeOver(baseMid)
        } else baseMid
        val bottomTintMix = if (tint != Color.Transparent && tint.alpha > 0.01f) {
            tint.copy(alpha = (tint.alpha * if (isLightTheme) 0.16f else 0.22f).coerceIn(0.06f, 0.20f))
                .compositeOver(baseBottom)
        } else baseBottom

        return listOf(
            topTintMix.copy(alpha = topFloor),
            midTintMix.copy(alpha = midFloor),
            bottomTintMix.copy(alpha = bottomFloor)
        )
    }

    fun frostedSurfaceBrush(
        tint: Color,
        amoledPureBlack: Boolean,
        isLightTheme: Boolean,
        isHazeBacked: Boolean = false
    ): Brush = Brush.verticalGradient(
        colors = frostedSurfaceColors(
            tint = tint,
            amoledPureBlack = amoledPureBlack,
            isLightTheme = isLightTheme,
            isHazeBacked = isHazeBacked
        )
    )

    fun frostedBorderBrush(
        accentColor: Color,
        isLightTheme: Boolean
    ): Brush = if (isLightTheme) {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = PERF_BORDER_LIGHT_TOP_ALPHA),
                accentColor.copy(alpha = 0.22f),
                Color(0xFF94A3B8).copy(alpha = PERF_BORDER_LIGHT_BOTTOM_ALPHA)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color.White.copy(alpha = PERF_BORDER_TOP_ALPHA),
                Color.White.copy(alpha = PERF_BORDER_MID_ALPHA),
                Color.White.copy(alpha = PERF_BORDER_BOTTOM_ALPHA)
            )
        )
    }
}

/**
 * Adaptive Kyant0 AndroidLiquidGlass 2.0.2 surface modifier supporting dock-grade optical glass
 * with chromatic dispersion, SDF depth refraction, specular highlights, and inner shadows while
 * maintaining a strictly acyclic two-layer backdrop graph (ambientBackdrop vs overlayBackdrop).
 */
@Composable
fun Modifier.adaptiveLiquidGlass(
    shape: Shape = RoundedRectangle(22.dp),
    tint: Color = Color(0xFF0E1628).copy(alpha = 0.56f),
    borderAlpha: Float = 0.24f,
    blurRadius: Dp = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
    refractionHeight: Dp = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
    refractionAmount: Dp = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
    elevatedShadow: Boolean = false,
    isOverlaySurface: Boolean = false,
    chromaticDispersion: Boolean = true,
    depthRefraction: Boolean = true,
    innerGlowAlpha: Float = RexLiquidGlassTokens.CARD_INNER_SHADOW_ALPHA
): Modifier {
    val env = LocalRexGlassEnv.current
    val density = LocalDensity.current

    // Clean native Material 3 tonal surface styling (zero blur/refraction/neon glow)
    if (env.isMaterial3) {
        val cardBase = if (env.isLightTheme) {
            Color(0xFFFFFFFF)
        } else if (env.amoledPureBlack) {
            Color(0xFF0D0F14)
        } else {
            Color(0xFF1C1F26)
        }
        val defaultGlassDark = Color(0xFF0E1628).copy(alpha = 0.56f)
        val isBlueGlassSeed = tint.blue > tint.red + 0.04f && tint.red < 0.14f && tint.green < 0.18f && tint.blue < 0.30f
        val resolvedSurface = when {
            tint == Color.Transparent -> Color.Transparent
            tint == defaultGlassDark || isBlueGlassSeed -> cardBase
            tint.alpha >= 0.85f -> tint
            else -> tint.copy(
                alpha = (tint.alpha * if (env.isLightTheme) 0.16f else 0.24f).coerceIn(0.05f, 0.22f)
            ).compositeOver(cardBase)
        }
        val borderCol = if (env.isLightTheme) {
            Color(0xFFDADEE5)
        } else if (env.amoledPureBlack) {
            Color.White.copy(alpha = 0.11f)
        } else {
            Color.White.copy(alpha = 0.08f)
        }
        return this
            .let { mod ->
                if (elevatedShadow) mod.shadow(elevation = if (env.isLightTheme) 4.dp else 6.dp, shape = shape, clip = false) else mod
            }
            .clip(shape)
            .let { mod ->
                if (resolvedSurface != Color.Transparent) mod.background(resolvedSurface, shape) else mod
            }
            .border(BorderStroke(1.dp, borderCol), shape)
    }

    // Completely independent Material 3 / Braun hardware matte styling for Vinyl Turntable theme
    if (env.isVinylStudio) {
        val cardBase = when {
            env.isLightTheme -> Color(0xFFFCFBF7)
            env.amoledPureBlack -> Color(0xFF0B0C0E)
            else -> Color(0xFF2D2E32)
        }
        val defaultGlassDark = Color(0xFF0E1628).copy(alpha = 0.56f)
        // Only treat cool navy-tinted glass seeds as dark surface replacements; preserve neutral charcoal/action tints
        val isBlueGlassSeed = tint.blue > tint.red + 0.04f && tint.red < 0.14f && tint.green < 0.18f && tint.blue < 0.30f
        val resolvedSurface = when {
            tint == Color.Transparent -> Color.Transparent
            tint == defaultGlassDark || isBlueGlassSeed -> cardBase
            tint.alpha >= 0.85f -> tint
            else -> tint.copy(
                alpha = (tint.alpha * if (env.isLightTheme) 0.24f else 0.34f).coerceIn(0.06f, 0.28f)
            ).compositeOver(cardBase)
        }
        val bezelBrush = if (env.isLightTheme) {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.90f), Color(0xFFD5CFC4)))
        } else {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.06f)))
        }
        return this
            .let { mod ->
                if (elevatedShadow) mod.shadow(elevation = 8.dp, shape = shape, clip = false) else mod
            }
            .clip(shape)
            .let { mod ->
                if (resolvedSurface != Color.Transparent) mod.background(resolvedSurface, shape) else mod
            }
            .border(BorderStroke(1.dp, bezelBrush), shape)
    }

    val backdrop = env.backdropFor(isOverlaySurface)

    val supportsRuntimeShader = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && isRuntimeShaderSupported()
    val supportsRenderEffect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isRenderEffectSupported()

    val effectiveMode = when {
        !env.liveShadersEnabled -> LiquidGlassQuality.PERFORMANCE
        env.quality == LiquidGlassQuality.FULL_REFRACTION -> when {
            backdrop != null && supportsRuntimeShader -> LiquidGlassQuality.FULL_REFRACTION
            supportsRenderEffect -> LiquidGlassQuality.FROSTED
            else -> LiquidGlassQuality.PERFORMANCE
        }
        else -> LiquidGlassQuality.PERFORMANCE
    }

    val glassBackdrop = if (effectiveMode == LiquidGlassQuality.FULL_REFRACTION) backdrop else null

    return when {
        glassBackdrop != null -> {
            // Dock-grade Kyant0 AndroidLiquidGlass optical pipeline across ALL FULL_REFRACTION surfaces:
            // vibrancy() + crisp 6-10dp blur() + clamped SDF lens(depthEffect + chromaticAberration)
            // + 0.90-0.94f specular Highlight + crisp InnerShadow + calibrated translucent wash.
            val cappedBlur = if (isOverlaySurface) {
                blurRadius.coerceIn(
                    RexLiquidGlassTokens.OVERLAY_BLUR_MIN_DP.dp,
                    RexLiquidGlassTokens.OVERLAY_BLUR_MAX_DP.dp
                )
            } else {
                blurRadius.coerceIn(
                    RexLiquidGlassTokens.CARD_BLUR_MIN_DP.dp,
                    RexLiquidGlassTokens.CARD_BLUR_MAX_DP.dp
                )
            }
            val blurPx = with(density) { cappedBlur.toPx() }
            val rawRefHeightPx = with(density) {
                (if (isOverlaySurface) {
                    refractionHeight.coerceAtLeast(RexLiquidGlassTokens.OVERLAY_REFRACTION_HEIGHT_DP.dp)
                } else {
                    refractionHeight.coerceAtLeast(RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp)
                }).toPx()
            }
            val refAmountPx = with(density) {
                (if (isOverlaySurface) {
                    refractionAmount.coerceAtLeast(RexLiquidGlassTokens.OVERLAY_REFRACTION_AMOUNT_DP.dp)
                } else {
                    refractionAmount.coerceAtLeast(RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp)
                }).toPx()
            }
            val highlightBase = if (isOverlaySurface) {
                RexLiquidGlassTokens.OVERLAY_HIGHLIGHT_ALPHA
            } else {
                RexLiquidGlassTokens.CARD_HIGHLIGHT_ALPHA
            }
            val highlightAlpha = (highlightBase * (borderAlpha / 0.24f).coerceIn(0.95f, 1.06f))
                .coerceIn(RexLiquidGlassTokens.CARD_HIGHLIGHT_ALPHA, 0.94f)
            val resolvedInnerGlow = if (isOverlaySurface) {
                innerGlowAlpha.coerceIn(RexLiquidGlassTokens.OVERLAY_INNER_SHADOW_ALPHA, 0.92f)
            } else {
                innerGlowAlpha.coerceIn(RexLiquidGlassTokens.CARD_INNER_SHADOW_ALPHA, 0.92f)
            }
            val resolvedInnerRadius = if (isOverlaySurface) {
                RexLiquidGlassTokens.OVERLAY_INNER_SHADOW_RADIUS_DP.dp
            } else {
                RexLiquidGlassTokens.CARD_INNER_SHADOW_RADIUS_DP.dp
            }
            val resolvedDepth = depthRefraction || if (isOverlaySurface) {
                RexLiquidGlassTokens.OVERLAY_DEPTH_EFFECT
            } else {
                RexLiquidGlassTokens.CARD_DEPTH_EFFECT
            }
            val resolvedChromatic = chromaticDispersion || if (isOverlaySurface) {
                RexLiquidGlassTokens.OVERLAY_CHROMATIC_ABERRATION
            } else {
                RexLiquidGlassTokens.CARD_CHROMATIC_ABERRATION
            }

            this
                .drawBackdrop(
                    backdrop = glassBackdrop,
                    shape = { shape },
                    effects = {
                        vibrancy()
                        if (blurPx > 0.5f) {
                            blur(blurPx)
                        }
                        if (size.width > 4f && size.height > 4f) {
                            lens(
                                refractionHeight = clampRefractionHeightPx(rawRefHeightPx, size.minDimension),
                                refractionAmount = refAmountPx,
                                depthEffect = resolvedDepth,
                                chromaticAberration = resolvedChromatic
                            )
                        }
                    },
                    highlight = {
                        Highlight.Default.copy(alpha = highlightAlpha)
                    },
                    shadow = if (elevatedShadow) {
                        { Shadow(radius = 18.dp, color = Color.Black.copy(alpha = 0.52f)) }
                    } else null,
                    innerShadow = if (resolvedInnerGlow > 0.02f) {
                        {
                            InnerShadow(
                                radius = resolvedInnerRadius,
                                color = Color.White,
                                alpha = resolvedInnerGlow
                            )
                        }
                    } else null,
                    onDrawSurface = {
                        if (tint != Color.Transparent) {
                            val topSheen = if (isOverlaySurface) {
                                RexLiquidGlassTokens.QUALITY_TOP_SHEEN_OVERLAY_ALPHA
                            } else {
                                RexLiquidGlassTokens.QUALITY_TOP_SHEEN_CARD_ALPHA
                            }
                            val resolvedTint = if (env.isLightTheme && (tint.red < 0.14f && tint.green < 0.20f && tint.blue < 0.34f)) {
                                RexColors.LavenderCloudSurface
                            } else {
                                tint
                            }
                            val midAlpha = if (env.isLightTheme) {
                                (resolvedTint.alpha * 0.72f).coerceIn(0.42f, 0.62f)
                            } else {
                                RexLiquidGlassTokens.resolveQualityMidAlpha(resolvedTint.alpha, isOverlaySurface)
                            }
                            val bottomAnchor = when {
                                env.isLightTheme -> RexColors.LavenderCloudSecondary.copy(alpha = 0.44f)
                                env.amoledPureBlack -> Color.Black.copy(
                                    alpha = if (isOverlaySurface) RexLiquidGlassTokens.QUALITY_BOTTOM_ANCHOR_OVERLAY_ALPHA
                                    else RexLiquidGlassTokens.QUALITY_BOTTOM_ANCHOR_CARD_ALPHA
                                )
                                else -> RexColors.DeepOceanBase.copy(
                                    alpha = if (isOverlaySurface) RexLiquidGlassTokens.QUALITY_BOTTOM_ANCHOR_OVERLAY_ALPHA
                                    else RexLiquidGlassTokens.QUALITY_BOTTOM_ANCHOR_CARD_ALPHA
                                )
                            }
                            drawRect(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = if (env.isLightTheme) 0.56f else topSheen),
                                        resolvedTint.copy(alpha = midAlpha),
                                        bottomAnchor
                                    )
                                )
                            )
                        }
                    }
                )
        }

        else -> {
            // Proper frosted glassmorphism for PERFORMANCE (and API 31-32 FROSTED fallback).
            // Strictly keep hazeBlur on acyclic overlay siblings (isOverlaySurface = true) to avoid
            // self-capture RenderNode cycles inside NavHost.
            val frostedStops = RexLiquidGlassTokens.frostedSurfaceColors(
                tint = tint,
                amoledPureBlack = env.amoledPureBlack,
                isLightTheme = env.isLightTheme,
                isHazeBacked = supportsRenderEffect && isOverlaySurface
            )
            val borderBrush = RexLiquidGlassTokens.frostedBorderBrush(
                accentColor = env.accentColor,
                isLightTheme = env.isLightTheme
            )
            val innerSheen = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(
                        alpha = if (env.isLightTheme) 0.36f else RexLiquidGlassTokens.PERF_INNER_SHEEN_TOP_ALPHA
                    ),
                    Color.Transparent,
                    Color.White.copy(
                        alpha = if (env.isLightTheme) 0.12f else RexLiquidGlassTokens.PERF_INNER_SHEEN_BOTTOM_ALPHA
                    )
                )
            )
            val baseShadowMod = if (elevatedShadow) {
                this.shadow(elevation = if (env.isLightTheme) 8.dp else 12.dp, shape = shape, clip = false)
            } else this

            if (supportsRenderEffect && isOverlaySurface) {
                val hazeBaseColor = frostedStops[1]
                val hazeTintAlpha = when {
                    env.isLightTheme -> RexLiquidGlassTokens.PERF_HAZE_BG_LIGHT_ALPHA
                    env.amoledPureBlack -> RexLiquidGlassTokens.PERF_HAZE_BG_AMOLED_ALPHA
                    else -> RexLiquidGlassTokens.PERF_HAZE_BG_DARK_ALPHA
                }
                val blurStyle = HazeBlurStyle {
                    blurRadius(
                        blurRadius.coerceIn(
                            RexLiquidGlassTokens.PERF_HAZE_BLUR_DP.dp,
                            RexLiquidGlassTokens.PERF_HAZE_BLUR_OVERLAY_DP.dp
                        )
                    )
                    noiseFactor(RexLiquidGlassTokens.PERF_HAZE_NOISE_FACTOR)
                    backgroundColor(hazeBaseColor.copy(alpha = hazeTintAlpha))
                    colorEffects(listOf(HazeColorEffect.tint(hazeBaseColor.copy(alpha = hazeTintAlpha))))
                    fallbackColorEffect(HazeColorEffect.tint(frostedStops[2]))
                }
                baseShadowMod
                    .clip(shape)
                    .hazeBlur(
                        input = HazeInput.Sources(env.overlayHazeState),
                        style = blurStyle
                    )
                    .background(innerSheen, shape)
                    .border(BorderStroke(RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp, borderBrush), shape)
            } else {
                baseShadowMod
                    .clip(shape)
                    .background(Brush.verticalGradient(colors = frostedStops), shape)
                    .background(innerSheen, shape)
                    .border(BorderStroke(RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp, borderBrush), shape)
            }
        }
    }
}
