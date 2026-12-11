package com.rexmusic.app.audio.crossfade

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

object CrossfadeCurve {
    /**
     * Equal-power outgoing gain: cos(t * pi / 2).
     * Guarantees gainOut^2 + gainIn^2 == 1.0 across t in [0f, 1f].
     */
    fun equalPowerOut(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return cos(clamped * PI * 0.5).toFloat()
    }

    /**
     * Equal-power incoming gain: sin(t * pi / 2).
     */
    fun equalPowerIn(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return sin(clamped * PI * 0.5).toFloat()
    }

    /**
     * DJ Bass-swap attenuation curve for outgoing low-end (<180Hz).
     * Drops outgoing bass cleanly through the center of the mix window so kick drums don't clash.
     */
    fun bassSwapOutGainDb(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return when {
            clamped < 0.25f -> 0f
            clamped > 0.60f -> -24f
            else -> {
                val p = (clamped - 0.25f) / 0.35f
                -24f * p
            }
        }
    }

    /**
     * DJ Bass-swap gain curve for incoming low-end (<180Hz).
     */
    fun bassSwapInGainDb(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        return when {
            clamped < 0.35f -> -24f
            clamped > 0.72f -> 0f
            else -> {
                val p = (clamped - 0.35f) / 0.37f
                -24f * (1f - p)
            }
        }
    }
}
