package com.rexmusic.app.audio.streaming

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tracks per-client InnerTube stream health (`403` / `410` / `429`) across tracks on the active
 * network so a client blocked by YouTube's bot/PO-token rules is automatically deprioritized for
 * [PENALTY_WINDOW_MS] instead of causing repeated HTTP 403 failures on every song.
 */
object InnerTubeClientHealthTracker {

    private const val PENALTY_WINDOW_MS = 120_000L
    private const val FAILURES_BEFORE_PENALTY = 2

    private data class ClientHealth(
        val consecutiveFailures: AtomicInteger = AtomicInteger(0),
        val penaltyUntilMs: AtomicLong = AtomicLong(0L)
    )

    private val healthByClient = ConcurrentHashMap<String, ClientHealth>()

    fun recordClientSuccess(clientTag: String) {
        val clean = clientTag.trim().uppercase()
        if (clean.isBlank()) return
        val h = healthByClient[clean] ?: return
        h.consecutiveFailures.set(0)
        h.penaltyUntilMs.set(0L)
    }

    fun recordClient403OrBlock(
        clientTag: String,
        nowMs: Long = System.currentTimeMillis(),
        immediatePenalty: Boolean = false
    ) {
        val clean = clientTag.trim().uppercase()
        if (clean.isBlank()) return
        val h = healthByClient.computeIfAbsent(clean) { ClientHealth() }
        val fails = h.consecutiveFailures.incrementAndGet()
        if (immediatePenalty || fails >= FAILURES_BEFORE_PENALTY) {
            h.penaltyUntilMs.set(nowMs + PENALTY_WINDOW_MS)
        }
    }

    fun isClientPenalized(clientTag: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = clientTag.trim().uppercase()
        if (clean.isBlank()) return false
        val h = healthByClient[clean] ?: return false
        val until = h.penaltyUntilMs.get()
        if (until <= 0L) return false
        if (nowMs >= until) {
            h.penaltyUntilMs.set(0L)
            h.consecutiveFailures.set(0)
            return false
        }
        return true
    }

    fun penalizedClients(nowMs: Long = System.currentTimeMillis()): Set<String> =
        healthByClient.keys.filterTo(LinkedHashSet()) { isClientPenalized(it, nowMs) }

    fun resetForTest() {
        healthByClient.clear()
    }
}

/**
 * Independent Secondary InnerTube Runtime used as a fast backup layer whenever the primary
 * InnerTube client pool (`VISIONOS`, `ANDROID_MUSIC`, `TVHTML5`, `ANDROID_VR`) gets rate-limited,
 * stalled, or returns HTTP 403/410 on a specific track or network.
 *
 * Isolation guarantees:
 * - Dedicated [OkHttpClient] connection pool (strict IPv4 DNS, separate keep-alive sockets).
 * - Independent `visitorData` cache fetched freshly from `youtubei/v1/visitor_id`.
 * - Distinct backup InnerTube client profiles (`WEB_EMBEDDED_PLAYER`, `ANDROID_CREATOR`, `MWEB`,
 *   `ANDROID_TESTSUITE`, `TVHTML5_SIMPLY_EMBEDDED_PLAYER`, `WEB_REMIX`).
 * - Honors `excludedClients` before firing requests so already-403'd clients are never re-raced.
 */
