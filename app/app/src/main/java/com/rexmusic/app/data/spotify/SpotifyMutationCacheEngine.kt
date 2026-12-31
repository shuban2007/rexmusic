package com.rexmusic.app.data.spotify

import kotlinx.serialization.json.Json

/**
 * Validation, compaction, and chunked drip-sync planning engine for cached Spotify mutations.
 *
 * Goals:
 * - Safely cache likes, unlikes, artist follows, album saves, and playlist edits locally while
 *   Spotify is offline or rate-limited (`HTTP 429`).
 * - Validate every queued entry before replay so malformed rows never poison or stall FIFO order.
 * - Compact redundant toggles (`LIKE ADD -> REMOVE -> ADD` => single `ADD`; `ADD -> REMOVE` => drop)
 *   and duplicate playlist URIs to slash unnecessary API calls when the lockout lifts.
 * - Trickle cached actions in gentle chunks ([DEFAULT_CHUNK_SIZE] per run with inter-item spacing
 *   and [INTER_CHUNK_DELAY_MS] between chunks) so Spotify doesn't immediately re-trigger rate limits.
 */
object SpotifyMutationCacheEngine {

    const val DEFAULT_CHUNK_SIZE = 3
    const val INTER_ITEM_SPACING_MS = 1_100L
    const val INTER_CHUNK_DELAY_MS = 25_000L
    const val POST_COOLDOWN_BUFFER_MS = 5_000L

    private val SPOTIFY_ID_REGEX = Regex("""^[A-Za-z0-9_-]{4,64}$""")

    sealed interface ValidationResult {
        data class Valid(val payload: SpotifyMutationPayload) : ValidationResult
        data class Invalid(val reason: String) : ValidationResult
    }

    data class CompactionResult(
        val toExecute: List<PendingMutationEntity>,
        val supersededIdsToMarkDone: List<Long>
    )

    sealed interface ChunkPlan {
        data class PausedRateLimit(val waitMs: Long, val pendingCount: Int) : ChunkPlan
        data class ExecuteChunk(
            val items: List<PendingMutationEntity>,
            val remainingAfterChunk: Int,
            val nextChunkDelayMs: Long
        ) : ChunkPlan
        data object Empty : ChunkPlan
    }

    data class CacheStatusSummary(
        val pendingCount: Int,
        val isPausedByRateLimit: Boolean,
        val remainingCooldownSec: Int,
        val message: String
    )

    fun validateMutation(
        entity: PendingMutationEntity,
        json: Json
    ): ValidationResult {
        val type = runCatching { SpotifyMutationEntityType.valueOf(entity.entityType) }.getOrNull()
            ?: return ValidationResult.Invalid("Unknown mutation type: ${entity.entityType}")
        if (entity.targetId.isBlank()) {
            return ValidationResult.Invalid("Missing targetId for ${type.name}")
        }
        val payload = runCatching {
            json.decodeFromString<SpotifyMutationPayload>(entity.payloadJson)
        }.getOrNull() ?: return ValidationResult.Invalid("Corrupted mutation payload JSON")

        return when (type) {
            SpotifyMutationEntityType.LIKE,
            SpotifyMutationEntityType.ALBUM_SAVE,
            SpotifyMutationEntityType.ARTIST_FOLLOW -> {
                if (payload.action != "ADD" && payload.action != "REMOVE") {
                    ValidationResult.Invalid("Unsupported action '${payload.action}' for ${type.name}")
                } else {
                    val cleanIds = payload.ids.map { it.substringAfterLast(':').trim() }
                        .filter { SPOTIFY_ID_REGEX.matches(it) }
                    if (cleanIds.isEmpty()) {
                        ValidationResult.Invalid("No valid Spotify IDs for ${type.name}")
                    } else {
                        ValidationResult.Valid(payload.copy(ids = cleanIds.distinct()))
                    }
                }
            }
            SpotifyMutationEntityType.PLAYLIST_TRACKS -> {
                when (payload.action) {
                    "ADD", "REMOVE" -> {
                        val validUris = payload.uris
                            .map { it.trim() }
                            .filter { it.startsWith("spotify:track:") || it.startsWith("spotify:episode:") }
                            .distinct()
                        if (validUris.isEmpty()) {
                            ValidationResult.Invalid("No valid Spotify track/episode URIs to sync")
                        } else {
                            ValidationResult.Valid(payload.copy(uris = validUris))
                        }
                    }
                    "REORDER" -> ValidationResult.Valid(payload)
                    else -> ValidationResult.Invalid("Unsupported playlist track action '${payload.action}'")
                }
            }
            SpotifyMutationEntityType.PLAYLIST_FOLLOW -> {
                if (payload.action != "ADD" && payload.action != "REMOVE") {
                    ValidationResult.Invalid("Unsupported playlist follow action '${payload.action}'")
                } else {
                    ValidationResult.Valid(payload)
                }
            }
            SpotifyMutationEntityType.PLAYLIST_CREATE,
            SpotifyMutationEntityType.PLAYLIST_META,
            SpotifyMutationEntityType.PLAYLIST_COVER_JPEG -> ValidationResult.Valid(payload)
        }
    }

