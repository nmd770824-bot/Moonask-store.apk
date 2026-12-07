import { renderQrToCanvas } from "/qr.js";
import { parseScannedQrPayload, createQrCameraScanner } from "/qr-scanner.js";

const SUPER_ADMIN_EMAIL = "uddinsknijam102@gmail.com";
const SUPER_ADMIN_EMAILS = [
  "uddinsknijam102@gmail.com",
  "nmd770824@gmail.com"
];
const SESSION_STORAGE_KEY = "moonask_store_session_token_v1";
const DISMISSED_STORE_UPDATE_VCODE_KEY = "moonask_dismissed_store_update_vcode";
const WEB_DEVICE_ID_KEY = "moonask_web_device_id_v1";

// Application State
let authInitialized = false;
let sessionToken = "";
let currentUser = null;
let currentUserRole = "USER";
let isSuperAdminVerified = false;
let adminAccessDeniedReason = "";
let activeView = "discover";
let activeCategory = "all";
let searchTerm = "";
let activeSort = "downloads";

let publicConfig = null;
let installedWebVersionCode = 10;
let fbApp = null;
let fbAuth = null;
let fbDb = null;
let fbRtdb = null;
let fbMods = null;
let presenceUnsubscribe = null;
let liveActiveDevicesCount = 0;

let storeConnectionState = "connecting"; // "connecting" | "slow" | "ready" | "error"
let storeConnectionTimer = null;

let publishedApps = [];
let discoverReels = [];
let reelsLoading = false;
let reelsError = "";
let reelsUnsubscribe = null;
let activeReelModalIndex = -1;
let reelMutedByDefault = true;
let storeStats = null;
let myApps = [];
let devAnalyticsRangeDays = 7;
let devAnalyticsData = null;
let verifiedDevApkProbe = { url: "", sizeBytes: 0, ok: false };
let verifiedSelfUpdateProbe = { url: "", sizeBytes: 0, ok: false };

let adminApps = [];
let adminUsers = [];
let adminDevelopers = [];
let adminReports = [];
let adminReviews = [];
let adminAuditLogs = [];
let adminDirectoryRecords = [];
let adminGlobalSpecialPasscode = "7996";
let adminSelfUpdateConfig = null;
let adminActiveTab = "pending";
let adminAppsSearch = "";
let adminAppsFilter = "ALL";
let adminUsersSearch = "";
let adminUsersFilter = "ALL";

let pendingOtpChallengeId = "";
let activeUploadXhr = null;
let deferredInstallPrompt = null;
let pwaServiceWorkerReady = false;
let pendingDeepLinkAppId = new URLSearchParams(window.location.search).get("app") || null;
let cachedQrCodeLib = null;
let activeQrScanner = null;

const $ = (id) => document.getElementById(id);

