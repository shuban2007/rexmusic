package com.rexmusic.app.data.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "tracks",
    indices = [
        Index(value = ["contentUri"], unique = true),
        Index(value = ["contentHash"]),
        Index(value = ["folderUri"]),
        Index(value = ["artist"]),
        Index(value = ["album"]),
        Index(value = ["genre"]),
        Index(value = ["isFavorite"]),
        Index(value = ["lastPlayedAtMs"]),
        Index(value = ["playCount"]),
        Index(value = ["dateAddedSec"])
    ]
)
data class TrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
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
    val contentHash: String = ""
)

@Entity(tableName = "music_folders")
data class MusicFolderEntity(
    @PrimaryKey val uri: String,
    val displayName: String,
    val locationSummary: String,
    val trackCount: Int = 0,
    val lastScannedAtMs: Long = 0L,
    val hasValidPermission: Boolean = true,
    val isDefaultDownloadFolder: Boolean = false
)

@Entity(
    tableName = "playlists",
    indices = [
        Index(value = ["spotifyPlaylistId"], unique = true),
        Index(value = ["sourceType", "accountId"])
    ]
)
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val description: String = "",
    val artworkUri: String? = null,
    val spotifyPlaylistId: String? = null,
    val isSpotifySynced: Boolean = false,
    val sourceType: String = "LOCAL",
    val accountId: String = "",
    val snapshotId: String = "",
    val isOwnedByUser: Boolean = true,
    val isEditable: Boolean = true,
    val isPinned: Boolean = false,
    val pinnedAtMs: Long = 0L,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "playlist_tracks",
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = PlaylistEntity::class,
            parentColumns = ["id"],
            childColumns = ["playlistId"],
            onDelete = androidx.room.ForeignKey.CASCADE
        ),
        androidx.room.ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = androidx.room.ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["playlistId", "position"]),
        Index(value = ["trackId"])
    ]
)
data class PlaylistTrackEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val playlistId: Long,
    val trackId: Long,
    val position: Int,
    val addedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "play_history",
    foreignKeys = [
        androidx.room.ForeignKey(
            entity = TrackEntity::class,
            parentColumns = ["id"],
            childColumns = ["trackId"],
            onDelete = androidx.room.ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["trackId"]), Index(value = ["playedAtMs"])]
)
data class PlayHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val trackId: Long,
    val playedAtMs: Long = System.currentTimeMillis(),
    val durationListenedMs: Long = 0L,
    val completed: Boolean = false
)

@Entity(tableName = "lyrics_cache")
data class LyricsCacheEntity(
    @PrimaryKey val trackKey: String,
    val trackTitle: String,
    val artistName: String,
    val albumName: String = "",
    val durationMs: Long = 0L,
    val source: String,
    val synced: Boolean,
    val plainLyrics: String? = null,
    val rawLrc: String? = null,
    val isWordTimingEstimated: Boolean = false,
    val fetchedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "device_audio_profiles",
    indices = [
        Index(value = ["persistentDeviceKey"]),
        Index(value = ["isDefault"])
    ]
)
data class DeviceAudioProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val persistentDeviceKey: String,
    val deviceName: String,
    val deviceType: String,
    val profileName: String,
    val equalizerBands: String,
    val preamp: Float = 0f,
    val bassBoost: Float = 0f,
    val treble: Float = 0f,
    val loudness: Boolean = false,
    val limiter: Boolean = true,
    val dspSettingsJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val isDefault: Boolean = false
)

@Entity(
    tableName = "spotify_playlists",
    indices = [Index(value = ["sourceType", "accountId"])]
)
data class SpotifyPlaylistEntity(
    @PrimaryKey val spotifyId: String,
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
    val lastSyncedAtMs: Long = System.currentTimeMillis(),
    val sourceType: String = "SPOTIFY",
    val accountId: String = ""
)

@Entity(
    tableName = "spotify_track_candidates",
    indices = [
        Index(value = ["playlistSpotifyId", "positionInPlaylist"]),
        Index(value = ["spotifyTrackId"]),
        Index(value = ["sourceType", "accountId"])
    ]
)
data class SpotifyTrackCandidateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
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
    val matchStatus: String,
    val matchConfidence: Float = 0f,
    val matchNotes: String = "",
    val approvedForDownload: Boolean = false,
    val sourceType: String = "SPOTIFY",
    val accountId: String = ""
)

@Entity(tableName = "spotify_account_profiles")
data class SpotifyAccountProfileEntity(
    @PrimaryKey val accountId: String,
    val displayName: String = "",
    val email: String = "",
    val productTier: String = "unknown",
    val avatarUrl: String? = null,
    val tokenIssuedAtMs: Long = 0L,
    val lastSyncedAtMs: Long = 0L
)

@Entity(
    tableName = "download_jobs",
    indices = [Index(value = ["status"]), Index(value = ["createdAtMs"])]
)
data class DownloadJobEntity(
    @PrimaryKey val id: String,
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
    val format: String = "flac",
    val quality: String = "HIGH",
    val status: String,
    val progress: Float = 0f,
    val message: String = "",
    val errorMessage: String? = null,
    val localContentUri: String? = null,
    val importedTrackId: Long? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "artist_artwork_cache")
data class ArtistArtworkEntity(
    @PrimaryKey val artistKey: String,
    val artistName: String,
    val imageUrl: String? = null,
    val localFileUri: String? = null,
    val deezerArtistId: Long = 0L,
    val fetchedAtMs: Long = 0L
)

@Entity(
    tableName = "ytm_playlists",
    indices = [Index(value = ["sourceType", "accountId"])]
)
data class YouTubePlaylistEntity(
    @PrimaryKey val youtubePlaylistId: String,
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val totalTracks: Int = 0,
    val importedTracks: Int = 0,
    val selectedForImport: Boolean = false,
    val isLikedSongs: Boolean = false,
    val lastSyncedAtMs: Long = 0L,
    val sourceType: String = "YOUTUBE_MUSIC",
    val accountId: String = ""
)

@Entity(
    tableName = "ytm_track_candidates",
    indices = [
        Index(value = ["playlistId"]),
        Index(value = ["videoId"]),
        Index(value = ["sourceType", "accountId"])
    ]
)
data class YouTubeTrackCandidateEntity(
    @PrimaryKey val id: String,
    val videoId: String,
    val playlistId: String,
    val positionInPlaylist: Int,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val matchedLocalTrackId: Long? = null,
    val matchStatus: String,
    val matchConfidence: Float = 0f,
    val matchNotes: String? = null,
    val selectedForDownload: Boolean = false,
    val sourceType: String = "YOUTUBE_MUSIC",
    val accountId: String = ""
)
