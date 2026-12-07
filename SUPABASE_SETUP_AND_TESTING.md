# MoonAsk Store — Supabase & Firestore Backend Setup and Testing Guide

This guide covers configuring the Supabase + Firebase Firestore backend for MoonAsk Store on the Supabase Free Plan without embedding any secret/service-role keys inside the Android client.

---

## 1. AI Studio Secrets Configuration

In the **Secrets panel in AI Studio**, configure ONLY the following client-safe keys:

- `SUPABASE_URL` — Your Supabase project URL (e.g. `https://<project-ref>.supabase.co`)
- `SUPABASE_PUBLISHABLE_KEY` — Your Supabase **Anon / Publishable** key (starts with `sb_publishable_...` or `eyJ...`)

> **Security Rule:** NEVER place `service_role` or `sb_secret_...` keys in AI Studio Secrets for the Android app, `.env`, `.env.example`, or Kotlin source files. All administrative and private storage actions rely exclusively on authenticated GoTrue user JWTs, PostgreSQL Row Level Security (RLS), the `admin_review_release` SECURITY DEFINER RPC, and short-lived signed download URLs.

---

## 2. Database, Triggers & Storage Buckets (`/supabase_schema.sql`)

1. Open your **Supabase Dashboard → SQL Editor → New Query**.
2. Paste the full contents of `/supabase_schema.sql` and run it.
3. Verify the created tables in **Table Editor**:
   - Core identity & developer accounts: `users`, `profiles`, `developer_profiles`
   - Storefront & releases: `categories`, `apps`, `app_releases`, `app_screenshots`, `store_self_update`
   - User telemetry & moderation: `downloads`, `installations`, `reviews`, `ratings`, `favorites`, `notifications`, `abuse_reports`, `reports`, `admin_actions`
4. Verify the 4 Storage Buckets in **Storage**:
   - `app-icons` — **Public** (5 MB max file size)
   - `app-screenshots` — **Public** (5 MB max file size)
   - `apk-staging` — **Private** (100 MB max file size, TUS v1.0.0 resumable uploads for `DRAFT` / `PENDING_REVIEW` APKs)
   - `app-apks` — **Private** (100 MB max file size, published APKs served only via short-lived signed URLs)
5. Confirm **Realtime** publication (`supabase_realtime`) includes `apps`, `app_releases`, `reviews`, `installations`, and `store_self_update`.

---

## 3. Supabase Authentication Providers

1. In **Supabase Dashboard → Authentication → Providers**:
   - **Email / Password**: Enable Email provider. For instant mobile testing without email inbox delays, configure confirmation rules as desired.
   - **Google Sign-In**: Enable Google provider and add the Web OAuth Client ID (`client_type: 3` from `app/google-services.json`). MoonAsk Store exchanges the Jetpack Credential Manager Google ID Token via `/auth/v1/token?grant_type=id_token`.
2. **Super Admin Authorization**:
   - Ensure the primary Super Admin account (`uddinsknijam102@gmail.com`) is registered in Supabase Auth so its JWT email matches the RLS & `is_moonask_super_admin()` checks enforced inside `/supabase_schema.sql`.

---

## 4. Firebase Firestore Security Rules (`/firestore.rules`)

- `firestore.rules` and `firebase-blueprint.json` define strict field/type/enum validation for `app_releases`, `developer_profiles`, `reviews`, `installations`, `downloads`, `favorites`, `reports`, `admin_actions`, `apps`, `users`, `channels`, `reels`, and `store_self_update`.
- All unauthenticated wildcard rules are disabled; reads/writes enforce role and ownership checks.

---

## 5. Running Automated Tests

Run all local JVM and Robolectric tests via Gradle:

```bash
gradle :app:testDebugUnitTest --console=plain
```

Key test suites under `app/src/test/java/com/example/`:
- `BackendSupabaseAndFirestoreTest.kt`: Developer profile registration & quota tracking, Draft → Pending Review → Approved → Published → Suspended workflow, strict Super Admin gating, admin audit log, report resolution, Supabase private signed URL spec & JWT helpers, reviews/favorites/installations update detection.
- `AuthSecurityAndAdminTest.kt`: PBKDF2 password hashing, AES-256-GCM session tamper checks, rate limiting, OTP challenge tracker, Super Admin exclusivity.
- `StoreStabilityAndInstallerTest.kt`: Corrupt persistence recovery, APK ZIP/AndroidManifest/SHA-256 validation, PackageInstaller status broadcasts, ownership checks.

---

## 6. End-to-End Verification Checklist

1. **Developer Registration & Upload**:
   - Sign in with Email or Google Sign-In.
   - Open Developer Portal → register studio name, support email, and privacy policy URL → verify storage quota card displays MB used vs 500 MB quota.
   - Pick an `.apk` (<= 100 MB) + icon + screenshots → test **Save Draft** (stays out of public store) and **Submit for Review** (transitions to `PENDING_REVIEW`).
2. **Super Admin Review & Promotion**:
   - Sign in via Super Admin (`uddinsknijam102@gmail.com`) → verify Queue shows `PENDING_REVIEW` & `APPROVED` items.
   - Test **Approve** (moves to `APPROVED`) and **Publish** (promotes APK to `app-apks`, marks `PUBLISHED`), **Suspend** / **Reject** / **Changes**, Report **Resolve** / **Dismiss**, and check **Audit Log**.
3. **End-User Install, Update & Offline Cache**:
   - Open published app → inspect Developer Contact & Privacy Policy card → click **Install** → verify `downloadCount` & cloud `installations` update → publish higher `versionCode` -> verify **Update App** button highlights.
   - Disable network → confirm previously loaded app details, ratings, and cached content remain accessible via Firestore offline persistence + local JSON persistence.
