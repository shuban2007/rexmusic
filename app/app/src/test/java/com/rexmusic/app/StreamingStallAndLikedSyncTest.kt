package com.rexmusic.app

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.playback.PlaybackExceptionHandler
import com.rexmusic.app.audio.streaming.AudioCandidateDescriptor
import com.rexmusic.app.audio.streaming.InnerTubeClientHealthTracker
import com.rexmusic.app.audio.streaming.OnlineStreamResolver
import com.rexmusic.app.audio.streaming.YoutubeChunkedOkHttpDataSource
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.entity.SpotifyPlaylistEntity
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifySyncState
import com.rexmusic.app.data.spotify.TrackLikeEntity
import com.rexmusic.app.domain.library.LikedStateSyncEngine
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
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
import java.io.IOException

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = RexMusicRobolectricTestApp::class)
class StreamingStallAndLikedSyncTest {

    @Before
    fun setUp() {
        InnerTubeClientHealthTracker.resetForTest()
    }

    @After
    fun tearDown() {
        InnerTubeClientHealthTracker.resetForTest()
    }

    @Test
    fun `chunked data source uses 512KB steady-state chunks and fails fast on 403 or empty chunk loop`() {
        assertEquals(96L * 1024L, YoutubeChunkedOkHttpDataSource.INITIAL_CHUNK_BYTES)
        assertEquals(512L * 1024L, YoutubeChunkedOkHttpDataSource.DEFAULT_CHUNK_BYTES)
        assertTrue(YoutubeChunkedOkHttpDataSource.STREAM_READ_TIMEOUT_SECONDS <= 10L)
        assertTrue(YoutubeChunkedOkHttpDataSource.STREAM_CALL_TIMEOUT_SECONDS <= 15L)

        val server = MockWebServer()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-3/100")
                    .setBody("abcd")
            )
            // Return 403 on chunk #2 -> must NOT retry 403 repeatedly
            server.enqueue(MockResponse().setResponseCode(403).setBody("forbidden"))
            server.start()

            val ds = YoutubeChunkedOkHttpDataSource(OkHttpClient(), "RexTest/1.0")
            val uri = Uri.parse(server.url("/videoplayback?id=abc&c=IOS").toString())
            ds.open(DataSpec(uri))
            val buf = ByteArray(16)
            val firstRead = ds.read(buf, 0, buf.size)
            assertEquals(4, firstRead)

