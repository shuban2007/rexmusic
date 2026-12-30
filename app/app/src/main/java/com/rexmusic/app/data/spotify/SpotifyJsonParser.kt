package com.rexmusic.app.data.spotify

import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlinePlaylistDetail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import retrofit2.Response

/**
 * Schema-tolerant JSON parser for Spotify Web API responses and error bodies.
 * Survives real-world Spotify quirks such as `"images": null`, `[null]` entries in `items`,
 * omitted `limit`/`offset`/`owner`, or `track` vs `item` payload transitions (Feb 2026+).
 */
object SpotifyJsonParser {

    private val errJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    data class ParsedPage<T>(
        val items: List<T>,
        val total: Int,
        val limit: Int,
        val offset: Int,
        val next: String?
    )

    fun extractSpotifyErrorMessage(response: Response<*>): String? {
        val raw = runCatching { response.errorBody()?.string() }.getOrNull().orEmpty().trim()
        if (raw.isEmpty()) return null
        return extractSpotifyErrorMessageFromText(raw)
    }

    fun extractSpotifyErrorMessageFromText(rawBody: String): String? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            val parsed = runCatching { errJson.parseToJsonElement(trimmed) as? JsonObject }.getOrNull()
            if (parsed != null) {
                val errEl = parsed["error"]
                if (errEl is JsonObject) {
                    val msg = errEl["message"]?.safeString()
                    if (!msg.isNullOrBlank()) return msg
                } else if (errEl != null) {
                    val desc = parsed["error_description"]?.safeString() ?: errEl.safeString()
                    if (!desc.isNullOrBlank()) return desc
                }
                val topMsg = parsed["message"]?.safeString()
                if (!topMsg.isNullOrBlank()) return topMsg
            }
        }
        if (trimmed.startsWith("<")) return null
        return trimmed.replace(Regex("[\\r\\n]+"), " ").take(160)
    }

    fun parseUserProfile(obj: JsonObject?): SpotifyUserProfile? {
        if (obj == null) return null
        val id = obj["id"]?.safeString()?.takeIf { it.isNotBlank() } ?: return null
        return SpotifyUserProfile(
            id = id,
            displayName = obj["display_name"]?.safeString(),
            email = obj["email"]?.safeString(),
            product = obj["product"]?.safeString(),
            country = obj["country"]?.safeString(),
            images = parseImages(obj["images"])
        )
    }

    fun parsePlaylistsPage(obj: JsonObject?): ParsedPage<SpotifyPlaylistDto> {
        if (obj == null) return ParsedPage(emptyList(), 0, 50, 0, null)
        val rawItems = obj["items"] as? JsonArray
        val parsed = rawItems?.mapNotNull { el ->
            val pl = el as? JsonObject ?: return@mapNotNull null
            val id = pl["id"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val ownerObj = pl["owner"] as? JsonObject
            val owner = ownerObj?.let {
                SpotifyPlaylistOwner(
                    id = it["id"]?.safeString().orEmpty(),
                    displayName = it["display_name"]?.safeString()
                )
            }
            val tracksMeta = (pl["tracks"] as? JsonObject)?.get("total")?.safeInt()?.let { SpotifyPlaylistTracksMeta(it) }
            val itemsMeta = (pl["items"] as? JsonObject)?.get("total")?.safeInt()?.let { SpotifyPlaylistTracksMeta(it) }
            SpotifyPlaylistDto(
                id = id,
                name = pl["name"]?.safeString().orEmpty(),
                description = pl["description"]?.safeString(),
                collaborative = pl["collaborative"]?.safeBoolean() ?: false,
                isPublic = pl["public"]?.safeBoolean(),
                snapshotId = pl["snapshot_id"]?.safeString(),
                owner = owner,
                images = parseImages(pl["images"]),
                tracks = tracksMeta,
                items = itemsMeta
            )
        }.orEmpty()
        return ParsedPage(
            items = parsed,
            total = obj["total"]?.safeInt() ?: parsed.size,
            limit = obj["limit"]?.safeInt()?.takeIf { it > 0 } ?: 50,
            offset = obj["offset"]?.safeInt() ?: 0,
            next = obj["next"]?.safeString()?.takeIf { it.isNotBlank() }
        )
    }

    fun parseTrackItemsPage(obj: JsonObject?): ParsedPage<SpotifyTrackDto> {
        if (obj == null) return ParsedPage(emptyList(), 0, 50, 0, null)
        val rawItems = obj["items"] as? JsonArray
        val parsed = rawItems?.mapNotNull { el ->
            val entry = el as? JsonObject ?: return@mapNotNull null
            // Feb 2026+ uses "item"; legacy uses "track"
            val trackObj = (entry["item"] as? JsonObject) ?: (entry["track"] as? JsonObject) ?: return@mapNotNull null
            parseTrackObject(trackObj)
        }.orEmpty()
        return ParsedPage(
            items = parsed,
            total = obj["total"]?.safeInt() ?: parsed.size,
            limit = obj["limit"]?.safeInt()?.takeIf { it > 0 } ?: 50,
            offset = obj["offset"]?.safeInt() ?: 0,
            next = obj["next"]?.safeString()?.takeIf { it.isNotBlank() }
        )
    }

    private fun parseTrackObject(obj: JsonObject): SpotifyTrackDto? {
        val name = obj["name"]?.safeString().orEmpty()
        if (name.isBlank()) return null
        val isLocal = obj["is_local"]?.safeBoolean() ?: false
        val artists = (obj["artists"] as? JsonArray)?.mapNotNull { el ->
            val a = el as? JsonObject ?: return@mapNotNull null
            val aName = a["name"]?.safeString().orEmpty()
            if (aName.isBlank()) return@mapNotNull null
            SpotifyArtistDto(id = a["id"]?.safeString(), name = aName)
        }.orEmpty()
        val albumObj = obj["album"] as? JsonObject
        val album = albumObj?.let { alb ->
            val albArtists = (alb["artists"] as? JsonArray)?.mapNotNull { el ->
                val a = el as? JsonObject ?: return@mapNotNull null
                val aName = a["name"]?.safeString().orEmpty()
                if (aName.isBlank()) return@mapNotNull null
                SpotifyArtistDto(id = a["id"]?.safeString(), name = aName)
            }.orEmpty()
            SpotifyAlbumDto(
                id = alb["id"]?.safeString(),
                name = alb["name"]?.safeString().orEmpty(),
                images = parseImages(alb["images"]),
                artists = albArtists,
                releaseDate = alb["release_date"]?.safeString()
            )
        }
        val extIds = (obj["external_ids"] as? JsonObject)?.get("isrc")?.safeString()?.let {
            SpotifyExternalIds(isrc = it)
        }
        return SpotifyTrackDto(
            id = obj["id"]?.safeString(),
            name = name,
            durationMs = obj["duration_ms"]?.safeLong() ?: 0L,
            trackNumber = obj["track_number"]?.safeInt() ?: 0,
            discNumber = obj["disc_number"]?.safeInt()?.takeIf { it > 0 } ?: 1,
            artists = artists,
            album = album,
            externalIds = extIds,
            isLocal = isLocal
        )
    }

    fun parseShowsPage(obj: JsonObject?): ParsedPage<OnlineCatalogCard> {
        if (obj == null) return ParsedPage(emptyList(), 0, 10, 0, null)
        val rawItems = obj["items"] as? JsonArray
        val parsed = rawItems?.mapNotNull { el ->
            val show = el as? JsonObject ?: return@mapNotNull null
            val id = show["id"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = show["name"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val publisher = show["publisher"]?.safeString().orEmpty().trim()
            val totalEps = show["total_episodes"]?.safeInt() ?: 0
            val artUrl = parseImages(show["images"]).firstOrNull()?.url
            val sub = buildString {
                if (publisher.isNotBlank()) append(publisher)
                if (totalEps > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("$totalEps ${if (totalEps == 1) "episode" else "episodes"}")
                }
            }.ifBlank { "Podcast" }
            OnlineCatalogCard(
                itemType = OnlineItemType.PODCAST,
                title = title,
                subtitle = sub,
                artworkUrl = artUrl,
                browseId = "spotify:show:$id"
            )
        }.orEmpty()
        return ParsedPage(
            items = parsed,
            total = obj["total"]?.safeInt() ?: parsed.size,
            limit = obj["limit"]?.safeInt()?.takeIf { it > 0 } ?: 10,
            offset = obj["offset"]?.safeInt() ?: 0,
            next = obj["next"]?.safeString()?.takeIf { it.isNotBlank() }
        )
    }

    fun parseEpisodesPage(
        obj: JsonObject?,
        fallbackShowName: String = "",
        fallbackShowId: String? = null,
        fallbackArt: String? = null
    ): ParsedPage<OnlineCatalogTrack> {
        if (obj == null) return ParsedPage(emptyList(), 0, 10, 0, null)
        val rawItems = obj["items"] as? JsonArray
        val parsed = rawItems?.mapNotNull { el ->
            val ep = el as? JsonObject ?: return@mapNotNull null
            parseEpisodeObject(ep, fallbackShowName, fallbackShowId, fallbackArt)
        }.orEmpty()
        return ParsedPage(
            items = parsed,
            total = obj["total"]?.safeInt() ?: parsed.size,
            limit = obj["limit"]?.safeInt()?.takeIf { it > 0 } ?: 10,
            offset = obj["offset"]?.safeInt() ?: 0,
            next = obj["next"]?.safeString()?.takeIf { it.isNotBlank() }
        )
    }

    fun parseEpisodeObject(
        obj: JsonObject?,
        fallbackShowName: String = "",
        fallbackShowId: String? = null,
        fallbackArt: String? = null
    ): OnlineCatalogTrack? {
        if (obj == null) return null
        val id = obj["id"]?.safeString()?.takeIf { it.isNotBlank() } ?: return null
        val title = obj["name"]?.safeString()?.takeIf { it.isNotBlank() } ?: return null
        val showObj = obj["show"] as? JsonObject
        val showName = showObj?.get("name")?.safeString()?.takeIf { it.isNotBlank() }
            ?: fallbackShowName.ifBlank { "Spotify Podcast" }
        val showId = showObj?.get("id")?.safeString()?.takeIf { it.isNotBlank() }
            ?: fallbackShowId?.removePrefix("spotify:show:")?.takeIf { it.isNotBlank() }
        val artUrl = parseImages(obj["images"]).firstOrNull()?.url
            ?: parseImages(showObj?.get("images")).firstOrNull()?.url
            ?: fallbackArt
        val durationMs = obj["duration_ms"]?.safeLong() ?: 0L
        val releaseDate = obj["release_date"]?.safeString().orEmpty()
        val description = obj["description"]?.safeString().orEmpty().trim()
        val isExplicit = obj["explicit"]?.safeBoolean() ?: false
        return OnlineCatalogTrack(
            videoId = "sp_ep:$id",
            title = title,
            artist = showName,
            album = releaseDate,
            durationMs = durationMs,
            artworkUrl = artUrl,
            isExplicit = isExplicit,
            contentType = OnlineItemType.EPISODE,
            showBrowseId = showId?.let { "spotify:show:$it" },
            releaseDate = releaseDate,
            description = description
        )
    }

    fun parseAudiobooksPage(obj: JsonObject?): ParsedPage<OnlineCatalogCard> {
        if (obj == null) return ParsedPage(emptyList(), 0, 10, 0, null)
        val rawItems = obj["items"] as? JsonArray
        val parsed = rawItems?.mapNotNull { el ->
            val book = el as? JsonObject ?: return@mapNotNull null
            val id = book["id"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = book["name"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val authors = (book["authors"] as? JsonArray)
                ?.mapNotNull { (it as? JsonObject)?.get("name")?.safeString()?.takeIf { s -> s.isNotBlank() } }
                ?.joinToString(", ")
                .orEmpty()
            val totalChapters = book["total_chapters"]?.safeInt() ?: 0
            val publisher = book["publisher"]?.safeString().orEmpty().trim()
            val artUrl = parseImages(book["images"]).firstOrNull()?.url
            val sub = buildString {
                if (authors.isNotBlank()) append(authors)
                else if (publisher.isNotBlank()) append(publisher)
                if (totalChapters > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("$totalChapters ${if (totalChapters == 1) "chapter" else "chapters"}")
                }
            }.ifBlank { "Audiobook" }
            OnlineCatalogCard(
                itemType = OnlineItemType.AUDIOBOOK,
                title = title,
                subtitle = sub,
                artworkUrl = artUrl,
                browseId = "spotify:audiobook:$id"
            )
        }.orEmpty()
        return ParsedPage(
            items = parsed,
            total = obj["total"]?.safeInt() ?: parsed.size,
            limit = obj["limit"]?.safeInt()?.takeIf { it > 0 } ?: 10,
            offset = obj["offset"]?.safeInt() ?: 0,
            next = obj["next"]?.safeString()?.takeIf { it.isNotBlank() }
        )
    }

    fun parseShowDetail(showObj: JsonObject?, episodesObj: JsonObject?): OnlinePlaylistDetail? {
        if (showObj == null && episodesObj == null) return null
        val id = showObj?.get("id")?.safeString()?.takeIf { it.isNotBlank() } ?: return null
        val title = showObj["name"]?.safeString()?.takeIf { it.isNotBlank() } ?: "Podcast"
        val publisher = showObj["publisher"]?.safeString().orEmpty().trim()
        val description = showObj["description"]?.safeString().orEmpty().trim()
        val artUrl = parseImages(showObj["images"]).firstOrNull()?.url
        val episodesNode = episodesObj ?: (showObj["episodes"] as? JsonObject)
        val episodes = parseEpisodesPage(
            obj = episodesNode,
            fallbackShowName = title,
            fallbackShowId = id,
            fallbackArt = artUrl
        ).items
        val total = showObj["total_episodes"]?.safeInt()?.takeIf { it > 0 } ?: episodes.size
        val subtitle = buildString {
            if (publisher.isNotBlank()) append(publisher)
            if (total > 0) {
                if (isNotEmpty()) append(" • ")
                append("$total ${if (total == 1) "episode" else "episodes"}")
            }
        }.ifBlank { "Spotify Podcast" }
        return OnlinePlaylistDetail(
            browseId = "spotify:show:$id",
            title = title,
            subtitle = subtitle,
            artworkUrl = artUrl,
            tracks = episodes,
            isEditable = false,
            shareUrl = "https://open.spotify.com/show/$id",
            description = description,
            badgeLabel = "Podcast"
        )
    }

    fun parseAudiobookDetail(bookObj: JsonObject?, chaptersObj: JsonObject?): OnlinePlaylistDetail? {
        if (bookObj == null && chaptersObj == null) return null
        val id = bookObj?.get("id")?.safeString()?.takeIf { it.isNotBlank() } ?: return null
        val title = bookObj["name"]?.safeString()?.takeIf { it.isNotBlank() } ?: "Audiobook"
        val authors = (bookObj["authors"] as? JsonArray)
            ?.mapNotNull { (it as? JsonObject)?.get("name")?.safeString()?.takeIf { s -> s.isNotBlank() } }
            ?.joinToString(", ")
            .orEmpty()
        val description = bookObj["description"]?.safeString().orEmpty().trim()
        val artUrl = parseImages(bookObj["images"]).firstOrNull()?.url
        val chapNode = chaptersObj ?: (bookObj["chapters"] as? JsonObject)
        val rawChaps = (chapNode?.get("items") as? JsonArray).orEmpty()
        val chapters = rawChaps.mapNotNull { el ->
            val ch = el as? JsonObject ?: return@mapNotNull null
            val chId = ch["id"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val chTitle = ch["name"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            OnlineCatalogTrack(
                videoId = "sp_ep:$chId",
                title = chTitle,
                artist = authors.ifBlank { title },
                album = title,
                durationMs = ch["duration_ms"]?.safeLong() ?: 0L,
                artworkUrl = parseImages(ch["images"]).firstOrNull()?.url ?: artUrl,
                contentType = OnlineItemType.AUDIOBOOK,
                showBrowseId = "spotify:audiobook:$id",
                releaseDate = ch["release_date"]?.safeString().orEmpty(),
                description = ch["description"]?.safeString().orEmpty().trim()
            )
        }
        val total = bookObj["total_chapters"]?.safeInt()?.takeIf { it > 0 } ?: chapters.size
        val subtitle = buildString {
            if (authors.isNotBlank()) append(authors)
            if (total > 0) {
                if (isNotEmpty()) append(" • ")
                append("$total ${if (total == 1) "chapter" else "chapters"}")
            }
        }.ifBlank { "Spotify Audiobook" }
        return OnlinePlaylistDetail(
            browseId = "spotify:audiobook:$id",
            title = title,
            subtitle = subtitle,
            artworkUrl = artUrl,
            tracks = chapters,
            isEditable = false,
            shareUrl = "https://open.spotify.com/audiobook/$id",
            description = description,
            badgeLabel = "Audiobook"
        )
    }

    internal fun parseImages(el: JsonElement?): List<SpotifyImage> {
        val arr = el as? JsonArray ?: return emptyList()
        return arr.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            val url = obj["url"]?.safeString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            SpotifyImage(
                url = url,
                width = obj["width"]?.safeInt(),
                height = obj["height"]?.safeInt()
            )
        }
    }

    private fun JsonElement.safeString(): String? {
        if (this is JsonNull) return null
        return runCatching { this.jsonPrimitive.contentOrNull }.getOrNull()
    }

    private fun JsonElement.safeInt(): Int? {
        if (this is JsonNull) return null
        return runCatching { this.jsonPrimitive.intOrNull }.getOrNull()
    }

    private fun JsonElement.safeLong(): Long? {
        if (this is JsonNull) return null
        return runCatching { this.jsonPrimitive.longOrNull }.getOrNull()
    }

    private fun JsonElement.safeBoolean(): Boolean? {
        if (this is JsonNull) return null
        return runCatching { this.jsonPrimitive.booleanOrNull }.getOrNull()
    }
}
