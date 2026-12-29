package com.rexmusic.app.data.downloader

import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.data.spotify.ResolvedSpotifyCollection
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.data.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.playlist.PlaylistInfo
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedUnifiedLink(
    val parsed: ParsedUnifiedLink,
    val collection: ResolvedSpotifyCollection,
    val alreadyInLibraryCount: Int
)

/**
 * Resolves metadata preview + downloadable track lists for Spotify, YouTube Music, and
 * standard YouTube links (single tracks/videos, albums, and playlists) with friendly
 * validation notices via [RexErrorTranslator].
 */
@Singleton
class UnifiedLinkResolver @Inject constructor(
    private val spotifyImportRepo: SpotifyImportRepository,
    private val youtubeOnlineRepo: YouTubeMusicOnlineRepository,
    private val libraryRepository: LibraryRepository,
    private val okHttpClient: OkHttpClient,
    private val json: Json
) {
    suspend fun resolve(rawUrl: String): Result<ResolvedUnifiedLink> = withContext(Dispatchers.IO) {
        val cleaned = rawUrl.trim()
        if (cleaned.isBlank()) {
            return@withContext Result.failure(
                IllegalArgumentException(
                    RexErrorTranslator.translateLinkValidationError(rawHint = "valid").message
                )
            )
        }

        val unwrapped = if (UnifiedLinkParser.isShortSpotifyUrl(cleaned)) {
            spotifyImportRepo.unwrapShortShareLink(cleaned)
        } else cleaned

        val parsed = UnifiedLinkParser.parse(unwrapped)
            ?: return@withContext Result.failure(
                IllegalArgumentException(
                    RexErrorTranslator.translateLinkValidationError(rawHint = "unsupported").message
                )
            )

        return@withContext when (parsed.platform) {
            LinkPlatform.SPOTIFY -> resolveSpotify(parsed)
            LinkPlatform.YOUTUBE_MUSIC -> resolveYouTubeMusic(parsed)
            LinkPlatform.YOUTUBE -> resolveYouTube(parsed)
        }
    }

    private suspend fun resolveSpotify(parsed: ParsedUnifiedLink): Result<ResolvedUnifiedLink> {
        val res = spotifyImportRepo.resolveShareLinkAnyMethod(parsed.canonicalUrl)
        val collection = res.getOrElse { err ->
            val notice = RexErrorTranslator.translateLinkValidationError(
                platformLabel = "Spotify",
                throwable = err,
                rawHint = err.message
            )
            return Result.failure(IllegalStateException(notice.message))
        }
        val alreadyLocal = collection.tracks.count { it.matchedLocalTrackId != null }
        return Result.success(
            ResolvedUnifiedLink(
                parsed = parsed,
                collection = collection,
                alreadyInLibraryCount = alreadyLocal
            )
        )
    }

    private suspend fun resolveYouTubeMusic(parsed: ParsedUnifiedLink): Result<ResolvedUnifiedLink> {
        val localTracks = libraryRepository.allTracks.first()
        return try {
            when (parsed.contentType) {
                LinkContentType.ALBUM -> {
                    val browseId = if (parsed.id.startsWith("OLAK5uy_", true)) {
                        val plDetail = youtubeOnlineRepo.fetchPlaylistDetail(parsed.id).getOrNull()
                        if (plDetail != null && plDetail.tracks.isNotEmpty()) {
                            return buildYouTubeResult(
                                parsed = parsed,
                                collectionId = "ytm_alb_${parsed.id}",
                                title = plDetail.title,
                                artwork = plDetail.artworkUrl,
                                description = plDetail.subtitle,
                                isPlaylist = false,
                                rawTracks = plDetail.tracks.mapIndexed { idx, tr ->
                                    tr.videoId to Triple(tr.title, tr.artist, Triple(tr.album.ifBlank { plDetail.title }, tr.durationMs, tr.artworkUrl))
                                },
                                localTracks = localTracks
                            )
                        }
                        parsed.id
                    } else parsed.id

                    val albumDetail = youtubeOnlineRepo.fetchAlbumDetail(browseId).getOrElse { err ->
                        throw err
                    }
                    buildYouTubeResult(
                        parsed = parsed,
                        collectionId = "ytm_alb_${parsed.id}",
                        title = albumDetail.title,
                        artwork = albumDetail.artworkUrl,
                        description = albumDetail.artist,
                        isPlaylist = false,
                        rawTracks = albumDetail.tracks.map { tr ->
                            tr.videoId to Triple(tr.title, tr.artist, Triple(tr.album.ifBlank { albumDetail.title }, tr.durationMs, tr.artworkUrl ?: albumDetail.artworkUrl))
                        },
                        localTracks = localTracks
                    )
                }

                LinkContentType.PLAYLIST -> {
                    val detail = youtubeOnlineRepo.fetchPlaylistDetail(parsed.id).getOrElse {
                        return resolveYouTubePlaylistViaNewPipe(parsed, localTracks)
                    }
                    if (detail.tracks.isEmpty()) {
                        return resolveYouTubePlaylistViaNewPipe(parsed, localTracks)
                    }
                    buildYouTubeResult(
                        parsed = parsed,
                        collectionId = "ytm_${parsed.id}",
                        title = detail.title,
                        artwork = detail.artworkUrl,
                        description = detail.subtitle,
                        isPlaylist = true,
                        rawTracks = detail.tracks.map { tr ->
                            tr.videoId to Triple(tr.title, tr.artist, Triple(tr.album, tr.durationMs, tr.artworkUrl ?: detail.artworkUrl))
                        },
                        localTracks = localTracks
                    )
                }

                LinkContentType.TRACK, LinkContentType.VIDEO -> resolveSingleYouTubeVideo(parsed, localTracks)
            }
        } catch (err: Throwable) {
            val notice = RexErrorTranslator.translateLinkValidationError(
                platformLabel = "YouTube Music",
                throwable = err,
                rawHint = err.message
            )
            Result.failure(IllegalStateException(notice.message))
        }
    }

    private suspend fun resolveYouTube(parsed: ParsedUnifiedLink): Result<ResolvedUnifiedLink> {
        val localTracks = libraryRepository.allTracks.first()
        return when (parsed.contentType) {
            LinkContentType.PLAYLIST -> resolveYouTubePlaylistViaNewPipe(parsed, localTracks)
            else -> resolveSingleYouTubeVideo(parsed, localTracks)
        }
    }

    private suspend fun resolveSingleYouTubeVideo(
        parsed: ParsedUnifiedLink,
        localTracks: List<com.rexmusic.app.domain.model.Track>
    ): Result<ResolvedUnifiedLink> {
        // Fast oEmbed metadata lookup first (instant, lightweight, zero bot blocks)
        val oembed = fetchYouTubeOEmbed(parsed.canonicalUrl)
        val streamInfo = if (oembed == null) {
            runCatching { StreamInfo.getInfo(ServiceList.YouTube, parsed.canonicalUrl) }.getOrNull()
        } else null

        val title = oembed?.first?.takeIf { it.isNotBlank() }
            ?: streamInfo?.name?.takeIf { it.isNotBlank() }
            ?: return Result.failure(
                IllegalStateException(
                    RexErrorTranslator.translateLinkValidationError(
                        platformLabel = parsed.platform.label,
                        rawHint = "not found"
                    ).message
                )
            )
        val artist = oembed?.second?.takeIf { it.isNotBlank() }
            ?: streamInfo?.uploaderName?.takeIf { it.isNotBlank() }
            ?: "YouTube Artist"
        val thumb = oembed?.third
            ?: streamInfo?.thumbnails?.maxByOrNull { it.width }?.url
            ?: "https://i.ytimg.com/vi/${parsed.id}/hqdefault.jpg"
        val durationMs = streamInfo?.duration?.takeIf { it > 0L }?.times(1000L) ?: 0L

        return buildYouTubeResult(
            parsed = parsed,
            collectionId = "link_track_${parsed.id}",
            title = title,
            artwork = thumb,
            description = artist,
            isPlaylist = false,
            rawTracks = listOf(parsed.id to Triple(title, artist, Triple("", durationMs, thumb))),
            localTracks = localTracks
        )
    }

    private fun resolveYouTubePlaylistViaNewPipe(
        parsed: ParsedUnifiedLink,
        localTracks: List<com.rexmusic.app.domain.model.Track>
    ): Result<ResolvedUnifiedLink> {
        val info = runCatching {
            PlaylistInfo.getInfo(ServiceList.YouTube, parsed.canonicalUrl)
        }.getOrElse { err ->
            val notice = RexErrorTranslator.translateLinkValidationError(
                platformLabel = parsed.platform.label,
                throwable = err,
                rawHint = err.message
            )
            return Result.failure(IllegalStateException(notice.message))
        }
        val items = info.relatedItems.mapNotNull { item ->
            val url = item.url.orEmpty()
            val id = UnifiedLinkParser.parse(url)?.id ?: return@mapNotNull null
            val thumb = item.thumbnails.maxByOrNull { it.width }?.url
            id to Triple(
                item.name.orEmpty().ifBlank { "Untitled Track" },
                item.uploaderName.orEmpty().ifBlank { "Unknown Artist" },
                Triple("", item.duration.takeIf { it > 0L }?.times(1000L) ?: 0L, thumb)
            )
        }
        if (items.isEmpty()) {
            val notice = RexErrorTranslator.translateLinkValidationError(
                platformLabel = parsed.platform.label,
                rawHint = "empty"
            )
            return Result.failure(IllegalStateException(notice.message))
        }
        val cover = info.thumbnails.maxByOrNull { it.width }?.url
            ?: items.firstOrNull { !it.second.third.third.isNullOrBlank() }?.second?.third?.third
        return buildYouTubeResult(
            parsed = parsed,
            collectionId = "ytm_${parsed.id}",
            title = info.name.orEmpty().ifBlank { "YouTube Playlist" },
            artwork = cover,
            description = info.uploaderName.orEmpty(),
            isPlaylist = true,
            rawTracks = items,
            localTracks = localTracks
        )
    }

    private fun fetchYouTubeOEmbed(url: String): Triple<String, String, String?>? {
        val encoded = runCatching { URLEncoder.encode(url, "UTF-8") }.getOrNull() ?: return null
        val req = Request.Builder()
            .url("https://www.youtube.com/oembed?url=$encoded&format=json")
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = json.parseToJsonElement(resp.body.string()) as? JsonObject ?: return@use null
                val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val author = obj["author_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                    .removeSuffix(" - Topic")
                val thumb = obj["thumbnail_url"]?.jsonPrimitive?.contentOrNull?.trim()
                if (title.isBlank()) null else Triple(title, author, thumb)
            }
        }.getOrNull()
    }

    private fun buildYouTubeResult(
        parsed: ParsedUnifiedLink,
        collectionId: String,
        title: String,
        artwork: String?,
        description: String,
        isPlaylist: Boolean,
        rawTracks: List<Pair<String, Triple<String, String, Triple<String, Long, String?>>>>,
        localTracks: List<com.rexmusic.app.domain.model.Track>
    ): Result<ResolvedUnifiedLink> {
        val candidates = rawTracks.mapIndexed { idx, (videoId, meta) ->
            val (tName, tArtist, extra) = meta
            val (tAlbum, tDurMs, tArt) = extra
            val base = SpotifyTrackCandidate(
                spotifyTrackId = "ytm_$videoId",
                playlistSpotifyId = collectionId,
                positionInPlaylist = idx,
                title = tName,
                artist = tArtist,
                album = tAlbum,
                albumArtist = LibraryMetadataEngine.extractPrimaryArtist(tArtist),
                trackNumber = idx + 1,
                discNumber = 1,
                durationMs = tDurMs,
                artworkUrl = tArt ?: artwork,
                matchStatus = MatchStatus.READY_TO_DOWNLOAD,
                approvedForDownload = true
            )
            val eval = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(base, localTracks)
            base.copy(
                matchedLocalTrackId = eval.matchedTrack?.id,
                matchStatus = eval.status,
                matchConfidence = eval.confidence,
                matchNotes = eval.notes,
                approvedForDownload = eval.matchedTrack == null
            )
        }
        val alreadyLocal = candidates.count { it.matchedLocalTrackId != null }
        val collection = ResolvedSpotifyCollection(
            collectionId = collectionId,
            collectionName = title.ifBlank { "${parsed.platform.label} ${parsed.contentType.label}" },
            tracks = candidates,
            artworkUrl = artwork,
            description = description,
            isPlaylist = isPlaylist
        )
        return Result.success(
            ResolvedUnifiedLink(
                parsed = parsed,
                collection = collection,
                alreadyInLibraryCount = alreadyLocal
            )
        )
    }
}
