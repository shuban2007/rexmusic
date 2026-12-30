package com.rexmusic.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.playback.UnifiedTrackResolver
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.PlaybackOriginType
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import com.rexmusic.app.ui.components.splitIndividualArtists
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = RexMusicRobolectricTestApp::class)
class SearchAndIsolationV1034Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun splitIndividualArtistsParsesMultiArtistCollaborationsCleanly() {
        assertEquals(
            listOf("Kanye West", "Metro Boomin"),
            splitIndividualArtists("Kanye West, Metro Boomin")
        )
        assertEquals(
            listOf("The Weeknd", "Anitta"),
            splitIndividualArtists("The Weeknd (feat. Anitta)")
        )
        assertEquals(
            listOf("The Weeknd", "JENNIE", "Lily Rose Depp"),
            splitIndividualArtists("The Weeknd, JENNIE & Lily Rose Depp")
        )
        assertEquals(
            listOf("Don Toliver", "Doja Cat"),
            splitIndividualArtists("Don Toliver feat. Doja Cat")
        )
    }

    @Test
    fun computeBestTopResultPrefersExactOrPrefixArtistOverSong() {
        val songs = listOf(
            OnlineCatalogTrack(videoId = "s1", title = "São Paulo (feat. Anitta)", artist = "The Weeknd, Anitta", durationMs = 301_000L),
            OnlineCatalogTrack(videoId = "s2", title = "Timeless", artist = "The Weeknd, Playboi Carti", durationMs = 256_000L)
        )
        val artists = listOf(
            OnlineCatalogCard(OnlineItemType.ARTIST, "The Weeknd", "Artist", null, browseId = "spotify:artist:1")
        )
        val top = YouTubeMusicOnlineParser.computeBestTopResult(
            query = "wee",
            fallbackTop = null,
            songs = songs,
            artists = artists,
            albums = emptyList(),
            playlists = emptyList()
        )
        assertEquals(OnlineItemType.ARTIST, top?.itemType)
        assertEquals("The Weeknd", top?.title)

        val exactSongTop = YouTubeMusicOnlineParser.computeBestTopResult(
            query = "Starboy",
            fallbackTop = null,
            songs = listOf(OnlineCatalogTrack("sb", "Starboy", "The Weeknd", "Starboy", durationMs = 230_000L)),
            artists = artists,
            albums = emptyList(),
            playlists = emptyList()
        )
        assertEquals(OnlineItemType.SONG, exactSongTop?.itemType)
        assertEquals("Starboy", exactSongTop?.title)
    }

    @Test
    fun unifiedTrackResolverKeepsOnlineTracksStrictlyOnlineEvenWithLocalFlac() = runTest {
        val localFlac = Track(
            id = 77L,
            contentUri = "content://media/external/audio/media/77",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            durationMs = 200_000L,
            mimeType = "audio/flac",
            folderName = "Downloads",
            sourceType = TrackSource.DOWNLOADED
        )
        val libRepo = mockk<LibraryRepository>(relaxed = true)
        every { libRepo.allTracks } returns flowOf(listOf(localFlac))
        val ytDao = mockk<YouTubeImportDao>(relaxed = true)
        coEvery { ytDao.getCandidatesSnapshot() } returns emptyList()
        val bridge = mockk<SpotifyAudioMatchBridge>(relaxed = true)
        coEvery { bridge.resolveAudioVideoIdForSpotifyTrack(any()) } returns Result.success("4NRXx6U8ABQ")

        val resolver = UnifiedTrackResolver(context, libRepo, ytDao, bridge)

        val ytOnline = Track(
            id = -10L,
            contentUri = "rexstream://yt/4NRXx6U8ABQ",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            durationMs = 200_000L,
            sourceType = TrackSource.ONLINE_STREAM,
            youtubeVideoId = "4NRXx6U8ABQ"
        )
        val ytResolved = resolver.resolveForPlayback(ytOnline)
        assertTrue(ytResolved.useOnlineExoEngine)
        assertEquals(PlaybackOriginType.ONLINE_STREAM, ytResolved.originType)
        assertEquals("", ytResolved.sourceLabel)

        val spOnline = Track(
            id = -20L,
            contentUri = "rexstream://sp/0VjIjW4GlUZAMYd2vXMi3b",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            durationMs = 200_000L,
            sourceType = TrackSource.SPOTIFY_STREAM,
            spotifyTrackId = "0VjIjW4GlUZAMYd2vXMi3b"
        )
        val spResolved = resolver.resolveForPlayback(spOnline)
        assertTrue(spResolved.useOnlineExoEngine)
        assertEquals(PlaybackOriginType.ONLINE_STREAM, spResolved.originType)
        assertEquals("4NRXx6U8ABQ", spResolved.track.youtubeVideoId)
        assertEquals("", spResolved.sourceLabel)
    }

    @Test
    fun spotifyEmbedSkipLocalMatchingAndPlaylistCacheWorkFast() = runTest {
        val spSource = com.rexmusic.app.data.spotify.SpotifySource(
            authManager = mockk(relaxed = true),
            spotifyImportRepo = mockk(relaxed = true),
            spotifyDao = mockk(relaxed = true),
            audioBridge = mockk(relaxed = true)
        )
        val col = com.rexmusic.app.data.spotify.ResolvedSpotifyCollection(
            collectionId = "37i9dQZF1DXcBWIGoYBM5M",
            collectionName = "Today's Top Hits",
            tracks = listOf(
                com.rexmusic.app.domain.model.SpotifyTrackCandidate(
                    spotifyTrackId = "3h5T5JypYU7huFiVYhv1dr",
                    playlistSpotifyId = "37i9dQZF1DXcBWIGoYBM5M",
                    positionInPlaylist = 0,
                    title = "BbY WOW",
                    artist = "KAROL G",
                    album = "Single",
                    durationMs = 225834L
                )
            ),
            artworkUrl = "https://i.scdn.co/image/test",
            isPlaylist = true
        )
        spSource.cachePlaylist("37i9dQZF1DXcBWIGoYBM5M", col)
        val hit = spSource.getCachedPlaylist("37i9dQZF1DXcBWIGoYBM5M")
        assertEquals("Today's Top Hits", hit?.collectionName)
        assertEquals(1, hit?.tracks?.size)

        spSource.clearCachedSession()
        assertEquals(null, spSource.getCachedPlaylist("37i9dQZF1DXcBWIGoYBM5M"))

        // Verify public embed resolves cleanly without reading local LibraryRepository when includeLocalMatching = false
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(
            okhttp3.mockwebserver.MockResponse()
                .setResponseCode(200)
                .setBody(
                    """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Today's Top Hits","coverArt":{"sources":[{"url":"https://i.scdn.co/image/abc"}]},"trackList":[{"uri":"spotify:track:trk1","title":"Starboy","subtitle":"The Weeknd,\u00a0Daft Punk","duration":230000}]}}}}}}</script></html>"""
                )
        )
        server.start()
        try {
            val libRepo = mockk<LibraryRepository>(relaxed = true)
            val interceptClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val redirected = chain.request().newBuilder()
                        .url(
                            chain.request().url.newBuilder()
                                .scheme("http")
                                .host(server.hostName)
                                .port(server.port)
                                .build()
                        )
                        .build()
                    chain.proceed(redirected)
                }
                .build()
            val repo = com.rexmusic.app.data.spotify.SpotifyImportRepository(
                authManager = mockk(relaxed = true),
                spotifyDao = mockk(relaxed = true),
                playlistDao = mockk(relaxed = true),
                libraryRepository = libRepo,
                prefsRepo = mockk(relaxed = true),
                okHttpClient = interceptClient,
                json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
            )
            val res = repo.resolveShareLinkPublicEmbed(
                com.rexmusic.app.data.spotify.ParsedSpotifyLink(
                    type = com.rexmusic.app.data.spotify.SpotifyLinkType.PLAYLIST,
                    id = "37i9dQZF1DXcBWIGoYBM5M",
                    canonicalUrl = "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"
                ),
                includeLocalMatching = false
            ).getOrThrow()
            assertEquals("Today's Top Hits", res.collectionName)
            assertEquals(1, res.tracks.size)
            assertEquals("trk1", res.tracks.first().spotifyTrackId)
            assertEquals("The Weeknd, Daft Punk", res.tracks.first().artist)
            io.mockk.verify(exactly = 0) { libRepo.allTracks }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun likedSongsDaoDeduplicatesMovesNewestToTopAndReconcilesCount() = runTest {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.rexmusic.app.data.database.RexMusicDatabase::class.java
        ).allowMainThreadQueries().build()
        try {
            val dao = db.spotifyImportDao()
            dao.upsertPlaylist(
                com.rexmusic.app.data.entity.SpotifyPlaylistEntity(
                    spotifyId = com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    name = "Liked Songs (Spotify)",
                    description = "",
                    ownerName = "You",
                    isPrivate = true,
                    totalTracks = 0,
                    importedTracks = 0,
                    selectedForImport = false,
                    lastSyncedAtMs = 0L,
                    sourceType = "SPOTIFY",
                    accountId = "acct_1"
                )
            )
            dao.upsertLikedCandidateAtTop(
                com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity(
                    spotifyTrackId = "moth",
                    playlistSpotifyId = com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    positionInPlaylist = 0,
                    title = "Moth To A Flame",
                    artist = "Swedish House Mafia",
                    album = "Paradise Again",
                    durationMs = 234_000L,
                    matchStatus = "READY_TO_DOWNLOAD",
                    sourceType = "SPOTIFY",
                    accountId = "acct_1"
                )
            )
            // Like Dracula twice (e.g. Home + Mini-Player) -> must appear ONCE at index 0
            repeat(2) {
                dao.upsertLikedCandidateAtTop(
                    com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity(
                        spotifyTrackId = "dracula",
                        playlistSpotifyId = com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        positionInPlaylist = 0,
                        title = "Dracula (with JENNIE)",
                        artist = "Tame Impala, JENNIE",
                        album = "Dracula",
                        durationMs = 209_000L,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = "acct_1"
                    )
                )
            }
            val afterLikes = dao.getCandidatesForPlaylistSnapshot(
                com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
            )
            assertEquals(listOf("dracula", "moth"), afterLikes.map { it.spotifyTrackId })
            assertTrue(afterLikes[0].positionInPlaylist < afterLikes[1].positionInPlaylist)

            // Full reconcile replaces stale/duplicate rows cleanly
            dao.replaceLikedSongsForAccount(
                accountId = "acct_1",
                candidates = listOf(
                    com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity(
                        spotifyTrackId = "dracula",
                        playlistSpotifyId = com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        positionInPlaylist = 0,
                        title = "Dracula (with JENNIE)",
                        artist = "Tame Impala, JENNIE",
                        album = "Dracula",
                        durationMs = 209_000L,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = "acct_1"
                    ),
                    com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity(
                        spotifyTrackId = "dracula",
                        playlistSpotifyId = com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        positionInPlaylist = 1,
                        title = "Dracula (with JENNIE)",
                        artist = "Tame Impala, JENNIE",
                        album = "Dracula",
                        durationMs = 209_000L,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = "acct_1"
                    ),
                    com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity(
                        spotifyTrackId = "msg",
                        playlistSpotifyId = com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        positionInPlaylist = 2,
                        title = "MSG (feat. SZA)",
                        artist = "Don Toliver, SZA",
                        album = "OCTANE",
                        durationMs = 210_000L,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = "acct_1"
                    )
                ),
                syncedAtMs = 12345L
            )
            val afterReconcile = dao.getCandidatesForPlaylistSnapshot(
                com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
            )
            assertEquals(listOf("dracula", "msg"), afterReconcile.map { it.spotifyTrackId })
            assertEquals(2, dao.getPlaylist(com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID)?.totalTracks)
        } finally {
            db.close()
        }
    }

    @Test
    fun spotifyPlaylistEmbedLeavesTrackArtNullAndOembedFetchesRealTrackCover() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/embed/playlist/") -> okhttp3.mockwebserver.MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """<html><script id="__NEXT_DATA__" type="application/json">{"props":{"pageProps":{"state":{"data":{"entity":{"name":"Today's Top Hits","coverArt":{"sources":[{"url":"https://i.scdn.co/image/playlist_cover"}]},"trackList":[{"uri":"spotify:track:trk99","title":"BbY WOW","subtitle":"KAROL G","duration":225000}]}}}}}}</script></html>"""
                        )
                    p.startsWith("/oembed") -> okhttp3.mockwebserver.MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"title":"BbY WOW","thumbnail_url":"https://image-cdn-ak.spotifycdn.com/image/real_track_cover"}""")
                    else -> okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val interceptClient = okhttp3.OkHttpClient.Builder()
                .addInterceptor { chain ->
                    chain.proceed(
                        chain.request().newBuilder()
                            .url(chain.request().url.newBuilder().scheme("http").host(server.hostName).port(server.port).build())
                            .build()
                    )
                }.build()
            val repo = com.rexmusic.app.data.spotify.SpotifyImportRepository(
                authManager = mockk(relaxed = true),
                spotifyDao = mockk(relaxed = true),
                playlistDao = mockk(relaxed = true),
                libraryRepository = mockk(relaxed = true),
                prefsRepo = mockk(relaxed = true),
                okHttpClient = interceptClient,
                json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
            )
            val col = repo.resolveShareLinkPublicEmbed(
                com.rexmusic.app.data.spotify.ParsedSpotifyLink(
                    type = com.rexmusic.app.data.spotify.SpotifyLinkType.PLAYLIST,
                    id = "37i9dQZF1DXcBWIGoYBM5M",
                    canonicalUrl = "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"
                ),
                includeLocalMatching = false
            ).getOrThrow()
            assertEquals("https://i.scdn.co/image/playlist_cover", col.artworkUrl)
            assertEquals(null, col.tracks.first().artworkUrl)
            val thumb = repo.fetchTrackArtworkViaOembed("trk99")
            assertEquals("https://image-cdn-ak.spotifycdn.com/image/real_track_cover", thumb)
        } finally {
            server.shutdown()
        }
    }
}
