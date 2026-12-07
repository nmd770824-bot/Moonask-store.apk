import test from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import http from "node:http";
import { createServerApp } from "../server.js";
import {
  SUPER_ADMIN_PERMISSIONS,
  assignAdminRoleByEmail,
  createSessionToken,
  createStoreServices,
  provisionSuperAdminAccount,
  verifyAdminSessionToken,
  verifySuperAdminPassword
} from "../storeAuth.js";

async function withTestServer(services, fn) {
  const app = createServerApp(services);
  const server = http.createServer(app);
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  try {
    await fn(baseUrl);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

test("verifyAdminSessionToken authorizes verified Super Admin session AND active admins/{uid}", async () => {
  const services = createStoreServices({
    initial: {
      admins: {
        sa_uid_1: {
          uid: "sa_uid_1",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          active: true,
          revoked: false
        }
      }
    }
  });

  const superToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: true,
    role: "SUPER_ADMIN",
    superAdmin: true
  });

  const exactAdminToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: true
  });

  const unverifiedToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: false,
    admin: true
  });

  const verified = await verifyAdminSessionToken(superToken, services);
  assert.equal(verified.uid, "sa_uid_1");
  assert.equal(verified.role, "SUPER_ADMIN");
  assert.equal(verified.claims.admin, true);

  const exactVerified = await verifyAdminSessionToken(exactAdminToken, services);
  assert.equal(exactVerified.uid, "sa_uid_1");
  assert.equal(exactVerified.claims.admin, true);
  assert.equal(exactVerified.role, "SUPER_ADMIN");

  await assert.rejects(() => verifyAdminSessionToken(unverifiedToken, services), /Verified email/i);
});

test("verifyAdminSessionToken rejects non-privileged user or revoked admin", async () => {
  const services = createStoreServices({
    initial: {
      admins: {
        sa_uid_1: {
          uid: "sa_uid_1",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          active: true,
          revoked: false
        },
        sa_revoked: {
          uid: "sa_revoked",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          active: false,
          revoked: true
        }
      }
    }
  });

  const noClaimToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: false,
    role: "USER"
  });
  const normalUserToken = createSessionToken({
    uid: "user_1",
    email: "normal@moonask.store",
    email_verified: true,
    admin: false,
    role: "USER"
  });
  const revokedToken = createSessionToken({
    uid: "sa_revoked",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: true,
    role: "SUPER_ADMIN"
  });

  await assert.rejects(() => verifyAdminSessionToken(noClaimToken, services), /privilege/i);
  await assert.rejects(() => verifyAdminSessionToken(normalUserToken, services), /uddinsknijam102@gmail\.com/i);
  await assert.rejects(() => verifyAdminSessionToken(revokedToken, services), /inactive, revoked/i);
});

