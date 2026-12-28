// Test an actual unpacked native client using a fresh OS temporary profile.
// Never stop an existing backend or use real recipient data.
import {mkdtemp,readFile,rm,stat,writeFile} from "node:fs/promises";
import {tmpdir} from "node:os";
import {join,resolve} from "node:path";
import {spawn, execFile} from "node:child_process";
import {promisify} from "node:util";
import {createHash} from "node:crypto";
import {createReadStream} from "node:fs";
import {createServer} from "node:net";
import {verifyMacDmg} from "./macos-dmg.mjs";
const edition=process.argv[2];
if(!["full","lite"].includes(edition)) throw Error("Usage: native-smoke.mjs full|lite");
for(const port of [18990,19090]) await new Promise((ok,fail)=>{
  const server=createServer();
  server.once("error",()=>fail(Error("Existing local backend or reserved port: "+port)));
  server.listen(port,"127.0.0.1",()=>server.close(ok));
});
const exec=promisify(execFile);
const root=resolve(import.meta.dirname,"..");
const {version}=JSON.parse(await readFile(join(root,"package.json"),"utf8"));
const os=process.platform==="darwin"?"macos":process.platform==="win32"?"windows":"linux";
const arch=process.arch;
const stem="wepush-next-desktop-tauri-"+(edition==="lite"?"lite-":"")+version+"-"+os+"-"+arch;
let executable=join(root,"release",stem,...(os==="macos"?["WePush Next.app","Contents","MacOS","wepush-next-tauri"]:["WePush Next",os==="windows"?"wepush-next-tauri.exe":"wepush-next-tauri"]));
const archiveName=stem+(os==="linux"?".tar.gz":".zip");
const archive=join(root,"release",archiveName);
await stat(archive);
const digest=async(path)=>{ const hash=createHash("sha256"); for await(const chunk of createReadStream(path)) hash.update(chunk); return hash.digest("hex"); };
const profile=await mkdtemp(join(tmpdir(),"wepush-tauri-smoke-"));
console.log("Isolated fixture:",profile);
let timer;
let installRoot;
try {
  // Exercise the same drag-install copy a macOS user receives, without touching
  // /Applications, user profiles or the machine's existing backend.
  if (os === "macos") {
    installRoot=await mkdtemp(join(tmpdir(),"wepush-tauri-dmg-install-"));
    const installed=join(installRoot,"WePush Next.app");
    await verifyMacDmg({dmg:join(root,"release",stem+".dmg"), app:join(root,"release",stem,"WePush Next.app"),version,edition,installTo:installed});
    executable=join(installed,"Contents","MacOS","wepush-next-tauri");
  } else {
    // Launch the exact published archive, not the staging directory. This is
    // deliberately a fresh writable installation and not the user's app.
    installRoot=await mkdtemp(join(tmpdir(),"wepush-tauri-archive-install-"));
    const tar=os==="windows"?join(process.env.SystemRoot||"C:\\Windows","System32","tar.exe"):"tar";
    await exec(tar,["-xf",archiveName,"-C",installRoot],{cwd:join(root,"release"),timeout:180000});
    executable=join(installRoot,stem,"WePush Next",os==="windows"?"wepush-next-tauri.exe":"wepush-next-tauri");
  }
  await stat(executable);
  const child=spawn(executable,["--wepush-profile-dir="+profile,"--wepush-native-smoke="+edition],{stdio:"inherit",cwd:profile});
  const code=await new Promise((ok,fail)=>{
    // Wait for the owned process to exit AND its stdio handles to close.
    child.once("error",fail);child.once("close",ok);
    timer=setTimeout(()=>{child.kill("SIGTERM");fail(Error("Native fixture timed out"));},180000);
  }).finally(()=>clearTimeout(timer));
  const report=JSON.parse(await readFile(join(profile,"native-smoke-result.json"),"utf8"));
  if(code!==0||report.ok!==true||report.rendererReady!==true||report.edition!==edition||report.version!==version||
    report.webviewServiceReachable!==true||report.dryRunItems!==(edition==="full"?2:0)||report.persistedAfterRestart!==(edition==="full")||
    report.disconnectRecovery!==(edition==="full")||report.liteRemoteFixture!==(edition==="lite")||report.realDispatches!==0) throw Error(JSON.stringify(report));
  const evidence={...report,platform:os,architecture:arch,checkedAt:new Date().toISOString(),
    archive:archiveName,archiveSha256:await digest(archive),actualInstallFormat:os==="macos"?"dmg":os==="linux"?"tar.gz":"zip",
    ...(os==="macos"?{dmgSha256:await digest(join(root,"release",stem+".dmg"))}:{})};
  // WebView2 can release its isolated profile/install file handles shortly
  // after the Tauri process closes. Node's bounded recursive rm retries handle
  // transient EBUSY/EPERM/ENOTEMPTY without swallowing a genuine cleanup failure.
  // Twenty linear 250ms retries allow at most 52.5s of delay per directory.
  const cleanupOptions={recursive:true,force:true,maxRetries:20,retryDelay:250};
  await rm(profile,cleanupOptions);
  if(installRoot) await rm(installRoot,cleanupOptions);
  console.log("Isolated profile and installation removed");
  console.log(JSON.stringify(evidence));
  await writeFile(join(root,"release",`native-smoke-${edition}.json`),JSON.stringify(evidence,null,2));
  if(process.env.GITHUB_STEP_SUMMARY) {
    const {appendFile}=await import("node:fs/promises");
    await appendFile(process.env.GITHUB_STEP_SUMMARY,`### Verified native ${edition} (${os}/${arch})\n\n\`\`\`json\n${JSON.stringify(evidence,null,2)}\n\`\`\`\n`);
  }
} catch(e) { console.error("Retained isolated fixture for diagnosis:",profile,installRoot||""); throw e; }
finally {clearTimeout(timer);}
