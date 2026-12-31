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
import com.rexmusic.app.service.RexNowPlayingSurfaceSync

/**
 * Builds dynamically resizing RemoteViews for the 2 RexMusic home screen widgets:
 * 1. [RexWidgetKind.COMPACT_BAR] (`2×1` default, resizable `2×1` → `6×2+`):
 *    TINY / COMPACT / MEDIUM / WIDE / TALL layouts with scaling art or 3-layer animated Vinyl turntable.
 * 2. [RexWidgetKind.HERO_PLAYER] (`4×2` default, resizable `2×2` → `6×4+`):
 *    COMPACT / MEDIUM / WIDE / LARGE / XLARGE layouts flipping smoothly from horizontal (`4×2`)
 *    to stacked vertical Hero (`3×3` / `4×3` / `4×4`) so resizing eliminates blank margins and scales
 *    the turntable, album art, typography, and buttons proportionally.
 *
 * Tonearm animation (API 26–37, zero timers/CPU wakeups):
 * - Reuses the exact player page `@drawable/vinyl_tonearm` PNG + silhouette drop shadow.
 * - `paused → playing`: reveals one-shot `vinyl_tonearm_drop_anim` (`-3.5° → +21.0°`, damped spring matching `VinylPlayerView.kt`).
 * - `playing → paused`: reveals one-shot `vinyl_tonearm_lift_anim` (`+21.0° → -3.5°`, damped spring matching `VinylPlayerView.kt`).
 * - Steady state / cold reload / resize: displays static `@drawable/vinyl_tonearm_photo_{playing,paused}` matching exact geometry.
 */
object RexWidgetRemoteViewsBuilder {

    private const val PROGRESS_MAX = 10000

    private const val RC_OPEN_ARTWORK = 1
    private const val RC_OPEN_TEXT = 2
    private const val RC_OPEN_TURNTABLE = 3
    private const val RC_OPEN_TIMELINE = 4
    private const val RC_PLAY_PAUSE = 10
    private const val RC_PREV = 11
    private const val RC_NEXT = 12
    private const val RC_TOGGLE_LIKE = 13
    private const val RC_CYCLE_REPEAT = 14
    private const val RC_CYCLE_MODE = 15

    /**
     * Builds ONE clean single-layout RemoteViews matched to the placed widget's exact
     * `AppWidgetManager.getAppWidgetOptions(appWidgetId)` dimensions — eliminating
     * `RemoteViews(Map<SizeF, RemoteViews>)` overhead and Xiaomi HyperOS partial-update drops.
     */
    fun buildSingleWidgetRemoteViews(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        options: Bundle?,
        previousIsPlaying: Boolean? = null,
        turntableAngleDeg: Float = 0f
    ): RemoteViews {
        val bucket = resolveBucketFromOptions(kind, options)
        return buildForBucket(
            context = context,
            kind = kind,
            state = state,
            artworkBytes = artworkBytes,
            bucket = bucket,
            previousIsPlaying = previousIsPlaying,
            turntableAngleDeg = turntableAngleDeg
        )
    }

    internal fun resolveBucketFromOptions(kind: RexWidgetKind, options: Bundle?): RexWidgetSizeBucket {
        val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
        val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
        return selectBucket(kind, minW, minH)
    }

    fun buildResponsiveRemoteViews(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        options: Bundle?,
        previousIsPlaying: Boolean? = null,
        turntableAngleDeg: Float = 0f
    ): RemoteViews = buildSingleWidgetRemoteViews(
        context = context,
        kind = kind,
        state = state,
        artworkBytes = artworkBytes,
        options = options,
        previousIsPlaying = previousIsPlaying,
        turntableAngleDeg = turntableAngleDeg
    )