function escapeHtml(value) {
  return String(value ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function setNotice(containerEl, message, type = "ok") {
  if (!containerEl) return;
  if (!message) {
    containerEl.innerHTML = "";
    return;
  }
  const cls = type === "err" ? "notice notice-err" : "notice notice-ok";
  containerEl.innerHTML = `<div class="${cls}">${escapeHtml(message)}</div>`;
}

function sanitizeSegment(raw, fallback) {
  const cleaned = String(raw || "")
    .trim()
    .replace(/\s+/g, "_")
    .replace(/[^a-zA-Z0-9._-]/g, "_")
    .replace(/^_+|_+$/g, "");
  return cleaned || fallback;
}

function formatBytes(bytes) {
  if (!bytes || bytes <= 0) return "0 MB";
  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`;
}

function normalizeStatus(appObj) {
  const pub = String(appObj?.publicationStatus || "").toUpperCase();
  const st = String(appObj?.status || "").toLowerCase();
  if (pub === "PUBLISHED" || pub === "APPROVED" || st === "published" || st === "approved") return "PUBLISHED";
  if (pub === "REJECTED" || st === "rejected") return "REJECTED";
  if (pub === "SUSPENDED" || st === "suspended") return "SUSPENDED";
  if (pub === "CHANGES_REQUESTED" || st === "changes_requested") return "CHANGES_REQUESTED";
  if (pub === "DRAFT" || st === "draft") return "DRAFT";
  return "PENDING_REVIEW";
}

function statusBadgeHtml(status) {
  switch (status) {
    case "PUBLISHED":
      return `<span class="badge badge-published">Published</span>`;
    case "REJECTED":
      return `<span class="badge badge-rejected">Rejected</span>`;
    case "SUSPENDED":
      return `<span class="badge badge-suspended">Suspended</span>`;
    default:
      return `<span class="badge badge-pending">${escapeHtml(status.replace(/_/g, " "))}</span>`;
  }
}

function isDesignatedSuperAdminEmail(email) {
  const norm = String(email || "").trim().toLowerCase();
  return Boolean(norm) && SUPER_ADMIN_EMAILS.includes(norm);
}

function loadStoredToken() {
  try {
    return localStorage.getItem(SESSION_STORAGE_KEY) || "";
  } catch (_) {
    return "";
  }
}

function saveStoredToken(token) {
  sessionToken = token || "";
  try {
    if (token) localStorage.setItem(SESSION_STORAGE_KEY, token);
    else localStorage.removeItem(SESSION_STORAGE_KEY);
  } catch (_) {}
}

async function apiRequest(url, { method = "GET", body = null, authRequired = false } = {}) {
  const headers = {};
  if (body !== null) {
    headers["Content-Type"] = "application/json";
  }
  if (sessionToken) {
    headers.Authorization = `Bearer ${sessionToken}`;
  } else if (authRequired) {
    throw new Error("Please sign in first.");
  }

  const resp = await fetch(url, {
    method,
    headers,
    body: body !== null ? JSON.stringify(body) : undefined,
    cache: "no-store"
  });
  const payload = await resp.json().catch(() => ({}));
  if (!resp.ok) {
    const err = new Error(payload?.error || `Request failed (${resp.status})`);
    err.status = resp.status;
    throw err;
  }
  return payload;
}

async function renderQrWithLibrary(canvas, text, sizePx = 184) {
  if (!canvas || !text) return;
  try {
    if (!cachedQrCodeLib) {
      const mod = await import("https://cdn.jsdelivr.net/npm/qrcode@1.5.4/+esm");
      cachedQrCodeLib = mod.default || mod;
    }
    if (cachedQrCodeLib && typeof cachedQrCodeLib.toCanvas === "function") {
      await cachedQrCodeLib.toCanvas(canvas, text, {
        width: sizePx,
        margin: 2,
        errorCorrectionLevel: "M",
        color: { dark: "#0f172a", light: "#ffffff" }
      });
      return;
    }
  } catch (_) {}
  renderQrToCanvas(canvas, text, { sizePx, quietZone: 4 });
}

// ============================================================
// Navigation & Modals
// ============================================================
function switchView(viewName, syncHistory = true) {
  const normalized = ["discover", "developer", "admin"].includes(viewName) ? viewName : "discover";
  activeView = normalized;
  ["discover", "developer", "admin"].forEach((v) => {
    const section = $(`view-${v}`);
    if (section) section.classList.toggle("hidden", v !== normalized);
  });
  document.querySelectorAll(".topbar .pill-btn[data-view]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.view === normalized);
  });
  if (syncHistory) {
    try {
      const targetPath = normalized === "discover" ? "/discover" : `/${normalized}`;
      if (window.location.pathname !== targetPath) {
        const nextUrl = new URL(window.location.href);
        nextUrl.pathname = targetPath;
        nextUrl.searchParams.delete("view");
        window.history.pushState({ view: normalized }, "", nextUrl.pathname + nextUrl.search + nextUrl.hash);
      }
    } catch (_) {}
  }
  updateAuthUI();
}

function resolveInitialViewFromUrl() {
  const path = String(window.location.pathname || "/").toLowerCase();
  if (path.startsWith("/admin")) return "admin";
  if (path.startsWith("/developer")) return "developer";
  const viewParam = new URLSearchParams(window.location.search).get("view");
  if (viewParam && ["discover", "developer", "admin"].includes(viewParam)) return viewParam;
  return "discover";
}

function openAuthModal(defaultTab = "email") {
  const modal = $("auth-modal");
  if (!modal) return;
  modal.classList.add("open");
  switchAuthTab(defaultTab);
}

function closeAuthModal() {
  $("auth-modal")?.classList.remove("open");
  setNotice($("auth-feedback"), "", "ok");
}

function switchAuthTab(tabName) {
  ["email", "google", "phone"].forEach((t) => {
    $(`auth-tab-${t}`)?.classList.toggle("hidden", t !== tabName);
  });
  document.querySelectorAll("#auth-modal [data-auth-tab]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.authTab === tabName);
  });
}

function closeDetailModal() {
  $("app-detail-modal")?.classList.remove("open");
  try {
    const url = new URL(window.location.href);
    if (url.searchParams.has("app")) {
      url.searchParams.delete("app");
      window.history.replaceState(null, "", url.pathname + url.search + url.hash);
    }
  } catch (_) {}
}

// ============================================================
// Chrome PWA Install & Home Screen Shortcut Support
// ============================================================
function isStandalonePwa() {
  return (
    window.matchMedia?.("(display-mode: standalone)")?.matches ||
    window.navigator.standalone === true
  );
}

function updatePwaUiState() {
  const topBtn = $("install-pwa-btn");
  const heroBtn = $("hero-install-btn");
  const swBadge = $("pwa-sw-badge");
  const promptBadge = $("pwa-prompt-badge");
  const triggerBtn = $("pwa-trigger-install-btn");
  const installed = isStandalonePwa();

  if (topBtn) {
    topBtn.textContent = installed ? "App Installed" : deferredInstallPrompt ? "Install App" : "Add Shortcut";
  }
  if (heroBtn) {
    heroBtn.textContent = installed
      ? "Running as Home Screen App"
      : deferredInstallPrompt
        ? "Install MoonAsk Web App"
        : "Add MoonAsk Store to Home Screen";
  }
  if (swBadge) {
    swBadge.textContent = pwaServiceWorkerReady
      ? "Service Worker Active"
      : "serviceWorker" in navigator
        ? "Service Worker Registering..."
        : "Browser Shortcut Mode";
    swBadge.className = `badge ${pwaServiceWorkerReady ? "badge-published" : "badge-pending"}`;
  }
  if (promptBadge) {
    if (installed) {
      promptBadge.textContent = "Installed on Home Screen";
      promptBadge.className = "badge badge-published";
    } else if (deferredInstallPrompt) {
      promptBadge.textContent = "One-Tap Chrome Install Ready";
      promptBadge.className = "badge badge-published";
    } else {
      promptBadge.textContent = "Use Chrome ⋮ → Install app";
      promptBadge.className = "badge badge-pending";
    }
  }
  if (triggerBtn) {
    triggerBtn.textContent = installed
      ? "Already Installed on Home Screen"
      : deferredInstallPrompt
        ? "Install MoonAsk Store Now"
        : "How to Install via Chrome (⋮)";
  }
}

function openPwaInstallModal() {
  const modal = $("pwa-install-modal");
  if (!modal) return;
  const originEl = $("pwa-origin-label");
  const storeUrl = `${window.location.origin}/`;
  if (originEl) originEl.textContent = storeUrl;
  const qrCanvas = $("pwa-store-qr-canvas");
  if (qrCanvas) {
    try {
      renderQrToCanvas(qrCanvas, storeUrl, { sizePx: 168, quietZone: 4 });
    } catch (_) {}
  }
  updatePwaUiState();
  modal.classList.add("open");
}

function closePwaInstallModal() {
  $("pwa-install-modal")?.classList.remove("open");
  setNotice($("pwa-install-feedback"), "", "ok");
}

async function triggerPwaInstall() {
  const feedbackEl = $("pwa-install-feedback");
  if (isStandalonePwa()) {
    openPwaInstallModal();
    setNotice($("pwa-install-feedback"), "MoonAsk Store is already running as an installed Home screen app.", "ok");
    return;
  }
  if (deferredInstallPrompt) {
    try {
      deferredInstallPrompt.prompt();
      const choice = await deferredInstallPrompt.userChoice;
      if (choice?.outcome === "accepted") {
        deferredInstallPrompt = null;
        updatePwaUiState();
        setNotice(feedbackEl, "MoonAsk Store is being installed onto your Home screen!", "ok");
      } else {
        openPwaInstallModal();
        setNotice($("pwa-install-feedback"), "Install cancelled. You can install anytime from Chrome's 3-dot (⋮) menu.", "ok");
      }
      return;
    } catch (_) {}
  }
  openPwaInstallModal();
  setNotice(
    $("pwa-install-feedback"),
    "Tap Chrome's 3-dot menu (⋮) in the top-right corner and select 'Install app' or 'Add to Home screen' → 'Install'.",
    "ok"
  );
}

async function registerMoonAskServiceWorker() {
  if (!("serviceWorker" in navigator)) {
    updatePwaUiState();
    return;
  }
  try {
    const reg = await navigator.serviceWorker.register("/sw.js", { scope: "/" });
    pwaServiceWorkerReady = Boolean(reg.active || reg.waiting || reg.installing);
    if (reg.installing) {
      reg.installing.addEventListener("statechange", () => {
        if (reg.active) {
          pwaServiceWorkerReady = true;
          updatePwaUiState();
        }
      });
    }
  } catch (_) {}
  updatePwaUiState();
}

// ============================================================
// QR Code Camera Scanner
// ============================================================
function getKnownAppsForQrLookup() {
  const map = new Map();
  [...getMergedPublishedApps(), ...myApps, ...adminApps].forEach((item) => {
    if (item?.id && !map.has(item.id)) map.set(item.id, item);
  });
  return Array.from(map.values());
}

async function resolveAppFromBackendById(appId) {
  const localMatch = getKnownAppsForQrLookup().find(
    (a) => a.id === appId || a.packageName === appId
  );
  if (localMatch) return localMatch;

  try {
    const data = await apiRequest(`/api/apps/${encodeURIComponent(appId)}`);
    if (data?.app) {
      publishedApps = [data.app, ...publishedApps.filter((a) => a.id !== data.app.id)];
      return data.app;
    }
  } catch (_) {}
  return null;
}

function renderQrScanActionCard(parsed, matchedApp = null) {
  const cardEl = $("qr-scan-result-card");
  if (!cardEl) return;

  if (parsed.kind === "apk_download") {
    const title = matchedApp ? `${matchedApp.name} v${matchedApp.versionName || "1.0.0"}` : "Direct APK Package";
    const subtitle = matchedApp ? `${matchedApp.packageName} • Verified MoonAsk Release` : parsed.downloadUrl;
    cardEl.innerHTML = `
      <div class="panel" style="margin:12px 0 0;padding:14px;border-color:rgba(16,185,129,0.45);background:rgba(16,185,129,0.08);">
        <span class="badge badge-published">Android App Required for Native Install</span>
        <h4 style="margin:8px 0 4px;">${escapeHtml(title)}</h4>
        <div style="font-size:0.78rem;color:var(--muted);word-break:break-all;margin-bottom:8px;">${escapeHtml(subtitle)}</div>
        <div class="notice notice-ok" style="margin:0 0 10px;">Install works in the Moonask Store Android app.</div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;">
          <button type="button" id="qr-download-store-apk-btn" class="btn btn-emerald" style="flex:1;">Download MoonAsk Store APK</button>
          <a id="qr-direct-apk-link" href="${escapeHtml(parsed.downloadUrl)}" target="_blank" rel="noopener noreferrer" download class="btn btn-outline" style="text-decoration:none;">Raw .apk</a>
          ${matchedApp ? `<button type="button" id="qr-open-matched-detail-btn" class="btn btn-outline">App Details</button>` : ""}
          <button type="button" id="qr-scan-again-btn" class="btn btn-outline">Scan Again</button>
        </div>
      </div>
    `;
    cardEl.classList.remove("hidden");
    $("qr-download-store-apk-btn")?.addEventListener("click", () => {
      downloadMoonAskStoreApp($("qr-scanner-feedback"));
    });
    $("qr-direct-apk-link")?.addEventListener("click", () => {
      if (matchedApp) {
        apiRequest(`/api/apps/${encodeURIComponent(matchedApp.id)}/download`, {
          method: "POST",
          body: { completed: true, userId: currentUser?.uid || "" }
        }).catch(() => {});
      }
    });
    $("qr-open-matched-detail-btn")?.addEventListener("click", () => {
      closeQrScannerModal();
      openAppDetail(matchedApp.id);
    });
    $("qr-scan-again-btn")?.addEventListener("click", () => {
      cardEl.classList.add("hidden");
      cardEl.innerHTML = "";
      setNotice($("qr-scanner-feedback"), "", "ok");
      startQrCameraPreview();
    });
    return;
  }

  if (parsed.kind === "external_url" || parsed.kind === "store_url") {
    cardEl.innerHTML = `
      <div class="panel" style="margin:12px 0 0;padding:14px;border-color:rgba(59,130,246,0.45);">
        <span class="badge badge-pending">Scanned URL</span>
        <div style="font-size:0.8rem;color:var(--muted);word-break:break-all;margin:8px 0 12px;">${escapeHtml(parsed.url)}</div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;">
          <a href="${escapeHtml(parsed.url)}" target="_blank" rel="noopener noreferrer" class="btn btn-primary" style="flex:1;text-decoration:none;">Open Link</a>
          <button type="button" id="qr-scan-again-btn" class="btn btn-outline">Scan Again</button>
        </div>
      </div>
    `;
    cardEl.classList.remove("hidden");
    $("qr-scan-again-btn")?.addEventListener("click", () => {
      cardEl.classList.add("hidden");
      cardEl.innerHTML = "";
      startQrCameraPreview();
    });
  }
}

async function handleScannedQrResult(rawText) {
  const feedbackEl = $("qr-scanner-feedback");
  const statusEl = $("qr-scanner-status");
  const parsed = parseScannedQrPayload(rawText, {
    currentOrigin: window.location.origin,
    knownApps: getKnownAppsForQrLookup()
  });

  if (!parsed.ok) {
    setNotice(feedbackEl, parsed.error || "Unrecognized QR code.", "err");
    if (statusEl) statusEl.textContent = "Tap Retry Camera to scan another QR code";
    $("qr-retry-camera-btn")?.classList.remove("hidden");
    return;
  }

  if (parsed.kind === "app_detail") {
    setNotice(feedbackEl, `Resolving MoonAsk app "${parsed.appId}"...`, "ok");
    const resolvedApp = parsed.app || (await resolveAppFromBackendById(parsed.appId));
    if (resolvedApp) {
      closeQrScannerModal();
      switchView("discover", false);
      await openAppDetail(resolvedApp.id);
      setNotice(
        $("modal-qr-feedback"),
        `Scanned "${resolvedApp.name}" — tap "Download Verified APK" above to install.`,
        "ok"
      );
      return;
    }
    setNotice(feedbackEl, `App "${parsed.appId}" was not found or is not published yet.`, "err");
    $("qr-retry-camera-btn")?.classList.remove("hidden");
    return;
  }

  if (parsed.kind === "apk_download") {
    const matchedApp = parsed.app || (parsed.appId ? await resolveAppFromBackendById(parsed.appId) : null);
    setNotice(feedbackEl, "APK download QR verified. Tap 'Download & Install APK' below.", "ok");
    renderQrScanActionCard(parsed, matchedApp);
    return;
  }

  if (parsed.kind === "store_url") {
    const targetUrl = new URL(parsed.url);
    const appParam = targetUrl.searchParams.get("app");
    if (appParam) {
      await handleScannedQrResult(`${window.location.origin}/?app=${encodeURIComponent(appParam)}`);
      return;
    }
    renderQrScanActionCard(parsed, null);
    return;
  }

  renderQrScanActionCard(parsed, null);
}

function getOrCreateQrScannerInstance() {
  if (activeQrScanner) return activeQrScanner;
  activeQrScanner = createQrCameraScanner({
    videoEl: $("qr-scanner-video"),
    canvasEl: $("qr-scanner-canvas"),
    onDetect: (decodedText) => {
      handleScannedQrResult(decodedText);
    },
    onStatus: (statusText) => {
      const statusEl = $("qr-scanner-status");
      if (statusEl) statusEl.textContent = statusText;
    },
    onError: (errMsg) => {
      const statusEl = $("qr-scanner-status");
      if (statusEl) statusEl.textContent = "Camera unavailable";
      setNotice($("qr-scanner-feedback"), errMsg, "err");
      $("qr-retry-camera-btn")?.classList.remove("hidden");
    },
    onCapabilities: ({ torchSupported, torchEnabled }) => {
      const torchBtn = $("qr-torch-btn");
      if (!torchBtn) return;
      torchBtn.classList.toggle("hidden", !torchSupported);
      torchBtn.textContent = torchEnabled ? "Flashlight On" : "Flashlight Off";
    }
  });
  return activeQrScanner;
}

async function startQrCameraPreview() {
  $("qr-retry-camera-btn")?.classList.add("hidden");
  await getOrCreateQrScannerInstance().start();
}

function openQrScannerModal() {
  const modal = $("qr-scanner-modal");
  if (!modal) return;
  const resultCard = $("qr-scan-result-card");
  if (resultCard) {
    resultCard.classList.add("hidden");
    resultCard.innerHTML = "";
  }
  setNotice($("qr-scanner-feedback"), "", "ok");
  modal.classList.add("open");
  startQrCameraPreview();
}

function closeQrScannerModal() {
  activeQrScanner?.stop();
  $("qr-scanner-modal")?.classList.remove("open");
  setNotice($("qr-scanner-feedback"), "", "ok");
}

// ============================================================
// Session, Store Data Sync & Super Admin Verification
// ============================================================
async function verifySuperAdminPermissions(showDetailedFeedback = true) {
  const feedbackEl = $("admin-guard-feedback");
  if (!currentUser || !sessionToken) {
    isSuperAdminVerified = false;
    adminAccessDeniedReason = "";
    if (showDetailedFeedback) {
      setNotice(feedbackEl, "Sign in with the authorized Super Admin account.", "err");
    }
    updateAuthUI();
    return false;
  }

  if (!isDesignatedSuperAdminEmail(currentUser.email)) {
    isSuperAdminVerified = false;
    adminAccessDeniedReason = `403 Access Denied: /admin and all admin sub-routes are restricted exclusively to ${SUPER_ADMIN_EMAILS.join(", ")}.`;
    setNotice(feedbackEl, adminAccessDeniedReason, "err");
    updateAuthUI();
    return false;
  }

  try {
    const res = await apiRequest("/api/admin/verify-session", {
      method: "POST",
      authRequired: true
    });
    if (!res.authorized) {
      throw new Error("Server session verification returned unauthorized.");
    }
    isSuperAdminVerified = true;
    adminAccessDeniedReason = "";
    currentUserRole = res.role || "SUPER_ADMIN";
    setNotice(feedbackEl, "Super Admin session verified.", "ok");
    await refreshAdminDashboardData();
    updateAuthUI();
    return true;
  } catch (err) {
    isSuperAdminVerified = false;
    adminAccessDeniedReason = err?.message || "403 Access Denied: Invalid admin session.";
    setNotice(feedbackEl, adminAccessDeniedReason, "err");
    updateAuthUI();
    return false;
  }
}

async function restoreUserSession() {
  const token = loadStoredToken();
  authInitialized = true;
  if (!token) {
    currentUser = null;
    currentUserRole = "USER";
    isSuperAdminVerified = false;
    updateAuthUI();
    renderDeveloperAnalytics();
    return;
  }

  sessionToken = token;
  try {
    const data = await apiRequest("/api/auth/me", { authRequired: true });
    currentUser = data.user || null;
    currentUserRole = currentUser?.role || "USER";
    await Promise.all([refreshDeveloperApps(), refreshDeveloperAnalytics(devAnalyticsRangeDays)]);
    if (isDesignatedSuperAdminEmail(currentUser?.email)) {
      await verifySuperAdminPermissions(activeView === "admin");
    }
  } catch (_) {
    saveStoredToken("");
    currentUser = null;
    currentUserRole = "USER";
    isSuperAdminVerified = false;
  }
  updateAuthUI();
  renderDeveloperAnalytics();
}

function getOrCreateWebDeviceId() {
  try {
    let id = localStorage.getItem(WEB_DEVICE_ID_KEY);
    if (!id) {
      id = `web_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 10)}`;
      localStorage.setItem(WEB_DEVICE_ID_KEY, id);
    }
    return id;
  } catch (_) {
    return `web_${Date.now().toString(36)}`;
  }
}

function formatFirebaseAuthError(err) {
  const code = String(err?.code || "").trim();
  const msg = String(err?.message || "Google Sign-In failed.").trim();
  switch (code) {
    case "auth/unauthorized-domain":
      return `Google Sign-In blocked (${code}): This domain (${window.location.hostname}) is not authorized in Firebase Console → Authentication → Settings → Authorized domains.`;
    case "auth/operation-not-allowed":
      return `Google Sign-In disabled (${code}): Enable the Google sign-in provider in Firebase Console → Authentication → Sign-in method.`;
    case "auth/popup-closed-by-user":
      return `Sign-in cancelled (${code}): The Google sign-in window was closed before completing login.`;
    case "auth/popup-blocked":
      return `Popup blocked (${code}): Switching to redirect sign-in...`;
    case "auth/network-request-failed":
      return `Network error (${code}): Check your internet connection and try again.`;
    case "auth/invalid-credential":
      return `Invalid credential (${code}): Please try signing in again.`;
    default:
      return code ? `${msg} (${code})` : msg;
  }
}

async function mergeUserDocInFirestore(fbUser, { authProvider = "GOOGLE" } = {}) {
  if (!fbDb || !fbMods?.firestore || !fbUser?.uid) return;
  try {
    const { doc, getDoc, setDoc } = fbMods.firestore;
    const userRef = doc(fbDb, "users", fbUser.uid);
    const snap = await getDoc(userRef).catch(() => null);
    const exists = Boolean(snap?.exists());
    const existing = exists ? snap.data() || {} : {};
    const nowMs = Date.now();
    const record = {
      uid: fbUser.uid,
      email: fbUser.email || existing.email || "",
      displayName: fbUser.displayName || existing.displayName || (fbUser.email ? fbUser.email.split("@")[0] : "MoonAsk User"),
      photoUrl: fbUser.photoURL || existing.photoUrl || "",
      phoneNumber: fbUser.phoneNumber || existing.phoneNumber || "",
      isEmailVerified: fbUser.emailVerified !== false,
      authProvider,
      updatedAt: nowMs,
      lastLogin: nowMs
    };
    if (!exists) {
      record.role = "USER";
      record.isBlocked = false;
      record.reputationPoints = 0;
      record.isTrustedReviewer = false;
      record.registeredAt = nowMs;
      record.createdAt = nowMs;
    }
    await setDoc(userRef, record, { merge: true });
  } catch (err) {
    console.warn("Firestore users/{uid} merge skipped:", err?.message || err);
  }
}

async function startWebDevicePresenceHeartbeat() {
  if (!fbRtdb || !fbMods?.rtdb) return;
  try {
    const { ref, set, onDisconnect, onValue, serverTimestamp } = fbMods.rtdb;
    const deviceId = getOrCreateWebDeviceId();
    const presRef = ref(fbRtdb, `presence/${deviceId}`);
    if (fbAuth?.currentUser) {
      await set(presRef, {
        deviceId,
        uid: fbAuth.currentUser.uid,
        platform: "WEB",
        lastSeen: serverTimestamp()
      }).catch(() => {});
      onDisconnect(presRef).remove().catch(() => {});
    }
    if (presenceUnsubscribe) {
      presenceUnsubscribe();
      presenceUnsubscribe = null;
    }
    if (fbAuth?.currentUser) {
      presenceUnsubscribe = onValue(
        ref(fbRtdb, "presence"),
        (snap) => {
          const val = snap.val();
          liveActiveDevicesCount = val && typeof val === "object" ? Object.keys(val).length : 0;
          const el = $("dev-kpi-active-devices");
          if (el) el.textContent = String(liveActiveDevicesCount);
        },
        () => {}
      );
    }
  } catch (_) {}
}

async function handleFirebaseGoogleUser(fbUser) {
  if (!fbUser) return false;
  await mergeUserDocInFirestore(fbUser, { authProvider: "GOOGLE" });
  const idToken = await fbUser.getIdToken();
  const email = String(fbUser.email || "").trim().toLowerCase();
  if (!email) {
    throw new Error("Google account did not provide an email address.");
  }
  if (isDesignatedSuperAdminEmail(email)) {
    const res = await apiRequest("/api/admin/verify-firebase-token", {
      method: "POST",
      body: { idToken }
    });
    saveStoredToken(res.sessionToken);
    currentUser = {
      uid: res.uid,
      email: res.email,
      displayName: fbUser.displayName || "MoonAsk Super Admin",
      role: res.role || "SUPER_ADMIN",
      authProvider: "GOOGLE"
    };
    currentUserRole = res.role || "SUPER_ADMIN";
    isSuperAdminVerified = true;
    await refreshAdminDashboardData();
  } else {
    const data = await apiRequest("/api/auth/google", {
      method: "POST",
      body: {
        email,
        displayName: fbUser.displayName || "",
        idToken
      }
    });
    saveStoredToken(data.token);
    currentUser = data.user;
    currentUserRole = data.user?.role || "USER";
  }
  startWebDevicePresenceHeartbeat();
  closeAuthModal();
  await Promise.all([refreshDeveloperApps(), refreshDeveloperAnalytics(devAnalyticsRangeDays)]);
  updateAuthUI();
  routeUserAfterLogin(currentUserRole);
  return true;
}

async function initFirebaseWebSdk() {
  try {
    publicConfig = await apiRequest("/api/public-config").catch(() => null);
    if (publicConfig?.installedWebVersionCode) {
      installedWebVersionCode = Number(publicConfig.installedWebVersionCode) || 10;
    }
    const cfg = publicConfig?.firebaseConfig;
    if (!cfg || !cfg.apiKey || !cfg.projectId) return;

    const cleanCfg = {
      apiKey: cfg.apiKey,
      authDomain: cfg.authDomain,
      databaseURL: cfg.databaseURL,
      projectId: cfg.projectId,
      messagingSenderId: cfg.messagingSenderId,
      appId: cfg.appId
    };

    const [appMod, authMod, fsMod, rtdbMod] = await Promise.all([
      import("https://www.gstatic.com/firebasejs/10.14.1/firebase-app.js"),
      import("https://www.gstatic.com/firebasejs/10.14.1/firebase-auth.js"),
      import("https://www.gstatic.com/firebasejs/10.14.1/firebase-firestore.js"),
      import("https://www.gstatic.com/firebasejs/10.14.1/firebase-database.js")
    ]);
    fbMods = { app: appMod, auth: authMod, firestore: fsMod, rtdb: rtdbMod };
    fbApp = appMod.getApps().length > 0 ? appMod.getApp() : appMod.initializeApp(cleanCfg);
    fbAuth = authMod.getAuth(fbApp);
    fbDb = fsMod.getFirestore(fbApp);
    if (cleanCfg.databaseURL) {
      fbRtdb = rtdbMod.getDatabase(fbApp);
    }
    subscribeToFirestoreReels();

    let userControlUnsub = null;
    const webSessionIssuedMs = Date.now();
    authMod.onAuthStateChanged(fbAuth, (user) => {
      if (userControlUnsub) {
        try { userControlUnsub(); } catch (_) {}
        userControlUnsub = null;
      }
      if (user) {
        startWebDevicePresenceHeartbeat();
        if (fbDb && fsMod?.onSnapshot && fsMod?.doc && !isDesignatedSuperAdminEmail(user.email || "")) {
          let sawExisting = false;
          userControlUnsub = fsMod.onSnapshot(fsMod.doc(fbDb, "users", user.uid), async (snap) => {
            if (!snap.exists()) {
              if (sawExisting) {
                try { await authMod.signOut(fbAuth); } catch (_) {}
                currentUser = null;
                localStorage.removeItem("moonask_user");
                updateAuthUI();
              }
              return;
            }
            sawExisting = true;
            const d = snap.data() || {};
            const forceAt = Number(d.forceLogoutAt || d.sessionRevokedAt || 0);
            if (d.isBlocked === true || forceAt > webSessionIssuedMs) {
              try { await authMod.signOut(fbAuth); } catch (_) {}
              currentUser = null;
              localStorage.removeItem("moonask_user");
              updateAuthUI();
            }
          }, () => {});
        }
      }
    });

    try {
      const redirectResult = await authMod.getRedirectResult(fbAuth);
      if (redirectResult?.user) {
        await handleFirebaseGoogleUser(redirectResult.user);
      }
    } catch (redirectErr) {
      openAuthModal("google");
      setNotice($("auth-feedback"), formatFirebaseAuthError(redirectErr), "err");
    }
  } catch (err) {
    console.warn("Firebase Web SDK initialization deferred:", err?.message || err);
  }
}

function routeUserAfterLogin(role) {
  if (isSuperAdminVerified) {
    switchView("admin");
  } else if (role === "DEVELOPER") {
    switchView("developer");
  } else {
    switchView("discover");
  }
}

function updateAuthUI() {
  const badge = $("user-badge");
  const openAuthBtn = $("open-auth-btn");
  const signOutBtn = $("signout-btn");
  const devWarn = $("dev-auth-warning");
  const deniedCard = $("admin-access-denied-card");
  const deniedReasonEl = $("admin-access-denied-reason");
  const guardPanel = $("admin-guard-panel");
  const adminDash = $("admin-dashboard-panel");
  const adminLabel = $("admin-identity-label");

  if (!authInitialized) {
    if (badge) badge.textContent = "Checking auth...";
    return;
  }

  if (currentUser) {
    const label = currentUser.email || currentUser.phoneNumber || currentUser.displayName || currentUser.uid;
    if (badge) {
      badge.textContent = isSuperAdminVerified ? `Super Admin • ${label}` : label;
      badge.style.color = isSuperAdminVerified ? "#fde68a" : "var(--text)";
    }
    openAuthBtn?.classList.add("hidden");
    signOutBtn?.classList.remove("hidden");
    devWarn?.classList.add("hidden");
    if ($("dev-support-email") && !$("dev-support-email").value && currentUser.email) {
      $("dev-support-email").value = currentUser.email;
    }
  } else {
    if (badge) {
      badge.textContent = "Guest Explorer";
      badge.style.color = "var(--muted)";
    }
    openAuthBtn?.classList.remove("hidden");
    signOutBtn?.classList.add("hidden");
    devWarn?.classList.remove("hidden");
  }

  if (deniedCard && guardPanel && adminDash) {
    const showAccessDenied = Boolean(currentUser && !isSuperAdminVerified);
    deniedCard.classList.toggle("hidden", !showAccessDenied);
    guardPanel.classList.toggle("hidden", isSuperAdminVerified || showAccessDenied);
    adminDash.classList.toggle("hidden", !isSuperAdminVerified);
    if (showAccessDenied && deniedReasonEl && adminAccessDeniedReason) {
      deniedReasonEl.textContent = adminAccessDeniedReason;
    }
    if (isSuperAdminVerified && adminLabel && currentUser) {
      adminLabel.textContent = `${currentUser.email} (UID: ${currentUser.uid} • Role: ${currentUserRole})`;
    }
  }
}

function renderStoreConnectionBanner() {
  const banner = $("store-connection-banner");
  const textEl = $("store-connection-text");
  const retryBtn = $("retry-store-connection-btn");
  if (!banner || !textEl || !retryBtn) return;

  if (storeConnectionState === "ready") {
    banner.classList.add("hidden");
    return;
  }

  banner.classList.remove("hidden");
  if (storeConnectionState === "slow" || storeConnectionState === "error") {
    textEl.textContent = "Connecting... Store connection is taking longer than expected.";
    retryBtn.classList.remove("hidden");
  } else {
    textEl.textContent = "Connecting to MoonAsk Store...";
    retryBtn.classList.add("hidden");
  }
}

async function refreshPublicCatalog() {
  storeConnectionState = "connecting";
  if (storeConnectionTimer) clearTimeout(storeConnectionTimer);
  storeConnectionTimer = setTimeout(() => {
    if (storeConnectionState !== "ready") {
      storeConnectionState = "slow";
      renderStoreConnectionBanner();
    }
  }, 4000);
  renderStoreConnectionBanner();

  try {
    const data = await apiRequest("/api/apps");
    publishedApps = Array.isArray(data.apps) ? data.apps : [];
    storeStats = data.stats || null;
    storeConnectionState = "ready";
    clearTimeout(storeConnectionTimer);
    renderStoreConnectionBanner();
    renderDiscover();
    renderStats();
  } catch (_) {
    storeConnectionState = "error";
    clearTimeout(storeConnectionTimer);
    renderStoreConnectionBanner();
    renderDiscover();
  }
}

async function refreshDeveloperApps() {
  if (!currentUser || !sessionToken) {
    myApps = [];
    renderDeveloperApps();
    return;
  }
  try {
    const data = await apiRequest("/api/developer/apps", { authRequired: true });
    myApps = Array.isArray(data.apps) ? data.apps : [];
  } catch (_) {
    myApps = [];
  }
  renderDeveloperApps();
}

async function refreshDeveloperAnalytics(rangeDays = devAnalyticsRangeDays) {
  devAnalyticsRangeDays = [7, 30, 90].includes(Number(rangeDays)) ? Number(rangeDays) : 7;
  if (!currentUser || !sessionToken) {
    devAnalyticsData = null;
    renderDeveloperAnalytics();
    return;
  }
  try {
    const data = await apiRequest(`/api/developer/analytics?range=${devAnalyticsRangeDays}d`, { authRequired: true });
    devAnalyticsData = data;
  } catch (_) {
    devAnalyticsData = null;
  }
  renderDeveloperAnalytics();
}

function renderDeveloperAnalytics() {
  const startedEl = $("dev-kpi-started");
  const completedEl = $("dev-kpi-completed");
  const uniqueEl = $("dev-kpi-unique");
  const devicesEl = $("dev-kpi-active-devices");
  const earningsEl = $("dev-kpi-earnings");
  const chartEl = $("dev-installs-chart");

  const started = Number(devAnalyticsData?.installStarted || 0);
  const completed = Number(devAnalyticsData?.installCompleted || 0);
  const unique = Number(devAnalyticsData?.uniqueInstallsCount || 0);
  if (startedEl) startedEl.textContent = String(started);
  if (completedEl) completedEl.textContent = String(completed);
  if (uniqueEl) uniqueEl.textContent = String(unique);
  if (devicesEl) devicesEl.textContent = String(liveActiveDevicesCount || 0);
  if (earningsEl) earningsEl.textContent = "$0.00";

  if (!chartEl) return;
  if (!currentUser) {
    chartEl.textContent = "Sign in to view live analytics for your own apps.";
    return;
  }
  const series = Array.isArray(devAnalyticsData?.dailySeries) ? devAnalyticsData.dailySeries : [];
  const totalInRange = series.reduce((sum, pt) => sum + Number(pt.count || 0), 0);
  if (series.length === 0 || totalInRange === 0) {
    chartEl.textContent = "No completed installs recorded in this range yet.";
    return;
  }
  const maxVal = Math.max(1, ...series.map((pt) => Number(pt.count || 0)));
  const displayPoints = series.slice(-14);
  chartEl.innerHTML = `
    <div style="display:flex;align-items:flex-end;gap:6px;height:110px;padding-top:12px;">
      ${displayPoints
        .map((pt) => {
          const val = Number(pt.count || 0);
          const pct = Math.max(4, Math.round((val / maxVal) * 100));
          return `<div style="flex:1;display:flex;flex-direction:column;align-items:center;gap:4px;" title="${escapeHtml(pt.date)}: ${val} installs">
            <span style="font-size:0.7rem;color:var(--text);">${val > 0 ? val : ""}</span>
            <div style="width:100%;max-width:26px;height:${pct}%;background:var(--emerald);border-radius:4px 4px 0 0;"></div>
            <span style="font-size:0.65rem;color:var(--muted);">${escapeHtml(String(pt.date || "").slice(5))}</span>
          </div>`;
        })
        .join("")}
    </div>
  `;
}

function getDismissedStoreUpdateVersionCode() {
  try {
    return Number(localStorage.getItem(DISMISSED_STORE_UPDATE_VCODE_KEY) || 0) || 0;
  } catch (_) {
    return 0;
  }
}

function setDismissedStoreUpdateVersionCode(versionCode) {
  try {
    if (Number(versionCode) > 0) {
      localStorage.setItem(DISMISSED_STORE_UPDATE_VCODE_KEY, String(Number(versionCode)));
    }
  } catch (_) {}
}

async function checkStoreSelfUpdate({ manual = false } = {}) {
  const banner = $("store-update-banner");
  const titleEl = $("store-update-title");
  const metaEl = $("store-update-meta");
  const dlBtn = $("store-update-download-btn");
  const toastEl = $("store-update-toast");
  if (toastEl) {
    toastEl.classList.add("hidden");
    toastEl.innerHTML = "";
  }

  let latest = null;
  try {
    if (fbDb && fbMods?.firestore) {
      const snap = await fbMods.firestore.getDoc(fbMods.firestore.doc(fbDb, "storeUpdates", "latest"));
      if (snap.exists()) {
        latest = snap.data();
      }
    }
  } catch (_) {}

  if (!latest) {
    try {
      const apiRes = await apiRequest("/api/store-apk?verify=1");
      if (apiRes?.available) latest = apiRes;
    } catch (_) {
      latest = null;
    }
  }

  const latestCode = Number(latest?.versionCode || latest?.latestVersionCode || 0);
  const apkUrl = String(latest?.apkUrl || latest?.apkDownloadUrl || "").trim();
  const sizeBytes = Number(latest?.sizeBytes || latest?.apkFileSize || 0);

  if (!latest || !Number.isFinite(latestCode) || latestCode <= Number(installedWebVersionCode) || !/^https?:\/\//i.test(apkUrl)) {
    banner?.classList.add("hidden");
    if (manual && toastEl) {
      toastEl.classList.remove("hidden");
      setNotice(toastEl, `You're up to date (MoonAsk Web v${installedWebVersionCode}).`, "ok");
    }
    return false;
  }

  // Verify the APK URL before popping up any notification
  try {
    const checkRes = await apiRequest("/api/verify-apk-url", {
      method: "POST",
      body: { url: apkUrl, expectedSizeBytes: sizeBytes }
    });
    if (!checkRes?.ok) {
      banner?.classList.add("hidden");
      if (manual && toastEl) {
        toastEl.classList.remove("hidden");
        setNotice(toastEl, "You're up to date.", "ok");
      }
      return false;
    }
  } catch (_) {
    banner?.classList.add("hidden");
    if (manual && toastEl) {
      toastEl.classList.remove("hidden");
      setNotice(toastEl, "You're up to date.", "ok");
    }
    return false;
  }

  const dismissedCode = getDismissedStoreUpdateVersionCode();
  if (!manual && latestCode <= dismissedCode) {
    banner?.classList.add("hidden");
    return false;
  }

  if (titleEl) {
    titleEl.textContent = `MoonAsk Store v${latest.versionName || latestCode} Available`;
  }
  if (metaEl) {
    const notes = String(latest.releaseNotes || "").trim();
    const sizeLabel = sizeBytes > 0 ? formatBytes(sizeBytes) : "Verified APK";
    metaEl.textContent = `Version Code #${latestCode} • ${sizeLabel}${notes ? ` • ${notes}` : ""}`;
  }
  if (dlBtn) {
    dlBtn.href = apkUrl;
    dlBtn.dataset.versionCode = String(latestCode);
  }
  banner?.classList.remove("hidden");
  return true;
}

