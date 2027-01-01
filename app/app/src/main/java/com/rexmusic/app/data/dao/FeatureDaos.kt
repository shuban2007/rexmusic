package com.rexmusic.app.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.rexmusic.app.data.entity.DeviceAudioProfileEntity
import com.rexmusic.app.data.entity.DownloadJobEntity
import com.rexmusic.app.data.entity.LyricsCacheEntity
import com.rexmusic.app.data.entity.SpotifyAccountProfileEntity
import com.rexmusic.app.data.entity.SpotifyPlaylistEntity
import com.rexmusic.app.data.entity.SpotifyTrackCandidateEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics_cache WHERE trackKey = :trackKey LIMIT 1")
    suspend fun getByTrackKey(trackKey: String): LyricsCacheEntity?

    @Query("SELECT COUNT(*) FROM lyrics_cache")
    fun observeCachedCount(): Flow<Int>

    @Query("SELECT COALESCE(SUM(COALESCE(LENGTH(rawLrc), 0) + COALESCE(LENGTH(plainLyrics), 0)), 0) FROM lyrics_cache")
    fun observeCachedBytes(): Flow<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: LyricsCacheEntity)

    @Query("DELETE FROM lyrics_cache WHERE trackKey = :trackKey")
    suspend fun deleteByTrackKey(trackKey: String)

    @Query("DELETE FROM lyrics_cache")
    suspend fun clearAll()
}

@Dao
interface DeviceProfileDao {
    @Query("SELECT * FROM device_audio_profiles ORDER BY updatedAt DESC")
    fun observeAllProfiles(): Flow<List<DeviceAudioProfileEntity>>

    @Query("SELECT * FROM device_audio_profiles WHERE persistentDeviceKey = :deviceKey ORDER BY isDefault DESC, updatedAt DESC")
    fun observeProfilesForDevice(deviceKey: String): Flow<List<DeviceAudioProfileEntity>>

    @Query("SELECT * FROM device_audio_profiles WHERE persistentDeviceKey = :deviceKey ORDER BY isDefault DESC, updatedAt DESC LIMIT 1")
    suspend fun getActiveProfileForDevice(deviceKey: String): DeviceAudioProfileEntity?

    @Query("SELECT * FROM device_audio_profiles WHERE id = :id LIMIT 1")
    suspend fun getProfileById(id: Long): DeviceAudioProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: DeviceAudioProfileEntity): Long

    @Query("UPDATE device_audio_profiles SET isDefault = (id = :profileId) WHERE persistentDeviceKey = :deviceKey")
    suspend fun setDefaultForDevice(deviceKey: String, profileId: Long)

    @Query("DELETE FROM device_audio_profiles WHERE id = :id")
    suspend fun deleteProfile(id: Long)
}

@Dao
interface SpotifyImportDao {
    @Query("SELECT * FROM spotify_playlists ORDER BY lastSyncedAtMs DESC")
    fun observePlaylists(): Flow<List<SpotifyPlaylistEntity>>

    @Query("SELECT * FROM spotify_playlists WHERE sourceType = 'SPOTIFY' AND accountId = :accountId ORDER BY lastSyncedAtMs DESC")
    fun observePlaylistsForAccount(accountId: String): Flow<List<SpotifyPlaylistEntity>>

    @Query("SELECT * FROM spotify_playlists WHERE spotifyId = :spotifyId LIMIT 1")
    suspend fun getPlaylist(spotifyId: String): SpotifyPlaylistEntity?