test("Admin API enforces 403 Access Denied for normal users and serves KPIs + moderation for verified Super Admin", async () => {
  const services = createStoreServices({
    initial: {
      admins: {
        sa_uid_1: {
          uid: "sa_uid_1",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          active: true,
          revoked: false
        }
      },
      users: {
        sa_uid_1: { uid: "sa_uid_1", email: "uddinsknijam102@gmail.com", role: "SUPER_ADMIN" },
        dev_uid_1: { uid: "dev_uid_1", email: "dev@moonask.store", role: "DEVELOPER" },
        user_1: { uid: "user_1", email: "u1@moonask.store", role: "USER" }
      },
      devProfiles: {
        dev_uid_1: { userId: "dev_uid_1", developerName: "Indie Dev", isVerified: false }
      },
      apps: {
        app_1: {
          id: "app_1",
          status: "pending",
          publicationStatus: "PENDING_REVIEW",
          apkStoragePath: "apps/app_1/releases/1/app.apk",
          downloadCount: 15,
          currentReleaseId: "rel_1"
        },
        app_2: { id: "app_2", status: "published", publicationStatus: "PUBLISHED", downloadCount: 40 },
        app_3: { id: "app_3", status: "rejected", publicationStatus: "REJECTED", downloadCount: 0 }
      },
      releases: {
        rel_1: { id: "rel_1", appId: "app_1", status: "PENDING_REVIEW" },
        rel_2: { id: "rel_2", appId: "app_2", status: "PUBLISHED" },
        rel_3: { id: "rel_3", appId: "app_3", status: "REJECTED" }
      }
    }
  });

  const saToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: true,
    role: "SUPER_ADMIN"
  });
  const devToken = createSessionToken({
    uid: "dev_uid_1",
    email: "dev@moonask.store",
    email_verified: true,
    admin: false,
    role: "DEVELOPER"
  });
  const userToken = createSessionToken({
    uid: "user_1",
    email: "u1@moonask.store",
    email_verified: true,
    admin: false,
    role: "USER"
  });

  await withTestServer(services, async (baseUrl) => {
    const leakRes = await fetch(`${baseUrl}/assets/aistudio/service-account.json`);
    assert.equal(leakRes.status, 403);

    const deniedVerify = await fetch(`${baseUrl}/api/admin/verify-session`, {
      method: "POST",
      headers: { Authorization: `Bearer ${devToken}` }
    });
    assert.equal(deniedVerify.status, 403);

    const deniedOverview = await fetch(`${baseUrl}/api/admin/overview`, {
      headers: { Authorization: `Bearer ${devToken}` }
    });
    assert.equal(deniedOverview.status, 403);

    const okOverview = await fetch(`${baseUrl}/api/admin/overview`, {
      headers: { Authorization: `Bearer ${saToken}` }
    });
    assert.equal(okOverview.status, 200);
    const kpi = await okOverview.json();
    assert.equal(kpi.totalRegisteredUsers, 3);
    assert.equal(kpi.totalDevelopers, 1);
    assert.equal(kpi.totalUploadedApks, 3);
    assert.equal(kpi.pendingApkApprovals, 1);
    assert.equal(kpi.publishedApplications, 1);
    assert.equal(kpi.rejectedApplications, 1);
    assert.equal(kpi.totalDownloads, 55);

    const pubRes = await fetch(`${baseUrl}/api/admin/apps/app_1/status`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${saToken}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({ status: "PUBLISH", reason: "Approved APK" })
    });
    assert.equal(pubRes.status, 200);
    assert.equal(services.store.apps.app_1.publicationStatus, "PUBLISHED");
    assert.equal(services.store.app_releases.rel_1.status, "PUBLISHED");

    const escalateRes = await fetch(`${baseUrl}/api/admin/users/user_1/role`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${saToken}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({ role: "SUPER_ADMIN" })
    });
    assert.equal(escalateRes.status, 403);

    const blockRes = await fetch(`${baseUrl}/api/admin/users/user_1/block`, {
      method: "POST",
      headers: {
        Authorization: `Bearer ${saToken}`,
        "Content-Type": "application/json"
      },
      body: JSON.stringify({ blocked: true })
    });
    assert.equal(blockRes.status, 200);
    assert.equal(services.store.users.user_1.isBlocked, true);

    // Blocked user's existing bearer token is rejected
    const blockedMe = await fetch(`${baseUrl}/api/auth/me`, {
      headers: { Authorization: `Bearer ${userToken}` }
    });
    assert.equal(blockedMe.status, 403);
  });
});

test("provisionSuperAdminAccount refuses non-designated email and provisions authorized Super Admin", async () => {
  const services = createStoreServices({
    initial: {
      users: {
        sa_uid: { uid: "sa_uid", email: "uddinsknijam102@gmail.com", isEmailVerified: true },
        other_uid: { uid: "other_uid", email: "attacker@gmail.com", isEmailVerified: true }
      }
    }
  });

  await assert.rejects(
    () => provisionSuperAdminAccount({ uid: "other_uid", role: "SUPER_ADMIN" }, services),
    /designated Super Admin/i
  );

  const provisioned = await provisionSuperAdminAccount(
    { email: "uddinsknijam102@gmail.com", role: "SUPER_ADMIN" },
    services
  );
  assert.equal(provisioned.claims.admin, true);
  assert.equal(provisioned.claims.role, "SUPER_ADMIN");
  assert.equal(services.store.admins.sa_uid.active, true);
  assert.deepEqual(services.store.admins.sa_uid.permissions, SUPER_ADMIN_PERMISSIONS);
});

