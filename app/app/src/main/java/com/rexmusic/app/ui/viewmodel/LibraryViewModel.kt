package com.rexmusic.app.ui.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.AlbumSummary
import com.rexmusic.app.domain.model.ArtistSummary
import com.rexmusic.app.domain.model.DuplicateGroup
import com.rexmusic.app.domain.model.GenreSummary
import com.rexmusic.app.domain.model.GenreTrackSortMode
import com.rexmusic.app.domain.model.LibraryScanMode
import com.rexmusic.app.domain.model.LibraryScanProgress
import com.rexmusic.app.domain.model.MusicFolder
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.SavedOnlineCollection
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSortOrder
import com.rexmusic.app.service.LibraryScanWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LibraryViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val libraryRepository: LibraryRepository,
    private val prefsRepo: UserPreferencesRepository
) : ViewModel() {

    val sortOrder: StateFlow<TrackSortOrder> = prefsRepo.preferences
        .map { it.sortOrder }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TrackSortOrder.TITLE_ASC)

    val scanMode: StateFlow<LibraryScanMode> = prefsRepo.preferences
        .map { it.scanMode }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryScanMode.SELECTED_FOLDERS_ONLY)

    val downloadedPinned: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.downloadedPinned }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val downloadedPinnedAtMs: StateFlow<Long> = prefsRepo.preferences
        .map { it.downloadedPinnedAtMs }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 2L)

    val deviceFolderPinned: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.deviceFolderPinned }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val deviceFolderPinnedAtMs: StateFlow<Long> = prefsRepo.preferences
        .map { it.deviceFolderPinnedAtMs }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 3L)

    val likedSongsPinned: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.likedSongsPinned }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val likedSongsPinnedAtMs: StateFlow<Long> = prefsRepo.preferences
        .map { it.likedSongsPinnedAtMs }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1L)

    val pinnedAlbums: StateFlow<Map<String, Long>> = prefsRepo.preferences
        .map { it.pinnedAlbums }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val pinnedArtists: StateFlow<Map<String, Long>> = prefsRepo.preferences
        .map { it.pinnedArtists }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val pinnedYtPlaylists: StateFlow<Map<String, Long>> = prefsRepo.preferences
        .map { it.pinnedYtPlaylists }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val favoriteAlbumKeys: StateFlow<Set<String>> = prefsRepo.preferences
        .map { it.favoriteAlbumKeys }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val favoritePlaylistKeys: StateFlow<Set<String>> = prefsRepo.preferences
        .map { it.favoritePlaylistKeys }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val savedOnlineCollections: StateFlow<List<SavedOnlineCollection>> = prefsRepo.preferences
        .map { it.savedOnlineCollections }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val subscribedArtists: StateFlow<Set<String>> = prefsRepo.preferences
        .map { it.subscribedArtists }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    val lastSelectedFolderUri: StateFlow<String?> = prefsRepo.preferences
        .map { it.lastSelectedFolderUri }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // Persisted across navigation (e.g. Library -> Playlist -> Full-Page Player -> Back stays inside that exact playlist!)
    private val _persistedDetailView = MutableStateFlow<Any?>(null)
    val persistedDetailView: StateFlow<Any?> = _persistedDetailView.asStateFlow()

    fun setPersistedDetailView(detail: Any?) {
        _persistedDetailView.value = detail
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val sortedTracks: StateFlow<List<Track>> = sortOrder
        .flatMapLatest { order -> libraryRepository.observeTracksSorted(order) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val favorites: StateFlow<List<Track>> = libraryRepository.favorites
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyPlayed: StateFlow<List<Track>> = libraryRepository.recentlyPlayed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mostPlayed: StateFlow<List<Track>> = libraryRepository.mostPlayed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentlyAdded: StateFlow<List<Track>> = libraryRepository.recentlyAdded
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val albums: StateFlow<List<AlbumSummary>> = libraryRepository.albums
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val artists: StateFlow<List<ArtistSummary>> = libraryRepository.artists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val genres: StateFlow<List<GenreSummary>> = libraryRepository.genres
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val selectedGenres: StateFlow<List<String>> = libraryRepository.selectedGenres
    val genreSortMode: StateFlow<GenreTrackSortMode> = libraryRepository.genreSortMode
    val genreFilteredTracks: StateFlow<List<Track>> = libraryRepository.genreFilteredTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val folders: StateFlow<List<MusicFolder>> = libraryRepository.folders
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<Playlist>> = libraryRepository.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val downloadedTracks: StateFlow<List<Track>> = libraryRepository.downloadedTracks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val duplicates: StateFlow<List<DuplicateGroup>> = libraryRepository.duplicates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val scanProgress: StateFlow<LibraryScanProgress> = libraryRepository.scanProgress

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val searchResults: StateFlow<List<Track>> = _searchQuery
        .flatMapLatest { q -> libraryRepository.searchTracks(q) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val searchBundle: StateFlow<LibrarySearchBundle> = kotlinx.coroutines.flow.combine(
        _searchQuery,
        artists,
        albums,
        playlists,
        searchResults
    ) { query, allArtists, allAlbums, allPlaylists, matchingTracks ->
        LibrarySearchEngine.search(
            query = query,
            artists = allArtists,
            albums = allAlbums,
            playlists = allPlaylists,
            tracks = matchingTracks
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibrarySearchBundle())

    private val _pendingNavigation = MutableStateFlow<LibraryPendingNavigation?>(null)
    val pendingNavigation: StateFlow<LibraryPendingNavigation?> = _pendingNavigation.asStateFlow()

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun openArtistByName(rawArtist: String, rawAlbumArtist: String = "") {
        val resolved = LibrarySearchEngine.resolveArtistSummary(
            rawArtist = rawArtist,
            rawAlbumArtist = rawAlbumArtist,
            artists = artists.value,
            tracks = sortedTracks.value
        ) ?: return
        _pendingNavigation.value = LibraryPendingNavigation.OpenArtist(resolved)
    }

    fun openArtist(artist: ArtistSummary) {
        _pendingNavigation.value = LibraryPendingNavigation.OpenArtist(artist)
    }

    fun openAlbum(album: AlbumSummary) {
        _pendingNavigation.value = LibraryPendingNavigation.OpenAlbum(album)
    }

    fun openPlaylist(playlist: Playlist) {
        _pendingNavigation.value = LibraryPendingNavigation.OpenPlaylist(playlist)
    }

    fun openDeviceFoldersPlaylist() {
        _pendingNavigation.value = LibraryPendingNavigation.OpenDeviceFolders
    }

    fun openLikedSongs() {
        _pendingNavigation.value = LibraryPendingNavigation.OpenLikedSongs
    }

    fun openSpotifyFolder() {
        _pendingNavigation.value = LibraryPendingNavigation.OpenSpotifyFolder
    }

    fun consumePendingNavigation() {
        _pendingNavigation.value = null
    }

    fun toggleGenreSelection(genre: String) = libraryRepository.toggleGenreSelection(genre)
    fun removeSelectedGenre(genre: String) = libraryRepository.removeSelectedGenre(genre)
    fun moveSelectedGenre(fromIndex: Int, toIndex: Int) = libraryRepository.moveSelectedGenre(fromIndex, toIndex)
    fun clearSelectedGenres() = libraryRepository.clearSelectedGenres()
    fun setGenreSortMode(mode: GenreTrackSortMode) = libraryRepository.setGenreSortMode(mode)

    fun setSortOrder(order: TrackSortOrder) {
        viewModelScope.launch { prefsRepo.setSortOrder(order) }
    }

    fun setScanMode(mode: LibraryScanMode) {
        viewModelScope.launch {
            prefsRepo.setScanMode(mode)
            libraryRepository.rescanAll()
        }
    }

    fun addFolder(treeUri: Uri) {
        viewModelScope.launch {
            libraryRepository.addSafFolder(treeUri)
        }
    }

    fun reauthorizeFolder(treeUri: Uri) {
        viewModelScope.launch {
            libraryRepository.reauthorizeFolder(treeUri)
        }
    }

    fun removeFolder(folderUri: String) {
        viewModelScope.launch {
            libraryRepository.removeFolder(folderUri)
        }
    }

    fun setDefaultDownloadFolder(folderUri: String) {
        viewModelScope.launch {
            libraryRepository.setDefaultDownloadFolder(folderUri)
        }
    }

    fun rescanFolder(folderUri: String) {
        viewModelScope.launch { libraryRepository.rescanFolder(folderUri) }
    }

    fun rescanAll() {
        viewModelScope.launch {
            libraryRepository.rescanAll()
            libraryRepository.refreshArtistPortraits()
        }
    }

    fun ensureArtistPortrait(artistName: String) {
        viewModelScope.launch { libraryRepository.ensureArtistPortrait(artistName) }
    }

    fun scheduleBackgroundScan() {
        LibraryScanWorker.enqueue(appContext)
    }

    fun toggleFavorite(track: Track) {
        viewModelScope.launch {
            libraryRepository.toggleFavorite(track.id, !track.isFavorite)
        }
    }

    fun createPlaylist(name: String, description: String = "") {
        viewModelScope.launch { libraryRepository.createPlaylist(name, description) }
    }

    fun renamePlaylist(playlistId: Long, newName: String) {
        viewModelScope.launch { libraryRepository.renamePlaylist(playlistId, newName) }
    }

    fun setPlaylistPinned(playlistId: Long, pinned: Boolean) {
        viewModelScope.launch { libraryRepository.setPlaylistPinned(playlistId, pinned) }
    }

    fun setLikedSongsPinned(pinned: Boolean) {
        viewModelScope.launch {
            prefsRepo.setLikedSongsPinned(pinned, if (pinned) System.currentTimeMillis() else 0L)
        }
    }

    fun setDownloadedPinned(pinned: Boolean) {
        viewModelScope.launch {
            prefsRepo.setDownloadedPinned(pinned, if (pinned) System.currentTimeMillis() else 0L)
        }
    }

    fun setDeviceFolderPinned(pinned: Boolean) {
        viewModelScope.launch {
            prefsRepo.setDeviceFolderPinned(pinned, if (pinned) System.currentTimeMillis() else 0L)
        }
    }

    fun albumPinKey(album: AlbumSummary): String =
        "${LibraryMetadataEngine.normalizeMatchKey(album.album)}::${LibraryMetadataEngine.normalizeMatchKey(album.artist)}"

    fun artistPinKey(artistName: String): String =
        LibraryMetadataEngine.normalizeMatchKey(artistName)

    fun setAlbumPinned(album: AlbumSummary, pinned: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAlbumPinned(albumPinKey(album), pinned, if (pinned) System.currentTimeMillis() else 0L)
        }
    }

    fun setArtistPinned(artistName: String, pinned: Boolean) {
        viewModelScope.launch {
            prefsRepo.setArtistPinned(artistPinKey(artistName), pinned, if (pinned) System.currentTimeMillis() else 0L, isYouTubeArtist = false)
        }
    }

    fun setOnlineAlbumPinned(browseId: String, title: String, subtitle: String, artworkUrl: String?, pinned: Boolean) {
        val key = if (browseId.startsWith("spotify:album:")) "sp_alb_${browseId.removePrefix("spotify:album:").trim()}"
        else "yt_alb_${browseId.trim()}"
        viewModelScope.launch {
            prefsRepo.setAlbumPinned(key, pinned, if (pinned) System.currentTimeMillis() else 0L)
            if (pinned) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = key,
                        kind = com.rexmusic.app.domain.model.OnlineCollectionKind.ALBUM,
                        browseId = browseId,
                        title = title,
                        subtitle = subtitle,
                        artworkUrl = artworkUrl
                    )
                )
            } else if (key !in favoriteAlbumKeys.value) {
                prefsRepo.removeSavedOnlineCollection(key)
            }
        }
    }

    fun setOnlineAlbumFavorite(browseId: String, title: String, subtitle: String, artworkUrl: String?, favorite: Boolean) {
        val key = if (browseId.startsWith("spotify:album:")) "sp_alb_${browseId.removePrefix("spotify:album:").trim()}"
        else "yt_alb_${browseId.trim()}"
        viewModelScope.launch {
            prefsRepo.setAlbumFavorite(key, favorite)
            if (favorite) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = key,
                        kind = com.rexmusic.app.domain.model.OnlineCollectionKind.ALBUM,
                        browseId = browseId,
                        title = title,
                        subtitle = subtitle,
                        artworkUrl = artworkUrl
                    )
                )
            } else if (!pinnedAlbums.value.containsKey(key)) {
                prefsRepo.removeSavedOnlineCollection(key)
            }
        }
    }

    fun setOnlineArtistPinned(channelId: String, name: String, subtitle: String, artworkUrl: String?, pinned: Boolean) {
        val canonicalId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(channelId)
            ?: channelId.trim()
        val key = artistPinKey(name).ifBlank { "yt_art_$canonicalId" }
        val colKey = "yt_art_${canonicalId.ifBlank { key }}"
        val isSubscribed = key in subscribedArtists.value
        viewModelScope.launch {
            prefsRepo.setArtistPinned(key, pinned, if (pinned) System.currentTimeMillis() else 0L, isYouTubeArtist = !channelId.startsWith("spotify:artist:"))
            if (pinned) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = colKey,
                        kind = com.rexmusic.app.domain.model.OnlineCollectionKind.ARTIST,
                        browseId = canonicalId,
                        title = name,
                        subtitle = subtitle,
                        artworkUrl = artworkUrl
                    )
                )
            } else if (!isSubscribed) {
                prefsRepo.removeSavedOnlineCollection(colKey)
            }
        }
    }

    fun setOnlineArtistSubscribed(channelId: String, name: String, subtitle: String, artworkUrl: String?, subscribed: Boolean) {
        val canonicalId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(channelId)
            ?: channelId.trim()
        val key = artistPinKey(name).ifBlank { "yt_art_$canonicalId" }
        val colKey = "yt_art_${canonicalId.ifBlank { key }}"
        val isPinned = pinnedArtists.value.containsKey(key)
        viewModelScope.launch {
            prefsRepo.setArtistSubscribed(key, subscribed, isYouTubeArtist = !channelId.startsWith("spotify:artist:"))
            if (subscribed) {
                prefsRepo.upsertSavedOnlineCollection(
                    SavedOnlineCollection(
                        key = colKey,
                        kind = com.rexmusic.app.domain.model.OnlineCollectionKind.ARTIST,
                        browseId = canonicalId,
                        title = name,
                        subtitle = subtitle,
                        artworkUrl = artworkUrl
                    )
                )
            } else if (!isPinned) {
                prefsRepo.removeSavedOnlineCollection(colKey)
            }
        }
    }

    fun setYtPlaylistPinned(youtubePlaylistId: String, pinned: Boolean) {
        val cleanId = youtubePlaylistId.trim().removePrefix("VL")
        viewModelScope.launch {
            prefsRepo.setYtPlaylistPinned(cleanId, pinned, if (pinned) System.currentTimeMillis() else 0L)
        }
    }

    fun playlistFavKey(playlistId: Long): String = "pl_$playlistId"

    fun ytPlaylistFavKey(youtubePlaylistId: String): String =
        "yt_pl_${youtubePlaylistId.trim().removePrefix("VL")}"

    fun togglePlaylistFavorite(playlistId: Long) {
        val key = playlistFavKey(playlistId)
        val next = key !in favoritePlaylistKeys.value
        viewModelScope.launch { prefsRepo.setPlaylistFavorite(key, next) }
    }

    fun toggleYtPlaylistFavorite(youtubePlaylistId: String) {
        val key = ytPlaylistFavKey(youtubePlaylistId)
        val next = key !in favoritePlaylistKeys.value
        viewModelScope.launch { prefsRepo.setPlaylistFavorite(key, next) }
    }

    fun toggleAlbumFavorite(album: AlbumSummary) {
        val key = albumPinKey(album)
        val next = key !in favoriteAlbumKeys.value
        viewModelScope.launch { prefsRepo.setAlbumFavorite(key, next) }
    }

    fun deletePlaylist(playlistId: Long) {
        viewModelScope.launch { libraryRepository.deletePlaylist(playlistId) }
    }

    fun addTrackToPlaylist(playlistId: Long, trackId: Long) {
        viewModelScope.launch { libraryRepository.addTracksToPlaylist(playlistId, listOf(trackId)) }
    }

    fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) {
        viewModelScope.launch { libraryRepository.removeTrackFromPlaylist(playlistId, trackId) }
    }

    fun observePlaylistTracks(playlistId: Long): Flow<List<Track>> =
        libraryRepository.observeTracksForPlaylist(playlistId)

    fun observeFolderTracks(folderUri: String): Flow<List<Track>> =
        libraryRepository.observeTracksInFolder(folderUri)

    fun observeTracksForAlbum(albumName: String, albumArtist: String): Flow<List<Track>> =
        libraryRepository.observeTracksForAlbum(albumName, albumArtist)

    fun observeTracksForArtist(artistName: String): Flow<List<Track>> =
        libraryRepository.observeTracksForArtist(artistName)

    fun observeAlbumsForArtist(artistName: String): Flow<List<AlbumSummary>> =
        libraryRepository.observeAlbumsForArtist(artistName)
}

