// Real packaged macOS Desktop update, staged in disposable directories.
// Uses a synthetic next patch and a fixture release response in Playwright's isolated main process.
// No production release, real recipient data, installed application, or real update settings are modified.
import assert from "node:assert/strict";
import { _electron as electron } from "@playwright/test";
import { createReadStream } from "node:fs";
import { createHash, generateKeyPairSync, sign } from "node:crypto";
import { execFile } from "node:child_process";
import { mkdir, mkdtemp, readFile, readdir, realpath, rm, stat, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { createConnection } from "node:net";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { promisify } from "node:util";
import { setTimeout as delay } from "node:timers/promises";
import { RELEASE_SIGNING_PUBLIC_KEY, releaseMetadata, metadataSignatureInput } from "../../desktop/src/main/release-trust.ts";

assert.equal(process.platform, "darwin");
const exec = promisify(execFile);
const here = dirname(fileURLToPath(import.meta.url));
const packaged = resolve(here, "../../desktop/release/WePush Next.app");
const root = await realpath(await mkdtemp(join(tmpdir(), "wepush-native-update-")));
const profile = join(root, "profile");
const target = join(root, "WePush Next.app");
const executable = join(target, "Contents/MacOS/WePush Next");
let desktop;
let portableStarted = false;
const portsFree = async () => !(await Promise.all([18990, 19090].map((port) => new Promise((done) => {
  const socket = createConnection({ host: "127.0.0.1", port });
  const finish = (occupied) => { socket.destroy(); done(occupied); };
  socket.once("connect", () => finish(true));
  socket.once("error", (error) => finish(error.code !== "ECONNREFUSED"));
  socket.setTimeout(1000, () => finish(true));
})))).some(Boolean);
try {
  await mkdir(profile);
  await writeFile(join(profile, "sentinel.txt"), "local-data-preserved");
  await exec("/usr/bin/ditto", [packaged, target]);
  // Replace the public key only in the disposable test copy; no production bypass.
  const { privateKey, publicKey } = generateKeyPairSync("ed25519");
  const trustFile = join(target, "Contents/Resources/app/dist/main/release-trust.js");
  const trustSource = await readFile(trustFile, "utf8");
  assert.ok(trustSource.includes(RELEASE_SIGNING_PUBLIC_KEY));
  await writeFile(trustFile, trustSource.replace(RELEASE_SIGNING_PUBLIC_KEY, publicKey.export({ format: "der", type: "spki" }).toString("base64")));
  await exec("/usr/bin/codesign", ["--force", "--deep", "--sign", "-", target], { timeout: 120_000 });
  const appMetadata = join(target, "Contents/Resources/app/package.json");
  const old = JSON.parse(await readFile(appMetadata, "utf8")).version;
  const [major, minor, patch] = old.split("-")[0].split(".").map(Number);
  const next = `${major}.${minor}.${patch + 1}`;
  const archiveName = `wepush-next-desktop-${next}-macos-${process.arch}`;
  const wrapper = join(root, archiveName);
  const newBundle = join(wrapper, "WePush Next.app");
  await mkdir(wrapper);
  await exec("/usr/bin/ditto", [packaged, newBundle]);
  const metadata = join(newBundle, "Contents/Resources/app/package.json");
  const appPackage = JSON.parse(await readFile(metadata, "utf8"));
  await writeFile(metadata, JSON.stringify({ ...appPackage, version: next }));
  for (const key of ["CFBundleVersion", "CFBundleShortVersionString"])
    await exec("/usr/bin/plutil", ["-replace", key, "-string", next, join(newBundle, "Contents/Info.plist")]);
  await exec("/usr/bin/codesign", ["--force", "--deep", "--sign", "-", newBundle], { timeout: 120_000 });
  const archive = join(root, archiveName + ".zip");
  await exec("/usr/bin/ditto", ["-c", "-k", "--sequesterRsrc", "--keepParent", wrapper, archive], { timeout: 180_000 });
  const hash = createHash("sha256");
  for await (const chunk of createReadStream(archive)) hash.update(chunk);
  const checksum = hash.digest("hex");
  const size = (await stat(archive)).size;
  const checksumBytes = Buffer.from(checksum + "  " + archiveName + ".zip\n");
  const signedMetadata = releaseMetadata("next-v" + next, "a".repeat(40), checksumBytes);
  const signature = sign(null, metadataSignatureInput(signedMetadata), privateKey);
  console.log("Native test fixture", old, "→", next, size, checksum.slice(0, 12));

  desktop = await electron.launch({ executablePath: executable, args: ["--user-data-dir=" + profile], timeout: 30_000 });
  const actualProfile = await desktop.evaluate(({ app }) => app.getPath("userData"));
  assert.equal(await realpath(actualProfile), await realpath(profile), "Refusing to test outside disposable profile");
  // Only this disposable app gets a local fixture; production has no configurable update origin.
  await desktop.evaluate(({ dialog }, fixture) => {
    const fs = process.getBuiltinModule("node:fs");
    const stream = process.getBuiltinModule("node:stream");
    const tag = "next-v" + fixture.next;
    const realFetch = globalThis.fetch.bind(globalThis);
    globalThis.fetch = async (input, init) => {
      const url = new URL(String(input));
      // Preserve the real isolated Service readiness probe.
      if (url.origin === "http://127.0.0.1:18990") return realFetch(input, init);
      if (url.hostname === "api.github.com") return Response.json([
        { tag_name: "v999.0.0", draft: false, prerelease: false, assets: [] },
        { tag_name: tag, draft: false, prerelease: false, body: "Synthetic native smoke test",
          assets: [{ name: fixture.fileName, size: fixture.size, digest: "sha256:" + fixture.checksum }, { name: "SHA256SUMS" }, { name: "release-metadata.json" }, { name: "release-metadata.json.sig" }] },
      ]);
      if (url.hostname === "github.com" && url.pathname.endsWith("/SHA256SUMS"))
        return new Response(fixture.checksum + "  " + fixture.fileName + "\n");
      if (url.hostname === "github.com" && url.pathname.endsWith("/release-metadata.json"))
        return new Response(Buffer.from(fixture.metadata, "base64"));
      if (url.hostname === "github.com" && url.pathname.endsWith("/release-metadata.json.sig"))
        return new Response(Buffer.from(fixture.signature, "base64"));
      if (url.hostname === "github.com" && url.pathname.endsWith("/" + fixture.fileName))
        return new Response(stream.Readable.toWeb(fs.createReadStream(fixture.archive)));
      throw new Error("Unexpected fixture update URL: " + url.href);
    };
    dialog.showMessageBox = async () => ({ response: 1, checkboxChecked: false });
  }, { next, archive, fileName: archiveName + ".zip", size, checksum, metadata: signedMetadata.toString("base64"), signature: signature.toString("base64") });
  const page = await desktop.firstWindow();
  await page.getByRole("button", { name: "暂不启用" }).click();
  await page.getByRole("button", { name: "设置", exact: true }).click();
  const local = await page.evaluate(() => window.wepushDesktop.service.status());
  if (!local.installed && await portsFree()) {
    assert.ok(local.portable.available && !local.portable.owned);
    const started = await page.evaluate(() => window.wepushDesktop.service.startPortable());
    assert.ok(started.ok, started.message);
    portableStarted = true;
    await writeFile(join(profile, "portable-service", "update-sentinel.txt"), "backend-data-preserved");
  } else {
    console.log("Portable phase skipped: a real system service or occupied port was detected.");
    assert.ok(!process.env.CI, "CI must exercise an active owned portable backend");
  }
  await page.getByRole("button", { name: "检查 Desktop 更新" }).click();
  await page.getByRole("button", { name: "下载更新", exact: true }).waitFor();
  await page.getByRole("button", { name: "下载更新", exact: true }).click();
  await page.getByRole("button", { name: "退出并自动安装" }).waitFor({ timeout: 120_000 });
  await page.getByRole("button", { name: "退出并自动安装" }).click().catch(() => undefined);
  const resultPath = join(profile, "updates", "last-install.txt");
  let result = "";
  for (let i = 0; i < 150; i++) {
    result = await readFile(resultPath, "utf8").catch(() => "");
    if (result) break;
    await delay(1000);
  }
  assert.match(result, /已升级到/);
  assert.equal(JSON.parse(await readFile(appMetadata, "utf8")).version, next);
  assert.equal(await readFile(join(profile, "sentinel.txt"), "utf8"), "local-data-preserved");
  assert.equal(JSON.parse(await readFile(join(profile, "updates", "preferences.json"), "utf8")).autoCheck, false);
  assert.ok(result.includes(next), result);
  const backupDirectory = (await readdir(root)).find((name) => name.startsWith(".wepush-next-update-"));
  assert.ok(backupDirectory);
  assert.equal(JSON.parse(await readFile(join(root, backupDirectory, "previous/Contents/Resources/app/package.json"), "utf8")).version, old);
  if (portableStarted) {
    assert.equal(await readFile(join(profile, "portable-service", "update-sentinel.txt"), "utf8"), "backend-data-preserved");
    assert.ok((await stat(join(profile, "portable-service", "wepush-next.db"))).size > 0);
    assert.ok(await portsFree(), "Owned portable backend must have stopped before replacement");
    assert.match(await readFile(join(profile, "portable-service", "service.log"), "utf8"), /关闭|shutdown|Shutdown/i);
  }
  console.log("REAL macOS user-entry upgrade: verified download, old app exited, new renderer ready, profile preserved");
} finally {
  // Playwright disposes the process dispatcher when the old instance exits.
  if (desktop) await desktop.close().catch(() => undefined);
  // Stop only the new main process from this disposable fixture, never the user's actual Desktop.
  const { stdout } = await exec("/bin/ps", ["-axo", "pid=,command="]);
  for (const line of stdout.split("\n")) {
    const match = /^\s*(\d+)\s+(.*)$/.exec(line);
    if (match && match[2].startsWith(executable) && match[2].includes("--user-data-dir=" + profile))
      try { process.kill(Number(match[1]), "SIGTERM"); } catch { /* exited */ }
  }
  await delay(1000);
  await rm(root, { recursive: true, force: true });
}