async function refreshAdminDashboardData() {
  if (!isSuperAdminVerified || !sessionToken) return;
  try {
    const data = await apiRequest("/api/admin/dashboard-data", { authRequired: true });
    adminApps = (data.apps || []).sort((a, b) => {
      const sa = normalizeStatus(a) === "PENDING_REVIEW" ? 0 : 1;
      const sb = normalizeStatus(b) === "PENDING_REVIEW" ? 0 : 1;
      if (sa !== sb) return sa - sb;
      return (b.updatedAt || 0) - (a.updatedAt || 0);
    });
    adminUsers = data.users || [];
    adminDevelopers = data.developers || [];
    adminReports = (data.reports || []).sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0));
    adminReviews = (data.reviews || []).sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0));
    adminAuditLogs = data.auditLogs || [];
    adminDirectoryRecords = data.admins || [];
    adminGlobalSpecialPasscode = String(data.specialAccess?.adminSpecialPasscode || data.specialAccess?.passcode || "7996");
    adminSelfUpdateConfig = data.selfUpdate || null;

    renderAdminPendingQueue();
    renderAdminApps();
    renderAdminUsers();
    renderAdminDevelopers();
    renderAdminSpecialAndSelfUpdate();
    renderAdminReportsAndReviews();
    renderAdminRbacAndAudit();
    renderAdminKpis();
    renderStats();
  } catch (err) {
    setNotice($("admin-health-feedback"), err?.message || "Failed to load admin data.", "err");
  }
}

function switchAdminTab(tabName) {
  const validTabs = ["pending", "apps", "users", "developers", "special", "reports", "ai-agent", "rbac"];
  adminActiveTab = validTabs.includes(tabName) ? tabName : "pending";
  document.querySelectorAll("#admin-tabs-bar [data-admin-tab]").forEach((btn) => {
    btn.classList.toggle("active", btn.dataset.adminTab === adminActiveTab);
  });
  validTabs.forEach((t) => {
    const panel = $(`admin-tab-${t}`);
    if (panel) panel.classList.toggle("hidden", t !== adminActiveTab);
  });
  if (adminActiveTab === "ai-agent" && isSuperAdminVerified) {
    refreshAdminAiAgentData().catch(() => {});
  }
}

async function callAiCloudFunction(fnName, data = {}) {
  if (!fbAuth?.currentUser) throw new Error("Sign in with Firebase Admin account first.");
  const idToken = await fbAuth.currentUser.getIdToken();
  const resp = await fetch(`https://us-central1-moonask-store-sk6492.cloudfunctions.net/${encodeURIComponent(fnName)}`, {
    method: "POST",
    headers: { "Content-Type": "application/json", Authorization: `Bearer ${idToken}` },
    body: JSON.stringify({ data })
  });
  const json = await resp.json().catch(() => ({}));
  if (!resp.ok || json.error) {
    throw new Error(json?.error?.message || `Function ${fnName} failed (HTTP ${resp.status})`);
  }
  return json.result || json;
}

async function refreshAdminAiAgentData() {
  if (!isSuperAdminVerified || !fbDb || !fbMods?.firestore) return;
  const { doc, getDoc, collection, getDocs, query, orderBy, limit } = fbMods.firestore;
  const metaSnap = await getDoc(doc(fbDb, "app_config", "ai_agent_meta")).catch(() => null);
  const meta = metaSnap?.exists() ? metaSnap.data() || {} : {};
  if ($("admin-ai-provider") && meta.provider) $("admin-ai-provider").value = meta.provider;
  if ($("admin-ai-model") && meta.model) $("admin-ai-model").value = meta.model;
  if ($("admin-ai-automode")) $("admin-ai-automode").checked = Boolean(meta.autoModeEnabled);
  if ($("admin-ai-usage-stats")) {
    $("admin-ai-usage-stats").textContent = `Today: ${meta.requestsToday || 0}/${meta.dailyRequestLimit || 100} reqs • ${meta.tokensUsedToday || 0} tokens • Est. $${Number(meta.estimatedCostUsd || 0).toFixed(4)}${meta.maskedApiKey ? ` • Key: ${meta.maskedApiKey}` : ""}`;
  }

  const errSnap = await getDocs(query(collection(fbDb, "error_logs"), orderBy("time", "desc"), limit(50))).catch(() => null);
  const openErrs = (errSnap?.docs || []).map((d) => ({ id: d.id, ...d.data() })).filter((e) => !e.resolved);
  const grouped = {};
  openErrs.forEach((e) => { grouped[e.type || "unknown"] = (grouped[e.type || "unknown"] || 0) + 1; });
  if ($("admin-ai-error-groups")) {
    $("admin-ai-error-groups").textContent = openErrs.length
      ? "Open Errors: " + Object.entries(grouped).map(([k, v]) => `${k}: ${v}`).join(" | ")
      : "No open error_logs entries.";
  }

  const fixesSnap = await getDocs(query(collection(fbDb, "pending_code_fixes"), orderBy("createdAt", "desc"), limit(15))).catch(() => null);
  const fixesEl = $("admin-ai-pending-fixes");
  if (fixesEl) {
    fixesEl.innerHTML = (fixesSnap?.docs || []).map((d) => {
      const f = d.data() || {};
      return `<div class="app-card"><strong>${escapeHtml(f.problem || f.adminRequest || "Code Fix")}</strong><pre style="white-space:pre-wrap;font-size:0.78rem;">${escapeHtml(f.copyablePrompt || "")}</pre></div>`;
    }).join("") || "<p class='muted'>No pending code fixes.</p>";
  }

  const auditSnap = await getDocs(query(collection(fbDb, "agent_audit_log"), orderBy("time", "desc"), limit(20))).catch(() => null);
  const auditEl = $("admin-ai-audit-list");
  if (auditEl) {
    auditEl.innerHTML = (auditSnap?.docs || []).map((d) => {
      const a = d.data() || {};
      const undoBtn = a.reversible && !a.undone
        ? `<button type="button" class="btn btn-amber" data-ai-undo="${escapeHtml(d.id)}">Undo</button>`
        : (a.undone ? `<span class="badge">UNDONE</span>` : "");
      return `<div class="app-card"><strong>${escapeHtml(a.toolName || "AI_AGENT")}</strong><div style="font-size:0.82rem;">${escapeHtml(a.what || "")}</div><div style="font-size:0.76rem;color:var(--muted);">Who: ${escapeHtml(a.who || "")}</div>${undoBtn}</div>`;
    }).join("") || "<p class='muted'>No agent audit entries yet.</p>";
  }
}

function renderAdminKpis() {
  const devIds = new Set();
  adminUsers.filter((u) => u.role === "DEVELOPER").forEach((u) => devIds.add(u.uid));
  adminDevelopers.forEach((d) => devIds.add(d.userId || d.id));
  const pendingCount = adminApps.filter((a) => normalizeStatus(a) === "PENDING_REVIEW" || normalizeStatus(a) === "APPROVED").length;
  const publishedCount = adminApps.filter((a) => normalizeStatus(a) === "PUBLISHED").length;
  const rejectedCount = adminApps.filter((a) => normalizeStatus(a) === "REJECTED").length;
  const totalDownloads = adminApps.reduce((acc, a) => acc + Number(a.downloads ?? a.downloadCount ?? 0), 0);

  if ($("admin-kpi-total-users")) $("admin-kpi-total-users").textContent = String(adminUsers.length);
  if ($("admin-kpi-total-developers")) $("admin-kpi-total-developers").textContent = String(devIds.size);
  if ($("admin-kpi-total-apks")) $("admin-kpi-total-apks").textContent = String(adminApps.length);
  if ($("admin-kpi-pending")) $("admin-kpi-pending").textContent = String(pendingCount);
  if ($("admin-kpi-published")) $("admin-kpi-published").textContent = String(publishedCount);
  if ($("admin-kpi-rejected")) $("admin-kpi-rejected").textContent = String(rejectedCount);
  if ($("admin-kpi-downloads")) $("admin-kpi-downloads").textContent = String(totalDownloads);
}

// ============================================================
// Rendering Functions
// ============================================================
function getMergedPublishedApps() {
  return [...publishedApps]
    .filter((a) => !a.isAdminSpecial && a.isVisible !== false)
    .sort((a, b) => (b.downloads ?? b.downloadCount ?? 0) - (a.downloads ?? a.downloadCount ?? 0));
}

function renderStats() {
  const pubList = getMergedPublishedApps();
  const downloadsSum = pubList.reduce((sum, a) => sum + Number(a.downloads ?? a.downloadCount ?? 0), 0);
  const pendingCount = isSuperAdminVerified
    ? adminApps.filter((a) => normalizeStatus(a) === "PENDING_REVIEW").length
    : Number(storeStats?.pendingCount || 0);

  if ($("stat-published")) $("stat-published").textContent = String(pubList.length);
  if ($("stat-downloads")) $("stat-downloads").textContent = String(downloadsSum || storeStats?.totalDownloads || 0);
  if ($("stat-pending")) $("stat-pending").textContent = String(pendingCount);
}

function renderAppIconHtml(appObj) {
  if (appObj.iconUrl) {
    return `<img class="app-icon" src="${escapeHtml(appObj.iconUrl)}" alt="${escapeHtml(appObj.name)} icon" />`;
  }
  const letter = escapeHtml(String(appObj.name || "M").trim().charAt(0).toUpperCase() || "M");
  return `<div class="app-icon" style="display:grid;place-items:center;font-weight:800;font-size:1.3rem;color:#60a5fa;">${letter}</div>`;
}

function formatReelDuration(sec) {
  const safe = Math.max(0, Number(sec || 0));
  const mins = Math.floor(safe / 60);
  const rem = safe % 60;
  return `${mins}:${String(rem).padStart(2, "0")}`;
}

function formatCompactCount(num) {
  const n = Number(num || 0);
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(1)}M`;
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`;
  return String(Math.max(0, n));
}

function toTimestampMs(val) {
  if (typeof val === "number" && Number.isFinite(val)) return val;
  if (val && typeof val.toMillis === "function") return val.toMillis();
  if (val && typeof val.seconds === "number") return val.seconds * 1000;
  return Date.now();
}

function docToWebReel(docSnap) {
  const d = typeof docSnap.data === "function" ? (docSnap.data() || {}) : (docSnap || {});
  const id = docSnap.id || d.id || "";
  const status = String(d.status || "PUBLISHED").trim().toUpperCase();
  const likedByUids = Array.isArray(d.likedByUids) ? d.likedByUids.map(String) : [];
  const videoUrl = String(d.videoUrl || d.video_url || d.previewVideoUrl || "").trim();
  const thumbnailUrl = String(d.thumbnailUrl || d.thumbnail_url || d.posterUrl || "").trim();
  if (!id || (!videoUrl && !thumbnailUrl)) return null;
  return {
    id,
    creatorUid: String(d.creatorUid || d.userId || ""),
    creatorName: String(d.creatorName || "MoonAsk Creator"),
    creatorAvatar: String(d.creatorAvatar || ""),
    title: String(d.title || d.linkedAppName || "App Preview Reel"),
    description: String(d.description || ""),
    videoUrl,
    thumbnailUrl,
    linkedAppId: String(d.linkedAppId || d.appId || ""),
    linkedAppName: String(d.linkedAppName || d.appName || "MoonAsk App"),
    likesCount: Math.max(0, Number(d.likesCount ?? 0)),
    likedByUids,
    isLiked: !!(currentUser?.uid && likedByUids.includes(currentUser.uid)),
    viewsCount: Math.max(0, Number(d.viewsCount ?? 0)),
    durationSec: Math.max(1, Number(d.durationSec ?? d.duration ?? 30)),
    aspectRatio: String(d.aspectRatio || "9:16"),
    status,
    isFeatured: d.isFeatured === true,
    uploadedAt: toTimestampMs(d.uploadedAt),
    updatedAt: toTimestampMs(d.updatedAt || d.uploadedAt)
  };
}

function getFilteredDiscoverReels() {
  const q = searchTerm.trim().toLowerCase();
  const published = discoverReels
    .filter((r) => !r.status || r.status === "PUBLISHED")
    .sort((a, b) => Number(b.isFeatured) - Number(a.isFeatured) || b.uploadedAt - a.uploadedAt);

  if (!q && activeCategory === "all") return published;

  const matchingAppIds = new Set(
    getMergedPublishedApps()
      .filter((a) => {
        const cat = String(a.categoryId || a.category || "tools").toLowerCase();
        return activeCategory === "all" || cat === activeCategory;
      })
      .map((a) => a.id)
  );

  const filtered = published.filter((r) => {
    const matchesQuery =
      !q ||
      r.title.toLowerCase().includes(q) ||
      r.creatorName.toLowerCase().includes(q) ||
      r.linkedAppName.toLowerCase().includes(q);
    const matchesCat =
      activeCategory === "all" || (r.linkedAppId && matchingAppIds.has(r.linkedAppId));
    return matchesQuery && matchesCat;
  });

  return filtered.length > 0 ? filtered : (q ? [] : published);
}

function subscribeToFirestoreReels() {
  if (!fbDb || !fbMods?.firestore) {
    renderDiscoverReels();
    return;
  }
  if (reelsUnsubscribe) {
    try { reelsUnsubscribe(); } catch (_) {}
    reelsUnsubscribe = null;
  }
  reelsLoading = true;
  reelsError = "";
  renderDiscoverReels();

  const { collection, onSnapshot } = fbMods.firestore;
  try {
    reelsUnsubscribe = onSnapshot(
      collection(fbDb, "reels"),
      (snapshot) => {
        discoverReels = snapshot.docs
          .map((d) => docToWebReel(d))
          .filter(Boolean);
        reelsLoading = false;
        reelsError = "";
        renderDiscoverReels();
      },
      (err) => {
        reelsLoading = false;
        reelsError = err?.message || "Unable to load Reels from Firestore.";
        renderDiscoverReels();
      }
    );
  } catch (err) {
    reelsLoading = false;
    reelsError = err?.message || "Unable to subscribe to Firestore Reels.";
    renderDiscoverReels();
  }
}

