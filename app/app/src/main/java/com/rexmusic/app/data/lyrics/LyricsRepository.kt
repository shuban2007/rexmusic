package com.rexmusic.app.data.lyrics

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.rexmusic.app.data.dao.LyricsDao
import com.rexmusic.app.data.entity.LyricsCacheEntity
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsProviderPreference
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
        forceRefresh: Boolean = false,
        providerPreference: LyricsProviderPreference = LyricsProviderPreference.LRCLIB,
        isYouTubeSignedIn: Boolean = false,
        isSpotifySession: Boolean = false,
        youtubeLyricsFetcher: (suspend (Track) -> LyricsDocument?)? = null
    ): LyricsDocument = withContext(Dispatchers.IO) {
        val trackKey = MetadataNormalizer.buildTrackCacheKey(track.title, track.artist, track.durationMs)
        val effectiveYtFetcher = if (isSpotifySession || track.isSpotifyStream) null else youtubeLyricsFetcher
        val useSessionProvider = providerPreference == LyricsProviderPreference.SESSION_PROVIDER ||
            providerPreference == LyricsProviderPreference.YOUTUBE_MUSIC
        val preferYouTubeMusic = !isSpotifySession && !track.isSpotifyStream &&
            (useSessionProvider || (providerPreference == LyricsProviderPreference.AUTO && effectiveYtFetcher != null && (isYouTubeSignedIn || track.isOnlineStream)))

        // 1. Offline Room cache (respecting strict session isolation & provider preference)
        if (!forceRefresh) {
            lyricsDao.getByTrackKey(trackKey)?.let { cached ->
                val cachedSource = runCatching { LyricsSource.valueOf(cached.source) }.getOrDefault(LyricsSource.LOCAL_CACHE)
                val cacheMatchesPreference = when {
                    cachedSource == LyricsSource.LOCAL_CACHE -> true
                    (isSpotifySession || track.isSpotifyStream) && cachedSource == LyricsSource.YOUTUBE_MUSIC -> false
                    !allowNetworkFetch -> true
                    providerPreference == LyricsProviderPreference.LRCLIB -> cachedSource == LyricsSource.LRCLIB
                    useSessionProvider && (isSpotifySession || track.isSpotifyStream) -> cachedSource == LyricsSource.SPOTIFY_MATCHED
                    preferYouTubeMusic -> cachedSource == LyricsSource.YOUTUBE_MUSIC
                    else -> true
                }
                if (cacheMatchesPreference) {
                    if (!cached.rawLrc.isNullOrBlank()) {
                        val parsed = LrcParser.parse(
                            rawLrc = cached.rawLrc,
                            trackKey = trackKey,
                            source = cachedSource,
                            fallbackDurationMs = track.durationMs
                        )
                        return@withContext if (cachedSource == LyricsSource.YOUTUBE_MUSIC &&
                            !LyricsSyncValidator.isVerifiedSynced(parsed, track.durationMs)
                        ) {
                            parsed.copy(
                                synced = false,
                                lines = emptyList(),
                                isWordTimingEstimated = true
                            )
                        } else {
                            parsed
                        }
                    } else if (!cached.plainLyrics.isNullOrBlank()) {
                        return@withContext LyricsDocument(
                            trackKey = trackKey,
                            source = cachedSource,
                            synced = false,
                            plainLyrics = cached.plainLyrics,
                            isWordTimingEstimated = true,
                            fetchedAtMs = cached.fetchedAtMs
                        )
                    }
                }
            }
        }

        suspend fun tryYouTubeMusic(): LyricsDocument? {
            if (!allowNetworkFetch || effectiveYtFetcher == null) return null
            val ytDoc = runCatching { effectiveYtFetcher.invoke(track) }.getOrNull()
                ?.takeIf { it.lines.isNotEmpty() || !it.plainLyrics.isNullOrBlank() }
                ?: return null
            val rawLrc = if (ytDoc.synced && ytDoc.lines.isNotEmpty()) {
                serializeLinesToLrc(ytDoc.lines)
            } else null
            cacheLyrics(track, trackKey, ytDoc, rawLrc)
            return ytDoc
        }

        fun tryLocalSidecarAndEmbedded(): LyricsDocument? {
            if (track.isOnlineStream) return null
            findSidecarLrc(track)?.let { sidecarRaw ->
                val doc = LrcParser.parse(sidecarRaw, trackKey, LyricsSource.SIDECAR_LRC, track.durationMs)
                return doc
            }
            val ext = track.contentUri.substringAfterLast('.', "mp3").substringBefore('?')
            metadataExtractor.extractEmbeddedLyrics(Uri.parse(track.contentUri), ext)?.let { embedded ->
                return LrcParser.parse(embedded, trackKey, LyricsSource.EMBEDDED_TAG, track.durationMs)
            }
            return null
        }

        // Strict Spotify Session: never touch YouTube Music lyrics (Spotify has no public Web API lyrics endpoint,
        // so Spotify Lyrics uses Spotify track metadata matched cleanly against open LRCLIB lyrics).
        if (isSpotifySession || track.isSpotifyStream) {
            val targetSource = if (useSessionProvider) LyricsSource.SPOTIFY_MATCHED else LyricsSource.LRCLIB
            if (allowNetworkFetch) {
                fetchFromLrclib(track, trackKey, sourceOverride = targetSource)?.let { fetched ->
                    return@withContext fetched
                }
            }
            tryLocalSidecarAndEmbedded()?.let { local ->
                cacheLyrics(track, trackKey, local, if (local.synced) serializeLinesToLrc(local.lines) else null)
                return@withContext local
            }
        } else if (providerPreference == LyricsProviderPreference.LRCLIB) {
            if (allowNetworkFetch) {
                fetchFromLrclib(track, trackKey)?.let { fetched ->
                    return@withContext fetched
                }
            }
            tryLocalSidecarAndEmbedded()?.let { local ->
                cacheLyrics(track, trackKey, local, if (local.synced) serializeLinesToLrc(local.lines) else null)
                return@withContext local
            }
            tryYouTubeMusic()?.let { return@withContext it }
        } else if (preferYouTubeMusic) {
            // Default for YT Music logged-in users or explicit YT Music selection: YT Music first, LRCLIB fallback
            tryYouTubeMusic()?.let { return@withContext it }
            tryLocalSidecarAndEmbedded()?.let { local ->
                cacheLyrics(track, trackKey, local, if (local.synced) serializeLinesToLrc(local.lines) else null)
                return@withContext local
            }
            if (allowNetworkFetch) {
                fetchFromLrclib(track, trackKey)?.let { fetched ->
                    return@withContext fetched
                }
            }
        } else {
            // Offline / non-signed-in Auto mode: local sidecar/embedded -> LRCLIB -> YT Music fallback
            tryLocalSidecarAndEmbedded()?.let { local ->
                cacheLyrics(track, trackKey, local, if (local.synced) serializeLinesToLrc(local.lines) else null)
                return@withContext local
            }
            if (allowNetworkFetch) {
                fetchFromLrclib(track, trackKey)?.let { fetched ->
                    return@withContext fetched
                }
                tryYouTubeMusic()?.let { return@withContext it }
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

    private fun serializeLinesToLrc(lines: List<com.rexmusic.app.domain.model.LyricLine>): String = buildString {
        for (line in lines) {
            val mins = line.startMs / 60_000L
            val secs = (line.startMs % 60_000L) / 1000L
            val centis = (line.startMs % 1000L) / 10L
            append("[%02d:%02d.%02d]%s\n".format(mins, secs, centis, line.text))
        }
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

    private suspend fun fetchFromLrclib(
        track: Track,
        trackKey: String,
        sourceOverride: LyricsSource = LyricsSource.LRCLIB
    ): LyricsDocument? {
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
            LrcParser.parse(syncedRaw, trackKey, sourceOverride, track.durationMs)
        } else {
            LyricsDocument(
                trackKey = trackKey,
                source = sourceOverride,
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
