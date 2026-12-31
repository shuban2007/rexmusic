package com.rexmusic.app.core.error

import kotlinx.serialization.SerializationException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Strict allowlist of user-facing notices.
 * Any recoverable background failure (HTTP 429, transient 5xx, DNS hiccups, stale syncs)
 * MUST resolve to [SILENT] so the UI stays calm and never surfaces technical jargon.
 */
enum class RexNoticeCategory {
    /** 6-month renewal window reached or Spotify revoked refresh grant. */
    SPOTIFY_RELOGIN,

    /** Invalid, unsupported, private, or region-restricted pasted link. */
    INVALID_LINK,

    /** Device storage check failed before downloading tracks/playlists/albums. */
    INSUFFICIENT_STORAGE,

    /** Unrecoverable playback or download failure with a "Tap to retry" affordance. */
    UNRECOVERABLE_FAILURE,

    /** Recoverable background issue — handled silently with cached state / backoff retry. */
    SILENT
}

data class RexUserNotice(
    val category: RexNoticeCategory,
    val title: String,
    val message: String,
    val actionLabel: String? = null
) {
    val shouldShowToUser: Boolean
        get() = category != RexNoticeCategory.SILENT
}

/**
 * Centralized translation layer ensuring zero raw HTTP status codes, JSON/parser exceptions,
 * token timers, rate-limit counters, API keys, or stack traces ever leak into the user interface.
 */
object RexErrorTranslator {

    const val SPOTIFY_RELOGIN_TITLE = "Reconnect Spotify"
    const val SPOTIFY_RELOGIN_MESSAGE =
        "Your Spotify connection needs a quick refresh — tap to sign in again"
    const val SPOTIFY_SETUP_INFO_MESSAGE =
        "For your security, you’ll just need to sign in to Spotify again every 6 months to keep your library synced."

    fun spotifyReloginNotice(): RexUserNotice = RexUserNotice(
        category = RexNoticeCategory.SPOTIFY_RELOGIN,
        title = SPOTIFY_RELOGIN_TITLE,
        message = SPOTIFY_RELOGIN_MESSAGE,
        actionLabel = "Sign in again"
    )

    fun translateSpotifyAuthError(
        httpCode: Int? = null,
        oauthError: String? = null,
        throwable: Throwable? = null,
        missingClientConfig: Boolean = false
    ): RexUserNotice {
        if (missingClientConfig) {
            return RexUserNotice(
                category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                title = "Client ID required",
                message = "Paste your free Spotify Client ID first to sign in. Follow the 3-step guide inside Settings → Spotify Account or at rexmusic.antideploy.app/spotify-guide.",
                actionLabel = "Setup Guide"
            )
        }
        val oauthNorm = oauthError?.trim()?.lowercase().orEmpty()
        if (oauthNorm == "access_denied") {
            return RexUserNotice(
                category = RexNoticeCategory.SILENT,
                title = "",
                message = ""
            )
        }
        if (oauthNorm == "invalid_grant" || httpCode == 401) {
            return spotifyReloginNotice()
        }
        if (httpCode == 429 || (httpCode != null && httpCode in 500..599) || isTransientNetwork(throwable)) {
            return RexUserNotice(RexNoticeCategory.SILENT, "", "")
        }
        if (httpCode == 403) {
            return RexUserNotice(
                category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                title = "Account not enabled yet",
                message = "Add your Spotify account email under User Management in your Spotify Developer app, then try again.",
                actionLabel = "Tap to retry"
            )
        }
        return RexUserNotice(
            category = RexNoticeCategory.SPOTIFY_RELOGIN,
            title = SPOTIFY_RELOGIN_TITLE,
            message = "Couldn’t finish signing in to Spotify — tap to try again",
            actionLabel = "Tap to retry"
        )
    }

