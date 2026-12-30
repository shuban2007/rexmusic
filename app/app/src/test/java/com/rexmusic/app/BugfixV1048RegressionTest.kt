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
import kotlinx.coroutines.test.runTest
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
}
