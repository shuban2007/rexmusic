package com.rexmusic.app.ui.screens

import android.content.Context
import android.database.ContentObserver
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.DragIndicator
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.TransitionPhase
import com.rexmusic.app.domain.model.VisualizerFrame
import com.rexmusic.app.ui.components.InlineMiniLyricsStrip
import com.rexmusic.app.ui.components.ClickableArtistNamesRow
import com.rexmusic.app.ui.components.PlaybackOriginBadge
import com.rexmusic.app.ui.components.RexAmbientBackground
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexLiquidIconCircle
import com.rexmusic.app.ui.components.RexLiquidSlider
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import com.rexmusic.app.ui.viewmodel.AudioLabViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    playbackViewModel: PlaybackViewModel,
    audioLabViewModel: AudioLabViewModel,
    onClose: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenAutoDj: () -> Unit,
    onOpenAudioLab: () -> Unit,
    onOpenDeviceProfiles: () -> Unit,
    onOpenArtist: (rawArtist: String, rawAlbumArtist: String) -> Unit = { _, _ -> }
) {
    val parentEnv = LocalRexGlassEnv.current
    val context = LocalContext.current
    val uiState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val selectedGenres by playbackViewModel.selectedGenres.collectAsStateWithLifecycle()
    val autoDjState by playbackViewModel.autoDjState.collectAsStateWithLifecycle()
    val visualizerStyle by playbackViewModel.albumVisualizerStyle.collectAsStateWithLifecycle()
    val visualizerIntensity by playbackViewModel.visualizerIntensity.collectAsStateWithLifecycle()
    val karaokeModeEnabled by playbackViewModel.karaokeModeEnabled.collectAsStateWithLifecycle()
    val trackDownloadState by playbackViewModel.currentTrackDownloadState.collectAsStateWithLifecycle()
    val playerNotice by playbackViewModel.playerNotice.collectAsStateWithLifecycle()
    val activeDevice by audioLabViewModel.activeDevice.collectAsStateWithLifecycle()
    val activeProfile by audioLabViewModel.activeProfile.collectAsStateWithLifecycle()
    val autoDjSettings by audioLabViewModel.autoDjSettings.collectAsStateWithLifecycle()

    // Dedicated local Backdrop + Haze for Apple Music style full-screen artwork refraction without RenderNode cycles
    val playerBackdrop = rememberLayerBackdrop()
    val playerHaze = rememberHazeState()
    val playerEnv = remember(parentEnv, playerBackdrop, playerHaze) {
        parentEnv.copy(
            ambientBackdrop = playerBackdrop,
            overlayBackdrop = playerBackdrop,
            overlayHazeState = playerHaze
        )
    }

    val audioManager = remember(context) {
        context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    }
    val maxVolume = remember(audioManager) {
        audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
    }
    var mediaVolumeFraction by remember {
        mutableFloatStateOf(
            audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume.toFloat()
        )
    }
    var previousNonZeroVolume by remember {
        mutableIntStateOf(audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1))
    }
    var isAdjustingVolume by remember { mutableStateOf(false) }

    DisposableEffect(audioManager) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                if (!isAdjustingVolume) {
                    val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
                    mediaVolumeFraction = (cur.toFloat() / maxVolume.toFloat()).coerceIn(0f, 1f)
                    if (cur > 0) previousNonZeroVolume = cur
                }
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(Settings.System.CONTENT_URI, true, observer)
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }

    var showQueueSheet by remember { mutableStateOf(false) }
    var heartPressedBump by remember { mutableStateOf(false) }

    LaunchedEffect(heartPressedBump) {
        if (heartPressedBump) {
            delay(140L)
            heartPressedBump = false
        }
    }

    val track = uiState.currentTrack
    val durationMs = uiState.durationMs.coerceAtLeast(1L)
    val toggleMute = {
        val cur = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (cur > 0) {
            previousNonZeroVolume = cur
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
            mediaVolumeFraction = 0f
        } else {
            val restore = previousNonZeroVolume.coerceIn(1, maxVolume)
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, restore, 0)
            mediaVolumeFraction = restore.toFloat() / maxVolume.toFloat()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                when {
                    parentEnv.isVinylStudio || parentEnv.isMaterial3 -> RexColors.Obsidian
                    parentEnv.amoledPureBlack -> Color.Black
                    else -> Color(0xFF040710)
                }
            )
    ) {
        if (parentEnv.isMaterial3) {
            Material3PlayerContent(
                track = track,
                uiState = uiState,
                autoDjState = autoDjState,
                activeDeviceLabel = "${activeDevice.displayName} • ${activeProfile?.profileName ?: "Flat"}",
                isLightTheme = parentEnv.isLightTheme,
                amoledPureBlack = parentEnv.amoledPureBlack,
                reducedMotion = parentEnv.reducedMotion,
                karaokeModeEnabled = karaokeModeEnabled,
                automixEnabled = autoDjSettings.automixEnabled && autoDjSettings.autoDjEnabled,
                mediaVolumeFraction = mediaVolumeFraction,
                playbackViewModel = playbackViewModel,
                onVolumeChange = { fraction ->
                    isAdjustingVolume = true
                    mediaVolumeFraction = fraction.coerceIn(0f, 1f)
                    val targetStep = round(mediaVolumeFraction * maxVolume).toInt().coerceIn(0, maxVolume)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                    if (targetStep > 0) previousNonZeroVolume = targetStep
                },
                onVolumeChangeFinished = { isAdjustingVolume = false },
                onToggleMute = toggleMute,
                onBack = onClose,
                onOpenEqualizer = onOpenAudioLab,
                onOpenLyrics = onOpenLyrics,
                onOpenAutoDj = onOpenAutoDj,
                onOpenDeviceProfiles = onOpenDeviceProfiles,
                onShowQueue = { showQueueSheet = true },
                onArtistClick = { clickedArtist -> onOpenArtist(clickedArtist, "") },
                downloadState = trackDownloadState,
                onDownloadClick = { playbackViewModel.downloadCurrentTrack() }
            )
        } else if (parentEnv.isVinylStudio) {
            VinylPlayerContent(
                track = track,
                uiState = uiState,
                autoDjState = autoDjState,
                activeDeviceLabel = "${activeDevice.displayName} • ${activeProfile?.profileName ?: "Flat"}",
                activeProfile = activeProfile,
                isLightTheme = parentEnv.isLightTheme,
                amoledPureBlack = parentEnv.amoledPureBlack,
                reducedMotion = parentEnv.reducedMotion,
                mediaVolumeFraction = mediaVolumeFraction,
                playbackViewModel = playbackViewModel,
                onVolumeChange = { fraction ->
                    isAdjustingVolume = true
                    mediaVolumeFraction = fraction.coerceIn(0f, 1f)
                    val targetStep = round(mediaVolumeFraction * maxVolume).toInt().coerceIn(0, maxVolume)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                    if (targetStep > 0) previousNonZeroVolume = targetStep
                },
                onVolumeChangeFinished = { isAdjustingVolume = false },
                onToggleMute = toggleMute,
                onBack = onClose,
                onOpenEqualizer = onOpenAudioLab,
                onOpenLyrics = onOpenLyrics,
                onOpenAutoDj = onOpenAutoDj,
                onOpenDeviceProfiles = onOpenDeviceProfiles,
                onShowQueue = { showQueueSheet = true },
                automixEnabled = autoDjSettings.automixEnabled && autoDjSettings.autoDjEnabled,
                onArtistClick = { clickedArtist -> onOpenArtist(clickedArtist, "") },
                downloadState = trackDownloadState,
                onDownloadClick = { playbackViewModel.downloadCurrentTrack() }
            )
        } else {
            // Layer 1 (Captured): Apple Music full-bleed blurred album art background + top/bottom glass contrast scrims
            val bgCaptureModifier = when (parentEnv.quality) {
                LiquidGlassQuality.FULL_REFRACTION -> Modifier.layerBackdrop(playerBackdrop)
                LiquidGlassQuality.FROSTED -> Modifier.hazeSource(playerHaze)
                LiquidGlassQuality.PERFORMANCE -> Modifier
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(bgCaptureModifier)
            ) {
                RexAmbientBackground(
                    accentColor = parentEnv.accentColor,
                    amoledPureBlack = parentEnv.amoledPureBlack
                )

                val artworkUri = track?.artworkUri
                if (!artworkUri.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(artworkUri)
                            .size(360)
                            .crossfade(true)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(36.dp)
                            .alpha(0.76f)
                    )
                }

                // Apple Music style dreamy multi-stop blur vignette for legible top & bottom controls
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.62f),
                                0.18f to Color.Black.copy(alpha = 0.22f),
                                0.52f to Color.Black.copy(alpha = 0.16f),
                                0.74f to Color.Black.copy(alpha = 0.56f),
                                1.0f to Color.Black.copy(alpha = 0.88f)
                            )
                        )
                )
            }

            // Layer 2 (Foreground Siblings): Live Liquid Glass Controls sampling Layer 1 cleanly
            CompositionLocalProvider(LocalRexGlassEnv provides playerEnv) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 8.dp)
                ) {
                    val maxW = maxWidth
                    val maxH = maxHeight
                    val isLandscape = maxW > maxH && maxW >= 540.dp
                    val cleanSourceLabel = remember(track?.album, track?.folderName) {
                        val album = track?.album?.trim().orEmpty()
                        val folder = track?.folderName?.trim().orEmpty()
                        when {
                            album.isNotBlank() &&
                                !album.equals("Unknown Album", ignoreCase = true) &&
                                !album.startsWith("SpotiDown", ignoreCase = true) -> album
                            folder.isNotBlank() &&
                                !folder.startsWith("SpotiDown", ignoreCase = true) -> folder
                            else -> "RexMusic"
                        }
                    }

                    if (isLandscape) {
                    // Apple Music / Spotify 2-Pane Landscape Player Layout (Zero artwork squishing!)
                    Column(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Compact Top Header Bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            RexLiquidIconCircle(
                                onClick = onClose,
                                size = 38.dp,
                                surfaceColor = Color(0xFF101829).copy(alpha = 0.44f),
                                isOverlaySurface = true
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowDown, "Collapse", tint = Color.White, modifier = Modifier.size(22.dp))
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 12.dp)
                            ) {
                                Text(
                                    text = if (autoDjState.phase == TransitionPhase.CROSSFADING) "MIXING DECKS A ↔ B" else "NOW PLAYING",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (autoDjState.phase == TransitionPhase.CROSSFADING) RexColors.EmeraldGlow else Color.White.copy(alpha = 0.72f)
                                )
                                Text("•", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.48f))
                                Text(
                                    text = cleanSourceLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            RexLiquidIconCircle(
                                onClick = onOpenAudioLab,
                                size = 38.dp,
                                surfaceColor = Color(0xFF101829).copy(alpha = 0.44f),
                                isOverlaySurface = true
                            ) {
                                Icon(Icons.Rounded.Equalizer, "Audio Lab", tint = playerEnv.accentColor, modifier = Modifier.size(20.dp))
                            }
                        }

                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // Left Pane: Centered Beat-Reactive Square Artwork + Up Next Pill
                            BoxWithConstraints(
                                modifier = Modifier
                                    .weight(0.43f)
                                    .fillMaxHeight()
                            ) {
                                val hasUpNext = autoDjSettings.automixEnabled && autoDjSettings.autoDjEnabled &&
                                    (autoDjState.phase == TransitionPhase.CROSSFADING || autoDjState.nextRecommendedTrack != null)
                                val artStageSize = minOf(maxWidth - 4.dp, maxHeight - if (hasUpNext) 40.dp else 6.dp)
                                    .coerceIn(136.dp, 310.dp)

                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    BeatReactiveArtworkStage(
                                        stageSize = artStageSize,
                                        artworkUri = track?.artworkUri,
                                        title = track?.title ?: "RexMusic",
                                        isPlaying = uiState.isPlaying,
                                        visualizerFrameFlow = playbackViewModel.visualizerFrame,
                                        visualizerStyle = if (playerEnv.reducedMotion) AlbumVisualizerStyle.OFF else visualizerStyle,
                                        intensity = visualizerIntensity,
                                        accentColor = playerEnv.accentColor
                                    )
                                    InlineMiniLyricsStrip(
                                        lyricsDocFlow = playbackViewModel.lyricsDocument,
                                        positionFlow = playbackViewModel.positionMs,
                                        durationMs = durationMs,
                                        isPlaying = uiState.isPlaying,
                                        trackId = track?.id ?: -1L,
                                        isLightSurface = false,
                                        accentColor = playerEnv.accentColor,
                                        reducedMotion = playerEnv.reducedMotion,
                                        karaokeModeEnabled = karaokeModeEnabled,
                                        compact = true,
                                        onOpenLyrics = onOpenLyrics,
                                        modifier = Modifier.padding(top = 6.dp)
                                    )
                                    AnimatedVisibility(
                                        visible = hasUpNext,
                                        enter = fadeIn(),
                                        exit = fadeOut()
                                    ) {
                                        Spacer(Modifier.height(6.dp))
                                        PlayerUpNextBadge(autoDjState = autoDjState, onOpenAutoDj = onOpenAutoDj)
                                    }
                                }
                            }

                            // Right Pane: Sleek Full Control Console
                            Box(
                                modifier = Modifier
                                    .weight(0.57f)
                                    .fillMaxHeight(),
                                contentAlignment = Alignment.Center
                            ) {
                                PlayerControlConsole(
                                    track = track,
                                    uiState = uiState,
                                    autoDjState = autoDjState,
                                    playerEnv = playerEnv,
                                    activeDeviceLabel = "${activeDevice.displayName} • ${activeProfile?.profileName ?: "Flat"}",
                                    durationMs = durationMs,
                                    heartPressedBump = heartPressedBump,
                                    mediaVolumeFraction = mediaVolumeFraction,
                                    compact = true,
                                    showMixButton = autoDjSettings.automixEnabled && autoDjSettings.autoDjEnabled,
                                    playbackViewModel = playbackViewModel,
                                    onFavoriteClick = {
                                        heartPressedBump = true
                                        playbackViewModel.toggleCurrentFavorite()
                                    },
                                    onOpenDeviceProfiles = onOpenDeviceProfiles,
                                    onVolumeChange = { fraction ->
                                        isAdjustingVolume = true
                                        mediaVolumeFraction = fraction.coerceIn(0f, 1f)
                                        val targetStep = round(mediaVolumeFraction * maxVolume).toInt().coerceIn(0, maxVolume)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                                        if (targetStep > 0) previousNonZeroVolume = targetStep
                                    },
                                    onVolumeChangeFinished = { isAdjustingVolume = false },
                                    onToggleMute = toggleMute,
                                    onOpenLyrics = onOpenLyrics,
                                    onShowQueue = { showQueueSheet = true },
                                    onArtistClick = { track?.let { onOpenArtist(it.artist, it.albumArtist) } },
                                    downloadState = trackDownloadState,
                                    onDownloadClick = { playbackViewModel.downloadCurrentTrack() },
                                    modifier = Modifier.verticalScroll(rememberScrollState())
                                )
                            }
                        }
                    }
                } else {
                    // Responsive Apple Music Portrait Layout
                    val consoleEstimatedHeight = 385.dp
                    val topHeaderEstimatedHeight = 56.dp
                    val availableMiddle = (maxH - consoleEstimatedHeight - topHeaderEstimatedHeight - 28.dp)
                        .coerceAtLeast(190.dp)
                    val heroSize = minOf(maxW - 12.dp, availableMiddle * 0.90f).coerceIn(196.dp, 376.dp)

                    Column(
                        modifier = Modifier.fillMaxSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // Top Liquid Glass Header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            RexLiquidIconCircle(
                                onClick = onClose,
                                size = 44.dp,
                                surfaceColor = Color(0xFF101829).copy(alpha = 0.44f),
                                isOverlaySurface = true
                            ) {
                                Icon(Icons.Rounded.KeyboardArrowDown, "Collapse", tint = Color.White, modifier = Modifier.size(26.dp))
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 10.dp)
                            ) {
                                Text(
                                    text = if (autoDjState.phase == TransitionPhase.CROSSFADING) "MIXING DECKS A ↔ B" else "NOW PLAYING",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (autoDjState.phase == TransitionPhase.CROSSFADING) RexColors.EmeraldGlow else Color.White.copy(alpha = 0.72f)
                                )
                                Text(
                                    text = cleanSourceLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            RexLiquidIconCircle(
                                onClick = onOpenAudioLab,
                                size = 44.dp,
                                surfaceColor = Color(0xFF101829).copy(alpha = 0.44f),
                                isOverlaySurface = true
                            ) {
                                Icon(Icons.Rounded.Equalizer, "Audio Lab", tint = playerEnv.accentColor, modifier = Modifier.size(22.dp))
                            }
                        }

                        // Responsive Hero Beat-Reactive Album Art Stage
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f, fill = true)
                                .fillMaxWidth()
                        ) {
                            BeatReactiveArtworkStage(
                                stageSize = heroSize,
                                artworkUri = track?.artworkUri,
                                title = track?.title ?: "RexMusic",
                                isPlaying = uiState.isPlaying,
                                visualizerFrameFlow = playbackViewModel.visualizerFrame,
                                visualizerStyle = if (playerEnv.reducedMotion) AlbumVisualizerStyle.OFF else visualizerStyle,
                                intensity = visualizerIntensity,
                                accentColor = playerEnv.accentColor
                            )
                        }

                        // Bottom Control Area: Inline Mini Lyrics Strip + Up Next badge directly above player controls
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            InlineMiniLyricsStrip(
                                lyricsDocFlow = playbackViewModel.lyricsDocument,
                                positionFlow = playbackViewModel.positionMs,
                                durationMs = durationMs,
                                isPlaying = uiState.isPlaying,
                                trackId = track?.id ?: -1L,
                                isLightSurface = false,
                                accentColor = playerEnv.accentColor,
                                reducedMotion = playerEnv.reducedMotion,
                                karaokeModeEnabled = karaokeModeEnabled,
                                compact = false,
                                onOpenLyrics = onOpenLyrics,
                                modifier = Modifier.padding(vertical = 2.dp)
                            )

                            AnimatedVisibility(
                                visible = autoDjSettings.automixEnabled && autoDjSettings.autoDjEnabled &&
                                    (autoDjState.phase == TransitionPhase.CROSSFADING || autoDjState.nextRecommendedTrack != null),
                                enter = fadeIn(),
                                exit = fadeOut()
                            ) {
                                PlayerUpNextBadge(autoDjState = autoDjState, onOpenAutoDj = onOpenAutoDj)
                            }

                            PlayerControlConsole(
                                track = track,
                                uiState = uiState,
                                autoDjState = autoDjState,
                                playerEnv = playerEnv,
                                activeDeviceLabel = "${activeDevice.displayName} • ${activeProfile?.profileName ?: "Flat"}",
                                durationMs = durationMs,
                                heartPressedBump = heartPressedBump,
                                mediaVolumeFraction = mediaVolumeFraction,
                                compact = false,
                                showMixButton = autoDjSettings.automixEnabled && autoDjSettings.autoDjEnabled,
                                playbackViewModel = playbackViewModel,
                                onFavoriteClick = {
                                    heartPressedBump = true
                                    playbackViewModel.toggleCurrentFavorite()
                                },
                                onOpenDeviceProfiles = onOpenDeviceProfiles,
                                onVolumeChange = { fraction ->
                                    isAdjustingVolume = true
                                    mediaVolumeFraction = fraction.coerceIn(0f, 1f)
                                    val targetStep = round(mediaVolumeFraction * maxVolume).toInt().coerceIn(0, maxVolume)
                                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetStep, 0)
                                    if (targetStep > 0) previousNonZeroVolume = targetStep
                                },
                                onVolumeChangeFinished = { isAdjustingVolume = false },
                                onToggleMute = toggleMute,
                                onOpenLyrics = onOpenLyrics,
                                onShowQueue = { showQueueSheet = true },
                                onArtistClick = { track?.let { onOpenArtist(it.artist, it.albumArtist) } },
                                downloadState = trackDownloadState,
                                onDownloadClick = { playbackViewModel.downloadCurrentTrack() }
                            )
                        }
                    }
                }
            }
        }
        }

        AnimatedVisibility(
            visible = playerNotice != null,
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 56.dp, start = 20.dp, end = 20.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Color(0xFF101829).copy(alpha = 0.88f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = playerNotice.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // In-Window Up Next Queue Overlay (Liquid Glass OR Vinyl Studio Ceramic/Charcoal Sheet)
        BackHandler(enabled = showQueueSheet) {
            showQueueSheet = false
        }
        val qPrimary = if (parentEnv.isVinylStudio) RexColors.TextPrimary else Color.White
        val qSecondary = if (parentEnv.isVinylStudio) RexColors.TextSecondary else Color.White.copy(alpha = 0.72f)
        val qBorderNeutral = if (parentEnv.isVinylStudio) RexColors.SpecularBorder else Color.White.copy(alpha = 0.16f)
        val qNeutralBg = if (parentEnv.isVinylStudio) RexColors.TextSecondary.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.08f)
        AnimatedVisibility(
            visible = showQueueSheet,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160))
        ) {
            CompositionLocalProvider(LocalRexGlassEnv provides playerEnv) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.44f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showQueueSheet = false }
                        ),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    val sheetShape = remember { RoundedRectangle(28.dp) }
                    val queueListState = rememberLazyListState()
                    val haptics = LocalHapticFeedback.current
                    val density = LocalDensity.current
                    val handleHitWidthPx = remember(density) { with(density) { 48.dp.toPx() } }

                    // Local synchronous snapshot during drag eliminates async StateFlow key/index races & jitter
                    var localQueue by remember { mutableStateOf(uiState.queue) }
                    var localQueueKeys by remember {
                        val seenCounts = HashMap<Long, Int>()
                        mutableStateOf(uiState.queue.map { t ->
                            val occ = (seenCounts[t.id] ?: 0) + 1
                            seenCounts[t.id] = occ
                            "${t.id}_occ_$occ"
                        })
                    }
                    var draggingKey by remember { mutableStateOf<String?>(null) }
                    var dragOriginIdx by remember { mutableIntStateOf(-1) }
                    var dragCurrentIdx by remember { mutableIntStateOf(-1) }
                    var grabOffsetInItemPx by remember { mutableFloatStateOf(0f) }
                    var draggedItemHeightPx by remember { mutableFloatStateOf(136f) }
                    var viewportHeightPx by remember { mutableFloatStateOf(0f) }
                    var fingerYInViewportPx by remember { mutableFloatStateOf(0f) }
                    val currentPlayingTrackId = uiState.queue.getOrNull(uiState.currentIndex)?.id

                    LaunchedEffect(uiState.queue, draggingKey) {
                        if (draggingKey == null) {
                            localQueue = uiState.queue
                            val seenCounts = HashMap<Long, Int>()
                            localQueueKeys = uiState.queue.map { t ->
                                val occ = (seenCounts[t.id] ?: 0) + 1
                                seenCounts[t.id] = occ
                                "${t.id}_occ_$occ"
                            }
                        }
                    }

                    fun evaluateSwapIfNeeded() {
                        val key = draggingKey ?: return
                        val curIdx = dragCurrentIdx
                        if (curIdx !in localQueue.indices || viewportHeightPx <= 0f) return
                        val layoutInfo = queueListState.layoutInfo
                        val vpStart = layoutInfo.viewportStartOffset.toFloat()
                        // Use UNCLAMPED finger position for swap detection so dragging row #1 above #0
                        // (or above the queue box) and row #N-2 below #N-1 ALWAYS swaps cleanly!
                        val rawTop = fingerYInViewportPx - grabOffsetInItemPx
                        val rawCenter = rawTop + draggedItemHeightPx * 0.5f

                        // Small hysteresis deadzone prevents back-and-forth oscillation right on row boundaries
                        val hysteresis = (draggedItemHeightPx * 0.14f).coerceAtLeast(10f)

                        val prevInfo = if (curIdx > 0) {
                            layoutInfo.visibleItemsInfo.firstOrNull { it.index == curIdx - 1 }
                        } else null
                        val nextInfo = if (curIdx < localQueue.lastIndex) {
                            layoutInfo.visibleItemsInfo.firstOrNull { it.index == curIdx + 1 }
                        } else null

                        val swapTarget = when {
                            prevInfo != null && rawCenter < ((prevInfo.offset - vpStart) + prevInfo.size * 0.5f - hysteresis) -> curIdx - 1
                            nextInfo != null && rawCenter > ((nextInfo.offset - vpStart) + nextInfo.size * 0.5f + hysteresis) -> curIdx + 1
                            else -> null
                        } ?: return

                        val qMut = localQueue.toMutableList()
                        val kMut = localQueueKeys.toMutableList()
                        if (swapTarget !in qMut.indices || curIdx !in qMut.indices) return
                        val movingTrack = qMut.removeAt(curIdx)
                        val movingKey = kMut.removeAt(curIdx)
                        qMut.add(swapTarget, movingTrack)
                        kMut.add(swapTarget, movingKey)
                        val firstVisIdx = queueListState.firstVisibleItemIndex
                        val firstVisOff = queueListState.firstVisibleItemScrollOffset
                        localQueue = qMut
                        localQueueKeys = kMut
                        dragCurrentIdx = swapTarget
                        // Pin anchor when swapping at top of visible viewport so LazyColumn never jumps
                        if (curIdx <= firstVisIdx || swapTarget <= firstVisIdx) {
                            queueListState.requestScrollToItem(firstVisIdx, firstVisOff)
                        }
                        if (key == movingKey) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                    }

                    // Smooth proportional auto-scroll even when finger moves ABOVE the top or BELOW the bottom of the queue box
                    LaunchedEffect(draggingKey) {
                        while (draggingKey != null) {
                            val h = viewportHeightPx
                            val y = fingerYInViewportPx
                            val cur = dragCurrentIdx
                            val edgeZone = (h * 0.18f).coerceIn(72f, 150f)
                            if (h > 0f && y < edgeZone && cur > 0 &&
                                (queueListState.firstVisibleItemIndex > 0 || queueListState.firstVisibleItemScrollOffset > 0)
                            ) {
                                val factor = ((edgeZone - y) / edgeZone).coerceIn(0.15f, 1.8f)
                                val scrolled = queueListState.scrollBy(-(10f * factor))
                                if (scrolled != 0f) evaluateSwapIfNeeded()
                            } else if (h > 0f && y > h - edgeZone && cur in 0 until localQueue.lastIndex) {
                                val factor = ((y - (h - edgeZone)) / edgeZone).coerceIn(0.15f, 1.8f)
                                val scrolled = queueListState.scrollBy(10f * factor)
                                if (scrolled != 0f) evaluateSwapIfNeeded()
                            }
                            delay(16L)
                        }
                    }

                    LaunchedEffect(showQueueSheet) {
                        if (!showQueueSheet) {
                            draggingKey = null
                            dragOriginIdx = -1
                            dragCurrentIdx = -1
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 580.dp)
                            .navigationBarsPadding()
                            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp)
                            .animateEnterExit(
                                enter = slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it },
                                exit = slideOutVertically(tween(190)) { it }
                            )
                            .adaptiveLiquidGlass(
                                shape = sheetShape,
                                tint = Color(0xFF0B1326).copy(alpha = 0.68f),
                                blurRadius = 24.dp,
                                refractionHeight = 18.dp,
                                refractionAmount = 28.dp,
                                chromaticDispersion = true,
                                elevatedShadow = true,
                                isOverlaySurface = true
                            )
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            // Glass Sheet Grabber Handle
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterHorizontally)
                                    .size(width = 40.dp, height = 4.dp)
                                    .clip(CircleShape)
                                    .background(qSecondary.copy(alpha = 0.45f))
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(
                                        "Up Next Queue (${localQueue.size})",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = qPrimary
                                    )
                                    Text(
                                        "Hold any song pill (or drag handle) to move continuously",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = qSecondary
                                    )
                                }
                                IconButton(onClick = { showQueueSheet = false }) {
                                    Icon(Icons.Rounded.Close, "Close Queue", tint = qPrimary.copy(alpha = 0.85f))
                                }
                            }

                            if (selectedGenres.isNotEmpty()) {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    items(selectedGenres, key = { "q_gen_$it" }) { genre ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .background(RexColors.EmeraldGlow.copy(alpha = 0.22f))
                                                .border(
                                                    BorderStroke(1.dp, RexColors.EmeraldGlow.copy(alpha = 0.65f)),
                                                    RoundedCornerShape(50)
                                                )
                                                .clickable { playbackViewModel.removeSelectedGenre(genre) }
                                                .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                                        ) {
                                            Text(genre, style = MaterialTheme.typography.labelSmall, color = qPrimary)
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Deselect $genre",
                                                tint = qPrimary,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                    item(key = "q_gen_clear") {
                                        Text(
                                            "Clear",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = RexColors.CrimsonRose,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(50))
                                                .clickable { playbackViewModel.clearSelectedGenres() }
                                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 180.dp, max = 400.dp)
                                    .clipToBounds()
                                    .onSizeChanged { viewportHeightPx = it.height.toFloat() }
                                    .pointerInput(Unit) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            val vpStart = queueListState.layoutInfo.viewportStartOffset.toFloat()
                                            val hitY = down.position.y + vpStart
                                            val hitItem = queueListState.layoutInfo.visibleItemsInfo.firstOrNull {
                                                hitY >= it.offset && hitY <= it.offset + it.size
                                            } ?: return@awaitEachGesture

                                            val startedOnHandle = down.position.x <= handleHitWidthPx
                                            val startChange = if (startedOnHandle) {
                                                awaitVerticalTouchSlopOrCancellation(down.id) { change, _ ->
                                                    change.consume()
                                                } ?: return@awaitEachGesture
                                            } else {
                                                awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                                            }

                                            if (hitItem.index !in localQueueKeys.indices) return@awaitEachGesture
                                            val startedKey = localQueueKeys[hitItem.index]
                                            draggedItemHeightPx = hitItem.size.toFloat().coerceAtLeast(48f)
                                            grabOffsetInItemPx = (down.position.y - (hitItem.offset - vpStart))
                                                .coerceIn(0f, draggedItemHeightPx)
                                            fingerYInViewportPx = startChange.position.y
                                            dragOriginIdx = hitItem.index
                                            dragCurrentIdx = hitItem.index
                                            draggingKey = startedKey
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)

                                            try {
                                                var activePointer = startChange.id
                                                while (true) {
                                                    val event = awaitPointerEvent()
                                                    val dragChange = event.changes.firstOrNull { it.id == activePointer }
                                                        ?: event.changes.firstOrNull()
                                                        ?: break
                                                    if (!dragChange.pressed) {
                                                        dragChange.consume()
                                                        break
                                                    }
                                                    activePointer = dragChange.id
                                                    // Keep raw Y (even < 0 or > height) so auto-scroll knows finger intent
                                                    fingerYInViewportPx = dragChange.position.y
                                                    dragChange.consume()
                                                    evaluateSwapIfNeeded()
                                                }
                                            } finally {
                                                val from = dragOriginIdx
                                                val to = dragCurrentIdx
                                                draggingKey = null
                                                dragOriginIdx = -1
                                                dragCurrentIdx = -1
                                                if (from >= 0 && to >= 0 && from != to) {
                                                    playbackViewModel.moveQueueItem(from, to)
                                                }
                                            }
                                        }
                                    }
                            ) {
                                LazyColumn(
                                    state = queueListState,
                                    userScrollEnabled = draggingKey == null,
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    itemsIndexed(
                                        items = localQueue,
                                        key = { idx, t -> localQueueKeys.getOrElse(idx) { "${t.id}_fb_$idx" } }
                                    ) { idx, qTrack ->
                                        val rowKey = localQueueKeys.getOrElse(idx) { "${qTrack.id}_fb_$idx" }
                                        val isCurrent = currentPlayingTrackId != null && qTrack.id == currentPlayingTrackId
                                        val isDragging = draggingKey == rowKey
                                        val pillTint = when {
                                            isDragging -> if (parentEnv.isVinylStudio) {
                                                androidx.compose.ui.graphics.lerp(
                                                    if (parentEnv.isLightTheme) Color(0xFFF1F5F9) else Color(0xFF1E2430),
                                                    parentEnv.accentColor,
                                                    0.22f
                                                )
                                            } else {
                                                androidx.compose.ui.graphics.lerp(Color(0xFF161F33), parentEnv.accentColor, 0.28f)
                                            }
                                            isCurrent -> parentEnv.accentColor.copy(alpha = if (parentEnv.isVinylStudio) 0.14f else 0.24f)
                                            else -> qNeutralBg
                                        }

                                        Row(
                                            modifier = Modifier
                                                .then(
                                                    if (isDragging) Modifier
                                                    else Modifier.animateItem(
                                                        placementSpec = spring(stiffness = 520f, dampingRatio = 0.88f)
                                                    )
                                                )
                                                .fillMaxWidth()
                                                .zIndex(if (isDragging) 3f else 0f)
                                                .graphicsLayer {
                                                    if (isDragging) {
                                                        val layoutInfo = queueListState.layoutInfo
                                                        val vpStart = layoutInfo.viewportStartOffset.toFloat()
                                                        val curInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == rowKey }
                                                        if (curInfo != null && viewportHeightPx > 0f) {
                                                            val maxTop = (viewportHeightPx - curInfo.size.toFloat()).coerceAtLeast(0f)
                                                            val desiredTop = (fingerYInViewportPx - grabOffsetInItemPx).coerceIn(0f, maxTop)
                                                            translationY = desiredTop - (curInfo.offset - vpStart)
                                                        } else {
                                                            translationY = 0f
                                                        }
                                                    } else {
                                                        translationY = 0f
                                                    }
                                                }
                                                .clip(RoundedCornerShape(18.dp))
                                                .background(pillTint)
                                                .border(
                                                    BorderStroke(
                                                        if (isDragging) 1.35.dp else 0.85.dp,
                                                        if (isDragging) parentEnv.accentColor.copy(alpha = 0.92f)
                                                        else if (isCurrent) parentEnv.accentColor.copy(alpha = 0.60f)
                                                        else qBorderNeutral
                                                    ),
                                                    RoundedCornerShape(18.dp)
                                                )
                                                .clickable(enabled = draggingKey == null) {
                                                    playbackViewModel.skipToIndex(idx)
                                                }
                                                .padding(start = 8.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Box(
                                                modifier = Modifier.size(32.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(
                                                    Icons.Rounded.DragIndicator,
                                                    contentDescription = "Reorder",
                                                    tint = if (isDragging) qPrimary else qSecondary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                            Spacer(Modifier.width(4.dp))
                                            RexArtwork(qTrack.artworkUri, qTrack.title, size = 44.dp, cornerRadius = 11.dp)
                                            Spacer(Modifier.width(10.dp))
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    qTrack.title,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = if (isCurrent) parentEnv.accentColor else qPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    qTrack.artist,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = qSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                if (!qTrack.isOnlineStream) {
                                                    Text(
                                                        text = qTrack.shortOriginBadgeLabel(),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.EmeraldGlow,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            IconButton(onClick = { playbackViewModel.removeQueueItem(idx) }) {
                                                Icon(Icons.Rounded.Close, "Remove", tint = qSecondary)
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
}

@Composable
private fun PlayerUpNextBadge(
    autoDjState: com.rexmusic.app.domain.model.AutoDjLiveState,
    onOpenAutoDj: () -> Unit
) {
    Box(
        modifier = Modifier
            .adaptiveLiquidGlass(
                shape = Capsule(),
                tint = if (autoDjState.phase == TransitionPhase.CROSSFADING) {
                    RexColors.EmeraldGlow.copy(alpha = 0.28f)
                } else Color(0xFF101829).copy(alpha = 0.56f),
                blurRadius = 18.dp,
                refractionHeight = 12.dp,
                refractionAmount = 22.dp,
                isOverlaySurface = true
            )
            .clickable(onClick = onOpenAutoDj)
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Rounded.AutoAwesome,
                null,
                tint = if (autoDjState.phase == TransitionPhase.CROSSFADING) RexColors.EmeraldGlow else RexColors.IceCyan,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(6.dp))
            val text = if (autoDjState.phase == TransitionPhase.CROSSFADING) {
                "Crossfading ${(autoDjState.transitionProgress * 100).toInt()}% → ${autoDjState.secondaryDeck.track?.title ?: ""}"
            } else {
                "Up Next: ${autoDjState.nextRecommendedTrack?.title ?: ""} • ${autoDjState.reason}"
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PlayerControlConsole(
    track: com.rexmusic.app.domain.model.Track?,
    uiState: com.rexmusic.app.domain.model.PlaybackUiState,
    autoDjState: com.rexmusic.app.domain.model.AutoDjLiveState,
    playerEnv: com.rexmusic.app.ui.theme.RexGlassEnvironment,
    activeDeviceLabel: String,
    durationMs: Long,
    heartPressedBump: Boolean,
    mediaVolumeFraction: Float,
    compact: Boolean,
    showMixButton: Boolean = false,
    playbackViewModel: PlaybackViewModel,
    onFavoriteClick: () -> Unit,
    onOpenDeviceProfiles: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenLyrics: () -> Unit,
    onShowQueue: () -> Unit,
    modifier: Modifier = Modifier,
    onArtistClick: (String) -> Unit = {},
    downloadState: com.rexmusic.app.ui.viewmodel.TrackDownloadActionState =
        com.rexmusic.app.ui.viewmodel.TrackDownloadActionState.AVAILABLE,
    onDownloadClick: () -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .adaptiveLiquidGlass(
                shape = RoundedRectangle(if (compact) 26.dp else 30.dp),
                tint = Color(0xFF0A101D).copy(alpha = 0.44f),
                blurRadius = 18.dp,
                refractionHeight = 14.dp,
                refractionAmount = 24.dp,
                elevatedShadow = true,
                isOverlaySurface = true
            )
            .padding(horizontal = 16.dp, vertical = if (compact) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp)
    ) {
        // Title, Artist & Bouncy Favorite Heart
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track?.title ?: "Select a song to play",
                    style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (track != null) {
                    ClickableArtistNamesRow(
                        rawArtist = track.artist,
                        textColor = Color.White.copy(alpha = 0.84f),
                        style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                        onArtistClick = onArtistClick,
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.ChevronRight,
                                contentDescription = "Open Artist Page",
                                tint = Color.White.copy(alpha = 0.64f),
                                modifier = Modifier.size(if (compact) 16.dp else 18.dp)
                            )
                        }
                    )
                } else {
                    Text(
                        text = "RexMusic Audiophile Engine",
                        style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.82f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (track != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onDownloadClick,
                        modifier = Modifier.size(36.dp)
                    ) {
                        when (downloadState) {
                            com.rexmusic.app.ui.viewmodel.TrackDownloadActionState.QUEUED_OR_DOWNLOADING -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = RexColors.IceCyan
                                )
                            }
                            com.rexmusic.app.ui.viewmodel.TrackDownloadActionState.DOWNLOADED -> {
                                Icon(
                                    imageVector = Icons.Rounded.DownloadDone,
                                    contentDescription = "Downloaded",
                                    tint = RexColors.EmeraldGlow.copy(alpha = 0.84f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            com.rexmusic.app.ui.viewmodel.TrackDownloadActionState.AVAILABLE -> {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Download Song",
                                    tint = Color.White.copy(alpha = 0.72f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                    val heartScale by animateFloatAsState(
                        targetValue = if (heartPressedBump) 1.34f else 1f,
                        animationSpec = spring(dampingRatio = 0.45f, stiffness = 520f),
                        label = "heartBounce"
                    )
                    IconButton(onClick = onFavoriteClick, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = if (track.isFavorite) "Remove from Favorites" else "Add to Favorites",
                            tint = if (track.isFavorite) RexColors.CrimsonRose else Color.White.copy(alpha = 0.78f),
                            modifier = Modifier.graphicsLayer {
                                scaleX = heartScale
                                scaleY = heartScale
                            }
                        )
                    }
                }
            }
        }

        if (track != null && !track.isOnlineStream) {
            PlaybackOriginBadge(
                origin = uiState.playbackOrigin,
                detailLabel = uiState.streamSourceLabel,
                isBuffering = uiState.isBuffering
            )
        }

        // Audio Output Route & BPM / Key Metadata
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onOpenDeviceProfiles)
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Headphones, null, tint = RexColors.IceCyan, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = activeDeviceLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.IceCyan,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (track?.bpm != null) {
                Text(
                    text = "${track.bpm.toInt()} BPM${track.musicalKey?.let { " • $it" } ?: ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.72f)
                )
            }
        }

        // Isolated 60FPS Scrubber leaf composable
        PlayerSeekBarSection(
            positionFlow = playbackViewModel.positionMs,
            durationMs = durationMs,
            accentColor = playerEnv.accentColor,
            onSeekTo = playbackViewModel::seekTo
        )

        // Transport Controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { playbackViewModel.toggleShuffle() }) {
                Icon(
                    Icons.Rounded.Shuffle,
                    "Shuffle",
                    tint = if (uiState.shuffleEnabled) playerEnv.accentColor else Color.White.copy(alpha = 0.7f)
                )
            }
            IconButton(
                onClick = { playbackViewModel.skipPrevious() },
                modifier = Modifier.size(if (compact) 44.dp else 50.dp)
            ) {
                Icon(Icons.Rounded.SkipPrevious, "Previous", tint = Color.White, modifier = Modifier.size(if (compact) 30.dp else 36.dp))
            }
            RexLiquidIconCircle(
                onClick = { playbackViewModel.togglePlayPause() },
                size = if (compact) 56.dp else 70.dp,
                tint = playerEnv.accentColor.copy(alpha = 0.70f),
                elevatedShadow = true,
                isOverlaySurface = true
            ) {
                Icon(
                    imageVector = if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (uiState.isPlaying) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(if (compact) 30.dp else 38.dp)
                )
            }
            IconButton(
                onClick = { playbackViewModel.skipNext() },
                modifier = Modifier.size(if (compact) 44.dp else 50.dp)
            ) {
                Icon(Icons.Rounded.SkipNext, "Next", tint = Color.White, modifier = Modifier.size(if (compact) 30.dp else 36.dp))
            }
            IconButton(onClick = { playbackViewModel.cycleRepeatMode() }) {
                Icon(
                    imageVector = if (uiState.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repeat",
                    tint = if (uiState.repeatMode != RepeatMode.OFF) playerEnv.accentColor else Color.White.copy(alpha = 0.7f)
                )
            }
        }

        // Volume Slider right below Play/Pause controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onToggleMute,
                modifier = Modifier.size(28.dp)
            ) {
                val volIcon = when {
                    mediaVolumeFraction <= 0.01f -> Icons.AutoMirrored.Rounded.VolumeOff
                    mediaVolumeFraction < 0.45f -> Icons.AutoMirrored.Rounded.VolumeDown
                    else -> Icons.AutoMirrored.Rounded.VolumeUp
                }
                Icon(
                    imageVector = volIcon,
                    contentDescription = "Mute / Unmute Volume",
                    tint = if (mediaVolumeFraction <= 0.01f) Color.White.copy(alpha = 0.5f) else RexColors.IceCyan,
                    modifier = Modifier.size(18.dp)
                )
            }

            RexLiquidSlider(
                value = mediaVolumeFraction,
                onValueChange = onVolumeChange,
                onValueChangeFinished = onVolumeChangeFinished,
                activeColor = RexColors.IceCyan,
                trackColor = Color.White.copy(alpha = 0.24f),
                isOverlaySurface = true,
                modifier = Modifier.weight(1f)
            )

            Text(
                text = "${(mediaVolumeFraction * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.width(34.dp)
            )
        }

        // Apple Music Bottom Utility Action Strip (Manual "Mix Now" removed — AI Party DJ mixes automatically)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onOpenLyrics, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                Icon(Icons.Rounded.Lyrics, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Lyrics", color = Color.White)
            }
            TextButton(onClick = onShowQueue, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)) {
                Icon(Icons.AutoMirrored.Rounded.QueueMusic, null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Queue (${uiState.queue.size})", color = Color.White)
            }
        }
    }
}

@Composable
private fun PlayerSeekBarSection(
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    accentColor: Color,
    onSeekTo: (Long) -> Unit
) {
    val positionMs by positionFlow.collectAsStateWithLifecycle()
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    // Default displays total track time (e.g. 3:10); tapping toggles remaining countdown (-1:04)
    var showRemainingTime by rememberSaveable { mutableStateOf(false) }

    val effectiveFraction = if (isScrubbing) {
        scrubFraction
    } else {
        (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        RexLiquidSlider(
            value = effectiveFraction,
            onValueChange = {
                isScrubbing = true
                scrubFraction = it
            },
            onValueChangeFinished = {
                onSeekTo((scrubFraction * durationMs).toLong())
                isScrubbing = false
            },
            activeColor = accentColor,
            trackColor = Color.White.copy(alpha = 0.22f),
            isOverlaySurface = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shownPos = if (isScrubbing) (scrubFraction * durationMs).toLong() else positionMs
            val totalSafeMs = durationMs.coerceAtLeast(0L)
            val rightLabel = if (showRemainingTime) {
                "-${formatDurationMs((totalSafeMs - shownPos).coerceAtLeast(0L))}"
            } else {
                formatDurationMs(totalSafeMs)
            }
            Text(
                text = formatDurationMs(shownPos),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f),
                modifier = Modifier.padding(vertical = 2.dp)
            )
            Text(
                text = rightLabel,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.80f),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showRemainingTime = !showRemainingTime }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun BeatReactiveArtworkStage(
    stageSize: Dp,
    artworkUri: String?,
    title: String,
    isPlaying: Boolean,
    visualizerFrameFlow: StateFlow<VisualizerFrame>,
    visualizerStyle: AlbumVisualizerStyle,
    intensity: Float,
    accentColor: Color
) {
    val style = visualizerStyle.canonical()
    val active = isPlaying && style != AlbumVisualizerStyle.OFF && intensity > 0.01f
    val visualizerFrame by visualizerFrameFlow.collectAsStateWithLifecycle()
    val bass = if (active) (visualizerFrame.bassEnergy * intensity).coerceIn(0f, 1.8f) else 0f
    val mid = if (active) (visualizerFrame.midEnergy * intensity).coerceIn(0f, 1.8f) else 0f
    val high = if (active) (visualizerFrame.highEnergy * intensity).coerceIn(0f, 1.8f) else 0f
    val overall = if (active) (visualizerFrame.overallEnergy * intensity).coerceIn(0f, 1.8f) else 0f

    var wavePhase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active, style) {
        if (!active || style != AlbumVisualizerStyle.LAYERED_WAVES) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            androidx.compose.runtime.withFrameNanos { ns ->
                if (lastNs != 0L) {
                    val dt = ((ns - lastNs).coerceIn(0L, 64_000_000L)) / 1_000_000_000f
                    wavePhase = (wavePhase + dt * (1.2f + bass * 2.2f)) % (2f * PI.toFloat())
                }
                lastNs = ns
            }
        }
    }

    val breatheScale by animateFloatAsState(
        targetValue = if (active) 1f + (bass * 0.085f) + (overall * 0.02f) else 1f,
        animationSpec = spring(dampingRatio = 0.58f, stiffness = 360f),
        label = "artworkBassBreathe"
    )
    val glowElevation by animateDpAsState(
        targetValue = if (active) (18f + bass * 20f).dp else 18.dp,
        animationSpec = spring(stiffness = 280f),
        label = "artworkShadowBloom"
    )

    val isCircular = style != AlbumVisualizerStyle.OFF
    val artCardSize = if (isCircular) stageSize * 0.64f else stageSize * 0.84f
    val artShape = if (isCircular) CircleShape else RoundedCornerShape(28.dp)

    Box(
        modifier = Modifier.size(stageSize),
        contentAlignment = Alignment.Center
    ) {
        if (style != AlbumVisualizerStyle.OFF) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val coverRadius = (artCardSize.toPx() * 0.5f) * breatheScale
                val ringBase = coverRadius + 5.dp.toPx()
                val maxOutward = (size.minDimension * 0.5f - ringBase - 4.dp.toPx()).coerceAtLeast(16.dp.toPx())

                when (style) {
                    AlbumVisualizerStyle.RADIAL_BARS -> {
                        // Reference img1: symmetric 4-point diamond-peaked circular radial equalizer rays
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    RexColors.IceCyan.copy(alpha = (0.18f + bass * 0.28f).coerceIn(0.10f, 0.48f)),
                                    accentColor.copy(alpha = (0.12f + mid * 0.18f).coerceIn(0.06f, 0.30f)),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension * (0.50f + bass * 0.04f)
                            )
                        )
                        val barCount = 72
                        val bands = visualizerFrame.bands
                        val baseLen = 4.dp.toPx()
                        for (i in 0 until barCount) {
                            val angle = (i.toFloat() / barCount) * (2f * PI.toFloat()) - (PI.toFloat() / 2f)
                            // 4-point cardinal symmetry (peaks at N/E/S/W like img1!)
                            val quad = kotlin.math.abs(sin(angle * 2f + PI.toFloat() / 2f))
                            val cardinalEnvelope = 0.28f + 0.72f * (quad * quad * quad)
                            val mirroredIdx = if (i < barCount / 2) i else (barCount - 1 - i)
                            val bandIdx = ((mirroredIdx * bands.size) / (barCount / 2)).coerceIn(0, bands.lastIndex)
                            val bandEnergy = if (active) (bands[bandIdx] * intensity).coerceIn(0f, 1.4f) else 0f
                            val waveLevel = if (active) {
                                ((bandEnergy * 0.62f + bass * 0.42f + high * 0.10f) * cardinalEnvelope)
                                    .coerceIn(0.08f, 1.0f)
                            } else {
                                0.12f * cardinalEnvelope
                            }
                            val barLen = baseLen + maxOutward * 0.92f * waveLevel
                            val cosA = cos(angle)
                            val sinA = sin(angle)
                            val start = Offset(center.x + cosA * ringBase, center.y + sinA * ringBase)
                            val end = Offset(center.x + cosA * (ringBase + barLen), center.y + sinA * (ringBase + barLen))
                            drawLine(
                                color = RexColors.IceCyan.copy(alpha = (0.14f + waveLevel * 0.26f).coerceIn(0.08f, 0.44f)),
                                start = start,
                                end = end,
                                strokeWidth = 5.4.dp.toPx(),
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                brush = Brush.linearGradient(
                                    colors = listOf(accentColor, RexColors.IceCyan, Color.White.copy(alpha = 0.92f)),
                                    start = start,
                                    end = end
                                ),
                                start = start,
                                end = end,
                                strokeWidth = 2.6.dp.toPx(),
                                cap = StrokeCap.Round,
                                alpha = if (active) (0.55f + waveLevel * 0.45f).coerceIn(0.45f, 1f) else 0.40f
                            )
                        }
                        drawCircle(
                            color = RexColors.IceCyan.copy(alpha = (0.45f + bass * 0.40f).coerceIn(0.35f, 0.92f)),
                            radius = ringBase - 1.dp.toPx(),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }

                    AlbumVisualizerStyle.LAYERED_WAVES -> {
                        // Reference img2: 3 smooth layered fluid wave blobs orbiting circular album art
                        val layers = listOf(
                            Triple(0.95f, 0.36f, accentColor.copy(alpha = 0.38f)),
                            Triple(0.70f, 0.62f, RexColors.IceCyan.copy(alpha = 0.56f)),
                            Triple(0.40f, 0.88f, Color.White.copy(alpha = 0.92f))
                        )
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    RexColors.IceCyan.copy(alpha = (0.20f + bass * 0.30f).coerceIn(0.10f, 0.52f)),
                                    accentColor.copy(alpha = (0.10f + mid * 0.16f).coerceIn(0.05f, 0.28f)),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension * 0.52f
                            )
                        )
                        val steps = 96
                        val bands = visualizerFrame.bands
                        layers.forEachIndexed { layerIdx, (ampScale, baseAlpha, layerColor) ->
                            val path = Path()
                            val phaseShift = wavePhase * (if (layerIdx % 2 == 0) 1f else -1.25f) + layerIdx * 1.15f
                            val layerEnergy = when (layerIdx) {
                                0 -> bass * 0.72f + overall * 0.28f
                                1 -> bass * 0.48f + mid * 0.52f
                                else -> bass * 0.35f + high * 0.35f + mid * 0.30f
                            }.coerceIn(0f, 1.3f)
                            val baseLayerRadius = coverRadius + (6.dp.toPx() + (2 - layerIdx) * 6.dp.toPx())
                            val pts = Array(steps) { idx ->
                                val theta = (idx.toFloat() / steps) * (2f * PI.toFloat())
                                val bandIdx = (((idx * bands.size) / steps) % bands.size).coerceAtLeast(0)
                                val bVal = if (active) (bands[bandIdx] * intensity).coerceIn(0f, 1.2f) else 0f
                                val lobe =
                                    0.48f * kotlin.math.abs(sin(theta * 2f + phaseShift)) +
                                    0.32f * kotlin.math.abs(sin(theta * 3f - phaseShift * 0.8f)) +
                                    0.20f * kotlin.math.abs(cos(theta * 5f + phaseShift * 1.3f))
                                val extra = if (active) {
                                    maxOutward * 0.86f * ampScale * (0.28f + lobe * 0.72f) * (layerEnergy * 0.65f + bVal * 0.45f)
                                } else {
                                    maxOutward * 0.14f * ampScale * lobe
                                }
                                val r = (baseLayerRadius + extra).coerceAtMost(size.minDimension * 0.495f)
                                Offset(center.x + cos(theta) * r, center.y + sin(theta) * r)
                            }
                            path.moveTo(pts[0].x, pts[0].y)
                            for (idx in 0 until steps) {
                                val p1 = pts[idx]
                                val p2 = pts[(idx + 1) % steps]
                                val midPt = Offset((p1.x + p2.x) * 0.5f, (p1.y + p2.y) * 0.5f)
                                path.quadraticTo(p1.x, p1.y, midPt.x, midPt.y)
                            }
                            path.close()
                            drawPath(
                                path = path,
                                color = layerColor.copy(alpha = (baseAlpha * if (active) 1f else 0.62f).coerceIn(0.18f, 0.96f))
                            )
                        }
                    }

                    else -> Unit
                }
            }
        }

        Box(
            modifier = Modifier
                .size(artCardSize)
                .graphicsLayer {
                    scaleX = breatheScale
                    scaleY = breatheScale
                }
                .shadow(
                    elevation = glowElevation,
                    shape = artShape,
                    ambientColor = accentColor,
                    spotColor = RexColors.IceCyan
                )
                .let { mod ->
                    if (isCircular) {
                        mod
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.25f), CircleShape)
                            .border(BorderStroke(2.dp, Color.White.copy(alpha = 0.68f)), CircleShape)
                    } else {
                        mod.adaptiveLiquidGlass(
                            shape = RoundedCornerShape(28.dp),
                            tint = Color.Black.copy(alpha = 0.22f)
                        )
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            RexArtwork(
                artworkUri = artworkUri,
                title = title,
                size = if (isCircular) artCardSize else artCardSize - 6.dp,
                cornerRadius = if (isCircular) artCardSize else 26.dp
            )
        }
    }
}
