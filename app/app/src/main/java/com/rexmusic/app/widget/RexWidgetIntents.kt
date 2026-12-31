package com.rexmusic.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.rexmusic.app.MainActivity

/**
 * Immutable PendingIntent factories and shared action/extra constants for RexMusic home screen widgets.
 */
object RexWidgetIntents {
    const val ACTION_PLAY_PAUSE = "com.rexmusic.app.widget.ACTION_PLAY_PAUSE"
    const val ACTION_NEXT = "com.rexmusic.app.widget.ACTION_NEXT"
    const val ACTION_PREV = "com.rexmusic.app.widget.ACTION_PREV"
    const val ACTION_TOGGLE_LIKE = "com.rexmusic.app.widget.ACTION_TOGGLE_LIKE"
    const val ACTION_TOGGLE_SHUFFLE = "com.rexmusic.app.widget.ACTION_TOGGLE_SHUFFLE"
    const val ACTION_CYCLE_REPEAT = "com.rexmusic.app.widget.ACTION_CYCLE_REPEAT"
    const val ACTION_CYCLE_MODE = "com.rexmusic.app.widget.ACTION_CYCLE_MODE"
    const val EXTRA_WIDGET_DESTINATION = "com.rexmusic.app.extra.WIDGET_DESTINATION"

    val ALL_ACTIONS: Set<String> = setOf(
        ACTION_PLAY_PAUSE,
        ACTION_NEXT,
        ACTION_PREV,
        ACTION_TOGGLE_LIKE,
        ACTION_TOGGLE_SHUFFLE,
        ACTION_CYCLE_REPEAT,
        ACTION_CYCLE_MODE
    )

    private const val OPEN_ACTION_PREFIX = "com.rexmusic.app.widget.OPEN_"
    private const val PENDING_INTENT_FLAGS =
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    fun buildActionBroadcastIntent(context: Context, action: String): Intent =
        Intent(context.applicationContext, RexWidgetActionReceiver::class.java).apply {
            this.action = action
            `package` = context.packageName
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }

    fun actionIntent(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context.applicationContext,
            requestCode,
            buildActionBroadcastIntent(context, action),
            PENDING_INTENT_FLAGS
        )

    fun buildOpenDestinationIntent(context: Context, destination: RexWidgetDestination): Intent =
        Intent(context.applicationContext, MainActivity::class.java).apply {
            action = "$OPEN_ACTION_PREFIX${destination.name}"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_WIDGET_DESTINATION, destination.name)
        }

    fun openDestinationIntent(
        context: Context,
        destination: RexWidgetDestination,
        requestCode: Int
    ): PendingIntent =
        PendingIntent.getActivity(
            context.applicationContext,
            requestCode,
            buildOpenDestinationIntent(context, destination),
            PENDING_INTENT_FLAGS
        )
}
