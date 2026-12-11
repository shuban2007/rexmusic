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
    val releaseNotes: List<String> = emptyList()
)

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
    val releaseNotes: List<String> = emptyList(),
    val lastCheckedAtMs: Long = 0L,
    val lastError: String? = null,
    val showPopupPrompt: Boolean = false
)

object AppUpdateVersionComparator {
    const val WEBSITE_BASE_URL = "https://rexmusic.antideploy.app"
    const val WEBSITE_VERSION_URL = "$WEBSITE_BASE_URL/version.json"
    const val WEBSITE_DOWNLOAD_PAGE_URL = "$WEBSITE_BASE_URL/download.html"

    private val numberRegex = Regex("""\d+""")

    fun parseSemver(raw: String): List<Int> {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .substringBefore('-')
            .substringBefore('+')
        if (cleaned.isBlank()) return emptyList()
        return cleaned.split('.').mapNotNull { segment ->
            numberRegex.find(segment)?.value?.toIntOrNull()
        }
    }

    fun compareSemver(a: String, b: String): Int {
        val pa = parseSemver(a)
        val pb = parseSemver(b)
        if (pa.isEmpty() || pb.isEmpty()) return 0
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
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
}
