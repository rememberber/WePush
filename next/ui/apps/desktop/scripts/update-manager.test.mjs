import test from "node:test";
import assert from "node:assert/strict";
import { createHash, generateKeyPairSync, sign } from "node:crypto";
import { spawn, execFile } from "node:child_process";
import { mkdtemp, mkdir, readFile, writeFile, rm, access, realpath } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { promisify } from "node:util";
import { compareVersions, desktopAssetName, selectRelease, checksumFromManifest, downloadVerified,
  UpdateManager, unixInstaller, windowsInstaller } from "../src/main/update-manager.ts";
import { releaseMetadata, metadataSignatureInput, verifyReleaseMetadata } from "../src/main/release-trust.ts";
const exec = promisify(execFile);
const digest = (value) => createHash("sha256").update(value).digest("hex");
const payload = Buffer.from("verified test archive");
const sha = digest(payload);
function release(version, platform = "darwin", arch = "arm64", extra = {}) {
  return { tag_name: "next-v" + version, draft: false, prerelease: false,
    body: "Release notes", assets: [{ name: desktopAssetName(version, platform, arch), size: payload.length, digest: "sha256:" + sha }, { name: "SHA256SUMS" }, { name: "release-metadata.json" }, { name: "release-metadata.json.sig" }],
    ...extra };
}

test("only selects highest stable Next version, never Classic or previews, and matches platform", () => {
  assert.equal(compareVersions("1.10.0", "1.9.9"), 1);
  assert.equal(compareVersions("1.3.2", "1.3.2-rc.1"), 1);
  assert.equal(compareVersions("1.3.2", "1.3.2"), 0);
  assert.equal(compareVersions("1.3.2", "1.4.0"), -1);
  const releases = [release("1.3.2"), release("99.0.0", "darwin", "arm64", { draft: true }),
    release("88.0.0", "darwin", "arm64", { prerelease: true }), release("99.0.0-rc.1"),
    { ...release("100.0.0"), tag_name: "v100.0.0" }, release("1.10.0"), release("1.9.0")];
  const selected = selectRelease(releases, "darwin", "arm64");
  assert.equal(selected.version, "1.10.0");
  assert.equal(selected.fileName, "wepush-next-desktop-1.10.0-macos-arm64.zip");
  assert.equal(selectRelease(releases, "win32", "x64").fileName, undefined);
  assert.equal(desktopAssetName("1.3.2", "linux", "x64"), "wepush-next-desktop-1.3.2-linux-x64.tar.gz");
  assert.equal(desktopAssetName("1.3.2", "win32", "x64"), "wepush-next-desktop-1.3.2-windows-x64.zip");
  assert.equal(desktopAssetName("1.3.2", "darwin", "x64"), undefined);
  assert.equal(selectRelease([release("1.3.2", "darwin", "arm64", { assets: [] })], "darwin", "arm64").fileName, undefined);
});

test("signed releases bind tag, repository, key and checksum; unsigned modern releases are ineligible", () => {
  const { privateKey, publicKey } = generateKeyPairSync("ed25519");
  const trusted = publicKey.export({ format: "der", type: "spki" }).toString("base64");
  const manifest = Buffer.from(sha + "  asset.zip\n");
  const metadata = releaseMetadata("next-v1.6.0", "a".repeat(40), manifest);
  const signature = sign(null, metadataSignatureInput(metadata), privateKey);
  assert.doesNotThrow(() => verifyReleaseMetadata(metadata, signature, manifest, "next-v1.6.0", trusted));
  assert.throws(() => verifyReleaseMetadata(metadata, signature, manifest, "next-v1.6.1", trusted));
  assert.throws(() => verifyReleaseMetadata(metadata, signature, Buffer.from("tampered"), "next-v1.6.0", trusted));
  assert.throws(() => verifyReleaseMetadata(metadata, signature, manifest, "next-v1.6.0"));
  assert.throws(() => verifyReleaseMetadata(Buffer.concat([metadata, Buffer.from(" ")]), signature, manifest, "next-v1.6.0", trusted));
  assert.throws(() => verifyReleaseMetadata(metadata, Buffer.alloc(64), manifest, "next-v1.6.0", trusted));
  const unsigned = release("1.6.0"); unsigned.assets = unsigned.assets.slice(0, 2);
  assert.equal(selectRelease([unsigned], "darwin", "arm64").fileName, undefined);
  const incomplete = release("1.5.9"); incomplete.assets.pop();
  assert.equal(selectRelease([incomplete], "darwin", "arm64").fileName, undefined);
});

