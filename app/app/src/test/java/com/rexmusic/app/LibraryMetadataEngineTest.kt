package com.rexmusic.app

import com.rexmusic.app.data.media.DeezerArtistArtworkService
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.GenreTrackSortMode
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.ui.viewmodel.LibrarySearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryMetadataEngineTest {

    @Test
    fun extractPrimaryArtistPreservesKnownCommaNamesAndStripsCollaborations() {
        assertEquals("The Weeknd", LibraryMetadataEngine.extractPrimaryArtist("The Weeknd, Playboi Carti"))
        assertEquals("The Weeknd", LibraryMetadataEngine.extractPrimaryArtist("The Weeknd, Anitta"))
        assertEquals("The Weeknd", LibraryMetadataEngine.extractPrimaryArtist("The Weeknd feat. Lana Del Rey"))
        assertEquals("Kanye West", LibraryMetadataEngine.extractPrimaryArtist("Kanye West, Dwele"))
        assertEquals("Tyler, The Creator", LibraryMetadataEngine.extractPrimaryArtist("Tyler, The Creator"))
        assertEquals("Tyler, The Creator", LibraryMetadataEngine.extractPrimaryArtist("Tyler, The Creator, Kali Uchis"))
        assertEquals("Don Toliver", LibraryMetadataEngine.extractPrimaryArtist("Any Artist", "Don Toliver"))
    }

    @Test
    fun artistsGroupingPreventsDuplicatesWhileArtistDetailIncludesFeaturesAndCollaborations() {
        val sampleTracks = listOf(
            Track(
                id = 1L,
                contentUri = "u1",
                title = "Cry For Me",
                artist = "The Weeknd",
                album = "Hurry Up Tomorrow",
                trackNumber = 1,
                artworkUri = "art_weeknd"
            ),
            Track(
                id = 2L,
                contentUri = "u2",
                title = "Timeless (feat. Playboi Carti)",
                artist = "The Weeknd, Playboi Carti",
                album = "Hurry Up Tomorrow",
                trackNumber = 3,
                artworkUri = "art_weeknd"
            ),
            Track(
                id = 3L,
                contentUri = "u3",
                title = "São Paulo (feat. Anitta)",
                artist = "The Weeknd, Anitta",
                album = "Hurry Up Tomorrow",
                trackNumber = 2,
                artworkUri = "art_weeknd"
            ),
            Track(
                id = 4L,
                contentUri = "u4",
                title = "FE!N (feat. Playboi Carti)",
                artist = "Travis Scott, Playboi Carti",
                album = "UTOPIA",
                trackNumber = 8
            ),
            Track(
                id = 5L,
                contentUri = "u5",
                title = "EVIL J0RDAN",
                artist = "Playboi Carti",
                album = "I AM MUSIC",
                trackNumber = 1
            )
        )

        val artists = LibraryMetadataEngine.buildArtists(sampleTracks)
        // Must have exactly 3 Main Artists (NO duplicate "The Weeknd, Playboi Carti" or "The Weeknd, Anitta")
        assertEquals(listOf("Playboi Carti", "The Weeknd", "Travis Scott"), artists.map { it.artist })

        // Clicking Playboi Carti includes solo song + BOTH collaborations (The Weeknd & Travis Scott)
        val cartiTracks = LibraryMetadataEngine.tracksForArtist(sampleTracks, "Playboi Carti")
        assertEquals(3, cartiTracks.size)
        assertTrue(cartiTracks.any { it.title == "EVIL J0RDAN" })
        assertTrue(cartiTracks.any { it.title.startsWith("Timeless") })
        assertTrue(cartiTracks.any { it.title.startsWith("FE!N") })

        // Clicking The Weeknd includes all 3 songs of Hurry Up Tomorrow
        val weekndTracks = LibraryMetadataEngine.tracksForArtist(sampleTracks, "The Weeknd")
        assertEquals(3, weekndTracks.size)
    }

    @Test
    fun albumConsolidationUnifiesCollaborationsAndOrdersTracksByDiscAndTrackNumber() {
        val t1 = Track(id = 1L, contentUri = "a1", title = "Song C", artist = "The Weeknd, Playboi Carti", album = "Hurry Up Tomorrow", trackNumber = 3, discNumber = 1)
        val t2 = Track(id = 2L, contentUri = "a2", title = "Song A", artist = "The Weeknd", album = "Hurry Up Tomorrow", trackNumber = 1, discNumber = 1)
        val t3 = Track(id = 3L, contentUri = "a3", title = "Song B", artist = "The Weeknd, Anitta", album = "Hurry Up Tomorrow", trackNumber = 2, discNumber = 1)
        val t4 = Track(id = 4L, contentUri = "a4", title = "Bonus Disc Track", artist = "The Weeknd", album = "Hurry Up Tomorrow", trackNumber = 1, discNumber = 2)

        val albums = LibraryMetadataEngine.buildAlbums(listOf(t1, t2, t3, t4))
        assertEquals(1, albums.size)
        assertEquals("Hurry Up Tomorrow", albums[0].album)
        assertEquals("The Weeknd", albums[0].artist)
        assertEquals(4, albums[0].trackCount)

        val ordered = LibraryMetadataEngine.tracksForAlbum(listOf(t1, t4, t2, t3), "Hurry Up Tomorrow", "The Weeknd")
        assertEquals(listOf("Song A", "Song B", "Song C", "Bonus Disc Track"), ordered.map { it.title })
    }

    @Test
    fun canonicalTrackIdentityDeduplicatesAcrossCollaboratorTagVariants() {
        val existing = Track(
            id = 99L,
            contentUri = "content://existing",
            title = "Flashing Lights",
            artist = "Kanye West, Dwele",
            album = "Graduation",
            durationMs = 237_500L
        )
        assertTrue(LibraryMetadataEngine.isSameTrackMetadata("Flashing Lights (feat. Dwele)", "Kanye West", 238_000L, existing))
        assertFalse(LibraryMetadataEngine.isSameTrackMetadata("Stronger", "Kanye West", 312_000L, existing))
    }

    @Test
    fun deezerArtistParserMatchesExactArtistPrefersPictureXlAndSkipsEmptyHash() {
        val sampleJson = """
            {
              "data": [
                {
                  "id": 1001,
                  "name": "Don Toliver Tribute",
                  "picture_xl": "https://cdn-images.dzcdn.net/images/artist//1000x1000-000000-80-0-0.jpg",
                  "picture_big": "https://cdn-images.dzcdn.net/images/artist//500x500-000000-80-0-0.jpg"
                },
                {
                  "id": 2724962,
                  "name": "Don Toliver",
                  "picture": "https://api.deezer.com/artist/2724962/image",
                  "picture_medium": "https://cdn-images.dzcdn.net/images/artist/abc123/250x250-000000-80-0-0.jpg",
                  "picture_big": "https://cdn-images.dzcdn.net/images/artist/abc123/500x500-000000-80-0-0.jpg",
                  "picture_xl": "https://cdn-images.dzcdn.net/images/artist/abc123/1000x1000-000000-80-0-0.jpg"
                }
              ]
            }
        """.trimIndent()

        val result = DeezerArtistArtworkService.parseBestDeezerArtist(sampleJson, "Don Toliver")
        assertEquals(2724962L, result?.deezerArtistId)
        assertEquals("https://cdn-images.dzcdn.net/images/artist/abc123/1000x1000-000000-80-0-0.jpg", result?.imageUrl)
    }

    @Test
    fun multiGenreFilteringAndSortModesOrderAndInterleaveTracksAccurately() {
        val e1 = Track(id = 1L, contentUri = "e1", title = "Strobe", artist = "deadmau5", album = "For Lack of a Better Name", genre = "Electronic", dateAddedSec = 100L)
        val e2 = Track(id = 2L, contentUri = "e2", title = "Bangarang", artist = "Skrillex", album = "Bangarang EP", genre = "Electronic", dateAddedSec = 300L)
        val p1 = Track(id = 3L, contentUri = "p1", title = "Blinding Lights", artist = "The Weeknd", album = "After Hours", genre = "Pop", dateAddedSec = 500L)
        val p2 = Track(id = 4L, contentUri = "p2", title = "As It Was", artist = "Harry Styles", album = "Harry's House", genre = "Pop", dateAddedSec = 200L)
        val r1 = Track(id = 5L, contentUri = "r1", title = "HUMBLE.", artist = "Kendrick Lamar", album = "DAMN.", genre = "Hip-Hop", dateAddedSec = 400L)
        val all = listOf(e1, e2, p1, p2, r1)

        // Selected order ["Electronic", "Pop"] excludes Hip-Hop & groups Electronic (by artist) before Pop (by artist)
        val selectedOrder = LibraryMetadataEngine.filterAndSortTracksByGenres(
            tracks = all,
            selectedGenres = listOf("Electronic", "Pop"),
            sortMode = GenreTrackSortMode.SELECTED_ORDER
        )
        assertEquals(listOf("Strobe", "Bangarang", "As It Was", "Blinding Lights"), selectedOrder.map { it.title })

        // Mix / Interleave alternates Electronic -> Pop -> Electronic -> Pop
        val interleaved = LibraryMetadataEngine.filterAndSortTracksByGenres(
            tracks = all,
            selectedGenres = listOf("Electronic", "Pop"),
            sortMode = GenreTrackSortMode.INTERLEAVE
        )
        assertEquals(listOf("Bangarang", "As It Was", "Strobe", "Blinding Lights"), interleaved.map { it.title })

        // Title A-Z across both selected genres
        val alpha = LibraryMetadataEngine.filterAndSortTracksByGenres(
            tracks = all,
            selectedGenres = listOf("Electronic", "Pop"),
            sortMode = GenreTrackSortMode.TITLE_ASC
        )
        assertEquals(listOf("As It Was", "Bangarang", "Blinding Lights", "Strobe"), alpha.map { it.title })

        // Deselecting Electronic leaves only Pop
        val afterDeselect = LibraryMetadataEngine.filterAndSortTracksByGenres(
            tracks = all,
            selectedGenres = listOf("Pop"),
            sortMode = GenreTrackSortMode.SELECTED_ORDER
        )
        assertEquals(listOf("As It Was", "Blinding Lights"), afterDeselect.map { it.title })
    }

    @Test
    fun unifiedSearchMatchesArtistsAlbumsPlaylistsAndSongs() {
        val t1 = Track(id = 1L, contentUri = "u1", title = "Blinding Lights", artist = "The Weeknd", album = "After Hours", trackNumber = 9)
        val t2 = Track(id = 2L, contentUri = "u2", title = "Timeless", artist = "The Weeknd, Playboi Carti", album = "Hurry Up Tomorrow", trackNumber = 1)
        val t3 = Track(id = 3L, contentUri = "u3", title = "Instant Destiny", artist = "Tame Impala", album = "The Slow Rush", trackNumber = 2)
        val tracks = listOf(t1, t2, t3)
        val artists = LibraryMetadataEngine.buildArtists(tracks)
        val albums = LibraryMetadataEngine.buildAlbums(tracks)
        val playlists = listOf(
            Playlist(id = 10L, name = "Late Night Synth", description = "After Hours vibes", trackCount = 12),
            Playlist(id = 11L, name = "Morning Focus", description = "Instrumental", trackCount = 8)
        )

        val weekndSearch = LibrarySearchEngine.search("weeknd", artists, albums, playlists, listOf(t1, t2))
        assertEquals(listOf("The Weeknd"), weekndSearch.artists.map { it.artist })
        assertEquals(listOf("After Hours", "Hurry Up Tomorrow"), weekndSearch.albums.map { it.album })
        assertEquals(2, weekndSearch.tracks.size)
        assertTrue(weekndSearch.playlists.isEmpty())

        val slowRushSearch = LibrarySearchEngine.search("slow rush", artists, albums, playlists, emptyList())
        assertTrue(slowRushSearch.artists.isEmpty())
        assertEquals(listOf("The Slow Rush"), slowRushSearch.albums.map { it.album })

        val playlistSearch = LibrarySearchEngine.search("synth", artists, albums, playlists, emptyList())
        assertEquals(listOf("Late Night Synth"), playlistSearch.playlists.map { it.name })
    }

    @Test
    fun playerArtistResolutionResolvesPrimaryAndCollaborationStrings() {
        val tracks = listOf(
            Track(id = 1L, contentUri = "u1", title = "Timeless", artist = "The Weeknd, Playboi Carti", album = "Hurry Up Tomorrow", artworkUri = "art_w"),
            Track(id = 2L, contentUri = "u2", title = "EARFQUAKE", artist = "Tyler, The Creator, Kali Uchis", album = "IGOR", artworkUri = "art_t"),
            Track(id = 3L, contentUri = "u3", title = "Starboy", artist = "The Weeknd", album = "Starboy", artworkUri = "art_s")
        )
        val artists = LibraryMetadataEngine.buildArtists(tracks)

        val resolvedCollab = LibrarySearchEngine.resolveArtistSummary(
            rawArtist = "The Weeknd, Playboi Carti",
            artists = artists,
            tracks = tracks
        )
        assertEquals("The Weeknd", resolvedCollab?.artist)

        val resolvedCommaArtist = LibrarySearchEngine.resolveArtistSummary(
            rawArtist = "Tyler, The Creator, Kali Uchis",
            artists = artists,
            tracks = tracks
        )
        assertEquals("Tyler, The Creator", resolvedCommaArtist?.artist)

        val blanks = LibrarySearchEngine.resolveArtistSummary("", artists = artists, tracks = tracks)
        assertEquals(null, blanks)
    }

    @Test
    fun unifiedEngineDeduplicatesRecentAndLibraryTracksAlbumsArtistsAndPlaylists() {
        val mediaStoreDup = Track(
            id = 10L,
            contentUri = "content://media/external/audio/media/99",
            title = "Kun Faya Kun (Official Audio)",
            artist = "A.R. Rahman, Javed Ali",
            album = "Rockstar",
            durationMs = 179_800L,
            artworkUri = null,
            folderUri = null,
            lastPlayedAtMs = 5_000L,
            playCount = 4
        )
        val safFlacWinner = Track(
            id = 20L,
            contentUri = "content://com.android.externalstorage.documents/tree/music/kun.flac",
            title = "Kun Faya Kun",
            artist = "AR Rahman",
            album = "Rockstar",
            albumArtist = "A.R. Rahman",
            durationMs = 180_200L,
            mimeType = "audio/flac",
            artworkUri = "content://art/rockstar",
            folderUri = "rexmusic://downloads",
            lastPlayedAtMs = 3_000L,
            playCount = 2,
            isFavorite = true
        )
        val distinctTrack = Track(
            id = 30L,
            contentUri = "content://music/starboy.mp3",
            title = "Starboy",
            artist = "The Weeknd",
            album = "Starboy",
            durationMs = 230_000L,
            artworkUri = "content://art/starboy",
            lastPlayedAtMs = 4_000L
        )

        // Recently Played order puts Kun Faya Kun (#1, 5000ms) -> Starboy (#2, 4000ms), collapsing dup #3 safely
        val dedupedRecent = LibraryMetadataEngine.deduplicateTracks(listOf(mediaStoreDup, distinctTrack, safFlacWinner))
        assertEquals(2, dedupedRecent.size)
        assertEquals(safFlacWinner.id, dedupedRecent[0].id)
        assertEquals("content://art/rockstar", dedupedRecent[0].artworkUri)
        assertEquals(true, dedupedRecent[0].isFavorite)
        assertEquals(4, dedupedRecent[0].playCount)
        assertEquals(5_000L, dedupedRecent[0].lastPlayedAtMs)
        assertEquals(distinctTrack.id, dedupedRecent[1].id)

        // Playlists deduplication merges duplicate Spotify/local names while keeping pinned earliest timestamp
        val dedupedPlaylists = LibraryMetadataEngine.deduplicatePlaylists(
            listOf(
                Playlist(id = 1L, name = "Late Night", isPinned = true, pinnedAtMs = 100L, trackCount = 2),
                Playlist(id = 2L, name = "late night ", spotifyPlaylistId = "sp_ln", isSpotifySynced = true, artworkUri = "https://art", trackCount = 5),
                Playlist(id = 3L, name = "Focus Mix", trackCount = 8)
            )
        )
        assertEquals(2, dedupedPlaylists.size)
        val mergedLn = dedupedPlaylists.first { it.name.equals("Late Night", ignoreCase = true) || it.name.trim().equals("late night", ignoreCase = true) }
        assertTrue(mergedLn.isPinned)
        assertTrue(mergedLn.isSpotifySynced)
        assertEquals(5, mergedLn.trackCount)
    }
}
