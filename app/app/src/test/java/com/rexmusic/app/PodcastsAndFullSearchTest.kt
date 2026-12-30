package com.rexmusic.app

import com.rexmusic.app.data.spotify.SpotifyAudioMatchBridge
import com.rexmusic.app.data.spotify.SpotifyJsonParser
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlineSearchFilter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastsAndFullSearchTest {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Test
    fun searchFilterVisibilityMatchesSource() {
        val sp = OnlineSearchFilter.visibleForSource(isSpotify = true)
        assertTrue(sp.contains(OnlineSearchFilter.PODCASTS))
        assertTrue(sp.contains(OnlineSearchFilter.EPISODES))
        assertTrue(sp.contains(OnlineSearchFilter.AUDIOBOOKS))
        assertFalse(sp.contains(OnlineSearchFilter.VIDEOS))
        assertFalse(sp.contains(OnlineSearchFilter.PROFILES))

        val yt = OnlineSearchFilter.visibleForSource(isSpotify = false)
        assertTrue(yt.contains(OnlineSearchFilter.VIDEOS))
        assertTrue(yt.contains(OnlineSearchFilter.PODCASTS))
        assertTrue(yt.contains(OnlineSearchFilter.EPISODES))
        assertTrue(yt.contains(OnlineSearchFilter.PROFILES))
        assertFalse(yt.contains(OnlineSearchFilter.AUDIOBOOKS))
    }

    @Test
    fun youtubeSearchParamsMatchYtMusicApiSpec() {
        assertEquals("EgWKAQIIAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.SONGS))
        assertEquals("EgWKAQIQAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.VIDEOS))
        assertEquals("EgWKAQIYAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.ALBUMS))
        assertEquals("EgWKAQIgAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.ARTISTS))
        assertEquals("EgWKAQJQAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.PODCASTS))
        assertEquals("EgWKAQJIAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.EPISODES))
        assertEquals("EgWKAQJYAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.PROFILES))
        assertNull(YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.AUDIOBOOKS))
        assertNull(YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.ALL))
    }

    @Test
    fun youtubeParsesPodcastsEpisodesVideosAndProfiles() {
        val raw = """
        {
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Podcasts" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "navigationEndpoint": {
                                  "browseEndpoint": {
                                    "browseId": "MPSPPL12345",
                                    "browseEndpointContextSupportedConfigs": {
                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE" }
                                    }
                                  }
                                },
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Lex Fridman Podcast" }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Lex Fridman" }] } } }
                                ],
                                "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [{ "url": "https://img/pod.jpg", "width": 400, "height": 400 }] } } }
                              }
                            }]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Episodes" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "overlay": {
                                  "musicItemThumbnailOverlayRenderer": {
                                    "content": {
                                      "musicPlayButtonRenderer": {
                                        "playNavigationEndpoint": {
                                          "watchEndpoint": {
                                            "videoId": "epVid001",
                                            "watchEndpointMusicSupportedConfigs": {
                                              "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_PODCAST_EPISODE" }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  }
                                },
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "#450 AI & Robotics" }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [
                                    { "text": "Mar 10, 2026" },
                                    { "text": " • " },
                                    { "text": "Lex Fridman Podcast", "navigationEndpoint": { "browseEndpoint": { "browseId": "MPSPPL12345" } } }
                                  ] } } }
                                ],
                                "fixedColumns": [
                                  { "musicResponsiveListItemFixedColumnRenderer": { "text": { "runs": [{ "text": "1:24:10" }] } } }
                                ]
                              }
                            }]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Videos" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "overlay": {
                                  "musicItemThumbnailOverlayRenderer": {
                                    "content": {
                                      "musicPlayButtonRenderer": {
                                        "playNavigationEndpoint": {
                                          "watchEndpoint": {
                                            "videoId": "mvVid009",
                                            "watchEndpointMusicSupportedConfigs": {
                                              "watchEndpointMusicConfig": { "musicVideoType": "MUSIC_VIDEO_TYPE_OMV" }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  }
                                },
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Blinding Lights (Official Video)" }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "The Weeknd" }] } } }
                                ]
                              }
                            }]
                          }
                        },
                        {
                          "musicShelfRenderer": {
                            "title": { "runs": [{ "text": "Profiles" }] },
                            "contents": [{
                              "musicResponsiveListItemRenderer": {
                                "navigationEndpoint": {
                                  "browseEndpoint": {
                                    "browseId": "UCprofile77",
                                    "browseEndpointContextSupportedConfigs": {
                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_USER_CHANNEL" }
                                    }
                                  }
                                },
                                "flexColumns": [
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Studio Curator" }] } } },
                                  { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Profile • @curator" }] } } }
                                ]
                              }
                            }]
                          }
                        }
                      ]
                    }
                  }
                }
              }]
            }
          }
        }
        """.trimIndent()
        val bundle = YouTubeMusicOnlineParser.parseSearchResults(json.parseToJsonElement(raw).jsonObject, "Lex Fridman")
        assertEquals(1, bundle.podcasts.size)
        assertEquals(OnlineItemType.PODCAST, bundle.podcasts.first().itemType)
        assertEquals("MPSPPL12345", bundle.podcasts.first().browseId)
        assertEquals(1, bundle.episodes.size)
        assertEquals("epVid001", bundle.episodes.first().videoId)
        assertEquals("MPSPPL12345", bundle.episodes.first().showBrowseId)
        assertEquals(OnlineItemType.EPISODE, bundle.episodes.first().contentType)
        assertEquals(5_050_000L, bundle.episodes.first().durationMs)
        assertEquals(1, bundle.videos.size)
        assertEquals(OnlineItemType.VIDEO, bundle.videos.first().contentType)
        assertEquals(1, bundle.profiles.size)
        assertEquals("UCprofile77", bundle.profiles.first().browseId)
        assertFalse(bundle.isCatalogEmpty)
    }

    @Test
    fun youtubeParsesPodcastDetailWithHumanDurations() {
        val raw = """
        {
          "contents": {
            "twoColumnBrowseResultsRenderer": {
              "tabs": [{
                "tabRenderer": {
                  "content": {
                    "sectionListRenderer": {
                      "contents": [{
                        "musicResponsiveHeaderRenderer": {
                          "title": { "runs": [{ "text": "Think Fast, Talk Smart" }] },
                          "straplineTextOne": { "runs": [{ "text": "Stanford GSB" }] },
                          "description": {
                            "musicDescriptionShelfRenderer": {
                              "description": { "runs": [{ "text": "Communication insights." }] }
                            }
                          }
                        }
                      }]
                    }
                  }
                }
              }],
              "secondaryContents": {
                "sectionListRenderer": {
                  "contents": [{
                    "musicShelfRenderer": {
                      "contents": [{
                        "musicMultiRowListItemRenderer": {
                          "title": { "runs": [{ "text": "Ep 132: Lean Into Failure" }] },
                          "subtitle": { "runs": [{ "text": "Mar 5, 2024" }] },
                          "description": { "runs": [{ "text": "How teams learn." }] },
                          "onTap": { "watchEndpoint": { "videoId": "xAEGaW2my7E" } },
                          "playbackProgress": {
                            "musicPlaybackProgressRenderer": {
                              "durationText": { "runs": [{ "text": "• " }, { "text": "1 hr 12 min" }] }
                            }
                          }
                        }
                      }]
                    }
                  }]
                }
              }
            }
          }
        }
        """.trimIndent()
        val detail = YouTubeMusicOnlineParser.parsePodcastDetail(json.parseToJsonElement(raw).jsonObject, "MPSPPLabc")
        assertNotNull(detail)
        assertEquals("Podcast", detail?.badgeLabel)
        assertEquals("Communication insights.", detail?.description)
        assertEquals(1, detail?.tracks?.size)
        assertEquals("xAEGaW2my7E", detail?.tracks?.first()?.videoId)
        assertEquals(4_320_000L, detail?.tracks?.first()?.durationMs)
    }

    @Test
    fun spotifyJsonParserHandlesShowsEpisodesAudiobooksWithNulls() {
        val showsObj = json.parseToJsonElement(
            """{"items":[null,{"id":"sh1","name":"Waveform","publisher":"Vox","total_episodes":240,"images":null}]}"""
        ).jsonObject
        val shows = SpotifyJsonParser.parseShowsPage(showsObj)
        assertEquals(1, shows.items.size)
        assertEquals("spotify:show:sh1", shows.items.first().browseId)
        assertEquals(OnlineItemType.PODCAST, shows.items.first().itemType)

        val epsObj = json.parseToJsonElement(
            """{"items":[null,{"id":"ep1","name":"Apple Event Recap","duration_ms":3600000,"release_date":"2026-09-12","show":{"id":"sh1","name":"Waveform","images":[{"url":"https://i/sh.jpg"}]}}]}"""
        ).jsonObject
        val eps = SpotifyJsonParser.parseEpisodesPage(epsObj)
        assertEquals(1, eps.items.size)
        val ep = eps.items.first()
        assertEquals("sp_ep:ep1", ep.videoId)
        assertEquals("spotify:show:sh1", ep.showBrowseId)
        assertEquals("ep:ep1", ep.toPlayableStreamTrack().resolvedSpotifyTrackId)
        assertEquals("Spotify Podcast", ep.toPlayableStreamTrack().streamOriginNote)

        val booksObj = json.parseToJsonElement(
            """{"items":[{"id":"ab1","name":"Dune","authors":[{"name":"Frank Herbert"}],"total_chapters":48,"images":null}]}"""
        ).jsonObject
        val books = SpotifyJsonParser.parseAudiobooksPage(booksObj)
        assertEquals(1, books.items.size)
        assertEquals("spotify:audiobook:ab1", books.items.first().browseId)
        assertEquals(OnlineItemType.AUDIOBOOK, books.items.first().itemType)
    }

    @Test
    fun spotifyEpisodeCacheKeyIsIsolatedFromTracks() {
        val epTrack = OnlineCatalogTrack(
            videoId = "sp_ep:abc123",
            title = "Deep Dive on Audio Codecs",
            artist = "Waveform",
            durationMs = 2_700_000L,
            contentType = OnlineItemType.EPISODE
        ).toPlayableStreamTrack()
        val bridge = SpotifyAudioMatchBridge(
            youtubeOnlineRepo = io.mockk.mockk(relaxed = true)
        )
        assertEquals("sp_ep_v5:abc123", bridge.buildCacheKey(epTrack))
        val score = bridge.scoreSpokenWordCandidate(
            epTrack,
            candTitle = "Deep Dive on Audio Codecs (Full Episode)",
            candCreator = "Waveform: The MKBHD Podcast",
            candDurationMs = 2_710_000L
        )
        assertTrue("Expected high episode score, got $score", score >= 0.75f)
    }
}
