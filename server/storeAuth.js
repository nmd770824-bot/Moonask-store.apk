import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";

export const DEFAULT_SUPER_ADMIN_EMAIL = "uddinsknijam102@gmail.com";
export const SECONDARY_SUPER_ADMIN_EMAIL = "nmd770824@gmail.com";
export const DEFAULT_SUPER_ADMIN_EMAILS = [
  DEFAULT_SUPER_ADMIN_EMAIL,
  SECONDARY_SUPER_ADMIN_EMAIL
];

export const SUPER_ADMIN_PERMISSIONS = [
  "APPROVE_APPS",
  "REJECT_APPS",
  "SUSPEND_APPS",
  "DELETE_APPS",
  "MANAGE_USERS",
  "MANAGE_DEVELOPERS",
  "MANAGE_PASSCODES",
  "MANAGE_SELF_UPDATE",
  "MANAGE_REVIEWS",
  "MANAGE_REPORTS",
  "MANAGE_ADMINS",
  "VIEW_AUDIT_LOGS"
];

const FALLBACK_SESSION_SECRET = crypto.randomBytes(32).toString("hex");

function getSessionSecret() {
  const configured = String(process.env.MOONASK_SESSION_SECRET || process.env.SESSION_SECRET || "").trim();
  return configured.length >= 16 ? configured : FALLBACK_SESSION_SECRET;
}

export function getSuperAdminEmail() {
  const configured = String(process.env.SUPER_ADMIN_EMAIL || DEFAULT_SUPER_ADMIN_EMAIL)
    .trim()
    .toLowerCase();
  return configured || DEFAULT_SUPER_ADMIN_EMAIL;
}

export function getSuperAdminEmails() {
  const configuredList = String(process.env.SUPER_ADMIN_EMAILS || "")
    .split(",")
    .map((e) => e.trim().toLowerCase())
    .filter(Boolean);
  const configuredPrimary = String(process.env.SUPER_ADMIN_EMAIL || "")
    .trim()
    .toLowerCase();
  const base = configuredList.length > 0 ? configuredList : DEFAULT_SUPER_ADMIN_EMAILS;
  const combined = configuredPrimary ? [configuredPrimary, ...base] : base;
  return Array.from(new Set(combined));
}

export function isSuperAdminEmail(email) {
  const normalized = String(email || "").trim().toLowerCase();
  if (!normalized) return false;
  return getSuperAdminEmails().some((allowed) => constantTimeSecretEquals(normalized, allowed));
}

export function constantTimeSecretEquals(a, b) {
  if (typeof a !== "string" || typeof b !== "string") return false;
  const digestA = crypto.createHash("sha256").update(a, "utf8").digest();
  const digestB = crypto.createHash("sha256").update(b, "utf8").digest();
  return crypto.timingSafeEqual(digestA, digestB);
}

export function isSuperAdminPasswordConfigured() {
  const plain = String(process.env.SUPER_ADMIN_PASSWORD || "").trim();
  const hashed = String(process.env.SUPER_ADMIN_PASSWORD_HASH || "").trim();
  return Boolean(plain || hashed);
}

export function verifyHashString(candidate, storedHash) {
  if (typeof candidate !== "string" || !candidate || typeof storedHash !== "string" || !storedHash) {
    return false;
  }
  const parts = storedHash.split("$");
  if (parts[0] === "scrypt" && parts.length === 3) {
    try {
      const salt = Buffer.from(parts[1], "hex");
      const expected = Buffer.from(parts[2], "hex");
      if (!salt.length || !expected.length) return false;
      const derived = crypto.scryptSync(candidate, salt, expected.length);
      return crypto.timingSafeEqual(derived, expected);
    } catch (_) {
      return false;
    }
  }
  if (parts[0] === "pbkdf2_sha256" && parts.length === 4) {
    try {
      const iterations = Number(parts[1]);
      const salt = Buffer.from(parts[2], "base64");
      const expected = Buffer.from(parts[3], "base64");
      if (!Number.isFinite(iterations) || iterations < 1000 || !salt.length || !expected.length) {
        return false;
      }
      const derived = crypto.pbkdf2Sync(candidate, salt, iterations, expected.length, "sha256");
      return crypto.timingSafeEqual(derived, expected);
    } catch (_) {
      return false;
    }
  }
  return false;
}

