package com.rexmusic.app.data.downloader

import android.content.Context
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.rexmusic.app.audio.streaming.AudioCandidateDescriptor
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.DownloadJob
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.images.StandardArtwork
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Structured candidate metadata returned by fast `yt-dlp --flat-playlist --dump-json ytsearchN:` queries.
 */
data class YtDlpSearchCandidate(
    val videoId: String,
    val title: String,
    val uploader: String,
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val description: String = ""
)

/**
 * Abstracts on-device audio acquisition & transcoding so Android hardware builds run
 * native yt-dlp + QuickJS + FFmpeg locally while Robolectric unit tests can inject test doubles.
 */
interface OnDeviceAudioAcquirer {
    suspend fun acquireAudioFile(
        job: DownloadJob,
        workDir: File,
        onProgress: suspend (progress: Float, status: DownloadJobStatus, message: String) -> Unit
    ): File

    fun cancelAcquisition(jobId: String)

    suspend fun fetchArtworkBytes(artworkUrl: String): ByteArray? = null
}

@Singleton
class YoutubeDlAudioAcquirer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient
) : OnDeviceAudioAcquirer {

    private val initMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var engineInitialized = false

    @Volatile
    private var ytdlpUpdatedThisSession = false

    private val updateClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    suspend fun ensureInitialized(forceExtractorCheck: Boolean = false) {
        initMutex.withLock {
            if (!engineInitialized) {
                withContext(Dispatchers.IO) {
                    YoutubeDL.getInstance().init(context)
                    FFmpeg.getInstance().init(context)
                }
                engineInitialized = true
            }
            if (forceExtractorCheck || !ytdlpUpdatedThisSession) {
                ensureLatestYtDlpBinaryLocked(forceCheck = forceExtractorCheck)
            }
        }
    }

    /**
     * Youtubedl-android's built-in updater uses a hardcoded 10s readTimeout that frequently times out on
     * mobile connections and reverts to the bundled older zipapp. Instead, fetch the official latest
     * pure-Python yt-dlp zipapp cleanly with generous timeouts into no_backup/youtubedl-android/yt-dlp.
     */
    private fun ensureLatestYtDlpBinaryLocked(forceCheck: Boolean) {
        ytdlpUpdatedThisSession = true
        runCatching {
            val baseDir = File(context.noBackupFilesDir, "youtubedl-android").apply { mkdirs() }
            val ytdlpDir = File(baseDir, "yt-dlp").apply { mkdirs() }
            val targetBin = File(ytdlpDir, "yt-dlp")
            val stampFile = File(baseDir, "rex_ytdlp_check_v2.txt")

            val lastCheckMs = stampFile.takeIf { it.exists() }
                ?.readText()
                ?.substringBefore('|')
                ?.toLongOrNull() ?: 0L
            val lastTag = stampFile.takeIf { it.exists() }
                ?.readText()
                ?.substringAfter('|', "")
                ?.trim()
                .orEmpty()
            val now = System.currentTimeMillis()
            val withinCooldown = !forceCheck &&
                targetBin.exists() &&
                targetBin.length() > MIN_YTDLP_BINARY_BYTES &&
                lastTag.isNotBlank() &&
                (now - lastCheckMs) < UPDATE_COOLDOWN_MS
            if (withinCooldown) return

            var latestTag = ""
            var downloadUrl = LATEST_YTDLP_DIRECT_URL

            runCatching {
                val metaReq = Request.Builder()
                    .url(LATEST_YTDLP_RELEASE_API)
                    .header("Accept", "application/vnd.github+json")
                    .header("User-Agent", "RexMusic-Android")
                    .build()
                updateClient.newCall(metaReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val root = json.parseToJsonElement(resp.body.string()).jsonObject
                        latestTag = root["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val assetUrl = root["assets"]?.jsonArray
                            ?.firstOrNull { el ->
                                el.jsonObject["name"]?.jsonPrimitive?.contentOrNull == "yt-dlp"
                            }
                            ?.jsonObject
                            ?.get("browser_download_url")
                            ?.jsonPrimitive?.contentOrNull
                        if (!assetUrl.isNullOrBlank()) {
                            downloadUrl = assetUrl
                        }
                    }
                }
            }

            if (latestTag.isNotBlank() &&
                latestTag == lastTag &&
                !forceCheck &&
                targetBin.exists() &&
                targetBin.length() > MIN_YTDLP_BINARY_BYTES
            ) {
                stampFile.writeText("$now|$latestTag")
                return
            }

            val tmpFile = File(baseDir, "yt-dlp.tmp")
            try {
                val binReq = Request.Builder()
                    .url(downloadUrl)
                    .header("User-Agent", "RexMusic-Android")
                    .build()
                updateClient.newCall(binReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        resp.body.byteStream().use { input ->
                            FileOutputStream(tmpFile).use { output -> input.copyTo(output) }
                        }
                        if (tmpFile.exists() && tmpFile.length() > MIN_YTDLP_BINARY_BYTES) {
                            tmpFile.setReadable(true, false)
                            if (targetBin.exists()) targetBin.delete()
                            if (!tmpFile.renameTo(targetBin)) {
                                tmpFile.copyTo(targetBin, overwrite = true)
                                tmpFile.delete()
                            }
                            targetBin.setReadable(true, false)
                            val savedTag = latestTag.ifBlank { "latest" }
                            stampFile.writeText("$now|$savedTag")
                            Log.i(TAG, "Updated on-device yt-dlp to $savedTag (${targetBin.length()} bytes)")
                        }
                    }
                }
            } finally {
                if (tmpFile.exists()) tmpFile.delete()
            }
        }.onFailure { err ->
            Log.w(TAG, "Non-fatal yt-dlp check skipped: ${err.message}")
        }
    }

    override suspend fun acquireAudioFile(
        job: DownloadJob,
        workDir: File,
        onProgress: suspend (progress: Float, status: DownloadJobStatus, message: String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        workDir.mkdirs()
        onProgress(0.06f, DownloadJobStatus.MATCHING, "Preparing on-device audio engine...")
        ensureInitialized(forceExtractorCheck = false)

        val fmt = if (job.quality == DownloadAudioQuality.LOW) {
            "mp3"
        } else {
            job.format.lowercase().let { if (it in OUTPUT_FORMATS) it else "flac" }
        }
        val candidateQueries = buildCandidateQueries(job)

        var acquiredFile: File? = null
        var lastError: Exception? = null
        val ytdlpCacheDir = File(context.cacheDir, "rex_ytdlp_cache").apply { mkdirs() }
        val onWifi = isWifiTransportActive()

        for ((idx, searchQuery) in candidateQueries.withIndex()) {
            onProgress(
                0.14f + idx * 0.03f,
                DownloadJobStatus.MATCHING,
                "Matching \"$searchQuery\" on device..."
            )
            cleanWorkDirAudio(workDir)
            try {
                acquiredFile = runYtDlpSearch(
                    job = job,
                    searchQuery = searchQuery,
                    fmt = fmt,
                    workDir = workDir,
                    cacheDir = ytdlpCacheDir,
                    forceIpv4 = false,
                    onProgress = onProgress
                )
                break
            } catch (err: Exception) {
                if (err is YoutubeDL.CanceledException || err is InterruptedException) {
                    throw err
                }
                lastError = err
                val msgLower = err.message.orEmpty().lowercase()
                val isVerificationGate = "not a bot" in msgLower || "sign in to confirm" in msgLower

                // Dual-stack home Wi-Fi ISPs often trigger shared IPv6 blocks while IPv4 connects cleanly.
                // Perform a single clean IPv4 transport fallback before reporting a verification block.
                if (idx == 0) {
                    if (isVerificationGate || onWifi) {
                        runCatching {
                            cleanWorkDirAudio(workDir)
                            onProgress(
                                0.16f,
                                DownloadJobStatus.MATCHING,
                                "Retrying over IPv4 transport for \"$searchQuery\"..."
                            )
                            acquiredFile = runYtDlpSearch(
                                job = job,
                                searchQuery = searchQuery,
                                fmt = fmt,
                                workDir = workDir,
                                cacheDir = ytdlpCacheDir,
                                forceIpv4 = true,
                                onProgress = onProgress
                            )
                        }.onFailure { ipv4Err ->
                            if (ipv4Err is YoutubeDL.CanceledException || ipv4Err is InterruptedException) {
                                throw ipv4Err
                            }
                            lastError = ipv4Err as? Exception ?: err
                        }
                        if (acquiredFile != null) break
                    }
                    if (isVerificationGate) {
                        throw (lastError ?: err)
                    }
                    // On first non-gate failure, refresh yt-dlp binary once in case extractor shifted
                    runCatching { ensureInitialized(forceExtractorCheck = true) }
                } else if (isVerificationGate) {
                    throw err
                }
            }
        }

        val audioFile = acquiredFile
            ?: throw (lastError ?: IllegalStateException("Audio file was not generated on device for ${job.title}"))

        onProgress(0.91f, DownloadJobStatus.PROCESSING, "Embedding metadata & album artwork...")
        val safeName = sanitizeFileName("${job.artist} - ${job.title}").ifBlank { "rex_track" }
        val targetFile = File(workDir, "$safeName.${audioFile.extension.lowercase()}")
        if (audioFile.absolutePath != targetFile.absolutePath) {
            if (!audioFile.renameTo(targetFile)) {
                audioFile.copyTo(targetFile, overwrite = true)
                audioFile.delete()
            }
        }
        embedMetadataAndArtwork(targetFile, job, workDir)
        targetFile
    }

    private fun isWifiTransportActive(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val activeNet = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNet) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun runYtDlpSearch(
        job: DownloadJob,
        searchQuery: String,
        fmt: String,
        workDir: File,
        cacheDir: File,
        forceIpv4: Boolean,
        onProgress: suspend (progress: Float, status: DownloadJobStatus, message: String) -> Unit
    ): File {
        val outputTemplate = File(workDir, "raw_%(id)s.%(ext)s").absolutePath
        val isLowQuality = job.quality == DownloadAudioQuality.LOW
        val ytFormatSelector = if (isLowQuality) {
            "bestaudio[abr<=128]/bestaudio/best"
        } else {
            "bestaudio/best"
        }
        val audioQualityFlag = if (isLowQuality) "128K" else "0"
        val ytTarget = if (searchQuery.startsWith("http://") || searchQuery.startsWith("https://")) {
            searchQuery
        } else {
            "ytsearch1:$searchQuery"
        }
        val request = YoutubeDLRequest(ytTarget).apply {
            addOption("--no-update")
            addOption("--cache-dir", cacheDir.absolutePath)
            if (forceIpv4) {
                addOption("--force-ipv4")
            }
            addOption("--no-playlist")
            addOption("--playlist-items", "1")
            addOption("--match-filter", "duration < 900")
            addOption("--remote-components", "ejs:github")
            addOption("--extract-audio")
            addOption("--audio-format", fmt)
            addOption("--audio-quality", audioQualityFlag)
            addOption("--format", ytFormatSelector)
            addOption("--socket-timeout", "25")
            addOption("--retries", "3")
            addOption("--fragment-retries", "3")
            addOption("-o", outputTemplate)
        }

        var lastEmitAtMs = 0L
        var lastPercent = -1
        val jobProgressScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

        var execException: Exception? = null
        try {
            YoutubeDL.getInstance().execute(request, job.id) { progress, etaInSeconds, line ->
                val lower = line.lowercase()
                val now = System.currentTimeMillis()
                val pct = progress.toInt().coerceIn(0, 100)
                val isTranscodeStage = "[extractaudio]" in lower || "[ffmpeg]" in lower || "postprocess" in lower

                if (isTranscodeStage || pct != lastPercent && (now - lastEmitAtMs >= 350L || pct >= 99)) {
                    lastEmitAtMs = now
                    lastPercent = pct
                    val mappedProgress = if (isTranscodeStage) 0.86f else (0.18f + (pct / 100f) * 0.66f)
                    val status = if (isTranscodeStage) DownloadJobStatus.PROCESSING else DownloadJobStatus.DOWNLOADING
                    val qualityTag = if (isLowQuality) "Low 128k" else fmt.uppercase()
                    val msg = when {
                        isTranscodeStage -> "Converting to ${fmt.uppercase()} ($qualityTag)..."
                        etaInSeconds > 0 -> "Downloading $qualityTag ($pct% • ${etaInSeconds}s)"
                        else -> "Downloading $qualityTag ($pct%)"
                    }
                    jobProgressScope.launch {
                        onProgress(mappedProgress, status, msg)
                    }
                }
            }
        } catch (e: Exception) {
            if (e is YoutubeDL.CanceledException || e is InterruptedException) {
                throw e
            }
            execException = e
        } finally {
            jobProgressScope.cancel()
        }

        // Prefer exact requested extension first (flac or mp3); only succeed if real converted audio file exists
        val producedTarget = findGeneratedAudioFile(workDir, fmt)
        if (producedTarget != null) {
            return producedTarget
        }

        if (execException != null) {
            throw execException
        }
        throw IllegalStateException("Audio file was not generated on device for ${job.title}")
    }

    private fun findGeneratedAudioFile(workDir: File, requestedFmt: String): File? {
        val files = workDir.listFiles()?.filter { it.isFile && it.length() > MIN_OUTPUT_AUDIO_BYTES } ?: return null
        files.firstOrNull { it.extension.equals(requestedFmt, ignoreCase = true) }?.let { return it }
        return files.firstOrNull { it.extension.lowercase() in OUTPUT_FORMATS }
    }

    override suspend fun fetchArtworkBytes(artworkUrl: String): ByteArray? = withContext(Dispatchers.IO) {
        val cleaned = artworkUrl.trim()
        if (!cleaned.startsWith("http")) return@withContext null
        runCatching {
            val req = Request.Builder().url(cleaned).build()
            okHttpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body.bytes().takeIf { it.size > 256 } else null
            }
        }.getOrNull()
    }

    private fun embedMetadataAndArtwork(file: File, job: DownloadJob, workDir: File) {
        val ext = file.extension.lowercase()
        if (ext !in OUTPUT_FORMATS) return

        val artUrl = job.artworkUrl?.trim()?.takeIf { it.startsWith("http") }
        val artTemp = File(workDir, "cover_temp.jpg")
        var artBytes: ByteArray? = null
        if (artUrl != null) {
            runCatching {
                val req = Request.Builder().url(artUrl).build()
                okHttpClient.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val bytes = resp.body.bytes()
                        if (bytes.size > 256) {
                            artBytes = bytes
                            artTemp.writeBytes(bytes)
                        }
                    }
                }
            }
        }

        try {
            if (embedMetadataWithFfmpeg(file, ext, job, artTemp.takeIf { it.exists() && it.length() > 256L })) {
                return
            }

            // Android-safe jaudiotagger fallback using StandardArtwork (never ArtworkFactory/ImageIO)
            runCatching {
                val audioFile = AudioFileIO.read(file)
                val tag = audioFile.tagOrCreateAndSetDefault
                if (job.title.isNotBlank()) tag.setField(FieldKey.TITLE, job.title.trim())
                if (job.artist.isNotBlank()) tag.setField(FieldKey.ARTIST, job.artist.trim())
                if (job.album.isNotBlank()) tag.setField(FieldKey.ALBUM, job.album.trim())
                val albumArtist = job.albumArtist.trim().ifBlank {
                    LibraryMetadataEngine.extractPrimaryArtist(job.artist)
                }
                if (albumArtist.isNotBlank()) tag.setField(FieldKey.ALBUM_ARTIST, albumArtist)
                if (job.trackNumber > 0) tag.setField(FieldKey.TRACK, job.trackNumber.toString())
                if (job.discNumber > 0) tag.setField(FieldKey.DISC_NO, job.discNumber.toString())
                if (job.releaseYear > 0) tag.setField(FieldKey.YEAR, job.releaseYear.toString())
                if (job.genre.isNotBlank()) tag.setField(FieldKey.GENRE, job.genre.trim())

                val bytes = artBytes
                if (bytes != null) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    val artwork = StandardArtwork().apply {
                        binaryData = bytes
                        mimeType = "image/jpeg"
                        pictureType = 3
                        if (bounds.outWidth > 0 && bounds.outHeight > 0) {
                            width = bounds.outWidth
                            height = bounds.outHeight
                        }
                    }
                    tag.deleteArtworkField()
                    tag.setField(artwork)
                }
                audioFile.commit()
            }
        } finally {
            artTemp.delete()
        }
    }

    private fun embedMetadataWithFfmpeg(
        audioFile: File,
        ext: String,
        job: DownloadJob,
        coverFile: File?
    ): Boolean {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: return false
        val ffmpegBin = File(nativeDir, "libffmpeg.so")
        if (!ffmpegBin.exists()) return false

        val tempOut = File(audioFile.parentFile, "tagged_${System.nanoTime()}.$ext")
        return try {
            val baseDir = File(context.noBackupFilesDir, "youtubedl-android/packages")
            val ffLib = File(baseDir, "ffmpeg/usr/lib").absolutePath
            val pyLib = File(baseDir, "python/usr/lib").absolutePath

            val cmd = mutableListOf(
                ffmpegBin.absolutePath,
                "-y",
                "-i", audioFile.absolutePath
            )
            if (coverFile != null) {
                cmd.addAll(listOf("-i", coverFile.absolutePath))
                cmd.addAll(listOf("-map", "0:a", "-map", "1:v"))
            } else {
                cmd.addAll(listOf("-map", "0:a"))
            }
            cmd.addAll(listOf("-c", "copy"))
            if (ext == "mp3") {
                cmd.addAll(listOf("-id3v2_version", "3", "-write_id3v1", "1"))
            }
            if (coverFile != null) {
                cmd.addAll(
                    listOf(
                        "-disposition:v:0", "attached_pic",
                        "-metadata:s:v", "title=Album cover",
                        "-metadata:s:v", "comment=Cover (front)"
                    )
                )
            }
            if (job.title.isNotBlank()) cmd.addAll(listOf("-metadata", "title=${job.title.trim()}"))
            if (job.artist.isNotBlank()) {
                cmd.addAll(listOf("-metadata", "artist=${job.artist.trim()}"))
                val albumArtist = job.albumArtist.trim().ifBlank {
                    LibraryMetadataEngine.extractPrimaryArtist(job.artist)
                }
                if (albumArtist.isNotBlank()) cmd.addAll(listOf("-metadata", "album_artist=$albumArtist"))
            }
            if (job.album.isNotBlank()) cmd.addAll(listOf("-metadata", "album=${job.album.trim()}"))
            if (job.trackNumber > 0) cmd.addAll(listOf("-metadata", "track=${job.trackNumber}"))
            if (job.discNumber > 0) cmd.addAll(listOf("-metadata", "disc=${job.discNumber}"))
            if (job.releaseYear > 0) cmd.addAll(listOf("-metadata", "date=${job.releaseYear}"))
            if (job.genre.isNotBlank()) cmd.addAll(listOf("-metadata", "genre=${job.genre.trim()}"))
            cmd.add(tempOut.absolutePath)

            val pb = ProcessBuilder(cmd)
            val env = pb.environment()
            val curLd = env["LD_LIBRARY_PATH"].orEmpty()
            env["LD_LIBRARY_PATH"] = listOf(nativeDir, ffLib, pyLib, curLd)
                .filter { it.isNotBlank() }
                .joinToString(File.pathSeparator)
            pb.redirectErrorStream(true)
            val proc = pb.start()
            proc.inputStream.bufferedReader().use { it.readText() }
            val exitCode = proc.waitFor()
            if (exitCode == 0 && tempOut.exists() && tempOut.length() > MIN_OUTPUT_AUDIO_BYTES) {
                if (!tempOut.renameTo(audioFile)) {
                    tempOut.copyTo(audioFile, overwrite = true)
                    tempOut.delete()
                }
                true
            } else {
                tempOut.delete()
                false
            }
        } catch (e: Exception) {
            Log.w(TAG, "FFmpeg metadata tagger fallback: ${e.message}")
            tempOut.delete()
            false
        }
    }

    override fun cancelAcquisition(jobId: String) {
        runCatching { YoutubeDL.getInstance().destroyProcessById(jobId) }
    }

    /**
     * Searches YouTube rapidly using bundled `yt-dlp` (`--flat-playlist --dump-json ytsearchN:`)
     * so Spotify-mode tracks can validate exact studio audio versions via [com.rexmusic.app.data.spotify.SpotifyMatchValidationEngine].
     */
    suspend fun searchCandidatesViaYtDlp(
        query: String,
        limit: Int = 6,
        cookieHeader: String = ""
    ): List<YtDlpSearchCandidate> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) return@withContext emptyList()
        ensureInitialized(forceExtractorCheck = false)
        val cacheDir = File(context.cacheDir, "rex_ytdlp_cache").apply { mkdirs() }
        val cookieFile = writeNetscapeCookieTempFile(cookieHeader)
        try {
            val request = YoutubeDLRequest("ytsearch${limit.coerceIn(1, 10)}:$cleanQuery").apply {
                addOption("--flat-playlist")
                addOption("--dump-json")
                addOption("--no-playlist")
                addOption("--no-update")
                addOption("--skip-download")
                addOption("--force-ipv4")
                addOption("--socket-timeout", "6")
                addOption("--cache-dir", cacheDir.absolutePath)
                if (cookieFile != null) {
                    addOption("--cookies", cookieFile.absolutePath)
                }
            }
            val resp = YoutubeDL.getInstance().execute(request, "srch_${cleanQuery.hashCode()}")
            val rawOut = resp.out.orEmpty()
            rawOut.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("{") }
                .mapNotNull { line ->
                    runCatching {
                        val obj = json.parseToJsonElement(line).jsonObject
                        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (id.isBlank()) return@runCatching null
                        val title = (obj["track"]?.jsonPrimitive?.contentOrNull
                            ?: obj["title"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()
                        val rawTitle = obj["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().ifBlank { title }
                        val uploader = (obj["channel"]?.jsonPrimitive?.contentOrNull
                            ?: obj["uploader"]?.jsonPrimitive?.contentOrNull).orEmpty().trim()
                        val artist = obj["artist"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                        val album = obj["album"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                        val durSec = obj["duration"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: 0.0
                        val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        YtDlpSearchCandidate(
                            videoId = id,
                            title = rawTitle,
                            uploader = uploader,
                            artist = artist,
                            album = album,
                            durationMs = (durSec * 1000.0).toLong().coerceAtLeast(0L),
                            description = desc
                        )
                    }.getOrNull()
                }
                .distinctBy { it.videoId }
                .toList()
        } finally {
            runCatching { cookieFile?.delete() }
        }
    }

    /**
     * Resolves direct playable audio stream descriptors via in-app yt-dlp (`--dump-single-json --force-ipv4`)
     * as a resilient fallback whenever Direct InnerTube / NewPipe extraction hits Wi-Fi IP or bot challenges.
     */
    suspend fun resolveStreamDescriptorsViaYtDlp(
        videoId: String,
        cookieHeader: String = ""
    ): List<AudioCandidateDescriptor> = withContext(Dispatchers.IO) {
        ensureInitialized(forceExtractorCheck = false)
        val cacheDir = File(context.cacheDir, "rex_ytdlp_cache").apply { mkdirs() }
        val url = "https://music.youtube.com/watch?v=${videoId.trim()}"
        val cookieFile = writeNetscapeCookieTempFile(cookieHeader)
        try {
            val request = YoutubeDLRequest(url).apply {
                addOption("--dump-single-json")
                addOption("--no-playlist")
                addOption("--no-update")
                addOption("--skip-download")
                addOption("--force-ipv4")
                addOption("--cache-dir", cacheDir.absolutePath)
                addOption("--extractor-args", "youtube:player_client=visionos,web_embedded,tv,mweb,android_vr")
                addOption("--socket-timeout", "8")
                addOption("-f", "bestaudio/best")
                if (cookieFile != null) {
                    addOption("--cookies", cookieFile.absolutePath)
                }
            }
            val resp = YoutubeDL.getInstance().execute(request, "stream_$videoId")
            val rawOut = resp.out?.trim().orEmpty()
            val jsonLine = rawOut.lineSequence().lastOrNull { it.trimStart().startsWith("{") } ?: return@withContext emptyList()
            val root = json.parseToJsonElement(jsonLine).jsonObject
            val candidates = mutableListOf<AudioCandidateDescriptor>()

            fun extractFromFormatObj(fmtObj: kotlinx.serialization.json.JsonObject) {
                val urlStr = fmtObj["url"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (!urlStr.startsWith("http")) return
                val vcodec = fmtObj["vcodec"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                val acodec = fmtObj["acodec"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                if (vcodec.isNotBlank() && vcodec != "none") return
                if (acodec == "none") return
                val ext = fmtObj["ext"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                val protocol = fmtObj["protocol"]?.jsonPrimitive?.contentOrNull?.lowercase().orEmpty()
                val isProgressive = "m3u8" !in protocol && "dash" !in protocol && !urlStr.contains("manifest")
                val abr = fmtObj["abr"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toInt()
                    ?: fmtObj["tbr"]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull()?.toInt()
                    ?: 128
                val isOpus = "opus" in acodec || ext == "webm" || ext == "opus"
                val isM4a = ext == "m4a" || "mp4a" in acodec || "aac" in acodec
                val mime = when {
                    isM4a -> "audio/mp4"
                    isOpus -> "audio/webm"
                    else -> "audio/webm"
                }
                val fmtName = if (isM4a) "M4A AAC" else if (isOpus) "WebM Opus" else ext.uppercase().ifBlank { "Audio" }
                candidates.add(
                    AudioCandidateDescriptor(
                        url = urlStr,
                        formatName = fmtName,
                        mimeType = mime,
                        bitrateKbps = abr.coerceAtLeast(48),
                        isProgressiveHttp = isProgressive,
                        isOpusContainer = isOpus,
                        isM4aContainer = isM4a
                    )
                )
            }

            root["requested_formats"]?.jsonArray?.forEach { el ->
                runCatching { extractFromFormatObj(el.jsonObject) }
            }
            root["formats"]?.jsonArray?.forEach { el ->
                runCatching { extractFromFormatObj(el.jsonObject) }
            }
            if (candidates.isEmpty()) {
                extractFromFormatObj(root)
            }
            candidates.distinctBy { it.url }
        } finally {
            runCatching { cookieFile?.delete() }
        }
    }

    private fun writeNetscapeCookieTempFile(cookieHeader: String): File? {
        val raw = cookieHeader.trim()
        if (raw.isBlank()) return null
        val pairs = raw.split(';')
            .mapNotNull { seg ->
                val eq = seg.indexOf('=')
                if (eq <= 0) null else seg.substring(0, eq).trim() to seg.substring(eq + 1).trim()
            }
            .filter { (k, v) -> k.isNotBlank() && v.isNotBlank() }
        if (pairs.isEmpty()) return null
        val dir = File(context.cacheDir, "rex_ytdlp_cookies").apply { mkdirs() }
        val file = File(dir, "yt_cookies_${System.nanoTime()}.txt")
        val expire = (System.currentTimeMillis() / 1000L) + 86400L * 30L
        val content = buildString {
            append("# Netscape HTTP Cookie File\n")
            for ((k, v) in pairs) {
                append(".youtube.com\tTRUE\t/\tTRUE\t$expire\t$k\t$v\n")
                append(".google.com\tTRUE\t/\tTRUE\t$expire\t$k\t$v\n")
            }
        }
        file.writeText(content)
        return file
    }

    private fun cleanWorkDirAudio(dir: File) {
        dir.listFiles()?.forEach { f ->
            if (f.isFile && (f.extension.lowercase() in TEMP_CLEANUP_EXTS || f.name.startsWith("raw_"))) {
                f.delete()
            }
        }
    }

    private fun buildCandidateQueries(job: DownloadJob): List<String> {
        val ytmVideoUrl = job.spotifyTrackId
            ?.takeIf { it.startsWith("ytm_") }
            ?.removePrefix("ytm_")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?.let { "https://music.youtube.com/watch?v=$it" }
        val rawQuery = job.query.trim()
        val hasRealMetadata = !job.title.startsWith("Spotify Track ") && job.artist != "Spotify"
        val primaryArtist = job.artist.substringBefore(",").trim()
        val base = when {
            hasRealMetadata && job.artist.isNotBlank() && job.artist != "Unknown Artist" -> "${job.artist} - ${job.title}"
            rawQuery.isNotBlank() -> rawQuery
            else -> job.title
        }
        val cleanBase = "$primaryArtist ${job.title}".trim()
        return listOfNotNull(
            ytmVideoUrl,
            "$base official audio".trim().takeIf { it.isNotBlank() },
            "$base audio".trim().takeIf { it.isNotBlank() },
            if (cleanBase.isNotBlank()) "$cleanBase lyrics audio" else null
        ).distinct()
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().take(120)
    }

    companion object {
        private const val TAG = "OnDeviceAudio"
        private const val LATEST_YTDLP_RELEASE_API = "https://api.github.com/repos/yt-dlp/yt-dlp/releases/latest"
        private const val LATEST_YTDLP_DIRECT_URL = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp"
        private const val UPDATE_COOLDOWN_MS = 12L * 60L * 60L * 1000L
        private const val MIN_YTDLP_BINARY_BYTES = 2_000_000L
        private const val MIN_OUTPUT_AUDIO_BYTES = 16_384L
        private val OUTPUT_FORMATS = setOf("flac", "mp3")
        private val TEMP_CLEANUP_EXTS = setOf("flac", "mp3", "m4a", "opus", "ogg", "wav", "webm", "part", "ytdl")
    }
}
