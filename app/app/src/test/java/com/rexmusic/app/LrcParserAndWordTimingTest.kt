package com.rexmusic.app

import com.rexmusic.app.data.lyrics.LrcParser
import com.rexmusic.app.data.lyrics.MetadataNormalizer
import com.rexmusic.app.domain.model.LyricsSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcParserAndWordTimingTest {

    @Test
    fun enhancedLrcPreservesExactWordTimestampsAndFlagsNotEstimated() {
        val raw = """
            [ar:Rex Artist]
            [ti:Glass Waves]
            [00:10.00]<00:10.00>Liquid <00:10.50>glass <00:11.10>shines
            [00:12.50]<00:12.50>Every <00:13.00>beat
        """.trimIndent()

        val doc = LrcParser.parse(raw, "test_key", LyricsSource.LRCLIB, fallbackDurationMs = 30_000L)
        assertTrue(doc.synced)
        assertFalse(doc.isWordTimingEstimated)
        assertEquals(2, doc.lines.size)

        val line0 = doc.lines[0]
        assertEquals(10_000L, line0.startMs)
        assertEquals(3, line0.words.size)
        assertEquals("Liquid", line0.words[0].text)
        assertEquals(10_000L, line0.words[0].startMs)
        assertEquals(10_500L, line0.words[0].endMs)
        assertFalse(line0.words[0].isEstimated)
        assertEquals("shines", line0.words[2].text)
        assertEquals(11_100L, line0.words[2].startMs)
    }

    @Test
    fun standardLrcDistributesWordTimingsProportionallyAndMarksEstimated() {
        val raw = """
            [offset:100]
            [00:05.00]I sing extraordinarily brightly
            [00:09.00]Fade out
        """.trimIndent()

        val doc = LrcParser.parse(raw, "test_key_std", LyricsSource.SIDECAR_LRC, fallbackDurationMs = 15_000L)
        assertTrue(doc.synced)
        assertTrue(doc.isWordTimingEstimated)
        assertEquals(2, doc.lines.size)

        val line0 = doc.lines[0]
        assertEquals(5_100L, line0.startMs) // includes +100ms offset
        assertEquals(9_100L, line0.endMs)
        assertTrue(line0.isWordTimingEstimated)
        assertEquals(4, line0.words.size)

        // Longer word ("extraordinarily") must receive more duration than short word ("I")
        val durI = line0.words[0].endMs - line0.words[0].startMs
        val durLong = line0.words[2].endMs - line0.words[2].startMs
        assertTrue("Expected long word duration ($durLong) > short ($durI)", durLong > durI * 2)

        // Timings must be strictly monotonic and contiguous
        for (i in 0 until line0.words.lastIndex) {
            assertTrue(line0.words[i].endMs <= line0.words[i + 1].startMs)
        }
    }

    @Test
    fun metadataNormalizerStripsFeaturedAndRemasterSuffixes() {
        assertEquals("Midnight City", MetadataNormalizer.normalizeTitle("Midnight City (Remastered 2021)"))
        assertEquals("One More Time", MetadataNormalizer.normalizeTitle("One More Time - Radio Edit"))
        assertEquals("Starboy", MetadataNormalizer.normalizeTitle("Starboy feat. Daft Punk"))
        assertEquals("Daft Punk", MetadataNormalizer.normalizeArtist("Daft Punk, Pharrell Williams"))
    }
}
