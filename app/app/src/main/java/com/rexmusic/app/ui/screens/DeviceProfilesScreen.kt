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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rexmusic.app.domain.model.DeviceAudioProfile
import com.rexmusic.app.domain.model.DeviceTypeCategory
import com.rexmusic.app.ui.components.RexGlassCard
import com.rexmusic.app.ui.components.rexChromeBottomPadding
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import com.rexmusic.app.ui.theme.RexGlassEnvironment
import com.rexmusic.app.ui.viewmodel.AudioLabViewModel

@Composable
fun DeviceProfilesScreen(
    audioLabViewModel: AudioLabViewModel,
    onBack: () -> Unit
) {
    val env = LocalRexGlassEnv.current
    val activeDevice by audioLabViewModel.activeDevice.collectAsStateWithLifecycle()
    val connectedDevices by audioLabViewModel.connectedDevices.collectAsStateWithLifecycle()
    val activeProfile by audioLabViewModel.activeProfile.collectAsStateWithLifecycle()
    val allProfiles by audioLabViewModel.allProfiles.collectAsStateWithLifecycle()
    val autoApply by audioLabViewModel.autoApplyDeviceProfile.collectAsStateWithLifecycle()

    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<DeviceAudioProfile?>(null) }
    var nameInput by remember { mutableStateOf("") }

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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = RexColors.TextPrimary)
                    }
                    Text("Device Sound Profiles", style = MaterialTheme.typography.headlineSmall, color = RexColors.TextPrimary)
                }
                Button(
                    onClick = {
                        nameInput = "${activeDevice.displayName} Custom"
                        showCreateDialog = true
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = env.accentColor)
                ) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(4.dp))
                    Text("New")
                }
            }
        }

        // Connected Active Output Device Card
        item {
            RexGlassCard(tint = deviceCardTint(env, env.accentColor, legacyAlpha = 0.16f, glassWeight = 0.20f)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(deviceIconFor(activeDevice.deviceType), null, tint = env.accentColor)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Connected Output", style = MaterialTheme.typography.labelSmall, color = RexColors.IceCyan)
                            Text(activeDevice.displayName, style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
                            Text(
                                "${activeDevice.deviceType.label} • Key: ${activeDevice.persistentDeviceKey.take(16)}...",
                                style = MaterialTheme.typography.labelSmall,
                                color = RexColors.TextSecondary
                            )
                        }
                    }

                    activeProfile?.let { prof ->
                        Text("Active Profile: ${prof.profileName}", style = MaterialTheme.typography.titleMedium, color = RexColors.EmeraldGlow)
                        EqCurvePreviewCanvas(
                            bandsDb = prof.dspSettings.graphicBandsDb,
                            accent = env.accentColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                        )
                    }

                    ToggleRow(
                        title = "Auto-Apply Sound Profile",
                        subtitle = "Smooth 40ms EQ ramp on device connect without interrupting playback",
                        checked = autoApply
                    ) {
                        audioLabViewModel.setAutoApplyDeviceProfile(it)
                    }

                    if (connectedDevices.size > 1) {
                        Text(
                            "Detected Outputs (${connectedDevices.size}): ${connectedDevices.joinToString { it.displayName }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = RexColors.TextSecondary
                        )
                    }
                }
            }
        }

        item {
            Text("Saved Device Profiles (${allProfiles.size})", style = MaterialTheme.typography.titleLarge, color = RexColors.TextPrimary)
        }

        items(allProfiles, key = { it.id }) { profile ->
            val isActive = activeProfile?.id == profile.id
            RexGlassCard(
                tint = if (isActive) {
                    deviceCardTint(env, RexColors.EmeraldGlow, legacyAlpha = 0.14f, glassWeight = 0.20f)
                } else {
                    RexColors.GlassSurface.copy(alpha = 0.55f)
                }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(deviceIconFor(profile.deviceType), null, tint = if (isActive) RexColors.EmeraldGlow else RexColors.IceCyan)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(profile.profileName, style = MaterialTheme.typography.titleMedium, color = RexColors.TextPrimary)
                            Text(
                                "${profile.deviceName} (${profile.deviceType.label})",
                                style = MaterialTheme.typography.bodyMedium,
                                color = RexColors.TextSecondary
                            )
                        }
                        if (isActive) {
                            Icon(Icons.Rounded.CheckCircle, "Active", tint = RexColors.EmeraldGlow)
                        }
                    }

                    EqCurvePreviewCanvas(
                        bandsDb = profile.dspSettings.graphicBandsDb,
                        accent = if (isActive) RexColors.EmeraldGlow else env.accentColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(onClick = { audioLabViewModel.activateProfile(profile) }) {
                            Text("Apply")
                        }
                        Row {
                            IconButton(onClick = { audioLabViewModel.reassignProfileToCurrentDevice(profile) }) {
                                Icon(Icons.Rounded.Link, "Assign to connected device", tint = RexColors.IceCyan)
                            }
                            IconButton(onClick = {
                                nameInput = profile.profileName
                                renameTarget = profile
                            }) {
                                Icon(Icons.Rounded.Edit, "Rename", tint = RexColors.TextSecondary)
                            }
                            IconButton(onClick = { audioLabViewModel.duplicateProfile(profile) }) {
                                Icon(Icons.Rounded.ContentCopy, "Duplicate", tint = RexColors.TextSecondary)
                            }
                            IconButton(onClick = { audioLabViewModel.resetProfile(profile) }) {
                                Icon(Icons.Rounded.RestartAlt, "Reset", tint = RexColors.TextSecondary)
                            }
                            IconButton(onClick = { audioLabViewModel.deleteProfile(profile) }) {
                                Icon(Icons.Rounded.Delete, "Delete", tint = RexColors.CrimsonRose)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("Create Profile for ${activeDevice.displayName}") },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("Profile Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    audioLabViewModel.createProfileForCurrentDevice(nameInput)
                    showCreateDialog = false
                }) { Text("Create & Apply") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Rename Profile") },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("Profile Name") },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    audioLabViewModel.renameProfile(target, nameInput)
                    renameTarget = null
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) { Text("Cancel") }
            }
        )
    }
}

private fun deviceCardTint(
    env: RexGlassEnvironment,
    accent: Color,
    legacyAlpha: Float,
    glassWeight: Float
): Color = if (env.isLiquidGlass) {
    val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
    accent.copy(alpha = glassWeight).compositeOver(base).copy(alpha = 0.56f)
} else {
    accent.copy(alpha = legacyAlpha)
}

private fun deviceIconFor(category: DeviceTypeCategory) = when (category) {
    DeviceTypeCategory.BLUETOOTH_A2DP,
    DeviceTypeCategory.BLUETOOTH_LE_AUDIO -> Icons.Rounded.BluetoothAudio
    DeviceTypeCategory.USB_DAC,
    DeviceTypeCategory.USB_HEADSET -> Icons.Rounded.Usb
    DeviceTypeCategory.WIRED_HEADPHONES,
    DeviceTypeCategory.WIRED_HEADSET -> Icons.Rounded.Headphones
    else -> Icons.Rounded.Speaker
}
