package com.rexmusic.app.data.spotify

import okhttp3.Interceptor
import okhttp3.Response

/**
 * Lightweight request-throttling interceptor for `api.spotify.com` so burst two-way syncs
 * space requests smoothly and avoid triggering HTTP 429 rate limits.
 */
class SpotifyRateLimitInterceptor(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val sleeper: (Long) -> Unit = { ms -> Thread.sleep(ms) }
) : Interceptor {

    private val lock = Any()
    private var nextAllowedAtMs = 0L

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (request.url.host.contains("spotify.com", ignoreCase = true) && minIntervalMs > 0L) {
            val sleepMs = synchronized(lock) {
                val now = clockMs()
                val scheduled = maxOf(now, nextAllowedAtMs)
                nextAllowedAtMs = scheduled + minIntervalMs
                (scheduled - now).coerceAtLeast(0L)
            }
            if (sleepMs > 0L) {
                try {
                    sleeper(sleepMs)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException("Interrupted while throttling Spotify request")
                }
            }
        }
        return chain.proceed(request)
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 90L
    }
}
