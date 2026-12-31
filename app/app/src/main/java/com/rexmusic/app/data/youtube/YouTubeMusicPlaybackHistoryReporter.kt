package com.rexmusic.app.data.youtube

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.asObjectOrNull
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.asStringOrNull
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

/**
 * Parsed YouTube Music InnerTube `player.playbackTracking` payload returned by an authenticated
 * `WEB_REMIX` `/youtubei/v1/player` request.
 */
data class YouTubePlaybackTrackingInfo(
    val videoId: String,
    val videostatsPlaybackUrl: String?,
    val videostatsWatchtimeUrl: String?,
    val scheduledFlushWalltimeSeconds: List<Int> = DEFAULT_SCHEDULED_FLUSH_SECONDS,
    val defaultFlushIntervalSeconds: Int = DEFAULT_FLUSH_INTERVAL_SECONDS,
    val durationSeconds: Long = 0L
) {
    companion object {
        val DEFAULT_SCHEDULED_FLUSH_SECONDS: List<Int> = listOf(10, 20, 30)
        const val DEFAULT_FLUSH_INTERVAL_SECONDS: Int = 40
    }
}

data class YouTubePlaybackPingParams(
    val cpn: String,
    val currentTimeMs: Long,
    val realTimeMs: Long,
    val isPlaying: Boolean = true
)

data class YouTubeWatchtimePingParams(
    val cpn: String,
    val segmentStartMs: Long,
    val segmentEndMs: Long,
    val currentTimeMs: Long,
    val realTimeMs: Long,
    val isPlaying: Boolean,
    val isFinal: Boolean = false
)

/**
 * Pure helper utilities for building authenticated YouTube Music `WEB_REMIX`
 * `/api/stats/playback` and `/api/stats/watchtime` requests matching the official web player.
 */
object YouTubeMusicPlaybackTrackingHelper {

    private const val CPN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
    private const val CPN_LENGTH = 16
    private const val YTM_HOST = "music.youtube.com"

    fun buildCpnNonce(random: Random = Random.Default): String = buildString(CPN_LENGTH) {
        repeat(CPN_LENGTH) {
            append(CPN_ALPHABET[random.nextInt(CPN_ALPHABET.length)])
        }
    }

    fun formatSeconds(ms: Long): String {
        val clamped = ms.coerceAtLeast(0L)
        return String.format(Locale.US, "%.3f", clamped / 1000.0)
    }

    fun parsePlaybackTracking(videoId: String, playerRoot: JsonObject): YouTubePlaybackTrackingInfo? {
        val tracking = playerRoot["playbackTracking"]?.asObjectOrNull() ?: return null
        val playbackUrl = tracking["videostatsPlaybackUrl"]?.asObjectOrNull()
            ?.get("baseUrl")?.asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
        val watchtimeUrl = tracking["videostatsWatchtimeUrl"]?.asObjectOrNull()
            ?.get("baseUrl")?.asStringOrNull()?.trim()?.takeIf { it.isNotBlank() }
        if (playbackUrl == null && watchtimeUrl == null) return null

        val scheduledRaw = (tracking["videostatsScheduledFlushWalltimeSeconds"] as? JsonArray)
            ?.mapNotNull { el ->
                runCatching { el.jsonPrimitive.content.toInt() }.getOrNull()?.takeIf { it in 5..300 }
            }
            ?.distinct()
            ?.sorted()
            .orEmpty()
        val scheduled = if (scheduledRaw.isNotEmpty()) {
            scheduledRaw
        } else {
            YouTubePlaybackTrackingInfo.DEFAULT_SCHEDULED_FLUSH_SECONDS
        }

        val defaultInterval = tracking["videostatsDefaultFlushIntervalSeconds"]?.asStringOrNull()
            ?.toIntOrNull()
            ?.coerceIn(15, 120)
            ?: YouTubePlaybackTrackingInfo.DEFAULT_FLUSH_INTERVAL_SECONDS

        val durationSeconds = playerRoot["videoDetails"]?.asObjectOrNull()
            ?.get("lengthSeconds")?.asStringOrNull()
            ?.toLongOrNull()
            ?.coerceAtLeast(0L)
            ?: 0L

        return YouTubePlaybackTrackingInfo(
            videoId = videoId.trim(),
            videostatsPlaybackUrl = playbackUrl,
            videostatsWatchtimeUrl = watchtimeUrl,
            scheduledFlushWalltimeSeconds = scheduled,
            defaultFlushIntervalSeconds = defaultInterval,
            durationSeconds = durationSeconds
        )
    }