data class LibrarySearchBundle(
    val query: String = "",
    val artists: List<ArtistSummary> = emptyList(),
    val albums: List<AlbumSummary> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val tracks: List<Track> = emptyList()
) {
    val isEmpty: Boolean
        get() = artists.isEmpty() && albums.isEmpty() && playlists.isEmpty() && tracks.isEmpty()
}

sealed interface LibraryPendingNavigation {
    data class OpenArtist(val artist: ArtistSummary) : LibraryPendingNavigation
    data class OpenAlbum(val album: AlbumSummary) : LibraryPendingNavigation
    data class OpenPlaylist(val playlist: Playlist) : LibraryPendingNavigation
    data object OpenDeviceFolders : LibraryPendingNavigation
    data object OpenLikedSongs : LibraryPendingNavigation
    data object OpenSpotifyFolder : LibraryPendingNavigation
}

object LibrarySearchEngine {
    fun search(
        query: String,
        artists: List<ArtistSummary>,
        albums: List<AlbumSummary>,
        playlists: List<Playlist>,
        tracks: List<Track>
    ): LibrarySearchBundle {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return LibrarySearchBundle(
                query = "",
                artists = artists,
                albums = albums,
                playlists = playlists,
                tracks = tracks
            )
        }
        val normQuery = LibraryMetadataEngine.normalizeMatchKey(trimmed)
        fun matchesText(candidate: String?): Boolean {
            if (candidate.isNullOrBlank()) return false
            if (candidate.contains(trimmed, ignoreCase = true)) return true
            if (normQuery.isBlank()) return false
            return LibraryMetadataEngine.normalizeMatchKey(candidate).contains(normQuery)
        }

