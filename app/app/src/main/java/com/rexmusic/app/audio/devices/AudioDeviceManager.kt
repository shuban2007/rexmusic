package com.rexmusic.app.audio.devices

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.rexmusic.app.audio.devices.AudioDeviceIdentifier.isMediaOutputCandidate
import com.rexmusic.app.audio.devices.AudioDeviceIdentifier.toAudioOutputDeviceInfo
import com.rexmusic.app.audio.devices.AudioDeviceIdentifier.toCategory
import com.rexmusic.app.audio.devices.AudioDeviceIdentifier.toPersistentId
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.DeviceProfileDao
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.entity.toEntity
import com.rexmusic.app.domain.model.AudioOutputDeviceInfo
import com.rexmusic.app.domain.model.DeviceAudioProfile
import com.rexmusic.app.domain.model.DeviceTypeCategory
import com.rexmusic.app.domain.model.DspSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioDeviceManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceProfileDao: DeviceProfileDao,
    private val dspEngine: RexDspEngine,
    private val prefsRepo: UserPreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _connectedDevices = MutableStateFlow<List<AudioOutputDeviceInfo>>(emptyList())
    val connectedDevices: StateFlow<List<AudioOutputDeviceInfo>> = _connectedDevices.asStateFlow()

    private val _activeDevice = MutableStateFlow(
        AudioOutputDeviceInfo(
            persistentDeviceKey = AudioDeviceIdentifier.buildPersistentKey(
                DeviceTypeCategory.BUILTIN_SPEAKER,
                "speaker"
            ),
            displayName = "Phone Speaker",
            deviceType = DeviceTypeCategory.BUILTIN_SPEAKER,
            androidDeviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
            isRouted = true,
            isConnected = true
        )
    )
    val activeDevice: StateFlow<AudioOutputDeviceInfo> = _activeDevice.asStateFlow()

    private val _activeProfile = MutableStateFlow<DeviceAudioProfile?>(null)
    val activeProfile: StateFlow<DeviceAudioProfile?> = _activeProfile.asStateFlow()

    private val _profileSwitchBanner = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val profileSwitchBanner: SharedFlow<String> = _profileSwitchBanner.asSharedFlow()

    val allProfiles: Flow<List<DeviceAudioProfile>> = deviceProfileDao.observeAllProfiles()
        .map { list -> list.map { it.toDomain() } }

    @Volatile
    private var trackedAudioTrack: AudioTrack? = null

    @Volatile
    private var lastAppliedDeviceKey: String? = null

    private var callbackRegistered = false

    private val routingListener = AudioRouting.OnRoutingChangedListener { router ->
        val routed = router?.routedDevice
        refreshAudioRoute(routed)
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioRoute(trackedAudioTrack?.routedDevice)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshAudioRoute(trackedAudioTrack?.routedDevice)
        }
    }

    fun startMonitoring() {
        if (callbackRegistered) return
        val registered = runCatching {
            audioManager.registerAudioDeviceCallback(deviceCallback, mainHandler)
            true
        }.getOrDefault(false)
        callbackRegistered = registered
        refreshAudioRoute(trackedAudioTrack?.routedDevice)
    }

    fun stopMonitoring() {
        if (callbackRegistered) {
            runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
            callbackRegistered = false
        }
        detachAudioTrack()
    }

    fun attachAudioTrack(track: AudioTrack) {
        if (trackedAudioTrack === track) return
        detachAudioTrack()
        trackedAudioTrack = track
        runCatching {
            track.addOnRoutingChangedListener(routingListener, mainHandler)
        }
        refreshAudioRoute(track.routedDevice)
    }

    fun detachAudioTrack() {
        trackedAudioTrack?.let { old ->
            runCatching { old.removeOnRoutingChangedListener(routingListener) }
        }
        trackedAudioTrack = null
    }

    fun refreshAudioRoute(explicitRoutedDevice: AudioDeviceInfo? = trackedAudioTrack?.routedDevice) {
        scope.launch {
            runCatching {
                val candidates = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .filter { isMediaOutputCandidate(it) }

                val bestDevice = selectBestActiveDevice(
                    explicitRoutedDevice = explicitRoutedDevice,
                    candidates = candidates
                )

                val mappedList = candidates
                    .distinctBy { it.toPersistentId() }
                    .sortedByDescending { it.toCategory().priority }
                    .map { info ->
                        info.toAudioOutputDeviceInfo(isRouted = bestDevice?.toPersistentId() == info.toPersistentId())
                    }
                _connectedDevices.value = mappedList

                val resolvedInfo = bestDevice?.toAudioOutputDeviceInfo(isRouted = true) ?: _activeDevice.value
                _activeDevice.value = resolvedInfo

                onResolvedOutputDevice(resolvedInfo)
            }
        }
    }

    private suspend fun onResolvedOutputDevice(deviceInfo: AudioOutputDeviceInfo) {
        val prefs = prefsRepo.preferences.first()
        var profile = deviceProfileDao.getActiveProfileForDevice(deviceInfo.persistentDeviceKey)?.toDomain()

        if (profile == null) {
            val now = System.currentTimeMillis()
            val defaultEntity = DeviceAudioProfile(
                persistentDeviceKey = deviceInfo.persistentDeviceKey,
                deviceName = deviceInfo.displayName,
                deviceType = deviceInfo.deviceType,
                profileName = "${deviceInfo.displayName} (Flat)",
                dspSettings = DspSettings(presetName = "Flat"),
                createdAtMs = now,
                updatedAtMs = now,
                isDefault = true
            ).toEntity()
            val id = deviceProfileDao.upsertProfile(defaultEntity)
            profile = deviceProfileDao.getProfileById(id)?.toDomain()
        }

        val resolvedProfile = profile ?: return
        _activeProfile.value = resolvedProfile

        if (prefs.autoApplyDeviceProfile) {
            val deviceChanged = lastAppliedDeviceKey != null && lastAppliedDeviceKey != deviceInfo.persistentDeviceKey
            dspEngine.updateSettings(resolvedProfile.dspSettings, smoothTransitionMs = 40)
            dspEngine.updateRoutedStatus(
                sessionId = trackedAudioTrack?.audioSessionId ?: 0,
                dynamicsProcessingAttached = false,
                profileName = resolvedProfile.profileName,
                deviceName = deviceInfo.displayName
            )
            if (deviceChanged) {
                _profileSwitchBanner.tryEmit("Profile active: ${resolvedProfile.profileName}")
            }
        }
        lastAppliedDeviceKey = deviceInfo.persistentDeviceKey
    }

    suspend fun saveActiveDspToCurrentDevice(settings: DspSettings) {
        val current = _activeProfile.value
        val device = _activeDevice.value
        val now = System.currentTimeMillis()
        if (current != null && current.persistentDeviceKey == device.persistentDeviceKey) {
            val updated = current.copy(
                dspSettings = settings,
                profileName = settings.presetName.ifBlank { current.profileName },
                updatedAtMs = now
            )
            deviceProfileDao.upsertProfile(updated.toEntity())
            _activeProfile.value = updated
        } else {
            val created = DeviceAudioProfile(
                persistentDeviceKey = device.persistentDeviceKey,
                deviceName = device.displayName,
                deviceType = device.deviceType,
                profileName = "${device.displayName} (${settings.presetName})",
                dspSettings = settings,
                createdAtMs = now,
                updatedAtMs = now,
                isDefault = true
            )
            val id = deviceProfileDao.upsertProfile(created.toEntity())
            _activeProfile.value = created.copy(id = id)
        }
        dspEngine.updateSettings(settings, smoothTransitionMs = 40)
        prefsRepo.saveFallbackDspSettings(settings)
    }

    suspend fun activateProfile(profile: DeviceAudioProfile) {
        deviceProfileDao.setDefaultForDevice(profile.persistentDeviceKey, profile.id)
        _activeProfile.value = profile.copy(isDefault = true)
        dspEngine.updateSettings(profile.dspSettings, smoothTransitionMs = 40)
        dspEngine.updateRoutedStatus(
            sessionId = trackedAudioTrack?.audioSessionId ?: 0,
            dynamicsProcessingAttached = false,
            profileName = profile.profileName,
            deviceName = _activeDevice.value.displayName
        )
        _profileSwitchBanner.tryEmit("Applied ${profile.profileName}")
    }

    suspend fun createProfileForDevice(
        device: AudioOutputDeviceInfo,
        profileName: String,
        settings: DspSettings
    ): DeviceAudioProfile {
        val now = System.currentTimeMillis()
        val profile = DeviceAudioProfile(
            persistentDeviceKey = device.persistentDeviceKey,
            deviceName = device.displayName,
            deviceType = device.deviceType,
            profileName = profileName.trim().ifBlank { "Custom Profile" },
            dspSettings = settings,
            createdAtMs = now,
            updatedAtMs = now,
            isDefault = false
        )
        val id = deviceProfileDao.upsertProfile(profile.toEntity())
        val saved = profile.copy(id = id)
        activateProfile(saved)
        return saved
    }

    suspend fun renameProfile(profile: DeviceAudioProfile, newName: String) {
        val updated = profile.copy(
            profileName = newName.trim().ifBlank { profile.profileName },
            updatedAtMs = System.currentTimeMillis()
        )
        deviceProfileDao.upsertProfile(updated.toEntity())
        if (_activeProfile.value?.id == updated.id) _activeProfile.value = updated
    }

    suspend fun duplicateProfile(profile: DeviceAudioProfile): DeviceAudioProfile {
        val now = System.currentTimeMillis()
        val copy = profile.copy(
            id = 0L,
            profileName = "${profile.profileName} Copy",
            isDefault = false,
            createdAtMs = now,
            updatedAtMs = now
        )
        val id = deviceProfileDao.upsertProfile(copy.toEntity())
        return copy.copy(id = id)
    }

    suspend fun reassignProfileToDevice(profile: DeviceAudioProfile, targetDevice: AudioOutputDeviceInfo) {
        val updated = profile.copy(
            persistentDeviceKey = targetDevice.persistentDeviceKey,
            deviceName = targetDevice.displayName,
            deviceType = targetDevice.deviceType,
            updatedAtMs = System.currentTimeMillis()
        )
        deviceProfileDao.upsertProfile(updated.toEntity())
        if (targetDevice.persistentDeviceKey == _activeDevice.value.persistentDeviceKey) {
            activateProfile(updated)
        }
    }

    suspend fun resetProfile(profile: DeviceAudioProfile) {
        val reset = profile.copy(
            dspSettings = DspSettings(presetName = "Flat"),
            updatedAtMs = System.currentTimeMillis()
        )
        deviceProfileDao.upsertProfile(reset.toEntity())
        if (_activeProfile.value?.id == reset.id) {
            _activeProfile.value = reset
            dspEngine.updateSettings(reset.dspSettings, smoothTransitionMs = 40)
        }
    }

    suspend fun deleteProfile(profile: DeviceAudioProfile) {
        deviceProfileDao.deleteProfile(profile.id)
        if (_activeProfile.value?.id == profile.id) {
            refreshAudioRoute()
        }
    }

    companion object {
        fun selectBestActiveDevice(
            explicitRoutedDevice: AudioDeviceInfo?,
            candidates: List<AudioDeviceInfo>
        ): AudioDeviceInfo? {
            if (explicitRoutedDevice != null && isMediaOutputCandidate(explicitRoutedDevice)) {
                return explicitRoutedDevice
            }
            return candidates.maxByOrNull { it.toCategory().priority }
        }
    }
}
