package com.rexmusic.app.ui.components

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
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import com.rexmusic.app.ui.viewmodel.OnlineDetailModalState

/**
 * Observes only the currently visible Spotify rows inside a [LazyColumn] and notifies
 * [onPrefetch] so [com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge] can debounced-cache
 * up to 8 `videoId`s over anonymous InnerTube HTTP (never prefetching off-screen tracks or using yt-dlp).
 */
@Composable
fun PrefetchVisibleSpotifyTracksEffect(
    tracks: List<OnlineCatalogTrack>,
    listState: LazyListState,
    keyForIndex: (idx: Int, track: OnlineCatalogTrack) -> String,
    scopeKey: String,
    onPrefetch: ((List<OnlineCatalogTrack>, String) -> Unit)?
) {
    if (onPrefetch == null || tracks.isEmpty()) return
    val trackByKey = remember(tracks, scopeKey) {
        buildMap {
            tracks.forEachIndexed { idx, track ->
                if (track.videoId.startsWith("sp:") && track.matchedLocalTrackId == null) {
                    put(keyForIndex(idx, track), track)
                }
            }
        }
    }
    if (trackByKey.isEmpty()) return

    LaunchedEffect(listState, trackByKey, scopeKey) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                (info.key as? String)?.let { trackByKey[it] }
            }
        }
            .distinctUntilChanged { old, new ->
                old.size == new.size && old.indices.all { old[it].videoId == new[it].videoId }
            }
            .collect { visible ->
                if (visible.isNotEmpty()) {
                    onPrefetch(visible, scopeKey)
                }
            }
    }
}

