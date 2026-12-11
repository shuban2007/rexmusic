---
name: RexMusic Website
description: Obsidian matte hardware-first showcase and APK release portal for RexMusic Android.
colors:
  obsidian-chassis: "#09090b"
  daylight-aluminum: "#f3f5f8"
  gunmetal-elevated: "#121318"
  daylight-surface: "#ffffff"
  studio-panel: "rgba(18, 20, 27, 0.78)"
  studio-panel-strong: "rgba(24, 27, 36, 0.92)"
  pure-chalk: "#f5f7fa"
  obsidian-ink: "#0b0e14"
  cool-pewter: "#b8c1d1"
  slate-ink: "#394356"
  muted-steel: "#94a0b8"
  signal-emerald: "#10b981"
  deep-emerald: "#047857"
  forest-emerald: "#065f46"
  mint-link: "#6ee7b7"
  acoustic-cobalt: "#60a5fa"
  anodized-hairline: "rgba(255, 255, 255, 0.11)"
  anodized-strong: "rgba(255, 255, 255, 0.22)"
typography:
  display:
    fontFamily: "Figtree, -apple-system, BlinkMacSystemFont, Segoe UI, Roboto, sans-serif"
    fontSize: "clamp(2.55rem, 4.4vw, 3.85rem)"
    fontWeight: 800
    lineHeight: 1.05
    letterSpacing: "-0.036em"
  headline:
    fontFamily: "Figtree, -apple-system, BlinkMacSystemFont, Segoe UI, Roboto, sans-serif"
    fontSize: "clamp(1.85rem, 3.1vw, 2.5rem)"
    fontWeight: 700
    lineHeight: 1.14
    letterSpacing: "-0.028em"
  title:
    fontFamily: "Figtree, -apple-system, BlinkMacSystemFont, Segoe UI, Roboto, sans-serif"
    fontSize: "1.34rem"
    fontWeight: 700
    lineHeight: 1.24
    letterSpacing: "-0.018em"
  body:
    fontFamily: "Figtree, -apple-system, BlinkMacSystemFont, Segoe UI, Roboto, sans-serif"
    fontSize: "1rem"
    fontWeight: 400
    lineHeight: 1.6
    letterSpacing: "0em"
  mono-data:
    fontFamily: "JetBrains Mono, ui-monospace, Menlo, monospace"
    fontSize: "0.86em"
    fontWeight: 400
    lineHeight: 1.45
    letterSpacing: "0em"
rounded:
  chip: "6px"
  md: "12px"
  lg: "18px"
  xl: "24px"
  bezel: "34px"
  pill: "999px"
spacing:
  xs: "8px"
  sm: "12px"
  md: "16px"
  lg: "24px"
  xl: "36px"
  section: "clamp(56px, 7vw, 96px)"
components:
  button-emerald:
    backgroundColor: "{colors.deep-emerald}"
    textColor: "#ffffff"
    rounded: "{rounded.pill}"
    padding: "13px 24px"
    height: "48px"
  button-primary:
    backgroundColor: "#ffffff"
    textColor: "{colors.obsidian-chassis}"
    rounded: "{rounded.pill}"
    padding: "10px 20px"
    height: "44px"
  button-secondary:
    backgroundColor: "rgba(255, 255, 255, 0.08)"
    textColor: "{colors.pure-chalk}"
    rounded: "{rounded.pill}"
    padding: "10px 20px"
    height: "44px"
  chapter-pill:
    backgroundColor: "rgba(18, 20, 27, 0.72)"
    textColor: "{colors.cool-pewter}"
    rounded: "{rounded.pill}"
    padding: "8px 16px"
  chapter-pill-active:
    backgroundColor: "#ffffff"
    textColor: "{colors.obsidian-chassis}"
    rounded: "{rounded.pill}"
    padding: "8px 16px"
  surface-panel:
    backgroundColor: "{colors.studio-panel}"
    textColor: "{colors.pure-chalk}"
    rounded: "{rounded.xl}"
    padding: "24px"
  legal-card:
    backgroundColor: "{colors.studio-panel}"
    textColor: "{colors.cool-pewter}"
    rounded: "{rounded.xl}"
    padding: "36px"
---

# Design System: RexMusic Website

## Overview

