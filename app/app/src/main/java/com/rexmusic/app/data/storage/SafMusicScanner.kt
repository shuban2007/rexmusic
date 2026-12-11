package com.rexmusic.app.data.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.rexmusic.app.data.dao.MusicFolderDao
import com.rexmusic.app.data.dao.TrackDao
import com.rexmusic.app.data.entity.MusicFolderEntity
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.LibraryScanProgress
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.ArrayDeque
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SafMusicScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackDao: TrackDao,
    private val folderDao: MusicFolderDao,
    private val metadataExtractor: AudioMetadataExtractor
) {
    data class FolderScanResult(
        val folderUri: String,
        val folderName: String,
        val totalIndexed: Int,
        val addedCount: Int,
        val updatedCount: Int,
        val removedCount: Int,
        val permissionRevoked: Boolean = false
    )

    fun hasPersistedReadPermission(treeUri: Uri): Boolean {
        val target = treeUri.toString()
        return context.contentResolver.persistedUriPermissions.any { perm ->
            perm.uri.toString() == target && perm.isReadPermission
        }
    }

    fun resolveFolderDisplayAndLocation(treeUri: Uri): Pair<String, String> {
        val doc = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
        val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull().orEmpty()
        val name = doc?.name?.takeIf { it.isNotBlank() }
            ?: docId.substringAfterLast(':').substringAfterLast('/')
                .ifBlank { "Selected Music Folder" }
        val location = when {
            docId.startsWith("primary:") -> "Internal Storage/${docId.removePrefix("primary:")}"
            docId.contains(':') -> "External Storage (${docId.substringBefore(':')})/${docId.substringAfter(':')}"
            else -> treeUri.authority ?: "SAF Document Tree"
        }
        return name to location
    }

    suspend fun scanFolder(
        folderEntity: MusicFolderEntity,
        onProgress: (LibraryScanProgress) -> Unit
    ): FolderScanResult = withContext(Dispatchers.IO) {
        val treeUri = runCatching { Uri.parse(folderEntity.uri) }.getOrNull()
        if (treeUri == null || !hasPersistedReadPermission(treeUri)) {
            folderDao.updatePermissionState(folderEntity.uri, false)
            return@withContext FolderScanResult(
                folderUri = folderEntity.uri,
                folderName = folderEntity.displayName,
                totalIndexed = 0,
                addedCount = 0,
                updatedCount = 0,
                removedCount = 0,
                permissionRevoked = true
            )
        }

        val rootDoc = runCatching { DocumentFile.fromTreeUri(context, treeUri) }.getOrNull()
        val readable = runCatching { rootDoc != null && rootDoc.exists() && rootDoc.canRead() }.getOrDefault(false)
        if (!readable) {
            folderDao.updatePermissionState(folderEntity.uri, false)
            return@withContext FolderScanResult(
                folderUri = folderEntity.uri,
                folderName = folderEntity.displayName,
                totalIndexed = 0,
                addedCount = 0,
                updatedCount = 0,
                removedCount = 0,
                permissionRevoked = true
            )
        }

        folderDao.updatePermissionState(folderEntity.uri, true)

        val existingInFolder = trackDao.getAllTracksSnapshot()
            .filter { it.folderUri == folderEntity.uri }
            .associateBy { it.contentUri }
        val allTracksSnapshot = trackDao.getAllTracksSnapshot()
        val allExistingHashes = allTracksSnapshot
            .mapNotNull { t -> t.contentHash.takeIf { it.isNotBlank() }?.let { it to t.contentUri } }
            .toMap()
        val existingElsewhereByTitleKey = allTracksSnapshot
            .filter { it.folderUri != folderEntity.uri }
            .map { it.toDomain() }
            .groupBy { LibraryMetadataEngine.normalizeDeduplicationTitleKey(it.title) }

        val discoveredFiles = mutableListOf<DiscoveredSafAudio>()
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rootDocId.isNullOrBlank()) {
            folderDao.updatePermissionState(folderEntity.uri, false)
            return@withContext FolderScanResult(
                folderUri = folderEntity.uri,
                folderName = folderEntity.displayName,
                totalIndexed = 0,
                addedCount = 0,
                updatedCount = 0,
                removedCount = 0,
                permissionRevoked = true
            )
        }
        val queue = ArrayDeque<String>()
        val visitedDirs = HashSet<String>()
        queue.add(rootDocId)

        var scannedFilesCount = 0
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        while (queue.isNotEmpty()) {
            val currentDirId = queue.removeFirst()
            if (!visitedDirs.add(currentDirId)) continue

            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, currentDirId)
            try {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val docId = if (idIdx >= 0) cursor.getString(idIdx) ?: continue else continue
                    val name = if (nameIdx >= 0) cursor.getString(nameIdx).orEmpty() else ""
                    val mime = if (mimeIdx >= 0) cursor.getString(mimeIdx).orEmpty() else ""
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                    val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L

                    if (name.startsWith(".")) continue

                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                        queue.addLast(docId)
                    } else if (isSupportedAudio(name, mime)) {
                        scannedFilesCount++
                        val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                        discoveredFiles.add(
                            DiscoveredSafAudio(
                                uri = docUri,
                                displayName = name,
                                mimeType = normalizeMime(name, mime),
                                sizeBytes = size,
                                lastModifiedMs = lastMod
                            )
                        )
                        if (scannedFilesCount % 12 == 0) {
                            onProgress(
                                LibraryScanProgress(
                                    isScanning = true,
                                    currentFolderName = folderEntity.displayName,
                                    scannedFiles = scannedFilesCount,
                                    indexedTracks = existingInFolder.size
                                )
                            )
                        }
                    }
                }
                }
            } catch (_: SecurityException) {
                folderDao.updatePermissionState(folderEntity.uri, false)
                return@withContext FolderScanResult(
                    folderUri = folderEntity.uri,
                    folderName = folderEntity.displayName,
                    totalIndexed = existingInFolder.size,
                    addedCount = 0,
                    updatedCount = 0,
                    removedCount = 0,
                    permissionRevoked = true
                )
            } catch (_: Exception) {
                // Skip unreadable directory node gracefully
            }
        }

        val discoveredUriSet = discoveredFiles.map { it.uri.toString() }.toHashSet()
        val removedUris = existingInFolder.keys.filter { it !in discoveredUriSet }
        if (removedUris.isNotEmpty()) {
            removedUris.chunked(250).forEach { trackDao.deleteTracksByUris(it) }
        }

        val toInsert = mutableListOf<TrackEntity>()
        val toUpdate = mutableListOf<TrackEntity>()
        val seenUriInPass = HashSet<String>()

        for ((index, file) in discoveredFiles.withIndex()) {
            val uriStr = file.uri.toString()
            if (!seenUriInPass.add(uriStr)) continue

            val existing = existingInFolder[uriStr]
            if (existing != null &&
                existing.lastModifiedMs == file.lastModifiedMs &&
                existing.fileSizeBytes == file.sizeBytes &&
                LibraryMetadataEngine.hasUsableArtworkUri(existing.artworkUri)
            ) {
                continue
            }

            val usableExistingArt = existing?.artworkUri?.takeIf { LibraryMetadataEngine.hasUsableArtworkUri(it) }
            val extracted = metadataExtractor.extractTrackMetadata(
                uri = file.uri,
                displayName = file.displayName,
                mimeType = file.mimeType,
                fileSizeBytes = file.sizeBytes,
                lastModifiedMs = file.lastModifiedMs,
                folderUri = folderEntity.uri,
                folderName = folderEntity.displayName,
                existingArtworkUri = usableExistingArt
            )

            // Skip indexing duplicate file across folders/downloads if already indexed elsewhere
            val existingByHashUri = allExistingHashes[extracted.contentHash]
            val titleKey = LibraryMetadataEngine.normalizeDeduplicationTitleKey(extracted.title)
            val isDuplicateElsewhere = existingElsewhereByTitleKey[titleKey]?.any { other ->
                LibraryMetadataEngine.isSameTrackMetadata(extracted.title, extracted.artist, extracted.durationMs, other)
            } == true
            if (existing == null &&
                ((existingByHashUri != null && existingByHashUri != uriStr) || isDuplicateElsewhere)
            ) {
                continue
            }

            if (existing != null) {
                toUpdate.add(
                    extracted.copy(
                        id = existing.id,
                        playCount = existing.playCount,
                        lastPlayedAtMs = existing.lastPlayedAtMs,
                        isFavorite = existing.isFavorite,
                        bpm = existing.bpm,
                        energy = existing.energy,
                        musicalKey = existing.musicalKey,
                        introEndMs = existing.introEndMs,
                        outroStartMs = existing.outroStartMs
                    )
                )
            } else {
                toInsert.add(extracted)
            }

            if (index % 10 == 0) {
                onProgress(
                    LibraryScanProgress(
                        isScanning = true,
                        currentFolderName = folderEntity.displayName,
                        scannedFiles = scannedFilesCount,
                        indexedTracks = existingInFolder.size - removedUris.size + toInsert.size
                    )
                )
            }
        }

        if (toInsert.isNotEmpty()) {
            toInsert.chunked(100).forEach { trackDao.insertTracks(it) }
        }
        if (toUpdate.isNotEmpty()) {
            toUpdate.chunked(100).forEach { trackDao.updateTracks(it) }
        }

        val finalCount = trackDao.countTracksInFolder(folderEntity.uri)
        folderDao.updateScanStats(folderEntity.uri, finalCount, System.currentTimeMillis())

        FolderScanResult(
            folderUri = folderEntity.uri,
            folderName = folderEntity.displayName,
            totalIndexed = finalCount,
            addedCount = toInsert.size,
            updatedCount = toUpdate.size,
            removedCount = removedUris.size,
            permissionRevoked = false
        )
    }

    private data class DiscoveredSafAudio(
        val uri: Uri,
        val displayName: String,
        val mimeType: String,
        val sizeBytes: Long,
        val lastModifiedMs: Long
    )

    companion object {
        val SUPPORTED_EXTENSIONS = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "wma")

        private val SUPPORTED_MIME_PREFIXES = listOf("audio/")
        private val EXTRA_MIMES = setOf("application/ogg", "application/x-flac")

        fun isSupportedAudio(fileName: String, mimeType: String): Boolean {
            val ext = fileName.substringAfterLast('.', "").lowercase()
            if (ext in SUPPORTED_EXTENSIONS) return true
            val normalizedMime = mimeType.lowercase()
            return SUPPORTED_MIME_PREFIXES.any { normalizedMime.startsWith(it) } || normalizedMime in EXTRA_MIMES
        }

        fun normalizeMime(fileName: String, mimeType: String): String {
            if (mimeType.isNotBlank() && mimeType != "application/octet-stream") return mimeType
            return when (fileName.substringAfterLast('.', "").lowercase()) {
                "mp3" -> "audio/mpeg"
                "flac" -> "audio/flac"
                "wav" -> "audio/wav"
                "m4a" -> "audio/mp4"
                "aac" -> "audio/aac"
                "ogg" -> "audio/ogg"
                "opus" -> "audio/opus"
                "wma" -> "audio/x-ms-wma"
                else -> "audio/*"
            }
        }
    }
}
