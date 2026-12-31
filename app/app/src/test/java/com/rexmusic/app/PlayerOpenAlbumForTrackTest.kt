package com.rexmusic.app

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.audio.streaming.OnlineStreamResolver
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.preferences.UserPreferencesSnapshot
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.downloader.DownloadRepository
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.ResolvedSpotifyCollection
import com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge
import com.rexmusic.app.data.spotify.SpotifyDiagnosticReport
import com.rexmusic.app.data.spotify.SpotifyImportProgress
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor
import com.rexmusic.app.data.spotify.SpotifyRecencyIndex
import com.rexmusic.app.data.spotify.SpotifySource
import com.rexmusic.app.data.spotify.SpotifySyncRepository
import com.rexmusic.app.data.spotify.SpotifySyncValidationEngine
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.model.OnlineAlbumDetail
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import com.rexmusic.app.domain.model.YouTubeImportProgress
import com.rexmusic.app.ui.viewmodel.OnlineDetailModalState
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerOpenAlbumForTrackTest {

    private lateinit var appContext: Context
    private lateinit var onlineRepo: YouTubeMusicOnlineRepository
    private lateinit var youtubeRepo: YouTubeMusicRepository
    private lateinit var spotifySource: SpotifySource
    private lateinit var spotifySyncRepo: SpotifySyncRepository
    private lateinit var spotifyAudioBridge: SpotifyAudioMatchBridge
    private lateinit var spotifyImportRepo: SpotifyImportRepository
    private lateinit var spotifyValidationEngine: SpotifySyncValidationEngine
    private lateinit var spotifyDao: SpotifyImportDao
    private lateinit var streamResolver: OnlineStreamResolver
    private lateinit var youtubeDao: YouTubeImportDao
    private lateinit var libraryRepository: LibraryRepository
    private lateinit var downloadRepository: DownloadRepository
    private lateinit var playbackManager: RexPlaybackManager
    private lateinit var prefsRepo: UserPreferencesRepository

    @Before
    fun setUp() {
        SpotifyRateLimitInterceptor.resetGlobalCooldown()
        appContext = mockk(relaxed = true)
        every { appContext.filesDir } returns File(System.getProperty("java.io.tmpdir"))

        onlineRepo = mockk(relaxed = true)
        every { onlineRepo.homeFeed } returns MutableStateFlow(OnlineHomeFeed())
        every { onlineRepo.isLoadingHome } returns MutableStateFlow(false)
        every { onlineRepo.homeError } returns MutableStateFlow(null)
        every { onlineRepo.savedAlbums } returns MutableStateFlow(emptyList())
        every { onlineRepo.savedArtists } returns MutableStateFlow(emptyList())

        youtubeRepo = mockk(relaxed = true)
        every { youtubeRepo.importProgress } returns MutableStateFlow(YouTubeImportProgress())
        every { youtubeRepo.sessionEpoch } returns MutableStateFlow(0L)

        spotifySource = mockk(relaxed = true)
        every { spotifySource.savedAlbums } returns MutableStateFlow(emptyList())
        every { spotifySource.followedArtists } returns MutableStateFlow(emptyList())
        every { spotifySource.cachedHomeFeed } returns MutableStateFlow(OnlineHomeFeed())
        every { spotifySource.recencyIndex } returns MutableStateFlow(SpotifyRecencyIndex())
        coEvery { spotifySource.hydrateDiskCacheIfAvailable() } returns Unit

        spotifySyncRepo = mockk(relaxed = true)
        every { spotifySyncRepo.syncErrorEvents } returns MutableSharedFlow()
        every { spotifySyncRepo.likeMutatedEvents } returns MutableSharedFlow()

        spotifyAudioBridge = mockk(relaxed = true)

        spotifyImportRepo = mockk(relaxed = true)
        every { spotifyImportRepo.playlists } returns MutableStateFlow(emptyList())
        every { spotifyImportRepo.allCandidates } returns MutableStateFlow(emptyList())
        every { spotifyImportRepo.importProgress } returns MutableStateFlow(SpotifyImportProgress())
        every { spotifyImportRepo.syncEpoch } returns MutableStateFlow(0L)

        spotifyValidationEngine = mockk(relaxed = true)
        every { spotifyValidationEngine.report } returns MutableStateFlow(SpotifyDiagnosticReport())

        spotifyDao = mockk(relaxed = true)
        streamResolver = mockk(relaxed = true)

        youtubeDao = mockk(relaxed = true)
        every { youtubeDao.observePlaylists() } returns MutableStateFlow(emptyList())
        every { youtubeDao.observeCandidates() } returns MutableStateFlow(emptyList())

        libraryRepository = mockk(relaxed = true)
        every { libraryRepository.allTracks } returns MutableStateFlow(emptyList())
        every { libraryRepository.artists } returns MutableStateFlow(emptyList())

        downloadRepository = mockk(relaxed = true)
        playbackManager = mockk(relaxed = true)

        prefsRepo = mockk(relaxed = true)
        every { prefsRepo.preferences } returns MutableStateFlow(UserPreferencesSnapshot())
        coEvery { prefsRepo.getSpotifyRateLimitedUntilMs() } returns 0L
    }

    @After
    fun tearDown() {
        SpotifyRateLimitInterceptor.resetGlobalCooldown()
        Dispatchers.resetMain()
    }

    @Test
    fun cacheHit_youtubeTrack_opensAlbumWithoutSearch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = createViewModel()
        try {
            val catalogTrack = OnlineCatalogTrack(
                videoId = "yt123",
                title = "Blinding Lights",
                artist = "The Weeknd",
                album = "After Hours",
                albumBrowseId = "MPREb_after_hours",
                artworkUrl = "https://img/art.jpg"
            )
            coEvery { onlineRepo.fetchAlbumDetail("MPREb_after_hours") } returns Result.success(
                OnlineAlbumDetail(
                    browseId = "MPREb_after_hours",
                    title = "After Hours",
                    artist = "The Weeknd",
                    artworkUrl = "https://img/art.jpg",
                    tracks = listOf(catalogTrack)
                )
            )

            vm.playCatalogTracks(listOf(catalogTrack), 0)
            vm.openAlbumForTrack(catalogTrack.toPlayableStreamTrack())
            advanceUntilIdle()

            coVerify(exactly = 0) { onlineRepo.searchOnline(any(), any()) }
            coVerify(exactly = 1) { onlineRepo.fetchAlbumDetail("MPREb_after_hours") }
            val modal = vm.detailModal.value as? OnlineDetailModalState.Album
            assertNotNull(modal)
            assertEquals("MPREb_after_hours", modal?.detail?.browseId)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun cacheHit_spotifyTrack_opensAlbumWithoutSearch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = createViewModel()
        try {
            val catalogTrack = OnlineCatalogTrack(
                videoId = "sp:track99",
                title = "Anti-Hero",
                artist = "Taylor Swift",
                album = "Midnights",
                albumBrowseId = "spotify:album:midnights123",
                artworkUrl = "https://img/midnights.jpg"
            )
            coEvery {
                spotifyImportRepo.resolveShareLinkWithUserToken("spotify:album:midnights123", any())
            } returns Result.success(
                ResolvedSpotifyCollection(
                    collectionId = "midnights123",
                    collectionName = "Midnights",
                    tracks = listOf(
                        SpotifyTrackCandidate(
                            spotifyTrackId = "track99",
                            playlistSpotifyId = "midnights123",
                            positionInPlaylist = 0,
                            title = "Anti-Hero",
                            artist = "Taylor Swift",
                            album = "Midnights",
                            durationMs = 200_000L
                        )
                    ),
                    artworkUrl = "https://img/midnights.jpg"
                )
            )

            vm.playCatalogTracks(listOf(catalogTrack), 0)
            vm.openAlbumForTrack(catalogTrack.toPlayableStreamTrack())
            advanceUntilIdle()

            coVerify(exactly = 0) { spotifySource.search(any(), any()) }
            coVerify(exactly = 1) {
                spotifyImportRepo.resolveShareLinkWithUserToken("spotify:album:midnights123", any())
            }
            val modal = vm.detailModal.value as? OnlineDetailModalState.Album
            assertNotNull(modal)
            assertEquals("spotify:album:midnights123", modal?.detail?.browseId)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun fallbackSearch_youtubeTrack_prefersMatchingMpreAndCachesResult() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = createViewModel()
        try {
            val track = Track(
                id = -10L,
                contentUri = "rexstream://yt/uncachedYt",
                title = "Save Your Tears",
                artist = "The Weeknd, Ariana Grande",
                album = "After Hours",
                artworkUri = "https://img/fallback.jpg",
                sourceType = TrackSource.ONLINE_STREAM,
                youtubeVideoId = "uncachedYt"
            )
            coEvery {
                onlineRepo.searchOnline("After Hours The Weeknd", OnlineSearchFilter.ALBUMS)
            } returns Result.success(
                OnlineSearchBundle(
                    query = "After Hours The Weeknd",
                    albums = listOf(
                        OnlineCatalogCard(
                            itemType = OnlineItemType.ALBUM,
                            title = "After Hours",
                            subtitle = "The Weeknd • 2020",
                            browseId = "OLAK5uy_not_mpre"
                        ),
                        OnlineCatalogCard(
                            itemType = OnlineItemType.ALBUM,
                            title = "After Hours (Deluxe)",
                            subtitle = "The Weeknd • 2020",
                            browseId = "MPREb_deluxe"
                        ),
                        OnlineCatalogCard(
                            itemType = OnlineItemType.ALBUM,
                            title = "After Hours",
                            subtitle = "The Weeknd • 2020",
                            browseId = "MPREb_exact"
                        )
                    )
                )
            )
            coEvery { onlineRepo.fetchAlbumDetail("MPREb_exact") } returns Result.success(
                OnlineAlbumDetail(
                    browseId = "MPREb_exact",
                    title = "After Hours",
                    artist = "The Weeknd"
                )
            )

            vm.openAlbumForTrack(track)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                onlineRepo.searchOnline("After Hours The Weeknd", OnlineSearchFilter.ALBUMS)
            }
            coVerify(exactly = 1) { onlineRepo.fetchAlbumDetail("MPREb_exact") }
            assertEquals("MPREb_exact", (vm.detailModal.value as? OnlineDetailModalState.Album)?.detail?.browseId)

            // Second tap hits the populated cache without issuing another search
            vm.openAlbumForTrack(track)
            advanceUntilIdle()
            coVerify(exactly = 1) {
                onlineRepo.searchOnline("After Hours The Weeknd", OnlineSearchFilter.ALBUMS)
            }
            coVerify(exactly = 2) { onlineRepo.fetchAlbumDetail("MPREb_exact") }
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun fallbackSearch_spotifyTrack_opensMatchingAlbumAndRespectsCooldown() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = createViewModel()
        try {
            val track = Track(
                id = -20L,
                contentUri = "rexstream://sp/spUncached",
                title = "Lavender Haze",
                artist = "Taylor Swift",
                album = "Midnights",
                sourceType = TrackSource.SPOTIFY_STREAM,
                spotifyTrackId = "spUncached"
            )

            // Active cooldown prevents firing a Spotify search request
            SpotifyRateLimitInterceptor.hydrateGlobalCooldown(System.currentTimeMillis() + 30_000L)
            vm.openAlbumForTrack(track)
            advanceUntilIdle()
            coVerify(exactly = 0) { spotifySource.search(any(), any()) }
            assertNotNull(vm.statusMessage.value)

            // Once cooldown expires, Spotify fallback search resolves and opens album detail
            SpotifyRateLimitInterceptor.resetGlobalCooldown()
            vm.clearStatusMessage()
            coEvery {
                spotifySource.search("Midnights Taylor Swift", OnlineSearchFilter.ALBUMS)
            } returns Result.success(
                OnlineSearchBundle(
                    query = "Midnights Taylor Swift",
                    albums = listOf(
                        OnlineCatalogCard(
                            itemType = OnlineItemType.ALBUM,
                            title = "Midnights",
                            subtitle = "Taylor Swift • 2022",
                            browseId = "spotify:album:mid_exact"
                        )
                    )
                )
            )
            coEvery {
                spotifyImportRepo.resolveShareLinkWithUserToken("spotify:album:mid_exact", any())
            } returns Result.success(
                ResolvedSpotifyCollection(
                    collectionId = "mid_exact",
                    collectionName = "Midnights",
                    tracks = emptyList()
                )
            )

            vm.openAlbumForTrack(track)
            advanceUntilIdle()

            coVerify(exactly = 1) {
                spotifySource.search("Midnights Taylor Swift", OnlineSearchFilter.ALBUMS)
            }
            assertEquals(
                "spotify:album:mid_exact",
                (vm.detailModal.value as? OnlineDetailModalState.Album)?.detail?.browseId
            )
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun blankAlbum_isNoOp() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = createViewModel()
        try {
            val ytBlank = Track(
                id = -30L,
                contentUri = "rexstream://yt/blankYt",
                title = "Freestyle",
                artist = "Artist",
                album = "   ",
                sourceType = TrackSource.ONLINE_STREAM,
                youtubeVideoId = "blankYt"
            )
            val spBlank = Track(
                id = -31L,
                contentUri = "rexstream://sp/blankSp",
                title = "Single",
                artist = "Artist",
                album = "",
                sourceType = TrackSource.SPOTIFY_STREAM,
                spotifyTrackId = "blankSp"
            )

            vm.openAlbumForTrack(ytBlank)
            vm.openAlbumForTrack(spBlank)
            advanceUntilIdle()

            coVerify(exactly = 0) { onlineRepo.searchOnline(any(), any()) }
            coVerify(exactly = 0) { spotifySource.search(any(), any()) }
            coVerify(exactly = 0) { onlineRepo.fetchAlbumDetail(any()) }
            assertNull(vm.detailModal.value)
            assertNull(vm.statusMessage.value)
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun searchError_doesNotCrashAndClearsLoadingState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = createViewModel()
        try {
            val ytTrack = Track(
                id = -40L,
                contentUri = "rexstream://yt/errYt",
                title = "Track A",
                artist = "Artist A",
                album = "Missing Album",
                sourceType = TrackSource.ONLINE_STREAM,
                youtubeVideoId = "errYt"
            )
            val spTrack = Track(
                id = -41L,
                contentUri = "rexstream://sp/errSp",
                title = "Track B",
                artist = "Artist B",
                album = "Broken Album",
                sourceType = TrackSource.SPOTIFY_STREAM,
                spotifyTrackId = "errSp"
            )
            coEvery { onlineRepo.searchOnline(any(), OnlineSearchFilter.ALBUMS) } returns
                Result.failure(IllegalStateException("Network unavailable"))
            coEvery { spotifySource.search(any(), OnlineSearchFilter.ALBUMS) } throws
                RuntimeException("Boom")

            vm.openAlbumForTrack(ytTrack)
            advanceUntilIdle()
            assertEquals(false, vm.isLoadingDetail.value)
            assertNull(vm.detailModal.value)
            assertEquals("Network unavailable", vm.statusMessage.value)

            vm.clearStatusMessage()
            vm.openAlbumForTrack(spTrack)
            advanceUntilIdle()
            assertEquals(false, vm.isLoadingDetail.value)
            assertNull(vm.detailModal.value)
            assertTrue(!vm.statusMessage.value.isNullOrBlank())
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun albumCache_isBoundedAndEvictsOldestEntries() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val vm = createViewModel()
        try {
            // Each track writes two keys (id + normalized metadata), so 300 tracks exceed 512 entries
            val tracks = (0 until 300).map { i ->
                OnlineCatalogTrack(
                    videoId = "yt_cap_$i",
                    title = "Song $i",
                    artist = "Artist $i",
                    album = "Album $i",
                    albumBrowseId = "MPREb_cap_$i"
                )
            }
            vm.playCatalogTracks(tracks, 0)

            assertNull(vm.lookupCachedAlbumBrowseId(tracks.first().toPlayableStreamTrack()))
            assertEquals("MPREb_cap_299", vm.lookupCachedAlbumBrowseId(tracks.last().toPlayableStreamTrack()))
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private fun createViewModel(): OnlineMusicViewModel = OnlineMusicViewModel(
        appContext = appContext,
        onlineRepo = onlineRepo,
        youtubeRepo = youtubeRepo,
        spotifySource = spotifySource,
        spotifySyncRepo = spotifySyncRepo,
        spotifyAudioBridge = spotifyAudioBridge,
        spotifyImportRepo = spotifyImportRepo,
        spotifyValidationEngine = spotifyValidationEngine,
        spotifyDao = spotifyDao,
        streamResolver = streamResolver,
        youtubeDao = youtubeDao,
        libraryRepository = libraryRepository,
        downloadRepository = downloadRepository,
        playbackManager = playbackManager,
        prefsRepo = prefsRepo
    )
}
