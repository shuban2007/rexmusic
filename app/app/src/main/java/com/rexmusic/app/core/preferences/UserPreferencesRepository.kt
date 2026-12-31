package com.rexmusic.app.core.preferences

import android.content.Context
import android.os.Build
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rexmusic.app.domain.model.AlbumVisualizerStyle
import com.rexmusic.app.domain.model.CrossfadeSettings
import com.rexmusic.app.domain.model.DownloadAudioQuality
import com.rexmusic.app.domain.model.DownloaderServerConfig
import com.rexmusic.app.domain.model.DspSettings
import com.rexmusic.app.domain.model.LibraryScanMode
import com.rexmusic.app.domain.model.LiquidGlassQuality
import com.rexmusic.app.domain.model.LyricsProviderPreference
import com.rexmusic.app.domain.model.OnlineStreamQuality
import com.rexmusic.app.domain.model.RepeatMode
import com.rexmusic.app.domain.model.RexAppThemeStyle
import com.rexmusic.app.domain.model.RexThemeColorMode
import com.rexmusic.app.domain.model.SpotifyUserSession
import com.rexmusic.app.domain.model.TrackSortOrder
import com.rexmusic.app.domain.model.PendingYouTubeAuthState
import com.rexmusic.app.domain.model.SavedOnlineCollection
import com.rexmusic.app.data.youtube.YouTubeAccountVaultEngine
import com.rexmusic.app.data.youtube.YouTubeSessionIsolationEngine
import com.rexmusic.app.domain.model.YouTubeAccountSummary
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
import com.rexmusic.app.widget.RexWidgetStyle
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

private val Context.rexDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "rexmusic_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

fun defaultGlassQualityForDevice(): LiquidGlassQuality {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return LiquidGlassQuality.PERFORMANCE
    }
    val isEmulator = Build.FINGERPRINT.contains("generic", ignoreCase = true) ||
        Build.FINGERPRINT.contains("emulator", ignoreCase = true) ||
        Build.HARDWARE.contains("ranchu", ignoreCase = true) ||
        Build.HARDWARE.contains("goldfish", ignoreCase = true) ||
        Build.MODEL.contains("Emulator", ignoreCase = true) ||
        Build.MODEL.contains("sdk_gphone", ignoreCase = true)
    return if (isEmulator) LiquidGlassQuality.PERFORMANCE else LiquidGlassQuality.FULL_REFRACTION
}

data class UserPreferencesSnapshot(
    val scanMode: LibraryScanMode = LibraryScanMode.SELECTED_FOLDERS_ONLY,
    val lastSelectedFolderUri: String? = null,
    val sortOrder: TrackSortOrder = TrackSortOrder.TITLE_ASC,
    val appThemeStyle: RexAppThemeStyle = RexAppThemeStyle.VINYL_STUDIO,
    val themeColorMode: RexThemeColorMode = RexThemeColorMode.SYSTEM,
    val liquidGlassQuality: LiquidGlassQuality = defaultGlassQualityForDevice(),
    val albumVisualizerStyle: AlbumVisualizerStyle = AlbumVisualizerStyle.RADIAL_BARS,
    val visualizerIntensity: Float = 1.0f,
    val amoledPureBlack: Boolean = true,
    val autoApplyDeviceProfile: Boolean = true,
    val reducedMotion: Boolean = false,
    val karaokeModeEnabled: Boolean = true,
    val lyricsLargeFont: Boolean = false,
    val lyricsAutoFetch: Boolean = true,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val lastTrackId: Long? = null,
    val lastPositionMs: Long = 0L,
    val persistedQueueIds: List<Long> = emptyList(),
    val crossfadeSettings: CrossfadeSettings = CrossfadeSettings(),
    val spotifyClientId: String = "",
    val spotifyRateLimitedUntilMs: Long = 0L,
    val spotifySession: SpotifyUserSession = SpotifyUserSession(),
    val youtubeMusicSession: YouTubeMusicAccountSession = YouTubeMusicAccountSession(),
    val youtubeSavedAccounts: List<YouTubeAccountSummary> = emptyList(),
    val youtubeActiveAccountId: String = "",
    val pendingYouTubeAuth: PendingYouTubeAuthState = PendingYouTubeAuthState(),
    val downloaderConfig: DownloaderServerConfig = DownloaderServerConfig(),
    val fallbackDspSettings: DspSettings = DspSettings(),
    val likedSongsPinned: Boolean = true,
    val likedSongsPinnedAtMs: Long = 1L,
    val downloadedPinned: Boolean = true,
    val downloadedPinnedAtMs: Long = 2L,
    val pinnedAlbums: Map<String, Long> = emptyMap(),
    val pinnedArtists: Map<String, Long> = emptyMap(),
    val killMusicOnExit: Boolean = false,
    val autoCheckUpdates: Boolean = true,
    val updateNotificationsEnabled: Boolean = true,
    val lastNotifiedUpdateCode: Int = 0,
    val lastNotifiedUpdateName: String = "",
    val onlineModeEnabled: Boolean = false,
    val activeOnlineSource: String = "YOUTUBE_MUSIC",
    val firstLaunchSourcePickerDone: Boolean = false,
    val onlineStreamQuality: OnlineStreamQuality = OnlineStreamQuality.HIGH_AAC,
    val lyricsProvider: LyricsProviderPreference = LyricsProviderPreference.LRCLIB,
    val deviceFolderPinned: Boolean = true,
    val deviceFolderPinnedAtMs: Long = 3L,
    val shareListeningActivity: Boolean = true,
    val spotifyShareListeningActivity: Boolean = true,
    val pinnedYtPlaylists: Map<String, Long> = emptyMap(),
    val favoriteAlbumKeys: Set<String> = emptySet(),
    val favoritePlaylistKeys: Set<String> = emptySet(),
    val subscribedArtists: Set<String> = emptySet(),
    val savedOnlineCollections: List<SavedOnlineCollection> = emptyList(),
    val widgetStyle: RexWidgetStyle = RexWidgetStyle.MATERIAL_3,
    val widgetColorMode: RexThemeColorMode = RexThemeColorMode.SYSTEM,
    val widgetAmoledPureBlack: Boolean = false
)

data class SpotifyTokens(
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAtMs: Long = 0L
)

@Singleton
class UserPreferencesRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private object Keys {
        val SCAN_MODE = stringPreferencesKey("scan_mode")
        val LAST_FOLDER_URI = stringPreferencesKey("last_folder_uri")
        val SORT_ORDER = stringPreferencesKey("sort_order")
        val APP_THEME_STYLE = stringPreferencesKey("app_theme_style")
        val THEME_COLOR_MODE = stringPreferencesKey("theme_color_mode")
        val WIDGET_STYLE = stringPreferencesKey("widget_style")
        val WIDGET_COLOR_MODE = stringPreferencesKey("widget_color_mode")
        val WIDGET_AMOLED_PURE_BLACK = booleanPreferencesKey("widget_amoled_pure_black")
        val LIQUID_GLASS_QUALITY = stringPreferencesKey("liquid_glass_quality")
        val ALBUM_VISUALIZER_STYLE = stringPreferencesKey("album_visualizer_style")
        val VISUALIZER_INTENSITY = floatPreferencesKey("visualizer_intensity")
        val AMOLED_PURE_BLACK = booleanPreferencesKey("amoled_pure_black")
        val AUTO_APPLY_DEVICE_PROFILE = booleanPreferencesKey("auto_apply_device_profile")
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val KARAOKE_MODE_ENABLED = booleanPreferencesKey("karaoke_mode_enabled")
        val LYRICS_LARGE_FONT = booleanPreferencesKey("lyrics_large_font")
        val LYRICS_AUTO_FETCH = booleanPreferencesKey("lyrics_auto_fetch")

        val SHUFFLE = booleanPreferencesKey("shuffle_enabled")
        val REPEAT = stringPreferencesKey("repeat_mode")
        val LAST_TRACK_ID = longPreferencesKey("last_track_id")
        val LAST_POSITION_MS = longPreferencesKey("last_position_ms")
        val QUEUE_IDS = stringPreferencesKey("persisted_queue_ids")

        val GAPLESS_ENABLED = booleanPreferencesKey("gapless_playback_enabled")
        // Legacy v1.0.51 key kept read-only for seamless upgrade compatibility
        val LEGACY_AUTOMIX_ENABLED = booleanPreferencesKey("automix_enabled")
        val CROSSFADE_ENABLED = booleanPreferencesKey("crossfade_enabled")
        val CROSSFADE_DURATION_SEC = floatPreferencesKey("crossfade_duration_sec")
        val MAX_CROSSFADE_DURATION_SEC = floatPreferencesKey("max_crossfade_duration_sec")
        val AUTO_SKIP_SILENCE = booleanPreferencesKey("auto_skip_silence_enabled")

        val SPOTIFY_CLIENT_ID = stringPreferencesKey("spotify_client_id")
        val SPOTIFY_ACCESS_TOKEN = stringPreferencesKey("spotify_access_token")
        val SPOTIFY_REFRESH_TOKEN = stringPreferencesKey("spotify_refresh_token")
        val SPOTIFY_EXPIRES_AT = longPreferencesKey("spotify_expires_at")
        val SPOTIFY_TOKEN_ISSUED_AT = longPreferencesKey("spotify_token_issued_at")
        val SPOTIFY_IS_CONNECTED = booleanPreferencesKey("spotify_is_connected")
        val SPOTIFY_DISPLAY_NAME = stringPreferencesKey("spotify_display_name")
        val SPOTIFY_USER_ID = stringPreferencesKey("spotify_user_id")
        val SPOTIFY_EMAIL = stringPreferencesKey("spotify_email")
        val SPOTIFY_PRODUCT_TIER = stringPreferencesKey("spotify_product_tier")
        val SPOTIFY_AVATAR_URL = stringPreferencesKey("spotify_avatar_url")
        val SPOTIFY_NEEDS_REAUTH = booleanPreferencesKey("spotify_needs_reauth")
        val SPOTIFY_LAST_SYNC = longPreferencesKey("spotify_last_sync")
        val SPOTIFY_GRANTED_SCOPES = stringPreferencesKey("spotify_granted_scopes")
        val SPOTIFY_REQUIRES_SCOPE_UPGRADE = booleanPreferencesKey("spotify_requires_scope_upgrade")
        val SPOTIFY_LAST_FULL_LIKES_RECONCILE_MS = longPreferencesKey("spotify_last_full_likes_reconcile_ms")
        val SPOTIFY_RATE_LIMITED_UNTIL_MS = longPreferencesKey("spotify_rate_limited_until_ms")
        val ACTIVE_ONLINE_SOURCE = stringPreferencesKey("active_online_source")
        val FIRST_LAUNCH_SOURCE_PICKER_DONE = booleanPreferencesKey("first_launch_source_picker_done")
        val SPOTIFY_LYRICS_DEFAULTS_APPLIED = booleanPreferencesKey("spotify_lyrics_defaults_applied")