**Creative North Star: "The Obsidian Reference Rack"**

RexMusic's web presence pairs Apple Music hardware discipline with dark studio monitoring restraint. Set over a deep matte obsidian chassis anchored by subtle real-time Three.js acoustic wave contours, every page keeps primary typography razor sharp while allowing tactile wired In-Ear Monitors, balanced USB-C DAC photography, and authentic Android app captures to carry the visual weight.

Rather than repeating boxed marketing feature tiles or glowing gradients behind every paragraph, layout structure alternates between frosted studio instrument panels for live device inspection and open hairline-divided editorial specifications. Motion exists strictly where interaction demands feedback — hovering actions, stepping through mobile screenshots, and cross-fading WebGL frequency curves tied to scroll chapters.

**Key Characteristics:**
- Dual-theme system alternating cleanly between Obsidian Chassis (`#09090b`) and Daylight Aluminum (`#f3f5f8`) with continuous harmonic WebGL acoustic ribbons and orbiting sound-field nodes
- Self-hosted Swiss sans-serif hierarchy paired cleanly with tabular monospace readouts (`JetBrains Mono`) for checksums, release tags, and build numbers
- Viewport-height-fitted hero rig and sticky screen walkthrough scaling dynamically to keep full device captures unclipped at `720p` through `1440p`
- Compact Share SVG icon triggers copying official APK download links cleanly without redundant link-label clutter
- Full-width in-flow consent notice below the navigation header ensuring zero collision with hero artwork, copy, or policy controls

## Colors

The palette rests on near-black anodized metal surfaces with high-contrast chalk white foregrounds, using deep saturated emerald strictly for download commitment and hardware signal readouts.

### Primary
- **Signal Emerald** (`#10b981`): Active status dots, active hardware profile ring illumination, emerald accent borders (`#047857` / `#065f46` high-contrast vertical CTA fill), and active focus outlines.
- **Deep Emerald** (`#047857`): Accessible darkened fill (`5.48:1+` contrast against white text) backing `.btn-emerald` download actions and active variant toggles.
- **Mint Link** (`#6ee7b7`): High-legibility body link tint and inline zoom affordances against dark frosted containers.

### Secondary
- **Acoustic Cobalt** (`#60a5fa`): Secondary Three.js harmonic wave ribbon tint echoing cool brushed titanium DAC housings alongside emerald waveforms.

### Neutral
- **Obsidian Chassis** (`#09090b`): Primary page canvas and modal field base.
- **Studio Panel** (`rgba(18, 20, 27, 0.78)`): Translucent backdrop-blurred surface hosting sticky device showcases, active chapter blocks, release portals, and legal articles.
- **Pure Chalk** (`#f5f7fa`): Display headlines, section headings, active navigation pills, and primary specs.
- **Cool Pewter** (`#b8c1d1`): Long-form reading copy, feature descriptions, and secondary controls.
- **Muted Steel** (`#94a0b8`): Metadata captions, frame counters, and footer labels.
- **Anodized Hairline** (`rgba(255, 255, 255, 0.11)`): Crisp `1px` dividers separating editorial columns, installation steps, specs, and hairline card boundaries.

### Named Rules
**The Deep Emerald Contrast Rule.** White text on interactive emerald buttons must always sit on `#047857` to `#065f46` gradient stops rather than brighter neon emerald so WCAG AA normal-text contrast stays above `5.4:1`.

**The Borderless Hardware Stage Rule.** Focal hardware photography (`iem-dac-hero.jpg`) must feather seamlessly into Obsidian Chassis using a radial CSS mask without an enclosing stroked card border or cramped edge caption box.

## Typography

**Display Font:** Figtree (with `-apple-system, BlinkMacSystemFont, Segoe UI, Roboto, sans-serif`)
**Body Font:** Figtree (with `-apple-system, BlinkMacSystemFont, Segoe UI, Roboto, sans-serif`)
**Label/Mono Font:** JetBrains Mono (tabular numerals enabled cleanly via `font-variant-numeric: tabular-nums`)

**Character:** Tight optical negative tracking on large Figtree bold display headings paired with open `66ch` body measure and unhurried line height (`1.6`) across install instructions and legal disclosures.

