package com.rexmusic.app

import android.annotation.SuppressLint
import android.content.Context
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.model.PendingYouTubeAuthState
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class YouTubeMusicIntegrationTest {

    private lateinit var context: Context
    private lateinit var database: RexMusicDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var libraryRepo: LibraryRepository
    private lateinit var server: MockWebServer
    private lateinit var repository: YouTubeMusicRepository
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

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
        database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        prefsRepo = UserPreferencesRepository(context)
        libraryRepo = mockk(relaxed = true)
        every { libraryRepo.allTracks } returns flowOf(emptyList())

        server = MockWebServer()
        server.start()

        repository = YouTubeMusicRepository(
            prefsRepo = prefsRepo,
            youtubeDao = database.youtubeImportDao(),
            playlistDao = database.playlistDao(),
            libraryRepository = libraryRepo,
            okHttpClient = OkHttpClient(),
            json = json
        ).apply {
            innerTubeBaseUrlOverride = server.url("/").toString().trimEnd('/')
        }
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        runCatching { runBlocking { prefsRepo.clearYouTubeMusicSession() } }
        runCatching { Thread.sleep(300L) }
        runCatching { database.close() }
        runCatching { server.shutdown() }
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    @Test
    fun cookieParserHandlesHeaderAndNetscapeFormatsAndSapisidHash() {
        val headerMap = YouTubeMusicInnerTubeParser.parseCookieInput(
            "Cookie: SID=sidVal; SAPISID=sapiVal; __Secure-3PAPISID=threePVal; __Secure-1PSID=onePsid"
        )
        assertTrue(YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(headerMap))
        assertEquals("sapiVal", YouTubeMusicInnerTubeParser.extractPrimarySapisid(headerMap))

        val auth = YouTubeMusicInnerTubeParser.buildAuthorizationHeader(
            cookieMap = headerMap,
            origin = "https://music.youtube.com",
            epochSeconds = 1_700_000_000L
        )
        assertNotNull(auth)
        assertTrue(auth!!.startsWith("SAPISIDHASH 1700000000_"))
        assertTrue("SAPISID3PHASH 1700000000_" in auth)

        val netscape = """
            # Netscape HTTP Cookie File
            .youtube.com	TRUE	/	TRUE	1799999999	SAPISID	netSapi
            #HttpOnly_.youtube.com	TRUE	/	TRUE	1799999999	__Secure-3PSID	netSid
            .example.com	TRUE	/	FALSE	1799999999	IGNORE	abc
        """.trimIndent()
        val parsedNetscape = YouTubeMusicInnerTubeParser.parseCookieInput(netscape)
        assertEquals("netSapi", parsedNetscape["SAPISID"])
        assertEquals("netSid", parsedNetscape["__Secure-3PSID"])
        assertNull(parsedNetscape["IGNORE"])

        assertEquals(
            "105551234567890",
            YouTubeMusicInnerTubeParser.extractDelegatedPageId("105551234567890||998877665544")
        )
        assertEquals(
            "",
            YouTubeMusicInnerTubeParser.extractDelegatedPageId("105551234567890||")
        )
    }

    @Test
    fun incompleteCookiesAreRejectedCleanlyWithoutSaving() = runTest {
        val res = repository.completeLoginFromBrowserCapture("VISITOR_INFO1_LIVE=guestOnly")
        assertTrue(res.isFailure)
        assertFalse(prefsRepo.preferences.first().youtubeMusicSession.isConnected)
    }

    @Test
    fun browserLoginAndLibrarySyncFetchPlaylistsAndPaginatedLikedSongs() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val bodyStr = request.body.readUtf8()
                assertTrue(request.getHeader("Authorization")?.startsWith("SAPISIDHASH ") == true)
                assertEquals("67", request.getHeader("X-Youtube-Client-Name"))

                return when {
                    path.startsWith("/youtubei/v1/account/account_menu") -> MockResponse().setResponseCode(200).setBody(
                        ACCOUNT_MENU_JSON
                    )
                    bodyStr.contains("FEmusic_liked_playlists") -> MockResponse().setResponseCode(200).setBody(
                        LIKED_PLAYLISTS_DIRECTORY_JSON
                    )
                    path.contains("continuation=CONT_LIKED_P2") -> MockResponse().setResponseCode(200).setBody(
                        VLLM_PAGE2_JSON
                    )
                    bodyStr.contains("\"browseId\":\"VLLM\"") -> MockResponse().setResponseCode(200).setBody(
                        VLLM_PAGE1_JSON
                    )
                    bodyStr.contains("\"browseId\":\"VLPL_HI_RES\"") -> MockResponse().setResponseCode(200).setBody(
                        CUSTOM_PLAYLIST_JSON
                    )
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
        }

        val loginResult = repository.completeLoginFromBrowserCapture(
            rawCookieInput = "SID=sid123; SAPISID=sapi123; __Secure-3PSID=psid123",
            visitorData = "Cgttb2NrVmlzaXRvcg%3D%3D",
            clientVersion = "1.20250317.01.00"
        )
        assertTrue(loginResult.isSuccess)
        val acct = loginResult.getOrThrow()
        assertTrue(acct.isConnected)
        assertEquals("Shuban Audio", acct.displayName)
        assertEquals("@shuban.hifi", acct.handleOrEmail)

        val syncResult = repository.syncYouTubeMusicLibrary()
        assertTrue(syncResult.isSuccess)
        assertEquals(3, syncResult.getOrThrow())

        val storedPlaylists = database.youtubeImportDao().getPlaylistsSnapshot()
        assertEquals(2, storedPlaylists.size)
        val likedPl = storedPlaylists.first { it.isLikedSongs }
        val customPl = storedPlaylists.first { !it.isLikedSongs }
        assertEquals(YouTubeMusicRepository.YTM_LIKED_SONGS_ID, likedPl.youtubePlaylistId)
        assertEquals(2, likedPl.totalTracks)
        assertEquals(1, customPl.totalTracks)
        assertFalse(likedPl.selectedForImport)
        assertFalse(customPl.selectedForImport)

        val likedTracks = database.youtubeImportDao().getCandidatesForPlaylistSnapshot(YouTubeMusicRepository.YTM_LIKED_SONGS_ID)
        assertEquals(2, likedTracks.size)
        assertEquals("vid_liked_1", likedTracks[0].videoId)
        assertEquals("Time", likedTracks[0].title)
        assertEquals("Pink Floyd", likedTracks[0].artist)
        assertEquals(413_000L, likedTracks[0].durationMs)
        assertEquals("vid_liked_2", likedTracks[1].videoId)
        assertFalse(likedTracks[0].selectedForDownload)
        assertFalse(likedTracks[1].selectedForDownload)

        val customTracks = database.youtubeImportDao().getCandidatesForPlaylistSnapshot(customPl.youtubePlaylistId)
        assertEquals(1, customTracks.size)
        assertEquals("Boards of Canada", customTracks[0].artist)
    }

    @Test
    fun expiredSession401SurfacesClearError() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
        val res = repository.completeLoginFromBrowserCapture(
            rawCookieInput = "SID=expired; SAPISID=expiredSapi"
        )
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()?.message?.contains("expired", ignoreCase = true) == true)
    }

    @Test
    fun signInPromoResponseRejectsGuestCookies() {
        val root = json.parseToJsonElement(LOGGED_OUT_ACCOUNT_MENU_JSON).jsonObject
        assertNull(YouTubeMusicInnerTubeParser.parseAccountMenu(root))
        assertTrue(YouTubeMusicInnerTubeParser.isSignInChallengeResponse(root))
    }

    @Test
    fun pendingYouTubeAuthStateSurvivesReloadAndClearsOnLogin() = runTest {
        prefsRepo.startPendingYouTubeAuth(
            sourceScreen = PendingYouTubeAuthState.SOURCE_DOWNLOADS,
            clearCookies = true
        )
        prefsRepo.updatePendingYouTubeAuthUrl("https://accounts.google.com/v3/signin/challenge/dp?TL=abc123")
        prefsRepo.clearPendingYouTubeCookiesFlag()

        val saved = prefsRepo.preferences.first().pendingYouTubeAuth
        assertTrue(saved.active)
        assertEquals(PendingYouTubeAuthState.SOURCE_DOWNLOADS, saved.sourceScreen)
        assertEquals("https://accounts.google.com/v3/signin/challenge/dp?TL=abc123", saved.lastUrl)
        assertFalse(saved.clearCookies)

        // Completing login validates account identity + library browse capability and clears 2SV recovery state cleanly
        server.enqueue(MockResponse().setResponseCode(200).setBody(ACCOUNT_MENU_JSON))
        server.enqueue(MockResponse().setResponseCode(200).setBody(LIKED_PLAYLISTS_DIRECTORY_JSON))
        val loginRes = repository.completeLoginFromBrowserCapture("SID=sidOk; SAPISID=sapiOk")
        assertTrue(loginRes.isSuccess)
        val persisted = prefsRepo.preferences.first()
        assertFalse(persisted.pendingYouTubeAuth.active)
        assertTrue(persisted.youtubeMusicSession.isVerified)
        assertFalse(persisted.youtubeMusicSession.needsReauth)
    }

    @Test
    fun loginRejectsAccountWhenLibraryBrowseCapabilityCheckFails() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody(ACCOUNT_MENU_JSON))
        server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
        val res = repository.completeLoginFromBrowserCapture("SID=sidPartial; SAPISID=sapiPartial")
        assertTrue(res.isFailure)
        assertFalse(prefsRepo.preferences.first().youtubeMusicSession.isConnected)
    }

    @Test
    fun autoVerifyAndAutoSyncThrottlesWhenFreshAndFlagsExpiredSession() = runTest {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val bodyStr = request.body.readUtf8()
                return when {
                    path.startsWith("/youtubei/v1/account/account_menu") -> MockResponse().setResponseCode(200).setBody(ACCOUNT_MENU_JSON)
                    bodyStr.contains("FEmusic_liked_playlists") -> MockResponse().setResponseCode(200).setBody(LIKED_PLAYLISTS_DIRECTORY_JSON)
                    path.contains("continuation=CONT_LIKED_P2") -> MockResponse().setResponseCode(200).setBody(VLLM_PAGE2_JSON)
                    bodyStr.contains("\"browseId\":\"VLLM\"") -> MockResponse().setResponseCode(200).setBody(VLLM_PAGE1_JSON)
                    bodyStr.contains("\"browseId\":\"VLPL_HI_RES\"") -> MockResponse().setResponseCode(200).setBody(CUSTOM_PLAYLIST_JSON)
                    else -> MockResponse().setResponseCode(404).setBody("{}")
                }
            }
        }

        assertTrue(repository.completeLoginFromBrowserCapture("SID=sidAuto; SAPISID=sapiAuto").isSuccess)

        val firstAuto = repository.ensureVerifiedAndAutoSync()
        assertTrue(firstAuto.isSuccess)
        assertEquals(3, firstAuto.getOrThrow())
        assertEquals(2, database.youtubeImportDao().getPlaylistsSnapshot().size)

        val requestsBeforeSecondCheck = server.requestCount
        val secondAuto = repository.ensureVerifiedAndAutoSync(forceRefresh = false)
        assertTrue(secondAuto.isSuccess)
        // Fresh window verifies account_menu once and reuses cached playlists without re-fetching all playlists
        assertEquals(requestsBeforeSecondCheck + 1, server.requestCount)

        // When session expires upstream (401), engine automatically flags needsReauth = true & isVerified = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(401).setBody("{}")
        }
        val expiredRes = repository.ensureVerifiedAndAutoSync()
        assertTrue(expiredRes.isFailure)
        val updatedSession = prefsRepo.preferences.first().youtubeMusicSession
        assertFalse(updatedSession.isVerified)
        assertTrue(updatedSession.needsReauth)
    }

    @Test
    fun webRemixHtmlConfigParserExtractsClientVersionVisitorAndDataSyncId() {
        val html = """<script>ytcfg.set({"INNERTUBE_CLIENT_VERSION":"1.20260101.01.00","VISITOR_DATA":"Cgt123","DATASYNC_ID":"10555||999","SESSION_INDEX":"1"});</script>"""
        val cfg = YouTubeMusicInnerTubeParser.parseWebRemixConfigFromHtml(html)
        assertEquals("1.20260101.01.00", cfg.clientVersion)
        assertEquals("Cgt123", cfg.visitorData)
        assertEquals("10555||999", cfg.dataSyncId)
        assertEquals("1", cfg.authUserIndex)
    }

    companion object {
        private const val ACCOUNT_MENU_JSON = """
            {
              "actions": [{
                "openPopupAction": {
                  "popup": {
                    "multiPageMenuRenderer": {
                      "header": {
                        "activeAccountHeaderRenderer": {
                          "accountName": { "runs": [{ "text": "Shuban Audio" }] },
                          "channelHandle": { "runs": [{ "text": "@shuban.hifi" }] },
                          "accountPhoto": {
                            "thumbnails": [{ "url": "https://lh3.googleusercontent.com/a/mock=s88", "width": 88 }]
                          }
                        }
                      }
                    }
                  }
                }
              }]
            }
        """

        private const val LOGGED_OUT_ACCOUNT_MENU_JSON = """
            {
              "actions": [{
                "openPopupAction": {
                  "popup": {
                    "multiPageMenuRenderer": {
                      "sections": [{
                        "signInPromoRenderer": { "title": { "runs": [{ "text": "Sign in" }] } }
                      }]
                    }
                  }
                }
              }]
            }
        """

        private const val LIKED_PLAYLISTS_DIRECTORY_JSON = """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "gridRenderer": {
                              "items": [
                                {
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Your Likes" }] },
                                    "subtitle": { "runs": [{ "text": "Auto playlist • 2 songs" }] },
                                    "navigationEndpoint": {
                                      "browseEndpoint": { "browseId": "VLLM" }
                                    }
                                  }
                                },
                                {
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "IEM Reference Mix" }] },
                                    "subtitle": { "runs": [{ "text": "Playlist • 1 song" }] },
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "VLPL_HI_RES",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": {
                                            "pageType": "MUSIC_PAGE_TYPE_PLAYLIST"
                                          }
                                        }
                                      }
                                    },
                                    "thumbnailRenderer": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": {
                                          "thumbnails": [{ "url": "https://i.ytimg.com/vi/abc/sd.jpg", "width": 640 }]
                                        }
                                      }
                                    }
                                  }
                                },
                                {
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Episodes for Later" }] },
                                    "subtitle": { "runs": [{ "text": "Podcasts" }] },
                                    "navigationEndpoint": {
                                      "browseEndpoint": { "browseId": "VLSE" }
                                    }
                                  }
                                }
                              ]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
        """

        private const val VLLM_PAGE1_JSON = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicPlaylistShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": { "videoId": "vid_liked_1" },
                              "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Time" }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Pink Floyd" }, { "text": " • " }, { "text": "The Dark Side of the Moon", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_dsotm" } } }] } } }
                              ],
                              "fixedColumns": [
                                { "musicResponsiveListItemFixedColumnRenderer": { "text": { "runs": [{ "text": "6:53" }] } } }
                              ],
                              "thumbnail": {
                                "musicThumbnailRenderer": {
                                  "thumbnail": { "thumbnails": [{ "url": "https://lh3.googleusercontent.com/t1=w120-h120", "width": 120 }] }
                                }
                              }
                            }
                          }],
                          "continuations": [{
                            "nextContinuationData": { "continuation": "CONT_LIKED_P2" }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
        """

        private const val VLLM_PAGE2_JSON = """
            {
              "continuationContents": {
                "musicPlaylistShelfContinuation": {
                  "contents": [{
                    "musicResponsiveListItemRenderer": {
                      "playlistItemData": { "videoId": "vid_liked_2" },
                      "flexColumns": [
                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Reckoner" }] } } },
                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Radiohead" }] } } },
                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "In Rainbows" }] } } }
                      ],
                      "fixedColumns": [
                        { "musicResponsiveListItemFixedColumnRenderer": { "text": { "runs": [{ "text": "4:50" }] } } }
                      ]
                    }
                  }]
                }
              }
            }
        """

        private const val CUSTOM_PLAYLIST_JSON = """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicPlaylistShelfRenderer": {
                          "contents": [{
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": { "videoId": "vid_custom_1" },
                              "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Roygbiv" }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Boards of Canada" }] } } }
                              ],
                              "fixedColumns": [
                                { "musicResponsiveListItemFixedColumnRenderer": { "text": { "runs": [{ "text": "2:31" }] } } }
                              ]
                            }
                          }]
                        }
                      }]
                    }
                  }
                }
              }
            }
        """
    }
}
