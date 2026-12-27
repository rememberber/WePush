package com.fangxuele.tool.push.ui.listener;

import cn.hutool.core.thread.ThreadUtil;
import cn.hutool.cron.Scheduler;
import cn.hutool.cron.task.Task;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TTaskHisMapper;
import com.fangxuele.tool.push.dao.TTaskMapper;
import com.fangxuele.tool.push.domain.TTask;
import com.fangxuele.tool.push.domain.TTaskHis;
import com.fangxuele.tool.push.logic.InfinityTaskRunThread;
import com.fangxuele.tool.push.logic.TaskModeEnum;
import com.fangxuele.tool.push.logic.TaskRunThread;
import com.fangxuele.tool.push.logic.TaskTypeEnum;
import com.fangxuele.tool.push.logic.*;
import com.fangxuele.tool.push.util.SqliteUtil;
import com.fangxuele.tool.push.util.SystemUtil;
import java.nio.file.*;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.UUID;
import com.fangxuele.tool.push.ui.dialog.InfinityTaskHisDetailDialog;
import com.fangxuele.tool.push.ui.dialog.NewTaskDialog;
import com.fangxuele.tool.push.ui.dialog.TaskHisDetailDialog;
import com.fangxuele.tool.push.ui.form.TaskForm;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import org.apache.commons.lang3.StringUtils;

import javax.swing.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * <pre>
 * 推送任务相关事件监听
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2021/5/21.
 */
public class TaskListener {

    private static TTaskMapper taskMapper = MybatisUtil.getSqlSession().getMapper(TTaskMapper.class);
    private static TTaskHisMapper taskHisMapper = MybatisUtil.getSqlSession().getMapper(TTaskHisMapper.class);

    public static Map<Integer, Scheduler> scheduledTaskMap = new ConcurrentHashMap<>(16);
    private static final Map<Integer,UUID> generations=new ConcurrentHashMap<>();
    private static final Map<Integer,Long> lastOccurrence=new ConcurrentHashMap<>();
    private static final AtomicBoolean started=new AtomicBoolean();

