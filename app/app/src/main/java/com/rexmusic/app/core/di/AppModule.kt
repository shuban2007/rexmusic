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
import com.rexmusic.app.data.dao.SpotifyImportDao
import com.rexmusic.app.data.dao.TrackDao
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
            .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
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

    @Provides fun provideTrackDao(db: RexMusicDatabase): TrackDao = db.trackDao()
    @Provides fun provideMusicFolderDao(db: RexMusicDatabase): MusicFolderDao = db.musicFolderDao()
    @Provides fun providePlaylistDao(db: RexMusicDatabase): PlaylistDao = db.playlistDao()
    @Provides fun provideArtistArtworkDao(db: RexMusicDatabase): ArtistArtworkDao = db.artistArtworkDao()
    @Provides fun provideLyricsDao(db: RexMusicDatabase): LyricsDao = db.lyricsDao()
    @Provides fun provideDeviceProfileDao(db: RexMusicDatabase): DeviceProfileDao = db.deviceProfileDao()
    @Provides fun provideSpotifyImportDao(db: RexMusicDatabase): SpotifyImportDao = db.spotifyImportDao()
    @Provides fun provideDownloadJobDao(db: RexMusicDatabase): DownloadJobDao = db.downloadJobDao()
}
