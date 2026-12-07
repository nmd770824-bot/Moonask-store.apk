import "dotenv/config";
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import express from "express";
import cors from "cors";
import {
  SUPER_ADMIN_PERMISSIONS,
  assignAdminRoleByEmail,
  constantTimeSecretEquals,
  createSessionToken,
  createStoreServices,
  getSuperAdminEmail,
  getSuperAdminEmails,
  hashPassword,
  isSuperAdminEmail,
  isSuperAdminPasswordConfigured,
  provisionSuperAdminAccount,
  verifyAdminSessionToken,
  verifyPassword,
  verifySuperAdminPassword
} from "./storeAuth.js";
import {
  initializeFirebaseAdmin,
  isFirebaseAdminConfigured,
  provisionAllFirebaseAdmins,
  syncFirebaseAdminClaimsAndDocs,
  verifyFirebaseIdToken
} from "./firebaseAdmin.js";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PUBLIC_DIR = path.resolve(__dirname, "../public");
const DEFAULT_STORE_FILE = path.join(__dirname, ".moonask-store-data.json");
const DEFAULT_VAULT_DIR = path.join(__dirname, ".vault");

const SENSITIVE_PATH_PATTERNS = [
  /service[-_]?account.*\.json/i,
  /adminsdk.*\.json/i,
  /\.moonask-store-data\.json/i,
  /\.env/i,
  /\/assets\/aistudio\/.*\.json/i
];

let defaultServerServices = null;

function getDefaultServices() {
  if (!defaultServerServices) {
    defaultServerServices = createStoreServices({
      persistenceFile: process.env.MOONASK_STORE_DB_PATH || DEFAULT_STORE_FILE
    });
  }
  return defaultServerServices;
}

export function extractBearerToken(req) {
  const header = String(req.headers?.authorization || "").trim();
  if (header.toLowerCase().startsWith("bearer ")) {
    return header.slice(7).trim();
  }
  return "";
}

function sanitizePathSegment(raw, fallback = "item") {
  const cleaned = String(raw || "")
    .trim()
    .replace(/\s+/g, "_")
    .replace(/[^a-zA-Z0-9._-]/g, "_")
    .replace(/^_+|_+$/g, "");
  return cleaned || fallback;
}

function isNormalizedPublished(appObj) {
  const pub = String(appObj?.publicationStatus || "").toUpperCase();
  const st = String(appObj?.status || "").toLowerCase();
  return pub === "PUBLISHED" || pub === "APPROVED" || st === "published" || st === "approved";
}

function readPublicFirebaseWebConfig() {
  let gsJson = null;
  try {
    const gsPath = path.resolve(__dirname, "../app/google-services.json");
    if (fs.existsSync(gsPath)) {
      gsJson = JSON.parse(fs.readFileSync(gsPath, "utf8"));
    }
  } catch (_) {}

  const projectId = String(
    process.env.FIREBASE_WEB_PROJECT_ID ||
      process.env.FIREBASE_PROJECT_ID ||
      gsJson?.project_info?.project_id ||
      "moonask-store-sk6492"
  ).trim();
  const apiKey = String(
    process.env.FIREBASE_WEB_API_KEY ||
      gsJson?.client?.[0]?.api_key?.[0]?.current_key ||
      ""
  ).trim();
  const databaseURL = String(
    process.env.FIREBASE_DATABASE_URL ||
      gsJson?.project_info?.firebase_url ||
      `https://${projectId}-default-rtdb.firebaseio.com`
  ).trim();
  const appId = String(
    process.env.FIREBASE_WEB_APP_ID ||
      gsJson?.client?.[0]?.client_info?.mobilesdk_app_id ||
      ""
  ).trim();
  const messagingSenderId = String(
    process.env.FIREBASE_MESSAGING_SENDER_ID ||
      gsJson?.project_info?.project_number ||
      "365122092281"
  ).trim();
  const authDomain = String(
    process.env.FIREBASE_WEB_AUTH_DOMAIN ||
      `${projectId}.firebaseapp.com`
  ).trim();

  if (!apiKey || !projectId) return null;
  return {
    apiKey,
    authDomain,
    databaseURL,
    projectId,
    messagingSenderId,
    appId
  };
}

function readPublicSupabaseConfig() {
  const url = String(process.env.SUPABASE_URL || "").trim().replace(/\/+$/, "");
  const anonKey = String(process.env.SUPABASE_ANON_KEY || "").trim();
  const apkBucket = String(process.env.SUPABASE_APK_BUCKET || "moonask-apks").trim();
  if (!url || !anonKey) return null;
  return { url, anonKey, apkBucket };
}

async function verifyRemoteApkUrl(rawUrl, expectedSizeBytes = 0, { vaultDir = DEFAULT_VAULT_DIR } = {}) {
  const cleanUrl = String(rawUrl || "").trim();
  if (!cleanUrl) {
    return { ok: false, statusCode: 400, sizeBytes: 0, reason: "Missing direct HTTPS APK download URL." };
  }
  if (cleanUrl.startsWith("gs://") || /firebasestorage\.googleapis\.com/i.test(cleanUrl)) {
    return {
      ok: false,
      statusCode: 400,
      sizeBytes: 0,
      reason: "Firebase Storage URLs are disabled. Use a direct HTTPS APK URL (Supabase Storage or GitHub Release)."
    };
  }
  if (!/^https?:\/\//i.test(cleanUrl)) {
    return {
      ok: false,
      statusCode: 400,
      sizeBytes: 0,
      reason: "APK download URL must start with https:// (or http://)."
    };
  }

  // Local /vault/ self-hosted check when URL targets local disk vault path
  try {
    const parsed = new URL(cleanUrl);
    if (parsed.pathname.startsWith("/vault/")) {
      const rel = decodeURIComponent(parsed.pathname.slice("/vault/".length)).replace(/^\/+/, "");
      const localFile = path.resolve(vaultDir, rel);
      if (localFile.startsWith(path.resolve(vaultDir)) && fs.existsSync(localFile)) {
        const stat = fs.statSync(localFile);
        if (stat.size <= 0) {
          return { ok: false, statusCode: 400, sizeBytes: 0, reason: "Vault APK file is empty (0 bytes)." };
        }
        return { ok: true, statusCode: 200, sizeBytes: stat.size, resolvedUrl: cleanUrl, reason: "OK" };
      }
      return { ok: false, statusCode: 404, sizeBytes: 0, reason: `HTTP 404: APK missing in vault (${rel}).` };
    }
  } catch (_) {
    return { ok: false, statusCode: 400, sizeBytes: 0, reason: "Malformed APK download URL." };
  }

  let statusCode = 0;
  let contentLength = 0;
  let contentType = "";

  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 10000);
    const headResp = await fetch(cleanUrl, {
      method: "HEAD",
      redirect: "follow",
      signal: controller.signal
    }).finally(() => clearTimeout(timer));
    statusCode = headResp.status;
    contentType = String(headResp.headers.get("content-type") || "").toLowerCase();
    const cl = Number(headResp.headers.get("content-length") || 0);
    if (Number.isFinite(cl) && cl > 0) contentLength = cl;

    if (headResp.ok && (contentType.includes("text/html") || contentType.includes("application/json"))) {
      return {
        ok: false,
        statusCode,
        sizeBytes: 0,
        reason: `URL returned ${contentType} instead of an APK binary.`
      };
    }
    if (headResp.ok && contentLength > 0) {
      if (expectedSizeBytes > 0 && Math.abs(contentLength - expectedSizeBytes) > 4096) {
        return {
          ok: false,
          statusCode,
          sizeBytes: contentLength,
          reason: `Size mismatch (${contentLength} bytes vs expected ${expectedSizeBytes} bytes).`
        };
      }
      return { ok: true, statusCode, sizeBytes: contentLength, resolvedUrl: headResp.url || cleanUrl, reason: "OK" };
    }
  } catch (_) {
    // Fall back to GET Range below
  }

  try {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), 12000);
    const rangeResp = await fetch(cleanUrl, {
      method: "GET",
      headers: { Range: "bytes=0-63" },
      redirect: "follow",
      signal: controller.signal
    }).finally(() => clearTimeout(timer));
    statusCode = rangeResp.status;
    if (!rangeResp.ok) {
      return {
        ok: false,
        statusCode,
        sizeBytes: 0,
        reason: `APK URL check failed (HTTP ${statusCode}).`
      };
    }
    const rangeCt = String(rangeResp.headers.get("content-type") || "").toLowerCase();
    if (rangeCt.includes("text/html") || rangeCt.includes("application/json")) {
      return {
        ok: false,
        statusCode,
        sizeBytes: 0,
        reason: `APK URL returned ${rangeCt} instead of an APK file.`
      };
    }
    const cr = String(rangeResp.headers.get("content-range") || "");
    const crMatch = /\/(\d+)$/.exec(cr);
    if (crMatch) {
      contentLength = Number(crMatch[1]);
    } else if (contentLength <= 0) {
      const cl = Number(rangeResp.headers.get("content-length") || 0);
      if (Number.isFinite(cl) && cl > 0) contentLength = cl;
    }
    const buf = Buffer.from(await rangeResp.arrayBuffer());
    if (buf.length < 4 || buf[0] !== 0x50 || buf[1] !== 0x4b || buf[2] !== 0x03 || buf[3] !== 0x04) {
      return {
        ok: false,
        statusCode,
        sizeBytes: contentLength,
        reason: "Remote file does not have a valid Android APK/ZIP signature (PK)."
      };
    }
    if (contentLength <= 0) {
      contentLength = buf.length;
    }
    if (expectedSizeBytes > 0 && Math.abs(contentLength - expectedSizeBytes) > 4096) {
      return {
        ok: false,
        statusCode,
        sizeBytes: contentLength,
        reason: `Size mismatch (${contentLength} bytes vs expected ${expectedSizeBytes} bytes).`
      };
    }
    return {
      ok: true,
      statusCode,
      sizeBytes: contentLength,
      resolvedUrl: rangeResp.url || cleanUrl,
      reason: "OK"
    };
  } catch (err) {
    return {
      ok: false,
      statusCode: statusCode || 502,
      sizeBytes: 0,
      reason: err?.message || "Failed to reach APK download URL."
    };
  }
}

