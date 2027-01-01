package com.rexmusic.app.audio.streaming

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.Inet4Address
import java.util.concurrent.TimeUnit

/**
 * High-throughput chunked OkHttp [DataSource] tailored for YouTube `googlevideo.com` progressive
 * audio streams alongside standard HTTP sources:
 * - Splits unbounded `videoplayback` reads into bounded HTTP `Range` chunks (96 KB first chunk for
 *   snappy start, 512 KB steady-state) so YouTube CDN serves at full edge bandwidth without stalling.
 * - Shares pooled IPv4-preferred OkHttp clients across ExoPlayer opens so sockets never leak over long sessions.
 * - Retries transient chunk disconnects seamlessly at the exact byte cursor.
 */
@UnstableApi
class YoutubeChunkedOkHttpDataSource(
    private val streamingClient: OkHttpClient,
    private val ipv4StreamingClient: OkHttpClient,
    private val userAgent: String,
    private val chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES
) : BaseDataSource(/* isNetwork = */ true) {

    constructor(
        okHttpClient: OkHttpClient,
        userAgent: String,
        chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES
    ) : this(
        streamingClient = buildPreferredStreamingClient(okHttpClient),
        ipv4StreamingClient = buildStrictIpv4StreamingClient(okHttpClient),
        userAgent = userAgent,
        chunkSizeBytes = chunkSizeBytes
    )

    class Factory(
        okHttpClient: OkHttpClient,
        private val userAgent: String,
        private val chunkSizeBytes: Long = DEFAULT_CHUNK_BYTES
    ) : DataSource.Factory {
        private val sharedStreamingClient: OkHttpClient = buildPreferredStreamingClient(okHttpClient)
        private val sharedIpv4StreamingClient: OkHttpClient = buildStrictIpv4StreamingClient(sharedStreamingClient)

        override fun createDataSource(): DataSource = YoutubeChunkedOkHttpDataSource(
            streamingClient = sharedStreamingClient,
            ipv4StreamingClient = sharedIpv4StreamingClient,
            userAgent = userAgent,
            chunkSizeBytes = chunkSizeBytes
        )
    }

    private var dataSpec: DataSpec? = null
    private var currentResponse: Response? = null
    private var currentStream: InputStream? = null

    private var opened = false
    private var chunkedRangeMode = false
    private var preferIpv4Client = false
    private var currentReadPosition = 0L
    private var totalRemainingRequested = C.LENGTH_UNSET.toLong()
    private var remainingInCurrentChunk = C.LENGTH_UNSET.toLong()
    private var lastChunkWasTerminal = false
    private var knownTotalResourceLength = C.LENGTH_UNSET.toLong()
    private var transientRetryCount = 0
    private var consecutiveEmptyChunks = 0

    @Throws(IOException::class)
    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        transferInitializing(dataSpec)

        val uri = dataSpec.uri
        val startPos = dataSpec.position.coerceAtLeast(0L)
        currentReadPosition = startPos
        totalRemainingRequested = dataSpec.length
        knownTotalResourceLength = extractQueryClen(uri) ?: C.LENGTH_UNSET.toLong()
        chunkedRangeMode = shouldUseChunkedRange(uri)
        preferIpv4Client = false
        lastChunkWasTerminal = false
        transientRetryCount = 0
        consecutiveEmptyChunks = 0

        val initial = try {
            openNextChunk(dataSpec, isInitialOpen = true)
        } catch (initialErr: IOException) {
            if (initialErr is HttpDataSource.InvalidResponseCodeException &&
                initialErr.responseCode in NON_RETRYABLE_HTTP_CODES
            ) {
                throw initialErr
            }
            // Retry over strict IPv4 while preserving chunked Range mode so YouTube CDN never throttles bandwidth
            closeActiveChunkOnly()
            preferIpv4Client = true
            openNextChunk(dataSpec, isInitialOpen = true)
        }
        opened = true
        transferStarted(dataSpec)
        return initial
    }

    @Throws(IOException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (totalRemainingRequested == 0L) return C.RESULT_END_OF_INPUT

        val spec = dataSpec ?: return C.RESULT_END_OF_INPUT

        while (true) {
            if (totalRemainingRequested == 0L) return C.RESULT_END_OF_INPUT

            val stream = currentStream
            if (stream == null) {
                if (!chunkedRangeMode || lastChunkWasTerminal) return C.RESULT_END_OF_INPUT
                val avail = openNextChunk(spec, isInitialOpen = false)
                if (avail == 0L) return C.RESULT_END_OF_INPUT
                continue
            }

            val maxToRead = if (totalRemainingRequested != C.LENGTH_UNSET.toLong()) {
                minOf(length.toLong(), totalRemainingRequested).toInt()
            } else {
                length
            }
            if (maxToRead <= 0) return C.RESULT_END_OF_INPUT

            val readCount = try {
                stream.read(buffer, offset, maxToRead)
            } catch (ioe: IOException) {
                if (chunkedRangeMode && retriesRemainingForRead(ioe)) {
                    closeActiveChunkOnly()
                    if (openNextChunkWithRetry(spec)) {
                        continue
                    }
                }
                throw HttpDataSource.HttpDataSourceException.createForIOException(
                    ioe,
                    spec,
                    HttpDataSource.HttpDataSourceException.TYPE_READ
                )
            }

            if (readCount > 0) {
                consecutiveEmptyChunks = 0
                currentReadPosition += readCount
                if (totalRemainingRequested != C.LENGTH_UNSET.toLong()) {
                    totalRemainingRequested -= readCount
                }
                if (remainingInCurrentChunk != C.LENGTH_UNSET.toLong()) {
                    remainingInCurrentChunk = (remainingInCurrentChunk - readCount).coerceAtLeast(0L)
                }
                bytesTransferred(readCount)
                return readCount
            }

            // Current chunk hit EOF
            closeActiveChunkOnly()
            if (!chunkedRangeMode || lastChunkWasTerminal) {
                return C.RESULT_END_OF_INPUT
            }
            if (knownTotalResourceLength != C.LENGTH_UNSET.toLong() && currentReadPosition >= knownTotalResourceLength) {
                return C.RESULT_END_OF_INPUT
            }
            val posBeforeNext = currentReadPosition
            val nextAvail = if (openNextChunkWithRetry(spec)) remainingInCurrentChunk else 0L
            if (nextAvail == 0L && lastChunkWasTerminal) {
                return C.RESULT_END_OF_INPUT
            }
            if (nextAvail == 0L && currentReadPosition == posBeforeNext) {
                consecutiveEmptyChunks++
                if (consecutiveEmptyChunks >= MAX_EMPTY_NON_TERMINAL_CHUNKS) {
                    throw HttpDataSource.HttpDataSourceException.createForIOException(
                        EOFException("Stream returned repeated empty chunks at byte $currentReadPosition"),
                        spec,
                        HttpDataSource.HttpDataSourceException.TYPE_READ
                    )
                }
            }
        }
    }

    override fun getUri(): Uri? = dataSpec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> =
        currentResponse?.headers?.toMultimap() ?: emptyMap()

    @Throws(HttpDataSource.HttpDataSourceException::class)
    override fun close() {
        dataSpec = null
        try {
            closeActiveChunkOnly()
        } catch (ioe: IOException) {
            val dummySpec = DataSpec(Uri.EMPTY)
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                ioe,
                dummySpec,
                HttpDataSource.HttpDataSourceException.TYPE_CLOSE
            )
        } finally {
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    private fun openNextChunkWithRetry(spec: DataSpec): Boolean {
        var attempt = 0
        var lastErr: IOException? = null
        while (attempt < MAX_CHUNK_RETRIES) {
            try {
                val res = openNextChunk(spec, isInitialOpen = false)
                return res != 0L || !lastChunkWasTerminal
            } catch (ioe: IOException) {
                if (ioe is HttpDataSource.InvalidResponseCodeException &&
                    ioe.responseCode in NON_RETRYABLE_HTTP_CODES
                ) {
                    closeActiveChunkOnly()
                    throw ioe
                }
                lastErr = ioe
                closeActiveChunkOnly()
                attempt++
            }
        }
        throw lastErr ?: IOException("Stream chunk interrupted")
    }

    @Throws(IOException::class)
    private fun openNextChunk(spec: DataSpec, isInitialOpen: Boolean): Long {
        closeActiveChunkOnly()

        val pos = currentReadPosition
        if (knownTotalResourceLength != C.LENGTH_UNSET.toLong() && pos >= knownTotalResourceLength) {
            lastChunkWasTerminal = true
            remainingInCurrentChunk = 0L
            return 0L
        }

        val reqBuilder = Request.Builder().url(spec.uri.toString())
        var hasUa = false
        for ((k, v) in spec.httpRequestHeaders) {
            if (k.equals("Range", ignoreCase = true)) continue
            if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
            reqBuilder.header(k, v)
        }
        val clientTag = spec.uri.getQueryParameter("c")?.uppercase().orEmpty()
        if (!hasUa) {
            reqBuilder.header("User-Agent", resolveUserAgentForClientTag(clientTag, userAgent))
        }
        reqBuilder.header("Accept-Encoding", "identity")
        val isNativeMobileClient = clientTag.startsWith("ANDROID") ||
            clientTag.startsWith("IOS") ||
            clientTag.startsWith("VISIONOS")
        if (isYoutubeMediaHost(spec.uri) && !isNativeMobileClient) {
            val webOrigin = if (clientTag == "WEB_REMIX") "https://music.youtube.com" else "https://www.youtube.com"
            reqBuilder.header("Origin", webOrigin)
            reqBuilder.header("Referer", "$webOrigin/")
        }

        var expectedChunkCap = C.LENGTH_UNSET.toLong()
        if (chunkedRangeMode) {
            val activeChunkCap = if (isInitialOpen) {
                minOf(chunkSizeBytes, INITIAL_CHUNK_BYTES)
            } else {
                chunkSizeBytes
            }
            val endExclusiveFromRemaining = if (totalRemainingRequested != C.LENGTH_UNSET.toLong()) {
                pos + minOf(totalRemainingRequested, activeChunkCap) - 1L
            } else {
                pos + activeChunkCap - 1L
            }
            val boundedEnd = if (knownTotalResourceLength != C.LENGTH_UNSET.toLong()) {
                minOf(endExclusiveFromRemaining, knownTotalResourceLength - 1L)
            } else {
                endExclusiveFromRemaining
            }.coerceAtLeast(pos)
            expectedChunkCap = (boundedEnd - pos) + 1L
            reqBuilder.header("Range", "bytes=$pos-$boundedEnd")
        } else if (pos != 0L || spec.length != C.LENGTH_UNSET.toLong()) {
            val rangeHeader = buildString {
                append("bytes=")
                append(pos)
                append("-")
                if (spec.length != C.LENGTH_UNSET.toLong()) {
                    append(pos + spec.length - 1L)
                }
            }
            reqBuilder.header("Range", rangeHeader)
        }

        val activeClient = if (preferIpv4Client) ipv4StreamingClient else streamingClient
        val response = try {
            activeClient.newCall(reqBuilder.build()).execute()
        } catch (ioe: IOException) {
            if (!preferIpv4Client && ioe !is HttpDataSource.InvalidResponseCodeException) {
                preferIpv4Client = true
                return openNextChunk(spec, isInitialOpen)
            }
            throw HttpDataSource.HttpDataSourceException.createForIOException(
                ioe,
                spec,
                if (isInitialOpen) HttpDataSource.HttpDataSourceException.TYPE_OPEN
                else HttpDataSource.HttpDataSourceException.TYPE_READ
            )
        }

        val code = response.code
        if (code in TRANSIENT_RETRY_HTTP_CODES) {
            response.close()
            if (transientRetryCount < MAX_CHUNK_RETRIES) {
                transientRetryCount++
                try {
                    Thread.sleep(120L * transientRetryCount)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
                return openNextChunk(spec, isInitialOpen)
            }
        }
        transientRetryCount = 0
        if (code == 416) {
            response.close()
            lastChunkWasTerminal = true
            remainingInCurrentChunk = 0L
            if (isInitialOpen && pos == 0L) {
                throw HttpDataSource.InvalidResponseCodeException(
                    code,
                    response.message,
                    null,
                    response.headers.toMultimap(),
                    spec,
                    ByteArray(0)
                )
            }
            return 0L
        }

        if (code < 200 || code > 299) {
            val errBytes = runCatching { response.body.bytes() }.getOrElse { ByteArray(0) }
            val hdrs = response.headers.toMultimap()
            val msg = response.message
            response.close()
            throw HttpDataSource.InvalidResponseCodeException(
                code,
                msg,
                EOFException("HTTP $code"),
                hdrs,
                spec,
                errBytes
            )
        }

        val contentRange = response.header("Content-Range")
        val contentLength = response.body.contentLength().takeIf { it >= 0L } ?: C.LENGTH_UNSET.toLong()
        val totalFromHeader = parseTotalLengthFromContentRange(contentRange)
        if (totalFromHeader != null) {
            knownTotalResourceLength = totalFromHeader
        }

        currentResponse = response
        currentStream = response.body.byteStream()
        remainingInCurrentChunk = contentLength

        // If server ignored Range and returned 200 full body, treat stream as single response
        if (chunkedRangeMode && code == 200 && contentRange == null) {
            if (totalRemainingRequested != C.LENGTH_UNSET.toLong() && pos > 0L) {
                // Fast-skip manually only if small un-ranged server ignored Range on initial open
                skipFullyOrThrow(currentStream!!, pos)
            }
            chunkedRangeMode = false
            lastChunkWasTerminal = true
            val resolvedLen = if (contentLength != C.LENGTH_UNSET.toLong()) {
                maxOf(0L, contentLength - pos)
            } else {
                C.LENGTH_UNSET.toLong()
            }
            if (totalRemainingRequested != C.LENGTH_UNSET.toLong() && resolvedLen != C.LENGTH_UNSET.toLong()) {
                totalRemainingRequested = minOf(totalRemainingRequested, resolvedLen)
            }
            return if (isInitialOpen) {
                totalRemainingRequested.takeIf { it != C.LENGTH_UNSET.toLong() } ?: resolvedLen
            } else resolvedLen
        }

        // HTTP 206 partial content chunk handling
        if (chunkedRangeMode) {
            if (knownTotalResourceLength != C.LENGTH_UNSET.toLong()) {
                val endByte = parseRangeEndFromContentRange(contentRange)
                    ?: (pos + (contentLength.takeIf { it > 0L } ?: expectedChunkCap) - 1L)
                lastChunkWasTerminal = endByte >= knownTotalResourceLength - 1L
            } else if (contentLength != C.LENGTH_UNSET.toLong() && expectedChunkCap > 0L && contentLength < expectedChunkCap) {
                lastChunkWasTerminal = true
            }
        } else {
            lastChunkWasTerminal = true
        }

        if (isInitialOpen) {
            if (totalRemainingRequested == C.LENGTH_UNSET.toLong() && knownTotalResourceLength != C.LENGTH_UNSET.toLong()) {
                totalRemainingRequested = maxOf(0L, knownTotalResourceLength - pos)
            } else if (totalRemainingRequested != C.LENGTH_UNSET.toLong() && knownTotalResourceLength != C.LENGTH_UNSET.toLong()) {
                totalRemainingRequested = minOf(totalRemainingRequested, maxOf(0L, knownTotalResourceLength - pos))
            }
            return totalRemainingRequested.takeIf { it != C.LENGTH_UNSET.toLong() }
                ?: knownTotalResourceLength.takeIf { it != C.LENGTH_UNSET.toLong() }?.let { maxOf(0L, it - pos) }
                ?: C.LENGTH_UNSET.toLong()
        }

        return contentLength
    }

    private fun closeActiveChunkOnly() {
        runCatching { currentStream?.close() }
        currentStream = null
        runCatching { currentResponse?.close() }
        currentResponse = null
    }

    private fun retriesRemainingForRead(ioe: IOException): Boolean {
        val msg = ioe.message.orEmpty().lowercase()
        return "unexpected end of stream" in msg ||
            "timeout" in msg ||
            "reset" in msg ||
            "closed" in msg ||
            ioe !is HttpDataSource.InvalidResponseCodeException
    }

    private fun skipFullyOrThrow(stream: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val skipBuf = ByteArray(8192)
        val spec = dataSpec ?: DataSpec(Uri.EMPTY)
        while (remaining > 0L) {
            val skipped = stream.read(skipBuf, 0, minOf(remaining, skipBuf.size.toLong()).toInt())
            if (skipped == -1) {
                throw HttpDataSource.HttpDataSourceException(
                    spec,
                    PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
                    HttpDataSource.HttpDataSourceException.TYPE_OPEN
                )
            }
            remaining -= skipped
        }
    }

    companion object {
        const val INITIAL_CHUNK_BYTES = 96L * 1024L // 96 KB first read delivers near-instant audio start
        const val DEFAULT_CHUNK_BYTES = 512L * 1024L // 512 KB steady-state prevents long CDN hangs on mobile/Wi-Fi
        private const val MAX_CHUNK_RETRIES = 2
        private const val MAX_EMPTY_NON_TERMINAL_CHUNKS = 2
        internal const val STREAM_CONNECT_TIMEOUT_SECONDS = 8L
        internal const val STREAM_READ_TIMEOUT_SECONDS = 10L
        internal const val STREAM_CALL_TIMEOUT_SECONDS = 15L
        private val TRANSIENT_RETRY_HTTP_CODES = setOf(408, 429, 500, 502, 503, 504)
        private val NON_RETRYABLE_HTTP_CODES = setOf(401, 403, 404, 410)

        private val CONTENT_RANGE_REGEX = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

        private fun buildPreferredStreamingClient(base: OkHttpClient): OkHttpClient {
            val ipv4FirstDns = Dns { hostname ->
                val all = Dns.SYSTEM.lookup(hostname)
                val v4 = all.filterIsInstance<Inet4Address>()
                if (v4.isEmpty()) all else v4 + all.filterNot { it is Inet4Address }
            }
            return base.newBuilder()
                .apply { interceptors().clear() }
                .dns(ipv4FirstDns)
                .connectionPool(ConnectionPool(16, 3, TimeUnit.MINUTES))
                .retryOnConnectionFailure(true)
                .connectTimeout(STREAM_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(STREAM_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .build()
        }

        private fun buildStrictIpv4StreamingClient(base: OkHttpClient): OkHttpClient {
            val strictV4Dns = Dns { hostname ->
                val all = Dns.SYSTEM.lookup(hostname)
                all.filterIsInstance<Inet4Address>().ifEmpty { all }
            }
            return base.newBuilder()
                .apply { interceptors().clear() }
                .dns(strictV4Dns)
                .retryOnConnectionFailure(true)
                .connectTimeout(STREAM_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(STREAM_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
        }

        internal fun shouldUseChunkedRange(uri: Uri): Boolean {
            val host = uri.host.orEmpty().lowercase()
            return "googlevideo.com" in host || uri.path.orEmpty().contains("videoplayback")
        }

        private fun isYoutubeMediaHost(uri: Uri): Boolean {
            val host = uri.host.orEmpty().lowercase()
            return "googlevideo.com" in host || "youtube.com" in host || "youtu.be" in host
        }

        internal fun parseTotalLengthFromContentRange(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val match = CONTENT_RANGE_REGEX.find(header) ?: return null
            val totalStr = match.groupValues.getOrNull(3) ?: return null
            return if (totalStr == "*") null else totalStr.toLongOrNull()?.takeIf { it > 0L }
        }

        internal fun parseRangeEndFromContentRange(header: String?): Long? {
            if (header.isNullOrBlank()) return null
            val match = CONTENT_RANGE_REGEX.find(header) ?: return null
            return match.groupValues.getOrNull(2)?.toLongOrNull()
        }

        internal fun resolveUserAgentForClientTag(clientTag: String, defaultUserAgent: String): String = when {
            clientTag.startsWith("IOS") ->
                "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
            clientTag.startsWith("ANDROID_MUSIC") ->
                "com.google.android.apps.youtube.music/7.16.53 (Linux; U; Android 14) gzip"
            clientTag.startsWith("ANDROID_CREATOR") ->
                "com.google.android.apps.youtube.creator/24.30.100 (Linux; U; Android 14; en_US) gzip"
            clientTag.startsWith("ANDROID_TESTSUITE") ->
                "com.google.android.youtube/1.9 (Linux; U; Android 12; en_US) gzip"
            clientTag.startsWith("ANDROID_VR") ->
                "com.google.android.apps.youtube.vr.oculus/1.61.48 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1)"
            clientTag.startsWith("ANDROID") ->
                "com.google.android.youtube/20.10.38 (Linux; U; Android 14; en_US) gzip"
            clientTag.startsWith("VISIONOS") ->
                "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.6 Safari/605.1.15"
            clientTag.startsWith("TVHTML5") ->
                "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"
            clientTag.startsWith("MWEB") ->
                "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            clientTag.startsWith("WEB_EMBEDDED") ->
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            else -> defaultUserAgent
        }

        internal fun extractQueryClen(uri: Uri): Long? =
            uri.getQueryParameter("clen")?.toLongOrNull()?.takeIf { it > 0L }
    }
}
