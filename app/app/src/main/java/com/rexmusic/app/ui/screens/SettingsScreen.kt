package com.rexmusic.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedRectangle
import com.rexmusic.app.BuildConfig
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.AppUpdateVersionComparator
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.PendingYouTubeAuthState
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.RexLiquidToggle
import com.rexmusic.app.ui.components.RexLiquidButton
import com.rexmusic.app.ui.components.RexLiquidSlider
import com.rexmusic.app.ui.components.YouTubeMusicLoginDialog
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.SettingsViewModel

private enum class SettingsPearlCategory {
    ONLINE_MODE,
    SPOTIFY_LOGIN,
    YOUTUBE_LOGIN,
    APPEARANCE,
    PLAYBACK,
    LYRICS_PRIVACY,
    UPDATES,
    ABOUT
}

private data class SettingsPearlSpec(
    val category: SettingsPearlCategory,
    val title: String,
    val summary: String,
    val badge: String,
    val icon: ImageVector,
    val tint: Color
)

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onOpenFolders: () -> Unit,
    onOpenSpotify: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenAutoDj: () -> Unit,
    onOpenDeviceProfiles: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val context = LocalContext.current
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val cachedLyricsCount by viewModel.cachedLyricsCount.collectAsStateWithLifecycle()
    val cachedLyricsBytes by viewModel.cachedLyricsBytes.collectAsStateWithLifecycle()
    val lyricsClearedFeedback by viewModel.lyricsClearedFeedback.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()
    val ytSession by viewModel.youtubeMusicSession.collectAsStateWithLifecycle()
    val ytPlaylists by viewModel.youtubePlaylists.collectAsStateWithLifecycle()
    val ytImportProgress by viewModel.youtubeImportProgress.collectAsStateWithLifecycle()
    val ytAuthInFlight by viewModel.youtubeAuthInFlight.collectAsStateWithLifecycle()
    val ytAuthError by viewModel.youtubeAuthError.collectAsStateWithLifecycle()
    val ytBanner by viewModel.youtubeStatusBanner.collectAsStateWithLifecycle()
    val pendingYtAuth by viewModel.pendingYouTubeAuth.collectAsStateWithLifecycle()
    val spotifyRelogin by viewModel.spotifyReloginNotice.collectAsStateWithLifecycle()
    val spotifyPlaylists by viewModel.spotifyPlaylists.collectAsStateWithLifecycle()
    val spotifyProgress by viewModel.spotifyImportProgress.collectAsStateWithLifecycle()
    val spotifyBanner by viewModel.spotifyBanner.collectAsStateWithLifecycle()
    var showYtLoginDialog by rememberSaveable { mutableStateOf(false) }
    var ytClearCookiesOnLogin by rememberSaveable { mutableStateOf(false) }
    var activePearlName by rememberSaveable { mutableStateOf<String?>(null) }
    val activePearl = activePearlName?.let { n -> SettingsPearlCategory.entries.firstOrNull { it.name == n } }

    LaunchedEffect(pendingYtAuth.active, pendingYtAuth.sourceScreen) {
        if (pendingYtAuth.active && pendingYtAuth.sourceScreen == PendingYouTubeAuthState.SOURCE_SETTINGS) {
            activePearlName = SettingsPearlCategory.YOUTUBE_LOGIN.name
            ytClearCookiesOnLogin = pendingYtAuth.clearCookies
            showYtLoginDialog = true
            viewModel.restoreYouTubeAuthKeepAlive()
        }
    }

    BackHandler(enabled = activePearl != null) {
        activePearlName = null
    }

    LaunchedEffect(activePearl) {
        if (activePearl != SettingsPearlCategory.LYRICS_PRIVACY && lyricsClearedFeedback) {
            viewModel.consumeLyricsClearedFeedback()
        }
    }

    LaunchedEffect(activePearlName, ytSession.isConnected) {
        if (activePearl == SettingsPearlCategory.YOUTUBE_LOGIN && ytSession.isConnected) {
            viewModel.ensureYouTubeAutoSync(forceRefresh = ytPlaylists.isEmpty())
        }
    }

    val pearlSpecs = remember(
        prefs,
        cachedLyricsCount,
        updateState,
        env.accentColor,
        ytPlaylists.size,
        ytImportProgress.isSyncing,
        spotifyPlaylists.size,
        spotifyProgress.isImporting,
        spotifyRelogin
    ) {
        val spSession = prefs.spotifySession
        listOf(
            SettingsPearlSpec(
                category = SettingsPearlCategory.ONLINE_MODE,
                title = "Online Playback",
                summary = if (prefs.onlineModeEnabled) {
                    val srcLabel = if (prefs.activeOnlineSource == "SPOTIFY") "Spotify" else "YouTube Music"
                    "$srcLabel • ${prefs.onlineStreamQuality.label}"
                } else {
                    "Offline local mode"
                },
                badge = if (prefs.onlineModeEnabled) "Online" else "Offline",
                icon = Icons.Rounded.Cloud,
                tint = if (prefs.onlineModeEnabled) RexColors.EmeraldGlow else RexColors.IceCyan
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.SPOTIFY_LOGIN,
                title = "Spotify Account",
                summary = when {
                    spotifyRelogin != null || spSession.needsReauth -> "Refresh needed • Tap to sign in again"
                    spSession.isConnected && spotifyProgress.isImporting -> "Syncing your Spotify library..."
                    spSession.isConnected -> buildString {
                        append(spSession.displayName.ifBlank { "Connected" })
                        append(" • ")
                        append(spSession.productTier.displayLabel)
                        if (spotifyPlaylists.isNotEmpty()) append(" • ${spotifyPlaylists.size} playlists")
                    }
                    else -> "Connect your Spotify for playback & sync"
                },
                badge = when {
                    spotifyRelogin != null || spSession.needsReauth -> "Refresh"
                    spSession.isConnected -> if (prefs.activeOnlineSource == "SPOTIFY") "Primary" else spSession.productTier.displayLabel
                    else -> "Sign In"
                },
                icon = Icons.Rounded.AccountCircle,
                tint = when {
                    spotifyRelogin != null || spSession.needsReauth -> RexColors.WarmAmber
                    spSession.isConnected -> RexColors.EmeraldGlow
                    else -> RexColors.IceCyan
                }
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.YOUTUBE_LOGIN,
                title = "Google & YouTube Account",
                summary = if (ytSession.isConnected) {
                    val statusTag = when {
                        ytSession.needsReauth || !ytSession.isVerified -> "Reconnect needed"
                        ytImportProgress.isSyncing -> "Syncing..."
                        else -> "${ytPlaylists.size} playlists"
                    }
                    "${ytSession.displayName} • $statusTag"
                } else {
                    "Sign in for Liked Songs & playlists"
                },
                badge = when {
                    !ytSession.isConnected -> "Sign In"
                    ytSession.needsReauth || !ytSession.isVerified -> "Verify"
                    else -> "Verified"
                },
                icon = Icons.Rounded.LibraryMusic,
                tint = when {
                    !ytSession.isConnected -> RexColors.CrimsonRose
                    ytSession.needsReauth || !ytSession.isVerified -> RexColors.WarmAmber
                    else -> RexColors.EmeraldGlow
                }
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.APPEARANCE,
                title = "Appearance & Visualizer",
                summary = when (prefs.appThemeStyle) {
                    RexAppThemeStyle.VINYL_STUDIO ->
                        "Vinyl • ${prefs.themeColorMode.label}" + if (prefs.amoledPureBlack) " • AMOLED" else ""
                    RexAppThemeStyle.MATERIAL_3 ->
                        "Material 3 • ${prefs.themeColorMode.label}" + if (prefs.amoledPureBlack) " • AMOLED" else ""
                    RexAppThemeStyle.LIQUID_GLASS -> {
                        val modeLabel = if (prefs.liquidGlassQuality == LiquidGlassQuality.FULL_REFRACTION) "Quality" else "Performance"
                        "Liquid Glass • $modeLabel • ${prefs.albumVisualizerStyle.canonical().label}"
                    }
                },
                badge = when (prefs.appThemeStyle) {
                    RexAppThemeStyle.VINYL_STUDIO -> "Vinyl"
                    RexAppThemeStyle.MATERIAL_3 -> "M3"
                    RexAppThemeStyle.LIQUID_GLASS -> "Glass"
                },
                icon = Icons.Rounded.Palette,
                tint = env.accentColor
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.PLAYBACK,
                title = "Playback, DJ & Folders",
                summary = buildString {
                    append(if (prefs.autoDjSettings.automixEnabled && prefs.autoDjSettings.crossfadeEnabled) {
                        "${"%.0f".format(prefs.autoDjSettings.crossfadeDurationSec)}s Crossfade"
                    } else {
                        "No overlap"
                    })
                    append(" • ")
                    append(if (prefs.killMusicOnExit) "Stop on exit" else "Background")
                    append(" • SAF & Quality")
                },
                badge = if (prefs.autoDjSettings.autoDjEnabled) "Auto DJ" else "Audio",
                icon = Icons.Rounded.Tune,
                tint = RexColors.EmeraldGlow
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.LYRICS_PRIVACY,
                title = "Lyrics & Privacy",
                summary = buildString {
                    append(if (prefs.karaokeModeEnabled) "Karaoke ON" else "Static lyrics")
                    append(" • Activity ")
                    append(if (prefs.shareListeningActivity) "ON" else "OFF")
                },
                badge = if (cachedLyricsCount > 0) "$cachedLyricsCount cached" else "On-Device",
                icon = Icons.Rounded.Lyrics,
                tint = RexColors.IceCyan
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.UPDATES,
                title = "App Updates",
                summary = when {
                    updateState.isChecking -> "Checking rexmusic.antideploy.app..."
                    updateState.hasUpdate && !updateState.latestVersionName.isNullOrBlank() ->
                        "Update v${updateState.latestVersionName} ready"
                    updateState.hasCheckedOnce && updateState.lastError == null ->
                        "Up to date"
                    else -> "v${BuildConfig.VERSION_NAME} • Check website"
                },
                badge = when {
                    updateState.isChecking -> "Checking"
                    updateState.hasUpdate -> "New"
                    else -> "v${BuildConfig.VERSION_NAME}"
                },
                icon = Icons.Rounded.SystemUpdate,
                tint = if (updateState.hasUpdate) RexColors.EmeraldGlow else RexColors.IceCyan
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.ABOUT,
                title = "About RexMusic & Licenses",
                summary = "v${BuildConfig.VERSION_NAME} • Open-source licenses",
                badge = "v${BuildConfig.VERSION_NAME}",
                icon = Icons.Rounded.Info,
                tint = env.accentColor
            )
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = rexChromeBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Text("Settings", style = MaterialTheme.typography.headlineMedium, color = RexColors.TextPrimary)
            }

            // Compact Brand & About Pearl
            item {
                val pearlShape = remember { Capsule() }
                RexGlassCard(
                    shape = pearlShape,
                    tint = env.accentColor.copy(alpha = 0.14f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    onClick = { activePearlName = SettingsPearlCategory.ABOUT.name }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.rex_brand_logo),
                            contentDescription = "RexMusic Logo",
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                "RexMusic",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.TextPrimary
                            )
                            Text(
                                "v${BuildConfig.VERSION_NAME} • Licenses & info",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(Icons.Rounded.ChevronRight, null, tint = RexColors.TextSecondary)
                    }
                }
            }

            // Prominent Quick Online / Offline Switch Pearl
            item(key = "online_mode_quick_pearl") {
                val pearlShape = remember { RoundedRectangle(24.dp) }
                val onlineAccent = if (prefs.onlineModeEnabled) RexColors.EmeraldGlow else RexColors.IceCyan
                val monochromeIconTint = if (env.isLightTheme) Color.Black else Color.White
                RexGlassCard(
                    shape = pearlShape,
                    tint = onlineAccent.copy(alpha = if (prefs.onlineModeEnabled) 0.22f else 0.12f),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                    onClick = { activePearlName = SettingsPearlCategory.ONLINE_MODE.name }
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(onlineAccent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Cloud,
                                    contentDescription = "Go Online",
                                    tint = monochromeIconTint,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (prefs.onlineModeEnabled) {
                                        if (prefs.activeOnlineSource == "SPOTIFY") "Online Mode • Spotify" else "Online Mode • YouTube Music"
                                    } else {
                                        "Go Online (Spotify & YouTube Music)"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = RexColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (prefs.onlineModeEnabled) {
                                        "Choose Spotify or YouTube Music below • Tap for options"
                                    } else {
                                        "Offline mode • Pick Spotify or YouTube Music to stream"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RexColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            RexLiquidToggle(
                                checked = prefs.onlineModeEnabled,
                                onCheckedChange = viewModel::setOnlineModeEnabled,
                                activeColor = RexColors.EmeraldGlow,
                                isOverlaySurface = false
                            )
                        }

                        // Always-visible 2-source quick selector right inside Go Online card
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            val sourceChoices = listOf(
                                "YOUTUBE_MUSIC" to "YouTube Music",
                                "SPOTIFY" to "Spotify"
                            )
                            sourceChoices.forEachIndexed { idx, (id, label) ->
                                val isChosen = prefs.onlineModeEnabled && prefs.activeOnlineSource == id
                                SegmentedButton(
                                    selected = isChosen,
                                    onClick = {
                                        if (id == "SPOTIFY") {
                                            viewModel.useSpotifyAsOnlineSource(true)
                                        } else {
                                            viewModel.setActiveOnlineSource("YOUTUBE_MUSIC")
                                            viewModel.setOnlineModeEnabled(true)
                                        }
                                    },
                                    shape = SegmentedButtonDefaults.itemShape(idx, sourceChoices.size),
                                    label = { Text(label, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            }

            // Streamlined Pearl-Shaped Category Tabs (5 core groups — zero clutter)
            items(
                pearlSpecs.filter {
                    it.category != SettingsPearlCategory.ONLINE_MODE &&
                        it.category != SettingsPearlCategory.ABOUT
                },
                key = { it.category.name }
            ) { spec ->
                SettingsPearlTab(
                    spec = spec,
                    isActive = activePearl == spec.category,
                    onClick = { activePearlName = spec.category.name }
                )
            }
        }

        // Animated Floating Toast-Style Feature Card overlay when a Pearl Tab is clicked
        val selectedCategory = activePearl
        AnimatedVisibility(
            visible = selectedCategory != null,
            enter = fadeIn(tween(if (env.reducedMotion) 0 else 180)),
            exit = fadeOut(tween(if (env.reducedMotion) 0 else 150))
        ) {
            val scrimColor = if (env.isSolidNativeSurface && env.isLightTheme) {
                Color.Black.copy(alpha = 0.36f)
            } else {
                Color(0xFF040710).copy(alpha = 0.78f)
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(scrimColor)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { activePearlName = null }
                    )
                    .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 104.dp),
                contentAlignment = Alignment.Center
            ) {
                val toastShape = remember { RoundedRectangle(30.dp) }
                val enterAnim = if (env.reducedMotion) {
                    fadeIn(tween(0))
                } else {
                    slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 5 } +
                        scaleIn(tween(240, easing = FastOutSlowInEasing), initialScale = 0.94f) +
                        fadeIn(tween(200))
                }
                val exitAnim = if (env.reducedMotion) {
                    fadeOut(tween(0))
                } else {
                    slideOutVertically(tween(180)) { it / 6 } +
                        scaleOut(tween(180), targetScale = 0.96f) +
                        fadeOut(tween(150))
                }

                AnimatedVisibility(
                    visible = selectedCategory != null,
                    enter = enterAnim,
                    exit = exitAnim
                ) {
                    if (selectedCategory != null) {
                        val activeSpec = pearlSpecs.first { it.category == selectedCategory }
                        val toastBackingColor = when {
                            env.isSolidNativeSurface -> Color.Transparent
                            env.quality == LiquidGlassQuality.FULL_REFRACTION -> Color(0xFF0C1426).copy(alpha = 0.56f)
                            else -> Color(0xFF0C1426).copy(alpha = 0.90f)
                        }
                        RexGlassCard(
                            shape = toastShape,
                            tint = Color(0xFF14213D).copy(alpha = 0.72f),
                            contentPadding = PaddingValues(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 580.dp)
                                .heightIn(max = 580.dp)
                                .background(toastBackingColor, toastShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = {}
                                )
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                // Toast Header
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        val monochromeIconTint = if (env.isLightTheme) Color.Black else Color.White
                                        Box(
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .background(monochromeIconTint.copy(alpha = 0.14f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(activeSpec.icon, null, tint = monochromeIconTint, modifier = Modifier.size(20.dp))
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Text(
                                            activeSpec.title,
                                            style = MaterialTheme.typography.titleLarge,
                                            color = RexColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    val monochromeCloseTint = if (env.isLightTheme) Color.Black else Color.White
                                    IconButton(onClick = { activePearlName = null }) {
                                        Icon(Icons.Rounded.Close, "Close", tint = monochromeCloseTint)
                                    }
                                }

                                // Scrollable Feature Content
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f, fill = false)
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    when (selectedCategory) {
                                        SettingsPearlCategory.ONLINE_MODE -> {
                                            var showQualityPickerDialog by remember { mutableStateOf(false) }
                                            val spotifyRelogin by viewModel.spotifyReloginNotice.collectAsStateWithLifecycle()
                                            ToggleRow(
                                                title = "Go Online (Streaming Mode)",
                                                subtitle = "Stream via YouTube Music or Spotify with local folders & downloaded playlists kept offline",
                                                checked = prefs.onlineModeEnabled,
                                                onCheckedChange = viewModel::setOnlineModeEnabled
                                            )
                                            if (prefs.onlineModeEnabled) {
                                                Text(
                                                    text = "Streaming Source",
                                                    style = MaterialTheme.typography.labelLarge,
                                                    color = RexColors.TextSecondary
                                                )
                                                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                                    val sources = listOf("YOUTUBE_MUSIC" to "YouTube Music", "SPOTIFY" to "Spotify")
                                                    sources.forEachIndexed { idx, (id, label) ->
                                                        SegmentedButton(
                                                            selected = prefs.activeOnlineSource == id,
                                                            onClick = { viewModel.setActiveOnlineSource(id) },
                                                            shape = SegmentedButtonDefaults.itemShape(idx, sources.size),
                                                            label = { Text(label, maxLines = 1) }
                                                        )
                                                    }
                                                }
                                            }
                                            if (spotifyRelogin != null || prefs.spotifySession.needsReauth) {
                                                SettingsLinkRow(
                                                    title = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_RELOGIN_TITLE,
                                                    subtitle = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE,
                                                    icon = Icons.Rounded.Refresh,
                                                    onClick = onOpenSpotify
                                                )
                                            }
                                            SettingsLinkRow(
                                                title = if (prefs.spotifySession.isConnected) {
                                                    "Spotify: ${prefs.spotifySession.displayName} (${prefs.spotifySession.productTier.displayLabel})"
                                                } else {
                                                    "Connect Spotify Account"
                                                },
                                                subtitle = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_SETUP_INFO_MESSAGE,
                                                icon = Icons.Rounded.AccountCircle,
                                                onClick = { activePearlName = SettingsPearlCategory.SPOTIFY_LOGIN.name }
                                            )
                                            if (prefs.activeOnlineSource == "SPOTIFY") {
                                                ToggleRow(
                                                    title = "Track Spotify Listening Activity",
                                                    subtitle = "Keeps your Spotify Recently Played mixes fresh locally (Spotify API does not allow external apps to submit server scrobbles)",
                                                    checked = prefs.spotifyShareListeningActivity,
                                                    onCheckedChange = viewModel::setSpotifyShareListeningActivity
                                                )
                                            } else {
                                                ToggleRow(
                                                    title = "Share Listening Activity with Google",
                                                    subtitle = "Reports online plays to YouTube Music for better Home & Radio recommendations",
                                                    checked = prefs.shareListeningActivity,
                                                    onCheckedChange = viewModel::setShareListeningActivity
                                                )
                                                SettingsLinkRow(
                                                    title = "Quality",
                                                    subtitle = "${prefs.onlineStreamQuality.label} • Auto-fallback to Medium / Low",
                                                    icon = Icons.Rounded.GraphicEq,
                                                    onClick = { showQualityPickerDialog = true }
                                                )
                                            }
                                            SettingsLinkRow(
                                                title = if (ytSession.isConnected) "Google Account: ${ytSession.displayName}" else "Sign In to Google / YouTube",
                                                subtitle = if (ytSession.isConnected) {
                                                    "Manage signed-in session, switch account or sign out"
                                                } else {
                                                    "Connect Google to sync Liked Songs & playlists"
                                                },
                                                icon = Icons.Rounded.AccountCircle,
                                                onClick = { activePearlName = SettingsPearlCategory.YOUTUBE_LOGIN.name }
                                            )
                                            if (showQualityPickerDialog) {
                                                var draftQuality by remember(prefs.onlineStreamQuality) {
                                                    mutableStateOf(prefs.onlineStreamQuality)
                                                }
                                                AlertDialog(
                                                    onDismissRequest = { showQualityPickerDialog = false },
                                                    title = {
                                                        Text(
                                                            text = "Quality",
                                                            style = MaterialTheme.typography.titleLarge,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    },
                                                    text = {
                                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                            OnlineStreamQuality.entries.forEach { qual ->
                                                                val selected = draftQuality == qual
                                                                Row(
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .clip(RoundedCornerShape(12.dp))
                                                                        .clickable { draftQuality = qual }
                                                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                                                    verticalAlignment = Alignment.CenterVertically
                                                                ) {
                                                                    RadioButton(
                                                                        selected = selected,
                                                                        onClick = { draftQuality = qual }
                                                                    )
                                                                    Spacer(Modifier.width(10.dp))
                                                                    Text(
                                                                        text = qual.label,
                                                                        style = MaterialTheme.typography.bodyLarge,
                                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                                        color = RexColors.TextPrimary
                                                                    )
                                                                }
                                                            }
                                                            Text(
                                                                text = "Defaults to High AAC with instant fallback to Medium (129 kbps) and Low (66 kbps) when a track doesn't serve YT Premium bitrates.",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = RexColors.TextSecondary,
                                                                modifier = Modifier.padding(top = 6.dp)
                                                            )
                                                        }
                                                    },
                                                    confirmButton = {
                                                        TextButton(onClick = {
                                                            viewModel.setOnlineStreamQuality(draftQuality)
                                                            showQualityPickerDialog = false
                                                        }) {
                                                            Text("Change", fontWeight = FontWeight.SemiBold)
                                                        }
                                                    },
                                                    dismissButton = {
                                                        TextButton(onClick = { showQualityPickerDialog = false }) {
                                                            Text("Cancel")
                                                        }
                                                    }
                                                )
                                            }
                                        }

                                        SettingsPearlCategory.APPEARANCE -> {
                                            Text(
                                                "App Theme Style",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            RexAppThemeStyle.entries.forEach { style ->
                                                val isChosen = prefs.appThemeStyle == style
                                                OutlinedCard(
                                                    onClick = { viewModel.setAppThemeStyle(style) },
                                                    colors = CardDefaults.outlinedCardColors(
                                                        containerColor = if (isChosen) {
                                                            env.accentColor.copy(alpha = if (env.isLightTheme) 0.12f else 0.20f)
                                                        } else {
                                                            RexColors.TextSecondary.copy(alpha = 0.06f)
                                                        }
                                                    ),
                                                    border = BorderStroke(
                                                        width = if (isChosen) 1.5.dp else 1.dp,
                                                        color = if (isChosen) env.accentColor else RexColors.SpecularBorder
                                                    ),
                                                    shape = RoundedCornerShape(16.dp),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        RadioButton(
                                                            selected = isChosen,
                                                            onClick = { viewModel.setAppThemeStyle(style) }
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                        Icon(
                                                            imageVector = when (style) {
                                                                RexAppThemeStyle.VINYL_STUDIO -> Icons.Rounded.Album
                                                                RexAppThemeStyle.MATERIAL_3 -> Icons.Rounded.Palette
                                                                RexAppThemeStyle.LIQUID_GLASS -> Icons.Rounded.BlurOn
                                                            },
                                                            contentDescription = null,
                                                            tint = if (isChosen) env.accentColor else RexColors.TextSecondary,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                        Spacer(Modifier.width(10.dp))
                                                        Column(Modifier.weight(1f)) {
                                                            Text(
                                                                style.label,
                                                                style = MaterialTheme.typography.titleMedium,
                                                                color = RexColors.TextPrimary
                                                            )
                                                            Text(
                                                                style.subtitle,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = RexColors.TextSecondary
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            if (prefs.appThemeStyle == RexAppThemeStyle.VINYL_STUDIO ||
                                                prefs.appThemeStyle == RexAppThemeStyle.MATERIAL_3
                                            ) {
                                                Text(
                                                    if (prefs.appThemeStyle == RexAppThemeStyle.MATERIAL_3) {
                                                        "Material 3 Appearance"
                                                    } else {
                                                        "Vinyl Theme Appearance"
                                                    },
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = RexColors.TextPrimary
                                                )
                                                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                                    RexThemeColorMode.entries.forEachIndexed { idx, mode ->
                                                        SegmentedButton(
                                                            selected = prefs.themeColorMode == mode,
                                                            onClick = { viewModel.setThemeColorMode(mode) },
                                                            shape = SegmentedButtonDefaults.itemShape(
                                                                index = idx,
                                                                count = RexThemeColorMode.entries.size
                                                            ),
                                                            icon = {
                                                                Icon(
                                                                    imageVector = when (mode) {
                                                                        RexThemeColorMode.SYSTEM -> Icons.Rounded.BrightnessAuto
                                                                        RexThemeColorMode.LIGHT -> Icons.Rounded.LightMode
                                                                        RexThemeColorMode.DARK -> Icons.Rounded.DarkMode
                                                                    },
                                                                    contentDescription = null,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                            }
                                                        ) {
                                                            Text(
                                                                when (mode) {
                                                                    RexThemeColorMode.SYSTEM -> "Auto"
                                                                    RexThemeColorMode.LIGHT -> "Light"
                                                                    RexThemeColorMode.DARK -> "Dark"
                                                                },
                                                                maxLines = 1
                                                            )
                                                        }
                                                    }
                                                }
                                            } else {
                                                Text(
                                                    "Liquid Glass Mode",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = RexColors.TextPrimary
                                                )
                                                LiquidGlassQuality.selectableEntries.forEach { quality ->
                                                    val isSelectedQuality = if (quality == LiquidGlassQuality.PERFORMANCE) {
                                                        prefs.liquidGlassQuality != LiquidGlassQuality.FULL_REFRACTION
                                                    } else {
                                                        prefs.liquidGlassQuality == LiquidGlassQuality.FULL_REFRACTION
                                                    }
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(14.dp))
                                                            .clickable { viewModel.setLiquidGlassQuality(quality) }
                                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        RadioButton(
                                                            selected = isSelectedQuality,
                                                            onClick = { viewModel.setLiquidGlassQuality(quality) }
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                        Column(Modifier.weight(1f)) {
                                                            Text(quality.label, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                            Text(quality.description, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                                                        }
                                                    }
                                                }
                                            }

                                            // AMOLED Pure Black is now available across ALL 3 themes (Vinyl, Material 3 & Liquid Glass)
                                            ToggleRow(
                                                title = "AMOLED Mode",
                                                subtitle = "True #000000 pure-black canvas across Dark modes of all 3 themes",
                                                checked = prefs.amoledPureBlack,
                                                onCheckedChange = viewModel::setAmoledPureBlack
                                            )

                                            ToggleRow(
                                                title = "Reduced Motion",
                                                subtitle = "Minimizes spring float, tonearm sweep & transitions",
                                                checked = prefs.reducedMotion,
                                                onCheckedChange = viewModel::setReducedMotion
                                            )

                                            if (prefs.appThemeStyle == RexAppThemeStyle.LIQUID_GLASS) {
                                                Spacer(Modifier.height(4.dp))
                                                Text(
                                                    "Now Playing Beat Visualizer",
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = RexColors.TextPrimary
                                                )
                                                val activeViz = prefs.albumVisualizerStyle.canonical()
                                                AlbumVisualizerStyle.selectableEntries.forEach { style ->
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(14.dp))
                                                            .clickable { viewModel.setAlbumVisualizerStyle(style) }
                                                            .padding(vertical = 4.dp, horizontal = 2.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        RadioButton(
                                                            selected = activeViz == style,
                                                            onClick = { viewModel.setAlbumVisualizerStyle(style) }
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                        Column(Modifier.weight(1f)) {
                                                            Text(style.label, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                            Text(style.description, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                                                        }
                                                    }
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text("Bass Breathe Intensity", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                    Text("${(prefs.visualizerIntensity * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = env.accentColor)
                                                }
                                                RexLiquidSlider(
                                                    value = prefs.visualizerIntensity,
                                                    onValueChange = viewModel::setVisualizerIntensity,
                                                    valueRange = 0.0f..2.0f,
                                                    activeColor = env.accentColor,
                                                    isOverlaySurface = false
                                                )
                                            } else {
                                                Text(
                                                    text = if (prefs.appThemeStyle == RexAppThemeStyle.MATERIAL_3) {
                                                        "Material 3 keeps the player minimal and distraction-free with no visualizer. Switch to Liquid Glass for circular wave visualizers."
                                                    } else {
                                                        "Vinyl Turntable uses the interactive spinning platter. Switch to Liquid Glass for circular wave visualizers."
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = RexColors.TextSecondary
                                                )
                                            }
                                        }

                                        SettingsPearlCategory.PLAYBACK -> {
                                            val dj = prefs.autoDjSettings
                                            ToggleRow(
                                                title = "Kill Music after app exit",
                                                subtitle = "Stops playback & removes notification when app closes",
                                                checked = prefs.killMusicOnExit,
                                                onCheckedChange = viewModel::setKillMusicOnExit
                                            )
                                            ToggleRow(
                                                title = "Automix (Crossfade & Gapless)",
                                                subtitle = "Turn off for standard song-by-song playback",
                                                checked = dj.automixEnabled
                                            ) {
                                                viewModel.updateAutoDjSettings(dj.copy(automixEnabled = it))
                                            }
                                            ToggleRow(
                                                title = "Auto-Skip Silent Parts",
                                                subtitle = "Skip silent intros & outros with synced lyrics",
                                                checked = dj.autoSkipSilenceEnabled
                                            ) {
                                                viewModel.updateAutoDjSettings(dj.copy(autoSkipSilenceEnabled = it))
                                            }
                                            ToggleRow(
                                                title = "Auto Mixing (Auto DJ)",
                                                subtitle = "Smart track matching & transitions",
                                                checked = dj.autoDjEnabled
                                            ) {
                                                viewModel.updateAutoDjSettings(dj.copy(autoDjEnabled = it))
                                            }
                                            ToggleRow(
                                                title = "Equal-Power Crossfade",
                                                subtitle = "Blend outgoing & incoming songs smoothly",
                                                checked = dj.crossfadeEnabled
                                            ) {
                                                viewModel.updateAutoDjSettings(dj.copy(crossfadeEnabled = it))
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("Crossfade Duration", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                Text("${"%.1f".format(dj.crossfadeDurationSec)}s", style = MaterialTheme.typography.labelLarge, color = RexColors.EmeraldGlow)
                                            }
                                            RexLiquidSlider(
                                                value = dj.crossfadeDurationSec,
                                                onValueChange = { dur -> viewModel.updateAutoDjSettings(dj.copy(crossfadeDurationSec = dur)) },
                                                valueRange = 0f..dj.maxCrossfadeDurationSec,
                                                activeColor = RexColors.EmeraldGlow,
                                                isOverlaySurface = false
                                            )
                                            ToggleRow(
                                                title = "Beat Matching",
                                                subtitle = "Align transition timing & BPM",
                                                checked = dj.beatMatchingEnabled
                                            ) {
                                                viewModel.updateAutoDjSettings(dj.copy(beatMatchingEnabled = it))
                                            }
                                            ToggleRow(
                                                title = "DJ Bass Swap (<180Hz)",
                                                subtitle = "Swap sub-bass cleanly on transitions",
                                                checked = dj.bassSwapEnabled
                                            ) {
                                                viewModel.updateAutoDjSettings(dj.copy(bassSwapEnabled = it))
                                            }
                                            SettingsLinkRow("Library Folders (SAF)", "Manage music folders & scan scope", Icons.Rounded.FolderOpen) {
                                                activePearlName = null
                                                onOpenFolders()
                                            }
                                            SettingsLinkRow(
                                                "Downloads & Spotify",
                                                "${prefs.downloaderConfig.preferredFormat.uppercase()} • ${prefs.downloaderConfig.preferredQuality.label}",
                                                Icons.Rounded.Download
                                            ) {
                                                activePearlName = null
                                                onOpenDownloads()
                                            }
                                            Text(
                                                "Download Music Quality",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            DownloadAudioQuality.entries.forEach { qual ->
                                                val selected = prefs.downloaderConfig.preferredQuality == qual
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .clickable { viewModel.setDownloaderQuality(qual) }
                                                        .padding(vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    RadioButton(
                                                        selected = selected,
                                                        onClick = { viewModel.setDownloaderQuality(qual) }
                                                    )
                                                    Spacer(Modifier.width(8.dp))
                                                    Column {
                                                        Text(qual.label, style = MaterialTheme.typography.titleSmall, color = RexColors.TextPrimary)
                                                        Text(qual.subtitle, style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                                                    }
                                                }
                                            }
                                            SettingsLinkRow(
                                                "Spotify Account Sync",
                                                if (prefs.spotifySession.isConnected) "Connected as ${prefs.spotifySession.displayName}" else "Optional — sync personal playlists",
                                                Icons.Rounded.AutoAwesome
                                            ) {
                                                activePearlName = null
                                                onOpenSpotify()
                                            }
                                            SettingsLinkRow(
                                                "Auto DJ Deck",
                                                if (dj.autoDjEnabled) "Enabled (${dj.crossfadeDurationSec}s)" else "Manual queue",
                                                Icons.Rounded.AutoAwesome
                                            ) {
                                                activePearlName = null
                                                onOpenAutoDj()
                                            }
                                            SettingsLinkRow(
                                                "Per-Device Sound Profiles",
                                                if (prefs.autoApplyDeviceProfile) "Auto-apply active" else "Manual",
                                                Icons.Rounded.Headphones
                                            ) {
                                                activePearlName = null
                                                onOpenDeviceProfiles()
                                            }
                                        }

                                        SettingsPearlCategory.SPOTIFY_LOGIN -> {
                                            val spSession = prefs.spotifySession
                                            val webReadiness by viewModel.spotifyWebPlaybackReadiness.collectAsStateWithLifecycle()
                                            LaunchedEffect(spSession.isConnected, spSession.productTier) {
                                                viewModel.refreshSpotifyPlaybackReadiness(
                                                    spSession.productTier == com.rexmusic.app.domain.model.SpotifyAccountTier.PREMIUM
                                                )
                                            }
                                            var showOptionalSetup by rememberSaveable { mutableStateOf(!viewModel.hasBuiltInSpotifyClientId && prefs.spotifyClientId.isBlank()) }
                                            var clientIdDraft by remember(prefs.spotifyClientId) { mutableStateOf(prefs.spotifyClientId) }

                                            if (spotifyRelogin != null || spSession.needsReauth) {
                                                RexGlassCard(
                                                    tint = RexColors.WarmAmber.copy(alpha = 0.16f),
                                                    contentPadding = PaddingValues(12.dp),
                                                    onClick = { viewModel.connectSpotify(context) }
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                    ) {
                                                        Icon(Icons.Rounded.Refresh, null, tint = RexColors.WarmAmber)
                                                        Text(
                                                            text = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.TextPrimary,
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                    }
                                                }
                                            }

                                            RexGlassCard(
                                                tint = if (spSession.isConnected) {
                                                    RexColors.EmeraldGlow.copy(alpha = 0.14f)
                                                } else {
                                                    RexColors.IceCyan.copy(alpha = 0.10f)
                                                },
                                                contentPadding = PaddingValues(14.dp)
                                            ) {
                                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    if (!spSession.isConnected) {
                                                        Text(
                                                            text = "Connect Your Spotify Account",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = RexColors.TextPrimary
                                                        )
                                                        Text(
                                                            text = "Use your own Spotify library, Liked Songs, playlists, and seamless in-app playback without installing the Spotify app.",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                        Text(
                                                            text = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_SETUP_INFO_MESSAGE,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.IceCyan
                                                        )
                                                        RexLiquidButton(
                                                            onClick = {
                                                                if (clientIdDraft.trim() != prefs.spotifyClientId.trim()) {
                                                                    viewModel.saveSpotifyClientId(clientIdDraft)
                                                                }
                                                                viewModel.connectSpotify(context)
                                                            },
                                                            tint = RexColors.EmeraldGlow,
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Icon(Icons.Rounded.AccountCircle, null, tint = Color.White)
                                                            Spacer(Modifier.width(8.dp))
                                                            Text(
                                                                text = if (spSession.needsReauth) "Sign in to Spotify again" else "Connect Spotify",
                                                                color = Color.White,
                                                                fontWeight = FontWeight.SemiBold
                                                            )
                                                        }
                                                    } else {
                                                        Text(
                                                            text = spSession.displayName.ifBlank { "Spotify Connected" },
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = RexColors.EmeraldGlow
                                                        )
                                                        val details = buildString {
                                                            append(spSession.productTier.displayLabel)
                                                            if (spSession.email.isNotBlank()) append(" • ${spSession.email}")
                                                            if (spotifyPlaylists.isNotEmpty()) append(" • ${spotifyPlaylists.size} playlists")
                                                        }
                                                        Text(
                                                            text = details,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                        Text(
                                                            text = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_SETUP_INFO_MESSAGE,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                        Text(
                                                            text = webReadiness.summary,
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = RexColors.IceCyan
                                                        )
                                                        if (spSession.requiresScopeUpgrade) {
                                                            RexGlassCard(
                                                                tint = RexColors.WarmAmber.copy(alpha = 0.16f),
                                                                contentPadding = PaddingValues(12.dp)
                                                            ) {
                                                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                                    Text(
                                                                        text = "Upgrade Spotify permissions for full two-way sync",
                                                                        style = MaterialTheme.typography.labelLarge,
                                                                        fontWeight = FontWeight.SemiBold,
                                                                        color = RexColors.WarmAmber
                                                                    )
                                                                    Text(
                                                                        text = "Read-only library access keeps working. Tap below once to enable playlist editing & live sync.",
                                                                        style = MaterialTheme.typography.bodySmall,
                                                                        color = RexColors.TextSecondary
                                                                    )
                                                                    RexLiquidButton(
                                                                        onClick = { viewModel.connectSpotify(context) },
                                                                        tint = RexColors.WarmAmber,
                                                                        modifier = Modifier.fillMaxWidth()
                                                                    ) {
                                                                        Text("Upgrade Permissions", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        Text(
                                                            text = "Upgraded from v1.0.24 or earlier? Tap Disconnect & reconnect once to enable Top Mixes, Wrapped Highlights, Followed Artists & two-way Likes.",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = RexColors.WarmAmber
                                                        )
                                                        if (spotifyProgress.isImporting) {
                                                            androidx.compose.material3.LinearProgressIndicator(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                color = RexColors.EmeraldGlow
                                                            )
                                                            Text(
                                                                text = spotifyProgress.statusText.ifBlank { "Syncing your Spotify library..." },
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = RexColors.TextSecondary
                                                            )
                                                        }
                                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                            Button(
                                                                onClick = { viewModel.syncSpotifyLibrary() },
                                                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                                                modifier = Modifier.weight(1f)
                                                            ) {
                                                                Icon(Icons.Rounded.Sync, null, tint = Color.Black, modifier = Modifier.size(16.dp))
                                                                Spacer(Modifier.width(6.dp))
                                                                Text("Sync Now", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                                            }
                                                            OutlinedButton(
                                                                onClick = { viewModel.disconnectSpotify() },
                                                                modifier = Modifier.weight(1f)
                                                            ) {
                                                                Text("Disconnect", color = RexColors.CrimsonRose)
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            ToggleRow(
                                                title = "Use Spotify for Online Playback",
                                                subtitle = "Shows your Spotify mixes, playlists, Liked Songs, Followed Artists & search — fully isolated from YouTube Music",
                                                checked = prefs.onlineModeEnabled && prefs.activeOnlineSource == "SPOTIFY",
                                                onCheckedChange = viewModel::useSpotifyAsOnlineSource
                                            )
                                            ToggleRow(
                                                title = "Track Spotify Listening Activity",
                                                subtitle = "Updates your Spotify-session Recently Played mixes locally (turn off anytime for private listening)",
                                                checked = prefs.spotifyShareListeningActivity,
                                                onCheckedChange = viewModel::setSpotifyShareListeningActivity
                                            )

                                            if (!spotifyBanner.isNullOrBlank()) {
                                                Text(
                                                    text = spotifyBanner.orEmpty(),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = RexColors.IceCyan
                                                )
                                            }

                                            TextButton(
                                                onClick = { showOptionalSetup = !showOptionalSetup },
                                                contentPadding = PaddingValues(0.dp)
                                            ) {
                                                Text(
                                                    text = if (showOptionalSetup) "Hide Optional Setup" else "Optional Setup (Custom Client ID)",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = RexColors.TextSecondary
                                                )
                                            }
                                            AnimatedVisibility(visible = showOptionalSetup) {
                                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    if (!viewModel.hasBuiltInSpotifyClientId && prefs.spotifyClientId.isBlank()) {
                                                        Text(
                                                            text = "This build doesn’t include a built-in Spotify Client ID yet. Create a free app on the Spotify Dashboard, add the redirect URI below, and paste your Client ID once.",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                    }
                                                    androidx.compose.material3.OutlinedTextField(
                                                        value = clientIdDraft,
                                                        onValueChange = { clientIdDraft = it },
                                                        label = { Text("Spotify Client ID (Optional)") },
                                                        placeholder = { Text("Paste Client ID") },
                                                        singleLine = true,
                                                        modifier = Modifier.fillMaxWidth()
                                                    )
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        OutlinedButton(
                                                            onClick = { viewModel.saveSpotifyClientId(clientIdDraft) },
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Text("Save ID")
                                                        }
                                                        OutlinedButton(
                                                            onClick = {
                                                                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                                cm?.setPrimaryClip(
                                                                    android.content.ClipData.newPlainText(
                                                                        "Spotify Redirect URI",
                                                                        BuildConfig.SPOTIFY_REDIRECT_URI
                                                                    )
                                                                )
                                                            },
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            Text("Copy URI")
                                                        }
                                                    }
                                                    TextButton(
                                                        onClick = {
                                                            runCatching {
                                                                context.startActivity(
                                                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://developer.spotify.com/dashboard"))
                                                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                )
                                                            }
                                                        }
                                                    ) {
                                                        Text("Open Spotify Dashboard")
                                                    }
                                                }
                                            }

                                            SettingsLinkRow(
                                                title = "Setup Guide (Step-by-Step)",
                                                subtitle = "Open rexmusic.antideploy.app/spotify-guide for Client ID, Redirect URI & Development Mode steps",
                                                icon = Icons.Rounded.Info,
                                                onClick = {
                                                    runCatching {
                                                        context.startActivity(
                                                            Intent(Intent.ACTION_VIEW, Uri.parse("https://rexmusic.antideploy.app/spotify-guide"))
                                                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        )
                                                    }
                                                }
                                            )

                                            SettingsLinkRow(
                                                title = "Download Spotify Playlists & Links",
                                                subtitle = "Open Downloads Hub to save Spotify songs, albums, and playlists offline",
                                                icon = Icons.Rounded.Download,
                                                onClick = {
                                                    activePearlName = null
                                                    onOpenSpotify()
                                                }
                                            )
                                        }

                                        SettingsPearlCategory.YOUTUBE_LOGIN -> {
                                            RexGlassCard(
                                                tint = if (ytSession.isConnected) {
                                                    RexColors.EmeraldGlow.copy(alpha = 0.14f)
                                                } else {
                                                    RexColors.CrimsonRose.copy(alpha = 0.12f)
                                                },
                                                contentPadding = PaddingValues(14.dp)
                                            ) {
                                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                    if (!ytSession.isConnected) {
                                                        Text(
                                                            "No Google Account Saved",
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = RexColors.TextPrimary
                                                        )
                                                        Text(
                                                            "Sign in through a browser Google session to save your account here and fetch your YouTube Music Liked Songs and playlists directly into Downloads -> YouTube Music.",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                        RexLiquidButton(
                                                            onClick = {
                                                                ytClearCookiesOnLogin = false
                                                                viewModel.startYouTubeAuthSession(clearCookies = false)
                                                                showYtLoginDialog = true
                                                            },
                                                            tint = RexColors.EmeraldGlow,
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Icon(Icons.Rounded.AccountCircle, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                                            Spacer(Modifier.width(8.dp))
                                                            Text("Sign in with Google", color = Color.White, fontWeight = FontWeight.SemiBold)
                                                        }
                                                    } else {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .size(44.dp)
                                                                    .clip(CircleShape)
                                                                    .background(RexColors.EmeraldGlow.copy(alpha = 0.22f)),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Text(
                                                                    text = ytSession.displayName.take(1).uppercase().ifBlank { "Y" },
                                                                    style = MaterialTheme.typography.titleMedium,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = RexColors.EmeraldGlow
                                                                )
                                                            }
                                                            Column(modifier = Modifier.weight(1f)) {
                                                                Text(
                                                                    text = ytSession.displayName.ifBlank { "YouTube Music Account" },
                                                                    style = MaterialTheme.typography.titleMedium,
                                                                    fontWeight = FontWeight.SemiBold,
                                                                    color = RexColors.EmeraldGlow,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                val meta = buildString {
                                                                    if (ytSession.handleOrEmail.isNotBlank()) {
                                                                        append(ytSession.handleOrEmail)
                                                                    } else {
                                                                        append("Saved Google Session")
                                                                    }
                                                                    append(" • ${ytPlaylists.size} playlists synced")
                                                                }
                                                                Text(
                                                                    text = meta,
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    color = RexColors.TextSecondary,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                            }
                                                        }

                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            val needsAttention = ytSession.needsReauth || !ytSession.isVerified
                                                            Text(
                                                                text = when {
                                                                    needsAttention -> "Session expired — reconnect"
                                                                    ytImportProgress.isSyncing -> "Auto-syncing library..."
                                                                    else -> "Account verified • Auto-synced"
                                                                },
                                                                style = MaterialTheme.typography.labelMedium,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = if (needsAttention) RexColors.WarmAmber else RexColors.EmeraldGlow,
                                                                modifier = Modifier.weight(1f),
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            if (needsAttention) {
                                                                Button(
                                                                    onClick = {
                                                                        ytClearCookiesOnLogin = false
                                                                        viewModel.startYouTubeAuthSession(clearCookies = false)
                                                                        showYtLoginDialog = true
                                                                    },
                                                                    colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                                                ) {
                                                                    Text("Reconnect", color = Color.Black, maxLines = 1)
                                                                }
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    ytClearCookiesOnLogin = true
                                                                    viewModel.startYouTubeAuthSession(clearCookies = true)
                                                                    showYtLoginDialog = true
                                                                }
                                                            ) {
                                                                Text("Switch", maxLines = 1)
                                                            }
                                                            OutlinedButton(onClick = { viewModel.disconnectYouTubeAccount() }) {
                                                                Text("Sign Out", color = RexColors.CrimsonRose, maxLines = 1)
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            if (!ytBanner.isNullOrBlank() || ytImportProgress.isSyncing || !ytImportProgress.lastError.isNullOrBlank()) {
                                                Text(
                                                    text = ytImportProgress.lastError ?: ytBanner ?: ytImportProgress.statusText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (!ytImportProgress.lastError.isNullOrBlank()) RexColors.CrimsonRose else RexColors.EmeraldGlow
                                                )
                                            }

                                            SettingsLinkRow(
                                                title = "Download Synced YT Music Library",
                                                subtitle = "Open Downloads Hub to queue Liked Songs or YouTube Music playlists",
                                                icon = Icons.Rounded.Download,
                                                onClick = {
                                                    activePearlName = null
                                                    onOpenDownloads()
                                                }
                                            )
                                        }

                                        SettingsPearlCategory.LYRICS_PRIVACY -> {
                                            val isSpMode = prefs.activeOnlineSource == "SPOTIFY"
                                            val effectiveLyricsPref = when (prefs.lyricsProvider) {
                                                com.rexmusic.app.domain.model.LyricsProviderPreference.YOUTUBE_MUSIC,
                                                com.rexmusic.app.domain.model.LyricsProviderPreference.SESSION_PROVIDER ->
                                                    com.rexmusic.app.domain.model.LyricsProviderPreference.SESSION_PROVIDER
                                                else -> com.rexmusic.app.domain.model.LyricsProviderPreference.LRCLIB
                                            }
                                            Text(
                                                text = "Lyrics Provider",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = RexColors.TextSecondary
                                            )
                                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                                val lyricsOpts = listOf(
                                                    com.rexmusic.app.domain.model.LyricsProviderPreference.LRCLIB to "LRCLIB",
                                                    com.rexmusic.app.domain.model.LyricsProviderPreference.SESSION_PROVIDER to
                                                        if (isSpMode) "Spotify Lyrics" else "YouTube Music"
                                                )
                                                lyricsOpts.forEachIndexed { idx, (pref, label) ->
                                                    SegmentedButton(
                                                        selected = effectiveLyricsPref == pref,
                                                        onClick = { viewModel.setLyricsProvider(pref) },
                                                        shape = SegmentedButtonDefaults.itemShape(idx, lyricsOpts.size),
                                                        label = { Text(label, maxLines = 1) }
                                                    )
                                                }
                                            }
                                            Text(
                                                text = if (isSpMode) {
                                                    "Spotify mode uses Spotify track metadata matched via open LRCLIB and never calls YouTube Music."
                                                } else {
                                                    "Choose open-source LRCLIB or your active YouTube Music session lyrics."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = RexColors.TextSecondary
                                            )
                                            if (isSpMode) {
                                                ToggleRow(
                                                    title = "Track Spotify Listening Activity",
                                                    subtitle = "Keeps your Spotify-session Recently Played mixes updated locally",
                                                    checked = prefs.spotifyShareListeningActivity,
                                                    onCheckedChange = viewModel::setSpotifyShareListeningActivity
                                                )
                                            } else {
                                                ToggleRow(
                                                    title = "Share Listening Activity with Google",
                                                    subtitle = "Reports online plays to YouTube Music for better Home & Radio recommendations",
                                                    checked = prefs.shareListeningActivity,
                                                    onCheckedChange = viewModel::setShareListeningActivity
                                                )
                                            }
                                            ToggleRow(
                                                title = "Karaoke Mode",
                                                subtitle = "Word-by-word glow highlight & focus blur",
                                                checked = prefs.karaokeModeEnabled,
                                                onCheckedChange = viewModel::setKaraokeModeEnabled
                                            )
                                            ToggleRow(
                                                title = "Karaoke & UI Animations",
                                                subtitle = "Smooth 60fps floating lyrics & screen transitions",
                                                checked = !prefs.reducedMotion,
                                                onCheckedChange = viewModel::setAnimationsEnabled
                                            )
                                            ToggleRow(
                                                title = "Large Karaoke Typography",
                                                subtitle = "Increases word-by-word lyric text size",
                                                checked = prefs.lyricsLargeFont,
                                                onCheckedChange = viewModel::setLyricsLargeFont
                                            )
                                            ToggleRow(
                                                title = "Auto-Fetch Missing Lyrics (LRCLIB)",
                                                subtitle = "Caches synced lyrics locally without altering files",
                                                checked = prefs.lyricsAutoFetch,
                                                onCheckedChange = viewModel::setLyricsAutoFetch
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(Modifier.weight(1f)) {
                                                    Text("Clear Cached Lyrics", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                    val sizeKb = (cachedLyricsBytes / 1024f)
                                                    Text(
                                                        text = if (lyricsClearedFeedback) {
                                                            "Cached lyrics deleted • Artwork & song metadata kept safe"
                                                        } else {
                                                            "$cachedLyricsCount cached (${"%.1f".format(sizeKb)} KB) • Artwork & metadata stay untouched"
                                                        },
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = if (lyricsClearedFeedback) RexColors.EmeraldGlow else RexColors.TextSecondary
                                                    )
                                                }
                                                Spacer(Modifier.width(8.dp))
                                                OutlinedButton(
                                                    onClick = { viewModel.clearLyricsOnly() },
                                                    enabled = cachedLyricsCount > 0 || !lyricsClearedFeedback
                                                ) {
                                                    Icon(
                                                        Icons.Rounded.DeleteSweep,
                                                        null,
                                                        tint = if (env.isLightTheme) Color.Black else Color.White
                                                    )
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Clear Lyrics")
                                                }
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                "Privacy & Security",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            Text(
                                                "• Hardware device IDs are hashed locally (SHA-256) and never transmitted.\n" +
                                                    "• Music folders are accessed read-only via Storage Access Framework.\n" +
                                                    "• Google & Spotify tokens stay on-device and wipe cleanly on Sign Out.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = RexColors.TextSecondary
                                            )
                                        }

                                        SettingsPearlCategory.UPDATES -> {
                                            RexGlassCard(
                                                tint = if (updateState.hasUpdate) {
                                                    RexColors.EmeraldGlow.copy(alpha = 0.16f)
                                                } else {
                                                    RexColors.IceCyan.copy(alpha = 0.12f)
                                                },
                                                contentPadding = PaddingValues(14.dp)
                                            ) {
                                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = when {
                                                                updateState.isChecking -> "Checking for updates..."
                                                                updateState.hasUpdate -> "Update Available: v${updateState.latestVersionName ?: ""}"
                                                                updateState.hasCheckedOnce && updateState.lastError == null -> "You are up to date"
                                                                else -> "Installed: v${BuildConfig.VERSION_NAME}"
                                                            },
                                                            style = MaterialTheme.typography.titleMedium,
                                                            fontWeight = FontWeight.Bold,
                                                            color = if (updateState.hasUpdate) RexColors.EmeraldGlow else RexColors.TextPrimary
                                                        )
                                                        if (updateState.isChecking) {
                                                            CircularProgressIndicator(
                                                                modifier = Modifier.size(18.dp),
                                                                strokeWidth = 2.dp,
                                                                color = activeSpec.tint
                                                            )
                                                        } else if (updateState.hasCheckedOnce && !updateState.hasUpdate && updateState.lastError == null) {
                                                            Icon(
                                                                imageVector = Icons.Rounded.CheckCircle,
                                                                contentDescription = null,
                                                                tint = RexColors.EmeraldGlow,
                                                                modifier = Modifier.size(18.dp)
                                                            )
                                                        }
                                                    }

                                                    Text(
                                                        text = buildString {
                                                            append("Installed: v${BuildConfig.VERSION_NAME} (Code ${BuildConfig.VERSION_CODE})")
                                                            if (!updateState.latestVersionName.isNullOrBlank()) {
                                                                append(" • Website: v${updateState.latestVersionName}")
                                                            }
                                                            if (!updateState.fileSizeLabel.isNullOrBlank()) {
                                                                append(" (${updateState.fileSizeLabel})")
                                                            }
                                                        },
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = RexColors.TextSecondary
                                                    )

                                                    if (updateState.lastCheckedAtMs > 0L) {
                                                        val formattedTime = remember(updateState.lastCheckedAtMs) {
                                                            java.text.SimpleDateFormat("MMM d, h:mm a", java.util.Locale.getDefault())
                                                                .format(java.util.Date(updateState.lastCheckedAtMs))
                                                        }
                                                        Text(
                                                            text = "Last checked: $formattedTime",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                    }

                                                    updateState.lastError?.let { err ->
                                                        Text(
                                                            text = err,
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.CrimsonRose
                                                        )
                                                    }
                                                }
                                            }

                                            if (updateState.hasUpdate && updateState.releaseNotes.isNotEmpty()) {
                                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                    Text(
                                                        text = "What's New in v${updateState.latestVersionName ?: ""}",
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = RexColors.TextPrimary
                                                    )
                                                    updateState.releaseNotes.forEach { note ->
                                                        Text(
                                                            text = "• $note",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.TextSecondary
                                                        )
                                                    }
                                                }
                                            }

                                            if (updateState.hasUpdate) {
                                                RexLiquidButton(
                                                    onClick = { viewModel.openAppUpdate(context) },
                                                    tint = RexColors.EmeraldGlow,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Icon(Icons.Rounded.Download, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(
                                                        text = "Update to v${updateState.latestVersionName ?: "Latest"}",
                                                        color = Color.White,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = { viewModel.checkForUpdates() },
                                                    enabled = !updateState.isChecking,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Icon(Icons.Rounded.Refresh, null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Check Updates", maxLines = 1)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        val url = updateState.downloadPageUrl
                                                            .ifBlank { AppUpdateVersionComparator.WEBSITE_DOWNLOAD_PAGE_URL }
                                                        runCatching {
                                                            context.startActivity(
                                                                Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                                }
                                                            )
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(6.dp))
                                                    Text("Website Page", maxLines = 1)
                                                }
                                            }

                                            ToggleRow(
                                                title = "Auto-Check on App Relaunch",
                                                subtitle = "Contacts rexmusic.antideploy.app on launch when connected to the internet",
                                                checked = prefs.autoCheckUpdates,
                                                onCheckedChange = viewModel::setAutoCheckUpdates
                                            )
                                        }

                                        SettingsPearlCategory.ABOUT -> {
                                            Text(
                                                "RexMusic v${BuildConfig.VERSION_NAME} is an independent native Android audiophile music player and is not affiliated with Spotify, Apple Music, or reference repositories.\n\n" +
                                                    "Open-Source Licenses & Attribution:\n" +
                                                    "• AndroidX Media3, Room, Compose, WorkManager, Palette & Material Symbols Heart SVG: Apache-2.0\n" +
                                                    "• Kyant0 Backdrop / AndroidLiquidGlass: Apache-2.0\n" +
                                                    "• Chris Banes Haze: Apache-2.0\n" +
                                                    "• Coil, OkHttp, Retrofit, Hilt: Apache-2.0\n" +
                                                    "• jaudiotagger: LGPL-2.1\n" +
                                                    "• TeamNewPipe NewPipeExtractor (v0.27.1): GPL-3.0-or-later\n" +
                                                    "• sigma67 ytmusicapi reference & InnerTube catalog schema: MIT\n" +
                                                    "• youtubedl-android & yt-dlp + FFmpeg (on-device acquisition): GPL-3.0 / LGPL\n" +
                                                    "• Architectural References: YumaPlayer (GPL-3.0) and JamesDSPManager (GPL-2.0). RexMusic's DSP & Dual-Deck Auto DJ engines are clean-room original implementations avoiding GPL-2.0/GPL-3.0 conflicts.",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = RexColors.TextSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showYtLoginDialog) {
        YouTubeMusicLoginDialog(
            isVerifying = ytAuthInFlight,
            errorMessage = ytAuthError,
            clearSessionCookiesOnStart = ytClearCookiesOnLogin,
            initialSavedUrl = pendingYtAuth.lastUrl,
            onAuthUrlChanged = viewModel::updatePendingYouTubeAuthUrl,
            onCookiesClearedOnce = {
                ytClearCookiesOnLogin = false
                viewModel.markPendingYouTubeCookiesCleared()
            },
            onDismiss = {
                viewModel.stopYouTubeAuthSession()
                showYtLoginDialog = false
            },
            onCapturedSession = { payload ->
                viewModel.completeYouTubeBrowserLogin(payload) {
                    showYtLoginDialog = false
                }
            },
            onAutoProbeSession = { payload ->
                viewModel.tryAutoVerifyYouTubeBrowserSession(payload) {
                    showYtLoginDialog = false
                }
            }
        )
    }
}

@Composable
private fun SettingsPearlTab(
    spec: SettingsPearlSpec,
    isActive: Boolean,
    onClick: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val monochromeIconTint = if (env.isLightTheme) Color.Black else Color.White
    val pearlShape = remember { Capsule() }
    RexGlassCard(
        shape = pearlShape,
        tint = if (isActive) spec.tint.copy(alpha = 0.24f) else spec.tint.copy(alpha = 0.10f),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(monochromeIconTint.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(spec.icon, contentDescription = spec.title, tint = monochromeIconTint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = spec.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = RexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = spec.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(spec.tint.copy(alpha = 0.16f))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = spec.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.TextPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
            Spacer(Modifier.width(2.dp))
            Icon(Icons.Rounded.ChevronRight, null, tint = monochromeIconTint.copy(alpha = 0.72f), modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun SettingsLinkRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val monochromeIconTint = if (env.isLightTheme) Color.Black else Color.White
    val pearlShape = remember { Capsule() }
    RexGlassCard(
        shape = pearlShape,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, null, tint = monochromeIconTint)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = monochromeIconTint.copy(alpha = 0.72f))
        }
    }
}
