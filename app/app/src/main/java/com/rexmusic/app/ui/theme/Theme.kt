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
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.rememberHazeState

object RexColors {
    val PureBlack = Color(0xFF000000)

    var Obsidian by mutableStateOf(Color(0xFF05070D))
        private set
    var DeepSlate by mutableStateOf(Color(0xFF0C1220))
        private set
    var GlassSurface by mutableStateOf(Color(0xFF101829))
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
            themeStyle == RexAppThemeStyle.LIQUID_GLASS -> {
                val base = if (amoledPureBlack) PureBlack else Color(0xFF05070D)
                val slate = if (amoledPureBlack) Color(0xFF05070C) else Color(0xFF0C1220)
                val glass = if (amoledPureBlack) Color(0xFF0A0F1A) else Color(0xFF101829)
                if (Obsidian != base) Obsidian = base
                if (DeepSlate != slate) DeepSlate = slate
                if (GlassSurface != glass) GlassSurface = glass
                if (ElectricBlue != Color(0xFF2D9CFF)) ElectricBlue = Color(0xFF2D9CFF)
                if (IceCyan != Color(0xFF63D2FF)) IceCyan = Color(0xFF63D2FF)
                if (NeonViolet != Color(0xFF7B61FF)) NeonViolet = Color(0xFF7B61FF)
                if (EmeraldGlow != Color(0xFF2FE6A6)) EmeraldGlow = Color(0xFF2FE6A6)
                if (WarmAmber != Color(0xFFFFB547)) WarmAmber = Color(0xFFFFB547)
                if (CrimsonRose != Color(0xFFFF4D6D)) CrimsonRose = Color(0xFFFF4D6D)
                if (TextPrimary != Color(0xFFF6F9FF)) TextPrimary = Color(0xFFF6F9FF)
                if (TextSecondary != Color(0xFFA2B1C8)) TextSecondary = Color(0xFFA2B1C8)
                if (SpecularBorder != Color(0x36FFFFFF)) SpecularBorder = Color(0x36FFFFFF)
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
    val resolvedIsLight = if (themeStyle == RexAppThemeStyle.VINYL_STUDIO || themeStyle == RexAppThemeStyle.MATERIAL_3) {
        when (themeColorMode) {
            RexThemeColorMode.SYSTEM -> !systemInDark
            RexThemeColorMode.LIGHT -> true
            RexThemeColorMode.DARK -> false
        }
    } else {
        false
    }

    RexColors.applyPalette(themeStyle, resolvedIsLight, amoledPureBlack)
    SideEffect {
        RexColors.applyPalette(themeStyle, resolvedIsLight, amoledPureBlack)
    }

    val effectiveAccent = when {
        themeStyle == RexAppThemeStyle.VINYL_STUDIO -> if (resolvedIsLight) Color(0xFF222326) else Color(0xFFE8EAEE)
        themeStyle == RexAppThemeStyle.MATERIAL_3 && resolvedIsLight -> Color(0xFF1A73E8)
        themeStyle == RexAppThemeStyle.MATERIAL_3 -> Color(0xFF8AB4F8)
        else -> accentColor
    }

    val scheme = when {
        themeStyle == RexAppThemeStyle.LIQUID_GLASS -> darkColorScheme(
            primary = accentColor,
            onPrimary = Color.White,
            secondary = RexColors.IceCyan,
            onSecondary = Color.Black,
            tertiary = RexColors.NeonViolet,
            background = if (amoledPureBlack) RexColors.PureBlack else RexColors.Obsidian,
            onBackground = RexColors.TextPrimary,
            surface = if (amoledPureBlack) Color(0xFF060912) else RexColors.DeepSlate,
            onSurface = RexColors.TextPrimary,
            surfaceVariant = RexColors.GlassSurface,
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
 * Adaptive Kyant0 AndroidLiquidGlass 2.0.2 surface modifier supporting extreme multi-tier glass
 * with chromatic dispersion, SDF depth refraction, specular highlights, and inner shadows while
 * maintaining a strictly acyclic two-layer backdrop graph (ambientBackdrop vs overlayBackdrop).
 */
@Composable
fun Modifier.adaptiveLiquidGlass(
    shape: Shape = RoundedRectangle(22.dp),
    tint: Color = Color(0xFF0E1628).copy(alpha = 0.56f),
    borderAlpha: Float = 0.24f,
    blurRadius: Dp = 16.dp,
    refractionHeight: Dp = 12.dp,
    refractionAmount: Dp = 24.dp,
    elevatedShadow: Boolean = false,
    isOverlaySurface: Boolean = false,
    chromaticDispersion: Boolean = true,
    depthRefraction: Boolean = isOverlaySurface,
    innerGlowAlpha: Float = if (isOverlaySurface) 0.24f else 0f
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
            // Brutal full Kyant0 AndroidLiquidGlass optical pipeline:
            // vibrancy() + blur() + SDF lens(depthEffect + chromaticAberration) + Highlight + InnerShadow + Shadow
            val cappedBlur = if (isOverlaySurface) blurRadius.coerceIn(14.dp, 28.dp) else blurRadius.coerceIn(8.dp, 18.dp)
            val blurPx = with(density) { cappedBlur.toPx() }
            val refHeightPx = with(density) {
                (if (isOverlaySurface) refractionHeight.coerceAtLeast(14.dp) else refractionHeight.coerceAtLeast(10.dp)).toPx()
            }
            val refAmountPx = with(density) {
                (if (isOverlaySurface) refractionAmount.coerceAtLeast(24.dp) else refractionAmount.coerceAtLeast(16.dp)).toPx()
            }
            val highlightAlpha = (borderAlpha * if (isOverlaySurface) 3.4f else 2.8f).coerceIn(0.50f, 1.0f)
            val resolvedInnerGlow = if (isOverlaySurface) innerGlowAlpha.coerceIn(0.18f, 0.90f) else 0.22f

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
                                refractionHeight = refHeightPx,
                                refractionAmount = refAmountPx,
                                depthEffect = depthRefraction || isOverlaySurface,
                                chromaticAberration = chromaticDispersion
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
                                radius = if (isOverlaySurface) 7.dp else 4.dp,
                                color = Color.White,
                                alpha = resolvedInnerGlow
                            )
                        }
                    } else null,
                    onDrawSurface = {
                        drawRect(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (isOverlaySurface) 0.20f else 0.14f),
                                    tint.copy(
                                        alpha = (tint.alpha * if (isOverlaySurface) 0.66f else 0.72f)
                                            .coerceIn(0.16f, 0.60f)
                                    ),
                                    Color(0xFF060A14).copy(alpha = if (isOverlaySurface) 0.24f else 0.20f)
                                )
                            )
                        )
                    }
                )
        }

        effectiveMode == LiquidGlassQuality.FROSTED -> {
            if (isOverlaySurface) {
                val blurStyle = HazeBlurStyle {
                    blurRadius(blurRadius.coerceIn(14.dp, 24.dp))
                    backgroundColor(tint.copy(alpha = (tint.alpha * 0.85f).coerceIn(0.32f, 0.68f)))
                }
                this
                    .clip(shape)
                    .hazeBlur(
                        input = HazeInput.Sources(env.overlayHazeState),
                        style = blurStyle
                    )
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.17f),
                                tint.copy(alpha = 0.14f),
                                Color.Black.copy(alpha = 0.22f)
                            )
                        ),
                        shape
                    )
                    .border(
                        BorderStroke(
                            0.95.dp,
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = (borderAlpha * 2.15f).coerceAtMost(0.72f)),
                                    env.accentColor.copy(alpha = (borderAlpha * 1.15f).coerceAtMost(0.48f)),
                                    Color.White.copy(alpha = borderAlpha * 0.45f)
                                )
                            )
                        ),
                        shape
                    )
            } else {
                val cardBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.15f),
                        tint.copy(alpha = (tint.alpha * 0.80f).coerceIn(0.28f, 0.60f)),
                        Color(0xFF070C17).copy(alpha = 0.62f)
                    )
                )
                this
                    .clip(shape)
                    .background(cardBrush, shape)
                    .border(
                        BorderStroke(
                            0.9.dp,
                            Brush.linearGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = (borderAlpha * 2.0f).coerceAtMost(0.64f)),
                                    env.accentColor.copy(alpha = (borderAlpha * 1.0f).coerceAtMost(0.42f)),
                                    Color.White.copy(alpha = borderAlpha * 0.38f)
                                )
                            )
                        ),
                        shape
                    )
            }
        }

        else -> {
            val perfBrush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.08f),
                    tint.copy(alpha = (tint.alpha + 0.18f).coerceAtMost(0.88f)),
                    Color(0xFF070B14).copy(alpha = 0.90f)
                )
            )
            this
                .clip(shape)
                .background(perfBrush, shape)
                .border(
                    BorderStroke(
                        0.8.dp,
                        Color.White.copy(alpha = borderAlpha)
                    ),
                    shape
                )
        }
    }
}
