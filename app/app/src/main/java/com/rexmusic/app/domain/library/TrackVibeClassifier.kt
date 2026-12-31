package com.rexmusic.app.domain.library

import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.Track

enum class TrackVibeTag(val label: String, val searchQuery: String) {
    ALL("All Vibes", ""),
    ENERGETIC("Energetic", "energetic hype music"),
    POP("Pop", "pop hits"),
    HIP_HOP("Hip-Hop", "hip hop rap"),
    ELECTRONIC("Electronic", "electronic dance house"),
    PARTY("Party", "party club dance"),
    WORKOUT("Workout", "workout gym pump"),
    CHILL("Chill", "chill vibes"),
    RNB("R&B", "rnb soul"),
    ROCK("Rock", "rock anthems"),
    LATE_NIGHT("Late Night", "late night drive"),
    FOCUS("Focus", "lofi focus instrumental"),
    VOCAL("Vocal", "acoustic vocal hits")
}

/**
 * Classifies online and local tracks into mood and genre tags for Search and Library filter chips.
 */
object TrackVibeClassifier {

    private val keywordRules: List<Pair<TrackVibeTag, Regex>> = listOf(
        TrackVibeTag.HIP_HOP to Regex("""\b(hip[\s-]?hop|rap|trap|drill|phunk|phonk|cypher|freestyle|metro|kanye|drake|carti|kendrick|travis|don toliver|eminem|21 savage|future|lil |yeat|j\.?\s?cole)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.ELECTRONIC to Regex("""\b(edm|house|techno|trance|dubstep|dnb|drum\s*&?\s*bass|synth|electronic|club mix|extended mix|remix|vip|daft punk|calvin harris|fred again|skrillex|avicii|tiesto|fisher|martin garrix|swedish house)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.POP to Regex("""\b(pop|radio edit|top hits|taylor|dua lipa|weeknd|sabrina|olivia|ariana|billie|bieber|bruno mars|katy|ed sheeran|karol g|jennie|tate mcrae|harry styles)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.RNB to Regex("""\b(r\s*&?\s*b|rnb|soul|neo-soul|sza|frank ocean|brent faiyaz|daniel caesar|summer walker|bryson tiller|partynextdoor|giveon|khalid|usher|kali uchis)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.ROCK to Regex("""\b(rock|metal|punk|alt|indie rock|guitar|grunge|nirvana|linkin park|arctic monkeys|foo fighters|queen|ac/dc|metallica|tame impala|green day)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.PARTY to Regex("""\b(party|dance|club|bounce|anthem|banger|turnt|festival|hype|fiesta|gasolina|reggaeton|latin)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.WORKOUT to Regex("""\b(workout|gym|beast|run|cardio|pump|hard|power|phonk|boss|stronger|power|mode|fast)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.ENERGETIC to Regex("""\b(energetic|upbeat|high energy|sped up|hyper|super|fire|blast|rush|nitro|electric|blinding|starboy|timeless)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.CHILL to Regex("""\b(chill|calm|soft|ambient|acoustic|slowed|reverb|dream|breeze|sunset|relax|mellow|easy|coffee|vibe)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.LATE_NIGHT to Regex("""\b(night|midnight|moon|after hours|drive|dark|neon|alone|insomnia|3am|2am|rain|nocturnal|shadows)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.FOCUS to Regex("""\b(lofi|lo-fi|study|focus|instrumental|piano|beats to|classical|score|ost|soundtrack|meditation|sleep)\b""", RegexOption.IGNORE_CASE),
        TrackVibeTag.VOCAL to Regex("""\b(feat\.?|ft\.?|with |vocal|ballad|live|unplugged|duet|acapella|sing|choir)\b""", RegexOption.IGNORE_CASE)
    )

    fun classify(track: Track): List<TrackVibeTag> = classifyMetadata(
        title = track.title,
        artist = track.artist,
        album = track.album,
        genre = track.genre,
        durationMs = track.durationMs
    )

    fun classify(track: OnlineCatalogTrack): List<TrackVibeTag> = classifyMetadata(
        title = track.title,
        artist = track.artist,
        album = track.album,
        genre = "",
        durationMs = track.durationMs
    )

    fun classifyMetadata(
        title: String,
        artist: String,
        album: String,
        genre: String,
        durationMs: Long
    ): List<TrackVibeTag> {
        val scores = LinkedHashMap<TrackVibeTag, Int>()
        val blob = "$genre $title $artist $album"

        for ((tag, regex) in keywordRules) {
            if (regex.containsMatchIn(blob)) {
                scores[tag] = (scores[tag] ?: 0) + if (genre.isNotBlank() && regex.containsMatchIn(genre)) 4 else 2
            }
        }

        if (scores.isEmpty()) {
            return when {
                durationMs in 150_000L..250_000L -> listOf(TrackVibeTag.POP)
                durationMs > 250_000L -> listOf(TrackVibeTag.LATE_NIGHT)
                else -> listOf(TrackVibeTag.ENERGETIC)
            }
        }

        return scores.entries
            .sortedByDescending { it.value }
            .map { it.key }
            .take(3)
    }

    fun matchesTag(track: Track, tag: TrackVibeTag): Boolean {
        if (tag == TrackVibeTag.ALL) return true
        return tag in classify(track)
    }

    fun matchesTag(track: OnlineCatalogTrack, tag: TrackVibeTag): Boolean {
        if (tag == TrackVibeTag.ALL) return true
        return tag in classify(track)
    }
}
