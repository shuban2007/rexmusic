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

To preserve license cleanliness and full compatibility with Android 8.0–15 non-rooted devices while delivering every requested audiophile feature:
- RexMusic's **Dual-Deck PCM Crossfade & Auto DJ Engine** (`com.rexmusic.app.audio.engine`, `com.rexmusic.app.audio.autodj`, `com.rexmusic.app.audio.crossfade`) and **12-Stage Float32 DSP Pipeline** (`com.rexmusic.app.audio.dsp`) are **clean-room original Kotlin implementations** using standard Android SDK APIs (`MediaExtractor`, `MediaCodec`, `AudioTrack`, `DynamicsProcessing`) and textbook DSP math (Bristow-Johnson biquad filters, Cooley-Tukey Radix-2 FFT, Schroeder reverb, Bauer BS2B crossfeed, equal-power crossfade curves).
- No GPL-2.0 or GPL-3.0 source files were copied into RexMusic.