        fun rankScore(primary: String, secondary: String? = null): Int = when {
            primary.equals(trimmed, ignoreCase = true) -> 0
            primary.startsWith(trimmed, ignoreCase = true) -> 1
            primary.contains(trimmed, ignoreCase = true) -> 2
            !secondary.isNullOrBlank() && secondary.equals(trimmed, ignoreCase = true) -> 3
            !secondary.isNullOrBlank() && secondary.startsWith(trimmed, ignoreCase = true) -> 4
            !secondary.isNullOrBlank() && secondary.contains(trimmed, ignoreCase = true) -> 5
            else -> 6
        }

        val matchedArtists = artists
            .filter { matchesText(it.artist) }
            .sortedWith(compareBy<ArtistSummary> { rankScore(it.artist) }.thenBy { it.artist.lowercase() })

        val matchedAlbums = albums
            .filter { matchesText(it.album) || matchesText(it.artist) }
            .sortedWith(
                compareBy<AlbumSummary> { rankScore(it.album, it.artist) }
                    .thenBy { it.album.lowercase() }
            )

        val matchedPlaylists = playlists
            .filter { matchesText(it.name) || matchesText(it.description) }
            .sortedWith(
                compareBy<Playlist> { rankScore(it.name, it.description) }
                    .thenBy { it.name.lowercase() }
            )

