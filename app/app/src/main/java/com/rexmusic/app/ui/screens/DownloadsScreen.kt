package com.rexmusic.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.data.spotify.SpotifyImportRepository
import com.rexmusic.app.data.youtube.YouTubeMusicRepository
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.DownloadJobStatus
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.domain.model.PendingYouTubeAuthState
import com.rexmusic.app.ui.components.RexArtwork
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.RexLiquidButton
import com.rexmusic.app.ui.components.RexLiquidIconCircle
import com.rexmusic.app.ui.components.YouTubeMusicLoginDialog
import com.rexmusic.app.ui.components.formatDurationMs
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.SpotifyAndDownloadsViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DownloadsScreen(
    viewModel: SpotifyAndDownloadsViewModel,
    onPlayImportedTrack: (Long) -> Unit,
    initialMode: Int = 0,
    onBack: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val env = LocalRexGlassEnv.current
    val clipboard = LocalClipboardManager.current

    val config by viewModel.downloaderConfig.collectAsStateWithLifecycle()
    val health by viewModel.downloaderHealth.collectAsStateWithLifecycle()
    val jobs by viewModel.downloadJobs.collectAsStateWithLifecycle()
    val storedClientId by viewModel.spotifyClientId.collectAsStateWithLifecycle()
    val session by viewModel.spotifySession.collectAsStateWithLifecycle()
    val spotifyReloginNotice by viewModel.spotifyReloginNotice.collectAsStateWithLifecycle()
    val linkPreview by viewModel.linkPreview.collectAsStateWithLifecycle()
    val isResolvingLink by viewModel.isResolvingLink.collectAsStateWithLifecycle()
    val linkValidationError by viewModel.linkValidationError.collectAsStateWithLifecycle()
    val spotifyPlaylists by viewModel.spotifyPlaylists.collectAsStateWithLifecycle()
    val spotifyCandidates by viewModel.spotifyCandidates.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val banner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val downloadStartedPulse by viewModel.downloadStartedPulse.collectAsStateWithLifecycle()
    val ytSession by viewModel.youtubeSession.collectAsStateWithLifecycle()
    val ytPlaylists by viewModel.youtubePlaylists.collectAsStateWithLifecycle()
    val ytCandidates by viewModel.youtubeCandidates.collectAsStateWithLifecycle()
    val ytImportProgress by viewModel.youtubeImportProgress.collectAsStateWithLifecycle()
    val showYtLoginDialog by viewModel.showYouTubeLoginDialog.collectAsStateWithLifecycle()
    val ytAuthInFlight by viewModel.youtubeAuthInFlight.collectAsStateWithLifecycle()
    val ytAuthError by viewModel.youtubeAuthError.collectAsStateWithLifecycle()
    val pendingYtAuth by viewModel.pendingYouTubeAuth.collectAsStateWithLifecycle()

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()

    // 0 = Paste Link (Default), 1 = Spotify Account, 2 = YouTube Music
    var selectedMode by rememberSaveable(initialMode) { mutableIntStateOf(initialMode.coerceIn(0, 2)) }
    var spotifyShareUrl by remember { mutableStateOf("") }
    var clientIdInput by remember { mutableStateOf("") }
    var showOptionalClientId by rememberSaveable { mutableStateOf(false) }
    var filterPlaylistId by remember { mutableStateOf<String?>(null) }
    var ytFilterPlaylistId by remember { mutableStateOf<String?>(null) }
    var ytClearCookiesOnLogin by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(pendingYtAuth.active, pendingYtAuth.sourceScreen) {
        if (pendingYtAuth.active && pendingYtAuth.sourceScreen == PendingYouTubeAuthState.SOURCE_DOWNLOADS) {
            selectedMode = 2
            ytClearCookiesOnLogin = pendingYtAuth.clearCookies
            viewModel.restorePendingYouTubeLoginDialog()
        }
    }
    LaunchedEffect(selectedMode, ytSession.isConnected) {
        if (selectedMode == 2 && ytSession.isConnected) {
            viewModel.ensureYouTubeAutoSync(forceRefresh = ytPlaylists.isEmpty())
        }
    }

    var playlistsExpanded by rememberSaveable { mutableStateOf(false) }
    var songsExpanded by rememberSaveable { mutableStateOf(false) }
    var ytPlaylistsExpanded by rememberSaveable { mutableStateOf(false) }
    var ytSongsExpanded by rememberSaveable { mutableStateOf(false) }
    var queueExpanded by rememberSaveable { mutableStateOf(true) }
    var showDeleteQueueConfirm by remember { mutableStateOf(false) }

    var selectedFormat by remember {
        mutableStateOf(
            config.preferredFormat.lowercase().takeIf { it == "flac" || it == "mp3" } ?: "flac"
        )
    }
    var selectedQuality by remember {
        mutableStateOf(config.preferredQuality)
    }

    LaunchedEffect(Unit) {
        viewModel.checkBackendHealth()
    }
    LaunchedEffect(config) {
        selectedFormat = config.preferredFormat.lowercase().takeIf { it == "flac" || it == "mp3" } ?: "flac"
        selectedQuality = config.preferredQuality
    }
    LaunchedEffect(storedClientId) {
        if (clientIdInput.isBlank() && storedClientId.isNotBlank()) {
            clientIdInput = storedClientId
        }
    }

    val runningCount = remember(jobs) {
        jobs.count {
            it.status == DownloadJobStatus.MATCHING ||
                it.status == DownloadJobStatus.DOWNLOADING ||
                it.status == DownloadJobStatus.PROCESSING
        }
    }
    val queuedCount = remember(jobs) {
        jobs.count { it.status == DownloadJobStatus.QUEUED }
    }
    val activeCount = runningCount + queuedCount
    val pausedOrFailedCount = remember(jobs) {
        jobs.count {
            it.status == DownloadJobStatus.PAUSED ||
                it.status == DownloadJobStatus.FAILED ||
                it.status == DownloadJobStatus.CANCELLED
        }
    }
    val completedCount = remember(jobs) {
        jobs.count { it.status == DownloadJobStatus.COMPLETED }
    }

    val queueOrderMap = remember(jobs) {
        val pendingJobs = jobs
            .filter {
                it.status == DownloadJobStatus.QUEUED ||
                    it.status == DownloadJobStatus.MATCHING ||
                    it.status == DownloadJobStatus.DOWNLOADING ||
                    it.status == DownloadJobStatus.PROCESSING
            }
            .sortedBy { it.createdAtMs }
        buildMap {
            pendingJobs.forEachIndexed { idx, j -> put(j.id, idx + 1) }
        }
    }

    val enabledPlaylistIds = remember(spotifyPlaylists) {
        spotifyPlaylists.filter { it.selectedForImport }.map { it.spotifyId }.toSet()
    }
    val activePlaylist = remember(spotifyPlaylists, filterPlaylistId) {
        spotifyPlaylists.firstOrNull { it.spotifyId == filterPlaylistId }
    }
    val displayedCandidates = remember(spotifyCandidates, filterPlaylistId, enabledPlaylistIds) {
        when {
            filterPlaylistId != null -> spotifyCandidates.filter { it.playlistSpotifyId == filterPlaylistId }
            enabledPlaylistIds.isNotEmpty() -> spotifyCandidates.filter { it.playlistSpotifyId in enabledPlaylistIds }
            else -> spotifyCandidates
        }
    }
    val readyToAcquire = remember(displayedCandidates) {
        displayedCandidates.count { it.matchedLocalTrackId == null && it.approvedForDownload }
    }
    val queueHeaderIndex = remember(
        banner,
        selectedMode,
        importProgress.isImporting,
        importProgress.totalTracksFetched,
        importProgress.lastError,
        spotifyPlaylists.isNotEmpty(),
        spotifyCandidates.isNotEmpty(),
        ytImportProgress.isSyncing,
        ytImportProgress.totalTracksFetched,
        ytImportProgress.lastError,
        ytPlaylists.isNotEmpty(),
        ytCandidates.isNotEmpty()
    ) {
        var idx = 1 // Header item
        if (banner != null) idx++
        idx++ // Mode switcher
        when (selectedMode) {
            0 -> idx++
            2 -> {
                idx++ // YouTube Login card
                if (ytImportProgress.isSyncing || ytImportProgress.totalTracksFetched > 0 || ytImportProgress.lastError != null) {
                    idx++
                }
                if (!ytImportProgress.isSyncing && (ytPlaylists.isNotEmpty() || ytCandidates.isNotEmpty())) {
                    idx++ // Format & Quality selector
                    if (ytPlaylists.isNotEmpty()) idx++
                    if (ytCandidates.isNotEmpty()) idx++
                }
            }
            else -> {
                idx++ // Spotify Account card
                if (importProgress.isImporting || importProgress.totalTracksFetched > 0 || importProgress.lastError != null) {
                    idx++
                }
                if (!importProgress.isImporting && spotifyPlaylists.isNotEmpty()) idx++
                if (!importProgress.isImporting && (spotifyPlaylists.isNotEmpty() || spotifyCandidates.isNotEmpty())) {
                    idx++ // Selected Songs pill
                    idx++ // Download button bar
                }
            }
        }
        idx
    }

    LaunchedEffect(importProgress.isImporting) {
        if (importProgress.isImporting) {
            filterPlaylistId = null
            playlistsExpanded = false
            songsExpanded = false
        }
    }

    LaunchedEffect(ytImportProgress.isSyncing) {
        if (ytImportProgress.isSyncing) {
            ytFilterPlaylistId = null
            ytPlaylistsExpanded = false
            ytSongsExpanded = false
        }
    }

    LaunchedEffect(downloadStartedPulse) {
        if (downloadStartedPulse > 0L) {
            playlistsExpanded = false
            songsExpanded = false
            ytPlaylistsExpanded = false
            ytSongsExpanded = false
            queueExpanded = true
            delay(110)
            listState.animateScrollToItem(queueHeaderIndex)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = rexChromeBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Unified Page Header + On-Device Status Pill
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
                        }
                    }
                    Column {
                        Text("Downloads", style = MaterialTheme.typography.headlineMedium, color = RexColors.TextPrimary)
                        Text(
                            "On-device Spotify link & queue manager",
                            style = MaterialTheme.typography.labelSmall,
                            color = RexColors.TextSecondary
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (health.reachable) RexColors.EmeraldGlow.copy(alpha = 0.16f)
                                else RexColors.WarmAmber.copy(alpha = 0.16f)
                            )
                            .clickable { viewModel.syncDownloadsNow() }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (health.reachable) RexColors.EmeraldGlow else RexColors.WarmAmber)
                            )
                            Spacer(Modifier.width(6.dp))
                            val effectivePillTag = if (selectedQuality == DownloadAudioQuality.LOW) {
                                "MP3 • Low"
                            } else {
                                "${selectedFormat.uppercase()} • High"
                            }
                            Text(
                                text = if (health.reachable) "On-Device • $effectivePillTag" else "Offline",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (health.reachable) RexColors.EmeraldGlow else RexColors.WarmAmber
                            )
                        }
                    }

                    IconButton(onClick = { viewModel.syncDownloadsNow() }) {
                        Icon(Icons.Rounded.Refresh, "Refresh Queue", tint = RexColors.TextPrimary)
                    }
                }
            }
        }

        banner?.let { msg ->
            item {
                val lower = msg.lowercase()
                val isErrorBanner = "fail" in lower || "error" in lower || "unable" in lower ||
                    "expired" in lower || "denied" in lower || "invalid" in lower ||
                    "no internet" in lower || "missing" in lower || "select at least" in lower ||
                    "rejected" in lower || "timed out" in lower
                val isSuccessBanner = "download started" in lower || "downloading" in lower || "connected" in lower
                val bannerTint = when {
                    isErrorBanner -> RexColors.CrimsonRose.copy(alpha = 0.24f)
                    isSuccessBanner -> RexColors.EmeraldGlow.copy(alpha = 0.22f)
                    else -> env.accentColor.copy(alpha = 0.20f)
                }
                RexGlassCard(tint = bannerTint, contentPadding = PaddingValues(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isErrorBanner) {
                            Icon(
                                Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = RexColors.CrimsonRose,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        } else if (isSuccessBanner) {
                            Icon(
                                Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = RexColors.EmeraldGlow,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { viewModel.clearBanner() }) { Text("Dismiss") }
                    }
                }
            }
        }

        // Single-Page Clean Mode Switcher (zero redirects)
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    FilterChip(
                        selected = selectedMode == 0,
                        onClick = { selectedMode = 0 },
                        label = { Text("Paste Link") },
                        leadingIcon = { Icon(Icons.Rounded.Link, null, modifier = Modifier.size(16.dp)) }
                    )
                }
                item {
                    FilterChip(
                        selected = selectedMode == 1,
                        onClick = { selectedMode = 1 },
                        label = {
                            val label = if (spotifyPlaylists.isNotEmpty()) {
                                "Spotify Account (${spotifyPlaylists.size})"
                            } else {
                                "Spotify Account"
                            }
                            Text(label)
                        },
                        leadingIcon = { Icon(Icons.Rounded.AccountCircle, null, modifier = Modifier.size(16.dp)) }
                    )
                }
                item {
                    FilterChip(
                        selected = selectedMode == 2,
                        onClick = { selectedMode = 2 },
                        label = {
                            val label = when {
                                ytPlaylists.isNotEmpty() -> "YouTube Music (${ytPlaylists.size})"
                                ytSession.isConnected -> "YouTube Music (Connected)"
                                else -> "YouTube Music"
                            }
                            Text(label)
                        },
                        leadingIcon = { Icon(Icons.Rounded.LibraryMusic, null, modifier = Modifier.size(16.dp)) }
                    )
                }
            }
        }

        when (selectedMode) {
            0 -> {
                item {
                    RexGlassCard(tint = RexColors.EmeraldGlow.copy(alpha = 0.14f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                "Link Downloader",
                                style = MaterialTheme.typography.titleLarge,
                                color = RexColors.TextPrimary
                            )
                            Text(
                                "Paste a Spotify, YouTube Music, or YouTube song, album, or playlist link to preview and save it offline.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = RexColors.TextSecondary
                            )

                            OutlinedTextField(
                                value = spotifyShareUrl,
                                onValueChange = { next ->
                                    spotifyShareUrl = next
                                    viewModel.onLinkInputChanged(next)
                                },
                                label = { Text("Spotify, YouTube Music, or YouTube Link") },
                                placeholder = { Text("open.spotify.com / music.youtube.com / youtu.be") },
                                trailingIcon = {
                                    TextButton(onClick = {
                                        val clip = clipboard.getText()?.text?.trim().orEmpty()
                                        if (clip.isNotBlank()) {
                                            spotifyShareUrl = clip
                                            viewModel.onLinkInputChanged(clip)
                                        }
                                    }) {
                                        Text("Paste")
                                    }
                                },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (isResolvingLink) {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = RexColors.EmeraldGlow
                                )
                            }

                            linkValidationError?.let { errMsg ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(RexColors.CrimsonRose.copy(alpha = 0.14f))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.Warning,
                                        contentDescription = null,
                                        tint = RexColors.CrimsonRose,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = errMsg,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = RexColors.TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            linkPreview?.let { preview ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(env.accentColor.copy(alpha = 0.12f))
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    RexArtwork(
                                        artworkUri = preview.collection.artworkUrl,
                                        title = preview.collection.collectionName,
                                        size = 56.dp,
                                        cornerRadius = 12.dp
                                    )
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "${preview.parsed.platform.label} • ${preview.parsed.contentType.label}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = RexColors.EmeraldGlow,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = preview.collection.collectionName,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = RexColors.TextPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val countLabel = buildString {
                                            append("${preview.collection.tracks.size} ")
                                            append(if (preview.collection.tracks.size == 1) "track" else "tracks")
                                            if (preview.alreadyInLibraryCount > 0) {
                                                append(" • ${preview.alreadyInLibraryCount} saved")
                                            }
                                        }
                                        Text(
                                            text = countLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = RexColors.TextSecondary
                                        )
                                    }
                                    IconButton(onClick = { viewModel.clearLinkPreview() }) {
                                        Icon(Icons.Rounded.Close, "Clear preview", tint = RexColors.TextSecondary)
                                    }
                                }
                            }

                            DownloadFormatAndQualitySelector(
                                selectedFormat = selectedFormat,
                                selectedQuality = selectedQuality,
                                onSelectFormat = { fmt ->
                                    selectedFormat = fmt
                                    if (fmt == "flac" && selectedQuality == DownloadAudioQuality.LOW) {
                                        selectedQuality = DownloadAudioQuality.HIGH
                                    }
                                    viewModel.setPreferredDownloadFormat(fmt)
                                },
                                onSelectQuality = { qual ->
                                    selectedQuality = qual
                                    if (qual == DownloadAudioQuality.LOW) {
                                        selectedFormat = "mp3"
                                    }
                                    viewModel.setPreferredDownloadQuality(qual)
                                }
                            )

                            val linkActionTag = if (selectedQuality == DownloadAudioQuality.LOW) {
                                "Low Quality MP3"
                            } else {
                                "High Quality ${selectedFormat.uppercase()}"
                            }
                            RexLiquidButton(
                                onClick = {
                                    if (spotifyShareUrl.isNotBlank()) {
                                        viewModel.enqueueSpotifyShareLink(spotifyShareUrl.trim())
                                        spotifyShareUrl = ""
                                    }
                                },
                                enabled = spotifyShareUrl.isNotBlank() && !isResolvingLink,
                                tint = RexColors.EmeraldGlow,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.CloudDownload, null, tint = Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "Add to Download Queue ($linkActionTag)",
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }

            2 -> {
                item {
                    RexGlassCard(tint = RexColors.CrimsonRose.copy(alpha = 0.14f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                "YouTube Login",
                                style = MaterialTheme.typography.titleLarge,
                                color = RexColors.TextPrimary
                            )
                            if (!ytSession.isConnected) {
                                Text(
                                    "Sign in with your Google account via a real browser session to fetch your YouTube Music Liked Songs and playlists directly on device.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = RexColors.TextSecondary
                                )
                                RexLiquidButton(
                                    onClick = {
                                        ytClearCookiesOnLogin = false
                                        viewModel.openYouTubeLoginDialog(clearCookies = false)
                                    },
                                    tint = RexColors.EmeraldGlow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.AccountCircle, null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        "Sign in with Google",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        modifier = Modifier.weight(1f),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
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
                                                color = RexColors.EmeraldGlow,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val subtitle = buildString {
                                                if (ytSession.handleOrEmail.isNotBlank()) {
                                                    append(ytSession.handleOrEmail)
                                                } else {
                                                    append("Saved in YouTube Login")
                                                }
                                                if (ytPlaylists.isNotEmpty()) {
                                                    append(" • ${ytPlaylists.size} playlists")
                                                }
                                            }
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = RexColors.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    IconButton(onClick = { viewModel.disconnectYouTubeAccount() }) {
                                        Icon(Icons.Rounded.LinkOff, "Sign Out", tint = RexColors.CrimsonRose)
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(
                                                if (ytSession.needsReauth || !ytSession.isVerified) {
                                                    RexColors.WarmAmber.copy(alpha = 0.16f)
                                                } else {
                                                    RexColors.EmeraldGlow.copy(alpha = 0.16f)
                                                }
                                            )
                                            .padding(horizontal = 10.dp, vertical = 8.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (ytSession.needsReauth || !ytSession.isVerified) {
                                                    Icons.Rounded.Warning
                                                } else {
                                                    Icons.Rounded.CheckCircle
                                                },
                                                contentDescription = null,
                                                tint = if (ytSession.needsReauth || !ytSession.isVerified) {
                                                    RexColors.WarmAmber
                                                } else {
                                                    RexColors.EmeraldGlow
                                                },
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Text(
                                                text = when {
                                                    ytSession.needsReauth || !ytSession.isVerified -> "Verification needed"
                                                    ytImportProgress.isSyncing -> "Auto-syncing library..."
                                                    else -> "Verified • Auto-synced"
                                                },
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (ytSession.needsReauth || !ytSession.isVerified) {
                                                    RexColors.WarmAmber
                                                } else {
                                                    RexColors.EmeraldGlow
                                                },
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (ytSession.needsReauth || !ytSession.isVerified) {
                                        Button(
                                            onClick = {
                                                ytClearCookiesOnLogin = false
                                                viewModel.openYouTubeLoginDialog(clearCookies = false)
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text("Reconnect", color = Color.Black, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            ytClearCookiesOnLogin = true
                                            viewModel.openYouTubeLoginDialog(clearCookies = true)
                                        }
                                    ) {
                                        Icon(Icons.Rounded.SwapHoriz, null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Switch", maxLines = 1)
                                    }
                                }
                            }
                        }
                    }
                }

                if (ytImportProgress.isSyncing || ytImportProgress.totalTracksFetched > 0 || ytImportProgress.lastError != null) {
                    item {
                        val hasError = ytImportProgress.lastError != null
                        RexGlassCard(
                            tint = if (hasError) RexColors.CrimsonRose.copy(alpha = 0.16f) else env.accentColor.copy(alpha = 0.10f),
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        ytImportProgress.statusText.ifBlank { "YouTube Music Sync Status" },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = RexColors.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (ytImportProgress.isSyncing && ytImportProgress.totalPlaylists > 0) {
                                        Text(
                                            "${ytImportProgress.completedPlaylists}/${ytImportProgress.totalPlaylists}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = RexColors.EmeraldGlow
                                        )
                                    }
                                }
                                if (ytImportProgress.isSyncing) {
                                    if (ytImportProgress.totalPlaylists > 0) {
                                        val frac = (ytImportProgress.completedPlaylists.toFloat() / ytImportProgress.totalPlaylists.toFloat()).coerceIn(0f, 1f)
                                        LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth())
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    Text(
                                        "Loading your playlists and Liked Songs (${ytImportProgress.totalTracksFetched} tracks staged so far)...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RexColors.TextSecondary
                                    )
                                }
                                ytImportProgress.lastError?.let { err ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(Icons.Rounded.Warning, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(18.dp))
                                        Text(
                                            err,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = RexColors.CrimsonRose,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (err.contains("expired", ignoreCase = true) || err.contains("Sign", ignoreCase = true)) {
                                        OutlinedButton(
                                            onClick = {
                                                ytClearCookiesOnLogin = false
                                                viewModel.openYouTubeLoginDialog(clearCookies = false)
                                            }
                                        ) {
                                            Text("Reconnect Google Account")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!ytImportProgress.isSyncing && (ytPlaylists.isNotEmpty() || ytCandidates.isNotEmpty())) {
                    item {
                        RexGlassCard(tint = RexColors.IceCyan.copy(alpha = 0.08f)) {
                            DownloadFormatAndQualitySelector(
                                selectedFormat = selectedFormat,
                                selectedQuality = selectedQuality,
                                onSelectFormat = { fmt ->
                                    selectedFormat = fmt
                                    if (fmt == "flac" && selectedQuality == DownloadAudioQuality.LOW) {
                                        selectedQuality = DownloadAudioQuality.HIGH
                                    }
                                    viewModel.setPreferredDownloadFormat(fmt)
                                },
                                onSelectQuality = { qual ->
                                    selectedQuality = qual
                                    if (qual == DownloadAudioQuality.LOW) {
                                        selectedFormat = "mp3"
                                    }
                                    viewModel.setPreferredDownloadQuality(qual)
                                }
                            )
                        }
                    }

                    val enabledYtPlaylistIds = ytPlaylists.filter { it.selectedForImport }.map { it.youtubePlaylistId }.toSet()
                    val filteredYtCandidates = ytCandidates.filter { cand ->
                        val activeFilter = ytFilterPlaylistId
                        when {
                            activeFilter != null -> cand.playlistId == activeFilter
                            enabledYtPlaylistIds.isNotEmpty() -> cand.playlistId in enabledYtPlaylistIds
                            else -> true
                        }
                    }
                    val selectedYtTrackList = filteredYtCandidates.filter { it.matchedLocalTrackId == null && it.selectedForDownload }
                    val pendingYtIds = filteredYtCandidates.filter { it.matchedLocalTrackId == null }.map { it.id }

                    // 1) Compact Collapsible Pill: YouTube Music Playlists & Liked Songs
                    if (ytPlaylists.isNotEmpty()) {
                        item {
                            val arrowAngle by animateFloatAsState(
                                targetValue = if (ytPlaylistsExpanded) 180f else 0f,
                                label = "ytPlaylistsArrow"
                            )
                            RexGlassCard(tint = RexColors.EmeraldGlow.copy(alpha = 0.12f)) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { ytPlaylistsExpanded = !ytPlaylistsExpanded },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Playlists & Liked Songs (${enabledYtPlaylistIds.size}/${ytPlaylists.size})",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            val plSub = if (ytPlaylistsExpanded) {
                                                "Check playlists or tap one to preview tracks"
                                            } else {
                                                "${ytPlaylists.size} available • Tap arrow to browse"
                                            }
                                            Text(
                                                plSub,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = RexColors.TextSecondary
                                            )
                                        }
                                        IconButton(onClick = { ytPlaylistsExpanded = !ytPlaylistsExpanded }) {
                                            Icon(
                                                Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = if (ytPlaylistsExpanded) "Collapse playlists" else "Expand playlists",
                                                tint = RexColors.TextPrimary,
                                                modifier = Modifier.rotate(arrowAngle)
                                            )
                                        }
                                    }

                                    AnimatedVisibility(
                                        visible = ytPlaylistsExpanded,
                                        enter = expandVertically() + fadeIn(),
                                        exit = shrinkVertically() + fadeOut()
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            if (ytFilterPlaylistId != null) {
                                                TextButton(
                                                    onClick = { ytFilterPlaylistId = null },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text("Show All Playlists")
                                                }
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = { viewModel.setAllYouTubePlaylistsSelected(true) },
                                                    enabled = enabledYtPlaylistIds.size < ytPlaylists.size,
                                                    modifier = Modifier.weight(1f),
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                                ) {
                                                    Text("Select All (${ytPlaylists.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                OutlinedButton(
                                                    onClick = { viewModel.setAllYouTubePlaylistsSelected(false) },
                                                    enabled = enabledYtPlaylistIds.isNotEmpty(),
                                                    modifier = Modifier.weight(1f),
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                                ) {
                                                    Text("Deselect All", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }

                                            LazyColumn(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 260.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                items(ytPlaylists, key = { "yt_pl_${it.youtubePlaylistId}" }) { pl ->
                                                    val isLiked = pl.isLikedSongs || pl.youtubePlaylistId == YouTubeMusicRepository.YTM_LIKED_SONGS_ID
                                                    val isFiltered = ytFilterPlaylistId == pl.youtubePlaylistId
                                                    val rowBg = if (isFiltered) {
                                                        env.accentColor.copy(alpha = 0.18f)
                                                    } else {
                                                        RexColors.TextSecondary.copy(alpha = 0.08f)
                                                    }
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(18.dp))
                                                            .background(rowBg)
                                                            .border(
                                                                width = 1.dp,
                                                                color = if (isFiltered) env.accentColor.copy(alpha = 0.55f) else RexColors.SpecularBorder,
                                                                shape = RoundedCornerShape(18.dp)
                                                            )
                                                            .clickable {
                                                                ytFilterPlaylistId = if (isFiltered) null else pl.youtubePlaylistId
                                                            }
                                                            .padding(horizontal = 8.dp, vertical = 8.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Checkbox(
                                                            checked = pl.selectedForImport,
                                                            onCheckedChange = { checked ->
                                                                viewModel.setYouTubePlaylistSelected(pl.youtubePlaylistId, checked)
                                                            }
                                                        )
                                                        if (isLiked) {
                                                            Icon(
                                                                Icons.Rounded.Favorite,
                                                                contentDescription = null,
                                                                tint = RexColors.CrimsonRose,
                                                                modifier = Modifier.size(16.dp)
                                                            )
                                                            Spacer(Modifier.width(6.dp))
                                                        }
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                pl.title,
                                                                style = MaterialTheme.typography.titleSmall,
                                                                color = RexColors.TextPrimary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            val destTag = if (isLiked) "Root Folder • Favorites" else "Playlist Folder & Library"
                                                            Text(
                                                                "${pl.totalTracks} tracks • $destTag",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = if (isFiltered) env.accentColor else RexColors.TextSecondary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        Spacer(Modifier.width(6.dp))
                                                        OutlinedButton(
                                                            onClick = {
                                                                ytPlaylistsExpanded = false
                                                                ytSongsExpanded = false
                                                                queueExpanded = true
                                                                viewModel.enqueueYouTubePlaylist(pl.youtubePlaylistId, pl.title)
                                                            },
                                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                                        ) {
                                                            Icon(Icons.Rounded.Download, null, modifier = Modifier.size(14.dp))
                                                            Spacer(Modifier.width(4.dp))
                                                            Text("Queue")
                                                        }
                                                    }
                                                }
                                            }

                                            RexLiquidButton(
                                                onClick = {
                                                    ytPlaylistsExpanded = false
                                                    ytSongsExpanded = false
                                                    queueExpanded = true
                                                    viewModel.enqueueSelectedYouTubePlaylists(enabledYtPlaylistIds)
                                                },
                                                enabled = enabledYtPlaylistIds.isNotEmpty(),
                                                tint = RexColors.EmeraldGlow,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Icon(Icons.Rounded.CloudDownload, null, tint = Color.White)
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = "Add Selected Playlists to Queue (${enabledYtPlaylistIds.size})",
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 2) Compact Collapsible Pill: YouTube Music Songs Selector
                    if (filteredYtCandidates.isNotEmpty()) {
                        item {
                            val arrowAngle by animateFloatAsState(
                                targetValue = if (ytSongsExpanded) 180f else 0f,
                                label = "ytSongsArrow"
                            )
                            val activePlName = ytFilterPlaylistId?.let { id ->
                                ytPlaylists.firstOrNull { it.youtubePlaylistId == id }?.title
                            }
                            RexGlassCard(tint = env.accentColor.copy(alpha = 0.10f)) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { ytSongsExpanded = !ytSongsExpanded },
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                "Selected Songs (${selectedYtTrackList.size}/${pendingYtIds.size})",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            val songSub = buildString {
                                                if (!activePlName.isNullOrBlank()) append("$activePlName • ")
                                                append("${filteredYtCandidates.size} tracks synced")
                                            }
                                            Text(
                                                songSub,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = RexColors.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(onClick = { ytSongsExpanded = !ytSongsExpanded }) {
                                            Icon(
                                                Icons.Rounded.KeyboardArrowDown,
                                                contentDescription = if (ytSongsExpanded) "Collapse songs" else "Expand songs",
                                                tint = RexColors.TextPrimary,
                                                modifier = Modifier.rotate(arrowAngle)
                                            )
                                        }
                                    }

                                    AnimatedVisibility(
                                        visible = ytSongsExpanded,
                                        enter = expandVertically() + fadeIn(),
                                        exit = shrinkVertically() + fadeOut()
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = {
                                                        viewModel.setAllYouTubeCandidatesSelected(ytFilterPlaylistId, true)
                                                    },
                                                    enabled = selectedYtTrackList.size < pendingYtIds.size,
                                                    modifier = Modifier.weight(1f),
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                                ) {
                                                    Text("Select All (${pendingYtIds.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        viewModel.setAllYouTubeCandidatesSelected(ytFilterPlaylistId, false)
                                                    },
                                                    enabled = selectedYtTrackList.isNotEmpty(),
                                                    modifier = Modifier.weight(1f),
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                                ) {
                                                    Text("Deselect All", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }

                                            LazyColumn(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 280.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                items(filteredYtCandidates, key = { "yt_cand_${it.id}" }) { cand ->
                                                    val inLib = cand.matchedLocalTrackId != null
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(16.dp))
                                                            .background(RexColors.TextSecondary.copy(alpha = 0.08f))
                                                            .clickable(enabled = !inLib) {
                                                                viewModel.setYouTubeCandidateSelected(cand.id, !cand.selectedForDownload)
                                                            }
                                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        if (inLib) {
                                                            Icon(
                                                                Icons.Rounded.CheckCircle,
                                                                "In Library",
                                                                tint = RexColors.EmeraldGlow,
                                                                modifier = Modifier.padding(horizontal = 10.dp).size(20.dp)
                                                            )
                                                        } else {
                                                            Checkbox(
                                                                checked = cand.selectedForDownload,
                                                                onCheckedChange = { viewModel.setYouTubeCandidateSelected(cand.id, it) }
                                                            )
                                                        }
                                                        Spacer(Modifier.width(6.dp))
                                                        Column(Modifier.weight(1f)) {
                                                            Text(
                                                                cand.title,
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = FontWeight.Medium,
                                                                color = RexColors.TextPrimary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            val sub = buildString {
                                                                append(cand.artist)
                                                                if (cand.album.isNotBlank()) append(" • ${cand.album}")
                                                                if (cand.durationMs > 0L) append(" • ${formatDurationMs(cand.durationMs)}")
                                                            }
                                                            Text(
                                                                sub,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = RexColors.TextSecondary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        if (inLib) {
                                                            Text(
                                                                "Saved",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = RexColors.EmeraldGlow
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            RexLiquidButton(
                                                onClick = {
                                                    ytPlaylistsExpanded = false
                                                    ytSongsExpanded = false
                                                    queueExpanded = true
                                                    viewModel.enqueueSelectedYouTubeCandidates(selectedYtTrackList)
                                                },
                                                enabled = selectedYtTrackList.isNotEmpty(),
                                                tint = env.accentColor,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Icon(Icons.Rounded.CloudDownload, null, tint = Color.White)
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    "Add Selected Songs to Queue (${selectedYtTrackList.size})",
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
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

            else -> {
                item {
                    RexGlassCard(tint = RexColors.EmeraldGlow.copy(alpha = 0.12f)) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (spotifyReloginNotice != null || session.needsReauth) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(RexColors.WarmAmber.copy(alpha = 0.16f))
                                        .clickable { viewModel.connectSpotify(context) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(Icons.Rounded.Refresh, null, tint = RexColors.WarmAmber, modifier = Modifier.size(20.dp))
                                    Text(
                                        text = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = RexColors.TextPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            if (!session.isConnected) {
                                Text("Spotify Account", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                                Text(
                                    "Sign in with one tap to sync your Liked Songs and playlists — no Spotify app required.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = RexColors.TextSecondary
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(RexColors.IceCyan.copy(alpha = 0.12f))
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(Icons.Rounded.AccountCircle, null, tint = RexColors.IceCyan, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_SETUP_INFO_MESSAGE,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = RexColors.TextSecondary
                                    )
                                }

                                RexLiquidButton(
                                    onClick = {
                                        if (clientIdInput.isNotBlank()) {
                                            viewModel.saveSpotifyClientId(clientIdInput)
                                        }
                                        viewModel.connectSpotify(context)
                                    },
                                    tint = RexColors.EmeraldGlow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.AccountCircle, null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = if (session.needsReauth) "Sign in to Spotify again" else "Connect Spotify",
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }

                                TextButton(
                                    onClick = { showOptionalClientId = !showOptionalClientId },
                                    contentPadding = PaddingValues(0.dp)
                                ) {
                                    Text(
                                        text = if (showOptionalClientId) "Hide Optional Setup" else "Optional Setup",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = RexColors.TextSecondary
                                    )
                                }
                                AnimatedVisibility(visible = showOptionalClientId) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        OutlinedTextField(
                                            value = clientIdInput,
                                            onValueChange = { clientIdInput = it },
                                            label = { Text("Custom Spotify Client ID (Optional)") },
                                            placeholder = { Text("Leave blank to use built-in sign-in") },
                                            singleLine = true,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                        OutlinedButton(onClick = { viewModel.saveSpotifyClientId(clientIdInput) }) {
                                            Text("Save Optional ID")
                                        }
                                        TextButton(
                                            onClick = {
                                                runCatching {
                                                    context.startActivity(
                                                        android.content.Intent(
                                                            android.content.Intent.ACTION_VIEW,
                                                            android.net.Uri.parse("https://rexmusic.antideploy.app/spotify-guide")
                                                        ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    )
                                                }
                                            },
                                            contentPadding = PaddingValues(0.dp)
                                        ) {
                                            Text(
                                                "Setup Guide (Step-by-Step) →",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = RexColors.IceCyan
                                            )
                                        }
                                    }
                                }
                            } else {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = session.displayName.ifBlank { "Spotify Connected" },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = RexColors.EmeraldGlow
                                        )
                                        val sub = buildString {
                                            append(session.productTier.displayLabel)
                                            if (session.email.isNotBlank()) {
                                                append(" • ")
                                                append(session.email)
                                            }
                                        }
                                        Text(sub, style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                                    }
                                    IconButton(onClick = { viewModel.disconnectSpotify() }) {
                                        Icon(Icons.Rounded.LinkOff, "Disconnect", tint = RexColors.CrimsonRose)
                                    }
                                }
                                Text(
                                    text = com.rexmusic.app.core.error.RexErrorTranslator.SPOTIFY_SETUP_INFO_MESSAGE,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RexColors.TextSecondary
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Button(
                                        onClick = { viewModel.syncSpotifyLibrary() },
                                        colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                                    ) {
                                        Icon(Icons.Rounded.Sync, null, tint = Color.Black)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Sync Library", color = Color.Black)
                                    }
                                    OutlinedButton(onClick = { viewModel.rematchSpotifyWithLocal() }) {
                                        Icon(Icons.Rounded.Refresh, null)
                                        Spacer(Modifier.width(4.dp))
                                        Text("Re-Match")
                                    }
                                }
                            }
                        }
                    }
                }

                if (importProgress.isImporting || importProgress.totalTracksFetched > 0 || importProgress.lastError != null) {
                    item {
                        val hasError = importProgress.lastError != null
                        RexGlassCard(
                            tint = if (hasError) RexColors.CrimsonRose.copy(alpha = 0.16f) else env.accentColor.copy(alpha = 0.10f),
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        importProgress.statusText.ifBlank { "Sync Status" },
                                        style = MaterialTheme.typography.titleMedium,
                                        color = RexColors.TextPrimary,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (importProgress.isImporting && importProgress.totalPlaylists > 0) {
                                        Text(
                                            "${importProgress.completedPlaylists}/${importProgress.totalPlaylists}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = RexColors.EmeraldGlow
                                        )
                                    }
                                }
                                if (importProgress.isImporting) {
                                    if (importProgress.totalPlaylists > 0) {
                                        val frac = (importProgress.completedPlaylists.toFloat() / importProgress.totalPlaylists.toFloat()).coerceIn(0f, 1f)
                                        LinearProgressIndicator(
                                            progress = { frac },
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    } else {
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                    }
                                    Text(
                                        "Importing your full library cleanly (${importProgress.totalTracksFetched} tracks staged so far) — playlists and tracks will appear together once ready.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RexColors.TextSecondary
                                    )
                                }
                                importProgress.lastError?.let { err ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.Warning,
                                            contentDescription = null,
                                            tint = RexColors.CrimsonRose,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(err, style = MaterialTheme.typography.bodyMedium, color = RexColors.CrimsonRose)
                                    }
                                }
                            }
                        }
                    }
                }

                // Wait until the full library finishes importing before showing Playlists & Songs cards so nothing jumps mid-sync
                if (!importProgress.isImporting && spotifyPlaylists.isNotEmpty()) {
                    item(key = "spotify_playlists_pill") {
                        val playlistArrowRotation by animateFloatAsState(
                            targetValue = if (playlistsExpanded) 180f else 0f,
                            label = "playlists_arrow"
                        )
                        RexGlassCard(
                            shape = RoundedCornerShape(28.dp),
                            tint = if (playlistsExpanded) RexColors.EmeraldGlow.copy(alpha = 0.14f) else Color(0xFF0E1628).copy(alpha = 0.54f),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(22.dp))
                                        .clickable { playlistsExpanded = !playlistsExpanded }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(RexColors.EmeraldGlow.copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.AutoMirrored.Rounded.QueueMusic,
                                                contentDescription = null,
                                                tint = RexColors.EmeraldGlow,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                        Column {
                                            Text(
                                                "Playlists (${spotifyPlaylists.size})",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            val subtitle = activePlaylist?.let {
                                                "Inspecting: ${it.name} • ${enabledPlaylistIds.size} checked"
                                            } ?: "${enabledPlaylistIds.size} selected • Tap to expand & pick playlists"
                                            Text(
                                                subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (activePlaylist != null) RexColors.EmeraldGlow else RexColors.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(RexColors.TextSecondary.copy(alpha = 0.14f))
                                            .clickable { playlistsExpanded = !playlistsExpanded },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = if (playlistsExpanded) "Collapse playlists" else "Expand playlists",
                                            tint = RexColors.TextPrimary,
                                            modifier = Modifier.rotate(playlistArrowRotation)
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = playlistsExpanded,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "${enabledPlaylistIds.size} of ${spotifyPlaylists.size} playlists selected",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = RexColors.TextSecondary,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (filterPlaylistId != null) {
                                                TextButton(
                                                    onClick = { filterPlaylistId = null },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                                ) {
                                                    Text("Show All")
                                                }
                                            }
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = { viewModel.setAllPlaylistsSelected(true) },
                                                enabled = enabledPlaylistIds.size < spotifyPlaylists.size,
                                                modifier = Modifier.weight(1f),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                            ) {
                                                Text("Select All (${spotifyPlaylists.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            OutlinedButton(
                                                onClick = { viewModel.setAllPlaylistsSelected(false) },
                                                enabled = enabledPlaylistIds.isNotEmpty(),
                                                modifier = Modifier.weight(1f),
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                            ) {
                                                Text("Deselect All", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }

                                        LazyColumn(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(max = 260.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            items(spotifyPlaylists, key = { "dl_pl_${it.spotifyId}" }) { pl ->
                                                val isLiked = pl.spotifyId == SpotifyImportRepository.LIKED_SONGS_PLAYLIST_ID
                                                val isFiltered = filterPlaylistId == pl.spotifyId
                                                val rowBg = if (isFiltered) {
                                                    env.accentColor.copy(alpha = 0.18f)
                                                } else {
                                                    RexColors.TextSecondary.copy(alpha = 0.08f)
                                                }
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(18.dp))
                                                        .background(rowBg)
                                                        .border(
                                                            width = 1.dp,
                                                            color = if (isFiltered) env.accentColor.copy(alpha = 0.55f) else RexColors.SpecularBorder,
                                                            shape = RoundedCornerShape(18.dp)
                                                        )
                                                        .clickable {
                                                            filterPlaylistId = if (isFiltered) null else pl.spotifyId
                                                        }
                                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Checkbox(
                                                        checked = pl.selectedForImport,
                                                        onCheckedChange = { checked ->
                                                            viewModel.setPlaylistSelected(pl.spotifyId, checked)
                                                        }
                                                    )
                                                    if (isLiked) {
                                                        Icon(
                                                            Icons.Rounded.Favorite,
                                                            contentDescription = null,
                                                            tint = RexColors.CrimsonRose,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                        Spacer(Modifier.width(6.dp))
                                                    }
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            pl.name,
                                                            style = MaterialTheme.typography.titleSmall,
                                                            color = RexColors.TextPrimary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        val destTag = if (isLiked) "Root Folder • Favorites" else "Playlist Folder & Library"
                                                        Text(
                                                            "${pl.totalTracks} tracks • $destTag",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = if (isFiltered) env.accentColor else RexColors.TextSecondary,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Spacer(Modifier.width(6.dp))
                                                    OutlinedButton(
                                                        onClick = {
                                                            playlistsExpanded = false
                                                            songsExpanded = false
                                                            queueExpanded = true
                                                            viewModel.enqueuePlaylistFromDownloads(pl.spotifyId, pl.name)
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                                    ) {
                                                        Icon(Icons.Rounded.Download, null, modifier = Modifier.size(14.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text("Queue")
                                                    }
                                                }
                                            }
                                        }

                                        RexLiquidButton(
                                            onClick = {
                                                playlistsExpanded = false
                                                songsExpanded = false
                                                queueExpanded = true
                                                viewModel.enqueueSelectedPlaylists(enabledPlaylistIds)
                                            },
                                            enabled = enabledPlaylistIds.isNotEmpty(),
                                            tint = RexColors.EmeraldGlow,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Icon(Icons.Rounded.CloudDownload, null, tint = Color.White)
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "Add Selected Playlists to Queue (${enabledPlaylistIds.size})",
                                                color = Color.White,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 2) Compact Pill Dropdown for Selected Songs (right below Playlists pill)
                if (!importProgress.isImporting && (spotifyPlaylists.isNotEmpty() || spotifyCandidates.isNotEmpty())) {
                    item(key = "spotify_songs_pill") {
                        val songsArrowRotation by animateFloatAsState(
                            targetValue = if (songsExpanded) 180f else 0f,
                            label = "songs_arrow"
                        )
                        val pendingSelectableIds = remember(displayedCandidates) {
                            displayedCandidates.filter { it.matchedLocalTrackId == null }.map { it.id }
                        }
                        val alreadyInLibCount = remember(displayedCandidates) {
                            displayedCandidates.count { it.matchedLocalTrackId != null }
                        }
                        RexGlassCard(
                            shape = RoundedCornerShape(28.dp),
                            tint = if (songsExpanded) env.accentColor.copy(alpha = 0.16f) else Color(0xFF0E1628).copy(alpha = 0.54f),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(22.dp))
                                        .clickable { songsExpanded = !songsExpanded }
                                        .padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(36.dp)
                                                .clip(CircleShape)
                                                .background(env.accentColor.copy(alpha = 0.18f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                Icons.Rounded.MusicNote,
                                                contentDescription = null,
                                                tint = env.accentColor,
                                                modifier = Modifier.size(19.dp)
                                            )
                                        }
                                        Column {
                                            Text(
                                                "Selected Songs ($readyToAcquire)",
                                                style = MaterialTheme.typography.titleMedium,
                                                color = RexColors.TextPrimary
                                            )
                                            val scopeText = activePlaylist?.name ?: if (enabledPlaylistIds.isNotEmpty()) "Checked Playlists" else "All Synced Tracks"
                                            val songSummary = if (displayedCandidates.isEmpty()) {
                                                "No synced songs yet — tap Sync Library above"
                                            } else {
                                                "$readyToAcquire selected in $scopeText • $alreadyInLibCount in library"
                                            }
                                            Text(
                                                songSummary,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = RexColors.TextSecondary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(RexColors.TextSecondary.copy(alpha = 0.14f))
                                            .clickable { songsExpanded = !songsExpanded },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            Icons.Rounded.KeyboardArrowDown,
                                            contentDescription = if (songsExpanded) "Collapse selected songs" else "Expand selected songs",
                                            tint = RexColors.TextPrimary,
                                            modifier = Modifier.rotate(songsArrowRotation)
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = songsExpanded,
                                    enter = fadeIn() + expandVertically(),
                                    exit = fadeOut() + shrinkVertically()
                                ) {
                                    if (displayedCandidates.isEmpty()) {
                                        Text(
                                            "No tracks loaded for this selection yet. Tap a playlist above or run Sync Library.",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = RexColors.TextSecondary,
                                            modifier = Modifier.padding(vertical = 4.dp)
                                        )
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            if (pendingSelectableIds.isNotEmpty()) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        "${displayedCandidates.size} tracks listed • $readyToAcquire selected",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = RexColors.TextSecondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            viewModel.setAllDisplayedCandidatesApproved(
                                                                filterPlaylistId = filterPlaylistId,
                                                                enabledPlaylistIds = enabledPlaylistIds,
                                                                approved = true
                                                            )
                                                        },
                                                        enabled = readyToAcquire < pendingSelectableIds.size,
                                                        modifier = Modifier.weight(1f),
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                                    ) {
                                                        Text("Select All (${pendingSelectableIds.size})", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                    OutlinedButton(
                                                        onClick = {
                                                            viewModel.setAllDisplayedCandidatesApproved(
                                                                filterPlaylistId = filterPlaylistId,
                                                                enabledPlaylistIds = enabledPlaylistIds,
                                                                approved = false
                                                            )
                                                        },
                                                        enabled = readyToAcquire > 0,
                                                        modifier = Modifier.weight(1f),
                                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                                                    ) {
                                                        Text("Deselect All", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    }
                                                }
                                            }

                                            LazyColumn(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(max = 280.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                items(displayedCandidates, key = { "dl_cand_${it.id}" }) { cand ->
                                                    val inLib = cand.matchedLocalTrackId != null
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clip(RoundedCornerShape(16.dp))
                                                            .background(RexColors.TextSecondary.copy(alpha = 0.08f))
                                                            .clickable(enabled = !inLib) {
                                                                viewModel.setCandidateApproved(cand.id, !cand.approvedForDownload)
                                                            }
                                                            .padding(horizontal = 8.dp, vertical = 6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        if (inLib) {
                                                            Icon(
                                                                Icons.Rounded.CheckCircle,
                                                                "In Library",
                                                                tint = RexColors.EmeraldGlow,
                                                                modifier = Modifier.padding(horizontal = 10.dp).size(20.dp)
                                                            )
                                                        } else {
                                                            Checkbox(
                                                                checked = cand.approvedForDownload,
                                                                onCheckedChange = { viewModel.setCandidateApproved(cand.id, it) }
                                                            )
                                                        }
                                                        Spacer(Modifier.width(6.dp))
                                                        Column(Modifier.weight(1f)) {
                                                            Text(
                                                                cand.title,
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = FontWeight.Medium,
                                                                color = RexColors.TextPrimary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            val sub = buildString {
                                                                append(cand.artist)
                                                                if (cand.album.isNotBlank()) append(" • ${cand.album}")
                                                            }
                                                            Text(
                                                                sub,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = RexColors.TextSecondary,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                        if (inLib) {
                                                            Text(
                                                                "Saved",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = RexColors.EmeraldGlow
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            RexLiquidButton(
                                                onClick = {
                                                    playlistsExpanded = false
                                                    songsExpanded = false
                                                    queueExpanded = true
                                                    viewModel.enqueueApprovedTracks(
                                                        candidates = displayedCandidates,
                                                        selectedPlaylistName = activePlaylist?.name
                                                    )
                                                },
                                                enabled = readyToAcquire > 0,
                                                tint = env.accentColor,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Icon(Icons.Rounded.CloudDownload, null, tint = Color.White)
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = "Add Selected Songs to Queue ($readyToAcquire)",
                                                    color = Color.White,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3) Format & Primary Download Action (closes dropdowns & opens Queue automatically)
                    item(key = "spotify_download_action") {
                        RexGlassCard(
                            shape = RoundedCornerShape(26.dp),
                            tint = RexColors.EmeraldGlow.copy(alpha = 0.14f),
                            contentPadding = PaddingValues(14.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                DownloadFormatAndQualitySelector(
                                    selectedFormat = selectedFormat,
                                    selectedQuality = selectedQuality,
                                    onSelectFormat = { fmt ->
                                        selectedFormat = fmt
                                        viewModel.setPreferredDownloadFormat(fmt)
                                        if (fmt == "flac" && selectedQuality == DownloadAudioQuality.LOW) {
                                            selectedQuality = DownloadAudioQuality.HIGH
                                            viewModel.setPreferredDownloadQuality(DownloadAudioQuality.HIGH)
                                        }
                                    },
                                    onSelectQuality = { qual ->
                                        selectedQuality = qual
                                        viewModel.setPreferredDownloadQuality(qual)
                                        if (qual == DownloadAudioQuality.LOW) {
                                            selectedFormat = "mp3"
                                            viewModel.setPreferredDownloadFormat("mp3")
                                        }
                                    }
                                )

                                val spActionTag = if (selectedQuality == DownloadAudioQuality.LOW) {
                                    "Low Quality MP3"
                                } else {
                                    "High Quality ${selectedFormat.uppercase()}"
                                }
                                val downloadSongsSelected = readyToAcquire > 0
                                val downloadPlaylistsSelected = enabledPlaylistIds.isNotEmpty()
                                val downloadLabel = when {
                                    downloadSongsSelected && activePlaylist != null ->
                                        "Add Selected Songs • ${activePlaylist.name} ($readyToAcquire) • $spActionTag"
                                    downloadSongsSelected ->
                                        "Add Selected Songs to Queue ($readyToAcquire) • $spActionTag"
                                    downloadPlaylistsSelected ->
                                        "Add Selected Playlists to Queue (${enabledPlaylistIds.size}) • $spActionTag"
                                    else ->
                                        "Select playlists or songs above to queue • $spActionTag"
                                }

                                RexLiquidButton(
                                    onClick = {
                                        playlistsExpanded = false
                                        songsExpanded = false
                                        queueExpanded = true
                                        if (downloadSongsSelected) {
                                            viewModel.enqueueApprovedTracks(
                                                candidates = displayedCandidates,
                                                selectedPlaylistName = activePlaylist?.name
                                            )
                                        } else {
                                            viewModel.enqueueSelectedPlaylists(enabledPlaylistIds)
                                        }
                                    },
                                    enabled = downloadSongsSelected || downloadPlaylistsSelected,
                                    tint = RexColors.EmeraldGlow,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.CloudDownload, null, tint = Color.White)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        downloadLabel,
                                        color = Color.White,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Download Queue Section (Right below Selected Songs / Download button)
        item(key = "download_queue_header") {
            val queueArrowRotation by animateFloatAsState(
                targetValue = if (queueExpanded) 180f else 0f,
                label = "queue_arrow"
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .clickable { queueExpanded = !queueExpanded }
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Download Queue (${jobs.size})", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                        if (jobs.isNotEmpty()) {
                            Text(
                                "$runningCount downloading • $queuedCount queued • $completedCount saved • $pausedOrFailedCount paused/failed",
                                style = MaterialTheme.typography.labelSmall,
                                color = RexColors.TextSecondary
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (jobs.isNotEmpty()) {
                            IconButton(onClick = { viewModel.clearFinishedDownloads() }) {
                                Icon(Icons.Rounded.ClearAll, "Clear finished", tint = RexColors.TextSecondary)
                            }
                            IconButton(onClick = { showDeleteQueueConfirm = true }) {
                                Icon(Icons.Rounded.DeleteSweep, "Delete entire queue", tint = RexColors.CrimsonRose)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(RexColors.TextSecondary.copy(alpha = 0.14f))
                                .clickable { queueExpanded = !queueExpanded },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                Icons.Rounded.KeyboardArrowDown,
                                contentDescription = if (queueExpanded) "Collapse queue" else "Expand queue",
                                tint = RexColors.TextPrimary,
                                modifier = Modifier.rotate(queueArrowRotation)
                            )
                        }
                    }
                }

                if (queueExpanded && jobs.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (activeCount > 0) {
                            item {
                                OutlinedButton(onClick = { viewModel.pauseAllDownloads() }) {
                                    Icon(Icons.Rounded.Pause, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Pause All ($activeCount)")
                                }
                            }
                        }
                        if (pausedOrFailedCount > 0) {
                            item {
                                Button(
                                    onClick = { viewModel.resumeAllDownloads() },
                                    colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Resume / Retry ($pausedOrFailedCount)")
                                }
                            }
                        }
                        item {
                            OutlinedButton(
                                onClick = { showDeleteQueueConfirm = true },
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = RexColors.CrimsonRose)
                            ) {
                                Icon(Icons.Rounded.DeleteSweep, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Delete Queue (${jobs.size})")
                            }
                        }
                    }
                }
            }
        }

        if (queueExpanded && jobs.isEmpty()) {
            item {
                RexGlassCard {
                    Text(
                        "Paste any Spotify track, album, or playlist link above, or connect Spotify under Spotify Account. Downloads queue right here.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary
                    )
                }
            }
        } else if (queueExpanded) {
            items(jobs, key = { it.id }) { job ->
                val queueNumber = queueOrderMap[job.id]
                RexGlassCard(contentPadding = PaddingValues(12.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RexArtwork(
                                artworkUri = job.artworkUrl,
                                title = job.title,
                                size = 46.dp,
                                cornerRadius = 10.dp
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(job.title, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = buildString {
                                    append(job.artist)
                                    if (job.album.isNotBlank()) append(" • ${job.album}")
                                    append(" • ${job.format.uppercase()}")
                                    append(" • ${if (job.quality == DownloadAudioQuality.LOW) "Low" else "High"}")
                                }
                                Text(sub, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                val badgeLabel = if (queueNumber != null && job.status == DownloadJobStatus.QUEUED) {
                                    "Queued #$queueNumber"
                                } else {
                                    job.status.label
                                }
                                Text(
                                    text = badgeLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = when (job.status) {
                                        DownloadJobStatus.COMPLETED -> RexColors.EmeraldGlow
                                        DownloadJobStatus.FAILED -> RexColors.CrimsonRose
                                        DownloadJobStatus.PAUSED -> RexColors.WarmAmber
                                        else -> RexColors.IceCyan
                                    }
                                )
                            }
                        }

                        if (job.status == DownloadJobStatus.QUEUED ||
                            job.status == DownloadJobStatus.MATCHING ||
                            job.status == DownloadJobStatus.DOWNLOADING ||
                            job.status == DownloadJobStatus.PROCESSING
                        ) {
                            LinearProgressIndicator(
                                progress = { job.progress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        val statusDetail = job.errorMessage ?: job.message
                        if (statusDetail.isNotBlank()) {
                            Text(
                                text = statusDetail,
                                style = MaterialTheme.typography.labelSmall,
                                color = when (job.status) {
                                    DownloadJobStatus.FAILED -> RexColors.CrimsonRose
                                    DownloadJobStatus.PAUSED -> RexColors.WarmAmber
                                    else -> RexColors.TextSecondary
                                },
                                maxLines = if (job.status == DownloadJobStatus.FAILED) 4 else 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (job.status == DownloadJobStatus.COMPLETED) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = RexColors.EmeraldGlow, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Saved to Library", color = RexColors.EmeraldGlow, style = MaterialTheme.typography.labelLarge)
                                }
                                val trackId = job.importedTrackId
                                if (trackId != null) {
                                    RexLiquidIconCircle(
                                        onClick = { onPlayImportedTrack(trackId) },
                                        size = 38.dp,
                                        tint = RexColors.EmeraldGlow.copy(alpha = 0.72f),
                                        isOverlaySurface = false
                                    ) {
                                        Icon(Icons.Rounded.PlayArrow, "Play Downloaded Track", tint = Color.White)
                                    }
                                    Spacer(Modifier.width(4.dp))
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }

                            if (job.status == DownloadJobStatus.MATCHING ||
                                job.status == DownloadJobStatus.DOWNLOADING ||
                                job.status == DownloadJobStatus.PROCESSING ||
                                job.status == DownloadJobStatus.QUEUED
                            ) {
                                IconButton(onClick = { viewModel.pauseDownload(job.id) }) {
                                    Icon(Icons.Rounded.Pause, "Pause", tint = RexColors.WarmAmber)
                                }
                            }
                            if (job.status == DownloadJobStatus.FAILED ||
                                job.status == DownloadJobStatus.CANCELLED ||
                                job.status == DownloadJobStatus.PAUSED
                            ) {
                                IconButton(onClick = { viewModel.retryDownload(job.id) }) {
                                    Icon(Icons.Rounded.Refresh, "Resume / Retry", tint = RexColors.WarmAmber)
                                }
                            }
                            IconButton(onClick = { viewModel.cancelOrDeleteDownload(job.id) }) {
                                Icon(Icons.Rounded.Delete, "Remove", tint = RexColors.CrimsonRose)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDeleteQueueConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteQueueConfirm = false },
            containerColor = RexColors.DeepSlate,
            titleContentColor = RexColors.TextPrimary,
            textContentColor = RexColors.TextSecondary,
            title = { Text("Delete Entire Queue?") },
            text = {
                Text(
                    "This immediately stops all active downloads and deletes all ${jobs.size} queue items from playlist links and Spotify imports. Songs already saved in your library stay safe."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteQueueConfirm = false
                        viewModel.deleteEntireDownloadQueue()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = RexColors.CrimsonRose)
                ) {
                    Text("Delete All (${jobs.size})", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteQueueConfirm = false }) {
                    Text("Cancel", color = RexColors.TextPrimary)
                }
            }
        )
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
            onDismiss = { viewModel.closeYouTubeLoginDialog() },
            onCapturedSession = { payload -> viewModel.completeYouTubeBrowserLogin(payload) },
            onAutoProbeSession = { payload -> viewModel.tryAutoVerifyYouTubeBrowserSession(payload) }
        )
    }
}

@Composable
private fun DownloadFormatAndQualitySelector(
    selectedFormat: String,
    selectedQuality: DownloadAudioQuality,
    onSelectFormat: (String) -> Unit,
    onSelectQuality: (DownloadAudioQuality) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Music Quality", style = MaterialTheme.typography.labelLarge, color = RexColors.TextSecondary)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(DownloadAudioQuality.entries) { qual ->
                FilterChip(
                    selected = selectedQuality == qual,
                    onClick = { onSelectQuality(qual) },
                    label = { Text(qual.label) }
                )
            }
        }
        Text(
            text = if (selectedQuality == DownloadAudioQuality.LOW) {
                "Compressed ~128 kbps MP3 — saves storage & data when listening without a DAC."
            } else {
                "Highest fidelity lossless FLAC or 320 kbps MP3."
            },
            style = MaterialTheme.typography.labelSmall,
            color = RexColors.TextSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Format", style = MaterialTheme.typography.labelLarge, color = RexColors.TextSecondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("flac", "mp3").forEach { fmt ->
                    val effectiveSelected = if (selectedQuality == DownloadAudioQuality.LOW) {
                        fmt == "mp3"
                    } else {
                        selectedFormat == fmt
                    }
                    FilterChip(
                        selected = effectiveSelected,
                        onClick = { onSelectFormat(fmt) },
                        label = {
                            Text(
                                if (fmt == "mp3" && selectedQuality == DownloadAudioQuality.LOW) "MP3 (128k)"
                                else fmt.uppercase()
                            )
                        }
                    )
                }
            }
        }
    }
}
