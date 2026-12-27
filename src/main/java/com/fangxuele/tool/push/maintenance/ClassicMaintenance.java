package com.fangxuele.tool.push.maintenance;

import cn.hutool.setting.Setting;
import cn.hutool.core.util.CharsetUtil;
import com.fangxuele.tool.push.update.ClassicUpdateFiles;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.*;

/** Explicit, bounded Classic backup/restore. Restore only mutates allowlisted
 * files at the next locked startup, never a running SQLite/profile. */
public final class ClassicMaintenance {
    private static final long MAX=4L*1024*1024*1024;
    private static final int MAX_FILES=50000;
    private static final String DB="WePush.db", CONFIG="config/config.setting", KEY=ClassicCredentials.KEY_PATH,
            MANIFEST="backup.properties", PENDING="restore-pending", PLAN="restore-plan.properties", ORIGINAL="original.properties";
    private final Path profile;
    public ClassicMaintenance(Path profile)throws IOException{
        Path absolute=profile.toAbsolutePath().normalize();
        if(Files.isSymbolicLink(absolute))throw new IOException("Classic 数据目录不能是符号链接");
        this.profile=absolute.getParent().toRealPath().resolve(absolute.getFileName());
        if(!Files.isDirectory(this.profile,NOFOLLOW_LINKS)||!this.profile.toRealPath().equals(this.profile)) throw new IOException("Classic 数据目录不是安全的本地目录");
    }
    public static ClassicMaintenance local()throws IOException{return new ClassicMaintenance(ClassicUpdateFiles.profile());}
    private Path root()throws IOException{return ClassicCredentials.privateDirectory(profile.resolve("maintenance"));}
    public boolean pending()throws IOException{return Files.exists(root().resolve(PENDING),NOFOLLOW_LINKS);}
    private static boolean allowed(String name) {
        if(name.equals(DB)||name.equals(CONFIG)||name.equals(KEY))return true;
        if(name.length()>300 || name.contains("\\")||name.contains(":")||name.contains("\0")||name.contains("\r")||name.contains("\n"))return false;
        return name.matches("data/push_his/[^/]+\\.csv")||name.matches("data/push_log/[^/]+\\.log");
    }
    private static Path safe(Path base,String name)throws IOException{
        if(Files.exists(base,NOFOLLOW_LINKS)&&(!Files.isDirectory(base,NOFOLLOW_LINKS)||!base.toRealPath().equals(base)))
            throw new IOException("受管目录包含链接或非普通目录");
        if(!allowed(name)&&!name.equals(DB+"-wal")&&!name.equals(DB+"-shm")&&!name.equals(MANIFEST))throw new IOException("备份含非受管路径");
        Path file=base.resolve(name).normalize();
        if(!file.startsWith(base)||file.equals(base))throw new IOException("不安全路径");
        for(Path p=file.getParent();p!=null&&!p.equals(base);p=p.getParent()){
            if(Files.exists(p,NOFOLLOW_LINKS)&&(!Files.isDirectory(p,NOFOLLOW_LINKS)||!p.toRealPath().equals(p)))throw new IOException("路径包含链接或非目录");
        }
        if(Files.exists(file,NOFOLLOW_LINKS)&&(!Files.isRegularFile(file,NOFOLLOW_LINKS)||!file.toRealPath().equals(file)))throw new IOException("路径包含链接或非普通文件");
        return file;
    }
    private static void parents(Path file)throws IOException{Files.createDirectories(file.getParent());}
    private static void move(Path from,Path to)throws IOException{parents(to);Files.move(from,to,ATOMIC_MOVE);}
    private static void deleteOwnTree(Path path)throws IOException {
        if(!Files.exists(path,NOFOLLOW_LINKS))return;
        try(var tree=Files.walk(path)){for(Path p:tree.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
    }
    private static String digest(Path path)throws IOException{
        try(InputStream in=Files.newInputStream(path)){MessageDigest hash=MessageDigest.getInstance("SHA-256");byte[] b=new byte[65536];long size=0;for(int n;(n=in.read(b))!=-1;){size+=n;if(size>MAX)throw new IOException("文件超出 4 GiB 限制");hash.update(b,0,n);}return HexFormat.of().formatHex(hash.digest());}
        catch(java.security.NoSuchAlgorithmException e){throw new IOException(e);}
    }
    private static Properties readProps(Path path)throws IOException{if(!Files.isRegularFile(path,NOFOLLOW_LINKS)||!path.toRealPath().equals(path)||Files.size(path)>8*1024*1024)throw new IOException("备份元数据超出限制");Properties p=new Properties();try(InputStream in=Files.newInputStream(path)){p.load(in);}return p;}
    private static void forceFile(Path file)throws IOException{
        try(var channel=java.nio.channels.FileChannel.open(file,StandardOpenOption.WRITE)){channel.force(true);}
    }
    private static void writeProps(Path path,Properties props)throws IOException{
        Path tmp=Files.createTempFile(path.getParent(),".props-",".tmp");try{ClassicCredentials.restrict(tmp,false);try(OutputStream out=Files.newOutputStream(tmp)){props.store(out,null);}forceFile(tmp);Files.move(tmp,path,ATOMIC_MOVE,REPLACE_EXISTING);}finally{Files.deleteIfExists(tmp);}
    }
    private static void checkPassword(char[] password)throws IOException{if(password==null||password.length<10||password.length>256)throw new IOException("备份密码至少 10 个字符，最多 256 个字符");}
    private static Path newPrivateTemp(Path root,String prefix)throws IOException {return ClassicCredentials.privateDirectory(Files.createTempDirectory(root,prefix));}
    public void backup(Path output,char[] password)throws Exception{
        checkPassword(password);Path dest=output.toAbsolutePath().normalize();
        dest=dest.getParent().toRealPath().resolve(dest.getFileName());
        if(Files.exists(dest,NOFOLLOW_LINKS)||dest.startsWith(profile)||!Files.isDirectory(dest.getParent(),NOFOLLOW_LINKS))throw new IOException("请选择数据目录外尚不存在的备份文件");
        Path work=newPrivateTemp(root(),"backup-");
        Path partial=null;
        try{
            Path snapshot=work.resolve(DB);
            Path source=safe(profile,DB);if(!Files.isRegularFile(source,NOFOLLOW_LINKS))throw new IOException("数据库不存在");
            try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+source)){
                try(Statement s=c.createStatement()){s.execute("PRAGMA busy_timeout=5000");}
                try(PreparedStatement p=c.prepareStatement("VACUUM INTO ?")){p.setString(1,snapshot.toString());p.execute();}
            }
            ClassicCredentials.restrict(snapshot,false);validateDb(snapshot,false,null);
            Map<String,Path> files=new LinkedHashMap<>();files.put(DB,snapshot);
            for(String name:List.of(CONFIG,KEY)){Path p=safe(profile,name);if(Files.exists(p,NOFOLLOW_LINKS))files.put(name,p);}
            for(String dir:List.of("data/push_his","data/push_log")){
                Path folder=profile.resolve(dir);if(!Files.exists(folder,NOFOLLOW_LINKS))continue;
                if(!Files.isDirectory(folder,NOFOLLOW_LINKS)||!folder.toRealPath().equals(folder))throw new IOException("历史目录包含链接，无法安全备份");
                try(var entries=Files.list(folder)){for(Path p:entries.toList()){String name=dir+"/"+p.getFileName();if(allowed(name)&&Files.isRegularFile(p,NOFOLLOW_LINKS)){files.put(name,safe(profile,name));if(files.size()>MAX_FILES)throw new IOException("备份文件数超出限制");}}}
            }
            Properties manifest=new Properties();manifest.setProperty("format","wepush-classic-backup-v1");manifest.setProperty("createdVersion",com.fangxuele.tool.push.ui.UiConsts.APP_VERSION);manifest.setProperty("sourceProfile",profile.toString());
            long size=0;for(var entry:files.entrySet()){size=Math.addExact(size,Files.size(entry.getValue()));if(size>MAX)throw new IOException("备份超过 4 GiB 限制");manifest.setProperty("file."+entry.getKey(),digest(entry.getValue()));}
            Path metadata=work.resolve(MANIFEST);writeProps(metadata,manifest);
            partial=Files.createTempFile(dest.getParent(),".wepush-backup-",".partial");ClassicCredentials.restrict(partial,false);
            try(OutputStream encrypted=ClassicBackupCrypto.encrypt(Files.newOutputStream(partial),password);ZipOutputStream zip=new ZipOutputStream(encrypted,StandardCharsets.UTF_8)){
                for(var entry:files.entrySet()){zip.putNextEntry(new ZipEntry(entry.getKey()));Files.copy(entry.getValue(),zip);zip.closeEntry();}
                zip.putNextEntry(new ZipEntry(MANIFEST));Files.copy(metadata,zip);zip.closeEntry();
            }
            // Verify against the same authenticated reader before publishing.
            Path verification=newPrivateTemp(work,"verify-");extract(partial,password,verification);deleteOwnTree(verification);
            forceFile(partial);Files.move(partial,dest);partial=null;
        }finally{if(partial!=null)Files.deleteIfExists(partial);deleteOwnTree(work);Arrays.fill(password,'\0');}
    }
    /** Explicit opt-in compatibility export only. Plaintext account configs
     * exist in the owner-only copy, never in the source database. No key or
     * settings are copied. Preserve schedule definitions for Next's disabled
     * import; this must not be opened as a live legacy Classic profile. */
    public void exportMigrationCopy(Path output)throws Exception{
        Path dest=output.toAbsolutePath().normalize();
        dest=dest.getParent().toRealPath().resolve(dest.getFileName());
        if(Files.exists(dest,NOFOLLOW_LINKS)||dest.startsWith(profile)||!Files.isDirectory(dest.getParent(),NOFOLLOW_LINKS))
            throw new IOException("请选择数据目录外尚不存在的迁移文件");
        Path work=newPrivateTemp(dest.getParent(),".wepush-migration-");
        try{
            Path copy=work.resolve(DB),source=safe(profile,DB);
            if(!Files.isRegularFile(source,NOFOLLOW_LINKS))throw new IOException("数据库不存在");
            try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+source)){
                try(Statement s=c.createStatement()){s.execute("PRAGMA busy_timeout=5000");}
                try(PreparedStatement p=c.prepareStatement("VACUUM INTO ?")){p.setString(1,copy.toString());p.execute();}
            }
            ClassicCredentials.restrict(copy,false);validateDb(copy,false,null);
            ClassicCredentials credentials=new ClassicCredentials(profile);
            try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+copy)){
                try(Statement s=c.createStatement()){s.execute("PRAGMA journal_mode=DELETE");s.execute("PRAGMA secure_delete=ON");}
                c.setAutoCommit(false);
                try{
                    try(Statement s=c.createStatement();ResultSet rows=s.executeQuery("SELECT id,account_config FROM t_account");
                        PreparedStatement update=c.prepareStatement("UPDATE t_account SET account_config=? WHERE id=?")){
                        while(rows.next()){String value=rows.getString(2);if(value!=null&&value.startsWith(ClassicCredentials.PREFIX)){
                            update.setString(1,credentials.reveal(value));update.setInt(2,rows.getInt(1));update.executeUpdate();
                        }}
                    }
                    try(Statement s=c.createStatement()){if(columns(s,"t_task").contains("schedule_enabled"))s.executeUpdate("UPDATE t_task SET schedule_enabled=0");}
                    c.commit();
                }catch(Exception failure){c.rollback();throw failure;}
            }
            validateDb(copy,false,null);forceFile(copy);Files.move(copy,dest);
        }finally{deleteOwnTree(work);}
    }
    private Properties extract(Path source,char[] password,Path incoming)throws Exception{
        if(!Files.isRegularFile(source,NOFOLLOW_LINKS)||Files.size(source)>MAX+100L*1024*1024)throw new IOException("备份文件不存在或超出大小限制");
        Set<String> names=new HashSet<>();long total=0;
        try(InputStream decrypted=ClassicBackupCrypto.decrypt(Files.newInputStream(source),password)){
            // Do not close the ZipInputStream until underlying authentication EOF is verified.
            ZipInputStream zip=new ZipInputStream(decrypted,StandardCharsets.UTF_8);
            byte[] b=new byte[65536];
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;zip.closeEntry()){
                String name=entry.getName();
                if(entry.isDirectory()||(!allowed(name)&&!name.equals(MANIFEST))||!names.add(name.toLowerCase(Locale.ROOT))||names.size()>MAX_FILES+1)throw new IOException("备份包含未知、重复或不安全文件");
                Path path=safe(incoming,name);parents(path);Files.createFile(path);ClassicCredentials.restrict(path,false);
                try(OutputStream out=Files.newOutputStream(path)){for(int n;(n=zip.read(b))!=-1;){total+=n;if(total>MAX+8L*1024*1024)throw new IOException("备份解压超出限制");out.write(b,0,n);}}
            }
            while(decrypted.read(b)!=-1){} // Authenticate explicit container EOF.
            zip.close();
        }
        Path metadata=safe(incoming,MANIFEST);if(!Files.isRegularFile(metadata,NOFOLLOW_LINKS))throw new IOException("备份清单缺失");
        Properties manifest=readProps(metadata);
        if(!"wepush-classic-backup-v1".equals(manifest.getProperty("format"))||!com.fangxuele.tool.push.ui.UiConsts.APP_VERSION.equals(manifest.getProperty("createdVersion"))||manifest.getProperty("sourceProfile")==null||manifest.getProperty("file."+DB)==null)throw new IOException("备份格式无效");
        int count=0;
        for(String key:manifest.stringPropertyNames())if(key.startsWith("file.")){
            String name=key.substring(5);if(!allowed(name)||!digest(safe(incoming,name)).equals(manifest.getProperty(key)))throw new IOException("备份文件摘要不符");count++;}
        if(count!=names.size()-1)throw new IOException("备份清单与文件不匹配");
        validateDb(safe(incoming,DB),false,null);
        return manifest;
    }
    /** Stages only; current app continues untouched. User must exit and reopen.
     * Schedules are paused and AI disabled before any restored data is opened. */
    public void stageRestore(Path source,char[] password)throws Exception{
        checkPassword(password);Path root=root(),pending=root.resolve(PENDING);
        if(Files.exists(pending,NOFOLLOW_LINKS))throw new IOException("已经有待恢复备份，请先退出并重新打开应用");
        Path work=newPrivateTemp(root,"staging-");boolean saved=false;
        try{
            Path incoming=ClassicCredentials.privateDirectory(work.resolve("incoming"));
            Properties manifest=extract(source.toAbsolutePath().normalize(),password,incoming);
            validateDb(safe(incoming,DB),true,manifest.getProperty("sourceProfile"));
            Path config=safe(incoming,CONFIG);
            if(!Files.exists(config,NOFOLLOW_LINKS)){parents(config);Files.createFile(config);}
            Setting settings=new Setting(config.toFile(),CharsetUtil.CHARSET_UTF_8,false);
            settings.putByGroup("dryRun","push","true");settings.putByGroup("enabled","ai.integration","false");settings.store(config.toString());ClassicCredentials.restrict(config,false);
            // Verify any encrypted data using the backup's own key before staging.
            ClassicCredentials backed=new ClassicCredentials(incoming);
            try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+safe(incoming,DB));Statement s=c.createStatement();ResultSet rows=s.executeQuery("SELECT account_config FROM t_account")){
                while(rows.next())backed.reveal(rows.getString(1));
            }
            for(String[] field:new String[][]{{"mailPassword","setting.mail"},{"password","setting.mysql"},{"url","setting.mysql"}})backed.reveal(settings.getStr(field[0],field[1],""));
            Properties plan=new Properties();plan.setProperty("createdVersion",com.fangxuele.tool.push.ui.UiConsts.APP_VERSION);for(String key:manifest.stringPropertyNames())if(key.startsWith("file."))plan.setProperty(key,digest(safe(incoming,key.substring(5))));
            plan.setProperty("file."+CONFIG,digest(config));
            for(String key:plan.stringPropertyNames())if(key.startsWith("file."))forceFile(safe(incoming,key.substring(5)));
            writeProps(work.resolve(PLAN),plan);Files.move(work,pending,ATOMIC_MOVE);saved=true;
        }finally{Arrays.fill(password,'\0');if(!saved)deleteOwnTree(work);}
    }
    private void validateDb(Path db,boolean pause,String sourceProfile)throws Exception{
        if(!Files.isRegularFile(db,NOFOLLOW_LINKS))throw new IOException("备份数据库缺失");
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+db);Statement s=c.createStatement()){
            try(ResultSet check=s.executeQuery("PRAGMA quick_check")){if(!check.next()||!"ok".equals(check.getString(1)))throw new IOException("SQLite 完整性检查失败");}
            for(String table:List.of("t_account","t_task","t_task_his","t_people","t_msg")){
                try(PreparedStatement p=c.prepareStatement("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?")){p.setString(1,table);try(ResultSet rows=p.executeQuery()){if(!rows.next())throw new IOException("备份缺少 Classic 业务表");}}
            }
            if(pause){
                // New scheduler checks schedule_enabled; preserve cron and schedule definition for review.
                Set<String> columns=columns(s,"t_task");
                if(columns.contains("schedule_enabled"))s.executeUpdate("UPDATE t_task SET schedule_enabled=0");
                else s.executeUpdate("UPDATE t_task SET cron=NULL");
                // Move only paths explicitly known to be app-owned. External import files are untouched.
                Set<String> history=columns(s,"t_task_his");
                for(String col:List.of("success_file_path","fail_file_path","no_send_file_path","unknown_file_path","log_file_path"))if(history.contains(col)){
                    try(ResultSet rows=s.executeQuery("SELECT id,"+col+" FROM t_task_his");PreparedStatement write=c.prepareStatement("UPDATE t_task_his SET "+col+"=? WHERE id=?")){
                        while(rows.next()){
                            String old=rows.getString(2);if(old==null)continue;
                            String normalized=old.replace('\\','/'),prefix=sourceProfile.replace('\\','/')+"/";
                            if(normalized.startsWith(prefix)){String relative=normalized.substring(prefix.length());if(allowed(relative)){write.setString(1,profile.resolve(relative).toString());write.setInt(2,rows.getInt(1));write.executeUpdate();}}
                        }
                    }
                }
                s.execute("PRAGMA wal_checkpoint(TRUNCATE)");
                s.execute("PRAGMA journal_mode=DELETE");
            }
        }
    }
    private static Set<String> columns(Statement s,String table)throws SQLException{Set<String> names=new HashSet<>();try(ResultSet r=s.executeQuery("PRAGMA table_info("+table+")")){while(r.next())names.add(r.getString("name"));}return names;}

    public static void applyPendingRestore(Path profile)throws Exception{new ClassicMaintenance(profile).apply();}
    private void apply()throws Exception{
        Path root=root(),pending=root.resolve(PENDING);if(!Files.exists(pending,NOFOLLOW_LINKS))return;
        if(!Files.isDirectory(pending,NOFOLLOW_LINKS)||!pending.toRealPath().equals(pending))throw new IOException("待恢复目录不安全");
        Path incoming=pending.resolve("incoming"),rollback=pending.resolve("rollback"),original=pending.resolve(ORIGINAL);
        Properties plan=readProps(pending.resolve(PLAN));
        List<String> entries=new ArrayList<>();
        if(!com.fangxuele.tool.push.ui.UiConsts.APP_VERSION.equals(plan.getProperty("createdVersion")))throw new IOException("待恢复备份版本与当前 Classic 不一致");
        for(String key:plan.stringPropertyNames()){if(key.equals("createdVersion"))continue;if(!key.startsWith("file.")||!allowed(key.substring(5)))throw new IOException("恢复计划无效");entries.add(key.substring(5));}
        if(!entries.contains(DB)||!entries.contains(CONFIG)||entries.size()>MAX_FILES)throw new IOException("恢复计划不完整");
        entries.add(DB+"-wal");entries.add(DB+"-shm");
        if(Files.exists(original,NOFOLLOW_LINKS)){
            // Interrupted prior application: rollback rather than blindly continue.
            restoreOriginal(entries,plan,readProps(original),rollback);
            Files.move(pending,root.resolve("restore-interrupted-"+UUID.randomUUID()),ATOMIC_MOVE);
            throw new IOException("此前恢复中断，已还原原数据。重新启动 Classic 后可检查数据。");
        }
        for(String name:entries)if(plan.containsKey("file."+name)&&!digest(safe(incoming,name)).equals(plan.getProperty("file."+name)))throw new IOException("待恢复文件已变化");
        ClassicCredentials.privateDirectory(rollback);
        Properties state=new Properties();
        for(String name:entries){Path target=safe(profile,name);state.setProperty(name,Files.exists(target,NOFOLLOW_LINKS)?digest(target):"absent");}
        writeProps(original,state); // durably identify every original before first rename
        try{
            for(String name:entries){Path target=safe(profile,name),prior=safe(rollback,name);if(Files.exists(target,NOFOLLOW_LINKS))move(target,prior);}
            for(String name:entries)if(plan.containsKey("file."+name))move(safe(incoming,name),safe(profile,name));
            Files.move(pending,root.resolve("restore-completed-"+UUID.randomUUID()),ATOMIC_MOVE);
        }catch(Exception failure){
            restoreOriginal(entries,plan,state,rollback);
            Files.move(pending,root.resolve("restore-failed-"+UUID.randomUUID()),ATOMIC_MOVE);
            throw new IOException("恢复失败，已还原原数据。请重新启动 Classic。");
        }
    }
    private void restoreOriginal(List<String> entries,Properties plan,Properties state,Path rollback)throws Exception{
        for(String name:entries){
            Path target=safe(profile,name),prior=safe(rollback,name);
            String old=state.getProperty(name);if(old==null)throw new IOException("原数据恢复记录缺失");
            String replacement=plan.getProperty("file."+name);
            if(Files.exists(prior,NOFOLLOW_LINKS)){
                if(!digest(prior).equals(old))throw new IOException("恢复备份已变化");
                if(Files.exists(target,NOFOLLOW_LINKS)){if(replacement==null||!digest(target).equals(replacement))throw new IOException("现有数据与恢复计划不符；保留全部文件");Files.delete(target);}
                move(prior,target);
            }else if("absent".equals(old)){
                if(Files.exists(target,NOFOLLOW_LINKS)){if(replacement==null||!digest(target).equals(replacement))throw new IOException("现有数据与恢复计划不符；保留全部文件");Files.delete(target);}
            }else if(!Files.exists(target,NOFOLLOW_LINKS)||!digest(target).equals(old))throw new IOException("原数据无法验证；保留全部文件");
        }
    }
    public void cancelPendingRestore()throws IOException{
        Path p=root().resolve(PENDING);
        if(!Files.exists(p,NOFOLLOW_LINKS))return;
        if(!Files.isDirectory(p,NOFOLLOW_LINKS)||!p.toRealPath().equals(p)||Files.exists(p.resolve(ORIGINAL),NOFOLLOW_LINKS))throw new IOException("恢复已开始或目录异常，不能取消");
        // Only the explicitly staged copy is discarded, never active data.
        deleteOwnTree(p);
    }
    public String maskedConfiguration()throws Exception{
        Path config=safe(profile,CONFIG);
        Setting settings=new Setting(config.toFile(),CharsetUtil.CHARSET_UTF_8,false);
        StringBuilder report=new StringBuilder("Classic 脱敏配置摘要（不是可导入配置）\n");
        for(String[] field:new String[][]{{"mailPassword","setting.mail","邮件凭据"},{"url","setting.mysql","外部数据库地址"},{"password","setting.mysql","外部数据库凭据"}})
            report.append(field[2]).append("：").append(settings.getStr(field[0],field[1],"").isBlank()?"未配置":"已配置（隐藏）").append('\n');
        report.append("空跑：").append(settings.getBool("dryRun","push",true)).append('\n');
        report.append("AI 接入：").append(settings.getBool("enabled","ai.integration",false)).append('\n');
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+safe(profile,DB));Statement s=c.createStatement();ResultSet rows=s.executeQuery("SELECT COUNT(*) FROM t_account")){if(rows.next())report.append("账号数量：").append(rows.getInt(1));}
        return report.toString();
    }
    public String diagnosis()throws IOException{
        StringBuilder b=new StringBuilder("Classic 本地诊断（不包含账号、消息、收件人、路径或日志内容）\n");
        b.append("系统：").append(System.getProperty("os.name")).append(" / ").append(System.getProperty("os.arch")).append("\nJava：").append(System.getProperty("java.version")).append('\n');
        for(String name:List.of(DB,CONFIG,KEY)){Path p=safe(profile,name);b.append(name).append("：").append(Files.exists(p,NOFOLLOW_LINKS)?Files.size(p)+" 字节":"未创建").append('\n');}
        for(String name:List.of("logs","data/push_his","data/push_log","classic-updates","maintenance")){
            Path dir=profile.resolve(name);long bytes=0,count=0;
            if(Files.isDirectory(dir,NOFOLLOW_LINKS)&&dir.toRealPath().equals(dir))try(var walk=Files.walk(dir,8)){for(Iterator<Path> it=walk.limit(MAX_FILES).iterator();it.hasNext();){Path p=it.next();if(Files.isRegularFile(p,NOFOLLOW_LINKS)){bytes+=Files.size(p);count++;}}}
            b.append(name).append("：").append(count).append(" 文件，").append(bytes/1024).append(" KiB\n");
        }
        b.append("凭据保护：本地 AES-256-GCM + 仅当前用户可读密钥文件（非系统钥匙串）\n");
        b.append("待恢复：").append(pending()?"是":"否");return b.toString();
    }
    /** Only app-owned rolled log names older than 30 days. Never touch push
     * histories, current logs, update stages or user files. */
    public List<Path> oldLogs()throws IOException{
        Path dir=profile.resolve("logs");if(!Files.exists(dir,NOFOLLOW_LINKS))return List.of();
        if(!Files.isDirectory(dir,NOFOLLOW_LINKS)||!dir.toRealPath().equals(dir))throw new IOException("日志目录包含链接");
        List<Path> result=new ArrayList<>();
        try(var entries=Files.list(dir)){for(Path p:entries.limit(MAX_FILES).toList()){
            String name=p.getFileName().toString();if(!name.matches("wechat-push\\.\\d{4}-\\d{2}-\\d{2}\\.log"))continue;
            if(Files.isRegularFile(p,NOFOLLOW_LINKS)&&p.toRealPath().equals(p)&&Files.getLastModifiedTime(p,NOFOLLOW_LINKS).toInstant().isBefore(Instant.now().minus(Duration.ofDays(30)))) result.add(p);
        }}
        return result;
    }
    public int cleanOldLogs(List<Path> confirmed)throws IOException{
        Set<Path> now=new HashSet<>(oldLogs());int count=0;
        for(Path p:confirmed)if(now.contains(p)&&Files.isRegularFile(p,NOFOLLOW_LINKS)&&Files.deleteIfExists(p))count++;
        return count;
    }
}
