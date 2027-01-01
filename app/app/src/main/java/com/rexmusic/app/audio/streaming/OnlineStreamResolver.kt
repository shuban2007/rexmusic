package com.rexmusic.app.audio.streaming

import android.net.Uri
import android.util.LruCache
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.ResolvedAudioStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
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
import java.util.concurrent.Executors
import kotlin.coroutines.resume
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
 * Fast multi-tier audio-only stream resolver powered by racing direct InnerTube clients
 * (`VISIONOS`, `ANDROID_MUSIC`, `TVHTML5`, `ANDROID_VR`) with `NewPipeExtractor v0.27.1`
 * ([RexNewPipeDownloader]) fallback and optional CLI `yt-dlp` emergency recovery:
 * - Tier 1 (~200-450ms): Direct racing InnerTube player descriptors (zero HTML/JS scrape)
 * - Tier 2: NewPipeExtractor v0.27.1 with IPv4 retry fallback when Tier 1 yields no streams or is bypassed
 * - Tier 3: CLI yt-dlp emergency fallback if both Tier 1 & Tier 2 fail
 * - Strictly filters for `audio/` progressive streams and prioritizes stable Opus (`itag=251`) / AAC (`itag=140`)
 * - Caches active URLs briefly (capped at 35 min) and invalidates cleanly on 403 / 410 / stall refresh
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
    private var innerTubeExcludedProvider: (suspend (videoId: String, excludedClients: Set<String>) -> List<AudioCandidateDescriptor>)? = null
    @Volatile
    private var secondaryInnerTubeProvider: (suspend (videoId: String, excludedClients: Set<String>) -> List<AudioCandidateDescriptor>)? = null
    @Volatile
    private var ytDlpFallbackProvider: (suspend (videoId: String) -> List<AudioCandidateDescriptor>)? = null

    fun registerFallbackProviders(
        innerTubeProvider: suspend (videoId: String) -> List<AudioCandidateDescriptor>,
        ytDlpProvider: suspend (videoId: String) -> List<AudioCandidateDescriptor>
    ) {
        this.innerTubeFallbackProvider = innerTubeProvider
        this.ytDlpFallbackProvider = ytDlpProvider
    }

    fun registerMultiRuntimeProviders(
        primaryInnerTubeProvider: suspend (videoId: String, excludedClients: Set<String>) -> List<AudioCandidateDescriptor>,
        secondaryInnerTubeProvider: suspend (videoId: String, excludedClients: Set<String>) -> List<AudioCandidateDescriptor>,
        ytDlpProvider: suspend (videoId: String) -> List<AudioCandidateDescriptor>
    ) {
        this.innerTubeExcludedProvider = primaryInnerTubeProvider
        this.innerTubeFallbackProvider = { vid -> primaryInnerTubeProvider(vid, emptySet()) }
        this.secondaryInnerTubeProvider = secondaryInnerTubeProvider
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

    suspend fun warmUp() {
        withContext(Dispatchers.IO) {
            runCatching { ensureInitialized() }
        }
    }

    suspend fun resolveAudioStream(
        videoId: String,
        quality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC,
        forceRefresh: Boolean = false,
        preferFallbackClients: Boolean = false,
        skipInnerTubePrimary: Boolean = false,
        excludedClients: Set<String> = emptySet(),
        preferYtDlpPrimary: Boolean = false,
        useSecondaryInnerTube: Boolean = false,
        strictSingleTier: Boolean = false
    ): Result<ResolvedAudioStream> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Missing YouTube video ID."))
        }

        val cacheKey = "$cleanId|${quality.name}"
        if (!forceRefresh && !preferFallbackClients && !skipInnerTubePrimary && !useSecondaryInnerTube && excludedClients.isEmpty()) {
            synchronized(cache) {
                val cached = cache.get(cacheKey)
                if (cached != null && !cached.isExpired()) {
                    return@withContext Result.success(cached)
                }
            }
        }

        val mutex = perKeyMutexes.computeIfAbsent(cacheKey) { Mutex() }
        mutex.withLock {
            if (!forceRefresh && !preferFallbackClients && !skipInnerTubePrimary && !useSecondaryInnerTube && excludedClients.isEmpty()) {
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
                        skipInnerTubePrimary = skipInnerTubePrimary,
                        excludedClients = excludedClients,
                        preferYtDlpPrimary = preferYtDlpPrimary,
                        useSecondaryInnerTube = useSecondaryInnerTube,
                        strictSingleTier = strictSingleTier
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
        excludedClients: Set<String>,
        preferYtDlpPrimary: Boolean = false,
        useSecondaryInnerTube: Boolean = false,
        strictSingleTier: Boolean = false
    ): ResolvedAudioStream = coroutineScope {
        var lastErr: Throwable? = null
        var firstSuccessMeta: ResolvedAudioStream? = null
        val collectedDescriptors = mutableListOf<AudioCandidateDescriptor>()
        val combinedExcluded = (excludedClients + InnerTubeClientHealthTracker.penalizedClients()).filter { it.isNotBlank() }.toSet()

        fun filterAcceptable(list: List<AudioCandidateDescriptor>): List<AudioCandidateDescriptor> {
            val audio = list.filter { it.mimeType.startsWith("audio/", ignoreCase = true) }.ifEmpty { list }
            if (excludedClients.isEmpty()) return audio
            return audio.filter { desc ->
                val cTag = clientTagFromUrl(desc.url)
                cTag.isBlank() || cTag !in excludedClients
            }
        }

        fun preferUnpenalized(list: List<AudioCandidateDescriptor>): List<AudioCandidateDescriptor> {
            val base = filterAcceptable(list)
            val healthy = base.filter { desc ->
                val cTag = clientTagFromUrl(desc.url)
                cTag.isBlank() || cTag !in combinedExcluded
            }
            return healthy.ifEmpty { base }
        }

        // Spotify mode explicit override / recovery path: resolve via bundled yt-dlp with bounded timeout
        if (preferYtDlpPrimary) {
            val ytDlpDescs = withTimeoutOrNull(YT_DLP_TIMEOUT_MS) {
                runCatching { ytDlpFallbackProvider?.invoke(videoId).orEmpty() }
                    .onFailure { if (lastErr == null) lastErr = it }
                    .getOrDefault(emptyList())
            }.orEmpty()
            val usable = filterAcceptable(ytDlpDescs)
            if (usable.isNotEmpty()) {
                collectedDescriptors.addAll(usable)
            }
        }

        suspend fun extractNewPipeBoundedWithOptionalIpv4(): Pair<ResolvedAudioStream, List<AudioCandidateDescriptor>>? {
            return withTimeoutOrNull(NEWPIPE_EXTRACTOR_TIMEOUT_MS) {
                suspendCancellableCoroutine { cont ->
                    val future = newPipeExecutor.submit {
                        val out = runCatching {
                            downloader.preferIpv4ForExtractor = false
                            extractViaNewPipeDescriptors(videoId)
                        }.recoverCatching { err ->
                            lastErr = err
                            if (isVerificationOrTransportError(err) && !Thread.currentThread().isInterrupted) {
                                try {
                                    downloader.preferIpv4ForExtractor = true
                                    extractViaNewPipeDescriptors(videoId)
                                } finally {
                                    downloader.preferIpv4ForExtractor = false
                                }
                            } else {
                                throw err
                            }
                        }.onFailure { err ->
                            lastErr = err
                        }.getOrNull()
                        if (cont.isActive) cont.resume(out)
                    }
                    cont.invokeOnCancellation {
                        future.cancel(true)
                    }
                }
            }
        }

        suspend fun invokePrimaryInnerTube(exclude: Set<String>): List<AudioCandidateDescriptor> {
            return withTimeoutOrNull(PRIMARY_INNERTUBE_TIMEOUT_MS) {
                val exclProvider = innerTubeExcludedProvider
                if (exclProvider != null) {
                    runCatching { exclProvider.invoke(videoId, exclude) }
                        .onFailure { if (lastErr == null) lastErr = it }
                        .getOrDefault(emptyList())
                } else {
                    innerTubeFallbackProvider?.let { provider ->
                        runCatching { provider.invoke(videoId) }
                            .onFailure { if (lastErr == null) lastErr = it }
                            .getOrDefault(emptyList())
                    }.orEmpty()
                }
            }.orEmpty()
        }

        suspend fun invokeSecondaryInnerTube(exclude: Set<String>): List<AudioCandidateDescriptor> {
            val sec = secondaryInnerTubeProvider ?: return emptyList()
            return withTimeoutOrNull(SECONDARY_INNERTUBE_TIMEOUT_MS) {
                runCatching { sec.invoke(videoId, exclude) }
                    .onFailure { if (lastErr == null) lastErr = it }
                    .getOrDefault(emptyList())
            }.orEmpty()
        }

        // Strict single-tier mode (used during recovery so each attempt stays fast and bounded)
        if (strictSingleTier) {
            when {
                preferYtDlpPrimary -> Unit // already attempted above
                useSecondaryInnerTube -> {
                    val secDescs = preferUnpenalized(invokeSecondaryInnerTube(combinedExcluded))
                    if (secDescs.isNotEmpty()) collectedDescriptors.addAll(secDescs)
                }
                skipInnerTubePrimary -> {
                    extractNewPipeBoundedWithOptionalIpv4()?.let { (meta, descs) ->
                        val usable = preferUnpenalized(descs)
                        if (usable.isNotEmpty()) {
                            firstSuccessMeta = meta
                            collectedDescriptors.addAll(usable)
                        }
                    }
                }
                else -> {
                    val innerDescs = preferUnpenalized(invokePrimaryInnerTube(combinedExcluded))
                    if (innerDescs.isNotEmpty()) collectedDescriptors.addAll(innerDescs)
                }
            }
        } else {
            // Tier 1 (Fastest path: Primary InnerTube racing client pool — 200-450ms)
            if (collectedDescriptors.isEmpty() && !skipInnerTubePrimary && !useSecondaryInnerTube) {
                val innerDescs = preferUnpenalized(invokePrimaryInnerTube(combinedExcluded))
                if (innerDescs.isNotEmpty()) {
                    collectedDescriptors.addAll(innerDescs)
                }
            }

            // Tier 1B (Secondary InnerTube Runtime: independent HTTP pool + fresh visitorData + backup client matrix)
            if (collectedDescriptors.isEmpty() && !skipInnerTubePrimary) {
                val secondaryDescs = preferUnpenalized(invokeSecondaryInnerTube(combinedExcluded))
                if (secondaryDescs.isNotEmpty()) {
                    collectedDescriptors.addAll(secondaryDescs)
                }
            }

            // Tier 2 (Fallback path): Bounded NewPipeExtractor v0.27.1 if InnerTube layers yielded no usable streams
            if (collectedDescriptors.isEmpty()) {
                extractNewPipeBoundedWithOptionalIpv4()?.let { (meta, descs) ->
                    val usable = preferUnpenalized(descs)
                    if (usable.isNotEmpty()) {
                        firstSuccessMeta = meta
                        collectedDescriptors.addAll(usable)
                    }
                }
            }

            // Tier 3 (Emergency recovery): If NewPipe failed and InnerTube was skipped, try Secondary then Primary InnerTube, then bundled yt-dlp
            if (collectedDescriptors.isEmpty() && skipInnerTubePrimary) {
                val secondaryDescs = preferUnpenalized(invokeSecondaryInnerTube(combinedExcluded))
                if (secondaryDescs.isNotEmpty()) {
                    collectedDescriptors.addAll(secondaryDescs)
                } else {
                    val primaryDescs = preferUnpenalized(invokePrimaryInnerTube(combinedExcluded))
                    if (primaryDescs.isNotEmpty()) {
                        collectedDescriptors.addAll(primaryDescs)
                    }
                }
            }

            if (collectedDescriptors.isEmpty() && !preferYtDlpPrimary) {
                val ytDlpDescs = withTimeoutOrNull(YT_DLP_TIMEOUT_MS) {
                    runCatching { ytDlpFallbackProvider?.invoke(videoId).orEmpty() }
                        .onFailure { if (lastErr == null) lastErr = it }
                        .getOrDefault(emptyList())
                }.orEmpty()
                val usable = filterAcceptable(ytDlpDescs)
                if (usable.isNotEmpty()) {
                    collectedDescriptors.addAll(usable)
                } else if (ytDlpDescs.isNotEmpty()) {
                    collectedDescriptors.addAll(ytDlpDescs)
                }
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
        val uniqueDescriptors = if (excludedClients.isEmpty()) audioOnlyDescriptors else nonExcluded
        if (uniqueDescriptors.isEmpty()) {
            throw (lastErr ?: IllegalStateException("No playable non-blocked audio streams found for this track."))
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
        internal const val PRIMARY_INNERTUBE_TIMEOUT_MS = 3_200L
        internal const val SECONDARY_INNERTUBE_TIMEOUT_MS = 3_800L
        internal const val NEWPIPE_EXTRACTOR_TIMEOUT_MS = 6_000L
        internal const val YT_DLP_TIMEOUT_MS = 10_000L

        private val newPipeExecutor = Executors.newFixedThreadPool(2) { r ->
            Thread(r, "rex-newpipe-extractor").apply { isDaemon = true }
        }

        private val FLAKY_OR_PO_TOKEN_CLIENTS = setOf(
            "IOS",
            "ANDROID",
            "ANDROID_CREATOR",
            "ANDROID_TESTSUITE",
            "MWEB",
            "TVHTML5_SIMPLY_EMBEDDED_PLAYER"
        )

        fun clientTagFromUrl(url: String): String =
            runCatching { Uri.parse(url).getQueryParameter("c")?.uppercase() }.getOrNull().orEmpty()

        fun rankAudioCandidates(
            candidates: List<AudioCandidateDescriptor>,
            quality: OnlineStreamQuality
        ): List<AudioCandidateDescriptor> {
            val audioCandidates = candidates
                .filter { it.mimeType.startsWith("audio/", ignoreCase = true) }
                .ifEmpty { candidates }

            // Prioritize full-song unrestricted clients (VISIONOS, TVHTML5, ANDROID_MUSIC, ANDROID_VR, WEB_EMBEDDED_PLAYER, WEB_REMIX)
            // over PO-token / mid-song-drop clients (IOS, ANDROID, ANDROID_CREATOR, ANDROID_TESTSUITE, MWEB), keeping them strictly as fallback.
            fun isUnrestrictedFullSongCandidate(desc: AudioCandidateDescriptor): Boolean {
                val c = clientTagFromUrl(desc.url)
                return c !in FLAKY_OR_PO_TOKEN_CLIENTS
            }

            fun isStableOpusOrAac(desc: AudioCandidateDescriptor): Boolean =
                desc.itag == 251 || desc.itag == 140

            return when (quality) {
                OnlineStreamQuality.HIGH_AAC -> {
                    val primaryOrdered = audioCandidates.sortedWith(
                        compareByDescending<AudioCandidateDescriptor> { it.isProgressiveHttp }
                            .thenByDescending { isUnrestrictedFullSongCandidate(it) }
                            .thenByDescending { it.isM4aContainer && (it.itag == 141 || it.bitrateKbps >= 200) }
                            .thenByDescending { it.bitrateKbps >= 200 }
                            .thenByDescending { isStableOpusOrAac(it) }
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
                            .thenByDescending { it.bitrateKbps >= 200 }
                            .thenByDescending { isStableOpusOrAac(it) }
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
                            .thenByDescending { isStableOpusOrAac(it) }
                            .thenByDescending { it.bitrateKbps in 96..170 }
                            .thenByDescending { it.isM4aContainer && it.bitrateKbps in 96..160 }
                            .thenBy { kotlin.math.abs(it.bitrateKbps - 129) }
                            .thenByDescending { it.isOpusContainer }
                    )
                    interleaveImmediateFallback(primaryOrdered)
                }
                OnlineStreamQuality.LOW -> {
                    val primaryOrdered = audioCandidates.sortedWith(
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
