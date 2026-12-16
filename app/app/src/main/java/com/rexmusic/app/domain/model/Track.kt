package com.rexmusic.app.domain.model

enum class TrackSource {
    LOCAL_SAF,
    MEDIA_STORE,
    DOWNLOADED,
    ONLINE_STREAM
}

data class Track(
    val id: Long = 0L,
    val contentUri: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String = "",
    val durationMs: Long = 0L,
    val trackNumber: Int = 0,
    val discNumber: Int = 1,
    val year: Int = 0,
    val genre: String = "",
    val artworkUri: String? = null,
    val mimeType: String = "audio/*",
    val fileSizeBytes: Long = 0L,
    val folderUri: String? = null,
    val folderName: String = "Music",
    val dateAddedSec: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val playCount: Int = 0,
    val lastPlayedAtMs: Long? = null,
    val isFavorite: Boolean = false,
    val bpm: Float? = null,
    val energy: Float? = null,
    val musicalKey: String? = null,
    val introEndMs: Long? = null,
    val outroStartMs: Long? = null,
    val contentHash: String = "",
    val sourceType: TrackSource = TrackSource.LOCAL_SAF,
    val youtubeVideoId: String? = null,
    val streamOriginNote: String? = null
) {
    val isOnlineStream: Boolean
        get() = sourceType == TrackSource.ONLINE_STREAM ||
            contentUri.startsWith("rexstream://yt/") ||
            contentUri.startsWith("http://") ||
            contentUri.startsWith("https://")

    val isDownloadedFile: Boolean
        get() = !isOnlineStream && (
            sourceType == TrackSource.DOWNLOADED ||
                folderUri == "rexmusic://downloads" ||
                folderName.contains("RexMusic", ignoreCase = true) ||
                folderName.contains("SpotiDown", ignoreCase = true)
            )

    val resolvedYoutubeVideoId: String?
        get() = youtubeVideoId?.takeIf { it.isNotBlank() }
            ?: if (contentUri.startsWith("rexstream://yt/")) {
                contentUri.removePrefix("rexstream://yt/").substringBefore('?').takeIf { it.isNotBlank() }
            } else {
                null
            }

    fun shortOriginBadgeLabel(): String = when {
        isOnlineStream -> streamOriginNote?.takeIf { it.isNotBlank() } ?: "Streaming Online"
        isDownloadedFile -> "Downloaded"
        else -> folderName.takeIf { it.isNotBlank() && it != "Music" } ?: "Saved Folder"
    }
}

data class MusicFolder(
    val uri: String,
    val displayName: String,
    val locationSummary: String,
    val trackCount: Int = 0,
    val lastScannedAtMs: Long = 0L,
    val hasValidPermission: Boolean = true,
    val isDefaultDownloadFolder: Boolean = false
)

data class Playlist(
    val id: Long = 0L,
    val name: String,
    val description: String = "",
    val artworkUri: String? = null,
    val spotifyPlaylistId: String? = null,
    val isSpotifySynced: Boolean = false,
    val isPinned: Boolean = false,
    val pinnedAtMs: Long = 0L,
    val trackCount: Int = 0,
    val totalDurationMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class AlbumSummary(
    val album: String,
    val artist: String,
    val year: Int,
    val artworkUri: String?,
    val trackCount: Int,
    val totalDurationMs: Long
)

data class ArtistSummary(
    val artist: String,
    val albumCount: Int,
    val trackCount: Int,
    val artworkUri: String?
)

data class GenreSummary(
    val genre: String,
    val trackCount: Int
)

data class DuplicateGroup(
    val contentHash: String,
    val tracks: List<Track>
)
