package com.rexmusic.app.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.shapes.RoundedRectangle
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.ui.components.LikedSongsCoverArt
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.TrackRowItem
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import com.rexmusic.app.ui.viewmodel.LibraryViewModel
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel

private sealed interface PlEntry {
    val key: String
    val pinned: Boolean
    val pinnedAtMs: Long
    val updatedAtMs: Long

    data class Liked(override val pinned: Boolean, override val pinnedAtMs: Long) : PlEntry {
        override val key = "liked_songs"
        override val updatedAtMs = Long.MAX_VALUE
    }

    data class User(val pl: Playlist) : PlEntry {
        override val key = "pl_${pl.id}"
        override val pinned = pl.isPinned
        override val pinnedAtMs = pl.pinnedAtMs
        override val updatedAtMs = pl.updatedAtMs
    }

    data class YouTube(val yt: YouTubePlaylist, override val pinned: Boolean, override val pinnedAtMs: Long) : PlEntry {
        override val key = "yt_${yt.youtubePlaylistId.trim().removePrefix("VL")}"
        override val updatedAtMs = yt.lastSyncedAtMs
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistsScreen(
    libraryViewModel: LibraryViewModel,
    playbackViewModel: PlaybackViewModel,
    onlineMusicViewModel: OnlineMusicViewModel,
    onBack: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val haptics = LocalHapticFeedback.current
    val playlists by libraryViewModel.playlists.collectAsStateWithLifecycle()
    val ytPlaylists by onlineMusicViewModel.syncedYouTubePlaylists.collectAsStateWithLifecycle()
    val onlineModeEnabled by onlineMusicViewModel.onlineModeEnabled.collectAsStateWithLifecycle()
    val pinnedYtPlaylists by libraryViewModel.pinnedYtPlaylists.collectAsStateWithLifecycle()
    val favorites by libraryViewModel.favorites.collectAsStateWithLifecycle()
    val likedPinned by libraryViewModel.likedSongsPinned.collectAsStateWithLifecycle()
    val likedPinnedAt by libraryViewModel.likedSongsPinnedAtMs.collectAsStateWithLifecycle()
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()

    var showFavoritesPlaylist by remember { mutableStateOf(false) }
    var selectedPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var showCreateDialog by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var renamingPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var sheetPlaylist by remember { mutableStateOf<Playlist?>(null) }
    var sheetLikedSongs by remember { mutableStateOf(false) }

    val orderedEntries = remember(playlists, ytPlaylists, onlineModeEnabled, pinnedYtPlaylists, favorites, likedPinned, likedPinnedAt) {
        val all = buildList {
            add(PlEntry.Liked(likedPinned, likedPinnedAt))
            if (onlineModeEnabled) {
                ytPlaylists.filterNot { it.isLikedSongs || it.youtubePlaylistId == "ytm_liked_songs" }
                    .forEach { ytPl ->
                        val cleanId = ytPl.youtubePlaylistId.trim().removePrefix("VL")
                        val pinAt = pinnedYtPlaylists[cleanId]
                        add(PlEntry.YouTube(ytPl, pinned = pinAt != null, pinnedAtMs = pinAt ?: 0L))
                    }
            }
            playlists.forEach { add(PlEntry.User(it)) }
        }.distinctBy { it.key }
        val pinnedFirst = all.filter { it.pinned }.sortedBy { it.pinnedAtMs }
        val rest = all.filterNot { it.pinned }.sortedByDescending { it.updatedAtMs }
        (pinnedFirst + rest).distinctBy { it.key }
    }

    val selectedTracks by remember(selectedPlaylist?.id) {
        selectedPlaylist?.let { libraryViewModel.observePlaylistTracks(it.id) }
            ?: kotlinx.coroutines.flow.flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val displayedTracks = if (showFavoritesPlaylist) favorites else selectedTracks
    val inDetailView = showFavoritesPlaylist || selectedPlaylist != null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = rexChromeBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        when {
                            showFavoritesPlaylist -> showFavoritesPlaylist = false
                            selectedPlaylist != null -> selectedPlaylist = null
                            else -> onBack()
                        }
                    }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
                    }
                    Text(
                        text = when {
                            showFavoritesPlaylist -> "Liked Songs"
                            selectedPlaylist != null -> selectedPlaylist?.name ?: "Playlists"
                            else -> "Playlists"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = RexColors.TextPrimary
                    )
                }
                if (!inDetailView) {
                    Button(
                        onClick = {
                            newPlaylistName = ""
                            showCreateDialog = true
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                    ) {
                        Icon(Icons.Rounded.Add, null)
                        Spacer(Modifier.width(4.dp))
                        Text("New")
                    }
                } else if (displayedTracks.isNotEmpty()) {
                    Button(
                        onClick = { playbackViewModel.playTracks(displayedTracks, 0) },
                        colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(4.dp))
                        Text("Play")
                    }
                }
            }
        }

        if (!inDetailView) {
            orderedEntries.forEach { entry ->
                val isLiked = entry.key == "liked_songs"
                if (isLiked) {
                    item(key = "pinned_favorites_playlist") {
                        RexGlassCard(
                            tint = if (env.isLiquidGlass) {
                                val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
                                Color(0xFF5D46F6).copy(alpha = 0.26f).compositeOver(base).copy(alpha = 0.56f)
                            } else {
                                Color(0xFF5D46F6).copy(alpha = 0.22f)
                            },
                            onClick = { showFavoritesPlaylist = true },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                sheetLikedSongs = true
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                LikedSongsCoverArt(size = 54.dp, cornerRadius = 12.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("Liked Songs", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                        if (likedPinned) {
                                            Spacer(Modifier.width(6.dp))
                                            Icon(Icons.Rounded.PushPin, "Pinned", tint = RexColors.EmeraldGlow, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                    val favSub = "Playlist • ${favorites.size} songs • ${formatDurationMs(favorites.sumOf { it.durationMs })} • Hold to edit"
                                    Text(favSub, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                                }
                                if (favorites.isNotEmpty()) {
                                    IconButton(onClick = { playbackViewModel.playTracks(favorites, 0) }) {
                                        Icon(Icons.Rounded.PlayArrow, "Play Liked Songs", tint = RexColors.TextPrimary)
                                    }
                                }
                            }
                        }
                    }
                } else if (entry is PlEntry.YouTube) {
                    val ytPl = entry.yt
                    val cleanId = ytPl.youtubePlaylistId.trim().removePrefix("VL")
                    item(key = "yt_pl_row_$cleanId") {
                        RexGlassCard(
                            onClick = {
                                onlineMusicViewModel.openPlaylistDetail(
                                    browseId = ytPl.youtubePlaylistId,
                                    fallbackArtworkUrl = ytPl.artworkUrl,
                                    titleHint = ytPl.title
                                )
                            }
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RexArtwork(
                                    artworkUri = ytPl.artworkUrl,
                                    title = ytPl.title,
                                    size = 54.dp,
                                    cornerRadius = 12.dp
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            ytPl.title,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = RexColors.TextPrimary,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (entry.pinned) {
                                            Spacer(Modifier.width(6.dp))
                                            Icon(Icons.Rounded.PushPin, "Pinned", tint = RexColors.EmeraldGlow, modifier = Modifier.size(14.dp))
                                        }
                                    }
                                    Text(
                                        text = if (ytPl.totalTracks > 0) "YouTube Music • ${ytPl.totalTracks} tracks" else "YouTube Music Playlist",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = RexColors.IceCyan
                                    )
                                }
                                IconButton(onClick = { libraryViewModel.setYtPlaylistPinned(cleanId, !entry.pinned) }) {
                                    Icon(
                                        Icons.Rounded.PushPin,
                                        if (entry.pinned) "Unpin" else "Pin",
                                        tint = if (entry.pinned) RexColors.EmeraldGlow else RexColors.TextSecondary
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val pl = playlists.firstOrNull { "pl_${it.id}" == entry.key }
                    if (pl != null) {
                        item(key = "pl_row_${pl.id}") {
                            RexGlassCard(
                                onClick = { selectedPlaylist = pl },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    sheetPlaylist = pl
                                }
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RexArtwork(
                                        artworkUri = pl.artworkUri,
                                        title = pl.name,
                                        size = 54.dp,
                                        cornerRadius = 12.dp
                                    )
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(pl.name, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, modifier = Modifier.weight(1f, fill = false))
                                            if (pl.isPinned) {
                                                Spacer(Modifier.width(6.dp))
                                                Icon(Icons.Rounded.PushPin, "Pinned", tint = RexColors.EmeraldGlow, modifier = Modifier.size(14.dp))
                                            }
                                        }
                                        val sub = "${pl.trackCount} tracks • ${formatDurationMs(pl.totalDurationMs)}" +
                                            if (pl.isSpotifySynced) " • Spotify Sync" else ""
                                        Text(sub, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                                    }
                                    IconButton(onClick = { libraryViewModel.setPlaylistPinned(pl.id, !pl.isPinned) }) {
                                        Icon(
                                            Icons.Rounded.PushPin,
                                            if (pl.isPinned) "Unpin" else "Pin",
                                            tint = if (pl.isPinned) RexColors.EmeraldGlow else RexColors.TextSecondary
                                        )
                                    }
                                    IconButton(onClick = {
                                        newPlaylistName = pl.name
                                        renamingPlaylist = pl
                                    }) {
                                        Icon(Icons.Rounded.Edit, "Rename", tint = RexColors.TextSecondary)
                                    }
                                    IconButton(onClick = { libraryViewModel.deletePlaylist(pl.id) }) {
                                        Icon(Icons.Rounded.Delete, "Delete", tint = RexColors.CrimsonRose)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (playlists.isEmpty()) {
                item {
                    RexGlassCard {
                        Text(
                            "Hold any playlist to pin, unpin, rename, or manage. Paste Spotify playlist links in Downloads anytime.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                    }
                }
            }
        } else if (displayedTracks.isEmpty()) {
            item {
                RexGlassCard {
                    Text(
                        if (showFavoritesPlaylist) "Tap the heart icon on any song to save it to Liked Songs."
                        else "This playlist has no songs yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary
                    )
                }
            }
        } else {
            itemsIndexed(displayedTracks, key = { idx, t -> "${t.id}_$idx" }) { idx, track ->
                TrackRowItem(
                    track = track,
                    isCurrent = playbackState.currentTrack?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { playbackViewModel.playTracks(displayedTracks, idx) },
                    onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                    onPlayNext = { playbackViewModel.playNext(track) },
                    onAddToQueue = { playbackViewModel.addToQueue(track) },
                    onRemoveFromPlaylist = selectedPlaylist?.let { pl ->
                        { libraryViewModel.removeTrackFromPlaylist(pl.id, track.id) }
                    }
                )
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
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
                    showCreateDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    renamingPlaylist?.let { target ->
        AlertDialog(
            onDismissRequest = { renamingPlaylist = null },
            title = { Text("Rename Playlist") },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    label = { Text("New Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    libraryViewModel.renamePlaylist(target.id, newPlaylistName)
                    renamingPlaylist = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renamingPlaylist = null }) { Text("Cancel") }
            }
        )
    }

    if (sheetLikedSongs) {
        if (env.isLiquidGlass) {
            val sheetTint = Color(0xFF0E162A).copy(
                alpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) {
                    RexLiquidGlassTokens.SHEET_TINT_QUALITY_ALPHA
                } else {
                    RexLiquidGlassTokens.SHEET_TINT_PERFORMANCE_ALPHA
                }
            )
            val sheetShape = remember { RoundedRectangle(28.dp) }
            ModalBottomSheet(
                onDismissRequest = { sheetLikedSongs = false },
                containerColor = Color.Transparent,
                contentColor = RexColors.TextPrimary,
                tonalElevation = 0.dp,
                dragHandle = null,
                scrimColor = Color.Black.copy(alpha = 0.52f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveLiquidGlass(
                                shape = sheetShape,
                                tint = sheetTint,
                                blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                                refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                                refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                                elevatedShadow = true,
                                isOverlaySurface = false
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
                            Spacer(Modifier.height(2.dp))
                            Text("Liked Songs", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                            TextButton(
                                onClick = {
                                    libraryViewModel.setLikedSongsPinned(!likedPinned)
                                    sheetLikedSongs = false
                                }
                            ) {
                                Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow)
                                Spacer(Modifier.width(10.dp))
                                Text(if (likedPinned) "Unpin playlist" else "Pin playlist to top", color = RexColors.TextPrimary)
                            }
                            if (favorites.isNotEmpty()) {
                                TextButton(
                                    onClick = {
                                        playbackViewModel.playTracks(favorites, 0)
                                        sheetLikedSongs = false
                                    }
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null, tint = env.accentColor)
                                    Spacer(Modifier.width(10.dp))
                                    Text("Play Liked Songs", color = RexColors.TextPrimary)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            ModalBottomSheet(
                onDismissRequest = { sheetLikedSongs = false },
                containerColor = RexColors.GlassSurface,
                contentColor = RexColors.TextPrimary
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Liked Songs", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                    TextButton(
                        onClick = {
                            libraryViewModel.setLikedSongsPinned(!likedPinned)
                            sheetLikedSongs = false
                        }
                    ) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow)
                        Spacer(Modifier.width(10.dp))
                        Text(if (likedPinned) "Unpin playlist" else "Pin playlist to top", color = RexColors.TextPrimary)
                    }
                    if (favorites.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                playbackViewModel.playTracks(favorites, 0)
                                sheetLikedSongs = false
                            }
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, tint = env.accentColor)
                            Spacer(Modifier.width(10.dp))
                            Text("Play Liked Songs", color = RexColors.TextPrimary)
                        }
                    }
                }
            }
        }
    }

    sheetPlaylist?.let { target ->
        if (env.isLiquidGlass) {
            val sheetTint = Color(0xFF0E162A).copy(
                alpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) {
                    RexLiquidGlassTokens.SHEET_TINT_QUALITY_ALPHA
                } else {
                    RexLiquidGlassTokens.SHEET_TINT_PERFORMANCE_ALPHA
                }
            )
            val sheetShape = remember { RoundedRectangle(28.dp) }
            ModalBottomSheet(
                onDismissRequest = { sheetPlaylist = null },
                containerColor = Color.Transparent,
                contentColor = RexColors.TextPrimary,
                tonalElevation = 0.dp,
                dragHandle = null,
                scrimColor = Color.Black.copy(alpha = 0.52f)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .adaptiveLiquidGlass(
                                shape = sheetShape,
                                tint = sheetTint,
                                blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                                refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                                refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                                elevatedShadow = true,
                                isOverlaySurface = false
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
                            Spacer(Modifier.height(2.dp))
                            Text(target.name, style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                            TextButton(
                                onClick = {
                                    libraryViewModel.setPlaylistPinned(target.id, !target.isPinned)
                                    sheetPlaylist = null
                                }
                            ) {
                                Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow)
                                Spacer(Modifier.width(10.dp))
                                Text(if (target.isPinned) "Unpin playlist" else "Pin playlist", color = RexColors.TextPrimary)
                            }
                            TextButton(
                                onClick = {
                                    newPlaylistName = target.name
                                    renamingPlaylist = target
                                    sheetPlaylist = null
                                }
                            ) {
                                Icon(Icons.Rounded.Edit, null, tint = RexColors.IceCyan)
                                Spacer(Modifier.width(10.dp))
                                Text("Rename playlist", color = RexColors.TextPrimary)
                            }
                            TextButton(
                                onClick = {
                                    libraryViewModel.deletePlaylist(target.id)
                                    sheetPlaylist = null
                                }
                            ) {
                                Icon(Icons.Rounded.Delete, null, tint = RexColors.CrimsonRose)
                                Spacer(Modifier.width(10.dp))
                                Text("Delete playlist", color = RexColors.CrimsonRose)
                            }
                        }
                    }
                }
            }
        } else {
            ModalBottomSheet(
                onDismissRequest = { sheetPlaylist = null },
                containerColor = RexColors.GlassSurface,
                contentColor = RexColors.TextPrimary
            ) {
                Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(target.name, style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                    TextButton(
                        onClick = {
                            libraryViewModel.setPlaylistPinned(target.id, !target.isPinned)
                            sheetPlaylist = null
                        }
                    ) {
                        Icon(Icons.Rounded.PushPin, null, tint = RexColors.EmeraldGlow)
                        Spacer(Modifier.width(10.dp))
                        Text(if (target.isPinned) "Unpin playlist" else "Pin playlist", color = RexColors.TextPrimary)
                    }
                    TextButton(
                        onClick = {
                            newPlaylistName = target.name
                            renamingPlaylist = target
                            sheetPlaylist = null
                        }
                    ) {
                        Icon(Icons.Rounded.Edit, null, tint = RexColors.IceCyan)
                        Spacer(Modifier.width(10.dp))
                        Text("Rename playlist", color = RexColors.TextPrimary)
                    }
                    TextButton(
                        onClick = {
                            libraryViewModel.deletePlaylist(target.id)
                            sheetPlaylist = null
                        }
                    ) {
                        Icon(Icons.Rounded.Delete, null, tint = RexColors.CrimsonRose)
                        Spacer(Modifier.width(10.dp))
                        Text("Delete playlist", color = RexColors.CrimsonRose)
                    }
                }
            }
        }
    }
}
