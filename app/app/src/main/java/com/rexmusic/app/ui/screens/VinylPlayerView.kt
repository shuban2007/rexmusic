package com.rexmusic.app.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.AutoDjLiveState
import com.rexmusic.app.domain.model.DeviceAudioProfile
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TransitionPhase
import com.rexmusic.app.ui.components.InlineMiniLyricsStrip
import com.rexmusic.app.ui.components.ClickableArtistNamesRow
import com.rexmusic.app.ui.components.PlaybackOriginBadge
import com.rexmusic.app.ui.components.RexLiquidSlider
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel
import com.rexmusic.app.ui.viewmodel.TrackDownloadActionState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Wraps the difference between consecutive polar angles around the platter center into `[-180, +180]`.
 */
internal fun normalizeAngleDeltaDeg(prevDeg: Float, nextDeg: Float): Float {
    var diff = nextDeg - prevDeg
    while (diff > 180f) diff -= 360f
    while (diff < -180f) diff += 360f
    return diff
}

/**
 * Converts cumulative clockwise (+) or counter-clockwise (-) vinyl platter rotation in degrees into
 * the scrubbed playback timestamp, clamped safely within `[0, durationMs]`.
 */
internal fun computeVinylScrubPositionMs(
    startPositionMs: Long,
    accumulatedDeltaDeg: Float,
    durationMs: Long,
    msPerFullRevolution: Long = 32_000L
): Long {
    if (durationMs <= 1L) return 0L
    val clampedDuration = durationMs.coerceAtLeast(1L)
    val effectiveRevMs = minOf(msPerFullRevolution, (clampedDuration / 2L).coerceAtLeast(8_000L))
    val offsetMs = ((accumulatedDeltaDeg / 360f) * effectiveRevMs.toFloat()).toLong()
    return (startPositionMs + offsetMs).coerceIn(0L, clampedDuration)
}

/**
 * Tactile Dieter Rams / Studio Vinyl Turntable Player Theme View.
 * Uses the user-supplied photographic brushed-chrome tonearm asset (`vinyl_tonearm.png`),
 * responsive coupled platter + tonearm geometry for both Portrait and Landscape,
 * clickable tonearm Play/Pause control, spinning 33⅓ RPM vinyl platter with spindle hub,
 * and generous hardware push-button transport controls.
 */