    fun selectBucket(kind: RexWidgetKind, minWidthDp: Int, minHeightDp: Int): RexWidgetSizeBucket {
        if (minWidthDp <= 0 && minHeightDp <= 0) {
            return if (kind == RexWidgetKind.COMPACT_BAR) RexWidgetSizeBucket.TINY else RexWidgetSizeBucket.WIDE
        }
        return when (kind) {
            RexWidgetKind.COMPACT_BAR -> when {
                minHeightDp >= 106 -> RexWidgetSizeBucket.TALL
                minWidthDp >= 340 -> RexWidgetSizeBucket.WIDE
                minWidthDp >= 245 -> RexWidgetSizeBucket.MEDIUM
                minWidthDp >= 175 -> RexWidgetSizeBucket.COMPACT
                else -> RexWidgetSizeBucket.TINY
            }
            RexWidgetKind.HERO_PLAYER -> when {
                minHeightDp >= 235 && minWidthDp >= 290 -> RexWidgetSizeBucket.XLARGE
                minHeightDp >= 175 -> RexWidgetSizeBucket.LARGE
                minWidthDp >= 310 -> RexWidgetSizeBucket.WIDE
                minWidthDp >= 225 -> RexWidgetSizeBucket.MEDIUM
                else -> RexWidgetSizeBucket.COMPACT
            }
        }
    }

    internal fun resolveTonearmVisibility(
        isPlaying: Boolean,
        previousIsPlaying: Boolean?
    ): TonearmLayerMode = when {
        previousIsPlaying != null && !previousIsPlaying && isPlaying -> TonearmLayerMode.ANIMATE_DROP
        previousIsPlaying != null && previousIsPlaying && !isPlaying -> TonearmLayerMode.ANIMATE_LIFT
        isPlaying -> TonearmLayerMode.STATIC_PLAYING
        else -> TonearmLayerMode.STATIC_PAUSED
    }

    internal fun buildForBucket(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        bucket: RexWidgetSizeBucket,
        previousIsPlaying: Boolean? = null,
        turntableAngleDeg: Float = 0f,
        onClickBound: ((viewId: Int, pendingIntent: PendingIntent) -> Unit)? = null
    ): RemoteViews {
        val isLight = RexWidgetArtworkRenderer.resolveIsLight(context, state.themeColorMode)
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, state, isLight, artworkBytes)
        val isVinyl = state.widgetStyle == RexWidgetStyle.VINYL_STUDIO
        val layoutRes = layoutResFor(kind, state.widgetStyle, bucket)
        val rv = RemoteViews(context.packageName, layoutRes)
        val rcBase = kind.ordinal * 100

        val useCardMask = kind == RexWidgetKind.HERO_PLAYER || bucket == RexWidgetSizeBucket.TALL
        val bgMask = if (useCardMask) R.drawable.widget_card_bg_mask else R.drawable.widget_compact_bg_mask
        val borderMask = if (useCardMask) R.drawable.widget_card_border_mask else R.drawable.widget_compact_border_mask
        setTintedMask(rv, R.id.widget_bg_image, bgMask, palette.cardBackground)
        setTintedMask(rv, R.id.widget_border_image, borderMask, palette.borderColor)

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

