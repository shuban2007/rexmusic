package com.rexmusic.app.audio.streaming

import android.net.Uri
import android.util.LruCache
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.ResolvedAudioStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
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
 * Resolves direct audio-only Google stream URLs from YouTube Music videoIds via NewPipeExtractor v0.27.1:
 * - Prefers progressive HTTP `.webm` Opus (64-160 kbps) or M4A fallback
 * - Respects `OnlineStreamQuality.LOW_DATA` (`AUDIO_QUALITY_LOW` lowest reliable bitrate)
 * - Short-lived in-memory URL cache (~5 hours / Google `expire=` parameter cap), auto-invalidated on 403/error
 * - Zero video+audio muxed downloads
 */
@Singleton
class OnlineStreamResolver @Inject constructor(
    private val downloader: RexNewPipeDownloader
) {
    private val cache = LruCache<String, ResolvedAudioStream>(64)
    private val perKeyMutexes = ConcurrentHashMap<String, Mutex>()

    @Volatile
    private var initialized = false

    internal var extractorOverride: (suspend (videoId: String, quality: OnlineStreamQuality) -> ResolvedAudioStream)? = null
    @Volatile
    private var innerTubeFallbackProvider: (suspend (videoId: String) -> List<AudioCandidateDescriptor>)? = null
    @Volatile
    private var ytDlpFallbackProvider: (suspend (videoId: String) -> List<AudioCandidateDescriptor>)? = null

    fun registerFallbackProviders(
        innerTubeProvider: suspend (videoId: String) -> List<AudioCandidateDescriptor>,
        ytDlpProvider: suspend (videoId: String) -> List<AudioCandidateDescriptor>
    ) {
        this.innerTubeFallbackProvider = innerTubeProvider
        this.ytDlpFallbackProvider = ytDlpProvider
    }

    private fun ensureInitialized() {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                NewPipe.init(downloader, Localization.DEFAULT)
                initialized = true
            }
        }
    }

    suspend fun resolveAudioStream(
        videoId: String,
        quality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC,
        forceRefresh: Boolean = false,
        preferFallbackClients: Boolean = false,
        skipInnerTubePrimary: Boolean = false,
        excludedClients: Set<String> = emptySet()
    ): Result<ResolvedAudioStream> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing YouTube video ID."))
        }

        val cacheKey = "$cleanId|${quality.name}"
        if (!forceRefresh && !preferFallbackClients && !skipInnerTubePrimary && excludedClients.isEmpty()) {
            synchronized(cache) {
                val cached = cache.get(cacheKey)
                if (cached != null && !cached.isExpired()) {
                    return@withContext Result.success(cached)
                }
            }
        }

        val mutex = perKeyMutexes.computeIfAbsent(cacheKey) { Mutex() }
        mutex.withLock {
            if (!forceRefresh && !preferFallbackClients && !skipInnerTubePrimary && excludedClients.isEmpty()) {
                synchronized(cache) {
                    val cached = cache.get(cacheKey)
                    if (cached != null && !cached.isExpired()) {
                        return@withLock Result.success(cached)
                    }
                }
            }

            runCatching {
                val resolved = extractorOverride?.invoke(cleanId, quality)
                    ?: resolveMultiTier(cleanId, quality, skipInnerTubePrimary, excludedClients)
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
        downloader.updateSessionCredentials(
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
        skipInnerTubePrimary: Boolean,
        excludedClients: Set<String>
    ): ResolvedAudioStream = coroutineScope {
        var lastErr: Throwable? = null
        var firstSuccessMeta: ResolvedAudioStream? = null
        val collectedDescriptors = mutableListOf<AudioCandidateDescriptor>()

        fun extractNewPipeWithOptionalIpv4(): Pair<ResolvedAudioStream, List<AudioCandidateDescriptor>>? {
            return runCatching {
                downloader.preferIpv4ForExtractor = false
                extractViaNewPipeDescriptors(videoId)
            }.onFailure { err ->
                lastErr = err
                if (isVerificationOrTransportError(err)) {
                    runCatching {
                        downloader.preferIpv4ForExtractor = true
                        extractViaNewPipeDescriptors(videoId)
                    }.onSuccess { pair ->
                        return@extractNewPipeWithOptionalIpv4 pair
                    }.onFailure { ipv4Err ->
                        lastErr = ipv4Err
                    }.also {
                        downloader.preferIpv4ForExtractor = false
                    }
                }
            }.getOrNull()
        }

        // Tier 1 (Fastest path, ~200-450ms): Direct racing InnerTube player clients (ANDROID_MUSIC, TVHTML5, ANDROID_VR, IOS).
        // Do NOT launch heavy NewPipe HTML+JS watch scraping unless InnerTube returns empty or explicit deep fallback is requested!
        if (!skipInnerTubePrimary) {
            val innerDescs = innerTubeFallbackProvider?.let { provider ->
                runCatching { provider.invoke(videoId) }
                    .onFailure { if (lastErr == null) lastErr = it }
                    .getOrDefault(emptyList())
            }.orEmpty()
            if (innerDescs.isNotEmpty()) {
                collectedDescriptors.addAll(innerDescs)
            }
        }

        // Tier 2 (Fallback path): Run NewPipeExtractor only if Direct InnerTube yielded no streams or caller bypassed InnerTube primary
        if (collectedDescriptors.isEmpty()) {
            extractNewPipeWithOptionalIpv4()?.let { (meta, descs) ->
                firstSuccessMeta = meta
                collectedDescriptors.addAll(descs)
            }
        }

        // Tier 3 (Emergency recovery): If NewPipe also failed on bot/403 challenge, try Direct InnerTube once if skipped above, then yt-dlp
        if (collectedDescriptors.isEmpty() && skipInnerTubePrimary) {
            val innerDescs = innerTubeFallbackProvider?.let { provider ->
                runCatching { provider.invoke(videoId) }
                    .onFailure { if (lastErr == null) lastErr = it }
                    .getOrDefault(emptyList())
            }.orEmpty()
            if (innerDescs.isNotEmpty()) {
                collectedDescriptors.addAll(innerDescs)
            }
        }

        if (collectedDescriptors.isEmpty()) {
            val ytDlpDescs = runCatching { ytDlpFallbackProvider?.invoke(videoId).orEmpty() }
                .onFailure { if (lastErr == null) lastErr = it }
                .getOrDefault(emptyList())
            if (ytDlpDescs.isNotEmpty()) {
                collectedDescriptors.addAll(ytDlpDescs)
            }
        }

        val uniqueDescriptorsRaw = collectedDescriptors.distinctBy { it.url }
        val nonExcluded = if (excludedClients.isNotEmpty()) {
            uniqueDescriptorsRaw.filter { desc ->
                val cTag = clientTagFromUrl(desc.url)
                cTag.isBlank() || cTag !in excludedClients
            }
        } else uniqueDescriptorsRaw
        val uniqueDescriptors = nonExcluded.ifEmpty { uniqueDescriptorsRaw }
        if (uniqueDescriptors.isEmpty()) {
            throw (lastErr ?: IllegalStateException("No playable audio streams available for this track."))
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

    private fun extractViaNewPipeDescriptors(videoId: String): Pair<ResolvedAudioStream, List<AudioCandidateDescriptor>> {
        ensureInitialized()
        val info = StreamInfo.getInfo(
            ServiceList.YouTube,
            "https://music.youtube.com/watch?v=$videoId"
        )
        val descriptors = info.audioStreams.orEmpty().mapNotNull { it.toDescriptorOrNull() }
        if (descriptors.isEmpty()) {
            throw IllegalStateException("No audio-only streams available for this track.")
        }
        val dummyMeta = ResolvedAudioStream(
            videoId = videoId,
            url = descriptors.first().url,
            mimeType = descriptors.first().mimeType,
            bitrateKbps = descriptors.first().bitrateKbps,
            qualityLabel = "",
            resolvedAtMs = System.currentTimeMillis(),
            expiresAtMs = System.currentTimeMillis() + MAX_CACHE_TTL_MS,
            durationMs = info.duration.coerceAtLeast(0L) * 1000L,
            title = info.name?.takeIf { it.isNotBlank() },
            artist = info.uploaderName?.takeIf { it.isNotBlank() },
            artworkUrl = info.thumbnails.maxByOrNull { it.width }?.url
        )
        return dummyMeta to descriptors
    }

    private fun isVerificationOrTransportError(err: Throwable): Boolean {
        val msg = (err.message ?: "").lowercase()
        return "login_required" in msg ||
            "not a bot" in msg ||
            "sign in to confirm" in msg ||
            "403" in msg ||
            "429" in msg ||
            "timeout" in msg ||
            "connect" in msg ||
            "reset" in msg
    }

    private fun AudioStream.toDescriptorOrNull(): AudioCandidateDescriptor? {
        if (!isUrl) return null
        val streamUrl = content.trim()
        if (streamUrl.isBlank()) return null

        val fmt = format
        val fmtName = when (fmt) {
            MediaFormat.WEBMA_OPUS -> "WebM Opus"
            MediaFormat.OPUS -> "Opus"
            MediaFormat.WEBMA -> "WebM Audio"
            MediaFormat.M4A -> "M4A AAC"
            MediaFormat.MP3 -> "MP3"
            MediaFormat.OGG -> "OGG"
            else -> fmt?.name ?: "Audio"
        }
        val mime = fmt?.mimeType ?: if (fmt == MediaFormat.M4A) "audio/mp4" else "audio/webm"
        val isProgressive = deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP
        val isOpus = fmt == MediaFormat.WEBMA_OPUS || fmt == MediaFormat.OPUS || fmt == MediaFormat.WEBMA
        val isM4a = fmt == MediaFormat.M4A
        val kbps = when {
            averageBitrate > 0 -> averageBitrate
            else -> 128
        }

        return AudioCandidateDescriptor(
            url = streamUrl,
            formatName = fmtName,
            mimeType = mime,
            bitrateKbps = kbps,
            isProgressiveHttp = isProgressive,
            isOpusContainer = isOpus,
            isM4aContainer = isM4a,
            itag = itag.takeIf { it > 0 } ?: runCatching { Uri.parse(streamUrl).getQueryParameter("itag")?.toIntOrNull() }.getOrNull()
        )
    }

    companion object {
        private const val MAX_CACHE_TTL_MS = 35L * 60L * 1000L // 35 min keeps mobile/Wi-Fi CG-NAT URLs fresh
        private const val HIGH_TIER_NEWPIPE_COALESCE_MS = 1_100L

        fun clientTagFromUrl(url: String): String =
            runCatching { Uri.parse(url).getQueryParameter("c")?.uppercase() }.getOrNull().orEmpty()

        fun rankAudioCandidates(
            candidates: List<AudioCandidateDescriptor>,
            quality: OnlineStreamQuality
        ): List<AudioCandidateDescriptor> {
            // Prioritize full-song unrestricted clients (VISIONOS, TVHTML5, ANDROID_MUSIC, ANDROID_VR, WEB)
            // over iOS / plain ANDROID URLs (which YouTube caps at ~1 MB with 403 without a PO token), keeping them strictly as fallback.
            fun isUnrestrictedFullSongCandidate(desc: AudioCandidateDescriptor): Boolean {
                val c = clientTagFromUrl(desc.url)
                return c != "IOS" && c != "ANDROID"
            }

            return when (quality) {
                OnlineStreamQuality.HIGH_AAC -> {
                    val primaryOrdered = candidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.isM4aContainer && (it.itag == 141 || it.bitrateKbps >= 200) }
                            .thenByDescending { it.bitrateKbps >= 200 }
                            .thenByDescending { it.isM4aContainer }
                            .thenByDescending { it.bitrateKbps }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
                OnlineStreamQuality.HIGH_OPUS -> {
                    val primaryOrdered = candidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.isOpusContainer && (it.itag == 774 || it.bitrateKbps >= 200) }
                            .thenByDescending { it.bitrateKbps >= 200 }
                            .thenByDescending { it.isOpusContainer }
                            .thenByDescending { it.bitrateKbps }
                            .thenByDescending { it.isM4aContainer }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
                OnlineStreamQuality.MEDIUM -> {
                    val primaryOrdered = candidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.bitrateKbps in 96..170 }
                            .thenByDescending { it.isM4aContainer && it.bitrateKbps in 96..160 }
                            .thenBy { kotlin.math.abs(it.bitrateKbps - 129) }
                            .thenByDescending { it.isOpusContainer }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
                OnlineStreamQuality.LOW -> {
                    val primaryOrdered = candidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.bitrateKbps in 36..85 }
                            .thenBy { kotlin.math.abs(it.bitrateKbps.coerceAtLeast(1) - 66) }
                            .thenBy { it.bitrateKbps.coerceAtLeast(1) }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
            }
        }

        private fun interleaveImmediateFallback(primaryOrdered: List<AudioCandidateDescriptor>): List<AudioCandidateDescriptor> {
            if (primaryOrdered.size <= 2) return primaryOrdered
            val best = primaryOrdered.first()
            val bestClient = runCatching { Uri.parse(best.url).getQueryParameter("c")?.uppercase() }.getOrNull().orEmpty()
            val remaining = primaryOrdered.drop(1)
            val fallback = remaining.sortedWith(
                compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                    .thenByDescending {
                        val c = runCatching { Uri.parse(it.url).getQueryParameter("c")?.uppercase() }.getOrNull().orEmpty()
                        bestClient.isNotBlank() && c.isNotBlank() && c != bestClient
                    }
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
