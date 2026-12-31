package com.rexmusic.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.ImportExport
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.audio.dsp.ConvolverProcessor
import com.rexmusic.app.domain.model.DspPresetType
import com.rexmusic.app.domain.model.GRAPHIC_EQ_FREQUENCIES_HZ
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.LoudnessNormalizationPreset
import com.rexmusic.app.domain.model.ParametricFilterType
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.RexLiquidButton
import com.rexmusic.app.ui.components.RexLiquidToggle
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexGlassEnvironment
import com.rexmusic.app.ui.viewmodel.AudioLabViewModel

@Composable
fun EqualizerScreen(
    audioLabViewModel: AudioLabViewModel,
    onBack: (() -> Unit)? = null,
    onOpenDeviceProfiles: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val settings by audioLabViewModel.dspSettings.collectAsStateWithLifecycle()
    val status by audioLabViewModel.dspStatus.collectAsStateWithLifecycle()
    val activeDevice by audioLabViewModel.activeDevice.collectAsStateWithLifecycle()
    val crossfadeSettings by audioLabViewModel.crossfadeSettings.collectAsStateWithLifecycle()

    var showJsonDialog by remember { mutableStateOf(false) }
    var jsonText by remember { mutableStateOf("") }
    var jsonError by remember { mutableStateOf<String?>(null) }

    val irPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            audioLabViewModel.updateDsp(
                settings.copy(
                    convolutionEnabled = true,
                    convolutionIrName = "Custom IR",
                    convolutionIrUri = uri.toString()
                )
            )
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = rexChromeBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
                        }
                    }
                    Column {
                        Text("Audio Lab & DSP", style = MaterialTheme.typography.headlineMedium, color = RexColors.TextPrimary)
                        Text(
                            "${status.activeEngineName} • ${status.sampleRateHz} Hz",
                            style = MaterialTheme.typography.labelSmall,
                            color = RexColors.IceCyan
                        )
                    }
                }
                Row {
                    IconButton(onClick = {
                        jsonText = audioLabViewModel.exportDspJson()
                        jsonError = null
                        showJsonDialog = true
                    }) {
                        Icon(Icons.Rounded.ImportExport, "Import/Export", tint = RexColors.TextPrimary)
                    }
                    IconButton(onClick = { audioLabViewModel.resetDsp() }) {
                        Icon(Icons.Rounded.RestartAlt, "Reset DSP", tint = RexColors.TextPrimary)
                    }
                }
            }
        }

        // Top Playback Flow: Crossfade, Gapless & Auto-Skip Silence
        item {
            RexGlassCard(tint = eqCardTint(env, RexColors.EmeraldGlow, legacyAlpha = 0.12f, glassWeight = 0.16f)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Tune, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Playback Flow & Crossfade", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                    }

                    ToggleRow(
                        title = "Gapless Playback",
                        subtitle = if (crossfadeSettings.gaplessEnabled) {
                            "Enabled — seamless zero-silence transitions between tracks"
                        } else {
                            "Off — standard song-by-song playback"
                        },
                        checked = crossfadeSettings.gaplessEnabled
                    ) { enabled ->
                        audioLabViewModel.updateCrossfadeSettings(crossfadeSettings.copy(gaplessEnabled = enabled))
                    }

                    ToggleRow(
                        title = "Equal-Power Crossfade",
                        subtitle = if (crossfadeSettings.crossfadeEnabled) {
                            "Blends outgoing & incoming tracks smoothly (${"%.1f".format(crossfadeSettings.crossfadeDurationSec)}s)"
                        } else {
                            "Off — no overlap between tracks"
                        },
                        checked = crossfadeSettings.crossfadeEnabled
                    ) { enabled ->
                        audioLabViewModel.updateCrossfadeSettings(crossfadeSettings.copy(crossfadeEnabled = enabled))
                    }

                    if (crossfadeSettings.crossfadeEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Crossfade Duration", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextPrimary)
                            Text("${"%.1f".format(crossfadeSettings.crossfadeDurationSec)}s", style = MaterialTheme.typography.labelLarge, color = RexColors.EmeraldGlow)
                        }
                        Slider(
                            value = crossfadeSettings.crossfadeDurationSec,
                            onValueChange = { dur ->
                                audioLabViewModel.updateCrossfadeSettings(crossfadeSettings.copy(crossfadeDurationSec = dur))
                            },
                            valueRange = 0f..crossfadeSettings.maxCrossfadeDurationSec
                        )
                    }

                    ToggleRow(
                        title = "Auto-Skip Silent Parts",
                        subtitle = if (crossfadeSettings.autoSkipSilenceEnabled) {
                            "Detects & skips silent intros, dead air & outros with synced lyrics"
                        } else {
                            "Off — plays original silent intros, pauses & outros"
                        },
                        checked = crossfadeSettings.autoSkipSilenceEnabled
                    ) { enabled ->
                        audioLabViewModel.updateCrossfadeSettings(crossfadeSettings.copy(autoSkipSilenceEnabled = enabled))
                    }
                }
            }
        }

        // Device Route & Bypass Card
        item {
            RexGlassCard(tint = eqCardTint(env, env.accentColor, legacyAlpha = 0.14f, glassWeight = 0.20f)) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Output: ${activeDevice.displayName}", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                            val loudnessNote = if (settings.loudnessEnabled) " • LUFS ${"%+.1f".format(status.loudnessGainDb)} dB" else ""
                            Text(
                                "Profile: ${settings.presetName} • Limiter GR: ${"%.1f".format(status.limiterGainReductionDb)} dB$loudnessNote",
                                style = MaterialTheme.typography.bodyMedium,
                                color = RexColors.TextSecondary
                            )
                        }
                        RexLiquidToggle(
                            checked = !settings.bypassed,
                            onCheckedChange = { audioLabViewModel.toggleBypass() },
                            activeColor = env.accentColor,
                            isOverlaySurface = false
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = onOpenDeviceProfiles) {
                            Icon(Icons.Rounded.Headphones, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Device Profiles")
                        }
                        val saveContentTint = if (env.isVinylStudio && !env.isLightTheme) Color(0xFF18191C) else Color.White
                        RexLiquidButton(
                            onClick = { audioLabViewModel.updateDsp(settings, persistToDevice = true) },
                            tint = env.accentColor
                        ) {
                            Icon(Icons.Rounded.Save, null, tint = saveContentTint)
                            Spacer(Modifier.width(6.dp))
                            Text("Save to Device", color = saveContentTint)
                        }
                    }
                }
            }
        }

        // Presets Row
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(DspPresetType.entries) { preset ->
                    val selected = settings.presetName == preset.label
                    FilterChip(
                        selected = selected,
                        onClick = { audioLabViewModel.applyPreset(preset) },
                        label = { Text(preset.label) },
                        shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                        colors = eqFilterChipColors(env),
                        border = eqFilterChipBorder(env, selected)
                    )
                }
            }
        }

        // 10-Band Graphic Equalizer + Curve
        item {
            RexGlassCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "10-Band Graphic Equalizer",
                            style = MaterialTheme.typography.titleLarge,
                            color = RexColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        AudioLabCardResetButton(
                            accent = env.accentColor,
                            onClick = { audioLabViewModel.resetGraphicEq() }
                        )
                    }
                    EqCurvePreviewCanvas(
                        bandsDb = settings.graphicBandsDb,
                        accent = env.accentColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(92.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Preamp Gain", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextPrimary)
                        Text("${"%+.1f".format(settings.preampDb)} dB", style = MaterialTheme.typography.labelLarge, color = env.accentColor)
                    }
                    Slider(
                        value = settings.preampDb,
                        onValueChange = { v ->
                            audioLabViewModel.updateDsp(settings.copy(preampDb = v, presetName = "Custom"))
                        },
                        valueRange = -15f..15f
                    )

                    GRAPHIC_EQ_FREQUENCIES_HZ.forEachIndexed { idx, freq ->
                        val gain = settings.graphicBandsDb.getOrElse(idx) { 0f }
                        val freqLabel = if (freq >= 1000f) "${(freq / 1000f).toInt()} kHz" else "${freq.toInt()} Hz"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = freqLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = RexColors.TextSecondary,
                                modifier = Modifier.width(56.dp)
                            )
                            Slider(
                                value = gain,
                                onValueChange = { v ->
                                    val updated = settings.graphicBandsDb.toMutableList()
                                    while (updated.size < 10) updated.add(0f)
                                    updated[idx] = v
                                    audioLabViewModel.updateDsp(
                                        settings.copy(graphicBandsDb = updated, presetName = "Custom")
                                    )
                                },
                                valueRange = -15f..15f,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${"%+.1f".format(gain)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = RexColors.TextPrimary,
                                modifier = Modifier.width(42.dp)
                            )
                        }
                    }
                }
            }
        }

        // Parametric Equalizer
        item {
            RexGlassCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Parametric Equalizer (5 Bands)",
                            style = MaterialTheme.typography.titleLarge,
                            color = RexColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        AudioLabCardResetButton(
                            accent = env.accentColor,
                            onClick = { audioLabViewModel.resetParametricEq() }
                        )
                    }
                    settings.parametricBands.forEachIndexed { idx, band ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "Band ${idx + 1}: ${band.frequencyHz.toInt()} Hz • Q=${"%.2f".format(band.q)} (${band.filterType.label})",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = RexColors.TextPrimary
                                )
                                RexLiquidToggle(
                                    checked = band.enabled,
                                    onCheckedChange = { en ->
                                        val list = settings.parametricBands.toMutableList()
                                        list[idx] = band.copy(enabled = en)
                                        audioLabViewModel.updateDsp(settings.copy(parametricBands = list, presetName = "Custom"))
                                    },
                                    activeColor = env.accentColor,
                                    isOverlaySurface = false
                                )
                            }
                            if (band.enabled) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(ParametricFilterType.entries) { fType ->
                                        val selected = band.filterType == fType
                                        FilterChip(
                                            selected = selected,
                                            onClick = {
                                                val list = settings.parametricBands.toMutableList()
                                                list[idx] = band.copy(filterType = fType)
                                                audioLabViewModel.updateDsp(settings.copy(parametricBands = list))
                                            },
                                            label = { Text(fType.label) },
                                            shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                                            colors = eqFilterChipColors(env),
                                            border = eqFilterChipBorder(env, selected)
                                        )
                                    }
                                }
                                Text("Frequency: ${band.frequencyHz.toInt()} Hz", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                                Slider(
                                    value = band.frequencyHz,
                                    onValueChange = { f ->
                                        val list = settings.parametricBands.toMutableList()
                                        list[idx] = band.copy(frequencyHz = f)
                                        audioLabViewModel.updateDsp(settings.copy(parametricBands = list))
                                    },
                                    valueRange = 30f..16000f
                                )
                                Text("Gain: ${"%+.1f".format(band.gainDb)} dB", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                                Slider(
                                    value = band.gainDb,
                                    onValueChange = { g ->
                                        val list = settings.parametricBands.toMutableList()
                                        list[idx] = band.copy(gainDb = g)
                                        audioLabViewModel.updateDsp(settings.copy(parametricBands = list))
                                    },
                                    valueRange = -15f..15f
                                )
                                Text("Q Factor: ${"%.2f".format(band.q)}", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                                Slider(
                                    value = band.q,
                                    onValueChange = { q ->
                                        val list = settings.parametricBands.toMutableList()
                                        list[idx] = band.copy(q = q)
                                        audioLabViewModel.updateDsp(settings.copy(parametricBands = list))
                                    },
                                    valueRange = 0.3f..10.0f
                                )
                            }
                        }
                    }
                }
            }
        }

        // Bass, Treble, Dynamics & Spatial Effects
        item {
            RexGlassCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "JamesDSP-Inspired Audio Effects",
                            style = MaterialTheme.typography.titleLarge,
                            color = RexColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        AudioLabCardResetButton(
                            accent = env.accentColor,
                            onClick = { audioLabViewModel.resetEffects() }
                        )
                    }

                    Text("Bass Boost (${(settings.bassBoostStrength * 100).toInt()}% @ ${settings.bassBoostFreqHz.toInt()} Hz)", style = MaterialTheme.typography.labelLarge, color = RexColors.TextPrimary)
                    Slider(
                        value = settings.bassBoostStrength,
                        onValueChange = { audioLabViewModel.updateDsp(settings.copy(bassBoostStrength = it, presetName = "Custom")) },
                        valueRange = 0f..1f
                    )
                    if (settings.bassBoostStrength > 0.02f) {
                        Text("Bass Crossover Frequency: ${settings.bassBoostFreqHz.toInt()} Hz", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.bassBoostFreqHz,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(bassBoostFreqHz = it, presetName = "Custom")) },
                            valueRange = 45f..160f
                        )
                    }

                    Text("Treble Brilliance (${"%+.1f".format(settings.trebleGainDb)} dB)", style = MaterialTheme.typography.labelLarge, color = RexColors.TextPrimary)
                    Slider(
                        value = settings.trebleGainDb,
                        onValueChange = { audioLabViewModel.updateDsp(settings.copy(trebleGainDb = it, presetName = "Custom")) },
                        valueRange = -12f..12f
                    )

                    Text("Stereo Soundstage Width (${"%.2f".format(settings.stereoWidth)}x)", style = MaterialTheme.typography.labelLarge, color = RexColors.TextPrimary)
                    Slider(
                        value = settings.stereoWidth,
                        onValueChange = { audioLabViewModel.updateDsp(settings.copy(stereoWidth = it)) },
                        valueRange = 0.2f..1.8f
                    )

                    ToggleRow(
                        "Volume / Loudness Normalization",
                        "${settings.loudnessPreset.label} (${settings.loudnessTargetLufs.toInt()} LUFS) • Matches volume across tracks",
                        settings.loudnessEnabled
                    ) {
                        audioLabViewModel.updateDsp(settings.copy(loudnessEnabled = it), immediatePersist = true)
                    }
                    if (settings.loudnessEnabled) {
                        Text(
                            "Normalization Level Preset",
                            style = MaterialTheme.typography.labelLarge,
                            color = RexColors.TextPrimary
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(LoudnessNormalizationPreset.entries) { preset ->
                                val isChosen = settings.loudnessPreset == preset ||
                                    kotlin.math.abs(settings.loudnessTargetLufs - preset.targetLufs) < 0.8f
                                FilterChip(
                                    selected = isChosen,
                                    onClick = { audioLabViewModel.applyLoudnessPreset(preset, enabled = true) },
                                    label = { Text("${preset.label} (${preset.targetLufs.toInt()} LUFS)") },
                                    shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                                    colors = eqFilterChipColors(env),
                                    border = eqFilterChipBorder(env, isChosen)
                                )
                            }
                        }
                        Text(
                            text = settings.loudnessPreset.summary,
                            style = MaterialTheme.typography.labelSmall,
                            color = RexColors.TextSecondary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Target Loudness (${settings.loudnessTargetLufs.toInt()} LUFS)",
                                style = MaterialTheme.typography.labelSmall,
                                color = RexColors.TextSecondary
                            )
                            Text(
                                "Gain ${"%+.1f".format(status.loudnessGainDb)} dB",
                                style = MaterialTheme.typography.labelSmall,
                                color = RexColors.EmeraldGlow
                            )
                        }
                        Slider(
                            value = settings.loudnessTargetLufs,
                            onValueChange = { target ->
                                audioLabViewModel.updateDsp(
                                    settings.copy(
                                        loudnessTargetLufs = target,
                                        loudnessPreset = com.rexmusic.app.domain.model.DspSettings.resolvePresetForLufs(target)
                                    )
                                )
                            },
                            valueRange = -20f..-8f
                        )
                    }

                    ToggleRow("Dynamic Range Compressor", "Ratio ${"%.1f".format(settings.compressorRatio)}:1 @ ${settings.compressorThresholdDb.toInt()} dB", settings.compressorEnabled) {
                        audioLabViewModel.updateDsp(settings.copy(compressorEnabled = it))
                    }
                    if (settings.compressorEnabled) {
                        Text("Threshold: ${settings.compressorThresholdDb.toInt()} dB", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.compressorThresholdDb,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(compressorThresholdDb = it)) },
                            valueRange = -36f..-4f
                        )
                        Text("Compression Ratio: ${"%.1f".format(settings.compressorRatio)}:1", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.compressorRatio,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(compressorRatio = it)) },
                            valueRange = 1.5f..8.0f
                        )
                    }

                    ToggleRow("Brickwall Limiter", "Prevents clipping at ${"%.1f".format(settings.limiterCeilingDb)} dBFS", settings.limiterEnabled) {
                        audioLabViewModel.updateDsp(settings.copy(limiterEnabled = it))
                    }
                    if (settings.limiterEnabled) {
                        Text("Limiter Ceiling: ${"%.1f".format(settings.limiterCeilingDb)} dBFS", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.limiterCeilingDb,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(limiterCeilingDb = it)) },
                            valueRange = -4.0f..-0.1f
                        )
                    }

                    ToggleRow("BS2B Headphone Crossfeed", "Natural acoustic speaker cross-ear blend", settings.crossfeedEnabled) {
                        audioLabViewModel.updateDsp(settings.copy(crossfeedEnabled = it))
                    }
                    if (settings.crossfeedEnabled) {
                        Text("Crossfeed Blend: ${(settings.crossfeedStrength * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.crossfeedStrength,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(crossfeedStrength = it)) },
                            valueRange = 0.1f..1.0f
                        )
                    }

                    ToggleRow("Schroeder Stereo Reverb", "Wet mix ${(settings.reverbWetMix * 100).toInt()}%", settings.reverbEnabled) {
                        audioLabViewModel.updateDsp(settings.copy(reverbEnabled = it))
                    }
                    if (settings.reverbEnabled) {
                        Text("Room Size: ${(settings.reverbRoomSize * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.reverbRoomSize,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(reverbRoomSize = it)) },
                            valueRange = 0.1f..0.95f
                        )
                        Text("Reverb Wet Mix: ${(settings.reverbWetMix * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.reverbWetMix,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(reverbWetMix = it)) },
                            valueRange = 0.05f..0.6f
                        )
                    }

                    ToggleRow("Partitioned FFT Convolver", "Active IR: ${settings.convolutionIrName}", settings.convolutionEnabled) {
                        audioLabViewModel.updateDsp(settings.copy(convolutionEnabled = it))
                    }
                    if (settings.convolutionEnabled) {
                        Text("Impulse Wet Mix: ${(settings.convolutionWetMix * 100).toInt()}%", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                        Slider(
                            value = settings.convolutionWetMix,
                            onValueChange = { audioLabViewModel.updateDsp(settings.copy(convolutionWetMix = it)) },
                            valueRange = 0.05f..0.8f
                        )
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(ConvolverProcessor.BUILT_IN_IRS) { irName ->
                                val selected = settings.convolutionIrName == irName
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        audioLabViewModel.updateDsp(
                                            settings.copy(convolutionIrName = irName, convolutionIrUri = null)
                                        )
                                    },
                                    label = { Text(irName) },
                                    shape = if (env.isLiquidGlass) CircleShape else FilterChipDefaults.shape,
                                    colors = eqFilterChipColors(env),
                                    border = eqFilterChipBorder(env, selected)
                                )
                            }
                        }
                        OutlinedButton(onClick = { irPickerLauncher.launch(arrayOf("audio/wav", "audio/x-wav", "*/*")) }) {
                            Icon(Icons.Rounded.FileOpen, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Load Custom .WAV / .IRS Impulse")
                        }
                    }
                }
            }
        }
    }

    if (showJsonDialog) {
        AlertDialog(
            onDismissRequest = { showJsonDialog = false },
            title = { Text("Import / Export EQ & DSP JSON") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(
                        value = jsonText,
                        onValueChange = { jsonText = it },
                        minLines = 6,
                        maxLines = 10
                    )
                    jsonError?.let { Text(it, color = RexColors.CrimsonRose) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val res = audioLabViewModel.importDspJson(jsonText)
                    if (res.isSuccess) showJsonDialog = false
                    else jsonError = res.exceptionOrNull()?.message ?: "Invalid JSON"
                }) { Text("Apply Imported JSON") }
            },
            dismissButton = {
                TextButton(onClick = { showJsonDialog = false }) { Text("Close") }
            }
        )
    }
}