@Singleton
class SecondaryInnerTubeRuntime @Inject constructor(
    baseOkHttpClient: OkHttpClient
) {
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaType = "application/json; charset=utf-8".toMediaType()

    private val backupHttpClient: OkHttpClient by lazy {
        val strictIpv4Dns = Dns { host ->
            val all = Dns.SYSTEM.lookup(host)
            all.filterIsInstance<Inet4Address>().ifEmpty { all }
        }
        baseOkHttpClient.newBuilder()
            .apply { interceptors().clear() }
            .dns(strictIpv4Dns)
            .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
            .retryOnConnectionFailure(true)
            .connectTimeout(3_000, TimeUnit.MILLISECONDS)
            .readTimeout(4_000, TimeUnit.MILLISECONDS)
            .writeTimeout(3_000, TimeUnit.MILLISECONDS)
            .callTimeout(5_000, TimeUnit.MILLISECONDS)
            .build()
    }

    private val visitorLock = Any()
    @Volatile private var secondaryVisitorData: String = ""
    @Volatile private var secondaryVisitorAtMs: Long = 0L

    private fun refreshSecondaryVisitorData(baseOrigin: String): String {
        val now = System.currentTimeMillis()
        val cached = secondaryVisitorData
        if (cached.isNotBlank() && now - secondaryVisitorAtMs < 15L * 60_000L) {
            return cached
        }
        synchronized(visitorLock) {
            val recheck = secondaryVisitorData
            val nowInner = System.currentTimeMillis()
            if (recheck.isNotBlank() && nowInner - secondaryVisitorAtMs < 15L * 60_000L) {
                return recheck
            }
            val payload = buildJsonObject {
                put(
                    "context",
                    buildJsonObject {
                        put(
                            "client",
                            buildJsonObject {
                                put("clientName", "MWEB")
                                put("clientVersion", "2.20250312.01.00")
                                put("hl", "en")
                                put("gl", "US")
                            }
                        )
                    }
                )
            }
            val req = Request.Builder()
                .url("$baseOrigin/youtubei/v1/visitor_id?prettyPrint=false")
                .post(payload.toString().toRequestBody(mediaType))
                .header("User-Agent", MWEB_UA)
                .header("Origin", baseOrigin)
                .header("Accept", "application/json")
                .build()
            val fetched = runCatching {
                backupHttpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use ""
                    val root = jsonParser.parseToJsonElement(resp.body.string()).jsonObject
                    (root["responseContext"] as? JsonObject)
                        ?.get("visitorData")
                        ?.jsonPrimitive
                        ?.content
                        ?.trim()
                        .orEmpty()
                }
            }.getOrDefault("")
            if (fetched.isNotBlank()) {
                secondaryVisitorData = fetched
                secondaryVisitorAtMs = nowInner
            }
            return secondaryVisitorData
        }
    }

    fun invalidateVisitorData() {
        synchronized(visitorLock) {
            secondaryVisitorData = ""
            secondaryVisitorAtMs = 0L
        }
    }

    suspend fun resolveBackupPlayerDescriptors(
        videoId: String,
        excludedClients: Set<String> = emptySet(),
        cookieHeader: String = "",
        sapisidAuthHeader: String? = null,
        authUserIndex: String = "0",
        baseOriginOverride: String? = null
    ): List<AudioCandidateDescriptor> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isBlank()) return@withContext emptyList()

        val wwwOrigin = baseOriginOverride?.trimEnd('/') ?: "https://www.youtube.com"
        val ytmOrigin = baseOriginOverride?.trimEnd('/') ?: "https://music.youtube.com"
        val visitorData = refreshSecondaryVisitorData(wwwOrigin)

        data class BackupClientProfile(
            val clientName: String,
            val clientVersion: String,
            val origin: String,
            val headerClientId: String,
            val userAgent: String,
            val thirdPartyEmbedUrl: String? = null,
            val extraClientFields: Map<String, String> = emptyMap(),
            val includeAuth: Boolean = false
        )

        val allProfiles = listOf(
            BackupClientProfile(
                clientName = "WEB_EMBEDDED_PLAYER",
                clientVersion = "1.20250312.01.00",
                origin = wwwOrigin,
                headerClientId = "56",
                userAgent = DESKTOP_UA,
                thirdPartyEmbedUrl = "https://www.youtube.com/embed/$cleanId"
            ),
            BackupClientProfile(
                clientName = "WEB_REMIX",
                clientVersion = "1.20250312.01.00",
                origin = ytmOrigin,
                headerClientId = "67",
                userAgent = DESKTOP_UA,
                includeAuth = true
            ),
            BackupClientProfile(
                clientName = "ANDROID_CREATOR",
                clientVersion = "24.30.100",
                origin = wwwOrigin,
                headerClientId = "14",
                userAgent = ANDROID_CREATOR_UA,
                extraClientFields = mapOf("osName" to "Android", "osVersion" to "14")
            ),
            BackupClientProfile(
                clientName = "MWEB",
                clientVersion = "2.20250312.01.00",
                origin = wwwOrigin,
                headerClientId = "2",
                userAgent = MWEB_UA
            ),
            BackupClientProfile(
                clientName = "ANDROID_TESTSUITE",
                clientVersion = "1.9",
                origin = wwwOrigin,
                headerClientId = "30",
                userAgent = ANDROID_TESTSUITE_UA,
                extraClientFields = mapOf("osName" to "Android", "osVersion" to "12")
            ),
            BackupClientProfile(
                clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                clientVersion = "2.0",
                origin = wwwOrigin,
                headerClientId = "85",
                userAgent = TV_UA,
                thirdPartyEmbedUrl = "https://www.youtube.com/"
            )
        )

        val filtered = allProfiles.filterNot { it.clientName.uppercase() in excludedClients }
        val profiles = filtered.ifEmpty { allProfiles }
        val resultsChannel = Channel<List<AudioCandidateDescriptor>>(profiles.size)
        val collected = mutableListOf<AudioCandidateDescriptor>()

        coroutineScope {
            val jobs = profiles.map { profile ->
                launch(Dispatchers.IO) {
                    val payload = buildJsonObject {
                        put(
                            "context",
                            buildJsonObject {
                                put(
                                    "client",
                                    buildJsonObject {
                                        put("clientName", profile.clientName)
                                        put("clientVersion", profile.clientVersion)
                                        put("hl", "en")
                                        put("gl", "US")
                                        profile.extraClientFields.forEach { (k, v) -> put(k, v) }
                                        if (visitorData.isNotBlank()) put("visitorData", visitorData)
                                    }
                                )
                                if (!profile.thirdPartyEmbedUrl.isNullOrBlank()) {
                                    put(
                                        "thirdParty",
                                        buildJsonObject {
                                            put("embedUrl", profile.thirdPartyEmbedUrl)
                                        }
                                    )
                                }
                            }
                        )
                        put("videoId", cleanId)
                        put("contentCheckOk", true)
                        put("racyCheckOk", true)
                    }

                    val reqBuilder = Request.Builder()
                        .url("${profile.origin}/youtubei/v1/player?prettyPrint=false")
                        .post(payload.toString().toRequestBody(mediaType))
                        .header("User-Agent", profile.userAgent)
                        .header("Origin", profile.origin)
                        .header("Referer", "${profile.origin}/")
                        .header("X-Youtube-Client-Name", profile.headerClientId)
                        .header("X-Youtube-Client-Version", profile.clientVersion)
                        .header("Accept", "application/json")
                    if (visitorData.isNotBlank()) {
                        reqBuilder.header("X-Goog-Visitor-Id", visitorData)
                    }
                    if (profile.includeAuth && cookieHeader.isNotBlank() && !sapisidAuthHeader.isNullOrBlank()) {
                        reqBuilder.header("Authorization", sapisidAuthHeader)
                        reqBuilder.header("Cookie", cookieHeader)
                        reqBuilder.header("X-Goog-AuthUser", authUserIndex.ifBlank { "0" })
                    }

                    val clientOut = mutableListOf<AudioCandidateDescriptor>()
                    runCatching {
                        backupHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                            if (resp.code == 429) {
                                InnerTubeClientHealthTracker.recordClient403OrBlock(profile.clientName, immediatePenalty = true)
                                return@use
                            }
                            if (!resp.isSuccessful) return@use
                            val root = jsonParser.parseToJsonElement(resp.body.string()).jsonObject
                            val status = root["playabilityStatus"]?.asObj()?.get("status")?.asStr().orEmpty()
                            if (status != "OK") return@use
                            val adaptive = (root["streamingData"]?.asObj()?.get("adaptiveFormats") as? JsonArray).orEmpty()
                            for (fmtEl in adaptive) {
                                val obj = fmtEl.asObj() ?: continue
                                val directUrl = obj["url"]?.asStr()?.trim().orEmpty()
                                if (!directUrl.startsWith("http")) continue
                                val rawMime = obj["mimeType"]?.asStr().orEmpty()
                                if (!rawMime.startsWith("audio/", ignoreCase = true)) continue
                                val cleanMime = rawMime.substringBefore(';').trim().ifBlank { "audio/mp4" }
                                val kbps = ((obj["bitrate"]?.jsonPrimitive?.content?.toLongOrNull() ?: 128_000L) / 1000L).toInt()
                                val itagVal = obj["itag"]?.jsonPrimitive?.content?.toIntOrNull()
                                val isOpus = "webm" in cleanMime.lowercase() || "opus" in rawMime.lowercase()
                                val isM4a = "mp4" in cleanMime.lowercase() || "mp4a" in rawMime.lowercase()
                                val fmtName = if (isM4a) "M4A AAC" else if (isOpus) "WebM Opus" else "Audio"
                                clientOut.add(
                                    AudioCandidateDescriptor(
                                        url = directUrl,
                                        formatName = fmtName,
                                        mimeType = cleanMime,
                                        bitrateKbps = kbps.coerceAtLeast(48),
                                        isProgressiveHttp = true,
                                        isOpusContainer = isOpus,
                                        isM4aContainer = isM4a,
                                        itag = itagVal
                                    )
                                )
                            }
                        }
                    }
                    resultsChannel.trySend(clientOut)
                }
            }

            var completed = 0
            val deadlineMs = 2_800L
            val started = System.currentTimeMillis()
            while (completed < profiles.size) {
                val hasFreshHit = collected.any { desc ->
                    val tag = runCatching { Uri.parse(desc.url).getQueryParameter("c")?.uppercase() }.getOrNull().orEmpty()
                    tag.isBlank() || tag !in excludedClients
                }
                val elapsed = System.currentTimeMillis() - started
                val waitMs = if (hasFreshHit) 220L else (deadlineMs - elapsed).coerceAtLeast(1L)
                if (elapsed >= deadlineMs) break
                val batch = withTimeoutOrNull(waitMs) { resultsChannel.receive() } ?: break
                completed++
                if (batch.isNotEmpty()) collected.addAll(batch)
            }
            jobs.forEach { it.cancel() }
        }

        collected.distinctBy { it.url }
    }

    private fun JsonElement?.asObj(): JsonObject? = this as? JsonObject
    private fun JsonElement?.asStr(): String? = runCatching { this?.jsonPrimitive?.content }.getOrNull()

    companion object {
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val MWEB_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val ANDROID_CREATOR_UA =
            "com.google.android.apps.youtube.creator/24.30.100 (Linux; U; Android 14; en_US) gzip"
        private const val ANDROID_TESTSUITE_UA =
            "com.google.android.youtube/1.9 (Linux; U; Android 12; en_US) gzip"
        private const val TV_UA =
            "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
    }
}
