package com.rexmusic.app.data.database

import androidx.room.Database
import androidx.room.RoomDatabase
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
import com.rexmusic.app.data.entity.ArtistArtworkEntity
import com.rexmusic.app.data.entity.DeviceAudioProfileEntity
import com.rexmusic.app.data.entity.DownloadJobEntity
import com.rexmusic.app.data.entity.LyricsCacheEntity
import com.rexmusic.app.data.entity.MusicFolderEntity
import com.rexmusic.app.data.entity.PlayHistoryEntity
import com.rexmusic.app.data.entity.PlaylistEntity
import com.rexmusic.app.data.entity.PlaylistTrackEntity
import com.rexmusic.app.data.entity.SpotifyAccountProfileEntity
import com.rexmusic.app.data.entity.SpotifyPlaylistEntity
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.entity.YouTubePlaylistEntity
import com.rexmusic.app.data.entity.YouTubeTrackCandidateEntity
import com.rexmusic.app.data.spotify.FollowedArtistEntity
import com.rexmusic.app.data.spotify.PendingMutationEntity
import com.rexmusic.app.data.spotify.SpotifySyncDao
import com.rexmusic.app.data.spotify.TrackLikeEntity

@Database(
    entities = [
        TrackEntity::class,
        MusicFolderEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        PlayHistoryEntity::class,
        LyricsCacheEntity::class,
        DeviceAudioProfileEntity::class,
        SpotifyPlaylistEntity::class,
        SpotifyTrackCandidateEntity::class,
        SpotifyAccountProfileEntity::class,
        DownloadJobEntity::class,
        ArtistArtworkEntity::class,
        YouTubePlaylistEntity::class,
        YouTubeTrackCandidateEntity::class,
        TrackLikeEntity::class,
        FollowedArtistEntity::class,
        PendingMutationEntity::class
    ],
    version = 7,
    exportSchema = false
)
abstract class RexMusicDatabase : RoomDatabase() {
    abstract fun trackDao(): TrackDao
    abstract fun musicFolderDao(): MusicFolderDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun lyricsDao(): LyricsDao
    abstract fun deviceProfileDao(): DeviceProfileDao
    abstract fun spotifyImportDao(): SpotifyImportDao
    abstract fun spotifyAccountDao(): SpotifyAccountDao
    abstract fun spotifySyncDao(): SpotifySyncDao
    abstract fun downloadJobDao(): DownloadJobDao
    abstract fun artistArtworkDao(): ArtistArtworkDao
    abstract fun youtubeImportDao(): YouTubeImportDao
}
