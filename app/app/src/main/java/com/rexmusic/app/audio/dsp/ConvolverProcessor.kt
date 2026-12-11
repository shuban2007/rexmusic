package com.rexmusic.app.audio.dsp

import android.content.Context
import android.net.Uri
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Partitioned Overlap-Save FFT Stereo Impulse Response Convolver.
 * Supports built-in studio/hall/tube-warmth IR presets and user-imported PCM WAV/IRS files.
 */
class ConvolverProcessor {
    private val blockSize = 512
    private val fftSize = blockSize * 2 // 1024

    private var numPartitions = 0
    private var irSpecLReal: Array<FloatArray> = emptyArray()
    private var irSpecLImag: Array<FloatArray> = emptyArray()
    private var irSpecRReal: Array<FloatArray> = emptyArray()
    private var irSpecRImag: Array<FloatArray> = emptyArray()

    private var fdlLReal: Array<FloatArray> = emptyArray()
    private var fdlLImag: Array<FloatArray> = emptyArray()
    private var fdlRReal: Array<FloatArray> = emptyArray()
    private var fdlRImag: Array<FloatArray> = emptyArray()
    private var fdlHead = 0

    private val inBufL = FloatArray(blockSize)
    private val inBufR = FloatArray(blockSize)
    private val prevInL = FloatArray(blockSize)
    private val prevInR = FloatArray(blockSize)
    private val outBufL = FloatArray(blockSize)
    private val outBufR = FloatArray(blockSize)
    private var bufPos = 0

    private val workRealL = FloatArray(fftSize)
    private val workImagL = FloatArray(fftSize)
    private val workRealR = FloatArray(fftSize)
    private val workImagR = FloatArray(fftSize)
    private val accRealL = FloatArray(fftSize)
    private val accImagL = FloatArray(fftSize)
    private val accRealR = FloatArray(fftSize)
    private val accImagR = FloatArray(fftSize)

    private var loadedIrKey: String = ""

    @Synchronized
    fun ensurePresetOrUriLoaded(
        context: Context?,
        irName: String,
        irUri: String?,
        sampleRateHz: Int
    ) {
        val key = "${irName}|${irUri.orEmpty()}|$sampleRateHz"
        if (key == loadedIrKey && numPartitions > 0) return

        val loadedIr = if (!irUri.isNullOrBlank() && context != null) {
            loadWavImpulseFromUri(context, Uri.parse(irUri))
        } else null

        val (irL, irR) = loadedIr ?: synthesizePresetIr(irName, sampleRateHz)
        prepareIrPartitions(irL, irR)
        loadedIrKey = key
    }

    @Synchronized
    fun loadImpulse(irL: FloatArray, irR: FloatArray) {
        prepareIrPartitions(irL, irR)
        loadedIrKey = "custom_${irL.size}"
    }

    private fun prepareIrPartitions(rawL: FloatArray, rawR: FloatArray) {
        val maxSamples = min(rawL.size, 32768).coerceAtLeast(blockSize)
        val count = ((maxSamples + blockSize - 1) / blockSize).coerceAtLeast(1)
        numPartitions = count

        irSpecLReal = Array(count) { FloatArray(fftSize) }
        irSpecLImag = Array(count) { FloatArray(fftSize) }
        irSpecRReal = Array(count) { FloatArray(fftSize) }
        irSpecRImag = Array(count) { FloatArray(fftSize) }

        // Normalize IR energy to keep unity gain
        var energySum = 0.0
        for (i in 0 until min(rawL.size, maxSamples)) {
            energySum += (rawL[i] * rawL[i] + rawR[i] * rawR[i]) * 0.5
        }
        val norm = if (energySum > 1e-6) (1.0 / sqrt(energySum)).toFloat().coerceAtMost(2.5f) else 1f

        for (p in 0 until count) {
            val offset = p * blockSize
            for (i in 0 until blockSize) {
                val srcIdx = offset + i
                irSpecLReal[p][i] = if (srcIdx < rawL.size) rawL[srcIdx] * norm else 0f
                irSpecRReal[p][i] = if (srcIdx < rawR.size) rawR[srcIdx] * norm else 0f
            }
            ComplexFft.fft(irSpecLReal[p], irSpecLImag[p], inverse = false)
            ComplexFft.fft(irSpecRReal[p], irSpecRImag[p], inverse = false)
        }

        fdlLReal = Array(count) { FloatArray(fftSize) }
        fdlLImag = Array(count) { FloatArray(fftSize) }
        fdlRReal = Array(count) { FloatArray(fftSize) }
        fdlRImag = Array(count) { FloatArray(fftSize) }
        fdlHead = 0
        resetBuffers()
    }

