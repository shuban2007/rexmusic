# RexMusic

**RexMusic** is a native Android audiophile music player featuring adaptive **Liquid Glass** and **Vinyl Turntable** UI themes, a shared 48 kHz dual-deck Float32 PCM playback engine, 12-stage DSP & Auto-Device EQ profiles, word-by-word Karaoke lyrics, Spotify library metadata import, and an on-device downloader, paired with a static release portal website.

## Repository Structure

```text
rexmusic/
├── app/                     # Complete Android Studio / Gradle project + optional spotDL service
│   ├── app/                 # Android application module (com.rexmusic.app)
│   ├── downloader-backend/  # Optional self-hosted FastAPI + spotDL backend
│   ├── docs/                # Backend deployment & open-source license docs
│   ├── gradle/              # Centralized Version Catalog & Gradle Wrapper
│   ├── build.gradle.kts
│   └── settings.gradle.kts
└── website/                 # Static showcase & Download Portal (https://rexmusic.antideploy.app)
    ├── index.html           # Overview landing page
    ├── download.html        # Dedicated Android APK release portal
    ├── version.json         # Live update manifest read by website & RexMusic app updater
    └── ...
```

## Quick Start

### Android App (`app/`)
1. Open the [`app/`](app/) folder in **Android Studio** (or set `app/local.properties` with your `sdk.dir` path; `local.properties` is gitignored).
2. Optional release signing / Spotify OAuth Client ID can be supplied locally via a gitignored `app/keystore.properties`:
   ```properties
   storeFile=path/to/release.keystore
   storePassword=...
   keyAlias=...
   keyPassword=...
   SPOTIFY_CLIENT_ID=your_spotify_developer_client_id
   ```
3. Run unit tests & build from `app/`:
   ```bash
   cd app
   ./gradlew testDebugUnitTest assembleDebug
   ```

See [`app/README.md`](app/README.md) and [`app/docs/LICENSES_AND_ATTRIBUTION.md`](app/docs/LICENSES_AND_ATTRIBUTION.md) for architecture, DSP pipeline, and license compliance details.

### Website (`website/`)
Static release portal served on **https://rexmusic.antideploy.app** ([`download.html`](website/download.html), [`version.json`](website/version.json)). See [`website/README.md`](website/README.md) for deployment instructions.

## Security & Credential Policy
- No API keys, OAuth secrets, keystores, `.env` files, or local machine paths are tracked in this repository.
- Spotify user connection uses official **OAuth 2.0 Authorization Code with PKCE** without embedding client secrets inside client code.
- Local audio device keys (`AudioDeviceInfo.toPersistentId()`) are hashed on-device with SHA-256 and never transmitted.
