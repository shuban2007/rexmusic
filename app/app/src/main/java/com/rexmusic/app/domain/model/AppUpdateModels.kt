package com.rexmusic.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class RemoteAppVersionManifest(
    val versionCode: Int = 0,
    val versionName: String = "",
    val publishedAt: String = "",
    val downloadPageUrl: String = AppUpdateVersionComparator.WEBSITE_DOWNLOAD_PAGE_URL,
    val apkUrl: String = "",
    val fileName: String = "",
    val fileSizeLabel: String = "",
    val minAndroid: String = "",
    val targetSdk: Int = 35,
    val sha256: String = "",
    val releaseNotes: List<String> = emptyList(),
    val beta: RemoteAppVersionManifest? = null
)

enum class ApkDownloadStatus {
    IDLE,
    DOWNLOADING,
    VERIFYING,
    READY_TO_INSTALL,
    INSTALL_PERMISSION_REQUIRED,
    ERROR
}

data class AppUpdateState(
    val currentVersionCode: Int = 0,
    val currentVersionName: String = "",
    val isChecking: Boolean = false,
    val hasCheckedOnce: Boolean = false,
    val hasUpdate: Boolean = false,
    val latestVersionCode: Int? = null,
    val latestVersionName: String? = null,
    val publishedAt: String? = null,
    val fileName: String? = null,
    val fileSizeLabel: String? = null,
    val downloadPageUrl: String = AppUpdateVersionComparator.WEBSITE_DOWNLOAD_PAGE_URL,
    val apkUrl: String = "",
    val sha256: String = "",
    val releaseNotes: List<String> = emptyList(),
    val lastCheckedAtMs: Long = 0L,
    val lastError: String? = null,
    val showPopupPrompt: Boolean = false,
    val downloadStatus: ApkDownloadStatus = ApkDownloadStatus.IDLE,
    val downloadProgress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val downloadError: String? = null
)

object AppUpdateVersionComparator {
    const val WEBSITE_BASE_URL = "https://rexmusic.antideploy.app"
    const val WEBSITE_VERSION_URL = "$WEBSITE_BASE_URL/version.json"
    const val WEBSITE_STABLE_VERSION_URL = "$WEBSITE_BASE_URL/version-stable.json"
    const val WEBSITE_BETA_VERSION_URL = "$WEBSITE_BASE_URL/version-beta.json"
    const val WEBSITE_DOWNLOAD_PAGE_URL = "$WEBSITE_BASE_URL/download"

    fun feedUrlsForChannel(baseFeedUrl: String, localName: String): List<String> {
        val isBeta = isPrerelease(localName)
        val channel = if (isBeta) "beta" else "stable"
        val cleanVer = localName.trim().ifBlank { "unknown" }
        val encodedVer = java.net.URLEncoder.encode(cleanVer, "UTF-8")
        fun appendParams(url: String): String {
            val sep = if ('?' in url) '&' else '?'
            return "${url}${sep}channel=$channel&v=$encodedVer"
        }
        return if (baseFeedUrl == WEBSITE_VERSION_URL) {
            val primary = if (isBeta) WEBSITE_BETA_VERSION_URL else WEBSITE_STABLE_VERSION_URL
            listOf(appendParams(primary), appendParams(WEBSITE_VERSION_URL))
        } else {
            listOf(appendParams(baseFeedUrl))
        }
    }

    private val numberRegex = Regex("""\d+""")
    private val PRERELEASE_REGEX = Regex("""-(alpha|beta|rc)\.?(\d*)""", RegexOption.IGNORE_CASE)

    private data class ParsedVersion(
        val coreParts: List<Int>,
        val channelRank: Int,
        val prereleaseNum: Int
    )

