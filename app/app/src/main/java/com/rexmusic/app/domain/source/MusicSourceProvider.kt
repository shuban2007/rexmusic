package com.rexmusic.app.domain.source

import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Track

enum class MusicSourceKind(val id: String, val displayName: String) {
    LOCAL("LOCAL", "Local"),
    YOUTUBE_MUSIC("YOUTUBE_MUSIC", "YouTube Music"),
    SPOTIFY("SPOTIFY", "Spotify")
}

data class SourcePlaybackResolution(
    val playableTrack: Track,
    val resolvedViaFallback: Boolean = false,
    val sourceBadge: String = ""
)

/**
 * Decouples UI, library views, and playback commands from any single streaming provider.
 * Each source maintains strictly isolated auth state, cached metadata, and library mutations.
 */
interface MusicSourceProvider {
    val kind: MusicSourceKind

    suspend fun isConnected(): Boolean

    suspend fun activeAccountId(): String?

    suspend fun loadHomeFeed(forceRefresh: Boolean = false): Result<OnlineHomeFeed>

    suspend fun search(
        query: String,
        filter: OnlineSearchFilter = OnlineSearchFilter.ALL
    ): Result<OnlineSearchBundle>

    suspend fun getSavedPlaylists(): Result<List<OnlineCatalogCard>>

    suspend fun getSavedTracks(): Result<List<OnlineCatalogTrack>>

    suspend fun setTrackFavorite(track: Track, favorite: Boolean): Result<Boolean>

    suspend fun resolveForPlayback(track: Track): Result<SourcePlaybackResolution>
}
