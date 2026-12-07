/**
 * Browser Camera QR Code Scanner & APK Payload Resolver for MoonAsk Store.
 * Uses navigator.mediaDevices.getUserMedia + native BarcodeDetector (Android Chrome)
 * with automatic jsQR fallback and safe URL/deep-link validation.
 */

const UNSAFE_SCHEME_REGEX = /^\s*(javascript|data|vbscript|file|blob):/i;
const KNOWN_MOONASK_HOSTS = new Set([
  "moonaskstore.com",
  "www.moonaskstore.com"
]);

export function describeCameraAccessError(err, isSecureContext = true) {
  if (!isSecureContext) {
    return "Live camera scanning requires HTTPS (or localhost). Use 'Scan QR Image' or paste the APK link below.";
  }
  const name = String(err?.name || "");
  const msg = String(err?.message || err || "");
  if (name === "NotAllowedError" || name === "PermissionDeniedError" || /permission/i.test(msg)) {
    return "Camera permission denied. Allow camera access in your browser Site Settings (lock icon -> Permissions -> Camera) and tap Retry Camera.";
  }
  if (name === "NotFoundError" || name === "DevicesNotFoundError" || /not found/i.test(msg)) {
    return "No camera found on this device. Use 'Scan QR Image' or paste the APK link below.";
  }
  if (name === "NotReadableError" || name === "TrackStartError") {
    return "Camera is busy or blocked by another app/tab. Close the other camera session and tap Retry Camera.";
  }
  if (name === "OverconstrainedError") {
    return "Requested rear camera mode is unavailable. Switching to default camera or try 'Scan QR Image'.";
  }
  return msg
    ? `Unable to start camera: ${msg}`
    : "Camera API is unavailable in this browser. Use 'Scan QR Image' or paste the APK link below.";
}

function isApkDownloadUrl(urlObj, currentHost = "") {
  const path = (urlObj.pathname || "").toLowerCase();
  const host = (urlObj.hostname || "").toLowerCase();
  if (path.endsWith(".apk")) return true;
  if (
    (host.endsWith(".supabase.co") ||
      KNOWN_MOONASK_HOSTS.has(host) ||
      (currentHost && host === currentHost)) &&
    (path.includes(".apk") || decodeURIComponent(path).toLowerCase().includes(".apk"))
  ) {
    return true;
  }
  return false;
}

function findMatchingApp(knownApps, { appId = "", packageName = "", downloadUrl = "" } = {}) {
  if (!Array.isArray(knownApps) || knownApps.length === 0) return null;
  if (downloadUrl) {
    const byUrl = knownApps.find((a) => a && a.apkDownloadUrl && a.apkDownloadUrl === downloadUrl);
    if (byUrl) return byUrl;
  }
  if (appId) {
    const byId = knownApps.find((a) => a && (a.id === appId || a.packageName === appId));
    if (byId) return byId;
  }
  if (packageName) {
    const byPkg = knownApps.find((a) => a && a.packageName === packageName);
    if (byPkg) return byPkg;
  }
  return null;
}

/**
 * Safely parses raw QR payload text into an actionable MoonAsk Store intent.
 */