    /**
     * Rewrites `s.youtube.com` / `www.youtube.com` tracking hosts to first-party `music.youtube.com`
     * so cookie scope, `Origin`, `Referer`, and `SAPISIDHASH` all match YouTube Music while avoiding
     * tracker DNS blocks on `s.youtube.com`. Non-YouTube hosts (e.g. `127.0.0.1` in tests) stay intact.
     */
    fun normalizeTrackingBaseUrl(rawUrl: String): HttpUrl? {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return null
        val hostLower = parsed.host.lowercase(Locale.US)
        return if (hostLower == "s.youtube.com" || hostLower == "www.youtube.com") {
            parsed.newBuilder()
                .scheme("https")
                .host(YTM_HOST)
                .port(443)
                .build()
        } else {
            parsed
        }
    }

    fun buildPlaybackUrl(
        tracking: YouTubePlaybackTrackingInfo,
        params: YouTubePlaybackPingParams,
        clientVersion: String
    ): HttpUrl? {
        val raw = tracking.videostatsPlaybackUrl ?: return null
        val base = normalizeTrackingBaseUrl(raw) ?: return null
        val maxMs = if (tracking.durationSeconds > 0L) tracking.durationSeconds * 1000L else Long.MAX_VALUE
        val safeCmtMs = params.currentTimeMs.coerceIn(0L, maxMs)
        val safeRtMs = params.realTimeMs.coerceAtLeast(0L)

        val builder = base.newBuilder()
            .setQueryParameter("ver", "2")
            .setQueryParameter("cpn", params.cpn)
            .setQueryParameter("c", "WEB_REMIX")
            .setQueryParameter(
                "cver",
                clientVersion.ifBlank { YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION }
            )
            .setQueryParameter("ns", "yt")
            .setQueryParameter("el", "detailpage")
            .setQueryParameter("cmt", formatSeconds(safeCmtMs))
            .setQueryParameter("rt", formatSeconds(safeRtMs))
            .setQueryParameter("state", if (params.isPlaying) "playing" else "paused")
            .setQueryParameter("volume", "100")
            .setQueryParameter("muted", "0")
            .setQueryParameter("fs", "0")
            .setQueryParameter("lact", safeRtMs.toString())

        if (base.queryParameter("docid").isNullOrBlank() && tracking.videoId.isNotBlank()) {
            builder.setQueryParameter("docid", tracking.videoId)
        }
        if (tracking.durationSeconds > 0L) {
            builder.setQueryParameter("len", tracking.durationSeconds.toString())
        }
        return builder.build()
    }

