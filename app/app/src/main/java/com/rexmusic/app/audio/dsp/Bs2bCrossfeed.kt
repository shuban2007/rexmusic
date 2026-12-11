package com.rexmusic.app.audio.dsp

import kotlin.math.PI
import kotlin.math.exp

/**
 * Clean-room Bauer Stereophonic-to-Binaural (BS2B) style headphone crossfeed filter.
 * Feeds low-passed, gently delayed opposite-channel signal to reduce hard-pan headphone fatigue.
 */
class Bs2bCrossfeed {
    private var sampleRateHz = 48000
    private var delaySamples = 14 // ~0.29ms interaural delay
    private val delayL = FloatArray(64)
    private val delayR = FloatArray(64)
    private var writeIdx = 0

    private var lpL = 0f
    private var lpR = 0f
    private var lpAlpha = 0.1f

    fun configure(sampleRateHz: Int) {
        this.sampleRateHz = sampleRateHz.coerceAtLeast(8000)
        delaySamples = ((this.sampleRateHz * 0.00028f).toInt()).coerceIn(1, delayL.size - 1)
        val fc = 700.0
        lpAlpha = (1.0 - exp(-2.0 * PI * fc / this.sampleRateHz)).toFloat()
    }

    fun processInterleavedStereo(buffer: FloatArray, frameCount: Int, strength: Float) {
        val mix = strength.coerceIn(0f, 1f) * 0.42f
        if (mix <= 0.001f) return

        val directGain = 1f - mix * 0.25f
        val size = delayL.size
        var idx = 0
        for (i in 0 until frameCount) {
            val inL = buffer[idx]
            val inR = buffer[idx + 1]

            delayL[writeIdx] = inL
            delayR[writeIdx] = inR

            val readIdx = (writeIdx - delaySamples + size) % size
            val delayedL = delayL[readIdx]
            val delayedR = delayR[readIdx]

            lpL += lpAlpha * (delayedL - lpL)
            lpR += lpAlpha * (delayedR - lpR)

            buffer[idx] = inL * directGain + lpR * mix
            buffer[idx + 1] = inR * directGain + lpL * mix

            writeIdx = (writeIdx + 1) % size
            idx += 2
        }
    }

    fun reset() {
        delayL.fill(0f)
        delayR.fill(0f)
        lpL = 0f
        lpR = 0f
        writeIdx = 0
    }
}
