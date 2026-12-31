package com.rexmusic.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.util.Log

/**
 * Shared dispatch entry point and the 2 concrete [AppWidgetProvider] subclasses for RexMusic v1.0.56:
 * - [RexCompactBarWidgetProvider] (`COMPACT_BAR`, 2×1 default, resizable 2×1 → 6×2+)
 * - [RexMaterial3WidgetProvider] (`HERO_PLAYER`, 4×2 default, resizable 2×2 → 6×4+)
 *
 * Both adapt dynamically to widget width × height, active mode (Local / YT Music / Spotify),
 * Settings → Appearance (Auto / Light / Dark), and Settings → Widget Style (Material 3 / Vinyl).
 */
object RexWidgetProviders {

    private val providerEntries: List<Pair<RexWidgetKind, Class<out AppWidgetProvider>>> = listOf(
        RexWidgetKind.COMPACT_BAR to RexCompactBarWidgetProvider::class.java,
        RexWidgetKind.HERO_PLAYER to RexMaterial3WidgetProvider::class.java
    )

    fun providerClassFor(kind: RexWidgetKind): Class<out AppWidgetProvider> =
        providerEntries.first { it.first == kind }.second

    fun hasAnyPlacedWidgets(context: Context): Boolean {
        val manager = AppWidgetManager.getInstance(context) ?: return false
        return providerEntries.any { (_, cls) ->
            manager.getAppWidgetIds(ComponentName(context, cls)).isNotEmpty()
        }
    }

    fun updateAllWidgets(
        context: Context,
        state: RexWidgetState,
        artworkBytes: ByteArray? = null,
        previousIsPlaying: Boolean? = null
    ) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val resolvedArt = artworkBytes ?: if (state.hasTrack) {
            RexWidgetSnapshotStore.loadArtworkBytes(context, state.trackId)
        } else {
            null
        }
        for ((kind, cls) in providerEntries) {
            val ids = manager.getAppWidgetIds(ComponentName(context, cls))
            if (ids.isNotEmpty()) {
                updateWidgetsForKind(context, manager, kind, ids, state, resolvedArt, previousIsPlaying)
            }
        }
    }

    fun updateProgressOnly(context: Context, state: RexWidgetState) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, RexMaterial3WidgetProvider::class.java))
        if (ids.isEmpty()) return
        val partial = RexWidgetRemoteViewsBuilder.buildPartialProgressRemoteViews(
            context = context,
            kind = RexWidgetKind.HERO_PLAYER,
            state = state
        ) ?: return
        for (appWidgetId in ids) {
            runCatching {
                manager.partiallyUpdateAppWidget(appWidgetId, partial)
            }.onFailure {
                Log.w("RexWidgetProviders", "Failed partial progress update for widget $appWidgetId", it)
            }
        }
    }

    internal fun updateWidgetsForKind(
        context: Context,
        manager: AppWidgetManager,
        kind: RexWidgetKind,
        appWidgetIds: IntArray,
        state: RexWidgetState,
        artworkBytes: ByteArray?,
        previousIsPlaying: Boolean? = null
    ) {
        for (appWidgetId in appWidgetIds) {
            runCatching {
                val options = manager.getAppWidgetOptions(appWidgetId)
                val rv = RexWidgetRemoteViewsBuilder.buildResponsiveRemoteViews(
                    context = context,
                    kind = kind,
                    state = state,
                    artworkBytes = artworkBytes,
                    options = options,
                    previousIsPlaying = previousIsPlaying
                )
                manager.updateAppWidget(appWidgetId, rv)
            }.onFailure {
                Log.w("RexWidgetProviders", "Failed update for $kind widget $appWidgetId", it)
            }
        }
    }
}

abstract class BaseRexWidgetProvider(
    private val kind: RexWidgetKind
) : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val state = RexWidgetSnapshotStore.load(context)
        val artworkBytes = if (state.hasTrack) {
            RexWidgetSnapshotStore.loadArtworkBytes(context, state.trackId)
        } else {
            null
        }
        RexWidgetProviders.updateWidgetsForKind(
            context = context,
            manager = appWidgetManager,
            kind = kind,
            appWidgetIds = appWidgetIds,
            state = state,
            artworkBytes = artworkBytes,
            previousIsPlaying = null
        )
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        val state = RexWidgetSnapshotStore.load(context)
        val artworkBytes = if (state.hasTrack) {
            RexWidgetSnapshotStore.loadArtworkBytes(context, state.trackId)
        } else {
            null
        }
        val rv = RexWidgetRemoteViewsBuilder.buildResponsiveRemoteViews(
            context = context,
            kind = kind,
            state = state,
            artworkBytes = artworkBytes,
            options = newOptions,
            previousIsPlaying = null
        )
        appWidgetManager.updateAppWidget(appWidgetId, rv)
    }
}

class RexCompactBarWidgetProvider : BaseRexWidgetProvider(RexWidgetKind.COMPACT_BAR)
class RexMaterial3WidgetProvider : BaseRexWidgetProvider(RexWidgetKind.HERO_PLAYER)
