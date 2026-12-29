package com.rexmusic.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.HowToReg
import androidx.compose.material.icons.rounded.PersonAddAlt1
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kyant.shapes.Capsule
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.AlbumSummary
import com.rexmusic.app.domain.model.OnlineArtistDetail
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.ui.components.OnlineCatalogCardTile
import com.rexmusic.app.ui.components.OnlineCatalogTrackRow
import com.rexmusic.app.ui.components.PrefetchVisibleSpotifyTracksEffect
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.TrackRowItem
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel

/**
 * Cleanly separates the Artist experience by session mode:
 * - Online Session: Authentic YouTube Music App Artist Page (edge-to-edge hero, monthly audience
 *   & subscribers, Shuffle/Radio/Pin controls, Top Songs with See All, Albums, Singles & EPs,
 *   widescreen Videos, Live Performances, Featured On, Playlists, Fans Might Also Like, and About).
 * - Local Session: Clean offline-first Artist Library view showing on-device Albums & Collaborations.
 */
@Composable
fun OnlineArtistScreen(
    onlineMusicViewModel: OnlineMusicViewModel,
    playbackViewModel: PlaybackViewModel,
    onOpenLocalAlbum: (AlbumSummary) -> Unit = {},
    onBack: () -> Unit
) {
    val artist by onlineMusicViewModel.artistScreenState.collectAsStateWithLifecycle()
    val localArtistTracks by onlineMusicViewModel.artistLocalTracks.collectAsStateWithLifecycle()
    val localArtistAlbums by onlineMusicViewModel.artistLocalAlbums.collectAsStateWithLifecycle()
    val onlineModeEnabled by onlineMusicViewModel.onlineModeEnabled.collectAsStateWithLifecycle()
    val activeOnlineSource by onlineMusicViewModel.activeOnlineSource.collectAsStateWithLifecycle()
    val isLoading by onlineMusicViewModel.isLoadingArtist.collectAsStateWithLifecycle()
    val loadingHint by onlineMusicViewModel.artistLoadingHint.collectAsStateWithLifecycle()
    val errorMsg by onlineMusicViewModel.artistError.collectAsStateWithLifecycle()
    val allSongsExpanded by onlineMusicViewModel.artistAllSongsExpanded.collectAsStateWithLifecycle()
    val allSongsList by onlineMusicViewModel.artistAllSongsList.collectAsStateWithLifecycle()
    val isLoadingAllSongs by onlineMusicViewModel.isLoadingAllArtistSongs.collectAsStateWithLifecycle()
    val canPopHistory by onlineMusicViewModel.canPopArtistHistory.collectAsStateWithLifecycle()
    val likedVideoIds by onlineMusicViewModel.likedVideoIds.collectAsStateWithLifecycle()
    val pinnedArtists by onlineMusicViewModel.pinnedArtists.collectAsStateWithLifecycle()
    val subscribedArtists by onlineMusicViewModel.subscribedArtists.collectAsStateWithLifecycle()
    val savedOnlineArtists by onlineMusicViewModel.savedArtists.collectAsStateWithLifecycle()
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val env = LocalRexGlassEnv.current
    val context = LocalContext.current
    val cfg = LocalConfiguration.current
    val isLandscape = cfg.screenWidthDp > cfg.screenHeightDp && cfg.screenWidthDp >= 560

    val handleBack: () -> Unit = {
        if (!onlineMusicViewModel.popArtistHistory()) {
            onBack()
        }
    }

    BackHandler(enabled = canPopHistory) {
        onlineMusicViewModel.popArtistHistory()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val currentArtist = artist
        when {
            isLoading && currentArtist == null -> {
                YouTubeMusicArtistLoadingView(
                    hintName = loadingHint?.first ?: "Artist",
                    hintArtwork = loadingHint?.second,
                    isSpotifyMode = onlineModeEnabled && activeOnlineSource == "SPOTIFY",
                    isLandscape = isLandscape,
                    context = context,
                    accentColor = env.accentColor
                )
            }

            currentArtist == null -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    RexGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = errorMsg ?: "Artist information unavailable",
                                style = MaterialTheme.typography.titleMedium,
                                color = RexColors.TextPrimary,
                                textAlign = TextAlign.Center
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(
                                    onClick = { onlineMusicViewModel.retryLastArtistLoad() },
                                    colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                    shape = Capsule()
                                ) {
                                    Icon(Icons.Rounded.Refresh, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Retry", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(onClick = handleBack, shape = Capsule()) {
                                    Text("Go Back")
                                }
                            }
                        }
                    }
                }
            }

            onlineModeEnabled || currentArtist.topSongs.isNotEmpty() || currentArtist.albums.isNotEmpty() || currentArtist.singles.isNotEmpty() -> {
                val subKey = onlineMusicViewModel.onlineArtistSubKey(currentArtist.channelId, currentArtist.name)
                val isSpArtist = currentArtist.channelId.startsWith("spotify:artist:") ||
                    (onlineModeEnabled && activeOnlineSource == "SPOTIFY")
                val inAccountList = savedOnlineArtists.any { card ->
                    if (isSpArtist) {
                        (currentArtist.channelId.isNotBlank() && card.browseId == currentArtist.channelId) ||
                            card.title.equals(currentArtist.name, ignoreCase = true)
                    } else {
                        val cid = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(card.browseId)
                            ?: card.browseId.orEmpty()
                        val canonicalId = com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser.canonicalArtistBrowseId(currentArtist.channelId)
                            ?: currentArtist.channelId.trim()
                        (canonicalId.isNotBlank() && cid == canonicalId) ||
                            card.title.equals(currentArtist.name, ignoreCase = true)
                    }
                }
                val isArtistSubscribed = (subKey in subscribedArtists) || currentArtist.isSubscribed || inAccountList
                YouTubeMusicArtistPageContent(
                    artist = currentArtist,
                    localTracks = localArtistTracks,
                    isLoadingRefresh = isLoading,
                    allSongsExpanded = allSongsExpanded,
                    allSongsList = allSongsList,
                    isLoadingAllSongs = isLoadingAllSongs,
                    currentTrack = playbackState.currentTrack,
                    likedVideoIds = likedVideoIds,
                    isPinned = pinnedArtists.containsKey(
                        onlineMusicViewModel.onlineArtistPinKey(currentArtist.channelId, currentArtist.name)
                    ),
                    isSubscribed = isArtistSubscribed,
                    isSpotifyMode = onlineModeEnabled && activeOnlineSource == "SPOTIFY",
                    isLandscape = isLandscape,
                    onPlayTracks = { tracks, idx ->
                        onlineMusicViewModel.playCatalogTracks(tracks, idx)
                    },
                    onShuffleArtist = { tracks ->
                        if (tracks.isNotEmpty()) {
                            onlineMusicViewModel.playCatalogTracks(tracks.shuffled(), 0)
                        }
                    },
                    onStartRadio = { onlineMusicViewModel.startArtistRadio(currentArtist) },
                    onTogglePin = { onlineMusicViewModel.toggleOnlineArtistPinned(currentArtist) },
                    onToggleSubscribe = { onlineMusicViewModel.toggleOnlineArtistSubscribed(currentArtist) },
                    onToggleExpandAllSongs = { onlineMusicViewModel.toggleExpandArtistTopSongs(currentArtist) },
                    onPlayNext = { onlineMusicViewModel.playNextUnifiedTrack(it) },
                    onAddToQueue = { onlineMusicViewModel.addToQueueUnifiedTrack(it) },
                    onDownloadTrack = { onlineMusicViewModel.downloadCatalogTrack(it) },
                    onToggleLikeTrack = { onlineMusicViewModel.toggleOnlineTrackFavorite(it) },
                    onOpenAlbum = { browseId -> onlineMusicViewModel.openAlbumDetail(browseId) },
                    onOpenCard = { card -> onlineMusicViewModel.openCatalogCard(card) },
                    onOpenRelatedArtist = { card ->
                        val ch = card.browseId
                        if (!ch.isNullOrBlank()) {
                            onlineMusicViewModel.openArtistDetail(
                                channelId = ch,
                                fallbackArtworkUrl = card.artworkUrl,
                                pushHistory = true,
                                artistNameHint = card.title
                            )
                        } else {
                            onlineMusicViewModel.openArtistByName(
                                rawArtist = card.title,
                                fallbackArtworkUrl = card.artworkUrl,
                                pushHistory = true
                            )
                        }
                    },
                    onPrefetchSpotifyTracks = { visible, scope ->
                        onlineMusicViewModel.prefetchVisibleSpotifyTracks(visible, scope)
                    },
                    context = context
                )
            }

            else -> {
                val subKey = onlineMusicViewModel.onlineArtistSubKey(currentArtist.channelId, currentArtist.name)
                val isArtistSubscribed = (subKey in subscribedArtists) || currentArtist.isSubscribed
                LocalLibraryArtistContent(
                    artist = currentArtist,
                    localTracks = localArtistTracks,
                    localAlbums = localArtistAlbums,
                    currentTrack = playbackState.currentTrack,
                    isPlaying = playbackState.isPlaying,
                    isPinned = pinnedArtists.containsKey(
                        onlineMusicViewModel.onlineArtistPinKey(currentArtist.channelId, currentArtist.name)
                    ),
                    isSubscribed = isArtistSubscribed,
                    isSpotifyMode = onlineModeEnabled && activeOnlineSource == "SPOTIFY",
                    isLandscape = isLandscape,
                    onPlayLocal = { tracks, idx -> playbackViewModel.playTracks(tracks, idx) },
                    onShuffleLocal = { tracks -> if (tracks.isNotEmpty()) playbackViewModel.playTracks(tracks.shuffled(), 0) },
                    onTogglePin = { onlineMusicViewModel.toggleOnlineArtistPinned(currentArtist) },
                    onToggleSubscribe = { onlineMusicViewModel.toggleOnlineArtistSubscribed(currentArtist) },
                    onExploreOnline = { onlineMusicViewModel.exploreCurrentArtistOnline() },
                    onOpenLocalAlbum = onOpenLocalAlbum,
                    onPlayNext = { playbackViewModel.playNext(it) },
                    onAddToQueue = { playbackViewModel.addToQueue(it) },
                    context = context
                )
            }
        }

        // Floating top navigation overlay (Back + Pin quick action)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.48f))
                    .clickable(onClick = handleBack),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = Color.White
                )
            }

            artist?.let { loaded ->
                val pinKey = onlineMusicViewModel.onlineArtistPinKey(loaded.channelId, loaded.name)
                val pinned = pinnedArtists.containsKey(pinKey)
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(
                            if (pinned) RexColors.EmeraldGlow.copy(alpha = 0.90f)
                            else Color.Black.copy(alpha = 0.48f)
                        )
                        .clickable { onlineMusicViewModel.toggleOnlineArtistPinned(loaded) },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = if (pinned) "Unpin Artist" else "Pin Artist",
                        tint = if (pinned) Color.Black else Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun YouTubeMusicArtistLoadingView(
    hintName: String,
    hintArtwork: String?,
    isSpotifyMode: Boolean = false,
    isLandscape: Boolean,
    context: android.content.Context,
    accentColor: Color
) {
    Column(modifier = Modifier.fillMaxSize()) {
        val heroHeight = if (isLandscape) 210.dp else 320.dp
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heroHeight)
        ) {
            if (!hintArtwork.isNullOrBlank()) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(hintArtwork)
                        .crossfade(true)
                        .build(),
                    contentDescription = hintName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.linearGradient(
                                listOf(accentColor.copy(alpha = 0.42f), Color(0xFF060B16))
                            )
                        )
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.35f),
                                0.55f to Color.Transparent,
                                1.0f to Color(0xFF060B16)
                            )
                        )
                    )
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = hintName,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isSpotifyMode) "Loading Spotify artist..." else "Loading YouTube Music artist...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.72f)
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CircularProgressIndicator(color = RexColors.EmeraldGlow)
            Text(
                text = "Fetching Top Songs, Albums, Singles, Videos & Related Artists...",
                style = MaterialTheme.typography.bodySmall,
                color = RexColors.TextSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun YouTubeMusicArtistPageContent(
    artist: OnlineArtistDetail,
    localTracks: List<Track>,
    isLoadingRefresh: Boolean,
    allSongsExpanded: Boolean,
    allSongsList: List<OnlineCatalogTrack>,
    isLoadingAllSongs: Boolean,
    currentTrack: Track?,
    likedVideoIds: Set<String>,
    isPinned: Boolean,
    isSubscribed: Boolean,
    isSpotifyMode: Boolean = false,
    isLandscape: Boolean,
    onPlayTracks: (List<OnlineCatalogTrack>, Int) -> Unit,
    onShuffleArtist: (List<OnlineCatalogTrack>) -> Unit,
    onStartRadio: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onToggleExpandAllSongs: () -> Unit,
    onPlayNext: (OnlineCatalogTrack) -> Unit,
    onAddToQueue: (OnlineCatalogTrack) -> Unit,
    onDownloadTrack: (OnlineCatalogTrack) -> Unit,
    onToggleLikeTrack: (OnlineCatalogTrack) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenCard: (OnlineCatalogCard) -> Unit,
    onOpenRelatedArtist: (OnlineCatalogCard) -> Unit,
    onPrefetchSpotifyTracks: ((List<OnlineCatalogTrack>, String) -> Unit)? = null,
    context: android.content.Context
) {
    val env = LocalRexGlassEnv.current
    var bioExpanded by remember(artist.channelId, artist.name) { mutableStateOf(false) }

    val heroArtwork = artist.artworkUrl
        ?: artist.topSongs.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
        ?: artist.albums.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl

    // Enrich online catalog rows with subtle offline-availability badges only (never appending separate local library shelves)
    val localByVideoId = remember(localTracks) {
        localTracks.mapNotNull { t -> t.resolvedYoutubeVideoId?.let { it to t } }.toMap()
    }
    val rawTopSongs = remember(allSongsExpanded, allSongsList, artist.topSongs) {
        if (allSongsExpanded && allSongsList.isNotEmpty()) allSongsList else artist.topSongs
    }
    val decoratedTopSongs = remember(rawTopSongs, localByVideoId, heroArtwork) {
        rawTopSongs
            .distinctBy { it.videoId.ifBlank { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 1000L}" } }
            .map { tr ->
                val matched = localByVideoId[tr.videoId]
                tr.copy(
                    artworkUrl = tr.artworkUrl ?: matched?.artworkUri ?: heroArtwork,
                    matchedLocalTrackId = matched?.id ?: tr.matchedLocalTrackId,
                    isLocalDownloaded = matched?.isDownloadedFile == true || tr.isLocalDownloaded
                )
            }
    }
    val visibleTopSongs = remember(allSongsExpanded, decoratedTopSongs) {
        if (allSongsExpanded) decoratedTopSongs else decoratedTopSongs.take(5)
    }

    val currentVideoId = currentTrack?.resolvedYoutubeVideoId
    val statsLine = remember(artist.monthlyAudienceText, artist.subscribersText) {
        listOf(artist.monthlyAudienceText, artist.subscribersText)
            .filter { it.isNotBlank() }
            .distinct()
            .joinToString(" • ")
    }

    val artistListState = rememberLazyListState()
    PrefetchVisibleSpotifyTracksEffect(
        tracks = if (isSpotifyMode) visibleTopSongs else emptyList(),
        listState = artistListState,
        keyForIndex = { idx, tr -> "ytm_song_${tr.videoId}_$idx" },
        scopeKey = "artist_${artist.channelId}",
        onPrefetch = onPrefetchSpotifyTracks
    )

    LazyColumn(
        state = artistListState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = rexChromeBottomPadding())
    ) {
        // 1. Official YouTube Music Edge-to-Edge Immersive Hero
        item(key = "ytm_hero") {
            val heroHeight = if (isLandscape) 230.dp else 340.dp
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(heroHeight)
            ) {
                if (!heroArtwork.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(heroArtwork)
                            .crossfade(true)
                            .build(),
                        contentDescription = artist.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.linearGradient(
                                    listOf(env.accentColor.copy(alpha = 0.52f), Color(0xFF090F1D))
                                )
                            )
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.34f),
                                    0.42f to Color.Transparent,
                                    0.72f to Color(0xFF060B16).copy(alpha = 0.72f),
                                    1.0f to Color(0xFF060B16)
                                )
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (isLoadingRefresh) {
                        LinearProgressIndicator(
                            color = RexColors.EmeraldGlow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape)
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "ARTIST",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White.copy(alpha = 0.82f)
                        )
                    }
                    Text(
                        text = artist.name,
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (statsLine.isNotBlank()) {
                        Text(
                            text = statsLine,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.84f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // 2. YouTube Music App Signature Action Row: Shuffle (White Primary), Radio, Subscribe (Follow to Library)
        item(key = "ytm_actions") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { onShuffleArtist(decoratedTopSongs) },
                    enabled = decoratedTopSongs.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    shape = Capsule(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Shuffle, null, tint = Color.Black, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Shuffle", color = Color.Black, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onStartRadio,
                    enabled = decoratedTopSongs.isNotEmpty() || !artist.radioPlaylistId.isNullOrBlank() || !artist.songsPlaylistId.isNullOrBlank(),
                    shape = Capsule(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.Radio, null, tint = RexColors.TextPrimary, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("Radio", color = RexColors.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                OutlinedButton(
                    onClick = onToggleSubscribe,
                    shape = Capsule(),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (isSubscribed) RexColors.EmeraldGlow.copy(alpha = 0.18f) else Color.Transparent
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = if (isSubscribed) Icons.Rounded.HowToReg else Icons.Rounded.PersonAddAlt1,
                        contentDescription = when {
                            isSpotifyMode && isSubscribed -> "Following"
                            isSpotifyMode -> "Follow"
                            isSubscribed -> "Subscribed"
                            else -> "Subscribe"
                        },
                        tint = if (isSubscribed) RexColors.EmeraldGlow else RexColors.TextPrimary,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = when {
                            isSpotifyMode && isSubscribed -> "Following"
                            isSpotifyMode -> "Follow"
                            isSubscribed -> "Subscribed"
                            else -> "Subscribe"
                        },
                        color = if (isSubscribed) RexColors.EmeraldGlow else RexColors.TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }

        // 3. Top Songs Section
        if (visibleTopSongs.isNotEmpty()) {
            item(key = "ytm_top_songs_hdr") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Top songs",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = RexColors.TextPrimary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onPlayTracks(decoratedTopSongs, 0) }) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Play all", color = RexColors.EmeraldGlow, fontWeight = FontWeight.SemiBold)
                        }
                        if (decoratedTopSongs.size > 5 || !artist.songsPlaylistId.isNullOrBlank()) {
                            TextButton(onClick = onToggleExpandAllSongs) {
                                Text(
                                    text = if (allSongsExpanded) "Top 5" else "See all",
                                    color = RexColors.TextPrimary
                                )
                                Icon(
                                    imageVector = if (allSongsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = null,
                                    tint = RexColors.TextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (isLoadingAllSongs) {
                item(key = "ytm_all_songs_progress") {
                    LinearProgressIndicator(
                        color = RexColors.EmeraldGlow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                }
            }

            itemsIndexed(
                items = visibleTopSongs,
                key = { idx, tr -> "ytm_song_${tr.videoId}_$idx" }
            ) { idx, track ->
                val isPlayingThis = currentVideoId != null && currentVideoId == track.videoId
                val isLiked = track.videoId in likedVideoIds
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 1.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (isPlayingThis) RexColors.EmeraldGlow else RexColors.TextSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(26.dp)
                    )
                    OnlineCatalogTrackRow(
                        track = track,
                        isCurrent = isPlayingThis,
                        onClick = { onPlayTracks(decoratedTopSongs, idx) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onDownload = { onDownloadTrack(track) },
                        onOpenAlbum = track.albumBrowseId?.let { alb -> { onOpenAlbum(alb) } },
                        isLiked = isLiked,
                        onToggleLike = { onToggleLikeTrack(track) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 4. Albums
        if (artist.albums.isNotEmpty()) {
            item(key = "ytm_albums") {
                ArtistCardCarousel(
                    title = "Albums",
                    keyPrefix = "alb",
                    cards = artist.albums,
                    onClickCard = onOpenCard
                )
            }
        }

        // 5. Singles & EPs
        if (artist.singles.isNotEmpty()) {
            item(key = "ytm_singles") {
                ArtistCardCarousel(
                    title = "Singles & EPs",
                    keyPrefix = "sgl",
                    cards = artist.singles,
                    onClickCard = onOpenCard
                )
            }
        }

        // 6. Videos (16:9 YouTube Music Widescreen Carousel)
        if (artist.videos.isNotEmpty()) {
            item(key = "ytm_videos") {
                ArtistVideoCarousel(
                    videos = artist.videos,
                    onClickVideo = onOpenCard,
                    context = context
                )
            }
        }

        // 7. Live Performances
        if (artist.livePerformances.isNotEmpty()) {
            item(key = "ytm_live") {
                ArtistCardCarousel(
                    title = "Live performances",
                    keyPrefix = "live",
                    cards = artist.livePerformances,
                    onClickCard = onOpenCard
                )
            }
        }

        // 8. Featured On
        if (artist.featuredOn.isNotEmpty()) {
            item(key = "ytm_featured") {
                ArtistCardCarousel(
                    title = "Featured on",
                    keyPrefix = "feat",
                    cards = artist.featuredOn,
                    onClickCard = onOpenCard
                )
            }
        }

        // 9. Playlists by Artist
        if (artist.playlistsByArtist.isNotEmpty()) {
            item(key = "ytm_playlists") {
                ArtistCardCarousel(
                    title = "Playlists by ${artist.name}",
                    keyPrefix = "pl",
                    cards = artist.playlistsByArtist,
                    onClickCard = onOpenCard
                )
            }
        }

        // 10. Fans might also like
        if (artist.relatedArtists.isNotEmpty()) {
            item(key = "ytm_related") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Fans might also like",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = RexColors.TextPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        itemsIndexed(
                            items = artist.relatedArtists,
                            key = { idx, card -> "rel_${idx}_${card.browseId ?: card.title}" }
                        ) { _, card ->
                            OnlineCatalogCardTile(
                                card = card,
                                onClick = { onOpenRelatedArtist(card) }
                            )
                        }
                    }
                }
            }
        }

        // 11. About Artist (Expandable at bottom like YouTube Music app)
        if (artist.description.isNotBlank()) {
            item(key = "ytm_about") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "About",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = RexColors.TextPrimary
                    )
                    RexGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(14.dp),
                        onClick = { bioExpanded = !bioExpanded }
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = artist.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary,
                                maxLines = if (bioExpanded) Int.MAX_VALUE else 4,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (bioExpanded) "Show less" else "Read more",
                                style = MaterialTheme.typography.labelMedium,
                                color = RexColors.IceCyan,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistVideoCarousel(
    videos: List<OnlineCatalogCard>,
    onClickVideo: (OnlineCatalogCard) -> Unit,
    context: android.content.Context
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Videos",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = RexColors.TextPrimary,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(
                items = videos,
                key = { idx, card -> "ytm_vid_${idx}_${card.videoId ?: card.title}" }
            ) { _, card ->
                Column(
                    modifier = Modifier
                        .width(204.dp)
                        .clickable { onClickVideo(card) },
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(114.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF141B29))
                            .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
                    ) {
                        if (!card.artworkUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(card.artworkUrl)
                                    .crossfade(true)
                                    .build(),
                                contentDescription = card.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.62f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = "Play Video",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Text(
                        text = card.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = RexColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (card.subtitle.isNotBlank()) {
                        Text(
                            text = card.subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = RexColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistCardCarousel(
    title: String,
    keyPrefix: String,
    cards: List<OnlineCatalogCard>,
    onClickCard: (OnlineCatalogCard) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = RexColors.TextPrimary,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            itemsIndexed(
                items = cards,
                key = { idx, card -> "${keyPrefix}_${idx}_${card.browseId ?: card.videoId ?: card.title}" }
            ) { _, card ->
                OnlineCatalogCardTile(
                    card = card,
                    onClick = { onClickCard(card) }
                )
            }
        }
    }
}

@Composable
private fun LocalLibraryArtistContent(
    artist: OnlineArtistDetail,
    localTracks: List<Track>,
    localAlbums: List<AlbumSummary>,
    currentTrack: Track?,
    isPlaying: Boolean,
    isPinned: Boolean,
    isSubscribed: Boolean,
    isSpotifyMode: Boolean = false,
    isLandscape: Boolean,
    onPlayLocal: (List<Track>, Int) -> Unit,
    onShuffleLocal: (List<Track>) -> Unit,
    onTogglePin: () -> Unit,
    onToggleSubscribe: () -> Unit,
    onExploreOnline: () -> Unit,
    onOpenLocalAlbum: (AlbumSummary) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    context: android.content.Context
) {
    val env = LocalRexGlassEnv.current
    val heroArtwork = artist.artworkUrl
        ?: localTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 58.dp, bottom = rexChromeBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "loc_art_hdr") {
            RexGlassCard(tint = env.accentColor.copy(alpha = 0.16f)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RexArtwork(
                            artworkUri = heroArtwork,
                            title = artist.name,
                            size = if (isLandscape) 68.dp else 92.dp,
                            cornerRadius = 46.dp
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = artist.name,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = RexColors.TextPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Local Library • ${localTracks.size} songs • ${localAlbums.size} albums",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onPlayLocal(localTracks, 0) },
                            enabled = localTracks.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                            shape = Capsule(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Play All", color = Color.Black, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onShuffleLocal(localTracks) },
                            enabled = localTracks.isNotEmpty(),
                            shape = Capsule(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Shuffle, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Shuffle", maxLines = 1)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = onToggleSubscribe,
                            shape = Capsule(),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (isSubscribed) RexColors.EmeraldGlow.copy(alpha = 0.16f) else Color.Transparent
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = if (isSubscribed) Icons.Rounded.HowToReg else Icons.Rounded.PersonAddAlt1,
                                contentDescription = when {
                                    isSpotifyMode && isSubscribed -> "Following"
                                    isSpotifyMode -> "Follow"
                                    isSubscribed -> "Subscribed"
                                    else -> "Subscribe"
                                },
                                tint = if (isSubscribed) RexColors.EmeraldGlow else RexColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = when {
                                    isSpotifyMode && isSubscribed -> "Following"
                                    isSpotifyMode -> "Follow"
                                    isSubscribed -> "Subscribed"
                                    else -> "Subscribe"
                                },
                                color = if (isSubscribed) RexColors.EmeraldGlow else RexColors.TextPrimary,
                                maxLines = 1
                            )
                        }
                        OutlinedButton(onClick = onTogglePin, shape = Capsule()) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = if (isPinned) "Unpin" else "Pin",
                                tint = if (isPinned) RexColors.EmeraldGlow else RexColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(if (isPinned) "Pinned" else "Pin", color = if (isPinned) RexColors.EmeraldGlow else RexColors.TextPrimary, maxLines = 1)
                        }
                    }

                    OutlinedButton(onClick = onExploreOnline, shape = Capsule(), modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Refresh, null, tint = RexColors.IceCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            if (isSpotifyMode) "Load Spotify Artist Page" else "Load YouTube Music Artist Page",
                            color = if (isSpotifyMode) RexColors.EmeraldGlow else RexColors.IceCyan
                        )
                    }
                }
            }
        }

        if (localAlbums.isNotEmpty()) {
            item(key = "loc_art_albums") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Albums & Releases",
                        style = MaterialTheme.typography.titleLarge,
                        color = RexColors.TextPrimary
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(localAlbums, key = { idx, alb -> "la_${idx}_${alb.album}" }) { _, alb ->
                            RexGlassCard(
                                modifier = Modifier.width(142.dp),
                                contentPadding = PaddingValues(10.dp),
                                onClick = { onOpenLocalAlbum(alb) }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    RexArtwork(alb.artworkUri, alb.album, size = 122.dp, cornerRadius = 12.dp)
                                    Text(alb.album, style = MaterialTheme.typography.labelLarge, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${alb.trackCount} tracks", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (localTracks.isNotEmpty()) {
            item(key = "loc_art_songs_hdr") {
                Text(
                    text = "Songs & Collaborations (${localTracks.size})",
                    style = MaterialTheme.typography.titleLarge,
                    color = RexColors.TextPrimary
                )
            }
            itemsIndexed(localTracks, key = { _, tr -> "loc_tr_${tr.id}" }) { idx, tr ->
                TrackRowItem(
                    track = tr,
                    isCurrent = currentTrack?.id == tr.id,
                    isPlaying = isPlaying,
                    onClick = { onPlayLocal(localTracks, idx) },
                    onToggleFavorite = null,
                    onPlayNext = { onPlayNext(tr) },
                    onAddToQueue = { onAddToQueue(tr) }
                )
            }
        }
    }
}

/**
 * Unifies on-device/downloaded artist tracks with YouTube Music catalog songs without duplication:
 * local tracks that match an online song elevate that row with Offline / Downloaded status while any
 * local-only tracks appear appended cleanly at the bottom.
 */
fun mergeUnifiedArtistTracks(
    localTracks: List<Track>,
    onlineTracks: List<OnlineCatalogTrack>,
    fallbackArtworkUrl: String? = null
): List<OnlineCatalogTrack> {
    val dedupedOnline = onlineTracks.distinctBy {
        it.videoId.ifBlank { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 1000L}" }
    }
    val matchedLocalIds = HashSet<Long>()
    val enrichedOnline = dedupedOnline.map { online ->
        val matchedLocal = online.matchedLocalTrackId?.let { id -> localTracks.firstOrNull { it.id == id } }
            ?: localTracks.firstOrNull { cand ->
                val vid = online.videoId
                (vid.isNotBlank() && cand.matchesCatalogVideoId(vid)) ||
                    LibraryMetadataEngine.normalizeMatchKey(cand.title) == LibraryMetadataEngine.normalizeMatchKey(online.title)
            }
        if (matchedLocal != null) {
            matchedLocalIds.add(matchedLocal.id)
            online.copy(
                artworkUrl = online.artworkUrl ?: matchedLocal.artworkUri ?: fallbackArtworkUrl,
                matchedLocalTrackId = matchedLocal.id,
                isLocalDownloaded = matchedLocal.isDownloadedFile,
                localFolderName = matchedLocal.folderName
            )
        } else if (online.artworkUrl.isNullOrBlank() && !fallbackArtworkUrl.isNullOrBlank()) {
            online.copy(artworkUrl = fallbackArtworkUrl)
        } else {
            online
        }
    }

    val remainingLocal = localTracks
        .filter { it.id !in matchedLocalIds }
        .distinctBy { "${LibraryMetadataEngine.normalizeMatchKey(it.title)}|${it.durationMs / 1000L}" }
        .map { local ->
            OnlineCatalogTrack(
                videoId = local.resolvedYoutubeVideoId ?: "local_${local.id}",
                title = local.title,
                artist = local.artist,
                album = local.album,
                durationMs = local.durationMs,
                artworkUrl = local.artworkUri ?: fallbackArtworkUrl,
                matchedLocalTrackId = local.id,
                isLocalDownloaded = local.isDownloadedFile,
                localFolderName = local.folderName
            )
        }

    return (enrichedOnline + remainingLocal).distinctBy { it.videoId }
}
