package com.rexmusic.app.data.spotify

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.HTTP
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
data class SpotifyTokenResponse(
    @SerialName("access_token") val accessToken: String,
    @SerialName("token_type") val tokenType: String = "Bearer",
    @SerialName("expires_in") val expiresInSec: Long = 3600L,
    @SerialName("refresh_token") val refreshToken: String? = null,
    val scope: String = ""
)

@Serializable
data class SpotifyUserProfile(
    val id: String,
    @SerialName("display_name") val displayName: String? = null,
    val email: String? = null,
    val product: String? = null,
    val country: String? = null,
    val images: List<SpotifyImage> = emptyList()
)

@Serializable
data class SpotifyImage(
    val url: String,
    val width: Int? = null,
    val height: Int? = null
)

@Serializable
data class SpotifyArtistDto(
    val id: String? = null,
    val name: String = ""
)

@Serializable
data class SpotifyAlbumDto(
    val id: String? = null,
    val name: String = "",
    val images: List<SpotifyImage> = emptyList(),
    val artists: List<SpotifyArtistDto> = emptyList(),
    @SerialName("release_date") val releaseDate: String? = null
)

@Serializable
data class SpotifyExternalIds(
    val isrc: String? = null
)

@Serializable
data class SpotifyTrackDto(
    val id: String? = null,
    val name: String = "",
    @SerialName("duration_ms") val durationMs: Long = 0L,
    @SerialName("track_number") val trackNumber: Int = 0,
    @SerialName("disc_number") val discNumber: Int = 1,
    val artists: List<SpotifyArtistDto> = emptyList(),
    val album: SpotifyAlbumDto? = null,
    @SerialName("external_ids") val externalIds: SpotifyExternalIds? = null,
    @SerialName("is_local") val isLocal: Boolean = false
)

@Serializable
data class SpotifyAlbumDetailsDto(
    val id: String = "",
    val name: String = "",
    val artists: List<SpotifyArtistDto> = emptyList(),
    val images: List<SpotifyImage> = emptyList(),
    @SerialName("release_date") val releaseDate: String? = null,
    val genres: List<String> = emptyList(),
    @SerialName("total_tracks") val totalTracks: Int = 0,
    val tracks: SpotifyPagingResponse<SpotifyTrackDto>? = null
)

@Serializable
data class SpotifyPlaylistDetailsDto(
    val id: String = "",
    val name: String = "",
    val description: String? = null,
    val collaborative: Boolean = false,
    @SerialName("public") val isPublic: Boolean? = null,
    @SerialName("snapshot_id") val snapshotId: String? = null,
    val owner: SpotifyPlaylistOwner? = null,
    val images: List<SpotifyImage> = emptyList(),
    val tracks: SpotifyPlaylistTracksMeta? = null,
    val items: SpotifyPlaylistTracksMeta? = null
)

@Serializable
data class SpotifySavedTrackItem(
    @SerialName("added_at") val addedAt: String? = null,
    val track: SpotifyTrackDto? = null,
    val item: SpotifyTrackDto? = null
) {
    fun resolvedTrack(): SpotifyTrackDto? = item ?: track
}

@Serializable
data class SpotifyPlaylistTrackItem(
    @SerialName("added_at") val addedAt: String? = null,
    val track: SpotifyTrackDto? = null,
    val item: SpotifyTrackDto? = null
) {
    fun resolvedTrack(): SpotifyTrackDto? = item ?: track
}

@Serializable
data class SpotifyPlaylistTracksMeta(
    val total: Int = 0
)

@Serializable
data class SpotifyPlaylistOwner(
    val id: String = "",
    @SerialName("display_name") val displayName: String? = null
)

@Serializable
data class SpotifyPlaylistDto(
    val id: String,
    val name: String = "",
    val description: String? = null,
    val collaborative: Boolean = false,
    @SerialName("public") val isPublic: Boolean? = null,
    @SerialName("snapshot_id") val snapshotId: String? = null,
    val owner: SpotifyPlaylistOwner? = null,
    val images: List<SpotifyImage> = emptyList(),
    val tracks: SpotifyPlaylistTracksMeta? = null,
    val items: SpotifyPlaylistTracksMeta? = null
) {
    fun resolvedTotalTracks(): Int = items?.total ?: tracks?.total ?: 0
}