export function verifySuperAdminPassword(candidatePassword) {
  if (typeof candidatePassword !== "string" || !candidatePassword) return false;
  const hashed = String(process.env.SUPER_ADMIN_PASSWORD_HASH || "").trim();
  if (hashed) {
    return verifyHashString(candidatePassword, hashed);
  }
  const plain = String(process.env.SUPER_ADMIN_PASSWORD || "").trim();
  if (!plain) return false;
  return constantTimeSecretEquals(candidatePassword, plain);
}

export function hashPassword(password) {
  const salt = crypto.randomBytes(16);
  const derived = crypto.scryptSync(String(password), salt, 32);
  return `scrypt$${salt.toString("hex")}$${derived.toString("hex")}`;
}

export function verifyPassword(password, storedHash) {
  return verifyHashString(String(password || ""), String(storedHash || ""));
}

function encodeBase64Url(input) {
  return Buffer.from(input, "utf8").toString("base64url");
}

function decodeBase64Url(input) {
  return Buffer.from(String(input || ""), "base64url").toString("utf8");
}

export function createSessionToken(claims, ttlMs = 24 * 60 * 60 * 1000) {
  const nowSec = Math.floor(Date.now() / 1000);
  const payload = {
    uid: claims.uid,
    email: claims.email || "",
    phoneNumber: claims.phoneNumber || "",
    displayName: claims.displayName || "",
    role: claims.role || "USER",
    "super-admin": Boolean(claims["super-admin"] ?? claims.superAdmin),
    admin: Boolean(claims.admin),
    superAdmin: Boolean(claims.superAdmin),
    email_verified: claims.email_verified !== false,
    iat: nowSec,
    exp: nowSec + Math.max(60, Math.floor(ttlMs / 1000))
  };
  const headerB64 = encodeBase64Url(JSON.stringify({ alg: "HS256", typ: "MOONASK" }));
  const payloadB64 = encodeBase64Url(JSON.stringify(payload));
  const signingInput = `${headerB64}.${payloadB64}`;
  const sig = crypto.createHmac("sha256", getSessionSecret()).update(signingInput).digest("base64url");
  return `${signingInput}.${sig}`;
}

export function verifySignedSessionToken(token) {
  const raw = String(token || "").trim();
  const segments = raw.split(".");
  if (segments.length !== 3) {
    const err = new Error("Invalid session token format.");
    err.statusCode = 401;
    throw err;
  }
  const [headerB64, payloadB64, sigB64] = segments;
  const signingInput = `${headerB64}.${payloadB64}`;
  const expectedSig = crypto
    .createHmac("sha256", getSessionSecret())
    .update(signingInput)
    .digest("base64url");

  if (!constantTimeSecretEquals(sigB64, expectedSig)) {
    const err = new Error("Invalid or tampered session signature.");
    err.statusCode = 401;
    throw err;
  }

  let decoded;
  try {
    decoded = JSON.parse(decodeBase64Url(payloadB64));
  } catch (_) {
    const err = new Error("Corrupted session token payload.");
    err.statusCode = 401;
    throw err;
  }

  const nowSec = Math.floor(Date.now() / 1000);
  if (!decoded || typeof decoded !== "object" || !decoded.uid || Number(decoded.exp || 0) < nowSec) {
    const err = new Error("Session token expired. Please sign in again.");
    err.statusCode = 401;
    throw err;
  }
  return decoded;
}