@Composable
fun VinylPlayerContent(
    track: Track?,
    uiState: PlaybackUiState,
    autoDjState: AutoDjLiveState,
    activeDeviceLabel: String,
    activeProfile: DeviceAudioProfile?,
    isLightTheme: Boolean,
    amoledPureBlack: Boolean = false,
    reducedMotion: Boolean,
    mediaVolumeFraction: Float,
    playbackViewModel: PlaybackViewModel,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
    onToggleMute: () -> Unit,
    onBack: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenAutoDj: () -> Unit,
    onOpenDeviceProfiles: () -> Unit,
    onShowQueue: () -> Unit,
    automixEnabled: Boolean = true,
    onArtistClick: (String) -> Unit = {},
    downloadState: TrackDownloadActionState = TrackDownloadActionState.AVAILABLE,
    onDownloadClick: () -> Unit = {}
) {
    val haptics = LocalHapticFeedback.current
    val durationMs = uiState.durationMs.coerceAtLeast(1L)
    val positionMs by playbackViewModel.positionMs.collectAsStateWithLifecycle()
    val karaokeModeEnabled by playbackViewModel.karaokeModeEnabled.collectAsStateWithLifecycle()

    // Smooth continuous turntable rotation preserving exact angle on pause and vinyl scrubbing
    var turntableAngle by remember { mutableFloatStateOf(0f) }
    var isPlatterScrubbing by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.isPlaying, track?.id, reducedMotion, isPlatterScrubbing) {
        if (!uiState.isPlaying || reducedMotion || isPlatterScrubbing) return@LaunchedEffect
        var lastNs = 0L
        while (true) {
            withFrameNanos { frameNs ->
                if (lastNs != 0L) {
                    val dtSec = ((frameNs - lastNs).coerceIn(0L, 64_000_000L)) / 1_000_000_000f
                    turntableAngle = (turntableAngle + dtSec * 22f) % 360f
                }
                lastNs = frameNs
            }
        }
    }

    val palette = remember(isLightTheme, amoledPureBlack) { vinylDeckPalette(isLightTheme, amoledPureBlack) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(palette.chassisTop, palette.chassisMid, palette.chassisBottom)))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        val isLandscape = maxWidth > maxHeight && maxWidth >= 540.dp

        val handleTogglePlayPause: () -> Unit = {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            playbackViewModel.togglePlayPause()
        }

        Column(modifier = Modifier.fillMaxSize()) {
            // Shared Full-Width Studio Header Bar in both Portrait and Landscape
            VinylTopChromeRow(
                palette = palette,
                compact = isLandscape,
                onBack = onBack,
                onOpenEqualizer = onOpenEqualizer,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = if (isLandscape) 0.dp else 4.dp)
            )

            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 22.dp, bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left Half: Coupled Full Turntable Platter + Photographic Clickable Tonearm + Mini Lyrics
                    Column(
                        modifier = Modifier
                            .weight(0.47f)
                            .fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            TurntableStage(
                                artworkUri = track?.artworkUri,
                                trackTitle = track?.title ?: "RexMusic",
                                isPlaying = uiState.isPlaying,
                                rotationDeg = turntableAngle,
                                positionMs = positionMs,
                                durationMs = durationMs,
                                isLightTheme = isLightTheme,
                                reducedMotion = reducedMotion,
                                isLandscape = true,
                                palette = palette,
                                onTonearmClick = handleTogglePlayPause,
                                onScrubStateChange = { isPlatterScrubbing = it },
                                onApplyVisualSpinDelta = { delta -> turntableAngle = (turntableAngle + delta) % 360f },
                                onScrubSeekTo = { target -> playbackViewModel.seekTo(target) }
                            )
                        }
                        InlineMiniLyricsStrip(
                            lyricsDocFlow = playbackViewModel.lyricsDocument,
                            positionFlow = playbackViewModel.positionMs,
                            durationMs = durationMs,
                            isPlaying = uiState.isPlaying,
                            trackId = track?.id ?: -1L,
                            isLightSurface = isLightTheme,
                            accentColor = palette.activeLedColor,
                            reducedMotion = reducedMotion,
                            karaokeModeEnabled = karaokeModeEnabled,
                            compact = true,
                            onOpenLyrics = onOpenLyrics,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                    }

                    // Right Half: Generously Sized Metadata + Tactile Keycaps + Seek/Volume
                    Box(
                        modifier = Modifier
                            .weight(0.53f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        VinylControlDeckSection(
                            track = track,
                            uiState = uiState,
                            autoDjState = autoDjState,
                            activeDeviceLabel = activeDeviceLabel,
                            activeProfile = activeProfile,
                            durationMs = durationMs,
                            mediaVolumeFraction = mediaVolumeFraction,
                            palette = palette,
                            compact = true,
                            positionFlow = playbackViewModel.positionMs,
                            onTogglePlayPause = handleTogglePlayPause,
                            onSkipPrevious = { playbackViewModel.skipPrevious() },
                            onSkipNext = { playbackViewModel.skipNext() },
                            onSeekTo = { playbackViewModel.seekTo(it) },
                            onToggleFavorite = { playbackViewModel.toggleCurrentFavorite() },
                            onToggleShuffle = { playbackViewModel.toggleShuffle() },
                            onCycleRepeat = { playbackViewModel.cycleRepeatMode() },
                            onVolumeChange = onVolumeChange,
                            onVolumeChangeFinished = onVolumeChangeFinished,
                            onToggleMute = onToggleMute,
                            onOpenLyrics = onOpenLyrics,
                            onOpenAutoDj = onOpenAutoDj,
                            onOpenDeviceProfiles = onOpenDeviceProfiles,
                            onShowQueue = onShowQueue,
                            automixEnabled = automixEnabled,
                            onArtistClick = onArtistClick,
                            downloadState = downloadState,
                            onDownloadClick = onDownloadClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            } else {
                // Iconic Portrait Vinyl Turntable Deck Layout
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    TurntableStage(
                        artworkUri = track?.artworkUri,
                        trackTitle = track?.title ?: "RexMusic",
                        isPlaying = uiState.isPlaying,
                        rotationDeg = turntableAngle,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        isLightTheme = isLightTheme,
                        reducedMotion = reducedMotion,
                        isLandscape = false,
                        palette = palette,
                        onTonearmClick = handleTogglePlayPause,
                        onScrubStateChange = { isPlatterScrubbing = it },
                        onApplyVisualSpinDelta = { delta -> turntableAngle = (turntableAngle + delta) % 360f },
                        onScrubSeekTo = { target -> playbackViewModel.seekTo(target) }
                    )
                }

                // Bottom Inline Glowing Karaoke Lyrics Line floating cleanly between vinyl platter and track title
                InlineMiniLyricsStrip(
                    lyricsDocFlow = playbackViewModel.lyricsDocument,
                    positionFlow = playbackViewModel.positionMs,
                    durationMs = durationMs,
                    isPlaying = uiState.isPlaying,
                    trackId = track?.id ?: -1L,
                    isLightSurface = isLightTheme,
                    accentColor = palette.activeLedColor,
                    reducedMotion = reducedMotion,
                    karaokeModeEnabled = karaokeModeEnabled,
                    compact = false,
                    onOpenLyrics = onOpenLyrics,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)
                )

                // Bottom Control Console sized comfortably to fill lower deck without empty wasteland
                VinylControlDeckSection(
                    track = track,
                    uiState = uiState,
                    autoDjState = autoDjState,
                    activeDeviceLabel = activeDeviceLabel,
                    activeProfile = activeProfile,
                    durationMs = durationMs,
                    mediaVolumeFraction = mediaVolumeFraction,
                    palette = palette,
                    compact = false,
                    positionFlow = playbackViewModel.positionMs,
                    onTogglePlayPause = handleTogglePlayPause,
                    onSkipPrevious = { playbackViewModel.skipPrevious() },
                    onSkipNext = { playbackViewModel.skipNext() },
                    onSeekTo = { playbackViewModel.seekTo(it) },
                    onToggleFavorite = { playbackViewModel.toggleCurrentFavorite() },
                    onToggleShuffle = { playbackViewModel.toggleShuffle() },
                    onCycleRepeat = { playbackViewModel.cycleRepeatMode() },
                    onVolumeChange = onVolumeChange,
                    onVolumeChangeFinished = onVolumeChangeFinished,
                    onToggleMute = onToggleMute,
                    onOpenLyrics = onOpenLyrics,
                    onOpenAutoDj = onOpenAutoDj,
                    onOpenDeviceProfiles = onOpenDeviceProfiles,
                    onShowQueue = onShowQueue,
                    automixEnabled = automixEnabled,
                    onArtistClick = onArtistClick,
                    downloadState = downloadState,
                    onDownloadClick = onDownloadClick,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 14.dp)
                )
            }
        }
    }
}

