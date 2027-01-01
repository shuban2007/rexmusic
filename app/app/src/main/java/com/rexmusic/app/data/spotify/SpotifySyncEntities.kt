package com.rexmusic.app.data.spotify

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

enum class SpotifySyncState {
    SYNCED,
    PENDING_ADD,
    PENDING_REMOVE
}

enum class SpotifyMutationEntityType {
    LIKE,
    ALBUM_SAVE,
    ARTIST_FOLLOW,
    PLAYLIST_CREATE,
    PLAYLIST_META,
    PLAYLIST_TRACKS,
    PLAYLIST_FOLLOW,
    PLAYLIST_COVER_JPEG
}

enum class SpotifyMutationStatus {
    PENDING,
    IN_PROGRESS,
    FAILED,
    DONE
}

@Entity(
    tableName = "spotify_track_likes",
    primaryKeys = ["accountId", "trackId"],
    indices = [
        Index(value = ["accountId", "addedAt"]),
        Index(value = ["syncState"])
    ]
)
data class TrackLikeEntity(
    val accountId: String = "",
    val trackId: String,
    val addedAt: Long = System.currentTimeMillis(),
    val syncState: String = SpotifySyncState.SYNCED.name,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val durationMs: Long = 0L,
    val artworkUrl: String? = null
)

@Entity(
    tableName = "spotify_followed_artists",
    primaryKeys = ["accountId", "artistId"],
    indices = [Index(value = ["syncState"])]
)
data class FollowedArtistEntity(
    val accountId: String = "",
    val artistId: String,
    val name: String = "",
    val artworkUrl: String? = null,
    val syncState: String = SpotifySyncState.SYNCED.name,
    val updatedAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "spotify_pending_mutations",
    indices = [
        Index(value = ["targetId", "createdAt"]),
        Index(value = ["status", "createdAt"]),
        Index(value = ["accountId", "status"])
    ]
)
data class PendingMutationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val accountId: String = "",
    val entityType: String,
    val targetId: String,
    val payloadJson: String,
    val createdAt: Long = System.currentTimeMillis(),
    val retryCount: Int = 0,
    val status: String = SpotifyMutationStatus.PENDING.name,
    val errorMessage: String? = null
)

@Dao
interface SpotifySyncDao {
    // --- Liked Tracks ---
    @Query("SELECT * FROM spotify_track_likes WHERE accountId = :accountId ORDER BY addedAt DESC")
    fun observeTrackLikes(accountId: String): Flow<List<TrackLikeEntity>>

    @Query("SELECT * FROM spotify_track_likes WHERE accountId = :accountId OR (:accountId != '' AND accountId = '') ORDER BY addedAt DESC")
    fun observeTrackLikesForActiveSession(accountId: String): Flow<List<TrackLikeEntity>>

    @Query("SELECT * FROM spotify_track_likes WHERE accountId = :accountId")
    suspend fun getTrackLikesSnapshot(accountId: String): List<TrackLikeEntity>

    @Query("SELECT * FROM spotify_track_likes WHERE accountId = :accountId OR (:accountId != '' AND accountId = '')")
    suspend fun getTrackLikesSnapshotForActiveSession(accountId: String): List<TrackLikeEntity>

