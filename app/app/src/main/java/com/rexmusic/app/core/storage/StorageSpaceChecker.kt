package com.rexmusic.app.core.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class StorageCheckResult(
    val hasEnoughSpace: Boolean,
    val availableMb: Long,
    val requiredMb: Long
)

/**
 * Silent pre-flight storage safeguard for batch playlist/album downloads using Android StatFs.
 * Estimates required disk space generously (including FLAC/MP3 headroom) without prompting
 * when plenty of space is available.
 */
@Singleton
class StorageSpaceChecker(
    private val availableBytesProvider: () -> Long
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        availableBytesProvider = { queryAvailableBytes(context.filesDir) }
    )

    fun checkForDownload(
        trackCount: Int,
        format: String,
        isLowQuality: Boolean = false
    ): StorageCheckResult {
        val count = trackCount.coerceAtLeast(1)
        val perTrackMb = when {
            isLowQuality -> LOW_QUALITY_ESTIMATE_MB
            format.equals("flac", ignoreCase = true) -> FLAC_ESTIMATE_MB
            else -> HIGH_MP3_ESTIMATE_MB
        }
        val requiredMb = (count.toLong() * perTrackMb) + SAFETY_BUFFER_MB
        val availableMb = (availableBytesProvider() / BYTES_PER_MB).coerceAtLeast(0L)
        return StorageCheckResult(
            hasEnoughSpace = availableMb >= requiredMb,
            availableMb = availableMb,
            requiredMb = requiredMb
        )
    }

    companion object {
        private const val BYTES_PER_MB = 1024L * 1024L
        private const val LOW_QUALITY_ESTIMATE_MB = 5L
        private const val HIGH_MP3_ESTIMATE_MB = 10L
        private const val FLAC_ESTIMATE_MB = 28L
        private const val SAFETY_BUFFER_MB = 40L

        private fun queryAvailableBytes(appDir: File): Long {
            val target = runCatching {
                Environment.getExternalStorageDirectory()?.takeIf { it.exists() }
            }.getOrNull() ?: appDir
            return runCatching {
                val stat = StatFs(target.absolutePath)
                stat.availableBytes
            }.getOrDefault(Long.MAX_VALUE)
        }
    }
}