    public static void addListeners() {
        TaskForm taskForm = TaskForm.getInstance();

        taskForm.getNewTaskButton().addActionListener(e -> {
            NewTaskDialog dialog = new NewTaskDialog();
            dialog.pack();
            dialog.setVisible(true);
        });

        taskForm.getModifyButton().addActionListener(e -> {
            int selectedRow = taskForm.getTaskListTable().getSelectedRow();
            if (selectedRow < 0) {
                JOptionPane.showMessageDialog(taskForm.getMainPanel(), "请先选择要修改的任务！", "提示",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            Integer taskId = (Integer) taskForm.getTaskListTable().getValueAt(selectedRow, 0);
            TTask tTask = taskMapper.selectByPrimaryKey(taskId);

            NewTaskDialog dialog = new NewTaskDialog(tTask);
            dialog.pack();
            dialog.setVisible(true);
        });

        taskForm.getTaskHisDetailButton().addActionListener(e -> {
            int selectedRow = taskForm.getTaskHisListTable().getSelectedRow();
            if (selectedRow < 0) {
                JOptionPane.showMessageDialog(taskForm.getMainPanel(), "请先选择要查看的任务记录！", "提示",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            Integer taskHisId = (Integer) taskForm.getTaskHisListTable().getValueAt(selectedRow, 0);
            TTaskHis tTaskHis = taskHisMapper.selectByPrimaryKey(taskHisId);
            if (TaskModeEnum.FIX_THREAD_TASK_CODE == tTaskHis.getTaskMode()) {
                TaskRunThread taskRunThread = TaskRunThread.taskRunThreadMap.get(taskHisId);

                TaskHisDetailDialog dialog = new TaskHisDetailDialog(taskRunThread, taskHisId);
                dialog.pack();
                dialog.setVisible(true);
            } else if (TaskModeEnum.INFINITY_TASK_CODE == tTaskHis.getTaskMode()) {
                InfinityTaskRunThread infinityTaskRunThread = InfinityTaskRunThread.infinityTaskRunThreadMap.get(taskHisId);

                InfinityTaskHisDetailDialog dialog = new InfinityTaskHisDetailDialog(infinityTaskRunThread, taskHisId);
                dialog.pack();
                dialog.setVisible(true);
            }
        });

        taskForm.getStartButton().addActionListener(e -> confirmRun(false, null));
        taskForm.getStartDryRunButton().addActionListener(e -> confirmRun(true, null));
        taskForm.getCopyTaskButton().addActionListener(e -> copyTask());
        taskForm.getToggleScheduleButton().addActionListener(e -> toggleSchedule());
        taskForm.getRetryFailedButton().addActionListener(e -> {
            Integer historyId=selectedHistory();
            if(historyId==null){show("请先选择要重试的历史记录");return;}
            confirmRun(false, historyId);
        });

        taskForm.getStopButton().addActionListener(e -> {
            int selectedRow = taskForm.getTaskHisListTable().getSelectedRow();
            if (selectedRow < 0) {
                JOptionPane.showMessageDialog(taskForm.getMainPanel(), "请先选择要停止的任务记录！", "提示",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            Integer taskHisId = (Integer) taskForm.getTaskHisListTable().getValueAt(selectedRow, 0);

            TTaskHis tTaskHis = taskHisMapper.selectByPrimaryKey(taskHisId);

            if (tTaskHis.getTaskMode() == TaskModeEnum.FIX_THREAD_TASK_CODE) {
                TaskRunThread taskRunThread = TaskRunThread.taskRunThreadMap.get(taskHisId);
                if (taskRunThread != null && taskRunThread.isRunning()) {
                    int isStop = JOptionPane.showConfirmDialog(App.mainFrame,
                            "确定停止当前的推送吗？", "确认停止？",
                            JOptionPane.YES_NO_OPTION);
                    if (isStop == JOptionPane.YES_OPTION) {
                        taskRunThread.running = false;
                    }
                }
            } else if (tTaskHis.getTaskMode() == TaskModeEnum.INFINITY_TASK_CODE) {
                InfinityTaskRunThread infinityTaskRunThread = InfinityTaskRunThread.infinityTaskRunThreadMap.get(taskHisId);
                if (infinityTaskRunThread != null && infinityTaskRunThread.isRunning()) {
                    int isStop = JOptionPane.showConfirmDialog(App.mainFrame,
                            "确定停止当前的推送吗？", "确认停止？",
                            JOptionPane.YES_NO_OPTION);
                    if (isStop == JOptionPane.YES_OPTION) {
                        infinityTaskRunThread.running = false;
                    }
                }
            }
        });

        taskForm.getHisDeleteButton().addActionListener(e -> {
            int selectedRow = taskForm.getTaskHisListTable().getSelectedRow();
            if (selectedRow < 0) {
                JOptionPane.showMessageDialog(taskForm.getMainPanel(), "请先选择要删除的任务记录！", "提示",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            Integer taskHisId = (Integer) taskForm.getTaskHisListTable().getValueAt(selectedRow, 0);
            int selectedTaskRow = taskForm.getTaskListTable().getSelectedRow();
            Integer selectedTaskId = selectedTaskRow >= 0
                    ? (Integer) taskForm.getTaskListTable().getValueAt(selectedTaskRow, 0) : null;

            int isDelete = JOptionPane.showConfirmDialog(App.mainFrame,
                    "确定删除当前的任务记录吗？", "确认删除？",
                    JOptionPane.YES_NO_OPTION);
            if (isDelete != JOptionPane.YES_OPTION) {
                return;
            }

            UiThreadUtil.runOffUi(() -> {
                TTaskHis tTaskHis = taskHisMapper.selectByPrimaryKey(taskHisId);
                if(tTaskHis==null) return;
                TaskExecutionGuard.Lease lease=TaskExecutionGuard.tryAcquire(tTaskHis.getTaskId());
                if(lease==null) {UiThreadUtil.runOnUi(()->show("任务正在运行，不能删除历史"));return;}
                try(lease){deleteTaskHisFiles(tTaskHis);taskHisMapper.deleteByPrimaryKey(taskHisId);}
                if (selectedTaskId != null) {
                    UiThreadUtil.runOnUi(() -> TaskForm.initTaskHisListTable(selectedTaskId));
                }
            });
        });

        taskForm.getDeleteButton().addActionListener(e -> {
            int selectedRow = taskForm.getTaskListTable().getSelectedRow();
            if (selectedRow < 0) {
                JOptionPane.showMessageDialog(taskForm.getMainPanel(), "请先选择要删除的任务！", "提示",
                        JOptionPane.INFORMATION_MESSAGE);
                return;
            }

            Integer taskId = (Integer) taskForm.getTaskListTable().getValueAt(selectedRow, 0);

            int isDelete = JOptionPane.showConfirmDialog(App.mainFrame,
                    "确定删除当前的任务吗？", "确认删除？",
                    JOptionPane.YES_NO_OPTION);
            if (isDelete != JOptionPane.YES_OPTION) {
                return;
            }

            UiThreadUtil.runOffUi(() -> {
                TaskExecutionGuard.Lease lease=TaskExecutionGuard.tryAcquire(taskId);
                if(lease==null){UiThreadUtil.runOnUi(()->show("任务正在运行，不能删除"));return;}
                try(lease){
                    stopSchedule(taskId);
                    taskHisMapper.selectByTaskId(taskId).forEach(tTaskHis -> {
                        deleteTaskHisFiles(tTaskHis);taskHisMapper.deleteByPrimaryKey(tTaskHis.getId());
                    });
                taskMapper.deleteByPrimaryKey(taskId);
                }
                UiThreadUtil.runOnUi(TaskForm::initTaskListTable);
            });
        });
    }

    private static void deleteTaskHisFiles(TTaskHis tTaskHis) {
        if (tTaskHis == null) {
            return;
        }
        deleteFileQuietly(tTaskHis.getSuccessFilePath());
        deleteFileQuietly(tTaskHis.getFailFilePath());
        deleteFileQuietly(tTaskHis.getNoSendFilePath());
        deleteFileQuietly(tTaskHis.getUnknownFilePath());
        deleteFileQuietly(tTaskHis.getLogFilePath());
    }

    private static void deleteFileQuietly(String path) {
        if (StringUtils.isBlank(path)) {
            return;
        }
        try {
            Path file=Path.of(path); if(Files.isSymbolicLink(file)||!Files.isRegularFile(file))return;
            Path parent=file.toRealPath().getParent();Path data=Path.of(SystemUtil.CONFIG_HOME,"data").toRealPath();
            if(parent.equals(data.resolve("push_log"))||parent.equals(data.resolve("push_his")))Files.deleteIfExists(file);
        }catch(Exception ignored){ }
    }


    private static Integer selectedTask(){JTable t=TaskForm.getInstance().getTaskListTable();int row=t.getSelectedRow();return row<0?null:(Integer)t.getValueAt(row,0);}
    private static Integer selectedHistory(){JTable t=TaskForm.getInstance().getTaskHisListTable();int row=t.getSelectedRow();return row<0?null:(Integer)t.getValueAt(row,0);}
    private static void show(String message){JOptionPane.showMessageDialog(TaskForm.getInstance().getMainPanel(),message,"任务",JOptionPane.INFORMATION_MESSAGE);}
    private static void confirmRun(boolean dryRun,Integer retryHistory){
        Integer id=selectedTask();if(id==null){show("请先选择要执行的任务");return;}
        if(TaskExecutionGuard.isActive(id)){show("任务正在运行或准备中，不能重复执行");return;}
        UiThreadUtil.runOffUi(()->{
            try{
                TaskPreparation.Snapshot snapshot=TaskPreparation.snapshot(id);
                List<String[]> subset=null;
                if(retryHistory!=null){TTaskHis history=taskHisMapper.selectByPrimaryKey(retryHistory);if(history==null||!Objects.equals(history.getTaskId(),id))throw new IllegalStateException("请选择此任务的历史记录");subset=TaskRetry.verifiedRows(history,snapshot);}
                final List<String[]> rows=subset;
                UiThreadUtil.runOnUi(()->{
                    String title=dryRun?"确认空跑测试（不真实发送）":"确认真实发送（可能产生费用）";
                    String risk=dryRun?"空跑仅模拟发送与模板处理，不保证渠道实际可达；不会发送真实消息。":"即将真实发送，可能产生费用、发送不可撤回。结果待核对的记录不会被自动重试。建议先空跑。";
                    String text=snapshot.preview()+"\n\n"+risk+(rows==null?"":"\n仅重试已核验的明确失败记录："+rows.size()+"条。不得重复提交，原记录将标记为已重试。");
                    if(JOptionPane.showConfirmDialog(TaskForm.getInstance().getMainPanel(),text,title,JOptionPane.YES_NO_OPTION,dryRun?JOptionPane.INFORMATION_MESSAGE:JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;
                    UiThreadUtil.runOffUi(()->{
                        try{
                            Thread runner=TaskPreparation.prepare(id,snapshot.fingerprint(),dryRun,rows);
                            if(retryHistory!=null){TTaskHis his=taskHisMapper.selectByPrimaryKey(retryHistory);if(his==null||!Objects.equals(his.getRetryable(),1)){release(runner);throw new IllegalStateException("该失败记录已经重试或删除");}his.setRetryable(0);taskHisMapper.updateByPrimaryKey(his);}
                            runner.start();
                        }catch(Exception e){UiThreadUtil.runOnUi(()->show("未开始发送："+e.getMessage()));}
                    });
                });
            }catch(Exception e){UiThreadUtil.runOnUi(()->show("无法准备任务："+e.getMessage()));}
        });
    }
    private static void release(Thread runner){if(runner instanceof TaskRunThread r)r.releaseReservation();else if(runner instanceof InfinityTaskRunThread r)r.releaseReservation();}
    private static void copyTask(){Integer id=selectedTask();if(id==null){show("请先选择要复制的任务");return;}UiThreadUtil.runOffUi(()->{TTask task=taskMapper.selectByPrimaryKey(id);if(task==null)return;task.setId(null);task.setTitle(task.getTitle()+" - 副本 "+UUID.randomUUID().toString().substring(0,6));task.setScheduleEnabled(0);task.setCreateTime(SqliteUtil.nowDateForSqlite());task.setModifiedTime(task.getCreateTime());taskMapper.insert(task);UiThreadUtil.runOnUi(TaskForm::initTaskListTable);});}
    private static void toggleSchedule(){Integer id=selectedTask();if(id==null){show("请先选择定时任务");return;}UiThreadUtil.runOffUi(()->{
        TTask task=taskMapper.selectByPrimaryKey(id);if(task==null||!Objects.equals(task.getTaskPeriod(),TaskTypeEnum.SCHEDULE_TASK_CODE)){UiThreadUtil.runOnUi(()->show("仅定时任务支持启用/暂停"));return;}
        boolean enable=!Objects.equals(task.getScheduleEnabled(),1);
        String preview;try{preview=enable?TaskPreparation.snapshot(id).preview():"";}catch(RuntimeException failure){UiThreadUtil.runOnUi(()->show("不能启用计划："+failure.getMessage()));return;}
        UiThreadUtil.runOnUi(()->{String text=enable?preview+"\n\n"+"启用后按本机时区自动真实发送。错过的时点和重叠执行会跳过，不补发。每次执行取届时已保存的配置及人群；若设置了重导入，则使用届时成功刷新的人群。\n规则："+task.getCron()+"\n是否启用？":"暂停未来的计划发送？已开始的推送不会被强制中止。";if(JOptionPane.showConfirmDialog(TaskForm.getInstance().getMainPanel(),text,enable?"启用定时发送":"暂停定时发送",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE)!=JOptionPane.YES_OPTION)return;
            UiThreadUtil.runOffUi(()->{try{TTask current=taskMapper.selectByPrimaryKey(id);if(current==null||!Objects.equals(current.getModifiedTime(),task.getModifiedTime())||!Objects.equals(current.getCron(),task.getCron()))throw new IllegalStateException("任务已变化，请重新核对");if(enable){new cn.hutool.cron.pattern.CronPattern(current.getCron());if(Objects.equals(current.getPeriodType(),PeriodTypeEnum.RUN_AT_THIS_TIME_TASK_CODE)&&!isFuture(current.getPeriodTime()))throw new IllegalStateException("此一次性计划已过期，请调整时间后启用");}current.setScheduleEnabled(enable?1:0);current.setModifiedTime(SqliteUtil.nowDateForSqlite());taskMapper.updateByPrimaryKey(current);refreshSchedule(current);UiThreadUtil.runOnUi(TaskForm::initTaskListTable);}catch(Exception e){UiThreadUtil.runOnUi(()->show("未修改计划："+e.getMessage()));}});
        });
    });}
    private static boolean isFuture(String value){try{return java.time.LocalDateTime.parse(value,java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")).isAfter(java.time.LocalDateTime.now());}catch(Exception e){return false;}}
    public static synchronized void stopSchedule(int id){generations.remove(id);Scheduler old=scheduledTaskMap.remove(id);if(old!=null&&old.isStarted())old.stop();}
    public static synchronized void refreshSchedule(TTask task){
        int id=task.getId();stopSchedule(id);
        if(!Objects.equals(task.getScheduleEnabled(),1)||!Objects.equals(task.getTaskPeriod(),TaskTypeEnum.SCHEDULE_TASK_CODE)||StringUtils.isBlank(task.getCron()))return;
        if(Objects.equals(task.getPeriodType(),PeriodTypeEnum.RUN_AT_THIS_TIME_TASK_CODE)&&!isFuture(task.getPeriodTime()))return;
        UUID generation=UUID.randomUUID();generations.put(id,generation);
        Scheduler scheduler=new Scheduler();scheduler.setMatchSecond(true);
        scheduler.schedule(task.getCron(),(Task)()->{
            if(!generation.equals(generations.get(id)))return;
            long slot=System.currentTimeMillis()/1000L;java.util.concurrent.atomic.AtomicBoolean fresh=new java.util.concurrent.atomic.AtomicBoolean();lastOccurrence.compute(id,(key,previous)->{if(previous==null||slot>previous){fresh.set(true);return slot;}return previous;});if(!fresh.get())return;
            if(TaskExecutionGuard.isActive(id))return; // skip overlap, never queue/catch up
            try{
                Thread runner=TaskPreparation.prepareScheduled(id);if(runner==null)return;
                if(!generation.equals(generations.get(id))){release(runner);return;}
                if(Objects.equals(task.getPeriodType(),PeriodTypeEnum.RUN_AT_THIS_TIME_TASK_CODE)){
                    TTask current=taskMapper.selectByPrimaryKey(id);if(current!=null){current.setScheduleEnabled(0);taskMapper.updateByPrimaryKey(current);}
                    generations.remove(id); // do not stop own scheduler thread synchronously
                }
                runner.start();
            }catch(Exception e){TTaskHis history=new TTaskHis();history.setTaskId(id);history.setTaskMode(task.getTaskMode());history.setDryRun(0);history.setStatus(TaskStatusEnum.FAILED_CODE);history.setRemark("计划准备或人群刷新失败，未发送");history.setTotalCnt(0);history.setSuccessCnt(0);history.setFailCnt(0);history.setStartTime(SqliteUtil.nowDateForSqlite());history.setEndTime(history.getStartTime());history.setCreateTime(history.getStartTime());history.setModifiedTime(history.getStartTime());taskHisMapper.insert(history);}
        });
        scheduledTaskMap.put(id,scheduler);scheduler.start();
    }
    /** Once per process: mark interrupted histories; due times while offline are not replayed. */
    public static void addAllScheduledTask(){if(!started.compareAndSet(false,true))return;taskHisMapper.recoverInterrupted();for(TTask task:taskMapper.selectAll()){try{refreshSchedule(task);}catch(RuntimeException e){cn.hutool.log.LogFactory.get().warn("无效定时规则，已跳过任务 {}",task.getId());}}}
}
