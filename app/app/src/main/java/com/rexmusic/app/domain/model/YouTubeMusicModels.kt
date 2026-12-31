package com.rexmusic.app.domain.model

import java.util.UUID

data class YouTubeMusicAccountSession(
    val accountId: String = "",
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

/**
 * UI-safe summary of a saved Google / YouTube Music account slot.
 * Intentionally omits raw cookies and SAPISID signing secrets.
 */
data class YouTubeAccountSummary(
    val accountId: String,
    val session: YouTubeMusicAccountSession,
    val addedAtMs: Long = 0L,
    val lastUsedAtMs: Long = 0L
)

class YouTubeAccountLimitException(message: String) : IllegalStateException(message)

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

enum class OnlineSearchFilter(val label: String) {
    ALL("All"),
    SONGS("Songs"),
    VIDEOS("Videos"),
    PODCASTS("Podcasts"),
    EPISODES("Episodes"),
    ARTISTS("Artists"),
    ALBUMS("Albums"),
    PLAYLISTS("Playlists"),
    AUDIOBOOKS("Audiobooks"),
    PROFILES("Profiles"),
    DEVICE_FOLDER("Device Folder");

    companion object {
        fun visibleForSource(isSpotify: Boolean): List<OnlineSearchFilter> = if (isSpotify) {
            listOf(ALL, SONGS, ARTISTS, ALBUMS, PLAYLISTS, PODCASTS, EPISODES, AUDIOBOOKS, DEVICE_FOLDER)
        } else {
            listOf(ALL, SONGS, VIDEOS, PODCASTS, EPISODES, ARTISTS, ALBUMS, PLAYLISTS, PROFILES, DEVICE_FOLDER)
        }
    }
}

enum class OnlineItemType {
    SONG,
    VIDEO,
    ALBUM,
    ARTIST,
    PLAYLIST,
    PODCAST,
    EPISODE,
    AUDIOBOOK,
    PROFILE
}

data class OnlineCatalogTrack(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val artistBrowseId: String? = null,
    val albumBrowseId: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val isExplicit: Boolean = false,
    val matchedLocalTrackId: Long? = null,
    val isrc: String? = null,
    val isLocalDownloaded: Boolean = false,
    val localFolderName: String? = null,
    val contentType: OnlineItemType = OnlineItemType.SONG,
    val showBrowseId: String? = null,
    val releaseDate: String = "",
    val description: String = ""
) {
    fun toPlayableStreamTrack(): Track {
        val stableSyntheticId = stableOnlineTrackId(videoId)
        val isSpotifyEpisode = videoId.startsWith("sp_ep:")
        val isSpotify = isSpotifyEpisode || videoId.startsWith("sp:")
        val spId = when {
            isSpotifyEpisode -> "ep:${videoId.removePrefix("sp_ep:")}"
            isSpotify -> videoId.removePrefix("sp:")
            else -> null
        }
        val originLabel = when {
            isLocalDownloaded -> "Downloaded"
            matchedLocalTrackId != null -> "Saved Folder"
            isSpotifyEpisode -> "Spotify Podcast"
            isSpotify && contentType == OnlineItemType.AUDIOBOOK -> "Spotify Audiobook"
            isSpotify -> "Spotify"
            contentType == OnlineItemType.EPISODE -> "Podcast Episode"
            contentType == OnlineItemType.VIDEO -> "YouTube Video"
            else -> "Streaming Online"
        }
        return Track(
            id = stableSyntheticId,
            contentUri = if (isSpotify) "rexstream://sp/$spId" else "rexstream://yt/$videoId",
            title = title,
            artist = artist,
            album = album,
            albumArtist = artist,
            durationMs = durationMs,
            artworkUri = artworkUrl,
            genre = if (contentType == OnlineItemType.EPISODE) "Podcast" else "",
            mimeType = "audio/webm",
            folderName = localFolderName ?: if (isSpotify) "Spotify" else "YouTube Music",
            sourceType = if (isSpotify) TrackSource.SPOTIFY_STREAM else TrackSource.ONLINE_STREAM,
            youtubeVideoId = if (isSpotify) null else videoId,
            spotifyTrackId = spId,
            isrc = isrc,
            streamOriginNote = originLabel
        )
    }

    companion object {
        fun stableOnlineTrackId(videoId: String): Long {
            var hash = -3750763034362895579L // FNV-1a 64-bit offset basis
            for (ch in videoId) {
                hash = hash xor ch.code.toLong()
                hash *= 1099511628211L
            }
            val positive = (hash ushr 1).coerceAtLeast(1L)
            return -positive
        }
    }
}

data class OnlineCatalogCard(
    val itemType: OnlineItemType,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val videoId: String? = null,
    val browseId: String? = null,
    val playlistId: String? = null,
    val durationMs: Long = 0L,
    val track: OnlineCatalogTrack? = null
)

data class OnlineHomeShelf(
    val id: String,
    val title: String,
    val items: List<OnlineCatalogCard>
)

data class OnlineHomeFeed(
    val shelves: List<OnlineHomeShelf> = emptyList(),
    val historyTracks: List<OnlineCatalogTrack> = emptyList(),
    val exploreShelves: List<OnlineHomeShelf> = emptyList(),
    val isAuthenticatedFeed: Boolean = false,
    val loadedAtMs: Long = 0L,
    val warningMessage: String? = null
)

data class OnlineSearchBundle(
    val query: String = "",
    val topResult: OnlineCatalogCard? = null,
    val songs: List<OnlineCatalogTrack> = emptyList(),
    val videos: List<OnlineCatalogTrack> = emptyList(),
    val podcasts: List<OnlineCatalogCard> = emptyList(),
    val episodes: List<OnlineCatalogTrack> = emptyList(),
    val artists: List<OnlineCatalogCard> = emptyList(),
    val albums: List<OnlineCatalogCard> = emptyList(),
    val playlists: List<OnlineCatalogCard> = emptyList(),
    val audiobooks: List<OnlineCatalogCard> = emptyList(),
    val profiles: List<OnlineCatalogCard> = emptyList(),
    val localFolderTracks: List<Track> = emptyList(),
    val suggestions: List<String> = emptyList(),
    val sourceFallbackNotice: String? = null
) {
    val isCatalogEmpty: Boolean
        get() = songs.isEmpty() &&
            videos.isEmpty() &&
            podcasts.isEmpty() &&
            episodes.isEmpty() &&
            artists.isEmpty() &&
            albums.isEmpty() &&
            playlists.isEmpty() &&
            audiobooks.isEmpty() &&
            profiles.isEmpty()
}

data class OnlineAlbumDetail(
    val browseId: String,
    val title: String,
    val artist: String,
    val artistBrowseId: String? = null,
    val year: String = "",
    val artworkUrl: String? = null,
    val audioPlaylistId: String? = null,
    val tracks: List<OnlineCatalogTrack> = emptyList()
)

data class OnlineArtistDetail(
    val channelId: String,
    val name: String,
    val subscribersText: String = "",
    val monthlyAudienceText: String = "",
    val description: String = "",
    val artworkUrl: String? = null,
    val isSubscribed: Boolean = false,
    val topSongs: List<OnlineCatalogTrack> = emptyList(),
    val songsPlaylistId: String? = null,
    val radioPlaylistId: String? = null,
    val shufflePlaylistId: String? = null,
    val albumsBrowseId: String? = null,
    val albumsParams: String? = null,
    val singlesBrowseId: String? = null,
    val singlesParams: String? = null,
    val featuredBrowseId: String? = null,
    val featuredParams: String? = null,
    val albums: List<OnlineCatalogCard> = emptyList(),
    val singles: List<OnlineCatalogCard> = emptyList(),
    val livePerformances: List<OnlineCatalogCard> = emptyList(),
    val featuredOn: List<OnlineCatalogCard> = emptyList(),
    val playlistsByArtist: List<OnlineCatalogCard> = emptyList(),
    val videos: List<OnlineCatalogCard> = emptyList(),
    val relatedArtists: List<OnlineCatalogCard> = emptyList()
)

data class OnlinePlaylistDetail(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val tracks: List<OnlineCatalogTrack> = emptyList(),
    val isEditable: Boolean = false,
    val shareUrl: String? = null,
    val description: String = "",
    val badgeLabel: String? = null
)

data class ResolvedAudioStream(
    val videoId: String,
    val url: String,
    val mimeType: String,
    val bitrateKbps: Int,
    val qualityLabel: String,
    val resolvedAtMs: Long,
    val expiresAtMs: Long,
    val fallbackUrls: List<Pair<String, String>> = emptyList(),
    val durationMs: Long = 0L,
    val title: String? = null,
    val artist: String? = null,
    val artworkUrl: String? = null
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs >= (expiresAtMs - 120_000L)
}
