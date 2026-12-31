package com.rexmusic.app.ui.screens

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.ui.components.ClickableArtistNamesRow
import com.rexmusic.app.ui.components.InlineMiniLyricsStrip
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel
import com.rexmusic.app.ui.viewmodel.TrackDownloadActionState
import kotlinx.coroutines.flow.StateFlow

/**
 * Clean, minimal Google Pixel Player-inspired native Material 3 Now Playing UI.
 * Deliberately free of visualizers or refractive shaders for calm, effortless readability
 * in Light, Dark, and AMOLED Pure Black modes.
 */
@Composable
fun Material3PlayerContent(
    track: Track?,
    uiState: PlaybackUiState,
    isCrossfading: Boolean,
    activeDeviceLabel: String,
    isLightTheme: Boolean,
    amoledPureBlack: Boolean,
    reducedMotion: Boolean,
    karaokeModeEnabled: Boolean,
    mediaVolumeFraction: Float,
    playbackViewModel: PlaybackViewModel,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
    onToggleMute: () -> Unit,
    onBack: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenDeviceProfiles: () -> Unit,
    onShowQueue: () -> Unit,
    onArtistClick: (String) -> Unit,
    downloadState: TrackDownloadActionState,
    onDownloadClick: () -> Unit,
    onOpenAlbum: (Track) -> Unit = {}
) {
    val bgColor = when {
        isLightTheme -> Color(0xFFF7F9FC)
        amoledPureBlack -> Color(0xFF000000)
        else -> Color(0xFF121316)
    }
    val cardColor = when {
        isLightTheme -> Color(0xFFFFFFFF)
        amoledPureBlack -> Color(0xFF0D0F14)
        else -> Color(0xFF1C1F26)
    }
    val durationMs = uiState.durationMs.coerceAtLeast(1L)
    val sourceLabel = remember(track?.album, track?.folderName) {
        val album = track?.album?.trim().orEmpty()
        val folder = track?.folderName?.trim().orEmpty()
        when {
            album.isNotBlank() && !album.equals("Unknown Album", ignoreCase = true) -> album
            folder.isNotBlank() -> folder
            else -> "Now Playing"
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(bgColor)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        val isLandscape = maxWidth > maxHeight && maxWidth >= 540.dp

        if (isLandscape) {
            val artSize = minOf(maxWidth * 0.40f, maxHeight - 88.dp).coerceIn(148.dp, 290.dp)
            Column(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Material3TopHeader(
                    sourceLabel = sourceLabel,
                    isMixing = isCrossfading,
                    onBack = onBack,
                    onOpenEqualizer = onOpenEqualizer
                )
                Row(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier.weight(0.44f).fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(28.dp),
                            tonalElevation = if (isLightTheme) 4.dp else 0.dp,
                            shadowElevation = if (amoledPureBlack) 0.dp else 10.dp,
                            color = cardColor
                        ) {
                            RexArtwork(
                                artworkUri = track?.artworkUri,
                                title = track?.title ?: "RexMusic",
                                size = artSize,
                                cornerRadius = 28.dp
                            )
                        }
                    }
                    Column(
                        modifier = Modifier
                            .weight(0.56f)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Material3TrackAndActions(
                            track = track,
                            isLightTheme = isLightTheme,
                            downloadState = downloadState,
                            onArtistClick = onArtistClick,
                            onOpenAlbum = onOpenAlbum,
                            onToggleLike = { playbackViewModel.toggleCurrentFavorite() },
                            onDownloadClick = onDownloadClick
                        )
                        Material3SeekBar(
                            positionFlow = playbackViewModel.positionMs,
                            durationMs = durationMs,
                            onSeekTo = playbackViewModel::seekTo
                        )
                        Material3TransportRow(
                            isPlaying = uiState.isPlaying,
                            isBuffering = uiState.isBuffering,
                            shuffleEnabled = uiState.shuffleEnabled,
                            repeatMode = uiState.repeatMode,
                            onToggleShuffle = playbackViewModel::toggleShuffle,
                            onPrev = playbackViewModel::skipPrevious,
                            onTogglePlay = playbackViewModel::togglePlayPause,
                            onNext = playbackViewModel::skipNext,
                            onCycleRepeat = playbackViewModel::cycleRepeatMode
                        )
                        Material3BottomActionsRow(
                            activeDeviceLabel = activeDeviceLabel,
                            mediaVolumeFraction = mediaVolumeFraction,
                            onVolumeChange = onVolumeChange,
                            onVolumeChangeFinished = onVolumeChangeFinished,
                            onToggleMute = onToggleMute,
                            onOpenLyrics = onOpenLyrics,
                            onShowQueue = onShowQueue,
                            onOpenDeviceProfiles = onOpenDeviceProfiles
                        )
                    }
                }
            }
        } else {
            val availableMid = (maxHeight - 405.dp - 56.dp).coerceAtLeast(180.dp)
            val artSize = minOf(maxWidth - 16.dp, availableMid * 0.92f).coerceIn(190.dp, 360.dp)

            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Material3TopHeader(
                    sourceLabel = sourceLabel,
                    isMixing = isCrossfading,
                    onBack = onBack,
                    onOpenEqualizer = onOpenEqualizer
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.weight(1f).fillMaxWidth()
                ) {
                    Surface(
                        shape = RoundedCornerShape(30.dp),
                        tonalElevation = if (isLightTheme) 4.dp else 0.dp,
                        shadowElevation = if (amoledPureBlack) 0.dp else 12.dp,
                        color = cardColor
                    ) {
                        RexArtwork(
                            artworkUri = track?.artworkUri,
                            title = track?.title ?: "RexMusic",
                            size = artSize,
                            cornerRadius = 30.dp
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    InlineMiniLyricsStrip(
                        lyricsDocFlow = playbackViewModel.lyricsDocument,
                        positionFlow = playbackViewModel.positionMs,
                        durationMs = durationMs,
                        isPlaying = uiState.isPlaying,
                        trackId = track?.id ?: -1L,
                        isLightSurface = isLightTheme,
                        accentColor = MaterialTheme.colorScheme.primary,
                        reducedMotion = reducedMotion,
                        karaokeModeEnabled = karaokeModeEnabled,
                        compact = false,
                        onOpenLyrics = onOpenLyrics
                    )
                    Material3TrackAndActions(
                        track = track,
                        isLightTheme = isLightTheme,
                        downloadState = downloadState,
                        onArtistClick = onArtistClick,
                        onOpenAlbum = onOpenAlbum,
                        onToggleLike = { playbackViewModel.toggleCurrentFavorite() },
                        onDownloadClick = onDownloadClick
                    )
                    Material3SeekBar(
                        positionFlow = playbackViewModel.positionMs,
                        durationMs = durationMs,
                        onSeekTo = playbackViewModel::seekTo
                    )
                    Material3TransportRow(
                        isPlaying = uiState.isPlaying,
                        isBuffering = uiState.isBuffering,
                        shuffleEnabled = uiState.shuffleEnabled,
                        repeatMode = uiState.repeatMode,
                        onToggleShuffle = playbackViewModel::toggleShuffle,
                        onPrev = playbackViewModel::skipPrevious,
                        onTogglePlay = playbackViewModel::togglePlayPause,
                        onNext = playbackViewModel::skipNext,
                        onCycleRepeat = playbackViewModel::cycleRepeatMode
                    )
                    Material3BottomActionsRow(
                        activeDeviceLabel = activeDeviceLabel,
                        mediaVolumeFraction = mediaVolumeFraction,
                        onVolumeChange = onVolumeChange,
                        onVolumeChangeFinished = onVolumeChangeFinished,
                        onToggleMute = onToggleMute,
                        onOpenLyrics = onOpenLyrics,
                        onShowQueue = onShowQueue,
                        onOpenDeviceProfiles = onOpenDeviceProfiles
                    )
                }
            }
        }
    }
}