async function refreshFirestoreReels() {
  if (!fbDb || !fbMods?.firestore) {
    reelsLoading = false;
    reelsError = "Firestore is still initializing. Try again shortly.";
    renderDiscoverReels();
    return;
  }
  reelsLoading = true;
  reelsError = "";
  renderDiscoverReels();
  try {
    const { collection, getDocs } = fbMods.firestore;
    const snap = await getDocs(collection(fbDb, "reels"));
    discoverReels = snap.docs.map((d) => docToWebReel(d)).filter(Boolean);
    reelsLoading = false;
    reelsError = "";
  } catch (err) {
    reelsLoading = false;
    reelsError = err?.message || "Failed to refresh Reels from Firestore.";
  }
  renderDiscoverReels();
}

async function incrementWebReelView(reelId) {
  if (!reelId || !fbDb || !fbMods?.firestore || !currentUser?.uid) return;
  try {
    const { doc, updateDoc, increment, serverTimestamp } = fbMods.firestore;
    await updateDoc(doc(fbDb, "reels", reelId), {
      viewsCount: increment(1),
      updatedAt: serverTimestamp()
    });
  } catch (_) {}
}

async function toggleWebReelLike(reelId) {
  const idx = discoverReels.findIndex((r) => r.id === reelId);
  if (idx < 0) return;
  if (!currentUser?.uid) {
    openAuthModal("email");
    return;
  }
  const target = discoverReels[idx];
  const uid = currentUser.uid;
  const currentlyLiked = target.likedByUids.includes(uid);
  const nextUids = currentlyLiked
    ? target.likedByUids.filter((u) => u !== uid)
    : [...target.likedByUids, uid];
  const nextLikes = Math.max(0, target.likesCount + (currentlyLiked ? -1 : 1));
  discoverReels[idx] = {
    ...target,
    likedByUids: nextUids,
    likesCount: nextLikes,
    isLiked: !currentlyLiked
  };
  renderDiscoverReels();
  if (activeReelModalIndex >= 0) renderActiveReelModal();

  if (fbDb && fbMods?.firestore) {
    try {
      const { doc, updateDoc, arrayUnion, arrayRemove, increment, serverTimestamp } = fbMods.firestore;
      await updateDoc(doc(fbDb, "reels", reelId), {
        likedByUids: currentlyLiked ? arrayRemove(uid) : arrayUnion(uid),
        likesCount: increment(currentlyLiked ? -1 : 1),
        updatedAt: serverTimestamp()
      });
    } catch (_) {}
  }
}

function renderDiscoverReels() {
  const strip = $("discover-reels-strip");
  const emptyEl = $("discover-reels-empty");
  const statusEl = $("reels-status-banner");
  const badgeEl = $("reels-live-badge");
  const watchAllBtn = $("reels-watch-all-btn");
  if (!strip || !emptyEl) return;

  const list = getFilteredDiscoverReels();
  if (badgeEl) {
    badgeEl.textContent = list.length > 0 ? `LIVE • ${list.length}` : "Firestore Live";
  }
  if (watchAllBtn) {
    watchAllBtn.disabled = list.length === 0;
  }
  if (statusEl) {
    if (reelsError) {
      statusEl.textContent = reelsError;
      statusEl.classList.remove("hidden");
    } else {
      statusEl.classList.add("hidden");
    }
  }

  if (reelsLoading && list.length === 0) {
    emptyEl.classList.add("hidden");
    strip.innerHTML = Array.from({ length: 4 })
      .map(() => `<div class="reel-skeleton" aria-hidden="true"></div>`)
      .join("");
    return;
  }

  if (list.length === 0) {
    strip.innerHTML = "";
    emptyEl.classList.remove("hidden");
    return;
  }

  emptyEl.classList.add("hidden");
  strip.innerHTML = list
    .map((reel, index) => {
      const initial = escapeHtml(reel.creatorName.trim().charAt(0).toUpperCase() || "M");
      const mediaHtml = reel.videoUrl
        ? `<video class="reel-card-media" src="${escapeHtml(reel.videoUrl)}" ${reel.thumbnailUrl ? `poster="${escapeHtml(reel.thumbnailUrl)}"` : ""} ${index === 0 ? "autoplay" : ""} muted loop playsinline preload="metadata"></video>`
        : `<img class="reel-card-media" src="${escapeHtml(reel.thumbnailUrl)}" alt="${escapeHtml(reel.title)}" loading="lazy" />`;

      return `
        <article class="reel-card" data-reel-open="${escapeHtml(reel.id)}" tabindex="0" aria-label="${escapeHtml(reel.title)}">
          ${mediaHtml}
          <div class="reel-card-scrim"></div>
          <div class="reel-card-top">
            <span class="reel-pill ${reel.isFeatured ? "featured" : ""}">
              ${reel.isFeatured ? "FEATURED" : "▶"} ${escapeHtml(formatReelDuration(reel.durationSec))}
            </span>
            <button type="button" class="reel-mute-btn" data-reel-mute="${escapeHtml(reel.id)}" title="Toggle audio" aria-label="Toggle reel audio">
              ${reelMutedByDefault ? "🔇" : "🔊"}
            </button>
          </div>
          <div class="reel-card-bottom">
            <div class="reel-creator-row">
              <span class="reel-avatar-dot">${initial}</span>
              <span style="white-space:nowrap;overflow:hidden;text-overflow:ellipsis;">@${escapeHtml(reel.creatorName)}</span>
            </div>
            <h3 class="reel-card-title">${escapeHtml(reel.title)}</h3>
            <div class="reel-metrics-row">
              <span>👁 ${escapeHtml(formatCompactCount(reel.viewsCount))}</span>
              <span>♥ ${escapeHtml(formatCompactCount(reel.likesCount))}</span>
            </div>
            ${reel.linkedAppName ? `
              <button type="button" class="reel-app-chip" data-reel-app="${escapeHtml(reel.linkedAppId)}" data-reel-app-name="${escapeHtml(reel.linkedAppName)}">
                📱 ${escapeHtml(reel.linkedAppName)}
              </button>
            ` : ""}
          </div>
        </article>
      `;
    })
    .join("");
}

function renderActiveReelModal() {
  const list = getFilteredDiscoverReels();
  if (list.length === 0) {
    closeReelModal();
    return;
  }
  const safeIndex = ((activeReelModalIndex % list.length) + list.length) % list.length;
  activeReelModalIndex = safeIndex;
  const reel = list[safeIndex];

  if ($("reel-modal-creator")) $("reel-modal-creator").textContent = `@${reel.creatorName}`;
  if ($("reel-modal-title")) $("reel-modal-title").textContent = reel.title;
  if ($("reel-modal-desc")) $("reel-modal-desc").textContent = reel.description || `Preview for ${reel.linkedAppName}`;
  if ($("reel-modal-likes")) $("reel-modal-likes").textContent = formatCompactCount(reel.likesCount);

  const likeBtn = $("reel-modal-like-btn");
  if (likeBtn) {
    likeBtn.style.borderColor = reel.isLiked ? "var(--rose)" : "var(--border)";
    likeBtn.style.color = reel.isLiked ? "#fda4af" : "var(--text)";
  }

  const openAppBtn = $("reel-modal-open-app-btn");
  if (openAppBtn) {
    openAppBtn.dataset.linkedAppId = reel.linkedAppId || "";
    openAppBtn.textContent = reel.linkedAppName ? `Get ${reel.linkedAppName}` : "Open App";
    openAppBtn.disabled = !reel.linkedAppId;
  }

  const video = $("reel-modal-video");
  if (video) {
    video.poster = reel.thumbnailUrl || "";
    video.src = reel.videoUrl || "";
    video.muted = reelMutedByDefault;
    video.play().catch(() => {});
  }
  incrementWebReelView(reel.id);
}

function openReelModal(reelId = null) {
  const list = getFilteredDiscoverReels();
  if (list.length === 0) return;
  const idx = reelId ? Math.max(0, list.findIndex((r) => r.id === reelId)) : 0;
  activeReelModalIndex = idx;
  $("reel-viewer-modal")?.classList.add("open");
  renderActiveReelModal();
}

function closeReelModal() {
  activeReelModalIndex = -1;
  const video = $("reel-modal-video");
  if (video) {
    video.pause();
    video.removeAttribute("src");
  }
  $("reel-viewer-modal")?.classList.remove("open");
}

function renderDiscover() {
  renderStoreConnectionBanner();
  renderDiscoverReels();
  populateDeveloperReelAppSelect();
  if (pendingDeepLinkAppId) {
    const matched = getMergedPublishedApps().find(
      (a) => a.id === pendingDeepLinkAppId || a.packageName === pendingDeepLinkAppId
    );
    if (matched) {
      const targetId = matched.id;
      pendingDeepLinkAppId = null;
      openAppDetail(targetId);
    }
  }
  const grid = $("apps-grid");
  const empty = $("empty-apps");
  if (!grid || !empty) return;

  const list = getMergedPublishedApps()
    .filter((a) => {
      const cat = String(a.categoryId || a.category || "tools").toLowerCase();
      const matchCat = activeCategory === "all" || cat === activeCategory;
      const q = searchTerm.trim().toLowerCase();
      const matchQuery =
        !q ||
        String(a.name || "").toLowerCase().includes(q) ||
        String(a.packageName || "").toLowerCase().includes(q) ||
        String(a.developerName || "").toLowerCase().includes(q);
      return matchCat && matchQuery;
    })
    .sort((a, b) => {
      if (activeSort === "newest") {
        return Number(b.updatedAt || b.createdAt || 0) - Number(a.updatedAt || a.createdAt || 0);
      }
      if (activeSort === "name") {
        return String(a.name || "").localeCompare(String(b.name || ""));
      }
      return Number(b.downloads ?? b.downloadCount ?? 0) - Number(a.downloads ?? a.downloadCount ?? 0);
    });

  if (list.length === 0) {
    grid.innerHTML = "";
    empty.classList.toggle("hidden", storeConnectionState !== "ready");
    return;
  }

  empty.classList.add("hidden");
  grid.innerHTML = list
    .map((appObj) => {
      const downloads = Number(appObj.downloads ?? appObj.downloadCount ?? 0);
      const sizeStr = appObj.fileSizeBytes ? formatBytes(appObj.fileSizeBytes) : `${Number(appObj.sizeMb || 0).toFixed(1)} MB`;
      return `
      <article class="app-card">
        <div class="app-header">
          ${renderAppIconHtml(appObj)}
          <div style="min-width:0;flex:1;">
            <h3 class="app-title">${escapeHtml(appObj.name)}</h3>
            <div class="app-meta">${escapeHtml(appObj.developerName || "Independent Developer")} • v${escapeHtml(appObj.versionName || "1.0.0")}</div>
            <div class="app-meta">${escapeHtml(appObj.packageName)}</div>
          </div>
        </div>
        <p style="margin:0;color:var(--muted);font-size:0.86rem;line-height:1.45;">
          ${escapeHtml((appObj.shortDesc || appObj.fullDesc || "").slice(0, 140))}
        </p>
        <div style="display:flex;justify-content:space-between;align-items:center;font-size:0.78rem;color:var(--muted);margin-top:auto;">
          <span>${escapeHtml(sizeStr)} • ${downloads} downloads</span>
          ${statusBadgeHtml(normalizeStatus(appObj))}
        </div>
        <div style="font-size:0.74rem;color:var(--cyan);">Install works in the Moonask Store Android app</div>
        <div style="display:flex;gap:8px;">
          <button class="btn btn-primary" style="flex:1;" data-open-app="${escapeHtml(appObj.id)}">Details &amp; APK</button>
          <button class="btn btn-emerald" data-dl-app="${escapeHtml(appObj.id)}">Get App</button>
        </div>
      </article>
    `;
    })
    .join("");
}

function populateDeveloperReelAppSelect() {
  const sel = $("dev-reel-app-select");
  if (!sel) return;
  const previous = sel.value;
  const candidates = new Map();
  [...myApps, ...getMergedPublishedApps()].forEach((a) => {
    if (a?.id && !candidates.has(a.id)) {
      candidates.set(a.id, a);
    }
  });
  sel.innerHTML = `<option value="">Select published app (optional)</option>` +
    Array.from(candidates.values())
      .map((a) => `<option value="${escapeHtml(a.id)}">${escapeHtml(a.name || a.packageName || a.id)}</option>`)
      .join("");
  if (previous && candidates.has(previous)) sel.value = previous;
}

function renderDeveloperApps() {
  populateDeveloperReelAppSelect();
  const container = $("dev-my-apps");
  if (!container) return;
  if (!currentUser) {
    container.innerHTML = `<div style="color:var(--muted);">Sign in to see your uploaded apps and live review statuses.</div>`;
    return;
  }
  if (myApps.length === 0) {
    container.innerHTML = `<div style="color:var(--muted);">No applications submitted yet from this account.</div>`;
    return;
  }
  container.innerHTML = myApps
    .map((appObj) => {
      const status = normalizeStatus(appObj);
      return `
      <article class="app-card">
        <div class="app-header">
          ${renderAppIconHtml(appObj)}
          <div style="min-width:0;flex:1;">
            <h3 class="app-title">${escapeHtml(appObj.name)}</h3>
            <div class="app-meta">${escapeHtml(appObj.packageName)} • v${escapeHtml(appObj.versionName)} (${escapeHtml(appObj.versionCode)})</div>
          </div>
        </div>
        <div style="display:flex;justify-content:space-between;align-items:center;">
          ${statusBadgeHtml(status)}
          <span style="font-size:0.78rem;color:var(--muted);">${formatBytes(appObj.fileSizeBytes)}</span>
        </div>
        ${appObj.rejectionReason ? `<div class="notice notice-err">${escapeHtml(appObj.rejectionReason)}</div>` : ""}
        <div style="display:flex;gap:8px;">
          <button class="btn btn-outline" style="flex:1;" data-open-app="${escapeHtml(appObj.id)}">Inspect</button>
          <button class="btn btn-rose" data-dev-delete="${escapeHtml(appObj.id)}">Delete</button>
        </div>
      </article>
    `;
    })
    .join("");
}

function buildAdminAppCardHtml(appObj) {
  const status = normalizeStatus(appObj);
  const featured = Boolean(appObj.isFeatured);
  const isSpecial = Boolean(appObj.isAdminSpecial);
  return `
      <article class="app-card">
        <div class="app-header">
          ${renderAppIconHtml(appObj)}
          <div style="min-width:0;flex:1;">
            <h3 class="app-title">${escapeHtml(appObj.name)} ${isSpecial ? `<span class="badge badge-pending">SPECIAL</span>` : ""}</h3>
            <div class="app-meta">${escapeHtml(appObj.packageName)} • v${escapeHtml(appObj.versionName)} (#${escapeHtml(appObj.versionCode)})</div>
            <div class="app-meta">Dev: ${escapeHtml(appObj.developerName || appObj.developerId || appObj.developerUid || "")}</div>
          </div>
        </div>
        <div style="display:flex;justify-content:space-between;align-items:center;">
          ${statusBadgeHtml(status)}
          <span style="font-size:0.75rem;color:var(--muted);">${formatBytes(appObj.fileSizeBytes)}</span>
        </div>
        <div style="font-size:0.74rem;color:var(--muted);word-break:break-all;">
          Path: ${escapeHtml(appObj.storagePath || appObj.apkStoragePath || "N/A")}
        </div>
        <div style="display:flex;gap:6px;flex-wrap:wrap;margin-top:auto;">
          ${status !== "PUBLISHED" ? `<button class="btn btn-emerald" data-admin-action="publish" data-app-id="${escapeHtml(appObj.id)}">Approve &amp; Publish</button>` : `<button class="btn btn-outline" data-admin-action="unpublish" data-app-id="${escapeHtml(appObj.id)}">Unpublish</button>`}
          ${status !== "REJECTED" ? `<button class="btn btn-amber" data-admin-action="reject" data-app-id="${escapeHtml(appObj.id)}">Reject</button>` : ""}
          ${status !== "SUSPENDED" ? `<button class="btn btn-outline" data-admin-action="suspend" data-app-id="${escapeHtml(appObj.id)}">Suspend</button>` : ""}
          <button class="btn ${featured ? "btn-amber" : "btn-outline"}" data-admin-action="feature" data-app-id="${escapeHtml(appObj.id)}">${featured ? "Unfeature" : "Feature"}</button>
          <button class="btn ${isSpecial ? "btn-amber" : "btn-outline"}" data-admin-action="special" data-app-id="${escapeHtml(appObj.id)}">${isSpecial ? "Unmark Special" : "Mark Special"}</button>
          <button class="btn btn-outline" data-admin-action="passcode" data-app-id="${escapeHtml(appObj.id)}">Passcode</button>
          <button class="btn btn-rose" data-admin-action="delete" data-app-id="${escapeHtml(appObj.id)}">Delete</button>
        </div>
      </article>
    `;
}

function renderAdminPendingQueue() {
  const container = $("admin-pending-list");
  if (!container) return;
  if (!isSuperAdminVerified) {
    container.innerHTML = "";
    return;
  }
  const pending = adminApps.filter((a) => {
    const st = normalizeStatus(a);
    return st === "PENDING_REVIEW" || st === "APPROVED";
  });
  if (pending.length === 0) {
    container.innerHTML = `<div style="color:var(--muted);">No pending APKs awaiting review right now.</div>`;
    return;
  }
  container.innerHTML = pending.map(buildAdminAppCardHtml).join("");
}

function renderAdminApps() {
  const container = $("admin-apps-list");
  if (!container) return;
  if (!isSuperAdminVerified) {
    container.innerHTML = "";
    return;
  }
  const q = adminAppsSearch.trim().toLowerCase();
  const filtered = adminApps.filter((appObj) => {
    const st = normalizeStatus(appObj);
    const matchStatus = adminAppsFilter === "ALL" || st === adminAppsFilter;
    const matchQuery =
      !q ||
      String(appObj.name || "").toLowerCase().includes(q) ||
      String(appObj.packageName || "").toLowerCase().includes(q) ||
      String(appObj.developerName || "").toLowerCase().includes(q);
    return matchStatus && matchQuery;
  });
  if (filtered.length === 0) {
    container.innerHTML = `<div style="color:var(--muted);">No matching applications found.</div>`;
    return;
  }
  container.innerHTML = filtered.map(buildAdminAppCardHtml).join("");
}

