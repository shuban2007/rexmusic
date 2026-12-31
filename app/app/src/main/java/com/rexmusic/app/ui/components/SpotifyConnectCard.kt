package com.rexmusic.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.rexmusic.app.BuildConfig
import com.rexmusic.app.core.error.RexErrorTranslator
import com.rexmusic.app.core.error.RexUserNotice
import com.rexmusic.app.data.spotify.SpotifyDiagnosticReport
import com.rexmusic.app.data.spotify.SpotifyHealthState
import com.rexmusic.app.domain.model.SpotifyUserSession
import com.rexmusic.app.ui.theme.LocalRexGlassEnv
import com.rexmusic.app.ui.theme.RexColors
import kotlinx.coroutines.delay

const val SPOTIFY_DASHBOARD_URL = "https://developer.spotify.com/dashboard"
const val SPOTIFY_SETUP_GUIDE_URL = "https://rexmusic.antideploy.app/spotify-guide"

/**
 * Pure validation logic for user-supplied Spotify Developer Client IDs.
 * Keeps copy clear and prevents accidental pasting of URLs, Redirect URIs, or whitespace.
 */
object SpotifyClientIdValidator {
    private val HEX_32_REGEX = Regex("^[a-fA-F0-9]{32}$")

    fun validateDraft(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.contains("://") || trimmed.startsWith("http", ignoreCase = true) || trimmed.contains("/")) {
            return "Paste only your Client ID, not a URL or Redirect URI."
        }
        if (trimmed.any { it.isWhitespace() }) {
            return "Client ID cannot contain spaces."
        }
        if (trimmed.length != 32) {
            return "Spotify Client IDs are 32 characters (currently ${trimmed.length})."
        }
        if (!HEX_32_REGEX.matches(trimmed)) {
            return "Use letters a–f and numbers 0–9 from your Spotify app Settings."
        }
        return null
    }

    fun isReadyToConnect(raw: String, hasBuiltInClientId: Boolean): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return hasBuiltInClientId
        return validateDraft(trimmed) == null
    }
}