internal data class VinylDeckPalette(
    val isLight: Boolean,
    val chassisTop: Color,
    val chassisMid: Color,
    val chassisBottom: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val hardwareCapTop: Color,
    val hardwareCapBottom: Color,
    val hardwareCapBorderTop: Color,
    val hardwareCapBorderBottom: Color,
    val hardwareShadow: Color,
    val gimbalRecessBg: Color,
    val gimbalRecessStroke: Color,
    val activeLedColor: Color
)

internal fun vinylDeckPalette(isLight: Boolean, amoledPureBlack: Boolean = false): VinylDeckPalette = if (isLight) {
    VinylDeckPalette(
        isLight = true,
        chassisTop = Color(0xFFF6F4EF),
        chassisMid = Color(0xFFF1EFE9),
        chassisBottom = Color(0xFFE9E5DC),
        textPrimary = Color(0xFF1A1B1E),
        textSecondary = Color(0xFF6B6D73),
        hardwareCapTop = Color(0xFFF7F4EE),
        hardwareCapBottom = Color(0xFFE1DDD3),
        hardwareCapBorderTop = Color.White.copy(alpha = 0.94f),
        hardwareCapBorderBottom = Color(0xFFC0BAAE),
        hardwareShadow = Color(0xFF3E3B34).copy(alpha = 0.26f),
        gimbalRecessBg = Color(0xFFE8E4DC),
        gimbalRecessStroke = Color(0xFFCDC7BC),
        activeLedColor = Color(0xFFD9641E)
    )
} else if (amoledPureBlack) {
    VinylDeckPalette(
        isLight = false,
        chassisTop = Color(0xFF000000),
        chassisMid = Color(0xFF000000),
        chassisBottom = Color(0xFF000000),
        textPrimary = Color(0xFFF4F5F7),
        textSecondary = Color(0xFF9C9FA6),
        hardwareCapTop = Color(0xFF191B20),
        hardwareCapBottom = Color(0xFF0D0E11),
        hardwareCapBorderTop = Color.White.copy(alpha = 0.16f),
        hardwareCapBorderBottom = Color.Black.copy(alpha = 0.90f),
        hardwareShadow = Color.Black.copy(alpha = 0.85f),
        gimbalRecessBg = Color(0xFF090A0D),
        gimbalRecessStroke = Color(0xFF23262D),
        activeLedColor = Color(0xFF19D18B)
    )
} else {
    VinylDeckPalette(
        isLight = false,
        chassisTop = Color(0xFF2B2C2F),
        chassisMid = Color(0xFF242528),
        chassisBottom = Color(0xFF1D1E21),
        textPrimary = Color(0xFFF4F5F7),
        textSecondary = Color(0xFF9C9FA6),
        hardwareCapTop = Color(0xFF383A40),
        hardwareCapBottom = Color(0xFF26272C),
        hardwareCapBorderTop = Color.White.copy(alpha = 0.16f),
        hardwareCapBorderBottom = Color.Black.copy(alpha = 0.72f),
        hardwareShadow = Color.Black.copy(alpha = 0.62f),
        gimbalRecessBg = Color(0xFF212226),
        gimbalRecessStroke = Color(0xFF3A3C42),
        activeLedColor = Color(0xFF19D18B)
    )
}

@Composable
private fun VinylTopChromeRow(
    palette: VinylDeckPalette,
    compact: Boolean,
    onBack: () -> Unit,
    onOpenEqualizer: () -> Unit,
    modifier: Modifier = Modifier
) {
    val btnSize = if (compact) 38.dp else 46.dp
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(btnSize)) {
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "Collapse Player",
                tint = palette.textPrimary.copy(alpha = 0.84f),
                modifier = Modifier.size(if (compact) 28.dp else 32.dp)
            )
        }
        Text(
            text = "TURNTABLE",
            fontSize = if (compact) 11.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 2.4.sp,
            color = palette.textSecondary.copy(alpha = 0.78f)
        )
        IconButton(onClick = onOpenEqualizer, modifier = Modifier.size(btnSize)) {
            Icon(
                imageVector = Icons.Rounded.Equalizer,
                contentDescription = "Audio Lab DSP",
                tint = palette.textPrimary.copy(alpha = 0.84f),
                modifier = Modifier.size(if (compact) 22.dp else 25.dp)
            )
        }
    }
}

