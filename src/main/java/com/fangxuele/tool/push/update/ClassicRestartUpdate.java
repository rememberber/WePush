package com.fangxuele.tool.push.update;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.ui.UiConsts;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Prepare the complete replacement while the old client remains available. */
public final class ClassicRestartUpdate {
    private ClassicRestartUpdate(){}
    public static Path jar()throws Exception{return Path.of(App.class.getProtectionDomain().getCodeSource().getLocation().toURI());}
    public static Path runtime(){return Path.of(System.getProperty("java.home"));}
    public static Path currentRoot()throws Exception{return ClassicUpdateFiles.locateRoot(jar(),runtime(),ClassicUpdateTrust.version(UiConsts.APP_VERSION),ClassicUpdateTrust.platform());}
    public static boolean supported(){try{currentRoot();ClassicUpdateFiles.profile();return ClassicUpdateFiles.hasInstanceLock();}catch(Exception e){return false;}}
    public static boolean markReady()throws Exception{return ClassicUpdateFiles.markReady(ClassicUpdateTrust.version(UiConsts.APP_VERSION),jar(),runtime());}
    public static void cleanup(){try{Path root=null;try{root=currentRoot();}catch(Exception ignored){}ClassicUpdateFiles.cleanup(root,ClassicUpdateTrust.version(UiConsts.APP_VERSION),ClassicUpdateFiles.cache());}catch(Exception ignored){}}
    public static Path prepare(ClassicUpdateTrust.Asset asset,Path archive)throws Exception{
        String old=ClassicUpdateTrust.version(UiConsts.APP_VERSION),platform=ClassicUpdateTrust.platform();if(!asset.platform().equals(platform)||ClassicUpdateTrust.compare(asset.version(),old)<=0)throw new IOException("Wrong Classic platform/version");
        ClassicUpdateTrust.validateFile(archive,asset);Path root=currentRoot();String nonce=UUID.randomUUID().toString();Path stage=ClassicUpdateFiles.privateDirectory(root.getParent().resolve(ClassicUpdateFiles.STAGE_PREFIX+nonce));
        try{
            Path next=Files.createDirectory(stage.resolve("next")).resolve(root.getFileName());ClassicUpdateFiles.extract(archive,next,asset.version(),platform);
            if(platform.startsWith("mac")){
                Process verify=new ProcessBuilder("/usr/bin/codesign","--verify","--deep","--strict",next.toString()).redirectErrorStream(true).redirectOutput(stage.resolve("codesign.log").toFile()).start();
                if(!verify.waitFor(60,TimeUnit.SECONDS)||verify.exitValue()!=0)throw new IOException("macOS 更新包本地代码签名校验失败");
            }
            // The helper must not run from a JRE/JAR inside the app it is about to rename (especially on Windows).
            Path helper=stage.resolve("runtime");ClassicUpdateFiles.copyRuntime(runtime().toRealPath(),helper);Files.copy(jar().toRealPath(),stage.resolve("helper.jar"));
            Properties plan=new Properties();plan.setProperty("target",root.toString());plan.setProperty("profile",ClassicUpdateFiles.profile().toString());plan.setProperty("platform",platform);plan.setProperty("oldVersion",old);plan.setProperty("newVersion",asset.version());plan.setProperty("nonce",nonce);plan.setProperty("pid",Long.toString(ProcessHandle.current().pid()));plan.setProperty("parentStart",ProcessHandle.current().info().startInstant().orElseThrow(()->new IOException("无法确认当前进程身份")).toString());ClassicUpdateFiles.savePlan(stage,plan);return stage;
        }catch(Exception e){try{ClassicUpdateFiles.deleteTree(stage);}catch(IOException ignored){}throw e;}
    }
    public static void startHelper(Path stage)throws Exception{
        Properties p=ClassicUpdateFiles.readPlan(stage);String platform=p.getProperty("platform"),nonce=p.getProperty("nonce");
        ClassicUpdateFiles.writeReceipt(stage,"helper-launching",nonce);
        ProcessBuilder builder=new ProcessBuilder(ClassicUpdateFiles.javaExecutable(stage.resolve("runtime"),platform).toString(),"-Djava.awt.headless=true","-Duser.home="+ClassicUpdateFiles.profile().getParent(),"-cp",stage.resolve("helper.jar").toString(),ClassicUpdateHelper.class.getName(),stage.toString()).directory(stage.toFile()).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(stage.resolve(ClassicUpdateFiles.LOG).toFile()));
        for(String key:java.util.List.of("JAVA_TOOL_OPTIONS","JDK_JAVA_OPTIONS","_JAVA_OPTIONS","CLASSPATH"))builder.environment().remove(key);
        Process process=builder.start();
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);while(System.nanoTime()<limit&&process.isAlive()){if(ClassicUpdateFiles.matchesReceipt(stage,"helper-started",nonce))return;Thread.sleep(100);}
        throw new IOException("更新助手未成功启动，当前应用未退出；详见更新日志");
    }
    public static void abandon(Path stage){try{Properties p=ClassicUpdateFiles.readPlan(stage);if(Files.exists(stage.resolve("helper-launching"),LinkOption.NOFOLLOW_LINKS)||Files.exists(stage.resolve("helper-started"),LinkOption.NOFOLLOW_LINKS))ClassicUpdateFiles.writeReceipt(stage,"cancelled",p.getProperty("nonce"));else ClassicUpdateFiles.deleteTree(stage);}catch(Exception ignored){}}
}
