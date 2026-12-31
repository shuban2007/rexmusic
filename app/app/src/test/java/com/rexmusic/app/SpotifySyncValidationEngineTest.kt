package com.rexmusic.app

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.core.error.RexNoticeCategory
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.security.SecureTokenStore
import com.rexmusic.app.core.security.StoredSpotifyCredentials
import com.rexmusic.app.core.security.TokenCipher
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.data.media.DeezerArtistArtworkService
import com.rexmusic.app.data.storage.MediaStoreScanner
import com.rexmusic.app.data.storage.SafMusicScanner
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyHealthState
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifyJsonParser
import com.rexmusic.app.data.spotify.SpotifyPkceAuthManager
import com.rexmusic.app.data.spotify.SpotifySessionLifecycleManager
import com.rexmusic.app.data.spotify.SpotifySyncValidationEngine
import com.rexmusic.app.domain.model.SpotifyAccountTier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
class SpotifySyncValidationEngineTest {

    private lateinit var context: Context
    private lateinit var db: RexMusicDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var tokenStore: SecureTokenStore
    private lateinit var lifecycle: SpotifySessionLifecycleManager
    private lateinit var json: Json
    private val okHttp = OkHttpClient()

    private val testCipher = object : TokenCipher {
        override fun encrypt(plaintext: String): String = "enc:$plaintext"
        override fun decrypt(ciphertext: String): String? =
            if (ciphertext.startsWith("enc:")) ciphertext.removePrefix("enc:") else null
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefsRepo = UserPreferencesRepository(context)
        tokenStore = SecureTokenStore(context, testCipher)
        lifecycle = SpotifySessionLifecycleManager(
            tokenStore = tokenStore,
            prefsRepo = prefsRepo,
            spotifyImportDao = db.spotifyImportDao(),
            spotifyAccountDao = db.spotifyAccountDao()
        ).also { it.attachSyncDao(db.spotifySyncDao()) }
        json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            isLenient = true
            coerceInputValues = true
            explicitNulls = false
        }
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun tolerantJsonParserSurvivesSpotifyNullElementsAndMissingFields() {
        val profileJson = json.parseToJsonElement(
            """{"id":"u_42","display_name":null,"email":null,"product":"premium","images":null}"""
        ).jsonObject
        val profile = SpotifyJsonParser.parseUserProfile(profileJson)
        assertNotNull(profile)
        assertEquals("u_42", profile!!.id)
        assertEquals("premium", profile.product)
        assertTrue(profile.images.isEmpty())

        val playlistsJson = json.parseToJsonElement(
            """{
                "items":[
                    null,
                    {"id":"pl_1","name":"Null Image Mix","images":null,"owner":null,"tracks":null,"items":{"total":2}},
                    {"id":"","name":"Missing ID"}
                ],
                "total":2,
                "limit":null,
                "offset":null,
                "next":null
            }"""
        ).jsonObject
        val plPage = SpotifyJsonParser.parsePlaylistsPage(playlistsJson)
        assertEquals(1, plPage.items.size)
        assertEquals("pl_1", plPage.items[0].id)
        assertEquals(50, plPage.limit)
        assertEquals(2, plPage.items[0].resolvedTotalTracks())

        val tracksJson = json.parseToJsonElement(
            """{
                "items":[
                    null,
                    {"item":{"id":"t_1","name":"Blinding Lights","duration_ms":null,"artists":[null,{"name":"The Weeknd"}],"album":{"name":"After Hours","images":[null,{"url":"https://i.scdn.co/img"}]}}},
                    {"track":{"id":"t_2","name":"Starboy","duration_ms":230000,"artists":[{"name":"The Weeknd"}]}}
                ],
                "total":2,"limit":50,"offset":0,"next":null
            }"""
        ).jsonObject
        val trPage = SpotifyJsonParser.parseTrackItemsPage(tracksJson)
        assertEquals(2, trPage.items.size)
        assertEquals("Blinding Lights", trPage.items[0].name)
        assertEquals("https://i.scdn.co/img", trPage.items[0].album?.images?.firstOrNull()?.url)
        assertEquals("Starboy", trPage.items[1].name)

        assertEquals(
            "Check settings on developer.spotify.com/dashboard, the user may not be registered.",
            SpotifyJsonParser.extractSpotifyErrorMessageFromText(
                """{"error":{"status":403,"message":"Check settings on developer.spotify.com/dashboard, the user may not be registered."}}"""
            )
        )
        assertEquals(null, SpotifyJsonParser.extractSpotifyErrorMessageFromText("<html><body>502</body></html>"))
    }

