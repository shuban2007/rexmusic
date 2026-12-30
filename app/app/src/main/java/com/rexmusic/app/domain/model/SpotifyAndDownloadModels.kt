package com.rexmusic.app.domain.model

enum class MatchStatus(val label: String) {
    EXACT_LOCAL("Matched in Library"),
    FUZZY_LOCAL("Close Local Match"),
    READY_TO_DOWNLOAD("Ready to Acquire"),
    QUEUED("Queued"),
    COMPLETED("Imported"),
    FAILED("Failed"),
    MISSING("Not Found")
}

enum class SpotifyAccountTier(val rawValue: String, val displayLabel: String) {
    PREMIUM("premium", "Premium"),
    FREE("free", "Free"),
    UNKNOWN("unknown", "Connected");

    companion object {
        fun fromProduct(product: String?): SpotifyAccountTier = when (product?.trim()?.lowercase()) {
            "premium" -> PREMIUM
            "free", "open" -> FREE
            else -> UNKNOWN
        }
    }
}

data class SpotifyUserSession(
    val isConnected: Boolean = false,
    val displayName: String = "",
    val spotifyUserId: String = "",
    val email: String = "",
    val productTier: SpotifyAccountTier = SpotifyAccountTier.UNKNOWN,
    val avatarUrl: String? = null,
    val tokenIssuedAtMs: Long = 0L,
    val expiresAtMs: Long = 0L,
    val lastSyncedAtMs: Long = 0L,
    val needsReauth: Boolean = false,
    val grantedScopes: String = "",
    val requiresScopeUpgrade: Boolean = false
)

data class SpotifyPlaylist(
    val spotifyId: String,
    val name: String,
    val description: String = "",
    val ownerName: String = "",
    val ownerId: String = "",
    val isCollaborative: Boolean = false,
    val isPrivate: Boolean = false,
    val isOwnedByUser: Boolean = false,
    val isEditable: Boolean = false,
    val snapshotId: String = "",
    val isLocallyPinned: Boolean = false,
    val artworkUrl: String? = null,
    val totalTracks: Int = 0,
    val importedTracks: Int = 0,
    val selectedForImport: Boolean = false,
    val lastSyncedAtMs: Long = 0L
)

data class SpotifyTrackCandidate(
    val id: Long = 0L,
    val spotifyTrackId: String,
    val playlistSpotifyId: String,
    val positionInPlaylist: Int,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String = "",
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
    val releaseYear: Int = 0,
    val genre: String = "",
    val durationMs: Long,
    val artworkUrl: String? = null,
    val isrc: String? = null,
    val matchedLocalTrackId: Long? = null,
    val matchStatus: MatchStatus = MatchStatus.READY_TO_DOWNLOAD,
    val matchConfidence: Float = 0f,
    val matchNotes: String = "",
    val approvedForDownload: Boolean = false
)

enum class DownloadAudioQuality(val label: String, val subtitle: String) {
    HIGH("High Quality", "Best lossless FLAC / 320 kbps"),
    LOW("Low Quality", "Compressed ~128 kbps (smaller files)")
}

enum class DownloadJobStatus(val label: String) {
    QUEUED("Queued"),
    MATCHING("Matching"),
    DOWNLOADING("Downloading"),
    PROCESSING("Processing Metadata"),
    PAUSED("Paused"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

data class DownloadJob(
    val id: String,
    val spotifyTrackId: String? = null,
    val playlistSpotifyId: String? = null,
    val title: String,
    val artist: String,
    val album: String = "",
    val albumArtist: String = "",
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
    val releaseYear: Int = 0,
    val genre: String = "",
    val artworkUrl: String? = null,
    val query: String,
    val format: String = "mp3",
    val quality: DownloadAudioQuality = DownloadAudioQuality.HIGH,
    val status: DownloadJobStatus = DownloadJobStatus.QUEUED,
    val progress: Float = 0f,
    val message: String = "",
    val errorMessage: String? = null,
    val localContentUri: String? = null,
    val importedTrackId: Long? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class DownloaderServerConfig(
    val baseUrl: String = "http://10.0.2.2:8765",
    val apiToken: String = "",
    val autoImportToLibrary: Boolean = true,
    val preferredFormat: String = "flac",
    val preferredQuality: DownloadAudioQuality = DownloadAudioQuality.HIGH
)

data class DownloaderHealthStatus(
    val reachable: Boolean = false,
    val spotdlVersion: String? = null,
    val ffmpegAvailable: Boolean = false,
    val denoAvailable: Boolean = false,
    val activeJobs: Int = 0,
    val queuedJobs: Int = 0,
    val error: String? = null
)
