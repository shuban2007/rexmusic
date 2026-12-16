package com.rexmusic.app.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Media3 AudioProcessor adapter routing ExoPlayer online streams through RexDspEngine
 * and outputting universal 16-bit stereo PCM for rock-solid AudioTrack compatibility.
 */
class RexDspAudioProcessor(
    private val dspEngine: RexDspEngine
) : BaseAudioProcessor() {

    private var floatScratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if ((inputAudioFormat.channelCount != 1 && inputAudioFormat.channelCount != 2) ||
            (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
                inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        dspEngine.configureSampleRate(inputAudioFormat.sampleRate)
        return AudioProcessor.AudioFormat(
            inputAudioFormat.sampleRate,
            2,
            C.ENCODING_PCM_16BIT
        )
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val inChannels = inputAudioFormat.channelCount.coerceIn(1, 2)
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val bytesPerFrame = bytesPerSample * inChannels
        val frameCount = remaining / bytesPerFrame
        if (frameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val stereoSampleCount = frameCount * 2
        if (floatScratch.size < stereoSampleCount) {
            floatScratch = FloatArray(stereoSampleCount)
        }

        val ordered = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        if (inChannels == 2) {
            if (isFloat) {
                for (i in 0 until stereoSampleCount) {
                    floatScratch[i] = ordered.float
                }
            } else {
                for (i in 0 until stereoSampleCount) {
                    floatScratch[i] = ordered.short / 32768f
                }
            }
        } else {
            if (isFloat) {
                var outIdx = 0
                for (i in 0 until frameCount) {
                    val sample = ordered.float
                    floatScratch[outIdx++] = sample
                    floatScratch[outIdx++] = sample
                }
            } else {
                var outIdx = 0
                for (i in 0 until frameCount) {
                    val sample = ordered.short / 32768f
                    floatScratch[outIdx++] = sample
                    floatScratch[outIdx++] = sample
                }
            }
        }
        // Consume any trailing sub-frame bytes safely so BaseAudioProcessor never stalls
        if (ordered.hasRemaining()) {
            ordered.position(ordered.limit())
        }

        dspEngine.processStereoFloat(floatScratch, frameCount)
        dspEngine.feedVisualizerSamples(floatScratch, frameCount)

        val outBuf = replaceOutputBuffer(frameCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until stereoSampleCount) {
            val s = (floatScratch[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort()
            outBuf.putShort(s)
        }
        outBuf.flip()
    }
}
