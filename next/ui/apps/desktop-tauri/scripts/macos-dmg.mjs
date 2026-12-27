// Manual installer for macOS, separate from the signed ZIP OTA format.
// Only package the already-built, integrity-checked app, never an installed app.
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { mkdtemp, mkdir, lstat, readFile, readlink, rename, rm, rmdir, symlink, writeFile } from "node:fs/promises";
import { dirname, join, basename, resolve } from "node:path";
import { tmpdir } from "node:os";

const exec = promisify(execFile);
const appName = "WePush Next.app";
const hdiutil = "/usr/bin/hdiutil";
const codesign = "/usr/bin/codesign";
const validVersion = /^\d+\.\d+\.\d+$/;

function ensureMac(version, edition) {
  if (process.platform !== "darwin" || process.arch !== "arm64") throw Error("DMG is supported on macOS Apple Silicon only");
  if (!validVersion.test(version) || !["full", "lite"].includes(edition)) throw Error("Invalid version or edition");
}

async function checkApp(app, version, edition) {
  const resolved = resolve(app);
  if (basename(resolved) !== appName || !(await lstat(resolved)).isDirectory()) throw Error("Invalid DMG app directory");
  const resources = join(resolved, "Contents", "Resources");
  const marker = JSON.parse(await readFile(join(resources, "wepush-next-package.json"), "utf8"));
  if (marker.product !== "wepush-next-tauri" || marker.version !== version || marker.edition !== edition) throw Error("DMG app identity mismatch");
  const java = join(resources, "backend", "runtime", "bin", "java");
  const service = join(resources, "backend", "lib", "wepush-next-service.jar");
  const isFile = async p => lstat(p).then(x => x.isFile(), e => { if(e.code === "ENOENT") return false; throw e; });
  if ((await isFile(java)) !== (edition === "full") || (await isFile(service)) !== (edition === "full")) throw Error("DMG backend edition mismatch");
  const executable = join(resolved, "Contents", "MacOS", "wepush-next-tauri");
  const item = await lstat(executable);
  if (!item.isFile() || !(item.mode & 0o111)) throw Error("DMG executable missing or not executable");
  const arch = (await exec("/usr/bin/lipo", ["-archs", executable], {timeout: 60000})).stdout.trim();
  if (arch !== "arm64") throw Error("DMG app architecture mismatch");
  const plist = join(resolved, "Contents", "Info.plist");
  const bundleVersion = (await exec("/usr/libexec/PlistBuddy", ["-c", "Print CFBundleShortVersionString", plist])).stdout.trim();
  if (bundleVersion !== version) throw Error("DMG Info.plist version mismatch");
  await exec(codesign, ["--verify", "--deep", "--strict", resolved], {timeout: 120000});
  const description = await exec(codesign, ["-d", "--verbose=4", resolved], {timeout: 60000});
  const hash = description.stderr.match(/^CDHash=([a-f0-9]+)$/m)?.[1];
  if (!hash) throw Error("Cannot read app signature identity");
  return hash;
}

// Read-only private mount. Never recursively remove a path which might still be
// mounted if detach fails. No Finder automation, AppleEvents or admin rights.
export async function verifyMacDmg({dmg, app, version, edition, installTo}) {
  ensureMac(version, edition);
  const expected = await checkApp(app, version, edition);
  await exec(hdiutil, ["verify", dmg], {timeout: 180000});
  const mount = await mkdtemp(join(tmpdir(), "wepush-dmg-mount-"));
  let attached = false;
  try {
    await exec(hdiutil, ["attach", "-readonly", "-nobrowse", "-noautoopen", "-mountpoint", mount, dmg], {timeout: 180000});
    attached = true;
    const link = join(mount, "Applications");
    if (!(await lstat(link)).isSymbolicLink() || await readlink(link) !== "/Applications") throw Error("DMG Applications shortcut missing");
    const mountedApp = join(mount, appName);
    if (await checkApp(mountedApp, version, edition) !== expected) throw Error("DMG and ZIP app signature identities differ");
    if (installTo) {
      if (await lstat(installTo).then(() => true, e => { if(e.code === "ENOENT") return false; throw e; })) throw Error("Test install target already exists");
      await exec("/usr/bin/ditto", [mountedApp, installTo], {timeout: 180000});
      if (await checkApp(installTo, version, edition) !== expected) throw Error("Copied DMG app differs from original");
    }
    console.log(`Verified DMG (${edition} ${version}): integrity, Applications shortcut, exact app identity and code signature`);
  } finally {
    if (attached) await exec(hdiutil, ["detach", mount], {timeout: 60000});
    // hdiutil can remove its mountpoint; never rm -rf this path.
    await rmdir(mount).catch(e => { if(e.code !== "ENOENT") throw e; });
  }
}

export async function createMacDmg({app, dmg, version, edition}) {
  ensureMac(version, edition);
  await checkApp(app, version, edition);
  const temporary = await mkdtemp(join(dirname(dmg), ".wepush-dmg-build-"));
  try {
    const contents = join(temporary, "contents");
    await mkdir(contents);
    await exec("/usr/bin/ditto", [app, join(contents, appName)], {timeout: 180000});
    await symlink("/Applications", join(contents, "Applications"));
    await writeFile(join(contents, "安装说明 - Read Me.txt"),
      "WePush Next " + (edition === "full" ? "Full" : "Lite") + " " + version + "\n\n" +
      "安装：将 WePush Next.app 拖入 Applications（应用程序），完成后推出磁盘映像，再从应用程序打开。\n" +
      "旧 Electron 用户请先停止旧便携后端、备份并按官方指南迁移数据。不要覆盖正在运行的客户端。\n" +
      "本发行使用 ad-hoc 签名，未经过 Apple 公证。请遵循 macOS 系统安全提示；不要关闭 Gatekeeper。\n" +
      "更新：在已安装应用内检查新版本，自动更新使用官方签名 ZIP 包。\n\n" +
      "Install: drag WePush Next.app to Applications, eject the disk image, then open the installed app.\n" +
      "This app is ad-hoc signed, not Apple notarized. Follow macOS security prompts.\n" +
      "https://github.com/rememberber/WePush/blob/master/next/docs/tauri-migration.md\n", "utf8");
    const image = join(temporary, "installer.dmg");
    const volume = "WePush Next " + (edition === "full" ? "Full" : "Lite");
    await exec(hdiutil, ["create", "-fs", "HFS+", "-format", "UDZO", "-volname", volume, "-srcfolder", contents, image], {timeout: 300000, maxBuffer: 4*1024*1024});
    await verifyMacDmg({dmg: image, app, version, edition});
    // Only replace the deterministic local build artifact after it is verified.
    await rename(image, dmg);
  } finally {
    await rm(temporary, {recursive: true, force: true});
  }
}
