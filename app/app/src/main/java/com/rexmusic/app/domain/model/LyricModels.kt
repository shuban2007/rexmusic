package com.rexmusic.app.domain.model

enum class LyricsSource {
    YOUTUBE_MUSIC,
    SIDECAR_LRC,
    EMBEDDED_TAG,
    LRCLIB,
    LOCAL_CACHE,
    NONE
}

enum class LyricsProviderPreference(val label: String, val subtitle: String) {
    AUTO("Auto (Smart)", "YouTube Music first when signed in, with LRCLIB fallback"),
    YOUTUBE_MUSIC("YouTube Music", "Official YT Music lyrics with LRCLIB fallback"),
    LRCLIB("LRCLIB (Open Source)", "Community synced word & line lyrics")
}

data class LyricWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val isEstimated: Boolean
)

data class LyricLine(
    val index: Int,
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<LyricWord>,
    val isWordTimingEstimated: Boolean
)

data class LyricsDocument(
    val trackKey: String,
    val source: LyricsSource,
    val synced: Boolean,
    val plainLyrics: String? = null,
    val lines: List<LyricLine> = emptyList(),
    val isWordTimingEstimated: Boolean = false,
    val fetchedAtMs: Long = System.currentTimeMillis()
)
