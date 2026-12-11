package com.rexmusic.app.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.AutoDjLiveState
import com.rexmusic.app.domain.model.LyricsDocument
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.domain.model.VisualizerFrame
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class PlaybackViewModel @Inject constructor(
    private val playbackManager: RexPlaybackManager,
    private val libraryRepository: LibraryRepository,
    prefsRepo: UserPreferencesRepository
) : ViewModel() {

    val uiState: StateFlow<PlaybackUiState> = playbackManager.uiState
    val positionMs: StateFlow<Long> = playbackManager.positionMs
    val autoDjState: StateFlow<AutoDjLiveState> = playbackManager.autoDjState
    val visualizerFrame: StateFlow<VisualizerFrame> = playbackManager.visualizerFrame

    val albumVisualizerStyle: StateFlow<AlbumVisualizerStyle> = prefsRepo.preferences
        .map { it.albumVisualizerStyle }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AlbumVisualizerStyle.PULSE_AURA)

    val visualizerIntensity: StateFlow<Float> = prefsRepo.preferences
        .map { it.visualizerIntensity }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.85f)

    val isFetchingLyrics: StateFlow<Boolean> = playbackManager.isFetchingLyrics
    val selectedGenres: StateFlow<List<String>> = libraryRepository.selectedGenres

    val lyricsDocument: StateFlow<LyricsDocument?> = playbackManager.currentLyrics
        .map { it?.second }
        .stateIn(viewModelScope, SharingStarted.Eagerly, playbackManager.currentLyrics.value?.second)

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
        val track = uiState.value.currentTrack ?: return
        playbackManager.setTrackFavorite(track.id, !track.isFavorite)
    }

    fun refreshLyrics() {
        playbackManager.refreshLyricsForCurrent()
    }

    fun saveCustomLrc(rawLrc: String) {
        playbackManager.saveCustomLrcForCurrent(rawLrc)
    }

    fun removeSelectedGenre(genre: String) {
        libraryRepository.removeSelectedGenre(genre)
    }

    fun clearSelectedGenres() {
        libraryRepository.clearSelectedGenres()
    }
}