function renderAdminDevelopers() {
  const container = $("admin-developers-list");
  if (!container) return;
  if (!isSuperAdminVerified) {
    container.innerHTML = "";
    return;
  }
  const userById = new Map(adminUsers.map((u) => [u.uid, u]));
  const devById = new Map(adminDevelopers.map((d) => [d.userId || d.id, d]));
  const ids = new Set([
    ...Array.from(devById.keys()),
    ...adminUsers.filter((u) => u.role === "DEVELOPER").map((u) => u.uid)
  ]);
  if (ids.size === 0) {
    container.innerHTML = `<div style="color:var(--muted);">No developer profiles registered yet.</div>`;
    return;
  }
  container.innerHTML = Array.from(ids)
    .map((uid) => {
      const prof = devById.get(uid) || {};
      const user = userById.get(uid) || {};
      const name = prof.developerName || user.displayName || user.email || uid;
      const email = prof.contactEmail || user.email || "No contact email";
      const devAppsCount = adminApps.filter((a) => a.developerUid === uid || a.developerId === uid).length;
      const totalUsedBytes = adminApps
        .filter((a) => a.developerUid === uid || a.developerId === uid)
        .reduce((acc, a) => acc + Number(a.fileSizeBytes || 0), 0);
      const verified = Boolean(prof.isVerified);
      const blocked = Boolean(user.isBlocked);
      return `
      <article class="app-card">
        <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:8px;">
          <div style="min-width:0;">
            <h4 class="app-title">${escapeHtml(name)}</h4>
            <div class="app-meta">${escapeHtml(email)}</div>
            <div class="app-meta">${devAppsCount} APKs • ${escapeHtml(formatBytes(totalUsedBytes))} / Unlimited</div>
          </div>
          <span class="badge ${verified ? "badge-published" : "badge-pending"}">${verified ? "Verified Dev" : "Unverified"}</span>
        </div>
        <div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:auto;">
          <button class="btn ${verified ? "btn-amber" : "btn-emerald"}" data-dev-verify="${escapeHtml(uid)}" data-verified="${verified ? "1" : "0"}">
            ${verified ? "Revoke Verify" : "Verify Dev"}
          </button>
          ${user.uid ? `<button class="btn ${blocked ? "btn-emerald" : "btn-rose"}" data-user-toggle-block="${escapeHtml(uid)}" data-blocked="${blocked ? "1" : "0"}">${blocked ? "Unblock" : "Suspend"}</button>` : ""}
        </div>
      </article>
      `;
    })
    .join("");
}

function renderAdminUsers() {
  const container = $("admin-users-list");
  if (!container) return;
  if (!isSuperAdminVerified) {
    container.innerHTML = "";
    return;
  }
  const q = adminUsersSearch.trim().toLowerCase();
  const filtered = adminUsers.filter((u) => {
    const matchQ =
      !q ||
      String(u.displayName || "").toLowerCase().includes(q) ||
      String(u.email || "").toLowerCase().includes(q) ||
      String(u.uid || "").toLowerCase().includes(q);
    const matchFilter =
      adminUsersFilter === "ALL" ||
      (adminUsersFilter === "BLOCKED" ? Boolean(u.isBlocked) : String(u.role || "USER").toUpperCase() === adminUsersFilter);
    return matchQ && matchFilter;
  });
  if (filtered.length === 0) {
    container.innerHTML = `<div style="color:var(--muted);">No matching users found.</div>`;
    return;
  }
  container.innerHTML = filtered
    .map((u) => {
      const isSelfAdmin = isDesignatedSuperAdminEmail(u.email);
      const blocked = Boolean(u.isBlocked);
      const hasFreeUpload = Boolean(u.hasFreeUpload || u.allowFreeUpload);
      return `
      <article class="app-card">
        <div style="display:flex;justify-content:space-between;align-items:flex-start;gap:8px;">
          <div style="min-width:0;">
            <h4 class="app-title">${escapeHtml(u.displayName || u.email || u.phoneNumber || u.uid)}</h4>
            <div class="app-meta">${escapeHtml(u.email || u.phoneNumber || "No email")}</div>
            <div class="app-meta">UID: ${escapeHtml(u.uid)} • Free Upload: ${hasFreeUpload ? "Yes" : "No"}</div>
          </div>
          <span class="badge ${blocked ? "badge-suspended" : "badge-published"}">${escapeHtml(blocked ? "Blocked" : (u.role || "USER"))}</span>
        </div>
        ${isSelfAdmin ? `<div style="font-size:0.78rem;color:#fde68a;">Protected Super Admin Account</div>` : `
        <div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:auto;">
          <button class="btn ${blocked ? "btn-emerald" : "btn-rose"}" data-user-toggle-block="${escapeHtml(u.uid)}" data-blocked="${blocked ? "1" : "0"}">
            ${blocked ? "Unblock User" : "Block User"}
          </button>
          <button class="btn btn-outline" data-user-role="${escapeHtml(u.uid)}" data-next-role="${u.role === "DEVELOPER" ? "USER" : "DEVELOPER"}">
            Set ${u.role === "DEVELOPER" ? "USER" : "DEVELOPER"}
          </button>
          <button class="btn btn-outline" data-user-free-upload="${escapeHtml(u.uid)}" data-free="${hasFreeUpload ? "1" : "0"}">
            ${hasFreeUpload ? "Revoke Upload" : "Grant Upload"}
          </button>
          <button class="btn btn-amber" data-user-force-logout="${escapeHtml(u.uid)}">
            Force Out
          </button>
          <button class="btn btn-rose" data-user-delete="${escapeHtml(u.uid)}" data-user-email="${escapeHtml(u.email || u.uid)}">
            Delete Account
          </button>
        </div>`}
      </article>
    `;
    })
    .join("");
}

function renderAdminSpecialAndSelfUpdate() {
  const passDisplay = $("admin-special-passcode-display");
  if (passDisplay) passDisplay.textContent = adminGlobalSpecialPasscode || "7996";
  const statusEl = $("admin-selfupdate-status");
  if (statusEl) {
    if (adminSelfUpdateConfig) {
      const vName = adminSelfUpdateConfig.versionName || adminSelfUpdateConfig.latestVersionName || "?";
      const vCode = Number(adminSelfUpdateConfig.versionCode || adminSelfUpdateConfig.latestVersionCode || 0);
      statusEl.innerHTML = `Active Live Store Config: <strong>v${escapeHtml(vName)}</strong> (Code #${escapeHtml(vCode)}) • Status: <strong>${escapeHtml(adminSelfUpdateConfig.status || "published")}</strong>`;
      if ($("admin-selfupdate-vname") && !$("admin-selfupdate-vname").value && vName !== "?") {
        $("admin-selfupdate-vname").value = vName;
      }
      if ($("admin-selfupdate-vcode") && !$("admin-selfupdate-vcode").value && vCode > 0) {
        $("admin-selfupdate-vcode").value = String(vCode + 1);
      }
    } else {
      statusEl.textContent = "No store self-update release published yet.";
    }
  }
}

function renderAdminReportsAndReviews() {
  const reportsEl = $("admin-reports-list");
  if (reportsEl) {
    if (!isSuperAdminVerified) reportsEl.innerHTML = "";
    else if (adminReports.length === 0) reportsEl.innerHTML = `<div style="color:var(--muted);">No abuse reports submitted.</div>`;
    else {
      reportsEl.innerHTML = adminReports
        .map((rep) => {
          const status = String(rep.status || "OPEN").toUpperCase();
          const done = status === "RESOLVED" || status === "DISMISSED" || status === "SUSPENDED_APP";
          return `
        <article class="app-card">
          <div style="display:flex;justify-content:space-between;align-items:center;gap:8px;">
            <h4 class="app-title">${escapeHtml(rep.appName || rep.appId || "Reported App")}</h4>
            <span class="badge ${done ? "badge-published" : "badge-rejected"}">${escapeHtml(status)}</span>
          </div>
          <div class="app-meta">Reason: ${escapeHtml(rep.reason || "N/A")}</div>
          <p style="margin:0;color:var(--muted);font-size:0.84rem;">${escapeHtml(rep.description || "")}</p>
          ${done ? "" : `
          <div style="display:flex;gap:8px;flex-wrap:wrap;margin-top:auto;">
            <button class="btn btn-rose" data-report-action="SUSPENDED_APP" data-report-id="${escapeHtml(rep.id)}">Suspend App</button>
            <button class="btn btn-emerald" data-report-action="RESOLVED" data-report-id="${escapeHtml(rep.id)}">Resolve</button>
            <button class="btn btn-outline" data-report-action="DISMISSED" data-report-id="${escapeHtml(rep.id)}">Dismiss</button>
          </div>`}
        </article>`;
        })
        .join("");
    }
  }

  const reviewsEl = $("admin-reviews-list");
  if (reviewsEl) {
    if (!isSuperAdminVerified) reviewsEl.innerHTML = "";
    else if (adminReviews.length === 0) reviewsEl.innerHTML = `<div style="color:var(--muted);">No user reviews submitted yet.</div>`;
    else {
      reviewsEl.innerHTML = adminReviews
        .map(
          (rev) => `
        <article class="app-card">
          <div style="display:flex;justify-content:space-between;align-items:center;">
            <h4 class="app-title">${escapeHtml(rev.authorName || rev.userName || "MoonAsk User")}</h4>
            <span class="badge badge-pending">${"★".repeat(Math.max(1, Math.min(5, Number(rev.rating || 5))))}</span>
          </div>
          <div class="app-meta">App ID: ${escapeHtml(rev.appId || "")}</div>
          <p style="margin:0;color:var(--muted);font-size:0.84rem;">${escapeHtml(rev.comment || "")}</p>
          <div style="margin-top:auto;">
            <button class="btn btn-rose" data-review-delete="${escapeHtml(rev.id)}">Delete Review</button>
          </div>
        </article>`
        )
        .join("");
    }
  }
}

function renderAdminRbacAndAudit() {
  const adminsEl = $("admin-admins-list");
  if (adminsEl) {
    if (!isSuperAdminVerified) adminsEl.innerHTML = "";
    else if (adminDirectoryRecords.length === 0) {
      adminsEl.innerHTML = `<div style="color:var(--muted);">Active Super Admins: ${escapeHtml(SUPER_ADMIN_EMAILS.join(", "))}</div>`;
    } else {
      adminsEl.innerHTML = adminDirectoryRecords
        .map(
          (rec) => `
        <article class="app-card">
          <div style="display:flex;justify-content:space-between;align-items:center;">
            <h4 class="app-title">${escapeHtml(rec.email || rec.uid || rec.id)}</h4>
            <span class="badge ${rec.active && !rec.revoked ? "badge-published" : "badge-rejected"}">${escapeHtml(rec.role || "SUPER_ADMIN")}</span>
          </div>
          <div class="app-meta">UID: ${escapeHtml(rec.uid || rec.id)} • ${rec.active && !rec.revoked ? "ACTIVE" : "REVOKED"}</div>
          <div class="app-meta">Permissions: ${escapeHtml((rec.permissions || []).join(", ") || "ALL")}</div>
        </article>`
        )
        .join("");
    }
  }

  const auditEl = $("admin-audit-list");
  if (auditEl) {
    if (!isSuperAdminVerified) auditEl.innerHTML = "";
    else if (adminAuditLogs.length === 0) auditEl.innerHTML = `<div style="color:var(--muted);">No moderation audit entries recorded yet.</div>`;
    else {
      auditEl.innerHTML = adminAuditLogs
        .slice(0, 40)
        .map(
          (act) => `
        <article class="app-card">
          <div style="display:flex;justify-content:space-between;align-items:center;">
            <h4 class="app-title">${escapeHtml(act.actionType || "ADMIN_ACTION")}</h4>
            <span class="badge badge-pending">${escapeHtml(act.newState || act.newStatus || "")}</span>
          </div>
          <div class="app-meta">${escapeHtml(act.targetType || "APP")}: ${escapeHtml(act.targetId || "")}</div>
          ${act.note || act.notes ? `<p style="margin:0;color:var(--muted);font-size:0.82rem;">${escapeHtml(act.note || act.notes)}</p>` : ""}
          <div class="app-meta">By: ${escapeHtml(act.adminEmail || "")}</div>
        </article>`
        )
        .join("");
    }
  }
}

// ============================================================
// App Detail Modal & Download Handling
// ============================================================
async function openAppDetail(appId) {
  const all = [...publishedApps, ...myApps, ...adminApps];
  const appObj = all.find((a) => a.id === appId);
  if (!appObj) return;

  const modal = $("app-detail-modal");
  const body = $("app-detail-body");
  if (!modal || !body) return;

  const downloads = Number(appObj.downloads ?? appObj.downloadCount ?? 0);
  body.innerHTML = `
    <div style="display:flex;justify-content:space-between;align-items:center;margin-bottom:14px;">
      <div class="app-header">
        ${renderAppIconHtml(appObj)}
        <div>
          <h3 style="margin:0;">${escapeHtml(appObj.name)}</h3>
          <div class="app-meta">${escapeHtml(appObj.packageName)}</div>
        </div>
      </div>
      <button id="close-detail-btn" class="btn btn-outline">Close</button>
    </div>
    <div style="display:flex;gap:8px;flex-wrap:wrap;margin-bottom:12px;">
      ${statusBadgeHtml(normalizeStatus(appObj))}
      <span class="badge badge-pending">v${escapeHtml(appObj.versionName || "1.0.0")} (#${escapeHtml(appObj.versionCode || 1)})</span>
      <span class="badge badge-published">${escapeHtml(formatBytes(appObj.fileSizeBytes))} • ${downloads} Downloads</span>
    </div>
    <p style="color:var(--muted);line-height:1.55;">${escapeHtml(appObj.fullDesc || appObj.shortDesc || "")}</p>
    <div class="panel" style="padding:12px;margin:12px 0;font-size:0.78rem;word-break:break-all;">
      <div><strong>Developer:</strong> ${escapeHtml(appObj.developerName || appObj.developerId)}</div>
      <div><strong>Storage Path:</strong> ${escapeHtml(appObj.storagePath || appObj.apkStoragePath || "N/A")}</div>
      <div><strong>SHA-256:</strong> ${escapeHtml(appObj.sha256Checksum || "Not computed")}</div>
    </div>
    <div class="panel" style="padding:12px;margin-bottom:14px;border-color:rgba(6,182,212,0.45);background:rgba(6,182,212,0.08);">
      <div style="font-weight:700;font-size:0.9rem;color:#67e8f9;margin-bottom:4px;">Install works in the Moonask Store Android app</div>
      <div style="font-size:0.8rem;color:var(--muted);margin-bottom:10px;">Chrome cannot directly launch Android's package installer or auto-verify installs. Download the MoonAsk Store Android app to install <strong>${escapeHtml(appObj.name)}</strong> seamlessly.</div>
      <div style="display:flex;gap:10px;flex-wrap:wrap;">
        <button id="modal-download-store-apk-btn" type="button" class="btn btn-emerald" style="flex:1;">Download MoonAsk Store APK</button>
        ${appObj.apkDownloadUrl && /^https?:\/\//i.test(appObj.apkDownloadUrl) ? `<a id="modal-download-apk-btn" href="${escapeHtml(appObj.apkDownloadUrl)}" target="_blank" rel="noopener noreferrer" download class="btn btn-outline" style="text-decoration:none;">Download Raw .apk</a>` : `<button id="modal-download-apk-btn" type="button" class="btn btn-outline" disabled>No Remote APK URL</button>`}
      </div>
      <div id="modal-install-feedback"></div>
    </div>
    <div id="modal-qr-section" class="qr-download-card">
      <div class="qr-canvas-frame">
        <canvas id="modal-apk-qr-canvas" width="184" height="184" aria-label="QR code pointing to ${escapeHtml(appObj.name)} detail page"></canvas>
      </div>
      <div style="flex:1;min-width:210px;">
        <div style="display:flex;align-items:center;gap:8px;flex-wrap:wrap;margin-bottom:6px;">
          <span class="badge badge-published">Scan on Mobile</span>
          <span id="modal-qr-mode-badge" style="font-size:0.78rem;color:var(--muted);">App Detail Page</span>
        </div>
        <h4 id="modal-qr-title" style="margin:0 0 6px;">Open Detail Page via QR Code</h4>
        <div id="modal-qr-mode-tabs" style="display:flex;gap:6px;flex-wrap:wrap;margin-bottom:8px;">
          <button type="button" id="modal-qr-mode-detail" class="pill-btn active" style="padding:5px 10px;font-size:0.78rem;">Detail Page</button>
          <button type="button" id="modal-qr-mode-apk" class="pill-btn" style="padding:5px 10px;font-size:0.78rem;">Direct APK</button>
        </div>
        <p id="modal-qr-caption" style="margin:0 0 10px;font-size:0.82rem;color:var(--muted);line-height:1.45;">
          Scan with your phone camera to open <strong>${escapeHtml(appObj.name)}</strong>'s detail page directly in your mobile browser.
        </p>
        <div style="display:flex;gap:8px;flex-wrap:wrap;">
          <button type="button" id="modal-save-qr-btn" class="btn btn-outline">Save QR PNG</button>
          <button type="button" id="modal-copy-apk-btn" class="btn btn-outline">Copy Detail Link</button>
        </div>
        <div id="modal-qr-feedback"></div>
      </div>
    </div>
    <div>
      <h4 style="margin:0 0 8px;">User Reviews</h4>
      <div id="modal-reviews-list" style="display:flex;flex-direction:column;gap:8px;margin-bottom:12px;color:var(--muted);font-size:0.85rem;">Loading reviews...</div>
      ${currentUser ? `
      <form id="modal-review-form" style="display:flex;flex-direction:column;gap:8px;">
        <select id="review-rating" class="select">
          <option value="5">5 Stars — Excellent</option>
          <option value="4">4 Stars — Good</option>
          <option value="3">3 Stars — Fair</option>
          <option value="2">2 Stars — Needs Work</option>
          <option value="1">1 Star — Poor</option>
        </select>
        <textarea id="review-comment" class="textarea" rows="2" required placeholder="Write a review for ${escapeHtml(appObj.name)}..."></textarea>
        <button type="submit" class="btn btn-primary">Post Review</button>
      </form>
      <div id="modal-review-feedback"></div>` : `<div style="font-size:0.82rem;color:var(--muted);">Sign in to post a review.</div>`}
    </div>
  `;

  try {
    const nextUrl = new URL(window.location.href);
    nextUrl.searchParams.set("app", appObj.id);
    window.history.replaceState(null, "", nextUrl.pathname + nextUrl.search + nextUrl.hash);
  } catch (_) {}

  modal.classList.add("open");
  $("close-detail-btn")?.addEventListener("click", closeDetailModal);
  $("modal-download-store-apk-btn")?.addEventListener("click", () => {
    downloadMoonAskStoreApp($("modal-install-feedback"));
  });
  $("modal-download-apk-btn")?.addEventListener("click", () => {
    apiRequest(`/api/apps/${encodeURIComponent(appObj.id)}/download`, {
      method: "POST",
      body: { completed: true, userId: currentUser?.uid || "" }
    })
      .then(() => refreshDeveloperAnalytics(devAnalyticsRangeDays))
      .catch(() => {});
  });
  renderApkQrInsideModal(appObj);
  loadAppReviews(appObj.id);

  $("modal-review-form")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    if (!currentUser) return;
    const rating = parseInt($("review-rating")?.value || "5", 10);
    const comment = ($("review-comment")?.value || "").trim();
    if (!comment) return;
    try {
      await apiRequest(`/api/apps/${encodeURIComponent(appObj.id)}/reviews`, {
        method: "POST",
        body: { rating, comment },
        authRequired: true
      });
      $("review-comment").value = "";
      setNotice($("modal-review-feedback"), "Review published!", "ok");
      loadAppReviews(appObj.id);
    } catch (err) {
      setNotice($("modal-review-feedback"), err?.message || "Failed to publish review.", "err");
    }
  });
}

