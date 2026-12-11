package com.rexmusic.app.data.media

import android.util.LruCache
import com.rexmusic.app.data.spotify.SpotifyTrackMatcher
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Serializable
data class DeezerTrackSearchResponse(
    val data: List<DeezerTrackDto> = emptyList(),
    val total: Int = 0
)

@Serializable
data class DeezerTrackDto(
    val id: Long = 0L,
    val title: String = "",
    @SerialName("title_short") val titleShort: String = "",
    val duration: Int = 0,
    val rank: Int = 0,
    @SerialName("track_position") val trackPosition: Int = 0,
    @SerialName("disk_number") val diskNumber: Int = 1,
    val preview: String? = null,
    val artist: DeezerTrackArtistDto = DeezerTrackArtistDto(),
    val album: DeezerTrackAlbumDto = DeezerTrackAlbumDto()
)

@Serializable
data class DeezerTrackArtistDto(
    val id: Long = 0L,
    val name: String = "",
    @SerialName("picture_medium") val pictureMedium: String? = null
)

@Serializable
data class DeezerTrackAlbumDto(
    val id: Long = 0L,
    val title: String = "",
    val cover: String? = null,
    @SerialName("cover_medium") val coverMedium: String? = null,
    @SerialName("cover_big") val coverBig: String? = null,
    @SerialName("cover_xl") val coverXl: String? = null
)

data class DeezerTrackSearchHit(
    val deezerTrackId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val artworkUrl: String?,
    val previewUrl: String?,
    val matchConfidence: Float,
    val trackNumber: Int = 0,
    val discNumber: Int = 1
)