    fun parseSemver(versionName: String): List<Int> {
        val cleaned = versionName.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').mapNotNull { segment ->
            numberRegex.find(segment)?.value?.toIntOrNull()
        }
    }

    private fun parseVersionDetailed(versionName: String): ParsedVersion {
        val cleaned = versionName.trim().removePrefix("v").removePrefix("V")
        val coreParts = parseSemver(cleaned)
        val suffix = cleaned.substringAfter('-', "")
        if (suffix.isBlank()) {
            return ParsedVersion(coreParts = coreParts, channelRank = 3, prereleaseNum = 0)
        }
        val match = PRERELEASE_REGEX.find("-$suffix")
        val kind = match?.groupValues?.getOrNull(1)?.lowercase()
        val num = match?.groupValues?.getOrNull(2)?.toIntOrNull() ?: 0
        val rank = when (kind) {
            "rc" -> 2
            "beta" -> 1
            "alpha" -> 0
            else -> 1
        }
        return ParsedVersion(coreParts = coreParts, channelRank = rank, prereleaseNum = num)
    }

    fun compareSemver(aName: String, bName: String): Int {
        val a = parseVersionDetailed(aName)
        val b = parseVersionDetailed(bName)
        if (a.coreParts.isEmpty() || b.coreParts.isEmpty()) return 0
        val maxLen = maxOf(a.coreParts.size, b.coreParts.size)
        for (i in 0 until maxLen) {
            val av = a.coreParts.getOrElse(i) { 0 }
            val bv = b.coreParts.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        if (a.channelRank != b.channelRank) return a.channelRank.compareTo(b.channelRank)
        if (a.prereleaseNum != b.prereleaseNum) return a.prereleaseNum.compareTo(b.prereleaseNum)
        return 0
    }

    fun isPrerelease(versionName: String): Boolean {
        val cleaned = versionName.trim().removePrefix("v").removePrefix("V")
        return '-' in cleaned
    }

    /**
     * Resolves the effective update manifest for the running APK's release channel:
     * - Stable builds track stable releases only (ignoring any `beta` block).
     * - Beta / prerelease builds track `rootManifest.beta` when available and newer than `rootManifest`.
     */
    fun resolveTargetManifest(
        rootManifest: RemoteAppVersionManifest,
        localCode: Int,
        localName: String
    ): RemoteAppVersionManifest {
        if (!isPrerelease(localName)) return rootManifest.copy(beta = null)
        val betaManifest = rootManifest.beta ?: return rootManifest
        return if (
            isNewerRelease(
                remoteCode = betaManifest.versionCode,
                remoteName = betaManifest.versionName,
                localCode = rootManifest.versionCode,
                localName = rootManifest.versionName
            )
        ) {
            betaManifest
        } else {
            rootManifest
        }
    }

    /**
     * Channel-strict gate: Stable APKs only accept Stable updates and must decline Beta / prerelease updates.
     */
    fun isChannelCompatibleUpdate(
        remoteManifest: RemoteAppVersionManifest,
        localCode: Int,
        localName: String
    ): Boolean {
        val clientIsBeta = isPrerelease(localName)
        val remoteIsBeta = isPrerelease(remoteManifest.versionName)
        if (!clientIsBeta && remoteIsBeta) return false
        return isNewerRelease(
            remoteCode = remoteManifest.versionCode,
            remoteName = remoteManifest.versionName,
            localCode = localCode,
            localName = localName
        )
    }

    fun isNewerRelease(
        remoteCode: Int,
        remoteName: String,
        localCode: Int,
        localName: String
    ): Boolean {
        val cleanRemoteName = remoteName.trim()
        val hasValidRemoteSemver = parseSemver(cleanRemoteName).isNotEmpty()
        val hasValidLocalSemver = parseSemver(localName).isNotEmpty()

        if (hasValidRemoteSemver && hasValidLocalSemver) {
            val semverDiff = compareSemver(cleanRemoteName, localName)
            if (semverDiff > 0) return true
            if (semverDiff < 0) return false
        }

        if (remoteCode > 0 && localCode > 0) {
            return remoteCode > localCode
        }
        return false
    }

    fun resolveTargetDownloadUrl(
        apkUrl: String?,
        downloadPageUrl: String?,
        baseUrl: String = WEBSITE_BASE_URL
    ): String {
        val cleanBase = baseUrl.trim().trimEnd('/').ifBlank { WEBSITE_BASE_URL }
        val rawApk = apkUrl?.trim().orEmpty()
        if (rawApk.isNotBlank()) {
            return when {
                rawApk.startsWith("https://", ignoreCase = true) ||
                    rawApk.startsWith("http://", ignoreCase = true) -> rawApk
                rawApk.startsWith("./") -> "$cleanBase/${rawApk.removePrefix("./")}"
                rawApk.startsWith("/") -> "$cleanBase$rawApk"
                else -> "$cleanBase/$rawApk"
            }
        }
        val rawPage = downloadPageUrl?.trim().orEmpty()
        return if (rawPage.startsWith("https://", ignoreCase = true) ||
            rawPage.startsWith("http://", ignoreCase = true)
        ) {
            rawPage
        } else {
            WEBSITE_DOWNLOAD_PAGE_URL
        }
    }

    fun parseFallbackHtmlMetadata(html: String): RemoteAppVersionManifest? {
        fun extractMeta(metaName: String): String? {
            val p1 = Regex(
                """<meta[^>]*name=["']$metaName["'][^>]*content=["']([^"']*)["']""",
                RegexOption.IGNORE_CASE
            )
            val p2 = Regex(
                """<meta[^>]*content=["']([^"']*)["'][^>]*name=["']$metaName["']""",
                RegexOption.IGNORE_CASE
            )
            return (p1.find(html) ?: p2.find(html))?.groupValues?.getOrNull(1)?.trim()
        }

        val verName = extractMeta("rexmusic-version").orEmpty()
        val verCode = extractMeta("rexmusic-version-code")?.toIntOrNull() ?: 0
        val apkUrl = extractMeta("rexmusic-apk-url").orEmpty()
        if (verName.isBlank() && verCode <= 0) return null
        return RemoteAppVersionManifest(
            versionCode = verCode,
            versionName = verName,
            downloadPageUrl = WEBSITE_DOWNLOAD_PAGE_URL,
            apkUrl = apkUrl
        )
    }

    fun sanitizeApkFileName(rawName: String?, versionName: String?): String {
        val candidate = rawName?.trim().orEmpty()
            .ifBlank { "RexMusic-${versionName?.trim().orEmpty().ifBlank { "latest" }}.apk" }
        val safe = candidate.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        return if (safe.endsWith(".apk", ignoreCase = true)) safe else "$safe.apk"
    }

    fun computeFileSha256Hex(file: java.io.File): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyFileSha256(file: java.io.File, expectedHex: String?): Boolean {
        val expected = expectedHex?.trim()?.lowercase().orEmpty()
        if (expected.isBlank()) return true
        if (!file.exists() || !file.isFile) return false
        val actual = runCatching { computeFileSha256Hex(file) }.getOrNull() ?: return false
        return actual.equals(expected, ignoreCase = true)
    }

    fun isDirectApkUrl(url: String?): Boolean {
        val clean = url?.trim().orEmpty()
        if (!clean.startsWith("https://", ignoreCase = true) && !clean.startsWith("http://", ignoreCase = true)) {
            return false
        }
        val path = clean.substringBefore('?').substringBefore('#')
        return path.endsWith(".apk", ignoreCase = true)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes.toDouble() / (1024.0 * 1024.0)
        return if (mb >= 10.0) String.format(java.util.Locale.US, "%.1f MB", mb)
        else String.format(java.util.Locale.US, "%.2f MB", mb)
    }
}
