package com.rexmusic.app.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.domain.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.util.Collections
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Custom Media3 BitmapLoader that reliably resolves file://, content://, embedded audio art
 * (via MediaMetadataRetriever, jaudiotagger, and Android Q+ ContentResolver thumbnails),
 * sibling album fallback art, and https:// cover art into bounded Bitmaps and compact JPEG bytes
 * for system notifications, lock screen controllers, and Android Auto without exceeding Binder limits.
 */
@UnstableApi
@Singleton
class RexBitmapLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val metadataExtractor: AudioMetadataExtractor
) : BitmapLoader {

    constructor(context: Context, okHttpClient: OkHttpClient) : this(
        context = context,
        okHttpClient = okHttpClient,
        metadataExtractor = AudioMetadataExtractor(context)
    )

    private data class TrackArtworkFallback(
        val contentUri: String,
        val extensionHint: String,
        val mimeType: String,
        val fileSizeBytes: Long,
        val siblingAlbumArtUri: String?
    )

    data class LoadedArtwork(
        val sessionBytes: ByteArray,
        val rawBytesForCache: ByteArray? = null,
        val shouldPersistHealedArtwork: Boolean = false,
        val siblingArtUriUsed: String? = null
    )

    private val executor: ListeningExecutorService =
        MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2))

    private val artworkFallbacks: MutableMap<String, TrackArtworkFallback> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, TrackArtworkFallback>(64, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TrackArtworkFallback>?): Boolean =
                    size > 128
            }
        )

    fun registerTrackArtworkFallback(track: Track, fallbackAlbumArtUri: String? = null) {
        val artUri = track.artworkUri?.trim()?.takeIf { it.isNotBlank() } ?: return
        artworkFallbacks[artUri] = TrackArtworkFallback(
            contentUri = track.contentUri,
            extensionHint = track.title,
            mimeType = track.mimeType,
            fileSizeBytes = track.fileSizeBytes,
            siblingAlbumArtUri = fallbackAlbumArtUri?.trim()?.takeIf { it.isNotBlank() && it != artUri }
        )
    }

    override fun supportsMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/", ignoreCase = true)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> {
            decodeBoundedBitmap(data, MAX_NOTIFICATION_DIM)
                ?: throw IllegalArgumentException("Unable to decode image byte array")
        }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> {
            val primaryBytes = loadRawBytesFromUri(uri)?.takeIf { isValidImageHeader(it) }
            val resolvedBytes = primaryBytes ?: run {
                val fb = artworkFallbacks[uri.toString()]
                if (fb != null) {
                    extractValidEmbeddedBytes(
                        audioUri = Uri.parse(fb.contentUri),
                        extensionHint = fb.extensionHint,
                        mimeType = fb.mimeType,
                        fileSizeBytes = fb.fileSizeBytes
                    ) ?: fb.siblingAlbumArtUri?.let { sibling ->
                        loadRawBytesFromUri(Uri.parse(sibling))?.takeIf { isValidImageHeader(it) }
                    }
                } else null
            }
            val decoded = resolvedBytes?.let { decodeBoundedBitmap(it, MAX_NOTIFICATION_DIM) }
            decoded ?: throw IllegalStateException("Unable to load bitmap for uri=$uri")
        }

    suspend fun loadArtworkBytesForTrack(
        track: Track,
        fallbackAlbumArtUri: String? = null
    ): ByteArray? = loadArtworkResultForTrack(track, fallbackAlbumArtUri)?.sessionBytes

    suspend fun loadArtworkResultForTrack(
        track: Track,
        fallbackAlbumArtUri: String? = null
    ): LoadedArtwork? = withContext(Dispatchers.IO) {
        registerTrackArtworkFallback(track, fallbackAlbumArtUri)

        val primaryUri = track.artworkUri?.trim()?.takeIf { it.isNotBlank() }
        val primaryRaw = primaryUri?.let { artStr ->
            loadRawBytesFromUri(Uri.parse(artStr))?.takeIf { isValidImageHeader(it) }
        }
        if (primaryRaw != null) {
            val compressed = compressForMediaSession(primaryRaw) ?: return@withContext null
            val shouldUpgradeLegacyProvider = primaryUri.startsWith(MEDIASTORE_ALBUMART_PREFIX, ignoreCase = true)
            return@withContext LoadedArtwork(
                sessionBytes = compressed,
                rawBytesForCache = if (shouldUpgradeLegacyProvider) primaryRaw else null,
                shouldPersistHealedArtwork = shouldUpgradeLegacyProvider
            )
        }

        val embeddedRaw = extractValidEmbeddedBytes(
            audioUri = Uri.parse(track.contentUri),
            extensionHint = track.title,
            mimeType = track.mimeType,
            fileSizeBytes = track.fileSizeBytes
        )
        if (embeddedRaw != null) {
            val compressed = compressForMediaSession(embeddedRaw) ?: return@withContext null
            val shouldHealLocalOrMissing = primaryUri == null || !primaryUri.startsWith("http", ignoreCase = true)
            return@withContext LoadedArtwork(
                sessionBytes = compressed,
                rawBytesForCache = if (shouldHealLocalOrMissing) embeddedRaw else null,
                shouldPersistHealedArtwork = shouldHealLocalOrMissing
            )
        }

        val siblingUri = fallbackAlbumArtUri?.trim()?.takeIf { it.isNotBlank() && it != primaryUri }
        val siblingRaw = siblingUri?.let {
            loadRawBytesFromUri(Uri.parse(it))?.takeIf { bytes -> isValidImageHeader(bytes) }
        }
        if (siblingRaw != null) {
            val compressed = compressForMediaSession(siblingRaw) ?: return@withContext null
            val shouldHealLocalOrMissing = primaryUri == null || !primaryUri.startsWith("http", ignoreCase = true)
            return@withContext LoadedArtwork(
                sessionBytes = compressed,
                rawBytesForCache = if (shouldHealLocalOrMissing) siblingRaw else null,
                shouldPersistHealedArtwork = shouldHealLocalOrMissing,
                siblingArtUriUsed = siblingUri
            )
        }

        null
    }

    private fun extractValidEmbeddedBytes(
        audioUri: Uri,
        extensionHint: String,
        mimeType: String,
        fileSizeBytes: Long
    ): ByteArray? = metadataExtractor.extractEmbeddedArtworkBytes(
        uri = audioUri,
        extensionHint = extensionHint,
        mimeType = mimeType,
        fileSizeBytes = fileSizeBytes
    )?.takeIf { isValidImageHeader(it) }

    private fun loadRawBytesFromUri(uri: Uri): ByteArray? {
        return when (uri.scheme?.lowercase()) {
            "file", null -> {
                val file = resolveLocalFile(uri) ?: return null
                if (file.exists() && file.canRead() && file.length() > 0L) {
                    runCatching { file.readBytes() }.getOrNull()
                } else null
            }
            "http", "https" -> {
                runCatching {
                    val req = Request.Builder()
                        .url(uri.toString())
                        .header("User-Agent", "RexMusic-Android/1.0")
                        .build()
                    okHttpClient.newCall(req).execute().use { resp ->
                        if (resp.isSuccessful) resp.body.bytes() else null
                    }
                }.getOrNull()
            }
            "content", "android.resource" -> {
                val streamBytes = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }.getOrNull()
                if (streamBytes != null && isValidImageHeader(streamBytes)) {
                    streamBytes
                } else {
                    metadataExtractor.extractContentThumbnailBytes(uri, MAX_NOTIFICATION_DIM)
                        ?.takeIf { isValidImageHeader(it) }
                        ?: metadataExtractor.extractEmbeddedArtworkBytes(uri)
                            ?.takeIf { isValidImageHeader(it) }
                }
            }
            else -> runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
        }
    }

    private fun resolveLocalFile(uri: Uri): File? {
        if (uri.scheme.equals("file", ignoreCase = true)) {
            runCatching { File(URI(uri.toString())) }.getOrNull()
                ?.takeIf { it.exists() }
                ?.let { return it }
            uri.path?.let(::File)?.takeIf { it.exists() }?.let { return it }
            val stripped = uri.toString().removePrefix("file://").removePrefix("file:")
            runCatching { File(Uri.decode(stripped)) }.getOrNull()
                ?.takeIf { it.exists() }
                ?.let { return it }
            return uri.path?.let(::File)
        }
        return uri.path?.let(::File)
    }

    private fun isValidImageHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 8 || !hasImageMagicSignature(bytes)) return false
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        return opts.outWidth > 0 && opts.outHeight > 0
    }

    private fun hasImageMagicSignature(bytes: ByteArray): Boolean {
        if (bytes.size < 8) return false
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        // JPEG: FF D8 FF
        if (b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF) return true
        // PNG: 89 50 4E 47
        if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return true
        // BMP: BM
        if (b0 == 0x42 && b1 == 0x4D) return true
        // GIF: GIF8
        if (b0 == 0x47 && b1 == 0x49 && b2 == 0x46 && b3 == 0x38) return true
        // WEBP: RIFF....WEBP
        if (bytes.size >= 12 &&
            b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46 &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        ) return true
        // ISOBMFF (AVIF / HEIC): ....ftyp
        if (bytes.size >= 12 &&
            bytes[4] == 'f'.code.toByte() && bytes[5] == 't'.code.toByte() &&
            bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
        ) return true
        return false
    }

    private fun decodeBoundedBitmap(bytes: ByteArray, maxDim: Int): Bitmap? {
        if (bytes.isEmpty()) return null
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null

        var sampleSize = 1
        while (boundsOpts.outWidth / sampleSize > maxDim * 2 || boundsOpts.outHeight / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        if (decoded.width <= maxDim && decoded.height <= maxDim) return decoded

        val scale = maxDim.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
        val w = (decoded.width * scale).toInt().coerceAtLeast(1)
        val h = (decoded.height * scale).toInt().coerceAtLeast(1)
        val scaled = Bitmap.createScaledBitmap(decoded, w, h, true)
        if (scaled != decoded) decoded.recycle()
        return scaled
    }

    internal fun compressForMediaSession(rawBytes: ByteArray): ByteArray? {
        val attempts = arrayOf(
            MAX_SESSION_ART_DIM to 86,
            MAX_SESSION_ART_DIM to 74,
            384 to 72,
            256 to 66,
            256 to 52
        )
        var lastResult: ByteArray? = null
        for ((maxDim, quality) in attempts) {
            val bmp = decodeBoundedBitmap(rawBytes, maxDim) ?: return null
            try {
                val out = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
                val encoded = out.toByteArray().takeIf { it.isNotEmpty() } ?: continue
                lastResult = encoded
                if (encoded.size <= MAX_SESSION_ART_BYTES) {
                    return encoded
                }
            } finally {
                bmp.recycle()
            }
        }
        return lastResult
    }

    companion object {
        private const val MAX_NOTIFICATION_DIM = 768
        private const val MAX_SESSION_ART_DIM = 512
        internal const val MAX_SESSION_ART_BYTES = 95_000
        private const val MEDIASTORE_ALBUMART_PREFIX = "content://media/external/audio/albumart"
    }
}