export function parseScannedQrPayload(rawText, { currentOrigin = "", knownApps = [] } = {}) {
  const trimmed = String(rawText || "").trim();
  if (!trimmed) {
    return { ok: false, kind: "empty", error: "Scanned QR code is empty." };
  }
  if (UNSAFE_SCHEME_REGEX.test(trimmed)) {
    return {
      ok: false,
      kind: "unsafe",
      rawText: trimmed,
      error: "Blocked unsafe QR code scheme. Only HTTPS/MoonAsk Store links and app IDs are allowed."
    };
  }

  let currentHost = "";
  try {
    if (currentOrigin) currentHost = new URL(currentOrigin).hostname.toLowerCase();
  } catch (_) {}

  // 1. Custom deep link: moonaskstore://app/<id>
  if (/^moonaskstore:\/\//i.test(trimmed)) {
    try {
      const normalized = trimmed.replace(/^moonaskstore:\/\//i, "https://moonaskstore.com/");
      const parsed = new URL(normalized);
      const segments = parsed.pathname.split("/").filter(Boolean);
      let appId = parsed.searchParams.get("app") || "";
      if (!appId && parsed.hostname === "app" && segments[0]) {
        appId = segments[0];
      } else if (!appId && segments[0] === "app" && segments[1]) {
        appId = segments[1];
      }
      if (appId) {
        const app = findMatchingApp(knownApps, { appId });
        return {
          ok: true,
          kind: "app_detail",
          appId: app?.id || appId,
          app,
          rawText: trimmed
        };
      }
      return {
        ok: true,
        kind: "store_url",
        url: currentOrigin ? `${currentOrigin}/` : "https://moonaskstore.com/",
        rawText: trimmed
      };
    } catch (_) {
      return { ok: false, kind: "invalid", rawText: trimmed, error: "Invalid MoonAsk deep-link QR payload." };
    }
  }

  // 2. HTTP(S) URLs
  if (/^https?:\/\//i.test(trimmed)) {
    let parsed;
    try {
      parsed = new URL(trimmed);
    } catch (_) {
      return { ok: false, kind: "invalid", rawText: trimmed, error: "Scanned QR text is not a valid URL." };
    }

    const host = parsed.hostname.toLowerCase();
    const isLocalHttp = parsed.protocol === "http:" && (host === "localhost" || host === "127.0.0.1");
    if (parsed.protocol !== "https:" && !isLocalHttp) {
      return {
        ok: false,
        kind: "unsafe",
        rawText: trimmed,
        error: "Blocked insecure HTTP APK URL. Only HTTPS downloads are permitted."
      };
    }

    const queryApp = parsed.searchParams.get("app")?.trim() || "";
    const segments = parsed.pathname.split("/").filter(Boolean);
    const pathApp = segments[0] === "app" && segments[1] ? decodeURIComponent(segments[1]).trim() : "";
    const targetAppId = queryApp || pathApp;
    const isStoreOrigin =
      KNOWN_MOONASK_HOSTS.has(host) ||
      (currentHost && host === currentHost) ||
      host.endsWith(".run.app");

    if (targetAppId && isStoreOrigin) {
      const app = findMatchingApp(knownApps, { appId: targetAppId });
      return {
        ok: true,
        kind: "app_detail",
        appId: app?.id || targetAppId,
        app,
        url: parsed.toString(),
        rawText: trimmed
      };
    }

    const matchedByDownload = findMatchingApp(knownApps, { downloadUrl: parsed.toString() });
    if (matchedByDownload || isApkDownloadUrl(parsed, currentHost)) {
      return {
        ok: true,
        kind: "apk_download",
        appId: matchedByDownload?.id || null,
        app: matchedByDownload,
        downloadUrl: parsed.toString(),
        rawText: trimmed
      };
    }

    if (isStoreOrigin) {
      return {
        ok: true,
        kind: "store_url",
        url: parsed.toString(),
        rawText: trimmed
      };
    }

    return {
      ok: true,
      kind: "external_url",
      url: parsed.toString(),
      rawText: trimmed
    };
  }

  // 3. Direct app ID or Android package name (e.g. "app_com_studio_123" or "com.example.app")
  if (/^[a-zA-Z0-9._-]{3,140}$/.test(trimmed)) {
    const matched = findMatchingApp(knownApps, { appId: trimmed, packageName: trimmed });
    if (matched || trimmed.startsWith("app_") || trimmed.includes(".")) {
      return {
        ok: true,
        kind: "app_detail",
        appId: matched?.id || trimmed,
        app: matched,
        rawText: trimmed
      };
    }
  }

  return {
    ok: false,
    kind: "unsupported",
    rawText: trimmed,
    error: `Scanned text is not a MoonAsk app code or HTTPS APK link: "${trimmed.slice(0, 80)}"`
  };
}

let cachedJsQr = null;
async function loadJsQrDecoder() {
  if (cachedJsQr) return cachedJsQr;
  const mod = await import("https://cdn.jsdelivr.net/npm/jsqr@1.4.0/+esm");
  const fn = mod?.default || mod?.jsQR || mod;
  if (typeof fn !== "function") {
    throw new Error("jsQR decoder unavailable");
  }
  cachedJsQr = fn;
  return cachedJsQr;
}

async function createNativeQrDetector() {
  if (typeof window === "undefined" || typeof window.BarcodeDetector !== "function") {
    return null;
  }
  try {
    if (typeof window.BarcodeDetector.getSupportedFormats === "function") {
      const formats = await window.BarcodeDetector.getSupportedFormats();
      if (Array.isArray(formats) && !formats.includes("qr_code")) {
        return null;
      }
    }
    return new window.BarcodeDetector({ formats: ["qr_code"] });
  } catch (_) {
    return null;
  }
}

export function createQrCameraScanner({
  videoEl,
  canvasEl,
  onDetect,
  onStatus,
  onError,
  onCapabilities
} = {}) {
  let stream = null;
  let rafId = 0;
  let running = false;
  let facingMode = "environment";
  let torchEnabled = false;
  let detector = null;
  let jsQrFn = null;
  let lastScanAt = 0;

  function stopTracks() {
    if (rafId) {
      cancelAnimationFrame(rafId);
      rafId = 0;
    }
    if (stream) {
      try {
        stream.getTracks().forEach((t) => {
          try { t.stop(); } catch (_) {}
        });
      } catch (_) {}
      stream = null;
    }
    if (videoEl) {
      try {
        videoEl.pause();
        videoEl.srcObject = null;
      } catch (_) {}
    }
    torchEnabled = false;
    onCapabilities?.({ torchSupported: false, torchEnabled: false, facingMode });
  }

  function stop() {
    running = false;
    stopTracks();
  }

  async function ensureDecoderReady() {
    if (!detector) {
      detector = await createNativeQrDetector();
    }
    if (!detector && !jsQrFn) {
      try {
        jsQrFn = await loadJsQrDecoder();
      } catch (_) {
        jsQrFn = null;
      }
    }
  }

  async function decodeSource(source, width, height) {
    if (detector) {
      try {
        const codes = await detector.detect(source);
        const match = Array.isArray(codes) ? codes.find((c) => c?.rawValue) : null;
        if (match?.rawValue) return match.rawValue;
      } catch (_) {
        // Native detector failed on this frame/source; allow jsQR fallback
        detector = null;
      }
    }
    if (!jsQrFn) {
      try {
        jsQrFn = await loadJsQrDecoder();
      } catch (_) {
        return "";
      }
    }
    if (jsQrFn && canvasEl && width > 0 && height > 0) {
      const targetW = Math.min(width, 960);
      const targetH = Math.max(1, Math.round((height / width) * targetW));
      canvasEl.width = targetW;
      canvasEl.height = targetH;
      const ctx = canvasEl.getContext("2d", { willReadFrequently: true });
      if (!ctx) return "";
      ctx.drawImage(source, 0, 0, targetW, targetH);
      const imageData = ctx.getImageData(0, 0, targetW, targetH);
      const decoded = jsQrFn(imageData.data, targetW, targetH, { inversionAttempts: "dontInvert" });
      if (decoded?.data) return decoded.data;
    }
    return "";
  }

  function scheduleNextFrame() {
    if (!running) return;
    rafId = requestAnimationFrame(scanFrame);
  }

  async function scanFrame(ts) {
    if (!running || !videoEl) return;
    if (videoEl.readyState >= 2 && videoEl.videoWidth > 0 && ts - lastScanAt >= 120) {
      lastScanAt = ts;
      try {
        const text = await decodeSource(videoEl, videoEl.videoWidth, videoEl.videoHeight);
        if (text && running) {
          running = false;
          stopTracks();
          onStatus?.("QR code detected!");
          onDetect?.(text);
          return;
        }
      } catch (_) {}
    }
    scheduleNextFrame();
  }

  async function start() {
    stop();
    if (typeof navigator === "undefined" || !navigator.mediaDevices || typeof navigator.mediaDevices.getUserMedia !== "function") {
      onError?.(describeCameraAccessError(new Error("Camera API unsupported"), typeof window !== "undefined" ? window.isSecureContext : false));
      return false;
    }

    onStatus?.("Starting camera...");
    await ensureDecoderReady();

    try {
      try {
        stream = await navigator.mediaDevices.getUserMedia({
          video: {
            facingMode: { ideal: facingMode },
            width: { ideal: 1280 },
            height: { ideal: 720 }
          },
          audio: false
        });
      } catch (constraintErr) {
        if (constraintErr?.name === "OverconstrainedError") {
          stream = await navigator.mediaDevices.getUserMedia({ video: true, audio: false });
        } else {
          throw constraintErr;
        }
      }

      if (!videoEl) {
        stopTracks();
        return false;
      }

      videoEl.srcObject = stream;
      videoEl.setAttribute("playsinline", "true");
      await videoEl.play();

      const track = stream.getVideoTracks?.()[0];
      const caps = typeof track?.getCapabilities === "function" ? track.getCapabilities() : {};
      onCapabilities?.({
        torchSupported: Boolean(caps?.torch),
        torchEnabled: false,
        facingMode
      });

      running = true;
      onStatus?.(
        detector
          ? "Point camera at an APK or MoonAsk Store QR code"
          : "Point camera at a QR code (JS decoder active)"
      );
      scheduleNextFrame();
      return true;
    } catch (err) {
      stopTracks();
      onError?.(describeCameraAccessError(err, typeof window !== "undefined" ? window.isSecureContext : true));
      return false;
    }
  }

  async function switchCamera() {
    facingMode = facingMode === "environment" ? "user" : "environment";
    return start();
  }

  async function toggleTorch() {
    const track = stream?.getVideoTracks?.()[0];
    if (!track || typeof track.applyConstraints !== "function") return false;
    const caps = typeof track.getCapabilities === "function" ? track.getCapabilities() : {};
    if (!caps?.torch) return false;
    torchEnabled = !torchEnabled;
    try {
      await track.applyConstraints({ advanced: [{ torch: torchEnabled }] });
      onCapabilities?.({ torchSupported: true, torchEnabled, facingMode });
      return torchEnabled;
    } catch (_) {
      torchEnabled = false;
      onCapabilities?.({ torchSupported: true, torchEnabled: false, facingMode });
      return false;
    }
  }

  async function scanImageFile(file) {
    if (!file) return "";
    await ensureDecoderReady();
    const bitmap = await createImageBitmap(file);
    try {
      const decoded = await decodeSource(bitmap, bitmap.width, bitmap.height);
      if (decoded) {
        stop();
        onStatus?.("QR code detected from image!");
        onDetect?.(decoded);
      }
      return decoded;
    } finally {
      bitmap.close?.();
    }
  }

  return {
    start,
    stop,
    switchCamera,
    toggleTorch,
    scanImageFile
  };
}
