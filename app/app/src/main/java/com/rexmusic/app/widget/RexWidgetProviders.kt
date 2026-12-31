package com.rexmusic.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle

/**
 * Shared dispatch entry point and 5 concrete [AppWidgetProvider] subclasses for RexMusic v1.0.53.
 *
 * All providers load the secret-free [RexWidgetSnapshotStore] snapshot on cold launcher updates
 * and rebuild responsively on [AppWidgetProvider.onAppWidgetOptionsChanged] (API 26–30 & resize).
 */
object RexWidgetProviders {

    private val providerEntries: List<Pair<RexWidgetKind, Class<out AppWidgetProvider>>> = listOf(
        RexWidgetKind.COMPACT_BAR to RexCompactBarWidgetProvider::class.java,
        RexWidgetKind.VINYL_TURNTABLE to RexVinylTurntableWidgetProvider::class.java,
        RexWidgetKind.LIQUID_GLASS to RexLiquidGlassWidgetProvider::class.java,
        RexWidgetKind.MATERIAL_3 to RexMaterial3WidgetProvider::class.java,
        RexWidgetKind.QUICK_HUB to RexQuickHubWidgetProvider::class.java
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
        artworkBytes: ByteArray? = null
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
                updateWidgetsForKind(context, manager, kind, ids, state, resolvedArt)
            }
        }
    }

    internal fun updateWidgetsForKind(
        context: Context,
        manager: AppWidgetManager,
        kind: RexWidgetKind,
        appWidgetIds: IntArray,
        state: RexWidgetState,
        artworkBytes: ByteArray?
    ) {
        for (appWidgetId in appWidgetIds) {
            val options = manager.getAppWidgetOptions(appWidgetId)
            val rv = RexWidgetRemoteViewsBuilder.buildResponsiveRemoteViews(
                context = context,
                kind = kind,
                state = state,
                artworkBytes = artworkBytes,
                options = options
            )
            manager.updateAppWidget(appWidgetId, rv)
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
        RexWidgetProviders.updateWidgetsForKind(context, appWidgetManager, kind, appWidgetIds, state, artworkBytes)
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
            options = newOptions
        )
        appWidgetManager.updateAppWidget(appWidgetId, rv)
    }
}

class RexCompactBarWidgetProvider : BaseRexWidgetProvider(RexWidgetKind.COMPACT_BAR)
class RexVinylTurntableWidgetProvider : BaseRexWidgetProvider(RexWidgetKind.VINYL_TURNTABLE)
class RexLiquidGlassWidgetProvider : BaseRexWidgetProvider(RexWidgetKind.LIQUID_GLASS)
class RexMaterial3WidgetProvider : BaseRexWidgetProvider(RexWidgetKind.MATERIAL_3)
class RexQuickHubWidgetProvider : BaseRexWidgetProvider(RexWidgetKind.QUICK_HUB)