test("manifest requires one exact digest and corrupt/truncated downloads are never published", async () => {
  const root = await mkdtemp(join(tmpdir(), "wepush-update-test-"));
  try {
    const name = "wepush-next-desktop-1.3.2-macos-arm64.zip";
    assert.equal(checksumFromManifest(sha + "  " + name + "\n", name), sha);
    assert.throws(() => checksumFromManifest(sha + "  other.zip", name));
    assert.throws(() => checksumFromManifest((sha + "  " + name + "\n").repeat(2), name));
    const path = join(root, name);
    await assert.rejects(downloadVerified(new Response(payload), path, payload.length, "0".repeat(64), () => {}));
    await assert.rejects(access(path)); await assert.rejects(access(path + ".partial"));
    await assert.rejects(downloadVerified(new Response(payload.subarray(0, 2)), path, payload.length, sha, () => {}));
    await assert.rejects(access(path));
    const progress = [];
    await downloadVerified(new Response(payload), path, payload.length, sha, (value) => progress.push(value));
    assert.deepEqual(await readFile(path), payload); assert.equal(progress.at(-1), 100);
  } finally { await rm(root, { recursive: true, force: true }); }
});

test("opt-in, independent offline version check, download, cache reuse, error and downgrade protection", async () => {
  const root = await mkdtemp(join(tmpdir(), "wepush-update-test-"));
  const originalFetch = globalThis.fetch;
  let calls = [], releaseVersion = "1.3.3", broken = false, badRedirect = false;
  globalThis.fetch = async (url) => {
    url = new URL(url); calls.push(url.href);
    if (badRedirect) return new Response(null, { status: 302, headers: { location: "https://evil.example/file" } });
    const name = desktopAssetName(releaseVersion, "darwin", "arm64");
    if (url.hostname === "api.github.com") return Response.json([release(releaseVersion, "darwin", "arm64", { assets: [{ name, size: payload.length, digest: "sha256:" + sha }, { name: "SHA256SUMS" }] })]);
    if (url.pathname.endsWith("SHA256SUMS")) return new Response(sha + "  " + name + "\n");
    if (url.pathname.endsWith(name)) return new Response(broken ? Buffer.alloc(payload.length) : payload);
    throw new Error("Unexpected request");
  };
  const manager = new UpdateManager({ version: "1.3.2", packaged: true, resources: root, userData: root, platform: "darwin", arch: "arm64" });
  let restarted;
  try {
    await manager.initialize(); assert.equal(calls.length, 0);
    assert.equal((await manager.check()).status, "available");
    broken = true; assert.equal((await manager.download()).status, "error"); assert.equal(manager.archivePath(), undefined);
    broken = false; assert.equal((await manager.download()).status, "ready");
    assert.deepEqual(await readFile(manager.archivePath()), payload);
    assert.equal((await manager.setPreferences({ autoCheck: true, autoDownload: false })).preferences.autoCheck, true);
    manager.dispose();
    restarted = new UpdateManager({ version: "1.3.2", packaged: true, resources: root, userData: root, platform: "darwin", arch: "arm64" });
    await restarted.initialize(); await restarted.check();
    calls = []; assert.equal((await restarted.download()).status, "ready");
    assert.equal(calls.length, 1); assert.match(calls[0], /SHA256SUMS$/);
    releaseVersion = "1.3.1"; assert.equal((await restarted.check()).status, "current");
    assert.equal((await restarted.download()).status, "current");
    badRedirect = true; assert.equal((await restarted.check()).status, "error");
    assert.match(restarted.getState().message, /不可信/);
    assert.ok(calls.every((url) => !url.includes("evil.example")));
  } finally { manager.dispose(); restarted?.dispose(); globalThis.fetch = originalFetch; await rm(root, { recursive: true, force: true }); }
});

test("modern updater rejects absent or invalid signature before caching or fetching archive", async () => {
  const root = await mkdtemp(join(tmpdir(), "wepush-signed-update-test-"));
  const originalFetch = globalThis.fetch;
  let unsigned = true, archiveCalls = 0;
  const version = "1.6.1", candidate = release(version);
  const name = candidate.assets[0].name, manifest = Buffer.from(sha + "  " + name + "\n");
  globalThis.fetch = async (url) => {
    url = new URL(url);
    if (url.hostname === "api.github.com") return Response.json([unsigned ? { ...candidate, assets: candidate.assets.slice(0, 2) } : candidate]);
    if (url.pathname.endsWith("/SHA256SUMS")) return new Response(manifest);
    if (url.pathname.endsWith("/release-metadata.json")) return new Response(releaseMetadata("next-v" + version, "a".repeat(40), manifest));
    if (url.pathname.endsWith("/release-metadata.json.sig")) return new Response(Buffer.alloc(64));
    archiveCalls++; return new Response(payload);
  };
  const manager = new UpdateManager({ version: "1.6.0", packaged: true, resources: root, userData: root, platform: "darwin", arch: "arm64" });
  try {
    await manager.check();
    assert.equal(manager.getState().fileName, undefined);
    assert.match(manager.getState().message, /签名缺失/);
    await manager.download();
    assert.equal(archiveCalls, 0);
    unsigned = false;
    await manager.check();
    assert.equal((await manager.download()).status, "error");
    assert.match(manager.getState().message, /签名校验失败/);
    assert.equal(archiveCalls, 0);
    assert.equal(manager.archivePath(), undefined);
  } finally { manager.dispose(); globalThis.fetch = originalFetch; await rm(root, { recursive: true, force: true }); }
});