    @Query("SELECT * FROM spotify_playlists WHERE sourceType = 'SPOTIFY' AND accountId = :accountId")
    suspend fun getPlaylistsSnapshotForAccount(accountId: String): List<SpotifyPlaylistEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylist(playlist: SpotifyPlaylistEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPlaylists(playlists: List<SpotifyPlaylistEntity>)

    @Query("UPDATE spotify_playlists SET snapshotId = :snapshotId, totalTracks = :totalTracks, lastSyncedAtMs = :syncedAtMs WHERE spotifyId = :spotifyId")
    suspend fun updatePlaylistSnapshot(
        spotifyId: String,
        snapshotId: String,
        totalTracks: Int,
        syncedAtMs: Long
    )

    @Query("UPDATE spotify_playlists SET isLocallyPinned = :pinned WHERE spotifyId = :spotifyId")
    suspend fun setPlaylistLocallyPinned(spotifyId: String, pinned: Boolean)

    @Query("DELETE FROM spotify_playlists WHERE spotifyId = :spotifyId")
    suspend fun deletePlaylistById(spotifyId: String)

    @Transaction
    suspend fun replaceCandidatesForPlaylist(
        playlistId: String,
        candidates: List<SpotifyTrackCandidateEntity>
    ) {
        clearCandidatesForPlaylist(playlistId)
        if (candidates.isNotEmpty()) upsertCandidates(candidates)
    }

    @Query("UPDATE spotify_playlists SET selectedForImport = :selected WHERE spotifyId = :spotifyId")
    suspend fun setPlaylistSelected(spotifyId: String, selected: Boolean)

    @Query("UPDATE spotify_playlists SET selectedForImport = :selected")
    suspend fun setAllPlaylistsSelected(selected: Boolean)

    @Query("DELETE FROM spotify_playlists")
    suspend fun clearAllPlaylists()

    @Query("DELETE FROM spotify_track_candidates")
    suspend fun clearAllCandidates()

    @Query("DELETE FROM spotify_playlists WHERE sourceType = 'SPOTIFY' AND accountId = :accountId")
    suspend fun clearPlaylistsForAccount(accountId: String)

    @Query("DELETE FROM spotify_track_candidates WHERE sourceType = 'SPOTIFY' AND accountId = :accountId")
    suspend fun clearCandidatesForAccount(accountId: String)

    @Transaction
    suspend fun clearAccountSnapshot(accountId: String) {
        clearCandidatesForAccount(accountId)
        clearPlaylistsForAccount(accountId)
    }

    @Transaction
    suspend fun replaceSyncedLibrarySnapshotForAccount(
        accountId: String,
        playlists: List<SpotifyPlaylistEntity>,
        candidates: List<SpotifyTrackCandidateEntity>
    ) {
        clearCandidatesForAccount(accountId)
        clearPlaylistsForAccount(accountId)
        clearCandidatesForAccount("")
        clearPlaylistsForAccount("")
        if (playlists.isNotEmpty()) upsertPlaylists(playlists)
        if (candidates.isNotEmpty()) upsertCandidates(candidates)
    }

    @Transaction
    suspend fun replaceSyncedLibrarySnapshot(
        playlists: List<SpotifyPlaylistEntity>,
        candidates: List<SpotifyTrackCandidateEntity>
    ) {
        clearAllCandidates()
        clearAllPlaylists()
        if (playlists.isNotEmpty()) upsertPlaylists(playlists)
        if (candidates.isNotEmpty()) upsertCandidates(candidates)
    }

    @Transaction
    suspend fun upsertPlaylistsAndPruneStaleForAccount(
        accountId: String,
        playlists: List<SpotifyPlaylistEntity>
    ) {
        val keepIds = playlists.map { it.spotifyId }.toSet()
        if (accountId.isNotBlank()) {
            val existingForAccount = getPlaylistsSnapshotForAccount(accountId)
            for (pl in existingForAccount) {
                if (pl.spotifyId !in keepIds) {
                    clearCandidatesForPlaylistAndAccount(pl.spotifyId, accountId)
                    deletePlaylistById(pl.spotifyId)
                }
            }
            // Also prune any orphaned blank-account rows from an interrupted legacy sync
            clearCandidatesForAccount("")
            clearPlaylistsForAccount("")
        }
        if (playlists.isNotEmpty()) {
            upsertPlaylists(playlists)
        }
    }

    @Transaction
    suspend fun replaceCandidatesForPlaylistSnapshot(
        playlistId: String,
        accountId: String,
        playlistEntity: SpotifyPlaylistEntity,
        candidates: List<SpotifyTrackCandidateEntity>
    ) {
        if (accountId.isNotBlank()) {
            clearCandidatesForPlaylistAndAccount(playlistId, accountId)
        } else {
            clearCandidatesForPlaylist(playlistId)
        }
        upsertPlaylist(playlistEntity)
        if (candidates.isNotEmpty()) {
            upsertCandidates(candidates)
        }
    }

    @Query("SELECT * FROM spotify_track_candidates WHERE playlistSpotifyId = :playlistId ORDER BY positionInPlaylist ASC")
    fun observeCandidatesForPlaylist(playlistId: String): Flow<List<SpotifyTrackCandidateEntity>>

    @Query("SELECT * FROM spotify_track_candidates ORDER BY playlistSpotifyId, positionInPlaylist ASC")
    fun observeAllCandidates(): Flow<List<SpotifyTrackCandidateEntity>>

    @Query("SELECT * FROM spotify_track_candidates WHERE sourceType = 'SPOTIFY' AND accountId = :accountId ORDER BY playlistSpotifyId, positionInPlaylist ASC")
    fun observeAllCandidatesForAccount(accountId: String): Flow<List<SpotifyTrackCandidateEntity>>

    @Query("SELECT * FROM spotify_track_candidates WHERE playlistSpotifyId = :playlistId ORDER BY positionInPlaylist ASC")
    suspend fun getCandidatesForPlaylistSnapshot(playlistId: String): List<SpotifyTrackCandidateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCandidates(candidates: List<SpotifyTrackCandidateEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCandidate(candidate: SpotifyTrackCandidateEntity)

    @Query("DELETE FROM spotify_track_candidates WHERE playlistSpotifyId = :playlistId AND spotifyTrackId = :spotifyTrackId")
    suspend fun deleteCandidateFromPlaylist(playlistId: String, spotifyTrackId: String)

    @Query("SELECT MIN(positionInPlaylist) FROM spotify_track_candidates WHERE playlistSpotifyId = :playlistId AND (:accountId = '' OR accountId = :accountId)")
    suspend fun getMinCandidatePosition(playlistId: String, accountId: String): Int?

    @Query("SELECT * FROM spotify_track_candidates WHERE playlistSpotifyId = :playlistId AND spotifyTrackId = :spotifyTrackId AND (:accountId = '' OR accountId = :accountId) LIMIT 1")
    suspend fun getCandidateInPlaylist(playlistId: String, spotifyTrackId: String, accountId: String): SpotifyTrackCandidateEntity?

    @Query("DELETE FROM spotify_track_candidates WHERE playlistSpotifyId = :playlistId AND (:accountId = '' OR accountId = :accountId)")
    suspend fun clearCandidatesForPlaylistAndAccount(playlistId: String, accountId: String)

    @Transaction
    suspend fun upsertLikedCandidateAtTop(candidate: SpotifyTrackCandidateEntity) {
        val existing = getCandidateInPlaylist(
            candidate.playlistSpotifyId,
            candidate.spotifyTrackId,
            candidate.accountId
        ) ?: getCandidateInPlaylist(
            candidate.playlistSpotifyId,
            candidate.spotifyTrackId,
            ""
        )
        if (existing != null) {
            // Preserve the song's original Liked Songs position so re-affirming an old like never jumps it to the top!
            upsertCandidate(
                existing.copy(
                    title = existing.title.ifBlank { candidate.title },
                    artist = existing.artist.ifBlank { candidate.artist },
                    album = existing.album.ifBlank { candidate.album },
                    albumArtist = existing.albumArtist.ifBlank { candidate.albumArtist },
                    durationMs = if (existing.durationMs > 0L) existing.durationMs else candidate.durationMs,
                    artworkUrl = existing.artworkUrl?.takeIf { it.isNotBlank() } ?: candidate.artworkUrl,
                    matchedLocalTrackId = existing.matchedLocalTrackId ?: candidate.matchedLocalTrackId,
                    accountId = candidate.accountId.ifBlank { existing.accountId }
                )
            )
            return
        }
        deleteCandidateFromPlaylist(candidate.playlistSpotifyId, candidate.spotifyTrackId)
        val topPos = (getMinCandidatePosition(candidate.playlistSpotifyId, candidate.accountId) ?: 1) - 1
        upsertCandidate(candidate.copy(id = 0L, positionInPlaylist = topPos))
    }

    @Transaction
    suspend fun replaceLikedSongsForAccount(
        accountId: String,
        candidates: List<SpotifyTrackCandidateEntity>,
        syncedAtMs: Long
    ) {
        clearCandidatesForPlaylist("__liked_songs__")
        val deduped = candidates
            .distinctBy { it.spotifyTrackId }
            .mapIndexed { idx, c ->
                c.copy(
                    id = 0L,
                    playlistSpotifyId = "__liked_songs__",
                    positionInPlaylist = idx,
                    sourceType = "SPOTIFY",
                    accountId = accountId
                )
            }
        if (deduped.isNotEmpty()) {
            upsertCandidates(deduped)
        }
        updatePlaylistSnapshot("__liked_songs__", "", deduped.size, syncedAtMs)
    }

    @Query("SELECT spotifyTrackId FROM spotify_track_candidates WHERE playlistSpotifyId = '__liked_songs__' AND (:accountId = '' OR accountId = :accountId)")
    suspend fun getLikedSpotifyTrackIdsSnapshot(accountId: String): List<String>

    @Query("DELETE FROM spotify_track_candidates WHERE playlistSpotifyId = :playlistId")
    suspend fun clearCandidatesForPlaylist(playlistId: String)

    @Query("UPDATE spotify_track_candidates SET approvedForDownload = :approved WHERE id = :candidateId")
    suspend fun setCandidateApproved(candidateId: Long, approved: Boolean)

    @Query("UPDATE spotify_track_candidates SET approvedForDownload = :approved WHERE matchedLocalTrackId IS NULL")
    suspend fun setAllUnmatchedCandidatesApproved(approved: Boolean)

    @Query("UPDATE spotify_track_candidates SET approvedForDownload = :approved WHERE playlistSpotifyId = :playlistId AND matchedLocalTrackId IS NULL")
    suspend fun setUnmatchedCandidatesApprovedForPlaylist(playlistId: String, approved: Boolean)

    @Query("UPDATE spotify_track_candidates SET approvedForDownload = :approved WHERE playlistSpotifyId IN (:playlistIds) AND matchedLocalTrackId IS NULL")
    suspend fun setUnmatchedCandidatesApprovedForPlaylistChunk(playlistIds: List<String>, approved: Boolean)

    @Transaction
    suspend fun setUnmatchedCandidatesApprovedForPlaylists(playlistIds: List<String>, approved: Boolean) {
        if (playlistIds.isEmpty()) return
        playlistIds.chunked(400).forEach { chunk ->
            setUnmatchedCandidatesApprovedForPlaylistChunk(chunk, approved)
        }
    }

    @Query("UPDATE spotify_track_candidates SET approvedForDownload = :approved WHERE id IN (:ids)")
    suspend fun setCandidatesApprovedChunk(ids: List<Long>, approved: Boolean)

    @Transaction
    suspend fun setCandidatesApprovedBatch(candidateIds: List<Long>, approved: Boolean) {
        if (candidateIds.isEmpty()) return
        candidateIds.chunked(400).forEach { chunk ->
            setCandidatesApprovedChunk(chunk, approved)
        }
    }

    @Query("UPDATE spotify_track_candidates SET matchedLocalTrackId = :trackId, matchStatus = :status, matchConfidence = :confidence, matchNotes = :notes WHERE id = :candidateId")
    suspend fun updateMatchResult(
        candidateId: Long,
        trackId: Long?,
        status: String,
        confidence: Float,
        notes: String
    )
}

@Dao
interface SpotifyAccountDao {
    @Query("SELECT * FROM spotify_account_profiles WHERE accountId = :accountId LIMIT 1")
    suspend fun getProfile(accountId: String): SpotifyAccountProfileEntity?

    @Query("SELECT * FROM spotify_account_profiles ORDER BY lastSyncedAtMs DESC LIMIT 1")
    fun observeLatestProfile(): Flow<SpotifyAccountProfileEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertProfile(profile: SpotifyAccountProfileEntity)

    @Query("DELETE FROM spotify_account_profiles WHERE accountId = :accountId")
    suspend fun deleteProfile(accountId: String)

    @Query("DELETE FROM spotify_account_profiles")
    suspend fun clearAllProfiles()
}

@Dao
interface DownloadJobDao {
    @Query("SELECT * FROM download_jobs ORDER BY createdAtMs DESC")
    fun observeAllJobs(): Flow<List<DownloadJobEntity>>

    @Query("SELECT * FROM download_jobs")
    suspend fun getAllJobsSnapshot(): List<DownloadJobEntity>

    @Query("SELECT * FROM download_jobs WHERE id = :id LIMIT 1")
    suspend fun getJobById(id: String): DownloadJobEntity?

    @Query("SELECT * FROM download_jobs WHERE status IN ('QUEUED', 'MATCHING', 'DOWNLOADING', 'PROCESSING')")
    suspend fun getActiveJobs(): List<DownloadJobEntity>

    @Query(
        "UPDATE download_jobs SET status = 'PAUSED', progress = 0.0, message = 'Paused by user', errorMessage = NULL, updatedAtMs = :now WHERE status IN ('QUEUED', 'MATCHING', 'DOWNLOADING', 'PROCESSING')"
    )
    suspend fun pauseAllActiveJobs(now: Long): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJob(job: DownloadJobEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertJobs(jobs: List<DownloadJobEntity>)

    @Query("DELETE FROM download_jobs WHERE id = :id")
    suspend fun deleteJob(id: String)

    @Query("DELETE FROM download_jobs WHERE status IN ('COMPLETED', 'FAILED', 'CANCELLED')")
    suspend fun clearFinishedJobs()

    @Query("DELETE FROM download_jobs")
    suspend fun deleteAllJobs(): Int
}
