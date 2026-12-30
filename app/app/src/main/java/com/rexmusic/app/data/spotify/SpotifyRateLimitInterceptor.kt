package com.rexmusic.app.data.spotify

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.math.ceil

/**
 * Process-wide request pacer & persistent HTTP 429 circuit-breaker for `api.spotify.com`:
 * - Spaces requests smoothly (default 300 ms ≈ 3.3 req/s) to stay inside Spotify Dev Mode's quota.
 * - Honors Spotify's REAL `Retry-After` header (up to 24h safety cap — never lies with a 90s clamp)
 *   and persists it across app restarts via [onCooldownUpdated] / [hydrateCooldown].
 * - Short-circuits further requests locally with a synthetic 429 (`X-Rex-Cooldown: 1`) while cooling down
 *   so parallel coroutines and app restarts never reset or extend Spotify's lockout window.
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
    @Volatile var onCooldownUpdated: ((Long) -> Unit)? = null
    internal var matchAnyHostForTest: Boolean = false

    fun remainingCooldownSec(): Int {
        val now = clockMs()
        val effectiveUntil = if (publishGlobalState) maxOf(cooldownUntilMs, globalCooldownUntilMs) else cooldownUntilMs
        val remMs = effectiveUntil - now
        if (remMs <= 0L) {
            if (cooldownUntilMs > 0L) {
                cooldownUntilMs = 0L
                if (publishGlobalState) {
                    globalCooldownUntilMs = 0L
                    _globalCooldownUntilMsFlow.value = 0L
                }
                onCooldownUpdated?.invoke(0L)
            }
            return 0
        }
        return ceil(remMs / 1000.0).toInt().coerceAtLeast(1)
    }

    fun hydrateCooldown(persistedUntilMs: Long) {
        val now = clockMs()
        if (persistedUntilMs <= now) return
        val next = maxOf(cooldownUntilMs, persistedUntilMs)
        cooldownUntilMs = next
        if (publishGlobalState) {
            globalCooldownUntilMs = maxOf(globalCooldownUntilMs, next)
            _globalCooldownUntilMsFlow.value = globalCooldownUntilMs
        }
    }

    fun clearCooldown() {
        cooldownUntilMs = 0L
        if (publishGlobalState) {
            globalCooldownUntilMs = 0L
            _globalCooldownUntilMsFlow.value = 0L
        }
        onCooldownUpdated?.invoke(0L)
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val isSpotifyApi = matchAnyHostForTest ||
            request.url.host.equals("api.spotify.com", ignoreCase = true) ||
            (request.url.host.contains("spotify.com", ignoreCase = true) && !request.url.encodedPath.startsWith("/api/token"))

        if (isSpotifyApi) {
            val remSec = remainingCooldownSec()
            if (remSec > 0) {
                val waitLabel = formatDuration(remSec)
                val msg = """{"error":{"status":429,"message":"Spotify rate limit active. Wait $waitLabel."}}"""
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
                _globalCooldownUntilMsFlow.value = globalCooldownUntilMs
            }
            onCooldownUpdated?.invoke(cooldownUntilMs)
        }
        return response
    }

    companion object {
        const val DEFAULT_MIN_INTERVAL_MS = 300L
        const val DEFAULT_COOLDOWN_SEC = 30L
        const val MIN_COOLDOWN_SEC = 3L
        const val MAX_COOLDOWN_SEC = 86_400L
        const val HEADER_LOCAL_COOLDOWN = "X-Rex-Cooldown"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        @Volatile
        private var globalCooldownUntilMs: Long = 0L
        private val _globalCooldownUntilMsFlow = MutableStateFlow(0L)
        val globalCooldownUntilMsFlow: StateFlow<Long> = _globalCooldownUntilMsFlow.asStateFlow()

        fun activeCooldownSeconds(nowMs: Long = System.currentTimeMillis()): Int {
            val remMs = globalCooldownUntilMs - nowMs
            return if (remMs > 0L) ceil(remMs / 1000.0).toInt().coerceAtLeast(1) else 0
        }

        fun hydrateGlobalCooldown(persistedUntilMs: Long, nowMs: Long = System.currentTimeMillis()) {
            if (persistedUntilMs <= nowMs) return
            val next = maxOf(globalCooldownUntilMs, persistedUntilMs)
            globalCooldownUntilMs = next
            _globalCooldownUntilMsFlow.value = next
        }

        fun resetGlobalCooldown() {
            globalCooldownUntilMs = 0L
            _globalCooldownUntilMsFlow.value = 0L
        }

        fun formatDuration(seconds: Int): String {
            val safe = seconds.coerceAtLeast(1)
            return when {
                safe < 60 -> "${safe}s"
                safe < 3600 -> {
                    val mins = ceil(safe / 60.0).toInt()
                    "~$mins min"
                }
                else -> {
                    val hrs = safe / 3600
                    val remMins = ceil((safe % 3600) / 60.0).toInt()
                    if (remMins >= 60) "~${hrs + 1} hr"
                    else if (remMins > 0) "~${hrs} hr ${remMins} min"
                    else "~${hrs} hr"
                }
            }
        }
    }
}
