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
}
