package com.rexmusic.app.data.youtube

import android.annotation.SuppressLint
import android.content.Context
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class YouTubeMusicPlaybackHistoryTest {

    private lateinit var context: Context
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var database: RexMusicDatabase
    private lateinit var mockServer: MockWebServer
    private lateinit var ytRepo: YouTubeMusicRepository
    private lateinit var onlineRepo: YouTubeMusicOnlineRepository
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val recordedRequests = CopyOnWriteArrayList<CapturedRequest>()

    private data class CapturedRequest(
        val method: String,
        val path: String,
        val query: String,
        val url: okhttp3.HttpUrl,
        val headers: Map<String, String>
    )

    @Before
    @SuppressLint("RestrictedApi")
    fun setup() {
        ArchTaskExecutor.getInstance().setDelegate(
            object : TaskExecutor() {
                override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
                override fun postToMainThread(runnable: Runnable) = runnable.run()
                override fun isMainThread(): Boolean = true
            }
        )
        context = ApplicationProvider.getApplicationContext()
        prefsRepo = UserPreferencesRepository(context)
        database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        recordedRequests.clear()

        mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val reqUrl = request.requestUrl!!
                val headerMap = LinkedHashMap<String, String>()
                for (i in 0 until request.headers.size) {
                    headerMap[request.headers.name(i).lowercase(Locale.US)] = request.headers.value(i)
                }
                recordedRequests.add(
                    CapturedRequest(
                        method = request.method.orEmpty(),
                        path = reqUrl.encodedPath,
                        query = reqUrl.encodedQuery.orEmpty(),
                        url = reqUrl,
                        headers = headerMap
                    )
                )
                return when {
                    reqUrl.encodedPath.startsWith("/youtubei/v1/account/account_menu") -> {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "actions": [{
                                "openPopupAction": {
                                  "popup": {
                                    "multiPageMenuRenderer": {
                                      "header": {
                                        "activeAccountHeaderRenderer": {
                                          "accountName": { "runs": [{ "text": "Recap User" }] },
                                          "channelHandle": { "runs": [{ "text": "@recapuser" }] }
                                        }
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                            """.trimIndent()
                        )
                    }
                    reqUrl.encodedPath.startsWith("/youtubei/v1/player") -> {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "videoDetails": {
                                "videoId": "vid_recap_42",
                                "lengthSeconds": "210"
                              },
                              "playbackTracking": {
                                "videostatsPlaybackUrl": {
                                  "baseUrl": "https://s.youtube.com/api/stats/playback?cl=777&docid=vid_recap_42&ei=abc123"
                                },
                                "videostatsWatchtimeUrl": {
                                  "baseUrl": "https://s.youtube.com/api/stats/watchtime?cl=777&docid=vid_recap_42&ei=abc123"
                                },
                                "videostatsScheduledFlushWalltimeSeconds": [10, 20, 30],
                                "videostatsDefaultFlushIntervalSeconds": 40
                              }
                            }
                            """.trimIndent()
                        )
                    }
                    reqUrl.encodedPath.startsWith("/api/stats/playback") -> MockResponse().setResponseCode(204)
                    reqUrl.encodedPath.startsWith("/api/stats/watchtime") -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }
        mockServer.start()

        val serverUrl = mockServer.url("/")
        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val rewritten = req.url.newBuilder()
                    .scheme(serverUrl.scheme)
                    .host(serverUrl.host)
                    .port(serverUrl.port)
                    .build()
                chain.proceed(req.newBuilder().url(rewritten).build())
            }
            .build()

        val libraryRepo = mockk<LibraryRepository>(relaxed = true)
        ytRepo = YouTubeMusicRepository(
            prefsRepo = prefsRepo,
            youtubeDao = database.youtubeImportDao(),
            playlistDao = database.playlistDao(),
            libraryRepository = libraryRepo,
            okHttpClient = okHttp,
            json = json
        )
        ytRepo.innerTubeBaseUrlOverride = serverUrl.toString().trimEnd('/')
        onlineRepo = YouTubeMusicOnlineRepository(
            youtubeRepo = ytRepo,
            youtubeDao = database.youtubeImportDao(),
            libraryRepository = libraryRepo,
            okHttpClient = okHttp
        )

        runBlocking {
            prefsRepo.setOnlineModeEnabled(true)
            prefsRepo.setActiveOnlineSource("YOUTUBE_MUSIC")
            prefsRepo.setShareListeningActivity(true)
            assertTrue(
                ytRepo.completeLoginFromBrowserCapture(
                    rawCookieInput = "SAPISID=sap_test; __Secure-1PAPISID=sap_1p; __Secure-3PAPISID=sap_3p; SID=sid_test",
                    visitorData = "CgtVisitorData123",
                    clientVersion = "1.20260401.01.00",
                    dataSyncId = "105551234567890||998877665544",
                    authUserIndex = "2"
                ).isSuccess
            )
            recordedRequests.clear()
        }
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        runCatching {
            runBlocking {
                prefsRepo.clearYouTubeMusicSession()
                prefsRepo.setOnlineModeEnabled(false)
                prefsRepo.setShareListeningActivity(true)
                prefsRepo.setActiveOnlineSource("YOUTUBE_MUSIC")
            }
        }
        runCatching { mockServer.shutdown() }
        runCatching { database.close() }
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    @Test
    fun helperRewritesStatsHostPreservesParamsAndFormatsLocaleSafeSeconds() {
        val originalLocale = Locale.getDefault()
        try {
            // Ensure decimal separator is always "." even on European locales
            Locale.setDefault(Locale.FRANCE)
            val playerRoot = json.parseToJsonElement(
                """
                {
                  "videoDetails": { "lengthSeconds": "215" },
                  "playbackTracking": {
                    "videostatsPlaybackUrl": { "baseUrl": "https://s.youtube.com/api/stats/playback?cl=42&docid=trk1&ei=e1" },
                    "videostatsWatchtimeUrl": { "baseUrl": "https://s.youtube.com/api/stats/watchtime?cl=42&docid=trk1&ei=e1" },
                    "videostatsScheduledFlushWalltimeSeconds": [10, 20, 30],
                    "videostatsDefaultFlushIntervalSeconds": 40
                  }
                }
                """.trimIndent()
            ).jsonObject

            val tracking = YouTubeMusicPlaybackTrackingHelper.parsePlaybackTracking("trk1", playerRoot)
            assertNotNull(tracking)
            assertEquals(listOf(10, 20, 30), tracking!!.scheduledFlushWalltimeSeconds)
            assertEquals(40, tracking.defaultFlushIntervalSeconds)
            assertEquals(215L, tracking.durationSeconds)

            val cpn = "AbCdEfGhIjKlMnOp"
            val playbackUrl = YouTubeMusicPlaybackTrackingHelper.buildPlaybackUrl(
                tracking = tracking,
                params = YouTubePlaybackPingParams(cpn = cpn, currentTimeMs = 3_250L, realTimeMs = 3_400L, isPlaying = true),
                clientVersion = "1.20260401.01.00"
            )!!
            assertEquals("music.youtube.com", playbackUrl.host)
            assertEquals("https", playbackUrl.scheme)
            assertEquals("42", playbackUrl.queryParameter("cl"))
            assertEquals("trk1", playbackUrl.queryParameter("docid"))
            assertEquals("e1", playbackUrl.queryParameter("ei"))
            assertEquals("2", playbackUrl.queryParameter("ver"))
            assertEquals(cpn, playbackUrl.queryParameter("cpn"))
            assertEquals("WEB_REMIX", playbackUrl.queryParameter("c"))
            assertEquals("1.20260401.01.00", playbackUrl.queryParameter("cver"))
            assertEquals("yt", playbackUrl.queryParameter("ns"))
            assertEquals("detailpage", playbackUrl.queryParameter("el"))
            assertEquals("3.250", playbackUrl.queryParameter("cmt"))
            assertEquals("3.400", playbackUrl.queryParameter("rt"))
            assertEquals("playing", playbackUrl.queryParameter("state"))
            assertEquals("215", playbackUrl.queryParameter("len"))

            val watchtimeUrl = YouTubeMusicPlaybackTrackingHelper.buildWatchtimeUrl(
                tracking = tracking,
                params = YouTubeWatchtimePingParams(
                    cpn = cpn,
                    segmentStartMs = 10_500L,
                    segmentEndMs = 20_750L,
                    currentTimeMs = 20_750L,
                    realTimeMs = 21_000L,
                    isPlaying = false,
                    isFinal = true
                ),
                clientVersion = "1.20260401.01.00"
            )!!
            assertEquals("music.youtube.com", watchtimeUrl.host)
            assertEquals(cpn, watchtimeUrl.queryParameter("cpn"))
            assertEquals("10.500", watchtimeUrl.queryParameter("st"))
            assertEquals("20.750", watchtimeUrl.queryParameter("et"))
            assertEquals("20.750", watchtimeUrl.queryParameter("cmt"))
            assertEquals("21.000", watchtimeUrl.queryParameter("rt"))
            assertEquals("paused", watchtimeUrl.queryParameter("state"))
            assertEquals("1", watchtimeUrl.queryParameter("final"))

            // Non-YouTube hosts (e.g. MockWebServer localhost) must remain untouched
            val local = YouTubeMusicPlaybackTrackingHelper.normalizeTrackingBaseUrl("http://127.0.0.1:8080/api/stats/playback?docid=x")!!
            assertEquals("127.0.0.1", local.host)
            assertEquals(8080, local.port)
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun authenticatedStatsRequestReturnsNullWithoutSapisidCookies() {
        val url = "https://music.youtube.com/api/stats/playback?docid=abc".toHttpUrl()
        val missingAuthCreds = YouTubeMusicCredentials(cookieHeader = "PREF=123; YSC=456")
        assertNull(
            YouTubeMusicPlaybackTrackingHelper.buildAuthenticatedStatsRequest(
                url = url,
                creds = missingAuthCreds,
                userAgent = "TestUA"
            )
        )
    }

    @Test
    fun playbackAndWatchtimePingsIncludeAuthHeadersConsistentCpnAndCompletionFinalFlag() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val livePosMs = AtomicLong(0L)

        val reporter = YouTubeMusicPlaybackHistoryReporter(
            scope = this,
            isReportingAllowed = { prefsRepo.preferences.first().shareListeningActivity },
            fetchTracking = onlineRepo::fetchPlaybackTracking,
            sendPlaybackPing = onlineRepo::sendVideostatsPlaybackPing,
            sendWatchtimePing = onlineRepo::sendVideostatsWatchtimePing,
            positionProvider = { livePosMs.get() },
            nowMs = { testScheduler.currentTime },
            initialPlaybackDelayMs = 3_000L,
            heartbeatTickMs = 1_000L,
            ioDispatcher = dispatcher
        )

        reporter.startSession(
            videoId = "vid_recap_42",
            durationMs = 210_000L,
            initialPositionMs = 0L,
            isPlaying = true
        )

        // Advance through 3s initial playback threshold
        livePosMs.set(3_000L)
        advanceTimeBy(3_100L)
        awaitCondition("Expected /api/stats/playback ping") {
            recordedRequests.any { it.path.startsWith("/api/stats/playback") }
        }

        val playerReq = recordedRequests.firstOrNull { it.path.startsWith("/youtubei/v1/player") }
        assertNotNull("Expected authenticated /youtubei/v1/player request", playerReq)
        val playbackReq = recordedRequests.firstOrNull { it.path.startsWith("/api/stats/playback") }
        assertNotNull("Expected /api/stats/playback ping", playbackReq)

        val cpn = playbackReq!!.url.queryParameter("cpn")
        assertNotNull(cpn)
        assertEquals(16, cpn!!.length)
        assertAuthHeaders(playbackReq)
        assertEquals("2", playbackReq.url.queryParameter("ver"))
        assertEquals("WEB_REMIX", playbackReq.url.queryParameter("c"))
        assertEquals("yt", playbackReq.url.queryParameter("ns"))
        assertEquals("detailpage", playbackReq.url.queryParameter("el"))
        assertEquals("playing", playbackReq.url.queryParameter("state"))
        assertEquals("3.000", playbackReq.url.queryParameter("cmt"))

        // Advance to 10s scheduled watchtime flush
        livePosMs.set(10_000L)
        advanceTimeBy(7_000L)
        awaitCondition("Expected 10s watchtime ping") {
            recordedRequests.count { it.path.startsWith("/api/stats/watchtime") } >= 1
        }

        // Advance to 20s scheduled watchtime flush
        livePosMs.set(20_000L)
        advanceTimeBy(10_000L)
        awaitCondition("Expected 20s watchtime ping") {
            recordedRequests.count { it.path.startsWith("/api/stats/watchtime") } >= 2
        }

        // Finish track at 35s
        livePosMs.set(35_000L)
        reporter.finishCurrentSession(35_000L)
        awaitCondition("Expected final completion watchtime ping") {
            recordedRequests.count { it.path.startsWith("/api/stats/watchtime") } >= 3
        }

        val watchtimeReqs = recordedRequests.filter { it.path.startsWith("/api/stats/watchtime") }
        assertTrue("Expected at least 3 watchtime pings (10s, 20s, final), got ${watchtimeReqs.size}", watchtimeReqs.size >= 3)

        watchtimeReqs.forEach { req ->
            assertAuthHeaders(req)
            assertEquals("Same cpn must be reused across playback and watchtime pings", cpn, req.url.queryParameter("cpn"))
            assertEquals("2", req.url.queryParameter("ver"))
            assertEquals("WEB_REMIX", req.url.queryParameter("c"))
            assertEquals("vid_recap_42", req.url.queryParameter("docid"))
        }

        val firstWt = watchtimeReqs[0]
        assertEquals("0.000", firstWt.url.queryParameter("st"))
        assertEquals("10.000", firstWt.url.queryParameter("et"))
        assertEquals("playing", firstWt.url.queryParameter("state"))

        val secondWt = watchtimeReqs[1]
        assertEquals("10.000", secondWt.url.queryParameter("st"))
        assertEquals("20.000", secondWt.url.queryParameter("et"))

        val finalWt = watchtimeReqs.last()
        assertEquals("20.000", finalWt.url.queryParameter("st"))
        assertEquals("35.000", finalWt.url.queryParameter("et"))
        assertEquals("35.000", finalWt.url.queryParameter("cmt"))
        assertEquals("paused", finalWt.url.queryParameter("state"))
        assertEquals("1", finalWt.url.queryParameter("final"))
    }

    @Test
    fun shareListeningActivityOffEmitsZeroRequestsIncludingMidSongToggle() = runTest {
        runBlocking {
            prefsRepo.setShareListeningActivity(false)
            assertFalse(prefsRepo.preferences.first().shareListeningActivity)
        }

        // Direct repository call must also emit ZERO pings
        val directResult = onlineRepo.reportPlaybackHistory("vid_recap_42").getOrThrow()
        assertFalse(directResult)
        assertTrue("Expected zero requests when shareListeningActivity is OFF", recordedRequests.isEmpty())

        val dispatcher = StandardTestDispatcher(testScheduler)
        val livePosMs = AtomicLong(0L)
        val reporter = YouTubeMusicPlaybackHistoryReporter(
            scope = this,
            isReportingAllowed = { prefsRepo.preferences.first().shareListeningActivity },
            fetchTracking = onlineRepo::fetchPlaybackTracking,
            sendPlaybackPing = onlineRepo::sendVideostatsPlaybackPing,
            sendWatchtimePing = onlineRepo::sendVideostatsWatchtimePing,
            positionProvider = { livePosMs.get() },
            nowMs = { testScheduler.currentTime },
            initialPlaybackDelayMs = 3_000L,
            heartbeatTickMs = 1_000L,
            ioDispatcher = dispatcher
        )

        reporter.startSession("vid_recap_42", 210_000L, 0L, isPlaying = true)
        livePosMs.set(35_000L)
        advanceTimeBy(35_000L)
        reporter.finishCurrentSession(35_000L)
        runCurrent()
        Thread.sleep(100L)
        runCurrent()
        assertTrue("Expected zero HTTP calls when shareListeningActivity is OFF", recordedRequests.isEmpty())

        // Now turn ON, start playback, verify initial ping fires, then turn OFF mid-song and verify zero further pings!
        // Use runBlocking around DataStore disk IO so TestCoroutineScheduler cannot auto-advance virtual time mid-edit.
        runBlocking {
            prefsRepo.setShareListeningActivity(true)
            assertTrue(prefsRepo.preferences.first().shareListeningActivity)
        }
        livePosMs.set(0L)
        reporter.startSession("vid_recap_42", 210_000L, 0L, isPlaying = true)
        livePosMs.set(3_500L)
        advanceTimeBy(3_500L)
        awaitCondition("Expected player + playback requests after enabling") {
            recordedRequests.any { it.path.startsWith("/youtubei/v1/player") } &&
                recordedRequests.any { it.path.startsWith("/api/stats/playback") }
        }

        val countAfterStart = recordedRequests.size
        assertTrue("Expected player + playback requests after enabling", countAfterStart >= 2)

        runBlocking {
            prefsRepo.setShareListeningActivity(false)
            assertFalse(prefsRepo.preferences.first().shareListeningActivity)
        }
        livePosMs.set(25_000L)
        advanceTimeBy(25_000L)
        reporter.finishCurrentSession(25_000L)
        runCurrent()
        Thread.sleep(100L)
        runCurrent()

        assertEquals(
            "Expected zero additional pings after turning shareListeningActivity OFF mid-song; captured=${recordedRequests.map { "${it.method} ${it.path}?${it.query}" }}",
            countAfterStart,
            recordedRequests.size
        )
    }

    @Test
    fun pauseBeforeThresholdResumesWithoutDroppingAndSeekFlushesSegmentCleanly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val livePosMs = AtomicLong(0L)

        val reporter = YouTubeMusicPlaybackHistoryReporter(
            scope = this,
            isReportingAllowed = { true },
            fetchTracking = onlineRepo::fetchPlaybackTracking,
            sendPlaybackPing = onlineRepo::sendVideostatsPlaybackPing,
            sendWatchtimePing = onlineRepo::sendVideostatsWatchtimePing,
            positionProvider = { livePosMs.get() },
            nowMs = { testScheduler.currentTime },
            initialPlaybackDelayMs = 3_000L,
            heartbeatTickMs = 1_000L,
            ioDispatcher = dispatcher
        )

        reporter.startSession("vid_recap_42", 210_000L, 0L, isPlaying = true)
        livePosMs.set(2_000L)
        advanceTimeBy(2_000L)
        runCurrent()

        // Pause at 2s (before 3s threshold) for 10s — must NOT fire yet, must NOT drop the play
        reporter.updatePlayingState(isPlaying = false, currentPositionMs = 2_000L)
        advanceTimeBy(10_000L)
        runCurrent()
        assertTrue("Paused before threshold must not report yet", recordedRequests.isEmpty())

        // Resume and play 2s more (4s active total) — playback ping MUST fire now!
        reporter.updatePlayingState(isPlaying = true, currentPositionMs = 2_000L)
        livePosMs.set(4_000L)
        advanceTimeBy(2_000L)
        awaitCondition("Expected playback ping after resume") {
            recordedRequests.any { it.path.startsWith("/api/stats/playback") }
        }
        assertEquals(1, recordedRequests.count { it.path.startsWith("/api/stats/playback") })

        // Play to 8s, then seek forward to 120s — must flush [0..8] before starting fresh at 120s
        livePosMs.set(8_000L)
        reporter.onSeek(previousPositionMs = 8_000L, newPositionMs = 120_000L)
        livePosMs.set(120_000L)
        awaitCondition("Expected watchtime flush on seek") {
            recordedRequests.any { it.path.startsWith("/api/stats/watchtime") }
        }

        val seekFlush = recordedRequests.lastOrNull { it.path.startsWith("/api/stats/watchtime") }
        assertNotNull("Expected watchtime flush on seek", seekFlush)
        assertEquals("0.000", seekFlush!!.url.queryParameter("st"))
        assertEquals("8.000", seekFlush.url.queryParameter("et"))
        assertEquals("120.000", seekFlush.url.queryParameter("cmt"))

        // Pause at 125s — must flush [120..125] with state=paused (no bogus 8..125 jump!)
        livePosMs.set(125_000L)
        reporter.updatePlayingState(isPlaying = false, currentPositionMs = 125_000L)
        awaitCondition("Expected watchtime flush on pause") {
            recordedRequests.count { it.path.startsWith("/api/stats/watchtime") } >= 2
        }

        val pauseFlush = recordedRequests.last { it.path.startsWith("/api/stats/watchtime") }
        assertEquals("120.000", pauseFlush.url.queryParameter("st"))
        assertEquals("125.000", pauseFlush.url.queryParameter("et"))
        assertEquals("paused", pauseFlush.url.queryParameter("state"))

        reporter.cancelWithoutFlush()
    }

    @Test
    fun replayGeneratesFreshCpnAndCancelWithoutFlushEmitsZeroTrailingPings() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val livePosMs = AtomicLong(0L)
        val allowed = AtomicBoolean(true)

        val reporter = YouTubeMusicPlaybackHistoryReporter(
            scope = this,
            isReportingAllowed = { allowed.get() },
            fetchTracking = onlineRepo::fetchPlaybackTracking,
            sendPlaybackPing = onlineRepo::sendVideostatsPlaybackPing,
            sendWatchtimePing = onlineRepo::sendVideostatsWatchtimePing,
            positionProvider = { livePosMs.get() },
            nowMs = { testScheduler.currentTime },
            initialPlaybackDelayMs = 3_000L,
            heartbeatTickMs = 1_000L,
            ioDispatcher = dispatcher
        )

        // First play
        reporter.startSession("vid_recap_42", 210_000L, 0L, isPlaying = true)
        livePosMs.set(4_000L)
        advanceTimeBy(3_500L)
        awaitCondition("Expected first playback ping") {
            recordedRequests.count { it.path.startsWith("/api/stats/playback") } >= 1
        }
        reporter.finishCurrentSession(4_000L)
        awaitCondition("Expected first final watchtime ping") {
            recordedRequests.count { it.path.startsWith("/api/stats/watchtime") } >= 1
        }

        // Second play (replay / RepeatMode.ONE)
        livePosMs.set(0L)
        reporter.startSession("vid_recap_42", 210_000L, 0L, isPlaying = true)
        livePosMs.set(4_000L)
        advanceTimeBy(3_500L)
        awaitCondition("Expected second playback ping on replay") {
            recordedRequests.count { it.path.startsWith("/api/stats/playback") } >= 2
        }

        val playbackReqs = recordedRequests.filter { it.path.startsWith("/api/stats/playback") }
        assertEquals(2, playbackReqs.size)
        val cpn1 = playbackReqs[0].url.queryParameter("cpn")
        val cpn2 = playbackReqs[1].url.queryParameter("cpn")
        assertNotNull(cpn1)
        assertNotNull(cpn2)
        assertNotEquals("Replay must generate a fresh cpn nonce", cpn1, cpn2)

        // Cancel without flush (e.g., sign out / account switch) — zero trailing watchtime pings!
        val beforeCancel = recordedRequests.size
        reporter.cancelWithoutFlush()
        advanceTimeBy(60_000L)
        runCurrent()
        Thread.sleep(100L)
        runCurrent()
        assertEquals(beforeCancel, recordedRequests.size)
    }

    private fun TestScope.awaitCondition(message: String, timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            runCurrent()
            if (predicate()) {
                // Allow the suspending call's post-HTTP continuation (e.g. playbackPingSent = true) to finish.
                Thread.sleep(30L)
                runCurrent()
                return
            }
            Thread.sleep(15L)
        }
        runCurrent()
        assertTrue(message, predicate())
    }

    private fun assertAuthHeaders(req: CapturedRequest) {
        val auth = req.headers["authorization"].orEmpty()
        assertTrue("Expected SAPISIDHASH Authorization header, got '$auth'", auth.startsWith("SAPISIDHASH "))
        assertTrue("Expected SAPISID1PHASH token", auth.contains("SAPISID1PHASH "))
        assertTrue("Expected SAPISID3PHASH token", auth.contains("SAPISID3PHASH "))
        assertTrue("Expected Cookie header", req.headers["cookie"].orEmpty().contains("SAPISID=sap_test"))
        assertEquals("https://music.youtube.com", req.headers["origin"])
        assertEquals("https://music.youtube.com/", req.headers["referer"])
        assertEquals("https://music.youtube.com", req.headers["x-origin"])
        assertEquals("2", req.headers["x-goog-authuser"])
        assertEquals("105551234567890", req.headers["x-goog-pageid"])
        assertEquals("CgtVisitorData123", req.headers["x-goog-visitor-id"])
        assertEquals("67", req.headers["x-youtube-client-name"])
        assertEquals("1.20260401.01.00", req.headers["x-youtube-client-version"])
    }
}
