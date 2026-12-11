package com.rexmusic.app.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.media3.common.util.BitmapLoader
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.ListeningExecutorService
import com.google.common.util.concurrent.MoreExecutors
import com.rexmusic.app.domain.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Custom Media3 BitmapLoader that reliably resolves file://, content://, embedded audio art,
 * and https:// cover art into bounded Bitmaps and compact JPEG bytes for system notifications,
 * lock screen controllers, and Android Auto without exceeding Binder transaction limits.
 */
@UnstableApi
@Singleton
class RexBitmapLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) : BitmapLoader {

    private val executor: ListeningExecutorService =
        MoreExecutors.listeningDecorator(Executors.newFixedThreadPool(2))

    override fun supportsMimeType(mimeType: String): Boolean =
        mimeType.startsWith("image/", ignoreCase = true)

    override fun decodeBitmap(data: ByteArray): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> {
            decodeBoundedBitmap(data, MAX_NOTIFICATION_DIM)
                ?: throw IllegalArgumentException("Unable to decode image byte array")
        }

    override fun loadBitmap(uri: Uri): ListenableFuture<Bitmap> =
        executor.submit<Bitmap> {
            val bytes = loadRawBytesFromUri(uri)
            val decoded = bytes?.let { decodeBoundedBitmap(it, MAX_NOTIFICATION_DIM) }
            decoded ?: throw IllegalStateException("Unable to load bitmap for uri=$uri")
        }

    suspend fun loadArtworkBytesForTrack(track: Track): ByteArray? = withContext(Dispatchers.IO) {
        val raw = track.artworkUri?.takeIf { it.isNotBlank() }?.let { artStr ->
            loadRawBytesFromUri(Uri.parse(artStr))
        } ?: extractEmbeddedBytes(Uri.parse(track.contentUri))
        raw ?: return@withContext null
        compressForMediaSession(raw)
    }

    private fun loadRawBytesFromUri(uri: Uri): ByteArray? {
        return when (uri.scheme?.lowercase()) {
            "file", null -> {
                val file = File(uri.path ?: return null)
                if (file.exists() && file.canRead()) {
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
                        if (resp.isSuccessful) resp.body?.bytes() else null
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
                    extractEmbeddedBytes(uri)
                }
            }
            else -> runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
        }
    }

    private fun extractEmbeddedBytes(contentUri: Uri): ByteArray? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, contentUri)
            retriever.embeddedPicture
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun isValidImageHeader(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        return opts.outWidth > 0 && opts.outHeight > 0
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

    private fun compressForMediaSession(rawBytes: ByteArray): ByteArray? {
        val bmp = decodeBoundedBitmap(rawBytes, MAX_SESSION_ART_DIM) ?: return null
        return try {
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
            out.toByteArray().takeIf { it.isNotEmpty() }
        } finally {
            bmp.recycle()
        }
    }

    companion object {
        private const val MAX_NOTIFICATION_DIM = 768
        private const val MAX_SESSION_ART_DIM = 512
    }
}
