package com.rexmusic.app.data.downloader

import java.net.URI

enum class LinkPlatform(val label: String) {
    SPOTIFY("Spotify"),
    YOUTUBE_MUSIC("YouTube Music"),
    YOUTUBE("YouTube")
}

enum class LinkContentType(val label: String) {
    TRACK("Song"),
    ALBUM("Album"),
    PLAYLIST("Playlist"),
    VIDEO("Video")
}

data class ParsedUnifiedLink(
    val platform: LinkPlatform,
    val contentType: LinkContentType,
    val id: String,
    val canonicalUrl: String,
    val originalInput: String
)

/**
 * Pure Kotlin multi-platform link detector & parser supporting:
 * - Spotify (`open.spotify.com`, `spotify:` URIs, `spotify.link` short URLs): track, album, playlist
 * - YouTube Music (`music.youtube.com`): song/watch, album (`MPREb_` / `OLAK5uy_`), playlist
 * - Standard YouTube (`youtube.com`, `youtu.be`, `m.youtube.com`): video/audio, shorts, playlist
 */
object UnifiedLinkParser {

    private val SPOTIFY_URI_OR_URL_REGEX = Regex(
        """(?:https?://open\.spotify\.com/(?:intl-[a-z-]+/)?|spotify:)(track|album|playlist)[/:]([A-Za-z0-9]{10,})""",
        RegexOption.IGNORE_CASE
    )

    private val VIDEO_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val PLAYLIST_ID_REGEX = Regex("""^[A-Za-z0-9_-]{8,}$""")

    fun isShortSpotifyUrl(raw: String): Boolean {
        val lower = raw.trim().lowercase()
        return "spotify.link/" in lower || "spoti.fi/" in lower || "spotify.app.link/" in lower
    }

    fun parse(rawInput: String): ParsedUnifiedLink? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null

        // 1. Spotify links / URIs
        SPOTIFY_URI_OR_URL_REGEX.find(trimmed)?.let { match ->
            val kind = match.groupValues[1].lowercase()
            val id = match.groupValues[2]
            val type = when (kind) {
                "track" -> LinkContentType.TRACK
                "album" -> LinkContentType.ALBUM
                "playlist" -> LinkContentType.PLAYLIST
                else -> return null
            }
            return ParsedUnifiedLink(
                platform = LinkPlatform.SPOTIFY,
                contentType = type,
                id = id,
                canonicalUrl = "https://open.spotify.com/$kind/$id",
                originalInput = trimmed
            )
        }

