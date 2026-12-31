package com.rexmusic.app.widget

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.rexmusic.app.service.MusicPlaybackService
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
 */
class RexWidgetActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val sessionAction = mapWidgetActionToSessionCommand(action) ?: return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        val finished = AtomicBoolean(false)

        fun finishOnce() {
            if (finished.compareAndSet(false, true)) {
                runCatching { pendingResult.finish() }
            }
        }

        receiverScope.launch {
            val controllerFuture = runCatching {
                val token = SessionToken(
                    appContext,
                    ComponentName(appContext, MusicPlaybackService::class.java)
                )
                MediaController.Builder(appContext, token).buildAsync()
            }.getOrNull()

            try {
                if (controllerFuture != null) {
                    withTimeoutOrNull(COMMAND_TIMEOUT_MS) {
                        val controller = controllerFuture.await()
                        controller.sendCustomCommand(
                            SessionCommand(sessionAction, Bundle.EMPTY),
                            Bundle.EMPTY
                        ).await()
                    }
                }
            } catch (_: Throwable) {
                // Swallow cleanly so launcher broadcast timeouts never crash the process.
            } finally {
                if (controllerFuture != null) {
                    runCatching { MediaController.releaseFuture(controllerFuture) }
                }
                finishOnce()
            }
        }
    }

    companion object {
        private const val COMMAND_TIMEOUT_MS = 6_000L
        private val receiverScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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
