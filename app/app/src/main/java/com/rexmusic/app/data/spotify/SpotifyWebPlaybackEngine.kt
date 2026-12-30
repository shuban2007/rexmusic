package com.rexmusic.app.data.spotify

import android.media.MediaDrm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class WebPlaybackReadiness(
    val widevineSupported: Boolean = false,
    val sdkUrl: String = SpotifyWebPlaybackEngine.OFFICIAL_SDK_URL,
    val isReady: Boolean = false,
    val usingFallbackBridge: Boolean = true,
    val summary: String = "Using seamless in-app playback"
)

/**
 * Clean, policy-compliant companion for the official Spotify Web Playback SDK
 * (`https://sdk.scdn.co/spotify-player.js`).
 *
 * Never intercepts `open.spotify.com` tokens or handles DRM licenses directly.
 * Checks device Widevine availability and coordinates seamlessly with [SpotifyAudioMatchBridge]
 * so playback works reliably on both Free and Premium accounts even without the Spotify app.
 */
@Singleton
class SpotifyWebPlaybackEngine @Inject constructor() {

    private val _readiness = MutableStateFlow(WebPlaybackReadiness())
    val readiness: StateFlow<WebPlaybackReadiness> = _readiness.asStateFlow()

    fun checkWidevineCompatibility(
        isPremiumAccount: Boolean,
        isTierUnknown: Boolean = false
    ): WebPlaybackReadiness {
        val supported = runCatching {
            MediaDrm.isCryptoSchemeSupported(WIDEVINE_UUID)
        }.getOrDefault(false)

        val state = when {
            isTierUnknown -> WebPlaybackReadiness(
                widevineSupported = supported,
                isReady = false,
                usingFallbackBridge = true,
                summary = "Account tier pending verification — tap Run Connection Check"
            )
            !isPremiumAccount -> WebPlaybackReadiness(
                widevineSupported = supported,
                isReady = false,
                usingFallbackBridge = true,
                summary = "Spotify Free detected — playing seamlessly via built-in audio engine"
            )
            supported -> WebPlaybackReadiness(
                widevineSupported = true,
                isReady = true,
                usingFallbackBridge = false,
                summary = "Widevine DRM ready — compatible with official Spotify Web Playback SDK"
            )
            else -> WebPlaybackReadiness(
                widevineSupported = false,
                isReady = false,
                usingFallbackBridge = true,
                summary = "Widevine unavailable on this device — using built-in audio fallback"
            )
        }
        _readiness.value = state
        return state
    }

    companion object {
        const val OFFICIAL_SDK_URL = "https://sdk.scdn.co/spotify-player.js"
        private val WIDEVINE_UUID: UUID = UUID(-0x121074568629b532L, -0x5c37d8232ae2de13L)
    }
}
