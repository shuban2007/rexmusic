package com.rexmusic.app.ui.components

import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlaylistRemove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.palette.graphics.Palette
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.kyant.shapes.RoundedRectangle
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.PlaybackOriginType
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.net.URL

@Composable
fun rememberDynamicArtworkAccent(artworkUri: String?, defaultColor: Color = RexColors.ElectricBlue): Color {
    val context = LocalContext.current
    var extracted by remember(artworkUri) { mutableStateOf(defaultColor) }

    LaunchedEffect(artworkUri) {
        if (artworkUri.isNullOrBlank()) {
            extracted = defaultColor
            return@LaunchedEffect
        }
        val resolved = withContext(Dispatchers.IO) {
            runCatching {
                val inputStream = if (artworkUri.startsWith("http://") || artworkUri.startsWith("https://")) {
                    URL(artworkUri).openConnection().apply {
                        connectTimeout = 6000
                        readTimeout = 6000
                    }.getInputStream()
                } else {
                    context.contentResolver.openInputStream(Uri.parse(artworkUri))
                }
                inputStream?.use { stream ->
                    val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                    val bmp = BitmapFactory.decodeStream(stream, null, opts) ?: return@runCatching defaultColor
                    val palette = Palette.from(bmp).generate()
                    bmp.recycle()
                    val rgb = palette.getVibrantColor(
                        palette.getLightVibrantColor(
                            palette.getMutedColor(defaultColor.hashCode())
                        )
                    )
                    Color(rgb)
                } ?: defaultColor
            }.getOrDefault(defaultColor)
        }
        extracted = resolved
    }

    val animated by animateColorAsState(
        targetValue = extracted,
        animationSpec = tween(durationMillis = if (LocalRexGlassEnv.current.reducedMotion) 0 else 650),
        label = "artworkAccent"
    )
    return animated
}

