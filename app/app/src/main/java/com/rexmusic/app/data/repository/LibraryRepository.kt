package com.rexmusic.app.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.dao.ArtistArtworkDao
import com.rexmusic.app.data.dao.MusicFolderDao
import com.rexmusic.app.data.dao.PlaylistDao
import com.rexmusic.app.data.dao.TrackDao
import com.rexmusic.app.data.entity.MusicFolderEntity
import com.rexmusic.app.data.entity.PlayHistoryEntity
import com.rexmusic.app.data.entity.PlaylistEntity
import com.rexmusic.app.data.entity.PlaylistTrackEntity
import com.rexmusic.app.data.entity.TrackEntity
import com.rexmusic.app.data.entity.toDomain
import com.rexmusic.app.data.entity.toEntity
import com.rexmusic.app.data.media.AudioMetadataExtractor
import com.rexmusic.app.data.media.DeezerArtistArtworkService
import com.rexmusic.app.data.storage.MediaStoreScanner
import com.rexmusic.app.data.storage.SafMusicScanner
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.AlbumSummary
import com.rexmusic.app.domain.model.ArtistSummary
import com.rexmusic.app.domain.model.DuplicateGroup
import com.rexmusic.app.domain.model.GenreSummary
import com.rexmusic.app.domain.model.GenreTrackSortMode
import com.rexmusic.app.domain.model.LibraryScanMode
import com.rexmusic.app.domain.model.LibraryScanProgress
import com.rexmusic.app.domain.model.MusicFolder
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.TrackSortOrder
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LibraryRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val trackDao: TrackDao,
    private val folderDao: MusicFolderDao,
    private val playlistDao: PlaylistDao,
    private val artistArtworkDao: ArtistArtworkDao,
    private val deezerArtistService: DeezerArtistArtworkService,
    private val safScanner: SafMusicScanner,
    private val mediaStoreScanner: MediaStoreScanner,
    private val metadataExtractor: AudioMetadataExtractor,
    private val prefsRepo: UserPreferencesRepository
) {
    data class RemovedFolderEvent(val folderUri: String, val folderName: String)

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanMutex = Mutex()
    private val reconcileMutex = Mutex()
    private val _scanProgress = MutableStateFlow(LibraryScanProgress())
    val scanProgress: StateFlow<LibraryScanProgress> = _scanProgress.asStateFlow()

    private val _folderRemovedEvents = MutableSharedFlow<RemovedFolderEvent>(extraBufferCapacity = 8)
    val folderRemovedEvents: SharedFlow<RemovedFolderEvent> = _folderRemovedEvents.asSharedFlow()

    private val rawTracks: Flow<List<Track>> = trackDao.observeAllTracks()
        .map { list -> list.map { it.toDomain() } }

    val allTracks: Flow<List<Track>> = rawTracks
        .map { list -> LibraryMetadataEngine.deduplicateTracks(list) }
    val favorites: Flow<List<Track>> = trackDao.observeFavorites()
        .map { list -> LibraryMetadataEngine.deduplicateTracks(list.map { it.toDomain() }) }
    val recentlyPlayed: Flow<List<Track>> = trackDao.observeRecentlyPlayed(100)
        .map { list -> LibraryMetadataEngine.deduplicateTracks(list.map { it.toDomain() }).take(25) }
    val mostPlayed: Flow<List<Track>> = trackDao.observeMostPlayed(100)
        .map { list -> LibraryMetadataEngine.deduplicateTracks(list.map { it.toDomain() }).take(25) }
    val recentlyAdded: Flow<List<Track>> = trackDao.observeRecentlyAdded(100)
        .map { list -> LibraryMetadataEngine.deduplicateTracks(list.map { it.toDomain() }).take(25) }
    val folders: Flow<List<MusicFolder>> = folderDao.observeFolders().map { list ->
        list.map { folder ->
            val valid = safScanner.hasPersistedReadPermission(Uri.parse(folder.uri))
            folder.toDomain().copy(hasValidPermission = valid)
        }
    }

    val albums: Flow<List<AlbumSummary>> = allTracks.map { tracks ->
        LibraryMetadataEngine.buildAlbums(tracks)
    }

    val artists: Flow<List<ArtistSummary>> = combine(
        allTracks,
        artistArtworkDao.observeAll()
    ) { tracks, cachedList ->
        val cachedByKey = cachedList.associateBy { it.artistKey }
        LibraryMetadataEngine.buildArtists(tracks).map { artist ->
            val key = LibraryMetadataEngine.normalizeMatchKey(artist.artist)
            val cachedUrl = DeezerArtistArtworkService.resolveCachedUri(cachedByKey[key])
            if (!cachedUrl.isNullOrBlank()) {
                artist.copy(artworkUri = cachedUrl)
            } else {
                artist
            }
        }
    }

    init {
        repoScope.launch {
            runCatching { healMissingArtworkAndCleanupPlaylists() }
        }
        repoScope.launch {
            allTracks.collect { tracks ->
                if (tracks.isNotEmpty()) {
                    val primaryArtists = LibraryMetadataEngine.buildArtists(tracks).map { it.artist }
                    deezerArtistService.prefetchArtists(primaryArtists)
                }
            }
        }
    }

    suspend fun ensureArtistPortrait(artistName: String, forceRefresh: Boolean = false) {
        deezerArtistService.ensureArtistArtwork(artistName, forceRefresh = forceRefresh)
    }

    suspend fun refreshArtistPortraits() {
        val currentArtists = LibraryMetadataEngine.buildArtists(allTracks.first()).map { it.artist }
        deezerArtistService.prefetchArtists(currentArtists, forceRefresh = true)
    }

    val downloadedTracks: Flow<List<Track>> = allTracks.map { tracks ->
        tracks.filter {
            it.folderUri == REX_DOWNLOADS_FOLDER_URI ||
                it.folderName.contains("RexMusic", ignoreCase = true) ||
                it.folderName.contains("SpotiDown", ignoreCase = true)
        }
    }

    private val _selectedGenres = MutableStateFlow<List<String>>(emptyList())
    val selectedGenres: StateFlow<List<String>> = _selectedGenres.asStateFlow()

    private val _genreSortMode = MutableStateFlow(GenreTrackSortMode.SELECTED_ORDER)
    val genreSortMode: StateFlow<GenreTrackSortMode> = _genreSortMode.asStateFlow()

    val genres: Flow<List<GenreSummary>> = allTracks.map { tracks ->
        tracks.mapNotNull { it.genre.takeIf { g -> g.isNotBlank() }?.let { g -> g to it } }
            .groupBy({ it.first }, { it.second })
            .map { (genre, items) -> GenreSummary(genre, items.size) }
            .sortedByDescending { it.trackCount }
    }

    val genreFilteredTracks: Flow<List<Track>> = combine(
        allTracks,
        _selectedGenres,
        _genreSortMode
    ) { tracks, selected, mode ->
        LibraryMetadataEngine.filterAndSortTracksByGenres(tracks, selected, mode)
    }

    fun toggleGenreSelection(genre: String) {
        val clean = LibraryMetadataEngine.cleanDisplayText(genre)
        if (clean.isBlank()) return
        val cur = _selectedGenres.value.toMutableList()
        val existingIdx = cur.indexOfFirst { it.equals(clean, ignoreCase = true) }
        if (existingIdx >= 0) {
            cur.removeAt(existingIdx)
        } else {
            cur.add(clean)
        }
        _selectedGenres.value = cur
    }

    fun removeSelectedGenre(genre: String) {
        val clean = LibraryMetadataEngine.cleanDisplayText(genre)
        _selectedGenres.value = _selectedGenres.value.filterNot { it.equals(clean, ignoreCase = true) }
    }

    fun moveSelectedGenre(fromIndex: Int, toIndex: Int) {
        val cur = _selectedGenres.value.toMutableList()
        if (fromIndex !in cur.indices || toIndex !in cur.indices || fromIndex == toIndex) return
        val item = cur.removeAt(fromIndex)
        cur.add(toIndex, item)
        _selectedGenres.value = cur
    }

    fun clearSelectedGenres() {
        _selectedGenres.value = emptyList()
    }

    fun setGenreSortMode(mode: GenreTrackSortMode) {
        _genreSortMode.value = mode
    }

    val playlists: Flow<List<Playlist>> = playlistDao.observePlaylists().map { list ->
        val raw = list.map { entity ->
            val count = playlistDao.countTracksInPlaylist(entity.id)
            val duration = playlistDao.sumDurationInPlaylist(entity.id)
            val resolvedArt = entity.artworkUri?.takeIf { LibraryMetadataEngine.hasUsableArtworkUri(it) }
                ?: playlistDao.getFirstTrackArtworkInPlaylist(entity.id)?.takeIf { LibraryMetadataEngine.hasUsableArtworkUri(it) }
                ?: entity.artworkUri?.takeIf { it.isNotBlank() }
                ?: playlistDao.getFirstTrackArtworkInPlaylist(entity.id)
            entity.copy(artworkUri = resolvedArt)
                .toDomain(trackCount = count, totalDurationMs = duration)
        }
        LibraryMetadataEngine.deduplicatePlaylists(raw)
    }

    val duplicates: Flow<List<DuplicateGroup>> = rawTracks.map { tracks ->
        tracks.filter { it.contentHash.isNotBlank() }
            .groupBy { it.contentHash }
            .filter { it.value.size > 1 }
            .map { (hash, group) -> DuplicateGroup(hash, group) }
    }

    fun observeTracksSorted(order: TrackSortOrder): Flow<List<Track>> = allTracks.map { tracks ->
        when (order) {
            TrackSortOrder.TITLE_ASC -> tracks.sortedBy { it.title.lowercase() }
            TrackSortOrder.ARTIST_ASC -> tracks.sortedBy { it.artist.lowercase() }
            TrackSortOrder.ALBUM_ASC -> tracks.sortedBy { it.album.lowercase() }
            TrackSortOrder.DATE_ADDED_DESC -> tracks.sortedByDescending { it.dateAddedSec }
            TrackSortOrder.DURATION_DESC -> tracks.sortedByDescending { it.durationMs }
            TrackSortOrder.MOST_PLAYED -> tracks.sortedByDescending { it.playCount }
        }
    }

    fun searchTracks(query: String): Flow<List<Track>> {
        if (query.isBlank()) return allTracks
        return trackDao.searchTracks(query.trim())
            .map { list -> LibraryMetadataEngine.deduplicateTracks(list.map { it.toDomain() }) }
    }

    fun observeTracksForPlaylist(playlistId: Long): Flow<List<Track>> =
        playlistDao.observeTracksForPlaylist(playlistId)
            .map { list -> LibraryMetadataEngine.deduplicateTracks(list.map { it.toDomain() }) }

    fun observeTracksInFolder(folderUri: String): Flow<List<Track>> =
        trackDao.observeTracksInFolder(folderUri)
            .map { list -> LibraryMetadataEngine.deduplicateTracks(list.map { it.toDomain() }) }

    fun observeTracksForAlbum(albumName: String, albumArtist: String): Flow<List<Track>> =
        allTracks.map { tracks -> LibraryMetadataEngine.tracksForAlbum(tracks, albumName, albumArtist) }

    fun observeTracksForArtist(artistName: String): Flow<List<Track>> =
        allTracks.map { tracks -> LibraryMetadataEngine.tracksForArtist(tracks, artistName) }

    fun observeAlbumsForArtist(artistName: String): Flow<List<AlbumSummary>> =
        allTracks.map { tracks ->
            val artistTracks = LibraryMetadataEngine.tracksForArtist(tracks, artistName)
            LibraryMetadataEngine.buildAlbums(artistTracks)
        }

    suspend fun getTrackById(id: Long): Track? = trackDao.getTrackById(id)?.toDomain()

    suspend fun findAlbumFallbackArtworkUri(track: Track): String? = withContext(Dispatchers.IO) {
        val albumKey = LibraryMetadataEngine.normalizeMatchKey(track.album)
        if (albumKey.isBlank()) return@withContext null
        trackDao.getAllTracksSnapshot()
            .firstOrNull { cand ->
                cand.id != track.id &&
                    LibraryMetadataEngine.normalizeMatchKey(cand.album) == albumKey &&
                    LibraryMetadataEngine.hasUsableArtworkUri(cand.artworkUri) &&
                    !cand.artworkUri.orEmpty().startsWith("content://media/external/audio/albumart", ignoreCase = true)
            }?.artworkUri
    }

    suspend fun cacheAndPersistHealedArtwork(
        track: Track,
        rawBytes: ByteArray?,
        siblingArtUri: String?
    ): String? = withContext(Dispatchers.IO) {
        val resolvedUri = rawBytes?.let { bytes ->
            metadataExtractor.saveArtworkBytes(bytes, track.album, track.artist)
        } ?: siblingArtUri?.takeIf { LibraryMetadataEngine.hasUsableArtworkUri(it) }
            ?: return@withContext null
        if (resolvedUri != track.artworkUri) {
            runCatching { trackDao.updateTrackArtwork(track.id, resolvedUri) }
        }
        resolvedUri
    }

    suspend fun addSafFolder(treeUri: Uri): MusicFolder = withContext(Dispatchers.IO) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }.onFailure {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }
        val (displayName, location) = safScanner.resolveFolderDisplayAndLocation(treeUri)
        val existing = folderDao.getFolder(treeUri.toString())
        val entity = MusicFolderEntity(
            uri = treeUri.toString(),
            displayName = displayName,
            locationSummary = location,
            trackCount = existing?.trackCount ?: 0,
            lastScannedAtMs = existing?.lastScannedAtMs ?: 0L,
            hasValidPermission = true,
            isDefaultDownloadFolder = existing?.isDefaultDownloadFolder ?: (folderDao.getAllFolders().isEmpty())
        )
        folderDao.upsertFolder(entity)
        prefsRepo.setLastSelectedFolderUri(treeUri.toString())
        rescanFolder(treeUri.toString())
        (folderDao.getFolder(treeUri.toString()) ?: entity).toDomain()
    }

    suspend fun reauthorizeFolder(treeUri: Uri) {
        addSafFolder(treeUri)
    }

    suspend fun removeFolder(folderUri: String) = withContext(Dispatchers.IO) {
        val folderName = runCatching { folderDao.getFolder(folderUri)?.displayName }.getOrNull() ?: "Music Folder"
        _folderRemovedEvents.emit(RemovedFolderEvent(folderUri, folderName))
        runCatching { trackDao.deleteTracksByFolder(folderUri) }
        runCatching { folderDao.deleteFolder(folderUri) }
        runCatching {
            val parsed = Uri.parse(folderUri)
            context.contentResolver.releasePersistableUriPermission(
                parsed,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        runCatching {
            val parsed = Uri.parse(folderUri)
            context.contentResolver.releasePersistableUriPermission(
                parsed,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
    }

    suspend fun setDefaultDownloadFolder(folderUri: String) {
        folderDao.setDefaultDownloadFolder(folderUri)
    }

    suspend fun rescanFolder(folderUri: String) = scanMutex.withLock {
        val folder = folderDao.getFolder(folderUri) ?: return@withLock
        _scanProgress.value = LibraryScanProgress(
            isScanning = true,
            currentFolderName = folder.displayName
        )
        try {
            val result = safScanner.scanFolder(folder) { progress ->
                _scanProgress.value = progress
            }
            reconcileUnifiedLibraryAndHealArtwork()
            _scanProgress.value = LibraryScanProgress(
                isScanning = false,
                currentFolderName = result.folderName,
                scannedFiles = result.totalIndexed,
                indexedTracks = result.totalIndexed,
                addedTracks = result.addedCount,
                removedTracks = result.removedCount,
                lastError = if (result.permissionRevoked) "Folder access was revoked" else null
            )
        } catch (e: Exception) {
            _scanProgress.value = LibraryScanProgress(
                isScanning = false,
                lastError = e.message ?: "Scan failed"
            )
        }
    }

    suspend fun rescanAll() = scanMutex.withLock {
        val prefs = prefsRepo.preferences.first()
        val folders = folderDao.getAllFolders()
        _scanProgress.value = LibraryScanProgress(isScanning = true, currentFolderName = "Starting scan...")
        var totalAdded = 0
        var totalRemoved = 0
        var totalIndexed = 0
        try {
            for (folder in folders) {
                val res = safScanner.scanFolder(folder) { progress ->
                    _scanProgress.value = progress
                }
                totalAdded += res.addedCount
                totalRemoved += res.removedCount
                totalIndexed += res.totalIndexed
            }
            if (prefs.scanMode == LibraryScanMode.SELECTED_AND_MEDIASTORE) {
                totalIndexed += mediaStoreScanner.scanDeviceMediaStore { progress ->
                    _scanProgress.value = progress
                }
            } else {
                trackDao.deleteMediaStoreOnlyTracks()
            }
            reconcileUnifiedLibraryAndHealArtwork()
            _scanProgress.value = LibraryScanProgress(
                isScanning = false,
                indexedTracks = totalIndexed,
                addedTracks = totalAdded,
                removedTracks = totalRemoved
            )
        } catch (e: Exception) {
            _scanProgress.value = LibraryScanProgress(
                isScanning = false,
                lastError = e.message ?: "Library scan error"
            )
        }
    }

    suspend fun toggleFavorite(trackId: Long, isFavorite: Boolean) {
        trackDao.setFavorite(trackId, isFavorite)
    }

    suspend fun recordPlayback(trackId: Long, durationListenedMs: Long = 0L, completed: Boolean = false) {
        runCatching {
            if (trackDao.getTrackById(trackId) == null) return
            val now = System.currentTimeMillis()
            trackDao.recordPlay(trackId, now)
            trackDao.insertPlayHistory(
                PlayHistoryEntity(
                    trackId = trackId,
                    playedAtMs = now,
                    durationListenedMs = durationListenedMs,
                    completed = completed
                )
            )
        }
    }

    suspend fun createPlaylist(
        name: String,
        description: String = "",
        spotifyId: String? = null,
        artworkUri: String? = null
    ): Long {
        val cleanName = name.trim().ifBlank { "Untitled Playlist" }
        val cleanSpId = spotifyId?.trim()?.takeIf { it.isNotBlank() }
        val cleanArt = artworkUri?.trim()?.takeIf { it.isNotBlank() }
        val targetNormKey = LibraryMetadataEngine.normalizeMatchKey(cleanName)

        val existing = cleanSpId?.let { playlistDao.getBySpotifyId(it) }
            ?: playlistDao.getAllPlaylistsSnapshot().firstOrNull {
                targetNormKey.isNotBlank() && LibraryMetadataEngine.normalizeMatchKey(it.name) == targetNormKey
            }

        val now = System.currentTimeMillis()
        if (existing != null) {
            val cleanLowerOrUpper = cleanName == cleanName.lowercase() || cleanName == cleanName.uppercase()
            val existingMixed = existing.name != existing.name.lowercase() && existing.name != existing.name.uppercase()
            val preservedName = if (existing.name.isNotBlank() && existingMixed && cleanLowerOrUpper) {
                existing.name
            } else {
                cleanName
            }
            playlistDao.updatePlaylist(
                existing.copy(
                    name = preservedName,
                    description = description.ifBlank { existing.description },
                    artworkUri = existing.artworkUri?.takeIf { it.isNotBlank() } ?: cleanArt,
                    spotifyPlaylistId = existing.spotifyPlaylistId ?: cleanSpId,
                    isSpotifySynced = existing.isSpotifySynced || cleanSpId != null,
                    updatedAtMs = now
                )
            )
            return existing.id
        }

        return playlistDao.upsertPlaylist(
            PlaylistEntity(
                name = cleanName,
                description = description,
                artworkUri = cleanArt,
                spotifyPlaylistId = cleanSpId,
                isSpotifySynced = cleanSpId != null,
                createdAtMs = now,
                updatedAtMs = now
            )
        )
    }

    suspend fun renamePlaylist(playlistId: Long, newName: String) {
        playlistDao.renamePlaylist(playlistId, newName.trim().ifBlank { return })
    }

    suspend fun setPlaylistPinned(playlistId: Long, pinned: Boolean) {
        val existing = playlistDao.getPlaylistById(playlistId) ?: return
        val pinnedAt = if (pinned) {
            if (existing.isPinned && existing.pinnedAtMs > 0L) existing.pinnedAtMs else System.currentTimeMillis()
        } else 0L
        playlistDao.setPlaylistPinned(playlistId, pinned, pinnedAt)
    }

    suspend fun deletePlaylist(playlistId: Long) {
        playlistDao.deletePlaylist(playlistId)
    }

    suspend fun addTracksToPlaylist(playlistId: Long, trackIds: List<Long>) {
        if (trackIds.isEmpty()) return
        val existingCrossRefs = playlistDao.getPlaylistCrossRefs(playlistId)
        val existingTrackIds = existingCrossRefs.map { it.trackId }.toHashSet()
        val existingTracks = existingTrackIds.mapNotNull { tid -> trackDao.getTrackById(tid)?.toDomain() }.toMutableList()
        var pos = (existingCrossRefs.maxOfOrNull { it.position } ?: -1) + 1
        val entries = mutableListOf<PlaylistTrackEntity>()
        for (tid in trackIds.distinct()) {
            if (!existingTrackIds.add(tid)) continue
            val candidateTrack = trackDao.getTrackById(tid)?.toDomain() ?: continue
            if (existingTracks.any { LibraryMetadataEngine.areSameCanonicalTrack(it, candidateTrack) }) {
                continue
            }
            existingTracks.add(candidateTrack)
            entries.add(
                PlaylistTrackEntity(
                    playlistId = playlistId,
                    trackId = tid,
                    position = pos++
                )
            )
        }
        if (entries.isNotEmpty()) {
            playlistDao.insertPlaylistTracks(entries)
        }
    }

    suspend fun replacePlaylistTracks(playlistId: Long, trackIds: List<Long>) {
        playlistDao.clearPlaylistTracks(playlistId)
        val seenTracks = mutableListOf<Track>()
        val entries = mutableListOf<PlaylistTrackEntity>()
        var pos = 0
        for (tid in trackIds.distinct()) {
            val candidateTrack = trackDao.getTrackById(tid)?.toDomain() ?: continue
            if (seenTracks.any { LibraryMetadataEngine.areSameCanonicalTrack(it, candidateTrack) }) {
                continue
            }
            seenTracks.add(candidateTrack)
            entries.add(PlaylistTrackEntity(playlistId = playlistId, trackId = tid, position = pos++))
        }
        if (entries.isNotEmpty()) {
            playlistDao.insertPlaylistTracks(entries)
        }
    }

    suspend fun removeTrackFromPlaylist(playlistId: Long, trackId: Long) {
        playlistDao.removeTrackFromPlaylist(playlistId, trackId)
    }

    suspend fun removeYouTubeSyncedPlaylists() = withContext(Dispatchers.IO) {
        val all = playlistDao.getAllPlaylistsSnapshot()
        for (pl in all) {
            if (pl.spotifyPlaylistId?.startsWith("ytm_") == true) {
                runCatching {
                    playlistDao.clearPlaylistTracks(pl.id)
                    playlistDao.deletePlaylist(pl.id)
                }
            }
        }
    }

    /**
     * Non-destructive startup healing pass: restores deleted local cached artwork files
     * from original audio tags read-only and deduplicates playlist cross-references & playlist rows.
     */
    suspend fun healMissingArtworkAndCleanupPlaylists() = reconcileMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching { reconcilePlaylistsAndHealArtworkInternal() }
        }
    }

    /**
     * Unified reconciliation & self-healing pass on scan:
     * 1. Merges duplicate Track rows (preserving favorites, play history, playlists & richest metadata)
     * 2. Eliminates duplicate entries within playlists and duplicate playlist rows
     * 3. Non-destructively restores broken/missing local artwork from original audio tags read-only
     */
    suspend fun reconcileUnifiedLibraryAndHealArtwork() = reconcileMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val rawEntities = trackDao.getAllTracksSnapshot()
                if (rawEntities.isEmpty()) return@runCatching

                val rawTracks = rawEntities.map { it.toDomain() }
                val survivors = ArrayList<Track>(rawTracks.size)
                val titleBuckets = HashMap<String, MutableList<Int>>(rawTracks.size)
                val duplicateToSurvivorId = LinkedHashMap<Long, Long>()

                val orderedByQuality = rawTracks.sortedByDescending { LibraryMetadataEngine.scoreTrackQuality(it) }
                for (candidate in orderedByQuality) {
                    val titleKey = LibraryMetadataEngine.normalizeDeduplicationTitleKey(candidate.title)
                    val matchIdx = titleBuckets[titleKey]?.firstOrNull { sIdx ->
                        LibraryMetadataEngine.areSameCanonicalTrack(survivors[sIdx], candidate)
                    }
                    if (matchIdx != null) {
                        val merged = LibraryMetadataEngine.mergeTrackPair(survivors[matchIdx], candidate)
                        survivors[matchIdx] = merged
                        if (candidate.id != merged.id) {
                            duplicateToSurvivorId[candidate.id] = merged.id
                        }
                    } else {
                        val sIdx = survivors.size
                        survivors.add(candidate)
                        if (titleKey.isNotBlank()) {
                            titleBuckets.getOrPut(titleKey) { mutableListOf() }.add(sIdx)
                        }
                    }
                }

                val byRawId = rawTracks.associateBy { it.id }
                val updatedWinners = survivors.filter { s ->
                    val orig = byRawId[s.id]
                    orig != null && orig != s
                }.map { it.toEntity() }
                if (updatedWinners.isNotEmpty()) {
                    updatedWinners.chunked(100).forEach { trackDao.updateTracks(it) }
                }

                if (duplicateToSurvivorId.isNotEmpty()) {
                    for ((dupId, targetId) in duplicateToSurvivorId) {
                        runCatching { playlistDao.reassignPlaylistTrackId(dupId, targetId) }
                    }
                    duplicateToSurvivorId.keys.toList().chunked(250).forEach { ids ->
                        runCatching { trackDao.deleteTracksByIds(ids) }
                    }
                }

                reconcilePlaylistsAndHealArtworkInternal()
            }
        }
    }

    private suspend fun reconcilePlaylistsAndHealArtworkInternal() {
        val allPlaylists = playlistDao.getAllPlaylistsSnapshot()
        val plGroups = LinkedHashMap<String, MutableList<PlaylistEntity>>()
        for (pl in allPlaylists) {
            val spKey = pl.spotifyPlaylistId?.trim()?.takeIf { it.isNotBlank() }?.let { "sp:$it" }
            val nameKey = LibraryMetadataEngine.normalizeMatchKey(pl.name)
            val key = spKey ?: "nm:$nameKey"
            plGroups.getOrPut(key) { mutableListOf() }.add(pl)
        }

        for (group in plGroups.values) {
            if (group.size > 1) {
                val winner = group.maxByOrNull {
                    (if (it.isPinned) 100 else 0) +
                        (if (it.isSpotifySynced) 50 else 0) +
                        (if (!it.artworkUri.isNullOrBlank()) 20 else 0)
                } ?: group.first()
                val mergedIds = mutableListOf<Long>()
                playlistDao.getPlaylistCrossRefs(winner.id).forEach { mergedIds.add(it.trackId) }
                for (other in group) {
                    if (other.id == winner.id) continue
                    playlistDao.getPlaylistCrossRefs(other.id).forEach { mergedIds.add(it.trackId) }
                    runCatching { playlistDao.deletePlaylist(other.id) }
                }
                if (mergedIds.isNotEmpty()) {
                    replacePlaylistTracks(winner.id, mergedIds)
                }
            } else {
                val pl = group.first()
                val refs = playlistDao.getPlaylistCrossRefs(pl.id)
                val seenTrackIds = HashSet<Long>()
                val duplicateEntryIds = mutableListOf<Long>()
                for (ref in refs) {
                    if (!seenTrackIds.add(ref.trackId)) {
                        duplicateEntryIds.add(ref.id)
                    }
                }
                if (duplicateEntryIds.isNotEmpty()) {
                    duplicateEntryIds.chunked(250).forEach { ids ->
                        runCatching { playlistDao.deletePlaylistTrackEntriesByIds(ids) }
                    }
                }
            }
        }

        val latestSnapshot = trackDao.getAllTracksSnapshot()
        val validArtworkByAlbum = HashMap<String, String>()
        for (t in latestSnapshot) {
            val albumKey = LibraryMetadataEngine.normalizeMatchKey(t.album)
            val art = t.artworkUri
            if (albumKey.isNotBlank() && LibraryMetadataEngine.hasUsableArtworkUri(art)) {
                validArtworkByAlbum.putIfAbsent(albumKey, art!!)
            }
        }

        val healed = mutableListOf<TrackEntity>()
        for (entity in latestSnapshot) {
            if (LibraryMetadataEngine.hasUsableArtworkUri(entity.artworkUri)) continue
            val extractedUri = runCatching {
                val displayName = "${entity.title}.${entity.mimeType.substringAfter('/', "mp3")}"
                metadataExtractor.extractAndCacheArtworkOnly(
                    uri = Uri.parse(entity.contentUri),
                    displayName = displayName,
                    album = entity.album,
                    artist = entity.artist,
                    fileSizeBytes = entity.fileSizeBytes,
                    mimeType = entity.mimeType
                )
            }.getOrNull()
            val fallbackAlbumArt = validArtworkByAlbum[LibraryMetadataEngine.normalizeMatchKey(entity.album)]
            val nextArt = extractedUri ?: fallbackAlbumArt
            if (!nextArt.isNullOrBlank() && nextArt != entity.artworkUri) {
                healed.add(entity.copy(artworkUri = nextArt))
            }
        }
        if (healed.isNotEmpty()) {
            healed.chunked(100).forEach { trackDao.updateTracks(it) }
        }
    }

    suspend fun importLocalAudioFile(
        file: File,
        mimeType: String,
        targetTitle: String? = null,
        targetArtist: String? = null,
        targetAlbum: String? = null,
        targetAlbumArtist: String? = null,
        targetTrackNumber: Int = 0,
        targetDiscNumber: Int = 1,
        targetYear: Int = 0,
        targetGenre: String? = null,
        targetArtworkBytes: ByteArray? = null,
        playlistSubfolder: String? = null,
        markAsFavorite: Boolean = false
    ): Track? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null

        // If user selected a writable default SAF folder, copy into it; otherwise store in MediaStore Music/RexMusic
        val defaultFolder = folderDao.getAllFolders().firstOrNull { it.isDefaultDownloadFolder && it.hasValidPermission }
        var finalUri: Uri? = null
        var folderUri: String? = null
        var folderName = "RexMusic Downloads"

        val cleanTitle = targetTitle?.trim()?.takeIf { it.isNotBlank() && !it.startsWith("Spotify Track ") }
        val cleanArtist = targetArtist?.trim()?.takeIf { it.isNotBlank() && it != "Unknown Artist" && it != "Spotify" }
        val cleanAlbum = targetAlbum?.trim()?.takeIf { it.isNotBlank() && it != "Unknown Album" }
        val cleanAlbumArtist = targetAlbumArtist?.trim()?.takeIf { it.isNotBlank() && it != "Unknown Artist" }
        val cleanGenre = targetGenre?.trim()?.takeIf { it.isNotBlank() }
        val safeSubfolder = playlistSubfolder
            ?.trim()
            ?.replace(Regex("""[\\/:*?"<>|]+"""), "_")
            ?.trim('.', ' ')
            ?.take(60)
            ?.takeIf { it.isNotBlank() }

        if (defaultFolder != null) {
            runCatching {
                val treeUri = Uri.parse(defaultFolder.uri)
                val treeDoc = androidx.documentfile.provider.DocumentFile.fromTreeUri(context, treeUri)
                if (treeDoc != null && treeDoc.canWrite()) {
                    val targetDirDoc = if (safeSubfolder != null) {
                        treeDoc.findFile(safeSubfolder)?.takeIf { it.isDirectory }
                            ?: treeDoc.createDirectory(safeSubfolder)
                            ?: treeDoc
                    } else {
                        treeDoc
                    }
                    val created = targetDirDoc.createFile(mimeType, file.name)
                    if (created != null) {
                        context.contentResolver.openOutputStream(created.uri)?.use { out ->
                            FileInputStream(file).use { input -> input.copyTo(out) }
                        }
                        finalUri = created.uri
                        folderUri = defaultFolder.uri
                        folderName = defaultFolder.displayName
                    }
                }
            }
        }

        if (finalUri == null) {
            val relPath = if (safeSubfolder != null) "Music/RexMusic/$safeSubfolder" else "Music/RexMusic"
            val values = android.content.ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                if (cleanTitle != null) put(MediaStore.Audio.Media.TITLE, cleanTitle)
                if (cleanArtist != null) put(MediaStore.Audio.Media.ARTIST, cleanArtist)
                if (cleanAlbum != null) put(MediaStore.Audio.Media.ALBUM, cleanAlbum)
                if (targetTrackNumber > 0) put(MediaStore.Audio.Media.TRACK, (targetDiscNumber.coerceAtLeast(1) * 1000) + targetTrackNumber)
                if (targetYear > 0) put(MediaStore.Audio.Media.YEAR, targetYear)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    put(MediaStore.Audio.Media.RELATIVE_PATH, relPath)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
            }
            val inserted = runCatching {
                context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()
            if (inserted != null) {
                runCatching {
                    context.contentResolver.openOutputStream(inserted)?.use { out ->
                        FileInputStream(file).use { input -> input.copyTo(out) }
                    }
                }
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    runCatching { context.contentResolver.update(inserted, values, null, null) }
                }
                finalUri = inserted
            } else {
                // Fallback to app private music directory
                val baseDir = File(context.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC), "RexMusic")
                val targetDir = if (safeSubfolder != null) File(baseDir, safeSubfolder) else baseDir
                targetDir.mkdirs()
                val dest = File(targetDir, file.name)
                file.copyTo(dest, overwrite = true)
                finalUri = Uri.fromFile(dest)
            }
            // Mark with RexMusic Downloads URI so deleteMediaStoreOnlyTracks() never removes acquired tracks
            folderUri = REX_DOWNLOADS_FOLDER_URI
        }

        val resolvedUri = finalUri ?: return@withContext null
        val extracted = metadataExtractor.extractTrackMetadata(
            uri = resolvedUri,
            displayName = file.name,
            mimeType = mimeType,
            fileSizeBytes = file.length(),
            lastModifiedMs = System.currentTimeMillis(),
            folderUri = folderUri,
            folderName = folderName
        )

        val resolvedTitle = cleanTitle ?: extracted.title
        val resolvedArtist = cleanArtist ?: extracted.artist
        val resolvedAlbum = cleanAlbum
            ?: extracted.album.takeIf { it.isNotBlank() && it != "Unknown Album" && !it.startsWith("SpotiDown", ignoreCase = true) }
            ?: "RexMusic Downloads"
        val resolvedAlbumArtist = cleanAlbumArtist
            ?: extracted.albumArtist.takeIf { it.isNotBlank() }
            ?: LibraryMetadataEngine.extractPrimaryArtist(resolvedArtist)
        val resolvedTrackNumber = if (targetTrackNumber > 0) targetTrackNumber else extracted.trackNumber
        val resolvedDiscNumber = if (targetDiscNumber > 1) targetDiscNumber else extracted.discNumber
        val resolvedYear = if (targetYear > 0) targetYear else extracted.year
        val resolvedGenre = cleanGenre ?: extracted.genre
        val resolvedArtworkUri = extracted.artworkUri
            ?: targetArtworkBytes?.let { metadataExtractor.saveArtworkBytes(it, resolvedAlbum, resolvedArtist) }

        // Deduplicate against exact URI OR matching metadata so repeated/cross-folder imports never duplicate tracks
        val existingByUri = trackDao.getTrackByUri(extracted.contentUri)
        val existingDuplicate = existingByUri ?: trackDao.getAllTracksSnapshot()
            .firstOrNull { cand ->
                LibraryMetadataEngine.isSameTrackMetadata(resolvedTitle, resolvedArtist, extracted.durationMs, cand.toDomain())
            }
        val existing = existingDuplicate
        val merged = extracted.copy(
            id = existing?.id ?: 0L,
            contentUri = if (existingByUri == null && existing != null) existing.contentUri else extracted.contentUri,
            title = resolvedTitle,
            artist = resolvedArtist,
            album = resolvedAlbum,
            albumArtist = resolvedAlbumArtist,
            trackNumber = resolvedTrackNumber,
            discNumber = resolvedDiscNumber,
            year = resolvedYear,
            genre = resolvedGenre,
            artworkUri = resolvedArtworkUri ?: existing?.artworkUri,
            folderUri = existing?.folderUri ?: folderUri ?: extracted.folderUri,
            folderName = existing?.folderName ?: folderName,
            dateAddedSec = existing?.dateAddedSec ?: (System.currentTimeMillis() / 1000L),
            playCount = existing?.playCount ?: 0,
            lastPlayedAtMs = existing?.lastPlayedAtMs,
            isFavorite = (existing?.isFavorite ?: false) || markAsFavorite,
            bpm = existing?.bpm,
            energy = existing?.energy,
            musicalKey = existing?.musicalKey,
            introEndMs = existing?.introEndMs,
            outroStartMs = existing?.outroStartMs
        )
        val rowId = trackDao.upsertTrack(merged)
        val resolvedId = if (existing != null && existing.id > 0L) existing.id else rowId
        if (markAsFavorite && resolvedId > 0L) {
            runCatching { trackDao.setFavorite(resolvedId, true) }
        }
        trackDao.getTrackById(resolvedId)?.toDomain()
    }

    companion object {
        const val REX_DOWNLOADS_FOLDER_URI = "rexmusic://downloads"
    }
}
