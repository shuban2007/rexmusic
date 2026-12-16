package com.rexmusic.app.domain.model

import java.util.UUID

data class YouTubeMusicAccountSession(
    val isConnected: Boolean = false,
    val isVerified: Boolean = true,
    val needsReauth: Boolean = false,
    val displayName: String = "",
    val handleOrEmail: String = "",
    val avatarUrl: String? = null,
    val authUserIndex: String = "0",
    val pageId: String = "",
    val lastSyncedAtMs: Long = 0L
)

data class YouTubeMusicCredentials(
    val cookieHeader: String = "",
    val sapisid: String = "",
    val visitorData: String = "",
    val clientVersion: String = "",
    val dataSyncId: String = "",
    val pageId: String = "",
    val authUserIndex: String = "0"
)

data class PendingYouTubeAuthState(
    val active: Boolean = false,
    val sourceScreen: String = SOURCE_DOWNLOADS,
    val lastUrl: String = "",
    val clearCookies: Boolean = false,
    val updatedAtMs: Long = 0L
) {
    companion object {
        const val SOURCE_DOWNLOADS = "downloads_ytm"
        const val SOURCE_SETTINGS = "settings_ytm"
    }
}

data class YouTubePlaylist(
    val youtubePlaylistId: String,
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val totalTracks: Int = 0,
    val importedTracks: Int = 0,
    val selectedForImport: Boolean = false,
    val isLikedSongs: Boolean = false,
    val lastSyncedAtMs: Long = 0L
)

data class YouTubeTrackCandidate(
    val id: String = UUID.randomUUID().toString(),
    val videoId: String,
    val playlistId: String,
    val positionInPlaylist: Int,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val matchedLocalTrackId: Long? = null,
    val matchStatus: MatchStatus = MatchStatus.READY_TO_DOWNLOAD,
    val matchConfidence: Float = 0f,
    val matchNotes: String? = null,
    val selectedForDownload: Boolean = false
)

data class YouTubeImportProgress(
    val isSyncing: Boolean = false,
    val statusText: String = "",
    val completedPlaylists: Int = 0,
    val totalPlaylists: Int = 0,
    val totalTracksFetched: Int = 0,
    val matchedLocalCount: Int = 0,
    val readyToDownloadCount: Int = 0,
    val failedCount: Int = 0,
    val lastError: String? = null
)
