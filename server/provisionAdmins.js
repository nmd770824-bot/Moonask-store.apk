import "dotenv/config";
import {
  initializeFirebaseAdmin,
  provisionAllFirebaseAdmins
} from "./firebaseAdmin.js";
import { getSuperAdminEmails } from "./storeAuth.js";

function readArgPassword(argv) {
  const match = argv.find((arg) => arg.startsWith("--password="));
  return match ? match.slice("--password=".length) : "";
}

async function main() {
  const state = initializeFirebaseAdmin();
  if (!state.initialized) {
    console.error(`[MoonAsk] Firebase Admin SDK unavailable: ${state.reason}`);
    process.exitCode = 1;
    return;
  }

  const password = readArgPassword(process.argv.slice(2)) || String(process.env.SUPER_ADMIN_PASSWORD || "").trim();
  const emails = getSuperAdminEmails();

  console.log(`[MoonAsk] Provisioning Super Admin accounts in Firebase Auth, Firestore, and RTDB (${state.databaseURL})...`);
  const results = await provisionAllFirebaseAdmins({ password, emails });
  for (const item of results) {
    if (item.synced) {
      console.log(`  ✓ ${item.email} (uid=${item.uid}) -> claims=${JSON.stringify(item.claims)}`);
    } else {
      console.warn(`  ! ${item.email || "unknown"} skipped: ${item.reason}`);
    }
  }
}

main().catch((err) => {
  console.error("[MoonAsk] Failed to provision Firebase admins:", err?.message || err);
  process.exitCode = 1;
});
