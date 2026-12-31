package com.rexmusic.app.ui.screens

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.FolderSpecial
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.PersonAddAlt1
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.rexmusic.app.domain.library.TrackVibeClassifier
import com.rexmusic.app.domain.library.TrackVibeTag
import com.rexmusic.app.domain.model.AlbumSummary
import com.rexmusic.app.domain.model.ArtistSummary
import com.rexmusic.app.domain.model.GenreTrackSortMode
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.MusicFolder
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineCollectionKind
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.domain.model.YouTubeTrackCandidate
import com.rexmusic.app.ui.components.DeviceFolderCollectionCoverArt
import com.rexmusic.app.ui.components.DownloadedCollectionCoverArt
import com.rexmusic.app.ui.components.LikedSongsCoverArt
import com.rexmusic.app.ui.components.OnlineCatalogTrackRow
import com.rexmusic.app.ui.components.PrefetchVisibleSpotifyTracksEffect
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.TrackRowItem
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexGlassEnvironment
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import com.rexmusic.app.ui.viewmodel.LibraryPendingNavigation
import com.rexmusic.app.ui.viewmodel.LibraryViewModel
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.flow.flowOf

enum class LibraryTab(val label: String) {
    ALL("All"),
    PLAYLISTS("Playlists"),
    ALBUMS("Albums"),
    ARTISTS("Artists"),
    DOWNLOADED("Downloaded"),
    SONGS("Songs"),
    FOLDERS("Folders"),
    GENRES("Genres"),
    FAVORITES("Favorites")
}

private fun libraryCardTint(
    env: RexGlassEnvironment,
    accent: Color,
    legacyAlpha: Float,
    glassWeight: Float
): Color = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
    accent.copy(alpha = glassWeight).compositeOver(base).copy(alpha = 0.56f)
} else {
    accent.copy(alpha = legacyAlpha)
}

@Composable
private fun libraryFilterChipColors(env: RexGlassEnvironment) = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF070B14) else Color(0xFF0E162A)
    val isQuality = env.quality == LiquidGlassQuality.FULL_REFRACTION
    FilterChipDefaults.filterChipColors(
        containerColor = base.copy(alpha = if (isQuality) 0.40f else 0.72f),
        labelColor = RexColors.TextPrimary,
        iconColor = RexColors.TextPrimary,
        selectedContainerColor = env.accentColor.copy(alpha = if (isQuality) 0.28f else 0.26f)
            .compositeOver(base)
            .copy(alpha = if (isQuality) 0.54f else 0.82f),
        selectedLabelColor = Color.White,
        selectedLeadingIconColor = Color.White
    )
} else {
    FilterChipDefaults.filterChipColors()
}

@Composable
private fun libraryFilterChipBorder(env: RexGlassEnvironment, selected: Boolean): BorderStroke? = if (env.isLiquidGlass) {
    val isQuality = env.quality == LiquidGlassQuality.FULL_REFRACTION
    if (selected) {
        BorderStroke(1.dp, env.accentColor.copy(alpha = if (isQuality) 0.82f else 0.72f))
    } else {
        BorderStroke(0.9.dp, Color.White.copy(alpha = if (isQuality) 0.30f else 0.20f))
    }
} else {
    FilterChipDefaults.filterChipBorder(enabled = true, selected = selected)
}

private enum class LibrarySortOption(val label: String) {
    RECENTS("Recents"),
    RECENTLY_ADDED("Recently added"),
    ALPHABETICAL("Alphabetical"),
    CREATOR("Creator")
}

private sealed interface LibraryDetailView {
    data object LikedSongs : LibraryDetailView
    data object DeviceFolders : LibraryDetailView
    data object SpotifyFolderDetail : LibraryDetailView
    data class YouTubePlaylistDetail(val ytPlaylist: YouTubePlaylist) : LibraryDetailView
    data class PlaylistDetail(val playlist: Playlist) : LibraryDetailView
    data class AlbumDetail(val album: AlbumSummary) : LibraryDetailView
    data class FolderDetail(val folder: MusicFolder) : LibraryDetailView
}

private sealed interface PlaylistSheetTarget {
    data object LikedSongs : PlaylistSheetTarget
    data object DeviceFolders : PlaylistSheetTarget
    data object Downloaded : PlaylistSheetTarget
    data class CustomPlaylist(val playlist: Playlist) : PlaylistSheetTarget
    data class YouTubePlaylistTarget(val ytPlaylist: YouTubePlaylist) : PlaylistSheetTarget
    data class AlbumTarget(val album: AlbumSummary) : PlaylistSheetTarget
    data class ArtistTarget(val artist: ArtistSummary) : PlaylistSheetTarget
    data class OnlineAlbumTarget(val card: OnlineCatalogCard) : PlaylistSheetTarget
    data class OnlineArtistTarget(val card: OnlineCatalogCard) : PlaylistSheetTarget
}

private sealed interface UnifiedLibraryEntry {
    val stableKey: String
    val sortTitle: String
    val sortCreator: String
    val sortUpdatedMs: Long
    val isPinned: Boolean
    val pinnedAtMs: Long
    val isFavorite: Boolean get() = false

    data class LikedSongsEntry(
        val trackCount: Int,
        val totalDurationMs: Long,
        override val isPinned: Boolean = true,
        override val pinnedAtMs: Long = 1L
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_liked_songs"
        override val sortTitle = "Liked Songs"
        override val sortCreator = "You"
        override val sortUpdatedMs = Long.MAX_VALUE
    }

    data class DeviceFolderEntry(
        val trackCount: Int,
        val totalDurationMs: Long,
        val folderCount: Int,
        override val isPinned: Boolean = true,
        override val pinnedAtMs: Long = 3L
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_device_folders"
        override val sortTitle = "Device Music (Folders)"
        override val sortCreator = "Local Folders"
        override val sortUpdatedMs = Long.MAX_VALUE - 2L
    }

    data class SpotifyFolderEntry(
        val playlistCount: Int,
        val trackCount: Int,
        val playlists: List<Playlist>,
        val coverArtworkUri: String?,
        override val isPinned: Boolean = true,
        override val pinnedAtMs: Long = 2L
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_spotify_playlists_folder"
        override val sortTitle = "Spotify Playlists"
        override val sortCreator = "Spotify Import"
        override val sortUpdatedMs = playlists.maxOfOrNull { it.updatedAtMs } ?: 0L
    }

    data class YouTubePlaylistEntry(
        val ytPlaylist: YouTubePlaylist,
        override val isPinned: Boolean = false,
        override val pinnedAtMs: Long = 0L,
        override val isFavorite: Boolean = false
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_ytpl_${ytPlaylist.youtubePlaylistId}"
        override val sortTitle = ytPlaylist.title
        override val sortCreator = if (ytPlaylist.youtubePlaylistId.startsWith("spotify:")) "Spotify" else "YouTube Music"
        override val sortUpdatedMs = ytPlaylist.lastSyncedAtMs
    }

    data class OnlineAlbumCardEntry(
        val card: OnlineCatalogCard,
        val activityMs: Long = 0L,
        override val isPinned: Boolean = false,
        override val pinnedAtMs: Long = 0L,
        override val isFavorite: Boolean = false
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_onalb_${card.browseId ?: card.title}"
        override val sortTitle = card.title
        override val sortCreator = card.subtitle.ifBlank { if (card.browseId?.startsWith("spotify:") == true) "Spotify" else "YouTube Music" }
        override val sortUpdatedMs = activityMs
    }

    data class OnlineArtistCardEntry(
        val card: OnlineCatalogCard,
        val activityMs: Long = 0L,
        override val isPinned: Boolean = false,
        override val pinnedAtMs: Long = 0L
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_onart_${card.browseId ?: card.title}"
        override val sortTitle = card.title
        override val sortCreator = card.title
        override val sortUpdatedMs = activityMs
    }

    data class PlaylistEntry(
        val playlist: Playlist,
        override val isFavorite: Boolean = false
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_pl_${playlist.id}"
        override val sortTitle = playlist.name
        override val sortCreator = if (playlist.isSpotifySynced) "Spotify" else "You"
        override val sortUpdatedMs = playlist.updatedAtMs
        override val isPinned = playlist.isPinned
        override val pinnedAtMs = playlist.pinnedAtMs
    }

    data class DownloadedEntry(
        val trackCount: Int,
        override val isPinned: Boolean = true,
        override val pinnedAtMs: Long = 2L
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_downloaded"
        override val sortTitle = "Downloaded Music"
        override val sortCreator = "RexMusic"
        override val sortUpdatedMs = Long.MAX_VALUE - 1L
    }

    data class AlbumEntry(
        val album: AlbumSummary,
        val activityMs: Long,
        override val isPinned: Boolean = false,
        override val pinnedAtMs: Long = 0L,
        override val isFavorite: Boolean = false
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_alb_${com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(album.album)}_${com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(album.artist)}"
        override val sortTitle = album.album
        override val sortCreator = album.artist
        override val sortUpdatedMs = activityMs
    }

    data class ArtistEntry(
        val artist: ArtistSummary,
        val activityMs: Long,
        override val isPinned: Boolean = false,
        override val pinnedAtMs: Long = 0L
    ) : UnifiedLibraryEntry {
        override val stableKey = "entry_art_${com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(artist.artist)}"
        override val sortTitle = artist.artist
        override val sortCreator = artist.artist
        override val sortUpdatedMs = activityMs
    }
}

