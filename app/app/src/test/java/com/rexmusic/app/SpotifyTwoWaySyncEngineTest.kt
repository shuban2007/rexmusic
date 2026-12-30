package com.rexmusic.app

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.di.AppModule
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.entity.SpotifyPlaylistEntity
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import com.rexmusic.app.data.spotify.FollowedArtistEntity
import com.rexmusic.app.data.spotify.MutationDrainOutcome
import com.rexmusic.app.data.spotify.SpotifyMutationEntityType
import com.rexmusic.app.data.spotify.SpotifyMutationStatus
import com.rexmusic.app.data.spotify.SpotifyPkceAuthManager
import com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor
import com.rexmusic.app.data.spotify.SpotifySource
import com.rexmusic.app.data.spotify.SpotifySyncRepository
import com.rexmusic.app.data.spotify.SpotifySyncState
import com.rexmusic.app.data.spotify.SpotifyWebApiService
import com.rexmusic.app.data.spotify.TrackLikeEntity
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = RexMusicRobolectricTestApp::class)
class SpotifyTwoWaySyncEngineTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

    @Test
    fun oauthScopeVerificationDetectsMissingTwoWaySyncScopes() {
        val full = SpotifyPkceAuthManager.SPOTIFY_SCOPES
        assertTrue(SpotifyPkceAuthManager.hasAllTwoWaySyncScopes(full))
        assertTrue(full.contains("playlist-modify-public"))
        assertTrue(full.contains("playlist-modify-private"))
        assertTrue(full.contains("user-read-currently-playing"))

        val legacyReadOnly = "user-read-private user-library-read playlist-read-private"
        assertFalse(SpotifyPkceAuthManager.hasAllTwoWaySyncScopes(legacyReadOnly))
        assertFalse(SpotifyPkceAuthManager.hasAllTwoWaySyncScopes(""))
    }

    @Test
    fun guardrailsFilterLocalUrisAndUnplayablePersonalizedMixesAndThrottle() {
        val filtered = SpotifySyncRepository.filterRemoteTrackUris(
            listOf(
                "spotify:local:Artist:Album:Song:200",
                "spotify:track:dz_12345",
                "spotify:track:it_67890",
                "abc123",
                "spotify:track:abc123",
                "spotify:track:xyz789"
            )
        )
        assertEquals(listOf("spotify:track:abc123", "spotify:track:xyz789"), filtered)

        assertTrue(SpotifySource.isUnplayablePersonalizedMixId("37i9dQZF1EIX0M32sD6W8R"))
        assertTrue(SpotifySource.isUnplayablePersonalizedMixId("spotify:playlist:37i9dQZF1E37abc"))
        assertFalse(SpotifySource.isUnplayablePersonalizedMixId("37i9dQZF1DXcBWIGoYBM5M")) // editorial Today's Top Hits
        assertFalse(SpotifySource.isUnplayablePersonalizedMixId("6rqhFgbbKwnb9MLmUQDhG6"))

        assertEquals(12_000L, SpotifySyncRepository.parseRetryAfterMs("12"))
        assertEquals(15_000L, SpotifySyncRepository.parseRetryAfterMs(null))
        assertEquals(120_000L, SpotifySyncRepository.parseRetryAfterMs("999"))

        assertTrue(SpotifySyncRepository.isPlaylistEditable("user1", "user1", false))
        assertTrue(SpotifySyncRepository.isPlaylistEditable("other", "user1", true))
        assertFalse(SpotifySyncRepository.isPlaylistEditable("spotify", "user1", false))

        var fakeClock = 1000L
        val sleeps = mutableListOf<Long>()
        val interceptor = SpotifyRateLimitInterceptor(
            minIntervalMs = 100L,
            clockMs = { fakeClock },
            sleeper = { ms -> sleeps.add(ms); fakeClock += ms }
        )
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200))
        server.enqueue(MockResponse().setResponseCode(200))
        server.start()
        try {
            val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
            // Non-spotify host is never delayed
            client.newCall(okhttp3.Request.Builder().url(server.url("/a")).build()).execute().close()
            client.newCall(okhttp3.Request.Builder().url(server.url("/b")).build()).execute().close()
            assertTrue(sleeps.isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun migration6To7AddsSyncColumnsAndTablesWithoutDataLoss() {
        val dbName = "rex_mig_6_7_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `artworkUri` TEXT, `spotifyPlaylistId` TEXT, `isSpotifySynced` INTEGER NOT NULL, `sourceType` TEXT NOT NULL, `accountId` TEXT NOT NULL, `isPinned` INTEGER NOT NULL, `pinnedAtMs` INTEGER NOT NULL, `createdAtMs` INTEGER NOT NULL, `updatedAtMs` INTEGER NOT NULL)")
                        db.execSQL("CREATE TABLE `spotify_playlists` (`spotifyId` TEXT NOT NULL, `name` TEXT NOT NULL, `description` TEXT NOT NULL, `ownerName` TEXT NOT NULL, `isCollaborative` INTEGER NOT NULL, `isPrivate` INTEGER NOT NULL, `artworkUrl` TEXT, `totalTracks` INTEGER NOT NULL, `importedTracks` INTEGER NOT NULL, `selectedForImport` INTEGER NOT NULL, `lastSyncedAtMs` INTEGER NOT NULL, `sourceType` TEXT NOT NULL, `accountId` TEXT NOT NULL, PRIMARY KEY(`spotifyId`))")
                        db.execSQL("INSERT INTO `spotify_playlists` VALUES ('pl_1', 'Mix', '', 'Me', 0, 1, NULL, 5, 0, 0, 100, 'SPOTIFY', 'u1')")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )
        val sqlite = helper.writableDatabase
        AppModule.MIGRATION_6_7.migrate(sqlite)

        sqlite.query("SELECT snapshotId, isEditable, isLocallyPinned FROM spotify_playlists WHERE spotifyId = 'pl_1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("", c.getString(0))
            assertEquals(0, c.getInt(1))
            assertEquals(0, c.getInt(2))
        }
        listOf("spotify_track_likes", "spotify_followed_artists", "spotify_pending_mutations").forEach { table ->
            sqlite.query("SELECT name FROM sqlite_master WHERE type='table' AND name='$table'").use { c ->
                assertTrue("Expected table $table created", c.moveToFirst())
            }
        }
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun inboundPullUsesSnapshotIdDiffingAndPreservesLocalPins() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val plTrackFetches = Collections.synchronizedList(mutableListOf<String>())
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val p = request.path.orEmpty()
                return when {
                    p.startsWith("/v1/me/playlists") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[
                            {"id":"pl_same","name":"Unchanged","snapshot_id":"snap_1","collaborative":false,"public":false,"owner":{"id":"u1","display_name":"Me"},"items":{"total":1}},
                            {"id":"pl_changed","name":"Updated","snapshot_id":"snap_NEW","collaborative":false,"public":true,"owner":{"id":"u1","display_name":"Me"},"items":{"total":1}}
                        ],"total":2,"limit":50,"offset":0,"next":null}"""
                    )
                    p.startsWith("/v1/playlists/pl_same/") -> {
                        plTrackFetches.add("pl_same")
                        MockResponse().setResponseCode(200).setBody("""{"items":[],"total":0,"limit":100,"offset":0,"next":null}""")
                    }
                    p.startsWith("/v1/playlists/pl_changed/items") -> {
                        plTrackFetches.add("pl_changed")
                        MockResponse().setResponseCode(200).setBody(
                            """{"items":[{"item":{"id":"tr_new","name":"Fresh Song","duration_ms":200000,"artists":[{"name":"Artist A"}],"album":{"name":"Alb"}}}],"total":1,"limit":100,"offset":0,"next":null}"""
                        )
                    }
                    p.startsWith("/v1/me/tracks") -> MockResponse().setResponseCode(200).setBody(
                        """{"items":[{"added_at":"2026-12-29T12:00:00Z","track":{"id":"lk_1","name":"Saved Song","duration_ms":180000,"artists":[{"name":"Artist B"}],"album":{"name":"Alb B"}}}],"total":1,"limit":50,"offset":0,"next":null}"""
                    )
                    p.startsWith("/v1/me/following") -> MockResponse().setResponseCode(200).setBody(
                        """{"artists":{"items":[{"id":"art_1","name":"Don Toliver"}],"cursors":{"after":null}}}"""
                    )
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }
        server.start()
        try {
            val api = Retrofit.Builder()
                .baseUrl(server.url("/"))
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(SpotifyWebApiService::class.java)
            val authMock = mockk<SpotifyPkceAuthManager>(relaxed = true)
            coEvery { authMock.getValidAccessToken() } returns Result.success("tok")
            coEvery { authMock.activeAccountId() } returns "u1"
            every { authMock.authenticatedWebApi } returns api

            val prefsMock = mockk<UserPreferencesRepository>(relaxed = true)
            coEvery { prefsMock.getSpotifyLastFullLikesReconcileMs() } returns System.currentTimeMillis()

            // Seed cached playlists: pl_same is pinned with snap_1 + 1 cached track; pl_deleted will be pruned
            db.spotifyImportDao().upsertPlaylists(
                listOf(
                    SpotifyPlaylistEntity(
                        spotifyId = "pl_same", name = "Unchanged", ownerId = "u1",
                        isOwnedByUser = true, isEditable = true, snapshotId = "snap_1",
                        isLocallyPinned = true, totalTracks = 1, sourceType = "SPOTIFY", accountId = "u1"
                    ),
                    SpotifyPlaylistEntity(
                        spotifyId = "pl_changed", name = "Old", ownerId = "u1",
                        isOwnedByUser = true, isEditable = true, snapshotId = "snap_OLD",
                        isLocallyPinned = false, totalTracks = 1, sourceType = "SPOTIFY", accountId = "u1"
                    ),
                    SpotifyPlaylistEntity(
                        spotifyId = "pl_deleted", name = "Gone Remotely", ownerId = "u1",
                        isOwnedByUser = true, isEditable = true, snapshotId = "snap_d",
                        isLocallyPinned = false, totalTracks = 0, sourceType = "SPOTIFY", accountId = "u1"
                    )
                )
            )
            db.spotifyImportDao().upsertCandidate(
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = "existing_1", playlistSpotifyId = "pl_same", positionInPlaylist = 0,
                    title = "Cached", artist = "Artist", album = "Alb", durationMs = 200_000L,
                    matchStatus = "READY_TO_DOWNLOAD", sourceType = "SPOTIFY", accountId = "u1"
                )
            )

            val repo = SpotifySyncRepository(context, authMock, db.spotifyImportDao(), db.spotifySyncDao(), prefsMock, json)
            repo.workScheduler = {}

            val summary = repo.pullInboundSync(forceFullReconcile = false).getOrThrow()
            assertEquals(1, summary.playlistsSkippedUnchanged)
            assertEquals(1, summary.playlistsTracksFetched)
            assertEquals(listOf("pl_changed"), plTrackFetches)
            assertTrue("Local pin must be preserved across sync", db.spotifyImportDao().getPlaylist("pl_same")!!.isLocallyPinned)
            assertEquals("snap_NEW", db.spotifyImportDao().getPlaylist("pl_changed")!!.snapshotId)
            assertTrue("Remotely deleted playlist must be removed", db.spotifyImportDao().getPlaylist("pl_deleted") == null)
            assertEquals(1, db.spotifySyncDao().getFollowedArtistsSnapshot("u1").size)
        } finally {
            db.close()
            server.shutdown()
        }
    }

    @Test
    fun fifoQueueChainsSnapshotsHandles429RetryAfterAndRollsBackOn403() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val seenCalls = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
        val rateLimitHits = AtomicInteger(0)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val m = request.method.orEmpty()
                val p = request.path.orEmpty()
                val body = request.body.readUtf8()
                seenCalls.add("$m $p" to body)
                return when {
                    p.startsWith("/v1/playlists/pl_edit/items") && m == "POST" ->
                        MockResponse().setResponseCode(201).setBody("""{"snapshot_id":"snap_2"}""")
                    p.startsWith("/v1/playlists/pl_edit/items") && m == "PUT" -> {
                        assertTrue("Expected chained snapshot_id snap_2 in reorder body: $body", body.contains("snap_2"))
                        MockResponse().setResponseCode(200).setBody("""{"snapshot_id":"snap_3"}""")
                    }
                    p.contains("track%3Arate429") -> {
                        if (rateLimitHits.getAndIncrement() == 0) {
                            MockResponse().setResponseCode(429).addHeader("Retry-After", "7")
                        } else {
                            MockResponse().setResponseCode(200)
                        }
                    }
                    p.contains("track%3Aforbid403") -> MockResponse().setResponseCode(403)
                    else -> MockResponse().setResponseCode(200)
                }
            }
        }
        server.start()
        try {
            val api = Retrofit.Builder()
                .baseUrl(server.url("/"))
                .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
                .build()
                .create(SpotifyWebApiService::class.java)
            val authMock = mockk<SpotifyPkceAuthManager>(relaxed = true)
            coEvery { authMock.getValidAccessToken() } returns Result.success("tok")
            coEvery { authMock.activeAccountId() } returns "u1"
            every { authMock.authenticatedWebApi } returns api
            val prefsMock = mockk<UserPreferencesRepository>(relaxed = true)

            val repo = SpotifySyncRepository(context, authMock, db.spotifyImportDao(), db.spotifySyncDao(), prefsMock, json)
            repo.workScheduler = {}
            val emittedErrors = Collections.synchronizedList(mutableListOf<String>())
            val collector = launch { repo.syncErrorEvents.collect { emittedErrors.add(it) } }

            db.spotifyImportDao().upsertPlaylist(
                SpotifyPlaylistEntity(
                    spotifyId = "pl_edit", name = "My PL", ownerId = "u1",
                    isOwnedByUser = true, isEditable = true, snapshotId = "snap_1",
                    sourceType = "SPOTIFY", accountId = "u1"
                )
            )

            // 1. FIFO chaining: ADD -> REORDER passes snap_2 returned from ADD
            repo.enqueueAddTracksToPlaylist("pl_edit", listOf("spotify:local:a:b:c:10", "spotify:track:t1"))
            repo.enqueueReorderPlaylistTracks("pl_edit", rangeStart = 0, insertBefore = 2)
            val okOutcome = repo.drainPendingMutations("u1")
            assertTrue(okOutcome is MutationDrainOutcome.Success)
            assertEquals("snap_3", db.spotifyImportDao().getPlaylist("pl_edit")!!.snapshotId)

            // 2. 429 Retry-After pauses queue & returns exact delay in ms
            repo.enqueueTrackLike("rate429", liked = true, title = "Busy Track")
            val rlOutcome = repo.drainPendingMutations("u1")
            assertEquals(MutationDrainOutcome.RateLimited(7_000L), rlOutcome)

            // 3. 403 rolls back optimistic Room Like & emits UI error event
            repo.enqueueTrackLike("forbid403", liked = true, title = "Blocked Track")
            // First let rate429 succeed on retry
            val finalOutcome = repo.drainPendingMutations("u1")
            assertEquals(MutationDrainOutcome.Success(processed = 1, failedRolledBack = 1), finalOutcome)
            assertTrue("403 track must be rolled back from TrackLikeEntity", db.spotifySyncDao().getTrackLike("u1", "forbid403") == null)
            assertEquals(SpotifySyncState.SYNCED.name, db.spotifySyncDao().getTrackLike("u1", "rate429")?.syncState)
            val allMut = db.spotifySyncDao().observePendingMutations().first()
            assertTrue(allMut.isEmpty())
            collector.cancel()
        } finally {
            db.close()
            server.shutdown()
        }
    }
}
