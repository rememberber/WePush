package com.fangxuele.tool.push.update;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.*;
import java.util.function.IntConsumer;

/** The Classic channel never trusts a mutable download link or a key delivered by the server. */
public final class ClassicUpdateTrust {
    static final String KEY_ID = "wepush-next-official-2026";
    static final String PUBLIC_KEY = "MCowBQYDK2VwAyEAhA5tGnKYYhv1THgZ5P7MnFXbr3z0B1Q0dpwtTPOCyhA=";
    static final byte[] DOMAIN = "wepush-classic-update-v1\n".getBytes(StandardCharsets.US_ASCII);
    static final String REPOSITORY = "rememberber/WePush";
    static final String MANIFEST = "classic-update-manifest.txt";
    static final String SIGNATURE = MANIFEST + ".sig";
    static final Set<String> PLATFORMS = Set.of("mac-apple-silicon", "mac-intel", "windows-x64", "linux-x64");
    static final long MAX_ARCHIVE = 1024L * 1024 * 1024;
    public record Asset(String version, String platform, String name, long size, String sha256) {}
    private ClassicUpdateTrust() {}

    public static String version(String value) {
        String v = value == null ? "" : value.replaceFirst("^v_", "");
        if (!v.matches("(?:0|[1-9][0-9]{0,5})\\.(?:0|[1-9][0-9]{0,5})\\.(?:0|[1-9][0-9]{0,5})"))
            throw new IllegalArgumentException("Invalid Classic version");
        return v;
    }
    public static int compare(String a, String b) {
        String[] x=version(a).split("\\."), y=version(b).split("\\.");
        for (int i=0;i<3;i++) { int c=Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i])); if(c!=0)return c; }
        return 0;
    }
    public static String platform() {
        String os=System.getProperty("os.name", ""), arch=System.getProperty("os.arch", "");
        if(os.contains("Mac") && (arch.equals("aarch64")||arch.equals("arm64")))return "mac-apple-silicon";
        if(os.contains("Mac") && (arch.equals("amd64")||arch.equals("x86_64")))return "mac-intel";
        if(arch.equals("amd64")||arch.equals("x86_64")) {
            if(os.contains("Windows"))return "windows-x64";
            if(os.contains("Linux"))return "linux-x64";
        }
        throw new IllegalStateException("当前系统不支持自动替换，请从官方发行页手动安装");
    }
    static String name(String version, String platform) {
        if(!PLATFORMS.contains(platform))throw new IllegalArgumentException("Unknown platform");
        return "WePush-"+version(version)+"-classic-update-"+platform+".zip";
    }
    public static URI releasePage(String v) { return URI.create("https://github.com/"+REPOSITORY+"/releases/tag/v"+version(v)); }
    static URI assetUrl(String v,String filename) {return URI.create("https://github.com/"+REPOSITORY+"/releases/download/v"+version(v)+"/"+filename);}
    static PublicKey pinnedKey() throws GeneralSecurityException {
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY)));
    }
    static Map<String,Asset> verify(byte[] body,byte[] signature,String expected,PublicKey key) throws IOException,GeneralSecurityException {
        if(body.length>8192||signature.length!=64)throw new IOException("Invalid Classic manifest size");
        Signature verifier=Signature.getInstance("Ed25519");verifier.initVerify(key);verifier.update(DOMAIN);verifier.update(body);
        if(!verifier.verify(signature))throw new SignatureException("Classic update signature is invalid");
        String text=new String(body,StandardCharsets.US_ASCII), v=version(expected);
        String[] lines=text.split("\n",-1);
        if(lines.length!=9||!lines[0].equals("repository="+REPOSITORY)||!lines[1].equals("tag=v"+v)
                ||!lines[2].matches("commit=[0-9a-f]{40}")||!lines[3].equals("keyId="+KEY_ID)||!lines[8].isEmpty())throw new IOException("Invalid Classic update metadata");
        Map<String,Asset> assets=new HashMap<>();
        for(int i=4;i<8;i++){
            String[] parts=lines[i].split("\t",-1);
            if(parts.length!=4||!PLATFORMS.contains(parts[0])||!parts[1].equals(name(v,parts[0]))||!parts[2].matches("[1-9][0-9]{0,9}")||!parts[3].matches("[0-9a-f]{64}"))throw new IOException("Invalid Classic asset metadata");
            long size=Long.parseLong(parts[2]);if(size>MAX_ARCHIVE||assets.put(parts[0],new Asset(v,parts[0],parts[1],size,parts[3]))!=null)throw new IOException("Invalid Classic asset size or duplicate");
        }
        if(!assets.keySet().equals(PLATFORMS))throw new IOException("Classic update platform set incomplete");
        return Map.copyOf(assets);
    }
    public static Asset fetch(String expected,String current) throws IOException,GeneralSecurityException {
        if(compare(expected,current)<=0)throw new IOException("Classic update must be newer");
        byte[] body=readBounded(assetUrl(expected,MANIFEST),8192), sig=readBounded(assetUrl(expected,SIGNATURE),64);
        return verify(body,sig,expected,pinnedKey()).get(platform());
    }
    static byte[] readBounded(URI url,int limit) throws IOException {
        HttpURLConnection c=open(url);try(InputStream in=c.getInputStream()){
            byte[] data=in.readNBytes(limit+1);if(data.length>limit)throw new IOException("Classic metadata too large");return data;
        }finally{c.disconnect();}
    }
    static boolean allowedDownload(URI uri) {
        String host=uri.getHost();return "https".equalsIgnoreCase(uri.getScheme())&&uri.getUserInfo()==null&&(uri.getPort()==-1||uri.getPort()==443)&&host!=null&&(host.equalsIgnoreCase("github.com")||host.equalsIgnoreCase("release-assets.githubusercontent.com")||host.equalsIgnoreCase("objects.githubusercontent.com")||host.equalsIgnoreCase("github-releases.githubusercontent.com"));
    }
    private static HttpURLConnection open(URI url) throws IOException {
        for(int i=0;i<6;i++){
            if(!allowedDownload(url))throw new IOException("Untrusted update download host");
            HttpURLConnection c=(HttpURLConnection)url.toURL().openConnection();c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(45000);c.setRequestProperty("User-Agent","WePush-Classic-Updater");c.setRequestProperty("Accept-Encoding","identity");
            int code=c.getResponseCode();if(code==200)return c;
            String loc=c.getHeaderField("Location");c.disconnect();if(code>=300&&code<400&&loc!=null){url=url.resolve(loc);continue;}throw new IOException("Official Classic release unavailable (HTTP "+code+")");
        }throw new IOException("Too many update redirects");
    }
    public static void validateFile(Path path,Asset asset) throws IOException {
        if(!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)!=asset.size()||!digest(path).equals(asset.sha256()))throw new IOException("Classic 更新包 SHA-256 或大小校验失败");
    }
    static String digest(Path file) throws IOException {
        MessageDigest md=sha256();try(InputStream in=Files.newInputStream(file)){byte[] b=new byte[65536];int n;while((n=in.read(b))!=-1)md.update(b,0,n);}return HexFormat.of().formatHex(md.digest());
    }
    private static MessageDigest sha256(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    public static Path download(Asset asset,Path cache,IntConsumer progress) throws IOException {
        ClassicUpdateFiles.privateDirectory(cache);
        Path target=cache.resolve(asset.name());
        if(Files.exists(target,LinkOption.NOFOLLOW_LINKS)){
            try{validateFile(target,asset);progress.accept(100);return target;}catch(IOException e){if(!Files.isRegularFile(target,LinkOption.NOFOLLOW_LINKS))throw e;Files.delete(target);}
        }
        Path part=Files.createTempFile(cache,"classic-", ".part");
        try {
            HttpURLConnection c=open(assetUrl(asset.version(),asset.name()));
            try(InputStream in=c.getInputStream();var out=Files.newOutputStream(part,StandardOpenOption.TRUNCATE_EXISTING)){
                long size=0;byte[] buf=new byte[65536];int n,prev=-1;
                while((n=in.read(buf))!=-1){size+=n;if(size>asset.size())throw new IOException("Classic update exceeded signed size");out.write(buf,0,n);int pct=(int)(size*99/asset.size());if(pct!=prev){progress.accept(pct);prev=pct;}}
            }finally{c.disconnect();}
            validateFile(part,asset);Files.move(part,target,StandardCopyOption.ATOMIC_MOVE);progress.accept(100);return target;
        }finally{Files.deleteIfExists(part);}
    }
}