test("verifySuperAdminPassword supports env plaintext, scrypt hashes, and pbkdf2_sha256 hashes", () => {
  const prevPass = process.env.SUPER_ADMIN_PASSWORD;
  const prevHash = process.env.SUPER_ADMIN_PASSWORD_HASH;
  try {
    const sampleSecret = "SyntheticAdminTest#2026";
    delete process.env.SUPER_ADMIN_PASSWORD_HASH;
    process.env.SUPER_ADMIN_PASSWORD = sampleSecret;
    assert.equal(verifySuperAdminPassword(sampleSecret), true);
    assert.equal(verifySuperAdminPassword("wrong-secret"), false);

    const salt = crypto.randomBytes(16);
    const derived = crypto.scryptSync(sampleSecret, salt, 32);
    delete process.env.SUPER_ADMIN_PASSWORD;
    process.env.SUPER_ADMIN_PASSWORD_HASH = `scrypt$${salt.toString("hex")}$${derived.toString("hex")}`;
    assert.equal(verifySuperAdminPassword(sampleSecret), true);
    assert.equal(verifySuperAdminPassword("wrong-secret"), false);

    const pbkdfSalt = crypto.randomBytes(16);
    const pbkdfDerived = crypto.pbkdf2Sync(sampleSecret, pbkdfSalt, 10000, 32, "sha256");
    process.env.SUPER_ADMIN_PASSWORD_HASH = `pbkdf2_sha256$10000$${pbkdfSalt.toString("base64")}$${pbkdfDerived.toString("base64")}`;
    assert.equal(verifySuperAdminPassword(sampleSecret), true);
    assert.equal(verifySuperAdminPassword("wrong-secret"), false);
  } finally {
    if (prevPass === undefined) delete process.env.SUPER_ADMIN_PASSWORD;
    else process.env.SUPER_ADMIN_PASSWORD = prevPass;
    if (prevHash === undefined) delete process.env.SUPER_ADMIN_PASSWORD_HASH;
    else process.env.SUPER_ADMIN_PASSWORD_HASH = prevHash;
  }
});

test("POST /api/admin/login auto-provisions Super Admin, returns sessionToken + permissions, and rate-limits failures", async () => {
  const prevPass = process.env.SUPER_ADMIN_PASSWORD;
  const prevHash = process.env.SUPER_ADMIN_PASSWORD_HASH;
  const prevEmail = process.env.SUPER_ADMIN_EMAIL;
  try {
    delete process.env.SUPER_ADMIN_PASSWORD;
    delete process.env.SUPER_ADMIN_PASSWORD_HASH;
    process.env.SUPER_ADMIN_EMAIL = "uddinsknijam102@gmail.com";

    const services = createStoreServices();
    await withTestServer(services, async (baseUrl) => {
      const unconfigured = await fetch(`${baseUrl}/api/admin/login`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email: "uddinsknijam102@gmail.com", password: "any-password" })
      });
      assert.equal(unconfigured.status, 503);

      const configuredSecret = "SuperAdminServerSecret!99";
      process.env.SUPER_ADMIN_PASSWORD = configuredSecret;

      const okRes = await fetch(`${baseUrl}/api/admin/login`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email: "UddinSkNijam102@gmail.com", password: configuredSecret })
      });
      assert.equal(okRes.status, 200);
      const okJson = await okRes.json();
      assert.equal(okJson.authorized, true);
      assert.equal(okJson.email, "uddinsknijam102@gmail.com");
      assert.equal(okJson.role, "SUPER_ADMIN");
      assert.equal(okJson.claims.admin, true);
      assert.equal(okJson.claims.superAdmin, true);
      assert.deepEqual(okJson.permissions, SUPER_ADMIN_PERMISSIONS);
      assert.ok(okJson.sessionToken.split(".").length === 3);
      assert.equal(services.store.admins[okJson.uid].active, true);
      assert.equal(services.store.users[okJson.uid].role, "SUPER_ADMIN");

      for (let i = 1; i <= 4; i++) {
        const badRes = await fetch(`${baseUrl}/api/admin/login`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ email: "uddinsknijam102@gmail.com", password: `wrong-${i}` })
        });
        assert.equal(badRes.status, 401);
      }
      const lockedRes = await fetch(`${baseUrl}/api/admin/login`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email: "uddinsknijam102@gmail.com", password: "wrong-5" })
      });
      assert.equal(lockedRes.status, 429);
      assert.ok(Number(lockedRes.headers.get("retry-after")) > 0);
    });
  } finally {
    if (prevPass === undefined) delete process.env.SUPER_ADMIN_PASSWORD;
    else process.env.SUPER_ADMIN_PASSWORD = prevPass;
    if (prevHash === undefined) delete process.env.SUPER_ADMIN_PASSWORD_HASH;
    else process.env.SUPER_ADMIN_PASSWORD_HASH = prevHash;
    if (prevEmail === undefined) delete process.env.SUPER_ADMIN_EMAIL;
    else process.env.SUPER_ADMIN_EMAIL = prevEmail;
  }
});