@Composable
fun RexAmbientBackground(
    accentColor: Color,
    amoledPureBlack: Boolean,
    modifier: Modifier = Modifier
) {
    val env = LocalRexGlassEnv.current
    if (env.isMaterial3) {
        val m3Base = when {
            env.isLightTheme -> Color(0xFFF7F9FC)
            amoledPureBlack -> Color(0xFF000000)
            else -> Color(0xFF121316)
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(m3Base)
        )
        return
    }
    if (env.isVinylStudio) {
        val top = when {
            env.isLightTheme -> Color(0xFFF6F3ED)
            amoledPureBlack -> Color(0xFF000000)
            else -> Color(0xFF28292C)
        }
        val bottom = when {
            env.isLightTheme -> Color(0xFFEDE9E0)
            amoledPureBlack -> Color(0xFF000000)
            else -> Color(0xFF202123)
        }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(top, bottom)))
        )
        return
    }

    // Liquid Glass dedicated background (NO album-art gradient):
    // • Light Mode -> Lavender Cloud (#F0EDFA, #E8EEFA, #F7F3FC)
    // • Dark Mode + AMOLED ON -> True Pure Black (#000000)
    // • Dark Mode + AMOLED OFF -> Deep Ocean (#071D2B, #102F48, #172B49)
    if (env.isLightTheme) {
        Canvas(modifier = modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        RexColors.LavenderCloudSurface,
                        RexColors.LavenderCloudBase,
                        RexColors.LavenderCloudSecondary
                    )
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        RexColors.LavenderCloudSurface.copy(alpha = 0.85f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.18f, size.height * 0.12f),
                    radius = size.maxDimension * 0.72f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        RexColors.LavenderCloudSecondary.copy(alpha = 0.90f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.82f, size.height * 0.82f),
                    radius = size.maxDimension * 0.78f
                )
            )
        }
        return
    }
    if (amoledPureBlack) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(RexColors.PureBlack)
        )
        return
    }
    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    RexColors.DeepOceanBase,
                    Color(0xFF0A2436),
                    RexColors.DeepOceanBase
                )
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    RexColors.DeepOceanMid.copy(alpha = 0.85f),
                    RexColors.DeepOceanMid.copy(alpha = 0.25f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.22f, size.height * 0.16f),
                radius = size.maxDimension * 0.76f
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    RexColors.DeepOceanSurface.copy(alpha = 0.82f),
                    RexColors.DeepOceanSurface.copy(alpha = 0.24f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.80f, size.height * 0.76f),
                radius = size.maxDimension * 0.74f
            )
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RexGlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedRectangle(22.dp),
    tint: Color = Color(0xFF0E1628).copy(alpha = 0.56f),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    content: @Composable BoxScope.() -> Unit
) {
    val clickableMod = if (onClick != null || onLongClick != null) {
        Modifier.combinedClickable(
            onClick = { onClick?.invoke() },
            onLongClick = onLongClick
        )
    } else Modifier
    val env = LocalRexGlassEnv.current
    val resolvedTint = when {
        env.isLiquidGlass && env.isLightTheme && (tint.red < 0.14f && tint.green < 0.20f && tint.blue < 0.34f) ->
            RexColors.LavenderCloudSurface.copy(alpha = 0.68f)
        env.isLiquidGlass && !env.amoledPureBlack && tint == Color(0xFF0E1628).copy(alpha = 0.56f) ->
            RexColors.DeepOceanMid.copy(alpha = 0.56f)
        env.isLiquidGlass && env.amoledPureBlack && tint == Color(0xFF0E1628).copy(alpha = 0.56f) ->
            Color(0xFF0A0F18).copy(alpha = 0.62f)
        else -> tint
    }
    Box(
        modifier = modifier
            .adaptiveLiquidGlass(
                shape = shape,
                tint = resolvedTint,
                blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                depthRefraction = RexLiquidGlassTokens.CARD_DEPTH_EFFECT,
                chromaticDispersion = RexLiquidGlassTokens.CARD_CHROMATIC_ABERRATION,
                innerGlowAlpha = RexLiquidGlassTokens.CARD_INNER_SHADOW_ALPHA,
                isOverlaySurface = false
            )
            .then(clickableMod)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun RexArtwork(
    artworkUri: String?,
    title: String,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    cornerRadius: Dp = 14.dp
) {
    val context = LocalContext.current
    val env = LocalRexGlassEnv.current
    val shape = RoundedCornerShape(cornerRadius)
    val placeholderBg = if (env.isSolidNativeSurface) {
        Brush.linearGradient(
            colors = when {
                env.isLightTheme -> listOf(Color(0xFFE7E9EF), Color(0xFFDADEE6))
                env.amoledPureBlack -> listOf(Color(0xFF14161A), Color(0xFF0C0D10))
                else -> listOf(Color(0xFF313338), Color(0xFF242528))
            }
        )
    } else if (env.isLightTheme) {
        Brush.linearGradient(colors = listOf(RexColors.LavenderCloudSurface, RexColors.LavenderCloudSecondary))
    } else {
        Brush.linearGradient(colors = listOf(RexColors.DeepOceanSurface, RexColors.DeepOceanBase))
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(placeholderBg),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = title,
            tint = if (env.isSolidNativeSurface) RexColors.TextSecondary.copy(alpha = 0.72f) else RexColors.IceCyan.copy(alpha = 0.65f),
            modifier = Modifier.size(size * 0.45f)
        )
        if (!artworkUri.isNullOrBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(artworkUri)
                    .crossfade(true)
                    .build(),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

@Composable
fun TrackRowItem(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onAddToQueue: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val env = LocalRexGlassEnv.current

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (isCurrent) env.accentColor.copy(alpha = 0.16f) else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RexArtwork(
            artworkUri = track.artworkUri,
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
            val meta = buildString {
                append(track.artist)
                if (track.album.isNotBlank() && track.album != "Unknown Album") {
                    append(" • ")
                    append(track.album)
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.bodyMedium,
                color = RexColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Text(
            text = formatDurationMs(track.durationMs),
            style = MaterialTheme.typography.labelSmall,
            color = RexColors.TextSecondary,
            modifier = Modifier.padding(horizontal = 6.dp)
        )

        if (onToggleFavorite != null) {
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (track.isFavorite) RexColors.CrimsonRose else RexColors.TextSecondary
                )
            }
        }

        if (onPlayNext != null || onAddToQueue != null || onAddToPlaylist != null || onRemoveFromPlaylist != null) {
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "Track options",
                        tint = RexColors.TextSecondary
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    if (onPlayNext != null) {
                        DropdownMenuItem(
                            text = { Text("Play Next") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, null) },
                            onClick = {
                                menuExpanded = false
                                onPlayNext()
                            }
                        )
                    }
                    if (onAddToQueue != null) {
                        DropdownMenuItem(
                            text = { Text("Add to Queue") },
                            leadingIcon = { Icon(Icons.Rounded.Album, null) },
                            onClick = {
                                menuExpanded = false
                                onAddToQueue()
                            }
                        )
                    }
                    if (onAddToPlaylist != null) {
                        DropdownMenuItem(
                            text = { Text("Add to Playlist") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null) },
                            onClick = {
                                menuExpanded = false
                                onAddToPlaylist()
                            }
                        )
                    }
                    if (onRemoveFromPlaylist != null) {
                        DropdownMenuItem(
                            text = { Text("Remove from Playlist") },
                            leadingIcon = { Icon(Icons.Rounded.PlaylistRemove, null) },
                            onClick = {
                                menuExpanded = false
                                onRemoveFromPlaylist()
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun FloatingMiniPlayer(
    track: Track,
    isPlaying: Boolean,
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    isCrossfading: Boolean,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    originTag: String? = null,
    isBuffering: Boolean = false
) {
    val env = LocalRexGlassEnv.current

    val miniTint = when {
        env.isLiquidGlass && env.isLightTheme -> RexColors.LavenderCloudSurface.copy(alpha = 0.72f)
        env.isLiquidGlass && env.amoledPureBlack -> Color(0xFF080C12).copy(alpha = RexLiquidGlassTokens.SHEET_TINT_QUALITY_ALPHA)
        env.isLiquidGlass -> RexColors.DeepOceanMid.copy(alpha = RexLiquidGlassTokens.SHEET_TINT_QUALITY_ALPHA)
        else -> Color(0xFF0B1324).copy(alpha = RexLiquidGlassTokens.SHEET_TINT_QUALITY_ALPHA)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 580.dp)
            .padding(horizontal = if (compact) 4.dp else 12.dp)
            .adaptiveLiquidGlass(
                shape = RoundedRectangle(if (compact) 22.dp else 24.dp),
                tint = miniTint,
                blurRadius = RexLiquidGlassTokens.OVERLAY_BLUR_DP.dp,
                refractionHeight = RexLiquidGlassTokens.OVERLAY_REFRACTION_HEIGHT_DP.dp,
                refractionAmount = RexLiquidGlassTokens.OVERLAY_REFRACTION_AMOUNT_DP.dp,
                depthRefraction = RexLiquidGlassTokens.OVERLAY_DEPTH_EFFECT,
                chromaticDispersion = RexLiquidGlassTokens.OVERLAY_CHROMATIC_ABERRATION,
                innerGlowAlpha = RexLiquidGlassTokens.OVERLAY_INNER_SHADOW_ALPHA,
                elevatedShadow = true,
                isOverlaySurface = true
            )
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = if (compact) 10.dp else 12.dp,
                    end = 8.dp,
                    top = if (compact) 7.dp else 10.dp,
                    bottom = if (compact) 7.dp else 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RexArtwork(
                artworkUri = track.artworkUri,
                title = track.title,
                size = if (compact) 38.dp else 44.dp,
                cornerRadius = 11.dp
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = RexColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (isCrossfading) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.GraphicEq,
                            contentDescription = "Crossfading",
                            tint = RexColors.EmeraldGlow,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                val subLine = buildString {
                    append(track.artist)
                    val tag = if (isBuffering) "Buffering..." else if (!track.isOnlineStream) originTag?.takeIf { it.isNotBlank() } else null
                    if (tag != null) {
                        append(" • ")
                        append(tag)
                    }
                }
                Text(
                    text = subLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (onToggleFavorite != null) {
                Spacer(Modifier.width(2.dp))
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier.size(if (compact) 32.dp else 36.dp)
                ) {
                    Icon(
                        imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (track.isFavorite) "Remove Favorite" else "Like Track",
                        tint = if (track.isFavorite) RexColors.CrimsonRose else RexColors.TextSecondary,
                        modifier = Modifier.size(if (compact) 18.dp else 20.dp)
                    )
                }
            }
            Spacer(Modifier.width(2.dp))
            IconButton(
                onClick = onSkipPrevious,
                modifier = Modifier.size(if (compact) 32.dp else 38.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipPrevious,
                    contentDescription = "Previous",
                    tint = RexColors.TextPrimary,
                    modifier = Modifier.size(if (compact) 21.dp else 25.dp)
                )
            }
            Spacer(Modifier.width(2.dp))
            val playCircleTint = when {
                env.isMaterial3 -> MaterialTheme.colorScheme.primary
                env.isVinylStudio && env.isLightTheme -> Color(0xFF1E2024)
                env.isVinylStudio -> Color(0xFFECEEF2)
                else -> env.accentColor.copy(alpha = 0.72f)
            }
            val playIconTint = when {
                env.isMaterial3 -> MaterialTheme.colorScheme.onPrimary
                env.isVinylStudio && env.isLightTheme -> Color(0xFFFAF8F4)
                env.isVinylStudio -> Color(0xFF18191C)
                else -> Color.White
            }
            RexLiquidIconCircle(
                onClick = onTogglePlayPause,
                size = if (compact) 38.dp else 42.dp,
                tint = playCircleTint,
                isOverlaySurface = false
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (isPlaying) "Pause" else "Play",
                    tint = playIconTint,
                    modifier = Modifier.size(if (compact) 22.dp else 24.dp)
                )
            }
            Spacer(Modifier.width(2.dp))
            IconButton(
                onClick = onSkipNext,
                modifier = Modifier.size(if (compact) 34.dp else 40.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = "Next",
                    tint = RexColors.TextPrimary,
                    modifier = Modifier.size(if (compact) 22.dp else 26.dp)
                )
            }
        }
        MiniPlayerProgressBar(
            positionFlow = positionFlow,
            durationMs = durationMs,
            isCrossfading = isCrossfading,
            accentColor = env.accentColor
        )
    }
}

@Composable
private fun MiniPlayerProgressBar(
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    isCrossfading: Boolean,
    accentColor: Color
) {
    val positionMs by positionFlow.collectAsStateWithLifecycle()
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val env = LocalRexGlassEnv.current
    val trackBg = if (env.isVinylStudio || (env.isLiquidGlass && env.isLightTheme)) {
        RexColors.TextSecondary.copy(alpha = 0.20f)
    } else {
        Color.White.copy(alpha = 0.1f)
    }
    LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier
            .fillMaxWidth()
            .height(2.dp),
        color = if (isCrossfading) RexColors.EmeraldGlow else accentColor,
        trackColor = trackBg
    )
}

/**
 * Spotify-style gradient cover featuring the downloaded open-source Material Symbols Rounded SVG heart.
 */
@Composable
fun LikedSongsCoverArt(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    cornerRadius: Dp = 14.dp
) {
    val heartBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF4519F2),
            Color(0xFF7B73FF),
            Color(0xFFBBD3EA)
        )
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(heartBrush),
        contentAlignment = Alignment.Center
    ) {
        Image(
            painter = painterResource(R.drawable.ic_liked_songs_heart),
            contentDescription = "Liked Songs",
            modifier = Modifier.fillMaxSize(0.46f)
        )
    }
}

@Composable
fun DownloadedCollectionCoverArt(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    cornerRadius: Dp = 14.dp
) {
    val dlBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF0A6E4E),
            Color(0xFF149E6A),
            Color(0xFF2ED997)
        )
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(dlBrush),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.DownloadDone,
            contentDescription = "Downloaded",
            tint = Color.White,
            modifier = Modifier.fillMaxSize(0.46f)
        )
    }
}

