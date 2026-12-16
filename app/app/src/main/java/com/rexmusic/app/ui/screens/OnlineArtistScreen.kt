package com.rexmusic.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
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
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel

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
    val isLoading by onlineMusicViewModel.isLoadingArtist.collectAsStateWithLifecycle()
    val errorMsg by onlineMusicViewModel.artistError.collectAsStateWithLifecycle()
    val allSongsExpanded by onlineMusicViewModel.artistAllSongsExpanded.collectAsStateWithLifecycle()
    val allSongsList by onlineMusicViewModel.artistAllSongsList.collectAsStateWithLifecycle()
    val isLoadingAllSongs by onlineMusicViewModel.isLoadingAllArtistSongs.collectAsStateWithLifecycle()
    val canPopHistory by onlineMusicViewModel.canPopArtistHistory.collectAsStateWithLifecycle()
    val likedVideoIds by onlineMusicViewModel.likedVideoIds.collectAsStateWithLifecycle()
    val pinnedArtists by onlineMusicViewModel.pinnedArtists.collectAsStateWithLifecycle()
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
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(color = env.accentColor)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = "Loading artist from YouTube Music...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary,
                        textAlign = TextAlign.Center
                    )
                }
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

            else -> {
                ArtistLoadedContent(
                    artist = currentArtist,
                    localTracks = localArtistTracks,
                    localAlbums = localArtistAlbums,
                    onlineModeEnabled = onlineModeEnabled,
                    isLoadingRefresh = isLoading,
                    allSongsExpanded = allSongsExpanded,
                    allSongsList = allSongsList,
                    isLoadingAllSongs = isLoadingAllSongs,
                    currentTrack = playbackState.currentTrack,
                    likedVideoIds = likedVideoIds,
                    isPinned = pinnedArtists.containsKey(
                        onlineMusicViewModel.onlineArtistPinKey(currentArtist.channelId, currentArtist.name)
                    ),
                    isLandscape = isLandscape,
                    onPlayTopSongs = { tracks, idx ->
                        onlineMusicViewModel.playCatalogTracks(tracks, idx)
                    },
                    onShuffleArtist = { tracks ->
                        if (tracks.isNotEmpty()) {
                            onlineMusicViewModel.playCatalogTracks(tracks.shuffled(), 0)
                        }
                    },
                    onStartRadio = { onlineMusicViewModel.startArtistRadio(currentArtist) },
                    onExploreOnline = { onlineMusicViewModel.exploreCurrentArtistOnline() },
                    onTogglePin = { onlineMusicViewModel.toggleOnlineArtistPinned(currentArtist) },
                    onToggleExpandAllSongs = { onlineMusicViewModel.toggleExpandArtistTopSongs(currentArtist) },
                    onPlayNext = { onlineMusicViewModel.playNextUnifiedTrack(it) },
                    onAddToQueue = { onlineMusicViewModel.addToQueueUnifiedTrack(it) },
                    onDownloadTrack = { onlineMusicViewModel.downloadCatalogTrack(it) },
                    onToggleLikeTrack = { tr ->
                        val localId = tr.matchedLocalTrackId
                        if (localId != null && tr.videoId.startsWith("local_")) {
                            val match = localArtistTracks.firstOrNull { it.id == localId }
                            if (match != null) playbackViewModel.toggleTrackFavorite(match)
                        } else {
                            onlineMusicViewModel.toggleOnlineTrackFavorite(tr)
                        }
                    },
                    onOpenAlbum = { browseId -> onlineMusicViewModel.openAlbumDetail(browseId) },
                    onOpenLocalAlbum = onOpenLocalAlbum,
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
                    context = context
                )
            }
        }

        // Top floating navigation overlay (Back + Pin quick button)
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
                    .background(Color.Black.copy(alpha = 0.45f))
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
                            if (pinned) RexColors.EmeraldGlow.copy(alpha = 0.88f)
                            else Color.Black.copy(alpha = 0.45f)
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
private fun ArtistLoadedContent(
    artist: OnlineArtistDetail,
    localTracks: List<Track>,
    localAlbums: List<AlbumSummary>,
    onlineModeEnabled: Boolean,
    isLoadingRefresh: Boolean,
    allSongsExpanded: Boolean,
    allSongsList: List<OnlineCatalogTrack>,
    isLoadingAllSongs: Boolean,
    currentTrack: Track?,
    likedVideoIds: Set<String>,
    isPinned: Boolean,
    isLandscape: Boolean,
    onPlayTopSongs: (List<OnlineCatalogTrack>, Int) -> Unit,
    onShuffleArtist: (List<OnlineCatalogTrack>) -> Unit,
    onStartRadio: () -> Unit,
    onExploreOnline: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleExpandAllSongs: () -> Unit,
    onPlayNext: (OnlineCatalogTrack) -> Unit,
    onAddToQueue: (OnlineCatalogTrack) -> Unit,
    onDownloadTrack: (OnlineCatalogTrack) -> Unit,
    onToggleLikeTrack: (OnlineCatalogTrack) -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenLocalAlbum: (AlbumSummary) -> Unit,
    onOpenCard: (OnlineCatalogCard) -> Unit,
    onOpenRelatedArtist: (OnlineCatalogCard) -> Unit,
    context: android.content.Context
) {
    val env = LocalRexGlassEnv.current
    var bioExpanded by remember(artist.channelId, artist.name) { mutableStateOf(false) }

    val heroArtwork = artist.artworkUrl
        ?: artist.topSongs.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
        ?: artist.albums.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
        ?: localTracks.firstOrNull { !it.artworkUri.isNullOrBlank() }?.artworkUri

    val mergedSongsPool = remember(allSongsExpanded, allSongsList, artist.topSongs, localTracks, heroArtwork) {
        val onlineSource = if (allSongsExpanded && allSongsList.isNotEmpty()) allSongsList else artist.topSongs
        mergeUnifiedArtistTracks(
            localTracks = localTracks,
            onlineTracks = onlineSource,
            fallbackArtworkUrl = heroArtwork
        )
    }
    val visibleTopSongs = remember(allSongsExpanded, mergedSongsPool, onlineModeEnabled) {
        if (allSongsExpanded || artist.topSongs.isEmpty()) mergedSongsPool else mergedSongsPool.take(5)
    }
    val unmergedLocalAlbums = remember(localAlbums, artist.albums, artist.singles) {
        val onlineAlbumKeys = (artist.albums + artist.singles)
            .map { LibraryMetadataEngine.normalizeMatchKey(it.title) }
            .filter { it.isNotBlank() }
            .toSet()
        localAlbums.filter { alb ->
            LibraryMetadataEngine.normalizeMatchKey(alb.album) !in onlineAlbumKeys
        }
    }
    val currentVideoId = currentTrack?.resolvedYoutubeVideoId
    val currentLocalTrackId = currentTrack?.id

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = rexChromeBottomPadding())
    ) {
        item(key = "artist_hero") {
            val heroHeight = if (isLandscape) 220.dp else 300.dp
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
                                    colors = listOf(env.accentColor.copy(alpha = 0.5f), Color(0xFF0A1020))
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
                                    0.45f to Color.Transparent,
                                    0.78f to Color(0xFF070C16).copy(alpha = 0.72f),
                                    1.0f to Color(0xFF060B16).copy(alpha = 0.96f)
                                )
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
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
                    Text(
                        text = artist.name,
                        style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (artist.subscribersText.isNotBlank()) {
                        Text(
                            text = artist.subscribersText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.82f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        item(key = "artist_actions") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = { onPlayTopSongs(mergedSongsPool, 0) },
                        enabled = mergedSongsPool.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                        shape = Capsule(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Play", color = Color.Black, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = { onShuffleArtist(mergedSongsPool) },
                        enabled = mergedSongsPool.isNotEmpty(),
                        shape = Capsule(),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Shuffle, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Shuffle", maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = onStartRadio,
                        enabled = mergedSongsPool.isNotEmpty() || !artist.songsPlaylistId.isNullOrBlank(),
                        shape = Capsule()
                    ) {
                        Icon(Icons.Rounded.Radio, null, tint = RexColors.IceCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Radio", maxLines = 1)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onTogglePin,
                        shape = Capsule()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = null,
                            tint = if (isPinned) RexColors.EmeraldGlow else RexColors.TextSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isPinned) "Pinned in Library" else "Pin Artist",
                            color = if (isPinned) RexColors.EmeraldGlow else RexColors.TextPrimary
                        )
                    }
                    if (!onlineModeEnabled && artist.channelId.isBlank() && !isLoadingRefresh) {
                        OutlinedButton(
                            onClick = onExploreOnline,
                            shape = Capsule()
                        ) {
                            Icon(Icons.Rounded.Refresh, null, tint = RexColors.IceCyan, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Load YT Discography", color = RexColors.IceCyan, maxLines = 1)
                        }
                    }
                }

                if (artist.description.isNotBlank()) {
                    RexGlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(18.dp),
                        contentPadding = PaddingValues(14.dp),
                        onClick = { bioExpanded = !bioExpanded }
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "About ${artist.name}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.TextPrimary
                            )
                            Text(
                                text = artist.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary,
                                maxLines = if (bioExpanded) Int.MAX_VALUE else 3,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (bioExpanded) "Show less" else "Read more",
                                style = MaterialTheme.typography.labelMedium,
                                color = RexColors.IceCyan
                            )
                        }
                    }
                }
            }
        }

        if (visibleTopSongs.isNotEmpty()) {
            item(key = "artist_songs_hdr") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = when {
                            allSongsExpanded -> "All Songs (${mergedSongsPool.size})"
                            artist.topSongs.isEmpty() -> "Songs in Your Library (${mergedSongsPool.size})"
                            else -> "Top Songs"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = RexColors.TextPrimary
                    )
                    if (mergedSongsPool.size > 5 && artist.topSongs.isNotEmpty() || !artist.songsPlaylistId.isNullOrBlank()) {
                        TextButton(onClick = onToggleExpandAllSongs) {
                            Text(
                                text = if (allSongsExpanded) "Top 5" else "Show all",
                                color = RexColors.IceCyan
                            )
                            Icon(
                                imageVector = if (allSongsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                tint = RexColors.IceCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (isLoadingAllSongs) {
                item(key = "artist_songs_loading") {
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
                key = { idx, tr -> "artist_song_${tr.videoId}_$idx" }
            ) { idx, track ->
                val isPlayingThis = (currentVideoId != null && currentVideoId == track.videoId) ||
                    (track.matchedLocalTrackId != null && track.matchedLocalTrackId == currentLocalTrackId)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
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
                    val isLiked = track.videoId in likedVideoIds ||
                        (track.matchedLocalTrackId != null && localTracks.any { it.id == track.matchedLocalTrackId && it.isFavorite })
                    OnlineCatalogTrackRow(
                        track = track,
                        isCurrent = isPlayingThis,
                        onClick = { onPlayTopSongs(mergedSongsPool, idx) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onDownload = { onDownloadTrack(track) },
                        onOpenAlbum = track.albumBrowseId?.let { alb -> { onOpenAlbum(alb) } },
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onToggleLikeTrack(track) }) {
                        Icon(
                            imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (isLiked) "Unlike" else "Like",
                            tint = if (isLiked) RexColors.CrimsonRose else RexColors.TextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        if (unmergedLocalAlbums.isNotEmpty()) {
            item(key = "artist_local_albums") {
                Column(
                    modifier = Modifier.padding(top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Albums in Your Library",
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
                            items = unmergedLocalAlbums,
                            key = { idx, alb -> "art_loc_alb_${idx}_${alb.album}_${alb.artist}" }
                        ) { _, alb ->
                            RexGlassCard(
                                modifier = Modifier.width(148.dp),
                                shape = RoundedCornerShape(20.dp),
                                contentPadding = PaddingValues(10.dp),
                                onClick = { onOpenLocalAlbum(alb) }
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    RexArtwork(alb.artworkUri, alb.album, size = 128.dp, cornerRadius = 14.dp)
                                    Text(alb.album, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${alb.trackCount} local tracks", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (artist.albums.isNotEmpty()) {
            item(key = "artist_albums") {
                ArtistCardCarousel(
                    title = "Albums",
                    keyPrefix = "alb",
                    cards = artist.albums,
                    onClickCard = onOpenCard
                )
            }
        }

        if (artist.singles.isNotEmpty()) {
            item(key = "artist_singles") {
                ArtistCardCarousel(
                    title = "Singles & EPs",
                    keyPrefix = "sgl",
                    cards = artist.singles,
                    onClickCard = onOpenCard
                )
            }
        }

        if (artist.featuredOn.isNotEmpty()) {
            item(key = "artist_featured") {
                ArtistCardCarousel(
                    title = "Featured On",
                    keyPrefix = "feat",
                    cards = artist.featuredOn,
                    onClickCard = onOpenCard
                )
            }
        }

        if (artist.videos.isNotEmpty()) {
            item(key = "artist_videos") {
                ArtistCardCarousel(
                    title = "Videos",
                    keyPrefix = "vid",
                    cards = artist.videos,
                    onClickCard = onOpenCard
                )
            }
        }

        if (artist.relatedArtists.isNotEmpty()) {
            item(key = "artist_related") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 14.dp),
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
            .padding(top = 14.dp),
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
                (vid.isNotBlank() && cand.resolvedYoutubeVideoId == vid) ||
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