    fun buildWatchtimeUrl(
        tracking: YouTubePlaybackTrackingInfo,
        params: YouTubeWatchtimePingParams,
        clientVersion: String
    ): HttpUrl? {
        val raw = tracking.videostatsWatchtimeUrl ?: return null
        val base = normalizeTrackingBaseUrl(raw) ?: return null
        val maxMs = if (tracking.durationSeconds > 0L) tracking.durationSeconds * 1000L else Long.MAX_VALUE
        val safeStartMs = params.segmentStartMs.coerceIn(0L, maxMs)
        val safeEndMs = params.segmentEndMs.coerceIn(safeStartMs, maxMs)
        val safeCmtMs = params.currentTimeMs.coerceIn(0L, maxMs)
        val safeRtMs = params.realTimeMs.coerceAtLeast(0L)

        val builder = base.newBuilder()
            .setQueryParameter("ver", "2")
            .setQueryParameter("cpn", params.cpn)
            .setQueryParameter("c", "WEB_REMIX")
            .setQueryParameter(
                "cver",
                clientVersion.ifBlank { YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION }
            )
            .setQueryParameter("ns", "yt")
            .setQueryParameter("el", "detailpage")
            .setQueryParameter("st", formatSeconds(safeStartMs))
            .setQueryParameter("et", formatSeconds(safeEndMs))
            .setQueryParameter("cmt", formatSeconds(safeCmtMs))
            .setQueryParameter("rt", formatSeconds(safeRtMs))
            .setQueryParameter("state", if (params.isPlaying) "playing" else "paused")
            .setQueryParameter("volume", "100")
            .setQueryParameter("muted", "0")
            .setQueryParameter("fs", "0")
            .setQueryParameter("lact", safeRtMs.toString())

        if (base.queryParameter("docid").isNullOrBlank() && tracking.videoId.isNotBlank()) {
            builder.setQueryParameter("docid", tracking.videoId)
        }
        if (tracking.durationSeconds > 0L) {
            builder.setQueryParameter("len", tracking.durationSeconds.toString())
        }
        if (params.isFinal) {
            builder.setQueryParameter("final", "1")
        }
        return builder.build()
    }

    /**
     * Builds an authenticated GET request for `/api/stats/playback` or `/api/stats/watchtime`
     * with `Authorization: SAPISIDHASH`, `Cookie`, `Origin`, `Referer`, `X-Origin`,
     * `X-Goog-AuthUser`, `X-Goog-PageId` (Brand Accounts), `X-Goog-Visitor-Id`, and client headers.
     * Returns `null` if session cookies cannot produce a `SAPISIDHASH` authorization token.
     */
    fun buildAuthenticatedStatsRequest(
        url: HttpUrl,
        creds: YouTubeMusicCredentials,
        userAgent: String
    ): Request? {
        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(creds.cookieHeader)
        if (!YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)) return null
        val authHeader = YouTubeMusicInnerTubeParser.buildAuthorizationHeader(
            cookieMap = cookieMap,
            origin = YouTubeMusicInnerTubeParser.YTM_ORIGIN
        ) ?: return null

        val clientVersion = creds.clientVersion.ifBlank {
            YouTubeMusicInnerTubeParser.DEFAULT_WEB_REMIX_VERSION
        }

        return Request.Builder()
            .url(url)
            .get()
            .header("Authorization", authHeader)
            .header("Cookie", creds.cookieHeader)
            .header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
            .header("Referer", "${YouTubeMusicInnerTubeParser.YTM_ORIGIN}/")
            .header("X-Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
            .header("X-Goog-AuthUser", creds.authUserIndex.ifBlank { "0" })
            .header("X-Youtube-Client-Name", "67")
            .header("X-Youtube-Client-Version", clientVersion)
            .header("User-Agent", userAgent)
            .header("Accept", "*/*")
            .apply {
                if (creds.pageId.isNotBlank()) header("X-Goog-PageId", creds.pageId)
                if (creds.visitorData.isNotBlank()) header("X-Goog-Visitor-Id", creds.visitorData)
            }
            .build()
    }
}

/**
 * Stateful YouTube Music listening-history & watchtime reporter.
 *
 * For each play (including replays and `RepeatMode.ONE` loops), generates a fresh 16-char `cpn`,
 * waits for [initialPlaybackDelayMs] of *active* playback (pausing cleanly instead of dropping
 * the play on pause/resume), sends `videostatsPlaybackUrl` once playback qualifies, then sends
 * `videostatsWatchtimeUrl` pings on YouTube's flush schedule (`[10, 20, 30]`s, then every `40`s),
 * plus on pause, seek, track switch, and track completion (`final=1`).
 *
 * Re-checks [isReportingAllowed] before fetching `/youtubei/v1/player` and before every stats
 * ping so turning `shareListeningActivity` OFF guarantees zero network traffic (even mid-song).
 */