@Serializable
data class SpotifyIdsRequest(
    val ids: List<String>
)

@Serializable
data class SpotifyPlaylistCreateRequest(
    val name: String,
    val description: String = "",
    @SerialName("public") val isPublic: Boolean = false,
    val collaborative: Boolean = false
)

@Serializable
data class SpotifyPlaylistUpdateRequest(
    val name: String? = null,
    val description: String? = null,
    @SerialName("public") val isPublic: Boolean? = null,
    val collaborative: Boolean? = null
)

@Serializable
data class SpotifyPlaylistAddTracksRequest(
    val uris: List<String>,
    val position: Int? = null
)

@Serializable
data class SpotifyTrackUriObject(
    val uri: String
)

@Serializable
data class SpotifyPlaylistRemoveTracksRequest(
    val tracks: List<SpotifyTrackUriObject>,
    @SerialName("snapshot_id") val snapshotId: String? = null
)

@Serializable
data class SpotifyPlaylistReorderRequest(
    @SerialName("range_start") val rangeStart: Int,
    @SerialName("insert_before") val insertBefore: Int,
    @SerialName("range_length") val rangeLength: Int = 1,
    @SerialName("snapshot_id") val snapshotId: String? = null
)

@Serializable
data class SpotifySnapshotResponse(
    @SerialName("snapshot_id") val snapshotId: String? = null
)

@Serializable
data class SpotifyDeviceDto(
    val id: String? = null,
    @SerialName("is_active") val isActive: Boolean = false,
    @SerialName("is_restricted") val isRestricted: Boolean = false,
    val name: String = "",
    val type: String = "",
    @SerialName("volume_percent") val volumePercent: Int? = null
)

@Serializable
data class SpotifyDevicesResponseDto(
    val devices: List<SpotifyDeviceDto> = emptyList()
)

@Serializable
data class SpotifyPlayerStateDto(
    val device: SpotifyDeviceDto? = null,
    @SerialName("repeat_state") val repeatState: String? = null,
    @SerialName("shuffle_state") val shuffleState: Boolean = false,
    @SerialName("progress_ms") val progressMs: Long? = null,
    @SerialName("is_playing") val isPlaying: Boolean = false,
    val item: SpotifyTrackDto? = null
)

@Serializable
data class SpotifyPagingResponse<T>(
    val items: List<T> = emptyList(),
    val total: Int = 0,
    val limit: Int = 50,
    val offset: Int = 0,
    val next: String? = null
)

interface SpotifyAccountsApiService {
    @FormUrlEncoded
    @POST("api/token")
    suspend fun exchangeAuthorizationCode(
        @Field("grant_type") grantType: String = "authorization_code",
        @Field("code") code: String,
        @Field("redirect_uri") redirectUri: String,
        @Field("client_id") clientId: String,
        @Field("code_verifier") codeVerifier: String
    ): Response<SpotifyTokenResponse>

    @FormUrlEncoded
    @POST("api/token")
    suspend fun refreshAccessToken(
        @Field("grant_type") grantType: String = "refresh_token",
        @Field("refresh_token") refreshToken: String,
        @Field("client_id") clientId: String
    ): Response<SpotifyTokenResponse>
}

interface SpotifyWebApiService {
    @GET("v1/me")
    suspend fun getCurrentUser(
        @Header("Authorization") bearer: String
    ): Response<SpotifyUserProfile>

    @GET("v1/me")
    suspend fun getCurrentUserRaw(
        @Header("Authorization") bearer: String
    ): Response<JsonObject>

