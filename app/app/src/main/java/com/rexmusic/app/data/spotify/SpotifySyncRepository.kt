package com.rexmusic.app.data.spotify

import android.content.Context
import android.util.Base64
import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.entity.SpotifyPlaylistEntity
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.service.SpotifyPendingMutationWorker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Response
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class SpotifyMutationPayload(
    val action: String,
    val ids: List<String> = emptyList(),
    val uris: List<String> = emptyList(),
    val position: Int? = null,
    val rangeStart: Int = 0,
    val insertBefore: Int = 0,
    val rangeLength: Int = 1,
    val snapshotId: String? = null,
    val name: String? = null,
    val description: String? = null,
    val isPublic: Boolean? = null,
    val collaborative: Boolean? = null,
    val base64Jpeg: String? = null,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val localTrackId: Long? = null
)

sealed interface MutationDrainOutcome {
    data class Success(val processed: Int, val failedRolledBack: Int) : MutationDrainOutcome
    data class HasMore(
        val processed: Int,
        val failedRolledBack: Int,
        val remainingCount: Int,
        val nextDelayMs: Long
    ) : MutationDrainOutcome
    data class RateLimited(val retryAfterMs: Long) : MutationDrainOutcome
    data object NeedsRetry : MutationDrainOutcome
}

data class InboundSyncSummary(
    val playlistsChecked: Int = 0,
    val playlistsTracksFetched: Int = 0,
    val playlistsSkippedUnchanged: Int = 0,
    val likesSynced: Int = 0,
    val fullLikesReconcile: Boolean = false,
    val followedArtistsSynced: Int = 0
)

data class LikedValidationResult(
    val remoteTotal: Int,
    val localCanonicalCount: Int,
    val reconciled: Boolean,
    val duplicatesRemoved: Int
)

/**
 * Offline-first, bidirectional Two-Way Spotify Sync Engine:
 * - Immediate optimistic Room writes (`TrackLikeEntity`, `FollowedArtistEntity`, `SpotifyPlaylistEntity`).
 * - Persistent FIFO `PendingMutationEntity` queue drained sequentially per `targetId` by WorkManager.
 * - Handles Feb 2026 unified `/v1/me/library` & `/v1/playlists/{id}/items` endpoints with graceful
 *   legacy fallback (`/v1/me/tracks`, `/v1/me/following`, `/v1/playlists/{id}/tracks`) on 404/405.
 * - Handles HTTP `401` refresh, `429 Retry-After` reschedule, and `400/403/404` rollback + UI error events.
 * - Inbound pull sync flushes outbound FIRST, uses `snapshot_id` diffing on playlists (preserving
 *   `isLocallyPinned`), delta-syncs Liked Songs (with 24h full reconciliation), and reconciles followed artists.
 * - Includes resilient Spotify Connect playback & queue sync (gracefully ignores 403/404).
 */
