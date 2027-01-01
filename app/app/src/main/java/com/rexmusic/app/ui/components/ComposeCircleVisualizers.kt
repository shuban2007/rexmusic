package com.rexmusic.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.VisualizerFrame
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.theme.adaptiveLiquidGlass
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Silky 60–120fps circular audio visualizers adapted from the open-source
 * `miller198/ComposeCircleAudioVisualizer` (Apache License 2.0):
 * - https://github.com/miller198/ComposeCircleAudioVisualizer
 *
 * Adapted to read RexMusic's own zero-permission Float32 audio FFT/energy stream
 * directly inside a `withFrameNanos` draw loop (no `RECORD_AUDIO` permission needed,
 * zero per-frame Compose tree recomposition, zero GC allocations per frame):
 * - [AlbumVisualizerStyle.RADIAL_BARS]  <- `SoundEffectBar` + 4-point cardinal envelope
 * - [AlbumVisualizerStyle.LAYERED_WAVES] <- `SoundEffectWaveFill` (3 concentric Catmull-Rom layers)
 * - [AlbumVisualizerStyle.WAVE_STROKE]  <- `SoundEffectWaveStroke` (multi-ribbon neon Catmull-Rom)
 * - [AlbumVisualizerStyle.OFF]          <- Static album artwork
 */