async function loadAppReviews(appId) {
  const listEl = $("modal-reviews-list");
  if (!listEl) return;
  try {
    const data = await apiRequest(`/api/apps/${encodeURIComponent(appId)}/reviews`);
    const list = data.reviews || [];
    if (list.length === 0) {
      listEl.textContent = "No reviews yet. Be the first to review!";
      return;
    }
    listEl.innerHTML = list
      .map(
        (r) => `
      <div style="background:var(--surface-2);padding:10px;border-radius:10px;border:1px solid var(--border);">
        <div style="display:flex;justify-content:space-between;color:var(--text);font-weight:600;">
          <span>${escapeHtml(r.authorName)}</span>
          <span>${"★".repeat(Math.max(1, Math.min(5, Number(r.rating || 5))))}</span>
        </div>
        <div style="margin-top:4px;">${escapeHtml(r.comment)}</div>
      </div>`
      )
      .join("");
  } catch (err) {
    listEl.textContent = `Could not load reviews: ${err?.message || "unknown error"}`;
  }
}

async function renderApkQrInsideModal(appObj) {
  const qrSection = $("modal-qr-section");
  const canvas = $("modal-apk-qr-canvas");
  const saveBtn = $("modal-save-qr-btn");
  const copyBtn = $("modal-copy-apk-btn");
  const detailBtn = $("modal-qr-mode-detail");
  const apkBtn = $("modal-qr-mode-apk");
  const modeBadge = $("modal-qr-mode-badge");
  const titleEl = $("modal-qr-title");
  const captionEl = $("modal-qr-caption");
  const feedbackEl = $("modal-qr-feedback");
  if (!qrSection || !canvas) return;

  const detailPageUrl = `${window.location.origin}/?app=${encodeURIComponent(appObj.id)}`;
  const apkUrl = appObj.apkDownloadUrl || "";
  if (!apkUrl && apkBtn) apkBtn.classList.add("hidden");

  let activeMode = "detail";
  let activeUrl = detailPageUrl;

  async function drawActiveQr(mode) {
    activeMode = mode === "apk" && apkUrl ? "apk" : "detail";
    activeUrl = activeMode === "apk" ? apkUrl : detailPageUrl;
    detailBtn?.classList.toggle("active", activeMode === "detail");
    apkBtn?.classList.toggle("active", activeMode === "apk");
    if (modeBadge) modeBadge.textContent = activeMode === "apk" ? "Direct APK Download" : "App Detail Page";
    if (titleEl) titleEl.textContent = activeMode === "apk" ? "Install APK via QR Code" : "Open Detail Page via QR Code";
    if (copyBtn) copyBtn.textContent = activeMode === "apk" ? "Copy APK Link" : "Copy Detail Link";
    if (captionEl) {
      captionEl.innerHTML =
        activeMode === "apk"
          ? `Point your Android camera here to download <strong>${escapeHtml(appObj.name)} v${escapeHtml(appObj.versionName || "1.0.0")}</strong> directly.`
          : `Scan with your phone camera to open <strong>${escapeHtml(appObj.name)}</strong>'s detail page directly in your mobile browser.`;
    }
    try {
      await renderQrWithLibrary(canvas, activeUrl, 184);
      setNotice(feedbackEl, "", "ok");
    } catch (err) {
      setNotice(feedbackEl, `Unable to generate QR code: ${err?.message || "URL too long"}`, "err");
    }
  }

  await drawActiveQr("detail");
  detailBtn?.addEventListener("click", () => drawActiveQr("detail"));
  apkBtn?.addEventListener("click", () => drawActiveQr("apk"));

  saveBtn?.addEventListener("click", () => {
    try {
      const link = document.createElement("a");
      const safePkg = sanitizeSegment(appObj.packageName || appObj.name, "moonask_app");
      const suffix = activeMode === "apk" ? "apk_qr" : "detail_qr";
      link.download = `${safePkg}_v${sanitizeSegment(appObj.versionName || "1", "1")}_${suffix}.png`;
      link.href = canvas.toDataURL("image/png");
      link.click();
      setNotice(feedbackEl, "QR code PNG saved.", "ok");
    } catch (err) {
      setNotice(feedbackEl, `Save QR failed: ${err?.message || "unknown error"}`, "err");
    }
  });

  copyBtn?.addEventListener("click", async () => {
    try {
      await navigator.clipboard.writeText(activeUrl);
      setNotice(
        feedbackEl,
        activeMode === "apk" ? "Direct APK download URL copied to clipboard." : "App detail page URL copied to clipboard.",
        "ok"
      );
    } catch (_) {
      setNotice(feedbackEl, activeUrl, "ok");
    }
  });
}

async function downloadMoonAskStoreApp(feedbackEl = null) {
  try {
    setNotice(feedbackEl, "Checking MoonAsk Store Android APK release...", "ok");
    const info = await apiRequest("/api/store-apk");
    if (info?.available && info?.apkUrl) {
      window.open(info.apkUrl, "_blank", "noopener,noreferrer");
      setNotice(
        feedbackEl,
        `Downloading MoonAsk Store v${info.versionName || "1.0.0"} APK. Install it on Android for one-tap app installs.`,
        "ok"
      );
      return true;
    }
    setNotice(
      feedbackEl,
      "MoonAsk Store APK is not published on this server yet. Install works in the Moonask Store Android app.",
      "err"
    );
    return false;
  } catch (err) {
    setNotice(
      feedbackEl,
      err?.message || "Install works in the Moonask Store Android app (Store APK not yet uploaded).",
      "err"
    );
    return false;
  }
}

async function triggerApkDownload(appObj) {
  apiRequest(`/api/apps/${encodeURIComponent(appObj.id)}/install-started`, { method: "POST" }).catch(() => {});
  await openAppDetail(appObj.id);
  setNotice(
    $("modal-install-feedback"),
    "Install works in the Moonask Store Android app. Use 'Download MoonAsk Store APK' above or download the raw .apk file.",
    "ok"
  );
}

// ============================================================
// Developer APK Upload Pipeline
// ============================================================
async function computeFileSha256(file) {
  const buf = await file.arrayBuffer();
  const hashBuffer = await crypto.subtle.digest("SHA-256", buf);
  return Array.from(new Uint8Array(hashBuffer))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

async function verifyZipMagicHeader(file) {
  const bytes = new Uint8Array(await file.slice(0, 4).arrayBuffer());
  return bytes.length >= 4 && bytes[0] === 0x50 && bytes[1] === 0x4b && bytes[2] === 0x03 && bytes[3] === 0x04;
}

function uploadBinaryWithProgress(url, file, headers, { statusEl, pctEl, fillEl, cancelBtn }) {
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    activeUploadXhr = xhr;
    xhr.open("POST", url, true);
    Object.entries(headers || {}).forEach(([k, v]) => xhr.setRequestHeader(k, v));

    xhr.upload.onprogress = (ev) => {
      if (!ev.lengthComputable) return;
      const pct = Math.round((ev.loaded / ev.total) * 100);
      if (statusEl) statusEl.textContent = `Uploading APK... ${formatBytes(ev.loaded)} / ${formatBytes(ev.total)}`;
      if (pctEl) pctEl.textContent = `${pct}%`;
      if (fillEl) fillEl.style.width = `${pct}%`;
    };
    xhr.onload = () => {
      activeUploadXhr = null;
      const json = (() => {
        try { return JSON.parse(xhr.responseText); } catch (_) { return {}; }
      })();
      if (xhr.status >= 200 && xhr.status < 300) resolve(json);
      else reject(new Error(json.error || `Upload failed (${xhr.status})`));
    };
    xhr.onerror = () => {
      activeUploadXhr = null;
      reject(new Error("Network error while uploading APK."));
    };
    xhr.onabort = () => {
      activeUploadXhr = null;
      reject(new Error("Upload cancelled."));
    };
    if (cancelBtn) {
      cancelBtn.disabled = false;
      cancelBtn.onclick = () => xhr.abort();
    }
    xhr.send(file);
  });
}

async function verifyDirectApkUrlClient(url, expectedSizeBytes = 0) {
  const cleanUrl = String(url || "").trim();
  if (!cleanUrl) {
    throw new Error("Enter a direct HTTPS APK URL (Supabase Storage public URL or GitHub Release asset).");
  }
  if (cleanUrl.startsWith("gs://") || /firebasestorage\.googleapis\.com/i.test(cleanUrl)) {
    throw new Error("Firebase Storage URLs are disabled. Use Supabase Storage public URL or GitHub Release.");
  }
  if (!/^https?:\/\//i.test(cleanUrl)) {
    throw new Error("APK download URL must start with https://.");
  }
  const res = await apiRequest("/api/verify-apk-url", {
    method: "POST",
    body: { url: cleanUrl, expectedSizeBytes }
  });
  return res;
}

async function uploadApkToSupabaseStorage(file, { appId, versionCode, statusEl, pctEl, fillEl }) {
  const supa = publicConfig?.supabaseConfig;
  if (!supa?.url || !supa?.anonKey || !supa?.apkBucket) {
    return null;
  }
  const objectPath = `${sanitizeSegment(appId, "app")}/v${versionCode}/${sanitizeSegment(file.name, "release.apk")}`;
  const putUrl = `${supa.url}/storage/v1/object/${encodeURIComponent(supa.apkBucket)}/${objectPath}`;
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest();
    activeUploadXhr = xhr;
    xhr.open("PUT", putUrl, true);
    xhr.setRequestHeader("apikey", supa.anonKey);
    xhr.setRequestHeader("Authorization", `Bearer ${supa.anonKey}`);
    xhr.setRequestHeader("Content-Type", "application/vnd.android.package-archive");
    xhr.setRequestHeader("x-upsert", "true");
    xhr.upload.onprogress = (ev) => {
      if (!ev.lengthComputable) return;
      const pct = Math.round((ev.loaded / ev.total) * 100);
      if (statusEl) statusEl.textContent = `Uploading to Supabase Storage... ${formatBytes(ev.loaded)} / ${formatBytes(ev.total)}`;
      if (pctEl) pctEl.textContent = `${pct}%`;
      if (fillEl) fillEl.style.width = `${pct}%`;
    };
    xhr.onload = () => {
      activeUploadXhr = null;
      if (xhr.status >= 200 && xhr.status < 300) {
        resolve({
          publicUrl: `${supa.url}/storage/v1/object/public/${supa.apkBucket}/${objectPath}`,
          storagePath: objectPath
        });
      } else {
        reject(new Error(`Supabase upload failed (HTTP ${xhr.status}).`));
      }
    };
    xhr.onerror = () => {
      activeUploadXhr = null;
      reject(new Error("Network error uploading to Supabase Storage."));
    };
    xhr.send(file);
  });
}

async function handleDeveloperUploadSubmit(e) {
  e.preventDefault();
  const feedbackEl = $("dev-upload-feedback");
  const progressWrap = $("dev-upload-progress-wrap");
  const statusEl = $("dev-upload-status");
  const pctEl = $("dev-upload-pct");
  const fillEl = $("dev-upload-fill");
  const submitBtn = $("dev-submit-btn");
  const cancelBtn = $("dev-cancel-btn");
  const pauseBtn = $("dev-pause-btn");

  if (!currentUser || !sessionToken) {
    setNotice(feedbackEl, "Please sign in with Email/Password, Google, or Phone OTP before submitting apps.", "err");
    openAuthModal("email");
    return;
  }

  const name = ($("dev-app-name")?.value || "").trim();
  const packageName = ($("dev-pkg-name")?.value || "").trim();
  const categoryId = $("dev-category")?.value || "tools";
  const versionName = ($("dev-ver-name")?.value || "1.0.0").trim();
  const versionCode = parseInt($("dev-ver-code")?.value || "1", 10);
  const developerName = ($("dev-studio-name")?.value || "").trim() || currentUser.displayName || currentUser.email || "MoonAsk Developer";
  const privacyPolicyUrl = ($("dev-privacy-url")?.value || `${window.location.origin}/privacy.html`).trim();
  const supportEmail = ($("dev-support-email")?.value || currentUser.email || "").trim();
  const fullDesc = ($("dev-description")?.value || "").trim();
  let directApkUrl = ($("dev-apk-url")?.value || "").trim();
  const apkFile = $("dev-apk-file")?.files?.[0];
  const iconFile = $("dev-icon-file")?.files?.[0];

  if (!name || !packageName || !fullDesc) {
    setNotice(feedbackEl, "Please complete App Name, Package Name, and Description.", "err");
    return;
  }
  if (!directApkUrl && !apkFile) {
    setNotice(feedbackEl, "Provide a direct HTTPS APK URL (Supabase Storage or GitHub Release) or select a .apk file.", "err");
    return;
  }
  if (versionCode < 1 || Number.isNaN(versionCode)) {
    setNotice(feedbackEl, "Version code must be an integer >= 1.", "err");
    return;
  }

  submitBtn.disabled = true;
  if (pauseBtn) pauseBtn.classList.add("hidden");
  progressWrap?.classList.remove("hidden");

  try {
    let sha256Checksum = "";
    let fileSizeBytes = 0;
    const appId = `app_${sanitizeSegment(packageName.replace(/\./g, "_"), "moonask")}_${Date.now().toString(36)}`;
    const releaseId = `rel_v${versionCode}_${Date.now().toString(36)}`;

    if (apkFile) {
      if (!apkFile.name.toLowerCase().endsWith(".apk") || apkFile.size <= 1024) {
        throw new Error("Select a valid .apk file larger than 1 KB.");
      }
      statusEl.textContent = "Verifying APK ZIP header and SHA-256...";
      const isZip = await verifyZipMagicHeader(apkFile);
      if (!isZip) throw new Error("Invalid APK archive: missing Android ZIP (PK) header.");
      sha256Checksum = await computeFileSha256(apkFile);
      fileSizeBytes = apkFile.size;

      if (!directApkUrl) {
        const supaUpload = await uploadApkToSupabaseStorage(apkFile, {
          appId,
          versionCode,
          statusEl,
          pctEl,
          fillEl
        });
        if (supaUpload?.publicUrl) {
          directApkUrl = supaUpload.publicUrl;
          if ($("dev-apk-url")) $("dev-apk-url").value = directApkUrl;
        } else {
          throw new Error(
            "Supabase Storage is not configured. Host your APK on Supabase Storage or GitHub Releases and paste the direct HTTPS URL above (SHA-256 computed locally)."
          );
        }
      }
    }

    statusEl.textContent = "Verifying direct HTTPS APK URL (HEAD/GET)...";
    const probe = await verifyDirectApkUrlClient(directApkUrl, fileSizeBytes);
    if (!fileSizeBytes && probe.sizeBytes > 0) {
      fileSizeBytes = Number(probe.sizeBytes);
    }
    verifiedDevApkProbe = { url: directApkUrl, sizeBytes: fileSizeBytes, ok: true };

    let iconUrl = "";
    if (iconFile) {
      statusEl.textContent = "Uploading app icon...";
      const iconRes = await uploadBinaryWithProgress(
        "/api/uploads/icon",
        iconFile,
        {
          Authorization: `Bearer ${sessionToken}`,
          "Content-Type": iconFile.type || "image/png",
          "x-moonask-app-id": appId
        },
        { statusEl, pctEl, fillEl, cancelBtn }
      );
      iconUrl = iconRes.iconUrl || "";
    }

    const sizeMb = Number((fileSizeBytes / (1024 * 1024)).toFixed(2));
    statusEl.textContent = "Saving verified app metadata to Firestore...";
    const submitted = await apiRequest("/api/developer/apps", {
      method: "POST",
      authRequired: true,
      body: {
        app: {
          id: appId,
          name,
          packageName,
          categoryId,
          shortDesc: fullDesc.slice(0, 140),
          fullDesc,
          iconUrl,
          versionName,
          versionCode,
          sizeMb,
          fileSizeBytes,
          apkFileName: sanitizeSegment(apkFile?.name || `${packageName}_v${versionName}.apk`, `${packageName}.apk`),
          apkDownloadUrl: directApkUrl,
          apkUrl: directApkUrl,
          storageProvider: "Direct HTTPS",
          sha256Checksum,
          currentReleaseId: releaseId,
          developerName,
          privacyPolicyUrl,
          supportEmail
        },
        release: {
          id: releaseId,
          appId,
          packageName,
          versionName,
          versionCode,
          apkUrl: directApkUrl,
          fileSizeBytes,
          sizeMb,
          sha256: sha256Checksum,
          releaseNotes: fullDesc.slice(0, 500)
        }
      }
    });

    statusEl.textContent = "Verified & submitted!";
    pctEl.textContent = "100%";
    fillEl.style.width = "100%";
    setNotice(
      feedbackEl,
      isSuperAdminVerified
        ? `Published "${name}" (HTTP ${probe.statusCode}, ${formatBytes(fileSizeBytes)}) directly to MoonAsk Store.`
        : `Submitted "${submitted.app.name}" (HTTP ${probe.statusCode}, ${formatBytes(fileSizeBytes)}). Pending Super Admin approval.`,
      "ok"
    );
    $("dev-upload-form")?.reset();
    if ($("dev-apk-url-status")) $("dev-apk-url-status").textContent = "";
    await Promise.all([refreshDeveloperApps(), refreshDeveloperAnalytics(devAnalyticsRangeDays), refreshPublicCatalog()]);
  } catch (err) {
    statusEl.textContent = "Verification / submission blocked";
    setNotice(feedbackEl, err?.message || "APK URL verification failed.", "err");
  } finally {
    if (cancelBtn) cancelBtn.disabled = true;
    submitBtn.disabled = false;
  }
}

