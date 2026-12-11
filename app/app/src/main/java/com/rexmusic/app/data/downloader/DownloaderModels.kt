package com.rexmusic.app.data.downloader

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Streaming

@Serializable
data class CreateDownloadRequest(
    val title: String,
    val artist: String,
    val album: String = "",
    val query: String = "",
    val format: String = "flac",
    @SerialName("spotify_track_id") val spotifyTrackId: String? = null,
    @SerialName("playlist_id") val playlistId: String? = null,
    @SerialName("artwork_url") val artworkUrl: String? = null,
    @SerialName("spotify_url") val spotifyUrl: String? = null,
    @SerialName("spotify_client_id") val spotifyClientId: String? = null,
    @SerialName("spotify_access_token") val spotifyAccessToken: String? = null
)

@Serializable
data class CreateSpotifyLinkRequest(
    val url: String,
    val format: String = "flac",
    @SerialName("spotify_client_id") val spotifyClientId: String? = null,
    @SerialName("spotify_access_token") val spotifyAccessToken: String? = null,
    val tracks: List<CreateDownloadRequest>? = null
)

@Serializable
data class BackendDownloadJobDto(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val query: String = "",
    val format: String = "flac",
    val status: String = "QUEUED",
    val progress: Float = 0f,
    val message: String = "",
    @SerialName("error_message") val errorMessage: String? = null,
    @SerialName("file_name") val fileName: String? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("spotify_track_id") val spotifyTrackId: String? = null,
    @SerialName("playlist_id") val playlistId: String? = null,
    @SerialName("artwork_url") val artworkUrl: String? = null,
    @SerialName("spotify_url") val spotifyUrl: String? = null
)

@Serializable
data class BackendHealthDto(
    val status: String = "ok",
    @SerialName("spotdl_version") val spotdlVersion: String? = null,
    @SerialName("ffmpeg_available") val ffmpegAvailable: Boolean = false,
    @SerialName("deno_available") val denoAvailable: Boolean = false,
    @SerialName("active_jobs") val activeJobs: Int = 0,
    @SerialName("queued_jobs") val queuedJobs: Int = 0
)

interface DownloaderApiService {
    @GET("api/health")
    suspend fun getHealth(): Response<BackendHealthDto>

    @POST("api/downloads")
    suspend fun createDownload(@Body request: CreateDownloadRequest): Response<BackendDownloadJobDto>

    @POST("api/downloads/spotify-link")
    suspend fun createDownloadsFromLink(@Body request: CreateSpotifyLinkRequest): Response<List<BackendDownloadJobDto>>

    @GET("api/downloads")
    suspend fun listDownloads(): Response<List<BackendDownloadJobDto>>

    @GET("api/downloads/{id}")
    suspend fun getDownload(@Path("id") id: String): Response<BackendDownloadJobDto>

    @DELETE("api/downloads/{id}")
    suspend fun deleteDownload(@Path("id") id: String): Response<Unit>

    @POST("api/downloads/{id}/retry")
    suspend fun retryDownload(@Path("id") id: String): Response<BackendDownloadJobDto>

    @Streaming
    @GET("api/downloads/{id}/file")
    suspend fun downloadFile(@Path("id") id: String): Response<ResponseBody>
}
