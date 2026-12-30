package com.rexmusic.app

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.downloader.DownloadRepository
import com.rexmusic.app.data.downloader.OnDeviceAudioAcquirer
import com.rexmusic.app.data.entity.DownloadJobEntity
import com.rexmusic.app.data.entity.SpotifyPlaylistEntity
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.lyrics.LyricsRepository
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.data.media.DeezerApiEngine
import com.rexmusic.app.data.media.DeezerArtistArtworkService
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.spotify.SpotifyPkceAuthManager
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import io.mockk.mockk
import com.rexmusic.app.data.storage.MediaStoreScanner
import com.rexmusic.app.data.storage.SafMusicScanner
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.DownloadJob
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.rexmusic.app.domain.model.DownloaderServerConfig
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.SpotifyTrackCandidate
import com.rexmusic.app.domain.model.Track
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 35])
class SpotifyAndDownloaderStateTest {

    private lateinit var context: Context
    private lateinit var db: RexMusicDatabase
    private lateinit var prefsRepo: UserPreferencesRepository
    private lateinit var json: Json
    private val trackedDownloadRepos = mutableListOf<DownloadRepository>()

    @Before
    @SuppressLint("RestrictedApi")
    fun setUp() {
        ArchTaskExecutor.getInstance().setDelegate(
            object : TaskExecutor() {
                override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
                override fun postToMainThread(runnable: Runnable) = runnable.run()
                override fun isMainThread(): Boolean = true
            }
        )
        trackedDownloadRepos.clear()
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        prefsRepo = UserPreferencesRepository(context)
        json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }
        setMockOnline(true)
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        trackedDownloadRepos.forEach { runCatching { it.closeForTest() } }
        trackedDownloadRepos.clear()
        runCatching { Thread.sleep(300L) }
        runCatching { db.close() }
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    private fun setMockOnline(online: Boolean) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        if (online) {
            val caps = ShadowNetworkCapabilities.newInstance()
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowCm.setNetworkCapabilities(cm.activeNetwork, caps)
        } else {
            val caps = ShadowNetworkCapabilities.newInstance()
            shadowCm.setNetworkCapabilities(cm.activeNetwork, caps)
        }
    }

    private fun writeValidWavFile(dest: File) {
        dest.parentFile?.mkdirs()
        // Minimal 44-byte RIFF/WAVE header + silence PCM frames
        val bytes = ByteArray(44 + 4096)
        "RIFF".toByteArray().copyInto(bytes, 0)
        "WAVEfmt ".toByteArray().copyInto(bytes, 8)
        bytes[16] = 16
        bytes[20] = 1
        bytes[22] = 2
        bytes[24] = 0x44; bytes[25] = 0xAC.toByte()
        "data".toByteArray().copyInto(bytes, 36)
        dest.writeBytes(bytes)
    }

    @Test
    fun spotifyTrackMatcherEvaluatesExactFuzzyAndMissingTracks() {
        val local = listOf(
            Track(id = 10L, contentUri = "u1", title = "Midnight City", artist = "M83", album = "Hurry Up", durationMs = 243_000L),
            Track(id = 11L, contentUri = "u2", title = "Instant Crush", artist = "Daft Punk", album = "RAM", durationMs = 337_000L)
        )

        val exact = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(
            SpotifyTrackCandidate(
                spotifyTrackId = "sp1",
                playlistSpotifyId = "pl1",
                positionInPlaylist = 0,
                title = "Midnight City (Remastered)",
                artist = "M83",
                album = "Hurry Up",
                durationMs = 243_500L
            ),
            local
        )
        assertEquals(MatchStatus.EXACT_LOCAL, exact.status)
        assertEquals(10L, exact.matchedTrack?.id)
        assertTrue(exact.confidence >= 0.88f)

        val missing = SpotifyTrackMatcher.evaluateAgainstLocalLibrary(
            SpotifyTrackCandidate(
                spotifyTrackId = "sp2",
                playlistSpotifyId = "pl1",
                positionInPlaylist = 1,
                title = "Completely Unrelated Track",
                artist = "Unknown Indie Band",
                album = "Album",
                durationMs = 195_000L
            ),
            local
        )
        assertEquals(MatchStatus.READY_TO_DOWNLOAD, missing.status)
        assertEquals(null, missing.matchedTrack)
    }

    private fun createTestSpotifyAuth(
        prefsRepo: UserPreferencesRepository,
        db: RexMusicDatabase,
        okHttp: OkHttpClient,
        json: Json
    ): SpotifyPkceAuthManager {
        val cipher = object : com.rexmusic.app.core.security.TokenCipher {
            override fun encrypt(plaintext: String): String = "enc:$plaintext"
            override fun decrypt(ciphertext: String): String? =
                if (ciphertext.startsWith("enc:")) ciphertext.removePrefix("enc:") else null
        }
        val tokenStore = com.rexmusic.app.core.security.SecureTokenStore(context, cipher)
        val lifecycle = com.rexmusic.app.data.spotify.SpotifySessionLifecycleManager(
            tokenStore, prefsRepo, db.spotifyImportDao(), db.spotifyAccountDao()
        )
        return SpotifyPkceAuthManager(context, prefsRepo, tokenStore, lifecycle, db.spotifyAccountDao(), okHttp, json)
    }

    @Test
    fun pkceVerifierAndChallengeAreValidUrlSafeBase64() {
        val verifier = SpotifyPkceAuthManager.generateCodeVerifier()
        val challenge = SpotifyPkceAuthManager.generateCodeChallenge(verifier)
        assertTrue(verifier.length >= 43)
        assertNotEquals(verifier, challenge)
        assertTrue(!challenge.contains('=') && !challenge.contains('+') && !challenge.contains('/'))
    }

    @Test
    fun onDeviceDownloadQueueRetriesTransientFailureAndImportsToLibrary() = runTest {
        prefsRepo.saveDownloaderConfig(
            DownloaderServerConfig(autoImportToLibrary = true, preferredFormat = "wav")
        )

        val okHttp = OkHttpClient()
        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )
        val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
        val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
        val spotifyRepo = SpotifyImportRepository(
            authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
        )

        var attempts = 0
        val fakeAcquirer = object : OnDeviceAudioAcquirer {
            override suspend fun acquireAudioFile(
                job: DownloadJob,
                workDir: File,
                onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
            ): File {
                attempts++
                if (attempts == 1) {
                    throw IOException("Simulated transient timeout")
                }
                onProgress(0.55f, DownloadJobStatus.DOWNLOADING, "Downloading on device (55%)")
                val out = File(workDir, "${job.artist} - ${job.title}.wav")
                writeValidWavFile(out)
                return out
            }

            override fun cancelAcquisition(jobId: String) {}
        }

        val dlRepo = DownloadRepository(
            context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, fakeAcquirer
        ).also { trackedDownloadRepos += it }

        val enqueued = dlRepo.enqueueTrackDownload("Resonance", "HOME", "Odyssey").getOrThrow()
        assertEquals(DownloadJobStatus.QUEUED, enqueued.status)

        dlRepo.processPendingQueue()
        val jobs = dlRepo.jobs.first()
        assertEquals(1, jobs.size)
        assertEquals(DownloadJobStatus.COMPLETED, jobs[0].status)
        assertEquals(1f, jobs[0].progress, 0.01f)
        assertNotNull(jobs[0].importedTrackId)
        assertEquals(2, attempts)

        val tracks = db.trackDao().observeAllTracks().first()
        assertEquals(1, tracks.size)
    }

    @Test
    fun singleTrackAndAlbumSpotifyEmbedResolutionDeduplicatesWithoutDeveloperKey() = runTest {
        db.trackDao().upsertTrack(
            TrackEntity(
                contentUri = "content://media/external/audio/media/999",
                title = "Dracula",
                artist = "Tame Impala",
                album = "Deadbeat",
                durationMs = 205_000L
            )
        )

        val fakeAlbumHtml = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{"type":"album","name":"Deadbeat","coverArt":{"sources":[{"url":"https://i.scdn.co/image/deadbeat"}]},"trackList":[{"uri":"spotify:track:4whkhyXTrTgHKZzkUvdwoq","title":"My Old Ways","subtitle":"Tame Impala","duration":298783},{"uri":"spotify:track:4whkhyXTrTgHKZzkUvdwoq","title":"My Old Ways","subtitle":"Tame Impala","duration":298783},{"uri":"spotify:track:5WulDracula12345678","title":"Dracula","subtitle":"Tame Impala","duration":205000}]}}}}}}
            </script>
            </body></html>
        """.trimIndent()

        val fakeTrackHtml = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "state": {
                    "data": {
                      "entity": {
                        "type": "track",
                        "name": "Flashing Lights",
                        "title": "Flashing Lights",
                        "id": "5TRPicyLGbAF2LGBFbHGvO",
                        "uri": "spotify:track:5TRPicyLGbAF2LGBFbHGvO",
                        "duration": 237506,
                        "artists": [
                          {"name": "Kanye West"},
                          {"name": "Dwele"}
                        ],
                        "visualIdentity": {
                          "image": [
                            {"url": "https://i.scdn.co/image/flashing"}
                          ]
                        }
                      }
                    }
                  }
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val html = when {
                    req.url.encodedPath.contains("5TRPicyLGbAF2LGBFbHGvO") -> fakeTrackHtml
                    else -> fakeAlbumHtml
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(html.toResponseBody("text/html".toMediaType()))
                    .build()
            }
            .build()

        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )
        val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
        val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
        val spotifyRepo = SpotifyImportRepository(
            authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
        )

        val allowDownloadGate = CompletableDeferred<Unit>()
        val fakeAcquirer = object : OnDeviceAudioAcquirer {
            override suspend fun acquireAudioFile(
                job: DownloadJob,
                workDir: File,
                onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
            ): File {
                allowDownloadGate.await()
                val out = File(workDir, "${job.title}.wav")
                writeValidWavFile(out)
                return out
            }

            override fun cancelAcquisition(jobId: String) {}
        }

        val dlRepo = DownloadRepository(
            context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, fakeAcquirer
        ).also { trackedDownloadRepos += it }

        // Pause offline to verify queueing & duplicate pruning cleanly
        setMockOnline(false)
        val offlineFail = dlRepo.enqueueSpotifyShareLink("https://open.spotify.com/album/5WulAOx9ilWy1h8UGZ1gkI")
        assertTrue(offlineFail.isFailure)

        setMockOnline(true)
        val singleTrackReport = dlRepo.enqueueSpotifyShareLink(
            "https://open.spotify.com/track/5TRPicyLGbAF2LGBFbHGvO?si=c2b9062e55d247fe"
        ).getOrThrow()
        assertEquals(1, singleTrackReport.queuedCount)

        val albumReport = dlRepo.enqueueSpotifyShareLink(
            "https://open.spotify.com/album/5WulAOx9ilWy1h8UGZ1gkI"
        ).getOrThrow()
        assertEquals("Deadbeat", albumReport.collectionTitle)
        assertEquals(1, albumReport.queuedCount)
        assertEquals(1, albumReport.skippedDuplicateCount)
        assertEquals(1, albumReport.alreadyInLibraryCount)

        // Second submission of the same track must be skipped cleanly as duplicate
        val repeatReport = dlRepo.enqueueSpotifyShareLink(
            "https://open.spotify.com/track/5TRPicyLGbAF2LGBFbHGvO"
        ).getOrThrow()
        assertEquals(0, repeatReport.queuedCount)
        assertEquals(1, repeatReport.skippedDuplicateCount)

        val queuedJobs = dlRepo.jobs.first()
        val flashingJob = queuedJobs.firstOrNull { it.title == "Flashing Lights" }
        assertNotNull(flashingJob)
        assertEquals("Kanye West, Dwele", flashingJob?.artist)

        allowDownloadGate.complete(Unit)
        dlRepo.processPendingQueue()
        val finalJobs = dlRepo.jobs.first()
        assertTrue(finalJobs.all { it.status == DownloadJobStatus.COMPLETED })

        // Verify imported library track preserves authoritative Spotify metadata & protected folderUri
        val allTracks = db.trackDao().observeAllTracks().first()
        val importedFlashing = allTracks.firstOrNull { it.title == "Flashing Lights" }
        assertNotNull(importedFlashing)
        assertEquals("Kanye West, Dwele", importedFlashing?.artist)
        assertEquals(LibraryRepository.REX_DOWNLOADS_FOLDER_URI, importedFlashing?.folderUri)

        // Verify deleting MediaStore-only entries never removes acquired RexMusic downloads
        db.trackDao().deleteMediaStoreOnlyTracks()
        val retainedTracks = db.trackDao().observeAllTracks().first()
        assertNotNull(retainedTracks.firstOrNull { it.title == "Flashing Lights" })
    }

    @Test
    fun spotifyPlaylistShareLinkAutoCreatesPlaylistWithTopTrackArtworkFallbackAndOrdering() = runTest {
        prefsRepo.saveDownloaderConfig(
            DownloaderServerConfig(autoImportToLibrary = true, preferredFormat = "mp3")
        )
        setMockOnline(true)

        val localTrack = com.rexmusic.app.data.entity.TrackEntity(
            contentUri = "content://local/existing_1",
            title = "Nightcall",
            artist = "Kavinsky",
            album = "OutRun",
            durationMs = 258_000L,
            artworkUri = "file:///topmost_song_art.jpg",
            folderUri = LibraryRepository.REX_DOWNLOADS_FOLDER_URI,
            folderName = "RexMusic Downloads",
            contentHash = "hash_kavinsky"
        )
        db.trackDao().insertTracks(listOf(localTrack))

        // Public Spotify playlist embed with intentionally blank playlist cover to verify topmost track cover fallback
        val fakePlaylistHtml = """
            <html><body>
            <script id="__NEXT_DATA__" type="application/json">
            {
              "props": {
                "pageProps": {
                  "state": {
                    "data": {
                      "entity": {
                        "type": "playlist",
                        "name": "GTA Vice City Radio",
                        "trackList": [
                          {
                            "title": "Nightcall",
                            "subtitle": "Kavinsky",
                            "duration": 258000,
                            "uri": "spotify:track:sp_kavinsky_1"
                          },
                          {
                            "title": "Out of Touch",
                            "subtitle": "Daryl Hall & John Oates",
                            "duration": 248000,
                            "uri": "spotify:track:sp_hall_oates_2"
                          }
                        ]
                      }
                    }
                  }
                }
              }
            }
            </script>
            </body></html>
        """.trimIndent()

        val okHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(fakePlaylistHtml.toResponseBody("text/html".toMediaType()))
                    .build()
            }
            .build()

        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )
        val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
        val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
        val spotifyRepo = SpotifyImportRepository(
            authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
        )
        val fakeAcquirer = object : OnDeviceAudioAcquirer {
            override suspend fun acquireAudioFile(
                job: DownloadJob,
                workDir: File,
                onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
            ): File {
                val out = File(workDir, "${job.title}.mp3")
                writeValidWavFile(out)
                return out
            }

            override fun cancelAcquisition(jobId: String) {}
        }
        val dlRepo = DownloadRepository(
            context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, fakeAcquirer
        ).also { trackedDownloadRepos += it }

        val report = dlRepo.enqueueSpotifyShareLink("https://open.spotify.com/playlist/7testViceCity99").getOrThrow()
        assertEquals("GTA Vice City Radio", report.collectionTitle)
        assertEquals(1, report.alreadyInLibraryCount)
        assertEquals(1, report.queuedCount)

        dlRepo.processPendingQueue()

        val playlists = libRepo.playlists.first()
        val synced = playlists.firstOrNull { it.name == "GTA Vice City Radio" }
        assertNotNull(synced)
        assertEquals(2, synced?.trackCount)
        // Topmost song's artwork is automatically used when playlist cover was absent
        assertEquals("file:///topmost_song_art.jpg", synced?.artworkUri)

        val plTracks = libRepo.observeTracksForPlaylist(synced!!.id).first()
        assertEquals(listOf("Nightcall", "Out of Touch"), plTracks.map { it.title })
    }

    @Test
    fun likedSongsDownloadAsFavoritesWithoutPlaylistWhileNamedPlaylistsCopyToLibrary() = runTest {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setActiveNetworkInfo(cm.activeNetworkInfo)
        val nc = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(nc).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, nc)

        val okHttp = OkHttpClient()
        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )
        val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
        val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
        val spotifyRepo = SpotifyImportRepository(
            authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
        )
        val fakeAcquirer = object : OnDeviceAudioAcquirer {
            override suspend fun acquireAudioFile(
                job: DownloadJob,
                workDir: File,
                onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
            ): File {
                val out = File(workDir, "${job.title}.mp3")
                writeValidWavFile(out)
                return out
            }

            override fun cancelAcquisition(jobId: String) {}
        }
        val dlRepo = DownloadRepository(
            context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, fakeAcquirer
        ).also { trackedDownloadRepos += it }

        db.spotifyImportDao().upsertPlaylists(
            listOf(
                SpotifyPlaylistEntity(
                    spotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    name = "Liked Songs (Spotify)",
                    description = "Saved tracks",
                    totalTracks = 1,
                    selectedForImport = true
                ),
                SpotifyPlaylistEntity(
                    spotifyId = "pl_night_drive",
                    name = "Late Night Drive",
                    description = "Dedicated playlist",
                    totalTracks = 1,
                    selectedForImport = true
                )
            )
        )
        db.spotifyImportDao().upsertCandidates(
            listOf(
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "sp_liked_1",
                    playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    positionInPlaylist = 0,
                    title = "Starboy",
                    artist = "The Weeknd",
                    album = "Starboy",
                    albumArtist = "The Weeknd",
                    durationMs = 230_000L,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD.name,
                    approvedForDownload = true
                ),
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "sp_drive_1",
                    playlistSpotifyId = "pl_night_drive",
                    positionInPlaylist = 0,
                    title = "Blinding Lights",
                    artist = "The Weeknd",
                    album = "After Hours",
                    albumArtist = "The Weeknd",
                    durationMs = 200_000L,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD.name,
                    approvedForDownload = true
                )
            )
        )

        val candidates = spotifyRepo.allCandidates.first()
        val report = dlRepo.enqueueApprovedSpotifyCandidatesReport(candidates)
        assertEquals(2, report.queuedCount)

        dlRepo.processPendingQueue()

        val tracks = libRepo.allTracks.first()
        val starboy = tracks.firstOrNull { it.title == "Starboy" }
        val blinding = tracks.firstOrNull { it.title == "Blinding Lights" }
        assertNotNull(starboy)
        assertNotNull(blinding)
        assertTrue(starboy!!.isFavorite)

        val playlists = libRepo.playlists.first()
        assertNull(playlists.firstOrNull { it.spotifyPlaylistId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID })
        val mirrored = playlists.firstOrNull { it.spotifyPlaylistId == "pl_night_drive" }
        assertNotNull(mirrored)
        assertEquals("Late Night Drive", mirrored?.name)

        val mirroredTracks = libRepo.observeTracksForPlaylist(mirrored!!.id).first()
        assertEquals(listOf("Blinding Lights"), mirroredTracks.map { it.title })
    }

    @Test
    fun pauseAllActivePausesAllJobsAtomicallyAndDeleteEntireQueueClearsAll() = runTest {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setActiveNetworkInfo(cm.activeNetworkInfo)
        val nc = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(nc).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, nc)

        val okHttp = OkHttpClient()
        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )
        val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
        val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
        val spotifyRepo = SpotifyImportRepository(
            authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
        )
        val neverFinishAcquirer = object : OnDeviceAudioAcquirer {
            override suspend fun acquireAudioFile(
                job: DownloadJob,
                workDir: File,
                onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
            ): File = throw IOException("Cancelled")

            override fun cancelAcquisition(jobId: String) {}
        }
        val dlRepo = DownloadRepository(
            context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, neverFinishAcquirer
        ).also { trackedDownloadRepos += it }
        dlRepo.initialRecoveryJob.join()

        db.downloadJobDao().upsertJobs(
            listOf(
                DownloadJobEntity(
                    id = "j1",
                    title = "Track One",
                    artist = "Artist A",
                    query = "Artist A - Track One",
                    status = DownloadJobStatus.QUEUED.name
                ),
                DownloadJobEntity(
                    id = "j2",
                    title = "Track Two",
                    artist = "Artist B",
                    query = "Artist B - Track Two",
                    status = DownloadJobStatus.DOWNLOADING.name
                ),
                DownloadJobEntity(
                    id = "j3",
                    title = "Track Three",
                    artist = "Artist C",
                    query = "Artist C - Track Three",
                    status = DownloadJobStatus.COMPLETED.name
                ),
                DownloadJobEntity(
                    id = "j4",
                    title = "Track Four",
                    artist = "Artist D",
                    query = "Artist D - Track Four",
                    status = DownloadJobStatus.FAILED.name
                )
            )
        )

        val pausedCount = dlRepo.pauseAllActive()
        assertEquals(2, pausedCount)
        val afterPause = db.downloadJobDao().getAllJobsSnapshot()
        assertEquals(DownloadJobStatus.PAUSED.name, afterPause.first { it.id == "j1" }.status)
        assertEquals(DownloadJobStatus.PAUSED.name, afterPause.first { it.id == "j2" }.status)
        assertEquals(DownloadJobStatus.COMPLETED.name, afterPause.first { it.id == "j3" }.status)

        val deletedCount = dlRepo.deleteEntireQueue()
        assertEquals(4, deletedCount)
        assertTrue(db.downloadJobDao().getAllJobsSnapshot().isEmpty())
    }

    @Test
    fun lowQualityPreferenceForcesCompactMp3AndPersistsQualityOnJob() = runTest {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setActiveNetworkInfo(cm.activeNetworkInfo)
        val nc = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(nc).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, nc)

        val okHttp = OkHttpClient()
        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )
        val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
        val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
        val spotifyRepo = SpotifyImportRepository(
            authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
        )
        val fakeAcquirer = object : OnDeviceAudioAcquirer {
            override suspend fun acquireAudioFile(
                job: DownloadJob,
                workDir: File,
                onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
            ): File {
                val out = File(workDir, "${job.title}.${job.format}")
                writeValidWavFile(out)
                return out
            }

            override fun cancelAcquisition(jobId: String) {}
        }
        val dlRepo = DownloadRepository(
            context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, fakeAcquirer
        ).also { trackedDownloadRepos += it }

        prefsRepo.saveDownloaderConfig(
            DownloaderServerConfig(
                preferredFormat = "flac",
                preferredQuality = DownloadAudioQuality.LOW
            )
        )
        val lowJob = dlRepo.enqueueTrackDownload(
            title = "Compact Song",
            artist = "Test Artist"
        ).getOrThrow()
        assertEquals(DownloadAudioQuality.LOW, lowJob.quality)
        assertEquals("mp3", lowJob.format)

        prefsRepo.saveDownloaderConfig(
            DownloaderServerConfig(
                preferredFormat = "flac",
                preferredQuality = DownloadAudioQuality.HIGH
            )
        )
        val highJob = dlRepo.enqueueTrackDownload(
            title = "Audiophile Song",
            artist = "Test Artist"
        ).getOrThrow()
        assertEquals(DownloadAudioQuality.HIGH, highJob.quality)
        assertEquals("flac", highJob.format)
    }

    @Test
    fun atomicQualityAndFormatUpdateSwitchesFlacToLowMp3WithoutRace() = runTest {
        prefsRepo.saveDownloaderConfig(
            DownloaderServerConfig(
                preferredFormat = "flac",
                preferredQuality = DownloadAudioQuality.HIGH
            )
        )
        val afterLow = prefsRepo.updateDownloaderConfig { cur ->
            cur.copy(
                preferredQuality = DownloadAudioQuality.LOW,
                preferredFormat = if (cur.preferredFormat == "flac") "mp3" else cur.preferredFormat
            )
        }
        assertEquals(DownloadAudioQuality.LOW, afterLow.preferredQuality)
        assertEquals("mp3", afterLow.preferredFormat)

        val persisted = prefsRepo.preferences.first().downloaderConfig
        assertEquals(DownloadAudioQuality.LOW, persisted.preferredQuality)
        assertEquals("mp3", persisted.preferredFormat)

        // Switching format back to FLAC upgrades quality back to HIGH atomically
        val afterFlac = prefsRepo.updateDownloaderConfig { cur ->
            cur.copy(preferredFormat = "flac", preferredQuality = DownloadAudioQuality.HIGH)
        }
        assertEquals(DownloadAudioQuality.HIGH, afterFlac.preferredQuality)
        assertEquals("flac", afterFlac.preferredFormat)
    }

    @Test
    fun deezerFuzzySearchCleansNoiseRanksTyposRecoversRateLimitsAndCaches() = runTest {
        val mockServer = MockWebServer()
        mockServer.start()
        try {
            // 1st response: Deezer JSON error code 4 Quota limit exceeded
            mockServer.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}"""
                )
            )
            // 2nd response: HTTP 429 rate limit
            mockServer.enqueue(MockResponse().setResponseCode(429).setBody("Too Many Requests"))
            // 3rd response: Valid track matches with decoy above exact title match
            mockServer.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "data": [
                        {
                          "id": 2001,
                          "title": "Blinding Sunlights Remix",
                          "title_short": "Blinding Sunlights",
                          "duration": 210,
                          "rank": 900000,
                          "artist": { "id": 11, "name": "Other Artist" },
                          "album": { "id": 21, "title": "Random Album", "cover_big": "https://cdn/decoy.jpg" }
                        },
                        {
                          "id": 2002,
                          "title": "Blinding Lights",
                          "title_short": "Blinding Lights",
                          "duration": 200,
                          "rank": 850000,
                          "artist": { "id": 12, "name": "The Weeknd" },
                          "album": { "id": 22, "title": "After Hours", "cover_big": "https://cdn/after_hours.jpg" }
                        }
                      ],
                      "total": 2
                    }
                    """.trimIndent()
                )
            )

            assertEquals(
                "Blinding Lights",
                DeezerApiEngine.cleanNoiseFromTrackQuery("Blinding Lights (Official Audio) [Lyrics]")
            )

            val engine = DeezerApiEngine.forTest(
                okHttpClient = OkHttpClient(),
                json = json,
                baseUrl = mockServer.url("/").toString().trimEnd('/'),
                minSpacingMs = 5L,
                retryBaseBackoffMs = 20L
            )

            // Search with heavy spelling typo and NO artist/album provided
            val firstRes = engine.searchTracksFuzzy(
                rawTitle = "blndng lghts (Official Video)",
                rawArtist = "",
                rawAlbum = ""
            )
            assertNull(firstRes.errorMessage)
            assertEquals(2, firstRes.hits.size)
            assertEquals("Blinding Lights", firstRes.hits.first().title)
            assertEquals("The Weeknd", firstRes.hits.first().artist)
            assertEquals(3, mockServer.requestCount)

            // Second identical query hits 10-min LRU cache without sending a 4th HTTP request
            val cachedRes = engine.searchTracksFuzzy(
                rawTitle = "blndng lghts (Official Video)",
                rawArtist = "",
                rawAlbum = ""
            )
            assertTrue(cachedRes.fromCache)
            assertEquals(3, mockServer.requestCount)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun deezerArtistOnlySearchAndBatchHitEnqueueDeduplicateAndPreserveMetadata() = runTest {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setActiveNetworkInfo(cm.activeNetworkInfo)
        val nc = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(nc).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, nc)

        val mockServer = MockWebServer()
        mockServer.start()
        try {
            mockServer.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "data": [
                        {
                          "id": 3001,
                          "title": "Blinding Lights",
                          "title_short": "Blinding Lights",
                          "duration": 200,
                          "rank": 990000,
                          "track_position": 9,
                          "disk_number": 1,
                          "artist": { "id": 12, "name": "The Weeknd" },
                          "album": {
                            "id": 22,
                            "title": "After Hours",
                            "cover_big": "https://cdn/after_big.jpg",
                            "cover_xl": "https://cdn/after_xl.jpg"
                          }
                        },
                        {
                          "id": 3002,
                          "title": "Save Your Tears",
                          "title_short": "Save Your Tears",
                          "duration": 215,
                          "rank": 950000,
                          "track_position": 11,
                          "disk_number": 1,
                          "artist": { "id": 12, "name": "The Weeknd" },
                          "album": {
                            "id": 22,
                            "title": "After Hours",
                            "cover_xl": "https://cdn/after_xl.jpg"
                          }
                        },
                        {
                          "id": 3003,
                          "title": "Starboy",
                          "title_short": "Starboy",
                          "duration": 230,
                          "rank": 940000,
                          "track_position": 1,
                          "disk_number": 1,
                          "artist": { "id": 12, "name": "The Weeknd feat. Daft Punk" },
                          "album": {
                            "id": 23,
                            "title": "Starboy",
                            "cover_xl": "https://cdn/starboy_xl.jpg"
                          }
                        }
                      ],
                      "total": 3
                    }
                    """.trimIndent()
                )
            )

            val engine = DeezerApiEngine.forTest(
                okHttpClient = OkHttpClient(),
                json = json,
                baseUrl = mockServer.url("/").toString().trimEnd('/'),
                minSpacingMs = 5L,
                retryBaseBackoffMs = 20L
            )

            // Empty query short-circuits locally without hitting network
            val blankRes = engine.searchTracksFuzzy("", "", "")
            assertTrue(blankRes.hits.isEmpty())
            assertEquals(0, mockServer.requestCount)

            // Artist-only query fetches structured hits with track_position + high-res artwork
            val artistRes = engine.searchTracksFuzzy(rawTitle = "", rawArtist = "The Weeknd", rawAlbum = "", limit = 10)
            assertNull(artistRes.errorMessage)
            assertEquals(3, artistRes.hits.size)
            assertEquals(9, artistRes.hits[0].trackNumber)
            assertEquals("https://cdn/after_xl.jpg", artistRes.hits[0].artworkUrl)
            assertEquals(1, mockServer.requestCount)

            // Seed one track into local library so batch enqueue detects library duplicate cleanly
            db.trackDao().upsertTrack(
                TrackEntity(
                    contentUri = "file:///music/blinding_lights.flac",
                    title = "Blinding Lights",
                    artist = "The Weeknd",
                    album = "After Hours",
                    durationMs = 200_000L
                )
            )

            val okHttp = OkHttpClient()
            val metadataExtractor = AudioMetadataExtractor(context)
            val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
            val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
            val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
            val libRepo = LibraryRepository(
                context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
                db.artistArtworkDao(), deezerService,
                safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
            )
            val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
            val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
            val spotifyRepo = SpotifyImportRepository(
                authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
            )
            val fakeAcquirer = object : OnDeviceAudioAcquirer {
                override suspend fun acquireAudioFile(
                    job: DownloadJob,
                    workDir: File,
                    onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
                ): File {
                    val out = File(workDir, "${job.title}.${job.format}")
                    writeValidWavFile(out)
                    return out
                }

                override fun cancelAcquisition(jobId: String) {}
            }
            val dlRepo = DownloadRepository(
                context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, fakeAcquirer
            ).also { trackedDownloadRepos += it }

            val report = dlRepo.enqueueDeezerSearchHitsReport(artistRes.hits)
            assertEquals(1, report.alreadyInLibraryCount)
            assertEquals(2, report.queuedCount + report.pausedCount)
            assertEquals(0, report.skippedDuplicateCount)

            val jobs = db.downloadJobDao().getAllJobsSnapshot()
            assertEquals(2, jobs.size)
            val tearsJob = jobs.first { it.title == "Save Your Tears" }
            assertEquals("The Weeknd", tearsJob.artist)
            assertEquals("After Hours", tearsJob.album)
            assertEquals(11, tearsJob.trackNumber)
            assertEquals("https://cdn/after_xl.jpg", tearsJob.artworkUrl)

            // Re-submitting identical hits deduplicates cleanly against active queue + library
            val secondReport = dlRepo.enqueueDeezerSearchHitsReport(artistRes.hits)
            assertEquals(0, secondReport.queuedCount + secondReport.pausedCount)
            assertEquals(1, secondReport.alreadyInLibraryCount)
            assertEquals(2, secondReport.skippedDuplicateCount)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun spotifySyncDefaultsUncheckedSupportsAtomicBatchSelectDeselectAndPlaylistQueuing() = runTest {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        Shadows.shadowOf(cm).setActiveNetworkInfo(cm.activeNetworkInfo)
        val nc = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(nc).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, nc)

        val okHttp = OkHttpClient()
        val metadataExtractor = AudioMetadataExtractor(context)
        val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
        val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
        val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
        val libRepo = LibraryRepository(
            context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
            db.artistArtworkDao(), deezerService,
            safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
        )
        val lyricsRepo = LyricsRepository(context, db.lyricsDao(), metadataExtractor, okHttp, json)
        val authMgr = createTestSpotifyAuth(prefsRepo, db, okHttp, json)
        val spotifyRepo = SpotifyImportRepository(
            authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
        )
        val fakeAcquirer = object : OnDeviceAudioAcquirer {
            override suspend fun acquireAudioFile(
                job: DownloadJob,
                workDir: File,
                onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
            ): File {
                val out = File(workDir, "${job.title}.${job.format}")
                writeValidWavFile(out)
                return out
            }

            override fun cancelAcquisition(jobId: String) {}
        }
        val dlRepo = DownloadRepository(
            context, db.downloadJobDao(), db.spotifyImportDao(), db.youtubeImportDao(), libRepo, spotifyRepo, mockk<YouTubeMusicRepository>(relaxed = true), lyricsRepo, prefsRepo, fakeAcquirer
        ).also { trackedDownloadRepos += it }

        // Default model constructors must never pre-check playlists or tracks
        assertFalse(SpotifyTrackCandidate(spotifyTrackId = "x", playlistSpotifyId = "p", positionInPlaylist = 0, title = "T", artist = "A", album = "Al", durationMs = 1000L).approvedForDownload)
        assertFalse(SpotifyPlaylistEntity(spotifyId = "p", name = "P").selectedForImport)

        // Commit atomic snapshot representing full library sync (0 pre-checks)
        db.spotifyImportDao().replaceSyncedLibrarySnapshot(
            playlists = listOf(
                SpotifyPlaylistEntity(spotifyId = "pl_a", name = "Synthwave Mix", totalTracks = 2, selectedForImport = false),
                SpotifyPlaylistEntity(spotifyId = "pl_b", name = "Late Night Chill", totalTracks = 1, selectedForImport = false)
            ),
            candidates = listOf(
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "t_1", playlistSpotifyId = "pl_a", positionInPlaylist = 0,
                    title = "Nightcall", artist = "Kavinsky", album = "OutRun", durationMs = 258_000L,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD.name, approvedForDownload = false
                ),
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "t_2", playlistSpotifyId = "pl_a", positionInPlaylist = 1,
                    title = "Resonance", artist = "HOME", album = "Odyssey", durationMs = 212_000L,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD.name, approvedForDownload = false
                ),
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "t_3", playlistSpotifyId = "pl_b", positionInPlaylist = 0,
                    title = "After Dark", artist = "Mr.Kitty", album = "Time", durationMs = 257_000L,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD.name, approvedForDownload = false
                )
            )
        )

        assertTrue(spotifyRepo.playlists.first().none { it.selectedForImport })
        assertTrue(spotifyRepo.allCandidates.first().none { it.approvedForDownload })

        // Atomic Select All & Deselect All for playlists
        spotifyRepo.setAllPlaylistsSelected(true)
        assertEquals(2, spotifyRepo.playlists.first().count { it.selectedForImport })
        spotifyRepo.setAllPlaylistsSelected(false)
        assertEquals(0, spotifyRepo.playlists.first().count { it.selectedForImport })

        // Atomic Select All & Deselect All for songs within scoped playlist
        spotifyRepo.setUnmatchedCandidatesApprovedForPlaylists(listOf("pl_a"), true)
        assertEquals(2, spotifyRepo.allCandidates.first().count { it.approvedForDownload })
        spotifyRepo.setAllUnmatchedCandidatesApproved(false)
        assertEquals(0, spotifyRepo.allCandidates.first().count { it.approvedForDownload })

        // Check one playlist and enqueue via Add Selected Playlists to Queue
        val report = dlRepo.enqueueSelectedPlaylistsReport(setOf("pl_a")).getOrThrow()
        assertEquals(2, report.queuedCount + report.pausedCount)
        assertEquals(2, db.downloadJobDao().getAllJobsSnapshot().size)
    }

    @Test
    fun syncPersistsPlaylistHeadersAndHealthyPlaylistsOnPartialFailureAndDisconnectClearsLastSync() = runTest {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                val path = request.requestUrl?.encodedPath.orEmpty()
                return when {
                    path == "/v1/me" -> okhttp3.mockwebserver.MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"id":"sp_user_sync","display_name":"Alex","product":"open"}""")
                    path == "/v1/me/tracks" -> okhttp3.mockwebserver.MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"items":[],"total":0,"limit":50,"offset":0,"next":null}""")
                    path == "/v1/me/playlists" -> okhttp3.mockwebserver.MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{
                                "items":[
                                    {"id":"pl_ok","name":"Healthy Mix","collaborative":false,"public":false,"snapshot_id":"snap_1","owner":{"id":"sp_user_sync","display_name":"Alex"},"items":{"total":1}},
                                    {"id":"pl_err","name":"Broken Mix","collaborative":false,"public":false,"snapshot_id":"snap_2","owner":{"id":"sp_user_sync","display_name":"Alex"},"items":{"total":5}}
                                ],
                                "total":2,"limit":50,"offset":0,"next":null
                            }"""
                        )
                    path == "/v1/playlists/pl_ok/items" -> okhttp3.mockwebserver.MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{
                                "items":[{"item":{"id":"trk_1","name":"Starboy","duration_ms":230000,"artists":[{"name":"The Weeknd"}],"album":{"name":"Starboy","images":[]}}}],
                                "total":1,"limit":50,"offset":0,"next":null
                            }"""
                        )
                    path == "/v1/playlists/pl_err/items" || path == "/v1/playlists/pl_err/tracks" ->
                        okhttp3.mockwebserver.MockResponse().setResponseCode(500).setBody("""{"error":{"status":500,"message":"boom"}}""")
                    else -> okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val okHttp = OkHttpClient()
            val cipher = object : com.rexmusic.app.core.security.TokenCipher {
                override fun encrypt(plaintext: String): String = "enc:$plaintext"
                override fun decrypt(ciphertext: String): String? =
                    if (ciphertext.startsWith("enc:")) ciphertext.removePrefix("enc:") else null
            }
            val tokenStore = com.rexmusic.app.core.security.SecureTokenStore(context, cipher)
            val lifecycle = com.rexmusic.app.data.spotify.SpotifySessionLifecycleManager(
                tokenStore, prefsRepo, db.spotifyImportDao(), db.spotifyAccountDao()
            ).also { it.attachSyncDao(db.spotifySyncDao()) }
            val authMgr = SpotifyPkceAuthManager(context, prefsRepo, tokenStore, lifecycle, db.spotifyAccountDao(), okHttp, json)
            authMgr.apiBaseUrlOverride = server.url("/").toString()

            // Simulate OAuth callback where /v1/me transiently failed (blank accountId)
            val futureMs = System.currentTimeMillis() + 3_600_000L
            tokenStore.writeSpotifyCredentials(
                com.rexmusic.app.core.security.StoredSpotifyCredentials(
                    accessToken = "tok_test_123",
                    refreshToken = "ref_test_123",
                    tokenIssuedAtMs = System.currentTimeMillis(),
                    expiresAtMs = futureMs,
                    accountId = "",
                    displayName = "Spotify Listener"
                )
            )

            val metadataExtractor = AudioMetadataExtractor(context)
            val safScanner = SafMusicScanner(context, db.trackDao(), db.musicFolderDao(), metadataExtractor)
            val mediaStoreScanner = MediaStoreScanner(context, db.trackDao())
            val deezerService = DeezerArtistArtworkService(context, db.artistArtworkDao(), okHttp, json)
            val libRepo = LibraryRepository(
                context, db.trackDao(), db.musicFolderDao(), db.playlistDao(),
                db.artistArtworkDao(), deezerService, safScanner, mediaStoreScanner, metadataExtractor, prefsRepo
            )
            val spotifyRepo = SpotifyImportRepository(
                authMgr, db.spotifyImportDao(), db.playlistDao(), libRepo, prefsRepo, okHttp, json
            )

            val res = spotifyRepo.syncLibraryMetadata(includeLikedSongs = true)
            assertTrue("Sync should succeed partially even if one playlist hits 500", res.isSuccess)
            assertEquals(1, res.getOrNull())
            assertEquals("sp_user_sync", authMgr.activeAccountId())

            val playlists = spotifyRepo.playlists.first()
            assertTrue(playlists.any { it.spotifyId == "pl_ok" })
            assertTrue(playlists.any { it.spotifyId == "pl_err" })
            val okPlEntity = db.spotifyImportDao().getPlaylist("pl_ok")!!
            assertEquals("sp_user_sync", okPlEntity.accountId)
            assertEquals("snap_1", okPlEntity.snapshotId)
            assertTrue(okPlEntity.isOwnedByUser)
            assertTrue(okPlEntity.isEditable)

            val okTracks = db.spotifyImportDao().getCandidatesForPlaylistSnapshot("pl_ok")
            assertEquals(1, okTracks.size)
            assertEquals("Starboy", okTracks[0].title)
            assertFalse(spotifyRepo.importProgress.value.isImporting)
            assertTrue(prefsRepo.preferences.first().spotifySession.lastSyncedAtMs > 0L)

            // Disconnect wipes lastSyncedAtMs & orphaned data cleanly
            authMgr.disconnect()
            assertEquals(0L, prefsRepo.preferences.first().spotifySession.lastSyncedAtMs)
            assertTrue(spotifyRepo.playlists.first().isEmpty())
        } finally {
            server.shutdown()
        }
    }
}
