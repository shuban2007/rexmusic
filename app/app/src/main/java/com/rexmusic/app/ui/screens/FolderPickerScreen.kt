package com.rexmusic.app.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.domain.model.LibraryScanMode
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.viewmodel.LibraryViewModel

@Composable
fun FolderPickerScreen(
    libraryViewModel: LibraryViewModel,
    onBack: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val folders by libraryViewModel.folders.collectAsStateWithLifecycle()
    val scanMode by libraryViewModel.scanMode.collectAsStateWithLifecycle()
    val scanProgress by libraryViewModel.scanProgress.collectAsStateWithLifecycle()
    val lastSelectedFolderUri by libraryViewModel.lastSelectedFolderUri.collectAsStateWithLifecycle()

    var pendingReauthUri by remember { mutableStateOf<String?>(null) }
    var pickerLaunchError by remember { mutableStateOf<String?>(null) }

    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            pickerLaunchError = null
            if (pendingReauthUri != null) {
                libraryViewModel.reauthorizeFolder(uri)
                pendingReauthUri = null
            } else {
                libraryViewModel.addFolder(uri)
            }
        } else {
            pendingReauthUri = null
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = rexChromeBottomPadding()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
                }
                Text("Music Folders (SAF)", style = MaterialTheme.typography.headlineSmall, color = RexColors.TextPrimary)
            }
        }

        item {
            RexGlassCard(
                tint = if (env.isLiquidGlass) {
                    val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
                    env.accentColor.copy(alpha = 0.20f).compositeOver(base).copy(alpha = 0.56f)
                } else {
                    env.accentColor.copy(alpha = 0.14f)
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Storage Access Framework Indexing", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                    Text(
                        "Add one or more existing music folders. Subfolders are scanned recursively with zero file modification.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                pendingReauthUri = null
                                runCatching {
                                    folderLauncher.launch(lastSelectedFolderUri?.let(Uri::parse))
                                }.onFailure {
                                    pickerLaunchError = "Unable to open system folder picker on this device."
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                        ) {
                            Icon(Icons.Rounded.Add, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Add Music Folder")
                        }
                        OutlinedButton(onClick = { libraryViewModel.rescanAll() }) {
                            Icon(Icons.Rounded.Refresh, null)
                            Spacer(Modifier.width(6.dp))
                            Text("Rescan All")
                        }
                    }
                }
            }
        }

        if (scanProgress.isScanning || scanProgress.indexedTracks > 0 || scanProgress.lastError != null) {
            item {
                RexGlassCard(shape = RoundedCornerShape(18.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (scanProgress.isScanning) {
                                "Scanning: ${scanProgress.currentFolderName}"
                            } else {
                                "Last Scan: ${scanProgress.indexedTracks} indexed (+${scanProgress.addedTracks} / -${scanProgress.removedTracks})"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = RexColors.TextPrimary
                        )
                        if (scanProgress.isScanning) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                "Discovered ${scanProgress.scannedFiles} audio files...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = RexColors.TextSecondary
                            )
                        }
                        val combinedError = pickerLaunchError ?: scanProgress.lastError
                        combinedError?.let { err ->
                            Text(err, style = MaterialTheme.typography.bodyMedium, color = RexColors.CrimsonRose)
                        }
                    }
                }
            }
        }

        item {
            RexGlassCard {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Scan Scope", style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                    LibraryScanMode.entries.forEach { mode ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { libraryViewModel.setScanMode(mode) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = scanMode == mode,
                                onClick = { libraryViewModel.setScanMode(mode) }
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(mode.label, style = MaterialTheme.typography.bodyLarge, color = RexColors.TextPrimary)
                        }
                    }
                }
            }
        }

        if (folders.isEmpty()) {
            item {
                RexGlassCard {
                    Text(
                        "No folders selected yet. Tap 'Add Music Folder' to pick your existing library folder.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = RexColors.TextSecondary
                    )
                }
            }
        } else {
            items(folders, key = { it.uri }) { folder ->
                RexGlassCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (folder.hasValidPermission) Icons.Rounded.Folder else Icons.Rounded.Warning,
                                contentDescription = null,
                                tint = if (folder.hasValidPermission) env.accentColor else RexColors.CrimsonRose
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(folder.displayName, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                                Text(folder.locationSummary, style = MaterialTheme.typography.bodyMedium, color = RexColors.TextSecondary)
                                Text("${folder.trackCount} indexed tracks", style = MaterialTheme.typography.labelSmall, color = RexColors.IceCyan)
                            }
                            IconButton(onClick = { libraryViewModel.rescanFolder(folder.uri) }) {
                                Icon(Icons.Rounded.Refresh, "Rescan folder", tint = RexColors.TextPrimary)
                            }
                            IconButton(onClick = { libraryViewModel.removeFolder(folder.uri) }) {
                                Icon(Icons.Rounded.Delete, "Remove folder", tint = RexColors.CrimsonRose)
                            }
                        }

                        if (!folder.hasValidPermission) {
                            Button(
                                onClick = {
                                    pendingReauthUri = folder.uri
                                    runCatching {
                                        folderLauncher.launch(Uri.parse(folder.uri))
                                    }.onFailure {
                                        pickerLaunchError = "Unable to open reauthorization picker. Remove & re-add this folder instead."
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.CrimsonRose)
                            ) {
                                Text("Reauthorize Revoked Folder Access")
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                TextButton(onClick = { libraryViewModel.setDefaultDownloadFolder(folder.uri) }) {
                                    if (folder.isDefaultDownloadFolder) {
                                        Icon(Icons.Rounded.CheckCircle, null, tint = RexColors.EmeraldGlow)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Default Download Target", color = RexColors.EmeraldGlow)
                                    } else {
                                        Text("Set as Download Target")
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
