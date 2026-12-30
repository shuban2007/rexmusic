package com.rexmusic.app.audio.autodj

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import com.rexmusic.app.audio.dsp.ComplexFft
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.FloatBuffer
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class SeparatedStemPair(
    val sampleRate: Int,
    val frameCount: Int,
    val vocalStereoPcm: FloatArray,
    val instrumentalStereoPcm: FloatArray
)

/**
 * Real on-device neural vocal/instrumental stem separator powered by ONNX Runtime Mobile
 * and the optional GitHub-downloaded MIT-licensed `UVR_MDXNET_3_9662.onnx` model pack.
 *
 * Exact STFT configuration verified from model protobuf + UVR5 config:
 * - Tensor input/output: `[1, 4, 2048, 256]` (L_re, L_im, R_re, R_im)
 * - `n_fft = 6144` (exact 3 x 2048 mixed-radix Cooley-Tukey FFT using [ComplexFft])
 * - `hop_length = 1024`, periodic Hann window, `compensation = 1.02`
 *
 * Designed strictly for short transition windows (~5.9s–11.7s tail of outgoing Track A)
 * with low-RAM protection so older devices never crash or stall audio playback.
 */
@Singleton
class OnDeviceStemSeparator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelManager: AiDjModelManager
) {
    private val envLock = Any()
    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private var loadedModelLastModified = 0L

    private val hannWindow: FloatArray by lazy {
        FloatArray(N_FFT) { n ->
            (0.5 - 0.5 * cos(2.0 * PI * n / N_FFT)).toFloat()
        }
    }

    // Precomputed twiddles for 3-point Cooley-Tukey combination (6144 = 3 * 2048)
    private val w1Re = FloatArray(SUB_N) { k -> cos(-2.0 * PI * k / N_FFT).toFloat() }
    private val w1Im = FloatArray(SUB_N) { k -> sin(-2.0 * PI * k / N_FFT).toFloat() }
    private val w2Re = FloatArray(SUB_N) { k -> cos(-4.0 * PI * k / N_FFT).toFloat() }
    private val w2Im = FloatArray(SUB_N) { k -> sin(-4.0 * PI * k / N_FFT).toFloat() }

    private fun hasSufficientFreeMemory(): Boolean {
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            !info.lowMemory && info.availMem >= MIN_FREE_RAM_BYTES
        }.getOrDefault(true)
    }

    private fun ensureSessionLoaded(): OrtSession? {
        if (!modelManager.isPackInstalled) return null
        val file = modelManager.modelFile
        synchronized(envLock) {
            if (ortSession != null && loadedModelLastModified == file.lastModified()) {
                return ortSession
            }
            closeSessionLocked()
            return runCatching {
                val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
                }
                env.createSession(file.absolutePath, opts).also {
                    ortSession = it
                    loadedModelLastModified = file.lastModified()
                }
            }.getOrNull()
        }
    }

    private fun closeSessionLocked() {
        runCatching { ortSession?.close() }
        ortSession = null
        loadedModelLastModified = 0L
    }

    fun releaseSession() {
        synchronized(envLock) { closeSessionLocked() }
    }

    /**
     * Separates a single ~5.9s stereo PCM window (at 44.1 kHz) into clean Vocal + Instrumental stems.
     * Safe to call off the main thread; returns null on low RAM, missing pack, or runtime error.
     */
    suspend fun separateTransitionWindow(
        interleavedStereo: FloatArray,
        frameCount: Int,
        sampleRate: Int = TARGET_SAMPLE_RATE
    ): SeparatedStemPair? = withContext(Dispatchers.IO) {
        if (!modelManager.isPackInstalled || !hasSufficientFreeMemory()) return@withContext null
        val session = ensureSessionLoaded() ?: return@withContext null
        val env = ortEnv ?: return@withContext null

        val chunkFrames = (DIM_T - 1) * HOP_LENGTH + N_FFT
        val padded = FloatArray(chunkFrames * 2)
        val copyFrames = minOf(frameCount, chunkFrames)
        System.arraycopy(interleavedStereo, 0, padded, 0, copyFrames * 2)

        return@withContext runCatching {
            val tensorData = FloatArray(4 * DIM_F * DIM_T)
            val frameReL = FloatArray(N_FFT)
            val frameImL = FloatArray(N_FFT)
            val frameReR = FloatArray(N_FFT)
            val frameImR = FloatArray(N_FFT)

            // Forward STFT (centered/unpadded over chunkFrames -> DIM_T frames)
            for (t in 0 until DIM_T) {
                val startFrame = t * HOP_LENGTH
                for (n in 0 until N_FFT) {
                    val idx = (startFrame + n) * 2
                    val w = hannWindow[n]
                    frameReL[n] = if (idx + 1 < padded.size) padded[idx] * w else 0f
                    frameImL[n] = 0f
                    frameReR[n] = if (idx + 1 < padded.size) padded[idx + 1] * w else 0f
                    frameImR[n] = 0f
                }
                fft6144(frameReL, frameImL, inverse = false)
                fft6144(frameReR, frameImR, inverse = false)
                for (f in 0 until DIM_F) {
                    val off = f * DIM_T + t
                    tensorData[0 * DIM_F * DIM_T + off] = frameReL[f]
                    tensorData[1 * DIM_F * DIM_T + off] = frameImL[f]
                    tensorData[2 * DIM_F * DIM_T + off] = frameReR[f]
                    tensorData[3 * DIM_F * DIM_T + off] = frameImR[f]
                }
            }

            val shape = longArrayOf(1L, 4L, DIM_F.toLong(), DIM_T.toLong())
            val outData: FloatArray = OnnxTensor.createTensor(env, FloatBuffer.wrap(tensorData), shape).use { inputTensor ->
                session.run(mapOf(INPUT_NAME to inputTensor)).use { result ->
                    val outTensor = result[0] as OnnxTensor
                    val buf = outTensor.floatBuffer
                    FloatArray(buf.remaining()).also { buf.get(it) }
                }
            }

            // Inverse STFT with overlap-add (Hann^2 normalization) -> Vocal stem
            val vocalOut = FloatArray(copyFrames * 2)
            val norm = FloatArray(copyFrames)
            val fullBins = N_FFT / 2
            for (t in 0 until DIM_T) {
                frameReL.fill(0f)
                frameImL.fill(0f)
                frameReR.fill(0f)
                frameImR.fill(0f)
                for (f in 0 until DIM_F) {
                    val off = f * DIM_T + t
                    val rl = outData[0 * DIM_F * DIM_T + off] * COMPENSATION
                    val il = outData[1 * DIM_F * DIM_T + off] * COMPENSATION
                    val rr = outData[2 * DIM_F * DIM_T + off] * COMPENSATION
                    val ir = outData[3 * DIM_F * DIM_T + off] * COMPENSATION
                    frameReL[f] = rl
                    frameImL[f] = il
                    frameReR[f] = rr
                    frameImR[f] = ir
                    if (f in 1 until fullBins) {
                        val mirror = N_FFT - f
                        frameReL[mirror] = rl
                        frameImL[mirror] = -il
                        frameReR[mirror] = rr
                        frameImR[mirror] = -ir
                    }
                }
                fft6144(frameReL, frameImL, inverse = true)
                fft6144(frameReR, frameImR, inverse = true)
                val startFrame = t * HOP_LENGTH
                for (n in 0 until N_FFT) {
                    val dst = startFrame + n
                    if (dst >= copyFrames) break
                    val w = hannWindow[n]
                    vocalOut[dst * 2] += frameReL[n] * w
                    vocalOut[dst * 2 + 1] += frameReR[n] * w
                    norm[dst] += w * w
                }
            }

            val instOut = FloatArray(copyFrames * 2)
            for (i in 0 until copyFrames) {
                val denom = norm[i].coerceAtLeast(1e-4f)
                val vl = (vocalOut[i * 2] / denom).coerceIn(-1f, 1f)
                val vr = (vocalOut[i * 2 + 1] / denom).coerceIn(-1f, 1f)
                vocalOut[i * 2] = vl
                vocalOut[i * 2 + 1] = vr
                instOut[i * 2] = (padded[i * 2] - vl).coerceIn(-1f, 1f)
                instOut[i * 2 + 1] = (padded[i * 2 + 1] - vr).coerceIn(-1f, 1f)
            }

            SeparatedStemPair(
                sampleRate = sampleRate,
                frameCount = copyFrames,
                vocalStereoPcm = vocalOut,
                instrumentalStereoPcm = instOut
            )
        }.getOrNull()
    }

    /**
     * Exact mixed-radix 6144-point FFT decomposed into 3 x 2048-point radix-2 FFTs.
     */
    internal fun fft6144(re: FloatArray, im: FloatArray, inverse: Boolean) {
        val e0R = FloatArray(SUB_N); val e0I = FloatArray(SUB_N)
        val e1R = FloatArray(SUB_N); val e1I = FloatArray(SUB_N)
        val e2R = FloatArray(SUB_N); val e2I = FloatArray(SUB_N)
        var i = 0
        while (i < SUB_N) {
            val i0 = i * 3
            e0R[i] = re[i0]; e0I[i] = im[i0]
            e1R[i] = re[i0 + 1]; e1I[i] = im[i0 + 1]
            e2R[i] = re[i0 + 2]; e2I[i] = im[i0 + 2]
            i++
        }
        ComplexFft.fft(e0R, e0I, inverse)
        ComplexFft.fft(e1R, e1I, inverse)
        ComplexFft.fft(e2R, e2I, inverse)

        val cSign = if (inverse) 1f else -1f
        val s3 = (SQRT_3_OVER_2 * cSign).toFloat()
        val inv3 = if (inverse) (1f / 3f) else 1f
        for (k in 0 until SUB_N) {
            val t1r = w1Re[k]; val t1i = if (inverse) -w1Im[k] else w1Im[k]
            val t2r = w2Re[k]; val t2i = if (inverse) -w2Im[k] else w2Im[k]

            val a1R = e1R[k] * t1r - e1I[k] * t1i
            val a1I = e1R[k] * t1i + e1I[k] * t1r
            val a2R = e2R[k] * t2r - e2I[k] * t2i
            val a2I = e2R[k] * t2i + e2I[k] * t2r

            val sumR = a1R + a2R
            val sumI = a1I + a2I
            val diffR = a1R - a2R
            val diffI = a1I - a2I

            val x0R = e0R[k] + sumR
            val x0I = e0I[k] + sumI
            val x1R = e0R[k] - 0.5f * sumR - s3 * diffI
            val x1I = e0I[k] - 0.5f * sumI + s3 * diffR
            val x2R = e0R[k] - 0.5f * sumR + s3 * diffI
            val x2I = e0I[k] - 0.5f * sumI - s3 * diffR

            re[k] = x0R * inv3; im[k] = x0I * inv3
            re[k + SUB_N] = x1R * inv3; im[k + SUB_N] = x1I * inv3
            re[k + 2 * SUB_N] = x2R * inv3; im[k + 2 * SUB_N] = x2I * inv3
        }
    }

    companion object {
        const val TARGET_SAMPLE_RATE = 44100
        const val N_FFT = 6144
        const val SUB_N = 2048
        const val HOP_LENGTH = 1024
        const val DIM_F = 2048
        const val DIM_T = 256
        const val COMPENSATION = 1.02f
        const val INPUT_NAME = "input"
        private const val SQRT_3_OVER_2 = 0.8660254037844386
        private const val MIN_FREE_RAM_BYTES = 500L * 1024L * 1024L
    }
}
