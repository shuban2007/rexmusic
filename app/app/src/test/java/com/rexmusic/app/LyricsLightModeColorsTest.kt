package com.rexmusic.app

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.rexmusic.app.ui.screens.LIGHT_LYRICS_INK
import com.rexmusic.app.ui.screens.LIGHT_LYRICS_SECONDARY_INK
import com.rexmusic.app.ui.screens.resolveFullScreenLyricsDimInk
import com.rexmusic.app.ui.screens.resolveFullScreenLyricsInk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

class LyricsLightModeColorsTest {

    @Test
    fun lightModeUsesDarkStoneInkWithHighContrastOnVinylAndMaterial3Backgrounds() {
        val vinylLightBg = Color(0xFFF3F0EA)
        val material3LightBg = Color(0xFFF7F9FC)

        val ink = resolveFullScreenLyricsInk(isLightMode = true)
        assertEquals(LIGHT_LYRICS_INK, ink)
        assertEquals(Color(0xFF292524), ink)

        assertTrue("Expected AAA contrast on Vinyl Light", contrast(ink, vinylLightBg) >= 12.0)
        assertTrue("Expected AAA contrast on Material 3 Light", contrast(ink, material3LightBg) >= 13.0)
        assertTrue("Expected AAA contrast for secondary stone", contrast(LIGHT_LYRICS_SECONDARY_INK, vinylLightBg) >= 6.0)
        assertTrue("Expected AAA contrast for secondary stone on M3", contrast(LIGHT_LYRICS_SECONDARY_INK, material3LightBg) >= 6.5)

        val dim = resolveFullScreenLyricsDimInk(isLightMode = true)
        assertEquals(LIGHT_LYRICS_INK.red, dim.red, 0.01f)
        assertEquals(0.36f, dim.alpha, 0.01f)
    }

    @Test
    fun darkAndLiquidGlassModesStayWhite() {
        assertEquals(Color.White, resolveFullScreenLyricsInk(isLightMode = false))
        assertEquals(Color.White.copy(alpha = 0.42f), resolveFullScreenLyricsDimInk(isLightMode = false))
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance().toDouble()
        val lb = b.luminance().toDouble()
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }
}
