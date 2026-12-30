package com.rexmusic.app.audio.autodj

import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.Track
import kotlin.math.abs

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
 * Classifies online and local tracks into mood, genre, and energy tags so both
 * Search/Library filters and the on-device AI Party DJ share the same musical context.
 */
object TrackVibeClassifier {

    data class LiveSpectralProfile(
        val bpm: Float? = null,
        val energy: Float? = null,
        val bassRatio: Float = 0.33f,
        val midRatio: Float = 0.34f,
        val highRatio: Float = 0.33f
    )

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

    fun classify(
        track: Track,
        liveProfile: LiveSpectralProfile? = null
    ): List<TrackVibeTag> = classifyMetadata(
        title = track.title,
        artist = track.artist,
        album = track.album,
        genre = track.genre,
        durationMs = track.durationMs,
        bpm = liveProfile?.bpm ?: track.bpm,
        energy = liveProfile?.energy ?: track.energy,
        bassRatio = liveProfile?.bassRatio,
        midRatio = liveProfile?.midRatio
    )

    fun classify(track: OnlineCatalogTrack): List<TrackVibeTag> = classifyMetadata(
        title = track.title,
        artist = track.artist,
        album = track.album,
        genre = "",
        durationMs = track.durationMs,
        bpm = null,
        energy = null,
        bassRatio = null,
        midRatio = null
    )

