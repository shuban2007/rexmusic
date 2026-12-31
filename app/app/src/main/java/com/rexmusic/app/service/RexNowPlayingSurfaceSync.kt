package com.rexmusic.app.service

import com.rexmusic.app.R
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.source.MusicSourceKind

/**
 * Single source of truth describing playback metadata, mode-specific control icons, and
 * persistent Shuffle → Repeat All → Repeat One → Off cycle shared by both the native Android
 * media notification (`MusicPlaybackService`) and RexMusic's home screen widgets.
 */
data class RexPlaybackSurfaceSnapshot(
    val trackId: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val positionMs: Long,
    val isPlaying: Boolean,
    val isBuffering: Boolean,
    val isFavorite: Boolean,
    val isDisliked: Boolean,
    val shuffleEnabled: Boolean,
    val repeatMode: RepeatMode,
    val sourceKind: MusicSourceKind,
    val artworkUri: String?
)

data class RexCycleModeIconSpec(
    val iconRes: Int,
    val label: String,
    val isActive: Boolean
)

data class RexLikeIconSpec(
    val iconRes: Int,
    val label: String
)

object RexNowPlayingSurfaceSync {

    fun captureSnapshot(
        uiState: PlaybackUiState,
        activeSourceKind: MusicSourceKind,
        isDisliked: Boolean
    ): RexPlaybackSurfaceSnapshot {
        val track = uiState.currentTrack
        return RexPlaybackSurfaceSnapshot(
            trackId = track?.id ?: 0L,
            title = track?.title.orEmpty(),
            artist = track?.artist.orEmpty(),
            album = track?.album.orEmpty(),
            durationMs = maxOf(uiState.durationMs, track?.durationMs ?: 0L).coerceAtLeast(0L),
            positionMs = uiState.positionMs.coerceAtLeast(0L),
            isPlaying = uiState.isPlaying,
            isBuffering = uiState.isBuffering,
            isFavorite = track?.isFavorite == true,
            isDisliked = isDisliked,
            shuffleEnabled = uiState.shuffleEnabled,
            repeatMode = uiState.repeatMode,
            sourceKind = activeSourceKind,
            artworkUri = track?.artworkUri
        )
    }

    /**
     * Unified mode-cycle icon & state (Off → Shuffle → Repeat All → Repeat One → Off)
     * shared identically by the YouTube Music notification slot AND both home screen widgets.
     */
    fun resolveCycleModeIcon(
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode
    ): RexCycleModeIconSpec = when {
        shuffleEnabled -> RexCycleModeIconSpec(
            iconRes = R.drawable.ic_notif_shuffle_on,
            label = "Shuffle On",
            isActive = true
        )
        repeatMode == RepeatMode.ONE -> RexCycleModeIconSpec(
            iconRes = R.drawable.ic_notif_repeat_one,
            label = "Repeat One",
            isActive = true
        )
        repeatMode == RepeatMode.ALL -> RexCycleModeIconSpec(
            iconRes = R.drawable.ic_notif_repeat_all,
            label = "Repeat All",
            isActive = true
        )
        else -> RexCycleModeIconSpec(
            iconRes = R.drawable.ic_notif_shuffle_off,
            label = "Shuffle Off",
            isActive = false
        )
    }

    /**
     * Source-matched Like button icon: Thumb-Up on YouTube Music, Heart on Spotify & Local.
     */
    fun resolveLikeIcon(
        sourceKind: MusicSourceKind,
        isFavorite: Boolean
    ): RexLikeIconSpec = when (sourceKind) {
        MusicSourceKind.YOUTUBE_MUSIC -> RexLikeIconSpec(
            iconRes = if (isFavorite) R.drawable.ic_notif_thumb_up_on else R.drawable.ic_notif_thumb_up_off,
            label = if (isFavorite) "Remove Like" else "Like"
        )
        MusicSourceKind.SPOTIFY,
        MusicSourceKind.LOCAL -> RexLikeIconSpec(
            iconRes = if (isFavorite) R.drawable.ic_notif_like_on else R.drawable.ic_notif_like_off,
            label = if (isFavorite) "Unlike" else "Like"
        )
    }

    /**
     * Resolves artwork bytes using the exact same priority chain as the notification player:
     * live emitted bytes -> playback manager cache -> RexBitmapLoader track loader.
     */
    suspend fun resolveCanonicalArtworkBytes(
        playbackManager: RexPlaybackManager,
        bitmapLoader: RexBitmapLoader,
        trackId: Long,
        emittedArtwork: Pair<Long, ByteArray?>?
    ): ByteArray? {
        if (trackId == 0L) return null
        val emittedMatch = emittedArtwork?.takeIf { it.first == trackId }?.second?.takeIf { it.isNotEmpty() }
        if (emittedMatch != null) return emittedMatch

        val cached = playbackManager.artworkBytesForTrack(trackId)?.takeIf { it.isNotEmpty() }
        if (cached != null) return cached

        val track = playbackManager.uiState.value.currentTrack?.takeIf { it.id == trackId } ?: return null
        return runCatching { bitmapLoader.loadArtworkBytesForTrack(track) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
    }
}
