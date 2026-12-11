package com.rexmusic.app.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.audio.crossfade.CrossfadeCurve
import com.rexmusic.app.domain.model.DeckSnapshot
import com.rexmusic.app.domain.model.TransitionPhase
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.RexLiquidToggle
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.AudioLabViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel

@Composable
fun AutoDJScreen(
    playbackViewModel: PlaybackViewModel,
    audioLabViewModel: AudioLabViewModel,
    onBack: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val autoDjSettings by audioLabViewModel.autoDjSettings.collectAsStateWithLifecycle()
    val liveState by playbackViewModel.autoDjState.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = rexChromeBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
                }
                Column {
                    Text("Auto DJ & Automix", style = MaterialTheme.typography.headlineSmall, color = RexColors.TextPrimary)
                    Text(
                        "Automatic Mixing, Transitions & Crossfade Engine",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.EmeraldGlow
                    )
                }
            }
        }

        // Dual-Deck Live Console
        item {
            RexGlassCard(tint = env.accentColor.copy(alpha = 0.14f)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = RexColors.EmeraldGlow)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when (liveState.phase) {
                                    TransitionPhase.CROSSFADING -> "Equal-Power Crossfading (${(liveState.transitionProgress * 100).toInt()}%)"
                                    TransitionPhase.PRELOADING -> "Next Deck Preloaded & Synced"
                                    else -> "Dual-Deck Mixer Ready"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = RexColors.TextPrimary
                            )
                        }
                        liveState.compatibilityScore?.let { score ->
                            Text(
                                text = "${(score * 100).toInt()}% Match",
                                style = MaterialTheme.typography.labelLarge,
                                color = RexColors.EmeraldGlow
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        DeckCard(
                            label = "DECK ${liveState.primaryDeck.deckId.name} (ACTIVE)",
                            deck = liveState.primaryDeck,
                            accent = env.accentColor,
                            modifier = Modifier.weight(1f)
                        )
                        DeckCard(
                            label = "DECK ${liveState.secondaryDeck.deckId.name} (NEXT)",
                            deck = liveState.secondaryDeck,
                            accent = RexColors.EmeraldGlow,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // Equal-Power Crossfade Curve Visualization
                    CrossfadeEnvelopeCanvas(
                        progress = liveState.transitionProgress,
                        isCrossfading = liveState.phase == TransitionPhase.CROSSFADING,
                        accentOut = env.accentColor,
                        accentIn = RexColors.EmeraldGlow
                    )

                    Text(
                        text = liveState.reason,
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary
                    )

                    Button(
                        onClick = { playbackViewModel.triggerManualMixNow() },
                        enabled = liveState.nextRecommendedTrack != null,
                        colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.SwapHoriz, null, tint = Color.Black)
                        Spacer(Modifier.width(6.dp))
                        Text("Trigger Manual DJ Transition Now", color = Color.Black)
                    }
                }
            }
        }

        // Mixing, Crossfade & Smart Transitions
        item {
            RexGlassCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mixing & Crossfade", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)

                    ToggleRow(
                        title = "Automix (Crossfade & Gapless)",
                        subtitle = "Turn off for standard song-by-song playback with zero crossfade or gapless overlap",
                        checked = autoDjSettings.automixEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(automixEnabled = it))
                    }

                    ToggleRow(
                        title = "Auto Mixing (Auto DJ)",
                        subtitle = "Intelligent seamless transitions & smart queue flow (manual Play Next always stays first)",
                        checked = autoDjSettings.autoDjEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(autoDjEnabled = it))
                    }

                    ToggleRow(
                        title = "Continuous Equal-Power Crossfade",
                        subtitle = "Simultaneous Float32 PCM dual-deck blending with zero volume dips",
                        checked = autoDjSettings.crossfadeEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(crossfadeEnabled = it))
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Crossfade Duration", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                            Text("${"%.1f".format(autoDjSettings.crossfadeDurationSec)}s", style = MaterialTheme.typography.labelLarge, color = env.accentColor)
                        }
                        Slider(
                            value = autoDjSettings.crossfadeDurationSec,
                            onValueChange = {
                                audioLabViewModel.updateAutoDjSettings(
                                    autoDjSettings.copy(crossfadeDurationSec = it)
                                )
                            },
                            valueRange = 0f..autoDjSettings.maxCrossfadeDurationSec
                        )
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Maximum Slider Ceiling", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                            Text("${autoDjSettings.maxCrossfadeDurationSec.toInt()}s", style = MaterialTheme.typography.labelSmall, color = RexColors.IceCyan)
                        }
                        Slider(
                            value = autoDjSettings.maxCrossfadeDurationSec,
                            onValueChange = { maxVal ->
                                audioLabViewModel.updateAutoDjSettings(
                                    autoDjSettings.copy(
                                        maxCrossfadeDurationSec = maxVal,
                                        crossfadeDurationSec = autoDjSettings.crossfadeDurationSec.coerceAtMost(maxVal)
                                    )
                                )
                            },
                            valueRange = 8f..30f
                        )
                    }

                    Text("Smart Transitions", style = MaterialTheme.typography.titleMedium, color = RexColors.IceCyan)

                    ToggleRow(
                        title = "Beat Matching",
                        subtitle = "Align transition cues & match half/double-time BPM",
                        checked = autoDjSettings.beatMatchingEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(beatMatchingEnabled = it))
                    }

                    ToggleRow(
                        title = "Energy Matching",
                        subtitle = "Avoid jarring loudness drops between tracks",
                        checked = autoDjSettings.energyMatchingEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(energyMatchingEnabled = it))
                    }

                    ToggleRow(
                        title = "Harmonic Camelot Matching",
                        subtitle = "Prioritize compatible musical keys (1A–12B)",
                        checked = autoDjSettings.harmonicMatchingEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(harmonicMatchingEnabled = it))
                    }

                    ToggleRow(
                        title = "DJ Bass Swap (<180Hz)",
                        subtitle = "Smoothly swap sub-bass during crossfades to keep kicks punchy",
                        checked = autoDjSettings.bassSwapEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(bassSwapEnabled = it))
                    }

                    ToggleRow(
                        title = "Auto-Skip Silent Parts",
                        subtitle = "Detects & skips silent intros, completely silent gaps & outros while keeping lyrics synced",
                        checked = autoDjSettings.autoSkipSilenceEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(autoSkipSilenceEnabled = it))
                    }
                }
            }
        }
    }
}

