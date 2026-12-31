package com.rexmusic.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.source.MusicSourceKind
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

enum class RexWidgetKind {
    SEARCH_PLAYER,
    COMPACT_BAR,
    QUICK_HUB,
    HERO_PLAYER
}

enum class RexWidgetStyle {
    MATERIAL_3,
    VINYL_STUDIO;

    companion object {
        fun defaultForAppTheme(appThemeStyle: RexAppThemeStyle): RexWidgetStyle =
            if (appThemeStyle == RexAppThemeStyle.VINYL_STUDIO) VINYL_STUDIO else MATERIAL_3

        fun fromRaw(raw: String?): RexWidgetStyle? {
            val normalized = raw?.trim()?.uppercase() ?: return null
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.name == normalized }
        }
    }
}

enum class RexWidgetDestination {
    PLAYER,
    HOME,
    LIBRARY,
    SEARCH,
    DOWNLOADS,
    LIKED_SONGS,
    LYRICS;

    companion object {
        fun fromRaw(raw: String?): RexWidgetDestination? {
            val normalized = raw?.trim()?.uppercase() ?: return null
            if (normalized.isEmpty()) return null
            return entries.firstOrNull { it.name == normalized }
        }
    }
}

data class RexWidgetState(
    val trackId: Long = 0L,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isLiked: Boolean = false,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val sourceKind: MusicSourceKind = MusicSourceKind.LOCAL,
    val originBadge: String = "",
    val appThemeStyle: RexAppThemeStyle = RexAppThemeStyle.VINYL_STUDIO,
    val themeColorMode: RexThemeColorMode = RexThemeColorMode.SYSTEM,
    val widgetStyle: RexWidgetStyle = RexWidgetStyle.MATERIAL_3,
    val amoledPureBlack: Boolean = true,
    val hasTrack: Boolean = false,
    val artworkUri: String? = null,
    val updatedAtMs: Long = 0L
) {
    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    companion object {
        val EMPTY = RexWidgetState()
    }
}

/**
 * Equality key used for widget transition deduplication.
 * Intentionally excludes continuously ticking [RexWidgetState.positionMs] while playing
 * and [RexWidgetState.updatedAtMs] so launchers are never spammed at 1 Hz.
 */
data class RexWidgetTransitionKey(
    val hasTrack: Boolean,
    val trackId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val isLiked: Boolean,
    val shuffleEnabled: Boolean,
    val repeatMode: RepeatMode,
    val sourceKind: MusicSourceKind,
    val originBadge: String,
    val appThemeStyle: RexAppThemeStyle,
    val themeColorMode: RexThemeColorMode,
    val widgetStyle: RexWidgetStyle,
    val amoledPureBlack: Boolean,
    val artworkUri: String?,
    val artworkHash: Int,
    val pausedPositionBucketMs: Long
)

fun RexWidgetState.toTransitionKey(artworkHash: Int = 0): RexWidgetTransitionKey =
    RexWidgetTransitionKey(
        hasTrack = hasTrack,
        trackId = trackId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        isPlaying = isPlaying,
        isBuffering = isBuffering,
        isLiked = isLiked,
        shuffleEnabled = shuffleEnabled,
        repeatMode = repeatMode,
        sourceKind = sourceKind,
        originBadge = originBadge,
        appThemeStyle = appThemeStyle,
        themeColorMode = themeColorMode,
        widgetStyle = widgetStyle,
        amoledPureBlack = amoledPureBlack,
        artworkUri = artworkUri,
        artworkHash = artworkHash,
        pausedPositionBucketMs = if (isPlaying) 0L else (positionMs.coerceAtLeast(0L) / 1000L) * 1000L
    )

internal fun resolveWidgetSourceKind(
    hasTrack: Boolean,
    activeNotificationSource: MusicSourceKind,
    onlineModeEnabled: Boolean,
    activeOnlineSource: String
): MusicSourceKind {
    if (hasTrack) return activeNotificationSource
    if (!onlineModeEnabled) return MusicSourceKind.LOCAL
    return if (activeOnlineSource.trim().equals(MusicSourceKind.SPOTIFY.id, ignoreCase = true)) {
        MusicSourceKind.SPOTIFY
    } else {
        MusicSourceKind.YOUTUBE_MUSIC
    }
}

internal fun resolveWidgetOriginBadge(track: Track?, sourceKind: MusicSourceKind): String {
    if (track != null) {
        val label = track.shortOriginBadgeLabel().trim()
        if (label.isNotEmpty()) return label
    }
    return when (sourceKind) {
        MusicSourceKind.SPOTIFY -> "Spotify"
        MusicSourceKind.YOUTUBE_MUSIC -> "YT Music"
        MusicSourceKind.LOCAL -> "Local"
    }
}

