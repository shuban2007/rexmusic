package com.rexmusic.app.audio.dsp

/**
 * Clean-room Schroeder / Freeverb-style stereo reverb network using 4 parallel damped comb filters
 * and 2 series allpass diffusers per channel with stereo spread offsets.
 */
class StereoReverb {
    private class CombFilter(size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0
        private var store = 0f

        fun process(input: Float, feedback: Float, damp1: Float, damp2: Float): Float {
            val out = buf[idx]
            store = out * damp2 + store * damp1
            buf[idx] = input + store * feedback
            idx = (idx + 1) % buf.size
            return out
        }

        fun clear() {
            buf.fill(0f)
            store = 0f
            idx = 0
        }
    }

    private class AllpassFilter(size: Int) {
        private val buf = FloatArray(size)
        private var idx = 0

        fun process(input: Float): Float {
            val bufOut = buf[idx]
            val out = -input + bufOut
            buf[idx] = input + bufOut * 0.5f
            idx = (idx + 1) % buf.size
            return out
        }

        fun clear() {
            buf.fill(0f)
            idx = 0
        }
    }

    private var combL = arrayOf<CombFilter>()
    private var combR = arrayOf<CombFilter>()
    private var allpassL = arrayOf<AllpassFilter>()
    private var allpassR = arrayOf<AllpassFilter>()

    init {
        configure(48000)
    }

    fun configure(sampleRateHz: Int) {
        val scale = sampleRateHz.coerceAtLeast(8000) / 44100.0
        val combTunings = intArrayOf(1116, 1188, 1277, 1356)
        val allpassTunings = intArrayOf(556, 441)
        val spread = (23 * scale).toInt().coerceAtLeast(1)

        combL = Array(combTunings.size) { i ->
            CombFilter((combTunings[i] * scale).toInt().coerceAtLeast(32))
        }
        combR = Array(combTunings.size) { i ->
            CombFilter((combTunings[i] * scale).toInt().coerceAtLeast(32) + spread)
        }
        allpassL = Array(allpassTunings.size) { i ->
            AllpassFilter((allpassTunings[i] * scale).toInt().coerceAtLeast(16))
        }
        allpassR = Array(allpassTunings.size) { i ->
            AllpassFilter((allpassTunings[i] * scale).toInt().coerceAtLeast(16) + spread)
        }
    }

    fun processInterleavedStereo(
        buffer: FloatArray,
        frameCount: Int,
        roomSize: Float,
        damping: Float,
        wetMix: Float
    ) {
        val wet = wetMix.coerceIn(0f, 1f)
        if (wet <= 0.001f) return

        val feedback = 0.70f + roomSize.coerceIn(0f, 1f) * 0.25f
        val damp1 = damping.coerceIn(0f, 0.95f) * 0.45f
        val damp2 = 1f - damp1
        val dry = 1f - wet * 0.35f
        val wetGain = wet * 0.22f

        var idx = 0
        for (i in 0 until frameCount) {
            val inL = buffer[idx]
            val inR = buffer[idx + 1]
            val monoIn = (inL + inR) * 0.5f

            var outL = 0f
            var outR = 0f
            for (c in combL.indices) {
                outL += combL[c].process(monoIn, feedback, damp1, damp2)
                outR += combR[c].process(monoIn, feedback, damp1, damp2)
            }
            for (a in allpassL.indices) {
                outL = allpassL[a].process(outL)
                outR = allpassR[a].process(outR)
            }

            buffer[idx] = inL * dry + outL * wetGain
            buffer[idx + 1] = inR * dry + outR * wetGain
            idx += 2
        }
    }

    fun reset() {
        combL.forEach { it.clear() }
        combR.forEach { it.clear() }
        allpassL.forEach { it.clear() }
        allpassR.forEach { it.clear() }
    }
}
