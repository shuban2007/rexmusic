package com.rexmusic.app

import com.rexmusic.app.audio.crossfade.CrossfadeCurve
import com.rexmusic.app.audio.playback.OnlineExoPlayerController
import com.rexmusic.app.audio.silence.SilenceAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class CrossfadeAndSilenceTest {

    @Test
    fun equalPowerCrossfadePreservesConstantPowerAcrossTransition() {
        for (step in 0..20) {
            val t = step / 20f
            val gOut = CrossfadeCurve.equalPowerOut(t)
            val gIn = CrossfadeCurve.equalPowerIn(t)
            val totalPower = gOut * gOut + gIn * gIn
            assertEquals("Equal power failed at t=$t", 1.0f, totalPower, 0.0002f)
        }
    }

    @Test
    fun onlineCrossfadeTimingClampsSafelyAndSuppressesRestartOnDeckAEnd() {
        assertEquals(5_000L, OnlineExoPlayerController.computeClampedCrossfadeDurationMs(5_000L, 10_000L))
        assertEquals(3_800L, OnlineExoPlayerController.computeClampedCrossfadeDurationMs(5_000L, 4_200L))
        assertEquals(1_500L, OnlineExoPlayerController.computeClampedCrossfadeDurationMs(5_000L, 1_000L))

        assertFalse(OnlineExoPlayerController.shouldEmitTrackEnded(crossfadeInProgress = true, isCurrentPlayer = true))
        assertFalse(OnlineExoPlayerController.shouldEmitTrackEnded(crossfadeInProgress = false, isCurrentPlayer = false))
        assertTrue(OnlineExoPlayerController.shouldEmitTrackEnded(crossfadeInProgress = false, isCurrentPlayer = true))
    }

    @Test
    fun detectSilenceSegmentsIdentifiesSilentIntroMidGapAndOutroWithoutClippingMusic() {
        val sr = 8000
        val totalSec = 12
        val samples = FloatArray(sr * totalSec)
        // [0.0s .. 2.0s] -> silence
        // [2.0s .. 5.0s] -> active 440Hz tone
        for (i in (2 * sr) until (5 * sr)) {
            samples[i] = (0.35 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
        }
        // [5.0s .. 7.0s] -> 2.0s completely silent gap
        // [7.0s .. 10.0s] -> active 330Hz tone
        for (i in (7 * sr) until (10 * sr)) {
            samples[i] = (0.30 * sin(2.0 * PI * 330.0 * i / sr)).toFloat()
        }
        // [10.0s .. 12.0s] -> 2.0s silent outro

        val silence = SilenceAnalyzer.detectSilenceSegments(
            mono = samples,
            sampleRate = sr,
            totalDurationMs = totalSec * 1000L
        )
        // Intro skip leaves small pre-roll (~120ms) before 2.0s music start
        assertTrue(
            "Expected leadingSilenceEndMs ~1880ms, was ${silence.leadingSilenceEndMs}",
            silence.leadingSilenceEndMs in 1750L..2000L
        )
        assertEquals(1, silence.midSilenceRanges.size)
        val mid = silence.midSilenceRanges.first()
        assertTrue("Mid gap start should preserve tail (~5150ms), was ${mid.startMs}", mid.startMs in 5050L..5300L)
        assertTrue("Mid gap end should preserve pre-roll (~6880ms), was ${mid.endMs}", mid.endMs in 6750L..7000L)
        assertNotNull(silence.trailingSilenceStartMs)
        assertTrue(
            "Trailing outro cut should preserve ~250ms tail (~10250ms), was ${silence.trailingSilenceStartMs}",
            silence.trailingSilenceStartMs!! in 10_050L..10_400L
        )
    }
}
