package com.rexmusic.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.update.AppUpdateRepository
import com.rexmusic.app.domain.model.AppUpdateVersionComparator
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AppUpdateCheckerTest {

    private lateinit var context: Context
    private lateinit var server: MockWebServer
    private lateinit var repository: AppUpdateRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
        repository = AppUpdateRepository(
            context = context,
            okHttpClient = OkHttpClient(),
            json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = true },
            prefsRepo = UserPreferencesRepository(context)
        )
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    @Test
    fun versionComparisonDetectsNewerSemverAndCodeCleanly() {
        assertTrue(AppUpdateVersionComparator.isNewerRelease(22, "1.0.21", 21, "1.0.20"))
        assertTrue(AppUpdateVersionComparator.isNewerRelease(21, "1.0.21", 21, "1.0.20"))
        assertTrue(AppUpdateVersionComparator.isNewerRelease(22, "1.0.20", 21, "1.0.20"))
        assertFalse(AppUpdateVersionComparator.isNewerRelease(21, "1.0.20", 21, "1.0.20"))
        assertFalse(AppUpdateVersionComparator.isNewerRelease(19, "1.0.19", 21, "1.0.20"))
    }

    @Test
    fun targetDownloadUrlPrefersDirectApkAndFallsBackToDownloadPage() {
        assertEquals(
            "https://github.com/rex/releases/RexMusic-1.0.21.apk",
            AppUpdateVersionComparator.resolveTargetDownloadUrl(
                apkUrl = "https://github.com/rex/releases/RexMusic-1.0.21.apk",
                downloadPageUrl = "https://rexmusic.antideploy.app/download.html"
            )
        )
        assertEquals(
            "https://rexmusic.antideploy.app/downloads/RexMusic.apk",
            AppUpdateVersionComparator.resolveTargetDownloadUrl(
                apkUrl = "./downloads/RexMusic.apk",
                downloadPageUrl = "https://rexmusic.antideploy.app/download.html"
            )
        )
        assertEquals(
            "https://rexmusic.antideploy.app/download",
            AppUpdateVersionComparator.WEBSITE_DOWNLOAD_PAGE_URL
        )
        assertEquals(
            "https://rexmusic.antideploy.app/download.html",
            AppUpdateVersionComparator.resolveTargetDownloadUrl(
                apkUrl = "",
                downloadPageUrl = "https://rexmusic.antideploy.app/download.html"
            )
        )
    }

    @Test
    fun fallbackHtmlParserReadsMetaTagsRegardlessOfAttributeOrder() {
        val html = """
            <html><head>
            <meta name="rexmusic-version" content="1.0.22" />
            <meta content="23" name="rexmusic-version-code" />
            <meta name="rexmusic-apk-url" content="https://cdn.example.com/rex.apk" />
            </head></html>
        """.trimIndent()
        val parsed = AppUpdateVersionComparator.parseFallbackHtmlMetadata(html)
        assertNotNull(parsed)
        assertEquals("1.0.22", parsed?.versionName)
        assertEquals(23, parsed?.versionCode)
        assertEquals("https://cdn.example.com/rex.apk", parsed?.apkUrl)
    }

    @Test
    fun repositoryFetchesUpdateTriggersPopupAndSupportsLaterDismissal() = runTest {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "versionCode": 25,
                      "versionName": "1.0.25",
                      "publishedAt": "2026-12-15",
                      "downloadPageUrl": "${server.url("/download.html")}",
                      "apkUrl": "https://cdn.example.com/RexMusic-1.0.25.apk",
                      "fileSizeLabel": "135 MB",
                      "releaseNotes": ["New Equalizer Curves", "Faster Downloads"]
                    }
                    """.trimIndent()
                )
        )

        repository.checkAgainstEndpoints(
            manual = false,
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download.html").toString(),
            localVersionCode = 21,
            localVersionName = "1.0.20",
            onlineOverride = true
        )

        val afterCheck = repository.state.value
        assertTrue(afterCheck.hasUpdate)
        assertTrue(afterCheck.showPopupPrompt)
        assertEquals("1.0.25", afterCheck.latestVersionName)
        assertEquals(listOf("New Equalizer Curves", "Faster Downloads"), afterCheck.releaseNotes)
        assertNull(afterCheck.lastError)

        // Pressing "Later" hides popup while preserving Settings update availability
        repository.dismissPopupForLater()
        assertFalse(repository.state.value.showPopupPrompt)
        assertTrue(repository.state.value.hasUpdate)

        // Re-checking in same session keeps "Later" suppressed unless manual
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"versionCode":25,"versionName":"1.0.25"}""")
        )
        repository.checkAgainstEndpoints(
            manual = false,
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download.html").toString(),
            localVersionCode = 21,
            localVersionName = "1.0.20",
            onlineOverride = true
        )
        assertFalse(repository.state.value.showPopupPrompt)
    }

    @Test
    fun repositoryFallsBackToDownloadHtmlWhenVersionJsonUnavailable() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    <html><head>
                    <meta name="rexmusic-version" content="1.0.24" />
                    <meta name="rexmusic-version-code" content="24" />
                    <meta name="rexmusic-apk-url" content="https://cdn.example.com/RexMusic-1.0.24.apk" />
                    </head></html>
                    """.trimIndent()
                )
        )

        repository.checkAgainstEndpoints(
            manual = true,
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download.html").toString(),
            localVersionCode = 21,
            localVersionName = "1.0.20",
            onlineOverride = true
        )

        val state = repository.state.value
        assertTrue(state.hasUpdate)
        assertEquals("1.0.24", state.latestVersionName)
        assertEquals("https://cdn.example.com/RexMusic-1.0.24.apk", state.apkUrl)
    }

    @Test
    fun betaChannelOrderingRespectsPrereleaseAndStableGraduation() = runTest {
        assertTrue(
            AppUpdateVersionComparator.isNewerRelease(
                remoteCode = 25,
                remoteName = "1.0.23-beta.2",
                localCode = 24,
                localName = "1.0.23-beta.1"
            )
        )
        assertTrue(
            AppUpdateVersionComparator.isNewerRelease(
                remoteCode = 26,
                remoteName = "1.0.23",
                localCode = 24,
                localName = "1.0.23-beta.1"
            )
        )
        assertFalse(
            AppUpdateVersionComparator.isNewerRelease(
                remoteCode = 24,
                remoteName = "1.0.23-beta.1",
                localCode = 26,
                localName = "1.0.23"
            )
        )

        val dualManifestJson = """
            {
              "versionCode": 23,
              "versionName": "1.0.22",
              "publishedAt": "2026-12-12",
              "apkUrl": "https://cdn.example.com/RexMusic-1.0.22.apk",
              "beta": {
                "versionCode": 25,
                "versionName": "1.0.23-beta.2",
                "publishedAt": "2026-12-17",
                "apkUrl": "https://cdn.example.com/RexMusic-1.0.23-beta.2.apk",
                "releaseNotes": ["YT Music improvements"]
              }
            }
        """.trimIndent()

        // Stable user on 1.0.22 must NOT be prompted for beta
        server.enqueue(MockResponse().setResponseCode(200).setBody(dualManifestJson))
        repository.checkAgainstEndpoints(
            manual = true,
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download").toString(),
            localVersionCode = 23,
            localVersionName = "1.0.22",
            onlineOverride = true
        )
        assertFalse(repository.state.value.hasUpdate)

        // Beta tester on 1.0.23-beta.1 gets 1.0.23-beta.2
        server.enqueue(MockResponse().setResponseCode(200).setBody(dualManifestJson))
        repository.checkAgainstEndpoints(
            manual = true,
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download").toString(),
            localVersionCode = 24,
            localVersionName = "1.0.23-beta.1",
            onlineOverride = true
        )
        assertTrue(repository.state.value.hasUpdate)
        assertEquals("1.0.23-beta.2", repository.state.value.latestVersionName)
    }
}
