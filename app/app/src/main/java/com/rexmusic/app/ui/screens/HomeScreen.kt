package com.rexmusic.app.ui.screens

import android.content.res.Configuration
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kyant.shapes.Capsule
import com.rexmusic.app.R
import com.rexmusic.app.domain.model.Playlist
import com.rexmusic.app.domain.model.Track
import com.rexmusic.app.ui.components.DeviceFolderCollectionCoverArt
import com.rexmusic.app.ui.components.OnlineCatalogCardTile
import com.rexmusic.app.ui.components.OnlineCatalogTrackRow
import com.rexmusic.app.ui.components.PrefetchVisibleSpotifyTracksEffect
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.TrackRowItem
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.AudioLabViewModel
import com.rexmusic.app.ui.viewmodel.LibraryViewModel
import com.rexmusic.app.ui.viewmodel.OnlineMusicViewModel
import com.rexmusic.app.ui.viewmodel.PlaybackViewModel

@Composable
fun HomeScreen(
    playbackViewModel: PlaybackViewModel,
    libraryViewModel: LibraryViewModel,
    onlineMusicViewModel: OnlineMusicViewModel,
    audioLabViewModel: AudioLabViewModel,
    scrollToTopTrigger: Int = 0,
    onOpenSearch: () -> Unit,
    onOpenFolders: () -> Unit,
    onOpenAudioLab: () -> Unit,
    onOpenDeviceProfiles: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenDeviceFolderPlaylist: () -> Unit = {},
    onNavigateLibraryPending: () -> Unit = {},
    onSwitchToYouTubeMusic: () -> Unit = {}
) {
    val env = LocalRexGlassEnv.current
    val allTracks by libraryViewModel.sortedTracks.collectAsStateWithLifecycle()
    val recentlyAdded by libraryViewModel.recentlyAdded.collectAsStateWithLifecycle()
    val recentlyPlayed by libraryViewModel.recentlyPlayed.collectAsStateWithLifecycle()
    val favorites by libraryViewModel.favorites.collectAsStateWithLifecycle()
    val playlists by libraryViewModel.playlists.collectAsStateWithLifecycle()
    val folders by libraryViewModel.folders.collectAsStateWithLifecycle()
    val playbackState by playbackViewModel.uiState.collectAsStateWithLifecycle()
    val selectedGenres by libraryViewModel.selectedGenres.collectAsStateWithLifecycle()
    val activeDevice by audioLabViewModel.activeDevice.collectAsStateWithLifecycle()
    val activeProfile by audioLabViewModel.activeProfile.collectAsStateWithLifecycle()

    val onlineModeEnabled by onlineMusicViewModel.onlineModeEnabled.collectAsStateWithLifecycle()
    val activeOnlineSource by onlineMusicViewModel.activeOnlineSource.collectAsStateWithLifecycle()
    val spotifySession by onlineMusicViewModel.spotifySession.collectAsStateWithLifecycle()
    val onlineFeed by onlineMusicViewModel.homeFeed.collectAsStateWithLifecycle()
    val isLoadingOnlineHome by onlineMusicViewModel.isLoadingHome.collectAsStateWithLifecycle()
    val onlineHomeError by onlineMusicViewModel.homeError.collectAsStateWithLifecycle()
    val ytSession by onlineMusicViewModel.youtubeSession.collectAsStateWithLifecycle()
    val likedVideoIds by onlineMusicViewModel.likedVideoIds.collectAsStateWithLifecycle()
    val spotifyImportProgress by onlineMusicViewModel.spotifyImportProgress.collectAsStateWithLifecycle()
    val ytImportProgress by onlineMusicViewModel.ytImportProgress.collectAsStateWithLifecycle()
    val spotifyCooldownUntilMs by onlineMusicViewModel.spotifyCooldownUntilMs.collectAsStateWithLifecycle()
    var spotifyCooldownSec by androidx.compose.runtime.remember(spotifyCooldownUntilMs) {
        mutableIntStateOf(
            if (spotifyCooldownUntilMs > 0L) {
                com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.activeCooldownSeconds()
            } else 0
        )
    }
    LaunchedEffect(spotifyCooldownUntilMs) {
        if (spotifyCooldownUntilMs <= 0L) {
            spotifyCooldownSec = 0
            return@LaunchedEffect
        }
        while (true) {
            val rem = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.activeCooldownSeconds()
            spotifyCooldownSec = rem
            if (rem <= 0) break
            kotlinx.coroutines.delay(if (rem > 120) 15_000L else 1_000L)
        }
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE &&
        LocalConfiguration.current.screenWidthDp >= 540
    val spotifyPlaylists = remember(playlists) { playlists.filter { it.isSpotifySynced }.distinctBy { it.id } }
    val uniqueRecentAdded = remember(recentlyAdded) { recentlyAdded.distinctBy { it.id }.take(15) }
    val uniqueRecentPlayed = remember(recentlyPlayed) { recentlyPlayed.distinctBy { it.id }.take(12) }
    val uniqueAllTracks = remember(allTracks) { allTracks.distinctBy { it.id } }
    val mixTracks = remember(uniqueAllTracks, favorites) {
        val base = favorites.ifEmpty { uniqueAllTracks }
        base.sortedByDescending { (it.playCount * 2) + (if (it.isFavorite) 5 else 0) }
    }

    val listState = rememberLazyListState()
    val homeHistoryPrefetchTracks = remember(onlineModeEnabled, activeOnlineSource, onlineFeed.historyTracks) {
        if (onlineModeEnabled && activeOnlineSource == "SPOTIFY") onlineFeed.historyTracks.take(10) else emptyList()
    }
    PrefetchVisibleSpotifyTracksEffect(
        tracks = homeHistoryPrefetchTracks,
        listState = listState,
        keyForIndex = { idx, tr -> "oh_${tr.videoId}_$idx" },
        scopeKey = "home_spotify_history",
        onPrefetch = { visible, scope -> onlineMusicViewModel.prefetchVisibleSpotifyTracks(visible, scope) }
    )
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(onlineModeEnabled, activeOnlineSource) {
        if (onlineModeEnabled && activeOnlineSource == "SPOTIFY") {
            onlineMusicViewModel.refreshSpotifyHomeIfStale()
        }
    }
    DisposableEffect(lifecycleOwner, onlineModeEnabled, activeOnlineSource) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && onlineModeEnabled && activeOnlineSource == "SPOTIFY") {
                onlineMusicViewModel.refreshSpotifyHomeIfStale()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var lastHandledScrollTrigger by rememberSaveable { mutableIntStateOf(scrollToTopTrigger) }
    LaunchedEffect(scrollToTopTrigger) {
        if (scrollToTopTrigger > lastHandledScrollTrigger) {
            lastHandledScrollTrigger = scrollToTopTrigger
            listState.animateScrollToItem(0)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = if (isLandscape) 96.dp else 180.dp
        ),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painter = painterResource(R.drawable.rex_brand_logo),
                        contentDescription = "RexMusic",
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "RexMusic",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            color = RexColors.TextPrimary
                        )
                        Text(
                            text = if (onlineModeEnabled) {
                                buildString {
                                    if (activeOnlineSource == "SPOTIFY") {
                                        append("Spotify Mode")
                                        if (spotifySession.isConnected && spotifySession.displayName.isNotBlank()) {
                                            append(" • ${spotifySession.displayName}")
                                        }
                                    } else {
                                        append("Online Mode")
                                        if (ytSession.isConnected && ytSession.displayName.isNotBlank()) {
                                            append(" • ${ytSession.displayName}")
                                        } else {
                                            append(" • ${activeDevice.displayName}")
                                        }
                                    }
                                }
                            } else {
                                "${uniqueAllTracks.size} tracks • ${activeDevice.displayName}"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onlineModeEnabled) {
                        IconButton(onClick = { onlineMusicViewModel.refreshOnlineHome(forceRefresh = true) }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Online Feed", tint = RexColors.IceCyan)
                        }
                    }
                    IconButton(onClick = onOpenSearch) {
                        Icon(Icons.Rounded.Search, contentDescription = "Search", tint = RexColors.TextPrimary)
                    }
                }
            }
        }

        // Prominent Search Bar right above Audio Lab / Online Mix / Devices pills
        item(key = "home_top_search_bar") {
            val searchPlaceholder = when {
                onlineModeEnabled && activeOnlineSource == "SPOTIFY" ->
                    "Search Spotify, artists, albums..."
                onlineModeEnabled ->
                    "Search YouTube Music, songs, artists..."
                else ->
                    "Search songs, artists, albums..."
            }
            RexGlassCard(
                tint = homeCardTint(env, env.accentColor, legacyAlpha = 0.10f, glassWeight = 0.16f),
                shape = RoundedCornerShape(999.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                onClick = onOpenSearch
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "Search",
                        tint = RexColors.TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = searchPlaceholder,
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Unified Top 3 Linear Pill Shortcuts (Audio Lab • Smart Mix / Online Radio • Devices)
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HomeQuickPill(
                    title = "Audio Lab",
                    subtitle = "Equalizer",
                    icon = Icons.Rounded.Equalizer,
                    accent = RexColors.EmeraldGlow,
                    onClick = onOpenAudioLab,
                    modifier = Modifier.weight(1f)
                )
                HomeQuickPill(
                    title = if (onlineModeEnabled) {
                        if (activeOnlineSource == "SPOTIFY") "Spotify Mix" else "Online Mix"
                    } else "Smart Mix",
                    subtitle = if (onlineModeEnabled) {
                        if (activeOnlineSource == "SPOTIFY") "Spotify" else "YT Radio"
                    } else if (mixTracks.isNotEmpty()) {
                        "${mixTracks.size} tracks"
                    } else "Shuffle",
                    icon = Icons.Rounded.Shuffle,
                    accent = env.accentColor,
                    onClick = {
                        if (onlineModeEnabled) {
                            onlineMusicViewModel.startOnlineRadioMix()
                        } else if (mixTracks.isNotEmpty()) {
                            playbackViewModel.playTracks(mixTracks.shuffled(), 0)
                        } else {
                            onOpenFolders()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )
                HomeQuickPill(
                    title = "Devices",
                    subtitle = activeDevice.displayName,
                    icon = Icons.Rounded.Headphones,
                    accent = RexColors.IceCyan,
                    onClick = onOpenDeviceProfiles,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        if (onlineModeEnabled) {
            val needsSourceSignIn = if (activeOnlineSource == "SPOTIFY") {
                !spotifySession.isConnected
            } else {
                !ytSession.isConnected
            }
            if (needsSourceSignIn) {
                item(key = "online_home_signin_banner") {
                    val signInAccent = if (activeOnlineSource == "SPOTIFY") RexColors.EmeraldGlow else RexColors.IceCyan
                    RexGlassCard(
                        tint = homeCardTint(env, signInAccent, legacyAlpha = 0.14f, glassWeight = 0.20f),
                        contentPadding = PaddingValues(14.dp),
                        onClick = onOpenSettings
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(
                                Icons.Rounded.Cloud,
                                null,
                                tint = if (activeOnlineSource == "SPOTIFY") RexColors.EmeraldGlow else RexColors.IceCyan,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (activeOnlineSource == "SPOTIFY") "Connect Your Spotify Account" else "Personalize Your Online Feed",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = RexColors.TextPrimary
                                )
                                Text(
                                    if (activeOnlineSource == "SPOTIFY") {
                                        "Open Settings → Spotify Account to sign in and sync your playlists and Liked Songs."
                                    } else {
                                        "Sign in with Google in Settings → YouTube Login to load your personal Home, History & playlists."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RexColors.TextSecondary
                                )
                            }
                        }
                    }
                }
            }

            if (uniqueAllTracks.isNotEmpty()) {
                item(key = "online_home_pinned_device_folder") {
                    RexGlassCard(
                        tint = homeCardTint(env, RexColors.ElectricBlue, legacyAlpha = 0.14f, glassWeight = 0.20f),
                        contentPadding = PaddingValues(12.dp),
                        onClick = onOpenDeviceFolderPlaylist
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DeviceFolderCollectionCoverArt(size = 50.dp, cornerRadius = 12.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "Device Music (Folders)",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = RexColors.TextPrimary
                                )
                                Text(
                                    text = "${uniqueAllTracks.size} local tracks • Unified & pinned in Library",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RexColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(onClick = { playbackViewModel.playTracks(uniqueAllTracks, 0) }) {
                                Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(2.dp))
                                Text("Play")
                            }
                        }
                    }
                }
            }

            val activeSyncing = if (activeOnlineSource == "SPOTIFY") {
                spotifyImportProgress.isImporting
            } else {
                ytImportProgress.isSyncing
            }
            if (activeSyncing || isLoadingOnlineHome) {
                if (activeSyncing || (onlineFeed.shelves.isEmpty() && onlineFeed.exploreShelves.isEmpty())) {
                item(key = "online_home_loading") {
                    val isSp = activeOnlineSource == "SPOTIFY"
                    val completed = if (isSp) spotifyImportProgress.completedPlaylists else ytImportProgress.completedPlaylists
                    val total = if (isSp) spotifyImportProgress.totalPlaylists else ytImportProgress.totalPlaylists
                    val fetched = if (isSp) spotifyImportProgress.totalTracksFetched else ytImportProgress.totalTracksFetched
                    val progressFraction = if (activeSyncing && total > 0) (completed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else null
                    val accent = if (isSp) RexColors.EmeraldGlow else env.accentColor
                    val headline = when {
                        activeSyncing && isSp -> "Syncing Spotify Library..."
                        activeSyncing -> "Syncing YouTube Music Library..."
                        isSp -> "Loading Spotify Home & Highlights..."
                        else -> "Loading YouTube Music Home & Explore..."
                    }
                    val detailLine = when {
                        activeSyncing && isSp -> spotifyImportProgress.statusText.ifBlank {
                            if (total > 0) "$completed / $total playlists • $fetched tracks" else "Connecting to Spotify..."
                        }
                        activeSyncing -> ytImportProgress.statusText.ifBlank {
                            if (total > 0) "$completed / $total playlists • $fetched tracks" else "Fetching playlists..."
                        }
                        isSp -> "Fetching Recently Played, Top Tracks & Wrapped highlights"
                        else -> "Fetching Listen Again, mixes & new releases"
                    }
                    RexGlassCard(
                        tint = homeCardTint(env, accent, legacyAlpha = 0.14f, glassWeight = 0.20f),
                        contentPadding = PaddingValues(16.dp)
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(headline, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = RexColors.TextPrimary)
                                if (progressFraction != null) {
                                    Text("${(progressFraction * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = accent)
                                }
                            }
                            if (progressFraction != null) {
                                LinearProgressIndicator(
                                    progress = { progressFraction },
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                                    color = accent,
                                    trackColor = RexColors.TextSecondary.copy(alpha = 0.2f)
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                                    color = accent,
                                    trackColor = RexColors.TextSecondary.copy(alpha = 0.2f)
                                )
                            }
                            Text(detailLine, style = MaterialTheme.typography.bodySmall, color = RexColors.TextSecondary)
                        }
                    }
                }
                } else {
                    item(key = "online_home_refreshing_bar") {
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(50)),
                            color = if (activeOnlineSource == "SPOTIFY") RexColors.EmeraldGlow else env.accentColor,
                            trackColor = RexColors.TextSecondary.copy(alpha = 0.16f)
                        )
                    }
                }
            }

            if (activeOnlineSource == "SPOTIFY" && spotifySession.isConnected && !spotifyImportProgress.isImporting && !isLoadingOnlineHome && onlineFeed.shelves.isEmpty() && onlineFeed.historyTracks.isEmpty() && onlineHomeError.isNullOrBlank()) {
                item(key = "spotify_empty_sync_cta") {
                    RexGlassCard(tint = homeCardTint(env, RexColors.EmeraldGlow, legacyAlpha = 0.14f, glassWeight = 0.20f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Your Spotify feed is ready to sync", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                            Text(
                                "Tap Sync Now to fetch your playlists, Liked Songs, Top Tracks, Saved Albums, and Followed Artists. If you upgraded from v1.0.23, reconnect once in Settings → Spotify Account for Wrapped & Followed Artist access.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                            Button(
                                onClick = { onlineMusicViewModel.syncSpotifyLibrary() },
                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                            ) {
                                Text("Sync Spotify Library", color = Color.Black, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            if (activeOnlineSource == "SPOTIFY" && spotifyCooldownSec > 0) {
                item(key = "spotify_cooldown_banner") {
                    val waitLabel = com.rexmusic.app.data.spotify.SpotifyRateLimitInterceptor.formatDuration(spotifyCooldownSec)
                    RexGlassCard(tint = homeCardTint(env, RexColors.WarmAmber, legacyAlpha = 0.16f, glassWeight = 0.20f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "Spotify Sync Temporarily Paused (~$waitLabel)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.TextPrimary
                            )
                            Text(
                                "This pause comes from Spotify's rate limit, not RexMusic. Keep using Spotify normally — search automatically falls back to Deezer, and your likes & playlist edits are cached locally to sync in small batches in the background once the limit lifts.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                            OutlinedButton(onClick = onSwitchToYouTubeMusic) {
                                Text("Optional: Switch to YouTube Music", maxLines = 1)
                            }
                        }
                    }
                }
            }

            if (!onlineHomeError.isNullOrBlank() && !(activeOnlineSource == "SPOTIFY" && spotifyCooldownSec > 0)) {
                item(key = "online_home_error") {
                    RexGlassCard(tint = homeCardTint(env, RexColors.CrimsonRose, legacyAlpha = 0.16f, glassWeight = 0.22f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Unable to load Online Home", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                            Text(onlineHomeError.orEmpty(), style = MaterialTheme.typography.bodySmall, color = RexColors.TextSecondary)
                            Button(
                                onClick = { onlineMusicViewModel.refreshOnlineHome(forceRefresh = true) },
                                colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                            ) {
                                Text("Retry", color = Color.White)
                            }
                        }
                    }
                }
            }

            if (onlineFeed.isAuthenticatedFeed && onlineFeed.historyTracks.isNotEmpty()) {
                item(key = "online_history_hdr") {
                    SectionHeader(
                        title = if (activeOnlineSource == "SPOTIFY") "Recently Played & Top Picks" else "Listen Again (YT History)",
                        actionText = "Play All"
                    ) {
                        onlineMusicViewModel.playCatalogTracks(onlineFeed.historyTracks, 0)
                    }
                }
                itemsIndexed(onlineFeed.historyTracks.take(10), key = { idx, tr -> "oh_${tr.videoId}_$idx" }) { idx, tr ->
                    OnlineCatalogTrackRow(
                        track = tr,
                        isCurrent = playbackState.currentTrack?.matchesCatalogVideoId(tr.videoId) == true,
                        onClick = { onlineMusicViewModel.playCatalogTracks(onlineFeed.historyTracks, idx) },
                        onPlayNext = { onlineMusicViewModel.enqueueNext(tr) },
                        onAddToQueue = { onlineMusicViewModel.addToQueue(tr) },
                        onDownload = { onlineMusicViewModel.downloadCatalogTrack(tr) },
                        onOpenArtist = tr.artistBrowseId?.let { art ->
                            { onlineMusicViewModel.openArtistDetail(art, fallbackArtworkUrl = tr.artworkUrl, artistNameHint = tr.artist) }
                        } ?: {
                            onlineMusicViewModel.openArtistByName(tr.artist, fallbackArtworkUrl = tr.artworkUrl)
                        },
                        onOpenAlbum = tr.albumBrowseId?.let { alb -> { onlineMusicViewModel.openAlbumDetail(alb) } },
                        isLiked = tr.videoId in likedVideoIds,
                        onToggleLike = { onlineMusicViewModel.toggleOnlineTrackFavorite(tr) }
                    )
                }
            }

            items(onlineFeed.shelves, key = { it.id }) { shelf ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = shelf.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = RexColors.TextPrimary
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(
                            shelf.items,
                            key = { idx, card -> "${shelf.id}_${idx}_${card.videoId ?: card.browseId ?: card.title}" }
                        ) { _, card ->
                            OnlineCatalogCardTile(
                                card = card,
                                onClick = { onlineMusicViewModel.openCatalogCard(card) }
                            )
                        }
                    }
                }
            }

            items(onlineFeed.exploreShelves, key = { "exp_${it.id}" }) { shelf ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = shelf.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = RexColors.TextPrimary
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        itemsIndexed(
                            shelf.items,
                            key = { idx, card -> "exp_${shelf.id}_${idx}_${card.videoId ?: card.browseId ?: card.title}" }
                        ) { _, card ->
                            OnlineCatalogCardTile(
                                card = card,
                                onClick = { onlineMusicViewModel.openCatalogCard(card) }
                            )
                        }
                    }
                }
            }
        } else {
        if (selectedGenres.isNotEmpty()) {
            item(key = "home_active_genre_sort") {
                RexGlassCard(
                    tint = homeCardTint(env, RexColors.EmeraldGlow, legacyAlpha = 0.14f, glassWeight = 0.20f),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "Genre Queue Active (${selectedGenres.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = RexColors.TextPrimary
                            )
                            Text(
                                "Clear",
                                style = MaterialTheme.typography.labelLarge,
                                color = RexColors.CrimsonRose,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { libraryViewModel.clearSelectedGenres() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(selectedGenres, key = { "home_g_$it" }) { genre ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(50))
                                        .background(RexColors.EmeraldGlow.copy(alpha = 0.22f))
                                        .border(
                                            BorderStroke(1.dp, RexColors.EmeraldGlow.copy(alpha = 0.65f)),
                                            RoundedCornerShape(50)
                                        )
                                        .clickable { libraryViewModel.removeSelectedGenre(genre) }
                                        .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                                ) {
                                    Text(genre, style = MaterialTheme.typography.labelSmall, color = RexColors.TextPrimary)
                                    Spacer(Modifier.width(4.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Remove $genre",
                                        tint = RexColors.TextPrimary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (uniqueRecentAdded.isNotEmpty()) {
            item {
                SectionHeader(title = "Recently Added & Downloaded", actionText = "Play All") {
                    playbackViewModel.playTracks(uniqueRecentAdded, 0)
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(uniqueRecentAdded, key = { _, t -> "ra_${t.id}" }) { index, track ->
                        TrackCarouselCard(
                            track = track,
                            onClick = { playbackViewModel.playTracks(uniqueRecentAdded, index) }
                        )
                    }
                }
            }
        }

        if (uniqueRecentPlayed.isNotEmpty()) {
            item {
                SectionHeader(title = "Recently Played", actionText = "Play All") {
                    playbackViewModel.playTracks(uniqueRecentPlayed, 0)
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    itemsIndexed(uniqueRecentPlayed, key = { _, t -> "rp_${t.id}" }) { index, track ->
                        TrackCarouselCard(
                            track = track,
                            onClick = { playbackViewModel.playTracks(uniqueRecentPlayed, index) }
                        )
                    }
                }
            }
        }

        if (spotifyPlaylists.isNotEmpty()) {
            item {
                SectionHeader(title = "Spotify-Imported Playlists", actionText = "View") {
                    libraryViewModel.openSpotifyFolder()
                    onNavigateLibraryPending()
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(spotifyPlaylists, key = { "sp_${it.id}" }) { playlist ->
                        SpotifyPlaylistTile(
                            playlist = playlist,
                            onClick = {
                                libraryViewModel.openPlaylist(playlist)
                                onNavigateLibraryPending()
                            }
                        )
                    }
                }
            }
        }

        if (uniqueAllTracks.isNotEmpty()) {
            item {
                SectionHeader(title = "All Songs (${uniqueAllTracks.size})", actionText = "Play All") {
                    playbackViewModel.playTracks(uniqueAllTracks, 0)
                }
            }
            itemsIndexed(uniqueAllTracks, key = { _, t -> "home_all_${t.id}" }) { index, track ->
                TrackRowItem(
                    track = track,
                    isCurrent = playbackState.currentTrack?.id == track.id,
                    isPlaying = playbackState.isPlaying,
                    onClick = { playbackViewModel.playTracks(uniqueAllTracks, index) },
                    onToggleFavorite = { libraryViewModel.toggleFavorite(track) },
                    onPlayNext = { playbackViewModel.playNext(track) },
                    onAddToQueue = { playbackViewModel.addToQueue(track) }
                )
            }
        }
        }
    }
}

private fun homeCardTint(
    env: com.rexmusic.app.ui.theme.RexGlassEnvironment,
    accent: Color,
    legacyAlpha: Float,
    glassWeight: Float
): Color = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
    accent.copy(alpha = glassWeight).compositeOver(base).copy(alpha = 0.56f)
} else {
    accent.copy(alpha = legacyAlpha)
}

@Composable
private fun HomeQuickPill(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val env = LocalRexGlassEnv.current
    RexGlassCard(
        modifier = modifier,
        shape = Capsule(),
        tint = homeCardTint(env, accent, legacyAlpha = 0.16f, glassWeight = 0.20f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        onClick = onClick
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(icon, contentDescription = title, tint = accent, modifier = Modifier.size(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = RexColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TrackCarouselCard(track: Track, onClick: () -> Unit) {
    RexGlassCard(
        modifier = Modifier.width(146.dp),
        shape = RoundedCornerShape(20.dp),
        contentPadding = PaddingValues(10.dp),
        onClick = onClick
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RexArtwork(
                artworkUri = track.artworkUri,
                title = track.title,
                size = 126.dp,
                cornerRadius = 14.dp
            )
            Text(
                text = track.title,
                style = MaterialTheme.typography.labelLarge,
                color = RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SpotifyPlaylistTile(playlist: Playlist, onClick: () -> Unit) {
    val env = LocalRexGlassEnv.current
    RexGlassCard(
        modifier = Modifier.width(148.dp),
        shape = RoundedCornerShape(20.dp),
        tint = homeCardTint(env, RexColors.EmeraldGlow, legacyAlpha = 0.14f, glassWeight = 0.20f),
        contentPadding = PaddingValues(10.dp),
        onClick = onClick
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RexArtwork(
                artworkUri = playlist.artworkUri,
                title = playlist.name,
                size = 128.dp,
                cornerRadius = 14.dp
            )
            Text(
                playlist.name,
                style = MaterialTheme.typography.titleMedium,
                color = RexColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "Playlist • ${playlist.trackCount} tracks",
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.EmeraldGlow,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun SectionHeader(title: String, actionText: String, onAction: () -> Unit) {
    val env = LocalRexGlassEnv.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = RexColors.TextPrimary
        )
        Text(
            text = actionText,
            style = MaterialTheme.typography.labelLarge,
            color = env.accentColor,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onAction)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}
