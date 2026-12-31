package com.rexmusic.app.data.update

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.rexmusic.app.BuildConfig
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.domain.model.ApkDownloadStatus
import com.rexmusic.app.domain.model.AppUpdateState
import com.rexmusic.app.domain.model.AppUpdateVersionComparator
import com.rexmusic.app.domain.model.RemoteAppVersionManifest
import com.rexmusic.app.service.AppUpdateNotifier
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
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
    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var downloadJob: Job? = null
    @Volatile private var activeDownloadCall: Call? = null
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

    /**
     * Background check invoked by [com.rexmusic.app.service.AppUpdateCheckWorker] whenever the
     * device has internet access — even when the app hasn't been opened — posting a single
     * deduplicated notification per newly discovered version.
     */
    suspend fun checkInBackgroundForNotification(
        versionFeedUrl: String = AppUpdateVersionComparator.WEBSITE_VERSION_URL,
        downloadPageUrl: String = AppUpdateVersionComparator.WEBSITE_DOWNLOAD_PAGE_URL,
        localVersionCode: Int = BuildConfig.VERSION_CODE,
        localVersionName: String = BuildConfig.VERSION_NAME,
        onlineOverride: Boolean? = null
    ): Boolean {
        val prefs = runCatching { prefsRepo.preferences.first() }.getOrNull() ?: return false
        if (!prefs.updateNotificationsEnabled) return false
        val online = onlineOverride ?: hasInternetConnection()
        if (!online) return false

        val ok = checkAgainstEndpoints(
            manual = false,
            versionFeedUrl = versionFeedUrl,
            downloadPageUrl = downloadPageUrl,
            localVersionCode = localVersionCode,
            localVersionName = localVersionName,
            onlineOverride = online
        )
        if (!ok) return false

        val cur = _state.value
        val latestCode = cur.latestVersionCode ?: 0
        val latestName = cur.latestVersionName.orEmpty().trim()
        if (!cur.hasUpdate || latestName.isBlank()) return false

        val alreadyNotified = prefs.lastNotifiedUpdateCode == latestCode &&
            prefs.lastNotifiedUpdateName.equals(latestName, ignoreCase = true)
        if (alreadyNotified) return false

        val posted = AppUpdateNotifier.showUpdateAvailableNotification(
            context = context,
            versionName = latestName,
            fileSizeLabel = cur.fileSizeLabel,
            releaseNotes = cur.releaseNotes
        )
        if (posted) {
            prefsRepo.recordNotifiedUpdate(latestCode, latestName)
        }
        return posted
    }

    fun showPromptFromNotification(autoStartDownload: Boolean = false, launchContext: Context = context) {
        val cur = _state.value
        if (cur.hasUpdate) {
            _state.value = cur.copy(showPopupPrompt = true)
            if (autoStartDownload && cur.downloadStatus != ApkDownloadStatus.DOWNLOADING) {
                startInAppDownload(launchContext)
            }
        } else {
            downloadScope.launch {
                checkAgainstEndpoints(manual = true)
                val updated = _state.value
                if (updated.hasUpdate) {
                    _state.value = updated.copy(showPopupPrompt = true)
                    if (autoStartDownload) {
                        startInAppDownload(launchContext)
                    }
                }
            }
        }
    }

    internal suspend fun checkAgainstEndpoints(
        manual: Boolean,
        versionFeedUrl: String = AppUpdateVersionComparator.WEBSITE_VERSION_URL,
        downloadPageUrl: String = AppUpdateVersionComparator.WEBSITE_DOWNLOAD_PAGE_URL,
        localVersionCode: Int = BuildConfig.VERSION_CODE,
        localVersionName: String = BuildConfig.VERSION_NAME,
        onlineOverride: Boolean? = null
    ): Boolean {
        if (checkMutex.isLocked) return false
        return checkMutex.withLock {
            val online = onlineOverride ?: hasInternetConnection()
            if (!online) {
                if (manual) {
                    _state.value = _state.value.copy(
                        isChecking = false,
                        hasCheckedOnce = true,
                        lastError = "No internet connection detected. Connect to Wi-Fi or mobile data and try again."
                    )
                }
                return@withLock false
            }

            _state.value = _state.value.copy(
                isChecking = true,
                lastError = if (manual) null else _state.value.lastError
            )

            val channelFeedUrls = AppUpdateVersionComparator.feedUrlsForChannel(versionFeedUrl, localVersionName)
            val result = withContext(Dispatchers.IO) {
                fetchManifestFromWebsite(channelFeedUrls, downloadPageUrl)
            }

            result.fold(
                onSuccess = { manifest ->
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

                    val existingCur = _state.value
                    val versionChanged = existingCur.latestVersionCode != targetManifest.versionCode ||
                        existingCur.latestVersionName != targetManifest.versionName
                    val targetApkName = AppUpdateVersionComparator.sanitizeApkFileName(
                        targetManifest.fileName,
                        targetManifest.versionName
                    )
                    val cachedApk = File(updatesCacheDir(), targetApkName)
                    val cachedReady = hasNewer &&
                        cachedApk.exists() &&
                        cachedApk.length() > 0L &&
                        AppUpdateVersionComparator.verifyFileSha256(cachedApk, targetManifest.sha256)

                    _state.value = existingCur.copy(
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
                        sha256 = if (declinedBetaForStable) "" else targetManifest.sha256.trim(),
                        releaseNotes = if (declinedBetaForStable) emptyList() else targetManifest.releaseNotes,
                        lastCheckedAtMs = now,
                        lastError = null,
                        showPopupPrompt = shouldPromptPopup,
                        downloadStatus = when {
                            existingCur.downloadStatus == ApkDownloadStatus.DOWNLOADING && !versionChanged ->
                                ApkDownloadStatus.DOWNLOADING
                            cachedReady -> ApkDownloadStatus.READY_TO_INSTALL
                            versionChanged -> ApkDownloadStatus.IDLE
                            else -> existingCur.downloadStatus
                        },
                        downloadedApkPath = if (cachedReady) cachedApk.absolutePath else if (versionChanged) null else existingCur.downloadedApkPath,
                        downloadError = if (versionChanged) null else existingCur.downloadError
                    )
                    true
                },
                onFailure = { err ->
                    _state.value = _state.value.copy(
                        isChecking = false,
                        hasCheckedOnce = if (manual) true else _state.value.hasCheckedOnce,
                        lastError = if (manual) {
                            err.message ?: "Unable to reach rexmusic.antideploy.app right now."
                        } else {
                            _state.value.lastError
                        }
                    )
                    false
                }
            )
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

    /**
     * Downloads the APK directly inside RexMusic with live progress, SHA-256 integrity checking,
     * and launches the native Android Package Installer via [FileProvider] upon verification.
     */
    fun startInAppDownload(launchContext: Context = context) {
        val cur = _state.value
        if (cur.downloadStatus == ApkDownloadStatus.DOWNLOADING || cur.downloadStatus == ApkDownloadStatus.VERIFYING) {
            return
        }
        if (cur.downloadStatus == ApkDownloadStatus.READY_TO_INSTALL ||
            cur.downloadStatus == ApkDownloadStatus.INSTALL_PERMISSION_REQUIRED
        ) {
            val cachedPath = cur.downloadedApkPath
            if (!cachedPath.isNullOrBlank()) {
                val f = File(cachedPath)
                if (f.exists() && f.length() > 0L && AppUpdateVersionComparator.verifyFileSha256(f, cur.sha256)) {
                    installDownloadedApk(launchContext, f)
                    return
                }
            }
        }

        val apkUrl = AppUpdateVersionComparator.resolveTargetDownloadUrl(
            apkUrl = cur.apkUrl,
            downloadPageUrl = cur.downloadPageUrl
        )
        if (!AppUpdateVersionComparator.isDirectApkUrl(apkUrl)) {
            openUpdateDownload(launchContext)
            return
        }

        val targetVer = cur.latestVersionName.orEmpty().ifBlank { "latest" }
        val expectedSha = cur.sha256
        val fileName = AppUpdateVersionComparator.sanitizeApkFileName(cur.fileName, targetVer)
        val dir = updatesCacheDir()
        val finalFile = File(dir, fileName)
        val partFile = File(dir, "$fileName.part")

        downloadJob?.cancel()
        downloadJob = downloadScope.launch {
            runCatching {
                dir.mkdirs()
                dir.listFiles()?.forEach { f ->
                    if (f.name != fileName && f.name != partFile.name) {
                        f.delete()
                    }
                }
                if (partFile.exists()) partFile.delete()

                _state.value = _state.value.copy(
                    downloadStatus = ApkDownloadStatus.DOWNLOADING,
                    downloadProgress = 0f,
                    downloadedBytes = 0L,
                    totalBytes = 0L,
                    downloadedApkPath = null,
                    downloadError = null
                )
                AppUpdateNotifier.showDownloadProgress(
                    context = context,
                    versionName = targetVer,
                    progressPercent = 0,
                    indeterminate = true,
                    contentText = "Connecting to download server..."
                )

                val req = Request.Builder()
                    .url(apkUrl)
                    .header("Accept", "application/vnd.android.package-archive, application/octet-stream, */*")
                    .header("User-Agent", "RexMusic/${BuildConfig.VERSION_NAME}")
                    .get()
                    .build()

                val call = okHttpClient.newCall(req)
                activeDownloadCall = call
                call.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        error("Download failed (HTTP ${resp.code}). You can retry or use Website Page.")
                    }
                    val body = resp.body
                    val total = body.contentLength().coerceAtLeast(0L)
                    var written = 0L
                    var lastEmitMs = 0L

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                output.write(buffer, 0, read)
                                written += read
                                val now = System.currentTimeMillis()
                                if (now - lastEmitMs >= 120L || (total > 0L && written >= total)) {
                                    lastEmitMs = now
                                    val frac = if (total > 0L) (written.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                                    _state.value = _state.value.copy(
                                        downloadStatus = ApkDownloadStatus.DOWNLOADING,
                                        downloadProgress = frac,
                                        downloadedBytes = written,
                                        totalBytes = total
                                    )
                                    val pct = (frac * 100f).toInt()
                                    val label = if (total > 0L) {
                                        "${AppUpdateVersionComparator.formatBytes(written)} / ${AppUpdateVersionComparator.formatBytes(total)}"
                                    } else {
                                        AppUpdateVersionComparator.formatBytes(written)
                                    }
                                    AppUpdateNotifier.showDownloadProgress(
                                        context = context,
                                        versionName = targetVer,
                                        progressPercent = pct,
                                        indeterminate = total <= 0L,
                                        contentText = label
                                    )
                                }
                            }
                            output.flush()
                        }
                    }

                    if (written <= 0L) {
                        error("Downloaded APK file was empty. Please retry.")
                    }
                }

                _state.value = _state.value.copy(
                    downloadStatus = ApkDownloadStatus.VERIFYING,
                    downloadProgress = 1f
                )
                AppUpdateNotifier.showDownloadProgress(
                    context = context,
                    versionName = targetVer,
                    progressPercent = 100,
                    indeterminate = true,
                    contentText = "Verifying APK integrity..."
                )

                if (!AppUpdateVersionComparator.verifyFileSha256(partFile, expectedSha)) {
                    partFile.delete()
                    error("APK integrity check (SHA-256) failed. Please retry the download.")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!partFile.renameTo(finalFile)) {
                    partFile.copyTo(finalFile, overwrite = true)
                    partFile.delete()
                }

                AppUpdateNotifier.clearDownloadNotification(context)
                _state.value = _state.value.copy(
                    downloadStatus = ApkDownloadStatus.READY_TO_INSTALL,
                    downloadProgress = 1f,
                    downloadedBytes = finalFile.length(),
                    totalBytes = finalFile.length(),
                    downloadedApkPath = finalFile.absolutePath,
                    downloadError = null
                )
                withContext(Dispatchers.Main) {
                    installDownloadedApk(launchContext, finalFile)
                }
            }.onFailure { err ->
                AppUpdateNotifier.clearDownloadNotification(context)
                if (err is CancellationException) {
                    runCatching { partFile.delete() }
                    _state.value = _state.value.copy(
                        downloadStatus = ApkDownloadStatus.IDLE,
                        downloadProgress = 0f,
                        downloadedBytes = 0L,
                        totalBytes = 0L,
                        downloadError = null
                    )
                } else {
                    runCatching { partFile.delete() }
                    _state.value = _state.value.copy(
                        downloadStatus = ApkDownloadStatus.ERROR,
                        downloadError = err.message ?: "APK download failed. Please retry."
                    )
                }
            }
            activeDownloadCall = null
        }
    }

    fun cancelInAppDownload() {
        activeDownloadCall?.cancel()
        activeDownloadCall = null
        downloadJob?.cancel()
        downloadJob = null
        AppUpdateNotifier.clearDownloadNotification(context)
        _state.value = _state.value.copy(
            downloadStatus = ApkDownloadStatus.IDLE,
            downloadProgress = 0f,
            downloadedBytes = 0L,
            totalBytes = 0L,
            downloadError = null
        )
    }

    fun installDownloadedApk(
        launchContext: Context = context,
        explicitFile: File? = null
    ): Boolean {
        val cur = _state.value
        val file = explicitFile ?: cur.downloadedApkPath?.let(::File)
        if (file == null || !file.exists() || file.length() <= 0L) {
            _state.value = cur.copy(
                downloadStatus = ApkDownloadStatus.ERROR,
                downloadError = "Downloaded APK is missing. Please download again."
            )
            return false
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            _state.value = cur.copy(
                downloadStatus = ApkDownloadStatus.INSTALL_PERMISSION_REQUIRED,
                downloadedApkPath = file.absolutePath,
                downloadError = "Allow \"Install unknown apps\" for RexMusic, then return and tap Install Now."
            )
            runCatching {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                launchContext.startActivity(permIntent)
            }
            return false
        }

        return runCatching {
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(contentUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            launchContext.startActivity(installIntent)
            _state.value = cur.copy(
                downloadStatus = ApkDownloadStatus.READY_TO_INSTALL,
                downloadedApkPath = file.absolutePath,
                downloadError = null
            )
            true
        }.getOrElse { err ->
            _state.value = cur.copy(
                downloadStatus = ApkDownloadStatus.ERROR,
                downloadError = err.message ?: "Unable to open Android package installer."
            )
            false
        }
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

    private fun updatesCacheDir(): File = File(context.cacheDir, "updates")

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
