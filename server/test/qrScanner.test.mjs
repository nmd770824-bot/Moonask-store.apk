import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { parseScannedQrPayload, describeCameraAccessError } from "../../public/qr-scanner.js";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PUBLIC_DIR = path.resolve(__dirname, "../../public");

const SAMPLE_APPS = [
  {
    id: "app_com_moonask_notes_1",
    name: "MoonAsk Notes",
    packageName: "com.moonask.notes",
    versionName: "2.1.0",
    apkDownloadUrl: "https://moonaskstore.com/vault/apps/app_com_moonask_notes_1/releases/2/notes.apk"
  }
];

test("parseScannedQrPayload extracts MoonAsk detail links, deep links, package names, and direct APK URLs", () => {
  const detailQuery = parseScannedQrPayload("https://moonaskstore.com/?app=app_com_moonask_notes_1", {
    currentOrigin: "https://moonaskstore.com",
    knownApps: SAMPLE_APPS
  });
  assert.equal(detailQuery.ok, true);
  assert.equal(detailQuery.kind, "app_detail");
  assert.equal(detailQuery.appId, "app_com_moonask_notes_1");
  assert.equal(detailQuery.app?.name, "MoonAsk Notes");

  const detailPath = parseScannedQrPayload("https://www.moonaskstore.com/app/app_com_moonask_notes_1", {
    currentOrigin: "https://moonaskstore.com",
    knownApps: SAMPLE_APPS
  });
  assert.equal(detailPath.ok, true);
  assert.equal(detailPath.kind, "app_detail");
  assert.equal(detailPath.appId, "app_com_moonask_notes_1");

  const deepLink = parseScannedQrPayload("moonaskstore://app/app_com_moonask_notes_1", {
    knownApps: SAMPLE_APPS
  });
  assert.equal(deepLink.ok, true);
  assert.equal(deepLink.kind, "app_detail");
  assert.equal(deepLink.appId, "app_com_moonask_notes_1");

  const directApk = parseScannedQrPayload(SAMPLE_APPS[0].apkDownloadUrl, {
    currentOrigin: "https://moonaskstore.com",
    knownApps: SAMPLE_APPS
  });
  assert.equal(directApk.ok, true);
  assert.equal(directApk.kind, "apk_download");
  assert.equal(directApk.appId, "app_com_moonask_notes_1");
  assert.equal(directApk.downloadUrl, SAMPLE_APPS[0].apkDownloadUrl);

  const genericHttpsApk = parseScannedQrPayload("https://cdn.example.com/releases/app-release.apk");
  assert.equal(genericHttpsApk.ok, true);
  assert.equal(genericHttpsApk.kind, "apk_download");
  assert.equal(genericHttpsApk.downloadUrl, "https://cdn.example.com/releases/app-release.apk");

  const byPackage = parseScannedQrPayload("com.moonask.notes", { knownApps: SAMPLE_APPS });
  assert.equal(byPackage.ok, true);
  assert.equal(byPackage.kind, "app_detail");
  assert.equal(byPackage.appId, "app_com_moonask_notes_1");
});

test("parseScannedQrPayload rejects unsafe schemes and insecure HTTP APK links", () => {
  const jsScheme = parseScannedQrPayload("javascript:alert(1)");
  assert.equal(jsScheme.ok, false);
  assert.equal(jsScheme.kind, "unsafe");

  const dataScheme = parseScannedQrPayload("data:text/html,<script>alert(1)</script>");
  assert.equal(dataScheme.ok, false);
  assert.equal(dataScheme.kind, "unsafe");

  const insecureApk = parseScannedQrPayload("http://untrusted.example.com/evil.apk");
  assert.equal(insecureApk.ok, false);
  assert.equal(insecureApk.kind, "unsafe");

  const empty = parseScannedQrPayload("   ");
  assert.equal(empty.ok, false);
  assert.equal(empty.kind, "empty");
});

test("describeCameraAccessError returns actionable messages for permissions, hardware, and HTTPS", () => {
  assert.match(describeCameraAccessError({ name: "NotAllowedError" }, true), /permission denied/i);
  assert.match(describeCameraAccessError({ name: "NotFoundError" }, true), /no camera found/i);
  assert.match(describeCameraAccessError({ name: "NotReadableError" }, true), /busy/i);
  assert.match(describeCameraAccessError(new Error("insecure"), false), /HTTPS/i);
});

test("public web UI wires QR scanner modal, camera controls, and file/manual fallbacks cleanly", () => {
  const html = fs.readFileSync(path.join(PUBLIC_DIR, "index.html"), "utf8");
  const appJs = fs.readFileSync(path.join(PUBLIC_DIR, "app.js"), "utf8");
  assert.match(html, /id="hero-scan-qr-btn"/);
  assert.match(html, /id="toolbar-scan-qr-btn"/);
  assert.match(html, /id="qr-scanner-modal"/);
  assert.match(html, /id="qr-scanner-video"/);
  assert.match(html, /id="qr-file-input"/);
  assert.match(html, /id="qr-manual-form"/);
  assert.match(appJs, /parseScannedQrPayload/);
  assert.match(appJs, /createQrCameraScanner/);
});
