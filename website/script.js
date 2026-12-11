/**
 * RexMusic Static Website & Live Version Portal Script
 * ------------------------------------------------------------------
 * Single source of truth: `./version.json`
 * Both this website (index.html + download.html) AND the Android app's
 * in-app update checker read `version.json` so updating one file updates both.
 */
const DEFAULT_RELEASE_MANIFEST = {
  versionCode: 21,
  versionName: "1.0.20",
  publishedAt: "2026-12-11",
  downloadPageUrl: "https://rexmusic.antideploy.app/download.html",
  apkUrl: "",
  fileName: "RexMusic-1.0.20.apk",
  fileSizeLabel: "~134 MB",
  minAndroid: "Android 8.0 (API 26)",
  sha256: "",
  releaseNotes: [],
};

document.addEventListener("DOMContentLoaded", async () => {
  const stagingModal = document.getElementById("stagingModal");
  const closeStagingModal = document.getElementById("closeStagingModal");
  const confirmStagingModal = document.getElementById("confirmStagingModal");

  function openStagingDialog() {
    if (!stagingModal) return;
    stagingModal.hidden = false;
    stagingModal.setAttribute("aria-hidden", "false");
  }

  function closeStagingDialog() {
    if (!stagingModal) return;
    stagingModal.hidden = true;
    stagingModal.setAttribute("aria-hidden", "true");
  }

  closeStagingModal?.addEventListener("click", closeStagingDialog);
  confirmStagingModal?.addEventListener("click", closeStagingDialog);
  stagingModal?.addEventListener("click", (e) => {
    if (e.target === stagingModal) closeStagingDialog();
  });

  // Load live release metadata from version.json (cache-busted so redeploys apply immediately)
  let manifest = { ...DEFAULT_RELEASE_MANIFEST };
  try {
    const resp = await fetch(`./version.json?ts=${Date.now()}`, { cache: "no-store" });
    if (resp.ok) {
      const remote = await resp.json();
      if (remote && typeof remote === "object") {
        manifest = { ...DEFAULT_RELEASE_MANIFEST, ...remote };
      }
    }
  } catch (_) {
    // Keep DEFAULT_RELEASE_MANIFEST fallback when opened from file:// or offline preview
  }

  applyReleaseManifest(manifest);

  function applyReleaseManifest(data) {
    const verName = data.versionName || DEFAULT_RELEASE_MANIFEST.versionName;
    const minAndroid = data.minAndroid || DEFAULT_RELEASE_MANIFEST.minAndroid;
    const fileName = data.fileName || `RexMusic-${verName}.apk`;
    const fileSizeLabel = data.fileSizeLabel || DEFAULT_RELEASE_MANIFEST.fileSizeLabel;
    const apkUrl = (data.apkUrl || "").trim();
    const isApkLive = apkUrl.length > 0;

    document.querySelectorAll("[data-version-badge]").forEach((el) => {
      el.textContent = `v${verName} • Android 8.0–15`;
    });
    document.querySelectorAll("[data-spec-version]").forEach((el) => {
      el.textContent = verName;
    });
    document.querySelectorAll("[data-release-date]").forEach((el) => {
      if (data.publishedAt) el.textContent = data.publishedAt;
    });
    document.querySelectorAll("[data-file-size]").forEach((el) => {
      el.textContent = fileSizeLabel;
    });
    document.querySelectorAll("[data-min-android]").forEach((el) => {
      el.textContent = minAndroid;
    });

    const checksumRow = document.getElementById("checksumRow");
    const checksumEl = document.querySelector("[data-sha256]");
    if (checksumRow && checksumEl && data.sha256 && data.sha256.trim().length > 0) {
      checksumEl.textContent = data.sha256.trim();
      checksumRow.hidden = false;
    }

    const releaseNotesList = document.querySelector("[data-release-notes]");
    if (releaseNotesList && Array.isArray(data.releaseNotes) && data.releaseNotes.length > 0) {
      releaseNotesList.innerHTML = "";
      data.releaseNotes.forEach((note) => {
        const li = document.createElement("li");
        li.textContent = String(note);
        releaseNotesList.appendChild(li);
      });
    }

    const releaseChip = document.querySelector("[data-release-chip]");
    const navLabel = document.querySelector("[data-nav-download-label]");
    const heroLabel = document.querySelector("[data-hero-download-label]");
    const primaryBtn = document.getElementById("primaryDownloadBtn");
    const primaryText = document.getElementById("primaryDownloadText");
    const primaryNote = document.getElementById("primaryDownloadNote");
    const triggers = document.querySelectorAll("[data-download-trigger]");

    if (isApkLive) {
      if (releaseChip) {
        releaseChip.textContent = `Official Release • v${verName}`;
        releaseChip.classList.add("is-live");
      }
      if (navLabel) navLabel.textContent = `Get v${verName}`;
      if (heroLabel) heroLabel.textContent = `Download APK (v${verName})`;
      if (primaryText) primaryText.textContent = `Download ${fileName} (${fileSizeLabel})`;
      if (primaryNote) {
        primaryNote.textContent =
          "Direct Android APK download ready. Works offline out of the box on Android 8.0 through Android 15.";
      }
      triggers.forEach((el) => {
        el.setAttribute("href", apkUrl);
        el.setAttribute("download", fileName);
      });
    } else {
      if (releaseChip) {
        releaseChip.textContent = `Staging Ready • v${verName}`;
      }
      const isOnDownloadPage = window.location.pathname.endsWith("download.html");
      triggers.forEach((el) => {
        el.addEventListener("click", (e) => {
          if (isOnDownloadPage || el === primaryBtn) {
            e.preventDefault();
            openStagingDialog();
          }
        });
      });
    }
  }

  // Screenshot Category Filtering (present on index.html)
  const filterChips = document.querySelectorAll(".filter-chip");
  const shotCards = document.querySelectorAll(".shot-card");

  filterChips.forEach((chip) => {
    chip.addEventListener("click", () => {
      const target = chip.getAttribute("data-filter") || "all";
      filterChips.forEach((c) => c.classList.remove("is-active"));
      chip.classList.add("is-active");
      shotCards.forEach((card) => {
        const cat = card.getAttribute("data-category");
        card.classList.toggle("is-hidden", target !== "all" && cat !== target);
      });
    });
  });

  // Lightbox Gallery Preview (present on index.html)
  const lightboxModal = document.getElementById("lightboxModal");
  const lightboxImg = document.getElementById("lightboxImage");
  const lightboxCaption = document.getElementById("lightboxCaption");
  const lightboxClose = document.getElementById("lightboxClose");
  const lightboxPrev = document.getElementById("lightboxPrev");
  const lightboxNext = document.getElementById("lightboxNext");
  const lightboxTriggers = Array.from(document.querySelectorAll("[data-lightbox-src]"));
  let currentIdx = 0;

  function showLightboxAt(idx) {
    if (!lightboxTriggers.length || !lightboxModal || !lightboxImg || !lightboxCaption) return;
    currentIdx = (idx + lightboxTriggers.length) % lightboxTriggers.length;
    const item = lightboxTriggers[currentIdx];
    const src = item.getAttribute("data-lightbox-src") || "";
    const title = item.getAttribute("data-lightbox-title") || "";
    lightboxImg.src = src;
    lightboxImg.alt = title;
    lightboxCaption.textContent = title;
    lightboxModal.hidden = false;
    lightboxModal.setAttribute("aria-hidden", "false");
  }

  function hideLightbox() {
    if (!lightboxModal) return;
    lightboxModal.hidden = true;
    lightboxModal.setAttribute("aria-hidden", "true");
  }

  lightboxTriggers.forEach((btn, idx) => {
    btn.addEventListener("click", () => showLightboxAt(idx));
  });

  lightboxClose?.addEventListener("click", hideLightbox);
  lightboxPrev?.addEventListener("click", () => showLightboxAt(currentIdx - 1));
  lightboxNext?.addEventListener("click", () => showLightboxAt(currentIdx + 1));
  lightboxModal?.addEventListener("click", (e) => {
    if (e.target === lightboxModal) hideLightbox();
  });

  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      hideLightbox();
      closeStagingDialog();
    } else if (lightboxModal && !lightboxModal.hidden) {
      if (e.key === "ArrowLeft") showLightboxAt(currentIdx - 1);
      if (e.key === "ArrowRight") showLightboxAt(currentIdx + 1);
    }
  });
});
