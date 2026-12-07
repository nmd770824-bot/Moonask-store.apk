import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";
import {
  SUPER_ADMIN_PERMISSIONS,
  getSuperAdminEmails,
  isSuperAdminEmail
} from "./storeAuth.js";

const require = createRequire(import.meta.url);

export const DEFAULT_FIREBASE_DATABASE_URL =
  "https://moonask-store-sk6492-default-rtdb.firebaseio.com";

let cachedState = null;

function loadAdminSdk() {
  try {
    return require("firebase-admin");
  } catch (err) {
    return { __loadError: err };
  }
}

function resolveServiceAccountFromEnv() {
  const inlineJson = String(process.env.FIREBASE_SERVICE_ACCOUNT_JSON || "").trim();
  if (inlineJson) {
    return JSON.parse(inlineJson);
  }
  const candidatePath = String(
    process.env.FIREBASE_SERVICE_ACCOUNT_PATH ||
      process.env.GOOGLE_APPLICATION_CREDENTIALS ||
      ""
  ).trim();
  if (!candidatePath) {
    return null;
  }
  const resolved = path.resolve(candidatePath);
  if (!fs.existsSync(resolved)) {
    throw new Error(`Firebase service account file not found at ${resolved}`);
  }
  return JSON.parse(fs.readFileSync(resolved, "utf8"));
}

export function isFirebaseAdminConfigured() {
  return Boolean(
    String(process.env.FIREBASE_SERVICE_ACCOUNT_JSON || "").trim() ||
      String(process.env.FIREBASE_SERVICE_ACCOUNT_PATH || "").trim() ||
      String(process.env.GOOGLE_APPLICATION_CREDENTIALS || "").trim()
  );
}

export function initializeFirebaseAdmin() {
  if (cachedState?.initialized && cachedState.admin) {
    return cachedState;
  }

  const admin = loadAdminSdk();
  if (admin?.__loadError) {
    return {
      initialized: false,
      admin: null,
      reason: "firebase-admin package is not installed in server/node_modules."
    };
  }

  const databaseURL =
    String(process.env.FIREBASE_DATABASE_URL || "").trim() || DEFAULT_FIREBASE_DATABASE_URL;

  try {
    if (Array.isArray(admin.apps) && admin.apps.length > 0) {
      cachedState = {
        initialized: true,
        admin,
        databaseURL
      };
      return cachedState;
    }

    const serviceAccount = resolveServiceAccountFromEnv();
    if (!serviceAccount) {
      return {
        initialized: false,
        admin: null,
        reason:
          "Set FIREBASE_SERVICE_ACCOUNT_PATH (path/to/serviceAccountKey.json), GOOGLE_APPLICATION_CREDENTIALS, or FIREBASE_SERVICE_ACCOUNT_JSON in server environment."
      };
    }

    admin.initializeApp({
      credential: admin.credential.cert(serviceAccount),
      databaseURL
    });

    cachedState = {
      initialized: true,
      admin,
      databaseURL
    };
    return cachedState;
  } catch (err) {
    return {
      initialized: false,
      admin: null,
      reason: err?.message || "Failed to initialize firebase-admin SDK."
    };
  }
}

export async function verifyFirebaseIdToken(idToken) {
  const token = String(idToken || "").trim();
  if (!token) {
    const err = new Error("Missing Firebase ID token.");
    err.statusCode = 401;
    throw err;
  }
  const state = initializeFirebaseAdmin();
  if (!state.initialized || !state.admin) {
    const err = new Error(state.reason || "Firebase Admin SDK is not initialized.");
    err.statusCode = 503;
    throw err;
  }
  try {
    return await state.admin.auth().verifyIdToken(token, true);
  } catch (verifyErr) {
    const err = new Error(verifyErr?.message || "Invalid Firebase ID token.");
    err.statusCode = 401;
    throw err;
  }
}

