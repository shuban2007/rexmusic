package com.rexmusic.app.data.storage

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.rexmusic.app.data.dao.TrackDao
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.LibraryScanProgress
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MediaStoreScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackDao: TrackDao
) {
    fun hasAudioReadPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun scanDeviceMediaStore(
        onProgress: (LibraryScanProgress) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        if (!hasAudioReadPermission()) return@withContext 0

        val allExisting = trackDao.getAllTracksSnapshot()
        val safContentHashes = allExisting
            .filter { it.folderUri != null && it.contentHash.isNotBlank() }
            .map { it.contentHash }
            .toHashSet()
        val safTracksByTitleKey = allExisting
            .filter { it.folderUri != null }
            .map { it.toDomain() }
            .groupBy { LibraryMetadataEngine.normalizeDeduplicationTitleKey(it.title) }
        val existingMediaStoreByUri = allExisting
            .filter { it.folderUri == null }
            .associateBy { it.contentUri }

        val projectionList = mutableListOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.TRACK,
            MediaStore.Audio.Media.YEAR,
            MediaStore.Audio.Media.MIME_TYPE,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.DISPLAY_NAME
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            projectionList.add(MediaStore.Audio.Media.ALBUM_ARTIST)
        }
        val projection = projectionList.toTypedArray()

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 1000"
        val discovered = mutableListOf<TrackEntity>()
        val discoveredUris = HashSet<String>()

        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            null,
            "${MediaStore.Audio.Media.DATE_ADDED} DESC"
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val trackCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TRACK)
            val yearCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.YEAR)
            val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.MIME_TYPE)
            val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.SIZE)
            val addedCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val modCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_MODIFIED)
            val dispCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DISPLAY_NAME)
            val albumArtistCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ARTIST)
            } else -1

            var scanned = 0
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idCol)
                val displayName = cursor.getString(dispCol).orEmpty()
                val mime = cursor.getString(mimeCol).orEmpty()
                if (!SafMusicScanner.isSupportedAudio(displayName, mime)) continue

                val contentUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id
                ).toString()

                val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() }
                    ?: displayName.substringBeforeLast('.').ifBlank { "Unknown Track" }
                val artist = cursor.getString(artistCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                    ?: "Unknown Artist"
                val album = cursor.getString(albumCol)?.takeIf { it.isNotBlank() && it != "<unknown>" }
                    ?: "Unknown Album"
                val rawAlbumArtist = if (albumArtistCol >= 0) cursor.getString(albumArtistCol).orEmpty() else ""
                val resolvedAlbumArtist = rawAlbumArtist.takeIf { it.isNotBlank() && it != "<unknown>" }
                    ?: LibraryMetadataEngine.extractPrimaryArtist(artist)
                val albumId = cursor.getLong(albumIdCol)
                val artworkUri = if (albumId > 0L) {
                    ContentUris.withAppendedId(
                        Uri.parse("content://media/external/audio/albumart"),
                        albumId
                    ).toString()
                } else null
                val durationMs = cursor.getLong(durCol).coerceAtLeast(0L)
                val rawTrackNum = cursor.getInt(trackCol)
                val discNum = (rawTrackNum / 1000).takeIf { it > 0 } ?: 1
                val trackNum = rawTrackNum % 1000
                val year = cursor.getInt(yearCol)
                val sizeBytes = cursor.getLong(sizeCol)
                val dateAddedSec = cursor.getLong(addedCol)
                val lastModMs = cursor.getLong(modCol) * 1000L

                val hash = AudioMetadataExtractor.computeContentHash(title, artist, durationMs, sizeBytes)
                val titleKey = LibraryMetadataEngine.normalizeDeduplicationTitleKey(title)
                val isDuplicateOfSaf = safTracksByTitleKey[titleKey]?.any { other ->
                    LibraryMetadataEngine.isSameTrackMetadata(title, artist, durationMs, other)
                } == true
                if (hash in safContentHashes || isDuplicateOfSaf) {
                    // Deduplicate against SAF-indexed or downloaded tracks
                    continue
                }

                discoveredUris.add(contentUri)
                val existing = existingMediaStoreByUri[contentUri]
                discovered.add(
                    TrackEntity(
                        id = existing?.id ?: 0L,
                        contentUri = contentUri,
                        title = title,
                        artist = artist,
                        album = album,
                        albumArtist = resolvedAlbumArtist,
                        durationMs = durationMs,
                        trackNumber = trackNum,
                        discNumber = discNum,
                        year = year,
                        genre = existing?.genre.orEmpty(),
                        artworkUri = artworkUri,
                        mimeType = SafMusicScanner.normalizeMime(displayName, mime),
                        fileSizeBytes = sizeBytes,
                        folderUri = null,
                        folderName = "Device Audio",
                        dateAddedSec = dateAddedSec,
                        lastModifiedMs = lastModMs,
                        playCount = existing?.playCount ?: 0,
                        lastPlayedAtMs = existing?.lastPlayedAtMs,
                        isFavorite = existing?.isFavorite ?: false,
                        bpm = existing?.bpm,
                        energy = existing?.energy,
                        musicalKey = existing?.musicalKey,
                        introEndMs = existing?.introEndMs,
                        outroStartMs = existing?.outroStartMs,
                        contentHash = hash
                    )
                )

                scanned++
                if (scanned % 25 == 0) {
                    onProgress(
                        LibraryScanProgress(
                            isScanning = true,
                            currentFolderName = "Device MediaStore",
                            scannedFiles = scanned,
                            indexedTracks = discovered.size
                        )
                    )
                }
            }
        }

        val removed = existingMediaStoreByUri.keys.filter { it !in discoveredUris }
        if (removed.isNotEmpty()) {
            removed.chunked(250).forEach { trackDao.deleteTracksByUris(it) }
        }

        val toInsert = discovered.filter { it.id == 0L }
        val toUpdate = discovered.filter { it.id != 0L }
        if (toInsert.isNotEmpty()) {
            toInsert.chunked(100).forEach { trackDao.insertTracks(it) }
        }
        if (toUpdate.isNotEmpty()) {
            toUpdate.chunked(100).forEach { trackDao.updateTracks(it) }
        }

        discovered.size
    }
}
