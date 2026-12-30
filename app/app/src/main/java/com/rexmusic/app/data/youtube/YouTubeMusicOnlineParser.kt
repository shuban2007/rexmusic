package com.rexmusic.app.data.youtube

import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.asArrayOrNull
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.asObjectOrNull
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.asStringOrNull
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.bestThumbnailUrl
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.collectObjectsByKey
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.extractContinuationToken
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.extractRunsText
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.extractVideoIdFromTrackRow
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.findFirstObject
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.findFirstObjectInElement
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser.findFirstThumbnailsArray
import com.rexmusic.app.domain.model.LyricLine
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsSource
import com.rexmusic.app.data.lyrics.LrcParser
import com.rexmusic.app.data.lyrics.LyricsSyncValidator
import com.rexmusic.app.domain.model.OnlineAlbumDetail
import com.rexmusic.app.domain.model.OnlineArtistDetail
import com.rexmusic.app.domain.model.OnlineCatalogCard
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeShelf
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlinePlaylistDetail
import com.rexmusic.app.domain.model.OnlineSearchBundle
import com.rexmusic.app.domain.model.OnlineSearchFilter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * YouTube Music InnerTube (`WEB_REMIX`) online feed, search, album, artist,
 * playlist, and watch-radio parsers structured following `sigma67/ytmusicapi` (MIT).
 */
object YouTubeMusicOnlineParser {

    fun searchParamsFor(filter: OnlineSearchFilter): String? = when (filter) {
        OnlineSearchFilter.SONGS -> "EgWKAQIIAWoMEA4QChADEAQQCRAF"
        OnlineSearchFilter.VIDEOS -> "EgWKAQIQAWoMEA4QChADEAQQCRAF"
        OnlineSearchFilter.ARTISTS -> "EgWKAQIgAWoMEA4QChADEAQQCRAF"
        OnlineSearchFilter.ALBUMS -> "EgWKAQIYAWoMEA4QChADEAQQCRAF"
        OnlineSearchFilter.PLAYLISTS -> "Eg-KAQwIABAAGAAgACgBMABqChAEEAMQCRAFEAo="
        OnlineSearchFilter.PODCASTS -> "EgWKAQJQAWoMEA4QChADEAQQCRAF"
        OnlineSearchFilter.EPISODES -> "EgWKAQJIAWoMEA4QChADEAQQCRAF"
        OnlineSearchFilter.PROFILES -> "EgWKAQJYAWoMEA4QChADEAQQCRAF"
        OnlineSearchFilter.AUDIOBOOKS, OnlineSearchFilter.ALL, OnlineSearchFilter.DEVICE_FOLDER -> null
    }

    fun parseSearchSuggestions(root: JsonObject): List<String> {
        val out = LinkedHashSet<String>()
        for (renderer in collectObjectsByKey(root, "searchSuggestionRenderer")) {
            val txt = extractRunsText(renderer["suggestion"]).trim()
            if (txt.isNotBlank()) out.add(txt)
        }
        for (renderer in collectObjectsByKey(root, "historySuggestionRenderer")) {
            val txt = extractRunsText(renderer["suggestion"]).trim()
            if (txt.isNotBlank()) out.add(txt)
        }
        return out.toList().take(10)
    }

    fun parseMixedShelves(root: JsonObject, idPrefix: String = "shelf"): Pair<List<OnlineHomeShelf>, String?> {
        val shelves = mutableListOf<OnlineHomeShelf>()

        for ((idx, shelf) in collectObjectsByKey(root, "musicCarouselShelfRenderer").withIndex()) {
            val header = shelf["header"]?.asObjectOrNull()
                ?.get("musicCarouselShelfBasicHeaderRenderer")?.asObjectOrNull()
            val title = extractRunsText(header?.get("title")).trim()
                .ifBlank { extractRunsText(header?.get("strapline")).trim() }
                .ifBlank { continue }
            val contents = shelf["contents"]?.asArrayOrNull().orEmpty()
            val cards = contents.mapNotNull { el ->
                val obj = el.asObjectOrNull() ?: return@mapNotNull null
                obj["musicTwoRowItemRenderer"]?.asObjectOrNull()?.let { parseTwoRowCard(it) }
                    ?: obj["musicResponsiveListItemRenderer"]?.asObjectOrNull()?.let { row ->
                        parseRichTrack(row)?.let { tr ->
                            OnlineCatalogCard(
                                itemType = OnlineItemType.SONG,
                                title = tr.title,
                                subtitle = buildTrackSubtitle(tr.artist, tr.album, tr.durationMs),
                                artworkUrl = tr.artworkUrl,
                                videoId = tr.videoId,
                                durationMs = tr.durationMs,
                                track = tr
                            )
                        }
                    }
            }
            if (cards.isNotEmpty()) {
                shelves.add(OnlineHomeShelf(id = "${idPrefix}_car_${idx}_${title.hashCode()}", title = title, items = cards))
            }
        }

        if (shelves.isEmpty()) {
            for ((idx, shelf) in collectObjectsByKey(root, "musicShelfRenderer").withIndex()) {
                val title = extractRunsText(shelf["title"]).trim().ifBlank { "Listen Again" }
                val contents = shelf["contents"]?.asArrayOrNull().orEmpty()
                val cards = contents.mapNotNull { el ->
                    val row = el.asObjectOrNull()?.get("musicResponsiveListItemRenderer")?.asObjectOrNull()
                        ?: return@mapNotNull null
                    parseRichTrack(row)?.let { tr ->
                        OnlineCatalogCard(
                            itemType = OnlineItemType.SONG,
                            title = tr.title,
                            subtitle = buildTrackSubtitle(tr.artist, tr.album, tr.durationMs),
                            artworkUrl = tr.artworkUrl,
                            videoId = tr.videoId,
                            durationMs = tr.durationMs,
                            track = tr
                        )
                    }
                }
                if (cards.isNotEmpty()) {
                    shelves.add(OnlineHomeShelf(id = "${idPrefix}_list_${idx}_${title.hashCode()}", title = title, items = cards))
                }
            }
        }

        for ((idx, grid) in collectObjectsByKey(root, "gridRenderer").withIndex()) {
            val headerTitle = extractRunsText(
                grid["header"]?.asObjectOrNull()?.get("gridHeaderRenderer")?.asObjectOrNull()?.get("title")
            ).trim().ifBlank { "Browse Picks" }
            val itemsArr = grid["items"]?.asArrayOrNull().orEmpty()
            val cards = itemsArr.mapNotNull { el ->
                el.asObjectOrNull()?.get("musicTwoRowItemRenderer")?.asObjectOrNull()?.let { parseTwoRowCard(it) }
            }
            if (cards.isNotEmpty()) {
                shelves.add(OnlineHomeShelf(id = "${idPrefix}_grid_${idx}_${headerTitle.hashCode()}", title = headerTitle, items = cards))
            }
        }

        return shelves to extractContinuationToken(root)
    }

