package com.rexmusic.app.audio.streaming

import com.rexmusic.app.domain.model.OnlineStreamQuality
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SecondaryInnerTubeRuntimeTest {

    @Before
    fun setUp() {
        InnerTubeClientHealthTracker.resetForTest()
    }

    @After
    fun tearDown() {
        InnerTubeClientHealthTracker.resetForTest()
    }

    @Test
    fun `InnerTubeClientHealthTracker penalizes after repeated 403s and recovers on success`() {
        assertFalse(InnerTubeClientHealthTracker.isClientPenalized("VISIONOS", nowMs = 1_000L))
        InnerTubeClientHealthTracker.recordClient403OrBlock("VISIONOS", nowMs = 1_000L)
        assertFalse("First transient 403 should not globally penalize yet", InnerTubeClientHealthTracker.isClientPenalized("VISIONOS", nowMs = 1_000L))
        InnerTubeClientHealthTracker.recordClient403OrBlock("VISIONOS", nowMs = 2_000L)
        assertTrue(InnerTubeClientHealthTracker.isClientPenalized("VISIONOS", nowMs = 2_000L))
        assertTrue("VISIONOS" in InnerTubeClientHealthTracker.penalizedClients(nowMs = 2_000L))

        // Automatically expires after penalty window
        assertFalse(InnerTubeClientHealthTracker.isClientPenalized("VISIONOS", nowMs = 130_000L))

        // Immediate penalty on HTTP 429 clears on healthy playback
        InnerTubeClientHealthTracker.recordClient403OrBlock("ANDROID_VR", nowMs = 5_000L, immediatePenalty = true)
        assertTrue(InnerTubeClientHealthTracker.isClientPenalized("ANDROID_VR", nowMs = 5_000L))
        InnerTubeClientHealthTracker.recordClientSuccess("ANDROID_VR")
        assertFalse(InnerTubeClientHealthTracker.isClientPenalized("ANDROID_VR", nowMs = 5_000L))
    }

    @Test
    fun `OnlineStreamResolver escalates from excluded primary to secondary runtime and never returns blocked client`() = runTest {
        val resolver = OnlineStreamResolver(mockk(relaxed = true))
        var secondaryCalled = false
        resolver.registerMultiRuntimeProviders(
            primaryInnerTubeProvider = { _, _ ->
                listOf(
                    AudioCandidateDescriptor(
                        url = "https://rr1.googlevideo.com/videoplayback?c=VISIONOS&itag=140",
                        formatName = "M4A AAC",
                        mimeType = "audio/mp4",
                        bitrateKbps = 128,
                        isProgressiveHttp = true,
                        isOpusContainer = false,
                        isM4aContainer = true,
                        itag = 140
                    )
                )
            },
            secondaryInnerTubeProvider = { _, excluded ->
                secondaryCalled = true
                assertTrue("VISIONOS" in excluded)
                listOf(
                    AudioCandidateDescriptor(
                        url = "https://rr2.googlevideo.com/videoplayback?c=WEB_EMBEDDED_PLAYER&itag=251",
                        formatName = "WebM Opus",
                        mimeType = "audio/webm",
                        bitrateKbps = 160,
                        isProgressiveHttp = true,
                        isOpusContainer = true,
                        isM4aContainer = false,
                        itag = 251
                    )
                )
            },
            ytDlpProvider = { emptyList() }
        )

        val res = resolver.resolveAudioStream(
            videoId = "selfAware01",
            quality = OnlineStreamQuality.MEDIUM,
            forceRefresh = true,
            excludedClients = setOf("VISIONOS")
        )
        assertTrue(res.isSuccess)
        assertTrue("Secondary InnerTube Runtime must activate when primary only yields excluded client", secondaryCalled)
        assertTrue(res.getOrThrow().url.contains("c=WEB_EMBEDDED_PLAYER"))
    }

    @Test
    fun `SecondaryInnerTubeRuntime skips excluded clients and parses audio formats cleanly`() = runTest {
        val seenClients = mutableListOf<String>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = request.body.readUtf8()
                if (path.startsWith("/youtubei/v1/visitor_id")) {
                    return MockResponse().setResponseCode(200)
                        .setBody("""{"responseContext":{"visitorData":"sec_vis_123"}}""")
                }
                if (path.startsWith("/youtubei/v1/player")) {
                    val client = Regex(""""clientName":"([^"]+)"""").find(body)?.groupValues?.getOrNull(1).orEmpty()
                    synchronized(seenClients) { seenClients.add(client) }
                    if (client == "ANDROID_CREATOR") {
                        return MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "playabilityStatus": { "status": "OK" },
                              "streamingData": {
                                "adaptiveFormats": [
                                  {
                                    "itag": 251,
                                    "url": "https://rr3.googlevideo.com/videoplayback?c=ANDROID_CREATOR&itag=251",
                                    "mimeType": "audio/webm; codecs=\"opus\"",
                                    "bitrate": 160000
                                  }
                                ]
                              }
                            }
                            """.trimIndent()
                        )
                    }
                    return MockResponse().setResponseCode(200).setBody("""{"playabilityStatus":{"status":"LOGIN_REQUIRED"}}""")
                }
                return MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val runtime = SecondaryInnerTubeRuntime(OkHttpClient())
            val out = runtime.resolveBackupPlayerDescriptors(
                videoId = "gasolina01",
                excludedClients = setOf("WEB_EMBEDDED_PLAYER", "MWEB"),
                baseOriginOverride = server.url("/").toString().trimEnd('/')
            )
            assertTrue(out.isNotEmpty())
            assertTrue(out.first().url.contains("c=ANDROID_CREATOR"))
            assertFalse("WEB_EMBEDDED_PLAYER" in seenClients)
            assertFalse("MWEB" in seenClients)
        } finally {
            server.shutdown()
        }
    }
}
