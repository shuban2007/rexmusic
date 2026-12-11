package com.rexmusic.app.audio.dsp

import com.rexmusic.app.domain.model.ParametricFilterType
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Stereo biquad IIR filter (Direct Form II Transposed) with smooth coefficient interpolation
 * to avoid audible zipper noise or clicks when EQ curves or device profiles change.
 */
class BiquadFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    private var targetB0 = 1.0
    private var targetB1 = 0.0
    private var targetB2 = 0.0
    private var targetA1 = 0.0
    private var targetA2 = 0.0

    private var z1L = 0.0
    private var z2L = 0.0
    private var z1R = 0.0
    private var z2R = 0.0

    private var rampSamplesRemaining = 0
    private var rampStepB0 = 0.0
    private var rampStepB1 = 0.0
    private var rampStepB2 = 0.0
    private var rampStepA1 = 0.0
    private var rampStepA2 = 0.0

    var isBypassed: Boolean = true
        private set

    fun setFlat(rampSamples: Int = 0) {
        setTargetCoefficients(1.0, 0.0, 0.0, 0.0, 0.0, rampSamples)
        isBypassed = true
    }

    fun configure(
        filterType: ParametricFilterType,
        sampleRateHz: Int,
        frequencyHz: Float,
        q: Float,
        gainDb: Float,
        rampSamples: Int = (sampleRateHz * 0.04f).toInt()
    ) {
        if (filterType != ParametricFilterType.LOW_PASS &&
            filterType != ParametricFilterType.HIGH_PASS &&
            kotlin.math.abs(gainDb) < 0.05f
        ) {
            setFlat(rampSamples)
            return
        }

        val sr = sampleRateHz.coerceAtLeast(8000).toDouble()
        val freq = frequencyHz.toDouble().coerceIn(20.0, sr * 0.45)
        val safeQ = q.toDouble().coerceIn(0.2, 18.0)
        val a = 10.0.pow(gainDb.toDouble() / 40.0)
        val w0 = 2.0 * PI * freq / sr
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val alpha = sinW0 / (2.0 * safeQ)

        var nb0 = 1.0
        var nb1 = 0.0
        var nb2 = 0.0
        var na0 = 1.0
        var na1 = 0.0
        var na2 = 0.0

        when (filterType) {
            ParametricFilterType.PEAKING -> {
                nb0 = 1.0 + alpha * a
                nb1 = -2.0 * cosW0
                nb2 = 1.0 - alpha * a
                na0 = 1.0 + alpha / a
                na1 = -2.0 * cosW0
                na2 = 1.0 - alpha / a
            }
            ParametricFilterType.LOW_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                nb0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                nb1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                nb2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                na0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                na1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                na2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            ParametricFilterType.HIGH_SHELF -> {
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                nb0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                nb1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                nb2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                na0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                na1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                na2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            ParametricFilterType.LOW_PASS -> {
                nb0 = (1.0 - cosW0) / 2.0
                nb1 = 1.0 - cosW0
                nb2 = (1.0 - cosW0) / 2.0
                na0 = 1.0 + alpha
                na1 = -2.0 * cosW0
                na2 = 1.0 - alpha
            }
            ParametricFilterType.HIGH_PASS -> {
                nb0 = (1.0 + cosW0) / 2.0
                nb1 = -(1.0 + cosW0)
                nb2 = (1.0 + cosW0) / 2.0
                na0 = 1.0 + alpha
                na1 = -2.0 * cosW0
                na2 = 1.0 - alpha
            }
        }

        val invA0 = 1.0 / na0
        setTargetCoefficients(
            nb0 * invA0,
            nb1 * invA0,
            nb2 * invA0,
            na1 * invA0,
            na2 * invA0,
            rampSamples
        )
        isBypassed = false
    }

    private fun setTargetCoefficients(
        tb0: Double,
        tb1: Double,
        tb2: Double,
        ta1: Double,
        ta2: Double,
        rampSamples: Int
    ) {
        targetB0 = tb0
        targetB1 = tb1
        targetB2 = tb2
        targetA1 = ta1
        targetA2 = ta2
        if (rampSamples <= 1) {
            b0 = tb0
            b1 = tb1
            b2 = tb2
            a1 = ta1
            a2 = ta2
            rampSamplesRemaining = 0
        } else {
            val inv = 1.0 / rampSamples
            rampStepB0 = (tb0 - b0) * inv
            rampStepB1 = (tb1 - b1) * inv
            rampStepB2 = (tb2 - b2) * inv
            rampStepA1 = (ta1 - a1) * inv
            rampStepA2 = (ta2 - a2) * inv
            rampSamplesRemaining = rampSamples
        }
    }

    fun processInterleavedStereo(buffer: FloatArray, frameCount: Int) {
        if (isBypassed && rampSamplesRemaining == 0) return

        var idx = 0
        for (i in 0 until frameCount) {
            if (rampSamplesRemaining > 0) {
                b0 += rampStepB0
                b1 += rampStepB1
                b2 += rampStepB2
                a1 += rampStepA1
                a2 += rampStepA2
                rampSamplesRemaining--
                if (rampSamplesRemaining == 0) {
                    b0 = targetB0
                    b1 = targetB1
                    b2 = targetB2
                    a1 = targetA1
                    a2 = targetA2
                }
            }

            val inL = buffer[idx].toDouble()
            val outL = b0 * inL + z1L
            z1L = b1 * inL - a1 * outL + z2L
            z2L = b2 * inL - a2 * outL

            val inR = buffer[idx + 1].toDouble()
            val outR = b0 * inR + z1R
            z1R = b1 * inR - a1 * outR + z2R
            z2R = b2 * inR - a2 * outR

            buffer[idx] = outL.toFloat()
            buffer[idx + 1] = outR.toFloat()
            idx += 2
        }

        // Prevent denormals
        if (kotlin.math.abs(z1L) < 1e-18) z1L = 0.0
        if (kotlin.math.abs(z2L) < 1e-18) z2L = 0.0
        if (kotlin.math.abs(z1R) < 1e-18) z1R = 0.0
        if (kotlin.math.abs(z2R) < 1e-18) z2R = 0.0
    }

    fun resetState() {
        z1L = 0.0
        z2L = 0.0
        z1R = 0.0
        z2R = 0.0
    }
}
