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
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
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
import androidx.compose.material.icons.rounded.OpenInBrowser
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    onCapturedSession: (YouTubeBrowserCapturePayload) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val clipboard = LocalClipboardManager.current

    var currentUrl by rememberSaveable {
        mutableStateOf(
            initialSavedUrl.takeIf { it.startsWith("https://") } ?: YTM_SIGN_IN_URL
        )
    }
    var loadProgress by remember { mutableIntStateOf(15) }
    var hasCapturedOnce by remember { mutableStateOf(false) }
    var hasDetectedSession by remember { mutableStateOf(false) }
    var webLoadError by remember { mutableStateOf<String?>(null) }
    var showCookieFallback by rememberSaveable { mutableStateOf(false) }
    var manualCookieInput by rememberSaveable { mutableStateOf("") }
    var didClearCookiesOnce by rememberSaveable { mutableStateOf(false) }
    var webViewRebuildNonce by remember { mutableIntStateOf(0) }
    val savedWebViewState = rememberSaveable { Bundle() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    fun captureFromWebView(view: WebView?) {
        val cm = CookieManager.getInstance()
        cm.flush()
        val ytmCookie = cm.getCookie("https://music.youtube.com").orEmpty()
        val rootYtCookie = cm.getCookie("https://www.youtube.com").orEmpty()
        val mergedCookie = buildString {
            if (rootYtCookie.isNotBlank()) append(rootYtCookie)
            if (ytmCookie.isNotBlank()) {
                if (isNotEmpty()) append("; ")
                append(ytmCookie)
            }
        }
        val cookieMap = YouTubeMusicInnerTubeParser.parseCookieInput(mergedCookie)
        if (!YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(cookieMap)) {
            hasDetectedSession = false
            return
        }
        hasDetectedSession = true
        val normalizedCookie = YouTubeMusicInnerTubeParser.serializeCookieHeader(cookieMap)

        if (view != null) {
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
                val version = cfgObj?.get("v")?.jsonPrimitive?.contentOrNull.orEmpty()
                val visitor = cfgObj?.get("vd")?.jsonPrimitive?.contentOrNull.orEmpty()
                val dataSync = cfgObj?.get("ds")?.jsonPrimitive?.contentOrNull.orEmpty()
                val authIdx = cfgObj?.get("idx")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "0" }
                onCapturedSession(
                    YouTubeBrowserCapturePayload(
                        cookieHeader = normalizedCookie,
                        visitorData = visitor,
                        clientVersion = version,
                        dataSyncId = dataSync,
                        authUserIndex = authIdx
                    )
                )
            }
        } else {
            onCapturedSession(YouTubeBrowserCapturePayload(cookieHeader = normalizedCookie))
        }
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
                            onClick = {
                                runCatching {
                                    CustomTabsIntent.Builder()
                                        .setShowTitle(true)
                                        .build()
                                        .launchUrl(context, Uri.parse("https://music.youtube.com"))
                                }
                                showCookieFallback = true
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, null, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open in Chrome", style = MaterialTheme.typography.labelMedium)
                        }

                        if (hasDetectedSession || !isVerifying) {
                            Button(
                                onClick = {
                                    hasCapturedOnce = true
                                    captureFromWebView(webViewRef)
                                },
                                enabled = !isVerifying,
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

                if (loadProgress in 1..99 || isVerifying) {
                    LinearProgressIndicator(
                        progress = { if (isVerifying) 0.9f else loadProgress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                        color = RexColors.EmeraldGlow
                    )
                }

                // Helpful error or fallback guidance banner
                val activeNotice = errorMessage ?: webLoadError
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
                                        cookieManager.removeAllCookies(null)
                                        cookieManager.flush()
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
                                            if (scheme == "intent") {
                                                runCatching {
                                                    val parsed = Intent.parseUri(rawUrl, Intent.URI_INTENT_SCHEME)
                                                    val fallbackUrl = parsed.getStringExtra("browser_fallback_url")
                                                    if (!fallbackUrl.isNullOrBlank() && fallbackUrl.startsWith("https://")) {
                                                        view?.loadUrl(fallbackUrl)
                                                    } else if (parsed.resolveActivity(ctx.packageManager) != null) {
                                                        parsed.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                        ctx.startActivity(parsed)
                                                    }
                                                }
                                                return true
                                            }
                                            if (scheme != "http" && scheme != "https") {
                                                return true
                                            }
                                            val isGoogleEcosystem = ALLOWED_GOOGLE_HOSTS.any { allowed ->
                                                host == allowed || host.endsWith(".$allowed")
                                            }
                                            if (!isGoogleEcosystem) {
                                                runCatching {
                                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, targetUri))
                                                }
                                                return true
                                            }
                                            return false
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            if (!url.isNullOrBlank()) {
                                                currentUrl = url
                                                onAuthUrlChanged(url)
                                                webLoadError = null
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            if (!url.isNullOrBlank()) {
                                                currentUrl = url
                                                onAuthUrlChanged(url)
                                            }
                                            val uri = url?.let { runCatching { Uri.parse(it) }.getOrNull() }
                                            val host = uri?.host?.lowercase().orEmpty()
                                            val cm = CookieManager.getInstance()
                                            cm.flush()
                                            val ytmCookies = cm.getCookie("https://music.youtube.com").orEmpty()
                                            val hasAuth = YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(
                                                YouTubeMusicInnerTubeParser.parseCookieInput(ytmCookies)
                                            )
                                            hasDetectedSession = hasAuth

                                            val isOnMusicHome = host == "music.youtube.com"
                                            if (isOnMusicHome && hasAuth && !hasCapturedOnce) {
                                                hasCapturedOnce = true
                                                captureFromWebView(view)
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
                                                webLoadError = "$desc You can retry or tap Open in Chrome."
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
                        val cm = CookieManager.getInstance()
                        cm.flush()
                        val merged = buildString {
                            cm.getCookie("https://www.youtube.com")?.let { append(it) }
                            cm.getCookie("https://music.youtube.com")?.let {
                                if (isNotEmpty()) append("; ")
                                append(it)
                            }
                        }
                        val hasAuth = YouTubeMusicInnerTubeParser.hasAuthenticatedSessionCookies(
                            YouTubeMusicInnerTubeParser.parseCookieInput(merged)
                        )
                        hasDetectedSession = hasAuth
                        val host = runCatching { Uri.parse(currentUrl).host?.lowercase() }.getOrNull()
                        if (host == "music.youtube.com" && hasAuth && !hasCapturedOnce) {
                            hasCapturedOnce = true
                            captureFromWebView(webViewRef)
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