        val YTM_COOKIE_HEADER = stringPreferencesKey("ytm_cookie_header")
        val YTM_SAPISID = stringPreferencesKey("ytm_sapisid")
        val YTM_VISITOR_DATA = stringPreferencesKey("ytm_visitor_data")
        val YTM_CLIENT_VERSION = stringPreferencesKey("ytm_client_version")
        val YTM_DATA_SYNC_ID = stringPreferencesKey("ytm_data_sync_id")
        val YTM_PAGE_ID = stringPreferencesKey("ytm_page_id")
        val YTM_AUTH_USER = stringPreferencesKey("ytm_auth_user")
        val YTM_DISPLAY_NAME = stringPreferencesKey("ytm_display_name")
        val YTM_HANDLE = stringPreferencesKey("ytm_handle")
        val YTM_AVATAR_URL = stringPreferencesKey("ytm_avatar_url")
        val YTM_LAST_SYNC = longPreferencesKey("ytm_last_sync")
        val YTM_VERIFIED = booleanPreferencesKey("ytm_verified")
        val YTM_NEEDS_REAUTH = booleanPreferencesKey("ytm_needs_reauth")
        val YTM_SAVED_ACCOUNTS_JSON = stringPreferencesKey("ytm_saved_accounts_json")
        val YTM_ACTIVE_ACCOUNT_ID = stringPreferencesKey("ytm_active_account_id")
        val YTM_ACCOUNT_PREFS_JSON = stringPreferencesKey("ytm_account_prefs_json")
        val YTM_ROOM_OWNER_ACCOUNT_ID = stringPreferencesKey("ytm_room_owner_account_id")

        val YTM_PENDING_ACTIVE = booleanPreferencesKey("ytm_pending_auth_active")
        val YTM_PENDING_SOURCE = stringPreferencesKey("ytm_pending_auth_source")
        val YTM_PENDING_URL = stringPreferencesKey("ytm_pending_auth_url")
        val YTM_PENDING_CLEAR = booleanPreferencesKey("ytm_pending_auth_clear")
        val YTM_PENDING_AT = longPreferencesKey("ytm_pending_auth_at_ms")

        val DOWNLOADER_URL = stringPreferencesKey("downloader_url")
        val DOWNLOADER_TOKEN = stringPreferencesKey("downloader_token")
        val DOWNLOADER_AUTO_IMPORT = booleanPreferencesKey("downloader_auto_import")
        val DOWNLOADER_FORMAT = stringPreferencesKey("downloader_format")
        val DOWNLOADER_QUALITY = stringPreferencesKey("downloader_quality")

