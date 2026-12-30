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
import com.rexmusic.app.domain.model.AutoDjSettings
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
import com.rexmusic.app.domain.model.YouTubeMusicAccountSession
import com.rexmusic.app.domain.model.YouTubeMusicCredentials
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
    val autoDjSettings: AutoDjSettings = AutoDjSettings(),
    val spotifyClientId: String = "",
    val spotifyRateLimitedUntilMs: Long = 0L,
    val spotifySession: SpotifyUserSession = SpotifyUserSession(),
    val youtubeMusicSession: YouTubeMusicAccountSession = YouTubeMusicAccountSession(),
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
    val savedOnlineCollections: List<SavedOnlineCollection> = emptyList()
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

        val AUTOMIX_ENABLED = booleanPreferencesKey("automix_enabled")
        val AUTO_DJ_ENABLED = booleanPreferencesKey("auto_dj_enabled")
        val CROSSFADE_ENABLED = booleanPreferencesKey("crossfade_enabled")
        val CROSSFADE_DURATION_SEC = floatPreferencesKey("crossfade_duration_sec")
        val MAX_CROSSFADE_DURATION_SEC = floatPreferencesKey("max_crossfade_duration_sec")
        val BEAT_MATCHING = booleanPreferencesKey("beat_matching_enabled")
        val ENERGY_MATCHING = booleanPreferencesKey("energy_matching_enabled")
        val HARMONIC_MATCHING = booleanPreferencesKey("harmonic_matching_enabled")
        val BASS_SWAP = booleanPreferencesKey("bass_swap_enabled")
        val AUTO_SKIP_SILENCE = booleanPreferencesKey("auto_skip_silence_enabled")
        val DJ_TRANSITION_STYLE = stringPreferencesKey("dj_transition_style")
        val DJ_FILTER_SWEEP = booleanPreferencesKey("dj_filter_sweep_enabled")
        val DJ_ECHO_OUT = booleanPreferencesKey("dj_echo_out_enabled")
        val DJ_TEMPO_SYNC = booleanPreferencesKey("dj_tempo_sync_enabled")
        val DJ_AI_STEM_MASHUP = booleanPreferencesKey("dj_ai_stem_mashup_enabled")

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

        UserPreferencesSnapshot(
            scanMode = prefs.safeString(Keys.SCAN_MODE)?.let {
                runCatching { LibraryScanMode.valueOf(it) }.getOrNull()
            } ?: LibraryScanMode.SELECTED_FOLDERS_ONLY,
            lastSelectedFolderUri = prefs.safeString(Keys.LAST_FOLDER_URI),
            sortOrder = prefs.safeString(Keys.SORT_ORDER)?.let {
                runCatching { TrackSortOrder.valueOf(it) }.getOrNull()
            } ?: TrackSortOrder.TITLE_ASC,
            appThemeStyle = prefs.safeString(Keys.APP_THEME_STYLE)?.let {
                runCatching { RexAppThemeStyle.valueOf(it) }.getOrNull()
            } ?: RexAppThemeStyle.VINYL_STUDIO,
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
            autoDjSettings = AutoDjSettings(
                automixEnabled = prefs.safeBoolean(Keys.AUTOMIX_ENABLED) ?: true,
                autoDjEnabled = prefs.safeBoolean(Keys.AUTO_DJ_ENABLED) ?: false,
                crossfadeEnabled = prefs.safeBoolean(Keys.CROSSFADE_ENABLED) ?: true,
                crossfadeDurationSec = prefs.safeFloat(Keys.CROSSFADE_DURATION_SEC) ?: 5.0f,
                maxCrossfadeDurationSec = prefs.safeFloat(Keys.MAX_CROSSFADE_DURATION_SEC) ?: 15.0f,
                beatMatchingEnabled = prefs.safeBoolean(Keys.BEAT_MATCHING) ?: true,
                energyMatchingEnabled = prefs.safeBoolean(Keys.ENERGY_MATCHING) ?: true,
                harmonicMatchingEnabled = prefs.safeBoolean(Keys.HARMONIC_MATCHING) ?: true,
                bassSwapEnabled = prefs.safeBoolean(Keys.BASS_SWAP) ?: true,
                autoSkipSilenceEnabled = prefs.safeBoolean(Keys.AUTO_SKIP_SILENCE) ?: false,
                transitionStyle = prefs.safeString(Keys.DJ_TRANSITION_STYLE)?.let {
                    runCatching { com.rexmusic.app.domain.model.DjTransitionStyle.valueOf(it) }.getOrNull()
                } ?: com.rexmusic.app.domain.model.DjTransitionStyle.AUTO,
                filterSweepEnabled = prefs.safeBoolean(Keys.DJ_FILTER_SWEEP) ?: true,
                echoOutEnabled = prefs.safeBoolean(Keys.DJ_ECHO_OUT) ?: true,
                tempoSyncEnabled = prefs.safeBoolean(Keys.DJ_TEMPO_SYNC) ?: true,
                aiStemMashupEnabled = prefs.safeBoolean(Keys.DJ_AI_STEM_MASHUP) ?: true
            ),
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
            youtubeMusicSession = YouTubeMusicAccountSession(
                isConnected = !prefs.safeString(Keys.YTM_COOKIE_HEADER).isNullOrBlank() &&
                    !prefs.safeString(Keys.YTM_SAPISID).isNullOrBlank(),
                isVerified = prefs.safeBoolean(Keys.YTM_VERIFIED) ?: true,
                needsReauth = prefs.safeBoolean(Keys.YTM_NEEDS_REAUTH) ?: false,
                displayName = prefs.safeString(Keys.YTM_DISPLAY_NAME) ?: "",
                handleOrEmail = prefs.safeString(Keys.YTM_HANDLE) ?: "",
                avatarUrl = prefs.safeString(Keys.YTM_AVATAR_URL)?.takeIf { it.isNotBlank() },
                authUserIndex = prefs.safeString(Keys.YTM_AUTH_USER) ?: "0",
                pageId = prefs.safeString(Keys.YTM_PAGE_ID) ?: "",
                lastSyncedAtMs = prefs.safeLong(Keys.YTM_LAST_SYNC) ?: 0L
            ),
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
            savedOnlineCollections = decodeSavedOnlineCollections(prefs.safeString(Keys.SAVED_ONLINE_COLLECTIONS_JSON))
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

    suspend fun saveAutoDjSettings(settings: AutoDjSettings) {
        context.rexDataStore.edit {
            it[Keys.AUTOMIX_ENABLED] = settings.automixEnabled
            it[Keys.AUTO_DJ_ENABLED] = settings.autoDjEnabled
            it[Keys.CROSSFADE_ENABLED] = settings.crossfadeEnabled
            it[Keys.CROSSFADE_DURATION_SEC] = settings.crossfadeDurationSec
            it[Keys.MAX_CROSSFADE_DURATION_SEC] = settings.maxCrossfadeDurationSec
            it[Keys.BEAT_MATCHING] = settings.beatMatchingEnabled
            it[Keys.ENERGY_MATCHING] = settings.energyMatchingEnabled
            it[Keys.HARMONIC_MATCHING] = settings.harmonicMatchingEnabled
            it[Keys.BASS_SWAP] = settings.bassSwapEnabled
            it[Keys.AUTO_SKIP_SILENCE] = settings.autoSkipSilenceEnabled
            it[Keys.DJ_TRANSITION_STYLE] = settings.transitionStyle.name
            it[Keys.DJ_FILTER_SWEEP] = settings.filterSweepEnabled
            it[Keys.DJ_ECHO_OUT] = settings.echoOutEnabled
            it[Keys.DJ_TEMPO_SYNC] = settings.tempoSyncEnabled
            it[Keys.DJ_AI_STEM_MASHUP] = settings.aiStemMashupEnabled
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

    suspend fun saveYouTubeMusicSession(
        credentials: YouTubeMusicCredentials,
        account: YouTubeMusicAccountSession
    ) {
        context.rexDataStore.edit {
            it[Keys.YTM_COOKIE_HEADER] = credentials.cookieHeader
            it[Keys.YTM_SAPISID] = credentials.sapisid
            it[Keys.YTM_VISITOR_DATA] = credentials.visitorData
            it[Keys.YTM_CLIENT_VERSION] = credentials.clientVersion
            it[Keys.YTM_DATA_SYNC_ID] = credentials.dataSyncId
            it[Keys.YTM_PAGE_ID] = credentials.pageId.ifBlank { account.pageId }
            it[Keys.YTM_AUTH_USER] = credentials.authUserIndex.ifBlank { account.authUserIndex }
            it[Keys.YTM_DISPLAY_NAME] = account.displayName
            it[Keys.YTM_HANDLE] = account.handleOrEmail
            if (!account.avatarUrl.isNullOrBlank()) {
                it[Keys.YTM_AVATAR_URL] = account.avatarUrl
            } else {
                it.remove(Keys.YTM_AVATAR_URL)
            }
            if (account.lastSyncedAtMs > 0L) {
                it[Keys.YTM_LAST_SYNC] = account.lastSyncedAtMs
            }
            it[Keys.YTM_VERIFIED] = account.isVerified
            it[Keys.YTM_NEEDS_REAUTH] = account.needsReauth
            it.remove(Keys.YTM_PENDING_ACTIVE)
            it.remove(Keys.YTM_PENDING_URL)
            it.remove(Keys.YTM_PENDING_CLEAR)
            it.remove(Keys.YTM_PENDING_AT)
        }
    }

    suspend fun markYouTubeSessionHealth(isVerified: Boolean, needsReauth: Boolean) {
        context.rexDataStore.edit {
            it[Keys.YTM_VERIFIED] = isVerified
            it[Keys.YTM_NEEDS_REAUTH] = needsReauth
        }
    }

    suspend fun updateYouTubeSyncTimestamp(timestampMs: Long) {
        context.rexDataStore.edit {
            it[Keys.YTM_LAST_SYNC] = timestampMs
            it[Keys.YTM_VERIFIED] = true
            it[Keys.YTM_NEEDS_REAUTH] = false
        }
    }

    suspend fun clearYouTubeMusicSession() {
        context.rexDataStore.edit {
            it.remove(Keys.YTM_COOKIE_HEADER)
            it.remove(Keys.YTM_SAPISID)
            it.remove(Keys.YTM_VISITOR_DATA)
            it.remove(Keys.YTM_CLIENT_VERSION)
            it.remove(Keys.YTM_DATA_SYNC_ID)
            it.remove(Keys.YTM_PAGE_ID)
            it.remove(Keys.YTM_AUTH_USER)
            it.remove(Keys.YTM_DISPLAY_NAME)
            it.remove(Keys.YTM_HANDLE)
            it.remove(Keys.YTM_AVATAR_URL)
            it.remove(Keys.YTM_LAST_SYNC)
            it.remove(Keys.YTM_VERIFIED)
            it.remove(Keys.YTM_NEEDS_REAUTH)
            it.remove(Keys.YTM_PENDING_ACTIVE)
            it.remove(Keys.YTM_PENDING_URL)
            it.remove(Keys.YTM_PENDING_CLEAR)
            it.remove(Keys.YTM_PENDING_AT)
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
        updatePinnedMap(Keys.PINNED_ALBUMS, albumKey, pinned, pinnedAtMs)
    }

    suspend fun setArtistPinned(artistKey: String, pinned: Boolean, pinnedAtMs: Long) {
        updatePinnedMap(Keys.PINNED_ARTISTS, artistKey, pinned, pinnedAtMs)
    }

    suspend fun setYtPlaylistPinned(playlistId: String, pinned: Boolean, pinnedAtMs: Long) {
        updatePinnedMap(Keys.PINNED_YT_PLAYLISTS, playlistId, pinned, pinnedAtMs)
    }

    suspend fun setAlbumFavorite(albumKey: String, favorite: Boolean) {
        updateStringFlagSet(Keys.FAVORITE_ALBUM_KEYS, albumKey, favorite)
    }

    suspend fun setPlaylistFavorite(playlistKey: String, favorite: Boolean) {
        updateStringFlagSet(Keys.FAVORITE_PLAYLIST_KEYS, playlistKey, favorite)
    }

    suspend fun setArtistSubscribed(artistKey: String, subscribed: Boolean) {
        updateStringFlagSet(Keys.SUBSCRIBED_ARTISTS, artistKey, subscribed)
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
        }
    }

    suspend fun removeSavedOnlineCollection(key: String) {
        val cleanKey = key.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val current = decodeSavedOnlineCollections(prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON])
                .filterNot { it.key == cleanKey }
            prefs[Keys.SAVED_ONLINE_COLLECTIONS_JSON] = json.encodeToString(current)
        }
    }

    private suspend fun updateStringFlagSet(
        key: Preferences.Key<Set<String>>,
        itemKey: String,
        enabled: Boolean
    ) {
        val cleanKey = itemKey.trim()
        if (cleanKey.isBlank()) return
        context.rexDataStore.edit { prefs ->
            val next = (prefs[key] ?: emptySet()).toMutableSet()
            if (enabled) next.add(cleanKey) else next.remove(cleanKey)
            prefs[key] = next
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
        pinnedAtMs: Long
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
