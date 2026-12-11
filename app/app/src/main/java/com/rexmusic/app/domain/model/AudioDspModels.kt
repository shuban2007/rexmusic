package com.rexmusic.app.domain.model

import kotlinx.serialization.Serializable

val GRAPHIC_EQ_FREQUENCIES_HZ = floatArrayOf(
    31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
)

enum class DspPresetType(val label: String) {
    FLAT("Flat"),
    BASS_BOOST("Bass Boost"),
    DEEP_BASS("Deep Bass"),
    VOCAL("Vocal"),
    ACOUSTIC("Acoustic"),
    CLASSICAL("Classical"),
    ELECTRONIC("Electronic"),
    ROCK("Rock"),
    JAZZ("Jazz"),
    TREBLE_BOOST("Treble Boost"),
    CUSTOM("Custom")
}

@Serializable
enum class LoudnessNormalizationPreset(
    val label: String,
    val targetLufs: Float,
    val summary: String
) {
    QUIET("Quiet", -19f, "-19 LUFS • Soft level, preserves dynamics"),
    NORMAL("Normal", -14f, "-14 LUFS • Spotify balanced default"),
    LOUD("Loud", -11f, "-11 LUFS • Boosted level for noisy rooms")
}

@Serializable
enum class ParametricFilterType(val label: String) {
    PEAKING("Peak"),
    LOW_SHELF("Low Shelf"),
    HIGH_SHELF("High Shelf"),
    LOW_PASS("Low Pass"),
    HIGH_PASS("High Pass")
}

@Serializable
data class ParametricBand(
    val id: Int,
    val frequencyHz: Float = 1000f,
    val q: Float = 1.0f,
    val gainDb: Float = 0f,
    val filterType: ParametricFilterType = ParametricFilterType.PEAKING,
    val enabled: Boolean = true
)

@Serializable
data class DspSettings(
    val bypassed: Boolean = false,
    val presetName: String = DspPresetType.FLAT.label,
    val graphicBandsDb: List<Float> = List(10) { 0f },
    val parametricBands: List<ParametricBand> = defaultParametricBands(),
    val preampDb: Float = 0f,
    val bassBoostStrength: Float = 0f,
    val bassBoostFreqHz: Float = 85f,
    val trebleGainDb: Float = 0f,
    val loudnessEnabled: Boolean = false,
    val loudnessPreset: LoudnessNormalizationPreset = LoudnessNormalizationPreset.NORMAL,
    val loudnessTargetLufs: Float = -14f,
    val compressorEnabled: Boolean = false,
    val compressorThresholdDb: Float = -18f,
    val compressorRatio: Float = 3.0f,
    val compressorAttackMs: Float = 12f,
    val compressorReleaseMs: Float = 120f,
    val compressorMakeupDb: Float = 2f,
    val limiterEnabled: Boolean = true,
    val limiterCeilingDb: Float = -0.3f,
    val stereoWidth: Float = 1.0f,
    val crossfeedEnabled: Boolean = false,
    val crossfeedStrength: Float = 0.35f,
    val reverbEnabled: Boolean = false,
    val reverbRoomSize: Float = 0.35f,
    val reverbDamping: Float = 0.45f,
    val reverbWetMix: Float = 0.15f,
    val convolutionEnabled: Boolean = false,
    val convolutionIrName: String = "Studio Room",
    val convolutionIrUri: String? = null,
    val convolutionWetMix: Float = 0.25f
) {
    companion object {
        fun resolvePresetForLufs(targetLufs: Float): LoudnessNormalizationPreset = when {
            targetLufs <= -16.5f -> LoudnessNormalizationPreset.QUIET
            targetLufs >= -12.5f -> LoudnessNormalizationPreset.LOUD
            else -> LoudnessNormalizationPreset.NORMAL
        }

        fun defaultParametricBands(): List<ParametricBand> = listOf(
            ParametricBand(0, 80f, 0.8f, 0f, ParametricFilterType.LOW_SHELF, false),
            ParametricBand(1, 320f, 1.1f, 0f, ParametricFilterType.PEAKING, false),
            ParametricBand(2, 1200f, 1.2f, 0f, ParametricFilterType.PEAKING, false),
            ParametricBand(3, 4500f, 1.1f, 0f, ParametricFilterType.PEAKING, false),
            ParametricBand(4, 11000f, 0.8f, 0f, ParametricFilterType.HIGH_SHELF, false)
        )
    }
}

enum class DeviceTypeCategory(val label: String, val priority: Int) {
    USB_DAC("USB DAC", 100),
    USB_HEADSET("USB Headset", 95),
    WIRED_HEADPHONES("Wired Headphones", 90),
    WIRED_HEADSET("Wired Headset", 88),
    BLUETOOTH_LE_AUDIO("Bluetooth LE Audio", 82),
    BLUETOOTH_A2DP("Bluetooth Audio", 80),
    BUILTIN_SPEAKER("Phone Speaker", 10),
    OTHER("Audio Output", 5)
}

data class AudioOutputDeviceInfo(
    val persistentDeviceKey: String,
    val displayName: String,
    val deviceType: DeviceTypeCategory,
    val androidDeviceType: Int,
    val isRouted: Boolean = false,
    val isConnected: Boolean = true
)

data class DeviceAudioProfile(
    val id: Long = 0L,
    val persistentDeviceKey: String,
    val deviceName: String,
    val deviceType: DeviceTypeCategory,
    val profileName: String,
    val dspSettings: DspSettings,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val isDefault: Boolean = false
)

data class DspEngineStatus(
    val sampleRateHz: Int = 48000,
    val activeAudioSessionId: Int = 0,
    val dynamicsProcessingAttached: Boolean = false,
    val activeEngineName: String = "RexDSP 32-bit Float Engine",
    val activeProfileName: String = "Flat",
    val routedDeviceName: String = "Phone Speaker",
    val headroomDb: Float = 0f,
    val limiterGainReductionDb: Float = 0f,
    val loudnessGainDb: Float = 0f
)
