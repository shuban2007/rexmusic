package com.rexmusic.app.data.youtube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.MessageDigest

data class ParsedYouTubeAccountInfo(
    val displayName: String,
    val handleOrEmail: String = "",
    val avatarUrl: String? = null
)

data class ParsedYouTubePlaylistSummary(
    val browseId: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val trackCountHint: Int = 0,
    val isLikedSongs: Boolean = false
)

data class ParsedYouTubeTrackItem(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String? = null
)

data class ParsedYouTubePlaylistPage(
    val items: List<ParsedYouTubeTrackItem>,
    val nextContinuationToken: String? = null
)

data class ParsedYouTubeDirectoryPage(
    val playlists: List<ParsedYouTubePlaylistSummary>,
    val nextContinuationToken: String? = null
)

data class ParsedWebRemixPageConfig(
    val clientVersion: String = "",
    val visitorData: String = "",
    val dataSyncId: String = "",
    val authUserIndex: String = "0"
)

object YouTubeMusicInnerTubeParser {

    const val YTM_ORIGIN = "https://music.youtube.com"
    const val DEFAULT_WEB_REMIX_VERSION = "1.20250317.01.00"
    const val LIKED_SONGS_CANONICAL_BROWSE_ID = "VLLM"

    private val DURATION_REGEX = Regex("""^(?:\d{1,2}:)?\d{1,2}:\d{2}$""")
    private val TRACK_COUNT_REGEX = Regex("""(\d[\d,]*)\s+(?:songs?|tracks?)""", RegexOption.IGNORE_CASE)
    private val YTCFG_VERSION_REGEX = Regex(""""INNERTUBE_CLIENT_VERSION"\s*:\s*"([^"]+)"""")
    private val YTCFG_VISITOR_REGEX = Regex(""""VISITOR_DATA"\s*:\s*"([^"]+)"""")
    private val YTCFG_DATASYNC_REGEX = Regex(""""DATASYNC_ID"\s*:\s*"([^"]+)"""")
    private val YTCFG_SESSION_IDX_REGEX = Regex(""""SESSION_INDEX"\s*:\s*"?(\d+)"?""")

    fun parseWebRemixConfigFromHtml(html: String): ParsedWebRemixPageConfig {
        if (html.isBlank()) return ParsedWebRemixPageConfig()
        return ParsedWebRemixPageConfig(
            clientVersion = YTCFG_VERSION_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty(),
            visitorData = YTCFG_VISITOR_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty(),
            dataSyncId = YTCFG_DATASYNC_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty(),
            authUserIndex = YTCFG_SESSION_IDX_REGEX.find(html)?.groupValues?.getOrNull(1).orEmpty().ifBlank { "0" }
        )
    }

    /**
     * Parses browser cookies from any common representation:
     * - Standard HTTP `Cookie` header (`SID=...; SAPISID=...`)
     * - Netscape `cookies.txt` export (tab-separated lines)
     * - Multi-line `name=value` pastes
     */
    fun parseCookieInput(rawInput: String): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return emptyMap()

        // Strip optional leading "Cookie:" prefix if copied from DevTools headers
        val normalized = if (trimmed.startsWith("cookie:", ignoreCase = true)) {
            trimmed.substringAfter(':').trim()
        } else {
            trimmed
        }

        // Detect Netscape tab-separated cookies.txt lines cleanly
        val lines = normalized.lines()
        val looksNetscape = lines.any { line ->
            val t = line.trim()
            t.isNotBlank() && !t.startsWith('#') && t.count { it == '\t' } >= 6
        }

        if (looksNetscape) {
            for (line in lines) {
                val t = line.trim()
                if (t.isBlank() || t.startsWith("# ")) continue
                val cleanLine = if (t.startsWith("#HttpOnly_", ignoreCase = true)) {
                    t.removePrefix("#HttpOnly_")
                } else if (t.startsWith('#')) {
                    continue
                } else {
                    t
                }
                val parts = cleanLine.split('\t')
                if (parts.size >= 7) {
                    val domain = parts[0].lowercase()
                    val name = parts[5].trim()
                    val value = parts[6].trim()
                    val isGoogleOrYt = "youtube.com" in domain || "google.com" in domain || "googleusercontent.com" in domain
                    if (isGoogleOrYt && name.isNotBlank() && value.isNotBlank()) {
                        result[name] = value
                    }
                }
            }
            if (result.isNotEmpty()) return result
        }

        // Standard semicolon or newline separated key=value pairs
        val chunks = normalized.split(';', '\n', '\r')
        for (chunk in chunks) {
            val part = chunk.trim()
            if (part.isBlank()) continue
            val eqIdx = part.indexOf('=')
            if (eqIdx <= 0) continue
            val key = part.substring(0, eqIdx).trim()
            val value = part.substring(eqIdx + 1).trim().removeSurrounding("\"")
            if (key.isNotBlank() && !key.equals("cookie", ignoreCase = true)) {
                result[key] = value
            }
        }
        return result
    }

    fun serializeCookieHeader(cookieMap: Map<String, String>): String {
        return cookieMap.entries
            .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
            .joinToString("; ") { (k, v) -> "$k=$v" }
    }

    fun extractPrimarySapisid(cookieMap: Map<String, String>): String? {
        return cookieMap["SAPISID"]?.takeIf { it.isNotBlank() }
            ?: cookieMap["__Secure-3PAPISID"]?.takeIf { it.isNotBlank() }
            ?: cookieMap["__Secure-1PAPISID"]?.takeIf { it.isNotBlank() }
            ?: cookieMap["APISID"]?.takeIf { it.isNotBlank() }
    }

    fun hasAuthenticatedSessionCookies(cookieMap: Map<String, String>): Boolean {
        val hasSapisid = !extractPrimarySapisid(cookieMap).isNullOrBlank()
        val hasSid = !cookieMap["SID"].isNullOrBlank() ||
            !cookieMap["__Secure-1PSID"].isNullOrBlank() ||
            !cookieMap["__Secure-3PSID"].isNullOrBlank() ||
            !cookieMap["SSID"].isNullOrBlank()
        return hasSapisid && hasSid
    }

    /**
     * Generates InnerTube SAPISIDHASH Authorization header from browser session cookies.
     * Supports standard `SAPISIDHASH`, plus `SAPISID1PHASH` and `SAPISID3PHASH` when present.
     */
    fun buildAuthorizationHeader(
        cookieMap: Map<String, String>,
        origin: String = YTM_ORIGIN,
        epochSeconds: Long = System.currentTimeMillis() / 1000L
    ): String? {
        val primary = extractPrimarySapisid(cookieMap) ?: return null
        val tokens = mutableListOf<String>()
        tokens.add("SAPISIDHASH ${epochSeconds}_${sha1Hex("$epochSeconds $primary $origin")}")
        cookieMap["__Secure-1PAPISID"]?.takeIf { it.isNotBlank() }?.let { oneP ->
            tokens.add("SAPISID1PHASH ${epochSeconds}_${sha1Hex("$epochSeconds $oneP $origin")}")
        }
        cookieMap["__Secure-3PAPISID"]?.takeIf { it.isNotBlank() }?.let { threeP ->
            tokens.add("SAPISID3PHASH ${epochSeconds}_${sha1Hex("$epochSeconds $threeP $origin")}")
        }
        return tokens.joinToString(" ")
    }

    fun extractDelegatedPageId(dataSyncId: String): String {
        val clean = dataSyncId.trim()
        if (clean.isBlank() || "||" !in clean) return ""
        val parts = clean.split("||")
        if (parts.size < 2) return ""
        val delegated = parts[0].trim()
        val primary = parts[1].trim()
        return if (delegated.isNotBlank() && primary.isNotBlank() && delegated != primary && delegated.all(Char::isDigit)) {
            delegated
        } else {
            ""
        }
    }

    fun buildInnerTubeContext(
        clientVersion: String = DEFAULT_WEB_REMIX_VERSION,
        visitorData: String = ""
    ): JsonObject = buildJsonObject {
        put(
            "client",
            buildJsonObject {
                put("clientName", "WEB_REMIX")
                put("clientVersion", clientVersion.ifBlank { DEFAULT_WEB_REMIX_VERSION })
                put("hl", "en")
                put("gl", "US")
                if (visitorData.isNotBlank()) {
                    put("visitorData", visitorData)
                }
            }
        )
    }

    fun parseAccountMenu(root: JsonObject): ParsedYouTubeAccountInfo? {
        val header = findFirstObject(root, "activeAccountHeaderRenderer") ?: return null
        val displayName = extractRunsText(header["accountName"])
            .ifBlank { "YouTube Music Account" }
        val emailOrHandle = extractRunsText(header["channelHandle"])
            .ifBlank { extractRunsText(header["email"]) }
            .ifBlank { extractRunsText(header["accountByline"]) }
        val avatar = bestThumbnailUrl(header["accountPhoto"]?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull())
        return ParsedYouTubeAccountInfo(
            displayName = displayName,
            handleOrEmail = emailOrHandle,
            avatarUrl = avatar
        )
    }

    fun isSignInChallengeResponse(root: JsonObject): Boolean {
        val loggedOutHint = findFirstObject(root, "signInPromoRenderer") != null ||
            findFirstObject(root, "musicAccountMenuEntryRenderer") == null &&
            findFirstObject(root, "multiPageMenuRenderer")?.toString()?.contains("Sign in", ignoreCase = true) == true
        return loggedOutHint && findFirstObject(root, "activeAccountHeaderRenderer") == null
    }

    fun parsePlaylistDirectoryPage(root: JsonObject): ParsedYouTubeDirectoryPage {
        val out = mutableListOf<ParsedYouTubePlaylistSummary>()
        val seenBrowseIds = HashSet<String>()

        val twoRowItems = collectObjectsByKey(root, "musicTwoRowItemRenderer")
        for (item in twoRowItems) {
            parseTwoRowPlaylistSummary(item)?.let { summary ->
                if (seenBrowseIds.add(summary.browseId)) {
                    out.add(summary)
                }
            }
        }

        val listItems = collectObjectsByKey(root, "musicResponsiveListItemRenderer")
        for (item in listItems) {
            parseListRowPlaylistSummary(item)?.let { summary ->
                if (seenBrowseIds.add(summary.browseId)) {
                    out.add(summary)
                }
            }
        }

        val continuation = extractContinuationToken(root)
        return ParsedYouTubeDirectoryPage(
            playlists = out,
            nextContinuationToken = continuation
        )
    }

    fun parsePlaylistTracksPage(root: JsonObject): ParsedYouTubePlaylistPage {
        val items = mutableListOf<ParsedYouTubeTrackItem>()
        val rowItems = collectObjectsByKey(root, "musicResponsiveListItemRenderer")
        for (row in rowItems) {
            parseTrackFromResponsiveListItem(row)?.let { track ->
                items.add(track)
            }
        }
        val nextContinuation = extractContinuationToken(root)
        return ParsedYouTubePlaylistPage(
            items = items,
            nextContinuationToken = nextContinuation
        )
    }

    fun parseDurationTextToMs(raw: String): Long {
        val clean = raw.trim()
        if (!DURATION_REGEX.matches(clean)) return 0L
        val parts = clean.split(':').mapNotNull { it.toLongOrNull() }
        val totalSeconds = when (parts.size) {
            2 -> parts[0] * 60L + parts[1]
            3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
            else -> 0L
        }
        return totalSeconds.coerceAtLeast(0L) * 1000L
    }

    private fun parseTwoRowPlaylistSummary(item: JsonObject): ParsedYouTubePlaylistSummary? {
        val navBrowseId = item["navigationEndpoint"]?.asObjectOrNull()
            ?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseId")?.asStringOrNull()
            .orEmpty()
        val pageType = item["navigationEndpoint"]?.asObjectOrNull()
            ?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseEndpointContextSupportedConfigs")?.asObjectOrNull()
            ?.get("browseEndpointContextMusicConfig")?.asObjectOrNull()
            ?.get("pageType")?.asStringOrNull()
            .orEmpty()

        val normalizedBrowse = normalizePlaylistBrowseId(navBrowseId) ?: return null
        if (pageType.isNotBlank() && pageType != "MUSIC_PAGE_TYPE_PLAYLIST") {
            return null
        }

        val title = extractRunsText(item["title"]).trim()
        if (title.isBlank()) return null
        val subtitle = extractRunsText(item["subtitle"]).trim()
        val trackHint = TRACK_COUNT_REGEX.find(subtitle)?.groupValues?.getOrNull(1)
            ?.replace(",", "")?.toIntOrNull() ?: 0
        val artUrl = bestThumbnailUrl(
            item["thumbnailRenderer"]?.asObjectOrNull()
                ?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()
                ?.get("thumbnails")?.asArrayOrNull()
        )
        val isLiked = normalizedBrowse == LIKED_SONGS_CANONICAL_BROWSE_ID ||
            navBrowseId == "LM" ||
            navBrowseId == "FEmusic_liked_videos"
        return ParsedYouTubePlaylistSummary(
            browseId = normalizedBrowse,
            title = if (isLiked && title.equals("Your Likes", ignoreCase = true)) "Liked Songs (YT Music)" else title,
            subtitle = subtitle,
            artworkUrl = artUrl,
            trackCountHint = trackHint,
            isLikedSongs = isLiked
        )
    }

    private fun parseListRowPlaylistSummary(item: JsonObject): ParsedYouTubePlaylistSummary? {
        val navBrowseId = item["navigationEndpoint"]?.asObjectOrNull()
            ?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseId")?.asStringOrNull()
            .orEmpty()
        val pageType = item["navigationEndpoint"]?.asObjectOrNull()
            ?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseEndpointContextSupportedConfigs")?.asObjectOrNull()
            ?.get("browseEndpointContextMusicConfig")?.asObjectOrNull()
            ?.get("pageType")?.asStringOrNull()
            .orEmpty()
        val normalizedBrowse = normalizePlaylistBrowseId(navBrowseId) ?: return null
        if (pageType.isNotBlank() && pageType != "MUSIC_PAGE_TYPE_PLAYLIST") return null

        val flexCols = item["flexColumns"]?.asArrayOrNull().orEmpty()
        val title = flexCols.getOrNull(0)?.asObjectOrNull()
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.asObjectOrNull()
            ?.get("text")?.let(::extractRunsText).orEmpty().trim()
        if (title.isBlank()) return null

        val subtitle = flexCols.getOrNull(1)?.asObjectOrNull()
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.asObjectOrNull()
            ?.get("text")?.let(::extractRunsText).orEmpty().trim()
        val trackHint = TRACK_COUNT_REGEX.find(subtitle)?.groupValues?.getOrNull(1)
            ?.replace(",", "")?.toIntOrNull() ?: 0
        val artUrl = bestThumbnailUrl(
            item["thumbnail"]?.asObjectOrNull()
                ?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()
                ?.get("thumbnails")?.asArrayOrNull()
        )
        val isLiked = normalizedBrowse == LIKED_SONGS_CANONICAL_BROWSE_ID || navBrowseId == "LM"
        return ParsedYouTubePlaylistSummary(
            browseId = normalizedBrowse,
            title = if (isLiked && title.equals("Your Likes", ignoreCase = true)) "Liked Songs (YT Music)" else title,
            subtitle = subtitle,
            artworkUrl = artUrl,
            trackCountHint = trackHint,
            isLikedSongs = isLiked
        )
    }

    private fun normalizePlaylistBrowseId(rawBrowseId: String): String? {
        val id = rawBrowseId.trim()
        if (id.isBlank()) return null
        val bare = id.removePrefix("VL")
        return when {
            id == "LM" || id == "VLLM" || id == "FEmusic_liked_videos" -> LIKED_SONGS_CANONICAL_BROWSE_ID
            id == "SE" || id == "SS" || bare == "SE" || bare == "SS" -> null // Episodes / Saved podcasts excluded
            id.startsWith("FEmusic_") -> null
            id.startsWith("VL") && id.length > 2 -> id
            id.startsWith("PL") || id.startsWith("RD") || id.startsWith("OLAK") -> "VL$id"
            else -> null
        }
    }

    internal fun parseTrackFromResponsiveListItem(row: JsonObject): ParsedYouTubeTrackItem? {
        val videoId = extractVideoIdFromTrackRow(row) ?: return null
        val flexCols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        val fixedCols = row["fixedColumns"]?.asArrayOrNull().orEmpty()

        val titleCol = flexCols.getOrNull(0)?.asObjectOrNull()
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.asObjectOrNull()
        val title = extractRunsText(titleCol?.get("text")).trim()
        if (title.isBlank()) return null

        val artistParts = mutableListOf<String>()
        var albumName = ""
        var durationMs = 0L

        for (i in 1 until flexCols.size) {
            val colObj = flexCols[i].asObjectOrNull()
                ?.get("musicResponsiveListItemFlexColumnRenderer")?.asObjectOrNull()
                ?: continue
            val runs = colObj["text"]?.asObjectOrNull()?.get("runs")?.asArrayOrNull().orEmpty()
            for (runEl in runs) {
                val run = runEl.asObjectOrNull() ?: continue
                val txt = run["text"]?.asStringOrNull()?.trim().orEmpty()
                if (txt.isBlank() || txt == "•" || txt == "·" || txt == "-" || txt == "," || txt == "&") continue

                val maybeDur = parseDurationTextToMs(txt)
                if (maybeDur > 0L) {
                    if (durationMs == 0L) durationMs = maybeDur
                    continue
                }
                if (txt.endsWith(" plays", ignoreCase = true) || txt.endsWith(" views", ignoreCase = true)) {
                    continue
                }

                val browseEndpoint = run["navigationEndpoint"]?.asObjectOrNull()
                    ?.get("browseEndpoint")?.asObjectOrNull()
                val pageType = browseEndpoint
                    ?.get("browseEndpointContextSupportedConfigs")?.asObjectOrNull()
                    ?.get("browseEndpointContextMusicConfig")?.asObjectOrNull()
                    ?.get("pageType")?.asStringOrNull().orEmpty()

                when {
                    pageType == "MUSIC_PAGE_TYPE_ALBUM" ||
                        (browseEndpoint?.get("browseId")?.asStringOrNull()?.startsWith("MPREb_") == true) -> {
                        if (albumName.isBlank()) albumName = txt
                    }
                    pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                        pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" -> {
                        artistParts.add(txt)
                    }
                    i == 1 -> {
                        artistParts.add(txt)
                    }
                    i == 2 && albumName.isBlank() -> {
                        albumName = txt
                    }
                }
            }
        }

        if (durationMs == 0L) {
            for (fc in fixedCols) {
                val fcText = fc.asObjectOrNull()
                    ?.get("musicResponsiveListItemFixedColumnRenderer")?.asObjectOrNull()
                    ?.get("text")?.let(::extractRunsText).orEmpty()
                val parsed = parseDurationTextToMs(fcText)
                if (parsed > 0L) {
                    durationMs = parsed
                    break
                }
            }
        }

        val resolvedArtist = artistParts.distinct().joinToString(", ").ifBlank { "Unknown Artist" }
        val artworkUrl = bestThumbnailUrl(
            row["thumbnail"]?.asObjectOrNull()
                ?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()
                ?.get("thumbnails")?.asArrayOrNull()
        )

        return ParsedYouTubeTrackItem(
            videoId = videoId,
            title = title,
            artist = resolvedArtist,
            album = albumName,
            durationMs = durationMs,
            artworkUrl = artworkUrl
        )
    }

    internal fun extractVideoIdFromTrackRow(row: JsonObject): String? {
        row["playlistItemData"]?.asObjectOrNull()?.get("videoId")?.asStringOrNull()
            ?.takeIf { it.isNotBlank() }?.let { return it }

        row["overlay"]?.asObjectOrNull()
            ?.let { findFirstObject(it, "watchEndpoint") }
            ?.get("videoId")?.asStringOrNull()
            ?.takeIf { it.isNotBlank() }?.let { return it }

        row["flexColumns"]?.asArrayOrNull()
            ?.let { findFirstObjectInElement(it, "watchEndpoint") }
            ?.get("videoId")?.asStringOrNull()
            ?.takeIf { it.isNotBlank() }?.let { return it }

        return null
    }

    internal fun extractContinuationToken(root: JsonObject): String? {
        findFirstObject(root, "nextContinuationData")?.get("continuation")?.asStringOrNull()
            ?.takeIf { it.isNotBlank() }?.let { return it }
        findFirstObject(root, "continuationCommand")?.get("token")?.asStringOrNull()
            ?.takeIf { it.isNotBlank() }?.let { return it }
        return null
    }

    internal fun extractRunsText(element: JsonElement?): String {
        val obj = element?.asObjectOrNull() ?: return ""
        obj["simpleText"]?.asStringOrNull()?.let { return it }
        val runs = obj["runs"]?.asArrayOrNull() ?: return ""
        return runs.mapNotNull { it.asObjectOrNull()?.get("text")?.asStringOrNull() }.joinToString("")
    }

    internal fun bestThumbnailUrl(thumbnails: JsonArray?): String? {
        if (thumbnails == null || thumbnails.isEmpty()) return null
        val best = thumbnails.mapNotNull { el ->
            val obj = el.asObjectOrNull() ?: return@mapNotNull null
            val url = obj["url"]?.asStringOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val width = obj["width"]?.asStringOrNull()?.toIntOrNull() ?: 0
            width to url
        }.maxByOrNull { it.first }?.second ?: return null

        val normalized = if (best.startsWith("//")) "https:$best" else best
        // Request crisp album art if Googleusercontent thumbnail size suffix is tiny
        return normalized.replace(Regex("=w\\d+-h\\d+"), "=w544-h544")
    }

    private fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    internal fun findFirstObject(root: JsonObject, targetKey: String): JsonObject? {
        return findFirstObjectInElement(root, targetKey)
    }

    internal fun findFirstThumbnailsArray(el: JsonElement?): JsonArray? {
        if (el == null) return null
        when (el) {
            is JsonObject -> {
                el["thumbnails"]?.asArrayOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
                for ((_, child) in el) {
                    findFirstThumbnailsArray(child)?.let { return it }
                }
            }
            is JsonArray -> {
                for (child in el) {
                    findFirstThumbnailsArray(child)?.let { return it }
                }
            }
            else -> Unit
        }
        return null
    }

    internal fun findFirstObjectInElement(el: JsonElement, targetKey: String): JsonObject? {
        when (el) {
            is JsonObject -> {
                el[targetKey]?.asObjectOrNull()?.let { return it }
                for ((_, child) in el) {
                    findFirstObjectInElement(child, targetKey)?.let { return it }
                }
            }
            is JsonArray -> {
                for (child in el) {
                    findFirstObjectInElement(child, targetKey)?.let { return it }
                }
            }
            else -> Unit
        }
        return null
    }

    internal fun collectObjectsByKey(root: JsonElement, targetKey: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        fun walk(el: JsonElement) {
            when (el) {
                is JsonObject -> {
                    el[targetKey]?.asObjectOrNull()?.let { out.add(it) }
                    for ((_, child) in el) walk(child)
                }
                is JsonArray -> {
                    for (child in el) walk(child)
                }
                else -> Unit
            }
        }
        walk(root)
        return out
    }

    internal fun JsonElement.asObjectOrNull(): JsonObject? = this as? JsonObject
    internal fun JsonElement.asArrayOrNull(): JsonArray? = this as? JsonArray
    internal fun JsonElement.asStringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull
}