### Hierarchy
- **Display** (`800`, `clamp(2.55rem, 4.4vw, 3.85rem)`, `1.05`): Primary hero headlines only; balanced wrapping with zero eyebrow kicker above it.
- **Headline** (`700`, `clamp(1.85rem, 3.1vw, 2.5rem)`, `1.14`): Section entry titles such as the screen-by-screen walkthrough header and installation guide title.
- **Title** (`700`, `1.34rem`, `1.24`): Individual walkthrough chapters, specification subheadings, and modal titles.
- **Body** (`400`, `1rem`, `1.6`): Prose paragraphs capped at `66ch` measure (`65–75ch` ceiling) for crisp scanability across desktop and legal routes.
- **Mono Data** (`400`, `0.86em`, `1.45`): Package IDs, file sizes, APK filenames, and 64-character SHA-256 checksum chips rendered in boxed subtle monospaced badges.

### Named Rules
**The Zero-Eyebrow Display Rule.** Never place uppercase or pill kickers above `<h1>` hero headlines; release metadata (`v1.0.20 • Android 8.0–15`) flows directly after actions and subtitles so the headline claims full visual authority.

**The Action-Verb Nav Rule.** Header utility CTAs always carry an explicit verb (`Get v1.0.20` or `Download APK`) and must never be overwritten dynamically with passive version metadata spans.

## Layout

Centered container (`min(1200px, calc(100% - 2rem))`) using disciplined editorial symmetry and asymmetric functional splits:

- **Top Navigation Strip:** Sticky frosted bar (`66px` min-height) carrying brand mark left, single-line anchor links center (`Overview`, `App Walkthrough`, `IEM & DAC Audio`, `Download`, `GitHub`), and `Share` + `Get v1.0.20` action pills right. Collapses cleanly below `720px` into a single mobile menu drawer toggle.
- **In-Flow Consent Banner:** Positioned cleanly in document flow immediately beneath the sticky header so initial visits remain unobstructed without overlapping hero hardware imagery, download spec rows, or legal card controls.
- **Two-Column Asymmetric Hero:** `1.04fr` copy & CTA column beside `0.96fr` hardware + inset phone stage (`44px` grid gap), collapsing cleanly below `980px` while keeping headline, primary download CTA, release specs, and the IEM/USB-C DAC rig visible within `390x844` mobile first viewport.
- **Sticky Synchronized Screen Walkthrough:** Desktop allocates `0.92fr` to a `position: sticky; top: 90px` interactive device stage alongside `1.08fr` scrollable chapter blocks driven smoothly by viewport-center scroll tracking; mobile collapses sticky stage cleanly and reveals inline per-card variant pills (`Dark Anodized` / `Cream Light`, `Portrait` / `Landscape`, `Link Downloader` / `Spotify Sync`, `Dark Turntable` / `Light Turntable`).
- **Hairline Specification & Install Splits:** Audience comparison (`#audiophile`), release specs, 4-step Android Installation Guide, and quality breakdowns render as open `1px` hairline columns rather than boxed card grids.

## Elevation & Depth

Tonal layering combined with `backdrop-filter: blur(20px–22px) saturate(135–140%)` handles surface separation over the active Three.js WebGL backdrop, reserving heavy diffuse drop shadows strictly for floating hardware insets, frosted media showcases, modals, and fullscreen lightbox overlays.

### Shadow Vocabulary
- **Surface Elevated** (`box-shadow: 0 22px 54px rgba(0, 0, 0, 0.58), inset 0 1px 0 rgba(255, 255, 255, 0.11)`): Top-edge specular catchlight paired with deep ambient shadow for primary containers (`.surface-panel`) and lightbox chrome.
- **Button Lift** (`box-shadow: 0 10px 26px rgba(0, 0, 0, 0.44), inset 0 1px 0 rgba(255, 255, 255, 0.22)`): Subtle upper rim reflection lifting solid white and emerald CTA pills.
- **Floating Phone Frame** (`box-shadow: 0 24px 56px rgba(0, 0, 0, 0.78)`): Grounds angled/inset Android screenshots and interactive sticky phone bezels cleanly above obsidian slabs.

## Shapes