        val FALLBACK_DSP_JSON = stringPreferencesKey("fallback_dsp_json")
        val LIKED_SONGS_PINNED = booleanPreferencesKey("liked_songs_pinned")
        val LIKED_SONGS_PINNED_AT = longPreferencesKey("liked_songs_pinned_at_ms")
        val DOWNLOADED_PINNED = booleanPreferencesKey("downloaded_pinned")
        val DOWNLOADED_PINNED_AT = longPreferencesKey("downloaded_pinned_at_ms")
        val PINNED_ALBUMS = stringSetPreferencesKey("pinned_albums_set")
        val PINNED_ARTISTS = stringSetPreferencesKey("pinned_artists_set")
        val KILL_MUSIC_ON_EXIT = booleanPreferencesKey("kill_music_on_exit")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val UPDATE_NOTIFICATIONS_ENABLED = booleanPreferencesKey("update_notifications_enabled")
        val LAST_NOTIFIED_UPDATE_CODE = longPreferencesKey("last_notified_update_code")
        val LAST_NOTIFIED_UPDATE_NAME = stringPreferencesKey("last_notified_update_name")
        val ONLINE_MODE_ENABLED = booleanPreferencesKey("online_mode_enabled")
        val ONLINE_STREAM_QUALITY = stringPreferencesKey("online_stream_quality")
        val LYRICS_PROVIDER = stringPreferencesKey("lyrics_provider_preference")
        val DEVICE_FOLDER_PINNED = booleanPreferencesKey("device_folder_pinned")
        val DEVICE_FOLDER_PINNED_AT = longPreferencesKey("device_folder_pinned_at_ms")
        val SHARE_LISTENING_ACTIVITY = booleanPreferencesKey("share_listening_activity")
        val SPOTIFY_SHARE_LISTENING_ACTIVITY = booleanPreferencesKey("spotify_share_listening_activity")
        val PINNED_YT_PLAYLISTS = stringSetPreferencesKey("pinned_yt_playlists_set")
        val FAVORITE_ALBUM_KEYS = stringSetPreferencesKey("favorite_album_keys_set")
        val FAVORITE_PLAYLIST_KEYS = stringSetPreferencesKey("favorite_playlist_keys_set")
        val SUBSCRIBED_ARTISTS = stringSetPreferencesKey("subscribed_artists_set")
        val SAVED_ONLINE_COLLECTIONS_JSON = stringPreferencesKey("saved_online_collections_json")
    }

    private val safePrefsData: Flow<Preferences> = context.rexDataStore.data.catch { err ->
        if (err is CancellationException) throw err
        if (err is IOException || err is CorruptionException) {
            emit(emptyPreferences())
        } else {
            emit(emptyPreferences())
        }
    }

    private fun Preferences.safeString(key: Preferences.Key<String>): String? =
        runCatching { this[key] }.getOrNull()

    private fun Preferences.safeBoolean(key: Preferences.Key<Boolean>): Boolean? =
        runCatching { this[key] }.getOrNull()

    private fun Preferences.safeLong(key: Preferences.Key<Long>): Long? =
        runCatching { this[key] }.getOrNull()

    private fun Preferences.safeFloat(key: Preferences.Key<Float>): Float? =
        runCatching { this[key] }.getOrNull()

    private fun Preferences.safeStringSet(key: Preferences.Key<Set<String>>): Set<String>? =
        runCatching { this[key] }.getOrNull()

    val preferences: Flow<UserPreferencesSnapshot> = safePrefsData.map { prefs ->
        val queueIds = prefs.safeString(Keys.QUEUE_IDS)
            ?.split(',')
            ?.mapNotNull { it.toLongOrNull() }
            ?: emptyList()

        val fallbackDsp = prefs.safeString(Keys.FALLBACK_DSP_JSON)?.let { raw ->
            runCatching { json.decodeFromString<DspSettings>(raw) }.getOrNull()
        } ?: DspSettings()

        val resolvedAppThemeStyle = prefs.safeString(Keys.APP_THEME_STYLE)?.let {
            runCatching { RexAppThemeStyle.valueOf(it) }.getOrNull()
        } ?: RexAppThemeStyle.VINYL_STUDIO
        val resolvedWidgetStyle = prefs.safeString(Keys.WIDGET_STYLE)?.let {
            RexWidgetStyle.fromRaw(it)
        } ?: RexWidgetStyle.MATERIAL_3
        val resolvedWidgetColorMode = prefs.safeString(Keys.WIDGET_COLOR_MODE)?.let {
            runCatching { RexThemeColorMode.valueOf(it) }.getOrNull()
        } ?: RexThemeColorMode.SYSTEM
        val resolvedWidgetAmoled = prefs.safeBoolean(Keys.WIDGET_AMOLED_PURE_BLACK) ?: false

        UserPreferencesSnapshot(
            scanMode = prefs.safeString(Keys.SCAN_MODE)?.let {
                runCatching { LibraryScanMode.valueOf(it) }.getOrNull()
            } ?: LibraryScanMode.SELECTED_FOLDERS_ONLY,
            lastSelectedFolderUri = prefs.safeString(Keys.LAST_FOLDER_URI),
            sortOrder = prefs.safeString(Keys.SORT_ORDER)?.let {
                runCatching { TrackSortOrder.valueOf(it) }.getOrNull()
            } ?: TrackSortOrder.TITLE_ASC,
            appThemeStyle = resolvedAppThemeStyle,
            themeColorMode = prefs.safeString(Keys.THEME_COLOR_MODE)?.let {
                runCatching { RexThemeColorMode.valueOf(it) }.getOrNull()
            } ?: RexThemeColorMode.SYSTEM,
            liquidGlassQuality = prefs.safeString(Keys.LIQUID_GLASS_QUALITY)?.let {
                val parsed = runCatching { LiquidGlassQuality.valueOf(it) }.getOrNull()
                if (parsed == LiquidGlassQuality.FROSTED) LiquidGlassQuality.PERFORMANCE else parsed
            } ?: defaultGlassQualityForDevice(),
            albumVisualizerStyle = prefs.safeString(Keys.ALBUM_VISUALIZER_STYLE)?.let {
                runCatching { AlbumVisualizerStyle.valueOf(it).canonical() }.getOrNull()
            } ?: AlbumVisualizerStyle.RADIAL_BARS,
            visualizerIntensity = prefs.safeFloat(Keys.VISUALIZER_INTENSITY) ?: 1.0f,
            amoledPureBlack = prefs.safeBoolean(Keys.AMOLED_PURE_BLACK) ?: true,
            autoApplyDeviceProfile = prefs.safeBoolean(Keys.AUTO_APPLY_DEVICE_PROFILE) ?: true,
            reducedMotion = prefs.safeBoolean(Keys.REDUCED_MOTION) ?: false,
            karaokeModeEnabled = prefs.safeBoolean(Keys.KARAOKE_MODE_ENABLED) ?: true,
            lyricsLargeFont = prefs.safeBoolean(Keys.LYRICS_LARGE_FONT) ?: false,
            lyricsAutoFetch = prefs.safeBoolean(Keys.LYRICS_AUTO_FETCH) ?: true,
            shuffleEnabled = prefs.safeBoolean(Keys.SHUFFLE) ?: false,
            repeatMode = prefs.safeString(Keys.REPEAT)?.let {
                runCatching { RepeatMode.valueOf(it) }.getOrNull()
            } ?: RepeatMode.OFF,
            lastTrackId = prefs.safeLong(Keys.LAST_TRACK_ID)?.takeIf { it > 0L },
            lastPositionMs = prefs.safeLong(Keys.LAST_POSITION_MS) ?: 0L,
            persistedQueueIds = queueIds,
            crossfadeSettings = run {
                val explicitGapless = prefs.safeBoolean(Keys.GAPLESS_ENABLED)
                val legacyAutomix = prefs.safeBoolean(Keys.LEGACY_AUTOMIX_ENABLED)
                val gapless = explicitGapless ?: legacyAutomix ?: true
                val rawCrossfade = prefs.safeBoolean(Keys.CROSSFADE_ENABLED) ?: true
                // Preserve v1.0.51 users who had turned off Automix (no overlap)
                val effectiveCrossfade = if (explicitGapless == null && legacyAutomix == false) false else rawCrossfade
                val maxDur = (prefs.safeFloat(Keys.MAX_CROSSFADE_DURATION_SEC) ?: 15.0f).coerceIn(5.0f, 15.0f)
                CrossfadeSettings(
                    gaplessEnabled = gapless,
                    crossfadeEnabled = effectiveCrossfade,
                    crossfadeDurationSec = (prefs.safeFloat(Keys.CROSSFADE_DURATION_SEC) ?: 5.0f).coerceIn(0f, maxDur),
                    maxCrossfadeDurationSec = maxDur,
                    autoSkipSilenceEnabled = prefs.safeBoolean(Keys.AUTO_SKIP_SILENCE) ?: false
                )
            },
            spotifyClientId = prefs.safeString(Keys.SPOTIFY_CLIENT_ID) ?: "",
            spotifyRateLimitedUntilMs = prefs.safeLong(Keys.SPOTIFY_RATE_LIMITED_UNTIL_MS) ?: 0L,
            spotifySession = com.rexmusic.app.domain.model.SpotifyUserSession(
                isConnected = (prefs.safeBoolean(Keys.SPOTIFY_IS_CONNECTED) ?: !prefs.safeString(Keys.SPOTIFY_ACCESS_TOKEN).isNullOrBlank()) &&
                    !(prefs.safeBoolean(Keys.SPOTIFY_NEEDS_REAUTH) ?: false),
                displayName = prefs.safeString(Keys.SPOTIFY_DISPLAY_NAME) ?: "",
                spotifyUserId = prefs.safeString(Keys.SPOTIFY_USER_ID) ?: "",
                email = prefs.safeString(Keys.SPOTIFY_EMAIL) ?: "",
                productTier = com.rexmusic.app.domain.model.SpotifyAccountTier.fromProduct(prefs.safeString(Keys.SPOTIFY_PRODUCT_TIER)),
                avatarUrl = prefs.safeString(Keys.SPOTIFY_AVATAR_URL)?.takeIf { it.isNotBlank() },
                tokenIssuedAtMs = prefs.safeLong(Keys.SPOTIFY_TOKEN_ISSUED_AT) ?: 0L,
                expiresAtMs = prefs.safeLong(Keys.SPOTIFY_EXPIRES_AT) ?: 0L,
                lastSyncedAtMs = prefs.safeLong(Keys.SPOTIFY_LAST_SYNC) ?: 0L,
                needsReauth = prefs.safeBoolean(Keys.SPOTIFY_NEEDS_REAUTH) ?: false,
                grantedScopes = prefs.safeString(Keys.SPOTIFY_GRANTED_SCOPES) ?: "",
                requiresScopeUpgrade = prefs.safeBoolean(Keys.SPOTIFY_REQUIRES_SCOPE_UPGRADE) ?: false
            ),
            youtubeMusicSession = run {
                val vault = readYouTubeVault(prefs)
                val active = vault.activeAccount
                if (active != null) {
                    active.toSession()
                } else {
                    val cookie = prefs.safeString(Keys.YTM_COOKIE_HEADER).orEmpty()
                    val sapisid = prefs.safeString(Keys.YTM_SAPISID).orEmpty()
                    YouTubeMusicAccountSession(
                        isConnected = cookie.isNotBlank() && sapisid.isNotBlank(),
                        isVerified = prefs.safeBoolean(Keys.YTM_VERIFIED) ?: true,
                        needsReauth = prefs.safeBoolean(Keys.YTM_NEEDS_REAUTH) ?: false,
                        displayName = prefs.safeString(Keys.YTM_DISPLAY_NAME).orEmpty(),
                        handleOrEmail = prefs.safeString(Keys.YTM_HANDLE).orEmpty(),
                        avatarUrl = prefs.safeString(Keys.YTM_AVATAR_URL)?.takeIf { it.isNotBlank() },
                        authUserIndex = prefs.safeString(Keys.YTM_AUTH_USER) ?: "0",
                        pageId = prefs.safeString(Keys.YTM_PAGE_ID).orEmpty(),
                        lastSyncedAtMs = prefs.safeLong(Keys.YTM_LAST_SYNC) ?: 0L
                    )
                }
            },
            youtubeSavedAccounts = readYouTubeVault(prefs).toSummaries(),
            youtubeActiveAccountId = readYouTubeVault(prefs).activeAccountId,
            pendingYouTubeAuth = run {
                val activeRaw = prefs.safeBoolean(Keys.YTM_PENDING_ACTIVE) ?: false
                val updatedAt = prefs.safeLong(Keys.YTM_PENDING_AT) ?: 0L
                val ageMs = System.currentTimeMillis() - updatedAt
                val stillFresh = activeRaw && updatedAt > 0L && ageMs in 0L..1_800_000L
                PendingYouTubeAuthState(
                    active = stillFresh,
                    sourceScreen = prefs.safeString(Keys.YTM_PENDING_SOURCE) ?: PendingYouTubeAuthState.SOURCE_DOWNLOADS,
                    lastUrl = prefs.safeString(Keys.YTM_PENDING_URL) ?: "",
                    clearCookies = prefs.safeBoolean(Keys.YTM_PENDING_CLEAR) ?: false,
                    updatedAtMs = updatedAt
                )
            },
            downloaderConfig = DownloaderServerConfig(
                baseUrl = prefs.safeString(Keys.DOWNLOADER_URL) ?: "http://10.0.2.2:8765",
                apiToken = prefs.safeString(Keys.DOWNLOADER_TOKEN) ?: "",
                autoImportToLibrary = prefs.safeBoolean(Keys.DOWNLOADER_AUTO_IMPORT) ?: true,
                preferredFormat = prefs.safeString(Keys.DOWNLOADER_FORMAT)?.lowercase()
                    ?.takeIf { it == "flac" || it == "mp3" } ?: "flac",
                preferredQuality = prefs.safeString(Keys.DOWNLOADER_QUALITY)?.let {
                    runCatching { DownloadAudioQuality.valueOf(it) }.getOrNull()
                } ?: DownloadAudioQuality.HIGH
            ),
            fallbackDspSettings = fallbackDsp,
            likedSongsPinned = prefs.safeBoolean(Keys.LIKED_SONGS_PINNED) ?: true,
            likedSongsPinnedAtMs = prefs.safeLong(Keys.LIKED_SONGS_PINNED_AT) ?: 1L,
            downloadedPinned = prefs.safeBoolean(Keys.DOWNLOADED_PINNED) ?: true,
            downloadedPinnedAtMs = prefs.safeLong(Keys.DOWNLOADED_PINNED_AT) ?: 2L,
            pinnedAlbums = decodePinnedMap(prefs.safeStringSet(Keys.PINNED_ALBUMS)),
            pinnedArtists = decodePinnedMap(prefs.safeStringSet(Keys.PINNED_ARTISTS)),
            killMusicOnExit = prefs.safeBoolean(Keys.KILL_MUSIC_ON_EXIT) ?: false,
            autoCheckUpdates = prefs.safeBoolean(Keys.AUTO_CHECK_UPDATES) ?: true,
            updateNotificationsEnabled = prefs.safeBoolean(Keys.UPDATE_NOTIFICATIONS_ENABLED) ?: true,
            lastNotifiedUpdateCode = prefs.safeLong(Keys.LAST_NOTIFIED_UPDATE_CODE)?.toInt() ?: 0,
            lastNotifiedUpdateName = prefs.safeString(Keys.LAST_NOTIFIED_UPDATE_NAME).orEmpty(),
            onlineModeEnabled = prefs.safeBoolean(Keys.ONLINE_MODE_ENABLED) ?: false,
            activeOnlineSource = prefs.safeString(Keys.ACTIVE_ONLINE_SOURCE)?.takeIf { it.isNotBlank() } ?: "YOUTUBE_MUSIC",
            firstLaunchSourcePickerDone = prefs.safeBoolean(Keys.FIRST_LAUNCH_SOURCE_PICKER_DONE) ?: false,
            onlineStreamQuality = OnlineStreamQuality.fromPreferenceName(prefs.safeString(Keys.ONLINE_STREAM_QUALITY)),
            lyricsProvider = prefs.safeString(Keys.LYRICS_PROVIDER)?.let { p ->
                when (runCatching { LyricsProviderPreference.valueOf(p) }.getOrNull()) {
                    LyricsProviderPreference.YOUTUBE_MUSIC,
                    LyricsProviderPreference.SESSION_PROVIDER -> LyricsProviderPreference.SESSION_PROVIDER
                    else -> LyricsProviderPreference.LRCLIB
                }
            } ?: LyricsProviderPreference.LRCLIB,
            deviceFolderPinned = prefs.safeBoolean(Keys.DEVICE_FOLDER_PINNED) ?: true,
            deviceFolderPinnedAtMs = prefs.safeLong(Keys.DEVICE_FOLDER_PINNED_AT) ?: 3L,
            shareListeningActivity = prefs.safeBoolean(Keys.SHARE_LISTENING_ACTIVITY) ?: true,
            spotifyShareListeningActivity = prefs.safeBoolean(Keys.SPOTIFY_SHARE_LISTENING_ACTIVITY) ?: true,
            pinnedYtPlaylists = decodePinnedMap(prefs.safeStringSet(Keys.PINNED_YT_PLAYLISTS)),
            favoriteAlbumKeys = prefs.safeStringSet(Keys.FAVORITE_ALBUM_KEYS) ?: emptySet(),
            favoritePlaylistKeys = prefs.safeStringSet(Keys.FAVORITE_PLAYLIST_KEYS) ?: emptySet(),
            subscribedArtists = prefs.safeStringSet(Keys.SUBSCRIBED_ARTISTS) ?: emptySet(),
            savedOnlineCollections = decodeSavedOnlineCollections(prefs.safeString(Keys.SAVED_ONLINE_COLLECTIONS_JSON)),
            widgetStyle = resolvedWidgetStyle,
            widgetColorMode = resolvedWidgetColorMode,
            widgetAmoledPureBlack = resolvedWidgetAmoled
        )
    }

    val spotifyTokens: Flow<SpotifyTokens> = safePrefsData.map { prefs ->
        SpotifyTokens(
            accessToken = prefs.safeString(Keys.SPOTIFY_ACCESS_TOKEN) ?: "",
            refreshToken = prefs.safeString(Keys.SPOTIFY_REFRESH_TOKEN) ?: "",
            expiresAtMs = prefs.safeLong(Keys.SPOTIFY_EXPIRES_AT) ?: 0L
        )
    }

    val youtubeCredentials: Flow<YouTubeMusicCredentials> = safePrefsData.map { prefs ->
        YouTubeMusicCredentials(
            cookieHeader = prefs.safeString(Keys.YTM_COOKIE_HEADER) ?: "",
            sapisid = prefs.safeString(Keys.YTM_SAPISID) ?: "",
            visitorData = prefs.safeString(Keys.YTM_VISITOR_DATA) ?: "",
            clientVersion = prefs.safeString(Keys.YTM_CLIENT_VERSION) ?: "",
            dataSyncId = prefs.safeString(Keys.YTM_DATA_SYNC_ID) ?: "",
            pageId = prefs.safeString(Keys.YTM_PAGE_ID) ?: "",
            authUserIndex = prefs.safeString(Keys.YTM_AUTH_USER) ?: "0"
        )
    }

    suspend fun setScanMode(mode: LibraryScanMode) {
        context.rexDataStore.edit { it[Keys.SCAN_MODE] = mode.name }
    }

    suspend fun setLastSelectedFolderUri(uri: String?) {
        context.rexDataStore.edit {
            if (uri == null) it.remove(Keys.LAST_FOLDER_URI) else it[Keys.LAST_FOLDER_URI] = uri
        }
    }

    suspend fun setSortOrder(order: TrackSortOrder) {
        context.rexDataStore.edit { it[Keys.SORT_ORDER] = order.name }
    }

    suspend fun setAppThemeStyle(style: RexAppThemeStyle) {
        context.rexDataStore.edit { it[Keys.APP_THEME_STYLE] = style.name }
    }

    suspend fun setThemeColorMode(mode: RexThemeColorMode) {
        context.rexDataStore.edit { it[Keys.THEME_COLOR_MODE] = mode.name }
    }

    suspend fun setWidgetStyle(style: RexWidgetStyle) {
        context.rexDataStore.edit { it[Keys.WIDGET_STYLE] = style.name }
    }

    suspend fun saveWidgetPreset(
        style: RexWidgetStyle,
        colorMode: RexThemeColorMode,
        amoledPureBlack: Boolean
    ) {
        context.rexDataStore.edit {
            it[Keys.WIDGET_STYLE] = style.name
            it[Keys.WIDGET_COLOR_MODE] = colorMode.name
            it[Keys.WIDGET_AMOLED_PURE_BLACK] = amoledPureBlack
        }
    }

    suspend fun setLiquidGlassQuality(quality: LiquidGlassQuality) {
        context.rexDataStore.edit { it[Keys.LIQUID_GLASS_QUALITY] = quality.name }
    }

    suspend fun setAlbumVisualizerStyle(style: AlbumVisualizerStyle) {
        context.rexDataStore.edit { it[Keys.ALBUM_VISUALIZER_STYLE] = style.name }
    }

    suspend fun setVisualizerIntensity(intensity: Float) {
        context.rexDataStore.edit { it[Keys.VISUALIZER_INTENSITY] = intensity.coerceIn(0.3f, 1.5f) }
    }

    suspend fun setAmoledPureBlack(enabled: Boolean) {
        context.rexDataStore.edit { it[Keys.AMOLED_PURE_BLACK] = enabled }
    }

    suspend fun setAutoApplyDeviceProfile(enabled: Boolean) {
        context.rexDataStore.edit { it[Keys.AUTO_APPLY_DEVICE_PROFILE] = enabled }
    }

    suspend fun setReducedMotion(enabled: Boolean) {
        context.rexDataStore.edit { it[Keys.REDUCED_MOTION] = enabled }
    }

    suspend fun setKaraokeModeEnabled(enabled: Boolean) {
        context.rexDataStore.edit { it[Keys.KARAOKE_MODE_ENABLED] = enabled }
    }

    suspend fun setLyricsLargeFont(enabled: Boolean) {
        context.rexDataStore.edit { it[Keys.LYRICS_LARGE_FONT] = enabled }
    }

    suspend fun setLyricsAutoFetch(enabled: Boolean) {
        context.rexDataStore.edit { it[Keys.LYRICS_AUTO_FETCH] = enabled }
    }

    suspend fun savePlaybackState(
        queueTrackIds: List<Long>,
        currentTrackId: Long?,
        positionMs: Long,
        shuffle: Boolean,
        repeatMode: RepeatMode
    ) {
        context.rexDataStore.edit {
            it[Keys.QUEUE_IDS] = queueTrackIds.joinToString(",")
            if (currentTrackId != null) it[Keys.LAST_TRACK_ID] = currentTrackId else it.remove(Keys.LAST_TRACK_ID)
            it[Keys.LAST_POSITION_MS] = positionMs.coerceAtLeast(0L)
            it[Keys.SHUFFLE] = shuffle
            it[Keys.REPEAT] = repeatMode.name
        }
    }

    suspend fun saveCrossfadeSettings(settings: CrossfadeSettings) {
        context.rexDataStore.edit {
            it[Keys.GAPLESS_ENABLED] = settings.gaplessEnabled
            it[Keys.CROSSFADE_ENABLED] = settings.crossfadeEnabled
            it[Keys.CROSSFADE_DURATION_SEC] = settings.crossfadeDurationSec
            it[Keys.MAX_CROSSFADE_DURATION_SEC] = settings.maxCrossfadeDurationSec
            it[Keys.AUTO_SKIP_SILENCE] = settings.autoSkipSilenceEnabled
        }
    }

    suspend fun setSpotifyClientId(clientId: String) {
        context.rexDataStore.edit { it[Keys.SPOTIFY_CLIENT_ID] = clientId.trim() }
    }

    suspend fun saveSpotifySession(
        accessToken: String,
        refreshToken: String,
        expiresAtMs: Long,
        displayName: String,
        userId: String
    ) {
        // Legacy shim: never persist plaintext tokens in rexmusic_prefs; store UI snapshot only.
        context.rexDataStore.edit {
            it.remove(Keys.SPOTIFY_ACCESS_TOKEN)
            it.remove(Keys.SPOTIFY_REFRESH_TOKEN)
            it[Keys.SPOTIFY_IS_CONNECTED] = accessToken.isNotBlank()
            it[Keys.SPOTIFY_EXPIRES_AT] = expiresAtMs
            it[Keys.SPOTIFY_DISPLAY_NAME] = displayName
            it[Keys.SPOTIFY_USER_ID] = userId
            it[Keys.SPOTIFY_NEEDS_REAUTH] = false
        }
    }

    suspend fun updateSpotifyUiSnapshot(
        isConnected: Boolean,
        displayName: String,
        userId: String,
        email: String = "",
        productTier: com.rexmusic.app.domain.model.SpotifyAccountTier = com.rexmusic.app.domain.model.SpotifyAccountTier.UNKNOWN,
        avatarUrl: String? = null,
        tokenIssuedAtMs: Long = 0L,
        expiresAtMs: Long = 0L,
        needsReauth: Boolean = false,
        grantedScopes: String = "",
        requiresScopeUpgrade: Boolean = false
    ) {
        context.rexDataStore.edit {
            it.remove(Keys.SPOTIFY_ACCESS_TOKEN)
            it.remove(Keys.SPOTIFY_REFRESH_TOKEN)
            it[Keys.SPOTIFY_IS_CONNECTED] = isConnected
            it[Keys.SPOTIFY_DISPLAY_NAME] = displayName
            it[Keys.SPOTIFY_USER_ID] = userId
            it[Keys.SPOTIFY_EMAIL] = email
            it[Keys.SPOTIFY_PRODUCT_TIER] = productTier.rawValue
            if (!avatarUrl.isNullOrBlank()) it[Keys.SPOTIFY_AVATAR_URL] = avatarUrl else it.remove(Keys.SPOTIFY_AVATAR_URL)
            it[Keys.SPOTIFY_TOKEN_ISSUED_AT] = tokenIssuedAtMs
            it[Keys.SPOTIFY_EXPIRES_AT] = expiresAtMs
            it[Keys.SPOTIFY_NEEDS_REAUTH] = needsReauth
            if (grantedScopes.isNotBlank()) it[Keys.SPOTIFY_GRANTED_SCOPES] = grantedScopes
            it[Keys.SPOTIFY_REQUIRES_SCOPE_UPGRADE] = requiresScopeUpgrade
        }
    }

    suspend fun getSpotifyLastFullLikesReconcileMs(): Long =
        safePrefsData.first().safeLong(Keys.SPOTIFY_LAST_FULL_LIKES_RECONCILE_MS) ?: 0L

    suspend fun setSpotifyLastFullLikesReconcileMs(timestampMs: Long) {
        context.rexDataStore.edit { it[Keys.SPOTIFY_LAST_FULL_LIKES_RECONCILE_MS] = timestampMs }
    }

    suspend fun getSpotifyRateLimitedUntilMs(): Long =
        safePrefsData.first().safeLong(Keys.SPOTIFY_RATE_LIMITED_UNTIL_MS) ?: 0L

    suspend fun setSpotifyRateLimitedUntilMs(untilMs: Long) {
        runCatching {
            context.rexDataStore.edit {
                if (untilMs <= 0L) it.remove(Keys.SPOTIFY_RATE_LIMITED_UNTIL_MS)
                else it[Keys.SPOTIFY_RATE_LIMITED_UNTIL_MS] = untilMs
            }
        }
    }

    suspend fun consumeLegacyPlaintextSpotifyTokens(): SpotifyTokens? {
        var migrated: SpotifyTokens? = null
        context.rexDataStore.edit { prefs ->
            val access = prefs[Keys.SPOTIFY_ACCESS_TOKEN].orEmpty()
            val refresh = prefs[Keys.SPOTIFY_REFRESH_TOKEN].orEmpty()
            val exp = prefs[Keys.SPOTIFY_EXPIRES_AT] ?: 0L
            if (access.isNotBlank() || refresh.isNotBlank()) {
                migrated = SpotifyTokens(accessToken = access, refreshToken = refresh, expiresAtMs = exp)
                prefs.remove(Keys.SPOTIFY_ACCESS_TOKEN)
                prefs.remove(Keys.SPOTIFY_REFRESH_TOKEN)
            }
        }
        return migrated
    }

    suspend fun updateSpotifySyncTimestamp(timestampMs: Long) {
        context.rexDataStore.edit { it[Keys.SPOTIFY_LAST_SYNC] = timestampMs }
    }

    suspend fun clearSpotifySession() {
        context.rexDataStore.edit {
            it.remove(Keys.SPOTIFY_ACCESS_TOKEN)
            it.remove(Keys.SPOTIFY_REFRESH_TOKEN)
            it.remove(Keys.SPOTIFY_EXPIRES_AT)
            it.remove(Keys.SPOTIFY_TOKEN_ISSUED_AT)
            it.remove(Keys.SPOTIFY_IS_CONNECTED)
            it.remove(Keys.SPOTIFY_DISPLAY_NAME)
            it.remove(Keys.SPOTIFY_USER_ID)
            it.remove(Keys.SPOTIFY_EMAIL)
            it.remove(Keys.SPOTIFY_PRODUCT_TIER)
            it.remove(Keys.SPOTIFY_AVATAR_URL)
            it.remove(Keys.SPOTIFY_NEEDS_REAUTH)
            it.remove(Keys.SPOTIFY_LAST_SYNC)
            it.remove(Keys.SPOTIFY_GRANTED_SCOPES)
            it.remove(Keys.SPOTIFY_REQUIRES_SCOPE_UPGRADE)
            it.remove(Keys.SPOTIFY_LAST_FULL_LIKES_RECONCILE_MS)
            it.remove(Keys.SPOTIFY_RATE_LIMITED_UNTIL_MS)
        }
    }

    suspend fun setActiveOnlineSource(sourceId: String) {
        context.rexDataStore.edit {
            val resolved = sourceId.ifBlank { "YOUTUBE_MUSIC" }
            it[Keys.ACTIVE_ONLINE_SOURCE] = resolved
            if (resolved == "SPOTIFY" && it[Keys.SPOTIFY_LYRICS_DEFAULTS_APPLIED] != true) {
                it[Keys.SPOTIFY_LYRICS_DEFAULTS_APPLIED] = true
                it[Keys.LYRICS_PROVIDER] = com.rexmusic.app.domain.model.LyricsProviderPreference.SESSION_PROVIDER.name
                it[Keys.KARAOKE_MODE_ENABLED] = false
            }
        }
    }

    suspend fun setFirstLaunchSourcePickerDone(done: Boolean) {
        context.rexDataStore.edit {
            it[Keys.FIRST_LAUNCH_SOURCE_PICKER_DONE] = done
        }
    }

    private fun readYouTubeVault(prefs: Preferences): YouTubeAccountVaultEngine.VaultState {
        val rawAccounts = YouTubeAccountVaultEngine.decodeVault(prefs.safeString(Keys.YTM_SAVED_ACCOUNTS_JSON))
        val activeId = prefs.safeString(Keys.YTM_ACTIVE_ACCOUNT_ID).orEmpty()
        if (rawAccounts.isNotEmpty()) {
            return YouTubeAccountVaultEngine.sanitizeAndDeduplicate(rawAccounts, activeId)
        }
        // Seamless one-time migration from legacy single-account v1.0.61 storage
        val legacyCookie = prefs.safeString(Keys.YTM_COOKIE_HEADER).orEmpty()
        val legacySapisid = prefs.safeString(Keys.YTM_SAPISID).orEmpty()
        if (legacyCookie.isBlank() || legacySapisid.isBlank()) {
            return YouTubeAccountVaultEngine.VaultState(emptyList(), "")
        }
        val legacyCreds = YouTubeMusicCredentials(
            cookieHeader = legacyCookie,
            sapisid = legacySapisid,
            visitorData = prefs.safeString(Keys.YTM_VISITOR_DATA).orEmpty(),
            clientVersion = prefs.safeString(Keys.YTM_CLIENT_VERSION).orEmpty(),
            dataSyncId = prefs.safeString(Keys.YTM_DATA_SYNC_ID).orEmpty(),
            pageId = prefs.safeString(Keys.YTM_PAGE_ID).orEmpty(),
            authUserIndex = prefs.safeString(Keys.YTM_AUTH_USER) ?: "0"
        )
        val legacySession = YouTubeMusicAccountSession(
            isConnected = true,
            isVerified = prefs.safeBoolean(Keys.YTM_VERIFIED) ?: true,
            needsReauth = prefs.safeBoolean(Keys.YTM_NEEDS_REAUTH) ?: false,
            displayName = prefs.safeString(Keys.YTM_DISPLAY_NAME).orEmpty(),
            handleOrEmail = prefs.safeString(Keys.YTM_HANDLE).orEmpty(),
            avatarUrl = prefs.safeString(Keys.YTM_AVATAR_URL)?.takeIf { it.isNotBlank() },
            authUserIndex = legacyCreds.authUserIndex,
            pageId = legacyCreds.pageId,
            lastSyncedAtMs = prefs.safeLong(Keys.YTM_LAST_SYNC) ?: 0L
        )
        val migratedId = YouTubeAccountVaultEngine.computeAccountId(legacySession, legacyCreds)
        val stored = YouTubeAccountVaultEngine.StoredYouTubeAccount(
            accountId = migratedId,
            displayName = legacySession.displayName,
            handleOrEmail = legacySession.handleOrEmail,
            avatarUrl = legacySession.avatarUrl,
            authUserIndex = legacyCreds.authUserIndex,
            pageId = legacyCreds.pageId,
            lastSyncedAtMs = legacySession.lastSyncedAtMs,
            isVerified = legacySession.isVerified,
            needsReauth = legacySession.needsReauth,
            cookieHeader = legacyCreds.cookieHeader,
            sapisid = legacyCreds.sapisid,
            visitorData = legacyCreds.visitorData,
            clientVersion = legacyCreds.clientVersion,
            dataSyncId = legacyCreds.dataSyncId,
            addedAtMs = legacySession.lastSyncedAtMs.takeIf { it > 0L } ?: 1L,
            lastUsedAtMs = legacySession.lastSyncedAtMs.takeIf { it > 0L } ?: 1L
        )
        return YouTubeAccountVaultEngine.VaultState(listOf(stored), migratedId)
    }

    private fun writeActiveYouTubeAccountKeys(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        active: YouTubeAccountVaultEngine.StoredYouTubeAccount?
    ) {
        if (active == null) {
            prefs.remove(Keys.YTM_COOKIE_HEADER)
            prefs.remove(Keys.YTM_SAPISID)
            prefs.remove(Keys.YTM_VISITOR_DATA)
            prefs.remove(Keys.YTM_CLIENT_VERSION)
            prefs.remove(Keys.YTM_DATA_SYNC_ID)
            prefs.remove(Keys.YTM_PAGE_ID)
            prefs.remove(Keys.YTM_AUTH_USER)
            prefs.remove(Keys.YTM_DISPLAY_NAME)
            prefs.remove(Keys.YTM_HANDLE)
            prefs.remove(Keys.YTM_AVATAR_URL)
            prefs.remove(Keys.YTM_LAST_SYNC)
            prefs.remove(Keys.YTM_VERIFIED)
            prefs.remove(Keys.YTM_NEEDS_REAUTH)
            prefs.remove(Keys.YTM_ACTIVE_ACCOUNT_ID)
            return
        }
        prefs[Keys.YTM_ACTIVE_ACCOUNT_ID] = active.accountId
        prefs[Keys.YTM_COOKIE_HEADER] = active.cookieHeader
        prefs[Keys.YTM_SAPISID] = active.sapisid
        prefs[Keys.YTM_VISITOR_DATA] = active.visitorData
        prefs[Keys.YTM_CLIENT_VERSION] = active.clientVersion
        prefs[Keys.YTM_DATA_SYNC_ID] = active.dataSyncId
        prefs[Keys.YTM_PAGE_ID] = active.pageId
        prefs[Keys.YTM_AUTH_USER] = active.authUserIndex.ifBlank { "0" }
        prefs[Keys.YTM_DISPLAY_NAME] = active.displayName
        prefs[Keys.YTM_HANDLE] = active.handleOrEmail
        if (!active.avatarUrl.isNullOrBlank()) {
            prefs[Keys.YTM_AVATAR_URL] = active.avatarUrl
        } else {
            prefs.remove(Keys.YTM_AVATAR_URL)
        }
        if (active.lastSyncedAtMs > 0L) {
            prefs[Keys.YTM_LAST_SYNC] = active.lastSyncedAtMs
        } else {
            prefs.remove(Keys.YTM_LAST_SYNC)
        }
        prefs[Keys.YTM_VERIFIED] = active.isVerified
        prefs[Keys.YTM_NEEDS_REAUTH] = active.needsReauth
    }

    suspend fun getYouTubeVaultState(): YouTubeAccountVaultEngine.VaultState =
        readYouTubeVault(safePrefsData.first())

    suspend fun getYouTubeRoomOwnerAccountId(): String =
        safePrefsData.first().safeString(Keys.YTM_ROOM_OWNER_ACCOUNT_ID).orEmpty()

    suspend fun setYouTubeRoomOwnerAccountId(accountId: String) {
        context.rexDataStore.edit { prefs ->
            val clean = accountId.trim()
            if (clean.isBlank()) prefs.remove(Keys.YTM_ROOM_OWNER_ACCOUNT_ID)
            else prefs[Keys.YTM_ROOM_OWNER_ACCOUNT_ID] = clean
        }
    }

    /**
     * Runs the dynamic cross-account isolation audit across saved vault accounts, preference
     * buckets, and the Room YouTube Music owner tag, repairing orphan buckets and dangling active
     * pointers automatically. Caller wipes Room when `report.needsRoomWipe` is `true`.
     */
    suspend fun reconcileYouTubeIsolationState(
        hasRoomRows: Boolean
    ): YouTubeSessionIsolationEngine.IsolationAuditReport {
        var report = YouTubeSessionIsolationEngine.IsolationAuditReport(
            isClean = true,
            activeAccountId = "",
            roomOwnerAccountId = "",
            needsRoomWipe = false,
            needsOwnerStamp = false,
            orphanBucketIds = emptyList(),
            danglingActiveAccount = false,
            issues = emptyList()
        )
        context.rexDataStore.edit { prefs ->
            val rawActive = prefs[Keys.YTM_ACTIVE_ACCOUNT_ID].orEmpty()
            val vault = readYouTubeVault(prefs)
            val buckets = YouTubeSessionIsolationEngine.decodeBuckets(prefs[Keys.YTM_ACCOUNT_PREFS_JSON])
            val roomOwner = prefs[Keys.YTM_ROOM_OWNER_ACCOUNT_ID].orEmpty()
            val rawReport = YouTubeSessionIsolationEngine.buildAuditReport(
                vault = vault,
                roomOwnerAccountId = roomOwner,
                hasRoomRows = hasRoomRows,
                buckets = buckets
            )
            val danglingRaw = rawActive.isNotBlank() && vault.accounts.none { it.accountId == rawActive }
            report = if (danglingRaw) {
                rawReport.copy(
                    isClean = false,
                    danglingActiveAccount = true,
                    issues = rawReport.issues + "Persisted active accountId '$rawActive' was dangling; repaired to '${vault.activeAccountId}'."
                )
            } else {
                rawReport
            }
            val validIds = vault.accounts.mapTo(HashSet()) { it.accountId }
            val pruned = YouTubeSessionIsolationEngine.pruneOrphanBuckets(buckets, validIds)
            if (pruned.size != buckets.size) {
                if (pruned.isEmpty()) prefs.remove(Keys.YTM_ACCOUNT_PREFS_JSON)
                else prefs[Keys.YTM_ACCOUNT_PREFS_JSON] = YouTubeSessionIsolationEngine.encodeBuckets(pruned)
            }
            if (danglingRaw) {
                writeActiveYouTubeAccountKeys(prefs, vault.activeAccount)
                if (vault.accounts.isNotEmpty()) {
                    prefs[Keys.YTM_SAVED_ACCOUNTS_JSON] = YouTubeAccountVaultEngine.encodeVault(vault.accounts)
                } else {
                    prefs.remove(Keys.YTM_SAVED_ACCOUNTS_JSON)
                }
            }
            if (report.needsOwnerStamp && vault.activeAccountId.isNotBlank()) {
                prefs[Keys.YTM_ROOM_OWNER_ACCOUNT_ID] = vault.activeAccountId
            }
        }
        return report
    }

    private fun readGlobalIsolationSlices(prefs: Preferences): YouTubeSessionIsolationEngine.GlobalPreferenceSlices =
        YouTubeSessionIsolationEngine.GlobalPreferenceSlices(
            pinnedYtPlaylists = decodePinnedMap(prefs[Keys.PINNED_YT_PLAYLISTS]),
            pinnedAlbums = decodePinnedMap(prefs[Keys.PINNED_ALBUMS]),
            favoriteAlbumKeys = prefs[Keys.FAVORITE_ALBUM_KEYS] ?: emptySet(),
            favoritePlaylistKeys = prefs[Keys.FAVORITE_PLAYLIST_KEYS] ?: emptySet(),
            subscribedArtists = prefs[Keys.SUBSCRIBED_ARTISTS] ?: emptySet(),
            pinnedArtists = decodePinnedMap(prefs[Keys.PINNED_ARTISTS]),
            savedOnlineCollections = decodeSavedOnlineCollections(prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON])
        )

    private fun writeGlobalIsolationSlices(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        slices: YouTubeSessionIsolationEngine.GlobalPreferenceSlices
    ) {
        prefs[Keys.PINNED_YT_PLAYLISTS] = slices.pinnedYtPlaylists.entries.map { (k, ts) -> "$k|$ts" }.toSet()
        prefs[Keys.PINNED_ALBUMS] = slices.pinnedAlbums.entries.map { (k, ts) -> "$k|$ts" }.toSet()
        prefs[Keys.FAVORITE_ALBUM_KEYS] = slices.favoriteAlbumKeys
        prefs[Keys.FAVORITE_PLAYLIST_KEYS] = slices.favoritePlaylistKeys
        prefs[Keys.SUBSCRIBED_ARTISTS] = slices.subscribedArtists
        prefs[Keys.PINNED_ARTISTS] = slices.pinnedArtists.entries.map { (k, ts) -> "$k|$ts" }.toSet()
        prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON] = json.encodeToString(slices.savedOnlineCollections)
    }

    private fun swapAccountPreferenceBuckets(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        previousActiveId: String,
        nextActiveId: String,
        validAccountIds: Set<String>,
        dropOutgoingBucket: Boolean
    ) {
        val buckets = YouTubeSessionIsolationEngine.decodeBuckets(prefs[Keys.YTM_ACCOUNT_PREFS_JSON]).toMutableMap()
        val global = readGlobalIsolationSlices(prefs)
        val outgoingBucket = if (previousActiveId.isNotBlank()) {
            val prevTracked = buckets[previousActiveId]
            YouTubeSessionIsolationEngine.extractYouTubeBucket(
                global = global,
                trackedArtistSubKeys = prevTracked?.ytSubscribedArtistKeys.orEmpty(),
                trackedArtistPinKeys = prevTracked?.ytPinnedArtistKeys?.keys.orEmpty()
            )
        } else {
            YouTubeSessionIsolationEngine.extractYouTubeBucket(global)
        }

        if (previousActiveId.isNotBlank()) {
            if (dropOutgoingBucket) {
                buckets.remove(previousActiveId)
            } else {
                buckets[previousActiveId] = outgoingBucket
            }
        }
        val incomingBucket = if (nextActiveId.isNotBlank()) buckets[nextActiveId] else null
        val swapped = YouTubeSessionIsolationEngine.swapYouTubeBucket(
            global = global,
            outgoing = outgoingBucket,
            incoming = incomingBucket
        )
        writeGlobalIsolationSlices(prefs, swapped)

        val pruned = YouTubeSessionIsolationEngine.pruneOrphanBuckets(buckets, validAccountIds)
        if (pruned.isEmpty()) {
            prefs.remove(Keys.YTM_ACCOUNT_PREFS_JSON)
        } else {
            prefs[Keys.YTM_ACCOUNT_PREFS_JSON] = YouTubeSessionIsolationEngine.encodeBuckets(pruned)
        }
    }

    private fun syncActiveYouTubeBucketFromGlobal(
        prefs: androidx.datastore.preferences.core.MutablePreferences,
        extraTrackedSubArtistKey: String? = null,
        removedSubArtistKey: String? = null,
        extraTrackedPinArtistKey: String? = null,
        removedPinArtistKey: String? = null
    ) {
        val activeId = readYouTubeVault(prefs).activeAccountId
        if (activeId.isBlank()) return
        val buckets = YouTubeSessionIsolationEngine.decodeBuckets(prefs[Keys.YTM_ACCOUNT_PREFS_JSON]).toMutableMap()
        val prev = buckets[activeId]
        val subKeys = prev?.ytSubscribedArtistKeys.orEmpty().toMutableSet().apply {
            if (!extraTrackedSubArtistKey.isNullOrBlank()) add(extraTrackedSubArtistKey)
            if (!removedSubArtistKey.isNullOrBlank()) remove(removedSubArtistKey)
        }
        val pinKeys = prev?.ytPinnedArtistKeys?.keys.orEmpty().toMutableSet().apply {
            if (!extraTrackedPinArtistKey.isNullOrBlank()) add(extraTrackedPinArtistKey)
            if (!removedPinArtistKey.isNullOrBlank()) remove(removedPinArtistKey)
        }
        buckets[activeId] = YouTubeSessionIsolationEngine.extractYouTubeBucket(
            global = readGlobalIsolationSlices(prefs),
            trackedArtistSubKeys = subKeys,
            trackedArtistPinKeys = pinKeys
        )
        prefs[Keys.YTM_ACCOUNT_PREFS_JSON] = YouTubeSessionIsolationEngine.encodeBuckets(buckets)
    }

    suspend fun saveYouTubeMusicSession(
        credentials: YouTubeMusicCredentials,
        account: YouTubeMusicAccountSession
    ) {
        upsertYouTubeVaultAccount(credentials, account, activate = true).getOrThrow()
    }

    suspend fun upsertYouTubeVaultAccount(
        credentials: YouTubeMusicCredentials,
        account: YouTubeMusicAccountSession,
        activate: Boolean = true
    ): Result<YouTubeAccountVaultEngine.StoredYouTubeAccount> {
        var result: Result<YouTubeAccountVaultEngine.StoredYouTubeAccount>? = null
        context.rexDataStore.edit { prefs ->
            val vault = readYouTubeVault(prefs)
            val previousActiveId = vault.activeAccountId
            val upserted = YouTubeAccountVaultEngine.upsertAccount(
                current = vault,
                session = account,
                credentials = credentials,
                activate = activate
            )
            upserted.onSuccess { (nextVault, stored) ->
                if (previousActiveId != nextVault.activeAccountId) {
                    swapAccountPreferenceBuckets(
                        prefs = prefs,
                        previousActiveId = previousActiveId,
                        nextActiveId = nextVault.activeAccountId,
                        validAccountIds = nextVault.accounts.mapTo(HashSet()) { it.accountId },
                        dropOutgoingBucket = false
                    )
                }
                prefs[Keys.YTM_SAVED_ACCOUNTS_JSON] = YouTubeAccountVaultEngine.encodeVault(nextVault.accounts)
                writeActiveYouTubeAccountKeys(prefs, nextVault.activeAccount)
                if (nextVault.activeAccountId.isNotBlank() &&
                    (previousActiveId != nextVault.activeAccountId || prefs[Keys.YTM_ROOM_OWNER_ACCOUNT_ID].isNullOrBlank())
                ) {
                    prefs[Keys.YTM_ROOM_OWNER_ACCOUNT_ID] = nextVault.activeAccountId
                }
                prefs.remove(Keys.YTM_PENDING_ACTIVE)
                prefs.remove(Keys.YTM_PENDING_URL)
                prefs.remove(Keys.YTM_PENDING_CLEAR)
                prefs.remove(Keys.YTM_PENDING_AT)
                result = Result.success(stored)
            }.onFailure { err ->
                result = Result.failure(err)
            }
        }
        return result ?: Result.failure(IllegalStateException("Failed saving YouTube Music account."))
    }

    suspend fun activateYouTubeVaultAccount(accountId: String): YouTubeAccountVaultEngine.StoredYouTubeAccount? {
        var activated: YouTubeAccountVaultEngine.StoredYouTubeAccount? = null
        context.rexDataStore.edit { prefs ->
            val vault = readYouTubeVault(prefs)
            val previousActiveId = vault.activeAccountId
            val pair = YouTubeAccountVaultEngine.activateAccount(vault, accountId) ?: return@edit
            val (nextVault, target) = pair
            if (previousActiveId != nextVault.activeAccountId) {
                swapAccountPreferenceBuckets(
                    prefs = prefs,
                    previousActiveId = previousActiveId,
                    nextActiveId = nextVault.activeAccountId,
                    validAccountIds = nextVault.accounts.mapTo(HashSet()) { it.accountId },
                    dropOutgoingBucket = false
                )
            }
            prefs[Keys.YTM_SAVED_ACCOUNTS_JSON] = YouTubeAccountVaultEngine.encodeVault(nextVault.accounts)
            writeActiveYouTubeAccountKeys(prefs, nextVault.activeAccount)
            prefs[Keys.YTM_ROOM_OWNER_ACCOUNT_ID] = nextVault.activeAccountId
            activated = target
        }
        return activated
    }

    suspend fun removeYouTubeVaultAccount(accountId: String): YouTubeAccountVaultEngine.RemovalResult {
        var removal = YouTubeAccountVaultEngine.RemovalResult(
            updatedVault = YouTubeAccountVaultEngine.VaultState(emptyList(), ""),
            removedWasActive = false,
            nextActiveAccount = null
        )
        context.rexDataStore.edit { prefs ->
            val vault = readYouTubeVault(prefs)
            val previousActiveId = vault.activeAccountId
            removal = YouTubeAccountVaultEngine.removeAccount(vault, accountId)
            val validIds = removal.updatedVault.accounts.mapTo(HashSet()) { it.accountId }
            if (removal.removedWasActive || previousActiveId != removal.updatedVault.activeAccountId) {
                swapAccountPreferenceBuckets(
                    prefs = prefs,
                    previousActiveId = previousActiveId,
                    nextActiveId = removal.updatedVault.activeAccountId,
                    validAccountIds = validIds,
                    dropOutgoingBucket = removal.removedWasActive
                )
            } else {
                val buckets = YouTubeSessionIsolationEngine.decodeBuckets(prefs[Keys.YTM_ACCOUNT_PREFS_JSON])
                val pruned = YouTubeSessionIsolationEngine.pruneOrphanBuckets(buckets, validIds)
                if (pruned.isEmpty()) prefs.remove(Keys.YTM_ACCOUNT_PREFS_JSON)
                else prefs[Keys.YTM_ACCOUNT_PREFS_JSON] = YouTubeSessionIsolationEngine.encodeBuckets(pruned)
            }
            if (removal.updatedVault.accounts.isEmpty()) {
                prefs.remove(Keys.YTM_SAVED_ACCOUNTS_JSON)
                prefs.remove(Keys.YTM_ROOM_OWNER_ACCOUNT_ID)
            } else {
                prefs[Keys.YTM_SAVED_ACCOUNTS_JSON] = YouTubeAccountVaultEngine.encodeVault(removal.updatedVault.accounts)
                prefs[Keys.YTM_ROOM_OWNER_ACCOUNT_ID] = removal.updatedVault.activeAccountId
            }
            writeActiveYouTubeAccountKeys(prefs, removal.updatedVault.activeAccount)
            if (removal.removedWasActive) {
                prefs.remove(Keys.YTM_PENDING_ACTIVE)
                prefs.remove(Keys.YTM_PENDING_URL)
                prefs.remove(Keys.YTM_PENDING_CLEAR)
                prefs.remove(Keys.YTM_PENDING_AT)
            }
        }
        return removal
    }

    suspend fun markYouTubeSessionHealth(isVerified: Boolean, needsReauth: Boolean) {
        context.rexDataStore.edit { prefs ->
            val vault = readYouTubeVault(prefs)
            val activeId = vault.activeAccountId
            if (activeId.isNotBlank()) {
                val nextVault = YouTubeAccountVaultEngine.updateAccountHealth(vault, activeId, isVerified, needsReauth)
                prefs[Keys.YTM_SAVED_ACCOUNTS_JSON] = YouTubeAccountVaultEngine.encodeVault(nextVault.accounts)
            }
            prefs[Keys.YTM_VERIFIED] = isVerified
            prefs[Keys.YTM_NEEDS_REAUTH] = needsReauth
        }
    }

    suspend fun updateYouTubeAccountHealth(accountId: String, isVerified: Boolean, needsReauth: Boolean) {
        context.rexDataStore.edit { prefs ->
            val vault = readYouTubeVault(prefs)
            val nextVault = YouTubeAccountVaultEngine.updateAccountHealth(vault, accountId, isVerified, needsReauth)
            prefs[Keys.YTM_SAVED_ACCOUNTS_JSON] = YouTubeAccountVaultEngine.encodeVault(nextVault.accounts)
            if (nextVault.activeAccountId == accountId) {
                prefs[Keys.YTM_VERIFIED] = isVerified
                prefs[Keys.YTM_NEEDS_REAUTH] = needsReauth
            }
        }
    }

    suspend fun updateYouTubeSyncTimestamp(timestampMs: Long) {
        context.rexDataStore.edit { prefs ->
            val vault = readYouTubeVault(prefs)
            val activeId = vault.activeAccountId
            if (activeId.isNotBlank()) {
                val nextVault = YouTubeAccountVaultEngine.updateAccountSyncTimestamp(vault, activeId, timestampMs)
                prefs[Keys.YTM_SAVED_ACCOUNTS_JSON] = YouTubeAccountVaultEngine.encodeVault(nextVault.accounts)
            }
            prefs[Keys.YTM_LAST_SYNC] = timestampMs
            prefs[Keys.YTM_VERIFIED] = true
            prefs[Keys.YTM_NEEDS_REAUTH] = false
        }
    }

    suspend fun clearYouTubeMusicSession() {
        context.rexDataStore.edit { prefs ->
            val previousActiveId = readYouTubeVault(prefs).activeAccountId
            swapAccountPreferenceBuckets(
                prefs = prefs,
                previousActiveId = previousActiveId,
                nextActiveId = "",
                validAccountIds = emptySet(),
                dropOutgoingBucket = true
            )
            prefs.remove(Keys.YTM_SAVED_ACCOUNTS_JSON)
            prefs.remove(Keys.YTM_ACCOUNT_PREFS_JSON)
            prefs.remove(Keys.YTM_ROOM_OWNER_ACCOUNT_ID)
            writeActiveYouTubeAccountKeys(prefs, null)
            prefs.remove(Keys.YTM_PENDING_ACTIVE)
            prefs.remove(Keys.YTM_PENDING_URL)
            prefs.remove(Keys.YTM_PENDING_CLEAR)
            prefs.remove(Keys.YTM_PENDING_AT)
        }
    }

    suspend fun startPendingYouTubeAuth(
        sourceScreen: String,
        clearCookies: Boolean,
        initialUrl: String = ""
    ) {
        context.rexDataStore.edit {
            it[Keys.YTM_PENDING_ACTIVE] = true
            it[Keys.YTM_PENDING_SOURCE] = sourceScreen
            it[Keys.YTM_PENDING_CLEAR] = clearCookies
            if (initialUrl.isNotBlank()) it[Keys.YTM_PENDING_URL] = initialUrl else it.remove(Keys.YTM_PENDING_URL)
            it[Keys.YTM_PENDING_AT] = System.currentTimeMillis()
        }
    }

    suspend fun updatePendingYouTubeAuthUrl(url: String) {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://")) return
        context.rexDataStore.edit {
            if (it[Keys.YTM_PENDING_ACTIVE] == true) {
                it[Keys.YTM_PENDING_URL] = trimmed
                it[Keys.YTM_PENDING_AT] = System.currentTimeMillis()
            }
        }
    }

    suspend fun clearPendingYouTubeCookiesFlag() {
        context.rexDataStore.edit {
            it[Keys.YTM_PENDING_CLEAR] = false
        }
    }

    suspend fun clearPendingYouTubeAuth() {
        context.rexDataStore.edit {
            it.remove(Keys.YTM_PENDING_ACTIVE)
            it.remove(Keys.YTM_PENDING_URL)
            it.remove(Keys.YTM_PENDING_CLEAR)
            it.remove(Keys.YTM_PENDING_AT)
        }
    }

    suspend fun saveDownloaderConfig(config: DownloaderServerConfig) {
        context.rexDataStore.edit {
            val normalizedQuality = config.preferredQuality
            val normalizedFormat = if (normalizedQuality == DownloadAudioQuality.LOW) {
                "mp3"
            } else {
                config.preferredFormat.lowercase().takeIf { f -> f == "flac" || f == "mp3" } ?: "flac"
            }
            it[Keys.DOWNLOADER_URL] = config.baseUrl.trim().trimEnd('/')
            it[Keys.DOWNLOADER_TOKEN] = config.apiToken.trim()
            it[Keys.DOWNLOADER_AUTO_IMPORT] = config.autoImportToLibrary
            it[Keys.DOWNLOADER_FORMAT] = normalizedFormat
            it[Keys.DOWNLOADER_QUALITY] = normalizedQuality.name
        }
    }

    suspend fun updateDownloaderConfig(
        transform: (DownloaderServerConfig) -> DownloaderServerConfig
    ): DownloaderServerConfig {
        var resulting = DownloaderServerConfig()
        context.rexDataStore.edit { prefs ->
            val current = DownloaderServerConfig(
                baseUrl = prefs[Keys.DOWNLOADER_URL] ?: "http://10.0.2.2:8765",
                apiToken = prefs[Keys.DOWNLOADER_TOKEN] ?: "",
                autoImportToLibrary = prefs[Keys.DOWNLOADER_AUTO_IMPORT] ?: true,
                preferredFormat = prefs[Keys.DOWNLOADER_FORMAT]?.lowercase()
                    ?.takeIf { f -> f == "flac" || f == "mp3" } ?: "flac",
                preferredQuality = prefs[Keys.DOWNLOADER_QUALITY]?.let { q ->
                    runCatching { DownloadAudioQuality.valueOf(q) }.getOrNull()
                } ?: DownloadAudioQuality.HIGH
            )
            val next = transform(current)
            val normalizedQuality = next.preferredQuality
            val normalizedFormat = if (normalizedQuality == DownloadAudioQuality.LOW) {
                "mp3"
            } else {
                next.preferredFormat.lowercase().takeIf { f -> f == "flac" || f == "mp3" } ?: "flac"
            }
            resulting = next.copy(preferredFormat = normalizedFormat, preferredQuality = normalizedQuality)
            prefs[Keys.DOWNLOADER_URL] = resulting.baseUrl.trim().trimEnd('/')
            prefs[Keys.DOWNLOADER_TOKEN] = resulting.apiToken.trim()
            prefs[Keys.DOWNLOADER_AUTO_IMPORT] = resulting.autoImportToLibrary
            prefs[Keys.DOWNLOADER_FORMAT] = resulting.preferredFormat
            prefs[Keys.DOWNLOADER_QUALITY] = resulting.preferredQuality.name
        }
        return resulting
    }

    suspend fun saveFallbackDspSettings(settings: DspSettings) {
        context.rexDataStore.edit {
            it[Keys.FALLBACK_DSP_JSON] = json.encodeToString(settings)
        }
    }

    suspend fun setLikedSongsPinned(pinned: Boolean, pinnedAtMs: Long) {
        context.rexDataStore.edit {
            it[Keys.LIKED_SONGS_PINNED] = pinned
            it[Keys.LIKED_SONGS_PINNED_AT] = if (pinned) pinnedAtMs else 0L
        }
    }

    suspend fun setDownloadedPinned(pinned: Boolean, pinnedAtMs: Long) {
        context.rexDataStore.edit {
            it[Keys.DOWNLOADED_PINNED] = pinned
            it[Keys.DOWNLOADED_PINNED_AT] = if (pinned) pinnedAtMs else 0L
        }
    }

    suspend fun setKillMusicOnExit(enabled: Boolean) {
        context.rexDataStore.edit {
            it[Keys.KILL_MUSIC_ON_EXIT] = enabled
        }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.rexDataStore.edit {
            it[Keys.AUTO_CHECK_UPDATES] = enabled
        }
    }

    suspend fun setUpdateNotificationsEnabled(enabled: Boolean) {
        context.rexDataStore.edit {
            it[Keys.UPDATE_NOTIFICATIONS_ENABLED] = enabled
        }
    }

    suspend fun recordNotifiedUpdate(versionCode: Int, versionName: String) {
        context.rexDataStore.edit {
            it[Keys.LAST_NOTIFIED_UPDATE_CODE] = versionCode.toLong()
            it[Keys.LAST_NOTIFIED_UPDATE_NAME] = versionName.trim()
        }
    }

    suspend fun setOnlineModeEnabled(enabled: Boolean) {
        context.rexDataStore.edit {
            it[Keys.ONLINE_MODE_ENABLED] = enabled
        }
    }

    suspend fun setOnlineStreamQuality(quality: OnlineStreamQuality) {
        context.rexDataStore.edit {
            it[Keys.ONLINE_STREAM_QUALITY] = quality.name
        }
    }

    suspend fun setLyricsProvider(provider: LyricsProviderPreference) {
        context.rexDataStore.edit {
            it[Keys.LYRICS_PROVIDER] = provider.name
        }
    }

    suspend fun setDeviceFolderPinned(pinned: Boolean, pinnedAtMs: Long) {
        context.rexDataStore.edit {
            it[Keys.DEVICE_FOLDER_PINNED] = pinned
            it[Keys.DEVICE_FOLDER_PINNED_AT] = if (pinned) pinnedAtMs else 0L
        }
    }

    suspend fun setShareListeningActivity(enabled: Boolean) {
        context.rexDataStore.edit {
            it[Keys.SHARE_LISTENING_ACTIVITY] = enabled
        }
    }

    suspend fun setSpotifyShareListeningActivity(enabled: Boolean) {
        context.rexDataStore.edit {
            it[Keys.SPOTIFY_SHARE_LISTENING_ACTIVITY] = enabled
        }
    }

    suspend fun setAlbumPinned(albumKey: String, pinned: Boolean, pinnedAtMs: Long) {
        updatePinnedMap(Keys.PINNED_ALBUMS, albumKey, pinned, pinnedAtMs, syncYtBucket = YouTubeSessionIsolationEngine.isYouTubeAlbumKey(albumKey))
    }

    suspend fun setArtistPinned(
        artistKey: String,
        pinned: Boolean,
        pinnedAtMs: Long,
        isYouTubeArtist: Boolean? = null
    ) {
        val cleanKey = artistKey.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val current = decodePinnedMap(prefs[Keys.PINNED_ARTISTS]).toMutableMap()
            if (pinned) {
                if (!current.containsKey(cleanKey)) current[cleanKey] = pinnedAtMs
            } else {
                current.remove(cleanKey)
            }
            prefs[Keys.PINNED_ARTISTS] = current.entries.map { (k, ts) -> "$k|$ts" }.toSet()
            val belongsToYt = isYouTubeArtist ?: (
                YouTubeSessionIsolationEngine.isYouTubeArtistCollectionKey(cleanKey) ||
                    ((prefs[Keys.ONLINE_MODE_ENABLED] == true) && (prefs[Keys.ACTIVE_ONLINE_SOURCE] ?: "YOUTUBE_MUSIC") != "SPOTIFY")
                )
            if (belongsToYt) {
                syncActiveYouTubeBucketFromGlobal(
                    prefs = prefs,
                    extraTrackedPinArtistKey = if (pinned) cleanKey else null,
                    removedPinArtistKey = if (!pinned) cleanKey else null
                )
            }
        }
    }

    suspend fun setYtPlaylistPinned(playlistId: String, pinned: Boolean, pinnedAtMs: Long) {
        updatePinnedMap(
            Keys.PINNED_YT_PLAYLISTS,
            playlistId,
            pinned,
            pinnedAtMs,
            syncYtBucket = YouTubeSessionIsolationEngine.isYouTubePinnedPlaylistKey(playlistId)
        )
    }

    suspend fun setAlbumFavorite(albumKey: String, favorite: Boolean) {
        updateStringFlagSet(Keys.FAVORITE_ALBUM_KEYS, albumKey, favorite, syncYtBucket = YouTubeSessionIsolationEngine.isYouTubeAlbumKey(albumKey))
    }

    suspend fun setPlaylistFavorite(playlistKey: String, favorite: Boolean) {
        updateStringFlagSet(Keys.FAVORITE_PLAYLIST_KEYS, playlistKey, favorite, syncYtBucket = YouTubeSessionIsolationEngine.isYouTubePlaylistFavKey(playlistKey))
    }

    suspend fun setArtistSubscribed(
        artistKey: String,
        subscribed: Boolean,
        isYouTubeArtist: Boolean? = null
    ) {
        val cleanKey = artistKey.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val next = (prefs[Keys.SUBSCRIBED_ARTISTS] ?: emptySet()).toMutableSet()
            if (subscribed) next.add(cleanKey) else next.remove(cleanKey)
            prefs[Keys.SUBSCRIBED_ARTISTS] = next
            val belongsToYt = isYouTubeArtist ?: (
                YouTubeSessionIsolationEngine.isYouTubeArtistCollectionKey(cleanKey) ||
                    ((prefs[Keys.ONLINE_MODE_ENABLED] == true) && (prefs[Keys.ACTIVE_ONLINE_SOURCE] ?: "YOUTUBE_MUSIC") != "SPOTIFY")
                )
            if (belongsToYt) {
                syncActiveYouTubeBucketFromGlobal(
                    prefs = prefs,
                    extraTrackedSubArtistKey = if (subscribed) cleanKey else null,
                    removedSubArtistKey = if (!subscribed) cleanKey else null
                )
            }
        }
    }

    suspend fun upsertSavedOnlineCollection(item: SavedOnlineCollection) {
        val cleanKey = item.key.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val current = decodeSavedOnlineCollections(prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON]).toMutableList()
            val idx = current.indexOfFirst { it.key == cleanKey }
            if (idx >= 0) {
                current[idx] = item
            } else {
                current.add(0, item)
            }
            prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON] = json.encodeToString(current)
            if (YouTubeSessionIsolationEngine.isYouTubeCollection(item)) {
                syncActiveYouTubeBucketFromGlobal(prefs)
            }
        }
    }

    suspend fun removeSavedOnlineCollection(key: String) {
        val cleanKey = key.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val existing = decodeSavedOnlineCollections(prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON])
            val removedItem = existing.firstOrNull { it.key == cleanKey }
            val current = existing.filterNot { it.key == cleanKey }
            prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON] = json.encodeToString(current)
            if (removedItem != null && YouTubeSessionIsolationEngine.isYouTubeCollection(removedItem)) {
                syncActiveYouTubeBucketFromGlobal(prefs)
            }
        }
    }

    private suspend fun updateStringFlagSet(
        key: Preferences.Key<Set<String>>,
        itemKey: String,
        enabled: Boolean,
        syncYtBucket: Boolean = false
    ) {
        val cleanKey = itemKey.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val next = (prefs[key] ?: emptySet()).toMutableSet()
            if (enabled) next.add(cleanKey) else next.remove(cleanKey)
            prefs[key] = next
            if (syncYtBucket) syncActiveYouTubeBucketFromGlobal(prefs)
        }
    }

    private fun decodeSavedOnlineCollections(raw: String?): List<SavedOnlineCollection> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<SavedOnlineCollection>>(raw)
        }.getOrDefault(emptyList())
    }

    private suspend fun updatePinnedMap(
        key: Preferences.Key<Set<String>>,
        itemKey: String,
        pinned: Boolean,
        pinnedAtMs: Long,
        syncYtBucket: Boolean = false
    ) {
        val cleanKey = itemKey.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val current = decodePinnedMap(prefs[key]).toMutableMap()
            if (pinned) {
                if (!current.containsKey(cleanKey)) {
                    current[cleanKey] = pinnedAtMs
                }
            } else {
                current.remove(cleanKey)
            }
            prefs[key] = current.entries.map { (k, ts) -> "$k|$ts" }.toSet()
            if (syncYtBucket) syncActiveYouTubeBucketFromGlobal(prefs)
        }
    }

    private fun decodePinnedMap(rawSet: Set<String>?): Map<String, Long> {
        if (rawSet.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, Long>(rawSet.size)
        for (entry in rawSet) {
            val sepIdx = entry.lastIndexOf('|')
            if (sepIdx > 0 && sepIdx < entry.lastIndex) {
                val keyPart = entry.substring(0, sepIdx)
                val tsPart = entry.substring(sepIdx + 1).toLongOrNull() ?: 0L
                if (keyPart.isNotBlank()) result[keyPart] = tsPart
            }
        }
        return result
    }
}
