import { initAcousticStage } from '/js/acoustic-scene.js?v=1.0.22';

const DEFAULT_RELEASE = {
  versionCode: 63,
  versionName: '1.0.46',
  publishedAt: '2026-12-30',
  downloadPageUrl: 'https://rexmusic.antideploy.app/download',
  apkUrl: 'https://github.com/shuban2007/rexmusic/releases/download/v1.0.46/RexMusic-1.0.46.apk',
  githubReleaseUrl: 'https://github.com/shuban2007/rexmusic/releases/tag/v1.0.46',
  fileName: 'RexMusic-1.0.46.apk',
  fileSizeLabel: '93.6 MB',
  minAndroid: 'Android 8.0 – 15',
  sha256: '2a867935da19a983d29272c446472464f5af1ce58f83c70342c43cf2ff9d8d62',
  releaseNotes: [
    "Added SpotifySyncValidationEngine — live multi-stage backend validation & auto-rectification checking Client ID, encrypted tokens, /v1/me profile & accountId backfill, scopes, /v1/me/tracks, and /v1/me/playlists with exact HTTP/error diagnostics and one-tap Run Connection Check",
    "Added schema-tolerant SpotifyJsonParser using raw JsonObject responses across /v1/me, /v1/me/tracks, /v1/me/playlists, and playlist tracks (plus coerceInputValues & explicitNulls=false) to survive null array items, null images, and Feb 2026+ schema changes without crashing sync",
    "Fixed misleading 'Couldn’t finish signing in to Spotify' errors on HTTP 400/403/404/429/5xx sync failures, fixed stale 'Disconnected Spotify account' banner staying visible while Connected, and persisted PKCE verifier/state in SecureTokenStore across Android process kills",
    "Added User Management & Premium owner error clarity for HTTP 403, fixed false 'Spotify Free detected' when tier is unknown, cleared consumed OAuth redirect URI in MainActivity, and stopped Your Top Mixes from duplicating Daily Curated Playlists"
  ],
};

const SCREEN_CHAPTERS = [
  {
    id: 'home-feed',
    title: 'Home Feed',
    moodPrimary: '#10b981',
    moodSecondary: '#3b82f6',
    energy: 0.36,
    variants: [
      {
        label: 'Home View',
        src: '/assets/screenshots/HomePage.jpeg',
        caption: 'Top Auto DJ & Device pills, Recently Added, Top Mixes, Daily Curated playlists, Wrapped Highlights, and mini player with Like toggle.',
        landscape: false,
      },
    ],
  },
  {
    id: 'liquid-player',
    title: 'Liquid Glass & Material 3',
    moodPrimary: '#d97706',
    moodSecondary: '#10b981',
    energy: 0.56,
    variants: [
      {
        label: 'Liquid Glass',
        src: '/assets/screenshots/LiquidGlassPlayer.jpeg',
        caption: 'Quality lens-refraction or Performance glass modes, AMOLED dark mode, 32-band circular visualizers, live output badge, and volume slider.',
        landscape: false,
      },
    ],
  },
  {
    id: 'turntable-player',
    title: 'Vinyl Turntable Studio',
    moodPrimary: '#10b981',
    moodSecondary: '#94a3b8',
    energy: 0.42,
    variants: [
      {
        label: 'Dark Anodized',
        src: '/assets/screenshots/TurnTablePlayer.jpeg',
        caption: 'Dark studio platter with clickable tonearm play/pause, interactive vinyl drag-to-seek, hardware keycaps, and Auto Mix toggle.',
        landscape: false,
      },
      {
        label: 'Cream Light',
        src: '/assets/screenshots/Turntable(Light).jpeg',
        caption: 'Warm Cream Light turntable studio matching daytime lighting with full AMOLED support in dark mode.',
        landscape: false,
      },
    ],
  },
  {
    id: 'karaoke-lyrics',
    title: 'Word-by-Word Lyrics',
    moodPrimary: '#3b82f6',
    moodSecondary: '#10b981',
    energy: 0.52,
    variants: [
      {
        label: 'Portrait',
        src: '/assets/screenshots/PotraitLyrics.jpeg',
        caption: 'Clean full-screen portrait lyrics (turntable disc moves aside in portrait), LRCLIB or session lyrics, focus blur, and tap-to-seek.',
        landscape: false,
      },
      {
        label: 'Landscape',
        src: '/assets/screenshots/LandscapeLyrics.jpeg',
        caption: 'Split-pane landscape lyrics keeping the spinning turntable alongside synced lines.',
        landscape: true,
      },
    ],
  },
  {
    id: 'library-sync',
    title: 'Library, Online Mode & Search',
    moodPrimary: '#6366f1',
    moodSecondary: '#10b981',
    energy: 0.34,
    variants: [
      {
        label: 'Library Grid',
        src: '/assets/screenshots/LibraryWithSpotifySync.jpeg',
        caption: 'Isolated Offline, Spotify, and YouTube Music sessions with two-way Likes sync, Follow/Subscribe artists, vibe tags, and pinned collections.',
        landscape: false,
      },
    ],
  },
  {
    id: 'downloads-hub',
    title: 'Downloads & Spotify Setup',
    moodPrimary: '#10b981',
    moodSecondary: '#059669',
    energy: 0.48,
    variants: [
      {
        label: 'Link Downloader',
        src: '/assets/screenshots/DownloadByLink.jpeg',
        caption: 'Paste Spotify, YouTube Music, or YouTube links — choose Lossless FLAC, 320 kbps MP3, or compact Low Quality MP3.',
        landscape: false,
      },
      {
        label: 'Spotify Sync',
        src: '/assets/screenshots/SpotifyConnect.jpeg',
        caption: 'Clean 3-step Client ID setup card with one-tap Paste, Redirect URI copy, live validation, and incremental playlist syncing.',
        landscape: false,
      },
    ],
  },
  {
    id: 'auto-dj',
    title: 'AI Party DJ & Automix',
    moodPrimary: '#10b981',
    moodSecondary: '#3b82f6',
    energy: 0.72,
    variants: [
      {
        label: 'Deck A & B Mixer',
        src: '/assets/screenshots/DJ-Mix.jpeg',
        caption: 'Live Deck A / Deck B telemetry across online & offline tracks, seamless in-place crossfades, vibe matching, and optional 28.3 MB ONNX Stem Pack.',
        landscape: false,
      },
    ],
  },
  {
    id: 'audio-lab',
    title: 'Audio Lab & Studio EQ',
    moodPrimary: '#eab308',
    moodSecondary: '#10b981',
    energy: 0.62,
    variants: [
      {
        label: 'Studio Equalizer',
        src: '/assets/screenshots/AudioLab.jpeg',
        caption: 'Master Automix and Auto-Skip Silence toggles, 10-band graphic EQ, 5-band parametric EQ, normalization presets, and DSP stages.',
        landscape: false,
      },
    ],
  },
  {
    id: 'device-profiles',
    title: 'Per-Device Sound Profiles',
    moodPrimary: '#10b981',
    moodSecondary: '#0ea5e9',
    energy: 0.44,
    variants: [
      {
        label: 'Hardware Profiles',
        src: '/assets/screenshots/EquilizerProfiles.jpeg',
        caption: 'Remembers a dedicated EQ curve for every wired IEM, USB-C DAC dongle, and Bluetooth headset with seamless 40 ms cross-ramping.',
        landscape: false,
      },
    ],
  },
  {
    id: 'landscape-layouts',
    title: 'Adaptive Landscape Mode',
    moodPrimary: '#94a3b8',
    moodSecondary: '#10b981',
    energy: 0.38,
    variants: [
      {
        label: 'Dark Turntable',
        src: '/assets/screenshots/LandscapeTurntable(Dark).jpeg',
        caption: 'Side-by-side Dark Turntable split view engineered for tablets, foldables, and horizontal desk docks.',
        landscape: true,
      },
      {
        label: 'Light Turntable',
        src: '/assets/screenshots/LandscapeTurntable(Light).jpeg',
        caption: 'Daylight Cream Turntable split layout keeping full transport sliders and tonearm within easy reach.',
        landscape: true,
      },
    ],
  },
];

