package com.rexmusic.app.audio.autodj

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.rexmusic.app.audio.dsp.ComplexFft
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class AudioAnalysisResult(
    val bpm: Float,
    val energy: Float,
    val musicalKey: String,
    val introEndMs: Long,
    val outroStartMs: Long
)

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
 * Analyzes local audio tracks for BPM (onset spectral flux + autocorrelation),
 * RMS energy, Camelot musical key (12-bin chromagram), intro/outro cue points,
 * and sample-accurate silent segment boundaries for Auto-Skip Silence.
 */
@Singleton
class AudioTrackAnalyzer @Inject constructor(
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

    suspend fun analyzeUri(uri: Uri, durationHintMs: Long): AudioAnalysisResult? = withContext(Dispatchers.IO) {
        val decoded = decodeDownsampledMono(uri, targetSampleRate = 11025, maxSeconds = 40)
            ?: return@withContext null
        if (decoded.samples.size < 11025 * 4) return@withContext null
        analyzePcmSamples(
            mono = decoded.samples,
            sampleRate = decoded.sampleRate,
            totalDurationMs = max(durationHintMs, decoded.totalDurationMs)
        )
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
                android.media.AudioFormat.ENCODING_PCM_16BIT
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
                val isFloat = pcmEncoding == android.media.AudioFormat.ENCODING_PCM_FLOAT
                val is24 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    pcmEncoding == android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED
                val is32 = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    pcmEncoding == android.media.AudioFormat.ENCODING_PCM_32BIT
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
                                android.media.AudioFormat.ENCODING_PCM_16BIT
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

    private data class DecodedMono(
        val samples: FloatArray,
        val sampleRate: Int,
        val totalDurationMs: Long
    )

    private fun decodeDownsampledMono(uri: Uri, targetSampleRate: Int, maxSeconds: Int): DecodedMono? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        return try {
            extractor.setDataSource(context, uri, null)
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
            val srcRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)

            // Seek roughly 15% into the track to avoid silent intro when estimating BPM
            if (durationUs > 25_000_000L) {
                extractor.seekTo((durationUs * 0.15).toLong(), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                val targetSamples = targetSampleRate * maxSeconds
                val out = ArrayList<Float>(targetSamples)
                val buf = java.nio.ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
                val ratio = max(1, srcRate / targetSampleRate)
                var sampleIdx = 0
                while (out.size < targetSamples) {
                    buf.clear()
                    val read = extractor.readSampleData(buf, 0)
                    if (read <= 0) break
                    buf.limit(read)
                    val frames = read / (2 * channels)
                    for (f in 0 until frames) {
                        var sum = 0f
                        for (c in 0 until channels) {
                            sum += buf.short / 32768f
                        }
                        if (sampleIdx % ratio == 0 && out.size < targetSamples) {
                            out.add(sum / channels)
                        }
                        sampleIdx++
                    }
                    extractor.advance()
                }
                return DecodedMono(out.toFloatArray(), targetSampleRate, durationUs / 1000L)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val targetCount = targetSampleRate * maxSeconds
            val out = ArrayList<Float>(targetCount)
            val info = MediaCodec.BufferInfo()
            var actualRate = srcRate
            var actualChannels = channels
            var inputDone = false
            var outputDone = false
            var frameCounter = 0

            while (!outputDone && out.size < targetCount) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(5000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx) ?: continue
                        val read = extractor.readSampleData(inBuf, 0)
                        if (read < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, read, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(info, 5000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val outFmt = codec.outputFormat
                    actualRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    actualChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
                } else if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    if (outBuf != null && info.size > 0) {
                        outBuf.position(info.offset)
                        outBuf.limit(info.offset + info.size)
                        val ordered = outBuf.order(ByteOrder.LITTLE_ENDIAN)
                        val ratio = max(1, actualRate / targetSampleRate)
                        val frames = info.size / (2 * actualChannels)
                        for (f in 0 until frames) {
                            var sum = 0f
                            for (c in 0 until actualChannels) {
                                sum += ordered.short / 32768f
                            }
                            if (frameCounter % ratio == 0 && out.size < targetCount) {
                                out.add(sum / actualChannels)
                            }
                            frameCounter++
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputDone = true
                    }
                }
            }

            DecodedMono(
                samples = out.toFloatArray(),
                sampleRate = (actualRate / max(1, actualRate / targetSampleRate)).coerceAtLeast(8000),
                totalDurationMs = durationUs / 1000L
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    companion object {
        private val CAMELOT_KEYS = arrayOf(
            "8B", "3B", "10B", "5B", "12B", "7B", "2B", "9B", "4B", "11B", "6B", "1B"
        )
        private val CAMELOT_MINOR_KEYS = arrayOf(
            "5A", "12A", "7A", "2A", "9A", "4A", "11A", "6A", "1A", "8A", "3A", "10A"
        )

        // Krumhansl-Schmuckler pitch-class profiles (major & minor)
        private val MAJOR_PROFILE = floatArrayOf(6.35f, 2.23f, 3.48f, 2.33f, 4.38f, 4.09f, 2.52f, 5.19f, 2.39f, 3.66f, 2.29f, 2.88f)
        private val MINOR_PROFILE = floatArrayOf(6.33f, 2.68f, 3.52f, 5.38f, 2.60f, 3.53f, 2.54f, 4.75f, 3.98f, 2.69f, 3.34f, 3.17f)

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

        /**
         * Pure-Kotlin BPM, energy, key, and cue analyzer usable both in production and unit tests.
         */
        fun analyzePcmSamples(
            mono: FloatArray,
            sampleRate: Int,
            totalDurationMs: Long
        ): AudioAnalysisResult {
            val fftSize = 1024
            val hopSize = 256
            val numFrames = ((mono.size - fftSize) / hopSize).coerceAtLeast(1)

            val hann = FloatArray(fftSize) { i ->
                (0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1)))).toFloat()
            }

            val prevMag = FloatArray(fftSize / 2)
            val onsetEnv = FloatArray(numFrames)
            val chroma = FloatArray(12)
            val real = FloatArray(fftSize)
            val imag = FloatArray(fftSize)

            var rmsSum = 0.0
            for (s in mono) rmsSum += s * s
            val overallRms = sqrt(rmsSum / mono.size.coerceAtLeast(1)).toFloat()
            val energy = (overallRms / 0.28f).coerceIn(0.05f, 1.0f)

            for (frame in 0 until numFrames) {
                val start = frame * hopSize
                for (i in 0 until fftSize) {
                    real[i] = mono[start + i] * hann[i]
                    imag[i] = 0f
                }
                ComplexFft.fft(real, imag, inverse = false)

                var flux = 0f
                for (bin in 1 until fftSize / 2) {
                    val mag = sqrt(real[bin] * real[bin] + imag[bin] * imag[bin])
                    val diff = mag - prevMag[bin]
                    if (diff > 0f) flux += diff
                    prevMag[bin] = mag

                    // Accumulate chromagram in musical pitch range (65Hz .. 2000Hz)
                    val freq = bin.toFloat() * sampleRate / fftSize
                    if (freq in 65f..2000f) {
                        val midi = 69.0 + 12.0 * (ln(freq / 440.0) / ln(2.0))
                        val pitchClass = ((midi.roundToInt() % 12) + 12) % 12
                        chroma[pitchClass] += mag
                    }
                }
                onsetEnv[frame] = flux
            }

            // Normalize onset envelope (subtract moving mean)
            val window = 16
            val normOnset = FloatArray(numFrames)
            for (i in 0 until numFrames) {
                val lo = max(0, i - window)
                val hi = min(numFrames - 1, i + window)
                var avg = 0f
                for (j in lo..hi) avg += onsetEnv[j]
                avg /= (hi - lo + 1)
                normOnset[i] = max(0f, onsetEnv[i] - avg)
            }

            // Autocorrelation over BPM range 65..180
            val framesPerSec = sampleRate.toFloat() / hopSize
            val minLag = max(1, ((60f / 180f) * framesPerSec).roundToInt())
            val maxLag = min(numFrames / 2, ((60f / 65f) * framesPerSec).roundToInt())

            var bestLag = max(minLag, ((60f / 120f) * framesPerSec).roundToInt())
            var bestScore = -1.0

            if (maxLag > minLag) {
                for (lag in minLag..maxLag) {
                    var sum = 0.0
                    val count = numFrames - lag
                    for (i in 0 until count) {
                        sum += normOnset[i] * normOnset[i + lag]
                    }
                    val bpmAtLag = 60f * framesPerSec / lag
                    // Perceptual tempo prior centered gently near 118 BPM to reduce octave errors
                    val prior = exp(-0.5 * ((bpmAtLag - 118.0) / 42.0) * ((bpmAtLag - 118.0) / 42.0))
                    val score = (sum / count.coerceAtLeast(1)) * (0.75 + 0.25 * prior)
                    if (score > bestScore) {
                        bestScore = score
                        bestLag = lag
                    }
                }
            }

            val rawBpm = (60f * framesPerSec / bestLag).coerceIn(65f, 180f)
            val roundedBpm = (rawBpm * 2f).roundToInt() / 2f

            // Key detection via Krumhansl correlation
            val musicalKey = detectCamelotKey(chroma)

            // Intro/outro cues: conservative DJ-safe boundaries relative to track duration
            val safeDuration = totalDurationMs.coerceAtLeast(30_000L)
            val introEndMs = min((safeDuration * 0.08).toLong(), 12_000L)
            val outroStartMs = max(introEndMs + 10_000L, safeDuration - min((safeDuration * 0.12).toLong(), 18_000L))

            return AudioAnalysisResult(
                bpm = roundedBpm,
                energy = energy,
                musicalKey = musicalKey,
                introEndMs = introEndMs,
                outroStartMs = outroStartMs
            )
        }

        private fun detectCamelotKey(chroma: FloatArray): String {
            var bestScore = Float.NEGATIVE_INFINITY
            var bestKey = "8B"
            for (root in 0 until 12) {
                var majScore = 0f
                var minScore = 0f
                for (i in 0 until 12) {
                    val c = chroma[(root + i) % 12]
                    majScore += c * MAJOR_PROFILE[i]
                    minScore += c * MINOR_PROFILE[i]
                }
                if (majScore > bestScore) {
                    bestScore = majScore
                    bestKey = CAMELOT_KEYS[root]
                }
                if (minScore > bestScore) {
                    bestScore = minScore
                    bestKey = CAMELOT_MINOR_KEYS[root]
                }
            }
            return bestKey
        }
    }
}
