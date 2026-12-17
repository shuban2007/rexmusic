package com.rexmusic.app.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.data.lyrics.LyricsSyncValidator
import com.rexmusic.app.domain.model.LyricsDocument
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow

/**
 * Compact inline line-by-line lyrics glance strip positioned cleanly between album art
 * and track metadata/controls. Collects 60fps position locally inside its own scope so parent
 * player surfaces never recompose per frame; tapping expands the full lyrics view.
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
        enter = fadeIn(tween(220)),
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

        val activeText = when {
            isVerifiedSynced && syncedIdx in syncedLines.indices -> syncedLines[syncedIdx].text
            plainLines.isNotEmpty() -> plainLines[casualIdx.coerceIn(0, plainLines.lastIndex)]
            else -> ""
        }

        val bgColor = if (isLightSurface) {
            Color.Black.copy(alpha = 0.055f)
        } else {
            Color.White.copy(alpha = 0.085f)
        }
        val borderColor = if (isLightSurface) {
            Color.Black.copy(alpha = 0.09f)
        } else {
            Color.White.copy(alpha = 0.14f)
        }
        val textColor = if (isLightSurface) Color(0xFF1E2025) else Color.White.copy(alpha = 0.92f)
        val iconTint = if (isVerifiedSynced) accentColor else textColor.copy(alpha = 0.68f)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(bgColor)
                .border(0.75.dp, borderColor, RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenLyrics)
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lyrics,
                    contentDescription = "Expand Lyrics",
                    tint = iconTint,
                    modifier = Modifier.size(16.dp)
                )

                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    AnimatedContent(
                        targetState = activeText,
                        transitionSpec = {
                            if (reducedMotion) {
                                fadeIn(tween(150)) togetherWith fadeOut(tween(150))
                            } else {
                                (slideInVertically(tween(260)) { it / 2 } + fadeIn(tween(240))) togetherWith
                                    (slideOutVertically(tween(220)) { -it / 2 } + fadeOut(tween(180)))
                            }
                        },
                        label = "inlineMiniLyricLine"
                    ) { lineText ->
                        Text(
                            text = lineText,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = textColor,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = "Open Full Lyrics",
                    tint = textColor.copy(alpha = 0.56f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}
