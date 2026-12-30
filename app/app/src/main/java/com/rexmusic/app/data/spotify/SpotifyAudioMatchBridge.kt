package com.rexmusic.app.data.spotify

import com.rexmusic.app.data.downloader.YtDlpSearchCandidate
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * High-speed validated Spotify-to-InnerTube playback bridge:
 * - Keeps ALL metadata, playlists, library collections, likes/unlikes & follows on Spotify.
 * - Tier 1 (Primary, ~150-350ms): Direct anonymous InnerTube HTTP search (`searchSongsFastForMatching`)
 *   using a warm IPv4-first keep-alive pool, strictly validated by [SpotifyMatchValidationEngine].
 * - Tier 2 (Fallback, user taps only): In-app `yt-dlp` (`ytsearch6:`) validated by the exact same
 *   [SpotifyMatchValidationEngine] when InnerTube returns no accepted studio match.
 * - Bounded persistent LRU disk cache (`sp_v5:`), single-flight in-flight deduplication, and
 *   debounced HTTP-only on-screen + queue lookahead `videoId` pre-caching (NEVER spawns `yt-dlp`).
 */
@Singleton
class SpotifyAudioMatchBridge @Inject constructor(
    private val youtubeOnlineRepo: YouTubeMusicOnlineRepository
) {
    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cacheLock = Any()
    private val lruCache = LinkedHashMap<String, String>(256, 0.75f, true)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Result<String>>>()
    private val prefetchAttemptedKeys = ConcurrentHashMap.newKeySet<String>()
    private val prefetchSemaphore = Semaphore(MAX_CONCURRENT_PREFETCH)
    private val hydratedOnce = AtomicBoolean(false)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var diskCacheDir: File? = null

    @Volatile
    private var flushJob: Job? = null

    @Volatile
    private var screenPrefetchJob: Job? = null

    @Volatile
    private var queuePrefetchJob: Job? = null

    @Volatile
    private var activeScreenScopeKey: String = ""

    @Volatile
    private var ytDlpCandidateSearcher: (suspend (query: String, limit: Int) -> List<YtDlpSearchCandidate>)? = null

    fun registerYtDlpCandidateSearcher(
        searcher: suspend (query: String, limit: Int) -> List<YtDlpSearchCandidate>
    ) {
        this.ytDlpCandidateSearcher = searcher
    }

    fun attachDiskCacheDir(dir: File) {
        diskCacheDir = dir
    }

    suspend fun hydrateDiskCacheIfAvailable() = withContext(Dispatchers.IO) {
        if (!hydratedOnce.compareAndSet(false, true)) return@withContext
        val file = diskCacheFile() ?: return@withContext
        if (!file.exists() || file.length() <= 0L) return@withContext
        runCatching {
            val obj = json.parseToJsonElement(file.readText()).jsonObject
            synchronized(cacheLock) {
                for ((key, value) in obj) {
                    val vid = value.jsonPrimitive.contentOrNull?.trim().orEmpty()
                    if (key.isNotBlank() && isCurrentCacheKeyVersion(key) && vid.isNotBlank()) {
                        lruCache[key] = vid
                    }
                }
                trimCacheLocked()
            }
        }
    }

    fun getCachedVideoId(track: Track): String? {
        val cacheKey = buildCacheKey(track)
        return synchronized(cacheLock) { lruCache[cacheKey] }
    }

    fun cachedEntryCount(): Int = synchronized(cacheLock) { lruCache.size }

    suspend fun resolveAudioVideoIdForSpotifyTrack(track: Track): Result<String> =
        withContext(Dispatchers.IO) {
            val cacheKey = buildCacheKey(track)
            synchronized(cacheLock) { lruCache[cacheKey] }?.let { return@withContext Result.success(it) }

            // Coalesce with any in-flight prefetch or concurrent tap for the exact same track
            val existing = inFlight[cacheKey]
            if (existing != null) {
                val sharedResult = existing.await()
                if (sharedResult.isSuccess) return@withContext sharedResult
                // If an earlier lightweight HTTP-only prefetch failed, fall through to full resolution
                synchronized(cacheLock) { lruCache[cacheKey] }?.let { return@withContext Result.success(it) }
            }

            val deferred = CompletableDeferred<Result<String>>()
            val raced = inFlight.putIfAbsent(cacheKey, deferred)
            if (raced != null) {
                val waited = raced.await()
                if (waited.isSuccess) return@withContext waited
            }

            val owning = raced == null
            try {
                val resolved = resolveUncachedInternal(track, isPrefetch = false)
                resolved.onSuccess { vid -> storeCachedVideoId(cacheKey, vid) }
                if (owning) deferred.complete(resolved)
                resolved
            } catch (t: Throwable) {
                val failure = Result.failure<String>(t)
                if (owning) deferred.complete(failure)
                failure
            } finally {
                if (owning) inFlight.remove(cacheKey, deferred)
            }
        }

    /**
     * Bounded, debounced on-screen `videoId` pre-caching strictly over anonymous InnerTube HTTP.
     * - Cancels stale screen batches when the user navigates or keeps scrolling.
     * - Never invokes `yt-dlp` subprocesses.
     * - Caps concurrency to [MAX_CONCURRENT_PREFETCH] and batch size to [MAX_PREFETCH_ON_SCREEN].
     */
    fun prefetchVisibleTracksDebounced(
        tracks: List<Track>,
        scopeKey: String,
        debounceMs: Long = PREFETCH_DEBOUNCE_MS,
        maxCount: Int = MAX_PREFETCH_ON_SCREEN
    ) {
        if (tracks.isEmpty()) return
        val candidates = selectPrefetchCandidates(tracks, maxCount)
        if (candidates.isEmpty()) return

        activeScreenScopeKey = scopeKey
        screenPrefetchJob?.cancel()
        screenPrefetchJob = bridgeScope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            if (activeScreenScopeKey != scopeKey) return@launch
            for ((cacheKey, track) in candidates) {
                if (activeScreenScopeKey != scopeKey) break
                launchPrefetchSingle(cacheKey, track)
            }
        }
    }

    /**
     * Independent queue lookahead for the next 1-2 upcoming Spotify tracks so track switches
     * and gapless transitions already have verified `videoId`s cached before ending.
     */
    fun prefetchQueueLookahead(
        upcomingTracks: List<Track>,
        maxCount: Int = MAX_PREFETCH_QUEUE
    ) {
        if (upcomingTracks.isEmpty()) return
        val candidates = selectPrefetchCandidates(upcomingTracks, maxCount)
        if (candidates.isEmpty()) return

        queuePrefetchJob?.cancel()
        queuePrefetchJob = bridgeScope.launch {
            for ((cacheKey, track) in candidates) {
                launchPrefetchSingle(cacheKey, track)
            }
        }
    }

    private fun selectPrefetchCandidates(tracks: List<Track>, maxCount: Int): List<Pair<String, Track>> {
        val out = ArrayList<Pair<String, Track>>(maxCount.coerceAtLeast(1))
        val seenKeys = HashSet<String>()
        for (track in tracks) {
            if (!track.isSpotifyStream) continue
            if (!track.resolvedYoutubeVideoId.isNullOrBlank()) continue
            val cacheKey = buildCacheKey(track)
            if (!seenKeys.add(cacheKey)) continue
            val alreadyCached = synchronized(cacheLock) { lruCache.containsKey(cacheKey) }
            if (alreadyCached || inFlight.containsKey(cacheKey) || cacheKey in prefetchAttemptedKeys) continue
            out.add(cacheKey to track)
            if (out.size >= maxCount) break
        }
        return out
    }

    private fun launchPrefetchSingle(cacheKey: String, track: Track) {
        val alreadyCached = synchronized(cacheLock) { lruCache.containsKey(cacheKey) }
        if (alreadyCached || inFlight.containsKey(cacheKey) || !prefetchAttemptedKeys.add(cacheKey)) return

        val deferred = CompletableDeferred<Result<String>>()
        if (inFlight.putIfAbsent(cacheKey, deferred) != null) return

        bridgeScope.launch {
            try {
                val res = prefetchSemaphore.withPermit {
                    resolveUncachedInternal(track, isPrefetch = true)
                }
                res.onSuccess { vid -> storeCachedVideoId(cacheKey, vid) }
                deferred.complete(res)
            } catch (t: Throwable) {
                deferred.complete(Result.failure(t))
            } finally {
                inFlight.remove(cacheKey, deferred)
            }
        }
    }

    private suspend fun resolveUncachedInternal(track: Track, isPrefetch: Boolean): Result<String> {
        val rawSpId = track.resolvedSpotifyTrackId
        if (!rawSpId.isNullOrBlank() && rawSpId.startsWith("ep:")) {
            return resolveEpisodeVideoId(track, isPrefetch)
        }
        val primaryArtist = LibraryMetadataEngine.extractPrimaryArtist(track.artist)
        val cleanTitle = SpotifyMatchValidationEngine.stripNonVersionNoise(track.title)
        val asciiArtist = SpotifyMatchValidationEngine.foldDiacritics(primaryArtist)
        val asciiTitle = SpotifyMatchValidationEngine.foldDiacritics(cleanTitle)
        val hasArtist = primaryArtist.isNotBlank() && !primaryArtist.equals("Unknown Artist", ignoreCase = true)

        var bestVideoId: String? = null
        var bestScore = 0f

        // Tier 1 (Primary — fast direct anonymous InnerTube HTTP, zero subprocesses)
        val innerTubeQueries = buildList {
            if (hasArtist) {
                add("$primaryArtist - $cleanTitle")
                if (asciiTitle != cleanTitle || asciiArtist != primaryArtist) {
                    add("$asciiArtist - $asciiTitle")
                }
                if (!isPrefetch) {
                    val cleanAlbum = track.album.trim().takeIf {
                        it.isNotBlank() && !it.equals("Unknown Album", ignoreCase = true)
                    }
                    if (cleanAlbum != null) {
                        add("$asciiArtist $asciiTitle ${SpotifyMatchValidationEngine.foldDiacritics(cleanAlbum)}")
                    }
                    add("$asciiArtist $asciiTitle official audio")
                }
            } else {
                add(cleanTitle)
                if (asciiTitle != cleanTitle) add(asciiTitle)
            }
        }.distinct()

        for (q in innerTubeQueries) {
            val hits = youtubeOnlineRepo.searchSongsFastForMatching(q, maxResults = 8).getOrNull().orEmpty()
            for (cand in hits) {
                val verdict = SpotifyMatchValidationEngine.validate(
                    track,
                    MatchValidationCandidate(
                        videoId = cand.videoId,
                        title = cand.title,
                        artist = cand.artist,
                        uploader = cand.artist,
                        album = cand.album,
                        durationMs = cand.durationMs,
                        sourceLabel = "InnerTube"
                    )
                )
                if (verdict.accepted && verdict.score > bestScore) {
                    bestScore = verdict.score
                    bestVideoId = cand.videoId
                }
            }
            if (bestScore >= SpotifyMatchValidationEngine.EARLY_EXIT_CONFIDENCE) break
            if (isPrefetch && bestScore >= MIN_ACCEPTABLE_SCORE) break
        }

        // Tier 2 (Fallback — in-app yt-dlp strictly for explicit user taps, NEVER during prefetch)
        if (!isPrefetch && bestVideoId.isNullOrBlank()) {
            val searcher = ytDlpCandidateSearcher
            if (searcher != null) {
                val ytDlpQueries = buildList {
                    if (hasArtist) {
                        add("$asciiArtist - $asciiTitle")
                        add("$asciiArtist $asciiTitle official audio")
                    } else {
                        add(asciiTitle)
                    }
                }.distinct()
                for (q in ytDlpQueries) {
                    val hits = withTimeoutOrNull(8_000L) {
                        runCatching { searcher.invoke(q, 6) }.getOrDefault(emptyList())
                    }.orEmpty()
                    for (hit in hits) {
                        val candidate = MatchValidationCandidate(
                            videoId = hit.videoId,
                            title = hit.title,
                            artist = hit.artist.ifBlank { hit.uploader },
                            uploader = hit.uploader,
                            album = hit.album,
                            durationMs = hit.durationMs,
                            description = hit.description,
                            sourceLabel = "yt-dlp"
                        )
                        val verdict = SpotifyMatchValidationEngine.validate(track, candidate)
                        if (verdict.accepted && verdict.score > bestScore) {
                            bestScore = verdict.score
                            bestVideoId = hit.videoId
                        }
                    }
                    if (bestScore >= SpotifyMatchValidationEngine.EARLY_EXIT_CONFIDENCE) break
                }
            }
        }

        val videoId = bestVideoId?.takeIf { it.isNotBlank() && bestScore >= MIN_ACCEPTABLE_SCORE }
            ?: return Result.failure(
                IllegalStateException("Couldn't verify an exact audio match for \"${track.title}\"")
            )

        return Result.success(videoId)
    }

    private fun storeCachedVideoId(cacheKey: String, videoId: String) {
        if (cacheKey.isBlank() || videoId.isBlank()) return
        synchronized(cacheLock) {
            lruCache[cacheKey] = videoId
            trimCacheLocked()
        }
        prefetchAttemptedKeys.remove(cacheKey)
        scheduleDiskFlush()
    }

    private fun trimCacheLocked() {
        while (lruCache.size > MAX_DISK_CACHE_ENTRIES) {
            val eldest = lruCache.entries.iterator()
            if (!eldest.hasNext()) break
            eldest.next()
            eldest.remove()
        }
    }

    private fun scheduleDiskFlush() {
        val dir = diskCacheDir ?: return
        if (!dir.exists()) return
        if (flushJob?.isActive == true) return
        flushJob = bridgeScope.launch {
            delay(DISK_FLUSH_DEBOUNCE_MS)
            flushCacheToDiskNow()
        }
    }

    internal fun flushCacheToDiskNow() {
        val target = diskCacheFile() ?: return
        val snapshot: Map<String, String> = synchronized(cacheLock) { LinkedHashMap(lruCache) }
        runCatching {
            val obj: JsonObject = buildJsonObject {
                for ((k, v) in snapshot) {
                    put(k, v)
                }
            }
            val tmp = File(target.parentFile, "${target.name}.tmp")
            tmp.writeText(obj.toString())
            if (target.exists()) target.delete()
            tmp.renameTo(target)
        }
    }

    private fun diskCacheFile(): File? =
        diskCacheDir?.let { File(it, DISK_CACHE_FILE_NAME) }

    private suspend fun resolveEpisodeVideoId(track: Track, isPrefetch: Boolean): Result<String> {
        val showName = track.artist.trim().takeUnless {
            it.isBlank() || it.equals("Spotify Podcast", ignoreCase = true) || it.equals("Unknown Artist", ignoreCase = true)
        }.orEmpty()
        val cleanTitle = track.title.trim()
        val queries = buildList {
            if (showName.isNotBlank()) add("$showName $cleanTitle")
            add(cleanTitle)
        }.distinct()

        var bestVideoId: String? = null
        var bestScore = 0f

        for (q in queries) {
            val hits = youtubeOnlineRepo.searchEpisodesFastForMatching(q, maxResults = 8).getOrNull().orEmpty()
            for (cand in hits) {
                val score = scoreSpokenWordCandidate(track, cand.title, cand.artist, cand.durationMs)
                if (score > bestScore) {
                    bestScore = score
                    bestVideoId = cand.videoId
                }
            }
            if (bestScore >= 0.85f) break
        }

        if (!isPrefetch && bestScore < 0.55f) {
            val searcher = ytDlpCandidateSearcher
            if (searcher != null) {
                val hits = withTimeoutOrNull(8_000L) {
                    runCatching { searcher.invoke(queries.first(), 6) }.getOrDefault(emptyList())
                }.orEmpty()
                for (hit in hits) {
                    val score = scoreSpokenWordCandidate(
                        track,
                        hit.title,
                        hit.artist.ifBlank { hit.uploader },
                        hit.durationMs
                    )
                    if (score > bestScore) {
                        bestScore = score
                        bestVideoId = hit.videoId
                    }
                }
            }
        }

        val finalId = bestVideoId?.takeIf { it.isNotBlank() && bestScore >= 0.48f }
            ?: return Result.failure(
                IllegalStateException("Couldn't find full playable audio for \"${track.title}\"")
            )
        return Result.success(finalId)
    }

    internal fun scoreSpokenWordCandidate(
        target: Track,
        candTitle: String,
        candCreator: String,
        candDurationMs: Long
    ): Float {
        val tNorm = SpotifyTrackMatcher.normalizeForMatch(target.title)
        val cNorm = SpotifyTrackMatcher.normalizeForMatch(candTitle)
        val titleSim = if (tNorm == cNorm) 1f else SpotifyTrackMatcher.tokenAndEditSimilarity(tNorm, cNorm)
        val showNorm = SpotifyTrackMatcher.normalizeForMatch(target.artist)
        val creatorNorm = SpotifyTrackMatcher.normalizeForMatch("$candCreator $candTitle")
        val showBonus = when {
            showNorm.isBlank() || showNorm.contains("spotify podcast") -> 0.12f
            creatorNorm.contains(showNorm) -> 0.25f
            else -> {
                val showTokens = showNorm.split(' ').filter { it.length >= 3 }
                if (showTokens.isEmpty()) 0f
                else 0.22f * (showTokens.count { creatorNorm.contains(it) }.toFloat() / showTokens.size)
            }
        }
        val durBonus = if (target.durationMs > 30_000L && candDurationMs > 30_000L) {
            val diff = kotlin.math.abs(target.durationMs - candDurationMs)
            val ratio = diff.toFloat() / target.durationMs.coerceAtLeast(1L)
            when {
                diff <= 15_000L || ratio <= 0.04f -> 0.20f
                diff <= 90_000L || ratio <= 0.12f -> 0.10f
                ratio > 0.45f -> -0.30f
                else -> 0f
            }
        } else 0f
        return (titleSim * 0.65f) + showBonus + durBonus
    }

    private fun isCurrentCacheKeyVersion(key: String): Boolean =
        key.startsWith("sp_v5:") || key.startsWith("sp_ep_v5:") || key.startsWith("isrc_v5:") || key.startsWith("txt_v5:")

    internal fun scoreCandidate(target: Track, candidate: OnlineCatalogTrack): Float {
        return SpotifyMatchValidationEngine.validate(
            target,
            MatchValidationCandidate(
                videoId = candidate.videoId,
                title = candidate.title,
                artist = candidate.artist,
                uploader = candidate.artist,
                album = candidate.album,
                durationMs = candidate.durationMs,
                sourceLabel = "test"
            )
        ).score
    }

    fun buildCacheKey(track: Track): String {
        val spId = track.resolvedSpotifyTrackId
        if (!spId.isNullOrBlank()) {
            return if (spId.startsWith("ep:")) "sp_ep_v5:${spId.removePrefix("ep:")}" else "sp_v5:$spId"
        }
        if (!track.isrc.isNullOrBlank()) return "isrc_v5:${track.isrc.uppercase()}"
        return "txt_v5:${SpotifyTrackMatcher.normalizeForMatch(track.artist)}::${SpotifyTrackMatcher.normalizeForMatch(track.title)}"
    }

    fun clearCache() {
        screenPrefetchJob?.cancel()
        queuePrefetchJob?.cancel()
        flushJob?.cancel()
        activeScreenScopeKey = ""
        prefetchAttemptedKeys.clear()
        synchronized(cacheLock) { lruCache.clear() }
        hydratedOnce.set(false)
        runCatching {
            diskCacheFile()?.let { file ->
                if (file.exists()) file.delete()
                val tmp = File(file.parentFile, "${file.name}.tmp")
                if (tmp.exists()) tmp.delete()
            }
        }
    }

    companion object {
        const val MIN_ACCEPTABLE_SCORE = SpotifyMatchValidationEngine.MIN_ACCEPTED_SCORE
        const val EARLY_EXIT_CONFIDENCE = SpotifyMatchValidationEngine.EARLY_EXIT_CONFIDENCE
        const val MAX_PREFETCH_ON_SCREEN = 8
        const val MAX_PREFETCH_QUEUE = 2
        const val MAX_CONCURRENT_PREFETCH = 2
        const val MAX_DISK_CACHE_ENTRIES = 600
        const val PREFETCH_DEBOUNCE_MS = 400L
        private const val DISK_FLUSH_DEBOUNCE_MS = 2_000L
        internal const val DISK_CACHE_FILE_NAME = "spotify_video_id_cache_v5.json"

        fun attachMatchedVideoId(spotifyTrack: Track, matchedVideoId: String): Track = spotifyTrack.copy(
            sourceType = TrackSource.SPOTIFY_STREAM,
            youtubeVideoId = matchedVideoId,
            streamOriginNote = "Spotify • Verified Match"
        )
    }
}
