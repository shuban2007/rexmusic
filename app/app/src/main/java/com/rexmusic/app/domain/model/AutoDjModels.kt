package com.rexmusic.app.domain.model

enum class DeckId {
    A,
    B
}

enum class TransitionPhase {
    IDLE,
    PRELOADING,
    CROSSFADING,
    COMPLETED,
    HARD_CUT_FALLBACK
}

enum class DjTransitionStyle(val label: String, val shortLabel: String, val subtitle: String) {
    AUTO(
        "Smart Auto",
        "Auto",
        "AI picks the best club transition from BPM, energy, vibe tags & AI stems"
    ),
    BASS_SWAP_BLEND(
        "Bass Swap Blend",
        "Bass Swap",
        "Beatmatched blend that kills incoming bass then swaps kicks on the beat"
    ),
    FILTER_SWEEP_DROP(
        "Filter Sweep Drop",
        "Filter Drop",
        "Sweeps high-pass tension out of Deck A into a fresh low-end drop"
    ),
    ECHO_OUT_SLAM(
        "Echo Out Drop",
        "Echo Out",
        "Tempo-synced stereo dub echo tail for big BPM jumps or vocal hooks"
    ),
    PHRASE_SMOOTH_MIX(
        "Smooth Phrase",
        "Smooth",
        "Long warm blend with gentle mid-dip ideal for Chill, R&B & vocals"
    ),
    STEM_VOCAL_MASHUP(
        "AI Vocal Mashup",
        "Stem Mash",
        "Separates outgoing vocals with the GitHub AI pack to ride over next beat"
    )
}

data class AutoDjSettings(
    val automixEnabled: Boolean = true,
    val autoDjEnabled: Boolean = false,
    val crossfadeEnabled: Boolean = true,
    val crossfadeDurationSec: Float = 8.0f,
    val maxCrossfadeDurationSec: Float = 18.0f,
    val beatMatchingEnabled: Boolean = true,
    val energyMatchingEnabled: Boolean = true,
    val harmonicMatchingEnabled: Boolean = true,
    val bassSwapEnabled: Boolean = true,
    val autoSkipSilenceEnabled: Boolean = false,
    val transitionStyle: DjTransitionStyle = DjTransitionStyle.AUTO,
    val filterSweepEnabled: Boolean = true,
    val echoOutEnabled: Boolean = true,
    val tempoSyncEnabled: Boolean = true,
    val aiStemMashupEnabled: Boolean = true
)

data class DeckSnapshot(
    val deckId: DeckId,
    val track: Track? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val gain: Float = 1f,
    val bpm: Float? = null,
    val energy: Float? = null,
    val musicalKey: String? = null,
    val isPlaying: Boolean = false,
    val lowKilled: Boolean = false,
    val vibeTags: List<String> = emptyList()
)

data class AutoDjLiveState(
    val phase: TransitionPhase = TransitionPhase.IDLE,
    val activeDeck: DeckId = DeckId.A,
    val primaryDeck: DeckSnapshot = DeckSnapshot(DeckId.A),
    val secondaryDeck: DeckSnapshot = DeckSnapshot(DeckId.B),
    val transitionProgress: Float = 0f,
    val compatibilityScore: Float? = null,
    val nextRecommendedTrack: Track? = null,
    val reason: String = "Standby",
    val activeStyle: DjTransitionStyle = DjTransitionStyle.BASS_SWAP_BLEND,
    val filterSweepAmount: Float = 0f,
    val echoWetAmount: Float = 0f,
    val tempoSyncRatio: Float = 1f,
    val aiStemPackInstalled: Boolean = false,
    val stemMashupActive: Boolean = false,
    val isOnlineMode: Boolean = false
)

enum class RepeatMode {
    OFF,
    ALL,
    ONE
}

enum class TrackSortOrder(val label: String) {
    TITLE_ASC("Title (A-Z)"),
    ARTIST_ASC("Artist (A-Z)"),
    ALBUM_ASC("Album (A-Z)"),
    DATE_ADDED_DESC("Recently Added"),
    DURATION_DESC("Duration"),
    MOST_PLAYED("Most Played")
}

enum class GenreTrackSortMode(val label: String) {
    SELECTED_ORDER("Genre Order"),
    INTERLEAVE("Mix Genres"),
    RECENTS("Recents"),
    TITLE_ASC("Title A-Z"),
    ARTIST_ASC("Artist A-Z")
}

enum class LibraryScanMode(val label: String) {
    SELECTED_FOLDERS_ONLY("Selected Folders Only"),
    SELECTED_AND_MEDIASTORE("Selected Folders + Device Audio")
}

enum class RexAppThemeStyle(val label: String, val subtitle: String) {
    VINYL_STUDIO("Vinyl Turntable", "Tactile studio turntable with Light, Dark & AMOLED modes"),
    MATERIAL_3("Material 3", "Minimal Google Pixel Player-inspired native Android UI"),
    LIQUID_GLASS("Liquid Glass", "Kyant0 AndroidLiquidGlass optical refraction & wave visualizers")
}