@Composable
private fun Material3TopHeader(
    sourceLabel: String,
    isMixing: Boolean,
    onBack: () -> Unit,
    onOpenEqualizer: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        FilledTonalIconButton(onClick = onBack) {
            Icon(Icons.Rounded.KeyboardArrowDown, "Collapse Player")
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f).padding(horizontal = 10.dp)
        ) {
            Text(
                text = if (isMixing) "CROSSFADING" else "PLAYING FROM",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = sourceLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        FilledTonalIconButton(onClick = onOpenEqualizer) {
            Icon(Icons.Rounded.Equalizer, "Audio Lab")
        }
    }
}

@Composable
private fun Material3TrackAndActions(
    track: Track?,
    isLightTheme: Boolean,
    downloadState: TrackDownloadActionState,
    onArtistClick: (String) -> Unit,
    onToggleLike: () -> Unit,
    onDownloadClick: () -> Unit,
    onOpenAlbum: (Track) -> Unit = {}
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            val titleInteractionSource = remember { MutableInteractionSource() }
            val canOpenAlbum = track != null && track.album.isNotBlank()
            Text(
                text = track?.title ?: "Nothing Playing",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = if (canOpenAlbum) {
                    Modifier.clickable(
                        interactionSource = titleInteractionSource,
                        indication = null,
                        onClickLabel = "Open album",
                        role = Role.Button
                    ) {
                        track?.let(onOpenAlbum)
                    }
                } else {
                    Modifier
                }
            )
            ClickableArtistNamesRow(
                rawArtist = track?.artist ?: "Pick a track to start",
                textColor = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyLarge,
                onArtistClick = onArtistClick
            )
        }
        if (track?.isOnlineStream == true) {
            FilledTonalIconButton(onClick = onDownloadClick) {
                when (downloadState) {
                    TrackDownloadActionState.QUEUED_OR_DOWNLOADING ->
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    TrackDownloadActionState.DOWNLOADED ->
                        Icon(Icons.Rounded.DownloadDone, "Downloaded", tint = MaterialTheme.colorScheme.tertiary)
                    TrackDownloadActionState.AVAILABLE ->
                        Icon(Icons.Rounded.Download, "Download")
                }
            }
        }
        FilledTonalIconButton(
            onClick = onToggleLike,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = if (track?.isFavorite == true) {
                    MaterialTheme.colorScheme.error.copy(alpha = if (isLightTheme) 0.14f else 0.24f)
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                }
            )
        ) {
            Icon(
                imageVector = if (track?.isFavorite == true) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "Favorite",
                tint = if (track?.isFavorite == true) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSecondaryContainer
            )
        }
    }
}

