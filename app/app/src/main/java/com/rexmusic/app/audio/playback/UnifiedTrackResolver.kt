package com.rexmusic.app.audio.playback

import android.content.Context
import android.net.Uri
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.lyrics.MetadataNormalizer
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.domain.model.PlaybackOriginType
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedPlaybackTarget(
    val track: Track,
    val originType: PlaybackOriginType,
    val sourceLabel: String,
    val useOnlineExoEngine: Boolean
)

/**
 * Unifies local saved-folder audio, downloaded tracks, and YouTube Music streaming items:
 * whenever an online/catalog track already exists locally (and its URI is readable),
 * plays the offline lossless/downloaded file directly and labels whether playback came from
 * Downloads, Saved Folder, or Online Playback.
 */
@Singleton
class UnifiedTrackResolver @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val libraryRepository: LibraryRepository,
    private val youtubeDao: YouTubeImportDao,
    private val spotifyAudioBridge: SpotifyAudioMatchBridge
) {
    suspend fun resolveForPlayback(requestedTrack: Track): ResolvedPlaybackTarget =
        withContext(Dispatchers.IO) {
            if (!requestedTrack.isOnlineStream) {
                val origin = if (requestedTrack.isDownloadedFile) {
                    PlaybackOriginType.DOWNLOADS
                } else {
                    PlaybackOriginType.DEVICE_FOLDER
                }
                val label = when (origin) {
                    PlaybackOriginType.DOWNLOADS -> "Playing from Downloads • ${codecLabelFromMime(requestedTrack.mimeType)}"
                    PlaybackOriginType.DEVICE_FOLDER -> "Playing from ${requestedTrack.folderName.ifBlank { "Saved Folder" }}"
                    PlaybackOriginType.ONLINE_STREAM -> "Streaming Online"
                }
                return@withContext ResolvedPlaybackTarget(
                    track = requestedTrack,
                    originType = origin,
                    sourceLabel = label,
                    useOnlineExoEngine = false
                )
            }

            val videoId = requestedTrack.resolvedYoutubeVideoId
            val localLibrary = runCatching { libraryRepository.allTracks.first() }.getOrDefault(emptyList())
            val matchedLocal = findReadableLocalMatch(requestedTrack, videoId, localLibrary)

            if (matchedLocal != null) {
                val origin = if (matchedLocal.isDownloadedFile) {
                    PlaybackOriginType.DOWNLOADS
                } else {
                    PlaybackOriginType.DEVICE_FOLDER
                }
                val codec = codecLabelFromMime(matchedLocal.mimeType)
                val label = when (origin) {
                    PlaybackOriginType.DOWNLOADS -> "Playing from Downloads • $codec"
                    PlaybackOriginType.DEVICE_FOLDER -> "Playing from ${matchedLocal.folderName.ifBlank { "Saved Folder" }} • $codec"
                    PlaybackOriginType.ONLINE_STREAM -> "Streaming Online"
                }
                return@withContext ResolvedPlaybackTarget(
                    track = matchedLocal.copy(
                        youtubeVideoId = videoId ?: matchedLocal.youtubeVideoId,
                        streamOriginNote = origin.shortLabel
                    ),
                    originType = origin,
                    sourceLabel = label,
                    useOnlineExoEngine = false
                )
            }

            // Spotify tracks (Free & Premium without the official Spotify app) check local Downloads first,
            // then invisibly resolve matching audio via SpotifyAudioMatchBridge onto the fast ExoPlayer pipeline.
            if (requestedTrack.isSpotifyStream && videoId.isNullOrBlank()) {
                val matchedVid = spotifyAudioBridge.resolveAudioVideoIdForSpotifyTrack(requestedTrack)
                    .getOrElse { err ->
                        throw IllegalStateException(
                            com.rexmusic.app.core.error.RexErrorTranslator
                                .translatePlaybackFailure(requestedTrack.title, err).message,
                            err
                        )
                    }
                val bridgedTrack = requestedTrack.copy(
                    sourceType = TrackSource.SPOTIFY_STREAM,
                    youtubeVideoId = matchedVid,
                    streamOriginNote = "Spotify • yt-dlp Verified"
                )
                return@withContext ResolvedPlaybackTarget(
                    track = bridgedTrack,
                    originType = PlaybackOriginType.ONLINE_STREAM,
                    sourceLabel = "Spotify • yt-dlp Verified",
                    useOnlineExoEngine = true
                )
            }

            val fallbackStreamNote = requestedTrack.streamOriginNote?.takeIf {
                it.isNotBlank() && it != "Downloaded" && it != "Saved Folder"
            } ?: if (requestedTrack.isSpotifyStream) "Spotify" else "Streaming Online"

            ResolvedPlaybackTarget(
                track = requestedTrack.copy(streamOriginNote = fallbackStreamNote),
                originType = PlaybackOriginType.ONLINE_STREAM,
                sourceLabel = fallbackStreamNote,
                useOnlineExoEngine = true
            )
        }

    private suspend fun findReadableLocalMatch(
        requested: Track,
        videoId: String?,
        localLibrary: List<Track>
    ): Track? {
        if (localLibrary.isEmpty()) return null

        val directIdCandidate = if (!videoId.isNullOrBlank()) {
            youtubeDao.getCandidatesSnapshot()
                .firstOrNull { it.videoId == videoId && it.matchedLocalTrackId != null }
                ?.matchedLocalTrackId
        } else null

        val directMatch = directIdCandidate?.let { id -> localLibrary.firstOrNull { it.id == id } }
        if (directMatch != null && isStrictVersionAndTitleMatch(requested.title, requested.artist, requested.durationMs, directMatch) && isUriReadable(directMatch.contentUri)) {
            return directMatch
        }

        // Only substitute a local file when exact title + version modifiers + primary artist + duration match cleanly,
        // preventing e.g. "(Slowed)" or "(Ultra Slowed)" online tracks from playing a different normal local version.
        return localLibrary.firstOrNull { cand ->
            isStrictVersionAndTitleMatch(requested.title, requested.artist, requested.durationMs, cand) && isUriReadable(cand.contentUri)
        }
    }

    companion object {
        fun isStrictVersionAndTitleMatch(
            title: String,
            artist: String,
            durationMs: Long,
            candidate: Track
        ): Boolean {
            val reqTitle = normalizeVariantPreserving(title)
            val candTitle = normalizeVariantPreserving(candidate.title)
            if (reqTitle.isBlank() || reqTitle != candTitle) return false

            val reqArtist = SpotifyTrackMatcher.normalizeForMatch(MetadataNormalizer.normalizeArtist(artist))
            val candArtist = SpotifyTrackMatcher.normalizeForMatch(MetadataNormalizer.normalizeArtist(candidate.artist))
            if (reqArtist.isNotBlank() && candArtist.isNotBlank()) {
                val sim = SpotifyTrackMatcher.tokenAndEditSimilarity(reqArtist, candArtist)
                if (sim < 0.85f && reqArtist !in candArtist && candArtist !in reqArtist) return false
            }

            if (durationMs > 0L && candidate.durationMs > 0L) {
                if (kotlin.math.abs(durationMs - candidate.durationMs) > 4_000L) return false
            }
            return true
        }

        private fun normalizeVariantPreserving(raw: String): String {
            return com.rexmusic.app.data.spotify.SpotifyMatchValidationEngine.foldDiacritics(raw)
                .lowercase()
                .replace(Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""[^a-z0-9\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }
    }

    private fun isUriReadable(rawUri: String): Boolean {
        return runCatching {
            val uri = Uri.parse(rawUri)
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                java.io.File(uri.path!!).exists()
            } else {
                appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
            }
        }.getOrDefault(false)
    }

    private fun codecLabelFromMime(mimeType: String): String {
        val m = mimeType.lowercase()
        return when {
            "flac" in m -> "FLAC"
            "mp3" in m || "mpeg" in m -> "MP3"
            "mp4" in m || "aac" in m || "m4a" in m -> "M4A"
            "opus" in m || "webm" in m -> "Opus"
            "wav" in m -> "WAV"
            else -> "Local Audio"
        }
    }
}
