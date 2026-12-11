package com.rexmusic.app.data.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AudioMetadataExtractor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val artworkCacheDir: File by lazy {
        File(context.filesDir, "artwork_cache").apply { mkdirs() }
    }

    fun extractTrackMetadata(
        uri: Uri,
        displayName: String,
        mimeType: String,
        fileSizeBytes: Long,
        lastModifiedMs: Long,
        folderUri: String?,
        folderName: String,
        existingArtworkUri: String? = null
    ): TrackEntity {
        val rawName = displayName.substringBeforeLast('.').ifBlank { "Unknown Track" }
        val splitArtistTitle = rawName.split(" - ", limit = 2)
        val parsedFileArtist = if (splitArtistTitle.size == 2 && splitArtistTitle[0].isNotBlank() && splitArtistTitle[1].isNotBlank()) {
            splitArtistTitle[0].trim()
        } else null
        val parsedFileTitle = if (parsedFileArtist != null) splitArtistTitle[1].trim() else rawName
        val fallbackTitle = parsedFileTitle
        var title = fallbackTitle
        var artist = parsedFileArtist ?: "Unknown Artist"
        val cleanFolderAlbum = folderName.trim().takeUnless {
            it.isBlank() || it.startsWith("SpotiDown", ignoreCase = true)
        }
        var album = cleanFolderAlbum ?: "RexMusic Downloads"
        var albumArtist = ""
        var durationMs = 0L
        var trackNumber = 0
        var discNumber = 1
        var year = 0
        var genre = ""
        var resolvedArtworkUri: String? = existingArtworkUri

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val mmrTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()?.takeIf { it.isNotEmpty() }
            if (mmrTitle != null) {
                title = mmrTitle
            }
            val mmrArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("<unknown>", ignoreCase = true) }
            if (mmrArtist != null) {
                artist = mmrArtist
            }
            album = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.trim()?.takeIf { it.isNotEmpty() && !it.equals("<unknown>", ignoreCase = true) } ?: album
            albumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                ?.trim().orEmpty()
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            trackNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                ?.substringBefore('/')?.trim()?.toIntOrNull() ?: 0
            discNumber = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                ?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 1
            year = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                ?.take(4)?.toIntOrNull() ?: 0
            genre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                ?.trim().orEmpty()

            if (resolvedArtworkUri == null) {
                val embedded = retriever.embeddedPicture
                if (embedded != null && embedded.isNotEmpty()) {
                    resolvedArtworkUri = saveArtworkBytes(embedded, album, artist)
                }
            }
        } catch (_: Exception) {
            // Safely continue with jaudiotagger / fallback filename tags
        } finally {
            runCatching { retriever.release() }
        }

        // Enrich missing tags via jaudiotagger when format is supported and file isn't overly huge
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val isGenericTitle = title == fallbackTitle || title == rawName
        val isGenericArtist = artist == "Unknown Artist" || artist == parsedFileArtist
        val isGenericAlbum = album == folderName || album == "Unknown Album" || album == "RexMusic Downloads"
        val needsDeepTags = isGenericTitle || isGenericArtist || isGenericAlbum || genre.isBlank() || year == 0 || resolvedArtworkUri == null
        if (needsDeepTags && ext in JAUDIOTAGGER_EXTENSIONS && fileSizeBytes in 1L..(120L * 1024L * 1024L)) {
            runCatching {
                extractWithJAudioTagger(uri, ext)?.let { parsed ->
                    if (isGenericTitle && !parsed.title.isNullOrBlank()) title = parsed.title
                    if (isGenericArtist && !parsed.artist.isNullOrBlank()) artist = parsed.artist
                    if (isGenericAlbum && !parsed.album.isNullOrBlank()) album = parsed.album
                    if (albumArtist.isBlank() && !parsed.albumArtist.isNullOrBlank()) albumArtist = parsed.albumArtist
                    if (genre.isBlank() && !parsed.genre.isNullOrBlank()) genre = parsed.genre
                    if (year == 0 && parsed.year > 0) year = parsed.year
                    if (trackNumber == 0 && parsed.trackNumber > 0) trackNumber = parsed.trackNumber
                    if (discNumber <= 1 && parsed.discNumber > 1) discNumber = parsed.discNumber
                    if (durationMs <= 0L && parsed.durationMs > 0L) durationMs = parsed.durationMs
                    if (resolvedArtworkUri == null && parsed.artworkBytes != null) {
                        resolvedArtworkUri = saveArtworkBytes(parsed.artworkBytes, album, artist)
                    }
                }
            }
        }

        if (albumArtist.isBlank()) {
            albumArtist = LibraryMetadataEngine.extractPrimaryArtist(artist, "")
        }

        val contentHash = computeContentHash(title, artist, durationMs, fileSizeBytes)
        return TrackEntity(
            contentUri = uri.toString(),
            title = title,
            artist = artist,
            album = album,
            albumArtist = albumArtist,
            durationMs = durationMs,
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre,
            artworkUri = resolvedArtworkUri,
            mimeType = mimeType,
            fileSizeBytes = fileSizeBytes,
            folderUri = folderUri,
            folderName = folderName,
            dateAddedSec = (lastModifiedMs / 1000L).coerceAtLeast(System.currentTimeMillis() / 1000L),
            lastModifiedMs = lastModifiedMs,
            contentHash = contentHash
        )
    }

    fun extractEmbeddedLyrics(uri: Uri, extensionHint: String): String? {
        val ext = extensionHint.lowercase()
        if (ext !in JAUDIOTAGGER_EXTENSIONS) return null
        return runCatching {
            val tempFile = File.createTempFile("rex_lyr_", ".$ext", context.cacheDir)
            try {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(tempFile).use { output -> input.copyTo(output) }
                } ?: return null
                val audioFile = AudioFileIO.read(tempFile)
                audioFile.tag?.getFirst(FieldKey.LYRICS)?.trim()?.takeIf { it.isNotEmpty() }
            } finally {
                tempFile.delete()
            }
        }.getOrNull()
    }

    private fun extractWithJAudioTagger(uri: Uri, ext: String): JAudioParsed? {
        val tempFile = File.createTempFile("rex_tag_", ".$ext", context.cacheDir)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            } ?: return null
            val audioFile = AudioFileIO.read(tempFile)
            val tag = audioFile.tag
            val header = audioFile.audioHeader
            JAudioParsed(
                title = tag?.getFirst(FieldKey.TITLE)?.trim(),
                artist = tag?.getFirst(FieldKey.ARTIST)?.trim(),
                album = tag?.getFirst(FieldKey.ALBUM)?.trim(),
                albumArtist = tag?.getFirst(FieldKey.ALBUM_ARTIST)?.trim(),
                genre = tag?.getFirst(FieldKey.GENRE)?.trim(),
                year = tag?.getFirst(FieldKey.YEAR)?.take(4)?.toIntOrNull() ?: 0,
                trackNumber = tag?.getFirst(FieldKey.TRACK)?.substringBefore('/')?.trim()?.toIntOrNull() ?: 0,
                discNumber = tag?.getFirst(FieldKey.DISC_NO)?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 } ?: 1,
                durationMs = (header?.trackLength ?: 0) * 1000L,
                artworkBytes = tag?.firstArtwork?.binaryData
            )
        } finally {
            tempFile.delete()
        }
    }

    fun extractAndCacheArtworkOnly(
        uri: Uri,
        displayName: String,
        album: String,
        artist: String,
        fileSizeBytes: Long
    ): String? {
        val retriever = MediaMetadataRetriever()
        var embedded: ByteArray? = null
        try {
            retriever.setDataSource(context, uri)
            embedded = retriever.embeddedPicture
        } catch (_: Exception) {
            embedded = null
        } finally {
            runCatching { retriever.release() }
        }
        if (embedded != null && embedded.isNotEmpty()) {
            return saveArtworkBytes(embedded, album, artist)
        }
        val ext = displayName.substringAfterLast('.', "").lowercase()
        if (ext in JAUDIOTAGGER_EXTENSIONS && fileSizeBytes in 1L..(120L * 1024L * 1024L)) {
            val tagArt = runCatching { extractWithJAudioTagger(uri, ext)?.artworkBytes }.getOrNull()
            if (tagArt != null && tagArt.isNotEmpty()) {
                return saveArtworkBytes(tagArt, album, artist)
            }
        }
        return null
    }

    fun saveArtworkBytes(bytes: ByteArray, album: String, artist: String): String? {
        if (bytes.isEmpty()) return null
        return runCatching {
            val digest = sha256Hex("${album.lowercase()}|${artist.lowercase()}|${bytes.size}")
            val file = File(artworkCacheDir, "$digest.jpg")
            if (!file.exists()) {
                FileOutputStream(file).use { it.write(bytes) }
            }
            Uri.fromFile(file).toString()
        }.getOrNull()
    }

    private data class JAudioParsed(
        val title: String?,
        val artist: String?,
        val album: String?,
        val albumArtist: String?,
        val genre: String?,
        val year: Int,
        val trackNumber: Int,
        val discNumber: Int,
        val durationMs: Long,
        val artworkBytes: ByteArray?
    )

    companion object {
        private val JAUDIOTAGGER_EXTENSIONS = setOf("mp3", "flac", "m4a", "mp4", "ogg", "wav")

        fun computeContentHash(
            title: String,
            artist: String,
            durationMs: Long,
            fileSizeBytes: Long
        ): String {
            val normalizedTitle = title.lowercase().replace(Regex("[^a-z0-9]"), "")
            val normalizedArtist = artist.lowercase().replace(Regex("[^a-z0-9]"), "")
            val durationBucket = durationMs / 1000L
            return sha256Hex("$normalizedTitle|$normalizedArtist|$durationBucket|$fileSizeBytes")
        }

        fun sha256Hex(input: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray())
            return digest.joinToString("") { "%02x".format(it) }.take(32)
        }
    }
}
