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
}
