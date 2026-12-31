package com.rexmusic.app.ui.screens

import android.content.res.Configuration
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode as AnimRepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.isRenderEffectSupported
import com.kyant.shapes.Capsule
import com.rexmusic.app.data.lyrics.LrcParser
import com.rexmusic.app.data.lyrics.LyricsSyncValidator
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.LyricLine
import com.rexmusic.app.domain.model.LyricsProviderPreference
import com.rexmusic.app.domain.model.LyricsSource
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun LyricsScreen(
    playbackViewModel: PlaybackViewModel,
    largeFont: Boolean,
    karaokeModeEnabled: Boolean = true,
    onBack: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val uiState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val lyricsDoc by playbackViewModel.lyricsDocument.collectAsStateWithLifecycle()
    val isFetching by playbackViewModel.isFetchingLyrics.collectAsStateWithLifecycle()
    val lyricsProvider by playbackViewModel.lyricsProvider.collectAsStateWithLifecycle()
    val isYouTubeConnected by playbackViewModel.isYouTubeConnected.collectAsStateWithLifecycle()
    val activeOnlineSource by playbackViewModel.activeOnlineSource.collectAsStateWithLifecycle()
    val liveKaraokeMode by playbackViewModel.karaokeModeEnabled.collectAsStateWithLifecycle()
    val positionMs by playbackViewModel.positionMs.collectAsStateWithLifecycle()
    val effectiveKaraokeEnabled = liveKaraokeMode && karaokeModeEnabled

    val isLightLyrics = (env.isVinylStudio || env.isMaterial3) && env.isLightTheme
    val headerPrimaryInk = if (isLightLyrics) LIGHT_LYRICS_INK else Color.White
    val headerSecondaryInk = if (isLightLyrics) LIGHT_LYRICS_SECONDARY_INK else RexColors.TextSecondary
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    var showEditLrcDialog by remember { mutableStateOf(false) }
    var customLrcInput by remember { mutableStateOf("") }

    val track = uiState.currentTrack
    val context = LocalContext.current
    val isSpotifySession = activeOnlineSource == "SPOTIFY" || track?.isSpotifyStream == true

    val hasVerifiedSync = remember(lyricsDoc, uiState.durationMs) {
        LyricsSyncValidator.isVerifiedSynced(lyricsDoc, uiState.durationMs)
    }

    val effectiveLines = remember(lyricsDoc, hasVerifiedSync) {
        val doc = lyricsDoc
        if (doc != null && hasVerifiedSync && doc.lines.isNotEmpty()) {
            doc.lines
        } else {
            emptyList()
        }
    }

    val plainLyricsForDisplay = remember(lyricsDoc, hasVerifiedSync) {
        val doc = lyricsDoc
        when {
            doc == null || hasVerifiedSync -> null
            !doc.plainLyrics.isNullOrBlank() -> doc.plainLyrics
            doc.lines.isNotEmpty() -> doc.lines.joinToString("\n") { it.text }
            else -> null
        }
    }

    val sourceBadge = when {
        lyricsDoc == null -> ""
        lyricsDoc!!.source == LyricsSource.SPOTIFY_MATCHED && hasVerifiedSync ->
            "Spotify Lyrics • Word Karaoke"
        lyricsDoc!!.source == LyricsSource.SPOTIFY_MATCHED && !plainLyricsForDisplay.isNullOrBlank() ->
            "Spotify Lyrics • Unsynced"
        lyricsDoc!!.source == LyricsSource.YOUTUBE_MUSIC && hasVerifiedSync ->
            "YouTube Music • Word Karaoke"
        lyricsDoc!!.source == LyricsSource.YOUTUBE_MUSIC && !plainLyricsForDisplay.isNullOrBlank() ->
            "YouTube Music • Unsynced Lyrics"
        hasVerifiedSync && !lyricsDoc!!.isWordTimingEstimated -> "Enhanced LRC • Word-Synced"
        hasVerifiedSync && lyricsDoc!!.source == LyricsSource.SIDECAR_LRC -> "Local .LRC • Estimated Word Timing"
        hasVerifiedSync && lyricsDoc!!.source == LyricsSource.LRCLIB -> "LRCLIB • Word Karaoke"
        hasVerifiedSync -> "${lyricsDoc!!.source.name} • Word Karaoke"
        !plainLyricsForDisplay.isNullOrBlank() && lyricsDoc!!.source == LyricsSource.LRCLIB ->
            "LRCLIB • Unsynced Lyrics"
        !plainLyricsForDisplay.isNullOrBlank() -> "Unsynced Lyrics (${lyricsDoc!!.source.name})"
        else -> "No Lyrics Found"
    }

    if (env.isVinylStudio && track != null) {
        val vinylPalette = remember(env.isLightTheme, env.amoledPureBlack) {
            vinylDeckPalette(env.isLightTheme, env.amoledPureBlack)
        }
        var lyricsTurntableAngle by remember { mutableFloatStateOf(0f) }
        var isLyricsScrubbing by remember { mutableStateOf(false) }
        LaunchedEffect(uiState.isPlaying, track.id, env.reducedMotion, isLyricsScrubbing, isLandscape) {
            if (!isLandscape || !uiState.isPlaying || env.reducedMotion || isLyricsScrubbing) return@LaunchedEffect
            var lastNs = 0L
            while (true) {
                withFrameNanos { frameNs ->
                    if (lastNs != 0L) {
                        val dtSec = ((frameNs - lastNs).coerceIn(0L, 64_000_000L)) / 1_000_000_000f
                        lyricsTurntableAngle = (lyricsTurntableAngle + dtSec * 22f) % 360f
                    }
                    lastNs = frameNs
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(vinylPalette.chassisTop, vinylPalette.chassisMid, vinylPalette.chassisBottom)
                    )
                )
        ) {
            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = vinylPalette.textPrimary)
                            }
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = vinylPalette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            TurntableStage(
                                artworkUri = track.artworkUri,
                                trackTitle = track.title,
                                isPlaying = uiState.isPlaying,
                                rotationDeg = lyricsTurntableAngle,
                                positionMs = positionMs,
                                durationMs = uiState.durationMs.coerceAtLeast(1L),
                                isLightTheme = env.isLightTheme,
                                reducedMotion = env.reducedMotion,
                                isLandscape = true,
                                palette = vinylPalette,
                                onTonearmClick = { playbackViewModel.togglePlayPause() },
                                onScrubStateChange = { isLyricsScrubbing = it },
                                onApplyVisualSpinDelta = { d -> lyricsTurntableAngle = (lyricsTurntableAngle + d) % 360f },
                                onScrubSeekTo = playbackViewModel::seekTo
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                            Text(track.artist, style = MaterialTheme.typography.bodySmall, color = vinylPalette.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (sourceBadge.isNotEmpty()) {
                                Text(sourceBadge, style = MaterialTheme.typography.labelSmall, color = RexColors.EmeraldGlow, maxLines = 1)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { playbackViewModel.skipPrevious() }) {
                                    Icon(Icons.Rounded.SkipPrevious, "Previous", tint = vinylPalette.textPrimary)
                                }
                                IconButton(onClick = { playbackViewModel.togglePlayPause() }) {
                                    Icon(if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play/Pause", tint = vinylPalette.textPrimary, modifier = Modifier.size(30.dp))
                                }
                                IconButton(onClick = { playbackViewModel.skipNext() }) {
                                    Icon(Icons.Rounded.SkipNext, "Next", tint = vinylPalette.textPrimary)
                                }
                            }
                        }
                    }
                    Box(modifier = Modifier.weight(0.58f).fillMaxHeight()) {
                        KaraokeLyricsBody(
                            lines = effectiveLines,
                            plainLyrics = plainLyricsForDisplay,
                            isLoading = isFetching,
                            positionFlow = playbackViewModel.positionMs,
                            largeFont = largeFont,
                            karaokeModeEnabled = effectiveKaraokeEnabled && hasVerifiedSync,
                            reducedMotion = env.reducedMotion,
                            onSeekToMs = playbackViewModel::seekTo,
                            onRetryFetch = playbackViewModel::refreshLyrics,
                            onOpenPasteLrc = { customLrcInput = ""; showEditLrcDialog = true }
                        )
                        LyricsProviderMenuButton(
                            selectedProvider = lyricsProvider,
                            isYouTubeConnected = isYouTubeConnected,
                            isSpotifySession = isSpotifySession,
                            karaokeEnabled = liveKaraokeMode,
                            isLightSurface = env.isLightTheme,
                            onToggleKaraoke = playbackViewModel::setKaraokeModeEnabled,
                            onSelectProvider = playbackViewModel::setLyricsProvider,
                            onRefreshLyrics = playbackViewModel::refreshLyrics,
                            onOpenPasteLrc = { customLrcInput = ""; showEditLrcDialog = true },
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 4.dp)
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = vinylPalette.textPrimary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(track.title, style = MaterialTheme.typography.titleMedium, color = vinylPalette.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                text = listOfNotNull(track.artist, sourceBadge.takeIf { it.isNotEmpty() }).joinToString(" • "),
                                style = MaterialTheme.typography.labelSmall,
                                color = vinylPalette.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        LyricsProviderMenuButton(
                            selectedProvider = lyricsProvider,
                            isYouTubeConnected = isYouTubeConnected,
                            isSpotifySession = isSpotifySession,
                            karaokeEnabled = liveKaraokeMode,
                            isLightSurface = env.isLightTheme,
                            onToggleKaraoke = playbackViewModel::setKaraokeModeEnabled,
                            onSelectProvider = playbackViewModel::setLyricsProvider,
                            onRefreshLyrics = playbackViewModel::refreshLyrics,
                            onOpenPasteLrc = { customLrcInput = ""; showEditLrcDialog = true }
                        )
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        KaraokeLyricsBody(
                            lines = effectiveLines,
                            plainLyrics = plainLyricsForDisplay,
                            isLoading = isFetching,
                            positionFlow = playbackViewModel.positionMs,
                            largeFont = largeFont,
                            karaokeModeEnabled = effectiveKaraokeEnabled && hasVerifiedSync,
                            reducedMotion = env.reducedMotion,
                            onSeekToMs = playbackViewModel::seekTo,
                            onRetryFetch = playbackViewModel::refreshLyrics,
                            onOpenPasteLrc = { customLrcInput = ""; showEditLrcDialog = true }
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { playbackViewModel.skipPrevious() }) {
                            Icon(Icons.Rounded.SkipPrevious, "Previous", tint = vinylPalette.textPrimary)
                        }
                        Spacer(Modifier.width(14.dp))
                        IconButton(onClick = { playbackViewModel.togglePlayPause() }) {
                            Icon(
                                if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                "Play/Pause",
                                tint = vinylPalette.textPrimary,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        IconButton(onClick = { playbackViewModel.skipNext() }) {
                            Icon(Icons.Rounded.SkipNext, "Next", tint = vinylPalette.textPrimary)
                        }
                    }
                }
            }
        }
    } else {
        val lyricsBackdrop = rememberLayerBackdrop()
        val lyricsHaze = rememberHazeState()
        val lyricsEnv = remember(env, lyricsBackdrop, lyricsHaze) {
            if (env.isLiquidGlass) {
                env.copy(
                    ambientBackdrop = lyricsBackdrop,
                    overlayBackdrop = lyricsBackdrop,
                    overlayHazeState = lyricsHaze
                )
            } else {
                env
            }
        }
        val supportsRenderEffect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isRenderEffectSupported()
        val lyricsCaptureModifier = if (!env.isLiquidGlass) {
            Modifier
        } else {
            when (env.quality) {
                LiquidGlassQuality.FULL_REFRACTION -> Modifier.layerBackdrop(lyricsBackdrop)
                LiquidGlassQuality.FROSTED,
                LiquidGlassQuality.PERFORMANCE -> if (supportsRenderEffect) Modifier.hazeSource(lyricsHaze) else Modifier
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    when {
                        env.isMaterial3 -> MaterialTheme.colorScheme.background
                        env.amoledPureBlack -> Color.Black
                        else -> Color(0xFF040710)
                    }
                )
        ) {
            // Layer 1 (Captured in Liquid Glass): Apple Music Sing full-screen blurred artwork backdrop
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(lyricsCaptureModifier)
            ) {
                if (env.isLiquidGlass) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(if (env.amoledPureBlack) Color.Black else Color(0xFF040710))
                    )
                }
                val artworkUri = track?.artworkUri
                if (!env.isMaterial3 && !artworkUri.isNullOrBlank()) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(artworkUri)
                            .size(360)
                            .build(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(36.dp)
                            .alpha(0.58f)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Black.copy(alpha = 0.65f),
                                        Color.Black.copy(alpha = 0.38f),
                                        Color.Black.copy(alpha = 0.72f)
                                    )
                                )
                            )
                    )
                }
            }

            // Layer 2 (Foreground Siblings): Liquid Glass badges/cards sample Layer 1 acyclically
            CompositionLocalProvider(LocalRexGlassEnv provides lyricsEnv) {

        if (isLandscape && track != null) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(0.38f)
                    .fillMaxHeight()
            ) {
                val artSize = minOf(maxWidth * 0.72f, maxHeight - 132.dp).coerceIn(92.dp, 184.dp)
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = headerPrimaryInk)
                        }
                        Text("Karaoke Lyrics", style = MaterialTheme.typography.titleMedium, color = headerPrimaryInk, maxLines = 1)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                        RexArtwork(track.artworkUri, track.title, size = artSize, cornerRadius = 20.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(track.title, style = MaterialTheme.typography.titleMedium, color = headerPrimaryInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(track.artist, style = MaterialTheme.typography.bodyMedium, color = headerSecondaryInk, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (sourceBadge.isNotEmpty()) {
                            Spacer(Modifier.height(2.dp))
                            LyricsSourceBadgePill(text = sourceBadge)
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { playbackViewModel.skipPrevious() }) {
                            Icon(
                                Icons.Rounded.SkipPrevious,
                                "Previous Track",
                                tint = headerPrimaryInk,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        IconButton(onClick = { playbackViewModel.togglePlayPause() }) {
                            Icon(
                                if (uiState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                "Play/Pause",
                                tint = headerPrimaryInk,
                                modifier = Modifier.size(34.dp)
                            )
                        }
                        IconButton(onClick = { playbackViewModel.skipNext() }) {
                            Icon(
                                Icons.Rounded.SkipNext,
                                "Next Track",
                                tint = headerPrimaryInk,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(0.62f).fillMaxHeight()) {
                KaraokeLyricsBody(
                    lines = effectiveLines,
                    plainLyrics = plainLyricsForDisplay,
                    isLoading = isFetching,
                    positionFlow = playbackViewModel.positionMs,
                    largeFont = largeFont,
                    karaokeModeEnabled = effectiveKaraokeEnabled && hasVerifiedSync,
                    reducedMotion = env.reducedMotion,
                    onSeekToMs = playbackViewModel::seekTo,
                    onRetryFetch = playbackViewModel::refreshLyrics,
                    onOpenPasteLrc = {
                        customLrcInput = ""
                        showEditLrcDialog = true
                    }
                )
                LyricsProviderMenuButton(
                    selectedProvider = lyricsProvider,
                    isYouTubeConnected = isYouTubeConnected,
                    isSpotifySession = isSpotifySession,
                    karaokeEnabled = liveKaraokeMode,
                    isLightSurface = isLightLyrics,
                    onToggleKaraoke = playbackViewModel::setKaraokeModeEnabled,
                    onSelectProvider = playbackViewModel::setLyricsProvider,
                    onRefreshLyrics = playbackViewModel::refreshLyrics,
                    onOpenPasteLrc = {
                        customLrcInput = ""
                        showEditLrcDialog = true
                    },
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 4.dp, end = 4.dp)
                )
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            // Compact 56dp Artwork Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = headerPrimaryInk)
                }
                RexArtwork(
                    artworkUri = track?.artworkUri,
                    title = track?.title ?: "RexMusic",
                    size = 56.dp,
                    cornerRadius = 14.dp
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track?.title ?: "No Track Playing",
                        style = MaterialTheme.typography.titleMedium,
                        color = headerPrimaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = track?.artist ?: "Select a song from library",
                        style = MaterialTheme.typography.bodyMedium,
                        color = headerSecondaryInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (sourceBadge.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        LyricsSourceBadgePill(text = sourceBadge)
                    }
                }
                LyricsProviderMenuButton(
                    selectedProvider = lyricsProvider,
                    isYouTubeConnected = isYouTubeConnected,
                    isSpotifySession = isSpotifySession,
                    karaokeEnabled = liveKaraokeMode,
                    isLightSurface = isLightLyrics,
                    onToggleKaraoke = playbackViewModel::setKaraokeModeEnabled,
                    onSelectProvider = playbackViewModel::setLyricsProvider,
                    onRefreshLyrics = playbackViewModel::refreshLyrics,
                    onOpenPasteLrc = {
                        customLrcInput = ""
                        showEditLrcDialog = true
                    }
                )
            }

            Spacer(Modifier.height(10.dp))

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                KaraokeLyricsBody(
                    lines = effectiveLines,
                    plainLyrics = plainLyricsForDisplay,
                    isLoading = isFetching,
                    positionFlow = playbackViewModel.positionMs,
                    largeFont = largeFont,
                    karaokeModeEnabled = effectiveKaraokeEnabled && hasVerifiedSync,
                    reducedMotion = env.reducedMotion,
                    onSeekToMs = playbackViewModel::seekTo,
                    onRetryFetch = playbackViewModel::refreshLyrics,
                        onOpenPasteLrc = {
                            customLrcInput = ""
                            showEditLrcDialog = true
                        }
                    )
                }
            }
            }
        }
    }
    }

    if (showEditLrcDialog) {
        AlertDialog(
            onDismissRequest = { showEditLrcDialog = false },
            title = { Text("Paste LRC / Enhanced LRC Lyrics") },
            text = {
                OutlinedTextField(
                    value = customLrcInput,
                    onValueChange = { customLrcInput = it },
                    placeholder = { Text("[00:12.40] <00:12.40>Word <00:12.90>by <00:13.30>word") },
                    minLines = 6,
                    maxLines = 10
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (customLrcInput.isNotBlank()) {
                        playbackViewModel.saveCustomLrc(customLrcInput)
                    }
                    showEditLrcDialog = false
                }) { Text("Save & Sync") }
            },
            dismissButton = {
                TextButton(onClick = { showEditLrcDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun LyricsSourceBadgePill(text: String) {
    val env = LocalRexGlassEnv.current
    if (!env.isLiquidGlass) {
        val badgeColor = if (env.isLightTheme && (env.isVinylStudio || env.isMaterial3)) {
            LIGHT_LYRICS_BADGE_INK
        } else {
            RexColors.IceCyan
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = badgeColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        return
    }
    Box(
        modifier = Modifier
            .adaptiveLiquidGlass(
                shape = Capsule(),
                tint = Color(0xFF0E1628).copy(alpha = RexLiquidGlassTokens.NOTICE_PILL_TINT_QUALITY_ALPHA),
                borderAlpha = 0.26f,
                blurRadius = RexLiquidGlassTokens.OVERLAY_BLUR_DP.dp,
                refractionHeight = RexLiquidGlassTokens.OVERLAY_REFRACTION_HEIGHT_DP.dp,
                refractionAmount = RexLiquidGlassTokens.OVERLAY_REFRACTION_AMOUNT_DP.dp,
                isOverlaySurface = true,
                chromaticDispersion = true,
                depthRefraction = true,
                innerGlowAlpha = RexLiquidGlassTokens.OVERLAY_INNER_SHADOW_ALPHA
            )
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = RexColors.IceCyan,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun LyricsProviderMenuButton(
    selectedProvider: LyricsProviderPreference,
    isYouTubeConnected: Boolean,
    isSpotifySession: Boolean,
    karaokeEnabled: Boolean,
    isLightSurface: Boolean = false,
    onToggleKaraoke: (Boolean) -> Unit,
    onSelectProvider: (LyricsProviderPreference) -> Unit,
    onRefreshLyrics: () -> Unit,
    onOpenPasteLrc: () -> Unit,
    modifier: Modifier = Modifier
) {
    val env = LocalRexGlassEnv.current
    var expanded by remember { mutableStateOf(false) }
    val menuPrimary = if (isLightSurface && !env.isLiquidGlass) LIGHT_LYRICS_INK else Color.White
    val menuSecondary = if (isLightSurface && !env.isLiquidGlass) LIGHT_LYRICS_SECONDARY_INK else RexColors.TextSecondary
    val menuAccent = if (isLightSurface && !env.isLiquidGlass) LIGHT_LYRICS_SELECTED_INK else RexColors.EmeraldGlow
    val menuDivider = if (isLightSurface && !env.isLiquidGlass) {
        LIGHT_LYRICS_INK.copy(alpha = 0.12f)
    } else {
        Color.White.copy(alpha = 0.10f)
    }
    val menuIconMuted = if (isLightSurface && !env.isLiquidGlass) LIGHT_LYRICS_SECONDARY_INK else Color.White.copy(alpha = 0.85f)
    val menuRefreshTint = if (isLightSurface && !env.isLiquidGlass) LIGHT_LYRICS_BADGE_INK else RexColors.IceCyan
    val menuItems: @Composable ColumnScope.() -> Unit = {
            Text(
                text = "LYRICS SOURCE",
                style = MaterialTheme.typography.labelSmall,
                color = menuSecondary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )
            val effectiveSelected = when (selectedProvider) {
                LyricsProviderPreference.YOUTUBE_MUSIC,
                LyricsProviderPreference.SESSION_PROVIDER -> LyricsProviderPreference.SESSION_PROVIDER
                else -> LyricsProviderPreference.LRCLIB
            }
            val entries = if (isSpotifySession) {
                listOf(
                    Triple(
                        LyricsProviderPreference.LRCLIB,
                        "LRCLIB (Open Source)",
                        "Synced community lyrics (Spotify session isolated)"
                    ),
                    Triple(
                        LyricsProviderPreference.SESSION_PROVIDER,
                        "Spotify Lyrics",
                        "Uses Spotify track metadata matched via open LRCLIB (no YouTube Music)"
                    )
                )
            } else {
                listOf(
                    Triple(
                        LyricsProviderPreference.LRCLIB,
                        "LRCLIB (Open Source)",
                        "Synced community lyrics with YT fallback"
                    ),
                    Triple(
                        LyricsProviderPreference.SESSION_PROVIDER,
                        "YouTube Music",
                        if (isYouTubeConnected) "Official YT Music lyrics with LRCLIB fallback" else "YT Music lyrics with LRCLIB fallback"
                    )
                )
            }
            entries.forEach { (pref, title, subtitle) ->
                val isSelected = effectiveSelected == pref
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = title,
                                color = if (isSelected) menuAccent else menuPrimary,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = menuSecondary
                            )
                        }
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = menuAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else null,
                    onClick = {
                        expanded = false
                        onSelectProvider(pref)
                    }
                )
            }
            HorizontalDivider(color = menuDivider)
            DropdownMenuItem(
                text = {
                    Column {
                        Text("Karaoke Word-by-Word", color = if (karaokeEnabled) menuAccent else menuPrimary, fontWeight = FontWeight.Medium)
                        Text("Glowing word sweep & blurred line focus", style = MaterialTheme.typography.labelSmall, color = menuSecondary)
                    }
                },
                trailingIcon = if (karaokeEnabled) {
                    {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Enabled",
                            tint = menuAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else null,
                onClick = {
                    expanded = false
                    onToggleKaraoke(!karaokeEnabled)
                }
            )
            DropdownMenuItem(
                text = { Text("Refresh Lyrics", color = menuPrimary) },
                leadingIcon = { Icon(Icons.Rounded.Refresh, null, tint = menuRefreshTint) },
                onClick = {
                    expanded = false
                    onRefreshLyrics()
                }
            )
            DropdownMenuItem(
                text = { Text("Paste Custom LRC", color = menuPrimary) },
                leadingIcon = { Icon(Icons.Rounded.EditNote, null, tint = menuIconMuted) },
                onClick = {
                    expanded = false
                    onOpenPasteLrc()
                }
            )
    }
    Box(modifier = modifier) {
        IconButton(onClick = { expanded = true }) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "Lyrics provider options",
                tint = menuPrimary
            )
        }
        if (env.isLiquidGlass) {
            val menuBg = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) {
                Color(0xFF0B1326).copy(alpha = 0.80f)
            } else {
                Color(0xFF0E1629).copy(
                    alpha = if (env.amoledPureBlack) {
                        RexLiquidGlassTokens.PERF_AMOLED_BOTTOM_ALPHA
                    } else {
                        RexLiquidGlassTokens.PERF_DARK_BOTTOM_ALPHA
                    }
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                shape = RoundedCornerShape(18.dp),
                containerColor = menuBg,
                border = BorderStroke(
                    RexLiquidGlassTokens.PERF_BORDER_WIDTH_DP.dp,
                    RexLiquidGlassTokens.frostedBorderBrush(
                        accentColor = env.accentColor,
                        isLightTheme = false
                    )
                ),
                content = menuItems
            )
        } else {
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = if (isLightSurface) Color(0xFFFCFBF8) else Color(0xFF151C2C),
                content = menuItems
            )
        }
    }
}

@Composable
private fun KaraokeLyricsBody(
    lines: List<LyricLine>,
    plainLyrics: String?,
    isLoading: Boolean,
    positionFlow: StateFlow<Long>,
    largeFont: Boolean,
    karaokeModeEnabled: Boolean,
    reducedMotion: Boolean,
    onSeekToMs: (Long) -> Unit,
    onRetryFetch: () -> Unit,
    onOpenPasteLrc: () -> Unit
) {
    val listState = rememberLazyListState()
    var isFingerDown by remember { mutableStateOf(false) }
    var isUserDragging by remember { mutableStateOf(false) }
    var isUserBrowsing by remember { mutableStateOf(false) }

    // Read State<Long> inside derivedStateOf so KaraokeLyricsBody itself ONLY recomposes when active line changes
    val posState = positionFlow.collectAsStateWithLifecycle()
    val activeLineIndex by remember(lines) {
        derivedStateOf {
            if (lines.isEmpty()) -1
            else {
                val p = posState.value
                val idx = lines.indexOfLast { p >= it.startMs }
                idx.coerceAtLeast(0)
            }
        }
    }

    // Track genuine finger drag interaction rather than programmatic animateScrollToItem
    LaunchedEffect(listState.interactionSource) {
        listState.interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> isUserDragging = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> isUserDragging = false
            }
        }
    }

    // Auto-clear surrounding blur on touch/scroll and auto-resume sync smoothly when finger lifts & fling stops
    LaunchedEffect(isFingerDown, isUserDragging, listState.isScrollInProgress) {
        if (isFingerDown || isUserDragging) {
            isUserBrowsing = true
        } else if (isUserBrowsing && !listState.isScrollInProgress) {
            delay(550L)
            if (!isFingerDown && !isUserDragging && !listState.isScrollInProgress) {
                isUserBrowsing = false
            }
        }
    }

    when {
        isLoading && lines.isEmpty() && plainLyrics.isNullOrBlank() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Spacer(Modifier.height(10.dp))
                    Text("Fetching YouTube Music & LRCLIB lyrics...", color = RexColors.TextSecondary)
                }
            }
        }

        lines.isNotEmpty() -> {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                            isFingerDown = true
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                            } while (event.changes.any { it.pressed })
                            isFingerDown = false
                        }
                    }
            ) {
                val viewportHeightPx = constraints.maxHeight.coerceAtLeast(1)

                LaunchedEffect(activeLineIndex, isUserBrowsing, viewportHeightPx) {
                    if (!isUserBrowsing && activeLineIndex in lines.indices) {
                        if (activeLineIndex < 3) {
                            // Keep opening 3 lines anchored near top unless clipped below fold
                            val itemInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeLineIndex }
                            val clippedBottom = itemInfo == null ||
                                (itemInfo.offset + itemInfo.size) > (viewportHeightPx * 0.72f)
                            val scrollIdx = if (clippedBottom && activeLineIndex > 0) activeLineIndex else 0
                            val scrollOffset = if (scrollIdx == 0) 0 else -(viewportHeightPx * 0.24f).roundToInt()
                            if (reducedMotion) {
                                listState.scrollToItem(scrollIdx, scrollOffset)
                            } else {
                                listState.animateScrollToItem(scrollIdx, scrollOffset)
                            }
                        } else {
                            // Scroll up smoothly once past line 3, keeping active line in comfortable upper-third window
                            val comfortOffset = -(viewportHeightPx * 0.26f).roundToInt()
                            if (reducedMotion) {
                                listState.scrollToItem(activeLineIndex, comfortOffset)
                            } else {
                                listState.animateScrollToItem(activeLineIndex, comfortOffset)
                            }
                        }
                    }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 24.dp, bottom = 260.dp, start = 8.dp, end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    itemsIndexed(lines, key = { idx, line -> "${idx}_${line.startMs}" }) { idx, line ->
                        val isActiveLine = idx == activeLineIndex
                        val distance = if (activeLineIndex >= 0) abs(idx - activeLineIndex) else 0
                        KaraokeLineItem(
                            line = line,
                            isActiveLine = isActiveLine,
                            distanceFromActive = distance,
                            focusBlurEnabled = !isUserBrowsing && !reducedMotion,
                            clearForBrowsing = isUserBrowsing,
                            positionFlow = positionFlow,
                            largeFont = largeFont,
                            karaokeModeEnabled = karaokeModeEnabled,
                            reducedMotion = reducedMotion,
                            onSeekToMs = onSeekToMs
                        )
                    }
                }
            }
        }

        !plainLyrics.isNullOrBlank() -> {
            CasualUnsyncedLyricsBody(
                plainLyrics = plainLyrics,
                largeFont = largeFont,
                reducedMotion = reducedMotion
            )
        }

        else -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                RexGlassCard(modifier = Modifier.padding(16.dp)) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("Lyrics Not Available", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                        Text(
                            "RexMusic checks YouTube Music, open-source LRCLIB fallback, local .lrc files, and embedded tags.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = onRetryFetch) { Text("Retry Fetch") }
                            OutlinedButton(onClick = onOpenPasteLrc) { Text("Paste LRC") }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KaraokeLineItem(
    line: LyricLine,
    isActiveLine: Boolean,
    distanceFromActive: Int,
    focusBlurEnabled: Boolean,
    clearForBrowsing: Boolean,
    positionFlow: StateFlow<Long>,
    largeFont: Boolean,
    karaokeModeEnabled: Boolean,
    reducedMotion: Boolean,
    onSeekToMs: (Long) -> Unit
) {
    val fontSize = if (largeFont) 30.sp else 24.sp
    val lineHeight = if (largeFont) 40.sp else 34.sp
    val density = LocalDensity.current

    val targetAlpha = when {
        isActiveLine -> 1.0f
        clearForBrowsing -> 0.88f
        distanceFromActive == 1 -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) 0.44f else 0.56f
        distanceFromActive == 2 -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) 0.30f else 0.40f
        else -> if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) 0.20f else 0.28f
    }

    val lineAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "lineAlpha"
    )

    val lineFloatPx by animateFloatAsState(
        targetValue = if (karaokeModeEnabled && isActiveLine && !reducedMotion) with(density) { (-3).dp.toPx() } else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessLow),
        label = "lineFloatPx"
    )

    val lineScale by animateFloatAsState(
        targetValue = if (karaokeModeEnabled && isActiveLine && !reducedMotion) 1.02f else if (karaokeModeEnabled && !reducedMotion) 0.96f else 1.0f,
        animationSpec = spring(dampingRatio = 0.76f, stiffness = Spring.StiffnessMediumLow),
        label = "lineScale"
    )

    // Collect playback position strictly inside the single currently active line when karaoke mode is active
    val currentPosMs = if (isActiveLine && karaokeModeEnabled) {
        positionFlow.collectAsStateWithLifecycle().value
    } else {
        0L
    }

    // Discrete cached blur buckets maintain blurred karaoke focus cleanly without per-frame shader recompilation
    val discreteBlurDp = when {
        isActiveLine || !focusBlurEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S -> 0.dp
        distanceFromActive == 1 -> 2.0.dp
        distanceFromActive == 2 -> 3.4.dp
        else -> 5.0.dp
    }
    val blurModifier = if (discreteBlurDp > 0.dp) {
        Modifier.blur(discreteBlurDp, BlurredEdgeTreatment.Unbounded)
    } else {
        Modifier
    }

    val env = LocalRexGlassEnv.current
    val isLightLyrics = (env.isVinylStudio || env.isMaterial3) && env.isLightTheme
    val lyricInk = resolveFullScreenLyricsInk(isLightMode = isLightLyrics)
    val dimLyricInk = resolveFullScreenLyricsDimInk(isLightMode = isLightLyrics)

    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .then(blurModifier)
            .graphicsLayer {
                translationY = lineFloatPx
                scaleX = lineScale
                scaleY = lineScale
                alpha = lineAlpha
            }
            .clip(RoundedCornerShape(14.dp))
            .clickable { onSeekToMs(line.startMs) }
            .padding(vertical = 4.dp, horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        for (word in line.words) {
            if (!isActiveLine || !karaokeModeEnabled) {
                Text(
                    text = word.text,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    fontWeight = if (isActiveLine) FontWeight.ExtraBold else FontWeight.Bold,
                    color = lyricInk
                )
            } else {
                val span = (word.endMs - word.startMs).coerceAtLeast(1L).toFloat()
                val rawProgress = ((currentPosMs - word.startMs).toFloat() / span).coerceIn(0f, 1f)
                val isCurrentlyLit = currentPosMs in word.startMs..word.endMs
                val isAlreadySung = currentPosMs > word.endMs

                val wordFloatPx by animateFloatAsState(
                    targetValue = if (isCurrentlyLit && !reducedMotion) with(density) { (-3).dp.toPx() } else 0f,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow),
                    label = "wordFloatPx"
                )
                val wordScale by animateFloatAsState(
                    targetValue = if (isCurrentlyLit && !reducedMotion) 1.06f else 1.0f,
                    animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                    label = "wordScale"
                )

                val sweepStop = rawProgress.coerceIn(0.01f, 0.99f)
                val wordBrush = when {
                    isAlreadySung -> Brush.horizontalGradient(listOf(lyricInk, lyricInk))
                    rawProgress <= 0.01f -> Brush.horizontalGradient(listOf(dimLyricInk, dimLyricInk))
                    else -> Brush.horizontalGradient(
                        0.0f to lyricInk,
                        sweepStop to lyricInk,
                        (sweepStop + 0.08f).coerceAtMost(1f) to dimLyricInk,
                        1.0f to dimLyricInk
                    )
                }

                val glowShadow = if (isCurrentlyLit || isAlreadySung) {
                    Shadow(
                        color = lyricInk.copy(
                            alpha = when {
                                isLightLyrics && isCurrentlyLit -> 0.24f
                                isLightLyrics -> 0.10f
                                isCurrentlyLit -> 0.82f
                                else -> 0.38f
                            }
                        ),
                        offset = Offset.Zero,
                        blurRadius = if (isCurrentlyLit) {
                            if (isLightLyrics) 10f else 22f
                        } else {
                            if (isLightLyrics) 4f else 10f
                        }
                    )
                } else Shadow.None

                Text(
                    text = word.text,
                    modifier = Modifier
                        .graphicsLayer {
                            translationY = wordFloatPx
                            scaleX = wordScale
                            scaleY = wordScale
                        }
                        .clickable { onSeekToMs(word.startMs) },
                    style = TextStyle(
                        fontSize = fontSize,
                        lineHeight = lineHeight,
                        fontWeight = FontWeight.ExtraBold,
                        brush = wordBrush,
                        shadow = glowShadow
                    )
                )
            }
        }
    }
}