test("assignAdminRoleByEmail & POST /api/admin/assign-admin-role assign privileges exclusively to uddinsknijam102@gmail.com", async () => {
  const prevSecret = process.env.ADMIN_BOOTSTRAP_SECRET;
  process.env.ADMIN_BOOTSTRAP_SECRET = "test-bootstrap-secret-at-least-32-chars!!";
  const services = createStoreServices({
    initial: {
      users: {
        sa_uid: { uid: "sa_uid", email: "uddinsknijam102@gmail.com", isEmailVerified: true },
        other_uid: { uid: "other_uid", email: "user@moonask.store", isEmailVerified: true }
      }
    }
  });

  try {
    await assert.rejects(
      () => assignAdminRoleByEmail("user@moonask.store", services),
      /uddinsknijam102@gmail\.com/i
    );

    const direct = await assignAdminRoleByEmail("uddinsknijam102@gmail.com", services);
    assert.equal(direct.claims.admin, true);
    assert.equal(direct.claims.role, "SUPER_ADMIN");

    await withTestServer(services, async (baseUrl) => {
      const unauth = await fetch(`${baseUrl}/api/admin/assign-admin-role`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ email: "uddinsknijam102@gmail.com" })
      });
      assert.equal(unauth.status, 401);

      const forbiddenEmail = await fetch(`${baseUrl}/api/admin/assign-admin-role`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-bootstrap-secret": process.env.ADMIN_BOOTSTRAP_SECRET
        },
        body: JSON.stringify({ email: "attacker@gmail.com" })
      });
      assert.equal(forbiddenEmail.status, 403);

      const ok = await fetch(`${baseUrl}/api/admin/assign-admin-role`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-bootstrap-secret": process.env.ADMIN_BOOTSTRAP_SECRET
        },
        body: JSON.stringify({ email: "uddinsknijam102@gmail.com" })
      });
      assert.equal(ok.status, 200);
      const json = await ok.json();
      assert.equal(json.assigned, true);
      assert.equal(json.claims.admin, true);
      assert.equal(json.email, "uddinsknijam102@gmail.com");
    });
  } finally {
    if (prevSecret === undefined) delete process.env.ADMIN_BOOTSTRAP_SECRET;
    else process.env.ADMIN_BOOTSTRAP_SECRET = prevSecret;
  }
});

