package com.rexmusic.app.data.spotify

import com.rexmusic.app.domain.model.OnlineSearchFilter
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SpotifyMutationCacheEngineTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true }

    private fun likeMutation(id: Long, trackId: String, action: String, createdAt: Long): PendingMutationEntity =
        PendingMutationEntity(
            id = id,
            accountId = "acct_1",
            entityType = SpotifyMutationEntityType.LIKE.name,
            targetId = trackId,
            payloadJson = json.encodeToString(
                SpotifyMutationPayload(
                    action = action,
                    ids = listOf(trackId),
                    uris = listOf("spotify:track:$trackId")
                )
            ),
            createdAt = createdAt
        )

    @Test
    fun `validateMutation rejects corrupt json blank targets and invalid ids`() {
        val badJson = PendingMutationEntity(1L, "a", SpotifyMutationEntityType.LIKE.name, "0123456789abcdef", "{bad")
        assertTrue(SpotifyMutationCacheEngine.validateMutation(badJson, json) is SpotifyMutationCacheEngine.ValidationResult.Invalid)

        val badId = likeMutation(2L, "bad", "ADD", 1L)
        assertTrue(SpotifyMutationCacheEngine.validateMutation(badId, json) is SpotifyMutationCacheEngine.ValidationResult.Invalid)

        val good = likeMutation(3L, "4uLU6hMCjMI75M1A2tKUQC", "ADD", 1L)
        assertTrue(SpotifyMutationCacheEngine.validateMutation(good, json) is SpotifyMutationCacheEngine.ValidationResult.Valid)

        val badPlaylistUri = PendingMutationEntity(
            id = 4L,
            accountId = "a",
            entityType = SpotifyMutationEntityType.PLAYLIST_TRACKS.name,
            targetId = "pl1234567890",
            payloadJson = json.encodeToString(SpotifyMutationPayload(action = "ADD", uris = listOf("https://invalid")))
        )
        assertTrue(SpotifyMutationCacheEngine.validateMutation(badPlaylistUri, json) is SpotifyMutationCacheEngine.ValidationResult.Invalid)
    }

    @Test
    fun `compactMutations collapses repeated toggles and cancels add-remove playlist track pairs`() {
        val tid = "4uLU6hMCjMI75M1A2tKUQC"
        val queue = listOf(
            likeMutation(1L, tid, "ADD", 10L),
            likeMutation(2L, tid, "REMOVE", 20L),
            likeMutation(3L, tid, "ADD", 30L),
            PendingMutationEntity(
                id = 4L,
                accountId = "acct_1",
                entityType = SpotifyMutationEntityType.PLAYLIST_TRACKS.name,
                targetId = "37i9dQZF1DXcBWIGoYBM5M",
                payloadJson = json.encodeToString(
                    SpotifyMutationPayload(action = "ADD", uris = listOf("spotify:track:$tid"))
                ),
                createdAt = 40L
            ),
            PendingMutationEntity(
                id = 5L,
                accountId = "acct_1",
                entityType = SpotifyMutationEntityType.PLAYLIST_TRACKS.name,
                targetId = "37i9dQZF1DXcBWIGoYBM5M",
                payloadJson = json.encodeToString(
                    SpotifyMutationPayload(action = "REMOVE", uris = listOf("spotify:track:$tid"))
                ),
                createdAt = 50L
            )
        )
        val compacted = SpotifyMutationCacheEngine.compactMutations(queue, json)
        assertEquals(listOf(3L), compacted.toExecute.map { it.id })
        assertEquals(setOf(1L, 2L, 4L, 5L), compacted.supersededIdsToMarkDone.toSet())
    }

    @Test
    fun `planNextChunk pauses during rate limit and drips in chunks of 3 otherwise`() {
        val items = (1L..7L).map { likeMutation(it, "4uLU6hMCjMI75M1A2tKUQ$it", "ADD", it) }

        val paused = SpotifyMutationCacheEngine.planNextChunk(
            compactedQueue = items,
            nowMs = 1_000L,
            rateLimitedUntilMs = 61_000L
        )
        assertTrue(paused is SpotifyMutationCacheEngine.ChunkPlan.PausedRateLimit)
        assertEquals(65_000L, (paused as SpotifyMutationCacheEngine.ChunkPlan.PausedRateLimit).waitMs)

        val exec = SpotifyMutationCacheEngine.planNextChunk(
            compactedQueue = items,
            maxBatchSize = 3,
            nowMs = 1_000L,
            rateLimitedUntilMs = 0L
        )
        assertTrue(exec is SpotifyMutationCacheEngine.ChunkPlan.ExecuteChunk)
        val chunk = exec as SpotifyMutationCacheEngine.ChunkPlan.ExecuteChunk
        assertEquals(3, chunk.items.size)
        assertEquals(4, chunk.remainingAfterChunk)
        assertEquals(SpotifyMutationCacheEngine.INTER_CHUNK_DELAY_MS, chunk.nextChunkDelayMs)

        val status = SpotifyMutationCacheEngine.buildCacheStatus(pendingCount = 4, remainingCooldownSec = 120)
        assertTrue(status.isPausedByRateLimit)
        assertTrue(status.message.contains("4 cached changes"))
        assertTrue(status.message.contains("small batches"))
        assertFalse(status.message.contains("must switch", ignoreCase = true))
    }

    @Test
    fun `SpotifySource searchViaDeezerFallback returns playable songs artists albums playlists with notice`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = when {
                    path.startsWith("/search/track") -> """
                        {"data":[{"id":12345,"title":"Blinding Lights","duration":200,"artist":{"id":7,"name":"The Weeknd"},"album":{"id":99,"title":"After Hours","cover_big":"https://img/a.jpg"}}]}
                    """.trimIndent()
                    path.startsWith("/search/artist") -> """
                        {"data":[{"id":7,"name":"The Weeknd","nb_fan":5000000,"picture_big":"https://img/w.jpg"}]}
                    """.trimIndent()
                    path.startsWith("/search/album") -> """
                        {"data":[{"id":99,"title":"After Hours","artist":{"name":"The Weeknd"},"cover_big":"https://img/a.jpg"}]}
                    """.trimIndent()
                    path.startsWith("/search/playlist") -> """
                        {"data":[{"id":555,"title":"Late Night Hits","nb_tracks":42,"user":{"name":"Deezer"},"picture_big":"https://img/p.jpg"}]}
                    """.trimIndent()
                    else -> """{"data":[]}"""
                }
                return MockResponse().setResponseCode(200).setBody(body)
            }
        }
        server.start()
        try {
            val source = SpotifySource(
                authManager = mockk(relaxed = true),
                spotifyImportRepo = mockk(relaxed = true),
                spotifyDao = mockk(relaxed = true),
                audioBridge = mockk(relaxed = true)
            )
            val notice = "Searching via Deezer while Spotify cools down."
            val res = source.searchViaDeezerFallback(
                query = "The Weeknd",
                filter = OnlineSearchFilter.ALL,
                fallbackNotice = notice,
                deezerBaseUrl = server.url("/").toString().trimEnd('/')
            )
            assertTrue(res.isSuccess)
            val bundle = res.getOrThrow()
            assertEquals(notice, bundle.sourceFallbackNotice)
            assertNotNull(bundle.topResult)
            assertEquals("sp:dz_12345", bundle.songs.first().videoId)
            assertEquals("spotify:dz_artist:7", bundle.artists.first().browseId)
            assertEquals("spotify:dz_album:99", bundle.albums.first().browseId)
            assertEquals("spotify:dz_playlist:555", bundle.playlists.first().browseId)
        } finally {
            server.shutdown()
        }
    }
}
