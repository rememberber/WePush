package com.fangxuele.wepush.next.service.app;

import com.fangxuele.wepush.next.service.application.ApplicationProblem;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Set;

/** Reads only an isolated, immutable SQLite snapshot supplied explicitly by an administrator. */
final class ClassicMigrationReader {
    static final long MAX_BYTES = 32L * 1024 * 1024;
    private static final int MAX_RESOURCES = 2_000;
    private static final int MAX_RECIPIENTS = 50_000;
    private static final byte[] MAGIC = "SQLite format 3\0".getBytes(StandardCharsets.US_ASCII);
    private static final Set<String> TABLES = Set.of("t_account", "t_msg", "t_people", "t_people_data");

    static Source read(InputStream input, long declaredSize) {
        if (declaredSize > MAX_BYTES) throw invalid("CLASSIC_FILE_TOO_LARGE", "Classic database is limited to 32 MiB");
        Path file = null;
        try {
            byte[] header = input.readNBytes(MAGIC.length);
            if (!Arrays.equals(header, MAGIC)) throw invalid("CLASSIC_FILE_INVALID", "Select a valid Classic SQLite WePush.db backup");
            file = Files.createTempFile("wepush-classic-migration-", ".sqlite");
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            long total = header.length;
            try (var out = Files.newOutputStream(file)) {
                out.write(header); hash.update(header);
                byte[] buffer = new byte[64 * 1024];
                for (int count; (count = input.read(buffer)) != -1;) {
                    total += count;
                    if (total > MAX_BYTES) throw invalid("CLASSIC_FILE_TOO_LARGE", "Classic database is limited to 32 MiB");
                    out.write(buffer, 0, count); hash.update(buffer, 0, count);
                }
                Arrays.fill(buffer, (byte) 0);
            }
            String digest = HexFormat.of().formatHex(hash.digest());
            try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toUri().toASCIIString() + "?mode=ro&immutable=1")) {
                try (var statement = connection.createStatement()) {
                    statement.execute("PRAGMA query_only=ON");
                    statement.execute("PRAGMA trusted_schema=OFF");
                    // Do not load plugins, link databases, run user SQL or read import credentials/history.
                    // Required names must be ordinary physical tables, not views/virtual tables.
                    Set<String> found = new java.util.HashSet<>();
                    try (var rows = statement.executeQuery("SELECT name, type, sql FROM sqlite_schema WHERE name IN ('t_account','t_msg','t_people','t_people_data')")) {
                        while (rows.next()) {
                            String schema = rows.getString(3);
                            if ("table".equals(rows.getString(2)) && schema != null
                                    && schema.stripLeading().toUpperCase(java.util.Locale.ROOT).startsWith("CREATE TABLE")) found.add(rows.getString(1));
                        }
                    }
                    if (!found.equals(TABLES)) throw invalid("CLASSIC_SCHEMA_UNSUPPORTED", "Classic database must contain the four WePush 5 resource tables");
                    // Generated/hidden columns are not part of the Classic schema and could execute expressions on read.
                    for (String table : TABLES) {
                        try (var columns = statement.executeQuery("PRAGMA table_xinfo('" + table + "')")) {
                            while (columns.next()) if (columns.getInt("hidden") != 0)
                                throw invalid("CLASSIC_SCHEMA_UNSUPPORTED", "Classic database contains unsupported generated columns");
                        }
                    }
                }
                List<Row> accounts = rows(connection, "SELECT id,msg_type,0,account_name,account_config FROM t_account ORDER BY id LIMIT 2001");
                List<Row> messages = rows(connection, "SELECT id,msg_type,account_id,msg_name,content FROM t_msg ORDER BY id LIMIT 2001");
                List<Row> audiences = rows(connection, "SELECT id,msg_type,account_id,people_name,'' FROM t_people ORDER BY id LIMIT 2001");
                Map<Long, List<Recipient>> recipients = new LinkedHashMap<>();
                int count = 0;
                try (var statement = connection.createStatement();
                     var result = statement.executeQuery("SELECT id,people_id,var_data FROM t_people_data ORDER BY people_id,id LIMIT 50001")) {
                    while (result.next()) {
                        if (++count > MAX_RECIPIENTS) throw invalid("CLASSIC_TOO_MANY_RECIPIENTS", "Up to 50,000 recipient rows can be migrated at a time");
                        recipients.computeIfAbsent(result.getLong(2), ignored -> new ArrayList<>())
                                .add(new Recipient(result.getLong(1), result.getString(3)));
                    }
                }
                List<Task> tasks = new ArrayList<>();
                try (var statement = connection.createStatement();
                     var table = statement.executeQuery("SELECT type,sql FROM sqlite_schema WHERE name='t_task'")) {
                    if (table.next()) {
                        if (!"table".equals(table.getString(1)) || table.getString(2)==null ||
                                !table.getString(2).stripLeading().toUpperCase(java.util.Locale.ROOT).startsWith("CREATE TABLE"))
                            throw invalid("CLASSIC_SCHEMA_UNSUPPORTED","Classic task source must be a physical table");
                        try(var check=connection.createStatement();var columns=check.executeQuery("PRAGMA table_xinfo('t_task')")) {
                            while(columns.next()) if(columns.getInt("hidden")!=0)
                                throw invalid("CLASSIC_SCHEMA_UNSUPPORTED","Classic task generated columns unsupported");
                        }
                        Set<Long> ids=new java.util.HashSet<>();
                        try(var read=connection.createStatement();var rows=read.executeQuery("SELECT id,msg_type,account_id,title,message_id,people_id,task_mode,task_period,period_type,cron,reimport_people,result_alert,interval_push FROM t_task ORDER BY id LIMIT 2001")) {
                            while(rows.next()) {
                                long id=rows.getLong(1);
                                if(tasks.size()>=MAX_RESOURCES || id<=0 || id>Integer.MAX_VALUE || !ids.add(id))
                                    throw invalid("CLASSIC_SCHEMA_UNSUPPORTED","Classic task count or identity invalid");
                                tasks.add(new Task(new Row(id,rows.getInt(2),rows.getLong(3),rows.getString(4),""),rows.getLong(5),rows.getLong(6),rows.getInt(7),rows.getInt(8),rows.getInt(9),rows.getString(10),rows.getInt(11)!=0,rows.getInt(12)!=0,rows.getInt(13)!=0));
                            }
                        }
                    }
                }
                return new Source(digest, accounts, messages, audiences, recipients,List.copyOf(tasks));
            }
        } catch (IOException | SQLException problem) {
            // SQLite and parser diagnostic strings may contain source data. Do not return/log them.
            throw invalid("CLASSIC_FILE_INVALID", "Classic database could not be read; close Classic and export a fresh, complete WePush.db backup");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable");
        } finally {
            if (file != null) {
                try { Files.deleteIfExists(file); }
                catch (IOException problem) { throw invalid("CLASSIC_TEMP_CLEANUP_FAILED", "Temporary migration file could not be removed; contact the Service administrator"); }
            }
        }
    }

    private static List<Row> rows(Connection connection, String sql) throws SQLException {
        List<Row> result = new ArrayList<>();
        Set<Long> ids = new java.util.HashSet<>();
        try (var statement = connection.createStatement(); ResultSet rows = statement.executeQuery(sql)) {
            while (rows.next()) {
                if (result.size() >= MAX_RESOURCES) throw invalid("CLASSIC_TOO_MANY_RESOURCES", "At most 2,000 resources per type can be migrated");
                long id = rows.getLong(1);
                if (id <= 0 || id > Integer.MAX_VALUE || !ids.add(id)) throw invalid("CLASSIC_SCHEMA_UNSUPPORTED", "Classic resource identities must be positive and unique");
                result.add(new Row(id, rows.getInt(2), rows.getLong(3), rows.getString(4), rows.getString(5)));
            }
        }
        return List.copyOf(result);
    }

    private static ApplicationProblem invalid(String code, String detail) {
        return new ApplicationProblem(ApplicationProblem.Kind.BAD_REQUEST, code, detail);
    }
    // Source content and credentials are private; do not log/access outside the migration call.
    record Row(long id, int type, long accountId, String name, String json) {
        @Override public String toString() { return "ClassicRow[id=" + id + ",type=" + type + "]"; }
    }
    record Recipient(long id, String json) {
        @Override public String toString() { return "ClassicRecipient[id=" + id + "]"; }
    }
    record Task(Row row,long messageId,long audienceId,int mode,int period,int periodType,String cron,boolean reimport,boolean alert,boolean interval) {}
    record Source(String sha256, List<Row> accounts, List<Row> messages, List<Row> audiences, Map<Long, List<Recipient>> recipients,List<Task> tasks) { }
}
