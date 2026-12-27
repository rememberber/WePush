package com.fangxuele.tool.push.util;

import org.junit.Test;
import java.sql.DriverManager;
import java.sql.SQLException;
import static org.junit.Assert.*;

public class ClassicSchemaMigrationTest {
    @Test public void preserveExistingSchedulesAndNeverReenablePausedJobs() throws Exception {
        try (var c=DriverManager.getConnection("jdbc:sqlite::memory:");var s=c.createStatement()) {
            s.execute("CREATE TABLE t_task(id INTEGER PRIMARY KEY,task_period INT,cron TEXT)");
            s.execute("CREATE TABLE t_task_his(id INTEGER PRIMARY KEY,fail_cnt INTEGER)");
            s.execute("INSERT INTO t_task VALUES(1,2,'0 * * * * *'),(2,1,NULL),(3,2,'   ')");
            s.execute("INSERT INTO t_task_his VALUES(1,3)");
            ClassicSchemaMigration.migrate54(c);
            try(var r=s.executeQuery("SELECT schedule_enabled FROM t_task ORDER BY id")){
                assertTrue(r.next());assertEquals(1,r.getInt(1));assertTrue(r.next());assertEquals(0,r.getInt(1));assertTrue(r.next());assertEquals(0,r.getInt(1));
            }
            try(var r=s.executeQuery("SELECT fail_cnt,unknown_cnt,unknown_file_path,retryable FROM t_task_his")){
                assertTrue(r.next());assertEquals(3,r.getInt(1));assertEquals(0,r.getInt(2));assertNull(r.getString(3));assertEquals(0,r.getInt(4));
            }
            s.executeUpdate("UPDATE t_task SET schedule_enabled=0 WHERE id=1");
            ClassicSchemaMigration.migrate54(c);
            try(var r=s.executeQuery("SELECT schedule_enabled FROM t_task WHERE id=1")){assertTrue(r.next());assertEquals(0,r.getInt(1));}
        }
    }
    @Test public void rollbackDdlIfPartOfSchemaIsMissing() throws Exception {
        try (var c=DriverManager.getConnection("jdbc:sqlite::memory:");var s=c.createStatement()) {
            s.execute("CREATE TABLE t_task(id INTEGER PRIMARY KEY,task_period INT,cron TEXT)");
            assertThrows(SQLException.class,()->ClassicSchemaMigration.migrate54(c));
            try(var r=s.executeQuery("PRAGMA table_info(t_task)")){while(r.next())assertNotEquals("schedule_enabled",r.getString("name"));}
            assertTrue(c.getAutoCommit());
        }
    }
}
