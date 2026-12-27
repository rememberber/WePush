package com.fangxuele.tool.push.update;

import java.io.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

/** Separate JVM, running entirely from a private sibling stage; never forcibly kills a process. */
public final class ClassicUpdateHelper {
    private static final List<String> PROFILE_FILES=List.of("WePush.db","WePush.db-wal","WePush.db-shm","config/config.setting","security/credentials.key");
    private ClassicUpdateHelper(){}
    public static void main(String[] args){
        try{if(args.length!=1)throw new IOException("Expected private update stage");run(Path.of(args[0]));}
        catch(Throwable e){System.err.println("Classic update stopped safely: "+e);e.printStackTrace();System.exit(1);}
    }
    static void run(Path stage)throws Exception{
        if(!ClassicUpdateFiles.validStage(stage))throw new IOException("Unsafe update stage");Properties p=ClassicUpdateFiles.readPlan(stage);
        String nonce=p.getProperty("nonce"),platform=p.getProperty("platform"),oldVersion=ClassicUpdateTrust.version(p.getProperty("oldVersion")),newVersion=ClassicUpdateTrust.version(p.getProperty("newVersion"));
        if(nonce==null||!nonce.matches("[0-9a-f-]{36}")||!stage.getFileName().toString().equals(ClassicUpdateFiles.STAGE_PREFIX+nonce)||!platform.equals(ClassicUpdateTrust.platform())||ClassicUpdateTrust.compare(newVersion,oldVersion)<=0)throw new IOException("Invalid update plan identity");
        Path target=Path.of(p.getProperty("target")),profile=Path.of(p.getProperty("profile"));
        if(!target.isAbsolute()||!target.getParent().equals(stage.getParent())||!target.getFileName().toString().equals(platform.startsWith("mac")?"WePush.app":"WePush")||!target.toRealPath().equals(target)||!profile.equals(ClassicUpdateFiles.profile()))throw new IOException("Unsafe update target or profile");
        Path next=stage.resolve("next").resolve(target.getFileName()),previous=stage.resolve("previous"),failed=stage.resolve("failed-app");
        if(!Files.isDirectory(next,NOFOLLOW_LINKS)||!next.toRealPath().equals(next)||Files.exists(previous,NOFOLLOW_LINKS)||Files.exists(failed,NOFOLLOW_LINKS))throw new IOException("Unexpected update stage contents");
        ClassicUpdateFiles.checkIdentity(next,newVersion,platform);
        long pid=Long.parseLong(p.getProperty("pid"));Instant started=Instant.parse(p.getProperty("parentStart"));
        if(pid==ProcessHandle.current().pid())throw new IOException("Invalid parent PID");
        Optional<ProcessHandle> parent=ProcessHandle.of(pid).filter(h->h.info().startInstant().map(started::equals).orElse(false));
        if(ClassicUpdateFiles.matchesReceipt(stage,"cancelled",nonce)||parent.isEmpty()||!parent.get().isAlive())throw new IOException("Parent already exited before updater acknowledgement");
        ClassicUpdateFiles.writeReceipt(stage,"helper-started",nonce);
        try{parent.get().onExit().get(90,TimeUnit.SECONDS);}catch(Exception e){throw new IOException("Old Classic did not exit; original app unchanged",e);}
        if(parent.get().isAlive())throw new IOException("Old process still running");
        if(ClassicUpdateFiles.matchesReceipt(stage,"cancelled",nonce))throw new IOException("Update cancelled before replacement");
        Path backup=ClassicUpdateFiles.privateDirectory(stage.resolve("profile-backup"));
        // After the old JVM exited, an exclusive profile lock prevents concurrent Classic writes.
        try(FileChannel channel=profileLock(profile);FileLock lock=channel.tryLock()){
            if(lock==null)throw new UpdateStillRunning();
            snapshot(profile,backup);
            swap(target,next,previous);
        }catch(UpdateStillRunning e){throw e;}
        catch(IOException e){
            // Snapshot/rename failed before launch. If the original installation remains intact, reopen it.
            if(Files.isDirectory(target,NOFOLLOW_LINKS)&&!Files.exists(previous,NOFOLLOW_LINKS)){
                try{ClassicUpdateFiles.recordFailure(profile,stage,false);launchOld(target,platform);}catch(IOException restartError){e.addSuppressed(restartError);}
            }throw e;
        }
        Process child;
        try{child=launch(target,platform,stage,nonce);}catch(IOException startFailure){
            restoreAfterFailure(target,previous,failed,profile,backup,platform);throw startFailure;
        }
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(105);
        while(System.nanoTime()<deadline){
            if(ClassicUpdateFiles.matchesReceipt(stage,ClassicUpdateFiles.READY,nonce)){
                ClassicUpdateFiles.writeReceipt(stage,ClassicUpdateFiles.COMPLETE,nonce);System.out.println("Classic update complete: "+newVersion);return;
            }
            if(!child.isAlive() && (platform.startsWith("mac") || child.exitValue()!=0 || ClassicUpdateFiles.matchesReceipt(stage,"booting",nonce))){
                // A detached launcher can exit successfully while the JVM is still starting.
                // Roll back only after an explicit boot/error, a grace period and a free profile lock.
                Thread.sleep(5000);
                if(ClassicUpdateFiles.matchesReceipt(stage,ClassicUpdateFiles.READY,nonce))continue;
                try{restoreAfterFailure(target,previous,failed,profile,backup,platform);throw new IOException("New Classic exited before readiness (launcher exitCode="+child.exitValue()+"); old app restored");}
                catch(OverlappingFileLockException | UpdateStillRunning e){System.out.println("Waiting for launched Classic JVM readiness");}
            }
            Thread.sleep(500);
        }
        throw new IOException("Readiness not proven; both installations and profile snapshot retained, no process killed");
    }
    static FileChannel profileLock(Path profile)throws IOException{
        Path path=profile.resolve("classic-instance.lock");if(Files.isSymbolicLink(path))throw new IOException("Unsafe profile lock");return FileChannel.open(path,StandardOpenOption.CREATE,StandardOpenOption.WRITE,NOFOLLOW_LINKS);
    }
    static void snapshot(Path profile,Path backup)throws IOException{
        for(String name:PROFILE_FILES){Path from=profile.resolve(name);if(!Files.exists(from,NOFOLLOW_LINKS))continue;
            if(!Files.isRegularFile(from,NOFOLLOW_LINKS)||!from.toRealPath().equals(from))throw new IOException("Unsafe profile data path; update cancelled");
            Path to=backup.resolve(name);Files.createDirectories(to.getParent());Files.copy(from,to,COPY_ATTRIBUTES);
        }
    }
    static boolean profileUnchanged(Path profile,Path backup)throws IOException{
        for(String name:PROFILE_FILES){Path a=profile.resolve(name),b=backup.resolve(name);boolean x=Files.exists(a,NOFOLLOW_LINKS),y=Files.exists(b,NOFOLLOW_LINKS);if(x!=y)return false;if(x&&(!Files.isRegularFile(a,NOFOLLOW_LINKS)||!a.toRealPath().equals(a)||Files.size(a)!=Files.size(b)||!ClassicUpdateTrust.digest(a).equals(ClassicUpdateTrust.digest(b))))return false;}return true;
    }
    static void swap(Path target,Path next,Path previous)throws IOException{
        Files.move(target,previous,ATOMIC_MOVE);try{Files.move(next,target,ATOMIC_MOVE);}catch(IOException e){try{if(!Files.exists(target,NOFOLLOW_LINKS))Files.move(previous,target,ATOMIC_MOVE);}catch(IOException rollback){e.addSuppressed(rollback);}throw e;}
    }
    static void rollback(Path target,Path previous,Path failed)throws IOException{
        if(!Files.isDirectory(previous,NOFOLLOW_LINKS)||Files.exists(failed,NOFOLLOW_LINKS))throw new IOException("Previous app not available for rollback");
        Files.move(target,failed,ATOMIC_MOVE);try{Files.move(previous,target,ATOMIC_MOVE);}catch(IOException e){try{if(!Files.exists(target,NOFOLLOW_LINKS))Files.move(failed,target,ATOMIC_MOVE);}catch(IOException rollback){e.addSuppressed(rollback);}throw e;}
    }
    static final class UpdateStillRunning extends IOException{UpdateStillRunning(){super("Application profile is occupied; retry readiness");}}
    static void restoreAfterFailure(Path target,Path previous,Path failed,Path profile,Path backup,String platform)throws IOException{
        boolean unchanged;
        try(FileChannel channel=profileLock(profile);FileLock lock=channel.tryLock()){
            if(lock==null)throw new UpdateStillRunning();unchanged=profileUnchanged(profile,backup);rollback(target,previous,failed);
            ClassicUpdateFiles.recordFailure(profile,backup.getParent(),!unchanged);
        }
        if(unchanged){launchOld(target,platform);System.out.println("Old Classic launch requested; profile unchanged");}
        else System.err.println("Old app restored, but profile changed during startup. No data overwritten and no automatic restart. Retained snapshot: "+backup);
    }
    private static void launchOld(Path target,String platform)throws IOException{
        Process p=launch(target,platform,null,null);
        try{if(platform.startsWith("mac")&&(!p.waitFor(10,TimeUnit.SECONDS)||p.exitValue()!=0))throw new IOException("Old app restored, but relaunch command not confirmed; open it manually");
            if(!platform.startsWith("mac")&&p.waitFor(1,TimeUnit.SECONDS)&&p.exitValue()!=0)throw new IOException("Old app restored, but native relaunch failed; open it manually");
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException("Old app restored, relaunch unconfirmed",e);}
    }
    private static Process launch(Path target,String platform,Path stage,String nonce)throws IOException{
        Path launcher=ClassicUpdateFiles.launcher(target,platform);
        List<String> command=new ArrayList<>();
        if(platform.startsWith("mac")) {
            // LaunchServices supplies the bundle's LSEnvironment and normal Dock/Application identity.
            // Directly executing javapackager's Mach-O stub is not reliable on macOS.
            command.addAll(List.of("/usr/bin/open","-n"));
            if(stage!=null) command.add("-W");
            command.addAll(List.of("-a",target.toString()));
            if(stage!=null) {
                command.addAll(List.of("--env","WEPUSH_CLASSIC_UPDATE_STAGE="+stage,"--env","WEPUSH_CLASSIC_UPDATE_NONCE="+nonce,
                        "--env","JAVA_HOME="+target.resolve("Contents/PlugIns/jre.jre/Contents/Home"),
                        "-o",stage.resolve("new-app.log").toString(),"--stderr",stage.resolve("new-app.err").toString()));
                // Production helper sanitizes injected Java options; an isolated smoke can supply its temporary home.
                String toolOptions=System.getenv("JAVA_TOOL_OPTIONS");if(toolOptions!=null&&!toolOptions.isBlank())command.addAll(List.of("--env","JAVA_TOOL_OPTIONS="+toolOptions));
            }
        }else command.add(launcher.toString());
        ProcessBuilder pb=new ProcessBuilder(command).directory(target.toFile());
        pb.environment().remove("WEPUSH_CLASSIC_UPDATE_STAGE");pb.environment().remove("WEPUSH_CLASSIC_UPDATE_NONCE");
        if(stage!=null){pb.environment().put("WEPUSH_CLASSIC_UPDATE_STAGE",stage.toString());pb.environment().put("WEPUSH_CLASSIC_UPDATE_NONCE",nonce);pb.redirectErrorStream(true);pb.redirectOutput(ProcessBuilder.Redirect.appendTo(stage.resolve(ClassicUpdateFiles.LOG).toFile()));}
        else{pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);pb.redirectError(ProcessBuilder.Redirect.DISCARD);}
        return pb.start();
    }
}
