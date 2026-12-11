package com.rexmusic.app.audio.engine

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import com.rexmusic.app.domain.model.DeckId
import com.rexmusic.app.domain.model.Track
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.max
import kotlin.math.min

/**
 * Asynchronous audio decoder deck using MediaExtractor + MediaCodec.
 * Decodes and resamples any Android-supported audio stream into 48kHz stereo Float32
 * inside a circular PCM ring buffer so the shared mixer thread never stalls on I/O.
 */
class DecoderDeck(
    val deckId: DeckId,
    private val context: Context,
    private val targetSampleRate: Int = MIXER_SAMPLE_RATE
) {
    companion object {
        const val MIXER_SAMPLE_RATE = 48_000
        private const val RING_FRAMES = 48_000 * 6 // 6 seconds stereo Float32 buffer (~2.3MB)
    }

    private val ringBuffer = FloatArray(RING_FRAMES * 2)
    private var readFramePos = 0L
    private var writeFramePos = 0L
    private val ringLock = ReentrantLock()
    private val spaceAvailable = ringLock.newCondition()

    @Volatile
    var track: Track? = null
        private set

    @Volatile
    var durationMs: Long = 0L
        private set

    @Volatile
    var isPrepared: Boolean = false
        private set

    @Volatile
    var isDecoderError: Boolean = false
        private set

    @Volatile
    var errorMessage: String? = null
        private set

    @Volatile
    private var eosDecoded: Boolean = false

    @Volatile
    private var anchorPtsMs: Long = 0L

    @Volatile
    private var anchorFramePos: Long = 0L

    @Volatile
    private var pendingPtsAnchor: Boolean = true

    @Volatile
    private var pendingSeekMs: Long = -1L

    private val released = AtomicBoolean(false)
    private var decodeThread: Thread? = null

    val positionMs: Long
        get() = ringLock.withLock {
            val framesSinceAnchor = (readFramePos - anchorFramePos).coerceAtLeast(0L)
            val playedMs = (framesSinceAnchor * 1000L) / targetSampleRate
            val pos = anchorPtsMs + playedMs
            val dur = durationMs
            if (dur > 0L) pos.coerceIn(0L, dur) else pos.coerceAtLeast(0L)
        }

    val isPlaybackFinished: Boolean
        get() = eosDecoded && availableFrames() == 0

    fun availableFrames(): Int = ringLock.withLock {
        (writeFramePos - readFramePos).toInt().coerceAtLeast(0)
    }

    fun prepare(track: Track, startPositionMs: Long = 0L) {
        stopAndReset()
        released.set(false)
        this.track = track
        this.durationMs = track.durationMs
        this.anchorPtsMs = startPositionMs.coerceAtLeast(0L)
        this.anchorFramePos = 0L
        this.pendingPtsAnchor = true
        this.eosDecoded = false
        this.isDecoderError = false
        this.errorMessage = null
        this.isPrepared = false

        val thread = Thread({
            runDecodeLoop(Uri.parse(track.contentUri), startPositionMs)
        }, "RexDecoderDeck-${deckId.name}")
        decodeThread = thread
        thread.start()

        // Wait briefly (up to 450ms) for initial frames or format readiness
        val deadline = System.currentTimeMillis() + 450L
        while (!isPrepared && !isDecoderError && !released.get() && System.currentTimeMillis() < deadline) {
            Thread.sleep(5)
        }
    }

    fun seekTo(positionMs: Long) {
        if (track == null) return
        val clamped = if (durationMs > 0L) positionMs.coerceIn(0L, durationMs) else positionMs.coerceAtLeast(0L)
        ringLock.withLock {
            pendingSeekMs = clamped
            readFramePos = 0L
            writeFramePos = 0L
            anchorPtsMs = clamped
            anchorFramePos = 0L
            pendingPtsAnchor = true
            eosDecoded = false
            spaceAvailable.signalAll()
        }
    }

    fun readStereoFloat(dest: FloatArray, requestedFrames: Int): Int {
        if (requestedFrames <= 0) return 0
        var copied = 0
        ringLock.withLock {
            val avail = (writeFramePos - readFramePos).toInt().coerceAtLeast(0)
            copied = min(requestedFrames, avail)
            for (i in 0 until copied) {
                val ringIdx = ((readFramePos + i) % RING_FRAMES).toInt() * 2
                dest[i * 2] = ringBuffer[ringIdx]
                dest[i * 2 + 1] = ringBuffer[ringIdx + 1]
            }
            readFramePos += copied
            if (copied > 0) {
                spaceAvailable.signalAll()
            }
        }
        return copied
    }

    fun stopAndReset() {
        released.set(true)
        ringLock.withLock {
            spaceAvailable.signalAll()
        }
        decodeThread?.let { t ->
            if (t !== Thread.currentThread()) {
                runCatching { t.join(350) }
            }
        }
        decodeThread = null
        ringLock.withLock {
            readFramePos = 0L
            writeFramePos = 0L
            anchorPtsMs = 0L
            anchorFramePos = 0L
            pendingPtsAnchor = true
            pendingSeekMs = -1L
            eosDecoded = false
            isPrepared = false
        }
    }

    private fun pushInterleavedStereo48k(samples: FloatArray, frameCount: Int, bufferPtsMs: Long = -1L) {
        var offset = 0
        while (offset < frameCount && !released.get() && pendingSeekMs < 0L) {
            ringLock.withLock {
                while (!released.get() && pendingSeekMs < 0L && (writeFramePos - readFramePos) >= RING_FRAMES - 64) {
                    spaceAvailable.awaitNanos(15_000_000L)
                }
                if (released.get() || pendingSeekMs >= 0L) return
                if (pendingPtsAnchor && offset == 0 && bufferPtsMs >= 0L) {
                    pendingPtsAnchor = false
                    anchorPtsMs = bufferPtsMs
                    anchorFramePos = writeFramePos
                }
                val free = (RING_FRAMES - (writeFramePos - readFramePos)).toInt()
                val toWrite = min(free, frameCount - offset)
                for (i in 0 until toWrite) {
                    val ringIdx = ((writeFramePos + i) % RING_FRAMES).toInt() * 2
                    val srcIdx = (offset + i) * 2
                    ringBuffer[ringIdx] = samples[srcIdx]
                    ringBuffer[ringIdx + 1] = samples[srcIdx + 1]
                }
                writeFramePos += toWrite
                offset += toWrite
                if (!isPrepared && writeFramePos > 1024) {
                    isPrepared = true
                }
            }
        }
    }

    private fun runDecodeLoop(uri: Uri, initialSeekMs: Long) {
        val extractor = MediaExtractor()
        var pfd: android.os.ParcelFileDescriptor? = null
        var codec: MediaCodec? = null
        try {
            var dataSourceReady = false
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                runCatching {
                    extractor.setDataSource(uri.path!!)
                    dataSourceReady = true
                }
            }
            if (!dataSourceReady) {
                runCatching {
                    extractor.setDataSource(context, uri, null)
                    dataSourceReady = true
                }
            }
            if (!dataSourceReady) {
                pfd = context.contentResolver.openFileDescriptor(uri, "r")
                val fd = pfd?.fileDescriptor
                    ?: throw IllegalStateException("Unable to open audio URI: $uri")
                extractor.setDataSource(fd)
            }
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = fmt
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) {
                throw IllegalStateException("No audio track found in $uri")
            }
            extractor.selectTrack(audioTrackIndex)

            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            if (format.containsKey(MediaFormat.KEY_DURATION)) {
                val dur = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                if (dur > 0L) durationMs = dur
            }

            var srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 384_000)
            } else {
                44_100
            }
            var srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
            } else {
                2
            }
            var pcmEncoding = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                format.containsKey(MediaFormat.KEY_PCM_ENCODING)
            ) {
                format.getInteger(MediaFormat.KEY_PCM_ENCODING)
            } else {
                AudioFormat.ENCODING_PCM_16BIT
            }

            if (initialSeekMs > 0L) {
                extractor.seekTo(initialSeekMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }

            if (mime == MediaFormat.MIMETYPE_AUDIO_RAW) {
                decodeRawPcmStream(extractor, srcRate, srcChannels, pcmEncoding)
                return
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var resamplePhase = 0.0
            var prevL = 0f
            var prevR = 0f
            var resampledScratch = FloatArray(16384 * 2)

            while (!outputDone && !released.get()) {
                val seekTarget = pendingSeekMs
                if (seekTarget >= 0L) {
                    pendingSeekMs = -1L
                    extractor.seekTo(seekTarget * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                    codec.flush()
                    inputDone = false
                    outputDone = false
                    resamplePhase = 0.0
                }

                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(4000)
                    if (inIdx >= 0) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            val size = extractor.readSampleData(inBuf, 0)
                            if (size < 0) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 4000)
                when {
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        srcRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 8)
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
                        if (outBuf != null && bufferInfo.size > 0 && pendingSeekMs < 0L) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            val stereoFrames = convertToStereoFloat(outBuf, srcChannels, pcmEncoding)
                            val inFrames = stereoFrames.size / 2
                            if (inFrames > 0) {
                                val bufPtsMs = if (bufferInfo.presentationTimeUs >= 0L) bufferInfo.presentationTimeUs / 1000L else -1L
                                if (srcRate == targetSampleRate) {
                                    pushInterleavedStereo48k(stereoFrames, inFrames, bufPtsMs)
                                } else {
                                    val step = srcRate.toDouble() / targetSampleRate.toDouble()
                                    val maxOut = ((inFrames / step) + 4).toInt()
                                    if (resampledScratch.size < maxOut * 2) {
                                        resampledScratch = FloatArray(maxOut * 2)
                                    }
                                    var outCount = 0
                                    while (resamplePhase < inFrames && outCount < maxOut) {
                                        val idx0 = resamplePhase.toInt()
                                        val frac = (resamplePhase - idx0).toFloat()
                                        val l0 = if (idx0 == 0) prevL else stereoFrames[(idx0 - 1) * 2]
                                        val r0 = if (idx0 == 0) prevR else stereoFrames[(idx0 - 1) * 2 + 1]
                                        val l1 = stereoFrames[idx0 * 2]
                                        val r1 = stereoFrames[idx0 * 2 + 1]
                                        resampledScratch[outCount * 2] = l0 + (l1 - l0) * frac
                                        resampledScratch[outCount * 2 + 1] = r0 + (r1 - r0) * frac
                                        outCount++
                                        resamplePhase += step
                                    }
                                    resamplePhase -= inFrames.toDouble()
                                    prevL = stereoFrames[(inFrames - 1) * 2]
                                    prevR = stereoFrames[(inFrames - 1) * 2 + 1]
                                    if (outCount > 0) {
                                        pushInterleavedStereo48k(resampledScratch, outCount, bufPtsMs)
                                    }
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            isPrepared = true
            eosDecoded = !released.get()
        } catch (t: Throwable) {
            isDecoderError = true
            errorMessage = friendlyDecodeError(t, uri)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            runCatching { pfd?.close() }
        }
    }

    private fun friendlyDecodeError(t: Throwable, uri: Uri): String {
        val raw = t.message.orEmpty().lowercase()
        return when {
            t is SecurityException || "permission" in raw || "denied" in raw ->
                "Folder permission revoked or unavailable — reauthorize or rescan your music folder."
            t is java.io.FileNotFoundException || "enoent" in raw || "no such file" in raw || "unable to open" in raw ->
                "Audio file is missing, moved, or its music folder was removed."
            "no audio track" in raw ->
                "File does not contain a playable audio stream."
            "codec" in raw || t is IllegalStateException ->
                "Decoder stopped cleanly because the audio source changed or became unreadable."
            else -> t.message?.takeIf { it.isNotBlank() } ?: "Audio decode error"
        }
    }

    private fun decodeRawPcmStream(
        extractor: MediaExtractor,
        srcRate: Int,
        srcChannels: Int,
        pcmEncoding: Int
    ) {
        val rawBuf = ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
        var resamplePhase = 0.0
        var prevL = 0f
        var prevR = 0f
        var resampledScratch = FloatArray(16384 * 2)

        while (!released.get()) {
            val seekTarget = pendingSeekMs
            if (seekTarget >= 0L) {
                pendingSeekMs = -1L
                extractor.seekTo(seekTarget * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                resamplePhase = 0.0
            }

            rawBuf.clear()
            val samplePtsUs = extractor.sampleTime
            val read = extractor.readSampleData(rawBuf, 0)
            if (read <= 0) break
            rawBuf.limit(read)
            val stereoFrames = convertToStereoFloat(rawBuf, srcChannels, pcmEncoding)
            val inFrames = stereoFrames.size / 2
            if (inFrames > 0) {
                val bufPtsMs = if (samplePtsUs >= 0L) samplePtsUs / 1000L else -1L
                if (srcRate == targetSampleRate) {
                    pushInterleavedStereo48k(stereoFrames, inFrames, bufPtsMs)
                } else {
                    val step = srcRate.toDouble() / targetSampleRate.toDouble()
                    val maxOut = ((inFrames / step) + 4).toInt()
                    if (resampledScratch.size < maxOut * 2) {
                        resampledScratch = FloatArray(maxOut * 2)
                    }
                    var outCount = 0
                    while (resamplePhase < inFrames && outCount < maxOut) {
                        val idx0 = resamplePhase.toInt()
                        val frac = (resamplePhase - idx0).toFloat()
                        val l0 = if (idx0 == 0) prevL else stereoFrames[(idx0 - 1) * 2]
                        val r0 = if (idx0 == 0) prevR else stereoFrames[(idx0 - 1) * 2 + 1]
                        val l1 = stereoFrames[idx0 * 2]
                        val r1 = stereoFrames[idx0 * 2 + 1]
                        resampledScratch[outCount * 2] = l0 + (l1 - l0) * frac
                        resampledScratch[outCount * 2 + 1] = r0 + (r1 - r0) * frac
                        outCount++
                        resamplePhase += step
                    }
                    resamplePhase -= inFrames.toDouble()
                    prevL = stereoFrames[(inFrames - 1) * 2]
                    prevR = stereoFrames[(inFrames - 1) * 2 + 1]
                    if (outCount > 0) {
                        pushInterleavedStereo48k(resampledScratch, outCount, bufPtsMs)
                    }
                }
            }
            extractor.advance()
        }
        isPrepared = true
        eosDecoded = !released.get()
    }

    private fun convertToStereoFloat(
        buf: ByteBuffer,
        channels: Int,
        encoding: Int
    ): FloatArray {
        val ordered = buf.order(ByteOrder.LITTLE_ENDIAN)
        val remaining = ordered.remaining()
        val isFloat = encoding == AudioFormat.ENCODING_PCM_FLOAT
        val is24Bit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            encoding == AudioFormat.ENCODING_PCM_24BIT_PACKED
        val is32Bit = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            encoding == AudioFormat.ENCODING_PCM_32BIT

        val bytesPerSample = when {
            isFloat || is32Bit -> 4
            is24Bit -> 3
            else -> 2
        }
        val frameSize = bytesPerSample * max(1, channels)
        val frameCount = remaining / frameSize
        if (frameCount <= 0) return FloatArray(0)

        val out = FloatArray(frameCount * 2)
        for (f in 0 until frameCount) {
            var ch0 = 0f
            var ch1 = 0f
            for (c in 0 until channels) {
                val sample = when {
                    isFloat -> ordered.float
                    is32Bit -> ordered.int / 2147483648f
                    is24Bit -> {
                        val b0 = ordered.get().toInt() and 0xFF
                        val b1 = ordered.get().toInt() and 0xFF
                        val b2 = ordered.get().toInt()
                        ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f
                    }
                    else -> ordered.short / 32768f
                }
                if (c == 0) ch0 = sample
                if (c == 1) ch1 = sample
            }
            out[f * 2] = ch0
            out[f * 2 + 1] = if (channels == 1) ch0 else ch1
        }
        return out
    }
}
