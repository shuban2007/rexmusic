package com.rexmusic.app.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.source.MusicSourceKind

data class RexQuickHubShortcut(
    val labelRes: Int,
    val iconRes: Int,
    val destination: RexWidgetDestination
)

/**
 * Builds responsive RemoteViews for all 5 RexMusic home screen widget kinds.
 *
 * - API 31+: Uses `RemoteViews(Map<SizeF, RemoteViews>)` across compact/medium/wide breakpoints
 *   for seamless resizing on phones, foldables, and tablets (e.g. Xiaomi Pad).
 * - API 26–30: Selects the matching bucket from `AppWidgetManager` options (`onAppWidgetOptionsChanged`).
 * - Notification parity: YouTube Music shows Thumb-Up + Mode Cycle; Local & Spotify show Heart + Shuffle + Repeat.
 */
object RexWidgetRemoteViewsBuilder {

    private const val PROGRESS_MAX = 1000

    private const val RC_OPEN_PLAYER = 1
    private const val RC_PLAY_PAUSE = 2
    private const val RC_NEXT = 3
    private const val RC_PREV = 4
    private const val RC_TOGGLE_LIKE = 5
    private const val RC_TOGGLE_SHUFFLE = 6
    private const val RC_CYCLE_REPEAT = 7
    private const val RC_CYCLE_MODE = 8
    private const val RC_OPEN_LYRICS = 9
    private const val RC_OPEN_SEARCH = 10
    private const val RC_HUB_TILE_BASE = 20

