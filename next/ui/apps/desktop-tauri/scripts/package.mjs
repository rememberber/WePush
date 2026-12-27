// Package the independently built Tauri shell. Each edition has its own archive
// name so the signed updater never replaces Lite with Full by surprise.
import { cp, mkdir, readFile, rm, stat, chmod, readdir } from "node:fs/promises";
import { execFile } from "node:child_process";
import { promisify } from "node:util";
import { join, resolve, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { createMacDmg } from "./macos-dmg.mjs";

const exec=promisify(execFile);
const root=resolve(dirname(fileURLToPath(import.meta.url)),"..");
const marker=JSON.parse(await readFile(join(root,"generated/resources/wepush-next-package.json"),"utf8"));
const os=process.platform==="darwin"?"macos":process.platform==="win32"?"windows":"linux";
const arch=process.arch;
if (!["macos","windows","linux"].includes(os)|| !["arm64","x64"].includes(arch)) throw Error("Unsupported packaging platform");
const stem="wepush-next-desktop-tauri-"+(marker.edition==="lite"?"lite-":"")+marker.version+"-"+os+"-"+arch;
const out=join(root,"release");
const wrapper=join(out,stem);
await mkdir(out,{recursive:true}); await rm(wrapper,{recursive:true,force:true});await mkdir(wrapper);
// Tauri copies resources into target/release as well as the final bundle.
 // Do not allow a previous Full build to leak into Lite or leave read-only files.
 async function clearGenerated(path) {
   try {
     const info=await stat(path);
     if(info.isDirectory()) {
       await chmod(path,info.mode|0o200);
       for(const name of await readdir(path)) await clearGenerated(join(path,name));
     } else await chmod(path,info.mode|0o200);
     await rm(path,{recursive:true,force:true});
   } catch(error) { if(error.code!=="ENOENT") throw error; }
 }
 await clearGenerated(join(root,"src-tauri","target","release","backend"));
 if(os==="macos") await clearGenerated(join(root,"src-tauri","target","release","bundle","macos","WePush Next.app"));
const bin=process.platform==="win32"?"wepush-next-tauri.exe":"wepush-next-tauri";
const runPnpm=(args,options)=>process.platform==="win32"
  ? exec("cmd.exe",["/d","/s","/c","pnpm "+args.join(" ")],options) : exec("pnpm",args,options);
if (os==="macos") {
  await runPnpm(["exec","tauri","build","--bundles","app","--","--locked"],{cwd:root,timeout:1200000,maxBuffer:16*1024*1024});
  const built=join(root,"src-tauri","target","release","bundle","macos","WePush Next.app");
  const destination=join(wrapper,"WePush Next.app");
  await exec("/usr/bin/ditto",[built,destination],{timeout:180000});
  await exec("/usr/bin/codesign",["--verify","--deep","--strict",destination],{timeout:60000});
} else {
  // Raw portable directory: user owns the unpacked folder; no admin install.
  // On Windows WebView2 is a system prerequisite, Linux uses WebKitGTK.
  await runPnpm(["exec","tauri","build","--no-bundle","--","--locked"],{cwd:root,timeout:1200000,maxBuffer:16*1024*1024});
  const destination=join(wrapper,"WePush Next");await mkdir(destination);
  await cp(join(root,"src-tauri","target","release",bin),join(destination,bin));
  if(os==="linux")await chmod(join(destination,bin),0o755);
  await cp(join(root,"generated","resources"),destination,{recursive:true});
}
const archive=join(out,stem+(os==="linux"?".tar.gz":".zip"));
await rm(archive,{force:true});
if(os==="macos")await exec("/usr/bin/zip",["-q","-r",archive,stem],{cwd:out,timeout:180000});
else if(os==="windows") {
  // Git for Windows can shadow Microsoft's bsdtar with GNU tar, which treats
  // D:\... as a remote host and cannot produce ZIP. Use the OS ZIP-capable
  // executable and a relative archive path in the known output directory.
  const systemTar=join(process.env.SystemRoot || "C:\\Windows","System32","tar.exe");
  await exec(systemTar,["-a","-c","-f",stem+".zip",stem],{cwd:out,timeout:180000});
}
else await exec("tar",["-czf",archive,"-C",out,stem],{timeout:180000});
console.log("Packaged "+archive+" "+(await stat(archive)).size+" bytes");

// The same signed app is available in two formats: DMG for manual installation,
// ZIP for the existing authenticated updater. Other platforms are unchanged.
if (os === "macos") {
  const dmg = join(out, stem + ".dmg");
  await createMacDmg({app: join(wrapper, "WePush Next.app"), dmg, version: marker.version, edition: marker.edition});
  console.log("Packaged " + dmg + " " + (await stat(dmg)).size + " bytes");
}