@Singleton
class SpotifySyncRepository @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val authManager: SpotifyPkceAuthManager,
    private val spotifyDao: SpotifyImportDao,
    private val syncDao: SpotifySyncDao,
    private val prefsRepo: UserPreferencesRepository,
    private val json: Json
) {
    private val syncMutex = Mutex()
    private val likedValidationMutex = Mutex()
    private val _syncErrorEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val syncErrorEvents: SharedFlow<String> = _syncErrorEvents.asSharedFlow()

    private val _likeMutatedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val likeMutatedEvents: SharedFlow<Unit> = _likeMutatedEvents.asSharedFlow()

    internal var workScheduler: ((delayMs: Long?) -> Unit)? = null

    private fun scheduleOutboundWorker(delayMs: Long? = null, replaceExisting: Boolean = false) {
        val cooldownSec = SpotifyRateLimitInterceptor.activeCooldownSeconds()
        val effectiveDelayMs = when {
            delayMs != null && delayMs > 0L -> delayMs
            cooldownSec > 0 -> (cooldownSec * 1000L) + SpotifyMutationCacheEngine.POST_COOLDOWN_BUFFER_MS
            else -> null
        }
        val custom = workScheduler
        if (custom != null) {
            custom(effectiveDelayMs)
            return
        }
        runCatching {
            SpotifyPendingMutationWorker.enqueue(
                context = appContext,
                delayMs = effectiveDelayMs,
                replaceExisting = replaceExisting || cooldownSec > 0
            )
        }
    }

    fun observePendingMutationCount(accountId: String): kotlinx.coroutines.flow.Flow<Int> =
        syncDao.observePendingMutationCount(accountId)

    fun observeActiveTrackLikes(accountId: String): kotlinx.coroutines.flow.Flow<List<TrackLikeEntity>> =
        syncDao.observeTrackLikesForActiveSession(accountId)

    suspend fun getTrackLikesSnapshotForActiveSession(accountId: String): List<TrackLikeEntity> =
        withContext(Dispatchers.IO) {
            syncDao.getTrackLikesSnapshotForActiveSession(accountId)
        }

    // --- Optimistic Enqueue Helpers ---

    suspend fun enqueueTrackLike(
        trackId: String,
        liked: Boolean,
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        artworkUrl: String? = null,
        localTrackId: Long? = null
    ) = withContext(Dispatchers.IO) {
        val cleanId = trackId.removePrefix("spotify:track:").trim()
        if (!isSyncableSpotifyId(cleanId)) return@withContext
        val accountId = authManager.activeAccountId().orEmpty()
        val now = System.currentTimeMillis()
        if (liked) {
            val existingLike = syncDao.getTrackLike(accountId, cleanId)
                ?: syncDao.getTrackLike("", cleanId)
            val existingCandidate = spotifyDao.getCandidateInPlaylist(
                SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                cleanId,
                accountId
            ) ?: spotifyDao.getCandidateInPlaylist(
                SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                cleanId,
                ""
            )
            val alreadyLiked = (existingLike != null && existingLike.syncState != SpotifySyncState.PENDING_REMOVE.name) ||
                (existingCandidate != null && existingLike?.syncState != SpotifySyncState.PENDING_REMOVE.name)
            if (alreadyLiked) {
                // Song is ALREADY in Liked Songs: preserve its original `addedAt` timestamp & position!
                // Never emit a duplicate ADD mutation that would re-register an old like at the top.
                if (existingCandidate == null) {
                    spotifyDao.upsertLikedCandidateAtTop(
                        SpotifyTrackCandidateEntity(
                            spotifyTrackId = cleanId,
                            playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                            positionInPlaylist = 0,
                            title = title.ifBlank { existingLike?.title.orEmpty() },
                            artist = artist.ifBlank { existingLike?.artist.orEmpty() },
                            album = album.ifBlank { existingLike?.album.orEmpty() },
                            durationMs = if (durationMs > 0L) durationMs else (existingLike?.durationMs ?: 0L),
                            artworkUrl = artworkUrl ?: existingLike?.artworkUrl,
                            matchedLocalTrackId = localTrackId,
                            matchStatus = if (localTrackId != null) "EXACT_LOCAL" else "READY_TO_DOWNLOAD",
                            sourceType = "SPOTIFY",
                            accountId = accountId
                        )
                    )
                }
                _likeMutatedEvents.tryEmit(Unit)
                return@withContext
            }
            syncDao.upsertTrackLike(
                TrackLikeEntity(
                    accountId = accountId,
                    trackId = cleanId,
                    addedAt = now,
                    syncState = SpotifySyncState.PENDING_ADD.name,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    artworkUrl = artworkUrl
                )
            )
            spotifyDao.upsertLikedCandidateAtTop(
                SpotifyTrackCandidateEntity(
                    spotifyTrackId = cleanId,
                    playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                    positionInPlaylist = 0,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    artworkUrl = artworkUrl,
                    matchedLocalTrackId = localTrackId,
                    matchStatus = if (localTrackId != null) "EXACT_LOCAL" else "READY_TO_DOWNLOAD",
                    sourceType = "SPOTIFY",
                    accountId = accountId
                )
            )
        } else {
            syncDao.upsertTrackLike(
                TrackLikeEntity(
                    accountId = accountId,
                    trackId = cleanId,
                    addedAt = now,
                    syncState = SpotifySyncState.PENDING_REMOVE.name,
                    title = title,
                    artist = artist,
                    album = album,
                    durationMs = durationMs,
                    artworkUrl = artworkUrl
                )
            )
            spotifyDao.deleteCandidateFromPlaylist(SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID, cleanId)
        }
        val payload = SpotifyMutationPayload(
            action = if (liked) "ADD" else "REMOVE",
            ids = listOf(cleanId),
            uris = listOf("spotify:track:$cleanId"),
            title = title,
            artist = artist,
            album = album,
            durationMs = durationMs,
            artworkUrl = artworkUrl,
            localTrackId = localTrackId
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.LIKE.name,
                targetId = cleanId,
                payloadJson = json.encodeToString(payload),
                createdAt = now
            )
        )
        scheduleOutboundWorker()
        _likeMutatedEvents.tryEmit(Unit)
    }

    suspend fun enqueueArtistFollow(
        rawArtistId: String,
        follow: Boolean,
        name: String = "",
        artworkUrl: String? = null
    ) = withContext(Dispatchers.IO) {
        val artistId = rawArtistId.removePrefix("spotify:artist:").trim()
        if (!isSyncableSpotifyId(artistId)) return@withContext
        val accountId = authManager.activeAccountId().orEmpty()
        val now = System.currentTimeMillis()
        syncDao.upsertFollowedArtist(
            FollowedArtistEntity(
                accountId = accountId,
                artistId = artistId,
                name = name,
                artworkUrl = artworkUrl,
                syncState = if (follow) SpotifySyncState.PENDING_ADD.name else SpotifySyncState.PENDING_REMOVE.name,
                updatedAtMs = now
            )
        )
        val payload = SpotifyMutationPayload(
            action = if (follow) "ADD" else "REMOVE",
            ids = listOf(artistId),
            uris = listOf("spotify:artist:$artistId"),
            name = name,
            artworkUrl = artworkUrl
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.ARTIST_FOLLOW.name,
                targetId = artistId,
                payloadJson = json.encodeToString(payload),
                createdAt = now
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueAlbumSave(rawAlbumId: String, save: Boolean) = withContext(Dispatchers.IO) {
        val albumId = rawAlbumId.removePrefix("spotify:album:").trim()
        if (!isSyncableSpotifyId(albumId)) return@withContext
        val accountId = authManager.activeAccountId().orEmpty()
        val payload = SpotifyMutationPayload(
            action = if (save) "ADD" else "REMOVE",
            ids = listOf(albumId),
            uris = listOf("spotify:album:$albumId")
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.ALBUM_SAVE.name,
                targetId = albumId,
                payloadJson = json.encodeToString(payload)
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueCreatePlaylist(
        localTempId: String,
        name: String,
        description: String = "",
        isPublic: Boolean = false,
        collaborative: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val accountId = authManager.activeAccountId().orEmpty()
        spotifyDao.upsertPlaylist(
            SpotifyPlaylistEntity(
                spotifyId = localTempId,
                name = name,
                description = description,
                ownerId = accountId,
                isCollaborative = collaborative,
                isPrivate = !isPublic,
                isOwnedByUser = true,
                isEditable = true,
                snapshotId = "",
                isLocallyPinned = false,
                sourceType = "SPOTIFY",
                accountId = accountId
            )
        )
        val payload = SpotifyMutationPayload(
            action = "CREATE",
            name = name,
            description = description,
            isPublic = isPublic,
            collaborative = collaborative
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.PLAYLIST_CREATE.name,
                targetId = localTempId,
                payloadJson = json.encodeToString(payload)
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueUpdatePlaylistMeta(
        playlistId: String,
        name: String?,
        description: String?,
        isPublic: Boolean? = null,
        collaborative: Boolean? = null
    ) = withContext(Dispatchers.IO) {
        val accountId = authManager.activeAccountId().orEmpty()
        val payload = SpotifyMutationPayload(
            action = "UPDATE_META",
            name = name,
            description = description,
            isPublic = isPublic,
            collaborative = collaborative
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.PLAYLIST_META.name,
                targetId = playlistId,
                payloadJson = json.encodeToString(payload)
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueAddTracksToPlaylist(
        playlistId: String,
        rawTrackUris: List<String>,
        position: Int? = null
    ) = withContext(Dispatchers.IO) {
        val cleanUris = filterRemoteTrackUris(rawTrackUris)
        if (cleanUris.isEmpty()) return@withContext
        val accountId = authManager.activeAccountId().orEmpty()
        val payload = SpotifyMutationPayload(
            action = "ADD",
            uris = cleanUris,
            position = position
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.PLAYLIST_TRACKS.name,
                targetId = playlistId,
                payloadJson = json.encodeToString(payload)
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueRemoveTracksFromPlaylist(
        playlistId: String,
        rawTrackUris: List<String>,
        snapshotId: String? = null
    ) = withContext(Dispatchers.IO) {
        val cleanUris = filterRemoteTrackUris(rawTrackUris)
        if (cleanUris.isEmpty()) return@withContext
        val accountId = authManager.activeAccountId().orEmpty()
        val payload = SpotifyMutationPayload(
            action = "REMOVE",
            uris = cleanUris,
            snapshotId = snapshotId
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.PLAYLIST_TRACKS.name,
                targetId = playlistId,
                payloadJson = json.encodeToString(payload)
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueReorderPlaylistTracks(
        playlistId: String,
        rangeStart: Int,
        insertBefore: Int,
        rangeLength: Int = 1,
        snapshotId: String? = null
    ) = withContext(Dispatchers.IO) {
        val accountId = authManager.activeAccountId().orEmpty()
        val payload = SpotifyMutationPayload(
            action = "REORDER",
            rangeStart = rangeStart,
            insertBefore = insertBefore,
            rangeLength = rangeLength,
            snapshotId = snapshotId
        )
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.PLAYLIST_TRACKS.name,
                targetId = playlistId,
                payloadJson = json.encodeToString(payload)
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueFollowPlaylist(playlistId: String, follow: Boolean) = withContext(Dispatchers.IO) {
        val accountId = authManager.activeAccountId().orEmpty()
        val payload = SpotifyMutationPayload(action = if (follow) "ADD" else "REMOVE")
        syncDao.insertMutation(
            PendingMutationEntity(
                accountId = accountId,
                entityType = SpotifyMutationEntityType.PLAYLIST_FOLLOW.name,
                targetId = playlistId,
                payloadJson = json.encodeToString(payload)
            )
        )
        scheduleOutboundWorker()
    }

    suspend fun enqueueUploadPlaylistCoverJpeg(playlistId: String, jpegBytes: ByteArray): Result<Unit> =
        withContext(Dispatchers.IO) {
            if (jpegBytes.size > MAX_COVER_JPEG_BYTES) {
                return@withContext Result.failure(IllegalArgumentException("Cover image must be 256 KB or smaller."))
            }
            val accountId = authManager.activeAccountId().orEmpty()
            val encoded = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
            val payload = SpotifyMutationPayload(action = "UPLOAD_COVER", base64Jpeg = encoded)
            syncDao.insertMutation(
                PendingMutationEntity(
                    accountId = accountId,
                    entityType = SpotifyMutationEntityType.PLAYLIST_COVER_JPEG.name,
                    targetId = playlistId,
                    payloadJson = json.encodeToString(payload)
                )
            )
            scheduleOutboundWorker()
            Result.success(Unit)
        }

    // --- FIFO Outbound Queue Processor ---

    suspend fun drainPendingMutations(
        explicitAccountId: String? = null,
        maxBatchSize: Int = SpotifyMutationCacheEngine.DEFAULT_CHUNK_SIZE,
        interItemSpacingMs: Long = SpotifyMutationCacheEngine.INTER_ITEM_SPACING_MS
    ): MutationDrainOutcome =
        withContext(Dispatchers.IO) {
            syncMutex.withLock {
                val accountId = explicitAccountId ?: authManager.activeAccountId().orEmpty()
                val rawQueue = if (accountId.isNotBlank()) {
                    syncDao.getPendingMutationsFifo(accountId)
                } else {
                    syncDao.getAllPendingMutationsFifo()
                }
                if (rawQueue.isEmpty()) return@withLock MutationDrainOutcome.Success(0, 0)

                // Compact redundant toggles (e.g., LIKE ADD -> REMOVE -> ADD) before hitting Spotify
                val compaction = SpotifyMutationCacheEngine.compactMutations(rawQueue, json)
                for (supersededId in compaction.supersededIdsToMarkDone) {
                    syncDao.updateMutationState(
                        supersededId,
                        SpotifyMutationStatus.DONE.name,
                        0,
                        "Compacted by newer action"
                    )
                }
                val compactedQueue = compaction.toExecute
                if (compactedQueue.isEmpty()) {
                    syncDao.pruneDoneMutations()
                    return@withLock MutationDrainOutcome.Success(0, 0)
                }

                val nowMs = System.currentTimeMillis()
                val activeCdSec = SpotifyRateLimitInterceptor.activeCooldownSeconds(nowMs)
                val cooldownUntilMs = if (activeCdSec > 0) nowMs + activeCdSec * 1000L else 0L
                val plan = SpotifyMutationCacheEngine.planNextChunk(
                    compactedQueue = compactedQueue,
                    maxBatchSize = maxBatchSize,
                    nowMs = nowMs,
                    rateLimitedUntilMs = cooldownUntilMs
                )
                val chunkItems = when (plan) {
                    is SpotifyMutationCacheEngine.ChunkPlan.Empty -> {
                        syncDao.pruneDoneMutations()
                        return@withLock MutationDrainOutcome.Success(0, 0)
                    }
                    is SpotifyMutationCacheEngine.ChunkPlan.PausedRateLimit -> {
                        return@withLock MutationDrainOutcome.RateLimited(plan.waitMs)
                    }
                    is SpotifyMutationCacheEngine.ChunkPlan.ExecuteChunk -> plan.items
                }

                var token = authManager.getValidAccessToken().getOrElse {
                    return@withLock MutationDrainOutcome.NeedsRetry
                }
                var processed = 0
                var failedRolledBack = 0

                // Track sequentially updated snapshot_ids per playlist across queued mutations
                val liveSnapshots = HashMap<String, String>()
                val blockedTargets = HashSet<String>()

                for ((index, mutation) in chunkItems.withIndex()) {
                    if (mutation.targetId in blockedTargets) continue
                    val validation = SpotifyMutationCacheEngine.validateMutation(mutation, json)
                    val payload = when (validation) {
                        is SpotifyMutationCacheEngine.ValidationResult.Valid -> validation.payload
                        is SpotifyMutationCacheEngine.ValidationResult.Invalid -> {
                            syncDao.updateMutationState(
                                mutation.id,
                                SpotifyMutationStatus.FAILED.name,
                                mutation.retryCount + 1,
                                validation.reason
                            )
                            failedRolledBack++
                            continue
                        }
                    }

                    if (index > 0 && interItemSpacingMs > 0L) {
                        kotlinx.coroutines.delay(interItemSpacingMs)
                    }

                    syncDao.updateMutationState(
                        mutation.id,
                        SpotifyMutationStatus.IN_PROGRESS.name,
                        mutation.retryCount,
                        null
                    )

                    var retried401 = false
                    while (true) {
                        val bearer = "Bearer $token"
                        val outcome = executeMutation(bearer, accountId, mutation, payload, liveSnapshots)
                        when {
                            outcome.isSuccess -> {
                                syncDao.updateMutationState(
                                    mutation.id,
                                    SpotifyMutationStatus.DONE.name,
                                    mutation.retryCount,
                                    null
                                )
                                markEntitySynced(mutation, payload)
                                processed++
                                break
                            }
                            outcome.code == 401 && !retried401 -> {
                                retried401 = true
                                val refreshed = authManager.forceRefreshAccessToken().getOrNull()
                                if (refreshed.isNullOrBlank()) {
                                    syncDao.updateMutationState(
                                        mutation.id,
                                        SpotifyMutationStatus.PENDING.name,
                                        mutation.retryCount + 1,
                                        "Auth refresh required"
                                    )
                                    return@withLock MutationDrainOutcome.NeedsRetry
                                }
                                token = refreshed
                            }
                            outcome.code == 429 -> {
                                val delayMs = parseRetryAfterMs(outcome.retryAfterHeader)
                                syncDao.updateMutationState(
                                    mutation.id,
                                    SpotifyMutationStatus.PENDING.name,
                                    mutation.retryCount + 1,
                                    "Cached locally — Spotify rate limit active"
                                )
                                return@withLock MutationDrainOutcome.RateLimited(delayMs)
                            }
                            outcome.code in listOf(400, 403, 404) -> {
                                val userMsg = outcome.userErrorMessage
                                    ?: "Spotify rejected change to ${mutation.entityType.lowercase()} (${outcome.code}). Reverted."
                                syncDao.updateMutationState(
                                    mutation.id,
                                    SpotifyMutationStatus.FAILED.name,
                                    mutation.retryCount + 1,
                                    userMsg
                                )
                                rollbackOptimisticState(mutation, payload)
                                _syncErrorEvents.tryEmit(userMsg)
                                failedRolledBack++
                                break
                            }
                            else -> {
                                syncDao.updateMutationState(
                                    mutation.id,
                                    SpotifyMutationStatus.PENDING.name,
                                    mutation.retryCount + 1,
                                    outcome.userErrorMessage
                                )
                                // Preserve strict FIFO ordering per targetId on transient failures
                                blockedTargets.add(mutation.targetId)
                                break
                            }
                        }
                    }
                }
                syncDao.pruneDoneMutations()
                val remaining = if (plan is SpotifyMutationCacheEngine.ChunkPlan.ExecuteChunk) {
                    plan.remainingAfterChunk
                } else 0
                when {
                    blockedTargets.isNotEmpty() -> MutationDrainOutcome.NeedsRetry
                    remaining > 0 -> MutationDrainOutcome.HasMore(
                        processed = processed,
                        failedRolledBack = failedRolledBack,
                        remainingCount = remaining,
                        nextDelayMs = SpotifyMutationCacheEngine.INTER_CHUNK_DELAY_MS
                    )
                    else -> MutationDrainOutcome.Success(processed, failedRolledBack)
                }
            }
        }

    private data class ExecResult(
        val isSuccess: Boolean,
        val code: Int = 200,
        val retryAfterHeader: String? = null,
        val userErrorMessage: String? = null
    )

    private suspend fun executeMutation(
        bearer: String,
        accountId: String,
        mutation: PendingMutationEntity,
        payload: SpotifyMutationPayload,
        liveSnapshots: MutableMap<String, String>
    ): ExecResult {
        val api = authManager.authenticatedWebApi
        return try {
            when (runCatching { SpotifyMutationEntityType.valueOf(mutation.entityType) }.getOrNull()) {
                SpotifyMutationEntityType.LIKE -> {
                    val cleanIds = payload.ids.filter(::isSyncableSpotifyId).distinct()
                    if (cleanIds.isEmpty()) return ExecResult(true)
                    val isAdd = payload.action == "ADD"
                    for (chunk in cleanIds.chunked(LIBRARY_BATCH_LIMIT)) {
                        val urisCsv = chunk.joinToString(",") { "spotify:track:$it" }
                        val resp = if (isAdd) api.saveLibraryUris(bearer, urisCsv) else api.removeLibraryUris(bearer, urisCsv)
                        if (resp.isSuccessful) continue
                        if (resp.code() == 404 || resp.code() == 405) {
                            val legacy = if (isAdd) {
                                api.saveTracksBody(bearer, SpotifyIdsRequest(chunk))
                            } else {
                                api.removeSavedTracksBody(bearer, SpotifyIdsRequest(chunk))
                            }
                            if (!legacy.isSuccessful) return legacy.toExecFailure("Couldn't sync Liked Songs with Spotify.")
                        } else {
                            return resp.toExecFailure("Couldn't sync Liked Songs with Spotify.")
                        }
                    }
                    ExecResult(true)
                }
                SpotifyMutationEntityType.ALBUM_SAVE -> {
                    val cleanIds = payload.ids.filter(::isSyncableSpotifyId).distinct()
                    if (cleanIds.isEmpty()) return ExecResult(true)
                    val isAdd = payload.action == "ADD"
                    for (chunk in cleanIds.chunked(LIBRARY_BATCH_LIMIT)) {
                        val urisCsv = chunk.joinToString(",") { "spotify:album:$it" }
                        val resp = if (isAdd) api.saveLibraryUris(bearer, urisCsv) else api.removeLibraryUris(bearer, urisCsv)
                        if (resp.isSuccessful) continue
                        if (resp.code() == 404 || resp.code() == 405) {
                            val legacy = if (isAdd) {
                                api.saveAlbums(bearer, chunk.joinToString(","))
                            } else {
                                api.removeSavedAlbums(bearer, chunk.joinToString(","))
                            }
                            if (!legacy.isSuccessful) return legacy.toExecFailure("Couldn't update saved album on Spotify.")
                        } else {
                            return resp.toExecFailure("Couldn't update saved album on Spotify.")
                        }
                    }
                    ExecResult(true)
                }
                SpotifyMutationEntityType.ARTIST_FOLLOW -> {
                    val cleanIds = payload.ids.filter(::isSyncableSpotifyId).distinct()
                    if (cleanIds.isEmpty()) return ExecResult(true)
                    val isAdd = payload.action == "ADD"
                    for (chunk in cleanIds.chunked(LIBRARY_BATCH_LIMIT)) {
                        val urisCsv = chunk.joinToString(",") { "spotify:artist:$it" }
                        val resp = if (isAdd) api.saveLibraryUris(bearer, urisCsv) else api.removeLibraryUris(bearer, urisCsv)
                        if (resp.isSuccessful) continue
                        if (resp.code() == 404 || resp.code() == 405) {
                            val legacy = if (isAdd) {
                                api.followArtists(bearer, "artist", chunk.joinToString(","))
                            } else {
                                api.unfollowArtists(bearer, "artist", chunk.joinToString(","))
                            }
                            if (!legacy.isSuccessful) return legacy.toExecFailure("Couldn't update followed artist on Spotify.")
                        } else {
                            return resp.toExecFailure("Couldn't update followed artist on Spotify.")
                        }
                    }
                    ExecResult(true)
                }
                SpotifyMutationEntityType.PLAYLIST_CREATE -> {
                    if (accountId.isBlank()) return ExecResult(false, 401, userErrorMessage = "Reconnect Spotify to create playlists.")
                    val resp = api.createPlaylist(
                        bearer = bearer,
                        userId = accountId,
                        body = SpotifyPlaylistCreateRequest(
                            name = payload.name.orEmpty().ifBlank { "New Playlist" },
                            description = payload.description.orEmpty(),
                            isPublic = payload.isPublic ?: false,
                            collaborative = payload.collaborative ?: false
                        )
                    )
                    if (!resp.isSuccessful) return resp.toExecFailure("Couldn't create playlist on Spotify.")
                    val created = resp.body()
                    if (created != null) {
                        spotifyDao.deletePlaylistById(mutation.targetId)
                        spotifyDao.upsertPlaylist(
                            SpotifyPlaylistEntity(
                                spotifyId = created.id,
                                name = created.name,
                                description = created.description.orEmpty(),
                                ownerName = created.owner?.displayName ?: created.owner?.id.orEmpty(),
                                ownerId = created.owner?.id.orEmpty().ifBlank { accountId },
                                isCollaborative = created.collaborative,
                                isPrivate = created.isPublic == false,
                                isOwnedByUser = true,
                                isEditable = true,
                                snapshotId = created.snapshotId.orEmpty(),
                                isLocallyPinned = false,
                                artworkUrl = created.images.firstOrNull()?.url,
                                totalTracks = created.resolvedTotalTracks(),
                                lastSyncedAtMs = System.currentTimeMillis(),
                                sourceType = "SPOTIFY",
                                accountId = accountId
                            )
                        )
                        created.snapshotId?.takeIf { it.isNotBlank() }?.let { liveSnapshots[created.id] = it }
                    }
                    ExecResult(true)
                }
                SpotifyMutationEntityType.PLAYLIST_META -> {
                    val resp = api.updatePlaylistDetails(
                        bearer = bearer,
                        playlistId = mutation.targetId,
                        body = SpotifyPlaylistUpdateRequest(
                            name = payload.name,
                            description = payload.description,
                            isPublic = payload.isPublic,
                            collaborative = payload.collaborative
                        )
                    )
                    if (!resp.isSuccessful) return resp.toExecFailure("Couldn't update playlist details on Spotify.")
                    ExecResult(true)
                }
                SpotifyMutationEntityType.PLAYLIST_TRACKS -> {
                    val pid = mutation.targetId
                    val activeSnapshot = liveSnapshots[pid]
                        ?: payload.snapshotId?.takeIf { it.isNotBlank() }
                        ?: spotifyDao.getPlaylist(pid)?.snapshotId?.takeIf { it.isNotBlank() }
                    when (payload.action) {
                        "ADD" -> {
                            val uris = filterRemoteTrackUris(payload.uris)
                            var pos = payload.position
                            for (chunk in uris.chunked(PLAYLIST_BATCH_LIMIT)) {
                                val req = SpotifyPlaylistAddTracksRequest(chunk, pos)
                                val resp = api.addPlaylistItems(bearer, pid, req).let { r ->
                                    if (r.code() == 404 || r.code() == 405) api.addPlaylistTracks(bearer, pid, req) else r
                                }
                                if (!resp.isSuccessful) return resp.toExecFailure("This playlist can't be edited on Spotify.")
                                resp.body()?.snapshotId?.takeIf { it.isNotBlank() }?.let { snap ->
                                    liveSnapshots[pid] = snap
                                    spotifyDao.updatePlaylistSnapshot(pid, snap, spotifyDao.getPlaylist(pid)?.totalTracks ?: 0, System.currentTimeMillis())
                                }
                                if (pos != null) pos += chunk.size
                            }
                            ExecResult(true)
                        }
                        "REMOVE" -> {
                            val uris = filterRemoteTrackUris(payload.uris)
                            var snapCursor = activeSnapshot
                            for (chunk in uris.chunked(PLAYLIST_BATCH_LIMIT)) {
                                val req = SpotifyPlaylistRemoveTracksRequest(
                                    tracks = chunk.map { SpotifyTrackUriObject(it) },
                                    snapshotId = snapCursor
                                )
                                val resp = api.removePlaylistItems(bearer, pid, req).let { r ->
                                    if (r.code() == 404 || r.code() == 405) api.removePlaylistTracks(bearer, pid, req) else r
                                }
                                if (!resp.isSuccessful) return resp.toExecFailure("Couldn't remove track from this Spotify playlist.")
                                resp.body()?.snapshotId?.takeIf { it.isNotBlank() }?.let { snap ->
                                    snapCursor = snap
                                    liveSnapshots[pid] = snap
                                    spotifyDao.updatePlaylistSnapshot(pid, snap, spotifyDao.getPlaylist(pid)?.totalTracks ?: 0, System.currentTimeMillis())
                                }
                            }
                            ExecResult(true)
                        }
                        "REORDER" -> {
                            val req = SpotifyPlaylistReorderRequest(
                                rangeStart = payload.rangeStart,
                                insertBefore = payload.insertBefore,
                                rangeLength = payload.rangeLength,
                                snapshotId = activeSnapshot
                            )
                            val resp = api.reorderPlaylistItems(bearer, pid, req).let { r ->
                                if (r.code() == 404 || r.code() == 405) api.reorderPlaylistTracks(bearer, pid, req) else r
                            }
                            if (!resp.isSuccessful) return resp.toExecFailure("Couldn't reorder tracks in this Spotify playlist.")
                            resp.body()?.snapshotId?.takeIf { it.isNotBlank() }?.let { snap ->
                                liveSnapshots[pid] = snap
                                spotifyDao.updatePlaylistSnapshot(pid, snap, spotifyDao.getPlaylist(pid)?.totalTracks ?: 0, System.currentTimeMillis())
                            }
                            ExecResult(true)
                        }
                        else -> ExecResult(true)
                    }
                }
                SpotifyMutationEntityType.PLAYLIST_FOLLOW -> {
                    val resp = if (payload.action == "ADD") {
                        api.followPlaylist(bearer, mutation.targetId)
                    } else {
                        api.unfollowPlaylist(bearer, mutation.targetId)
                    }
                    if (!resp.isSuccessful) return resp.toExecFailure("Couldn't update playlist follow status.")
                    ExecResult(true)
                }
                SpotifyMutationEntityType.PLAYLIST_COVER_JPEG -> {
                    val b64 = payload.base64Jpeg.orEmpty()
                    if (b64.isBlank()) return ExecResult(true)
                    val body = b64.toRequestBody("image/jpeg".toMediaType())
                    val resp = api.uploadPlaylistCoverImage(bearer, mutation.targetId, body)
                    if (!resp.isSuccessful) return resp.toExecFailure("Couldn't upload cover art to Spotify.")
                    ExecResult(true)
                }
                null -> ExecResult(true)
            }
        } catch (t: Throwable) {
            ExecResult(false, code = 0, userErrorMessage = t.message)
        }
    }

    private suspend fun markEntitySynced(mutation: PendingMutationEntity, payload: SpotifyMutationPayload) {
        when (mutation.entityType) {
            SpotifyMutationEntityType.LIKE.name -> {
                val cleanId = mutation.targetId
                if (payload.action == "ADD") {
                    val existing = syncDao.getTrackLike(mutation.accountId, cleanId)
                    if (existing != null) {
                        syncDao.upsertTrackLike(existing.copy(syncState = SpotifySyncState.SYNCED.name))
                    }
                } else {
                    syncDao.deleteTrackLike(mutation.accountId, cleanId)
                }
            }
            SpotifyMutationEntityType.ARTIST_FOLLOW.name -> {
                if (payload.action == "ADD") {
                    val existing = syncDao.getFollowedArtist(mutation.accountId, mutation.targetId)
                    if (existing != null) {
                        syncDao.upsertFollowedArtist(existing.copy(syncState = SpotifySyncState.SYNCED.name))
                    }
                } else {
                    syncDao.deleteFollowedArtist(mutation.accountId, mutation.targetId)
                }
            }
        }
    }

    private suspend fun rollbackOptimisticState(mutation: PendingMutationEntity, payload: SpotifyMutationPayload) {
        when (mutation.entityType) {
            SpotifyMutationEntityType.LIKE.name -> {
                val cleanId = mutation.targetId
                if (payload.action == "ADD") {
                    syncDao.deleteTrackLike(mutation.accountId, cleanId)
                    spotifyDao.deleteCandidateFromPlaylist(SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID, cleanId)
                } else {
                    syncDao.upsertTrackLike(
                        TrackLikeEntity(
                            accountId = mutation.accountId,
                            trackId = cleanId,
                            addedAt = mutation.createdAt,
                            syncState = SpotifySyncState.SYNCED.name,
                            title = payload.title,
                            artist = payload.artist,
                            album = payload.album,
                            durationMs = payload.durationMs,
                            artworkUrl = payload.artworkUrl
                        )
                    )
                    spotifyDao.upsertLikedCandidateAtTop(
                        SpotifyTrackCandidateEntity(
                            spotifyTrackId = cleanId,
                            playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                            positionInPlaylist = 0,
                            title = payload.title,
                            artist = payload.artist,
                            album = payload.album,
                            durationMs = payload.durationMs,
                            artworkUrl = payload.artworkUrl,
                            matchedLocalTrackId = payload.localTrackId,
                            matchStatus = if (payload.localTrackId != null) "EXACT_LOCAL" else "READY_TO_DOWNLOAD",
                            sourceType = "SPOTIFY",
                            accountId = mutation.accountId
                        )
                    )
                }
            }
            SpotifyMutationEntityType.ARTIST_FOLLOW.name -> {
                if (payload.action == "ADD") {
                    syncDao.deleteFollowedArtist(mutation.accountId, mutation.targetId)
                } else {
                    syncDao.upsertFollowedArtist(
                        FollowedArtistEntity(
                            accountId = mutation.accountId,
                            artistId = mutation.targetId,
                            name = payload.name.orEmpty(),
                            artworkUrl = payload.artworkUrl,
                            syncState = SpotifySyncState.SYNCED.name
                        )
                    )
                }
            }
        }
    }

    // --- Inbound Pull Sync (`snapshot_id` Diffing + Delta Likes + Followed Artists) ---

    suspend fun pullInboundSync(forceFullReconcile: Boolean = false): Result<InboundSyncSummary> =
        withContext(Dispatchers.IO) {
            val accountId = authManager.activeAccountId().orEmpty()
            // Step 1: ALWAYS flush outbound pending mutations first so pulls never overwrite local edits!
            val drainRes = drainPendingMutations(accountId)
            when (drainRes) {
                is MutationDrainOutcome.RateLimited -> {
                    scheduleOutboundWorker(drainRes.retryAfterMs, replaceExisting = true)
                    return@withContext Result.failure(
                        IllegalStateException(
                            RexErrorTranslator.spotifyCooldownNotice(
                                (drainRes.retryAfterMs / 1000L).toInt().coerceAtLeast(1)
                            ).message
                        )
                    )
                }
                is MutationDrainOutcome.HasMore -> {
                    scheduleOutboundWorker(drainRes.nextDelayMs, replaceExisting = true)
                }
                else -> Unit
            }
            val token = authManager.getValidAccessToken().getOrElse {
                return@withContext Result.failure(it)
            }
            val bearer = "Bearer $token"
            val api = authManager.authenticatedWebApi

            return@withContext runCatching {
                // Step 2: Playlists (`snapshot_id` diffing + preserve `isLocallyPinned`)
                val existingLocalPlaylists = spotifyDao.getPlaylistsSnapshotForAccount(accountId)
                    .associateBy { it.spotifyId }
                val pendingCreateIds = syncDao.getPendingMutationsFifo(accountId)
                    .filter { it.entityType == SpotifyMutationEntityType.PLAYLIST_CREATE.name }
                    .map { it.targetId }
                    .toSet()

                val remotePlaylists = mutableListOf<SpotifyPlaylistDto>()
                var plOffset = 0
                while (true) {
                    val resp = api.getUserPlaylists(bearer, limit = 50, offset = plOffset)
                    if (!resp.isSuccessful) error("Playlist pull failed (HTTP ${resp.code()})")
                    val body = resp.body() ?: break
                    remotePlaylists.addAll(body.items)
                    if (body.next == null || body.items.isEmpty()) break
                    plOffset += body.limit
                }

                var tracksFetchedCount = 0
                var skippedCount = 0
                val remoteIds = remotePlaylists.map { it.id }.toSet()

                for (dto in remotePlaylists) {
                    val cached = existingLocalPlaylists[dto.id]
                    val remoteSnap = dto.snapshotId.orEmpty()
                    val ownerId = dto.owner?.id.orEmpty()
                    val isOwned = accountId.isNotBlank() && ownerId.equals(accountId, ignoreCase = true)
                    val isEditable = isPlaylistEditable(ownerId, accountId, dto.collaborative)
                    val preservePinned = cached?.isLocallyPinned ?: false

                    spotifyDao.upsertPlaylist(
                        SpotifyPlaylistEntity(
                            spotifyId = dto.id,
                            name = dto.name.ifBlank { "Untitled Playlist" },
                            description = dto.description.orEmpty(),
                            ownerName = dto.owner?.displayName ?: ownerId,
                            ownerId = ownerId,
                            isCollaborative = dto.collaborative,
                            isPrivate = dto.isPublic == false,
                            isOwnedByUser = isOwned,
                            isEditable = isEditable,
                            snapshotId = remoteSnap,
                            isLocallyPinned = preservePinned,
                            artworkUrl = dto.images.firstOrNull()?.url ?: cached?.artworkUrl,
                            totalTracks = dto.resolvedTotalTracks(),
                            importedTracks = cached?.importedTracks ?: 0,
                            selectedForImport = cached?.selectedForImport ?: false,
                            lastSyncedAtMs = System.currentTimeMillis(),
                            sourceType = "SPOTIFY",
                            accountId = accountId
                        )
                    )

                    val cachedTracksCount = spotifyDao.getCandidatesForPlaylistSnapshot(dto.id).size
                    val unchanged = cached != null &&
                        remoteSnap.isNotBlank() &&
                        cached.snapshotId == remoteSnap &&
                        (cachedTracksCount > 0 || dto.resolvedTotalTracks() == 0)

                    if (unchanged && !forceFullReconcile) {
                        skippedCount++
                        continue
                    }

                    // Snapshot changed (or never fetched): pull tracks via /items with /tracks fallback
                    val tracks = fetchAllPlaylistTracksPaged(bearer, dto.id, accountId)
                    spotifyDao.replaceCandidatesForPlaylist(dto.id, tracks)
                    tracksFetchedCount += tracks.size
                }

                // Remove playlists deleted on Spotify (excluding local PENDING_CREATE placeholders & Liked Songs)
                for ((localId, _) in existingLocalPlaylists) {
                    if (localId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID) continue
                    if (localId in pendingCreateIds) continue
                    if (localId !in remoteIds) {
                        spotifyDao.clearCandidatesForPlaylist(localId)
                        spotifyDao.deletePlaylistById(localId)
                    }
                }

                // Step 3: Liked Songs (delta sync + 24h full reconciliation)
                val now = System.currentTimeMillis()
                val lastFullReconcile = prefsRepo.getSpotifyLastFullLikesReconcileMs()
                val doFullLikesReconcile = forceFullReconcile ||
                    lastFullReconcile == 0L ||
                    (now - lastFullReconcile) >= FULL_LIKES_RECONCILE_INTERVAL_MS
                val syncedLikesCount = syncLikedSongsDelta(bearer, accountId, doFullLikesReconcile)
                if (doFullLikesReconcile) {
                    prefsRepo.setSpotifyLastFullLikesReconcileMs(now)
                }

                // Step 4: Followed Artists reconciliation (cursor-paginated; preserves PENDING_* rows)
                val remoteArtists = fetchAllFollowedArtists(bearer, accountId)
                syncDao.reconcileSyncedFollowedArtists(accountId, remoteArtists)

                prefsRepo.updateSpotifySyncTimestamp(now)
                InboundSyncSummary(
                    playlistsChecked = remotePlaylists.size,
                    playlistsTracksFetched = tracksFetchedCount,
                    playlistsSkippedUnchanged = skippedCount,
                    likesSynced = syncedLikesCount,
                    fullLikesReconcile = doFullLikesReconcile,
                    followedArtistsSynced = remoteArtists.size
                )
            }
        }

    private suspend fun fetchAllPlaylistTracksPaged(
        bearer: String,
        playlistId: String,
        accountId: String
    ): List<SpotifyTrackCandidateEntity> {
        val api = authManager.authenticatedWebApi
        val out = mutableListOf<SpotifyTrackCandidateEntity>()
        var offset = 0
        var pos = 0
        var useItems = true
        while (true) {
            val resp = if (useItems) {
                api.getPlaylistItems(bearer, playlistId, limit = 100, offset = offset)
            } else {
                api.getPlaylistTracks(bearer, playlistId, limit = 100, offset = offset)
            }
            if (useItems && (resp.code() == 404 || resp.code() == 405)) {
                useItems = false
                continue
            }
            if (!resp.isSuccessful) break
            val body = resp.body() ?: break
            for (item in body.items) {
                val t = item.resolvedTrack() ?: continue
                if (t.isLocal || t.name.isBlank()) continue
                val tid = t.id?.takeIf { it.isNotBlank() } ?: continue
                val joinedArtists = t.artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" }
                out.add(
                    SpotifyTrackCandidateEntity(
                        spotifyTrackId = tid,
                        playlistSpotifyId = playlistId,
                        positionInPlaylist = pos++,
                        title = t.name,
                        artist = joinedArtists,
                        album = t.album?.name.orEmpty(),
                        albumArtist = LibraryMetadataEngine.extractPrimaryArtist(joinedArtists),
                        trackNumber = t.trackNumber.coerceAtLeast(0),
                        discNumber = t.discNumber.coerceAtLeast(1),
                        releaseYear = t.album?.releaseDate?.take(4)?.toIntOrNull() ?: 0,
                        durationMs = t.durationMs,
                        artworkUrl = t.album?.images?.firstOrNull()?.url,
                        isrc = t.externalIds?.isrc,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = accountId
                    )
                )
            }
            if (body.next == null || body.items.isEmpty()) break
            offset += body.limit
        }
        return out
    }

    /**
     * Canonical two-way Liked Songs Validation Engine:
     * 1. Flushes pending outbound LIKE mutations first so user taps always push before reconciling.
     * 2. Performs a lightweight 1-call page-0 probe (total + top 50 IDs/order + local duplicate scan).
     * 3. Whenever count, ordering, duplicates, or cross-account rows drift (or forceFull=true), pages
     *    Spotify's full `/v1/me/tracks` list and atomically replaces BOTH `track_likes` and
     *    `spotify_track_candidates` (`__liked_songs__`) in exact `added_at` descending order, while
     *    preserving any still-pending local adds/removes.
     */
    @Volatile
    private var lastLikedValidatedAtMs = 0L

    suspend fun validateAndSyncLikedSongs(forceFull: Boolean = false): Result<LikedValidationResult> =
        withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            if (SpotifyRateLimitInterceptor.activeCooldownSeconds(now) > 0) {
                return@withContext Result.success(
                    LikedValidationResult(remoteTotal = -1, localCanonicalCount = -1, reconciled = false, duplicatesRemoved = 0)
                )
            }
            if (!forceFull && lastLikedValidatedAtMs > 0L && (now - lastLikedValidatedAtMs) in 0L until 300_000L) {
                return@withContext Result.success(
                    LikedValidationResult(remoteTotal = -1, localCanonicalCount = -1, reconciled = false, duplicatesRemoved = 0)
                )
            }
            if (!likedValidationMutex.tryLock()) {
                return@withContext Result.success(
                    LikedValidationResult(remoteTotal = -1, localCanonicalCount = -1, reconciled = false, duplicatesRemoved = 0)
                )
            }
            try {
                lastLikedValidatedAtMs = now
                val accountId = authManager.activeAccountId().orEmpty()
                drainPendingMutations(accountId)
                val token = authManager.getValidAccessToken().getOrElse {
                    return@withContext Result.failure(it)
                }
                val bearer = "Bearer $token"
                val api = authManager.authenticatedWebApi

                val localRaw = spotifyDao.getCandidatesForPlaylistSnapshot(
                    SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
                )
                val dedupedLocal = localRaw.distinctBy { it.spotifyTrackId }
                val duplicatesCount = (localRaw.size - dedupedLocal.size).coerceAtLeast(0)
                val hasCrossAccountRows = accountId.isNotBlank() && localRaw.any {
                    it.accountId.isNotBlank() && it.accountId != accountId
                }

                val headResp = api.getSavedTracks(bearer, limit = 50, offset = 0)
                if (!headResp.isSuccessful) {
                    return@withContext Result.failure(
                        IllegalStateException("Spotify liked sync check failed (HTTP ${headResp.code()})")
                    )
                }
                val headBody = headResp.body()
                    ?: return@withContext Result.failure(IllegalStateException("Empty liked tracks response"))

                val remoteTotal = headBody.total
                val remoteHeadIds = headBody.items.mapNotNull { entry ->
                    entry.resolvedTrack()?.takeIf { !it.isLocal }?.id?.takeIf { it.isNotBlank() }
                }
                val localHeadIds = dedupedLocal.take(remoteHeadIds.size).map { it.spotifyTrackId }

                val pendingLikes = syncDao.getTrackLikesSnapshot(accountId)
                val hasPendingLocalLikes = pendingLikes.any { it.syncState != SpotifySyncState.SYNCED.name }
                val needsReconcile = forceFull ||
                    duplicatesCount > 0 ||
                    hasCrossAccountRows ||
                    remoteTotal != dedupedLocal.size ||
                    remoteHeadIds != localHeadIds

                if (!needsReconcile && !hasPendingLocalLikes) {
                    return@withContext Result.success(
                        LikedValidationResult(
                            remoteTotal = remoteTotal,
                            localCanonicalCount = dedupedLocal.size,
                            reconciled = false,
                            duplicatesRemoved = 0
                        )
                    )
                }

                val pendingAdds = pendingLikes
                    .filter { it.syncState == SpotifySyncState.PENDING_ADD.name }
                    .sortedByDescending { it.addedAt }
                val pendingRemoveIds = pendingLikes
                    .filter { it.syncState == SpotifySyncState.PENDING_REMOVE.name }
                    .map { it.trackId }
                    .toSet()
                val pendingAddIds = pendingAdds.map { it.trackId }.toSet()

                val remoteRows = mutableListOf<Triple<Long, TrackLikeEntity, SpotifyTrackCandidateEntity>>()
                val seenRemoteIds = HashSet<String>()
                var pageBody = headBody
                var offset = 0
                while (true) {
                    for (entry in pageBody.items) {
                        val t = entry.resolvedTrack() ?: continue
                        if (t.isLocal || t.name.isBlank()) continue
                        val tid = t.id?.takeIf { it.isNotBlank() } ?: continue
                        if (!seenRemoteIds.add(tid)) continue
                        val addedMs = parseIsoTimestampMs(entry.addedAt) ?: 0L
                        val joinedArtists = t.artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" }
                        val art = t.album?.images?.firstOrNull()?.url
                        remoteRows.add(
                            Triple(
                                addedMs,
                                TrackLikeEntity(
                                    accountId = accountId,
                                    trackId = tid,
                                    addedAt = addedMs,
                                    syncState = SpotifySyncState.SYNCED.name,
                                    title = t.name,
                                    artist = joinedArtists,
                                    album = t.album?.name.orEmpty(),
                                    durationMs = t.durationMs,
                                    artworkUrl = art
                                ),
                                SpotifyTrackCandidateEntity(
                                    spotifyTrackId = tid,
                                    playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                                    positionInPlaylist = 0,
                                    title = t.name,
                                    artist = joinedArtists,
                                    album = t.album?.name.orEmpty(),
                                    albumArtist = LibraryMetadataEngine.extractPrimaryArtist(joinedArtists),
                                    trackNumber = t.trackNumber.coerceAtLeast(0),
                                    discNumber = t.discNumber.coerceAtLeast(1),
                                    releaseYear = t.album?.releaseDate?.take(4)?.toIntOrNull() ?: 0,
                                    durationMs = t.durationMs,
                                    artworkUrl = art,
                                    isrc = t.externalIds?.isrc,
                                    matchStatus = "READY_TO_DOWNLOAD",
                                    sourceType = "SPOTIFY",
                                    accountId = accountId
                                )
                            )
                        )
                    }
                    if (pageBody.next == null || pageBody.items.isEmpty()) break
                    val step = pageBody.limit.takeIf { it > 0 } ?: pageBody.items.size
                    if (step <= 0) break
                    offset += step
                    val nextResp = api.getSavedTracks(bearer, limit = 50, offset = offset)
                    if (!nextResp.isSuccessful) {
                        // Do NOT truncate local cache on a partial/429 mid-page failure
                        return@withContext Result.failure(
                            IllegalStateException("Liked sync paused (HTTP ${nextResp.code()})")
                        )
                    }
                    pageBody = nextResp.body() ?: break
                }

                // Preserve Spotify's newest-first ordering (break ties by original order)
                val orderedRemote = remoteRows.sortedByDescending { it.first }
                val syncedLikeEntities = orderedRemote
                    .map { it.second }
                    .filter { it.trackId !in pendingRemoveIds && it.trackId !in pendingAddIds }
                if (syncedLikeEntities.isNotEmpty()) {
                    syncDao.upsertTrackLikes(syncedLikeEntities)
                }
                val existingSyncedLikes = syncDao.getTrackLikesSnapshot(accountId)
                    .filter { it.syncState == SpotifySyncState.SYNCED.name }
                for (existing in existingSyncedLikes) {
                    if (existing.trackId !in seenRemoteIds && existing.trackId !in pendingAddIds && existing.trackId !in pendingRemoveIds) {
                        syncDao.deleteTrackLike(accountId, existing.trackId)
                    }
                }

                val canonicalCandidates = buildList {
                    for (pa in pendingAdds) {
                        add(
                            SpotifyTrackCandidateEntity(
                                spotifyTrackId = pa.trackId,
                                playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                                positionInPlaylist = 0,
                                title = pa.title,
                                artist = pa.artist,
                                album = pa.album,
                                durationMs = pa.durationMs,
                                artworkUrl = pa.artworkUrl,
                                matchStatus = "READY_TO_DOWNLOAD",
                                sourceType = "SPOTIFY",
                                accountId = accountId
                            )
                        )
                    }
                    for ((_, _, cand) in orderedRemote) {
                        if (cand.spotifyTrackId in pendingRemoveIds || cand.spotifyTrackId in pendingAddIds) continue
                        add(cand)
                    }
                }

                spotifyDao.replaceLikedSongsForAccount(
                    accountId = accountId,
                    candidates = canonicalCandidates,
                    syncedAtMs = System.currentTimeMillis()
                )
                val finalSize = canonicalCandidates.distinctBy { it.spotifyTrackId }.size
                Result.success(
                    LikedValidationResult(
                        remoteTotal = remoteTotal,
                        localCanonicalCount = finalSize,
                        reconciled = true,
                        duplicatesRemoved = duplicatesCount
                    )
                )
            } catch (t: Throwable) {
                Result.failure(t)
            } finally {
                likedValidationMutex.unlock()
            }
        }

    private suspend fun syncLikedSongsDelta(
        bearer: String,
        accountId: String,
        fullReconcile: Boolean
    ): Int {
        val api = authManager.authenticatedWebApi
        val existingSyncedPairs = syncDao.getTrackLikesSnapshot(accountId)
            .filter { it.syncState == SpotifySyncState.SYNCED.name }
            .associate { it.trackId to it.addedAt }
        val pendingIds = syncDao.getTrackLikesSnapshot(accountId)
            .filter { it.syncState != SpotifySyncState.SYNCED.name }
            .map { it.trackId }
            .toSet()

        val seenRemoteIds = HashSet<String>()
        val upserts = mutableListOf<TrackLikeEntity>()
        val remoteCandidates = mutableListOf<SpotifyTrackCandidateEntity>()
        var offset = 0
        var stopEarly = false

        while (!stopEarly) {
            val resp = api.getSavedTracks(bearer, limit = 50, offset = offset)
            if (!resp.isSuccessful) break
            val body = resp.body() ?: break
            if (body.items.isEmpty()) break

            for (entry in body.items) {
                val t = entry.resolvedTrack() ?: continue
                if (t.isLocal) continue
                val tid = t.id?.takeIf { it.isNotBlank() } ?: continue
                val addedMs = parseIsoTimestampMs(entry.addedAt) ?: 0L
                val joinedArtists = t.artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" }
                val art = t.album?.images?.firstOrNull()?.url
                seenRemoteIds.add(tid)

                if (tid !in pendingIds && fullReconcile) {
                    remoteCandidates.add(
                        SpotifyTrackCandidateEntity(
                            spotifyTrackId = tid,
                            playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                            positionInPlaylist = remoteCandidates.size,
                            title = t.name,
                            artist = joinedArtists,
                            album = t.album?.name.orEmpty(),
                            albumArtist = LibraryMetadataEngine.extractPrimaryArtist(joinedArtists),
                            trackNumber = t.trackNumber.coerceAtLeast(0),
                            discNumber = t.discNumber.coerceAtLeast(1),
                            releaseYear = t.album?.releaseDate?.take(4)?.toIntOrNull() ?: 0,
                            durationMs = t.durationMs,
                            artworkUrl = art,
                            isrc = t.externalIds?.isrc,
                            matchStatus = "READY_TO_DOWNLOAD",
                            sourceType = "SPOTIFY",
                            accountId = accountId
                        )
                    )
                }

                if (!fullReconcile && existingSyncedPairs[tid] == addedMs && addedMs > 0L) {
                    stopEarly = true
                    break
                }
                if (tid in pendingIds) continue
                upserts.add(
                    TrackLikeEntity(
                        accountId = accountId,
                        trackId = tid,
                        addedAt = addedMs,
                        syncState = SpotifySyncState.SYNCED.name,
                        title = t.name,
                        artist = joinedArtists,
                        album = t.album?.name.orEmpty(),
                        durationMs = t.durationMs,
                        artworkUrl = art
                    )
                )
            }
            if (body.next == null) break
            val step = body.limit.takeIf { it > 0 } ?: body.items.size
            if (step <= 0) break
            offset += step
        }

        if (upserts.isNotEmpty()) {
            syncDao.upsertTrackLikes(upserts)
        }
        if (fullReconcile) {
            if (seenRemoteIds.isEmpty()) {
                syncDao.deleteAllSyncedLikes(accountId)
            } else {
                val existingSyncedIds = existingSyncedPairs.keys
                for (id in existingSyncedIds) {
                    if (id !in seenRemoteIds && id !in pendingIds) {
                        syncDao.deleteTrackLike(accountId, id)
                    }
                }
            }
            val pendingAdds = syncDao.getTrackLikesSnapshot(accountId)
                .filter { it.syncState == SpotifySyncState.PENDING_ADD.name }
                .sortedByDescending { it.addedAt }
                .map { pa ->
                    SpotifyTrackCandidateEntity(
                        spotifyTrackId = pa.trackId,
                        playlistSpotifyId = SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID,
                        positionInPlaylist = 0,
                        title = pa.title,
                        artist = pa.artist,
                        album = pa.album,
                        durationMs = pa.durationMs,
                        artworkUrl = pa.artworkUrl,
                        matchStatus = "READY_TO_DOWNLOAD",
                        sourceType = "SPOTIFY",
                        accountId = accountId
                    )
                }
            spotifyDao.replaceLikedSongsForAccount(
                accountId = accountId,
                candidates = pendingAdds + remoteCandidates,
                syncedAtMs = System.currentTimeMillis()
            )
        }
        return upserts.size
    }

    private suspend fun fetchAllFollowedArtists(
        bearer: String,
        accountId: String
    ): List<FollowedArtistEntity> {
        val api = authManager.authenticatedWebApi
        val out = mutableListOf<FollowedArtistEntity>()
        var after: String? = null
        repeat(6) {
            val resp = api.getFollowedArtists(bearer, type = "artist", limit = 50, after = after)
            if (!resp.isSuccessful) return out
            val artistsObj = resp.body()?.get("artists") as? JsonObject ?: return out
            val items = artistsObj["items"] as? JsonArray ?: return out
            if (items.isEmpty()) return out
            items.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@forEach
                val name = obj["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val art = (obj["images"] as? JsonArray)
                    ?.firstOrNull()?.let { (it as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull }
                out.add(
                    FollowedArtistEntity(
                        accountId = accountId,
                        artistId = id,
                        name = name,
                        artworkUrl = art,
                        syncState = SpotifySyncState.SYNCED.name
                    )
                )
            }
            val nextCursor = (artistsObj["cursors"] as? JsonObject)?.get("after")?.jsonPrimitive?.contentOrNull
            if (nextCursor.isNullOrBlank() || nextCursor == after) return out
            after = nextCursor
        }
        return out
    }

    // --- Spotify Connect Playback & Queue Sync (gracefully ignores 403/404) ---

    suspend fun getConnectPlayerState(): SpotifyPlayerStateDto? = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext null
        runCatching {
            val resp = authManager.authenticatedWebApi.getPlayerState("Bearer $token")
            if (resp.code() == 200) resp.body() else null
        }.getOrNull()
    }

    suspend fun getConnectDevices(): List<SpotifyDeviceDto> = withContext(Dispatchers.IO) {
        val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext emptyList()
        runCatching {
            val resp = authManager.authenticatedWebApi.getPlayerDevices("Bearer $token")
            if (resp.isSuccessful) resp.body()?.devices.orEmpty() else emptyList()
        }.getOrDefault(emptyList())
    }

    suspend fun connectPlay(trackUri: String? = null, deviceId: String? = null): Boolean =
        safeConnectCall { bearer ->
            val body = trackUri?.takeIf { it.startsWith("spotify:") && !it.startsWith("spotify:local:") }?.let {
                buildJsonObject {
                    put("uris", kotlinx.serialization.json.JsonArray(listOf(kotlinx.serialization.json.JsonPrimitive(it))))
                }
            }
            authManager.authenticatedWebApi.connectPlay(bearer, deviceId, body)
        }

    suspend fun connectPause(deviceId: String? = null): Boolean =
        safeConnectCall { bearer -> authManager.authenticatedWebApi.connectPause(bearer, deviceId) }

    suspend fun connectNext(deviceId: String? = null): Boolean =
        safeConnectCall { bearer -> authManager.authenticatedWebApi.connectNext(bearer, deviceId) }

    suspend fun connectPrevious(deviceId: String? = null): Boolean =
        safeConnectCall { bearer -> authManager.authenticatedWebApi.connectPrevious(bearer, deviceId) }

    suspend fun connectSeek(positionMs: Long, deviceId: String? = null): Boolean =
        safeConnectCall { bearer -> authManager.authenticatedWebApi.connectSeek(bearer, positionMs.coerceAtLeast(0L), deviceId) }

    suspend fun connectShuffle(enabled: Boolean, deviceId: String? = null): Boolean =
        safeConnectCall { bearer -> authManager.authenticatedWebApi.connectShuffle(bearer, enabled, deviceId) }

    suspend fun connectRepeat(mode: String, deviceId: String? = null): Boolean =
        safeConnectCall { bearer -> authManager.authenticatedWebApi.connectRepeat(bearer, mode, deviceId) }

    suspend fun connectVolume(volumePercent: Int, deviceId: String? = null): Boolean =
        safeConnectCall { bearer -> authManager.authenticatedWebApi.connectVolume(bearer, volumePercent.coerceIn(0, 100), deviceId) }

    suspend fun connectAddToQueue(trackUri: String, deviceId: String? = null): Boolean {
        if (!trackUri.startsWith("spotify:track:") || trackUri.startsWith("spotify:local:")) return false
        return safeConnectCall { bearer -> authManager.authenticatedWebApi.connectAddToQueue(bearer, trackUri, deviceId) }
    }

    private suspend fun safeConnectCall(call: suspend (bearer: String) -> Response<Unit>): Boolean =
        withContext(Dispatchers.IO) {
            val token = authManager.getValidAccessToken().getOrNull() ?: return@withContext false
            runCatching {
                val resp = call("Bearer $token")
                resp.isSuccessful || resp.code() == 204
            }.getOrDefault(false) // Gracefully ignores 403 Premium Required & 404 No Active Device
        }

    private fun <T> Response<T>.toExecFailure(defaultMsg: String): ExecResult = ExecResult(
        isSuccess = false,
        code = code(),
        retryAfterHeader = headers()["Retry-After"],
        userErrorMessage = when (code()) {
            403 -> "$defaultMsg (Permission required or playlist is read-only.)"
            404 -> "$defaultMsg (Item no longer available on Spotify.)"
            else -> defaultMsg
        }
    )

    private fun parseIsoTimestampMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
    }

    companion object {
        const val LIBRARY_BATCH_LIMIT = 50
        const val PLAYLIST_BATCH_LIMIT = 100
        const val MAX_COVER_JPEG_BYTES = 256 * 1024
        const val FULL_LIKES_RECONCILE_INTERVAL_MS = 24L * 60L * 60L * 1000L

        fun isSyncableSpotifyId(rawId: String): Boolean {
            val id = rawId.trim()
            if (id.isBlank()) return false
            if (id.startsWith("spotify:local:", ignoreCase = true)) return false
            if (id.startsWith("dz_") || id.startsWith("it_") || id.startsWith("local_")) return false
            return true
        }

        fun filterRemoteTrackUris(rawUris: List<String>): List<String> = rawUris
            .map { it.trim() }
            .filter { uri ->
                uri.isNotBlank() &&
                    !uri.startsWith("spotify:local:", ignoreCase = true) &&
                    !uri.startsWith("spotify:track:dz_") &&
                    !uri.startsWith("spotify:track:it_")
            }
            .map { uri -> if (uri.startsWith("spotify:")) uri else "spotify:track:$uri" }
            .distinct()

        fun isPlaylistEditable(
            ownerId: String,
            currentUserId: String,
            collaborative: Boolean
        ): Boolean = collaborative || (currentUserId.isNotBlank() && ownerId.equals(currentUserId, ignoreCase = true))

        fun parseRetryAfterMs(retryAfterHeader: String?): Long {
            val sec = retryAfterHeader?.trim()?.toLongOrNull()
            return if (sec != null && sec > 0L) (sec.coerceAtMost(120L) * 1000L) else 15_000L
        }
    }
}
