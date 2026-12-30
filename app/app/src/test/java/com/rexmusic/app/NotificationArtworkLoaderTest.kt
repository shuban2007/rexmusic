package com.rexmusic.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Looper
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.media3.common.util.UnstableApi
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.audio.playback.RexSimpleBasePlayer
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.data.media.DeezerArtistArtworkService
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.storage.MediaStoreScanner
import com.rexmusic.app.data.storage.SafMusicScanner
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.service.MusicPlaybackService
import com.rexmusic.app.service.RexBitmapLoader
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class NotificationArtworkLoaderTest {

    private lateinit var context: Context
    private var db: RexMusicDatabase? = null
    private lateinit var metadataExtractor: AudioMetadataExtractor
    private lateinit var bitmapLoader: RexBitmapLoader
    private lateinit var tempDir: File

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
        metadataExtractor = AudioMetadataExtractor(context)
        bitmapLoader = RexBitmapLoader(context, OkHttpClient(), metadataExtractor)
        tempDir = File(context.cacheDir, "notif_art_test_${System.nanoTime()}").apply { mkdirs() }
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        runCatching { tempDir.deleteRecursively() }
        if (db != null) {
            runCatching { Thread.sleep(350L) }
            runCatching { db?.close() }
            db = null
        }
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    private fun createTestImageBytes(width: Int = 640, height: Int = 640, noisy: Boolean = false): ByteArray {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (noisy) {
            var seed = 1337
            val pixels = IntArray(width * height)
            for (i in pixels.indices) {
                seed = seed * 1664525 + 1013904223
                pixels[i] = Color.rgb((seed ushr 16) and 0xFF, (seed ushr 8) and 0xFF, seed and 0xFF)
            }
            bmp.setPixels(pixels, 0, width, 0, 0, width, height)
        } else {
            bmp.eraseColor(Color.rgb(28, 185, 118))
        }
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            bmp.recycle()
            out.toByteArray()
        }
    }

    private fun sampleTrack(
        id: Long,
        title: String = "Track $id",
        album: String = "Test Album",
        artworkUri: String? = null,
        contentUri: String = "file:///missing/$id.flac"
    ): Track = Track(
        id = id,
        contentUri = contentUri,
        title = title,
        artist = "Test Artist",
        album = album,
        albumArtist = "Test Artist",
        durationMs = 180_000L,
        trackNumber = id.toInt(),
        discNumber = 1,
        year = 2025,
        genre = "Electronic",
        artworkUri = artworkUri,
        mimeType = "audio/x-flac",
        fileSizeBytes = 10_000_000L,
        folderUri = null,
        folderName = "Music",
        dateAddedSec = 1_700_000_000L,
        playCount = 0,
        lastPlayedAtMs = null,
        isFavorite = false
    )

    @Test
    fun resolveAudioExtensionHandlesMediaStoreMimeTypes() {
        assertEquals("mp3", metadataExtractor.resolveAudioExtension(mimeType = "audio/mpeg"))
        assertEquals("flac", metadataExtractor.resolveAudioExtension(mimeType = "audio/x-flac"))
        assertEquals("m4a", metadataExtractor.resolveAudioExtension(mimeType = "audio/x-m4a"))
        assertEquals("ogg", metadataExtractor.resolveAudioExtension(mimeType = "application/ogg"))
        assertEquals("wav", metadataExtractor.resolveAudioExtension(mimeType = "audio/x-wav"))
        assertEquals("flac", metadataExtractor.resolveAudioExtension(displayName = "Track.FLAC"))
    }

    @Test
    fun compressForMediaSessionCapsLargeArtworkUnderBinderBudget() {
        val rawPng = createTestImageBytes(width = 1024, height = 1024, noisy = true)
        val compressed = bitmapLoader.compressForMediaSession(rawPng)
        assertNotNull(compressed)
        assertTrue(
            "Expected compressed notification art <= ${RexBitmapLoader.MAX_SESSION_ART_BYTES}, got ${compressed!!.size}",
            compressed.size <= RexBitmapLoader.MAX_SESSION_ART_BYTES
        )
        val decoded = BitmapFactory.decodeByteArray(compressed, 0, compressed.size)
        assertNotNull(decoded)
        assertTrue(decoded!!.width > 0 && decoded.height > 0)
        decoded.recycle()
    }

    @Test
    fun loaderFallsBackFromDeadAlbumArtOrBrokenFileToSiblingArtwork() = runTest {
        val siblingFile = File(tempDir, "valid cover art.png")
        FileOutputStream(siblingFile).use { it.write(createTestImageBytes()) }
        val siblingUri = siblingFile.toURI().toString()

        val corruptArtFile = File(tempDir, "corrupt_cover.jpg")
        corruptArtFile.writeText("<html>404 not an image</html>")
        val corruptUri = corruptArtFile.toURI().toString()

        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404))
        server.start()
        try {
            val deadMediaStoreTrack = sampleTrack(
                id = 1L,
                artworkUri = "content://media/external/audio/albumart/999999"
            )
            val deadResult = bitmapLoader.loadArtworkResultForTrack(deadMediaStoreTrack, siblingUri)
            assertNotNull(deadResult)
            assertTrue(deadResult!!.shouldPersistHealedArtwork)
            assertEquals(siblingUri, deadResult.siblingArtUriUsed)
            assertTrue(deadResult.sessionBytes.size <= RexBitmapLoader.MAX_SESSION_ART_BYTES)

            // Direct Media3 BitmapLoader.loadBitmap(deadUri) must also succeed via registered fallback
            val directLoaded = bitmapLoader.loadBitmap(Uri.parse(deadMediaStoreTrack.artworkUri))
                .get(5, TimeUnit.SECONDS)
            assertNotNull(directLoaded)
            assertTrue(directLoaded.width > 0)
            directLoaded.recycle()

            // Corrupt header file:// art should be rejected and healed via sibling art
            val corruptTrack = sampleTrack(id = 2L, artworkUri = corruptUri)
            val corruptResult = bitmapLoader.loadArtworkResultForTrack(corruptTrack, siblingUri)
            assertNotNull(corruptResult)
            assertTrue(corruptResult!!.shouldPersistHealedArtwork)
            assertEquals(siblingUri, corruptResult.siblingArtUriUsed)

            // Offline / 404 https:// track should render sibling art without clobbering its https:// DB field
            val httpTrack = sampleTrack(id = 3L, artworkUri = server.url("/missing.jpg").toString())
            val httpResult = bitmapLoader.loadArtworkResultForTrack(httpTrack, siblingUri)
            assertNotNull(httpResult)
            assertTrue(!httpResult!!.shouldPersistHealedArtwork)
            assertNotNull(httpResult.sessionBytes)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun repositoryFindsUsableSiblingArtworkAndPersistsHealedUri() = runTest {
        val localDb = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        db = localDb

        val siblingFile = File(tempDir, "album_sibling.png")
        val siblingBytes = createTestImageBytes()
        FileOutputStream(siblingFile).use { it.write(siblingBytes) }
        val siblingUri = siblingFile.toURI().toString()

        val json = Json { ignoreUnknownKeys = true }
        val okHttp = OkHttpClient()
        val prefsRepo = mockk<UserPreferencesRepository>(relaxed = true)
        val safScanner = SafMusicScanner(context, localDb.trackDao(), localDb.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, localDb.trackDao())
        val deezerService = DeezerArtistArtworkService(context, localDb.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, localDb.trackDao(), localDb.musicFolderDao(), localDb.playlistDao(),
            localDb.artistArtworkDao(), deezerService, safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )

        val brokenId = localDb.trackDao().upsertTrack(
            TrackEntity(
                contentUri = "content://media/external/audio/media/10",
                title = "Song Without Art",
                artist = "Artist",
                album = "Midnight Deluxe",
                albumArtist = "Artist",
                durationMs = 200_000L,
                artworkUri = "content://media/external/audio/albumart/404",
                mimeType = "audio/flac",
                fileSizeBytes = 12_000_000L,
                folderUri = null,
                folderName = "Music",
                dateAddedSec = 1_700_000_000L
            )
        )
        localDb.trackDao().upsertTrack(
            TrackEntity(
                contentUri = "content://media/external/audio/media/11",
                title = "Song With Art",
                artist = "Artist",
                album = "Midnight Deluxe",
                albumArtist = "Artist",
                durationMs = 210_000L,
                artworkUri = siblingUri,
                mimeType = "audio/flac",
                fileSizeBytes = 12_500_000L,
                folderUri = null,
                folderName = "Music",
                dateAddedSec = 1_700_000_001L
            )
        )

        val brokenTrack = libRepo.getTrackById(brokenId)!!
        val foundFallback = libRepo.findAlbumFallbackArtworkUri(brokenTrack)
        assertEquals(siblingUri, foundFallback)

        val persisted = libRepo.cacheAndPersistHealedArtwork(brokenTrack, siblingBytes, foundFallback)
        assertNotNull(persisted)
        assertTrue(persisted!!.startsWith("file://"))
        assertEquals(persisted, localDb.trackDao().getTrackById(brokenId)?.artworkUri)
    }

    @Test
    fun simpleBasePlayerAttachesArtworkDataOnlyToActiveQueueItem() {
        val t1 = sampleTrack(1L, artworkUri = "file:///art1.jpg")
        val t2 = sampleTrack(2L, artworkUri = "file:///art2.jpg")
        val t3 = sampleTrack(3L, artworkUri = "file:///art3.jpg")

        val b1 = byteArrayOf(1, 2, 3)
        val b2 = byteArrayOf(4, 5, 6, 7)
        val b3 = byteArrayOf(8, 9, 10)

        val uiStateFlow = MutableStateFlow(
            PlaybackUiState(
                currentTrack = t2,
                queue = listOf(t1, t2, t3),
                currentIndex = 1,
                isPlaying = true
            )
        )
        val artworkFlow = MutableStateFlow<Pair<Long, ByteArray?>?>(2L to b2)
        val posFlow = MutableStateFlow(15_000L)
        val syncVerFlow = MutableStateFlow(0L)

        val mockManager = mockk<RexPlaybackManager>(relaxed = true)
        every { mockManager.uiState } returns uiStateFlow
        every { mockManager.currentArtwork } returns artworkFlow
        every { mockManager.positionMs } returns posFlow
        every { mockManager.timelineSyncVersion } returns syncVerFlow
        every { mockManager.activePlaylistId } returns MutableStateFlow<String?>(null)
        every { mockManager.activePlaylistTitle } returns MutableStateFlow<String?>(null)
        every { mockManager.artworkBytesForTrack(1L) } returns b1
        every { mockManager.artworkBytesForTrack(2L) } returns b2
        every { mockManager.artworkBytesForTrack(3L) } returns b3

        val player = RexSimpleBasePlayer(Looper.getMainLooper(), mockManager)
        try {
            val state = player.snapshotStateForTest()
            assertEquals(3, state.playlist.size)
            assertNull(state.playlist[0].mediaMetadata?.artworkData)
            assertArrayEquals(b2, state.playlist[1].mediaMetadata?.artworkData)
            assertNull(state.playlist[2].mediaMetadata?.artworkData)
            assertNotNull(state.playlist[0].mediaMetadata?.artworkUri)
            assertNotNull(state.playlist[2].mediaMetadata?.artworkUri)
        } finally {
            player.release()
        }
    }

    @Test
    fun simpleBasePlayerDuplicateQueueTracksProduceDistinctUidsWithoutCrash() {
        val t1 = sampleTrack(42L, artworkUri = "file:///art42.jpg")
        val t2 = sampleTrack(99L, artworkUri = "file:///art99.jpg")

        val uiStateFlow = MutableStateFlow(
            PlaybackUiState(
                currentTrack = t1,
                queue = listOf(t1, t1, t2, t1),
                currentIndex = 0,
                isPlaying = false
            )
        )
        val artworkFlow = MutableStateFlow<Pair<Long, ByteArray?>?>(null)
        val posFlow = MutableStateFlow(0L)
        val syncVerFlow = MutableStateFlow(0L)

        val mockManager = mockk<RexPlaybackManager>(relaxed = true)
        every { mockManager.uiState } returns uiStateFlow
        every { mockManager.currentArtwork } returns artworkFlow
        every { mockManager.positionMs } returns posFlow
        every { mockManager.timelineSyncVersion } returns syncVerFlow
        every { mockManager.activePlaylistId } returns MutableStateFlow<String?>(null)
        every { mockManager.activePlaylistTitle } returns MutableStateFlow<String?>(null)

        val player = RexSimpleBasePlayer(Looper.getMainLooper(), mockManager)
        try {
            val state = player.snapshotStateForTest()
            assertEquals(4, state.playlist.size)
            val distinctUids = state.playlist.map { it.uid.toString() }.distinct()
            assertEquals(4, distinctUids.size)
        } finally {
            player.release()
        }
    }

    @Test
    fun simpleBasePlayerPushesResolvedActiveDurationWhenTrackDurationInitiallyZero() {
        val onlineNoDur = sampleTrack(77L, artworkUri = "https://lh3.googleusercontent.com/art").copy(durationMs = 0L)
        val uiStateFlow = MutableStateFlow(
            PlaybackUiState(
                currentTrack = onlineNoDur,
                queue = listOf(onlineNoDur),
                currentIndex = 0,
                isPlaying = true,
                isBuffering = false,
                durationMs = 195_000L
            )
        )
        val artworkFlow = MutableStateFlow<Pair<Long, ByteArray?>?>(null)
        val posFlow = MutableStateFlow(12_000L)
        val syncVerFlow = MutableStateFlow(1L)

        val mockManager = mockk<RexPlaybackManager>(relaxed = true)
        every { mockManager.uiState } returns uiStateFlow
        every { mockManager.currentArtwork } returns artworkFlow
        every { mockManager.positionMs } returns posFlow
        every { mockManager.timelineSyncVersion } returns syncVerFlow
        every { mockManager.activePlaylistId } returns MutableStateFlow<String?>(null)
        every { mockManager.activePlaylistTitle } returns MutableStateFlow<String?>(null)

        val player = RexSimpleBasePlayer(Looper.getMainLooper(), mockManager)
        try {
            val state = player.snapshotStateForTest()
            assertEquals(1, state.playlist.size)
            assertEquals(195_000_000L, state.playlist[0].durationUs)
            assertEquals(195_000L, state.playlist[0].mediaMetadata?.durationMs)
            assertTrue(state.playlist[0].isSeekable)

            // When truly unknown while initially buffering, avoid bogus 0L durationUs
            uiStateFlow.value = uiStateFlow.value.copy(
                isPlaying = false,
                isBuffering = true,
                durationMs = 0L
            )
            val bufferingState = player.snapshotStateForTest()
            assertEquals(androidx.media3.common.C.TIME_UNSET, bufferingState.playlist[0].durationUs)
            assertFalse(bufferingState.playlist[0].isSeekable)
        } finally {
            player.release()
        }
    }

    @Test
    fun notificationCustomLayoutMatchesSourceForLocalSpotifyAndYouTubeMusic() {
        val localLayout = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = com.rexmusic.app.domain.source.MusicSourceKind.LOCAL,
            isFavorite = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.OFF
        )
        assertEquals(3, localLayout.size)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_LIKE, localLayout[0].sessionCommand?.customAction)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_SHUFFLE, localLayout[1].sessionCommand?.customAction)
        assertEquals(MusicPlaybackService.CMD_CYCLE_REPEAT, localLayout[2].sessionCommand?.customAction)

        val spotifyLayout = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = com.rexmusic.app.domain.source.MusicSourceKind.SPOTIFY,
            isFavorite = true,
            shuffleEnabled = true,
            repeatMode = RepeatMode.ALL
        )
        assertEquals(3, spotifyLayout.size)
        assertEquals("Unlike", spotifyLayout[0].displayName.toString())
        assertEquals("Shuffle On", spotifyLayout[1].displayName.toString())
        assertEquals("Repeat All", spotifyLayout[2].displayName.toString())

        val ytLayout = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = com.rexmusic.app.domain.source.MusicSourceKind.YOUTUBE_MUSIC,
            isFavorite = true,
            isDisliked = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.ONE
        )
        assertEquals(2, ytLayout.size)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_LIKE, ytLayout[0].sessionCommand?.customAction)
        assertEquals("Remove Like", ytLayout[0].displayName.toString())
        assertEquals(MusicPlaybackService.CMD_CYCLE_PLAYBACK_MODE, ytLayout[1].sessionCommand?.customAction)
        assertEquals("Repeat One", ytLayout[1].displayName.toString())
        assertTrue(ytLayout.none { it.sessionCommand?.customAction == MusicPlaybackService.CMD_TOGGLE_DISLIKE })
    }
}
