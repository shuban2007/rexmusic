<div align="center">

---

## Why I Built RexMusic

I got tired of local Android music players feeling dated and streaming apps locking lossless sound behind subscriptions, ads, and cluttered feeds.

If you listen with wired **In-Ear Monitors (IEMs)**, balanced **USB-C DAC dongles**, or good headphones on Android, existing players tend to fail in the same annoying ways:

- Forcing you to scan every folder on your phone instead of just your chosen music directories.
- Forgetting or resetting your EQ every time you swap between IEMs, USB DACs, Bluetooth earbuds, and speakers.
- Treating visual polish, gapless/beat-aware crossfades, and real synced lyrics like afterthoughts.

**RexMusic** brings all of that together in one fast, offline-first native app — **no subscriptions, no forced accounts, and no tracking**.

---

## Screenshots

<div align="center">

---

## Key Features

- **Two Crafted UI Themes** — Switch between real-time optical **Liquid Glass** shaders and a Dieter Rams-inspired **Vinyl Turntable** (`Dark Anodized` & `Cream Light`) where tapping the tonearm plays or pauses your track.
- **Pick Only Your Music Folders** — Powered by Android Storage Access Framework (`ACTION_OPEN_DOCUMENT_TREE`), so only the directories you authorize are indexed and deduplicated cleanly across `FLAC`, `WAV`, `MP3`, `M4A`, `AAC`, `OGG`, and `OPUS`.
- **Per-Device Sound Profiles** — Plug in your IEMs, USB-C DAC, or Bluetooth headphones and RexMusic automatically recalls that exact device's saved EQ & DSP curve without interrupting playback.
- **Audio Lab Studio DSP** — 10-band graphic EQ, parametric EQ, preamp, bass & treble shaping, loudness presets, limiter/compressor, stereo widening, BS2B crossfeed, reverb, and instant per-card reset controls.
- **Dual-Deck Auto DJ & Crossfade** — Shared 48 kHz PCM mixing engine supporting seamless equal-power crossfades (`0–15s`), BPM/harmonic transition matching, silence skipping, and zero fake fade swaps.
- **Word-by-Word Karaoke Lyrics** — Smooth synced glowing lyrics sourced from offline `.lrc` sidecars, embedded tags, and [LRCLIB](https://lrclib.net), with auto-blur focus and tap-to-seek.
- **Spotify Import & On-Device Downloads** — Connect Spotify safely via OAuth 2.0 PKCE to sync playlists, or paste any playlist/album/track link to download in **Lossless FLAC** or **320 kbps MP3** straight on your device.
- **System Media & In-App Updates** — Reliable notification, lock-screen, Bluetooth, and Android Auto controls with resilient cover-art recovery plus lightweight update checks from our site.

---

## Download & Install

| Resource                           | Link                                                                                                                 | Details                                                                                                        |
| ---------------------------------- | -------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------- |
| **Official Website**         | [rexmusic.antideploy.app](https://rexmusic.antideploy.app)                                                            | Full showcase, live feature walkthrough & changelog                                                            |
| **Download Portal**          | [rexmusic.antideploy.app/download](https://rexmusic.antideploy.app/download)                                          | Guided install instructions & verified checksum                                                                |
| **Direct APK (`v1.0.22`)** | [**RexMusic-1.0.22.apk**](https://github.com/shuban2007/rexmusic/releases/download/v1.0.22/RexMusic-1.0.22.apk) | Android 8.0–15 • `134.0 MB` • [Release Notes](https://github.com/shuban2007/rexmusic/releases/tag/v1.0.22) |

> **APK SHA-256 (`v1.0.22`):** `7ed03d20117ce65a0cacfdb7e643490b46ec56928dbfc8b5572379720d86d588`

### Quick 3-Step Setup on Android

1. Download **[RexMusic-1.0.22.apk](https://github.com/shuban2007/rexmusic/releases/download/v1.0.22/RexMusic-1.0.22.apk)** on your phone.
2. Open the APK and allow **Install unknown apps** for your browser or Files app once prompted.
3. Launch RexMusic, open **Library -> Folders**, select your music folders, and press play.

---

## Built With Gratitude for Open Source

RexMusic would not exist without the incredible open-source projects, audio researchers, and Android libraries that power or inspired parts of this stack. Huge thanks to their maintainers and communities:

### UI, Blur & Motion

- [**Kyant0 / AndroidLiquidGlass**](https://github.com/Kyant0/AndroidLiquidGlass) (`Apache-2.0`) — Real-time liquid glass shaders, light refraction, and smooth shapes.
- [**chrisbanes / Haze**](https://github.com/chrisbanes/haze) (`Apache-2.0`) — Cross-version frosted glass fallback for Android 8–15 compatibility.
- [**Calvin-LL / Reorderable**](https://github.com/Calvin-LL/Reorderable) (`Apache-2.0`) — Tactile drag-and-drop queue sorting.
- [**coil-kt / Coil**](https://github.com/coil-kt/coil) (`Apache-2.0`) — Fast asynchronous artwork loading and AndroidX Palette tinting.
- [**mrdoob / three.js**](https://github.com/mrdoob/three.js) (`MIT`) — Interactive WebGL frequency wave scene on the RexMusic website.

### Audio Engine, DSP & Acquisition

- [**androidx / media (Media3)**](https://github.com/androidx/media) (`Apache-2.0`) — MediaSessionService, lock-screen, Bluetooth AVRCP, and Android Auto integration.
- [**MuwMx / YumaPlayer**](https://github.com/MuwMx/YumaPlayer) (`GPL-3.0` Reference) — Architectural inspiration for dual-deck Auto DJ transitions, BPM scoring, and equal-power crossfade design.
- [**james34602 / JamesDSPManager**](https://github.com/james34602/JamesDSPManager) (`GPL-2.0` Reference) — Conceptual inspiration for audiophile EQ stages, BS2B crossfeed, stereo width, and dynamic processing.
- [**junkfood02 / youtubedl-android**](https://github.com/junkfood02/youtubedl-android) (`GPL-3.0` / `LGPL`) — Native mobile audio extraction and FFmpeg transcoding support.
- [**spotDL / spotify-downloader**](https://github.com/spotDL/spotify-downloader) (`MIT`) — Inspiration for playlist resolution, metadata matching, and the optional companion Python service.

### Lyrics, Tags & Android Foundation

- [**LRCLIB**](https://lrclib.net) — Open community-driven synced lyrics database powering offline-cached Karaoke playback.
- [**jthink / jaudiotagger**](https://bitbucket.org/ijabz/jaudiotagger) (`LGPL-2.1`) — Rich audio tag parsing for FLAC/MP3/M4A/OGG/WAV artwork and metadata.
- [**Square OkHttp**](https://github.com/square/okhttp) & [**Retrofit**](https://github.com/square/retrofit) (`Apache-2.0`) — HTTP, Spotify OAuth PKCE, LRCLIB, and update networking.
- [**Android Jetpack (`Compose`, `Room`, `Hilt`, `WorkManager`)**](https://github.com/androidx/androidx) & [**Material Design Icons**](https://github.com/google/material-design-icons) (`Apache-2.0`) — Modern reactive UI, local persistence, DI, and open-source icons.

> RexMusic's dual-deck PCM crossfade engine and 12-stage DSP pipeline are original clean-room Kotlin/SDK implementations inspired by audio engineering research and the reference projects above. See [`app/docs/LICENSES_AND_ATTRIBUTION.md`](app/docs/LICENSES_AND_ATTRIBUTION.md) for the full dependency and license audit.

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

<sub>Independent open-source project () — not affiliated with, endorsed by, or sponsored by Spotify, Apple Music, YouTube, LRCLIB, or any reference repository authors.</sub>
