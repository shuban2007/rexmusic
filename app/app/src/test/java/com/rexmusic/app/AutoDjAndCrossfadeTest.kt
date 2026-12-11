package com.rexmusic.app

import com.rexmusic.app.audio.autodj.AudioTrackAnalyzer
import com.rexmusic.app.audio.autodj.TransitionScorer
import com.rexmusic.app.audio.crossfade.CrossfadeCurve
import com.rexmusic.app.domain.model.AutoDjSettings
import com.rexmusic.app.domain.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

class AutoDjAndCrossfadeTest {

    @Test
    fun equalPowerCrossfadePreservesConstantPowerAcrossTransition() {
        for (step in 0..20) {
            val t = step / 20f
            val gOut = CrossfadeCurve.equalPowerOut(t)
            val gIn = CrossfadeCurve.equalPowerIn(t)
            val totalPower = gOut * gOut + gIn * gIn
            assertEquals("Equal power failed at t=$t", 1.0f, totalPower, 0.0002f)
        }
        assertTrue(CrossfadeCurve.bassSwapOutGainDb(0.8f) < CrossfadeCurve.bassSwapOutGainDb(0.1f))
        assertTrue(CrossfadeCurve.bassSwapInGainDb(0.8f) > CrossfadeCurve.bassSwapInGainDb(0.1f))
    }

    @Test
    fun bpmAnalyzerDetectsSynthesized120BpmPulseTrain() {
        val sr = 11025
        val durationSec = 16
        val samples = FloatArray(sr * durationSec)
        val beatIntervalSamples = sr / 2 // 120 BPM = 2 beats per second

        for (i in samples.indices) {
            val posInBeat = i % beatIntervalSamples
            val env = exp(-posInBeat / (sr * 0.035)).toFloat()
            val tone = sin(2.0 * PI * 90.0 * i / sr).toFloat()
            val harmonic = sin(2.0 * PI * 440.0 * i / sr).toFloat() * 0.12f
            samples[i] = tone * env * 0.65f + harmonic
        }

        val analysis = AudioTrackAnalyzer.analyzePcmSamples(
            mono = samples,
            sampleRate = sr,
            totalDurationMs = durationSec * 1000L
        )
        // Accept 120 BPM or its direct half/double octave within tight tolerance
        val errDirect = abs(analysis.bpm - 120f)
        val errHalf = abs(analysis.bpm - 60f)
        assertTrue(
            "Detected BPM ${analysis.bpm} was not near 120 BPM",
            errDirect <= 4f || errHalf <= 4f
        )
        assertTrue(analysis.energy > 0.05f)
        assertTrue(analysis.outroStartMs > analysis.introEndMs)
    }

    @Test
    fun transitionScorerFavorsCompatibleBpmAndCamelotKeysAndRespectsBounds() {
        val trackA = Track(
            id = 1L, contentUri = "u1", title = "A", artist = "X", album = "Al",
            durationMs = 200_000L, bpm = 124f, energy = 0.72f, musicalKey = "8A", outroStartMs = 185_000L
        )
        val trackBCompatible = Track(
            id = 2L, contentUri = "u2", title = "B", artist = "Y", album = "Al",
            durationMs = 190_000L, bpm = 125f, energy = 0.75f, musicalKey = "8B", introEndMs = 6_000L
        )
        val trackCDistant = Track(
            id = 3L, contentUri = "u3", title = "C", artist = "Z", album = "Al",
            durationMs = 180_000L, bpm = 88f, energy = 0.20f, musicalKey = "3B"
        )

        val settings = AutoDjSettings(autoDjEnabled = true, crossfadeEnabled = true, crossfadeDurationSec = 6f)
        val picked = TransitionScorer.pickBestCandidate(
            current = trackA,
            candidates = listOf(trackCDistant, trackBCompatible),
            recentlyPlayedIds = emptySet(),
            settings = settings
        )
        assertNotNull(picked)
        assertEquals(2L, picked!!.first.id)
        assertTrue(picked.second > 0.85f)

        val plan = TransitionScorer.buildTransitionPlan(trackA, trackBCompatible, settings)
        assertEquals(6_000L, plan.crossfadeDurationMs)
        assertTrue(plan.triggerAtPositionMs in 100_000L..194_000L)
    }

    @Test
    fun automixDisabledProducesNonOverlappingZeroCrossfadePlan() {
        val trackA = Track(
            id = 1L, contentUri = "u1", title = "A", artist = "X", album = "Al",
            durationMs = 200_000L, bpm = 124f, energy = 0.72f, musicalKey = "8A", outroStartMs = 185_000L
        )
        val trackB = Track(
            id = 2L, contentUri = "u2", title = "B", artist = "Y", album = "Al",
            durationMs = 190_000L, bpm = 125f, energy = 0.75f, musicalKey = "8B", introEndMs = 6_000L
        )
        val settings = AutoDjSettings(
            automixEnabled = false,
            autoDjEnabled = true,
            crossfadeEnabled = true,
            crossfadeDurationSec = 8f
        )
        val plan = TransitionScorer.buildTransitionPlan(trackA, trackB, settings)
        assertEquals(0L, plan.crossfadeDurationMs)
        assertEquals(0L, plan.nextEntryOffsetMs)
        assertEquals(200_000L, plan.triggerAtPositionMs)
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

        val silence = AudioTrackAnalyzer.detectSilenceSegments(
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
