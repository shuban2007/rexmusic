package com.rexmusic.app.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.preferences.UserPreferencesSnapshot
import com.rexmusic.app.data.lyrics.LyricsRepository
import com.rexmusic.app.data.spotify.SpotifyImportProgress
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifyPkceAuthManager
import com.rexmusic.app.data.spotify.SpotifySessionLifecycleManager
import com.rexmusic.app.data.spotify.SpotifyDiagnosticReport
import com.rexmusic.app.data.spotify.SpotifySyncValidationEngine
import com.rexmusic.app.domain.model.SpotifyPlaylist
import com.rexmusic.app.data.update.AppUpdateRepository
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.AppUpdateState
import com.rexmusic.app.domain.model.CrossfadeSettings
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.PendingYouTubeAuthState
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.model.YouTubeImportProgress
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.service.YouTubeAuthKeepAliveService
import com.rexmusic.app.ui.components.YouTubeBrowserCapturePayload
import com.rexmusic.app.widget.RexWidgetStyle
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefsRepo: UserPreferencesRepository,
    private val lyricsRepository: LyricsRepository,
    private val playbackManager: RexPlaybackManager,
    private val appUpdateRepository: AppUpdateRepository,
    private val youtubeRepo: YouTubeMusicRepository,
    private val spotifyAuth: SpotifyPkceAuthManager,
    private val spotifyLifecycle: SpotifySessionLifecycleManager,
    private val spotifyRepo: SpotifyImportRepository,
    private val spotifySource: com.rexmusic.app.data.spotify.SpotifySource,
    private val spotifyWebPlaybackEngine: com.rexmusic.app.data.spotify.SpotifyWebPlaybackEngine,
    private val spotifyValidationEngine: SpotifySyncValidationEngine
) : ViewModel() {

    val spotifyReloginNotice = spotifyLifecycle.reloginNotice
    val spotifyDiagnosticReport: StateFlow<SpotifyDiagnosticReport> = spotifyValidationEngine.report
    val spotifyCooldownUntilMs: StateFlow<Long> =
        com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.globalCooldownUntilMsFlow
    val spotifyPlaylists: StateFlow<List<SpotifyPlaylist>> = spotifyRepo.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val spotifyImportProgress: StateFlow<SpotifyImportProgress> = spotifyRepo.importProgress
    val spotifyWebPlaybackReadiness: StateFlow<com.rexmusic.app.data.spotify.WebPlaybackReadiness> =
        spotifyWebPlaybackEngine.readiness
    private val _spotifyBanner = MutableStateFlow<String?>(null)
    val spotifyBanner: StateFlow<String?> = _spotifyBanner.asStateFlow()

    val hasBuiltInSpotifyClientId: Boolean = spotifyAuth.hasBuiltInClientId()

    init {
        viewModelScope.launch {
            prefsRepo.preferences.map { it.spotifySession.isConnected }.collect { connected ->
                if (connected) {
                    val cur = _spotifyBanner.value.orEmpty()
                    if (cur.contains("Disconnected", ignoreCase = true) || cur.contains("cleared", ignoreCase = true)) {
                        _spotifyBanner.value = null
                    }
                }
            }
        }
    }

    fun refreshSpotifyPlaybackReadiness(isPremium: Boolean, isTierUnknown: Boolean = false) {
        spotifyWebPlaybackEngine.checkWidevineCompatibility(isPremium, isTierUnknown)
    }

    fun chooseInitialMusicSource(sourceMode: String) {
        viewModelScope.launch {
            prefsRepo.setFirstLaunchSourcePickerDone(true)
            when (sourceMode) {
                "YOUTUBE_MUSIC" -> {
                    prefsRepo.setActiveOnlineSource("YOUTUBE_MUSIC")
                    prefsRepo.setOnlineModeEnabled(true)
                }
                "SPOTIFY" -> {
                    prefsRepo.setActiveOnlineSource("SPOTIFY")
                    prefsRepo.setOnlineModeEnabled(true)
                }
                else -> {
                    prefsRepo.setOnlineModeEnabled(false)
                }
            }
        }
    }

    fun setActiveOnlineSource(sourceId: String) {
        viewModelScope.launch { prefsRepo.setActiveOnlineSource(sourceId) }
    }

    fun useSpotifyAsOnlineSource(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setActiveOnlineSource(if (enabled) "SPOTIFY" else "YOUTUBE_MUSIC")
            if (enabled) {
                prefsRepo.setOnlineModeEnabled(true)
            }
        }
    }

    fun saveSpotifyClientId(clientId: String) {
        val trimmed = clientId.trim()
        viewModelScope.launch {
            val changed = trimmed != preferences.value.spotifyClientId.trim()
            prefsRepo.setSpotifyClientId(trimmed)
            if (changed) {
                spotifyAuth.resetRateLimitCooldown()
            }
            _spotifyBanner.value = if (trimmed.isBlank()) {
                "Spotify Client ID cleared"
            } else {
                "Spotify Client ID saved"
            }
        }
    }

    fun connectSpotify(activityContext: Context, clientIdOverride: String? = null) {
        viewModelScope.launch {
            _spotifyBanner.value = null
            if (clientIdOverride != null) {
                val trimmed = clientIdOverride.trim()
                if (trimmed != preferences.value.spotifyClientId.trim()) {
                    prefsRepo.setSpotifyClientId(trimmed)
                }
            }
            val res = spotifyAuth.launchAuthorizationFlow(activityContext, forceShowDialog = false)
            res.onFailure { err ->
                _spotifyBanner.value = err.message
                    ?: "Couldn’t launch Spotify sign-in right now."
            }
        }
    }

    fun syncSpotifyLibrary() {
        if (spotifyImportProgress.value.isImporting) return
        viewModelScope.launch {
            _spotifyBanner.value = null
            val report = spotifyValidationEngine.validateAndRectify(forceRemoteProbe = true)
            if (report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.SETUP_BLOCKED ||
                report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.NEEDS_REAUTH ||
                report.overallState == com.rexmusic.app.data.spotify.SpotifyHealthState.NETWORK_OFFLINE
            ) {
                _spotifyBanner.value = report.summary
                return@launch
            }
            spotifyRepo.syncLibraryMetadata(includeLikedSongs = true).onSuccess { count ->
                _spotifyBanner.value = "Synced $count Spotify songs"
            }.onFailure { err ->
                if (!err.message.isNullOrBlank()) _spotifyBanner.value = err.message
            }
        }
    }

    fun runSpotifyConnectionCheck() {
        viewModelScope.launch {
            _spotifyBanner.value = null
            val report = spotifyValidationEngine.validateAndRectify(forceRemoteProbe = true, bypassCooldown = true)
            if (report.summary.isNotBlank()) _spotifyBanner.value = report.summary
        }
    }

    fun disconnectSpotify() {
        viewModelScope.launch {
            spotifySource.clearCachedSession()
            spotifyRepo.resetProgressState()
            spotifyValidationEngine.resetOnDisconnect()
            spotifyAuth.disconnect()
            if (preferences.value.activeOnlineSource == "SPOTIFY") {
                prefsRepo.setActiveOnlineSource("YOUTUBE_MUSIC")
            }
            _spotifyBanner.value = "Disconnected Spotify account"
        }
    }

    fun clearSpotifyBanner() {
        _spotifyBanner.value = null
    }

    fun checkSpotifySessionOnForeground() {
        viewModelScope.launch {
            runCatching {
                spotifyAuth.checkSessionOnForeground()
                val sess = preferences.value.spotifySession
                if (sess.isConnected && !sess.needsReauth) {
                    val cur = _spotifyBanner.value.orEmpty()
                    if (cur.contains("Disconnected", ignoreCase = true)) {
                        _spotifyBanner.value = null
                    }
                    if (sess.spotifyUserId.isBlank() &&
                        com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.activeCooldownSeconds() == 0
                    ) {
                        spotifyValidationEngine.validateAndRectify(forceRemoteProbe = true, bypassCooldown = false)
                    }
                }
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) throw err
            }
        }
    }

    val preferences: StateFlow<UserPreferencesSnapshot> = prefsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), UserPreferencesSnapshot())

    val updateState: StateFlow<AppUpdateState> = appUpdateRepository.state

    val cachedLyricsCount: StateFlow<Int> = lyricsRepository.observeCachedLyricsCount()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val cachedLyricsBytes: StateFlow<Long> = lyricsRepository.observeCachedLyricsBytes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    private val _lyricsClearedFeedback = MutableStateFlow(false)
    val lyricsClearedFeedback: StateFlow<Boolean> = _lyricsClearedFeedback.asStateFlow()

    fun clearLyricsOnly() {
        viewModelScope.launch {
            lyricsRepository.clearCachedLyricsOnly()
            playbackManager.clearLyricsMemoryCache()
            _lyricsClearedFeedback.value = true
        }
    }

    fun consumeLyricsClearedFeedback() {
        _lyricsClearedFeedback.value = false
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

    fun setWidgetStyle(style: RexWidgetStyle) {
        viewModelScope.launch {
            prefsRepo.setWidgetStyle(style)
            com.rexmusic.app.widget.RexWidgetUpdateCoordinator.requestImmediateSync(forceFull = true)
        }
    }

    fun saveWidgetPreset(
        style: RexWidgetStyle,
        colorMode: RexThemeColorMode,
        amoledPureBlack: Boolean,
        onSaved: () -> Unit = {}
    ) {
        viewModelScope.launch {
            prefsRepo.saveWidgetPreset(
                style = style,
                colorMode = colorMode,
                amoledPureBlack = amoledPureBlack
            )
            com.rexmusic.app.widget.RexWidgetUpdateCoordinator.requestImmediateSync(forceFull = true)
            onSaved()
        }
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

    fun setKaraokeModeEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setKaraokeModeEnabled(enabled) }
    }

    fun setAnimationsEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setReducedMotion(!enabled) }
    }

    fun setLyricsLargeFont(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setLyricsLargeFont(enabled) }
    }

    fun setLyricsAutoFetch(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setLyricsAutoFetch(enabled) }
    }

    fun setLyricsProvider(provider: com.rexmusic.app.domain.model.LyricsProviderPreference) {
        playbackManager.setLyricsProviderPreference(provider)
    }

    fun setSpotifyShareListeningActivity(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setSpotifyShareListeningActivity(enabled) }
    }

    fun setAutoApplyDeviceProfile(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoApplyDeviceProfile(enabled) }
    }

    fun updateCrossfadeSettings(settings: CrossfadeSettings) {
        viewModelScope.launch { prefsRepo.saveCrossfadeSettings(settings) }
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

    fun setOnlineModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setOnlineModeEnabled(enabled)
        }
    }

    fun setOnlineStreamQuality(quality: OnlineStreamQuality) {
        viewModelScope.launch {
            prefsRepo.setOnlineStreamQuality(quality)
        }
    }

    fun setShareListeningActivity(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setShareListeningActivity(enabled)
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setAutoCheckUpdates(enabled)
        }
    }

    fun setUpdateNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setUpdateNotificationsEnabled(enabled)
            if (enabled) {
                com.rexmusic.app.service.AppUpdateCheckWorker.schedulePeriodic(context)
                com.rexmusic.app.service.AppUpdateCheckWorker.enqueueImmediateCheck(context)
            } else {
                com.rexmusic.app.service.AppUpdateCheckWorker.cancelPeriodic(context)
            }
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

    fun startInAppAppUpdate(launchContext: Context = context) {
        appUpdateRepository.startInAppDownload(launchContext)
    }

    fun cancelInAppAppUpdate() {
        appUpdateRepository.cancelInAppDownload()
    }

    fun installDownloadedAppUpdate(launchContext: Context = context): Boolean =
        appUpdateRepository.installDownloadedApk(launchContext)

    fun showUpdatePromptFromNotification(autoStartDownload: Boolean, launchContext: Context = context) {
        appUpdateRepository.showPromptFromNotification(autoStartDownload, launchContext)
    }

    fun openAppUpdate(launchContext: Context = context): Boolean =
        appUpdateRepository.openUpdateDownload(launchContext)

    val youtubeMusicSession: StateFlow<YouTubeMusicAccountSession> = preferences
        .map { it.youtubeMusicSession }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), YouTubeMusicAccountSession())

    val pendingYouTubeAuth: StateFlow<PendingYouTubeAuthState> = preferences
        .map { it.pendingYouTubeAuth }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PendingYouTubeAuthState())

    val youtubePlaylists: StateFlow<List<YouTubePlaylist>> = youtubeRepo.playlists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val youtubeImportProgress: StateFlow<YouTubeImportProgress> = youtubeRepo.importProgress

    private val _youtubeAuthInFlight = MutableStateFlow(false)
    val youtubeAuthInFlight: StateFlow<Boolean> = _youtubeAuthInFlight.asStateFlow()

    private val _youtubeAuthError = MutableStateFlow<String?>(null)
    val youtubeAuthError: StateFlow<String?> = _youtubeAuthError.asStateFlow()

    private val _youtubeStatusBanner = MutableStateFlow<String?>(null)
    val youtubeStatusBanner: StateFlow<String?> = _youtubeStatusBanner.asStateFlow()

    private val _youtubeSwitchingAccountId = MutableStateFlow<String?>(null)
    val youtubeSwitchingAccountId: StateFlow<String?> = _youtubeSwitchingAccountId.asStateFlow()

    private val _youtubeAccountLimitNotice = MutableStateFlow<String?>(null)
    val youtubeAccountLimitNotice: StateFlow<String?> = _youtubeAccountLimitNotice.asStateFlow()

    fun clearYouTubeStatusBanner() {
        _youtubeStatusBanner.value = null
    }

    fun clearYouTubeAuthError() {
        _youtubeAuthError.value = null
    }

    fun clearYouTubeAccountLimitNotice() {
        _youtubeAccountLimitNotice.value = null
    }

    fun startYouTubeAuthSession(clearCookies: Boolean = false, isAddingNewAccount: Boolean = false) {
        _youtubeAuthError.value = null
        _youtubeAccountLimitNotice.value = null
        if (isAddingNewAccount) {
            val count = preferences.value.youtubeSavedAccounts.size
            if (count >= com.rexmusic.app.data.youtube.YouTubeAccountVaultEngine.MAX_ACCOUNTS) {
                _youtubeAccountLimitNotice.value =
                    com.rexmusic.app.data.youtube.YouTubeAccountVaultEngine.LIMIT_REACHED_MESSAGE
                return
            }
        }
        YouTubeAuthKeepAliveService.start(context)
        viewModelScope.launch {
            prefsRepo.startPendingYouTubeAuth(
                sourceScreen = PendingYouTubeAuthState.SOURCE_SETTINGS,
                clearCookies = clearCookies
            )
        }
    }

    fun switchYouTubeAccount(accountId: String, onSwitched: () -> Unit = {}) {
        if (_youtubeSwitchingAccountId.value != null) return
        viewModelScope.launch {
            _youtubeSwitchingAccountId.value = accountId
            _youtubeAccountLimitNotice.value = null
            _youtubeAuthError.value = null
            try {
                val res = youtubeRepo.switchToAccount(accountId)
                res.onSuccess { session ->
                    if (session.needsReauth || !session.isVerified) {
                        _youtubeStatusBanner.value = "Switched to ${session.displayName.ifBlank { "account" }} — session expired, tap Reconnect"
                    } else {
                        _youtubeStatusBanner.value = "Switched to ${session.displayName.ifBlank { "YouTube Music" }} • Syncing library..."
                        onSwitched()
                        val syncRes = youtubeRepo.ensureVerifiedAndAutoSync(forceRefresh = true)
                        _youtubeStatusBanner.value = syncRes.fold(
                            onSuccess = { count -> "Switched to ${session.displayName} • $count tracks synced" },
                            onFailure = { err -> err.message ?: "Switched account, sync pending" }
                        )
                    }
                }.onFailure { err ->
                    _youtubeStatusBanner.value = err.message ?: "Could not switch Google account."
                }
            } finally {
                _youtubeSwitchingAccountId.value = null
            }
        }
    }

    fun signOutYouTubeAccount(accountId: String) {
        if (_youtubeSwitchingAccountId.value != null) return
        viewModelScope.launch {
            _youtubeSwitchingAccountId.value = accountId
            _youtubeAccountLimitNotice.value = null
            try {
                val removed = preferences.value.youtubeSavedAccounts.firstOrNull { it.accountId == accountId }
                val removedName = removed?.session?.displayName?.ifBlank { removed.session.handleOrEmail } ?: "account"
                val res = youtubeRepo.signOutAccount(accountId)
                res.onSuccess { nextActive ->
                    if (nextActive != null && nextActive.isConnected) {
                        _youtubeStatusBanner.value = "Signed out $removedName • Active: ${nextActive.displayName.ifBlank { "YouTube Music" }}"
                        youtubeRepo.ensureVerifiedAndAutoSync(forceRefresh = false)
                    } else {
                        _youtubeStatusBanner.value = "Signed out of YouTube Music"
                    }
                }.onFailure { err ->
                    _youtubeStatusBanner.value = err.message ?: "Failed to sign out account."
                }
            } finally {
                _youtubeSwitchingAccountId.value = null
            }
        }
    }

    fun restoreYouTubeAuthKeepAlive() {
        YouTubeAuthKeepAliveService.start(context)
    }

    fun updatePendingYouTubeAuthUrl(url: String) {
        viewModelScope.launch {
            prefsRepo.updatePendingYouTubeAuthUrl(url)
        }
    }

    fun markPendingYouTubeCookiesCleared() {
        viewModelScope.launch {
            prefsRepo.clearPendingYouTubeCookiesFlag()
        }
    }

    fun stopYouTubeAuthSession() {
        _youtubeAuthInFlight.value = false
        _youtubeAuthError.value = null
        YouTubeAuthKeepAliveService.stop(context)
        viewModelScope.launch {
            prefsRepo.clearPendingYouTubeAuth()
        }
    }

    @Volatile
    private var youtubeAutoProbeInFlight = false

    fun tryAutoVerifyYouTubeBrowserSession(
        payload: YouTubeBrowserCapturePayload,
        onAuthenticated: () -> Unit = {}
    ) {
        if (_youtubeAuthInFlight.value || youtubeAutoProbeInFlight) return
        youtubeAutoProbeInFlight = true
        viewModelScope.launch {
            try {
                val res = youtubeRepo.completeLoginFromBrowserCapture(
                    rawCookieInput = payload.cookieHeader,
                    visitorData = payload.visitorData,
                    clientVersion = payload.clientVersion,
                    dataSyncId = payload.dataSyncId,
                    authUserIndex = payload.authUserIndex
                )
                if (res.isSuccess) {
                    _youtubeAuthError.value = null
                    _youtubeAccountLimitNotice.value = null
                    YouTubeAuthKeepAliveService.stop(context)
                    val session = res.getOrNull()
                    _youtubeStatusBanner.value = "Verified & saved: ${session?.displayName ?: "YouTube Music"} • Syncing library..."
                    onAuthenticated()
                    val syncRes = youtubeRepo.ensureVerifiedAndAutoSync(forceRefresh = true)
                    _youtubeStatusBanner.value = syncRes.fold(
                        onSuccess = { count -> "Auto-synced $count tracks from YouTube Music" },
                        onFailure = { "Signed in, awaiting next sync" }
                    )
                } else if (res.exceptionOrNull() is com.rexmusic.app.domain.model.YouTubeAccountLimitException) {
                    _youtubeAccountLimitNotice.value = res.exceptionOrNull()?.message
                    _youtubeAuthError.value = res.exceptionOrNull()?.message
                }
            } finally {
                youtubeAutoProbeInFlight = false
            }
        }
    }

    fun completeYouTubeBrowserLogin(
        payload: YouTubeBrowserCapturePayload,
        onAuthenticated: () -> Unit
    ) {
        if (_youtubeAuthInFlight.value) return
        viewModelScope.launch {
            _youtubeAuthInFlight.value = true
            _youtubeAuthError.value = null
            val res = youtubeRepo.completeLoginFromBrowserCapture(
                rawCookieInput = payload.cookieHeader,
                visitorData = payload.visitorData,
                clientVersion = payload.clientVersion,
                dataSyncId = payload.dataSyncId,
                authUserIndex = payload.authUserIndex
            )
            _youtubeAuthInFlight.value = false
            res.onSuccess { acct ->
                YouTubeAuthKeepAliveService.stop(context)
                _youtubeStatusBanner.value = "Verified & saved in YouTube Login: ${acct.displayName}"
                onAuthenticated()
                youtubeRepo.ensureVerifiedAndAutoSync(forceRefresh = true)
            }.onFailure { err ->
                if (err is com.rexmusic.app.domain.model.YouTubeAccountLimitException) {
                    _youtubeAccountLimitNotice.value = err.message
                }
                _youtubeAuthError.value = err.message ?: "Google verification failed. Please retry."
            }
        }
    }

    override fun onCleared() {
        YouTubeAuthKeepAliveService.stop(context)
        super.onCleared()
    }

    fun ensureYouTubeAutoSync(forceRefresh: Boolean = false) {
        if (youtubeImportProgress.value.isSyncing) return
        viewModelScope.launch {
            val res = youtubeRepo.ensureVerifiedAndAutoSync(forceRefresh = forceRefresh)
            res.onSuccess { count ->
                if (forceRefresh && count > 0) {
                    _youtubeStatusBanner.value = "Auto-synced $count tracks from YouTube Music"
                }
            }.onFailure { err ->
                val msg = err.message
                if (!msg.isNullOrBlank() && (forceRefresh || msg.contains("expired", ignoreCase = true) || msg.contains("reconnect", ignoreCase = true))) {
                    _youtubeStatusBanner.value = msg
                }
            }
        }
    }

    fun disconnectYouTubeAccount() {
        viewModelScope.launch {
            youtubeRepo.disconnect()
            _youtubeStatusBanner.value = "Signed out of YouTube Music"
        }
    }
}