        // Proprietary 3-layer Vinyl turntable with animated tonearm on BOTH widgets in VINYL_STUDIO style
        if (isVinyl) {
            bindVinylTurntable(
                context = context,
                rv = rv,
                kind = kind,
                state = state,
                artworkBytes = artworkBytes,
                palette = palette,
                bucket = bucket,
                previousIsPlaying = previousIsPlaying,
                turntableAngleDeg = turntableAngleDeg,
                rcBase = rcBase,
                onClickBound = onClickBound
            )
        } else {
            val artBitmap = RexWidgetArtworkRenderer.renderRoundedArtwork(context, kind, state, artworkBytes, palette, bucket)
            rv.setImageViewBitmap(R.id.widget_artwork, artBitmap)
            bindClick(
                rv,
                R.id.widget_artwork_container,
                RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.PLAYER, rcBase + RC_OPEN_ARTWORK),
                onClickBound
            )
        }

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
            val elapsedMs = if (state.hasTrack) state.positionMs.coerceAtLeast(0L) else 0L
            val totalMs = if (state.hasTrack) state.durationMs.coerceAtLeast(0L) else 0L
            rv.setTextViewText(R.id.widget_time_elapsed, formatWidgetDuration(elapsedMs))
            rv.setTextColor(R.id.widget_time_elapsed, palette.textSecondary)
            rv.setTextViewText(R.id.widget_time_total, formatWidgetDuration(totalMs))
            rv.setTextColor(R.id.widget_time_total, palette.textSecondary)
            bindClick(
                rv,
                R.id.widget_timeline_container,
                RexWidgetIntents.openDestinationIntent(context, RexWidgetDestination.PLAYER, rcBase + RC_OPEN_TIMELINE),
                onClickBound
            )
        }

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

        val isYt = state.sourceKind == MusicSourceKind.YOUTUBE_MUSIC
        if (hasView(kind, bucket, ViewId.LIKE)) {
            val likeSpec = RexNowPlayingSurfaceSync.resolveLikeIcon(state.sourceKind, state.isLiked)
            rv.setImageViewResource(R.id.widget_btn_like, likeSpec.iconRes)
            applyTint(rv, R.id.widget_btn_like, if (state.isLiked) palette.iconActive else palette.iconInactive)
            rv.setContentDescription(R.id.widget_btn_like, likeSpec.label)
            bindClick(
                rv,
                R.id.widget_btn_like,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_TOGGLE_LIKE, rcBase + RC_TOGGLE_LIKE),
                onClickBound
            )
        }

        if (hasView(kind, bucket, ViewId.REPEAT_OR_MODE)) {
            // Unified persistent cycle across ALL modes (Off -> Shuffle -> Repeat All -> Repeat One -> Off)
            // using the exact same icon spec & command as the native media notification player!
            val cycleSpec = RexNowPlayingSurfaceSync.resolveCycleModeIcon(state.shuffleEnabled, state.repeatMode)
            rv.setViewVisibility(R.id.widget_btn_repeat, View.GONE)
            rv.setViewVisibility(R.id.widget_btn_mode_cycle, View.VISIBLE)
            rv.setImageViewResource(R.id.widget_btn_mode_cycle, cycleSpec.iconRes)
            applyTint(
                rv,
                R.id.widget_btn_mode_cycle,
                if (cycleSpec.isActive) palette.iconActive else palette.iconInactive
            )
            rv.setContentDescription(R.id.widget_btn_mode_cycle, cycleSpec.label)
            bindClick(
                rv,
                R.id.widget_btn_mode_cycle,
                RexWidgetIntents.actionIntent(context, RexWidgetIntents.ACTION_CYCLE_MODE, rcBase + RC_CYCLE_MODE),
                onClickBound
            )
        }

        return rv
    }

    /**
     * Lightweight (~300 byte, zero-bitmap) partial progress update matched to the widget's exact
     * live [bucket] layout so OEM launchers (including Xiaomi HyperOS) smoothly advance the
     * timeline bar every second without re-sending bitmaps or resetting tonearm animations.
     */
    internal fun buildPartialProgressRemoteViews(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        bucket: RexWidgetSizeBucket = RexWidgetSizeBucket.WIDE
    ): RemoteViews? {
        if (kind != RexWidgetKind.HERO_PLAYER) return null
        if (!hasView(kind, bucket, ViewId.PROGRESS)) return null
        val progressVal = (state.progressFraction * PROGRESS_MAX).toInt().coerceIn(0, PROGRESS_MAX)
        val activeId = when (state.sourceKind) {
            MusicSourceKind.LOCAL -> R.id.widget_progress_local
            MusicSourceKind.YOUTUBE_MUSIC -> R.id.widget_progress_yt
            MusicSourceKind.SPOTIFY -> R.id.widget_progress_spotify
        }
        val layoutRes = layoutResFor(kind, state.widgetStyle, bucket)
        val elapsedMs = if (state.hasTrack) state.positionMs.coerceAtLeast(0L) else 0L
        val totalMs = if (state.hasTrack) state.durationMs.coerceAtLeast(0L) else 0L
        return RemoteViews(context.packageName, layoutRes).apply {
            for (id in intArrayOf(R.id.widget_progress_local, R.id.widget_progress_yt, R.id.widget_progress_spotify)) {
                setViewVisibility(id, if (id == activeId) View.VISIBLE else View.GONE)
                if (id == activeId) {
                    setProgressBar(id, PROGRESS_MAX, progressVal, false)
                }
            }
            setTextViewText(R.id.widget_time_elapsed, formatWidgetDuration(elapsedMs))
            setTextViewText(R.id.widget_time_total, formatWidgetDuration(totalMs))
        }
    }

    /**
     * Ultra-lightweight (<350 byte, zero-bitmap) optimistic Play/Pause flip sent directly inside
     * `RexWidgetActionReceiver.onReceive` so tapping Play/Pause reacts instantaneously (<50ms).
     */
    internal fun buildOptimisticPlayPauseRemoteViews(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        bucket: RexWidgetSizeBucket,
        nextIsPlaying: Boolean
    ): RemoteViews {
        val isLight = RexWidgetArtworkRenderer.resolveIsLight(context, state.themeColorMode)
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, state, isLight, null)
        val layoutRes = layoutResFor(kind, state.widgetStyle, bucket)
        return RemoteViews(context.packageName, layoutRes).apply {
            setImageViewResource(
                R.id.widget_btn_play_icon,
                if (nextIsPlaying) R.drawable.widget_ic_pause else R.drawable.widget_ic_play
            )
            applyTint(this, R.id.widget_btn_play_icon, palette.playButtonIcon)
            if (state.widgetStyle == RexWidgetStyle.VINYL_STUDIO) {
                setViewVisibility(R.id.widget_vinyl_spin, if (nextIsPlaying && state.hasTrack) View.VISIBLE else View.GONE)
                setViewVisibility(R.id.widget_vinyl_tonearm, View.GONE)
                setViewVisibility(
                    R.id.widget_vinyl_tonearm_drop_anim,
                    if (nextIsPlaying) View.VISIBLE else View.GONE
                )
                setViewVisibility(
                    R.id.widget_vinyl_tonearm_lift_anim,
                    if (nextIsPlaying) View.GONE else View.VISIBLE
                )
            }
        }
    }

    /**
     * Ultra-lightweight (<300 byte, zero-bitmap) optimistic Like/Thumb-Up flip.
     */
    internal fun buildOptimisticLikeRemoteViews(
        context: Context,
        kind: RexWidgetKind,
        state: RexWidgetState,
        bucket: RexWidgetSizeBucket,
        nextIsLiked: Boolean
    ): RemoteViews? {
        if (!hasView(kind, bucket, ViewId.LIKE)) return null
        val isLight = RexWidgetArtworkRenderer.resolveIsLight(context, state.themeColorMode)
        val palette = RexWidgetArtworkRenderer.resolvePalette(context, state, isLight, null)
        val likeSpec = RexNowPlayingSurfaceSync.resolveLikeIcon(state.sourceKind, nextIsLiked)
        val layoutRes = layoutResFor(kind, state.widgetStyle, bucket)
        return RemoteViews(context.packageName, layoutRes).apply {
            setImageViewResource(R.id.widget_btn_like, likeSpec.iconRes)
            applyTint(this, R.id.widget_btn_like, if (nextIsLiked) palette.iconActive else palette.iconInactive)
            setContentDescription(R.id.widget_btn_like, likeSpec.label)
        }
    }

    internal fun formatWidgetDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0L) {
            "%d:%02d:%02d".format(hours, mins, secs)
        } else {
            "%d:%02d".format(mins, secs)
        }
    }

    /**
     * Lightweight partial update updating ONLY the rotating center album-art label bitmap
     * (`R.id.widget_vinyl_label`) so the turntable spins smoothly at 22°/sec without touching
     * the platter, text, controls, or tonearm animation.
     */
    internal fun buildPartialVinylLabelRemoteViews(
        context: Context,
        kind: RexWidgetKind,
        rotatedLabelBitmap: android.graphics.Bitmap
    ): RemoteViews {
        val layoutRes = layoutResFor(kind, RexWidgetStyle.VINYL_STUDIO, RexWidgetSizeBucket.WIDE)
        return RemoteViews(context.packageName, layoutRes).apply {
            setImageViewBitmap(R.id.widget_vinyl_label, rotatedLabelBitmap)
        }
    }

    private fun bindVinylTurntable(
        context: Context,
        rv: RemoteViews,
        kind: RexWidgetKind,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        palette: RexWidgetPalette,
        bucket: RexWidgetSizeBucket,
        previousIsPlaying: Boolean?,
        turntableAngleDeg: Float,
        rcBase: Int,
        onClickBound: ((viewId: Int, pendingIntent: PendingIntent) -> Unit)?
    ) {
        // Layer 1: Stationary exact VinylPlayerView.kt platter, 56 micro-grooves, sweep sheen, gimbal & rest post
        val platter = RexWidgetArtworkRenderer.renderVinylPlatterLayer(context, kind, state, artworkBytes, palette, bucket)
        rv.setImageViewBitmap(R.id.widget_vinyl_platter, platter)

        // Layer 1b: 60fps RenderThread hairline groove spin (exact 22°/sec, strictly outside label, 0 IPC)
        rv.setViewVisibility(R.id.widget_vinyl_spin, if (state.isPlaying && state.hasTrack) View.VISIBLE else View.GONE)

        // Layer 2: Rotating circular center album-art label + chrome spindle preserving exact angle
        val labelBase = RexWidgetArtworkRenderer.renderVinylLabelBase(context, kind, state, artworkBytes, palette)
        val labelRotated = if (turntableAngleDeg % 360f == 0f) {
            labelBase
        } else {
            RexWidgetArtworkRenderer.renderRotatedVinylLabel(labelBase, turntableAngleDeg)
        }
        rv.setImageViewBitmap(R.id.widget_vinyl_label, labelRotated)

        // Layer 3: Real photographic @drawable/vinyl_tonearm PNG matching exact VinylPlayerView.kt spring physics
        when (resolveTonearmVisibility(state.isPlaying, previousIsPlaying)) {
            TonearmLayerMode.ANIMATE_DROP -> {
                rv.setViewVisibility(R.id.widget_vinyl_tonearm, View.GONE)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_lift_anim, View.GONE)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_drop_anim, View.VISIBLE)
            }
            TonearmLayerMode.ANIMATE_LIFT -> {
                rv.setViewVisibility(R.id.widget_vinyl_tonearm, View.GONE)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_drop_anim, View.GONE)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_lift_anim, View.VISIBLE)
            }
            TonearmLayerMode.STATIC_PLAYING -> {
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_drop_anim, View.GONE)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_lift_anim, View.GONE)
                rv.setImageViewResource(R.id.widget_vinyl_tonearm, R.drawable.vinyl_tonearm_photo_playing)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm, View.VISIBLE)
            }
            TonearmLayerMode.STATIC_PAUSED -> {
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_drop_anim, View.GONE)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm_lift_anim, View.GONE)
                rv.setImageViewResource(R.id.widget_vinyl_tonearm, R.drawable.vinyl_tonearm_photo_paused)
                rv.setViewVisibility(R.id.widget_vinyl_tonearm, View.VISIBLE)
            }
        }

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
        RexWidgetKind.COMPACT_BAR -> if (style == RexWidgetStyle.VINYL_STUDIO) {
            when (bucket) {
                RexWidgetSizeBucket.TINY -> R.layout.widget_compact_vinyl_tiny
                RexWidgetSizeBucket.COMPACT -> R.layout.widget_compact_vinyl_compact
                RexWidgetSizeBucket.MEDIUM -> R.layout.widget_compact_vinyl_medium
                RexWidgetSizeBucket.WIDE -> R.layout.widget_compact_vinyl_wide
                RexWidgetSizeBucket.TALL,
                RexWidgetSizeBucket.LARGE,
                RexWidgetSizeBucket.XLARGE -> R.layout.widget_compact_vinyl_tall
            }
        } else {
            when (bucket) {
                RexWidgetSizeBucket.TINY -> R.layout.widget_compact_m3_tiny
                RexWidgetSizeBucket.COMPACT -> R.layout.widget_compact_m3_compact
                RexWidgetSizeBucket.MEDIUM -> R.layout.widget_compact_m3_medium
                RexWidgetSizeBucket.WIDE -> R.layout.widget_compact_m3_wide
                RexWidgetSizeBucket.TALL,
                RexWidgetSizeBucket.LARGE,
                RexWidgetSizeBucket.XLARGE -> R.layout.widget_compact_m3_tall
            }
        }
        RexWidgetKind.HERO_PLAYER -> if (style == RexWidgetStyle.VINYL_STUDIO) {
            when (bucket) {
                RexWidgetSizeBucket.TINY,
                RexWidgetSizeBucket.COMPACT -> R.layout.widget_hero_vinyl_compact
                RexWidgetSizeBucket.MEDIUM -> R.layout.widget_hero_vinyl_medium
                RexWidgetSizeBucket.WIDE,
                RexWidgetSizeBucket.TALL -> R.layout.widget_hero_vinyl_wide
                RexWidgetSizeBucket.LARGE -> R.layout.widget_hero_vinyl_large
                RexWidgetSizeBucket.XLARGE -> R.layout.widget_hero_vinyl_xlarge
            }
        } else {
            when (bucket) {
                RexWidgetSizeBucket.TINY,
                RexWidgetSizeBucket.COMPACT -> R.layout.widget_hero_m3_compact
                RexWidgetSizeBucket.MEDIUM -> R.layout.widget_hero_m3_medium
                RexWidgetSizeBucket.WIDE,
                RexWidgetSizeBucket.TALL -> R.layout.widget_hero_m3_wide
                RexWidgetSizeBucket.LARGE -> R.layout.widget_hero_m3_large
                RexWidgetSizeBucket.XLARGE -> R.layout.widget_hero_m3_xlarge
            }
        }
    }

    private fun sizeBreakpointsFor(kind: RexWidgetKind): List<Pair<SizeF, RexWidgetSizeBucket>> =
        when (kind) {
            RexWidgetKind.COMPACT_BAR -> listOf(
                SizeF(118f, 52f) to RexWidgetSizeBucket.TINY,
                SizeF(186f, 56f) to RexWidgetSizeBucket.COMPACT,
                SizeF(260f, 62f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(360f, 66f) to RexWidgetSizeBucket.WIDE,
                SizeF(240f, 118f) to RexWidgetSizeBucket.TALL
            )
            RexWidgetKind.HERO_PLAYER -> listOf(
                SizeF(160f, 110f) to RexWidgetSizeBucket.COMPACT,
                SizeF(240f, 110f) to RexWidgetSizeBucket.MEDIUM,
                SizeF(320f, 120f) to RexWidgetSizeBucket.WIDE,
                SizeF(270f, 185f) to RexWidgetSizeBucket.LARGE,
                SizeF(360f, 240f) to RexWidgetSizeBucket.XLARGE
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
                RexWidgetKind.COMPACT_BAR -> bucket == RexWidgetSizeBucket.WIDE || bucket == RexWidgetSizeBucket.TALL
            }
            ViewId.PROGRESS -> kind == RexWidgetKind.HERO_PLAYER &&
                bucket != RexWidgetSizeBucket.TINY &&
                bucket != RexWidgetSizeBucket.COMPACT
            ViewId.PREV -> !(kind == RexWidgetKind.COMPACT_BAR && bucket == RexWidgetSizeBucket.TINY)
            ViewId.NEXT -> true
            ViewId.LIKE -> when (kind) {
                RexWidgetKind.HERO_PLAYER -> true
                RexWidgetKind.COMPACT_BAR -> bucket == RexWidgetSizeBucket.MEDIUM ||
                    bucket == RexWidgetSizeBucket.WIDE ||
                    bucket == RexWidgetSizeBucket.TALL
            }
            ViewId.REPEAT_OR_MODE -> when (kind) {
                RexWidgetKind.HERO_PLAYER -> true
                RexWidgetKind.COMPACT_BAR -> bucket == RexWidgetSizeBucket.MEDIUM ||
                    bucket == RexWidgetSizeBucket.WIDE ||
                    bucket == RexWidgetSizeBucket.TALL
            }
        }

    internal enum class TonearmLayerMode {
        STATIC_PAUSED,
        STATIC_PLAYING,
        ANIMATE_DROP,
        ANIMATE_LIFT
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
}