test("Strict RBAC blocks non-designated admin emails, sets no-store on /admin sub-routes, and supports full admin dashboard APIs", async () => {
  const services = createStoreServices({
    initial: {
      admins: {
        sa_uid_1: {
          uid: "sa_uid_1",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          active: true,
          revoked: false
        },
        other_admin_uid: {
          uid: "other_admin_uid",
          email: "other-admin@moonask.store",
          role: "ADMIN",
          active: true,
          revoked: false
        }
      },
      users: {
        user_1: { uid: "user_1", email: "user1@moonask.store", role: "USER" }
      },
      apps: {
        app_1: { id: "app_1", name: "Demo", status: "published", publicationStatus: "PUBLISHED" }
      },
      reports: {
        rep_1: { id: "rep_1", appId: "app_1", reason: "Spam", status: "OPEN" }
      },
      reviews: {
        rev_1: { id: "rev_1", appId: "app_1", comment: "Fake" }
      }
    }
  });

  const saToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: true,
    role: "SUPER_ADMIN"
  });
  const otherAdminToken = createSessionToken({
    uid: "other_admin_uid",
    email: "other-admin@moonask.store",
    email_verified: true,
    admin: true,
    role: "ADMIN"
  });

  await assert.rejects(() => verifyAdminSessionToken(otherAdminToken, services), /uddinsknijam102@gmail\.com/i);

  await withTestServer(services, async (baseUrl) => {
    const deniedOtherAdmin = await fetch(`${baseUrl}/api/admin/overview`, {
      headers: { Authorization: `Bearer ${otherAdminToken}` }
    });
    assert.equal(deniedOtherAdmin.status, 403);

    const unknownSubrouteDenied = await fetch(`${baseUrl}/api/admin/secret-panel`, {
      headers: { Authorization: `Bearer ${otherAdminToken}` }
    });
    assert.equal(unknownSubrouteDenied.status, 403);

    const adminPageRes = await fetch(`${baseUrl}/admin/users`);
    assert.equal(adminPageRes.status, 200);
    assert.match(adminPageRes.headers.get("cache-control") || "", /no-store/i);

    const featRes = await fetch(`${baseUrl}/api/admin/apps/app_1/feature`, {
      method: "POST",
      headers: { Authorization: `Bearer ${saToken}`, "Content-Type": "application/json" },
      body: JSON.stringify({ isFeatured: true })
    });
    assert.equal(featRes.status, 200);
    assert.equal(services.store.apps.app_1.isFeatured, true);

    const specialRes = await fetch(`${baseUrl}/api/admin/apps/app_1/special`, {
      method: "POST",
      headers: { Authorization: `Bearer ${saToken}`, "Content-Type": "application/json" },
      body: JSON.stringify({ isAdminSpecial: true, passcode: "8844" })
    });
    assert.equal(specialRes.status, 200);
    assert.equal(services.store.apps.app_1.isAdminSpecial, true);

    const repRes = await fetch(`${baseUrl}/api/admin/reports/rep_1/resolve`, {
      method: "POST",
      headers: { Authorization: `Bearer ${saToken}`, "Content-Type": "application/json" },
      body: JSON.stringify({ status: "SUSPENDED_APP" })
    });
    assert.equal(repRes.status, 200);
    assert.equal(services.store.reports.rep_1.status, "SUSPENDED_APP");
    assert.equal(services.store.apps.app_1.publicationStatus, "SUSPENDED");

    const delRevRes = await fetch(`${baseUrl}/api/admin/reviews/rev_1`, {
      method: "DELETE",
      headers: { Authorization: `Bearer ${saToken}` }
    });
    assert.equal(delRevRes.status, 200);
    assert.equal(services.store.reviews.rev_1, undefined);

    const passcodeRes = await fetch(`${baseUrl}/api/admin/store-config/passcode`, {
      method: "POST",
      headers: { Authorization: `Bearer ${saToken}`, "Content-Type": "application/json" },
      body: JSON.stringify({ passcode: "9090" })
    });
    assert.equal(passcodeRes.status, 200);
    assert.equal(services.store.storeConfig.specialAccess.adminSpecialPasscode, "9090");

    const freeUploadRes = await fetch(`${baseUrl}/api/admin/users/user_1/free-upload`, {
      method: "POST",
      headers: { Authorization: `Bearer ${saToken}`, "Content-Type": "application/json" },
      body: JSON.stringify({ allowFreeUpload: true })
    });
    assert.equal(freeUploadRes.status, 200);
    assert.equal(services.store.users.user_1.allowFreeUpload, true);

    const adminsDirRes = await fetch(`${baseUrl}/api/admin/admins`, {
      headers: { Authorization: `Bearer ${saToken}` }
    });
    assert.equal(adminsDirRes.status, 200);
    const adminsJson = await adminsDirRes.json();
    assert.equal(adminsJson.admins.length, 2);

    const auditLogsRes = await fetch(`${baseUrl}/api/admin/audit-logs`, {
      headers: { Authorization: `Bearer ${saToken}` }
    });
    assert.equal(auditLogsRes.status, 200);
    const auditJson = await auditLogsRes.json();
    assert.ok(auditJson.logs.length >= 3);

    const delAppRes = await fetch(`${baseUrl}/api/admin/apps/app_1`, {
      method: "DELETE",
      headers: { Authorization: `Bearer ${saToken}` }
    });
    assert.equal(delAppRes.status, 200);
    assert.equal(services.store.apps.app_1, undefined);
  });
});

