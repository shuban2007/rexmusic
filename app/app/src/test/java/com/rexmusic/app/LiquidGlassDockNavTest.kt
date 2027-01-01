package com.rexmusic.app

import androidx.compose.ui.graphics.Color
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.ui.components.DockTabAction
import com.rexmusic.app.ui.components.RexLiquidDockRefraction
import com.rexmusic.app.ui.components.computeNextDockDragTarget
import com.rexmusic.app.ui.components.resolveDockTabAction
import com.rexmusic.app.ui.components.shouldDispatchDockDragSelection
import com.rexmusic.app.ui.navigation.RexRoutes
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.clampRefractionHeightPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class LiquidGlassDockNavTest {

    @Test
    fun slideBackToHomeFromEveryOtherTabNavigatesToHome() {
        val otherTabRoutes = listOf(
            RexRoutes.LIBRARY,
            RexRoutes.DOWNLOADS,
            RexRoutes.AUDIOLAB,
            RexRoutes.SETTINGS
        )
        otherTabRoutes.forEachIndexed { offset, route ->
            val fromIndex = offset + 1
            val tabWidthPx = 80f
            val dragBackToHome = -(fromIndex * tabWidthPx)
            val nextTarget = computeNextDockDragTarget(
                currentTarget = fromIndex.toFloat(),
                dragAmountPx = dragBackToHome,
                tabWidthPx = tabWidthPx,
                tabsCount = 5,
                isLtr = true
            )
            val targetIdx = nextTarget.roundToInt().coerceIn(0, 4)
            assertEquals("Expected drag from $route to land on Home index 0", 0, targetIdx)
            assertTrue(
                "Expected drag from index $fromIndex to Home to dispatch selection",
                shouldDispatchDockDragSelection(
                    targetIndex = targetIdx,
                    previousIndex = fromIndex,
                    selectedIndex = fromIndex
                )
            )
            assertEquals(
                "Expected sliding back to Home from $route to navigate home, not scroll-to-top",
                DockTabAction.NAVIGATE_HOME,
                resolveDockTabAction(currentRoute = route, targetRoute = RexRoutes.HOME, homeRoute = RexRoutes.HOME)
            )
        }
    }

    @Test
    fun tapHomeWhenAlreadyOnHomeScrollsToTop() {
        assertEquals(
            DockTabAction.SCROLL_HOME_TO_TOP,
            resolveDockTabAction(
                currentRoute = RexRoutes.HOME,
                targetRoute = RexRoutes.HOME,
                homeRoute = RexRoutes.HOME
            )
        )
    }

    @Test
    fun dragAndBackOntoHomeDoesNotTriggerScrollToTop() {
        val partialRight = computeNextDockDragTarget(
            currentTarget = 0f,
            dragAmountPx = 20f,
            tabWidthPx = 100f,
            tabsCount = 5,
            isLtr = true
        )
        val backToHome = computeNextDockDragTarget(
            currentTarget = partialRight,
            dragAmountPx = -20f,
            tabWidthPx = 100f,
            tabsCount = 5,
            isLtr = true
        )
        assertEquals(0, backToHome.roundToInt())
        assertFalse(
            shouldDispatchDockDragSelection(
                targetIndex = 0,
                previousIndex = 0,
                selectedIndex = 0
            )
        )
    }

    @Test
    fun dragFromNestedRouteBackToHomeNavigatesHome() {
        val nestedRoutes = listOf(
            RexRoutes.FOLDERS,
            RexRoutes.PLAYLISTS,
            RexRoutes.SEARCH,
            RexRoutes.ONLINE_ARTIST,
            RexRoutes.SPOTIFY,
            RexRoutes.DEVICES
        )
        nestedRoutes.forEach { route ->
            assertEquals(
                DockTabAction.NAVIGATE_HOME,
                resolveDockTabAction(currentRoute = route, targetRoute = RexRoutes.HOME, homeRoute = RexRoutes.HOME)
            )
        }
    }

    @Test
    fun slideBetweenTabsAndRtlClampingWorkCleanly() {
        // LTR Home -> Settings overscroll clamps at 4
        assertEquals(
            4f,
            computeNextDockDragTarget(
                currentTarget = 0f,
                dragAmountPx = 999f,
                tabWidthPx = 80f,
                tabsCount = 5,
                isLtr = true
            ),
            0.001f
        )
        // RTL Library (1) dragging right returns to Home (0)
        assertEquals(
            0f,
            computeNextDockDragTarget(
                currentTarget = 1f,
                dragAmountPx = 80f,
                tabWidthPx = 80f,
                tabsCount = 5,
                isLtr = false
            ),
            0.001f
        )
        // Transition race: currentIndex still 0 while selectedIndex already moved to 1 -> dragging to 0 dispatches
        assertTrue(
            shouldDispatchDockDragSelection(
                targetIndex = 0,
                previousIndex = 0,
                selectedIndex = 1
            )
        )
        // Tab switching vs same non-Home tab
        assertEquals(
            DockTabAction.NAVIGATE_TAB,
            resolveDockTabAction(currentRoute = RexRoutes.HOME, targetRoute = RexRoutes.LIBRARY, homeRoute = RexRoutes.HOME)
        )
        assertEquals(
            DockTabAction.NO_OP,
            resolveDockTabAction(currentRoute = RexRoutes.LIBRARY, targetRoute = RexRoutes.LIBRARY, homeRoute = RexRoutes.HOME)
        )
        // Zero/invalid width guard never produces NaN
        val guarded = computeNextDockDragTarget(
            currentTarget = 2f,
            dragAmountPx = -100f,
            tabWidthPx = 0f,
            tabsCount = 5,
            isLtr = true
        )
        assertEquals(2f, guarded, 0.001f)
    }

    @Test
    fun qualityRefractionParametersAreStrongerAndKeepReadability() {
        // Outer bar: stronger than previous (18dp height / 26dp amount / 20dp blur / 0.64f tint)
        assertTrue(RexLiquidDockRefraction.BAR_REFRACTION_HEIGHT_DP > 18f)
        assertTrue(RexLiquidDockRefraction.BAR_REFRACTION_AMOUNT_DP > 26f)
        assertTrue(RexLiquidDockRefraction.BAR_BLUR_DP < 20f)
        assertTrue(RexLiquidDockRefraction.BAR_TINT_ALPHA in 0.30f..0.52f)

        // Selector pill: stronger at rest (was 10dp/16dp/18dp blur) and pressed (was 18dp/28dp/14dp blur)
        assertTrue(RexLiquidDockRefraction.PILL_REFRACTION_HEIGHT_REST_DP > 10f)
        assertTrue(RexLiquidDockRefraction.PILL_REFRACTION_AMOUNT_REST_DP > 16f)
        val pressedHeight = RexLiquidDockRefraction.PILL_REFRACTION_HEIGHT_REST_DP +
            RexLiquidDockRefraction.PILL_REFRACTION_HEIGHT_PRESS_DELTA_DP
        val pressedAmount = RexLiquidDockRefraction.PILL_REFRACTION_AMOUNT_REST_DP +
            RexLiquidDockRefraction.PILL_REFRACTION_AMOUNT_PRESS_DELTA_DP
        val pressedBlur = RexLiquidDockRefraction.PILL_BLUR_REST_DP -
            RexLiquidDockRefraction.PILL_BLUR_PRESS_DELTA_DP
        assertTrue(pressedHeight > 18f)
        assertTrue(pressedAmount > 28f)
        assertTrue(pressedBlur >= 1f && pressedBlur < 14f)
        assertTrue(RexLiquidDockRefraction.PILL_CENTER_REST_ALPHA in 0.30f..0.48f)
    }

    @Test
    fun clampRefractionHeightPxEnforcesSafeRatioAcrossSmallDimensions() {
        val dimensions = listOf(22f, 28f, 34f, 44f, 62f)
        dimensions.forEach { minDim ->
            val maxAllowed = minDim * RexLiquidGlassTokens.MAX_REFRACTION_HEIGHT_RATIO
            val expectedClamped = minOf(26f, maxAllowed)
            assertEquals(
                "Expected 26dp raw height to clamp safely at min(26, 0.48 * $minDim)",
                expectedClamped,
                clampRefractionHeightPx(rawPx = 26f, minDimensionPx = minDim),
                0.001f
            )
            assertTrue(clampRefractionHeightPx(rawPx = 100f, minDimensionPx = minDim) <= maxAllowed)
            assertEquals(6f, clampRefractionHeightPx(rawPx = 6f, minDimensionPx = minDim), 0.001f)
        }
        // Invalid/non-finite inputs must never return negative or NaN
        assertEquals(0f, clampRefractionHeightPx(Float.NaN, 34f), 0.0f)
        assertEquals(0f, clampRefractionHeightPx(26f, Float.NaN), 0.0f)
        assertEquals(0f, clampRefractionHeightPx(Float.POSITIVE_INFINITY, 34f), 0.0f)
        assertEquals(0f, clampRefractionHeightPx(26f, Float.POSITIVE_INFINITY), 0.0f)
        assertEquals(0f, clampRefractionHeightPx(-12f, 34f), 0.0f)
        assertEquals(0f, clampRefractionHeightPx(26f, 0f), 0.0f)
        assertEquals(0f, clampRefractionHeightPx(26f, -10f), 0.0f)
    }

    @Test
    fun fullRefractionTokensMatchDockGradeOpticalParity() {
        // Depth effect & chromatic aberration enabled across all FULL_REFRACTION tiers
        assertTrue(RexLiquidGlassTokens.CARD_DEPTH_EFFECT)
        assertTrue(RexLiquidGlassTokens.CARD_CHROMATIC_ABERRATION)
        assertTrue(RexLiquidGlassTokens.OVERLAY_DEPTH_EFFECT)
        assertTrue(RexLiquidGlassTokens.OVERLAY_CHROMATIC_ABERRATION)

        // Crisp optical blur <= 10dp (cards 6..8dp, overlays 6..10dp)
        assertTrue(RexLiquidGlassTokens.CARD_BLUR_DP in 6f..8f)
        assertTrue(RexLiquidGlassTokens.OVERLAY_BLUR_DP in 6f..10f)
        assertTrue(RexLiquidGlassTokens.BUTTON_BLUR_DP <= 10f)
        assertTrue(RexLiquidGlassTokens.BUTTON_BLUR_OVERLAY_DP <= 10f)
        assertTrue(RexLiquidGlassTokens.ICON_CIRCLE_BLUR_DP <= 10f)
        assertTrue(RexLiquidGlassTokens.ICON_CIRCLE_BLUR_OVERLAY_DP <= 10f)

        // Strong lens refraction >= 18dp height / >= 32dp amount
        assertTrue(RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP >= 18f)
        assertTrue(RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP >= 32f)
        assertTrue(RexLiquidGlassTokens.OVERLAY_REFRACTION_HEIGHT_DP >= 26f)
        assertTrue(RexLiquidGlassTokens.OVERLAY_REFRACTION_AMOUNT_DP >= 44f)
        assertTrue(RexLiquidGlassTokens.BUTTON_REFRACTION_HEIGHT_DP >= 18f)
        assertTrue(RexLiquidGlassTokens.BUTTON_REFRACTION_AMOUNT_DP >= 32f)
        assertTrue(RexLiquidGlassTokens.ICON_CIRCLE_REFRACTION_HEIGHT_DP >= 18f)
        assertTrue(RexLiquidGlassTokens.ICON_CIRCLE_REFRACTION_AMOUNT_DP >= 32f)

        // Specular highlight 0.90..0.94f and calibrated washes (no heavy opaque slabs)
        assertTrue(RexLiquidGlassTokens.CARD_HIGHLIGHT_ALPHA in 0.90f..0.94f)
        assertTrue(RexLiquidGlassTokens.OVERLAY_HIGHLIGHT_ALPHA in 0.90f..0.94f)
        assertTrue(RexLiquidGlassTokens.QUALITY_TOP_SHEEN_CARD_ALPHA in 0.12f..0.18f)
        assertTrue(RexLiquidGlassTokens.QUALITY_TOP_SHEEN_OVERLAY_ALPHA in 0.12f..0.18f)
        assertTrue(RexLiquidGlassTokens.resolveQualityMidAlpha(0.84f, false) in 0.36f..0.46f)
        assertTrue(RexLiquidGlassTokens.resolveQualityMidAlpha(0.10f, true) in 0.36f..0.46f)
        assertTrue(RexLiquidGlassTokens.QUALITY_BOTTOM_ANCHOR_CARD_ALPHA in 0.38f..0.44f)
        assertTrue(RexLiquidGlassTokens.QUALITY_BOTTOM_ANCHOR_OVERLAY_ALPHA in 0.38f..0.44f)
    }

    @Test
    fun performanceFrostedOpacityFloorsAndLightSafeBranchHold() {
        val sampleSeed = Color(0xFF0E1628).copy(alpha = 0.08f)
        val dark = RexLiquidGlassTokens.frostedSurfaceColors(sampleSeed, amoledPureBlack = false, isLightTheme = false)
        val amoled = RexLiquidGlassTokens.frostedSurfaceColors(sampleSeed, amoledPureBlack = true, isLightTheme = false)
        val light = RexLiquidGlassTokens.frostedSurfaceColors(sampleSeed, amoledPureBlack = false, isLightTheme = true)
        val darkHaze = RexLiquidGlassTokens.frostedSurfaceColors(sampleSeed, amoledPureBlack = false, isLightTheme = false, isHazeBacked = true)
        val amoledHaze = RexLiquidGlassTokens.frostedSurfaceColors(sampleSeed, amoledPureBlack = true, isLightTheme = false, isHazeBacked = true)
        val lightHaze = RexLiquidGlassTokens.frostedSurfaceColors(sampleSeed, amoledPureBlack = false, isLightTheme = true, isHazeBacked = true)

        // Account for Compose sRGB 8-bit ARGB alpha quantization (e.g. 0.68 -> 173/255 = 0.6784f,
        // 0.82 -> 209/255 = 0.8196f) while guaranteeing every stop stays at the floor within 1 LSB.
        val alphaLsb = 1f / 255f
        assertTrue(dark.all { it.alpha >= 0.68f - alphaLsb })
        assertTrue(darkHaze.all { it.alpha >= 0.68f - alphaLsb })
        assertTrue(amoled.all { it.alpha >= 0.78f - alphaLsb })
        assertTrue(amoledHaze.all { it.alpha >= 0.78f - alphaLsb })
        assertTrue(light.all { it.alpha >= 0.82f - alphaLsb })
        assertTrue(lightHaze.all { it.alpha >= 0.82f - alphaLsb })

        // Light branch must stay bright frosted white (not dark slate)
        assertTrue(light.all { it.red > 0.80f && it.green > 0.80f && it.blue > 0.85f })

        // Crisp 1dp specular border tokens
        assertEquals(1f, RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP, 0.001f)
        assertTrue(RexLiquidGlassTokens.PERF_BORDER_TOP_ALPHA in 0.28f..0.38f)
        assertEquals(0.12f, RexLiquidGlassTokens.PERF_BORDER_BOTTOM_ALPHA, 0.001f)
    }

    @Test
    fun vinylStudioAndMaterial3PalettesRemainUnaffected() {
        RexColors.applyPalette(RexAppThemeStyle.VINYL_STUDIO, isLightTheme = true, amoledPureBlack = false)
        assertTrue(RexColors.isLightVinylMode)
        assertEquals(Color(0xFFF3F0EA), RexColors.Obsidian)
        assertEquals(Color(0xFFFCFBF7), RexColors.GlassSurface)

        RexColors.applyPalette(RexAppThemeStyle.MATERIAL_3, isLightTheme = true, amoledPureBlack = false)
        assertTrue(RexColors.isLightVinylMode)
        assertEquals(Color(0xFFF7F9FC), RexColors.Obsidian)
        assertEquals(Color(0xFFFFFFFF), RexColors.GlassSurface)

        RexColors.applyPalette(RexAppThemeStyle.MATERIAL_3, isLightTheme = false, amoledPureBlack = true)
        assertFalse(RexColors.isLightVinylMode)
        assertEquals(RexColors.PureBlack, RexColors.Obsidian)
        assertEquals(Color(0xFF101216), RexColors.GlassSurface)

        RexColors.applyPalette(RexAppThemeStyle.LIQUID_GLASS, isLightTheme = true, amoledPureBlack = false)
        assertFalse(RexColors.isLightVinylMode)
        assertEquals(Color(0xFFF0EDFA), RexColors.Obsidian)
        assertEquals(Color(0xFFF7F3FC), RexColors.GlassSurface)
    }
}