    @Synchronized
    fun processInterleavedStereo(buffer: FloatArray, frameCount: Int, wetMix: Float) {
        if (numPartitions == 0 || wetMix <= 0.001f) return
        val wet = wetMix.coerceIn(0f, 1f)
        val dry = 1f - wet * 0.5f

        var idx = 0
        for (i in 0 until frameCount) {
            val dryL = buffer[idx]
            val dryR = buffer[idx + 1]

            inBufL[bufPos] = dryL
            inBufR[bufPos] = dryR
            val convL = outBufL[bufPos]
            val convR = outBufR[bufPos]

            buffer[idx] = dryL * dry + convL * wet
            buffer[idx + 1] = dryR * dry + convR * wet

            bufPos++
            if (bufPos >= blockSize) {
                processBlock()
                bufPos = 0
            }
            idx += 2
        }
    }

    private fun processBlock() {
        // Overlap-Save: [prevBlock, currentBlock]
        for (i in 0 until blockSize) {
            workRealL[i] = prevInL[i]
            workRealL[i + blockSize] = inBufL[i]
            workImagL[i] = 0f
            workImagL[i + blockSize] = 0f

            workRealR[i] = prevInR[i]
            workRealR[i + blockSize] = inBufR[i]
            workImagR[i] = 0f
            workImagR[i + blockSize] = 0f

            prevInL[i] = inBufL[i]
            prevInR[i] = inBufR[i]
        }

        ComplexFft.fft(workRealL, workImagL, inverse = false)
        ComplexFft.fft(workRealR, workImagR, inverse = false)

        workRealL.copyInto(fdlLReal[fdlHead])
        workImagL.copyInto(fdlLImag[fdlHead])
        workRealR.copyInto(fdlRReal[fdlHead])
        workImagR.copyInto(fdlRImag[fdlHead])

        accRealL.fill(0f)
        accImagL.fill(0f)
        accRealR.fill(0f)
        accImagR.fill(0f)

        for (p in 0 until numPartitions) {
            val slot = (fdlHead - p + numPartitions) % numPartitions
            val xLr = fdlLReal[slot]
            val xLi = fdlLImag[slot]
            val hLr = irSpecLReal[p]
            val hLi = irSpecLImag[p]

            val xRr = fdlRReal[slot]
            val xRi = fdlRImag[slot]
            val hRr = irSpecRReal[p]
            val hRi = irSpecRImag[p]

            for (k in 0 until fftSize) {
                accRealL[k] += xLr[k] * hLr[k] - xLi[k] * hLi[k]
                accImagL[k] += xLr[k] * hLi[k] + xLi[k] * hLr[k]
                accRealR[k] += xRr[k] * hRr[k] - xRi[k] * hRi[k]
                accImagR[k] += xRr[k] * hRi[k] + xRi[k] * hRr[k]
            }
        }

        ComplexFft.fft(accRealL, accImagL, inverse = true)
        ComplexFft.fft(accRealR, accImagR, inverse = true)

        for (i in 0 until blockSize) {
            outBufL[i] = accRealL[i + blockSize]
            outBufR[i] = accRealR[i + blockSize]
        }

        fdlHead = (fdlHead + 1) % numPartitions
    }

    private fun resetBuffers() {
        inBufL.fill(0f)
        inBufR.fill(0f)
        prevInL.fill(0f)
        prevInR.fill(0f)
        outBufL.fill(0f)
        outBufR.fill(0f)
        bufPos = 0
    }

