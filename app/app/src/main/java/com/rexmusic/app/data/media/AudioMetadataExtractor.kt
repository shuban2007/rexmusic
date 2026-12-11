package com.rexmusic.app.data.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.Size
import android.webkit.MimeTypeMap
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URI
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
        val ext = resolveAudioExtension(mimeType = mimeType, displayName = displayName, uri = uri)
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
        if (resolvedArtworkUri == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            extractContentThumbnailBytes(uri)?.let { thumbBytes ->
                resolvedArtworkUri = saveArtworkBytes(thumbBytes, album, artist)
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
        val ext = resolveAudioExtension(displayName = extensionHint, uri = uri)
            .ifBlank { extensionHint.lowercase() }
        if (ext !in JAUDIOTAGGER_EXTENSIONS) return null
        return runCatching {
            val tempFile = File.createTempFile("rex_lyr_", ".$ext", context.cacheDir)
            try {
                openUriInputStream(uri)?.use { input ->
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
            openUriInputStream(uri)?.use { input ->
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

    /**
     * Resolves embedded artwork bytes from an audio URI using MediaMetadataRetriever,
     * jaudiotagger (needed for FLAC/OGG/ID3 variants where MediaMetadataRetriever returns null),
     * and Android Q+ ContentResolver thumbnails.
     */
    fun extractEmbeddedArtworkBytes(
        uri: Uri,
        extensionHint: String = "",
        mimeType: String = "",
        fileSizeBytes: Long = 0L
    ): ByteArray? {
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
            return embedded
        }

        val resolvedExt = resolveAudioExtension(mimeType = mimeType, displayName = extensionHint, uri = uri)
        val withinTagLimit = fileSizeBytes <= 0L || fileSizeBytes <= MAX_TAGGER_FILE_BYTES
        if (resolvedExt in JAUDIOTAGGER_EXTENSIONS && withinTagLimit) {
            val tagArt = runCatching { extractWithJAudioTagger(uri, resolvedExt)?.artworkBytes }.getOrNull()
            if (tagArt != null && tagArt.isNotEmpty()) {
                return tagArt
            }
        }

        return extractContentThumbnailBytes(uri)
    }

    fun extractContentThumbnailBytes(uri: Uri, sizePx: Int = 512): ByteArray? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "content") return null
        return runCatching {
            val bmp = context.contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)
            try {
                ByteArrayOutputStream().use { out ->
                    if (bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)) {
                        out.toByteArray().takeIf { it.isNotEmpty() }
                    } else null
                }
            } finally {
                bmp.recycle()
            }
        }.getOrNull()
    }

    fun extractAndCacheArtworkOnly(
        uri: Uri,
        displayName: String,
        album: String,
        artist: String,
        fileSizeBytes: Long,
        mimeType: String = ""
    ): String? {
        val bytes = extractEmbeddedArtworkBytes(
            uri = uri,
            extensionHint = displayName,
            mimeType = mimeType,
            fileSizeBytes = fileSizeBytes
        ) ?: return null
        return saveArtworkBytes(bytes, album, artist)
    }

    private fun openUriInputStream(uri: Uri): InputStream? {
        return when (uri.scheme?.lowercase()) {
            "file" -> {
                val direct = runCatching { File(URI(uri.toString())) }.getOrNull()
                    ?: uri.path?.let(::File)
                if (direct != null && direct.exists() && direct.canRead()) {
                    runCatching { FileInputStream(direct) }.getOrNull()
                } else {
                    runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
                }
            }
            null -> {
                val direct = uri.path?.let(::File)
                if (direct != null && direct.exists() && direct.canRead()) {
                    runCatching { FileInputStream(direct) }.getOrNull()
                } else null
            }
            else -> runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
        }
    }

    fun resolveAudioExtension(
        mimeType: String? = null,
        displayName: String? = null,
        uri: Uri? = null
    ): String {
        val rawHint = displayName.orEmpty().trim()
        val extFromName = when {
            '.' in rawHint -> rawHint.substringAfterLast('.', "").lowercase()
            rawHint.isNotBlank() && '/' !in rawHint -> rawHint.lowercase()
            else -> ""
        }
        if (extFromName in JAUDIOTAGGER_EXTENSIONS) return extFromName

        val mime = (mimeType?.takeIf { it.isNotBlank() }
            ?: uri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() })
            ?.lowercase()
            .orEmpty()
        val mappedMime = when {
            mime == "audio/mpeg" || mime == "audio/mp3" || mime.endsWith("/mpeg") -> "mp3"
            mime == "audio/flac" || mime == "audio/x-flac" || mime.endsWith("/x-flac") -> "flac"
            mime == "audio/mp4" || mime == "audio/m4a" || mime == "audio/x-m4a" || mime == "audio/aac" -> "m4a"
            mime == "audio/ogg" || mime == "audio/vorbis" || mime == "application/ogg" -> "ogg"
            mime == "audio/wav" || mime == "audio/x-wav" || mime == "audio/wave" -> "wav"
            mime.isNotBlank() -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)?.lowercase().orEmpty()
            else -> ""
        }
        if (mappedMime in JAUDIOTAGGER_EXTENSIONS) return mappedMime

        val uriExt = uri?.lastPathSegment?.substringAfterLast('.', "")?.lowercase().orEmpty()
        if (uriExt in JAUDIOTAGGER_EXTENSIONS) return uriExt

        return mappedMime.ifBlank { extFromName }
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
        private const val MAX_TAGGER_FILE_BYTES = 120L * 1024L * 1024L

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