class YouTubeMusicPlaybackHistoryReporter(
    private val scope: CoroutineScope,
    private val isReportingAllowed: suspend () -> Boolean,
    private val fetchTracking: suspend (videoId: String) -> Result<YouTubePlaybackTrackingInfo?>,
    private val sendPlaybackPing: suspend (YouTubePlaybackTrackingInfo, YouTubePlaybackPingParams) -> Result<Boolean>,
    private val sendWatchtimePing: suspend (YouTubePlaybackTrackingInfo, YouTubeWatchtimePingParams) -> Result<Boolean>,
    private val positionProvider: () -> Long,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val initialPlaybackDelayMs: Long = DEFAULT_INITIAL_PLAYBACK_DELAY_MS,
    private val heartbeatTickMs: Long = DEFAULT_HEARTBEAT_TICK_MS,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val cpnGenerator: () -> String = { YouTubeMusicPlaybackTrackingHelper.buildCpnNonce() }
) {
    private val lock = Any()
    private val sessionSeq = AtomicLong(0L)
    private var activeSession: ActiveSession? = null
    private var loopJob: Job? = null

    private class ActiveSession(
        val sessionId: Long,
        val videoId: String,
        val cpn: String,
        val durationMs: Long,
        val startedWallMs: Long,
        var isPlaying: Boolean,
        var lastKnownPositionMs: Long,
        var segmentStartMs: Long,
        var activePlayAccumulatedMs: Long = 0L,
        var playbackPingSent: Boolean = false,
        var fetchingTracking: Boolean = false,
        var nextPlaybackAttemptActiveMs: Long = 0L,
        var trackingInfo: YouTubePlaybackTrackingInfo? = null,
        var flushIndex: Int = 0,
        var nextWatchtimeThresholdActiveMs: Long = 10_000L
    )

    private data class PendingWatchtimeDispatch(
        val sessionId: Long,
        val tracking: YouTubePlaybackTrackingInfo,
        val params: YouTubeWatchtimePingParams
    )

    fun startSession(
        videoId: String,
        durationMs: Long,
        initialPositionMs: Long,
        isPlaying: Boolean,
        previousSessionFinalPositionMs: Long? = null
    ) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) {
            finishCurrentSession(previousSessionFinalPositionMs ?: positionProvider())
            return
        }

        val safeInitialPos = initialPositionMs.coerceAtLeast(0L)
        val prevDispatch: PendingWatchtimeDispatch?
        val newSessionId: Long
        synchronized(lock) {
            prevDispatch = buildFinishDispatchLocked(previousSessionFinalPositionMs)
            loopJob?.cancel()
            val id = sessionSeq.incrementAndGet()
            newSessionId = id
            activeSession = ActiveSession(
                sessionId = id,
                videoId = cleanId,
                cpn = cpnGenerator(),
                durationMs = durationMs.coerceAtLeast(0L),
                startedWallMs = nowMs(),
                isPlaying = isPlaying,
                lastKnownPositionMs = safeInitialPos,
                segmentStartMs = safeInitialPos,
                nextPlaybackAttemptActiveMs = initialPlaybackDelayMs.coerceAtLeast(0L)
            )
            loopJob = scope.launch(ioDispatcher) {
                runSessionLoop(newSessionId)
            }
        }
        prevDispatch?.let { dispatchWatchtimeAsync(it) }
    }

    fun updatePlayingState(isPlaying: Boolean, currentPositionMs: Long) {
        val safePos = currentPositionMs.coerceAtLeast(0L)
        val pauseDispatch: PendingWatchtimeDispatch?
        synchronized(lock) {
            val s = activeSession ?: return
            if (s.isPlaying == isPlaying) {
                if (isPlaying) s.lastKnownPositionMs = safePos
                return
            }
            if (!isPlaying) {
                // Transitioning playing -> paused: flush played segment without dropping the session.
                s.isPlaying = false
                s.lastKnownPositionMs = safePos
                pauseDispatch = buildWatchtimeDispatchLocked(
                    session = s,
                    endPositionMs = safePos,
                    cmtPositionMs = safePos,
                    isPlaying = false,
                    isFinal = false
                )
                if (pauseDispatch != null) {
                    s.segmentStartMs = safePos
                }
            } else {
                // Transitioning paused -> playing: start a fresh segment at the live playback position
                // once the initial playback ping has already been sent.
                s.isPlaying = true
                s.lastKnownPositionMs = safePos
                if (s.playbackPingSent) {
                    s.segmentStartMs = safePos
                }
                pauseDispatch = null
            }
        }
        pauseDispatch?.let { dispatchWatchtimeAsync(it) }
    }

    fun onSeek(previousPositionMs: Long, newPositionMs: Long) {
        val prevSafe = previousPositionMs.coerceAtLeast(0L)
        val newSafe = newPositionMs.coerceAtLeast(0L)
        val seekDispatch: PendingWatchtimeDispatch?
        synchronized(lock) {
            val s = activeSession ?: return
            val effectivePrev = if (prevSafe > 0L) prevSafe else s.lastKnownPositionMs
            seekDispatch = if (s.isPlaying) {
                buildWatchtimeDispatchLocked(
                    session = s,
                    endPositionMs = effectivePrev,
                    cmtPositionMs = newSafe,
                    isPlaying = true,
                    isFinal = false
                )
            } else null
            s.segmentStartMs = newSafe
            s.lastKnownPositionMs = newSafe
        }
        seekDispatch?.let { dispatchWatchtimeAsync(it) }
    }

    fun finishCurrentSession(finalPositionMs: Long? = null) {
        val finalDispatch: PendingWatchtimeDispatch?
        synchronized(lock) {
            finalDispatch = buildFinishDispatchLocked(finalPositionMs)
            loopJob?.cancel()
            loopJob = null
            activeSession = null
        }
        finalDispatch?.let { dispatchWatchtimeAsync(it) }
    }

    /**
     * Immediately drops the active session with ZERO network requests (used on account logout,
     * account switch, or switching away from YouTube Music).
     */
    fun cancelWithoutFlush() {
        synchronized(lock) {
            sessionSeq.incrementAndGet()
            loopJob?.cancel()
            loopJob = null
            activeSession = null
        }
    }

    private fun buildFinishDispatchLocked(finalPositionMs: Long?): PendingWatchtimeDispatch? {
        val s = activeSession ?: return null
        val livePos = when {
            finalPositionMs == null -> s.lastKnownPositionMs
            finalPositionMs <= 0L && s.lastKnownPositionMs > 0L -> s.lastKnownPositionMs
            else -> finalPositionMs.coerceAtLeast(0L)
        }
        val clampedEnd = if (s.durationMs > 0L) livePos.coerceAtMost(s.durationMs) else livePos
        val dispatch = buildWatchtimeDispatchLocked(
            session = s,
            endPositionMs = clampedEnd,
            cmtPositionMs = clampedEnd,
            isPlaying = false,
            isFinal = true
        )
        return dispatch
    }

    private fun buildWatchtimeDispatchLocked(
        session: ActiveSession,
        endPositionMs: Long,
        cmtPositionMs: Long,
        isPlaying: Boolean,
        isFinal: Boolean
    ): PendingWatchtimeDispatch? {
        val tracking = session.trackingInfo ?: return null
        if (!session.playbackPingSent || tracking.videostatsWatchtimeUrl.isNullOrBlank()) return null

        val maxMs = if (tracking.durationSeconds > 0L) tracking.durationSeconds * 1000L else Long.MAX_VALUE
        val safeStart = session.segmentStartMs.coerceIn(0L, maxMs)
        val safeEnd = endPositionMs.coerceIn(0L, maxMs)
        if (safeEnd < safeStart) return null
        if (!isFinal && (safeEnd - safeStart) < MIN_NON_FINAL_SEGMENT_MS) return null

        return PendingWatchtimeDispatch(
            sessionId = session.sessionId,
            tracking = tracking,
            params = YouTubeWatchtimePingParams(
                cpn = session.cpn,
                segmentStartMs = safeStart,
                segmentEndMs = safeEnd,
                currentTimeMs = cmtPositionMs.coerceIn(0L, maxMs),
                realTimeMs = (nowMs() - session.startedWallMs).coerceAtLeast(0L),
                isPlaying = isPlaying,
                isFinal = isFinal
            )
        )
    }

    private suspend fun runSessionLoop(sessionId: Long) {
        val tickMs = heartbeatTickMs.coerceAtLeast(100L)
        while (currentCoroutineContext().isActive) {
            delay(tickMs)

            var shouldTriggerPlayback = false
            var videoIdToFetch = ""
            var watchtimeToSend: PendingWatchtimeDispatch? = null
            var shouldStopLoop = false

            synchronized(lock) {
                val s = activeSession
                if (s == null || s.sessionId != sessionId) {
                    shouldStopLoop = true
                } else if (s.isPlaying) {
                    val livePos = positionProvider().coerceAtLeast(0L)
                    if (livePos >= s.lastKnownPositionMs || livePos > 0L) {
                        s.lastKnownPositionMs = livePos
                    }
                    s.activePlayAccumulatedMs += tickMs

                    if (!s.playbackPingSent && !s.fetchingTracking && s.activePlayAccumulatedMs >= s.nextPlaybackAttemptActiveMs) {
                        s.fetchingTracking = true
                        shouldTriggerPlayback = true
                        videoIdToFetch = s.videoId
                    } else if (s.playbackPingSent && s.activePlayAccumulatedMs >= s.nextWatchtimeThresholdActiveMs) {
                        watchtimeToSend = buildWatchtimeDispatchLocked(
                            session = s,
                            endPositionMs = s.lastKnownPositionMs,
                            cmtPositionMs = s.lastKnownPositionMs,
                            isPlaying = true,
                            isFinal = false
                        )
                        if (watchtimeToSend != null) {
                            s.segmentStartMs = s.lastKnownPositionMs
                        }
                        s.nextWatchtimeThresholdActiveMs = computeNextThresholdMs(s)
                    }
                }
            }

            if (shouldStopLoop) return

            if (shouldTriggerPlayback) {
                handleInitialPlaybackQualification(sessionId, videoIdToFetch)
            } else {
                watchtimeToSend?.let { sendWatchtimeIfAllowed(it) }
            }
        }
    }

    private suspend fun handleInitialPlaybackQualification(sessionId: Long, videoId: String) {
        val allowed = isAllowedSafely()
        if (!allowed) {
            synchronized(lock) {
                resetSessionOnDisabledLocked(sessionId)
            }
            return
        }

        val tracking = runSuspendSafely { fetchTracking(videoId).getOrNull() }.getOrNull()
        if (tracking == null) {
            // Retry only after a backoff interval instead of hammering /player every second.
            synchronized(lock) {
                val s = activeSession
                if (s != null && s.sessionId == sessionId) {
                    s.fetchingTracking = false
                    s.nextPlaybackAttemptActiveMs = s.activePlayAccumulatedMs + FAILED_FETCH_RETRY_BACKOFF_MS
                }
            }
            return
        }

        val pingParams: YouTubePlaybackPingParams?
        synchronized(lock) {
            val s = activeSession
            if (s == null || s.sessionId != sessionId) return
            s.trackingInfo = tracking
            s.nextWatchtimeThresholdActiveMs = computeNextThresholdMs(s)
            pingParams = YouTubePlaybackPingParams(
                cpn = s.cpn,
                currentTimeMs = s.lastKnownPositionMs,
                realTimeMs = (nowMs() - s.startedWallMs).coerceAtLeast(0L),
                isPlaying = s.isPlaying
            )
        }

        if (pingParams == null) return
        if (!isAllowedSafely()) {
            synchronized(lock) {
                resetSessionOnDisabledLocked(sessionId)
            }
            return
        }

        val pingSucceeded = if (!tracking.videostatsPlaybackUrl.isNullOrBlank()) {
            runSuspendSafely { sendPlaybackPing(tracking, pingParams).getOrDefault(false) }.getOrDefault(false)
        } else {
            // Still allow watchtime pings if only videostatsWatchtimeUrl was returned.
            !tracking.videostatsWatchtimeUrl.isNullOrBlank()
        }

        var immediatePauseFlush: PendingWatchtimeDispatch? = null
        synchronized(lock) {
            val s = activeSession
            if (s != null && s.sessionId == sessionId) {
                s.fetchingTracking = false
                if (pingSucceeded) {
                    s.playbackPingSent = true
                    if (!s.isPlaying) {
                        immediatePauseFlush = buildWatchtimeDispatchLocked(
                            session = s,
                            endPositionMs = s.lastKnownPositionMs,
                            cmtPositionMs = s.lastKnownPositionMs,
                            isPlaying = false,
                            isFinal = false
                        )
                        if (immediatePauseFlush != null) {
                            s.segmentStartMs = s.lastKnownPositionMs
                        }
                    }
                } else {
                    s.nextPlaybackAttemptActiveMs = s.activePlayAccumulatedMs + FAILED_FETCH_RETRY_BACKOFF_MS
                }
            }
        }
        immediatePauseFlush?.let { sendWatchtimeIfAllowed(it) }
    }

    private fun resetSessionOnDisabledLocked(sessionId: Long) {
        val s = activeSession ?: return
        if (s.sessionId != sessionId) return
        s.fetchingTracking = false
        s.playbackPingSent = false
        s.trackingInfo = null
        s.flushIndex = 0
        s.nextPlaybackAttemptActiveMs = s.activePlayAccumulatedMs + DISABLED_RECHECK_BACKOFF_MS
    }

    private suspend fun isAllowedSafely(): Boolean =
        runSuspendSafely { isReportingAllowed() }.getOrDefault(false)

    private suspend fun <T> runSuspendSafely(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (ce: CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    private fun computeNextThresholdMs(session: ActiveSession): Long {
        val tracking = session.trackingInfo
        val scheduled = tracking?.scheduledFlushWalltimeSeconds
            ?.takeIf { it.isNotEmpty() }
            ?: YouTubePlaybackTrackingInfo.DEFAULT_SCHEDULED_FLUSH_SECONDS
        val defaultIntervalMs = ((tracking?.defaultFlushIntervalSeconds
            ?: YouTubePlaybackTrackingInfo.DEFAULT_FLUSH_INTERVAL_SECONDS).coerceIn(15, 120)) * 1000L

        return if (session.flushIndex < scheduled.size) {
            val nextMs = scheduled[session.flushIndex] * 1000L
            session.flushIndex++
            maxOf(nextMs, session.activePlayAccumulatedMs + 1_000L)
        } else {
            session.flushIndex++
            session.activePlayAccumulatedMs + defaultIntervalMs
        }
    }

    private fun dispatchWatchtimeAsync(dispatch: PendingWatchtimeDispatch) {
        scope.launch(ioDispatcher) {
            sendWatchtimeIfAllowed(dispatch)
        }
    }

    private suspend fun sendWatchtimeIfAllowed(dispatch: PendingWatchtimeDispatch) {
        if (!isAllowedSafely()) {
            synchronized(lock) {
                resetSessionOnDisabledLocked(dispatch.sessionId)
            }
            return
        }
        runSuspendSafely {
            sendWatchtimePing(dispatch.tracking, dispatch.params)
        }
    }

    companion object {
        const val DEFAULT_INITIAL_PLAYBACK_DELAY_MS: Long = 3_000L
        const val DEFAULT_HEARTBEAT_TICK_MS: Long = 1_000L
        private const val MIN_NON_FINAL_SEGMENT_MS: Long = 500L
        private const val FAILED_FETCH_RETRY_BACKOFF_MS: Long = 15_000L
        private const val DISABLED_RECHECK_BACKOFF_MS: Long = 10_000L
    }
}
