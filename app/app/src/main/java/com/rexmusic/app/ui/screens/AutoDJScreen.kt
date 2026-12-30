package com.rexmusic.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Waves
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.audio.autodj.AiDjPackState
import com.rexmusic.app.audio.autodj.AiDjPackStatus
import com.rexmusic.app.audio.crossfade.CrossfadeCurve
import com.rexmusic.app.domain.model.DeckSnapshot
import com.rexmusic.app.domain.model.DjTransitionStyle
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
    val aiPackState by audioLabViewModel.aiDjPackState.collectAsStateWithLifecycle()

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
                Column(Modifier.weight(1f)) {
                    Text("AI Party DJ & Automix", style = MaterialTheme.typography.headlineSmall, color = RexColors.TextPrimary)
                    Text(
                        if (liveState.isOnlineMode) "Online Live DSP Engine • Beat, EQ, Filter & Echo"
                        else "Offline Dual-Deck PCM Engine • Zero Latency",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.EmeraldGlow
                    )
                }
            }
        }

        // 1. Live Dual-Deck AI Mixer Console (manual trigger removed — automatic DJ transitions only)
        item {
            RexGlassCard(tint = env.accentColor.copy(alpha = 0.14f)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.AutoAwesome, null, tint = RexColors.EmeraldGlow)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = when (liveState.phase) {
                                    TransitionPhase.CROSSFADING -> "${liveState.activeStyle.shortLabel} (${(liveState.transitionProgress * 100).toInt()}%)"
                                    TransitionPhase.PRELOADING -> "Ready • ${liveState.activeStyle.label}"
                                    else -> "Dual-Deck AI Mixer"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = RexColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        liveState.compatibilityScore?.let { score ->
                            Text(
                                text = "${(score * 100).toInt()}% Vibe Fit",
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

                    // Live Club DSP Meters (Bass Kill, Filter Sweep, Dub Echo, Tempo Lock)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DjTelemetryPill(
                            label = "Filter",
                            value = "${(liveState.filterSweepAmount * 100).toInt()}%",
                            active = liveState.filterSweepAmount > 0.05f,
                            accent = RexColors.IceCyan,
                            modifier = Modifier.weight(1f)
                        )
                        DjTelemetryPill(
                            label = "Echo",
                            value = "${(liveState.echoWetAmount * 100).toInt()}%",
                            active = liveState.echoWetAmount > 0.05f,
                            accent = RexColors.EmeraldGlow,
                            modifier = Modifier.weight(1f)
                        )
                        DjTelemetryPill(
                            label = "Tempo",
                            value = if (kotlin.math.abs(liveState.tempoSyncRatio - 1f) > 0.006f)
                                "${"%.2f".format(liveState.tempoSyncRatio)}×" else "Locked",
                            active = kotlin.math.abs(liveState.tempoSyncRatio - 1f) > 0.006f,
                            accent = env.accentColor,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    CrossfadeEnvelopeCanvas(
                        progress = liveState.transitionProgress,
                        isCrossfading = liveState.phase == TransitionPhase.CROSSFADING,
                        accentOut = env.accentColor,
                        accentIn = RexColors.EmeraldGlow
                    )

                    Text(
                        text = liveState.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = RexColors.TextSecondary
                    )
                }
            }
        }

        // 2. GitHub In-App AI DJ Neural Stem Pack Downloader
        item {
            AiDjPackDownloadCard(
                packState = aiPackState,
                accentColor = env.accentColor,
                onDownload = audioLabViewModel::downloadAiDjPack,
                onCancel = audioLabViewModel::cancelAiDjPackDownload,
                onDelete = audioLabViewModel::deleteAiDjPack
            )
        }

        // 3. Transition Style Picker
        item {
            RexGlassCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("DJ Mixing Style", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                    Text(
                        "Pick a signature club technique or let Smart Auto match BPM, vibe tags & energy.",
                        style = MaterialTheme.typography.bodySmall,
                        color = RexColors.TextSecondary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DjTransitionStyle.entries.forEach { style ->
                            val selected = autoDjSettings.transitionStyle == style
                            val lockedHint = style == DjTransitionStyle.STEM_VOCAL_MASHUP && !aiPackState.isReady
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    audioLabViewModel.updateAutoDjSettings(
                                        autoDjSettings.copy(transitionStyle = style)
                                    )
                                },
                                label = {
                                    Text(if (lockedHint) "${style.shortLabel} (Pack)" else style.shortLabel)
                                }
                            )
                        }
                    }
                    Text(
                        text = autoDjSettings.transitionStyle.subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = RexColors.IceCyan
                    )
                }
            }
        }

        // 4. Core Mixing & Smart Transition Controls
        item {
            RexGlassCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Mixing Controls", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)

                    ToggleRow(
                        title = "Automix (Crossfade & Gapless)",
                        subtitle = "Turn off for standard song-by-song playback with zero overlap",
                        checked = autoDjSettings.automixEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(automixEnabled = it))
                    }

                    ToggleRow(
                        title = "Auto Mixing (AI Party DJ)",
                        subtitle = "Automatically blends queued tracks using live BPM, EQ, filters & vibes",
                        checked = autoDjSettings.autoDjEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(autoDjEnabled = it))
                    }

                    ToggleRow(
                        title = "Equal-Power Crossfade",
                        subtitle = "Smooth blend envelope with zero loudness dips",
                        checked = autoDjSettings.crossfadeEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(crossfadeEnabled = it))
                    }

                    Column {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Transition Blend Window", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                            Text("${"%.1f".format(autoDjSettings.crossfadeDurationSec)}s", style = MaterialTheme.typography.labelLarge, color = env.accentColor)
                        }
                        Slider(
                            value = autoDjSettings.crossfadeDurationSec,
                            onValueChange = {
                                audioLabViewModel.updateAutoDjSettings(
                                    autoDjSettings.copy(crossfadeDurationSec = it)
                                )
                            },
                            valueRange = 2f..autoDjSettings.maxCrossfadeDurationSec
                        )
                    }

                    ToggleRow(
                        title = "Pitch-Safe Tempo Sync",
                        subtitle = "Locks incoming BPM smoothly without chipmunk pitch distortion",
                        checked = autoDjSettings.tempoSyncEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(tempoSyncEnabled = it))
                    }

                    ToggleRow(
                        title = "DJ Bass Swap (<175 Hz)",
                        subtitle = "Kills incoming sub-bass until the drop so kicks never clash",
                        checked = autoDjSettings.bassSwapEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(bassSwapEnabled = it))
                    }

                    ToggleRow(
                        title = "Resonant Filter Sweeps",
                        subtitle = "High-pass tension sweep on outgoing track & warm low-pass reveal",
                        checked = autoDjSettings.filterSweepEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(filterSweepEnabled = it))
                    }

                    ToggleRow(
                        title = "Tempo-Synced Echo Out",
                        subtitle = "Adds damped 3/4-beat stereo echo tail on big BPM jumps",
                        checked = autoDjSettings.echoOutEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(echoOutEnabled = it))
                    }

                    ToggleRow(
                        title = "AI Vocal Stem Mashups",
                        subtitle = "Uses downloaded GitHub AI pack when RAM & buffered tail allow",
                        checked = autoDjSettings.aiStemMashupEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(aiStemMashupEnabled = it))
                    }

                    ToggleRow(
                        title = "Auto-Skip Silent Parts",
                        subtitle = "Skips dead intros/outros while keeping synced lyrics aligned",
                        checked = autoDjSettings.autoSkipSilenceEnabled
                    ) {
                        audioLabViewModel.updateAutoDjSettings(autoDjSettings.copy(autoSkipSilenceEnabled = it))
                    }
                }
            }
        }

        // 5. User-Friendly Explainer Cards ("How AI Party DJ Works")
        item {
            RexGlassCard(tint = RexColors.IceCyan.copy(alpha = 0.08f)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Info, null, tint = RexColors.IceCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("How AI Party DJ Works", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                    }
                    Text(
                        "Unlike a basic volume crossfade, RexMusic runs real-time DJ audio processors directly on both decks for Online (Spotify & YouTube Music) and Offline tracks — completely free and on your device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = RexColors.TextSecondary
                    )
                    ExplainerRow(
                        icon = Icons.Rounded.Speed,
                        title = "Live Beat & Vibe Analysis",
                        body = "Detects tempo (BPM), energy, bass/vocal balance, and vibe tags (Energetic, Pop, Party, Chill) straight from the playing audio."
                    )
                    ExplainerRow(
                        icon = Icons.Rounded.Equalizer,
                        title = "Beat-Locked Bass Swap & EQ",
                        body = "Only one song owns the sub-bass at a time. Incoming kicks enter muted, then swap cleanly mid-blend so mixes stay punchy."
                    )
                    ExplainerRow(
                        icon = Icons.Rounded.Waves,
                        title = "Filter Sweeps & Dub Echo Tails",
                        body = "Builds club tension with sweeping high-pass/low-pass filters and lets vocals echo naturally when jumping between tempos."
                    )
                    ExplainerRow(
                        icon = Icons.Rounded.GraphicEq,
                        title = "Optional On-Device AI Stem Mashup",
                        body = "Downloading the 28.3 MB MIT pack from our GitHub separates outgoing vocals from beats on short transition windows (~6s) to create DJ-style mashups. If skipped or RAM is low, it falls back seamlessly to smart EQ vocal carving."
                    )
                    Text(
                        "Online data note: Preloading Deck B buffers only the next queued song ~20s before the transition, and only while Auto DJ or Crossfade is turned on.",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AiDjPackDownloadCard(
    packState: AiDjPackState,
    accentColor: Color,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    RexGlassCard(
        tint = if (packState.isReady) RexColors.EmeraldGlow.copy(alpha = 0.14f) else accentColor.copy(alpha = 0.10f)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (packState.isReady) "AI Party DJ Pack Installed" else "Download AI Party DJ Pack",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = RexColors.TextPrimary
                    )
                    Text(
                        text = "UVR MDX-Net v3 (MIT) • 28.3 MB • Hosted on RexMusic GitHub",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary
                    )
                }
                if (packState.isReady) {
                    Icon(Icons.Rounded.CheckCircle, "Installed", tint = RexColors.EmeraldGlow)
                }
            }

            Text(
                text = when (packState.status) {
                    AiDjPackStatus.NOT_INSTALLED ->
                        "Downloads directly inside RexMusic (no browser needed) with SHA-256 verification. Unlocks real on-device neural vocal stem separation for DJ mashups."
                    AiDjPackStatus.DOWNLOADING ->
                        "Downloading from GitHub: ${"%.1f".format(packState.downloadedBytes / 1048576f)} / ${"%.1f".format(packState.totalBytes / 1048576f)} MB (${(packState.progress * 100).toInt()}%)"
                    AiDjPackStatus.VERIFYING ->
                        "Verifying SHA-256 integrity on device..."
                    AiDjPackStatus.INSTALLED ->
                        "Ready for offline & online vocal-over-beat mashups. Runs 100% locally on your device — zero audio ever leaves your phone."
                    AiDjPackStatus.ERROR ->
                        packState.errorMessage ?: "Download failed. Please retry."
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (packState.status == AiDjPackStatus.ERROR) RexColors.CrimsonRose else RexColors.TextSecondary
            )

            if (packState.status == AiDjPackStatus.DOWNLOADING || packState.status == AiDjPackStatus.VERIFYING) {
                LinearProgressIndicator(
                    progress = { if (packState.status == AiDjPackStatus.VERIFYING) 1f else packState.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(50)),
                    color = RexColors.EmeraldGlow
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (packState.status) {
                    AiDjPackStatus.NOT_INSTALLED, AiDjPackStatus.ERROR -> {
                        Button(
                            onClick = onDownload,
                            colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Download, null, tint = Color.Black, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(
                                if (packState.status == AiDjPackStatus.ERROR) "Retry Download (28.3 MB)" else "Download In-App (28.3 MB)",
                                color = Color.Black,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                    AiDjPackStatus.DOWNLOADING, AiDjPackStatus.VERIFYING -> {
                        OutlinedButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.Close, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel Download")
                        }
                    }
                    AiDjPackStatus.INSTALLED -> {
                        OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth()) {
                            Icon(Icons.Rounded.DeleteOutline, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Remove AI Pack (Free 28.3 MB)", color = RexColors.CrimsonRose)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExplainerRow(icon: ImageVector, title: String, body: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(RexColors.EmeraldGlow.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(16.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = RexColors.TextPrimary)
            Text(body, style = MaterialTheme.typography.bodySmall, color = RexColors.TextSecondary)
        }
    }
}

@Composable
private fun DjTelemetryPill(
    label: String,
    value: String,
    active: Boolean,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) accent.copy(alpha = 0.18f) else RexColors.TextSecondary.copy(alpha = 0.08f))
            .border(
                BorderStroke(0.8.dp, if (active) accent.copy(alpha = 0.55f) else RexColors.TextSecondary.copy(alpha = 0.18f)),
                RoundedCornerShape(12.dp)
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary, maxLines = 1)
        Text(value, style = MaterialTheme.typography.labelLarge, color = if (active) accent else RexColors.TextPrimary, maxLines = 1)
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (deck.lowKilled) {
                    Text(
                        "LOW CUT",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.CrimsonRose,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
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
                        deck.bpm?.let { "${it.toInt()} BPM ${deck.musicalKey.orEmpty()}" } ?: "Analyzing...",
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary,
                        maxLines = 1
                    )
                }
            }
            if (deck.vibeTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    deck.vibeTags.take(2).forEach { tag ->
                        Text(
                            text = tag,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(accent.copy(alpha = 0.14f))
                                .padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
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
                color = RexColors.TextSecondary,
                maxLines = 1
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
            .height(58.dp)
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
            .clickable { onCheckedChange(!checked) }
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