@Composable
fun DeviceFolderCollectionCoverArt(
    modifier: Modifier = Modifier,
    size: Dp = 64.dp,
    cornerRadius: Dp = 14.dp
) {
    val folderBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF1D4E89),
            Color(0xFF2B6CB0),
            Color(0xFF63B3ED)
        )
    )
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(folderBrush),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Rounded.Folder,
            contentDescription = "Device Folders",
            tint = Color.White,
            modifier = Modifier.fillMaxSize(0.46f)
        )
    }
}

@Composable
fun PlaybackOriginBadge(
    origin: PlaybackOriginType,
    detailLabel: String,
    isBuffering: Boolean = false,
    modifier: Modifier = Modifier
) {
    val env = LocalRexGlassEnv.current
    val isSpotifyBadge = origin == PlaybackOriginType.ONLINE_STREAM &&
        detailLabel.startsWith("Spotify", ignoreCase = true)
    val (tint, icon) = when {
        isSpotifyBadge -> RexColors.EmeraldGlow to Icons.Rounded.Cloud
        origin == PlaybackOriginType.DOWNLOADS -> RexColors.EmeraldGlow to Icons.Rounded.DownloadDone
        origin == PlaybackOriginType.DEVICE_FOLDER -> RexColors.ElectricBlue to Icons.Rounded.Folder
        else -> RexColors.IceCyan to Icons.Rounded.Cloud
    }
    val textColor = if (env.isVinylStudio) RexColors.TextPrimary else tint
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = if (env.isVinylStudio) 0.14f else 0.16f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text = if (isBuffering) "Buffering stream..." else detailLabel.ifBlank { origin.playerBannerLabel },
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

val LocalRexBottomChromeInset = compositionLocalOf<Dp> { 180.dp }

@Composable
fun rexChromeBottomPadding(): Dp = LocalRexBottomChromeInset.current

/**
 * Splits a multi-artist credit string (e.g. `"Kanye West, Metro Boomin"` or
 * `"The Weeknd (feat. Anitta)"`) into clean, individually tappable artist names.
 */
fun splitIndividualArtists(rawArtist: String): List<String> {
    val cleaned = rawArtist.trim()
    if (cleaned.isBlank()) return emptyList()
    val normalized = cleaned
        .replace(Regex("""\s*[\(\[](?:feat\.?|ft\.?|featuring|with)\s+([^)\]]+)[\)\]]""", RegexOption.IGNORE_CASE), ", $1")
        .replace(Regex("""\s+(?:feat\.?|ft\.?|featuring|with)\s+""", RegexOption.IGNORE_CASE), ", ")
        .replace(" & ", ", ")
        .replace(" × ", ", ")
        .replace(" x ", ", ")
    return normalized
        .split(",")
        .map { it.trim().trim('(', ')', '[', ']', '•', '·') }
        .filter { it.isNotBlank() && !it.equals("Unknown Artist", ignoreCase = true) }
        .distinctBy { it.lowercase() }
        .ifEmpty { listOf(cleaned) }
}

@Composable
fun ClickableArtistNamesRow(
    rawArtist: String,
    textColor: Color,
    style: androidx.compose.ui.text.TextStyle,
    onArtistClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: @Composable (() -> Unit)? = null
) {
    val artists = remember(rawArtist) { splitIndividualArtists(rawArtist) }
    androidx.compose.foundation.layout.FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.Center
    ) {
        artists.forEachIndexed { idx, name ->
            Text(
                text = if (idx < artists.lastIndex) "$name," else name,
                style = style,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onArtistClick(name) }
                    .padding(horizontal = 2.dp, vertical = 1.dp)
            )
        }
        if (trailingIcon != null) {
            Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                trailingIcon()
            }
        }
    }
}

fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}
