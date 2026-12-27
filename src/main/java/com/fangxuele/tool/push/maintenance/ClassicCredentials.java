package com.fangxuele.tool.push.maintenance;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.SecureRandom;
import java.sql.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** AES-256-GCM with a per-profile key. A protected filesystem key is a fallback,
 * not an OS vault: another process running as the same user can access it. */
public final class ClassicCredentials {
    public static final String PREFIX = "wepush-aesgcm-v1:";
    public static final String KEY_PATH = "security/credentials.key";
    private static final SecureRandom RANDOM = new SecureRandom();
    private final Path profile;
    public ClassicCredentials(Path profile) {
        Path absolute = profile.toAbsolutePath().normalize();
        // Permit OS parent aliases such as macOS /var -> /private/var,
        // but reject a symlink at the profile itself or its protected children.
        try {
            if (Files.isSymbolicLink(absolute)) throw new IOException("Linked profile");
            this.profile = absolute.getParent().toRealPath().resolve(absolute.getFileName());
        } catch (IOException e) { throw failure(e); }
    }
    public static ClassicCredentials local() { return new ClassicCredentials(Path.of(System.getProperty("user.home"), ".WePush5")); }

    public String protect(String value) {
        if(value == null || value.isEmpty()) return value;
        if(value.startsWith(PREFIX)) { reveal(value); return value; }
        try {
            byte[] nonce = new byte[12]; RANDOM.nextBytes(nonce);
            Cipher cipher = cipher(Cipher.ENCRYPT_MODE, loadKey(true), nonce);
            byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[nonce.length + encrypted.length];
            System.arraycopy(nonce, 0, combined, 0, nonce.length);
            System.arraycopy(encrypted, 0, combined, nonce.length, encrypted.length);
            return PREFIX + Base64.getEncoder().encodeToString(combined);
        } catch(Exception e) { throw failure(e); }
    }
    public String reveal(String value) {
        if(value == null || !value.startsWith(PREFIX)) return value;
        try {
            byte[] combined = Base64.getDecoder().decode(value.substring(PREFIX.length()));
            if(combined.length < 28 || combined.length > 32 * 1024 * 1024) throw new IOException("Invalid encrypted value");
            return new String(cipher(Cipher.DECRYPT_MODE, loadKey(false), Arrays.copyOf(combined, 12))
                    .doFinal(combined, 12, combined.length-12), StandardCharsets.UTF_8);
        } catch(Exception e) { throw failure(e); }
    }
    private static IllegalStateException failure(Exception ignored) {
        return new IllegalStateException("本地凭据无法加密或解密。请检查数据目录权限和原有凭据密钥，从已验证备份恢复；不会以明文保存。");
    }
    private static Cipher cipher(int mode, byte[] key, byte[] nonce) throws Exception {
        try {
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode,new SecretKeySpec(key,"AES"),new GCMParameterSpec(128,nonce));
            c.updateAAD("WePush Classic credentials v1".getBytes(StandardCharsets.UTF_8)); return c;
        } finally { Arrays.fill(key,(byte)0); }
    }
    private byte[] loadKey(boolean create) throws IOException {
        synchronized(ClassicCredentials.class) {
            Path path = profile.resolve(KEY_PATH);
            if(!Files.exists(path,NOFOLLOW_LINKS)) {
                if(!create) throw new IOException("Missing credential key");
                if(!Files.isDirectory(profile,NOFOLLOW_LINKS) || !profile.toRealPath().equals(profile))
                    throw new IOException("Unsafe profile");
                privateDirectory(path.getParent());
                byte[] key = new byte[32]; RANDOM.nextBytes(key);
                // Private directory already restricts access before any key material is written.
                Path tmp=Files.createTempFile(path.getParent(),".credential-",".tmp");
                try {
                    restrict(tmp,false);
                    try(var channel=java.nio.channels.FileChannel.open(tmp,StandardOpenOption.WRITE)){
                        channel.write(java.nio.ByteBuffer.wrap(key));channel.force(true);
                    }
                    Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE);
                } catch(Exception e) {
                    Arrays.fill(key,(byte)0); throw e;
                } finally { Files.deleteIfExists(tmp); }
                return key;
            }
            if(!Files.isRegularFile(path,NOFOLLOW_LINKS) || !path.toRealPath().equals(path) || Files.size(path)!=32)
                throw new IOException("Invalid credential key");
            verifyPrivate(path,false);
            return Files.readAllBytes(path);
        }
    }
    public static Path privateDirectory(Path path) throws IOException {
        if(!Files.exists(path,NOFOLLOW_LINKS)) Files.createDirectory(path);
        if(!Files.isDirectory(path,NOFOLLOW_LINKS) || !path.toRealPath().equals(path.toAbsolutePath().normalize()))
            throw new IOException("Unsafe maintenance directory");
        restrict(path,true); return path;
    }
    public static void restrict(Path path, boolean directory) throws IOException {
        PosixFileAttributeView posix=Files.getFileAttributeView(path,PosixFileAttributeView.class,NOFOLLOW_LINKS);
        if(posix!=null) {
            posix.setPermissions(PosixFilePermissions.fromString(directory?"rwx------":"rw-------")); verifyPrivate(path,directory); return;
        }
        AclFileAttributeView acl=Files.getFileAttributeView(path,AclFileAttributeView.class,NOFOLLOW_LINKS);
        if(acl==null) throw new IOException("No supported private file permissions");
        UserPrincipal owner=acl.getOwner();
        AclEntry.Builder entry=AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner)
                .setPermissions(EnumSet.allOf(AclEntryPermission.class));
        if(directory) entry.setFlags(AclEntryFlag.FILE_INHERIT,AclEntryFlag.DIRECTORY_INHERIT);
        acl.setAcl(List.of(entry.build())); verifyPrivate(path,directory);
    }
    private static void verifyPrivate(Path path,boolean directory) throws IOException {
        PosixFileAttributeView posix=Files.getFileAttributeView(path,PosixFileAttributeView.class,NOFOLLOW_LINKS);
        if(posix!=null) {
            Set<PosixFilePermission> expected=PosixFilePermissions.fromString(directory?"rwx------":"rw-------");
            if(!expected.equals(posix.readAttributes().permissions())) throw new IOException("Insecure permissions");
            return;
        }
        AclFileAttributeView acl=Files.getFileAttributeView(path,AclFileAttributeView.class,NOFOLLOW_LINKS);
        if(acl==null || acl.getAcl().stream().anyMatch(e->e.type()==AclEntryType.ALLOW && !e.principal().equals(readOwner(acl))))
            throw new IOException("Insecure permissions");
    }
    private static UserPrincipal readOwner(AclFileAttributeView acl) { try{return acl.getOwner();}catch(IOException e){throw new IllegalStateException(e);} }

    /** Read-only preflight of every existing ciphertext. Must run together
     * with configuration preflight before either store may create a key. */
    public static void validateDatabase(Path db) throws SQLException {
        if(!Files.isRegularFile(db,NOFOLLOW_LINKS))throw new SQLException("Classic database missing");
        ClassicCredentials credentials=new ClassicCredentials(db.toAbsolutePath().normalize().getParent());
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+db.toAbsolutePath());
            Statement query=c.createStatement()){
            query.execute("PRAGMA query_only=ON");
            try(ResultSet rows=query.executeQuery("SELECT account_config FROM t_account")){
                while(rows.next()){String value=rows.getString(1);if(value!=null&&value.startsWith(PREFIX))credentials.reveal(value);}
            }
        }
    }
    /** Called after validated schema migration, before any business workflow.
     * Existing encrypted values are verified first; a missing key never causes
     * generation of a new key that would strand those values. */
    public static void migrateDatabase(Path db) throws SQLException {
        if(!Files.isRegularFile(db,NOFOLLOW_LINKS)) throw new SQLException("Classic database missing");
        ClassicCredentials credentials=new ClassicCredentials(db.toAbsolutePath().normalize().getParent());
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+db.toAbsolutePath())) {
            try(Statement stmt=c.createStatement()) {stmt.execute("PRAGMA busy_timeout=5000");stmt.execute("PRAGMA secure_delete=ON");}
            c.setAutoCommit(false);
            try {
                // Confirm old ciphertext before changing any rows.
                try(Statement query=c.createStatement();ResultSet rows=query.executeQuery("SELECT account_config FROM t_account")) {
                    while(rows.next()) {String v=rows.getString(1); if(v!=null&&v.startsWith(PREFIX)) credentials.reveal(v);}
                }
                try(Statement query=c.createStatement();ResultSet rows=query.executeQuery("SELECT id, account_config FROM t_account");
                    PreparedStatement write=c.prepareStatement("UPDATE t_account SET account_config=? WHERE id=?")) {
                    while(rows.next()) {
                        String v=rows.getString(2); if(v==null||v.isEmpty()||v.startsWith(PREFIX))continue;
                        write.setString(1,credentials.protect(v)); write.setInt(2,rows.getInt(1)); write.executeUpdate();
                    }
                }
                c.commit();
            } catch(SQLException|RuntimeException e) {c.rollback();throw e;}
            // Best-effort truncate old WAL after committing ciphertext; old
            // backups/copies/logs and forensic traces are not erased.
            c.setAutoCommit(true);
            try(Statement checkpoint=c.createStatement()){checkpoint.execute("PRAGMA wal_checkpoint(TRUNCATE)");}
            catch(SQLException ignored){}
        }
    }
}
