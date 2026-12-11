package com.rexmusic.app.data.spotify

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import com.rexmusic.app.BuildConfig
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles official Spotify OAuth 2.0 Authorization Code with PKCE.
 * Never collects Spotify passwords; stores only scoped OAuth tokens locally.
 */
@Singleton
class SpotifyPkceAuthManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefsRepo: UserPreferencesRepository,
    okHttpClient: OkHttpClient,
    json: Json
) {
    private val accountsApi: SpotifyAccountsApiService = Retrofit.Builder()
        .baseUrl("https://accounts.spotify.com/")
        .client(okHttpClient)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(SpotifyAccountsApiService::class.java)

    private val webApi: SpotifyWebApiService = Retrofit.Builder()
        .baseUrl("https://api.spotify.com/")
        .client(okHttpClient)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(SpotifyWebApiService::class.java)

    @Volatile
    private var pendingCodeVerifier: String? = null

    @Volatile
    private var pendingState: String? = null

    suspend fun resolveClientId(): String {
        val custom = prefsRepo.preferences.first().spotifyClientId.trim()
        return custom.ifBlank { BuildConfig.SPOTIFY_CLIENT_ID.trim() }
    }

    suspend fun launchAuthorizationFlow(activityContext: Context): Result<Unit> {
        val clientId = resolveClientId()
        if (clientId.isBlank()) {
            return Result.failure(
                IllegalStateException("Configure your Spotify Developer Client ID in Settings or Spotify Import first.")
            )
        }

        val verifier = generateCodeVerifier()
        val challenge = generateCodeChallenge(verifier)
        val state = generateStateToken()
        pendingCodeVerifier = verifier
        pendingState = state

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
            .build()

        return try {
            val customTabsIntent = CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
            customTabsIntent.launchUrl(activityContext, authUri)
            Result.success(Unit)
        } catch (_: ActivityNotFoundException) {
            runCatching {
                activityContext.startActivity(
                    Intent(Intent.ACTION_VIEW, authUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }.recoverCatching {
                throw IllegalStateException("No web browser found on this device to open Spotify sign-in.")
            }
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException("Could not open Spotify sign-in: ${t.message ?: "browser unavailable"}")
            )
        }
    }

    suspend fun handleRedirectCallback(callbackUri: Uri): Result<String> = withContext(Dispatchers.IO) {
        val error = callbackUri.getQueryParameter("error")
        if (!error.isNullOrBlank()) {
            val msg = if (error == "access_denied") {
                "Spotify authorization was cancelled."
            } else {
                "Spotify auth failed: $error"
            }
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val code = callbackUri.getQueryParameter("code")
        val state = callbackUri.getQueryParameter("state")
        val verifier = pendingCodeVerifier
        val expectedState = pendingState

        if (code.isNullOrBlank() || verifier.isNullOrBlank()) {
            return@withContext Result.failure(
                IllegalStateException("Incomplete Spotify callback. Please tap Connect Spotify again.")
            )
        }
        if (expectedState != null && state != expectedState) {
            return@withContext Result.failure(IllegalStateException("OAuth state mismatch; rejected for security."))
        }

        val clientId = resolveClientId()
        return@withContext try {
            val tokenResp = accountsApi.exchangeAuthorizationCode(
                code = code,
                redirectUri = BuildConfig.SPOTIFY_REDIRECT_URI,
                clientId = clientId,
                codeVerifier = verifier
            )
            pendingCodeVerifier = null
            pendingState = null

            val body = tokenResp.body()
            if (!tokenResp.isSuccessful || body == null) {
                val hint = when (tokenResp.code()) {
                    400, 401 -> "Check your Spotify Client ID and confirm redirect URI is ${BuildConfig.SPOTIFY_REDIRECT_URI}."
                    429 -> "Spotify rate-limited sign-in. Wait a moment and retry."
                    else -> "HTTP ${tokenResp.code()}"
                }
                return@withContext Result.failure(
                    IllegalStateException("Spotify sign-in rejected: $hint")
                )
            }

            val profileResp = runCatching { webApi.getCurrentUser("Bearer ${body.accessToken}") }.getOrNull()
            val profile = profileResp?.body()
            val displayName = profile?.displayName?.takeIf { it.isNotBlank() } ?: profile?.id ?: "Spotify User"
            val userId = profile?.id.orEmpty()

            prefsRepo.saveSpotifySession(
                accessToken = body.accessToken,
                refreshToken = body.refreshToken.orEmpty(),
                expiresAtMs = System.currentTimeMillis() + (body.expiresInSec * 1000L) - 60_000L,
                displayName = displayName,
                userId = userId
            )

            Result.success(displayName)
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(friendlyNetworkError("Spotify sign-in", t)))
        }
    }

    suspend fun getValidAccessToken(): Result<String> = withContext(Dispatchers.IO) {
        val tokens = prefsRepo.spotifyTokens.first()
        if (tokens.accessToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Spotify account is not connected."))
        }
        if (System.currentTimeMillis() < tokens.expiresAtMs) {
            return@withContext Result.success(tokens.accessToken)
        }
        if (tokens.refreshToken.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Spotify session expired. Please reconnect."))
        }

        val clientId = resolveClientId()
        if (clientId.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Missing Spotify Client ID."))
        }

        return@withContext try {
            val refreshed = accountsApi.refreshAccessToken(
                refreshToken = tokens.refreshToken,
                clientId = clientId
            )
            val body = refreshed.body()
            if (!refreshed.isSuccessful || body == null) {
                val msg = if (refreshed.code() == 400 || refreshed.code() == 401) {
                    "Spotify session expired or revoked. Tap Connect Spotify to sign in again."
                } else {
                    "Spotify token refresh failed (HTTP ${refreshed.code()})."
                }
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val session = prefsRepo.preferences.first().spotifySession
            prefsRepo.saveSpotifySession(
                accessToken = body.accessToken,
                refreshToken = body.refreshToken ?: tokens.refreshToken,
                expiresAtMs = System.currentTimeMillis() + (body.expiresInSec * 1000L) - 60_000L,
                displayName = session.displayName,
                userId = session.spotifyUserId
            )
            Result.success(body.accessToken)
        } catch (t: Throwable) {
            Result.failure(IllegalStateException(friendlyNetworkError("Spotify token refresh", t)))
        }
    }

    private fun friendlyNetworkError(action: String, t: Throwable): String = when (t) {
        is UnknownHostException, is ConnectException ->
            "$action failed: no internet connection. Check Wi-Fi or mobile data."
        is SocketTimeoutException ->
            "$action timed out. Spotify servers took too long to respond."
        else -> "$action failed: ${t.message ?: t::class.java.simpleName}"
    }

    suspend fun disconnect() {
        prefsRepo.clearSpotifySession()
    }

    companion object {
        const val SPOTIFY_SCOPES =
            "user-read-private user-library-read playlist-read-private playlist-read-collaborative"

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
