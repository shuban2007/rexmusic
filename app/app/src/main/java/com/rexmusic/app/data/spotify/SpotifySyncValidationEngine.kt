package com.rexmusic.app.data.spotify

import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.security.SecureTokenStore
import com.rexmusic.app.data.dao.SpotifyAccountDao
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.entity.SpotifyAccountProfileEntity
import com.rexmusic.app.domain.model.SpotifyAccountTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

enum class SpotifyHealthState(val badgeLabel: String) {
    DISCONNECTED("Setup"),
    VALIDATING("Checking"),
    HEALTHY("Verified"),
    DEGRADED("Needs Fix"),
    RATE_LIMITED("Busy"),
    NEEDS_REAUTH("Refresh"),
    SETUP_BLOCKED("Blocked"),
    NETWORK_OFFLINE("Offline")
}

data class SpotifyDiagnosticReport(
    val overallState: SpotifyHealthState = SpotifyHealthState.DISCONNECTED,
    val summary: String = "",
    val recommendedAction: String? = null,
    val lastCheckedAtMs: Long = 0L,
    val clientIdOk: Boolean = false,
    val tokenOk: Boolean = false,
    val profileOk: Boolean = false,
    val likedOk: Boolean = false,
    val playlistsOk: Boolean = false,
    val remoteLikedCount: Int? = null,
    val remotePlaylistCount: Int? = null,
    val cachedLikedCount: Int = 0,
    val cachedPlaylistCount: Int = 0,
    val lastEndpoint: String? = null,
    val lastHttpCode: Int? = null,
    val lastErrorDetail: String? = null,
    val profileDisplayName: String = "",
    val accountId: String = "",
    val grantedScopeCount: Int = 0
) {
    val hasActionableIssue: Boolean
        get() = overallState == SpotifyHealthState.DEGRADED ||
            overallState == SpotifyHealthState.RATE_LIMITED ||
            overallState == SpotifyHealthState.NEEDS_REAUTH ||
            overallState == SpotifyHealthState.SETUP_BLOCKED ||
            overallState == SpotifyHealthState.NETWORK_OFFLINE
}

/**
 * Unified Spotify Backend Validation & Self-Rectification Engine.
 *
 * Verifies every layer of the Spotify pipeline against the real Spotify Web API:
 * 1. Client ID format & presence
 * 2. Encrypted token presence, expiry, and proactive silent refresh
 * 3. Live `GET /v1/me` profile & `accountId` backfill (eliminates stuck "Spotify Listener" state)
 * 4. Granted OAuth scopes check
 * 5. Live `GET /v1/me/tracks?limit=1` & `GET /v1/me/playlists?limit=1` read probes
 * 6. Local Room cache consistency vs. remote totals (flags empty/stale sync states)
 *
 * Publishes one single-source-of-truth [report] observed by Settings, Downloads, Home & Library
 * so screens can never contradict each other (e.g. "Connected" + stale "Disconnected" banner).
 */