export function createStoreServices({
  persistenceFile = null,
  initial = {}
} = {}) {
  const collections = {
    admins: { ...(initial.admins || {}) },
    users: { ...(initial.users || {}) },
    apps: { ...(initial.apps || {}) },
    app_releases: { ...(initial.app_releases || initial.releases || {}) },
    developer_profiles: { ...(initial.developer_profiles || initial.devProfiles || {}) },
    reports: { ...(initial.reports || {}) },
    reviews: { ...(initial.reviews || {}) },
    storeConfig: {
      specialAccess: { adminSpecialPasscode: "7996", passcode: "7996", updatedAt: Date.now() },
      ...(initial.storeConfig || {})
    },
    admin_actions: { ...(initial.admin_actions || {}) },
    otp_challenges: { ...(initial.otp_challenges || {}) }
  };

  if (persistenceFile && fs.existsSync(persistenceFile)) {
    try {
      const disk = JSON.parse(fs.readFileSync(persistenceFile, "utf8"));
      if (disk && typeof disk === "object") {
        Object.keys(collections).forEach((key) => {
          if (disk[key] && typeof disk[key] === "object") {
            collections[key] = { ...collections[key], ...disk[key] };
          }
        });
      }
    } catch (_) {
      // Ignore corrupt cache and re-create cleanly on next write
    }
  }

  function persistToDisk() {
    if (!persistenceFile) return;
    try {
      fs.mkdirSync(path.dirname(persistenceFile), { recursive: true });
      fs.writeFileSync(persistenceFile, JSON.stringify(collections, null, 2), "utf8");
    } catch (_) {
      // Non-fatal in read-only environments
    }
  }

  const db = {
    collection(name) {
      if (!collections[name]) {
        collections[name] = {};
      }
      return {
        doc(id) {
          const safeId = String(id || "").trim();
          return {
            id: safeId,
            async get() {
              const data = collections[name]?.[safeId];
              return {
                id: safeId,
                exists: Boolean(data),
                data: () => (data ? { ...data } : undefined)
              };
            },
            async set(payload, opts = {}) {
              if (!collections[name]) collections[name] = {};
              const prev = opts.merge ? collections[name]?.[safeId] || {} : {};
              collections[name][safeId] = { ...prev, ...payload };
              persistToDisk();
            },
            async delete() {
              if (collections[name]) {
                delete collections[name][safeId];
                persistToDisk();
              }
            }
          };
        },
        async get() {
          const entries = Object.entries(collections[name] || {});
          return {
            size: entries.length,
            docs: entries.map(([id, data]) => ({
              id,
              exists: true,
              data: () => ({ ...data })
            }))
          };
        }
      };
    }
  };

  const auth = {
    async verifySessionToken(token) {
      const decoded = verifySignedSessionToken(token);
      const userDoc = collections.users?.[decoded.uid];
      if (userDoc?.isBlocked) {
        const err = new Error("Account has been disabled by an administrator.");
        err.statusCode = 403;
        throw err;
      }
      if (userDoc?.tokensRevokedAfterSec && Number(decoded.iat || 0) < Number(userDoc.tokensRevokedAfterSec)) {
        const err = new Error("Session was revoked. Please sign in again.");
        err.statusCode = 401;
        throw err;
      }
      return decoded;
    },
    async createSessionToken(claims, ttlMs) {
      return createSessionToken(claims, ttlMs);
    },
    async revokeUserTokens(uid) {
      if (collections.users?.[uid]) {
        collections.users[uid].tokensRevokedAfterSec = Math.floor(Date.now() / 1000) + 1;
        persistToDisk();
      }
    }
  };

  return {
    store: collections,
    db,
    auth
  };
}

export async function provisionSuperAdminAccount(
  {
    uid = "",
    email = "",
    password = "",
    role = "SUPER_ADMIN",
    grantedBy = "system"
  } = {},
  services
) {
  if (!services?.db) {
    const err = new Error("Store services are unavailable.");
    err.statusCode = 500;
    throw err;
  }

  const targetEmail = String(email || "").trim().toLowerCase();
  const allowedEmails = getSuperAdminEmails();
  let resolvedUid = String(uid || "").trim();
  let resolvedEmail = targetEmail;

  if (!resolvedEmail && resolvedUid) {
    const userSnap = await services.db.collection("users").doc(resolvedUid).get();
    resolvedEmail = String(userSnap.data()?.email || "").trim().toLowerCase();
  }

  if (!resolvedEmail || !isSuperAdminEmail(resolvedEmail)) {
    const err = new Error(
      `Forbidden: Only designated Super Admins (${allowedEmails.join(", ")}) may hold SUPER_ADMIN privileges.`
    );
    err.statusCode = 403;
    throw err;
  }

  if (!resolvedUid) {
    const usersSnap = await services.db.collection("users").get();
    const existing = usersSnap.docs.find(
      (d) => String(d.data()?.email || "").trim().toLowerCase() === resolvedEmail
    );
    if (existing) {
      resolvedUid = existing.id;
    } else {
      resolvedUid = `super_admin_${crypto.createHash("sha256").update(resolvedEmail).digest("hex").slice(0, 12)}`;
    }
  }

  const nowMs = Date.now();
  const normalizedRole = String(role || "SUPER_ADMIN").trim().toUpperCase();
  const claims = {
    "super-admin": normalizedRole === "SUPER_ADMIN",
    admin: true,
    superAdmin: normalizedRole === "SUPER_ADMIN",
    role: normalizedRole
  };

  const defaultDisplayName = resolvedEmail.startsWith("uddinsknijam102")
    ? "SK Nijam (Super Admin)"
    : "MoonAsk Super Admin";
  const userSnap = await services.db.collection("users").doc(resolvedUid).get();
  const existingUser = userSnap.data() || {};
  await services.db.collection("users").doc(resolvedUid).set(
    {
      uid: resolvedUid,
      email: resolvedEmail,
      displayName: existingUser.displayName || defaultDisplayName,
      role: normalizedRole,
      isEmailVerified: true,
      isBlocked: false,
      ...(password ? { passwordHash: hashPassword(password) } : {}),
      registeredAt: existingUser.registeredAt || nowMs,
      updatedAt: nowMs
    },
    { merge: true }
  );

  await services.db.collection("admins").doc(resolvedUid).set(
    {
      uid: resolvedUid,
      email: resolvedEmail,
      role: normalizedRole,
      active: true,
      revoked: false,
      permissions: [...SUPER_ADMIN_PERMISSIONS],
      grantedBy,
      updatedAt: nowMs
    },
    { merge: true }
  );

  return {
    uid: resolvedUid,
    email: resolvedEmail,
    role: normalizedRole,
    claims,
    permissions: [...SUPER_ADMIN_PERMISSIONS]
  };
}

