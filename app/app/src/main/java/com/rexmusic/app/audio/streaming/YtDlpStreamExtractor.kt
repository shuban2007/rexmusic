package com.rexmusic.app.audio.streaming

import com.rexmusic.app.domain.model.OnlineStreamQuality

data class YtDlpExtractionResult(
    val streams: List<AudioCandidateDescriptor>,
    val durationMs: Long = 0L,
    val title: String? = null,
    val artist: String? = null,
    val artworkUrl: String? = null
)

/**
 * Contract for extracting fresh, progressive audio-only YouTube stream URLs off the main thread
 * using yt-dlp (preferring stable Opus itag=251 / AAC itag=140 formats).
 */
interface YtDlpStreamExtractor {
    suspend fun extractAudioStreams(
        videoId: String,
        quality: OnlineStreamQuality,
        cookieHeader: String = "",
        preferFallbackClients: Boolean = false
    ): Result<YtDlpExtractionResult>

    fun updateSessionCredentials(
        cookieHeader: String,
        sapisid: String = "",
        visitorData: String = "",
        authUserIndex: String = "0"
    ) {}

    suspend fun warmUp() {}
}
