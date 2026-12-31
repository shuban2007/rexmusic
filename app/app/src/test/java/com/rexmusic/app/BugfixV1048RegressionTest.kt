package com.rexmusic.app

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.playback.OnlineExoPlayerController
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.security.SecureTokenStore
import com.rexmusic.app.core.security.StoredSpotifyCredentials
import com.rexmusic.app.core.security.TokenCipher
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.spotify.SpotifyHealthState
import com.rexmusic.app.data.spotify.SpotifyPkceAuthManager
import com.rexmusic.app.data.spotify.SpotifySessionLifecycleManager
import com.rexmusic.app.data.spotify.SpotifySyncValidationEngine
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.source.MusicSourceKind
import com.rexmusic.app.service.MusicPlaybackService
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.KeyStoreException
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class BugfixV1048RegressionTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun crossfadeIncomingDeckVolumeRampsFromZeroWithoutSpike() {
        assertEquals(0f, OnlineExoPlayerController.computeIncomingDeckVolume(1.0f, 0L, 0f), 0.0001f)
        assertEquals(0f, OnlineExoPlayerController.computeIncomingDeckVolume(0.8f, 0L, 0.05f), 0.0001f)
        assertEquals(0.4f, OnlineExoPlayerController.computeIncomingDeckVolume(0.8f, 90L, 0.02f), 0.0001f)
        assertEquals(0.8f, OnlineExoPlayerController.computeIncomingDeckVolume(0.8f, 180L, 0.04f), 0.0001f)
        assertEquals(0.8f, OnlineExoPlayerController.computeIncomingDeckVolume(0.8f, 500L, 0.5f), 0.0001f)
        assertEquals(0.8f, OnlineExoPlayerController.computeIncomingDeckVolume(0.8f, 20L, 1.0f), 0.0001f)
    }

    @Test
    fun youtubeMusicNotificationSwapsDislikeForLikeAndMovesCycleToSlot2WhileKeepingOthersIntact() {
        val ytOff = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = MusicSourceKind.YOUTUBE_MUSIC,
            isFavorite = false,
            isDisliked = true,
            shuffleEnabled = false,
            repeatMode = RepeatMode.OFF
        )
        assertEquals(2, ytOff.size)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_LIKE, ytOff[0].sessionCommand?.customAction)
        assertEquals("Like", ytOff[0].displayName.toString())
        assertEquals(MusicPlaybackService.CMD_CYCLE_PLAYBACK_MODE, ytOff[1].sessionCommand?.customAction)
        assertEquals("Shuffle Off", ytOff[1].displayName.toString())
        assertTrue(ytOff.none { it.sessionCommand?.customAction == MusicPlaybackService.CMD_TOGGLE_DISLIKE })

        val ytShuffle = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = MusicSourceKind.YOUTUBE_MUSIC,
            isFavorite = true,
            shuffleEnabled = true,
            repeatMode = RepeatMode.OFF
        )
        assertEquals("Remove Like", ytShuffle[0].displayName.toString())
        assertEquals("Shuffle On", ytShuffle[1].displayName.toString())

        val ytRepeatAll = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = MusicSourceKind.YOUTUBE_MUSIC,
            isFavorite = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.ALL
        )
        assertEquals("Repeat All", ytRepeatAll[1].displayName.toString())

        val ytRepeatOne = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = MusicSourceKind.YOUTUBE_MUSIC,
            isFavorite = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.ONE
        )
        assertEquals("Repeat One", ytRepeatOne[1].displayName.toString())

        val sp = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = MusicSourceKind.SPOTIFY,
            isFavorite = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.OFF
        )
        assertEquals(3, sp.size)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_LIKE, sp[0].sessionCommand?.customAction)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_SHUFFLE, sp[1].sessionCommand?.customAction)
        assertEquals(MusicPlaybackService.CMD_CYCLE_REPEAT, sp[2].sessionCommand?.customAction)

        val local = MusicPlaybackService.buildNotificationCustomLayout(
            sourceKind = MusicSourceKind.LOCAL,
            isFavorite = true,
            shuffleEnabled = true,
            repeatMode = RepeatMode.ONE
        )
        assertEquals(3, local.size)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_LIKE, local[0].sessionCommand?.customAction)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_SHUFFLE, local[1].sessionCommand?.customAction)
        assertEquals(MusicPlaybackService.CMD_CYCLE_REPEAT, local[2].sessionCommand?.customAction)
    }

    @Test
    fun secureTokenStoreSurvivesThrowingKeystoreAfterUpdateAndPersistsPendingClientId() = runTest {
        val throwingCipher = object : TokenCipher {
            override fun encrypt(plaintext: String): String = throw KeyStoreException("Simulated update invalidation")
            override fun decrypt(ciphertext: String): String? = throw KeyStoreException("Simulated update invalidation")
        }
        val resilientStore = SecureTokenStore(context, throwingCipher)
        // Must NOT throw on write/read even when Keystore throws on both attempts
        resilientStore.writeSpotifyCredentials(
            StoredSpotifyCredentials(
                accessToken = "acc",
                refreshToken = "ref",
                accountId = "u_1",
                displayName = "Test"
            )
        )
        val afterWrite = resilientStore.readSpotifyCredentials()
        assertFalse(afterWrite.hasActiveTokens)
        assertTrue(afterWrite.reauthRequired)

        resilientStore.writePendingPkce("v", "s", System.currentTimeMillis(), "0123456789abcdef0123456789abcdef")
        assertNull(resilientStore.readPendingPkce())

        // With healthy cipher, pending PKCE recovers clientId across cold process restart
        val okCipher = object : TokenCipher {
            override fun encrypt(plaintext: String): String = "ok:$plaintext"
            override fun decrypt(ciphertext: String): String? =
                if (ciphertext.startsWith("ok:")) ciphertext.removePrefix("ok:") else null
        }
        val okStore = SecureTokenStore(context, okCipher)
        val clientId = "0123456789abcdef0123456789abcdef"
        okStore.writePendingPkce("verifier_12345", "state_abc", System.currentTimeMillis(), clientId)
        val pending = okStore.readPendingPkce()
        assertNotNull(pending)
        assertEquals(clientId, pending!!.clientId)
        assertEquals("verifier_12345", pending.codeVerifier)

        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/api/token" -> {
                        val body = request.body.readUtf8()
                        assertTrue("Expected persisted client_id in token exchange", body.contains("client_id=$clientId"))
                        MockResponse().setResponseCode(200).setBody(
                            """{"access_token":"tok_ok","token_type":"Bearer","expires_in":3600,"refresh_token":"ref_ok","scope":"user-read-private playlist-read-private"}"""
                        )
                    }
                    "/v1/me" -> MockResponse().setResponseCode(200).setBody(
                        """{"id":"sp_recovered","display_name":"Recovered","product":"open","images":null}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val prefsRepo = UserPreferencesRepository(context)
            prefsRepo.setSpotifyClientId("") // Simulate cold DataStore missing clientId
            val lifecycle = SpotifySessionLifecycleManager(okStore, prefsRepo, db.spotifyImportDao(), db.spotifyAccountDao())
                .also { it.attachSyncDao(db.spotifySyncDao()) }
            val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }
            val auth = SpotifyPkceAuthManager(context, prefsRepo, okStore, lifecycle, db.spotifyAccountDao(), OkHttpClient(), json)
            auth.accountsBaseUrlOverride = server.url("/").toString()
            auth.apiBaseUrlOverride = server.url("/").toString()

            val res = auth.handleRedirectCallback(Uri.parse("rexmusic://spotify-callback?code=c1&state=state_abc"))
            assertTrue(res.isSuccess)
            assertEquals("Recovered", res.getOrNull())
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun validationEngineCooldownPreventsApiStormAndPartialLiked403DoesNotBlockPlaylists() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val meCalls = AtomicInteger(0)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/v1/me" -> {
                        meCalls.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(
                            """{"id":"sp_partial","display_name":"Shuban","product":"open","images":null}"""
                        )
                    }
                    "/v1/me/tracks" -> MockResponse().setResponseCode(403).setBody(
                        """{"error":{"status":403,"message":"Insufficient client scope"}}"""
                    )
                    "/v1/me/playlists" -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[],"total":4,"limit":1,"offset":0,"next":null}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val prefsRepo = UserPreferencesRepository(context)
            val cipher = object : TokenCipher {
                override fun encrypt(plaintext: String): String = "e:$plaintext"
                override fun decrypt(ciphertext: String): String? = ciphertext.removePrefix("e:")
            }
            val store = SecureTokenStore(context, cipher)
            prefsRepo.setSpotifyClientId("0123456789abcdef0123456789abcdef")
            store.writeSpotifyCredentials(
                StoredSpotifyCredentials(
                    accessToken = "tok_1",
                    refreshToken = "ref_1",
                    tokenIssuedAtMs = System.currentTimeMillis(),
                    expiresAtMs = System.currentTimeMillis() + 3_600_000L,
                    accountId = "sp_partial",
                    displayName = "Shuban",
                    grantedScopes = "user-read-private playlist-read-private"
                )
            )
            val lifecycle = SpotifySessionLifecycleManager(store, prefsRepo, db.spotifyImportDao(), db.spotifyAccountDao())
                .also { it.attachSyncDao(db.spotifySyncDao()) }
            val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }
            val auth = SpotifyPkceAuthManager(context, prefsRepo, store, lifecycle, db.spotifyAccountDao(), OkHttpClient(), json)
            auth.apiBaseUrlOverride = server.url("/").toString()

            var nowMs = 10_000L
            val engine = SpotifySyncValidationEngine(auth, db.spotifyImportDao(), db.spotifyAccountDao(), store, prefsRepo)
                .also { it.clockMs = { nowMs } }

            // Partial 403 on Liked Songs ONLY must report DEGRADED (NOT SETUP_BLOCKED) so playlists still sync
            val first = engine.validateAndRectify(forceRemoteProbe = true)
            assertEquals(SpotifyHealthState.DEGRADED, first.overallState)
            assertTrue(first.profileOk)
            assertFalse(first.likedOk)
            assertTrue(first.playlistsOk)
            assertEquals(1, meCalls.get())

            // Back-to-back call within cooldown must reuse cached report instead of hammering Spotify
            nowMs += 1_000L
            val cached = engine.validateAndRectify(forceRemoteProbe = true, bypassCooldown = false)
            assertEquals(SpotifyHealthState.DEGRADED, cached.overallState)
            assertEquals(1, meCalls.get())

            // Explicit manual check bypasses cooldown
            engine.validateAndRectify(forceRemoteProbe = true, bypassCooldown = true)
            assertEquals(2, meCalls.get())
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun spotifyRateLimitInterceptorTripsCooldownAndShortCircuitsWithoutExtraHttpCalls() {
        var nowMs = 1_000_000L
        val interceptor = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor(
            minIntervalMs = 260L,
            clockMs = { nowMs },
            sleeper = { ms -> nowMs += ms },
            publishGlobalState = false
        ).also { it.matchAnyHostForTest = true }

        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "12"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(interceptor)
                .addInterceptor(
                    com.rexmusic.app.core.network.ResilientRetryInterceptor(
                        maxRetries = 2,
                        sleeper = { ms -> nowMs += ms },
                        jitterProvider = { 0L }
                    )
                )
                .build()

            // First call hits server and receives 429 Retry-After: 12 -> trips cooldown immediately (no retry!)
            val r1 = client.newCall(okhttp3.Request.Builder().url(server.url("/v1/me")).build()).execute()
            assertEquals(429, r1.code)
            r1.close()
            assertEquals(1, server.requestCount)
            assertTrue(interceptor.remainingCooldownSec() in 11..12)

            // Subsequent calls during cooldown short-circuit locally (ZERO extra packets to Spotify)
            nowMs += 3_000L
            val r2 = client.newCall(okhttp3.Request.Builder().url(server.url("/v1/me/playlists")).build()).execute()
            assertEquals(429, r2.code)
            assertEquals("1", r2.header(com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.HEADER_LOCAL_COOLDOWN))
            r2.close()
            assertEquals(1, server.requestCount)

            // After cooldown expires, traffic resumes cleanly
            nowMs += 10_000L
            val r3 = client.newCall(okhttp3.Request.Builder().url(server.url("/v1/me")).build()).execute()
            assertEquals(200, r3.code)
            r3.close()
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun resilientRetryInterceptorDoesNotRetryMissingRetryAfter429OrCooldownHeader() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"status":429}}"""))
        server.enqueue(MockResponse().setResponseCode(429).addHeader("X-Rex-Cooldown", "1"))
        server.start()
        try {
            val client = OkHttpClient.Builder()
                .addInterceptor(
                    com.rexmusic.app.core.network.ResilientRetryInterceptor(
                        maxRetries = 3,
                        sleeper = {},
                        jitterProvider = { 0L }
                    )
                )
                .build()
            client.newCall(okhttp3.Request.Builder().url(server.url("/a")).build()).execute().use {
                assertEquals(429, it.code)
            }
            client.newCall(okhttp3.Request.Builder().url(server.url("/b")).build()).execute().use {
                assertEquals(429, it.code)
            }
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun settingsViewModelInitSurvivesImmediateSpotifyConnectedEmissionWithoutNpe() = runTest {
        val prefsFlow = kotlinx.coroutines.flow.MutableStateFlow(
            com.rexmusic.app.core.preferences.UserPreferencesSnapshot(
                spotifySession = com.rexmusic.app.domain.model.SpotifyUserSession(isConnected = true)
            )
        )
        val prefsRepo = io.mockk.mockk<UserPreferencesRepository>(relaxed = true)
        io.mockk.every { prefsRepo.preferences } returns prefsFlow
        val spotifyAuth = io.mockk.mockk<SpotifyPkceAuthManager>(relaxed = true)
        io.mockk.every { spotifyAuth.hasBuiltInClientId() } returns false
        val spotifyRepo = io.mockk.mockk<com.rexmusic.app.data.spotify.SpotifyImportRepository>(relaxed = true)
        io.mockk.every { spotifyRepo.playlists } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        io.mockk.every { spotifyRepo.importProgress } returns kotlinx.coroutines.flow.MutableStateFlow(
            com.rexmusic.app.data.spotify.SpotifyImportProgress()
        )
        val ytRepo = io.mockk.mockk<com.rexmusic.app.data.youtube.YouTubeMusicRepository>(relaxed = true)
        io.mockk.every { ytRepo.playlists } returns kotlinx.coroutines.flow.MutableStateFlow(emptyList())
        io.mockk.every { ytRepo.importProgress } returns kotlinx.coroutines.flow.MutableStateFlow(
            com.rexmusic.app.domain.model.YouTubeImportProgress()
        )
        val lifecycle = io.mockk.mockk<SpotifySessionLifecycleManager>(relaxed = true)
        io.mockk.every { lifecycle.reloginNotice } returns kotlinx.coroutines.flow.MutableStateFlow(null)
        val validation = io.mockk.mockk<SpotifySyncValidationEngine>(relaxed = true)
        io.mockk.every { validation.report } returns kotlinx.coroutines.flow.MutableStateFlow(
            com.rexmusic.app.data.spotify.SpotifyDiagnosticReport()
        )
        val webPlayback = io.mockk.mockk<com.rexmusic.app.data.spotify.SpotifyWebPlaybackEngine>(relaxed = true)
        io.mockk.every { webPlayback.readiness } returns kotlinx.coroutines.flow.MutableStateFlow(
            com.rexmusic.app.data.spotify.WebPlaybackReadiness()
        )
        val updateRepo = io.mockk.mockk<com.rexmusic.app.data.update.AppUpdateRepository>(relaxed = true)
        io.mockk.every { updateRepo.state } returns kotlinx.coroutines.flow.MutableStateFlow(
            com.rexmusic.app.domain.model.AppUpdateState()
        )
        val lyricsRepo = io.mockk.mockk<com.rexmusic.app.data.lyrics.LyricsRepository>(relaxed = true)
        io.mockk.every { lyricsRepo.observeCachedLyricsCount() } returns kotlinx.coroutines.flow.MutableStateFlow(0)
        io.mockk.every { lyricsRepo.observeCachedLyricsBytes() } returns kotlinx.coroutines.flow.MutableStateFlow(0L)

        // Force synchronous emission inside init {} (exactly mirrors Dispatchers.Main.immediate on Xiaomi Pad)
        val mainDispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler)
        kotlinx.coroutines.Dispatchers.setMain(mainDispatcher)
        try {
            val vm = com.rexmusic.app.ui.viewmodel.SettingsViewModel(
                context = context,
                prefsRepo = prefsRepo,
                lyricsRepository = lyricsRepo,
                playbackManager = io.mockk.mockk(relaxed = true),
                appUpdateRepository = updateRepo,
                youtubeRepo = ytRepo,
                spotifyAuth = spotifyAuth,
                spotifyLifecycle = lifecycle,
                spotifyRepo = spotifyRepo,
                spotifySource = io.mockk.mockk(relaxed = true),
                spotifyWebPlaybackEngine = webPlayback,
                spotifyValidationEngine = validation
            )
            assertNull(vm.spotifyBanner.value)
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    @Test
    fun spotifyRateLimitHonorsLongRetryAfterPersistsCooldownAndFormatsHumanDuration() {
        assertEquals("45s", com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.formatDuration(45))
        assertEquals("~30 min", com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.formatDuration(1800))
        assertEquals("~1 hr 15 min", com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.formatDuration(4500))
        assertEquals("~2 hr", com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.formatDuration(7200))

        val notice = com.rexmusic.app.core.error.RexErrorTranslator.spotifyCooldownNotice(1800)
        assertTrue(notice.message.contains("~30 min"))
        assertTrue(notice.message.contains("Spotify's rate limit"))
        assertTrue(notice.message.contains("not RexMusic"))
        assertTrue(notice.message.contains("Deezer"))
        assertTrue(notice.message.contains("background"))

        var nowMs = 100_000L
        var persistedUntil = 0L
        val interceptor = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor(
            minIntervalMs = 300L,
            clockMs = { nowMs },
            sleeper = { nowMs += it },
            publishGlobalState = false
        ).also {
            it.matchAnyHostForTest = true
            it.onCooldownUpdated = { until -> persistedUntil = until }
        }
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "1800"))
        server.start()
        try {
            val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
            client.newCall(okhttp3.Request.Builder().url(server.url("/v1/me")).build()).execute().use {
                assertEquals(429, it.code)
            }
            // Must NOT clamp 1800s down to 90s!
            assertEquals(1800, interceptor.remainingCooldownSec())
            assertEquals(nowMs + 1_800_000L, persistedUntil)

            // Simulate cold restart hydrating persisted cooldown
            val restarted = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor(
                minIntervalMs = 300L,
                clockMs = { nowMs + 60_000L },
                sleeper = {},
                publishGlobalState = false
            ).also { it.matchAnyHostForTest = true }
            restarted.hydrateCooldown(persistedUntil)
            assertEquals(1740, restarted.remainingCooldownSec())
            val restartedClient = OkHttpClient.Builder().addInterceptor(restarted).build()
            restartedClient.newCall(okhttp3.Request.Builder().url(server.url("/v1/me")).build()).execute().use {
                assertEquals(429, it.code)
                assertEquals("1", it.header(com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.HEADER_LOCAL_COOLDOWN))
            }
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun defaultThemeIsVinylStudioOnSystemAuto() {
        val snap = com.rexmusic.app.core.preferences.UserPreferencesSnapshot()
        assertEquals(com.rexmusic.app.domain.model.RexAppThemeStyle.VINYL_STUDIO, snap.appThemeStyle)
        assertEquals(com.rexmusic.app.domain.model.RexThemeColorMode.SYSTEM, snap.themeColorMode)
    }
}
