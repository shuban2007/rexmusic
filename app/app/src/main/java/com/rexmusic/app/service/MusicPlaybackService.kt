package com.rexmusic.app.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.core.app.ServiceCompat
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
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.data.repository.LibraryRepository
import com.rexmusic.app.data.spotify.SpotifySource
import com.rexmusic.app.data.youtube.YouTubeMusicOnlineRepository
import com.rexmusic.app.domain.library.LibraryMetadataEngine
import com.rexmusic.app.domain.model.OnlineCatalogTrack
import com.rexmusic.app.domain.model.OnlineHomeFeed
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.widget.RexWidgetUpdateCoordinator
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
import kotlinx.coroutines.withTimeoutOrNull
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
    @Inject lateinit var widgetUpdateCoordinator: RexWidgetUpdateCoordinator
    @Inject lateinit var prefsRepo: UserPreferencesRepository
    @Inject lateinit var youtubeOnlineRepo: YouTubeMusicOnlineRepository
    @Inject lateinit var spotifySource: SpotifySource

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var player: RexSimpleBasePlayer? = null
    private var mediaLibrarySession: MediaLibrarySession? = null
    private var playbackWakeLock: PowerManager.WakeLock? = null
    private var playbackWifiLock: WifiManager.WifiLock? = null

    private fun updateWakeLock(keepAlive: Boolean) {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager
        val cpuLock = pm?.let {
            playbackWakeLock ?: it.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "rexmusic:playback_service"
            ).apply { setReferenceCounted(false) }.also { created -> playbackWakeLock = created }
        }

        val wm = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
        val netLock = wm?.let {
            playbackWifiLock ?: runCatching {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                it.createWifiLock(mode, "rexmusic:wifi_stream_lock").apply {
                    setReferenceCounted(false)
                }
            }.getOrNull()?.also { created -> playbackWifiLock = created }
        }

        if (keepAlive) {
            if (cpuLock != null && !cpuLock.isHeld) {
                runCatching { cpuLock.acquire(2L * 60L * 60L * 1000L) }
            }
            if (netLock != null && !netLock.isHeld) {
                runCatching { netLock.acquire() }
            }
        } else {
            if (cpuLock != null && cpuLock.isHeld) {
                runCatching { cpuLock.release() }
            }
            if (netLock != null && netLock.isHeld) {
                runCatching { netLock.release() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioDeviceManager.startMonitoring()
        widgetUpdateCoordinator.start()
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
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_NOW_PLAYING, true)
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
        val initialLayout = buildNotificationCustomLayout(
            sourceKind = playbackManager.activeNotificationSource(),
            isFavorite = initialUi.currentTrack?.isFavorite == true,
            isDisliked = playbackManager.isCurrentTrackDisliked(),
            shuffleEnabled = initialUi.shuffleEnabled,
            repeatMode = initialUi.repeatMode
        )
        mediaLibrarySession?.setCustomLayout(initialLayout)
        mediaLibrarySession?.setMediaButtonPreferences(initialLayout)

        serviceScope.launch(Dispatchers.Main.immediate) {
            playbackManager.uiState
                .map { state ->
                    listOf(
                        state.currentTrack?.id ?: 0L,
                        state.currentTrack?.isFavorite == true,
                        playbackManager.isCurrentTrackDisliked(),
                        state.shuffleEnabled,
                        state.repeatMode,
                        playbackManager.activeNotificationSource()
                    )
                }
                .distinctUntilChanged()
                .collect { values ->
                    val isFav = values[1] as Boolean
                    val isDisliked = values[2] as Boolean
                    val shuffleOn = values[3] as Boolean
                    val repMode = values[4] as RepeatMode
                    val srcKind = values[5] as com.rexmusic.app.domain.source.MusicSourceKind
                    val layout = buildNotificationCustomLayout(
                        sourceKind = srcKind,
                        isFavorite = isFav,
                        isDisliked = isDisliked,
                        shuffleEnabled = shuffleOn,
                        repeatMode = repMode
                    )
                    mediaLibrarySession?.setCustomLayout(layout)
                    mediaLibrarySession?.setMediaButtonPreferences(layout)
                }
        }

        serviceScope.launch(Dispatchers.Main.immediate) {
            playbackManager.uiState
                .map { state -> state.isPlaying || state.isBuffering }
                .distinctUntilChanged()
                .collect { active ->
                    updateWakeLock(active)
                }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (playbackManager.killMusicOnExitEnabled) {
            playbackManager.stopPlaybackOnAppExit()
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        } else {
            val isPlaying = playbackManager.uiState.value.isPlaying
            if (!isPlaying) {
                stopSelf()
            }
        }
    }

    private suspend fun startFirstAvailableHomeTrack() {
        val prefs = runCatching { prefsRepo.preferences.first() }.getOrNull()
        val isOnline = prefs?.onlineModeEnabled == true
        val isSpotify = prefs?.activeOnlineSource.equals("SPOTIFY", ignoreCase = true)

        if (isOnline && isSpotify) {
            val cachedFeed = spotifySource.cachedHomeFeed.value
            val feed = if (pickFirstPlayableHomeFeedTracks(cachedFeed).isNotEmpty()) {
                cachedFeed
            } else {
                withTimeoutOrNull(4_500L) {
                    spotifySource.loadHomeFeed(forceRefresh = false).getOrNull()
                }
            }
            val tracks = feed?.let { pickFirstPlayableHomeFeedTracks(it) }.orEmpty()
            if (tracks.isNotEmpty()) {
                playbackManager.playTracks(tracks.map { it.toPlayableStreamTrack() }, 0)
                return
            }
        } else if (isOnline) {
            val cachedFeed = youtubeOnlineRepo.homeFeed.value
            val feed = if (pickFirstPlayableHomeFeedTracks(cachedFeed).isNotEmpty()) {
                cachedFeed
            } else {
                withTimeoutOrNull(4_500L) {
                    youtubeOnlineRepo.loadOnlineHome(forceRefresh = false).getOrNull()
                }
            }
            val tracks = feed?.let { pickFirstPlayableHomeFeedTracks(it) }.orEmpty()
            if (tracks.isNotEmpty()) {
                playbackManager.playTracks(tracks.map { it.toPlayableStreamTrack() }, 0)
                return
            }
        }

        // Offline / empty online feed fallback: start first available local track
        val localTracks = runCatching { libraryRepository.allTracks.first() }.getOrDefault(emptyList())
        if (localTracks.isNotEmpty()) {
            playbackManager.playTracks(localTracks.take(50), 0)
        }
    }

    override fun onDestroy() {
        updateWakeLock(false)
        playbackWakeLock = null
        playbackWifiLock = null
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
                .add(SessionCommand(CMD_TOGGLE_DISLIKE, Bundle.EMPTY))
                .add(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(CMD_CYCLE_REPEAT, Bundle.EMPTY))
                .add(SessionCommand(CMD_CYCLE_PLAYBACK_MODE, Bundle.EMPTY))
                .add(SessionCommand(CMD_WIDGET_PLAY_PAUSE, Bundle.EMPTY))
                .add(SessionCommand(CMD_WIDGET_NEXT, Bundle.EMPTY))
                .add(SessionCommand(CMD_WIDGET_PREV, Bundle.EMPTY))
                .build()
            val curState = playbackManager.uiState.value
            val layout = buildNotificationCustomLayout(
                sourceKind = playbackManager.activeNotificationSource(),
                isFavorite = curState.currentTrack?.isFavorite == true,
                isDisliked = playbackManager.isCurrentTrackDisliked(),
                shuffleEnabled = curState.shuffleEnabled,
                repeatMode = curState.repeatMode
            )
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setCustomLayout(layout)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_WIDGET_PLAY_PAUSE,
                CMD_WIDGET_NEXT,
                CMD_WIDGET_PREV -> {
                    val action = customCommand.customAction
                    return serviceScope.future(Dispatchers.Main.immediate) {
                        val curState = playbackManager.uiState.value
                        if (curState.currentTrack == null && curState.queue.isEmpty()) {
                            playbackManager.restorePersistedSessionIfEmpty()
                        }
                        when (action) {
                            CMD_WIDGET_PLAY_PAUSE -> {
                                val afterRestore = playbackManager.uiState.value
                                if (afterRestore.currentTrack == null && afterRestore.queue.isEmpty()) {
                                    startFirstAvailableHomeTrack()
                                } else {
                                    playbackManager.togglePlayPause()
                                }
                            }
                            CMD_WIDGET_NEXT -> playbackManager.skipNext()
                            CMD_WIDGET_PREV -> playbackManager.skipPrevious()
                        }
                        val updated = playbackManager.uiState.value
                        val layout = buildNotificationCustomLayout(
                            sourceKind = playbackManager.activeNotificationSource(),
                            isFavorite = updated.currentTrack?.isFavorite == true,
                            isDisliked = playbackManager.isCurrentTrackDisliked(),
                            shuffleEnabled = updated.shuffleEnabled,
                            repeatMode = updated.repeatMode
                        )
                        session.setCustomLayout(layout)
                        session.setMediaButtonPreferences(layout)
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                }
                CMD_TOGGLE_LIKE -> playbackManager.toggleCurrentFavorite()
                CMD_TOGGLE_DISLIKE -> playbackManager.toggleCurrentDislike()
                CMD_TOGGLE_SHUFFLE -> playbackManager.toggleShuffle()
                CMD_CYCLE_REPEAT -> playbackManager.cycleRepeatMode()
                CMD_CYCLE_PLAYBACK_MODE -> playbackManager.cycleNotificationPlaybackMode()
                else -> return Futures.immediateFuture(
                    SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED)
                )
            }
            val updated = playbackManager.uiState.value
            val layout = buildNotificationCustomLayout(
                sourceKind = playbackManager.activeNotificationSource(),
                isFavorite = updated.currentTrack?.isFavorite == true,
                isDisliked = playbackManager.isCurrentTrackDisliked(),
                shuffleEnabled = updated.shuffleEnabled,
                repeatMode = updated.repeatMode
            )
            session.setCustomLayout(layout)
            session.setMediaButtonPreferences(layout)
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

        const val EXTRA_OPEN_NOW_PLAYING = "com.rexmusic.app.extra.OPEN_NOW_PLAYING"

        internal const val CMD_TOGGLE_LIKE = "com.rexmusic.app.action.TOGGLE_LIKE"
        internal const val CMD_TOGGLE_DISLIKE = "com.rexmusic.app.action.TOGGLE_DISLIKE"
        internal const val CMD_TOGGLE_SHUFFLE = "com.rexmusic.app.action.TOGGLE_SHUFFLE"
        internal const val CMD_CYCLE_REPEAT = "com.rexmusic.app.action.CYCLE_REPEAT"
        internal const val CMD_CYCLE_PLAYBACK_MODE = "com.rexmusic.app.action.CYCLE_PLAYBACK_MODE"
        internal const val CMD_WIDGET_PLAY_PAUSE = "com.rexmusic.app.action.WIDGET_PLAY_PAUSE"
        internal const val CMD_WIDGET_NEXT = "com.rexmusic.app.action.WIDGET_NEXT"
        internal const val CMD_WIDGET_PREV = "com.rexmusic.app.action.WIDGET_PREV"

        /**
         * Source-matched system notification controls:
         * - SPOTIFY: Heart (Like/Save) + Shuffle + Repeat (Off/All/One) — matching native Spotify controls.
         * - YOUTUBE_MUSIC: Thumbs Up (Like) in slot 1 + Playback Mode Cycle (Off -> Shuffle -> Repeat All -> Repeat One) in slot 2 (no Dislike).
         * - LOCAL: Heart (Favorite) + Shuffle + Repeat (Off/All/One).
         */
        internal fun buildNotificationCustomLayout(
            sourceKind: com.rexmusic.app.domain.source.MusicSourceKind = com.rexmusic.app.domain.source.MusicSourceKind.LOCAL,
            isFavorite: Boolean,
            isDisliked: Boolean = false,
            shuffleEnabled: Boolean,
            repeatMode: RepeatMode = RepeatMode.OFF
        ): ImmutableList<CommandButton> {
            val shuffleBtn = CommandButton.Builder(
                if (shuffleEnabled) CommandButton.ICON_SHUFFLE_ON else CommandButton.ICON_SHUFFLE_OFF
            )
                .setCustomIconResId(
                    if (shuffleEnabled) R.drawable.ic_notif_shuffle_on else R.drawable.ic_notif_shuffle_off
                )
                .setDisplayName(if (shuffleEnabled) "Shuffle On" else "Shuffle Off")
                .setSessionCommand(SessionCommand(CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .build()

            val (repeatConst, repeatRes, repeatLabel) = when (repeatMode) {
                RepeatMode.ONE -> Triple(CommandButton.ICON_REPEAT_ONE, R.drawable.ic_notif_repeat_one, "Repeat One")
                RepeatMode.ALL -> Triple(CommandButton.ICON_REPEAT_ALL, R.drawable.ic_notif_repeat_all, "Repeat All")
                RepeatMode.OFF -> Triple(CommandButton.ICON_REPEAT_OFF, R.drawable.ic_notif_repeat_off, "Repeat Off")
            }
            val repeatBtn = CommandButton.Builder(repeatConst)
                .setCustomIconResId(repeatRes)
                .setDisplayName(repeatLabel)
                .setSessionCommand(SessionCommand(CMD_CYCLE_REPEAT, Bundle.EMPTY))
                .build()

            return when (sourceKind) {
                com.rexmusic.app.domain.source.MusicSourceKind.YOUTUBE_MUSIC -> {
                    val thumbUpBtn = CommandButton.Builder(
                        if (isFavorite) CommandButton.ICON_THUMB_UP_FILLED else CommandButton.ICON_THUMB_UP_UNFILLED
                    )
                        .setCustomIconResId(
                            if (isFavorite) R.drawable.ic_notif_thumb_up_on else R.drawable.ic_notif_thumb_up_off
                        )
                        .setDisplayName(if (isFavorite) "Remove Like" else "Like")
                        .setSessionCommand(SessionCommand(CMD_TOGGLE_LIKE, Bundle.EMPTY))
                        .build()

                    val (modeConst, modeRes, modeLabel) = when {
                        shuffleEnabled -> Triple(
                            CommandButton.ICON_SHUFFLE_ON,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(true, repeatMode).iconRes,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(true, repeatMode).label
                        )
                        repeatMode == RepeatMode.ONE -> Triple(
                            CommandButton.ICON_REPEAT_ONE,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.ONE).iconRes,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.ONE).label
                        )
                        repeatMode == RepeatMode.ALL -> Triple(
                            CommandButton.ICON_REPEAT_ALL,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.ALL).iconRes,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.ALL).label
                        )
                        else -> Triple(
                            CommandButton.ICON_SHUFFLE_OFF,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.OFF).iconRes,
                            RexNowPlayingSurfaceSync.resolveCycleModeIcon(false, RepeatMode.OFF).label
                        )
                    }
                    val playbackModeBtn = CommandButton.Builder(modeConst)
                        .setCustomIconResId(modeRes)
                        .setDisplayName(modeLabel)
                        .setSessionCommand(SessionCommand(CMD_CYCLE_PLAYBACK_MODE, Bundle.EMPTY))
                        .build()

                    ImmutableList.of(thumbUpBtn, playbackModeBtn)
                }

                com.rexmusic.app.domain.source.MusicSourceKind.SPOTIFY,
                com.rexmusic.app.domain.source.MusicSourceKind.LOCAL -> {
                    val likeBtn = CommandButton.Builder(
                        if (isFavorite) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED
                    )
                        .setCustomIconResId(
                            if (isFavorite) R.drawable.ic_notif_like_on else R.drawable.ic_notif_like_off
                        )
                        .setDisplayName(if (isFavorite) "Unlike" else "Like")
                        .setSessionCommand(SessionCommand(CMD_TOGGLE_LIKE, Bundle.EMPTY))
                        .build()

                    ImmutableList.of(likeBtn, shuffleBtn, repeatBtn)
                }
            }
        }

        internal fun pickFirstPlayableHomeFeedTracks(
            feed: OnlineHomeFeed,
            limit: Int = 15
        ): List<OnlineCatalogTrack> {
            val out = LinkedHashMap<String, OnlineCatalogTrack>()
            for (shelf in feed.shelves) {
                for (item in shelf.items) {
                    val track = item.track ?: continue
                    val key = track.videoId.ifBlank { "${track.title}|${track.artist}" }
                    out.putIfAbsent(key, track)
                    if (out.size >= limit) return out.values.toList()
                }
            }
            for (track in feed.historyTracks) {
                val key = track.videoId.ifBlank { "${track.title}|${track.artist}" }
                out.putIfAbsent(key, track)
                if (out.size >= limit) return out.values.toList()
            }
            for (shelf in feed.exploreShelves) {
                for (item in shelf.items) {
                    val track = item.track ?: continue
                    val key = track.videoId.ifBlank { "${track.title}|${track.artist}" }
                    out.putIfAbsent(key, track)
                    if (out.size >= limit) return out.values.toList()
                }
            }
            return out.values.toList()
        }
    }
}