test("Both Super Admin accounts (uddinsknijam102@gmail.com and nmd770824@gmail.com) login, verify, and access admin APIs", async () => {
  const prevPass = process.env.SUPER_ADMIN_PASSWORD;
  const prevHash = process.env.SUPER_ADMIN_PASSWORD_HASH;
  const prevEmail = process.env.SUPER_ADMIN_EMAIL;
  const prevEmails = process.env.SUPER_ADMIN_EMAILS;

  try {
    delete process.env.SUPER_ADMIN_PASSWORD_HASH;
    delete process.env.SUPER_ADMIN_EMAIL;
    delete process.env.SUPER_ADMIN_EMAILS;
    const syntheticPass = "DualAdminTestSecret!2026";
    process.env.SUPER_ADMIN_PASSWORD = syntheticPass;

    const services = createStoreServices();
    await withTestServer(services, async (baseUrl) => {
      for (const email of ["uddinsknijam102@gmail.com", "nmd770824@gmail.com"]) {
        const loginRes = await fetch(`${baseUrl}/api/admin/login`, {
          method: "POST",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ email, password: syntheticPass })
        });
        assert.equal(loginRes.status, 200, `Expected 200 for ${email}`);
        const loginJson = await loginRes.json();
        assert.equal(loginJson.authorized, true);
        assert.equal(loginJson.email, email);
        assert.equal(loginJson.role, "SUPER_ADMIN");
        assert.equal(loginJson.claims.admin, true);
        assert.equal(loginJson.claims.superAdmin, true);

        const verifyRes = await fetch(`${baseUrl}/api/admin/verify-session`, {
          method: "POST",
          headers: { Authorization: `Bearer ${loginJson.sessionToken}` }
        });
        assert.equal(verifyRes.status, 200);
        const verifyJson = await verifyRes.json();
        assert.equal(verifyJson.authorized, true);
        assert.equal(verifyJson.email, email);

        const overviewRes = await fetch(`${baseUrl}/api/admin/overview`, {
          headers: { Authorization: `Bearer ${loginJson.sessionToken}` }
        });
        assert.equal(overviewRes.status, 200);
      }

      // Regular user registration & login stay isolated from admin routes
      const regRes = await fetch(`${baseUrl}/api/auth/register`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          email: "regular.user@gmail.com",
          password: "UserPass123!",
          displayName: "Regular User"
        })
      });
      assert.equal(regRes.status, 201);

      const userLoginRes = await fetch(`${baseUrl}/api/auth/login`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          email: "regular.user@gmail.com",
          password: "UserPass123!"
        })
      });
      assert.equal(userLoginRes.status, 200);
      const userJson = await userLoginRes.json();
      assert.equal(userJson.user.role, "USER");

      const deniedRes = await fetch(`${baseUrl}/api/admin/overview`, {
        headers: { Authorization: `Bearer ${userJson.token}` }
      });
      assert.equal(deniedRes.status, 403);
    });
  } finally {
    if (prevPass === undefined) delete process.env.SUPER_ADMIN_PASSWORD;
    else process.env.SUPER_ADMIN_PASSWORD = prevPass;
    if (prevHash === undefined) delete process.env.SUPER_ADMIN_PASSWORD_HASH;
    else process.env.SUPER_ADMIN_PASSWORD_HASH = prevHash;
    if (prevEmail === undefined) delete process.env.SUPER_ADMIN_EMAIL;
    else process.env.SUPER_ADMIN_EMAIL = prevEmail;
    if (prevEmails === undefined) delete process.env.SUPER_ADMIN_EMAILS;
    else process.env.SUPER_ADMIN_EMAILS = prevEmails;
  }
});

