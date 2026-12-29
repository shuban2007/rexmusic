package com.rexmusic.app.data.spotify

import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.domain.model.OnlineArtistDetail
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Isolated Spotify implementation of [MusicSourceProvider] leveraging the full Spotify Web API:
 * - Parallel home feed: Recently Played, Top Tracks/Artists (Wrapped-style Highlights), All-Time
 *   Favorites, Your Playlists, Saved Albums, Followed Artists, and New Releases.
 * - Full typed search across Songs, Artists, Albums, and Playlists.
 * - Artist detail pages (followers, top tracks, albums, singles).
 * - Stale-while-revalidate Room caching + silent fallback for optional/restricted endpoints.
 * - Playback routes seamlessly through [SpotifyAudioMatchBridge] (or optional Web Playback SDK).
 */
@Singleton
class SpotifySource @Inject constructor(
    private val authManager: SpotifyPkceAuthManager,
    private val spotifyImportRepo: SpotifyImportRepository,
    private val spotifyDao: SpotifyImportDao,
    private val audioBridge: SpotifyAudioMatchBridge
) : MusicSourceProvider {

    override val kind: MusicSourceKind = MusicSourceKind.SPOTIFY

    private val _savedAlbums = MutableStateFlow<List<OnlineCatalogCard>>(emptyList())
    val savedAlbums: StateFlow<List<OnlineCatalogCard>> = _savedAlbums.asStateFlow()

    private val _followedArtists = MutableStateFlow<List<OnlineCatalogCard>>(emptyList())
    val followedArtists: StateFlow<List<OnlineCatalogCard>> = _followedArtists.asStateFlow()

    private val _cachedHomeFeed = MutableStateFlow(OnlineHomeFeed())
    val cachedHomeFeed: StateFlow<OnlineHomeFeed> = _cachedHomeFeed.asStateFlow()

    override suspend fun isConnected(): Boolean =
        authManager.getValidAccessToken().isSuccess

    override suspend fun activeAccountId(): String? = authManager.activeAccountId()

    fun clearCachedSession() {
        _savedAlbums.value = emptyList()
        _followedArtists.value = emptyList()
        _cachedHomeFeed.value = OnlineHomeFeed()
        audioBridge.clearCache()
    }

    override suspend fun loadHomeFeed(forceRefresh: Boolean): Result<OnlineHomeFeed> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            val token = authManager.getValidAccessToken().getOrNull()
            val bearer = token?.let { "Bearer $it" }

            // Always read Room playlists immediately so cached library renders instantaneously
            val cachedPlaylists = (if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else {
                emptyList()
            }).ifEmpty { spotifyDao.observePlaylists().first() }.map { it.toDomain() }

            if (forceRefresh && bearer != null) {
                runCatching { spotifyImportRepo.syncLibraryMetadata(includeLikedSongs = true) }
            }

            val finalPlaylists = (if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else {
                emptyList()
            }).ifEmpty { spotifyDao.observePlaylists().first() }.map { it.toDomain() }.ifEmpty { cachedPlaylists }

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

            var recentTracks: List<OnlineCatalogTrack> = emptyList()
            var topShortTracks: List<OnlineCatalogTrack> = emptyList()
            var topLongTracks: List<OnlineCatalogTrack> = emptyList()
            var topArtists: List<OnlineCatalogCard> = emptyList()
            var savedAlbumsCards: List<OnlineCatalogCard> = _savedAlbums.value
            var followedArtistCards: List<OnlineCatalogCard> = _followedArtists.value
            var newReleaseCards: List<OnlineCatalogCard> = emptyList()

            if (bearer != null) {
                coroutineScope {
                    val recentDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getRecentlyPlayed(bearer, 30)
                            if (resp.isSuccessful) parseRecentlyPlayed(resp.body()) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val topShortDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopTracks(bearer, "short_term", 20)
                            if (resp.isSuccessful) parseTrackListItems(resp.body()) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val topLongDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopTracks(bearer, "long_term", 20)
                            if (resp.isSuccessful) parseTrackListItems(resp.body()) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val topArtistsDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getTopArtists(bearer, "short_term", 20)
                            if (resp.isSuccessful) parseArtistCards(resp.body()?.get("items") as? JsonArray) else emptyList()
                        }.getOrDefault(emptyList())
                    }
                    val savedAlbumsDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getSavedAlbums(bearer, 50, 0)
                            if (resp.isSuccessful) parseSavedAlbums(resp.body()) else _savedAlbums.value
                        }.getOrDefault(_savedAlbums.value)
                    }
                    val followedDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getFollowedArtists(bearer, "artist", 50, null)
                            if (resp.isSuccessful) {
                                val artistsObj = resp.body()?.get("artists") as? JsonObject
                                parseArtistCards(artistsObj?.get("items") as? JsonArray)
                            } else _followedArtists.value
                        }.getOrDefault(_followedArtists.value)
                    }
                    val newReleasesDef = async {
                        runCatching {
                            val resp = authManager.authenticatedWebApi.getNewReleases(bearer, 20)
                            if (resp.isSuccessful) {
                                val albumsObj = resp.body()?.get("albums") as? JsonObject
                                parseAlbumCards(albumsObj?.get("items") as? JsonArray)
                            } else emptyList()
                        }.getOrDefault(emptyList())
                    }

                    recentTracks = recentDef.await()
                    topShortTracks = topShortDef.await()
                    topLongTracks = topLongDef.await()
                    topArtists = topArtistsDef.await()
                    savedAlbumsCards = savedAlbumsDef.await()
                    followedArtistCards = followedDef.await()
                    newReleaseCards = newReleasesDef.await()
                }
                _savedAlbums.value = savedAlbumsCards
                _followedArtists.value = followedArtistCards
            }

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

            val shelves = buildList {
                if (topShortTracks.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "sp_wrapped_tracks",
                            title = "Your Top Tracks (Wrapped Highlights)",
                            items = topShortTracks.map { it.toCatalogCard() }
                        )
                    )
                }
                if (topArtists.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "sp_wrapped_artists",
                            title = "Your Top Artists",
                            items = topArtists
                        )
                    )
                }
                if (playlistCards.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "sp_playlists",
                            title = "Your Spotify Playlists",
                            items = playlistCards
                        )
                    )
                }
                if (savedAlbumsCards.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "sp_saved_albums",
                            title = "Saved Albums",
                            items = savedAlbumsCards
                        )
                    )
                }
                if (followedArtistCards.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "sp_followed_artists",
                            title = "Followed Artists",
                            items = followedArtistCards
                        )
                    )
                }
                if (topLongTracks.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "sp_all_time",
                            title = "All-Time Favorites",
                            items = topLongTracks.map { it.toCatalogCard() }
                        )
                    )
                }
                if (newReleaseCards.isNotEmpty()) {
                    add(
                        OnlineHomeShelf(
                            id = "sp_new_releases",
                            title = "New Releases",
                            items = newReleaseCards
                        )
                    )
                }
            }

            val historyCombined = (recentTracks + topShortTracks + likedTracks)
                .distinctBy { it.videoId }
                .take(25)

            val feed = OnlineHomeFeed(
                shelves = shelves,
                historyTracks = historyCombined,
                isAuthenticatedFeed = bearer != null || finalPlaylists.isNotEmpty(),
                loadedAtMs = System.currentTimeMillis()
            )
            _cachedHomeFeed.value = feed
            Result.success(feed)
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
            OnlineSearchFilter.ARTISTS -> "artist"
            OnlineSearchFilter.ALBUMS -> "album"
            OnlineSearchFilter.PLAYLISTS -> "playlist"
            else -> "track,artist,album,playlist"
        }

        return@withContext runCatching {
            val resp = authManager.authenticatedWebApi.searchCatalog(
                bearer = "Bearer $token",
                query = trimmed,
                type = typeParam,
                limit = 18
            )
            if (!resp.isSuccessful) {
                return@runCatching OnlineSearchBundle(query = trimmed)
            }
            val root = resp.body() ?: return@runCatching OnlineSearchBundle(query = trimmed)
            val songs = parseSpotifySearchTracks(root["tracks"] as? JsonObject)
            val artists = parseArtistCards((root["artists"] as? JsonObject)?.get("items") as? JsonArray)
            val albums = parseAlbumCards((root["albums"] as? JsonObject)?.get("items") as? JsonArray)
            val playlists = parseSpotifySearchPlaylists(root["playlists"] as? JsonObject)
            val topResult = songs.firstOrNull()?.toCatalogCard()
                ?: artists.firstOrNull()
                ?: albums.firstOrNull()
                ?: playlists.firstOrNull()
            OnlineSearchBundle(
                query = trimmed,
                topResult = topResult,
                songs = songs,
                artists = artists,
                albums = albums,
                playlists = playlists
            )
        }.recover {
            OnlineSearchBundle(query = trimmed)
        }
    }

    suspend fun fetchArtistDetail(rawSpotifyArtistId: String): Result<OnlineArtistDetail> =
        withContext(Dispatchers.IO) {
            val artistId = rawSpotifyArtistId.removePrefix("spotify:artist:").trim()
            if (artistId.isBlank()) return@withContext Result.failure(IllegalArgumentException("Artist unavailable"))
            val token = authManager.getValidAccessToken().getOrElse {
                return@withContext Result.failure(it)
            }
            val bearer = "Bearer $token"

            return@withContext runCatching {
                coroutineScope {
                    val profileDef = async { authManager.authenticatedWebApi.getArtist(bearer, artistId) }
                    val topDef = async { authManager.authenticatedWebApi.getArtistTopTracks(bearer, artistId) }
                    val albumsDef = async { authManager.authenticatedWebApi.getArtistAlbums(bearer, artistId) }

                    val profileBody = profileDef.await().body()
                        ?: error("Artist details unavailable")
                    val name = profileBody["name"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "Artist" }
                    val artUrl = (profileBody["images"] as? JsonArray)
                        ?.firstOrNull()
                        ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                    val followers = (profileBody["followers"] as? JsonObject)
                        ?.get("total")?.jsonPrimitive?.longOrNull ?: 0L
                    val genres = (profileBody["genres"] as? JsonArray)
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        ?.take(3)
                        ?.joinToString(" • ")
                        .orEmpty()

                    val topBody = topDef.await().body()
                    val topSongs = parseTrackArray(topBody?.get("tracks") as? JsonArray)

                    val albumsBody = albumsDef.await().body()
                    val releaseItems = (albumsBody?.get("items") as? JsonArray).orEmpty()
                    val albums = mutableListOf<OnlineCatalogCard>()
                    val singles = mutableListOf<OnlineCatalogCard>()
                    releaseItems.forEach { el ->
                        val obj = el as? JsonObject ?: return@forEach
                        val card = parseSingleAlbumObject(obj) ?: return@forEach
                        val grp = obj["album_group"]?.jsonPrimitive?.contentOrNull
                            ?: obj["album_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (grp.equals("single", ignoreCase = true)) {
                            singles.add(card)
                        } else {
                            albums.add(card)
                        }
                    }

                    val subText = if (followers > 0L) "${formatFollowerCount(followers)} followers" else ""
                    OnlineArtistDetail(
                        channelId = "spotify:artist:$artistId",
                        name = name,
                        description = genres,
                        subscribersText = subText,
                        artworkUrl = artUrl,
                        topSongs = topSongs,
                        albums = albums,
                        singles = singles
                    )
                }
            }
        }

    override suspend fun getSavedPlaylists(): Result<List<OnlineCatalogCard>> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            val list = (if (accountId.isNotBlank()) {
                spotifyDao.observePlaylistsForAccount(accountId).first()
            } else emptyList()).ifEmpty { spotifyDao.observePlaylists().first() }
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

    private fun OnlineCatalogTrack.toCatalogCard(): OnlineCatalogCard = OnlineCatalogCard(
        itemType = OnlineItemType.SONG,
        title = title,
        subtitle = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" • "),
        artworkUrl = artworkUrl,
        videoId = videoId,
        durationMs = durationMs,
        track = this
    )

    private fun parseRecentlyPlayed(root: JsonObject?): List<OnlineCatalogTrack> {
        val items = root?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val trackObj = (el as? JsonObject)?.get("track") as? JsonObject ?: return@mapNotNull null
            parseSingleTrackObject(trackObj)
        }.distinctBy { it.videoId }
    }

    private fun parseTrackListItems(root: JsonObject?): List<OnlineCatalogTrack> =
        parseTrackArray(root?.get("items") as? JsonArray)

    private fun parseTrackArray(items: JsonArray?): List<OnlineCatalogTrack> =
        items?.mapNotNull { parseSingleTrackObject(it as? JsonObject) }.orEmpty()

    private fun parseSingleTrackObject(obj: JsonObject?): OnlineCatalogTrack? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val artistsArr = obj["artists"] as? JsonArray
        val artists = artistsArr
            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
            ?.joinToString(", ")
            .orEmpty()
            .ifBlank { "Unknown Artist" }
        val primaryArtistId = artistsArr
            ?.firstOrNull()
            ?.let { (it as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull }
            ?.takeIf { it.isNotBlank() }
            ?.let { "spotify:artist:$it" }
        val albumObj = obj["album"] as? JsonObject
        val albumName = albumObj?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty()
        val albumId = albumObj?.get("id")?.jsonPrimitive?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?.let { "spotify:album:$it" }
        val artUrl = (albumObj?.get("images") as? JsonArray)
            ?.firstOrNull()
            ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
        val durationMs = obj["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        return OnlineCatalogTrack(
            videoId = "sp:$id",
            title = title,
            artist = artists,
            album = albumName,
            durationMs = durationMs,
            artworkUrl = artUrl,
            artistBrowseId = primaryArtistId,
            albumBrowseId = albumId
        )
    }

    private fun parseSpotifySearchTracks(tracksNode: JsonObject?): List<OnlineCatalogTrack> =
        parseTrackArray(tracksNode?.get("items") as? JsonArray)

    private fun parseSavedAlbums(root: JsonObject?): List<OnlineCatalogCard> {
        val items = root?.get("items") as? JsonArray ?: return emptyList()
        return items.mapNotNull { el ->
            val albumObj = (el as? JsonObject)?.get("album") as? JsonObject ?: return@mapNotNull null
            parseSingleAlbumObject(albumObj)
        }
    }

    private fun parseAlbumCards(items: JsonArray?): List<OnlineCatalogCard> =
        items?.mapNotNull { parseSingleAlbumObject(it as? JsonObject) }.orEmpty()

    private fun parseSingleAlbumObject(obj: JsonObject?): OnlineCatalogCard? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val title = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val artist = (obj["artists"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull }
            ?.joinToString(", ")
            .orEmpty()
        val year = obj["release_date"]?.jsonPrimitive?.contentOrNull?.take(4).orEmpty()
        val artUrl = (obj["images"] as? JsonArray)
            ?.firstOrNull()
            ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
        val subtitle = listOf(artist, year).filter { it.isNotBlank() }.joinToString(" • ")
        return OnlineCatalogCard(
            itemType = OnlineItemType.ALBUM,
            title = title,
            subtitle = subtitle.ifBlank { "Album" },
            artworkUrl = artUrl,
            browseId = "spotify:album:$id"
        )
    }

    private fun parseArtistCards(items: JsonArray?): List<OnlineCatalogCard> {
        if (items == null) return emptyList()
        return items.mapNotNull { el ->
            val obj = el as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val artUrl = (obj["images"] as? JsonArray)
                ?.firstOrNull()
                ?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
            val followers = (obj["followers"] as? JsonObject)
                ?.get("total")?.jsonPrimitive?.longOrNull ?: 0L
            val subtitle = if (followers > 0L) "${formatFollowerCount(followers)} followers" else "Artist"
            OnlineCatalogCard(
                itemType = OnlineItemType.ARTIST,
                title = name,
                subtitle = subtitle,
                artworkUrl = artUrl,
                browseId = "spotify:artist:$id"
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
            val total = (obj["tracks"] as? JsonObject)?.get("total")?.jsonPrimitive?.intOrNull
                ?: (obj["items"] as? JsonObject)?.get("total")?.jsonPrimitive?.intOrNull
            val sub = buildString {
                if (owner.isNotBlank()) append(owner)
                if (total != null && total > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("$total songs")
                }
            }
            OnlineCatalogCard(
                itemType = OnlineItemType.PLAYLIST,
                title = title,
                subtitle = sub.ifBlank { "Spotify Playlist" },
                artworkUrl = artUrl,
                browseId = "spotify:playlist:$id",
                playlistId = id
            )
        }
    }

    private fun formatFollowerCount(count: Long): String = when {
        count >= 1_000_000L -> String.format("%.1fM", count / 1_000_000.0)
        count >= 1_000L -> String.format("%.1fK", count / 1_000.0)
        else -> count.toString()
    }
}