    @Test
    fun syncErrorTranslatorNeverBlamesSignInForNonAuthFailures() {
        val m403User = RexErrorTranslator.translateSpotifySyncError(
            endpointLabel = "your profile",
            httpCode = 403,
            spotifyErrorMessage = "User may not be registered in Developer Dashboard"
        )
        assertTrue(m403User.message.contains("User Management"))

        val m403Prem = RexErrorTranslator.translateSpotifySyncError(
            endpointLabel = "your playlists",
            httpCode = 403,
            spotifyErrorMessage = "Active premium subscription required for app owner"
        )
        assertTrue(m403Prem.message.contains("Premium"))

        val m400 = RexErrorTranslator.translateSpotifySyncError(
            endpointLabel = "your playlists",
            httpCode = 400,
            spotifyErrorMessage = "Invalid limit"
        )
        assertEquals(RexNoticeCategory.UNRECOVERABLE_FAILURE, m400.category)
        assertFalse(m400.message.contains("signing in", ignoreCase = true))
        assertTrue(m400.message.contains("HTTP 400"))

        val m429 = RexErrorTranslator.translateSpotifySyncError("your playlists", httpCode = 429)
        assertTrue(m429.message.contains("temporarily unavailable"))
        assertTrue(m429.message.contains("not RexMusic"))
        assertTrue(m429.message.contains("Deezer"))
        assertTrue(m429.message.contains("background"))

        val mSer = RexErrorTranslator.translateSpotifySyncError("your playlists", throwable = SerializationException("bad"))
        assertFalse(mSer.message.contains("signing in", ignoreCase = true))

        val mNet = RexErrorTranslator.translateSpotifySyncError("your playlists", throwable = SocketTimeoutException("t"))
        assertTrue(mNet.message.contains("reach Spotify"))
    }

