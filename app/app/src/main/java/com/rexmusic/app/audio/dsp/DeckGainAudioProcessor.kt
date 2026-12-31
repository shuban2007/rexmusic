package com.rexmusic.app.audio.dsp

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Lightweight, lock-free per-deck gain processor used for seamless equal-power crossfades
 * on ExoPlayer streams ahead of [RexDspEngine] processing and visualizer analysis.
 */
class DeckGainControl {
    @Volatile
    var deckGain: Float = 1f

    fun reset() {
        deckGain = 1f
    }
}

class DeckGainAudioProcessor(
    val control: DeckGainControl = DeckGainControl(),
    private val masterDspEngine: RexDspEngine? = null
) : BaseAudioProcessor() {
    private var floatScratch = FloatArray(0)
    private var smoothedGain = 1f

    fun snapGainTo(gain: Float) {
        val g = gain.coerceIn(0f, 1f)
        control.deckGain = g
        smoothedGain = g
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if ((inputAudioFormat.channelCount != 1 && inputAudioFormat.channelCount != 2) ||
            (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
                inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT)
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        masterDspEngine?.configureSampleRate(inputAudioFormat.sampleRate)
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
        val frameCount = remaining / (bytesPerSample * inChannels)
        if (frameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }

        val stereoCount = frameCount * 2
        if (floatScratch.size < stereoCount) {
            floatScratch = FloatArray(stereoCount)
        }
        val ordered = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        if (inChannels == 2) {
            if (isFloat) {
                for (i in 0 until stereoCount) floatScratch[i] = ordered.float
            } else {
                for (i in 0 until stereoCount) floatScratch[i] = ordered.short / 32768f
            }
        } else {
            var o = 0
            if (isFloat) {
                for (i in 0 until frameCount) {
                    val s = ordered.float
                    floatScratch[o++] = s
                    floatScratch[o++] = s
                }
            } else {
                for (i in 0 until frameCount) {
                    val s = ordered.short / 32768f
                    floatScratch[o++] = s
                    floatScratch[o++] = s
                }
            }
        }
        if (ordered.hasRemaining()) ordered.position(ordered.limit())

        val targetGain = control.deckGain.coerceIn(0f, 1f)
        if (smoothedGain != 1f || targetGain != 1f) {
            val gainStep = (targetGain - smoothedGain) / frameCount.toFloat()
            var sIdx = 0
            var f = 0
            while (f < frameCount) {
                smoothedGain += gainStep
                floatScratch[sIdx] *= smoothedGain
                floatScratch[sIdx + 1] *= smoothedGain
                sIdx += 2
                f++
            }
        }

        masterDspEngine?.let { dsp ->
            dsp.processStereoFloat(floatScratch, frameCount)
            dsp.feedVisualizerSamples(floatScratch, frameCount)
        }

        val outBuf = replaceOutputBuffer(frameCount * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until stereoCount) {
            outBuf.putShort((floatScratch[i].coerceIn(-1f, 1f) * 32767f).roundToInt().toShort())
        }
        outBuf.flip()
    }
}
