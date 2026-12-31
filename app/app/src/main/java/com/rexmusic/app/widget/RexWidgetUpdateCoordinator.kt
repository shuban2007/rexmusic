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
import kotlinx.coroutines.cancelAndJoin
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
 * Always-live, mutex-serialized coordinator syncing RexMusic playback metadata, real ticking
 * timeline (`playbackManager.positionMs`), artwork, Appearance, and `Material 3 ↔ Vinyl` style
 * switches into the home screen widgets — with zero network/API calls and zero rate-limit impact.
 *
 * Key guarantees:
 * 1. Observes ALL 5 live local streams (`uiState`, `positionMs`, `currentArtwork`, `preferences`,
 *    `nightMode`) plus an explicit sync pulse from `onEnabled` / `onUpdate` / `onAppWidgetOptionsChanged`
 *    and widget transport buttons.
 * 2. Runs a 1 Hz local heartbeat while playing so the timeline advances smoothly every second and
 *    auto-heals any missed emission or stopped Vinyl spin loop.
 * 3. Serializes every full update, style switch, progress tick, and Vinyl spin frame behind
 *    [updateMutex] + [RexWidgetSyncEngine]'s monotonic generation counter — making it impossible
 *    for a stale `partiallyUpdateAppWidget` from the previous style to corrupt a newly switched
 *    `Material 3 ↔ Vinyl` widget.
 * 4. Wraps every emission in `try/catch` so a transient bitmap/launcher hiccup can never kill sync.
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

    // Preserves exact VinylPlayerView.kt platter rotation angle on pause (22°/sec = 16.36s/rev)
    @Volatile private var turntableAngleDeg: Float = 0f
    @Volatile private var spinJob: Job? = null
    @Volatile private var heartbeatJob: Job? = null
    @Volatile private var activeSpinState: RexWidgetState? = null
    @Volatile private var activeSpinArtBytes: ByteArray? = null
    @Volatile private var screenInteractive: Boolean = true

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    stopVinylSpinLoopAsync()
                }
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
        instance = this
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
        }.onFailure { Log.w(TAG, "Failed to register screen state receiver for vinyl widget spin", it) }

        // Main reactive collector combining ALL 5 live local streams + explicit sync pulse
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

        // Lightweight 1 Hz local heartbeat guarantees continuous timeline & self-healing spin loop
        heartbeatJob = scope.launch {
            while (isActive) {
                delay(RexWidgetSyncEngine.LIVE_PROGRESS_TICK_MS)
                try {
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
                    val emission = WidgetRawEmission(
                        state = state,
                        emittedArtwork = playbackManager.currentArtwork.value,
                        effectiveNightModeMask = resolveEffectiveNightModeMask(
                            themeColorMode = state.themeColorMode,
                            nightModeMask = nightModeFlow.value
                        ),
                        forceFull = false
                    )
                    handleEmission(emission)
                    // Self-heal Vinyl spin loop if active & screen on but job stopped
                    if (shouldSpinVinyl(activeSpinState) && (spinJob?.isActive != true)) {
                        ensureVinylSpinLoop(
                            generation = RexWidgetSyncEngine.currentGeneration(),
                            state = activeSpinState,
                            artworkBytes = activeSpinArtBytes
                        )
                    }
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
        val resolvedArtBytes = if (rawState.hasTrack) {
            RexNowPlayingSurfaceSync.resolveCanonicalArtworkBytes(
                playbackManager = playbackManager,
                bitmapLoader = bitmapLoader,
                trackId = rawState.trackId,
                emittedArtwork = emission.emittedArtwork
            )
        } else {
            null
        }
        val artHash = resolvedArtBytes?.contentHashCode() ?: 0

        val spinRestartSpec: Triple<Long, RexWidgetState, ByteArray?>? = updateMutex.withLock {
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
                RexWidgetSyncEngine.UpdateAction.NO_OP -> null

                RexWidgetSyncEngine.UpdateAction.PARTIAL_PROGRESS_ONLY -> {
                    val gen = RexWidgetSyncEngine.currentGeneration()
                    val state = plan.sanitizedState
                    lastProgressBucketSent = RexWidgetSyncEngine.progressBucketMs(state)
                    lastRenderedState = state
                    persistSnapshotThrottled(state, force = false)
                    if (hasInstalledWidgets(appContext)) {
                        RexWidgetProviders.updateProgressOnly(appContext, state, expectedGeneration = gen)
                    }
                    null
                }

                RexWidgetSyncEngine.UpdateAction.FULL_STYLE_SWITCH,
                RexWidgetSyncEngine.UpdateAction.FULL_METADATA_CHANGE -> {
                    // Advance generation FIRST and cancel+join spin job BEFORE swapping layouts
                    // so no stale Vinyl partial update can EVER land on a Material 3 widget.
                    val newGen = RexWidgetSyncEngine.nextGeneration()
                    val oldSpin = spinJob
                    spinJob = null
                    if (oldSpin != null && oldSpin.isActive) {
                        oldSpin.cancelAndJoin()
                    }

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
                            RexWidgetSnapshotStore.saveArtworkCacheFile(appContext, state.trackId, resolvedArtBytes)
                            resolvedArtBytes
                        } else {
                            RexWidgetSnapshotStore.loadArtworkBytes(appContext, state.trackId)
                        }
                    } else {
                        null
                    }
                    persistSnapshotThrottled(state, force = true)

                    activeSpinState = state
                    activeSpinArtBytes = cachedArt

                    if (hasInstalledWidgets(appContext)) {
                        runCatching {
                            RexWidgetProviders.updateAllWidgets(
                                context = appContext,
                                state = state,
                                artworkBytes = cachedArt,
                                previousIsPlaying = plan.previousIsPlayingForAnimation,
                                turntableAngleDeg = turntableAngleDeg
                            )
                        }.onFailure { Log.w(TAG, "Failed full widget update (${plan.action})", it) }
                    }
                    if (shouldSpinVinyl(state)) Triple(newGen, state, cachedArt) else null
                }
            }
        }

        if (spinRestartSpec != null) {
            ensureVinylSpinLoop(
                generation = spinRestartSpec.first,
                state = spinRestartSpec.second,
                artworkBytes = spinRestartSpec.third
            )
        }
    }

    private fun shouldSpinVinyl(state: RexWidgetState?): Boolean =
        state != null &&
            state.hasTrack &&
            state.isPlaying &&
            state.widgetStyle == RexWidgetStyle.VINYL_STUDIO &&
            screenInteractive &&
            (powerManager?.isInteractive ?: true) &&
            hasInstalledWidgets(appContext)

    private fun stopVinylSpinLoopAsync() {
        val job = spinJob
        spinJob = null
        job?.cancel()
    }

    private fun ensureVinylSpinLoop(
        generation: Long,
        state: RexWidgetState?,
        artworkBytes: ByteArray?
    ) {
        if (state == null || !shouldSpinVinyl(state)) return
        if (!RexWidgetSyncEngine.isGenerationCurrent(generation)) return
        spinJob?.cancel()
        spinJob = scope.launch {
            try {
                val isLight = RexWidgetArtworkRenderer.resolveIsLight(appContext, state.themeColorMode)
                val palette = RexWidgetArtworkRenderer.resolvePalette(appContext, state, isLight, artworkBytes)
                val compactBase = RexWidgetArtworkRenderer.renderVinylLabelBase(
                    appContext, RexWidgetKind.COMPACT_BAR, state, artworkBytes, palette
                )
                val heroBase = RexWidgetArtworkRenderer.renderVinylLabelBase(
                    appContext, RexWidgetKind.HERO_PLAYER, state, artworkBytes, palette
                )
                var lastTickMs = SystemClock.elapsedRealtime()
                while (
                    isActive &&
                    RexWidgetSyncEngine.isGenerationCurrent(generation) &&
                    screenInteractive &&
                    (powerManager?.isInteractive ?: true)
                ) {
                    delay(VINYL_SPIN_FRAME_MS)
                    if (!RexWidgetSyncEngine.isGenerationCurrent(generation)) break
                    if (!hasInstalledWidgets(appContext)) break
                    val nowMs = SystemClock.elapsedRealtime()
                    val dtSec = ((nowMs - lastTickMs).coerceIn(0L, 500L)) / 1000f
                    lastTickMs = nowMs
                    turntableAngleDeg = (turntableAngleDeg + dtSec * RexWidgetArtworkRenderer.TURNTABLE_DEG_PER_SEC) % 360f

                    // Fresh immutable bitmap per frame avoids GPU texture/generationId aliasing on HyperOS
                    val compactBmp = RexWidgetArtworkRenderer.renderRotatedVinylLabel(compactBase, turntableAngleDeg)
                    val heroBmp = RexWidgetArtworkRenderer.renderRotatedVinylLabel(heroBase, turntableAngleDeg)

                    updateMutex.withLock {
                        if (
                            RexWidgetSyncEngine.isGenerationCurrent(generation) &&
                            activeSpinState?.widgetStyle == RexWidgetStyle.VINYL_STUDIO &&
                            activeSpinState?.isPlaying == true
                        ) {
                            RexWidgetProviders.updateVinylLabelRotationOnly(
                                context = appContext,
                                compactLabelBitmap = compactBmp,
                                heroLabelBitmap = heroBmp,
                                expectedGeneration = generation
                            )
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (err: Throwable) {
                Log.w(TAG, "Vinyl spin frame loop error (heartbeat will recover)", err)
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
        private const val VINYL_SPIN_FRAME_MS = 160L
        private const val SNAPSHOT_PERSIST_INTERVAL_MS = 5_000L

        private val pulseCounter = AtomicLong(0L)
        private val syncPulseFlow = MutableStateFlow(0L to false)

        @Volatile
        private var instance: RexWidgetUpdateCoordinator? = null

        private val PROVIDER_CLASSES: List<Class<*>> = listOf(
            RexCompactBarWidgetProvider::class.java,
            RexMaterial3WidgetProvider::class.java
        )

        /**
         * Triggers an immediate live sync from `RexPlaybackManager` (safe to call from
         * `AppWidgetProvider.onEnabled` / `onUpdate` / `onAppWidgetOptionsChanged` and
         * `RexWidgetActionReceiver`).
         */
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
                    themeColorMode = prefs.themeColorMode,
                    widgetStyle = prefs.widgetStyle,
                    amoledPureBlack = prefs.amoledPureBlack,
                    hasTrack = hasTrack,
                    artworkUri = surface.artworkUri,
                    updatedAtMs = nowMs
                )
            )
        }
    }
}
