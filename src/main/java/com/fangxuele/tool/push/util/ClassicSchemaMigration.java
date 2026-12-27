package com.fangxuele.tool.push.util;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** Classic 5.4 schema additions; standalone and safe to test without loading App. */
final class ClassicSchemaMigration {
    private ClassicSchemaMigration() {}

    static void migrate54(Connection connection) throws SQLException {
        boolean previous = connection.getAutoCommit();
        if (!previous) throw new SQLException("Migration must own its transaction");
        connection.setAutoCommit(false);
        try (Statement stmt = connection.createStatement()) {
            if (!hasColumn(stmt, "t_task", "schedule_enabled")) {
                stmt.executeUpdate("ALTER TABLE t_task ADD COLUMN schedule_enabled INTEGER NOT NULL DEFAULT 0");
                // Only the first migration preserves valid existing schedules. Retrying never re-enables a paused job.
                stmt.executeUpdate("UPDATE t_task SET schedule_enabled=1 WHERE task_period=2 AND cron IS NOT NULL AND trim(cron)<>''");
            }
            if (!hasColumn(stmt, "t_task_his", "unknown_cnt"))
                stmt.executeUpdate("ALTER TABLE t_task_his ADD COLUMN unknown_cnt INTEGER NOT NULL DEFAULT 0");
            if (!hasColumn(stmt, "t_task_his", "unknown_file_path"))
                stmt.executeUpdate("ALTER TABLE t_task_his ADD COLUMN unknown_file_path TEXT");
            if (!hasColumn(stmt, "t_task_his", "retryable"))
                stmt.executeUpdate("ALTER TABLE t_task_his ADD COLUMN retryable INTEGER NOT NULL DEFAULT 0");
            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(previous);
        }
    }

    static void verifyTaskSchema(Connection connection) throws SQLException {
        try (Statement stmt = connection.createStatement()) {
            for (String column : new String[]{"id", "account_id", "message_id", "people_id", "interval_push", "interval_time", "schedule_enabled"})
                if (!hasColumn(stmt, "t_task", column)) throw new SQLException("Incomplete Classic task schema");
            for (String column : new String[]{"id", "dry_run", "status", "unknown_cnt", "unknown_file_path", "retryable"})
                if (!hasColumn(stmt, "t_task_his", column)) throw new SQLException("Incomplete Classic task history schema");
        }
    }

    private static boolean hasColumn(Statement stmt, String table, String column) throws SQLException {
        // Both names are fixed caller-owned schema constants, never user input.
        try (var columns = stmt.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (columns.next()) if (column.equalsIgnoreCase(columns.getString("name"))) return true;
        }
        return false;
    }
}
