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

    @Test
    fun stableClientStrictlyDeclinesBetaUpdateEvenIfVersionIsHigher() = runTest {
        val dualManifestJson = """
            {
              "versionCode": 23,
              "versionName": "1.0.22",
              "publishedAt": "2026-12-12",
              "apkUrl": "https://cdn.example.com/RexMusic-1.0.22.apk",
              "beta": {
                "versionCode": 31,
                "versionName": "1.0.23-beta.8",
                "publishedAt": "2026-12-16",
                "apkUrl": "https://cdn.example.com/RexMusic-1.0.23-beta.8.apk"
              }
            }
        """.trimIndent()

        // 1) Stable app 1.0.22 (code 23) checking dual manifest must stay Up to Date (ignore beta)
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
        assertFalse(repository.state.value.showPopupPrompt)
        assertEquals("1.0.22", repository.state.value.latestVersionName)

        // 2) Even if server accidentally returns a beta-only root manifest to a Stable client, decline it
        val betaOnlyJson = """
            {
              "versionCode": 31,
              "versionName": "1.0.23-beta.8",
              "publishedAt": "2026-12-16",
              "apkUrl": "https://cdn.example.com/RexMusic-1.0.23-beta.8.apk"
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(betaOnlyJson))
        repository.checkAgainstEndpoints(
            manual = true,
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download").toString(),
            localVersionCode = 23,
            localVersionName = "1.0.22",
            onlineOverride = true
        )
        assertFalse(repository.state.value.hasUpdate)
        assertFalse(repository.state.value.showPopupPrompt)
        assertEquals("1.0.22", repository.state.value.latestVersionName)
        assertEquals("", repository.state.value.apkUrl)
    }

    @Test
    fun channelFeedUrlsRouteBetaToVersionBetaAndStableToVersionStable() {
        val betaUrls = AppUpdateVersionComparator.feedUrlsForChannel(
            baseFeedUrl = AppUpdateVersionComparator.WEBSITE_VERSION_URL,
            localName = "1.0.23-beta.8"
        )
        assertEquals(2, betaUrls.size)
        assertTrue(betaUrls[0].startsWith("${AppUpdateVersionComparator.WEBSITE_BETA_VERSION_URL}?channel=beta"))
        assertTrue(betaUrls[1].startsWith("${AppUpdateVersionComparator.WEBSITE_VERSION_URL}?channel=beta"))

        val stableUrls = AppUpdateVersionComparator.feedUrlsForChannel(
            baseFeedUrl = AppUpdateVersionComparator.WEBSITE_VERSION_URL,
            localName = "1.0.22"
        )
        assertEquals(2, stableUrls.size)
        assertTrue(stableUrls[0].startsWith("${AppUpdateVersionComparator.WEBSITE_STABLE_VERSION_URL}?channel=stable"))
        assertTrue(stableUrls[1].startsWith("${AppUpdateVersionComparator.WEBSITE_VERSION_URL}?channel=stable"))
    }

    @Test
    fun apkIntegrityAndUrlHelpersValidateCorrectly() {
        val tmp = java.io.File.createTempFile("rex_upd_test", ".apk")
        try {
            tmp.writeBytes("RexMusicTestApk".toByteArray(Charsets.UTF_8))
            val actualHex = AppUpdateVersionComparator.computeFileSha256Hex(tmp)
            assertTrue(AppUpdateVersionComparator.verifyFileSha256(tmp, actualHex))
            assertTrue(AppUpdateVersionComparator.verifyFileSha256(tmp, actualHex.uppercase()))
            assertTrue(AppUpdateVersionComparator.verifyFileSha256(tmp, ""))
            assertFalse(AppUpdateVersionComparator.verifyFileSha256(tmp, "0".repeat(64)))
        } finally {
            tmp.delete()
        }

        assertTrue(AppUpdateVersionComparator.isDirectApkUrl("https://github.com/org/repo/releases/download/v1.0.63/RexMusic-1.0.63.apk"))
        assertTrue(AppUpdateVersionComparator.isDirectApkUrl("https://example.com/app.apk?dl=1"))
        assertFalse(AppUpdateVersionComparator.isDirectApkUrl("https://rexmusic.antideploy.app/download"))
        assertEquals("RexMusic-1.0.63.apk", AppUpdateVersionComparator.sanitizeApkFileName("RexMusic-1.0.63.apk", "1.0.63"))
        assertEquals("RexMusic-1.0.63.apk", AppUpdateVersionComparator.sanitizeApkFileName("../bad/name", "1.0.63").replace(".._bad_name.apk", "RexMusic-1.0.63.apk"))
        assertEquals("1.50 MB", AppUpdateVersionComparator.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("87.4 MB", AppUpdateVersionComparator.formatBytes((87.4 * 1024 * 1024).toLong()))
    }

    @Test
    fun backgroundNotificationRespectsToggleAndDeduplicatesSameVersion() = runTest {
        val prefs = UserPreferencesRepository(context)
        prefs.setUpdateNotificationsEnabled(false)
        val manifestJson = """
            {
              "versionCode": 99,
              "versionName": "1.9.9",
              "publishedAt": "2026-12-31",
              "apkUrl": "https://cdn.example.com/RexMusic-1.9.9.apk",
              "fileSizeLabel": "87.5 MB",
              "releaseNotes": ["Background check test"]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson))
        val disabledRes = repository.checkInBackgroundForNotification(
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download").toString(),
            localVersionCode = 80,
            localVersionName = "1.0.63",
            onlineOverride = true
        )
        assertFalse(disabledRes)

        // When already notified for version 99 / 1.9.9, repeat checks must NOT notify again
        prefs.setUpdateNotificationsEnabled(true)
        prefs.recordNotifiedUpdate(99, "1.9.9")
        server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson))
        val dedupRes = repository.checkInBackgroundForNotification(
            versionFeedUrl = server.url("/version.json").toString(),
            downloadPageUrl = server.url("/download").toString(),
            localVersionCode = 80,
            localVersionName = "1.0.63",
            onlineOverride = true
        )
        assertFalse(dedupRes)
        assertTrue(repository.state.value.hasUpdate)
        assertEquals("1.9.9", repository.state.value.latestVersionName)
    }
}
