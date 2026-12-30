package com.rexmusic.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.audio.autodj.AiDjModelManager
import com.rexmusic.app.audio.autodj.AiDjPackState
import com.rexmusic.app.audio.devices.AudioDeviceManager
import com.rexmusic.app.audio.dsp.DspPresets
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.domain.model.AudioOutputDeviceInfo
import com.rexmusic.app.domain.model.AutoDjSettings
import com.rexmusic.app.domain.model.DeviceAudioProfile
import com.rexmusic.app.domain.model.DspEngineStatus
import com.rexmusic.app.domain.model.DspPresetType
import com.rexmusic.app.domain.model.DspSettings
import com.rexmusic.app.domain.model.LoudnessNormalizationPreset
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class AudioLabViewModel @Inject constructor(
    private val dspEngine: RexDspEngine,
    private val deviceManager: AudioDeviceManager,
    private val prefsRepo: UserPreferencesRepository,
    private val aiDjModelManager: AiDjModelManager
) : ViewModel() {

    val aiDjPackState: StateFlow<AiDjPackState> = aiDjModelManager.state

    fun downloadAiDjPack() = aiDjModelManager.startDownloadFromGitHub()
    fun cancelAiDjPackDownload() = aiDjModelManager.cancelDownload()
    fun deleteAiDjPack() = aiDjModelManager.deletePack()

    val dspSettings: StateFlow<DspSettings> = dspEngine.settings
    val dspStatus: StateFlow<DspEngineStatus> = dspEngine.status
    val activeDevice: StateFlow<AudioOutputDeviceInfo> = deviceManager.activeDevice
    val connectedDevices: StateFlow<List<AudioOutputDeviceInfo>> = deviceManager.connectedDevices
    val activeProfile: StateFlow<DeviceAudioProfile?> = deviceManager.activeProfile
    val profileSwitchBanner: SharedFlow<String> = deviceManager.profileSwitchBanner

    val allProfiles: StateFlow<List<DeviceAudioProfile>> = deviceManager.allProfiles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val autoApplyDeviceProfile: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.autoApplyDeviceProfile }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val autoDjSettings: StateFlow<AutoDjSettings> = prefsRepo.preferences
        .map { it.autoDjSettings }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AutoDjSettings())

    private var persistJob: Job? = null

    init {
        deviceManager.startMonitoring()
    }

    fun updateDsp(settings: DspSettings, persistToDevice: Boolean = true, immediatePersist: Boolean = false) {
        dspEngine.updateSettings(settings, smoothTransitionMs = 35)
        if (persistToDevice) {
            persistJob?.cancel()
            persistJob = viewModelScope.launch {
                if (!immediatePersist) delay(120L)
                deviceManager.saveActiveDspToCurrentDevice(settings)
            }
        }
    }

    fun applyPreset(type: DspPresetType) {
        val next = DspPresets.forPreset(type)
        updateDsp(next, persistToDevice = true, immediatePersist = true)
    }

    fun applyLoudnessPreset(preset: LoudnessNormalizationPreset, enabled: Boolean = true) {
        val cur = dspSettings.value
        updateDsp(
            cur.copy(
                loudnessEnabled = enabled,
                loudnessPreset = preset,
                loudnessTargetLufs = preset.targetLufs
            ),
            persistToDevice = true,
            immediatePersist = true
        )
    }

    fun toggleBypass() {
        val cur = dspSettings.value
        updateDsp(cur.copy(bypassed = !cur.bypassed), persistToDevice = true, immediatePersist = true)
    }

    fun resetDsp() {
        updateDsp(DspPresets.forPreset(DspPresetType.FLAT), persistToDevice = true, immediatePersist = true)
    }

    fun resetGraphicEq() {
        val cur = dspSettings.value
        updateDsp(
            cur.copy(
                presetName = DspPresetType.CUSTOM.label,
                preampDb = 0f,
                graphicBandsDb = List(10) { 0f }
            ),
            persistToDevice = true,
            immediatePersist = true
        )
    }

    fun resetParametricEq() {
        val cur = dspSettings.value
        updateDsp(
            cur.copy(
                presetName = DspPresetType.CUSTOM.label,
                parametricBands = DspSettings.defaultParametricBands()
            ),
            persistToDevice = true,
            immediatePersist = true
        )
    }

    fun resetEffects() {
        val cur = dspSettings.value
        updateDsp(
            cur.copy(
                bassBoostStrength = 0f,
                bassBoostFreqHz = 85f,
                trebleGainDb = 0f,
                stereoWidth = 1.0f,
                loudnessEnabled = false,
                loudnessPreset = LoudnessNormalizationPreset.NORMAL,
                loudnessTargetLufs = -14f,
                compressorEnabled = false,
                compressorThresholdDb = -18f,
                compressorRatio = 3.0f,
                compressorAttackMs = 12f,
                compressorReleaseMs = 120f,
                compressorMakeupDb = 2f,
                limiterEnabled = true,
                limiterCeilingDb = -0.3f,
                crossfeedEnabled = false,
                crossfeedStrength = 0.35f,
                reverbEnabled = false,
                reverbRoomSize = 0.35f,
                reverbDamping = 0.45f,
                reverbWetMix = 0.15f,
                convolutionEnabled = false,
                convolutionIrName = "Studio Room",
                convolutionIrUri = null,
                convolutionWetMix = 0.25f
            ),
            persistToDevice = true,
            immediatePersist = true
        )
    }

    fun exportDspJson(): String = DspPresets.exportToJson(dspSettings.value)

    fun importDspJson(raw: String): Result<DspSettings> {
        val res = DspPresets.importFromJson(raw)
        res.onSuccess { parsed ->
            updateDsp(parsed.copy(presetName = parsed.presetName.ifBlank { "Imported" }), persistToDevice = true)
        }
        return res
    }

    fun setAutoApplyDeviceProfile(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoApplyDeviceProfile(enabled)
            if (enabled) deviceManager.refreshAudioRoute()
        }
    }

    fun activateProfile(profile: DeviceAudioProfile) {
        viewModelScope.launch { deviceManager.activateProfile(profile) }
    }

    fun createProfileForCurrentDevice(name: String) {
        viewModelScope.launch {
            deviceManager.createProfileForDevice(
                device = activeDevice.value,
                profileName = name,
                settings = dspSettings.value
            )
        }
    }

    fun renameProfile(profile: DeviceAudioProfile, newName: String) {
        viewModelScope.launch { deviceManager.renameProfile(profile, newName) }
    }

    fun duplicateProfile(profile: DeviceAudioProfile) {
        viewModelScope.launch { deviceManager.duplicateProfile(profile) }
    }

    fun reassignProfileToCurrentDevice(profile: DeviceAudioProfile) {
        viewModelScope.launch { deviceManager.reassignProfileToDevice(profile, activeDevice.value) }
    }

    fun resetProfile(profile: DeviceAudioProfile) {
        viewModelScope.launch { deviceManager.resetProfile(profile) }
    }

    fun deleteProfile(profile: DeviceAudioProfile) {
        viewModelScope.launch { deviceManager.deleteProfile(profile) }
    }

    fun updateAutoDjSettings(settings: AutoDjSettings) {
        viewModelScope.launch { prefsRepo.saveAutoDjSettings(settings) }
    }
}