@Composable
private fun Material3SeekBar(
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    onSeekTo: (Long) -> Unit
) {
    val positionMs by positionFlow.collectAsStateWithLifecycle()
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var showRemaining by rememberSaveable { mutableStateOf(false) }
    val frac = if (isScrubbing) scrubFraction else (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = frac,
            onValueChange = {
                isScrubbing = true
                scrubFraction = it
            },
            onValueChangeFinished = {
                onSeekTo((scrubFraction * durationMs).toLong())
                isScrubbing = false
            },
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val shown = if (isScrubbing) (scrubFraction * durationMs).toLong() else positionMs
            Text(
                text = formatDurationMs(shown),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = if (showRemaining) "-${formatDurationMs((durationMs - shown).coerceAtLeast(0L))}" else formatDurationMs(durationMs),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { showRemaining = !showRemaining }
                    .padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun Material3TransportRow(
    isPlaying: Boolean,
    isBuffering: Boolean,
    shuffleEnabled: Boolean,
    repeatMode: RepeatMode,
    onToggleShuffle: () -> Unit,
    onPrev: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onCycleRepeat: () -> Unit
) {
    // Pixel Player expressive morph: pill/rounded-square when playing, circle when paused
    val playCorner by animateDpAsState(
        targetValue = if (isPlaying) 24.dp else 40.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "m3PlayCorner"
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onToggleShuffle) {
            Icon(
                Icons.Rounded.Shuffle,
                "Shuffle",
                tint = if (shuffleEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        FilledTonalIconButton(onClick = onPrev, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Rounded.SkipPrevious, "Previous", modifier = Modifier.size(30.dp))
        }
        FilledIconButton(
            onClick = onTogglePlay,
            shape = RoundedCornerShape(playCorner),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary
            ),
            modifier = Modifier.size(width = 88.dp, height = 74.dp)
        ) {
            if (isBuffering) {
                CircularProgressIndicator(
                    color = MaterialTheme.colorScheme.onPrimary,
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(28.dp)
                )
            } else {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    modifier = Modifier.size(38.dp)
                )
            }
        }
        FilledTonalIconButton(onClick = onNext, modifier = Modifier.size(56.dp)) {
            Icon(Icons.Rounded.SkipNext, "Next", modifier = Modifier.size(30.dp))
        }
        IconButton(onClick = onCycleRepeat) {
            Icon(
                imageVector = if (repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                contentDescription = "Repeat",
                tint = if (repeatMode != RepeatMode.OFF) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Material3BottomActionsRow(
    activeDeviceLabel: String,
    mediaVolumeFraction: Float,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenLyrics: () -> Unit,
    onShowQueue: () -> Unit,
    onOpenDeviceProfiles: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onToggleMute, modifier = Modifier.size(36.dp)) {
                Icon(
                    imageVector = when {
                        mediaVolumeFraction <= 0.01f -> Icons.AutoMirrored.Rounded.VolumeOff
                        mediaVolumeFraction < 0.5f -> Icons.AutoMirrored.Rounded.VolumeDown
                        else -> Icons.AutoMirrored.Rounded.VolumeUp
                    },
                    contentDescription = "Mute",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            Slider(
                value = mediaVolumeFraction.coerceIn(0f, 1f),
                onValueChange = onVolumeChange,
                onValueChangeFinished = onVolumeChangeFinished,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.clickable(onClick = onOpenDeviceProfiles)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.Headphones, null, modifier = Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Spacer(Modifier.width(4.dp))
                    Text(
                        activeDeviceLabel.substringBefore(" •"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(onClick = onOpenLyrics, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Lyrics, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Lyrics")
            }
            FilledTonalButton(onClick = onShowQueue, modifier = Modifier.weight(1f)) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Queue")
            }
        }
    }
}