    fun classifyMetadata(
        title: String,
        artist: String,
        album: String,
        genre: String,
        durationMs: Long,
        bpm: Float?,
        energy: Float?,
        bassRatio: Float?,
        midRatio: Float?
    ): List<TrackVibeTag> {
        val scores = LinkedHashMap<TrackVibeTag, Int>()
        val blob = "$genre $title $artist $album"

        for ((tag, regex) in keywordRules) {
            if (regex.containsMatchIn(blob)) {
                scores[tag] = (scores[tag] ?: 0) + if (genre.isNotBlank() && regex.containsMatchIn(genre)) 4 else 2
            }
        }

        // Acoustic / DSP energy refinement (always trumps missing metadata)
        if (bpm != null && bpm > 0f) {
            when {
                bpm >= 124f -> {
                    scores[TrackVibeTag.ENERGETIC] = (scores[TrackVibeTag.ENERGETIC] ?: 0) + 3
                    scores[TrackVibeTag.PARTY] = (scores[TrackVibeTag.PARTY] ?: 0) + 2
                }
                bpm in 115f..124f -> {
                    scores[TrackVibeTag.POP] = (scores[TrackVibeTag.POP] ?: 0) + 1
                    scores[TrackVibeTag.PARTY] = (scores[TrackVibeTag.PARTY] ?: 0) + 1
                }
                bpm in 84f..104f -> {
                    scores[TrackVibeTag.HIP_HOP] = (scores[TrackVibeTag.HIP_HOP] ?: 0) + 1
                    scores[TrackVibeTag.CHILL] = (scores[TrackVibeTag.CHILL] ?: 0) + 1
                }
                bpm < 84f -> {
                    scores[TrackVibeTag.CHILL] = (scores[TrackVibeTag.CHILL] ?: 0) + 2
                    scores[TrackVibeTag.LATE_NIGHT] = (scores[TrackVibeTag.LATE_NIGHT] ?: 0) + 1
                }
            }
        }

        if (energy != null) {
            when {
                energy >= 0.62f -> {
                    scores[TrackVibeTag.ENERGETIC] = (scores[TrackVibeTag.ENERGETIC] ?: 0) + 3
                    scores[TrackVibeTag.WORKOUT] = (scores[TrackVibeTag.WORKOUT] ?: 0) + 1
                }
                energy <= 0.34f -> {
                    scores[TrackVibeTag.CHILL] = (scores[TrackVibeTag.CHILL] ?: 0) + 3
                    scores[TrackVibeTag.FOCUS] = (scores[TrackVibeTag.FOCUS] ?: 0) + 1
                }
            }
        }

        if (bassRatio != null && bassRatio >= 0.44f) {
            scores[TrackVibeTag.PARTY] = (scores[TrackVibeTag.PARTY] ?: 0) + 2
            scores[TrackVibeTag.ELECTRONIC] = (scores[TrackVibeTag.ELECTRONIC] ?: 0) + 1
        }
        if (midRatio != null && midRatio >= 0.45f) {
            scores[TrackVibeTag.VOCAL] = (scores[TrackVibeTag.VOCAL] ?: 0) + 2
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

    fun tagOverlapScore(tagsA: List<TrackVibeTag>, tagsB: List<TrackVibeTag>): Float {
        if (tagsA.isEmpty() || tagsB.isEmpty()) return 0.5f
        val inter = tagsA.intersect(tagsB.toSet()).size.toFloat()
        val union = tagsA.union(tagsB.toSet()).size.coerceAtLeast(1).toFloat()
        return (inter / union).coerceIn(0f, 1f)
    }

    fun energyScoreFromTags(tags: List<TrackVibeTag>): Float {
        var score = 0.52f
        if (TrackVibeTag.ENERGETIC in tags || TrackVibeTag.WORKOUT in tags) score += 0.25f
        if (TrackVibeTag.PARTY in tags || TrackVibeTag.ELECTRONIC in tags) score += 0.16f
        if (TrackVibeTag.HIP_HOP in tags || TrackVibeTag.ROCK in tags) score += 0.10f
        if (TrackVibeTag.CHILL in tags || TrackVibeTag.FOCUS in tags) score -= 0.24f
        if (TrackVibeTag.LATE_NIGHT in tags) score -= 0.12f
        return score.coerceIn(0.15f, 0.96f)
    }

    fun selectBestTransitionStyle(
        requested: com.rexmusic.app.domain.model.DjTransitionStyle,
        tagsA: List<TrackVibeTag>,
        tagsB: List<TrackVibeTag>,
        bpmA: Float?,
        bpmB: Float?,
        stemPackReady: Boolean,
        stemMashupEnabled: Boolean
    ): com.rexmusic.app.domain.model.DjTransitionStyle {
        if (requested != com.rexmusic.app.domain.model.DjTransitionStyle.AUTO) {
            if (requested == com.rexmusic.app.domain.model.DjTransitionStyle.STEM_VOCAL_MASHUP &&
                (!stemPackReady || !stemMashupEnabled)
            ) {
                return com.rexmusic.app.domain.model.DjTransitionStyle.FILTER_SWEEP_DROP
            }
            return requested
        }

        val bpmGap = if (bpmA != null && bpmB != null && bpmA > 0f && bpmB > 0f) {
            val d1 = abs(bpmA - bpmB) / maxOf(bpmA, bpmB)
            val d2 = abs(bpmA - bpmB * 2f) / maxOf(bpmA, bpmB * 2f)
            val d3 = abs(bpmA * 2f - bpmB) / maxOf(bpmA * 2f, bpmB)
            minOf(d1, d2, d3)
        } else 0.08f

        val bothVocalOrPop = (TrackVibeTag.VOCAL in tagsA || TrackVibeTag.POP in tagsA) &&
            (TrackVibeTag.PARTY in tagsB || TrackVibeTag.ELECTRONIC in tagsB || TrackVibeTag.HIP_HOP in tagsB)
        if (stemPackReady && stemMashupEnabled && bothVocalOrPop && bpmGap <= 0.14f) {
            return com.rexmusic.app.domain.model.DjTransitionStyle.STEM_VOCAL_MASHUP
        }

        val incomingChill = TrackVibeTag.CHILL in tagsB || TrackVibeTag.FOCUS in tagsB || TrackVibeTag.RNB in tagsB
        val outgoingChill = TrackVibeTag.CHILL in tagsA || TrackVibeTag.FOCUS in tagsA || TrackVibeTag.RNB in tagsA
        val incomingHigh = TrackVibeTag.ENERGETIC in tagsB || TrackVibeTag.WORKOUT in tagsB || TrackVibeTag.ROCK in tagsB
        val clubPair = (TrackVibeTag.ELECTRONIC in tagsA || TrackVibeTag.PARTY in tagsA || TrackVibeTag.HIP_HOP in tagsA) &&
            (TrackVibeTag.ELECTRONIC in tagsB || TrackVibeTag.PARTY in tagsB || TrackVibeTag.HIP_HOP in tagsB)

        return when {
            bpmGap > 0.16f -> com.rexmusic.app.domain.model.DjTransitionStyle.ECHO_OUT_SLAM
            clubPair -> com.rexmusic.app.domain.model.DjTransitionStyle.BASS_SWAP_BLEND
            incomingHigh && !outgoingChill -> com.rexmusic.app.domain.model.DjTransitionStyle.FILTER_SWEEP_DROP
            incomingChill || outgoingChill -> com.rexmusic.app.domain.model.DjTransitionStyle.PHRASE_SMOOTH_MIX
            else -> com.rexmusic.app.domain.model.DjTransitionStyle.BASS_SWAP_BLEND
        }
    }
}
