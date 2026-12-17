package com.rexmusic.app.audio.streaming

import android.net.Uri
import android.util.LruCache
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.ResolvedAudioStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

data class AudioCandidateDescriptor(
    val url: String,
    val formatName: String,
    val mimeType: String,
    val bitrateKbps: Int,
    val isProgressiveHttp: Boolean,
    val isOpusContainer: Boolean,
    val isM4aContainer: Boolean,
    val itag: Int? = null
)

/**
 * Resolves progressive, audio-only stream URLs off the main thread using Chaquopy's bundled `yt-dlp`
 * ([YtDlpStreamExtractor]) with automatic InnerTube / CLI fallbacks and client-exclusion recovery:
 * - Strictly filters for `audio/` progressive streams (never muxed video+audio or adaptive manifests)
 * - Prefers stable Opus (`itag=251`) and M4A AAC (`itag=140`) streams
 * - Caches active URLs briefly (capped at 35 min) and invalidates cleanly on 403 / 410 / stall refresh
 */
@Singleton
class OnlineStreamResolver @Inject constructor(
    private val ytDlpExtractor: YtDlpStreamExtractor
) {
    private val cache = LruCache<String, ResolvedAudioStream>(64)
    private val perKeyMutexes = ConcurrentHashMap<String, Mutex>()

    internal var extractorOverride: (suspend (videoId: String, quality: OnlineStreamQuality) -> ResolvedAudioStream)? = null
    @Volatile
    private var innerTubeFallbackProvider: (suspend (videoId: String) -> List<AudioCandidateDescriptor>)? = null
    @Volatile
    private var ytDlpFallbackProvider: (suspend (videoId: String) -> List<AudioCandidateDescriptor>)? = null
    @Volatile
    private var sessionCookieHeader: String = ""

    fun registerFallbackProviders(
        innerTubeProvider: suspend (videoId: String) -> List<AudioCandidateDescriptor>,
        ytDlpProvider: suspend (videoId: String) -> List<AudioCandidateDescriptor>
    ) {
        this.innerTubeFallbackProvider = innerTubeProvider
        this.ytDlpFallbackProvider = ytDlpProvider
    }

    suspend fun warmUp() {
        ytDlpExtractor.warmUp()
    }

    suspend fun resolveAudioStream(
        videoId: String,
        quality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC,
        forceRefresh: Boolean = false,
        preferFallbackClients: Boolean = false,
        skipPrimaryExtractor: Boolean = false,
        excludedClients: Set<String> = emptySet()
    ): Result<ResolvedAudioStream> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing YouTube video ID."))
        }

        val cacheKey = "$cleanId|${quality.name}"
        if (!forceRefresh && !preferFallbackClients && !skipPrimaryExtractor && excludedClients.isEmpty()) {
            synchronized(cache) {
                val cached = cache.get(cacheKey)
                if (cached != null && !cached.isExpired()) {
                    return@withContext Result.success(cached)
                }
            }
        }

        val mutex = perKeyMutexes.computeIfAbsent(cacheKey) { Mutex() }
        mutex.withLock {
            if (!forceRefresh && !preferFallbackClients && !skipPrimaryExtractor && excludedClients.isEmpty()) {
                synchronized(cache) {
                    val cached = cache.get(cacheKey)
                    if (cached != null && !cached.isExpired()) {
                        return@withLock Result.success(cached)
                    }
                }
            }

            runCatching {
                val resolved = extractorOverride?.invoke(cleanId, quality)
                    ?: resolveMultiTier(
                        videoId = cleanId,
                        quality = quality,
                        preferFallbackClients = preferFallbackClients,
                        skipPrimaryExtractor = skipPrimaryExtractor,
                        excludedClients = excludedClients
                    )
                synchronized(cache) {
                    cache.put(cacheKey, resolved)
                }
                resolved
            }
        }
    }

    fun invalidateStream(videoId: String) {
        val cleanId = videoId.trim()
        synchronized(cache) {
            for (q in OnlineStreamQuality.entries) {
                cache.remove("$cleanId|${q.name}")
            }
        }
    }

    fun updateSessionCookies(
        cookieHeader: String,
        sapisid: String = "",
        visitorData: String = "",
        authUserIndex: String = "0"
    ) {
        sessionCookieHeader = cookieHeader.trim()
        ytDlpExtractor.updateSessionCredentials(
            cookieHeader = cookieHeader,
            sapisid = sapisid,
            visitorData = visitorData,
            authUserIndex = authUserIndex
        )
    }

    fun clearAll() {
        synchronized(cache) { cache.evictAll() }
    }

    private suspend fun resolveMultiTier(
        videoId: String,
        quality: OnlineStreamQuality,
        preferFallbackClients: Boolean,
        skipPrimaryExtractor: Boolean,
        excludedClients: Set<String>
    ): ResolvedAudioStream = coroutineScope {
        var lastErr: Throwable? = null
        var firstSuccessMeta: ResolvedAudioStream? = null
        val collectedDescriptors = mutableListOf<AudioCandidateDescriptor>()

        suspend fun runChaquopyYtDlp(): Boolean {
            val res = ytDlpExtractor.extractAudioStreams(
                videoId = videoId,
                quality = quality,
                cookieHeader = sessionCookieHeader,
                preferFallbackClients = preferFallbackClients
            )
            val ext = res.getOrNull()
            if (ext != null && ext.streams.isNotEmpty()) {
                firstSuccessMeta = ResolvedAudioStream(
                    videoId = videoId,
                    url = ext.streams.first().url,
                    mimeType = ext.streams.first().mimeType,
                    bitrateKbps = ext.streams.first().bitrateKbps,
                    qualityLabel = "",
                    resolvedAtMs = System.currentTimeMillis(),
                    expiresAtMs = System.currentTimeMillis() + MAX_CACHE_TTL_MS,
                    durationMs = ext.durationMs,
                    title = ext.title,
                    artist = ext.artist,
                    artworkUrl = ext.artworkUrl
                )
                collectedDescriptors.addAll(ext.streams)
                return true
            }
            res.exceptionOrNull()?.let { err ->
                if (lastErr == null) lastErr = err
            }
            return false
        }

        suspend fun runInnerTubeFallback(): Boolean {
            val innerDescs = innerTubeFallbackProvider?.let { provider ->
                runCatching { provider.invoke(videoId) }
                    .onFailure { if (lastErr == null) lastErr = it }
                    .getOrDefault(emptyList())
            }.orEmpty()
            if (innerDescs.isNotEmpty()) {
                collectedDescriptors.addAll(innerDescs)
                return true
            }
            return false
        }

        // Tier 1: Bundled Chaquopy yt-dlp extractor (preferring Opus itag=251 / AAC itag=140 progressive audio-only streams)
        if (!skipPrimaryExtractor) {
            runChaquopyYtDlp()
        }

        // Tier 2: Fast direct InnerTube fallback if Chaquopy yt-dlp yielded no streams or caller bypassed Tier 1
        if (collectedDescriptors.isEmpty()) {
            runInnerTubeFallback()
        }

        // Tier 3: Retry Chaquopy yt-dlp if Tier 1 was bypassed and InnerTube failed, then secondary fallback extractor
        if (collectedDescriptors.isEmpty() && skipPrimaryExtractor) {
            runChaquopyYtDlp()
        }

        if (collectedDescriptors.isEmpty()) {
            val legacyYtDlpDescs = runCatching { ytDlpFallbackProvider?.invoke(videoId).orEmpty() }
                .onFailure { if (lastErr == null) lastErr = it }
                .getOrDefault(emptyList())
            if (legacyYtDlpDescs.isNotEmpty()) {
                collectedDescriptors.addAll(legacyYtDlpDescs)
            }
        }

        val audioOnlyDescriptors = collectedDescriptors
            .filter { it.mimeType.startsWith("audio/", ignoreCase = true) }
            .ifEmpty { collectedDescriptors }
            .distinctBy { it.url }

        val nonExcluded = if (excludedClients.isNotEmpty()) {
            audioOnlyDescriptors.filter { desc ->
                val cTag = clientTagFromUrl(desc.url)
                cTag.isBlank() || cTag !in excludedClients
            }
        } else audioOnlyDescriptors
        val uniqueDescriptors = nonExcluded.ifEmpty { audioOnlyDescriptors }
        if (uniqueDescriptors.isEmpty()) {
            throw (lastErr ?: IllegalStateException("No playable audio-only streams available for this track."))
        }

        val ranked = rankAudioCandidates(uniqueDescriptors, quality)
        val primary = ranked.first()
        val fallbacks = ranked.drop(1).map { it.url to it.mimeType }
        val resolvedAt = System.currentTimeMillis()
        val urlExpireMs = extractUrlExpireMs(primary.url)
        val cappedExpire = if (urlExpireMs != null) {
            minOf(urlExpireMs, resolvedAt + MAX_CACHE_TTL_MS)
        } else {
            resolvedAt + MAX_CACHE_TTL_MS
        }

        val kbpsOut = primary.bitrateKbps.coerceAtLeast(48)
        val qualityLabel = when (quality) {
            OnlineStreamQuality.LOW -> "Low • ${primary.formatName} $kbpsOut kbps"
            OnlineStreamQuality.MEDIUM -> "Medium • ${primary.formatName} $kbpsOut kbps"
            OnlineStreamQuality.HIGH_OPUS -> "High Opus • ${primary.formatName} $kbpsOut kbps"
            OnlineStreamQuality.HIGH_AAC -> "High AAC • ${primary.formatName} $kbpsOut kbps"
        }

        ResolvedAudioStream(
            videoId = videoId,
            url = primary.url,
            mimeType = primary.mimeType,
            bitrateKbps = primary.bitrateKbps,
            qualityLabel = qualityLabel,
            resolvedAtMs = resolvedAt,
            expiresAtMs = cappedExpire,
            fallbackUrls = fallbacks,
            durationMs = firstSuccessMeta?.durationMs ?: 0L,
            title = firstSuccessMeta?.title,
            artist = firstSuccessMeta?.artist,
            artworkUrl = firstSuccessMeta?.artworkUrl
        )
    }

    companion object {
        private const val MAX_CACHE_TTL_MS = 35L * 60L * 1000L // 35 min keeps mobile/Wi-Fi URLs fresh

        fun clientTagFromUrl(url: String): String =
            runCatching { Uri.parse(url).getQueryParameter("c")?.uppercase() }.getOrNull().orEmpty()

        fun rankAudioCandidates(
            candidates: List<AudioCandidateDescriptor>,
            quality: OnlineStreamQuality
        ): List<AudioCandidateDescriptor> {
            val audioCandidates = candidates
                .filter { it.mimeType.startsWith("audio/", ignoreCase = true) }
                .ifEmpty { candidates }

            // Prioritize full-song unrestricted clients (VISIONOS, TVHTML5, ANDROID_MUSIC, ANDROID_VR, WEB)
            // over iOS / plain ANDROID URLs (capped at ~1 MB without PO tokens), keeping them strictly as fallback.
            fun isUnrestrictedFullSongCandidate(desc: AudioCandidateDescriptor): Boolean {
                val c = clientTagFromUrl(desc.url)
                return c != "IOS" && c != "ANDROID"
            }

            fun isStableOpusOrAac(desc: AudioCandidateDescriptor): Boolean =
                desc.itag == 251 || desc.itag == 140

            return when (quality) {
                OnlineStreamQuality.HIGH_AAC -> {
                    val primaryOrdered = audioCandidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.isM4aContainer && (it.itag == 141 || it.bitrateKbps >= 200) }
                            .thenByDescending { it.itag == 140 || it.itag == 251 }
                            .thenByDescending { it.isM4aContainer }
                            .thenByDescending { it.bitrateKbps }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
                OnlineStreamQuality.HIGH_OPUS -> {
                    val primaryOrdered = audioCandidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.isOpusContainer && (it.itag == 774 || it.bitrateKbps >= 200) }
                            .thenByDescending { it.itag == 251 || it.itag == 140 }
                            .thenByDescending { it.isOpusContainer }
                            .thenByDescending { it.bitrateKbps }
                            .thenByDescending { it.isM4aContainer }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
                OnlineStreamQuality.MEDIUM -> {
                    val primaryOrdered = audioCandidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.bitrateKbps in 96..170 }
                            .thenByDescending { isStableOpusOrAac(it) }
                            .thenBy { kotlin.math.abs(it.bitrateKbps - 129) }
                            .thenByDescending { it.itag == 251 }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
                OnlineStreamQuality.LOW -> {
                    val primaryOrdered = audioCandidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.bitrateKbps in 36..85 }
                            .thenBy { kotlin.math.abs(it.bitrateKbps.coerceAtLeast(1) - 66) }
                            .thenByDescending { isStableOpusOrAac(it) }
                            .thenBy { it.bitrateKbps.coerceAtLeast(1) }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
            }
        }

        private fun interleaveImmediateFallback(primaryOrdered: List<AudioCandidateDescriptor>): List<AudioCandidateDescriptor> {
            if (primaryOrdered.size <= 2) return primaryOrdered
            val best = primaryOrdered.first()
            val bestClient = clientTagFromUrl(best.url)
            val remaining = primaryOrdered.drop(1)
            val fallback = remaining.sortedWith(
                compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                    .thenByDescending {
                        val c = clientTagFromUrl(it.url)
                        bestClient.isNotBlank() && c.isNotBlank() && c != bestClient
                    }
                    .thenByDescending { it.itag == 251 || it.itag == 140 }
                    .thenByDescending { it.bitrateKbps in 96..160 }
                    .thenBy { it.bitrateKbps.coerceAtLeast(1) }
            ).firstOrNull { it.url != best.url }
            return if (fallback != null) {
                listOf(best, fallback) + remaining.filterNot { it.url == fallback.url }
            } else {
                primaryOrdered
            }
        }

        fun extractUrlExpireMs(url: String): Long? {
            return runCatching {
                val uri = Uri.parse(url)
                uri.getQueryParameter("expire")?.toLongOrNull()?.takeIf { it > 1_600_000_000L }?.let { sec ->
                    sec * 1000L
                }
            }.getOrNull()
        }
    }
}
