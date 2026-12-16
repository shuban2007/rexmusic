package com.rexmusic.app.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3 AudioProcessor adapter routing ExoPlayer fallback audio through RexDspEngine.
 */
class RexDspAudioProcessor(
    private val dspEngine: RexDspEngine
) : BaseAudioProcessor() {

    private var floatScratch = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount != 2 ||
            (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
                inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        dspEngine.configureSampleRate(inputAudioFormat.sampleRate)
        return AudioProcessor.AudioFormat(
            inputAudioFormat.sampleRate,
            2,
            C.ENCODING_PCM_FLOAT
        )
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerFrame = if (isFloat) 8 else 4
        val frameCount = remaining / bytesPerFrame
        if (frameCount <= 0) return

        val sampleCount = frameCount * 2
        if (floatScratch.size < sampleCount) {
            floatScratch = FloatArray(sampleCount)
        }

        val ordered = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        if (isFloat) {
            for (i in 0 until sampleCount) {
                floatScratch[i] = ordered.float
            }
        } else {
            for (i in 0 until sampleCount) {
                floatScratch[i] = ordered.short / 32768f
            }
        }

        dspEngine.processStereoFloat(floatScratch, frameCount)
        dspEngine.feedVisualizerSamples(floatScratch, frameCount)

        val outBuf = replaceOutputBuffer(frameCount * 8).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            outBuf.putFloat(floatScratch[i].coerceIn(-1f, 1f))
        }
        outBuf.flip()
    }
}
