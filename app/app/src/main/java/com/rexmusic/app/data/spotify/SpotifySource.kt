package com.rexmusic.app.data.spotify

import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.OnlineHomeShelf
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.source.MusicSourceKind
import com.rexmusic.app.domain.source.MusicSourceProvider
import com.rexmusic.app.domain.source.SourcePlaybackResolution
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated Spotify implementation of [MusicSourceProvider].
 * - Stale-while-revalidate: renders Room-cached Spotify playlists & tracks instantly,
 *   while background syncs refresh without blocking UI or leaking technical errors.
 * - Playback works for BOTH Free and Premium accounts with or without the official Spotify app
 *   installed by routing seamlessly through [SpotifyAudioMatchBridge].
 */
@Singleton
class SpotifySource @Inject constructor(
    private val authManager: SpotifyPkceAuthManager,
    private val spotifyImportRepo: SpotifyImportRepository,
    private val spotifyDao: SpotifyImportDao,
    private val audioBridge: SpotifyAudioMatchBridge
) : MusicSourceProvider {

    override val kind: MusicSourceKind = MusicSourceKind.SPOTIFY

    override suspend fun isConnected(): Boolean =
        authManager.getValidAccessToken().isSuccess

    override suspend fun activeAccountId(): String? = authManager.activeAccountId()

    override suspend fun loadHomeFeed(forceRefresh: Boolean): Result<OnlineHomeFeed> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            val cachedPlaylists = if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else {
                spotifyDao.observePlaylists().first()
            }.map { it.toDomain() }

            if (forceRefresh && isConnected()) {
                // Swallow recoverable background errors; stale cached feed stays visible
                runCatching { spotifyImportRepo.syncLibraryMetadata(includeLikedSongs = true) }
            }

            val finalPlaylists = if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else {
                spotifyDao.observePlaylists().first()
            }.map { it.toDomain() }.ifEmpty { cachedPlaylists }

            val playlistCards = finalPlaylists
                .filterNot { it.spotifyId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID }
                .map { pl ->
                    OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = pl.name,
                        subtitle = "${pl.totalTracks} songs",
                        artworkUrl = pl.artworkUrl,
                        browseId = "spotify:playlist:${pl.spotifyId}",
                        playlistId = pl.spotifyId
                    )
                }

            val likedTracks = spotifyDao.getCandidatesForPlaylistSnapshot(
                SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
            ).map { c ->
                OnlineCatalogTrack(
                    videoId = "sp:${c.spotifyTrackId}",
                    title = c.title,
                    artist = c.artist,
                    album = c.album,
                    durationMs = c.durationMs,
                    artworkUrl = c.artworkUrl,
                    matchedLocalTrackId = c.matchedLocalTrackId
                )
            }

            val shelves = buildList {
                if (playlistCards.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "spotify_playlists",
                            title = "Your Spotify Playlists",
                            items = playlistCards
                        )
                    )
                }
            }
            Result.success(
                OnlineHomeFeed(
                    shelves = shelves,
                    historyTracks = likedTracks.take(25),
                    isAuthenticatedFeed = accountId.isNotBlank(),
                    loadedAtMs = System.currentTimeMillis()
                )
            )
        }

    override suspend fun search(
        query: String,
        filter: OnlineSearchFilter
    ): Result<OnlineSearchBundle> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext Result.success(OnlineSearchBundle())

        val token = authManager.getValidAccessToken().getOrElse {
            return@withContext Result.success(OnlineSearchBundle(query = trimmed))
        }
        val typeParam = when (filter) {
            OnlineSearchFilter.SONGS -> "track"
            OnlineSearchFilter.ALBUMS -> "album"
            OnlineSearchFilter.PLAYLISTS -> "playlist"
            else -> "track,album,playlist"
        }

        return@withContext runCatching {
            val resp = authManager.authenticatedWebApi.searchCatalog(
                bearer = "Bearer $token",
                query = trimmed,
                type = typeParam,
                limit = 15
            )
            if (!resp.isSuccessful) {
                return@runCatching OnlineSearchBundle(query = trimmed)
            }
            val root = resp.body() ?: return@runCatching OnlineSearchBundle(query = trimmed)
            val songs = parseSpotifySearchTracks(root["tracks"] as? JsonObject)
            val albums = parseSpotifySearchAlbums(root["albums"] as? JsonObject)
            val playlists = parseSpotifySearchPlaylists(root["playlists"] as? JsonObject)
            OnlineSearchBundle(
                query = trimmed,
                songs = songs,
                albums = albums,
                playlists = playlists
            )
        }.recover {
            OnlineSearchBundle(query = trimmed)
        }
    }

    override suspend fun getSavedPlaylists(): Result<List<OnlineCatalogCard>> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            val list = if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else {
                spotifyDao.observePlaylists().first()
            }
            Result.success(
                list.map { pl ->
                    OnlineCatalogCard(
                        itemType = OnlineItemType.PLAYLIST,
                        title = pl.name,
                        subtitle = "${pl.totalTracks} songs",
                        artworkUrl = pl.artworkUrl,
                        browseId = "spotify:playlist:${pl.spotifyId}",
                        playlistId = pl.spotifyId
                    )
                }
            )
        }

    override suspend fun getSavedTracks(): Result<List<OnlineCatalogTrack>> =
        withContext(Dispatchers.IO) {
            val list = spotifyDao.getCandidatesForPlaylistSnapshot(
                SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
            )
            Result.success(
                list.map { c ->
                    OnlineCatalogTrack(
                        videoId = "sp:${c.spotifyTrackId}",
                        title = c.title,
                        artist = c.artist,
                        album = c.album,
                        durationMs = c.durationMs,
                        artworkUrl = c.artworkUrl,
                        matchedLocalTrackId = c.matchedLocalTrackId
                    )
                }
            )
        }

    override suspend fun setTrackFavorite(track: Track, favorite: Boolean): Result<Boolean> =
        withContext(Dispatchers.IO) {
            val spId = track.resolvedSpotifyTrackId
                ?: return@withContext Result.success(false)
            val token = authManager.getValidAccessToken().getOrNull()
                ?: return@withContext Result.success(false)
            val bearer = "Bearer $token"
            return@withContext runCatching {
                val resp = if (favorite) {
                    authManager.authenticatedWebApi.saveTracks(bearer, spId)
                } else {
                    authManager.authenticatedWebApi.removeSavedTracks(bearer, spId)
                }
                resp.isSuccessful
            }.recover { false }
        }

    override suspend fun resolveForPlayback(track: Track): Result<SourcePlaybackResolution> =
        withContext(Dispatchers.IO) {
            val alreadyMatchedVideoId = track.resolvedYoutubeVideoId
            if (!alreadyMatchedVideoId.isNullOrBlank()) {
                return@withContext Result.success(
                    SourcePlaybackResolution(
                        playableTrack = SpotifyAudioMatchBridge.attachMatchedVideoId(track, alreadyMatchedVideoId),
                        resolvedViaFallback = true,
                        sourceBadge = "Spotify"
                    )
                )
            }
            val matchedVideoId = audioBridge.resolveAudioVideoIdForSpotifyTrack(track).getOrElse { err ->
                val notice = RexErrorTranslator.translatePlaybackFailure(track.title, err)
                return@withContext Result.failure(IllegalStateException(notice.message, err))
            }
            Result.success(
                SourcePlaybackResolution(
                    playableTrack = SpotifyAudioMatchBridge.attachMatchedVideoId(track, matchedVideoId),
                    resolvedViaFallback = true,
                    sourceBadge = "Spotify"
                )
            )
        }

    private fun parseSpotifySearchTracks(tracksNode: JsonObject?): List<OnlineCatalogTrack> {
        val items = tracksNode?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artists = (obj["artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                ?.joinToString(", ")
                .orEmpty()
                .ifBlank { "Unknown Artist" }
            val albumObj = obj["album"] as? JsonObject
            val albumName = albumObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val artUrl = (albumObj?.get("images") as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            val durationMs = obj["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L
            OnlineCatalogTrack(
                videoId = "sp:$id",
                title = title,
                artist = artists,
                album = albumName,
                durationMs = durationMs,
                artworkUrl = artUrl
            )
        }
    }

    private fun parseSpotifySearchAlbums(albumsNode: JsonObject?): List<OnlineCatalogCard> {
        val items = albumsNode?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artist = (obj["artists"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
                ?.joinToString(", ")
                .orEmpty()
            val artUrl = (obj["images"] as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            OnlineCatalogCard(
                itemType = OnlineItemType.ALBUM,
                title = title,
                subtitle = artist,
                artworkUrl = artUrl,
                browseId = "spotify:album:$id"
            )
        }
    }

    private fun parseSpotifySearchPlaylists(plNode: JsonObject?): List<OnlineCatalogCard> {
        val items = plNode?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val owner = (obj["owner"] as? JsonObject)?.get("display_name")?.jsonPrimitive?.contentOrNull.orEmpty()
            val artUrl = (obj["images"] as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            OnlineCatalogCard(
                itemType = OnlineItemType.PLAYLIST,
                title = title,
                subtitle = owner.ifBlank { "Spotify Playlist" },
                artworkUrl = artUrl,
                browseId = "spotify:playlist:$id",
                playlistId = id
            )
        }
    }
}