/**
 * Calm, natural unsynced lyrics presentation shown whenever YouTube Music or LRCLIB does not provide
 * genuinely time-synced cues: omits karaoke word glow/spotlight locks and instead displays crisp,
 * softly animated verse lines with relaxed breathing cadence and free scrolling.
 */
@Composable
private fun CasualUnsyncedLyricsBody(
    plainLyrics: String,
    largeFont: Boolean,
    reducedMotion: Boolean
) {
    val env = LocalRexGlassEnv.current
    val isLightLyrics = (env.isVinylStudio || env.isMaterial3) && env.isLightTheme
    val plainInk = resolveFullScreenLyricsInk(isLightMode = isLightLyrics).copy(alpha = if (isLightLyrics) 0.90f else 0.88f)
    val noticeInk = if (isLightLyrics) LIGHT_LYRICS_SECONDARY_INK else RexColors.TextSecondary.copy(alpha = 0.80f)
    val lines = remember(plainLyrics) {
        plainLyrics
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "casualLyricsBreath")
    val gentleDrift by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 6.2831855f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6800, easing = LinearEasing),
            repeatMode = AnimRepeatMode.Restart
        ),
        label = "casualDriftPhase"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 18.dp, bottom = 200.dp, start = 8.dp, end = 8.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "unsynced_notice") {
            Text(
                text = "Unsynced Lyrics • Ambient View",
                style = MaterialTheme.typography.labelMedium,
                color = noticeInk,
                modifier = Modifier.padding(bottom = 4.dp)
            )
        }
        itemsIndexed(lines, key = { idx, line -> "u_l_${idx}_${line.hashCode()}" }) { idx, line ->
            var revealed by remember(plainLyrics, idx) { mutableStateOf(reducedMotion) }
            LaunchedEffect(plainLyrics, idx) {
                if (!reducedMotion) {
                    delay((idx.coerceAtMost(14) * 32L))
                    revealed = true
                }
            }
            AnimatedVisibility(
                visible = revealed,
                enter = if (reducedMotion) {
                    fadeIn(tween(120))
                } else {
                    fadeIn(tween(340)) + slideInVertically(tween(360)) { it / 3 }
                }
            ) {
                val floatOffset = if (reducedMotion) 0f else {
                    kotlin.math.sin((gentleDrift + idx * 0.55f).toDouble()).toFloat() * 1.6f
                }
                Text(
                    text = line,
                    fontSize = if (largeFont) 25.sp else 21.sp,
                    lineHeight = if (largeFont) 35.sp else 30.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = plainInk,
                    modifier = Modifier.graphicsLayer {
                        translationY = floatOffset
                    }
                )
            }
        }
    }
}

// Comfortable dark stone palette (Tailwind Stone-800 / Stone-600) for light-mode lyrics reading.
internal val LIGHT_LYRICS_INK = Color(0xFF292524)
internal val LIGHT_LYRICS_SECONDARY_INK = Color(0xFF57534E)
internal val LIGHT_LYRICS_BADGE_INK = Color(0xFF1D4ED8)
internal val LIGHT_LYRICS_SELECTED_INK = Color(0xFF15803D)

internal fun resolveFullScreenLyricsInk(isLightMode: Boolean): Color =
    if (isLightMode) LIGHT_LYRICS_INK else Color.White

internal fun resolveFullScreenLyricsDimInk(isLightMode: Boolean): Color =
    if (isLightMode) LIGHT_LYRICS_INK.copy(alpha = 0.36f) else Color.White.copy(alpha = 0.42f)
