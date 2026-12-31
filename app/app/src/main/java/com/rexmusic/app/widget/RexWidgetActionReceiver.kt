package com.rexmusic.app.widget

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.rexmusic.app.service.MusicPlaybackService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Handles widget transport/toggle actions safely via Media3 [MediaController] binding to
 * [MusicPlaybackService] inside `goAsync()`, avoiding ForegroundServiceDidNotStartInTimeException
 * on Android 12+ cold starts while still supporting session restore before play/pause/skip.
 *
 * All [MediaController] creation, command dispatch, fallback transport calls, and release run
 * strictly on [Dispatchers.Main.immediate] to satisfy Media3's `verifyApplicationThread()` check.
 */
open class RexWidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val sessionAction = mapWidgetActionToSessionCommand(action) ?: return
        val appContext = context.applicationContext

        // Instant optimistic feedback (<50ms) BEFORE MediaController connects so controls never lag!
        if (commandRunnerOverride == null) {
            runCatching {
                val snap = RexWidgetSnapshotStore.load(appContext)
                if (snap.hasTrack) {
                    when (action) {
                        RexWidgetIntents.ACTION_PLAY_PAUSE -> {
                            val nextPlaying = !snap.isPlaying
                            RexWidgetSnapshotStore.save(appContext, snap.copy(isPlaying = nextPlaying))
                            RexWidgetProviders.updatePlayPauseOptimistic(appContext, snap, nextPlaying)
                        }
                        RexWidgetIntents.ACTION_TOGGLE_LIKE -> {
                            val nextLiked = !snap.isLiked
                            RexWidgetSnapshotStore.save(appContext, snap.copy(isLiked = nextLiked))
                            RexWidgetProviders.updateLikeOptimistic(appContext, snap, nextLiked)
                        }
                    }
                }
            }.onFailure { Log.w(TAG, "Optimistic widget update failed for '$action'", it) }
        }

        val finishOnce = acquireAsyncResult()

        try {
            receiverScope.launch {
                try {
                    val override = commandRunnerOverride
                    val completed = withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
                        if (override != null) {
                            override(appContext, action, sessionAction)
                        } else {
                            executeSessionCommandOnMain(appContext, action, sessionAction)
                        }
                        true
                    }
                    if (completed == null) {
                        Log.w(TAG, "Widget action '$action' timed out after ${COMMAND_TIMEOUT_MS}ms")
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (err: Throwable) {
                    Log.w(TAG, "Widget action '$action' failed", err)
                } finally {
                    RexWidgetUpdateCoordinator.requestImmediateSync(forceFull = false)
                    finishOnce?.invoke()
                }
            }
        } catch (err: Throwable) {
            Log.w(TAG, "Failed to dispatch widget action '$action'", err)
            finishOnce?.invoke()
        }
    }

    internal open fun acquireAsyncResult(): (() -> Unit)? {
        val pendingResult = goAsync() ?: return null
        val finished = AtomicBoolean(false)
        return {
            if (finished.compareAndSet(false, true)) {
                runCatching { pendingResult.finish() }
                    .onFailure { Log.w(TAG, "pendingResult.finish() failed", it) }
            }
        }
    }

    private suspend fun executeSessionCommandOnMain(
        appContext: Context,
        action: String,
        sessionAction: String
    ) {
        var controllerFuture: ListenableFuture<MediaController>? = null
        try {
            val token = SessionToken(
                appContext,
                ComponentName(appContext, MusicPlaybackService::class.java)
            )
            controllerFuture = MediaController.Builder(appContext, token)
                .setApplicationLooper(Looper.getMainLooper())
                .buildAsync()
            val controller = controllerFuture.await()
            val result = runCatching {
                controller.sendCustomCommand(
                    SessionCommand(sessionAction, Bundle.EMPTY),
                    Bundle.EMPTY
                ).await()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                Log.w(TAG, "Custom command '$sessionAction' failed for '$action'", err)
            }.getOrNull()

            if (result == null || result.resultCode != SessionResult.RESULT_SUCCESS) {
                val handledByFallback = runTransportFallback(controller, action)
                if (!handledByFallback && result != null) {
                    Log.w(
                        TAG,
                        "Custom command '$sessionAction' returned resultCode=${result.resultCode}"
                    )
                }
            }
        } finally {
            if (controllerFuture != null) {
                runCatching { MediaController.releaseFuture(controllerFuture) }
                    .onFailure { Log.w(TAG, "releaseFuture failed for '$action'", it) }
            }
        }
    }

    private fun runTransportFallback(controller: MediaController, action: String): Boolean {
        if (!controller.isConnected) return false
        return when (action) {
            RexWidgetIntents.ACTION_PLAY_PAUSE -> {
                if (controller.isPlaying) controller.pause() else controller.play()
                true
            }
            RexWidgetIntents.ACTION_NEXT -> {
                controller.seekToNext()
                true
            }
            RexWidgetIntents.ACTION_PREV -> {
                controller.seekToPrevious()
                true
            }
            else -> false
        }
    }

    companion object {
        private const val TAG = "RexWidgetActionReceiver"
        internal const val COMMAND_TIMEOUT_MS = 6_000L
        private val receiverScope: CoroutineScope by lazy {
            CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        }

        @VisibleForTesting
        internal var commandRunnerOverride: (suspend (Context, String, String) -> Unit)? = null

        internal fun mapWidgetActionToSessionCommand(action: String?): String? = when (action) {
            RexWidgetIntents.ACTION_PLAY_PAUSE -> MusicPlaybackService.CMD_WIDGET_PLAY_PAUSE
            RexWidgetIntents.ACTION_NEXT -> MusicPlaybackService.CMD_WIDGET_NEXT
            RexWidgetIntents.ACTION_PREV -> MusicPlaybackService.CMD_WIDGET_PREV
            RexWidgetIntents.ACTION_TOGGLE_LIKE -> MusicPlaybackService.CMD_TOGGLE_LIKE
            RexWidgetIntents.ACTION_TOGGLE_SHUFFLE -> MusicPlaybackService.CMD_TOGGLE_SHUFFLE
            RexWidgetIntents.ACTION_CYCLE_REPEAT -> MusicPlaybackService.CMD_CYCLE_REPEAT
            RexWidgetIntents.ACTION_CYCLE_MODE -> MusicPlaybackService.CMD_CYCLE_PLAYBACK_MODE
            else -> null
        }
    }
}