    fun parseSearchResults(
        root: JsonObject,
        query: String,
        requestedFilter: OnlineSearchFilter = OnlineSearchFilter.ALL
    ): OnlineSearchBundle {
        var topResult: OnlineCatalogCard? = null
        val songs = LinkedHashMap<String, OnlineCatalogTrack>()
        val videos = LinkedHashMap<String, OnlineCatalogTrack>()
        val podcasts = LinkedHashMap<String, OnlineCatalogCard>()
        val episodes = LinkedHashMap<String, OnlineCatalogTrack>()
        val artists = LinkedHashMap<String, OnlineCatalogCard>()
        val albums = LinkedHashMap<String, OnlineCatalogCard>()
        val playlists = LinkedHashMap<String, OnlineCatalogCard>()
        val profiles = LinkedHashMap<String, OnlineCatalogCard>()

        collectObjectsByKey(root, "musicCardShelfRenderer").firstOrNull()?.let { card ->
            topResult = parseCardShelfTopResult(card)
            topResult?.let { top ->
                when (top.itemType) {
                    OnlineItemType.SONG -> top.track?.let { songs.putIfAbsent(it.videoId, it) }
                    OnlineItemType.VIDEO -> top.track?.let { videos.putIfAbsent(it.videoId, it) }
                    OnlineItemType.EPISODE -> top.track?.let { episodes.putIfAbsent(it.videoId, it) }
                    OnlineItemType.PODCAST -> (top.browseId ?: top.playlistId ?: top.title).let { podcasts.putIfAbsent(it, top) }
                    OnlineItemType.AUDIOBOOK -> Unit
                    OnlineItemType.PROFILE -> (top.browseId ?: top.title).let { profiles.putIfAbsent(it, top) }
                    OnlineItemType.ARTIST -> top.browseId?.let { artists.putIfAbsent(it, top) }
                    OnlineItemType.ALBUM -> (top.browseId ?: top.title).let { albums.putIfAbsent(it, top) }
                    OnlineItemType.PLAYLIST -> (top.browseId ?: top.playlistId ?: top.title).let { playlists.putIfAbsent(it, top) }
                }
            }
            card["contents"]?.asArrayOrNull()?.forEach { child ->
                child.asObjectOrNull()?.get("musicResponsiveListItemRenderer")?.asObjectOrNull()?.let { row ->
                    classifyResponsiveSearchRow(
                        row = row,
                        categoryHint = null,
                        requestedFilter = requestedFilter,
                        songs = songs,
                        videos = videos,
                        podcasts = podcasts,
                        episodes = episodes,
                        artists = artists,
                        albums = albums,
                        playlists = playlists,
                        profiles = profiles
                    )
                }
            }
        }

        for (shelf in collectObjectsByKey(root, "musicShelfRenderer")) {
            val shelfTitle = extractRunsText(shelf["title"]).trim()
            val rows = shelf["contents"]?.asArrayOrNull().orEmpty()
            for (el in rows) {
                val row = el.asObjectOrNull()?.get("musicResponsiveListItemRenderer")?.asObjectOrNull() ?: continue
                classifyResponsiveSearchRow(
                    row = row,
                    categoryHint = shelfTitle,
                    requestedFilter = requestedFilter,
                    songs = songs,
                    videos = videos,
                    podcasts = podcasts,
                    episodes = episodes,
                    artists = artists,
                    albums = albums,
                    playlists = playlists,
                    profiles = profiles
                )
            }
        }

        val songsList = songs.values.toList()
        val videosList = videos.values.toList()
        val podcastsList = podcasts.values.toList()
        val episodesList = episodes.values.toList()
        val artistsList = artists.values.toList()
        val albumsList = albums.values.toList()
        val playlistsList = playlists.values.toList()
        val profilesList = profiles.values.toList()
        val rankedTop = computeBestTopResult(
            query = query,
            fallbackTop = topResult,
            songs = songsList,
            artists = artistsList,
            albums = albumsList,
            playlists = playlistsList,
            videos = videosList,
            podcasts = podcastsList,
            episodes = episodesList,
            profiles = profilesList
        )

        return OnlineSearchBundle(
            query = query,
            topResult = rankedTop,
            songs = songsList,
            videos = videosList,
            podcasts = podcastsList,
            episodes = episodesList,
            artists = artistsList,
            albums = albumsList,
            playlists = playlistsList,
            profiles = profilesList
        )
    }

    /**
     * Ranks the closest matching Artist, Song, Album, or Playlist for `query` so exact/prefix
     * artist queries (e.g. `"wee"` -> `"The Weeknd"`) always surface the best candidate at Top Result.
     */
    fun computeBestTopResult(
        query: String,
        fallbackTop: OnlineCatalogCard? = null,
        songs: List<OnlineCatalogTrack>,
        artists: List<OnlineCatalogCard>,
        albums: List<OnlineCatalogCard>,
        playlists: List<OnlineCatalogCard>,
        videos: List<OnlineCatalogTrack> = emptyList(),
        podcasts: List<OnlineCatalogCard> = emptyList(),
        episodes: List<OnlineCatalogTrack> = emptyList(),
        profiles: List<OnlineCatalogCard> = emptyList(),
        audiobooks: List<OnlineCatalogCard> = emptyList()
    ): OnlineCatalogCard? {
        val normQ = normalizeSearchKey(query)
        if (normQ.isBlank()) {
            return fallbackTop ?: artists.firstOrNull() ?: podcasts.firstOrNull()
                ?: songs.firstOrNull()?.toTopCard() ?: episodes.firstOrNull()?.toTopCard()
        }
        val strippedQ = normQ.removePrefix("the ").trim().ifBlank { normQ }

        fun matchScore(rawTitle: String, typeBoost: Float, listIndex: Int): Float {
            val normT = normalizeSearchKey(rawTitle)
            if (normT.isBlank()) return -1f
            val strippedT = normT.removePrefix("the ").trim().ifBlank { normT }
            val textScore = when {
                normT == normQ || strippedT == strippedQ -> 1.00f
                strippedT.startsWith(strippedQ) || normT.startsWith(normQ) -> {
                    val coverage = (strippedQ.length.toFloat() / strippedT.length.coerceAtLeast(1)).coerceIn(0f, 1f)
                    0.82f + (coverage * 0.14f)
                }
                strippedT.split(' ').any { it.startsWith(strippedQ) } -> 0.72f
                normT.contains(normQ) || strippedT.contains(strippedQ) -> 0.58f
                else -> 0.18f
            }
            val posPenalty = (listIndex.coerceAtMost(10)) * 0.015f
            return textScore + typeBoost - posPenalty
        }

        val candidates = mutableListOf<Pair<OnlineCatalogCard, Float>>()
        artists.forEachIndexed { idx, card ->
            candidates.add(card to matchScore(card.title, typeBoost = 0.24f, listIndex = idx))
        }
        podcasts.forEachIndexed { idx, card ->
            candidates.add(card to matchScore(card.title, typeBoost = 0.14f, listIndex = idx))
        }
        audiobooks.forEachIndexed { idx, card ->
            candidates.add(card to matchScore(card.title, typeBoost = 0.10f, listIndex = idx))
        }
        albums.forEachIndexed { idx, card ->
            candidates.add(card to matchScore(card.title, typeBoost = 0.08f, listIndex = idx))
        }
        songs.forEachIndexed { idx, tr ->
            candidates.add(tr.toTopCard() to matchScore(tr.title, typeBoost = 0.04f, listIndex = idx))
        }
        episodes.forEachIndexed { idx, tr ->
            candidates.add(tr.toTopCard() to matchScore(tr.title, typeBoost = 0.03f, listIndex = idx))
        }
        videos.forEachIndexed { idx, tr ->
            candidates.add(tr.toTopCard() to matchScore(tr.title, typeBoost = 0.02f, listIndex = idx))
        }
        profiles.forEachIndexed { idx, card ->
            candidates.add(card to matchScore(card.title, typeBoost = 0.01f, listIndex = idx))
        }
        playlists.forEachIndexed { idx, card ->
            candidates.add(card to matchScore(card.title, typeBoost = 0.00f, listIndex = idx))
        }
        fallbackTop?.let { fb ->
            val boost = when (fb.itemType) {
                OnlineItemType.ARTIST -> 0.26f
                OnlineItemType.PODCAST -> 0.16f
                OnlineItemType.AUDIOBOOK -> 0.11f
                OnlineItemType.ALBUM -> 0.09f
                OnlineItemType.SONG -> 0.05f
                OnlineItemType.EPISODE -> 0.04f
                OnlineItemType.VIDEO -> 0.03f
                OnlineItemType.PROFILE -> 0.02f
                OnlineItemType.PLAYLIST -> 0.01f
            }
            candidates.add(fb to matchScore(fb.title, typeBoost = boost, listIndex = 0))
        }

        return candidates.maxByOrNull { it.second }?.first ?: fallbackTop
    }

    private fun OnlineCatalogTrack.toTopCard(): OnlineCatalogCard = OnlineCatalogCard(
        itemType = contentType,
        title = title,
        subtitle = buildTrackSubtitle(artist, album, durationMs),
        artworkUrl = artworkUrl,
        videoId = videoId,
        browseId = showBrowseId,
        durationMs = durationMs,
        track = this
    )

