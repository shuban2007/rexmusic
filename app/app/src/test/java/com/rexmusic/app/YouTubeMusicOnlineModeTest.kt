package com.rexmusic.app

import android.annotation.SuppressLint
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.net.Uri
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.datasource.DataSpec
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.rexmusic.app.audio.dsp.RexDspAudioProcessor
import com.rexmusic.app.audio.dsp.RexDspEngine
import com.rexmusic.app.audio.playback.OnlineExoPlayerController
import com.rexmusic.app.audio.playback.PlaybackExceptionHandler
import com.rexmusic.app.audio.playback.UnifiedTrackResolver
import com.rexmusic.app.audio.streaming.AudioCandidateDescriptor
import com.rexmusic.app.audio.streaming.OnlineStreamResolver
import com.rexmusic.app.audio.streaming.YoutubeChunkedOkHttpDataSource
import com.rexmusic.app.audio.streaming.YtDlpExtractionResult
import com.rexmusic.app.audio.streaming.YtDlpStreamExtractor
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.preferences.UserPreferencesSnapshot
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.downloader.DownloadRepository
import com.rexmusic.app.data.downloader.OnDeviceAudioAcquirer
import com.rexmusic.app.data.entity.PlayHistoryEntity
import com.rexmusic.app.data.entity.PlaylistEntity
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.entity.YouTubePlaylistEntity
import com.rexmusic.app.data.entity.YouTubeTrackCandidateEntity
import com.rexmusic.app.data.lyrics.LrcParser
import com.rexmusic.app.data.lyrics.LyricsRepository
import com.rexmusic.app.data.lyrics.LyricsSyncValidator
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineParser
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.model.DownloadJob
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsProviderPreference
import com.rexmusic.app.domain.model.LyricsSource
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineItemType
import com.rexmusic.app.domain.model.OnlineSearchFilter
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.PlaybackOriginType
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.ResolvedAudioStream
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSource
import com.rexmusic.app.domain.model.YouTubeTrackCandidate
import com.rexmusic.app.service.MusicPlaybackService
import com.rexmusic.app.ui.screens.computeVinylScrubPositionMs
import com.rexmusic.app.ui.screens.mergeUnifiedArtistTracks
import com.rexmusic.app.ui.screens.normalizeAngleDeltaDeg
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class YouTubeMusicOnlineModeTest {

    private lateinit var context: Context
    private lateinit var prefsRepo: UserPreferencesRepository
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val tempFiles = mutableListOf<File>()

    @Before
    @SuppressLint("RestrictedApi")
    fun setup() {
        ArchTaskExecutor.getInstance().setDelegate(
            object : TaskExecutor() {
                override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
                override fun postToMainThread(runnable: Runnable) = runnable.run()
                override fun isMainThread(): Boolean = true
            }
        )
        context = ApplicationProvider.getApplicationContext()
        prefsRepo = UserPreferencesRepository(context)
    }

    @After
    @SuppressLint("RestrictedApi")
    fun tearDown() {
        runCatching {
            runBlocking {
                prefsRepo.setOnlineModeEnabled(false)
                prefsRepo.setOnlineStreamQuality(OnlineStreamQuality.HIGH_AAC)
                prefsRepo.setLyricsProvider(LyricsProviderPreference.LRCLIB)
                prefsRepo.setDeviceFolderPinned(false, 0L)
                prefsRepo.setShareListeningActivity(true)
            }
        }
        tempFiles.forEach { runCatching { it.delete() } }
        ArchTaskExecutor.getInstance().setDelegate(null)
    }

    @Test
    fun searchParamsMatchYtmusicapiFilters() {
        assertEquals("EgWKAQIIAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.SONGS))
        assertEquals("EgWKAQIgAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.ARTISTS))
        assertEquals("EgWKAQIYAWoMEA4QChADEAQQCRAF", YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.ALBUMS))
        assertEquals(
            "Eg-KAQwIABAAGAAgACgBMABqChAEEAMQCRAFEAo=",
            YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.PLAYLISTS)
        )
        assertNull(YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.ALL))
        assertNull(YouTubeMusicOnlineParser.searchParamsFor(OnlineSearchFilter.DEVICE_FOLDER))
    }

    @Test
    fun parseSearchSuggestionsDeduplicatesAndPreservesOrder() {
        val root = parseJson(
            """
            {
              "contents": [
                {
                  "searchSuggestionsSectionRenderer": {
                    "contents": [
                      { "historySuggestionRenderer": { "suggestion": { "runs": [{"text": "daft punk"}] } } },
                      { "searchSuggestionRenderer": { "suggestion": { "runs": [{"text": "daft punk get lucky"}] } } },
                      { "searchSuggestionRenderer": { "suggestion": { "runs": [{"text": "daft punk"}] } } },
                      { "searchSuggestionRenderer": { "suggestion": { "runs": [{"text": "tame impala"}] } } },
                      { "historySuggestionRenderer": { "suggestion": { "runs": [{"text": "discovery album"}] } } }
                    ]
                  }
                }
              ]
            }
            """.trimIndent()
        )
        val suggestions = YouTubeMusicOnlineParser.parseSearchSuggestions(root)
        assertEquals(
            listOf("daft punk get lucky", "daft punk", "tame impala", "discovery album"),
            suggestions
        )
    }

    @Test
    fun parseSearchResultsExtractsTopResultAndCategorizedEntities() {
        val root = parseJson(
            """
            {
              "contents": {
                "tabbedSearchResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicCardShelfRenderer": {
                                  "title": {
                                    "runs": [
                                      {
                                        "text": "Starboy",
                                        "navigationEndpoint": {
                                          "watchEndpoint": { "videoId": "topVid1" }
                                        }
                                      }
                                    ]
                                  },
                                  "subtitle": {
                                    "runs": [
                                      {"text": "Song"},
                                      {"text": " • "},
                                      {"text": "The Weeknd"}
                                    ]
                                  },
                                  "thumbnail": {
                                    "musicThumbnailRenderer": {
                                      "thumbnail": {
                                        "thumbnails": [
                                          {"url": "https://img.test/starboy.jpg", "width": 544, "height": 544}
                                        ]
                                      }
                                    }
                                  }
                                }
                              },
                              {
                                "musicShelfRenderer": {
                                  "title": { "runs": [{"text": "Songs"}] },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "songVid2" },
                                        "flexColumns": [
                                          {
                                            "musicResponsiveListItemFlexColumnRenderer": {
                                              "text": { "runs": [{"text": "Blinding Lights"}] }
                                            }
                                          },
                                          {
                                            "musicResponsiveListItemFlexColumnRenderer": {
                                              "text": {
                                                "runs": [
                                                  {
                                                    "text": "The Weeknd",
                                                    "navigationEndpoint": {
                                                      "browseEndpoint": { "browseId": "UCweeknd123" }
                                                    }
                                                  },
                                                  {"text": " • "},
                                                  {
                                                    "text": "After Hours",
                                                    "navigationEndpoint": {
                                                      "browseEndpoint": { "browseId": "MPREb_after" }
                                                    }
                                                  },
                                                  {"text": " • "},
                                                  {"text": "3:20"}
                                                ]
                                              }
                                            }
                                          }
                                        ],
                                        "thumbnail": {
                                          "musicThumbnailRenderer": {
                                            "thumbnail": {
                                              "thumbnails": [{"url": "https://img.test/blinding.jpg", "width": 226, "height": 226}]
                                            }
                                          }
                                        }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicShelfRenderer": {
                                  "title": { "runs": [{"text": "Artists"}] },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "navigationEndpoint": {
                                          "browseEndpoint": {
                                            "browseId": "UCartist456",
                                            "browseEndpointContextSupportedConfigs": {
                                              "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                            }
                                          }
                                        },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "The Weeknd"}] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Artist • 110M monthly listeners"}] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicShelfRenderer": {
                                  "title": { "runs": [{"text": "Albums"}] },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "navigationEndpoint": {
                                          "browseEndpoint": {
                                            "browseId": "MPREb_dawn",
                                            "browseEndpointContextSupportedConfigs": {
                                              "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                            }
                                          }
                                        },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Dawn FM"}] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Album • The Weeknd • 2022"}] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicShelfRenderer": {
                                  "title": { "runs": [{"text": "Playlists"}] },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "navigationEndpoint": {
                                          "browseEndpoint": {
                                            "browseId": "VLRDCLAK_synth",
                                            "browseEndpointContextSupportedConfigs": {
                                              "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                            }
                                          }
                                        },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Synthwave Night"}] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "YouTube Music • 40 songs"}] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        )

        val bundle = YouTubeMusicOnlineParser.parseSearchResults(root, "The Weeknd")
        assertNotNull(bundle.topResult)
        assertEquals("Starboy", bundle.topResult?.title)
        assertEquals(OnlineItemType.SONG, bundle.topResult?.itemType)
        assertTrue(bundle.songs.any { it.videoId == "topVid1" })

        val blinding = bundle.songs.firstOrNull { it.videoId == "songVid2" }
        assertNotNull(blinding)
        assertEquals("Blinding Lights", blinding?.title)
        assertEquals("The Weeknd", blinding?.artist)
        assertEquals("After Hours", blinding?.album)
        assertEquals("UCweeknd123", blinding?.artistBrowseId)
        assertEquals("MPREb_after", blinding?.albumBrowseId)
        assertEquals(200_000L, blinding?.durationMs)

        assertEquals(1, bundle.artists.size)
        assertEquals("UCartist456", bundle.artists.first().browseId)
        assertEquals(1, bundle.albums.size)
        assertEquals("Dawn FM", bundle.albums.first().title)
        assertEquals(1, bundle.playlists.size)
        assertEquals("VLRDCLAK_synth", bundle.playlists.first().browseId)
    }

    @Test
    fun parseMixedShelvesExtractsCardsTracksAndContinuation() {
        val root = parseJson(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "continuations": [
                              { "nextContinuationData": { "continuation": "CONT_HOME_2" } }
                            ],
                            "contents": [
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": {
                                    "musicCarouselShelfBasicHeaderRenderer": {
                                      "title": { "runs": [{"text": "Quick picks"}] }
                                    }
                                  },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [{"text": "Random Access Memories"}] },
                                        "subtitle": { "runs": [{"text": "Album • Daft Punk"}] },
                                        "navigationEndpoint": {
                                          "browseEndpoint": {
                                            "browseId": "MPREb_ram",
                                            "browseEndpointContextSupportedConfigs": {
                                              "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                            }
                                          }
                                        },
                                        "thumbnailRenderer": {
                                          "musicThumbnailRenderer": {
                                            "thumbnail": {
                                              "thumbnails": [{"url": "https://img.test/ram.jpg", "width": 544, "height": 544}]
                                            }
                                          }
                                        }
                                      }
                                    },
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "pickVid1" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Instant Crush"}] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Daft Punk"}, {"text": " • "}, {"text": "5:37"}] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        )

        val (shelves, nextToken) = YouTubeMusicOnlineParser.parseMixedShelves(root, idPrefix = "home")
        assertEquals("CONT_HOME_2", nextToken)
        assertEquals(1, shelves.size)
        assertEquals("Quick picks", shelves.first().title)
        assertEquals(2, shelves.first().items.size)
        assertEquals(OnlineItemType.ALBUM, shelves.first().items[0].itemType)
        assertEquals("MPREb_ram", shelves.first().items[0].browseId)
        assertEquals(OnlineItemType.SONG, shelves.first().items[1].itemType)
        assertEquals("pickVid1", shelves.first().items[1].videoId)
    }

    @Test
    fun parseAlbumDetailAndArtistDetailExtractFullMetadata() {
        val albumRoot = parseJson(
            """
            {
              "header": {
                "musicResponsiveHeaderRenderer": {
                  "title": { "runs": [{"text": "Currents"}] },
                  "straplineTextOne": {
                    "runs": [
                      {
                        "text": "Tame Impala",
                        "navigationEndpoint": { "browseEndpoint": { "browseId": "UCtame" } }
                      }
                    ]
                  },
                  "subtitle": { "runs": [{"text": "Album"}, {"text": " • "}, {"text": "2015"}] },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": { "thumbnails": [{"url": "https://img.test/currents.jpg", "width": 544, "height": 544}] }
                    }
                  },
                  "buttons": [
                    {
                      "musicPlayButtonRenderer": {
                        "playNavigationEndpoint": {
                          "watchEndpoint": { "playlistId": "OLAK5uy_currents" }
                        }
                      }
                    }
                  ]
                }
              },
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicShelfRenderer": {
                            "contents": [
                              {
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": { "videoId": "letItHappenVid" },
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Let It Happen"}] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "7:47"}] } } }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        val album = YouTubeMusicOnlineParser.parseAlbumDetail(albumRoot, "MPREb_currents")
        assertNotNull(album)
        assertEquals("Currents", album?.title)
        assertEquals("Tame Impala", album?.artist)
        assertEquals("UCtame", album?.artistBrowseId)
        assertEquals("2015", album?.year)
        assertEquals("OLAK5uy_currents", album?.audioPlaylistId)
        assertEquals(1, album?.tracks?.size)
        assertEquals("Let It Happen", album?.tracks?.first()?.title)
        assertEquals("Tame Impala", album?.tracks?.first()?.artist)
        assertEquals("Currents", album?.tracks?.first()?.album)

        val artistRoot = parseJson(
            """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [{"text": "Tame Impala"}] },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "subscriberCountText": { "runs": [{"text": "3.8M subscribers"}] }
                    }
                  },
                  "thumbnail": {
                    "musicThumbnailRenderer": {
                      "thumbnail": { "thumbnails": [{"url": "https://img.test/tame_art.jpg", "width": 544, "height": 544}] }
                    }
                  }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicShelfRenderer": {
                                  "title": {
                                    "runs": [
                                      {
                                        "text": "Songs",
                                        "navigationEndpoint": { "browseEndpoint": { "browseId": "VLartistTop" } }
                                      }
                                    ]
                                  },
                                  "contents": [
                                    {
                                      "musicResponsiveListItemRenderer": {
                                        "playlistItemData": { "videoId": "lessIKnowVid" },
                                        "flexColumns": [
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "The Less I Know The Better"}] } } },
                                          { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "3:36"}] } } }
                                        ]
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{"text": "Albums"}] } } },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [{"text": "Lonerism"}] },
                                        "subtitle": { "runs": [{"text": "2012"}] },
                                        "navigationEndpoint": {
                                          "browseEndpoint": {
                                            "browseId": "MPREb_lonerism",
                                            "browseEndpointContextSupportedConfigs": {
                                              "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  ]
                                }
                              },
                              {
                                "musicCarouselShelfRenderer": {
                                  "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{"text": "Singles & EPs"}] } } },
                                  "contents": [
                                    {
                                      "musicTwoRowItemRenderer": {
                                        "title": { "runs": [{"text": "Patience"}] },
                                        "subtitle": { "runs": [{"text": "2019"}] },
                                        "navigationEndpoint": {
                                          "browseEndpoint": {
                                            "browseId": "MPREb_patience",
                                            "browseEndpointContextSupportedConfigs": {
                                              "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                            }
                                          }
                                        }
                                      }
                                    }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
            """.trimIndent()
        )

        val artist = YouTubeMusicOnlineParser.parseArtistDetail(artistRoot, "UCtame")
        assertNotNull(artist)
        assertEquals("Tame Impala", artist?.name)
        assertEquals("3.8M subscribers", artist?.subscribersText)
        assertEquals("VLartistTop", artist?.songsPlaylistId)
        assertEquals(1, artist?.topSongs?.size)
        assertEquals("The Less I Know The Better", artist?.topSongs?.first()?.title)
        assertEquals(1, artist?.albums?.size)
        assertEquals("Lonerism", artist?.albums?.first()?.title)
        assertEquals(1, artist?.singles?.size)
        assertEquals("Patience", artist?.singles?.first()?.title)
    }

    @Test
    fun parseWatchPlaylistExtractsQueueAndDeduplicatesVideoIds() {
        val watchRoot = parseJson(
            """
            {
              "contents": {
                "singleColumnMusicWatchNextResultsRenderer": {
                  "tabbedRenderer": {
                    "watchNextTabbedResultsRenderer": {
                      "tabs": [
                        {
                          "tabRenderer": {
                            "content": {
                              "musicQueueRenderer": {
                                "content": {
                                  "playlistPanelRenderer": {
                                    "contents": [
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "rad1",
                                          "title": { "runs": [{"text": "Midnight City"}] },
                                          "longBylineText": {
                                            "runs": [
                                              {"text": "M83", "navigationEndpoint": {"browseEndpoint": {"browseId": "UCm83"}}},
                                              {"text": " • "},
                                              {"text": "Hurry Up, We're Dreaming", "navigationEndpoint": {"browseEndpoint": {"browseId": "MPREb_huwd"}}}
                                            ]
                                          },
                                          "lengthText": { "runs": [{"text": "4:03"}] },
                                          "thumbnail": { "thumbnails": [{"url": "https://img.test/m83.jpg", "width": 544, "height": 544}] }
                                        }
                                      },
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "rad1",
                                          "title": { "runs": [{"text": "Duplicate Skip"}] },
                                          "lengthText": { "runs": [{"text": "4:03"}] }
                                        }
                                      },
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "rad2",
                                          "title": { "runs": [{"text": "Outro"}] },
                                          "shortBylineText": { "runs": [{"text": "M83 • 2011"}] },
                                          "lengthText": { "runs": [{"text": "4:07"}] }
                                        }
                                      }
                                    ]
                                  }
                                }
                              }
                            }
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        val tracks = YouTubeMusicOnlineParser.parseWatchPlaylist(watchRoot)
        assertEquals(2, tracks.size)
        assertEquals("rad1", tracks[0].videoId)
        assertEquals("M83", tracks[0].artist)
        assertEquals("Hurry Up, We're Dreaming", tracks[0].album)
        assertEquals(243_000L, tracks[0].durationMs)
        assertEquals("rad2", tracks[1].videoId)
        assertEquals("M83", tracks[1].artist)
    }

    @Test
    fun streamResolverRanksQualitiesParsesExpiryCachesAndInvalidates() = runTest {
        val candidates = listOf(
            AudioCandidateDescriptor("https://nonprog/opus", "WebM Opus", "audio/webm", 160, isProgressiveHttp = false, isOpusContainer = true, isM4aContainer = false),
            AudioCandidateDescriptor("https://prog/m4a128", "M4A AAC", "audio/mp4", 128, isProgressiveHttp = true, isOpusContainer = false, isM4aContainer = true, itag = 140),
            AudioCandidateDescriptor("https://prog/m4a256", "M4A AAC", "audio/mp4", 256, isProgressiveHttp = true, isOpusContainer = false, isM4aContainer = true, itag = 141),
            AudioCandidateDescriptor("https://prog/opus48", "WebM Opus", "audio/webm", 64, isProgressiveHttp = true, isOpusContainer = true, isM4aContainer = false, itag = 250),
            AudioCandidateDescriptor("https://prog/opus160", "WebM Opus", "audio/webm", 160, isProgressiveHttp = true, isOpusContainer = true, isM4aContainer = false, itag = 251),
            AudioCandidateDescriptor("https://prog/opus256", "WebM Opus", "audio/webm", 256, isProgressiveHttp = true, isOpusContainer = true, isM4aContainer = false, itag = 774)
        )

        val highAacRanked = OnlineStreamResolver.rankAudioCandidates(candidates, OnlineStreamQuality.HIGH_AAC)
        assertEquals("https://prog/m4a256", highAacRanked.first().url)

        val highOpusRanked = OnlineStreamResolver.rankAudioCandidates(candidates, OnlineStreamQuality.HIGH_OPUS)
        assertEquals("https://prog/opus256", highOpusRanked.first().url)

        val mediumRanked = OnlineStreamResolver.rankAudioCandidates(candidates, OnlineStreamQuality.MEDIUM)
        assertEquals("https://prog/m4a128", mediumRanked.first().url)

        val lowRanked = OnlineStreamResolver.rankAudioCandidates(candidates, OnlineStreamQuality.LOW)
        assertEquals("https://prog/opus48", lowRanked.first().url)

        assertEquals(
            1_800_000_000_000L,
            OnlineStreamResolver.extractUrlExpireMs("https://rr1.googlevideo.com/videoplayback?itag=251&expire=1800000000")
        )
        assertNull(OnlineStreamResolver.extractUrlExpireMs("https://rr1.googlevideo.com/videoplayback?expire=100"))

        val expiringSoon = ResolvedAudioStream(
            videoId = "v1",
            url = "https://stream/1",
            mimeType = "audio/webm",
            bitrateKbps = 128,
            qualityLabel = "WebM Opus 128 kbps",
            resolvedAtMs = 1_000_000L,
            expiresAtMs = 2_000_000L
        )
        assertFalse(expiringSoon.isExpired(nowMs = 1_879_000L))
        assertTrue(expiringSoon.isExpired(nowMs = 1_880_000L))

        val resolver = OnlineStreamResolver(noOpYtDlpExtractor())
        val extractCount = AtomicInteger(0)
        resolver.extractorOverride = { videoId, _ ->
            val n = extractCount.incrementAndGet()
            ResolvedAudioStream(
                videoId = videoId,
                url = "https://stream/$videoId/$n",
                mimeType = "audio/webm",
                bitrateKbps = 160,
                qualityLabel = "WebM Opus 160 kbps",
                resolvedAtMs = System.currentTimeMillis(),
                expiresAtMs = System.currentTimeMillis() + 3_600_000L
            )
        }

        val first = resolver.resolveAudioStream("vidCache1", OnlineStreamQuality.HIGH_OPUS).getOrThrow()
        val second = resolver.resolveAudioStream("vidCache1", OnlineStreamQuality.HIGH_OPUS).getOrThrow()
        assertEquals(first.url, second.url)
        assertEquals(1, extractCount.get())

        resolver.invalidateStream("vidCache1")
        val third = resolver.resolveAudioStream("vidCache1", OnlineStreamQuality.HIGH_OPUS).getOrThrow()
        assertEquals("https://stream/vidCache1/2", third.url)
        assertEquals(2, extractCount.get())
    }

    @Test
    fun trackOriginBadgesRoomFkSafetyUnifiedResolverAndOnlinePreferencesWork() = runTest {
        val onlineTrack = OnlineCatalogTrack(
            videoId = "ytVid99",
            title = "Genesis",
            artist = "Justice",
            album = "Cross"
        ).toPlayableStreamTrack()

        assertTrue(onlineTrack.id < 0L)
        assertTrue(onlineTrack.isOnlineStream)
        assertFalse(onlineTrack.isDownloadedFile)
        assertEquals("ytVid99", onlineTrack.resolvedYoutubeVideoId)
        assertEquals("Streaming Online", onlineTrack.shortOriginBadgeLabel())

        val downloadedTrack = Track(
            id = 5L,
            contentUri = "content://downloads/5",
            title = "Local Lossless",
            artist = "Artist",
            album = "Single",
            folderName = "RexMusic",
            mimeType = "audio/flac",
            sourceType = TrackSource.DOWNLOADED
        )
        assertTrue(downloadedTrack.isDownloadedFile)
        assertEquals("Downloaded", downloadedTrack.shortOriginBadgeLabel())

        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()

        try {
            // Verify Room PlayHistory FK rejects unguarded negative synthetic IDs (why RexPlaybackManager guards id > 0L)
            var fkRejectedNegative = false
            try {
                database.trackDao().insertPlayHistory(
                    PlayHistoryEntity(trackId = onlineTrack.id, playedAtMs = 1_000L)
                )
            } catch (_: SQLiteConstraintException) {
                fkRejectedNegative = true
            }
            assertTrue("PlayHistory FK must reject negative synthetic IDs", fkRejectedNegative)

            val localFlac = File.createTempFile("rex_unified_", ".flac").also {
                it.writeBytes(byteArrayOf(0x66, 0x4C, 0x61, 0x43))
                tempFiles.add(it)
            }
            val localDownloadedMatch = Track(
                id = 77L,
                contentUri = Uri.fromFile(localFlac).toString(),
                title = "Genesis",
                artist = "Justice",
                album = "Cross",
                durationMs = 234_000L,
                mimeType = "audio/flac",
                folderName = "RexMusic",
                sourceType = TrackSource.DOWNLOADED
            )
            // Ensure valid FK insert succeeds for real local TrackEntity
            database.trackDao().upsertTrack(
                TrackEntity(
                    id = 77L,
                    contentUri = localDownloadedMatch.contentUri,
                    title = "Genesis",
                    artist = "Justice",
                    album = "Cross",
                    durationMs = 234_000L,
                    mimeType = "audio/flac",
                    folderName = "RexMusic"
                )
            )
            database.trackDao().insertPlayHistory(PlayHistoryEntity(trackId = 77L, playedAtMs = 2_000L))

            val libraryRepo = mockk<LibraryRepository>(relaxed = true)
            every { libraryRepo.allTracks } returns flowOf(listOf(localDownloadedMatch))

            val resolver = UnifiedTrackResolver(context, libraryRepo, database.youtubeImportDao())
            val unifiedDownloaded = resolver.resolveForPlayback(
                onlineTrack.copy(durationMs = 234_000L)
            )
            assertFalse(unifiedDownloaded.useOnlineExoEngine)
            assertEquals(PlaybackOriginType.DOWNLOADS, unifiedDownloaded.originType)
            assertTrue(unifiedDownloaded.sourceLabel.contains("Playing from Downloads"))

            every { libraryRepo.allTracks } returns flowOf(emptyList())
            val resolverNoLocal = UnifiedTrackResolver(context, libraryRepo, database.youtubeImportDao())
            val fallbackOnline = resolverNoLocal.resolveForPlayback(onlineTrack)
            assertTrue(fallbackOnline.useOnlineExoEngine)
            assertEquals(PlaybackOriginType.ONLINE_STREAM, fallbackOnline.originType)
            assertEquals("Streaming Online", fallbackOnline.sourceLabel)
        } finally {
            runCatching { Thread.sleep(600L) }
            runCatching { database.close() }
        }

        prefsRepo.setOnlineModeEnabled(true)
        prefsRepo.setOnlineStreamQuality(OnlineStreamQuality.MEDIUM)
        prefsRepo.setDeviceFolderPinned(true, 987654321L)

        val snap = prefsRepo.preferences.first()
        assertTrue(snap.onlineModeEnabled)
        assertEquals(OnlineStreamQuality.MEDIUM, snap.onlineStreamQuality)
        assertTrue(snap.deviceFolderPinned)
        assertEquals(987654321L, snap.deviceFolderPinnedAtMs)
    }

    @Test
    fun parseAlbumDetailExtractsBackgroundAndMicroformatArtworkWhenHeaderHasNone() {
        val root = parseJson(
            """
            {
              "background": {
                "musicThumbnailRenderer": {
                  "thumbnail": {
                    "thumbnails": [
                      {"url": "https://yt3.googleusercontent.com/huss_cover=w226-h226-l90-rj", "width": 226, "height": 226},
                      {"url": "https://yt3.googleusercontent.com/huss_cover=w544-h544-l90-rj", "width": 544, "height": 544}
                    ]
                  }
                }
              },
              "microformat": {
                "microformatDataRenderer": {
                  "thumbnail": {
                    "thumbnails": [
                      {"url": "https://yt3.googleusercontent.com/huss_cover=w544-h544-l90-rj", "width": 544, "height": 544}
                    ]
                  }
                }
              },
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "sectionListRenderer": {
                            "contents": [
                              {
                                "musicResponsiveHeaderRenderer": {
                                  "title": { "runs": [{"text": "HUSS HUSS FUNK"}] },
                                  "straplineTextOne": { "runs": [{"text": "yatashi"}] },
                                  "subtitle": { "runs": [{"text": "EP"}, {"text": " • "}, {"text": "2026"}] }
                                }
                              }
                            ]
                          }
                        }
                      }
                    }
                  ],
                  "secondaryContents": {
                    "sectionListRenderer": {
                      "contents": [
                        {
                          "musicShelfRenderer": {
                            "contents": [
                              {
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": { "videoId": "hussVid1" },
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "HUSS HUSS FUNK"}] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "1:10"}] } } }
                                  ]
                                }
                              },
                              {
                                "musicResponsiveListItemRenderer": {
                                  "playlistItemData": { "videoId": "hussVid2" },
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "HUSS HUSS FUNK (Slowed)"}] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "1:17"}] } } }
                                  ]
                                }
                              }
                            ]
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )

        val album = YouTubeMusicOnlineParser.parseAlbumDetail(root, "MPREb_f012czZDzf7")
        assertNotNull(album)
        assertEquals("HUSS HUSS FUNK", album?.title)
        assertEquals("yatashi", album?.artist)
        assertEquals("2026", album?.year)
        assertTrue(album?.artworkUrl?.contains("w544-h544") == true)
        assertEquals(2, album?.tracks?.size)
        assertEquals(album?.artworkUrl, album?.tracks?.get(0)?.artworkUrl)
        assertEquals(album?.artworkUrl, album?.tracks?.get(1)?.artworkUrl)
    }

    @Test
    fun chunkedOkHttpDataSourceStreamsMultiChunkRangeAndSeeksCleanly() {
        val fullPayload = ByteArray(150) { i -> ((i * 31) and 0xFF).toByte() }
        val rangeHeaders = mutableListOf<String>()

        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val rangeHdr = request.getHeader("Range").orEmpty()
                rangeHeaders.add(rangeHdr)
                val match = Regex("""bytes=(\d+)-(\d+)""").find(rangeHdr)
                    ?: return MockResponse().setResponseCode(200).setBody(Buffer().write(fullPayload))
                val start = match.groupValues[1].toInt()
                val reqEnd = match.groupValues[2].toInt()
                if (start >= fullPayload.size) {
                    return MockResponse().setResponseCode(416)
                        .addHeader("Content-Range", "bytes */${fullPayload.size}")
                }
                val end = minOf(reqEnd, fullPayload.size - 1)
                val slice = fullPayload.copyOfRange(start, end + 1)
                return MockResponse()
                    .setResponseCode(206)
                    .addHeader("Content-Range", "bytes $start-$end/${fullPayload.size}")
                    .addHeader("Content-Length", slice.size.toString())
                    .setBody(Buffer().write(slice))
            }
        }
        mockServer.start()

        try {
            val ds = YoutubeChunkedOkHttpDataSource(
                okHttpClient = OkHttpClient(),
                userAgent = "RexTest/1.0",
                chunkSizeBytes = 64L
            )
            val streamUri = Uri.parse("${mockServer.url("/videoplayback")}?clen=${fullPayload.size}")
            val openedLen = ds.open(DataSpec(streamUri))
            assertEquals(fullPayload.size.toLong(), openedLen)

            val collected = ByteArrayOutputStream()
            val buf = ByteArray(40)
            while (true) {
                val r = ds.read(buf, 0, buf.size)
                if (r == C.RESULT_END_OF_INPUT) break
                collected.write(buf, 0, r)
            }
            ds.close()

            assertArrayEquals(fullPayload, collected.toByteArray())
            assertEquals(listOf("bytes=0-63", "bytes=64-127", "bytes=128-149"), rangeHeaders)

            // Verify byte seek offset into trailing slice
            val tailLen = ds.open(DataSpec(streamUri, 100L, C.LENGTH_UNSET.toLong()))
            assertEquals(50L, tailLen)
            val tailOut = ByteArrayOutputStream()
            while (true) {
                val r = ds.read(buf, 0, buf.size)
                if (r == C.RESULT_END_OF_INPUT) break
                tailOut.write(buf, 0, r)
            }
            ds.close()
            assertArrayEquals(fullPayload.copyOfRange(100, 150), tailOut.toByteArray())
        } finally {
            runCatching { mockServer.shutdown() }
        }
    }

    @Test
    fun dspAudioProcessorOutputsPcm16ForStereoAndMonoWithoutStalling() {
        val dspEngine = RexDspEngine(context)
        val processor = RexDspAudioProcessor(dspEngine)

        // Stereo PCM-16 in -> Stereo PCM-16 out
        val stereoOut = processor.configure(
            AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        )
        assertEquals(2, stereoOut.channelCount)
        assertEquals(C.ENCODING_PCM_16BIT, stereoOut.encoding)
        processor.flush()

        val inStereo = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 8) {
            inStereo.putShort(6000)
            inStereo.putShort(-6000)
        }
        inStereo.flip()
        processor.queueInput(inStereo)
        assertFalse(inStereo.hasRemaining())
        val renderedStereo = processor.getOutput()
        assertEquals(8 * 4, renderedStereo.remaining())

        // Mono PCM-16 in -> Stereo PCM-16 upmix out
        val monoOut = processor.configure(
            AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT)
        )
        assertEquals(2, monoOut.channelCount)
        assertEquals(C.ENCODING_PCM_16BIT, monoOut.encoding)
        processor.flush()

        val inMono = ByteBuffer.allocateDirect(4 * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until 4) {
            inMono.putShort(4000)
        }
        inMono.flip()
        processor.queueInput(inMono)
        assertFalse(inMono.hasRemaining())
        val renderedMono = processor.getOutput()
        assertEquals(4 * 4, renderedMono.remaining())
        processor.reset()
    }

    @Test
    fun strictVersionAndTitleMatchPreservesSlowedAndRemixVariants() {
        val localUltraSlowed = Track(
            id = 101L,
            contentUri = "content://local/101",
            title = "HUSS HUSS FUNK (Ultra Slowed)",
            artist = "yatashi",
            album = "HUSS HUSS FUNK",
            durationMs = 94_000L,
            mimeType = "audio/flac",
            folderName = "Music",
            sourceType = TrackSource.LOCAL_SAF
        )
        val localNormal = Track(
            id = 102L,
            contentUri = "content://local/102",
            title = "HUSS HUSS FUNK",
            artist = "yatashi",
            album = "HUSS HUSS FUNK",
            durationMs = 70_000L,
            mimeType = "audio/flac",
            folderName = "Music",
            sourceType = TrackSource.LOCAL_SAF
        )
        val localSlowed = localNormal.copy(
            id = 103L,
            title = "HUSS HUSS FUNK (Slowed)",
            durationMs = 77_000L
        )

        // Variant tokens ("Ultra Slowed" vs normal vs "Slowed") must NEVER cross-match to the wrong track!
        assertFalse(
            UnifiedTrackResolver.isStrictVersionAndTitleMatch(
                title = "HUSS HUSS FUNK (Ultra Slowed)",
                artist = "yatashi",
                durationMs = 94_000L,
                candidate = localNormal
            )
        )
        assertFalse(
            UnifiedTrackResolver.isStrictVersionAndTitleMatch(
                title = "HUSS HUSS FUNK (Ultra Slowed)",
                artist = "yatashi",
                durationMs = 94_000L,
                candidate = localSlowed
            )
        )
        assertTrue(
            UnifiedTrackResolver.isStrictVersionAndTitleMatch(
                title = "HUSS HUSS FUNK (Ultra Slowed)",
                artist = "yatashi",
                durationMs = 95_000L,
                candidate = localUltraSlowed
            )
        )
        // Duration tolerance > 4000ms must reject mismatched edits
        assertFalse(
            UnifiedTrackResolver.isStrictVersionAndTitleMatch(
                title = "HUSS HUSS FUNK (Ultra Slowed)",
                artist = "yatashi",
                durationMs = 110_000L,
                candidate = localUltraSlowed
            )
        )
    }

    @Test
    fun stableOnlineTrackIdAvoidsCollisionAndPositiveLocalIdAliasing() {
        val sampleIds = listOf(
            "abc123def01",
            "abc123def02",
            "dQw4w9WgXcQ",
            "5WulAOx9ilW",
            "5TRPicyLGbA"
        )
        val generated = sampleIds.map { OnlineCatalogTrack.stableOnlineTrackId(it) }
        assertTrue(generated.all { it < 0L })
        assertEquals(sampleIds.size, generated.toSet().size)

        val matchedOnline = OnlineCatalogTrack(
            videoId = "abc123def01",
            title = "Track One",
            artist = "Artist One",
            matchedLocalTrackId = 42L,
            isLocalDownloaded = true
        ).toPlayableStreamTrack()
        assertEquals(OnlineCatalogTrack.stableOnlineTrackId("abc123def01"), matchedOnline.id)
        assertTrue(matchedOnline.id < 0L)
        assertTrue(matchedOnline.isOnlineStream)
        assertEquals("abc123def01", matchedOnline.resolvedYoutubeVideoId)
    }

    @Test
    fun sessionWipeAndAccountSwitchIsolatesYouTubePlaylistsLikesAndPreservesSpotifyAndLocal() = runTest {
        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()

        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val cookie = request.getHeader("Cookie").orEmpty()
                val accountTag = when {
                    cookie.contains("accA") -> "Account Alpha"
                    cookie.contains("accB") -> "Account Beta"
                    else -> "Guest"
                }
                return when {
                    path.startsWith("/youtubei/v1/account/account_menu") -> {
                        val menuPayload = """
                            {
                              "actions": [{
                                "openPopupAction": {
                                  "popup": {
                                    "multiPageMenuRenderer": {
                                      "header": {
                                        "activeAccountHeaderRenderer": {
                                          "accountName": { "runs": [{ "text": "$accountTag" }] },
                                          "channelHandle": { "runs": [{ "text": "@${accountTag.lowercase().replace(" ", "")}" }] }
                                        }
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                        """.trimIndent()
                        MockResponse().setResponseCode(200).setBody(menuPayload)
                    }
                    path.startsWith("/youtubei/v1/browse") -> {
                        val browsePayload = """
                            {
                              "header": {
                                "musicHeaderRenderer": {
                                  "title": { "runs": [{ "text": "$accountTag" }] }
                                }
                              },
                              "contents": {
                                "singleColumnBrowseResultsRenderer": {
                                  "tabs": [{
                                    "tabRenderer": {
                                      "content": {
                                        "sectionListRenderer": { "contents": [] }
                                      }
                                    }
                                  }]
                                }
                              }
                            }
                        """.trimIndent()
                        MockResponse().setResponseCode(200).setBody(browsePayload)
                    }
                    else -> MockResponse().setResponseCode(200).setBody("<html></html>")
                }
            }
        }
        mockServer.start()

        try {
            val serverUrl = mockServer.url("/")
            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val rewritten = req.url.newBuilder()
                        .scheme(serverUrl.scheme)
                        .host(serverUrl.host)
                        .port(serverUrl.port)
                        .build()
                    chain.proceed(req.newBuilder().url(rewritten).build())
                }
                .build()

            val libraryRepo = mockk<LibraryRepository>(relaxed = true)
            coEvery { libraryRepo.removeYouTubeSyncedPlaylists() } coAnswers {
                database.playlistDao().getAllPlaylistsSnapshot()
                    .filter { it.spotifyPlaylistId?.startsWith("ytm_") == true }
                    .forEach { database.playlistDao().deletePlaylist(it.id) }
            }

            val ytRepo = YouTubeMusicRepository(
                prefsRepo = prefsRepo,
                youtubeDao = database.youtubeImportDao(),
                playlistDao = database.playlistDao(),
                libraryRepository = libraryRepo,
                okHttpClient = okHttp,
                json = json
            )

            // Seed local favorite track + downloaded Spotify playlist that MUST survive account switch/logout
            val localFavId = database.trackDao().upsertTrack(
                TrackEntity(
                    contentUri = "content://local/fav_song",
                    title = "Local Favorite",
                    artist = "Local Artist",
                    album = "Local Album",
                    isFavorite = true
                )
            )
            val spotifyPlaylistId = database.playlistDao().upsertPlaylist(
                PlaylistEntity(
                    name = "My Spotify Gym Mix",
                    spotifyPlaylistId = "sp_gym_01",
                    isSpotifySynced = true
                )
            )

            // Sign into Account A and insert Account A's YT playlists + YT Liked Songs + local ytm_ playlist
            val initialEpoch = ytRepo.sessionEpoch.value
            val loginA = ytRepo.completeLoginFromBrowserCapture(
                rawCookieInput = "SAPISID=accA_sap; SID=accA_sid; __Secure-3PAPISID=accA_3p",
                authUserIndex = "0"
            )
            assertTrue(loginA.isSuccess)
            val epochAfterA = ytRepo.sessionEpoch.value
            assertTrue(epochAfterA > initialEpoch)

            database.youtubeImportDao().upsertPlaylists(
                listOf(
                    YouTubePlaylistEntity(
                        youtubePlaylistId = "ytm_liked_songs",
                        browseId = "FEmusic_liked_videos",
                        title = "Your Likes",
                        isLikedSongs = true,
                        totalTracks = 1
                    ),
                    YouTubePlaylistEntity(
                        youtubePlaylistId = "ytm_pl_alpha",
                        browseId = "VLPL_ALPHA",
                        title = "Alpha Private Playlist",
                        totalTracks = 1
                    )
                )
            )
            database.youtubeImportDao().upsertCandidates(
                listOf(
                    YouTubeTrackCandidateEntity(
                        id = "ytm_liked_songs_vA1",
                        videoId = "vA1",
                        playlistId = "ytm_liked_songs",
                        positionInPlaylist = 0,
                        title = "Alpha Liked Song",
                        artist = "Alpha Artist",
                        matchStatus = "UNMATCHED"
                    ),
                    YouTubeTrackCandidateEntity(
                        id = "ytm_pl_alpha_vA2",
                        videoId = "vA2",
                        playlistId = "ytm_pl_alpha",
                        positionInPlaylist = 0,
                        title = "Alpha Track",
                        artist = "Alpha Artist",
                        matchStatus = "UNMATCHED"
                    )
                )
            )
            database.playlistDao().upsertPlaylist(
                PlaylistEntity(
                    name = "Alpha Private Playlist",
                    spotifyPlaylistId = "ytm_pl_alpha",
                    isSpotifySynced = false
                )
            )

            // Switch to Account B -> Account A's YT data MUST be wiped before Account B session activates
            val loginB = ytRepo.completeLoginFromBrowserCapture(
                rawCookieInput = "SAPISID=accB_sap; SID=accB_sid; __Secure-3PAPISID=accB_3p",
                authUserIndex = "0"
            )
            assertTrue(loginB.isSuccess)
            assertTrue(ytRepo.sessionEpoch.value > epochAfterA)
            assertTrue(database.youtubeImportDao().observePlaylists().first().isEmpty())
            assertTrue(database.youtubeImportDao().observeCandidates().first().isEmpty())
            assertTrue(
                database.playlistDao().getAllPlaylistsSnapshot().none {
                    it.spotifyPlaylistId?.startsWith("ytm_") == true
                }
            )
            // Spotify downloaded playlist and local favorite MUST still exist untouched
            assertTrue(database.playlistDao().getPlaylistById(spotifyPlaylistId) != null)
            assertTrue(database.trackDao().getTrackById(localFavId)?.isFavorite == true)

            // Populate Account B's YT playlist and then Disconnect -> ALL YT data disappears immediately
            database.youtubeImportDao().upsertPlaylists(
                listOf(
                    YouTubePlaylistEntity(
                        youtubePlaylistId = "ytm_pl_beta",
                        browseId = "VLPL_BETA",
                        title = "Beta Roadtrip",
                        totalTracks = 1
                    )
                )
            )
            val epochBeforeLogout = ytRepo.sessionEpoch.value
            ytRepo.disconnect()
            assertTrue(ytRepo.sessionEpoch.value > epochBeforeLogout)
            assertTrue(database.youtubeImportDao().observePlaylists().first().isEmpty())
            assertTrue(database.youtubeImportDao().observeCandidates().first().isEmpty())
            assertFalse(prefsRepo.preferences.first().youtubeMusicSession.isConnected)
            assertTrue(database.playlistDao().getPlaylistById(spotifyPlaylistId) != null)
            assertTrue(database.trackDao().getTrackById(localFavId)?.isFavorite == true)
        } finally {
            runCatching { mockServer.shutdown() }
            runCatching { Thread.sleep(600L) }
            runCatching { database.close() }
        }
    }

    @Test
    fun reportPlaybackHistorySendsVideostatsAndRespectsPreference() = runTest {
        assertTrue(prefsRepo.preferences.first().shareListeningActivity)
        prefsRepo.setShareListeningActivity(false)
        assertFalse(prefsRepo.preferences.first().shareListeningActivity)
        prefsRepo.setShareListeningActivity(true)
        assertTrue(prefsRepo.preferences.first().shareListeningActivity)

        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()

        val recordedPaths = mutableListOf<String>()
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                synchronized(recordedPaths) { recordedPaths.add("${request.method} $path") }
                return when {
                    path.startsWith("/youtubei/v1/account/account_menu") -> {
                        val menuPayload = """
                            {
                              "actions": [{
                                "openPopupAction": {
                                  "popup": {
                                    "multiPageMenuRenderer": {
                                      "header": {
                                        "activeAccountHeaderRenderer": {
                                          "accountName": { "runs": [{ "text": "History User" }] },
                                          "channelHandle": { "runs": [{ "text": "@historyuser" }] }
                                        }
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                        """.trimIndent()
                        MockResponse().setResponseCode(200).setBody(menuPayload)
                    }
                    path.startsWith("/youtubei/v1/player") -> {
                        val body = """
                            {
                              "playbackTracking": {
                                "videostatsPlaybackUrl": {
                                  "baseUrl": "https://s.youtube.com/api/stats/playback?cl=999&docid=vid_hist_123"
                                }
                              }
                            }
                        """.trimIndent()
                        MockResponse().setResponseCode(200).setBody(body)
                    }
                    path.startsWith("/api/stats/playback") -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }
        mockServer.start()

        try {
            val serverUrl = mockServer.url("/")
            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val rewritten = req.url.newBuilder()
                        .scheme(serverUrl.scheme)
                        .host(serverUrl.host)
                        .port(serverUrl.port)
                        .build()
                    chain.proceed(req.newBuilder().url(rewritten).build())
                }
                .build()

            val libraryRepo = mockk<LibraryRepository>(relaxed = true)
            val ytRepo = YouTubeMusicRepository(
                prefsRepo = prefsRepo,
                youtubeDao = database.youtubeImportDao(),
                playlistDao = database.playlistDao(),
                libraryRepository = libraryRepo,
                okHttpClient = okHttp,
                json = json
            )
            // Seed authenticated session first
            assertTrue(
                ytRepo.completeLoginFromBrowserCapture(
                    rawCookieInput = "SAPISID=hist_sap; SID=hist_sid; __Secure-3PAPISID=hist_3p",
                    authUserIndex = "0"
                ).isSuccess
            )
            recordedPaths.clear()

            val onlineRepo = YouTubeMusicOnlineRepository(
                youtubeRepo = ytRepo,
                youtubeDao = database.youtubeImportDao(),
                libraryRepository = libraryRepo,
                okHttpClient = okHttp
            )

            val reported = onlineRepo.reportPlaybackHistory("vid_hist_123").getOrThrow()
            assertTrue(reported)
            assertTrue(recordedPaths.any { it.startsWith("POST /youtubei/v1/player") })
            val statsReq = recordedPaths.firstOrNull { it.startsWith("GET /api/stats/playback") }
            assertNotNull(statsReq)
            assertTrue(statsReq!!.contains("ver=2"))
            assertTrue(statsReq.contains("c=WEB_REMIX"))
            assertTrue(statsReq.contains("cpn="))
            assertTrue(statsReq.contains("docid=vid_hist_123"))
        } finally {
            runCatching { mockServer.shutdown() }
            runCatching { Thread.sleep(600L) }
            runCatching { database.close() }
        }
    }

    @Test
    fun fourQualityOptionsDefaultToHighAacWithMediumAndLowFallbacks() = runTest {
        val defaultSnap = UserPreferencesSnapshot()
        assertEquals(OnlineStreamQuality.HIGH_AAC, defaultSnap.onlineStreamQuality)
        assertEquals(LyricsProviderPreference.LRCLIB, defaultSnap.lyricsProvider)

        assertEquals(4, OnlineStreamQuality.entries.size)
        assertEquals(OnlineStreamQuality.LOW, OnlineStreamQuality.fromPreferenceName("LOW_DATA"))
        assertEquals(OnlineStreamQuality.MEDIUM, OnlineStreamQuality.HIGH_AAC.nextFallbackQuality())
        assertEquals(OnlineStreamQuality.MEDIUM, OnlineStreamQuality.HIGH_OPUS.nextFallbackQuality())
        assertEquals(OnlineStreamQuality.LOW, OnlineStreamQuality.MEDIUM.nextFallbackQuality())
        assertNull(OnlineStreamQuality.LOW.nextFallbackQuality())

        assertTrue(OnlineStreamQuality.HIGH_AAC.badgeNote.orEmpty().contains("Premium", ignoreCase = true))
        assertTrue(OnlineStreamQuality.HIGH_OPUS.badgeNote.orEmpty().contains("Premium", ignoreCase = true))

        assertTrue(OnlineExoPlayerController.HIGH_QUALITY_FAST_FALLBACK_MS < 2_000L)
        assertEquals(
            1_800L,
            OnlineExoPlayerController.bufferingTimeoutMsForAttempt(
                quality = OnlineStreamQuality.HIGH_AAC,
                hasReachedReady = false,
                fallbackCursor = 0,
                didFreshReextract = false
            )
        )
        assertEquals(
            1_800L,
            OnlineExoPlayerController.bufferingTimeoutMsForAttempt(
                quality = OnlineStreamQuality.HIGH_OPUS,
                hasReachedReady = false,
                fallbackCursor = 0,
                didFreshReextract = false
            )
        )
        assertEquals(
            OnlineExoPlayerController.INITIAL_BUFFER_TIMEOUT_MS,
            OnlineExoPlayerController.bufferingTimeoutMsForAttempt(
                quality = OnlineStreamQuality.MEDIUM,
                hasReachedReady = false,
                fallbackCursor = 0,
                didFreshReextract = false
            )
        )

        val freeOnlyCandidates = listOf(
            AudioCandidateDescriptor("https://prog/opus160", "WebM Opus", "audio/webm", 160, isProgressiveHttp = true, isOpusContainer = true, isM4aContainer = false),
            AudioCandidateDescriptor("https://prog/m4a129", "M4A AAC", "audio/mp4", 129, isProgressiveHttp = true, isOpusContainer = false, isM4aContainer = true, itag = 140),
            AudioCandidateDescriptor("https://prog/m4a66", "M4A AAC", "audio/mp4", 66, isProgressiveHttp = true, isOpusContainer = false, isM4aContainer = true)
        )
        val rankedDefaultFree = OnlineStreamResolver.rankAudioCandidates(freeOnlyCandidates, OnlineStreamQuality.HIGH_AAC)
        assertEquals("https://prog/m4a129", rankedDefaultFree[0].url)
        assertEquals("https://prog/opus160", rankedDefaultFree[1].url)
        assertEquals("https://prog/m4a66", rankedDefaultFree[2].url)

        val rankedLow = OnlineStreamResolver.rankAudioCandidates(freeOnlyCandidates, OnlineStreamQuality.LOW)
        assertEquals("https://prog/m4a66", rankedLow[0].url)
    }

    @Test
    fun plainYouTubeLyricsConvertIntoAutoFlowWordKaraokeAndArtistTracksMergeWithoutDuplicates() {
        val autoFlow = LrcParser.buildAutoFlowKaraokeLines(
            plainLyrics = "Neon lights on midnight drive\nEvery beat keeps us alive\nRolling thunder in the bass",
            durationMs = 150_000L
        )
        assertEquals(3, autoFlow.size)
        assertTrue(autoFlow.all { it.words.isNotEmpty() && it.isWordTimingEstimated })
        assertTrue(autoFlow[0].startMs < autoFlow[1].startMs && autoFlow[1].startMs < autoFlow[2].startMs)

        val localTracks = listOf(
            Track(
                id = 101L,
                contentUri = "content://media/external/audio/101",
                title = "Blinding Lights",
                artist = "The Weeknd",
                album = "After Hours",
                durationMs = 200_000L,
                folderName = "Downloads",
                sourceType = TrackSource.DOWNLOADED,
                youtubeVideoId = "vid_bl"
            ),
            Track(
                id = 102L,
                contentUri = "content://media/external/audio/102",
                title = "Local Vault Demo",
                artist = "The Weeknd",
                album = "Unreleased",
                durationMs = 180_000L,
                folderName = "MyMusic",
                sourceType = TrackSource.LOCAL_SAF
            )
        )
        val onlineTracks = listOf(
            OnlineCatalogTrack(
                videoId = "vid_bl",
                title = "Blinding Lights",
                artist = "The Weeknd",
                album = "After Hours",
                durationMs = 200_000L
            ),
            OnlineCatalogTrack(
                videoId = "vid_starboy",
                title = "Starboy",
                artist = "The Weeknd",
                album = "Starboy",
                durationMs = 230_000L
            )
        )
        val merged = mergeUnifiedArtistTracks(localTracks, onlineTracks)
        assertEquals(3, merged.size)
        val blinding = merged.first { it.videoId == "vid_bl" }
        assertTrue(blinding.isLocalDownloaded)
        assertEquals(101L, blinding.matchedLocalTrackId)
        assertTrue(merged.any { it.videoId == "local_102" && it.matchedLocalTrackId == 102L })
    }

    @Test
    fun youtubeMusicLyricsParserAndSignedInProviderRoutingWithLrclibFallbackWork() = runTest {
        val nextJson = parseJson(
            """
            {
              "contents": {
                "singleColumnMusicWatchNextResultsRenderer": {
                  "tabbedRenderer": {
                    "watchNextTabbedResultsRenderer": {
                      "tabs": [
                        { "tabRenderer": { "title": "Up next" } },
                        { "tabRenderer": { "title": "Lyrics", "endpoint": { "browseEndpoint": { "browseId": "MPLYt12345" } } } }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        assertEquals("MPLYt12345", YouTubeMusicOnlineParser.parseWatchLyricsBrowseId(nextJson))

        val syncedBrowseJson = parseJson(
            """
            {
              "contents": {
                "elementRenderer": {
                  "newElement": {
                    "type": {
                      "componentType": {
                        "model": {
                          "timedLyricsModel": {
                            "lyricsData": {
                              "timedLyrics": [
                                { "lyricLine": "First glowing line", "cueRange": { "startTimeMilliseconds": "1200", "endTimeMilliseconds": "3400" } },
                                { "lyricLine": "Second glowing line", "cueRange": { "startTimeMilliseconds": "3600", "endTimeMilliseconds": "6000" } }
                              ]
                            }
                          }
                        }
                      }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        val parsedSynced = YouTubeMusicOnlineParser.parseBrowseLyrics(syncedBrowseJson, "k_sync", 180_000L)
        assertNotNull(parsedSynced)
        assertEquals(LyricsSource.YOUTUBE_MUSIC, parsedSynced!!.source)
        assertTrue(parsedSynced.synced)
        assertEquals(2, parsedSynced.lines.size)
        assertEquals("First glowing line", parsedSynced.lines[0].text)

        val plainBrowseJson = parseJson(
            """
            {
              "contents": {
                "sectionListRenderer": {
                  "contents": [
                    { "musicDescriptionShelfRenderer": { "description": { "runs": [{"text": "Plain verse line one\nPlain verse line two"}] } } }
                  ]
                }
              }
            }
            """.trimIndent()
        )
        val parsedPlain = YouTubeMusicOnlineParser.parseBrowseLyrics(plainBrowseJson, "k_plain", 180_000L)
        assertNotNull(parsedPlain)
        assertEquals(LyricsSource.YOUTUBE_MUSIC, parsedPlain!!.source)
        assertFalse(parsedPlain.synced)
        assertTrue(parsedPlain.plainLyrics!!.contains("Plain verse line two"))

        // Verify LyricsRepository provider selection + fallback + persistence
        prefsRepo.setLyricsProvider(LyricsProviderPreference.YOUTUBE_MUSIC)
        assertEquals(LyricsProviderPreference.YOUTUBE_MUSIC, prefsRepo.preferences.first().lyricsProvider)

        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/json")
                    .setBody("""{"id":99,"trackName":"Starboy","artistName":"The Weeknd","syncedLyrics":"[00:05.00]LRCLIB fallback line"}""")
            }
        }
        mockServer.start()

        try {
            val serverUrl = mockServer.url("/")
            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val rewritten = req.url.newBuilder()
                        .scheme(serverUrl.scheme)
                        .host(serverUrl.host)
                        .port(serverUrl.port)
                        .build()
                    chain.proceed(req.newBuilder().url(rewritten).build())
                }
                .build()
            val lyricsRepo = LyricsRepository(
                context = context,
                lyricsDao = database.lyricsDao(),
                metadataExtractor = AudioMetadataExtractor(context),
                okHttpClient = okHttp,
                json = json
            )
            val testTrack = Track(
                id = -101L,
                contentUri = "rexstream://yt/starboy99",
                title = "Starboy",
                artist = "The Weeknd",
                album = "Starboy",
                durationMs = 230_000L,
                sourceType = TrackSource.ONLINE_STREAM,
                youtubeVideoId = "starboy99"
            )

            // Signed in + AUTO -> YouTube Music comes first
            val ytDoc = LyricsDocument(
                trackKey = "starboy",
                source = LyricsSource.YOUTUBE_MUSIC,
                synced = true,
                lines = parsedSynced.lines
            )
            val signedInDoc = lyricsRepo.getLyricsForTrack(
                track = testTrack,
                allowNetworkFetch = true,
                forceRefresh = true,
                providerPreference = LyricsProviderPreference.AUTO,
                isYouTubeSignedIn = true,
                youtubeLyricsFetcher = { ytDoc }
            )
            assertEquals(LyricsSource.YOUTUBE_MUSIC, signedInDoc.source)

            // Signed in + AUTO fallback -> falls back cleanly to LRCLIB when YT Music returns null
            val fallbackDoc = lyricsRepo.getLyricsForTrack(
                track = testTrack,
                allowNetworkFetch = true,
                forceRefresh = true,
                providerPreference = LyricsProviderPreference.AUTO,
                isYouTubeSignedIn = true,
                youtubeLyricsFetcher = { null }
            )
            assertEquals(LyricsSource.LRCLIB, fallbackDoc.source)
            assertTrue(fallbackDoc.lines.first().text.contains("LRCLIB fallback"))

            // Explicit LRCLIB bypasses YT Music even if fetcher returns YT doc
            val explicitLrclibDoc = lyricsRepo.getLyricsForTrack(
                track = testTrack,
                allowNetworkFetch = true,
                forceRefresh = true,
                providerPreference = LyricsProviderPreference.LRCLIB,
                isYouTubeSignedIn = true,
                youtubeLyricsFetcher = { ytDoc }
            )
            assertEquals(LyricsSource.LRCLIB, explicitLrclibDoc.source)
        } finally {
            runCatching { mockServer.shutdown() }
            runCatching { Thread.sleep(600L) }
            runCatching { database.close() }
        }
    }

    @Test
    fun notificationCustomLayoutExposesLikeAndCyclePlaybackModeActions() {
        val offLayout = MusicPlaybackService.buildNotificationCustomLayout(
            isFavorite = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.OFF
        )
        assertEquals(2, offLayout.size)
        assertEquals(MusicPlaybackService.CMD_TOGGLE_LIKE, offLayout[0].sessionCommand?.customAction)
        assertEquals("Like", offLayout[0].displayName.toString())
        assertEquals(MusicPlaybackService.CMD_CYCLE_PLAYBACK_MODE, offLayout[1].sessionCommand?.customAction)
        assertEquals("Shuffle", offLayout[1].displayName.toString())

        val shuffleLayout = MusicPlaybackService.buildNotificationCustomLayout(
            isFavorite = true,
            shuffleEnabled = true,
            repeatMode = RepeatMode.OFF
        )
        assertEquals("Unlike", shuffleLayout[0].displayName.toString())
        assertEquals("Shuffle On", shuffleLayout[1].displayName.toString())

        val repeatAllLayout = MusicPlaybackService.buildNotificationCustomLayout(
            isFavorite = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.ALL
        )
        assertEquals("Repeat All", repeatAllLayout[1].displayName.toString())

        val repeatOneLayout = MusicPlaybackService.buildNotificationCustomLayout(
            isFavorite = false,
            shuffleEnabled = false,
            repeatMode = RepeatMode.ONE
        )
        assertEquals("Repeat One", repeatOneLayout[1].displayName.toString())
    }

    @Test
    fun onlineArtistResolverAndYouTubePlaylistBatchDownloadWorkCleanly() = runTest {
        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val reqBody = request.body.readUtf8()
                return when {
                    path.startsWith("/youtubei/v1/search") -> {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "contents": {
                                "tabbedSearchResultsRenderer": {
                                  "tabs": [{
                                    "tabRenderer": {
                                      "content": {
                                        "sectionListRenderer": {
                                          "contents": [{
                                            "musicShelfRenderer": {
                                              "title": { "runs": [{"text": "Artists"}] },
                                              "contents": [{
                                                "musicResponsiveListItemRenderer": {
                                                  "navigationEndpoint": {
                                                    "browseEndpoint": {
                                                      "browseId": "UCweeknd999",
                                                      "browseEndpointContextSupportedConfigs": {
                                                        "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                                      }
                                                    }
                                                  },
                                                  "flexColumns": [
                                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "The Weeknd"}] } } },
                                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Artist"}] } } }
                                                  ]
                                                }
                                              }]
                                            }
                                          }]
                                        }
                                      }
                                    }
                                  }]
                                }
                              }
                            }
                            """.trimIndent()
                        )
                    }
                    path.startsWith("/youtubei/v1/browse") && reqBody.contains("UCweeknd999") -> {
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "header": {
                                "musicImmersiveHeaderRenderer": {
                                  "title": { "runs": [{"text": "The Weeknd"}] },
                                  "description": { "runs": [{"text": "110M monthly listeners"}] },
                                  "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [{"url": "https://img.test/weeknd.jpg", "width": 800, "height": 800}] } } }
                                }
                              },
                              "contents": {
                                "singleColumnBrowseResultsRenderer": {
                                  "tabs": [{
                                    "tabRenderer": {
                                      "content": {
                                        "sectionListRenderer": {
                                          "contents": [{
                                            "musicShelfRenderer": {
                                              "title": { "runs": [{"text": "Songs"}] },
                                              "contents": [{
                                                "musicResponsiveListItemRenderer": {
                                                  "playlistItemData": { "videoId": "vid_blinding" },
                                                  "flexColumns": [
                                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Blinding Lights"}] } } },
                                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "The Weeknd • After Hours • 3:20"}] } } }
                                                  ]
                                                }
                                              }]
                                            }
                                          }]
                                        }
                                      }
                                    }
                                  }]
                                }
                              }
                            }
                            """.trimIndent()
                        )
                    }
                    else -> MockResponse().setResponseCode(200).setBody("{}")
                }
            }
        }
        mockServer.start()

        try {
            val serverUrl = mockServer.url("/")
            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val rewritten = req.url.newBuilder()
                        .scheme(serverUrl.scheme)
                        .host(serverUrl.host)
                        .port(serverUrl.port)
                        .build()
                    chain.proceed(req.newBuilder().url(rewritten).build())
                }
                .build()

            val libraryRepo = mockk<LibraryRepository>(relaxed = true)
            coEvery { libraryRepo.allTracks } returns flowOf(emptyList())
            val ytRepo = YouTubeMusicRepository(
                prefsRepo = prefsRepo,
                youtubeDao = database.youtubeImportDao(),
                playlistDao = database.playlistDao(),
                libraryRepository = libraryRepo,
                okHttpClient = okHttp,
                json = json
            )
            val onlineRepo = YouTubeMusicOnlineRepository(
                youtubeRepo = ytRepo,
                youtubeDao = database.youtubeImportDao(),
                libraryRepository = libraryRepo,
                okHttpClient = okHttp
            )
            val artistDetail = onlineRepo.resolveAndFetchArtistByName("The Weeknd, Daft Punk", "").getOrThrow()
            assertEquals("The Weeknd", artistDetail.name)
            assertEquals("UCweeknd999", artistDetail.channelId)
            assertEquals(1, artistDetail.topSongs.size)
            assertEquals("Blinding Lights", artistDetail.topSongs.first().title)

            val spotifyRepo = mockk<SpotifyImportRepository>(relaxed = true)
            val lyricsRepo = LyricsRepository(
                context = context,
                lyricsDao = database.lyricsDao(),
                metadataExtractor = AudioMetadataExtractor(context),
                okHttpClient = okHttp,
                json = json
            )
            val noopAcquirer = object : OnDeviceAudioAcquirer {
                override suspend fun acquireAudioFile(
                    job: DownloadJob,
                    workDir: File,
                    onProgress: suspend (Float, DownloadJobStatus, String) -> Unit
                ): File = throw java.io.IOException("Cancelled in test")
                override fun cancelAcquisition(jobId: String) {}
            }
            val dlRepo = DownloadRepository(
                context = context,
                downloadDao = database.downloadJobDao(),
                spotifyDao = database.spotifyImportDao(),
                youtubeDao = database.youtubeImportDao(),
                libraryRepository = libraryRepo,
                spotifyImportRepository = spotifyRepo,
                youtubeRepo = ytRepo,
                lyricsRepository = lyricsRepo,
                prefsRepo = prefsRepo,
                onDeviceAcquirer = noopAcquirer
            )
            dlRepo.initialRecoveryJob.join()

            val candidates = listOf(
                YouTubeTrackCandidate(
                    id = "c1",
                    playlistId = "VL_test_pl",
                    positionInPlaylist = 0,
                    videoId = "vid_1",
                    title = "Track One",
                    artist = "Artist A",
                    album = "Album X",
                    durationMs = 200_000L,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD
                ),
                YouTubeTrackCandidate(
                    id = "c2",
                    playlistId = "VL_test_pl",
                    positionInPlaylist = 1,
                    videoId = "vid_2",
                    title = "Track Two",
                    artist = "Artist B",
                    album = "Album Y",
                    durationMs = 210_000L,
                    matchStatus = MatchStatus.READY_TO_DOWNLOAD
                )
            )
            val firstReport = dlRepo.enqueueApprovedYouTubeCandidatesReport(candidates, "Late Night Mix").getOrThrow()
            assertEquals(2, firstReport.queuedCount + firstReport.pausedCount)

            val dupReport = dlRepo.enqueueApprovedYouTubeCandidatesReport(candidates, "Late Night Mix").getOrThrow()
            assertEquals(0, dupReport.queuedCount + dupReport.pausedCount)
            assertEquals(2, dupReport.skippedDuplicateCount)
            dlRepo.deleteEntireQueue()
            dlRepo.closeForTest()
        } finally {
            runCatching { mockServer.shutdown() }
            runCatching { Thread.sleep(600L) }
            runCatching { database.close() }
        }
    }

    @Test
    fun youtubeChunkedSourceMatchesUserAgentPerClientAndOnlineStreamResolverRecoversWithFallbackClients() = runTest {
        val defaultUa = "RexDefaultUA/1.0"
        val iosUa = YoutubeChunkedOkHttpDataSource.resolveUserAgentForClientTag("IOS", defaultUa)
        val androidUa = YoutubeChunkedOkHttpDataSource.resolveUserAgentForClientTag("ANDROID", defaultUa)
        val vrUa = YoutubeChunkedOkHttpDataSource.resolveUserAgentForClientTag("ANDROID_VR", defaultUa)
        val webUa = YoutubeChunkedOkHttpDataSource.resolveUserAgentForClientTag("WEB_REMIX", defaultUa)

        assertTrue(iosUa.contains("iOS") && iosUa.contains("com.google.ios.youtube"))
        assertTrue(androidUa.contains("Android") && androidUa.contains("com.google.android.youtube"))
        assertTrue(vrUa.contains("vr.oculus"))
        assertEquals(defaultUa, webUa)

        val resolver = OnlineStreamResolver(noOpYtDlpExtractor())
        val innerTubeCalled = AtomicInteger(0)
        resolver.registerFallbackProviders(
            innerTubeProvider = { vid ->
                innerTubeCalled.incrementAndGet()
                listOf(
                    AudioCandidateDescriptor(
                        url = "https://rr3---sn.googlevideo.com/videoplayback?id=$vid&c=ANDROID_VR&expire=9999999999",
                        formatName = "M4A AAC",
                        mimeType = "audio/mp4",
                        bitrateKbps = 128,
                        isProgressiveHttp = true,
                        isOpusContainer = false,
                        isM4aContainer = true
                    )
                )
            },
            ytDlpProvider = { emptyList() }
        )

        val recovered = resolver.resolveAudioStream(
            videoId = "dQw4w9WgXcQ",
            quality = OnlineStreamQuality.LOW,
            forceRefresh = true,
            preferFallbackClients = true
        ).getOrThrow()

        assertTrue(innerTubeCalled.get() > 0)
        assertEquals("dQw4w9WgXcQ", recovered.videoId)
        assertTrue(recovered.url.contains("c=ANDROID_VR"))
        assertEquals("audio/mp4", recovered.mimeType)
    }

    @Test
    fun youTubeMusicRepositoryRateTrackSyncsAccountAndMirrorsLikedPlaylistInRoom() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        val recordedCalls = mutableListOf<Pair<String, String?>>()
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                recordedCalls.add(path to request.getHeader("Authorization"))
                return when {
                    path.startsWith("/youtubei/v1/account/account_menu") -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """
                            {
                              "actions": [{
                                "openPopupAction": {
                                  "popup": {
                                    "multiPageMenuRenderer": {
                                      "header": {
                                        "activeAccountHeaderRenderer": {
                                          "accountName": { "runs": [{ "text": "Rex Tester" }] },
                                          "channelHandle": { "runs": [{ "text": "@rextester" }] }
                                        }
                                      }
                                    }
                                  }
                                }
                              }]
                            }
                            """.trimIndent()
                        )
                    path.startsWith("/youtubei/v1/browse") -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"header":{"musicHeaderRenderer":{"title":{"runs":[{"text":"Rex Tester"}]}}}}""")
                    else -> MockResponse().setResponseCode(200).setBody("""{"status":"STATUS_SUCCEEDED"}""")
                }
            }
        }
        mockServer.start()

        try {
            val serverUrl = mockServer.url("/")
            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val rewritten = req.url.newBuilder()
                        .scheme(serverUrl.scheme)
                        .host(serverUrl.host)
                        .port(serverUrl.port)
                        .build()
                    chain.proceed(req.newBuilder().url(rewritten).build())
                }
                .build()

            val libraryRepo = mockk<LibraryRepository>(relaxed = true)
            coEvery { libraryRepo.allTracks } returns flowOf(emptyList())

            val ytRepo = YouTubeMusicRepository(
                prefsRepo = prefsRepo,
                youtubeDao = database.youtubeImportDao(),
                playlistDao = database.playlistDao(),
                libraryRepository = libraryRepo,
                okHttpClient = okHttp,
                json = json
            )

            val login = ytRepo.completeLoginFromBrowserCapture(
                rawCookieInput = "SAPISID=like_sap; SID=like_sid; __Secure-3PAPISID=like_3p",
                authUserIndex = "0"
            )
            assertTrue(login.isSuccess)
            recordedCalls.clear()

            val likedOk = ytRepo.rateTrack(
                videoId = "vid_liked_1",
                liked = true,
                title = "Starboy",
                artist = "The Weeknd",
                album = "Starboy",
                durationMs = 230_000L,
                artworkUrl = "https://img.test/starboy.jpg"
            ).getOrThrow()
            assertTrue(likedOk)
            assertTrue(recordedCalls.any { (path, auth) -> path.contains("like/like") && !auth.isNullOrBlank() })

            val idsAfterLike = database.youtubeImportDao()
                .getVideoIdsForPlaylistSnapshot(YouTubeMusicRepository.YTM_LIKED_SONGS_ID)
            assertTrue("vid_liked_1" in idsAfterLike)

            recordedCalls.clear()
            val unlikeOk = ytRepo.rateTrack(
                videoId = "vid_liked_1",
                liked = false
            ).getOrThrow()
            assertTrue(unlikeOk)
            assertTrue(recordedCalls.any { (path, _) -> path.contains("like/removelike") })

            val idsAfterUnlike = database.youtubeImportDao()
                .getVideoIdsForPlaylistSnapshot(YouTubeMusicRepository.YTM_LIKED_SONGS_ID)
            assertFalse("vid_liked_1" in idsAfterUnlike)
        } finally {
            runCatching { mockServer.shutdown() }
            runCatching { Thread.sleep(300L) }
            runCatching { database.close() }
        }
    }

    @Test
    fun artistDetailParserExtractsBioFeaturedOnVideosAndRelatedArtists() {
        val root = parseJson(
            """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [{"text": "Rae Sremmurd"}] },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "longSubscriberCountText": { "runs": [{"text": "8.4M subscribers"}] }
                    }
                  },
                  "description": { "runs": [{"text": "Hip-hop duo from Tupelo, Mississippi."}] },
                  "thumbnail": { "musicThumbnailRenderer": { "thumbnail": { "thumbnails": [{"url": "https://img.test/rae_big.jpg", "width": 1000, "height": 1000}] } } }
                }
              },
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "musicShelfRenderer": {
                                "title": { "runs": [{"text": "Top songs"}] },
                                "bottomEndpoint": {
                                  "browseEndpoint": { "browseId": "VL_RAE_TOP" }
                                },
                                "contents": [
                                  {
                                    "musicResponsiveListItemRenderer": {
                                      "playlistItemData": { "videoId": "vid_bb" },
                                      "flexColumns": [
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Black Beatles"}] } } },
                                        { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Rae Sremmurd • SremmLife 2 • 4:51"}] } } }
                                      ]
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{"text": "Albums"}] } } },
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": { "runs": [{"text": "SremmLife 2"}] },
                                      "subtitle": { "runs": [{"text": "Album • 2016"}] },
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "MPRE_sremm2",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                          }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{"text": "Featured on"}] } } },
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": { "runs": [{"text": "Hip-Hop Workout Essentials"}] },
                                      "subtitle": { "runs": [{"text": "YouTube Music"}] },
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "VL_feat_mix",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_PLAYLIST" }
                                          }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{"text": "Videos"}] } } },
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": { "runs": [{"text": "No Type (Official Video)"}] },
                                      "subtitle": { "runs": [{"text": "Rae Sremmurd"}] },
                                      "navigationEndpoint": { "watchEndpoint": { "videoId": "vid_notype" } }
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "musicCarouselShelfRenderer": {
                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{"text": "Fans might also like"}] } } },
                                "contents": [
                                  {
                                    "musicTwoRowItemRenderer": {
                                      "title": { "runs": [{"text": "Travis Scott"}] },
                                      "subtitle": { "runs": [{"text": "25M subscribers"}] },
                                      "navigationEndpoint": {
                                        "browseEndpoint": {
                                          "browseId": "UC_travis",
                                          "browseEndpointContextSupportedConfigs": {
                                            "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                          }
                                        }
                                      }
                                    }
                                  }
                                ]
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
        )

        val detail = YouTubeMusicOnlineParser.parseArtistDetail(root, "UC_rae")
        assertNotNull(detail)
        assertEquals("Rae Sremmurd", detail!!.name)
        assertEquals("Hip-hop duo from Tupelo, Mississippi.", detail.description)
        assertEquals("VL_RAE_TOP", detail.songsPlaylistId)
        assertEquals(1, detail.topSongs.size)
        assertEquals(1, detail.albums.size)
        assertEquals("SremmLife 2", detail.albums.first().title)
        assertEquals(1, detail.featuredOn.size)
        assertEquals("Hip-Hop Workout Essentials", detail.featuredOn.first().title)
        assertEquals(1, detail.videos.size)
        assertEquals("vid_notype", detail.videos.first().videoId)
        assertEquals(1, detail.relatedArtists.size)
        assertEquals("Travis Scott", detail.relatedArtists.first().title)
        assertEquals("UC_travis", detail.relatedArtists.first().browseId)
    }

    @Test
    fun vinylPlatterScrubMathSeeksForwardAndBackwardWithinTrackBounds() {
        // Branch-cut wrap: +175 -> -175 should step +10 deg forward, not -350 deg
        assertEquals(10f, normalizeAngleDeltaDeg(175f, -175f), 0.01f)
        assertEquals(-10f, normalizeAngleDeltaDeg(-175f, 175f), 0.01f)

        val durationMs = 200_000L
        // Clockwise +90 deg advances forward (+8s on 32s/rev)
        val forwardPos = computeVinylScrubPositionMs(
            startPositionMs = 50_000L,
            accumulatedDeltaDeg = 90f,
            durationMs = durationMs
        )
        assertEquals(58_000L, forwardPos)

        // Counter-clockwise -180 deg seeks backward (-16s)
        val backwardPos = computeVinylScrubPositionMs(
            startPositionMs = 50_000L,
            accumulatedDeltaDeg = -180f,
            durationMs = durationMs
        )
        assertEquals(34_000L, backwardPos)

        // Safely clamps to [0, durationMs]
        assertEquals(0L, computeVinylScrubPositionMs(5_000L, -720f, durationMs))
        assertEquals(durationMs, computeVinylScrubPositionMs(195_000L, 720f, durationMs))
    }

    @Test
    fun libraryArtistMplaBrowseIdNormalizesAndUpgradesToFullChannelPage() = runTest {
        val libPage = parseJson(
            """
            {
              "contents": {
                "singleColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [{
                            "musicShelfRenderer": {
                              "contents": [{
                                "musicResponsiveListItemRenderer": {
                                  "navigationEndpoint": {
                                    "browseEndpoint": {
                                      "browseId": "MPLAUCybEdRVR5u_WFoV-BLTEBiA",
                                      "browseEndpointContextSupportedConfigs": {
                                        "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                      }
                                    }
                                  },
                                  "flexColumns": [
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Lil Uzi Vert"}] } } },
                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "2 songs in your library"}] } } }
                                  ]
                                }
                              }]
                            }
                          }]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )
        val (cards, _) = YouTubeMusicOnlineParser.parseLibraryCardsPage(libPage, OnlineItemType.ARTIST)
        assertEquals(1, cards.size)
        assertEquals("UCybEdRVR5u_WFoV-BLTEBiA", cards.first().browseId)
        assertEquals("Lil Uzi Vert", cards.first().title)

        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val reqBody = request.body.readUtf8()
                return when {
                    path.startsWith("/youtubei/v1/browse") && reqBody.contains("MPLA_opaque_lib") ->
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "header": { "musicDetailHeaderRenderer": { "title": { "runs": [{"text": ""}] } } },
                              "contents": {
                                "singleColumnBrowseResultsRenderer": {
                                  "tabs": [{
                                    "tabRenderer": {
                                      "content": {
                                        "sectionListRenderer": {
                                          "contents": [{
                                            "musicShelfRenderer": {
                                              "contents": [
                                                { "musicResponsiveListItemRenderer": { "playlistItemData": {"videoId":"v_wt"}, "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Watch This"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Lil Uzi Vert • 2:44"}]}}}] } },
                                                { "musicResponsiveListItemRenderer": { "playlistItemData": {"videoId":"v_20"}, "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"20 Min"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Lil Uzi Vert • Luv Is Rage 2 • 3:41"}]}}}] } }
                                              ]
                                            }
                                          }]
                                        }
                                      }
                                    }
                                  }]
                                }
                              }
                            }
                            """.trimIndent()
                        )
                    path.startsWith("/youtubei/v1/search") ->
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "contents": {
                                "tabbedSearchResultsRenderer": {
                                  "tabs": [{
                                    "tabRenderer": {
                                      "content": {
                                        "sectionListRenderer": {
                                          "contents": [{
                                            "musicShelfRenderer": {
                                              "title": { "runs": [{"text": "Artists"}] },
                                              "contents": [{
                                                "musicResponsiveListItemRenderer": {
                                                  "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_uzi_real" } },
                                                  "flexColumns": [
                                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Lil Uzi Vert"}] } } },
                                                    { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{"text": "Artist"}] } } }
                                                  ]
                                                }
                                              }]
                                            }
                                          }]
                                        }
                                      }
                                    }
                                  }]
                                }
                              }
                            }
                            """.trimIndent()
                        )
                    path.startsWith("/youtubei/v1/browse") && reqBody.contains("UC_uzi_real") ->
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "header": {
                                "musicImmersiveHeaderRenderer": {
                                  "title": { "runs": [{"text": "Lil Uzi Vert"}] },
                                  "monthlyListenerCount": { "runs": [{"text": "45M monthly audience"}] }
                                }
                              },
                              "contents": {
                                "singleColumnBrowseResultsRenderer": {
                                  "tabs": [{
                                    "tabRenderer": {
                                      "content": {
                                        "sectionListRenderer": {
                                          "contents": [
                                            {
                                              "musicShelfRenderer": {
                                                "title": { "runs": [{"text": "Top songs"}] },
                                                "contents": [
                                                  { "musicResponsiveListItemRenderer": { "playlistItemData":{"videoId":"u1"}, "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"XO Tour Llif3"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Lil Uzi Vert • 3:02"}]}}}] } },
                                                  { "musicResponsiveListItemRenderer": { "playlistItemData":{"videoId":"u2"}, "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"20 Min"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Lil Uzi Vert • 3:41"}]}}}] } },
                                                  { "musicResponsiveListItemRenderer": { "playlistItemData":{"videoId":"u3"}, "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Just Wanna Rock"}]}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Lil Uzi Vert • 2:03"}]}}}] } }
                                                ]
                                              }
                                            },
                                            {
                                              "musicCarouselShelfRenderer": {
                                                "header": { "musicCarouselShelfBasicHeaderRenderer": { "title": { "runs": [{"text": "Albums"}] } } },
                                                "contents": [{
                                                  "musicTwoRowItemRenderer": {
                                                    "title": { "runs": [{"text": "Luv Is Rage 2"}] },
                                                    "subtitle": { "runs": [{"text": "Album • 2017"}] },
                                                    "navigationEndpoint": { "browseEndpoint": { "browseId": "MPREb_lir2" } }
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
                        )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mockServer.start()
        try {
            val baseHttp = mockServer.url("/")
            val okHttp = OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val rewritten = req.url.newBuilder()
                        .scheme(baseHttp.scheme)
                        .host(baseHttp.host)
                        .port(baseHttp.port)
                        .build()
                    chain.proceed(req.newBuilder().url(rewritten).build())
                }
                .build()
            val libraryRepo = mockk<LibraryRepository>(relaxed = true)
            coEvery { libraryRepo.allTracks } returns flowOf(emptyList())
            val ytRepo = YouTubeMusicRepository(prefsRepo, database.youtubeImportDao(), database.playlistDao(), libraryRepo, okHttp, json)
            val onlineRepo = YouTubeMusicOnlineRepository(ytRepo, database.youtubeImportDao(), libraryRepo, okHttp)

            val upgraded = onlineRepo.fetchArtistDetail("MPLA_opaque_lib", artistNameHint = "Lil Uzi Vert").getOrThrow()
            assertEquals("UC_uzi_real", upgraded.channelId)
            assertEquals("Lil Uzi Vert", upgraded.name)
            assertEquals("45M monthly audience", upgraded.monthlyAudienceText)
            assertEquals(3, upgraded.topSongs.size)
            assertEquals(1, upgraded.albums.size)
            assertEquals("Luv Is Rage 2", upgraded.albums.first().title)
        } finally {
            runCatching { mockServer.shutdown() }
            runCatching { Thread.sleep(300L) }
            runCatching { database.close() }
        }
    }

    @Test
    fun streamRankingPrefersUnrestrictedVisionOsOverIosAndSupportsExcludedClients() = runTest {
        val ranked = OnlineStreamResolver.rankAudioCandidates(
            listOf(
                AudioCandidateDescriptor(
                    url = "https://rr1---sn.googlevideo.com/videoplayback?id=abc&itag=140&c=IOS",
                    formatName = "M4A AAC",
                    mimeType = "audio/mp4",
                    bitrateKbps = 131,
                    isProgressiveHttp = true,
                    isOpusContainer = false,
                    isM4aContainer = true,
                    itag = 140
                ),
                AudioCandidateDescriptor(
                    url = "https://rr2---sn.googlevideo.com/videoplayback?id=abc&itag=140&c=ANDROID",
                    formatName = "M4A AAC",
                    mimeType = "audio/mp4",
                    bitrateKbps = 131,
                    isProgressiveHttp = true,
                    isOpusContainer = false,
                    isM4aContainer = true,
                    itag = 140
                ),
                AudioCandidateDescriptor(
                    url = "https://rr3---sn.googlevideo.com/videoplayback?id=abc&itag=140&c=VISIONOS",
                    formatName = "M4A AAC",
                    mimeType = "audio/mp4",
                    bitrateKbps = 131,
                    isProgressiveHttp = true,
                    isOpusContainer = false,
                    isM4aContainer = true,
                    itag = 140
                )
            ),
            OnlineStreamQuality.MEDIUM
        )
        assertTrue(ranked.first().url.contains("c=VISIONOS"))

        val resolver = OnlineStreamResolver(noOpYtDlpExtractor())
        resolver.registerFallbackProviders(
            innerTubeProvider = { vid ->
                listOf(
                    AudioCandidateDescriptor(
                        url = "https://rr1---sn.googlevideo.com/videoplayback?id=$vid&itag=140&c=IOS&expire=9999999999",
                        formatName = "M4A AAC",
                        mimeType = "audio/mp4",
                        bitrateKbps = 131,
                        isProgressiveHttp = true,
                        isOpusContainer = false,
                        isM4aContainer = true,
                        itag = 140
                    ),
                    AudioCandidateDescriptor(
                        url = "https://rr2---sn.googlevideo.com/videoplayback?id=$vid&itag=140&c=VISIONOS&expire=9999999999",
                        formatName = "M4A AAC",
                        mimeType = "audio/mp4",
                        bitrateKbps = 131,
                        isProgressiveHttp = true,
                        isOpusContainer = false,
                        isM4aContainer = true,
                        itag = 140
                    )
                )
            },
            ytDlpProvider = { emptyList() }
        )

        val picked = resolver.resolveAudioStream(
            videoId = "kFeYV_QO2oo",
            quality = OnlineStreamQuality.MEDIUM,
            forceRefresh = true,
            excludedClients = setOf("IOS")
        ).getOrThrow()
        assertTrue(picked.url.contains("c=VISIONOS"))
        assertTrue(picked.fallbackUrls.none { it.first.contains("c=IOS") })
    }

    @Test
    fun chaquopyYtDlpInterfacePrefersAudioOnlyOpusAacAndPlaybackExceptionHandlerTriggersSoftRefresh() = runTest {
        val fakeExtractor = object : YtDlpStreamExtractor {
            override suspend fun extractAudioStreams(
                videoId: String,
                quality: OnlineStreamQuality,
                cookieHeader: String,
                preferFallbackClients: Boolean
            ): Result<YtDlpExtractionResult> = Result.success(
                YtDlpExtractionResult(
                    durationMs = 158_000L,
                    title = "FREAKED OUT",
                    artist = "Fat Papi",
                    streams = listOf(
                        AudioCandidateDescriptor(
                            url = "https://rr1---sn.googlevideo.com/videoplayback?id=$videoId&itag=18&c=WEB",
                            formatName = "Video MP4",
                            mimeType = "video/mp4",
                            bitrateKbps = 400,
                            isProgressiveHttp = true,
                            isOpusContainer = false,
                            isM4aContainer = false,
                            itag = 18
                        ),
                        AudioCandidateDescriptor(
                            url = "https://rr1---sn.googlevideo.com/videoplayback?id=$videoId&itag=251&c=VISIONOS&expire=9999999999",
                            formatName = "WebM Opus",
                            mimeType = "audio/webm",
                            bitrateKbps = 137,
                            isProgressiveHttp = true,
                            isOpusContainer = true,
                            isM4aContainer = false,
                            itag = 251
                        ),
                        AudioCandidateDescriptor(
                            url = "https://rr1---sn.googlevideo.com/videoplayback?id=$videoId&itag=140&c=VISIONOS&expire=9999999999",
                            formatName = "M4A AAC",
                            mimeType = "audio/mp4",
                            bitrateKbps = 130,
                            isProgressiveHttp = true,
                            isOpusContainer = false,
                            isM4aContainer = true,
                            itag = 140
                        )
                    )
                )
            )
        }
        val resolver = OnlineStreamResolver(fakeExtractor)
        val opusStream = resolver.resolveAudioStream("kFeYV_QO2oo", OnlineStreamQuality.HIGH_OPUS).getOrThrow()
        assertEquals("audio/webm", opusStream.mimeType)
        assertTrue(opusStream.url.contains("itag=251"))
        assertTrue(opusStream.fallbackUrls.none { it.second.startsWith("video/") })

        val aacStream = resolver.resolveAudioStream("kFeYV_QO2oo", OnlineStreamQuality.HIGH_AAC, forceRefresh = true).getOrThrow()
        assertEquals("audio/mp4", aacStream.mimeType)
        assertTrue(aacStream.url.contains("itag=140"))

        val err403 = PlaybackExceptionHandler.classifyFailure(
            error = java.io.IOException("HTTP 403"),
            httpCode = 403,
            activeUrl = "https://rr1---sn.googlevideo.com/videoplayback?c=IOS&itag=140",
            refreshAttemptsUsed = 0,
            maxRefreshAttempts = 3
        )
        assertTrue(err403 is PlaybackExceptionHandler.RecoveryDecision.RefreshStreamUrl)
        assertEquals("IOS", (err403 as PlaybackExceptionHandler.RecoveryDecision.RefreshStreamUrl).clientTagToExclude)

        val errSocket = PlaybackExceptionHandler.classifyFailure(
            error = java.net.SocketTimeoutException("read timed out"),
            httpCode = null,
            activeUrl = "https://rr1---sn.googlevideo.com/videoplayback?c=VISIONOS&itag=251",
            refreshAttemptsUsed = 1,
            maxRefreshAttempts = 3
        )
        assertTrue(errSocket is PlaybackExceptionHandler.RecoveryDecision.RefreshStreamUrl)

        val exhausted = PlaybackExceptionHandler.classifyFailure(
            error = javax.net.ssl.SSLException("SSL closed"),
            httpCode = 410,
            activeUrl = "https://rr1---sn.googlevideo.com/videoplayback?c=VISIONOS&itag=251",
            refreshAttemptsUsed = 3,
            maxRefreshAttempts = 3
        )
        assertTrue(exhausted is PlaybackExceptionHandler.RecoveryDecision.FatalError)
    }

    @Test
    fun artistSubscribeEndpointAndLyricsSyncValidatorBehaveCleanly() = runTest {
        val artistJson = parseJson(
            """
            {
              "header": {
                "musicImmersiveHeaderRenderer": {
                  "title": { "runs": [ { "text": "Rex Test Artist" } ] },
                  "subscriptionButton": {
                    "subscribeButtonRenderer": {
                      "subscribed": true,
                      "channelId": "UC_sub_test_artist",
                      "subscriberCountText": { "runs": [ { "text": "2.4M subscribers" } ] }
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        val parsedArtist = YouTubeMusicOnlineParser.parseArtistDetail(artistJson, "MPLAUC_sub_test_artist")
        assertNotNull(parsedArtist)
        assertEquals("UC_sub_test_artist", parsedArtist?.channelId)
        assertTrue(parsedArtist?.isSubscribed == true)

        // LyricsSyncValidator accepts real varied timed lines and rejects broken/synthetic/unsynced feeds
        val genuineDoc = LrcParser.parse(
            rawLrc = """
                [00:12.40]Line one starts gently
                [00:16.90]Line two speeds up here
                [00:24.10]Chorus lifts into the room
                [00:31.50]Holding the note across bars
                [00:40.20]Bridge lands smoothly
                [00:49.80]Final chorus rings clear
            """.trimIndent(),
            trackKey = "k_good",
            source = com.rexmusic.app.domain.model.LyricsSource.YOUTUBE_MUSIC,
            fallbackDurationMs = 95_000L
        )
        assertTrue(LyricsSyncValidator.isVerifiedSynced(genuineDoc, 95_000L))

        val syntheticGridRaw = (1..10).joinToString("\n") { i ->
            val sec = i * 3
            "[00:%02d.00]Synthetic fixed line %d".format(sec, i)
        }
        val syntheticDoc = LrcParser.parse(
            rawLrc = syntheticGridRaw,
            trackKey = "k_synth",
            source = com.rexmusic.app.domain.model.LyricsSource.YOUTUBE_MUSIC,
            fallbackDurationMs = 180_000L
        )
        assertFalse(LyricsSyncValidator.isVerifiedSynced(syntheticDoc, 180_000L))

        val crushedRaw = """
            [00:01.00]All lines
            [00:01.50]crammed into
            [00:02.00]five seconds
            [00:02.50]out of three
            [00:03.00]minutes
            [00:03.50]invalid
        """.trimIndent()
        val crushedDoc = LrcParser.parse(
            rawLrc = crushedRaw,
            trackKey = "k_crush",
            source = com.rexmusic.app.domain.model.LyricsSource.YOUTUBE_MUSIC,
            fallbackDurationMs = 190_000L
        )
        assertFalse(LyricsSyncValidator.isVerifiedSynced(crushedDoc, 190_000L))

        // Verify subscribeToChannel hits YouTube Music subscription/subscribe & subscription/unsubscribe
        val database = Room.inMemoryDatabaseBuilder(context, RexMusicDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsRepo = mockk<UserPreferencesRepository>(relaxed = true)
        coEvery { prefsRepo.youtubeCredentials } returns flowOf(
            com.rexmusic.app.domain.model.YouTubeMusicCredentials(
                cookieHeader = "SAPISID=abc123; SID=xyz",
                sapisid = "abc123",
                authUserIndex = "0"
            )
        )
        coEvery { prefsRepo.preferences } returns flowOf(
            UserPreferencesSnapshot(
                youtubeMusicSession = com.rexmusic.app.domain.model.YouTubeMusicAccountSession(isConnected = true)
            )
        )
        val recordedPaths = mutableListOf<String>()
        val mockServer = okhttp3.mockwebserver.MockWebServer()
        mockServer.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                recordedPaths.add(request.path.orEmpty())
                return okhttp3.mockwebserver.MockResponse().setBody("""{"responseContext":{}}""")
            }
        }
        mockServer.start()
        try {
            val ytRepo = YouTubeMusicRepository(prefsRepo, database.youtubeImportDao(), database.playlistDao(), mockk(relaxed = true), OkHttpClient(), json)
            ytRepo.innerTubeBaseUrlOverride = mockServer.url("/").toString().trimEnd('/')
            assertTrue(ytRepo.subscribeToChannel("UC_sub_test_artist", true).getOrThrow())
            assertTrue(ytRepo.subscribeToChannel("UC_sub_test_artist", false).getOrThrow())
            assertTrue(recordedPaths.any { it.contains("subscription/subscribe") })
            assertTrue(recordedPaths.any { it.contains("subscription/unsubscribe") })
        } finally {
            runCatching { mockServer.shutdown() }
            runCatching { Thread.sleep(200L) }
            runCatching { database.close() }
        }
    }

    private fun noOpYtDlpExtractor(): YtDlpStreamExtractor = object : YtDlpStreamExtractor {
        override suspend fun extractAudioStreams(
            videoId: String,
            quality: OnlineStreamQuality,
            cookieHeader: String,
            preferFallbackClients: Boolean
        ): Result<YtDlpExtractionResult> = Result.failure(UnsupportedOperationException("Use test fallback provider"))
    }

    private fun parseJson(raw: String): JsonObject = json.parseToJsonElement(raw).jsonObject
}