export function createServerApp(injectedServices = null, { vaultDir = DEFAULT_VAULT_DIR } = {}) {
  const app = express();
  app.disable("x-powered-by");

  const MAX_LOGIN_ATTEMPTS = 5;
  const ATTEMPT_WINDOW_MS = 15 * 60 * 1000;
  const LOCKOUT_MS = 5 * 60 * 1000;
  const loginAttempts = new Map();

  function resolveAttemptKey(req, email) {
    const ip = String(req.ip || req.socket?.remoteAddress || "unknown").trim();
    return `${ip}:${String(email || "").trim().toLowerCase()}`;
  }

  function getLockoutRemainingSeconds(key, now = Date.now()) {
    const rec = loginAttempts.get(key);
    if (!rec) return 0;
    if (rec.lockedUntil > now) {
      return Math.ceil((rec.lockedUntil - now) / 1000);
    }
    if (rec.lockedUntil > 0 || now - rec.firstAttemptAt > ATTEMPT_WINDOW_MS) {
      loginAttempts.delete(key);
    }
    return 0;
  }

  function recordLoginFailure(key, now = Date.now()) {
    const existing = loginAttempts.get(key);
    if (existing && existing.lockedUntil > now) {
      return Math.ceil((existing.lockedUntil - now) / 1000);
    }
    const withinWindow = existing && now - existing.firstAttemptAt <= ATTEMPT_WINDOW_MS;
    const count = withinWindow ? existing.count + 1 : 1;
    const firstAttemptAt = withinWindow ? existing.firstAttemptAt : now;
    if (count >= MAX_LOGIN_ATTEMPTS) {
      const lockedUntil = now + LOCKOUT_MS;
      loginAttempts.set(key, { count, firstAttemptAt, lockedUntil });
      return Math.ceil(LOCKOUT_MS / 1000);
    }
    loginAttempts.set(key, { count, firstAttemptAt, lockedUntil: 0 });
    return 0;
  }

  const allowedOrigins = (process.env.CORS_ALLOWED_ORIGINS || "")
    .split(",")
    .map((o) => o.trim())
    .filter(Boolean);

  app.use(
    cors({
      origin: allowedOrigins.length > 0 ? allowedOrigins : true,
      methods: ["GET", "POST", "DELETE", "OPTIONS"],
      allowedHeaders: [
        "Content-Type",
        "Authorization",
        "x-bootstrap-secret",
        "x-moonask-app-id",
        "x-moonask-version-code",
        "x-moonask-filename"
      ]
    })
  );

  // Raw APK/icon upload route before JSON body parser so binary files stream cleanly
  app.post(
    "/api/uploads/apk",
    requireAuthMiddleware,
    express.raw({ type: ["application/vnd.android.package-archive", "application/octet-stream"], limit: "512mb" }),
    async (req, res) => {
      try {
        const buf = req.body;
        if (!Buffer.isBuffer(buf) || buf.length <= 1024) {
          return res.status(400).json({ error: "Invalid APK file payload (must exceed 1 KB)." });
        }
        // Validate ZIP/APK magic header PK\x03\x04
        if (buf[0] !== 0x50 || buf[1] !== 0x4b || buf[2] !== 0x03 || buf[3] !== 0x04) {
          return res.status(400).json({ error: "Invalid APK archive: missing Android ZIP header." });
        }

        const appId = sanitizePathSegment(req.headers["x-moonask-app-id"], `app_${Date.now().toString(36)}`);
        const versionCode = Math.max(1, parseInt(String(req.headers["x-moonask-version-code"] || "1"), 10) || 1);
        const relPath = `apps/${appId}/releases/${versionCode}/app.apk`;
        const destFile = path.join(vaultDir, relPath);
        fs.mkdirSync(path.dirname(destFile), { recursive: true });
        fs.writeFileSync(destFile, buf);

        const sha256Checksum = crypto.createHash("sha256").update(buf).digest("hex");
        const downloadUrl = `${req.protocol}://${req.get("host")}/vault/${relPath}`;

        return res.json({
          uploaded: true,
          storagePath: relPath,
          storageBucket: "moonask-vault",
          fileSizeBytes: buf.length,
          sha256Checksum,
          apkDownloadUrl: downloadUrl
        });
      } catch (err) {
        return res.status(500).json({ error: err?.message || "Failed to store APK artifact." });
      }
    }
  );

  app.post(
    "/api/uploads/icon",
    requireAuthMiddleware,
    express.raw({ type: ["image/*", "application/octet-stream"], limit: "10mb" }),
    async (req, res) => {
      try {
        const buf = req.body;
        if (!Buffer.isBuffer(buf) || buf.length === 0) {
          return res.status(400).json({ error: "Empty icon upload payload." });
        }
        const appId = sanitizePathSegment(req.headers["x-moonask-app-id"], `app_${Date.now().toString(36)}`);
        const relPath = `apps/${appId}/icons/icon.png`;
        const destFile = path.join(vaultDir, relPath);
        fs.mkdirSync(path.dirname(destFile), { recursive: true });
        fs.writeFileSync(destFile, buf);
        return res.json({
          uploaded: true,
          storagePath: relPath,
          iconUrl: `${req.protocol}://${req.get("host")}/vault/${relPath}`
        });
      } catch (err) {
        return res.status(500).json({ error: err?.message || "Failed to store icon artifact." });
      }
    }
  );

  app.use(express.json({ limit: "2mb" }));

  // Never serve credential, store DB, or .env files publicly
  app.use((req, res, next) => {
    const reqPath = req.path || req.originalUrl || "";
    if (SENSITIVE_PATH_PATTERNS.some((pattern) => pattern.test(reqPath))) {
      return res.status(403).json({
        error: "Forbidden: Credential and environment files cannot be served publicly."
      });
    }
    return next();
  });

  function resolveServices() {
    if (injectedServices) return injectedServices;
    return getDefaultServices();
  }

  async function requireAuthMiddleware(req, res, next) {
    try {
      const token = extractBearerToken(req);
      if (!token) {
        return res.status(401).json({ error: "Authentication required." });
      }
      const services = resolveServices();
      req.userAuth = await services.auth.verifySessionToken(token);
      return next();
    } catch (err) {
      return res.status(err?.statusCode || 401).json({
        error: err?.message || "Invalid session."
      });
    }
  }

  async function requireAdminMiddleware(req, res, next) {
    try {
      const token = extractBearerToken(req);
      const services = resolveServices();
      req.adminAuth = await verifyAdminSessionToken(token, services);
      return next();
    } catch (err) {
      const status = err?.statusCode || 403;
      return res.status(status).json({
        authorized: false,
        error: err?.message || "Access Denied"
      });
    }
  }

  app.get("/api/health", (_req, res) => {
    const fbAdminState = initializeFirebaseAdmin();
    res.json({
      ok: true,
      service: "moonask-store-server",
      backend: "moonask-node-vault",
      superAdminEmail: getSuperAdminEmail(),
      superAdminEmails: getSuperAdminEmails(),
      firebaseAdminConfigured: isFirebaseAdminConfigured(),
      firebaseAdminInitialized: Boolean(fbAdminState.initialized),
      timestamp: Date.now()
    });
  });

  app.get("/api/public-config", (_req, res) => {
    res.set("Cache-Control", "no-store");
    res.json({
      storeName: "MoonAsk Store",
      storageProvider: "Direct HTTPS APK URLs (No Firebase Storage)",
      authProviders: ["email", "google", "phone-otp"],
      installedWebVersionCode: Number(process.env.MOONASK_WEB_VERSION_CODE || 10),
      firebaseConfig: readPublicFirebaseWebConfig(),
      supabaseConfig: readPublicSupabaseConfig()
    });
  });

  app.post("/api/verify-apk-url", async (req, res) => {
    try {
      const url = String(req.body?.url || req.body?.apkUrl || "").trim();
      const expectedSizeBytes = Number(req.body?.expectedSizeBytes || 0);
      const result = await verifyRemoteApkUrl(url, expectedSizeBytes, { vaultDir });
      if (!result.ok) {
        return res.status(400).json(result);
      }
      return res.json(result);
    } catch (err) {
      return res.status(500).json({ ok: false, reason: err?.message || "APK URL check failed." });
    }
  });

  // ============================================================
  // Public User Auth Endpoints
  // ============================================================
  app.post("/api/auth/register", async (req, res) => {
    try {
      const email = String(req.body?.email || "").trim().toLowerCase();
      const password = String(req.body?.password || "");
      const displayName = String(req.body?.displayName || "").trim();

      if (!email || !email.includes("@") || password.length < 6) {
        return res.status(400).json({ error: "Enter a valid email and password (min 6 characters)." });
      }
      if (isSuperAdminEmail(email)) {
        return res.status(403).json({
          error: "This reserved administrator email cannot be registered via public sign-up."
        });
      }

      const services = resolveServices();
      const usersSnap = await services.db.collection("users").get();
      const duplicate = usersSnap.docs.find(
        (d) => String(d.data()?.email || "").trim().toLowerCase() === email
      );
      if (duplicate) {
        return res.status(409).json({ error: "An account with this email already exists." });
      }

      const uid = `usr_${crypto.randomBytes(8).toString("hex")}`;
      const nowMs = Date.now();
      const safeUser = {
        uid,
        email,
        displayName: displayName || email.split("@")[0],
        phoneNumber: "",
        role: "USER",
        isEmailVerified: true,
        isPhoneVerified: false,
        isBlocked: false,
        hasFreeUpload: false,
        authProvider: "EMAIL",
        passwordHash: hashPassword(password),
        registeredAt: nowMs,
        updatedAt: nowMs
      };
      await services.db.collection("users").doc(uid).set(safeUser);
      const token = await services.auth.createSessionToken({
        uid,
        email,
        displayName: safeUser.displayName,
        role: "USER",
        admin: false,
        superAdmin: false,
        email_verified: true
      });
      const { passwordHash: _omit, ...publicUser } = safeUser;
      return res.status(201).json({ user: publicUser, token });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Account creation failed." });
    }
  });

  app.post("/api/auth/login", async (req, res) => {
    try {
      const email = String(req.body?.email || "").trim().toLowerCase();
      const password = String(req.body?.password || "");
      if (!email || !password) {
        return res.status(400).json({ error: "Email and password are required." });
      }

      const services = resolveServices();
      if (isSuperAdminEmail(email)) {
        if (!isSuperAdminPasswordConfigured()) {
          return res.status(503).json({
            error: "Super Admin server login is not configured. Set SUPER_ADMIN_PASSWORD in server environment."
          });
        }
        const attemptKey = resolveAttemptKey(req, email);
        const lockedSec = getLockoutRemainingSeconds(attemptKey);
        if (lockedSec > 0) {
          res.set("Retry-After", String(lockedSec));
          return res.status(429).json({ error: `Too many failed login attempts. Try again in ${lockedSec}s.` });
        }
        if (!verifySuperAdminPassword(password)) {
          const nextLock = recordLoginFailure(attemptKey);
          if (nextLock > 0) res.set("Retry-After", String(nextLock));
          return res.status(nextLock > 0 ? 429 : 401).json({ error: "Invalid administrator credentials." });
        }
        loginAttempts.delete(attemptKey);
        const provisioned = await provisionSuperAdminAccount(
          { email, password, role: "SUPER_ADMIN", grantedBy: "auth-login" },
          services
        );
        if (isFirebaseAdminConfigured()) {
          syncFirebaseAdminClaimsAndDocs({
            email: provisioned.email,
            password: String(process.env.SUPER_ADMIN_PASSWORD || "").trim() || password,
            grantedBy: "auth-login"
          }).catch(() => {});
        }
        const displayName = provisioned.email.startsWith("uddinsknijam102")
          ? "SK Nijam (Super Admin)"
          : "MoonAsk Super Admin";
        const token = await services.auth.createSessionToken({
          uid: provisioned.uid,
          email: provisioned.email,
          displayName,
          role: "SUPER_ADMIN",
          "super-admin": true,
          admin: true,
          superAdmin: true,
          email_verified: true
        });
        return res.json({
          user: {
            uid: provisioned.uid,
            email: provisioned.email,
            displayName,
            role: "SUPER_ADMIN",
            isEmailVerified: true
          },
          claims: provisioned.claims,
          token
        });
      }

      const usersSnap = await services.db.collection("users").get();
      const matched = usersSnap.docs.find(
        (d) => String(d.data()?.email || "").trim().toLowerCase() === email
      );
      const userData = matched?.data();
      if (!userData || !verifyPassword(password, userData.passwordHash)) {
        return res.status(401).json({ error: "Invalid email or password." });
      }
      if (userData.isBlocked) {
        return res.status(403).json({ error: "Account is blocked by an administrator." });
      }
      const role = userData.role === "DEVELOPER" ? "DEVELOPER" : "USER";
      const token = await services.auth.createSessionToken({
        uid: userData.uid,
        email: userData.email,
        displayName: userData.displayName || "",
        role,
        admin: false,
        superAdmin: false,
        email_verified: userData.isEmailVerified !== false
      });
      const { passwordHash: _omit, ...publicUser } = userData;
      return res.json({ user: publicUser, token });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Sign-in failed." });
    }
  });

  app.post("/api/auth/google", async (req, res) => {
    try {
      const email = String(req.body?.email || "").trim().toLowerCase();
      const displayName = String(req.body?.displayName || "").trim();
      if (!email || !email.includes("@")) {
        return res.status(400).json({ error: "Valid Google account email is required." });
      }
      const services = resolveServices();
      if (isSuperAdminEmail(email)) {
        const firebaseIdToken = String(req.body?.idToken || "").trim();
        if (!firebaseIdToken || !isFirebaseAdminConfigured()) {
          return res.status(403).json({
            error: "Super Admin authentication requires verified server admin credentials or a Firebase ID token."
          });
        }
        const decodedFb = await verifyFirebaseIdToken(firebaseIdToken);
        const fbEmail = String(decodedFb?.email || "").trim().toLowerCase();
        if (!fbEmail || fbEmail !== email || decodedFb.email_verified !== true || !isSuperAdminEmail(fbEmail)) {
          return res.status(403).json({
            error: "Firebase ID token email verification failed for Super Admin Google login."
          });
        }
        const provisioned = await provisionSuperAdminAccount(
          { uid: decodedFb.uid, email: fbEmail, role: "SUPER_ADMIN", grantedBy: "firebase-google-signin" },
          services
        );
        syncFirebaseAdminClaimsAndDocs({
          uid: decodedFb.uid,
          email: fbEmail,
          grantedBy: "firebase-google-signin"
        }).catch(() => {});
        const token = await services.auth.createSessionToken({
          uid: provisioned.uid,
          email: provisioned.email,
          displayName: decodedFb.name || displayName || "MoonAsk Super Admin",
          role: "SUPER_ADMIN",
          "super-admin": true,
          admin: true,
          superAdmin: true,
          email_verified: true
        });
        return res.json({
          user: {
            uid: provisioned.uid,
            email: provisioned.email,
            displayName: decodedFb.name || displayName || "MoonAsk Super Admin",
            role: "SUPER_ADMIN",
            isEmailVerified: true,
            authProvider: "GOOGLE"
          },
          claims: provisioned.claims,
          token
        });
      }
      const usersSnap = await services.db.collection("users").get();
      const existingDoc = usersSnap.docs.find(
        (d) => String(d.data()?.email || "").trim().toLowerCase() === email
      );
      const existing = existingDoc?.data() || {};
      if (existing.isBlocked) {
        return res.status(403).json({ error: "Account is blocked by an administrator." });
      }
      const uid = existing.uid || `g_${crypto.createHash("sha256").update(email).digest("hex").slice(0, 14)}`;
      const nowMs = Date.now();
      const role = existing.role === "DEVELOPER" ? "DEVELOPER" : "USER";
      const record = {
        uid,
        email,
        displayName: displayName || existing.displayName || email.split("@")[0],
        phoneNumber: existing.phoneNumber || "",
        role,
        isEmailVerified: true,
        isBlocked: false,
        authProvider: "GOOGLE",
        registeredAt: existing.registeredAt || nowMs,
        updatedAt: nowMs
      };
      await services.db.collection("users").doc(uid).set(record, { merge: true });
      const token = await services.auth.createSessionToken({
        uid,
        email,
        displayName: record.displayName,
        role,
        admin: false,
        superAdmin: false,
        email_verified: true
      });
      const { passwordHash: _omit, ...publicUser } = record;
      return res.json({ user: publicUser, token });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Google sign-in failed." });
    }
  });

  app.post("/api/auth/otp/send", async (req, res) => {
    try {
      const phoneNumber = String(req.body?.phoneNumber || "").trim();
      if (!/^\+[1-9]\d{6,14}$/.test(phoneNumber)) {
        return res.status(400).json({ error: "Enter phone number in E.164 format (e.g. +919876543210)." });
      }
      const services = resolveServices();
      const code = String(crypto.randomInt(100000, 999999));
      const challengeId = `otp_${crypto.randomBytes(6).toString("hex")}`;
      await services.db.collection("otp_challenges").doc(challengeId).set({
        id: challengeId,
        phoneNumber,
        codeHash: hashPassword(code),
        expiresAt: Date.now() + 10 * 60 * 1000,
        consumed: false
      });
      const isLocal = ["127.0.0.1", "localhost", "::1"].includes(req.hostname);
      return res.json({
        sent: true,
        challengeId,
        ...(isLocal ? { devOtpCode: code } : {})
      });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to initiate OTP verification." });
    }
  });

  app.post("/api/auth/otp/verify", async (req, res) => {
    try {
      const challengeId = String(req.body?.challengeId || "").trim();
      const code = String(req.body?.code || "").trim();
      if (!challengeId || code.length < 6) {
        return res.status(400).json({ error: "Provide challenge ID and 6-digit OTP code." });
      }
      const services = resolveServices();
      const chSnap = await services.db.collection("otp_challenges").doc(challengeId).get();
      const challenge = chSnap.data();
      if (!chSnap.exists || !challenge || challenge.consumed || Number(challenge.expiresAt || 0) < Date.now()) {
        return res.status(400).json({ error: "OTP challenge expired or invalid." });
      }
      if (!verifyPassword(code, challenge.codeHash)) {
        return res.status(401).json({ error: "Incorrect OTP code." });
      }
      await services.db.collection("otp_challenges").doc(challengeId).set({ consumed: true }, { merge: true });

      const usersSnap = await services.db.collection("users").get();
      const existingDoc = usersSnap.docs.find((d) => d.data()?.phoneNumber === challenge.phoneNumber);
      const existing = existingDoc?.data() || {};
      const uid = existing.uid || `ph_${crypto.createHash("sha256").update(challenge.phoneNumber).digest("hex").slice(0, 14)}`;
      const nowMs = Date.now();
      const role = existing.role === "DEVELOPER" ? "DEVELOPER" : "USER";
      const record = {
        uid,
        email: existing.email || "",
        displayName: existing.displayName || challenge.phoneNumber,
        phoneNumber: challenge.phoneNumber,
        role,
        isEmailVerified: Boolean(existing.isEmailVerified),
        isPhoneVerified: true,
        isBlocked: Boolean(existing.isBlocked),
        authProvider: "PHONE",
        registeredAt: existing.registeredAt || nowMs,
        updatedAt: nowMs
      };
      if (record.isBlocked) {
        return res.status(403).json({ error: "Account is blocked by an administrator." });
      }
      await services.db.collection("users").doc(uid).set(record, { merge: true });
      const token = await services.auth.createSessionToken({
        uid,
        email: record.email,
        phoneNumber: record.phoneNumber,
        displayName: record.displayName,
        role,
        admin: false,
        superAdmin: false,
        email_verified: true
      });
      const { passwordHash: _omit, ...publicUser } = record;
      return res.json({ user: publicUser, token });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "OTP verification failed." });
    }
  });

  app.post("/api/auth/reset-password", async (req, res) => {
    const email = String(req.body?.email || "").trim().toLowerCase();
    if (!email || !email.includes("@")) {
      return res.status(400).json({ error: "Enter a valid email address." });
    }
    return res.json({
      sent: true,
      message: `If an account exists for ${email}, password recovery instructions have been recorded.`
    });
  });

  app.get("/api/auth/me", requireAuthMiddleware, async (req, res) => {
    const services = resolveServices();
    const userSnap = await services.db.collection("users").doc(req.userAuth.uid).get();
    const data = userSnap.data() || req.userAuth;
    const { passwordHash: _omit, ...publicUser } = data;
    return res.json({ user: publicUser, claims: req.userAuth });
  });

  // ============================================================
  // Public Store Catalog & Developer Endpoints
  // ============================================================
  app.get("/api/apps", async (_req, res) => {
    try {
      const services = resolveServices();
      const appsSnap = await services.db.collection("apps").get();
      const allApps = appsSnap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) }));
      const published = allApps.filter((a) => isNormalizedPublished(a) && !a.isAdminSpecial && a.isVisible !== false);
      const pendingCount = allApps.filter(
        (a) => String(a.publicationStatus || a.status || "").toUpperCase().includes("PENDING")
      ).length;
      const totalDownloads = published.reduce((sum, a) => sum + Number(a.downloads ?? a.downloadCount ?? 0), 0);

      const storeUpdatesLatestSnap = await services.db.collection("storeUpdates").doc("latest").get().catch(() => null);
      const storeSelfSnap = await services.db.collection("storeConfig").doc("androidProduction").get().catch(() => null);
      const storeSelf = (storeUpdatesLatestSnap?.exists ? storeUpdatesLatestSnap.data() : null) ||
        (storeSelfSnap?.exists ? storeSelfSnap.data() : null) ||
        null;
      const storeApkUrl = String(storeSelf?.apkUrl || storeSelf?.apkDownloadUrl || "").trim();

      return res.json({
        apps: published,
        storeApk: storeSelf && storeApkUrl
          ? {
              available: true,
              apkUrl: storeApkUrl,
              versionName: String(storeSelf?.versionName || storeSelf?.latestVersionName || ""),
              versionCode: Number(storeSelf?.versionCode || storeSelf?.latestVersionCode || 0),
              sizeBytes: Number(storeSelf?.sizeBytes || storeSelf?.apkFileSize || 0),
              sha256: String(storeSelf?.sha256 || storeSelf?.apkSha256 || ""),
              releaseNotes: String(storeSelf?.releaseNotes || ""),
              publishedAt: Number(storeSelf?.publishedAt || storeSelf?.updatedAt || 0)
            }
          : {
              available: false,
              apkUrl: "",
              versionName: "",
              versionCode: 0,
              sizeBytes: 0,
              sha256: "",
              releaseNotes: "",
              publishedAt: 0
            },
        stats: {
          publishedCount: published.length,
          pendingCount,
          totalDownloads
        }
      });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load store catalog." });
    }
  });

  app.get("/api/store-apk", async (req, res) => {
    try {
      const services = resolveServices();
      const latestUpdatesSnap = await services.db.collection("storeUpdates").doc("latest").get().catch(() => null);
      const cfgSnap = await services.db.collection("storeConfig").doc("androidProduction").get().catch(() => null);
      const legacySnap = await services.db.collection("store_self_update").doc("latest").get().catch(() => null);
      const cfg =
        (latestUpdatesSnap?.exists ? latestUpdatesSnap.data() : null) ||
        (cfgSnap?.exists ? cfgSnap.data() : null) ||
        (legacySnap?.exists ? legacySnap.data() : null) ||
        null;
      const resolvedUrl = String(cfg?.apkUrl || cfg?.apkDownloadUrl || "").trim();
      const versionCode = Number(cfg?.versionCode || cfg?.latestVersionCode || 0);
      if (!cfg || !resolvedUrl || versionCode <= 0) {
        return res.status(404).json({
          available: false,
          error: "MoonAsk Store Android APK has not been published yet."
        });
      }
      if (String(req.query?.verify || "") === "1") {
        const probe = await verifyRemoteApkUrl(resolvedUrl, Number(cfg.sizeBytes || cfg.apkFileSize || 0), { vaultDir });
        if (!probe.ok) {
          return res.status(502).json({
            available: false,
            error: probe.reason || "Published store APK URL failed verification."
          });
        }
      }
      if (String(req.query?.download || "") === "1") {
        return res.redirect(resolvedUrl);
      }
      return res.json({
        available: true,
        apkUrl: resolvedUrl,
        versionName: String(cfg.versionName || cfg.latestVersionName || ""),
        versionCode,
        sizeBytes: Number(cfg.sizeBytes || cfg.apkFileSize || 0),
        sha256: String(cfg.sha256 || cfg.apkSha256 || ""),
        releaseNotes: String(cfg.releaseNotes || ""),
        publishedAt: Number(cfg.publishedAt || cfg.updatedAt || 0)
      });
    } catch (err) {
      return res.status(500).json({ available: false, error: err?.message || "Failed to resolve MoonAsk Store APK." });
    }
  });

  app.get("/api/apps/:appId", async (req, res) => {
    try {
      const { appId } = req.params;
      const services = resolveServices();
      const directSnap = await services.db.collection("apps").doc(appId).get();
      if (directSnap.exists) {
        return res.json({ app: { id: directSnap.id, ...directSnap.data() } });
      }
      const allSnap = await services.db.collection("apps").get();
      const byPkg = allSnap.docs
        .map((d) => ({ id: d.id, ...(d.data() || {}) }))
        .find((a) => a.packageName === appId && isNormalizedPublished(a));
      if (!byPkg) {
        return res.status(404).json({ error: "Application not found." });
      }
      return res.json({ app: byPkg });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load application." });
    }
  });

  app.post("/api/apps/:appId/install-started", async (req, res) => {
    try {
      const { appId } = req.params;
      const services = resolveServices();
      const appRef = services.db.collection("apps").doc(appId);
      const snap = await appRef.get();
      if (!snap.exists) {
        return res.status(404).json({ error: "App not found." });
      }
      const prev = snap.data() || {};
      const nextStarted = Number(prev.installStarted || 0) + 1;
      await appRef.set({ installStarted: nextStarted, updatedAt: Date.now() }, { merge: true });
      return res.json({ installStarted: nextStarted });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to record install tap." });
    }
  });

  app.post("/api/apps/:appId/download", async (req, res) => {
    try {
      const { appId } = req.params;
      const services = resolveServices();
      const appRef = services.db.collection("apps").doc(appId);
      const snap = await appRef.get();
      if (!snap.exists) {
        return res.status(404).json({ error: "App not found." });
      }
      const prev = snap.data() || {};
      const nowMs = Date.now();
      const nextCount = Number(prev.downloads ?? prev.downloadCount ?? 0) + 1;
      const isCompleted = Boolean(req.body?.completed !== false);
      const nextCompleted = isCompleted ? Number(prev.installCompleted || 0) + 1 : Number(prev.installCompleted || 0);
      const dateKey = new Date(nowMs).toISOString().slice(0, 10);

      let nextUnique = Number(prev.uniqueInstallsCount || 0);
      const authHeader = extractBearerToken(req);
      let userUid = String(req.body?.userId || "").trim();
      if (!userUid && authHeader) {
        try {
          const decoded = await services.auth.verifySessionToken(authHeader);
          userUid = decoded?.uid || "";
        } catch (_) {}
      }

      if (isCompleted) {
        const dayDocId = `${appId}__${dateKey}`;
        const daySnap = await services.db.collection("installsByDay").doc(dayDocId).get().catch(() => null);
        const dayPrev = daySnap?.exists ? Number(daySnap.data()?.count || 0) : 0;
        await services.db.collection("installsByDay").doc(dayDocId).set(
          { appId, date: dateKey, count: dayPrev + 1, updatedAt: nowMs },
          { merge: true }
        );
        if (userUid) {
          const uniqId = `${appId}__${userUid}`;
          const uniqSnap = await services.db.collection("uniqueInstalls").doc(uniqId).get().catch(() => null);
          if (!uniqSnap?.exists) {
            await services.db.collection("uniqueInstalls").doc(uniqId).set({ appId, uid: userUid, firstInstalledAt: nowMs });
            nextUnique += 1;
          }
        }
      }

      await appRef.set(
        {
          downloads: nextCount,
          downloadCount: nextCount,
          installCompleted: nextCompleted,
          uniqueInstallsCount: nextUnique,
          updatedAt: nowMs
        },
        { merge: true }
      );
      return res.json({ downloads: nextCount, installCompleted: nextCompleted, uniqueInstallsCount: nextUnique });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to record download." });
    }
  });

  app.get("/api/apps/:appId/reviews", async (req, res) => {
    try {
      const { appId } = req.params;
      const services = resolveServices();
      const revSnap = await services.db.collection("reviews").get();
      const reviews = revSnap.docs
        .map((d) => ({ id: d.id, ...(d.data() || {}) }))
        .filter((r) => r.appId === appId && !r.deleted)
        .sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0));
      return res.json({ reviews });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load reviews." });
    }
  });

  app.post("/api/apps/:appId/reviews", requireAuthMiddleware, async (req, res) => {
    try {
      const { appId } = req.params;
      const rating = Math.max(1, Math.min(5, parseInt(String(req.body?.rating || "5"), 10) || 5));
      const comment = String(req.body?.comment || "").trim();
      if (!comment) {
        return res.status(400).json({ error: "Review comment cannot be empty." });
      }
      const services = resolveServices();
      const revId = `rev_${appId}_${req.userAuth.uid}`;
      const reviewPayload = {
        id: revId,
        appId,
        userId: req.userAuth.uid,
        authorName: req.userAuth.displayName || req.userAuth.email || req.userAuth.phoneNumber || "MoonAsk User",
        rating,
        comment,
        createdAt: Date.now()
      };
      await services.db.collection("reviews").doc(revId).set(reviewPayload);
      return res.json({ review: reviewPayload });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to submit review." });
    }
  });

  app.get("/api/developer/apps", requireAuthMiddleware, async (req, res) => {
    try {
      const services = resolveServices();
      const appsSnap = await services.db.collection("apps").get();
      const mine = appsSnap.docs
        .map((d) => ({ id: d.id, ...(d.data() || {}) }))
        .filter((a) => a.developerId === req.userAuth.uid || a.developerUid === req.userAuth.uid)
        .sort((a, b) => Number(b.updatedAt || 0) - Number(a.updatedAt || 0));
      return res.json({ apps: mine });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load developer apps." });
    }
  });

  app.get("/api/developer/analytics", requireAuthMiddleware, async (req, res) => {
    try {
      const rangeParam = String(req.query?.range || "7d").toLowerCase();
      const daysCount = rangeParam === "90d" ? 90 : rangeParam === "30d" ? 30 : 7;
      const services = resolveServices();
      const appsSnap = await services.db.collection("apps").get();
      const mine = appsSnap.docs
        .map((d) => ({ id: d.id, ...(d.data() || {}) }))
        .filter((a) => a.developerId === req.userAuth.uid || a.developerUid === req.userAuth.uid);
      const myAppIds = new Set(mine.map((a) => a.id));

      const dateKeys = [];
      for (let i = daysCount - 1; i >= 0; i--) {
        dateKeys.push(new Date(Date.now() - i * 86400000).toISOString().slice(0, 10));
      }
      const minDate = dateKeys[0];
      const byDayMap = new Map(dateKeys.map((k) => [k, 0]));

      const daySnap = await services.db.collection("installsByDay").get();
      daySnap.docs.forEach((d) => {
        const rec = d.data() || {};
        if (myAppIds.has(rec.appId) && rec.date >= minDate && byDayMap.has(rec.date)) {
          byDayMap.set(rec.date, (byDayMap.get(rec.date) || 0) + Number(rec.count || 0));
        }
      });

      const installStarted = mine.reduce((sum, a) => sum + Number(a.installStarted || 0), 0);
      const installCompleted = mine.reduce((sum, a) => sum + Number(a.installCompleted ?? a.downloadCount ?? a.downloads ?? 0), 0);
      const uniqueInstallsCount = mine.reduce((sum, a) => sum + Number(a.uniqueInstallsCount || 0), 0);

      return res.json({
        rangeDays: daysCount,
        appsCount: mine.length,
        installStarted,
        installCompleted,
        uniqueInstallsCount,
        earningsUsd: 0,
        dailySeries: dateKeys.map((date) => ({ date, count: byDayMap.get(date) || 0 })),
        apps: mine.map((a) => ({
          id: a.id,
          name: a.name,
          installStarted: Number(a.installStarted || 0),
          installCompleted: Number(a.installCompleted ?? a.downloadCount ?? a.downloads ?? 0),
          uniqueInstallsCount: Number(a.uniqueInstallsCount || 0)
        }))
      });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load developer analytics." });
    }
  });

  app.post("/api/developer/apps", requireAuthMiddleware, async (req, res) => {
    try {
      const appData = req.body?.app || req.body;
      const releaseData = req.body?.release || null;
      if (!appData?.id || !appData?.name || !appData?.packageName) {
        return res.status(400).json({ error: "Valid app ID, name, and package name are required." });
      }

      const directApkUrl = String(appData.apkDownloadUrl || appData.apkUrl || "").trim();
      if (directApkUrl && /^https?:\/\//i.test(directApkUrl)) {
        const probe = await verifyRemoteApkUrl(directApkUrl, Number(appData.fileSizeBytes || appData.sizeBytes || 0), { vaultDir });
        if (!probe.ok) {
          return res.status(400).json({ error: `Publish blocked: ${probe.reason}` });
        }
      } else if (directApkUrl.startsWith("gs://")) {
        return res.status(400).json({ error: "Firebase Storage gs:// URLs are unsupported. Use a direct HTTPS APK URL." });
      }

      const services = resolveServices();
      const isVerifiedAdmin =
        req.userAuth.admin === true &&
        isSuperAdminEmail(req.userAuth.email);
      const nowMs = Date.now();
      const statusLower = isVerifiedAdmin ? "published" : "pending";
      const pubUpper = isVerifiedAdmin ? "PUBLISHED" : "PENDING_REVIEW";

      const safeApp = {
        ...appData,
        apkDownloadUrl: directApkUrl || appData.apkDownloadUrl || "",
        apkUrl: directApkUrl || appData.apkUrl || appData.apkDownloadUrl || "",
        developerId: req.userAuth.uid,
        developerUid: req.userAuth.uid,
        status: statusLower,
        publicationStatus: pubUpper,
        isVisible: isVerifiedAdmin,
        latestPublishedVersionCode: isVerifiedAdmin ? Number(appData.versionCode || 1) : 0,
        isAdminSpecial: false,
        isFeatured: false,
        downloads: Number(appData.downloads || 0),
        downloadCount: Number(appData.downloadCount || 0),
        installStarted: Number(appData.installStarted || 0),
        installCompleted: Number(appData.installCompleted || 0),
        uniqueInstallsCount: Number(appData.uniqueInstallsCount || 0),
        createdAt: appData.createdAt || nowMs,
        updatedAt: nowMs,
        publishedAt: isVerifiedAdmin ? nowMs : 0
      };
      await services.db.collection("apps").doc(safeApp.id).set(safeApp, { merge: true });

      if (releaseData?.id) {
        await services.db.collection("app_releases").doc(releaseData.id).set(
          {
            ...releaseData,
            appId: safeApp.id,
            developerId: req.userAuth.uid,
            status: pubUpper,
            updatedAt: nowMs
          },
          { merge: true }
        );
      }

      // Upgrade user to DEVELOPER role if currently USER
      const userRef = services.db.collection("users").doc(req.userAuth.uid);
      const userSnap = await userRef.get();
      if (!isVerifiedAdmin && userSnap.data()?.role === "USER") {
        await userRef.set({ role: "DEVELOPER", updatedAt: nowMs }, { merge: true });
      }
      await services.db.collection("developer_profiles").doc(req.userAuth.uid).set(
        {
          userId: req.userAuth.uid,
          developerName: safeApp.developerName || req.userAuth.displayName || "MoonAsk Developer",
          contactEmail: safeApp.supportEmail || req.userAuth.email || "",
          updatedAt: nowMs
        },
        { merge: true }
      );

      return res.status(201).json({ app: safeApp });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to submit application." });
    }
  });

  app.delete("/api/developer/apps/:appId", requireAuthMiddleware, async (req, res) => {
    try {
      const { appId } = req.params;
      const services = resolveServices();
      const appRef = services.db.collection("apps").doc(appId);
      const snap = await appRef.get();
      if (!snap.exists) {
        return res.status(404).json({ error: "Application not found." });
      }
      const data = snap.data() || {};
      const isOwner = data.developerId === req.userAuth.uid || data.developerUid === req.userAuth.uid;
      const isAdmin = req.userAuth.admin === true && isSuperAdminEmail(req.userAuth.email);
      if (!isOwner && !isAdmin) {
        return res.status(403).json({ error: "You can only delete your own applications." });
      }
      await appRef.delete();
      return res.json({ deleted: true, appId });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to delete application." });
    }
  });

  // ============================================================
  // Super Admin Authentication & Management APIs
  // ============================================================
  app.post("/api/admin/login", async (req, res) => {
    try {
      const rawEmail = typeof req.body?.email === "string" ? req.body.email.trim().toLowerCase() : "";
      const rawPassword = typeof req.body?.password === "string" ? req.body.password : "";

      if (!rawEmail || !rawPassword || rawEmail.length > 254 || rawPassword.length > 256) {
        return res.status(400).json({
          authorized: false,
          error: "Valid administrator email and password are required."
        });
      }

      const attemptKey = resolveAttemptKey(req, rawEmail);
      const lockoutSeconds = getLockoutRemainingSeconds(attemptKey);
      if (lockoutSeconds > 0) {
        res.set("Retry-After", String(lockoutSeconds));
        return res.status(429).json({
          authorized: false,
          error: `Too many failed administrator login attempts. Try again in ${lockoutSeconds} seconds.`
        });
      }

      if (!isSuperAdminPasswordConfigured()) {
        return res.status(503).json({
          authorized: false,
          error: "Super Admin server login is not configured. Set SUPER_ADMIN_PASSWORD in server environment secrets."
        });
      }

      const emailMatches = isSuperAdminEmail(rawEmail);
      const passwordMatches = verifySuperAdminPassword(rawPassword);

      if (!emailMatches || !passwordMatches) {
        const lockedSec = recordLoginFailure(attemptKey);
        if (lockedSec > 0) {
          res.set("Retry-After", String(lockedSec));
          return res.status(429).json({
            authorized: false,
            error: `Too many failed administrator login attempts. Try again in ${lockedSec} seconds.`
          });
        }
        return res.status(401).json({
          authorized: false,
          error: "Invalid administrator credentials."
        });
      }

      loginAttempts.delete(attemptKey);
      const services = resolveServices();
      const provisioned = await provisionSuperAdminAccount(
        {
          email: rawEmail,
          password: String(process.env.SUPER_ADMIN_PASSWORD || "").trim() || rawPassword,
          role: "SUPER_ADMIN",
          grantedBy: "server-admin-login"
        },
        services
      );

      if (isFirebaseAdminConfigured()) {
        syncFirebaseAdminClaimsAndDocs({
          email: provisioned.email,
          password: String(process.env.SUPER_ADMIN_PASSWORD || "").trim() || rawPassword,
          grantedBy: "server-admin-login"
        }).catch(() => {});
      }

      const adminDisplayName = provisioned.email.startsWith("uddinsknijam102")
        ? "SK Nijam (Super Admin)"
        : "MoonAsk Super Admin";
      const sessionToken = await services.auth.createSessionToken({
        uid: provisioned.uid,
        email: provisioned.email,
        displayName: adminDisplayName,
        role: provisioned.role,
        "super-admin": true,
        admin: true,
        superAdmin: true,
        email_verified: true
      });

      res.set("Cache-Control", "no-store");
      return res.json({
        authorized: true,
        uid: provisioned.uid,
        email: provisioned.email,
        role: provisioned.role,
        claims: provisioned.claims,
        permissions: provisioned.permissions || SUPER_ADMIN_PERMISSIONS,
        sessionToken
      });
    } catch (err) {
      const status = err?.statusCode || 500;
      return res.status(status).json({
        authorized: false,
        error: err?.message || "Administrator authentication failed."
      });
    }
  });

  app.post("/api/admin/verify-firebase-token", async (req, res) => {
    try {
      const idToken = extractBearerToken(req) || String(req.body?.idToken || "").trim();
      const decoded = await verifyFirebaseIdToken(idToken);
      const email = String(decoded?.email || "").trim().toLowerCase();
      if (decoded?.email_verified !== true || !email || !isSuperAdminEmail(email)) {
        return res.status(403).json({
          authorized: false,
          error: `Forbidden: Administrator access is restricted exclusively to ${getSuperAdminEmails().join(", ")}.`
        });
      }

      const services = resolveServices();
      const provisioned = await provisionSuperAdminAccount(
        { uid: decoded.uid, email, role: "SUPER_ADMIN", grantedBy: "firebase-id-token" },
        services
      );
      syncFirebaseAdminClaimsAndDocs({
        uid: decoded.uid,
        email,
        displayName: decoded.name || "",
        grantedBy: "firebase-id-token"
      }).catch(() => {});

      const sessionToken = await services.auth.createSessionToken({
        uid: provisioned.uid,
        email: provisioned.email,
        displayName: decoded.name || "MoonAsk Super Admin",
        role: provisioned.role,
        "super-admin": true,
        admin: true,
        superAdmin: true,
        email_verified: true
      });

      res.set("Cache-Control", "no-store");
      return res.json({
        authorized: true,
        uid: provisioned.uid,
        email: provisioned.email,
        role: provisioned.role,
        claims: provisioned.claims,
        permissions: provisioned.permissions || SUPER_ADMIN_PERMISSIONS,
        sessionToken
      });
    } catch (err) {
      const status = err?.statusCode || 403;
      return res.status(status).json({
        authorized: false,
        error: err?.message || "Access Denied"
      });
    }
  });

  app.post("/api/admin/verify-claims", async (req, res) => {
    try {
      const token = extractBearerToken(req) || String(req.body?.sessionToken || req.body?.token || "").trim();
      const services = resolveServices();
      const verified = await verifyAdminSessionToken(token, services);
      const primaryEmail = getSuperAdminEmail();
      if (verified.email.toLowerCase() !== primaryEmail) {
        return res.status(403).json({
          authorized: false,
          error: `Forbidden: /admin dashboard claims require primary Super Admin '${primaryEmail}'.`
        });
      }
      if (
        !(verified.claims?.["super-admin"] === true || verified.claims?.admin === true) ||
        verified.role !== "SUPER_ADMIN"
      ) {
        return res.status(403).json({
          authorized: false,
          error: "Forbidden: Verified 'super-admin' custom claims are required."
        });
      }
      return res.json({
        authorized: true,
        uid: verified.uid,
        email: verified.email,
        role: verified.role,
        claims: verified.claims,
        provisioned: true
      });
    } catch (err) {
      const status = err?.statusCode || 403;
      return res.status(status).json({
        authorized: false,
        error: err?.message || "Admin claim verification denied"
      });
    }
  });

  app.post("/api/admin/verify-session", async (req, res) => {
    try {
      const token = extractBearerToken(req) || String(req.body?.sessionToken || req.body?.token || "").trim();
      const services = resolveServices();
      const verified = await verifyAdminSessionToken(token, services);
      const permissions =
        Array.isArray(verified.adminRecord?.permissions) && verified.adminRecord.permissions.length > 0
          ? verified.adminRecord.permissions
          : [...SUPER_ADMIN_PERMISSIONS];
      return res.json({
        authorized: true,
        uid: verified.uid,
        email: verified.email,
        role: verified.role,
        claims: verified.claims,
        permissions
      });
    } catch (err) {
      const status = err?.statusCode || 403;
      return res.status(status).json({
        authorized: false,
        error: err?.message || "Access Denied"
      });
    }
  });

  app.post("/api/admin/assign-admin-role", async (req, res) => {
    try {
      const services = resolveServices();
      const expectedSecret = (process.env.ADMIN_BOOTSTRAP_SECRET || "").trim();
      const providedSecret = String(req.headers["x-bootstrap-secret"] || "").trim();
      const hasValidBootstrapSecret =
        expectedSecret.length >= 16 && constantTimeSecretEquals(providedSecret, expectedSecret);

      let grantedBy = "server-bootstrap-secret";
      if (!hasValidBootstrapSecret) {
        const bearerToken = extractBearerToken(req);
        const verifiedCaller = await verifyAdminSessionToken(bearerToken, services);
        grantedBy = verifiedCaller.email || verifiedCaller.uid;
      }

      const targetEmail = String(req.body?.email || getSuperAdminEmail()).trim().toLowerCase();
      const assigned = await assignAdminRoleByEmail(targetEmail, services, { grantedBy });
      if (isFirebaseAdminConfigured()) {
        syncFirebaseAdminClaimsAndDocs({
          email: assigned.email,
          grantedBy
        }).catch(() => {});
      }
      return res.json({
        assigned: true,
        ...assigned
      });
    } catch (err) {
      const status = err?.statusCode || 500;
      return res.status(status).json({
        assigned: false,
        error: err?.message || "Failed to assign admin role."
      });
    }
  });

  app.get("/api/admin/dashboard-data", requireAdminMiddleware, async (_req, res) => {
    try {
      const services = resolveServices();
      const [usersSnap, devsSnap, appsSnap, reportsSnap, reviewsSnap, actionsSnap, adminsSnap, specialSnap, selfUpdateSnap] =
        await Promise.all([
          services.db.collection("users").get(),
          services.db.collection("developer_profiles").get(),
          services.db.collection("apps").get(),
          services.db.collection("reports").get(),
          services.db.collection("reviews").get(),
          services.db.collection("admin_actions").get(),
          services.db.collection("admins").get(),
          services.db.collection("storeConfig").doc("specialAccess").get(),
          services.db.collection("storeConfig").doc("androidProduction").get()
        ]);
      return res.json({
        users: usersSnap.docs.map((d) => {
          const { passwordHash: _omit, ...rest } = d.data() || {};
          return { uid: d.id, ...rest };
        }),
        developers: devsSnap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) })),
        apps: appsSnap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) })),
        reports: reportsSnap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) })),
        reviews: reviewsSnap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) })),
        auditLogs: actionsSnap.docs
          .map((d) => ({ id: d.id, ...(d.data() || {}) }))
          .sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0)),
        admins: adminsSnap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) })),
        specialAccess: specialSnap.exists ? specialSnap.data() : { adminSpecialPasscode: "7996" },
        selfUpdate: selfUpdateSnap.exists ? selfUpdateSnap.data() : null
      });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load admin dashboard data." });
    }
  });

  app.get("/api/admin/overview", requireAdminMiddleware, async (_req, res) => {
    try {
      const services = resolveServices();
      const [usersSnap, devsSnap, appsSnap, releasesSnap] = await Promise.all([
        services.db.collection("users").get(),
        services.db.collection("developer_profiles").get(),
        services.db.collection("apps").get(),
        services.db.collection("app_releases").get()
      ]);

      const users = usersSnap.docs.map((d) => d.data());
      const devIds = new Set();
      devsSnap.docs.forEach((d) => devIds.add(d.data()?.userId || d.id));
      users.forEach((u) => {
        if (String(u.role || "").toUpperCase() === "DEVELOPER") devIds.add(u.uid);
      });
      appsSnap.docs.forEach((d) => {
        const devId = d.data()?.developerId;
        if (devId) devIds.add(devId);
      });

      let pendingApprovals = 0;
      let publishedApplications = 0;
      let rejectedApplications = 0;
      let totalDownloads = 0;

      appsSnap.docs.forEach((d) => {
        const data = d.data() || {};
        const status = String(data.publicationStatus || data.status || "").toUpperCase();
        if (status === "PENDING" || status === "PENDING_REVIEW") pendingApprovals += 1;
        else if (status === "PUBLISHED") publishedApplications += 1;
        else if (status === "REJECTED") rejectedApplications += 1;
        totalDownloads += Number(data.downloadCount ?? data.downloads ?? 0);
      });

      return res.json({
        totalRegisteredUsers: users.length,
        totalDevelopers: devIds.size,
        totalUploadedApks: releasesSnap.size > 0 ? releasesSnap.size : appsSnap.size,
        pendingApkApprovals: pendingApprovals,
        publishedApplications,
        rejectedApplications,
        totalDownloads
      });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load admin overview." });
    }
  });

  app.post("/api/admin/apps/:appId/status", requireAdminMiddleware, async (req, res) => {
    try {
      const { appId } = req.params;
      const action = String(req.body?.status || req.body?.action || "").trim().toUpperCase();
      const reason = String(req.body?.reason || "").trim();

      const statusMap = {
        APPROVED: { status: "approved", publicationStatus: "APPROVED" },
        APPROVE: { status: "approved", publicationStatus: "APPROVED" },
        PUBLISHED: { status: "published", publicationStatus: "PUBLISHED" },
        PUBLISH: { status: "published", publicationStatus: "PUBLISHED" },
        DRAFT: { status: "draft", publicationStatus: "DRAFT" },
        UNPUBLISH: { status: "draft", publicationStatus: "DRAFT" },
        SUSPENDED: { status: "suspended", publicationStatus: "SUSPENDED" },
        SUSPEND: { status: "suspended", publicationStatus: "SUSPENDED" },
        REJECTED: { status: "rejected", publicationStatus: "REJECTED" },
        REJECT: { status: "rejected", publicationStatus: "REJECTED" },
        CHANGES_REQUESTED: { status: "changes_requested", publicationStatus: "CHANGES_REQUESTED" }
      };

      const target = statusMap[action];
      if (!target) {
        return res.status(400).json({ error: `Unsupported app moderation status '${action}'.` });
      }

      const services = resolveServices();
      const nowMs = Date.now();
      const appRef = services.db.collection("apps").doc(appId);
      const appSnap = await appRef.get();
      if (!appSnap.exists) {
        return res.status(404).json({ error: `App '${appId}' not found.` });
      }
      const prevData = appSnap.data() || {};

      if (target.publicationStatus === "PUBLISHED") {
        const apkDownloadUrl = String(prevData.apkDownloadUrl || prevData.apkUrl || "").trim();
        const storagePath = String(prevData.apkStoragePath || prevData.storagePath || prevData.storageBucketKey || "").trim();
        const isBundledAsset = apkDownloadUrl.startsWith("asset://companion_apks/");
        if (apkDownloadUrl.startsWith("gs://") || /firebasestorage\.googleapis\.com/i.test(apkDownloadUrl)) {
          return res.status(400).json({
            error: "Publish blocked: Firebase Storage URLs are disabled. Provide a direct HTTPS APK URL."
          });
        }
        if (/^https?:\/\//i.test(apkDownloadUrl)) {
          const probe = await verifyRemoteApkUrl(apkDownloadUrl, Number(prevData.fileSizeBytes || 0), { vaultDir });
          if (!probe.ok) {
            return res.status(400).json({
              error: `Publish blocked: ${probe.reason}`
            });
          }
        } else if (!isBundledAsset && !apkDownloadUrl && !storagePath) {
          return res.status(400).json({
            error: "Publish blocked: App record is missing a direct HTTPS APK URL."
          });
        }
      }

      const isNowVisible = target.publicationStatus === "PUBLISHED" || target.publicationStatus === "APPROVED";
      const updatePayload = {
        status: target.status,
        publicationStatus: target.publicationStatus,
        isVisible: isNowVisible,
        rejectionReason: isNowVisible ? "" : reason,
        updatedAt: nowMs
      };
      if (isNowVisible) {
        updatePayload.publishedAt = nowMs;
        updatePayload.latestPublishedVersionCode = Number(prevData.versionCode || prevData.latestPublishedVersionCode || 1) || 1;
      } else {
        updatePayload.latestPublishedVersionCode = 0;
      }
      await appRef.set(updatePayload, { merge: true });
      if (services.rtdb) {
        await services.rtdb.ref(`apps/${appId}`).update({
          ...prevData,
          ...updatePayload,
          id: appId
        }).catch(() => {});
      }

      const currentReleaseId = String(prevData.currentReleaseId || "").trim();
      if (currentReleaseId) {
        await services.db.collection("app_releases").doc(currentReleaseId).set(
          {
            status: target.publicationStatus,
            rejectionReason: updatePayload.rejectionReason,
            reviewedBy: req.adminAuth.email,
            updatedAt: nowMs,
            ...(target.publicationStatus === "PUBLISHED" ? { publishedAt: nowMs } : {})
          },
          { merge: true }
        );
      }

      const auditId = `act_${nowMs}`;
      await services.db.collection("admin_actions").doc(auditId).set({
        id: auditId,
        adminUid: req.adminAuth.uid,
        adminEmail: req.adminAuth.email,
        actionType: action,
        targetType: "APP",
        targetId: appId,
        previousState: String(prevData.publicationStatus || prevData.status || ""),
        newState: target.publicationStatus,
        note: reason || `Admin set status to ${target.publicationStatus}`,
        createdAt: nowMs
      });

      return res.json({
        updated: true,
        appId,
        ...target
      });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update app status." });
    }
  });

  app.post("/api/admin/users/:uid/role", requireAdminMiddleware, async (req, res) => {
    try {
      const { uid } = req.params;
      const requestedRole = String(req.body?.role || "").trim().toUpperCase();
      if (requestedRole !== "USER" && requestedRole !== "DEVELOPER") {
        return res.status(403).json({
          error: "Forbidden: Admin privileges cannot be assigned through user management."
        });
      }

      const services = resolveServices();
      const userSnap = await services.db.collection("users").doc(uid).get();
      const targetEmail = String(userSnap.data()?.email || "").trim().toLowerCase();
      if (isSuperAdminEmail(targetEmail)) {
        return res.status(403).json({
          error: "Super Admin account role cannot be modified."
        });
      }

      const nowMs = Date.now();
      await services.db.collection("users").doc(uid).set(
        { role: requestedRole, updatedAt: nowMs },
        { merge: true }
      );

      return res.json({ updated: true, uid, role: requestedRole });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update user role." });
    }
  });

  app.post("/api/admin/users/:uid/block", requireAdminMiddleware, async (req, res) => {
    try {
      const { uid } = req.params;
      const blocked = Boolean(req.body?.blocked);
      const services = resolveServices();
      const userSnap = await services.db.collection("users").doc(uid).get();
      const targetEmail = String(userSnap.data()?.email || "").trim().toLowerCase();
      if (isSuperAdminEmail(targetEmail)) {
        return res.status(403).json({ error: "Super Admin account cannot be blocked." });
      }

      const nowMs = Date.now();
      await services.db.collection("users").doc(uid).set(
        { isBlocked: blocked, updatedAt: nowMs },
        { merge: true }
      );
      if (blocked && typeof services.auth?.revokeUserTokens === "function") {
        await services.auth.revokeUserTokens(uid);
      }

      return res.json({ updated: true, uid, isBlocked: blocked });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update user block status." });
    }
  });

  app.post("/api/admin/users/:uid/force-logout", requireAdminMiddleware, async (req, res) => {
    try {
      const { uid } = req.params;
      const reason = String(req.body?.reason || "Terminated by Super Admin").trim();
      const services = resolveServices();
      const userRef = services.db.collection("users").doc(uid);
      const userSnap = await userRef.get();
      const targetEmail = String(userSnap.data()?.email || "").trim().toLowerCase();
      if (isSuperAdminEmail(targetEmail) || uid === req.adminAuth.uid) {
        return res.status(403).json({ error: "Super Admin account cannot be forced out." });
      }
      const nowMs = Date.now();
      await userRef.set(
        {
          forceLogoutAt: nowMs,
          sessionRevokedAt: nowMs,
          forcedLogoutBy: req.adminAuth.email,
          forceLogoutReason: reason,
          updatedAt: nowMs
        },
        { merge: true }
      );
      if (typeof services.auth?.revokeUserTokens === "function") {
        await services.auth.revokeUserTokens(uid);
      }
      if (isFirebaseAdminConfigured()) {
        const fbState = initializeFirebaseAdmin();
        if (fbState.initialized && fbState.admin) {
          await fbState.admin.auth().revokeRefreshTokens(uid).catch(() => {});
          await fbState.admin.firestore().collection("users").doc(uid).set(
            {
              forceLogoutAt: nowMs,
              sessionRevokedAt: nowMs,
              forcedLogoutBy: req.adminAuth.email,
              forceLogoutReason: reason,
              updatedAt: nowMs
            },
            { merge: true }
          ).catch(() => {});
        }
      }
      const auditId = `act_${nowMs}`;
      await services.db.collection("admin_actions").doc(auditId).set({
        id: auditId,
        adminUid: req.adminAuth.uid,
        adminEmail: req.adminAuth.email,
        actionType: "FORCE_LOGOUT_USER",
        targetType: "USER",
        targetId: uid,
        newState: `forceLogoutAt=${nowMs}`,
        note: reason,
        createdAt: nowMs
      });
      return res.json({ forcedLogout: true, uid, forceLogoutAt: nowMs });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to force log out user." });
    }
  });

  app.delete("/api/admin/users/:uid", requireAdminMiddleware, async (req, res) => {
    try {
      const { uid } = req.params;
      const services = resolveServices();
      const userRef = services.db.collection("users").doc(uid);
      const userSnap = await userRef.get();
      const targetEmail = String(userSnap.data()?.email || "").trim().toLowerCase();
      if (isSuperAdminEmail(targetEmail) || uid === req.adminAuth.uid) {
        return res.status(403).json({ error: "Protected Super Admin account cannot be deleted." });
      }
      if (typeof services.auth?.revokeUserTokens === "function") {
        await services.auth.revokeUserTokens(uid);
      }
      await userRef.delete();
      await services.db.collection("developer_profiles").doc(uid).delete().catch(() => {});
      await services.db.collection("admins").doc(uid).delete().catch(() => {});
      if (isFirebaseAdminConfigured()) {
        const fbState = initializeFirebaseAdmin();
        if (fbState.initialized && fbState.admin) {
          await fbState.admin.auth().revokeRefreshTokens(uid).catch(() => {});
          await fbState.admin.auth().deleteUser(uid).catch(() => {});
          await fbState.admin.firestore().collection("users").doc(uid).delete().catch(() => {});
          await fbState.admin.firestore().collection("developers").doc(uid).delete().catch(() => {});
          await fbState.admin.firestore().collection("admins").doc(uid).delete().catch(() => {});
        }
      }
      const nowMs = Date.now();
      const auditId = `act_${nowMs}`;
      await services.db.collection("admin_actions").doc(auditId).set({
        id: auditId,
        adminUid: req.adminAuth.uid,
        adminEmail: req.adminAuth.email,
        actionType: "DELETE_USER",
        targetType: "USER",
        targetId: uid,
        newState: "DELETED",
        note: `Deleted account ${targetEmail || uid}`,
        createdAt: nowMs
      });
      return res.json({ deleted: true, uid });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to delete user account." });
    }
  });

  app.post("/api/admin/developers/:developerId/verify", requireAdminMiddleware, async (req, res) => {
    try {
      const { developerId } = req.params;
      const isVerified = Boolean(req.body?.isVerified);
      const services = resolveServices();
      await services.db.collection("developer_profiles").doc(developerId).set(
        {
          userId: developerId,
          isVerified,
          verifiedBy: req.adminAuth.email,
          updatedAt: Date.now()
        },
        { merge: true }
      );
      return res.json({ updated: true, developerId, isVerified });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update developer verification." });
    }
  });

  app.post("/api/admin/apps/:appId/feature", requireAdminMiddleware, async (req, res) => {
    try {
      const { appId } = req.params;
      const isFeatured = Boolean(req.body?.isFeatured);
      const services = resolveServices();
      const nowMs = Date.now();
      await services.db.collection("apps").doc(appId).set({ isFeatured, updatedAt: nowMs }, { merge: true });
      const auditId = `act_${nowMs}`;
      await services.db.collection("admin_actions").doc(auditId).set({
        id: auditId,
        adminUid: req.adminAuth.uid,
        adminEmail: req.adminAuth.email,
        actionType: isFeatured ? "FEATURE_APP" : "UNFEATURE_APP",
        targetType: "APP",
        targetId: appId,
        newState: String(isFeatured),
        note: `Admin set isFeatured=${isFeatured}`,
        createdAt: nowMs
      });
      return res.json({ updated: true, appId, isFeatured });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update featured flag." });
    }
  });

  app.post("/api/admin/apps/:appId/special", requireAdminMiddleware, async (req, res) => {
    try {
      const { appId } = req.params;
      const isAdminSpecial = Boolean(req.body?.isAdminSpecial);
      const specialAccessPasscode = String(req.body?.passcode || req.body?.specialAccessPasscode || "").trim();
      const services = resolveServices();
      const nowMs = Date.now();
      await services.db.collection("apps").doc(appId).set(
        { isAdminSpecial, specialAccessPasscode, updatedAt: nowMs },
        { merge: true }
      );
      const auditId = `act_${nowMs}`;
      await services.db.collection("admin_actions").doc(auditId).set({
        id: auditId,
        adminUid: req.adminAuth.uid,
        adminEmail: req.adminAuth.email,
        actionType: "SET_SPECIAL_APP",
        targetType: "APP",
        targetId: appId,
        newState: `special=${isAdminSpecial}`,
        note: "Updated Special App access policy",
        createdAt: nowMs
      });
      return res.json({ updated: true, appId, isAdminSpecial });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update special app settings." });
    }
  });

  app.delete("/api/admin/apps/:appId", requireAdminMiddleware, async (req, res) => {
    try {
      const { appId } = req.params;
      const services = resolveServices();
      const appRef = services.db.collection("apps").doc(appId);
      const appSnap = await appRef.get();
      if (!appSnap.exists) {
        return res.status(404).json({ error: `App '${appId}' not found.` });
      }
      await appRef.delete();
      const nowMs = Date.now();
      const auditId = `act_${nowMs}`;
      await services.db.collection("admin_actions").doc(auditId).set({
        id: auditId,
        adminUid: req.adminAuth.uid,
        adminEmail: req.adminAuth.email,
        actionType: "DELETE_APP",
        targetType: "APP",
        targetId: appId,
        newState: "DELETED",
        note: "App permanently removed by Super Admin",
        createdAt: nowMs
      });
      return res.json({ deleted: true, appId });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to delete app." });
    }
  });

  app.post("/api/admin/reports/:reportId/resolve", requireAdminMiddleware, async (req, res) => {
    try {
      const { reportId } = req.params;
      const resolution = String(req.body?.status || "RESOLVED").trim().toUpperCase();
      if (!["RESOLVED", "DISMISSED", "SUSPENDED_APP"].includes(resolution)) {
        return res.status(400).json({ error: `Invalid report resolution '${resolution}'.` });
      }
      const services = resolveServices();
      const nowMs = Date.now();
      const repRef = services.db.collection("reports").doc(reportId);
      const repSnap = await repRef.get();
      if (!repSnap.exists) {
        return res.status(404).json({ error: `Report '${reportId}' not found.` });
      }
      await repRef.set(
        { status: resolution, reviewedBy: req.adminAuth.email, reviewedAt: nowMs, updatedAt: nowMs },
        { merge: true }
      );
      if (resolution === "SUSPENDED_APP") {
        const appId = String(repSnap.data()?.appId || "").trim();
        if (appId) {
          await services.db.collection("apps").doc(appId).set(
            {
              status: "suspended",
              publicationStatus: "SUSPENDED",
              rejectionReason: "Suspended due to abuse report",
              updatedAt: nowMs
            },
            { merge: true }
          );
        }
      }
      return res.json({ updated: true, reportId, status: resolution });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to resolve report." });
    }
  });

  app.delete("/api/admin/reviews/:reviewId", requireAdminMiddleware, async (req, res) => {
    try {
      const { reviewId } = req.params;
      const services = resolveServices();
      await services.db.collection("reviews").doc(reviewId).delete();
      const nowMs = Date.now();
      const auditId = `act_${nowMs}`;
      await services.db.collection("admin_actions").doc(auditId).set({
        id: auditId,
        adminUid: req.adminAuth.uid,
        adminEmail: req.adminAuth.email,
        actionType: "DELETE_REVIEW",
        targetType: "REVIEW",
        targetId: reviewId,
        newState: "DELETED",
        note: "Moderated review deleted by Super Admin",
        createdAt: nowMs
      });
      return res.json({ deleted: true, reviewId });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to delete review." });
    }
  });

  app.post("/api/admin/store-config/passcode", requireAdminMiddleware, async (req, res) => {
    try {
      const passcode = String(req.body?.passcode || "").trim();
      if (!passcode || passcode.length < 4 || passcode.length > 64) {
        return res.status(400).json({ error: "Passcode must be between 4 and 64 characters." });
      }
      const services = resolveServices();
      const nowMs = Date.now();
      await services.db.collection("storeConfig").doc("specialAccess").set(
        {
          passcode,
          adminSpecialPasscode: passcode,
          updatedBy: req.adminAuth.email,
          updatedAt: nowMs
        },
        { merge: true }
      );
      return res.json({ updated: true, passcode });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update global passcode." });
    }
  });

  app.post("/api/admin/store-config/self-update", requireAdminMiddleware, async (req, res) => {
    try {
      const versionName = String(req.body?.versionName || req.body?.latestVersionName || "").trim();
      const versionCode = parseInt(String(req.body?.versionCode || req.body?.latestVersionCode || "0"), 10);
      const apkUrl = String(req.body?.apkUrl || "").trim();
      const requestedSizeBytes = Number(req.body?.sizeBytes || req.body?.apkFileSize || 0);
      if (!versionName || !Number.isInteger(versionCode) || versionCode <= 0 || !apkUrl) {
        return res.status(400).json({ error: "Provide versionName, integer versionCode > 0, and direct HTTPS apkUrl." });
      }

      const probe = await verifyRemoteApkUrl(apkUrl, requestedSizeBytes, { vaultDir });
      if (!probe.ok) {
        return res.status(400).json({ error: `Publish blocked: ${probe.reason}` });
      }

      const services = resolveServices();
      const nowMs = Date.now();
      const finalSizeBytes = Number(probe.sizeBytes || requestedSizeBytes || 0);
      const sha256 = String(req.body?.sha256 || req.body?.apkSha256 || "").trim();
      const releaseNotes = String(req.body?.releaseNotes || "").trim();
      const payload = {
        packageName: "com.moonask.store",
        versionName,
        latestVersionName: versionName,
        versionCode,
        latestVersionCode: versionCode,
        apkUrl,
        apkDownloadUrl: apkUrl,
        sizeBytes: finalSizeBytes,
        apkFileSize: finalSizeBytes,
        sha256,
        apkSha256: sha256,
        releaseNotes,
        isMandatory: Boolean(req.body?.isMandatory),
        status: "published",
        publishedAt: nowMs,
        publishedBy: req.adminAuth.email,
        updatedAt: nowMs
      };
      await services.db.collection("storeUpdates").doc("latest").set(payload, { merge: true });
      await services.db.collection("storeConfig").doc("androidProduction").set(payload, { merge: true });
      await services.db.collection("store_self_update").doc("latest").set({ id: "latest", ...payload }, { merge: true });
      return res.json({ published: true, selfUpdate: payload });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to publish store self-update." });
    }
  });

  app.post("/api/admin/users/:uid/free-upload", requireAdminMiddleware, async (req, res) => {
    try {
      const { uid } = req.params;
      const allowFreeUpload = Boolean(req.body?.allowFreeUpload);
      const services = resolveServices();
      const nowMs = Date.now();
      await services.db.collection("users").doc(uid).set(
        { allowFreeUpload, hasFreeUpload: allowFreeUpload, updatedAt: nowMs },
        { merge: true }
      );
      return res.json({ updated: true, uid, allowFreeUpload });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to update free upload flag." });
    }
  });

  app.get("/api/admin/admins", requireAdminMiddleware, async (_req, res) => {
    try {
      const services = resolveServices();
      const snap = await services.db.collection("admins").get();
      return res.json({
        admins: snap.docs.map((d) => ({ id: d.id, ...(d.data() || {}) }))
      });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load admin directory." });
    }
  });

  app.post("/api/admin/admins/:uid/revoke", requireAdminMiddleware, async (req, res) => {
    try {
      const { uid } = req.params;
      const services = resolveServices();
      const targetSnap = await services.db.collection("admins").doc(uid).get();
      const targetEmail = String(targetSnap.data()?.email || "").trim().toLowerCase();
      if (isSuperAdminEmail(targetEmail)) {
        return res.status(403).json({ error: "Primary Super Admin access cannot be revoked." });
      }
      await services.db.collection("admins").doc(uid).set(
        { active: false, revoked: true, updatedAt: Date.now() },
        { merge: true }
      );
      return res.json({ revoked: true, uid });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to revoke admin record." });
    }
  });

  app.get("/api/admin/audit-logs", requireAdminMiddleware, async (_req, res) => {
    try {
      const services = resolveServices();
      const snap = await services.db.collection("admin_actions").get();
      const logs = snap.docs
        .map((d) => ({ id: d.id, ...(d.data() || {}) }))
        .sort((a, b) => Number(b.createdAt || 0) - Number(a.createdAt || 0));
      return res.json({ logs });
    } catch (err) {
      return res.status(500).json({ error: err?.message || "Failed to load audit logs." });
    }
  });

  app.all("/api/admin/*", requireAdminMiddleware, (_req, res) => {
    return res.status(404).json({ authorized: true, error: "Unknown admin API endpoint." });
  });

  // Serve stored APK/icon artifacts from local vault directory
  app.use("/vault", express.static(vaultDir, { dotfiles: "deny" }));

  // Static hosting for MoonAsk Web Portal + clean SPA route fallback
  app.use(express.static(PUBLIC_DIR, { dotfiles: "deny" }));
  app.get(["/admin", "/admin/*"], (_req, res) => {
    res.set("Cache-Control", "no-store, no-cache, must-revalidate, private");
    res.sendFile(path.join(PUBLIC_DIR, "index.html"));
  });
  app.get(["/developer", "/developer/*", "/discover", "/app/*"], (_req, res) => {
    res.sendFile(path.join(PUBLIC_DIR, "index.html"));
  });

  return app;
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === __filename;
if (isMain) {
  const port = Number(process.env.PORT || 8080);
  const services = getDefaultServices();
  const fbAdminState = initializeFirebaseAdmin();
  if (isSuperAdminPasswordConfigured()) {
    for (const email of getSuperAdminEmails()) {
      provisionSuperAdminAccount(
        { email, role: "SUPER_ADMIN", grantedBy: "server-startup" },
        services
      ).catch(() => {});
    }
    if (fbAdminState.initialized) {
      provisionAllFirebaseAdmins().catch(() => {});
    }
  }
  const app = createServerApp(services);
  app.listen(port, () => {
    console.log(`MoonAsk Store Server listening on http://localhost:${port}`);
  });
}

export { createSessionToken };
