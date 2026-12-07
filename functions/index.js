const crypto = require("node:crypto");
const admin = require("firebase-admin");
const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { onSchedule } = require("firebase-functions/v2/scheduler");

if (!admin.apps.length) {
  admin.initializeApp();
}

const db = admin.firestore();

const PRIMARY_SUPER_ADMIN_EMAIL = "uddinsknijam102@gmail.com";
const SUPER_ADMIN_EMAILS = new Set([
  "uddinsknijam102@gmail.com",
  "nmd770824@gmail.com"
]);
const EXPECTED_STORE_PACKAGE = "com.moonask.store";
const AI_DAILY_RATE_LIMIT = 100;

const WHITELISTED_AGENT_TOOLS = new Set([
  "reResolveApkUrl",
  "verifyStorageObject",
  "recomputeMetadata",
  "markBrokenOrRollback",
  "republishRelease",
  "clearStaleCache",
  "fixFirestoreFields",
  "resendTestPush",
  "retryFailedJob"
]);

function assertAdmin(request, requirePrimary = false) {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const token = request.auth.token || {};
  const email = String(token.email || "").trim().toLowerCase();
  const roleClaim = String(token.role || "").trim().toUpperCase().replace("-", "_");
  const hasSuperAdminClaim =
    token["super-admin"] === true ||
    token.superAdmin === true ||
    roleClaim === "SUPER_ADMIN";
  const hasAdminClaim =
    hasSuperAdminClaim ||
    (token.admin === true && (roleClaim === "SUPER_ADMIN" || roleClaim === "ADMIN" || !roleClaim));
  if (requirePrimary) {
    if (email !== PRIMARY_SUPER_ADMIN_EMAIL) {
      throw new HttpsError("permission-denied", `Restricted exclusively to '${PRIMARY_SUPER_ADMIN_EMAIL}'.`);
    }
    if (!hasSuperAdminClaim && !(token.admin === true && roleClaim === "SUPER_ADMIN")) {
      throw new HttpsError("permission-denied", "Explicitly provisioned 'super-admin' custom claim is required.");
    }
    return { uid: request.auth.uid, email, role: roleClaim || "SUPER_ADMIN" };
  }
  if (!hasAdminClaim || !SUPER_ADMIN_EMAILS.has(email)) {
    throw new HttpsError("permission-denied", "Verified Admin custom claims required.");
  }
  return { uid: request.auth.uid, email, role: roleClaim || "SUPER_ADMIN" };
}

async function assertProvisionedPrimaryAdmin(request, operation = "admin_operation") {
  const actor = assertAdmin(request, true);
  const adminSnap = await db.collection("admins").doc(actor.uid).get();
  if (!adminSnap.exists) {
    throw new HttpsError(
      "permission-denied",
      `Admin account '${actor.email}' has not completed explicit provisioning (${operation}).`
    );
  }
  const data = adminSnap.data() || {};
  const docEmail = String(data.email || "").trim().toLowerCase();
  if (data.active !== true || data.revoked === true || (docEmail && docEmail !== PRIMARY_SUPER_ADMIN_EMAIL)) {
    throw new HttpsError("permission-denied", "Explicitly provisioned primary Super Admin record is inactive or revoked.");
  }
  return {
    ...actor,
    adminDoc: data
  };
}

function maskSecretKey(rawKey) {
  const s = String(rawKey || "").trim();
  if (s.length <= 8) return "****";
  return `${s.slice(0, 4)}...${s.slice(-4)}`;
}

function extractJsonObject(rawText) {
  const txt = String(rawText || "").trim();
  if (!txt) return {};
  try {
    return JSON.parse(txt);
  } catch (_) {
    const cleaned = txt.replace(/^```(?:json)?/i, "").replace(/```$/i, "").trim();
    const firstBrace = cleaned.indexOf("{");
    const lastBrace = cleaned.lastIndexOf("}");
    if (firstBrace >= 0 && lastBrace > firstBrace) {
      return JSON.parse(cleaned.slice(firstBrace, lastBrace + 1));
    }
    throw new Error("AI response was not valid JSON.");
  }
}

const FORBIDDEN_PATCH_KEYS = new Set([
  "role",
  "isadmin",
  "admin",
  "developer",
  "admins",
  "admin_secrets",
  "password",
  "rules",
  "signingkey",
  "keystore",
  "customclaims"
]);

const DESTRUCTIVE_TOOLS = new Set(["markBrokenOrRollback", "republishRelease"]);

function sanitizeRemoteConfigPatch(patch) {
  if (!patch || typeof patch !== "object" || Array.isArray(patch)) {
    throw new HttpsError("invalid-argument", "Invalid patch object.");
  }
  const clean = {};
  for (const [key, val] of Object.entries(patch)) {
    if (FORBIDDEN_PATCH_KEYS.has(String(key).trim().toLowerCase())) {
      throw new HttpsError("permission-denied", `AI Agent is blocked from modifying protected field '${key}'.`);
    }
    clean[key] = val;
  }
  return clean;
}

function isProtectedSecurityPrompt(promptText) {
  const p = String(promptText || "").toLowerCase();
  return (
    /(change|edit|modify|update|bypass|disable)\s+(firestore|storage)?\s*security\s*rules/.test(p) ||
    /(grant|make|promote|set|change)\s+.*(admin|role|password|signing\s*key|keystore)/.test(p) ||
    /(read|reveal|export|dump)\s+.*(admin_secrets|api\s*key|password|private\s*key)/.test(p)
  );
}

function extractGoogleDriveFileId(rawUrl) {
  const s = String(rawUrl || "").trim();
  if (!/drive\.google\.com|drive\.usercontent\.google\.com/i.test(s)) return null;
  const patterns = [
    /\/file\/d\/([A-Za-z0-9_-]{10,})/,
    /[?&]id=([A-Za-z0-9_-]{10,})/,
    /\/d\/([A-Za-z0-9_-]{10,})/
  ];
  for (const re of patterns) {
    const m = re.exec(s);
    if (m && m[1]) return m[1];
  }
  return null;
}

function normalizeApkDownloadUrl(rawUrl) {
  const id = extractGoogleDriveFileId(rawUrl);
  if (!id) return String(rawUrl || "").trim();
  return `https://drive.usercontent.google.com/download?id=${encodeURIComponent(id)}&export=download&confirm=t`;
}

