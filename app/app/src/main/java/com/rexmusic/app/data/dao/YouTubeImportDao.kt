package com.rexmusic.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.rexmusic.app.data.entity.YouTubePlaylistEntity
import com.rexmusic.app.data.entity.YouTubeTrackCandidateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface YouTubeImportDao {

    @Query("SELECT * FROM ytm_playlists ORDER BY isLikedSongs DESC, title ASC")
    fun observePlaylists(): Flow<List<YouTubePlaylistEntity>>

    @Query("SELECT * FROM ytm_playlists ORDER BY isLikedSongs DESC, title ASC")
    suspend fun getPlaylistsSnapshot(): List<YouTubePlaylistEntity>

    @Query("SELECT * FROM ytm_playlists WHERE youtubePlaylistId = :id LIMIT 1")
    suspend fun getPlaylist(id: String): YouTubePlaylistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylists(items: List<YouTubePlaylistEntity>)

    @Query("UPDATE ytm_playlists SET selectedForImport = :selected WHERE youtubePlaylistId = :id")
    suspend fun setPlaylistSelection(id: String, selected: Boolean)

    @Query("UPDATE ytm_playlists SET selectedForImport = :selected")
    suspend fun setAllPlaylistsSelection(selected: Boolean)

    @Query("SELECT * FROM ytm_track_candidates ORDER BY playlistId ASC, positionInPlaylist ASC")
    fun observeCandidates(): Flow<List<YouTubeTrackCandidateEntity>>

    @Query("SELECT * FROM ytm_track_candidates ORDER BY playlistId ASC, positionInPlaylist ASC")
    suspend fun getCandidatesSnapshot(): List<YouTubeTrackCandidateEntity>

    @Query("SELECT * FROM ytm_track_candidates WHERE playlistId = :playlistId ORDER BY positionInPlaylist ASC")
    fun observeCandidatesForPlaylist(playlistId: String): Flow<List<YouTubeTrackCandidateEntity>>

    @Query("SELECT * FROM ytm_track_candidates WHERE playlistId = :playlistId ORDER BY positionInPlaylist ASC")
    suspend fun getCandidatesForPlaylistSnapshot(playlistId: String): List<YouTubeTrackCandidateEntity>

    @Query("SELECT videoId FROM ytm_track_candidates WHERE playlistId = :playlistId")
    suspend fun getVideoIdsForPlaylistSnapshot(playlistId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCandidates(items: List<YouTubeTrackCandidateEntity>)

    @Query("DELETE FROM ytm_track_candidates WHERE playlistId = :playlistId AND videoId = :videoId")
    suspend fun deleteCandidateFromPlaylist(playlistId: String, videoId: String)

    @Query("UPDATE ytm_playlists SET totalTracks = :totalTracks, lastSyncedAtMs = :updatedAtMs WHERE youtubePlaylistId = :playlistId")
    suspend fun updatePlaylistTrackCount(playlistId: String, totalTracks: Int, updatedAtMs: Long)

    @Query("UPDATE ytm_track_candidates SET selectedForDownload = :selected WHERE id = :id")
    suspend fun setCandidateSelection(id: String, selected: Boolean)

    @Query("UPDATE ytm_track_candidates SET selectedForDownload = :selected WHERE playlistId = :playlistId")
    suspend fun setCandidatesSelectionForPlaylist(playlistId: String, selected: Boolean)

    @Query("UPDATE ytm_track_candidates SET selectedForDownload = :selected")
    suspend fun setAllCandidatesSelection(selected: Boolean)

    @Query(
        "UPDATE ytm_track_candidates SET matchedLocalTrackId = :trackId, matchStatus = :status, matchConfidence = :confidence, matchNotes = :notes WHERE id = :candidateId"
    )
    suspend fun updateMatchResult(
        candidateId: String,
        trackId: Long?,
        status: String,
        confidence: Float,
        notes: String?
    )

    @Query("DELETE FROM ytm_track_candidates")
    suspend fun clearAllCandidates()

    @Query("DELETE FROM ytm_playlists")
    suspend fun clearAllPlaylists()

    @Transaction
    suspend fun replaceSyncedLibrarySnapshot(
        playlists: List<YouTubePlaylistEntity>,
        candidates: List<YouTubeTrackCandidateEntity>
    ) {
        clearAllCandidates()
        clearAllPlaylists()
        upsertPlaylists(playlists)
        upsertCandidates(candidates)
    }

    @Transaction
    suspend fun deleteAllYouTubeData() {
        clearAllCandidates()
        clearAllPlaylists()
    }
}
