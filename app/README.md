# RexMusic

**Premium Native Android Audiophile Music Player with Liquid Glass UI, Karaoke Lyrics, Spotify Metadata Import, Intelligent Auto DJ, Dual-Deck Crossfade & 32-bit Float Audio DSP**

Package ID: `com.rexmusic.app` • Target SDK: Android 15 (API 35) • Min SDK: Android 8.0 (API 26)

---

## Key Features

- **User-Selectable Music Folders (SAF):** Select existing folders via `ACTION_OPEN_DOCUMENT_TREE` with persisted URI permissions, recursive subfolder traversal, incremental Room indexing, duplicate content-hash detection, and revoked-permission reauthorization recovery. Supports MP3, FLAC, WAV, M4A, AAC, OGG, OPUS, and WMA (where device decoder supports it).
- **Shared Application-Level Dual-Deck Audio Engine:** Two asynchronous `MediaExtractor` + `MediaCodec` decoder decks feeding a single 48kHz stereo Float32 `AudioTrack` mixer wrapped in Media3 `SimpleBasePlayer` + `MediaLibraryService` (lockscreen controls, notifications, Bluetooth AVRCP, headphone buttons, and Android Auto browsing).
- **Intelligent Auto DJ & Crossfade:** Spectral-flux BPM detection, RMS energy profiling, Camelot harmonic key detection, intro/outro cue scheduling, equal-power crossfade envelopes, DJ bass-swap (<180 Hz), manual transition trigger, and automatic hard-cut fallback.
- **12-Stage App-Local Float32 DSP Pipeline (Zero Root Required):**
  1. Preamp (`-15 dB` to `+15 dB`) with 40ms click-free parameter ramping
  2. 10-Band ISO Graphic Equalizer
  3. 5-Band Parametric Equalizer (Peak, Low Shelf, High Shelf, Low Pass, High Pass)
  4. Bass Boost + subtle harmonic warmth
  5. Treble Brilliance Shelf
  6. LUFS Loudness Normalization
  7. Dynamic Range Compressor
  8. Bass-Safe Stereo Widener
  9. BS2B Headphone Crossfeed
  10. Schroeder Stereo Reverb
  11. Partitioned FFT Convolver (Built-in IRs + `.wav`/`.irs` file import)
  12. Brickwall Safety Limiter + 11 presets + JSON import/export
- **Automatic Per-Device Sound Profiles:** `AudioDeviceCallback` + `AudioRouting` detection across USB DACs, USB headsets, wired headphones/headsets, Bluetooth LE Audio, Bluetooth A2DP, and built-in speaker. Privacy-preserving SHA-256 `toPersistentId()` keys (never relies on `AudioDeviceInfo.id` or logs raw MAC addresses) with smooth 40ms gain ramping on device connect.
- **Word-by-Word Karaoke Lyrics:** Integrates [LRCLIB](https://lrclib.net), sidecar `.lrc` files, embedded tags, and Room offline cache. Distinguishes genuine Enhanced LRC word timestamps from length-weighted proportional estimates, rendered with `FlowRow`, 60fps horizontal sweep gradient, white glow, spring vertical float, tap-to-seek, landscape split-screen, and reduced-motion support.
- **Spotify OAuth 2.0 PKCE Import:** Imports Liked Songs and accessible playlists (public, private, collaborative), evaluates fuzzy local matches with confidence scores, preserves playlist ordering, and queues approved missing tracks to the optional backend.
- **Optional spotDL Backend (`downloader-backend/`):** Self-hosted FastAPI + spotDL + FFmpeg service with Bearer token auth, SQLite job queue, SSE/WebSocket live updates, and strict path-traversal guards.
- **Adaptive Liquid Glass UI:** 3 quality modes powered by Kyant0 Backdrop `2.0.1` (AGSL lens refraction on Android 13+), Haze `2.2.0` frosted blur fallback, and high-efficiency Performance translucent mode on older Android 8.0–12 devices.

---

## Project Structure

```text
RexMusic/
├── assets/app_icon.png
├── app/
│   ├── schemas/                     # Room exported schemas
│   └── src/main/java/com/rexmusic/app/
│       ├── core/                    # Hilt DI & DataStore preferences
│       ├── data/                    # Room DB, DAOs, SAF & MediaStore scanners, lyrics, spotify, downloader
│       ├── domain/                  # Pure Kotlin domain models
│       ├── audio/                   # Float32 DSP, DualDeckPcmEngine, Auto DJ, Device profiles, Media3 player
│       ├── service/                 # MusicPlaybackService, AudioRouteService, Workers
│       └── ui/                      # Liquid Glass theme, components, ViewModels, 13 Compose screens
├── downloader-backend/              # Optional FastAPI + spotDL Python service
├── docs/                            # Backend deployment & license attribution docs
└── gradle/libs.versions.toml        # Centralized Gradle version catalog
```

---

## Building the Android App

Ensure JDK 21 and Android SDK (Platform 35) are configured (`local.properties` sets `sdk.dir`), then run:

```bash
./gradlew clean
./gradlew test
./gradlew assembleDebug
./gradlew assembleRelease
```

### Release Signing

To produce a signed release APK, create a gitignored `keystore.properties` in the project root:

```properties
storeFile=path/to/release.keystore
storePassword=...
keyAlias=...
keyPassword=...
SPOTIFY_CLIENT_ID=your_spotify_developer_client_id
```

If `keystore.properties` is omitted, `./gradlew assembleRelease` builds an unsigned release APK (`app/build/outputs/apk/release/app-release-unsigned.apk`), while `./gradlew assembleDebug` produces `app/build/outputs/apk/debug/app-debug.apk`.

---

## Further Documentation

- [Backend Deployment Guide](docs/BACKEND_DEPLOYMENT.md)
- [Open-Source Licenses & Attribution](docs/LICENSES_AND_ATTRIBUTION.md)