@Composable
fun SpotifyConnectCard(
    session: SpotifyUserSession,
    savedClientId: String,
    hasBuiltInClientId: Boolean,
    reloginNotice: RexUserNotice?,
    isSyncing: Boolean,
    syncStatusText: String,
    playlistCount: Int,
    modifier: Modifier = Modifier,
    diagnosticReport: SpotifyDiagnosticReport? = null,
    webPlaybackSummary: String? = null,
    statusMessage: String? = null,
    onConnect: (clientIdToSave: String) -> Unit,
    onSaveClientId: (String) -> Unit,
    onSync: () -> Unit,
    onDisconnect: () -> Unit,
    onVerifyConnection: (() -> Unit)? = null,
    onRematch: (() -> Unit)? = null,
    onSwitchToYouTubeMusic: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val env = LocalRexGlassEnv.current
    val onSurfaceTone = if (env.isLightTheme) Color.Black else Color.White
    val emeraldContent = if (RexColors.EmeraldGlow.luminance() > 0.45f) Color(0xFF062115) else Color.White
    val subtleSurface = onSurfaceTone.copy(alpha = if (env.isLightTheme) 0.05f else 0.07f)
    val subtleBorder = BorderStroke(1.dp, onSurfaceTone.copy(alpha = if (env.isLightTheme) 0.09f else 0.12f))

    var clientIdDraft by remember(savedClientId) { mutableStateOf(savedClientId) }
    val draftTrimmed = clientIdDraft.trim()
    val savedTrimmed = savedClientId.trim()
    val hasConfiguredId = hasBuiltInClientId || savedTrimmed.isNotBlank()
    val draftError = remember(clientIdDraft) { SpotifyClientIdValidator.validateDraft(clientIdDraft) }
    val readyToConnect = SpotifyClientIdValidator.isReadyToConnect(clientIdDraft, hasBuiltInClientId)
    val isDirtyAndValid = draftTrimmed.isNotBlank() && draftTrimmed != savedTrimmed && draftError == null

    var showSetupSteps by rememberSaveable(hasConfiguredId) { mutableStateOf(!hasConfiguredId) }
    var showConnectedDetails by rememberSaveable { mutableStateOf(false) }
    var copiedUri by remember { mutableStateOf(false) }

    LaunchedEffect(copiedUri) {
        if (copiedUri) {
            delay(2000L)
            copiedUri = false
        }
    }

    val openUrl: (String) -> Unit = { url ->
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    val copyRedirectUri: () -> Unit = {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(
            ClipData.newPlainText("Spotify Redirect URI", BuildConfig.SPOTIFY_REDIRECT_URI)
        )
        copiedUri = true
    }

    val pasteClientId: () -> Unit = {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        val clipText = cm?.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)
            ?.coerceToText(context)
            ?.toString()
            ?.trim()
            .orEmpty()
        if (clipText.isNotEmpty()) {
            clientIdDraft = clipText
        }
    }

    val cardTint = if (env.isLiquidGlass) {
        val base = if (env.amoledPureBlack) Color(0xFF080D18) else Color(0xFF0E1628)
        when {
            session.isConnected -> RexColors.EmeraldGlow.copy(alpha = 0.18f).compositeOver(base).copy(alpha = 0.56f)
            readyToConnect -> RexColors.EmeraldGlow.copy(alpha = 0.14f).compositeOver(base).copy(alpha = 0.56f)
            else -> RexColors.IceCyan.copy(alpha = 0.14f).compositeOver(base).copy(alpha = 0.56f)
        }
    } else {
        when {
            session.isConnected -> RexColors.EmeraldGlow.copy(alpha = 0.12f)
            readyToConnect -> RexColors.EmeraldGlow.copy(alpha = 0.09f)
            else -> RexColors.IceCyan.copy(alpha = 0.08f)
        }
    }

    RexGlassCard(
        tint = cardTint,
        contentPadding = PaddingValues(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (reloginNotice != null || session.needsReauth) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = RexColors.WarmAmber.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, RexColors.WarmAmber.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = readyToConnect) { onConnect(draftTrimmed) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = RexColors.WarmAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = RexErrorTranslator.SPOTIFY_RELOGIN_MESSAGE,
                            style = MaterialTheme.typography.bodySmall,
                            color = RexColors.TextPrimary,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (!session.isConnected) {
                // Header with honest status pill
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(
                                if (readyToConnect) RexColors.EmeraldGlow.copy(alpha = 0.20f)
                                else RexColors.IceCyan.copy(alpha = 0.16f)
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Rounded.AccountCircle,
                            contentDescription = null,
                            tint = if (readyToConnect) RexColors.EmeraldGlow else RexColors.IceCyan,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Connect Spotify",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = RexColors.TextPrimary
                        )
                        Text(
                            text = "Sync playlists, Liked Songs & Top Mixes",
                            style = MaterialTheme.typography.bodySmall,
                            color = RexColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val (badgeText, badgeColor) = when {
                        draftError != null -> "Check ID" to RexColors.CrimsonRose
                        readyToConnect -> "Ready" to RexColors.EmeraldGlow
                        else -> "Setup" to RexColors.WarmAmber
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(badgeColor.copy(alpha = 0.16f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            maxLines = 1
                        )
                    }
                }

                // Step-by-step Quick Guide (expanded by default until Client ID is saved)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = subtleSurface,
                    border = subtleBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showSetupSteps = !showSetupSteps }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Quick Setup • 3 steps (~2 min)",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.TextPrimary
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = if (showSetupSteps) "Hide" else "Show",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RexColors.TextSecondary
                                )
                                Icon(
                                    if (showSetupSteps) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = if (showSetupSteps) "Hide setup steps" else "Show setup steps",
                                    tint = RexColors.TextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = showSetupSteps,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                HorizontalDivider(color = onSurfaceTone.copy(alpha = 0.08f))

                                // Step 1
                                SetupStepRow(
                                    number = "1",
                                    title = "Create a free Spotify app",
                                    description = "Sign in on the Spotify Dashboard and tap Create app.",
                                    trailing = {
                                        Surface(
                                            shape = CircleShape,
                                            color = RexColors.EmeraldGlow.copy(alpha = 0.16f),
                                            modifier = Modifier.clickable { openUrl(SPOTIFY_DASHBOARD_URL) }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Text(
                                                    text = "Open",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = RexColors.EmeraldGlow
                                                )
                                                Icon(
                                                    Icons.Rounded.OpenInNew,
                                                    contentDescription = "Open Spotify Dashboard",
                                                    tint = RexColors.EmeraldGlow,
                                                    modifier = Modifier.size(12.dp)
                                                )
                                            }
                                        }
                                    }
                                )

                                // Step 2
                                SetupStepRow(
                                    number = "2",
                                    title = "Add Redirect URI & your email",
                                    description = "Check Web API + Web Playback SDK, save this URI, then add your Spotify email under User Management.",
                                    extraContent = {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = onSurfaceTone.copy(alpha = 0.06f),
                                            border = subtleBorder,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { copyRedirectUri() }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = BuildConfig.SPOTIFY_REDIRECT_URI,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                                    color = RexColors.TextPrimary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Icon(
                                                    if (copiedUri) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                                    contentDescription = "Copy Redirect URI",
                                                    tint = if (copiedUri) RexColors.EmeraldGlow else RexColors.IceCyan,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                                Text(
                                                    text = if (copiedUri) "Copied" else "Copy",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = if (copiedUri) RexColors.EmeraldGlow else RexColors.IceCyan
                                                )
                                            }
                                        }
                                    }
                                )

                                // Step 3
                                SetupStepRow(
                                    number = "3",
                                    title = "Paste your Client ID below",
                                    description = "Open App Settings → copy the 32-character Client ID. Leave Client Secret untouched."
                                )

                                HorizontalDivider(color = onSurfaceTone.copy(alpha = 0.08f))

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { openUrl(SPOTIFY_SETUP_GUIDE_URL) }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Full step-by-step guide on website",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = RexColors.IceCyan
                                    )
                                    Icon(
                                        Icons.Rounded.OpenInNew,
                                        contentDescription = "Open setup guide",
                                        tint = RexColors.IceCyan,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Required Client ID field (never labeled optional)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Spotify Client ID",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.TextPrimary
                            )
                            when {
                                draftTrimmed.isNotBlank() && draftTrimmed == savedTrimmed && draftError == null -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Icon(
                                            Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            tint = RexColors.EmeraldGlow,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Text(
                                            text = "Saved",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = RexColors.EmeraldGlow
                                        )
                                    }
                                }
                                !hasBuiltInClientId && draftTrimmed.isBlank() -> {
                                    Text(
                                        text = "Required",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = RexColors.WarmAmber
                                    )
                                }
                            }
                        }

                        if (isDirtyAndValid) {
                            Text(
                                text = "Save",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.IceCyan,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { onSaveClientId(draftTrimmed) }
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = clientIdDraft,
                        onValueChange = { clientIdDraft = it },
                        placeholder = {
                            Text(
                                text = "Paste 32-character Client ID",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        isError = draftError != null,
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                if (readyToConnect) onConnect(draftTrimmed)
                            }
                        ),
                        trailingIcon = {
                            if (clientIdDraft.isEmpty()) {
                                TextButton(
                                    onClick = pasteClientId,
                                    contentPadding = PaddingValues(horizontal = 10.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.ContentPaste,
                                        contentDescription = "Paste Client ID",
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Paste", style = MaterialTheme.typography.labelSmall)
                                }
                            } else {
                                IconButton(onClick = { clientIdDraft = "" }) {
                                    Icon(
                                        Icons.Rounded.Close,
                                        contentDescription = "Clear Client ID",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        },
                        supportingText = {
                            val helperText = when {
                                draftError != null -> draftError
                                isDirtyAndValid -> "Tap Connect Spotify below to save and sign in."
                                savedTrimmed.isNotBlank() && draftTrimmed == savedTrimmed ->
                                    "Stored encrypted on this device. No Client Secret needed."
                                else -> "Required to connect. Stored encrypted on this device."
                            }
                            Text(
                                text = helperText,
                                style = MaterialTheme.typography.labelSmall
                            )
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Single primary CTA (saves Client ID atomically before opening OAuth)
                RexLiquidButton(
                    onClick = { onConnect(draftTrimmed) },
                    enabled = readyToConnect,
                    tint = if (readyToConnect) RexColors.EmeraldGlow else onSurfaceTone.copy(alpha = 0.14f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    val labelColor = if (readyToConnect) emeraldContent else RexColors.TextSecondary
                    Icon(
                        Icons.Rounded.AccountCircle,
                        contentDescription = null,
                        tint = labelColor,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = when {
                            session.needsReauth && readyToConnect -> "Sign in to Spotify again"
                            readyToConnect -> "Connect Spotify"
                            else -> "Enter Client ID to Connect"
                        },
                        color = labelColor,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Never show a contradictory stale "Disconnected" message while connected
                val filteredStatus = statusMessage?.takeUnless {
                    it.contains("Disconnected", ignoreCase = true)
                }
                if (!filteredStatus.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = RexColors.IceCyan.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = filteredStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = RexColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                Text(
                    text = "Sign-in renews every 6 months • No Spotify app required.",
                    style = MaterialTheme.typography.labelSmall,
                    color = RexColors.TextSecondary
                )
            } else {
                // Connected State (clean & calm)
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
                            text = session.displayName.take(1).uppercase().ifBlank { "S" },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = RexColors.EmeraldGlow
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (diagnosticReport?.profileDisplayName?.isNotBlank() == true) {
                                diagnosticReport.profileDisplayName
                            } else {
                                session.displayName.ifBlank { "Spotify Connected" }
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = RexColors.EmeraldGlow,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = buildString {
                            if (session.email.isNotBlank()) append(session.email)
                            if (playlistCount > 0) {
                                if (isNotEmpty()) append(" • ")
                                append("$playlistCount playlists")
                            }
                            if (isEmpty()) {
                                append(
                                    if (diagnosticReport?.overallState == SpotifyHealthState.HEALTHY) "Verified"
                                    else "Connected"
                                )
                            }
                        }
                        Text(
                            text = meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = RexColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val (pillText, pillColor) = when (diagnosticReport?.overallState) {
                        SpotifyHealthState.VALIDATING -> "Checking" to RexColors.IceCyan
                        SpotifyHealthState.HEALTHY -> (
                            if (session.productTier.displayLabel != "Connected") session.productTier.displayLabel else "Verified"
                        ) to RexColors.EmeraldGlow
                        SpotifyHealthState.SETUP_BLOCKED -> "Blocked" to RexColors.CrimsonRose
                        SpotifyHealthState.NEEDS_REAUTH -> "Refresh" to RexColors.WarmAmber
                        SpotifyHealthState.RATE_LIMITED -> "Busy" to RexColors.WarmAmber
                        SpotifyHealthState.NETWORK_OFFLINE -> "Offline" to RexColors.WarmAmber
                        SpotifyHealthState.DEGRADED -> "Needs Fix" to RexColors.WarmAmber
                        else -> session.productTier.displayLabel to RexColors.EmeraldGlow
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(pillColor.copy(alpha = 0.16f))
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = pillText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = pillColor
                        )
                    }
                }

                // Live backend validation status card when any probe fails or needs attention
                if (diagnosticReport != null && diagnosticReport.hasActionableIssue) {
                    val issueTint = if (diagnosticReport.overallState == SpotifyHealthState.SETUP_BLOCKED) {
                        RexColors.CrimsonRose
                    } else {
                        RexColors.WarmAmber
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = issueTint.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, issueTint.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = diagnosticReport.summary.ifBlank { "Spotify sync needs attention" },
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.TextPrimary
                            )
                            val checkLine = buildString {
                                append(if (diagnosticReport.profileOk) "Profile ✓" else "Profile ✗")
                                append("  •  ")
                                append(if (diagnosticReport.likedOk) "Likes ✓" else "Likes ✗")
                                append("  •  ")
                                append(if (diagnosticReport.playlistsOk) "Playlists ✓" else "Playlists ✗")
                                diagnosticReport.lastHttpCode?.let { append("  •  HTTP $it") }
                            }
                            Text(
                                text = checkLine,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = RexColors.TextSecondary
                            )
                            diagnosticReport.recommendedAction?.takeIf { it.isNotBlank() }?.let { rec ->
                                Text(
                                    text = rec,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = issueTint
                                )
                            }
                            if (diagnosticReport.overallState == SpotifyHealthState.RATE_LIMITED && onSwitchToYouTubeMusic != null) {
                                Button(
                                    onClick = onSwitchToYouTubeMusic,
                                    colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text("Switch to YouTube Music", color = Color.Black, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                if (session.requiresScopeUpgrade) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = RexColors.WarmAmber.copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, RexColors.WarmAmber.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Upgrade Spotify permissions for full two-way sync",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = RexColors.WarmAmber
                            )
                            Text(
                                text = "Read-only sync keeps working. Re-approve once to enable live likes, Followed Artists & playlist edits.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                            RexLiquidButton(
                                onClick = { onConnect(draftTrimmed) },
                                tint = RexColors.WarmAmber,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    "Upgrade Permissions",
                                    color = Color.Black,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                if (isSyncing) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = RexColors.EmeraldGlow
                    )
                    Text(
                        text = syncStatusText.ifBlank { "Syncing your Spotify library..." },
                        style = MaterialTheme.typography.labelSmall,
                        color = RexColors.TextSecondary
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onSync,
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RexColors.EmeraldGlow,
                            contentColor = emeraldContent
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Sync Now", fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    if (onRematch != null) {
                        OutlinedButton(onClick = onRematch) {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Match", maxLines = 1)
                        }
                    }
                    OutlinedButton(
                        onClick = onDisconnect,
                        modifier = if (onRematch == null) Modifier.weight(1f) else Modifier
                    ) {
                        Text("Disconnect", color = RexColors.CrimsonRose, maxLines = 1)
                    }
                }

                // Never show a contradictory stale "Disconnected" message while connected
                val filteredStatus = statusMessage?.takeUnless {
                    it.contains("Disconnected", ignoreCase = true)
                }
                if (!filteredStatus.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = RexColors.IceCyan.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = filteredStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = RexColors.TextPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                // Quiet collapsible details so the connected card stays clean
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = subtleSurface,
                    border = subtleBorder,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showConnectedDetails = !showConnectedDetails }
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Connection details & Client ID",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = RexColors.TextSecondary
                            )
                            Icon(
                                if (showConnectedDetails) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                contentDescription = if (showConnectedDetails) "Hide details" else "Show details",
                                tint = RexColors.TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        AnimatedVisibility(
                            visible = showConnectedDetails,
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                HorizontalDivider(color = onSurfaceTone.copy(alpha = 0.08f))
                                if (!webPlaybackSummary.isNullOrBlank()) {
                                    Text(
                                        text = webPlaybackSummary,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = RexColors.IceCyan
                                    )
                                }
                                Text(
                                    text = RexErrorTranslator.SPOTIFY_SETUP_INFO_MESSAGE,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = RexColors.TextSecondary
                                )
                                OutlinedTextField(
                                    value = clientIdDraft,
                                    onValueChange = { clientIdDraft = it },
                                    label = { Text("Spotify Client ID") },
                                    singleLine = true,
                                    isError = draftError != null,
                                    shape = RoundedCornerShape(12.dp),
                                    supportingText = draftError?.let { { Text(it, style = MaterialTheme.typography.labelSmall) } },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { onSaveClientId(draftTrimmed) },
                                        enabled = isDirtyAndValid,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("Update ID", maxLines = 1)
                                    }
                                    OutlinedButton(
                                        onClick = copyRedirectUri,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(if (copiedUri) "Copied URI" else "Copy URI", maxLines = 1)
                                    }
                                }
                                if (onVerifyConnection != null) {
                                    OutlinedButton(
                                        onClick = onVerifyConnection,
                                        enabled = diagnosticReport?.overallState != SpotifyHealthState.VALIDATING,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (diagnosticReport?.overallState == SpotifyHealthState.VALIDATING) "Checking Spotify..."
                                            else "Run Connection Check",
                                            maxLines = 1
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    TextButton(
                                        onClick = { openUrl(SPOTIFY_DASHBOARD_URL) },
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        Text("Spotify Dashboard", style = MaterialTheme.typography.labelSmall)
                                        Spacer(Modifier.width(4.dp))
                                        Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(13.dp))
                                    }
                                    TextButton(
                                        onClick = { openUrl(SPOTIFY_SETUP_GUIDE_URL) },
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        Text("Setup Guide", style = MaterialTheme.typography.labelSmall)
                                        Spacer(Modifier.width(4.dp))
                                        Icon(Icons.Rounded.OpenInNew, null, modifier = Modifier.size(13.dp))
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

@Composable
private fun SetupStepRow(
    number: String,
    title: String,
    description: String,
    trailing: (@Composable () -> Unit)? = null,
    extraContent: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 1.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(RexColors.EmeraldGlow.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = number,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = RexColors.EmeraldGlow
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = RexColors.TextPrimary,
                    modifier = Modifier.weight(1f)
                )
                if (trailing != null) {
                    Spacer(Modifier.width(8.dp))
                    trailing()
                }
            }
            Text(
                text = description,
                style = MaterialTheme.typography.labelSmall,
                color = RexColors.TextSecondary
            )
            if (extraContent != null) {
                Spacer(Modifier.padding(top = 2.dp))
                extraContent()
            }
        }
    }
}
