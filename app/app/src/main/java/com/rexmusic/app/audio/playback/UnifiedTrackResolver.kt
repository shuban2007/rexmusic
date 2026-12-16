package com.rexmusic.app.audio.playback

import android.content.Context
import android.net.Uri
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.domain.model.PlaybackOriginType
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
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
    private val youtubeDao: YouTubeImportDao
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

            val fallbackStreamNote = requestedTrack.streamOriginNote?.takeIf {
                it.isNotBlank() && it != "Downloaded" && it != "Saved Folder"
            } ?: "Streaming Online"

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
        if (directMatch != null && isUriReadable(directMatch.contentUri)) {
            return directMatch
        }

        val probe = SpotifyTrackCandidate(
            spotifyTrackId = videoId ?: requested.title,
            playlistSpotifyId = "online_unify",
            positionInPlaylist = 0,
            title = requested.title,
            artist = requested.artist,
            album = requested.album,
            durationMs = requested.durationMs
        )
        val evaluated = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(probe, localLibrary).matchedTrack
        return evaluated?.takeIf { isUriReadable(it.contentUri) }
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
