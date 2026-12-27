package com.fangxuele.tool.push.update;

import java.nio.file.*;
import java.util.concurrent.TimeUnit;

/** CI build-product smoke: use the same extractor and identity checks as the desktop updater. */
public final class ClassicUpdatePackageVerifier {
    private ClassicUpdatePackageVerifier(){}
    public static void main(String[] args)throws Exception{
        if(args.length!=3)throw new IllegalArgumentException("archive version platform");
        String version=ClassicUpdateTrust.version(args[1]),platform=args[2];if(!ClassicUpdateTrust.PLATFORMS.contains(platform))throw new IllegalArgumentException("platform");
        Path temp=Files.createTempDirectory("wepush-classic-package-verify-");
        try{
            Path root=temp.resolve(platform.startsWith("mac")?"WePush.app":"WePush");ClassicUpdateFiles.extract(Path.of(args[0]),root,version,platform);
            if(platform.startsWith("mac")){
                var p=new ProcessBuilder("/usr/bin/codesign","--verify","--deep","--strict",root.toString()).inheritIO().start();if(!p.waitFor(60,TimeUnit.SECONDS)||p.exitValue()!=0)throw new IllegalStateException("Mac Classic package codesign failed");
            }
            System.out.println("Classic verified update archive: "+args[0]);
        }finally{ClassicUpdateFiles.deleteTree(temp);}
    }
}