    fun buildResponsiveRemoteViews(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        options: Bundle?
    ): RemoteViews {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val map = linkedMapOf<SizeF, RemoteViews>()
            for ((size, bucket) in sizeBreakpointsFor(kind)) {
                map[size] = buildForBucket(context, kind, state, artworkBytes, bucket)
            }
            RemoteViews(map)
        } else {
            val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            val bucket = selectBucket(kind, minW, minH)
            buildForBucket(context, kind, state, artworkBytes, bucket)
        }
    }

    fun selectBucket(kind: RexWidgetKind, minWidthDp: Int, minHeightDp: Int): RexWidgetSizeBucket {
        if (minWidthDp <= 0 && minHeightDp <= 0) return RexWidgetSizeBucket.MEDIUM
        return when (kind) {
            RexWidgetKind.COMPACT_BAR -> when {
                minWidthDp >= 340 -> RexWidgetSizeBucket.WIDE
                minWidthDp in 1..229 -> RexWidgetSizeBucket.COMPACT
                else -> RexWidgetSizeBucket.MEDIUM
            }
            RexWidgetKind.LIQUID_GLASS -> when {
                minWidthDp >= 350 -> RexWidgetSizeBucket.WIDE
                minWidthDp in 1..239 -> RexWidgetSizeBucket.COMPACT
                else -> RexWidgetSizeBucket.MEDIUM
            }
            RexWidgetKind.VINYL_TURNTABLE,
            RexWidgetKind.MATERIAL_3,
            RexWidgetKind.QUICK_HUB -> when {
                minWidthDp >= 350 -> RexWidgetSizeBucket.WIDE
                minWidthDp in 1..209 -> RexWidgetSizeBucket.COMPACT
                else -> RexWidgetSizeBucket.MEDIUM
            }
        }
    }

    fun quickHubShortcutsFor(sourceKind: MusicSourceKind): List<RexQuickHubShortcut> =
        when (sourceKind) {
            MusicSourceKind.LOCAL -> listOf(
                RexQuickHubShortcut(R.string.widget_shortcut_search, R.drawable.widget_ic_search, RexWidgetDestination.SEARCH),
                RexQuickHubShortcut(R.string.widget_shortcut_liked, R.drawable.ic_notif_like_on, RexWidgetDestination.LIKED_SONGS),
                RexQuickHubShortcut(R.string.widget_shortcut_downloads, R.drawable.widget_ic_download, RexWidgetDestination.DOWNLOADS),
                RexQuickHubShortcut(R.string.widget_shortcut_library, R.drawable.widget_ic_library, RexWidgetDestination.LIBRARY)
            )
            MusicSourceKind.YOUTUBE_MUSIC -> listOf(
                RexQuickHubShortcut(R.string.widget_shortcut_yt_search, R.drawable.widget_ic_search, RexWidgetDestination.SEARCH),
                RexQuickHubShortcut(R.string.widget_shortcut_yt_liked, R.drawable.ic_notif_thumb_up_on, RexWidgetDestination.LIKED_SONGS),
                RexQuickHubShortcut(R.string.widget_shortcut_downloads, R.drawable.widget_ic_download, RexWidgetDestination.DOWNLOADS),
                RexQuickHubShortcut(R.string.widget_shortcut_home, R.drawable.widget_ic_home, RexWidgetDestination.HOME)
            )
            MusicSourceKind.SPOTIFY -> listOf(
                RexQuickHubShortcut(R.string.widget_shortcut_search, R.drawable.widget_ic_search, RexWidgetDestination.SEARCH),
                RexQuickHubShortcut(R.string.widget_shortcut_liked, R.drawable.ic_notif_like_on, RexWidgetDestination.LIKED_SONGS),
                RexQuickHubShortcut(R.string.widget_shortcut_library, R.drawable.widget_ic_library, RexWidgetDestination.LIBRARY),
                RexQuickHubShortcut(R.string.widget_shortcut_home, R.drawable.widget_ic_home, RexWidgetDestination.HOME)
            )
        }

    internal fun buildForBucket(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        bucket: RexWidgetSizeBucket
    ): RemoteViews {
        val isLight = RexWidgetArtworkRenderer.resolveIsLight(context, state.themeColorMode)
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, kind, state, isLight)
        val layoutRes = layoutResFor(kind, bucket)
        val rv = RemoteViews(context.packageName, layoutRes)
        val rcBase = kind.ordinal * 100

        // Full-card tap opens Now Playing
        rv.setOnClickPendingIntent(
            R.id.widget_root,
            RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.PLAYER, rcBase + RC_OPEN_PLAYER)
        )

        // Surface & border rendering
        bindSurface(context, rv, kind, state, artworkBytes, palette, bucket)

        // Metadata (graceful idle fallback when no track loaded)
        val displayTitle = if (state.hasTrack && state.title.isNotBlank()) {
            state.title
        } else {
            context.getString(R.string.widget_idle_title)
        }
        val displaySubtitle = if (state.hasTrack && state.artist.isNotBlank()) {
            state.artist
        } else {
            context.getString(R.string.widget_idle_subtitle)
        }
        rv.setTextViewText(R.id.widget_title, displayTitle)
        rv.setTextColor(R.id.widget_title, palette.textPrimary)

        if (hasView(kind, bucket, ViewId.SUBTITLE)) {
            rv.setTextViewText(R.id.widget_subtitle, displaySubtitle)
            rv.setTextColor(R.id.widget_subtitle, palette.textSecondary)
        }
        if (hasView(kind, bucket, ViewId.ALBUM)) {
            val albumText = if (state.hasTrack) state.album.trim() else ""
            rv.setTextViewText(R.id.widget_album, albumText)
            rv.setTextColor(R.id.widget_album, palette.textSecondary)
            rv.setViewVisibility(R.id.widget_album, if (albumText.isNotEmpty()) View.VISIBLE else View.GONE)
        }

        // Mode badge pill & dot
        if (hasView(kind, bucket, ViewId.MODE_DOT)) {
            setTintedMask(rv, R.id.widget_mode_dot, R.drawable.widget_circle_mask, palette.modeAccent)
        }
        if (hasView(kind, bucket, ViewId.MODE_PILL)) {
            setTintedMask(rv, R.id.widget_mode_pill_bg, R.drawable.widget_pill_mask, palette.modePillBg)
            rv.setTextViewText(R.id.widget_mode_text, modeBadgeLabel(context, state))
            rv.setTextColor(R.id.widget_mode_text, palette.modePillText)
        }

        // Artwork or Vinyl turntable scene
        if (kind == RexWidgetKind.VINYL_TURNTABLE) {
            val vinyl = RexWidgetArtworkRenderer.renderVinylTurntableScene(context, state, artworkBytes, palette, bucket)
            rv.setImageViewBitmap(R.id.widget_vinyl_platter, vinyl)
        } else {
            val art = RexWidgetArtworkRenderer.renderRoundedArtwork(context, kind, state, artworkBytes, palette, bucket)
            rv.setImageViewBitmap(R.id.widget_artwork, art)
        }

        // Mode-colored static progress snapshot (zero 1 Hz timers)
        if (hasView(kind, bucket, ViewId.PROGRESS)) {
            val progressVal = (state.progressFraction * PROGRESS_MAX).toInt().coerceIn(0, PROGRESS_MAX)
            val activeId = when (state.sourceKind) {
                MusicSourceKind.LOCAL -> R.id.widget_progress_local
                MusicSourceKind.YOUTUBE_MUSIC -> R.id.widget_progress_yt
                MusicSourceKind.SPOTIFY -> R.id.widget_progress_spotify
            }
            for (id in intArrayOf(R.id.widget_progress_local, R.id.widget_progress_yt, R.id.widget_progress_spotify)) {
                rv.setViewVisibility(id, if (id == activeId) View.VISIBLE else View.GONE)
                if (id == activeId) {
                    rv.setProgressBar(id, PROGRESS_MAX, progressVal, false)
                }
            }
        }

        // Play/Pause (present in every single layout)
        val playIcon = if (state.isPlaying) R.drawable.widget_ic_pause else R.drawable.widget_ic_play
        val playMask = when (kind) {
            RexWidgetKind.MATERIAL_3, RexWidgetKind.LIQUID_GLASS -> R.drawable.widget_pill_mask
            else -> R.drawable.widget_circle_mask
        }
        setTintedMask(rv, R.id.widget_btn_play_bg, playMask, palette.playButtonBg)
        rv.setImageViewResource(R.id.widget_btn_play, playIcon)
        applyTint(rv, R.id.widget_btn_play, palette.playButtonIcon)
        rv.setContentDescription(R.id.widget_btn_play, context.getString(R.string.widget_cd_play_pause))
        rv.setOnClickPendingIntent(
            R.id.widget_btn_play,
            RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_PLAY_PAUSE, rcBase + RC_PLAY_PAUSE)
        )

        // Prev / Next
        if (hasView(kind, bucket, ViewId.PREV)) {
            applyTint(rv, R.id.widget_btn_prev, palette.textPrimary)
            rv.setOnClickPendingIntent(
                R.id.widget_btn_prev,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_PREV, rcBase + RC_PREV)
            )
        }
        if (hasView(kind, bucket, ViewId.NEXT)) {
            applyTint(rv, R.id.widget_btn_next, palette.textPrimary)
            rv.setOnClickPendingIntent(
                R.id.widget_btn_next,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_NEXT, rcBase + RC_NEXT)
            )
        }

        // Notification icon parity: YT Music = Thumb-Up + Mode Cycle; Local & Spotify = Heart + Shuffle + Repeat
        val isYt = state.sourceKind == MusicSourceKind.YOUTUBE_MUSIC
        if (hasView(kind, bucket, ViewId.LIKE)) {
            val iconRes = when {
                isYt && state.isLiked -> R.drawable.ic_notif_thumb_up_on
                isYt -> R.drawable.ic_notif_thumb_up_off
                state.isLiked -> R.drawable.ic_notif_like_on
                else -> R.drawable.ic_notif_like_off
            }
            rv.setImageViewResource(R.id.widget_btn_like, iconRes)
            applyTint(rv, R.id.widget_btn_like, if (state.isLiked) palette.iconActive else palette.iconInactive)
            rv.setContentDescription(
                R.id.widget_btn_like,
                context.getString(if (isYt) R.string.widget_cd_thumb_up else R.string.widget_cd_like)
            )
            rv.setOnClickPendingIntent(
                R.id.widget_btn_like,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_TOGGLE_LIKE, rcBase + RC_TOGGLE_LIKE)
            )
        }

        if (hasView(kind, bucket, ViewId.SHUFFLE_REPEAT)) {
            if (isYt) {
                rv.setViewVisibility(R.id.widget_btn_shuffle, View.GONE)
                rv.setViewVisibility(R.id.widget_btn_repeat, View.GONE)
                rv.setViewVisibility(R.id.widget_btn_mode_cycle, View.VISIBLE)
                applyTint(rv, R.id.widget_btn_mode_cycle, palette.iconActive)
                rv.setOnClickPendingIntent(
                    R.id.widget_btn_mode_cycle,
                    RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_CYCLE_MODE, rcBase + RC_CYCLE_MODE)
                )
            } else {
                rv.setViewVisibility(R.id.widget_btn_shuffle, View.VISIBLE)
                rv.setViewVisibility(R.id.widget_btn_repeat, View.VISIBLE)
                rv.setViewVisibility(R.id.widget_btn_mode_cycle, View.GONE)

                rv.setImageViewResource(
                    R.id.widget_btn_shuffle,
                    if (state.shuffleEnabled) R.drawable.ic_notif_shuffle_on else R.drawable.ic_notif_shuffle_off
                )
                applyTint(
                    rv,
                    R.id.widget_btn_shuffle,
                    if (state.shuffleEnabled) palette.iconActive else palette.iconInactive
                )
                rv.setOnClickPendingIntent(
                    R.id.widget_btn_shuffle,
                    RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_TOGGLE_SHUFFLE, rcBase + RC_TOGGLE_SHUFFLE)
                )

                val repeatIcon = when (state.repeatMode) {
                    RepeatMode.ONE -> R.drawable.ic_notif_repeat_one
                    RepeatMode.ALL -> R.drawable.ic_notif_repeat_all
                    RepeatMode.OFF -> R.drawable.ic_notif_repeat_off
                }
                rv.setImageViewResource(R.id.widget_btn_repeat, repeatIcon)
                applyTint(
                    rv,
                    R.id.widget_btn_repeat,
                    if (state.repeatMode != RepeatMode.OFF) palette.iconActive else palette.iconInactive
                )
                rv.setOnClickPendingIntent(
                    R.id.widget_btn_repeat,
                    RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_CYCLE_REPEAT, rcBase + RC_CYCLE_REPEAT)
                )
            }
        } else if (hasView(kind, bucket, ViewId.MODE_CYCLE_ONLY)) {
            if (isYt) {
                rv.setViewVisibility(R.id.widget_btn_mode_cycle, View.VISIBLE)
                applyTint(rv, R.id.widget_btn_mode_cycle, palette.iconActive)
                rv.setOnClickPendingIntent(
                    R.id.widget_btn_mode_cycle,
                    RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_CYCLE_MODE, rcBase + RC_CYCLE_MODE)
                )
            } else {
                rv.setViewVisibility(R.id.widget_btn_mode_cycle, View.GONE)
            }
        }

        // Wide/tablet shortcuts (Lyrics / Search)
        if (hasView(kind, bucket, ViewId.LYRICS)) {
            applyTint(rv, R.id.widget_btn_lyrics, palette.textSecondary)
            rv.setOnClickPendingIntent(
                R.id.widget_btn_lyrics,
                RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.LYRICS, rcBase + RC_OPEN_LYRICS)
            )
        }
        if (hasView(kind, bucket, ViewId.SEARCH)) {
            applyTint(rv, R.id.widget_btn_search, palette.textSecondary)
            rv.setOnClickPendingIntent(
                R.id.widget_btn_search,
                RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.SEARCH, rcBase + RC_OPEN_SEARCH)
            )
        }

        // Quick Hub mode-smart 4 shortcuts
        if (kind == RexWidgetKind.QUICK_HUB) {
            val shortcuts = quickHubShortcutsFor(state.sourceKind)
            val tileIds = arrayOf(
                TileIds(R.id.widget_hub_tile_1, R.id.widget_hub_tile_1_bg, R.id.widget_hub_tile_1_icon, R.id.widget_hub_tile_1_label),
                TileIds(R.id.widget_hub_tile_2, R.id.widget_hub_tile_2_bg, R.id.widget_hub_tile_2_icon, R.id.widget_hub_tile_2_label),
                TileIds(R.id.widget_hub_tile_3, R.id.widget_hub_tile_3_bg, R.id.widget_hub_tile_3_icon, R.id.widget_hub_tile_3_label),
                TileIds(R.id.widget_hub_tile_4, R.id.widget_hub_tile_4_bg, R.id.widget_hub_tile_4_icon, R.id.widget_hub_tile_4_label)
            )
            shortcuts.forEachIndexed { idx, shortcut ->
                val ids = tileIds[idx]
                setTintedMask(rv, ids.bg, R.drawable.widget_art_frame_mask, palette.tileBg)
                rv.setImageViewResource(ids.icon, shortcut.iconRes)
                val iconTint = if (shortcut.destination == RexWidgetDestination.LIKED_SONGS) {
                    palette.iconActive
                } else {
                    palette.textPrimary
                }
                applyTint(rv, ids.icon, iconTint)
                val label = context.getString(shortcut.labelRes)
                rv.setContentDescription(ids.container, label)
                if (bucket != RexWidgetSizeBucket.COMPACT) {
                    rv.setTextViewText(ids.label, label)
                    rv.setTextColor(ids.label, palette.textPrimary)
                }
                rv.setOnClickPendingIntent(
                    ids.container,
                    RexWidgetIntents.openDestinationIntent(context, shortcut.destination, rcBase + RC_HUB_TILE_BASE + idx)
                )
            }
        }

        return rv
    }

    private fun bindSurface(
        context: Context,
        rv: RemoteViews,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket
    ) {
        val isCompactBar = kind == RexWidgetKind.COMPACT_BAR
        if (palette.effectiveTheme == RexAppThemeStyle.LIQUID_GLASS) {
            val glass = RexWidgetArtworkRenderer.renderLiquidGlassBackdrop(
                context = context,
                kind = kind,
                state = state,
                artworkBytes = artworkBytes,
                palette = palette,
                bucket = bucket
            )
            rv.setImageViewBitmap(R.id.widget_bg_image, glass)
            rv.setInt(R.id.widget_bg_image, "setImageAlpha", 255)
            // Clear any leftover border layer on themes whose layouts include widget_border_image
            if (kind == RexWidgetKind.COMPACT_BAR || kind == RexWidgetKind.QUICK_HUB) {
                rv.setViewVisibility(R.id.widget_border_image, View.GONE)
            }
        } else {
            val bgMask = if (isCompactBar) R.drawable.widget_compact_bg_mask else R.drawable.widget_card_bg_mask
            val borderMask = if (isCompactBar) R.drawable.widget_compact_border_mask else R.drawable.widget_card_border_mask
            setTintedMask(rv, R.id.widget_bg_image, bgMask, palette.cardBackground)
            rv.setViewVisibility(R.id.widget_border_image, View.VISIBLE)
            setTintedMask(rv, R.id.widget_border_image, borderMask, palette.borderColor)
        }
    }

    internal fun modeBadgeLabel(context: Context, state: RexWidgetState): String {
        val custom = state.originBadge.trim()
        return when (state.sourceKind) {
            MusicSourceKind.LOCAL -> context.getString(R.string.widget_mode_local)
            MusicSourceKind.YOUTUBE_MUSIC -> context.getString(R.string.widget_mode_yt)
            MusicSourceKind.SPOTIFY -> if (custom.equals("Spotify", ignoreCase = true) || custom.isBlank()) {
                context.getString(R.string.widget_mode_spotify)
            } else {
                custom
            }
        }
    }

    private fun layoutResFor(kind: RexWidgetKind, bucket: RexWidgetSizeBucket): Int = when (kind) {
        RexWidgetKind.COMPACT_BAR -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_compact_bar_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_compact_bar_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_compact_bar_wide
        }
        RexWidgetKind.VINYL_TURNTABLE -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_vinyl_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_vinyl_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_vinyl_wide
        }
        RexWidgetKind.LIQUID_GLASS -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_glass_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_glass_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_glass_wide
        }
        RexWidgetKind.MATERIAL_3 -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_m3_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_m3_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_m3_wide
        }
        RexWidgetKind.QUICK_HUB -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_quick_hub_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_quick_hub_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_quick_hub_wide
        }
    }

    private fun sizeBreakpointsFor(kind: RexWidgetKind): List<Pair<SizeF, RexWidgetSizeBucket>> =
        when (kind) {
            RexWidgetKind.COMPACT_BAR -> listOf(
                SizeF(180f, 48f) to RexWidgetSizeBucket.COMPACT,
                SizeF(250f, 48f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(350f, 52f) to RexWidgetSizeBucket.WIDE
            )
            RexWidgetKind.LIQUID_GLASS -> listOf(
                SizeF(180f, 110f) to RexWidgetSizeBucket.COMPACT,
                SizeF(250f, 110f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(360f, 130f) to RexWidgetSizeBucket.WIDE
            )
            RexWidgetKind.VINYL_TURNTABLE,
            RexWidgetKind.MATERIAL_3,
            RexWidgetKind.QUICK_HUB -> listOf(
                SizeF(110f, 110f) to RexWidgetSizeBucket.COMPACT,
                SizeF(250f, 110f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(360f, 130f) to RexWidgetSizeBucket.WIDE
            )
        }

    /**
     * Applies an exact RGBA color to an opaque white drawable mask without SRC_ATOP blending artifacts.
     */
    private fun setTintedMask(rv: RemoteViews, viewId: Int, drawableRes: Int, color: Int) {
        rv.setImageViewResource(viewId, drawableRes)
        applyTint(rv, viewId, color)
    }

    private fun applyTint(rv: RemoteViews, viewId: Int, color: Int) {
        val opaqueRgb = Color.rgb(Color.red(color), Color.green(color), Color.blue(color))
        rv.setInt(viewId, "setColorFilter", opaqueRgb)
        rv.setInt(viewId, "setImageAlpha", Color.alpha(color))
    }

    private fun hasView(kind: RexWidgetKind, bucket: RexWidgetSizeBucket, view: ViewId): Boolean =
        when (view) {
            ViewId.SUBTITLE -> when (kind) {
                RexWidgetKind.MATERIAL_3, RexWidgetKind.QUICK_HUB -> bucket != RexWidgetSizeBucket.COMPACT
                else -> true
            }
            ViewId.ALBUM -> bucket == RexWidgetSizeBucket.WIDE &&
                (kind == RexWidgetKind.VINYL_TURNTABLE || kind == RexWidgetKind.LIQUID_GLASS || kind == RexWidgetKind.MATERIAL_3)
            ViewId.MODE_DOT -> !(kind == RexWidgetKind.VINYL_TURNTABLE && bucket == RexWidgetSizeBucket.COMPACT) &&
                !(kind == RexWidgetKind.QUICK_HUB && bucket == RexWidgetSizeBucket.COMPACT)
            ViewId.MODE_PILL -> when (kind) {
                RexWidgetKind.COMPACT_BAR -> bucket != RexWidgetSizeBucket.COMPACT
                RexWidgetKind.VINYL_TURNTABLE, RexWidgetKind.MATERIAL_3, RexWidgetKind.QUICK_HUB -> bucket != RexWidgetSizeBucket.COMPACT
                RexWidgetKind.LIQUID_GLASS -> bucket != RexWidgetSizeBucket.COMPACT
            }
            ViewId.PROGRESS -> when (kind) {
                RexWidgetKind.LIQUID_GLASS -> true
                RexWidgetKind.VINYL_TURNTABLE, RexWidgetKind.MATERIAL_3 -> bucket != RexWidgetSizeBucket.COMPACT
                else -> false
            }
            ViewId.PREV -> when (kind) {
                RexWidgetKind.LIQUID_GLASS -> true
                RexWidgetKind.COMPACT_BAR, RexWidgetKind.VINYL_TURNTABLE, RexWidgetKind.MATERIAL_3 -> bucket != RexWidgetSizeBucket.COMPACT
                RexWidgetKind.QUICK_HUB -> bucket == RexWidgetSizeBucket.WIDE
            }
            ViewId.NEXT -> when (kind) {
                RexWidgetKind.VINYL_TURNTABLE -> bucket != RexWidgetSizeBucket.COMPACT
                RexWidgetKind.QUICK_HUB -> bucket == RexWidgetSizeBucket.WIDE
                else -> true
            }
            ViewId.LIKE -> when (kind) {
                RexWidgetKind.COMPACT_BAR -> bucket == RexWidgetSizeBucket.WIDE
                RexWidgetKind.VINYL_TURNTABLE, RexWidgetKind.LIQUID_GLASS, RexWidgetKind.MATERIAL_3 -> bucket != RexWidgetSizeBucket.COMPACT
                RexWidgetKind.QUICK_HUB -> false
            }
            ViewId.SHUFFLE_REPEAT -> bucket == RexWidgetSizeBucket.WIDE &&
                (kind == RexWidgetKind.VINYL_TURNTABLE || kind == RexWidgetKind.LIQUID_GLASS || kind == RexWidgetKind.MATERIAL_3)
            ViewId.MODE_CYCLE_ONLY -> kind == RexWidgetKind.COMPACT_BAR && bucket == RexWidgetSizeBucket.WIDE
            ViewId.LYRICS -> bucket == RexWidgetSizeBucket.WIDE &&
                (kind == RexWidgetKind.LIQUID_GLASS || kind == RexWidgetKind.MATERIAL_3)
            ViewId.SEARCH -> bucket == RexWidgetSizeBucket.WIDE && kind == RexWidgetKind.LIQUID_GLASS
        }

    private enum class ViewId {
        SUBTITLE,
        ALBUM,
        MODE_DOT,
        MODE_PILL,
        PROGRESS,
        PREV,
        NEXT,
        LIKE,
        SHUFFLE_REPEAT,
        MODE_CYCLE_ONLY,
        LYRICS,
        SEARCH
    }

    private data class TileIds(
        val container: Int,
        val bg: Int,
        val icon: Int,
        val label: Int
    )
}