test("POST /api/verify-apk-url blocks Firebase Storage / 404 URLs, and self-update + real developer analytics enforce real counts", async () => {
  const services = createStoreServices({
    initial: {
      admins: {
        sa_uid_1: {
          uid: "sa_uid_1",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          active: true,
          revoked: false
        }
      },
      users: {
        dev_1: { uid: "dev_1", email: "dev1@moonask.store", role: "DEVELOPER" },
        dev_2: { uid: "dev_2", email: "dev2@moonask.store", role: "DEVELOPER" },
        user_1: { uid: "user_1", email: "user1@moonask.store", role: "USER" }
      }
    }
  });

  const saToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: true,
    role: "SUPER_ADMIN"
  });
  const dev1Token = createSessionToken({
    uid: "dev_1",
    email: "dev1@moonask.store",
    email_verified: true,
    admin: false,
    role: "DEVELOPER"
  });
  const userToken = createSessionToken({
    uid: "user_1",
    email: "user1@moonask.store",
    email_verified: true,
    admin: false,
    role: "USER"
  });

  // Spin up tiny mock remote CDN serving a real ZIP/PK header APK vs 404 vs HTML
  const validApkBytes = Buffer.concat([Buffer.from([0x50, 0x4b, 0x03, 0x04]), Buffer.alloc(2048, 0x41)]);
  const cdnServer = http.createServer((req, res) => {
    if (req.url === "/valid.apk") {
      if (req.method === "HEAD") {
        res.writeHead(200, {
          "Content-Type": "application/vnd.android.package-archive",
          "Content-Length": String(validApkBytes.length)
        });
        res.end();
        return;
      }
      res.writeHead(200, {
        "Content-Type": "application/vnd.android.package-archive",
        "Content-Length": String(validApkBytes.length)
      });
      res.end(validApkBytes);
      return;
    }
    if (req.url === "/html-error") {
      res.writeHead(200, { "Content-Type": "text/html", "Content-Length": "20" });
      res.end("<html>Not APK</html>");
      return;
    }
    res.writeHead(404);
    res.end();
  });
  await new Promise((resolve) => cdnServer.listen(0, "127.0.0.1", resolve));
  const cdnBase = `http://127.0.0.1:${cdnServer.address().port}`;

  try {
    await withTestServer(services, async (baseUrl) => {
      // 1) gs:// & firebasestorage URLs rejected
      const gsRes = await fetch(`${baseUrl}/api/verify-apk-url`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ url: "gs://bucket/app.apk" })
      });
      assert.equal(gsRes.status, 400);

      // 2) HTTP 404 rejected
      const notFoundRes = await fetch(`${baseUrl}/api/verify-apk-url`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ url: `${cdnBase}/missing.apk` })
      });
      assert.equal(notFoundRes.status, 400);

      // 3) HTML page masquerading as APK rejected
      const htmlRes = await fetch(`${baseUrl}/api/verify-apk-url`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ url: `${cdnBase}/html-error` })
      });
      assert.equal(htmlRes.status, 400);

      // 4) Valid remote APK passes
      const okProbeRes = await fetch(`${baseUrl}/api/verify-apk-url`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ url: `${cdnBase}/valid.apk` })
      });
      assert.equal(okProbeRes.status, 200);
      const probeJson = await okProbeRes.json();
      assert.equal(probeJson.ok, true);
      assert.equal(probeJson.sizeBytes, validApkBytes.length);

      // 5) Self-update blocks unreachable URL and succeeds on valid URL
      const blockedSelfUpdate = await fetch(`${baseUrl}/api/admin/store-config/self-update`, {
        method: "POST",
        headers: { Authorization: `Bearer ${saToken}`, "Content-Type": "application/json" },
        body: JSON.stringify({
          versionName: "2.0.0",
          versionCode: 20,
          apkUrl: `${cdnBase}/missing.apk`
        })
      });
      assert.equal(blockedSelfUpdate.status, 400);

      const okSelfUpdate = await fetch(`${baseUrl}/api/admin/store-config/self-update`, {
        method: "POST",
        headers: { Authorization: `Bearer ${saToken}`, "Content-Type": "application/json" },
        body: JSON.stringify({
          versionName: "2.0.0",
          versionCode: 20,
          apkUrl: `${cdnBase}/valid.apk`,
          releaseNotes: "Verified release"
        })
      });
      assert.equal(okSelfUpdate.status, 200);
      const latestDoc = (await services.db.collection("storeUpdates").doc("latest").get()).data();
      assert.equal(latestDoc.versionCode, 20);
      assert.equal(latestDoc.sizeBytes, validApkBytes.length);

      // 6) Real developer analytics (isolated to logged-in developer, $0 earnings)
      const subRes = await fetch(`${baseUrl}/api/developer/apps`, {
        method: "POST",
        headers: { Authorization: `Bearer ${dev1Token}`, "Content-Type": "application/json" },
        body: JSON.stringify({
          app: {
            id: "dev1_app",
            name: "Dev1 Real App",
            packageName: "com.dev1.real",
            apkDownloadUrl: `${cdnBase}/valid.apk`,
            fileSizeBytes: validApkBytes.length
          }
        })
      });
      assert.equal(subRes.status, 201);

      await fetch(`${baseUrl}/api/apps/dev1_app/install-started`, { method: "POST" });
      await fetch(`${baseUrl}/api/apps/dev1_app/download`, {
        method: "POST",
        headers: { Authorization: `Bearer ${userToken}`, "Content-Type": "application/json" },
        body: JSON.stringify({ completed: true })
      });
      await fetch(`${baseUrl}/api/apps/dev1_app/download`, {
        method: "POST",
        headers: { Authorization: `Bearer ${userToken}`, "Content-Type": "application/json" },
        body: JSON.stringify({ completed: true })
      });

      const analyticsRes = await fetch(`${baseUrl}/api/developer/analytics?range=7d`, {
        headers: { Authorization: `Bearer ${dev1Token}` }
      });
      assert.equal(analyticsRes.status, 200);
      const analytics = await analyticsRes.json();
      assert.equal(analytics.installStarted, 1);
      assert.equal(analytics.installCompleted, 2);
      assert.equal(analytics.uniqueInstallsCount, 1);
      assert.equal(analytics.earningsUsd, 0);
      assert.equal(analytics.dailySeries.length, 7);
      assert.equal(analytics.dailySeries[6].count, 2);
    });
  } finally {
    await new Promise((resolve) => cdnServer.close(resolve));
  }
});

