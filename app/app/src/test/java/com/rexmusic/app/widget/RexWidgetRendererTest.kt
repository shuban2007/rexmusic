package com.rexmusic.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.source.MusicSourceKind
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RexWidgetRendererTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        RexWidgetArtworkRenderer.clearCache()
    }

    @After
    fun tearDown() {
        RexWidgetArtworkRenderer.clearCache()
    }

    @Test
    fun `stackBlur smooths sharp color boundary while keeping dimensions`() {
        val src = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        for (y in 0 until 32) {
            for (x in 0 until 32) {
                src.setPixel(x, y, if (x < 16) Color.RED else Color.BLUE)
            }
        }
        val blurred = RexWidgetArtworkRenderer.stackBlur(src, radius = 4)
        assertEquals(32, blurred.width)
        assertEquals(32, blurred.height)
        val edgePixel = blurred.getPixel(16, 16)
        assertTrue("Edge should blend red channel > 0", Color.red(edgePixel) > 20)
        assertTrue("Edge should blend blue channel > 0", Color.blue(edgePixel) > 20)
    }

    @Test
    fun `vinyl platter renders bounded non-empty bitmaps for paused and playing angles`() {
        val label = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF2D9CFF"))
        }
        val palette = RexWidgetArtworkRenderer.resolvePalette(
            context = context,
            kind = RexWidgetKind.VINYL_TURNTABLE,
            state = RexWidgetState(sourceKind = MusicSourceKind.LOCAL),
            isLight = false
        )

        val paused = RexWidgetArtworkRenderer.renderVinylTurntableBitmap(
            labelBitmap = label,
            tonearmBitmap = null,
            isPlaying = false,
            palette = palette,
            sizePx = 999 // must clamp <= 512
        )
        val playing = RexWidgetArtworkRenderer.renderVinylTurntableBitmap(
            labelBitmap = label,
            tonearmBitmap = null,
            isPlaying = true,
            palette = palette,
            sizePx = 220
        )

        assertTrue(paused.width <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertTrue(paused.height <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertEquals(220, playing.width)
        assertEquals(220, playing.height)
        assertTrue("Vinyl output must contain non-transparent pixels", hasOpaquePixels(paused))
        assertTrue("Tonearm playing vs paused output should differ visually", bitmapsDiffer(paused, playing))
    }

    @Test
    fun `liquid glass card renders bounded frosted backdrop with specular rim`() {
        val art = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF1DB954"))
        }
        val darkPalette = RexWidgetArtworkRenderer.resolvePalette(
            context = context,
            kind = RexWidgetKind.LIQUID_GLASS,
            state = RexWidgetState(sourceKind = MusicSourceKind.SPOTIFY, amoledPureBlack = true),
            isLight = false
        )
        val lightPalette = RexWidgetArtworkRenderer.resolvePalette(
            context = context,
            kind = RexWidgetKind.LIQUID_GLASS,
            state = RexWidgetState(sourceKind = MusicSourceKind.YOUTUBE_MUSIC, amoledPureBlack = false),
            isLight = true
        )

        val darkCard = RexWidgetArtworkRenderer.renderLiquidGlassCardBitmap(art, darkPalette, 800, 400, 28f)
        val lightCard = RexWidgetArtworkRenderer.renderLiquidGlassCardBitmap(null, lightPalette, 260, 130, 24f)

        assertTrue(darkCard.width <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertTrue(darkCard.height <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertTrue("Dark glass card must contain opaque pixels", hasOpaquePixels(darkCard))
        assertTrue("Light glass card must contain opaque pixels", hasOpaquePixels(lightCard))
        assertNotEquals(darkCard.getPixel(130, 65), lightCard.getPixel(130, 65))
        // Corner outside rounded clip should remain transparent
        assertEquals(0, Color.alpha(darkCard.getPixel(0, 0)))
    }

    @Test
    fun `palettes guarantee crisp readable contrast across themes modes and light dark amoled`() {
        val kinds = RexWidgetKind.values()
        val modes = MusicSourceKind.values()
        val lightFlags = booleanArrayOf(true, false)
        val amoledFlags = booleanArrayOf(false, true)

        for (kind in kinds) {
            for (mode in modes) {
                for (isLight in lightFlags) {
                    for (amoled in amoledFlags) {
                        val state = RexWidgetState(
                            sourceKind = mode,
                            appThemeStyle = RexAppThemeStyle.VINYL_STUDIO,
                            themeColorMode = if (isLight) RexThemeColorMode.LIGHT else RexThemeColorMode.DARK,
                            amoledPureBlack = amoled
                        )
                        val p = RexWidgetArtworkRenderer.resolvePalette(context, kind, state, isLight)
                        val titleContrast = RexWidgetArtworkRenderer.contrastRatio(p.textPrimary, p.cardBackground)
                        val playContrast = RexWidgetArtworkRenderer.contrastRatio(p.playButtonIcon, p.playButtonBg)
                        assertTrue(
                            "Low title contrast ($titleContrast) for $kind/$mode/light=$isLight/amoled=$amoled",
                            titleContrast >= 4.5
                        )
                        assertTrue(
                            "Low play contrast ($playContrast) for $kind/$mode/light=$isLight/amoled=$amoled",
                            playContrast >= 3.0
                        )
                        if (!isLight && amoled && p.effectiveTheme == RexAppThemeStyle.VINYL_STUDIO) {
                            assertEquals(Color.BLACK, p.cardBackground)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `mode accents match spec for Local YT Music and Spotify`() {
        assertEquals(Color.parseColor("#10B981"), RexWidgetArtworkRenderer.modePrimaryAccent(MusicSourceKind.LOCAL))
        assertEquals(Color.parseColor("#38BDF8"), RexWidgetArtworkRenderer.modeSecondaryAccent(MusicSourceKind.LOCAL))
        assertEquals(Color.parseColor("#FF4E45"), RexWidgetArtworkRenderer.modePrimaryAccent(MusicSourceKind.YOUTUBE_MUSIC))
        assertEquals(Color.parseColor("#1DB954"), RexWidgetArtworkRenderer.modePrimaryAccent(MusicSourceKind.SPOTIFY))
    }

    @Test
    fun `quick hub shortcuts match Offline YouTube Music and Spotify specs`() {
        val local = RexWidgetRemoteViewsBuilder.quickHubShortcutsFor(MusicSourceKind.LOCAL)
        assertEquals(
            listOf(
                RexWidgetDestination.SEARCH,
                RexWidgetDestination.LIKED_SONGS,
                RexWidgetDestination.DOWNLOADS,
                RexWidgetDestination.LIBRARY
            ),
            local.map { it.destination }
        )
        assertEquals(R.string.widget_shortcut_search, local[0].labelRes)
        assertEquals(R.drawable.ic_notif_like_on, local[1].iconRes)

        val yt = RexWidgetRemoteViewsBuilder.quickHubShortcutsFor(MusicSourceKind.YOUTUBE_MUSIC)
        assertEquals(
            listOf(
                RexWidgetDestination.SEARCH,
                RexWidgetDestination.LIKED_SONGS,
                RexWidgetDestination.DOWNLOADS,
                RexWidgetDestination.HOME
            ),
            yt.map { it.destination }
        )
        assertEquals(R.string.widget_shortcut_yt_search, yt[0].labelRes)
        assertEquals(R.string.widget_shortcut_yt_liked, yt[1].labelRes)
        assertEquals(R.drawable.ic_notif_thumb_up_on, yt[1].iconRes)

        val spotify = RexWidgetRemoteViewsBuilder.quickHubShortcutsFor(MusicSourceKind.SPOTIFY)
        assertEquals(
            listOf(
                RexWidgetDestination.SEARCH,
                RexWidgetDestination.LIKED_SONGS,
                RexWidgetDestination.LIBRARY,
                RexWidgetDestination.HOME
            ),
            spotify.map { it.destination }
        )
        assertEquals(R.drawable.ic_notif_like_on, spotify[1].iconRes)
    }

    @Test
    fun `buildResponsiveRemoteViews succeeds for every widget kind bucket and idle or active state`() {
        val artBytes = ByteArrayOutputStream().use { out ->
            Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.parseColor("#FF2D9CFF"))
            }.compress(Bitmap.CompressFormat.PNG, 90, out)
            out.toByteArray()
        }
        val activeState = RexWidgetState(
            trackId = 42L,
            title = "Midnight Echoes",
            artist = "Studio Collective",
            album = "After Hours",
            durationMs = 200_000L,
            positionMs = 75_000L,
            isPlaying = true,
            isLiked = true,
            shuffleEnabled = true,
            repeatMode = RepeatMode.ONE,
            sourceKind = MusicSourceKind.YOUTUBE_MUSIC,
            appThemeStyle = RexAppThemeStyle.LIQUID_GLASS,
            themeColorMode = RexThemeColorMode.DARK,
            amoledPureBlack = true,
            hasTrack = true
        )
        val idleState = RexWidgetState.EMPTY

        for (kind in RexWidgetKind.values()) {
            val activeRv = RexWidgetRemoteViewsBuilder.buildResponsiveRemoteViews(
                context = context,
                kind = kind,
                state = activeState,
                artworkBytes = artBytes,
                options = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 380)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 160)
                }
            )
            val idleRv = RexWidgetRemoteViewsBuilder.buildResponsiveRemoteViews(
                context = context,
                kind = kind,
                state = idleState,
                artworkBytes = null,
                options = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 160)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 120)
                }
            )
            assertNotNull("Active RemoteViews missing for $kind", activeRv)
            assertNotNull("Idle RemoteViews missing for $kind", idleRv)
        }
    }

    @Test
    fun `updateAllWidgets dispatches only placed providers matching exact provider classes`() {
        val manager = mockk<AppWidgetManager>(relaxed = true)
        mockkStatic(AppWidgetManager::class)
        try {
            every { AppWidgetManager.getInstance(context) } returns manager
            every { manager.getAppWidgetOptions(any()) } returns Bundle()
            every { manager.getAppWidgetIds(any()) } answers {
                val cn = firstArg<ComponentName>()
                when (cn.className) {
                    RexCompactBarWidgetProvider::class.java.name -> intArrayOf(11)
                    RexVinylTurntableWidgetProvider::class.java.name -> intArrayOf(22)
                    RexLiquidGlassWidgetProvider::class.java.name -> intArrayOf()
                    RexMaterial3WidgetProvider::class.java.name -> intArrayOf(44)
                    RexQuickHubWidgetProvider::class.java.name -> intArrayOf(55)
                    else -> intArrayOf()
                }
            }

            RexWidgetProviders.updateAllWidgets(context, RexWidgetState.EMPTY, null)

            verify(exactly = 1) { manager.updateAppWidget(11, any()) }
            verify(exactly = 1) { manager.updateAppWidget(22, any()) }
            verify(exactly = 1) { manager.updateAppWidget(44, any()) }
            verify(exactly = 1) { manager.updateAppWidget(55, any()) }
            verify(exactly = 4) { manager.updateAppWidget(any<Int>(), any()) }
        } finally {
            unmockkStatic(AppWidgetManager::class)
        }
    }

    @Test
    fun `providerClassFor maps all 5 kinds to concrete AppWidgetProvider classes`() {
        assertEquals(RexCompactBarWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.COMPACT_BAR))
        assertEquals(RexVinylTurntableWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.VINYL_TURNTABLE))
        assertEquals(RexLiquidGlassWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.LIQUID_GLASS))
        assertEquals(RexMaterial3WidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.MATERIAL_3))
        assertEquals(RexQuickHubWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.QUICK_HUB))
    }

    private fun hasOpaquePixels(bmp: Bitmap): Boolean {
        val stepX = maxOf(1, bmp.width / 16)
        val stepY = maxOf(1, bmp.height / 16)
        for (y in 0 until bmp.height step stepY) {
            for (x in 0 until bmp.width step stepX) {
                if (Color.alpha(bmp.getPixel(x, y)) > 200) return true
            }
        }
        return false
    }

    private fun bitmapsDiffer(a: Bitmap, b: Bitmap): Boolean {
        val w = minOf(a.width, b.width)
        val h = minOf(a.height, b.height)
        for (y in 0 until h step 4) {
            for (x in 0 until w step 4) {
                if (a.getPixel(x, y) != b.getPixel(x, y)) return true
            }
        }
        return false
    }
}
