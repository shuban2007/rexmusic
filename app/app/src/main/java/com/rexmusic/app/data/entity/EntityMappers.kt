package com.rexmusic.app.data.entity

import com.rexmusic.app.domain.model.DeviceAudioProfile
import com.rexmusic.app.domain.model.DeviceTypeCategory
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.DownloadJob
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.rexmusic.app.domain.model.DspSettings
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.MusicFolder
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.SpotifyPlaylist
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import kotlinx.serialization.json.Json

private val mapperJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

fun TrackEntity.toDomain(): Track = Track(
    id = id,
    contentUri = contentUri,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    durationMs = durationMs,
    trackNumber = trackNumber,
    discNumber = discNumber,
    year = year,
    genre = genre,
    artworkUri = artworkUri,
    mimeType = mimeType,
    fileSizeBytes = fileSizeBytes,
    folderUri = folderUri,
    folderName = folderName,
    dateAddedSec = dateAddedSec,
    lastModifiedMs = lastModifiedMs,
    playCount = playCount,
    lastPlayedAtMs = lastPlayedAtMs,
    isFavorite = isFavorite,
    bpm = bpm,
    energy = energy,
    musicalKey = musicalKey,
    introEndMs = introEndMs,
    outroStartMs = outroStartMs,
    contentHash = contentHash,
    sourceType = when {
        folderUri == "rexmusic://downloads" ||
            folderName.contains("RexMusic", ignoreCase = true) ||
            folderName.contains("SpotiDown", ignoreCase = true) -> TrackSource.DOWNLOADED
        contentUri.startsWith("content://media/") -> TrackSource.MEDIA_STORE
        else -> TrackSource.LOCAL_SAF
    }
)

fun Track.toEntity(): TrackEntity = TrackEntity(
    id = id,
    contentUri = contentUri,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    durationMs = durationMs,
    trackNumber = trackNumber,
    discNumber = discNumber,
    year = year,
    genre = genre,
    artworkUri = artworkUri,
    mimeType = mimeType,
    fileSizeBytes = fileSizeBytes,
    folderUri = folderUri,
    folderName = folderName,
    dateAddedSec = dateAddedSec,
    lastModifiedMs = lastModifiedMs,
    playCount = playCount,
    lastPlayedAtMs = lastPlayedAtMs,
    isFavorite = isFavorite,
    bpm = bpm,
    energy = energy,
    musicalKey = musicalKey,
    introEndMs = introEndMs,
    outroStartMs = outroStartMs,
    contentHash = contentHash
)

fun MusicFolderEntity.toDomain(): MusicFolder = MusicFolder(
    uri = uri,
    displayName = displayName,
    locationSummary = locationSummary,
    trackCount = trackCount,
    lastScannedAtMs = lastScannedAtMs,
    hasValidPermission = hasValidPermission,
    isDefaultDownloadFolder = isDefaultDownloadFolder
)

fun MusicFolder.toEntity(): MusicFolderEntity = MusicFolderEntity(
    uri = uri,
    displayName = displayName,
    locationSummary = locationSummary,
    trackCount = trackCount,
    lastScannedAtMs = lastScannedAtMs,
    hasValidPermission = hasValidPermission,
    isDefaultDownloadFolder = isDefaultDownloadFolder
)

fun PlaylistEntity.toDomain(trackCount: Int = 0, totalDurationMs: Long = 0L): Playlist = Playlist(
    id = id,
    name = name,
    description = description,
    artworkUri = artworkUri,
    spotifyPlaylistId = spotifyPlaylistId,
    isSpotifySynced = isSpotifySynced,
    isPinned = isPinned,
    pinnedAtMs = pinnedAtMs,
    trackCount = trackCount,
    totalDurationMs = totalDurationMs,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs
)

fun DeviceAudioProfileEntity.toDomain(): DeviceAudioProfile {
    val parsedSettings = runCatching {
        mapperJson.decodeFromString<DspSettings>(dspSettingsJson)
    }.getOrElse {
        val bands = runCatching {
            mapperJson.decodeFromString<List<Float>>(equalizerBands)
        }.getOrElse { List(10) { 0f } }
        DspSettings(
            presetName = profileName,
            graphicBandsDb = bands,
            preampDb = preamp,
            bassBoostStrength = bassBoost,
            trebleGainDb = treble,
            loudnessEnabled = loudness,
            limiterEnabled = limiter
        )
    }
    val category = runCatching { DeviceTypeCategory.valueOf(deviceType) }.getOrElse { DeviceTypeCategory.OTHER }
    return DeviceAudioProfile(
        id = id,
        persistentDeviceKey = persistentDeviceKey,
        deviceName = deviceName,
        deviceType = category,
        profileName = profileName,
        dspSettings = parsedSettings,
        createdAtMs = createdAt,
        updatedAtMs = updatedAt,
        isDefault = isDefault
    )
}

