package com.rexmusic.app.data.lyrics

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.rexmusic.app.data.dao.LyricsDao
import com.rexmusic.app.data.entity.LyricsCacheEntity
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsSource
import com.rexmusic.app.domain.model.Track
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class LyricsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val lyricsDao: LyricsDao,
    private val metadataExtractor: AudioMetadataExtractor,
    okHttpClient: OkHttpClient,
    json: Json
) {
    private val lrclibApi: LrclibApiService = Retrofit.Builder()
        .baseUrl("https://lrclib.net/")
        .client(
            okHttpClient.newBuilder()
                .addInterceptor { chain ->
                    val req = chain.request().newBuilder()
                        .header("User-Agent", "RexMusic Android/1.0.0 (https://github.com/rexmusic)")
                        .build()
                    chain.proceed(req)
                }
                .build()
        )
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()
        .create(LrclibApiService::class.java)

    suspend fun getLyricsForTrack(
        track: Track,
        allowNetworkFetch: Boolean = true,
        forceRefresh: Boolean = false
    ): LyricsDocument = withContext(Dispatchers.IO) {
        val trackKey = MetadataNormalizer.buildTrackCacheKey(track.title, track.artist, track.durationMs)

        // 1. Offline Room cache
        if (!forceRefresh) {
            lyricsDao.getByTrackKey(trackKey)?.let { cached ->
                if (!cached.rawLrc.isNullOrBlank()) {
                    return@withContext LrcParser.parse(
                        rawLrc = cached.rawLrc,
                        trackKey = trackKey,
                        source = runCatching { LyricsSource.valueOf(cached.source) }.getOrDefault(LyricsSource.LOCAL_CACHE),
                        fallbackDurationMs = track.durationMs
                    )
                } else if (!cached.plainLyrics.isNullOrBlank()) {
                    return@withContext LyricsDocument(
                        trackKey = trackKey,
                        source = LyricsSource.LOCAL_CACHE,
                        synced = false,
                        plainLyrics = cached.plainLyrics,
                        isWordTimingEstimated = true,
                        fetchedAtMs = cached.fetchedAtMs
                    )
                }
            }
        }

        if (!track.isOnlineStream) {
            // 2. Sidecar .lrc detection in same folder
            findSidecarLrc(track)?.let { sidecarRaw ->
                val doc = LrcParser.parse(sidecarRaw, trackKey, LyricsSource.SIDECAR_LRC, track.durationMs)
                cacheLyrics(track, trackKey, doc, sidecarRaw)
                return@withContext doc
            }

            // 3. Embedded tag lyrics via jaudiotagger
            val ext = track.contentUri.substringAfterLast('.', "mp3").substringBefore('?')
            metadataExtractor.extractEmbeddedLyrics(Uri.parse(track.contentUri), ext)?.let { embedded ->
                val doc = LrcParser.parse(embedded, trackKey, LyricsSource.EMBEDDED_TAG, track.durationMs)
                cacheLyrics(track, trackKey, doc, if (doc.synced) embedded else null)
                return@withContext doc
            }
        }

        // 4. LRCLIB network lookup with metadata normalization
        if (allowNetworkFetch) {
            fetchFromLrclib(track, trackKey)?.let { fetched ->
                return@withContext fetched
            }
        }

        LyricsDocument(
            trackKey = trackKey,
            source = LyricsSource.NONE,
            synced = false,
            plainLyrics = null,
            lines = emptyList()
        )
    }

    fun observeCachedLyricsCount() = lyricsDao.observeCachedCount()

    fun observeCachedLyricsBytes() = lyricsDao.observeCachedBytes()

    suspend fun clearCachedLyricsOnly() = withContext(Dispatchers.IO) {
        lyricsDao.clearAll()
    }

    suspend fun saveCustomLrc(track: Track, rawLrc: String): LyricsDocument = withContext(Dispatchers.IO) {
        val trackKey = MetadataNormalizer.buildTrackCacheKey(track.title, track.artist, track.durationMs)
        val doc = LrcParser.parse(rawLrc, trackKey, LyricsSource.LOCAL_CACHE, track.durationMs)
        cacheLyrics(track, trackKey, doc, if (doc.synced) rawLrc else null)
        doc
    }

    private suspend fun fetchFromLrclib(track: Track, trackKey: String): LyricsDocument? {
        val cleanTitle = MetadataNormalizer.normalizeTitle(track.title)
        val cleanArtist = MetadataNormalizer.normalizeArtist(track.artist)
        val durSec = (track.durationMs / 1000L).toInt().takeIf { it > 0 }

        val candidates = mutableListOf<LrclibTrackResponse>()

        runCatching {
            val exactResp = lrclibApi.getLyrics(
                trackName = cleanTitle,
                artistName = cleanArtist,
                albumName = track.album.takeIf { it.isNotBlank() && it != "Unknown Album" },
                durationSeconds = durSec
            )
            if (exactResp.isSuccessful) {
                exactResp.body()?.let { candidates.add(it) }
            }
        }

        if (candidates.none { !it.syncedLyrics.isNullOrBlank() }) {
            runCatching {
                val searchResp = lrclibApi.searchLyrics(
                    trackName = cleanTitle,
                    artistName = cleanArtist.takeIf { it != "Unknown Artist" }
                )
                if (searchResp.isSuccessful) {
                    searchResp.body()?.let { candidates.addAll(it) }
                }
            }
        }

        val best = candidates
            .filter { !it.syncedLyrics.isNullOrBlank() || !it.plainLyrics.isNullOrBlank() }
            .maxByOrNull { item ->
                val syncedBonus = if (!item.syncedLyrics.isNullOrBlank()) 100.0 else 0.0
                val durPenalty = if (durSec != null && item.duration > 0) {
                    abs(item.duration - durSec)
                } else 0.0
                syncedBonus - durPenalty
            } ?: return null

        val syncedRaw = best.syncedLyrics?.takeIf { it.isNotBlank() }
        val doc = if (syncedRaw != null) {
            LrcParser.parse(syncedRaw, trackKey, LyricsSource.LRCLIB, track.durationMs)
        } else {
            LyricsDocument(
                trackKey = trackKey,
                source = LyricsSource.LRCLIB,
                synced = false,
                plainLyrics = best.plainLyrics,
                lines = emptyList(),
                isWordTimingEstimated = true
            )
        }
        cacheLyrics(track, trackKey, doc, syncedRaw)
        return doc
    }

    private fun findSidecarLrc(track: Track): String? {
        // Check file:// URI sibling directly
        val uri = Uri.parse(track.contentUri)
        if (uri.scheme == "file") {
            val candidates = listOfNotNull(
                runCatching { File(java.net.URI(track.contentUri)) }.getOrNull(),
                uri.path?.takeIf { it.isNotBlank() }?.let { File(it) },
                uri.schemeSpecificPart?.removePrefix("//")?.takeIf { it.isNotBlank() }?.let { File(Uri.decode(it)) }
            )
            for (audioFile in candidates) {
                val lrcFile = File(audioFile.parentFile, "${audioFile.nameWithoutExtension}.lrc")
                if (lrcFile.exists() && lrcFile.canRead()) {
                    return runCatching { lrcFile.readText() }.getOrNull()
                }
            }
        }

        // Check SAF tree folder sibling
        val folderUriStr = track.folderUri ?: return null
        return runCatching {
            val docFile = DocumentFile.fromSingleUri(context, uri)
            val audioName = docFile?.name?.substringBeforeLast('.') ?: return null
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUriStr)) ?: return null
            val lrcDoc = tree.findFile("$audioName.lrc") ?: return null
            context.contentResolver.openInputStream(lrcDoc.uri)?.bufferedReader()?.use { it.readText() }
        }.getOrNull()
    }

    private suspend fun cacheLyrics(
        track: Track,
        trackKey: String,
        doc: LyricsDocument,
        rawLrc: String?
    ) {
        lyricsDao.upsert(
            LyricsCacheEntity(
                trackKey = trackKey,
                trackTitle = track.title,
                artistName = track.artist,
                albumName = track.album,
                durationMs = track.durationMs,
                source = doc.source.name,
                synced = doc.synced,
                plainLyrics = doc.plainLyrics,
                rawLrc = rawLrc,
                isWordTimingEstimated = doc.isWordTimingEstimated,
                fetchedAtMs = System.currentTimeMillis()
            )
        )
    }
}
