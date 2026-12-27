// Test an actual unpacked native client using a fresh OS temporary profile.
// Never stop an existing backend or use real recipient data.
import {mkdtemp,readFile,rm,stat} from "node:fs/promises";
import {tmpdir} from "node:os";
import {join,resolve} from "node:path";
import {spawn} from "node:child_process";
import {createServer} from "node:net";
import {verifyMacDmg} from "./macos-dmg.mjs";
const edition=process.argv[2];
if(!["full","lite"].includes(edition)) throw Error("Usage: native-smoke.mjs full|lite");
for(const port of [18990,19090]) await new Promise((ok,fail)=>{
  const server=createServer();
  server.once("error",()=>fail(Error("Existing local backend or reserved port: "+port)));
  server.listen(port,"127.0.0.1",()=>server.close(ok));
});
const root=resolve(import.meta.dirname,"..");
const {version}=JSON.parse(await readFile(join(root,"package.json"),"utf8"));
const os=process.platform==="darwin"?"macos":process.platform==="win32"?"windows":"linux";
const arch=process.arch;
const stem="wepush-next-desktop-tauri-"+(edition==="lite"?"lite-":"")+version+"-"+os+"-"+arch;
let executable=join(root,"release",stem,...(os==="macos"?["WePush Next.app","Contents","MacOS","wepush-next-tauri"]:["WePush Next",os==="windows"?"wepush-next-tauri.exe":"wepush-next-tauri"]));
await stat(executable);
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
  }
  const child=spawn(executable,["--wepush-profile-dir="+profile,"--wepush-native-smoke="+edition],{stdio:"inherit",cwd:profile});
  const code=await new Promise((ok,fail)=>{
    child.once("error",fail);child.once("exit",ok);
    timer=setTimeout(()=>{child.kill("SIGTERM");fail(Error("Native fixture timed out"));},180000);
  });
  const report=JSON.parse(await readFile(join(profile,"native-smoke-result.json"),"utf8"));
  if(code!==0||report.ok!==true||report.rendererReady!==true||report.edition!==edition||report.version!==version||
    report.webviewServiceReachable!==(edition==="full")||report.dryRunItems!==(edition==="full"?2:0)||report.persistedAfterRestart!==(edition==="full")) throw Error(JSON.stringify(report));
  console.log(JSON.stringify(report));
  await rm(profile,{recursive:true,force:true});
  if(installRoot) await rm(installRoot,{recursive:true,force:true});
} catch(e) { console.error("Retained isolated fixture for diagnosis:",profile,installRoot||""); throw e; }
finally {clearTimeout(timer);}
