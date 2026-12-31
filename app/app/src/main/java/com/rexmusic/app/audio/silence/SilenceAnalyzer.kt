package com.rexmusic.app.audio.silence

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
data class SilenceRange(
    val startMs: Long,
    val endMs: Long
)

@Serializable
data class SilenceAnalysis(
    val trackDurationMs: Long,
    val leadingSilenceEndMs: Long = 0L,
    val midSilenceRanges: List<SilenceRange> = emptyList(),
    val trailingSilenceStartMs: Long? = null
) {
    val hasAnySilence: Boolean
        get() = leadingSilenceEndMs > 0L || midSilenceRanges.isNotEmpty() || trailingSilenceStartMs != null
}

/**
 * Analyzes local audio tracks for sample-accurate silent segment boundaries
 * used by Auto-Skip Silence.
 */
@Singleton
class SilenceAnalyzer @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val silenceCacheDir: File by lazy {
        File(context.filesDir, "rex_silence_cache").apply { mkdirs() }
    }

    fun getCachedSilence(trackId: Long, fileSizeBytes: Long): SilenceAnalysis? {
        if (trackId <= 0L) return null
        val file = File(silenceCacheDir, "sil_${trackId}_${fileSizeBytes}.json")
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<SilenceAnalysis>(file.readText()) }.getOrNull()
    }

    suspend fun analyzeSilenceUri(
        uri: Uri,
        trackId: Long,
        fileSizeBytes: Long,
        durationHintMs: Long
    ): SilenceAnalysis? = withContext(Dispatchers.IO) {
        getCachedSilence(trackId, fileSizeBytes)?.let { return@withContext it }
        val computed = scanUriSilence(uri, durationHintMs) ?: return@withContext null
        if (trackId > 0L) {
            runCatching {
                File(silenceCacheDir, "sil_${trackId}_${fileSizeBytes}.json")
                    .writeText(json.encodeToString(computed))
            }
        }
        computed
    }

    private fun scanUriSilence(uri: Uri, durationHintMs: Long): SilenceAnalysis? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var pfd: android.os.ParcelFileDescriptor? = null
        return try {
            var opened = false
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                runCatching {
                    extractor.setDataSource(uri.path!!)
                    opened = true
                }
            }
            if (!opened) {
                runCatching {
                    extractor.setDataSource(context, uri, null)
                    opened = true
                }
            }
            if (!opened) {
                pfd = context.contentResolver.openFileDescriptor(uri, "r")
                val fd = pfd?.fileDescriptor ?: return null
                extractor.setDataSource(fd)
            }

            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return null
            extractor.selectTrack(trackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            var srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 384_000)
            var srcChannels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            var pcmEncoding = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                format.containsKey(MediaFormat.KEY_PCM_ENCODING)
            ) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }

            val maxWindows = 90_000 // up to 15 minutes at 10ms resolution (~360KB total)
            val windowRmsList = ArrayList<Float>(16_384)
            val windowPeakList = ArrayList<Float>(16_384)
            var accSq = 0.0
            var accPeak = 0f
            var accCount = 0
            var samplesPerWindow = max(1, srcRate / 100)
            val sampleStride = max(1, srcRate / 48_000)

            fun pushPcmBlock(buf: ByteBuffer) {
                val ordered = buf.order(ByteOrder.LITTLE_ENDIAN)
                val rem = ordered.remaining()
                val isFloat = pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT
                val is24 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    pcmEncoding == AudioFormat.ENCODING_PCM_24BIT_PACKED
                val is32 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    pcmEncoding == AudioFormat.ENCODING_PCM_32BIT
                val bytesPerSample = when {
                    isFloat || is32 -> 4
                    is24 -> 3
                    else -> 2
                }
                val frameBytes = bytesPerSample * max(1, srcChannels)
                val frames = rem / frameBytes
                val frameStep = sampleStride
                val effectiveWindowTarget = max(1, samplesPerWindow / frameStep)

                var f = 0
                while (f < frames && windowRmsList.size < maxWindows) {
                    var frameMaxAbs = 0f
                    var frameSum = 0f
                    for (c in 0 until srcChannels) {
                        val v = when {
                            isFloat -> ordered.float
                            is32 -> ordered.int / 2147483648f
                            is24 -> {
                                val b0 = ordered.get().toInt() and 0xFF
                                val b1 = ordered.get().toInt() and 0xFF
                                val b2 = ordered.get().toInt()
                                ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f
                            }
                            else -> ordered.short / 32768f
                        }
                        val av = abs(v)
                        if (av > frameMaxAbs) frameMaxAbs = av
                        frameSum += v
                    }
                    val mono = frameSum / srcChannels.toFloat()
                    accSq += mono * mono
                    if (frameMaxAbs > accPeak) accPeak = frameMaxAbs
                    accCount++

                    if (accCount >= effectiveWindowTarget) {
                        windowRmsList.add(sqrt(accSq / accCount).toFloat())
                        windowPeakList.add(accPeak)
                        accSq = 0.0
                        accPeak = 0f
                        accCount = 0
                    }

                    f += frameStep
                    if (frameStep > 1) {
                        val skipFrames = min(frameStep - 1, frames - (f - frameStep) - 1)
                        if (skipFrames > 0) {
                            ordered.position(ordered.position() + skipFrames * frameBytes)
                        }
                    }
                }
            }

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                val rawBuf = ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
                while (windowRmsList.size < maxWindows) {
                    rawBuf.clear()
                    val read = extractor.readSampleData(rawBuf, 0)
                    if (read <= 0) break
                    rawBuf.limit(read)
                    pushPcmBlock(rawBuf)
                    extractor.advance()
                }
            } else {
                codec = MediaCodec.createDecoderByType(mime)
                codec.configure(format, null, null, 0)
                codec.start()
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                while (!outputDone && windowRmsList.size < maxWindows) {
                    if (!inputDone) {
                        val inIdx = codec.dequeueInputBuffer(5000)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            val read = extractor.readSampleData(inBuf, 0)
                            if (read < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                    val outIdx = codec.dequeueOutputBuffer(info, 5000)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            srcRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 384_000)
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                            samplesPerWindow = max(1, srcRate / 100)
                            pcmEncoding = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                                outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            ) {
                                outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            } else {
                                AudioFormat.ENCODING_PCM_16BIT
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0) {
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                pushPcmBlock(outBuf)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outputDone = true
                            }
                        }
                    }
                }
            }

            if (accCount > 0) {
                windowRmsList.add(sqrt(accSq / accCount).toFloat())
                windowPeakList.add(accPeak)
            }
            if (windowRmsList.isEmpty()) return null

            val resolvedDurationMs = max(durationHintMs, max(durationUs / 1000L, windowRmsList.size * 10L))
            detectSilenceFrom10msEnvelopes(
                windowRms = windowRmsList.toFloatArray(),
                windowPeak = windowPeakList.toFloatArray(),
                windowMs = 10L,
                totalDurationMs = resolvedDurationMs
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { pfd?.close() }
        }
    }

    companion object {
        private const val SILENCE_RMS_THRESHOLD = 0.00125f   // ~ -58 dBFS RMS
        private const val SILENCE_PEAK_THRESHOLD = 0.0045f   // ~ -47 dBFS Peak
        private const val MIN_EDGE_SILENCE_MS = 700L
        private const val MIN_MID_SILENCE_MS = 1400L

        /**
         * Pure-Kotlin PCM silence detector usable across production and unit tests.
         * Identifies silent leading intros, completely silent mid-track gaps, and silent outros
         * while preserving short attack/reverb tails so audible music is never clipped.
         */
        fun detectSilenceSegments(
            mono: FloatArray,
            sampleRate: Int,
            totalDurationMs: Long
        ): SilenceAnalysis {
            if (mono.isEmpty() || sampleRate <= 0) {
                return SilenceAnalysis(trackDurationMs = totalDurationMs.coerceAtLeast(0L))
            }
            val windowSamples = max(1, sampleRate / 100) // 10ms window
            val numWindows = (mono.size / windowSamples).coerceAtLeast(1)
            val rmsArr = FloatArray(numWindows)
            val peakArr = FloatArray(numWindows)
            for (w in 0 until numWindows) {
                val start = w * windowSamples
                val end = min(mono.size, start + windowSamples)
                var sq = 0.0
                var peak = 0f
                for (i in start until end) {
                    val v = mono[i]
                    val av = abs(v)
                    if (av > peak) peak = av
                    sq += v * v
                }
                val cnt = (end - start).coerceAtLeast(1)
                rmsArr[w] = sqrt(sq / cnt).toFloat()
                peakArr[w] = peak
            }
            val derivedDurMs = max(totalDurationMs, (mono.size.toLong() * 1000L) / sampleRate.toLong())
            return detectSilenceFrom10msEnvelopes(rmsArr, peakArr, 10L, derivedDurMs)
        }

        fun detectSilenceFrom10msEnvelopes(
            windowRms: FloatArray,
            windowPeak: FloatArray,
            windowMs: Long = 10L,
            totalDurationMs: Long
        ): SilenceAnalysis {
            val count = min(windowRms.size, windowPeak.size)
            if (count == 0) return SilenceAnalysis(trackDurationMs = totalDurationMs)

            val safeDur = max(totalDurationMs, count * windowMs)
            val runs = mutableListOf<Pair<Long, Long>>()
            var runStartIdx = -1
            var anyAudible = false

            for (i in 0 until count) {
                val silent = windowRms[i] < SILENCE_RMS_THRESHOLD && windowPeak[i] < SILENCE_PEAK_THRESHOLD
                if (silent) {
                    if (runStartIdx < 0) runStartIdx = i
                } else {
                    anyAudible = true
                    if (runStartIdx >= 0) {
                        runs.add((runStartIdx * windowMs) to (i * windowMs))
                        runStartIdx = -1
                    }
                }
            }
            if (runStartIdx >= 0) {
                runs.add((runStartIdx * windowMs) to min(safeDur, count * windowMs))
            }

            if (!anyAudible) {
                return SilenceAnalysis(trackDurationMs = safeDur)
            }

            var leadingEnd = 0L
            var trailingStart: Long? = null
            val midRanges = mutableListOf<SilenceRange>()

            for ((rawStart, rawEnd) in runs) {
                val dur = rawEnd - rawStart
                when {
                    rawStart <= 50L -> {
                        if (dur >= MIN_EDGE_SILENCE_MS && rawEnd < safeDur - 600L) {
                            leadingEnd = (rawEnd - 120L).coerceAtLeast(0L)
                        }
                    }
                    rawEnd >= safeDur - 150L -> {
                        if (dur >= MIN_EDGE_SILENCE_MS && rawStart > leadingEnd + 500L) {
                            trailingStart = (rawStart + 250L).coerceAtMost(safeDur)
                        }
                    }
                    else -> {
                        if (dur >= MIN_MID_SILENCE_MS) {
                            val cutStart = rawStart + 150L
                            val cutEnd = rawEnd - 120L
                            if (cutEnd - cutStart >= 1000L) {
                                midRanges.add(SilenceRange(startMs = cutStart, endMs = cutEnd))
                            }
                        }
                    }
                }
            }

            return SilenceAnalysis(
                trackDurationMs = safeDur,
                leadingSilenceEndMs = leadingEnd,
                midSilenceRanges = midRanges,
                trailingSilenceStartMs = trailingStart
            )
        }
    }
}