    /**
     * Compacts redundant toggle mutations for the same `(accountId, entityType, targetId)` in FIFO order:
     * - For toggleable types (`LIKE`, `ALBUM_SAVE`, `ARTIST_FOLLOW`, `PLAYLIST_FOLLOW`), only the latest
     *   state for that target matters — earlier toggles are superseded and marked DONE without wasting API calls.
     * - Preserves strict chronological ordering for playlist creation, metadata, covers, and track edits.
     */
    fun compactMutations(
        queue: List<PendingMutationEntity>,
        json: Json
    ): CompactionResult {
        if (queue.size <= 1) return CompactionResult(toExecute = queue, supersededIdsToMarkDone = emptyList())

        val toggleableTypes = setOf(
            SpotifyMutationEntityType.LIKE.name,
            SpotifyMutationEntityType.ALBUM_SAVE.name,
            SpotifyMutationEntityType.ARTIST_FOLLOW.name,
            SpotifyMutationEntityType.PLAYLIST_FOLLOW.name
        )

        val latestToggleId = HashMap<String, Long>()
        for (item in queue) {
            if (item.entityType in toggleableTypes && item.id > 0L) {
                val key = "${item.accountId}|${item.entityType}|${item.targetId}"
                latestToggleId[key] = item.id
            }
        }

        val latestMetaId = HashMap<String, Long>()
        for (item in queue) {
            if (item.entityType == SpotifyMutationEntityType.PLAYLIST_META.name && item.id > 0L) {
                val key = "${item.accountId}|${item.entityType}|${item.targetId}"
                latestMetaId[key] = item.id
            }
        }

        val keep = mutableListOf<PendingMutationEntity>()
        val superseded = mutableListOf<Long>()

        for (item in queue) {
            val key = "${item.accountId}|${item.entityType}|${item.targetId}"
            val isSupersededToggle = item.entityType in toggleableTypes &&
                item.id > 0L &&
                latestToggleId[key] != null &&
                latestToggleId[key] != item.id
            val isSupersededMeta = item.entityType == SpotifyMutationEntityType.PLAYLIST_META.name &&
                item.id > 0L &&
                latestMetaId[key] != null &&
                latestMetaId[key] != item.id

            if (isSupersededToggle || isSupersededMeta) {
                superseded.add(item.id)
                continue
            }

            // If we have an ADD followed by REMOVE of identical track URI in same playlist without intermediate edits,
            // keep the latest valid payload (and validate/dedup handles URIs cleanly).
            if (item.entityType == SpotifyMutationEntityType.PLAYLIST_TRACKS.name) {
                val v = validateMutation(item, json)
                if (v is ValidationResult.Valid && (v.payload.action == "ADD" || v.payload.action == "REMOVE")) {
                    val lastSame = keep.indexOfLast {
                        it.accountId == item.accountId &&
                            it.entityType == item.entityType &&
                            it.targetId == item.targetId
                    }
                    if (lastSame >= 0) {
                        val prevValid = validateMutation(keep[lastSame], json)
                        if (prevValid is ValidationResult.Valid &&
                            prevValid.payload.action != "REORDER" &&
                            v.payload.uris.size == 1 &&
                            prevValid.payload.uris == v.payload.uris &&
                            prevValid.payload.action != v.payload.action
                        ) {
                            // Exact cancel-out (e.g., added then immediately removed before sync ran)
                            if (keep[lastSame].id > 0L) superseded.add(keep[lastSame].id)
                            if (item.id > 0L) superseded.add(item.id)
                            keep.removeAt(lastSame)
                            continue
                        }
                    }
                }
            }

            keep.add(item)
        }
        return CompactionResult(toExecute = keep, supersededIdsToMarkDone = superseded)
    }

    fun planNextChunk(
        compactedQueue: List<PendingMutationEntity>,
        maxBatchSize: Int = DEFAULT_CHUNK_SIZE,
        nowMs: Long = System.currentTimeMillis(),
        rateLimitedUntilMs: Long = 0L
    ): ChunkPlan {
        if (compactedQueue.isEmpty()) return ChunkPlan.Empty
        if (rateLimitedUntilMs > nowMs) {
            val waitMs = (rateLimitedUntilMs - nowMs) + POST_COOLDOWN_BUFFER_MS
            return ChunkPlan.PausedRateLimit(waitMs = waitMs, pendingCount = compactedQueue.size)
        }
        val cap = maxBatchSize.coerceIn(1, 5)
        val batch = compactedQueue.take(cap)
        val remaining = (compactedQueue.size - batch.size).coerceAtLeast(0)
        return ChunkPlan.ExecuteChunk(
            items = batch,
            remainingAfterChunk = remaining,
            nextChunkDelayMs = INTER_CHUNK_DELAY_MS
        )
    }

    fun buildCacheStatus(
        pendingCount: Int,
        remainingCooldownSec: Int
    ): CacheStatusSummary {
        val paused = remainingCooldownSec > 0
        val waitLabel = if (paused) SpotifyRateLimitInterceptor.formatDuration(remainingCooldownSec) else ""
        val message = when {
            paused && pendingCount > 0 ->
                "Spotify sync is temporarily paused by Spotify's rate limit (resumes in ~$waitLabel). Keep using RexMusic normally — your $pendingCount cached change${if (pendingCount == 1) "" else "s"} will sync in small batches in the background."
            paused ->
                "Spotify sync is temporarily unavailable because of Spotify's rate limit (~$waitLabel). Keep using RexMusic normally — search uses Deezer and your likes/playlists will sync automatically in the background."
            pendingCount > 0 ->
                "$pendingCount Spotify change${if (pendingCount == 1) "" else "s"} cached locally — syncing gently in the background in small batches."
            else -> "Spotify sync is healthy."
        }
        return CacheStatusSummary(
            pendingCount = pendingCount,
            isPausedByRateLimit = paused,
            remainingCooldownSec = remainingCooldownSec,
            message = message
        )
    }
}
