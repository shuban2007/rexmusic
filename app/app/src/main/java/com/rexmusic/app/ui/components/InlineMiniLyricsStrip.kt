package com.rexmusic.app.ui.components

import androidx.compose.animation.AnimatedContent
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
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.data.lyrics.LyricsSyncValidator
import com.rexmusic.app.domain.model.LyricLine
import com.rexmusic.app.domain.model.LyricsDocument
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Pill-less glowing inline karaoke lyrics line positioned directly between album art / vinyl platter
 * and the song title.
 *
 * - Verified synced tracks render genuine 60fps word-by-word karaoke sweep, active word float, and
 *   luminous glow strictly inside this leaf composable so parent player decks never recompose per frame.
 * - Unsynced / plain tracks render a calm glowing breathing verse line with relaxed line advances.
 * - Tapping pulses smoothly and expands into the full-screen Karaoke Lyrics screen.
 */
@Composable
fun InlineMiniLyricsStrip(
    lyricsDocFlow: StateFlow<LyricsDocument?>,
    positionFlow: StateFlow<Long>,
    durationMs: Long,
    isPlaying: Boolean,
    trackId: Long,
    isLightSurface: Boolean,
    accentColor: Color,
    reducedMotion: Boolean,
    karaokeModeEnabled: Boolean = true,
    compact: Boolean = false,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lyricsDoc by lyricsDocFlow.collectAsStateWithLifecycle()

    val isVerifiedSynced = remember(lyricsDoc, durationMs) {
        LyricsSyncValidator.isVerifiedSynced(lyricsDoc, durationMs)
    }

    val syncedLines = remember(lyricsDoc, isVerifiedSynced) {
        if (isVerifiedSynced) lyricsDoc?.lines.orEmpty() else emptyList()
    }

    val plainLines = remember(lyricsDoc, isVerifiedSynced) {
        if (isVerifiedSynced) {
            emptyList()
        } else {
            val raw = lyricsDoc?.plainLyrics
                ?.replace("\r\n", "\n")
                ?.lines()
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() }
                .orEmpty()
            if (raw.isNotEmpty()) raw else lyricsDoc?.lines?.map { it.text }.orEmpty()
        }
    }

    val hasAnyLyrics = syncedLines.isNotEmpty() || plainLines.isNotEmpty()

    AnimatedVisibility(
        visible = hasAnyLyrics,
        enter = fadeIn(tween(240)),
        exit = fadeOut(tween(180)),
        modifier = modifier
    ) {
        val posState = positionFlow.collectAsStateWithLifecycle()
        val syncedIdx by remember(syncedLines) {
            derivedStateOf {
                if (syncedLines.isEmpty()) -1
                else syncedLines.indexOfLast { posState.value >= it.startMs }.coerceAtLeast(0)
            }
        }

        var casualIdx by remember(trackId, plainLines) { mutableIntStateOf(0) }
        LaunchedEffect(trackId, plainLines, isPlaying, isVerifiedSynced) {
            if (isVerifiedSynced || plainLines.size <= 1 || !isPlaying) return@LaunchedEffect
            while (true) {
                delay(4_500L)
                casualIdx = (casualIdx + 1) % plainLines.size
            }
        }

        val activeLineObj: LyricLine? = if (isVerifiedSynced && syncedIdx in syncedLines.indices) {
            syncedLines[syncedIdx]
        } else null

        val activeKey: Any = when {
            activeLineObj != null -> "s_${trackId}_${activeLineObj.index}_${activeLineObj.startMs}"
            plainLines.isNotEmpty() -> "p_${trackId}_${casualIdx.coerceIn(0, plainLines.lastIndex)}"
            else -> "empty"
        }

        val interactionSource = remember { MutableInteractionSource() }
        val isPressed by interactionSource.collectIsPressedAsState()
        val pressScale by animateFloatAsState(
            targetValue = if (isPressed && !reducedMotion) 1.07f else 1f,
            animationSpec = spring(dampingRatio = 0.62f, stiffness = 460f),
            label = "inlineLyricsPressScale"
        )
        val pressAlpha by animateFloatAsState(
            targetValue = if (isPressed) 0.78f else 1f,
            animationSpec = tween(120),
            label = "inlineLyricsPressAlpha"
        )

        val fontSize = if (compact) 15.sp else 17.5.sp
        val lineHeight = if (compact) 21.sp else 24.sp
        val baseLitColor = if (isLightSurface) Color(0xFF17181C) else Color.White
        val dimColor = if (isLightSurface) Color(0xFF17181C).copy(alpha = 0.34f) else Color.White.copy(alpha = 0.38f)
        val glowColor = if (isLightSurface) accentColor else Color.White

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = pressScale
                    scaleY = pressScale
                    alpha = pressAlpha
                }
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClickLabel = "Expand full-screen karaoke lyrics",
                    onClick = onOpenLyrics
                )
                .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 4.dp else 6.dp)
        ) {
            AnimatedContent(
                targetState = activeKey to (activeLineObj ?: plainLines.getOrNull(casualIdx.coerceIn(0, (plainLines.size - 1).coerceAtLeast(0)))),
                contentKey = { it.first },
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                    } else {
                        (slideInVertically(tween(280)) { it / 2 } +
                            scaleIn(initialScale = 0.94f, animationSpec = tween(260)) +
                            fadeIn(tween(240))) togetherWith
                            (slideOutVertically(tween(220)) { -it / 2 } + fadeOut(tween(180)))
                    }
                },
                label = "inlineGlowingLyricTransition"
            ) { (_, payload) ->
                val lineObj = payload as? LyricLine
                when {
                    lineObj != null && isVerifiedSynced && karaokeModeEnabled && lineObj.words.isNotEmpty() -> {
                        InlineKaraokeWordLine(
                            line = lineObj,
                            positionFlow = positionFlow,
                            fontSizeSp = fontSize.value,
                            lineHeightSp = lineHeight.value,
                            litColor = baseLitColor,
                            dimColor = dimColor,
                            glowColor = glowColor,
                            accentColor = accentColor,
                            isLightSurface = isLightSurface,
                            reducedMotion = reducedMotion
                        )
                    }
                    lineObj != null -> {
                        GlowingPlainVerseLine(
                            text = lineObj.text,
                            fontSizeSp = fontSize.value,
                            lineHeightSp = lineHeight.value,
                            textColor = baseLitColor,
                            glowColor = glowColor,
                            isLightSurface = isLightSurface,
                            reducedMotion = reducedMotion
                        )
                    }
                    payload is String && payload.isNotBlank() -> {
                        GlowingPlainVerseLine(
                            text = payload,
                            fontSizeSp = fontSize.value,
                            lineHeightSp = lineHeight.value,
                            textColor = baseLitColor,
                            glowColor = glowColor,
                            isLightSurface = isLightSurface,
                            reducedMotion = reducedMotion
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InlineKaraokeWordLine(
    line: LyricLine,
    positionFlow: StateFlow<Long>,
    fontSizeSp: Float,
    lineHeightSp: Float,
    litColor: Color,
    dimColor: Color,
    glowColor: Color,
    accentColor: Color,
    isLightSurface: Boolean,
    reducedMotion: Boolean
) {
    val currentPosMs = positionFlow.collectAsStateWithLifecycle().value
    val density = LocalDensity.current

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        for (word in line.words) {
            val span = (word.endMs - word.startMs).coerceAtLeast(1L).toFloat()
            val rawProgress = ((currentPosMs - word.startMs).toFloat() / span).coerceIn(0f, 1f)
            val isCurrentlyLit = currentPosMs in word.startMs..word.endMs
            val isAlreadySung = currentPosMs > word.endMs

            val wordFloatPx by animateFloatAsState(
                targetValue = if (isCurrentlyLit && !reducedMotion) with(density) { (-2.5).dp.toPx() } else 0f,
                animationSpec = spring(dampingRatio = 0.66f, stiffness = Spring.StiffnessMediumLow),
                label = "inlineWordFloatPx"
            )
            val wordScale by animateFloatAsState(
                targetValue = if (isCurrentlyLit && !reducedMotion) 1.07f else 1.0f,
                animationSpec = spring(dampingRatio = 0.64f, stiffness = Spring.StiffnessMedium),
                label = "inlineWordScale"
            )

            val sweepStop = rawProgress.coerceIn(0.01f, 0.99f)
            val wordBrush = when {
                isAlreadySung -> Brush.horizontalGradient(listOf(litColor, litColor))
                rawProgress <= 0.01f -> Brush.horizontalGradient(listOf(dimColor, dimColor))
                else -> Brush.horizontalGradient(
                    0.0f to litColor,
                    sweepStop to litColor,
                    (sweepStop + 0.10f).coerceAtMost(1f) to dimColor,
                    1.0f to dimColor
                )
            }

            val glowShadow = when {
                isCurrentlyLit -> Shadow(
                    color = if (isLightSurface) {
                        accentColor.copy(alpha = 0.56f)
                    } else {
                        glowColor.copy(alpha = 0.92f)
                    },
                    offset = Offset.Zero,
                    blurRadius = if (isLightSurface) 18f else 26f
                )
                isAlreadySung -> Shadow(
                    color = if (isLightSurface) {
                        accentColor.copy(alpha = 0.28f)
                    } else {
                        glowColor.copy(alpha = 0.52f)
                    },
                    offset = Offset.Zero,
                    blurRadius = if (isLightSurface) 10f else 14f
                )
                else -> Shadow(
                    color = if (isLightSurface) Color.Transparent else glowColor.copy(alpha = 0.16f),
                    offset = Offset.Zero,
                    blurRadius = 6f
                )
            }

            Text(
                text = word.text,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    fontSize = fontSizeSp.sp,
                    lineHeight = lineHeightSp.sp,
                    fontWeight = FontWeight.ExtraBold,
                    brush = wordBrush,
                    shadow = glowShadow,
                    letterSpacing = (-0.15).sp
                ),
                modifier = Modifier.graphicsLayer {
                    translationY = wordFloatPx
                    scaleX = wordScale
                    scaleY = wordScale
                }
            )
        }
    }
}

@Composable
private fun GlowingPlainVerseLine(
    text: String,
    fontSizeSp: Float,
    lineHeightSp: Float,
    textColor: Color,
    glowColor: Color,
    isLightSurface: Boolean,
    reducedMotion: Boolean
) {
    val breathAlpha = if (reducedMotion) {
        if (isLightSurface) 0.34f else 0.56f
    } else {
        val inf = rememberInfiniteTransition(label = "plainGlowPulse")
        val anim by inf.animateFloat(
            initialValue = if (isLightSurface) 0.22f else 0.40f,
            targetValue = if (isLightSurface) 0.48f else 0.78f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2800, easing = LinearEasing),
                repeatMode = AnimRepeatMode.Reverse
            ),
            label = "plainGlowAlpha"
        )
        anim
    }

    Text(
        text = text,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        style = TextStyle(
            fontSize = fontSizeSp.sp,
            lineHeight = lineHeightSp.sp,
            fontWeight = FontWeight.Bold,
            color = textColor.copy(alpha = if (isLightSurface) 0.90f else 0.94f),
            shadow = Shadow(
                color = glowColor.copy(alpha = breathAlpha),
                offset = Offset.Zero,
                blurRadius = if (isLightSurface) 14f else 22f
            ),
            letterSpacing = (-0.1).sp
        ),
        modifier = Modifier.fillMaxWidth()
    )
}
