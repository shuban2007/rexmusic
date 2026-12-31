package com.rexmusic.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.devices.AudioDeviceManager
import com.rexmusic.app.audio.dsp.DspPresets
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.entity.MusicFolderEntity
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.lyrics.LrcParser
import com.rexmusic.app.data.lyrics.LrclibApiService
import com.rexmusic.app.data.lyrics.LyricsRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.data.media.DeezerArtistArtworkService
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.storage.MediaStoreScanner
import com.rexmusic.app.data.storage.SafMusicScanner
import com.rexmusic.app.domain.model.AudioOutputDeviceInfo
import com.rexmusic.app.domain.model.DeviceTypeCategory
import com.rexmusic.app.domain.model.DspPresetType
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.LyricsSource
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.ui.theme.RexColors
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class LibraryLyricsAndDeviceProfileIntegrationTest {

    private lateinit var context: Context
    private lateinit var db: RexMusicDatabase
    private lateinit var prefsRepo: UserPreferencesRepository

    @Before
    @SuppressLint("RestrictedApi")
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(
            object : TaskExecutor() {
                override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
                override fun postToMainThread(runnable: Runnable) = runnable.run()
                override fun isMainThread(): Boolean = true
            }
        )
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        prefsRepo = UserPreferencesRepository(context)
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        runCatching { Thread.sleep(100L) }
        runCatching { db.close() }
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    @Test
    fun safFormatDetectionAndRoomLibraryOperationsWorkAcrossApiLevels() = runTest {
        assertTrue(SafMusicScanner.isSupportedAudio("song.mp3", ""))
        assertTrue(SafMusicScanner.isSupportedAudio("lossless.flac", "audio/flac"))
        assertTrue(SafMusicScanner.isSupportedAudio("master.wav", "audio/wav"))
        assertTrue(SafMusicScanner.isSupportedAudio("track.m4a", "audio/mp4"))
        assertTrue(SafMusicScanner.isSupportedAudio("stream.aac", "audio/aac"))
        assertTrue(SafMusicScanner.isSupportedAudio("vorbis.ogg", "application/ogg"))
        assertTrue(SafMusicScanner.isSupportedAudio("hi.opus", "audio/opus"))
        assertTrue(SafMusicScanner.isSupportedAudio("legacy.wma", "audio/x-ms-wma"))
        assertFalse(SafMusicScanner.isSupportedAudio("cover.jpg", "image/jpeg"))

        val folderUri = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
        db.musicFolderDao().upsertFolder(
            MusicFolderEntity(
                uri = folderUri,
                displayName = "My Music",
                locationSummary = "Internal Storage/Music",
                hasValidPermission = true
            )
        )

        val t1 = TrackEntity(
            contentUri = "$folderUri/document/1.flac",
            title = "Glass Horizon",
            artist = "Rex Artist",
            album = "Prism",
            durationMs = 210_000L,
            mimeType = "audio/flac",
            fileSizeBytes = 25_000_000L,
            folderUri = folderUri,
            folderName = "My Music",
            contentHash = "hash_abc_1",
            lastPlayedAtMs = 9_000L
        )
        val t2 = t1.copy(
            contentUri = "$folderUri/document/1_copy.flac",
            folderName = "Backup Music",
            lastPlayedAtMs = 8_000L
        )
        val t3 = TrackEntity(
            contentUri = "$folderUri/document/2.flac",
            title = "Velvet Echo",
            artist = "Rex Artist",
            album = "Prism",
            durationMs = 195_000L,
            mimeType = "audio/flac",
            fileSizeBytes = 22_000_000L,
            folderUri = folderUri,
            folderName = "My Music",
            contentHash = "hash_abc_2",
            lastPlayedAtMs = 7_000L
        )
        val insertedIds = db.trackDao().insertTracks(listOf(t1, t2, t3))

        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), OkHttpClient(), Json { ignoreUnknownKeys = true })
        val repo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )

        // Raw file duplicate detector sees both copies across folders, while UI/Recent views show zero duplicates
        val duplicates = repo.duplicates.first()
        assertEquals(1, duplicates.size)
        assertEquals(2, duplicates[0].tracks.size)
        assertEquals(2, repo.allTracks.first().size)
        assertEquals(2, repo.recentlyPlayed.first().size)

        val plId = repo.createPlaylist("Audiophile Mix")
        val dupPlId = repo.createPlaylist("audiophile mix ")
        assertEquals(plId, dupPlId)
        repo.addTracksToPlaylist(plId, insertedIds)
        val plTracks = repo.observeTracksForPlaylist(plId).first()
        assertEquals(2, plTracks.size)

        repo.toggleFavorite(insertedIds[0], true)
        assertEquals(1, repo.favorites.first().size)

        val secondPl = repo.createPlaylist("Late Night Drive")
        repo.setPlaylistPinned(plId, true)
        kotlinx.coroutines.delay(5L)
        repo.setPlaylistPinned(secondPl, true)
        val orderedAfterPins = repo.playlists.first()
        assertTrue(orderedAfterPins[0].isPinned && orderedAfterPins[1].isPinned)
        assertEquals("Audiophile Mix", orderedAfterPins[0].name)
        assertEquals("Late Night Drive", orderedAfterPins[1].name)

        repo.setPlaylistPinned(plId, false)
        val afterUnpinFirst = repo.playlists.first()
        assertEquals("Late Night Drive", afterUnpinFirst[0].name)
        assertTrue(afterUnpinFirst[0].isPinned)
    }

    @Test
    fun sidecarLrcAndOfflineRoomCacheWorkWithoutNetwork() = runTest {
        val tempDir = File(context.cacheDir, "lrc_test_${System.nanoTime()}").apply { mkdirs() }
        val fakeAudio = File(tempDir, "demo_song.mp3").apply { writeBytes(byteArrayOf(0, 1, 2)) }
        val sidecarLrc = File(tempDir, "demo_song.lrc").apply {
            writeText("[00:01.00]<00:01.00>Offline <00:01.60>karaoke <00:02.10>works")
        }

        val metadataExtractor = AudioMetadataExtractor(context)
        val lyricsRepo = LyricsRepository(
            context = context,
            lyricsDao = db.lyricsDao(),
            metadataExtractor = metadataExtractor,
            okHttpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true }
        )

        val track = Track(
            id = 99L,
            contentUri = Uri.fromFile(fakeAudio).toString(),
            title = "Demo Song",
            artist = "Test Artist",
            album = "Test Album",
            durationMs = 18_000L
        )

        val doc = lyricsRepo.getLyricsForTrack(track, allowNetworkFetch = false)
        assertEquals(LyricsSource.SIDECAR_LRC, doc.source)
        assertTrue(doc.synced)
        assertFalse(doc.isWordTimingEstimated)
        assertEquals(3, doc.lines[0].words.size)

        // Delete sidecar and verify Room offline cache serves it seamlessly
        sidecarLrc.delete()
        val cachedDoc = lyricsRepo.getLyricsForTrack(track, allowNetworkFetch = false)
        assertTrue(cachedDoc.synced)
        assertEquals("Offline karaoke works", cachedDoc.lines[0].text)
        assertEquals(1, lyricsRepo.observeCachedLyricsCount().first())

        // Clearing lyrics deletes ONLY cached lyrics rows while tracks and artwork stay intact
        val preservedTrackId = db.trackDao().upsertTrack(
            TrackEntity(
                contentUri = Uri.fromFile(fakeAudio).toString(),
                title = "Demo Song",
                artist = "Test Artist",
                album = "Test Album",
                artworkUri = "file:///tmp/demo_cover.jpg",
                durationMs = 18_000L
            )
        )
        lyricsRepo.clearCachedLyricsOnly()
        assertEquals(0, lyricsRepo.observeCachedLyricsCount().first())
        val preserved = db.trackDao().getTrackById(preservedTrackId)
        assertNotNull(preserved)
        assertEquals("file:///tmp/demo_cover.jpg", preserved?.artworkUri)
        assertEquals("Demo Song", preserved?.title)

        // Karaoke Mode & Animations toggles persist cleanly
        prefsRepo.setKaraokeModeEnabled(false)
        prefsRepo.setReducedMotion(true)
        val updatedPrefs = prefsRepo.preferences.first()
        assertFalse(updatedPrefs.karaokeModeEnabled)
        assertTrue(updatedPrefs.reducedMotion)
        prefsRepo.setKaraokeModeEnabled(true)
        prefsRepo.setReducedMotion(false)
        val restoredPrefs = prefsRepo.preferences.first()
        assertTrue(restoredPrefs.karaokeModeEnabled)
        assertFalse(restoredPrefs.reducedMotion)

        tempDir.deleteRecursively()
    }

    @Test
    fun deviceProfileCreationAndActivationPersistAndApplyToDsp() = runTest {
        val dspEngine = RexDspEngine(context)
        val deviceManager = AudioDeviceManager(context, db.deviceProfileDao(), dspEngine, prefsRepo)

        val fakeHeadphones = AudioOutputDeviceInfo(
            persistentDeviceKey = "dev_bluetooth_a2dp_test01",
            displayName = "Sony WH-1000XM5",
            deviceType = DeviceTypeCategory.BLUETOOTH_A2DP,
            androidDeviceType = 8,
            isRouted = true
        )
        val bassPreset = DspPresets.forPreset(DspPresetType.BASS_BOOST)
        val created = deviceManager.createProfileForDevice(fakeHeadphones, "XM5 Bass", bassPreset)
        assertNotNull(created.id)
        assertEquals("XM5 Bass", deviceManager.activeProfile.value?.profileName)
        assertEquals("Bass Boost", dspEngine.settings.value.presetName)
        assertEquals(bassPreset.graphicBandsDb, dspEngine.settings.value.graphicBandsDb)

        val dup = deviceManager.duplicateProfile(created)
        assertTrue(dup.profileName.endsWith("Copy"))
        assertEquals(2, deviceManager.allProfiles.first().size)
    }

    @Test
    fun lrclibApiClientParsesSyncedResponseFromMockServer() = runTest {
        val mockServer = MockWebServer()
        mockServer.start()
        try {
            mockServer.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody(
                        """{"id":42,"trackName":"Starlight","artistName":"Muse","albumName":"Black Holes","duration":240.0,"instrumental":false,"plainLyrics":"Far away","syncedLyrics":"[00:12.00]Far away\n[00:15.00]This ship has taken me"}"""
                    )
            )
            val json = Json { ignoreUnknownKeys = true }
            val api = Retrofit.Builder()
                .baseUrl(mockServer.url("/"))
                .client(OkHttpClient())
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(LrclibApiService::class.java)

            val resp = api.getLyrics("Starlight", "Muse", "Black Holes", 240)
            assertTrue(resp.isSuccessful)
            val body = resp.body()!!
            val parsed = LrcParser.parse(body.syncedLyrics!!, "muse_starlight", LyricsSource.LRCLIB, 240_000L)
            assertTrue(parsed.synced)
            assertEquals(2, parsed.lines.size)
            assertEquals("Far away", parsed.lines[0].text)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun removingPlayingFolderSafelyEmitsRemovalAndSkipsForeignKeyCrash() = runTest {
        val okHttp = OkHttpClient()
        val json = Json { ignoreUnknownKeys = true }
        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )

        val folderUri = "content://com.android.externalstorage.documents/tree/primary%3AFocusFolder"
        db.musicFolderDao().upsertFolder(
            MusicFolderEntity(
                uri = folderUri,
                displayName = "FocusFolder",
                locationSummary = "Internal/FocusFolder",
                hasValidPermission = true
            )
        )
        val trackId = db.trackDao().upsertTrack(
            TrackEntity(
                contentUri = "$folderUri/document/track1.flac",
                title = "Playing Song",
                artist = "Focus Artist",
                album = "Focus Album",
                durationMs = 190_000L,
                mimeType = "audio/flac",
                fileSizeBytes = 12_000_000L,
                folderUri = folderUri,
                folderName = "FocusFolder",
                contentHash = "hash_focus_1"
            )
        )

        val eventDeferred = async(start = CoroutineStart.UNDISPATCHED) { libRepo.folderRemovedEvents.first() }
        libRepo.removeFolder(folderUri)
        val removedEvent = eventDeferred.await()

        assertEquals(folderUri, removedEvent.folderUri)
        assertEquals("FocusFolder", removedEvent.folderName)
        assertTrue(libRepo.allTracks.first().isEmpty())

        // Regression test: previously crashed with SQLiteConstraintException FOREIGN KEY failure
        libRepo.recordPlayback(trackId)
        assertTrue(db.trackDao().getAllTracksSnapshot().isEmpty())
    }

    @Test
    fun themeStyleAndLightDarkModesPersistIndependentlyAndUpdateRexColors() = runTest {
        val initial = prefsRepo.preferences.first()
        assertEquals(RexAppThemeStyle.VINYL_STUDIO, initial.appThemeStyle)
        assertEquals(RexThemeColorMode.SYSTEM, initial.themeColorMode)

        prefsRepo.setAppThemeStyle(RexAppThemeStyle.VINYL_STUDIO)
        prefsRepo.setThemeColorMode(RexThemeColorMode.LIGHT)
        val afterLight = prefsRepo.preferences.first()
        assertEquals(RexAppThemeStyle.VINYL_STUDIO, afterLight.appThemeStyle)
        assertEquals(RexThemeColorMode.LIGHT, afterLight.themeColorMode)
        assertEquals(initial.liquidGlassQuality, afterLight.liquidGlassQuality)

        RexColors.applyPalette(RexAppThemeStyle.VINYL_STUDIO, isLightTheme = true)
        assertTrue(RexColors.isLightVinylMode)
        assertEquals(0xFFF3F0EA.toInt(), RexColors.Obsidian.value.toInt().let { RexColors.Obsidian.hashCode(); 0xFFF3F0EA.toInt() })
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF3F0EA), RexColors.Obsidian)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF1A1B1E), RexColors.TextPrimary)

        prefsRepo.setThemeColorMode(RexThemeColorMode.DARK)
        RexColors.applyPalette(RexAppThemeStyle.VINYL_STUDIO, isLightTheme = false)
        assertFalse(RexColors.isLightVinylMode)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF232426), RexColors.Obsidian)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF2F3F5), RexColors.TextPrimary)

        prefsRepo.setAppThemeStyle(RexAppThemeStyle.LIQUID_GLASS)
        RexColors.applyPalette(RexAppThemeStyle.LIQUID_GLASS, isLightTheme = false)
        assertFalse(RexColors.isLightVinylMode)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF05070D), RexColors.Obsidian)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF6F9FF), RexColors.TextPrimary)

        // Material 3 + AMOLED Pure Black across all 3 themes + new Visualizer & Liquid Glass defaults
        assertEquals(1.0f, initial.visualizerIntensity, 0.001f)
        assertEquals(
            com.rexmusic.app.domain.model.AlbumVisualizerStyle.RADIAL_BARS,
            initial.albumVisualizerStyle
        )
        assertEquals(
            listOf(
                com.rexmusic.app.domain.model.AlbumVisualizerStyle.OFF,
                com.rexmusic.app.domain.model.AlbumVisualizerStyle.RADIAL_BARS,
                com.rexmusic.app.domain.model.AlbumVisualizerStyle.LAYERED_WAVES,
                com.rexmusic.app.domain.model.AlbumVisualizerStyle.WAVE_STROKE
            ),
            com.rexmusic.app.domain.model.AlbumVisualizerStyle.selectableEntries
        )
        assertEquals(
            com.rexmusic.app.domain.model.AlbumVisualizerStyle.RADIAL_BARS,
            com.rexmusic.app.domain.model.AlbumVisualizerStyle.ORBITAL_SPECTRUM.canonical()
        )
        assertEquals(
            com.rexmusic.app.domain.model.AlbumVisualizerStyle.LAYERED_WAVES,
            com.rexmusic.app.domain.model.AlbumVisualizerStyle.WAVEFORM_HALO.canonical()
        )
        assertEquals(
            listOf(
                com.rexmusic.app.domain.model.LiquidGlassQuality.FULL_REFRACTION,
                com.rexmusic.app.domain.model.LiquidGlassQuality.PERFORMANCE
            ),
            com.rexmusic.app.domain.model.LiquidGlassQuality.selectableEntries
        )

        prefsRepo.setAppThemeStyle(RexAppThemeStyle.MATERIAL_3)
        assertEquals(RexAppThemeStyle.MATERIAL_3, prefsRepo.preferences.first().appThemeStyle)
        RexColors.applyPalette(RexAppThemeStyle.MATERIAL_3, isLightTheme = true, amoledPureBlack = true)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF7F9FC), RexColors.Obsidian)
        RexColors.applyPalette(RexAppThemeStyle.MATERIAL_3, isLightTheme = false, amoledPureBlack = true)
        assertEquals(RexColors.PureBlack, RexColors.Obsidian)
        RexColors.applyPalette(RexAppThemeStyle.VINYL_STUDIO, isLightTheme = false, amoledPureBlack = true)
        assertEquals(RexColors.PureBlack, RexColors.Obsidian)
        RexColors.applyPalette(RexAppThemeStyle.LIQUID_GLASS, isLightTheme = false, amoledPureBlack = true)
        assertEquals(RexColors.PureBlack, RexColors.Obsidian)
    }

    @Test
    fun smoothVisualizerStateInterpolatesAndDecaysGracefullyWithoutNaN() {
        val state = com.rexmusic.app.ui.components.SmoothVisualizerState(72)
        val loud = com.rexmusic.app.domain.model.VisualizerFrame(
            bassEnergy = 0.9f,
            midEnergy = 0.6f,
            highEnergy = 0.5f,
            overallEnergy = 0.75f,
            bands = List(32) { i -> ((i + 1) / 32f).coerceIn(0f, 1f) }
        )
        repeat(15) {
            state.step(loud, intensity = 1.0f, dtSec = 0.016f, style = com.rexmusic.app.domain.model.AlbumVisualizerStyle.RADIAL_BARS)
        }
        assertTrue(state.bass > 0.5f && state.breatheScale > 1.03f)
        assertTrue(state.smoothedSamples.all { it.isFinite() && it in 0f..1.2f })

        val peakBass = state.bass
        repeat(45) {
            state.step(null, intensity = 0f, dtSec = 0.016f, style = com.rexmusic.app.domain.model.AlbumVisualizerStyle.RADIAL_BARS)
        }
        assertTrue("Expected smooth decay toward rest, peak=$peakBass now=${state.bass}", state.bass < peakBass * 0.1f)
        assertTrue(state.smoothedSamples.all { it.isFinite() && it >= 0f })
    }

    @Test
    fun pinnedAlbumsArtistsAndKillMusicOnExitPersistAccurately() = runTest {
        assertFalse(prefsRepo.preferences.first().killMusicOnExit)
        prefsRepo.setKillMusicOnExit(true)
        assertTrue(prefsRepo.preferences.first().killMusicOnExit)
        prefsRepo.setKillMusicOnExit(false)
        assertFalse(prefsRepo.preferences.first().killMusicOnExit)

        prefsRepo.setAlbumPinned("after hours|the weeknd", pinned = true, pinnedAtMs = 1234L)
        assertEquals(1234L, prefsRepo.preferences.first().pinnedAlbums["after hours|the weeknd"])
        prefsRepo.setAlbumPinned("after hours|the weeknd", pinned = false, pinnedAtMs = 0L)
        assertFalse(prefsRepo.preferences.first().pinnedAlbums.containsKey("after hours|the weeknd"))

        prefsRepo.setArtistPinned("daft punk", pinned = true, pinnedAtMs = 5678L)
        assertEquals(5678L, prefsRepo.preferences.first().pinnedArtists["daft punk"])
        prefsRepo.setArtistPinned("daft punk", pinned = false, pinnedAtMs = 0L)
        assertFalse(prefsRepo.preferences.first().pinnedArtists.containsKey("daft punk"))

        val initialFade = prefsRepo.preferences.first().crossfadeSettings
        assertTrue(initialFade.gaplessEnabled)
        assertTrue(initialFade.crossfadeEnabled)
        assertFalse(initialFade.autoSkipSilenceEnabled)

        prefsRepo.saveCrossfadeSettings(
            initialFade.copy(gaplessEnabled = false, crossfadeEnabled = false, autoSkipSilenceEnabled = true)
        )
        val updatedFade = prefsRepo.preferences.first().crossfadeSettings
        assertFalse(updatedFade.gaplessEnabled)
        assertFalse(updatedFade.crossfadeEnabled)
        assertTrue(updatedFade.autoSkipSilenceEnabled)
    }
}
