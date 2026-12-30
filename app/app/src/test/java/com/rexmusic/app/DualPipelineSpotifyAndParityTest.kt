package com.rexmusic.app

import android.content.Context
import android.os.Looper
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.audio.playback.RexSimpleBasePlayer
import com.rexmusic.app.core.di.AppModule
import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.core.error.RexNoticeCategory
import com.rexmusic.app.core.network.ResilientRetryInterceptor
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.security.SecureTokenStore
import com.rexmusic.app.core.security.StoredSpotifyCredentials
import com.rexmusic.app.core.security.TokenCipher
import com.rexmusic.app.core.storage.StorageSpaceChecker
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.downloader.LinkContentType
import com.rexmusic.app.data.downloader.LinkPlatform
import com.rexmusic.app.data.downloader.UnifiedLinkParser
import com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge
import com.rexmusic.app.data.spotify.SpotifyAuthAuthenticator
import com.rexmusic.app.data.spotify.SpotifySessionLifecycleManager
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.SpotifyAccountTier
import com.rexmusic.app.ui.components.SpotifyClientIdValidator
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import com.rexmusic.app.domain.source.MusicSourceKind
import com.rexmusic.app.service.MusicPlaybackService
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DualPipelineSpotifyAndParityTest {

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    private fun testCipher(corruptDecrypt: Boolean = false): TokenCipher = object : TokenCipher {
        override fun encrypt(plaintext: String): String = "v1:$plaintext"
        override fun decrypt(ciphertext: String): String? =
            if (corruptDecrypt) null else ciphertext.removePrefix("v1:")
    }

    @Test
    fun errorTranslatorEnforcesAllowlistAndHidesTechnicalDetails() {
        val relogin = RexErrorTranslator.translateSpotifyAuthError(httpCode = 401)
        assertEquals(RexNoticeCategory.SPOTIFY_RELOGIN, relogin.category)
        assertTrue(relogin.message.contains("refresh"))
        assertFalse(relogin.message.contains("401"))

        val silent429 = RexErrorTranslator.translateSpotifyAuthError(httpCode = 429)
        assertEquals(RexNoticeCategory.SILENT, silent429.category)
        assertFalse(silent429.shouldShowToUser)

        val silentNet = RexErrorTranslator.translateSpotifyAuthError(throwable = SocketTimeoutException("timeout"))
        assertEquals(RexNoticeCategory.SILENT, silentNet.category)

        val linkErr = RexErrorTranslator.translateLinkValidationError("Spotify", httpCode = 403, rawHint = "private")
        assertEquals(RexNoticeCategory.INVALID_LINK, linkErr.category)
        assertFalse(linkErr.message.contains("403"))
        assertTrue(linkErr.message.contains("private"))

        val storageErr = RexErrorTranslator.translateInsufficientStorage(requiredMb = 320, availableMb = 90)
        assertEquals(RexNoticeCategory.INSUFFICIENT_STORAGE, storageErr.category)
        assertTrue(storageErr.message.contains("320 MB"))
        assertTrue(storageErr.message.contains("90 MB"))

        val dlErr = RexErrorTranslator.translateDownloadFailure("Blinding Lights", rawMessage = "ENOSPC: no space left")
        assertEquals(RexNoticeCategory.UNRECOVERABLE_FAILURE, dlErr.category)
        assertTrue(dlErr.message.contains("storage"))

        val missingCfg = RexErrorTranslator.translateSpotifyAuthError(missingClientConfig = true)
        assertEquals(RexNoticeCategory.UNRECOVERABLE_FAILURE, missingCfg.category)
        assertFalse(missingCfg.message.contains("Optional Setup", ignoreCase = true))
        assertTrue(missingCfg.message.contains("Client ID"))

        val forbidden = RexErrorTranslator.translateSpotifyAuthError(httpCode = 403)
        assertFalse(forbidden.message.contains("Optional Setup", ignoreCase = true))
        assertTrue(forbidden.message.contains("User Management"))
    }

    @Test
    fun spotifyClientIdValidatorCatchesCommonPasteMistakes() {
        assertEquals(null, SpotifyClientIdValidator.validateDraft(""))
        assertFalse(SpotifyClientIdValidator.isReadyToConnect("", hasBuiltInClientId = false))
        assertTrue(SpotifyClientIdValidator.isReadyToConnect("", hasBuiltInClientId = true))

        val validId = "0123456789abcdefABCDEF0123456789"
        assertEquals(null, SpotifyClientIdValidator.validateDraft("  $validId  "))
        assertTrue(SpotifyClientIdValidator.isReadyToConnect("  $validId  ", hasBuiltInClientId = false))

        assertTrue(SpotifyClientIdValidator.validateDraft("rexmusic://spotify-callback")!!.contains("Redirect URI"))
        assertTrue(SpotifyClientIdValidator.validateDraft("https://developer.spotify.com/dashboard")!!.contains("URL"))
        assertTrue(SpotifyClientIdValidator.validateDraft("01234567 89abcdef0123456789abcdef")!!.contains("spaces"))
        assertTrue(SpotifyClientIdValidator.validateDraft("0123456789abcdef")!!.contains("32 characters"))
        assertTrue(SpotifyClientIdValidator.validateDraft("0123456789abcdef0123456789abcdzz")!!.contains("a–f"))
        assertFalse(SpotifyClientIdValidator.isReadyToConnect("short", hasBuiltInClientId = true))
    }

    @Test
    fun secureTokenStoreEncryptsAndRecoversCleanlyOnInvalidatedKey() = runTest {
        val store = SecureTokenStore(context, testCipher(corruptDecrypt = false))
        store.writeSpotifyCredentials(
            StoredSpotifyCredentials(
                accessToken = "acc_123",
                refreshToken = "ref_456",
                tokenIssuedAtMs = 1_000L,
                expiresAtMs = 2_000L,
                accountId = "user_abc",
                displayName = "Alex",
                email = "alex@example.com",
                productTier = "premium"
            )
        )
        val loaded = store.readSpotifyCredentials()
        assertEquals("acc_123", loaded.accessToken)
        assertEquals("ref_456", loaded.refreshToken)
        assertEquals("alex@example.com", loaded.email)
        assertEquals("premium", loaded.productTier)

        // Simulate Keystore invalidation after device restore
        val corruptStore = SecureTokenStore(context, testCipher(corruptDecrypt = true))
        val recovered = corruptStore.readSpotifyCredentials()
        assertFalse(recovered.hasActiveTokens)
        assertTrue(recovered.reauthRequired)
    }

    @Test
    fun spotifySessionLifecycleEnforces180DayWindowAndRevocationIsolation() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val prefs = UserPreferencesRepository(context)
            val store = SecureTokenStore(context, testCipher())
            val lifecycle = SpotifySessionLifecycleManager(store, prefs, db.spotifyImportDao(), db.spotifyAccountDao())
            val baseNow = 1_750_000_000_000L
            lifecycle.clockMs = { baseNow }

            store.writeSpotifyCredentials(
                StoredSpotifyCredentials(
                    accessToken = "tok",
                    refreshToken = "ref",
                    tokenIssuedAtMs = baseNow - (10L * 24L * 60L * 60L * 1000L),
                    expiresAtMs = baseNow + 3600_000L,
                    accountId = "sp_user_1",
                    displayName = "Jordan",
                    productTier = "free"
                )
            )
            assertTrue(lifecycle.evaluateSessionHealth())

            // Advance past 180 days -> triggers calm re-login notice & clears tokens ONLY
            lifecycle.clockMs = { baseNow + SpotifySessionLifecycleManager.RENEWAL_WINDOW_MS + 1000L }
            assertFalse(lifecycle.evaluateSessionHealth())
            assertEquals(RexNoticeCategory.SPOTIFY_RELOGIN, lifecycle.reloginNotice.value?.category)
            assertFalse(store.readSpotifyCredentials().hasActiveTokens)
            assertEquals("sp_user_1", store.readSpotifyCredentials().accountId)
            assertEquals(SpotifyAccountTier.FREE, SpotifyAccountTier.fromProduct("open"))
            assertEquals(SpotifyAccountTier.PREMIUM, SpotifyAccountTier.fromProduct("premium"))
        } finally {
            db.close()
        }
    }

    @Test
    fun resilientRetryInterceptorHonorsRetryAfterAndRetries5xx() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "2"))
            server.enqueue(MockResponse().setResponseCode(503))
            server.enqueue(MockResponse().setResponseCode(200).setBody("{\"ok\":true}"))

            val recordedDelays = mutableListOf<Long>()
            val client = OkHttpClient.Builder()
                .addInterceptor(
                    ResilientRetryInterceptor(
                        maxRetries = 3,
                        baseDelayMs = 500L,
                        sleeper = { recordedDelays.add(it) },
                        jitterProvider = { 50L }
                    )
                )
                .build()

            val resp = client.newCall(Request.Builder().url(server.url("/v1/me")).build()).execute()
            assertEquals(200, resp.code)
            resp.close()
            assertEquals(2, recordedDelays.size)
            assertEquals(2050L, recordedDelays[0])
            assertEquals(1050L, recordedDelays[1])
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun spotifyAuthAuthenticatorRefreshesOnceOn401() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(401))
            server.enqueue(MockResponse().setResponseCode(200).setBody("{\"ok\":true}"))

            var refreshCalls = 0
            var currentTok = "expired_tok"
            val client = OkHttpClient.Builder()
                .authenticator(
                    SpotifyAuthAuthenticator(
                        refreshTokenProvider = {
                            refreshCalls++
                            currentTok = "fresh_tok"
                            currentTok
                        },
                        currentTokenProvider = { currentTok }
                    )
                )
                .build()

            val req = Request.Builder()
                .url(server.url("/v1/me/playlists"))
                .header("Authorization", "Bearer expired_tok")
                .build()
            val resp = client.newCall(req).execute()
            assertEquals(200, resp.code)
            resp.close()
            assertEquals(1, refreshCalls)
            assertEquals("Bearer expired_tok", server.takeRequest().getHeader("Authorization"))
            assertEquals("Bearer fresh_tok", server.takeRequest().getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun unifiedLinkParserDetectsSpotifyYouTubeMusicAndYouTubeUrls() {
        val spTrack = UnifiedLinkParser.parse("https://open.spotify.com/track/5TRPicyLGbAF2LGBFbHGvO?si=abc")
        assertEquals(LinkPlatform.SPOTIFY, spTrack?.platform)
        assertEquals(LinkContentType.TRACK, spTrack?.contentType)

        val spAlbum = UnifiedLinkParser.parse("spotify:album:5WulAOx9ilWy1h8UGZ1gkI")
        assertEquals(LinkPlatform.SPOTIFY, spAlbum?.platform)
        assertEquals(LinkContentType.ALBUM, spAlbum?.contentType)

        val spPl = UnifiedLinkParser.parse("https://open.spotify.com/intl-en/playlist/37i9dQZF1DXcBWIGoYBM5M")
        assertEquals(LinkPlatform.SPOTIFY, spPl?.platform)
        assertEquals(LinkContentType.PLAYLIST, spPl?.contentType)

        val ytmSong = UnifiedLinkParser.parse("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RDAMVMdQw4w9WgXcQ")
        assertEquals(LinkPlatform.YOUTUBE_MUSIC, ytmSong?.platform)
        assertEquals(LinkContentType.TRACK, ytmSong?.contentType)

        val ytmAlbum = UnifiedLinkParser.parse("https://music.youtube.com/browse/MPREb_1234567890")
        assertEquals(LinkPlatform.YOUTUBE_MUSIC, ytmAlbum?.platform)
        assertEquals(LinkContentType.ALBUM, ytmAlbum?.contentType)

        val ytmPl = UnifiedLinkParser.parse("https://music.youtube.com/playlist?list=PL1234567890ABCDEF")
        assertEquals(LinkPlatform.YOUTUBE_MUSIC, ytmPl?.platform)
        assertEquals(LinkContentType.PLAYLIST, ytmPl?.contentType)

        val ytShort = UnifiedLinkParser.parse("https://youtu.be/dQw4w9WgXcQ")
        assertEquals(LinkPlatform.YOUTUBE, ytShort?.platform)
        assertEquals(LinkContentType.VIDEO, ytShort?.contentType)

        val ytPl = UnifiedLinkParser.parse("https://m.youtube.com/playlist?list=PL9999999999ABCDEF")
        assertEquals(LinkPlatform.YOUTUBE, ytPl?.platform)
        assertEquals(LinkContentType.PLAYLIST, ytPl?.contentType)

        assertEquals(null, UnifiedLinkParser.parse("https://example.com/not-music"))
    }

    @Test
    fun storageSpaceCheckerAndAudioBridgeScoringBehaveAccurately() {
        val tight = StorageSpaceChecker(availableBytesProvider = { 50L * 1024L * 1024L })
        assertFalse(tight.checkForDownload(trackCount = 5, format = "flac").hasEnoughSpace)

        val roomy = StorageSpaceChecker(availableBytesProvider = { 5_000L * 1024L * 1024L })
        assertTrue(roomy.checkForDownload(trackCount = 10, format = "flac").hasEnoughSpace)

        val bridge = SpotifyAudioMatchBridge(mockk(relaxed = true))
        val target = Track(
            id = 1L,
            contentUri = "rexstream://sp/abc",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            durationMs = 200_000L,
            sourceType = TrackSource.SPOTIFY_STREAM,
            spotifyTrackId = "abc"
        )
        val studioScore = bridge.scoreCandidate(
            target,
            OnlineCatalogTrack(videoId = "v1", title = "Blinding Lights", artist = "The Weeknd", album = "After Hours", durationMs = 201_000L)
        )
        val karaokeScore = bridge.scoreCandidate(
            target,
            OnlineCatalogTrack(videoId = "v2", title = "Blinding Lights (Karaoke)", artist = "Karaoke Band", durationMs = 201_000L)
        )
        val beatScore = bridge.scoreCandidate(
            target,
            OnlineCatalogTrack(videoId = "v3", title = "Blinding Lights (Type Beat) Instrumental", artist = "ProdByX", durationMs = 150_000L)
        )
        val slowedScore = bridge.scoreCandidate(
            target,
            OnlineCatalogTrack(videoId = "v4", title = "Blinding Lights (Slowed + Reverb)", artist = "The Weeknd", durationMs = 240_000L)
        )
        val wrongArtistScore = bridge.scoreCandidate(
            target,
            OnlineCatalogTrack(videoId = "v5", title = "Blinding Lights", artist = "Random Cover Guy", durationMs = 200_000L)
        )
        assertTrue(studioScore > 0.92f)
        assertTrue(studioScore > karaokeScore + 0.3f)
        assertTrue(beatScore < SpotifyAudioMatchBridge.MIN_ACCEPTABLE_SCORE)
        assertTrue(slowedScore < SpotifyAudioMatchBridge.MIN_ACCEPTABLE_SCORE)
        assertTrue(wrongArtistScore < SpotifyAudioMatchBridge.MIN_ACCEPTABLE_SCORE)
        assertTrue(target.matchesCatalogVideoId("sp:abc"))
        assertFalse(target.matchesCatalogVideoId("abc"))
        assertTrue(bridge.buildCacheKey(target).startsWith("sp_v5:"))

        // Regression: diacritics ("São Paulo") must fold cleanly to ASCII & reject wrong artists/beats/versions
        val saoPaulo = Track(
            id = 2L,
            contentUri = "rexstream://sp/sp_sao",
            title = "São Paulo (feat. Anitta)",
            artist = "The Weeknd, Anitta",
            album = "Hurry Up Tomorrow",
            durationMs = 301_623L,
            sourceType = TrackSource.SPOTIFY_STREAM,
            spotifyTrackId = "sp_sao"
        )
        assertEquals("sao paulo", com.rexmusic.app.data.spotify.SpotifyTrackMatcher.normalizeForMatch("São Paulo"))
        val realSaoPaulo = bridge.scoreCandidate(
            saoPaulo,
            OnlineCatalogTrack(
                videoId = "p8_ugAjWI5I",
                title = "Sao Paulo",
                artist = "The Weeknd - Topic",
                album = "Hurry Up Tomorrow",
                durationMs = 302_000L
            )
        )
        val wrongBeatSaoPaulo = bridge.scoreCandidate(
            saoPaulo,
            OnlineCatalogTrack(
                videoId = "yt_beat",
                title = "The Weeknd - Sao Paulo TYPE BEAT",
                artist = "RandomBeats",
                durationMs = 301_000L
            )
        )
        val spedUpSaoPaulo = bridge.scoreCandidate(
            saoPaulo,
            OnlineCatalogTrack(
                videoId = "Cn6Y1Z__jAg",
                title = "Sao Paulo (sped up to perfection)",
                artist = "Luke Muzzic",
                durationMs = 236_000L
            )
        )
        val liveStarboy = com.rexmusic.app.data.spotify.SpotifyMatchValidationEngine.validate(
            Track(
                id = 3L,
                contentUri = "rexstream://sp/sp_sb",
                title = "Starboy",
                artist = "The Weeknd, Daft Punk",
                album = "Starboy",
                durationMs = 230_000L,
                sourceType = TrackSource.SPOTIFY_STREAM,
                spotifyTrackId = "sp_sb"
            ),
            com.rexmusic.app.data.spotify.MatchValidationCandidate(
                videoId = "ozgN42sQZ1k",
                title = "Starboy (Live)",
                artist = "The Weeknd",
                uploader = "The Weeknd - Topic",
                durationMs = 230_000L
            )
        )
        assertTrue("Expected real Sao Paulo >= 0.90, got $realSaoPaulo", realSaoPaulo >= 0.90f)
        assertEquals(0f, wrongBeatSaoPaulo, 0.001f)
        assertEquals(0f, spedUpSaoPaulo, 0.001f)
        assertFalse("Expected Live version hard-rejected", liveStarboy.accepted)
    }

    @Test
    fun spotifyAudioBridgeUsesInnerTubePrimaryWithValidationYtDlpFallbackAndBoundedDiskCache() = runTest {
        val cacheDir = java.io.File(context.cacheDir, "sp_v1032_vid_cache_${System.currentTimeMillis()}")
        cacheDir.mkdirs()
        try {
            val ytRepo = mockk<com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository>(relaxed = true)
            io.mockk.coEvery { ytRepo.searchSongsFastForMatching(any(), any()) } answers {
                val q = firstArg<String>().lowercase()
                if ("fallbackonly" in q) {
                    Result.success(emptyList())
                } else {
                    Result.success(
                        listOf(
                            OnlineCatalogTrack(
                                videoId = "bad_beat",
                                title = "The Weeknd - Sao Paulo (Prod. By Random)",
                                artist = "TypeBeats",
                                durationMs = 301_000L
                            ),
                            OnlineCatalogTrack(
                                videoId = "bad_sped",
                                title = "Sao Paulo (sped up to perfection)",
                                artist = "Luke Muzzic",
                                durationMs = 236_000L
                            ),
                            OnlineCatalogTrack(
                                videoId = "p8_ugAjWI5I",
                                title = "São Paulo",
                                artist = "The Weeknd - Topic",
                                album = "Hurry Up Tomorrow",
                                durationMs = 302_000L
                            )
                        )
                    )
                }
            }

            val bridge = SpotifyAudioMatchBridge(ytRepo)
            bridge.attachDiskCacheDir(cacheDir)
            var ytDlpCalls = 0
            bridge.registerYtDlpCandidateSearcher { q, _ ->
                ytDlpCalls++
                if ("fallbackonly" in q.lowercase()) {
                    listOf(
                        com.rexmusic.app.data.downloader.YtDlpSearchCandidate(
                            videoId = "yt_fb_99",
                            title = "FallbackOnly Track",
                            uploader = "Real Artist - Topic",
                            artist = "Real Artist",
                            durationMs = 200_000L
                        )
                    )
                } else {
                    emptyList()
                }
            }

            // 1. Primary path hits InnerTube ONLY — yt-dlp is NOT called when InnerTube validates a match
            val target = Track(
                id = 20L,
                contentUri = "rexstream://sp/sao_paulo",
                title = "São Paulo (feat. Anitta)",
                artist = "The Weeknd, Anitta",
                album = "Hurry Up Tomorrow",
                durationMs = 301_623L,
                sourceType = TrackSource.SPOTIFY_STREAM,
                spotifyTrackId = "sao_paulo"
            )
            val matched = bridge.resolveAudioVideoIdForSpotifyTrack(target).getOrThrow()
            assertEquals("p8_ugAjWI5I", matched)
            assertEquals(0, ytDlpCalls)
            assertEquals("p8_ugAjWI5I", bridge.getCachedVideoId(target))

            // 2. Fallback path calls yt-dlp strictly when InnerTube returns no validated match
            val fallbackTrack = Track(
                id = 21L,
                contentUri = "rexstream://sp/fb_only",
                title = "FallbackOnly Track",
                artist = "Real Artist",
                album = "Fallback Single",
                durationMs = 200_000L,
                sourceType = TrackSource.SPOTIFY_STREAM,
                spotifyTrackId = "fb_only"
            )
            val fbMatched = bridge.resolveAudioVideoIdForSpotifyTrack(fallbackTrack).getOrThrow()
            assertEquals("yt_fb_99", fbMatched)
            assertTrue(ytDlpCalls >= 1)

            // 3. Persistent disk cache survives fresh bridge instances & clearCache deletes it cleanly
            bridge.flushCacheToDiskNow()
            val cacheFile = java.io.File(cacheDir, SpotifyAudioMatchBridge.DISK_CACHE_FILE_NAME)
            assertTrue(cacheFile.exists())
            val reloaded = SpotifyAudioMatchBridge(ytRepo)
            reloaded.attachDiskCacheDir(cacheDir)
            reloaded.hydrateDiskCacheIfAvailable()
            assertEquals("p8_ugAjWI5I", reloaded.getCachedVideoId(target))
            assertEquals("yt_fb_99", reloaded.getCachedVideoId(fallbackTrack))
            reloaded.clearCache()
            assertEquals(0, reloaded.cachedEntryCount())
            assertFalse(cacheFile.exists())

            // 4. Bounded on-screen prefetch caps at MAX_PREFETCH_ON_SCREEN (8) and NEVER calls yt-dlp
            val prefetchRepo = mockk<com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository>(relaxed = true)
            val prefetchedQueries = java.util.Collections.synchronizedList(mutableListOf<String>())
            io.mockk.coEvery { prefetchRepo.searchSongsFastForMatching(any(), any()) } answers {
                val q = firstArg<String>()
                prefetchedQueries.add(q)
                val num = Regex("""\d+""").find(q)?.value ?: "0"
                Result.success(
                    listOf(
                        OnlineCatalogTrack(
                            videoId = "vid_$num",
                            title = "Track $num",
                            artist = "Artist $num - Topic",
                            durationMs = 200_000L
                        )
                    )
                )
            }
            val pfBridge = SpotifyAudioMatchBridge(prefetchRepo)
            var pfYtDlpCalls = 0
            pfBridge.registerYtDlpCandidateSearcher { _, _ ->
                pfYtDlpCalls++
                emptyList()
            }
            val visibleBatch = (1..12).map { i ->
                Track(
                    id = 100L + i,
                    contentUri = "rexstream://sp/pf_$i",
                    title = "Track $i",
                    artist = "Artist $i",
                    album = "Album $i",
                    durationMs = 200_000L,
                    sourceType = TrackSource.SPOTIFY_STREAM,
                    spotifyTrackId = "pf_$i"
                )
            }
            pfBridge.prefetchVisibleTracksDebounced(visibleBatch, scopeKey = "test_home", debounceMs = 0L)
            val waitDeadline = System.currentTimeMillis() + 3_000L
            while (pfBridge.cachedEntryCount() < SpotifyAudioMatchBridge.MAX_PREFETCH_ON_SCREEN && System.currentTimeMillis() < waitDeadline) {
                Thread.sleep(25L)
            }
            Thread.sleep(100L)
            assertEquals(SpotifyAudioMatchBridge.MAX_PREFETCH_ON_SCREEN, pfBridge.cachedEntryCount())
            assertEquals(0, pfYtDlpCalls)

            // 5. OnlineStreamResolver default (preferYtDlpPrimary=false) uses InnerTube FIRST; explicit override still works
            val resolver = com.rexmusic.app.audio.streaming.OnlineStreamResolver(mockk(relaxed = true))
            val callOrder = mutableListOf<String>()
            resolver.registerFallbackProviders(
                innerTubeProvider = {
                    callOrder.add("innertube")
                    listOf(
                        com.rexmusic.app.audio.streaming.AudioCandidateDescriptor(
                            url = "https://example.com/it.m4a",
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
                ytDlpProvider = {
                    callOrder.add("ytdlp")
                    listOf(
                        com.rexmusic.app.audio.streaming.AudioCandidateDescriptor(
                            url = "https://example.com/ytdlp.webm",
                            formatName = "WebM Opus",
                            mimeType = "audio/webm",
                            bitrateKbps = 160,
                            isProgressiveHttp = true,
                            isOpusContainer = true,
                            isM4aContainer = false,
                            itag = 251
                        )
                    )
                }
            )
            val fastStream = resolver.resolveAudioStream(
                videoId = "p8_ugAjWI5I",
                quality = com.rexmusic.app.domain.model.OnlineStreamQuality.HIGH_OPUS,
                forceRefresh = true
            ).getOrThrow()
            assertEquals(listOf("innertube"), callOrder)
            assertEquals("https://example.com/it.m4a", fastStream.url)

            callOrder.clear()
            val overrideStream = resolver.resolveAudioStream(
                videoId = "p8_ugAjWI5I",
                quality = com.rexmusic.app.domain.model.OnlineStreamQuality.HIGH_OPUS,
                forceRefresh = true,
                preferYtDlpPrimary = true
            ).getOrThrow()
            assertEquals(listOf("ytdlp"), callOrder)
            assertEquals("https://example.com/ytdlp.webm", overrideStream.url)
        } finally {
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun migration5To6AddsSourceIsolationColumnsAndProfileTable() {
        val dbName = "rex_mig_5_6_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `artworkUri` TEXT, `spotifyPlaylistId` TEXT, `isSpotifySynced` INTEGER NOT NULL, `isPinned` INTEGER NOT NULL, `pinnedAtMs` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE `spotify_playlists` (`spotifyId` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `ownerName` TEXT NOT NULL, `isCollaborative` INTEGER NOT NULL, `isPrivate` INTEGER NOT NULL, `artworkUrl` TEXT, `totalTracks` INTEGER NOT NULL, `importedTracks` INTEGER NOT NULL, `selectedForImport` INTEGER NOT NULL, `lastSyncedAtMs` INTEGER NOT NULL, PRIMARY KEY(`spotifyId`))")
                        db.execSQL("CREATE TABLE `spotify_track_candidates` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `spotifyTrackId` TEXT NOT NULL, `playlistSpotifyId` TEXT NOT NULL, `positionInPlaylist` INTEGER NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `albumArtist` TEXT NOT NULL, `trackNumber` INTEGER NOT NULL, `discNumber` INTEGER NOT NULL, `releaseYear` INTEGER NOT NULL, `genre` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `artworkUrl` TEXT, `isrc` TEXT, `matchedLocalTrackId` INTEGER, `matchStatus` TEXT NOT NULL, `matchConfidence` REAL NOT NULL, `matchNotes` TEXT NOT NULL, `approvedForDownload` INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE `ytm_playlists` (`youtubePlaylistId` TEXT NOT NULL, `browseId` TEXT NOT NULL, `title` TEXT NOT NULL, `subtitle` TEXT NOT NULL, `artworkUrl` TEXT, `totalTracks` INTEGER NOT NULL, `importedTracks` INTEGER NOT NULL, `selectedForImport` INTEGER NOT NULL, `isLikedSongs` INTEGER NOT NULL, `lastSyncedAtMs` INTEGER NOT NULL, PRIMARY KEY(`youtubePlaylistId`))")
                        db.execSQL("CREATE TABLE `ytm_track_candidates` (`id` TEXT NOT NULL, `videoId` TEXT NOT NULL, `playlistId` TEXT NOT NULL, `positionInPlaylist` INTEGER NOT NULL, `title` TEXT NOT NULL, `artist` TEXT NOT NULL, `album` TEXT NOT NULL, `durationMs` INTEGER NOT NULL, `artworkUrl` TEXT, `matchedLocalTrackId` INTEGER, `matchStatus` TEXT NOT NULL, `matchConfidence` REAL NOT NULL, `matchNotes` TEXT, `selectedForDownload` INTEGER NOT NULL, PRIMARY KEY(`id`))")
                        db.execSQL("INSERT INTO `playlists` VALUES (1, 'Saved YT', '', NULL, 'ytm_PL1', 0, 0, 0, 100, 100)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val sqlite = helper.writableDatabase
        AppModule.MIGRATION_5_6.migrate(sqlite)

        sqlite.query("SELECT sourceType, accountId FROM playlists WHERE id = 1").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("YOUTUBE_MUSIC", c.getString(0))
            assertEquals("", c.getString(1))
        }
        sqlite.query("SELECT name FROM sqlite_master WHERE type='table' AND name='spotify_account_profiles'").use { c ->
            assertTrue(c.moveToFirst())
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun simpleBasePlayerExportsPlaylistMetadataAndSourceExtras() {
        val track = Track(
            id = 55L,
            contentUri = "rexstream://sp/track55",
            title = "Midnight City",
            artist = "M83",
            album = "Hurry Up, We're Dreaming",
            durationMs = 244_000L,
            trackNumber = 1,
            totalTrackCount = 12,
            sourceType = TrackSource.SPOTIFY_STREAM,
            spotifyTrackId = "track55",
            isFavorite = true
        )
        val mockManager = mockk<RexPlaybackManager>(relaxed = true)
        every { mockManager.uiState } returns MutableStateFlow(
            PlaybackUiState(currentTrack = track, queue = listOf(track), currentIndex = 0, durationMs = 244_000L)
        )
        every { mockManager.currentArtwork } returns MutableStateFlow(null)
        every { mockManager.positionMs } returns MutableStateFlow(10_000L)
        every { mockManager.timelineSyncVersion } returns MutableStateFlow(1L)
        every { mockManager.activePlaylistId } returns MutableStateFlow("sp_pl_99")
        every { mockManager.activePlaylistTitle } returns MutableStateFlow("Night Drive")

        val player = RexSimpleBasePlayer(Looper.getMainLooper(), mockManager)
        try {
            val state = player.snapshotStateForTest()
            assertEquals("Night Drive", state.playlistMetadata.title.toString())
            val meta = state.playlist[0].mediaMetadata
            assertNotNull(meta)
            assertEquals(12, meta?.totalTrackCount)
            assertEquals("sp_pl_99", meta?.extras?.getString(RexSimpleBasePlayer.EXTRA_PLAYLIST_ID))
            assertEquals("SPOTIFY_STREAM", meta?.extras?.getString(RexSimpleBasePlayer.EXTRA_SOURCE_TYPE))
            assertEquals(true, meta?.extras?.getBoolean(RexSimpleBasePlayer.EXTRA_IS_LIKED))

            val spLayout = MusicPlaybackService.buildNotificationCustomLayout(
                sourceKind = MusicSourceKind.SPOTIFY,
                isFavorite = true,
                shuffleEnabled = false,
                repeatMode = RepeatMode.ALL
            )
            assertEquals(3, spLayout.size)
            assertEquals(MusicPlaybackService.CMD_TOGGLE_LIKE, spLayout[0].sessionCommand?.customAction)
            assertEquals(MusicPlaybackService.CMD_TOGGLE_SHUFFLE, spLayout[1].sessionCommand?.customAction)
            assertEquals(MusicPlaybackService.CMD_CYCLE_REPEAT, spLayout[2].sessionCommand?.customAction)

            val spCatalog = OnlineCatalogTrack(
                videoId = "sp:track_abc123",
                title = "Blinding Lights",
                artist = "The Weeknd",
                durationMs = 200_000L
            ).toPlayableStreamTrack()
            assertEquals(TrackSource.SPOTIFY_STREAM, spCatalog.sourceType)
            assertEquals("rexstream://sp/track_abc123", spCatalog.contentUri)
            assertEquals("track_abc123", spCatalog.resolvedSpotifyTrackId)
            assertEquals("Spotify", spCatalog.shortOriginBadgeLabel())

            val ytCatalog = OnlineCatalogTrack(
                videoId = "dQw4w9WgXcQ",
                title = "Song",
                artist = "Artist",
                durationMs = 200_000L
            ).toPlayableStreamTrack()
            assertEquals(TrackSource.ONLINE_STREAM, ytCatalog.sourceType)
            assertEquals("rexstream://yt/dQw4w9WgXcQ", ytCatalog.contentUri)
            assertEquals("dQw4w9WgXcQ", ytCatalog.resolvedYoutubeVideoId)
        } finally {
            player.release()
        }
    }

    @Test
    fun spotifyWebPlaybackEngineReportsFallbackCleanlyForFreeAccounts() {
        val engine = com.rexmusic.app.data.spotify.SpotifyWebPlaybackEngine()
        val freeState = engine.checkWidevineCompatibility(isPremiumAccount = false)
        assertFalse(freeState.isReady)
        assertTrue(freeState.usingFallbackBridge)
        assertTrue(freeState.summary.contains("Free", ignoreCase = true))
        assertEquals(
            com.rexmusic.app.data.spotify.SpotifyWebPlaybackEngine.OFFICIAL_SDK_URL,
            freeState.sdkUrl
        )
    }

    @Test
    fun spotifyScopesIncludeWrappedTopAndFollowEndpoints() {
        val scopes = com.rexmusic.app.data.spotify.SpotifyPkceAuthManager.SPOTIFY_SCOPES
        assertTrue(scopes.contains("user-follow-read"))
        assertTrue(scopes.contains("user-follow-modify"))
        assertTrue(scopes.contains("user-top-read"))
        assertTrue(scopes.contains("user-read-recently-played"))
        assertTrue(scopes.contains("user-library-read"))
        assertTrue(scopes.contains("user-library-modify"))
        assertTrue(scopes.contains("playlist-read-private"))
    }

    @Test
    fun spotifySourcePopulatesRichHomeFeedSearchAndArtistDetail() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/v1/me/player/recently-played") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"track":{"id":"t1","name":"Starboy","duration_ms":230000,"artists":[{"id":"a1","name":"The Weeknd"}],"album":{"id":"alb1","name":"Starboy","images":[{"url":"https://img/1.jpg"}]}}}]}"""
                    )
                    p.startsWith("/v1/me/top/tracks") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"t2","name":"Blinding Lights","duration_ms":200000,"artists":[{"id":"a1","name":"The Weeknd"}],"album":{"id":"alb2","name":"After Hours","images":[{"url":"https://img/2.jpg"}]}}]}"""
                    )
                    p.startsWith("/v1/me/top/artists") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"a1","name":"The Weeknd","images":[{"url":"https://img/a1.jpg"}],"genres":["synth-pop"]}]}"""
                    )
                    p.startsWith("/v1/me/albums") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"album":{"id":"alb2","name":"After Hours","release_date":"2020-03-20","artists":[{"name":"The Weeknd"}],"images":[{"url":"https://img/2.jpg"}]}}]}"""
                    )
                    p.startsWith("/v1/me/following") -> MockResponse().setResponseCode(200).setBody(
                        """{"artists":{"items":[{"id":"a1","name":"The Weeknd","images":[{"url":"https://img/a1.jpg"}]}]}}"""
                    )
                    p.startsWith("/v1/browse/new-releases") -> MockResponse().setResponseCode(200).setBody(
                        """{"albums":{"items":[{"id":"alb3","name":"New Drop","release_date":"2026-12-01","artists":[{"name":"Synth Kid"}],"images":[{"url":"https://img/3.jpg"}]}]}}"""
                    )
                    p.startsWith("/v1/search") -> MockResponse().setResponseCode(200).setBody(
                        """{"tracks":{"items":[{"id":"t2","name":"Blinding Lights","duration_ms":200000,"artists":[{"id":"a1","name":"The Weeknd"}],"album":{"id":"alb2","name":"After Hours","images":[{"url":"https://img/2.jpg"}]}}]},"artists":{"items":[{"id":"a1","name":"The Weeknd","images":[{"url":"https://img/a1.jpg"}]}]},"albums":{"items":[{"id":"alb2","name":"After Hours","artists":[{"name":"The Weeknd"}],"images":[{"url":"https://img/2.jpg"}]}]},"playlists":{"items":[]}}"""
                    )
                    p.startsWith("/v1/artists/a1/top-tracks") -> MockResponse().setResponseCode(200).setBody(
                        """{"tracks":[{"id":"t2","name":"Blinding Lights","duration_ms":200000,"artists":[{"id":"a1","name":"The Weeknd"}],"album":{"id":"alb2","name":"After Hours","images":[{"url":"https://img/2.jpg"}]}}]}"""
                    )
                    p.startsWith("/v1/artists/a1/albums") -> {
                        val limitVal = Regex("limit=(\\d+)").find(p)?.groupValues?.get(1)?.toIntOrNull() ?: -1
                        assertTrue("Expected limit in 1..10 on /artists/albums but got $p", limitVal in 1..10)
                        when {
                            Regex("include_groups=single(&|$)").containsMatchIn(p) -> MockResponse().setResponseCode(200).setBody(
                                """{"items":[{"id":"s1","name":"Heartless","album_group":"single","release_date":"2019-11-27","artists":[{"name":"The Weeknd"}],"images":[{"url":"https://img/s1.jpg"}]}]}"""
                            )
                            Regex("include_groups=appears_on(&|$)").containsMatchIn(p) -> MockResponse().setResponseCode(200).setBody(
                                """{"items":[{"id":"ap1","name":"Metro Boomin Heroes","album_group":"appears_on","release_date":"2022-12-02","artists":[{"name":"Metro Boomin"}],"images":[{"url":"https://img/ap1.jpg"}]}]}"""
                            )
                            Regex("include_groups=compilation(&|$)").containsMatchIn(p) -> MockResponse().setResponseCode(200).setBody(
                                """{"items":[]}"""
                            )
                            else -> MockResponse().setResponseCode(200).setBody(
                                """{"items":[{"id":"alb2","name":"After Hours","album_group":"album","release_date":"2020-03-20","artists":[{"name":"The Weeknd"}],"images":[{"url":"https://img/2.jpg"}]}]}"""
                            )
                        }
                    }
                    p == "/v1/artists/a1" -> MockResponse().setResponseCode(200).setBody(
                        """{"id":"a1","name":"The Weeknd","followers":{"total":125000000},"genres":["canadian pop","r&b"],"images":[{"url":"https://img/a1.jpg"}]}"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
            val api = retrofit2.Retrofit.Builder()
                .baseUrl(server.url("/"))
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(com.rexmusic.app.data.spotify.SpotifyWebApiService::class.java)
            val authMock = mockk<com.rexmusic.app.data.spotify.SpotifyPkceAuthManager>(relaxed = true)
            io.mockk.coEvery { authMock.getValidAccessToken() } returns Result.success("fake_tok")
            io.mockk.coEvery { authMock.activeAccountId() } returns "acct_1"
            every { authMock.authenticatedWebApi } returns api

            val source = com.rexmusic.app.data.spotify.SpotifySource(
                authManager = authMock,
                spotifyImportRepo = mockk(relaxed = true),
                spotifyDao = db.spotifyImportDao(),
                audioBridge = mockk(relaxed = true)
            )
            val feed = source.loadHomeFeed(forceRefresh = false).getOrThrow()
            assertTrue(feed.isAuthenticatedFeed)
            assertTrue(feed.historyTracks.any { it.title == "Starboy" })
            assertTrue(feed.shelves.any { it.id == "sp_recommended_stations" })
            assertTrue(feed.shelves.any { it.id == "sp_on_repeat" })
            assertTrue(feed.shelves.any { it.id == "sp_heavy_rotation" })
            assertTrue(feed.shelves.any { it.id == "sp_top_artists" })
            assertTrue(feed.shelves.any { it.id == "sp_saved_albums" })
            assertTrue(feed.shelves.any { it.id == "sp_followed_artists" })
            assertTrue(feed.shelves.any { it.id == "sp_all_time" })
            assertTrue(feed.shelves.any { it.id == "sp_new_releases" })
            assertEquals(1, source.savedAlbums.value.size)
            assertEquals(1, source.followedArtists.value.size)

            val search = source.search("weeknd", com.rexmusic.app.domain.model.OnlineSearchFilter.ALL).getOrThrow()
            assertEquals(1, search.songs.size)
            assertEquals(1, search.artists.size)
            assertEquals("spotify:artist:a1", search.artists.first().browseId)
            assertEquals(1, search.albums.size)

            val detail = source.fetchArtistDetail("spotify:artist:a1").getOrThrow()
            assertEquals("The Weeknd", detail.name)
            assertEquals(2, detail.topSongs.size)
            assertEquals(1, detail.albums.size)
            assertEquals(1, detail.singles.size)
            assertEquals(1, detail.featuredOn.size)
            assertTrue(detail.subscribersText.contains("followers"))

            // Two-way Spotify Liked Songs snapshot updates optimistically even offline/unmocked PUT
            val spTrack = com.rexmusic.app.domain.model.Track(
                id = -123L,
                contentUri = "rexstream://sp/track_like_9",
                title = "Save Your Tears",
                artist = "The Weeknd",
                album = "After Hours",
                durationMs = 215_000L,
                sourceType = com.rexmusic.app.domain.model.TrackSource.SPOTIFY_STREAM,
                spotifyTrackId = "track_like_9"
            )
            source.setTrackFavorite(spTrack, true)
            assertTrue("track_like_9" in source.likedTrackIdsSnapshot())
            source.recordLocalListeningEvent(spTrack)
            source.setTrackFavorite(spTrack, false)
            assertFalse("track_like_9" in source.likedTrackIdsSnapshot())

            // Verify strict search cap limit=10 & pagination error propagation
            val searchLimitServer = MockWebServer()
            val capturedPaths = java.util.Collections.synchronizedList(mutableListOf<String>())
            searchLimitServer.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(req: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val p = req.path.orEmpty()
                    capturedPaths.add(p)
                    return MockResponse().setResponseCode(200).setBody(
                        """{"tracks":{"items":[]},"artists":{"items":[]},"albums":{"items":[]},"playlists":{"items":[]}}"""
                    )
                }
            }
            searchLimitServer.start()
            try {
                val capApi = retrofit2.Retrofit.Builder()
                    .baseUrl(searchLimitServer.url("/"))
                    .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                    .build()
                    .create(com.rexmusic.app.data.spotify.SpotifyWebApiService::class.java)
                val capAuth = mockk<com.rexmusic.app.data.spotify.SpotifyPkceAuthManager>(relaxed = true)
                io.mockk.coEvery { capAuth.getValidAccessToken() } returns Result.success("tok")
                io.mockk.coEvery { capAuth.activeAccountId() } returns "acct_1"
                every { capAuth.authenticatedWebApi } returns capApi
                val capSource = com.rexmusic.app.data.spotify.SpotifySource(capAuth, mockk(relaxed = true), db.spotifyImportDao(), mockk(relaxed = true))
                capSource.search("daft punk", com.rexmusic.app.domain.model.OnlineSearchFilter.ALL).getOrThrow()
                assertTrue(capturedPaths.all { it.contains("limit=10") })
                assertTrue(capturedPaths.any { it.contains("offset=0") })
                assertTrue(capturedPaths.any { it.contains("offset=10") })
            } finally {
                searchLimitServer.shutdown()
            }

            // Strict Spotify session lyrics isolation: never invokes YouTube lyrics fetcher
            val lyricsRepo = com.rexmusic.app.data.lyrics.LyricsRepository(
                context = context,
                lyricsDao = db.lyricsDao(),
                metadataExtractor = mockk(relaxed = true),
                okHttpClient = OkHttpClient(),
                json = json
            )
            var ytCalled = false
            lyricsRepo.getLyricsForTrack(
                track = spTrack,
                allowNetworkFetch = false,
                forceRefresh = true,
                providerPreference = com.rexmusic.app.domain.model.LyricsProviderPreference.SESSION_PROVIDER,
                isYouTubeSignedIn = true,
                isSpotifySession = true,
                youtubeLyricsFetcher = {
                    ytCalled = true
                    null
                }
            )
            assertFalse(ytCalled)

            source.clearCachedSession()
            assertTrue(source.savedAlbums.value.isEmpty())
            assertTrue(source.followedArtists.value.isEmpty())
        } finally {
            db.close()
            server.shutdown()
        }
    }

    @Test
    fun resilientRetryInterceptorFailsFastOnLongRetryAfter429() {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "30"))
            val recordedDelays = mutableListOf<Long>()
            val client = OkHttpClient.Builder()
                .addInterceptor(
                    ResilientRetryInterceptor(
                        maxRetries = 2,
                        baseDelayMs = 500L,
                        maxDelayMs = 3_000L,
                        sleeper = { recordedDelays.add(it) },
                        jitterProvider = { 0L }
                    )
                )
                .build()

            val resp = client.newCall(Request.Builder().url(server.url("/v1/me/top/tracks")).build()).execute()
            assertEquals(429, resp.code)
            resp.close()
            assertTrue("Expected zero sleeps on Retry-After: 30", recordedDelays.isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun spotifySourceHydratesAndClearsDiskCacheAndRespectsLazyRateLimitBudget() = runTest {
        val cacheDir = java.io.File(context.cacheDir, "sp_cache_test_${System.currentTimeMillis()}")
        cacheDir.mkdirs()
        val requestPaths = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(req: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val p = req.path.orEmpty()
                requestPaths.add(p)
                return when {
                    p.startsWith("/v1/me/player/recently-played") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"track":{"id":"t1","name":"Tore Up","duration_ms":130000,"artists":[{"id":"dt1","name":"Don Toliver"}],"album":{"id":"hp","name":"HARDSTONE PSYCHO","images":[{"url":"https://img/hp.jpg"}]}}}]}"""
                    )
                    p.startsWith("/v1/me/top/tracks") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"t2","name":"Bandit","duration_ms":148000,"artists":[{"id":"dt1","name":"Don Toliver"}],"album":{"id":"hp","name":"HARDSTONE PSYCHO","images":[{"url":"https://img/hp.jpg"}]}}]}"""
                    )
                    p.startsWith("/v1/me/top/artists") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"dt1","name":"Don Toliver","images":[{"url":"https://img/dt.jpg"}]}]}"""
                    )
                    p.startsWith("/v1/me/albums") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"album":{"id":"hp","name":"HARDSTONE PSYCHO","release_date":"2024-06-14","artists":[{"name":"Don Toliver"}],"images":[{"url":"https://img/hp.jpg"}]}}]}"""
                    )
                    p.startsWith("/v1/me/following") -> MockResponse().setResponseCode(200).setBody(
                        """{"artists":{"items":[{"id":"dt1","name":"Don Toliver","images":[{"url":"https://img/dt.jpg"}]}]}}"""
                    )
                    p.startsWith("/v1/search") -> MockResponse().setResponseCode(200).setBody(
                        """{"playlists":{"items":[]},"tracks":{"items":[]}}"""
                    )
                    p.startsWith("/v1/artists/dt1/albums") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"hp","name":"HARDSTONE PSYCHO","release_date":"2024-06-14","artists":[{"name":"Don Toliver"}],"images":[{"url":"https://img/hp.jpg"}]}],"next":null}"""
                    )
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }
        server.start()
        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
            val api = retrofit2.Retrofit.Builder()
                .baseUrl(server.url("/"))
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(com.rexmusic.app.data.spotify.SpotifyWebApiService::class.java)
            val authMock = mockk<com.rexmusic.app.data.spotify.SpotifyPkceAuthManager>(relaxed = true)
            io.mockk.coEvery { authMock.getValidAccessToken() } returns Result.success("tok_cache")
            io.mockk.coEvery { authMock.activeAccountId() } returns "acct_cache_1"
            every { authMock.authenticatedWebApi } returns api

            val writer = com.rexmusic.app.data.spotify.SpotifySource(
                authMock,
                mockk(relaxed = true),
                db.spotifyImportDao(),
                mockk(relaxed = true)
            )
            writer.attachDiskCacheDir(cacheDir)
            val fresh = writer.loadHomeFeed(forceRefresh = false).getOrThrow()
            assertTrue(fresh.shelves.isNotEmpty())
            assertTrue("Expected lean <= 12 total calls on cold Home load, got ${requestPaths.size}: $requestPaths", requestPaths.size <= 12)

            // Hydrate a brand-new instance from disk without hitting the network!
            val reader = com.rexmusic.app.data.spotify.SpotifySource(
                authMock,
                mockk(relaxed = true),
                db.spotifyImportDao(),
                mockk(relaxed = true)
            )
            reader.attachDiskCacheDir(cacheDir)
            reader.hydrateDiskCacheIfAvailable()
            assertTrue(reader.cachedHomeFeed.value.historyTracks.any { it.title == "Tore Up" })
            assertEquals(1, reader.savedAlbums.value.size)
            assertEquals(1, reader.followedArtists.value.size)

            // Clearing session wipes memory AND disk cache files
            reader.clearCachedSession()
            val afterClear = cacheDir.listFiles { f -> f.name.startsWith("spotify_home_cache_") }.orEmpty()
            assertTrue("Expected disk cache deleted on clearCachedSession()", afterClear.isEmpty())
            assertTrue(reader.cachedHomeFeed.value.shelves.isEmpty())
        } finally {
            db.close()
            server.shutdown()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun spotifyV1028UnfollowLibraryEndpointRecencyAndArtistFallback() = runTest {
        val cacheDir = java.io.File(context.cacheDir, "sp_v1028_test_${System.currentTimeMillis()}")
        cacheDir.mkdirs()
        val seenRequests = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val m = request.method.orEmpty()
                val p = request.path.orEmpty()
                seenRequests.add("$m $p")
                return when {
                    p.startsWith("/v1/me/library") && m == "DELETE" && p.contains("spotify%3Aartist%3Alegacy404") ->
                        MockResponse().setResponseCode(404)
                    p.startsWith("/v1/me/following") && m == "DELETE" && p.contains("legacy404") ->
                        MockResponse().setResponseCode(200)
                    p.startsWith("/v1/me/library") && (m == "PUT" || m == "DELETE") ->
                        MockResponse().setResponseCode(200)
                    p.startsWith("/v1/me/player/recently-played") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"played_at":"2026-12-29T18:00:00Z","context":{"uri":"spotify:playlist:pl_recent_1"},"track":{"id":"t1","name":"E85","duration_ms":153000,"artists":[{"id":"dt1","name":"Don Toliver"}],"album":{"id":"alb_oct","name":"OCTANE","images":[{"url":"https://img/oct.jpg"}]}}}]}"""
                    )
                    p.startsWith("/v1/me/albums") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"added_at":"2026-12-28T10:00:00Z","album":{"id":"alb_oct","name":"OCTANE","release_date":"2026-01-10","artists":[{"id":"dt1","name":"Don Toliver"}],"images":[{"url":"https://img/oct.jpg"}]}}]}"""
                    )
                    p.startsWith("/v1/me/following") -> MockResponse().setResponseCode(200).setBody(
                        """{"artists":{"items":[{"id":"dt1","name":"Don Toliver","images":[{"url":"https://img/dt.jpg"}]}]}}"""
                    )
                    p.startsWith("/v1/me/top/") -> MockResponse().setResponseCode(200).setBody("""{"items":[]}""")
                    p == "/v1/artists/dt1" -> MockResponse().setResponseCode(200).setBody(
                        """{"id":"dt1","name":"Don Toliver","images":[{"url":"https://img/dt.jpg"}]}"""
                    )
                    p.startsWith("/v1/artists/dt1/top-tracks") -> MockResponse().setResponseCode(403)
                    p.startsWith("/v1/artists/dt1/albums") && p.contains("include_groups=") ->
                        MockResponse().setResponseCode(400)
                    p.startsWith("/v1/artists/dt1/albums") ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"items":[
                                {"id":"alb_hp","name":"HARDSTONE PSYCHO","album_group":"album","release_date":"2024-06-14","artists":[{"id":"dt1","name":"Don Toliver"}],"images":[{"url":"https://img/hp.jpg"}]},
                                {"id":"sgl_1","name":"Bandit","album_group":"single","release_date":"2024-02-01","artists":[{"id":"dt1","name":"Don Toliver"}],"images":[{"url":"https://img/b.jpg"}]},
                                {"id":"ap_1","name":"HEROES & VILLAINS","album_group":"appears_on","release_date":"2022-12-02","artists":[{"id":"mb1","name":"Metro Boomin"}],"images":[{"url":"https://img/hv.jpg"}]}
                            ]}"""
                        )
                    p.startsWith("/v1/search") && p.contains("type=track") -> MockResponse().setResponseCode(200).setBody(
                        """{"tracks":{"items":[
                            {"id":"tr_1","name":"No Pole","duration_ms":187000,"artists":[{"id":"dt1","name":"Don Toliver"}],"album":{"id":"alb_ls","name":"Love Sick (Deluxe)","images":[{"url":"https://img/ls.jpg"}]}},
                            {"id":"tr_2","name":"No Idea","duration_ms":154000,"artists":[{"id":"dt1","name":"Don Toliver"}],"album":{"id":"alb_hh","name":"Heaven Or Hell","images":[{"url":"https://img/hh.jpg"}]}}
                        ]}}"""
                    )
                    p.startsWith("/v1/albums/alb_hp/tracks") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"id":"tr_3","name":"Tore Up","duration_ms":130000,"artists":[{"id":"dt1","name":"Don Toliver"}]}]}"""
                    )
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }
        server.start()
        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }
            val api = retrofit2.Retrofit.Builder()
                .baseUrl(server.url("/"))
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(com.rexmusic.app.data.spotify.SpotifyWebApiService::class.java)
            val authMock = mockk<com.rexmusic.app.data.spotify.SpotifyPkceAuthManager>(relaxed = true)
            io.mockk.coEvery { authMock.getValidAccessToken() } returns Result.success("tok_28")
            io.mockk.coEvery { authMock.activeAccountId() } returns "acct_28"
            every { authMock.authenticatedWebApi } returns api
            every { authMock.apiBaseUrlOverride } returns server.url("/").toString()

            val source = com.rexmusic.app.data.spotify.SpotifySource(
                authMock,
                mockk(relaxed = true),
                db.spotifyImportDao(),
                mockk(relaxed = true)
            )
            source.attachDiskCacheDir(cacheDir)
            source.publicMetadataFetcher = { "3.4M fans" to "American rapper and singer from Houston." }

            source.loadHomeFeed(forceRefresh = false).getOrThrow()
            assertEquals(1, source.followedArtists.value.size)
            assertTrue((source.recencyIndex.value.playlistsMs["pl_recent_1"] ?: 0L) > 0L)
            assertTrue((source.recencyIndex.value.albumsMs["spotify:album:alb_oct"] ?: 0L) > 0L)
            assertTrue((source.recencyIndex.value.artistsMs["don toliver"] ?: 0L) > 0L)

            // Artist detail recovers Albums, Singles, Featured On, Songs, Fans & Bio even when filtered /albums returns 400 and /top-tracks returns 403
            val detail = source.fetchArtistDetail("spotify:artist:dt1").getOrThrow()
            assertEquals("Don Toliver", detail.name)
            assertTrue(detail.isSubscribed)
            assertEquals("3.4M fans", detail.subscribersText)
            assertTrue(detail.description.contains("Houston"))
            assertEquals(1, detail.albums.size)
            assertEquals(1, detail.singles.size)
            assertEquals(1, detail.featuredOn.size)
            assertTrue(detail.topSongs.size >= 3)

            // Unfollow uses unified DELETE /v1/me/library?uris=spotify:artist:dt1 and persists removal immediately
            assertTrue(source.setArtistFollowed("spotify:artist:dt1", false).getOrThrow())
            assertTrue(source.followedArtists.value.isEmpty())
            assertTrue(seenRequests.any { it.startsWith("DELETE /v1/me/library?uris=") && it.contains("dt1") })
            val detailAfter = source.fetchArtistDetail("spotify:artist:dt1").getOrThrow()
            assertFalse(detailAfter.isSubscribed)

            // Disk cache also reflects unfollow AND recency index on cold restart!
            val reloaded = com.rexmusic.app.data.spotify.SpotifySource(
                authMock,
                mockk(relaxed = true),
                db.spotifyImportDao(),
                mockk(relaxed = true)
            )
            reloaded.attachDiskCacheDir(cacheDir)
            reloaded.hydrateDiskCacheIfAvailable()
            assertTrue(reloaded.followedArtists.value.isEmpty())
            assertTrue((reloaded.recencyIndex.value.playlistsMs["pl_recent_1"] ?: 0L) > 0L)

            // Legacy fallback when /v1/me/library returns 404
            assertTrue(source.setArtistFollowed("spotify:artist:legacy404", false).getOrThrow())
            assertTrue(seenRequests.any { it.startsWith("DELETE /v1/me/following") && it.contains("legacy404") })

            // v1.0.29 ArtistCompletenessEngine: when Spotify returns empty songs/albums/singles (like The Weeknd on 429),
            // Deezer catalog fallback fills them with playable sp:dz_* tracks & spotify:dz_album:* releases.
            val weekndServer = MockWebServer()
            weekndServer.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val p = request.path.orEmpty()
                    return when {
                        p == "/v1/artists/wknd1" -> MockResponse().setResponseCode(200).setBody(
                            """{"id":"wknd1","name":"The Weeknd","images":[{"url":"https://img/wknd.jpg"}]}"""
                        )
                        p.startsWith("/v1/artists/wknd1/albums") -> MockResponse().setResponseCode(429)
                        p.startsWith("/v1/artists/wknd1/top-tracks") -> MockResponse().setResponseCode(429)
                        p.startsWith("/v1/search") -> MockResponse().setResponseCode(429)
                        else -> MockResponse().setResponseCode(200).setBody("{}")
                    }
                }
            }
            weekndServer.start()
            try {
                val wApi = retrofit2.Retrofit.Builder()
                    .baseUrl(weekndServer.url("/"))
                    .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                    .build()
                    .create(com.rexmusic.app.data.spotify.SpotifyWebApiService::class.java)
                val wAuth = mockk<com.rexmusic.app.data.spotify.SpotifyPkceAuthManager>(relaxed = true)
                io.mockk.coEvery { wAuth.getValidAccessToken() } returns Result.success("tok_w")
                io.mockk.coEvery { wAuth.activeAccountId() } returns "acct_w"
                every { wAuth.authenticatedWebApi } returns wApi
                every { wAuth.apiBaseUrlOverride } returns weekndServer.url("/").toString()
                val wSource = com.rexmusic.app.data.spotify.SpotifySource(
                    wAuth,
                    mockk(relaxed = true),
                    db.spotifyImportDao(),
                    mockk(relaxed = true)
                )
                wSource.publicMetadataFetcher = { "14.9M fans" to "Abel Tesfaye is a Canadian singer." }
                // Mirror live regional Deezer response: nb_fan present, but top/albums empty -> iTunes rescues!
                wSource.deezerCatalogFallbackFetcher = {
                    com.rexmusic.app.data.spotify.DeezerArtistCatalogFallback(
                        artistId = 4050205L,
                        fansText = "14.9M fans",
                        artworkUrl = "https://img/dz_wknd.jpg"
                    )
                }
                wSource.itunesCatalogFallbackFetcher = {
                    com.rexmusic.app.data.spotify.DeezerArtistCatalogFallback(
                        topSongs = listOf(
                            OnlineCatalogTrack(
                                videoId = "sp:it_1499386250",
                                title = "Blinding Lights",
                                artist = "The Weeknd",
                                album = "After Hours",
                                durationMs = 200_040L,
                                albumBrowseId = "spotify:it_album:1499385848"
                            )
                        ),
                        albums = listOf(
                            OnlineCatalogCard(
                                itemType = com.rexmusic.app.domain.model.OnlineItemType.ALBUM,
                                title = "After Hours",
                                subtitle = "The Weeknd • 2020",
                                browseId = "spotify:it_album:1499385848"
                            )
                        ),
                        singles = listOf(
                            OnlineCatalogCard(
                                itemType = com.rexmusic.app.domain.model.OnlineItemType.ALBUM,
                                title = "Heartless",
                                subtitle = "The Weeknd • 2019",
                                browseId = "spotify:it_album:1488408555"
                            )
                        )
                    )
                }
                val wknd = wSource.fetchArtistDetail("spotify:artist:wknd1").getOrThrow()
                assertEquals("The Weeknd", wknd.name)
                assertEquals(1, wknd.topSongs.size)
                assertEquals("sp:it_1499386250", wknd.topSongs.first().videoId)
                assertEquals(1, wknd.albums.size)
                assertEquals("spotify:it_album:1499385848", wknd.albums.first().browseId)
                assertEquals(1, wknd.singles.size)
                assertEquals("14.9M fans", wknd.subscribersText)
                assertTrue(wknd.description.contains("Abel Tesfaye"))
                // Fallback tracks never send invalid spotify:track:it_* URIs to Spotify /v1/me/library
                val itTrack = wknd.topSongs.first().toPlayableStreamTrack()
                assertEquals(com.rexmusic.app.domain.model.TrackSource.SPOTIFY_STREAM, itTrack.sourceType)
                assertFalse(wSource.setTrackFavorite(itTrack, true).getOrThrow())
            } finally {
                weekndServer.shutdown()
            }
        } finally {
            db.close()
            server.shutdown()
            cacheDir.deleteRecursively()
        }
    }
}