    private fun synthesizePresetIr(name: String, sampleRateHz: Int): Pair<FloatArray, FloatArray> {
        val len = when (name) {
            "Warm Tube Chamber" -> (sampleRateHz * 0.08f).toInt()
            "Small Club" -> (sampleRateHz * 0.25f).toInt()
            "Concert Hall" -> (sampleRateHz * 0.55f).toInt()
            else -> (sampleRateHz * 0.16f).toInt() // Studio Room
        }.coerceIn(blockSize, 32768)

        val l = FloatArray(len)
        val r = FloatArray(len)
        l[0] = 0.85f
        r[0] = 0.85f

        var seed = 42L
        fun nextRand(): Float {
            seed = (seed * 6364136223846793005L + 1442695040888963407L)
            return ((seed ushr 33).toInt().toFloat() / Int.MAX_VALUE.toFloat()) * 2f - 1f
        }

        val decayRate = when (name) {
            "Warm Tube Chamber" -> 16.0
            "Small Club" -> 9.0
            "Concert Hall" -> 4.2
            else -> 12.5
        }

        for (i in 1 until len) {
            val t = i.toDouble() / sampleRateHz
            val env = exp(-decayRate * t).toFloat()
            val body = if (name == "Warm Tube Chamber") {
                sin(2.0 * PI * 180.0 * t).toFloat() * 0.18f + nextRand() * 0.12f
            } else {
                nextRand() * 0.35f
            }
            l[i] = body * env
            r[i] = (nextRand() * 0.35f * if (name == "Warm Tube Chamber") 0.35f else 1f) * env
        }
        return l to r
    }

    private fun loadWavImpulseFromUri(context: Context, uri: Uri): Pair<FloatArray, FloatArray>? {
        return runCatching {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            if (bytes.size < 44) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (bb.int != 0x46464952) return null // "RIFF"
            bb.int // chunk size
            if (bb.int != 0x45564157) return null // "WAVE"

            var channels = 1
            var bitsPerSample = 16
            var audioFormat = 1
            var dataOffset = -1
            var dataSize = 0

            while (bb.remaining() >= 8) {
                val chunkId = bb.int
                val chunkSize = bb.int.coerceAtLeast(0)
                if (chunkId == 0x20746D66) { // "fmt "
                    if (bb.remaining() < chunkSize) break
                    val startPos = bb.position()
                    audioFormat = bb.short.toInt() and 0xFFFF
                    channels = (bb.short.toInt() and 0xFFFF).coerceIn(1, 2)
                    bb.int // sampleRate
                    bb.int // byteRate
                    bb.short // blockAlign
                    bitsPerSample = bb.short.toInt() and 0xFFFF
                    bb.position(startPos + chunkSize)
                } else if (chunkId == 0x61746164) { // "data"
                    dataOffset = bb.position()
                    dataSize = min(chunkSize, bb.remaining())
                    break
                } else {
                    val nextPos = (bb.position() + chunkSize).coerceAtMost(bytes.size)
                    bb.position(nextPos)
                }
            }

            if (dataOffset < 0 || dataSize <= 0) return null
            bb.position(dataOffset)
            val bytesPerFrame = channels * (bitsPerSample / 8).coerceAtLeast(1)
            val frames = min(dataSize / bytesPerFrame, 32768)
            val left = FloatArray(frames)
            val right = FloatArray(frames)

            for (i in 0 until frames) {
                val sampleL = readSample(bb, audioFormat, bitsPerSample)
                val sampleR = if (channels == 2) readSample(bb, audioFormat, bitsPerSample) else sampleL
                left[i] = sampleL
                right[i] = sampleR
            }
            left to right
        }.getOrNull()
    }

    private fun readSample(bb: ByteBuffer, format: Int, bits: Int): Float {
        return when {
            format == 3 && bits == 32 && bb.remaining() >= 4 -> bb.float.coerceIn(-1f, 1f)
            bits == 16 && bb.remaining() >= 2 -> bb.short / 32768f
            bits == 24 && bb.remaining() >= 3 -> {
                val b0 = bb.get().toInt() and 0xFF
                val b1 = bb.get().toInt() and 0xFF
                val b2 = bb.get().toInt()
                ((b2 shl 16) or (b1 shl 8) or b0) / 8388608f
            }
            bits == 32 && bb.remaining() >= 4 -> bb.int / 2147483648f
            else -> 0f
        }
    }

    companion object {
        val BUILT_IN_IRS = listOf("Studio Room", "Concert Hall", "Warm Tube Chamber", "Small Club")
    }
}