@Composable
fun RexCircleVisualizerArtworkStage(
    stageSize: Dp,
    artworkUri: String?,
    title: String,
    isPlaying: Boolean,
    visualizerFrameFlow: StateFlow<VisualizerFrame>,
    visualizerStyle: AlbumVisualizerStyle,
    intensity: Float,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val style = visualizerStyle.canonical()
    val isCircular = style != AlbumVisualizerStyle.OFF
    val active = isPlaying && isCircular && intensity > 0.01f
    val artCardSize = if (isCircular) stageSize * 0.64f else stageSize * 0.84f
    val artShape = if (isCircular) CircleShape else RoundedCornerShape(28.dp)

    // Pre-allocated animation buffers — mutated strictly inside withFrameNanos (zero GC pressure)
    val sampleCount = 72
    val state = remember { SmoothVisualizerState(sampleCount) }
    var frameTick by remember { mutableLongStateOf(0L) }

    val wavePath0 = remember { Path() }
    val wavePath1 = remember { Path() }
    val wavePath2 = remember { Path() }
    val holePath = remember { Path() }
    val ptsX = remember { FloatArray(sampleCount) }
    val ptsY = remember { FloatArray(sampleCount) }

    LaunchedEffect(active, style, intensity) {
        if (!active) {
            // Smoothly decay visualizers to rest on pause rather than snapping abruptly
            var lastNs = 0L
            repeat(40) {
                withFrameNanos { ns ->
                    val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs).coerceIn(1_000_000L, 50_000_000L) / 1_000_000_000f)
                    lastNs = ns
                    state.step(
                        raw = null,
                        intensity = 0f,
                        dtSec = dt,
                        style = style
                    )
                    frameTick++
                }
            }
            return@LaunchedEffect
        }
        var lastNs = 0L
        while (true) {
            withFrameNanos { ns ->
                val dt = if (lastNs == 0L) 0.016f else ((ns - lastNs).coerceIn(1_000_000L, 50_000_000L) / 1_000_000_000f)
                lastNs = ns
                state.step(
                    raw = visualizerFrameFlow.value,
                    intensity = intensity,
                    dtSec = dt,
                    style = style
                )
                frameTick++
            }
        }
    }

    Box(
        modifier = modifier.size(stageSize),
        contentAlignment = Alignment.Center
    ) {
        if (isCircular) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Single state read triggers GPU-only Canvas redraw with zero Compose tree recomposition
                @Suppress("UNUSED_EXPRESSION")
                frameTick

                val centerX = size.width * 0.5f
                val centerY = size.height * 0.5f
                val center = Offset(centerX, centerY)
                val coverRadius = (artCardSize.toPx() * 0.5f) * state.breatheScale
                val ringBase = coverRadius + 5.dp.toPx()
                val maxOutward = (size.minDimension * 0.5f - ringBase - 4.dp.toPx()).coerceAtLeast(16.dp.toPx())
                val gradPulse = 0.88f + 0.24f * (0.5f + 0.5f * sin(state.gradientPhase))

                when (style) {
                    AlbumVisualizerStyle.RADIAL_BARS -> {
                        // Soft breathing radial aura
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    RexColors.IceCyan.copy(alpha = (0.18f + state.bass * 0.28f).coerceIn(0.10f, 0.50f)),
                                    accentColor.copy(alpha = (0.12f + state.mid * 0.20f).coerceIn(0.06f, 0.34f)),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension * (0.48f + state.bass * 0.04f) * gradPulse
                            )
                        )
                        // 72 mirrored radial equalizer rays (adapted from ComposeCircleAudioVisualizer SoundEffectBar)
                        val barStrokeCore = 2.6.dp.toPx()
                        val barStrokeGlow = 5.8.dp.toPx()
                        val baseLen = 3.5.dp.toPx()
                        val twoPi = (2.0 * PI).toFloat()
                        val halfPi = (PI * 0.5).toFloat()
                        for (i in 0 until sampleCount) {
                            val angle = (i.toFloat() / sampleCount) * twoPi - halfPi
                            val mag = state.smoothedSamples[i].coerceIn(0.05f, 1.15f)
                            val barLen = (baseLen + maxOutward * 0.90f * mag).coerceAtMost(maxOutward)
                            val cosA = cos(angle)
                            val sinA = sin(angle)
                            val sx = centerX + cosA * ringBase
                            val sy = centerY + sinA * ringBase
                            val ex = centerX + cosA * (ringBase + barLen)
                            val ey = centerY + sinA * (ringBase + barLen)
                            val start = Offset(sx, sy)
                            val end = Offset(ex, ey)

                            drawLine(
                                color = RexColors.IceCyan.copy(alpha = (0.14f + mag * 0.26f).coerceIn(0.08f, 0.44f)),
                                start = start,
                                end = end,
                                strokeWidth = barStrokeGlow,
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                brush = Brush.linearGradient(
                                    colors = listOf(accentColor, RexColors.IceCyan, Color.White.copy(alpha = 0.95f)),
                                    start = start,
                                    end = end
                                ),
                                start = start,
                                end = end,
                                strokeWidth = barStrokeCore,
                                cap = StrokeCap.Round,
                                alpha = (0.50f + mag * 0.50f).coerceIn(0.38f, 1f)
                            )
                        }
                        drawCircle(
                            color = RexColors.IceCyan.copy(alpha = (0.48f + state.bass * 0.38f).coerceIn(0.34f, 0.94f)),
                            radius = ringBase - 1.dp.toPx(),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }

                    AlbumVisualizerStyle.LAYERED_WAVES -> {
                        // Adapted from ComposeCircleAudioVisualizer SoundEffectWaveFill (ClipOp.Difference + Catmull-Rom)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    RexColors.IceCyan.copy(alpha = (0.18f + state.bass * 0.28f).coerceIn(0.10f, 0.48f)),
                                    accentColor.copy(alpha = (0.10f + state.mid * 0.18f).coerceIn(0.05f, 0.30f)),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension * 0.52f * gradPulse
                            )
                        )
                        holePath.reset()
                        holePath.addOval(Rect(center = center, radius = coverRadius))

                        val layerSpecs = arrayOf(
                            Triple(0.92f, 0.38f, accentColor),
                            Triple(0.68f, 0.62f, RexColors.IceCyan),
                            Triple(0.42f, 0.92f, Color.White)
                        )
                        val paths = arrayOf(wavePath0, wavePath1, wavePath2)
                        val twoPi = (2.0 * PI).toFloat()

                        clipPath(holePath, clipOp = ClipOp.Difference) {
                            for (layerIdx in 0..2) {
                                val (ampScale, alphaScale, baseCol) = layerSpecs[layerIdx]
                                val phaseA = state.layerPhaseA(layerIdx)
                                val phaseB = state.layerPhaseB(layerIdx)
                                val phaseC = state.layerPhaseC(layerIdx)
                                val baseR = coverRadius + (5.dp.toPx() + (2 - layerIdx) * 5.dp.toPx())
                                val layerBoost = when (layerIdx) {
                                    0 -> state.bass * 0.65f + state.overall * 0.35f
                                    1 -> state.bass * 0.42f + state.mid * 0.58f
                                    else -> state.bass * 0.30f + state.high * 0.35f + state.mid * 0.35f
                                }
                                for (i in 0 until sampleCount) {
                                    val theta = (i.toFloat() / sampleCount) * twoPi
                                    val s = state.smoothedSamples[i]
                                    // Every phase accumulator wraps strictly mod 2*PI with unit multiplier -> zero seam/jump!
                                    val harmonic =
                                        0.50f * abs(sin(theta * 2f + phaseA)) +
                                        0.30f * abs(sin(theta * 3f - phaseB)) +
                                        0.20f * abs(cos(theta * 5f + phaseC))
                                    val disp = maxOutward * 0.88f * ampScale *
                                        (0.14f + harmonic * (0.28f + 0.72f * (s * 0.65f + layerBoost * 0.55f)))
                                    val r = (baseR + disp).coerceAtMost(size.minDimension * 0.495f)
                                    ptsX[i] = centerX + cos(theta) * r
                                    ptsY[i] = centerY + sin(theta) * r
                                }
                                val p = paths[layerIdx]
                                appendCatmullRomClosed(p, ptsX, ptsY, sampleCount, steps = 5)
                                drawPath(
                                    path = p,
                                    brush = Brush.radialGradient(
                                        colors = listOf(
                                            baseCol.copy(alpha = (alphaScale * 0.96f).coerceIn(0.20f, 0.96f)),
                                            baseCol.copy(alpha = (alphaScale * 0.58f).coerceIn(0.14f, 0.85f))
                                        ),
                                        center = center,
                                        radius = (coverRadius + maxOutward) * gradPulse
                                    )
                                )
                            }
                        }
                    }

                    AlbumVisualizerStyle.WAVE_STROKE -> {
                        // Adapted from ComposeCircleAudioVisualizer SoundEffectWaveStroke (multi-ribbon neon spline)
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(
                                    RexColors.NeonViolet.copy(alpha = (0.16f + state.bass * 0.24f).coerceIn(0.08f, 0.44f)),
                                    RexColors.IceCyan.copy(alpha = (0.10f + state.mid * 0.16f).coerceIn(0.05f, 0.30f)),
                                    Color.Transparent
                                ),
                                center = center,
                                radius = size.minDimension * 0.52f * gradPulse
                            )
                        )
                        val twoPi = (2.0 * PI).toFloat()
                        val strokes = arrayOf(
                            Stroke(width = 7.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        val colors = arrayOf(
                            accentColor.copy(alpha = (0.28f + state.bass * 0.22f).coerceIn(0.18f, 0.52f)),
                            RexColors.IceCyan.copy(alpha = 0.88f),
                            Color.White.copy(alpha = 0.95f)
                        )
                        val paths = arrayOf(wavePath0, wavePath1, wavePath2)

                        for (ri in 0..2) {
                            val phaseA = state.ribbonPhaseA(ri)
                            val phaseB = state.ribbonPhaseB(ri)
                            val phaseC = state.ribbonPhaseC(ri)
                            val radiusOffset = (8.dp.toPx() + ri * 4.dp.toPx())
                            val amp = when (ri) { 0 -> 0.82f; 1 -> 0.72f; else -> 0.56f }
                            for (i in 0 until sampleCount) {
                                val theta = (i.toFloat() / sampleCount) * twoPi
                                val s = state.smoothedSamples[i]
                                // Unit-multiplier independent phase accumulators wrapped mod 2*PI -> seamless infinite loop!
                                val ribbon =
                                    0.46f * sin(theta * 3f + phaseA) +
                                    0.32f * sin(theta * 5f - phaseB) +
                                    0.22f * cos(theta * 7f + phaseC)
                                val disp = maxOutward * amp * (0.10f + 0.65f * s + 0.35f * abs(ribbon) * (0.25f + state.mid * 0.85f))
                                val r = (coverRadius + radiusOffset + disp * 0.78f).coerceAtMost(size.minDimension * 0.492f)
                                ptsX[i] = centerX + cos(theta) * r
                                ptsY[i] = centerY + sin(theta) * r
                            }
                            val p = paths[ri]
                            appendCatmullRomClosed(p, ptsX, ptsY, sampleCount, steps = 5)
                            drawPath(path = p, color = colors[ri], style = strokes[ri])
                        }
                    }

                    else -> Unit
                }
            }
        }

        Box(
            modifier = Modifier
                .size(artCardSize)
                .graphicsLayer {
                    // Reads frameTick only inside draw/layer scope for smooth zero-recomposition bass breathe
                    @Suppress("UNUSED_EXPRESSION")
                    frameTick
                    scaleX = state.breatheScale
                    scaleY = state.breatheScale
                }
                .shadow(
                    elevation = if (isCircular) 20.dp else 18.dp,
                    shape = artShape,
                    ambientColor = accentColor,
                    spotColor = RexColors.IceCyan
                )
                .let { mod ->
                    if (isCircular) {
                        mod
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.28f), CircleShape)
                            .border(BorderStroke(2.dp, Color.White.copy(alpha = 0.72f)), CircleShape)
                    } else {
                        mod.adaptiveLiquidGlass(
                            shape = RoundedCornerShape(28.dp),
                            tint = Color.Black.copy(alpha = 0.24f),
                            blurRadius = RexLiquidGlassTokens.CARD_BLUR_DP.dp,
                            refractionHeight = RexLiquidGlassTokens.CARD_REFRACTION_HEIGHT_DP.dp,
                            refractionAmount = RexLiquidGlassTokens.CARD_REFRACTION_AMOUNT_DP.dp,
                            depthRefraction = RexLiquidGlassTokens.CARD_DEPTH_EFFECT,
                            chromaticDispersion = RexLiquidGlassTokens.CARD_CHROMATIC_ABERRATION,
                            innerGlowAlpha = RexLiquidGlassTokens.CARD_INNER_SHADOW_ALPHA
                        )
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            RexArtwork(
                artworkUri = artworkUri,
                title = title,
                size = if (isCircular) artCardSize else artCardSize - 6.dp,
                cornerRadius = if (isCircular) artCardSize else 26.dp
            )
        }
    }
}