            var caught: Throwable? = null
            try {
                ds.read(buf, 0, buf.size)
            } catch (err: Throwable) {
                caught = err
            }
            ds.close()
            assertTrue(caught is HttpDataSource.InvalidResponseCodeException)
            assertEquals(403, (caught as HttpDataSource.InvalidResponseCodeException).responseCode)
            assertEquals("Must fail fast on chunk #2 HTTP 403 without retry loops", 2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `chunked data source breaks out of repeated empty non-terminal 206 chunks`() {
        val server = MockWebServer()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(206)
                    .setHeader("Content-Range", "bytes 0-3/100")
                    .setBody("abcd")
            )
            // Repeated empty non-terminal chunks
            repeat(5) {
                server.enqueue(
                    MockResponse()
                        .setResponseCode(206)
                        .setHeader("Content-Range", "bytes 4-4/100")
                        .setBody("")
                )
            }
            server.start()

            val ds = YoutubeChunkedOkHttpDataSource(OkHttpClient(), "RexTest/1.0")
            val uri = Uri.parse(server.url("/videoplayback?id=empty&c=MWEB").toString())
            ds.open(DataSpec(uri))
            val buf = ByteArray(16)
            assertEquals(4, ds.read(buf, 0, buf.size))
            var caught: IOException? = null
            try {
                ds.read(buf, 0, buf.size)
            } catch (ioe: IOException) {
                caught = ioe
            }
            ds.close()
            assertNotNull("Empty non-terminal chunk loop must throw instead of spinning forever", caught)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `strictSingleTier stays isolated and rankAudioCandidates demotes PO-token clients`() = runTest {
        val resolver = OnlineStreamResolver(mockk(relaxed = true))
        var secondaryInvoked = false
        resolver.registerMultiRuntimeProviders(
            primaryInnerTubeProvider = { _, _ -> emptyList() },
            secondaryInnerTubeProvider = { _, _ ->
                secondaryInvoked = true
                listOf(
                    AudioCandidateDescriptor(
                        url = "https://rr2.googlevideo.com/videoplayback?c=WEB_EMBEDDED_PLAYER&itag=251",
                        formatName = "WebM Opus",
                        mimeType = "audio/webm",
                        bitrateKbps = 160,
                        isProgressiveHttp = true,
                        isOpusContainer = true,
                        isM4aContainer = false,
                        itag = 251
                    )
                )
            },
            ytDlpProvider = { emptyList() }
        )

        val singlePrimary = resolver.resolveAudioStream(
            videoId = "vid_single",
            quality = OnlineStreamQuality.MEDIUM,
            forceRefresh = true,
            strictSingleTier = true
        )
        assertTrue(singlePrimary.isFailure)
        assertFalse("strictSingleTier primary call must not cascade into secondary", secondaryInvoked)

        val ranked = OnlineStreamResolver.rankAudioCandidates(
            listOf(
                AudioCandidateDescriptor(
                    url = "https://rr1.googlevideo.com/videoplayback?c=ANDROID_CREATOR&itag=140",
                    formatName = "M4A AAC",
                    mimeType = "audio/mp4",
                    bitrateKbps = 128,
                    isProgressiveHttp = true,
                    isOpusContainer = false,
                    isM4aContainer = true,
                    itag = 140
                ),
                AudioCandidateDescriptor(
                    url = "https://rr1.googlevideo.com/videoplayback?c=MWEB&itag=251",
                    formatName = "WebM Opus",
                    mimeType = "audio/webm",
                    bitrateKbps = 160,
                    isProgressiveHttp = true,
                    isOpusContainer = true,
                    isM4aContainer = false,
                    itag = 251
                ),
                AudioCandidateDescriptor(
                    url = "https://rr1.googlevideo.com/videoplayback?c=VISIONOS&itag=140",
                    formatName = "M4A AAC",
                    mimeType = "audio/mp4",
                    bitrateKbps = 128,
                    isProgressiveHttp = true,
                    isOpusContainer = false,
                    isM4aContainer = true,
                    itag = 140
                )
            ),
            OnlineStreamQuality.MEDIUM
        )
        assertTrue(ranked.first().url.contains("c=VISIONOS"))
    }

    @Test
    fun `PlaybackExceptionHandler excludes stalling client tag mid-song even without HTTP code`() {
        val decision = PlaybackExceptionHandler.classifyFailure(
            error = IllegalStateException("Stream stalled > 6s"),
            httpCode = null,
            activeUrl = "https://rr3.googlevideo.com/videoplayback?c=MWEB&itag=251",
            refreshAttemptsUsed = 0,
            maxRefreshAttempts = 3,
            excludeActiveClientOnStall = true
        )
        assertTrue(decision is PlaybackExceptionHandler.RecoveryDecision.RefreshStreamUrl)
        assertEquals("MWEB", (decision as PlaybackExceptionHandler.RecoveryDecision.RefreshStreamUrl).clientTagToExclude)
    }

    @Test
    fun `OnlineStreamResolver primary tier respects timeout when provider hangs`() = runTest {
        val resolver = OnlineStreamResolver(mockk(relaxed = true))
        var secondaryHit = false
        resolver.registerMultiRuntimeProviders(
            primaryInnerTubeProvider = { _, _ ->
                delay(15_000L)
                emptyList()
            },
            secondaryInnerTubeProvider = { _, _ ->
                secondaryHit = true
                listOf(
                    AudioCandidateDescriptor(
                        url = "https://rr4.googlevideo.com/videoplayback?c=WEB_REMIX&itag=251",
                        formatName = "WebM Opus",
                        mimeType = "audio/webm",
                        bitrateKbps = 160,
                        isProgressiveHttp = true,
                        isOpusContainer = true,
                        isM4aContainer = false,
                        itag = 251
                    )
                )
            },
            ytDlpProvider = { emptyList() }
        )

        val res = resolver.resolveAudioStream(
            videoId = "hung_primary",
            quality = OnlineStreamQuality.MEDIUM,
            forceRefresh = true
        )
        assertTrue(res.isSuccess)
        assertTrue(secondaryHit)
        assertTrue(res.getOrThrow().url.contains("c=WEB_REMIX"))
    }

    @Test
    fun `LikedStateSyncEngine matches alternate editions and sync table while keeping remixes distinct`() {
        val snapshot = LikedStateSyncEngine.buildSnapshot(
            spotifyAccountId = "acct_sp",
            spotifyCandidateRefs = listOf(
                LikedStateSyncEngine.LikedTrackRef("old_blinding", "Blinding Lights", "The Weeknd", 200_000L)
            ),
            spotifySyncedOrPendingAddRefs = listOf(
                LikedStateSyncEngine.LikedTrackRef("sync_only_id", "Starboy", "The Weeknd, Daft Punk", 230_000L)
            ),
            spotifyPendingRemoveIds = setOf("removed_id"),
            youtubeLikedRefs = listOf(
                LikedStateSyncEngine.LikedTrackRef("yt_123", "Self Aware", "Temper City", 181_000L)
            )
        )

        // Exact ID in sync table (even if missing from candidates)
        assertTrue(LikedStateSyncEngine.isSpotifyTrackLiked(snapshot, "sp:sync_only_id", "Starboy", "The Weeknd", 230_000L))
        // Alternate Remastered / Deluxe edition / Deezer fallback ID matches by core title + primary artist + duration
        assertEquals(
            "old_blinding",
            LikedStateSyncEngine.findMatchingSpotifyLikedId(
                snapshot,
                "sp:dz_999999",
                "Blinding Lights (Remastered 2024)",
                "The Weeknd",
                201_500L
            )
        )
        // Remix MUST NOT false-match original song
        assertNull(
            LikedStateSyncEngine.findMatchingSpotifyLikedId(
                snapshot,
                "sp:alt_remix",
                "Blinding Lights (Remix)",
                "The Weeknd",
                200_000L
            )
        )
        // Duration mismatch > 8s MUST NOT false-match
        assertNull(
            LikedStateSyncEngine.findMatchingSpotifyLikedId(
                snapshot,
                "sp:alt_short",
                "Blinding Lights",
                "The Weeknd",
                120_000L
            )
        )
        // Pending removal overrides candidate presence immediately
        assertFalse(LikedStateSyncEngine.isSpotifyTrackLiked(snapshot, "sp:removed_id", "Whatever", "Artist", 180_000L))
        // YouTube Music video/audio alternate match
        assertEquals(
            true,
            LikedStateSyncEngine.resolveOnlineTrackLikedState(
                snapshot,
                Track(
                    id = -5L,
                    title = "Self Aware (Official Audio)",
                    artist = "Temper City",
                    album = "Self Aware",
                    durationMs = 182_000L,
                    contentUri = "rexstream://yt/alt_yt_id",
                    sourceType = TrackSource.ONLINE_STREAM,
                    youtubeVideoId = "alt_yt_id"
                )
            )
        )
        // Pure local track returns null so online sync never overrides offline favorite flag
        assertNull(
            LikedStateSyncEngine.resolveOnlineTrackLikedState(
                snapshot,
                Track(
                    id = 42L,
                    title = "Self Aware",
                    artist = "Temper City",
                    album = "",
                    durationMs = 181_000L,
                    contentUri = "content://a",
                    isFavorite = true
                )
            )
        )
    }

    @Test
    fun `upsertLikedCandidateAtTop preserves original position of an already-liked song`() = runTest {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(ctx, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.spotifyImportDao()
            dao.upsertPlaylist(
                SpotifyPlaylistEntity(
                    spotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    name = "Liked Songs",
                    ownerName = "You",
                    isPrivate = true,
                    totalTracks = 2,
                    importedTracks = 0,
                    selectedForImport = false,
                    lastSyncedAtMs = 1_000L,
                    sourceType = "SPOTIFY",
                    accountId = "acct_1"
                )
            )
            dao.upsertCandidates(
                listOf(
                    SpotifyTrackCandidateEntity(
                        spotifyTrackId = "newest_song",
                        playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        positionInPlaylist = 0,
                        title = "Newest Song",
                        artist = "Artist A",
                        album = "Album A",
                        durationMs = 200_000L,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = "acct_1"
                    ),
                    SpotifyTrackCandidateEntity(
                        spotifyTrackId = "old_song",
                        playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        positionInPlaylist = 50,
                        title = "Old Song",
                        artist = "Artist B",
                        album = "Album B",
                        durationMs = 210_000L,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = "acct_1"
                    )
                )
            )

            // Re-liking old_song MUST keep it at position 50 instead of moving it above newest_song
            dao.upsertLikedCandidateAtTop(
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "old_song",
                    playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    positionInPlaylist = 0,
                    title = "Old Song",
                    artist = "Artist B",
                    album = "Album B",
                    durationMs = 210_000L,
                    artworkUrl = "https://img/old.jpg",
                    matchStatus = "READY_TO_DOWNLOAD",
                    sourceType = "SPOTIFY",
                    accountId = "acct_1"
                )
            )
            val afterReLike = dao.getCandidatesForPlaylistSnapshot(SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID)
            assertEquals(listOf("newest_song", "old_song"), afterReLike.map { it.spotifyTrackId })
            assertEquals(50, afterReLike.last().positionInPlaylist)
            assertEquals("https://img/old.jpg", afterReLike.last().artworkUrl)

            // Liking a genuinely brand-new song still inserts it once at the top
            dao.upsertLikedCandidateAtTop(
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "brand_new",
                    playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    positionInPlaylist = 0,
                    title = "Brand New",
                    artist = "Artist C",
                    album = "Album C",
                    durationMs = 195_000L,
                    matchStatus = "READY_TO_DOWNLOAD",
                    sourceType = "SPOTIFY",
                    accountId = "acct_1"
                )
            )
            val afterNew = dao.getCandidatesForPlaylistSnapshot(SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID)
            assertEquals(listOf("brand_new", "newest_song", "old_song"), afterNew.map { it.spotifyTrackId })
            assertEquals(SpotifySyncState.SYNCED.name, TrackLikeEntity(trackId = "old_song").syncState)
        } finally {
            db.close()
        }
    }
}