enum class RexThemeColorMode(val label: String, val subtitle: String) {
    SYSTEM("Auto (System)", "Matches your Android system Light / Dark mode"),
    LIGHT("Light", "Clean bright studio palette"),
    DARK("Dark", "Deep charcoal or AMOLED pure black palette")
}

enum class LiquidGlassQuality(val label: String, val description: String) {
    FULL_REFRACTION("Quality", "Full Kyant0 optical refraction, lens dispersion, blur & touch highlight"),
    FROSTED("Performance", "Legacy alias mapped cleanly to Performance mode"),
    PERFORMANCE("Performance", "Tuned-down lightweight glass for older devices & smooth 60fps");

    companion object {
        val selectableEntries: List<LiquidGlassQuality> = listOf(FULL_REFRACTION, PERFORMANCE)
    }
}

enum class AlbumVisualizerStyle(val label: String, val description: String) {
    OFF("Static Cover", "Clean album artwork without beat waves"),
    RADIAL_BARS("Radial Pulse Bars", "Silky 60–120fps mirrored equalizer rays around circular art"),
    LAYERED_WAVES("Layered Wave Halo", "3 fluid Catmull-Rom filled wave halos orbiting circular art"),
    WAVE_STROKE("Neon Wave Stroke", "Multi-ribbon Catmull-Rom neon waveform rings dancing to bass"),
    // Legacy aliases retained so existing DataStore values deserialize safely without crashing
    PULSE_AURA("Radial Pulse Bars", "Migrated to Radial Pulse Bars"),
    ORBITAL_SPECTRUM("Radial Pulse Bars", "Migrated to Radial Pulse Bars"),
    WAVEFORM_HALO("Layered Wave Halo", "Migrated to Layered Wave Halo");

    fun canonical(): AlbumVisualizerStyle = when (this) {
        PULSE_AURA, ORBITAL_SPECTRUM -> RADIAL_BARS
        WAVEFORM_HALO -> LAYERED_WAVES
        else -> this
    }

    companion object {
        val selectableEntries: List<AlbumVisualizerStyle> = listOf(OFF, RADIAL_BARS, LAYERED_WAVES, WAVE_STROKE)
    }
}

data class VisualizerFrame(
    val bassEnergy: Float = 0f,
    val midEnergy: Float = 0f,
    val highEnergy: Float = 0f,
    val overallEnergy: Float = 0f,
    val bands: List<Float> = List(16) { 0f }
)

data class LibraryScanProgress(
    val isScanning: Boolean = false,
    val currentFolderName: String = "",
    val scannedFiles: Int = 0,
    val indexedTracks: Int = 0,
    val addedTracks: Int = 0,
    val removedTracks: Int = 0,
    val lastError: String? = null
)

enum class OnlineStreamQuality(
    val label: String,
    val subtitle: String,
    val badgeNote: String? = null
) {
    LOW(
        label = "Low - 66 kbps",
        subtitle = "Minimal data ~48–66 kbps Opus / AAC stream"
    ),
    MEDIUM(
        label = "Medium - 129 kbps",
        subtitle = "Balanced ~129–160 kbps AAC / Opus with fast Low fallback"
    ),
    HIGH_OPUS(
        label = "High Opus - 256 kbps (YT Premium)",
        subtitle = "256 kbps Opus (YT Premium) • Auto-falls back to Medium / Low if unavailable",
        badgeNote = "YT Premium"
    ),
    HIGH_AAC(
        label = "High AAC - 256 kbps (YT Premium)",
        subtitle = "256 kbps AAC (YT Premium) • Auto-falls back to Medium / Low if unavailable",
        badgeNote = "YT Premium"
    );

    fun nextFallbackQuality(): OnlineStreamQuality? = when (this) {
        HIGH_AAC -> MEDIUM
        HIGH_OPUS -> MEDIUM
        MEDIUM -> LOW
        LOW -> null
    }

    val isHighTier: Boolean
        get() = this == HIGH_OPUS || this == HIGH_AAC

    companion object {
        fun fromPreferenceName(raw: String?): OnlineStreamQuality = when (raw?.trim()?.uppercase()) {
            "LOW", "LOW_DATA" -> LOW
            "MEDIUM" -> MEDIUM
            "HIGH_OPUS" -> HIGH_OPUS
            "HIGH_AAC", null, "" -> HIGH_AAC
            else -> entries.firstOrNull { it.name == raw.trim().uppercase() } ?: HIGH_AAC
        }
    }
}

enum class PlaybackOriginType(val shortLabel: String, val playerBannerLabel: String) {
    DOWNLOADS("Downloaded", "Playing from Downloads"),
    DEVICE_FOLDER("Saved Folder", "Playing from Saved Folder"),
    ONLINE_STREAM("Online", "Streaming Online")
}

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList(),
    val currentIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val activeEngineLabel: String = "Dual-Deck PCM",
    val playbackOrigin: PlaybackOriginType = PlaybackOriginType.DEVICE_FOLDER,
    val streamSourceLabel: String = "",
    val errorMessage: String? = null
)
