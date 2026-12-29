package com.rexmusic.app.domain.model

enum class LyricsSource {
    YOUTUBE_MUSIC,
    SPOTIFY_MATCHED,
    SIDECAR_LRC,
    EMBEDDED_TAG,
    LRCLIB,
    LOCAL_CACHE,
    NONE
}

enum class LyricsProviderPreference(val label: String, val subtitle: String) {
    /** Legacy alias migrated to [LRCLIB] on read. */
    AUTO("LRCLIB (Open Source)", "Community synced word & line lyrics"),
    /** Legacy alias migrated to [SESSION_PROVIDER] on read. */
    YOUTUBE_MUSIC("Session Provider", "Uses the active online session's lyrics"),
    /** Active-session lyrics provider: Spotify Lyrics in Spotify mode, YouTube Music in YT mode. */
    SESSION_PROVIDER("Session Provider", "Uses Spotify Lyrics in Spotify mode or YouTube Music in YT mode"),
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