@Composable
fun LibraryScreen(
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    onlineMusicViewModel: OnlineMusicViewModel,
    onOpenFolders: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenSettings: () -> Unit = {}
) {
    val env = LocalRexGlassEnv.current
    val haptics = LocalHapticFeedback.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE && configuration.screenWidthDp >= 540
    val listBottomPad = rexChromeBottomPadding()

    var selectedTab by rememberSaveable { mutableStateOf(LibraryTab.ALL) }
    var sortOption by rememberSaveable { mutableStateOf(LibrarySortOption.RECENTS) }
    var isGridView by rememberSaveable { mutableStateOf(true) }
    var showSortSheet by remember { mutableStateOf(false) }
    var playlistSheetTarget by remember { mutableStateOf<PlaylistSheetTarget?>(null) }
    var renamingPlaylistTarget by remember { mutableStateOf<Playlist?>(null) }
    var showDuplicatesDialog by remember { mutableStateOf(false) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var addToPlaylistTrack by remember { mutableStateOf<Track?>(null) }
    val rawPersistedDetail by libraryViewModel.persistedDetailView.collectAsStateWithLifecycle()
    val detailView: LibraryDetailView? = rawPersistedDetail as? LibraryDetailView
    val setDetailView: (LibraryDetailView?) -> Unit = { target ->
        libraryViewModel.setPersistedDetailView(target)
    }

    val tracks by libraryViewModel.sortedTracks.collectAsStateWithLifecycle()
    val albums by libraryViewModel.albums.collectAsStateWithLifecycle()
    val artists by libraryViewModel.artists.collectAsStateWithLifecycle()
    val genres by libraryViewModel.genres.collectAsStateWithLifecycle()
    val selectedGenres by libraryViewModel.selectedGenres.collectAsStateWithLifecycle()
    val genreSortMode by libraryViewModel.genreSortMode.collectAsStateWithLifecycle()
    val genreFilteredTracks by libraryViewModel.genreFilteredTracks.collectAsStateWithLifecycle()
    val folders by libraryViewModel.folders.collectAsStateWithLifecycle()
    val playlists by libraryViewModel.playlists.collectAsStateWithLifecycle()
    val favorites by libraryViewModel.favorites.collectAsStateWithLifecycle()
    val downloadedTracks by libraryViewModel.downloadedTracks.collectAsStateWithLifecycle()
    val recentlyPlayed by libraryViewModel.recentlyPlayed.collectAsStateWithLifecycle()
    val duplicates by libraryViewModel.duplicates.collectAsStateWithLifecycle()
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val likedPinned by libraryViewModel.likedSongsPinned.collectAsStateWithLifecycle()
    val likedPinnedAt by libraryViewModel.likedSongsPinnedAtMs.collectAsStateWithLifecycle()
    val downloadedPinned by libraryViewModel.downloadedPinned.collectAsStateWithLifecycle()
    val downloadedPinnedAt by libraryViewModel.downloadedPinnedAtMs.collectAsStateWithLifecycle()
    val deviceFolderPinned by libraryViewModel.deviceFolderPinned.collectAsStateWithLifecycle()
    val deviceFolderPinnedAt by libraryViewModel.deviceFolderPinnedAtMs.collectAsStateWithLifecycle()
    val pinnedAlbums by libraryViewModel.pinnedAlbums.collectAsStateWithLifecycle()
    val pinnedArtists by libraryViewModel.pinnedArtists.collectAsStateWithLifecycle()
    val pinnedYtPlaylists by libraryViewModel.pinnedYtPlaylists.collectAsStateWithLifecycle()
    val favoriteAlbumKeys by libraryViewModel.favoriteAlbumKeys.collectAsStateWithLifecycle()
    val favoritePlaylistKeys by libraryViewModel.favoritePlaylistKeys.collectAsStateWithLifecycle()
    val savedOnlineCollections by libraryViewModel.savedOnlineCollections.collectAsStateWithLifecycle()
    val subscribedArtists by libraryViewModel.subscribedArtists.collectAsStateWithLifecycle()
    val pendingNavigation by libraryViewModel.pendingNavigation.collectAsStateWithLifecycle()

    val onlineModeEnabled by onlineMusicViewModel.onlineModeEnabled.collectAsStateWithLifecycle()
    val activeOnlineSource by onlineMusicViewModel.activeOnlineSource.collectAsStateWithLifecycle()
    val spotifySession by onlineMusicViewModel.spotifySession.collectAsStateWithLifecycle()
    val syncedSpotifyPlaylists by onlineMusicViewModel.syncedSpotifyPlaylists.collectAsStateWithLifecycle()
    val syncedSpotifyCandidates by onlineMusicViewModel.syncedSpotifyCandidates.collectAsStateWithLifecycle()
    val spotifyImportProgress by onlineMusicViewModel.spotifyImportProgress.collectAsStateWithLifecycle()
    val ytImportProgress by onlineMusicViewModel.ytImportProgress.collectAsStateWithLifecycle()
    val ytSession by onlineMusicViewModel.youtubeSession.collectAsStateWithLifecycle()
    val ytPlaylists by onlineMusicViewModel.syncedYouTubePlaylists.collectAsStateWithLifecycle()
    val ytCandidates by onlineMusicViewModel.syncedYouTubeCandidates.collectAsStateWithLifecycle()
    val savedOnlineAlbums by onlineMusicViewModel.savedAlbums.collectAsStateWithLifecycle()
    val savedOnlineArtists by onlineMusicViewModel.savedArtists.collectAsStateWithLifecycle()
    val spotifyRecency by onlineMusicViewModel.spotifyRecency.collectAsStateWithLifecycle()

    val isSpotifyActive = onlineModeEnabled && activeOnlineSource == "SPOTIFY"
    val isSpotifySignedIn = spotifySession.isConnected && !spotifySession.needsReauth
    val isYtSignedIn = ytSession.isConnected && !ytSession.needsReauth
    val isActiveOnlineSignedIn = if (isSpotifyActive) isSpotifySignedIn else isYtSignedIn
    val sourceSavedCollections = remember(savedOnlineCollections, isSpotifyActive) {
        savedOnlineCollections.filter { col ->
            if (isSpotifyActive) col.browseId.startsWith("spotify:") else !col.browseId.startsWith("spotify:")
        }
    }
    val visibleYtPlaylists = remember(ytPlaylists, isYtSignedIn, syncedSpotifyPlaylists, isSpotifyActive, isSpotifySignedIn) {
        if (isSpotifyActive) {
            if (isSpotifySignedIn) {
                syncedSpotifyPlaylists
                    .filterNot { it.spotifyId == com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID }
                    .map { sp ->
                        YouTubePlaylist(
                            youtubePlaylistId = "spotify:playlist:${sp.spotifyId}",
                            browseId = "spotify:playlist:${sp.spotifyId}",
                            title = sp.name,
                            artworkUrl = sp.artworkUrl,
                            totalTracks = sp.totalTracks,
                            isLikedSongs = false,
                            lastSyncedAtMs = sp.lastSyncedAtMs
                        )
                    }
            } else {
                emptyList()
            }
        } else if (isYtSignedIn) {
            ytPlaylists.filterNot { it.isLikedSongs || it.youtubePlaylistId == "ytm_liked_songs" }
        } else {
            emptyList()
        }
    }
    val ytLikedCandidates = remember(ytCandidates, isYtSignedIn, syncedSpotifyCandidates, isSpotifyActive, isSpotifySignedIn) {
        if (isSpotifyActive) {
            if (isSpotifySignedIn) {
                syncedSpotifyCandidates
                    .filter { it.playlistSpotifyId == com.rexmusic.app.data.spotify.SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID }
                    .sortedBy { it.positionInPlaylist }
                    .distinctBy { it.spotifyTrackId }
                    .mapIndexed { idx, c ->
                        YouTubeTrackCandidate(
                            playlistId = "spotify_liked_songs",
                            videoId = "sp:${c.spotifyTrackId}",
                            title = c.title,
                            artist = c.artist,
                            album = c.album,
                            durationMs = c.durationMs,
                            artworkUrl = c.artworkUrl,
                            positionInPlaylist = idx,
                            matchedLocalTrackId = c.matchedLocalTrackId
                        )
                    }
            } else {
                emptyList()
            }
        } else if (isYtSignedIn) {
            ytCandidates
                .filter { it.playlistId == "ytm_liked_songs" }
                .sortedBy { it.positionInPlaylist }
                .distinctBy { it.videoId }
        } else {
            emptyList()
        }
    }

    // Continuous two-way Liked Songs Validation Engine while viewing Liked Songs on Spotify
    val isViewingSpotifyLiked = detailView is LibraryDetailView.LikedSongs &&
        onlineModeEnabled && activeOnlineSource == "SPOTIFY" && isSpotifySignedIn
    LaunchedEffect(isViewingSpotifyLiked) {
        if (!isViewingSpotifyLiked) return@LaunchedEffect
        // Single incremental check (gated by 5-min cache & rate-limit cooldown; no continuous polling loop)
        onlineMusicViewModel.validateSpotifyLikedSongs(forceFull = false)
    }

    LaunchedEffect(onlineModeEnabled, activeOnlineSource, isSpotifySignedIn) {
        if (onlineModeEnabled && activeOnlineSource == "SPOTIFY" && isSpotifySignedIn) {
            onlineMusicViewModel.ensureSpotifyLibraryLoaded()
        }
    }

    LaunchedEffect(onlineModeEnabled) {
        if (onlineModeEnabled && selectedTab in setOf(LibraryTab.SONGS, LibraryTab.FOLDERS, LibraryTab.GENRES)) {
            selectedTab = LibraryTab.ALL
        }
    }

    LaunchedEffect(pendingNavigation) {
        when (val pending = pendingNavigation) {
            is LibraryPendingNavigation.OpenArtist -> {
                libraryViewModel.consumePendingNavigation()
                onlineMusicViewModel.openArtistByName(
                    rawArtist = pending.artist.artist,
                    fallbackArtworkUrl = pending.artist.artworkUri
                )
            }
            is LibraryPendingNavigation.OpenAlbum -> {
                selectedTab = LibraryTab.ALBUMS
                setDetailView(LibraryDetailView.AlbumDetail(pending.album))
                libraryViewModel.consumePendingNavigation()
            }
            is LibraryPendingNavigation.OpenPlaylist -> {
                selectedTab = LibraryTab.PLAYLISTS
                setDetailView(LibraryDetailView.PlaylistDetail(pending.playlist))
                libraryViewModel.consumePendingNavigation()
            }
            is LibraryPendingNavigation.OpenDeviceFolders -> {
                selectedTab = LibraryTab.PLAYLISTS
                setDetailView(LibraryDetailView.DeviceFolders)
                libraryViewModel.consumePendingNavigation()
            }
            is LibraryPendingNavigation.OpenLikedSongs -> {
                selectedTab = LibraryTab.PLAYLISTS
                setDetailView(LibraryDetailView.LikedSongs)
                libraryViewModel.consumePendingNavigation()
            }
            is LibraryPendingNavigation.OpenSpotifyFolder -> {
                selectedTab = LibraryTab.PLAYLISTS
                setDetailView(LibraryDetailView.SpotifyFolderDetail)
                libraryViewModel.consumePendingNavigation()
            }
            null -> Unit
        }
    }

    BackHandler(enabled = detailView != null && !showSortSheet && playlistSheetTarget == null) {
        setDetailView(null)
    }

    val currentDetail = detailView
    if (currentDetail != null) {
        LibraryDetailContainer(
            detailView = currentDetail,
            favorites = favorites,
            tracks = tracks,
            artists = artists,
            playlists = playlists,
            ytCandidates = if (isSpotifyActive) ytLikedCandidates else ytCandidates,
            onlineModeEnabled = onlineModeEnabled,
            isYtSignedIn = isActiveOnlineSignedIn,
            isSpotifyActive = isSpotifyActive,
            spotifyFolderPlaylists = playlists.filter { it.isSpotifySynced && it.trackCount > 0 },
            playbackState = playbackState,
            libraryViewModel = libraryViewModel,
            playbackViewModel = playbackViewModel,
            onlineMusicViewModel = onlineMusicViewModel,
            listBottomPad = listBottomPad,
            isLandscape = isLandscape,
            onBack = { setDetailView(null) },
            onNavigateArtist = { artistSummary ->
                onlineMusicViewModel.openArtistByName(
                    rawArtist = artistSummary.artist,
                    fallbackArtworkUrl = artistSummary.artworkUri
                )
            },
            onNavigateAlbum = { albumSummary ->
                setDetailView(LibraryDetailView.AlbumDetail(albumSummary))
            },
            onOpenPlaylist = { playlistItem ->
                setDetailView(LibraryDetailView.PlaylistDetail(playlistItem))
            },
            onAddToPlaylistRequest = { addToPlaylistTrack = it },
            onOpenFolders = onOpenFolders
        )
    } else {
        // Compute sort lookup maps once per track update
        val recentArtistPriority = remember(recentlyPlayed) {
            val map = HashMap<String, Int>()
            recentlyPlayed.forEachIndexed { i, t ->
                val key = com.rexmusic.app.domain.library.LibraryMetadataEngine
                    .extractPrimaryArtist(t.artist, t.albumArtist).lowercase()
                map.putIfAbsent(key, i)
            }
            map
        }

        val albumAddedSecMap = remember(tracks) {
            val map = HashMap<String, Long>()
            for (t in tracks) {
                val key = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(t.album)
                val prev = map[key] ?: 0L
                if (t.dateAddedSec > prev) map[key] = t.dateAddedSec
            }
            map
        }

        val albumLastPlayedMap = remember(tracks) {
            val map = HashMap<String, Long>()
            for (t in tracks) {
                val lp = t.lastPlayedAtMs ?: continue
                val key = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(t.album)
                val prev = map[key] ?: 0L
                if (lp > prev) map[key] = lp
            }
            map
        }

        val artistAddedSecMap = remember(tracks) {
            val map = HashMap<String, Long>()
            for (t in tracks) {
                val key = com.rexmusic.app.domain.library.LibraryMetadataEngine
                    .extractPrimaryArtist(t.artist, t.albumArtist).lowercase()
                val prev = map[key] ?: 0L
                if (t.dateAddedSec > prev) map[key] = t.dateAddedSec
            }
            map
        }

        val artistLastPlayedMap = remember(tracks) {
            val map = HashMap<String, Long>()
            for (t in tracks) {
                val lp = t.lastPlayedAtMs ?: continue
                val key = com.rexmusic.app.domain.library.LibraryMetadataEngine
                    .extractPrimaryArtist(t.artist, t.albumArtist).lowercase()
                val prev = map[key] ?: 0L
                if (lp > prev) map[key] = lp
            }
            map
        }

        val sortedPlaylists = remember(playlists, sortOption) {
            val pinned = playlists.filter { it.isPinned }.sortedBy { it.pinnedAtMs }
            val unpinned = when (sortOption) {
                LibrarySortOption.RECENTS, LibrarySortOption.RECENTLY_ADDED ->
                    playlists.filterNot { it.isPinned }.sortedByDescending { it.updatedAtMs }
                LibrarySortOption.ALPHABETICAL ->
                    playlists.filterNot { it.isPinned }.sortedBy { it.name.lowercase() }
                LibrarySortOption.CREATOR ->
                    playlists.filterNot { it.isPinned }.sortedBy { if (it.isSpotifySynced) "spotify" else "you" }
            }
            pinned + unpinned
        }

        val downloadedSpotifyPlaylists = remember(sortedPlaylists) {
            sortedPlaylists.filter { it.isSpotifySynced && it.trackCount > 0 }
        }

        val sortedPlaylistSectionEntries = remember(
            favorites,
            tracks,
            folders.size,
            sortedPlaylists,
            downloadedSpotifyPlaylists,
            visibleYtPlaylists,
            ytLikedCandidates,
            isActiveOnlineSignedIn,
            onlineModeEnabled,
            isSpotifyActive,
            spotifyRecency,
            sortOption,
            likedPinned,
            likedPinnedAt,
            deviceFolderPinned,
            deviceFolderPinnedAt,
            pinnedYtPlaylists,
            favoritePlaylistKeys,
            sourceSavedCollections
        ) {
            val onlineLikedCount = if (onlineModeEnabled && isActiveOnlineSignedIn) ytLikedCandidates.size else 0
            val onlineLikedDuration = if (onlineModeEnabled && isActiveOnlineSignedIn) ytLikedCandidates.sumOf { it.durationMs } else 0L
            val likedEntry = UnifiedLibraryEntry.LikedSongsEntry(
                trackCount = favorites.size + onlineLikedCount,
                totalDurationMs = favorites.sumOf { it.durationMs } + onlineLikedDuration,
                isPinned = likedPinned,
                pinnedAtMs = likedPinnedAt
            )
            val mergedOnlinePlaylists = buildList {
                addAll(visibleYtPlaylists)
                val existingIds = visibleYtPlaylists.map { it.youtubePlaylistId.trim().removePrefix("VL") }.toHashSet()
                sourceSavedCollections
                    .filter { it.kind == OnlineCollectionKind.PLAYLIST }
                    .forEach { saved ->
                        val rawId = (saved.playlistId ?: saved.browseId).trim().removePrefix("VL")
                        if (rawId.isNotBlank() && rawId !in existingIds) {
                            existingIds.add(rawId)
                            add(
                                YouTubePlaylist(
                                    youtubePlaylistId = rawId,
                                    browseId = saved.browseId,
                                    title = saved.title,
                                    artworkUrl = saved.artworkUrl,
                                    totalTracks = 0,
                                    isLikedSongs = false,
                                    lastSyncedAtMs = saved.savedAtMs
                                )
                            )
                        }
                    }
            }
            val allPl = buildList {
                add(likedEntry)
                if (tracks.isNotEmpty() || folders.isNotEmpty()) {
                    add(
                        UnifiedLibraryEntry.DeviceFolderEntry(
                            trackCount = tracks.size,
                            totalDurationMs = tracks.sumOf { it.durationMs },
                            folderCount = folders.size,
                            isPinned = deviceFolderPinned,
                            pinnedAtMs = deviceFolderPinnedAt
                        )
                    )
                }
                if (onlineModeEnabled) {
                    if (downloadedSpotifyPlaylists.isNotEmpty()) {
                        add(
                            UnifiedLibraryEntry.SpotifyFolderEntry(
                                playlistCount = downloadedSpotifyPlaylists.size,
                                trackCount = downloadedSpotifyPlaylists.sumOf { it.trackCount },
                                playlists = downloadedSpotifyPlaylists,
                                coverArtworkUri = downloadedSpotifyPlaylists.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
                            )
                        )
                    }
                    mergedOnlinePlaylists.forEach { ytPl ->
                        val cleanId = ytPl.youtubePlaylistId.trim().removePrefix("VL")
                        val rawSpId = cleanId.removePrefix("spotify:playlist:")
                        val recTs = if (isSpotifyActive) {
                            maxOf(
                                spotifyRecency.playlistsMs[cleanId] ?: 0L,
                                spotifyRecency.playlistsMs[rawSpId] ?: 0L
                            )
                        } else 0L
                        val effectivePl = if (isSpotifyActive && recTs > 0L) {
                            ytPl.copy(lastSyncedAtMs = recTs)
                        } else ytPl
                        val pinAt = pinnedYtPlaylists[cleanId]
                        add(
                            UnifiedLibraryEntry.YouTubePlaylistEntry(
                                ytPlaylist = effectivePl,
                                isPinned = pinAt != null,
                                pinnedAtMs = pinAt ?: 0L,
                                isFavorite = libraryViewModel.ytPlaylistFavKey(cleanId) in favoritePlaylistKeys
                            )
                        )
                    }
                    // Include non-Spotify user custom playlists cleanly (Spotify playlists already live in SpotifyFolderEntry)
                    sortedPlaylists.filterNot { it.isSpotifySynced }.forEach { pl ->
                        add(
                            UnifiedLibraryEntry.PlaylistEntry(
                                playlist = pl,
                                isFavorite = libraryViewModel.playlistFavKey(pl.id) in favoritePlaylistKeys
                            )
                        )
                    }
                    // In Spotify mode, keep Followed Artists directly accessible from the Library Playlists view too
                    if (isSpotifyActive && isSpotifySignedIn && savedOnlineArtists.isNotEmpty()) {
                        savedOnlineArtists.forEach { card ->
                            val k = libraryViewModel.artistPinKey(card.title)
                            val artRec = maxOf(
                                spotifyRecency.artistsMs[card.browseId.orEmpty()] ?: 0L,
                                spotifyRecency.artistsMs[k] ?: 0L
                            )
                            val pinAt = pinnedArtists[k]
                            add(
                                UnifiedLibraryEntry.OnlineArtistCardEntry(
                                    card = card,
                                    activityMs = artRec,
                                    isPinned = pinAt != null,
                                    pinnedAtMs = pinAt ?: 0L
                                )
                            )
                        }
                    }
                } else {
                    sortedPlaylists.forEach { pl ->
                        add(
                            UnifiedLibraryEntry.PlaylistEntry(
                                playlist = pl,
                                isFavorite = libraryViewModel.playlistFavKey(pl.id) in favoritePlaylistKeys
                            )
                        )
                    }
                }
            }.distinctBy { it.stableKey }
            val pinnedFirst = allPl.filter { it.isPinned }.sortedBy { it.pinnedAtMs }
            val unpinned = when (sortOption) {
                LibrarySortOption.RECENTS, LibrarySortOption.RECENTLY_ADDED ->
                    allPl.filterNot { it.isPinned }.sortedByDescending { it.sortUpdatedMs }
                LibrarySortOption.ALPHABETICAL ->
                    allPl.filterNot { it.isPinned }.sortedBy { it.sortTitle.lowercase() }
                LibrarySortOption.CREATOR ->
                    allPl.filterNot { it.isPinned }.sortedBy { it.sortCreator.lowercase() }
            }
            pinnedFirst + unpinned
        }

        val sortedAlbums = remember(albums, sortOption, albumLastPlayedMap, albumAddedSecMap) {
            when (sortOption) {
                LibrarySortOption.RECENTS -> albums.sortedWith(
                    compareByDescending<AlbumSummary> {
                        val key = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(it.album)
                        albumLastPlayedMap[key] ?: ((albumAddedSecMap[key] ?: 0L) * 1000L)
                    }.thenBy { it.album.lowercase() }
                )
                LibrarySortOption.RECENTLY_ADDED -> albums.sortedByDescending {
                    albumAddedSecMap[com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(it.album)] ?: 0L
                }
                LibrarySortOption.ALPHABETICAL -> albums.sortedBy { it.album.lowercase() }
                LibrarySortOption.CREATOR -> albums.sortedBy { it.artist.lowercase() }
            }
        }

        val sortedArtists = remember(artists, sortOption, recentArtistPriority, artistLastPlayedMap, artistAddedSecMap) {
            when (sortOption) {
                LibrarySortOption.RECENTS -> artists.sortedWith(
                    compareBy<ArtistSummary> { recentArtistPriority[it.artist.lowercase()] ?: Int.MAX_VALUE }
                        .thenByDescending { artistLastPlayedMap[it.artist.lowercase()] ?: ((artistAddedSecMap[it.artist.lowercase()] ?: 0L) * 1000L) }
                        .thenBy { it.artist.lowercase() }
                )
                LibrarySortOption.RECENTLY_ADDED -> artists.sortedByDescending {
                    artistAddedSecMap[it.artist.lowercase()] ?: 0L
                }
                LibrarySortOption.ALPHABETICAL, LibrarySortOption.CREATOR ->
                    artists.sortedBy { it.artist.lowercase() }
            }
        }

        val unifiedEntries = remember(
            onlineModeEnabled,
            isActiveOnlineSignedIn,
            isSpotifyActive,
            spotifyRecency,
            tracks,
            folders.size,
            favorites,
            sortedPlaylists,
            downloadedSpotifyPlaylists,
            visibleYtPlaylists,
            ytLikedCandidates,
            savedOnlineAlbums,
            savedOnlineArtists,
            downloadedTracks,
            sortedAlbums,
            sortedArtists,
            sortOption,
            likedPinned,
            likedPinnedAt,
            deviceFolderPinned,
            deviceFolderPinnedAt,
            downloadedPinned,
            downloadedPinnedAt,
            pinnedAlbums,
            pinnedArtists,
            albumAddedSecMap,
            albumLastPlayedMap,
            artistLastPlayedMap,
            artistAddedSecMap,
            pinnedYtPlaylists,
            favoriteAlbumKeys,
            favoritePlaylistKeys,
            sourceSavedCollections
        ) {
            val onlineLikedCount = if (onlineModeEnabled && isActiveOnlineSignedIn) ytLikedCandidates.size else 0
            val onlineLikedDuration = if (onlineModeEnabled && isActiveOnlineSignedIn) ytLikedCandidates.sumOf { it.durationMs } else 0L
            val allEntries = buildList {
                add(
                    UnifiedLibraryEntry.LikedSongsEntry(
                        trackCount = favorites.size + onlineLikedCount,
                        totalDurationMs = favorites.sumOf { it.durationMs } + onlineLikedDuration,
                        isPinned = likedPinned,
                        pinnedAtMs = likedPinnedAt
                    )
                )
                if (tracks.isNotEmpty() || folders.isNotEmpty()) {
                    add(
                        UnifiedLibraryEntry.DeviceFolderEntry(
                            trackCount = tracks.size,
                            totalDurationMs = tracks.sumOf { it.durationMs },
                            folderCount = folders.size,
                            isPinned = deviceFolderPinned,
                            pinnedAtMs = deviceFolderPinnedAt
                        )
                    )
                }
                if (!onlineModeEnabled && downloadedTracks.isNotEmpty()) {
                    add(
                        UnifiedLibraryEntry.DownloadedEntry(
                            trackCount = downloadedTracks.size,
                            isPinned = downloadedPinned,
                            pinnedAtMs = downloadedPinnedAt
                        )
                    )
                }
                if (onlineModeEnabled) {
                    if (downloadedSpotifyPlaylists.isNotEmpty()) {
                        add(
                            UnifiedLibraryEntry.SpotifyFolderEntry(
                                playlistCount = downloadedSpotifyPlaylists.size,
                                trackCount = downloadedSpotifyPlaylists.sumOf { it.trackCount },
                                playlists = downloadedSpotifyPlaylists,
                                coverArtworkUri = downloadedSpotifyPlaylists.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
                            )
                        )
                    }
                    val mergedYtPl = buildList {
                        addAll(visibleYtPlaylists)
                        val seenIds = visibleYtPlaylists.map { it.youtubePlaylistId.trim().removePrefix("VL") }.toHashSet()
                        sourceSavedCollections
                            .filter { it.kind == OnlineCollectionKind.PLAYLIST }
                            .forEach { saved ->
                                val cleanId = (saved.playlistId ?: saved.browseId).trim().removePrefix("VL")
                                if (cleanId.isNotBlank() && cleanId !in seenIds) {
                                    seenIds.add(cleanId)
                                    add(
                                        YouTubePlaylist(
                                            youtubePlaylistId = cleanId,
                                            browseId = saved.browseId,
                                            title = saved.title,
                                            artworkUrl = saved.artworkUrl,
                                            totalTracks = 0,
                                            isLikedSongs = false,
                                            lastSyncedAtMs = saved.savedAtMs
                                        )
                                    )
                                }
                            }
                    }
                    mergedYtPl.forEach { ytPl ->
                        val cleanId = ytPl.youtubePlaylistId.trim().removePrefix("VL")
                        val rawSpId = cleanId.removePrefix("spotify:playlist:")
                        val recTs = if (isSpotifyActive) {
                            maxOf(
                                spotifyRecency.playlistsMs[cleanId] ?: 0L,
                                spotifyRecency.playlistsMs[rawSpId] ?: 0L
                            )
                        } else 0L
                        val effectivePl = if (isSpotifyActive && recTs > 0L) {
                            ytPl.copy(lastSyncedAtMs = recTs)
                        } else ytPl
                        val pinAt = pinnedYtPlaylists[cleanId]
                        add(
                            UnifiedLibraryEntry.YouTubePlaylistEntry(
                                ytPlaylist = effectivePl,
                                isPinned = pinAt != null,
                                pinnedAtMs = pinAt ?: 0L,
                                isFavorite = libraryViewModel.ytPlaylistFavKey(cleanId) in favoritePlaylistKeys
                            )
                        )
                    }
                    val mergedAlbums = buildList {
                        if (isActiveOnlineSignedIn) addAll(savedOnlineAlbums)
                        val seenAlb = mapNotNull { it.browseId?.trim() }.toHashSet()
                        sourceSavedCollections
                            .filter { it.kind == OnlineCollectionKind.ALBUM }
                            .forEach { saved ->
                                if (saved.browseId.isNotBlank() && saved.browseId !in seenAlb) {
                                    seenAlb.add(saved.browseId)
                                    add(saved.toCatalogCard())
                                }
                            }
                    }
                    mergedAlbums.forEach { card ->
                        val bid = card.browseId?.trim().orEmpty()
                        val k = if (bid.startsWith("spotify:album:")) "sp_alb_${bid.removePrefix("spotify:album:")}" else "yt_alb_$bid"
                        val normAlb = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(card.title)
                        val albRec = if (isSpotifyActive) {
                            maxOf(
                                spotifyRecency.albumsMs[bid] ?: 0L,
                                if (normAlb.isNotBlank()) spotifyRecency.albumsMs["album_name:$normAlb"] ?: 0L else 0L
                            )
                        } else 0L
                        val pinAt = pinnedAlbums[k]
                        add(
                            UnifiedLibraryEntry.OnlineAlbumCardEntry(
                                card = card,
                                activityMs = albRec,
                                isPinned = pinAt != null,
                                pinnedAtMs = pinAt ?: 0L,
                                isFavorite = k in favoriteAlbumKeys
                            )
                        )
                    }
                    val mergedArtists = buildList {
                        val normId = { id: String? ->
                            com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(id) ?: id?.trim().orEmpty()
                        }
                        if (isActiveOnlineSignedIn) addAll(savedOnlineArtists)
                        val seenArtIds = mapNotNull { normId(it.browseId).takeIf { s -> s.isNotBlank() } }.toHashSet()
                        val seenArtNames = map { com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(it.title) }.toHashSet()
                        sourceSavedCollections
                            .filter { it.kind == OnlineCollectionKind.ARTIST }
                            .forEach { saved ->
                                val cid = normId(saved.browseId)
                                val nameKey = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(saved.title)
                                val idMatch = cid.isNotBlank() && cid in seenArtIds
                                val nameMatch = nameKey.isNotBlank() && nameKey in seenArtNames
                                if (!idMatch && !nameMatch) {
                                    if (cid.isNotBlank()) seenArtIds.add(cid)
                                    if (nameKey.isNotBlank()) seenArtNames.add(nameKey)
                                    val c = saved.toCatalogCard()
                                    add(if (cid.isNotBlank() && c.browseId != cid) c.copy(browseId = cid) else c)
                                }
                            }
                    }
                    val seenArtistKeys = HashSet<String>()
                    mergedArtists.forEach { card ->
                        val k = libraryViewModel.artistPinKey(card.title)
                        if (k.isNotBlank()) seenArtistKeys.add(k)
                        val artRec = if (isSpotifyActive) {
                            maxOf(
                                spotifyRecency.artistsMs[card.browseId.orEmpty()] ?: 0L,
                                spotifyRecency.artistsMs[k] ?: 0L
                            )
                        } else 0L
                        val pinAt = pinnedArtists[k]
                        add(
                            UnifiedLibraryEntry.OnlineArtistCardEntry(
                                card = card,
                                activityMs = artRec,
                                isPinned = pinAt != null,
                                pinnedAtMs = pinAt ?: 0L
                            )
                        )
                    }
                    sortedArtists.forEach { art ->
                        val k = libraryViewModel.artistPinKey(art.artist)
                        if (k.isBlank() || seenArtistKeys.add(k)) {
                            val pinAt = pinnedArtists[k]
                            add(UnifiedLibraryEntry.ArtistEntry(art, 0L, isPinned = pinAt != null, pinnedAtMs = pinAt ?: 0L))
                        }
                    }
                } else {
                    sortedPlaylists.forEach { pl ->
                        add(
                            UnifiedLibraryEntry.PlaylistEntry(
                                playlist = pl,
                                isFavorite = libraryViewModel.playlistFavKey(pl.id) in favoritePlaylistKeys
                            )
                        )
                    }
                    sortedAlbums.forEach { alb ->
                        val k = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(alb.album)
                        val stamp = if (sortOption == LibrarySortOption.RECENTS) {
                            albumLastPlayedMap[k] ?: ((albumAddedSecMap[k] ?: 0L) * 1000L)
                        } else {
                            (albumAddedSecMap[k] ?: 0L) * 1000L
                        }
                        val albKey = libraryViewModel.albumPinKey(alb)
                        val pinAt = pinnedAlbums[albKey]
                        add(
                            UnifiedLibraryEntry.AlbumEntry(
                                album = alb,
                                activityMs = stamp,
                                isPinned = pinAt != null,
                                pinnedAtMs = pinAt ?: 0L,
                                isFavorite = albKey in favoriteAlbumKeys
                            )
                        )
                    }
                    sortedArtists.forEach { art ->
                        val k = art.artist.lowercase()
                        val stamp = if (sortOption == LibrarySortOption.RECENTS) {
                            artistLastPlayedMap[k] ?: ((artistAddedSecMap[k] ?: 0L) * 1000L)
                        } else {
                            (artistAddedSecMap[k] ?: 0L) * 1000L
                        }
                        val pinAt = pinnedArtists[libraryViewModel.artistPinKey(art.artist)]
                        add(UnifiedLibraryEntry.ArtistEntry(art, stamp, isPinned = pinAt != null, pinnedAtMs = pinAt ?: 0L))
                    }
                }
            }.distinctBy { it.stableKey }
            // First pinned playlist stays #1 at the top (Spotify-style pinnedAtMs ASC)
            val pinnedFirst = allEntries.filter { it.isPinned }.sortedBy { it.pinnedAtMs }
            val unpinned = allEntries.filterNot { it.isPinned }
            val orderedUnpinned = when (sortOption) {
                LibrarySortOption.RECENTS, LibrarySortOption.RECENTLY_ADDED ->
                    unpinned.sortedByDescending { it.sortUpdatedMs }
                LibrarySortOption.ALPHABETICAL -> unpinned.sortedBy { it.sortTitle.lowercase() }
                LibrarySortOption.CREATOR -> unpinned.sortedBy { it.sortCreator.lowercase() }
            }
            (pinnedFirst + orderedUnpinned).distinctBy { it.stableKey }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header: Your Library + Create Playlist (+), Folders, Search, Duplicates
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Your Library", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = RexColors.TextPrimary)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (duplicates.isNotEmpty()) {
                            IconButton(onClick = { showDuplicatesDialog = true }) {
                                Icon(Icons.Rounded.ContentCopy, "Duplicates (${duplicates.size})", tint = RexColors.WarmAmber)
                            }
                        }
                        IconButton(onClick = onOpenFolders) {
                            Icon(Icons.Rounded.FolderOpen, "Music Folders", tint = env.accentColor)
                        }
                        IconButton(onClick = onOpenSearch) {
                            Icon(Icons.Rounded.Search, "Search", tint = RexColors.TextPrimary)
                        }
                        IconButton(onClick = {
                            newPlaylistName = ""
                            showCreatePlaylistDialog = true
                        }) {
                            Icon(Icons.Rounded.Add, "New Playlist", tint = RexColors.TextPrimary)
                        }
                    }
                }

                // Spotify-style horizontal Filter Pills (with X reset pill when filtered!)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (selectedTab != LibraryTab.ALL) {
                        item(key = "filter_clear") {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(RexColors.TextSecondary.copy(alpha = 0.16f))
                                    .clickable { selectedTab = LibraryTab.ALL },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Close, "Reset Filter", tint = RexColors.TextPrimary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                    val visibleTabs = if (onlineModeEnabled) {
                        listOf(
                            LibraryTab.ALL,
                            LibraryTab.PLAYLISTS,
                            LibraryTab.ALBUMS,
                            LibraryTab.ARTISTS,
                            LibraryTab.FAVORITES,
                            LibraryTab.DOWNLOADED
                        )
                    } else {
                        listOf(
                            LibraryTab.ALL,
                            LibraryTab.PLAYLISTS,
                            LibraryTab.ALBUMS,
                            LibraryTab.ARTISTS,
                            LibraryTab.FAVORITES,
                            LibraryTab.DOWNLOADED,
                            LibraryTab.SONGS,
                            LibraryTab.FOLDERS,
                            LibraryTab.GENRES
                        )
                    }
                    items(visibleTabs, key = { it.name }) { tab ->
                        val isSelected = selectedTab == tab
                        val pillShape = remember { Capsule() }
                        Box(
                            modifier = Modifier
                                .clip(pillShape)
                                .background(
                                    if (isSelected) RexColors.EmeraldGlow.copy(alpha = 0.24f)
                                    else RexColors.TextSecondary.copy(alpha = 0.11f)
                                )
                                .border(
                                    BorderStroke(
                                        0.9.dp,
                                        if (isSelected) RexColors.EmeraldGlow.copy(alpha = 0.72f)
                                        else RexColors.SpecularBorder
                                    ),
                                    pillShape
                                )
                                .clickable {
                                    selectedTab = if (isSelected && tab != LibraryTab.ALL) LibraryTab.ALL else tab
                                }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (isSelected) {
                                    if (RexColors.isLightVinylMode) RexColors.EmeraldGlow else Color.White
                                } else {
                                    RexColors.TextPrimary
                                }
                            )
                        }
                    }
                }

                // Sub-header: Sort trigger + Refresh + Spotify Grid/List View Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showSortSheet = true }
                            .padding(vertical = 4.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.SwapVert, "Sort", tint = RexColors.TextPrimary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(sortOption.label, style = MaterialTheme.typography.labelLarge, color = RexColors.TextPrimary)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val isRefreshingActiveSource = if (isSpotifyActive) {
                            spotifyImportProgress.isImporting
                        } else if (onlineModeEnabled) {
                            ytImportProgress.isSyncing
                        } else {
                            false
                        }
                        IconButton(
                            onClick = {
                                when {
                                    isSpotifyActive -> onlineMusicViewModel.syncSpotifyLibrary()
                                    onlineModeEnabled -> onlineMusicViewModel.refreshYouTubeLibrary()
                                    else -> libraryViewModel.rescanAll()
                                }
                            },
                            enabled = !isRefreshingActiveSource,
                            modifier = Modifier.size(34.dp)
                        ) {
                            if (isRefreshingActiveSource) {
                                androidx.compose.material3.CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = if (isSpotifyActive) RexColors.EmeraldGlow else env.accentColor
                                )
                            } else {
                                Icon(
                                    Icons.Rounded.Refresh,
                                    contentDescription = when {
                                        isSpotifyActive -> "Refresh Spotify Library"
                                        onlineModeEnabled -> "Refresh YouTube Music Library"
                                        else -> "Rescan Local Library"
                                    },
                                    tint = RexColors.TextPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        if (selectedTab in setOf(LibraryTab.ALL, LibraryTab.PLAYLISTS, LibraryTab.ALBUMS, LibraryTab.ARTISTS)) {
                            IconButton(onClick = { isGridView = !isGridView }, modifier = Modifier.size(34.dp)) {
                                Icon(
                                    imageVector = if (isGridView) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView,
                                    contentDescription = if (isGridView) "Switch to List View" else "Switch to Grid View",
                                    tint = RexColors.TextPrimary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                val activeLibSync = if (isSpotifyActive) spotifyImportProgress.isImporting else (onlineModeEnabled && ytImportProgress.isSyncing)
                if (activeLibSync) {
                    val completed = if (isSpotifyActive) spotifyImportProgress.completedPlaylists else ytImportProgress.completedPlaylists
                    val total = if (isSpotifyActive) spotifyImportProgress.totalPlaylists else ytImportProgress.totalPlaylists
                    val frac = if (total > 0) (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    val accent = if (isSpotifyActive) RexColors.EmeraldGlow else env.accentColor
                    val msg = if (isSpotifyActive) {
                        spotifyImportProgress.statusText.ifBlank { "Syncing Spotify playlists..." }
                    } else {
                        ytImportProgress.statusText.ifBlank { "Syncing YouTube Music playlists..." }
                    }
                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        RexGlassCard(tint = libraryCardTint(env, accent, legacyAlpha = 0.14f, glassWeight = 0.20f), contentPadding = PaddingValues(12.dp)) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(
                                        if (isSpotifyActive) "Syncing Spotify Library" else "Syncing YouTube Music Library",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = RexColors.TextPrimary
                                    )
                                    if (frac != null) {
                                        Text("${(frac * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = accent)
                                    }
                                }
                                if (frac != null) {
                                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth(), color = accent)
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accent)
                                }
                                Text(msg, style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                } else if (isSpotifyActive && isSpotifySignedIn && !spotifyImportProgress.lastError.isNullOrBlank()) {
                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                        RexGlassCard(tint = libraryCardTint(env, RexColors.WarmAmber, legacyAlpha = 0.14f, glassWeight = 0.20f), contentPadding = PaddingValues(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = if (syncedSpotifyPlaylists.isEmpty()) "Spotify sync needs a retry" else "Some Spotify playlists didn’t finish syncing",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = RexColors.WarmAmber
                                    )
                                    Text(
                                        text = spotifyImportProgress.lastError.orEmpty(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RexColors.TextSecondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(onClick = { onlineMusicViewModel.syncSpotifyLibrary() }) {
                                    Text("Retry", color = RexColors.EmeraldGlow, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                // Content Body (Responsive dynamic column count across Portrait & Landscape)
                BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val gridColumns = ((maxWidth.value - 12f) / 116f).toInt().coerceIn(3, 7)

                    when (selectedTab) {
                        LibraryTab.ALL -> {
                            if (isGridView) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(gridColumns),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = listBottomPad),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    if (onlineModeEnabled && !isActiveOnlineSignedIn) {
                                        item(span = { GridItemSpan(gridColumns) }) {
                                            RexGlassCard(
                                                tint = libraryCardTint(
                                                    env = env,
                                                    accent = if (isSpotifyActive) RexColors.EmeraldGlow else RexColors.IceCyan,
                                                    legacyAlpha = 0.14f,
                                                    glassWeight = 0.20f
                                                ),
                                                onClick = onOpenSettings
                                            ) {
                                                Text(
                                                    if (isSpotifyActive) {
                                                        "Connect Spotify in Settings → Spotify Account to load your playlists, Saved Albums, Followed Artists & Liked Songs."
                                                    } else {
                                                        "Sign in to Google in Settings → YouTube Login to load your YT Music playlists, albums & Liked Songs."
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = RexColors.TextSecondary
                                                )
                                            }
                                        }
                                    }
                                    if (!activeLibSync && tracks.isEmpty() && folders.isEmpty() && playlists.isEmpty() && visibleYtPlaylists.isEmpty()) {
                                        item(span = { GridItemSpan(gridColumns) }) { EmptyLibraryCard(onOpenFolders) }
                                    }
                                    items(unifiedEntries, key = { it.stableKey }) { entry ->
                                        UnifiedGridTile(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.LikedSongsEntry -> setDetailView(LibraryDetailView.LikedSongs)
                                                    is UnifiedLibraryEntry.DeviceFolderEntry -> setDetailView(LibraryDetailView.DeviceFolders)
                                                    is UnifiedLibraryEntry.SpotifyFolderEntry -> setDetailView(LibraryDetailView.SpotifyFolderDetail)
                                                    is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                        val cleanId = entry.ytPlaylist.youtubePlaylistId
                                                        onlineMusicViewModel.openPlaylistDetail(
                                                            browseId = cleanId,
                                                            fallbackArtworkUrl = entry.ytPlaylist.artworkUrl,
                                                            titleHint = entry.ytPlaylist.title
                                                        )
                                                    }
                                                    is UnifiedLibraryEntry.OnlineAlbumCardEntry -> onlineMusicViewModel.openCatalogCard(entry.card)
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry -> onlineMusicViewModel.openArtistDetail(
                                                        channelId = entry.card.browseId.orEmpty(),
                                                        fallbackArtworkUrl = entry.card.artworkUrl,
                                                        artistNameHint = entry.card.title
                                                    )
                                                    is UnifiedLibraryEntry.PlaylistEntry -> setDetailView(LibraryDetailView.PlaylistDetail(entry.playlist))
                                                    is UnifiedLibraryEntry.DownloadedEntry -> selectedTab = LibraryTab.DOWNLOADED
                                                    is UnifiedLibraryEntry.AlbumEntry -> setDetailView(LibraryDetailView.AlbumDetail(entry.album))
                                                    is UnifiedLibraryEntry.ArtistEntry -> onlineMusicViewModel.openArtistByName(
                                                        rawArtist = entry.artist.artist,
                                                        fallbackArtworkUrl = entry.artist.artworkUri
                                                    )
                                                }
                                            },
                                            onLongClick = when (entry) {
                                                is UnifiedLibraryEntry.LikedSongsEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.LikedSongs
                                                    }
                                                }
                                                is UnifiedLibraryEntry.DeviceFolderEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.DeviceFolders
                                                    }
                                                }
                                                is UnifiedLibraryEntry.DownloadedEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.Downloaded
                                                    }
                                                }
                                                is UnifiedLibraryEntry.PlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.CustomPlaylist(entry.playlist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.YouTubePlaylistTarget(entry.ytPlaylist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.AlbumEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.AlbumTarget(entry.album)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.ArtistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.ArtistTarget(entry.artist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.OnlineAlbumCardEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.OnlineAlbumTarget(entry.card)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.OnlineArtistCardEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.OnlineArtistTarget(entry.card)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.SpotifyFolderEntry -> null
                                            }
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(unifiedEntries, key = { it.stableKey }) { entry ->
                                        UnifiedListRow(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.LikedSongsEntry -> setDetailView(LibraryDetailView.LikedSongs)
                                                    is UnifiedLibraryEntry.DeviceFolderEntry -> setDetailView(LibraryDetailView.DeviceFolders)
                                                    is UnifiedLibraryEntry.SpotifyFolderEntry -> setDetailView(LibraryDetailView.SpotifyFolderDetail)
                                                    is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                        val cleanId = entry.ytPlaylist.youtubePlaylistId
                                                        onlineMusicViewModel.openPlaylistDetail(
                                                            browseId = cleanId,
                                                            fallbackArtworkUrl = entry.ytPlaylist.artworkUrl,
                                                            titleHint = entry.ytPlaylist.title
                                                        )
                                                    }
                                                    is UnifiedLibraryEntry.OnlineAlbumCardEntry -> onlineMusicViewModel.openCatalogCard(entry.card)
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry -> onlineMusicViewModel.openArtistDetail(
                                                        channelId = entry.card.browseId.orEmpty(),
                                                        fallbackArtworkUrl = entry.card.artworkUrl,
                                                        artistNameHint = entry.card.title
                                                    )
                                                    is UnifiedLibraryEntry.PlaylistEntry -> setDetailView(LibraryDetailView.PlaylistDetail(entry.playlist))
                                                    is UnifiedLibraryEntry.DownloadedEntry -> selectedTab = LibraryTab.DOWNLOADED
                                                    is UnifiedLibraryEntry.AlbumEntry -> setDetailView(LibraryDetailView.AlbumDetail(entry.album))
                                                    is UnifiedLibraryEntry.ArtistEntry -> onlineMusicViewModel.openArtistByName(
                                                        rawArtist = entry.artist.artist,
                                                        fallbackArtworkUrl = entry.artist.artworkUri
                                                    )
                                                }
                                            },
                                            onLongClick = when (entry) {
                                                is UnifiedLibraryEntry.LikedSongsEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.LikedSongs
                                                    }
                                                }
                                                is UnifiedLibraryEntry.DeviceFolderEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.DeviceFolders
                                                    }
                                                }
                                                is UnifiedLibraryEntry.DownloadedEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.Downloaded
                                                    }
                                                }
                                                is UnifiedLibraryEntry.PlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.CustomPlaylist(entry.playlist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.YouTubePlaylistTarget(entry.ytPlaylist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.AlbumEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.AlbumTarget(entry.album)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.ArtistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.ArtistTarget(entry.artist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.OnlineAlbumCardEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.OnlineAlbumTarget(entry.card)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.OnlineArtistCardEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.OnlineArtistTarget(entry.card)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.SpotifyFolderEntry -> null
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        LibraryTab.PLAYLISTS -> {
                            if (isGridView) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(gridColumns),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = listBottomPad),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    items(sortedPlaylistSectionEntries, key = { "pl_grid_${it.stableKey}" }) { entry ->
                                        UnifiedGridTile(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.LikedSongsEntry -> setDetailView(LibraryDetailView.LikedSongs)
                                                    is UnifiedLibraryEntry.DeviceFolderEntry -> setDetailView(LibraryDetailView.DeviceFolders)
                                                    is UnifiedLibraryEntry.SpotifyFolderEntry -> setDetailView(LibraryDetailView.SpotifyFolderDetail)
                                                    is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                        val cleanId = entry.ytPlaylist.youtubePlaylistId
                                                        onlineMusicViewModel.openPlaylistDetail(
                                                            browseId = cleanId,
                                                            fallbackArtworkUrl = entry.ytPlaylist.artworkUrl,
                                                            titleHint = entry.ytPlaylist.title
                                                        )
                                                    }
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry -> onlineMusicViewModel.openArtistDetail(
                                                        channelId = entry.card.browseId.orEmpty(),
                                                        fallbackArtworkUrl = entry.card.artworkUrl,
                                                        artistNameHint = entry.card.title
                                                    )
                                                    is UnifiedLibraryEntry.PlaylistEntry -> setDetailView(LibraryDetailView.PlaylistDetail(entry.playlist))
                                                    else -> Unit
                                                }
                                            },
                                            onLongClick = when (entry) {
                                                is UnifiedLibraryEntry.LikedSongsEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.LikedSongs
                                                    }
                                                }
                                                is UnifiedLibraryEntry.DeviceFolderEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.DeviceFolders
                                                    }
                                                }
                                                is UnifiedLibraryEntry.PlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.CustomPlaylist(entry.playlist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.YouTubePlaylistTarget(entry.ytPlaylist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.OnlineArtistCardEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.OnlineArtistTarget(entry.card)
                                                    }
                                                }
                                                else -> null
                                            }
                                        )
                                    }
                                    item(span = { GridItemSpan(gridColumns) }) {
                                        RexGlassCard(tint = libraryCardTint(env, env.accentColor, legacyAlpha = 0.14f, glassWeight = 0.20f), onClick = onOpenPlaylists) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Icon(Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = env.accentColor)
                                                Spacer(Modifier.width(10.dp))
                                                Text("Open Playlist Manager", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                            }
                                        }
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(sortedPlaylistSectionEntries, key = { "pl_list_${it.stableKey}" }) { entry ->
                                        UnifiedListRow(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.LikedSongsEntry -> setDetailView(LibraryDetailView.LikedSongs)
                                                    is UnifiedLibraryEntry.DeviceFolderEntry -> setDetailView(LibraryDetailView.DeviceFolders)
                                                    is UnifiedLibraryEntry.SpotifyFolderEntry -> setDetailView(LibraryDetailView.SpotifyFolderDetail)
                                                    is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                        val cleanId = entry.ytPlaylist.youtubePlaylistId
                                                        onlineMusicViewModel.openPlaylistDetail(
                                                            browseId = cleanId,
                                                            fallbackArtworkUrl = entry.ytPlaylist.artworkUrl,
                                                            titleHint = entry.ytPlaylist.title
                                                        )
                                                    }
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry -> onlineMusicViewModel.openArtistDetail(
                                                        channelId = entry.card.browseId.orEmpty(),
                                                        fallbackArtworkUrl = entry.card.artworkUrl,
                                                        artistNameHint = entry.card.title
                                                    )
                                                    is UnifiedLibraryEntry.PlaylistEntry -> setDetailView(LibraryDetailView.PlaylistDetail(entry.playlist))
                                                    else -> Unit
                                                }
                                            },
                                            onLongClick = when (entry) {
                                                is UnifiedLibraryEntry.LikedSongsEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.LikedSongs
                                                    }
                                                }
                                                is UnifiedLibraryEntry.DeviceFolderEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.DeviceFolders
                                                    }
                                                }
                                                is UnifiedLibraryEntry.PlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.CustomPlaylist(entry.playlist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.YouTubePlaylistTarget(entry.ytPlaylist)
                                                    }
                                                }
                                                is UnifiedLibraryEntry.OnlineArtistCardEntry -> {
                                                    {
                                                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        playlistSheetTarget = PlaylistSheetTarget.OnlineArtistTarget(entry.card)
                                                    }
                                                }
                                                else -> null
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        LibraryTab.ALBUMS -> {
                            val unifiedAlbumEntries = remember(
                                onlineModeEnabled,
                                isActiveOnlineSignedIn,
                                isSpotifyActive,
                                spotifyRecency,
                                sortOption,
                                savedOnlineAlbums,
                                sourceSavedCollections,
                                sortedAlbums,
                                pinnedAlbums,
                                favoriteAlbumKeys
                            ) {
                                val list = mutableListOf<UnifiedLibraryEntry>()
                                val seenTitleKeys = HashSet<String>()
                                if (onlineModeEnabled) {
                                    val base = if (isActiveOnlineSignedIn) savedOnlineAlbums else emptyList()
                                    val combined = buildList {
                                        addAll(base)
                                        val seen = base.mapNotNull { it.browseId?.trim() }.toHashSet()
                                        sourceSavedCollections
                                            .filter { it.kind == OnlineCollectionKind.ALBUM }
                                            .forEach { saved ->
                                                if (saved.browseId.isNotBlank() && saved.browseId !in seen) {
                                                    seen.add(saved.browseId)
                                                    add(saved.toCatalogCard())
                                                }
                                            }
                                    }
                                    combined.forEach { card ->
                                        val bid = card.browseId?.trim().orEmpty()
                                        val kTitle = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(card.title)
                                        if (kTitle.isNotBlank()) seenTitleKeys.add(kTitle)
                                        val k = if (bid.startsWith("spotify:album:")) "sp_alb_${bid.removePrefix("spotify:album:")}" else "yt_alb_$bid"
                                        val albRec = if (isSpotifyActive) {
                                            maxOf(
                                                spotifyRecency.albumsMs[bid] ?: 0L,
                                                if (kTitle.isNotBlank()) spotifyRecency.albumsMs["album_name:$kTitle"] ?: 0L else 0L
                                            )
                                        } else 0L
                                        val pinAt = pinnedAlbums[k]
                                        list.add(
                                            UnifiedLibraryEntry.OnlineAlbumCardEntry(
                                                card = card,
                                                activityMs = albRec,
                                                isPinned = pinAt != null,
                                                pinnedAtMs = pinAt ?: 0L,
                                                isFavorite = k in favoriteAlbumKeys
                                            )
                                        )
                                    }
                                }
                                sortedAlbums.distinctBy { libraryViewModel.albumPinKey(it) }.forEach { alb ->
                                    val kTitle = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(alb.album)
                                    if (!onlineModeEnabled || kTitle.isBlank() || seenTitleKeys.add(kTitle)) {
                                        val key = libraryViewModel.albumPinKey(alb)
                                        val pinAt = pinnedAlbums[key]
                                        list.add(
                                            UnifiedLibraryEntry.AlbumEntry(
                                                album = alb,
                                                activityMs = albumLastPlayedMap[kTitle] ?: 0L,
                                                isPinned = pinAt != null,
                                                pinnedAtMs = pinAt ?: 0L,
                                                isFavorite = key in favoriteAlbumKeys
                                            )
                                        )
                                    }
                                }
                                val pinnedFirst = list.filter { it.isPinned }.sortedBy { it.pinnedAtMs }
                                val unpinnedSorted = when (sortOption) {
                                    LibrarySortOption.RECENTS, LibrarySortOption.RECENTLY_ADDED ->
                                        if (isSpotifyActive) list.filterNot { it.isPinned }.sortedByDescending { it.sortUpdatedMs }
                                        else list.filterNot { it.isPinned }
                                    LibrarySortOption.ALPHABETICAL -> list.filterNot { it.isPinned }.sortedBy { it.sortTitle.lowercase() }
                                    LibrarySortOption.CREATOR -> list.filterNot { it.isPinned }.sortedBy { it.sortCreator.lowercase() }
                                }
                                pinnedFirst + unpinnedSorted
                            }
                            if (isGridView) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(gridColumns),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = listBottomPad),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    if (unifiedAlbumEntries.isEmpty()) {
                                        item(span = { GridItemSpan(gridColumns) }) {
                                            RexGlassCard {
                                                Text(
                                                    "No albums in your library yet. Scan local folders or save an album from ${if (isSpotifyActive) "Spotify" else "YouTube Music"}.",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = RexColors.TextSecondary
                                                )
                                            }
                                        }
                                    }
                                    items(unifiedAlbumEntries, key = { "u_alb_g_${it.stableKey}" }) { entry ->
                                        UnifiedGridTile(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.OnlineAlbumCardEntry -> onlineMusicViewModel.openCatalogCard(entry.card)
                                                    is UnifiedLibraryEntry.AlbumEntry -> setDetailView(LibraryDetailView.AlbumDetail(entry.album))
                                                    else -> Unit
                                                }
                                            },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                playlistSheetTarget = when (entry) {
                                                    is UnifiedLibraryEntry.OnlineAlbumCardEntry -> PlaylistSheetTarget.OnlineAlbumTarget(entry.card)
                                                    is UnifiedLibraryEntry.AlbumEntry -> PlaylistSheetTarget.AlbumTarget(entry.album)
                                                    else -> null
                                                }
                                            }
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(unifiedAlbumEntries, key = { "u_alb_l_${it.stableKey}" }) { entry ->
                                        UnifiedListRow(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.OnlineAlbumCardEntry -> onlineMusicViewModel.openCatalogCard(entry.card)
                                                    is UnifiedLibraryEntry.AlbumEntry -> setDetailView(LibraryDetailView.AlbumDetail(entry.album))
                                                    else -> Unit
                                                }
                                            },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                playlistSheetTarget = when (entry) {
                                                    is UnifiedLibraryEntry.OnlineAlbumCardEntry -> PlaylistSheetTarget.OnlineAlbumTarget(entry.card)
                                                    is UnifiedLibraryEntry.AlbumEntry -> PlaylistSheetTarget.AlbumTarget(entry.album)
                                                    else -> null
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        LibraryTab.ARTISTS -> {
                            val unifiedArtistEntries = remember(
                                onlineModeEnabled,
                                isActiveOnlineSignedIn,
                                isSpotifyActive,
                                spotifyRecency,
                                sortOption,
                                savedOnlineArtists,
                                sourceSavedCollections,
                                sortedArtists,
                                pinnedArtists
                            ) {
                                val list = mutableListOf<UnifiedLibraryEntry>()
                                val seenKeys = HashSet<String>()
                                if (onlineModeEnabled) {
                                    val normId = { id: String? ->
                                        com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(id) ?: id?.trim().orEmpty()
                                    }
                                    val base = if (isActiveOnlineSignedIn) savedOnlineArtists else emptyList()
                                    val combined = buildList {
                                        addAll(base)
                                        val seen = base.mapNotNull { normId(it.browseId).takeIf { s -> s.isNotBlank() } }.toHashSet()
                                        val seenNames = base.map { com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(it.title) }.toHashSet()
                                        sourceSavedCollections
                                            .filter { it.kind == OnlineCollectionKind.ARTIST }
                                            .forEach { saved ->
                                                val cid = normId(saved.browseId)
                                                val nameKey = com.rexmusic.app.domain.library.LibraryMetadataEngine.normalizeMatchKey(saved.title)
                                                val idMatch = cid.isNotBlank() && cid in seen
                                                val nameMatch = nameKey.isNotBlank() && nameKey in seenNames
                                                if (!idMatch && !nameMatch) {
                                                    if (cid.isNotBlank()) seen.add(cid)
                                                    if (nameKey.isNotBlank()) seenNames.add(nameKey)
                                                    val c = saved.toCatalogCard()
                                                    add(if (cid.isNotBlank() && c.browseId != cid) c.copy(browseId = cid) else c)
                                                }
                                            }
                                    }
                                    combined.forEach { card ->
                                        val k = libraryViewModel.artistPinKey(card.title)
                                        if (k.isNotBlank()) seenKeys.add(k)
                                        val artRec = if (isSpotifyActive) {
                                            maxOf(
                                                spotifyRecency.artistsMs[card.browseId.orEmpty()] ?: 0L,
                                                spotifyRecency.artistsMs[k] ?: 0L
                                            )
                                        } else 0L
                                        val pinAt = pinnedArtists[k]
                                        list.add(
                                            UnifiedLibraryEntry.OnlineArtistCardEntry(
                                                card = card,
                                                activityMs = artRec,
                                                isPinned = pinAt != null,
                                                pinnedAtMs = pinAt ?: 0L
                                            )
                                        )
                                    }
                                } else {
                                    sortedArtists.distinctBy { libraryViewModel.artistPinKey(it.artist) }.forEach { art ->
                                        val k = libraryViewModel.artistPinKey(art.artist)
                                        if (k.isBlank() || seenKeys.add(k)) {
                                            val pinAt = pinnedArtists[k]
                                            list.add(
                                                UnifiedLibraryEntry.ArtistEntry(
                                                    artist = art,
                                                    activityMs = 0L,
                                                    isPinned = pinAt != null,
                                                    pinnedAtMs = pinAt ?: 0L
                                                )
                                            )
                                        }
                                    }
                                }
                                val pinnedFirst = list.filter { it.isPinned }.sortedBy { it.pinnedAtMs }
                                val unpinnedSorted = when (sortOption) {
                                    LibrarySortOption.RECENTS, LibrarySortOption.RECENTLY_ADDED ->
                                        if (isSpotifyActive) list.filterNot { it.isPinned }.sortedByDescending { it.sortUpdatedMs }
                                        else list.filterNot { it.isPinned }
                                    LibrarySortOption.ALPHABETICAL, LibrarySortOption.CREATOR ->
                                        list.filterNot { it.isPinned }.sortedBy { it.sortTitle.lowercase() }
                                }
                                pinnedFirst + unpinnedSorted
                            }
                            if (isGridView) {
                                LazyVerticalGrid(
                                    columns = GridCells.Fixed(gridColumns),
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = listBottomPad),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(16.dp)
                                ) {
                                    if (unifiedArtistEntries.isEmpty()) {
                                        item(span = { GridItemSpan(gridColumns) }) {
                                            RexGlassCard {
                                                Text(
                                                    "No artists in your library yet. Pick a music folder or follow an artist on ${if (isSpotifyActive) "Spotify" else "YouTube Music"}.",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = RexColors.TextSecondary
                                                )
                                            }
                                        }
                                    }
                                    items(unifiedArtistEntries, key = { "u_art_g_${it.stableKey}" }) { entry ->
                                        UnifiedGridTile(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry ->
                                                        onlineMusicViewModel.openArtistDetail(
                                                            channelId = entry.card.browseId.orEmpty(),
                                                            fallbackArtworkUrl = entry.card.artworkUrl,
                                                            artistNameHint = entry.card.title
                                                        )
                                                    is UnifiedLibraryEntry.ArtistEntry ->
                                                        onlineMusicViewModel.openArtistByName(
                                                            rawArtist = entry.artist.artist,
                                                            fallbackArtworkUrl = entry.artist.artworkUri
                                                        )
                                                    else -> Unit
                                                }
                                            },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                playlistSheetTarget = when (entry) {
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry -> PlaylistSheetTarget.OnlineArtistTarget(entry.card)
                                                    is UnifiedLibraryEntry.ArtistEntry -> PlaylistSheetTarget.ArtistTarget(entry.artist)
                                                    else -> null
                                                }
                                            }
                                        )
                                    }
                                }
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    items(unifiedArtistEntries, key = { "u_art_l_${it.stableKey}" }) { entry ->
                                        UnifiedListRow(
                                            entry = entry,
                                            onClick = {
                                                when (entry) {
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry ->
                                                        onlineMusicViewModel.openArtistDetail(
                                                            channelId = entry.card.browseId.orEmpty(),
                                                            fallbackArtworkUrl = entry.card.artworkUrl,
                                                            artistNameHint = entry.card.title
                                                        )
                                                    is UnifiedLibraryEntry.ArtistEntry ->
                                                        onlineMusicViewModel.openArtistByName(
                                                            rawArtist = entry.artist.artist,
                                                            fallbackArtworkUrl = entry.artist.artworkUri
                                                        )
                                                    else -> Unit
                                                }
                                            },
                                            onLongClick = {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                playlistSheetTarget = when (entry) {
                                                    is UnifiedLibraryEntry.OnlineArtistCardEntry -> PlaylistSheetTarget.OnlineArtistTarget(entry.card)
                                                    is UnifiedLibraryEntry.ArtistEntry -> PlaylistSheetTarget.ArtistTarget(entry.artist)
                                                    else -> null
                                                }
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        LibraryTab.DOWNLOADED -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (downloadedTracks.isEmpty()) {
                                    item {
                                        RexGlassCard {
                                            Text(
                                                "No downloaded tracks in library yet. Paste any Spotify link in Downloads to acquire FLAC or MP3 audio with full metadata.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = RexColors.TextSecondary
                                            )
                                        }
                                    }
                                } else {
                                    item {
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Button(
                                                onClick = { playbackViewModel.playTracks(downloadedTracks, 0) },
                                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                                            ) {
                                                Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black)
                                                Spacer(Modifier.width(4.dp))
                                                Text("Play All (${downloadedTracks.size})", color = Color.Black)
                                            }
                                        }
                                    }
                                    itemsIndexed(downloadedTracks, key = { _, t -> "dl_${t.id}" }) { idx, track ->
                                        TrackRowItem(
                                            track = track,
                                            isCurrent = playbackState.currentTrack?.id == track.id,
                                            isPlaying = playbackState.isPlaying,
                                            onClick = { playbackViewModel.playTracks(downloadedTracks, idx) },
                                            onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                                            onPlayNext = { playbackViewModel.playNext(track) },
                                            onAddToQueue = { playbackViewModel.addToQueue(track) },
                                            onAddToPlaylist = { addToPlaylistTrack = track }
                                        )
                                    }
                                }
                            }
                        }

                        LibraryTab.SONGS -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (tracks.isEmpty()) {
                                    item { EmptyLibraryCard(onOpenFolders) }
                                } else {
                                    itemsIndexed(tracks, key = { _, t -> "song_${t.id}" }) { idx, track ->
                                        TrackRowItem(
                                            track = track,
                                            isCurrent = playbackState.currentTrack?.id == track.id,
                                            isPlaying = playbackState.isPlaying,
                                            onClick = { playbackViewModel.playTracks(tracks, idx) },
                                            onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                                            onPlayNext = { playbackViewModel.playNext(track) },
                                            onAddToQueue = { playbackViewModel.addToQueue(track) },
                                            onAddToPlaylist = { addToPlaylistTrack = track }
                                        )
                                    }
                                }
                            }
                        }

                        LibraryTab.FOLDERS -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                item {
                                    RexGlassCard(tint = libraryCardTint(env, env.accentColor, legacyAlpha = 0.16f, glassWeight = 0.20f), onClick = onOpenFolders) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(Icons.Rounded.FolderOpen, null, tint = env.accentColor)
                                            Spacer(Modifier.width(12.dp))
                                            Text("Manage SAF Music Folders", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                        }
                                    }
                                }
                                items(folders, key = { it.uri }) { folder ->
                                    RexGlassCard(
                                        contentPadding = PaddingValues(14.dp),
                                        onClick = { setDetailView(LibraryDetailView.FolderDetail(folder)) }
                                    ) {
                                        Column {
                                            Text(folder.displayName, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                            Text(
                                                "${folder.locationSummary} • ${folder.trackCount} songs",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = if (folder.hasValidPermission) RexColors.TextSecondary else RexColors.CrimsonRose
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        LibraryTab.GENRES -> {
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (selectedGenres.isNotEmpty()) {
                                    // Selected Genres strip with explicit 'X' cross beside each to deselect + Multi-Genre Sorting
                                    item(key = "selected_genres_header") {
                                        RexGlassCard(
                                            tint = libraryCardTint(env, env.accentColor, legacyAlpha = 0.14f, glassWeight = 0.20f),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                                        ) {
                                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Column(Modifier.weight(1f)) {
                                                        Text(
                                                            "Selected Genres (${selectedGenres.size})",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            color = RexColors.TextPrimary
                                                        )
                                                        Text(
                                                            "Tap × to remove a genre • Up Next stays synced across pages",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                    }
                                                    TextButton(onClick = { libraryViewModel.clearSelectedGenres() }) {
                                                        Text("Clear All", color = RexColors.CrimsonRose)
                                                    }
                                                }

                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    items(selectedGenres, key = { "sel_gen_$it" }) { selGenre ->
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            modifier = Modifier
                                                                .clip(RoundedCornerShape(50))
                                                                .background(RexColors.EmeraldGlow.copy(alpha = 0.22f))
                                                                .border(
                                                                    BorderStroke(1.dp, RexColors.EmeraldGlow.copy(alpha = 0.72f)),
                                                                    RoundedCornerShape(50)
                                                                )
                                                                .clickable { libraryViewModel.removeSelectedGenre(selGenre) }
                                                                .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                                                        ) {
                                                            Text(
                                                                text = selGenre,
                                                                style = MaterialTheme.typography.labelLarge,
                                                                color = RexColors.TextPrimary
                                                            )
                                                            Spacer(Modifier.width(6.dp))
                                                            Icon(
                                                                imageVector = Icons.Rounded.Close,
                                                                contentDescription = "Deselect $selGenre",
                                                                tint = RexColors.TextPrimary,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                        }
                                                    }
                                                }

                                                // Multi-Genre Sort Selector
                                                Text(
                                                    "Multi-Genre Sort Order",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = RexColors.TextSecondary
                                                )
                                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    items(GenreTrackSortMode.entries) { mode ->
                                                        val selected = genreSortMode == mode
                                                        FilterChip(
                                                            selected = selected,
                                                            onClick = { libraryViewModel.setGenreSortMode(mode) },
                                                            label = { Text(mode.label) },
                                                            shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                                                            colors = libraryFilterChipColors(env),
                                                            border = libraryFilterChipBorder(env, selected)
                                                        )
                                                    }
                                                }

                                                // Compact picker to add/toggle more genres into the sorted set
                                                if (genres.size > selectedGenres.size) {
                                                    Text(
                                                        "Add More Genres",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary
                                                    )
                                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        items(genres, key = { "add_gen_${it.genre}" }) { genre ->
                                                            val picked = selectedGenres.any { it.equals(genre.genre, ignoreCase = true) }
                                                            FilterChip(
                                                                selected = picked,
                                                                onClick = { libraryViewModel.toggleGenreSelection(genre.genre) },
                                                                leadingIcon = if (picked) {
                                                                    { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp)) }
                                                                } else null,
                                                                label = { Text("${genre.genre} (${genre.trackCount})") },
                                                                shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                                                                colors = libraryFilterChipColors(env),
                                                                border = libraryFilterChipBorder(env, picked)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    item(key = "selected_genres_actions") {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "${genreFilteredTracks.size} Songs",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Button(
                                                    onClick = {
                                                        if (genreFilteredTracks.isNotEmpty()) {
                                                            playbackViewModel.playTracks(genreFilteredTracks, 0)
                                                        }
                                                    },
                                                    enabled = genreFilteredTracks.isNotEmpty(),
                                                    colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                                                ) {
                                                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Play Sorted", color = Color.Black)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        if (genreFilteredTracks.isNotEmpty()) {
                                                            playbackViewModel.playTracks(genreFilteredTracks.shuffled(), 0)
                                                        }
                                                    },
                                                    enabled = genreFilteredTracks.isNotEmpty()
                                                ) {
                                                    Icon(Icons.Rounded.Shuffle, null, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Mix")
                                                }
                                            }
                                        }
                                    }

                                    if (genreFilteredTracks.isEmpty()) {
                                        item(key = "selected_genres_empty") {
                                            RexGlassCard {
                                                Text(
                                                    "No tracks matched the selected genre tags.",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = RexColors.TextSecondary
                                                )
                                            }
                                        }
                                    } else {
                                        itemsIndexed(genreFilteredTracks, key = { _, t -> "gen_tr_${t.id}" }) { idx, track ->
                                            TrackRowItem(
                                                track = track,
                                                isCurrent = playbackState.currentTrack?.id == track.id,
                                                isPlaying = playbackState.isPlaying,
                                                onClick = { playbackViewModel.playTracks(genreFilteredTracks, idx) },
                                                onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                                                onPlayNext = { playbackViewModel.playNext(track) },
                                                onAddToQueue = { playbackViewModel.addToQueue(track) },
                                                onAddToPlaylist = { addToPlaylistTrack = track }
                                            )
                                        }
                                    }
                                } else {
                                    item(key = "genres_hint") {
                                        Text(
                                            "Tap any genres to view songs and build a multi-genre sorted queue without interrupting playback.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = RexColors.TextSecondary
                                        )
                                    }
                                    items(genres, key = { it.genre }) { genre ->
                                        RexGlassCard(
                                            contentPadding = PaddingValues(14.dp),
                                            onClick = { libraryViewModel.toggleGenreSelection(genre.genre) }
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(genre.genre, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                Text("${genre.trackCount} songs", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        LibraryTab.FAVORITES -> {
                            val favEntries = remember(
                                favorites,
                                onlineModeEnabled,
                                isActiveOnlineSignedIn,
                                ytLikedCandidates,
                                likedPinned,
                                likedPinnedAt,
                                playlists,
                                albums,
                                visibleYtPlaylists,
                                pinnedYtPlaylists,
                                pinnedAlbums,
                                favoritePlaylistKeys,
                                favoriteAlbumKeys,
                                sourceSavedCollections
                            ) {
                                buildList {
                                    val onlineLikedCount = if (onlineModeEnabled && isActiveOnlineSignedIn) ytLikedCandidates.size else 0
                                    val onlineLikedDuration = if (onlineModeEnabled && isActiveOnlineSignedIn) ytLikedCandidates.sumOf { it.durationMs } else 0L
                                    add(
                                        UnifiedLibraryEntry.LikedSongsEntry(
                                            trackCount = favorites.size + onlineLikedCount,
                                            totalDurationMs = favorites.sumOf { it.durationMs } + onlineLikedDuration,
                                            isPinned = likedPinned,
                                            pinnedAtMs = likedPinnedAt
                                        )
                                    )
                                    playlists.filter { libraryViewModel.playlistFavKey(it.id) in favoritePlaylistKeys }
                                        .forEach { add(UnifiedLibraryEntry.PlaylistEntry(it, isFavorite = true)) }
                                    visibleYtPlaylists.filter {
                                        libraryViewModel.ytPlaylistFavKey(it.youtubePlaylistId) in favoritePlaylistKeys
                                    }.forEach { ytPl ->
                                        val cleanId = ytPl.youtubePlaylistId.trim().removePrefix("VL")
                                        val pinAt = pinnedYtPlaylists[cleanId]
                                        add(
                                            UnifiedLibraryEntry.YouTubePlaylistEntry(
                                                ytPlaylist = ytPl,
                                                isPinned = pinAt != null,
                                                pinnedAtMs = pinAt ?: 0L,
                                                isFavorite = true
                                            )
                                        )
                                    }
                                    sourceSavedCollections
                                        .filter { it.kind == OnlineCollectionKind.PLAYLIST && it.key in favoritePlaylistKeys }
                                        .forEach { saved ->
                                            val cleanId = (saved.playlistId ?: saved.browseId).trim().removePrefix("VL")
                                            val ytPl = YouTubePlaylist(
                                                youtubePlaylistId = cleanId,
                                                browseId = saved.browseId,
                                                title = saved.title,
                                                artworkUrl = saved.artworkUrl,
                                                totalTracks = 0,
                                                isLikedSongs = false,
                                                lastSyncedAtMs = saved.savedAtMs
                                            )
                                            val pinAt = pinnedYtPlaylists[cleanId]
                                            add(
                                                UnifiedLibraryEntry.YouTubePlaylistEntry(
                                                    ytPlaylist = ytPl,
                                                    isPinned = pinAt != null,
                                                    pinnedAtMs = pinAt ?: 0L,
                                                    isFavorite = true
                                                )
                                            )
                                        }
                                    albums.filter { libraryViewModel.albumPinKey(it) in favoriteAlbumKeys }
                                        .forEach { alb ->
                                            val k = libraryViewModel.albumPinKey(alb)
                                            val pinAt = pinnedAlbums[k]
                                            add(
                                                UnifiedLibraryEntry.AlbumEntry(
                                                    album = alb,
                                                    activityMs = 0L,
                                                    isPinned = pinAt != null,
                                                    pinnedAtMs = pinAt ?: 0L,
                                                    isFavorite = true
                                                )
                                            )
                                        }
                                    sourceSavedCollections
                                        .filter { it.kind == OnlineCollectionKind.ALBUM && it.key in favoriteAlbumKeys }
                                        .forEach { saved ->
                                            val pinAt = pinnedAlbums[saved.key]
                                            add(
                                                UnifiedLibraryEntry.OnlineAlbumCardEntry(
                                                    card = saved.toCatalogCard(),
                                                    isPinned = pinAt != null,
                                                    pinnedAtMs = pinAt ?: 0L,
                                                    isFavorite = true
                                                )
                                            )
                                        }
                                }.distinctBy { it.stableKey }
                            }
                            LazyColumn(
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = listBottomPad),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                item(key = "fav_hint") {
                                    RexGlassCard(tint = libraryCardTint(env, env.accentColor, legacyAlpha = 0.12f, glassWeight = 0.14f)) {
                                        Text(
                                            "Saved playlists, albums & liked songs appear here. Long-press any item to pin or manage Favorites.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = RexColors.TextSecondary
                                        )
                                    }
                                }
                                items(favEntries, key = { "fav_${it.stableKey}" }) { entry ->
                                    UnifiedListRow(
                                        entry = entry,
                                        onClick = {
                                            when (entry) {
                                                is UnifiedLibraryEntry.LikedSongsEntry -> setDetailView(LibraryDetailView.LikedSongs)
                                                is UnifiedLibraryEntry.PlaylistEntry -> setDetailView(LibraryDetailView.PlaylistDetail(entry.playlist))
                                                is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                    val cleanId = entry.ytPlaylist.youtubePlaylistId
                                                    onlineMusicViewModel.openPlaylistDetail(
                                                        browseId = cleanId,
                                                        fallbackArtworkUrl = entry.ytPlaylist.artworkUrl,
                                                        titleHint = entry.ytPlaylist.title
                                                    )
                                                }
                                                is UnifiedLibraryEntry.AlbumEntry -> setDetailView(LibraryDetailView.AlbumDetail(entry.album))
                                                is UnifiedLibraryEntry.OnlineAlbumCardEntry -> onlineMusicViewModel.openCatalogCard(entry.card)
                                                else -> Unit
                                            }
                                        },
                                        onLongClick = when (entry) {
                                            is UnifiedLibraryEntry.LikedSongsEntry -> {
                                                {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    playlistSheetTarget = PlaylistSheetTarget.LikedSongs
                                                }
                                            }
                                            is UnifiedLibraryEntry.PlaylistEntry -> {
                                                {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    playlistSheetTarget = PlaylistSheetTarget.CustomPlaylist(entry.playlist)
                                                }
                                            }
                                            is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                                                {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    playlistSheetTarget = PlaylistSheetTarget.YouTubePlaylistTarget(entry.ytPlaylist)
                                                }
                                            }
                                            is UnifiedLibraryEntry.AlbumEntry -> {
                                                {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    playlistSheetTarget = PlaylistSheetTarget.AlbumTarget(entry.album)
                                                }
                                            }
                                            is UnifiedLibraryEntry.OnlineAlbumCardEntry -> {
                                                {
                                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    playlistSheetTarget = PlaylistSheetTarget.OnlineAlbumTarget(entry.card)
                                                }
                                            }
                                            else -> null
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Crash-safe Liquid Glass Sort By Sheet (isOverlaySurface = false prevents cyclic overlayBackdrop crash inside NavHost!)
            BackHandler(enabled = showSortSheet) {
                showSortSheet = false
            }
            AnimatedVisibility(
                visible = showSortSheet,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(150))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.52f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showSortSheet = false }
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val sheetShape = remember { RoundedRectangle(28.dp) }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 520.dp)
                            .navigationBarsPadding()
                            .padding(start = 12.dp, end = 12.dp, bottom = if (isLandscape) 78.dp else 92.dp)
                            .animateEnterExit(
                                enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it },
                                exit = slideOutVertically(tween(170)) { it }
                            )
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .adaptiveLiquidGlass(
                                    shape = sheetShape,
                                    tint = Color(0xFF0E162A).copy(
                                        alpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) {
                                            RexLiquidGlassTokens.SHEET_TINT_QUALITY_ALPHA
                                        } else {
                                            RexLiquidGlassTokens.SHEET_TINT_PERFORMANCE_ALPHA
                                        }
                                    ),
                                    blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                                    refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                                    refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                                    elevatedShadow = true,
                                    isOverlaySurface = false
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                                .padding(horizontal = 20.dp, vertical = 16.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .size(width = 40.dp, height = 4.dp)
                                        .clip(CircleShape)
                                        .background(RexColors.TextSecondary.copy(alpha = 0.34f))
                                )
                                Text(
                                    "Sort by",
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = RexColors.TextPrimary,
                                    modifier = Modifier
                                        .align(Alignment.CenterHorizontally)
                                        .padding(vertical = 4.dp)
                                )
                                LibrarySortOption.entries.forEach { option ->
                                    val selected = sortOption == option
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .clickable {
                                                sortOption = option
                                                showSortSheet = false
                                            }
                                            .padding(horizontal = 6.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            option.label,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = if (selected) RexColors.EmeraldGlow else RexColors.TextPrimary
                                        )
                                        if (selected) {
                                            Icon(Icons.Rounded.Check, "Selected", tint = RexColors.EmeraldGlow)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Spotify-style Long-Press Playlist Edit / Pin / Unpin Sheet
            BackHandler(enabled = playlistSheetTarget != null) {
                playlistSheetTarget = null
            }
            AnimatedVisibility(
                visible = playlistSheetTarget != null,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(150))
            ) {
                val target = playlistSheetTarget
                if (target != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.54f))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { playlistSheetTarget = null }
                            ),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        val sheetShape = remember { RoundedRectangle(28.dp) }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 520.dp)
                                .navigationBarsPadding()
                                .padding(start = 12.dp, end = 12.dp, bottom = if (isLandscape) 78.dp else 92.dp)
                                .animateEnterExit(
                                    enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it },
                                    exit = slideOutVertically(tween(170)) { it }
                                )
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptiveLiquidGlass(
                                        shape = sheetShape,
                                        tint = Color(0xFF0E162A).copy(
                                            alpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) {
                                                RexLiquidGlassTokens.SHEET_TINT_QUALITY_ALPHA
                                            } else {
                                                RexLiquidGlassTokens.SHEET_TINT_PERFORMANCE_ALPHA
                                            }
                                        ),
                                        blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                                        refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                                        refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                                        elevatedShadow = true,
                                        isOverlaySurface = false
                                    )
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {}
                                    )
                                    .padding(horizontal = 20.dp, vertical = 16.dp)
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.CenterHorizontally)
                                            .size(width = 40.dp, height = 4.dp)
                                            .clip(CircleShape)
                                            .background(RexColors.TextSecondary.copy(alpha = 0.34f))
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    when (target) {
                                        is PlaylistSheetTarget.LikedSongs -> {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                LikedSongsCoverArt(size = 48.dp, cornerRadius = 10.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text("Liked Songs", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                    Text(
                                                        "${favorites.size} songs" + if (likedPinned) " • Pinned" else "",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (likedPinned) "Unpin playlist" else "Pin playlist",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setLikedSongsPinned(!likedPinned)
                                                playlistSheetTarget = null
                                            }
                                            if (favorites.isNotEmpty()) {
                                                PlaylistSheetActionRow(
                                                    icon = Icons.Rounded.PlayArrow,
                                                    label = "Play Liked Songs",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    playbackViewModel.playTracks(favorites, 0)
                                                    playlistSheetTarget = null
                                                }
                                                PlaylistSheetActionRow(
                                                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                                    label = "Add all to Queue",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    favorites.forEach { playbackViewModel.addToQueue(it) }
                                                    playlistSheetTarget = null
                                                }
                                            }
                                        }

                                        is PlaylistSheetTarget.DeviceFolders -> {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                DeviceFolderCollectionCoverArt(size = 48.dp, cornerRadius = 10.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text("Device Music (Folders)", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                    Text(
                                                        "${tracks.size} songs across ${folders.size} folder(s)" + if (deviceFolderPinned) " • Pinned" else "",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (deviceFolderPinned) "Unpin Device Folders" else "Pin Device Folders",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setDeviceFolderPinned(!deviceFolderPinned)
                                                playlistSheetTarget = null
                                            }
                                            if (tracks.isNotEmpty()) {
                                                PlaylistSheetActionRow(
                                                    icon = Icons.Rounded.PlayArrow,
                                                    label = "Play Device Folder Music",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    playbackViewModel.playTracks(tracks, 0)
                                                    playlistSheetTarget = null
                                                }
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.FolderOpen,
                                                label = "Manage SAF Music Folders",
                                                tint = RexColors.IceCyan
                                            ) {
                                                playlistSheetTarget = null
                                                onOpenFolders()
                                            }
                                        }

                                        is PlaylistSheetTarget.Downloaded -> {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                DownloadedCollectionCoverArt(size = 48.dp, cornerRadius = 10.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text("Downloaded Music", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                    Text(
                                                        "${downloadedTracks.size} songs" + if (downloadedPinned) " • Pinned" else "",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (downloadedPinned) "Unpin Downloaded Music" else "Pin Downloaded Music",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setDownloadedPinned(!downloadedPinned)
                                                playlistSheetTarget = null
                                            }
                                            if (downloadedTracks.isNotEmpty()) {
                                                PlaylistSheetActionRow(
                                                    icon = Icons.Rounded.PlayArrow,
                                                    label = "Play Downloaded Music",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    playbackViewModel.playTracks(downloadedTracks, 0)
                                                    playlistSheetTarget = null
                                                }
                                            }
                                        }

                                        is PlaylistSheetTarget.CustomPlaylist -> {
                                            val pl = playlists.firstOrNull { it.id == target.playlist.id } ?: target.playlist
                                            val isFav = libraryViewModel.playlistFavKey(pl.id) in favoritePlaylistKeys
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                RexArtwork(pl.artworkUri, pl.name, size = 48.dp, cornerRadius = 10.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text(pl.name, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        "${pl.trackCount} songs" +
                                                            (if (pl.isPinned) " • Pinned" else "") +
                                                            (if (isFav) " • Favorite" else ""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (pl.isPinned) "Unpin playlist" else "Pin playlist",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setPlaylistPinned(pl.id, !pl.isPinned)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                label = if (isFav) "Remove playlist from Favorites" else "Save playlist to Favorites",
                                                tint = RexColors.CrimsonRose
                                            ) {
                                                libraryViewModel.togglePlaylistFavorite(pl.id)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.Edit,
                                                label = "Rename playlist",
                                                tint = RexColors.IceCyan
                                            ) {
                                                newPlaylistName = pl.name
                                                renamingPlaylistTarget = pl
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PlayArrow,
                                                label = "Open & Play playlist",
                                                tint = RexColors.TextPrimary
                                            ) {
                                                playlistSheetTarget = null
                                                setDetailView(LibraryDetailView.PlaylistDetail(pl))
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.Delete,
                                                label = "Delete playlist",
                                                tint = RexColors.CrimsonRose
                                            ) {
                                                libraryViewModel.deletePlaylist(pl.id)
                                                playlistSheetTarget = null
                                            }
                                        }

                                        is PlaylistSheetTarget.AlbumTarget -> {
                                            val alb = target.album
                                            val albKey = libraryViewModel.albumPinKey(alb)
                                            val isPinned = pinnedAlbums[albKey] != null
                                            val isFav = albKey in favoriteAlbumKeys
                                            val albumTracks = com.rexmusic.app.domain.library.LibraryMetadataEngine.tracksForAlbum(
                                                tracks,
                                                alb.album,
                                                alb.artist
                                            )
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                RexArtwork(alb.artworkUri, alb.album, size = 48.dp, cornerRadius = 10.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text(alb.album, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        "Album • ${alb.artist} • ${alb.trackCount} tracks" +
                                                            (if (isPinned) " • Pinned" else "") +
                                                            (if (isFav) " • Favorite" else ""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (isPinned) "Unpin album" else "Pin album",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setAlbumPinned(alb, !isPinned)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                label = if (isFav) "Remove album from Favorites" else "Save album to Favorites",
                                                tint = RexColors.CrimsonRose
                                            ) {
                                                libraryViewModel.toggleAlbumFavorite(alb)
                                                playlistSheetTarget = null
                                            }
                                            if (albumTracks.isNotEmpty()) {
                                                PlaylistSheetActionRow(
                                                    icon = Icons.Rounded.PlayArrow,
                                                    label = "Play album",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    playbackViewModel.playTracks(albumTracks, 0)
                                                    playlistSheetTarget = null
                                                }
                                                PlaylistSheetActionRow(
                                                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                                    label = "Add album to Queue",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    albumTracks.forEach { playbackViewModel.addToQueue(it) }
                                                    playlistSheetTarget = null
                                                }
                                            }
                                        }

                                        is PlaylistSheetTarget.ArtistTarget -> {
                                            val art = target.artist
                                            val artKey = libraryViewModel.artistPinKey(art.artist)
                                            val isPinned = pinnedArtists[artKey] != null
                                            val isSubscribed = artKey in subscribedArtists
                                            val artistTracks = com.rexmusic.app.domain.library.LibraryMetadataEngine.tracksForArtist(tracks, art.artist)
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                RexArtwork(art.artworkUri, art.artist, size = 48.dp, cornerRadius = 24.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text(art.artist, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        "Artist • ${art.trackCount} tracks" +
                                                            (if (isSubscribed) (if (isSpotifyActive) " • Following" else " • Subscribed") else "") +
                                                            (if (isPinned) " • Pinned" else ""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (isPinned) "Unpin artist" else "Pin artist",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setArtistPinned(art.artist, !isPinned)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PersonAddAlt1,
                                                label = when {
                                                    isSpotifyActive && isSubscribed -> "Unfollow artist"
                                                    isSpotifyActive -> "Follow artist"
                                                    isSubscribed -> "Unsubscribe artist"
                                                    else -> "Subscribe to artist"
                                                },
                                                tint = RexColors.IceCyan
                                            ) {
                                                libraryViewModel.setOnlineArtistSubscribed(
                                                    channelId = "",
                                                    name = art.artist,
                                                    subtitle = "${art.trackCount} tracks",
                                                    artworkUrl = art.artworkUri,
                                                    subscribed = !isSubscribed
                                                )
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PlayArrow,
                                                label = "Open Artist Page",
                                                tint = RexColors.TextPrimary
                                            ) {
                                                playlistSheetTarget = null
                                                onlineMusicViewModel.openArtistByName(
                                                    rawArtist = art.artist,
                                                    fallbackArtworkUrl = art.artworkUri
                                                )
                                            }
                                            if (artistTracks.isNotEmpty()) {
                                                PlaylistSheetActionRow(
                                                    icon = Icons.Rounded.PlayArrow,
                                                    label = "Play artist tracks",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    playbackViewModel.playTracks(artistTracks, 0)
                                                    playlistSheetTarget = null
                                                }
                                                PlaylistSheetActionRow(
                                                    icon = Icons.AutoMirrored.Rounded.QueueMusic,
                                                    label = "Add artist to Queue",
                                                    tint = RexColors.TextPrimary
                                                ) {
                                                    artistTracks.forEach { playbackViewModel.addToQueue(it) }
                                                    playlistSheetTarget = null
                                                }
                                            }
                                        }

                                        is PlaylistSheetTarget.YouTubePlaylistTarget -> {
                                            val ytPl = target.ytPlaylist
                                            val cleanId = ytPl.youtubePlaylistId.trim().removePrefix("VL")
                                            val isPinned = pinnedYtPlaylists[cleanId] != null
                                            val isFav = libraryViewModel.ytPlaylistFavKey(cleanId) in favoritePlaylistKeys
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                RexArtwork(ytPl.artworkUrl, ytPl.title, size = 48.dp, cornerRadius = 10.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text(ytPl.title, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        (if (ytPl.youtubePlaylistId.startsWith("spotify:")) "Spotify Playlist" else "YT Music Playlist") +
                                                            (if (isPinned) " • Pinned" else "") +
                                                            (if (isFav) " • Favorite" else ""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (isPinned) "Unpin playlist" else "Pin playlist",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setYtPlaylistPinned(cleanId, !isPinned)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                label = if (isFav) "Remove playlist from Favorites" else "Save playlist to Favorites",
                                                tint = RexColors.CrimsonRose
                                            ) {
                                                libraryViewModel.toggleYtPlaylistFavorite(cleanId)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PlayArrow,
                                                label = "Open Playlist",
                                                tint = RexColors.TextPrimary
                                            ) {
                                                playlistSheetTarget = null
                                                onlineMusicViewModel.openPlaylistDetail(
                                                    browseId = ytPl.youtubePlaylistId,
                                                    fallbackArtworkUrl = ytPl.artworkUrl,
                                                    titleHint = ytPl.title
                                                )
                                            }
                                        }

                                        is PlaylistSheetTarget.OnlineAlbumTarget -> {
                                            val card = target.card
                                            val bid = card.browseId ?: card.title
                                            val albKey = if (bid.startsWith("spotify:album:")) "sp_alb_${bid.removePrefix("spotify:album:").trim()}" else "yt_alb_${bid.trim()}"
                                            val isPinned = pinnedAlbums[albKey] != null
                                            val isFav = albKey in favoriteAlbumKeys
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                RexArtwork(card.artworkUrl, card.title, size = 48.dp, cornerRadius = 10.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text(card.title, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        card.subtitle.ifBlank { "YT Music Album" } +
                                                            (if (isPinned) " • Pinned" else "") +
                                                            (if (isFav) " • Favorite" else ""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (isPinned) "Unpin album" else "Pin album",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setOnlineAlbumPinned(bid, card.title, card.subtitle, card.artworkUrl, !isPinned)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                                label = if (isFav) "Remove album from Favorites" else "Save album to Favorites",
                                                tint = RexColors.CrimsonRose
                                            ) {
                                                libraryViewModel.setOnlineAlbumFavorite(bid, card.title, card.subtitle, card.artworkUrl, !isFav)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PlayArrow,
                                                label = "Open Album",
                                                tint = RexColors.TextPrimary
                                            ) {
                                                playlistSheetTarget = null
                                                onlineMusicViewModel.openCatalogCard(card)
                                            }
                                        }

                                        is PlaylistSheetTarget.OnlineArtistTarget -> {
                                            val card = target.card
                                            val artKey = libraryViewModel.artistPinKey(card.title)
                                            val isPinned = pinnedArtists[artKey] != null
                                            val isSpArt = card.browseId.orEmpty().startsWith("spotify:") || isSpotifyActive
                                            val chId = if (isSpArt) {
                                                card.browseId.orEmpty()
                                            } else {
                                                com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(card.browseId)
                                                    ?: card.browseId.orEmpty()
                                            }
                                            val inAccount = isActiveOnlineSignedIn && savedOnlineArtists.any { sa ->
                                                if (isSpArt) {
                                                    (chId.isNotBlank() && sa.browseId == chId) || sa.title.equals(card.title, ignoreCase = true)
                                                } else {
                                                    val sId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(sa.browseId)
                                                        ?: sa.browseId.orEmpty()
                                                    (chId.isNotBlank() && sId == chId) || sa.title.equals(card.title, ignoreCase = true)
                                                }
                                            }
                                            val isSubscribed = (artKey in subscribedArtists) || inAccount
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                                RexArtwork(card.artworkUrl, card.title, size = 48.dp, cornerRadius = 24.dp)
                                                Column(Modifier.weight(1f)) {
                                                    Text(card.title, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    Text(
                                                        (if (isSpArt) "Spotify Artist" else "YouTube Music Artist") +
                                                            (if (isSubscribed) (if (isSpArt) " • Following" else " • Subscribed") else "") +
                                                            (if (isPinned) " • Pinned" else ""),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PersonAddAlt1,
                                                label = when {
                                                    isSpArt && isSubscribed -> "Unfollow Artist"
                                                    isSpArt -> "Follow Artist"
                                                    isSubscribed -> "Unsubscribe"
                                                    else -> "Subscribe to Artist"
                                                },
                                                tint = if (isSpArt) RexColors.EmeraldGlow else RexColors.IceCyan
                                            ) {
                                                onlineMusicViewModel.toggleOnlineArtistSubscribed(
                                                    com.rexmusic.app.domain.model.OnlineArtistDetail(
                                                        channelId = chId,
                                                        name = card.title,
                                                        subscribersText = card.subtitle,
                                                        artworkUrl = card.artworkUrl,
                                                        isSubscribed = isSubscribed
                                                    )
                                                )
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PushPin,
                                                label = if (isPinned) "Unpin artist" else "Pin artist",
                                                tint = RexColors.EmeraldGlow
                                            ) {
                                                libraryViewModel.setOnlineArtistPinned(chId, card.title, card.subtitle, card.artworkUrl, !isPinned)
                                                playlistSheetTarget = null
                                            }
                                            PlaylistSheetActionRow(
                                                icon = Icons.Rounded.PlayArrow,
                                                label = "Open Artist Page",
                                                tint = RexColors.TextPrimary
                                            ) {
                                                playlistSheetTarget = null
                                                onlineMusicViewModel.openCatalogCard(card)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renamingPlaylistTarget?.let { renameTarget ->
        AlertDialog(
            onDismissRequest = { renamingPlaylistTarget = null },
            title = { Text("Rename Playlist") },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("Playlist Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newPlaylistName.isNotBlank()) {
                        libraryViewModel.renamePlaylist(renameTarget.id, newPlaylistName)
                    }
                    renamingPlaylistTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingPlaylistTarget = null }) { Text("Cancel") }
            }
        )
    }

    if (showCreatePlaylistDialog) {
        AlertDialog(
            onDismissRequest = { showCreatePlaylistDialog = false },
            title = { Text("Create Playlist") },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("Playlist Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newPlaylistName.isNotBlank()) {
                        libraryViewModel.createPlaylist(newPlaylistName)
                    }
                    showCreatePlaylistDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePlaylistDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showDuplicatesDialog) {
        AlertDialog(
            onDismissRequest = { showDuplicatesDialog = false },
            title = { Text("Detected Duplicate Tracks (${duplicates.size})") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    duplicates.take(8).forEach { grp ->
                        val first = grp.tracks.firstOrNull()
                        if (first != null) {
                            Text(
                                "${first.title} — ${first.artist} (${grp.tracks.size} copies)",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDuplicatesDialog = false }) { Text("Close") }
            }
        )
    }

    addToPlaylistTrack?.let { targetTrack ->
        AlertDialog(
            onDismissRequest = { addToPlaylistTrack = null },
            title = { Text("Add to Playlist") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (playlists.isEmpty()) {
                        Text("Create a playlist first using the + button.")
                    } else {
                        playlists.forEach { pl ->
                            Text(
                                text = pl.name,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        libraryViewModel.addTrackToPlaylist(pl.id, targetTrack.id)
                                        addToPlaylistTrack = null
                                    }
                                    .padding(vertical = 8.dp),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { addToPlaylistTrack = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PlaylistSheetActionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(21.dp))
        Text(label, style = MaterialTheme.typography.titleMedium, color = tint)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnifiedGridTile(
    entry: UnifiedLibraryEntry,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .padding(horizontal = 2.dp, vertical = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val tileSize = maxWidth
            when (entry) {
                is UnifiedLibraryEntry.LikedSongsEntry -> {
                    LikedSongsCoverArt(size = tileSize, cornerRadius = 14.dp)
                }
                is UnifiedLibraryEntry.DeviceFolderEntry -> {
                    DeviceFolderCollectionCoverArt(size = tileSize, cornerRadius = 14.dp)
                }
                is UnifiedLibraryEntry.SpotifyFolderEntry -> {
                    SpotifyFolderCoverArt(size = tileSize, cornerRadius = 14.dp)
                }
                is UnifiedLibraryEntry.DownloadedEntry -> {
                    DownloadedCollectionCoverArt(size = tileSize, cornerRadius = 14.dp)
                }
                is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                    RexArtwork(
                        artworkUri = entry.ytPlaylist.artworkUrl,
                        title = entry.ytPlaylist.title,
                        size = tileSize,
                        cornerRadius = 14.dp
                    )
                }
                is UnifiedLibraryEntry.OnlineAlbumCardEntry -> {
                    RexArtwork(
                        artworkUri = entry.card.artworkUrl,
                        title = entry.card.title,
                        size = tileSize,
                        cornerRadius = 14.dp
                    )
                }
                is UnifiedLibraryEntry.OnlineArtistCardEntry -> {
                    RexArtwork(
                        artworkUri = entry.card.artworkUrl,
                        title = entry.card.title,
                        size = tileSize,
                        cornerRadius = tileSize / 2
                    )
                }
                is UnifiedLibraryEntry.PlaylistEntry -> {
                    RexArtwork(
                        artworkUri = entry.playlist.artworkUri,
                        title = entry.playlist.name,
                        size = tileSize,
                        cornerRadius = 14.dp
                    )
                }
                is UnifiedLibraryEntry.AlbumEntry -> {
                    RexArtwork(
                        artworkUri = entry.album.artworkUri,
                        title = entry.album.album,
                        size = tileSize,
                        cornerRadius = 14.dp
                    )
                }
                is UnifiedLibraryEntry.ArtistEntry -> {
                    RexArtwork(
                        artworkUri = entry.artist.artworkUri,
                        title = entry.artist.artist,
                        size = tileSize,
                        cornerRadius = tileSize / 2
                    )
                }
            }
        }

        val isArtist = entry is UnifiedLibraryEntry.ArtistEntry || entry is UnifiedLibraryEntry.OnlineArtistCardEntry
        Text(
            text = entry.sortTitle,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = RexColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = if (isArtist) TextAlign.Center else TextAlign.Start,
            modifier = Modifier.fillMaxWidth()
        )
        when (entry) {
            is UnifiedLibraryEntry.LikedSongsEntry -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "Playlist • ${entry.trackCount} songs",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.PlaylistEntry -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.playlist.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    if (entry.isFavorite) {
                        Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "Playlist • ${entry.playlist.trackCount} songs",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.DownloadedEntry -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "Playlist • ${entry.trackCount} songs",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.DeviceFolderEntry -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "Folder • ${entry.trackCount} songs",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.SpotifyFolderEntry -> {
                Text(
                    "Folder • ${entry.playlistCount} playlists",
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.EmeraldGlow,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            is UnifiedLibraryEntry.YouTubePlaylistEntry -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    if (entry.isFavorite) {
                        Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        if (entry.ytPlaylist.youtubePlaylistId.startsWith("spotify:")) {
                            if (entry.ytPlaylist.totalTracks > 0) "Spotify • ${entry.ytPlaylist.totalTracks} tracks" else "Spotify Playlist"
                        } else {
                            if (entry.ytPlaylist.totalTracks > 0) "YT Music • ${entry.ytPlaylist.totalTracks} tracks" else "YT Music Playlist"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.ytPlaylist.youtubePlaylistId.startsWith("spotify:")) RexColors.EmeraldGlow else RexColors.IceCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.OnlineAlbumCardEntry -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    if (entry.isFavorite) {
                        Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        entry.card.subtitle.ifBlank {
                            if (entry.card.browseId.orEmpty().startsWith("spotify:")) "Spotify Album" else "YT Album"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.OnlineArtistCardEntry -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        if (entry.card.browseId.orEmpty().startsWith("spotify:")) "Spotify Artist" else "YT Artist",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.AlbumEntry -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    if (entry.isFavorite) {
                        Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "Album • ${entry.album.artist}",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            is UnifiedLibraryEntry.ArtistEntry -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (entry.isPinned) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        "Artist",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun UnifiedListRow(
    entry: UnifiedLibraryEntry,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    RexGlassCard(
        contentPadding = PaddingValues(12.dp),
        onClick = onClick,
        onLongClick = onLongClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (entry) {
                is UnifiedLibraryEntry.LikedSongsEntry -> LikedSongsCoverArt(size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.DeviceFolderEntry -> DeviceFolderCollectionCoverArt(size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.SpotifyFolderEntry -> SpotifyFolderCoverArt(size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.DownloadedEntry -> DownloadedCollectionCoverArt(size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.YouTubePlaylistEntry -> RexArtwork(entry.ytPlaylist.artworkUrl, entry.ytPlaylist.title, size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.OnlineAlbumCardEntry -> RexArtwork(entry.card.artworkUrl, entry.card.title, size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.OnlineArtistCardEntry -> RexArtwork(entry.card.artworkUrl, entry.card.title, size = 56.dp, cornerRadius = 28.dp)
                is UnifiedLibraryEntry.PlaylistEntry -> RexArtwork(entry.playlist.artworkUri, entry.playlist.name, size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.AlbumEntry -> RexArtwork(entry.album.artworkUri, entry.album.album, size = 56.dp, cornerRadius = 12.dp)
                is UnifiedLibraryEntry.ArtistEntry -> RexArtwork(entry.artist.artworkUri, entry.artist.artist, size = 56.dp, cornerRadius = 28.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.sortTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = RexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                when (entry) {
                    is UnifiedLibraryEntry.LikedSongsEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text("Playlist • ${entry.trackCount} songs", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                    }
                    is UnifiedLibraryEntry.PlaylistEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.playlist.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        if (entry.isFavorite) {
                            Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            "Playlist • ${entry.playlist.trackCount} songs",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                    is UnifiedLibraryEntry.DownloadedEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text("Downloaded • ${entry.trackCount} songs", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                    }
                    is UnifiedLibraryEntry.DeviceFolderEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text("Folder Playlist • ${entry.trackCount} local songs", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                    }
                    is UnifiedLibraryEntry.SpotifyFolderEntry -> Text(
                        "Spotify Playlists • ${entry.playlistCount} playlists (${entry.trackCount} songs)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.EmeraldGlow
                    )
                    is UnifiedLibraryEntry.YouTubePlaylistEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        if (entry.isFavorite) {
                            Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            if (entry.ytPlaylist.youtubePlaylistId.startsWith("spotify:")) {
                                if (entry.ytPlaylist.totalTracks > 0) "Spotify • ${entry.ytPlaylist.totalTracks} tracks" else "Spotify Playlist"
                            } else {
                                if (entry.ytPlaylist.totalTracks > 0) "YouTube Music • ${entry.ytPlaylist.totalTracks} tracks" else "YouTube Music Playlist"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (entry.ytPlaylist.youtubePlaylistId.startsWith("spotify:")) RexColors.EmeraldGlow else RexColors.IceCyan
                        )
                    }
                    is UnifiedLibraryEntry.OnlineAlbumCardEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        if (entry.isFavorite) {
                            Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            entry.card.subtitle.ifBlank {
                                if (entry.card.browseId.orEmpty().startsWith("spotify:")) "Spotify Album" else "YT Music Album"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                    is UnifiedLibraryEntry.OnlineArtistCardEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            if (entry.card.browseId.orEmpty().startsWith("spotify:")) "Spotify Artist" else "YouTube Music Artist",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                    is UnifiedLibraryEntry.AlbumEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        if (entry.isFavorite) {
                            Icon(Icons.Rounded.Favorite, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            "Album • ${entry.album.artist} • ${entry.album.trackCount} tracks",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                    is UnifiedLibraryEntry.ArtistEntry -> Row(verticalAlignment = Alignment.CenterVertically) {
                        if (entry.isPinned) {
                            Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(4.dp))
                        }
                        Text(
                            "Artist • ${entry.artist.albumCount} albums • ${entry.artist.trackCount} tracks",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryDetailContainer(
    detailView: LibraryDetailView,
    favorites: List<Track>,
    tracks: List<Track>,
    artists: List<ArtistSummary>,
    playlists: List<Playlist>,
    ytCandidates: List<YouTubeTrackCandidate>,
    onlineModeEnabled: Boolean,
    isYtSignedIn: Boolean,
    isSpotifyActive: Boolean = false,
    spotifyFolderPlaylists: List<Playlist>,
    playbackState: com.rexmusic.app.domain.model.PlaybackUiState,
    libraryViewModel: LibraryViewModel,
    playbackViewModel: PlaybackViewModel,
    onlineMusicViewModel: OnlineMusicViewModel,
    listBottomPad: androidx.compose.ui.unit.Dp,
    isLandscape: Boolean,
    onBack: () -> Unit,
    onNavigateArtist: (ArtistSummary) -> Unit,
    onNavigateAlbum: (AlbumSummary) -> Unit,
    onOpenPlaylist: (Playlist) -> Unit,
    onAddToPlaylistRequest: (Track) -> Unit,
    onOpenFolders: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember { mutableStateOf("") }
    val activePlaylist = if (detailView is LibraryDetailView.PlaylistDetail) {
        playlists.firstOrNull { it.id == detailView.playlist.id } ?: detailView.playlist
    } else null

    val ytLikedCatalogTracks = remember(detailView, onlineModeEnabled, isYtSignedIn, isSpotifyActive, ytCandidates, tracks) {
        if (detailView is LibraryDetailView.LikedSongs && onlineModeEnabled && isYtSignedIn) {
            val byId = tracks.associateBy { it.id }
            val targetPlId = if (isSpotifyActive) "spotify_liked_songs" else "ytm_liked_songs"
            ytCandidates
                .filter { it.playlistId == targetPlId }
                .sortedBy { it.positionInPlaylist }
                .map { cand ->
                    val matchedLocal = cand.matchedLocalTrackId?.let { byId[it] }
                    OnlineCatalogTrack(
                        videoId = cand.videoId,
                        title = cand.title,
                        artist = cand.artist,
                        album = cand.album,
                        durationMs = cand.durationMs,
                        artworkUrl = cand.artworkUrl,
                        matchedLocalTrackId = matchedLocal?.id,
                        isLocalDownloaded = matchedLocal?.isDownloadedFile == true,
                        localFolderName = matchedLocal?.folderName
                    )
                }
        } else emptyList()
    }

    val ytPlaylistCatalogTracks = remember(detailView, ytCandidates, tracks) {
        if (detailView is LibraryDetailView.YouTubePlaylistDetail) {
            val byId = tracks.associateBy { it.id }
            ytCandidates
                .filter { it.playlistId == detailView.ytPlaylist.youtubePlaylistId }
                .sortedBy { it.positionInPlaylist }
                .map { cand ->
                    val matchedLocal = cand.matchedLocalTrackId?.let { byId[it] }
                    OnlineCatalogTrack(
                        videoId = cand.videoId,
                        title = cand.title,
                        artist = cand.artist,
                        album = cand.album,
                        durationMs = cand.durationMs,
                        artworkUrl = cand.artworkUrl,
                        matchedLocalTrackId = matchedLocal?.id,
                        isLocalDownloaded = matchedLocal?.isDownloadedFile == true,
                        localFolderName = matchedLocal?.folderName
                    )
                }
        } else emptyList()
    }

    val detailTracks by remember(detailView, favorites, tracks) {
        when (detailView) {
            is LibraryDetailView.LikedSongs -> flowOf(favorites)
            is LibraryDetailView.DeviceFolders -> flowOf(tracks)
            is LibraryDetailView.SpotifyFolderDetail -> flowOf(emptyList())
            is LibraryDetailView.YouTubePlaylistDetail -> flowOf(emptyList())
            is LibraryDetailView.PlaylistDetail -> libraryViewModel.observePlaylistTracks(detailView.playlist.id)
            is LibraryDetailView.AlbumDetail -> libraryViewModel.observeTracksForAlbum(
                detailView.album.album,
                detailView.album.artist
            )
            is LibraryDetailView.FolderDetail -> libraryViewModel.observeFolderTracks(detailView.folder.uri)
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    var selectedLikedVibe by rememberSaveable { mutableStateOf(TrackVibeTag.ALL) }
    val filteredYtLikedTracks = remember(ytLikedCatalogTracks, selectedLikedVibe) {
        if (selectedLikedVibe == TrackVibeTag.ALL) ytLikedCatalogTracks
        else ytLikedCatalogTracks.filter { TrackVibeClassifier.matchesTag(it, selectedLikedVibe) }
    }
    val filteredLocalLikedTracks = remember(detailTracks, detailView, selectedLikedVibe) {
        if (detailView !is LibraryDetailView.LikedSongs || selectedLikedVibe == TrackVibeTag.ALL) detailTracks
        else detailTracks.filter { TrackVibeClassifier.matchesTag(it, selectedLikedVibe) }
    }

    val combinedLikedPlayables = remember(filteredYtLikedTracks, filteredLocalLikedTracks, detailView, onlineModeEnabled) {
        if (detailView is LibraryDetailView.LikedSongs) {
            if (onlineModeEnabled) filteredYtLikedTracks.map { it.toPlayableStreamTrack() }
            else filteredLocalLikedTracks
        } else emptyList()
    }

    val pinnedAlbumsDetail by libraryViewModel.pinnedAlbums.collectAsStateWithLifecycle()
    val pinnedArtistsDetail by libraryViewModel.pinnedArtists.collectAsStateWithLifecycle()
    val pinnedYtPlaylistsDetail by libraryViewModel.pinnedYtPlaylists.collectAsStateWithLifecycle()
    val favAlbumKeysDetail by libraryViewModel.favoriteAlbumKeys.collectAsStateWithLifecycle()
    val favPlaylistKeysDetail by libraryViewModel.favoritePlaylistKeys.collectAsStateWithLifecycle()
    val likedVideoIdsDetail by onlineMusicViewModel.likedVideoIds.collectAsStateWithLifecycle()
    val detailListState = rememberLazyListState()
    if (isSpotifyActive) {
        when (detailView) {
            is LibraryDetailView.LikedSongs -> {
                PrefetchVisibleSpotifyTracksEffect(
                    tracks = ytLikedCatalogTracks,
                    listState = detailListState,
                    keyForIndex = { idx, t -> "yt_liked_${t.videoId}_$idx" },
                    scopeKey = "lib_spotify_liked",
                    onPrefetch = { visible, scope -> onlineMusicViewModel.prefetchVisibleSpotifyTracks(visible, scope) }
                )
            }
            is LibraryDetailView.YouTubePlaylistDetail -> {
                PrefetchVisibleSpotifyTracksEffect(
                    tracks = ytPlaylistCatalogTracks,
                    listState = detailListState,
                    keyForIndex = { idx, t -> "ytd_${t.videoId}_$idx" },
                    scopeKey = "lib_spotify_pl_${detailView.ytPlaylist.youtubePlaylistId}",
                    onPrefetch = { visible, scope -> onlineMusicViewModel.prefetchVisibleSpotifyTracks(visible, scope) }
                )
            }
            else -> Unit
        }
    }

    LazyColumn(
        state = detailListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = listBottomPad),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
                    }
                    Text(
                        text = when (detailView) {
                            is LibraryDetailView.LikedSongs -> "Liked Songs"
                            is LibraryDetailView.DeviceFolders -> "Device Music (Folders)"
                            is LibraryDetailView.SpotifyFolderDetail -> "Spotify Playlists"
                            is LibraryDetailView.YouTubePlaylistDetail -> detailView.ytPlaylist.title
                            is LibraryDetailView.PlaylistDetail -> activePlaylist?.name ?: detailView.playlist.name
                            is LibraryDetailView.AlbumDetail -> detailView.album.album
                            is LibraryDetailView.FolderDetail -> detailView.folder.displayName
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = RexColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (detailView is LibraryDetailView.DeviceFolders) {
                    IconButton(onClick = onOpenFolders) {
                        Icon(Icons.Rounded.FolderOpen, "Manage Folders", tint = env.accentColor)
                    }
                } else if (detailView is LibraryDetailView.PlaylistDetail && activePlaylist != null) {
                    val isFav = libraryViewModel.playlistFavKey(activePlaylist.id) in favPlaylistKeysDetail
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { libraryViewModel.togglePlaylistFavorite(activePlaylist.id) }) {
                            Icon(
                                if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                if (isFav) "Remove Favorite" else "Save Favorite",
                                tint = if (isFav) RexColors.CrimsonRose else RexColors.TextSecondary
                            )
                        }
                        IconButton(onClick = {
                            libraryViewModel.setPlaylistPinned(activePlaylist.id, !activePlaylist.isPinned)
                        }) {
                            Icon(
                                Icons.Rounded.PushPin,
                                if (activePlaylist.isPinned) "Unpin Playlist" else "Pin Playlist",
                                tint = if (activePlaylist.isPinned) RexColors.EmeraldGlow else RexColors.TextSecondary
                            )
                        }
                        IconButton(onClick = {
                            renameInput = activePlaylist.name
                            showRenameDialog = true
                        }) {
                            Icon(Icons.Rounded.Edit, "Rename Playlist", tint = RexColors.TextSecondary)
                        }
                        IconButton(onClick = {
                            libraryViewModel.deletePlaylist(activePlaylist.id)
                            onBack()
                        }) {
                            Icon(Icons.Rounded.Delete, "Delete Playlist", tint = RexColors.CrimsonRose)
                        }
                    }
                } else if (detailView is LibraryDetailView.YouTubePlaylistDetail) {
                    val cleanId = detailView.ytPlaylist.youtubePlaylistId.trim().removePrefix("VL")
                    val isPinned = pinnedYtPlaylistsDetail[cleanId] != null
                    val isFav = libraryViewModel.ytPlaylistFavKey(cleanId) in favPlaylistKeysDetail
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { libraryViewModel.toggleYtPlaylistFavorite(cleanId) }) {
                            Icon(
                                if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                if (isFav) "Remove Favorite" else "Save Favorite",
                                tint = if (isFav) RexColors.CrimsonRose else RexColors.TextSecondary
                            )
                        }
                        IconButton(onClick = { libraryViewModel.setYtPlaylistPinned(cleanId, !isPinned) }) {
                            Icon(
                                Icons.Rounded.PushPin,
                                if (isPinned) "Unpin Playlist" else "Pin Playlist",
                                tint = if (isPinned) RexColors.EmeraldGlow else RexColors.TextSecondary
                            )
                        }
                    }
                } else if (detailView is LibraryDetailView.AlbumDetail) {
                    val albKey = libraryViewModel.albumPinKey(detailView.album)
                    val isPinned = pinnedAlbumsDetail[albKey] != null
                    val isFav = albKey in favAlbumKeysDetail
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { libraryViewModel.toggleAlbumFavorite(detailView.album) }) {
                            Icon(
                                if (isFav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                if (isFav) "Remove Favorite" else "Save Favorite",
                                tint = if (isFav) RexColors.CrimsonRose else RexColors.TextSecondary
                            )
                        }
                        IconButton(onClick = { libraryViewModel.setAlbumPinned(detailView.album, !isPinned) }) {
                            Icon(
                                Icons.Rounded.PushPin,
                                if (isPinned) "Unpin Album" else "Pin Album",
                                tint = if (isPinned) RexColors.EmeraldGlow else RexColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }

        // Hero Banner (compact adaptive side-by-side row in Landscape)
        item {
            RexGlassCard(
                tint = when (detailView) {
                    is LibraryDetailView.LikedSongs -> libraryCardTint(env, Color(0xFF5D46F6), legacyAlpha = 0.24f, glassWeight = 0.26f)
                    else -> libraryCardTint(env, env.accentColor, legacyAlpha = 0.16f, glassWeight = 0.20f)
                }
            ) {
                val heroArtSize = if (isLandscape) 66.dp else 86.dp
                Column(verticalArrangement = Arrangement.spacedBy(if (isLandscape) 8.dp else 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when (detailView) {
                            is LibraryDetailView.LikedSongs -> LikedSongsCoverArt(size = heroArtSize, cornerRadius = 16.dp)
                            is LibraryDetailView.DeviceFolders -> DeviceFolderCollectionCoverArt(size = heroArtSize, cornerRadius = 16.dp)
                            is LibraryDetailView.SpotifyFolderDetail -> SpotifyFolderCoverArt(size = heroArtSize, cornerRadius = 16.dp)
                            is LibraryDetailView.YouTubePlaylistDetail -> RexArtwork(
                                detailView.ytPlaylist.artworkUrl,
                                detailView.ytPlaylist.title,
                                size = heroArtSize,
                                cornerRadius = 16.dp
                            )
                            is LibraryDetailView.PlaylistDetail -> {
                                val topArt = activePlaylist?.artworkUri
                                    ?: detailTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri
                                RexArtwork(topArt, activePlaylist?.name ?: detailView.playlist.name, size = heroArtSize, cornerRadius = 16.dp)
                            }
                            is LibraryDetailView.AlbumDetail -> RexArtwork(
                                detailView.album.artworkUri,
                                detailView.album.album,
                                size = heroArtSize,
                                cornerRadius = 16.dp
                            )
                            is LibraryDetailView.FolderDetail -> Box(
                                modifier = Modifier
                                    .size(heroArtSize)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(env.accentColor.copy(alpha = 0.20f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.FolderOpen, null, tint = env.accentColor, modifier = Modifier.size(34.dp))
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = when (detailView) {
                                    is LibraryDetailView.LikedSongs -> "Liked Songs"
                                    is LibraryDetailView.DeviceFolders -> "Device Music (Folders)"
                                    is LibraryDetailView.SpotifyFolderDetail -> "Spotify Playlists"
                                    is LibraryDetailView.YouTubePlaylistDetail -> detailView.ytPlaylist.title
                                    is LibraryDetailView.PlaylistDetail -> activePlaylist?.name ?: detailView.playlist.name
                                    is LibraryDetailView.AlbumDetail -> detailView.album.album
                                    is LibraryDetailView.FolderDetail -> detailView.folder.displayName
                                },
                                style = MaterialTheme.typography.titleLarge,
                                color = RexColors.TextPrimary
                            )
                            val metaLine = when (detailView) {
                                is LibraryDetailView.LikedSongs -> {
                                    if (onlineModeEnabled) {
                                        val count = ytLikedCatalogTracks.size
                                        val dur = ytLikedCatalogTracks.sumOf { it.durationMs }
                                        val src = if (isSpotifyActive) "Spotify" else "YouTube Music"
                                        "$count liked tracks • ${formatDurationMs(dur)} • $src"
                                    } else {
                                        val count = detailTracks.size
                                        val dur = detailTracks.sumOf { it.durationMs }
                                        "$count liked tracks • ${formatDurationMs(dur)} • Local"
                                    }
                                }
                                is LibraryDetailView.DeviceFolders -> "${detailTracks.size} local folder & downloaded tracks • Unified offline playback"
                                is LibraryDetailView.SpotifyFolderDetail -> "${spotifyFolderPlaylists.size} downloaded Spotify playlists • ${spotifyFolderPlaylists.sumOf { it.trackCount }} tracks"
                                is LibraryDetailView.YouTubePlaylistDetail -> "YouTube Music • ${ytPlaylistCatalogTracks.size} tracks"
                                is LibraryDetailView.PlaylistDetail -> "Playlist • ${detailTracks.size} tracks • ${formatDurationMs(detailTracks.sumOf { it.durationMs })}"
                                is LibraryDetailView.AlbumDetail -> buildString {
                                    append("Album • ${detailView.album.artist}")
                                    if (detailView.album.year > 0) append(" • ${detailView.album.year}")
                                }
                                is LibraryDetailView.FolderDetail -> "${detailTracks.size} songs in folder"
                            }
                            Text(metaLine, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                            if (detailView is LibraryDetailView.AlbumDetail) {
                                val matchingArt = artists.firstOrNull {
                                    it.artist.equals(detailView.album.artist, ignoreCase = true)
                                } ?: ArtistSummary(
                                    artist = detailView.album.artist,
                                    albumCount = 1,
                                    trackCount = detailTracks.size,
                                    artworkUri = detailView.album.artworkUri
                                )
                                Text(
                                    text = "View Artist & Collaborations →",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = env.accentColor,
                                    modifier = Modifier.clickable { onNavigateArtist(matchingArt) }
                                )
                            }
                        }
                        if (isLandscape && detailView !is LibraryDetailView.SpotifyFolderDetail) {
                            val hasPlayable = when (detailView) {
                                is LibraryDetailView.YouTubePlaylistDetail -> ytPlaylistCatalogTracks.isNotEmpty()
                                is LibraryDetailView.LikedSongs -> combinedLikedPlayables.isNotEmpty()
                                else -> detailTracks.isNotEmpty()
                            }
                            Spacer(Modifier.width(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        when (detailView) {
                                            is LibraryDetailView.YouTubePlaylistDetail ->
                                                onlineMusicViewModel.playCatalogTracks(ytPlaylistCatalogTracks, 0)
                                            is LibraryDetailView.LikedSongs ->
                                                if (combinedLikedPlayables.isNotEmpty()) playbackViewModel.playTracks(combinedLikedPlayables, 0)
                                            else -> if (detailTracks.isNotEmpty()) playbackViewModel.playTracks(detailTracks, 0)
                                        }
                                    },
                                    enabled = hasPlayable,
                                    colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play", color = Color.Black)
                                }
                                OutlinedButton(
                                    onClick = {
                                        when (detailView) {
                                            is LibraryDetailView.YouTubePlaylistDetail ->
                                                onlineMusicViewModel.playCatalogTracks(ytPlaylistCatalogTracks.shuffled(), 0)
                                            is LibraryDetailView.LikedSongs ->
                                                if (combinedLikedPlayables.isNotEmpty()) playbackViewModel.playTracks(combinedLikedPlayables.shuffled(), 0)
                                            else -> if (detailTracks.isNotEmpty()) playbackViewModel.playTracks(detailTracks.shuffled(), 0)
                                        }
                                    },
                                    enabled = hasPlayable
                                ) {
                                    Icon(Icons.Rounded.Shuffle, null)
                                }
                                if (detailView is LibraryDetailView.YouTubePlaylistDetail && ytPlaylistCatalogTracks.isNotEmpty()) {
                                    val allDownloaded = ytPlaylistCatalogTracks.all { it.isLocalDownloaded }
                                    OutlinedButton(
                                        onClick = {
                                            onlineMusicViewModel.downloadSyncedYouTubePlaylist(
                                                playlistId = detailView.ytPlaylist.youtubePlaylistId,
                                                playlistTitle = detailView.ytPlaylist.title,
                                                tracks = ytPlaylistCatalogTracks
                                            )
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (allDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                            contentDescription = "Download Playlist",
                                            tint = if (allDownloaded) RexColors.EmeraldGlow else RexColors.IceCyan
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            onlineMusicViewModel.sharePlaylistLink(
                                                title = detailView.ytPlaylist.title,
                                                browseId = detailView.ytPlaylist.browseId
                                            )
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Share, contentDescription = "Share Playlist", tint = RexColors.TextPrimary)
                                    }
                                } else if (detailView is LibraryDetailView.PlaylistDetail) {
                                    val pl = activePlaylist ?: detailView.playlist
                                    IconButton(
                                        onClick = {
                                            val bid = pl.spotifyPlaylistId?.takeIf { it.isNotBlank() }?.let { "spotify:playlist:$it" }
                                            onlineMusicViewModel.sharePlaylistLink(title = pl.name, browseId = bid)
                                        }
                                    ) {
                                        Icon(Icons.Rounded.Share, contentDescription = "Share Playlist", tint = RexColors.TextPrimary)
                                    }
                                }
                            }
                        }
                    }

                    if (!isLandscape && detailView !is LibraryDetailView.SpotifyFolderDetail) {
                        val hasPlayable = when (detailView) {
                            is LibraryDetailView.YouTubePlaylistDetail -> ytPlaylistCatalogTracks.isNotEmpty()
                            is LibraryDetailView.LikedSongs -> combinedLikedPlayables.isNotEmpty()
                            else -> detailTracks.isNotEmpty()
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = {
                                        when (detailView) {
                                            is LibraryDetailView.YouTubePlaylistDetail ->
                                                onlineMusicViewModel.playCatalogTracks(ytPlaylistCatalogTracks, 0)
                                            is LibraryDetailView.LikedSongs ->
                                                if (combinedLikedPlayables.isNotEmpty()) playbackViewModel.playTracks(combinedLikedPlayables, 0)
                                            else -> if (detailTracks.isNotEmpty()) playbackViewModel.playTracks(detailTracks, 0)
                                        }
                                    },
                                    enabled = hasPlayable,
                                    colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Play All", color = Color.Black)
                                }
                                OutlinedButton(
                                    onClick = {
                                        when (detailView) {
                                            is LibraryDetailView.YouTubePlaylistDetail ->
                                                onlineMusicViewModel.playCatalogTracks(ytPlaylistCatalogTracks.shuffled(), 0)
                                            is LibraryDetailView.LikedSongs ->
                                                if (combinedLikedPlayables.isNotEmpty()) playbackViewModel.playTracks(combinedLikedPlayables.shuffled(), 0)
                                            else -> if (detailTracks.isNotEmpty()) playbackViewModel.playTracks(detailTracks.shuffled(), 0)
                                        }
                                    },
                                    enabled = hasPlayable,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.Shuffle, null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("Shuffle")
                                }
                            }
                            if (detailView is LibraryDetailView.YouTubePlaylistDetail && ytPlaylistCatalogTracks.isNotEmpty()) {
                                val allDownloaded = ytPlaylistCatalogTracks.all { it.isLocalDownloaded }
                                OutlinedButton(
                                    onClick = {
                                        onlineMusicViewModel.downloadSyncedYouTubePlaylist(
                                            playlistId = detailView.ytPlaylist.youtubePlaylistId,
                                            playlistTitle = detailView.ytPlaylist.title,
                                            tracks = ytPlaylistCatalogTracks
                                        )
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = if (allDownloaded) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                        contentDescription = null,
                                        tint = if (allDownloaded) RexColors.EmeraldGlow else RexColors.IceCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        if (allDownloaded) {
                                            "All ${ytPlaylistCatalogTracks.size} Songs Downloaded"
                                        } else {
                                            "Download Playlist (${ytPlaylistCatalogTracks.size})"
                                        }
                                    )
                                }
                            }
                            if (detailView is LibraryDetailView.YouTubePlaylistDetail || detailView is LibraryDetailView.PlaylistDetail) {
                                OutlinedButton(
                                    onClick = {
                                        when (detailView) {
                                            is LibraryDetailView.YouTubePlaylistDetail -> onlineMusicViewModel.sharePlaylistLink(
                                                title = detailView.ytPlaylist.title,
                                                browseId = detailView.ytPlaylist.browseId
                                            )
                                            is LibraryDetailView.PlaylistDetail -> {
                                                val pl = activePlaylist ?: detailView.playlist
                                                val bid = pl.spotifyPlaylistId?.takeIf { it.isNotBlank() }?.let { "spotify:playlist:$it" }
                                                onlineMusicViewModel.sharePlaylistLink(title = pl.name, browseId = bid)
                                            }
                                            else -> Unit
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Share Playlist")
                                }
                            }
                        }
                    }
                }
            }
        }

        if (detailView is LibraryDetailView.SpotifyFolderDetail) {
            if (spotifyFolderPlaylists.isEmpty()) {
                item {
                    RexGlassCard {
                        Text(
                            "No downloaded Spotify playlists found yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                }
            } else {
                items(spotifyFolderPlaylists, key = { "sp_folder_${it.id}" }) { spPl ->
                    UnifiedListRow(
                        entry = UnifiedLibraryEntry.PlaylistEntry(spPl),
                        onClick = { onOpenPlaylist(spPl) }
                    )
                }
            }
        } else if (detailView is LibraryDetailView.LikedSongs) {
            if (ytLikedCatalogTracks.isEmpty() && detailTracks.isEmpty()) {
                item {
                    RexGlassCard {
                        Text(
                            "Tap the heart icon on any song to save it to Liked Songs.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                }
            } else {
                if (ytLikedCatalogTracks.isNotEmpty() || (!onlineModeEnabled && detailTracks.isNotEmpty())) {
                    item(key = "yt_liked_vibe_chips") {
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(vertical = 2.dp)
                        ) {
                            items(TrackVibeTag.entries) { vibe ->
                                val selected = selectedLikedVibe == vibe
                                FilterChip(
                                    selected = selected,
                                    onClick = { selectedLikedVibe = vibe },
                                    label = { Text(vibe.label) },
                                    shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                                    colors = libraryFilterChipColors(env),
                                    border = libraryFilterChipBorder(env, selected)
                                )
                            }
                        }
                    }
                }
                if (ytLikedCatalogTracks.isNotEmpty()) {
                    item(key = "yt_liked_hdr") {
                        val countLabel = if (selectedLikedVibe == TrackVibeTag.ALL) {
                            "${ytLikedCatalogTracks.size}"
                        } else {
                            "${filteredYtLikedTracks.size} of ${ytLikedCatalogTracks.size}"
                        }
                        Text(
                            if (isSpotifyActive) {
                                "Spotify Liked Songs ($countLabel)"
                            } else {
                                "YouTube Music Liked Songs ($countLabel)"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isSpotifyActive) RexColors.EmeraldGlow else RexColors.IceCyan,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }
                    if (filteredYtLikedTracks.isEmpty()) {
                        item(key = "yt_liked_vibe_empty") {
                            RexGlassCard {
                                Text(
                                    "No liked songs tagged ${selectedLikedVibe.label} yet. Tap \"All Vibes\" to see everything.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = RexColors.TextSecondary
                                )
                            }
                        }
                    }
                    itemsIndexed(filteredYtLikedTracks, key = { idx, t -> "yt_liked_${t.videoId}_$idx" }) { idx, tr ->
                        OnlineCatalogTrackRow(
                            track = tr,
                            isCurrent = playbackState.currentTrack?.matchesCatalogVideoId(tr.videoId) == true,
                            onClick = {
                                if (combinedLikedPlayables.isNotEmpty()) {
                                    playbackViewModel.playTracks(combinedLikedPlayables, idx)
                                } else {
                                    onlineMusicViewModel.playCatalogTracks(filteredYtLikedTracks, idx)
                                }
                            },
                            onPlayNext = { onlineMusicViewModel.enqueueNext(tr) },
                            onAddToQueue = { onlineMusicViewModel.addToQueue(tr) },
                            onDownload = { onlineMusicViewModel.downloadCatalogTrack(tr) },
                            onOpenArtist = tr.artistBrowseId?.let { art ->
                                { onlineMusicViewModel.openArtistDetail(art, fallbackArtworkUrl = tr.artworkUrl, artistNameHint = tr.artist) }
                            } ?: { onlineMusicViewModel.openArtistByName(tr.artist, fallbackArtworkUrl = tr.artworkUrl) },
                            onOpenAlbum = tr.albumBrowseId?.let { alb -> { onlineMusicViewModel.openAlbumDetail(alb) } },
                            isLiked = true,
                            onToggleLike = { onlineMusicViewModel.toggleOnlineTrackFavorite(tr) }
                        )
                    }
                }
                if (!onlineModeEnabled && detailTracks.isNotEmpty()) {
                    if (ytLikedCatalogTracks.isNotEmpty() || selectedLikedVibe != TrackVibeTag.ALL) {
                        val localCountLabel = if (selectedLikedVibe == TrackVibeTag.ALL) {
                            "${detailTracks.size}"
                        } else {
                            "${filteredLocalLikedTracks.size} of ${detailTracks.size}"
                        }
                        item(key = "local_liked_hdr") {
                            Text(
                                "Local Liked Songs ($localCountLabel)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.TextPrimary,
                                modifier = Modifier.padding(top = 8.dp)
                            )
                        }
                    }
                    if (filteredLocalLikedTracks.isEmpty()) {
                        item(key = "local_liked_vibe_empty") {
                            RexGlassCard {
                                Text(
                                    "No local liked songs tagged ${selectedLikedVibe.label} yet. Tap \"All Vibes\" to see everything.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = RexColors.TextSecondary
                                )
                            }
                        }
                    }
                    itemsIndexed(filteredLocalLikedTracks, key = { idx, t -> "liked_local_${t.id}_$idx" }) { idx, track ->
                        TrackRowItem(
                            track = track,
                            isCurrent = playbackState.currentTrack?.id == track.id,
                            isPlaying = playbackState.isPlaying,
                            onClick = { playbackViewModel.playTracks(filteredLocalLikedTracks, idx) },
                            onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                            onPlayNext = { playbackViewModel.playNext(track) },
                            onAddToQueue = { playbackViewModel.addToQueue(track) },
                            onAddToPlaylist = if (playlists.isNotEmpty()) {
                                { onAddToPlaylistRequest(track) }
                            } else null
                        )
                    }
                }
            }
        } else if (detailView is LibraryDetailView.YouTubePlaylistDetail) {
            if (ytPlaylistCatalogTracks.isEmpty()) {
                item {
                    RexGlassCard {
                        Text(
                            "No tracks synced in this YouTube Music playlist yet.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                }
            } else {
                itemsIndexed(ytPlaylistCatalogTracks, key = { idx, t -> "ytd_${t.videoId}_$idx" }) { idx, tr ->
                    OnlineCatalogTrackRow(
                        track = tr,
                        isCurrent = playbackState.currentTrack?.matchesCatalogVideoId(tr.videoId) == true,
                        onClick = { onlineMusicViewModel.playCatalogTracks(ytPlaylistCatalogTracks, idx) },
                        onPlayNext = { onlineMusicViewModel.enqueueNext(tr) },
                        onAddToQueue = { onlineMusicViewModel.addToQueue(tr) },
                        onDownload = { onlineMusicViewModel.downloadCatalogTrack(tr) },
                        onOpenArtist = tr.artistBrowseId?.let { art ->
                            { onlineMusicViewModel.openArtistDetail(art, fallbackArtworkUrl = tr.artworkUrl, artistNameHint = tr.artist) }
                        } ?: { onlineMusicViewModel.openArtistByName(tr.artist, fallbackArtworkUrl = tr.artworkUrl) },
                        onOpenAlbum = tr.albumBrowseId?.let { alb -> { onlineMusicViewModel.openAlbumDetail(alb) } },
                        isLiked = tr.videoId in likedVideoIdsDetail,
                        onToggleLike = { onlineMusicViewModel.toggleOnlineTrackFavorite(tr) }
                    )
                }
            }
        } else if (detailTracks.isEmpty()) {
            item {
                RexGlassCard {
                    Text(
                        when (detailView) {
                            is LibraryDetailView.LikedSongs -> "Tap the heart icon on any song to save it to Liked Songs."
                            is LibraryDetailView.DeviceFolders -> "No local folder tracks yet. Tap the folder icon above to connect a music folder."
                            else -> "No songs available in this section yet."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary
                    )
                }
            }
        } else {
            itemsIndexed(detailTracks, key = { idx, t -> "det_${t.id}_$idx" }) { idx, track ->
                val badge = if (detailView is LibraryDetailView.AlbumDetail) {
                    if (track.trackNumber > 0) "${track.trackNumber}." else "${idx + 1}."
                } else null
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (badge != null) {
                        Text(
                            text = badge,
                            style = MaterialTheme.typography.labelLarge,
                            color = RexColors.TextSecondary,
                            modifier = Modifier.width(28.dp)
                        )
                    }
                    Box(Modifier.weight(1f)) {
                        TrackRowItem(
                            track = track,
                            isCurrent = playbackState.currentTrack?.id == track.id,
                            isPlaying = playbackState.isPlaying,
                            onClick = { playbackViewModel.playTracks(detailTracks, idx) },
                            onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                            onPlayNext = { playbackViewModel.playNext(track) },
                            onAddToQueue = { playbackViewModel.addToQueue(track) },
                            onAddToPlaylist = if (detailView !is LibraryDetailView.PlaylistDetail && playlists.isNotEmpty()) {
                                { onAddToPlaylistRequest(track) }
                            } else null,
                            onRemoveFromPlaylist = activePlaylist?.let { pl ->
                                { libraryViewModel.removeTrackFromPlaylist(pl.id, track.id) }
                            }
                        )
                    }
                }
            }
        }
    }

    if (showRenameDialog && activePlaylist != null) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            title = { Text("Rename Playlist") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text("Playlist Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (renameInput.isNotBlank()) {
                        libraryViewModel.renamePlaylist(activePlaylist.id, renameInput)
                    }
                    showRenameDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun SpotifyFolderCoverArt(
    modifier: Modifier = Modifier,
    size: androidx.compose.ui.unit.Dp = 64.dp,
    cornerRadius: androidx.compose.ui.unit.Dp = 14.dp
) {
    val spotifyFolderBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF0A4F2B),
            Color(0xFF1DB954),
            Color(0xFF116D38)
        )
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(spotifyFolderBrush),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.FolderSpecial,
            contentDescription = "Spotify Playlists",
            tint = Color.White,
            modifier = Modifier.fillMaxSize(0.46f)
        )
    }
}

@Composable
private fun EmptyLibraryCard(onOpenFolders: () -> Unit) {
    RexGlassCard(shape = RoundedCornerShape(20.dp), onClick = onOpenFolders) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("No Music Indexed Yet", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
            Text("Tap here to pick your music folder via Storage Access Framework.", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
        }
    }
}