Controlled precision hardware radii paired cleanly across scale tiers:
- **Interactive Pills (`999px`):** Navigation active tabs, action buttons, chapter selector chips, and variant switches maintain a uniform full-capsule silhouette matching in-app Liquid Glass controls.
- **Primary Slabs (`24px`):** Release portal cards, walkthrough chapter blocks, legal reading articles, and modal dialogs share rounded `24px` outer geometry (`padding: 22px` below `720px`).
- **Device Bezels (`34px` portrait / `24px` landscape):** Custom outer anodized phone shell frames Android captures at true `9/20` portrait or `20/9` landscape aspect ratios with smooth width/radius morphing when toggling landscape variants.

## Components

### Buttons
- **Shape:** Full pill silhouette (`999px`) with smooth `1px` vertical lift on hover (`transform: translateY(-1px)` over `0.16s`).
- **Emerald Primary Download CTA:** Deep emerald gradient (`#047857` to `#065f46`), crisp `#ffffff` bold text (`600`), subtle translucent rim (`rgba(255,255,255,0.2)`), `48px` height (`padding: 13px 24px`).
- **High-Contrast Solid Light Pill:** Pure `#ffffff` background, obsidian `#09090b` text, used in top nav CTA (`Get v1.0.20`), shifting to cool `#e4e8f0` on hover.
- **Secondary Frosted & Ghost Pills:** Translucent white wash (`rgba(255,255,255,0.08)`) with crisp subtle border for Download Guide and Share actions.

### Chips
- **Chapter Selector Pills:** Wrap freely across two crisp left-aligned rows on desktop so all 10 screens remain exposed cleanly without horizontal clipping; scroll cleanly with right-edge gradient feather fade on tablets and mobile. Selected pill flips cleanly to solid `#ffffff` ink-on-light contrast.
- **Variant Switches:** Compact `0.82rem` pill tabs switching portrait/landscape/theme captures inline inside both desktop stage headers and mobile cards (`#047857` filled state when active).

### Cards / Containers
- **Primary Instrument Panels:** Frosted dark glass (`rgba(18, 20, 27, 0.78)`), `1px` anodized border (`rgba(255,255,255,0.11)`), `24px` radius (`34px–36px` padding on portal/legal surfaces).
- **Editorial Hairline Splits:** Open background, `1px` hairline top/bottom and left column rules (`rgba(255,255,255,0.12)`) replacing multi-box containers on download specs, install steps, and `#audiophile` columns.

### Navigation & Dialogs
- **Header & Mobile Drawer:** Single-row desktop nav bar switching at `<=720px` to a toggleable dark drawer menu (`#0d0e13`).
- **Lightbox Gallery & Consent Preferences Modal:** Authored `2px`-stroke inline SVG close and prev/next icon buttons (no raw glyph characters), dark obsidian backdrop (`rgba(5,6,9,0.86)` with `12px` blur), and emerald-accented native checkboxes (`accent-color: #10b981`).

## Do's and Don'ts

### Do:
- **Do** self-host WOFF2 font files (`Figtree` and `JetBrains Mono`) locally under `assets/fonts/` and bundle Three.js locally (`js/three.module.min.js`) so deploys stay deterministic with zero external CDN reliance.
- **Do** hydrate live version tags, APK URLs, SHA-256 checksums, and release notes cleanly from `version.json` while keeping static HTML fallbacks accurate for first paint.
- **Do** place notice banners and interactive bars cleanly in document flow or non-colliding regions so initial viewport hero photography, specs, and legal controls remain completely unobstructed.
- **Do** use crisp authored inline SVGs (`stroke-width="2"`) for lightbox arrows, close buttons, and download icons across all HTML pages.
- **Do** pre-cache walkthrough images and respect `prefers-reduced-motion` across both Three.js animations and scroll transitions.

### Don't:
- **Don't** nest stroked tiles, steps, or callout boxes inside outer frosted `.surface-panel` wrappers; use open hairline dividers and left accent rules.
- **Don't** place developer or internal implementation wording (database internals, SDK API levels, OAuth/endpoint names, test scripts) in public listener copy.
- **Don't** place eyebrow labels above `<h1>` headlines or let gradient text/decorative glow halos compete with photography and typography.
- **Don't** trigger vertical window scrolls (`element.scrollIntoView`) during initial page load or passive scroll-spy synchronization.
- **Don't** clip horizontal desktop pill strips when wrapping cleanly exposes all destinations at once.
