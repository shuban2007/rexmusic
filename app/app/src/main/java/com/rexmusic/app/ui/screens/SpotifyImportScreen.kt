package com.rexmusic.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.domain.model.MatchStatus
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.SpotifyAndDownloadsViewModel

@Composable
fun SpotifyImportScreen(
    viewModel: SpotifyAndDownloadsViewModel,
    onOpenDownloads: () -> Unit
) {
    val context = LocalContext.current
    val env = LocalRexGlassEnv.current
    val storedClientId by viewModel.spotifyClientId.collectAsStateWithLifecycle()
    val session by viewModel.spotifySession.collectAsStateWithLifecycle()
    val playlists by viewModel.spotifyPlaylists.collectAsStateWithLifecycle()
    val candidates by viewModel.spotifyCandidates.collectAsStateWithLifecycle()
    val importProgress by viewModel.importProgress.collectAsStateWithLifecycle()
    val banner by viewModel.statusBanner.collectAsStateWithLifecycle()

    var clientIdInput by remember { mutableStateOf("") }
    var quickLinkInput by remember { mutableStateOf("") }
    var filterPlaylistId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(storedClientId) {
        if (clientIdInput.isBlank() && storedClientId.isNotBlank()) {
            clientIdInput = storedClientId
        }
    }

    val displayedCandidates = remember(candidates, filterPlaylistId) {
        if (filterPlaylistId == null) candidates else candidates.filter { it.playlistSpotifyId == filterPlaylistId }
    }
    val matchedLocal = displayedCandidates.count { it.matchedLocalTrackId != null }
    val readyToAcquire = displayedCandidates.count { it.matchedLocalTrackId == null && it.approvedForDownload }
    val failedOrMissing = displayedCandidates.count {
        it.matchStatus == MatchStatus.FAILED || it.matchStatus == MatchStatus.MISSING
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = rexChromeBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Spotify Library Import", style = MaterialTheme.typography.headlineMedium, color = RexColors.TextPrimary)
                    Text("OAuth 2.0 PKCE Metadata Sync", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                }
                OutlinedButton(onClick = onOpenDownloads) {
                    Text("Downloads")
                }
            }
        }

        banner?.let { msg ->
            item {
                RexGlassCard(tint = env.accentColor.copy(alpha = 0.22f)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(msg, color = RexColors.TextPrimary, modifier = Modifier.weight(1f))
                        TextButtonDismiss { viewModel.clearBanner() }
                    }
                }
            }
        }

        // Connection Card
        item {
            RexGlassCard(tint = RexColors.EmeraldGlow.copy(alpha = 0.12f)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!session.isConnected) {
                        Text("Connect Spotify Account (Personal Playlists)", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                        Text(
                            "Optional: Your Spotify Developer Client ID is ONLY used to sign in and import your own Liked Songs & playlists. Downloading public Spotify links in Downloads works standalone via spotDL with zero key required.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                        OutlinedTextField(
                            value = clientIdInput,
                            onValueChange = { clientIdInput = it },
                            label = { Text("Spotify Developer Client ID") },
                            placeholder = { Text("Paste Client ID (Redirect: rexmusic://spotify-callback)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = { viewModel.saveSpotifyClientId(clientIdInput) }) {
                                Text("Save ID")
                            }
                            Button(
                                onClick = {
                                    if (clientIdInput.isNotBlank()) {
                                        viewModel.saveSpotifyClientId(clientIdInput)
                                    }
                                    viewModel.connectSpotify(context)
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow)
                            ) {
                                Text("Connect Spotify", color = Color.Black)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("Connected: ${session.displayName}", style = MaterialTheme.typography.titleMedium, color = RexColors.EmeraldGlow)
                                Text("User ID: ${session.spotifyUserId}", style = MaterialTheme.typography.labelSmall, color = RexColors.TextSecondary)
                            }
                            IconButton(onClick = { viewModel.disconnectSpotify() }) {
                                Icon(Icons.Rounded.LinkOff, "Disconnect", tint = RexColors.CrimsonRose)
                            }
                        }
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
                                Text("Re-Match Local")
                            }
                        }
                    }
                }
            }
        }

        if (importProgress.isImporting || importProgress.totalTracksFetched > 0 || importProgress.lastError != null) {
            item {
                RexGlassCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(importProgress.statusText.ifBlank { "Import Status" }, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                        if (importProgress.isImporting) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        Text(
                            "Local matches: $matchedLocal • Approved for acquisition: $readyToAcquire • Missing/Failed: $failedOrMissing",
                            style = MaterialTheme.typography.bodyMedium,
                            color = RexColors.TextSecondary
                        )
                        importProgress.lastError?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = RexColors.CrimsonRose)
                        }
                    }
                }
            }
        }

        // Direct download actions live inside the unified DownloadsScreen (no duplicate page redirect).

        if (!importProgress.isImporting && playlists.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Accessible Playlists (${playlists.size})", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                    if (filterPlaylistId != null) {
                        TextButtonDismiss(label = "Show All") { filterPlaylistId = null }
                    }
                }
            }
            items(playlists, key = { it.spotifyId }) { pl ->
                val isFiltered = filterPlaylistId == pl.spotifyId
                RexGlassCard(
                    tint = if (isFiltered) env.accentColor.copy(alpha = 0.24f) else Color(0xFF0E1628).copy(alpha = 0.58f),
                    contentPadding = PaddingValues(12.dp),
                    onClick = {
                        filterPlaylistId = if (isFiltered) null else pl.spotifyId
                    }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = pl.selectedForImport,
                            onCheckedChange = { viewModel.setPlaylistSelected(pl.spotifyId, it) }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(pl.name, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                "${pl.totalTracks} tracks • ${pl.importedTracks} matched locally" +
                                    if (pl.isPrivate) " • Private" else if (pl.isCollaborative) " • Collab" else "" +
                                    if (isFiltered) " • Filtered" else " • Tap to filter",
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (isFiltered) env.accentColor else RexColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }

        if (displayedCandidates.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val scopeLabel = playlists.firstOrNull { it.spotifyId == filterPlaylistId }?.name ?: "All"
                    Text("$scopeLabel (${displayedCandidates.size})", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Button(
                        onClick = { viewModel.enqueueApprovedTracks(displayedCandidates) },
                        enabled = readyToAcquire > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                    ) {
                        Icon(Icons.Rounded.CloudDownload, null)
                        Spacer(Modifier.width(6.dp))
                        Text("Queue ($readyToAcquire)")
                    }
                }
            }

            items(displayedCandidates.take(150), key = { it.id }) { cand ->
                RexGlassCard(shape = RoundedCornerShape(16.dp), contentPadding = PaddingValues(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (cand.matchedLocalTrackId != null) {
                            Icon(Icons.Rounded.CheckCircle, "Matched", tint = RexColors.EmeraldGlow)
                        } else {
                            Checkbox(
                                checked = cand.approvedForDownload,
                                onCheckedChange = { viewModel.setCandidateApproved(cand.id, it) }
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(cand.title, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${cand.artist} • ${cand.album}", style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val badge = "${cand.matchStatus.label} (${(cand.matchConfidence * 100).toInt()}%) — ${cand.matchNotes}"
                            Text(
                                badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (cand.matchedLocalTrackId != null) RexColors.EmeraldGlow else RexColors.IceCyan,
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

@Composable
private fun TextButtonDismiss(label: String = "Dismiss", onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick) {
        Text(label)
    }
}
