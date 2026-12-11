package com.rexmusic.app.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.shapes.Capsule
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.TrackRowItem
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.AudioLabViewModel
import com.rexmusic.app.ui.viewmodel.LibraryViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel

@Composable
fun HomeScreen(
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    audioLabViewModel: AudioLabViewModel,
    scrollToTopTrigger: Int = 0,
    onOpenSearch: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenAutoDj: () -> Unit,
    onOpenAudioLab: () -> Unit,
    onOpenDeviceProfiles: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenPlaylists: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val allTracks by libraryViewModel.sortedTracks.collectAsStateWithLifecycle()
    val recentlyAdded by libraryViewModel.recentlyAdded.collectAsStateWithLifecycle()
    val recentlyPlayed by libraryViewModel.recentlyPlayed.collectAsStateWithLifecycle()
    val favorites by libraryViewModel.favorites.collectAsStateWithLifecycle()
    val playlists by libraryViewModel.playlists.collectAsStateWithLifecycle()
    val folders by libraryViewModel.folders.collectAsStateWithLifecycle()
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val selectedGenres by libraryViewModel.selectedGenres.collectAsStateWithLifecycle()
    val activeDevice by audioLabViewModel.activeDevice.collectAsStateWithLifecycle()
    val activeProfile by audioLabViewModel.activeProfile.collectAsStateWithLifecycle()

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        LocalConfiguration.current.screenWidthDp >= 540
    val spotifyPlaylists = remember(playlists) { playlists.filter { it.isSpotifySynced }.distinctBy { it.id } }
    val uniqueRecentAdded = remember(recentlyAdded) { recentlyAdded.distinctBy { it.id }.take(15) }
    val uniqueRecentPlayed = remember(recentlyPlayed) { recentlyPlayed.distinctBy { it.id }.take(12) }
    val uniqueAllTracks = remember(allTracks) { allTracks.distinctBy { it.id } }
    val mixTracks = remember(uniqueAllTracks, favorites) {
        val base = favorites.ifEmpty { uniqueAllTracks }
        base.sortedByDescending { (it.playCount * 2) + (if (it.isFavorite) 5 else 0) }
    }

    val listState = rememberLazyListState()
    var lastHandledScrollTrigger by rememberSaveable { mutableIntStateOf(scrollToTopTrigger) }
    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > lastHandledScrollTrigger) {
            lastHandledScrollTrigger = scrollToTopTrigger
            listState.animateScrollToItem(0)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = if (isLandscape) 96.dp else 180.dp
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.rex_brand_logo),
                        contentDescription = "RexMusic",
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "RexMusic",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = RexColors.TextPrimary
                        )
                        Text(
                            text = "${uniqueAllTracks.size} tracks • ${activeDevice.displayName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onOpenSearch) {
                    Icon(Icons.Rounded.Search, contentDescription = "Search", tint = RexColors.TextPrimary)
                }
            }
        }

        // Unified Top 3 Linear Pill Shortcuts (Auto DJ • Smart Mix • Devices)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HomeQuickPill(
                    title = "Auto DJ",
                    subtitle = "Crossfade",
                    icon = Icons.Rounded.AutoAwesome,
                    accent = RexColors.EmeraldGlow,
                    onClick = onOpenAutoDj,
                    modifier = Modifier.weight(1f)
                )
                HomeQuickPill(
                    title = "Smart Mix",
                    subtitle = if (mixTracks.isNotEmpty()) "${mixTracks.size} tracks" else "Shuffle",
                    icon = Icons.Rounded.Shuffle,
                    accent = env.accentColor,
                    onClick = {
                        if (mixTracks.isNotEmpty()) {
                            playbackViewModel.playTracks(mixTracks.shuffled(), 0)
                        } else {
                            onOpenFolders()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                HomeQuickPill(
                    title = "Devices",
                    subtitle = activeDevice.displayName,
                    icon = Icons.Rounded.Headphones,
                    accent = RexColors.IceCyan,
                    onClick = onOpenDeviceProfiles,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (selectedGenres.isNotEmpty()) {
            item(key = "home_active_genre_sort") {
                RexGlassCard(
                    tint = RexColors.EmeraldGlow.copy(alpha = 0.14f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Genre Queue Active (${selectedGenres.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = RexColors.TextPrimary
                            )
                            Text(
                                "Clear",
                                style = MaterialTheme.typography.labelLarge,
                                color = RexColors.CrimsonRose,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { libraryViewModel.clearSelectedGenres() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(selectedGenres, key = { "home_g_$it" }) { genre ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(RexColors.EmeraldGlow.copy(alpha = 0.22f))
                                        .border(
                                            BorderStroke(1.dp, RexColors.EmeraldGlow.copy(alpha = 0.65f)),
                                            RoundedCornerShape(50)
                                        )
                                        .clickable { libraryViewModel.removeSelectedGenre(genre) }
                                        .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                                ) {
                                    Text(genre, style = MaterialTheme.typography.labelSmall, color = RexColors.TextPrimary)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove $genre",
                                        tint = RexColors.TextPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (uniqueRecentAdded.isNotEmpty()) {
            item {
                SectionHeader(title = "Recently Added & Downloaded", actionText = "Play All") {
                    playbackViewModel.playTracks(uniqueRecentAdded, 0)
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(uniqueRecentAdded, key = { _, t -> "ra_${t.id}" }) { index, track ->
                        TrackCarouselCard(
                            track = track,
                            onClick = { playbackViewModel.playTracks(uniqueRecentAdded, index) }
                        )
                    }
                }
            }
        }

        if (uniqueRecentPlayed.isNotEmpty()) {
            item {
                SectionHeader(title = "Recently Played", actionText = "Play All") {
                    playbackViewModel.playTracks(uniqueRecentPlayed, 0)
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(uniqueRecentPlayed, key = { _, t -> "rp_${t.id}" }) { index, track ->
                        TrackCarouselCard(
                            track = track,
                            onClick = { playbackViewModel.playTracks(uniqueRecentPlayed, index) }
                        )
                    }
                }
            }
        }

        if (spotifyPlaylists.isNotEmpty()) {
            item {
                SectionHeader(title = "Spotify-Imported Playlists", actionText = "View") {
                    onOpenPlaylists()
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(spotifyPlaylists, key = { "sp_${it.id}" }) { playlist ->
                        SpotifyPlaylistTile(playlist = playlist, onClick = onOpenPlaylists)
                    }
                }
            }
        }

        if (uniqueAllTracks.isNotEmpty()) {
            item {
                SectionHeader(title = "All Songs (${uniqueAllTracks.size})", actionText = "Play All") {
                    playbackViewModel.playTracks(uniqueAllTracks, 0)
                }
            }
            itemsIndexed(uniqueAllTracks, key = { _, t -> "home_all_${t.id}" }) { index, track ->
                TrackRowItem(
                    track = track,
                    isCurrent = playbackState.currentTrack?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { playbackViewModel.playTracks(uniqueAllTracks, index) },
                    onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                    onPlayNext = { playbackViewModel.playNext(track) },
                    onAddToQueue = { playbackViewModel.addToQueue(track) }
                )
            }
        }
    }
}

@Composable
private fun HomeQuickPill(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    RexGlassCard(
        modifier = modifier,
        shape = Capsule(),
        tint = accent.copy(alpha = 0.16f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = RexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TrackCarouselCard(track: Track, onClick: () -> Unit) {
    RexGlassCard(
        modifier = Modifier.width(146.dp),
        shape = RoundedCornerShape(20.dp),
        contentPadding = PaddingValues(10.dp),
        onClick = onClick
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RexArtwork(
                artworkUri = track.artworkUri,
                title = track.title,
                size = 126.dp,
                cornerRadius = 14.dp
            )
            Text(
                text = track.title,
                style = MaterialTheme.typography.labelLarge,
                color = RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SpotifyPlaylistTile(playlist: Playlist, onClick: () -> Unit) {
    RexGlassCard(
        modifier = Modifier.width(148.dp),
        shape = RoundedCornerShape(20.dp),
        tint = RexColors.EmeraldGlow.copy(alpha = 0.14f),
        contentPadding = PaddingValues(10.dp),
        onClick = onClick
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RexArtwork(
                artworkUri = playlist.artworkUri,
                title = playlist.name,
                size = 128.dp,
                cornerRadius = 14.dp
            )
            Text(
                playlist.name,
                style = MaterialTheme.typography.titleMedium,
                color = RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "Playlist • ${playlist.trackCount} tracks",
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.EmeraldGlow,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, actionText: String, onAction: () -> Unit) {
    val env = LocalRexGlassEnv.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = RexColors.TextPrimary
        )
        Text(
            text = actionText,
            style = MaterialTheme.typography.labelLarge,
            color = env.accentColor,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onAction)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
