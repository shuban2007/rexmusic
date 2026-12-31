package com.rexmusic.app.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.core.preferences.UserPreferencesRepository
import com.rexmusic.app.core.preferences.UserPreferencesSnapshot
import com.rexmusic.app.domain.model.PlaybackUiState
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.source.MusicSourceKind
import com.rexmusic.app.service.RexBitmapLoader
import com.rexmusic.app.service.RexNowPlayingSurfaceSync
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Observes playback state, loaded artwork (via the exact same [RexBitmapLoader] used by
 * `MusicPlaybackService`), user preferences, and system night-mode changes — syncing widgets
 * strictly from [RexNowPlayingSurfaceSync] snapshots so notification and widgets always match.
 *
 * - Full updates run ONLY on distinct state/artwork/theme/mode transitions (one shared bounded
 *   bitmap per widget kind — never exceeds Android's 1 MB Binder limit!).
 * - Timeline progress updates while playing use lightweight `partiallyUpdateAppWidget` (~1 KB)
 *   every ~10s with zero bitmap re-sent and zero animation reset.
 */
@Singleton
class RexWidgetUpdateCoordinator @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val playbackManager: RexPlaybackManager,
    private val prefsRepo: UserPreferencesRepository,
    private val bitmapLoader: RexBitmapLoader
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val started = AtomicBoolean(false)
    private val nightModeFlow = MutableStateFlow(Configuration.UI_MODE_NIGHT_UNDEFINED)
    private val powerManager by lazy { appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager }

    @Volatile private var lastFullTransitionKey: RexWidgetTransitionKey? = null
    @Volatile private var lastFullNightMask: Int = Configuration.UI_MODE_NIGHT_UNDEFINED
    @Volatile private var lastProgressBucketSent: Long = -1L

    // Preserves exact VinylPlayerView.kt platter rotation angle on pause (22°/sec = 16.36s/rev)
    @Volatile private var turntableAngleDeg: Float = 0f
    @Volatile private var spinJob: Job? = null
    @Volatile private var activeSpinState: RexWidgetState? = null
    @Volatile private var activeSpinArtBytes: ByteArray? = null
    @Volatile private var screenInteractive: Boolean = true
    private var compactSpinBuffers: Array<Bitmap?> = arrayOfNulls(2)
    private var heroSpinBuffers: Array<Bitmap?> = arrayOfNulls(2)
    private var spinBufIndex = 0
    private val spinBufferLock = Any()

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    stopVinylSpinLoop()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenInteractive = true
                    updateVinylSpinLoop(activeSpinState, activeSpinArtBytes)
                }
            }
        }
    }

    private val configCallbacks = object : ComponentCallbacks2 {
        override fun onConfigurationChanged(newConfig: Configuration) {
            nightModeFlow.value = readUiNightModeMask(newConfig)
        }

        override fun onLowMemory() = Unit

        @Deprecated("Deprecated in Java")
        override fun onTrimMemory(level: Int) = Unit
    }

    private data class WidgetRawEmission(
        val state: RexWidgetState,
        val emittedArtwork: Pair<Long, ByteArray?>?,
        val effectiveNightModeMask: Int
    )

    fun start() {
        if (!started.compareAndSet(false, true)) return
        nightModeFlow.value = readUiNightModeMask(appContext.resources?.configuration)
        screenInteractive = powerManager?.isInteractive ?: true
        runCatching { appContext.registerComponentCallbacks(configCallbacks) }
            .onFailure { Log.w(TAG, "Failed to register widget night-mode listener", it) }
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(appContext, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { Log.w(TAG, "Failed to register screen state receiver for vinyl widget spin", it) }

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
                WidgetRawEmission(
                    state = state,
                    emittedArtwork = artworkPair,
                    effectiveNightModeMask = resolveEffectiveNightModeMask(
                        themeColorMode = state.themeColorMode,
                        nightModeMask = nightModeMask
                    )
                )
            }
                .distinctUntilChanged { old, new ->
                    old.state.trackId == new.state.trackId &&
                        old.state.hasTrack == new.state.hasTrack &&
                        old.state.title == new.state.title &&
                        old.state.artist == new.state.artist &&
                        old.state.isPlaying == new.state.isPlaying &&
                        old.state.isBuffering == new.state.isBuffering &&
                        old.state.isLiked == new.state.isLiked &&
                        old.state.shuffleEnabled == new.state.shuffleEnabled &&
                        old.state.repeatMode == new.state.repeatMode &&
                        old.state.sourceKind == new.state.sourceKind &&
                        old.state.originBadge == new.state.originBadge &&
                        old.state.appThemeStyle == new.state.appThemeStyle &&
                        old.state.themeColorMode == new.state.themeColorMode &&
                        old.state.widgetStyle == new.state.widgetStyle &&
                        old.state.amoledPureBlack == new.state.amoledPureBlack &&
                        old.state.artworkUri == new.state.artworkUri &&
                        old.emittedArtwork?.first == new.emittedArtwork?.first &&
                        (old.emittedArtwork?.second?.isNotEmpty() == true) == (new.emittedArtwork?.second?.isNotEmpty() == true) &&
                        old.effectiveNightModeMask == new.effectiveNightModeMask &&
                        progressBucketFor(old.state) == progressBucketFor(new.state)
                }
                .collect { emission ->
                    handleEmission(emission)
                }
        }
    }

    private suspend fun handleEmission(emission: WidgetRawEmission) {
        val state = emission.state
        val resolvedArtBytes = if (state.hasTrack) {
            RexNowPlayingSurfaceSync.resolveCanonicalArtworkBytes(
                playbackManager = playbackManager,
                bitmapLoader = bitmapLoader,
                trackId = state.trackId,
                emittedArtwork = emission.emittedArtwork
            )
        } else {
            null
        }
        val artHash = resolvedArtBytes?.contentHashCode() ?: 0
        val transitionKey = state.toTransitionKey(artworkHash = artHash)
        val isFullChange = transitionKey != lastFullTransitionKey ||
            emission.effectiveNightModeMask != lastFullNightMask

        if (isFullChange) {
            val previousIsPlaying = RexWidgetSnapshotStore.load(appContext).isPlaying
            lastFullTransitionKey = transitionKey
            lastFullNightMask = emission.effectiveNightModeMask
            lastProgressBucketSent = progressBucketFor(state)

            RexWidgetSnapshotStore.save(appContext, state)
            val cachedArt = if (state.hasTrack) {
                if (resolvedArtBytes != null && resolvedArtBytes.isNotEmpty()) {
                    RexWidgetSnapshotStore.saveArtworkCacheFile(appContext, state.trackId, resolvedArtBytes)
                    resolvedArtBytes
                } else {
                    RexWidgetSnapshotStore.loadArtworkBytes(appContext, state.trackId)
                }
            } else {
                null
            }
            if (hasInstalledWidgets(appContext)) {
                runCatching {
                    RexWidgetProviders.updateAllWidgets(
                        context = appContext,
                        state = state,
                        artworkBytes = cachedArt,
                        previousIsPlaying = previousIsPlaying,
                        turntableAngleDeg = turntableAngleDeg
                    )
                }.onFailure { Log.w(TAG, "Failed to update widgets", it) }
            }
            activeSpinState = state
            activeSpinArtBytes = cachedArt
            updateVinylSpinLoop(state, cachedArt)
        } else if (state.hasTrack && state.isPlaying) {
            val bucket = progressBucketFor(state)
            if (bucket != lastProgressBucketSent) {
                lastProgressBucketSent = bucket
                RexWidgetSnapshotStore.save(appContext, state)
                if (hasInstalledWidgets(appContext)) {
                    RexWidgetProviders.updateProgressOnly(appContext, state)
                }
            }
        }
    }

    private fun stopVinylSpinLoop() {
        spinJob?.cancel()
        spinJob = null
    }

    private fun updateVinylSpinLoop(state: RexWidgetState?, artworkBytes: ByteArray?) {
        val shouldSpin = state != null &&
            state.hasTrack &&
            state.isPlaying &&
            state.widgetStyle == RexWidgetStyle.VINYL_STUDIO &&
            screenInteractive &&
            (powerManager?.isInteractive ?: true) &&
            hasInstalledWidgets(appContext)
        if (!shouldSpin) {
            stopVinylSpinLoop()
            return
        }
        stopVinylSpinLoop()
        val spinState = state ?: return
        spinJob = scope.launch {
            val isLight = RexWidgetArtworkRenderer.resolveIsLight(appContext, spinState.themeColorMode)
            val palette = RexWidgetArtworkRenderer.resolvePalette(appContext, spinState, isLight, artworkBytes)
            val compactBase = RexWidgetArtworkRenderer.renderVinylLabelBase(
                appContext, RexWidgetKind.COMPACT_BAR, spinState, artworkBytes, palette
            )
            val heroBase = RexWidgetArtworkRenderer.renderVinylLabelBase(
                appContext, RexWidgetKind.HERO_PLAYER, spinState, artworkBytes, palette
            )
            var lastTickMs = SystemClock.elapsedRealtime()
            while (isActive && screenInteractive && (powerManager?.isInteractive ?: true)) {
                delay(VINYL_SPIN_FRAME_MS)
                if (!hasInstalledWidgets(appContext)) break
                val nowMs = SystemClock.elapsedRealtime()
                val dtSec = ((nowMs - lastTickMs).coerceIn(0L, 500L)) / 1000f
                lastTickMs = nowMs
                turntableAngleDeg = (turntableAngleDeg + dtSec * RexWidgetArtworkRenderer.TURNTABLE_DEG_PER_SEC) % 360f
                val compactBmp: Bitmap
                val heroBmp: Bitmap
                synchronized(spinBufferLock) {
                    val slot = spinBufIndex and 1
                    spinBufIndex = (spinBufIndex + 1) and 1
                    compactBmp = RexWidgetArtworkRenderer.renderRotatedVinylLabel(
                        compactBase, turntableAngleDeg, compactSpinBuffers[slot]
                    ).also { compactSpinBuffers[slot] = it }
                    heroBmp = RexWidgetArtworkRenderer.renderRotatedVinylLabel(
                        heroBase, turntableAngleDeg, heroSpinBuffers[slot]
                    ).also { heroSpinBuffers[slot] = it }
                }
                RexWidgetProviders.updateVinylLabelRotationOnly(
                    context = appContext,
                    compactLabelBitmap = compactBmp,
                    heroLabelBitmap = heroBmp
                )
            }
        }
    }

    private fun progressBucketFor(state: RexWidgetState): Long =
        if (state.isPlaying) {
            state.positionMs.coerceAtLeast(0L) / PROGRESS_PARTIAL_UPDATE_INTERVAL_MS
        } else {
            state.positionMs.coerceAtLeast(0L) / 1000L
        }

    private fun hasInstalledWidgets(context: Context): Boolean = runCatching {
        val manager = AppWidgetManager.getInstance(context) ?: return@runCatching false
        PROVIDER_CLASSES.any { cls ->
            manager.getAppWidgetIds(ComponentName(context, cls)).isNotEmpty()
        }
    }.getOrDefault(false)

    companion object {
        private const val TAG = "RexWidgetCoordinator"
        private const val PROGRESS_PARTIAL_UPDATE_INTERVAL_MS = 10_000L
        private const val VINYL_SPIN_FRAME_MS = 180L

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
            val surface = RexNowPlayingSurfaceSync.captureSnapshot(
                uiState = playbackState,
                activeSourceKind = sourceKind,
                isDisliked = false
            )
            val originBadge = resolveWidgetOriginBadge(track = track, sourceKind = sourceKind)
            return RexWidgetState(
                trackId = surface.trackId,
                title = surface.title,
                artist = surface.artist,
                album = surface.album,
                durationMs = surface.durationMs,
                positionMs = surface.positionMs,
                isPlaying = surface.isPlaying,
                isBuffering = surface.isBuffering,
                isLiked = surface.isFavorite,
                shuffleEnabled = surface.shuffleEnabled,
                repeatMode = surface.repeatMode,
                sourceKind = sourceKind,
                originBadge = originBadge,
                appThemeStyle = prefs.appThemeStyle,
                themeColorMode = prefs.themeColorMode,
                widgetStyle = prefs.widgetStyle,
                amoledPureBlack = prefs.amoledPureBlack,
                hasTrack = hasTrack,
                artworkUri = surface.artworkUri,
                updatedAtMs = nowMs
            )
        }
    }
}
