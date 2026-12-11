package com.rexmusic.app.audio.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-Kotlin Radix-2 Cooley-Tukey FFT used for spectral analysis (BPM/onset/key)
 * and partitioned FIR convolution.
 */
object ComplexFft {
    fun fft(real: FloatArray, imag: FloatArray, inverse: Boolean = false) {
        val n = real.size
        require(n > 0 && (n and (n - 1)) == 0) { "FFT size must be a power of 2, was $n" }

        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]
                real[i] = real[j]
                real[j] = tr
                val ti = imag[i]
                imag[i] = imag[j]
                imag[j] = ti
            }
        }

        val sign = if (inverse) 1.0 else -1.0
        var len = 2
        while (len <= n) {
            val angle = sign * 2.0 * PI / len
            val wLenR = cos(angle).toFloat()
            val wLenI = sin(angle).toFloat()
            val half = len shr 1
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                for (k in 0 until half) {
                    val evenIdx = i + k
                    val oddIdx = evenIdx + half
                    val uR = real[evenIdx]
                    val uI = imag[evenIdx]
                    val vR = real[oddIdx] * wR - imag[oddIdx] * wI
                    val vI = real[oddIdx] * wI + imag[oddIdx] * wR
                    real[evenIdx] = uR + vR
                    imag[evenIdx] = uI + vI
                    real[oddIdx] = uR - vR
                    imag[oddIdx] = uI - vI

                    val nextWR = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }

        if (inverse) {
            val invN = 1f / n.toFloat()
            for (i in 0 until n) {
                real[i] *= invN
                imag[i] *= invN
            }
        }
    }
}