@Singleton
class SpotifySyncValidationEngine @Inject constructor(
    private val authManager: SpotifyPkceAuthManager,
    private val spotifyDao: SpotifyImportDao,
    private val accountDao: SpotifyAccountDao,
    private val tokenStore: SecureTokenStore,
    private val prefsRepo: UserPreferencesRepository
) {
    private val _report = MutableStateFlow(SpotifyDiagnosticReport())
    val report: StateFlow<SpotifyDiagnosticReport> = _report.asStateFlow()

    private val validateMutex = Mutex()
    @Volatile
    private var lastRemoteProbeCompletedAtMs: Long = 0L
    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    internal var minProbeIntervalMs: Long = DEFAULT_PROBE_COOLDOWN_MS

    fun resetOnDisconnect() {
        lastRemoteProbeCompletedAtMs = 0L
        _report.value = SpotifyDiagnosticReport(
            overallState = SpotifyHealthState.DISCONNECTED,
            summary = "Disconnected",
            lastCheckedAtMs = clockMs()
        )
    }

    fun reportSyncOutcome(
        succeeded: Boolean,
        playlistsCount: Int,
        tracksCount: Int,
        failedPlaylists: Int = 0,
        lastError: String? = null,
        lastEndpoint: String? = null,
        lastHttpCode: Int? = null
    ) {
        val current = _report.value
        val now = System.currentTimeMillis()
        val nextState = when {
            succeeded && failedPlaylists == 0 -> SpotifyHealthState.HEALTHY
            succeeded && failedPlaylists > 0 -> SpotifyHealthState.DEGRADED
            lastHttpCode == 401 -> SpotifyHealthState.NEEDS_REAUTH
            lastHttpCode == 403 -> SpotifyHealthState.SETUP_BLOCKED
            lastHttpCode == 429 -> SpotifyHealthState.RATE_LIMITED
            else -> SpotifyHealthState.DEGRADED
        }
        val nextSummary = when {
            succeeded && failedPlaylists == 0 ->
                "Synced $tracksCount tracks across $playlistsCount playlists"
            succeeded && failedPlaylists > 0 ->
                "Synced $playlistsCount playlists ($failedPlaylists need retry)"
            !lastError.isNullOrBlank() -> lastError
            else -> "Spotify sync needs a retry"
        }
        _report.value = current.copy(
            overallState = nextState,
            summary = nextSummary,
            recommendedAction = if (nextState == SpotifyHealthState.HEALTHY) null else when (nextState) {
                SpotifyHealthState.NEEDS_REAUTH -> "Sign in again"
                SpotifyHealthState.SETUP_BLOCKED -> "Check Spotify Dashboard → User Management"
                SpotifyHealthState.RATE_LIMITED -> "Wait a moment and tap Verify & Sync"
                else -> "Tap Verify & Sync"
            },
            lastCheckedAtMs = now,
            cachedPlaylistCount = playlistsCount,
            lastEndpoint = lastEndpoint ?: current.lastEndpoint,
            lastHttpCode = lastHttpCode,
            lastErrorDetail = if (succeeded && failedPlaylists == 0) null else (lastError ?: current.lastErrorDetail)
        )
    }

    /**
     * Runs a full live diagnostic probe against Spotify's backend and automatically rectifies:
     * - Expired 1-hour access tokens (silent refresh)
     * - Missing `accountId` / `"Spotify Listener"` display name (live `/v1/me` backfill)
     * - Stale contradictory UI banners
     */
    suspend fun validateAndRectify(
        forceRemoteProbe: Boolean = true,
        bypassCooldown: Boolean = false
    ): SpotifyDiagnosticReport =
        withContext(Dispatchers.IO) {
            val activeCdSec = SpotifyRateLimitInterceptor.activeCooldownSeconds()
            if (forceRemoteProbe && activeCdSec > 0) {
                val notice = RexErrorTranslator.spotifyCooldownNotice(activeCdSec)
                val cdReport = _report.value.copy(
                    overallState = SpotifyHealthState.RATE_LIMITED,
                    summary = notice.message,
                    recommendedAction = "Keep using RexMusic normally — likes & playlist edits are cached and will sync automatically in ~${SpotifyRateLimitInterceptor.formatDuration(activeCdSec)}",
                    lastCheckedAtMs = clockMs(),
                    lastHttpCode = 429
                )
                _report.value = cdReport
                return@withContext cdReport
            }
            val nowCheck = clockMs()
            val cached = _report.value
            if (forceRemoteProbe && !bypassCooldown &&
                lastRemoteProbeCompletedAtMs > 0L &&
                (nowCheck - lastRemoteProbeCompletedAtMs) in 0L until minProbeIntervalMs &&
                cached.overallState != SpotifyHealthState.DISCONNECTED &&
                cached.overallState != SpotifyHealthState.VALIDATING
            ) {
                return@withContext cached
            }
            if (!validateMutex.tryLock()) return@withContext _report.value
            try {
                val now = clockMs()
                val clientId = authManager.resolveClientId()
                val clientIdOk = CLIENT_ID_HEX_REGEX.matches(clientId)

                authManager.migrateLegacyPlaintextTokensIfNeeded()
                val creds = tokenStore.readSpotifyCredentials()
                val cachedPlaylists = spotifyDao.getPlaylistsSnapshotForAccount(creds.accountId)
                    .ifEmpty { if (creds.accountId.isBlank()) spotifyDao.observePlaylists().first() else emptyList() }
                val cachedUserPlaylistCount = cachedPlaylists.count {
                    it.spotifyId != SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
                }
                val cachedLikedCount = spotifyDao.getCandidatesForPlaylistSnapshot(
                    SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
                ).distinctBy { it.spotifyTrackId }.size
                val scopeCount = creds.grantedScopes.split(Regex("\\s+")).count { it.isNotBlank() }

                if (!clientIdOk) {
                    val out = SpotifyDiagnosticReport(
                        overallState = SpotifyHealthState.DISCONNECTED,
                        summary = "Add your 32-character Spotify Client ID to connect.",
                        recommendedAction = "Follow the 3-step guide above",
                        lastCheckedAtMs = now,
                        clientIdOk = false
                    )
                    _report.value = out
                    return@withContext out
                }

                if (!creds.hasActiveTokens || creds.reauthRequired) {
                    val state = if (creds.reauthRequired) SpotifyHealthState.NEEDS_REAUTH else SpotifyHealthState.DISCONNECTED
                    val out = SpotifyDiagnosticReport(
                        overallState = state,
                        summary = if (creds.reauthRequired) {
                            RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE
                        } else {
                            "Ready to sign in to Spotify."
                        },
                        recommendedAction = "Tap Connect Spotify",
                        lastCheckedAtMs = now,
                        clientIdOk = true,
                        cachedPlaylistCount = cachedUserPlaylistCount,
                        cachedLikedCount = cachedLikedCount
                    )
                    _report.value = out
                    return@withContext out
                }

                if (!forceRemoteProbe) {
                    val out = _report.value.copy(
                        clientIdOk = true,
                        tokenOk = true,
                        cachedPlaylistCount = cachedUserPlaylistCount,
                        cachedLikedCount = cachedLikedCount,
                        grantedScopeCount = scopeCount
                    )
                    _report.value = out
                    return@withContext out
                }

                _report.value = _report.value.copy(
                    overallState = SpotifyHealthState.VALIDATING,
                    summary = "Checking Spotify connection, profile & library access…",
                    clientIdOk = true,
                    tokenOk = true,
                    grantedScopeCount = scopeCount
                )

                val tokenRes = authManager.getValidAccessToken()
                var token = tokenRes.getOrElse { err ->
                    val msg = err.message?.takeIf { it.isNotBlank() } ?: RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE
                    val out = SpotifyDiagnosticReport(
                        overallState = SpotifyHealthState.NEEDS_REAUTH,
                        summary = msg,
                        recommendedAction = "Tap Sign in again",
                        lastCheckedAtMs = System.currentTimeMillis(),
                        clientIdOk = true,
                        tokenOk = false,
                        cachedPlaylistCount = cachedUserPlaylistCount,
                        cachedLikedCount = cachedLikedCount,
                        lastEndpoint = "POST /api/token",
                        lastErrorDetail = msg
                    )
                    _report.value = out
                    return@withContext out
                }

                var bearer = "Bearer $token"
                var profileOk = false
                var likedOk = false
                var playlistsOk = false
                var remoteLiked: Int? = null
                var remotePlaylists: Int? = null
                var lastEndpoint: String? = null
                var lastHttpCode: Int? = null
                var lastErrorDetail: String? = null
                var resolvedAccountId = creds.accountId
                var resolvedDisplayName = creds.displayName
                var saw401AfterRefresh = false
                var sawCore403 = false
                var sawPartial403 = false
                var saw429 = false
                var sawNetwork = false

                // Stage 1: Probe & backfill GET /v1/me (retries once on 401 via silent token refresh)
                suspend fun runProfileProbe(authHeader: String): Pair<Boolean, Int?> {
                    return try {
                        val resp = authManager.authenticatedWebApi.getCurrentUserRaw(authHeader)
                        if (resp.isSuccessful) {
                            val profile = SpotifyJsonParser.parseUserProfile(resp.body())
                            if (profile != null) {
                                resolvedAccountId = profile.id
                                resolvedDisplayName = profile.displayName?.takeIf { it.isNotBlank() } ?: profile.id
                                val email = profile.email.orEmpty()
                                val tier = SpotifyAccountTier.fromProduct(profile.product)
                                val avatar = profile.images.firstOrNull()?.url.orEmpty()
                                val latestCreds = tokenStore.readSpotifyCredentials()
                                val updatedCreds = latestCreds.copy(
                                    accountId = resolvedAccountId,
                                    displayName = resolvedDisplayName,
                                    email = email,
                                    productTier = tier.rawValue,
                                    avatarUrl = avatar,
                                    reauthRequired = false
                                )
                                tokenStore.writeSpotifyCredentials(updatedCreds)
                                accountDao.upsertProfile(
                                    SpotifyAccountProfileEntity(
                                        accountId = resolvedAccountId,
                                        displayName = resolvedDisplayName,
                                        email = email,
                                        productTier = tier.rawValue,
                                        avatarUrl = avatar.takeIf { it.isNotBlank() },
                                        tokenIssuedAtMs = updatedCreds.tokenIssuedAtMs,
                                        lastSyncedAtMs = accountDao.getProfile(resolvedAccountId)?.lastSyncedAtMs ?: 0L
                                    )
                                )
                                prefsRepo.updateSpotifyUiSnapshot(
                                    isConnected = true,
                                    displayName = resolvedDisplayName,
                                    userId = resolvedAccountId,
                                    email = email,
                                    productTier = tier,
                                    avatarUrl = avatar.takeIf { it.isNotBlank() },
                                    tokenIssuedAtMs = updatedCreds.tokenIssuedAtMs,
                                    expiresAtMs = updatedCreds.expiresAtMs,
                                    needsReauth = false,
                                    grantedScopes = updatedCreds.grantedScopes,
                                    requiresScopeUpgrade = !SpotifyPkceAuthManager.hasAllTwoWaySyncScopes(updatedCreds.grantedScopes)
                                )
                                true to 200
                            } else {
                                lastEndpoint = "GET /v1/me"
                                lastHttpCode = resp.code()
                                lastErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                                    endpointLabel = "your profile",
                                    httpCode = resp.code(),
                                    spotifyErrorMessage = "Response missing user id"
                                ).message
                                false to resp.code()
                            }
                        } else {
                            val errMsg = SpotifyJsonParser.extractSpotifyErrorMessage(resp)
                            lastEndpoint = "GET /v1/me"
                            lastHttpCode = resp.code()
                            lastErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                                endpointLabel = "your profile",
                                httpCode = resp.code(),
                                spotifyErrorMessage = errMsg
                            ).message
                            false to resp.code()
                        }
                    } catch (t: Throwable) {
                        sawNetwork = RexErrorTranslator.isTransientNetwork(t)
                        lastEndpoint = "GET /v1/me"
                        lastErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                            endpointLabel = "your profile",
                            throwable = t
                        ).message
                        false to null
                    }
                }

                var (pOk, pCode) = runProfileProbe(bearer)
                if (!pOk && pCode == 401) {
                    val refreshed = authManager.forceRefreshAccessToken().getOrNull()
                    if (!refreshed.isNullOrBlank()) {
                        token = refreshed
                        bearer = "Bearer $refreshed"
                        val retry = runProfileProbe(bearer)
                        pOk = retry.first
                        pCode = retry.second
                    }
                    if (!pOk && pCode == 401) saw401AfterRefresh = true
                }
                profileOk = pOk
                if (pCode == 403) sawCore403 = true
                if (pCode == 429) saw429 = true

                // Stage 2: Probe GET /v1/me/tracks?limit=1 (Liked Songs read access)
                if (!saw401AfterRefresh) {
                    try {
                        val resp = authManager.authenticatedWebApi.getSavedTracksRaw(bearer, limit = 1, offset = 0)
                        if (resp.isSuccessful) {
                            likedOk = true
                            remoteLiked = SpotifyJsonParser.parseTrackItemsPage(resp.body()).total
                        } else {
                            val errMsg = SpotifyJsonParser.extractSpotifyErrorMessage(resp)
                            if (resp.code() == 401) saw401AfterRefresh = true
                            if (resp.code() == 403) sawPartial403 = true
                            if (resp.code() == 429) saw429 = true
                            if (lastErrorDetail == null || resp.code() == 403) {
                                lastEndpoint = "GET /v1/me/tracks"
                                lastHttpCode = resp.code()
                                lastErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                                    endpointLabel = "Liked Songs",
                                    httpCode = resp.code(),
                                    spotifyErrorMessage = errMsg
                                ).message
                            }
                        }
                    } catch (t: Throwable) {
                        if (RexErrorTranslator.isTransientNetwork(t)) sawNetwork = true
                        if (lastErrorDetail == null) {
                            lastEndpoint = "GET /v1/me/tracks"
                            lastErrorDetail = RexErrorTranslator.translateSpotifySyncError("Liked Songs", throwable = t).message
                        }
                    }
                }

                // Stage 3: Probe GET /v1/me/playlists?limit=1 (Playlists read access)
                if (!saw401AfterRefresh) {
                    try {
                        val resp = authManager.authenticatedWebApi.getUserPlaylistsRaw(bearer, limit = 1, offset = 0)
                        if (resp.isSuccessful) {
                            playlistsOk = true
                            remotePlaylists = SpotifyJsonParser.parsePlaylistsPage(resp.body()).total
                        } else {
                            val errMsg = SpotifyJsonParser.extractSpotifyErrorMessage(resp)
                            if (resp.code() == 401) saw401AfterRefresh = true
                            if (resp.code() == 403) sawCore403 = true
                            if (resp.code() == 429) saw429 = true
                            if (lastErrorDetail == null || resp.code() == 403) {
                                lastEndpoint = "GET /v1/me/playlists"
                                lastHttpCode = resp.code()
                                lastErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                                    endpointLabel = "your playlists",
                                    httpCode = resp.code(),
                                    spotifyErrorMessage = errMsg
                                ).message
                            }
                        }
                    } catch (t: Throwable) {
                        if (RexErrorTranslator.isTransientNetwork(t)) sawNetwork = true
                        if (lastErrorDetail == null) {
                            lastEndpoint = "GET /v1/me/playlists"
                            lastErrorDetail = RexErrorTranslator.translateSpotifySyncError("your playlists", throwable = t).message
                        }
                    }
                }

                // Only block full library sync when core profile/playlists endpoints return 403.
                // If only Liked Songs returned 403, mark DEGRADED so playlists still sync cleanly.
                val overall = when {
                    saw401AfterRefresh -> SpotifyHealthState.NEEDS_REAUTH
                    sawCore403 -> SpotifyHealthState.SETUP_BLOCKED
                    saw429 && !(profileOk && playlistsOk) -> SpotifyHealthState.RATE_LIMITED
                    sawNetwork && !(profileOk || playlistsOk) -> SpotifyHealthState.NETWORK_OFFLINE
                    profileOk && likedOk && playlistsOk -> SpotifyHealthState.HEALTHY
                    sawPartial403 -> SpotifyHealthState.DEGRADED
                    else -> SpotifyHealthState.DEGRADED
                }

                val summary = when (overall) {
                    SpotifyHealthState.HEALTHY -> {
                        val plInfo = remotePlaylists?.let { "$it playlists" } ?: "$cachedUserPlaylistCount playlists"
                        val lkInfo = remoteLiked?.let { "$it liked" } ?: "$cachedLikedCount liked"
                        "Verified • $plInfo • $lkInfo"
                    }
                    SpotifyHealthState.SETUP_BLOCKED -> lastErrorDetail ?: "Spotify blocked access to this account."
                    SpotifyHealthState.NEEDS_REAUTH -> lastErrorDetail ?: RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE
                    SpotifyHealthState.RATE_LIMITED -> "Spotify is rate-limiting requests right now. Wait a moment and retry."
                    SpotifyHealthState.NETWORK_OFFLINE -> "Couldn’t reach Spotify servers. Check your internet connection."
                    SpotifyHealthState.DEGRADED -> lastErrorDetail ?: "Some Spotify endpoints didn’t respond."
                    else -> ""
                }

                val action = when (overall) {
                    SpotifyHealthState.HEALTHY -> {
                        val needsSync = (remotePlaylists != null && remotePlaylists > 0 && cachedUserPlaylistCount == 0) ||
                            (remoteLiked != null && remoteLiked > 0 && cachedLikedCount == 0)
                        if (needsSync) "Tap Sync Now to download your library" else null
                    }
                    SpotifyHealthState.SETUP_BLOCKED -> "Open Spotify Dashboard → User Management & confirm Premium owner"
                    SpotifyHealthState.NEEDS_REAUTH -> "Tap Sign in again"
                    SpotifyHealthState.RATE_LIMITED -> "Wait 5–10 seconds, then tap Verify & Sync"
                    SpotifyHealthState.NETWORK_OFFLINE -> "Check Wi-Fi or mobile data and retry"
                    SpotifyHealthState.DEGRADED -> "Tap Verify & Sync"
                    else -> null
                }

                val completedAt = clockMs()
                val out = SpotifyDiagnosticReport(
                    overallState = overall,
                    summary = summary,
                    recommendedAction = action,
                    lastCheckedAtMs = completedAt,
                    clientIdOk = true,
                    tokenOk = !saw401AfterRefresh,
                    profileOk = profileOk,
                    likedOk = likedOk,
                    playlistsOk = playlistsOk,
                    remoteLikedCount = remoteLiked,
                    remotePlaylistCount = remotePlaylists,
                    cachedLikedCount = cachedLikedCount,
                    cachedPlaylistCount = cachedUserPlaylistCount,
                    lastEndpoint = if (overall == SpotifyHealthState.HEALTHY) null else lastEndpoint,
                    lastHttpCode = if (overall == SpotifyHealthState.HEALTHY) null else lastHttpCode,
                    lastErrorDetail = if (overall == SpotifyHealthState.HEALTHY) null else lastErrorDetail,
                    profileDisplayName = resolvedDisplayName,
                    accountId = resolvedAccountId,
                    grantedScopeCount = scopeCount
                )
                lastRemoteProbeCompletedAtMs = completedAt
                _report.value = out
                out
            } finally {
                validateMutex.unlock()
            }
        }

    companion object {
        const val DEFAULT_PROBE_COOLDOWN_MS = 120_000L
        private val CLIENT_ID_HEX_REGEX = Regex("^[a-fA-F0-9]{32}$")
    }
}
