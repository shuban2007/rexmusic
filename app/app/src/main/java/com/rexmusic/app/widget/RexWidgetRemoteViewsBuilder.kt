package com.rexmusic.app.widget

import android.app.PendingIntent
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
import com.rexmusic.app.domain.source.MusicSourceKind

data class RexQuickHubShortcut(
    val labelRes: Int,
    val iconRes: Int,
    val destination: RexWidgetDestination
)

/**
 * Builds responsive RemoteViews for the 4 Xiaomi-Music-inspired RexMusic widgets:
 * 1. [RexWidgetKind.SEARCH_PLAYER] — Top art + title/artist + Prev/Play/Next; bottom full-width Search pill.
 * 2. [RexWidgetKind.COMPACT_BAR]   — 4×1 art + stacked metadata & 5-icon control strip.
 * 3. [RexWidgetKind.QUICK_HUB]     — Mini player on left + 2×2 mode-aware shortcut tiles on right.
 * 4. [RexWidgetKind.HERO_PLAYER]   — Material 3 hero card OR 3-layer spinning RexMusic Vinyl turntable.
 *
 * Notice click reliability rules:
 * - Zero `setOnClickPendingIntent` on `widget_root` so dead margins never swallow near-miss taps.
 * - Album art, title/subtitle, and turntable containers open `PLAYER` (turntable NEVER pauses).
 * - Every transport, Search bar, and Quick Hub tile has its own distinct `requestCode` per widget kind.
 */
object RexWidgetRemoteViewsBuilder {

    private const val PROGRESS_MAX = 1000

