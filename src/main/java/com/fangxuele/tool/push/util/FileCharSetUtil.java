package com.fangxuele.tool.push.util;

import org.mozilla.universalchardet.UniversalDetector;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Maintained streaming detector, preserving UTF BOM handling and the historical UTF-8 fallback. */
public final class FileCharSetUtil {
    private FileCharSetUtil() {}
    public static String getCharSetName(File file) { return getCharSet(file).name(); }
    public static Charset getCharSet(File file) {
        try (InputStream in=Files.newInputStream(file.toPath())) {
            byte[] first=in.readNBytes(4);
            if(first.length>=4 && first[0]==0 && first[1]==0 && (first[2]&255)==0xfe && (first[3]&255)==0xff) return Charset.forName("UTF-32BE");
            if(first.length>=4 && (first[0]&255)==0xff && (first[1]&255)==0xfe && first[2]==0 && first[3]==0) return Charset.forName("UTF-32LE");
            if(first.length>=3 && (first[0]&255)==0xef && (first[1]&255)==0xbb && (first[2]&255)==0xbf) return StandardCharsets.UTF_8;
            if(first.length>=2 && (((first[0]&255)==0xff&&(first[1]&255)==0xfe)||((first[0]&255)==0xfe&&(first[1]&255)==0xff)))return StandardCharsets.UTF_16;
            UniversalDetector detector=new UniversalDetector();detector.handleData(first,0,first.length);
            byte[] buf=new byte[8192];int n;long read=first.length;
            // Limit detection to the first MiB; import itself still streams the entire file.
            while(!detector.isDone()&&read<1024*1024&&(n=in.read(buf,0,(int)Math.min(buf.length,1024*1024-read)))!=-1){detector.handleData(buf,0,n);read+=n;}
            detector.dataEnd();String detected=detector.getDetectedCharset();
            if(detected!=null&&Charset.isSupported(detected))return Charset.forName(detected);
        } catch (IOException | IllegalArgumentException ignored) { }
        return StandardCharsets.UTF_8;
    }
}
