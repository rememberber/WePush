package com.fangxuele.tool.push.ui.component;

import org.junit.Test;
import java.awt.*;
import java.sql.*;
import static org.junit.Assert.*;

public class ClassicUiFoundationTest {
    @Test public void summaryReadsOnlyBoundedSyntheticMetadata() throws Exception {
        try (Connection db = DriverManager.getConnection("jdbc:sqlite::memory:"); Statement s = db.createStatement()) {
            s.execute("create table t_account (msg_type integer, account_config text)");
            s.execute("create table t_msg (id integer)");
            s.execute("create table t_people (id integer)");
            s.execute("create table t_task (id integer, title text, msg_type integer, task_period integer, create_time text, modified_time text)");
            s.execute("create table t_task_his (id integer, task_id integer, start_time text, create_time text, status integer, dry_run integer, total_cnt integer, success_cnt integer, fail_cnt integer)");
            s.execute("insert into t_account values(13,'SYNTHETIC_DO_NOT_READ'),(13,'placeholder'),(11,'placeholder')");
            s.execute("insert into t_msg values(1),(2)");
            s.execute("insert into t_people values(1)");
            for (int i=1;i<=15;i++) s.execute("insert into t_task values("+i+",'Synthetic "+i+"',13,1,'2026-01-01',null)");
            s.execute("insert into t_task_his values(1,15,'2026-01-01','2026-01-01',30,1,3,3,0)");
            s.execute("pragma query_only=on");
            var snapshot = ClassicUiSnapshot.read(db);
            assertEquals(3,snapshot.accounts()); assertEquals(2,snapshot.messages());
            assertEquals(1,snapshot.audiences()); assertEquals(15,snapshot.tasks());
            assertEquals(Integer.valueOf(2),snapshot.accountsByChannel().get(13));
            assertEquals(10,snapshot.recent().size());
            assertEquals(15,snapshot.recent().get(0).id());
            assertTrue(snapshot.recent().get(0).outcome().contains("空跑"));
            assertFalse(snapshot.toString().contains("SYNTHETIC_DO_NOT_READ"));
            assertEquals("尚无运行记录", snapshot.recent().get(1).outcome());
        }
    }
    @Test public void windowBoundsAlwaysFitUsableScreen() {
        assertNull(WindowLayoutState.parseBounds("not-a-bounds"));
        assertNull(WindowLayoutState.parseBounds("0,0,1,1"));
        assertEquals(new Rectangle(-1000,22,960,650), WindowLayoutState.parseBounds("-1000,22,960,650"));
        Rectangle screen = new Rectangle(20, 30, 1000, 700);
        Rectangle clamped = WindowLayoutState.clamp(new Rectangle(5000,-5000,1200,800),screen,new Dimension(960,650));
        assertEquals(screen,clamped);
        Rectangle small = new Rectangle(0,0,800,500);
        assertEquals(small,WindowLayoutState.clamp(new Rectangle(10,10,960,650),small,new Dimension(960,650)));
    }
}
