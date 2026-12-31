package com.rexmusic.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.util.Log
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.preferences.UserPreferencesSnapshot
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.source.MusicSourceKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Observes playback state, loaded artwork, user preferences, and system night-mode changes,
 * persisting lightweight widget snapshots and dispatching [RexWidgetProviders.updateAllWidgets]
 * strictly on meaningful transitions (zero 1 Hz polling timer).
 */
@Singleton
class RexWidgetUpdateCoordinator @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val playbackManager: RexPlaybackManager,
    private val prefsRepo: UserPreferencesRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val nightModeFlow = MutableStateFlow(Configuration.UI_MODE_NIGHT_UNDEFINED)

    private val configCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) {
            nightModeFlow.value = readUiNightModeMask(newConfig)
        }

        override fun onLowMemory() = Unit

        @Deprecated("Deprecated in Java")
        override fun onTrimMemory(level: Int) = Unit
    }

    private data class WidgetEmission(
        val state: RexWidgetState,
        val key: RexWidgetTransitionKey,
        val artworkBytes: ByteArray?,
        val effectiveNightModeMask: Int
    )

    fun start() {
        if (!started.compareAndSet(false, true)) return
        nightModeFlow.value = readUiNightModeMask(appContext.resources?.configuration)
        runCatching { appContext.registerComponentCallbacks(configCallbacks) }
            .onFailure { Log.w(TAG, "Failed to register widget night-mode listener", it) }

        scope.launch {
            combine(
                playbackManager.uiState,
                playbackManager.currentArtwork,
                prefsRepo.preferences,
                nightModeFlow
            ) { ui, artworkPair, prefs, nightModeMask ->
                val activeSource = playbackManager.activeNotificationSource()
                val state = buildRexWidgetState(
                    playbackState = ui,
                    activeNotificationSource = activeSource,
                    prefs = prefs
                )
                val matchingArt = if (state.hasTrack) {
                    artworkPair
                        ?.takeIf { it.first == state.trackId }
                        ?.second
                        ?: playbackManager.artworkBytesForTrack(state.trackId)
                } else {
                    null
                }
                val artHash = matchingArt?.contentHashCode() ?: 0
                WidgetEmission(
                    state = state,
                    key = state.toTransitionKey(artworkHash = artHash),
                    artworkBytes = matchingArt,
                    effectiveNightModeMask = resolveEffectiveNightModeMask(
                        themeColorMode = state.themeColorMode,
                        nightModeMask = nightModeMask
                    )
                )
            }
                .distinctUntilChanged { old, new ->
                    old.key == new.key &&
                        old.effectiveNightModeMask == new.effectiveNightModeMask
                }
                .collect { emission ->
                    persistAndDispatch(emission)
                }
        }
    }

    private fun persistAndDispatch(emission: WidgetEmission) {
        val previousIsPlaying = RexWidgetSnapshotStore.load(appContext).isPlaying
        RexWidgetSnapshotStore.save(appContext, emission.state)
        val cachedArtBytes = if (emission.state.hasTrack) {
            if (emission.artworkBytes != null && emission.artworkBytes.isNotEmpty()) {
                RexWidgetSnapshotStore.saveArtworkCacheFile(
                    context = appContext,
                    trackId = emission.state.trackId,
                    bytes = emission.artworkBytes
                )
                emission.artworkBytes
            } else {
                RexWidgetSnapshotStore.loadArtworkBytes(appContext, emission.state.trackId)
            }
        } else {
            null
        }
        if (hasInstalledWidgets(appContext)) {
            runCatching {
                RexWidgetProviders.updateAllWidgets(
                    context = appContext,
                    state = emission.state,
                    artworkBytes = cachedArtBytes,
                    previousIsPlaying = previousIsPlaying
                )
            }.onFailure { Log.w(TAG, "Failed to update widgets", it) }
        }
    }

    private fun hasInstalledWidgets(context: Context): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context) ?: return@runCatching false
        PROVIDER_CLASSES.any { cls ->
            manager.getAppWidgetIds(ComponentName(context, cls)).isNotEmpty()
        }
    }.getOrDefault(false)

    companion object {
        private const val TAG = "RexWidgetCoordinator"

        private val PROVIDER_CLASSES: List<Class<*>> = listOf(
            RexCompactBarWidgetProvider::class.java,
            RexMaterial3WidgetProvider::class.java
        )

        internal fun readUiNightModeMask(config: Configuration?): Int =
            config?.uiMode?.and(Configuration.UI_MODE_NIGHT_MASK) ?: Configuration.UI_MODE_NIGHT_UNDEFINED

        internal fun resolveEffectiveNightModeMask(
            themeColorMode: RexThemeColorMode,
            nightModeMask: Int
        ): Int = if (themeColorMode == RexThemeColorMode.SYSTEM) nightModeMask else 0

        internal fun buildRexWidgetState(
            playbackState: PlaybackUiState,
            activeNotificationSource: MusicSourceKind,
            prefs: UserPreferencesSnapshot,
            nowMs: Long = System.currentTimeMillis()
        ): RexWidgetState {
            val track = playbackState.currentTrack
            val hasTrack = track != null
            val sourceKind = resolveWidgetSourceKind(
                hasTrack = hasTrack,
                activeNotificationSource = activeNotificationSource,
                onlineModeEnabled = prefs.onlineModeEnabled,
                activeOnlineSource = prefs.activeOnlineSource
            )
            val originBadge = resolveWidgetOriginBadge(track = track, sourceKind = sourceKind)
            return RexWidgetState(
                trackId = track?.id ?: 0L,
                title = track?.title.orEmpty(),
                artist = track?.artist.orEmpty(),
                album = track?.album.orEmpty(),
                durationMs = maxOf(playbackState.durationMs, track?.durationMs ?: 0L).coerceAtLeast(0L),
                positionMs = playbackState.positionMs.coerceAtLeast(0L),
                isPlaying = playbackState.isPlaying,
                isBuffering = playbackState.isBuffering,
                isLiked = track?.isFavorite == true,
                shuffleEnabled = playbackState.shuffleEnabled,
                repeatMode = playbackState.repeatMode,
                sourceKind = sourceKind,
                originBadge = originBadge,
                appThemeStyle = prefs.appThemeStyle,
                themeColorMode = prefs.themeColorMode,
                widgetStyle = prefs.widgetStyle,
                amoledPureBlack = prefs.amoledPureBlack,
                hasTrack = hasTrack,
                artworkUri = track?.artworkUri,
                updatedAtMs = nowMs
            )
        }
    }
}