/**
 * Lightweight, secret-free SharedPreferences snapshot + bounded artwork thumbnail cache
 * so AppWidgetProvider.onUpdate and onAppWidgetOptionsChanged render instantly after cold restarts.
 */
object RexWidgetSnapshotStore {
    const val PREFS_NAME = "rex_widget_snapshot"

    private const val KEY_TRACK_ID = "track_id"
    private const val KEY_TITLE = "title"
    private const val KEY_ARTIST = "artist"
    private const val KEY_ALBUM = "album"
    private const val KEY_DURATION_MS = "duration_ms"
    private const val KEY_POSITION_MS = "position_ms"
    private const val KEY_IS_PLAYING = "is_playing"
    private const val KEY_IS_BUFFERING = "is_buffering"
    private const val KEY_IS_LIKED = "is_liked"
    private const val KEY_SHUFFLE_ENABLED = "shuffle_enabled"
    private const val KEY_REPEAT_MODE = "repeat_mode"
    private const val KEY_SOURCE_KIND = "source_kind"
    private const val KEY_ORIGIN_BADGE = "origin_badge"
    private const val KEY_APP_THEME_STYLE = "app_theme_style"
    private const val KEY_THEME_COLOR_MODE = "theme_color_mode"
    private const val KEY_WIDGET_STYLE = "widget_style"
    private const val KEY_AMOLED_PURE_BLACK = "amoled_pure_black"
    private const val KEY_HAS_TRACK = "has_track"
    private const val KEY_ARTWORK_URI = "artwork_uri"
    private const val KEY_UPDATED_AT_MS = "updated_at_ms"

    private const val ARTWORK_DIR_NAME = "widget_art"
    private const val MAX_ARTWORK_BYTES = 512 * 1024
    private const val MAX_ARTWORK_DIM_PX = 512
    private const val MAX_CACHED_ART_FILES = 6