test("POST /api/admin/verify-claims, force-logout user, and DELETE user enforce primary admin claims and revoke sessions", async () => {
  const services = createStoreServices({
    initial: {
      users: {
        sa_uid_1: {
          uid: "sa_uid_1",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          isEmailVerified: true
        },
        sa_uid_2: {
          uid: "sa_uid_2",
          email: "nmd770824@gmail.com",
          role: "SUPER_ADMIN",
          isEmailVerified: true
        },
        victim_1: {
          uid: "victim_1",
          email: "victim@moonask.store",
          role: "USER",
          isEmailVerified: true
        }
      },
      admins: {
        sa_uid_1: {
          uid: "sa_uid_1",
          email: "uddinsknijam102@gmail.com",
          role: "SUPER_ADMIN",
          active: true,
          revoked: false
        },
        sa_uid_2: {
          uid: "sa_uid_2",
          email: "nmd770824@gmail.com",
          role: "SUPER_ADMIN",
          active: true,
          revoked: false
        }
      }
    }
  });

  const primaryToken = createSessionToken({
    uid: "sa_uid_1",
    email: "uddinsknijam102@gmail.com",
    email_verified: true,
    admin: true,
    superAdmin: true,
    role: "SUPER_ADMIN"
  });
  const secondaryToken = createSessionToken({
    uid: "sa_uid_2",
    email: "nmd770824@gmail.com",
    email_verified: true,
    admin: true,
    superAdmin: true,
    role: "SUPER_ADMIN"
  });
  const userToken = createSessionToken({
    uid: "victim_1",
    email: "victim@moonask.store",
    email_verified: true,
    admin: false,
    role: "USER"
  });

  await withTestServer(services, async (baseUrl) => {
    const deniedUser = await fetch(`${baseUrl}/api/admin/verify-claims`, {
      method: "POST",
      headers: { Authorization: `Bearer ${userToken}` }
    });
    assert.equal(deniedUser.status, 403);

    const deniedSecondary = await fetch(`${baseUrl}/api/admin/verify-claims`, {
      method: "POST",
      headers: { Authorization: `Bearer ${secondaryToken}` }
    });
    assert.equal(deniedSecondary.status, 403);

    const okPrimary = await fetch(`${baseUrl}/api/admin/verify-claims`, {
      method: "POST",
      headers: { Authorization: `Bearer ${primaryToken}` }
    });
    assert.equal(okPrimary.status, 200);
    const okJson = await okPrimary.json();
    assert.equal(okJson.authorized, true);
    assert.equal(okJson.email, "uddinsknijam102@gmail.com");

    // Force-logout user updates forceLogoutAt and revokes tokens
    const forceRes = await fetch(`${baseUrl}/api/admin/users/victim_1/force-logout`, {
      method: "POST",
      headers: { Authorization: `Bearer ${primaryToken}`, "Content-Type": "application/json" },
      body: JSON.stringify({ reason: "Suspicious activity" })
    });
    assert.equal(forceRes.status, 200);
    assert.ok(services.store.users.victim_1.forceLogoutAt > 0);
    assert.ok(services.store.users.victim_1.tokensRevokedAfterSec > 0);

    // Primary Super Admin cannot be forced out or deleted
    const protectForce = await fetch(`${baseUrl}/api/admin/users/sa_uid_1/force-logout`, {
      method: "POST",
      headers: { Authorization: `Bearer ${primaryToken}` }
    });
    assert.equal(protectForce.status, 403);

    const protectDel = await fetch(`${baseUrl}/api/admin/users/sa_uid_1`, {
      method: "DELETE",
      headers: { Authorization: `Bearer ${primaryToken}` }
    });
    assert.equal(protectDel.status, 403);

    // Delete regular user removes record cleanly
    const delRes = await fetch(`${baseUrl}/api/admin/users/victim_1`, {
      method: "DELETE",
      headers: { Authorization: `Bearer ${primaryToken}` }
    });
    assert.equal(delRes.status, 200);
    assert.equal(services.store.users.victim_1, undefined);
  });
});