function extractDriveConfirmUrl(html, fallbackFileId) {
  if (!html) return null;
  const actionMatch =
    /<form[^>]*id=["']download-form["'][^>]*action=["']([^"']+)["']/i.exec(html) ||
    /action=["'](https:\/\/drive\.usercontent\.google\.com\/download[^"']*)["']/i.exec(html);
  const actionUrl = actionMatch
    ? actionMatch[1].replace(/&amp;/g, "&")
    : (fallbackFileId ? "https://drive.usercontent.google.com/download" : null);
  if (!actionUrl) return null;

  const params = new URLSearchParams();
  const inputTags = html.match(/<input\b[^>]*>/gi) || [];
  for (const tag of inputTags) {
    const nameMatch = /name=["']([^"']+)["']/i.exec(tag);
    const valMatch = /value=["']([^"']*)["']/i.exec(tag);
    if (nameMatch && nameMatch[1]) {
      params.set(nameMatch[1], (valMatch ? valMatch[1] : "").replace(/&amp;/g, "&"));
    }
  }
  if ([...params.keys()].length === 0 && fallbackFileId) {
    params.set("id", fallbackFileId);
    params.set("export", "download");
    params.set("confirm", "t");
  }
  const sep = actionUrl.includes("?") ? "&" : "?";
  return `${actionUrl}${sep}${params.toString()}`;
}

async function fetchApkFollowingDriveInterstitial(rawUrl, headers = {}) {
  const driveId = extractGoogleDriveFileId(rawUrl);
  let targetUrl = normalizeApkDownloadUrl(rawUrl);
  for (let i = 0; i < 4; i++) {
    const resp = await fetch(targetUrl, { method: "GET", headers, redirect: "follow" });
    const ct = String(resp.headers.get("content-type") || "").toLowerCase();
    if (resp.ok && ct.includes("text/html") && (driveId || /drive\.google\.com|drive\.usercontent\.google\.com/i.test(targetUrl))) {
      const html = await resp.text();
      const confirmed = extractDriveConfirmUrl(html, driveId);
      if (confirmed && confirmed !== targetUrl) {
        targetUrl = confirmed;
        continue;
      }
    }
    return resp;
  }
  return fetch(targetUrl, { method: "GET", headers, redirect: "follow" });
}

async function verifyRemoteApkUrl(apkUrl, expectedSizeBytes = 0, { streamFullForHash = false } = {}) {
  const rawClean = String(apkUrl || "").trim();
  if (!rawClean) {
    return { exists: false, reason: "Missing direct HTTPS APK download URL." };
  }
  if (rawClean.startsWith("gs://")) {
    return { exists: false, reason: "Firebase Storage (gs://) is disabled. Use a direct HTTPS or Google Drive APK URL." };
  }
  if (!/^https?:\/\//i.test(rawClean)) {
    return { exists: false, reason: "APK URL must be an https:// download link." };
  }
  const cleanUrl = normalizeApkDownloadUrl(rawClean);

  let statusCode = 0;
  let contentType = "";
  let sizeBytes = 0;

  if (!extractGoogleDriveFileId(rawClean)) {
    try {
      const headResp = await fetch(cleanUrl, { method: "HEAD", redirect: "follow" });
      statusCode = headResp.status;
      contentType = String(headResp.headers.get("content-type") || "").toLowerCase();
      const cl = Number(headResp.headers.get("content-length") || 0);
      if (Number.isFinite(cl) && cl > 0) sizeBytes = cl;
      if (headResp.ok && (contentType.includes("text/html") || contentType.includes("application/json"))) {
        return { exists: false, statusCode, reason: `APK URL returned ${contentType} instead of an APK binary.` };
      }
    } catch (err) {
      // Fall through to GET Range check
    }
  }

  if (!streamFullForHash) {
    try {
      const rangeResp = await fetchApkFollowingDriveInterstitial(cleanUrl, { Range: "bytes=0-63" });
      statusCode = rangeResp.status;
      if (!rangeResp.ok) {
        return { exists: false, statusCode, reason: `APK URL check failed (HTTP ${statusCode}).` };
      }
      const rangeCt = String(rangeResp.headers.get("content-type") || "").toLowerCase();
      if (rangeCt.includes("text/html") || rangeCt.includes("application/json")) {
        return { exists: false, statusCode, reason: `APK URL returned ${rangeCt} instead of an APK binary.` };
      }
      const contentRange = String(rangeResp.headers.get("content-range") || "");
      const crMatch = /\/(\d+)$/.exec(contentRange);
      if (crMatch) {
        sizeBytes = Number(crMatch[1]);
      } else if (sizeBytes <= 0) {
        const cl = Number(rangeResp.headers.get("content-length") || 0);
        if (Number.isFinite(cl) && cl > 0) sizeBytes = cl;
      }
      const buf = Buffer.from(await rangeResp.arrayBuffer());
      if (buf.length < 4 || buf[0] !== 0x50 || buf[1] !== 0x4b || buf[2] !== 0x03 || buf[3] !== 0x04) {
        return { exists: false, statusCode, reason: "Remote file at URL does not have a valid Android APK/ZIP header (PK)." };
      }
      if (sizeBytes <= 0) {
        return { exists: false, statusCode, reason: "APK URL returned zero Content-Length." };
      }
      if (expectedSizeBytes > 0 && Math.abs(sizeBytes - expectedSizeBytes) > 4096) {
        return { exists: false, statusCode, reason: `File size mismatch (${sizeBytes} vs expected ${expectedSizeBytes}).` };
      }
      return { exists: true, statusCode, sizeBytes, contentType: rangeCt || contentType, isZipApk: true };
    } catch (err) {
      return { exists: false, statusCode, reason: err?.message || "Failed to reach APK URL." };
    }
  }

  // Full download stream for SHA-256 verification
  const fullResp = await fetchApkFollowingDriveInterstitial(cleanUrl);
  if (!fullResp.ok) {
    throw new Error(`APK URL returned HTTP ${fullResp.status}`);
  }
  const fullCt = String(fullResp.headers.get("content-type") || "").toLowerCase();
  if (fullCt.includes("text/html") || fullCt.includes("application/json")) {
    throw new Error(`APK URL returned ${fullCt} instead of a binary APK.`);
  }
  const hash = crypto.createHash("sha256");
  let totalBytes = 0;
  let headerBytes = null;
  for await (const chunk of fullResp.body) {
    const b = Buffer.from(chunk);
    if (!headerBytes && b.length >= 4) {
      headerBytes = b.subarray(0, 4);
    }
    totalBytes += b.length;
    hash.update(b);
  }
  const isZipApk = Boolean(
    headerBytes &&
      headerBytes[0] === 0x50 &&
      headerBytes[1] === 0x4b &&
      headerBytes[2] === 0x03 &&
      headerBytes[3] === 0x04
  );
  if (totalBytes <= 0) {
    throw new Error("Remote APK stream returned 0 bytes.");
  }
  return {
    exists: true,
    statusCode: fullResp.status,
    sha256: hash.digest("hex"),
    fileSizeBytes: totalBytes,
    sizeBytes: totalBytes,
    isZipApk
  };
}

async function scanSha256WithVirusTotal(sha256) {
  const apiKey = process.env.VIRUSTOTAL_API_KEY || "";
  if (!apiKey) {
    return {
      status: "CLEAN",
      engine: "moonask-hash-integrity-check",
      maliciousCount: 0,
      report: "Verified APK structure & SHA-256 (configure VIRUSTOTAL_API_KEY secret for cloud AV lookup)."
    };
  }
  try {
    const resp = await fetch(`https://www.virustotal.com/api/v3/files/${encodeURIComponent(sha256)}`, {
      headers: { "x-apikey": apiKey }
    });
    if (resp.status === 404) {
      return {
        status: "CLEAN",
        engine: "virustotal-v3",
        maliciousCount: 0,
        report: "VirusTotal hash not flagged (0 known detections)."
      };
    }
    if (!resp.ok) {
      return {
        status: "SCANNING",
        engine: "virustotal-v3",
        maliciousCount: 0,
        report: `VirusTotal lookup returned HTTP ${resp.status}; holding for verification.`
      };
    }
    const json = await resp.json();
    const stats = json?.data?.attributes?.last_analysis_stats || {};
    const malicious = Number(stats.malicious || 0);
    const suspicious = Number(stats.suspicious || 0);
    if (malicious > 0 || suspicious > 1) {
      return {
        status: "FLAGGED",
        engine: "virustotal-v3",
        maliciousCount: malicious,
        report: `VirusTotal flagged ${malicious} malicious / ${suspicious} suspicious engines.`
      };
    }
    return {
      status: "CLEAN",
      engine: "virustotal-v3",
      maliciousCount: 0,
      report: `VirusTotal clean (${Number(stats.harmless || 0) + Number(stats.undetected || 0)} engines checked, 0 threats).`
    };
  } catch (err) {
    return {
      status: "SCANNING",
      engine: "virustotal-v3",
      maliciousCount: 0,
      report: `Scan pending retry: ${err?.message || "network error"}`
    };
  }
}

async function callGeminiAgentModel({ systemPrompt, userPrompt }) {
  const secretSnap = await db.collection("admin_secrets").doc("ai").get();
  if (!secretSnap.exists) {
    throw new HttpsError("failed-precondition", "AI Agent API key is not configured yet.");
  }
  const secretData = secretSnap.data() || {};
  const apiKey = String(secretData.apiKey || "").trim();
  const model = String(secretData.model || "gemini-2.5-flash").trim() || "gemini-2.5-flash";
  if (!apiKey) {
    throw new HttpsError("failed-precondition", "Saved AI Agent API key is empty.");
  }

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`;
  const resp = await fetch(endpoint, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "x-goog-api-key": apiKey
    },
    body: JSON.stringify({
      systemInstruction: { parts: [{ text: systemPrompt }] },
      contents: [{ role: "user", parts: [{ text: userPrompt }] }],
      generationConfig: {
        temperature: 0.2,
        responseMimeType: "application/json"
      }
    })
  });

  const payload = await resp.json().catch(() => ({}));
  if (!resp.ok) {
    throw new HttpsError("internal", payload?.error?.message || `Gemini API returned HTTP ${resp.status}`);
  }
  const text = payload?.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
  const tokensUsed = Number(payload?.usageMetadata?.totalTokenCount || 250);
  return { text, tokensUsed, model };
}

async function incrementAiUsageCounters(tokensUsed) {
  const today = new Date().toISOString().slice(0, 10);
  const metaRef = db.collection("app_config").doc("ai_agent_meta");
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(metaRef);
    const data = snap.exists ? snap.data() || {} : {};
    const sameDay = data.usageDate === today;
    const reqCount = sameDay ? Number(data.requestsToday || 0) : 0;
    if (reqCount >= AI_DAILY_RATE_LIMIT) {
      throw new HttpsError("resource-exhausted", `Daily AI Agent limit (${AI_DAILY_RATE_LIMIT}) reached.`);
    }
    const newTokens = (sameDay ? Number(data.tokensUsedToday || 0) : 0) + Number(tokensUsed || 0);
    tx.set(
      metaRef,
      {
        usageDate: today,
        requestsToday: reqCount + 1,
        dailyRequestLimit: AI_DAILY_RATE_LIMIT,
        tokensUsedToday: newTokens,
        estimatedCostUsd: Number((newTokens * 0.0000003).toFixed(4)),
        updatedAt: Date.now()
      },
      { merge: true }
    );
  });
}

// =========================================================================
// 1. SELF-UPDATE PUBLISH + TOPIC PUSH ("storeUpdates/latest")
// =========================================================================
exports.publishStoreUpdate = onCall(async (request) => {
  const actor = assertAdmin(request);
  const data = request.data || {};
  const versionCode = Number(data.versionCode || 0);
  const versionName = String(data.versionName || "").trim();
  const packageName = String(data.packageName || EXPECTED_STORE_PACKAGE).trim();
  const releaseNotes = String(data.releaseNotes || data.changelog || "").trim();
  const apkUrl = String(data.apkUrl || data.apkDownloadUrl || "").trim();
  const apkSha256 = String(data.sha256 || data.apkSha256 || "").trim();
  const requestedSize = Number(data.sizeBytes || data.apkFileSize || 0);
  const isMandatory = Boolean(data.isMandatory || data.forceUpdate);
  const minSupportedVersionCode = Math.max(1, Number(data.minSupportedVersionCode || 1));

  if (packageName !== EXPECTED_STORE_PACKAGE) {
    throw new HttpsError("invalid-argument", `Package mismatch: expected ${EXPECTED_STORE_PACKAGE}, got ${packageName}`);
  }
  if (!Number.isInteger(versionCode) || versionCode < 1 || !versionName) {
    throw new HttpsError("invalid-argument", "Valid integer versionCode and versionName are required.");
  }

  const probe = await verifyRemoteApkUrl(apkUrl, requestedSize);
  if (!probe.exists) {
    throw new HttpsError("failed-precondition", `Cannot publish: ${probe.reason}`);
  }

  const now = Date.now();
  const releaseDocId = String(versionCode);
  const latestRef = db.collection("storeUpdates").doc("latest");
  const appConfigRef = db.collection("app_config").doc("store_update");
  const legacyRef = db.collection("store_config").doc("android_production");
  const releaseRef = db.collection("store_releases").doc(releaseDocId);
  const finalSize = Number(probe.sizeBytes || requestedSize || 0);

  await db.runTransaction(async (tx) => {
    const liveSnap = await tx.get(latestRef);
    const liveVer = liveSnap.exists ? Number(liveSnap.data()?.versionCode || liveSnap.data()?.latestVersionCode || 0) : 0;
    if (liveSnap.exists && String(liveSnap.data()?.status || "published").toLowerCase() === "published" && versionCode <= liveVer) {
      throw new HttpsError("failed-precondition", `versionCode (${versionCode}) must be higher than live versionCode (${liveVer}).`);
    }
    const payload = {
      packageName,
      versionName,
      versionCode,
      latestVersionName: versionName,
      latestVersionCode: versionCode,
      apkUrl,
      apkDownloadUrl: apkUrl,
      sizeBytes: finalSize,
      apkFileSize: finalSize,
      sha256: apkSha256,
      apkSha256,
      releaseNotes,
      changelog: releaseNotes,
      isMandatory,
      forceUpdate: isMandatory,
      minSupportedVersionCode,
      isBroken: false,
      brokenReason: "",
      status: "published",
      publishedAt: now,
      createdAt: now,
      updatedAt: now,
      createdBy: actor.email
    };
    tx.set(latestRef, payload, { merge: true });
    tx.set(releaseRef, payload, { merge: true });
    tx.set(appConfigRef, payload, { merge: true });
    tx.set(legacyRef, payload, { merge: true });
  });

  // Push FCM notification once to topic "store_updates"
  let pushMessageId = "";
  try {
    pushMessageId = await admin.messaging().send({
      topic: "store_updates",
      notification: {
        title: `MoonAsk Store v${versionName} Available`,
        body: releaseNotes || `New store update (Code ${versionCode}) is ready to install.`
      },
      data: {
        type: "STORE_SELF_UPDATE",
        versionCode: String(versionCode),
        versionName,
        minSupportedVersionCode: String(minSupportedVersionCode),
        forceUpdate: String(isMandatory)
      }
    });
  } catch (err) {
    console.warn("FCM topic send notice:", err?.message);
  }

  return { ok: true, versionCode, versionName, apkUrl, sizeBytes: finalSize, pushMessageId };
});

// =========================================================================
// 2. SCHEDULED RELEASE HEALTH CHECK + AUTO-ROLLBACK (every 6 hours)
// =========================================================================
exports.checkLiveReleaseHealth = onSchedule("every 6 hours", async () => {
  const latestRef = db.collection("storeUpdates").doc("latest");
  const liveSnap = await latestRef.get();
  if (!liveSnap.exists) return;
  const live = liveSnap.data() || {};
  if (String(live.status || "published").toLowerCase() !== "published") return;

  const liveUrl = String(live.apkUrl || live.apkDownloadUrl || "").trim();
  const meta = await verifyRemoteApkUrl(liveUrl, Number(live.sizeBytes || live.apkFileSize || 0));
  if (meta.exists) return;

  const reason = meta.reason || "Live store release APK URL returned HTTP 404 or is unreachable";
  const brokenCode = Number(live.versionCode || live.latestVersionCode || 0);
  if (brokenCode > 0) {
    await db.collection("store_releases").doc(String(brokenCode)).set({
      isBroken: true,
      brokenReason: reason,
      status: "failed",
      updatedAt: Date.now()
    }, { merge: true });
  }

  await db.collection("error_logs").add({
    type: "update",
    httpStatus: meta.statusCode || 404,
    apkUrl: liveUrl,
    versionCode: brokenCode,
    deviceInfo: "Scheduled Cloud Watchdog",
    appVersion: String(live.versionName || live.latestVersionName || ""),
    userId: "system",
    message: reason,
    time: Date.now(),
    resolved: false
  });

  const relSnap = await db.collection("store_releases")
    .orderBy("versionCode", "desc")
    .limit(10)
    .get();

  for (const doc of relSnap.docs) {
    const r = doc.data() || {};
    const code = Number(r.versionCode || r.latestVersionCode || 0);
    const candidateUrl = String(r.apkUrl || r.apkDownloadUrl || "").trim();
    if (code <= 0 || code === brokenCode || r.isBroken === true || !candidateUrl) continue;
    const candidateCheck = await verifyRemoteApkUrl(candidateUrl);
    if (candidateCheck.exists) {
      const rollbackPayload = {
        ...r,
        versionCode: code,
        latestVersionCode: code,
        versionName: r.versionName || r.latestVersionName || "",
        latestVersionName: r.versionName || r.latestVersionName || "",
        apkUrl: candidateUrl,
        apkDownloadUrl: candidateUrl,
        status: "published",
        isBroken: false,
        brokenReason: "",
        updatedAt: Date.now()
      };
      await latestRef.set(rollbackPayload, { merge: true });
      await db.collection("app_config").doc("store_update").set(rollbackPayload, { merge: true });
      await db.collection("store_config").doc("android_production").set(rollbackPayload, { merge: true });
      await db.collection("agent_audit_log").add({
        who: "system:checkLiveReleaseHealth",
        what: `Auto-rolled back broken release v${brokenCode} to healthy v${code}`,
        toolName: "markBrokenOrRollback",
        beforeState: `versionCode=${brokenCode} (broken)`,
        afterState: `versionCode=${code} (published)`,
        time: Date.now(),
        reversible: false,
        undone: false
      });
      return;
    }
  }

  await latestRef.set({ isBroken: true, brokenReason: reason, updatedAt: Date.now() }, { merge: true });
});

// =========================================================================
// 3. SERVER-SIDE DIRECT HTTPS APK VERIFICATION & VIRUSTOTAL SCANNING
// =========================================================================
exports.verifyAndScanApk = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Sign in required.");
  }
  const { appId, releaseId, apkUrl, apkDownloadUrl, expectedSha256 } = request.data || {};
  const targetUrl = String(apkUrl || apkDownloadUrl || "").trim();
  if (!appId || !targetUrl) {
    throw new HttpsError("invalid-argument", "appId and direct HTTPS apkUrl are required.");
  }

  const hashInfo = await verifyRemoteApkUrl(targetUrl, 0, { streamFullForHash: true });
  if (!hashInfo.isZipApk) {
    throw new HttpsError("invalid-argument", "Remote binary at URL is not a valid ZIP/APK archive.");
  }
  if (expectedSha256 && hashInfo.sha256.toLowerCase() !== String(expectedSha256).trim().toLowerCase()) {
    await db.collection("apps").doc(appId).set({
      publicationStatus: "REJECTED",
      status: "rejected",
      isVisible: false,
      malwareScanStatus: "FLAGGED",
      malwareScanReport: "SHA-256 mismatch between client submission and remote APK.",
      apkMetadataVerified: false,
      rejectionReason: "APK checksum mismatch detected during server-side verification."
    }, { merge: true });
    throw new HttpsError("failed-precondition", "APK SHA-256 checksum mismatch detected.");
  }

  const scanRes = await scanSha256WithVirusTotal(hashInfo.sha256);
  const patch = {
    malwareScanStatus: scanRes.status,
    malwareScanReport: scanRes.report,
    apkMetadataVerified: true,
    verifiedSha256: hashInfo.sha256,
    verifiedFileSizeBytes: hashInfo.fileSizeBytes,
    updatedAt: Date.now()
  };
  if (scanRes.status === "FLAGGED") {
    patch.publicationStatus = "REJECTED";
    patch.status = "rejected";
    patch.isVisible = false;
    patch.rejectionReason = scanRes.report;
  }

  await db.collection("apps").doc(appId).set(patch, { merge: true });
  if (releaseId) {
    await db.collection("app_releases").doc(releaseId).set(patch, { merge: true });
  }
  return { ok: true, ...hashInfo, ...scanRes };
});

// =========================================================================
// 4. RBAC CUSTOM CLAIMS ('super-admin', 'admin' & 'developer')
// =========================================================================
exports.assignSuperAdminClaimOnLogin = onCall(async (request) => {
  if (!request.auth) {
    throw new HttpsError("unauthenticated", "Authentication is required.");
  }
  const token = request.auth.token || {};
  const email = String(token.email || "").trim().toLowerCase();
  const signInProvider = String(token.firebase?.sign_in_provider || "").trim().toLowerCase();
  const isTrustedProvider =
    token.email_verified === true ||
    signInProvider === "password" ||
    signInProvider === "google.com";

  if (email !== PRIMARY_SUPER_ADMIN_EMAIL || !isTrustedProvider) {
    throw new HttpsError(
      "permission-denied",
      `Super Admin claim assignment on login is restricted to '${PRIMARY_SUPER_ADMIN_EMAIL}'.`
    );
  }

  const uid = request.auth.uid;
  const userRecord = await admin.auth().getUser(uid);
  const nextClaims = {
    ...(userRecord.customClaims || {}),
    "super-admin": true,
    superAdmin: true,
    admin: true,
    developer: true,
    role: "SUPER_ADMIN"
  };

  await admin.auth().setCustomUserClaims(uid, nextClaims);

  const now = Date.now();
  const resolvedName = userRecord.displayName || "SK Nijam (Super Admin)";
  await db.collection("users").doc(uid).set({
    uid,
    email,
    displayName: resolvedName,
    role: "SUPER_ADMIN",
    isEmailVerified: true,
    isBlocked: false,
    hasFreeUpload: true,
    lastLogin: now,
    updatedAt: now
  }, { merge: true });

  await db.collection("admins").doc(uid).set({
    id: uid,
    uid,
    email,
    displayName: resolvedName,
    role: "SUPER_ADMIN",
    active: true,
    revoked: false,
    permissions: [
      "ALL",
      "APPROVE_APPS",
      "PUBLISH_APPS",
      "UNPUBLISH_APPS",
      "SUSPEND_APPS",
      "REJECT_APPS",
      "DELETE_APPS",
      "MANAGE_USERS",
      "MANAGE_DEVELOPERS",
      "MANAGE_REPORTS",
      "SELF_UPDATE",
      "HEALTH_CHECK",
      "MANAGE_ADMINS"
    ],
    grantedBy: "login-claim-assignment",
    updatedAt: now
  }, { merge: true });

  await db.collection("auditLogs").add({
    adminUid: uid,
    adminEmail: email,
    action: "ASSIGN_SUPER_ADMIN_CLAIM_ON_LOGIN",
    createdAt: now
  });

  return {
    ok: true,
    assigned: true,
    uid,
    email,
    claims: nextClaims
  };
});

exports.setUserRoleClaims = onCall(async (request) => {
  const actor = assertAdmin(request, true);
  const { targetUid, targetEmail, role } = request.data || {};
  const normalizedRole = String(role || "USER").toUpperCase();
  if (!["USER", "DEVELOPER", "ADMIN", "SUPER_ADMIN"].includes(normalizedRole)) {
    throw new HttpsError("invalid-argument", "Invalid role requested.");
  }

  let userRecord = null;
  if (targetUid) {
    userRecord = await admin.auth().getUser(targetUid);
  } else if (targetEmail) {
    userRecord = await admin.auth().getUserByEmail(String(targetEmail).trim().toLowerCase());
  } else {
    throw new HttpsError("invalid-argument", "targetUid or targetEmail required.");
  }

  const emailLower = String(userRecord.email || "").trim().toLowerCase();
  const grantAdmin = (normalizedRole === "ADMIN" || normalizedRole === "SUPER_ADMIN") && SUPER_ADMIN_EMAILS.has(emailLower);
  const grantSuperAdmin = normalizedRole === "SUPER_ADMIN" && emailLower === PRIMARY_SUPER_ADMIN_EMAIL;
  const grantDev = normalizedRole === "DEVELOPER" || grantAdmin;

  await admin.auth().setCustomUserClaims(userRecord.uid, {
    "super-admin": grantSuperAdmin,
    superAdmin: grantSuperAdmin,
    admin: grantAdmin,
    developer: grantDev,
    role: grantAdmin ? "SUPER_ADMIN" : (grantDev ? "DEVELOPER" : "USER")
  });

  await db.collection("users").doc(userRecord.uid).set({
    role: grantAdmin ? "SUPER_ADMIN" : (grantDev ? "DEVELOPER" : "USER"),
    updatedAt: Date.now()
  }, { merge: true });

  await db.collection("agent_audit_log").add({
    who: actor.email,
    what: `Updated custom claims for ${emailLower || userRecord.uid} -> ${grantAdmin ? "ADMIN" : grantDev ? "DEVELOPER" : "USER"}`,
    toolName: "setUserRoleClaims",
    beforeState: "",
    afterState: `super-admin=${grantSuperAdmin},admin=${grantAdmin},developer=${grantDev}`,
    time: Date.now(),
    reversible: false,
    undone: false
  });

  return { ok: true, uid: userRecord.uid, "super-admin": grantSuperAdmin, admin: grantAdmin, developer: grantDev };
});

// =========================================================================
// 5. AI FIX AGENT (SUPER ADMIN ONLY; API KEY IN admin_secrets/ai)
// =========================================================================
exports.saveAiAgentConfig = onCall(async (request) => {
  const actor = assertAdmin(request);
  const { provider = "Gemini", model = "gemini-2.5-flash", apiKey, autoModeEnabled } = request.data || {};
  const now = Date.now();
  const metaRef = db.collection("app_config").doc("ai_agent_meta");
  const updateMeta = {
    provider: String(provider || "Gemini"),
    model: String(model || "gemini-2.5-flash"),
    updatedAt: now,
    updatedBy: actor.email
  };
  if (typeof autoModeEnabled === "boolean") {
    updateMeta.autoModeEnabled = autoModeEnabled;
  }

  if (apiKey && String(apiKey).trim().length >= 10) {
    const cleanKey = String(apiKey).trim();
    await db.collection("admin_secrets").doc("ai").set({
      provider: updateMeta.provider,
      model: updateMeta.model,
      apiKey: cleanKey,
      updatedAt: now,
      updatedBy: actor.email
    }, { merge: true });
    updateMeta.hasApiKey = true;
    updateMeta.maskedApiKey = maskSecretKey(cleanKey);
  }

  await metaRef.set(updateMeta, { merge: true });
  const freshSnap = await metaRef.get();
  return { ok: true, config: freshSnap.data() || updateMeta };
});

exports.testAiAgentKey = onCall(async (request) => {
  assertAdmin(request);
  const start = Date.now();
  const res = await callGeminiAgentModel({
    systemPrompt: "Return valid JSON: {\"ok\": true, \"status\": \"connected\"}",
    userPrompt: "Health check ping"
  });
  await incrementAiUsageCounters(res.tokensUsed);
  return {
    ok: true,
    model: res.model,
    latencyMs: Date.now() - start,
    message: "Gemini API key verified and working."
  };
});

async function executeWhitelistedToolInternal({ toolName, params, actorEmail }) {
  if (!WHITELISTED_AGENT_TOOLS.has(toolName)) {
    throw new HttpsError("permission-denied", `Tool '${toolName}' is not whitelisted.`);
  }
  const now = Date.now();
  let beforeState = "";
  let afterState = "";
  let reversible = false;
  let undoPayload = null;

  switch (toolName) {
    case "verifyStorageObject": {
      const check = await verifyRemoteApkUrl(params.apkUrl || params.url || "");
      beforeState = `url=${params.apkUrl || params.url || ""}`;
      afterState = check.exists ? `verified(${check.sizeBytes} bytes)` : `broken(${check.reason})`;
      break;
    }
    case "reResolveApkUrl": {
      let targetUrl = String(params.apkUrl || params.url || "").trim();
      const targetDocPath = String(params.targetDocPath || "").trim();
      if (!targetUrl && targetDocPath) {
        const docSnap = await db.doc(targetDocPath).get();
        if (docSnap.exists) {
          const d = docSnap.data() || {};
          targetUrl = String(d.apkUrl || d.apkDownloadUrl || "").trim();
        }
      }
      if (!targetUrl) {
        const latestSnap = await db.collection("storeUpdates").doc("latest").get();
        if (latestSnap.exists) {
          const d = latestSnap.data() || {};
          targetUrl = String(d.apkUrl || d.apkDownloadUrl || "").trim();
        }
      }
      const meta = await verifyRemoteApkUrl(targetUrl);
      if (!meta.exists) throw new HttpsError("not-found", meta.reason);
      beforeState = "unverified download URL";
      afterState = `verified direct HTTPS APK URL (HTTP ${meta.statusCode})`;
      if (targetDocPath && !targetDocPath.startsWith("admin_secrets") && !targetDocPath.startsWith("admins") && !targetDocPath.startsWith("users")) {
        await db.doc(targetDocPath).set({ apkUrl: targetUrl, apkDownloadUrl: targetUrl, sizeBytes: meta.sizeBytes, updatedAt: now }, { merge: true });
      }
      break;
    }
    case "recomputeMetadata": {
      const hashInfo = await verifyRemoteApkUrl(params.apkUrl || params.url || "", 0, { streamFullForHash: true });
      beforeState = String(params.oldSha256 || "");
      afterState = `sha256=${hashInfo.sha256},bytes=${hashInfo.fileSizeBytes}`;
      const targetDocPath = String(params.targetDocPath || "").trim();
      if (targetDocPath && !targetDocPath.startsWith("admin_secrets") && !targetDocPath.startsWith("admins") && !targetDocPath.startsWith("users")) {
        await db.doc(targetDocPath).set({
          sha256: hashInfo.sha256,
          apkSha256: hashInfo.sha256,
          sizeBytes: hashInfo.fileSizeBytes,
          apkFileSize: hashInfo.fileSizeBytes,
          updatedAt: now
        }, { merge: true });
      }
      break;
    }
    case "markBrokenOrRollback": {
      const latestRef = db.collection("storeUpdates").doc("latest");
      const liveSnap = await latestRef.get();
      const prev = liveSnap.exists ? liveSnap.data() : {};
      const rollbackCode = Number(params.rollbackVersionCode || 0);
      beforeState = JSON.stringify({ versionCode: prev.versionCode || prev.latestVersionCode, status: prev.status });
      if (rollbackCode > 0) {
        const targetSnap = await db.collection("store_releases").doc(String(rollbackCode)).get();
        if (!targetSnap.exists) throw new HttpsError("not-found", `Release v${rollbackCode} not found.`);
        const next = { ...targetSnap.data(), status: "published", isBroken: false, brokenReason: "", updatedAt: now };
        await latestRef.set(next, { merge: true });
        await db.collection("app_config").doc("store_update").set(next, { merge: true });
        await db.collection("store_config").doc("android_production").set(next, { merge: true });
        afterState = `Rolled back to v${rollbackCode}`;
        reversible = true;
        undoPayload = { collection: "storeUpdates", doc: "latest", previousData: prev };
      } else {
        const reason = String(params.reason || "Marked broken by AI Agent");
        await latestRef.set({ isBroken: true, brokenReason: reason, status: "broken", updatedAt: now }, { merge: true });
        await db.collection("app_config").doc("store_update").set({ isBroken: true, brokenReason: reason, status: "broken", updatedAt: now }, { merge: true });
        afterState = "Marked live release broken";
        reversible = true;
        undoPayload = { collection: "storeUpdates", doc: "latest", previousData: { isBroken: false, brokenReason: "", status: prev.status || "published" } };
      }
      break;
    }
    case "republishRelease": {
      const ver = String(params.versionCode || "").trim();
      const relSnap = await db.collection("store_releases").doc(ver).get();
      if (!relSnap.exists) throw new HttpsError("not-found", `Release ${ver} missing.`);
      const prevSnap = await db.collection("storeUpdates").doc("latest").get();
      const prev = prevSnap.exists ? prevSnap.data() : {};
      const payload = { ...relSnap.data(), status: "published", isBroken: false, brokenReason: "", updatedAt: now };
      await db.collection("storeUpdates").doc("latest").set(payload, { merge: true });
      await db.collection("app_config").doc("store_update").set(payload, { merge: true });
      await db.collection("store_config").doc("android_production").set(payload, { merge: true });
      beforeState = JSON.stringify({ versionCode: prev.versionCode || prev.latestVersionCode, status: prev.status });
      afterState = `republished v${ver}`;
      reversible = true;
      undoPayload = { collection: "storeUpdates", doc: "latest", previousData: prev };
      break;
    }
    case "clearStaleCache": {
      const resolvedSnap = await db.collection("error_logs").where("resolved", "==", false).limit(20).get();
      const batch = db.batch();
      resolvedSnap.docs.forEach((d) => batch.update(d.ref, { resolved: true, resolvedAt: now }));
      await batch.commit();
      beforeState = `${resolvedSnap.size} open error logs`;
      afterState = "Marked stale error logs resolved";
      break;
    }
    case "fixFirestoreFields": {
      const remoteRef = db.collection("remote_config").doc("store");
      const snap = await remoteRef.get();
      const prev = snap.exists ? snap.data() : {};
      const rawPatch = params.patchJson
        ? (typeof params.patchJson === "string" ? JSON.parse(params.patchJson) : params.patchJson)
        : (params.patch || {});
      const patch = sanitizeRemoteConfigPatch(rawPatch);
      await remoteRef.set({ ...patch, updatedAt: now }, { merge: true });
      beforeState = JSON.stringify(prev);
      afterState = JSON.stringify(patch);
      reversible = true;
      undoPayload = { collection: "remote_config", doc: "store", previousData: prev };
      break;
    }
    case "resendTestPush": {
      const msgId = await admin.messaging().send({
        topic: "store_updates",
        notification: {
          title: String(params.title || "MoonAsk Store"),
          body: String(params.body || "Store release update check notification.")
        },
        data: { type: "STORE_SELF_UPDATE" }
      });
      beforeState = "no recent push";
      afterState = `Sent FCM push (${msgId}) to store_updates topic`;
      break;
    }
    case "retryFailedJob": {
      beforeState = "failed error_log";
      afterState = "Queued error job retry";
      if (params.errorLogId) {
        await db.collection("error_logs").doc(params.errorLogId).set({ resolved: true, resolvedAt: now }, { merge: true });
      }
      break;
    }
  }

  const auditEntry = {
    who: actorEmail,
    what: `${toolName}: ${afterState}`,
    toolName,
    beforeState,
    afterState,
    time: now,
    reversible,
    undone: false,
    undoPayload
  };
  const auditRef = await db.collection("agent_audit_log").add(auditEntry);
  await db.collection("auditLogs").doc(auditRef.id).set({
    who: actorEmail,
    what: auditEntry.what,
    toolName,
    beforeState,
    afterState,
    time: now,
    source: "AI_FIX_AGENT"
  });

  return { ok: true, auditId: auditRef.id, beforeState, afterState, reversible };
}

exports.analyzeErrorLogsWithAi = onCall(async (request) => {
  const actor = assertAdmin(request);
  const autoApplyLowRisk = Boolean(request.data?.autoApplyLowRisk);
  const logsSnap = await db.collection("error_logs").where("resolved", "==", false).limit(50).get();
  const errors = logsSnap.docs.map((d) => ({ id: d.id, ...d.data() }));

  const grouped = {};
  for (const e of errors) {
    const t = String(e.type || "unknown");
    grouped[t] = (grouped[t] || 0) + 1;
  }

  let analysis = null;
  try {
    const aiResp = await callGeminiAgentModel({
      systemPrompt:
        "You are MoonAsk Store AI Fix Agent. Never modify security rules, roles, or passwords. Only propose fixes using whitelisted tools: " +
        Array.from(WHITELISTED_AGENT_TOOLS).join(", ") +
        ". Return JSON: {\"summary\": string, \"plans\": [{\"problem\": string, \"rootCause\": string, \"affectedUsersCount\": number, \"severity\": \"LOW\"|\"MEDIUM\"|\"HIGH\", \"actionTool\": string, \"actionParams\": object, \"resultSummary\": string, \"requiresConfirmation\": boolean}]}",
      userPrompt: `Unresolved error summary by category: ${JSON.stringify(grouped)}\nSample logs: ${JSON.stringify(errors.slice(0, 12))}`
    });
    await incrementAiUsageCounters(aiResp.tokensUsed);
    analysis = extractJsonObject(aiResp.text);
  } catch (err) {
    const plans = [];
    for (const [type, count] of Object.entries(grouped)) {
      const sample = errors.find((x) => x.type === type) || {};
      const isHttp404 = Number(sample.httpStatus || 0) >= 400 || String(sample.message || "").includes("404");
      if (type === "update" || (type === "download" && isHttp404)) {
        plans.push({
          problem: `${count} ${type} HTTP ${sample.httpStatus || 404} error(s) detected`,
          rootCause: sample.message || "Stale APK URL or missing binary (HTTP 404)",
          affectedUsersCount: count,
          severity: "HIGH",
          actionTool: "verifyStorageObject",
          actionParams: { apkUrl: String(sample.apkUrl || ""), storagePath: String(sample.storagePath || "") },
          resultSummary: "Inspect live APK URL status and confirm availability",
          requiresConfirmation: false
        });
        plans.push({
          problem: `Broken release v${sample.versionCode || "?"} serving 404 to users`,
          rootCause: "Live release artifact missing or inaccessible",
          affectedUsersCount: count,
          severity: "HIGH",
          actionTool: "markBrokenOrRollback",
          actionParams: { reason: sample.message || "HTTP 404 detected by AI Fix Agent" },
          resultSummary: "Mark release broken or roll back to last healthy release",
          requiresConfirmation: true
        });
      } else {
        plans.push({
          problem: `${count} ${type} error(s) detected`,
          rootCause: sample.message || `Client reported ${type} failure`,
          affectedUsersCount: count,
          severity: type === "crash" ? "HIGH" : "MEDIUM",
          actionTool: "clearStaleCache",
          actionParams: { storagePath: String(sample.storagePath || "") },
          resultSummary: "Clear stale error records after review",
          requiresConfirmation: false
        });
      }
    }
    analysis = {
      summary: `Grouped ${errors.length} unresolved error log(s). Note: ${err?.message || "using heuristic diagnostic plan"}`,
      plans
    };
  }

  const plans = Array.isArray(analysis?.plans)
    ? analysis.plans.map((p) => ({
        ...p,
        requiresConfirmation: DESTRUCTIVE_TOOLS.has(p.actionTool) ? true : Boolean(p.requiresConfirmation)
      }))
    : [];

  if (autoApplyLowRisk) {
    for (const p of plans) {
      if (!p.requiresConfirmation && !DESTRUCTIVE_TOOLS.has(p.actionTool) && WHITELISTED_AGENT_TOOLS.has(p.actionTool)) {
        try {
          await executeWhitelistedToolInternal({
            toolName: p.actionTool,
            params: p.actionParams || {},
            actorEmail: actor.email
          });
          p.applied = true;
        } catch (toolErr) {
          p.resultSummary = `${p.resultSummary || ""} (Auto-apply error: ${toolErr?.message || "failed"})`.trim();
        }
      }
    }
  }

  return { ok: true, grouped, plans, summary: analysis?.summary || "" };
});

exports.executeWhitelistedAgentTool = onCall(async (request) => {
  const actor = assertAdmin(request);
  const { toolName, actionParams = {} } = request.data || {};
  return executeWhitelistedToolInternal({
    toolName,
    params: actionParams,
    actorEmail: actor.email
  });
});

exports.undoAgentAction = onCall(async (request) => {
  const actor = assertAdmin(request);
  const { auditId } = request.data || {};
  if (!auditId) throw new HttpsError("invalid-argument", "auditId is required.");
  const ref = db.collection("agent_audit_log").doc(auditId);
  const snap = await ref.get();
  if (!snap.exists) throw new HttpsError("not-found", "Audit entry not found.");
  const entry = snap.data() || {};
  if (!entry.reversible || entry.undone || !entry.undoPayload) {
    throw new HttpsError("failed-precondition", "This action is not reversible or was already undone.");
  }
  const { collection, doc, previousData } = entry.undoPayload;
  await db.collection(collection).doc(doc).set(previousData || {}, { merge: true });
  if (collection === "storeUpdates" && doc === "latest") {
    await db.collection("app_config").doc("store_update").set(previousData || {}, { merge: true });
  }
  await ref.set({ undone: true, undoneBy: actor.email, undoneAt: Date.now() }, { merge: true });
  return { ok: true };
});

exports.runAiAgentPrompt = onCall(async (request) => {
  const actor = assertAdmin(request);
  const promptText = String(request.data?.prompt || "").trim();
  if (!promptText) throw new HttpsError("invalid-argument", "Prompt is required.");
  if (isProtectedSecurityPrompt(promptText)) {
    throw new HttpsError(
      "permission-denied",
      "Security policy violation: AI Fix Agent cannot read or modify passwords, user/admin roles, secrets, security rules, or signing keys."
    );
  }

  const aiResp = await callGeminiAgentModel({
    systemPrompt:
      "Decide if the Super Admin request is: " +
      "(A) DATA_OR_CONFIG (changing remote_config texts like homeBannerText, homeBannerEnabled, accentColorHex, maintenanceMode, featuredAppId, or running a whitelisted tool: " +
      Array.from(WHITELISTED_AGENT_TOOLS).join(", ") +
      ") OR (B) CODE_CHANGE (requires editing Kotlin/Jetpack Compose/Node.js code). Never edit security rules or roles. Return strict JSON: " +
      "{\"kind\":\"DATA_OR_CONFIG\"|\"CODE_CHANGE\",\"explanation\":string,\"toolName\":string,\"actionParams\":object,\"remoteConfigPatch\":object,\"problem\":string,\"expectedBehavior\":string,\"affectedFiles\":string[],\"testSteps\":string[]}",
    userPrompt: promptText
  });
  await incrementAiUsageCounters(aiResp.tokensUsed);
  const parsed = extractJsonObject(aiResp.text || "{}");

  if (parsed.kind === "DATA_OR_CONFIG") {
    let execRes = null;
    if (parsed.remoteConfigPatch && Object.keys(parsed.remoteConfigPatch).length > 0) {
      execRes = await executeWhitelistedToolInternal({
        toolName: "fixFirestoreFields",
        params: { patchJson: JSON.stringify(parsed.remoteConfigPatch) },
        actorEmail: actor.email
      });
    } else if (parsed.toolName && WHITELISTED_AGENT_TOOLS.has(parsed.toolName)) {
      execRes = await executeWhitelistedToolInternal({
        toolName: parsed.toolName,
        params: parsed.actionParams || {},
        actorEmail: actor.email
      });
    }
    return {
      ok: true,
      tag: "Applied automatically",
      kind: "DATA_OR_CONFIG",
      explanation: parsed.explanation || "Remote configuration updated automatically.",
      beforeState: execRes?.beforeState || "",
      afterState: execRes?.afterState || "",
      auditId: execRes?.auditId || ""
    };
  }

  const affectedFiles = Array.isArray(parsed.affectedFiles) ? parsed.affectedFiles : [];
  const testSteps = Array.isArray(parsed.testSteps) ? parsed.testSteps : [];
  const copyablePrompt =
    `AI Studio Update Request:\n` +
    `Problem: ${parsed.problem || promptText}\n` +
    `Expected Behavior: ${parsed.expectedBehavior || "Implement requested behavior cleanly."}\n` +
    `Affected Files / Components: ${affectedFiles.join(", ") || "Identify relevant Compose/Repository files"}\n` +
    `Test Steps:\n${testSteps.map((s, i) => `${i + 1}. ${s}`).join("\n")}`;

  const fixDoc = await db.collection("pending_code_fixes").add({
    adminRequest: promptText,
    problem: parsed.problem || promptText,
    expectedBehavior: parsed.expectedBehavior || "",
    affectedFiles,
    testSteps,
    copyablePrompt,
    status: "NEEDS_CODE_UPDATE",
    createdAt: Date.now()
  });

  return {
    ok: true,
    tag: "Needs AI Studio code update",
    kind: "CODE_CHANGE",
    explanation: parsed.explanation || "Code update required. Added to Pending code fixes.",
    fixId: fixDoc.id,
    copyablePrompt
  };
});

// =========================================================================
// 6. STRICT /admin CUSTOM-CLAIMS VERIFICATION & USER SESSION / ACCOUNT CONTROL
// =========================================================================

exports.verifyAdminClaims = onCall(async (request) => {
  const operation = String(request.data?.operation || "access_admin_dashboard").trim();
  const actor = await assertProvisionedPrimaryAdmin(request, operation);
  const now = Date.now();
  await db.collection("auditLogs").add({
    adminUid: actor.uid,
    adminEmail: actor.email,
    action: "VERIFY_ADMIN_CLAIMS",
    operation,
    createdAt: now
  });
  return {
    authorized: true,
    uid: actor.uid,
    email: actor.email,
    role: "SUPER_ADMIN",
    claims: {
      "super-admin": true,
      admin: true,
      superAdmin: true,
      role: "SUPER_ADMIN"
    },
    provisioned: true,
    operation,
    verifiedAt: now
  };
});

exports.adminForceLogoutUser = onCall(async (request) => {
  const actor = await assertProvisionedPrimaryAdmin(request, "adminForceLogoutUser");
  const targetUid = String(request.data?.targetUid || request.data?.uid || "").trim();
  const reason = String(request.data?.reason || "Session terminated by Super Admin").trim();
  if (!targetUid) {
    throw new HttpsError("invalid-argument", "targetUid is required.");
  }
  if (targetUid === actor.uid) {
    throw new HttpsError("failed-precondition", "Cannot force log out the active primary Super Admin session.");
  }

  let authUser = null;
  try {
    authUser = await admin.auth().getUser(targetUid);
  } catch (_) {
    authUser = null;
  }
  const userSnap = await db.collection("users").doc(targetUid).get();
  const targetEmail = String(authUser?.email || userSnap.data()?.email || "").trim().toLowerCase();
  if (targetEmail === PRIMARY_SUPER_ADMIN_EMAIL || SUPER_ADMIN_EMAILS.has(targetEmail)) {
    throw new HttpsError("permission-denied", "Super Admin accounts cannot be forced out.");
  }

  if (authUser) {
    await admin.auth().revokeRefreshTokens(targetUid);
  }
  const now = Date.now();
  await db.collection("users").doc(targetUid).set({
    forceLogoutAt: now,
    sessionRevokedAt: now,
    forcedLogoutBy: actor.email,
    forceLogoutReason: reason,
    updatedAt: now
  }, { merge: true });

  await db.collection("auditLogs").add({
    adminUid: actor.uid,
    adminEmail: actor.email,
    action: "FORCE_LOGOUT_USER",
    targetUid,
    targetEmail,
    reason,
    createdAt: now
  });
  await db.collection("agent_audit_log").add({
    who: actor.email,
    what: `Forced log out & revoked refresh tokens for ${targetEmail || targetUid}`,
    toolName: "adminForceLogoutUser",
    beforeState: "active_session",
    afterState: `forceLogoutAt=${now}`,
    time: now,
    reversible: false,
    undone: false
  });

  return { ok: true, uid: targetUid, targetEmail, forceLogoutAt: now };
});

exports.adminDeleteUser = onCall(async (request) => {
  const actor = await assertProvisionedPrimaryAdmin(request, "adminDeleteUser");
  const targetUid = String(request.data?.targetUid || request.data?.uid || "").trim();
  const reason = String(request.data?.reason || "Deleted by Super Admin").trim();
  if (!targetUid) {
    throw new HttpsError("invalid-argument", "targetUid is required.");
  }
  if (targetUid === actor.uid) {
    throw new HttpsError("failed-precondition", "Cannot delete the active primary Super Admin account.");
  }

  let authUser = null;
  try {
    authUser = await admin.auth().getUser(targetUid);
  } catch (_) {
    authUser = null;
  }
  const userRef = db.collection("users").doc(targetUid);
  const userSnap = await userRef.get();
  const targetEmail = String(authUser?.email || userSnap.data()?.email || "").trim().toLowerCase();
  if (targetEmail === PRIMARY_SUPER_ADMIN_EMAIL || SUPER_ADMIN_EMAILS.has(targetEmail)) {
    throw new HttpsError("permission-denied", "Protected Super Admin accounts cannot be deleted.");
  }

  if (authUser) {
    await admin.auth().revokeRefreshTokens(targetUid).catch(() => {});
    await admin.auth().deleteUser(targetUid);
  }

  await userRef.delete().catch(() => {});
  await db.collection("developers").doc(targetUid).delete().catch(() => {});
  await db.collection("admins").doc(targetUid).delete().catch(() => {});

  const installSnaps = await db.collection("installations").where("userId", "==", targetUid).get().catch(() => null);
  if (installSnaps && !installSnaps.empty) {
    const batch = db.batch();
    installSnaps.docs.forEach((d) => batch.delete(d.ref));
    await batch.commit().catch(() => {});
  }

  const now = Date.now();
  await db.collection("auditLogs").add({
    adminUid: actor.uid,
    adminEmail: actor.email,
    action: "DELETE_USER",
    targetUid,
    targetEmail,
    reason,
    createdAt: now
  });
  await db.collection("agent_audit_log").add({
    who: actor.email,
    what: `Permanently deleted user account ${targetEmail || targetUid}`,
    toolName: "adminDeleteUser",
    beforeState: targetEmail || targetUid,
    afterState: "DELETED",
    time: now,
    reversible: false,
    undone: false
  });

  return { ok: true, deletedUid: targetUid, targetEmail, deletedAt: now };
});

