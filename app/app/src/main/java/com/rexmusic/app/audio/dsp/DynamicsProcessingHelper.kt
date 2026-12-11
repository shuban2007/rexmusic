package com.rexmusic.app.audio.dsp

import android.media.audiofx.AudioEffect
import android.media.audiofx.DynamicsProcessing
import android.os.Build

/**
 * Queries Android's DynamicsProcessing support (API 28+) and safely attaches an optional
 * transparent hardware monitor/stage when supported, without ever claiming unsupported effects are active.
 */
object DynamicsProcessingHelper {
    private val dynamicsUuid = AudioEffect.EFFECT_TYPE_DYNAMICS_PROCESSING

    fun isSupportedByDevice(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return runCatching {
            AudioEffect.queryEffects()?.any { it.type == dynamicsUuid } == true
        }.getOrDefault(false)
    }

    fun tryAttachSession(audioSessionId: Int): DynamicsProcessing? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || audioSessionId <= 0) return null
        if (!isSupportedByDevice()) return null
        return runCatching {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2,
                false, 0,
                false, 0,
                false, 0,
                false
            ).build()
            DynamicsProcessing(0, audioSessionId, config).apply {
                enabled = false // RexDSP performs all Float32 processing in-pipeline deterministically
            }
        }.getOrNull()
    }
}