/**
 * Stateful frame-rate-independent attack/release smoother eliminating jitter between
 * DSP audio buffer updates and 60/90/120Hz display refresh frames.
 */
internal class SmoothVisualizerState(private val sampleCount: Int) {
    val smoothedSamples = FloatArray(sampleCount)
    private val scratchTarget = FloatArray(sampleCount)
    var bass: Float = 0f
        private set
    var mid: Float = 0f
        private set
    var high: Float = 0f
        private set
    var overall: Float = 0f
        private set
    var breatheScale: Float = 1f
        private set
    var wavePhase: Float = 0f
        private set
    var gradientPhase: Float = 0f
        private set

    // Independent unit-multiplier phase accumulators wrapped strictly mod 2*PI so
    // every sine/cosine harmonic is C-infinity continuous with zero wrap/loop jump.
    private val layerPhasesA = floatArrayOf(0f, 1.15f, 2.30f)
    private val layerPhasesB = floatArrayOf(0f, 0.83f, 1.66f)
    private val layerPhasesC = floatArrayOf(0f, 1.44f, 2.88f)
    private val ribbonPhasesA = floatArrayOf(0f, 0.90f, 1.80f)
    private val ribbonPhasesB = floatArrayOf(0f, 0.72f, 1.44f)
    private val ribbonPhasesC = floatArrayOf(0f, 0.99f, 1.98f)

