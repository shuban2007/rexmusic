package com.rexmusic.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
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
    fun `palettes guarantee crisp WCAG contrast across 2 kinds 2 styles 3 modes light dark and amoled`() {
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
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `dynamic selectBucket scales both widgets cleanly across phones and Xiaomi Pad sizes`() {
        assertEquals(RexWidgetSizeBucket.TINY, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.COMPACT_BAR, 130, 56))
        assertEquals(RexWidgetSizeBucket.COMPACT, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.COMPACT_BAR, 200, 58))
        assertEquals(RexWidgetSizeBucket.MEDIUM, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.COMPACT_BAR, 260, 62))
        assertEquals(RexWidgetSizeBucket.WIDE, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.COMPACT_BAR, 380, 66))
        assertEquals(RexWidgetSizeBucket.TALL, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.COMPACT_BAR, 260, 120))

        assertEquals(RexWidgetSizeBucket.COMPACT, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.HERO_PLAYER, 170, 110))
        assertEquals(RexWidgetSizeBucket.MEDIUM, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.HERO_PLAYER, 250, 115))
        assertEquals(RexWidgetSizeBucket.WIDE, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.HERO_PLAYER, 340, 125))
        assertEquals(RexWidgetSizeBucket.LARGE, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.HERO_PLAYER, 300, 195))
        assertEquals(RexWidgetSizeBucket.XLARGE, RexWidgetRemoteViewsBuilder.selectBucket(RexWidgetKind.HERO_PLAYER, 380, 260))
    }

    @Test
    fun `vinyl tonearm animates drop on play lift on pause and stays static on steady refreshes`() {
        assertEquals(
            RexWidgetRemoteViewsBuilder.TonearmLayerMode.ANIMATE_DROP,
            RexWidgetRemoteViewsBuilder.resolveTonearmVisibility(isPlaying = true, previousIsPlaying = false)
        )
        assertEquals(
            RexWidgetRemoteViewsBuilder.TonearmLayerMode.ANIMATE_LIFT,
            RexWidgetRemoteViewsBuilder.resolveTonearmVisibility(isPlaying = false, previousIsPlaying = true)
        )
        assertEquals(
            RexWidgetRemoteViewsBuilder.TonearmLayerMode.STATIC_PLAYING,
            RexWidgetRemoteViewsBuilder.resolveTonearmVisibility(isPlaying = true, previousIsPlaying = true)
        )
        assertEquals(
            RexWidgetRemoteViewsBuilder.TonearmLayerMode.STATIC_PLAYING,
            RexWidgetRemoteViewsBuilder.resolveTonearmVisibility(isPlaying = true, previousIsPlaying = null)
        )
        assertEquals(
            RexWidgetRemoteViewsBuilder.TonearmLayerMode.STATIC_PAUSED,
            RexWidgetRemoteViewsBuilder.resolveTonearmVisibility(isPlaying = false, previousIsPlaying = false)
        )
        assertEquals(
            RexWidgetRemoteViewsBuilder.TonearmLayerMode.STATIC_PAUSED,
            RexWidgetRemoteViewsBuilder.resolveTonearmVisibility(isPlaying = false, previousIsPlaying = null)
        )

        val art = sampleArtBytes()
        val playing = RexWidgetState(
            trackId = 7L,
            title = "Reverse Psychology",
            artist = "Temper City",
            isPlaying = true,
            sourceKind = MusicSourceKind.SPOTIFY,
            widgetStyle = RexWidgetStyle.VINYL_STUDIO,
            hasTrack = true
        )
        val paused = playing.copy(isPlaying = false)

        for (kind in RexWidgetKind.entries) {
            val bucket = if (kind == RexWidgetKind.COMPACT_BAR) RexWidgetSizeBucket.MEDIUM else RexWidgetSizeBucket.LARGE
            val dropClicks = linkedMapOf<Int, PendingIntent>()
            val dropView = RexWidgetRemoteViewsBuilder.buildForBucket(
                context, kind, playing, art, bucket, previousIsPlaying = false,
                onClickBound = { id, pi -> dropClicks[id] = pi }
            ).apply(context, FrameLayout(context))
            assertEquals(View.VISIBLE, dropView.findViewById<View>(R.id.widget_vinyl_spin).visibility)
            assertEquals(View.VISIBLE, dropView.findViewById<View>(R.id.widget_vinyl_label).visibility)
            assertEquals(View.VISIBLE, dropView.findViewById<View>(R.id.widget_vinyl_tonearm_drop_anim).visibility)
            assertEquals(View.GONE, dropView.findViewById<View>(R.id.widget_vinyl_tonearm_lift_anim).visibility)
            assertEquals(View.GONE, dropView.findViewById<View>(R.id.widget_vinyl_tonearm).visibility)

            // Turntable tap opens PLAYER and NEVER pauses
            val ttPi = dropClicks[R.id.widget_turntable_container]
            assertNotNull("Turntable must bind PendingIntent on $kind", ttPi)
            val ttIntent = shadowOf(ttPi!!).savedIntent
            assertEquals(RexWidgetDestination.PLAYER.name, ttIntent.getStringExtra(RexWidgetIntents.EXTRA_WIDGET_DESTINATION))
            assertNotEquals(RexWidgetIntents.ACTION_PLAY_PAUSE, ttIntent.action)

            // Lift transition on playing -> paused
            val liftView = RexWidgetRemoteViewsBuilder.buildForBucket(
                context, kind, paused, art, bucket, previousIsPlaying = true
            ).apply(context, FrameLayout(context))
            assertEquals(View.GONE, liftView.findViewById<View>(R.id.widget_vinyl_spin).visibility)
            assertEquals(View.VISIBLE, liftView.findViewById<View>(R.id.widget_vinyl_label).visibility)
            assertEquals(View.GONE, liftView.findViewById<View>(R.id.widget_vinyl_tonearm_drop_anim).visibility)
            assertEquals(View.VISIBLE, liftView.findViewById<View>(R.id.widget_vinyl_tonearm_lift_anim).visibility)
            assertEquals(View.GONE, liftView.findViewById<View>(R.id.widget_vinyl_tonearm).visibility)

            // Steady-state reload shows static photographic arm
            val steadyView = RexWidgetRemoteViewsBuilder.buildForBucket(
                context, kind, playing, art, bucket, previousIsPlaying = null
            ).apply(context, FrameLayout(context))
            assertEquals(View.VISIBLE, steadyView.findViewById<View>(R.id.widget_vinyl_tonearm).visibility)
            assertEquals(View.GONE, steadyView.findViewById<View>(R.id.widget_vinyl_tonearm_drop_anim).visibility)
            assertEquals(View.GONE, steadyView.findViewById<View>(R.id.widget_vinyl_tonearm_lift_anim).visibility)
        }
    }

    @Test
    fun `real photographic vinyl_tonearm drawables inflate and render non-empty pixels on API 26 and 35`() {
        for (resId in intArrayOf(
            R.drawable.vinyl_tonearm_photo_paused,
            R.drawable.vinyl_tonearm_photo_playing,
            R.drawable.vinyl_tonearm_drop_anim,
            R.drawable.vinyl_tonearm_lift_anim
        )) {
            val drawable = androidx.core.content.ContextCompat.getDrawable(context, resId)
            assertNotNull("Drawable $resId must inflate cleanly", drawable)
            val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            drawable!!.setBounds(0, 0, 200, 200)
            drawable.draw(canvas)
            assertTrue("Drawable $resId must draw non-transparent pixels from real vinyl_tonearm.png", hasOpaquePixels(bmp))
        }
    }

    @Test
    fun `partial vinyl label rotation updates widget_vinyl_label bitmap cleanly without recreating platter`() {
        val art = sampleArtBytes()
        val state = RexWidgetState(trackId = 7L, widgetStyle = RexWidgetStyle.VINYL_STUDIO, hasTrack = true)
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, state, isLight = false)
        val base = RexWidgetArtworkRenderer.renderVinylLabelBase(context, RexWidgetKind.HERO_PLAYER, state, art, palette)
        assertEquals(160, base.width)
        val rotated = RexWidgetArtworkRenderer.renderRotatedVinylLabel(base, 44.0f)
        assertEquals(160, rotated.width)
        assertTrue(hasOpaquePixels(rotated))
        val rv = RexWidgetRemoteViewsBuilder.buildPartialVinylLabelRemoteViews(context, RexWidgetKind.HERO_PLAYER, rotated)
        val inflated = rv.apply(context, FrameLayout(context))
        assertNotNull(inflated.findViewById<android.widget.ImageView>(R.id.widget_vinyl_label).drawable)
    }

    @Test
    fun `vinyl platter renders crisp bounded opaque disc matching both widgets`() {
        val label = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.parseColor("#FF2D9CFF"))
        }
        val palette = RexWidgetArtworkRenderer.resolvePalette(
            context = context,
            state = RexWidgetState(widgetStyle = RexWidgetStyle.VINYL_STUDIO),
            isLight = false
        )
        val heroPlatter = RexWidgetArtworkRenderer.renderVinylPlatterLayer(
            context, RexWidgetKind.HERO_PLAYER, RexWidgetState(widgetStyle = RexWidgetStyle.VINYL_STUDIO, hasTrack = true),
            sampleArtBytes(), palette, RexWidgetSizeBucket.XLARGE
        )
        val compactPlatter = RexWidgetArtworkRenderer.renderVinylPlatterLayer(
            context, RexWidgetKind.COMPACT_BAR, RexWidgetState(widgetStyle = RexWidgetStyle.VINYL_STUDIO, hasTrack = true),
            sampleArtBytes(), palette, RexWidgetSizeBucket.TINY
        )
        assertTrue(heroPlatter.width <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertTrue(compactPlatter.width <= RexWidgetArtworkRenderer.MAX_BITMAP_SIDE_PX)
        assertTrue(hasOpaquePixels(heroPlatter))
        assertTrue(hasOpaquePixels(compactPlatter))
        assertNotNull(RexWidgetArtworkRenderer.renderVinylPlatterLayerBitmap(label, palette, 256))
    }

    @Test
    fun `all 2 kinds x 2 styles x all 7 buckets x 3 modes inflate cleanly with zero exceptions`() {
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
                        assertEquals("Midnight Echoes", inflated.findViewById<TextView>(R.id.widget_title).text.toString())
                        assertNull(
                            "widget_root must not steal clicks",
                            inflated.findViewById<View>(R.id.widget_root).takeIf { it.isClickable }
                        )
                    }
                }
            }
        }
    }

    @Test
    fun `standalone picker preview layouts inflate cleanly`() {
        val inflater = LayoutInflater.from(context)
        for (layoutRes in intArrayOf(R.layout.widget_preview_compact_bar, R.layout.widget_preview_hero_player)) {
            val view = inflater.inflate(layoutRes, FrameLayout(context), false)
            assertNotNull(view)
            assertTrue(containsText(view, context.getString(R.string.widget_preview_title)))
        }
    }

    @Test
    fun `providerClassFor maps exactly 2 widgets`() {
        assertEquals(2, RexWidgetKind.entries.size)
        assertEquals(RexCompactBarWidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.COMPACT_BAR))
        assertEquals(RexMaterial3WidgetProvider::class.java, RexWidgetProviders.providerClassFor(RexWidgetKind.HERO_PLAYER))
    }

    @Test
    fun `updateAllWidgets dispatches only placed providers across the 2 widget classes`() {
        val manager = mockk<AppWidgetManager>(relaxed = true)
        mockkStatic(AppWidgetManager::class)
        try {
            every { AppWidgetManager.getInstance(context) } returns manager
            every { manager.getAppWidgetOptions(any()) } returns Bundle()
            every { manager.getAppWidgetIds(any()) } answers {
                when (firstArg<ComponentName>().className) {
                    RexCompactBarWidgetProvider::class.java.name -> intArrayOf(20)
                    RexMaterial3WidgetProvider::class.java.name -> intArrayOf(40)
                    else -> intArrayOf()
                }
            }
            RexWidgetProviders.updateAllWidgets(context, RexWidgetState.EMPTY, null, previousIsPlaying = false)
            verify(exactly = 1) { manager.updateAppWidget(20, any()) }
            verify(exactly = 1) { manager.updateAppWidget(40, any()) }
            verify(exactly = 2) { manager.updateAppWidget(any<Int>(), any()) }
        } finally {
            unmockkStatic(AppWidgetManager::class)
        }
    }

    @Test
    fun `hero and compact share single bounded bitmap instance across breakpoints to prevent TransactionTooLargeException`() {
        val art = sampleArtBytes()
        val state = RexWidgetState(
            trackId = 55L,
            title = "Bye Bye Bye",
            artist = "*NSYNC",
            widgetStyle = RexWidgetStyle.MATERIAL_3,
            sourceKind = MusicSourceKind.SPOTIFY,
            hasTrack = true
        )
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, state, isLight = true)
        val heroCompact = RexWidgetArtworkRenderer.renderRoundedArtwork(
            context, RexWidgetKind.HERO_PLAYER, state, art, palette, RexWidgetSizeBucket.COMPACT
        )
        val heroXlarge = RexWidgetArtworkRenderer.renderRoundedArtwork(
            context, RexWidgetKind.HERO_PLAYER, state, art, palette, RexWidgetSizeBucket.XLARGE
        )
        assertTrue("Expected exact shared bitmap reference across Hero SizeF breakpoints", heroCompact === heroXlarge)
        assertEquals(224, heroXlarge.width)
        assertTrue("Single widget bitmap must stay well under Binder 1 MB cap", heroXlarge.byteCount <= 256 * 1024)

        val compactTiny = RexWidgetArtworkRenderer.renderRoundedArtwork(
            context, RexWidgetKind.COMPACT_BAR, state, art, palette, RexWidgetSizeBucket.TINY
        )
        val compactTall = RexWidgetArtworkRenderer.renderRoundedArtwork(
            context, RexWidgetKind.COMPACT_BAR, state, art, palette, RexWidgetSizeBucket.TALL
        )
        assertTrue("Expected exact shared bitmap reference across Compact SizeF breakpoints", compactTiny === compactTall)
        assertEquals(144, compactTall.width)
    }

    @Test
    fun `unified cycle mode icon and action match notification across Local YT Music and Spotify`() {
        assertEquals(R.drawable.ic_notif_shuffle_off, com.rexmusic.app.service.RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.OFF).iconRes)
        assertEquals(R.drawable.ic_notif_shuffle_on, com.rexmusic.app.service.RexNowPlayingSurfaceSync.resolveCycleModeIcon(true, RepeatMode.OFF).iconRes)
        assertEquals(R.drawable.ic_notif_repeat_all, com.rexmusic.app.service.RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.ALL).iconRes)
        assertEquals(R.drawable.ic_notif_repeat_one, com.rexmusic.app.service.RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.ONE).iconRes)

        val art = sampleArtBytes()
        for (mode in MusicSourceKind.entries) {
            val state = RexWidgetState(
                trackId = 88L,
                title = "Track",
                artist = "Artist",
                durationMs = 200_000L,
                positionMs = 100_000L,
                isPlaying = true,
                isLiked = true,
                shuffleEnabled = true,
                repeatMode = RepeatMode.OFF,
                sourceKind = mode,
                widgetStyle = RexWidgetStyle.MATERIAL_3,
                hasTrack = true
            )
            val clicks = linkedMapOf<Int, PendingIntent>()
            val view = RexWidgetRemoteViewsBuilder.buildForBucket(
                context, RexWidgetKind.HERO_PLAYER, state, art, RexWidgetSizeBucket.LARGE,
                onClickBound = { id, pi -> clicks[id] = pi }
            ).apply(context, FrameLayout(context))
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_btn_mode_cycle).visibility)
            assertEquals(View.GONE, view.findViewById<View>(R.id.widget_btn_repeat).visibility)
            assertEquals(
                RexWidgetIntents.ACTION_CYCLE_MODE,
                shadowOf(clicks[R.id.widget_btn_mode_cycle]!!).savedIntent.action
            )
        }

        val partial = RexWidgetRemoteViewsBuilder.buildPartialProgressRemoteViews(
            context,
            RexWidgetKind.HERO_PLAYER,
            RexWidgetState(trackId = 88L, durationMs = 200_000L, positionMs = 100_000L, sourceKind = MusicSourceKind.SPOTIFY, hasTrack = true)
        )
        assertNotNull(partial)
        val inflated = partial!!.apply(context, FrameLayout(context))
        assertEquals(View.VISIBLE, inflated.findViewById<View>(R.id.widget_progress_spotify).visibility)
        assertEquals(5000, inflated.findViewById<android.widget.ProgressBar>(R.id.widget_progress_spotify).progress)
        assertEquals("1:40", inflated.findViewById<TextView>(R.id.widget_time_elapsed).text.toString())
        assertEquals("3:20", inflated.findViewById<TextView>(R.id.widget_time_total).text.toString())
        // Compact Hero layout has no progress bar, so partial progress update safely returns null
        assertNull(
            RexWidgetRemoteViewsBuilder.buildPartialProgressRemoteViews(
                context,
                RexWidgetKind.HERO_PLAYER,
                RexWidgetState(trackId = 88L, durationMs = 200_000L, positionMs = 100_000L, hasTrack = true),
                bucket = RexWidgetSizeBucket.COMPACT
            )
        )
        // Single-layout RemoteViews matches live options bucket directly without RemoteViews(Map)
        val opts = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
            putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 190)
        }
        val singleRv = RexWidgetRemoteViewsBuilder.buildSingleWidgetRemoteViews(
            context = context,
            kind = RexWidgetKind.HERO_PLAYER,
            state = RexWidgetState(
                trackId = 91L,
                title = "Single Layout",
                artist = "Rex",
                durationMs = 100_000L,
                positionMs = 40_000L,
                isPlaying = true,
                isLiked = false,
                widgetStyle = RexWidgetStyle.MATERIAL_3,
                hasTrack = true
            ),
            artworkBytes = art,
            options = opts
        )
        val singleView = singleRv.apply(context, FrameLayout(context))
        assertEquals("Single Layout", singleView.findViewById<TextView>(R.id.widget_title).text.toString())
        assertEquals(4000, singleView.findViewById<android.widget.ProgressBar>(R.id.widget_progress_local).progress)
        assertEquals("0:40", singleView.findViewById<TextView>(R.id.widget_time_elapsed).text.toString())
        assertEquals("1:40", singleView.findViewById<TextView>(R.id.widget_time_total).text.toString())
    }

    @Test
    fun `optimistic play pause like spin and home feed autoplay helper work cleanly`() {
        val vinylPlaying = RexWidgetState(
            trackId = 5L,
            title = "Spin Track",
            artist = "Artist",
            isPlaying = false,
            widgetStyle = RexWidgetStyle.VINYL_STUDIO,
            hasTrack = true
        )
        val optView = RexWidgetRemoteViewsBuilder.buildOptimisticPlayPauseRemoteViews(
            context, RexWidgetKind.HERO_PLAYER, vinylPlaying, RexWidgetSizeBucket.LARGE, nextIsPlaying = true
        ).apply(context, FrameLayout(context))
        assertEquals(View.VISIBLE, optView.findViewById<View>(R.id.widget_vinyl_spin).visibility)
        assertEquals(View.VISIBLE, optView.findViewById<View>(R.id.widget_vinyl_tonearm_drop_anim).visibility)

        val optPaused = RexWidgetRemoteViewsBuilder.buildOptimisticPlayPauseRemoteViews(
            context, RexWidgetKind.COMPACT_BAR, vinylPlaying.copy(isPlaying = true), RexWidgetSizeBucket.WIDE, nextIsPlaying = false
        ).apply(context, FrameLayout(context))
        assertEquals(View.GONE, optPaused.findViewById<View>(R.id.widget_vinyl_spin).visibility)
        assertEquals(View.VISIBLE, optPaused.findViewById<View>(R.id.widget_vinyl_tonearm_lift_anim).visibility)

        assertNotNull(
            RexWidgetRemoteViewsBuilder.buildOptimisticLikeRemoteViews(
                context, RexWidgetKind.HERO_PLAYER, vinylPlaying, RexWidgetSizeBucket.WIDE, nextIsLiked = true
            )
        )
        assertEquals("0:05", RexWidgetRemoteViewsBuilder.formatWidgetDuration(5_200L))
        assertEquals("1:02:03", RexWidgetRemoteViewsBuilder.formatWidgetDuration(3_723_000L))

        val t1 = com.rexmusic.app.domain.model.OnlineCatalogTrack(videoId = "sp:111", title = "First", artist = "A")
        val t2 = com.rexmusic.app.domain.model.OnlineCatalogTrack(videoId = "yt222", title = "Second", artist = "B")
        val feed = com.rexmusic.app.domain.model.OnlineHomeFeed(
            shelves = listOf(
                com.rexmusic.app.domain.model.OnlineHomeShelf(
                    id = "quick_picks",
                    title = "Quick Picks",
                    items = listOf(
                        com.rexmusic.app.domain.model.OnlineCatalogCard(
                            itemType = com.rexmusic.app.domain.model.OnlineItemType.SONG,
                            title = "First",
                            track = t1
                        )
                    )
                )
            ),
            historyTracks = listOf(t1, t2)
        )
        val picked = com.rexmusic.app.service.MusicPlaybackService.pickFirstPlayableHomeFeedTracks(feed)
        assertEquals(2, picked.size)
        assertEquals("sp:111", picked.first().videoId)
        assertEquals("yt222", picked[1].videoId)
    }

    @Test
    fun `RexWidgetSyncEngine cleanly isolates style switches live position ticks and generation guards`() {
        val base = RexWidgetState(
            trackId = 12L,
            title = "Song",
            artist = "Artist",
            durationMs = 200_000L,
            positionMs = 15_000L,
            isPlaying = true,
            widgetStyle = RexWidgetStyle.MATERIAL_3,
            hasTrack = true
        )
        val initial = RexWidgetSyncEngine.planUpdate(
            previousState = null,
            previousTransitionKey = null,
            previousNightMask = RexWidgetSyncEngine.UNKNOWN_NIGHT_MASK,
            previousProgressBucket = -1L,
            rawNextState = base,
            artworkHash = 11,
            nextNightMask = 0
        )
        assertEquals(RexWidgetSyncEngine.UpdateAction.FULL_STYLE_SWITCH, initial.action)
        assertNull(initial.previousIsPlayingForAnimation)

        // 1s live position advance triggers PARTIAL_PROGRESS_ONLY (never NO_OP and never full redraw)
        val tick = RexWidgetSyncEngine.planUpdate(
            previousState = initial.sanitizedState,
            previousTransitionKey = initial.transitionKey,
            previousNightMask = initial.effectiveNightModeMask,
            previousProgressBucket = RexWidgetSyncEngine.progressBucketMs(initial.sanitizedState),
            rawNextState = base.copy(positionMs = 16_200L),
            artworkHash = 11,
            nextNightMask = 0
        )
        assertEquals(RexWidgetSyncEngine.UpdateAction.PARTIAL_PROGRESS_ONLY, tick.action)

        // Switching Material 3 -> Vinyl forces FULL_STYLE_SWITCH with steady-state arm (previousIsPlaying = null)
        val styleSwitch = RexWidgetSyncEngine.planUpdate(
            previousState = tick.sanitizedState,
            previousTransitionKey = tick.transitionKey,
            previousNightMask = tick.effectiveNightModeMask,
            previousProgressBucket = RexWidgetSyncEngine.progressBucketMs(tick.sanitizedState),
            rawNextState = tick.sanitizedState.copy(widgetStyle = RexWidgetStyle.VINYL_STUDIO),
            artworkHash = 11,
            nextNightMask = 0
        )
        assertEquals(RexWidgetSyncEngine.UpdateAction.FULL_STYLE_SWITCH, styleSwitch.action)
        assertNull("Style switch must land cleanly in steady state", styleSwitch.previousIsPlayingForAnimation)

        // Generation guard rejects stale partial updates from before a style switch
        val oldGen = RexWidgetSyncEngine.currentGeneration()
        val newGen = RexWidgetSyncEngine.nextGeneration()
        assertFalse(RexWidgetSyncEngine.isGenerationCurrent(oldGen))
        assertTrue(RexWidgetSyncEngine.isGenerationCurrent(newGen))

        // Out-of-bounds position gets safely clamped to durationMs
        val clamped = RexWidgetSyncEngine.sanitizeState(base.copy(positionMs = 999_999L))
        assertEquals(200_000L, clamped.positionMs)

        // Fresh immutable bitmap returned per rotation call so HyperOS GPU texture cache never aliases
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, base.copy(widgetStyle = RexWidgetStyle.VINYL_STUDIO), isLight = false)
        val labelBase = RexWidgetArtworkRenderer.renderVinylLabelBase(context, RexWidgetKind.HERO_PLAYER, base, sampleArtBytes(), palette)
        val frame1 = RexWidgetArtworkRenderer.renderRotatedVinylLabel(labelBase, 10f)
        val frame2 = RexWidgetArtworkRenderer.renderRotatedVinylLabel(labelBase, 22f)
        assertTrue(frame1 !== frame2)
    }

    @Test
    fun `buildRexWidgetState reads live positionMs instead of stale uiState positionMs`() {
        val track = com.rexmusic.app.domain.model.Track(
            id = 42L,
            contentUri = "https://example.com/track",
            title = "Live Track",
            artist = "Artist",
            album = "Album",
            durationMs = 180_000L
        )
        val staleUi = com.rexmusic.app.domain.model.PlaybackUiState(
            currentTrack = track,
            isPlaying = true,
            durationMs = 180_000L,
            positionMs = 0L
        )
        val state = RexWidgetUpdateCoordinator.buildRexWidgetState(
            playbackState = staleUi,
            livePositionMs = 74_500L,
            activeNotificationSource = com.rexmusic.app.domain.source.MusicSourceKind.SPOTIFY,
            prefs = com.rexmusic.app.core.preferences.UserPreferencesSnapshot()
        )
        assertEquals(74_500L, state.positionMs)
        assertEquals(74_500f / 180_000f, state.progressFraction, 0.001f)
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
