package com.rexmusic.app.data.entity

import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.YouTubePlaylist
import com.rexmusic.app.domain.model.YouTubeTrackCandidate

fun YouTubePlaylistEntity.toDomain(): YouTubePlaylist = YouTubePlaylist(
    youtubePlaylistId = youtubePlaylistId,
    browseId = browseId,
    title = title,
    subtitle = subtitle,
    artworkUrl = artworkUrl,
    totalTracks = totalTracks,
    importedTracks = importedTracks,
    selectedForImport = selectedForImport,
    isLikedSongs = isLikedSongs,
    lastSyncedAtMs = lastSyncedAtMs
)

fun YouTubePlaylist.toEntity(): YouTubePlaylistEntity = YouTubePlaylistEntity(
    youtubePlaylistId = youtubePlaylistId,
    browseId = browseId,
    title = title,
    subtitle = subtitle,
    artworkUrl = artworkUrl,
    totalTracks = totalTracks,
    importedTracks = importedTracks,
    selectedForImport = selectedForImport,
    isLikedSongs = isLikedSongs,
    lastSyncedAtMs = lastSyncedAtMs
)

fun YouTubeTrackCandidateEntity.toDomain(): YouTubeTrackCandidate = YouTubeTrackCandidate(
    id = id,
    videoId = videoId,
    playlistId = playlistId,
    positionInPlaylist = positionInPlaylist,
    title = title,
    artist = artist,
    album = album,
    durationMs = durationMs,
    artworkUrl = artworkUrl,
    matchedLocalTrackId = matchedLocalTrackId,
    matchStatus = runCatching { MatchStatus.valueOf(matchStatus) }.getOrDefault(MatchStatus.READY_TO_DOWNLOAD),
    matchConfidence = matchConfidence,
    matchNotes = matchNotes,
    selectedForDownload = selectedForDownload
)

fun YouTubeTrackCandidate.toEntity(): YouTubeTrackCandidateEntity = YouTubeTrackCandidateEntity(
    id = id,
    videoId = videoId,
    playlistId = playlistId,
    positionInPlaylist = positionInPlaylist,
    title = title,
    artist = artist,
    album = album,
    durationMs = durationMs,
    artworkUrl = artworkUrl,
    matchedLocalTrackId = matchedLocalTrackId,
    matchStatus = matchStatus.name,
    matchConfidence = matchConfidence,
    matchNotes = matchNotes,
    selectedForDownload = selectedForDownload
)