    private fun normalizeSearchKey(raw: String): String =
        java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .lowercase()
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun parseLibraryCardsPage(root: JsonObject, expectedType: OnlineItemType): Pair<List<OnlineCatalogCard>, String?> {
        val out = LinkedHashMap<String, OnlineCatalogCard>()
        for (twoRow in collectObjectsByKey(root, "musicTwoRowItemRenderer")) {
            val parsed = parseTwoRowCard(twoRow) ?: continue
            if (parsed.itemType == expectedType) {
                val key = parsed.browseId ?: parsed.videoId ?: parsed.title
                out.putIfAbsent(key, parsed)
            }
        }
        for (row in collectObjectsByKey(root, "musicResponsiveListItemRenderer")) {
            val parsed = when (expectedType) {
                OnlineItemType.ARTIST -> parseArtistRowCard(row)
                OnlineItemType.ALBUM -> parseAlbumRowCard(row)
                OnlineItemType.PLAYLIST -> parsePlaylistRowCard(row)
                else -> null
            } ?: continue
            val key = parsed.browseId ?: parsed.title
            out.putIfAbsent(key, parsed)
        }
        return out.values.toList() to extractContinuationToken(root)
    }

    fun parseAlbumDetail(root: JsonObject, browseId: String): OnlineAlbumDetail? {
        val responsiveHeader = findFirstObject(root, "musicResponsiveHeaderRenderer")
        val legacyHeader = findFirstObject(root, "musicDetailHeaderRenderer")
        val header = responsiveHeader ?: legacyHeader

        val title = header?.let { extractRunsText(it["title"]).trim() }.orEmpty().ifBlank { "Album" }
        val artUrl = extractBestArtworkUrl(header, root["background"], root["microformat"])

        var artistName = ""
        var artistBrowseId: String? = null
        var yearText = ""

        header?.get("straplineTextOne")?.let { strap ->
            artistName = extractRunsText(strap).trim()
            artistBrowseId = findFirstObjectInElement(strap, "browseEndpoint")?.get("browseId")?.asStringOrNull()
        }
        header?.get("subtitle")?.asObjectOrNull()?.get("runs")?.asArrayOrNull()?.forEach { el ->
            val run = el.asObjectOrNull() ?: return@forEach
            val txt = run["text"]?.asStringOrNull()?.trim().orEmpty()
            if (txt.length == 4 && txt.all(Char::isDigit)) {
                yearText = txt
            }
            val bid = run["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
                ?.get("browseId")?.asStringOrNull()
            if (bid?.startsWith("UC") == true && artistName.isBlank()) {
                artistName = txt
                artistBrowseId = bid
            } else if (artistName.isBlank() && txt.isNotBlank() &&
                txt !in setOf("Album", "Single", "EP", "•", "·", "-", ",") &&
                !(txt.length == 4 && txt.all(Char::isDigit))
            ) {
                artistName = txt
            }
        }

        val audioPlaylistId = header?.let { h ->
            findFirstObject(h, "watchEndpoint")?.get("playlistId")?.asStringOrNull()
                ?: findFirstObject(h, "watchPlaylistEndpoint")?.get("playlistId")?.asStringOrNull()
        }

        val parsedTracksRaw = collectObjectsByKey(root, "musicResponsiveListItemRenderer")
            .mapNotNull { row -> parseRichTrack(row, fallbackArtist = artistName, fallbackAlbum = title, fallbackArt = artUrl) }

        if (parsedTracksRaw.isEmpty() && header == null) return null

        val finalArt = artUrl ?: parsedTracksRaw.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
        val finalTracks = parsedTracksRaw.map { tr ->
            if (tr.artworkUrl.isNullOrBlank() && !finalArt.isNullOrBlank()) tr.copy(artworkUrl = finalArt) else tr
        }

        return OnlineAlbumDetail(
            browseId = browseId,
            title = title,
            artist = artistName.ifBlank { "Various Artists" },
            artistBrowseId = artistBrowseId,
            year = yearText,
            artworkUrl = finalArt,
            audioPlaylistId = audioPlaylistId,
            tracks = finalTracks
        )
    }

    internal fun canonicalArtistBrowseId(rawBrowseId: String?): String? {
        val clean = rawBrowseId?.trim()?.takeIf { it.isNotBlank() } ?: return null
        if (clean.startsWith("MPLA")) {
            val stripped = clean.removePrefix("MPLA")
            if (stripped.startsWith("UC")) return stripped
        }
        return clean
    }

    fun parseArtistDetail(
        root: JsonObject,
        channelId: String,
        nameHint: String = ""
    ): OnlineArtistDetail? {
        val canonicalId = canonicalArtistBrowseId(channelId) ?: channelId.trim()
        val header = findFirstObject(root, "musicImmersiveHeaderRenderer")
            ?: findFirstObject(root, "musicVisualHeaderRenderer")
            ?: findFirstObject(root, "musicResponsiveHeaderRenderer")
            ?: findFirstObject(root, "musicDetailHeaderRenderer")

        val microformatTitle = root["microformat"]?.asObjectOrNull()
            ?.get("microformatDataRenderer")?.asObjectOrNull()
            ?.get("title")?.asStringOrNull()?.trim()
            ?.removeSuffix(" - YouTube Music")
            ?.removeSuffix(" - Topic")
            ?.trim()
            .orEmpty()
        val name = header?.let { extractRunsText(it["title"]).trim() }.orEmpty()
            .takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
            ?: microformatTitle.takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
            ?: nameHint.trim().takeIf { it.isNotBlank() && !it.equals("Artist", ignoreCase = true) }
            ?: "Artist"
        val artUrl = extractBestArtworkUrl(header, root["background"], root["microformat"])
        val monthlyAudienceText = header?.let { extractRunsText(it["monthlyListenerCount"]).trim() }.orEmpty()
        val subButtonRenderer = header?.get("subscriptionButton")?.asObjectOrNull()
            ?.let { findFirstObject(it, "subscribeButtonRenderer") }
        val isSubscribed = runCatching {
            subButtonRenderer?.get("subscribed")?.jsonPrimitive?.booleanOrNull
        }.getOrNull() ?: false
        val subChannelId = subButtonRenderer?.get("channelId")?.asStringOrNull()?.trim()
            ?.takeIf { it.startsWith("UC") }
        val resolvedChannelId = canonicalId.takeIf { it.startsWith("UC") } ?: subChannelId ?: canonicalId
        val subsText = subButtonRenderer
            ?.let { extractRunsText(it["longSubscriberCountText"]).ifBlank { extractRunsText(it["subscriberCountText"]) } }
            .orEmpty()
        val descriptionText = header?.let { extractRunsText(it["description"]).trim() }
            ?.takeIf { it.isNotBlank() }
            ?: collectObjectsByKey(root, "musicDescriptionShelfRenderer")
                .firstOrNull()
                ?.let { extractRunsText(it["description"]).trim() }
            .orEmpty()
        val shufflePlaylistId = header?.get("playButton")?.let { findFirstObjectInElement(it, "watchEndpoint") }
            ?.get("playlistId")?.asStringOrNull()
            ?: header?.get("playButton")?.let { findFirstObjectInElement(it, "watchPlaylistEndpoint") }
                ?.get("playlistId")?.asStringOrNull()
        val radioPlaylistId = header?.get("startRadioButton")?.let { findFirstObjectInElement(it, "watchEndpoint") }
            ?.get("playlistId")?.asStringOrNull()
            ?: header?.get("startRadioButton")?.let { findFirstObjectInElement(it, "watchPlaylistEndpoint") }
                ?.get("playlistId")?.asStringOrNull()

        val allShelves = collectObjectsByKey(root, "musicShelfRenderer")
        val topSongsShelf = allShelves.firstOrNull { shelf ->
            val shelfTitle = extractRunsText(shelf["title"]).trim()
            val hasSongRows = shelf["contents"]?.asArrayOrNull()?.any {
                it.asObjectOrNull()?.get("musicResponsiveListItemRenderer") != null
            } == true
            hasSongRows && (shelfTitle.contains("song", ignoreCase = true) || shelfTitle.isBlank())
        } ?: allShelves.firstOrNull { shelf ->
            shelf["contents"]?.asArrayOrNull()?.any {
                it.asObjectOrNull()?.get("musicResponsiveListItemRenderer") != null
            } == true
        } ?: allShelves.firstOrNull()

        val songsBrowseId = topSongsShelf?.let {
            findFirstObjectInElement(it["title"] ?: it["bottomEndpoint"] ?: it, "browseEndpoint")
                ?.get("browseId")?.asStringOrNull()
                ?: findFirstObjectInElement(it["bottomEndpoint"] ?: it, "browseEndpoint")
                    ?.get("browseId")?.asStringOrNull()
        }
        val topSongs = topSongsShelf?.get("contents")?.asArrayOrNull().orEmpty()
            .mapNotNull { el ->
                el.asObjectOrNull()?.get("musicResponsiveListItemRenderer")?.asObjectOrNull()?.let { row ->
                    parseRichTrack(row, fallbackArtist = name)
                }
            }

        var albumsBrowseId: String? = null
        var albumsParams: String? = null
        var singlesBrowseId: String? = null
        var singlesParams: String? = null
        var featuredBrowseId: String? = null
        var featuredParams: String? = null
        val albumsList = mutableListOf<OnlineCatalogCard>()
        val singlesList = mutableListOf<OnlineCatalogCard>()
        val livePerformancesList = mutableListOf<OnlineCatalogCard>()
        val featuredOnList = mutableListOf<OnlineCatalogCard>()
        val playlistsByArtistList = mutableListOf<OnlineCatalogCard>()
        val videosList = mutableListOf<OnlineCatalogCard>()
        val relatedList = mutableListOf<OnlineCatalogCard>()

        for (carousel in collectObjectsByKey(root, "musicCarouselShelfRenderer")) {
            val carouselHeader = carousel["header"]?.asObjectOrNull()
                ?.get("musicCarouselShelfBasicHeaderRenderer")?.asObjectOrNull()
            val sectionTitle = extractRunsText(carouselHeader?.get("title")).trim()
            val sectionEndpoint = carouselHeader?.let { hdr ->
                findFirstObjectInElement(hdr["moreContentButton"] ?: hdr["title"] ?: hdr, "browseEndpoint")
            }
            val sectionMoreBrowseId = sectionEndpoint?.get("browseId")?.asStringOrNull()
            val sectionMoreParams = sectionEndpoint?.get("params")?.asStringOrNull()
            val cards = carousel["contents"]?.asArrayOrNull().orEmpty().mapNotNull { el ->
                el.asObjectOrNull()?.get("musicTwoRowItemRenderer")?.asObjectOrNull()?.let { parseTwoRowCard(it) }
                    ?: el.asObjectOrNull()?.get("musicResponsiveListItemRenderer")?.asObjectOrNull()?.let { row ->
                        parseRichTrack(row, fallbackArtist = name)?.let { tr ->
                            OnlineCatalogCard(
                                itemType = OnlineItemType.SONG,
                                title = tr.title,
                                subtitle = buildTrackSubtitle(tr.artist, tr.album, tr.durationMs),
                                artworkUrl = tr.artworkUrl,
                                videoId = tr.videoId,
                                durationMs = tr.durationMs,
                                track = tr
                            )
                        }
                    }
            }
            when {
                sectionTitle.contains("single", ignoreCase = true) || sectionTitle.contains("ep", ignoreCase = true) -> {
                    if (singlesBrowseId == null) {
                        singlesBrowseId = sectionMoreBrowseId
                        singlesParams = sectionMoreParams
                    }
                    singlesList.addAll(cards.filter { it.itemType == OnlineItemType.ALBUM || it.itemType == OnlineItemType.PLAYLIST })
                }
                sectionTitle.contains("live", ignoreCase = true) ->
                    livePerformancesList.addAll(cards)
                sectionTitle.contains("featured", ignoreCase = true) ||
                    sectionTitle.contains("appears", ignoreCase = true) -> {
                    if (featuredBrowseId == null) {
                        featuredBrowseId = sectionMoreBrowseId
                        featuredParams = sectionMoreParams
                    }
                    featuredOnList.addAll(cards)
                }
                sectionTitle.contains("playlist", ignoreCase = true) ->
                    playlistsByArtistList.addAll(cards)
                sectionTitle.contains("video", ignoreCase = true) ->
                    videosList.addAll(cards)
                sectionTitle.contains("similar", ignoreCase = true) ||
                    sectionTitle.contains("fans might", ignoreCase = true) ||
                    sectionTitle.contains("related", ignoreCase = true) ->
                    relatedList.addAll(cards.filter { it.itemType == OnlineItemType.ARTIST })
                sectionTitle.contains("album", ignoreCase = true) -> {
                    if (albumsBrowseId == null) {
                        albumsBrowseId = sectionMoreBrowseId
                        albumsParams = sectionMoreParams
                    }
                    albumsList.addAll(cards.filter { it.itemType == OnlineItemType.ALBUM })
                }
                else -> {
                    albumsList.addAll(cards.filter { it.itemType == OnlineItemType.ALBUM })
                    playlistsByArtistList.addAll(cards.filter { it.itemType == OnlineItemType.PLAYLIST })
                    relatedList.addAll(cards.filter { it.itemType == OnlineItemType.ARTIST })
                }
            }
        }

        if (header == null && topSongs.isEmpty() && albumsList.isEmpty() && singlesList.isEmpty() && featuredOnList.isEmpty()) return null
        return OnlineArtistDetail(
            channelId = resolvedChannelId,
            name = name,
            subscribersText = subsText,
            monthlyAudienceText = monthlyAudienceText,
            description = descriptionText,
            artworkUrl = artUrl,
            isSubscribed = isSubscribed,
            topSongs = topSongs,
            songsPlaylistId = songsBrowseId,
            radioPlaylistId = radioPlaylistId,
            shufflePlaylistId = shufflePlaylistId,
            albumsBrowseId = albumsBrowseId,
            albumsParams = albumsParams,
            singlesBrowseId = singlesBrowseId,
            singlesParams = singlesParams,
            featuredBrowseId = featuredBrowseId,
            featuredParams = featuredParams,
            albums = albumsList.distinctBy { it.browseId ?: it.title },
            singles = singlesList.distinctBy { it.browseId ?: it.title },
            livePerformances = livePerformancesList.distinctBy { it.browseId ?: it.videoId ?: it.title },
            featuredOn = featuredOnList.distinctBy { it.browseId ?: it.playlistId ?: it.title },
            playlistsByArtist = playlistsByArtistList.distinctBy { it.browseId ?: it.playlistId ?: it.title },
            videos = videosList.distinctBy { it.videoId ?: it.title },
            relatedArtists = relatedList.distinctBy { it.browseId ?: it.title }
        )
    }

    fun parsePlaylistDetail(root: JsonObject, browseId: String): OnlinePlaylistDetail? {
        val header = findFirstObject(root, "musicEditablePlaylistDetailHeaderRenderer")
            ?.get("header")?.asObjectOrNull()?.get("musicResponsiveHeaderRenderer")?.asObjectOrNull()
            ?: findFirstObject(root, "musicResponsiveHeaderRenderer")
            ?: findFirstObject(root, "musicDetailHeaderRenderer")

        val title = header?.let { extractRunsText(it["title"]).trim() }.orEmpty().ifBlank { "Playlist" }
        val subtitle = header?.let { extractRunsText(it["subtitle"]).trim() }.orEmpty()
        val artUrl = extractBestArtworkUrl(header, root["background"], root["microformat"])
        val tracksRaw = collectObjectsByKey(root, "musicResponsiveListItemRenderer")
            .mapNotNull { parseRichTrack(it, fallbackArt = artUrl) }
        if (header == null && tracksRaw.isEmpty()) return null
        val finalArt = artUrl ?: tracksRaw.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl
        val finalTracks = tracksRaw.map { tr ->
            if (tr.artworkUrl.isNullOrBlank() && !finalArt.isNullOrBlank()) tr.copy(artworkUrl = finalArt) else tr
        }
        return OnlinePlaylistDetail(
            browseId = browseId,
            title = title,
            subtitle = subtitle,
            artworkUrl = finalArt,
            tracks = finalTracks
        )
    }

    private fun extractBestArtworkUrl(vararg nodes: kotlinx.serialization.json.JsonElement?): String? {
        for (node in nodes) {
            val arr = findFirstThumbnailsArray(node) ?: continue
            val url = bestThumbnailUrl(arr)
            if (!url.isNullOrBlank()) return url
        }
        return null
    }

    fun parseWatchPlaylist(root: JsonObject): List<OnlineCatalogTrack> {
        val seen = HashSet<String>()
        val out = mutableListOf<OnlineCatalogTrack>()
        for (item in collectObjectsByKey(root, "playlistPanelVideoRenderer")) {
            val videoId = item["videoId"]?.asStringOrNull()?.takeIf { it.isNotBlank() } ?: continue
            if (!seen.add(videoId)) continue
            val title = extractRunsText(item["title"]).trim().ifBlank { continue }
            val byline = item["longBylineText"] ?: item["shortBylineText"]
            var artist = ""
            var album = ""
            var artistBid: String? = null
            var albumBid: String? = null
            byline?.asObjectOrNull()?.get("runs")?.asArrayOrNull()?.forEach { runEl ->
                val run = runEl.asObjectOrNull() ?: return@forEach
                val txt = run["text"]?.asStringOrNull()?.trim().orEmpty()
                if (txt.isBlank() || txt in setOf("•", "·", "-", ",", "&")) return@forEach
                val bid = run["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
                    ?.get("browseId")?.asStringOrNull()
                when {
                    bid?.startsWith("MPREb_") == true -> {
                        if (album.isBlank()) {
                            album = txt
                            albumBid = bid
                        }
                    }
                    bid?.startsWith("UC") == true -> {
                        if (artist.isBlank()) {
                            artist = txt
                            artistBid = bid
                        }
                    }
                }
            }
            if (artist.isBlank()) {
                artist = extractRunsText(item["shortBylineText"])
                    .substringBefore(" • ").trim()
                    .ifBlank { "Unknown Artist" }
            }
            val durationMs = YouTubeMusicInnerTubeParser.parseDurationTextToMs(extractRunsText(item["lengthText"]))
            val artwork = bestThumbnailUrl(item["thumbnail"]?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull())
            out.add(
                OnlineCatalogTrack(
                    videoId = videoId,
                    title = title,
                    artist = artist,
                    album = album,
                    artistBrowseId = artistBid,
                    albumBrowseId = albumBid,
                    durationMs = durationMs,
                    artworkUrl = artwork
                )
            )
        }
        return out
    }

    internal fun parseRichTrack(
        row: JsonObject,
        fallbackArtist: String = "",
        fallbackAlbum: String = "",
        fallbackArt: String? = null
    ): OnlineCatalogTrack? {
        val base = YouTubeMusicInnerTubeParser.parseTrackFromResponsiveListItem(row) ?: return null
        var artistBrowseId: String? = null
        var albumBrowseId: String? = null

        val flexCols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        for (i in 1 until flexCols.size) {
            val col = flexCols[i].asObjectOrNull()
                ?.get("musicResponsiveListItemFlexColumnRenderer")?.asObjectOrNull() ?: continue
            val runs = col["text"]?.asObjectOrNull()?.get("runs")?.asArrayOrNull().orEmpty()
            for (runEl in runs) {
                val bid = runEl.asObjectOrNull()
                    ?.get("navigationEndpoint")?.asObjectOrNull()
                    ?.get("browseEndpoint")?.asObjectOrNull()
                    ?.get("browseId")?.asStringOrNull() ?: continue
                val canonicalBid = canonicalArtistBrowseId(bid) ?: bid
                if (canonicalBid.startsWith("UC") && artistBrowseId == null) artistBrowseId = canonicalBid
                if (bid.startsWith("MPRE") && albumBrowseId == null) albumBrowseId = bid
            }
        }

        val resolvedArtist = base.artist.takeIf { it.isNotBlank() && it != "Unknown Artist" }
            ?: fallbackArtist.ifBlank { "Unknown Artist" }
        val resolvedAlbum = base.album.ifBlank { fallbackAlbum }
        return OnlineCatalogTrack(
            videoId = base.videoId,
            title = base.title,
            artist = resolvedArtist,
            album = resolvedAlbum,
            artistBrowseId = artistBrowseId,
            albumBrowseId = albumBrowseId,
            durationMs = base.durationMs,
            artworkUrl = base.artworkUrl ?: fallbackArt
        )
    }

    private fun parseTwoRowCard(item: JsonObject): OnlineCatalogCard? {
        val title = extractRunsText(item["title"]).trim().ifBlank { return null }
        val subtitle = extractRunsText(item["subtitle"]).trim()
        val artUrl = bestThumbnailUrl(
            item["thumbnailRenderer"]?.asObjectOrNull()
                ?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()
                ?.get("thumbnails")?.asArrayOrNull()
        )
        val navBrowse = item["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
        val rawBid = navBrowse?.get("browseId")?.asStringOrNull()
        val pageType = navBrowse?.get("browseEndpointContextSupportedConfigs")?.asObjectOrNull()
            ?.get("browseEndpointContextMusicConfig")?.asObjectOrNull()
            ?.get("pageType")?.asStringOrNull().orEmpty()

        val watchEndpoint = item["navigationEndpoint"]?.asObjectOrNull()?.get("watchEndpoint")?.asObjectOrNull()
            ?: item["thumbnailOverlay"]?.asObjectOrNull()?.let { findFirstObject(it, "watchEndpoint") }
        val videoId = watchEndpoint?.get("videoId")?.asStringOrNull()
        val playlistId = watchEndpoint?.get("playlistId")?.asStringOrNull()
            ?: item["thumbnailOverlay"]?.asObjectOrNull()?.let { findFirstObject(it, "watchPlaylistEndpoint") }
                ?.get("playlistId")?.asStringOrNull()

        val itemType = when {
            pageType == "MUSIC_PAGE_TYPE_ALBUM" || rawBid?.startsWith("MPRE") == true -> OnlineItemType.ALBUM
            pageType == "MUSIC_PAGE_TYPE_ARTIST" || pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" ||
                rawBid?.startsWith("UC") == true || rawBid?.startsWith("MPLA") == true -> OnlineItemType.ARTIST
            pageType == "MUSIC_PAGE_TYPE_PLAYLIST" ||
                rawBid?.startsWith("VL") == true ||
                rawBid == "LM" -> OnlineItemType.PLAYLIST
            !videoId.isNullOrBlank() -> OnlineItemType.SONG
            !playlistId.isNullOrBlank() -> OnlineItemType.PLAYLIST
            else -> return null
        }
        val browseId = if (itemType == OnlineItemType.ARTIST) {
            canonicalArtistBrowseId(rawBid) ?: rawBid
        } else {
            rawBid
        }

        val trackObj = if (itemType == OnlineItemType.SONG && !videoId.isNullOrBlank()) {
            val cleanArtist = subtitle.substringBefore(" • ").trim().ifBlank { "YouTube Music" }
            OnlineCatalogTrack(
                videoId = videoId,
                title = title,
                artist = cleanArtist,
                artworkUrl = artUrl
            )
        } else null

        return OnlineCatalogCard(
            itemType = itemType,
            title = title,
            subtitle = subtitle,
            artworkUrl = artUrl,
            videoId = videoId,
            browseId = browseId,
            playlistId = playlistId,
            track = trackObj
        )
    }

    private fun parseCardShelfTopResult(card: JsonObject): OnlineCatalogCard? {
        val title = extractRunsText(card["title"]).trim().ifBlank { return null }
        val subtitle = extractRunsText(card["subtitle"]).trim()
        val artUrl = bestThumbnailUrl(
            card["thumbnail"]?.asObjectOrNull()
                ?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()
                ?.get("thumbnails")?.asArrayOrNull()
        )
        val onTap = card["onTap"]?.asObjectOrNull() ?: card["title"]?.let { findFirstObjectInElement(it, "navigationEndpoint") }
        val browseId = card["title"]?.let { findFirstObjectInElement(it, "browseEndpoint") }
            ?.get("browseId")?.asStringOrNull()
            ?: findFirstObject(card, "browseEndpoint")?.get("browseId")?.asStringOrNull()
        val videoId = onTap?.get("watchEndpoint")?.asObjectOrNull()?.get("videoId")?.asStringOrNull()
            ?: findFirstObject(card, "watchEndpoint")?.get("videoId")?.asStringOrNull()

        val lowerSub = subtitle.lowercase()
        val videoType = onTap?.get("watchEndpoint")?.asObjectOrNull()
            ?.get("watchEndpointMusicSupportedConfigs")?.asObjectOrNull()
            ?.get("watchEndpointMusicConfig")?.asObjectOrNull()
            ?.get("musicVideoType")?.asStringOrNull().orEmpty()
        val itemType = when {
            lowerSub.startsWith("podcast") || browseId?.startsWith("MPSP") == true -> OnlineItemType.PODCAST
            lowerSub.startsWith("episode") || videoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" -> OnlineItemType.EPISODE
            lowerSub.startsWith("profile") -> OnlineItemType.PROFILE
            lowerSub.startsWith("video") || videoType == "MUSIC_VIDEO_TYPE_OMV" || videoType == "MUSIC_VIDEO_TYPE_UGC" ->
                OnlineItemType.VIDEO
            lowerSub.startsWith("artist") || browseId?.startsWith("UC") == true -> OnlineItemType.ARTIST
            lowerSub.startsWith("album") || lowerSub.startsWith("ep") || lowerSub.startsWith("single") ||
                browseId?.startsWith("MPRE") == true -> OnlineItemType.ALBUM
            lowerSub.startsWith("playlist") || browseId?.startsWith("VL") == true -> OnlineItemType.PLAYLIST
            !videoId.isNullOrBlank() -> OnlineItemType.SONG
            else -> return null
        }

        val trackObj = if (
            (itemType == OnlineItemType.SONG || itemType == OnlineItemType.VIDEO || itemType == OnlineItemType.EPISODE) &&
            !videoId.isNullOrBlank()
        ) {
            val parsedArtist = card["subtitle"]?.asObjectOrNull()?.get("runs")?.asArrayOrNull()
                ?.drop(2)?.firstOrNull()?.asObjectOrNull()?.get("text")?.asStringOrNull()?.trim()
                ?: subtitle.substringAfter("•", "").substringBefore("•").trim()
                    .ifBlank { if (itemType == OnlineItemType.EPISODE) "Podcast" else "YouTube Music" }
            val showBid = if (itemType == OnlineItemType.EPISODE) {
                card["subtitle"]?.let { findFirstObjectInElement(it, "browseEndpoint") }
                    ?.get("browseId")?.asStringOrNull()?.takeIf { it.startsWith("MPSP") }
            } else null
            OnlineCatalogTrack(
                videoId = videoId,
                title = title,
                artist = parsedArtist,
                artworkUrl = artUrl,
                contentType = itemType,
                showBrowseId = showBid
            )
        } else null

        return OnlineCatalogCard(
            itemType = itemType,
            title = title,
            subtitle = subtitle,
            artworkUrl = artUrl,
            videoId = videoId,
            browseId = browseId,
            track = trackObj
        )
    }

    private fun classifyResponsiveSearchRow(
        row: JsonObject,
        categoryHint: String?,
        requestedFilter: OnlineSearchFilter,
        songs: LinkedHashMap<String, OnlineCatalogTrack>,
        videos: LinkedHashMap<String, OnlineCatalogTrack>,
        podcasts: LinkedHashMap<String, OnlineCatalogCard>,
        episodes: LinkedHashMap<String, OnlineCatalogTrack>,
        artists: LinkedHashMap<String, OnlineCatalogCard>,
        albums: LinkedHashMap<String, OnlineCatalogCard>,
        playlists: LinkedHashMap<String, OnlineCatalogCard>,
        profiles: LinkedHashMap<String, OnlineCatalogCard>
    ) {
        val navBrowse = row["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
        val browseId = navBrowse?.get("browseId")?.asStringOrNull()
        val pageType = navBrowse?.get("browseEndpointContextSupportedConfigs")?.asObjectOrNull()
            ?.get("browseEndpointContextMusicConfig")?.asObjectOrNull()
            ?.get("pageType")?.asStringOrNull().orEmpty()
        val videoId = extractVideoIdFromTrackRow(row)
        val videoType = findFirstObjectInElement(row["overlay"] ?: row, "watchEndpoint")
            ?.get("watchEndpointMusicSupportedConfigs")?.asObjectOrNull()
            ?.get("watchEndpointMusicConfig")?.asObjectOrNull()
            ?.get("musicVideoType")?.asStringOrNull().orEmpty()

        val lowerHint = categoryHint.orEmpty().lowercase()
        when {
            pageType == "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" ||
                browseId?.startsWith("MPSP") == true ||
                "podcast" in lowerHint ||
                requestedFilter == OnlineSearchFilter.PODCASTS -> {
                parsePodcastRowCard(row)?.let { card ->
                    podcasts.putIfAbsent(card.browseId ?: card.title, card)
                }
            }
            pageType == "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" ||
                videoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" ||
                browseId?.startsWith("MPED") == true ||
                "episode" in lowerHint ||
                requestedFilter == OnlineSearchFilter.EPISODES -> {
                parseEpisodeSearchRow(row)?.let { ep ->
                    episodes.putIfAbsent(ep.videoId, ep)
                }
            }
            "profile" in lowerHint ||
                requestedFilter == OnlineSearchFilter.PROFILES -> {
                parseProfileRowCard(row)?.let { card ->
                    profiles.putIfAbsent(card.browseId ?: card.title, card)
                }
            }
            pageType == "MUSIC_PAGE_TYPE_USER_CHANNEL" && requestedFilter == OnlineSearchFilter.ALL -> {
                parseProfileRowCard(row)?.let { card ->
                    profiles.putIfAbsent(card.browseId ?: card.title, card)
                }
            }
            pageType == "MUSIC_PAGE_TYPE_ARTIST" ||
                (browseId?.startsWith("UC") == true && videoId == null) ||
                "artist" in lowerHint -> {
                parseArtistRowCard(row)?.let { card ->
                    val k = card.browseId ?: card.title
                    artists.putIfAbsent(k, card)
                }
            }
            pageType == "MUSIC_PAGE_TYPE_ALBUM" || browseId?.startsWith("MPRE") == true ||
                "album" in lowerHint -> {
                parseAlbumRowCard(row)?.let { card ->
                    val k = card.browseId ?: card.title
                    albums.putIfAbsent(k, card)
                }
            }
            pageType == "MUSIC_PAGE_TYPE_PLAYLIST" || browseId?.startsWith("VL") == true ||
                "playlist" in lowerHint -> {
                parsePlaylistRowCard(row)?.let { card ->
                    val k = card.browseId ?: card.title
                    playlists.putIfAbsent(k, card)
                }
            }
            !videoId.isNullOrBlank() && (
                "video" in lowerHint ||
                    requestedFilter == OnlineSearchFilter.VIDEOS ||
                    videoType == "MUSIC_VIDEO_TYPE_OMV" ||
                    videoType == "MUSIC_VIDEO_TYPE_UGC"
                ) -> {
                parseRichTrack(row)?.let { tr ->
                    videos.putIfAbsent(tr.videoId, tr.copy(contentType = OnlineItemType.VIDEO))
                }
            }
            !videoId.isNullOrBlank() -> {
                parseRichTrack(row)?.let { tr ->
                    songs.putIfAbsent(tr.videoId, tr.copy(contentType = OnlineItemType.SONG))
                }
            }
        }
    }

    private fun parsePodcastRowCard(row: JsonObject): OnlineCatalogCard? {
        val cols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        val title = extractFlexColText(cols, 0).ifBlank { return null }
        val subtitle = extractFlexColText(cols, 1).ifBlank { "Podcast" }
        val rawBid = row["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseId")?.asStringOrNull()
            ?: cols.firstOrNull()?.let { findFirstObjectInElement(it, "browseEndpoint") }?.get("browseId")?.asStringOrNull()
            ?: return null
        val bid = if (rawBid.startsWith("PL")) "MPSP$rawBid" else rawBid
        val art = bestThumbnailUrl(
            row["thumbnail"]?.asObjectOrNull()?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull()
        )
        return OnlineCatalogCard(
            itemType = OnlineItemType.PODCAST,
            title = title,
            subtitle = subtitle,
            artworkUrl = art,
            browseId = bid,
            playlistId = bid.removePrefix("MPSP")
        )
    }

    private fun parseProfileRowCard(row: JsonObject): OnlineCatalogCard? {
        val cols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        val title = extractFlexColText(cols, 0).ifBlank { return null }
        val subtitle = extractFlexColText(cols, 1).ifBlank { "Profile" }
        val rawBid = row["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseId")?.asStringOrNull()
            ?: cols.firstOrNull()?.let { findFirstObjectInElement(it, "browseEndpoint") }?.get("browseId")?.asStringOrNull()
            ?: return null
        val art = bestThumbnailUrl(
            row["thumbnail"]?.asObjectOrNull()?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull()
        )
        return OnlineCatalogCard(
            itemType = OnlineItemType.PROFILE,
            title = title,
            subtitle = subtitle,
            artworkUrl = art,
            browseId = rawBid
        )
    }

    private fun parseEpisodeSearchRow(row: JsonObject): OnlineCatalogTrack? {
        val cols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        val title = extractFlexColText(cols, 0).ifBlank { return null }
        val videoId = extractVideoIdFromTrackRow(row)
            ?: row["playlistItemData"]?.asObjectOrNull()?.get("videoId")?.asStringOrNull()
            ?: return null
        val subRuns = cols.getOrNull(1)?.asObjectOrNull()
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.asObjectOrNull()
            ?.get("text")?.asObjectOrNull()?.get("runs")?.asArrayOrNull().orEmpty()
        var dateText = ""
        var showName = ""
        var showBid: String? = null
        var durationMs = 0L
        for (runEl in subRuns) {
            val run = runEl.asObjectOrNull() ?: continue
            val txt = run["text"]?.asStringOrNull()?.trim().orEmpty()
            if (txt.isBlank() || txt in setOf("•", "·", "-", "Episode")) continue
            val bid = run["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
                ?.get("browseId")?.asStringOrNull()
            val maybeDur = parseHumanOrClockDurationMs(txt)
            if (bid?.startsWith("MPSP") == true || bid?.startsWith("UC") == true) {
                showName = txt
                if (bid.startsWith("MPSP")) showBid = bid
            } else if (maybeDur > 0L && durationMs == 0L && txt.contains(":")) {
                durationMs = maybeDur
            } else if (dateText.isBlank()) {
                dateText = txt
            } else if (showName.isBlank()) {
                showName = txt
            }
        }
        val fixedCols = row["fixedColumns"]?.asArrayOrNull().orEmpty()
        if (durationMs == 0L) {
            for (fc in fixedCols) {
                val fcTxt = fc.asObjectOrNull()?.get("musicResponsiveListItemFixedColumnRenderer")?.asObjectOrNull()
                    ?.get("text")?.let(::extractRunsText).orEmpty()
                val parsed = parseHumanOrClockDurationMs(fcTxt)
                if (parsed > 0L) { durationMs = parsed; break }
            }
        }
        val art = bestThumbnailUrl(
            row["thumbnail"]?.asObjectOrNull()?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull()
        )
        return OnlineCatalogTrack(
            videoId = videoId,
            title = title,
            artist = showName.ifBlank { "Podcast" },
            album = dateText,
            durationMs = durationMs,
            artworkUrl = art,
            contentType = OnlineItemType.EPISODE,
            showBrowseId = showBid,
            releaseDate = dateText
        )
    }

    fun parsePodcastDetail(root: JsonObject, browseId: String): OnlinePlaylistDetail? {
        val header = findFirstObject(root, "musicResponsiveHeaderRenderer")
            ?: findFirstObject(root, "musicDetailHeaderRenderer")
        val title = header?.let { extractRunsText(it["title"]).trim() }.orEmpty().ifBlank { "Podcast" }
        val author = header?.let { extractRunsText(it["straplineTextOne"]).trim() }.orEmpty()
        val description = header?.get("description")?.let { findFirstObjectInElement(it, "musicDescriptionShelfRenderer") }
            ?.let { extractRunsText(it["description"]).trim() }
            .orEmpty()
        val artUrl = extractBestArtworkUrl(header, root["background"], root["microformat"])

        val multiRowEps = collectObjectsByKey(root, "musicMultiRowListItemRenderer").mapNotNull { ep ->
            val epTitle = extractRunsText(ep["title"]).trim().ifBlank { return@mapNotNull null }
            val videoId = ep["onTap"]?.let { findFirstObjectInElement(it, "watchEndpoint") }
                ?.get("videoId")?.asStringOrNull()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val dateText = extractRunsText(ep["subtitle"]).trim()
            val epDesc = extractRunsText(ep["description"]).trim()
            val durText = ep["playbackProgress"]?.let { findFirstObjectInElement(it, "musicPlaybackProgressRenderer") }
                ?.get("durationText")?.let(::extractRunsText).orEmpty()
            val epArt = bestThumbnailUrl(
                ep["thumbnail"]?.asObjectOrNull()?.get("musicThumbnailRenderer")?.asObjectOrNull()
                    ?.get("thumbnail")?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull()
            ) ?: artUrl
            OnlineCatalogTrack(
                videoId = videoId,
                title = epTitle,
                artist = author.ifBlank { title },
                album = dateText,
                durationMs = parseHumanOrClockDurationMs(durText),
                artworkUrl = epArt,
                contentType = OnlineItemType.EPISODE,
                showBrowseId = browseId,
                releaseDate = dateText,
                description = epDesc
            )
        }

        val episodes = multiRowEps.ifEmpty {
            collectObjectsByKey(root, "musicResponsiveListItemRenderer")
                .mapNotNull { parseRichTrack(it, fallbackArtist = author.ifBlank { title }, fallbackArt = artUrl) }
                .map { it.copy(contentType = OnlineItemType.EPISODE, showBrowseId = browseId) }
        }
        if (header == null && episodes.isEmpty()) return null
        val subtitle = buildString {
            if (author.isNotBlank()) append(author)
            if (episodes.isNotEmpty()) {
                if (isNotEmpty()) append(" • ")
                append("${episodes.size} ${if (episodes.size == 1) "episode" else "episodes"}")
            }
        }.ifBlank { "YouTube Music Podcast" }
        val rawPlId = browseId.removePrefix("MPSP").removePrefix("VL")
        return OnlinePlaylistDetail(
            browseId = browseId,
            title = title,
            subtitle = subtitle,
            artworkUrl = artUrl ?: episodes.firstOrNull { !it.artworkUrl.isNullOrBlank() }?.artworkUrl,
            tracks = episodes,
            isEditable = false,
            shareUrl = if (rawPlId.isNotBlank()) "https://music.youtube.com/playlist?list=$rawPlId" else null,
            description = description,
            badgeLabel = "Podcast"
        )
    }

    internal fun parseHumanOrClockDurationMs(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return 0L
        val clock = YouTubeMusicInnerTubeParser.parseDurationTextToMs(trimmed)
        if (clock > 0L) return clock
        var totalSec = 0L
        Regex("""(\d+)\s*(?:hr|hrs|hour|hours)""", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            totalSec += it * 3600L
        }
        Regex("""(\d+)\s*(?:min|mins|minute|minutes)""", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            totalSec += it * 60L
        }
        Regex("""(\d+)\s*(?:sec|secs|second|seconds)""", RegexOption.IGNORE_CASE).find(trimmed)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let {
            totalSec += it
        }
        return totalSec * 1000L
    }

    private fun parseArtistRowCard(row: JsonObject): OnlineCatalogCard? {
        val cols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        val title = extractFlexColText(cols, 0).ifBlank { return null }
        val subtitle = extractFlexColText(cols, 1)
        val rawBid = row["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseId")?.asStringOrNull()
            ?: cols.firstOrNull()?.let { findFirstObjectInElement(it, "browseEndpoint") }?.get("browseId")?.asStringOrNull()
            ?: return null
        val menuChannelBid = row["menu"]?.let { menuEl ->
            collectObjectsByKey(menuEl, "browseEndpoint")
                .mapNotNull { it["browseId"]?.asStringOrNull() }
                .firstOrNull { it.startsWith("UC") }
        }
        val bid = menuChannelBid ?: canonicalArtistBrowseId(rawBid) ?: rawBid
        val art = bestThumbnailUrl(
            row["thumbnail"]?.asObjectOrNull()?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull()
        )
        return OnlineCatalogCard(
            itemType = OnlineItemType.ARTIST,
            title = title,
            subtitle = subtitle,
            artworkUrl = art,
            browseId = bid
        )
    }

    private fun parseAlbumRowCard(row: JsonObject): OnlineCatalogCard? {
        val cols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        val title = extractFlexColText(cols, 0).ifBlank { return null }
        val subtitle = extractFlexColText(cols, 1)
        val bid = row["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseId")?.asStringOrNull() ?: return null
        val art = bestThumbnailUrl(
            row["thumbnail"]?.asObjectOrNull()?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull()
        )
        return OnlineCatalogCard(
            itemType = OnlineItemType.ALBUM,
            title = title,
            subtitle = subtitle,
            artworkUrl = art,
            browseId = bid
        )
    }

    private fun parsePlaylistRowCard(row: JsonObject): OnlineCatalogCard? {
        val cols = row["flexColumns"]?.asArrayOrNull().orEmpty()
        val title = extractFlexColText(cols, 0).ifBlank { return null }
        val subtitle = extractFlexColText(cols, 1)
        val rawBid = row["navigationEndpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
            ?.get("browseId")?.asStringOrNull() ?: return null
        val normalizedBid = if (rawBid.startsWith("PL") || rawBid.startsWith("OLAK") || rawBid.startsWith("RD")) {
            "VL$rawBid"
        } else {
            rawBid
        }
        val art = bestThumbnailUrl(
            row["thumbnail"]?.asObjectOrNull()?.get("musicThumbnailRenderer")?.asObjectOrNull()
                ?.get("thumbnail")?.asObjectOrNull()?.get("thumbnails")?.asArrayOrNull()
        )
        return OnlineCatalogCard(
            itemType = OnlineItemType.PLAYLIST,
            title = title,
            subtitle = subtitle,
            artworkUrl = art,
            browseId = normalizedBid,
            playlistId = rawBid.removePrefix("VL")
        )
    }

    private fun extractFlexColText(
        cols: List<kotlinx.serialization.json.JsonElement>,
        index: Int
    ): String =
        cols.getOrNull(index)?.asObjectOrNull()
            ?.get("musicResponsiveListItemFlexColumnRenderer")?.asObjectOrNull()
            ?.get("text")?.let(::extractRunsText)?.trim().orEmpty()

    fun parseWatchLyricsBrowseId(root: JsonObject): String? {
        val tabs = collectObjectsByKey(root, "tabRenderer")
        for (tab in tabs) {
            val endpoint = tab["endpoint"]?.asObjectOrNull()?.get("browseEndpoint")?.asObjectOrNull()
                ?: continue
            val browseId = endpoint["browseId"]?.asStringOrNull().orEmpty()
            val title = tab["title"]?.asStringOrNull()?.trim().orEmpty()
            val pageType = endpoint["browseEndpointContextSupportedConfigs"]?.asObjectOrNull()
                ?.get("browseEndpointContextMusicConfig")?.asObjectOrNull()
                ?.get("pageType")?.asStringOrNull().orEmpty()
            if (
                browseId.startsWith("MPLYt") ||
                title.equals("Lyrics", ignoreCase = true) ||
                pageType == "MUSIC_PAGE_TYPE_TRACK_LYRICS"
            ) {
                return browseId
            }
        }
        return collectObjectsByKey(root, "browseEndpoint")
            .mapNotNull { it["browseId"]?.asStringOrNull() }
            .firstOrNull { it.startsWith("MPLYt") }
    }

    fun parseBrowseLyrics(
        root: JsonObject,
        trackKey: String,
        fallbackDurationMs: Long
    ): LyricsDocument? {
        // 1. Timed / synced lyrics (`timedLyricsModel` / `timedLyricsData`)
        val timedEntries = mutableListOf<Triple<Long, Long, String>>()
        val lyricsDataObj = findFirstObject(root, "timedLyricsModel")
            ?.get("lyricsData")?.asObjectOrNull()
            ?: findFirstObject(root, "lyricsData")

        val timedArrays = listOfNotNull(
            lyricsDataObj?.get("timedLyrics")?.asArrayOrNull(),
            lyricsDataObj?.get("timedLyricsData")?.asArrayOrNull()
        ).firstOrNull()

        if (timedArrays != null) {
            for (el in timedArrays) {
                val obj = el.asObjectOrNull() ?: continue
                val lineText = obj["lyricLine"]?.asStringOrNull()?.trim()
                    ?.ifBlank { extractRunsText(obj["text"]).trim() }
                    ?: extractRunsText(obj["text"]).trim()
                val cue = obj["cueRange"]?.asObjectOrNull()
                val startMs = cue?.get("startTimeMilliseconds")?.asStringOrNull()?.toLongOrNull()
                    ?: obj["startTimeMilliseconds"]?.asStringOrNull()?.toLongOrNull()
                    ?: continue
                val endMs = cue?.get("endTimeMilliseconds")?.asStringOrNull()?.toLongOrNull()
                    ?: obj["endTimeMilliseconds"]?.asStringOrNull()?.toLongOrNull()
                    ?: (startMs + 3000L)
                timedEntries.add(Triple(startMs.coerceAtLeast(0L), endMs.coerceAtLeast(startMs + 200L), lineText))
            }
        } else {
            for (obj in collectObjectsByKey(root, "lyricLine")) {
                val lineText = obj["lyricLine"]?.asStringOrNull()?.trim().orEmpty()
                val cue = obj["cueRange"]?.asObjectOrNull()
                val startMs = cue?.get("startTimeMilliseconds")?.asStringOrNull()?.toLongOrNull()
                    ?: obj["startTimeMilliseconds"]?.asStringOrNull()?.toLongOrNull()
                    ?: continue
                val endMs = cue?.get("endTimeMilliseconds")?.asStringOrNull()?.toLongOrNull()
                    ?: obj["endTimeMilliseconds"]?.asStringOrNull()?.toLongOrNull()
                    ?: (startMs + 3000L)
                timedEntries.add(Triple(startMs.coerceAtLeast(0L), endMs.coerceAtLeast(startMs + 200L), lineText))
            }
        }

        val cleanedTimed = timedEntries
            .filter { it.third.isNotBlank() }
            .sortedBy { it.first }
        if (cleanedTimed.isNotEmpty()) {
            val rawLrc = buildString {
                cleanedTimed.forEach { (startMs, _, text) ->
                    val mins = startMs / 60_000L
                    val secs = (startMs % 60_000L) / 1000L
                    val centis = (startMs % 1000L) / 10L
                    append("[%02d:%02d.%02d]%s\n".format(mins, secs, centis, text))
                }
            }
            val parsed = LrcParser.parse(
                rawLrc = rawLrc,
                trackKey = trackKey,
                source = LyricsSource.YOUTUBE_MUSIC,
                fallbackDurationMs = fallbackDurationMs
            )
            // Validate YT Music timestamps; downgrade corrupt or out-of-sync feeds cleanly to unsynced plain lyrics
            return if (LyricsSyncValidator.isVerifiedSynced(parsed, fallbackDurationMs)) {
                parsed
            } else {
                parsed.copy(
                    synced = false,
                    lines = emptyList(),
                    isWordTimingEstimated = true
                )
            }
        }

        // 2. Unsynced plain lyrics (`musicDescriptionShelfRenderer`)
        for (shelf in collectObjectsByKey(root, "musicDescriptionShelfRenderer")) {
            val text = extractRunsText(shelf["description"]).trim()
            if (text.isNotBlank() && text.length >= 12) {
                return LyricsDocument(
                    trackKey = trackKey,
                    source = LyricsSource.YOUTUBE_MUSIC,
                    synced = false,
                    plainLyrics = text,
                    lines = emptyList(),
                    isWordTimingEstimated = true
                )
            }
        }
        return null
    }

    private fun buildTrackSubtitle(artist: String, album: String, durationMs: Long): String = buildString {
        append(artist)
        if (album.isNotBlank()) append(" • $album")
        if (durationMs > 0L) {
            val sec = durationMs / 1000L
            append(" • ${sec / 60L}:${"%02d".format(sec % 60L)}")
        }
    }
}
