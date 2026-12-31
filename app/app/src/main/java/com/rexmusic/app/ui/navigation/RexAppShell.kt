package com.rexmusic.app.ui.navigation

import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.zIndex
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.isRenderEffectSupported
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.PendingYouTubeAuthState
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.components.DockTabAction
import com.rexmusic.app.ui.components.FloatingMiniPlayer
import com.rexmusic.app.ui.components.LocalRexBottomChromeInset
import com.rexmusic.app.ui.components.OnlineDetailModalDialog
import com.rexmusic.app.ui.components.RexAmbientBackground
import com.rexmusic.app.ui.components.RexDockTabItem
import com.rexmusic.app.ui.components.RexLiquidBottomDock
import com.rexmusic.app.ui.components.rememberDynamicArtworkAccent
import com.rexmusic.app.ui.components.resolveDockTabAction
import com.rexmusic.app.ui.screens.DeviceProfilesScreen
import com.rexmusic.app.ui.screens.DownloadsScreen
import com.rexmusic.app.ui.screens.EqualizerScreen
import com.rexmusic.app.ui.screens.FolderPickerScreen
import com.rexmusic.app.ui.screens.HomeScreen
import com.rexmusic.app.ui.screens.LibraryScreen
import com.rexmusic.app.ui.screens.LyricsScreen
import com.rexmusic.app.ui.screens.OnlineArtistScreen
import com.rexmusic.app.ui.screens.PlayerScreen
import com.rexmusic.app.ui.screens.PlaylistsScreen
import com.rexmusic.app.ui.screens.SearchScreen
import com.rexmusic.app.ui.screens.SettingsScreen
import com.rexmusic.app.ui.screens.SpotifyImportScreen
import com.rexmusic.app.ui.theme.RexMusicTheme
import com.rexmusic.app.ui.viewmodel.AudioLabViewModel
import com.rexmusic.app.ui.viewmodel.LibraryViewModel
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel
import com.rexmusic.app.ui.viewmodel.SettingsViewModel
import com.rexmusic.app.ui.viewmodel.SpotifyAndDownloadsViewModel
import com.rexmusic.app.widget.RexWidgetDestination
import dev.chrisbanes.haze.hazeSource

object RexRoutes {
    const val HOME = "home"
    const val LIBRARY = "library"
    const val FOLDERS = "folders"
    const val PLAYER = "player"
    const val LYRICS = "lyrics"
    const val SEARCH = "search"
    const val SPOTIFY = "spotify"
    const val DOWNLOADS = "downloads"
    const val AUDIOLAB = "audiolab"
    const val DEVICES = "devices"
    const val PLAYLISTS = "playlists"
    const val SETTINGS = "settings"
    const val ONLINE_ARTIST = "online_artist"
}

private fun rexRouteAxisIndex(route: String?): Int = when (route) {
    RexRoutes.HOME -> 0
    RexRoutes.LIBRARY, RexRoutes.FOLDERS, RexRoutes.PLAYLISTS, RexRoutes.SEARCH, RexRoutes.ONLINE_ARTIST -> 1
    RexRoutes.SPOTIFY, RexRoutes.DOWNLOADS -> 2
    RexRoutes.AUDIOLAB, RexRoutes.DEVICES -> 3
    RexRoutes.SETTINGS -> 4
    RexRoutes.PLAYER -> 5
    RexRoutes.LYRICS -> 6
    else -> 0
}

private val TOP_LEVEL_TABS = listOf(
    RexDockTabItem(RexRoutes.HOME, "Home", Icons.Rounded.Home),
    RexDockTabItem(RexRoutes.LIBRARY, "Library", Icons.Rounded.LibraryMusic),
    RexDockTabItem(RexRoutes.DOWNLOADS, "Downloads", Icons.Rounded.CloudDownload),
    RexDockTabItem(RexRoutes.AUDIOLAB, "Audio Lab", Icons.Rounded.Equalizer),
    RexDockTabItem(RexRoutes.SETTINGS, "Settings", Icons.Rounded.Settings)
)

@Composable
private fun rememberActivitySpotifyViewModel(): SpotifyAndDownloadsViewModel {
    val context = LocalContext.current
    val owner = remember(context) {
        var ctx: Context = context
        while (ctx is ContextWrapper) {
            if (ctx is ComponentActivity) break
            ctx = ctx.baseContext
        }
        ctx as? ViewModelStoreOwner
    }
    return if (owner != null) hiltViewModel(owner) else hiltViewModel()
}

private object StartupSplashTracker {
    const val DURATION_MS = 5000L
    @Volatile var startedAtMs: Long = 0L
    @Volatile var completedOnce: Boolean = false
}