    @GET("v1/me/tracks")
    suspend fun getSavedTracks(
        @Header("Authorization") bearer: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<SpotifyPagingResponse<SpotifySavedTrackItem>>

    @GET("v1/me/tracks")
    suspend fun getSavedTracksRaw(
        @Header("Authorization") bearer: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<JsonObject>

    @GET("v1/me/playlists")
    suspend fun getUserPlaylists(
        @Header("Authorization") bearer: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<SpotifyPagingResponse<SpotifyPlaylistDto>>

    @GET("v1/me/playlists")
    suspend fun getUserPlaylistsRaw(
        @Header("Authorization") bearer: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<JsonObject>

    @GET("v1/playlists/{playlist_id}")
    suspend fun getPlaylistDetails(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String
    ): Response<SpotifyPlaylistDetailsDto>

    @GET("v1/playlists/{playlist_id}/items")
    suspend fun getPlaylistItems(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<SpotifyPagingResponse<SpotifyPlaylistTrackItem>>

    @GET("v1/playlists/{playlist_id}/items")
    suspend fun getPlaylistItemsRaw(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<JsonObject>

    @GET("v1/playlists/{playlist_id}/tracks")
    suspend fun getPlaylistTracks(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<SpotifyPagingResponse<SpotifyPlaylistTrackItem>>

    @GET("v1/playlists/{playlist_id}/tracks")
    suspend fun getPlaylistTracksRaw(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<JsonObject>

    @GET("v1/albums/{album_id}")
    suspend fun getAlbum(
        @Header("Authorization") bearer: String,
        @Path("album_id") albumId: String
    ): Response<SpotifyAlbumDetailsDto>

    @GET("v1/albums/{album_id}/tracks")
    suspend fun getAlbumTracks(
        @Header("Authorization") bearer: String,
        @Path("album_id") albumId: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<SpotifyPagingResponse<SpotifyTrackDto>>

    @GET("v1/tracks/{track_id}")
    suspend fun getTrack(
        @Header("Authorization") bearer: String,
        @Path("track_id") trackId: String
    ): Response<SpotifyTrackDto>

    @GET("v1/search")
    suspend fun searchCatalog(
        @Header("Authorization") bearer: String,
        @Query("q") query: String,
        @Query("type") type: String = "track,artist,album,playlist",
        @Query("limit") limit: Int = 10,
        @Query("offset") offset: Int = 0
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/shows/{show_id}")
    suspend fun getShowRaw(
        @Header("Authorization") bearer: String,
        @Path("show_id") showId: String
    ): Response<JsonObject>

    @GET("v1/shows/{show_id}/episodes")
    suspend fun getShowEpisodesRaw(
        @Header("Authorization") bearer: String,
        @Path("show_id") showId: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0
    ): Response<JsonObject>

    @GET("v1/episodes/{episode_id}")
    suspend fun getEpisodeRaw(
        @Header("Authorization") bearer: String,
        @Path("episode_id") episodeId: String
    ): Response<JsonObject>

    @GET("v1/audiobooks/{audiobook_id}")
    suspend fun getAudiobookRaw(
        @Header("Authorization") bearer: String,
        @Path("audiobook_id") audiobookId: String
    ): Response<JsonObject>

    @GET("v1/audiobooks/{audiobook_id}/chapters")
    suspend fun getAudiobookChaptersRaw(
        @Header("Authorization") bearer: String,
        @Path("audiobook_id") audiobookId: String,
        @Query("limit") limit: Int = 20,
        @Query("offset") offset: Int = 0
    ): Response<JsonObject>

    @PUT("v1/me/library")
    suspend fun saveLibraryUris(
        @Header("Authorization") bearer: String,
        @Query("uris") urisCsv: String
    ): Response<Unit>

    @DELETE("v1/me/library")
    suspend fun removeLibraryUris(
        @Header("Authorization") bearer: String,
        @Query("uris") urisCsv: String
    ): Response<Unit>

    @GET("v1/me/library/contains")
    suspend fun checkLibraryUrisContains(
        @Header("Authorization") bearer: String,
        @Query("uris") urisCsv: String
    ): Response<List<Boolean>>

    @PUT("v1/me/tracks")
    suspend fun saveTracks(
        @Header("Authorization") bearer: String,
        @Query("ids") idsCsv: String
    ): Response<Unit>

    @DELETE("v1/me/tracks")
    suspend fun removeSavedTracks(
        @Header("Authorization") bearer: String,
        @Query("ids") idsCsv: String
    ): Response<Unit>

    @GET("v1/me/tracks/contains")
    suspend fun checkSavedTracks(
        @Header("Authorization") bearer: String,
        @Query("ids") idsCsv: String
    ): Response<List<Boolean>>

    @PUT("v1/me/tracks")
    suspend fun saveTracksBody(
        @Header("Authorization") bearer: String,
        @Body body: SpotifyIdsRequest
    ): Response<Unit>

    @HTTP(method = "DELETE", path = "v1/me/tracks", hasBody = true)
    suspend fun removeSavedTracksBody(
        @Header("Authorization") bearer: String,
        @Body body: SpotifyIdsRequest
    ): Response<Unit>

    @PUT("v1/me/albums")
    suspend fun saveAlbums(
        @Header("Authorization") bearer: String,
        @Query("ids") idsCsv: String
    ): Response<Unit>

    @DELETE("v1/me/albums")
    suspend fun removeSavedAlbums(
        @Header("Authorization") bearer: String,
        @Query("ids") idsCsv: String
    ): Response<Unit>

    @GET("v1/me/following/contains")
    suspend fun checkFollowedArtists(
        @Header("Authorization") bearer: String,
        @Query("type") type: String = "artist",
        @Query("ids") idsCsv: String
    ): Response<List<Boolean>>

    @PUT("v1/me/following")
    suspend fun followArtists(
        @Header("Authorization") bearer: String,
        @Query("type") type: String = "artist",
        @Query("ids") idsCsv: String
    ): Response<Unit>

    @DELETE("v1/me/following")
    suspend fun unfollowArtists(
        @Header("Authorization") bearer: String,
        @Query("type") type: String = "artist",
        @Query("ids") idsCsv: String
    ): Response<Unit>

    // --- Playlist Full CRUD, Reorder, Cover Art & Follow ---
    @POST("v1/users/{user_id}/playlists")
    suspend fun createPlaylist(
        @Header("Authorization") bearer: String,
        @Path("user_id") userId: String,
        @Body body: SpotifyPlaylistCreateRequest
    ): Response<SpotifyPlaylistDto>

    @PUT("v1/playlists/{playlist_id}")
    suspend fun updatePlaylistDetails(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body body: SpotifyPlaylistUpdateRequest
    ): Response<Unit>

    @POST("v1/playlists/{playlist_id}/items")
    suspend fun addPlaylistItems(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body body: SpotifyPlaylistAddTracksRequest
    ): Response<SpotifySnapshotResponse>

    @POST("v1/playlists/{playlist_id}/tracks")
    suspend fun addPlaylistTracks(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body body: SpotifyPlaylistAddTracksRequest
    ): Response<SpotifySnapshotResponse>

    @HTTP(method = "DELETE", path = "v1/playlists/{playlist_id}/items", hasBody = true)
    suspend fun removePlaylistItems(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body body: SpotifyPlaylistRemoveTracksRequest
    ): Response<SpotifySnapshotResponse>

    @HTTP(method = "DELETE", path = "v1/playlists/{playlist_id}/tracks", hasBody = true)
    suspend fun removePlaylistTracks(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body body: SpotifyPlaylistRemoveTracksRequest
    ): Response<SpotifySnapshotResponse>

    @PUT("v1/playlists/{playlist_id}/items")
    suspend fun reorderPlaylistItems(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body body: SpotifyPlaylistReorderRequest
    ): Response<SpotifySnapshotResponse>

    @PUT("v1/playlists/{playlist_id}/tracks")
    suspend fun reorderPlaylistTracks(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body body: SpotifyPlaylistReorderRequest
    ): Response<SpotifySnapshotResponse>

    @PUT("v1/playlists/{playlist_id}/images")
    suspend fun uploadPlaylistCoverImage(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String,
        @Body base64JpegBody: RequestBody
    ): Response<Unit>

    @PUT("v1/playlists/{playlist_id}/followers")
    suspend fun followPlaylist(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String
    ): Response<Unit>

    @DELETE("v1/playlists/{playlist_id}/followers")
    suspend fun unfollowPlaylist(
        @Header("Authorization") bearer: String,
        @Path("playlist_id") playlistId: String
    ): Response<Unit>

    // --- Spotify Connect Playback & Queue Sync ---
    @GET("v1/me/player")
    suspend fun getPlayerState(
        @Header("Authorization") bearer: String
    ): Response<SpotifyPlayerStateDto>

    @GET("v1/me/player/devices")
    suspend fun getPlayerDevices(
        @Header("Authorization") bearer: String
    ): Response<SpotifyDevicesResponseDto>

    @PUT("v1/me/player/play")
    suspend fun connectPlay(
        @Header("Authorization") bearer: String,
        @Query("device_id") deviceId: String? = null,
        @Body body: JsonObject? = null
    ): Response<Unit>

    @PUT("v1/me/player/pause")
    suspend fun connectPause(
        @Header("Authorization") bearer: String,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @POST("v1/me/player/next")
    suspend fun connectNext(
        @Header("Authorization") bearer: String,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @POST("v1/me/player/previous")
    suspend fun connectPrevious(
        @Header("Authorization") bearer: String,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @PUT("v1/me/player/seek")
    suspend fun connectSeek(
        @Header("Authorization") bearer: String,
        @Query("position_ms") positionMs: Long,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @PUT("v1/me/player/shuffle")
    suspend fun connectShuffle(
        @Header("Authorization") bearer: String,
        @Query("state") state: Boolean,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @PUT("v1/me/player/repeat")
    suspend fun connectRepeat(
        @Header("Authorization") bearer: String,
        @Query("state") state: String,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @PUT("v1/me/player/volume")
    suspend fun connectVolume(
        @Header("Authorization") bearer: String,
        @Query("volume_percent") volumePercent: Int,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @POST("v1/me/player/queue")
    suspend fun connectAddToQueue(
        @Header("Authorization") bearer: String,
        @Query("uri") trackUri: String,
        @Query("device_id") deviceId: String? = null
    ): Response<Unit>

    @GET("v1/me/albums")
    suspend fun getSavedAlbums(
        @Header("Authorization") bearer: String,
        @Query("limit") limit: Int = 50,
        @Query("offset") offset: Int = 0
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/me/following")
    suspend fun getFollowedArtists(
        @Header("Authorization") bearer: String,
        @Query("type") type: String = "artist",
        @Query("limit") limit: Int = 50,
        @Query("after") after: String? = null
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/me/top/tracks")
    suspend fun getTopTracks(
        @Header("Authorization") bearer: String,
        @Query("time_range") timeRange: String = "short_term",
        @Query("limit") limit: Int = 25
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/me/top/artists")
    suspend fun getTopArtists(
        @Header("Authorization") bearer: String,
        @Query("time_range") timeRange: String = "short_term",
        @Query("limit") limit: Int = 25
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/me/player/recently-played")
    suspend fun getRecentlyPlayed(
        @Header("Authorization") bearer: String,
        @Query("limit") limit: Int = 30
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/browse/new-releases")
    suspend fun getNewReleases(
        @Header("Authorization") bearer: String,
        @Query("limit") limit: Int = 20
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/artists/{artist_id}")
    suspend fun getArtist(
        @Header("Authorization") bearer: String,
        @Path("artist_id") artistId: String
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/artists/{artist_id}/top-tracks")
    suspend fun getArtistTopTracks(
        @Header("Authorization") bearer: String,
        @Path("artist_id") artistId: String
    ): Response<kotlinx.serialization.json.JsonObject>

    @GET("v1/artists/{artist_id}/albums")
    suspend fun getArtistAlbums(
        @Header("Authorization") bearer: String,
        @Path("artist_id") artistId: String,
        @Query("include_groups") includeGroups: String? = "album,single",
        @Query("limit") limit: Int = 10,
        @Query("offset") offset: Int = 0
    ): Response<kotlinx.serialization.json.JsonObject>
}