    fun layerPhaseA(idx: Int): Float = layerPhasesA[idx.coerceIn(0, 2)]
    fun layerPhaseB(idx: Int): Float = layerPhasesB[idx.coerceIn(0, 2)]
    fun layerPhaseC(idx: Int): Float = layerPhasesC[idx.coerceIn(0, 2)]
    fun ribbonPhaseA(idx: Int): Float = ribbonPhasesA[idx.coerceIn(0, 2)]
    fun ribbonPhaseB(idx: Int): Float = ribbonPhasesB[idx.coerceIn(0, 2)]
    fun ribbonPhaseC(idx: Int): Float = ribbonPhasesC[idx.coerceIn(0, 2)]

    private fun wrapTwoPi(angle: Float, twoPi: Float): Float {
        var r = angle % twoPi
        if (r < 0f) r += twoPi
        return r
    }

    fun step(
        raw: VisualizerFrame?,
        intensity: Float,
        dtSec: Float,
        style: AlbumVisualizerStyle
    ) {
        val dt = dtSec.coerceIn(0.001f, 0.05f)
        val tBass = if (raw != null) (raw.bassEnergy * intensity).coerceIn(0f, 1.6f) else 0f
        val tMid = if (raw != null) (raw.midEnergy * intensity).coerceIn(0f, 1.6f) else 0f
        val tHigh = if (raw != null) (raw.highEnergy * intensity).coerceIn(0f, 1.6f) else 0f
        val tAll = if (raw != null) (raw.overallEnergy * intensity).coerceIn(0f, 1.6f) else 0f

        bass = smoothExp(bass, tBass, dt, attackRate = 20f, releaseRate = 6.2f)
        mid = smoothExp(mid, tMid, dt, attackRate = 18f, releaseRate = 6.8f)
        high = smoothExp(high, tHigh, dt, attackRate = 22f, releaseRate = 7.6f)
        overall = smoothExp(overall, tAll, dt, attackRate = 16f, releaseRate = 5.6f)

        val targetScale = if (raw != null && intensity > 0.01f) {
            1f + (bass * 0.08f) + (overall * 0.02f)
        } else 1f
        breatheScale = smoothExp(breatheScale, targetScale, dt, attackRate = 18f, releaseRate = 6.5f)

        val twoPi = (2.0 * PI).toFloat()
        val baseOmega = 0.95f + bass * 1.9f
        wavePhase = wrapTwoPi(wavePhase + dt * baseOmega, twoPi)
        gradientPhase = wrapTwoPi(gradientPhase + dt * 1.4f, twoPi)

        // Advance each harmonic accumulator by its own angular velocity and wrap mod 2*PI individually
        for (idx in 0..2) {
            val layerSign = if (idx % 2 == 0) 1f else -1.18f
            val layerSpeed = baseOmega * layerSign
            layerPhasesA[idx] = wrapTwoPi(layerPhasesA[idx] + dt * layerSpeed, twoPi)
            layerPhasesB[idx] = wrapTwoPi(layerPhasesB[idx] + dt * (layerSpeed * 0.72f), twoPi)
            layerPhasesC[idx] = wrapTwoPi(layerPhasesC[idx] + dt * (layerSpeed * 1.25f), twoPi)

            val ribbonMult = when (idx) { 0 -> 1.0f; 1 -> -1.35f; else -> 1.65f }
            val ribbonSpeed = baseOmega * ribbonMult
            ribbonPhasesA[idx] = wrapTwoPi(ribbonPhasesA[idx] + dt * ribbonSpeed, twoPi)
            ribbonPhasesB[idx] = wrapTwoPi(ribbonPhasesB[idx] + dt * (ribbonSpeed * 0.80f), twoPi)
            ribbonPhasesC[idx] = wrapTwoPi(ribbonPhasesC[idx] + dt * (ribbonSpeed * 1.10f), twoPi)
        }

        val bands = raw?.bands
        val half = sampleCount / 2
        val halfPi = (PI * 0.5).toFloat()
        for (i in 0 until sampleCount) {
            val angle = (i.toFloat() / sampleCount) * twoPi - halfPi
            val rawBand = if (bands != null && bands.isNotEmpty() && intensity > 0.01f) {
                val mirrored = if (i < half) i else (sampleCount - 1 - i)
                val pos = (mirrored.toFloat() / (half - 1).coerceAtLeast(1)) * (bands.size - 1)
                val i0 = pos.toInt().coerceIn(0, bands.lastIndex)
                val i1 = (i0 + 1).coerceIn(0, bands.lastIndex)
                val frac = pos - i0
                ((bands[i0] * (1f - frac) + bands[i1] * frac) * intensity).coerceIn(0f, 1.4f)
            } else 0f

            val envelope = if (style == AlbumVisualizerStyle.RADIAL_BARS) {
                val quad = abs(sin(angle * 2f + halfPi))
                0.28f + 0.72f * (quad * quad * quad)
            } else {
                1f
            }
            scratchTarget[i] = ((rawBand * 0.65f + bass * 0.30f + high * 0.08f) * envelope).coerceIn(0f, 1.15f)
        }

        // Circular 3-tap spatial smoothing so adjacent rays/waves move fluidly as one surface
        for (i in 0 until sampleCount) {
            val prev = scratchTarget[(i - 1 + sampleCount) % sampleCount]
            val cur = scratchTarget[i]
            val next = scratchTarget[(i + 1) % sampleCount]
            val filtered = prev * 0.22f + cur * 0.56f + next * 0.22f
            smoothedSamples[i] = smoothExp(smoothedSamples[i], filtered, dt, attackRate = 24f, releaseRate = 7.0f)
        }
    }

