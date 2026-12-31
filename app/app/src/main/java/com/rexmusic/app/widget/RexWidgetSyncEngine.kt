package com.rexmusic.app.widget

import android.content.res.Configuration
import java.util.concurrent.atomic.AtomicLong

/**
 * Pure validation, sanitization, and transition-decision engine for RexMusic home screen widgets.
 *
 * Guarantees:
 * - Strict separation between **style/theme switches** (`FULL_STYLE_SWITCH`), **metadata updates**
 *   (`FULL_METADATA_CHANGE`), and **live timeline ticks** (`PARTIAL_PROGRESS_ONLY`).
 * - Monotonic [renderGeneration] counter so an in-flight `partiallyUpdateAppWidget` call (either
 *   a 1 Hz timeline tick or a 22°/sec Vinyl label rotation frame) can NEVER land on top of a newly
 *   switched `Material 3 ↔ Vinyl` layout.
 * - Full state sanitization (finite non-negative durations/positions, clamped progress, clean strings).
 */
object RexWidgetSyncEngine {

    enum class UpdateAction {
        NO_OP,
        PARTIAL_PROGRESS_ONLY,
        FULL_METADATA_CHANGE,
        FULL_STYLE_SWITCH
    }

    data class RenderPlan(
        val action: UpdateAction,
        val sanitizedState: RexWidgetState,
        val transitionKey: RexWidgetTransitionKey,
        val effectiveNightModeMask: Int,
        val previousIsPlayingForAnimation: Boolean?
    )

    private val renderGeneration = AtomicLong(1L)

    fun currentGeneration(): Long = renderGeneration.get()

    fun nextGeneration(): Long = renderGeneration.incrementAndGet()

    fun isGenerationCurrent(expectedGeneration: Long): Boolean =
        expectedGeneration > 0L && renderGeneration.get() == expectedGeneration

    fun sanitizeState(raw: RexWidgetState): RexWidgetState {
        val safeDuration = raw.durationMs.coerceAtLeast(0L)
        val safePosition = if (safeDuration > 0L) {
            raw.positionMs.coerceIn(0L, safeDuration)
        } else {
            raw.positionMs.coerceAtLeast(0L)
        }
        return raw.copy(
            title = raw.title.trim(),
            artist = raw.artist.trim(),
            album = raw.album.trim(),
            durationMs = safeDuration,
            positionMs = safePosition,
            originBadge = raw.originBadge.trim(),
            isPlaying = raw.hasTrack && raw.isPlaying,
            isBuffering = raw.hasTrack && raw.isBuffering
        )
    }

    fun isStyleOrThemeChange(
        previousState: RexWidgetState?,
        nextState: RexWidgetState,
        previousNightMask: Int,
        nextNightMask: Int
    ): Boolean {
        if (previousState == null) return true
        return previousState.widgetStyle != nextState.widgetStyle ||
            previousState.themeColorMode != nextState.themeColorMode ||
            previousState.appThemeStyle != nextState.appThemeStyle ||
            previousState.amoledPureBlack != nextState.amoledPureBlack ||
            previousNightMask != nextNightMask
    }

    fun progressBucketMs(state: RexWidgetState, intervalMs: Long = LIVE_PROGRESS_TICK_MS): Long {
        val safeInterval = intervalMs.coerceAtLeast(250L)
        return state.positionMs.coerceAtLeast(0L) / safeInterval
    }

    fun planUpdate(
        previousState: RexWidgetState?,
        previousTransitionKey: RexWidgetTransitionKey?,
        previousNightMask: Int,
        previousProgressBucket: Long,
        rawNextState: RexWidgetState,
        artworkHash: Int,
        nextNightMask: Int,
        forceFull: Boolean = false
    ): RenderPlan {
        val next = sanitizeState(rawNextState)
        val key = next.toTransitionKey(artworkHash = artworkHash)
        val styleChanged = isStyleOrThemeChange(previousState, next, previousNightMask, nextNightMask)
        val nextBucket = progressBucketMs(next)

        if (styleChanged) {
            return RenderPlan(
                action = UpdateAction.FULL_STYLE_SWITCH,
                sanitizedState = next,
                transitionKey = key,
                effectiveNightModeMask = nextNightMask,
                // Always land cleanly in steady state on Material 3 ↔ Vinyl / Light ↔ Dark switches
                previousIsPlayingForAnimation = null
            )
        }

        if (forceFull || previousTransitionKey == null || key != previousTransitionKey) {
            return RenderPlan(
                action = UpdateAction.FULL_METADATA_CHANGE,
                sanitizedState = next,
                transitionKey = key,
                effectiveNightModeMask = nextNightMask,
                previousIsPlayingForAnimation = previousState?.isPlaying
            )
        }

        if (next.hasTrack && nextBucket != previousProgressBucket) {
            return RenderPlan(
                action = UpdateAction.PARTIAL_PROGRESS_ONLY,
                sanitizedState = next,
                transitionKey = key,
                effectiveNightModeMask = nextNightMask,
                previousIsPlayingForAnimation = null
            )
        }

        return RenderPlan(
            action = UpdateAction.NO_OP,
            sanitizedState = next,
            transitionKey = key,
            effectiveNightModeMask = nextNightMask,
            previousIsPlayingForAnimation = null
        )
    }

    const val LIVE_PROGRESS_TICK_MS = 1_000L
    const val UNKNOWN_NIGHT_MASK = Configuration.UI_MODE_NIGHT_UNDEFINED
}
