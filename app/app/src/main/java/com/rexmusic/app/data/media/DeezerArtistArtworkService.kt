package com.rexmusic.app.data.media

import android.content.Context
import android.net.Uri
import com.rexmusic.app.data.dao.ArtistArtworkDao
import com.rexmusic.app.data.entity.ArtistArtworkEntity
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class DeezerArtistSearchResponse(
    val data: List<DeezerArtistDto> = emptyList()
)

@Serializable
data class DeezerArtistDto(
    val id: Long = 0L,
    val name: String = "",
    val picture: String? = null,
    @SerialName("picture_small") val pictureSmall: String? = null,
    @SerialName("picture_medium") val pictureMedium: String? = null,
    @SerialName("picture_big") val pictureBig: String? = null,
    @SerialName("picture_xl") val pictureXl: String? = null
)

data class DeezerArtistPortrait(
    val deezerArtistId: Long,
    val matchedName: String,
    val imageUrl: String
)

/**
 * Fetches official artist portraits (up to 1000x1000 picture_xl) from Deezer's unauthenticated
 * Artist Search API and caches image bytes locally in filesDir/artist_cache + Room for offline use.
 */
@Singleton
class DeezerArtistArtworkService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val artistArtworkDao: ArtistArtworkDao,
    private val deezerApiEngine: DeezerApiEngine,
    private val okHttpClient: OkHttpClient,
    private val json: Json
) {
    /** Convenience constructor preserving direct unit-test instantiation. */
    constructor(
        context: Context,
        artistArtworkDao: ArtistArtworkDao,
        okHttpClient: OkHttpClient,
        json: Json
    ) : this(
        context = context,
        artistArtworkDao = artistArtworkDao,
        deezerApiEngine = DeezerApiEngine(okHttpClient, json),
        okHttpClient = okHttpClient,
        json = json
    )

    private val cacheDir: File by lazy {
        File(context.filesDir, "artist_cache").apply { mkdirs() }
    }

    private val inFlightKeys = ConcurrentHashMap<String, Boolean>()

    suspend fun prefetchArtists(artistNames: List<String>, forceRefresh: Boolean = false) = coroutineScope {
        val uniqueNames = artistNames
            .asSequence()
            .map { LibraryMetadataEngine.cleanDisplayText(it) }
            .filter { isQueryableArtistName(it) }
            .distinctBy { LibraryMetadataEngine.normalizeMatchKey(it) }
            .toList()

        for (name in uniqueNames) {
            launch(Dispatchers.IO) {
                ensureArtistArtwork(name, forceRefresh = forceRefresh)
            }
        }
    }

    suspend fun ensureArtistArtwork(
        artistName: String,
        forceRefresh: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        val cleanName = LibraryMetadataEngine.cleanDisplayText(artistName)
        if (!isQueryableArtistName(cleanName)) return@withContext null

        val key = LibraryMetadataEngine.normalizeMatchKey(cleanName)
        if (key.isBlank()) return@withContext null

        val existing = artistArtworkDao.getByKey(key)
        val existingFile = existing?.localFileUri?.let { uriStr ->
            runCatching { File(Uri.parse(uriStr).path.orEmpty()) }.getOrNull()
        }

        if (!forceRefresh && existing != null) {
            if (existingFile != null && existingFile.exists() && existingFile.length() > 1024L) {
                return@withContext existing.localFileUri
            }
            val now = System.currentTimeMillis()
            if (existing.imageUrl == null && (now - existing.fetchedAtMs) < NEGATIVE_CACHE_TTL_MS) {
                return@withContext null
            }
            if (!existing.imageUrl.isNullOrBlank()) {
                val downloaded = downloadPortraitToFile(key, existing.imageUrl)
                if (downloaded != null) {
                    artistArtworkDao.upsert(
                        existing.copy(
                            localFileUri = downloaded,
                            fetchedAtMs = System.currentTimeMillis()
                        )
                    )
                    return@withContext downloaded
                }
                return@withContext existing.imageUrl
            }
        }

        if (inFlightKeys.putIfAbsent(key, true) != null) {
            return@withContext existing?.localFileUri ?: existing?.imageUrl
        }

        try {
            val now = System.currentTimeMillis()
            val bodyStr = deezerApiEngine.searchArtistRawJson(cleanName, limit = 8)

            val match = bodyStr?.let { parseBestDeezerArtist(it, cleanName, json) }
            if (match == null) {
                artistArtworkDao.upsert(
                    ArtistArtworkEntity(
                        artistKey = key,
                        artistName = cleanName,
                        imageUrl = existing?.imageUrl,
                        localFileUri = existing?.localFileUri,
                        deezerArtistId = existing?.deezerArtistId ?: 0L,
                        fetchedAtMs = now
                    )
                )
                return@withContext existing?.localFileUri ?: existing?.imageUrl
            }

            val localUri = downloadPortraitToFile(key, match.imageUrl)
            artistArtworkDao.upsert(
                ArtistArtworkEntity(
                    artistKey = key,
                    artistName = match.matchedName.ifBlank { cleanName },
                    imageUrl = match.imageUrl,
                    localFileUri = localUri,
                    deezerArtistId = match.deezerArtistId,
                    fetchedAtMs = now
                )
            )
            localUri ?: match.imageUrl
        } finally {
            inFlightKeys.remove(key)
        }
    }

    private fun downloadPortraitToFile(artistKey: String, imageUrl: String): String? {
        return runCatching {
            val digest = AudioMetadataExtractor.sha256Hex("artist|$artistKey")
            val dest = File(cacheDir, "$digest.jpg")
            if (dest.exists() && dest.length() > 1024L) {
                return@runCatching Uri.fromFile(dest).toString()
            }
            val req = Request.Builder()
                .url(imageUrl)
                .header("User-Agent", "RexMusic-Android/1.0")
                .build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                val bytes = resp.body?.bytes() ?: return@runCatching null
                if (bytes.size < 512) return@runCatching null
                FileOutputStream(dest).use { it.write(bytes) }
                Uri.fromFile(dest).toString()
            }
        }.getOrNull()
    }

    companion object {
        private const val NEGATIVE_CACHE_TTL_MS = 12L * 3600_000L

        fun isQueryableArtistName(name: String): Boolean {
            val clean = LibraryMetadataEngine.cleanDisplayText(name).lowercase()
            return clean.isNotBlank() &&
                clean != "unknown" &&
                clean != "unknown artist" &&
                clean != "<unknown>" &&
                clean != "various artists" &&
                clean != "spotify"
        }

        fun resolveCachedUri(entity: ArtistArtworkEntity?): String? {
            if (entity == null) return null
            val local = entity.localFileUri
            if (!local.isNullOrBlank()) {
                val path = runCatching { Uri.parse(local).path }.getOrNull()
                if (!path.isNullOrBlank() && File(path).exists()) {
                    return local
                }
            }
            return entity.imageUrl?.takeIf { it.isNotBlank() }
        }

        fun parseBestDeezerArtist(
            rawJson: String,
            queryArtistName: String,
            jsonParser: Json = Json { ignoreUnknownKeys = true; isLenient = true }
        ): DeezerArtistPortrait? {
            val parsed = runCatching {
                jsonParser.decodeFromString<DeezerArtistSearchResponse>(rawJson)
            }.getOrNull() ?: return null

            if (parsed.data.isEmpty()) return null

            val targetKey = LibraryMetadataEngine.normalizeMatchKey(queryArtistName)
            val candidatesWithArt = parsed.data.mapNotNull { dto ->
                val url = pickBestPortraitUrl(dto) ?: return@mapNotNull null
                dto to url
            }
            if (candidatesWithArt.isEmpty()) return null

            val exact = candidatesWithArt.firstOrNull { (dto, _) ->
                LibraryMetadataEngine.normalizeMatchKey(dto.name) == targetKey
            }
            val prefix = exact ?: candidatesWithArt.firstOrNull { (dto, _) ->
                val k = LibraryMetadataEngine.normalizeMatchKey(dto.name)
                targetKey.isNotBlank() && (k.startsWith(targetKey) || targetKey.startsWith(k))
            }
            val (bestDto, bestUrl) = prefix ?: candidatesWithArt.first()

            return DeezerArtistPortrait(
                deezerArtistId = bestDto.id,
                matchedName = bestDto.name.ifBlank { queryArtistName },
                imageUrl = bestUrl
            )
        }

        private fun pickBestPortraitUrl(dto: DeezerArtistDto): String? {
            return listOf(dto.pictureXl, dto.pictureBig, dto.pictureMedium, dto.pictureSmall, dto.picture)
                .firstOrNull { url ->
                    !url.isNullOrBlank() &&
                        !url.contains("/images/artist//", ignoreCase = true) &&
                        !url.endsWith("/artist/", ignoreCase = true)
                }
        }
    }
}