    /**
     * Dedicated translator for authenticated Spotify Web API sync/probe calls.
     * Never falsely tells an already-signed-in user that "sign-in failed" for HTTP 400/403/404,
     * schema mismatches, rate limits, or transient outages.
     */
    fun translateSpotifySyncError(
        endpointLabel: String,
        httpCode: Int? = null,
        spotifyErrorMessage: String? = null,
        throwable: Throwable? = null
    ): RexUserNotice {
        val rawDetail = spotifyErrorMessage?.trim().orEmpty()
        val lowerDetail = rawDetail.lowercase()
        val safeDetail = rawDetail
            .replace(Regex("[\\r\\n]+"), " ")
            .take(140)
            .takeIf { it.isNotBlank() && !it.startsWith("<") && "bearer " !in lowerDetail }

        return when {
            httpCode == 401 -> RexUserNotice(
                category = RexNoticeCategory.SPOTIFY_RELOGIN,
                title = SPOTIFY_RELOGIN_TITLE,
                message = "Spotify session expired while loading $endpointLabel — tap Sign in again.",
                actionLabel = "Sign in again"
            )
            httpCode == 403 -> {
                val msg = when {
                    "premium" in lowerDetail ->
                        "Spotify requires the Developer Dashboard app owner to have Spotify Premium (Feb 2026 rule)."
                    "registered" in lowerDetail || "dashboard" in lowerDetail || "not allow" in lowerDetail || "user may not" in lowerDetail ->
                        "Add your Spotify account email under User Management in your Spotify Developer app, then retry."
                    "scope" in lowerDetail || "permission" in lowerDetail ->
                        "Spotify permissions need a refresh — tap Sign in again to approve full library access."
                    safeDetail != null ->
                        "Spotify blocked $endpointLabel: $safeDetail"
                    else ->
                        "Spotify denied access to $endpointLabel. Check your account email under User Management in the Spotify Developer Dashboard."
                }
                RexUserNotice(
                    category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                    title = "Spotify access blocked",
                    message = msg,
                    actionLabel = "Fix & Retry"
                )
            }
            httpCode == 429 -> spotifyCooldownNotice(
                com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.activeCooldownSeconds()
            )
            httpCode != null && httpCode in 500..599 -> RexUserNotice(
                category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                title = "Spotify unavailable",
                message = "Spotify servers had a temporary issue while loading $endpointLabel (HTTP $httpCode). Your saved library is safe.",
                actionLabel = "Retry"
            )
            httpCode != null && httpCode in 400..499 -> RexUserNotice(
                category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                title = "Sync request rejected",
                message = if (safeDetail != null) {
                    "Spotify couldn’t return $endpointLabel (HTTP $httpCode): $safeDetail"
                } else {
                    "Spotify couldn’t return $endpointLabel (HTTP $httpCode). Tap Verify & Sync to diagnose."
                },
                actionLabel = "Verify & Sync"
            )
            throwable is SerializationException -> RexUserNotice(
                category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                title = "Unexpected Spotify response",
                message = "Spotify sent an unexpected format for $endpointLabel. Tap Verify & Sync to retry cleanly.",
                actionLabel = "Verify & Sync"
            )
            isTransientNetwork(throwable) -> RexUserNotice(
                category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                title = "Connection issue",
                message = "Couldn’t reach Spotify while loading $endpointLabel. Check Wi-Fi or mobile data and tap Retry.",
                actionLabel = "Retry"
            )
            else -> RexUserNotice(
                category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
                title = "Sync issue",
                message = if (safeDetail != null) {
                    "Couldn’t sync $endpointLabel: $safeDetail"
                } else {
                    "Couldn’t sync $endpointLabel right now. Tap Verify & Sync to check your connection."
                },
                actionLabel = "Verify & Sync"
            )
        }
    }

    fun translateLinkValidationError(
        platformLabel: String = "music",
        httpCode: Int? = null,
        throwable: Throwable? = null,
        rawHint: String? = null
    ): RexUserNotice {
        val hint = rawHint.orEmpty().lowercase()
        val msg = when {
            isTransientNetwork(throwable) && httpCode == null ->
                "We couldn’t reach that link right now. Check your connection and tap to try again."
            "private" in hint || "login" in hint || "sign in" in hint || httpCode == 401 || httpCode == 403 ->
                "This $platformLabel link looks private. Make it public or sign in to that account first."
            "region" in hint || "country" in hint || "not available" in hint || "geo" in hint ->
                "This $platformLabel link isn’t available in your region."
            "not found" in hint || httpCode == 404 ->
                "We couldn’t find anything at that $platformLabel link. Double-check the link and try again."
            "empty" in hint || "no track" in hint || "no playable" in hint ->
                "No downloadable songs were found in that $platformLabel link."
            "unsupported" in hint || "valid" in hint || throwable is IllegalArgumentException ->
                "That link isn’t supported. Paste a Spotify, YouTube Music, or YouTube song, album, or playlist link."
            httpCode == 429 || (httpCode != null && httpCode in 500..599) ->
                "That $platformLabel page is busy right now. Please try again in a moment."
            throwable is SerializationException ->
                "We couldn’t read that $platformLabel link. Please double-check it and try again."
            else ->
                "We couldn’t open that $platformLabel link. Make sure it’s public and valid, then try again."
        }
        return RexUserNotice(
            category = RexNoticeCategory.INVALID_LINK,
            title = "Couldn’t load link",
            message = msg,
            actionLabel = "Try again"
        )
    }