    fun save(context: Context, state: RexWidgetState) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_TRACK_ID, state.trackId)
            .putString(KEY_TITLE, state.title)
            .putString(KEY_ARTIST, state.artist)
            .putString(KEY_ALBUM, state.album)
            .putLong(KEY_DURATION_MS, state.durationMs.coerceAtLeast(0L))
            .putLong(KEY_POSITION_MS, state.positionMs.coerceAtLeast(0L))
            .putBoolean(KEY_IS_PLAYING, state.isPlaying)
            .putBoolean(KEY_IS_BUFFERING, state.isBuffering)
            .putBoolean(KEY_IS_LIKED, state.isLiked)
            .putBoolean(KEY_SHUFFLE_ENABLED, state.shuffleEnabled)
            .putString(KEY_REPEAT_MODE, state.repeatMode.name)
            .putString(KEY_SOURCE_KIND, state.sourceKind.name)
            .putString(KEY_ORIGIN_BADGE, state.originBadge)
            .putString(KEY_APP_THEME_STYLE, state.appThemeStyle.name)
            .putString(KEY_THEME_COLOR_MODE, state.themeColorMode.name)
            .putString(KEY_WIDGET_STYLE, state.widgetStyle.name)
            .putBoolean(KEY_AMOLED_PURE_BLACK, state.amoledPureBlack)
            .putBoolean(KEY_HAS_TRACK, state.hasTrack)
            .putString(KEY_ARTWORK_URI, state.artworkUri)
            .putLong(KEY_UPDATED_AT_MS, state.updatedAtMs)
            .apply()
    }

    fun load(context: Context): RexWidgetState {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val repeatMode = prefs.getString(KEY_REPEAT_MODE, null)
            ?.let { raw -> RepeatMode.entries.firstOrNull { it.name == raw } }
            ?: RepeatMode.OFF
        val sourceKind = prefs.getString(KEY_SOURCE_KIND, null)
            ?.let { raw -> MusicSourceKind.entries.firstOrNull { it.name == raw } }
            ?: MusicSourceKind.LOCAL
        val themeStyle = prefs.getString(KEY_APP_THEME_STYLE, null)
            ?.let { raw -> RexAppThemeStyle.entries.firstOrNull { it.name == raw } }
            ?: RexAppThemeStyle.VINYL_STUDIO
        val colorMode = prefs.getString(KEY_THEME_COLOR_MODE, null)
            ?.let { raw -> RexThemeColorMode.entries.firstOrNull { it.name == raw } }
            ?: RexThemeColorMode.SYSTEM
        val widgetStyle = prefs.getString(KEY_WIDGET_STYLE, null)
            ?.let { raw -> RexWidgetStyle.fromRaw(raw) }
            ?: RexWidgetStyle.MATERIAL_3

        return RexWidgetState(
            trackId = prefs.getLong(KEY_TRACK_ID, 0L),
            title = prefs.getString(KEY_TITLE, "").orEmpty(),
            artist = prefs.getString(KEY_ARTIST, "").orEmpty(),
            album = prefs.getString(KEY_ALBUM, "").orEmpty(),
            durationMs = prefs.getLong(KEY_DURATION_MS, 0L).coerceAtLeast(0L),
            positionMs = prefs.getLong(KEY_POSITION_MS, 0L).coerceAtLeast(0L),
            isPlaying = prefs.getBoolean(KEY_IS_PLAYING, false),
            isBuffering = prefs.getBoolean(KEY_IS_BUFFERING, false),
            isLiked = prefs.getBoolean(KEY_IS_LIKED, false),
            shuffleEnabled = prefs.getBoolean(KEY_SHUFFLE_ENABLED, false),
            repeatMode = repeatMode,
            sourceKind = sourceKind,
            originBadge = prefs.getString(KEY_ORIGIN_BADGE, "").orEmpty(),
            appThemeStyle = themeStyle,
            themeColorMode = colorMode,
            widgetStyle = widgetStyle,
            amoledPureBlack = prefs.getBoolean(KEY_AMOLED_PURE_BLACK, true),
            hasTrack = prefs.getBoolean(KEY_HAS_TRACK, false),
            artworkUri = prefs.getString(KEY_ARTWORK_URI, null),
            updatedAtMs = prefs.getLong(KEY_UPDATED_AT_MS, 0L)
        )
    }

    fun saveArtworkCacheFile(context: Context, trackId: Long, bytes: ByteArray?): File? {
        if (trackId == 0L || bytes == null || bytes.isEmpty()) return null
        val boundedBytes = shrinkIfOversized(bytes) ?: return null
        val dir = File(context.applicationContext.cacheDir, ARTWORK_DIR_NAME)
        if (!dir.exists() && !dir.mkdirs()) return null
        val target = File(dir, artworkFileNameForTrack(trackId))
        val tmp = File(dir, "${target.name}.tmp")
        return runCatching {
            tmp.writeBytes(boundedBytes)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            pruneOldArtworkFiles(dir, keepFile = target)
            target
        }.onFailure {
            runCatching { tmp.delete() }
        }.getOrNull()
    }

    fun loadArtworkBytes(context: Context, trackId: Long): ByteArray? {
        if (trackId == 0L) return null
        val file = File(File(context.applicationContext.cacheDir, ARTWORK_DIR_NAME), artworkFileNameForTrack(trackId))
        if (!file.isFile) return null
        return runCatching {
            val len = file.length()
            if (len <= 0L || len > MAX_ARTWORK_BYTES.toLong()) null else file.readBytes()
        }.getOrNull()
    }

    internal fun artworkFileNameForTrack(trackId: Long): String {
        val safeId = when {
            trackId == Long.MIN_VALUE -> "nmin"
            trackId < 0L -> "n${-trackId}"
            else -> trackId.toString()
        }
        return "art_$safeId.bin"
    }

    private fun shrinkIfOversized(bytes: ByteArray): ByteArray? {
        if (bytes.size <= MAX_ARTWORK_BYTES) return bytes
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val srcW = bounds.outWidth
            val srcH = bounds.outHeight
            if (srcW <= 0 || srcH <= 0) return@runCatching null

            var sample = 1
            while (max(srcW, srcH) / sample > MAX_ARTWORK_DIM_PX * 2) {
                sample *= 2
            }
            val decoded = BitmapFactory.decodeByteArray(
                bytes,
                0,
                bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: return@runCatching null
            try {
                val scale = minOf(1f, MAX_ARTWORK_DIM_PX.toFloat() / max(decoded.width, decoded.height).toFloat())
                val scaled = if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * scale).roundToInt().coerceAtLeast(1),
                        (decoded.height * scale).roundToInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    decoded
                }
                try {
                    val out = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                    out.toByteArray().takeIf { it.isNotEmpty() && it.size <= MAX_ARTWORK_BYTES }
                } finally {
                    if (scaled !== decoded) scaled.recycle()
                }
            } finally {
                decoded.recycle()
            }
        }.getOrNull()
    }

    private fun pruneOldArtworkFiles(dir: File, keepFile: File) {
        runCatching {
            val files = dir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: return@runCatching
            if (files.size <= MAX_CACHED_ART_FILES) return@runCatching
            files.filter { it.absolutePath != keepFile.absolutePath }
                .sortedBy { it.lastModified() }
                .take((files.size - MAX_CACHED_ART_FILES).coerceAtLeast(0))
                .forEach { it.delete() }
        }
    }
}
