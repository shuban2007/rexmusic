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
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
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
 */
@Singleton
class AiDjModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null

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
        downloadJob = scope.launch {
            _state.value = AiDjPackState(
                status = AiDjPackStatus.DOWNLOADING,
                downloadedBytes = 0L,
                totalBytes = EXPECTED_SIZE_BYTES
            )
            try {
                val dlClient = okHttpClient.newBuilder()
                    .followRedirects(true)
                    .followSslRedirects(true)
                    .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
                    .build()
                val req = Request.Builder()
                    .url(GITHUB_PACK_DOWNLOAD_URL)
                    .header("User-Agent", "RexMusic-Android-AiDj")
                    .build()

                if (tempFile.exists()) tempFile.delete()
                val digest = MessageDigest.getInstance("SHA-256")
                var bytesReadTotal = 0L
                var lastEmitAtMs = 0L

                dlClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("GitHub download returned HTTP ${resp.code}. Check your connection and retry.")
                    }
                    val total = resp.body.contentLength().takeIf { it > 0L } ?: EXPECTED_SIZE_BYTES
                    resp.body.byteStream().use { input ->
                        tempFile.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                                digest.update(buf, 0, read)
                                bytesReadTotal += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitAtMs >= 120L || bytesReadTotal >= total) {
                                    lastEmitAtMs = now
                                    _state.value = AiDjPackState(
                                        status = AiDjPackStatus.DOWNLOADING,
                                        downloadedBytes = bytesReadTotal,
                                        totalBytes = total
                                    )
                                }
                            }
                            output.flush()
                        }
                    }
                }

                _state.value = AiDjPackState(
                    status = AiDjPackStatus.VERIFYING,
                    downloadedBytes = bytesReadTotal,
                    totalBytes = bytesReadTotal
                )

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(EXPECTED_SHA256, ignoreCase = true)) {
                    tempFile.delete()
                    error("SHA-256 integrity check failed. Please retry the download.")
                }

                if (modelFile.exists()) modelFile.delete()
                if (!tempFile.renameTo(modelFile)) {
                    tempFile.copyTo(modelFile, overwrite = true)
                    tempFile.delete()
                }

                _state.value = AiDjPackState(
                    status = AiDjPackStatus.INSTALLED,
                    downloadedBytes = modelFile.length(),
                    totalBytes = modelFile.length()
                )
            } catch (ce: CancellationException) {
                runCatching { tempFile.delete() }
                _state.value = computeInitialState()
                throw ce
            } catch (t: Throwable) {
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

    fun cancelDownload() {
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
    }
}
