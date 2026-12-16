package com.rexmusic.app.audio.streaming

import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * OkHttp-backed NewPipeExtractor Downloader adapter used cleanly for in-app YouTube audio stream resolution.
 */
@Singleton
class RexNewPipeDownloader @Inject constructor(
    okHttpClient: OkHttpClient
) : Downloader() {

    private val client: OkHttpClient = okHttpClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @Throws(IOException::class, ReCaptchaException::class)
    override fun execute(request: Request): Response {
        val builder = okhttp3.Request.Builder().url(request.url())

        val headers = request.headers()
        var hasUserAgent = false
        for ((key, values) in headers) {
            if (key.equals("User-Agent", ignoreCase = true)) hasUserAgent = true
            for (v in values) {
                builder.addHeader(key, v)
            }
        }
        if (!hasUserAgent) {
            builder.header("User-Agent", DEFAULT_BROWSER_UA)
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

        client.newCall(builder.build()).execute().use { resp ->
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
    }
}
