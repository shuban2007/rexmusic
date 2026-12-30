package com.rexmusic.app.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.downloader.DownloadRepository
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.AutoDjLiveState
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.LyricsProviderPreference
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.VisualizerFrame
import com.rexmusic.app.service.DownloadWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class TrackDownloadActionState {
    AVAILABLE,
    QUEUED_OR_DOWNLOADING,
    DOWNLOADED
}

@HiltViewModel
class PlaybackViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val playbackManager: RexPlaybackManager,
    private val libraryRepository: LibraryRepository,
    private val downloadRepository: DownloadRepository,
    private val prefsRepo: UserPreferencesRepository
) : ViewModel() {

    val uiState: StateFlow<PlaybackUiState> = playbackManager.uiState
    val positionMs: StateFlow<Long> = playbackManager.positionMs
    val autoDjState: StateFlow<AutoDjLiveState> = playbackManager.autoDjState
    val visualizerFrame: StateFlow<VisualizerFrame> = playbackManager.visualizerFrame

    val albumVisualizerStyle: StateFlow<AlbumVisualizerStyle> = prefsRepo.preferences
        .map { it.albumVisualizerStyle.canonical() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AlbumVisualizerStyle.RADIAL_BARS)

    val visualizerIntensity: StateFlow<Float> = prefsRepo.preferences
        .map { it.visualizerIntensity }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 1.0f)

    val lyricsProvider: StateFlow<LyricsProviderPreference> = prefsRepo.preferences
        .map { it.lyricsProvider }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LyricsProviderPreference.LRCLIB)

    val isYouTubeConnected: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.youtubeMusicSession.isConnected }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val isSpotifyConnected: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.spotifySession.isConnected }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    val activeOnlineSource: StateFlow<String> = prefsRepo.preferences
        .map { it.activeOnlineSource }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), "YOUTUBE_MUSIC")

    val karaokeModeEnabled: StateFlow<Boolean> = prefsRepo.preferences
        .map { it.karaokeModeEnabled }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val isFetchingLyrics: StateFlow<Boolean> = playbackManager.isFetchingLyrics
    val selectedGenres: StateFlow<List<String>> = libraryRepository.selectedGenres

    val lyricsDocument: StateFlow<LyricsDocument?> = playbackManager.currentLyrics
        .map { it?.second }
        .stateIn(viewModelScope, SharingStarted.Eagerly, playbackManager.currentLyrics.value?.second)

    val currentTrackDownloadState: StateFlow<TrackDownloadActionState> = combine(
        playbackManager.uiState.map { it.currentTrack },
        downloadRepository.jobs
    ) { track, jobs ->
        if (track == null) return@combine TrackDownloadActionState.AVAILABLE
        if (track.isDownloadedFile || !track.isOnlineStream && track.id > 0L) {
            return@combine TrackDownloadActionState.DOWNLOADED
        }
        val ytVid = track.resolvedYoutubeVideoId
        val spId = track.resolvedSpotifyTrackId
        val titleKey = LibraryMetadataEngine.normalizeMatchKey(track.title)
        val matchingJob = jobs.firstOrNull { job ->
            (!spId.isNullOrBlank() && (job.spotifyTrackId == spId || job.spotifyTrackId == "sp:$spId")) ||
                (!ytVid.isNullOrBlank() && (job.spotifyTrackId == ytVid || job.spotifyTrackId == "ytm_$ytVid")) ||
                (titleKey.isNotBlank() &&
                    LibraryMetadataEngine.normalizeMatchKey(job.title) == titleKey)
        }
        when (matchingJob?.status) {
            DownloadJobStatus.COMPLETED -> TrackDownloadActionState.DOWNLOADED
            DownloadJobStatus.QUEUED,
            DownloadJobStatus.MATCHING,
            DownloadJobStatus.DOWNLOADING,
            DownloadJobStatus.PROCESSING -> TrackDownloadActionState.QUEUED_OR_DOWNLOADING
            else -> TrackDownloadActionState.AVAILABLE
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TrackDownloadActionState.AVAILABLE)

    private val _playerNotice = MutableStateFlow<String?>(null)
    val playerNotice: StateFlow<String?> = _playerNotice.asStateFlow()

    init {
        viewModelScope.launch {
            playbackManager.restorePersistedSessionIfEmpty()
        }
    }

    fun playTracks(tracks: List<Track>, startIndex: Int = 0) =
        playbackManager.playTracks(tracks, startIndex)

    fun playTrackById(trackId: Long) {
        viewModelScope.launch {
            val track = libraryRepository.getTrackById(trackId) ?: return@launch
            playbackManager.playTracks(listOf(track), 0)
        }
    }

    fun playNext(track: Track) = playbackManager.playNext(track)
    fun addToQueue(track: Track) = playbackManager.addToQueue(track)
    fun moveQueueItem(from: Int, to: Int) = playbackManager.moveQueueItem(from, to)
    fun removeQueueItem(index: Int) = playbackManager.removeQueueItem(index)
    fun togglePlayPause() = playbackManager.togglePlayPause()
    fun seekTo(ms: Long) = playbackManager.seekTo(ms)
    fun skipNext() = playbackManager.skipNext()
    fun skipPrevious() = playbackManager.skipPrevious()
    fun skipToIndex(index: Int) = playbackManager.skipToIndex(index)
    fun toggleShuffle() = playbackManager.toggleShuffle()
    fun cycleRepeatMode() = playbackManager.cycleRepeatMode()
    fun triggerManualMixNow() = playbackManager.triggerManualMixNow()
    fun clearError() = playbackManager.clearError()

    fun toggleCurrentFavorite() {
        val cur = uiState.value.currentTrack ?: return
        val nextFav = !cur.isFavorite
        playbackManager.toggleCurrentFavorite()
        val syncNote = when {
            cur.isSpotifyStream -> if (nextFav) "Liked & syncing with Spotify" else "Removed from Spotify Liked Songs"
            isYouTubeConnected.value && !cur.resolvedYoutubeVideoId.isNullOrBlank() ->
                if (nextFav) "Liked & syncing with YouTube Music" else "Removed from Likes"
            else -> if (nextFav) "Added to Liked Songs" else "Removed from Liked Songs"
        }
        emitPlayerNotice(syncNote)
    }

    fun toggleTrackFavorite(track: Track) {
        playbackManager.setTrackFavorite(track.id, !track.isFavorite)
    }

    fun cycleNotificationPlaybackMode() = playbackManager.cycleNotificationPlaybackMode()

    fun setLyricsProvider(provider: LyricsProviderPreference) =
        playbackManager.setLyricsProviderPreference(provider)

    fun setKaraokeModeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepo.setKaraokeModeEnabled(enabled)
        }
    }

    fun refreshLyrics() {
        playbackManager.refreshLyricsForCurrent()
    }

    fun saveCustomLrc(rawLrc: String) {
        playbackManager.saveCustomLrcForCurrent(rawLrc)
    }

    fun downloadCurrentTrack() {
        val track = uiState.value.currentTrack ?: return
        if (track.isDownloadedFile || (!track.isOnlineStream && track.id > 0L)) {
            emitPlayerNotice("\"${track.title}\" is already in your local library")
            return
        }
        viewModelScope.launch {
            val res = downloadRepository.enqueueTrackDownload(
                title = track.title,
                artist = track.artist,
                album = track.album,
                artworkUrl = track.artworkUri,
                spotifyTrackId = track.resolvedSpotifyTrackId ?: track.resolvedYoutubeVideoId
            )
            res.onSuccess {
                DownloadWorker.enqueue(appContext)
                emitPlayerNotice("Downloading \"${track.title}\"")
            }.onFailure { err ->
                emitPlayerNotice(err.message ?: "Already downloaded or queued")
            }
        }
    }

    private fun emitPlayerNotice(msg: String) {
        viewModelScope.launch {
            _playerNotice.value = msg
            delay(2600L)
            if (_playerNotice.value == msg) {
                _playerNotice.value = null
            }
        }
    }

    fun removeSelectedGenre(genre: String) {
        libraryRepository.removeSelectedGenre(genre)
    }

    fun clearSelectedGenres() {
        libraryRepository.clearSelectedGenres()
    }
}
