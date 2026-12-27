package com.fangxuele.tool.push.maintenance;

import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.nio.file.*;
import java.sql.*;
import java.util.List;
import static org.junit.Assert.*;

public class ClassicMaintenanceTest {
    @Rule public TemporaryFolder temporary=new TemporaryFolder();
    private Path root;
    @Before public void setup()throws Exception{root=temporary.getRoot().toPath().toRealPath();}
    private Path profile(String folder,String account)throws Exception{
        Path p=Files.createDirectory(root.resolve(folder));
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+p.resolve("WePush.db"));Statement s=c.createStatement()){
            s.execute("CREATE TABLE t_account(id INTEGER PRIMARY KEY, account_config TEXT)");
            s.execute("CREATE TABLE t_task(id INTEGER PRIMARY KEY, schedule_enabled INT, cron TEXT)");
            s.execute("CREATE TABLE t_task_his(id INTEGER PRIMARY KEY, success_file_path TEXT)");
            s.execute("CREATE TABLE t_people(id INTEGER PRIMARY KEY)");
            s.execute("CREATE TABLE t_msg(id INTEGER PRIMARY KEY)");
            try(PreparedStatement a=c.prepareStatement("INSERT INTO t_account VALUES(1,?)")){a.setString(1,account);a.executeUpdate();}
            s.execute("INSERT INTO t_task VALUES(1,1,'synthetic-cron')");
        }
        Files.createDirectories(p.resolve("config"));Files.writeString(p.resolve("config/config.setting"),"[push]\ndryRun=false\n[ai.integration]\nenabled=true\n");
        Files.createDirectories(p.resolve("data/push_his"));Files.writeString(p.resolve("data/push_his/synthetic.csv"),"abc,def");
        return p;
    }
    private String account(Path p)throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+p.resolve("WePush.db"));Statement s=c.createStatement();ResultSet r=s.executeQuery("SELECT account_config FROM t_account")){r.next();return r.getString(1);}
    }
    @Test public void encryptsAndMigratesWithoutPlaintextFallback()throws Exception{
        Path p=profile("profile","synthetic-secret");ClassicCredentials c=new ClassicCredentials(p);
        ClassicCredentials.migrateDatabase(p.resolve("WePush.db"));String encrypted=account(p);
        assertTrue(encrypted.startsWith(ClassicCredentials.PREFIX));assertFalse(encrypted.contains("synthetic-secret"));assertEquals("synthetic-secret",c.reveal(encrypted));
        ClassicCredentials.migrateDatabase(p.resolve("WePush.db"));assertEquals(encrypted,account(p));
        assertNotEquals(encrypted,c.protect("synthetic-secret"));
        Files.delete(p.resolve(ClassicCredentials.KEY_PATH));
        assertThrows(IllegalStateException.class,()->c.reveal(encrypted));
        assertThrows(IllegalStateException.class,()->ClassicCredentials.migrateDatabase(p.resolve("WePush.db")));
        assertFalse(Files.exists(p.resolve(ClassicCredentials.KEY_PATH)));
    }
    @Test public void backupRestoreIsEncryptedAndOnlyAppliesOnStartup()throws Exception{
        Path source=profile("source","source-synthetic-secret");Path target=profile("target","old-synthetic-secret");
        ClassicCredentials.migrateDatabase(source.resolve("WePush.db"));
        ClassicCredentials.migrateDatabase(target.resolve("WePush.db"));
        Path backup=root.resolve("copy.wpbackup");ClassicMaintenance from=new ClassicMaintenance(source),to=new ClassicMaintenance(target);
        from.backup(backup,"synthetic-password".toCharArray());
        assertFalse(new String(Files.readAllBytes(backup),java.nio.charset.StandardCharsets.ISO_8859_1).contains("source-synthetic-secret"));
        assertThrows(Exception.class,()->to.stageRestore(backup,"wrong-password".toCharArray()));
        assertFalse(to.pending());
        byte[] data=Files.readAllBytes(backup);data[data.length-10]^=1;Path bad=root.resolve("tampered.wpbackup");Files.write(bad,data);
        assertThrows(Exception.class,()->to.stageRestore(bad,"synthetic-password".toCharArray()));assertFalse(to.pending());
        to.stageRestore(backup,"synthetic-password".toCharArray());
        assertTrue(to.pending());assertEquals("old-synthetic-secret",new ClassicCredentials(target).reveal(account(target)));
        ClassicMaintenance.applyPendingRestore(target);
        assertFalse(to.pending());assertEquals("source-synthetic-secret",new ClassicCredentials(target).reveal(account(target)));
        String config=Files.readString(target.resolve("config/config.setting"));assertTrue(config.contains("dryRun = true"));assertTrue(config.contains("enabled = false"));
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+target.resolve("WePush.db"));Statement s=c.createStatement();ResultSet rows=s.executeQuery("SELECT schedule_enabled,cron FROM t_task")){assertTrue(rows.next());assertEquals(0,rows.getInt(1));assertEquals("synthetic-cron",rows.getString(2));}
        try(var paths=Files.list(target.resolve("maintenance"))){assertTrue(paths.anyMatch(p->Files.isRegularFile(p.resolve("rollback/WePush.db"))));}
    }
    @Test public void explicitMigrationCopyNeverChangesSource()throws Exception{
        Path source=profile("export-source","synthetic-export-value");ClassicCredentials.migrateDatabase(source.resolve("WePush.db"));
        String before=account(source);Path file=root.resolve("migration.db");
        ClassicMaintenance m=new ClassicMaintenance(source);m.exportMigrationCopy(file);
        assertEquals(before,account(source));assertTrue(before.startsWith(ClassicCredentials.PREFIX));
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+file);Statement s=c.createStatement();ResultSet rows=s.executeQuery("SELECT account_config FROM t_account")){
            assertTrue(rows.next());assertEquals("synthetic-export-value",rows.getString(1));}
        assertThrows(Exception.class,()->m.exportMigrationCopy(file));
        assertTrue(Files.isRegularFile(source.resolve(ClassicCredentials.KEY_PATH)));
    }
    @Test public void cleanupAndRedactionAreConservative()throws Exception{
        Path p=profile("logs","synthetic");Path logs=Files.createDirectory(p.resolve("logs"));
        Path old=Files.writeString(logs.resolve("wechat-push.2020-01-01.log"),"old");
        Path uncertain=Files.writeString(logs.resolve("my-file.log"),"preserve");
        java.nio.file.attribute.FileTime time=java.nio.file.attribute.FileTime.from(java.time.Instant.now().minus(java.time.Duration.ofDays(40)));
        Files.setLastModifiedTime(old,time);Files.setLastModifiedTime(uncertain,time);
        ClassicMaintenance m=new ClassicMaintenance(p);
        assertEquals(List.of(old),m.oldLogs());assertEquals(1,m.cleanOldLogs(List.of(old,uncertain)));assertTrue(Files.exists(uncertain));
        String sanitized=ClassicRedaction.mask("password=secret123 Authorization: Bearer abcdef https://example.invalid/hook/private");
        assertFalse(sanitized.contains("secret123"));assertFalse(sanitized.contains("abcdef"));assertFalse(sanitized.contains("/hook/private"));
    }
}
