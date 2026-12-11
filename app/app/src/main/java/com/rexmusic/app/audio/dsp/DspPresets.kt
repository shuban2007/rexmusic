package com.rexmusic.app.audio.dsp

import com.rexmusic.app.domain.model.DspPresetType
import com.rexmusic.app.domain.model.DspSettings
import kotlinx.serialization.json.Json

object DspPresets {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun forPreset(type: DspPresetType): DspSettings {
        return when (type) {
            DspPresetType.FLAT -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
            )
            DspPresetType.BASS_BOOST -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(5.5f, 4.5f, 3.0f, 1.5f, 0f, 0f, 0f, 0.5f, 1.0f, 1.0f),
                preampDb = -2.0f,
                bassBoostStrength = 0.45f,
                bassBoostFreqHz = 85f
            )
            DspPresetType.DEEP_BASS -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(7.5f, 6.0f, 3.5f, 1.0f, -0.5f, 0f, 0.5f, 1.0f, 1.5f, 1.5f),
                preampDb = -3.5f,
                bassBoostStrength = 0.72f,
                bassBoostFreqHz = 72f,
                compressorEnabled = true,
                compressorThresholdDb = -16f
            )
            DspPresetType.VOCAL -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(-2.5f, -1.5f, -0.5f, 1.5f, 3.0f, 4.0f, 3.5f, 2.0f, 0.5f, 0f),
                preampDb = -1.5f
            )
            DspPresetType.ACOUSTIC -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(2.5f, 2.0f, 1.0f, 0.5f, 1.5f, 1.5f, 2.5f, 3.0f, 2.5f, 1.5f),
                preampDb = -1.5f,
                stereoWidth = 1.12f
            )
            DspPresetType.CLASSICAL -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(3.0f, 2.0f, 1.0f, 0f, -1.0f, 0f, 1.0f, 2.5f, 3.5f, 4.0f),
                preampDb = -2.0f,
                reverbEnabled = true,
                reverbRoomSize = 0.52f,
                reverbWetMix = 0.12f,
                stereoWidth = 1.15f
            )
            DspPresetType.ELECTRONIC -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(5.0f, 4.0f, 2.0f, -0.5f, -1.5f, 0.5f, 2.0f, 3.5f, 4.5f, 4.0f),
                preampDb = -2.5f,
                bassBoostStrength = 0.35f,
                stereoWidth = 1.2f
            )
            DspPresetType.ROCK -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(4.0f, 3.0f, 1.5f, -1.0f, -1.5f, 0.5f, 2.5f, 3.5f, 3.5f, 3.0f),
                preampDb = -2.0f,
                compressorEnabled = true,
                compressorThresholdDb = -18f,
                compressorRatio = 2.5f
            )
            DspPresetType.JAZZ -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(2.5f, 1.5f, 0.5f, 1.5f, -1.0f, -0.5f, 1.5f, 2.5f, 2.0f, 1.5f),
                preampDb = -1.0f,
                crossfeedEnabled = true,
                crossfeedStrength = 0.28f
            )
            DspPresetType.TREBLE_BOOST -> DspSettings(
                presetName = type.label,
                graphicBandsDb = listOf(0f, 0f, 0f, 0f, 0.5f, 1.5f, 3.0f, 4.5f, 5.5f, 6.0f),
                preampDb = -2.0f,
                trebleGainDb = 3.5f
            )
            DspPresetType.CUSTOM -> DspSettings(presetName = type.label)
        }
    }

    fun exportToJson(settings: DspSettings): String = json.encodeToString(settings)

    fun importFromJson(raw: String): Result<DspSettings> = runCatching {
        json.decodeFromString<DspSettings>(raw)
    }
}
