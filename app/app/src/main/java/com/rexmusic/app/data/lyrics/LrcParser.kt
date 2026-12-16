package com.rexmusic.app.data.lyrics

import com.rexmusic.app.domain.model.LyricLine
import com.rexmusic.app.domain.model.LyricWord
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsSource
import kotlin.math.max

/**
 * Parses Standard LRC ([mm:ss.xx]) and Enhanced LRC (<mm:ss.xx> word) formats.
 * - Enhanced LRC preserves genuine per-word timestamps (isEstimated = false).
 * - Standard LRC distributes line duration proportionally across words based on character weight
 *   (isEstimated = true), clearly flagged in the resulting model.
 */
object LrcParser {

    fun buildAutoFlowKaraokeLines(
        plainLyrics: String,
        durationMs: Long = 0L
    ): List<LyricLine> {
        val rawLines = plainLyrics
            .replace("\r\n", "\n")
            .replace('\r', '\n')
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
        if (rawLines.isEmpty()) return emptyList()

        val estimatedTotalMs = if (durationMs > 12_000L) {
            durationMs
        } else {
            (rawLines.size * 3_400L).coerceAtLeast(15_000L)
        }
        val introOffsetMs = if (estimatedTotalMs >= 45_000L) {
            minOf(5_000L, (estimatedTotalMs * 0.03f).toLong())
        } else 800L
        val outroEndMs = (estimatedTotalMs * 0.94f).toLong().coerceAtLeast(introOffsetMs + rawLines.size * 900L)
        val spanMs = (outroEndMs - introOffsetMs).coerceAtLeast(rawLines.size * 900L)

        val weights = rawLines.map { max(1, it.count { ch -> !ch.isWhitespace() }) }
        val totalWeight = weights.sum().coerceAtLeast(1)

        var cursorMs = introOffsetMs
        return rawLines.mapIndexed { idx, lineText ->
            val shareMs = if (idx == rawLines.lastIndex) {
                (outroEndMs - cursorMs).coerceAtLeast(1_000L)
            } else {
                ((spanMs.toDouble() * weights[idx].toDouble()) / totalWeight.toDouble())
                    .toLong()
                    .coerceAtLeast(900L)
            }
            val lineStart = cursorMs
            val lineEnd = (lineStart + shareMs).coerceAtLeast(lineStart + 400L)
            cursorMs = lineEnd
            val tokens = tokenizeWords(lineText)
            val words = distributeWordTimings(
                tokens = tokens,
                startMs = lineStart,
                endMs = lineEnd,
                isEstimated = true
            )
            LyricLine(
                index = idx,
                startMs = lineStart,
                endMs = lineEnd,
                text = lineText,
                words = words,
                isWordTimingEstimated = true
            )
        }
    }

    private val LINE_TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TIMESTAMP_REGEX = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val OFFSET_TAG_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val META_TAG_REGEX = Regex("""^\[[a-zA-Z]{1,10}:.*]$""")

    fun parse(
        rawLrc: String,
        trackKey: String,
        source: LyricsSource,
        fallbackDurationMs: Long = 0L
    ): LyricsDocument {
        val normalized = rawLrc.replace("\r\n", "\n").replace('\r', '\n')
        val linesRaw = normalized.lines()

        var offsetMs = 0L
        val parsedEntries = mutableListOf<ParsedLineEntry>()

        for (rawLine in linesRaw) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) continue

            OFFSET_TAG_REGEX.find(trimmed)?.let { m ->
                offsetMs = m.groupValues[1].toLongOrNull() ?: 0L
                continue
            }

            val lineMatches = LINE_TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (lineMatches.isEmpty()) {
                if (META_TAG_REGEX.matches(trimmed)) continue
                continue
            }

            val lastMatch = lineMatches.last()
            val content = trimmed.substring(lastMatch.range.last + 1).trim()
            if (content.isEmpty()) continue