export async function syncFirebaseAdminClaimsAndDocs({
  uid = "",
  email = "",
  password = "",
  displayName = "",
  grantedBy = "firebase-admin-server"
} = {}) {
  const cleanEmail = String(email || "").trim().toLowerCase();
  if (!cleanEmail || !isSuperAdminEmail(cleanEmail)) {
    throw new Error(`Forbidden: '${cleanEmail}' is not an authorized Super Admin email.`);
  }

  const state = initializeFirebaseAdmin();
  if (!state.initialized || !state.admin) {
    return { synced: false, reason: state.reason };
  }

  const admin = state.admin;
  const auth = admin.auth();
  const resolvedName = displayName || (cleanEmail.startsWith("uddinsknijam102")
    ? "SK Nijam (Super Admin)"
    : "MoonAsk Super Admin");

  let userRecord = null;
  if (uid) {
    try {
      userRecord = await auth.getUser(uid);
    } catch (_) {
      userRecord = null;
    }
  }
  if (!userRecord) {
    try {
      userRecord = await auth.getUserByEmail(cleanEmail);
    } catch (_) {
      userRecord = null;
    }
  }

  if (!userRecord) {
    if (!password) {
      throw new Error(
        `Firebase Auth user '${cleanEmail}' does not exist yet. Provide SUPER_ADMIN_PASSWORD in environment to create it.`
      );
    }
    userRecord = await auth.createUser({
      email: cleanEmail,
      password,
      displayName: resolvedName,
      emailVerified: true,
      disabled: false
    });
  } else {
    const updatePayload = {
      email: cleanEmail,
      emailVerified: true,
      disabled: false,
      displayName: userRecord.displayName || resolvedName
    };
    if (password) {
      updatePayload.password = password;
    }
    userRecord = await auth.updateUser(userRecord.uid, updatePayload);
  }

  const claims = {
    "super-admin": true,
    admin: true,
    superAdmin: true,
    role: "SUPER_ADMIN"
  };
  await auth.setCustomUserClaims(userRecord.uid, claims);

  const nowMs = Date.now();
  const db = admin.firestore();
  await db
    .collection("users")
    .doc(userRecord.uid)
    .set(
      {
        uid: userRecord.uid,
        email: cleanEmail,
        name: resolvedName,
        displayName: resolvedName,
        role: "SUPER_ADMIN",
        isEmailVerified: true,
        isBlocked: false,
        accountStatus: "ACTIVE",
        hasFreeUpload: true,
        updatedAt: nowMs
      },
      { merge: true }
    );

  await db
    .collection("admins")
    .doc(userRecord.uid)
    .set(
      {
        id: userRecord.uid,
        uid: userRecord.uid,
        email: cleanEmail,
        displayName: resolvedName,
        role: "SUPER_ADMIN",
        active: true,
        revoked: false,
        permissions: [...SUPER_ADMIN_PERMISSIONS],
        grantedBy,
        updatedAt: nowMs
      },
      { merge: true }
    );

  try {
    const rtdb = admin.database();
    await rtdb.ref(`admin_sync/admins_directory/${userRecord.uid}`).set({
      uid: userRecord.uid,
      email: cleanEmail,
      displayName: resolvedName,
      role: "SUPER_ADMIN",
      active: true,
      updatedAt: nowMs
    });
  } catch (_) {
    // Non-fatal if RTDB is disabled on service account scope
  }

  return {
    synced: true,
    uid: userRecord.uid,
    email: cleanEmail,
    claims
  };
}

export async function provisionAllFirebaseAdmins({
  password = String(process.env.SUPER_ADMIN_PASSWORD || "").trim(),
  emails = getSuperAdminEmails()
} = {}) {
  const results = [];
  for (const email of emails) {
    const res = await syncFirebaseAdminClaimsAndDocs({
      email,
      password,
      grantedBy: "firebase-admin-provision-script"
    });
    results.push(res);
  }
  return results;
}
