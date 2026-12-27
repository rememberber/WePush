package com.fangxuele.tool.push.ui.component;

import com.fangxuele.tool.push.logic.MessageTypeEnum;
import com.fangxuele.tool.push.logic.TaskStatusEnum;
import com.fangxuele.tool.push.logic.TaskTypeEnum;
import com.fangxuele.tool.push.util.MybatisUtil;

import java.sql.*;
import java.util.*;

/** Dashboard and channel badges read only summary metadata, never credentials or message contents. */
public record ClassicUiSnapshot(long accounts, long messages, long audiences, long tasks,
                                Map<Integer, Integer> accountsByChannel, List<RecentTask> recent) {
    public record RecentTask(int id, String title, String channel, String kind, String lastRun, String outcome) {}

    public static Map<Integer, Integer> configuredChannels() {
        return MybatisUtil.withSessionLock(() -> {
            try {
                return accountCounts(MybatisUtil.getSqlSession().getConnection());
            } catch (SQLException ex) {
                throw new IllegalStateException("无法读取渠道账号数量", ex);
            }
        });
    }

    public static ClassicUiSnapshot load() {
        return MybatisUtil.withSessionLock(() -> {
            try {
                return read(MybatisUtil.getSqlSession().getConnection());
            } catch (SQLException ex) {
                throw new IllegalStateException("无法读取本地任务摘要", ex);
            }
        });
    }

    static ClassicUiSnapshot read(Connection connection) throws SQLException {
        Map<Integer, Integer> counts = accountCounts(connection);
        long accounts = counts.values().stream().mapToLong(Integer::longValue).sum();
        long messages, audiences, tasks;
        try (Statement s = connection.createStatement();
             ResultSet r = s.executeQuery("SELECT (SELECT count(*) FROM t_msg), (SELECT count(*) FROM t_people), (SELECT count(*) FROM t_task)")) {
            if (!r.next()) throw new SQLException("missing summary");
            messages = r.getLong(1); audiences = r.getLong(2); tasks = r.getLong(3);
        }
        List<RecentTask> recent = new ArrayList<>();
        try (Statement s = connection.createStatement();
             ResultSet r = s.executeQuery("""
                    SELECT t.id, t.title, t.msg_type, t.task_period, h.start_time, h.status,
                           h.dry_run, h.total_cnt, h.success_cnt, h.fail_cnt
                    FROM t_task t LEFT JOIN t_task_his h
                      ON h.id = (SELECT hh.id FROM t_task_his hh WHERE hh.task_id=t.id
                                 ORDER BY hh.create_time DESC, hh.id DESC LIMIT 1)
                    ORDER BY COALESCE(t.modified_time,t.create_time) DESC, t.id DESC LIMIT 10
                    """)) {
            while (r.next()) {
                int status = r.getInt(6);
                boolean hasRun = !r.wasNull();
                String lastRun = !hasRun ? "—" : Objects.toString(r.getString(5), "—");
                String outcome = !hasRun ? "尚无运行记录" :
                        (r.getInt(7) == 1 ? "空跑 · " : "正式 · ") +
                        Objects.toString(TaskStatusEnum.getDescByCode(status), "状态未知") +
                        " · 成功 " + r.getInt(9) + " / 失败 " + r.getInt(10) + " / 总量 " + r.getInt(8);
                recent.add(new RecentTask(r.getInt(1), Objects.toString(r.getString(2), "未命名任务"),
                        MessageTypeEnum.getName(r.getInt(3)), Objects.toString(TaskTypeEnum.getDescByCode(r.getInt(4)), "未知"),
                        lastRun, outcome));
            }
        }
        return new ClassicUiSnapshot(accounts, messages, audiences, tasks, Map.copyOf(counts), List.copyOf(recent));
    }

    private static Map<Integer, Integer> accountCounts(Connection connection) throws SQLException {
        Map<Integer, Integer> counts = new HashMap<>();
        try (Statement s = connection.createStatement();
             ResultSet r = s.executeQuery("SELECT msg_type,count(*) FROM t_account GROUP BY msg_type")) {
            while (r.next()) counts.put(r.getInt(1), r.getInt(2));
        }
        return counts;
    }
}