test("external replacement helper swaps directories, preserves profile, and rolls back failed launch", { timeout: 60_000 }, async () => {
  const root = await realpath(await mkdtemp(join(tmpdir(), "wepush-update-helper-")));
  try {
    const windows = process.platform === "win32";
    for (const succeed of [true, false]) {
      const scenario = join(root, succeed ? "success" : "failure");
      const target = join(scenario, "WePush Next"), staged = join(scenario, "next"), backup = join(scenario, "previous");
      const profile = join(scenario, "profile"), ready = join(profile, "updates", "ready-test"), result = join(profile, "updates", "result"), log = join(profile, "updates", "log");
      await mkdir(target, { recursive: true }); await mkdir(staged); await mkdir(join(profile, "updates"), { recursive: true });
      await writeFile(join(profile, "data"), "do-not-overwrite"); await writeFile(join(target, "version"), "old"); await writeFile(join(staged, "version"), "new");
      const exe = windows ? "app.exe" : "app";
      if (windows) {
        // Compile tiny disposable executables for WaitForExit/rename/relaunch semantics on Windows CI.
        const code = 'using System;using System.IO;public class App {public static int Main(string[] a){foreach(var x in a){if(x.StartsWith("--user-data-dir=")){var p=x.Substring(16);' +
          (succeed ? 'File.WriteAllText(Path.Combine(p,"updates","ready-test"),"ready");' : '') + '}}return 0;}}';
        const oldCode = 'public class App {public static int Main(){return 0;}}';
        for (const [directory, source] of [[target, oldCode], [staged, code]]) {
          const file = join(directory, "source.cs"); await writeFile(file, source);
          await exec("powershell.exe", ["-NoProfile", "-NonInteractive", "-Command",
            "Add-Type -TypeDefinition (Get-Content -Raw -LiteralPath '" + file.replaceAll("'", "''") + "') -OutputAssembly '" +
            join(directory, exe).replaceAll("'", "''") + "' -OutputType ConsoleApplication"], { timeout: 30_000 });
        }
      } else {
        await writeFile(join(target, exe), "#!/bin/sh\nexit 0\n", { mode: 0o700 });
        await writeFile(join(staged, exe), succeed ? '#!/bin/sh\nprofile=${1#--user-data-dir=}\nprintf ready >"$profile/updates/ready-test"\n' : "#!/bin/sh\nexit 1\n", { mode: 0o700 });
      }
      const script = join(scenario, windows ? "install.ps1" : "install.sh");
      await writeFile(script, windows ? "\uFEFF" + windowsInstaller : unixInstaller, { mode: 0o700 });
      const old = spawn(process.execPath, ["-e", "setTimeout(()=>{},300)"], { stdio: "ignore" });
      const params = [String(old.pid), target, staged, backup, exe, profile, "test", ready, result, log, "1.3.3"];
      try {
        await exec(windows ? "powershell.exe" : "/bin/sh", windows ? ["-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", script, ...params] : [script, ...params],
          { timeout: 45_000 });
      } catch (error) { assert.fail(String(error) + "\n" + await readFile(log, "utf8").catch(() => "")); }
      const reported = await readFile(result, "utf8");
      const helperLog = await readFile(log, "utf8").catch(() => "");
      assert.match(reported, succeed ? /已升级/ : /已恢复/, helperLog);
      assert.equal(await readFile(join(target, "version"), "utf8"), succeed ? "new" : "old");
      assert.equal(await readFile(join(profile, "data"), "utf8"), "do-not-overwrite");
      if (succeed) assert.equal(await readFile(join(backup, "version"), "utf8"), "old");
    }
  } finally {
    // The helper deliberately relaunches the restored executable asynchronously.
    // Windows may still hold its executable/directory open when the helper exits.
    await rm(root, { recursive: true, force: true, maxRetries: 12, retryDelay: 150 });
  }
});