        val matchedTracks = tracks
            .filter {
                matchesText(it.title) ||
                    matchesText(it.artist) ||
                    matchesText(it.albumArtist) ||
                    matchesText(it.album) ||
                    matchesText(it.genre)
            }
            .sortedWith(compareBy<Track> { rankScore(it.title, it.artist) }.thenBy { it.title.lowercase() })

        return LibrarySearchBundle(
            query = trimmed,
            artists = matchedArtists,
            albums = matchedAlbums,
            playlists = matchedPlaylists,
            tracks = matchedTracks
        )
    }

    fun resolveArtistSummary(
        rawArtist: String,
        rawAlbumArtist: String = "",
        artists: List<ArtistSummary>,
        tracks: List<Track>
    ): ArtistSummary? {
        if (rawArtist.isBlank() && rawAlbumArtist.isBlank()) return null
        val cleanRaw = LibraryMetadataEngine.cleanDisplayText(rawArtist)
        val primaryCandidate = LibraryMetadataEngine
            .extractPrimaryArtist(rawArtist, rawAlbumArtist)
            .ifBlank { cleanRaw }
        if (primaryCandidate.isBlank() && cleanRaw.isBlank()) return null

        val normPrimary = LibraryMetadataEngine.normalizeMatchKey(primaryCandidate)
        val normRaw = LibraryMetadataEngine.normalizeMatchKey(cleanRaw)

        if (normPrimary.isNotBlank()) {
            artists.firstOrNull {
                LibraryMetadataEngine.normalizeMatchKey(it.artist) == normPrimary
            }?.let { return it }
        }
        if (normRaw.isNotBlank()) {
            artists.firstOrNull {
                LibraryMetadataEngine.normalizeMatchKey(it.artist) == normRaw
            }?.let { return it }
        }

        val allCredits = LibraryMetadataEngine.extractAllArtists(cleanRaw, rawAlbumArtist)
        for (credit in allCredits) {
            val normCredit = LibraryMetadataEngine.normalizeMatchKey(credit)
            if (normCredit.isNotBlank()) {
                artists.firstOrNull {
                    LibraryMetadataEngine.normalizeMatchKey(it.artist) == normCredit
                }?.let { return it }
            }
        }

        if (normPrimary.length >= 2) {
            artists.firstOrNull {
                val key = LibraryMetadataEngine.normalizeMatchKey(it.artist)
                key.isNotBlank() && (key.contains(normPrimary) || normPrimary.contains(key))
            }?.let { return it }
        }

        val matchingTracks = LibraryMetadataEngine.tracksForArtist(tracks, primaryCandidate)
            .ifEmpty { LibraryMetadataEngine.tracksForArtist(tracks, cleanRaw) }
        val matchingAlbums = LibraryMetadataEngine.buildAlbums(matchingTracks)
        return ArtistSummary(
            artist = primaryCandidate,
            albumCount = matchingAlbums.size,
            trackCount = matchingTracks.size,
            artworkUri = matchingTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
        )
    }
}
