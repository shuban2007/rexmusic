package com.rexmusic.app.data.spotify

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.rexmusic.app.BuildConfig
import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.core.network.ResilientRetryInterceptor
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.security.SecureTokenStore
import com.rexmusic.app.core.security.StoredSpotifyCredentials
import com.rexmusic.app.data.dao.SpotifyAccountDao
import com.rexmusic.app.data.entity.SpotifyAccountProfileEntity
import com.rexmusic.app.domain.model.SpotifyAccountTier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles official Spotify OAuth 2.0 Authorization Code with PKCE via Android Custom Tabs.
 * - No hardcoded Client Secret in the APK.
 * - Uses `BuildConfig.SPOTIFY_CLIENT_ID` for automated zero-config login when baked in,
 *   with manual Client ID override strictly optional.
 * - Encrypts all tokens via [SecureTokenStore] (Android Keystore AES-256-GCM + DataStore).
 * - Silently maintains 1-hour access tokens via single-flight refresh & [SpotifyAuthAuthenticator].
 * - Coordinates the 180-day re-login cycle via [SpotifySessionLifecycleManager].
 */
@Singleton
class SpotifyPkceAuthManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefsRepo: UserPreferencesRepository,
    private val tokenStore: SecureTokenStore,
    private val lifecycleManager: SpotifySessionLifecycleManager,
    private val accountDao: SpotifyAccountDao,
    okHttpClient: OkHttpClient,
    json: Json
) {
    private val resilientPlainClient: OkHttpClient = okHttpClient.newBuilder()
        .addInterceptor(ResilientRetryInterceptor())
        .build()

    internal var accountsBaseUrlOverride: String? = null
    internal var apiBaseUrlOverride: String? = null

    private val accountsApi: SpotifyAccountsApiService by lazy {
        Retrofit.Builder()
            .baseUrl(accountsBaseUrlOverride ?: "https://accounts.spotify.com/")
            .client(resilientPlainClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(SpotifyAccountsApiService::class.java)
    }

    private val persistScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cooldownHydratedOnce = false

    val rateLimitInterceptor = SpotifyRateLimitInterceptor(publishGlobalState = true).also { interceptor ->
        interceptor.onCooldownUpdated = { untilMs ->
            persistScope.launch {
                prefsRepo.setSpotifyRateLimitedUntilMs(untilMs)
                if (untilMs > System.currentTimeMillis()) {
                    runCatching {
                        com.rexmusic.app.service.SpotifyPendingMutationWorker.scheduleAfterCooldown(context, untilMs)
                    }
                } else {
                    runCatching {
                        com.rexmusic.app.service.SpotifyPendingMutationWorker.enqueue(
                            context,
                            delayMs = com.rexmusic.app.data.spotify.SpotifyMutationCacheEngine.POST_COOLDOWN_BUFFER_MS,
                            replaceExisting = false
                        )
                    }
                }
            }
        }
    }

    suspend fun hydrateRateLimitCooldownIfNeeded() {
        if (cooldownHydratedOnce) return
        cooldownHydratedOnce = true
        val persisted = runCatching { prefsRepo.getSpotifyRateLimitedUntilMs() }.getOrDefault(0L)
        if (persisted > 0L) {
            rateLimitInterceptor.hydrateCooldown(persisted)
        }
    }

    fun resetRateLimitCooldown() {
        cooldownHydratedOnce = true
        rateLimitInterceptor.clearCooldown()
        persistScope.launch {
            prefsRepo.setSpotifyRateLimitedUntilMs(0L)
        }
    }

    val authenticatedOkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(25, java.util.concurrent.TimeUnit.SECONDS)
            .addInterceptor(rateLimitInterceptor)
            .addInterceptor(ResilientRetryInterceptor())
            .authenticator(
                SpotifyAuthAuthenticator(
                    refreshTokenProvider = { forceRefreshAccessToken().getOrNull() },
                    currentTokenProvider = { getCachedAccessTokenOnly() }
                )
            )
            .build()
    }

    val authenticatedWebApi: SpotifyWebApiService by lazy {
        Retrofit.Builder()
            .baseUrl(apiBaseUrlOverride ?: "https://api.spotify.com/")
            .client(authenticatedOkHttpClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(SpotifyWebApiService::class.java)
    }

    private val refreshMutex = Mutex()

    @Volatile
    private var pendingCodeVerifier: String? = null

    @Volatile
    private var pendingState: String? = null

    @Volatile
    var lastProfileErrorDetail: String? = null
        private set

    @Volatile
    var lastProfileHttpCode: Int? = null
        private set

    @Volatile
    private var legacyMigrationChecked = false

    fun hasBuiltInClientId(): Boolean = BuildConfig.SPOTIFY_CLIENT_ID.trim().isNotBlank()

    suspend fun resolveClientId(): String {
        val builtIn = BuildConfig.SPOTIFY_CLIENT_ID.trim()
        val optionalOverride = prefsRepo.preferences.first().spotifyClientId.trim()
        return optionalOverride.ifBlank { builtIn }
    }

    suspend fun migrateLegacyPlaintextTokensIfNeeded() {
        if (legacyMigrationChecked) return
        legacyMigrationChecked = true
        val legacy = prefsRepo.consumeLegacyPlaintextSpotifyTokens() ?: return
        val existing = tokenStore.readSpotifyCredentials()
        if (!existing.hasActiveTokens && (legacy.accessToken.isNotBlank() || legacy.refreshToken.isNotBlank())) {
            val prefs = prefsRepo.preferences.first()
            val now = System.currentTimeMillis()
            tokenStore.writeSpotifyCredentials(
                StoredSpotifyCredentials(
                    accessToken = legacy.accessToken,
                    refreshToken = legacy.refreshToken,
                    tokenIssuedAtMs = now,
                    expiresAtMs = legacy.expiresAtMs,
                    accountId = prefs.spotifySession.spotifyUserId,
                    displayName = prefs.spotifySession.displayName,
                    reauthRequired = false
                )
            )
            prefsRepo.updateSpotifyUiSnapshot(
                isConnected = legacy.accessToken.isNotBlank(),
                displayName = prefs.spotifySession.displayName,
                userId = prefs.spotifySession.spotifyUserId,
                tokenIssuedAtMs = now,
                expiresAtMs = legacy.expiresAtMs,
                needsReauth = false
            )
        }
    }

    suspend fun launchAuthorizationFlow(
        activityContext: Context,
        forceShowDialog: Boolean = false
    ): Result<Unit> {
        val clientId = resolveClientId()
        if (clientId.isBlank()) {
            val notice = RexErrorTranslator.translateSpotifyAuthError(missingClientConfig = true)
            return Result.failure(IllegalStateException(notice.message))
        }

        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateStateToken()
        pendingCodeVerifier = verifier
        pendingState = state
        // Persist PKCE verifier + state + clientId so Android process-kill during browser login / 2FA never loses them
        runCatching {
            tokenStore.writePendingPkce(
                codeVerifier = verifier,
                state = state,
                createdAtMs = System.currentTimeMillis(),
                clientId = clientId
            )
        }

        val authUri = Uri.Builder()
            .scheme("https")
            .authority("accounts.spotify.com")
            .path("authorize")
            .appendQueryParameter("client_id", clientId)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("state", state)
            .appendQueryParameter("scope", SPOTIFY_SCOPES)
            .apply {
                if (forceShowDialog) appendQueryParameter("show_dialog", "true")
            }
            .build()

        val launchContext = unwrapActivity(activityContext) ?: activityContext
        return try {
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            if (launchContext !is Activity) {
                customTabsIntent.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            customTabsIntent.launchUrl(launchContext, authUri)
            Result.success(Unit)
        } catch (_: ActivityNotFoundException) {
            runCatching {
                launchContext.startActivity(
                    Intent(Intent.ACTION_VIEW, authUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.recoverCatching {
                throw IllegalStateException("Please install or enable a web browser to sign in to Spotify.")
            }
        } catch (_: Throwable) {
            runCatching {
                launchContext.startActivity(
                    Intent(Intent.ACTION_VIEW, authUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.recoverCatching {
                throw IllegalStateException("Couldn’t open the sign-in screen. Please try again.")
            }
        }
    }

    private fun unwrapActivity(ctx: Context): Activity? {
        var cur: Context? = ctx
        while (cur is ContextWrapper) {
            if (cur is Activity) return cur
            cur = cur.baseContext
        }
        return null
    }

    suspend fun handleRedirectCallback(callbackUri: Uri): Result<String> = withContext(Dispatchers.IO) {
        val error = callbackUri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            val notice = RexErrorTranslator.translateSpotifyAuthError(oauthError = error)
            return@withContext if (notice.shouldShowToUser) {
                Result.failure(IllegalStateException(notice.message))
            } else {
                Result.failure(IllegalStateException(""))
            }
        }

        val code = callbackUri.getQueryParameter("code")
        val state = callbackUri.getQueryParameter("state")
        var verifier = pendingCodeVerifier
        var expectedState = pendingState
        var persistedClientId = ""
        if (verifier.isNullOrBlank()) {
            val persisted = runCatching { tokenStore.readPendingPkce() }.getOrNull()
            if (persisted != null && (System.currentTimeMillis() - persisted.createdAtMs) < PENDING_PKCE_TTL_MS) {
                verifier = persisted.codeVerifier
                expectedState = persisted.state
                persistedClientId = persisted.clientId
            }
        }

        if (code.isNullOrBlank() || verifier.isNullOrBlank() || (expectedState != null && state != expectedState)) {
            pendingCodeVerifier = null
            pendingState = null
            runCatching { tokenStore.clearPendingPkce() }
            val notice = RexErrorTranslator.translateSpotifyAuthError()
            return@withContext Result.failure(IllegalStateException(notice.message))
        }

        val clientId = resolveClientId().ifBlank { persistedClientId }
        if (clientId.isBlank()) {
            pendingCodeVerifier = null
            pendingState = null
            runCatching { tokenStore.clearPendingPkce() }
            val notice = RexErrorTranslator.translateSpotifyAuthError(missingClientConfig = true)
            return@withContext Result.failure(IllegalStateException(notice.message))
        }
        return@withContext try {
            val tokenResp = accountsApi.exchangeAuthorizationCode(
                code = code,
                redirectUri = BuildConfig.SPOTIFY_REDIRECT_URI,
                clientId = clientId,
                codeVerifier = verifier
            )
            pendingCodeVerifier = null
            pendingState = null
            runCatching { tokenStore.clearPendingPkce() }

            val body = tokenResp.body()
            if (!tokenResp.isSuccessful || body == null) {
                val errBody = runCatching { tokenResp.errorBody()?.string() }.getOrNull()
                val errDesc = errBody?.let { SpotifyJsonParser.extractSpotifyErrorMessageFromText(it) }
                val oauthErr = if (RexErrorTranslator.isInvalidGrantBody(errBody)) "invalid_grant" else null
                val notice = RexErrorTranslator.translateSpotifyAuthError(
                    httpCode = tokenResp.code(),
                    oauthError = oauthErr
                )
                val finalMsg = if (tokenResp.code() == 400 && !errDesc.isNullOrBlank()) {
                    "Spotify sign-in failed (HTTP 400): $errDesc"
                } else {
                    notice.message
                }
                return@withContext Result.failure(IllegalStateException(finalMsg))
            }

            val now = System.currentTimeMillis()
            val expiresAt = now + (body.expiresInSec * 1000L) - PROACTIVE_REFRESH_BUFFER_MS
            var profile = fetchCurrentUserProfileResilient("Bearer ${body.accessToken}")
            if (profile == null && lastProfileHttpCode != 403 && lastProfileHttpCode != 401) {
                kotlinx.coroutines.delay(450L)
                profile = fetchCurrentUserProfileResilient("Bearer ${body.accessToken}")
            }
            val displayName = profile?.displayName?.takeIf { it.isNotBlank() } ?: profile?.id ?: "Spotify Listener"
            val userId = profile?.id.orEmpty()
            val email = profile?.email.orEmpty()
            val tier = SpotifyAccountTier.fromProduct(profile?.product)
            val avatarUrl = profile?.images?.firstOrNull()?.url.orEmpty()

            val grantedScopes = body.scope.trim().ifBlank { SPOTIFY_SCOPES }
            val needsScopeUpgrade = !hasAllTwoWaySyncScopes(grantedScopes)
            tokenStore.writeSpotifyCredentials(
                StoredSpotifyCredentials(
                    accessToken = body.accessToken,
                    refreshToken = body.refreshToken.orEmpty(),
                    tokenIssuedAtMs = now,
                    expiresAtMs = expiresAt,
                    accountId = userId,
                    displayName = displayName,
                    email = email,
                    productTier = tier.rawValue,
                    avatarUrl = avatarUrl,
                    reauthRequired = false,
                    grantedScopes = grantedScopes
                )
            )
            if (userId.isNotBlank()) {
                accountDao.upsertProfile(
                    SpotifyAccountProfileEntity(
                        accountId = userId,
                        displayName = displayName,
                        email = email,
                        productTier = tier.rawValue,
                        avatarUrl = avatarUrl.takeIf { it.isNotBlank() },
                        tokenIssuedAtMs = now,
                        lastSyncedAtMs = 0L
                    )
                )
            }
            prefsRepo.updateSpotifyUiSnapshot(
                isConnected = true,
                displayName = displayName,
                userId = userId,
                email = email,
                productTier = tier,
                avatarUrl = avatarUrl.takeIf { it.isNotBlank() },
                tokenIssuedAtMs = now,
                expiresAtMs = expiresAt,
                needsReauth = false,
                grantedScopes = grantedScopes,
                requiresScopeUpgrade = needsScopeUpgrade
            )
            lifecycleManager.onFreshLoginCompleted()
            Result.success(displayName)
        } catch (t: Throwable) {
            val notice = RexErrorTranslator.translateSpotifyAuthError(throwable = t)
            Result.failure(
                IllegalStateException(
                    if (notice.shouldShowToUser) notice.message else "Spotify sign-in will continue when you’re back online."
                )
            )
        }
    }

    suspend fun getValidAccessToken(): Result<String> = withContext(Dispatchers.IO) {
        migrateLegacyPlaintextTokensIfNeeded()
        hydrateRateLimitCooldownIfNeeded()
        if (!lifecycleManager.evaluateSessionHealth()) {
            return@withContext Result.failure(
                IllegalStateException(RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE)
            )
        }
        val creds = tokenStore.readSpotifyCredentials()
        if (creds.accessToken.isBlank() && creds.refreshToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException(""))
        }
        val now = System.currentTimeMillis()
        if (creds.accessToken.isNotBlank() && now < creds.expiresAtMs) {
            return@withContext Result.success(creds.accessToken)
        }
        forceRefreshAccessToken()
    }

    suspend fun forceRefreshAccessToken(): Result<String> = withContext(Dispatchers.IO) {
        refreshMutex.withLock {
            migrateLegacyPlaintextTokensIfNeeded()
            val creds = tokenStore.readSpotifyCredentials()
            if (creds.reauthRequired || creds.refreshToken.isBlank()) {
                lifecycleManager.handleRevokedOrExpiredSession(clearRemoteLibraryCache = false)
                return@withLock Result.failure(
                    IllegalStateException(RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE)
                )
            }
            val now = System.currentTimeMillis()
            if (creds.tokenIssuedAtMs > 0L &&
                SpotifySessionLifecycleManager.isPastRenewalWindow(creds.tokenIssuedAtMs, now)
            ) {
                lifecycleManager.handleRevokedOrExpiredSession(clearRemoteLibraryCache = false)
                return@withLock Result.failure(
                    IllegalStateException(RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE)
                )
            }

            val clientId = resolveClientId()
            if (clientId.isBlank()) {
                val notice = RexErrorTranslator.translateSpotifyAuthError(missingClientConfig = true)
                return@withLock Result.failure(IllegalStateException(notice.message))
            }

            return@withLock try {
                val refreshed = accountsApi.refreshAccessToken(
                    refreshToken = creds.refreshToken,
                    clientId = clientId
                )
                val body = refreshed.body()
                if (!refreshed.isSuccessful || body == null) {
                    val errBody = runCatching { refreshed.errorBody()?.string() }.getOrNull()
                    if (refreshed.code() == 400 || refreshed.code() == 401 ||
                        RexErrorTranslator.isInvalidGrantBody(errBody)
                    ) {
                        lifecycleManager.handleRevokedOrExpiredSession(clearRemoteLibraryCache = false)
                        return@withLock Result.failure(
                            IllegalStateException(RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE)
                        )
                    }
                    // Transient 429 / 5xx: stay silent and avoid wiping tokens
                    return@withLock if (creds.accessToken.isNotBlank()) {
                        Result.success(creds.accessToken)
                    } else {
                        Result.failure(IllegalStateException(""))
                    }
                }

                val newExpiresAt = System.currentTimeMillis() + (body.expiresInSec * 1000L) - PROACTIVE_REFRESH_BUFFER_MS
                val nextScopes = body.scope.trim().ifBlank { creds.grantedScopes }
                val needsScopeUpgrade = !hasAllTwoWaySyncScopes(nextScopes)
                val nextCreds = creds.copy(
                    accessToken = body.accessToken,
                    refreshToken = body.refreshToken?.takeIf { it.isNotBlank() } ?: creds.refreshToken,
                    expiresAtMs = newExpiresAt,
                    reauthRequired = false,
                    grantedScopes = nextScopes
                )
                tokenStore.writeSpotifyCredentials(nextCreds)
                prefsRepo.updateSpotifyUiSnapshot(
                    isConnected = true,
                    displayName = nextCreds.displayName,
                    userId = nextCreds.accountId,
                    email = nextCreds.email,
                    productTier = SpotifyAccountTier.fromProduct(nextCreds.productTier),
                    avatarUrl = nextCreds.avatarUrl.takeIf { it.isNotBlank() },
                    tokenIssuedAtMs = nextCreds.tokenIssuedAtMs,
                    expiresAtMs = newExpiresAt,
                    needsReauth = false,
                    grantedScopes = nextScopes,
                    requiresScopeUpgrade = needsScopeUpgrade
                )
                Result.success(body.accessToken)
            } catch (_: Throwable) {
                // Network hiccup: never wipe session or surface noisy dialogs
                if (creds.accessToken.isNotBlank()) {
                    Result.success(creds.accessToken)
                } else {
                    Result.failure(IllegalStateException(""))
                }
            }
        }
    }

    suspend fun activeAccountId(): String? {
        migrateLegacyPlaintextTokensIfNeeded()
        return tokenStore.readSpotifyCredentials().accountId.takeIf { it.isNotBlank() }
    }

    private suspend fun fetchCurrentUserProfileResilient(bearer: String): SpotifyUserProfile? {
        return try {
            val resp = authenticatedWebApi.getCurrentUserRaw(bearer)
            if (resp.isSuccessful) {
                val parsed = SpotifyJsonParser.parseUserProfile(resp.body())
                if (parsed != null) {
                    lastProfileHttpCode = 200
                    lastProfileErrorDetail = null
                    parsed
                } else {
                    lastProfileHttpCode = resp.code()
                    lastProfileErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                        endpointLabel = "your profile",
                        httpCode = resp.code(),
                        spotifyErrorMessage = "Profile response missing user id"
                    ).message
                    null
                }
            } else {
                val errMsg = SpotifyJsonParser.extractSpotifyErrorMessage(resp)
                lastProfileHttpCode = resp.code()
                lastProfileErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                    endpointLabel = "your profile",
                    httpCode = resp.code(),
                    spotifyErrorMessage = errMsg
                ).message
                null
            }
        } catch (t: Throwable) {
            lastProfileHttpCode = null
            lastProfileErrorDetail = RexErrorTranslator.translateSpotifySyncError(
                endpointLabel = "your profile",
                throwable = t
            ).message
            null
        }
    }

    /**
     * Backfills Spotify profile metadata (especially `accountId`) when `/v1/me` transiently failed
     * during OAuth redirect handling.
     */
    suspend fun refreshUserProfileIfMissing(): String = withContext(Dispatchers.IO) {
        val creds = tokenStore.readSpotifyCredentials()
        if (creds.accountId.isNotBlank() && creds.displayName != "Spotify Listener") {
            return@withContext creds.accountId
        }
        val token = getValidAccessToken().getOrNull() ?: return@withContext ""
        val profile = fetchCurrentUserProfileResilient("Bearer $token") ?: return@withContext creds.accountId
        val userId = profile.id.trim()
        if (userId.isBlank()) return@withContext creds.accountId
        val displayName = profile.displayName?.takeIf { it.isNotBlank() } ?: userId
        val email = profile.email.orEmpty()
        val tier = SpotifyAccountTier.fromProduct(profile.product)
        val avatarUrl = profile.images.firstOrNull()?.url.orEmpty()
        val updated = creds.copy(
            accountId = userId,
            displayName = displayName,
            email = email,
            productTier = tier.rawValue,
            avatarUrl = avatarUrl
        )
        tokenStore.writeSpotifyCredentials(updated)
        accountDao.upsertProfile(
            SpotifyAccountProfileEntity(
                accountId = userId,
                displayName = displayName,
                email = email,
                productTier = tier.rawValue,
                avatarUrl = avatarUrl.takeIf { it.isNotBlank() },
                tokenIssuedAtMs = updated.tokenIssuedAtMs,
                lastSyncedAtMs = accountDao.getProfile(userId)?.lastSyncedAtMs ?: 0L
            )
        )
        prefsRepo.updateSpotifyUiSnapshot(
            isConnected = true,
            displayName = displayName,
            userId = userId,
            email = email,
            productTier = tier,
            avatarUrl = avatarUrl.takeIf { it.isNotBlank() },
            tokenIssuedAtMs = updated.tokenIssuedAtMs,
            expiresAtMs = updated.expiresAtMs,
            needsReauth = false,
            grantedScopes = updated.grantedScopes,
            requiresScopeUpgrade = !hasAllTwoWaySyncScopes(updated.grantedScopes)
        )
        userId
    }

    suspend fun activeAccountTier(): SpotifyAccountTier {
        migrateLegacyPlaintextTokensIfNeeded()
        return SpotifyAccountTier.fromProduct(tokenStore.readSpotifyCredentials().productTier)
    }

    suspend fun getCachedAccessTokenOnly(): String? {
        migrateLegacyPlaintextTokensIfNeeded()
        return tokenStore.readSpotifyCredentials().accessToken.takeIf { it.isNotBlank() }
    }

    suspend fun checkSessionOnForeground() = withContext(Dispatchers.IO) {
        migrateLegacyPlaintextTokensIfNeeded()
        hydrateRateLimitCooldownIfNeeded()
        val healthy = lifecycleManager.evaluateSessionHealth()
        if (healthy) {
            val creds = tokenStore.readSpotifyCredentials()
            if (creds.hasActiveTokens) {
                val upgradeNeeded = !hasAllTwoWaySyncScopes(creds.grantedScopes)
                prefsRepo.updateSpotifyUiSnapshot(
                    isConnected = true,
                    displayName = creds.displayName,
                    userId = creds.accountId,
                    email = creds.email,
                    productTier = SpotifyAccountTier.fromProduct(creds.productTier),
                    avatarUrl = creds.avatarUrl.takeIf { it.isNotBlank() },
                    tokenIssuedAtMs = creds.tokenIssuedAtMs,
                    expiresAtMs = creds.expiresAtMs,
                    needsReauth = false,
                    grantedScopes = creds.grantedScopes,
                    requiresScopeUpgrade = upgradeNeeded
                )
            }
        }
    }

    suspend fun requiresScopeUpgrade(): Boolean {
        migrateLegacyPlaintextTokensIfNeeded()
        val creds = tokenStore.readSpotifyCredentials()
        return creds.hasActiveTokens && !hasAllTwoWaySyncScopes(creds.grantedScopes)
    }

    suspend fun disconnect() {
        val accountId = activeAccountId().orEmpty()
        rateLimitInterceptor.clearCooldown()
        lifecycleManager.onManualDisconnect(accountId)
    }

    companion object {
        val REQUIRED_TWO_WAY_SCOPES: Set<String> = setOf(
            "user-library-read",
            "user-library-modify",
            "playlist-read-private",
            "playlist-read-collaborative",
            "playlist-modify-public",
            "playlist-modify-private",
            "user-follow-read",
            "user-follow-modify",
            "user-read-playback-state",
            "user-modify-playback-state",
            "user-read-currently-playing",
            "user-read-recently-played"
        )

        const val SPOTIFY_SCOPES =
            "user-read-private user-read-email user-library-read user-library-modify playlist-read-private playlist-read-collaborative playlist-modify-public playlist-modify-private user-follow-read user-follow-modify user-top-read user-read-recently-played streaming user-modify-playback-state user-read-playback-state user-read-currently-playing"
        private const val PROACTIVE_REFRESH_BUFFER_MS = 120_000L
        private const val PENDING_PKCE_TTL_MS = 15L * 60L * 1000L

        fun hasAllTwoWaySyncScopes(grantedScopes: String): Boolean {
            if (grantedScopes.isBlank()) return false
            val granted = grantedScopes.split(Regex("\\s+")).filter { it.isNotBlank() }.toSet()
            return REQUIRED_TWO_WAY_SCOPES.all { it in granted }
        }

        fun generateCodeVerifier(): String {
            val bytes = ByteArray(64)
            SecureRandom().nextBytes(bytes)
            return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }

        fun generateCodeChallenge(verifier: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
            return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }

        private fun generateStateToken(): String {
            val bytes = ByteArray(24)
            SecureRandom().nextBytes(bytes)
            return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        }
    }
}
