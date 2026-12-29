package com.rexmusic.app.data.spotify

import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/**
 * Silent OkHttp Authenticator for Spotify Web API requests.
 * On HTTP 401 Unauthorized, refreshes the 1-hour access token once via the single-flight
 * refresh lock in [SpotifyPkceAuthManager] and retries the request transparently.
 */
class SpotifyAuthAuthenticator(
    private val refreshTokenProvider: suspend () -> String?,
    private val currentTokenProvider: suspend () -> String?
) : Authenticator {

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.request.url.host.contains("accounts.spotify.com", ignoreCase = true)) {
            return null
        }
        if (responseCount(response) >= 2) {
            return null
        }

        val failedBearer = response.request.header("Authorization")
            ?.removePrefix("Bearer ")
            ?.trim()
            .orEmpty()

        val nextToken = runBlocking {
            val latest = currentTokenProvider()?.trim().orEmpty()
            if (latest.isNotBlank() && latest != failedBearer) {
                latest
            } else {
                refreshTokenProvider()?.trim().orEmpty()
            }
        }
        if (nextToken.isBlank() || nextToken == failedBearer) {
            return null
        }
        return response.request.newBuilder()
            .header("Authorization", "Bearer $nextToken")
            .build()
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