export async function assignAdminRoleByEmail(email, services, { grantedBy = "system" } = {}) {
  const normalized = String(email || "").trim().toLowerCase();
  const allowedEmails = getSuperAdminEmails();
  if (!isSuperAdminEmail(normalized)) {
    const err = new Error(`Forbidden: Admin role can only be assigned to ${allowedEmails.join(", ")}.`);
    err.statusCode = 403;
    throw err;
  }
  return provisionSuperAdminAccount({ email: normalized, role: "SUPER_ADMIN", grantedBy }, services);
}

export async function verifyAdminSessionToken(token, services) {
  if (!token) {
    const err = new Error("Missing Bearer authorization token.");
    err.statusCode = 401;
    throw err;
  }
  if (!services?.auth || !services?.db) {
    const err = new Error("Store authentication services are not configured.");
    err.statusCode = 500;
    throw err;
  }

  let decoded;
  try {
    decoded = await services.auth.verifySessionToken(token);
  } catch (verifyErr) {
    const err = new Error(verifyErr?.message || "Invalid administrator session token.");
    err.statusCode = verifyErr?.statusCode || 401;
    throw err;
  }

  const email = String(decoded?.email || "").trim().toLowerCase();
  if (decoded?.email_verified !== true) {
    const err = new Error("Verified email is required for administrator access.");
    err.statusCode = 403;
    throw err;
  }

  const allowedEmails = getSuperAdminEmails();
  if (!email || !isSuperAdminEmail(email)) {
    const err = new Error(
      `Forbidden: Administrator access is restricted exclusively to ${allowedEmails.join(", ")}.`
    );
    err.statusCode = 403;
    throw err;
  }

  const role = String(decoded?.role || "").trim().toUpperCase().replace("-", "_");
  const hasAdminPriv = Boolean(
    decoded?.["super-admin"] === true ||
    decoded?.superAdmin === true ||
    decoded?.admin === true ||
    role === "SUPER_ADMIN" ||
    role === "ADMIN"
  );
  if (!hasAdminPriv) {
    const err = new Error("Forbidden: Administrator role privilege is missing from session.");
    err.statusCode = 403;
    throw err;
  }

  const adminSnap = await services.db.collection("admins").doc(decoded.uid).get();
  if (!adminSnap.exists) {
    const err = new Error("Forbidden: Active administrator directory record not found.");
    err.statusCode = 403;
    throw err;
  }

  const adminRecord = adminSnap.data() || {};
  if (adminRecord.active !== true || adminRecord.revoked === true) {
    const err = new Error("Forbidden: Administrator record is inactive, revoked, or suspended.");
    err.statusCode = 403;
    throw err;
  }

  return {
    uid: decoded.uid,
    email,
    role: String(adminRecord.role || role || "SUPER_ADMIN").toUpperCase(),
    claims: {
      "super-admin": true,
      admin: true,
      superAdmin: true,
      role: String(adminRecord.role || role || "SUPER_ADMIN").toUpperCase()
    },
    adminRecord
  };
}
