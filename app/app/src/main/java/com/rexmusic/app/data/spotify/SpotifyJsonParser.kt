package com.rexmusic.app.data.spotify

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

    private fun parseImages(el: JsonElement?): List<SpotifyImage> {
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