private fun eqCardTint(
    env: RexGlassEnvironment,
    accent: Color,
    legacyAlpha: Float,
    glassWeight: Float
): Color = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
    accent.copy(alpha = glassWeight).compositeOver(base).copy(alpha = 0.56f)
} else {
    accent.copy(alpha = legacyAlpha)
}

@Composable
private fun eqFilterChipColors(env: RexGlassEnvironment) = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF070B14) else Color(0xFF0E162A)
    val isQuality = env.quality == LiquidGlassQuality.FULL_REFRACTION
    FilterChipDefaults.filterChipColors(
        containerColor = base.copy(alpha = if (isQuality) 0.40f else 0.72f),
        labelColor = RexColors.TextPrimary,
        iconColor = RexColors.TextPrimary,
        selectedContainerColor = env.accentColor.copy(alpha = if (isQuality) 0.28f else 0.26f)
            .compositeOver(base)
            .copy(alpha = if (isQuality) 0.54f else 0.82f),
        selectedLabelColor = Color.White,
        selectedLeadingIconColor = Color.White
    )
} else {
    FilterChipDefaults.filterChipColors()
}

@Composable
private fun eqFilterChipBorder(env: RexGlassEnvironment, selected: Boolean): BorderStroke? = if (env.isLiquidGlass) {
    val isQuality = env.quality == LiquidGlassQuality.FULL_REFRACTION
    if (selected) {
        BorderStroke(1.dp, env.accentColor.copy(alpha = if (isQuality) 0.82f else 0.72f))
    } else {
        BorderStroke(0.9.dp, Color.White.copy(alpha = if (isQuality) 0.30f else 0.20f))
    }
} else {
    FilterChipDefaults.filterChipBorder(enabled = true, selected = selected)
}

