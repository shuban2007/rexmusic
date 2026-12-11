# RexMusic Static Website & Download Portal (`website/`)

Hosted on **Antideploy** at **https://rexmusic.antideploy.app** with a dedicated APK release page at **https://rexmusic.antideploy.app/download.html** and a live update manifest at **https://rexmusic.antideploy.app/version.json**.

## Folder Contents

- `index.html` — Landing page, app features overview, screenshot gallery, and install instructions
- `download.html` — Dedicated Release & Download Portal synced automatically with `version.json`
- `version.json` — Live manifest read by both the website **and** the RexMusic Android app's launch / Settings update checker
- `styles.css` — Liquid Glass dark obsidian responsive stylesheet
- `script.js` — Loads `./version.json`, updates version badges, changelog notes, and Download triggers
- `assets/logo.jpeg` & `assets/screenshots/` — Official RexMusic logo and curated captures

## Publishing a New App Release & Triggering In-App Updates

> **Note on file size:** Compiled Android APKs (~110–140 MB) exceed Antideploy's ~28 MB bundle upload limit, so host the `.apk` binary on **GitHub Releases**, **Cloudflare R2**, or **S3**, and point `version.json` to that direct URL.

1. Upload your signed/debug APK (e.g., `RexMusic-1.0.21.apk`) to your release host and copy the direct HTTPS download link.
2. Update `website/version.json`:
   ```json
   {
     "versionCode": 22,
     "versionName": "1.0.21",
     "publishedAt": "2026-12-12",
     "downloadPageUrl": "https://rexmusic.antideploy.app/download.html",
     "apkUrl": "https://github.com/<user>/<repo>/releases/download/v1.0.21/RexMusic-1.0.21.apk",
     "fileName": "RexMusic-1.0.21.apk",
     "fileSizeLabel": "~134 MB",
     "minAndroid": "Android 8.0 (API 26)",
     "targetSdk": 35,
     "sha256": "<optional-sha256>",
     "releaseNotes": [
       "Your release changelog item here"
     ]
   }
   ```
3. Redeploy the `website/` folder to Antideploy (`https://rexmusic.antideploy.app`).
   - Both `index.html` and `download.html` update automatically.
   - Installed RexMusic Android apps check `/version.json` on relaunch (when online) and inside **Settings → App Updates**, prompting users with **Update** / **Later**.