@Composable
private fun DeckCard(
    label: String,
    deck: DeckSnapshot,
    accent: Color,
    modifier: Modifier = Modifier
) {
    RexGlassCard(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        tint = accent.copy(alpha = 0.12f),
        contentPadding = PaddingValues(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = accent)
            Row(verticalAlignment = Alignment.CenterVertically) {
                RexArtwork(deck.track?.artworkUri, deck.track?.title ?: "Empty", size = 40.dp, cornerRadius = 10.dp)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        deck.track?.title ?: "Idle",
                        style = MaterialTheme.typography.labelLarge,
                        color = RexColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        deck.bpm?.let { "${it.toInt()} BPM ${deck.musicalKey.orEmpty()}" } ?: "Waiting...",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
            LinearProgressIndicator(
                progress = { deck.gain.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                color = accent,
                trackColor = RexColors.TextSecondary.copy(alpha = 0.18f)
            )
            Text(
                "${formatDurationMs(deck.positionMs)} / ${formatDurationMs(deck.durationMs)} • ${(deck.gain * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.TextSecondary
            )
        }
    }
}

@Composable
private fun CrossfadeEnvelopeCanvas(
    progress: Float,
    isCrossfading: Boolean,
    accentOut: Color,
    accentIn: Color
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp)
    ) {
        val w = size.width
        val h = size.height
        val steps = 48

        val outPath = Path()
        val inPath = Path()
        for (i in 0..steps) {
            val t = i.toFloat() / steps.toFloat()
            val x = t * w
            val yOut = h - CrossfadeCurve.equalPowerOut(t) * (h - 10f) - 5f
            val yIn = h - CrossfadeCurve.equalPowerIn(t) * (h - 10f) - 5f
            if (i == 0) {
                outPath.moveTo(x, yOut)
                inPath.moveTo(x, yIn)
            } else {
                outPath.lineTo(x, yOut)
                inPath.lineTo(x, yIn)
            }
        }
        drawPath(outPath, color = accentOut.copy(alpha = 0.85f), style = Stroke(width = 4f, cap = StrokeCap.Round))
        drawPath(inPath, color = accentIn.copy(alpha = 0.85f), style = Stroke(width = 4f, cap = StrokeCap.Round))

        if (isCrossfading) {
            val cursorX = progress.coerceIn(0f, 1f) * w
            drawLine(
                color = Color.White,
                start = Offset(cursorX, 0f),
                end = Offset(cursorX, h),
                strokeWidth = 3f
            )
        }
    }
}

@Composable
fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
        }
        Spacer(Modifier.width(12.dp))
        RexLiquidToggle(
            checked = checked,
            onCheckedChange = onCheckedChange,
            isOverlaySurface = false
        )
    }
}