@Composable
fun EqCurvePreviewCanvas(
    bandsDb: List<Float>,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val midY = h / 2f

        // 0 dB center line
        drawLine(
            color = RexColors.TextSecondary.copy(alpha = 0.24f),
            start = Offset(0f, midY),
            end = Offset(w, midY),
            strokeWidth = 2f
        )

        if (bandsDb.isEmpty()) return@Canvas
        val path = Path()
        val fillPath = Path()
        val count = bandsDb.size
        val points = bandsDb.mapIndexed { idx, db ->
            val x = (idx.toFloat() / (count - 1).coerceAtLeast(1)) * w
            val norm = (db.coerceIn(-15f, 15f) / 15f)
            val y = midY - norm * (h * 0.42f)
            Offset(x, y)
        }

        points.forEachIndexed { idx, pt ->
            if (idx == 0) {
                path.moveTo(pt.x, pt.y)
                fillPath.moveTo(pt.x, h)
                fillPath.lineTo(pt.x, pt.y)
            } else {
                val prev = points[idx - 1]
                val cx = (prev.x + pt.x) / 2f
                path.cubicTo(cx, prev.y, cx, pt.y, pt.x, pt.y)
                fillPath.cubicTo(cx, prev.y, cx, pt.y, pt.x, pt.y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(accent.copy(alpha = 0.32f), Color.Transparent)
            )
        )
        drawPath(
            path = path,
            color = accent,
            style = Stroke(width = 4f, cap = StrokeCap.Round)
        )
        points.forEach { pt ->
            drawCircle(color = RexColors.TextPrimary, radius = 5f, center = pt)
        }
    }
}

@Composable
private fun AudioLabCardResetButton(
    accent: Color,
    onClick: () -> Unit
) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.RestartAlt,
            contentDescription = "Restore Default",
            tint = accent,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = "Restore",
            style = MaterialTheme.typography.labelMedium,
            color = accent
        )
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
