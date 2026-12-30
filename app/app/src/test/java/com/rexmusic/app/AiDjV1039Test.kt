package com.rexmusic.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.autodj.AiDjModelManager
import com.rexmusic.app.audio.autodj.OnDeviceStemSeparator
import com.rexmusic.app.audio.autodj.TrackVibeClassifier
import com.rexmusic.app.audio.autodj.TrackVibeTag
import com.rexmusic.app.audio.dsp.DjDeckDspProcessor
import com.rexmusic.app.audio.playback.OnlineExoPlayerController
import com.rexmusic.app.domain.model.DjTransitionStyle
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import io.mockk.mockk
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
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
        assertEquals("e02220e80d8253f4c2209f8924298b2b686bbdf2868b788ff5500fb9bd94aadc", AiDjModelManager.EXPECTED_SHA256)
        assertEquals(
            "e0ff80000a",
            AiDjModelManager.bytesToHex(byteArrayOf(0xE0.toByte(), 0xFF.toByte(), 0x80.toByte(), 0x00, 0x0A))
        )
    }

    @Test
    fun aiDjManifestFetcherAcceptsFuturePackUpdatesAndFallsBackSafely() {
        val futureSha = "abcdef0123456789".repeat(4)
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    return when (request.path) {
                        "/ok" -> MockResponse()
                            .setResponseCode(200)
                            .setBody(
                                """{"packVersion":"2.0","fileName":"rex-ai-dj-stem-pack-v2.onnx","sizeBytes":12345678,"sha256":"$futureSha"}"""
                            )
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            server.start()
            val mgr = AiDjModelManager(context, OkHttpClient())
            val live = mgr.fetchRemoteManifest(server.url("/ok").toString())
            assertEquals("2.0", live.packVersion)
            assertEquals("rex-ai-dj-stem-pack-v2.onnx", live.fileName)
            assertEquals(12_345_678L, live.sizeBytes)
            assertEquals(futureSha, live.sha256)

            val fb = mgr.fetchRemoteManifest(server.url("/missing").toString())
            assertEquals(AiDjModelManager.EXPECTED_SHA256, fb.sha256)
            assertEquals(AiDjModelManager.EXPECTED_SIZE_BYTES, fb.sizeBytes)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun aiDjDownloaderFollowsRedirectAndFallsBackToChunkedRangeOnTruncatedOrCorruptStream() {
        val payload = ByteArray(1024 * 64 + 321) { i -> ((i * 37 + 13) and 0xFF).toByte() }
        val expectedSha = AiDjModelManager.bytesToHex(MessageDigest.getInstance("SHA-256").digest(payload))
        val tmpDir = File(context.cacheDir, "aidj_dl_test_${System.nanoTime()}").apply { mkdirs() }
        val server = MockWebServer()
        val fullPassHits = AtomicInteger(0)
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path == "/redirect") {
                        return MockResponse()
                            .setResponseCode(302)
                            .addHeader("Location", server.url("/asset").toString())
                    }
                    val range = request.getHeader("Range")
                    if (range != null && range.startsWith("bytes=")) {
                        val parts = range.removePrefix("bytes=").split("-")
                        val start = parts[0].toInt()
                        val end = parts[1].toInt().coerceAtMost(payload.lastIndex)
                        val slice = payload.copyOfRange(start, end + 1)
                        return MockResponse()
                            .setResponseCode(206)
                            .addHeader("Content-Type", "application/octet-stream")
                            .addHeader("Content-Range", "bytes $start-$end/${payload.size}")
                            .setBody(Buffer().write(slice))
                    }
                    val hit = fullPassHits.incrementAndGet()
                    // First attempt simulates corrupted middlebox stream; second fallback uses Range chunks!
                    val bodyBytes = if (hit == 1) payload.copyOf().also { it[100] = (it[100].toInt() xor 0xFF).toByte() } else payload
                    return MockResponse()
                        .setResponseCode(200)
                        .addHeader("Content-Type", "application/octet-stream")
                        .setBody(Buffer().write(bodyBytes))
                }
            }
            server.start()

            val mgr = AiDjModelManager(context, OkHttpClient())
            val target = File(tmpDir, "model.onnx")
            val part = File(tmpDir, "model.onnx.part")
            val downloaded = mgr.downloadAndVerify(
                url = server.url("/redirect").toString(),
                expectedSize = payload.size.toLong(),
                expectedSha256 = expectedSha,
                targetFile = target,
                partFile = part
            )
            assertTrue(downloaded.exists())
            assertEquals(payload.size.toLong(), downloaded.length())
            assertEquals(expectedSha, AiDjModelManager.computeSha256Hex(downloaded))
            assertTrue("Expected single-stream corruption to trigger chunked Range fallback", fullPassHits.get() == 1)
        } finally {
            server.shutdown()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun aiDjDownloaderReportsClearErrorOnCaptivePortalAndPersistentHashMismatch() {
        val payload = ByteArray(1024) { it.toByte() }
        val wrongSha = "0".repeat(64)
        val tmpDir = File(context.cacheDir, "aidj_err_test_${System.nanoTime()}").apply { mkdirs() }
        val server = MockWebServer()
        try {
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    return if (request.path == "/portal") {
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "text/html; charset=utf-8")
                            .setBody("<html>Wi-Fi login</html>")
                    } else {
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Content-Type", "application/octet-stream")
                            .setBody(Buffer().write(payload))
                    }
                }
            }
            server.start()
            val mgr = AiDjModelManager(context, OkHttpClient())

            val portalErr = runCatching {
                mgr.downloadAndVerify(
                    url = server.url("/portal").toString(),
                    expectedSize = payload.size.toLong(),
                    expectedSha256 = wrongSha,
                    targetFile = File(tmpDir, "p.onnx"),
                    partFile = File(tmpDir, "p.onnx.part")
                )
            }.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected HTML portal diagnostic, got: $portalErr", "text/html" in portalErr)

            val shaErr = runCatching {
                mgr.downloadAndVerify(
                    url = server.url("/bad").toString(),
                    expectedSize = payload.size.toLong(),
                    expectedSha256 = wrongSha,
                    targetFile = File(tmpDir, "b.onnx"),
                    partFile = File(tmpDir, "b.onnx.part")
                )
            }.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected diagnostic hash mismatch message, got: $shaErr", "SHA-256 mismatch" in shaErr && "diff@" in shaErr && "exp '0'" in shaErr)
        } finally {
            server.shutdown()
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun onlineCrossfadeTimingHonorsUserDurationAndSuppressesRestartOnDeckAEnd() {
        for (style in DjTransitionStyle.entries) {
            assertEquals(
                "Style $style must honor 5s crossfade without stretching past remaining track length",
                5_000L,
                OnlineExoPlayerController.computeEffectiveCrossfadeMs(style, 5_000L)
            )
        }
        assertEquals(5_000L, OnlineExoPlayerController.computeClampedCrossfadeDurationMs(5_000L, 10_000L))
        assertEquals(3_800L, OnlineExoPlayerController.computeClampedCrossfadeDurationMs(5_000L, 4_200L))
        assertEquals(1_500L, OnlineExoPlayerController.computeClampedCrossfadeDurationMs(5_000L, 1_000L))

        assertFalse(OnlineExoPlayerController.shouldEmitTrackEnded(crossfadeInProgress = true, isCurrentPlayer = true))
        assertFalse(OnlineExoPlayerController.shouldEmitTrackEnded(crossfadeInProgress = false, isCurrentPlayer = false))
        assertTrue(OnlineExoPlayerController.shouldEmitTrackEnded(crossfadeInProgress = false, isCurrentPlayer = true))
    }
}
