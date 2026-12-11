package com.rexmusic.app.audio.autodj

import com.rexmusic.app.domain.model.AutoDjSettings
import com.rexmusic.app.domain.model.Track
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class TransitionPlan(
    val score: Float,
    val crossfadeDurationMs: Long,
    val triggerAtPositionMs: Long,
    val nextEntryOffsetMs: Long,
    val reason: String
)

/**
 * Evaluates tempo compatibility, harmonic Camelot wheel distance, energy continuity,
 * and computes safe transition scheduling windows for Auto DJ.
 */
object TransitionScorer {

    fun scoreCompatibility(
        current: Track,
        candidate: Track,
        settings: AutoDjSettings
    ): Float {
        if (current.id == candidate.id) return 0f

        var weightedSum = 0f
        var weightTotal = 0f

        if (settings.beatMatchingEnabled) {
            val bpmScore = scoreBpmCompatibility(current.bpm, candidate.bpm)
            weightedSum += bpmScore * 0.45f
            weightTotal += 0.45f
        }

        if (settings.energyMatchingEnabled) {
            val energyScore = scoreEnergyCompatibility(current.energy, candidate.energy)
            weightedSum += energyScore * 0.30f
            weightTotal += 0.30f
        }

        if (settings.harmonicMatchingEnabled) {
            val harmonicScore = scoreCamelotCompatibility(current.musicalKey, candidate.musicalKey)
            weightedSum += harmonicScore * 0.25f
            weightTotal += 0.25f
        }

        if (weightTotal <= 0f) return 0.75f
        return (weightedSum / weightTotal).coerceIn(0f, 1f)
    }

    fun scoreBpmCompatibility(bpmA: Float?, bpmB: Float?): Float {
        if (bpmA == null || bpmB == null || bpmA <= 0f || bpmB <= 0f) return 0.65f
        val directRatio = abs(bpmA - bpmB) / max(bpmA, bpmB)
        val doubleRatio = abs(bpmA - bpmB * 2f) / max(bpmA, bpmB * 2f)
        val halfRatio = abs(bpmA * 2f - bpmB) / max(bpmA * 2f, bpmB)
        val bestRatio = min(directRatio, min(doubleRatio, halfRatio))
        return (1f - (bestRatio / 0.18f)).coerceIn(0f, 1f)
    }

    fun scoreEnergyCompatibility(energyA: Float?, energyB: Float?): Float {
        if (energyA == null || energyB == null) return 0.70f
        val delta = abs(energyA - energyB)
        return (1f - delta * 1.4f).coerceIn(0.15f, 1f)
    }

    fun scoreCamelotCompatibility(keyA: String?, keyB: String?): Float {
        if (keyA.isNullOrBlank() || keyB.isNullOrBlank()) return 0.65f
        val numA = keyA.dropLast(1).toIntOrNull() ?: return 0.65f
        val modeA = keyA.last().uppercaseChar()
        val numB = keyB.dropLast(1).toIntOrNull() ?: return 0.65f
        val modeB = keyB.last().uppercaseChar()

        if (numA == numB && modeA == modeB) return 1.0f
        if (numA == numB && modeA != modeB) return 0.92f // Relative major/minor
        val diff = min((numA - numB + 12) % 12, (numB - numA + 12) % 12)
        return when {
            diff == 1 && modeA == modeB -> 0.90f
            diff == 2 && modeA == modeB -> 0.68f
            else -> 0.35f
        }
    }

    /**
     * Picks the best next track from [candidates] without touching manually prioritized items.
     */
    fun pickBestCandidate(
        current: Track,
        candidates: List<Track>,
        recentlyPlayedIds: Set<Long>,
        settings: AutoDjSettings
    ): Pair<Track, Float>? {
        val pool = candidates.filter { it.id != current.id && it.id !in recentlyPlayedIds }
            .ifEmpty { candidates.filter { it.id != current.id } }
        if (pool.isEmpty()) return null

        return pool.map { candidate ->
            candidate to scoreCompatibility(current, candidate, settings)
        }.maxByOrNull { it.second }
    }

    fun buildTransitionPlan(
        current: Track,
        next: Track,
        settings: AutoDjSettings
    ): TransitionPlan {
        val safeDurationMs = current.durationMs.coerceAtLeast(10_000L)
        if (!settings.automixEnabled) {
            return TransitionPlan(
                score = scoreCompatibility(current, next, settings),
                crossfadeDurationMs = 0L,
                triggerAtPositionMs = safeDurationMs,
                nextEntryOffsetMs = 0L,
                reason = "Automix Off • Standard track playback"
            )
        }
        val requestedFadeMs = if (settings.crossfadeEnabled) {
            (settings.crossfadeDurationSec.coerceIn(0f, settings.maxCrossfadeDurationSec) * 1000f).toLong()
        } else {
            0L
        }

        // Bound crossfade safely to at most 30% of either track duration
        val maxSafeFade = min(safeDurationMs, next.durationMs.coerceAtLeast(10_000L)) * 30L / 100L
        val effectiveFadeMs = min(requestedFadeMs, maxSafeFade).coerceAtLeast(0L)

        val outroCue = current.outroStartMs?.takeIf { it in 5_000L until safeDurationMs }
        val triggerMs = if (settings.autoDjEnabled && outroCue != null) {
            min(outroCue, safeDurationMs - effectiveFadeMs).coerceAtLeast(safeDurationMs / 2L)
        } else {
            (safeDurationMs - effectiveFadeMs).coerceAtLeast(0L)
        }

        val entryOffsetMs = if (settings.autoDjEnabled && settings.beatMatchingEnabled) {
            val nextIntro = next.introEndMs ?: 0L
            min(nextIntro / 2L, 4_000L)
        } else 0L

        val score = scoreCompatibility(current, next, settings)
        val reasonParts = buildList {
            if (current.bpm != null && next.bpm != null) {
                add("${current.bpm.toInt()}→${next.bpm.toInt()} BPM")
            }
            if (!current.musicalKey.isNullOrBlank() && !next.musicalKey.isNullOrBlank()) {
                add("${current.musicalKey}→${next.musicalKey}")
            }
            if (effectiveFadeMs > 0L) {
                add("${effectiveFadeMs / 1000}s equal-power blend")
            } else {
                add("Gapless transition")
            }
        }

        return TransitionPlan(
            score = score,
            crossfadeDurationMs = effectiveFadeMs,
            triggerAtPositionMs = triggerMs,
            nextEntryOffsetMs = entryOffsetMs,
            reason = reasonParts.joinToString(" • ")
        )
    }
}
