package com.rexmusic.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.autodj.AiDjModelManager
import com.rexmusic.app.audio.autodj.OnDeviceStemSeparator
import com.rexmusic.app.audio.autodj.TrackVibeClassifier
import com.rexmusic.app.audio.autodj.TrackVibeTag
import com.rexmusic.app.audio.dsp.DjDeckDspProcessor
import com.rexmusic.app.domain.model.DjTransitionStyle
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = RexMusicRobolectricTestApp::class)
class AiDjV1039Test {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun mixedRadixFft6144RoundTripMatchesOriginalSignal() {
        val sep = OnDeviceStemSeparator(context, mockk(relaxed = true))
        val re = FloatArray(6144) { i ->
            (sin(2.0 * PI * 440.0 * i / 44100.0) * 0.6 + sin(2.0 * PI * 120.0 * i / 44100.0) * 0.3).toFloat()
        }
        val orig = re.copyOf()
        val im = FloatArray(6144)
        sep.fft6144(re, im, inverse = false)
        sep.fft6144(re, im, inverse = true)
        var maxErr = 0f
        for (i in re.indices) {
            maxErr = maxOf(maxErr, abs(re[i] - orig[i]))
        }
        assertTrue("Expected mixed-radix 6144 FFT round-trip error < 1e-4, got $maxErr", maxErr < 1e-4f)
    }

    @Test
    fun trackVibeClassifierTagsGenresAndSelectsSmartDjStyles() {
        val clubTrack = OnlineCatalogTrack("v1", "Titanium (Club Mix)", "David Guetta, Sia", durationMs = 240_000L)
        val clubTags = TrackVibeClassifier.classify(clubTrack)
        assertTrue(TrackVibeTag.ELECTRONIC in clubTags || TrackVibeTag.PARTY in clubTags)

        val chillTrack = OnlineCatalogTrack("v2", "Calm Sunset (Slowed + Reverb)", "Lofi Dream", durationMs = 190_000L)
        val chillTags = TrackVibeClassifier.classify(chillTrack)
        assertTrue(TrackVibeTag.CHILL in chillTags)

        // Big BPM jump -> Echo Out Drop
        assertEquals(
            DjTransitionStyle.ECHO_OUT_SLAM,
            TrackVibeClassifier.selectBestTransitionStyle(
                requested = DjTransitionStyle.AUTO,
                tagsA = listOf(TrackVibeTag.HIP_HOP),
                tagsB = listOf(TrackVibeTag.ELECTRONIC),
                bpmA = 88f,
                bpmB = 132f,
                stemPackReady = false,
                stemMashupEnabled = true
            )
        )

        // Vocal/Pop -> Party with AI pack ready -> Stem Vocal Mashup
        assertEquals(
            DjTransitionStyle.STEM_VOCAL_MASHUP,
            TrackVibeClassifier.selectBestTransitionStyle(
                requested = DjTransitionStyle.AUTO,
                tagsA = listOf(TrackVibeTag.POP, TrackVibeTag.VOCAL),
                tagsB = listOf(TrackVibeTag.PARTY, TrackVibeTag.ELECTRONIC),
                bpmA = 122f,
                bpmB = 126f,
                stemPackReady = true,
                stemMashupEnabled = true
            )
        )

        // Requesting Stem Mashup without pack installed falls back safely to Filter Sweep Drop
        assertEquals(
            DjTransitionStyle.FILTER_SWEEP_DROP,
            TrackVibeClassifier.selectBestTransitionStyle(
                requested = DjTransitionStyle.STEM_VOCAL_MASHUP,
                tagsA = listOf(TrackVibeTag.POP),
                tagsB = listOf(TrackVibeTag.PARTY),
                bpmA = 122f,
                bpmB = 124f,
                stemPackReady = false,
                stemMashupEnabled = true
            )
        )
    }

    @Test
    fun djDeckDspProcessorAttenuatesSubBassAndStaysFiniteWithEchoAndFilters() {
        val dsp = DjDeckDspProcessor()
        dsp.configureSampleRate(48000)

        fun runSubBassRms(): Float {
            val frames = 2048
            val buf = FloatArray(frames * 2)
            for (i in 0 until frames) {
                val s = sin(2.0 * PI * 65.0 * i / 48000.0).toFloat() * 0.7f
                buf[i * 2] = s
                buf[i * 2 + 1] = s
            }
            dsp.processStereoFloat(buf, frames)
            var sumSq = 0.0
            for (v in buf) {
                assertTrue("Sample must be finite", v.isFinite())
                sumSq += v * v
            }
            return sqrt(sumSq / buf.size).toFloat()
        }

        // Warm up flat
        val flatRms = runSubBassRms()
        dsp.control.lowGainDb = -36f
        repeat(6) { runSubBassRms() }
        val killedRms = runSubBassRms()
        assertTrue("Expected bass kill to strongly attenuate 65Hz (flat=$flatRms, killed=$killedRms)", killedRms < flatRms * 0.25f)

        // Verify HPF + Echo + gain modulation remain finite
        dsp.control.lowGainDb = 0f
        dsp.control.highPassCutoffHz = 1800f
        dsp.control.echoWetMix = 0.65f
        dsp.control.deckGain = 0.7f
        val afterFx = runSubBassRms()
        assertTrue(afterFx.isFinite())
    }

    @Test
    fun aiDjPackGitHubConstantsAreValidAndExact() {
        assertTrue(AiDjModelManager.GITHUB_PACK_DOWNLOAD_URL.startsWith("https://github.com/shuban2007/rexmusic/releases/download/"))
        assertEquals(29_704_436L, AiDjModelManager.EXPECTED_SIZE_BYTES)
        assertEquals(64, AiDjModelManager.EXPECTED_SHA256.length)
    }
}