    @Query("SELECT * FROM spotify_track_likes WHERE accountId = :accountId AND trackId = :trackId LIMIT 1")
    suspend fun getTrackLike(accountId: String, trackId: String): TrackLikeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackLike(entity: TrackLikeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrackLikes(entities: List<TrackLikeEntity>)

    @Query("DELETE FROM spotify_track_likes WHERE accountId = :accountId AND trackId = :trackId")
    suspend fun deleteTrackLike(accountId: String, trackId: String)

    @Query("DELETE FROM spotify_track_likes WHERE accountId = :accountId AND syncState = 'SYNCED' AND trackId NOT IN (:remoteIds)")
    suspend fun deleteMissingSyncedLikesChunk(accountId: String, remoteIds: List<String>)

    @Query("DELETE FROM spotify_track_likes WHERE accountId = :accountId AND syncState = 'SYNCED'")
    suspend fun deleteAllSyncedLikes(accountId: String)

    @Query("DELETE FROM spotify_track_likes WHERE accountId = :accountId")
    suspend fun clearTrackLikesForAccount(accountId: String)

    // --- Followed Artists ---
    @Query("SELECT * FROM spotify_followed_artists WHERE accountId = :accountId ORDER BY name COLLATE NOCASE ASC")
    fun observeFollowedArtists(accountId: String): Flow<List<FollowedArtistEntity>>

    @Query("SELECT * FROM spotify_followed_artists WHERE accountId = :accountId")
    suspend fun getFollowedArtistsSnapshot(accountId: String): List<FollowedArtistEntity>

    @Query("SELECT * FROM spotify_followed_artists WHERE accountId = :accountId AND artistId = :artistId LIMIT 1")
    suspend fun getFollowedArtist(accountId: String, artistId: String): FollowedArtistEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFollowedArtist(entity: FollowedArtistEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFollowedArtists(entities: List<FollowedArtistEntity>)

    @Query("DELETE FROM spotify_followed_artists WHERE accountId = :accountId AND artistId = :artistId")
    suspend fun deleteFollowedArtist(accountId: String, artistId: String)

    @Query("DELETE FROM spotify_followed_artists WHERE accountId = :accountId AND syncState = 'SYNCED'")
    suspend fun deleteAllSyncedFollowedArtists(accountId: String)

    @Query("DELETE FROM spotify_followed_artists WHERE accountId = :accountId")
    suspend fun clearFollowedArtistsForAccount(accountId: String)

    @Transaction
    suspend fun reconcileSyncedFollowedArtists(
        accountId: String,
        remoteArtists: List<FollowedArtistEntity>
    ) {
        val localAll = getFollowedArtistsSnapshot(accountId)
        val pendingIds = localAll.filter { it.syncState != SpotifySyncState.SYNCED.name }.map { it.artistId }.toSet()
        deleteAllSyncedFollowedArtists(accountId)
        val toInsert = remoteArtists.filterNot { it.artistId in pendingIds }
        if (toInsert.isNotEmpty()) upsertFollowedArtists(toInsert)
    }

    // --- Pending Mutations Queue ---
    @Query("SELECT * FROM spotify_pending_mutations WHERE accountId = :accountId AND status IN ('PENDING', 'IN_PROGRESS') ORDER BY createdAt ASC, id ASC")
    suspend fun getPendingMutationsFifo(accountId: String): List<PendingMutationEntity>

    @Query("SELECT * FROM spotify_pending_mutations WHERE status IN ('PENDING', 'IN_PROGRESS') ORDER BY createdAt ASC, id ASC")
    suspend fun getAllPendingMutationsFifo(): List<PendingMutationEntity>

    @Query("SELECT * FROM spotify_pending_mutations WHERE status = 'PENDING' ORDER BY createdAt ASC, id ASC")
    fun observePendingMutations(): Flow<List<PendingMutationEntity>>

    @Query("SELECT COUNT(*) FROM spotify_pending_mutations WHERE accountId = :accountId AND status IN ('PENDING', 'IN_PROGRESS')")
    fun observePendingMutationCount(accountId: String): Flow<Int>

    @Query("SELECT * FROM spotify_pending_mutations WHERE targetId = :targetId AND status IN ('PENDING', 'IN_PROGRESS') ORDER BY createdAt ASC, id ASC")
    suspend fun getPendingForTarget(targetId: String): List<PendingMutationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMutation(entity: PendingMutationEntity): Long

    @Query("UPDATE spotify_pending_mutations SET status = :status, retryCount = :retryCount, errorMessage = :errorMessage WHERE id = :id")
    suspend fun updateMutationState(
        id: Long,
        status: String,
        retryCount: Int,
        errorMessage: String? = null
    )

    @Query("DELETE FROM spotify_pending_mutations WHERE id = :id")
    suspend fun deleteMutation(id: Long)

    @Query("DELETE FROM spotify_pending_mutations WHERE status = 'DONE'")
    suspend fun pruneDoneMutations()

    @Query("DELETE FROM spotify_pending_mutations WHERE accountId = :accountId")
    suspend fun clearMutationsForAccount(accountId: String)

    // --- Account wipe helper ---
    @Transaction
    suspend fun clearSyncTablesForAccount(accountId: String) {
        clearTrackLikesForAccount(accountId)
        clearFollowedArtistsForAccount(accountId)
        clearMutationsForAccount(accountId)
    }
}