    @Test
    fun validationEngineBackfillsStuckSpotifyListenerProfileAndDetects403AndNullJson() = runTest {
        var mode = "healthy_with_nulls"
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when (mode) {
                    "blocked_403" -> MockResponse().setResponseCode(403).setBody(
                        """{"error":{"status":403,"message":"Check settings on developer.spotify.com/dashboard, the user may not be registered."}}"""
                    )
                    "rate_limited_429" -> when (path) {
                        "/v1/me" -> MockResponse().setResponseCode(200).setBody("""{"id":"sp_real","display_name":"Shuban","product":"open"}""")
                        else -> MockResponse().setResponseCode(429).addHeader("Retry-After", "1")
                    }
                    else -> when (path) {
                        "/v1/me" -> MockResponse().setResponseCode(200).setBody(
                            """{"id":"sp_real","display_name":"Shuban","email":"s@example.com","product":"open","images":null}"""
                        )
                        "/v1/me/tracks" -> MockResponse().setResponseCode(200).setBody(
                            """{"items":[null,{"item":{"id":"trk_l1","name":"Midnight City","duration_ms":243000,"artists":[{"name":"M83"}]}}],"total":1,"limit":50,"offset":0,"next":null}"""
                        )
                        "/v1/me/playlists" -> MockResponse().setResponseCode(200).setBody(
                            """{"items":[null,{"id":"pl_real","name":"Night Drive","images":null,"owner":{"id":"sp_real","display_name":"Shuban"},"items":{"total":1}}],"total":1,"limit":50,"offset":0,"next":null}"""
                        )
                        "/v1/playlists/pl_real/items" -> MockResponse().setResponseCode(200).setBody(
                            """{"items":[null,{"item":{"id":"trk_p1","name":"Starboy","duration_ms":230000,"artists":[{"name":"The Weeknd"}],"album":{"name":"Starboy","images":null}}}],"total":1,"limit":50,"offset":0,"next":null}"""
                        )
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
        }
        server.start()
        try {
            prefsRepo.setSpotifyClientId("0123456789abcdef0123456789abcdef")
            tokenStore.writeSpotifyCredentials(
                StoredSpotifyCredentials(
                    accessToken = "tok_valid",
                    refreshToken = "ref_valid",
                    tokenIssuedAtMs = System.currentTimeMillis(),
                    expiresAtMs = System.currentTimeMillis() + 3_600_000L,
                    accountId = "",
                    displayName = "Spotify Listener",
                    productTier = "unknown",
                    grantedScopes = SpotifyPkceAuthManager.SPOTIFY_SCOPES
                )
            )
            val authMgr = SpotifyPkceAuthManager(context, prefsRepo, tokenStore, lifecycle, db.spotifyAccountDao(), okHttp, json)
            authMgr.apiBaseUrlOverride = server.url("/").toString()
            val engine = SpotifySyncValidationEngine(authMgr, db.spotifyImportDao(), db.spotifyAccountDao(), tokenStore, prefsRepo)

            // 1. Healthy probe with null array elements backfills real profile & counts
            val rHealthy = engine.validateAndRectify(forceRemoteProbe = true)
            assertEquals(SpotifyHealthState.HEALTHY, rHealthy.overallState)
            assertTrue(rHealthy.profileOk && rHealthy.likedOk && rHealthy.playlistsOk)
            assertEquals("sp_real", rHealthy.accountId)
            assertEquals("Shuban", rHealthy.profileDisplayName)
            assertEquals(1, rHealthy.remotePlaylistCount)
            assertEquals(1, rHealthy.remoteLikedCount)
            assertEquals(SpotifyAccountTier.FREE, prefsRepo.preferences.first().spotifySession.productTier)

            // 2. Sync imports playlists & tracks despite null elements & "images": null
            val metadataExtractor = AudioMetadataExtractor(context)
            val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
            val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
            val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
            val libRepo = LibraryRepository(
                context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
                db.artistArtworkDao(), deezerService, safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
            )
            val importRepo = SpotifyImportRepository(
                authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
            ).also { it.attachValidationEngine(engine) }
            val syncRes = importRepo.syncLibraryMetadata(includeLikedSongs = true)
            assertTrue(syncRes.isSuccess)
            assertEquals(2, syncRes.getOrNull())
            assertEquals(SpotifyHealthState.HEALTHY, engine.report.value.overallState)

            // 3. 403 on core endpoints surfaces SETUP_BLOCKED with User Management hint (never claims sign-in failed)
            mode = "blocked_403"
            val rBlocked = engine.validateAndRectify(forceRemoteProbe = true, bypassCooldown = true)
            assertEquals(SpotifyHealthState.SETUP_BLOCKED, rBlocked.overallState)
            assertEquals(403, rBlocked.lastHttpCode)
            assertTrue(rBlocked.summary.contains("User Management"))

            // 4. 429 reports RATE_LIMITED without wiping active tokens
            mode = "rate_limited_429"
            val rRate = engine.validateAndRectify(forceRemoteProbe = true, bypassCooldown = true)
            assertEquals(SpotifyHealthState.RATE_LIMITED, rRate.overallState)
            assertTrue(tokenStore.readSpotifyCredentials().hasActiveTokens)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun pkceCallbackRecoversVerifierFromEncryptedStoreAfterProcessKill() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/api/token" -> MockResponse().setResponseCode(200).setBody(
                        """{"access_token":"tok_new","token_type":"Bearer","expires_in":3600,"refresh_token":"ref_new","scope":"user-read-private playlist-read-private user-library-read"}"""
                    )
                    "/v1/me" -> MockResponse().setResponseCode(200).setBody(
                        """{"id":"sp_pkce","display_name":"Alex","product":"premium","images":null}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            prefsRepo.setSpotifyClientId("0123456789abcdef0123456789abcdef")
            tokenStore.writePendingPkce("verifier_abc_1234567890", "state_xyz", System.currentTimeMillis())

            // Brand new authManager instance simulates Android killing process during Chrome login
            val freshAuth = SpotifyPkceAuthManager(context, prefsRepo, tokenStore, lifecycle, db.spotifyAccountDao(), okHttp, json)
            freshAuth.accountsBaseUrlOverride = server.url("/").toString()
            freshAuth.apiBaseUrlOverride = server.url("/").toString()

            val res = freshAuth.handleRedirectCallback(
                Uri.parse("rexmusic://spotify-callback?code=code_ok&state=state_xyz")
            )
            assertTrue(res.isSuccess)
            assertEquals("Alex", res.getOrNull())
            assertEquals("sp_pkce", freshAuth.activeAccountId())
            assertEquals(null, tokenStore.readPendingPkce())
        } finally {
            server.shutdown()
        }
    }
}
