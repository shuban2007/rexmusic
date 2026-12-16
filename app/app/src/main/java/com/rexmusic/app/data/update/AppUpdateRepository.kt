package com.rexmusic.app.data.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import com.rexmusic.app.BuildConfig
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.domain.model.AppUpdateState
import com.rexmusic.app.domain.model.AppUpdateVersionComparator
import com.rexmusic.app.domain.model.RemoteAppVersionManifest
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AppUpdateRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    private val prefsRepo: UserPreferencesRepository
) {
    private val checkMutex = Mutex()
    @Volatile private var lastSuccessfulCheckMs: Long = 0L
    @Volatile private var dismissedVersionTagInSession: String? = null

    private val _state = MutableStateFlow(
        AppUpdateState(
            currentVersionCode = BuildConfig.VERSION_CODE,
            currentVersionName = BuildConfig.VERSION_NAME
        )
    )
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    suspend fun checkOnAppLaunch() {
        val autoCheck = runCatching { prefsRepo.preferences.first().autoCheckUpdates }.getOrDefault(true)
        if (!autoCheck) return
        if (!hasInternetConnection()) return
        checkAgainstEndpoints(manual = false)
    }

    suspend fun checkOnForegroundRelaunch() {
        val autoCheck = runCatching { prefsRepo.preferences.first().autoCheckUpdates }.getOrDefault(true)
        if (!autoCheck) return
        if (!hasInternetConnection()) return
        val now = System.currentTimeMillis()
        if (lastSuccessfulCheckMs > 0L && (now - lastSuccessfulCheckMs) < FOREGROUND_COOLDOWN_MS) {
            return
        }
        checkAgainstEndpoints(manual = false)
    }

    suspend fun checkManually() {
        checkAgainstEndpoints(manual = true)
    }

    internal suspend fun checkAgainstEndpoints(
        manual: Boolean,
        versionFeedUrl: String = AppUpdateVersionComparator.WEBSITE_VERSION_URL,
        downloadPageUrl: String = AppUpdateVersionComparator.WEBSITE_DOWNLOAD_PAGE_URL,
        localVersionCode: Int = BuildConfig.VERSION_CODE,
        localVersionName: String = BuildConfig.VERSION_NAME,
        onlineOverride: Boolean? = null
    ) {
        if (checkMutex.isLocked) return
        checkMutex.withLock {
            val online = onlineOverride ?: hasInternetConnection()
            if (!online) {
                if (manual) {
                    _state.value = _state.value.copy(
                        isChecking = false,
                        hasCheckedOnce = true,
                        lastError = "No internet connection detected. Connect to Wi-Fi or mobile data and try again."
                    )
                }
                return
            }

            _state.value = _state.value.copy(
                isChecking = true,
                lastError = if (manual) null else _state.value.lastError
            )

            val channelFeedUrls = AppUpdateVersionComparator.feedUrlsForChannel(versionFeedUrl, localVersionName)
            val result = withContext(Dispatchers.IO) {
                fetchManifestFromWebsite(channelFeedUrls, downloadPageUrl)
            }

            result.onSuccess { manifest ->
                val now = System.currentTimeMillis()
                lastSuccessfulCheckMs = now
                val targetManifest = AppUpdateVersionComparator.resolveTargetManifest(
                    rootManifest = manifest,
                    localCode = localVersionCode,
                    localName = localVersionName
                )
                val isBetaClient = AppUpdateVersionComparator.isPrerelease(localVersionName)
                val targetIsBeta = AppUpdateVersionComparator.isPrerelease(targetManifest.versionName)
                val declinedBetaForStable = !isBetaClient && targetIsBeta
                val hasNewer = AppUpdateVersionComparator.isChannelCompatibleUpdate(
                    remoteManifest = targetManifest,
                    localCode = localVersionCode,
                    localName = localVersionName
                )
                val remoteTag = "${targetManifest.versionCode}:${targetManifest.versionName.trim()}"
                val shouldPromptPopup = hasNewer && (manual || dismissedVersionTagInSession != remoteTag)
                val effectivePageUrl = targetManifest.downloadPageUrl.takeIf { it.startsWith("http") }
                    ?: downloadPageUrl

                _state.value = _state.value.copy(
                    currentVersionCode = localVersionCode,
                    currentVersionName = localVersionName,
                    isChecking = false,
                    hasCheckedOnce = true,
                    hasUpdate = hasNewer,
                    latestVersionCode = if (declinedBetaForStable) localVersionCode else targetManifest.versionCode.takeIf { it > 0 },
                    latestVersionName = if (declinedBetaForStable) localVersionName else targetManifest.versionName.takeIf { it.isNotBlank() },
                    publishedAt = if (declinedBetaForStable) null else targetManifest.publishedAt.takeIf { it.isNotBlank() },
                    fileName = if (declinedBetaForStable) null else targetManifest.fileName.takeIf { it.isNotBlank() },
                    fileSizeLabel = if (declinedBetaForStable) null else targetManifest.fileSizeLabel.takeIf { it.isNotBlank() },
                    downloadPageUrl = effectivePageUrl,
                    apkUrl = if (declinedBetaForStable) "" else targetManifest.apkUrl.trim(),
                    releaseNotes = if (declinedBetaForStable) emptyList() else targetManifest.releaseNotes,
                    lastCheckedAtMs = now,
                    lastError = null,
                    showPopupPrompt = shouldPromptPopup
                )
            }.onFailure { err ->
                _state.value = _state.value.copy(
                    isChecking = false,
                    hasCheckedOnce = if (manual) true else _state.value.hasCheckedOnce,
                    lastError = if (manual) {
                        err.message ?: "Unable to reach rexmusic.antideploy.app right now."
                    } else {
                        _state.value.lastError
                    }
                )
            }
        }
    }

    fun dismissPopupForLater() {
        val cur = _state.value
        val latestName = cur.latestVersionName.orEmpty().trim()
        val latestCode = cur.latestVersionCode ?: 0
        if (latestName.isNotBlank() || latestCode > 0) {
            dismissedVersionTagInSession = "$latestCode:$latestName"
        }
        _state.value = cur.copy(showPopupPrompt = false)
    }

    fun openUpdateDownload(launchContext: Context = context): Boolean {
        val cur = _state.value
        val targetUrl = AppUpdateVersionComparator.resolveTargetDownloadUrl(
            apkUrl = cur.apkUrl,
            downloadPageUrl = cur.downloadPageUrl
        )
        val launched = runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchContext.startActivity(intent)
        }.isSuccess

        if (launched) {
            dismissPopupForLater()
        } else {
            _state.value = cur.copy(
                lastError = "No browser or download handler found. Visit $targetUrl"
            )
        }
        return launched
    }

    private fun fetchManifestFromWebsite(
        versionFeedUrls: List<String>,
        downloadPageUrl: String
    ): Result<RemoteAppVersionManifest> {
        var lastError: Throwable? = null
        for (feedUrl in versionFeedUrls) {
            val bustSeparator = if ('?' in feedUrl) '&' else '?'
            val feedRequest = Request.Builder()
                .url("${feedUrl}${bustSeparator}ts=${System.currentTimeMillis()}")
                .header("Cache-Control", "no-cache")
                .header("Accept", "application/json")
                .get()
                .build()

            val attemptErr = runCatching {
                okHttpClient.newCall(feedRequest).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val body = resp.body.string()
                        val parsed = json.decodeFromString<RemoteAppVersionManifest>(body)
                        if (parsed.versionName.isNotBlank() || parsed.versionCode > 0) {
                            return Result.success(parsed)
                        }
                    }
                    error("Website returned HTTP ${resp.code}")
                }
            }.exceptionOrNull()
            if (attemptErr != null) {
                lastError = attemptErr
            }
        }
        val feedError: Throwable? = lastError

        // Resilient HTML fallback from download.html <meta name="rexmusic-*">
        val htmlRequest = Request.Builder()
            .url(downloadPageUrl)
            .header("Cache-Control", "no-cache")
            .get()
            .build()

        runCatching {
            okHttpClient.newCall(htmlRequest).execute().use { resp ->
                if (resp.isSuccessful) {
                    val html = resp.body.string()
                    AppUpdateVersionComparator.parseFallbackHtmlMetadata(html)?.let { fallback ->
                        return Result.success(fallback)
                    }
                }
            }
        }

        return Result.failure(feedError ?: IllegalStateException("Unable to read release info from website"))
    }

    @Suppress("DEPRECATION")
    private fun hasInternetConnection(): Boolean = runCatching {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val network = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
            val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val hasTransport = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            hasInternet && hasTransport
        } else {
            cm.activeNetworkInfo?.isConnected == true
        }
    }.getOrDefault(false)

    companion object {
        private const val FOREGROUND_COOLDOWN_MS = 20_000L
    }
}
