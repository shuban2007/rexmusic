package com.rexmusic.app.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reliable, zero-spam coordinator syncing RexMusic playback metadata, real ticking timeline
 * (`playbackManager.positionMs`), canonical artwork, and atomic widget presets (`widgetStyle`,
 * `widgetColorMode`, `widgetAmoledPureBlack`) directly into single-layout `RemoteViews`.
 *
 * Key design choices (fixes Xiaomi HyperOS / `MiuiHome` lag, stale cover art, wrong Like state,
 * glitched Play/Pause, frozen timeline, and broken `Material 3 ↔ Vinyl` theme switches):
 * - **NO 160ms Bitmap Binder flood!** (Earlier 12.5 IPCs/sec of bitmaps choked `AppWidgetService`
 *   and `MiuiHome`, causing dropped Play/Pause, Art, Like, Timeline, and Theme updates.)
 * - **Single-layout `RemoteViews` per placed `appWidgetId`** matched to its real live size options
 *   for 100% atomic updates of Title + Artist + Art + Play/Pause + Like + Cycle + Progress + Theme.
 * - **1 Hz lightweight (~300 byte, zero-bitmap) `partiallyUpdateAppWidget` timeline tick** matched
 *   to each Hero widget's exact bucket `layoutRes`, strictly while playing & screen is on.
 * - Serializes every update behind [updateMutex] + [RexWidgetSyncEngine]'s monotonic generation
 *   counter so stale timeline ticks can never land on top of a newly saved preset.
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
    private val updateMutex = Mutex()
    private val nightModeFlow = MutableStateFlow(Configuration.UI_MODE_NIGHT_UNDEFINED)
    private val powerManager by lazy { appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager }

    @Volatile private var lastRenderedState: RexWidgetState? = null
    @Volatile private var lastFullTransitionKey: RexWidgetTransitionKey? = null
    @Volatile private var lastFullNightMask: Int = Configuration.UI_MODE_NIGHT_UNDEFINED
    @Volatile private var lastProgressBucketSent: Long = -1L
    @Volatile private var lastSnapshotPersistMs: Long = 0L
    @Volatile private var heartbeatJob: Job? = null
    @Volatile private var screenInteractive: Boolean = true
    @Volatile private var cachedArtTrackId: Long = 0L
    @Volatile private var cachedArtUri: String? = null
    @Volatile private var cachedArtBytesInMem: ByteArray? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> screenInteractive = false
                Intent.ACTION_SCREEN_ON -> {
                    screenInteractive = true
                    requestImmediateSync(forceFull = false)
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
        val effectiveNightModeMask: Int,
        val forceFull: Boolean
    )

    fun start() {
        if (!started.compareAndSet(false, true)) return
        nightModeFlow.value = readUiNightModeMask(appContext.resources?.configuration)
        screenInteractive = powerManager?.isInteractive ?: true
        lastRenderedState = runCatching { RexWidgetSnapshotStore.load(appContext) }.getOrNull()

        runCatching { appContext.registerComponentCallbacks(configCallbacks) }
            .onFailure { Log.w(TAG, "Failed to register widget night-mode listener", it) }
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
            }
            ContextCompat.registerReceiver(appContext, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { Log.w(TAG, "Failed to register screen state receiver", it) }

        scope.launch {
            var lastHandledPulse = syncPulseFlow.value.first
            combine(
                playbackManager.uiState,
                playbackManager.positionMs,
                playbackManager.currentArtwork,
                prefsRepo.preferences,
                nightModeFlow
            ) { ui, livePositionMs, artworkPair, prefs, nightModeMask ->
                val state = buildRexWidgetState(
                    playbackState = ui,
                    livePositionMs = livePositionMs,
                    activeNotificationSource = playbackManager.activeNotificationSource(),
                    prefs = prefs
                )
                WidgetRawEmission(
                    state = state,
                    emittedArtwork = artworkPair,
                    effectiveNightModeMask = resolveEffectiveNightModeMask(
                        themeColorMode = state.themeColorMode,
                        nightModeMask = nightModeMask
                    ),
                    forceFull = false
                )
            }.combine(syncPulseFlow) { emission, pulse ->
                val pulseChanged = pulse.first != lastHandledPulse
                if (pulseChanged) lastHandledPulse = pulse.first
                emission.copy(forceFull = pulseChanged && pulse.second)
            }.collect { emission ->
                try {
                    handleEmission(emission)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Throwable) {
                    Log.w(TAG, "Transient widget sync failure (continuing loop)", err)
                }
            }
        }

        // Lightweight 1 Hz local heartbeat keeps timeline ticking smoothly and self-heals missed updates
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(RexWidgetSyncEngine.LIVE_PROGRESS_TICK_MS)
                try {
                    if (!screenInteractive || !(powerManager?.isInteractive ?: true)) continue
                    if (!hasInstalledWidgets(appContext)) continue
                    val ui = playbackManager.uiState.value
                    val livePos = playbackManager.positionMs.value
                    val prefs = prefsRepo.preferences.first()
                    val state = buildRexWidgetState(
                        playbackState = ui,
                        livePositionMs = livePos,
                        activeNotificationSource = playbackManager.activeNotificationSource(),
                        prefs = prefs
                    )
                    handleEmission(
                        WidgetRawEmission(
                            state = state,
                            emittedArtwork = playbackManager.currentArtwork.value,
                            effectiveNightModeMask = resolveEffectiveNightModeMask(
                                themeColorMode = state.themeColorMode,
                                nightModeMask = nightModeFlow.value
                            ),
                            forceFull = false
                        )
                    )
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Throwable) {
                    Log.w(TAG, "Widget heartbeat error (continuing)", err)
                }
            }
        }
    }

    private suspend fun handleEmission(emission: WidgetRawEmission) {
        val rawState = emission.state
        val emittedMatch = emission.emittedArtwork
            ?.takeIf { it.first == rawState.trackId }
            ?.second
            ?.takeIf { it.isNotEmpty() }
        val resolvedArtBytes = when {
            !rawState.hasTrack -> null
            emittedMatch != null -> emittedMatch
            cachedArtTrackId == rawState.trackId &&
                cachedArtUri == rawState.artworkUri &&
                cachedArtBytesInMem?.isNotEmpty() == true -> cachedArtBytesInMem
            else -> RexNowPlayingSurfaceSync.resolveCanonicalArtworkBytes(
                playbackManager = playbackManager,
                bitmapLoader = bitmapLoader,
                trackId = rawState.trackId,
                emittedArtwork = emission.emittedArtwork
            )
        }
        val artHash = resolvedArtBytes?.contentHashCode() ?: 0

        updateMutex.withLock {
            val plan = RexWidgetSyncEngine.planUpdate(
                previousState = lastRenderedState,
                previousTransitionKey = lastFullTransitionKey,
                previousNightMask = lastFullNightMask,
                previousProgressBucket = lastProgressBucketSent,
                rawNextState = rawState,
                artworkHash = artHash,
                nextNightMask = emission.effectiveNightModeMask,
                forceFull = emission.forceFull
            )

            when (plan.action) {
                RexWidgetSyncEngine.UpdateAction.NO_OP -> Unit

                RexWidgetSyncEngine.UpdateAction.PARTIAL_PROGRESS_ONLY -> {
                    val gen = RexWidgetSyncEngine.currentGeneration()
                    val state = plan.sanitizedState
                    lastProgressBucketSent = RexWidgetSyncEngine.progressBucketMs(state)
                    lastRenderedState = state
                    persistSnapshotThrottled(state, force = false)
                    if (hasInstalledWidgets(appContext)) {
                        RexWidgetProviders.updateProgressOnly(appContext, state, expectedGeneration = gen)
                    }
                }

                RexWidgetSyncEngine.UpdateAction.FULL_STYLE_SWITCH,
                RexWidgetSyncEngine.UpdateAction.FULL_METADATA_CHANGE -> {
                    RexWidgetSyncEngine.nextGeneration()
                    val state = plan.sanitizedState
                    if (plan.action == RexWidgetSyncEngine.UpdateAction.FULL_STYLE_SWITCH) {
                        RexWidgetArtworkRenderer.clearCache()
                    }

                    lastRenderedState = state
                    lastFullTransitionKey = plan.transitionKey
                    lastFullNightMask = plan.effectiveNightModeMask
                    lastProgressBucketSent = RexWidgetSyncEngine.progressBucketMs(state)

                    val cachedArt = if (state.hasTrack) {
                        if (resolvedArtBytes != null && resolvedArtBytes.isNotEmpty()) {
                            val needsDiskSave = cachedArtTrackId != state.trackId ||
                                cachedArtUri != state.artworkUri ||
                                cachedArtBytesInMem?.contentHashCode() != artHash
                            cachedArtTrackId = state.trackId
                            cachedArtUri = state.artworkUri
                            cachedArtBytesInMem = resolvedArtBytes
                            if (needsDiskSave) {
                                RexWidgetSnapshotStore.saveArtworkCacheFile(appContext, state.trackId, resolvedArtBytes)
                            }
                            resolvedArtBytes
                        } else {
                            RexWidgetSnapshotStore.loadArtworkBytes(appContext, state.trackId)
                        }
                    } else {
                        cachedArtTrackId = 0L
                        cachedArtUri = null
                        cachedArtBytesInMem = null
                        null
                    }
                    persistSnapshotThrottled(state, force = true)

                    if (hasInstalledWidgets(appContext)) {
                        runCatching {
                            RexWidgetProviders.updateAllWidgets(
                                context = appContext,
                                state = state,
                                artworkBytes = cachedArt,
                                previousIsPlaying = plan.previousIsPlayingForAnimation
                            )
                        }.onFailure { Log.w(TAG, "Failed full widget update (${plan.action})", it) }
                    }
                }
            }
        }
    }

    private fun persistSnapshotThrottled(state: RexWidgetState, force: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (force || now - lastSnapshotPersistMs >= SNAPSHOT_PERSIST_INTERVAL_MS) {
            lastSnapshotPersistMs = now
            runCatching { RexWidgetSnapshotStore.save(appContext, state) }
                .onFailure { Log.w(TAG, "Failed saving widget snapshot", it) }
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
        private const val SNAPSHOT_PERSIST_INTERVAL_MS = 5_000L

        private val pulseCounter = AtomicLong(0L)
        private val syncPulseFlow = MutableStateFlow(0L to false)

        private val PROVIDER_CLASSES: List<Class<*>> = listOf(
            RexCompactBarWidgetProvider::class.java,
            RexMaterial3WidgetProvider::class.java
        )

        fun requestImmediateSync(forceFull: Boolean = false) {
            val next = pulseCounter.incrementAndGet()
            syncPulseFlow.value = next to forceFull
        }

        internal fun readUiNightModeMask(config: Configuration?): Int =
            config?.uiMode?.and(Configuration.UI_MODE_NIGHT_MASK) ?: Configuration.UI_MODE_NIGHT_UNDEFINED

        internal fun resolveEffectiveNightModeMask(
            themeColorMode: RexThemeColorMode,
            nightModeMask: Int
        ): Int = if (themeColorMode == RexThemeColorMode.SYSTEM) nightModeMask else 0

        internal fun buildRexWidgetState(
            playbackState: PlaybackUiState,
            livePositionMs: Long = playbackState.positionMs,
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
                uiState = playbackState.copy(positionMs = livePositionMs.coerceAtLeast(0L)),
                activeSourceKind = sourceKind,
                isDisliked = false
            )
            val originBadge = resolveWidgetOriginBadge(track = track, sourceKind = sourceKind)
            return RexWidgetSyncEngine.sanitizeState(
                RexWidgetState(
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
                    themeColorMode = prefs.widgetColorMode,
                    widgetStyle = prefs.widgetStyle,
                    amoledPureBlack = prefs.widgetAmoledPureBlack,
                    hasTrack = hasTrack,
                    artworkUri = surface.artworkUri,
                    updatedAtMs = nowMs
                )
            )
        }
    }
}