@Composable
fun RexAppShell(
    openNowPlayingNonce: Long = 0L,
    widgetDestination: RexWidgetDestination? = null,
    widgetDestinationNonce: Long = 0L,
    onWidgetDestinationConsumed: () -> Unit = {},
    playbackViewModel: PlaybackViewModel = hiltViewModel(),
    libraryViewModel: LibraryViewModel = hiltViewModel(),
    onlineMusicViewModel: OnlineMusicViewModel = hiltViewModel(),
    audioLabViewModel: AudioLabViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val prefs by settingsViewModel.preferences.collectAsStateWithLifecycle()
    val updateState by settingsViewModel.updateState.collectAsStateWithLifecycle()
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val isCrossfading by playbackViewModel.isCrossfading.collectAsStateWithLifecycle()
    val warmedTracks by libraryViewModel.sortedTracks.collectAsStateWithLifecycle()
    val warmedPlaylists by libraryViewModel.playlists.collectAsStateWithLifecycle()
    val warmedAlbums by libraryViewModel.albums.collectAsStateWithLifecycle()

    val dynamicAccent = rememberDynamicArtworkAccent(playbackState.currentTrack?.artworkUri)
    val navController = rememberNavController()
    val navBackStack by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStack?.destination?.route ?: RexRoutes.HOME

    val snackbarHostState = remember { SnackbarHostState() }
    var homeScrollToTopNonce by rememberSaveable { mutableIntStateOf(0) }
    var liveGlassReady by remember { mutableStateOf(false) }
    var showStartupSplash by remember { mutableStateOf(!StartupSplashTracker.completedOnce) }
    val splashProgress = remember { Animatable(0f) }
    var restoredPendingAuthTs by rememberSaveable { mutableStateOf(0L) }
    val latestPendingAuth by rememberUpdatedState(prefs.pendingYouTubeAuth)

    LaunchedEffect(prefs.pendingYouTubeAuth.active, prefs.pendingYouTubeAuth.sourceScreen, prefs.pendingYouTubeAuth.updatedAtMs) {
        val pending = prefs.pendingYouTubeAuth
        if (pending.active) {
            StartupSplashTracker.completedOnce = true
            showStartupSplash = false
            if (restoredPendingAuthTs != pending.updatedAtMs) {
                restoredPendingAuthTs = pending.updatedAtMs
                val target = if (pending.sourceScreen == PendingYouTubeAuthState.SOURCE_SETTINGS) {
                    RexRoutes.SETTINGS
                } else {
                    RexRoutes.DOWNLOADS
                }
                if (currentRoute != target) {
                    navController.navigate(target) {
                        popUpTo(RexRoutes.HOME) { saveState = true }
                        launchSingleTop = true
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        delay(650)
        liveGlassReady = true
    }

    LaunchedEffect(openNowPlayingNonce) {
        if (openNowPlayingNonce > 0L) {
            StartupSplashTracker.completedOnce = true
            showStartupSplash = false
            if (currentRoute != RexRoutes.PLAYER) {
                navController.navigate(RexRoutes.PLAYER) {
                    launchSingleTop = true
                }
            }
        }
    }

    LaunchedEffect(widgetDestinationNonce) {
        val destination = widgetDestination
        if (widgetDestinationNonce > 0L && destination != null) {
            StartupSplashTracker.completedOnce = true
            showStartupSplash = false
            when (destination) {
                RexWidgetDestination.PLAYER -> {
                    if (currentRoute != RexRoutes.PLAYER) {
                        navController.navigate(RexRoutes.PLAYER) {
                            launchSingleTop = true
                        }
                    }
                }
                RexWidgetDestination.HOME -> {
                    val popped = navController.popBackStack(RexRoutes.HOME, inclusive = false)
                    if (!popped) {
                        navController.navigate(RexRoutes.HOME) {
                            popUpTo(navController.graph.id) { inclusive = false }
                            launchSingleTop = true
                        }
                    }
                }
                RexWidgetDestination.LIBRARY -> {
                    val popped = navController.popBackStack(RexRoutes.LIBRARY, inclusive = false)
                    if (!popped) {
                        navController.navigate(RexRoutes.LIBRARY) {
                            popUpTo(RexRoutes.HOME) { saveState = false }
                            launchSingleTop = true
                        }
                    }
                }
                RexWidgetDestination.SEARCH -> {
                    if (currentRoute != RexRoutes.SEARCH) {
                        navController.navigate(RexRoutes.SEARCH) {
                            launchSingleTop = true
                        }
                    }
                }
                RexWidgetDestination.DOWNLOADS -> {
                    val popped = navController.popBackStack(RexRoutes.DOWNLOADS, inclusive = false)
                    if (!popped) {
                        navController.navigate(RexRoutes.DOWNLOADS) {
                            popUpTo(RexRoutes.HOME) { saveState = false }
                            launchSingleTop = true
                        }
                    }
                }
                RexWidgetDestination.LIKED_SONGS -> {
                    libraryViewModel.openLikedSongs()
                    val popped = navController.popBackStack(RexRoutes.LIBRARY, inclusive = false)
                    if (!popped) {
                        navController.navigate(RexRoutes.LIBRARY) {
                            popUpTo(RexRoutes.HOME) { saveState = false }
                            launchSingleTop = true
                        }
                    }
                }
                RexWidgetDestination.LYRICS -> {
                    if (currentRoute != RexRoutes.LYRICS) {
                        navController.navigate(RexRoutes.LYRICS) {
                            launchSingleTop = true
                        }
                    }
                }
            }
            onWidgetDestinationConsumed()
        }
    }

    LaunchedEffect(Unit) {
        settingsViewModel.checkUpdatesOnAppLaunch()
        settingsViewModel.checkSpotifySessionOnForeground()
    }

    DisposableEffect(lifecycleOwner) {
        var wasBackgrounded = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> wasBackgrounded = true
                Lifecycle.Event.ON_START -> {
                    if (wasBackgrounded) {
                        wasBackgrounded = false
                        settingsViewModel.checkSpotifySessionOnForeground()
                        if (!latestPendingAuth.active) {
                            settingsViewModel.checkUpdatesOnForegroundRelaunch()
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(showStartupSplash) {
        if (showStartupSplash) {
            val now = System.currentTimeMillis()
            if (StartupSplashTracker.startedAtMs == 0L) {
                StartupSplashTracker.startedAtMs = now
            }
            val elapsed = (now - StartupSplashTracker.startedAtMs).coerceAtLeast(0L)
            val remaining = (StartupSplashTracker.DURATION_MS - elapsed).coerceAtLeast(0L)
            val startFrac = (elapsed.toFloat() / StartupSplashTracker.DURATION_MS.toFloat()).coerceIn(0f, 1f)
            splashProgress.snapTo(startFrac)
            if (remaining > 0L) {
                splashProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = remaining.toInt(), easing = LinearEasing)
                )
            }
            StartupSplashTracker.completedOnce = true
            showStartupSplash = false
        }
    }

    LaunchedEffect(showStartupSplash, warmedTracks.size, warmedPlaylists.size) {
        if (showStartupSplash && (warmedTracks.isNotEmpty() || warmedPlaylists.isNotEmpty())) {
            val loader = runCatching { SingletonImageLoader.get(context) }.getOrNull() ?: return@LaunchedEffect
            val uris = (warmedTracks.take(18).mapNotNull { it.artworkUri } +
                warmedAlbums.take(10).mapNotNull { it.artworkUri } +
                warmedPlaylists.take(8).mapNotNull { it.artworkUri }).distinct()
            uris.forEach { uri ->
                loader.enqueue(
                    ImageRequest.Builder(context)
                        .data(uri)
                        .size(256)
                        .build()
                )
            }
        }
    }

    LaunchedEffect(Unit) {
        audioLabViewModel.profileSwitchBanner.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    LaunchedEffect(playbackState.errorMessage) {
        val err = playbackState.errorMessage
        if (!err.isNullOrBlank()) {
            snackbarHostState.showSnackbar(err)
            playbackViewModel.clearError()
        }
    }

    val onlineDetailModal by onlineMusicViewModel.detailModal.collectAsStateWithLifecycle()
    val isLoadingOnlineDetail by onlineMusicViewModel.isLoadingDetail.collectAsStateWithLifecycle()
    val onlineStatusMessage by onlineMusicViewModel.statusMessage.collectAsStateWithLifecycle()
    val artistNavNonce by onlineMusicViewModel.artistNavigationNonce.collectAsStateWithLifecycle()

    LaunchedEffect(artistNavNonce) {
        if (artistNavNonce > 0L) {
            val poppedToExisting = navController.popBackStack(RexRoutes.ONLINE_ARTIST, inclusive = false)
            if (!poppedToExisting && currentRoute != RexRoutes.ONLINE_ARTIST) {
                navController.navigate(RexRoutes.ONLINE_ARTIST) {
                    launchSingleTop = true
                }
            }
        }
    }

    LaunchedEffect(onlineStatusMessage) {
        val msg = onlineStatusMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            onlineMusicViewModel.clearStatusMessage()
        }
    }

    RexMusicTheme(
        quality = prefs.liquidGlassQuality,
        reducedMotion = prefs.reducedMotion,
        amoledPureBlack = prefs.amoledPureBlack,
        accentColor = dynamicAccent,
        liveShadersEnabled = liveGlassReady,
        themeStyle = prefs.appThemeStyle,
        themeColorMode = prefs.themeColorMode
    ) { ambientBackdrop, overlayBackdrop, overlayHaze ->
        val glassEnv = LocalRexGlassEnv.current
        LaunchedEffect(glassEnv.isSolidNativeSurface, glassEnv.isLightTheme) {
            val activity = context as? ComponentActivity ?: return@LaunchedEffect
            val barStyle = if (glassEnv.isSolidNativeSurface && glassEnv.isLightTheme) {
                SystemBarStyle.light(
                    android.graphics.Color.TRANSPARENT,
                    android.graphics.Color.TRANSPARENT
                )
            } else {
                SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            }
            activity.enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        }
        Box(modifier = Modifier.fillMaxSize()) {
            val isLiquidGlass = prefs.appThemeStyle == RexAppThemeStyle.LIQUID_GLASS
            val isLiquidFullRefraction = isLiquidGlass && prefs.liquidGlassQuality == LiquidGlassQuality.FULL_REFRACTION
            val supportsRenderEffect = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && isRenderEffectSupported()
            val ambientCaptureModifier = if (!isLiquidGlass || !liveGlassReady) {
                Modifier
            } else {
                when (prefs.liquidGlassQuality) {
                    LiquidGlassQuality.FULL_REFRACTION -> Modifier.layerBackdrop(ambientBackdrop)
                    else -> Modifier
                }
            }
            // Attach capture modifier only after frame 1 has drawn to avoid cold-start RenderThread stalls
            val captureModifier = if (!isLiquidGlass || !liveGlassReady) {
                Modifier
            } else {
                when (prefs.liquidGlassQuality) {
                    LiquidGlassQuality.FULL_REFRACTION -> Modifier.layerBackdrop(overlayBackdrop)
                    LiquidGlassQuality.FROSTED,
                    LiquidGlassQuality.PERFORMANCE -> if (supportsRenderEffect) Modifier.hazeSource(overlayHaze) else Modifier
                }
            }
            val density = LocalDensity.current
            var persistentBottomChromePx by remember { mutableIntStateOf(0) }
            val dynamicBottomChromeInset = if (persistentBottomChromePx > 0) {
                with(density) { persistentBottomChromePx.toDp() } + 16.dp
            } else if (playbackState.currentTrack != null) {
                188.dp
            } else {
                108.dp
            }

            // Captured overlay backdrop layer (strictly outside overlay siblings to avoid RenderNode cycles)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(captureModifier)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(ambientCaptureModifier)
                ) {
                    RexAmbientBackground(
                        accentColor = dynamicAccent,
                        amoledPureBlack = prefs.amoledPureBlack
                    )
                    if (isLiquidFullRefraction) {
                        RexAmbientRefractionField(
                            accentColor = dynamicAccent,
                            amoledPureBlack = prefs.amoledPureBlack,
                            intensityScale = 1.0f
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .displayCutoutPadding()
                ) {
                    val opaqueScreenModifier = Modifier
                        .fillMaxSize()
                        .background(
                            if (glassEnv.isSolidNativeSurface) MaterialTheme.colorScheme.background
                            else if (prefs.amoledPureBlack) Color(0xFF000000)
                            else Color(0xFF060B16)
                        )
                    CompositionLocalProvider(LocalRexBottomChromeInset provides dynamicBottomChromeInset) {
                    NavHost(
                        navController = navController,
                        startDestination = RexRoutes.HOME,
                        enterTransition = {
                            if (prefs.reducedMotion) fadeIn(tween(0))
                            else {
                                val target = targetState.destination.route
                                when (target) {
                                    RexRoutes.LYRICS -> {
                                        fadeIn(tween(280, easing = FastOutSlowInEasing)) +
                                            slideInVertically(tween(300, easing = FastOutSlowInEasing)) { h -> h / 6 } +
                                            scaleIn(
                                                initialScale = 0.78f,
                                                transformOrigin = TransformOrigin(0.5f, 0.70f),
                                                animationSpec = tween(300, easing = FastOutSlowInEasing)
                                            )
                                    }
                                    RexRoutes.PLAYER -> {
                                        slideInVertically(tween(220, easing = FastOutSlowInEasing)) { h -> h / 8 } +
                                            fadeIn(tween(200, easing = FastOutSlowInEasing))
                                    }
                                    else -> {
                                        val fromIdx = rexRouteAxisIndex(initialState.destination.route)
                                        val toIdx = rexRouteAxisIndex(target)
                                        val dir = if (toIdx < fromIdx) -1 else 1
                                        slideInHorizontally(tween(210, easing = FastOutSlowInEasing)) { w ->
                                            dir * (w / 7)
                                        } + fadeIn(tween(210, easing = FastOutSlowInEasing))
                                    }
                                }
                            }
                        },
                        exitTransition = {
                            if (prefs.reducedMotion) fadeOut(tween(0))
                            else {
                                val fromRoute = initialState.destination.route
                                val target = targetState.destination.route
                                when {
                                    target == RexRoutes.LYRICS -> {
                                        fadeOut(tween(220, easing = FastOutSlowInEasing)) +
                                            scaleOut(
                                                targetScale = 0.96f,
                                                transformOrigin = TransformOrigin(0.5f, 0.65f),
                                                animationSpec = tween(220, easing = FastOutSlowInEasing)
                                            )
                                    }
                                    target == RexRoutes.PLAYER -> fadeOut(tween(180))
                                    fromRoute == RexRoutes.PLAYER -> fadeOut(tween(180))
                                    else -> {
                                        val fromIdx = rexRouteAxisIndex(fromRoute)
                                        val toIdx = rexRouteAxisIndex(target)
                                        val dir = if (toIdx < fromIdx) -1 else 1
                                        slideOutHorizontally(tween(190, easing = FastOutSlowInEasing)) { w ->
                                            -dir * (w / 7)
                                        } + fadeOut(tween(190, easing = FastOutSlowInEasing))
                                    }
                                }
                            }
                        },
                        popEnterTransition = {
                            if (prefs.reducedMotion) fadeIn(tween(0))
                            else {
                                val fromRoute = initialState.destination.route
                                val target = targetState.destination.route
                                when {
                                    fromRoute == RexRoutes.LYRICS -> {
                                        fadeIn(tween(240, easing = FastOutSlowInEasing)) +
                                            scaleIn(
                                                initialScale = 0.96f,
                                                transformOrigin = TransformOrigin(0.5f, 0.65f),
                                                animationSpec = tween(240, easing = FastOutSlowInEasing)
                                            )
                                    }
                                    fromRoute == RexRoutes.PLAYER -> fadeIn(tween(200))
                                    target == RexRoutes.LYRICS -> {
                                        fadeIn(tween(280, easing = FastOutSlowInEasing)) +
                                            slideInVertically(tween(300, easing = FastOutSlowInEasing)) { h -> h / 6 } +
                                            scaleIn(
                                                initialScale = 0.78f,
                                                transformOrigin = TransformOrigin(0.5f, 0.70f),
                                                animationSpec = tween(300, easing = FastOutSlowInEasing)
                                            )
                                    }
                                    else -> {
                                        val fromIdx = rexRouteAxisIndex(fromRoute)
                                        val toIdx = rexRouteAxisIndex(target)
                                        val dir = if (toIdx <= fromIdx) -1 else 1
                                        slideInHorizontally(tween(210, easing = FastOutSlowInEasing)) { w ->
                                            dir * (w / 7)
                                        } + fadeIn(tween(210, easing = FastOutSlowInEasing))
                                    }
                                }
                            }
                        },
                        popExitTransition = {
                            if (prefs.reducedMotion) fadeOut(tween(0))
                            else {
                                val fromRoute = initialState.destination.route
                                when (fromRoute) {
                                    RexRoutes.LYRICS -> {
                                        fadeOut(tween(220, easing = FastOutSlowInEasing)) +
                                            slideOutVertically(tween(240, easing = FastOutSlowInEasing)) { h -> h / 6 } +
                                            scaleOut(
                                                targetScale = 0.78f,
                                                transformOrigin = TransformOrigin(0.5f, 0.70f),
                                                animationSpec = tween(240, easing = FastOutSlowInEasing)
                                            )
                                    }
                                    RexRoutes.PLAYER -> {
                                        slideOutVertically(tween(200, easing = FastOutSlowInEasing)) { h -> h / 8 } +
                                            fadeOut(tween(180, easing = FastOutSlowInEasing))
                                    }
                                    else -> {
                                        val fromIdx = rexRouteAxisIndex(fromRoute)
                                        val toIdx = rexRouteAxisIndex(targetState.destination.route)
                                        val dir = if (toIdx <= fromIdx) -1 else 1
                                        slideOutHorizontally(tween(190, easing = FastOutSlowInEasing)) { w ->
                                            -dir * (w / 7)
                                        } + fadeOut(tween(190, easing = FastOutSlowInEasing))
                                    }
                                }
                            }
                        }
                    ) {
                        composable(RexRoutes.HOME) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                HomeScreen(
                                    playbackViewModel = playbackViewModel,
                                    libraryViewModel = libraryViewModel,
                                    onlineMusicViewModel = onlineMusicViewModel,
                                    audioLabViewModel = audioLabViewModel,
                                    scrollToTopTrigger = homeScrollToTopNonce,
                                    onOpenSearch = { navController.navigate(RexRoutes.SEARCH) },
                                    onOpenFolders = { navController.navigate(RexRoutes.FOLDERS) },
                                    onOpenAudioLab = { navController.navigate(RexRoutes.AUDIOLAB) },
                                    onOpenDeviceProfiles = { navController.navigate(RexRoutes.DEVICES) },
                                    onOpenDownloads = { navController.navigate(RexRoutes.DOWNLOADS) },
                                    onOpenPlaylists = { navController.navigate(RexRoutes.PLAYLISTS) },
                                    onOpenSettings = { navController.navigate(RexRoutes.SETTINGS) },
                                    onOpenDeviceFolderPlaylist = {
                                        libraryViewModel.openDeviceFoldersPlaylist()
                                        navController.navigate(RexRoutes.LIBRARY) {
                                            popUpTo(RexRoutes.HOME) { saveState = false }
                                            launchSingleTop = true
                                        }
                                    },
                                    onNavigateLibraryPending = {
                                        navController.navigate(RexRoutes.LIBRARY) {
                                            popUpTo(RexRoutes.HOME) { saveState = false }
                                            launchSingleTop = true
                                        }
                                    },
                                    onSwitchToYouTubeMusic = {
                                        onlineMusicViewModel.switchToYouTubeMusic()
                                    }
                                )
                            }
                        }

                        composable(RexRoutes.LIBRARY) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                LibraryScreen(
                                    playbackViewModel = playbackViewModel,
                                    libraryViewModel = libraryViewModel,
                                    onlineMusicViewModel = onlineMusicViewModel,
                                    onOpenFolders = { navController.navigate(RexRoutes.FOLDERS) },
                                    onOpenSearch = { navController.navigate(RexRoutes.SEARCH) },
                                    onOpenPlaylists = { navController.navigate(RexRoutes.PLAYLISTS) },
                                    onOpenSettings = { navController.navigate(RexRoutes.SETTINGS) }
                                )
                            }
                        }

                        composable(RexRoutes.FOLDERS) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                FolderPickerScreen(
                                    libraryViewModel = libraryViewModel,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }

                        composable(RexRoutes.PLAYER) {
                            PlayerScreen(
                                playbackViewModel = playbackViewModel,
                                audioLabViewModel = audioLabViewModel,
                                onClose = { navController.popBackStack() },
                                onOpenLyrics = { navController.navigate(RexRoutes.LYRICS) },
                                onOpenAudioLab = { navController.navigate(RexRoutes.AUDIOLAB) },
                                onOpenDeviceProfiles = { navController.navigate(RexRoutes.DEVICES) },
                                onOpenArtist = { rawArtist, rawAlbumArtist ->
                                    val fallbackArt = playbackState.currentTrack?.artworkUri
                                    onlineMusicViewModel.openArtistByName(
                                        rawArtist = rawArtist,
                                        rawAlbumArtist = rawAlbumArtist,
                                        fallbackArtworkUrl = fallbackArt
                                    )
                                }
                            )
                        }

                        composable(RexRoutes.LYRICS) {
                            LyricsScreen(
                                playbackViewModel = playbackViewModel,
                                largeFont = prefs.lyricsLargeFont,
                                karaokeModeEnabled = prefs.karaokeModeEnabled,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(RexRoutes.SEARCH) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                SearchScreen(
                                    libraryViewModel = libraryViewModel,
                                    playbackViewModel = playbackViewModel,
                                    onlineMusicViewModel = onlineMusicViewModel,
                                    onBack = { navController.popBackStack() },
                                    onOpenLibraryDestination = {
                                        val poppedExisting = navController.popBackStack(RexRoutes.LIBRARY, inclusive = false)
                                        if (!poppedExisting) {
                                            navController.navigate(RexRoutes.LIBRARY) {
                                                popUpTo(RexRoutes.HOME) { saveState = false }
                                                launchSingleTop = true
                                            }
                                        }
                                    }
                                )
                            }
                        }

                        composable(RexRoutes.SPOTIFY) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                val spotifyVm = rememberActivitySpotifyViewModel()
                                DownloadsScreen(
                                    viewModel = spotifyVm,
                                    onPlayImportedTrack = { trackId -> playbackViewModel.playTrackById(trackId) },
                                    initialMode = 1,
                                    onBack = null
                                )
                            }
                        }

                        composable(RexRoutes.DOWNLOADS) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                val downloadsVm = rememberActivitySpotifyViewModel()
                                DownloadsScreen(
                                    viewModel = downloadsVm,
                                    onPlayImportedTrack = { trackId -> playbackViewModel.playTrackById(trackId) },
                                    initialMode = 0,
                                    onBack = if (navController.previousBackStackEntry != null) {
                                        { navController.popBackStack() }
                                    } else null
                                )
                            }
                        }

                        composable(RexRoutes.AUDIOLAB) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                EqualizerScreen(
                                    audioLabViewModel = audioLabViewModel,
                                    onBack = if (navController.previousBackStackEntry != null) {
                                        { navController.popBackStack() }
                                    } else null,
                                    onOpenDeviceProfiles = { navController.navigate(RexRoutes.DEVICES) }
                                )
                            }
                        }

                        composable(RexRoutes.DEVICES) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                DeviceProfilesScreen(
                                    audioLabViewModel = audioLabViewModel,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }

                        composable(RexRoutes.PLAYLISTS) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                PlaylistsScreen(
                                    libraryViewModel = libraryViewModel,
                                    playbackViewModel = playbackViewModel,
                                    onlineMusicViewModel = onlineMusicViewModel,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }

                        composable(RexRoutes.SETTINGS) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                SettingsScreen(
                                    viewModel = settingsViewModel,
                                    onOpenFolders = { navController.navigate(RexRoutes.FOLDERS) },
                                    onOpenSpotify = { navController.navigate(RexRoutes.SPOTIFY) },
                                    onOpenDownloads = { navController.navigate(RexRoutes.DOWNLOADS) },
                                    onOpenDeviceProfiles = { navController.navigate(RexRoutes.DEVICES) }
                                )
                            }
                        }

                        composable(RexRoutes.ONLINE_ARTIST) {
                            Box(opaqueScreenModifier) {
                                RexShellAmbientLayer(dynamicAccent, prefs.amoledPureBlack)
                                OnlineArtistScreen(
                                    onlineMusicViewModel = onlineMusicViewModel,
                                    playbackViewModel = playbackViewModel,
                                    onOpenLocalAlbum = { alb ->
                                        libraryViewModel.openAlbum(alb)
                                        val poppedExisting = navController.popBackStack(RexRoutes.LIBRARY, inclusive = false)
                                        if (!poppedExisting) {
                                            navController.navigate(RexRoutes.LIBRARY) {
                                                popUpTo(RexRoutes.HOME) { saveState = false }
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                    }
                }
            }

            // Floating Liquid Glass Mini-Player + Bottom Bar overlay (adaptive horizontal bar in Landscape)
            val hideChrome = currentRoute == RexRoutes.PLAYER || currentRoute == RexRoutes.LYRICS
            BoxWithConstraints(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
            ) {
                val isCompactLandscape = maxWidth > maxHeight && maxWidth >= 560.dp && maxHeight < 580.dp
                val mappedRoute = when (currentRoute) {
                    RexRoutes.SPOTIFY -> RexRoutes.DOWNLOADS
                    RexRoutes.FOLDERS, RexRoutes.PLAYLISTS, RexRoutes.SEARCH, RexRoutes.ONLINE_ARTIST -> RexRoutes.LIBRARY
                    RexRoutes.DEVICES -> RexRoutes.AUDIOLAB
                    else -> currentRoute
                }
                val activeIdx = remember(mappedRoute) {
                    TOP_LEVEL_TABS.indexOfFirst { it.route == mappedRoute }.coerceAtLeast(0)
                }
                val latestCurrentRoute by rememberUpdatedState(currentRoute)
                val onDockTabSelected: (Int) -> Unit = { idx ->
                    val targetRoute = TOP_LEVEL_TABS.getOrNull(idx)?.route
                    if (targetRoute != null) {
                        val activeRoute = navController.currentDestination?.route ?: latestCurrentRoute
                        when (resolveDockTabAction(activeRoute, targetRoute, RexRoutes.HOME)) {
                            DockTabAction.SCROLL_HOME_TO_TOP -> homeScrollToTopNonce++
                            DockTabAction.NAVIGATE_HOME -> {
                                val popped = navController.popBackStack(RexRoutes.HOME, inclusive = false)
                                if (!popped) {
                                    navController.navigate(RexRoutes.HOME) {
                                        popUpTo(navController.graph.id) { inclusive = false }
                                        launchSingleTop = true
                                    }
                                }
                            }
                            DockTabAction.NAVIGATE_TAB -> {
                                val poppedExisting = navController.popBackStack(targetRoute, inclusive = false)
                                if (!poppedExisting) {
                                    navController.navigate(targetRoute) {
                                        popUpTo(RexRoutes.HOME) { saveState = false }
                                        launchSingleTop = true
                                    }
                                }
                            }
                            DockTabAction.NO_OP -> Unit
                        }
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier
                            .widthIn(max = 580.dp)
                            .padding(bottom = 8.dp)
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { size ->
                                if (!hideChrome) {
                                    persistentBottomChromePx = size.height
                                }
                            }
                            .navigationBarsPadding()
                            .displayCutoutPadding()
                            .padding(bottom = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isCompactLandscape) {
                        AnimatedVisibility(
                            visible = !hideChrome,
                            enter = fadeIn() + slideInVertically { it / 2 },
                            exit = fadeOut() + slideOutVertically { it / 2 }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RexLiquidBottomDock(
                                    tabs = TOP_LEVEL_TABS,
                                    selectedIndex = activeIdx,
                                    onTabSelected = onDockTabSelected,
                                    accentColor = dynamicAccent,
                                    modifier = if (playbackState.currentTrack != null) {
                                        Modifier.weight(1.25f)
                                    } else {
                                        Modifier.widthIn(max = 520.dp)
                                    }
                                )
                                playbackState.currentTrack?.let { current ->
                                    FloatingMiniPlayer(
                                        track = current,
                                        isPlaying = playbackState.isPlaying,
                                        positionFlow = playbackViewModel.positionMs,
                                        durationMs = playbackState.durationMs,
                                        isCrossfading = isCrossfading,
                                        onTogglePlayPause = { playbackViewModel.togglePlayPause() },
                                        onSkipPrevious = { playbackViewModel.skipPrevious() },
                                        onSkipNext = { playbackViewModel.skipNext() },
                                        onClick = { navController.navigate(RexRoutes.PLAYER) },
                                        compact = true,
                                        modifier = Modifier.weight(1f),
                                        onToggleFavorite = { playbackViewModel.toggleCurrentFavorite() },
                                        originTag = if (playbackState.currentTrack?.isOnlineStream == true) null else playbackState.playbackOrigin.shortLabel,
                                        isBuffering = playbackState.isBuffering
                                    )
                                }
                            }
                        }
                    } else {
                        AnimatedVisibility(
                            visible = !hideChrome && playbackState.currentTrack != null,
                            enter = fadeIn() + slideInVertically { it / 2 },
                            exit = fadeOut() + slideOutVertically { it / 2 }
                        ) {
                            playbackState.currentTrack?.let { current ->
                                FloatingMiniPlayer(
                                    track = current,
                                    isPlaying = playbackState.isPlaying,
                                    positionFlow = playbackViewModel.positionMs,
                                    durationMs = playbackState.durationMs,
                                    isCrossfading = isCrossfading,
                                    onTogglePlayPause = { playbackViewModel.togglePlayPause() },
                                    onSkipPrevious = { playbackViewModel.skipPrevious() },
                                    onSkipNext = { playbackViewModel.skipNext() },
                                    onClick = { navController.navigate(RexRoutes.PLAYER) },
                                    onToggleFavorite = { playbackViewModel.toggleCurrentFavorite() },
                                    originTag = if (playbackState.currentTrack?.isOnlineStream == true) null else playbackState.playbackOrigin.shortLabel,
                                    isBuffering = playbackState.isBuffering
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = !hideChrome,
                            enter = fadeIn(),
                            exit = fadeOut()
                        ) {
                            RexLiquidBottomDock(
                                tabs = TOP_LEVEL_TABS,
                                selectedIndex = activeIdx,
                                onTabSelected = onDockTabSelected,
                                accentColor = dynamicAccent
                            )
                        }
                    }
                    }
                }
            }

            val likedVideoIds by onlineMusicViewModel.likedVideoIds.collectAsStateWithLifecycle()
            val favAlbumKeys by onlineMusicViewModel.favoriteAlbumKeys.collectAsStateWithLifecycle()
            val favPlaylistKeys by onlineMusicViewModel.favoritePlaylistKeys.collectAsStateWithLifecycle()
            val pinnedAlbumsMap by onlineMusicViewModel.pinnedAlbums.collectAsStateWithLifecycle()
            val pinnedArtistsMap by onlineMusicViewModel.pinnedArtists.collectAsStateWithLifecycle()
            val pinnedYtPlaylistsMap by onlineMusicViewModel.pinnedYtPlaylists.collectAsStateWithLifecycle()
            val modalFavorite = when (val m = onlineDetailModal) {
                is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Album ->
                    onlineMusicViewModel.onlineAlbumKey(m.detail.browseId) in favAlbumKeys
                is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Playlist ->
                    onlineMusicViewModel.onlinePlaylistKey(m.detail.browseId) in favPlaylistKeys
                else -> false
            }
            val modalPinned = when (val m = onlineDetailModal) {
                is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Album ->
                    pinnedAlbumsMap.containsKey(onlineMusicViewModel.onlineAlbumKey(m.detail.browseId))
                is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Playlist ->
                    pinnedYtPlaylistsMap.containsKey(m.detail.browseId.trim().removePrefix("VL"))
                null -> false
            }
            OnlineDetailModalDialog(
                detailState = onlineDetailModal,
                isLoading = isLoadingOnlineDetail,
                currentVideoId = playbackState.currentTrack?.let { cur ->
                    if (cur.isSpotifyStream) cur.resolvedSpotifyTrackId?.let { "sp:$it" } else cur.resolvedYoutubeVideoId
                },
                onDismiss = { onlineMusicViewModel.dismissDetailModal() },
                onPlayTracks = { list, idx ->
                    onlineMusicViewModel.playCatalogTracks(list, idx)
                },
                onPlayNext = { onlineMusicViewModel.enqueueNext(it) },
                onAddToQueue = { onlineMusicViewModel.addToQueue(it) },
                onDownloadTrack = { onlineMusicViewModel.downloadCatalogTrack(it) },
                onDownloadPlaylist = { title, list -> onlineMusicViewModel.downloadCatalogPlaylist(title, list) },
                onOpenCard = { onlineMusicViewModel.openCatalogCard(it) },
                onOpenArtist = {
                    onlineMusicViewModel.openArtistDetail(
                        channelId = it,
                        pushHistory = currentRoute == RexRoutes.ONLINE_ARTIST
                    )
                },
                onOpenAlbum = { onlineMusicViewModel.openAlbumDetail(it) },
                isCollectionFavorite = modalFavorite,
                isCollectionPinned = modalPinned,
                onToggleCollectionFavorite = when (val m = onlineDetailModal) {
                    is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Album -> {
                        { onlineMusicViewModel.toggleOnlineAlbumFavorite(m.detail) }
                    }
                    is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Playlist -> {
                        { onlineMusicViewModel.toggleOnlinePlaylistFavorite(m.detail) }
                    }
                    else -> null
                },
                onToggleCollectionPin = when (val m = onlineDetailModal) {
                    is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Album -> {
                        { onlineMusicViewModel.toggleOnlineAlbumPinned(m.detail) }
                    }
                    is com.rexmusic.app.ui.viewmodel.OnlineDetailModalState.Playlist -> {
                        { onlineMusicViewModel.toggleOnlinePlaylistPinned(m.detail) }
                    }
                    null -> null
                },
                likedVideoIds = likedVideoIds,
                onToggleLikeTrack = { onlineMusicViewModel.toggleOnlineTrackFavorite(it) },
                onSharePlaylist = { title, browseId, shareUrl ->
                    onlineMusicViewModel.sharePlaylistLink(title, browseId, shareUrl)
                },
                onPrefetchSpotifyTracks = { visible, scope ->
                    onlineMusicViewModel.prefetchVisibleSpotifyTracks(visible, scope)
                }
            )

            AnimatedVisibility(
                visible = showStartupSplash,
                enter = fadeIn(tween(0)),
                exit = fadeOut(tween(420, easing = FastOutSlowInEasing)),
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(100f)
            ) {
                RexStartupLoadingOverlay(
                    progress = splashProgress.value,
                    trackCount = warmedTracks.size,
                    playlistCount = warmedPlaylists.size,
                    accentColor = dynamicAccent
                )
            }

            if (!showStartupSplash &&
                !updateState.showPopupPrompt &&
                !prefs.firstLaunchSourcePickerDone &&
                warmedTracks.isEmpty() &&
                !prefs.youtubeMusicSession.isConnected &&
                !prefs.spotifySession.isConnected
            ) {
                AlertDialog(
                    onDismissRequest = { settingsViewModel.chooseInitialMusicSource("OFFLINE") },
                    title = {
                        Text(
                            text = "Choose How You Listen",
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Pick your starting mode. You can switch anytime or keep both YouTube Music and Spotify connected in Settings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                            Button(
                                onClick = { settingsViewModel.chooseInitialMusicSource("OFFLINE") },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = dynamicAccent)
                            ) {
                                Text("Offline Local Music", color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                            Button(
                                onClick = {
                                    settingsViewModel.chooseInitialMusicSource("YOUTUBE_MUSIC")
                                    navController.navigate(RexRoutes.SETTINGS) { launchSingleTop = true }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.CrimsonRose)
                            ) {
                                Text("YouTube Music Online", color = Color.White, fontWeight = FontWeight.SemiBold)
                            }
                            Button(
                                onClick = {
                                    settingsViewModel.chooseInitialMusicSource("SPOTIFY")
                                    navController.navigate(RexRoutes.SETTINGS) { launchSingleTop = true }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                            ) {
                                Text("Spotify Online", color = Color.Black, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { settingsViewModel.chooseInitialMusicSource("OFFLINE") }) {
                            Text("Skip for now")
                        }
                    }
                )
            }

            if (updateState.showPopupPrompt && updateState.hasUpdate && !showStartupSplash) {
                AlertDialog(
                    onDismissRequest = { settingsViewModel.dismissUpdatePopup() },
                    icon = {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Update Available",
                            tint = RexColors.EmeraldGlow,
                            modifier = Modifier.size(32.dp)
                        )
                    },
                    title = {
                        Text(
                            text = "RexMusic Update Available",
                            fontWeight = FontWeight.Bold
                        )
                    },
                    text = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = buildString {
                                    append("Version ${updateState.latestVersionName ?: "Latest"} is live on the website")
                                    append(" (currently installed: v${updateState.currentVersionName}).")
                                },
                                style = MaterialTheme.typography.bodyMedium
                            )
                            val metaLine = listOfNotNull(
                                updateState.publishedAt?.let { "Released $it" },
                                updateState.fileSizeLabel
                            ).joinToString(" • ")
                            if (metaLine.isNotBlank()) {
                                Text(
                                    text = metaLine,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = RexColors.EmeraldGlow
                                )
                            }
                            if (updateState.releaseNotes.isNotEmpty()) {
                                Text(
                                    text = "What's new:",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                updateState.releaseNotes.forEach { note ->
                                    Text(
                                        text = "• $note",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            Text(
                                text = "You can also update anytime later from Settings → App Updates.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                        }
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val opened = settingsViewModel.openAppUpdate(context)
                                if (!opened) {
                                    settingsViewModel.dismissUpdatePopup()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                        ) {
                            Text("Update", color = Color.White, fontWeight = FontWeight.SemiBold)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { settingsViewModel.dismissUpdatePopup() }) {
                            Text("Later")
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun RexStartupLoadingOverlay(
    progress: Float,
    trackCount: Int,
    playlistCount: Int,
    accentColor: Color
) {
    val interactionSource = remember { MutableInteractionSource() }
    val statusLine = when {
        progress < 0.28f -> "Starting audiophile engine..."
        progress < 0.62f && trackCount > 0 -> "Preloading $trackCount songs & artwork..."
        progress < 0.86f -> "Preparing Liquid Glass & $playlistCount playlists..."
        else -> "Ready for smooth playback"
    }

    val glassEnv = LocalRexGlassEnv.current
    val bgColors = when {
        glassEnv.isVinylStudio && glassEnv.isLightTheme -> listOf(
            Color(0xFFF6F3ED),
            Color(0xFFEFECE5),
            Color(0xFFE8E4DB)
        )
        glassEnv.isVinylStudio -> listOf(
            Color(0xFF28292C),
            Color(0xFF232426),
            Color(0xFF1D1E20)
        )
        else -> listOf(
            Color(0xFF04070F),
            accentColor.copy(alpha = 0.24f),
            Color(0xFF03050B)
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(colors = bgColors))
            .clickable(interactionSource = interactionSource, indication = null, onClick = {}),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 320.dp)
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(104.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.2.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(28.dp)),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.rex_brand_logo),
                    contentDescription = "RexMusic",
                    modifier = Modifier.fillMaxSize()
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "RexMusic",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = RexColors.TextPrimary
                )
                Text(
                    text = statusLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = RexColors.TextSecondary
                )
            }

            LinearProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                color = accentColor,
                trackColor = Color.White.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(50))
            )
        }
    }
}

@Composable
private fun RexShellAmbientLayer(
    accentColor: Color,
    amoledPureBlack: Boolean
) {
    val glassEnv = LocalRexGlassEnv.current
    RexAmbientBackground(accentColor = accentColor, amoledPureBlack = amoledPureBlack)
    if (glassEnv.isLiquidGlass && glassEnv.quality == LiquidGlassQuality.FULL_REFRACTION) {
        RexAmbientRefractionField(
            accentColor = accentColor,
            amoledPureBlack = amoledPureBlack,
            intensityScale = 0.78f
        )
    }
}

/**
 * Static cached optical light field drawn strictly behind Liquid Glass `FULL_REFRACTION` surfaces
 * (and inside the acyclic `ambientBackdrop` capture layer) so in-screen cards, pills, buttons,
 * toggles, and sliders refract real luminance edges, chromatic sheen bands, and tonal depth.
 */
@Composable
private fun RexAmbientRefractionField(
    accentColor: Color,
    amoledPureBlack: Boolean,
    intensityScale: Float,
    modifier: Modifier = Modifier
) {
    val iceCyan = RexColors.IceCyan
    val neonViolet = RexColors.NeonViolet
    val alphaScale = (intensityScale * if (amoledPureBlack) 0.78f else 1.0f).coerceIn(0f, 1f)

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                val maxDim = size.maxDimension.coerceAtLeast(1f)

                val upperRibbon = Path().apply {
                    moveTo(-w * 0.08f, h * 0.24f)
                    cubicTo(w * 0.24f, h * 0.10f, w * 0.62f, h * 0.30f, w * 1.08f, h * 0.14f)
                    lineTo(w * 1.08f, h * 0.28f)
                    cubicTo(w * 0.64f, h * 0.43f, w * 0.26f, h * 0.24f, -w * 0.08f, h * 0.37f)
                    close()
                }
                val upperRibbonBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        accentColor.copy(alpha = 0.20f * alphaScale),
                        iceCyan.copy(alpha = 0.16f * alphaScale),
                        Color.Transparent
                    ),
                    start = Offset(0f, h * 0.22f),
                    end = Offset(w, h * 0.24f)
                )

                val upperCrest = Path().apply {
                    moveTo(-w * 0.06f, h * 0.24f)
                    cubicTo(w * 0.24f, h * 0.10f, w * 0.62f, h * 0.30f, w * 1.06f, h * 0.14f)
                }
                val upperCrestBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.18f * alphaScale),
                        iceCyan.copy(alpha = 0.26f * alphaScale),
                        accentColor.copy(alpha = 0.14f * alphaScale),
                        Color.Transparent
                    ),
                    start = Offset(0f, h * 0.18f),
                    end = Offset(w, h * 0.20f)
                )

                val midWave = Path().apply {
                    moveTo(-w * 0.10f, h * 0.56f)
                    cubicTo(w * 0.22f, h * 0.40f, w * 0.66f, h * 0.66f, w * 1.10f, h * 0.46f)
                    lineTo(w * 1.10f, h * 0.62f)
                    cubicTo(w * 0.66f, h * 0.79f, w * 0.24f, h * 0.54f, -w * 0.10f, h * 0.70f)
                    close()
                }
                val midWaveBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        neonViolet.copy(alpha = 0.18f * alphaScale),
                        accentColor.copy(alpha = 0.15f * alphaScale),
                        Color.Transparent
                    ),
                    start = Offset(0f, h * 0.52f),
                    end = Offset(w, h * 0.56f)
                )

                val lowerHorizon = Path().apply {
                    moveTo(-w * 0.08f, h * 0.80f)
                    cubicTo(w * 0.28f, h * 0.68f, w * 0.70f, h * 0.90f, w * 1.08f, h * 0.74f)
                    lineTo(w * 1.08f, h * 0.94f)
                    cubicTo(w * 0.68f, h * 1.02f, w * 0.28f, h * 0.85f, -w * 0.08f, h * 0.94f)
                    close()
                }
                val lowerHorizonBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        iceCyan.copy(alpha = 0.16f * alphaScale),
                        accentColor.copy(alpha = 0.20f * alphaScale),
                        neonViolet.copy(alpha = 0.14f * alphaScale),
                        Color.Transparent
                    ),
                    start = Offset(0f, h * 0.84f),
                    end = Offset(w, h * 0.82f)
                )

                val lowerCrest = Path().apply {
                    moveTo(-w * 0.06f, h * 0.80f)
                    cubicTo(w * 0.28f, h * 0.68f, w * 0.70f, h * 0.90f, w * 1.06f, h * 0.74f)
                }
                val lowerCrestBrush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        iceCyan.copy(alpha = 0.22f * alphaScale),
                        Color.White.copy(alpha = 0.18f * alphaScale),
                        neonViolet.copy(alpha = 0.16f * alphaScale),
                        Color.Transparent
                    ),
                    start = Offset(0f, h * 0.76f),
                    end = Offset(w, h * 0.78f)
                )

                val orbTopLeft = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.26f * alphaScale),
                        accentColor.copy(alpha = 0.09f * alphaScale),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.16f, h * 0.22f),
                    radius = maxDim * 0.30f
                )
                val orbMidRight = Brush.radialGradient(
                    colors = listOf(
                        iceCyan.copy(alpha = 0.22f * alphaScale),
                        iceCyan.copy(alpha = 0.07f * alphaScale),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.86f, h * 0.44f),
                    radius = maxDim * 0.28f
                )
                val orbLowerCenter = Brush.radialGradient(
                    colors = listOf(
                        neonViolet.copy(alpha = 0.22f * alphaScale),
                        neonViolet.copy(alpha = 0.07f * alphaScale),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.30f, h * 0.74f),
                    radius = maxDim * 0.32f
                )

                val fineCrestStroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
                val haloCrestStroke = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round)

                onDrawBehind {
                    drawRect(brush = orbTopLeft)
                    drawRect(brush = orbMidRight)
                    drawRect(brush = orbLowerCenter)

                    drawPath(path = upperRibbon, brush = upperRibbonBrush)
                    drawPath(path = midWave, brush = midWaveBrush)
                    drawPath(path = lowerHorizon, brush = lowerHorizonBrush)

                    drawPath(path = upperCrest, brush = upperCrestBrush, style = haloCrestStroke, alpha = 0.45f)
                    drawPath(path = upperCrest, brush = upperCrestBrush, style = fineCrestStroke)
                    drawPath(path = lowerCrest, brush = lowerCrestBrush, style = haloCrestStroke, alpha = 0.42f)
                    drawPath(path = lowerCrest, brush = lowerCrestBrush, style = fineCrestStroke)
                }
            }
    )
}
