import test from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { execFile } from "node:child_process";
import { mkdtemp, mkdir, readFile, rm, stat, symlink, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { promisify } from "node:util";
import { finished } from "node:stream/promises";
import { createPortableBackup, restorePortableBackup, importSystemBackup, exportSystemMigration } from "../src/main/portable-data.ts";
import { PortableLifecycle, linuxAutostartEntry, setLinuxAutostart } from "../src/main/portable-lifecycle.ts";
import { RotatingLog } from "../src/main/rotating-log.ts";
import { PortableService } from "../src/main/portable-service.ts";

async function fixture(action) {
  const root = await mkdtemp(join(tmpdir(), "wepush-p1-fixture-"));
  try { await action(root); } finally { await rm(root, { recursive: true, force: true }); }
}
async function file(root, path, contents) {
  const parts = path.split("/");
  const name = parts.pop();
  await mkdir(join(root, ...parts), { recursive: true, mode: 0o700 });
  await writeFile(join(root, ...parts, name), contents);
}
const sha = (data) => createHash("sha256").update(data).digest("hex");
async function verifyPrivateKey(path) {
  if (process.platform !== "win32") {
    assert.equal((await stat(path)).mode & 0o077, 0);
    return;
  }
  const script = [
    "$ErrorActionPreference = 'Stop'",
    "$sid = [System.Security.Principal.WindowsIdentity]::GetCurrent().User.Value",
    "$acl = [System.IO.File]::GetAccessControl($env:WEPUSH_TEST_KEY_PATH)",
    "$rules = $acl.GetAccessRules($true, $true, [System.Security.Principal.SecurityIdentifier])",
    "if ($acl.GetOwner([System.Security.Principal.SecurityIdentifier]).Value -ne $sid -or -not $acl.AreAccessRulesProtected -or $rules.Count -ne 1 -or $rules[0].IdentityReference.Value -ne $sid) { throw 'Restored key ACL is not owner-only' }",
  ].join("\n");
  await promisify(execFile)(join(process.env.SystemRoot || "C:\\Windows", "System32", "WindowsPowerShell", "v1.0", "powershell.exe"), ["-NoProfile", "-NonInteractive", "-EncodedCommand", Buffer.from(script, "utf16le").toString("base64")],
    { env: { ...process.env, WEPUSH_TEST_KEY_PATH: path }, windowsHide: true, timeout: 30_000 });
}

test("portable backup verifies hashes, excludes service logs, preserves pre-restore data", () => fixture(async (root) => {
  const data = join(root, "portable-service"), exports = join(root, "exports");
  await mkdir(exports);
  await file(data, "wepush-next.db", "fake database v1");
  await file(data, "secrets/master-key.json", "fake key");
  await file(data, "artifacts/example", "fake artifact");
  await file(data, "service.log", "not included");
  const backup = await createPortableBackup(data, exports, "1.4.0");
  const manifest = JSON.parse(await readFile(join(backup, "manifest.json"), "utf8"));
  await verifyPrivateKey(join(backup, "data", "secrets", "master-key.json"));
  assert.ok(!manifest.files.some((item) => item.path.startsWith("service.log")));
  await file(data, "wepush-next.db", "v2 user data");
  await assert.rejects(restorePortableBackup(data, backup, "1.3.3"), /版本高于/);
  const recovery = await restorePortableBackup(data, backup, "1.4.0");
  assert.equal(await readFile(join(data, "wepush-next.db"), "utf8"), "fake database v1");
  await verifyPrivateKey(join(data, "secrets", "master-key.json"));
  assert.equal(await readFile(join(recovery, "wepush-next.db"), "utf8"), "v2 user data");
  await file(backup, "data/secrets/master-key.json", "corrupt");
  await assert.rejects(restorePortableBackup(data, backup), /SHA-256/);
  assert.equal(await readFile(join(data, "secrets/master-key.json"), "utf8"), "fake key");
}));

test("backup rejects linked data and a destination inside live data", () => fixture(async (root) => {
  const data = join(root, "data");
  await mkdir(data);
  await mkdir(join(data, "nested"));
  await assert.rejects(createPortableBackup(data, join(data, "nested"), "1.4.0"), /不能位于/);
  if (process.platform !== "win32") {
    await file(root, "outside", "never read");
    await symlink(join(root, "outside"), join(data, "link"));
    await assert.rejects(createPortableBackup(data, root, "1.4.0"), /符号链接/);
  }
}));

async function systemBackup(root, platform, version = "1.4.0", overrides = "") {
  const serviceEnv = [
    "WEPUSH_MODE=standalone", "WEPUSH_DATABASE_KIND=sqlite", "WEPUSH_ARTIFACT_KIND=local",
    "WEPUSH_DATABASE_PATH=/var/lib/wepush-next/service/wepush-next.db",
    "WEPUSH_MASTER_KEY_PATH=/var/lib/wepush-next/service/secrets/master-key.json",
    "WEPUSH_ARTIFACT_ROOT=/var/lib/wepush-next/service/artifacts",
    "WEPUSH_AGENT_CA_KEY_PATH=/var/lib/wepush-next/service/agent-ca/ca-key.pem",
    "WEPUSH_AGENT_CA_CERTIFICATE_PATH=/var/lib/wepush-next/service/agent-ca/ca-certificate.pem", overrides
  ].join("\n");
  const entries = {
    [platform === "windows" ? "payload/data/service.env" : "payload/config/service.env"]: serviceEnv,
    "payload/data/service/wepush-next.db": "fake system db",
    "payload/data/service/secrets/master-key.json": "fake system master",
    "payload/data/service/artifacts/item": "system artifact"
  };
  for (const [path, contents] of Object.entries(entries)) await file(root, path, contents);
  await file(root, "BACKUP-MANIFEST", "format=wepush-next-backup-v1\nplatform=" + platform + "\nproductVersion=" + version + "\n");
  await file(root, "SHA256SUMS", Object.entries(entries).map(([path, value]) => sha(value) + "  " + path).join("\n") + "\n");
}

test("offline system backup import/export preserves source, validates format and produces official restore archive", () => fixture(async (root) => {
  const platform = process.platform === "win32" ? "windows" : process.platform === "darwin" ? "macos" : "linux";
  const source = join(root, "source"), data = join(root, "portable-service"), destination = join(root, "exports");
  await systemBackup(source, platform);
  await mkdir(destination);
  await file(data, "wepush-next.db", "prior portable");
  const recovery = await importSystemBackup(data, source, "1.4.0");
  assert.equal(await readFile(join(data, "wepush-next.db"), "utf8"), "fake system db");
  await verifyPrivateKey(join(data, "secrets", "master-key.json"));
  assert.equal(await readFile(join(recovery, "wepush-next.db"), "utf8"), "prior portable");
  await file(data, "wepush-next.db", "portable database after migration");
  const archive = await exportSystemMigration(data, source, destination, "1.4.0");
  await verifyPrivateKey(archive);
  const unpacked = join(root, "unpacked");
  await mkdir(unpacked);
  await promisify(execFile)(platform === "windows" ? "tar.exe" : "tar", ["-xf", archive, "-C", unpacked]);
  const second = join(root, "second");
  await importSystemBackup(second, unpacked, "1.4.0");
  assert.equal(await readFile(join(second, "wepush-next.db"), "utf8"), "portable database after migration");
  await verifyPrivateKey(join(second, "secrets", "master-key.json"));
  assert.equal(await readFile(join(source, "payload/data/service/wepush-next.db"), "utf8"), "fake system db");
  const disallowed = join(root, "remote");
  await systemBackup(disallowed, platform, "1.4.0", "WEPUSH_EXECUTION_MODE=remote");
  await assert.rejects(importSystemBackup(data, disallowed, "1.4.0"), /Standalone/);
}));

test("rolling log stays bounded and preserves newest output", () => fixture(async (root) => {
  const path = join(root, "service.log");
  const writer = new RotatingLog(path, 8, 2, (error) => { throw error; });
  await writer.initialize();
  writer.write(Buffer.from("1111111122222222333333334444"));
  writer.end();
  await finished(writer);
  assert.equal(await readFile(path, "utf8"), "4444");
  assert.equal(await readFile(path + ".1", "utf8"), "33333333");
  assert.equal(await readFile(path + ".2", "utf8"), "22222222");
}));

test("Linux autostart escapes paths and only edits its own fixture entry", () => fixture(async (root) => {
  const executable = join(root, "WePush % App");
  assert.match(linuxAutostartEntry(executable), /%% App/);
  const path = join(root, "autostart", "managed.desktop");
  await setLinuxAutostart(path, executable, true);
  assert.match(await readFile(path, "utf8"), /Managed by WePush/);
  await setLinuxAutostart(path, executable, false);
  await file(root, "autostart/managed.desktop", "someone else's entry");
  await assert.rejects(setLinuxAutostart(path, executable, true), /同名启动项/);
  await assert.rejects(setLinuxAutostart(path, executable, false), /同名启动项/);
}));

test("preference and rollback metadata persist in isolated profile", () => fixture(async (root) => {
  const service = new PortableService(root, join(root, "none"));
  const manager = new PortableLifecycle(service, root, "1.4.0");
  await manager.initialize();
  await manager.setPreferences({ autoStartPortable: true, firstRunComplete: true });
  const reloaded = new PortableLifecycle(service, root, "1.4.0");
  await reloaded.initialize();
  const state = await reloaded.state();
  assert.equal(state.preferences.autoStartPortable, true);
  assert.equal(state.preferences.firstRunComplete, true);
  assert.equal(state.preferences.launchAtLogin, false);
  assert.equal(state.rollbackAvailable, false);
}));
