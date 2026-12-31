package com.rexmusic.app.ui.components

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Cookie
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.rexmusic.app.data.youtube.YouTubeMusicInnerTubeParser
import com.rexmusic.app.ui.theme.RexColors
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private const val YTM_SIGN_IN_URL =
    "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"

private const val YTM_ADD_ACCOUNT_URL =
    "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=false&prompt=select_account&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"

private val ALLOWED_GOOGLE_HOSTS = listOf(
    "youtube.com",
    "google.com",
    "accounts.google",
    "googleusercontent.com",
    "googleapis.com",
    "gstatic.com",
    "g.co"
)

data class YouTubeBrowserCapturePayload(
    val cookieHeader: String,
    val visitorData: String = "",
    val clientVersion: String = "",
    val dataSyncId: String = "",
    val authUserIndex: String = "0"
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeMusicLoginDialog(
    isVerifying: Boolean,
    errorMessage: String?,
    clearSessionCookiesOnStart: Boolean = false,
    initialSavedUrl: String = "",
    onAuthUrlChanged: (String) -> Unit = {},
    onCookiesClearedOnce: () -> Unit = {},
    onDismiss: () -> Unit,
    onCapturedSession: (YouTubeBrowserCapturePayload) -> Unit,
    onAutoProbeSession: ((YouTubeBrowserCapturePayload) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboard = LocalClipboardManager.current

    val startUrl = if (clearSessionCookiesOnStart) YTM_ADD_ACCOUNT_URL else YTM_SIGN_IN_URL
    var currentUrl by rememberSaveable {
        mutableStateOf(
            initialSavedUrl.takeIf { it.startsWith("https://") } ?: startUrl
        )
    }
    var loadProgress by remember { mutableIntStateOf(15) }
    var hasCapturedOnce by remember { mutableStateOf(false) }
    var hasDetectedSession by remember { mutableStateOf(false) }
    var webLoadError by remember { mutableStateOf<String?>(null) }
    var showCookieFallback by rememberSaveable { mutableStateOf(false) }
    var manualCookieInput by rememberSaveable { mutableStateOf("") }
    var didClearCookiesOnce by rememberSaveable { mutableStateOf(false) }
    var isCompletingAuthHandoff by remember { mutableStateOf(false) }
    var webViewRebuildNonce by remember { mutableIntStateOf(0) }
    val savedWebViewState = rememberSaveable { Bundle() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun collectMergedYouTubeCookies(): String {
        val cm = CookieManager.getInstance()
        cm.flush()
        val ytmCookie = cm.getCookie("https://music.youtube.com").orEmpty()
        val rootYtCookie = cm.getCookie("https://www.youtube.com").orEmpty()
        return buildString {
            if (rootYtCookie.isNotBlank()) append(rootYtCookie)
            if (ytmCookie.isNotBlank()) {
                if (isNotEmpty()) append("; ")
                append(ytmCookie)
            }
        }
    }

    val latestAutoProbe by rememberUpdatedState(onAutoProbeSession)
    val latestIsVerifying by rememberUpdatedState(isVerifying)
    val latestHasCaptured by rememberUpdatedState(hasCapturedOnce)
    val latestCompleting by rememberUpdatedState(isCompletingAuthHandoff)
    val latestCurrentUrl by rememberUpdatedState(currentUrl)
    val latestClearCookiesOnStart by rememberUpdatedState(clearSessionCookiesOnStart)
    val latestDidClearOnce by rememberUpdatedState(didClearCookiesOnce)

    LaunchedEffect(latestAutoProbe != null) {
        val probeCallback = latestAutoProbe ?: return@LaunchedEffect
        while (true) {
            delay(4_000L)
            if (latestClearCookiesOnStart && !latestDidClearOnce) continue
            if (latestIsVerifying || latestHasCaptured || latestCompleting) continue
            val merged = collectMergedYouTubeCookies()
            val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(merged)
            val hasAuth = YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)
            hasDetectedSession = hasAuth
            if (hasAuth) {
                val urlStr = latestCurrentUrl.ifBlank { "https://music.youtube.com/" }
                val authIdx = runCatching {
                    Regex("[?&]authuser=(\\d+)").find(urlStr)?.groupValues?.getOrNull(1)
                        ?: Regex("/u/(\\d+)/").find(urlStr)?.groupValues?.getOrNull(1)
                        ?: "0"
                }.getOrDefault("0")
                probeCallback(
                    YouTubeBrowserCapturePayload(
                        cookieHeader = YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap),
                        authUserIndex = authIdx
                    )
                )
            }
        }
    }

    fun triggerInAppVerification(view: WebView?, normalizedCookie: String) {
        if (hasCapturedOnce) return
        hasCapturedOnce = true
        isCompletingAuthHandoff = true
        runCatching { view?.stopLoading() }
        if (view != null && view.url?.contains("music.youtube.com", ignoreCase = true) == true) {
            view.evaluateJavascript(
                """
                (function(){
                  try {
                    var c = window.ytcfg;
                    return JSON.stringify({
                      v: c ? (c.get('INNERTUBE_CLIENT_VERSION') || '') : '',
                      vd: c ? (c.get('VISITOR_DATA') || '') : '',
                      ds: c ? (c.get('DATASYNC_ID') || '') : '',
                      idx: c ? String(c.get('SESSION_INDEX') || '0') : '0'
                    });
                  } catch(e) { return '{}'; }
                })();
                """.trimIndent()
            ) { rawResult ->
                val unquoted = rawResult
                    ?.trim()
                    ?.let { s ->
                        if (s.startsWith("\"") && s.endsWith("\"")) {
                            runCatching { Json.decodeFromString<String>(s) }.getOrDefault("{}")
                        } else {
                            s
                        }
                    }
                    ?: "{}"
                val cfgObj = runCatching { Json.parseToJsonElement(unquoted).jsonObject }.getOrNull()
                onCapturedSession(
                    YouTubeBrowserCapturePayload(
                        cookieHeader = normalizedCookie,
                        visitorData = cfgObj?.get("vd")?.jsonPrimitive?.contentOrNull.orEmpty(),
                        clientVersion = cfgObj?.get("v")?.jsonPrimitive?.contentOrNull.orEmpty(),
                        dataSyncId = cfgObj?.get("ds")?.jsonPrimitive?.contentOrNull.orEmpty(),
                        authUserIndex = cfgObj?.get("idx")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "0" }
                    )
                )
            }
        } else {
            onCapturedSession(YouTubeBrowserCapturePayload(cookieHeader = normalizedCookie))
        }
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    fun captureFromWebView(view: WebView?) {
        val mergedCookie = collectMergedYouTubeCookies()
        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(mergedCookie)
        if (!YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)) {
            hasDetectedSession = false
            return
        }
        hasDetectedSession = true
        triggerInAppVerification(view, YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding(),
            color = RexColors.Obsidian
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Authentic Browser Header
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF101828))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Rounded.Close, contentDescription = "Close", tint = Color.White)
                        }
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = null,
                            tint = RexColors.EmeraldGlow,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "YouTube Music Sign-In",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = runCatching { Uri.parse(currentUrl).host }.getOrNull() ?: "accounts.google.com",
                                style = MaterialTheme.typography.labelSmall,
                                color = RexColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(onClick = {
                            webLoadError = null
                            hasCapturedOnce = false
                            webViewRef?.reload()
                        }) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reload", tint = Color.White)
                        }
                        IconButton(onClick = { showCookieFallback = !showCookieFallback }) {
                            Icon(
                                Icons.Rounded.Cookie,
                                contentDescription = "Browser Cookie Import",
                                tint = if (showCookieFallback) RexColors.EmeraldGlow else Color.White
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showCookieFallback = !showCookieFallback },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Rounded.Cookie, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                if (showCookieFallback) "Hide Cookie Paste" else "Cookie Import",
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        if (hasDetectedSession || isVerifying || isCompletingAuthHandoff) {
                            Button(
                                onClick = {
                                    hasCapturedOnce = false
                                    captureFromWebView(webViewRef)
                                },
                                enabled = !isVerifying && !isCompletingAuthHandoff,
                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                if (isVerifying) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.Black
                                    )
                                } else {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = Color.Black, modifier = Modifier.size(15.dp))
                                }
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    if (isVerifying) "Verifying..." else "Finish & Sync",
                                    color = Color.Black,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }

                if (loadProgress in 1..99 || isVerifying || isCompletingAuthHandoff) {
                    LinearProgressIndicator(
                        progress = { if (isVerifying || isCompletingAuthHandoff) 0.9f else loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = RexColors.EmeraldGlow
                    )
                }

                // Clear completion handoff notice (if error arrived, unlock WebView so user can retry)
                val activeNotice = errorMessage ?: webLoadError
                if (!activeNotice.isNullOrBlank()) {
                    isCompletingAuthHandoff = false
                }
                if (!activeNotice.isNullOrBlank()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(RexColors.CrimsonRose.copy(alpha = 0.20f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Rounded.Warning, null, tint = RexColors.CrimsonRose, modifier = Modifier.size(18.dp))
                        Text(
                            text = activeNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            webLoadError = null
                            hasCapturedOnce = false
                            webViewRef?.loadUrl(YTM_SIGN_IN_URL)
                        }) {
                            Text("Retry")
                        }
                    }
                }

                // Optional Passkey / Strict Google Account Cookie Import fallback
                if (showCookieFallback) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF162033))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            "Passkey / External Browser Import",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "If Google requires a passkey or external Chrome login on this account, sign into music.youtube.com in Chrome and paste your session Cookie header or Netscape cookies.txt below:",
                            style = MaterialTheme.typography.bodySmall,
                            color = RexColors.TextSecondary
                        )
                        OutlinedTextField(
                            value = manualCookieInput,
                            onValueChange = { manualCookieInput = it },
                            label = { Text("YouTube Music Cookies (Header or Netscape format)") },
                            maxLines = 3,
                            trailingIcon = {
                                TextButton(onClick = {
                                    val clip = clipboard.getText()?.text.orEmpty()
                                    if (clip.isNotBlank()) manualCookieInput = clip
                                }) {
                                    Text("Paste")
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showCookieFallback = false },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Hide")
                            }
                            Button(
                                onClick = {
                                    if (manualCookieInput.isNotBlank()) {
                                        onCapturedSession(
                                            YouTubeBrowserCapturePayload(cookieHeader = manualCookieInput.trim())
                                        )
                                    }
                                },
                                enabled = manualCookieInput.isNotBlank() && !isVerifying,
                                colors = ButtonDefaults.buttonColors(containerColor = RexColors.EmeraldGlow),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Connect Account", color = Color.Black, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }

                // Embedded Chromium Browser Sign-In Surface
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp))
                ) {
                    key(webViewRebuildNonce) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )

                                    val cookieManager = CookieManager.getInstance()
                                    cookieManager.setAcceptCookie(true)
                                    cookieManager.setAcceptThirdPartyCookies(this, true)
                                    if (clearSessionCookiesOnStart && !didClearCookiesOnce && initialSavedUrl.isBlank()) {
                                        didClearCookiesOnce = true
                                        cookieManager.removeSessionCookies(null)
                                        cookieManager.removeAllCookies(null)
                                        cookieManager.flush()
                                        runCatching { WebStorage.getInstance().deleteAllData() }
                                        onCookiesClearedOnce()
                                    }

                                    val defaultUa = WebSettings.getDefaultUserAgent(ctx)
                                    // Strip only WebView token "; wv" so Google uses the genuine Android Chromium identity without 403 disallowed_useragent
                                    val authenticBrowserUa = defaultUa
                                        .replace("; wv)", ")")
                                        .replace("; wv;", ";")
                                        .replace("; wv ", " ")

                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        databaseEnabled = true
                                        useWideViewPort = true
                                        loadWithOverviewMode = true
                                        builtInZoomControls = true
                                        displayZoomControls = false
                                        setSupportMultipleWindows(true)
                                        javaScriptCanOpenWindowsAutomatically = true
                                        userAgentString = authenticBrowserUa
                                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    }

                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            loadProgress = newProgress
                                        }

                                        override fun onCreateWindow(
                                            view: WebView?,
                                            isDialog: Boolean,
                                            isUserGesture: Boolean,
                                            resultMsg: Message?
                                        ): Boolean {
                                            val hitUrl = view?.hitTestResult?.extra
                                            if (!hitUrl.isNullOrBlank() && hitUrl.startsWith("http")) {
                                                view.loadUrl(hitUrl)
                                                return false
                                            }
                                            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                            val tempWeb = WebView(ctx).apply {
                                                webViewClient = object : WebViewClient() {
                                                    override fun shouldOverrideUrlLoading(
                                                        childView: WebView?,
                                                        request: WebResourceRequest?
                                                    ): Boolean {
                                                        val target = request?.url?.toString()
                                                        if (!target.isNullOrBlank()) {
                                                            view?.loadUrl(target)
                                                        }
                                                        runCatching { childView?.destroy() }
                                                        return true
                                                    }
                                                }
                                            }
                                            transport.webView = tempWeb
                                            resultMsg.sendToTarget()
                                            return true
                                        }
                                    }

                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val targetUri = request?.url ?: return false
                                            val rawUrl = targetUri.toString()
                                            val host = targetUri.host?.lowercase().orEmpty()
                                            val scheme = targetUri.scheme?.lowercase().orEmpty()

                                            // Block ALL direct native app links / custom schemes that jump out into the official YouTube Music app or Chrome
                                            if (scheme in setOf("vnd.youtube", "vnd.youtube.music", "youtube", "youtubemusic")) {
                                                return true
                                            }
                                            if (scheme == "intent") {
                                                runCatching {
                                                    val parsed = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
                                                    val targetPkg = parsed.`package`?.lowercase().orEmpty()
                                                    val fallbackUrl = parsed.getStringExtra("browser_fallback_url")
                                                    val isBlockedYtOrBrowser = "youtube" in targetPkg ||
                                                        "chrome" in targetPkg ||
                                                        "music.youtube.com" in rawUrl.lowercase()
                                                    if (!isBlockedYtOrBrowser && targetPkg == "com.google.android.gms" && parsed.resolveActivity(ctx.packageManager) != null) {
                                                        parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        ctx.startActivity(parsed)
                                                    } else if (!fallbackUrl.isNullOrBlank() && fallbackUrl.startsWith("https://")) {
                                                        val fallbackHost = runCatching { Uri.parse(fallbackUrl).host?.lowercase() }.getOrNull().orEmpty()
                                                        val merged = collectMergedYouTubeCookies()
                                                        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(merged)
                                                        if (fallbackHost == "music.youtube.com" && YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)) {
                                                            triggerInAppVerification(null, YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap))
                                                        } else if (fallbackHost != "music.youtube.com") {
                                                            view?.loadUrl(fallbackUrl)
                                                        }
                                                    }
                                                }
                                                return true
                                            }
                                            if (scheme != "http" && scheme != "https") {
                                                return true
                                            }

                                            // Prevent music.youtube.com / m.youtube.com from loading or firing Universal App Links when auth cookies are already ready
                                            val isMusicDomain = host == "music.youtube.com" || host == "m.youtube.com"
                                            if (isMusicDomain) {
                                                val merged = collectMergedYouTubeCookies()
                                                val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(merged)
                                                val hasAuth = YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)
                                                hasDetectedSession = hasAuth
                                                if (hasAuth) {
                                                    triggerInAppVerification(null, YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap))
                                                    return true
                                                }
                                            }

                                            val isGoogleEcosystem = ALLOWED_GOOGLE_HOSTS.any { allowed ->
                                                host == allowed || host.endsWith(".$allowed")
                                            }
                                            // Keep authentication sandboxed inside RexMusic WebView; never spawn Chrome or YouTube apps
                                            return !isGoogleEcosystem
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            if (url.isNullOrBlank()) return
                                            val parsedUri = runCatching { Uri.parse(url) }.getOrNull()
                                            val host = parsedUri?.host?.lowercase().orEmpty()
                                            if (host == "music.youtube.com" || host == "m.youtube.com") {
                                                val merged = collectMergedYouTubeCookies()
                                                val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(merged)
                                                val hasAuth = YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)
                                                hasDetectedSession = hasAuth
                                                if (hasAuth) {
                                                    runCatching {
                                                        view?.stopLoading()
                                                        view?.loadUrl("about:blank")
                                                    }
                                                    triggerInAppVerification(null, YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap))
                                                    return
                                                }
                                            }
                                            if (!url.equals("about:blank", ignoreCase = true)) {
                                                currentUrl = url
                                                onAuthUrlChanged(url)
                                                webLoadError = null
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            if (!url.isNullOrBlank() && !url.equals("about:blank", ignoreCase = true)) {
                                                currentUrl = url
                                                onAuthUrlChanged(url)
                                            }
                                            val uri = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                            val host = uri?.host?.lowercase().orEmpty()
                                            val merged = collectMergedYouTubeCookies()
                                            val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(merged)
                                            val hasAuth = YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)
                                            hasDetectedSession = hasAuth

                                            val isYouTubeSigninDone = host == "music.youtube.com" ||
                                                host == "m.youtube.com" ||
                                                (host == "www.youtube.com" && uri?.path?.contains("signin") == false)
                                            if (isYouTubeSigninDone && hasAuth && !hasCapturedOnce) {
                                                triggerInAppVerification(view, YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap))
                                            }
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: WebResourceError?
                                        ) {
                                            if (request?.isForMainFrame == true) {
                                                val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                                                    ?: "Network error while loading Google sign-in."
                                                webLoadError = "$desc Please retry or use Cookie Import."
                                            }
                                        }

                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?
                                        ): Boolean {
                                            // Prevent OS/Vivo background WebView renderer reclamation from crashing or restarting MainActivity
                                            runCatching { CookieManager.getInstance().flush() }
                                            webViewRef = null
                                            webViewRebuildNonce++
                                            return true
                                        }
                                    }

                                    webViewRef = this
                                    val restored = if (!savedWebViewState.isEmpty) {
                                        runCatching { restoreState(savedWebViewState) }.getOrNull() != null
                                    } else {
                                        false
                                    }
                                    if (!restored) {
                                        loadUrl(currentUrl.ifBlank { YTM_SIGN_IN_URL })
                                    }
                                }
                            }
                        )
                    }

                    if (isCompletingAuthHandoff || isVerifying) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(RexColors.Obsidian.copy(alpha = 0.94f))
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(
                                color = RexColors.EmeraldGlow,
                                modifier = Modifier.size(44.dp),
                                strokeWidth = 3.5.dp
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = "Verifying YouTube Music Account...",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Saving session securely & syncing your playlists and Liked Songs directly inside RexMusic.",
                                style = MaterialTheme.typography.bodySmall,
                                color = RexColors.TextSecondary
                            )
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    runCatching {
                        CookieManager.getInstance().flush()
                        webViewRef?.let { wv ->
                            wv.url?.takeIf { it.startsWith("https://") }?.let { latest ->
                                currentUrl = latest
                                onAuthUrlChanged(latest)
                            }
                            wv.saveState(savedWebViewState)
                        }
                    }
                }
                Lifecycle.Event.ON_RESUME -> {
                    runCatching {
                        webViewRef?.let { wv ->
                            wv.onResume()
                            wv.resumeTimers()
                        }
                        val merged = collectMergedYouTubeCookies()
                        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(merged)
                        val hasAuth = YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)
                        hasDetectedSession = hasAuth
                        val parsedCurrent = runCatching { Uri.parse(currentUrl) }.getOrNull()
                        val host = parsedCurrent?.host?.lowercase().orEmpty()
                        val isYouTubeRedirectDone = host == "music.youtube.com" ||
                            host == "m.youtube.com" ||
                            (host == "www.youtube.com" && parsedCurrent?.path?.contains("signin") == false)
                        if (isYouTubeRedirectDone && hasAuth && !hasCapturedOnce) {
                            triggerInAppVerification(webViewRef, YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap))
                        }
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                CookieManager.getInstance().flush()
                webViewRef?.stopLoading()
                webViewRef?.destroy()
            }
            webViewRef = null
        }
    }
}