@Composable
internal fun TurntableStage(
    artworkUri: String?,
    trackTitle: String,
    isPlaying: Boolean,
    rotationDeg: Float,
    positionMs: Long,
    durationMs: Long,
    isLightTheme: Boolean,
    amoledPureBlack: Boolean = false,
    reducedMotion: Boolean,
    isLandscape: Boolean,
    palette: VinylDeckPalette,
    onTonearmClick: () -> Unit,
    onScrubStateChange: (Boolean) -> Unit,
    onApplyVisualSpinDelta: (Float) -> Unit,
    onScrubSeekTo: (Long) -> Unit
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val latestPositionMs by rememberUpdatedState(positionMs)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnScrubStateChange by rememberUpdatedState(onScrubStateChange)
    val latestOnVisualDelta by rememberUpdatedState(onApplyVisualSpinDelta)
    val latestOnScrubSeekTo by rememberUpdatedState(onScrubSeekTo)
    var activeScrubPreviewMs by remember { mutableStateOf<Long?>(null) }

    // Pivots +21 deg clockwise around gimbal center (0.5609, 0.2377) onto vinyl grooves when playing,
    // rests cleanly outside the record rim (-3.5 deg) when paused
    val tonearmSweepDeg by animateFloatAsState(
        targetValue = if (isPlaying) 21.0f else -3.5f,
        animationSpec = if (reducedMotion) {
            spring(stiffness = Spring.StiffnessHigh)
        } else {
            spring(dampingRatio = 0.72f, stiffness = 125f)
        },
        label = "tonearmNeedleDropAngle"
    )

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
    ) {
        val stageMaxW = maxWidth
        val stageMaxH = maxHeight

        // Coupled vinyl + tonearm sizing anchored mathematically from platter center (vinylCenterX, vinylCenterY)
        val platterDp: Dp
        val vinylLeftX: Dp
        if (isLandscape) {
            platterDp = minOf(stageMaxW / 1.18f, stageMaxH * 0.96f).coerceIn(210.dp, 380.dp)
            val coupledRigW = platterDp * 1.155f
            vinylLeftX = ((stageMaxW - coupledRigW) * 0.5f).coerceAtLeast(2.dp)
        } else {
            platterDp = minOf(stageMaxW * 0.98f, stageMaxH * 0.97f).coerceIn(240.dp, 430.dp)
            vinylLeftX = -(platterDp * 0.16f)
        }

        val radiusDp = platterDp * 0.5f
        val platterPx = with(density) { platterDp.toPx() }
        val vinylCenterX = vinylLeftX + radiusDp
        val vinylCenterY = stageMaxH * 0.5f
        val vinylTopY = vinylCenterY - radiusDp
        val centerLabelDp = platterDp * 0.465f

        // Calibrated from cropped Vinyl_Tonearm.png (aspect w/h = 0.1715, gimbal center = (0.5609, 0.2377))
        val armHeightDp = platterDp * 0.87f
        val armWidthDp = armHeightDp * 0.1715f
        val gimbalPivotX = vinylCenterX + radiusDp * 1.13f
        val gimbalPivotY = vinylCenterY - radiusDp * 0.58f
        val armLeftX = gimbalPivotX - armWidthDp * 0.5609f
        val armTopY = gimbalPivotY - armHeightDp * 0.2377f

        val mountBossDp = platterDp * 0.215f
        val restPostX = gimbalPivotX + radiusDp * 0.04f
        val restPostY = gimbalPivotY + radiusDp * 1.18f

        // 1) Spinning Interactive Vinyl Platter + Concentric Grooves + Center Artwork Label + Metallic Spindle
        Box(
            modifier = Modifier
                .offset(x = vinylLeftX, y = vinylTopY)
                .size(platterDp)
                .pointerInput(Unit) {
                    val minEngageRadiusPx = minOf(size.width, size.height) * 0.06f
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val startRadius = hypot(down.position.x - cx, down.position.y - cy)
                        if (startRadius < minEngageRadiusPx) return@awaitEachGesture

                        var prevAngleDeg = Math.toDegrees(
                            atan2((down.position.y - cy).toDouble(), (down.position.x - cx).toDouble())
                        ).toFloat()
                        var accumulatedDeg = 0f
                        var hapticBucket = 0
                        var scrubStarted = false
                        val startPosMs = latestPositionMs
                        val trackDurMs = latestDurationMs
                        var latestTargetMs = startPosMs

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val active = event.changes.firstOrNull { it.pressed } ?: break
                                val dx = active.position.x - cx
                                val dy = active.position.y - cy
                                val radiusNow = hypot(dx, dy)
                                if (radiusNow >= minEngageRadiusPx) {
                                    val curAngleDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
                                    val stepDelta = normalizeAngleDeltaDeg(prevAngleDeg, curAngleDeg)
                                    prevAngleDeg = curAngleDeg
                                    accumulatedDeg += stepDelta

                                    if (!scrubStarted && abs(accumulatedDeg) >= 3.5f) {
                                        scrubStarted = true
                                        latestOnScrubStateChange(true)
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }

                                    if (scrubStarted) {
                                        latestOnVisualDelta(stepDelta)
                                        latestTargetMs = computeVinylScrubPositionMs(
                                            startPositionMs = startPosMs,
                                            accumulatedDeltaDeg = accumulatedDeg,
                                            durationMs = trackDurMs
                                        )
                                        activeScrubPreviewMs = latestTargetMs
                                        val nextBucket = (accumulatedDeg / 24f).toInt()
                                        if (nextBucket != hapticBucket) {
                                            hapticBucket = nextBucket
                                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        }
                                        active.consume()
                                    }
                                }
                            }
                        } finally {
                            if (scrubStarted) {
                                if (trackDurMs > 1L) {
                                    latestOnScrubSeekTo(latestTargetMs)
                                }
                                activeScrubPreviewMs = null
                                latestOnScrubStateChange(false)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val r = size.minDimension * 0.485f

                // Platter cast shadow on matte studio chassis
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = if (isLightTheme) 0.25f else 0.58f),
                            Color.Black.copy(alpha = if (isLightTheme) 0.12f else 0.28f),
                            Color.Transparent
                        ),
                        center = Offset(cx + platterPx * 0.015f, cy + platterPx * 0.040f),
                        radius = r * 1.08f
                    ),
                    center = Offset(cx + platterPx * 0.015f, cy + platterPx * 0.040f),
                    radius = r * 1.08f
                )

                // Outer dark glossy vinyl record base
                drawCircle(
                    color = Color(0xFF090A0C),
                    radius = r,
                    center = Offset(cx, cy)
                )

                // Subtle outer rim chamfer highlight
                drawCircle(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = if (isLightTheme) 0.22f else 0.15f),
                            Color.Transparent,
                            Color.Black.copy(alpha = 0.62f)
                        )
                    ),
                    radius = r,
                    center = Offset(cx, cy),
                    style = Stroke(width = 2.5f)
                )

                // Realistic concentric micro-grooves + track bands
                val innerStart = 0.495f
                val outerEnd = 0.975f
                val ringCount = 56
                for (i in 0..ringCount) {
                    val frac = innerStart + (outerEnd - innerStart) * (i.toFloat() / ringCount)
                    val isBandGap = i == 14 || i == 31 || i == 46
                    val alpha = if (isBandGap) 0.02f else if (i % 2 == 0) 0.09f else 0.045f
                    drawCircle(
                        color = Color.White.copy(alpha = alpha),
                        radius = r * frac,
                        center = Offset(cx, cy),
                        style = Stroke(width = if (isBandGap) 2.2f else 0.9f)
                    )
                }

                // Smooth inner deadwax shine ring surrounding artwork label
                drawCircle(
                    brush = Brush.radialGradient(
                        0.46f to Color.Transparent,
                        0.50f to Color(0xFF17181B),
                        0.55f to Color(0xFF0A0B0D),
                        center = Offset(cx, cy),
                        radius = r
                    ),
                    radius = r * 0.56f,
                    center = Offset(cx, cy)
                )

                // Iconic diagonal two-lobed studio lacquer sheen highlight
                drawCircle(
                    brush = Brush.sweepGradient(
                        0.00f to Color.Transparent,
                        0.08f to Color.White.copy(alpha = 0.13f),
                        0.18f to Color.White.copy(alpha = 0.04f),
                        0.30f to Color.Transparent,
                        0.52f to Color.Transparent,
                        0.60f to Color.White.copy(alpha = 0.14f),
                        0.70f to Color.White.copy(alpha = 0.04f),
                        0.84f to Color.Transparent,
                        1.00f to Color.Transparent,
                        center = Offset(cx, cy)
                    ),
                    radius = r * 0.985f,
                    center = Offset(cx, cy)
                )
            }

            // Rotating Circular Album Artwork Center Label + Chrome Center Spindle
            Box(
                modifier = Modifier
                    .size(centerLabelDp)
                    .graphicsLayer {
                        rotationZ = rotationDeg
                    }
                    .clip(CircleShape)
                    .background(if (isLightTheme) Color(0xFFD5D1C8) else Color(0xFF1A1B1E))
                    .border(
                        width = 2.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                Color.White.copy(alpha = 0.50f),
                                Color.White.copy(alpha = 0.14f)
                            )
                        ),
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = trackTitle,
                    tint = if (isLightTheme) Color(0xFF565960) else Color.White.copy(alpha = 0.65f),
                    modifier = Modifier.size(centerLabelDp * 0.36f)
                )
                if (!artworkUri.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(artworkUri)
                            .crossfade(true)
                            .build(),
                        contentDescription = trackTitle,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                // Inner label paper border sheen
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(1.dp, Color.Black.copy(alpha = 0.28f), CircleShape)
                )
                // Machined chrome spindle cap
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(Color(0xFFF6F7FA), Color(0xFF8C9099), Color(0xFF282A2F))
                            )
                        )
                        .border(0.8.dp, Color.Black.copy(alpha = 0.55f), CircleShape)
                )
            }
        }

        // 2) Stationary Recessed Tonearm Plinth Base + Arm Rest Stand under Gimbal
        Box(
            modifier = Modifier
                .offset(x = gimbalPivotX - mountBossDp * 0.5f, y = gimbalPivotY - mountBossDp * 0.5f)
                .size(mountBossDp)
                .clip(CircleShape)
                .background(palette.gimbalRecessBg)
                .border(1.2.dp, palette.gimbalRecessStroke, CircleShape)
        )
        Box(
            modifier = Modifier
                .offset(x = restPostX - 6.dp, y = restPostY - 6.dp)
                .size(12.dp)
                .clip(CircleShape)
                .background(palette.gimbalRecessBg)
                .border(1.dp, palette.gimbalRecessStroke, CircleShape)
        )

        // 3) Clickable Photographic Chrome S-Tonearm (`R.drawable.vinyl_tonearm`)
        //    Generous tap region covers both the rest position and swept playing position over vinyl
        val hitLeftPad = 48.dp
        val hitRightPad = 14.dp
        val hitVertPad = 8.dp
        Box(
            modifier = Modifier
                .offset(x = armLeftX - hitLeftPad, y = armTopY - hitVertPad)
                .size(armWidthDp + hitLeftPad + hitRightPad, armHeightDp + hitVertPad * 2)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClickLabel = if (isPlaying) "Lift tonearm to pause" else "Drop tonearm to play",
                    onClick = onTonearmClick
                )
        ) {
            // Rotated silhouette drop shadow directly underneath arm assembly
            Image(
                painter = painterResource(R.drawable.vinyl_tonearm),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                colorFilter = ColorFilter.tint(
                    Color.Black.copy(alpha = if (isLightTheme) 0.22f else 0.44f),
                    BlendMode.SrcIn
                ),
                modifier = Modifier
                    .offset(x = hitLeftPad + 4.dp, y = hitVertPad + 6.dp)
                    .size(armWidthDp, armHeightDp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.5609f, 0.2377f)
                        rotationZ = tonearmSweepDeg
                    }
                    .alpha(0.72f)
            )

            // Crisp Brushed Chrome Turntable Tonearm PNG pivoting cleanly around gimbal center
            Image(
                painter = painterResource(R.drawable.vinyl_tonearm),
                contentDescription = if (isPlaying) "Tonearm playing, tap to pause" else "Tonearm parked, tap to play",
                contentScale = ContentScale.FillBounds,
                modifier = Modifier
                    .offset(x = hitLeftPad, y = hitVertPad)
                    .size(armWidthDp, armHeightDp)
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0.5609f, 0.2377f)
                        rotationZ = tonearmSweepDeg
                    }
            )
        }

        // 4) Live Vinyl Scrub HUD badge while rotating platter with finger
        val previewMs = activeScrubPreviewMs
        if (previewMs != null && durationMs > 1L) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.78f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.26f), RoundedCornerShape(50))
                    .padding(horizontal = 14.dp, vertical = 6.dp)
            ) {
                Text(
                    text = "${formatDurationMs(previewMs)} / ${formatDurationMs(durationMs)}",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White
                )
            }
        }
    }
}

