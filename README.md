<div align="center">

<img src="website/assets/logo.jpeg" alt="RexMusic Official Logo" width="116" />

# RexMusic

**Offline-first audiophile Android music player built for IEMs, USB-C DACs, and clean local libraries.**

[![Release v1.0.55](https://img.shields.io/badge/Release-v1.0.55-10b981?style=for-the-badge&logo=android&logoColor=white)](https://github.com/shuban2007/rexmusic/releases/tag/v1.0.55)
[![Android 8+](https://img.shields.io/badge/Android-8%2B-047857?style=for-the-badge)](https://github.com/shuban2007/rexmusic/releases/download/v1.0.55/RexMusic-1.0.55.apk)
[![Kotlin & Jetpack Compose](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://github.com/shuban2007/rexmusic)
[![Website Live](https://img.shields.io/badge/Website-rexmusic.antideploy.app-18181b?style=for-the-badge&logo=googlechrome&logoColor=white)](https://rexmusic.antideploy.app)

[**🌐 Official Website**](https://rexmusic.antideploy.app) • [**⬇️ Download APK (v1.0.55)**](https://github.com/shuban2007/rexmusic/releases/download/v1.0.55/RexMusic-1.0.55.apk) • [**📖 Install Guide**](https://rexmusic.antideploy.app/download) • [**📦 Releases**](https://github.com/shuban2007/rexmusic/releases)

<br />

<img src="app/assets/readme_hero.png" alt="RexMusic Vinyl Turntable and Liquid Glass dual player showcase beside wired IEMs and USB-C DAC" width="660" />

</div>

---

## Why I Built RexMusic

I got tired of local Android music players feeling dated and streaming apps locking lossless sound behind subscriptions, ads, and cluttered feeds.

If you listen with wired **In-Ear Monitors (IEMs)**, balanced **USB-C DAC dongles**, or good headphones on Android, existing players tend to fail in the same annoying ways:
- Forcing you to scan every folder on your phone instead of just your chosen music directories.
- Forgetting or resetting your EQ every time you swap between IEMs, USB DACs, Bluetooth earbuds, and speakers.
- Treating visual polish, seamless crossfade/gapless playback, and real synced lyrics like afterthoughts.

**RexMusic** brings all of that together in one fast, offline-first native app — **no subscriptions, no forced accounts, and no tracking**.

---

## Screenshots

<div align="center">

### Signature Player Themes & Home
<table>
  <tr>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/HomePage.jpeg" alt="RexMusic Home Feed" width="210" /><br />
      <sub><b>Home Feed</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/LiquidGlassPlayer.jpeg" alt="Liquid Glass Player" width="210" /><br />
      <sub><b>Liquid Glass Player</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/TurnTablePlayer.jpeg" alt="Vinyl Turntable Dark" width="210" /><br />
      <sub><b>Vinyl Turntable (Dark)</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/Turntable(Light).jpeg" alt="Vinyl Turntable Cream Light" width="210" /><br />
      <sub><b>Vinyl Turntable (Light)</b></sub>
    </td>
  </tr>
</table>

### Lyrics, Library, Sync & Direct Downloads
<table>
  <tr>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/PotraitLyrics.jpeg" alt="Word-by-Word Karaoke Lyrics" width="210" /><br />
      <sub><b>Karaoke Lyrics</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/LibraryWithSpotifySync.jpeg" alt="Library and Playlists" width="210" /><br />
      <sub><b>Unified Library</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/SpotifyConnect.jpeg" alt="Spotify OAuth Import" width="210" /><br />
      <sub><b>Spotify Import</b></sub>
    </td>
    <td align="center" width="25%">
      <img src="website/assets/screenshots/DownloadByLink.jpeg" alt="On-Device Playlist & Track Downloads" width="210" /><br />
      <sub><b>On-Device Downloads</b></sub>
    </td>
  </tr>
</table>

### Audio Lab & Hardware EQ
<table>
  <tr>
    <td align="center" width="50%">
      <img src="website/assets/screenshots/AudioLab.jpeg" alt="Audio Lab DSP & Equalizer" width="230" /><br />
      <sub><b>Audio Lab Studio DSP</b></sub>
    </td>
    <td align="center" width="50%">
      <img src="website/assets/screenshots/EquilizerProfiles.jpeg" alt="Per-Device Sound Profiles" width="230" /><br />
      <sub><b>Per-Device EQ Profiles</b></sub>
    </td>
  </tr>
</table>

### Adaptive Landscape Views
<table>
  <tr>
    <td align="center" width="50%">
      <img src="website/assets/screenshots/LandscapeTurntable(Dark).jpeg" alt="Landscape Vinyl Turntable" width="410" /><br />
      <sub><b>Landscape Turntable Deck</b></sub>
    </td>
    <td align="center" width="50%">
      <img src="website/assets/screenshots/LandscapeLyrics.jpeg" alt="Landscape Karaoke Lyrics" width="410" /><br />
      <sub><b>Landscape Karaoke Mode</b></sub>
    </td>
  </tr>
</table>

</div>

---

## Key Features (Short & Simple)

- **Three Crafted UI Themes** — Switch between real-time optical **Liquid Glass** shaders, a Dieter Rams-inspired **Vinyl Turntable** (`Dark Anodized` & `Cream Light`, default on System Auto) where tapping the tonearm plays or pauses your track, and minimal **Material 3** — all with pure-black AMOLED mode.
- **Pick Only Your Music Folders** — Powered by Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`), so only the directories you authorize are indexed and deduplicated cleanly across `FLAC`, `WAV`, `MP3`, `M4A`, `AAC`, `OGG`, and `OPUS`.
- **Per-Device Sound Profiles** — Plug in your IEMs, USB-C DAC, or Bluetooth headphones and RexMusic automatically recalls that exact device's saved EQ & DSP curve without interrupting playback.
- **Audio Lab Studio DSP** — 10-band graphic EQ, 5-band parametric EQ, preamp, bass & treble shaping, loudness presets, limiter/compressor, stereo widening, BS2B crossfeed, reverb, impulse response convolution, and instant per-card reset controls.
- **Crossfade, Gapless Playback & Auto-Skip Silence** — Smooth equal-power crossfades, seamless gapless album transitions, and automatic silence skipping built cleanly into the playback pipeline.
- **Word-by-Word Karaoke Lyrics** — Smooth synced glowing lyrics sourced from offline `.lrc` sidecars, embedded tags, and [LRCLIB](https://lrclib.net), with auto-blur focus and tap-to-seek.
- **Isolated Online Mode & On-Device Downloads** — Keep Offline Local folders, **YouTube Music** (with authenticated listening history reporting that respects Share Listening Activity), and **Spotify** (OAuth 2.0 PKCE with your free Client ID and honest rate-limit cooldown) strictly separate, or paste any playlist/album/track link to download in **Lossless FLAC** or **320 kbps MP3** straight on your device.
- **System Media & In-App Updates** — Reliable notification, lock-screen, Bluetooth, and Android Auto controls with resilient cover-art recovery plus lightweight update checks from our site.

### Home Screen Widgets

**4 Adaptive Home Screen Widgets** built with native `RemoteViews` — inspired by Xiaomi Music's clean card ergonomics, styled in **Material 3** or **Vinyl** (no Liquid Glass widget) with auto-synced **Light / Dark / Auto** Appearance from Settings, GPU-animated 3-layer turntable spin, and clean standalone picker previews:

- **Search & Player** (`4×2`) — Top rounded artwork, track metadata, and Prev / Play-Pause / Next controls paired with a full-width quick Search pill.
- **Compact Strip** (`4×1`) — Slim playback bar with artwork, title/artist, and a 5-icon transport strip (Shuffle/Repeat, Prev, Play-Pause, Next, Like).
- **Player & Quick Grid** (`4×2`) — Now-playing controls beside a 2×2 rounded-square shortcut grid tailored to Offline, YouTube Music, or Spotify mode.
- **Hero / Turntable Player** (`4×2`) — Large rounded cover art (Material 3) or a GPU-animated 3-layer spinning Vinyl platter with pivoting tonearm (tapping the turntable opens the player; only buttons pause/play).

---

## Download & Install

| Resource | Link | Details |
|---|---|---|
| **Official Website** | [rexmusic.antideploy.app](https://rexmusic.antideploy.app) | Full showcase, live feature walkthrough & changelog |
| **Download Portal** | [rexmusic.antideploy.app/download](https://rexmusic.antideploy.app/download) | Guided install instructions & checksum verification |
| **Latest Stable (`v1.0.55`)** | [**RexMusic-1.0.55.apk**](https://github.com/shuban2007/rexmusic/releases/download/v1.0.55/RexMusic-1.0.55.apk) | Android 8+ • `86.9 MB` • [Release Notes](https://github.com/shuban2007/rexmusic/releases/tag/v1.0.55) |
| **Archived Offline-Only (`v1.0.22`)** | [**RexMusic-1.0.22.apk**](https://github.com/shuban2007/rexmusic/releases/download/v1.0.22/RexMusic-1.0.22.apk) | Android 8+ • `134.0 MB` • [Release Notes](https://github.com/shuban2007/rexmusic/releases/tag/v1.0.22) |

> **APK SHA-256 (`v1.0.55`):** `e58dd5c1e82777640a9d5a7a655ea256bdae9e10c0be7a287d43f2fbeb52bc35`  
> **Archived APK SHA-256 (`v1.0.22`):** `7ed03d20117ce65a0cacfdb7e643490b46ec56928dbfc8b5572379720d86d588`

### Quick 3-Step Setup on Android
1. Download **[RexMusic-1.0.55.apk](https://github.com/shuban2007/rexmusic/releases/download/v1.0.55/RexMusic-1.0.55.apk)** on your phone.
2. Open the APK and allow **Install unknown apps** for your browser or Files app once prompted.
3. Launch RexMusic, open **Library -> Folders**, select your music folders, and press play.

---

## Built With Gratitude for Open Source

RexMusic would not exist without the incredible open-source projects, audio researchers, and Android libraries that power or inspired parts of this stack. Huge thanks to their maintainers and communities:

### UI, Blur & Motion
- [**Kyant0 / AndroidLiquidGlass**](https://github.com/Kyant0/AndroidLiquidGlass) (`Apache-2.0`) — Real-time liquid glass shaders (`backdrop-android`), light refraction, and smooth capsule shapes (`shapes-android`).
- [**miller198 / ComposeCircleAudioVisualizer**](https://github.com/miller198/ComposeCircleAudioVisualizer) (`Apache-2.0`) — Catmull-Rom spline wave rings and radial pulse bars inspiring our zero-permission 32-band circular visualizers.
- [**chrisbanes / Haze**](https://github.com/chrisbanes/haze) (`Apache-2.0`) — Cross-version frosted glass fallback for Android 8+ compatibility.
- [**Calvin-LL / Reorderable**](https://github.com/Calvin-LL/Reorderable) (`Apache-2.0`) — Tactile drag-and-drop queue sorting.
- [**coil-kt / Coil 3**](https://github.com/coil-kt/coil) (`Apache-2.0`) — Fast asynchronous artwork loading paired with AndroidX Palette color extraction.
- [**mrdoob / three.js**](https://github.com/mrdoob/three.js) (`MIT`) — Interactive WebGL frequency wave scene on the RexMusic website.

### Audio Engine, DSP & Acquisition
- [**androidx / media (Media3)**](https://github.com/androidx/media) (`Apache-2.0`) — ExoPlayer, MediaSessionService, lock-screen, Bluetooth AVRCP, and Android Auto integration.
- [**MuwMx / YumaPlayer**](https://github.com/MuwMx/YumaPlayer) (`GPL-3.0` Reference) — Architectural inspiration for continuous dual-deck equal-power crossfade design.
- [**james34602 / JamesDSPManager**](https://github.com/james34602/JamesDSPManager) (`GPL-2.0` Reference) — Conceptual inspiration for audiophile EQ stages, BS2B crossfeed, stereo width, and dynamic processing.
- [**TeamNewPipe / NewPipeExtractor**](https://github.com/TeamNewPipe/NewPipeExtractor) (`GPL-3.0-or-later`) — Audio-only stream URL extraction (`WebM Opus` / `M4A` / `Low Data`) powering Online Mode inside Media3 ExoPlayer.
- [**sigma67 / ytmusicapi**](https://github.com/sigma67/ytmusicapi) (`MIT` Reference) — Inspiration for structured YouTube Music InnerTube catalog shelves, typed search filters, artist/album parsing, and Watch Radio queues.
- [**junkfood02 / youtubedl-android**](https://github.com/junkfood02/youtubedl-android) (`GPL-3.0` / `LGPL`) — Native mobile audio extraction (`yt-dlp`) and FFmpeg transcoding support.
- [**spotDL / spotify-downloader**](https://github.com/spotDL/spotify-downloader) (`MIT`) — Inspiration for playlist resolution, metadata matching, and the optional companion Python service.
- [**google / desugar_jdk_libs**](https://github.com/google/desugar_jdk_libs) (`GPL-2.0+CE`) — Core library desugaring (`desugar_jdk_libs_nio`) enabling modern Java NIO stream extraction APIs on Android 8+.

### Lyrics, Tags & Android Foundation
- [**LRCLIB**](https://lrclib.net) (`Open API`) — Open community-driven synced lyrics database powering offline-cached Karaoke playback.
- [**Deezer Public API**](https://developers.deezer.com/api) (`Public API`) — Artist portraits and optional catalog metadata enrichment when not cached offline.
- [**jthink / jaudiotagger**](https://bitbucket.org/ijabz/jaudiotagger) (`LGPL-2.1`) — Rich audio tag parsing for FLAC/MP3/M4A/OGG/WAV artwork and metadata.
- [**Square OkHttp**](https://github.com/square/okhttp) & [**Retrofit**](https://github.com/square/retrofit) (`Apache-2.0`) — HTTP, SSE, Spotify OAuth PKCE, LRCLIB, and update networking.
- [**Kotlinx Serialization**](https://github.com/Kotlin/kotlinx.serialization) & [**Coroutines**](https://github.com/Kotlin/kotlinx.coroutines) (`Apache-2.0`) — Structured JSON parsing and async concurrency across playback, sync, and networking.
- [**Google Dagger Hilt**](https://github.com/google/dagger) (`Apache-2.0`) — Compile-time dependency injection powering ViewModels, repositories, and background workers.
- [**Android Jetpack (`Compose`, `Navigation`, `Lifecycle`, `Room`, `DataStore`, `WorkManager`, `Palette`, `DocumentFile`, `Browser`)**](https://developer.android.com/jetpack) & [**Material Design Icons**](https://github.com/google/material-design-icons) (`Apache-2.0`) — Modern reactive UI, local persistence, folder access, and open-source icons.
- [**Figtree & JetBrains Mono**](https://fonts.google.com) (`SIL OFL 1.1`) — Self-hosted typography used on the RexMusic website.

### Home Screen Widgets (Architecture & Design Inspiration)

All 4 widgets are clean-room native `RemoteViews` + offscreen `Canvas` implementations — no `androidx.glance` dependency is bundled and zero GPL code was copied.

| Repository | License | Role / Attribution |
|---|---|---|
| [**androidx / androidx**](https://github.com/androidx/androidx) (`glance-appwidget` ref.) | `Apache-2.0` | Reference for modern Jetpack AppWidget responsive sizing & Material You dynamic color architecture (no Glance dependency bundled). |
| [**android / platform-samples**](https://github.com/android/platform-samples) | `Apache-2.0` | Reference for Android AppWidget `SizeF` responsive layouts & launcher configuration patterns. |
| [**RetroMusicPlayer / RetroMusicPlayer**](https://github.com/RetroMusicPlayer/RetroMusicPlayer) | `GPL-3.0` (Ref.) | Design inspiration for multi-style music player widgets (classic, card, compact) & explicit `PendingIntent` action patterns. Clean-room implementation; zero GPL code copied. |
| [**OxygenCobalt / Auxio**](https://github.com/OxygenCobalt/Auxio) | `GPL-3.0` (Ref.) | Design inspiration for unified adaptive widget scaling & system Light/Dark integration. Clean-room implementation; zero GPL code copied. |
| [**PixelPlayerHQ / PixelPlayer**](https://github.com/PixelPlayerHQ/PixelPlayer) *(formerly `theovilardo/PixelPlayer`)* | `GPL-3.0` (Ref.) | Design inspiration for Material 3 player card / mini-pill widget & cold-start media service action lesson. Clean-room implementation; zero GPL code copied. |
| [**FoedusProgramme / Gramophone**](https://github.com/FoedusProgramme/Gramophone) *(formerly `AkaneTan/Gramophone`)* | `GPL-3.0` (Ref.) | Design inspiration for translucent & Material 3 expressive media widget layouts. Clean-room implementation; zero GPL code copied. |
| [**mardous / BoomingMusic**](https://github.com/mardous/BoomingMusic) | `GPL-3.0` (Ref.) | Clean-room pattern reference for modern Android `RemoteViews` music player widget architecture & transport controls. Zero GPL code copied. |
| [**OuterTune / OuterTune**](https://github.com/OuterTune/OuterTune) | `GPL-3.0` (Ref.) | Clean-room pattern reference for Material 3 media widget layout ergonomics & Media3 session playback integration. Zero GPL code copied. |
| [**anandnet / Harmony-Music**](https://github.com/anandnet/Harmony-Music) | `GPL-3.0` (Ref.) | Clean-room pattern reference for adaptive music widget styling & Android playback control integration. Zero GPL code copied. |

> RexMusic's continuous crossfade engine, 12-stage DSP pipeline, and 4 home screen widgets are original clean-room Kotlin/SDK implementations inspired by audio engineering research and the reference projects above. See [`app/docs/LICENSES_AND_ATTRIBUTION.md`](app/docs/LICENSES_AND_ATTRIBUTION.md) for the full dependency and license audit.

---

<details>
<summary><strong>Developer Guide: Repository Layout & Building from Source</strong></summary>

```text
rexmusic/
├── app/                     # Complete Android Studio / Gradle project + optional spotDL service
│   ├── app/                 # Android application module (com.rexmusic.app)
│   ├── downloader-backend/  # Optional self-hosted FastAPI + spotDL backend
│   ├── docs/                # Backend deployment & open-source license docs
│   └── gradle/              # Version catalog & Gradle wrapper
└── website/                 # Official showcase & APK portal (https://rexmusic.antideploy.app)
```

1. Open [`app/`](app/) in **Android Studio** (or set `sdk.dir` in a gitignored `app/local.properties`).
2. Optional: configure signing or a custom `SPOTIFY_CLIENT_ID` locally via a gitignored `app/keystore.properties`.
3. Build and run unit tests:
   ```bash
   cd app
   ./gradlew testDebugUnitTest assembleDebug
   ```

See [`app/README.md`](app/README.md) and [`app/docs/BACKEND_DEPLOYMENT.md`](app/docs/BACKEND_DEPLOYMENT.md) for architecture details and optional backend setup.

</details>

---

<sub>Independent open-source project (`com.rexmusic.app`) — not affiliated with, endorsed by, or sponsored by Spotify, Apple Music, YouTube, Deezer, LRCLIB, or any reference repository authors.</sub>
