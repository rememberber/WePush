package com.fangxuele.tool.push.update;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

/** JDK-only file transaction helpers shared by the app and independent updater. */
public final class ClassicUpdateFiles {
    static final String STAGE_PREFIX=".wepush-classic-update-";
    static final String IDENTITY="classic-update.identity";
    static final String PLAN="plan.properties";
    static final String READY="ready";
    static final String COMPLETE="completed";
    static final String LOG="update.log";
    static final long MAX_UNPACKED=3L*1024*1024*1024;
    private static final int MAX_FILES=35000;
    private static FileChannel instanceChannel;
    private static FileLock instanceLock;
    private ClassicUpdateFiles(){}

    public static Path privateDirectory(Path path) throws IOException {
        if(!Files.exists(path,NOFOLLOW_LINKS))try{Files.createDirectory(path,PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));}
        catch(UnsupportedOperationException e){Files.createDirectory(path);}
        if(!Files.isDirectory(path,NOFOLLOW_LINKS)||!path.toRealPath().equals(path.toAbsolutePath().normalize()))throw new IOException("Unsafe update directory: "+path);
        return path;
    }
    public static Path profile() throws IOException {
        Path home=Path.of(System.getProperty("user.home")).toRealPath();return privateDirectory(home.resolve(".WePush5"));
    }
    public static Path cache() throws IOException{return privateDirectory(profile().resolve("classic-updates"));}
    public static synchronized boolean acquireInstance() throws IOException {
        if(instanceLock!=null&&instanceLock.isValid())return true;
        Path lock=profile().resolve("classic-instance.lock");if(Files.isSymbolicLink(lock))throw new IOException("Unsafe Classic instance lock");
        instanceChannel=FileChannel.open(lock,StandardOpenOption.CREATE,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
        try{instanceLock=instanceChannel.tryLock();}catch(OverlappingFileLockException e){instanceLock=null;}
        if(instanceLock==null){instanceChannel.close();instanceChannel=null;return false;}
        return true;
    }
    public static synchronized boolean hasInstanceLock(){return instanceLock!=null&&instanceLock.isValid();}
    static Path archivePath(Path root,String name) throws IOException {
        if(name.isBlank()||name.length()>400||name.indexOf('\\')>=0||name.indexOf(':')>=0||name.indexOf('\0')>=0||name.indexOf('\r')>=0||name.indexOf('\n')>=0||name.startsWith("/"))throw new IOException("Unsafe archive path");
        String[] pieces=name.split("/",-1);for(String s:pieces)if(s.isEmpty()||s.equals(".")||s.equals("..")||s.endsWith(".")||s.endsWith(" ")||s.matches("(?i)(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(\\..*)?"))throw new IOException("Unsafe archive component");
        Path dest=root.resolve(name).normalize();if(!dest.startsWith(root)||dest.equals(root))throw new IOException("Unsafe archive destination");return dest;
    }
    static void safeParents(Path root,Path file) throws IOException {
        Path parent=file.getParent();while(parent!=null&&!parent.equals(root)){
            if(!Files.isDirectory(parent,NOFOLLOW_LINKS)||Files.isSymbolicLink(parent)||!parent.toRealPath().equals(parent.toAbsolutePath().normalize()))throw new IOException("Missing or linked archive parent: "+parent);parent=parent.getParent();}
        if(parent==null)throw new IOException("Path escaped root");
    }
    static void mode(Path path,String value) throws IOException {
        if(!value.matches("[0-7]{3}"))throw new IOException("Bad archive permissions");
        int bits=Integer.parseInt(value,8);if(Files.getFileStore(path).supportsFileAttributeView("posix")){
            Set<PosixFilePermission> p=EnumSet.noneOf(PosixFilePermission.class);PosixFilePermission[] all=PosixFilePermission.values();for(int i=0;i<9;i++)if((bits&(1<<(8-i)))!=0)p.add(all[i]);Files.setPosixFilePermissions(path,p);
        }
    }
    /** Explicit layout is signed as part of ZIP, including permissions and relative symbolic links. */
    static void extract(Path zipPath,Path root,String version,String platform) throws IOException {
        Files.createDirectory(root);
        root=root.toRealPath();
        try(ZipFile zip=new ZipFile(zipPath.toFile(),StandardCharsets.UTF_8)){
            Map<String,ZipEntry> entries=new HashMap<>();var en=zip.entries();while(en.hasMoreElements()){ZipEntry e=en.nextElement();if(entries.put(e.getName(),e)!=null||entries.size()>MAX_FILES+1||e.isDirectory())throw new IOException("Duplicate, directory or excessive ZIP entry");}
            ZipEntry meta=entries.remove("layout.tsv");if(meta==null||meta.getSize()<0||meta.getSize()>8*1024*1024)throw new IOException("Invalid layout manifest");
            byte[] bytes;try(InputStream in=zip.getInputStream(meta)){bytes=in.readNBytes(8*1024*1024+1);}if(bytes.length>8*1024*1024)throw new IOException("Layout too large");
            String[] lines=new String(bytes,StandardCharsets.UTF_8).split("\n",-1);if(lines.length<5||!lines[0].equals("wepush-classic-layout-v1")||!lines[1].equals("version="+version)||!lines[2].equals("platform="+platform)||!lines[lines.length-1].isEmpty())throw new IOException("Wrong package identity");
            Map<String,String[]> layout=new LinkedHashMap<>();Set<String> folded=new HashSet<>();long unpacked=0;
            for(int i=3;i<lines.length-1;i++){
                String[] t=lines[i].split("\t",-1);if(t.length<3||!Set.of("d","f","l").contains(t[0])||!t[1].matches("[0-7]{3}")||(t[0].equals("l")?t.length!=4:t.length!=3))throw new IOException("Invalid layout entry");
                archivePath(root,t[2]);if(!folded.add(t[2].toLowerCase(Locale.ROOT))||layout.put(t[2],t)!=null||layout.size()>MAX_FILES)throw new IOException("Duplicate layout path");
                if(t[0].equals("f")){ZipEntry e=entries.get("app/"+t[2]);if(e==null||e.getSize()<0||e.getSize()>MAX_UNPACKED-unpacked)throw new IOException("Missing or excessive file");unpacked+=e.getSize();}
            }
            long count=layout.values().stream().filter(t->t[0].equals("f")).count();if(count!=entries.size())throw new IOException("Unexpected ZIP file");
            // Directories first, links last. No archive-created symlinks can redirect file writes.
            var dirs=layout.values().stream().filter(t->t[0].equals("d")).sorted(Comparator.comparingInt(t->t[2].split("/").length)).toList();
            for(String[] t:dirs){Path p=archivePath(root,t[2]);safeParents(root,p);Files.createDirectory(p);}
            for(String[] t:layout.values())if(t[0].equals("f")){
                Path p=archivePath(root,t[2]);safeParents(root,p);ZipEntry e=entries.get("app/"+t[2]);long written=0;byte[] buffer=new byte[65536];try(InputStream in=zip.getInputStream(e);OutputStream out=Files.newOutputStream(p,StandardOpenOption.CREATE_NEW)){
                    for(int n;(n=in.read(buffer))!=-1;){written+=n;if(written>e.getSize())throw new IOException("Unpacked size mismatch");out.write(buffer,0,n);}}
                if(written!=e.getSize())throw new IOException("Unpacked size mismatch");mode(p,t[1]);
            }
            for(String[] t:layout.values())if(t[0].equals("l")){
                if(platform.startsWith("windows"))throw new IOException("Unexpected Windows link");Path p=archivePath(root,t[2]);safeParents(root,p);String link=t[3];if(link.isBlank()||link.indexOf('\\')>=0||link.indexOf(':')>=0||link.indexOf('\0')>=0||link.startsWith("/"))throw new IOException("Unsafe link");Path relative=Path.of(link), resolved=p.getParent().resolve(relative).normalize();if(!resolved.startsWith(root)||resolved.equals(root)||!layout.containsKey(root.relativize(resolved).toString().replace(File.separatorChar,'/')))throw new IOException("Link escapes package or missing target");Files.createSymbolicLink(p,relative);
            }
            for(String[] t:layout.values())if(t[0].equals("l")){Path p=archivePath(root,t[2]);if(!p.toRealPath().startsWith(root.toRealPath()))throw new IOException("Link escapes package");}
            for(String[] t:dirs.reversed())mode(archivePath(root,t[2]),t[1]);
        }
        checkIdentity(root,version,platform);
    }
    static void checkIdentity(Path root,String version,String platform) throws IOException {
        Path marker=root.resolve(platform.startsWith("mac")?"Contents/Resources/"+IDENTITY:IDENTITY);if(!Files.isRegularFile(marker,NOFOLLOW_LINKS)||Files.size(marker)>256||!Files.readString(marker).equals("WePush Classic\n"+version+"\n"+platform+"\n"))throw new IOException("Not a valid Classic update package");
        Path launcher=launcher(root,platform);if(!Files.isRegularFile(launcher,NOFOLLOW_LINKS)||(!platform.startsWith("windows")&&!Files.isExecutable(launcher)))throw new IOException("Missing Classic launcher");
        boolean jar=false;try(var paths=Files.walk(root,5)){jar=paths.anyMatch(p->Files.isRegularFile(p,NOFOLLOW_LINKS)&&Set.of("WePush-"+version+".jar","WePush-"+version+"-runnable.jar").contains(p.getFileName().toString()));}
        if(!jar)throw new IOException("Classic JAR version is missing");
    }
    static Path launcher(Path root,String platform) throws IOException {
        if(platform.startsWith("mac")){
            Path plist=root.resolve("Contents/Info.plist");if(!Files.isRegularFile(plist,NOFOLLOW_LINKS)||Files.size(plist)>1024*1024)throw new IOException("Missing Classic Info.plist");
            try{
                var factory=DocumentBuilderFactory.newInstance();factory.setFeature("http://xml.org/sax/features/external-general-entities",false);factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd",false);factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_DTD,"");factory.setAttribute(javax.xml.XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
                NodeList keys=factory.newDocumentBuilder().parse(plist.toFile()).getElementsByTagName("key");String exec=null;boolean main=false;
                for(int i=0;i<keys.getLength();i++){Node key=keys.item(i),next=key.getNextSibling();while(next!=null&&next.getNodeType()!=Node.ELEMENT_NODE)next=next.getNextSibling();if(next==null)continue;if(key.getTextContent().equals("CFBundleExecutable"))exec=next.getTextContent();if(key.getTextContent().equals("MainClass")&&Set.of("com.fangxuele.tool.push.App","com.fangxuele.tool.push.update.ClassicBootstrap").contains(next.getTextContent()))main=true;}
                if(!main||exec==null||!exec.matches("[A-Za-z0-9._-]+"))throw new IOException("Not a Classic application bundle");return root.resolve("Contents/MacOS").resolve(exec);
            }catch(Exception e){throw new IOException("Invalid Classic Info.plist",e);}
        }
        return root.resolve(platform.startsWith("windows")?"WePush.exe":"WePush");
    }
    public static Path locateRoot(Path appJar,Path javaHome,String version,String platform) throws IOException {
        Path jar=appJar.toRealPath(),java=javaHome.toRealPath();if(!Files.isRegularFile(jar,NOFOLLOW_LINKS)||!Set.of("WePush-"+version+".jar","WePush-"+version+"-runnable.jar").contains(jar.getFileName().toString()))throw new IOException("当前不是可自动替换的 Classic 官方安装包，请手动安装");
        for(Path p=jar.getParent();p!=null;p=p.getParent()){
            String n=p.getFileName()==null?"":p.getFileName().toString();if(!(platform.startsWith("mac")?n.equals("WePush.app"):n.equals("WePush")))continue;
            if(!java.startsWith(p)||!p.toRealPath().equals(p)||!Files.isWritable(p.getParent())||!Files.isRegularFile(launcher(p,platform),NOFOLLOW_LINKS))break;
            if(!platform.startsWith("mac")){
                // Package-manager or installer-owned installations must be upgraded by that installer.
                if(!p.startsWith(Path.of(System.getProperty("user.home")).toRealPath()))break;
                String lower=p.toString().toLowerCase(Locale.ROOT);if(lower.startsWith("/usr/")||lower.startsWith("/opt/")||lower.contains("program files")||lower.contains("programdata"))break;
                try(var children=Files.list(p)){if(children.anyMatch(x->x.getFileName().toString().toLowerCase(Locale.ROOT).matches("(?:unins|uninstall|uninst).*\\.exe")))break;}
            }
            return p;
        }
        throw new IOException("当前安装位置或安装方式不支持安全替换，请从官方发行页手动安装");
    }
    static void copyRuntime(Path source,Path target) throws IOException {
        Files.createDirectory(target);
        for(String entry:List.of("bin","lib","conf","legal","release")){
            Path from=source.resolve(entry);if(!Files.exists(from,NOFOLLOW_LINKS))continue;
            Files.walkFileTree(from,new SimpleFileVisitor<>(){
                @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs)throws IOException{Files.createDirectory(target.resolve(source.relativize(dir)));return FileVisitResult.CONTINUE;}
                @Override public FileVisitResult visitFile(Path f,BasicFileAttributes attrs)throws IOException{Path out=target.resolve(source.relativize(f));if(attrs.isSymbolicLink()){
                    Path l=Files.readSymbolicLink(f);Path resolved=f.getParent().resolve(l).normalize();if(l.isAbsolute()||!resolved.startsWith(source)||!f.toRealPath().startsWith(source))throw new IOException("Unsafe bundled runtime link");Files.createSymbolicLink(out,l);
                }else if(attrs.isRegularFile())Files.copy(f,out,COPY_ATTRIBUTES);else throw new IOException("Unexpected runtime file");return FileVisitResult.CONTINUE;}
            });
        }
    }
    static Path javaExecutable(Path home,String platform){return home.resolve("bin").resolve(platform.startsWith("windows")?"java.exe":"java");}
    static void deleteTree(Path path) throws IOException {if(!Files.exists(path,NOFOLLOW_LINKS))return;if(Files.isSymbolicLink(path))throw new IOException("Refusing linked cleanup root");Path realRoot=path.toRealPath();Files.walkFileTree(path,new SimpleFileVisitor<>(){
        @Override public FileVisitResult preVisitDirectory(Path dir,BasicFileAttributes attrs)throws IOException{if(Files.isSymbolicLink(dir)||!dir.toRealPath().equals(realRoot.resolve(path.relativize(dir))))throw new IOException("Refusing reparse or linked cleanup directory");return FileVisitResult.CONTINUE;}
        @Override public FileVisitResult visitFile(Path f,BasicFileAttributes attrs)throws IOException{Files.delete(f);return FileVisitResult.CONTINUE;}
        @Override public FileVisitResult postVisitDirectory(Path dir,IOException error)throws IOException{if(error!=null)throw error;Files.delete(dir);return FileVisitResult.CONTINUE;}
    });}
    static Properties readPlan(Path stage)throws IOException{Path p=stage.resolve(PLAN);if(!Files.isRegularFile(p,NOFOLLOW_LINKS)||Files.size(p)>8192)throw new IOException("Update plan missing");Properties props=new Properties();try(InputStream in=Files.newInputStream(p)){props.load(in);}return props;}
    static void savePlan(Path stage,Properties p)throws IOException{try(OutputStream out=Files.newOutputStream(stage.resolve(PLAN),StandardOpenOption.CREATE_NEW)){p.store(out,null);}}
    static boolean validStage(Path stage)throws IOException{return stage.isAbsolute()&&stage.getFileName().toString().matches("\\.wepush-classic-update-[0-9a-f-]{36}")&&Files.isDirectory(stage,NOFOLLOW_LINKS)&&stage.toRealPath().equals(stage);}
    static void writeReceipt(Path stage,String file,String nonce)throws IOException{Files.writeString(stage.resolve(file),nonce,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}
    static boolean matchesReceipt(Path stage,String file,String nonce)throws IOException{Path p=stage.resolve(file);return Files.isRegularFile(p,NOFOLLOW_LINKS)&&Files.size(p)<100&&Files.readString(p).equals(nonce);}
    public static boolean markBooting(String actualVersion,Path appJar,Path javaHome)throws IOException{return markStartup("booting",actualVersion,appJar,javaHome);}
    public static boolean markReady(String actualVersion,Path appJar,Path javaHome)throws IOException{return markStartup(READY,actualVersion,appJar,javaHome);}
    private static boolean markStartup(String receipt,String actualVersion,Path appJar,Path javaHome)throws IOException{
        String stageValue=System.getenv("WEPUSH_CLASSIC_UPDATE_STAGE"), nonce=System.getenv("WEPUSH_CLASSIC_UPDATE_NONCE");if(stageValue==null&&nonce==null)return false;
        if(stageValue==null||nonce==null||!nonce.matches("[0-9a-f-]{36}"))throw new IOException("Invalid update readiness request");Path stage=Path.of(stageValue);
        if(!validStage(stage))throw new IOException("Invalid update stage");Properties p=readPlan(stage);String platform=p.getProperty("platform"),version=p.getProperty("newVersion");
        Path root=locateRoot(appJar,javaHome,actualVersion,platform);if(!actualVersion.equals(version)||!nonce.equals(p.getProperty("nonce"))||!stage.getParent().equals(root.getParent())||!root.toString().equals(p.getProperty("target"))||!profile().toString().equals(p.getProperty("profile")))throw new IOException("Update readiness identity mismatch");
        checkIdentity(root,actualVersion,platform);if(receipt.equals(READY)&&!matchesReceipt(stage,"booting",nonce))throw new IOException("Actual Classic JVM did not acknowledge startup");
        if(receipt.equals("booting")){var self=ProcessHandle.current();Files.writeString(stage.resolve("boot-pid"),self.pid()+"\n"+self.info().startInstant().orElseThrow(()->new IOException("Unconfirmed boot PID")),StandardOpenOption.CREATE_NEW);}
        writeReceipt(stage,receipt,nonce);return true;
    }
    private static final String RECOVERY_NOTICE="recovery-required.properties", FAILURE_NOTICE="last-update-failure.properties";
    static void recordFailure(Path profile,Path stage,boolean recoveryRequired)throws IOException {
        Properties plan=readPlan(stage);Properties notice=new Properties();notice.setProperty("stage",stage.toString());notice.setProperty("nonce",plan.getProperty("nonce"));notice.setProperty("newVersion",plan.getProperty("newVersion"));
        Path cache=privateDirectory(profile.resolve("classic-updates"));Path temp=Files.createTempFile(cache,"classic-", ".part");
        try{try(OutputStream out=Files.newOutputStream(temp)){notice.store(out,null);}Files.move(temp,cache.resolve(recoveryRequired?RECOVERY_NOTICE:FAILURE_NOTICE),ATOMIC_MOVE,REPLACE_EXISTING);}finally{Files.deleteIfExists(temp);}
    }
    public record StartupNotice(boolean recoveryRequired,Path stage,Path record){}
    public static final class RecoveryNoticeException extends IOException { RecoveryNoticeException(Throwable cause){super("Classic recovery record cannot be verified",cause);} }
    public static StartupNotice startupNotice(String currentVersion)throws IOException {
        Path profile=profile(),cache=cache();
        for(String name:List.of(RECOVERY_NOTICE,FAILURE_NOTICE)){
            Path file=cache.resolve(name);boolean recovery=name.equals(RECOVERY_NOTICE);if(!Files.exists(file,NOFOLLOW_LINKS))continue;
            try{
                if(!Files.isRegularFile(file,NOFOLLOW_LINKS)||Files.size(file)>8192)throw new IOException("Invalid update recovery record");
                Properties notice=new Properties();try(InputStream in=Files.newInputStream(file)){notice.load(in);}
                Path stage=Path.of(notice.getProperty("stage",""));if(!validStage(stage))throw new IOException("Missing prior update stage");
                Properties plan=readPlan(stage);String nonce=notice.getProperty("nonce"),newVersion=notice.getProperty("newVersion");
                if(nonce==null||!nonce.equals(plan.getProperty("nonce"))||!stage.getFileName().toString().equals(STAGE_PREFIX+nonce)||!Objects.equals(newVersion,plan.getProperty("newVersion"))||!profile.toString().equals(plan.getProperty("profile")))throw new IOException("Invalid recovery identity");
                if(recovery&&ClassicUpdateTrust.compare(currentVersion,newVersion)>=0)continue;
                return new StartupNotice(recovery,stage,file);
            }catch(Exception error){if(recovery)throw new RecoveryNoticeException(error);}
        }return null;
    }
    public static void acknowledgeFailure(StartupNotice notice)throws IOException {if(!notice.recoveryRequired()&&Files.isRegularFile(notice.record(),NOFOLLOW_LINKS))Files.delete(notice.record());}
    public static void cleanup(Path root,String currentVersion,Path cache) throws IOException {
        long now=System.currentTimeMillis(),day=24L*60*60*1000;
        if(Files.isDirectory(cache,NOFOLLOW_LINKS)&&!Files.isSymbolicLink(cache))try(var files=Files.list(cache)){for(Path f:files.toList())try{
            if(!Files.isRegularFile(f,NOFOLLOW_LINKS)||now-Files.getLastModifiedTime(f,NOFOLLOW_LINKS).toMillis()<day)continue;String n=f.getFileName().toString();if(n.matches("classic-[0-9]+\\.part"))Files.delete(f);else if(n.matches("WePush-[0-9]+\\.[0-9]+\\.[0-9]+-classic-update-(mac-apple-silicon|mac-intel|windows-x64|linux-x64)\\.zip")){
                String v=n.substring(7,n.indexOf("-classic-update-"));if(ClassicUpdateTrust.compare(v,currentVersion)<=0)Files.delete(f);}
        }catch(Exception ignored){}}
        if(root==null)return;
        try(var stages=Files.list(root.getParent())){for(Path stage:stages.toList())try{
            if(!validStage(stage))continue;Properties p=readPlan(stage);String nonce=p.getProperty("nonce"),v=p.getProperty("newVersion");Path receipt=stage.resolve(COMPLETE);
            if(nonce==null||!nonce.matches("[0-9a-f-]{36}")||!stage.getFileName().toString().equals(STAGE_PREFIX+nonce)||!root.toString().equals(p.getProperty("target"))||!profile().toString().equals(p.getProperty("profile"))||!matchesReceipt(stage,READY,nonce)||!matchesReceipt(stage,COMPLETE,nonce)||ClassicUpdateTrust.compare(v,currentVersion)>0||now-Files.getLastModifiedTime(receipt,NOFOLLOW_LINKS).toMillis()<7*day)continue;
            // Delete only a proven completed updater-owned stage; no links are followed.
            deleteTree(stage);
        }catch(Exception ignored){}}
    }
}
