package com.fangxuele.tool.push.logic;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** The same job cannot run manually, on schedule, or via AI at the same time. */
public final class TaskExecutionGuard {
    private static final ConcurrentHashMap<Integer, Lease> ACTIVE = new ConcurrentHashMap<>();
    private TaskExecutionGuard() { }
    public static Lease tryAcquire(Integer id) {
        if (id == null || !com.fangxuele.tool.push.update.ClassicUpdateGuard.startTask()) return null;
        Lease lease = new Lease(id);
        if (ACTIVE.putIfAbsent(id, lease) == null) return lease;
        com.fangxuele.tool.push.update.ClassicUpdateGuard.finishTask();
        return null;
    }
    public static boolean hasActive() { return !ACTIVE.isEmpty(); }
    public static boolean isActive(Integer id) { return id != null && ACTIVE.containsKey(id); }
    public static final class Lease implements AutoCloseable {
        private final int id;
        private final AtomicBoolean closed = new AtomicBoolean();
        private Lease(int id) { this.id = id; }
        @Override public void close() { if (closed.compareAndSet(false,true)) { ACTIVE.remove(id,this); com.fangxuele.tool.push.update.ClassicUpdateGuard.finishTask(); } }
    }
}
