package com.rexmusic.app.data.lyrics

import com.rexmusic.app.domain.model.LyricLine
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsSource
import kotlin.math.abs

/**
 * Verifies whether a [LyricsDocument] carries genuine, trustworthy time synchronization
 * versus plain, degenerate, or artificially generated/unsynced timestamps (especially on
 * YouTube Music timed cue feeds).
 */
object LyricsSyncValidator {

    fun isVerifiedSynced(
        doc: LyricsDocument?,
        trackDurationMs: Long = 0L
    ): Boolean {
        if (doc == null || !doc.synced) return false
        return hasValidTimedLines(
            lines = doc.lines,
            source = doc.source,
            trackDurationMs = trackDurationMs
        )
    }

    fun hasValidTimedLines(
        lines: List<LyricLine>,
        source: LyricsSource,
        trackDurationMs: Long = 0L
    ): Boolean {
        if (lines.size < 2) return false

        val starts = lines.map { it.startMs }
        if (starts.any { it < 0L }) return false

        val nonZeroUniqueStarts = starts.filter { it > 0L }.distinct().size
        val minUniqueRequired = maxOf(2, (lines.size * 0.55).toInt())
        if (nonZeroUniqueStarts < minUniqueRequired) return false

        var backwardSteps = 0
        val positiveDeltas = mutableListOf<Long>()
        for (i in 1 until starts.size) {
            val delta = starts[i] - starts[i - 1]
            if (delta < 0L) {
                backwardSteps++
            } else if (delta > 0L) {
                positiveDeltas.add(delta)
            }
        }
        if (backwardSteps * 5 > starts.size) return false
        if (positiveDeltas.isEmpty()) return false

        val spanMs = starts.last() - starts.first()
        if (lines.size >= 4 && spanMs < 5_000L) return false

        if (trackDurationMs > 30_000L) {
            if (lines.size >= 6 && spanMs < (trackDurationMs * 0.15).toLong()) {
                return false
            }
            if (starts.last() > trackDurationMs + 25_000L) {
                return false
            }
        }

        // Reject completely fixed-step uniform timing grids (often misaligned auto-distributed text)
        if (source == LyricsSource.YOUTUBE_MUSIC && lines.size >= 8 && positiveDeltas.size >= 7) {
            val firstDelta = positiveDeltas.first()
            val allUniform = positiveDeltas.all { abs(it - firstDelta) <= 25L }
            if (allUniform) return false
        }

        return true
    }
}
