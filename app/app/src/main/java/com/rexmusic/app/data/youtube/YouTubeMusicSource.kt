package com.rexmusic.app.data.youtube

import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.source.MusicSourceKind
import com.rexmusic.app.domain.source.MusicSourceProvider
import com.rexmusic.app.domain.source.SourcePlaybackResolution
import kotlinx.coroutines.flow.first
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Wraps the existing YouTube Music Online pipeline behind [MusicSourceProvider]
 * with zero behavioral change to existing YouTube Music logic.
 */
@Singleton
class YouTubeMusicSource @Inject constructor(
    private val prefsRepo: UserPreferencesRepository,
    private val onlineRepo: YouTubeMusicOnlineRepository,
    private val youtubeDao: YouTubeImportDao
) : MusicSourceProvider {

    override val kind: MusicSourceKind = MusicSourceKind.YOUTUBE_MUSIC

    override suspend fun isConnected(): Boolean =
        prefsRepo.preferences.first().youtubeMusicSession.isConnected

    override suspend fun activeAccountId(): String? {
        val s = prefsRepo.preferences.first().youtubeMusicSession
        return (s.handleOrEmail.ifBlank { s.pageId }.ifBlank { s.displayName })
            .takeIf { s.isConnected && it.isNotBlank() }
    }

    override suspend fun loadHomeFeed(forceRefresh: Boolean): Result<OnlineHomeFeed> =
        onlineRepo.loadOnlineHome(forceRefresh = forceRefresh)

    override suspend fun search(
        query: String,
        filter: OnlineSearchFilter
    ): Result<OnlineSearchBundle> = onlineRepo.searchOnline(query, filter)

    override suspend fun getSavedPlaylists(): Result<List<OnlineCatalogCard>> = runCatching {
        youtubeDao.getPlaylistsSnapshot().map { pl ->
            OnlineCatalogCard(
                itemType = OnlineItemType.PLAYLIST,
                title = pl.title,
                subtitle = pl.subtitle.ifBlank { "${pl.totalTracks} songs" },
                artworkUrl = pl.artworkUrl,
                browseId = pl.browseId,
                playlistId = pl.youtubePlaylistId
            )
        }
    }

    override suspend fun getSavedTracks(): Result<List<OnlineCatalogTrack>> = runCatching {
        youtubeDao.getCandidatesForPlaylistSnapshot(YouTubeMusicRepository.YTM_LIKED_SONGS_ID).map { c ->
            OnlineCatalogTrack(
                videoId = c.videoId,
                title = c.title,
                artist = c.artist,
                album = c.album,
                durationMs = c.durationMs,
                artworkUrl = c.artworkUrl,
                matchedLocalTrackId = c.matchedLocalTrackId
            )
        }
    }

    override suspend fun setTrackFavorite(track: Track, favorite: Boolean): Result<Boolean> =
        onlineRepo.syncTrackFavoriteWithYouTube(track, favorite)

    override suspend fun resolveForPlayback(track: Track): Result<SourcePlaybackResolution> =
        Result.success(
            SourcePlaybackResolution(
                playableTrack = track,
                resolvedViaFallback = false,
                sourceBadge = "YouTube Music"
            )
        )
}
