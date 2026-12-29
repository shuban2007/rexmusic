package com.rexmusic.app.core.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.rexmusic.app.data.dao.ArtistArtworkDao
import com.rexmusic.app.data.dao.DeviceProfileDao
import com.rexmusic.app.data.dao.DownloadJobDao
import com.rexmusic.app.data.dao.LyricsDao
import com.rexmusic.app.data.dao.MusicFolderDao
import com.rexmusic.app.data.dao.PlaylistDao
import com.rexmusic.app.data.dao.SpotifyAccountDao
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.dao.TrackDao
import com.rexmusic.app.data.dao.YouTubeImportDao
import com.rexmusic.app.data.database.RexMusicDatabase
import com.rexmusic.app.data.downloader.OnDeviceAudioAcquirer
import com.rexmusic.app.data.downloader.YoutubeDlAudioAcquirer
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DownloaderBindingsModule {
    @Binds
    @Singleton
    abstract fun bindOnDeviceAudioAcquirer(impl: YoutubeDlAudioAcquirer): OnDeviceAudioAcquirer
}

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        return OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .addInterceptor(logging)
            .build()
    }

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): RexMusicDatabase {
        return Room.databaseBuilder(
            context,
            RexMusicDatabase::class.java,
            "rexmusic.db"
        )
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6)
            .fallbackToDestructiveMigration(dropAllTables = false)
            .build()
    }

    private val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE tracks ADD COLUMN discNumber INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE spotify_track_candidates ADD COLUMN albumArtist TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE spotify_track_candidates ADD COLUMN trackNumber INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE spotify_track_candidates ADD COLUMN discNumber INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE spotify_track_candidates ADD COLUMN releaseYear INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE spotify_track_candidates ADD COLUMN genre TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE download_jobs ADD COLUMN albumArtist TEXT NOT NULL DEFAULT ''")
            db.execSQL("ALTER TABLE download_jobs ADD COLUMN trackNumber INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE download_jobs ADD COLUMN discNumber INTEGER NOT NULL DEFAULT 1")
            db.execSQL("ALTER TABLE download_jobs ADD COLUMN releaseYear INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE download_jobs ADD COLUMN genre TEXT NOT NULL DEFAULT ''")
        }
    }

    private val MIGRATION_2_3 = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE playlists ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE playlists ADD COLUMN pinnedAtMs INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `artist_artwork_cache` (
                    `artistKey` TEXT NOT NULL,
                    `artistName` TEXT NOT NULL,
                    `imageUrl` TEXT,
                    `localFileUri` TEXT,
                    `deezerArtistId` INTEGER NOT NULL DEFAULT 0,
                    `fetchedAtMs` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`artistKey`)
                )
                """.trimIndent()
            )
        }
    }

    private val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE download_jobs ADD COLUMN quality TEXT NOT NULL DEFAULT 'HIGH'")
        }
    }

    val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ytm_playlists` (
                    `youtubePlaylistId` TEXT NOT NULL,
                    `browseId` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `subtitle` TEXT NOT NULL DEFAULT '',
                    `artworkUrl` TEXT,
                    `totalTracks` INTEGER NOT NULL DEFAULT 0,
                    `importedTracks` INTEGER NOT NULL DEFAULT 0,
                    `selectedForImport` INTEGER NOT NULL DEFAULT 0,
                    `isLikedSongs` INTEGER NOT NULL DEFAULT 0,
                    `lastSyncedAtMs` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`youtubePlaylistId`)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ytm_track_candidates` (
                    `id` TEXT NOT NULL,
                    `videoId` TEXT NOT NULL,
                    `playlistId` TEXT NOT NULL,
                    `positionInPlaylist` INTEGER NOT NULL,
                    `title` TEXT NOT NULL,
                    `artist` TEXT NOT NULL,
                    `album` TEXT NOT NULL DEFAULT '',
                    `durationMs` INTEGER NOT NULL DEFAULT 0,
                    `artworkUrl` TEXT,
                    `matchedLocalTrackId` INTEGER,
                    `matchStatus` TEXT NOT NULL,
                    `matchConfidence` REAL NOT NULL DEFAULT 0.0,
                    `matchNotes` TEXT,
                    `selectedForDownload` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ytm_track_candidates_playlistId` ON `ytm_track_candidates` (`playlistId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ytm_track_candidates_videoId` ON `ytm_track_candidates` (`videoId`)")
        }
    }

    val MIGRATION_5_6 = object : Migration(5, 6) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE playlists ADD COLUMN sourceType TEXT NOT NULL DEFAULT 'LOCAL'")
            db.execSQL("ALTER TABLE playlists ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_playlists_sourceType_accountId` ON `playlists` (`sourceType`, `accountId`)")
            db.execSQL(
                "UPDATE playlists SET sourceType = 'YOUTUBE_MUSIC' WHERE spotifyPlaylistId LIKE 'ytm_%'"
            )
            db.execSQL(
                "UPDATE playlists SET sourceType = 'SPOTIFY' WHERE isSpotifySynced = 1 AND (spotifyPlaylistId IS NULL OR spotifyPlaylistId NOT LIKE 'ytm_%')"
            )

            db.execSQL("ALTER TABLE spotify_playlists ADD COLUMN sourceType TEXT NOT NULL DEFAULT 'SPOTIFY'")
            db.execSQL("ALTER TABLE spotify_playlists ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_spotify_playlists_sourceType_accountId` ON `spotify_playlists` (`sourceType`, `accountId`)")

            db.execSQL("ALTER TABLE spotify_track_candidates ADD COLUMN sourceType TEXT NOT NULL DEFAULT 'SPOTIFY'")
            db.execSQL("ALTER TABLE spotify_track_candidates ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_spotify_track_candidates_sourceType_accountId` ON `spotify_track_candidates` (`sourceType`, `accountId`)")

            db.execSQL("ALTER TABLE ytm_playlists ADD COLUMN sourceType TEXT NOT NULL DEFAULT 'YOUTUBE_MUSIC'")
            db.execSQL("ALTER TABLE ytm_playlists ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ytm_playlists_sourceType_accountId` ON `ytm_playlists` (`sourceType`, `accountId`)")

            db.execSQL("ALTER TABLE ytm_track_candidates ADD COLUMN sourceType TEXT NOT NULL DEFAULT 'YOUTUBE_MUSIC'")
            db.execSQL("ALTER TABLE ytm_track_candidates ADD COLUMN accountId TEXT NOT NULL DEFAULT ''")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_ytm_track_candidates_sourceType_accountId` ON `ytm_track_candidates` (`sourceType`, `accountId`)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `spotify_account_profiles` (
                    `accountId` TEXT NOT NULL,
                    `displayName` TEXT NOT NULL DEFAULT '',
                    `email` TEXT NOT NULL DEFAULT '',
                    `productTier` TEXT NOT NULL DEFAULT 'unknown',
                    `avatarUrl` TEXT,
                    `tokenIssuedAtMs` INTEGER NOT NULL DEFAULT 0,
                    `lastSyncedAtMs` INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY(`accountId`)
                )
                """.trimIndent()
            )
        }
    }

    @Provides fun provideTrackDao(db: RexMusicDatabase): TrackDao = db.trackDao()
    @Provides fun provideMusicFolderDao(db: RexMusicDatabase): MusicFolderDao = db.musicFolderDao()
    @Provides fun providePlaylistDao(db: RexMusicDatabase): PlaylistDao = db.playlistDao()
    @Provides fun provideArtistArtworkDao(db: RexMusicDatabase): ArtistArtworkDao = db.artistArtworkDao()
    @Provides fun provideLyricsDao(db: RexMusicDatabase): LyricsDao = db.lyricsDao()
    @Provides fun provideDeviceProfileDao(db: RexMusicDatabase): DeviceProfileDao = db.deviceProfileDao()
    @Provides fun provideSpotifyImportDao(db: RexMusicDatabase): SpotifyImportDao = db.spotifyImportDao()
    @Provides fun provideSpotifyAccountDao(db: RexMusicDatabase): SpotifyAccountDao = db.spotifyAccountDao()
    @Provides fun provideDownloadJobDao(db: RexMusicDatabase): DownloadJobDao = db.downloadJobDao()
    @Provides fun provideYouTubeImportDao(db: RexMusicDatabase): YouTubeImportDao = db.youtubeImportDao()
}