const CONSENT_STORAGE_KEY = 'rexmusic_consent_v1';
const THEME_STORAGE_KEY = 'rexmusic_theme_v1';

const CLEAN_SUBPAGE_SOURCES = {
  '/download': '/download/index.html',
  '/spotify-guide': '/spotify-guide/index.html',
  '/terms': '/terms/index.html',
  '/privacy': '/privacy/index.html',
  '/cookies': '/cookies/index.html',
};

function normalizeCleanPath(rawPath) {
  let clean = (rawPath || '/').replace(/\/+$/, '') || '/';
  clean = clean.replace(/\/index\.html$/, '') || '/';
  clean = clean.replace(/\.html$/, '') || '/';
  return clean;
}

document.addEventListener('DOMContentLoaded', async () => {
  // Handle clean extensionless subpage paths even when served via SPA fallback (e.g. /download -> /download/index.html)
  const rawPathname = window.location.pathname || '/';
  const normalizedPath = normalizeCleanPath(rawPathname);
  if (rawPathname !== normalizedPath) {
    try {
      window.history.replaceState(null, '', normalizedPath);
    } catch {}
  }

  const pageKind = document.body.getAttribute('data-page') || 'home';
  if (pageKind === 'home' && CLEAN_SUBPAGE_SOURCES[normalizedPath]) {
    try {
      const subRes = await fetch(CLEAN_SUBPAGE_SOURCES[normalizedPath], { cache: 'no-store' });
      if (subRes.ok) {
        const html = await subRes.text();
        const doc = new DOMParser().parseFromString(html, 'text/html');
        const nextMain = doc.querySelector('main');
        const currMain = document.querySelector('main');
        const nextHeader = doc.querySelector('header');
        const currHeader = document.querySelector('header');
        if (nextMain && currMain) {
          currMain.replaceWith(document.importNode(nextMain, true));
        }
        if (nextHeader && currHeader) {
          currHeader.replaceWith(document.importNode(nextHeader, true));
        }
        document.title = doc.title || document.title;
        document.body.setAttribute('data-page', doc.body.getAttribute('data-page') || 'subpage');
      }
    } catch {
      // Continue safely if fetch fails offline
    }
  }
  document.documentElement.removeAttribute('data-hydrating');

  const acousticStage = initAcousticStage(document.getElementById('acousticStageCanvas'));

  // Theme Manager (Dark Obsidian Default + Smooth Light Studio Mode Sync Across All Pages)
  const themeMeta = document.querySelector('meta[name="theme-color"]');
  function applyTheme(theme, persist = false) {
    const nextTheme = theme === 'light' ? 'light' : 'dark';
    document.documentElement.setAttribute('data-theme', nextTheme);
    if (themeMeta) {
      themeMeta.setAttribute('content', nextTheme === 'light' ? '#f3f5f8' : '#09090b');
    }
    if (persist) {
      try {
        window.localStorage.setItem(THEME_STORAGE_KEY, nextTheme);
      } catch {
        // Ignore storage errors cleanly
      }
    }
    document.querySelectorAll('[data-theme-toggle]').forEach((btn) => {
      const label = nextTheme === 'light' ? 'Switch to Dark Mode' : 'Switch to Light Mode';
      btn.setAttribute('aria-label', label);
      btn.setAttribute('title', label);
      btn.setAttribute('aria-pressed', String(nextTheme === 'light'));
    });
    document.querySelectorAll('[data-theme-label]').forEach((span) => {
      span.textContent = nextTheme === 'light' ? 'Switch to Dark Mode' : 'Switch to Light Mode';
    });
    acousticStage?.setTheme(nextTheme);
  }

  let initialTheme = document.documentElement.getAttribute('data-theme');
  try {
    const queryTheme = new URLSearchParams(window.location.search).get('theme');
    if (queryTheme === 'light' || queryTheme === 'dark') {
      initialTheme = queryTheme;
    }
  } catch {}
  if (initialTheme !== 'light' && initialTheme !== 'dark') {
    try {
      const storedTheme = window.localStorage.getItem(THEME_STORAGE_KEY);
      if (storedTheme === 'light' || storedTheme === 'dark') {
        initialTheme = storedTheme;
      } else if (window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches) {
        initialTheme = 'light';
      } else {
        initialTheme = 'dark';
      }
    } catch {
      initialTheme = 'dark';
    }
  }
  applyTheme(initialTheme, false);

  document.querySelectorAll('[data-theme-toggle]').forEach((btn) => {
    btn.addEventListener('click', () => {
      const current = document.documentElement.getAttribute('data-theme') === 'light' ? 'light' : 'dark';
      applyTheme(current === 'light' ? 'dark' : 'light', true);
    });
  });

  // Mobile Menu Drawer
  const menuBtn = document.getElementById('mobileMenuBtn');
  const mobileDrawer = document.getElementById('mobileDrawer');
  menuBtn?.addEventListener('click', () => {
    const isOpen = mobileDrawer?.classList.toggle('is-open');
    menuBtn.setAttribute('aria-expanded', String(Boolean(isOpen)));
  });
  mobileDrawer?.querySelectorAll('a').forEach((link) => {
    link.addEventListener('click', () => {
      mobileDrawer.classList.remove('is-open');
      menuBtn?.setAttribute('aria-expanded', 'false');
    });
  });

  // Live Toast Helper
  const toastEl = document.getElementById('siteToast');
  let toastTimer = 0;
  function showToast(msg) {
    if (!toastEl) return;
    toastEl.textContent = msg;
    toastEl.hidden = false;
    clearTimeout(toastTimer);
    toastTimer = window.setTimeout(() => {
      toastEl.hidden = true;
    }, 3000);
  }

  // Hydrate live Stable & Beta release manifests strictly per channel cleanly
  let release = { ...DEFAULT_RELEASE };
  try {
    const resStable = await fetch(`/version-stable.json?ts=${Date.now()}`, { cache: 'no-store' });
    if (resStable.ok) {
      const parsedStable = await resStable.json();
      if (parsedStable && typeof parsedStable === 'object') {
        release = { ...DEFAULT_RELEASE, ...parsedStable };
      }
    } else {
      const resRoot = await fetch(`/version.json?ts=${Date.now()}`, { cache: 'no-store' });
      if (resRoot.ok) {
        const parsedRoot = await resRoot.json();
        if (parsedRoot && typeof parsedRoot === 'object') {
          release = { ...DEFAULT_RELEASE, ...parsedRoot };
        }
      }
    }
  } catch {
    // Offline/static fallback keeps DEFAULT_RELEASE intact
  }
  applyReleaseData(release);

  function applyReleaseData(data) {
    const version = data.versionName || DEFAULT_RELEASE.versionName;
    const fileName = data.fileName || `RexMusic-${version}.apk`;
    const fileSize = data.fileSizeLabel || DEFAULT_RELEASE.fileSizeLabel;
    const apkUrl = (data.apkUrl || '').trim();
    const ghReleaseUrl = (data.githubReleaseUrl || DEFAULT_RELEASE.githubReleaseUrl).trim();

    document.querySelectorAll('[data-version-badge]').forEach((el) => {
      el.textContent = `v${version} • Android 8.0–15`;
    });
    document.querySelectorAll('[data-nav-cta-version]').forEach((el) => {
      el.textContent = `Get v${version}`;
    });
    document.querySelectorAll('[data-spec-version]').forEach((el) => {
      el.textContent = `v${version}`;
    });
    document.querySelectorAll('[data-release-date]').forEach((el) => {
      if (data.publishedAt) el.textContent = data.publishedAt;
    });
    document.querySelectorAll('[data-file-size]').forEach((el) => {
      el.textContent = fileSize;
    });
    document.querySelectorAll('[data-min-android]').forEach((el) => {
      if (data.minAndroid) el.textContent = data.minAndroid;
    });
    document.querySelectorAll('[data-github-release]').forEach((el) => {
      el.setAttribute('href', ghReleaseUrl);
    });

    const shaEl = document.querySelector('[data-sha256]');
    if (shaEl && data.sha256) {
      shaEl.textContent = data.sha256;
    }

    document.querySelectorAll('[data-release-notes]').forEach((notesEl) => {
      if (Array.isArray(data.releaseNotes) && data.releaseNotes.length > 0) {
        notesEl.innerHTML = '';
        data.releaseNotes.forEach((line) => {
          const li = document.createElement('li');
          li.textContent = String(line);
          notesEl.appendChild(li);
        });
      }
    });

    if (apkUrl) {
      document.querySelectorAll('[data-apk-download], [data-apk-link]').forEach((btn) => {
        btn.setAttribute('href', apkUrl);
        btn.setAttribute('download', fileName);
      });
      document.querySelectorAll('[data-apk-cta-label]').forEach((el) => {
        el.textContent = `Download APK v${version} (${fileSize})`;
      });
    }
  }

  async function copyTextWithFallback(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      try {
        await navigator.clipboard.writeText(text);
        return true;
      } catch {
        // Fall through to temporary textarea fallback
      }
    }
    try {
      const ta = document.createElement('textarea');
      ta.value = text;
      ta.setAttribute('readonly', '');
      ta.style.position = 'fixed';
      ta.style.left = '-9999px';
      document.body.appendChild(ta);
      ta.select();
      const copied = document.execCommand('copy');
      document.body.removeChild(ta);
      return Boolean(copied);
    } catch {
      return false;
    }
  }

  // Hydrate optional Beta Testing Channel card strictly from /version-beta.json cleanly without touching Stable card metadata
  const DEFAULT_BETA_RELEASE = {
    versionCode: 63,
    versionName: '1.0.46',
    publishedAt: '2026-12-30',
    apkUrl: 'https://github.com/shuban2007/rexmusic/releases/download/v1.0.46/RexMusic-1.0.46.apk',
    githubReleaseUrl: 'https://github.com/shuban2007/rexmusic/releases/tag/v1.0.46',
    fileSizeLabel: '93.6 MB',
    channelLabel: 'Matches Stable v1.0.46',
    sha256: '2a867935da19a983d29272c446472464f5af1ce58f83c70342c43cf2ff9d8d62',
    releaseNotes: [
      "Note: Current Beta matches Stable v1.0.46 until a newer beta build is uploaded.",
      "Added SpotifySyncValidationEngine — live multi-stage backend validation & auto-rectification checking Client ID, encrypted tokens, /v1/me profile & accountId backfill, scopes, /v1/me/tracks, and /v1/me/playlists with exact HTTP/error diagnostics and one-tap Run Connection Check",
      "Added schema-tolerant SpotifyJsonParser using raw JsonObject responses across /v1/me, /v1/me/tracks, /v1/me/playlists, and playlist tracks (plus coerceInputValues & explicitNulls=false) to survive null array items, null images, and Feb 2026+ schema changes without crashing sync",
      "Fixed misleading 'Couldn’t finish signing in to Spotify' errors on HTTP 400/403/404/429/5xx sync failures, fixed stale 'Disconnected Spotify account' banner staying visible while Connected, and persisted PKCE verifier/state in SecureTokenStore across Android process kills",
      "Added User Management & Premium owner error clarity for HTTP 403, fixed false 'Spotify Free detected' when tier is unknown, cleared consumed OAuth redirect URI in MainActivity, and stopped Your Top Mixes from duplicating Daily Curated Playlists"
    ],
  };

  let fetchedBetaPayload = null;
  try {
    const resBeta = await fetch(`/version-beta.json?ts=${Date.now()}`, { cache: 'no-store' });
    if (resBeta.ok) {
      const parsedBeta = await resBeta.json();
      if (parsedBeta && parsedBeta.versionName) {
        fetchedBetaPayload = parsedBeta;
      }
    }
  } catch {
    // Fallback to release.beta / DEFAULT_BETA_RELEASE
  }

  function hydrateBetaReleaseMetadata(betaData) {
    if (!betaData || !betaData.versionName) return;
    const betaVer = betaData.versionName || DEFAULT_BETA_RELEASE.versionName;
    const betaDate = betaData.publishedAt || DEFAULT_BETA_RELEASE.publishedAt;
    const betaSize = betaData.fileSizeLabel || DEFAULT_BETA_RELEASE.fileSizeLabel;
    const betaApk = (betaData.apkUrl || DEFAULT_BETA_RELEASE.apkUrl).trim();
    const betaGh = (betaData.githubReleaseUrl || DEFAULT_BETA_RELEASE.githubReleaseUrl).trim();
    const betaChan = betaData.channelLabel || DEFAULT_BETA_RELEASE.channelLabel;

    document.querySelectorAll('[data-beta-version-badge]').forEach((el) => {
      el.textContent = `v${betaVer} • Testing Channel`;
    });
    document.querySelectorAll('[data-beta-spec-version]').forEach((el) => {
      el.textContent = `v${betaVer}`;
    });
    document.querySelectorAll('[data-beta-release-date]').forEach((el) => {
      el.textContent = betaDate;
    });
    document.querySelectorAll('[data-beta-file-size]').forEach((el) => {
      el.textContent = betaSize;
    });
    document.querySelectorAll('[data-beta-channel]').forEach((el) => {
      el.textContent = betaChan;
    });
    const betaShaEl = document.querySelector('[data-beta-sha256]');
    if (betaShaEl && betaData.sha256) {
      betaShaEl.textContent = betaData.sha256;
    }
    document.querySelectorAll('[data-beta-apk-download]').forEach((btn) => {
      btn.setAttribute('href', betaApk);
      const labelEl = btn.querySelector('[data-beta-apk-cta-label]');
      const nextText = `Download Beta APK v${betaVer} (${betaSize})`;
      if (labelEl) {
        labelEl.textContent = nextText;
      } else {
        btn.textContent = nextText;
      }
    });
    document.querySelectorAll('[data-beta-github-release]').forEach((link) => {
      link.setAttribute('href', betaGh);
    });
    const betaNotesEl = document.querySelector('[data-beta-release-notes]');
    if (betaNotesEl && Array.isArray(betaData.releaseNotes) && betaData.releaseNotes.length > 0) {
      betaNotesEl.innerHTML = '';
      betaData.releaseNotes.forEach((note) => {
        const li = document.createElement('li');
        li.textContent = note;
        betaNotesEl.appendChild(li);
      });
    }
  }

  const activeBetaPayload =
    fetchedBetaPayload && fetchedBetaPayload.versionName
      ? { ...DEFAULT_BETA_RELEASE, ...fetchedBetaPayload }
      : release.beta && release.beta.versionName
        ? { ...DEFAULT_BETA_RELEASE, ...release.beta }
        : DEFAULT_BETA_RELEASE;
  hydrateBetaReleaseMetadata(activeBetaPayload);

  // Copy SHA-256 button on download page
  const copyShaBtn = document.getElementById('copyShaBtn');
  copyShaBtn?.addEventListener('click', async () => {
    const hashText = document.querySelector('[data-sha256]')?.textContent?.trim();
    if (!hashText) return;
    const ok = await copyTextWithFallback(hashText);
    showToast(ok ? 'SHA-256 checksum copied to clipboard' : 'Select and copy the SHA-256 checksum manually');
  });

  // Copy Beta APK SHA-256 button
  const copyBetaShaBtn = document.getElementById('copyBetaShaBtn');
  copyBetaShaBtn?.addEventListener('click', async () => {
    const hashText = document.querySelector('[data-beta-sha256]')?.textContent?.trim();
    if (!hashText) return;
    const ok = await copyTextWithFallback(hashText);
    showToast(ok ? 'Beta SHA-256 checksum copied to clipboard' : 'Select and copy the Beta SHA-256 checksum manually');
  });

  // Copy Spotify Redirect URI button on /spotify-guide
  const copyRedirectBtn = document.getElementById('copyRedirectUriBtn');
  copyRedirectBtn?.addEventListener('click', async () => {
    const uriText = document.getElementById('spotifyRedirectUriValue')?.textContent?.trim() || 'rexmusic://spotify-callback';
    const ok = await copyTextWithFallback(uriText);
    showToast(ok ? 'Spotify Redirect URI copied to clipboard' : 'Copy rexmusic://spotify-callback manually');
  });

  // Share icon triggers direct link copy cleanly (with Share API fallback if clipboard unavailable)
  document.querySelectorAll('[data-share-download]').forEach((shareBtn) => {
    shareBtn.addEventListener('click', async () => {
      const shareUrl = release.downloadPageUrl || 'https://rexmusic.antideploy.app/download';
      const copied = await copyTextWithFallback(shareUrl);
      if (copied) {
        showToast('Download link copied to clipboard');
        return;
      }
      if (navigator.share) {
        try {
          await navigator.share({
            title: `RexMusic v${release.versionName} for Android`,
            text: 'Download RexMusic — lossless Android audio player tuned for IEMs and USB-C DACs.',
            url: shareUrl,
          });
          showToast('Download link shared');
          return;
        } catch (err) {
          if (err && err.name === 'AbortError') return;
        }
      }
      showToast(`Copy download link: ${shareUrl}`);
    });
  });

  // Share icon for Beta channel section
  document.querySelectorAll('[data-share-beta]').forEach((shareBtn) => {
    shareBtn.addEventListener('click', async () => {
      const betaUrl = `${(release.downloadPageUrl || 'https://rexmusic.antideploy.app/download').split('#')[0]}#beta-release`;
      const copied = await copyTextWithFallback(betaUrl);
      if (copied) {
        showToast('Beta channel link copied to clipboard');
        return;
      }
      if (navigator.share) {
        try {
          const betaVer = release.beta?.versionName || DEFAULT_BETA_RELEASE.versionName;
          await navigator.share({
            title: `RexMusic v${betaVer} Beta for Android`,
            text: 'Try the RexMusic Beta testing build on Android.',
            url: betaUrl,
          });
          showToast('Beta channel link shared');
          return;
        } catch (err) {
          if (err && err.name === 'AbortError') return;
        }
      }
      showToast(`Copy beta link: ${betaUrl}`);
    });
  });

  // Scrollable Screen-by-Screen Feature Walkthrough (Desktop sticky scroll; Mobile swipeable card deck)
  const chaptersTrackEl = document.querySelector('.walkthrough-chapters');
  const chapterEls = Array.from(document.querySelectorAll('[data-chapter-id]'));
  const jumpPills = Array.from(document.querySelectorAll('[data-jump-chapter]'));
  const bezelEl = document.getElementById('walkthroughBezel');
  const stageImgEl = document.getElementById('walkthroughImage');
  const stageTitleEl = document.getElementById('walkthroughActiveTitle');
  const stageCounterEl = document.getElementById('walkthroughCounter');
  const stageCaptionEl = document.getElementById('walkthroughCaption');
  const stageVariantsEl = document.getElementById('walkthroughVariants');
  const stageScreenBtn = document.getElementById('walkthroughScreenBtn');
  const stageZoomBtn = document.getElementById('walkthroughZoomBtn');
  const mobilePrevBtn = document.getElementById('walkthroughMobilePrev');
  const mobileNextBtn = document.getElementById('walkthroughMobileNext');
  const mobileDotsEl = document.getElementById('walkthroughMobileDots');
  const mobileCounterEl = document.getElementById('walkthroughMobileCounter');

  const isMobileDeckMode = () => window.matchMedia('(max-width: 980px)').matches;

  let activeChapterIndex = 0;
  let stageRenderToken = 0;
  let scrollLockUntil = 0;
  let mobileDeckLockUntil = 0;
  const activeVariantByChapter = new Map();
  let mobileDotButtons = [];

  if (mobileDotsEl && chapterEls.length > 0) {
    mobileDotsEl.innerHTML = '';
    mobileDotButtons = chapterEls.map((el, idx) => {
      const title = el.querySelector('h3')?.textContent?.trim() || `Slide ${idx + 1}`;
      const dot = document.createElement('button');
      dot.type = 'button';
      dot.className = `mobile-deck-dot${idx === 0 ? ' is-active' : ''}`;
      dot.setAttribute('aria-label', `Show ${title}`);
      dot.setAttribute('aria-selected', String(idx === 0));
      dot.addEventListener('click', () => scrollMobileDeckTo(idx));
      mobileDotsEl.appendChild(dot);
      return dot;
    });
  }

  function syncMobileControlsUI(chapterIdx) {
    const total = SCREEN_CHAPTERS.length;
    if (mobileCounterEl) {
      mobileCounterEl.textContent = `${String(chapterIdx + 1).padStart(2, '0')} / ${String(total).padStart(2, '0')} • Swipe left or right`;
    }
    if (mobilePrevBtn) mobilePrevBtn.disabled = chapterIdx <= 0;
    if (mobileNextBtn) mobileNextBtn.disabled = chapterIdx >= total - 1;
    mobileDotButtons.forEach((dot, idx) => {
      const active = idx === chapterIdx;
      dot.classList.toggle('is-active', active);
      dot.setAttribute('aria-selected', String(active));
    });
  }

  function scrollMobileDeckTo(chapterIdx) {
    const targetCard = chapterEls[chapterIdx];
    if (!chaptersTrackEl || !targetCard) return;
    mobileDeckLockUntil = Date.now() + 650;
    renderChapterStage(chapterIdx);
    const targetLeft = targetCard.offsetLeft - (chaptersTrackEl.clientWidth - targetCard.offsetWidth) / 2;
    const prefersReduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    chaptersTrackEl.scrollTo({
      left: Math.max(0, targetLeft),
      behavior: prefersReduced ? 'auto' : 'smooth',
    });
  }

  function renderChapterStage(chapterIdx, variantIdxOverride = null) {
    const chapter = SCREEN_CHAPTERS[chapterIdx];
    if (!chapter) return;

    activeChapterIndex = chapterIdx;
    const renderToken = ++stageRenderToken;
    if (variantIdxOverride !== null) {
      activeVariantByChapter.set(chapter.id, variantIdxOverride);
    }
    const vIdx = activeVariantByChapter.get(chapter.id) ?? 0;
    const variant = chapter.variants[vIdx] || chapter.variants[0];

    chapterEls.forEach((el, idx) => {
      el.classList.toggle('is-current', idx === chapterIdx);
    });
    jumpPills.forEach((pill) => {
      const matches = pill.getAttribute('data-jump-chapter') === chapter.id;
      pill.classList.toggle('is-active', matches);
      if (matches && pill.parentElement) {
        const strip = pill.parentElement;
        const targetLeft = pill.offsetLeft - (strip.clientWidth - pill.offsetWidth) / 2;
        const prefersReduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
        strip.scrollTo({ left: Math.max(0, targetLeft), behavior: prefersReduced ? 'auto' : 'smooth' });
      }
    });

    if (stageTitleEl) stageTitleEl.textContent = chapter.title;
    if (stageCounterEl) {
      stageCounterEl.textContent = `${String(chapterIdx + 1).padStart(2, '0')} / ${String(SCREEN_CHAPTERS.length).padStart(2, '0')}`;
    }
    syncMobileControlsUI(chapterIdx);
    if (stageCaptionEl) stageCaptionEl.textContent = variant.caption;

    if (bezelEl) {
      bezelEl.classList.toggle('is-landscape', Boolean(variant.landscape));
    }
    if (stageImgEl && stageImgEl.getAttribute('src') !== variant.src) {
      stageImgEl.alt = `${chapter.title} — ${variant.label}`;
      stageImgEl.style.opacity = '0.45';
      stageImgEl.onload = () => {
        if (renderToken !== stageRenderToken) return;
        stageImgEl.style.opacity = '1';
      };
      stageImgEl.onerror = () => {
        if (renderToken !== stageRenderToken) return;
        stageImgEl.style.opacity = '1';
      };
      stageImgEl.src = variant.src;
      if (stageImgEl.complete && stageImgEl.naturalWidth > 0) {
        stageImgEl.style.opacity = '1';
      }
    }

    if (stageScreenBtn) {
      stageScreenBtn.setAttribute('data-lightbox-src', variant.src);
      stageScreenBtn.setAttribute('data-lightbox-title', `${chapter.title} (${variant.label}) — ${variant.caption}`);
    }

    if (stageVariantsEl) {
      stageVariantsEl.innerHTML = '';
      if (chapter.variants.length > 1) {
        chapter.variants.forEach((item, idx) => {
          const btn = document.createElement('button');
          btn.type = 'button';
          btn.className = `variant-chip${idx === vIdx ? ' is-active' : ''}`;
          btn.textContent = item.label;
          btn.addEventListener('click', () => renderChapterStage(chapterIdx, idx));
          stageVariantsEl.appendChild(btn);
        });
      }
    }

    acousticStage?.setMood(chapter.moodPrimary, chapter.moodSecondary, chapter.energy);
  }

  if (chapterEls.length > 0) {
    renderChapterStage(0, 0);

    // Expose inline variant switchers on mobile walkthrough cards so every variant stays reachable inline
    chapterEls.forEach((chapterEl) => {
      const id = chapterEl.getAttribute('data-chapter-id');
      const chapter = SCREEN_CHAPTERS.find((c) => c.id === id);
      const mediaBox = chapterEl.querySelector('.chapter-mobile-media');
      const shotImg = mediaBox?.querySelector('.chapter-mobile-shot');
      if (!chapter || !mediaBox || !shotImg || chapter.variants.length <= 1) return;

      const btnBar = document.createElement('div');
      btnBar.className = 'chapter-mobile-variants';
      chapter.variants.forEach((variant, vIdx) => {
        const chip = document.createElement('button');
        chip.type = 'button';
        chip.className = `variant-chip${vIdx === 0 ? ' is-active' : ''}`;
        chip.textContent = variant.label;
        chip.addEventListener('click', () => {
          btnBar.querySelectorAll('.variant-chip').forEach((b, idx) => b.classList.toggle('is-active', idx === vIdx));
          shotImg.src = variant.src;
          shotImg.alt = `${chapter.title} — ${variant.label}`;
          shotImg.classList.toggle('is-landscape', Boolean(variant.landscape));
          shotImg.setAttribute('data-lightbox-src', variant.src);
          shotImg.setAttribute('data-lightbox-title', `${chapter.title} (${variant.label}) — ${variant.caption}`);
        });
        btnBar.appendChild(chip);
      });
      mediaBox.insertBefore(btnBar, shotImg);
    });

    // Preload walkthrough screenshots quietly so stage transitions feel instantaneous
    const preloadScreens = () => {
      SCREEN_CHAPTERS.forEach((ch) => {
        ch.variants.forEach((v) => {
          const img = new Image();
          img.src = v.src;
        });
      });
    };
    if ('requestIdleCallback' in window) {
      window.requestIdleCallback(preloadScreens, { timeout: 1800 });
    } else {
      window.setTimeout(preloadScreens, 800);
    }

    // Clicking a chapter card or jump pill activates & moves cleanly (desktop scrolls vertically, mobile swipes horizontally)
    chapterEls.forEach((el, idx) => {
      el.addEventListener('click', (e) => {
        if (e.target.closest('button, a')) return;
        if (isMobileDeckMode()) {
          scrollMobileDeckTo(idx);
        } else {
          renderChapterStage(idx);
        }
      });
    });

    jumpPills.forEach((pill) => {
      pill.addEventListener('click', () => {
        const targetId = pill.getAttribute('data-jump-chapter');
        const idx = SCREEN_CHAPTERS.findIndex((c) => c.id === targetId);
        if (idx < 0) return;
        if (isMobileDeckMode()) {
          scrollMobileDeckTo(idx);
          return;
        }
        const targetEl = chapterEls.find((el) => el.getAttribute('data-chapter-id') === targetId);
        scrollLockUntil = Date.now() + 900;
        renderChapterStage(idx);
        const prefersReduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
        targetEl?.scrollIntoView({ behavior: prefersReduced ? 'auto' : 'smooth', block: 'center' });
      });
    });

    mobilePrevBtn?.addEventListener('click', () => {
      if (activeChapterIndex > 0) scrollMobileDeckTo(activeChapterIndex - 1);
    });
    mobileNextBtn?.addEventListener('click', () => {
      if (activeChapterIndex < chapterEls.length - 1) scrollMobileDeckTo(activeChapterIndex + 1);
    });

    if (chaptersTrackEl) {
      let deckScrollPending = false;
      const syncCardFromHorizontalScroll = () => {
        deckScrollPending = false;
        if (!isMobileDeckMode() || Date.now() < mobileDeckLockUntil) return;
        const trackRect = chaptersTrackEl.getBoundingClientRect();
        const trackCenterX = trackRect.left + trackRect.width * 0.5;
        let closestIdx = activeChapterIndex;
        let closestDist = Infinity;
        chapterEls.forEach((card, idx) => {
          const r = card.getBoundingClientRect();
          const cardCenterX = r.left + r.width * 0.5;
          const dist = Math.abs(cardCenterX - trackCenterX);
          if (dist < closestDist) {
            closestDist = dist;
            closestIdx = idx;
          }
        });
        if (closestIdx !== activeChapterIndex) {
          renderChapterStage(closestIdx);
        }
      };

      chaptersTrackEl.addEventListener(
        'scroll',
        () => {
          if (!deckScrollPending) {
            deckScrollPending = true;
            window.requestAnimationFrame(syncCardFromHorizontalScroll);
          }
        },
        { passive: true }
      );
    }

    // Clean hash-free Home section routing (Overview -> /, App Walkthrough -> /walkthrough, Audio -> /audio, Credits -> /credits)
    const sectionRoutes = {
      '/': { selector: '#top', label: 'Overview' },
      '/walkthrough': { selector: '#features', label: 'App Walkthrough' },
      '/audio': { selector: '#audiophile', label: 'IEM & DAC Audio' },
      '/credits': { selector: '#open-source', label: 'Open-Source Credits' },
    };

    function updateSectionNavHighlight(routePath) {
      document.querySelectorAll('.nav-links a, .mobile-drawer-links a').forEach((link) => {
        const linkPath = normalizeCleanPath(link.getAttribute('href') || '');
        if (linkPath in sectionRoutes) {
          link.classList.toggle('is-active', linkPath === routePath);
        }
      });
    }

    function scrollToSectionRoute(routePath, pushUrl = false) {
      const targetInfo = sectionRoutes[routePath];
      if (!targetInfo) return false;
      const prefersReduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      const behavior = prefersReduced ? 'auto' : 'smooth';
      if (routePath === '/') {
        window.scrollTo({ top: 0, behavior });
      } else {
        const el = document.querySelector(targetInfo.selector);
        if (el) {
          el.scrollIntoView({ behavior, block: 'start' });
        }
      }
      if (pushUrl) {
        try {
          window.history.pushState({ routePath }, '', routePath);
        } catch {}
      }
      updateSectionNavHighlight(routePath);
      return true;
    }

    document.querySelectorAll('a[data-nav-route]').forEach((anchor) => {
      anchor.addEventListener('click', (e) => {
        const routePath = normalizeCleanPath(anchor.getAttribute('href') || '/');
        if (routePath in sectionRoutes) {
          e.preventDefault();
          scrollToSectionRoute(routePath, true);
        }
      });
    });

    window.addEventListener('popstate', () => {
      const popPath = normalizeCleanPath(window.location.pathname);
      if (popPath in sectionRoutes) {
        scrollToSectionRoute(popPath, false);
      }
    });

    const initialCleanRoute = normalizeCleanPath(window.location.pathname);
    if (initialCleanRoute === '/walkthrough' || initialCleanRoute === '/audio' || initialCleanRoute === '/credits') {
      updateSectionNavHighlight(initialCleanRoute);
      window.setTimeout(() => {
        scrollToSectionRoute(initialCleanRoute, false);
      }, 120);
    }

    // Deterministic viewport-center scroll spy on Desktop (disabled when mobile uses horizontal swipeable cards)
    let scrollTickPending = false;
    const syncChapterToViewport = () => {
      scrollTickPending = false;
      if (isMobileDeckMode() || Date.now() < scrollLockUntil) return;
      const focusY = window.innerHeight * 0.45;
      const firstRect = chapterEls[0].getBoundingClientRect();
      const lastRect = chapterEls[chapterEls.length - 1].getBoundingClientRect();
      if (firstRect.top > window.innerHeight * 0.72) {
        if (activeChapterIndex !== 0) renderChapterStage(0);
        return;
      }
      if (lastRect.top <= window.innerHeight * 0.56) {
        const lastIdx = chapterEls.length - 1;
        if (activeChapterIndex !== lastIdx) renderChapterStage(lastIdx);
        return;
      }
      let bestIdx = activeChapterIndex;
      let bestDist = Infinity;
      chapterEls.forEach((el, idx) => {
        const r = el.getBoundingClientRect();
        const center = (r.top + r.bottom) * 0.5;
        const dist = Math.abs(center - focusY);
        if (dist < bestDist) {
          bestDist = dist;
          bestIdx = idx;
        }
      });
      if (bestIdx !== activeChapterIndex) {
        renderChapterStage(bestIdx);
      }
    };

    window.addEventListener(
      'scroll',
      () => {
        if (!scrollTickPending) {
          scrollTickPending = true;
          window.requestAnimationFrame(syncChapterToViewport);
        }
      },
      { passive: true }
    );
  }

  // Interactive Lightbox Gallery (works across hero inset, desktop walkthrough stage & mobile frames)
  const lightboxModal = document.getElementById('lightboxModal');
  const lightboxImg = document.getElementById('lightboxImage');
  const lightboxCaption = document.getElementById('lightboxCaption');
  const lightboxClose = document.getElementById('lightboxClose');
  const lightboxPrev = document.getElementById('lightboxPrev');
  const lightboxNext = document.getElementById('lightboxNext');

  const gallerySlides = SCREEN_CHAPTERS.flatMap((c) =>
    c.variants.map((v) => ({
      src: v.src,
      title: `${c.title} (${v.label}) — ${v.caption}`,
    }))
  );
  let lightboxIndex = 0;

  function openLightboxBySrc(src, title) {
    if (!lightboxModal || !lightboxImg || !lightboxCaption) return;
    const foundIdx = gallerySlides.findIndex((s) => s.src === src);
    lightboxIndex = foundIdx >= 0 ? foundIdx : 0;
    lightboxImg.src = src;
    lightboxImg.alt = title || 'RexMusic interface preview';
    lightboxCaption.textContent = title || '';
    lightboxModal.hidden = false;
    lightboxModal.setAttribute('aria-hidden', 'false');
  }

  function stepLightbox(delta) {
    if (!gallerySlides.length || !lightboxImg || !lightboxCaption) return;
    lightboxIndex = (lightboxIndex + delta + gallerySlides.length) % gallerySlides.length;
    const slide = gallerySlides[lightboxIndex];
    lightboxImg.src = slide.src;
    lightboxImg.alt = slide.title;
    lightboxCaption.textContent = slide.title;
  }

  function closeLightbox() {
    if (!lightboxModal) return;
    lightboxModal.hidden = true;
    lightboxModal.setAttribute('aria-hidden', 'true');
  }

  document.addEventListener('click', (e) => {
    const trigger = e.target.closest('[data-lightbox-src]');
    if (!trigger) return;
    openLightboxBySrc(
      trigger.getAttribute('data-lightbox-src') || '',
      trigger.getAttribute('data-lightbox-title') || ''
    );
  });

  stageZoomBtn?.addEventListener('click', () => {
    const ch = SCREEN_CHAPTERS[activeChapterIndex];
    const vIdx = activeVariantByChapter.get(ch.id) ?? 0;
    const v = ch.variants[vIdx] || ch.variants[0];
    openLightboxBySrc(v.src, `${ch.title} (${v.label}) — ${v.caption}`);
  });

  lightboxClose?.addEventListener('click', closeLightbox);
  lightboxPrev?.addEventListener('click', () => stepLightbox(-1));
  lightboxNext?.addEventListener('click', () => stepLightbox(1));
  lightboxModal?.addEventListener('click', (e) => {
    if (e.target === lightboxModal) closeLightbox();
  });

  // Cookie & User Consent Bar + Preferences Dialog
  const consentBar = document.getElementById('consentBar');
  const consentModal = document.getElementById('consentModal');
  const toggleReleaseSync = document.getElementById('consentReleaseSync');
  const toggleUiPrefs = document.getElementById('consentUiPrefs');

  function readConsent() {
    try {
      const raw = window.localStorage.getItem(CONSENT_STORAGE_KEY);
      return raw ? JSON.parse(raw) : null;
    } catch {
      return null;
    }
  }

  function saveConsent(consentObj) {
    const payload = {
      essential: true,
      releaseSync: Boolean(consentObj.releaseSync),
      uiPreferences: Boolean(consentObj.uiPreferences),
      updatedAt: new Date().toISOString(),
    };
    try {
      window.localStorage.setItem(CONSENT_STORAGE_KEY, JSON.stringify(payload));
    } catch {
      // Ignore private browsing storage restriction gracefully
    }
    document.cookie = `rexmusic_consent=${payload.releaseSync ? 'full' : 'essential'}; Max-Age=15552000; SameSite=Lax; path=/`;
    if (consentBar) consentBar.hidden = true;
    if (consentModal) {
      consentModal.hidden = true;
      consentModal.setAttribute('aria-hidden', 'true');
    }
    showToast('Consent preferences saved');
  }

  function openConsentModal() {
    const current = readConsent() || { releaseSync: true, uiPreferences: true };
    if (toggleReleaseSync) toggleReleaseSync.checked = Boolean(current.releaseSync);
    if (toggleUiPrefs) toggleUiPrefs.checked = Boolean(current.uiPreferences);
    if (consentModal) {
      consentModal.hidden = false;
      consentModal.setAttribute('aria-hidden', 'false');
    }
  }

  function closeConsentModal() {
    if (consentModal) {
      consentModal.hidden = true;
      consentModal.setAttribute('aria-hidden', 'true');
    }
  }

  if (!readConsent() && consentBar) {
    consentBar.hidden = false;
  }

  document.getElementById('consentAcceptAll')?.addEventListener('click', () => {
    saveConsent({ releaseSync: true, uiPreferences: true });
  });
  document.getElementById('consentEssentialOnly')?.addEventListener('click', () => {
    saveConsent({ releaseSync: false, uiPreferences: false });
  });
  document.getElementById('consentSavePrefs')?.addEventListener('click', () => {
    saveConsent({
      releaseSync: toggleReleaseSync ? toggleReleaseSync.checked : true,
      uiPreferences: toggleUiPrefs ? toggleUiPrefs.checked : true,
    });
  });
  document.getElementById('consentCloseModal')?.addEventListener('click', closeConsentModal);
  consentModal?.addEventListener('click', (e) => {
    if (e.target === consentModal) closeConsentModal();
  });

  document.querySelectorAll('[data-open-consent]').forEach((btn) => {
    btn.addEventListener('click', openConsentModal);
  });

  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape') {
      closeLightbox();
      closeConsentModal();
    } else if (lightboxModal && !lightboxModal.hidden) {
      if (e.key === 'ArrowLeft') stepLightbox(-1);
      if (e.key === 'ArrowRight') stepLightbox(1);
    }
  });

  // Persistent bottom-right Scroll-to-Top Floating Button
  let scrollTopBtn = document.getElementById('scrollTopBtn');
  if (!scrollTopBtn) {
    scrollTopBtn = document.createElement('button');
    scrollTopBtn.type = 'button';
    scrollTopBtn.id = 'scrollTopBtn';
    scrollTopBtn.className = 'scroll-top-btn';
    scrollTopBtn.setAttribute('aria-label', 'Scroll to top');
    scrollTopBtn.setAttribute('title', 'Back to top');
    scrollTopBtn.innerHTML = '<svg width="19" height="19" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polyline points="18 15 12 9 6 15"/></svg>';
    document.body.appendChild(scrollTopBtn);
  }
  const syncScrollTopVisibility = () => {
    const visible = (window.scrollY || window.pageYOffset || 0) > 320;
    scrollTopBtn.classList.toggle('is-visible', visible);
  };
  scrollTopBtn.addEventListener('click', () => {
    const prefersReduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    window.scrollTo({ top: 0, behavior: prefersReduced ? 'auto' : 'smooth' });
  });
  window.addEventListener('scroll', syncScrollTopVisibility, { passive: true });
  syncScrollTopVisibility();
});
