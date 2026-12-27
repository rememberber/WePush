package com.fangxuele.tool.push.update;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;

/** Synthetic signed fixtures only: never opens installed apps or the user's data. */
public class ClassicUpdateTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    private static final String V="5.1.5",PLATFORM="linux-x64";
    private String manifest(String version){StringBuilder b=new StringBuilder("repository=rememberber/WePush\ntag=v"+version+"\ncommit="+"a".repeat(40)+"\nkeyId="+ClassicUpdateTrust.KEY_ID+"\n");for(String p:List.of("mac-apple-silicon","mac-intel","windows-x64","linux-x64"))b.append(p).append('\t').append(ClassicUpdateTrust.name(version,p)).append("\t3\t").append("b".repeat(64)).append('\n');return b.toString();}
    private byte[] sign(KeyPair key,byte[] body,byte[] domain)throws Exception{Signature s=Signature.getInstance("Ed25519");s.initSign(key.getPrivate());s.update(domain);s.update(body);return s.sign();}
    @Test public void signatureBindsRepositoryTagPlatformAndDigest()throws Exception{
        KeyPair key=KeyPairGenerator.getInstance("Ed25519").generateKeyPair();byte[] body=manifest(V).getBytes(java.nio.charset.StandardCharsets.US_ASCII),sig=sign(key,body,ClassicUpdateTrust.DOMAIN);
        var assets=ClassicUpdateTrust.verify(body,sig,V,key.getPublic());assertEquals(4,assets.size());assertEquals("WePush-5.1.5-classic-update-linux-x64.zip",assets.get(PLATFORM).name());
        assertThrows(IOException.class,()->ClassicUpdateTrust.verify(body,sig,"5.1.6",key.getPublic()));
        byte[] tampered=body.clone();tampered[tampered.length-2]='c';assertThrows(SignatureException.class,()->ClassicUpdateTrust.verify(tampered,sig,V,key.getPublic()));
        byte[] nextSig=sign(key,body,"wepush-next-release-v1\n".getBytes());assertThrows(SignatureException.class,()->ClassicUpdateTrust.verify(body,nextSig,V,key.getPublic()));
        byte[] foreign=manifest(V).replace("rememberber/WePush","other/WePush").getBytes();assertThrows(IOException.class,()->ClassicUpdateTrust.verify(foreign,sign(key,foreign,ClassicUpdateTrust.DOMAIN),V,key.getPublic()));
        assertThrows(IllegalArgumentException.class,()->ClassicUpdateTrust.version("next-v1.7.3"));assertTrue(ClassicUpdateTrust.compare("v_5.1.10","5.1.5")>0);
    }
    @Test public void verifiesExactArchiveNotMutableDownloadLink()throws Exception{
        Path file=temp.newFile().toPath();Files.writeString(file,"abc");var asset=new ClassicUpdateTrust.Asset(V,PLATFORM,"x",3,ClassicUpdateTrust.digest(file));ClassicUpdateTrust.validateFile(file,asset);Files.writeString(file,"abd");assertThrows(IOException.class,()->ClassicUpdateTrust.validateFile(file,asset));
        assertFalse(ClassicUpdateTrust.allowedDownload(java.net.URI.create("https://github.com.evil.example/a")));assertFalse(ClassicUpdateTrust.allowedDownload(java.net.URI.create("http://github.com/a")));assertTrue(ClassicUpdateTrust.allowedDownload(java.net.URI.create("https://release-assets.githubusercontent.com/a")));
    }
    private Path zip(String layout,Map<String,String> entries)throws Exception{
        Path archive=temp.newFile().toPath();try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(archive))){zip.putNextEntry(new ZipEntry("layout.tsv"));zip.write(layout.getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();for(var a:entries.entrySet()){zip.putNextEntry(new ZipEntry("app/"+a.getKey()));zip.write(a.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));zip.closeEntry();}}return archive;
    }
    private String layout(String extra){return "wepush-classic-layout-v1\nversion="+V+"\nplatform="+PLATFORM+"\nf\t755\tWePush\nf\t644\tWePush-"+V+"-runnable.jar\nf\t644\tclassic-update.identity\n"+extra;}
    private Map<String,String> entries(){return Map.of("WePush","#!/bin/sh\nexit 0\n","WePush-"+V+"-runnable.jar","fixture", "classic-update.identity","WePush Classic\n"+V+"\n"+PLATFORM+"\n");}
    @Test public void zipExtractionValidatesLaunchIdentityAndTraversal()throws Exception{
        // Fixture platform mirrors actual host for the executable check (POSIX only).
        if(System.getProperty("os.name").startsWith("Windows"))return;
        Path root=temp.newFolder().toPath().resolve("replacement");ClassicUpdateFiles.extract(zip(layout(""),entries()),root,V,PLATFORM);assertTrue(Files.isExecutable(root.resolve("WePush")));
        for(String invalid:List.of("d\t755\t../escape\n","d\t755\tC:/evil\n","d\t755\twepush\n","l\t777\tlink\t../../external\n")){
            Path dest=temp.newFolder().toPath().resolve("replace");assertThrows(IOException.class,()->ClassicUpdateFiles.extract(zip(layout(invalid),entries()),dest,V,PLATFORM));
        }
        assertFalse(Files.exists(root.getParent().resolve("escape")));
    }
    @Test public void atomicSwapAndRollbackPreserveOldAppAndProfile()throws Exception{
        Path dir=temp.newFolder().toPath().toRealPath(),target=Files.createDirectory(dir.resolve("WePush")),next=Files.createDirectory(dir.resolve("new")),backup=dir.resolve("previous"),failed=dir.resolve("failed");Files.writeString(target.resolve("code"),"old");Files.writeString(next.resolve("code"),"new");
        ClassicUpdateHelper.swap(target,next,backup);assertEquals("new",Files.readString(target.resolve("code")));assertEquals("old",Files.readString(backup.resolve("code")));
        ClassicUpdateHelper.rollback(target,backup,failed);assertEquals("old",Files.readString(target.resolve("code")));assertEquals("new",Files.readString(failed.resolve("code")));
        Path profile=Files.createDirectory(dir.resolve("profile")),snapshot=Files.createDirectory(dir.resolve("snapshot"));Files.writeString(profile.resolve("WePush.db"),"original synthetic db");ClassicUpdateHelper.snapshot(profile,snapshot);assertTrue(ClassicUpdateHelper.profileUnchanged(profile,snapshot));Files.writeString(profile.resolve("WePush.db"),"changed synthetic db");assertFalse(ClassicUpdateHelper.profileUnchanged(profile,snapshot));assertEquals("changed synthetic db",Files.readString(profile.resolve("WePush.db")));assertEquals("original synthetic db",Files.readString(snapshot.resolve("WePush.db")));
    }
    @Test public void refusesActiveTaskAndPreventsNewTasksDuringHandoff(){
        assertTrue(ClassicUpdateGuard.startTask());try{assertFalse(ClassicUpdateGuard.beginUpdate());}finally{ClassicUpdateGuard.finishTask();}
        assertTrue(ClassicUpdateGuard.beginUpdate());try{assertFalse(ClassicUpdateGuard.startTask());}finally{ClassicUpdateGuard.cancelUpdate();}assertTrue(ClassicUpdateGuard.startTask());ClassicUpdateGuard.finishTask();
    }
    @Test public void cleanupOnlyKnownExpiredFiles()throws Exception{
        Path cache=temp.newFolder().toPath(),old=cache.resolve("WePush-5.1.4-classic-update-linux-x64.zip"),next=cache.resolve("WePush-5.1.6-classic-update-linux-x64.zip"),unknown=cache.resolve("my-backup.zip"),partial=cache.resolve("classic-1234.part");for(Path p:List.of(old,next,unknown,partial)){Files.writeString(p,"fixture");Files.setLastModifiedTime(p,java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()-3*86400000L));}
        ClassicUpdateFiles.cleanup(null,V,cache);assertFalse(Files.exists(old));assertFalse(Files.exists(partial));assertTrue(Files.exists(next));assertTrue(Files.exists(unknown));
    }
    @Test public void recoveryNoticeBlocksOlderVersionAndCompletedCleanupIsScoped()throws Exception{
        String oldHome=System.getProperty("user.home");Path home=temp.newFolder().toPath().toRealPath();System.setProperty("user.home",home.toString());
        try{
            Path profile=ClassicUpdateFiles.profile(),cache=ClassicUpdateFiles.cache(),parent=Files.createDirectory(home.resolve("apps")),root=Files.createDirectory(parent.resolve("WePush"));
            String nonce=UUID.randomUUID().toString();Path uncertain=Files.createDirectory(parent.resolve(ClassicUpdateFiles.STAGE_PREFIX+nonce));Properties plan=new Properties();plan.setProperty("target",root.toString());plan.setProperty("profile",profile.toString());plan.setProperty("nonce",nonce);plan.setProperty("newVersion",V);ClassicUpdateFiles.savePlan(uncertain,plan);
            ClassicUpdateFiles.recordFailure(profile,uncertain,true);var notice=ClassicUpdateFiles.startupNotice("5.1.4");assertTrue(notice.recoveryRequired());assertEquals(uncertain,notice.stage());assertNull(ClassicUpdateFiles.startupNotice(V));
            String completedNonce=UUID.randomUUID().toString();Path completed=Files.createDirectory(parent.resolve(ClassicUpdateFiles.STAGE_PREFIX+completedNonce));plan.setProperty("nonce",completedNonce);ClassicUpdateFiles.savePlan(completed,plan);ClassicUpdateFiles.writeReceipt(completed,ClassicUpdateFiles.READY,completedNonce);ClassicUpdateFiles.writeReceipt(completed,ClassicUpdateFiles.COMPLETE,completedNonce);Files.createDirectory(completed.resolve("previous"));Files.writeString(completed.resolve("previous/fixture"),"old app");
            Files.setLastModifiedTime(completed.resolve(ClassicUpdateFiles.COMPLETE),java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()-8L*86400000L));
            Files.writeString(root.resolve("user-fixture"),"keep");ClassicUpdateFiles.cleanup(root,V,cache);assertFalse(Files.exists(completed));assertTrue(Files.exists(uncertain));assertEquals("keep",Files.readString(root.resolve("user-fixture")));
            Files.writeString(cache.resolve("recovery-required.properties"),"corrupt");assertThrows(ClassicUpdateFiles.RecoveryNoticeException.class,()->ClassicUpdateFiles.startupNotice("5.1.4"));
        }finally{System.setProperty("user.home",oldHome);}
    }

}