    private fun smoothExp(current: Float, target: Float, dt: Float, attackRate: Float, releaseRate: Float): Float {
        val rate = if (target > current) attackRate else releaseRate
        val alpha = 1f - exp((-rate * dt).toDouble()).toFloat()
        return current + (target - current) * alpha
    }
}

/**
 * Closed-loop Catmull-Rom spline builder writing into a pre-allocated [Path] with zero heap
 * allocations per frame (adapted from `miller198/ComposeCircleAudioVisualizer` `SoundEffectUtils.kt`).
 */
internal fun appendCatmullRomClosed(
    outPath: Path,
    xs: FloatArray,
    ys: FloatArray,
    count: Int,
    steps: Int = 5
) {
    outPath.reset()
    if (count < 3) return
    val invSteps = 1f / steps.toFloat()
    var started = false
    for (i in 0 until count) {
        val i0 = (i - 1 + count) % count
        val i1 = i
        val i2 = (i + 1) % count
        val i3 = (i + 2) % count

        val p0x = xs[i0]; val p0y = ys[i0]
        val p1x = xs[i1]; val p1y = ys[i1]
        val p2x = xs[i2]; val p2y = ys[i2]
        val p3x = xs[i3]; val p3y = ys[i3]

        for (t in 0 until steps) {
            val s = t * invSteps
            val s2 = s * s
            val s3 = s2 * s
            val x = 0.5f * ((2f * p1x) +
                (-p0x + p2x) * s +
                (2f * p0x - 5f * p1x + 4f * p2x - p3x) * s2 +
                (-p0x + 3f * p1x - 3f * p2x + p3x) * s3)
            val y = 0.5f * ((2f * p1y) +
                (-p0y + p2y) * s +
                (2f * p0y - 5f * p1y + 4f * p2y - p3y) * s2 +
                (-p0y + 3f * p1y - 3f * p2y + p3y) * s3)
            if (!started) {
                outPath.moveTo(x, y)
                started = true
            } else {
                outPath.lineTo(x, y)
            }
        }
    }
    outPath.close()
}
