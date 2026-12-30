package com.rexmusic.app

import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.ViewModelProvider
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.rexmusic.app.audio.playback.RexPlaybackManager
import com.rexmusic.app.service.MusicPlaybackService
import com.rexmusic.app.ui.navigation.RexAppShell
import com.rexmusic.app.ui.viewmodel.SpotifyAndDownloadsViewModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var playbackManager: RexPlaybackManager

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private val openNowPlayingNonce = androidx.compose.runtime.mutableLongStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )

        handleDeepLinkIntent(intent)

        setContent {
            RexAppShell(openNowPlayingNonce = openNowPlayingNonce.longValue)
        }

        // Signal first frame drawn immediately, then bind playback session off-critical-path
        window.decorView.post {
            if (!isFinishing && !isDestroyed) {
                reportFullyDrawn()
            }
        }
        window.decorView.postDelayed({
            if (!isFinishing && !isDestroyed) {
                connectMediaController()
            }
        }, 2000L)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleDeepLinkIntent(intent)
    }

    override fun onDestroy() {
        val shouldKillOnExit = isFinishing && !isChangingConfigurations && playbackManager.killMusicOnExitEnabled
        if (shouldKillOnExit) {
            playbackManager.stopPlaybackOnAppExit()
            runCatching { stopService(Intent(this, MusicPlaybackService::class.java)) }
        }
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onDestroy()
    }

    private fun connectMediaController() {
        runCatching {
            val token = SessionToken(this, ComponentName(this, MusicPlaybackService::class.java))
            controllerFuture = MediaController.Builder(this, token).buildAsync()
        }
    }

    private fun handleDeepLinkIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(MusicPlaybackService.EXTRA_OPEN_NOW_PLAYING, false) == true) {
            openNowPlayingNonce.longValue = System.currentTimeMillis()
            intent.removeExtra(MusicPlaybackService.EXTRA_OPEN_NOW_PLAYING)
        }
        val data = intent?.data ?: return
        if (data.scheme == "rexmusic" && data.host == "spotify-callback") {
            // Clear consumed single-use OAuth redirect URI so configuration changes never replay it
            intent.data = null
            val vm = ViewModelProvider(this)[SpotifyAndDownloadsViewModel::class.java]
            vm.handleSpotifyCallback(data)
        }
    }
}
