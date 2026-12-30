package com.rexmusic.app.data.spotify

import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.core.error.RexUserNotice
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.security.SecureTokenStore
import com.rexmusic.app.data.dao.SpotifyAccountDao
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.domain.model.SpotifyAccountTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight 6-month (180-day) Spotify re-login lifecycle engine.
 * Tracks `tokenIssuedAtMs` internally without exposing token timers or technical strings to the UI.
 * When expired or revoked (`invalid_grant`), clears ONLY Spotify auth tokens — never local
 * downloads or YouTube Music sessions.
 */
@Singleton
class SpotifySessionLifecycleManager @Inject constructor(
    private val tokenStore: SecureTokenStore,
    private val prefsRepo: UserPreferencesRepository,
    private val spotifyImportDao: SpotifyImportDao,
    private val spotifyAccountDao: SpotifyAccountDao
) {
    private val _reloginNotice = MutableStateFlow<RexUserNotice?>(null)
    val reloginNotice: StateFlow<RexUserNotice?> = _reloginNotice.asStateFlow()

    @Volatile
    private var syncDao: SpotifySyncDao? = null

    @Inject
    fun attachSyncDao(dao: SpotifySyncDao) {
        this.syncDao = dao
    }

    internal var clockMs: () -> Long = { System.currentTimeMillis() }

    /**
     * Checks whether the stored Spotify session has reached its 180-day renewal window.
     * Safe to run on app launch / foreground resume; never interrupts active audio playback.
     */
    suspend fun evaluateSessionHealth(): Boolean {
        val creds = tokenStore.readSpotifyCredentials()
        if (creds.reauthRequired) {
            _reloginNotice.value = RexErrorTranslator.spotifyReloginNotice()
            return false
        }
        if (!creds.hasActiveTokens) {
            _reloginNotice.value = null
            return true
        }
        val issuedAt = creds.tokenIssuedAtMs
        if (issuedAt > 0L && isPastRenewalWindow(issuedAtMs = issuedAt, nowMs = clockMs())) {
            handleRevokedOrExpiredSession(clearRemoteLibraryCache = false)
            return false
        }
        _reloginNotice.value = null
        return true
    }

    suspend fun handleRevokedOrExpiredSession(clearRemoteLibraryCache: Boolean = false) {
        val existing = tokenStore.readSpotifyCredentials()
        tokenStore.markSpotifyReauthRequired()
        prefsRepo.updateSpotifyUiSnapshot(
            isConnected = false,
            displayName = existing.displayName,
            userId = existing.accountId,
            email = existing.email,
            productTier = SpotifyAccountTier.fromProduct(existing.productTier),
            avatarUrl = existing.avatarUrl.takeIf { it.isNotBlank() },
            tokenIssuedAtMs = 0L,
            expiresAtMs = 0L,
            needsReauth = true
        )
        if (clearRemoteLibraryCache && existing.accountId.isNotBlank()) {
            spotifyImportDao.clearAccountSnapshot(existing.accountId)
            spotifyAccountDao.deleteProfile(existing.accountId)
        }
        _reloginNotice.value = RexErrorTranslator.spotifyReloginNotice()
    }

    suspend fun onFreshLoginCompleted() {
        _reloginNotice.value = null
    }

    suspend fun onManualDisconnect(accountId: String) {
        tokenStore.clearSpotifyCredentials()
        if (accountId.isNotBlank()) {
            spotifyImportDao.clearAccountSnapshot(accountId)
            spotifyAccountDao.deleteProfile(accountId)
            runCatching { syncDao?.clearSyncTablesForAccount(accountId) }
        }
        // Clear any orphaned blank-account rows from an interrupted profile lookup
        spotifyImportDao.clearAccountSnapshot("")
        runCatching { syncDao?.clearSyncTablesForAccount("") }
        prefsRepo.clearSpotifySession()
        _reloginNotice.value = null
    }

    fun dismissNoticeTemporarily() {
        _reloginNotice.value = null
    }

    companion object {
        const val RENEWAL_WINDOW_DAYS = 180L
        const val RENEWAL_WINDOW_MS = RENEWAL_WINDOW_DAYS * 24L * 60L * 60L * 1000L

        fun isPastRenewalWindow(issuedAtMs: Long, nowMs: Long): Boolean {
            if (issuedAtMs <= 0L) return false
            return (nowMs - issuedAtMs) >= RENEWAL_WINDOW_MS
        }
    }
}
