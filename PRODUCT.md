# Product

<!-- impeccable:product-schema 1 -->

## Platform

web

## Stack

Static HTML, CSS, ES Modules JavaScript, and Three.js (`website/`) hosted on Antideploy (`https://rexmusic.antideploy.app`) with APK binary release assets served via GitHub Releases (`https://github.com/shuban2007/rexmusic`).

## Users

Audiophiles and mobile listeners using dedicated wired In-Ear Monitors (IEMs), USB-C DAC dongles, studio headphones, and high-resolution Bluetooth codecs on Android 8.0–15 who want lossless/high-bitrate offline access and precision sound shaping instead of compressed, subscription-locked streaming.

## Product Purpose

Deliver the official web showcase, interactive hardware-grounded flagship experience, installation guide, legal disclosures, and verified direct APK download portal for RexMusic — synchronized seamlessly with RexMusic's in-app website update checker.

## Positioning

A native Android audiophile playback & acquisition suite uniting live optical Liquid Glass and Dieter Rams-inspired Vinyl Turntable UIs, a shared 48 kHz dual-deck PCM & Auto DJ engine, automatic per-device sound profiles for every IEM/DAC plugged in, word-by-word synced karaoke lyrics, and direct high-quality track/playlist downloads without running an external server.

## Operating Context

- Desktop, tablet, and mobile browsers visiting `https://rexmusic.antideploy.app` and `https://rexmusic.antideploy.app/download.html`.
- Mobile Android users arriving directly from in-app update prompts (`Settings -> App Updates` or launch notice) to download, verify, share, and install the latest `.apk`.

## Capabilities and Constraints

- Direct APK distribution via `version.json` and `download.html` pointing to signed GitHub Releases binary URLs (~134 MB; exceeds Antideploy's 28 MB static bundle limit, so `.apk` lives on GitHub Releases while web assets live on Antideploy).
- Interactive scrollable feature showcase explaining every major RexMusic screen from real device captures (portrait & landscape).
- Native Share API + copy link workflow for sharing the APK download page.
- Explicit Terms & Conditions, User/Privacy Policy, Cookie Policy, and interactive Cookie/User Consent management stored client-side.
- Copy policy explicitly confirmed by user: clean, direct product-focused copy without unnecessary code/implementation explanations.

## Brand Commitments

- Brand: **RexMusic** (`com.rexmusic.app`) with official brand mark (`website/assets/logo.jpeg`).
- Visual bar confirmed by user: Apple Music & Spotify clean editorial dark discipline paired with a purposeful Three.js immersive WebGL acoustic experience (zero clutter or unnecessary scattershot motion).
- Hardware identity in hero: Wired In-Ear Monitors (IEMs) + USB-C DAC audiophile gear (`website/assets/iem-dac-hero.jpg`).

## Evidence on Hand

- 14 verified app screenshots in `website/assets/screenshots/`: `HomePage.jpeg`, `LiquidGlassPlayer.jpeg`, `TurnTablePlayer.jpeg`, `Turntable(Light).jpeg`, `PotraitLyrics.jpeg`, `LandscapeLyrics.jpeg`, `LibraryWithSpotifySync.jpeg`, `DownloadByLink.jpeg`, `SpotifyConnect.jpeg`, `DJ-Mix.jpeg`, `AudioLab.jpeg`, `EquilizerProfiles.jpeg`, `LandscapeTurntable(Dark).jpeg`, `LandscapeTurntable(Light).jpeg`.
- Official logo: `website/assets/logo.jpeg`.
- Live release manifest: `website/version.json`.
- Source repository: `https://github.com/shuban2007/rexmusic`.
- Live host: `https://rexmusic.antideploy.app`.
