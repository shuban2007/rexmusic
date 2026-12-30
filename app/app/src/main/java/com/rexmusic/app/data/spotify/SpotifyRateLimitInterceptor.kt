package com.rexmusic.app.data.spotify

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.math.ceil

/**
 * Process-wide request pacer & HTTP 429 circuit-breaker for `api.spotify.com`:
 * - Spaces requests smoothly (default 260 ms ≈ 3.8 req/s) to stay inside Spotify Dev Mode's rolling 30s quota.
 * - On any HTTP 429, records `Retry-After` cooldown and short-circuits further requests locally
 *   with a synthetic 429 (`X-Rex-Cooldown: 1`) so parallel coroutines never extend the lockout window.
 */
class SpotifyRateLimitInterceptor(
    private val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val sleeper: (Long) -> Unit = { ms -> Thread.sleep(ms) },
    private val publishGlobalState: Boolean = false
) : Interceptor {

    private val lock = Any()
    private var nextAllowedAtMs = 0L
    @Volatile private var cooldownUntilMs = 0L

    fun remainingCooldownSec(): Int {
        val remMs = cooldownUntilMs - clockMs()
        return if (remMs > 0L) ceil(remMs / 1000.0).toInt().coerceAtLeast(1) else 0
    }

    fun clearCooldown() {
        cooldownUntilMs = 0L
        if (publishGlobalState) globalCooldownUntilMs = 0L
    }

    internal var matchAnyHostForTest: Boolean = false

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val isSpotifyApi = matchAnyHostForTest ||
            request.url.host.equals("api.spotify.com", ignoreCase = true) ||
            (request.url.host.contains("spotify.com", ignoreCase = true) && !request.url.encodedPath.startsWith("/api/token"))

        if (isSpotifyApi) {
            val remSec = remainingCooldownSec()
            if (remSec > 0) {
                val msg = """{"error":{"status":429,"message":"Rate limit cooldown active. Wait ${remSec}s."}}"""
                return Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(429)
                    .message("Too Many Requests")
                    .header("Retry-After", remSec.toString())
                    .header(HEADER_LOCAL_COOLDOWN, "1")
                    .body(msg.toResponseBody(JSON_MEDIA_TYPE))
                    .build()
            }
        }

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

        val response = chain.proceed(request)
        if (isSpotifyApi && response.code == 429) {
            val retryAfterSec = response.header("Retry-After")
                ?.trim()
                ?.toLongOrNull()
                ?.coerceIn(MIN_COOLDOWN_SEC, MAX_COOLDOWN_SEC)
                ?: DEFAULT_COOLDOWN_SEC
            val until = clockMs() + retryAfterSec * 1000L
            cooldownUntilMs = maxOf(cooldownUntilMs, until)
            if (publishGlobalState) {
                globalCooldownUntilMs = maxOf(globalCooldownUntilMs, until)
            }
        }
        return response
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 260L
        const val DEFAULT_COOLDOWN_SEC = 15L
        const val MIN_COOLDOWN_SEC = 3L
        const val MAX_COOLDOWN_SEC = 90L
        const val HEADER_LOCAL_COOLDOWN = "X-Rex-Cooldown"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        @Volatile
        private var globalCooldownUntilMs: Long = 0L

        fun activeCooldownSeconds(nowMs: Long = System.currentTimeMillis()): Int {
            val remMs = globalCooldownUntilMs - nowMs
            return if (remMs > 0L) ceil(remMs / 1000.0).toInt().coerceAtLeast(1) else 0
        }

        fun resetGlobalCooldown() {
            globalCooldownUntilMs = 0L
        }
    }
}
