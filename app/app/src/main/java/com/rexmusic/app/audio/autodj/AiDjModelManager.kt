package com.rexmusic.app.audio.autodj

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

enum class AiDjPackStatus {
    NOT_INSTALLED,
    DOWNLOADING,
    VERIFYING,
    INSTALLED,
    ERROR
}

data class AiDjPackState(
    val status: AiDjPackStatus = AiDjPackStatus.NOT_INSTALLED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = AiDjModelManager.EXPECTED_SIZE_BYTES,
    val modelVersion: String = AiDjModelManager.PACK_VERSION,
    val errorMessage: String? = null
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f

    val isReady: Boolean
        get() = status == AiDjPackStatus.INSTALLED
}

/**
 * Downloads, verifies (SHA-256), and manages the optional on-device AI Party DJ neural stem
 * separation pack directly from RexMusic's official GitHub Release without leaving the app.
 *
 * Uses `Accept-Encoding: identity` + `Cache-Control: no-cache, no-transform` to prevent
 * middlebox/carrier compression corruption, automatically falls back to HTTP/1.1 resumable
 * 4 MB `Range` chunks if the first streaming pass truncates or mismatches, and computes
 * SHA-256 directly from the completed file on disk.
 */
@Singleton
class AiDjModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    private val downloadGeneration = AtomicLong(0L)

    private val packDir: File by lazy {
        File(context.filesDir, "ai_dj_pack").apply { mkdirs() }
    }
    val modelFile: File by lazy { File(packDir, MODEL_FILE_NAME) }
    private val tempFile: File by lazy { File(packDir, "$MODEL_FILE_NAME.part") }

    private val _state = MutableStateFlow(computeInitialState())
    val state: StateFlow<AiDjPackState> = _state.asStateFlow()

    val isPackInstalled: Boolean
        get() = _state.value.isReady && modelFile.exists() && modelFile.length() == EXPECTED_SIZE_BYTES

    private fun computeInitialState(): AiDjPackState {
        return if (modelFile.exists() && modelFile.length() == EXPECTED_SIZE_BYTES) {
            AiDjPackState(
                status = AiDjPackStatus.INSTALLED,
                downloadedBytes = modelFile.length(),
                totalBytes = EXPECTED_SIZE_BYTES
            )
        } else {
            AiDjPackState(status = AiDjPackStatus.NOT_INSTALLED)
        }
    }

    fun startDownloadFromGitHub() {
        if (downloadJob?.isActive == true) return
        val myGen = downloadGeneration.incrementAndGet()
        downloadJob = scope.launch {
            _state.value = AiDjPackState(
                status = AiDjPackStatus.DOWNLOADING,
                downloadedBytes = 0L,
                totalBytes = EXPECTED_SIZE_BYTES
            )
            try {
                downloadAndVerify(
                    url = GITHUB_PACK_DOWNLOAD_URL,
                    expectedSize = EXPECTED_SIZE_BYTES,
                    expectedSha256 = EXPECTED_SHA256,
                    targetFile = modelFile,
                    partFile = tempFile,
                    onProgress = { read, total ->
                        if (downloadGeneration.get() == myGen) {
                            _state.value = AiDjPackState(
                                status = AiDjPackStatus.DOWNLOADING,
                                downloadedBytes = read,
                                totalBytes = total
                            )
                        }
                    },
                    onVerifying = { total ->
                        if (downloadGeneration.get() == myGen) {
                            _state.value = AiDjPackState(
                                status = AiDjPackStatus.VERIFYING,
                                downloadedBytes = total,
                                totalBytes = total
                            )
                        }
                    }
                )
                if (downloadGeneration.get() == myGen) {
                    _state.value = AiDjPackState(
                        status = AiDjPackStatus.INSTALLED,
                        downloadedBytes = modelFile.length(),
                        totalBytes = modelFile.length()
                    )
                }
            } catch (ce: CancellationException) {
                if (downloadGeneration.get() == myGen) {
                    runCatching { tempFile.delete() }
                    _state.value = computeInitialState()
                }
                throw ce
            } catch (t: Throwable) {
                if (downloadGeneration.get() == myGen) {
                    runCatching { tempFile.delete() }
                    _state.value = AiDjPackState(
                        status = AiDjPackStatus.ERROR,
                        downloadedBytes = 0L,
                        totalBytes = EXPECTED_SIZE_BYTES,
                        errorMessage = t.message ?: "Download failed. Check your internet connection."
                    )
                }
            }
        }
    }

    internal fun downloadAndVerify(
        url: String,
        expectedSize: Long,
        expectedSha256: String,
        targetFile: File,
        partFile: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        onVerifying: (Long) -> Unit = {}
    ): File {
        var lastError: String? = null

        // Attempt 1: fast streaming download with anti-compression/anti-transform headers
        val streamClient = okHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()

        val attempt1Result = runCatching {
            if (partFile.exists()) partFile.delete()
            downloadSingleStream(streamClient, url, expectedSize, partFile, onProgress)
            onVerifying(partFile.length())
            verifyFileIntegrity(partFile, expectedSize, expectedSha256, "Stream pass")
        }
        if (attempt1Result.isSuccess) {
            return promoteVerifiedFile(partFile, targetFile)
        } else {
            val ex = attempt1Result.exceptionOrNull()
            if (ex is CancellationException) throw ex
            lastError = ex?.message
        }

        // Attempt 2: HTTP/1.1 resumable chunked Range download (survives carrier/Wi-Fi resets & HTTP/2 glitches)
        val http1Client = okHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .protocols(listOf(Protocol.HTTP_1_1))
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .build()

        val attempt2Result = runCatching {
            if (partFile.exists()) partFile.delete()
            downloadChunkedRange(http1Client, url, expectedSize, partFile, onProgress)
            onVerifying(partFile.length())
            verifyFileIntegrity(partFile, expectedSize, expectedSha256, "Chunked HTTP/1.1 pass")
        }
        if (attempt2Result.isSuccess) {
            return promoteVerifiedFile(partFile, targetFile)
        } else {
            val ex = attempt2Result.exceptionOrNull()
            if (ex is CancellationException) throw ex
            runCatching { partFile.delete() }
            val detail = ex?.message ?: lastError ?: "Download failed."
            error(detail)
        }
    }

    private fun downloadSingleStream(
        client: OkHttpClient,
        url: String,
        expectedSize: Long,
        partFile: File,
        onProgress: (Long, Long) -> Unit
    ) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "RexMusic-Android-AiDj")
            .header("Accept", "application/octet-stream, */*")
            .header("Accept-Encoding", "identity")
            .header("Cache-Control", "no-cache, no-transform")
            .build()

        var bytesReadTotal = 0L
        var lastEmitAtMs = 0L
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("GitHub download returned HTTP ${resp.code}. Check your connection and retry.")
            }
            val ct = resp.header("Content-Type").orEmpty().lowercase()
            if ("text/html" in ct || "application/json" in ct) {
                error("Network returned unexpected page ($ct) instead of the AI pack. Disable captive portal/VPN or retry on mobile data.")
            }
            val total = resp.body.contentLength().takeIf { it > 0L } ?: expectedSize
            resp.body.byteStream().use { input ->
                partFile.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        if (read == 0) continue
                        output.write(buf, 0, read)
                        bytesReadTotal += read
                        val now = System.currentTimeMillis()
                        if (now - lastEmitAtMs >= 120L || bytesReadTotal >= total) {
                            lastEmitAtMs = now
                            onProgress(bytesReadTotal, total)
                        }
                    }
                    output.flush()
                    runCatching { output.fd.sync() }
                }
            }
        }
        if (bytesReadTotal != expectedSize) {
            error("Incomplete download ($bytesReadTotal / $expectedSize bytes).")
        }
    }

    private fun downloadChunkedRange(
        client: OkHttpClient,
        url: String,
        expectedSize: Long,
        partFile: File,
        onProgress: (Long, Long) -> Unit
    ) {
        val chunkSize = 4L * 1024L * 1024L // 4 MB chunks
        var offset = 0L
        var lastEmitAtMs = 0L
        RandomAccessFile(partFile, "rw").use { raf ->
            raf.setLength(0L)
            while (offset < expectedSize) {
                val end = minOf(offset + chunkSize - 1L, expectedSize - 1L)
                val expectedChunkLen = end - offset + 1L
                var chunkSucceeded = false
                var chunkError: String? = null
                for (retry in 0 until 3) {
                    val req = Request.Builder()
                        .url(url)
                        .header("User-Agent", "RexMusic-Android-AiDj")
                        .header("Accept", "application/octet-stream, */*")
                        .header("Accept-Encoding", "identity")
                        .header("Cache-Control", "no-cache, no-transform")
                        .header("Range", "bytes=$offset-$end")
                        .build()
                    val res = runCatching {
                        client.newCall(req).execute().use { resp ->
                            if (resp.code != 206 && resp.code != 200) {
                                error("Chunk HTTP ${resp.code} at $offset-$end")
                            }
                            val ct = resp.header("Content-Type").orEmpty().lowercase()
                            if ("text/html" in ct || "application/json" in ct) {
                                error("Network returned unexpected page ($ct) at bytes $offset-$end.")
                            }
                            raf.seek(offset)
                            var chunkRead = 0L
                            val buf = ByteArray(64 * 1024)
                            resp.body.byteStream().use { input ->
                                while (true) {
                                    val read = input.read(buf)
                                    if (read < 0) break
                                    if (read == 0) continue
                                    val remainingAllowed = if (resp.code == 206) {
                                        minOf(read.toLong(), expectedChunkLen - chunkRead)
                                    } else {
                                        minOf(read.toLong(), expectedSize - chunkRead)
                                    }
                                    if (remainingAllowed > 0L) {
                                        raf.write(buf, 0, remainingAllowed.toInt())
                                        chunkRead += remainingAllowed
                                    }
                                    val now = System.currentTimeMillis()
                                    if (now - lastEmitAtMs >= 120L) {
                                        lastEmitAtMs = now
                                        val progressTotal = if (resp.code == 200) chunkRead else (offset + chunkRead)
                                        onProgress(progressTotal.coerceAtMost(expectedSize), expectedSize)
                                    }
                                    if (resp.code == 206 && chunkRead >= expectedChunkLen) break
                                }
                            }
                            if (resp.code == 200) {
                                if (chunkRead != expectedSize) error("Short full response ($chunkRead / $expectedSize B)")
                                offset = expectedSize
                            } else {
                                if (chunkRead != expectedChunkLen) error("Short chunk ($chunkRead / $expectedChunkLen B)")
                                offset += chunkRead
                            }
                        }
                    }
                    if (res.isSuccess) {
                        chunkSucceeded = true
                        onProgress(offset.coerceAtMost(expectedSize), expectedSize)
                        break
                    } else {
                        val ex = res.exceptionOrNull()
                        if (ex is CancellationException) throw ex
                        chunkError = ex?.message
                    }
                }
                if (!chunkSucceeded) {
                    error(chunkError ?: "Chunk download failed at byte $offset.")
                }
            }
            runCatching { raf.fd.sync() }
        }
    }

    private fun verifyFileIntegrity(
        file: File,
        expectedSize: Long,
        expectedSha256: String,
        label: String
    ) {
        val actualLen = file.length()
        if (actualLen != expectedSize) {
            error("$label incomplete ($actualLen / $expectedSize bytes). Please retry.")
        }
        val actualSha = computeSha256Hex(file)
        if (!actualSha.equals(expectedSha256, ignoreCase = true)) {
            error(
                "SHA-256 mismatch ($label, $actualLen/$expectedSize B, got ${actualSha.take(12)}…, expected ${expectedSha256.take(12)}…)."
            )
        }
    }

    private fun promoteVerifiedFile(partFile: File, targetFile: File): File {
        if (targetFile.exists()) targetFile.delete()
        if (!partFile.renameTo(targetFile)) {
            partFile.copyTo(targetFile, overwrite = true)
            partFile.delete()
        }
        return targetFile
    }

    fun cancelDownload() {
        downloadGeneration.incrementAndGet()
        downloadJob?.cancel()
        downloadJob = null
        runCatching { tempFile.delete() }
        _state.value = computeInitialState()
    }

    fun deletePack() {
        cancelDownload()
        runCatching { modelFile.delete() }
        runCatching { tempFile.delete() }
        _state.value = AiDjPackState(status = AiDjPackStatus.NOT_INSTALLED)
    }

    companion object {
        const val PACK_VERSION = "1.0"
        const val MODEL_FILE_NAME = "rex-ai-dj-stem-pack-v1.onnx"
        const val EXPECTED_SIZE_BYTES = 29_704_436L
        const val EXPECTED_SHA256 = "e02220e80d8253f4c6209f8924298b2b686bbdf2868b788ff5500fb9bd94aadc"
        const val GITHUB_PACK_RELEASE_TAG = "ai-dj-pack-v1"
        const val GITHUB_PACK_DOWNLOAD_URL =
            "https://github.com/shuban2007/rexmusic/releases/download/$GITHUB_PACK_RELEASE_TAG/$MODEL_FILE_NAME"

        private val HEX_CHARS = "0123456789abcdef".toCharArray()

        internal fun bytesToHex(bytes: ByteArray): String {
            val out = CharArray(bytes.size * 2)
            for (i in bytes.indices) {
                val v = bytes[i].toInt() and 0xFF
                out[i * 2] = HEX_CHARS[v ushr 4]
                out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
            }
            return String(out)
        }

        internal fun computeSha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            FileInputStream(file).use { fis ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val read = fis.read(buf)
                    if (read < 0) break
                    if (read == 0) continue
                    digest.update(buf, 0, read)
                }
            }
            return bytesToHex(digest.digest())
        }
    }
}