data class DeezerFuzzySearchResult(
    val hits: List<DeezerTrackSearchHit> = emptyList(),
    val fromCache: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Shared rate-limited, cached, single-flight Deezer API optimizer + fuzzy track search engine.
 *
 * Optimizations:
 * 1. Sliding-window rate gate & minimum inter-request spacing to stay comfortably below Deezer quota.
 * 2. Bounded concurrency semaphore (max 2 concurrent HTTP calls).
 * 3. Single-flight request coalescing for identical simultaneous URLs.
 * 4. 10-minute in-memory LRU TTL cache to eliminate duplicate lookups while typing/browsing.
 * 5. Automatic detection + exponential backoff retry on HTTP 429, 5xx, AND Deezer JSON error code 4 ("Quota limit exceeded").
 * 6. Natural-language query pre-cleaning + local Jaro-Winkler & Levenshtein re-ranking for fuzzy track discovery.
 */
@Singleton
class DeezerApiEngine private constructor(
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val baseUrl: String,
    private val minSpacingMs: Long,
    private val retryBaseBackoffMs: Long
) {
    @Inject
    constructor(
        okHttpClient: OkHttpClient,
        json: Json
    ) : this(
        okHttpClient = okHttpClient,
        json = json,
        baseUrl = DEEZER_API_BASE_URL,
        minSpacingMs = DEFAULT_MIN_SPACING_MS,
        retryBaseBackoffMs = DEFAULT_RETRY_BACKOFF_MS
    )

    private data class CachedEntry(
        val body: String,
        val cachedAtMs: Long
    )

    private val responseCache = object : LruCache<String, CachedEntry>(128) {}
    private val inFlightCalls = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private val concurrencySemaphore = Semaphore(2)
    private val rateMutex = Mutex()
    private val recentCallTimestamps = ArrayDeque<Long>()

    @Volatile
    private var lastRequestAtMs: Long = 0L

    @Volatile
    private var rateLimitedUntilMs: Long = 0L

    suspend fun searchArtistRawJson(artistName: String, limit: Int = 8): String? {
        val clean = LibraryMetadataEngine.cleanDisplayText(artistName)
        if (clean.isBlank()) return null
        val encoded = URLEncoder.encode(clean, "UTF-8")
        val url = "$baseUrl/search/artist?q=$encoded&limit=$limit"
        return fetchJsonCached(url).body
    }

    suspend fun searchTracksFuzzy(
        rawTitle: String,
        rawArtist: String = "",
        rawAlbum: String = "",
        limit: Int = 15
    ): DeezerFuzzySearchResult = withContext(Dispatchers.IO) {
        val cleanedTitle = cleanNoiseFromTrackQuery(rawTitle)
        val cleanedArtist = LibraryMetadataEngine.cleanDisplayText(rawArtist)
        val cleanedAlbum = cleanNoiseFromTrackQuery(rawAlbum)

        if (cleanedTitle.isBlank() && cleanedArtist.isBlank() && cleanedAlbum.isBlank()) {
            return@withContext DeezerFuzzySearchResult()
        }

        // Prefer natural-language q strings over strict field filters (track:"...") so Deezer typo tolerance works
        val naturalQuery = listOf(cleanedTitle, cleanedArtist, cleanedAlbum)
            .filter { it.isNotBlank() }
            .joinToString(" ")

        val fetchLimit = limit.coerceAtLeast(15)
        val primaryUrl = "$baseUrl/search/track?q=${URLEncoder.encode(naturalQuery, "UTF-8")}&limit=$fetchLimit"
        val primaryResp = fetchJsonCached(primaryUrl)
        val combinedDtos = mutableListOf<DeezerTrackDto>()
        primaryResp.body?.let { body ->
            parseTrackSearchDtos(body).forEach { combinedDtos.add(it) }
        }

        // Relaxed fallback pass using primary non-blank query part when combined fields narrowed results out
        val primarySingleQuery = listOf(cleanedTitle, cleanedArtist, cleanedAlbum).firstOrNull { it.isNotBlank() }.orEmpty()
        if (combinedDtos.isEmpty() && naturalQuery != primarySingleQuery && primarySingleQuery.length >= 2) {
            val singleUrl = "$baseUrl/search/track?q=${URLEncoder.encode(primarySingleQuery, "UTF-8")}&limit=$fetchLimit"
            val singleResp = fetchJsonCached(singleUrl)
            singleResp.body?.let { body ->
                parseTrackSearchDtos(body).forEach { combinedDtos.add(it) }
            }
        }

        // Last relaxed fallback: use longest meaningful query words for heavy spelling noise
        if (combinedDtos.isEmpty() && primarySingleQuery.isNotBlank()) {
            val longestTokens = primarySingleQuery
                .split(' ')
                .filter { it.length >= 3 }
                .sortedByDescending { it.length }
                .take(2)
                .joinToString(" ")
            if (longestTokens.isNotBlank() && !longestTokens.equals(primarySingleQuery, ignoreCase = true)) {
                val relaxedUrl = "$baseUrl/search/track?q=${URLEncoder.encode(longestTokens, "UTF-8")}&limit=$fetchLimit"
                fetchJsonCached(relaxedUrl).body?.let { body ->
                    parseTrackSearchDtos(body).forEach { combinedDtos.add(it) }
                }
            }
        }

        if (combinedDtos.isEmpty() && primaryResp.errorMessage != null) {
            return@withContext DeezerFuzzySearchResult(
                hits = emptyList(),
                fromCache = primaryResp.fromCache,
                errorMessage = primaryResp.errorMessage
            )
        }

        val ranked = rankFuzzyTrackCandidates(
            dtos = combinedDtos.distinctBy { it.id },
            queryTitle = cleanedTitle,
            queryArtist = cleanedArtist,
            queryAlbum = cleanedAlbum
        ).take(limit.coerceIn(1, 25))

        DeezerFuzzySearchResult(
            hits = ranked,
            fromCache = primaryResp.fromCache,
            errorMessage = null
        )
    }

    private data class FetchResult(
        val body: String? = null,
        val fromCache: Boolean = false,
        val errorMessage: String? = null
    )

    private suspend fun fetchJsonCached(url: String): FetchResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        synchronized(responseCache) {
            val cached = responseCache.get(url)
            if (cached != null && (now - cached.cachedAtMs) < CACHE_TTL_MS) {
                return@withContext FetchResult(body = cached.body, fromCache = true)
            }
        }

        val freshDeferred = CompletableDeferred<String?>()
        val existingDeferred = inFlightCalls.putIfAbsent(url, freshDeferred)
        if (existingDeferred != null) {
            val shared = existingDeferred.await()
            return@withContext FetchResult(
                body = shared,
                fromCache = false,
                errorMessage = if (shared == null) "Unable to reach Deezer search right now" else null
            )
        }

        var finalError: String? = null
        var resultBody: String? = null
        try {
            concurrencySemaphore.withPermit {
                var attempt = 0
                while (attempt <= MAX_RETRIES) {
                    acquireRateSlot()
                    val callResult = executeSingleHttpGet(url)
                    if (callResult.body != null && !isDeezerRateLimitJson(callResult.body)) {
                        resultBody = callResult.body
                        synchronized(responseCache) {
                            responseCache.put(url, CachedEntry(callResult.body, System.currentTimeMillis()))
                        }
                        break
                    }

                    val retryable = callResult.isRateLimited || callResult.isTransientServerError ||
                        (callResult.body != null && isDeezerRateLimitJson(callResult.body))

                    if (!retryable || attempt == MAX_RETRIES) {
                        finalError = callResult.errorMessage
                            ?: if (retryable) "Deezer API rate limit reached — please pause a moment" else null
                        break
                    }

                    val backoffMs = callResult.retryAfterMs
                        ?: (retryBaseBackoffMs * (1L shl attempt))
                    rateLimitedUntilMs = maxOf(rateLimitedUntilMs, System.currentTimeMillis() + backoffMs)
                    delay(backoffMs)
                    attempt++
                }
            }
        } finally {
            freshDeferred.complete(resultBody)
            inFlightCalls.remove(url, freshDeferred)
        }

        FetchResult(body = resultBody, fromCache = false, errorMessage = finalError)
    }

    private suspend fun acquireRateSlot() {
        while (true) {
            var waitMs = 0L
            rateMutex.withLock {
                val now = System.currentTimeMillis()
                while (recentCallTimestamps.isNotEmpty() && (now - recentCallTimestamps.first()) > RATE_WINDOW_MS) {
                    recentCallTimestamps.removeFirst()
                }
                val cooldownWait = (rateLimitedUntilMs - now).coerceAtLeast(0L)
                val spacingWait = ((lastRequestAtMs + minSpacingMs) - now).coerceAtLeast(0L)
                val windowWait = if (recentCallTimestamps.size >= MAX_REQUESTS_PER_WINDOW) {
                    ((recentCallTimestamps.first() + RATE_WINDOW_MS) - now + 20L).coerceAtLeast(50L)
                } else 0L

                waitMs = maxOf(cooldownWait, spacingWait, windowWait)
                if (waitMs <= 0L) {
                    lastRequestAtMs = now
                    recentCallTimestamps.addLast(now)
                }
            }
            if (waitMs <= 0L) return
            delay(waitMs)
        }
    }

    private data class HttpAttemptOutcome(
        val body: String? = null,
        val isRateLimited: Boolean = false,
        val isTransientServerError: Boolean = false,
        val retryAfterMs: Long? = null,
        val errorMessage: String? = null
    )

    private fun executeSingleHttpGet(url: String): HttpAttemptOutcome {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "RexMusic-Android/1.0")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                val rawBody = resp.body.string()
                if (resp.code == 429) {
                    val retrySec = resp.header("Retry-After")?.toLongOrNull()
                    return HttpAttemptOutcome(
                        isRateLimited = true,
                        retryAfterMs = retrySec?.let { (it * 1000L).coerceIn(400L, 12_000L) },
                        errorMessage = "Deezer rate limit (HTTP 429)"
                    )
                }
                if (resp.code >= 500) {
                    return HttpAttemptOutcome(
                        isTransientServerError = true,
                        errorMessage = "Deezer temporary error (HTTP ${resp.code})"
                    )
                }
                if (!resp.isSuccessful) {
                    return HttpAttemptOutcome(errorMessage = "Deezer returned HTTP ${resp.code}")
                }
                HttpAttemptOutcome(body = rawBody)
            }
        } catch (err: Exception) {
            HttpAttemptOutcome(errorMessage = err.message ?: "Network error contacting Deezer")
        }
    }

    private fun isDeezerRateLimitJson(rawJson: String): Boolean {
        if ("\"error\"" !in rawJson) return false
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return false
        val errObj = runCatching { root["error"]?.jsonObject }.getOrNull() ?: return false
        val code = errObj["code"]?.jsonPrimitive?.intOrNull
        val message = errObj["message"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
        return code == 4 || "quota" in message || "limit" in message
    }

    private fun parseTrackSearchDtos(rawJson: String): List<DeezerTrackDto> {
        if (isDeezerRateLimitJson(rawJson)) return emptyList()
        return runCatching {
            json.decodeFromString<DeezerTrackSearchResponse>(rawJson).data
        }.getOrDefault(emptyList())
    }

    companion object {
        const val DEEZER_API_BASE_URL = "https://api.deezer.com"
        private const val CACHE_TTL_MS = 10L * 60_000L
        private const val RATE_WINDOW_MS = 2_000L
        private const val MAX_REQUESTS_PER_WINDOW = 8
        private const val DEFAULT_MIN_SPACING_MS = 125L
        private const val DEFAULT_RETRY_BACKOFF_MS = 750L
        private const val MAX_RETRIES = 3

        private val PAREN_OR_BRACKET_NOISE_REGEX = Regex(
            """[\(\[]\s*(?:official(?:\s+(?:music\s+)?(?:video|audio|visualizer|lyric(?:\s+video)?))?|lyrics?|lyric\s+video|audio|visualizer|remaster(?:ed)?(?:\s*\d{2,4})?|explicit|clean|hd|4k)\s*[\)\]]""",
            RegexOption.IGNORE_CASE
        )
        private val TRAILING_NOISE_WORDS_REGEX = Regex(
            """\b(?:official\s+audio|official\s+video|official\s+music\s+video|lyric\s+video|lyrics|visualizer|4k\s+upgrade)\b""",
            RegexOption.IGNORE_CASE
        )

        internal fun forTest(
            okHttpClient: OkHttpClient,
            json: Json,
            baseUrl: String,
            minSpacingMs: Long = 10L,
            retryBaseBackoffMs: Long = 35L
        ): DeezerApiEngine = DeezerApiEngine(
            okHttpClient = okHttpClient,
            json = json,
            baseUrl = baseUrl.trimEnd('/'),
            minSpacingMs = minSpacingMs,
            retryBaseBackoffMs = retryBaseBackoffMs
        )

        /**
         * Strips bracketed noise tags like "(Official Audio)", "[Lyrics]", "(Remastered)" before
         * issuing a fuzzy search query or computing string similarity.
         */
        fun cleanNoiseFromTrackQuery(raw: String): String {
            return LibraryMetadataEngine.cleanDisplayText(raw)
                .replace(PAREN_OR_BRACKET_NOISE_REGEX, " ")
                .replace(TRAILING_NOISE_WORDS_REGEX, " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        /**
         * Scores and ranks Deezer track candidates against user input using Jaro-Winkler +
         * Levenshtein + token Jaccard similarity, supporting typos and optional artist/album hints.
         */
        fun rankFuzzyTrackCandidates(
            dtos: List<DeezerTrackDto>,
            queryTitle: String,
            queryArtist: String = "",
            queryAlbum: String = ""
        ): List<DeezerTrackSearchHit> {
            val cleanQueryTitle = SpotifyTrackMatcher.normalizeForMatch(cleanNoiseFromTrackQuery(queryTitle))
            val cleanQueryArtist = SpotifyTrackMatcher.normalizeForMatch(queryArtist)
            val cleanQueryAlbum = SpotifyTrackMatcher.normalizeForMatch(cleanNoiseFromTrackQuery(queryAlbum))
            if (cleanQueryTitle.isBlank() && cleanQueryArtist.isBlank() && cleanQueryAlbum.isBlank()) {
                return emptyList()
            }

            val fullCombinedQuery = listOf(cleanQueryTitle, cleanQueryArtist, cleanQueryAlbum)
                .filter { it.isNotBlank() }
                .joinToString(" ")

            val maxRank = dtos.maxOfOrNull { it.rank }.takeIf { (it ?: 0) > 0 }?.toFloat() ?: 1f

            return dtos.mapNotNull { dto ->
                val rawTitle = dto.title.ifBlank { dto.titleShort }.trim()
                if (rawTitle.isBlank()) return@mapNotNull null
                val rawArtist = dto.artist.name.trim().ifBlank { "Unknown Artist" }
                val rawAlbum = dto.album.title.trim()

                val normCandidateTitle = SpotifyTrackMatcher.normalizeForMatch(cleanNoiseFromTrackQuery(rawTitle))
                val normCandidateArtist = SpotifyTrackMatcher.normalizeForMatch(rawArtist)
                val normCandidateAlbum = SpotifyTrackMatcher.normalizeForMatch(cleanNoiseFromTrackQuery(rawAlbum))

                val combinedTarget = "$normCandidateTitle $normCandidateArtist $normCandidateAlbum".trim()
                val combinedSim = SpotifyTrackMatcher.tokenAndEditSimilarity(fullCombinedQuery, combinedTarget)

                var score = if (cleanQueryTitle.isNotBlank()) {
                    val titleTokenEdit = SpotifyTrackMatcher.tokenAndEditSimilarity(cleanQueryTitle, normCandidateTitle)
                    val titleJaro = SpotifyTrackMatcher.jaroWinklerSimilarity(cleanQueryTitle, normCandidateTitle)
                    val substringBoost = when {
                        normCandidateTitle == cleanQueryTitle -> 0.14f
                        normCandidateTitle.contains(cleanQueryTitle) || cleanQueryTitle.contains(normCandidateTitle) -> 0.08f
                        else -> 0f
                    }
                    maxOf(
                        (titleJaro * 0.52f + titleTokenEdit * 0.48f),
                        combinedSim * 0.94f
                    ) + substringBoost
                } else {
                    0f
                }

                if (cleanQueryArtist.isNotBlank()) {
                    val artistSim = maxOf(
                        SpotifyTrackMatcher.tokenAndEditSimilarity(cleanQueryArtist, normCandidateArtist),
                        SpotifyTrackMatcher.jaroWinklerSimilarity(cleanQueryArtist, normCandidateArtist)
                    )
                    val artistScore = when {
                        normCandidateArtist == cleanQueryArtist -> 1.0f
                        normCandidateArtist.startsWith("$cleanQueryArtist ") -> 0.96f
                        else -> artistSim
                    }
                    score = if (cleanQueryTitle.isBlank()) {
                        artistScore * 0.84f
                    } else {
                        (score * 0.68f) + (artistScore * 0.32f)
                    }
                }

                if (cleanQueryAlbum.isNotBlank() && normCandidateAlbum.isNotBlank()) {
                    val albumSim = maxOf(
                        SpotifyTrackMatcher.tokenAndEditSimilarity(cleanQueryAlbum, normCandidateAlbum),
                        SpotifyTrackMatcher.jaroWinklerSimilarity(cleanQueryAlbum, normCandidateAlbum)
                    )
                    val albumScore = if (normCandidateAlbum == cleanQueryAlbum) 1.0f else albumSim
                    score = when {
                        cleanQueryTitle.isBlank() && cleanQueryArtist.isBlank() -> albumScore * 0.84f
                        cleanQueryTitle.isBlank() -> (score * 0.82f) + (albumScore * 0.18f)
                        else -> (score * 0.86f) + (albumScore * 0.14f)
                    }
                }

                // Popularity tie-breaker (stronger for artist/album-only browse queries so top hits lead)
                val popularityWeight = if (cleanQueryTitle.isBlank()) 0.14f else 0.05f
                val popularityBonus = (dto.rank.toFloat() / maxRank).coerceIn(0f, 1f) * popularityWeight
                val finalConfidence = (score + popularityBonus).coerceIn(0f, 1f)

                val artwork = listOf(dto.album.coverXl, dto.album.coverBig, dto.album.coverMedium, dto.album.cover)
                    .firstOrNull { !it.isNullOrBlank() }

                DeezerTrackSearchHit(
                    deezerTrackId = dto.id,
                    title = rawTitle,
                    artist = rawArtist,
                    album = rawAlbum,
                    durationMs = (dto.duration.coerceAtLeast(0)) * 1000L,
                    artworkUrl = artwork,
                    previewUrl = dto.preview,
                    matchConfidence = finalConfidence,
                    trackNumber = dto.trackPosition,
                    discNumber = dto.diskNumber.coerceAtLeast(1)
                )
            }.sortedByDescending { it.matchConfidence }
        }
    }
}