async function handleDeveloperReelSubmit(event) {
  event.preventDefault();
  const feedbackEl = $("dev-reel-feedback");
  const submitBtn = $("dev-reel-submit-btn");
  if (!currentUser?.uid) {
    setNotice(feedbackEl, "Sign in first to publish an App Preview Reel.", "err");
    openAuthModal("email");
    return;
  }
  if (!fbDb || !fbMods?.firestore) {
    setNotice(feedbackEl, "Firestore SDK is not ready yet.", "err");
    return;
  }
  const title = ($("dev-reel-title")?.value || "").trim();
  const videoUrl = ($("dev-reel-video-url")?.value || "").trim();
  const thumbnailUrl = ($("dev-reel-thumb-url")?.value || "").trim();
  const creatorName = ($("dev-reel-creator")?.value || currentUser.displayName || currentUser.email || "MoonAsk Creator").trim();
  const description = ($("dev-reel-desc")?.value || "").trim();
  const linkedAppId = ($("dev-reel-app-select")?.value || "").trim();
  const durationSec = Math.max(3, Math.min(120, Number($("dev-reel-duration")?.value || 30)));

  if (!title || !/^https?:\/\//i.test(videoUrl)) {
    setNotice(feedbackEl, "Enter a Reel title and a valid HTTPS video URL.", "err");
    return;
  }

  const allApps = [...myApps, ...getMergedPublishedApps()];
  const linkedApp = allApps.find((a) => a.id === linkedAppId);
  const reelId = `reel_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;

  submitBtn.disabled = true;
  setNotice(feedbackEl, "Publishing Reel to Firestore...", "ok");
  try {
    const { doc, setDoc } = fbMods.firestore;
    const now = Date.now();
    await setDoc(doc(fbDb, "reels", reelId), {
      id: reelId,
      creatorUid: currentUser.uid,
      creatorName,
      creatorAvatar: currentUser.photoURL || "",
      title,
      description,
      videoUrl,
      thumbnailUrl,
      linkedAppId,
      linkedAppName: linkedApp?.name || "",
      likesCount: 0,
      likedByUids: [],
      viewsCount: 0,
      durationSec,
      aspectRatio: "9:16",
      status: "PUBLISHED",
      isFeatured: false,
      uploadedAt: now,
      updatedAt: now
    });
    setNotice(feedbackEl, `Published "${title}" to Discover Reels!`, "ok");
    $("dev-reel-form")?.reset();
  } catch (err) {
    setNotice(feedbackEl, err?.message || "Failed to publish Reel to Firestore.", "err");
  } finally {
    submitBtn.disabled = false;
  }
}

// ============================================================
// Super Admin Actions
// ============================================================
async function handleAdminAppAction(action, appId) {
  const feedbackEl = $("admin-health-feedback");
  if (!isSuperAdminVerified) {
    setNotice(feedbackEl, "Super Admin authorization required.", "err");
    return;
  }
  const appObj = adminApps.find((a) => a.id === appId);
  if (!appObj) return;

  try {
    if (action === "feature") {
      await apiRequest(`/api/admin/apps/${encodeURIComponent(appId)}/feature`, {
        method: "POST",
        authRequired: true,
        body: { isFeatured: !Boolean(appObj.isFeatured) }
      });
    } else if (action === "special") {
      await apiRequest(`/api/admin/apps/${encodeURIComponent(appId)}/special`, {
        method: "POST",
        authRequired: true,
        body: {
          isAdminSpecial: !Boolean(appObj.isAdminSpecial),
          passcode: appObj.specialAccessPasscode || adminGlobalSpecialPasscode || "7996"
        }
      });
    } else if (action === "passcode") {
      const nextCode = prompt(`Enter numerical passcode for "${appObj.name}":`, appObj.specialAccessPasscode || adminGlobalSpecialPasscode || "7996");
      if (!nextCode || !nextCode.trim()) return;
      await apiRequest(`/api/admin/apps/${encodeURIComponent(appId)}/special`, {
        method: "POST",
        authRequired: true,
        body: { isAdminSpecial: true, passcode: nextCode.trim() }
      });
    } else if (action === "delete") {
      if (!confirm(`Permanently delete "${appObj.name}"?`)) return;
      await apiRequest(`/api/admin/apps/${encodeURIComponent(appId)}`, {
        method: "DELETE",
        authRequired: true
      });
    } else if (action === "publish") {
      await apiRequest(`/api/admin/apps/${encodeURIComponent(appId)}/status`, {
        method: "POST",
        authRequired: true,
        body: { status: "PUBLISHED", reason: "Approved by Super Admin" }
      });
    } else {
      const reason =
        action === "reject"
          ? prompt(`Enter rejection reason for "${appObj.name}":`, "Failed APK metadata or policy check.")
          : action === "suspend"
          ? prompt(`Enter suspension reason for "${appObj.name}":`, "Suspended by Super Admin moderation.")
          : "Unpublished by Super Admin";
      if (reason === null) return;
      await apiRequest(`/api/admin/apps/${encodeURIComponent(appId)}/status`, {
        method: "POST",
        authRequired: true,
        body: { status: action.toUpperCase(), reason }
      });
    }

    setNotice(feedbackEl, `Updated "${appObj.name}" (${action}).`, "ok");
    await refreshAdminDashboardData();
    await refreshPublicCatalog();
  } catch (err) {
    setNotice(feedbackEl, err?.message || `Admin ${action} failed.`, "err");
  }
}

// ============================================================
// Event Bindings & Bootstrap
// ============================================================
function bindEvents() {
  document.querySelectorAll(".topbar .pill-btn[data-view]").forEach((btn) => {
    btn.addEventListener("click", () => switchView(btn.dataset.view));
  });
  $("hero-upload-btn")?.addEventListener("click", () => {
    switchView("developer");
    if (!currentUser) openAuthModal("email");
  });
  $("hero-auth-btn")?.addEventListener("click", () => openAuthModal("email"));
  $("open-auth-btn")?.addEventListener("click", () => openAuthModal("email"));
  $("close-auth-btn")?.addEventListener("click", closeAuthModal);

  $("signout-btn")?.addEventListener("click", () => {
    fbMods?.auth?.signOut?.(fbAuth).catch(() => {});
    saveStoredToken("");
    currentUser = null;
    currentUserRole = "USER";
    isSuperAdminVerified = false;
    adminAccessDeniedReason = "";
    myApps = [];
    devAnalyticsData = null;
    updateAuthUI();
    renderDeveloperApps();
    renderDeveloperAnalytics();
  });

  document.querySelectorAll("#auth-modal [data-auth-tab]").forEach((btn) => {
    btn.addEventListener("click", () => switchAuthTab(btn.dataset.authTab));
  });

  $("search-input")?.addEventListener("input", (e) => {
    searchTerm = e.target.value || "";
    renderDiscover();
  });
  $("sort-select")?.addEventListener("change", (e) => {
    activeSort = e.target.value || "downloads";
    renderDiscover();
  });
  $("category-filters")?.addEventListener("click", (e) => {
    const btn = e.target.closest("[data-cat]");
    if (!btn) return;
    activeCategory = btn.dataset.cat;
    document.querySelectorAll("#category-filters .pill-btn").forEach((b) => {
      b.classList.toggle("active", b === btn);
    });
    renderDiscover();
  });
  document.querySelectorAll("[data-footer-view]").forEach((btn) => {
    btn.addEventListener("click", () => {
      switchView(btn.dataset.footerView);
      window.scrollTo({ top: 0, behavior: "smooth" });
    });
  });
  $("footer-install-btn")?.addEventListener("click", triggerPwaInstall);
  $("retry-store-connection-btn")?.addEventListener("click", refreshPublicCatalog);
  $("reels-refresh-btn")?.addEventListener("click", refreshFirestoreReels);
  $("reels-watch-all-btn")?.addEventListener("click", () => openReelModal());
  $("discover-reels-strip")?.addEventListener("click", (e) => {
    const muteBtn = e.target.closest("[data-reel-mute]");
    if (muteBtn) {
      e.stopPropagation();
      reelMutedByDefault = !reelMutedByDefault;
      renderDiscoverReels();
      return;
    }
    const appChip = e.target.closest("[data-reel-app]");
    if (appChip) {
      e.stopPropagation();
      const targetId = appChip.dataset.reelApp;
      if (targetId) openAppDetail(targetId);
      return;
    }
    const card = e.target.closest("[data-reel-open]");
    if (card) {
      openReelModal(card.dataset.reelOpen);
    }
  });
  $("close-reel-modal-btn")?.addEventListener("click", closeReelModal);
  $("reel-modal-prev-btn")?.addEventListener("click", () => {
    activeReelModalIndex -= 1;
    renderActiveReelModal();
  });
  $("reel-modal-next-btn")?.addEventListener("click", () => {
    activeReelModalIndex += 1;
    renderActiveReelModal();
  });
  $("reel-modal-like-btn")?.addEventListener("click", () => {
    const list = getFilteredDiscoverReels();
    const current = list[activeReelModalIndex];
    if (current) toggleWebReelLike(current.id);
  });
  $("reel-modal-open-app-btn")?.addEventListener("click", (e) => {
    const appId = e.currentTarget?.dataset?.linkedAppId;
    if (appId) {
      closeReelModal();
      openAppDetail(appId);
    }
  });
  $("reel-viewer-modal")?.addEventListener("click", (e) => {
    if (e.target === $("reel-viewer-modal")) closeReelModal();
  });

  $("email-signin-btn")?.addEventListener("click", async () => {
    const email = ($("auth-email")?.value || "").trim();
    const password = $("auth-password")?.value || "";
    const feedback = $("auth-feedback");
    if (!email || !password) {
      setNotice(feedback, "Enter both email and password.", "err");
      return;
    }
    try {
      setNotice(feedback, "Signing in...", "ok");
      const data = await apiRequest("/api/auth/login", {
        method: "POST",
        body: { email, password }
      });
      saveStoredToken(data.token);
      currentUser = data.user;
      currentUserRole = data.user?.role || "USER";
      closeAuthModal();
      await refreshDeveloperApps();
      if (isDesignatedSuperAdminEmail(currentUser?.email)) {
        await verifySuperAdminPermissions(false);
      }
      updateAuthUI();
      routeUserAfterLogin(currentUserRole);
    } catch (err) {
      setNotice(feedback, err?.message || "Email Sign-In failed.", "err");
    }
  });

  $("email-signup-btn")?.addEventListener("click", async () => {
    const email = ($("auth-email")?.value || "").trim();
    const password = $("auth-password")?.value || "";
    const displayName = ($("auth-display-name")?.value || "").trim();
    const feedback = $("auth-feedback");
    if (!email || password.length < 6) {
      setNotice(feedback, "Enter a valid email and a password of at least 6 characters.", "err");
      return;
    }
    try {
      setNotice(feedback, "Creating account...", "ok");
      const data = await apiRequest("/api/auth/register", {
        method: "POST",
        body: { email, password, displayName }
      });
      saveStoredToken(data.token);
      currentUser = data.user;
      currentUserRole = data.user?.role || "USER";
      setNotice(feedback, "Account created and signed in!", "ok");
      await refreshDeveloperApps();
      updateAuthUI();
      setTimeout(closeAuthModal, 700);
    } catch (err) {
      setNotice(feedback, err?.message || "Account creation failed.", "err");
    }
  });

  $("email-reset-btn")?.addEventListener("click", async () => {
    const email = ($("auth-email")?.value || "").trim();
    const feedback = $("auth-feedback");
    if (!email) {
      setNotice(feedback, "Enter your account email address first.", "err");
      return;
    }
    try {
      const data = await apiRequest("/api/auth/reset-password", {
        method: "POST",
        body: { email }
      });
      setNotice(feedback, data.message || `Password recovery sent for ${email}.`, "ok");
    } catch (err) {
      setNotice(feedback, err?.message || "Password reset failed.", "err");
    }
  });

  $("google-popup-btn")?.addEventListener("click", async () => {
    const feedback = $("auth-feedback");
    try {
      const nativePlugin = window.Capacitor?.Plugins?.FirebaseAuthentication;
      if (nativePlugin && typeof nativePlugin.signInWithGoogle === "function") {
        setNotice(feedback, "Opening native Google Sign-In...", "ok");
        const nativeRes = await nativePlugin.signInWithGoogle();
        const idToken = nativeRes?.credential?.idToken;
        if (!idToken) {
          throw new Error("Native Google Sign-In failed to return an ID token.");
        }
        if (fbAuth && fbMods?.auth) {
          const cred = await fbMods.auth.signInWithCredential(
            fbAuth,
            fbMods.auth.GoogleAuthProvider.credential(idToken)
          );
          await handleFirebaseGoogleUser(cred.user);
        } else {
          throw new Error("Firebase Web Auth not initialized for native ID token sign-in.");
        }
        return;
      }

      if (fbAuth && fbMods?.auth) {
        const provider = new fbMods.auth.GoogleAuthProvider();
        provider.setCustomParameters({ prompt: "select_account" });
        const isWebViewOrIframe =
          window.self !== window.top || /\bwv\b|Android.*Version\/[\d.]+/i.test(navigator.userAgent);
        if (isWebViewOrIframe) {
          setNotice(feedback, "Redirecting to Google Sign-In...", "ok");
          await fbMods.auth.signInWithRedirect(fbAuth, provider);
          return;
        }
        try {
          setNotice(feedback, "Opening Google Sign-In popup...", "ok");
          const cred = await fbMods.auth.signInWithPopup(fbAuth, provider);
          await handleFirebaseGoogleUser(cred.user);
          return;
        } catch (popupErr) {
          if (
            popupErr?.code === "auth/popup-blocked" ||
            popupErr?.code === "auth/operation-not-supported-in-this-environment" ||
            popupErr?.code === "auth/cancelled-popup-request"
          ) {
            setNotice(feedback, "Popup blocked — redirecting to Google Sign-In...", "ok");
            await fbMods.auth.signInWithRedirect(fbAuth, provider);
            return;
          }
          throw popupErr;
        }
      }

      // If Firebase Auth JS SDK wasn't reachable, reveal fallback message / input
      $("google-legacy-fallback")?.classList.remove("hidden");
      const email = ($("google-email-input")?.value || "").trim();
      const displayName = ($("google-name-input")?.value || "").trim();
      if (!email || !email.includes("@")) {
        setNotice(feedback, "Firebase Auth SDK is initializing or offline. Check connection or enter Google email.", "err");
        return;
      }
      setNotice(feedback, "Signing in with Google...", "ok");
      const data = await apiRequest("/api/auth/google", {
        method: "POST",
        body: { email, displayName }
      });
      saveStoredToken(data.token);
      currentUser = data.user;
      currentUserRole = data.user?.role || "USER";
      closeAuthModal();
      await Promise.all([refreshDeveloperApps(), refreshDeveloperAnalytics(devAnalyticsRangeDays)]);
      updateAuthUI();
      routeUserAfterLogin(currentUserRole);
    } catch (err) {
      setNotice(feedback, formatFirebaseAuthError(err), "err");
    }
  });

  $("send-otp-btn")?.addEventListener("click", async () => {
    const phoneNumber = ($("phone-number-input")?.value || "").trim();
    const feedback = $("auth-feedback");
    if (!phoneNumber.startsWith("+")) {
      setNotice(feedback, "Enter phone number in international E.164 format (e.g. +919876543210).", "err");
      return;
    }
    try {
      setNotice(feedback, "Sending SMS OTP...", "ok");
      const res = await apiRequest("/api/auth/otp/send", {
        method: "POST",
        body: { phoneNumber }
      });
      pendingOtpChallengeId = res.challengeId || "";
      const devHint = res.devOtpCode ? ` (Local test OTP: ${res.devOtpCode})` : "";
      setNotice(feedback, `OTP sent to ${phoneNumber}.${devHint}`, "ok");
    } catch (err) {
      setNotice(feedback, err?.message || "Phone OTP failed.", "err");
    }
  });

  $("verify-otp-btn")?.addEventListener("click", async () => {
    const code = ($("otp-code-input")?.value || "").trim();
    const feedback = $("auth-feedback");
    if (!pendingOtpChallengeId || code.length < 6) {
      setNotice(feedback, "Send an SMS OTP and enter the 6-digit code.", "err");
      return;
    }
    try {
      const res = await apiRequest("/api/auth/otp/verify", {
        method: "POST",
        body: { challengeId: pendingOtpChallengeId, code }
      });
      saveStoredToken(res.token);
      currentUser = res.user;
      currentUserRole = res.user?.role || "USER";
      closeAuthModal();
      await refreshDeveloperApps();
      updateAuthUI();
      routeUserAfterLogin(currentUserRole);
    } catch (err) {
      setNotice(feedback, err?.message || "OTP verification failed.", "err");
    }
  });

  $("dev-upload-form")?.addEventListener("submit", handleDeveloperUploadSubmit);
  $("dev-reel-form")?.addEventListener("submit", handleDeveloperReelSubmit);
  $("dev-apk-url")?.addEventListener("input", () => {
    verifiedDevApkProbe = { url: "", sizeBytes: 0, ok: false };
    if ($("dev-apk-url-status")) $("dev-apk-url-status").textContent = "";
  });
  $("dev-verify-apk-url-btn")?.addEventListener("click", async () => {
    const statusEl = $("dev-apk-url-status");
    const url = ($("dev-apk-url")?.value || "").trim();
    const apkFile = $("dev-apk-file")?.files?.[0];
    try {
      if (statusEl) {
        statusEl.style.color = "var(--muted)";
        statusEl.textContent = "Checking URL with HTTP HEAD/GET...";
      }
      const res = await verifyDirectApkUrlClient(url, apkFile?.size || 0);
      verifiedDevApkProbe = { url, sizeBytes: Number(res.sizeBytes || 0), ok: true };
      if (statusEl) {
        statusEl.style.color = "var(--emerald)";
        statusEl.textContent = `Verified HTTP ${res.statusCode} • ${formatBytes(res.sizeBytes)}`;
      }
    } catch (err) {
      verifiedDevApkProbe = { url: "", sizeBytes: 0, ok: false };
      if (statusEl) {
        statusEl.style.color = "var(--rose)";
        statusEl.textContent = `Blocked: ${err?.message || "URL unreachable"}`;
      }
    }
  });

  document.querySelectorAll("[data-dev-range]").forEach((btn) => {
    btn.addEventListener("click", () => {
      document.querySelectorAll("[data-dev-range]").forEach((b) => b.classList.remove("active"));
      btn.classList.add("active");
      refreshDeveloperAnalytics(parseInt(btn.dataset.devRange || "7", 10));
    });
  });

  $("check-store-updates-btn")?.addEventListener("click", () => {
    checkStoreSelfUpdate({ manual: true });
  });
  $("store-update-dismiss-btn")?.addEventListener("click", () => {
    const code = Number($("store-update-download-btn")?.dataset.versionCode || 0);
    if (code > 0) setDismissedStoreUpdateVersionCode(code);
    $("store-update-banner")?.classList.add("hidden");
  });
  $("store-update-download-btn")?.addEventListener("click", () => {
    const code = Number($("store-update-download-btn")?.dataset.versionCode || 0);
    if (code > 0) setDismissedStoreUpdateVersionCode(code);
    $("store-update-banner")?.classList.add("hidden");
  });

  document.addEventListener("click", async (e) => {
    const openBtn = e.target.closest("[data-open-app]");
    if (openBtn) {
      openAppDetail(openBtn.dataset.openApp);
      return;
    }
    const dlBtn = e.target.closest("[data-dl-app]");
    if (dlBtn) {
      const found = getMergedPublishedApps().find((a) => a.id === dlBtn.dataset.dlApp);
      if (found) triggerApkDownload(found);
      return;
    }
    const devDeleteBtn = e.target.closest("[data-dev-delete]");
    if (devDeleteBtn) {
      const id = devDeleteBtn.dataset.devDelete;
      const appObj = myApps.find((a) => a.id === id);
      if (!appObj || !confirm(`Delete "${appObj.name}" permanently?`)) return;
      try {
        await apiRequest(`/api/developer/apps/${encodeURIComponent(id)}`, { method: "DELETE", authRequired: true });
        await refreshDeveloperApps();
        await refreshPublicCatalog();
      } catch (err) {
        alert(err?.message || "Delete failed.");
      }
      return;
    }
    const adminTabBtn = e.target.closest("[data-admin-tab]");
    if (adminTabBtn) {
      switchAdminTab(adminTabBtn.dataset.adminTab);
      return;
    }
    const aiUndoBtn = e.target.closest("[data-ai-undo]");
    if (aiUndoBtn && isSuperAdminVerified) {
      callAiCloudFunction("undoAgentAction", { auditId: aiUndoBtn.dataset.aiUndo })
        .then(() => refreshAdminAiAgentData())
        .catch((err) => alert(err?.message || "Undo failed."));
      return;
    }
    const aiExecPlanBtn = e.target.closest("[data-ai-exec-tool]");
    if (aiExecPlanBtn && isSuperAdminVerified) {
      const toolName = aiExecPlanBtn.dataset.aiExecTool;
      const isDestructive = aiExecPlanBtn.dataset.destructive === "1";
      if (isDestructive && !window.confirm(`Confirm destructive AI Agent action '${toolName}'?`)) return;
      const params = JSON.parse(decodeURIComponent(aiExecPlanBtn.dataset.aiParams || "%7B%7D"));
      callAiCloudFunction("executeWhitelistedAgentTool", { toolName, actionParams: params })
        .then(() => refreshAdminAiAgentData())
        .catch((err) => alert(err?.message || "Tool execution failed."));
      return;
    }
    if (e.target.id === "admin-ai-save-btn" && isSuperAdminVerified) {
      const apiKey = $("admin-ai-key")?.value?.trim();
      callAiCloudFunction("saveAiAgentConfig", {
        provider: $("admin-ai-provider")?.value?.trim() || "Gemini",
        model: $("admin-ai-model")?.value?.trim() || "gemini-2.5-flash",
        apiKey: apiKey || undefined,
        autoModeEnabled: Boolean($("admin-ai-automode")?.checked)
      }).then((res) => {
        if ($("admin-ai-key")) $("admin-ai-key").value = "";
        setNotice($("admin-ai-key-feedback"), `Saved to admin_secrets/ai (${res?.config?.maskedApiKey || "updated"})`, "ok");
        return refreshAdminAiAgentData();
      }).catch((err) => setNotice($("admin-ai-key-feedback"), err?.message || "Save failed", "err"));
      return;
    }
    if (e.target.id === "admin-ai-test-btn" && isSuperAdminVerified) {
      callAiCloudFunction("testAiAgentKey", {})
        .then((res) => setNotice($("admin-ai-key-feedback"), `${res.message || "Connected"} (${res.latencyMs || 0}ms)`, "ok"))
        .catch((err) => setNotice($("admin-ai-key-feedback"), err?.message || "Key test failed", "err"));
      return;
    }
    if (e.target.id === "admin-ai-simulate-404-btn" && isSuperAdminVerified && fbDb && fbMods?.firestore) {
      const { addDoc, collection } = fbMods.firestore;
      addDoc(collection(fbDb, "error_logs"), {
        type: "update",
        httpStatus: 404,
        storagePath: "https://moonask.store/releases/broken-test.apk",
        versionCode: 99,
        deviceInfo: "Web Admin Diagnostic",
        userId: fbAuth?.currentUser?.uid || "admin",
        message: "HTTP 404 while downloading APK (Simulated Watchdog Test)",
        time: Date.now(),
        resolved: false
      }).then(() => refreshAdminAiAgentData()).catch(() => {});
      return;
    }
    if (e.target.id === "admin-ai-analyze-btn" && isSuperAdminVerified) {
      callAiCloudFunction("analyzeErrorLogsWithAi", { autoApplyLowRisk: Boolean($("admin-ai-automode")?.checked) })
        .then((res) => {
          const el = $("admin-ai-plans-list");
          if (el) {
            el.innerHTML = (res.plans || []).map((p) => {
              const destruct = p.requiresConfirmation || p.actionTool === "markBrokenOrRollback" || p.actionTool === "republishRelease" ? "1" : "0";
              return `<div class="app-card"><strong>${escapeHtml(p.problem)}</strong><div>Root cause: ${escapeHtml(p.rootCause)}</div><div>Action: ${escapeHtml(p.actionTool)} → ${escapeHtml(p.resultSummary)}</div><button type="button" class="btn btn-cyan" data-ai-exec-tool="${escapeHtml(p.actionTool)}" data-destructive="${destruct}" data-ai-params="${encodeURIComponent(JSON.stringify(p.actionParams || {}))}">${p.applied ? "Applied" : "Run Tool"}</button></div>`;
            }).join("") || "<p class='muted'>No plans generated.</p>";
          }
          return refreshAdminAiAgentData();
        }).catch((err) => alert(err?.message || "Analyze failed."));
      return;
    }
    if (e.target.id === "admin-ai-prompt-send" && isSuperAdminVerified) {
      const prompt = $("admin-ai-prompt-input")?.value?.trim();
      if (!prompt) return;
      callAiCloudFunction("runAiAgentPrompt", { prompt }).then((res) => {
        if ($("admin-ai-prompt-input")) $("admin-ai-prompt-input").value = "";
        if ($("admin-ai-prompt-result")) {
          $("admin-ai-prompt-result").innerHTML = `<div class="app-card"><strong>${escapeHtml(res.tag || "Result")}</strong><p>${escapeHtml(res.explanation || "")}</p>${res.copyablePrompt ? `<pre style="white-space:pre-wrap;">${escapeHtml(res.copyablePrompt)}</pre>` : ""}</div>`;
        }
        return refreshAdminAiAgentData();
      }).catch((err) => setNotice($("admin-ai-prompt-result"), err?.message || "Prompt failed", "err"));
      return;
    }
    const adminActionBtn = e.target.closest("[data-admin-action]");
    if (adminActionBtn) {
      handleAdminAppAction(adminActionBtn.dataset.adminAction, adminActionBtn.dataset.appId);
      return;
    }
    const devVerifyBtn = e.target.closest("[data-dev-verify]");
    if (devVerifyBtn && isSuperAdminVerified) {
      const uid = devVerifyBtn.dataset.devVerify;
      const nextVerified = devVerifyBtn.dataset.verified !== "1";
      await apiRequest(`/api/admin/developers/${encodeURIComponent(uid)}/verify`, {
        method: "POST",
        authRequired: true,
        body: { isVerified: nextVerified }
      }).catch(() => {});
      await refreshAdminDashboardData();
      return;
    }
    const blockBtn = e.target.closest("[data-user-toggle-block]");
    if (blockBtn && isSuperAdminVerified) {
      const uid = blockBtn.dataset.userToggleBlock;
      const nextBlocked = blockBtn.dataset.blocked !== "1";
      await apiRequest(`/api/admin/users/${encodeURIComponent(uid)}/block`, {
        method: "POST",
        authRequired: true,
        body: { blocked: nextBlocked }
      }).catch(() => {});
      await refreshAdminDashboardData();
      return;
    }
    const roleBtn = e.target.closest("[data-user-role]");
    if (roleBtn && isSuperAdminVerified) {
      const uid = roleBtn.dataset.userRole;
      const nextRole = roleBtn.dataset.nextRole;
      await apiRequest(`/api/admin/users/${encodeURIComponent(uid)}/role`, {
        method: "POST",
        authRequired: true,
        body: { role: nextRole }
      }).catch(() => {});
      await refreshAdminDashboardData();
      return;
    }
    const freeUploadBtn = e.target.closest("[data-user-free-upload]");
    if (freeUploadBtn && isSuperAdminVerified) {
      const uid = freeUploadBtn.dataset.userFreeUpload;
      const nextFree = freeUploadBtn.dataset.free !== "1";
      await apiRequest(`/api/admin/users/${encodeURIComponent(uid)}/free-upload`, {
        method: "POST",
        authRequired: true,
        body: { allowFreeUpload: nextFree }
      }).catch(() => {});
      await refreshAdminDashboardData();
      return;
    }
    const forceLogoutBtn = e.target.closest("[data-user-force-logout]");
    if (forceLogoutBtn && isSuperAdminVerified) {
      const uid = forceLogoutBtn.dataset.userForceLogout;
      await apiRequest(`/api/admin/users/${encodeURIComponent(uid)}/force-logout`, {
        method: "POST",
        authRequired: true,
        body: { reason: "Session terminated by Super Admin" }
      }).catch(() => {});
      await refreshAdminDashboardData();
      return;
    }
    const deleteUserBtn = e.target.closest("[data-user-delete]");
    if (deleteUserBtn && isSuperAdminVerified) {
      const uid = deleteUserBtn.dataset.userDelete;
      const email = deleteUserBtn.dataset.userEmail || uid;
      if (typeof window !== "undefined" && typeof window.confirm === "function") {
        const ok = window.confirm(`Permanently delete account '${email}'? This cannot be undone.`);
        if (!ok) return;
      }
      await apiRequest(`/api/admin/users/${encodeURIComponent(uid)}`, {
        method: "DELETE",
        authRequired: true
      }).catch(() => {});
      await refreshAdminDashboardData();
      return;
    }
    const reportBtn = e.target.closest("[data-report-action]");
    if (reportBtn && isSuperAdminVerified) {
      const repId = reportBtn.dataset.reportId;
      const status = reportBtn.dataset.reportAction;
      await apiRequest(`/api/admin/reports/${encodeURIComponent(repId)}/resolve`, {
        method: "POST",
        authRequired: true,
        body: { status }
      }).catch(() => {});
      await refreshAdminDashboardData();
      await refreshPublicCatalog();
      return;
    }
    const delReviewBtn = e.target.closest("[data-review-delete]");
    if (delReviewBtn && isSuperAdminVerified) {
      const revId = delReviewBtn.dataset.reviewDelete;
      await apiRequest(`/api/admin/reviews/${encodeURIComponent(revId)}`, {
        method: "DELETE",
        authRequired: true
      }).catch(() => {});
      await refreshAdminDashboardData();
    }
  });

  $("admin-apps-search")?.addEventListener("input", (e) => {
    adminAppsSearch = e.target.value || "";
    renderAdminApps();
  });
  $("admin-apps-filter")?.addEventListener("change", (e) => {
    adminAppsFilter = e.target.value || "ALL";
    renderAdminApps();
  });
  $("admin-users-search")?.addEventListener("input", (e) => {
    adminUsersSearch = e.target.value || "";
    renderAdminUsers();
  });
  $("admin-users-filter")?.addEventListener("change", (e) => {
    adminUsersFilter = e.target.value || "ALL";
    renderAdminUsers();
  });

  $("admin-special-passcode-btn")?.addEventListener("click", async () => {
    const feedback = $("admin-special-feedback");
    const nextCode = ($("admin-special-passcode-input")?.value || "").trim();
    if (nextCode.length < 4) {
      setNotice(feedback, "Passcode must be at least 4 characters.", "err");
      return;
    }
    try {
      await apiRequest("/api/admin/store-config/passcode", {
        method: "POST",
        authRequired: true,
        body: { passcode: nextCode }
      });
      $("admin-special-passcode-input").value = "";
      setNotice(feedback, `Global Special Passcode updated to "${nextCode}".`, "ok");
      await refreshAdminDashboardData();
    } catch (err) {
      setNotice(feedback, err?.message || "Failed to update passcode.", "err");
    }
  });

  $("admin-selfupdate-url")?.addEventListener("input", () => {
    verifiedSelfUpdateProbe = { url: "", sizeBytes: 0, ok: false };
  });

  $("admin-selfupdate-verify-btn")?.addEventListener("click", async () => {
    const feedback = $("admin-selfupdate-feedback");
    const apkUrl = ($("admin-selfupdate-url")?.value || "").trim();
    try {
      setNotice(feedback, "Checking APK URL (HTTP HEAD/GET)...", "ok");
      const res = await verifyDirectApkUrlClient(apkUrl, 0);
      verifiedSelfUpdateProbe = { url: apkUrl, sizeBytes: Number(res.sizeBytes || 0), ok: true };
      if ($("admin-selfupdate-size") && res.sizeBytes > 0) {
        $("admin-selfupdate-size").value = String(res.sizeBytes);
      }
      setNotice(feedback, `APK URL verified (HTTP ${res.statusCode}, ${formatBytes(res.sizeBytes)}).`, "ok");
    } catch (err) {
      verifiedSelfUpdateProbe = { url: "", sizeBytes: 0, ok: false };
      setNotice(feedback, `APK URL verification failed: ${err?.message || "unreachable"}`, "err");
    }
  });

  $("admin-selfupdate-publish-btn")?.addEventListener("click", async () => {
    const feedback = $("admin-selfupdate-feedback");
    const versionName = ($("admin-selfupdate-vname")?.value || "").trim();
    const versionCode = parseInt($("admin-selfupdate-vcode")?.value || "0", 10);
    const apkUrl = ($("admin-selfupdate-url")?.value || "").trim();
    let sizeBytes = parseInt($("admin-selfupdate-size")?.value || "0", 10) || 0;
    const sha256 = ($("admin-selfupdate-sha")?.value || "").trim();
    const releaseNotes = ($("admin-selfupdate-notes")?.value || "").trim();
    const isMandatory = Boolean($("admin-selfupdate-mandatory")?.checked);
    if (!versionName || !versionCode || !apkUrl) {
      setNotice(feedback, "Provide version name, integer version code, and direct HTTPS APK URL.", "err");
      return;
    }
    try {
      setNotice(feedback, "Verifying APK download URL before publishing...", "ok");
      const probe = await verifyDirectApkUrlClient(apkUrl, sizeBytes);
      if (probe.sizeBytes > 0) {
        sizeBytes = Number(probe.sizeBytes);
        if ($("admin-selfupdate-size")) $("admin-selfupdate-size").value = String(sizeBytes);
      }
      await apiRequest("/api/admin/store-config/self-update", {
        method: "POST",
        authRequired: true,
        body: {
          versionName,
          versionCode,
          apkUrl,
          sizeBytes,
          sha256,
          releaseNotes,
          isMandatory
        }
      });
      setNotice(feedback, `Published MoonAsk Store v${versionName} (#${versionCode}, ${formatBytes(sizeBytes)}) to storeUpdates/latest!`, "ok");
      await refreshAdminDashboardData();
    } catch (err) {
      setNotice(feedback, err?.message || "Self-update publish failed.", "err");
    }
  });

  $("admin-denied-home-btn")?.addEventListener("click", () => switchView("discover"));
  $("admin-denied-switch-btn")?.addEventListener("click", () => {
    saveStoredToken("");
    currentUser = null;
    isSuperAdminVerified = false;
    updateAuthUI();
    openAuthModal("email");
  });

  $("admin-email-login-btn")?.addEventListener("click", async () => {
    const email = ($("admin-email-input")?.value || "").trim();
    const password = $("admin-password-input")?.value || "";
    const feedback = $("admin-guard-feedback");
    if (!email || !password) {
      setNotice(feedback, "Enter authorized admin email and password.", "err");
      return;
    }
    if (!isDesignatedSuperAdminEmail(email)) {
      setNotice(feedback, `403 Access Denied: Admin login is restricted exclusively to ${SUPER_ADMIN_EMAILS.join(", ")}.`, "err");
      return;
    }
    try {
      setNotice(feedback, "Verifying administrator credentials...", "ok");
      const res = await apiRequest("/api/admin/login", {
        method: "POST",
        body: { email, password }
      });
      saveStoredToken(res.sessionToken);
      currentUser = {
        uid: res.uid,
        email: res.email,
        displayName: "MoonAsk Super Admin",
        role: res.role || "SUPER_ADMIN"
      };
      currentUserRole = res.role || "SUPER_ADMIN";
      await verifySuperAdminPermissions(true);
    } catch (err) {
      setNotice(feedback, err?.message || "Admin login failed.", "err");
    }
  });

  $("admin-reverify-btn")?.addEventListener("click", () => verifySuperAdminPermissions(true));
  $("admin-health-btn")?.addEventListener("click", async () => {
    const feedbackEl = $("admin-health-feedback");
    if (!isSuperAdminVerified) return;
    try {
      const health = await apiRequest("/api/health");
      setNotice(
        feedbackEl,
        `Backend: ${health.backend} | Status: OK | Super Admin: ${health.superAdminEmail}`,
        "ok"
      );
    } catch (err) {
      setNotice(feedbackEl, err?.message || "Diagnostics failed.", "err");
    }
  });

  $("install-pwa-btn")?.addEventListener("click", triggerPwaInstall);
  $("hero-install-btn")?.addEventListener("click", triggerPwaInstall);
  $("hero-download-store-apk-btn")?.addEventListener("click", () => {
    downloadMoonAskStoreApp($("hero-store-apk-feedback"));
  });
  $("close-pwa-modal-btn")?.addEventListener("click", closePwaInstallModal);
  $("pwa-trigger-install-btn")?.addEventListener("click", triggerPwaInstall);
  $("pwa-copy-url-btn")?.addEventListener("click", async () => {
    const url = `${window.location.origin}/`;
    try {
      await navigator.clipboard.writeText(url);
      setNotice($("pwa-install-feedback"), `Copied ${url} — paste in Chrome to install.`, "ok");
    } catch (_) {
      setNotice($("pwa-install-feedback"), url, "ok");
    }
  });

  $("hero-scan-qr-btn")?.addEventListener("click", openQrScannerModal);
  $("toolbar-scan-qr-btn")?.addEventListener("click", openQrScannerModal);
  $("close-qr-scanner-btn")?.addEventListener("click", closeQrScannerModal);
  $("qr-retry-camera-btn")?.addEventListener("click", () => {
    setNotice($("qr-scanner-feedback"), "", "ok");
    startQrCameraPreview();
  });
  $("qr-switch-camera-btn")?.addEventListener("click", () => {
    setNotice($("qr-scanner-feedback"), "", "ok");
    getOrCreateQrScannerInstance().switchCamera();
  });
  $("qr-torch-btn")?.addEventListener("click", () => {
    getOrCreateQrScannerInstance().toggleTorch();
  });
  $("qr-file-input")?.addEventListener("change", async (e) => {
    const file = e.target?.files?.[0];
    if (!file) return;
    try {
      setNotice($("qr-scanner-feedback"), "Scanning QR code from image...", "ok");
      const decoded = await getOrCreateQrScannerInstance().scanImageFile(file);
      if (!decoded) {
        setNotice($("qr-scanner-feedback"), "No QR code found in selected image. Try a clearer crop.", "err");
      }
    } catch (err) {
      setNotice($("qr-scanner-feedback"), `Unable to read QR image: ${err?.message || "decode error"}`, "err");
    } finally {
      e.target.value = "";
    }
  });
  $("qr-manual-form")?.addEventListener("submit", async (e) => {
    e.preventDefault();
    const raw = ($("qr-manual-input")?.value || "").trim();
    if (!raw) return;
    activeQrScanner?.stop();
    await handleScannedQrResult(raw);
  });

  $("auth-modal")?.addEventListener("click", (e) => {
    if (e.target === $("auth-modal")) closeAuthModal();
  });
  $("app-detail-modal")?.addEventListener("click", (e) => {
    if (e.target === $("app-detail-modal")) closeDetailModal();
  });
  $("pwa-install-modal")?.addEventListener("click", (e) => {
    if (e.target === $("pwa-install-modal")) closePwaInstallModal();
  });
  $("qr-scanner-modal")?.addEventListener("click", (e) => {
    if (e.target === $("qr-scanner-modal")) closeQrScannerModal();
  });
  document.addEventListener("keydown", (e) => {
    if (e.key === "Escape") {
      if ($("qr-scanner-modal")?.classList.contains("open")) {
        closeQrScannerModal();
      }
      if ($("reel-viewer-modal")?.classList.contains("open")) {
        closeReelModal();
      }
    }
  });
}

window.addEventListener("popstate", () => {
  switchView(resolveInitialViewFromUrl(), false);
});

window.addEventListener("beforeinstallprompt", (event) => {
  event.preventDefault();
  deferredInstallPrompt = event;
  updatePwaUiState();
});

window.addEventListener("appinstalled", () => {
  deferredInstallPrompt = null;
  updatePwaUiState();
  setNotice($("pwa-install-feedback"), "MoonAsk Store was installed to your Home screen!", "ok");
});

async function bootstrapMoonAskStore() {
  bindEvents();
  registerMoonAskServiceWorker();
  switchView(resolveInitialViewFromUrl(), false);
  await initFirebaseWebSdk();
  await Promise.all([refreshPublicCatalog(), restoreUserSession()]);
  checkStoreSelfUpdate({ manual: false });
}

bootstrapMoonAskStore();
