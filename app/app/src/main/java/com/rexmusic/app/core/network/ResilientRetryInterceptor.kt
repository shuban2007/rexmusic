package com.rexmusic.app.core.network

import okhttp3.Interceptor
import okhttp3.Response
import kotlin.math.min
import kotlin.random.Random

/**
 * Silent OkHttp retry interceptor for HTTP 429 (`Retry-After` header respected) and transient
 * 5xx responses using bounded exponential backoff with jitter.
 * Never leaks retry counters or HTTP status codes to the UI.
 */
class ResilientRetryInterceptor(
    private val maxRetries: Int = 2,
    private val baseDelayMs: Long = 500L,
    private val maxDelayMs: Long = 3_000L,
    private val sleeper: (Long) -> Unit = { ms -> Thread.sleep(ms) },
    private val jitterProvider: (Long) -> Long = { bound ->
        if (bound <= 0L) 0L else Random.nextLong(0L, bound + 1L)
    }
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // Only auto-retry idempotent methods so mutations aren't double-submitted.
        val canRetryMethod = request.method.equals("GET", ignoreCase = true) ||
            request.method.equals("HEAD", ignoreCase = true)

        var attempt = 0
        var retried429Once = false
        var response = chain.proceed(request)

        while (canRetryMethod && attempt < maxRetries && isRetryableStatus(response.code)) {
            if (response.code == 429) {
                // Never auto-retry Spotify 429s or synthetic cooldown responses — honor Retry-After immediately
                val isSpotifyHost = request.url.host.contains("spotify.com", ignoreCase = true)
                if (isSpotifyHost || response.header("X-Rex-Cooldown") == "1" || retried429Once) {
                    return response
                }
                val retryAfterSec = response.header("Retry-After")?.trim()?.toLongOrNull()
                if (retryAfterSec == null || retryAfterSec > 2L) {
                    return response
                }
                retried429Once = true
            }
            val retryAfterHeader = response.header("Retry-After")
            val delayMs = computeBackoffDelayMs(
                attempt = attempt,
                retryAfterHeader = retryAfterHeader
            )
            response.close()
            try {
                sleeper(delayMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("Request interrupted during retry backoff")
            }
            attempt++
            response = chain.proceed(request)
        }
        return response
    }

    internal fun computeBackoffDelayMs(attempt: Int, retryAfterHeader: String?): Long {
        val headerSec = retryAfterHeader?.trim()?.toLongOrNull()
        val expMs = min(maxDelayMs, baseDelayMs * (1L shl attempt.coerceIn(0, 6)))
        val baseMs = if (headerSec != null && headerSec > 0L) {
            min(maxDelayMs, headerSec * 1000L)
        } else {
            expMs
        }
        val jitterBound = (baseMs / 4L).coerceAtLeast(100L)
        return min(maxDelayMs, baseMs + jitterProvider(jitterBound))
    }

    private fun isRetryableStatus(code: Int): Boolean =
        code == 429 || code == 500 || code == 502 || code == 503 || code == 504
}
