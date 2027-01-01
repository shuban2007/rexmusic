package com.rexmusic.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.rounded.BlurOn
import androidx.compose.material.icons.rounded.BrightnessAuto
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Widgets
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
import androidx.compose.ui.graphics.compositeOver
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
import com.rexmusic.app.ui.components.SpotifyConnectCard
import com.rexmusic.app.ui.components.YouTubeMusicLoginDialog
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.widget.RexWidgetStyle
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexGlassEnvironment
import com.rexmusic.app.ui.theme.RexLiquidGlassTokens
import com.rexmusic.app.ui.viewmodel.SettingsViewModel

private enum class SettingsPearlCategory {
    ONLINE_MODE,
    SPOTIFY_LOGIN,
    YOUTUBE_LOGIN,
    APPEARANCE,
    WIDGETS,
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
    val ytSwitchingAccountId by viewModel.youtubeSwitchingAccountId.collectAsStateWithLifecycle()
    val ytLimitNotice by viewModel.youtubeAccountLimitNotice.collectAsStateWithLifecycle()
    val pendingYtAuth by viewModel.pendingYouTubeAuth.collectAsStateWithLifecycle()
    val spotifyRelogin by viewModel.spotifyReloginNotice.collectAsStateWithLifecycle()
    val spotifyPlaylists by viewModel.spotifyPlaylists.collectAsStateWithLifecycle()
    val spotifyProgress by viewModel.spotifyImportProgress.collectAsStateWithLifecycle()
    val spotifyBanner by viewModel.spotifyBanner.collectAsStateWithLifecycle()
    var showYtLoginDialog by rememberSaveable { mutableStateOf(false) }
    var ytClearCookiesOnLogin by rememberSaveable { mutableStateOf(false) }
    var showYtAccountSwitcher by rememberSaveable { mutableStateOf(false) }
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
                    !viewModel.hasBuiltInSpotifyClientId && prefs.spotifyClientId.isBlank() ->
                        "Add your free Client ID to connect"
                    else -> "Client ID ready • Tap to sign in"
                },
                badge = when {
                    spotifyRelogin != null || spSession.needsReauth -> "Refresh"
                    spSession.isConnected -> if (prefs.activeOnlineSource == "SPOTIFY") "Primary" else spSession.productTier.displayLabel
                    !viewModel.hasBuiltInSpotifyClientId && prefs.spotifyClientId.isBlank() -> "Setup"
                    else -> "Sign In"
                },
                icon = Icons.Rounded.AccountCircle,
                tint = when {
                    spotifyRelogin != null || spSession.needsReauth -> RexColors.WarmAmber
                    spSession.isConnected -> RexColors.EmeraldGlow
                    !viewModel.hasBuiltInSpotifyClientId && prefs.spotifyClientId.isBlank() -> RexColors.WarmAmber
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
                        val amoledTag = if (prefs.amoledPureBlack && !env.isLightTheme) " • AMOLED" else ""
                        "Liquid Glass • ${prefs.themeColorMode.label}$amoledTag • $modeLabel"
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
                category = SettingsPearlCategory.WIDGETS,
                title = "Widgets",
                summary = buildString {
                    append(
                        when (prefs.widgetStyle) {
                            RexWidgetStyle.MATERIAL_3 -> "Material 3"
                            RexWidgetStyle.VINYL_STUDIO -> "Vinyl"
                        }
                    )
                    append(" • ")
                    append(prefs.widgetColorMode.label)
                    if (prefs.widgetAmoledPureBlack && prefs.widgetColorMode != RexThemeColorMode.LIGHT) {
                        append(" • AMOLED")
                    }
                },
                badge = when (prefs.widgetStyle) {
                    RexWidgetStyle.MATERIAL_3 -> "M3"
                    RexWidgetStyle.VINYL_STUDIO -> "Vinyl"
                },
                icon = Icons.Rounded.Widgets,
                tint = RexColors.EmeraldGlow
            ),
            SettingsPearlSpec(
                category = SettingsPearlCategory.PLAYBACK,
                title = "Playback & Folders",
                summary = buildString {
                    append(if (prefs.crossfadeSettings.crossfadeEnabled && prefs.crossfadeSettings.crossfadeDurationSec > 0f) {
                        "${"%.0f".format(prefs.crossfadeSettings.crossfadeDurationSec)}s Crossfade"
                    } else if (prefs.crossfadeSettings.gaplessEnabled) {
                        "Gapless"
                    } else {
                        "No overlap"
                    })
                    append(" • ")
                    append(if (prefs.killMusicOnExit) "Stop on exit" else "Background")
                    append(" • SAF & Quality")
                },
                badge = if (prefs.crossfadeSettings.crossfadeEnabled) "Crossfade" else "Audio",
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
                    tint = settingsCardTint(env, env.accentColor, legacyAlpha = 0.14f, glassWeight = 0.20f),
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
                    tint = settingsCardTint(
                        env = env,
                        accent = onlineAccent,
                        legacyAlpha = if (prefs.onlineModeEnabled) 0.22f else 0.12f,
                        glassWeight = if (prefs.onlineModeEnabled) 0.26f else 0.16f
                    ),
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
                        val toastTint = Color(0xFF0E162A).copy(
                            alpha = if (env.quality == LiquidGlassQuality.FULL_REFRACTION) {
                                RexLiquidGlassTokens.MODAL_TINT_QUALITY_ALPHA
                            } else {
                                RexLiquidGlassTokens.MODAL_TINT_PERFORMANCE_ALPHA
                            }
                        )
                        RexGlassCard(
                            shape = toastShape,
                            tint = toastTint,
                            contentPadding = PaddingValues(18.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .widthIn(max = 580.dp)
                                .heightIn(max = 580.dp)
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
                                            SettingsLinkRow(
                                                title = "Quality",
                                                subtitle = "${prefs.onlineStreamQuality.label} • Auto-fallback to Medium / Low",
                                                icon = Icons.Rounded.GraphicEq,
                                                onClick = { showQualityPickerDialog = true }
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

                                            Text(
                                                text = when (prefs.appThemeStyle) {
                                                    RexAppThemeStyle.MATERIAL_3 -> "Material 3 Appearance"
                                                    RexAppThemeStyle.VINYL_STUDIO -> "Vinyl Theme Appearance"
                                                    RexAppThemeStyle.LIQUID_GLASS -> "Appearance"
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
                                            if (prefs.appThemeStyle == RexAppThemeStyle.LIQUID_GLASS) {
                                                Text(
                                                    text = "Dark uses Deep Ocean (#071D2B) • Light uses Lavender Cloud (#F0EDFA)",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = RexColors.TextSecondary
                                                )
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
                                                subtitle = if (prefs.appThemeStyle == RexAppThemeStyle.LIQUID_GLASS) {
                                                    "Pure #000000 canvas in Dark mode (Deep Ocean when off)"
                                                } else {
                                                    "True #000000 pure-black canvas across Dark modes of all 3 themes"
                                                },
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

                                        SettingsPearlCategory.WIDGETS -> {
                                            var draftStyle by remember(activePearlName) { mutableStateOf(prefs.widgetStyle) }
                                            var draftColorMode by remember(activePearlName) { mutableStateOf(prefs.widgetColorMode) }
                                            var draftAmoled by remember(activePearlName) { mutableStateOf(prefs.widgetAmoledPureBlack) }
                                            var savedFeedback by remember(activePearlName) { mutableStateOf(false) }

                                            val hasUnsavedChanges = draftStyle != prefs.widgetStyle ||
                                                draftColorMode != prefs.widgetColorMode ||
                                                draftAmoled != prefs.widgetAmoledPureBlack

                                            Text(
                                                "Preset Style",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            RexWidgetStyle.entries.forEach { style ->
                                                val selected = draftStyle == style
                                                val presetTitle = when (style) {
                                                    RexWidgetStyle.MATERIAL_3 -> "Material 3 (Default)"
                                                    RexWidgetStyle.VINYL_STUDIO -> "Vinyl Turntable"
                                                }
                                                val presetSubtitle = when (style) {
                                                    RexWidgetStyle.MATERIAL_3 -> "Clean adaptive rounded cover-art card matching Auto Light/Dark"
                                                    RexWidgetStyle.VINYL_STUDIO -> "Exact player vinyl platter with real chrome tonearm & drop/lift animation"
                                                }
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(14.dp))
                                                        .background(
                                                            if (selected) env.accentColor.copy(alpha = 0.14f)
                                                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                                        )
                                                        .clickable {
                                                            draftStyle = style
                                                            savedFeedback = false
                                                        }
                                                        .padding(vertical = 10.dp, horizontal = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    RadioButton(
                                                        selected = selected,
                                                        onClick = {
                                                            draftStyle = style
                                                            savedFeedback = false
                                                        }
                                                    )
                                                    Spacer(Modifier.width(6.dp))
                                                    Column(Modifier.weight(1f)) {
                                                        Text(presetTitle, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                        Text(presetSubtitle, style = MaterialTheme.typography.bodySmall, color = RexColors.TextSecondary)
                                                    }
                                                }
                                            }

                                            Text(
                                                "Widget Appearance",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                                RexThemeColorMode.entries.forEachIndexed { idx, mode ->
                                                    SegmentedButton(
                                                        selected = draftColorMode == mode,
                                                        onClick = {
                                                            draftColorMode = mode
                                                            savedFeedback = false
                                                        },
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

                                            if (draftColorMode != RexThemeColorMode.LIGHT) {
                                                ToggleRow(
                                                    title = "AMOLED Pure Black",
                                                    subtitle = "Use true black backgrounds when widgets render in Dark mode",
                                                    checked = draftAmoled,
                                                    onCheckedChange = {
                                                        draftAmoled = it
                                                        savedFeedback = false
                                                    }
                                                )
                                            }

                                            Text(
                                                "Changes apply to both the 4×2 Hero and 2×1 Compact widgets together when you press Save. Android widgets don't support scrubbing the timeline directly — tap a widget to open the player.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = RexColors.TextSecondary
                                            )

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Button(
                                                    onClick = {
                                                        viewModel.saveWidgetPreset(
                                                            style = draftStyle,
                                                            colorMode = draftColorMode,
                                                            amoledPureBlack = draftAmoled
                                                        ) {
                                                            savedFeedback = true
                                                        }
                                                    },
                                                    enabled = hasUnsavedChanges,
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(if (hasUnsavedChanges) "Save & Apply" else "Saved")
                                                }
                                                if (savedFeedback && !hasUnsavedChanges) {
                                                    Text(
                                                        "Applied to both",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = RexColors.EmeraldGlow
                                                    )
                                                } else if (hasUnsavedChanges) {
                                                    Text(
                                                        "Unsaved",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = RexColors.WarmAmber
                                                    )
                                                }
                                            }
                                        }

                                        SettingsPearlCategory.PLAYBACK -> {
                                            val fade = prefs.crossfadeSettings
                                            ToggleRow(
                                                title = "Kill Music after app exit",
                                                subtitle = "Stops playback & removes notification when app closes",
                                                checked = prefs.killMusicOnExit,
                                                onCheckedChange = viewModel::setKillMusicOnExit
                                            )
                                            ToggleRow(
                                                title = "Gapless Playback",
                                                subtitle = "Seamless zero-silence transitions between tracks",
                                                checked = fade.gaplessEnabled
                                            ) {
                                                viewModel.updateCrossfadeSettings(fade.copy(gaplessEnabled = it))
                                            }
                                            ToggleRow(
                                                title = "Auto-Skip Silent Parts",
                                                subtitle = "Skip silent intros & outros with synced lyrics",
                                                checked = fade.autoSkipSilenceEnabled
                                            ) {
                                                viewModel.updateCrossfadeSettings(fade.copy(autoSkipSilenceEnabled = it))
                                            }
                                            ToggleRow(
                                                title = "Equal-Power Crossfade",
                                                subtitle = "Blend outgoing & incoming songs smoothly",
                                                checked = fade.crossfadeEnabled
                                            ) {
                                                viewModel.updateCrossfadeSettings(fade.copy(crossfadeEnabled = it))
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text("Crossfade Duration", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                                Text("${"%.1f".format(fade.crossfadeDurationSec)}s", style = MaterialTheme.typography.labelLarge, color = RexColors.EmeraldGlow)
                                            }
                                            RexLiquidSlider(
                                                value = fade.crossfadeDurationSec,
                                                onValueChange = { dur -> viewModel.updateCrossfadeSettings(fade.copy(crossfadeDurationSec = dur)) },
                                                valueRange = 0f..fade.maxCrossfadeDurationSec,
                                                activeColor = RexColors.EmeraldGlow,
                                                isOverlaySurface = false
                                            )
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
                                                if (prefs.spotifySession.isConnected) "Connected as ${prefs.spotifySession.displayName}" else "Set up with your free Spotify Client ID",
                                                Icons.Rounded.Sync
                                            ) {
                                                activePearlName = null
                                                onOpenSpotify()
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
                                            val spotifyDiag by viewModel.spotifyDiagnosticReport.collectAsStateWithLifecycle()
                                            val webReadiness by viewModel.spotifyWebPlaybackReadiness.collectAsStateWithLifecycle()
                                            LaunchedEffect(spSession.isConnected, spSession.productTier) {
                                                viewModel.refreshSpotifyPlaybackReadiness(
                                                    isPremium = spSession.productTier == com.rexmusic.app.domain.model.SpotifyAccountTier.PREMIUM,
                                                    isTierUnknown = spSession.productTier == com.rexmusic.app.domain.model.SpotifyAccountTier.UNKNOWN
                                                )
                                            }

                                            SpotifyConnectCard(
                                                session = spSession,
                                                savedClientId = prefs.spotifyClientId,
                                                hasBuiltInClientId = viewModel.hasBuiltInSpotifyClientId,
                                                reloginNotice = spotifyRelogin,
                                                isSyncing = spotifyProgress.isImporting,
                                                syncStatusText = spotifyProgress.statusText,
                                                playlistCount = spotifyPlaylists.size,
                                                diagnosticReport = spotifyDiag,
                                                webPlaybackSummary = webReadiness.summary,
                                                statusMessage = spotifyBanner,
                                                onConnect = { id -> viewModel.connectSpotify(context, id) },
                                                onSaveClientId = viewModel::saveSpotifyClientId,
                                                onSync = viewModel::syncSpotifyLibrary,
                                                onDisconnect = viewModel::disconnectSpotify,
                                                onVerifyConnection = viewModel::runSpotifyConnectionCheck,
                                                onSwitchToYouTubeMusic = {
                                                    viewModel.setActiveOnlineSource("YOUTUBE_MUSIC")
                                                }
                                            )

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
                                            val savedAccounts = prefs.youtubeSavedAccounts
                                            val activeAccountId = prefs.youtubeActiveAccountId
                                            val maxAccounts = com.rexmusic.app.data.youtube.YouTubeAccountVaultEngine.MAX_ACCOUNTS
                                            val isAtAccountLimit = savedAccounts.size >= maxAccounts

                                            RexGlassCard(
                                                tint = if (ytSession.isConnected) {
                                                    settingsCardTint(env, RexColors.EmeraldGlow, legacyAlpha = 0.14f, glassWeight = 0.20f)
                                                } else {
                                                    settingsCardTint(env, RexColors.CrimsonRose, legacyAlpha = 0.12f, glassWeight = 0.18f)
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
                                                            "Sign in through a browser Google session to save up to 5 isolated accounts and fetch your YouTube Music Liked Songs and playlists directly into Downloads -> YouTube Music.",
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
                                                                    else -> "Verified • ${savedAccounts.size.coerceAtLeast(1)}/$maxAccounts accounts"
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
                                                                    viewModel.clearYouTubeAccountLimitNotice()
                                                                    showYtAccountSwitcher = !showYtAccountSwitcher
                                                                },
                                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                                            ) {
                                                                Text("Switch", maxLines = 1)
                                                                Spacer(Modifier.width(4.dp))
                                                                Icon(
                                                                    imageVector = if (showYtAccountSwitcher) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                                                    contentDescription = null,
                                                                    modifier = Modifier.size(16.dp)
                                                                )
                                                            }
                                                            OutlinedButton(
                                                                onClick = {
                                                                    showYtAccountSwitcher = false
                                                                    viewModel.disconnectYouTubeAccount()
                                                                },
                                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                                            ) {
                                                                Text("Sign Out", color = RexColors.CrimsonRose, maxLines = 1)
                                                            }
                                                        }
                                                    }
                                                }
                                            }

                                            // Expandable Multi-Account Switcher Card (up to 5 isolated Google accounts)
                                            AnimatedVisibility(
                                                visible = ytSession.isConnected && showYtAccountSwitcher,
                                                enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
                                                exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(animationSpec = tween(140))
                                            ) {
                                                RexGlassCard(
                                                    tint = settingsCardTint(
                                                        env,
                                                        if (isAtAccountLimit) RexColors.WarmAmber else RexColors.IceCyan,
                                                        legacyAlpha = 0.12f,
                                                        glassWeight = 0.18f
                                                    ),
                                                    contentPadding = PaddingValues(14.dp)
                                                ) {
                                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                "Saved Google Accounts",
                                                                style = MaterialTheme.typography.titleSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = RexColors.TextPrimary
                                                            )
                                                            val countTint = if (isAtAccountLimit) RexColors.WarmAmber else RexColors.EmeraldGlow
                                                            Box(
                                                                modifier = Modifier
                                                                    .clip(RoundedCornerShape(999.dp))
                                                                    .background(countTint.copy(alpha = 0.18f))
                                                                    .padding(horizontal = 10.dp, vertical = 3.dp)
                                                            ) {
                                                                Text(
                                                                    text = "${savedAccounts.size} / $maxAccounts",
                                                                    style = MaterialTheme.typography.labelSmall,
                                                                    fontWeight = FontWeight.Bold,
                                                                    color = countTint
                                                                )
                                                            }
                                                        }

                                                        savedAccounts.forEach { summary ->
                                                            val acct = summary.session
                                                            val isActiveAcct = summary.accountId == activeAccountId
                                                            val isBusyAcct = ytSwitchingAccountId == summary.accountId
                                                            val acctNeedsAuth = acct.needsReauth || !acct.isVerified
                                                            val avatarTint = when {
                                                                acctNeedsAuth -> RexColors.WarmAmber
                                                                isActiveAcct -> RexColors.EmeraldGlow
                                                                else -> RexColors.TextSecondary
                                                            }

                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clip(RoundedCornerShape(14.dp))
                                                                    .background(
                                                                        if (isActiveAcct) RexColors.EmeraldGlow.copy(alpha = 0.12f)
                                                                        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f)
                                                                    )
                                                                    .clickable(enabled = !isActiveAcct && ytSwitchingAccountId == null) {
                                                                        viewModel.switchYouTubeAccount(summary.accountId) {
                                                                            showYtAccountSwitcher = false
                                                                        }
                                                                    }
                                                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                                            ) {
                                                                Box(
                                                                    modifier = Modifier
                                                                        .size(34.dp)
                                                                        .clip(CircleShape)
                                                                        .background(avatarTint.copy(alpha = 0.20f)),
                                                                    contentAlignment = Alignment.Center
                                                                ) {
                                                                    Text(
                                                                        text = acct.displayName.take(1).uppercase().ifBlank { "G" },
                                                                        style = MaterialTheme.typography.labelLarge,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = avatarTint
                                                                    )
                                                                }
                                                                Column(modifier = Modifier.weight(1f)) {
                                                                    Text(
                                                                        text = acct.displayName.ifBlank { "Google Account" },
                                                                        style = MaterialTheme.typography.bodyMedium,
                                                                        fontWeight = if (isActiveAcct) FontWeight.SemiBold else FontWeight.Medium,
                                                                        color = RexColors.TextPrimary,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                    Text(
                                                                        text = when {
                                                                            acctNeedsAuth -> "Expired • Reconnect needed"
                                                                            isActiveAcct -> acct.handleOrEmail.ifBlank { "Active session" } + " • Active"
                                                                            else -> acct.handleOrEmail.ifBlank { "Saved session" }
                                                                        },
                                                                        style = MaterialTheme.typography.bodySmall,
                                                                        color = if (acctNeedsAuth) RexColors.WarmAmber else RexColors.TextSecondary,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }
                                                                if (isBusyAcct) {
                                                                    androidx.compose.material3.CircularProgressIndicator(
                                                                        modifier = Modifier.size(18.dp),
                                                                        strokeWidth = 2.dp
                                                                    )
                                                                } else if (isActiveAcct) {
                                                                    Icon(
                                                                        imageVector = Icons.Rounded.CheckCircle,
                                                                        contentDescription = "Active",
                                                                        tint = RexColors.EmeraldGlow,
                                                                        modifier = Modifier.size(18.dp)
                                                                    )
                                                                } else {
                                                                    TextButton(
                                                                        onClick = {
                                                                            viewModel.switchYouTubeAccount(summary.accountId) {
                                                                                showYtAccountSwitcher = false
                                                                            }
                                                                        },
                                                                        enabled = ytSwitchingAccountId == null,
                                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                                    ) {
                                                                        Text("Use", maxLines = 1)
                                                                    }
                                                                }
                                                                OutlinedButton(
                                                                    onClick = { viewModel.signOutYouTubeAccount(summary.accountId) },
                                                                    enabled = ytSwitchingAccountId == null,
                                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                                                ) {
                                                                    Icon(
                                                                        imageVector = Icons.Rounded.Logout,
                                                                        contentDescription = "Sign out account",
                                                                        tint = RexColors.CrimsonRose,
                                                                        modifier = Modifier.size(14.dp)
                                                                    )
                                                                    Spacer(Modifier.width(4.dp))
                                                                    Text(
                                                                        "Sign Out",
                                                                        color = RexColors.CrimsonRose,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        maxLines = 1
                                                                    )
                                                                }
                                                            }
                                                        }

                                                        if (isAtAccountLimit || !ytLimitNotice.isNullOrBlank()) {
                                                            Text(
                                                                text = ytLimitNotice
                                                                    ?: com.rexmusic.app.data.youtube.YouTubeAccountVaultEngine.LIMIT_REACHED_MESSAGE,
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = RexColors.WarmAmber
                                                            )
                                                        }

                                                        RexLiquidButton(
                                                            onClick = {
                                                                if (isAtAccountLimit) {
                                                                    viewModel.startYouTubeAuthSession(
                                                                        clearCookies = true,
                                                                        isAddingNewAccount = true
                                                                    )
                                                                } else {
                                                                    ytClearCookiesOnLogin = true
                                                                    viewModel.startYouTubeAuthSession(
                                                                        clearCookies = true,
                                                                        isAddingNewAccount = true
                                                                    )
                                                                    showYtLoginDialog = true
                                                                }
                                                            },
                                                            tint = if (isAtAccountLimit) RexColors.WarmAmber else RexColors.EmeraldGlow,
                                                            modifier = Modifier.fillMaxWidth()
                                                        ) {
                                                            Icon(Icons.Rounded.PersonAdd, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                                            Spacer(Modifier.width(8.dp))
                                                            Text(
                                                                text = if (isAtAccountLimit) "Limit Reached (5/5)" else "Add Another Google Account",
                                                                color = Color.White,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = 1
                                                            )
                                                        }

                                                        Text(
                                                            "Each account runs in its own isolated YouTube Music session. Switching automatically clears the previous account's playlists, feed, and stream cache.",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            color = RexColors.TextSecondary
                                                        )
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

                                            ToggleRow(
                                                title = "Share Listening Activity with Google",
                                                subtitle = "Reports online plays to YouTube Music for better Home & Radio recommendations",
                                                checked = prefs.shareListeningActivity,
                                                onCheckedChange = viewModel::setShareListeningActivity
                                            )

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
                                                    settingsCardTint(env, RexColors.EmeraldGlow, legacyAlpha = 0.16f, glassWeight = 0.22f)
                                                } else {
                                                    settingsCardTint(env, RexColors.IceCyan, legacyAlpha = 0.12f, glassWeight = 0.16f)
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
                                                val dlStatus = updateState.downloadStatus
                                                val isDownloading = dlStatus == com.rexmusic.app.domain.model.ApkDownloadStatus.DOWNLOADING
                                                val isVerifying = dlStatus == com.rexmusic.app.domain.model.ApkDownloadStatus.VERIFYING
                                                val isReady = dlStatus == com.rexmusic.app.domain.model.ApkDownloadStatus.READY_TO_INSTALL
                                                val needsInstallPerm = dlStatus == com.rexmusic.app.domain.model.ApkDownloadStatus.INSTALL_PERMISSION_REQUIRED

                                                if (isDownloading || isVerifying) {
                                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        if (updateState.totalBytes > 0L && !isVerifying) {
                                                            androidx.compose.material3.LinearProgressIndicator(
                                                                progress = { updateState.downloadProgress.coerceIn(0f, 1f) },
                                                                modifier = Modifier.fillMaxWidth()
                                                            )
                                                            Text(
                                                                text = "Downloading ${AppUpdateVersionComparator.formatBytes(updateState.downloadedBytes)} / ${AppUpdateVersionComparator.formatBytes(updateState.totalBytes)} (${(updateState.downloadProgress * 100f).toInt()}%)",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = RexColors.IceCyan
                                                            )
                                                        } else {
                                                            androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                                            Text(
                                                                text = if (isVerifying) "Verifying APK SHA-256 integrity..." else "Preparing in-app download...",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = RexColors.IceCyan
                                                            )
                                                        }
                                                    }
                                                }

                                                updateState.downloadError?.let { dlErr ->
                                                    Text(
                                                        text = dlErr,
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = if (needsInstallPerm) RexColors.WarmAmber else RexColors.CrimsonRose
                                                    )
                                                }

                                                if (isReady && updateState.downloadError.isNullOrBlank()) {
                                                    Text(
                                                        text = "Verified APK downloaded — ready to install.",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = RexColors.EmeraldGlow
                                                    )
                                                }

                                                RexLiquidButton(
                                                    onClick = {
                                                        when {
                                                            isDownloading || isVerifying -> viewModel.cancelInAppAppUpdate()
                                                            isReady || needsInstallPerm -> viewModel.installDownloadedAppUpdate(context)
                                                            else -> viewModel.startInAppAppUpdate(context)
                                                        }
                                                    },
                                                    tint = if (isDownloading || isVerifying) RexColors.CrimsonRose else RexColors.EmeraldGlow,
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Icon(Icons.Rounded.Download, null, tint = Color.White, modifier = Modifier.size(18.dp))
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(
                                                        text = when {
                                                            isDownloading || isVerifying -> "Cancel Download"
                                                            isReady -> "Install v${updateState.latestVersionName ?: "Latest"} Now"
                                                            needsInstallPerm -> "Allow Unknown Apps & Install"
                                                            dlStatus == com.rexmusic.app.domain.model.ApkDownloadStatus.ERROR -> "Retry In-App Download"
                                                            else -> "Download & Install v${updateState.latestVersionName ?: "Latest"}"
                                                        },
                                                        color = Color.White,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1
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

                                            val updateNotifPermLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
                                                contract = androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
                                            ) { granted ->
                                                viewModel.setUpdateNotificationsEnabled(granted)
                                            }

                                            ToggleRow(
                                                title = "Update Notifications",
                                                subtitle = "Checks in the background when connected and notifies you whenever a newer APK is live — even if the app isn't open",
                                                checked = prefs.updateNotificationsEnabled,
                                                onCheckedChange = { enabled ->
                                                    if (enabled && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                                                        androidx.core.content.ContextCompat.checkSelfPermission(
                                                            context,
                                                            android.Manifest.permission.POST_NOTIFICATIONS
                                                        ) != android.content.pm.PackageManager.PERMISSION_GRANTED
                                                    ) {
                                                        updateNotifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                                                    } else {
                                                        viewModel.setUpdateNotificationsEnabled(enabled)
                                                    }
                                                }
                                            )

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
                                                    "• Architectural References: YumaPlayer (GPL-3.0) and JamesDSPManager (GPL-2.0). RexMusic's DSP & Dual-Deck Crossfade engines are clean-room original implementations avoiding GPL-2.0/GPL-3.0 conflicts.\n\n" +
                                                    "Home Screen Widget References (clean-room native RemoteViews; no Glance dep bundled, zero GPL code copied):\n" +
                                                    "• androidx/androidx (glance-appwidget ref.) & android/platform-samples: Apache-2.0\n" +
                                                    "• RetroMusicPlayer/RetroMusicPlayer: GPL-3.0 (design inspiration)\n" +
                                                    "• OxygenCobalt/Auxio: GPL-3.0 (design inspiration)\n" +
                                                    "• PixelPlayerHQ/PixelPlayer: GPL-3.0 (design inspiration)\n" +
                                                    "• FoedusProgramme/Gramophone: GPL-3.0 (design inspiration)\n" +
                                                    "• Liquid Glass widget aesthetic also inspired by Kyant0/AndroidLiquidGlass & chrisbanes/haze: Apache-2.0",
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

private fun settingsCardTint(
    env: RexGlassEnvironment,
    accent: Color,
    legacyAlpha: Float,
    glassWeight: Float
): Color = if (env.isLiquidGlass) {
    when {
        env.isLightTheme -> accent.copy(alpha = glassWeight * 0.42f).compositeOver(RexColors.LavenderCloudSurface).copy(alpha = 0.68f)
        env.amoledPureBlack -> accent.copy(alpha = glassWeight).compositeOver(Color(0xFF080C12)).copy(alpha = 0.60f)
        else -> accent.copy(alpha = glassWeight).compositeOver(RexColors.DeepOceanMid).copy(alpha = 0.56f)
    }
} else {
    accent.copy(alpha = legacyAlpha)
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
        tint = settingsCardTint(
            env = env,
            accent = spec.tint,
            legacyAlpha = if (isActive) 0.24f else 0.10f,
            glassWeight = if (isActive) 0.26f else 0.14f
        ),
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