@Composable
fun OnlineCatalogTrackRow(
    track: OnlineCatalogTrack,
    isCurrent: Boolean,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onDownload: () -> Unit,
    onOpenArtist: ((String) -> Unit)? = null,
    onOpenAlbum: ((String) -> Unit)? = null,
    isLiked: Boolean = false,
    onToggleLike: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val env = LocalRexGlassEnv.current
    var menuExpanded by remember { mutableStateOf(false) }

    val originTint = when {
        track.isLocalDownloaded -> RexColors.EmeraldGlow
        track.matchedLocalTrackId != null -> RexColors.ElectricBlue
        else -> RexColors.IceCyan
    }
    val originIcon = when {
        track.isLocalDownloaded -> Icons.Rounded.DownloadDone
        track.matchedLocalTrackId != null -> Icons.Rounded.Folder
        else -> Icons.Rounded.Cloud
    }
    val originText = when {
        track.isLocalDownloaded -> "Downloaded"
        track.matchedLocalTrackId != null -> "Folder"
        else -> "Online"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isCurrent) env.accentColor.copy(alpha = 0.16f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RexArtwork(
            artworkUri = track.artworkUrl,
            title = track.title,
            size = 50.dp,
            cornerRadius = 12.dp
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isCurrent) env.accentColor else RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            val sub = buildString {
                append(track.artist)
                val extra = track.releaseDate.ifBlank { track.album }
                if (extra.isNotBlank()) {
                    append(" • ")
                    append(extra)
                }
            }
            Text(
                text = sub,
                style = MaterialTheme.typography.bodyMedium,
                color = RexColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val isSpokenOrVideo = track.contentType == OnlineItemType.EPISODE ||
                track.contentType == OnlineItemType.AUDIOBOOK ||
                track.contentType == OnlineItemType.VIDEO
            if (isSpokenOrVideo) {
                Spacer(Modifier.height(3.dp))
                val typeTag = when (track.contentType) {
                    OnlineItemType.EPISODE -> "Episode"
                    OnlineItemType.AUDIOBOOK -> "Chapter"
                    OnlineItemType.VIDEO -> "Video"
                    else -> ""
                }
                Text(
                    text = typeTag,
                    style = MaterialTheme.typography.labelSmall,
                    color = env.accentColor.copy(alpha = 0.9f),
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(env.accentColor.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            } else {
                val vibeLabels = androidx.compose.runtime.remember(track.videoId, track.title, track.artist) {
                    com.rexmusic.app.domain.library.TrackVibeClassifier.classify(track).take(2).map { it.label }
                }
                if (vibeLabels.isNotEmpty()) {
                    Spacer(Modifier.height(3.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        vibeLabels.forEach { tag ->
                            Text(
                                text = tag,
                                style = MaterialTheme.typography.labelSmall,
                                color = env.accentColor.copy(alpha = 0.88f),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(env.accentColor.copy(alpha = 0.12f))
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }
        if (onToggleLike != null) {
            IconButton(
                onClick = onToggleLike,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = if (isLiked) "Unlike" else "Like",
                    tint = if (isLiked) RexColors.CrimsonRose else RexColors.TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (track.durationMs > 0L) {
            Text(
                text = formatDurationMs(track.durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.TextSecondary,
                modifier = Modifier.padding(start = 6.dp)
            )
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(Icons.Rounded.MoreVert, "Options", tint = RexColors.TextSecondary)
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Play Next") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null) },
                    onClick = {
                        menuExpanded = false
                        onPlayNext()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Add to Queue") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
                    onClick = {
                        menuExpanded = false
                        onAddToQueue()
                    }
                )
                if (track.matchedLocalTrackId == null) {
                    DropdownMenuItem(
                        text = { Text("Download Offline") },
                        leadingIcon = { Icon(Icons.Rounded.Download, null) },
                        onClick = {
                            menuExpanded = false
                            onDownload()
                        }
                    )
                }
                if (!track.artistBrowseId.isNullOrBlank() && onOpenArtist != null) {
                    DropdownMenuItem(
                        text = { Text("Go to Artist") },
                        leadingIcon = { Icon(Icons.Rounded.Cloud, null) },
                        onClick = {
                            menuExpanded = false
                            onOpenArtist(track.artistBrowseId)
                        }
                    )
                }
                if (!track.albumBrowseId.isNullOrBlank() && onOpenAlbum != null) {
                    DropdownMenuItem(
                        text = { Text("Go to Album") },
                        leadingIcon = { Icon(Icons.Rounded.Album, null) },
                        onClick = {
                            menuExpanded = false
                            onOpenAlbum(track.albumBrowseId)
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun OnlineCatalogCardTile(
    card: OnlineCatalogCard,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val env = LocalRexGlassEnv.current
    val isCircular = card.itemType == OnlineItemType.ARTIST || card.itemType == OnlineItemType.PROFILE
    val typeBadge = when (card.itemType) {
        OnlineItemType.PODCAST -> "Podcast"
        OnlineItemType.AUDIOBOOK -> "Audiobook"
        OnlineItemType.PROFILE -> "Profile"
        OnlineItemType.VIDEO -> "Video"
        else -> null
    }
    RexGlassCard(
        modifier = modifier.width(148.dp),
        shape = RoundedCornerShape(20.dp),
        contentPadding = PaddingValues(10.dp),
        onClick = onClick
    ) {
        Column(
            horizontalAlignment = if (isCircular) Alignment.CenterHorizontally else Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            RexArtwork(
                artworkUri = card.artworkUrl,
                title = card.title,
                size = 128.dp,
                cornerRadius = if (isCircular) 64.dp else 14.dp
            )
            if (typeBadge != null) {
                Text(
                    text = typeBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = env.accentColor,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(env.accentColor.copy(alpha = 0.14f))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
            Text(
                text = card.title,
                style = MaterialTheme.typography.titleMedium,
                color = RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = if (isCircular) TextAlign.Center else TextAlign.Start,
                modifier = Modifier.fillMaxWidth()
            )
            if (card.subtitle.isNotBlank()) {
                Text(
                    text = card.subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = if (isCircular) TextAlign.Center else TextAlign.Start,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
fun OnlineDetailModalDialog(
    detailState: OnlineDetailModalState?,
    isLoading: Boolean,
    currentVideoId: String?,
    onDismiss: () -> Unit,
    onPlayTracks: (List<OnlineCatalogTrack>, Int) -> Unit,
    onPlayNext: (OnlineCatalogTrack) -> Unit,
    onAddToQueue: (OnlineCatalogTrack) -> Unit,
    onDownloadTrack: (OnlineCatalogTrack) -> Unit,
    onDownloadPlaylist: (String, List<OnlineCatalogTrack>) -> Unit = { _, _ -> },
    onOpenCard: (OnlineCatalogCard) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    isCollectionFavorite: Boolean = false,
    isCollectionPinned: Boolean = false,
    onToggleCollectionFavorite: (() -> Unit)? = null,
    onToggleCollectionPin: (() -> Unit)? = null,
    likedVideoIds: Set<String> = emptySet(),
    onToggleLikeTrack: ((OnlineCatalogTrack) -> Unit)? = null,
    onSharePlaylist: ((title: String, browseId: String, shareUrl: String?) -> Unit)? = null,
    onPrefetchSpotifyTracks: ((List<OnlineCatalogTrack>, String) -> Unit)? = null
) {
    if (detailState == null && !isLoading) return
    val env = LocalRexGlassEnv.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.65f))
                .clickable(onClick = onDismiss)
                .padding(14.dp),
            contentAlignment = Alignment.Center
        ) {
            val shape = remember { RoundedRectangle(28.dp) }
            val modalTintAlpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) {
                RexLiquidGlassTokens.MODAL_TINT_QUALITY_ALPHA
            } else {
                RexLiquidGlassTokens.MODAL_TINT_PERFORMANCE_ALPHA
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveLiquidGlass(
                        shape = shape,
                        tint = Color(0xFF0C1426).copy(alpha = modalTintAlpha),
                        blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                        refractionHeight = RexLiquidGlassTokens.OVERLAY_REFRACTION_HEIGHT_DP.dp,
                        refractionAmount = RexLiquidGlassTokens.OVERLAY_REFRACTION_AMOUNT_DP.dp,
                        depthRefraction = RexLiquidGlassTokens.CARD_DEPTH_EFFECT,
                        chromaticDispersion = RexLiquidGlassTokens.CARD_CHROMATIC_ABERRATION,
                        innerGlowAlpha = RexLiquidGlassTokens.CARD_INNER_SHADOW_ALPHA,
                        isOverlaySurface = false
                    )
                    .clickable(enabled = false) {}
                    .padding(16.dp)
            ) {
                if (isLoading && detailState == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(color = env.accentColor)
                        Text("Loading details...", color = RexColors.TextSecondary)
                        TextButton(onClick = onDismiss) {
                            Text("Cancel", color = RexColors.IceCyan)
                        }
                    }
                } else if (detailState != null) {
                    val headerTitle: String
                    val headerSubtitle: String
                    val headerArt: String?
                    val tracks: List<OnlineCatalogTrack>
                    val artistAlbums: List<OnlineCatalogCard>

                    when (detailState) {
                        is OnlineDetailModalState.Album -> {
                            headerTitle = detailState.detail.title
                            headerSubtitle = buildString {
                                append(detailState.detail.artist)
                                if (detailState.detail.year.isNotBlank()) append(" • ${detailState.detail.year}")
                            }
                            headerArt = detailState.detail.artworkUrl
                            tracks = detailState.detail.tracks
                            artistAlbums = emptyList()
                        }
                        is OnlineDetailModalState.Playlist -> {
                            headerTitle = detailState.detail.title
                            headerSubtitle = detailState.detail.subtitle.ifBlank { "${detailState.detail.tracks.size} tracks" }
                            headerArt = detailState.detail.artworkUrl
                            tracks = detailState.detail.tracks
                            artistAlbums = emptyList()
                        }
                    }

                    val resolvedTracks = remember(tracks, headerArt) {
                        if (headerArt.isNullOrBlank()) tracks
                        else tracks.map { tr ->
                            if (tr.artworkUrl.isNullOrBlank()) tr.copy(artworkUrl = headerArt) else tr
                        }
                    }
                    val modalListState = rememberLazyListState()
                    PrefetchVisibleSpotifyTracksEffect(
                        tracks = resolvedTracks,
                        listState = modalListState,
                        keyForIndex = { idx, t -> "${t.videoId}_$idx" },
                        scopeKey = "detail_modal_$headerTitle",
                        onPrefetch = onPrefetchSpotifyTracks
                    )

                    LazyColumn(
                        state = modalListState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(520.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RexArtwork(
                                        artworkUri = headerArt,
                                        title = headerTitle,
                                        size = 64.dp,
                                        cornerRadius = 14.dp
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = headerTitle,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = RexColors.TextPrimary,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = headerSubtitle,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = RexColors.TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (detailState is OnlineDetailModalState.Playlist) {
                                            val badge = detailState.detail.badgeLabel
                                            if (!badge.isNullOrBlank()) {
                                                Text(
                                                    text = badge,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = env.accentColor,
                                                    maxLines = 1
                                                )
                                            } else if (!detailState.detail.isEditable) {
                                                Text(
                                                    text = "Read-only playlist",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = RexColors.TextSecondary.copy(alpha = 0.78f),
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                                if (onToggleCollectionFavorite != null) {
                                    IconButton(onClick = onToggleCollectionFavorite) {
                                        Icon(
                                            imageVector = if (isCollectionFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                            contentDescription = if (isCollectionFavorite) "Remove Favorite" else "Save Favorite",
                                            tint = if (isCollectionFavorite) RexColors.CrimsonRose else RexColors.TextSecondary
                                        )
                                    }
                                }
                                if (resolvedTracks.isNotEmpty()) {
                                    val allDownloadedTop = resolvedTracks.all { it.isLocalDownloaded }
                                    IconButton(onClick = { onDownloadPlaylist(headerTitle, resolvedTracks) }) {
                                        Icon(
                                            imageVector = if (allDownloadedTop) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                                            contentDescription = if (allDownloadedTop) "All Downloaded" else "Download for Offline",
                                            tint = if (allDownloadedTop) RexColors.EmeraldGlow else RexColors.IceCyan
                                        )
                                    }
                                }
                                if (detailState is OnlineDetailModalState.Playlist && onSharePlaylist != null) {
                                    IconButton(
                                        onClick = {
                                            onSharePlaylist(
                                                detailState.detail.title,
                                                detailState.detail.browseId,
                                                detailState.detail.shareUrl
                                            )
                                        }
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.Share,
                                            contentDescription = "Share Playlist",
                                            tint = RexColors.TextPrimary
                                        )
                                    }
                                }
                                if (onToggleCollectionPin != null) {
                                    IconButton(onClick = onToggleCollectionPin) {
                                        Icon(
                                            imageVector = Icons.Rounded.PushPin,
                                            contentDescription = if (isCollectionPinned) "Unpin" else "Pin to Library",
                                            tint = if (isCollectionPinned) RexColors.EmeraldGlow else RexColors.TextSecondary
                                        )
                                    }
                                }
                                IconButton(onClick = onDismiss) {
                                    Icon(Icons.Rounded.Close, "Close", tint = RexColors.TextPrimary)
                                }
                            }
                        }

                        if (detailState is OnlineDetailModalState.Playlist && detailState.detail.description.isNotBlank()) {
                            item {
                                Text(
                                    text = detailState.detail.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RexColors.TextSecondary,
                                    maxLines = 4,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (resolvedTracks.isNotEmpty()) {
                            item {
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Button(
                                            onClick = { onPlayTracks(resolvedTracks, 0) },
                                            colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                            shape = Capsule(),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Play All", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                        }
                                        OutlinedButton(
                                            onClick = { onPlayTracks(resolvedTracks.shuffled(), 0) },
                                            shape = Capsule(),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Icon(Icons.Rounded.Shuffle, null, modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("Shuffle")
                                        }
                                    }
                                    if (detailState is OnlineDetailModalState.Playlist || detailState is OnlineDetailModalState.Album) {
                                        val allDownloaded = resolvedTracks.all { it.isLocalDownloaded }
                                        val collectionLabel = if (detailState is OnlineDetailModalState.Album) "Album" else "Playlist"
                                        OutlinedButton(
                                            onClick = { onDownloadPlaylist(headerTitle, resolvedTracks) },
                                            shape = Capsule(),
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
                                                text = if (allDownloaded) {
                                                    "All ${resolvedTracks.size} Songs Saved Offline"
                                                } else {
                                                    "Download $collectionLabel (${resolvedTracks.size})"
                                                },
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        itemsIndexed(resolvedTracks, key = { idx, t -> "${t.videoId}_$idx" }) { idx, tr ->
                            OnlineCatalogTrackRow(
                                track = tr,
                                isCurrent = currentVideoId == tr.videoId,
                                onClick = { onPlayTracks(resolvedTracks, idx) },
                                onPlayNext = { onPlayNext(tr) },
                                onAddToQueue = { onAddToQueue(tr) },
                                onDownload = { onDownloadTrack(tr) },
                                onOpenArtist = onOpenArtist,
                                onOpenAlbum = onOpenAlbum,
                                isLiked = tr.videoId in likedVideoIds,
                                onToggleLike = onToggleLikeTrack?.let { toggle -> { toggle(tr) } }
                            )
                        }

                        if (artistAlbums.isNotEmpty()) {
                            item {
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    text = "Albums & Singles",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = RexColors.TextPrimary
                                )
                                Spacer(Modifier.height(8.dp))
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    itemsIndexed(
                                        artistAlbums,
                                        key = { idx, card -> "mdl_alb_${idx}_${card.browseId ?: card.title}" }
                                    ) { _, card ->
                                        OnlineCatalogCardTile(card = card, onClick = { onOpenCard(card) })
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
