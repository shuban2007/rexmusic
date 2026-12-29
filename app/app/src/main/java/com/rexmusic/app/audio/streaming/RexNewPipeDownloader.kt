package com.rexmusic.app.audio.streaming

import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OkHttp-backed NewPipeExtractor Downloader adapter used for fast in-app YouTube audio fallback
 * extraction. Supports authenticated YouTube cookies + SAPISIDHASH authorization, persistent
 * HTTP connection pooling, and transparent IPv4 fallback for Wi-Fi networks where residential
 * IPv6 ranges trigger temporary verification challenges.
 */
@Singleton
class RexNewPipeDownloader @Inject constructor(
    okHttpClient: OkHttpClient
) : Downloader() {

    @Volatile
    private var youtubeSessionCookieHeader: String = ""

    @Volatile
    private var youtubeSessionSapisid: String = ""

    @Volatile
    private var youtubeVisitorData: String = ""

    @Volatile
    private var youtubeAuthUserIndex: String = "0"

    @Volatile
    var preferIpv4ForExtractor: Boolean = false

    fun updateSessionCookieHeader(cookieHeader: String) {
        updateSessionCredentials(cookieHeader = cookieHeader)
    }

    fun updateSessionCredentials(
        cookieHeader: String,
        sapisid: String = "",
        visitorData: String = "",
        authUserIndex: String = "0"
    ) {
        youtubeSessionCookieHeader = cookieHeader.trim()
        youtubeSessionSapisid = sapisid.trim()
        youtubeVisitorData = visitorData.trim()
        youtubeAuthUserIndex = authUserIndex.trim().ifBlank { "0" }
    }

    private val ipv4FirstDns = Dns { hostname ->
        val all = Dns.SYSTEM.lookup(hostname)
        val v4 = all.filterIsInstance<Inet4Address>()
        if (v4.isEmpty()) all else v4 + all.filterNot { it is Inet4Address }
    }

    private val ipv4Dns = Dns { hostname ->
        val all = Dns.SYSTEM.lookup(hostname)
        all.filterIsInstance<Inet4Address>().ifEmpty { all }
    }

    private val dualStackClient: OkHttpClient = okHttpClient.newBuilder()
        .apply { interceptors().clear() }
        .dns(ipv4FirstDns)
        .connectionPool(ConnectionPool(10, 3, TimeUnit.MINUTES))
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    private val ipv4Client: OkHttpClient = dualStackClient.newBuilder()
        .dns(ipv4Dns)
        .build()

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val builder = okhttp3.Request.Builder().url(request.url())

        val headers = request.headers()
        var hasUserAgent = false
        var hasCookie = false
        var hasAuth = false
        for ((key, values) in headers) {
            if (key.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
            if (key.equals("Cookie", ignoreCase = true)) hasCookie = true
            if (key.equals("Authorization", ignoreCase = true)) hasAuth = true
            for (v in values) {
                builder.addHeader(key, v)
            }
        }
        if (!hasUserAgent) {
            builder.header("User-Agent", DEFAULT_BROWSER_UA)
        }
        if (isYouTubeOriginUrl(request.url())) {
            val cookies = youtubeSessionCookieHeader
            if (!hasCookie && cookies.isNotBlank()) {
                builder.header("Cookie", cookies)
                if (!hasAuth) {
                    val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(cookies)
                    val sapisid = youtubeSessionSapisid.ifBlank {
                        YouTubeMusicInnerTubeParser.extractPrimarySapisid(cookieMap).orEmpty()
                    }
                    if (sapisid.isNotBlank()) {
                        YouTubeMusicInnerTubeParser.buildAuthorizationHeader(
                            cookieMap = cookieMap + ("SAPISID" to sapisid),
                            origin = YouTubeMusicInnerTubeParser.YTM_ORIGIN
                        )?.let { auth ->
                            builder.header("Authorization", auth)
                            builder.header("Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                            builder.header("X-Origin", YouTubeMusicInnerTubeParser.YTM_ORIGIN)
                            builder.header("X-Goog-AuthUser", youtubeAuthUserIndex)
                        }
                    }
                }
            }
            if (youtubeVisitorData.isNotBlank()) {
                builder.header("X-Goog-Visitor-Id", youtubeVisitorData)
            }
        }

        val method = request.httpMethod().uppercase()
        val data = request.dataToSend()
        when (method) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            "POST" -> builder.post((data ?: ByteArray(0)).toRequestBody(null))
            "PUT" -> builder.put((data ?: ByteArray(0)).toRequestBody(null))
            "DELETE" -> builder.delete(data?.toRequestBody(null))
            else -> builder.method(method, data?.toRequestBody(null))
        }

        val activeClient = if (preferIpv4ForExtractor) ipv4Client else dualStackClient
        activeClient.newCall(builder.build()).execute().use { resp ->
            val code = resp.code
            val latestUrl = resp.request.url.toString()
            if (code == 429 || latestUrl.contains("/sorry/", ignoreCase = true)) {
                throw ReCaptchaException(
                    "YouTube temporarily requested verification on this network connection.",
                    latestUrl
                )
            }
            val respBody = resp.body.string()
            return Response(
                code,
                resp.message,
                resp.headers.toMultimap(),
                respBody,
                latestUrl
            )
        }
    }

    companion object {
        private const val DEFAULT_BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

        private fun isYouTubeOriginUrl(url: String): Boolean {
            val lower = url.lowercase()
            return "youtube.com/" in lower || "youtubei.googleapis.com/" in lower
        }
    }
}