fun DeviceAudioProfile.toEntity(): DeviceAudioProfileEntity = DeviceAudioProfileEntity(
    id = id,
    persistentDeviceKey = persistentDeviceKey,
    deviceName = deviceName,
    deviceType = deviceType.name,
    profileName = profileName,
    equalizerBands = mapperJson.encodeToString(dspSettings.graphicBandsDb),
    preamp = dspSettings.preampDb,
    bassBoost = dspSettings.bassBoostStrength,
    treble = dspSettings.trebleGainDb,
    loudness = dspSettings.loudnessEnabled,
    limiter = dspSettings.limiterEnabled,
    dspSettingsJson = mapperJson.encodeToString(dspSettings),
    createdAt = createdAtMs,
    updatedAt = updatedAtMs,
    isDefault = isDefault
)

fun SpotifyPlaylistEntity.toDomain(): SpotifyPlaylist = SpotifyPlaylist(
    spotifyId = spotifyId,
    name = name,
    description = description,
    ownerName = ownerName,
    ownerId = ownerId,
    isCollaborative = isCollaborative,
    isPrivate = isPrivate,
    isOwnedByUser = isOwnedByUser,
    isEditable = isEditable,
    snapshotId = snapshotId,
    isLocallyPinned = isLocallyPinned,
    artworkUrl = artworkUrl,
    totalTracks = totalTracks,
    importedTracks = importedTracks,
    selectedForImport = selectedForImport,
    lastSyncedAtMs = lastSyncedAtMs
)

fun SpotifyPlaylist.toEntity(): SpotifyPlaylistEntity = SpotifyPlaylistEntity(
    spotifyId = spotifyId,
    name = name,
    description = description,
    ownerName = ownerName,
    ownerId = ownerId,
    isCollaborative = isCollaborative,
    isPrivate = isPrivate,
    isOwnedByUser = isOwnedByUser,
    isEditable = isEditable,
    snapshotId = snapshotId,
    isLocallyPinned = isLocallyPinned,
    artworkUrl = artworkUrl,
    totalTracks = totalTracks,
    importedTracks = importedTracks,
    selectedForImport = selectedForImport,
    lastSyncedAtMs = lastSyncedAtMs
)

fun SpotifyTrackCandidateEntity.toDomain(): SpotifyTrackCandidate = SpotifyTrackCandidate(
    id = id,
    spotifyTrackId = spotifyTrackId,
    playlistSpotifyId = playlistSpotifyId,
    positionInPlaylist = positionInPlaylist,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    trackNumber = trackNumber,
    discNumber = discNumber,
    releaseYear = releaseYear,
    genre = genre,
    durationMs = durationMs,
    artworkUrl = artworkUrl,
    isrc = isrc,
    matchedLocalTrackId = matchedLocalTrackId,
    matchStatus = runCatching { MatchStatus.valueOf(matchStatus) }.getOrElse { MatchStatus.READY_TO_DOWNLOAD },
    matchConfidence = matchConfidence,
    matchNotes = matchNotes,
    approvedForDownload = approvedForDownload
)

fun SpotifyTrackCandidate.toEntity(): SpotifyTrackCandidateEntity = SpotifyTrackCandidateEntity(
    id = id,
    spotifyTrackId = spotifyTrackId,
    playlistSpotifyId = playlistSpotifyId,
    positionInPlaylist = positionInPlaylist,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    trackNumber = trackNumber,
    discNumber = discNumber,
    releaseYear = releaseYear,
    genre = genre,
    durationMs = durationMs,
    artworkUrl = artworkUrl,
    isrc = isrc,
    matchedLocalTrackId = matchedLocalTrackId,
    matchStatus = matchStatus.name,
    matchConfidence = matchConfidence,
    matchNotes = matchNotes,
    approvedForDownload = approvedForDownload
)

fun DownloadJobEntity.toDomain(): DownloadJob = DownloadJob(
    id = id,
    spotifyTrackId = spotifyTrackId,
    playlistSpotifyId = playlistSpotifyId,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    trackNumber = trackNumber,
    discNumber = discNumber,
    releaseYear = releaseYear,
    genre = genre,
    artworkUrl = artworkUrl,
    query = query,
    format = format,
    quality = runCatching { DownloadAudioQuality.valueOf(quality) }.getOrElse { DownloadAudioQuality.HIGH },
    status = runCatching { DownloadJobStatus.valueOf(status) }.getOrElse { DownloadJobStatus.QUEUED },
    progress = progress,
    message = message,
    errorMessage = errorMessage,
    localContentUri = localContentUri,
    importedTrackId = importedTrackId,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs
)

fun DownloadJob.toEntity(): DownloadJobEntity = DownloadJobEntity(
    id = id,
    spotifyTrackId = spotifyTrackId,
    playlistSpotifyId = playlistSpotifyId,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    trackNumber = trackNumber,
    discNumber = discNumber,
    releaseYear = releaseYear,
    genre = genre,
    artworkUrl = artworkUrl,
    query = query,
    format = format,
    quality = quality.name,
    status = status.name,
    progress = progress,
    message = message,
    errorMessage = errorMessage,
    localContentUri = localContentUri,
    importedTrackId = importedTrackId,
    createdAtMs = createdAtMs,
    updatedAtMs = updatedAtMs
)