    fun translateInsufficientStorage(requiredMb: Long, availableMb: Long): RexUserNotice {
        val need = requiredMb.coerceAtLeast(1L)
        val avail = availableMb.coerceAtLeast(0L)
        return RexUserNotice(
            category = RexNoticeCategory.INSUFFICIENT_STORAGE,
            title = "Not enough storage space",
            message = "You need about $need MB free to save this download, and only $avail MB is available. Free up a little space and try again.",
            actionLabel = "Retry"
        )
    }

    fun translateDownloadFailure(
        trackTitle: String,
        throwable: Throwable? = null,
        rawMessage: String? = null
    ): RexUserNotice {
        val lower = (rawMessage ?: throwable?.message).orEmpty().lowercase()
        val label = trackTitle.trim().ifBlank { "this song" }
        val message = when {
            "space" in lower || "enospc" in lower || "storage" in lower ->
                "Not enough storage space to finish saving \"$label\". Free up a little space and tap to retry."
            "not a bot" in lower || "sign in to confirm" in lower || "verification" in lower ->
                "Couldn’t download \"$label\" on this network right now. Switch networks or tap to retry."
            "private" in lower || "unavailable" in lower || "removed" in lower ->
                "\"$label\" isn’t available to download right now."
            isTransientNetwork(throwable) || "timeout" in lower || "connect" in lower || "host" in lower ->
                "Connection dropped while downloading \"$label\". Tap to retry."
            else ->
                "Couldn’t download \"$label\". Tap to retry."
        }
        return RexUserNotice(
            category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
            title = "Download paused",
            message = message,
            actionLabel = "Tap to retry"
        )
    }

    fun translatePlaybackFailure(
        trackTitle: String,
        throwable: Throwable? = null,
        rawMessage: String? = null
    ): RexUserNotice {
        val lower = (rawMessage ?: throwable?.message).orEmpty().lowercase()
        val label = trackTitle.trim().ifBlank { "this track" }
        val message = when {
            "not a bot" in lower || "sign in to confirm" in lower ->
                "Couldn’t start \"$label\" on this network. Switch networks or tap to retry."
            "no match" in lower || "unavailable" in lower || "removed" in lower || "404" in lower ->
                "\"$label\" isn’t available to stream right now. Tap to retry."
            "folder" in lower || "permission" in lower || "no such file" in lower || "enoent" in lower ->
                "The local file for \"$label\" moved or isn’t readable. Re-check your Music Folders."
            isTransientNetwork(throwable) || "timeout" in lower || "offline" in lower ->
                "Lost connection while loading \"$label\". Tap to retry."
            else ->
                "Couldn’t play \"$label\". Tap to retry."
        }
        return RexUserNotice(
            category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
            title = "Playback issue",
            message = message,
            actionLabel = "Tap to retry"
        )
    }

    fun isTransientNetwork(throwable: Throwable?): Boolean {
        if (throwable == null) return false
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur is UnknownHostException ||
                cur is SocketTimeoutException ||
                cur is ConnectException ||
                cur is SSLException ||
                cur is IOException
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        val msg = throwable.message.orEmpty().lowercase()
        return "timed out" in msg || "unable to resolve host" in msg || "connection reset" in msg ||
            "network is unreachable" in msg || "software caused connection abort" in msg
    }

    fun spotifyCooldownNotice(waitSec: Int): RexUserNotice {
        val waitText = if (waitSec > 0) {
            " Resumes in ~${com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.formatDuration(waitSec)}."
        } else {
            " Resumes shortly."
        }
        return RexUserNotice(
            category = RexNoticeCategory.UNRECOVERABLE_FAILURE,
            title = "Spotify sync temporarily paused",
            message = "Spotify sync is temporarily unavailable because of Spotify's rate limit (not RexMusic).$waitText You can keep using RexMusic normally — search uses Deezer, and your likes & playlist edits are cached locally to sync in small batches in the background once the limit lifts.",
            actionLabel = "Keep Using Spotify"
        )
    }

    fun isInvalidGrantBody(bodyText: String?): Boolean {
        val lower = bodyText.orEmpty().lowercase()
        return "invalid_grant" in lower || "refresh token revoked" in lower || "token revoked" in lower
    }
}
