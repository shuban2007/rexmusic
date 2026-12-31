# RexMusic Open-Source Licenses & Attribution

RexMusic is an independent native Android audiophile music player (`com.rexmusic.app`). It is **not affiliated with, endorsed by, or sponsored by** Spotify, Apple Music, YouTube, LRCLIB, or the authors of any reference repositories.

---

## Dependency Licenses

| Component | Purpose | License |
|---|---|---|
| Jetpack Compose, Material 3, Navigation, Room, DataStore, WorkManager, Media3, Palette | Core Android UI, persistence, media session & audio | Apache License 2.0 |
| Dagger Hilt & KSP | Dependency injection & annotation processing | Apache License 2.0 |
| OkHttp, Retrofit, Coil 3, Kotlinx Serialization & Coroutines | Networking, image loading & async | Apache License 2.0 |
| [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) (`backdrop-android:2.0.1`) | Real-time AGSL liquid glass refraction & blur | Apache License 2.0 |
| [chrisbanes/haze](https://github.com/chrisbanes/haze) (`haze-android:2.2.0`) | Cross-version frosted glass blur fallback | Apache License 2.0 |
| [jthink/jaudiotagger](https://bitbucket.org/ijabz/jaudiotagger) (`3.0.1`) | Audio tag & embedded lyrics metadata extraction | LGPL-2.1 |
| [TeamNewPipe/NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) (`v0.27.1`) | In-app audio-only stream resolution for Online Mode | GPL-3.0-or-later |
| [sigma67/ytmusicapi](https://github.com/sigma67/ytmusicapi) | Architectural reference for YouTube Music InnerTube catalog & search parsing | MIT License (Ref.) |
| [spotDL/spotify-downloader](https://github.com/spotDL/spotify-downloader) | Optional external Python backend acquisition tool | MIT License |
| FastAPI, Uvicorn, Pydantic | Optional backend REST/SSE/WebSocket server | MIT License |

---

## Reference Repository License Audit

Per RexMusic engineering & compliance guidelines, reference repositories were audited prior to design:

1. **YumaPlayer** (`https://github.com/MuwMx/YumaPlayer`)
   - **License:** GNU General Public License v3.0 (`GPL-3.0`).
   - **Audit Finding:** Uses a dual-deck continuous crossfade and transition-intelligence architecture (`:core:audio-dsp`), licensed under GPL-3.0 copyleft terms.
2. **JamesDSPManager** (`https://github.com/james34602/JamesDSPManager`)
   - **License:** Built atop Antti S. Lankila's DSPManager engine under **GPL-2.0**.
   - **Audit Finding:** System-framework Effect HAL implementation requiring root/Magisk/system installation and licensed under GPL-2.0. Notice that GPL-2.0-only and GPL-3.0 source files cannot be combined directly in a single binary without license incompatibility.
3. **spotDL** (`https://github.com/spotDL/spotify-downloader`)
   - **License:** **MIT License**. Kept completely separate in the optional `downloader-backend/` Python service; no Python runtime is bundled inside the Android APK.

### RexMusic Clean-Room Engineering Decision

To preserve license cleanliness and full compatibility with Android 8+ non-rooted devices while delivering every requested audiophile feature:
- RexMusic's **Dual-Deck PCM Crossfade Engine** (`com.rexmusic.app.audio.engine`, `com.rexmusic.app.audio.crossfade`, `com.rexmusic.app.audio.silence`) and **12-Stage Float32 DSP Pipeline** (`com.rexmusic.app.audio.dsp`) are **clean-room original Kotlin implementations** using standard Android SDK APIs (`MediaExtractor`, `MediaCodec`, `AudioTrack`, `DynamicsProcessing`) and textbook DSP math (Bristow-Johnson biquad filters, Cooley-Tukey Radix-2 FFT, Schroeder reverb, Bauer BS2B crossfeed, equal-power crossfade curves).
- No GPL-2.0 or GPL-3.0 source files were copied into RexMusic.

---

## Home Screen Widgets — Architecture & Design Inspiration

RexMusic's 4 adaptive Home Screen Widgets (Search & Player, Compact Strip, Player & Quick Grid, and Hero / Turntable Player — styled in Material 3 or Vinyl with synced Light/Dark/Auto Appearance) are **clean-room native `RemoteViews` + offscreen `Canvas` implementations**. No `androidx.glance` dependency is bundled, and zero GPL source code was copied.

| Repository | Verified URL | License | Credit / Clean-Room Note |
|---|---|---|---|
| `androidx/androidx` (`glance-appwidget` ref.) | https://github.com/androidx/androidx | `Apache-2.0` | Reference for modern Jetpack AppWidget responsive sizing & Material You dynamic color architecture (no Glance dependency bundled). |
| `android/platform-samples` | https://github.com/android/platform-samples | `Apache-2.0` | Reference for Android AppWidget `SizeF` responsive layouts & launcher configuration patterns. |
| `RetroMusicPlayer/RetroMusicPlayer` | https://github.com/RetroMusicPlayer/RetroMusicPlayer | `GPL-3.0` (Ref.) | Design inspiration for multi-style music player widgets (classic, card, compact) & explicit `PendingIntent` action patterns. Clean-room implementation; zero GPL code copied. |
| `OxygenCobalt/Auxio` | https://github.com/OxygenCobalt/Auxio | `GPL-3.0` (Ref.) | Design inspiration for unified adaptive widget scaling & system Light/Dark integration. Clean-room implementation; zero GPL code copied. |
| `PixelPlayerHQ/PixelPlayer` *(formerly `theovilardo/PixelPlayer`)* | https://github.com/PixelPlayerHQ/PixelPlayer | `GPL-3.0` (Ref.) | Design inspiration for Material 3 player card / mini-pill widget & cold-start media service action lesson. Clean-room implementation; zero GPL code copied. |
| `FoedusProgramme/Gramophone` *(formerly `AkaneTan/Gramophone`)* | https://github.com/FoedusProgramme/Gramophone | `GPL-3.0` (Ref.) | Design inspiration for translucent & Material 3 expressive media widget layouts. Clean-room implementation; zero GPL code copied. |
| `mardous/BoomingMusic` | https://github.com/mardous/BoomingMusic | `GPL-3.0` (Ref.) | Clean-room pattern reference for modern Android `RemoteViews` music player widget architecture & transport controls. Zero GPL code copied. |
| `OuterTune/OuterTune` | https://github.com/OuterTune/OuterTune | `GPL-3.0` (Ref.) | Clean-room pattern reference for Material 3 media widget layout ergonomics & Media3 session playback integration. Zero GPL code copied. |
| `anandnet/Harmony-Music` | https://github.com/anandnet/Harmony-Music | `GPL-3.0` (Ref.) | Clean-room pattern reference for adaptive music widget styling & Android playback control integration. Zero GPL code copied. |