    private const val RC_OPEN_ARTWORK = 1
    private const val RC_OPEN_TEXT = 2
    private const val RC_OPEN_TURNTABLE = 3
    private const val RC_PLAY_PAUSE = 10
    private const val RC_PREV = 11
    private const val RC_NEXT = 12
    private const val RC_TOGGLE_LIKE = 13
    private const val RC_CYCLE_REPEAT = 14
    private const val RC_CYCLE_MODE = 15
    private const val RC_OPEN_SEARCH = 20
    private const val RC_HUB_TILE_BASE = 30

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
        if (minWidthDp <= 0 && minHeightDp <= 0) return RexWidgetSizeBucket.WIDE
        return when (kind) {
            RexWidgetKind.COMPACT_BAR -> when {
                minWidthDp >= 340 -> RexWidgetSizeBucket.WIDE
                minWidthDp in 1..219 -> RexWidgetSizeBucket.COMPACT
                else -> RexWidgetSizeBucket.MEDIUM
            }
            RexWidgetKind.QUICK_HUB -> when {
                minWidthDp >= 340 -> RexWidgetSizeBucket.WIDE
                minWidthDp in 1..219 -> RexWidgetSizeBucket.COMPACT
                else -> RexWidgetSizeBucket.MEDIUM
            }
            RexWidgetKind.SEARCH_PLAYER,
            RexWidgetKind.HERO_PLAYER -> when {
                minWidthDp >= 320 -> RexWidgetSizeBucket.WIDE
                minWidthDp in 1..219 -> RexWidgetSizeBucket.COMPACT
                else -> RexWidgetSizeBucket.MEDIUM
            }
        }
    }

    fun quickHubShortcutsFor(sourceKind: MusicSourceKind): List<RexQuickHubShortcut> =
        when (sourceKind) {
            MusicSourceKind.LOCAL -> listOf(
                RexQuickHubShortcut(R.string.widget_shortcut_library, R.drawable.widget_ic_library, RexWidgetDestination.LIBRARY),
                RexQuickHubShortcut(R.string.widget_shortcut_liked, R.drawable.ic_notif_like_on, RexWidgetDestination.LIKED_SONGS),
                RexQuickHubShortcut(R.string.widget_shortcut_downloads, R.drawable.widget_ic_download, RexWidgetDestination.DOWNLOADS),
                RexQuickHubShortcut(R.string.widget_shortcut_search, R.drawable.widget_ic_search, RexWidgetDestination.SEARCH)
            )
            MusicSourceKind.YOUTUBE_MUSIC -> listOf(
                RexQuickHubShortcut(R.string.widget_shortcut_yt_liked, R.drawable.ic_notif_thumb_up_on, RexWidgetDestination.LIKED_SONGS),
                RexQuickHubShortcut(R.string.widget_shortcut_downloads, R.drawable.widget_ic_download, RexWidgetDestination.DOWNLOADS),
                RexQuickHubShortcut(R.string.widget_shortcut_search, R.drawable.widget_ic_search, RexWidgetDestination.SEARCH),
                RexQuickHubShortcut(R.string.widget_shortcut_home, R.drawable.widget_ic_home, RexWidgetDestination.HOME)
            )
            MusicSourceKind.SPOTIFY -> listOf(
                RexQuickHubShortcut(R.string.widget_shortcut_library, R.drawable.widget_ic_library, RexWidgetDestination.LIBRARY),
                RexQuickHubShortcut(R.string.widget_shortcut_liked, R.drawable.ic_notif_like_on, RexWidgetDestination.LIKED_SONGS),
                RexQuickHubShortcut(R.string.widget_shortcut_search, R.drawable.widget_ic_search, RexWidgetDestination.SEARCH),
                RexQuickHubShortcut(R.string.widget_shortcut_home, R.drawable.widget_ic_home, RexWidgetDestination.HOME)
            )
        }

    internal fun buildForBucket(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        bucket: RexWidgetSizeBucket,
        onClickBound: ((viewId: Int, pendingIntent: PendingIntent) -> Unit)? = null
    ): RemoteViews {
        val isLight = RexWidgetArtworkRenderer.resolveIsLight(context, state.themeColorMode)
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, state, isLight, artworkBytes)
        val isVinyl = state.widgetStyle == RexWidgetStyle.VINYL_STUDIO
        val layoutRes = layoutResFor(kind, state.widgetStyle, bucket)
        val rv = RemoteViews(context.packageName, layoutRes)
        val rcBase = kind.ordinal * 100

        // Card surface & border (clean rounded vector masks tinted accurately for Light/Dark/AMOLED)
        val bgMask = if (kind == RexWidgetKind.COMPACT_BAR) {
            R.drawable.widget_compact_bg_mask
        } else {
            R.drawable.widget_card_bg_mask
        }
        val borderMask = if (kind == RexWidgetKind.COMPACT_BAR) {
            R.drawable.widget_compact_border_mask
        } else {
            R.drawable.widget_card_border_mask
        }
        setTintedMask(rv, R.id.widget_bg_image, bgMask, palette.cardBackground)
        setTintedMask(rv, R.id.widget_border_image, borderMask, palette.borderColor)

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

        bindClick(
            rv,
            R.id.widget_text_container,
            RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.PLAYER, rcBase + RC_OPEN_TEXT),
            onClickBound
        )

        if (hasView(kind, bucket, ViewId.SUBTITLE)) {
            rv.setTextViewText(R.id.widget_subtitle, displaySubtitle)
            rv.setTextColor(R.id.widget_subtitle, palette.textSecondary)
        }

        // Exact wrap_content mode pill (zero stretched match_parent mask inside wrap_content!)
        if (hasView(kind, bucket, ViewId.MODE_PILL)) {
            val pillBgRes = when {
                palette.isLight -> R.drawable.widget_mode_pill_light
                palette.isAmoled -> R.drawable.widget_mode_pill_amoled
                else -> R.drawable.widget_mode_pill_dark
            }
            rv.setInt(R.id.widget_mode_pill, "setBackgroundResource", pillBgRes)
            setTintedMask(rv, R.id.widget_mode_dot, R.drawable.widget_circle_mask, palette.modeAccent)
            rv.setTextViewText(R.id.widget_mode_text, modeBadgeLabel(context, state))
            rv.setTextColor(R.id.widget_mode_text, palette.modePillText)
        }

        // Artwork OR proprietary 3-layer Vinyl Turntable
        if (kind == RexWidgetKind.HERO_PLAYER && isVinyl) {
            bindVinylTurntable(context, rv, state, artworkBytes, palette, bucket, rcBase, onClickBound)
        } else {
            val artBitmap = if (isVinyl) {
                RexWidgetArtworkRenderer.renderMiniVinylDisc(context, kind, state, artworkBytes, palette, bucket)
            } else {
                RexWidgetArtworkRenderer.renderRoundedArtwork(context, kind, state, artworkBytes, palette, bucket)
            }
            rv.setImageViewBitmap(R.id.widget_artwork, artBitmap)
            bindClick(
                rv,
                R.id.widget_artwork_container,
                RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.PLAYER, rcBase + RC_OPEN_ARTWORK),
                onClickBound
            )
        }

        // Static mode-colored progress bar snapshot (zero 1 Hz timers)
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

        // Play/Pause (clickable container >= 42-48dp on all layouts)
        val playIcon = if (state.isPlaying) R.drawable.widget_ic_pause else R.drawable.widget_ic_play
        val playMask = if (kind == RexWidgetKind.HERO_PLAYER && !isVinyl) {
            R.drawable.widget_pill_mask
        } else {
            R.drawable.widget_circle_mask
        }
        setTintedMask(rv, R.id.widget_btn_play_bg, playMask, palette.playButtonBg)
        rv.setImageViewResource(R.id.widget_btn_play_icon, playIcon)
        applyTint(rv, R.id.widget_btn_play_icon, palette.playButtonIcon)
        bindClick(
            rv,
            R.id.widget_btn_play,
            RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_PLAY_PAUSE, rcBase + RC_PLAY_PAUSE),
            onClickBound
        )

        // Prev / Next
        if (hasView(kind, bucket, ViewId.PREV)) {
            applyTint(rv, R.id.widget_btn_prev, palette.textPrimary)
            bindClick(
                rv,
                R.id.widget_btn_prev,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_PREV, rcBase + RC_PREV),
                onClickBound
            )
        }
        if (hasView(kind, bucket, ViewId.NEXT)) {
            applyTint(rv, R.id.widget_btn_next, palette.textPrimary)
            bindClick(
                rv,
                R.id.widget_btn_next,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_NEXT, rcBase + RC_NEXT),
                onClickBound
            )
        }

        // Mode-aware 5-icon extras: YT Music = Mode Cycle + Thumb-Up; Local/Spotify = Repeat + Heart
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
            bindClick(
                rv,
                R.id.widget_btn_like,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_TOGGLE_LIKE, rcBase + RC_TOGGLE_LIKE),
                onClickBound
            )
        }

        if (hasView(kind, bucket, ViewId.REPEAT_OR_MODE)) {
            if (isYt) {
                rv.setViewVisibility(R.id.widget_btn_repeat, View.GONE)
                rv.setViewVisibility(R.id.widget_btn_mode_cycle, View.VISIBLE)
                applyTint(rv, R.id.widget_btn_mode_cycle, palette.iconActive)
                bindClick(
                    rv,
                    R.id.widget_btn_mode_cycle,
                    RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_CYCLE_MODE, rcBase + RC_CYCLE_MODE),
                    onClickBound
                )
            } else {
                rv.setViewVisibility(R.id.widget_btn_repeat, View.VISIBLE)
                rv.setViewVisibility(R.id.widget_btn_mode_cycle, View.GONE)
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
                bindClick(
                    rv,
                    R.id.widget_btn_repeat,
                    RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_CYCLE_REPEAT, rcBase + RC_CYCLE_REPEAT),
                    onClickBound
                )
            }
        }

        // Xiaomi Layout #1: Full-width sleek Search pill -> SEARCH
        if (kind == RexWidgetKind.SEARCH_PLAYER) {
            setTintedMask(rv, R.id.widget_search_bar_bg, R.drawable.widget_pill_mask, palette.searchBarBg)
            applyTint(rv, R.id.widget_search_icon, palette.textSecondary)
            rv.setTextColor(R.id.widget_search_hint, palette.textSecondary)
            bindClick(
                rv,
                R.id.widget_search_bar,
                RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.SEARCH, rcBase + RC_OPEN_SEARCH),
                onClickBound
            )
        }

        // Xiaomi Layout #4: 2×2 mode-aware shortcut tiles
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
                setTintedMask(rv, ids.bg, R.drawable.widget_tile_bg_mask, palette.tileBg)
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
                bindClick(
                    rv,
                    ids.container,
                    RexWidgetIntents.openDestinationIntent(context, shortcut.destination, rcBase + RC_HUB_TILE_BASE + idx),
                    onClickBound
                )
            }
        }

        return rv
    }

    private fun bindVinylTurntable(
        context: Context,
        rv: RemoteViews,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket,
        rcBase: Int,
        onClickBound: ((viewId: Int, pendingIntent: PendingIntent) -> Unit)?
    ) {
        // Layer 1: Static pressed platter, grooves, circular art center label, spindle, gimbal & rest post
        val platter = RexWidgetArtworkRenderer.renderVinylPlatterLayer(context, state, artworkBytes, palette, bucket)
        rv.setImageViewBitmap(R.id.widget_vinyl_platter, platter)

        // Layer 2: RenderThread AVD sheen spin (VISIBLE when playing, GONE when paused — zero CPU wakeup)
        rv.setViewVisibility(R.id.widget_vinyl_sheen_spin, if (state.isPlaying) View.VISIBLE else View.GONE)

        // Layer 3: Static chrome tonearm overlay pivoted accurately at 21.0° (playing) / -3.5° (paused)
        val tonearm = RexWidgetArtworkRenderer.renderVinylTonearmLayer(context, state, palette, bucket)
        rv.setImageViewBitmap(R.id.widget_vinyl_tonearm, tonearm)

        // Tapping the turntable opens Now Playing PLAYER — NEVER pauses!
        bindClick(
            rv,
            R.id.widget_turntable_container,
            RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.PLAYER, rcBase + RC_OPEN_TURNTABLE),
            onClickBound
        )
    }

    private fun bindClick(
        rv: RemoteViews,
        viewId: Int,
        pendingIntent: PendingIntent,
        onClickBound: ((viewId: Int, pendingIntent: PendingIntent) -> Unit)?
    ) {
        rv.setOnClickPendingIntent(viewId, pendingIntent)
        onClickBound?.invoke(viewId, pendingIntent)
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

    internal fun layoutResFor(
        kind: RexWidgetKind,
        style: RexWidgetStyle,
        bucket: RexWidgetSizeBucket
    ): Int = when (kind) {
        RexWidgetKind.SEARCH_PLAYER -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_search_player_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_search_player_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_search_player_wide
        }
        RexWidgetKind.COMPACT_BAR -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_compact_bar_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_compact_bar_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_compact_bar_wide
        }
        RexWidgetKind.QUICK_HUB -> when (bucket) {
            RexWidgetSizeBucket.COMPACT -> R.layout.widget_quick_hub_compact
            RexWidgetSizeBucket.MEDIUM -> R.layout.widget_quick_hub_medium
            RexWidgetSizeBucket.WIDE -> R.layout.widget_quick_hub_wide
        }
        RexWidgetKind.HERO_PLAYER -> if (style == RexWidgetStyle.VINYL_STUDIO) {
            when (bucket) {
                RexWidgetSizeBucket.COMPACT -> R.layout.widget_hero_vinyl_compact
                RexWidgetSizeBucket.MEDIUM -> R.layout.widget_hero_vinyl_medium
                RexWidgetSizeBucket.WIDE -> R.layout.widget_hero_vinyl_wide
            }
        } else {
            when (bucket) {
                RexWidgetSizeBucket.COMPACT -> R.layout.widget_hero_m3_compact
                RexWidgetSizeBucket.MEDIUM -> R.layout.widget_hero_m3_medium
                RexWidgetSizeBucket.WIDE -> R.layout.widget_hero_m3_wide
            }
        }
    }

    private fun sizeBreakpointsFor(kind: RexWidgetKind): List<Pair<SizeF, RexWidgetSizeBucket>> =
        when (kind) {
            RexWidgetKind.COMPACT_BAR -> listOf(
                SizeF(180f, 56f) to RexWidgetSizeBucket.COMPACT,
                SizeF(250f, 62f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(350f, 66f) to RexWidgetSizeBucket.WIDE
            )
            RexWidgetKind.QUICK_HUB -> listOf(
                SizeF(190f, 110f) to RexWidgetSizeBucket.COMPACT,
                SizeF(250f, 110f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(350f, 130f) to RexWidgetSizeBucket.WIDE
            )
            RexWidgetKind.SEARCH_PLAYER,
            RexWidgetKind.HERO_PLAYER -> listOf(
                SizeF(180f, 110f) to RexWidgetSizeBucket.COMPACT,
                SizeF(250f, 110f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(330f, 130f) to RexWidgetSizeBucket.WIDE
            )
        }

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
            ViewId.SUBTITLE -> !(kind == RexWidgetKind.COMPACT_BAR && bucket == RexWidgetSizeBucket.COMPACT)
            ViewId.MODE_PILL -> when (kind) {
                RexWidgetKind.HERO_PLAYER -> true
                RexWidgetKind.SEARCH_PLAYER,
                RexWidgetKind.COMPACT_BAR -> bucket == RexWidgetSizeBucket.WIDE
                RexWidgetKind.QUICK_HUB -> bucket != RexWidgetSizeBucket.COMPACT
            }
            ViewId.PROGRESS -> kind == RexWidgetKind.HERO_PLAYER && bucket != RexWidgetSizeBucket.COMPACT
            ViewId.PREV -> !(kind == RexWidgetKind.QUICK_HUB && bucket == RexWidgetSizeBucket.COMPACT)
            ViewId.NEXT -> !(kind == RexWidgetKind.QUICK_HUB && bucket == RexWidgetSizeBucket.COMPACT)
            ViewId.LIKE -> when (kind) {
                RexWidgetKind.HERO_PLAYER -> true
                RexWidgetKind.COMPACT_BAR -> bucket != RexWidgetSizeBucket.COMPACT
                else -> false
            }
            ViewId.REPEAT_OR_MODE -> when (kind) {
                RexWidgetKind.HERO_PLAYER -> true
                RexWidgetKind.COMPACT_BAR -> bucket != RexWidgetSizeBucket.COMPACT
                else -> false
            }
        }

    private enum class ViewId {
        SUBTITLE,
        MODE_PILL,
        PROGRESS,
        PREV,
        NEXT,
        LIKE,
        REPEAT_OR_MODE
    }

    private data class TileIds(
        val container: Int,
        val bg: Int,
        val icon: Int,
        val label: Int
    )
}