        val normalized = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "https://$trimmed"
        }
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val path = uri.path.orEmpty()
        val query = parseQueryParams(uri.rawQuery.orEmpty())

        // 2. YouTube Music (`music.youtube.com`)
        if (host == "music.youtube.com") {
            val videoId = query["v"]?.takeIf { VIDEO_ID_REGEX.matches(it) }
            val listId = query["list"]?.takeIf { PLAYLIST_ID_REGEX.matches(it) }
            return when {
                path.startsWith("/browse/") -> {
                    val rawBrowse = path.removePrefix("/browse/").substringBefore('/').trim()
                    if (rawBrowse.isBlank()) null
                    else if (rawBrowse.startsWith("MPREb_", true) || rawBrowse.startsWith("OLAK5uy_", true)) {
                        ParsedUnifiedLink(
                            platform = LinkPlatform.YOUTUBE_MUSIC,
                            contentType = LinkContentType.ALBUM,
                            id = rawBrowse,
                            canonicalUrl = "https://music.youtube.com/browse/$rawBrowse",
                            originalInput = trimmed
                        )
                    } else {
                        ParsedUnifiedLink(
                            platform = LinkPlatform.YOUTUBE_MUSIC,
                            contentType = LinkContentType.PLAYLIST,
                            id = rawBrowse.removePrefix("VL"),
                            canonicalUrl = "https://music.youtube.com/playlist?list=${rawBrowse.removePrefix("VL")}",
                            originalInput = trimmed
                        )
                    }
                }
                path.startsWith("/playlist") && listId != null -> {
                    val isAlbumList = listId.startsWith("OLAK5uy_", true) || listId.startsWith("MPREb_", true)
                    ParsedUnifiedLink(
                        platform = LinkPlatform.YOUTUBE_MUSIC,
                        contentType = if (isAlbumList) LinkContentType.ALBUM else LinkContentType.PLAYLIST,
                        id = listId,
                        canonicalUrl = "https://music.youtube.com/playlist?list=$listId",
                        originalInput = trimmed
                    )
                }
                videoId != null -> {
                    ParsedUnifiedLink(
                        platform = LinkPlatform.YOUTUBE_MUSIC,
                        contentType = LinkContentType.TRACK,
                        id = videoId,
                        canonicalUrl = "https://music.youtube.com/watch?v=$videoId",
                        originalInput = trimmed
                    )
                }
                listId != null -> {
                    val isAlbumList = listId.startsWith("OLAK5uy_", true)
                    ParsedUnifiedLink(
                        platform = LinkPlatform.YOUTUBE_MUSIC,
                        contentType = if (isAlbumList) LinkContentType.ALBUM else LinkContentType.PLAYLIST,
                        id = listId,
                        canonicalUrl = "https://music.youtube.com/playlist?list=$listId",
                        originalInput = trimmed
                    )
                }
                else -> null
            }
        }

        // 3. Short YouTube (`youtu.be/<id>`)
        if (host == "youtu.be") {
            val videoId = path.trim('/').substringBefore('/').takeIf { VIDEO_ID_REGEX.matches(it) } ?: return null
            val listId = query["list"]?.takeIf { PLAYLIST_ID_REGEX.matches(it) }
            return if (listId != null && !listId.startsWith("RD")) {
                ParsedUnifiedLink(
                    platform = LinkPlatform.YOUTUBE,
                    contentType = LinkContentType.PLAYLIST,
                    id = listId,
                    canonicalUrl = "https://www.youtube.com/playlist?list=$listId",
                    originalInput = trimmed
                )
            } else {
                ParsedUnifiedLink(
                    platform = LinkPlatform.YOUTUBE,
                    contentType = LinkContentType.VIDEO,
                    id = videoId,
                    canonicalUrl = "https://www.youtube.com/watch?v=$videoId",
                    originalInput = trimmed
                )
            }
        }

        // 4. Standard / Mobile YouTube (`youtube.com`, `m.youtube.com`)
        if (host == "youtube.com" || host == "m.youtube.com") {
            val videoId = query["v"]?.takeIf { VIDEO_ID_REGEX.matches(it) }
            val listId = query["list"]?.takeIf { PLAYLIST_ID_REGEX.matches(it) }
            return when {
                path.startsWith("/playlist") && listId != null -> ParsedUnifiedLink(
                    platform = LinkPlatform.YOUTUBE,
                    contentType = LinkContentType.PLAYLIST,
                    id = listId,
                    canonicalUrl = "https://www.youtube.com/playlist?list=$listId",
                    originalInput = trimmed
                )
                path.startsWith("/shorts/") -> {
                    val shortId = path.removePrefix("/shorts/").substringBefore('/').takeIf { VIDEO_ID_REGEX.matches(it) }
                    shortId?.let {
                        ParsedUnifiedLink(
                            platform = LinkPlatform.YOUTUBE,
                            contentType = LinkContentType.VIDEO,
                            id = it,
                            canonicalUrl = "https://www.youtube.com/watch?v=$it",
                            originalInput = trimmed
                        )
                    }
                }
                path.startsWith("/live/") -> {
                    val liveId = path.removePrefix("/live/").substringBefore('/').takeIf { VIDEO_ID_REGEX.matches(it) }
                    liveId?.let {
                        ParsedUnifiedLink(
                            platform = LinkPlatform.YOUTUBE,
                            contentType = LinkContentType.VIDEO,
                            id = it,
                            canonicalUrl = "https://www.youtube.com/watch?v=$it",
                            originalInput = trimmed
                        )
                    }
                }
                videoId != null -> ParsedUnifiedLink(
                    platform = LinkPlatform.YOUTUBE,
                    contentType = LinkContentType.VIDEO,
                    id = videoId,
                    canonicalUrl = "https://www.youtube.com/watch?v=$videoId",
                    originalInput = trimmed
                )
                listId != null -> ParsedUnifiedLink(
                    platform = LinkPlatform.YOUTUBE,
                    contentType = LinkContentType.PLAYLIST,
                    id = listId,
                    canonicalUrl = "https://www.youtube.com/playlist?list=$listId",
                    originalInput = trimmed
                )
                else -> null
            }
        }

        return null
    }

    private fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx <= 0) continue
            val k = pair.substring(0, idx).lowercase()
            val v = pair.substring(idx + 1)
            if (v.isNotBlank()) out[k] = v
        }
        return out
    }
}
