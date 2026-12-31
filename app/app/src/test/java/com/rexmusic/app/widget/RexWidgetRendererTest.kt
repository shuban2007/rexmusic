package com.rexmusic.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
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
    fun `palettes guarantee crisp WCAG contrast across all 4 kinds 2 styles 3 modes light dark and amoled`() {
        for (kind in RexWidgetKind.entries) {
            for (style in RexWidgetStyle.entries) {
                for (mode in MusicSourceKind.entries) {
                    for (isLight in booleanArrayOf(true, false)) {
                        for (amoled in booleanArrayOf(false, true)) {
                            val state = RexWidgetState(
                                sourceKind = mode,
                                widgetStyle = style,
                                appThemeStyle = RexAppThemeStyle.LIQUID_GLASS,
                                themeColorMode = if (isLight) RexThemeColorMode.LIGHT else RexThemeColorMode.DARK,
                                amoledPureBlack = amoled
                            )
                            val p = RexWidgetArtworkRenderer.resolvePalette(context, state, isLight)
                            val titleContrast = RexWidgetArtworkRenderer.contrastRatio(p.textPrimary, p.cardBackground)
                            val subtitleContrast = RexWidgetArtworkRenderer.contrastRatio(p.textSecondary, p.cardBackground)
                            val playContrast = RexWidgetArtworkRenderer.contrastRatio(p.playButtonIcon, p.playButtonBg)
                            assertTrue(
                                "Low title contrast ($titleContrast) for $kind/$style/$mode/light=$isLight/amoled=$amoled",
                                titleContrast >= 4.5
                            )
                            assertTrue(
                                "Low subtitle contrast ($subtitleContrast) for $kind/$style/$mode/light=$isLight/amoled=$amoled",
                                subtitleContrast >= 3.0
                            )
                            assertTrue(
                                "Low play contrast ($playContrast) for $kind/$style/$mode/light=$isLight/amoled=$amoled",
                                playContrast >= 3.0
                            )
                            if (style == RexWidgetStyle.VINYL_STUDIO && isLight) {
                                assertEquals(Color.parseColor("#F3F0EA"), p.cardBackground)
                            }
                            if (style == RexWidgetStyle.VINYL_STUDIO && !isLight && !amoled) {
                                assertEquals(Color.parseColor("#1C1D20"), p.cardBackground)
                            }
                            if (style == RexWidgetStyle.VINYL_STUDIO && !isLight && amoled) {
                                assertEquals(Color.parseColor("#0A0A0C"), p.cardBackground)
                            }
                            if (style == RexWidgetStyle.MATERIAL_3 && !isLight && amoled) {
                                assertEquals(Color.BLACK, p.cardBackground)
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `vinyl turntable layers render separate platter and tonearm for playing 21 deg vs paused -3_5 deg`() {
        val label = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF2D9CFF"))
        }
        val palette = RexWidgetArtworkRenderer.resolvePalette(
            context = context,
            state = RexWidgetState(
                sourceKind = MusicSourceKind.LOCAL,
                widgetStyle = RexWidgetStyle.VINYL_STUDIO
            ),
            isLight = false
        )

        assertEquals(21.0f, RexWidgetArtworkRenderer.resolveTonearmAngleDeg(isPlaying = true), 0.001f)
        assertEquals(-3.5f, RexWidgetArtworkRenderer.resolveTonearmAngleDeg(isPlaying = false), 0.001f)

        val platter = RexWidgetArtworkRenderer.renderVinylPlatterLayerBitmap(label, palette, 999)
        val armPaused = RexWidgetArtworkRenderer.renderVinylTonearmLayerBitmap(null, isPlaying = false, palette, 240)
        val armPlaying = RexWidgetArtworkRenderer.renderVinylTonearmLayerBitmap(null, isPlaying = true, palette, 240)

        assertTrue(platter.width <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertTrue(platter.height <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertTrue("Platter layer must have opaque pixels", hasOpaquePixels(platter))
        assertTrue("Tonearm layer must have opaque pixels", hasOpaquePixels(armPlaying))
        assertTrue("Tonearm playing vs paused pixels must differ", bitmapsDiffer(armPaused, armPlaying))
        assertEquals("Tonearm corner should stay transparent", 0, Color.alpha(armPlaying.getPixel(0, 0)))
    }

    @Test
    fun `mini vinyl disc renders circular opaque disc with transparent corners`() {
        val palette = RexWidgetArtworkRenderer.resolvePalette(
            context = context,
            state = RexWidgetState(widgetStyle = RexWidgetStyle.VINYL_STUDIO),
            isLight = true
        )
        val disc = RexWidgetArtworkRenderer.renderMiniVinylDiscBitmap(null, palette, 128)
        assertEquals(128, disc.width)
        assertEquals(128, disc.height)
        assertTrue("Mini vinyl must contain opaque pixels", hasOpaquePixels(disc))
        assertEquals(0, Color.alpha(disc.getPixel(0, 0)))
    }

    @Test
    fun `hero vinyl shows sheen spin when playing hides when paused and click opens PLAYER never play pause`() {
        val playingState = RexWidgetState(
            trackId = 7L,
            title = "Midnight Drive",
            artist = "RexMusic",
            durationMs = 180_000L,
            positionMs = 45_000L,
            isPlaying = true,
            sourceKind = MusicSourceKind.LOCAL,
            widgetStyle = RexWidgetStyle.VINYL_STUDIO,
            themeColorMode = RexThemeColorMode.LIGHT,
            hasTrack = true
        )
        val pausedState = playingState.copy(isPlaying = false)

        val playingClicks = linkedMapOf<Int, PendingIntent>()
        val playingRv = RexWidgetRemoteViewsBuilder.buildForBucket(
            context, RexWidgetKind.HERO_PLAYER, playingState, sampleArtBytes(), RexWidgetSizeBucket.WIDE,
            onClickBound = { id, pi -> playingClicks[id] = pi }
        )
        val pausedRv = RexWidgetRemoteViewsBuilder.buildForBucket(
            context, RexWidgetKind.HERO_PLAYER, pausedState, sampleArtBytes(), RexWidgetSizeBucket.WIDE
        )

        val playingRoot = playingRv.apply(context, FrameLayout(context))
        val pausedRoot = pausedRv.apply(context, FrameLayout(context))

        val playingSpin = playingRoot.findViewById<View>(R.id.widget_vinyl_sheen_spin)
        val pausedSpin = pausedRoot.findViewById<View>(R.id.widget_vinyl_sheen_spin)
        assertEquals(View.VISIBLE, playingSpin.visibility)
        assertEquals(View.GONE, pausedSpin.visibility)

        // widget_root must never intercept sibling button taps
        assertFalse("widget_root must not bind a PendingIntent", playingClicks.containsKey(R.id.widget_root))

        // Turntable click must open PLAYER and must NOT fire ACTION_PLAY_PAUSE
        assertNotNull(playingRoot.findViewById<View>(R.id.widget_turntable_container))
        val turntablePi = playingClicks[R.id.widget_turntable_container]
        assertNotNull("Turntable must have a bound PendingIntent", turntablePi)
        val turntableIntent = shadowOf(turntablePi!!).savedIntent
        assertEquals(RexWidgetDestination.PLAYER.name, turntableIntent.getStringExtra(RexWidgetIntents.EXTRA_WIDGET_DESTINATION))
        assertNotEquals(RexWidgetIntents.ACTION_PLAY_PAUSE, turntableIntent.action)

        // Dedicated Play/Pause button MUST broadcast ACTION_PLAY_PAUSE
        val playPi = playingClicks[R.id.widget_btn_play]
        assertNotNull("Play button must have a bound PendingIntent", playPi)
        assertEquals(RexWidgetIntents.ACTION_PLAY_PAUSE, shadowOf(playPi!!).savedIntent.action)

        // All requestCodes within a widget must be distinct so HyperOS/MIUI never collapses PendingIntents
        val requestCodes = playingClicks.values.map { shadowOf(it).requestCode }
        assertEquals(requestCodes.size, requestCodes.toSet().size)
    }

    @Test
    fun `search player search bar opens SEARCH destination cleanly`() {
        val state = RexWidgetState(
            trackId = 12L,
            title = "Nightfall",
            artist = "Studio",
            widgetStyle = RexWidgetStyle.MATERIAL_3,
            themeColorMode = RexThemeColorMode.DARK,
            hasTrack = true
        )
        val clicks = linkedMapOf<Int, PendingIntent>()
        val rv = RexWidgetRemoteViewsBuilder.buildForBucket(
            context, RexWidgetKind.SEARCH_PLAYER, state, sampleArtBytes(), RexWidgetSizeBucket.WIDE,
            onClickBound = { id, pi -> clicks[id] = pi }
        )
        val root = rv.apply(context, FrameLayout(context))
        assertNotNull(root.findViewById<View>(R.id.widget_search_bar))

        val searchPi = clicks[R.id.widget_search_bar]
        assertNotNull("Search bar must have a bound PendingIntent", searchPi)
        assertEquals(
            RexWidgetDestination.SEARCH.name,
            shadowOf(searchPi!!).savedIntent.getStringExtra(RexWidgetIntents.EXTRA_WIDGET_DESTINATION)
        )
    }

    @Test
    fun `quick hub shortcuts match mode-aware Local YouTube Music and Spotify orders`() {
        val local = RexWidgetRemoteViewsBuilder.quickHubShortcutsFor(MusicSourceKind.LOCAL)
        assertEquals(
            listOf(
                RexWidgetDestination.LIBRARY,
                RexWidgetDestination.LIKED_SONGS,
                RexWidgetDestination.DOWNLOADS,
                RexWidgetDestination.SEARCH
            ),
            local.map { it.destination }
        )
        assertEquals(R.drawable.ic_notif_like_on, local[1].iconRes)

        val yt = RexWidgetRemoteViewsBuilder.quickHubShortcutsFor(MusicSourceKind.YOUTUBE_MUSIC)
        assertEquals(
            listOf(
                RexWidgetDestination.LIKED_SONGS,
                RexWidgetDestination.DOWNLOADS,
                RexWidgetDestination.SEARCH,
                RexWidgetDestination.HOME
            ),
            yt.map { it.destination }
        )
        assertEquals(R.string.widget_shortcut_yt_liked, yt[0].labelRes)
        assertEquals(R.drawable.ic_notif_thumb_up_on, yt[0].iconRes)

        val spotify = RexWidgetRemoteViewsBuilder.quickHubShortcutsFor(MusicSourceKind.SPOTIFY)
        assertEquals(
            listOf(
                RexWidgetDestination.LIBRARY,
                RexWidgetDestination.LIKED_SONGS,
                RexWidgetDestination.SEARCH,
                RexWidgetDestination.HOME
            ),
            spotify.map { it.destination }
        )
        assertEquals(R.drawable.ic_notif_like_on, spotify[1].iconRes)

        // Verify tile PendingIntents wire to each mode-aware destination with unique requestCodes
        val state = RexWidgetState(sourceKind = MusicSourceKind.YOUTUBE_MUSIC, widgetStyle = RexWidgetStyle.MATERIAL_3)
        val clicks = linkedMapOf<Int, PendingIntent>()
        val rv = RexWidgetRemoteViewsBuilder.buildForBucket(
            context, RexWidgetKind.QUICK_HUB, state, null, RexWidgetSizeBucket.WIDE,
            onClickBound = { id, pi -> clicks[id] = pi }
        )
        val root = rv.apply(context, FrameLayout(context))

        val tileIds = intArrayOf(
            R.id.widget_hub_tile_1,
            R.id.widget_hub_tile_2,
            R.id.widget_hub_tile_3,
            R.id.widget_hub_tile_4
        )
        val expected = yt.map { it.destination.name }
        val tileRequestCodes = mutableSetOf<Int>()
        tileIds.forEachIndexed { idx, id ->
            assertNotNull(root.findViewById<View>(id))
            val pi = clicks[id]
            assertNotNull("Tile $idx must have a bound PendingIntent", pi)
            val shadow = shadowOf(pi!!)
            tileRequestCodes += shadow.requestCode
            assertEquals(expected[idx], shadow.savedIntent.getStringExtra(RexWidgetIntents.EXTRA_WIDGET_DESTINATION))
        }
        assertEquals("All 4 tiles need distinct requestCodes", 4, tileRequestCodes.size)
    }

    @Test
    fun `all 4 kinds x 2 styles x 3 buckets x 3 modes inflate cleanly with zero exceptions`() {
        val art = sampleArtBytes()
        for (kind in RexWidgetKind.entries) {
            for (style in RexWidgetStyle.entries) {
                for (bucket in RexWidgetSizeBucket.entries) {
                    for (mode in MusicSourceKind.entries) {
                        val state = RexWidgetState(
                            trackId = 99L,
                            title = "Midnight Echoes",
                            artist = "RexMusic",
                            durationMs = 200_000L,
                            positionMs = 70_000L,
                            isPlaying = mode == MusicSourceKind.SPOTIFY,
                            isLiked = true,
                            repeatMode = RepeatMode.ALL,
                            sourceKind = mode,
                            widgetStyle = style,
                            themeColorMode = if (mode == MusicSourceKind.LOCAL) RexThemeColorMode.LIGHT else RexThemeColorMode.DARK,
                            hasTrack = true
                        )
                        val rv = RexWidgetRemoteViewsBuilder.buildForBucket(context, kind, state, art, bucket)
                        val inflated = rv.apply(context, FrameLayout(context))
                        assertNotNull("Inflated view null for $kind/$style/$bucket/$mode", inflated)
                        assertEquals(
                            "Midnight Echoes",
                            inflated.findViewById<TextView>(R.id.widget_title).text.toString()
                        )
                        // widget_root must never steal taps from buttons
                        assertNull(
                            "widget_root must not override sibling clicks",
                            inflated.findViewById<View>(R.id.widget_root).takeIf { it.isClickable }
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `standalone picker preview layouts inflate cleanly with Midnight Drive placeholder`() {
        val inflater = LayoutInflater.from(context)
        val previews = intArrayOf(
            R.layout.widget_preview_search_player,
            R.layout.widget_preview_compact_bar,
            R.layout.widget_preview_quick_hub,
            R.layout.widget_preview_hero_player
        )
        for (layoutRes in previews) {
            val view = inflater.inflate(layoutRes, FrameLayout(context), false)
            assertNotNull("Preview layout failed to inflate: $layoutRes", view)
            assertTrue(
                "Preview should render real song title placeholder",
                containsText(view, context.getString(R.string.widget_preview_title))
            )
        }
    }

    @Test
    fun `providerClassFor maps exactly 4 kinds with zero LIQUID_GLASS or VINYL_TURNTABLE entries`() {
        assertEquals(4, RexWidgetKind.entries.size)
        assertFalse(RexWidgetKind.entries.any { it.name.contains("LIQUID_GLASS") || it.name.contains("VINYL_TURNTABLE") })
        assertEquals(RexSearchPlayerWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.SEARCH_PLAYER))
        assertEquals(RexCompactBarWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.COMPACT_BAR))
        assertEquals(RexQuickHubWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.QUICK_HUB))
        assertEquals(RexMaterial3WidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.HERO_PLAYER))
    }

    @Test
    fun `updateAllWidgets dispatches only placed providers across the 4 widget classes`() {
        val manager = mockk<AppWidgetManager>(relaxed = true)
        mockkStatic(AppWidgetManager::class)
        try {
            every { AppWidgetManager.getInstance(context) } returns manager
            every { manager.getAppWidgetOptions(any()) } returns Bundle()
            every { manager.getAppWidgetIds(any()) } answers {
                val cn = firstArg<ComponentName>()
                when (cn.className) {
                    RexSearchPlayerWidgetProvider::class.java.name -> intArrayOf(10)
                    RexCompactBarWidgetProvider::class.java.name -> intArrayOf(20)
                    RexQuickHubWidgetProvider::class.java.name -> intArrayOf()
                    RexMaterial3WidgetProvider::class.java.name -> intArrayOf(40)
                    else -> intArrayOf()
                }
            }

            RexWidgetProviders.updateAllWidgets(context, RexWidgetState.EMPTY, null)

            verify(exactly = 1) { manager.updateAppWidget(10, any()) }
            verify(exactly = 1) { manager.updateAppWidget(20, any()) }
            verify(exactly = 1) { manager.updateAppWidget(40, any()) }
            verify(exactly = 3) { manager.updateAppWidget(any<Int>(), any()) }
        } finally {
            unmockkStatic(AppWidgetManager::class)
        }
    }

    private fun sampleArtBytes(): ByteArray = ByteArrayOutputStream().use { out ->
        Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF2D9CFF"))
        }.compress(Bitmap.CompressFormat.PNG, 90, out)
        out.toByteArray()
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

    private fun containsText(root: View, needle: String): Boolean {
        if (root is TextView && root.text?.toString() == needle) return true
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                if (containsText(root.getChildAt(i), needle)) return true
            }
        }
        return false
    }
}