@Composable
private fun VinylControlDeckSection(
    track: Track?,
    uiState: PlaybackUiState,
    autoDjState: AutoDjLiveState,
    activeDeviceLabel: String,
    activeProfile: DeviceAudioProfile?,
    durationMs: Long,
    mediaVolumeFraction: Float,
    palette: VinylDeckPalette,
    compact: Boolean,
    positionFlow: StateFlow<Long>,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onVolumeChange: (Float) -> Unit,
    onVolumeChangeFinished: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenLyrics: () -> Unit,
    onOpenAutoDj: () -> Unit,
    onOpenDeviceProfiles: () -> Unit,
    onShowQueue: () -> Unit,
    modifier: Modifier = Modifier,
    automixEnabled: Boolean = true,
    onArtistClick: (String) -> Unit = {},
    downloadState: TrackDownloadActionState = TrackDownloadActionState.AVAILABLE,
    onDownloadClick: () -> Unit = {}
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 18.dp)
    ) {
        // Left-aligned Bold Title & Artist + Generously Sized Quick Action Icons
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = track?.title ?: "No Track Selected",
                    fontSize = if (compact) 24.sp else 26.sp,
                    lineHeight = if (compact) 28.sp else 31.sp,
                    fontWeight = FontWeight.Bold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (track != null) {
                    ClickableArtistNamesRow(
                        rawArtist = track.artist,
                        textColor = palette.textSecondary,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = if (compact) 15.sp else 16.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        onArtistClick = onArtistClick,
                        trailingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Open Artist Page",
                                tint = palette.textSecondary.copy(alpha = 0.72f),
                                modifier = Modifier.size(if (compact) 17.dp else 19.dp)
                            )
                        }
                    )
                } else {
                    Text(
                        text = "Select a track from Library",
                        fontSize = if (compact) 15.sp else 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (track != null && !track.isOnlineStream) {
                    Spacer(Modifier.height(2.dp))
                    PlaybackOriginBadge(
                        origin = uiState.playbackOrigin,
                        detailLabel = uiState.streamSourceLabel,
                        isBuffering = uiState.isBuffering
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val iconButtonSize = if (automixEnabled) 35.dp else 40.dp
                val iconGlyphSize = if (automixEnabled) 20.dp else 22.dp
                AnimatedVisibility(
                    visible = automixEnabled,
                    enter = fadeIn() + scaleIn(initialScale = 0.8f),
                    exit = fadeOut() + scaleOut(targetScale = 0.8f)
                ) {
                    val isCrossfading = autoDjState.phase == TransitionPhase.CROSSFADING
                    IconButton(
                        onClick = onOpenAutoDj,
                        modifier = Modifier.size(iconButtonSize)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = "Auto Mix / Auto DJ",
                            tint = when {
                                isCrossfading -> Color(0xFF10B981)
                                autoDjState.nextRecommendedTrack != null -> palette.activeLedColor
                                else -> palette.textSecondary
                            },
                            modifier = Modifier.size(iconGlyphSize)
                        )
                    }
                }
                if (track != null) {
                    IconButton(
                        onClick = onDownloadClick,
                        modifier = Modifier.size(iconButtonSize)
                    ) {
                        when (downloadState) {
                            TrackDownloadActionState.QUEUED_OR_DOWNLOADING -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = palette.activeLedColor
                                )
                            }
                            TrackDownloadActionState.DOWNLOADED -> {
                                Icon(
                                    imageVector = Icons.Rounded.DownloadDone,
                                    contentDescription = "Downloaded",
                                    tint = Color(0xFF10B981).copy(alpha = 0.86f),
                                    modifier = Modifier.size(iconGlyphSize)
                                )
                            }
                            TrackDownloadActionState.AVAILABLE -> {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Download Song",
                                    tint = palette.textSecondary,
                                    modifier = Modifier.size(iconGlyphSize)
                                )
                            }
                        }
                    }
                }
                IconButton(onClick = onToggleFavorite, modifier = Modifier.size(iconButtonSize)) {
                    Icon(
                        imageVector = if (track?.isFavorite == true) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "Favorite",
                        tint = if (track?.isFavorite == true) Color(0xFFD9385A) else palette.textSecondary,
                        modifier = Modifier.size(iconGlyphSize)
                    )
                }
                IconButton(onClick = onOpenLyrics, modifier = Modifier.size(iconButtonSize)) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = "Lyrics",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(iconGlyphSize)
                    )
                }
                IconButton(onClick = onShowQueue, modifier = Modifier.size(iconButtonSize)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                        contentDescription = "Queue",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(if (automixEnabled) 23.dp else 25.dp)
                    )
                }
            }
        }

        // Tactile Studio Hardware Rocker Push-Buttons: Substantial PLAY/PAUSE left, PREV + NEXT right
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = if (compact) 2.dp else 4.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            VinylHardwarePushButton(
                capWidth = if (compact) 88.dp else 102.dp,
                capHeight = if (compact) 36.dp else 42.dp,
                labelText = if (uiState.isPlaying) "PAUSE" else "PLAY",
                labelIcon = null,
                showLedPip = true,
                palette = palette,
                isActive = uiState.isPlaying,
                onClick = onTogglePlayPause
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(if (compact) 14.dp else 18.dp),
                verticalAlignment = Alignment.Top
            ) {
                VinylHardwarePushButton(
                    capWidth = if (compact) 66.dp else 76.dp,
                    capHeight = if (compact) 36.dp else 42.dp,
                    labelText = null,
                    labelIcon = Icons.Rounded.SkipPrevious,
                    showLedPip = false,
                    palette = palette,
                    isActive = false,
                    onClick = onSkipPrevious
                )
                VinylHardwarePushButton(
                    capWidth = if (compact) 66.dp else 76.dp,
                    capHeight = if (compact) 36.dp else 42.dp,
                    labelText = null,
                    labelIcon = Icons.Rounded.SkipNext,
                    showLedPip = false,
                    palette = palette,
                    isActive = false,
                    onClick = onSkipNext
                )
            }
        }

        // Tactile Slim Timeline Bar (supports tapping right time 3:10 <-> -1:04)
        VinylTimelineStrip(
            positionFlow = positionFlow,
            durationMs = durationMs,
            palette = palette,
            onSeekTo = onSeekTo
        )

        // Minimal Bottom Utility Bar: Shuffle • Mute • Volume Slider • Repeat • Device/Mix
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = onToggleShuffle, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (uiState.shuffleEnabled) palette.textPrimary else palette.textSecondary.copy(alpha = 0.72f),
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(onClick = onToggleMute, modifier = Modifier.size(38.dp)) {
                val volIcon = when {
                    mediaVolumeFraction <= 0.01f -> Icons.AutoMirrored.Rounded.VolumeOff
                    mediaVolumeFraction < 0.45f -> Icons.AutoMirrored.Rounded.VolumeDown
                    else -> Icons.AutoMirrored.Rounded.VolumeUp
                }
                Icon(
                    imageVector = volIcon,
                    contentDescription = "Mute / Unmute",
                    tint = palette.textSecondary,
                    modifier = Modifier.size(21.dp)
                )
            }

            RexLiquidSlider(
                value = mediaVolumeFraction,
                onValueChange = onVolumeChange,
                onValueChangeFinished = onVolumeChangeFinished,
                activeColor = palette.textPrimary,
                trackColor = palette.textSecondary.copy(alpha = 0.24f),
                modifier = Modifier.weight(1f)
            )

            IconButton(onClick = onCycleRepeat, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = if (uiState.repeatMode == RepeatMode.ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                    contentDescription = "Repeat",
                    tint = if (uiState.repeatMode != RepeatMode.OFF) palette.textPrimary else palette.textSecondary.copy(alpha = 0.72f),
                    modifier = Modifier.size(22.dp)
                )
            }

            IconButton(
                onClick = if (autoDjState.phase == TransitionPhase.CROSSFADING) onOpenAutoDj else onOpenDeviceProfiles,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = if (autoDjState.phase == TransitionPhase.CROSSFADING) Icons.Rounded.AutoAwesome else Icons.Rounded.Headphones,
                    contentDescription = activeDeviceLabel,
                    tint = if (autoDjState.phase == TransitionPhase.CROSSFADING) Color(0xFF0E8F63) else palette.textSecondary,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
private fun VinylHardwarePushButton(
    capWidth: Dp,
    capHeight: Dp,
    labelText: String?,
    labelIcon: ImageVector?,
    showLedPip: Boolean,
    palette: VinylDeckPalette,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val haptics = LocalHapticFeedback.current
    val depressOffset by animateDpAsState(
        targetValue = if (pressed) 2.5.dp else 0.dp,
        label = "hardwareCapDepress"
    )
    val shadowElev by animateDpAsState(
        targetValue = if (pressed) 2.dp else 10.dp,
        label = "hardwareCapShadow"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            role = Role.Button
        ) {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
    ) {
        Box(
            modifier = Modifier
                .offset { IntOffset(0, depressOffset.roundToPx()) }
                .size(width = capWidth, height = capHeight)
                .shadow(
                    elevation = shadowElev,
                    shape = RoundedCornerShape(50),
                    ambientColor = palette.hardwareShadow,
                    spotColor = palette.hardwareShadow
                )
                .clip(RoundedCornerShape(50))
                .background(
                    Brush.verticalGradient(
                        listOf(palette.hardwareCapTop, palette.hardwareCapBottom)
                    )
                )
                .border(
                    width = 1.15.dp,
                    brush = Brush.verticalGradient(
                        listOf(palette.hardwareCapBorderTop, palette.hardwareCapBorderBottom)
                    ),
                    shape = RoundedCornerShape(50)
                ),
            contentAlignment = Alignment.Center
        ) {
            // Subtle tactile recessed top crease + hardware indicator LED pip on Play/Pause keycap
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.58f)
                    .height(2.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.textSecondary.copy(alpha = 0.14f))
            )
            if (showLedPip) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 12.dp)
                        .size(5.5.dp)
                        .clip(CircleShape)
                        .background(
                            if (isActive) palette.activeLedColor
                            else palette.textSecondary.copy(alpha = 0.28f)
                        )
                )
            }
        }

        if (labelText != null) {
            Text(
                text = labelText,
                fontSize = 12.5.sp,
                letterSpacing = 1.6.sp,
                fontWeight = if (isActive) FontWeight.Bold else FontWeight.SemiBold,
                color = palette.textPrimary.copy(alpha = if (isActive) 0.96f else 0.80f)
            )
        } else if (labelIcon != null) {
            Icon(
                imageVector = labelIcon,
                contentDescription = null,
                tint = palette.textPrimary.copy(alpha = 0.88f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun VinylTimelineStrip(
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    palette: VinylDeckPalette,
    onSeekTo: (Long) -> Unit
) {
    val positionMs by positionFlow.collectAsStateWithLifecycle()
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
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
            activeColor = palette.textPrimary,
            trackColor = palette.textSecondary.copy(alpha = 0.24f),
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val shownPos = if (isScrubbing) (scrubFraction * durationMs).toLong() else positionMs
            val safeTotal = durationMs.coerceAtLeast(0L)
            val rightLabel = if (showRemainingTime) {
                "-${formatDurationMs((safeTotal - shownPos).coerceAtLeast(0L))}"
            } else {
                formatDurationMs(safeTotal)
            }
            Text(
                text = formatDurationMs(shownPos),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textSecondary,
                modifier = Modifier.padding(vertical = 2.dp)
            )
            Text(
                text = rightLabel,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary.copy(alpha = 0.88f),
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { showRemainingTime = !showRemainingTime }
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}
