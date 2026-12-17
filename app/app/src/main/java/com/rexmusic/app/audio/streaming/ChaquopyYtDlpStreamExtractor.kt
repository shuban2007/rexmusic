package com.rexmusic.app.audio.streaming

import android.content.Context
import android.os.Process
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser
import com.rexmusic.app.domain.model.OnlineStreamQuality
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Chaquopy-backed [YtDlpStreamExtractor] executing the bundled `yt-dlp` Python package
 * off the main thread on [Dispatchers.IO].
 *
 * Extracts direct audio-only progressive URLs (strictly filtering out video+audio & adaptive
 * manifests and preferring Opus `itag=251` and M4A AAC `itag=140`) ready for ExoPlayer's
 * `ProgressiveMediaSource`.
 */
@Singleton
class ChaquopyYtDlpStreamExtractor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val json: Json
) : YtDlpStreamExtractor {

    @Serializable
    private data class PyStreamPayload(
        val url: String = "",
        val formatName: String = "Audio",
        val mimeType: String = "audio/mp4",
        val bitrateKbps: Int = 128,
        val isProgressiveHttp: Boolean = true,
        val isOpusContainer: Boolean = false,
        val isM4aContainer: Boolean = false,
        val itag: Int? = null
    )

    @Serializable
    private data class PyExtractionResponse(
        val ok: Boolean = false,
        val error: String? = null,
        val durationMs: Long = 0L,
        val title: String? = null,
        val artist: String? = null,
        val artworkUrl: String? = null,
        val streams: List<PyStreamPayload> = emptyList()
    )

    private val pythonInitMutex = Mutex()
    private val cookieFileMutex = Mutex()

    @Volatile
    private var sessionCookieHeader: String = ""

    @Volatile
    private var runtimeAvailable: Boolean = true

    override fun updateSessionCredentials(
        cookieHeader: String,
        sapisid: String,
        visitorData: String,
        authUserIndex: String
    ) {
        sessionCookieHeader = cookieHeader.trim()
    }

    override suspend fun warmUp() {
        withContext(Dispatchers.IO) {
            runCatching { ensurePythonStarted() }
        }
    }

    override suspend fun extractAudioStreams(
        videoId: String,
        quality: OnlineStreamQuality,
        cookieHeader: String,
        preferFallbackClients: Boolean
    ): Result<YtDlpExtractionResult> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing YouTube video ID."))
        }

        runCatching {
            val prevPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }
            try {
                val py = ensurePythonStarted()
                val activeCookies = cookieHeader.trim().ifBlank { sessionCookieHeader }
                val cookiePath = prepareCookieFile(activeCookies)
                val clientsCsv = if (preferFallbackClients) {
                    "tv,web,android_vr,visionos"
                } else {
                    ""
                }

                val module = py.getModule(PYTHON_MODULE)
                val rawJson = module.callAttr(
                    PYTHON_EXTRACT_FN,
                    cleanId,
                    cookiePath,
                    clientsCsv
                ).toString()

                val parsed = json.decodeFromString<PyExtractionResponse>(rawJson)
                if (!parsed.ok) {
                    throw IllegalStateException(parsed.error ?: "yt-dlp could not extract audio for $cleanId")
                }

                val audioOnly = parsed.streams
                    .filter { s ->
                        s.url.startsWith("http") &&
                            s.mimeType.startsWith("audio/", ignoreCase = true) &&
                            s.isProgressiveHttp
                    }
                    .map { s ->
                        AudioCandidateDescriptor(
                            url = s.url,
                            formatName = s.formatName,
                            mimeType = s.mimeType,
                            bitrateKbps = s.bitrateKbps.coerceAtLeast(48),
                            isProgressiveHttp = true,
                            isOpusContainer = s.isOpusContainer,
                            isM4aContainer = s.isM4aContainer,
                            itag = s.itag
                        )
                    }

                if (audioOnly.isEmpty()) {
                    throw IllegalStateException("No audio-only progressive streams available from yt-dlp.")
                }

                val ranked = OnlineStreamResolver.rankAudioCandidates(audioOnly, quality)
                YtDlpExtractionResult(
                    streams = ranked,
                    durationMs = parsed.durationMs,
                    title = parsed.title?.takeIf { it.isNotBlank() },
                    artist = parsed.artist?.takeIf { it.isNotBlank() },
                    artworkUrl = parsed.artworkUrl?.takeIf { it.isNotBlank() }
                )
            } finally {
                if (prevPriority != null) {
                    runCatching { Process.setThreadPriority(prevPriority) }
                }
            }
        }
    }

    private suspend fun ensurePythonStarted(): Python {
        if (!runtimeAvailable) {
            throw IllegalStateException("Chaquopy Python runtime is unavailable in this environment.")
        }
        return pythonInitMutex.withLock {
            try {
                if (!Python.isStarted()) {
                    Python.start(AndroidPlatform(context))
                }
                val instance = Python.getInstance()
                // Eagerly import extractor module once inside lock so concurrent stream calls stay safe
                instance.getModule(PYTHON_MODULE)
                instance
            } catch (t: Throwable) {
                if (t is UnsatisfiedLinkError || t is NoClassDefFoundError) {
                    runtimeAvailable = false
                }
                throw t
            }
        }
    }

    private suspend fun prepareCookieFile(cookieHeader: String): String {
        return cookieFileMutex.withLock {
            val cookieFile = File(context.cacheDir, COOKIE_FILE_NAME)
            if (cookieHeader.isBlank()) {
                runCatching { if (cookieFile.exists()) cookieFile.delete() }
                return@withLock ""
            }
            val parsedMap = YouTubeMusicInnerTubeParser.parseCookieInput(cookieHeader)
            if (parsedMap.isEmpty()) {
                return@withLock ""
            }
            val expires = (System.currentTimeMillis() / 1000L) + 30L * 24L * 3600L
            val netscapeContent = buildString {
                appendLine("# Netscape HTTP Cookie File")
                for ((k, v) in parsedMap) {
                    val cleanKey = k.trim()
                    val cleanVal = v.trim()
                    if (cleanKey.isBlank() || cleanVal.isBlank()) continue
                    val secure = if (cleanKey.startsWith("__Secure-") || cleanKey.startsWith("__Host-")) "TRUE" else "FALSE"
                    appendLine(".youtube.com\tTRUE\t/\t$secure\t$expires\t$cleanKey\t$cleanVal")
                    appendLine(".music.youtube.com\tTRUE\t/\t$secure\t$expires\t$cleanKey\t$cleanVal")
                }
            }
            runCatching {
                cookieFile.writeText(netscapeContent)
                cookieFile.absolutePath
            }.getOrDefault("")
        }
    }

    companion object {
        private const val PYTHON_MODULE = "rex_ytdlp_extractor"
        private const val PYTHON_EXTRACT_FN = "extract_audio_streams"
        private const val COOKIE_FILE_NAME = "rex_chaquopy_yt_cookies.txt"
    }
}
