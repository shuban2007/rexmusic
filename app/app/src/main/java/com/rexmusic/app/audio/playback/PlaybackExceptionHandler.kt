package com.rexmusic.app.audio.playback

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import com.rexmusic.app.audio.streaming.OnlineStreamResolver
import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException

/**
 * Wraps ExoPlayer prepare/play operations and classifies streaming exceptions cleanly so
 * expired signed URLs (HTTP 403/410) and transient socket/SSL/IO errors trigger seamless
 * dynamic stream URL refreshes instead of immediately failing playback or crashing.
 */
@OptIn(UnstableApi::class)
object PlaybackExceptionHandler {

    sealed interface RecoveryDecision {
        data class RefreshStreamUrl(
            val clientTagToExclude: String?,
            val reason: String,
            val forceLowerQuality: Boolean = false
        ) : RecoveryDecision

        data class FatalError(val message: String) : RecoveryDecision
    }

    fun classifyFailure(
        error: Throwable,
        httpCode: Int?,
        activeUrl: String?,
        refreshAttemptsUsed: Int,
        maxRefreshAttempts: Int,
        excludeActiveClientOnStall: Boolean = false
    ): RecoveryDecision {
        val activeClient = activeUrl?.let { OnlineStreamResolver.clientTagFromUrl(it) }
            ?.takeIf { it.isNotBlank() }

        val isSoftHttpExpiry = httpCode == 403 || httpCode == 410 || httpCode == 416
        val isTimeoutOrSslOrIo = hasCause<SocketTimeoutException>(error) ||
            hasCause<SSLException>(error) ||
            hasCause<IOException>(error) ||
            (error is PlaybackException && error.errorCode in RECOVERABLE_MEDIA3_CODES)

        if (refreshAttemptsUsed < maxRefreshAttempts && (isSoftHttpExpiry || isTimeoutOrSslOrIo || excludeActiveClientOnStall)) {
            val friendlyReason = when {
                httpCode == 403 || httpCode == 410 -> "Stream token expired (HTTP $httpCode); refreshing URL"
                hasCause<SocketTimeoutException>(error) -> "Connection timed out; refreshing audio stream"
                hasCause<SSLException>(error) -> "TLS handshake interrupted; refreshing audio stream"
                excludeActiveClientOnStall -> "Stream stalled mid-track; switching to alternate edge"
                else -> error.localizedMessage ?: "Audio stream interrupted; refreshing URL"
            }
            return RecoveryDecision.RefreshStreamUrl(
                clientTagToExclude = if (isSoftHttpExpiry || excludeActiveClientOnStall) activeClient else null,
                reason = friendlyReason,
                forceLowerQuality = refreshAttemptsUsed > 0
            )
        }

        val finalMessage = when {
            httpCode == 403 -> "Stream access expired or restricted on this network (HTTP 403)."
            httpCode == 410 -> "Stream URL expired on server (HTTP 410)."
            hasCause<SocketTimeoutException>(error) -> "Timed out connecting to audio stream."
            hasCause<SSLException>(error) -> "Secure TLS connection failed while streaming."
            else -> error.localizedMessage ?: "Audio stream failed."
        }
        return RecoveryDecision.FatalError(finalMessage)
    }

    fun findHttpResponseCode(error: Throwable): Int? {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 10) {
            if (cur is HttpDataSource.InvalidResponseCodeException) {
                return cur.responseCode
            }
            cur = cur.cause
            depth++
        }
        return null
    }

    fun isHttp403Or410(error: Throwable?): Boolean {
        val code = error?.let(::findHttpResponseCode) ?: return false
        return code == 403 || code == 410 || code == 416
    }

    inline fun safeExecutePlayerOp(
        onRecoverableException: (Throwable) -> Unit,
        block: () -> Unit
    ) {
        try {
            block()
        } catch (t: Throwable) {
            if (t is SocketTimeoutException || t is SSLException || t is IOException || t is IllegalStateException) {
                onRecoverableException(t)
            } else {
                onRecoverableException(t)
            }
        }
    }

    private inline fun <reified T : Throwable> hasCause(root: Throwable): Boolean {
        var cur: Throwable? = root
        var depth = 0
        while (cur != null && depth < 10) {
            if (cur is T) return true
            cur = cur.cause
            depth++
        }
        return false
    }

    private val RECOVERABLE_MEDIA3_CODES = setOf(
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_TIMEOUT
    )
}
