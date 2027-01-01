package com.rexmusic.app

import androidx.compose.ui.graphics.Color
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.VisualizerFrame
import com.rexmusic.app.ui.components.SmoothVisualizerState
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class LiquidGlassAndVisualizerContinuityTest {

    @Test
    fun `Liquid Glass applies Deep Ocean dark, Pure Black AMOLED, and Lavender Cloud light without affecting Vinyl or M3`() {
        // Dark mode, AMOLED OFF -> Deep Ocean
        RexColors.applyPalette(RexAppThemeStyle.LIQUID_GLASS, isLightTheme = false, amoledPureBlack = false)
        assertEquals(Color(0xFF071D2B), RexColors.Obsidian)
        assertEquals(Color(0xFF102F48), RexColors.DeepSlate)
        assertEquals(Color(0xFF172B49), RexColors.GlassSurface)

        // Dark mode, AMOLED ON -> Pure Black #000000
        RexColors.applyPalette(RexAppThemeStyle.LIQUID_GLASS, isLightTheme = false, amoledPureBlack = true)
        assertEquals(Color(0xFF000000), RexColors.Obsidian)

        // Light mode (even if AMOLED pref is true) -> Lavender Cloud
        RexColors.applyPalette(RexAppThemeStyle.LIQUID_GLASS, isLightTheme = true, amoledPureBlack = true)
        assertEquals(Color(0xFFF0EDFA), RexColors.Obsidian)
        assertEquals(Color(0xFFE8EEFA), RexColors.DeepSlate)
        assertEquals(Color(0xFFF7F3FC), RexColors.GlassSurface)

        // Performance frosted tokens match Deep Ocean / Lavender Cloud
        assertEquals(Color(0xFF071D2B), RexLiquidGlassTokens.PERF_DARK_SLATE_BOTTOM)
        assertEquals(Color(0xFF102F48), RexLiquidGlassTokens.PERF_DARK_SLATE_MID)
        assertEquals(Color(0xFF172B49), RexLiquidGlassTokens.PERF_DARK_SLATE_TOP)
        assertEquals(Color(0xFFF0EDFA), RexLiquidGlassTokens.PERF_LIGHT_FROST_MID)
        assertEquals(Color(0xFFE8EEFA), RexLiquidGlassTokens.PERF_LIGHT_FROST_BOTTOM)
        assertEquals(Color(0xFFF7F3FC), RexLiquidGlassTokens.PERF_LIGHT_FROST_TOP)

        // Other themes stay isolated and untouched
        RexColors.applyPalette(RexAppThemeStyle.MATERIAL_3, isLightTheme = false, amoledPureBlack = false)
        assertNotEquals(Color(0xFF071D2B), RexColors.Obsidian)
        assertEquals(Color(0xFF121316), RexColors.Obsidian)

        RexColors.applyPalette(RexAppThemeStyle.VINYL_STUDIO, isLightTheme = true, amoledPureBlack = false)
        assertNotEquals(Color(0xFFF0EDFA), RexColors.Obsidian)
        assertEquals(Color(0xFFF3F0EA), RexColors.Obsidian)
    }

    @Test
    fun `SmoothVisualizerState wave and ribbon harmonics stay C0 continuous across dozens of 2PI wraps`() {
        val state = SmoothVisualizerState(sampleCount = 72)
        val frame = VisualizerFrame(
            bassEnergy = 0.72f,
            midEnergy = 0.55f,
            highEnergy = 0.40f,
            overallEnergy = 0.65f,
            bands = List(16) { 0.5f }
        )
        val dt = 1f / 60f
        val theta = (17f / 72f) * (2.0 * PI).toFloat()

        // Prime state first
        repeat(60) {
            state.step(frame, intensity = 1f, dtSec = dt, style = AlbumVisualizerStyle.WAVE_STROKE)
        }

        var prevLayerVal = FloatArray(3) { i ->
            0.50f * abs(sin(theta * 2f + state.layerPhaseA(i))) +
                0.30f * abs(sin(theta * 3f - state.layerPhaseB(i))) +
                0.20f * abs(cos(theta * 5f + state.layerPhaseC(i)))
        }
        var prevRibbonVal = FloatArray(3) { i ->
            0.46f * sin(theta * 3f + state.ribbonPhaseA(i)) +
                0.32f * sin(theta * 5f - state.ribbonPhaseB(i)) +
                0.22f * cos(theta * 7f + state.ribbonPhaseC(i))
        }

        var maxLayerDelta = 0f
        var maxRibbonDelta = 0f

        // Simulate 4,000 frames (~66 seconds -> dozens of full 2*PI phase wraps on every accumulator!)
        repeat(4_000) {
            state.step(frame, intensity = 1f, dtSec = dt, style = AlbumVisualizerStyle.WAVE_STROKE)
            for (i in 0..2) {
                val lv = 0.50f * abs(sin(theta * 2f + state.layerPhaseA(i))) +
                    0.30f * abs(sin(theta * 3f - state.layerPhaseB(i))) +
                    0.20f * abs(cos(theta * 5f + state.layerPhaseC(i)))
                val rv = 0.46f * sin(theta * 3f + state.ribbonPhaseA(i)) +
                    0.32f * sin(theta * 5f - state.ribbonPhaseB(i)) +
                    0.22f * cos(theta * 7f + state.ribbonPhaseC(i))
                maxLayerDelta = maxOf(maxLayerDelta, abs(lv - prevLayerVal[i]))
                maxRibbonDelta = maxOf(maxRibbonDelta, abs(rv - prevRibbonVal[i]))
                prevLayerVal[i] = lv
                prevRibbonVal[i] = rv
            }
        }

        // Before this fix, non-integer phase multipliers jumped by >0.40 on wrap.
        // Now every single frame transition stays well under 0.08 (silky continuous motion)!
        assertTrue("Layer wave jump detected: maxLayerDelta=$maxLayerDelta", maxLayerDelta < 0.08f)
        assertTrue("Ribbon wave jump detected: maxRibbonDelta=$maxRibbonDelta", maxRibbonDelta < 0.08f)
    }
}
