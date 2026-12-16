package com.rexmusic.app.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.rexmusic.app.MainActivity
import com.rexmusic.app.R
import com.rexmusic.app.audio.devices.AudioDeviceManager
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.audio.playback.RexSimpleBasePlayer
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.Track
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * RexMusic Media3 MediaLibraryService providing background playback, lockscreen/notification
 * controls, Bluetooth/headphone transport buttons, and Android Auto media browsing.
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class MusicPlaybackService : MediaLibraryService() {

    @Inject lateinit var playbackManager: RexPlaybackManager
    @Inject lateinit var libraryRepository: LibraryRepository
    @Inject lateinit var audioDeviceManager: AudioDeviceManager
    @Inject lateinit var rexBitmapLoader: RexBitmapLoader

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var player: RexSimpleBasePlayer? = null
    private var mediaLibrarySession: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        audioDeviceManager.startMonitoring()
        serviceScope.launch {
            playbackManager.restorePersistedSessionIfEmpty()
        }

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(this).apply {
                setSmallIcon(R.drawable.ic_notification_music)
            }
        )

        val basePlayer = RexSimpleBasePlayer(Looper.getMainLooper(), playbackManager)
        player = basePlayer

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val sessionActivity = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaLibrarySession = MediaLibrarySession.Builder(this, basePlayer, LibraryCallback())
            .setSessionActivity(sessionActivity)
            .setBitmapLoader(rexBitmapLoader)
            .build()

        val initialUi = playbackManager.uiState.value
        mediaLibrarySession?.setCustomLayout(
            buildNotificationCustomLayout(
                isFavorite = initialUi.currentTrack?.isFavorite == true,
                shuffleEnabled = initialUi.shuffleEnabled
            )
        )

        serviceScope.launch(Dispatchers.Main.immediate) {
            playbackManager.uiState
                .map { state ->
                    Triple(
                        state.currentTrack?.id ?: 0L,
                        state.currentTrack?.isFavorite == true,
                        state.shuffleEnabled
                    )
                }
                .distinctUntilChanged()
                .collect { (_, isFav, shuffleOn) ->
                    mediaLibrarySession?.setCustomLayout(
                        buildNotificationCustomLayout(
                            isFavorite = isFav,
                            shuffleEnabled = shuffleOn
                        )
                    )
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (playbackManager.killMusicOnExitEnabled) {
            playbackManager.stopPlaybackOnAppExit()
            @Suppress("DEPRECATION")
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            val isPlaying = playbackManager.uiState.value.isPlaying
            if (!isPlaying) {
                stopSelf()
            }
        }
    }

    override fun onDestroy() {
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        player?.release()
        player = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(SessionCommand(CMD_TOGGLE_LIKE, Bundle.EMPTY))
                .add(SessionCommand(CMD_DISLIKE_SKIP, Bundle.EMPTY))
                .add(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .build()
            val curState = playbackManager.uiState.value
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setCustomLayout(
                    buildNotificationCustomLayout(
                        isFavorite = curState.currentTrack?.isFavorite == true,
                        shuffleEnabled = curState.shuffleEnabled
                    )
                )
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_TOGGLE_LIKE -> playbackManager.toggleCurrentFavorite()
                CMD_DISLIKE_SKIP -> playbackManager.dislikeCurrentAndSkip()
                CMD_TOGGLE_SHUFFLE -> playbackManager.toggleShuffle()
                else -> return Futures.immediateFuture(
                    SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED)
                )
            }
            val updated = playbackManager.uiState.value
            session.setCustomLayout(
                buildNotificationCustomLayout(
                    isFavorite = updated.currentTrack?.isFavorite == true,
                    shuffleEnabled = updated.shuffleEnabled
                )
            )
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("RexMusic")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build()
                )
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = serviceScope.future {
            val items = when (parentId) {
                ROOT_ID -> listOf(
                    browsableFolder(NODE_RECENTLY_PLAYED, "Recently Played"),
                    browsableFolder(NODE_FAVORITES, "Favorites"),
                    browsableFolder(NODE_ALL_SONGS, "All Songs"),
                    browsableFolder(NODE_PLAYLISTS, "Playlists")
                )
                NODE_RECENTLY_PLAYED -> libraryRepository.recentlyPlayed.first().map { it.toBrowsableMediaItem() }
                NODE_FAVORITES -> libraryRepository.favorites.first().map { it.toBrowsableMediaItem() }
                NODE_ALL_SONGS -> libraryRepository.allTracks.first().map { it.toBrowsableMediaItem() }
                NODE_PLAYLISTS -> libraryRepository.playlists.first().map { pl ->
                    browsableFolder("$NODE_PLAYLIST_PREFIX${pl.id}", pl.name)
                }
                else -> if (parentId.startsWith(NODE_PLAYLIST_PREFIX)) {
                    val pid = parentId.removePrefix(NODE_PLAYLIST_PREFIX).toLongOrNull() ?: -1L
                    libraryRepository.observeTracksForPlaylist(pid).first().map { it.toBrowsableMediaItem() }
                } else emptyList()
            }
            LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>
        ): ListenableFuture<List<MediaItem>> = serviceScope.future {
            val all = libraryRepository.allTracks.first()
            val selectedIds = mediaItems.mapNotNull { it.mediaId.toLongOrNull() }
            val matched = selectedIds.mapNotNull { id -> all.firstOrNull { it.id == id } }
            if (matched.isNotEmpty()) {
                CoroutineScope(Dispatchers.Main.immediate).launch {
                    playbackManager.playTracks(matched, 0)
                }
            }
            mediaItems
        }

        private fun browsableFolder(id: String, title: String): MediaItem =
            MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
                        .build()
                )
                .build()

        private fun Track.toBrowsableMediaItem(): MediaItem {
            rexBitmapLoader.registerTrackArtworkFallback(this)
            val cleanAlbum = album.trim()
                .takeIf { it.isNotBlank() && !it.startsWith("SpotiDown", ignoreCase = true) }
                ?: "RexMusic"
            val builder = MediaMetadata.Builder()
                .setTitle(title)
                .setDisplayTitle(title)
                .setArtist(artist)
                .setAlbumTitle(cleanAlbum)
                .setAlbumArtist(albumArtist.ifBlank { LibraryMetadataEngine.extractPrimaryArtist(artist, albumArtist) })
                .setArtworkUri(artworkUri?.let(Uri::parse))
                .setIsBrowsable(false)
                .setIsPlayable(true)
                .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            if (genre.isNotBlank()) builder.setGenre(genre)
            if (year > 0) builder.setReleaseYear(year)
            if (trackNumber > 0) builder.setTrackNumber(trackNumber)
            if (discNumber > 0) builder.setDiscNumber(discNumber)
            if (durationMs > 0L) builder.setDurationMs(durationMs)
            return MediaItem.Builder()
                .setMediaId(id.toString())
                .setUri(contentUri)
                .setMediaMetadata(builder.build())
                .build()
        }
    }

    companion object {
        private const val ROOT_ID = "rex_root"
        private const val NODE_RECENTLY_PLAYED = "rex_recent"
        private const val NODE_FAVORITES = "rex_favorites"
        private const val NODE_ALL_SONGS = "rex_all_songs"
        private const val NODE_PLAYLISTS = "rex_playlists"
        private const val NODE_PLAYLIST_PREFIX = "rex_pl_"

        internal const val CMD_TOGGLE_LIKE = "com.rexmusic.app.action.TOGGLE_LIKE"
        internal const val CMD_DISLIKE_SKIP = "com.rexmusic.app.action.DISLIKE_SKIP"
        internal const val CMD_TOGGLE_SHUFFLE = "com.rexmusic.app.action.TOGGLE_SHUFFLE"

        internal fun buildNotificationCustomLayout(
            isFavorite: Boolean,
            shuffleEnabled: Boolean
        ): ImmutableList<CommandButton> {
            val likeButton = CommandButton.Builder(
                if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
            )
                .setCustomIconResId(if (isFavorite) R.drawable.ic_notif_like_on else R.drawable.ic_notif_like_off)
                .setDisplayName(if (isFavorite) "Unlike" else "Like")
                .setSessionCommand(SessionCommand(CMD_TOGGLE_LIKE, Bundle.EMPTY))
                .build()

            val dislikeButton = CommandButton.Builder(CommandButton.ICON_THUMB_DOWN_UNFILLED)
                .setCustomIconResId(R.drawable.ic_notif_dislike)
                .setDisplayName("Dislike")
                .setSessionCommand(SessionCommand(CMD_DISLIKE_SKIP, Bundle.EMPTY))
                .build()

            val shuffleButton = CommandButton.Builder(
                if (shuffleEnabled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF
            )
                .setCustomIconResId(
                    if (shuffleEnabled) R.drawable.ic_notif_shuffle_on else R.drawable.ic_notif_shuffle_off
                )
                .setDisplayName(if (shuffleEnabled) "Shuffle On" else "Shuffle Off")
                .setSessionCommand(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .build()

            return ImmutableList.of(likeButton, dislikeButton, shuffleButton)
        }
    }
}
