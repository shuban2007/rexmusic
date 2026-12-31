package com.rexmusic.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.MainActivity
import com.rexmusic.app.RexMusicRobolectricTestApp
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.preferences.UserPreferencesSnapshot
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import com.rexmusic.app.domain.source.MusicSourceKind
import com.rexmusic.app.service.MusicPlaybackService
import com.rexmusic.app.ui.viewmodel.LibraryPendingNavigation
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35], application = RexMusicRobolectricTestApp::class)
class RexWidgetCoreTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences(RexWidgetSnapshotStore.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        File(context.cacheDir, "widget_art").deleteRecursively()
        RexWidgetActionReceiver.commandRunnerOverride = null
    }

    @After
    fun tearDown() {
        RexWidgetActionReceiver.commandRunnerOverride = null
    }

    private class TrackingWidgetActionReceiver : RexWidgetActionReceiver() {
        var acquireCount = 0
        var finishCount = 0

        override fun acquireAsyncResult(): () -> Unit {
            acquireCount += 1
            return { finishCount += 1 }
        }
    }

    @Test
    fun snapshotStore_roundTripsFullStateAndFallsBackOnEmptyOrCorruptEnums() {
        assertEquals(RexWidgetState.EMPTY, RexWidgetSnapshotStore.load(context))

        val original = RexWidgetState(
            trackId = 42L,
            title = "Midnight Vinyl",
            artist = "Rex Quartet",
            album = "After Hours",
            durationMs = 215_000L,
            positionMs = 64_500L,
            isPlaying = true,
            isBuffering = false,
            isLiked = true,
            shuffleEnabled = true,
            repeatMode = RepeatMode.ONE,
            sourceKind = MusicSourceKind.SPOTIFY,
            originBadge = "Spotify",
            appThemeStyle = RexAppThemeStyle.LIQUID_GLASS,
            themeColorMode = RexThemeColorMode.LIGHT,
            widgetStyle = RexWidgetStyle.VINYL_STUDIO,
            amoledPureBlack = false,
            hasTrack = true,
            artworkUri = "https://example.com/cover.jpg",
            updatedAtMs = 1_700_000_000_000L
        )

        RexWidgetSnapshotStore.save(context, original)
        val loaded = RexWidgetSnapshotStore.load(context)
        assertEquals(original, loaded)

        val prefs = context.getSharedPreferences(RexWidgetSnapshotStore.PREFS_NAME, Context.MODE_PRIVATE)
        val forbiddenFragments = listOf("token", "cookie", "secret", "sapisid", "client_id", "email", "password")
        for (key in prefs.all.keys) {
            val lower = key.lowercase()
            assertFalse("Snapshot prefs must never store sensitive key: $key", forbiddenFragments.any { it in lower })
        }

        prefs.edit()
            .putString("repeat_mode", "UNKNOWN_VALUE")
            .putString("source_kind", "BROKEN")
            .putString("app_theme_style", "LEGACY")
            .putString("theme_color_mode", "INVALID")
            .putString("widget_style", "UNKNOWN_WIDGET_STYLE")
            .commit()

        val recovered = RexWidgetSnapshotStore.load(context)
        assertEquals(RepeatMode.OFF, recovered.repeatMode)
        assertEquals(MusicSourceKind.LOCAL, recovered.sourceKind)
        assertEquals(RexAppThemeStyle.VINYL_STUDIO, recovered.appThemeStyle)
        assertEquals(RexThemeColorMode.SYSTEM, recovered.themeColorMode)
        assertEquals(RexWidgetStyle.MATERIAL_3, recovered.widgetStyle)
    }

    @Test
    fun artworkCache_roundTripsHandlesNegativeIdsAndPrunesOldFiles() {
        assertNull(RexWidgetSnapshotStore.saveArtworkCacheFile(context, 0L, byteArrayOf(1, 2, 3)))
        assertNull(RexWidgetSnapshotStore.saveArtworkCacheFile(context, 7L, byteArrayOf()))
        assertNull(RexWidgetSnapshotStore.loadArtworkBytes(context, 999L))

        val negativeFileName = RexWidgetSnapshotStore.artworkFileNameForTrack(-123L)
        assertFalse(negativeFileName.contains("/"))
        assertFalse(negativeFileName.contains(".."))
        assertEquals("art_n123.bin", negativeFileName)
        assertEquals("art_nmin.bin", RexWidgetSnapshotStore.artworkFileNameForTrack(Long.MIN_VALUE))

        val payload = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        val saved = RexWidgetSnapshotStore.saveArtworkCacheFile(context, -123L, payload)
        assertNotNull(saved)
        assertArrayEquals(payload, RexWidgetSnapshotStore.loadArtworkBytes(context, -123L))

        for (id in 1L..8L) {
            RexWidgetSnapshotStore.saveArtworkCacheFile(context, id, byteArrayOf(id.toByte(), 0x5A))
        }
        val dirFiles = File(context.cacheDir, "widget_art").listFiles().orEmpty()
        assertTrue("Cache dir should be bounded (actual=${dirFiles.size})", dirFiles.size <= 6)
        assertNotNull(RexWidgetSnapshotStore.loadArtworkBytes(context, 8L))
    }

    @Test
    fun buildRexWidgetState_resolvesLocalYouTubeAndSpotifyModes() {
        val localIdle = RexWidgetUpdateCoordinator.buildRexWidgetState(
            playbackState = PlaybackUiState(),
            activeNotificationSource = MusicSourceKind.LOCAL,
            prefs = UserPreferencesSnapshot(onlineModeEnabled = false, activeOnlineSource = "SPOTIFY"),
            nowMs = 100L
        )
        assertFalse(localIdle.hasTrack)
        assertEquals(MusicSourceKind.LOCAL, localIdle.sourceKind)
        assertEquals("Local", localIdle.originBadge)

        val ytIdle = RexWidgetUpdateCoordinator.buildRexWidgetState(
            playbackState = PlaybackUiState(),
            activeNotificationSource = MusicSourceKind.LOCAL,
            prefs = UserPreferencesSnapshot(onlineModeEnabled = true, activeOnlineSource = "YOUTUBE_MUSIC"),
            nowMs = 200L
        )
        assertEquals(MusicSourceKind.YOUTUBE_MUSIC, ytIdle.sourceKind)
        assertEquals("YT Music", ytIdle.originBadge)

        val spotifyIdle = RexWidgetUpdateCoordinator.buildRexWidgetState(
            playbackState = PlaybackUiState(),
            activeNotificationSource = MusicSourceKind.LOCAL,
            prefs = UserPreferencesSnapshot(onlineModeEnabled = true, activeOnlineSource = "spotify"),
            nowMs = 300L
        )
        assertEquals(MusicSourceKind.SPOTIFY, spotifyIdle.sourceKind)
        assertEquals("Spotify", spotifyIdle.originBadge)

        val spotifyTrack = Track(
            id = 77L,
            contentUri = "rexstream://sp/abc",
            title = "Neon Drift",
            artist = "Synth Lab",
            album = "Night Drive",
            durationMs = 180_000L,
            isFavorite = true,
            sourceType = TrackSource.SPOTIFY_STREAM,
            spotifyTrackId = "abc",
            artworkUri = "https://example.com/sp.jpg"
        )
        val activeSpotify = RexWidgetUpdateCoordinator.buildRexWidgetState(
            playbackState = PlaybackUiState(
                currentTrack = spotifyTrack,
                isPlaying = true,
                positionMs = 45_000L,
                durationMs = 180_000L,
                shuffleEnabled = true,
                repeatMode = RepeatMode.ALL
            ),
            activeNotificationSource = MusicSourceKind.SPOTIFY,
            prefs = UserPreferencesSnapshot(
                onlineModeEnabled = false,
                activeOnlineSource = "YOUTUBE_MUSIC",
                appThemeStyle = RexAppThemeStyle.MATERIAL_3,
                themeColorMode = RexThemeColorMode.DARK,
                amoledPureBlack = true
            ),
            nowMs = 400L
        )
        assertTrue(activeSpotify.hasTrack)
        assertEquals(MusicSourceKind.SPOTIFY, activeSpotify.sourceKind)
        assertEquals("Spotify", activeSpotify.originBadge)
        assertTrue(activeSpotify.isLiked)
        assertEquals(RexAppThemeStyle.MATERIAL_3, activeSpotify.appThemeStyle)
        assertEquals(RexThemeColorMode.DARK, activeSpotify.themeColorMode)
        assertTrue(activeSpotify.amoledPureBlack)
        assertEquals(0.25f, activeSpotify.progressFraction, 0.001f)
    }

    @Test
    fun transitionKey_suppressesOneHzPositionTicksWhilePlayingAndEmitsOnMeaningfulChanges() = runTest {
        val base = RexWidgetState(
            trackId = 10L,
            title = "Song A",
            artist = "Artist A",
            album = "Album A",
            durationMs = 200_000L,
            positionMs = 10_000L,
            isPlaying = true,
            isLiked = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.OFF,
            sourceKind = MusicSourceKind.YOUTUBE_MUSIC,
            originBadge = "YT Music",
            appThemeStyle = RexAppThemeStyle.VINYL_STUDIO,
            themeColorMode = RexThemeColorMode.SYSTEM,
            amoledPureBlack = true,
            hasTrack = true,
            updatedAtMs = 1_000L
        )

        val stream = listOf(
            base,
            base.copy(positionMs = 11_000L, updatedAtMs = 2_000L),
            base.copy(positionMs = 12_000L, updatedAtMs = 3_000L),
            base.copy(positionMs = 13_000L, updatedAtMs = 4_000L),
            base.copy(positionMs = 14_000L, updatedAtMs = 5_000L),
            base.copy(positionMs = 14_200L, isPlaying = false, updatedAtMs = 6_000L),
            base.copy(positionMs = 14_200L, isPlaying = false, isLiked = true, updatedAtMs = 7_000L),
            base.copy(positionMs = 90_000L, isPlaying = false, isLiked = true, updatedAtMs = 8_000L),
            base.copy(
                positionMs = 90_000L,
                isPlaying = false,
                isLiked = true,
                appThemeStyle = RexAppThemeStyle.LIQUID_GLASS,
                updatedAtMs = 9_000L
            ),
            base.copy(
                positionMs = 90_000L,
                isPlaying = false,
                isLiked = true,
                appThemeStyle = RexAppThemeStyle.LIQUID_GLASS,
                widgetStyle = RexWidgetStyle.VINYL_STUDIO,
                updatedAtMs = 10_000L
            )
        )

        val emittedKeys = stream.asFlow()
            .map { it.toTransitionKey(artworkHash = 123) }
            .distinctUntilChanged()
            .toList()

        // 1 initial playing + 1 paused + 1 liked + 1 paused seek + 1 app theme switch + 1 widget style switch = 6
        assertEquals(6, emittedKeys.size)
        assertNotEquals(
            base.toTransitionKey(artworkHash = 1),
            base.toTransitionKey(artworkHash = 2)
        )
        assertNotEquals(
            base.copy(widgetStyle = RexWidgetStyle.MATERIAL_3).toTransitionKey(),
            base.copy(widgetStyle = RexWidgetStyle.VINYL_STUDIO).toTransitionKey()
        )
    }

    @Test
    fun intentsAndReceiverMapping_coverAllActionsAndDestinationsWithImmutableFlags() {
        val expectedMappings = mapOf(
            RexWidgetIntents.ACTION_PLAY_PAUSE to MusicPlaybackService.CMD_WIDGET_PLAY_PAUSE,
            RexWidgetIntents.ACTION_NEXT to MusicPlaybackService.CMD_WIDGET_NEXT,
            RexWidgetIntents.ACTION_PREV to MusicPlaybackService.CMD_WIDGET_PREV,
            RexWidgetIntents.ACTION_TOGGLE_LIKE to MusicPlaybackService.CMD_TOGGLE_LIKE,
            RexWidgetIntents.ACTION_TOGGLE_SHUFFLE to MusicPlaybackService.CMD_TOGGLE_SHUFFLE,
            RexWidgetIntents.ACTION_CYCLE_REPEAT to MusicPlaybackService.CMD_CYCLE_REPEAT,
            RexWidgetIntents.ACTION_CYCLE_MODE to MusicPlaybackService.CMD_CYCLE_PLAYBACK_MODE
        )
        assertEquals(RexWidgetIntents.ALL_ACTIONS, expectedMappings.keys)
        expectedMappings.forEach { (action, command) ->
            assertEquals(command, RexWidgetActionReceiver.mapWidgetActionToSessionCommand(action))
            val pi = RexWidgetIntents.actionIntent(context, action, requestCode = 100 + action.hashCode())
            val shadow = shadowOf(pi)
            assertEquals(
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                shadow.flags and (PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
            assertEquals(action, shadow.savedIntent.action)
            assertEquals(context.packageName, shadow.savedIntent.`package`)
            assertEquals(RexWidgetActionReceiver::class.java.name, shadow.savedIntent.component?.className)
            assertTrue((shadow.savedIntent.flags and Intent.FLAG_RECEIVER_FOREGROUND) != 0)
        }
        assertNull(RexWidgetActionReceiver.mapWidgetActionToSessionCommand("com.evil.UNKNOWN"))
        assertNull(RexWidgetActionReceiver.mapWidgetActionToSessionCommand(null))

        RexWidgetDestination.entries.forEachIndexed { idx, destination ->
            assertEquals(destination, RexWidgetDestination.fromRaw(" ${destination.name.lowercase()} "))
            val pi = RexWidgetIntents.openDestinationIntent(context, destination, requestCode = 500 + idx)
            val shadow = shadowOf(pi)
            assertEquals(500 + idx, shadow.requestCode)
            assertEquals(
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                shadow.flags and (PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            )
            assertEquals(MainActivity::class.java.name, shadow.savedIntent.component?.className)
            assertEquals(destination.name, shadow.savedIntent.getStringExtra(RexWidgetIntents.EXTRA_WIDGET_DESTINATION))
            assertTrue((shadow.savedIntent.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP) != 0)
        }
        assertNull(RexWidgetDestination.fromRaw("   "))
        assertNull(RexWidgetDestination.fromRaw("SETTINGS_SECRET"))
    }

    @Test
    fun progressFraction_clampsSafelyAndOpenLikedSongsIsDistinctPendingNavigation() {
        assertEquals(0f, RexWidgetState(durationMs = 0L, positionMs = 5_000L).progressFraction, 0.0001f)
        assertEquals(0f, RexWidgetState(durationMs = 10_000L, positionMs = -500L).progressFraction, 0.0001f)
        assertEquals(1f, RexWidgetState(durationMs = 10_000L, positionMs = 15_000L).progressFraction, 0.0001f)
        assertEquals(0.5f, RexWidgetState(durationMs = 10_000L, positionMs = 5_000L).progressFraction, 0.0001f)

        val liked: LibraryPendingNavigation = LibraryPendingNavigation.OpenLikedSongs
        assertSame(LibraryPendingNavigation.OpenLikedSongs, liked)
        val label = when (liked) {
            is LibraryPendingNavigation.OpenArtist -> "artist"
            is LibraryPendingNavigation.OpenAlbum -> "album"
            is LibraryPendingNavigation.OpenPlaylist -> "playlist"
            is LibraryPendingNavigation.OpenDeviceFolders -> "folders"
            is LibraryPendingNavigation.OpenLikedSongs -> "liked"
            is LibraryPendingNavigation.OpenSpotifyFolder -> "spotify"
        }
        assertEquals("liked", label)
    }

    @Test
    fun widgetKindContract_matchesFourUnifiedWidgets() {
        assertEquals(
            listOf(
                RexWidgetKind.SEARCH_PLAYER,
                RexWidgetKind.COMPACT_BAR,
                RexWidgetKind.QUICK_HUB,
                RexWidgetKind.HERO_PLAYER
            ),
            RexWidgetKind.entries
        )
    }

    @Test
    fun actionReceiver_dispatchesOnMainLooperHandlesInvalidActionsAndAlwaysFinishes() {
        val observed = mutableListOf<Triple<String, String, Boolean>>()
        val latch = CountDownLatch(1)
        RexWidgetActionReceiver.commandRunnerOverride = { _, action, sessionAction ->
            observed += Triple(action, sessionAction, Looper.myLooper() == Looper.getMainLooper())
            latch.countDown()
        }

        val receiver = TrackingWidgetActionReceiver()
        receiver.onReceive(context, null)
        receiver.onReceive(context, Intent())
        receiver.onReceive(context, Intent("com.evil.UNKNOWN"))
        assertEquals(0, receiver.acquireCount)
        assertEquals(0, receiver.finishCount)
        assertTrue(observed.isEmpty())

        val bgThread = Thread {
            receiver.onReceive(context, Intent(RexWidgetIntents.ACTION_PLAY_PAUSE))
        }
        bgThread.start()
        bgThread.join(2_000L)

        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Expected command runner to execute on main looper", latch.await(2, TimeUnit.SECONDS))
        assertEquals(
            listOf(Triple(RexWidgetIntents.ACTION_PLAY_PAUSE, MusicPlaybackService.CMD_WIDGET_PLAY_PAUSE, true)),
            observed
        )
        assertEquals(1, receiver.acquireCount)
        assertEquals(1, receiver.finishCount)

        val failLatch = CountDownLatch(1)
        RexWidgetActionReceiver.commandRunnerOverride = { _, _, _ ->
            failLatch.countDown()
            throw IllegalStateException("simulated controller error")
        }
        val failingReceiver = TrackingWidgetActionReceiver()
        failingReceiver.onReceive(context, Intent(RexWidgetIntents.ACTION_NEXT))
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(failLatch.await(2, TimeUnit.SECONDS))
        assertEquals(1, failingReceiver.acquireCount)
        assertEquals(1, failingReceiver.finishCount)
    }

    @Test
    fun widgetStyle_derivesDefaultFromAppThemeAndPersistsExplicitOverride() = runTest {
        assertEquals(RexWidgetStyle.VINYL_STUDIO, RexWidgetStyle.defaultForAppTheme(RexAppThemeStyle.VINYL_STUDIO))
        assertEquals(RexWidgetStyle.MATERIAL_3, RexWidgetStyle.defaultForAppTheme(RexAppThemeStyle.MATERIAL_3))
        assertEquals(RexWidgetStyle.MATERIAL_3, RexWidgetStyle.defaultForAppTheme(RexAppThemeStyle.LIQUID_GLASS))

        assertEquals(
            RexWidgetStyle.VINYL_STUDIO,
            UserPreferencesSnapshot(appThemeStyle = RexAppThemeStyle.VINYL_STUDIO).widgetStyle
        )
        assertEquals(
            RexWidgetStyle.MATERIAL_3,
            UserPreferencesSnapshot(appThemeStyle = RexAppThemeStyle.MATERIAL_3).widgetStyle
        )
        assertEquals(
            RexWidgetStyle.MATERIAL_3,
            UserPreferencesSnapshot(appThemeStyle = RexAppThemeStyle.LIQUID_GLASS).widgetStyle
        )

        val prefsRepo = UserPreferencesRepository(context)
        prefsRepo.setAppThemeStyle(RexAppThemeStyle.LIQUID_GLASS)
        assertEquals(RexWidgetStyle.MATERIAL_3, prefsRepo.preferences.first().widgetStyle)

        prefsRepo.setAppThemeStyle(RexAppThemeStyle.VINYL_STUDIO)
        assertEquals(RexWidgetStyle.VINYL_STUDIO, prefsRepo.preferences.first().widgetStyle)

        prefsRepo.setAppThemeStyle(RexAppThemeStyle.MATERIAL_3)
        assertEquals(RexWidgetStyle.MATERIAL_3, prefsRepo.preferences.first().widgetStyle)

        // Explicit user override survives app theme changes
        prefsRepo.setWidgetStyle(RexWidgetStyle.VINYL_STUDIO)
        assertEquals(RexWidgetStyle.VINYL_STUDIO, prefsRepo.preferences.first().widgetStyle)
        prefsRepo.setAppThemeStyle(RexAppThemeStyle.LIQUID_GLASS)
        assertEquals(RexWidgetStyle.VINYL_STUDIO, prefsRepo.preferences.first().widgetStyle)

        prefsRepo.setWidgetStyle(RexWidgetStyle.MATERIAL_3)
        prefsRepo.setAppThemeStyle(RexAppThemeStyle.VINYL_STUDIO)
        assertEquals(RexWidgetStyle.MATERIAL_3, prefsRepo.preferences.first().widgetStyle)
    }

    @Test
    fun themeColorMode_propagatesToWidgetsEvenOnLiquidGlassAndTracksSystemNightFlips() {
        for (mode in RexThemeColorMode.entries) {
            val state = RexWidgetUpdateCoordinator.buildRexWidgetState(
                playbackState = PlaybackUiState(),
                activeNotificationSource = MusicSourceKind.LOCAL,
                prefs = UserPreferencesSnapshot(
                    appThemeStyle = RexAppThemeStyle.LIQUID_GLASS,
                    themeColorMode = mode,
                    widgetStyle = RexWidgetStyle.VINYL_STUDIO,
                    amoledPureBlack = false
                ),
                nowMs = 500L
            )
            assertEquals(RexAppThemeStyle.LIQUID_GLASS, state.appThemeStyle)
            assertEquals(mode, state.themeColorMode)
            assertEquals(RexWidgetStyle.VINYL_STUDIO, state.widgetStyle)
            assertFalse(state.amoledPureBlack)
        }

        val nightConfig = Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_YES }
        val dayConfig = Configuration().apply { uiMode = Configuration.UI_MODE_NIGHT_NO }
        assertEquals(Configuration.UI_MODE_NIGHT_YES, RexWidgetUpdateCoordinator.readUiNightModeMask(nightConfig))
        assertEquals(Configuration.UI_MODE_NIGHT_NO, RexWidgetUpdateCoordinator.readUiNightModeMask(dayConfig))
        assertEquals(Configuration.UI_MODE_NIGHT_UNDEFINED, RexWidgetUpdateCoordinator.readUiNightModeMask(null))

        assertNotEquals(
            RexWidgetUpdateCoordinator.resolveEffectiveNightModeMask(RexThemeColorMode.SYSTEM, Configuration.UI_MODE_NIGHT_YES),
            RexWidgetUpdateCoordinator.resolveEffectiveNightModeMask(RexThemeColorMode.SYSTEM, Configuration.UI_MODE_NIGHT_NO)
        )
        assertEquals(
            0,
            RexWidgetUpdateCoordinator.resolveEffectiveNightModeMask(RexThemeColorMode.LIGHT, Configuration.UI_MODE_NIGHT_YES)
        )
        assertEquals(
            0,
            RexWidgetUpdateCoordinator.resolveEffectiveNightModeMask(RexThemeColorMode.DARK, Configuration.UI_MODE_NIGHT_NO)
        )
    }
}
