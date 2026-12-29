package com.rexmusic.app.audio.playback

import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Media3 SimpleBasePlayer adapter bridging RexPlaybackManager & DualDeckPcmEngine
 * to MediaLibraryService (lock screen controls, notifications, Bluetooth AVRCP,
 * headphone buttons, and Android Auto).
 */
class RexSimpleBasePlayer(
    looper: Looper,
    private val playbackManager: RexPlaybackManager
) : SimpleBasePlayer(looper) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch {
            combine(
                playbackManager.uiState,
                playbackManager.currentArtwork,
                playbackManager.timelineSyncVersion
            ) { ui, art, syncVer -> Triple(ui, art?.first to art?.second?.contentHashCode(), syncVer) }
                .collectLatest {
                    invalidateState()
                }
        }
    }

    override fun getState(): State {
        val ui = playbackManager.uiState.value
        val activeTrackId = ui.currentTrack?.id
        val resolvedActiveDurationMs = maxOf(ui.durationMs, ui.currentTrack?.durationMs ?: 0L)
        val mediaItems = ui.queue.mapIndexed { slotIdx, track ->
            val loadedActiveArtwork = playbackManager.currentArtwork.value
                ?.takeIf { it.first == activeTrackId }
                ?.second
            // Attach embedded artwork bytes ONLY to the active item so large queues never hit Binder IPC limits
            val bytes = if (track.id == activeTrackId) {
                loadedActiveArtwork ?: playbackManager.artworkBytesForTrack(track.id)
            } else {
                null
            }
            val effectiveDurMs = if (track.id == activeTrackId) {
                maxOf(track.durationMs, resolvedActiveDurationMs)
            } else {
                track.durationMs
            }
            track.toMediaItemData(bytes, slotIdx, effectiveDurMs)
        }
        val media3Repeat = when (ui.repeatMode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        val playbackState = when {
            ui.queue.isEmpty() -> Player.STATE_IDLE
            ui.isBuffering && resolvedActiveDurationMs <= 0L -> Player.STATE_BUFFERING
            else -> Player.STATE_READY
        }
        val effectivePlayWhenReady = ui.isPlaying || (ui.isBuffering && playbackManager.hasActivePlayIntent)

        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_PREPARE,
                Player.COMMAND_STOP,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                Player.COMMAND_SEEK_TO_NEXT,
                Player.COMMAND_SEEK_TO_PREVIOUS,
                Player.COMMAND_SEEK_TO_MEDIA_ITEM,
                Player.COMMAND_SET_SHUFFLE_MODE,
                Player.COMMAND_SET_REPEAT_MODE,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA,
                Player.COMMAND_SET_MEDIA_ITEM
            )
            .build()

        val activePlaylistTitle = playbackManager.activePlaylistTitle.value
            ?.takeIf { it.isNotBlank() }
            ?: ui.currentTrack?.album?.takeIf { it.isNotBlank() }
            ?: "RexMusic"
        val playlistMeta = MediaMetadata.Builder()
            .setTitle(activePlaylistTitle)
            .build()

        val builder = State.Builder()
            .setAvailableCommands(commands)
            .setPlaybackState(playbackState)
            .setPlayWhenReady(effectivePlayWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setRepeatMode(media3Repeat)
            .setShuffleModeEnabled(ui.shuffleEnabled)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setPlaylist(mediaItems)
            .setPlaylistMetadata(playlistMeta)
            .setContentPositionMs { playbackManager.positionMs.value }

        if (ui.currentIndex in mediaItems.indices) {
            builder.setCurrentMediaItemIndex(ui.currentIndex)
        }
        return builder.build()
    }

    internal fun snapshotStateForTest(): State = getState()

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) playbackManager.play() else playbackManager.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        playbackManager.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int
    ): ListenableFuture<*> {
        when (seekCommand) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> playbackManager.skipNext()
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> playbackManager.skipPrevious()
            else -> {
                val curIdx = playbackManager.uiState.value.currentIndex
                if (mediaItemIndex != C.INDEX_UNSET && mediaItemIndex != curIdx) {
                    playbackManager.skipToIndex(mediaItemIndex)
                } else if (positionMs != C.TIME_UNSET) {
                    playbackManager.seekTo(positionMs)
                }
            }
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetRepeatMode(repeatMode: Int): ListenableFuture<*> {
        playbackManager.cycleRepeatMode()
        return Futures.immediateVoidFuture()
    }

    override fun handleSetShuffleModeEnabled(shuffleModeEnabled: Boolean): ListenableFuture<*> {
        if (shuffleModeEnabled != playbackManager.uiState.value.shuffleEnabled) {
            playbackManager.toggleShuffle()
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        scope.cancel()
        return Futures.immediateVoidFuture()
    }

    private fun Track.toMediaItemData(
        artworkBytes: ByteArray?,
        queueSlotIndex: Int,
        effectiveDurationMs: Long = durationMs
    ): MediaItemData {
        val cleanAlbum = album.trim()
            .takeIf { it.isNotBlank() && !it.startsWith("SpotiDown", ignoreCase = true) }
            ?: folderName.takeUnless { it.startsWith("SpotiDown", ignoreCase = true) }
            ?: "RexMusic"
        val resolvedAlbumArtist = albumArtist.trim()
            .ifBlank { LibraryMetadataEngine.extractPrimaryArtist(artist, albumArtist) }

        val metaBuilder = MediaMetadata.Builder()
            .setTitle(title)
            .setDisplayTitle(title)
            .setArtist(artist)
            .setAlbumTitle(cleanAlbum)
            .setAlbumArtist(resolvedAlbumArtist)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsBrowsable(false)
            .setIsPlayable(true)

        if (genre.isNotBlank()) metaBuilder.setGenre(genre)
        if (year > 0) metaBuilder.setReleaseYear(year)
        if (trackNumber > 0) metaBuilder.setTrackNumber(trackNumber)
        if (totalTrackCount > 0) metaBuilder.setTotalTrackCount(totalTrackCount)
        if (discNumber > 0) metaBuilder.setDiscNumber(discNumber)
        if (effectiveDurationMs > 0L) metaBuilder.setDurationMs(effectiveDurationMs)

        val extras = Bundle().apply {
            playbackManager.activePlaylistId.value?.let { putString(EXTRA_PLAYLIST_ID, it) }
            putString(EXTRA_SOURCE_TYPE, sourceType.name)
            putString(EXTRA_SOURCE_LABEL, shortOriginBadgeLabel())
            putBoolean(EXTRA_IS_LIKED, isFavorite)
        }
        metaBuilder.setExtras(extras)
        artworkUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
            metaBuilder.setArtworkUri(Uri.parse(uriStr))
        }
        if (artworkBytes != null && artworkBytes.isNotEmpty()) {
            metaBuilder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        }

        val metadata = metaBuilder.build()

        val mediaItem = MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(contentUri)
            .setMediaMetadata(metadata)
            .build()

        // Use C.TIME_UNSET when duration is not yet resolved so Android notification refreshes timeline cleanly once ready
        val durationUs = if (effectiveDurationMs > 0L) effectiveDurationMs * 1000L else C.TIME_UNSET

        // Queue-slot-scoped UID prevents Media3 SimpleBasePlayer from crashing with Duplicate UID
        // when the user taps "Add to Queue" or "Play Next" on a song already present in the queue.
        return MediaItemData.Builder("${id}_q_$queueSlotIndex")
            .setMediaItem(mediaItem)
            .setMediaMetadata(metadata)
            .setDurationUs(durationUs)
            .setIsSeekable(effectiveDurationMs > 0L)
            .build()
    }

    companion object {
        const val EXTRA_PLAYLIST_ID = "com.rexmusic.app.extra.PLAYLIST_ID"
        const val EXTRA_SOURCE_TYPE = "com.rexmusic.app.extra.SOURCE_TYPE"
        const val EXTRA_SOURCE_LABEL = "com.rexmusic.app.extra.SOURCE_LABEL"
        const val EXTRA_IS_LIKED = "com.rexmusic.app.extra.IS_LIKED"
    }
}
