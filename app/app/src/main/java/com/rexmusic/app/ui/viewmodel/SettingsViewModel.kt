package com.rexmusic.app.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.preferences.UserPreferencesSnapshot
import com.rexmusic.app.data.update.AppUpdateRepository
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.AppUpdateState
import com.rexmusic.app.domain.model.AutoDjSettings
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefsRepo: UserPreferencesRepository,
    private val appUpdateRepository: AppUpdateRepository
) : ViewModel() {

    val preferences: StateFlow<UserPreferencesSnapshot> = prefsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferencesSnapshot())

    val updateState: StateFlow<AppUpdateState> = appUpdateRepository.state

    private val _cacheSizeMb = MutableStateFlow(0f)
    val cacheSizeMb: StateFlow<Float> = _cacheSizeMb.asStateFlow()

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            val artDir = File(context.filesDir, "artwork_cache")
            val totalBytes = (artDir.listFiles()?.sumOf { it.length() } ?: 0L) +
                (context.cacheDir.listFiles()?.sumOf { it.length() } ?: 0L)
            _cacheSizeMb.value = totalBytes / (1024f * 1024f)
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                File(context.filesDir, "artwork_cache").listFiles()?.forEach { it.delete() }
                context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
            }
            refreshCacheSize()
        }
    }

    fun setLiquidGlassQuality(quality: LiquidGlassQuality) {
        viewModelScope.launch { prefsRepo.setLiquidGlassQuality(quality) }
    }

    fun setAppThemeStyle(style: RexAppThemeStyle) {
        viewModelScope.launch { prefsRepo.setAppThemeStyle(style) }
    }

    fun setThemeColorMode(mode: RexThemeColorMode) {
        viewModelScope.launch { prefsRepo.setThemeColorMode(mode) }
    }

    fun setAlbumVisualizerStyle(style: AlbumVisualizerStyle) {
        viewModelScope.launch { prefsRepo.setAlbumVisualizerStyle(style) }
    }

    fun setVisualizerIntensity(intensity: Float) {
        viewModelScope.launch { prefsRepo.setVisualizerIntensity(intensity) }
    }

    fun setAmoledPureBlack(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAmoledPureBlack(enabled) }
    }

    fun setReducedMotion(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setReducedMotion(enabled) }
    }

    fun setLyricsLargeFont(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setLyricsLargeFont(enabled) }
    }

    fun setLyricsAutoFetch(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setLyricsAutoFetch(enabled) }
    }

    fun setAutoApplyDeviceProfile(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoApplyDeviceProfile(enabled) }
    }

    fun updateAutoDjSettings(settings: AutoDjSettings) {
        viewModelScope.launch { prefsRepo.saveAutoDjSettings(settings) }
    }

    fun setDownloaderQuality(quality: DownloadAudioQuality) {
        viewModelScope.launch {
            prefsRepo.updateDownloaderConfig { cur ->
                cur.copy(
                    preferredQuality = quality,
                    preferredFormat = if (quality == DownloadAudioQuality.LOW) "mp3" else cur.preferredFormat
                )
            }
        }
    }

    fun setKillMusicOnExit(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setKillMusicOnExit(enabled)
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoCheckUpdates(enabled)
        }
    }

    fun checkUpdatesOnAppLaunch() {
        viewModelScope.launch {
            appUpdateRepository.checkOnAppLaunch()
        }
    }

    fun checkUpdatesOnForegroundRelaunch() {
        viewModelScope.launch {
            appUpdateRepository.checkOnForegroundRelaunch()
        }
    }

    fun checkForUpdates() {
        viewModelScope.launch {
            appUpdateRepository.checkManually()
        }
    }

    fun dismissUpdatePopup() {
        appUpdateRepository.dismissPopupForLater()
    }

    fun openAppUpdate(launchContext: Context = context): Boolean =
        appUpdateRepository.openUpdateDownload(launchContext)
}
