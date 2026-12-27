package com.fangxuele.tool.push.update;

/** Serializes restart handoff with task execution, including scheduled and AI tasks. */
public final class ClassicUpdateGuard {
    private static int active;
    private static boolean updating;
    private ClassicUpdateGuard() {}
    public static synchronized boolean startTask() { if (updating) return false; active++; return true; }
    public static synchronized void finishTask() { if (active <= 0) throw new IllegalStateException("Task guard imbalance"); active--; }
    public static synchronized boolean beginUpdate() { if (updating || active != 0) return false; updating = true; return true; }
    public static synchronized void cancelUpdate() { updating = false; }
    public static synchronized boolean isUpdating() { return updating; }
}
