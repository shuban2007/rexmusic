package com.rexmusic.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.rexmusic.app.data.entity.ArtistArtworkEntity
import com.rexmusic.app.data.entity.MusicFolderEntity
import com.rexmusic.app.data.entity.PlayHistoryEntity
import com.rexmusic.app.data.entity.PlaylistEntity
import com.rexmusic.app.data.entity.PlaylistTrackEntity
import com.rexmusic.app.data.entity.TrackEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackDao {
    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE ASC")
    fun observeAllTracks(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE isFavorite = 1 ORDER BY title COLLATE NOCASE ASC")
    fun observeFavorites(): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE lastPlayedAtMs IS NOT NULL ORDER BY lastPlayedAtMs DESC LIMIT :limit")
    fun observeRecentlyPlayed(limit: Int = 25): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE playCount > 0 ORDER BY playCount DESC, lastPlayedAtMs DESC LIMIT :limit")
    fun observeMostPlayed(limit: Int = 25): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks ORDER BY dateAddedSec DESC, id DESC LIMIT :limit")
    fun observeRecentlyAdded(limit: Int = 25): Flow<List<TrackEntity>>

    @Query(
        """
        SELECT * FROM tracks 
        WHERE title LIKE '%' || :query || '%' 
           OR artist LIKE '%' || :query || '%' 
           OR album LIKE '%' || :query || '%' 
           OR genre LIKE '%' || :query || '%'
        ORDER BY title COLLATE NOCASE ASC
        """
    )
    fun searchTracks(query: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE folderUri = :folderUri ORDER BY title COLLATE NOCASE ASC")
    fun observeTracksInFolder(folderUri: String): Flow<List<TrackEntity>>

    @Query("SELECT * FROM tracks WHERE id = :id")
    suspend fun getTrackById(id: Long): TrackEntity?

    @Query("SELECT * FROM tracks WHERE contentUri = :uri LIMIT 1")
    suspend fun getTrackByUri(uri: String): TrackEntity?

    @Query("SELECT * FROM tracks")
    suspend fun getAllTracksSnapshot(): List<TrackEntity>

    @Query("SELECT * FROM tracks WHERE bpm IS NULL OR energy IS NULL LIMIT :limit")
    suspend fun getTracksNeedingAudioAnalysis(limit: Int = 50): List<TrackEntity>

    @Query("SELECT COUNT(*) FROM tracks")
    fun observeTrackCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM tracks WHERE folderUri = :folderUri")
    suspend fun countTracksInFolder(folderUri: String): Int

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTracks(tracks: List<TrackEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrack(track: TrackEntity): Long

    @Update
    suspend fun updateTracks(tracks: List<TrackEntity>)

    @Query("DELETE FROM tracks WHERE id IN (:ids)")
    suspend fun deleteTracksByIds(ids: List<Long>)

    @Query("DELETE FROM tracks WHERE contentUri IN (:uris)")
    suspend fun deleteTracksByUris(uris: List<String>)

    @Query("DELETE FROM tracks WHERE folderUri = :folderUri")
    suspend fun deleteTracksByFolder(folderUri: String)

    @Query("DELETE FROM tracks WHERE folderUri IS NULL")
    suspend fun deleteMediaStoreOnlyTracks()

    @Query("UPDATE tracks SET isFavorite = :favorite WHERE id = :trackId")
    suspend fun setFavorite(trackId: Long, favorite: Boolean)

    @Query("UPDATE tracks SET artworkUri = :artworkUri WHERE id = :trackId")
    suspend fun updateTrackArtwork(trackId: Long, artworkUri: String)

    @Query("UPDATE tracks SET playCount = playCount + 1, lastPlayedAtMs = :playedAtMs WHERE id = :trackId")
    suspend fun recordPlay(trackId: Long, playedAtMs: Long)

    @Query(
        """
        UPDATE tracks 
        SET bpm = :bpm, energy = :energy, musicalKey = :musicalKey, introEndMs = :introEndMs, outroStartMs = :outroStartMs 
        WHERE id = :trackId
        """
    )
    suspend fun updateAudioAnalysis(
        trackId: Long,
        bpm: Float,
        energy: Float,
        musicalKey: String?,
        introEndMs: Long,
        outroStartMs: Long
    )

    @Insert
    suspend fun insertPlayHistory(history: PlayHistoryEntity)
}

@Dao
interface MusicFolderDao {
    @Query("SELECT * FROM music_folders ORDER BY displayName COLLATE NOCASE ASC")
    fun observeFolders(): Flow<List<MusicFolderEntity>>

    @Query("SELECT * FROM music_folders")
    suspend fun getAllFolders(): List<MusicFolderEntity>

    @Query("SELECT * FROM music_folders WHERE uri = :uri LIMIT 1")
    suspend fun getFolder(uri: String): MusicFolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFolder(folder: MusicFolderEntity)

    @Query("UPDATE music_folders SET hasValidPermission = :valid WHERE uri = :uri")
    suspend fun updatePermissionState(uri: String, valid: Boolean)

    @Query("UPDATE music_folders SET trackCount = :count, lastScannedAtMs = :scannedAt WHERE uri = :uri")
    suspend fun updateScanStats(uri: String, count: Int, scannedAt: Long)

    @Query("UPDATE music_folders SET isDefaultDownloadFolder = (uri = :uri)")
    suspend fun setDefaultDownloadFolder(uri: String)

    @Query("DELETE FROM music_folders WHERE uri = :uri")
    suspend fun deleteFolder(uri: String)
}

@Dao
interface PlaylistDao {
    @Query(
        """
        SELECT * FROM playlists
        ORDER BY isPinned DESC,
                 CASE WHEN isPinned = 1 THEN pinnedAtMs ELSE 0 END ASC,
                 updatedAtMs DESC
        """
    )
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlists WHERE id = :id LIMIT 1")
    suspend fun getPlaylistById(id: Long): PlaylistEntity?

    @Query("SELECT * FROM playlists WHERE spotifyPlaylistId = :spotifyId LIMIT 1")
    suspend fun getBySpotifyId(spotifyId: String): PlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: PlaylistEntity): Long

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("UPDATE playlists SET name = :name, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String, updatedAtMs: Long = System.currentTimeMillis())

    @Query("UPDATE playlists SET isPinned = :isPinned, pinnedAtMs = :pinnedAtMs WHERE id = :id")
    suspend fun setPlaylistPinned(id: Long, isPinned: Boolean, pinnedAtMs: Long)

    @Query(
        """
        SELECT t.* FROM tracks t
        INNER JOIN playlist_tracks pt ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId
        ORDER BY pt.position ASC
        """
    )
    fun observeTracksForPlaylist(playlistId: Long): Flow<List<TrackEntity>>

    @Query("SELECT * FROM playlist_tracks WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getPlaylistCrossRefs(playlistId: Long): List<PlaylistTrackEntity>

    @Query("SELECT COALESCE(MAX(position), -1) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun getMaxPosition(playlistId: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistTracks(entries: List<PlaylistTrackEntity>)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun clearPlaylistTracks(playlistId: Long)

    @Query("DELETE FROM playlist_tracks WHERE playlistId = :playlistId AND trackId = :trackId")
    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: Long)

    @Query("SELECT COUNT(*) FROM playlist_tracks WHERE playlistId = :playlistId")
    suspend fun countTracksInPlaylist(playlistId: Long): Int

    @Query(
        """
        SELECT COALESCE(SUM(t.durationMs), 0) FROM tracks t
        INNER JOIN playlist_tracks pt ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId
        """
    )
    suspend fun sumDurationInPlaylist(playlistId: Long): Long

    @Query(
        """
        SELECT t.artworkUri FROM tracks t
        INNER JOIN playlist_tracks pt ON t.id = pt.trackId
        WHERE pt.playlistId = :playlistId AND t.artworkUri IS NOT NULL AND t.artworkUri != ''
        ORDER BY pt.position ASC
        LIMIT 1
        """
    )
    suspend fun getFirstTrackArtworkInPlaylist(playlistId: Long): String?

    @Query("SELECT * FROM playlists")
    suspend fun getAllPlaylistsSnapshot(): List<PlaylistEntity>

    @Update
    suspend fun updatePlaylist(playlist: PlaylistEntity)

    @Query("DELETE FROM playlist_tracks WHERE id IN (:entryIds)")
    suspend fun deletePlaylistTrackEntriesByIds(entryIds: List<Long>)

    @Query("UPDATE playlist_tracks SET trackId = :targetTrackId WHERE trackId = :sourceTrackId")
    suspend fun reassignPlaylistTrackId(sourceTrackId: Long, targetTrackId: Long)

    @Query("UPDATE playlists SET artworkUri = :artworkUri, updatedAtMs = :updatedAtMs WHERE id = :id")
    suspend fun updatePlaylistArtwork(id: Long, artworkUri: String, updatedAtMs: Long = System.currentTimeMillis())
}

@Dao
interface ArtistArtworkDao {
    @Query("SELECT * FROM artist_artwork_cache")
    fun observeAll(): Flow<List<ArtistArtworkEntity>>

    @Query("SELECT * FROM artist_artwork_cache WHERE artistKey = :artistKey LIMIT 1")
    suspend fun getByKey(artistKey: String): ArtistArtworkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ArtistArtworkEntity)
}