            for (match in lineMatches) {
                val ts = parseTimestampMs(
                    match.groupValues[1],
                    match.groupValues[2],
                    match.groupValues[3]
                ) + offsetMs
                parsedEntries.add(ParsedLineEntry(startMs = ts.coerceAtLeast(0L), rawContent = content))
            }
        }

        if (parsedEntries.isEmpty()) {
            val plain = linesRaw.filter { !META_TAG_REGEX.matches(it.trim()) }
                .joinToString("\n").trim()
                .takeIf { it.isNotEmpty() }
            return LyricsDocument(
                trackKey = trackKey,
                source = source,
                synced = false,
                plainLyrics = plain,
                lines = emptyList(),
                isWordTimingEstimated = true
            )
        }

        parsedEntries.sortBy { it.startMs }

        var anyEstimated = false
        val lyricLines = ArrayList<LyricLine>(parsedEntries.size)

        for (i in parsedEntries.indices) {
            val entry = parsedEntries[i]
            val nextStart = parsedEntries.getOrNull(i + 1)?.startMs
            val defaultEnd = if (nextStart != null && nextStart > entry.startMs) {
                nextStart
            } else {
                val estEnd = entry.startMs + 4000L
                if (fallbackDurationMs > entry.startMs) minOf(fallbackDurationMs, estEnd) else estEnd
            }
            val safeEnd = max(entry.startMs + 250L, defaultEnd)

            val wordTokens = parseEnhancedOrEstimateWords(
                rawContent = entry.rawContent,
                lineStartMs = entry.startMs,
                lineEndMs = safeEnd
            )
            val lineEstimated = wordTokens.any { it.isEstimated }
            if (lineEstimated) anyEstimated = true

            val cleanText = wordTokens.joinToString(" ") { it.text }.trim()
            lyricLines.add(
                LyricLine(
                    index = i,
                    startMs = entry.startMs,
                    endMs = safeEnd,
                    text = cleanText,
                    words = wordTokens,
                    isWordTimingEstimated = lineEstimated
                )
            )
        }

        return LyricsDocument(
            trackKey = trackKey,
            source = source,
            synced = true,
            plainLyrics = lyricLines.joinToString("\n") { it.text },
            lines = lyricLines,
            isWordTimingEstimated = anyEstimated
        )
    }

    private fun parseEnhancedOrEstimateWords(
        rawContent: String,
        lineStartMs: Long,
        lineEndMs: Long
    ): List<LyricWord> {
        val wordMatches = WORD_TIMESTAMP_REGEX.findAll(rawContent).toList()
        if (wordMatches.isNotEmpty()) {
            val words = mutableListOf<LyricWord>()
            for (idx in wordMatches.indices) {
                val match = wordMatches[idx]
                val wStart = parseTimestampMs(
                    match.groupValues[1],
                    match.groupValues[2],
                    match.groupValues[3]
                )
                val textStart = match.range.last + 1
                val textEnd = wordMatches.getOrNull(idx + 1)?.range?.first ?: rawContent.length
                val rawChunk = rawContent.substring(textStart, textEnd).trim()
                if (rawChunk.isEmpty()) continue

                val nextTagTime = wordMatches.getOrNull(idx + 1)?.let { nextM ->
                    parseTimestampMs(nextM.groupValues[1], nextM.groupValues[2], nextM.groupValues[3])
                } ?: lineEndMs

                val tokens = rawChunk.split(Regex("""\s+""")).filter { it.isNotEmpty() }
                if (tokens.size == 1) {
                    words.add(
                        LyricWord(
                            text = tokens[0],
                            startMs = wStart,
                            endMs = max(wStart + 80L, nextTagTime),
                            isEstimated = false
                        )
                    )
                } else {
                    words.addAll(
                        distributeWordTimings(
                            tokens = tokens,
                            startMs = wStart,
                            endMs = max(wStart + 120L, nextTagTime),
                            isEstimated = false
                        )
                    )
                }
            }
            if (words.isNotEmpty()) return words
        }

        // Standard LRC line -> proportional duration estimation by word weight
        val cleanLine = WORD_TIMESTAMP_REGEX.replace(rawContent, " ").trim()
        val tokens = tokenizeWords(cleanLine)
        if (tokens.isEmpty()) return emptyList()
        return distributeWordTimings(
            tokens = tokens,
            startMs = lineStartMs,
            endMs = lineEndMs,
            isEstimated = true
        )
    }

    fun distributeWordTimings(
        tokens: List<String>,
        startMs: Long,
        endMs: Long,
        isEstimated: Boolean
    ): List<LyricWord> {
        if (tokens.isEmpty()) return emptyList()
        val totalSpan = (endMs - startMs).coerceAtLeast(tokens.size * 60L)
        // Slight breath reserve at end of line unless single word
        val activeSpan = if (tokens.size > 1) (totalSpan * 0.94).toLong() else totalSpan

        val weights = tokens.map { token ->
            val alphaLen = token.count { it.isLetterOrDigit() }.coerceAtLeast(1)
            val pauseWeight = when {
                token.endsWith(',') || token.endsWith(';') -> 1.2f
                token.endsWith('.') || token.endsWith('!') || token.endsWith('?') -> 1.5f
                else -> 0f
            }
            alphaLen.toFloat() + 1.0f + pauseWeight
        }
        val weightSum = weights.sum().coerceAtLeast(1f)

        var cursorMs = startMs
        return tokens.mapIndexed { idx, token ->
            val share = (activeSpan * (weights[idx] / weightSum)).toLong().coerceAtLeast(50L)
            val wordEnd = if (idx == tokens.lastIndex) {
                max(cursorMs + 50L, endMs)
            } else {
                minOf(endMs, cursorMs + share)
            }
            LyricWord(
                text = token,
                startMs = cursorMs,
                endMs = wordEnd,
                isEstimated = isEstimated
            ).also {
                cursorMs = wordEnd
            }
        }
    }

    private fun tokenizeWords(line: String): List<String> {
        val whitespaceSplit = line.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        // Support CJK lines without spaces by segmenting into short readable clusters
        if (whitespaceSplit.size == 1 && whitespaceSplit[0].length > 10 && whitespaceSplit[0].any { it.code > 0x2E80 }) {
            return whitespaceSplit[0].chunked(2)
        }
        return whitespaceSplit
    }

    internal fun parseTimestampMs(minStr: String, secStr: String, fracStr: String): Long {
        val minutes = minStr.toLongOrNull() ?: 0L
        val seconds = secStr.toLongOrNull() ?: 0L
        val millis = when (fracStr.length) {
            0 -> 0L
            1 -> (fracStr.toLongOrNull() ?: 0L) * 100L
            2 -> (fracStr.toLongOrNull() ?: 0L) * 10L
            else -> fracStr.take(3).toLongOrNull() ?: 0L
        }
        return (minutes * 60_000L) + (seconds * 1_000L) + millis
    }

    private data class ParsedLineEntry(
        val startMs: Long,
        val rawContent: String
    )
}
