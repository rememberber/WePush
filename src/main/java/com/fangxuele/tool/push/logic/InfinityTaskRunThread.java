package com.fangxuele.tool.push.logic;

import cn.hutool.core.date.BetweenFormatter;
import cn.hutool.core.date.DateUtil;
import cn.hutool.core.io.FileUtil;
import cn.hutool.core.thread.ThreadUtil;
import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.alibaba.fastjson.JSON;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.*;
import com.fangxuele.tool.push.domain.*;
import com.fangxuele.tool.push.logic.msgsender.IMsgSender;
import com.fangxuele.tool.push.logic.msgsender.MailMsgSender;
import com.fangxuele.tool.push.logic.msgsender.MsgSenderFactory;
import com.fangxuele.tool.push.logic.msgthread.MsgInfinitySendThread;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.ui.dialog.importway.*;
import com.fangxuele.tool.push.ui.form.TaskForm;
import com.fangxuele.tool.push.util.ConsoleUtil;
import com.fangxuele.tool.push.util.HttpClientRegistry;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.SqliteUtil;
import com.fangxuele.tool.push.util.SystemUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.opencsv.CSVWriter;
import lombok.Getter;
import lombok.Setter;
import org.apache.commons.lang3.time.DateFormatUtils;

import java.awt.*;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.*;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.LongAdder;

/**
 * <pre>
 * 性能模式推送执行控制线程
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2023/8/9
 */
@Getter
@Setter
public class InfinityTaskRunThread extends Thread {

    private static final Log logger = LogFactory.get();

    private Integer taskId;
    private TaskExecutionGuard.Lease executionLease;
    private String retryFingerprint;
    public void reserve(TaskExecutionGuard.Lease lease) { this.executionLease = lease; }
    public void releaseReservation(){if(executionLease!=null) executionLease.close();}
    public LongAdder unknownRecords = new LongAdder();
    public List<String[]> sendUnknownList = Collections.synchronizedList(new ArrayList<>());


    private Integer dryRun;

    /**
     * 发送成功数
     */
    public LongAdder successRecords = new LongAdder();

    /**
     * 发送失败数
     */
    public LongAdder failRecords = new LongAdder();

    /**
     * 停止标志
     */
    public volatile boolean running = false;

    private Long startTime;

    /**
     * 结束时间
     */
    public long endTime = 0;

    private List<String[]> toSendList;

    /**
     * 总记录数
     */
    private long totalRecords;

    /**
     * 线程总数
     */
    public int threadCount;

    /**
     * 固定频率计划任务执行中
     */
    public boolean fixRateScheduling = false;

    /**
     * 发送成功的列表
     */
    public List<String[]> sendSuccessList;

    /**
     * 发送失败的列表
     */
    public List<String[]> sendFailList;


    /**
     * 线程安全队列，非阻塞，用于存放待发送的消息，多线程消费该队列
     */
    public ConcurrentLinkedQueue<String[]> toSendConcurrentLinkedQueue = new ConcurrentLinkedQueue<>();

    /**
     * 线程安全队列，非阻塞，用于存放活跃的线程名称
     */
    public ConcurrentLinkedQueue<String> activeThreadConcurrentLinkedQueue = new ConcurrentLinkedQueue<>();

    /**
     * (异步发送)已处理数
     */
    public LongAdder processedRecords = new LongAdder();

    /**
     * 线程状态Map,key:线程名称，value:true运行，false停止
     */
    public final AtomicInteger inFlightWorkers = new AtomicInteger();
    public Map<String, Boolean> threadStatusMap = new ConcurrentHashMap<>(100);

    private TTask tTask;
    private List<String[]> preparedRecipients;
    private final java.util.concurrent.ConcurrentLinkedQueue<IMsgSender> preparedSenders = new java.util.concurrent.ConcurrentLinkedQueue<>();
    public InfinityTaskRunThread(TTask task, TMsg message, List<String[]> recipients, List<IMsgSender> senders, int dryRun) {
        this(task.getId(), dryRun); this.tTask = task; this.tMsg = message; this.preparedRecipients = recipients; this.preparedSenders.addAll(senders);
    }
    public void returnSender(IMsgSender sender) { preparedSenders.offer(sender); }


    public Integer getTaskId() {
        return taskId;
    }

    public void setTaskId(Integer taskId) {
        this.taskId = taskId;
    }

    public Integer getDryRun() {
        return dryRun;
    }

    public void setDryRun(Integer dryRun) {
        this.dryRun = dryRun;
    }

    private static TTaskMapper taskMapper = MybatisUtil.getSqlSession().getMapper(TTaskMapper.class);
    private static TTaskHisMapper taskHisMapper = MybatisUtil.getSqlSession().getMapper(TTaskHisMapper.class);

    private static TPeopleDataMapper peopleDataMapper = MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class);

    private static TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);

    private TTaskHis taskHis;

    private TMsg tMsg;

    private HttpClientRegistry.MetricsSnapshot httpMetricsStart;

    private String logFilePath;

    private BufferedWriter logWriter;

    public static Map<Integer, InfinityTaskRunThread> infinityTaskRunThreadMap = new ConcurrentHashMap<>();

    /**
     * 当前目标并发线程数（可由滑动条动态调整）
     */
    private volatile int targetThreadCount;

    /**
     * 最大并发线程数
     */
    private int maxThreadCount;

    private final AtomicInteger virtualThreadSeq = new AtomicInteger();

    private static TPeopleImportConfigMapper peopleImportConfigMapper = MybatisUtil.getSqlSession().getMapper(TPeopleImportConfigMapper.class);

    public InfinityTaskRunThread(Integer taskId, Integer dryRun) {
        this.taskId = taskId;
        this.dryRun = dryRun;
    }

    @Override
    public void run() {
        TaskExecutionGuard.Lease lease = executionLease == null ? TaskExecutionGuard.tryAcquire(taskId) : executionLease;
        if (lease == null) throw new IllegalStateException("任务已运行或正在准备，本次执行已跳过");
        try (lease) {
            if (!com.fangxuele.tool.push.update.ClassicUpdateGuard.startTask()) return;
            try { runTask(); }
            catch (RuntimeException e) {
                logger.error("任务执行中断，结果待核对", e);
                if (taskHis != null && taskHis.getId() != null) {
                    taskHis.setStatus(TaskStatusEnum.INTERRUPTED_CODE);
                    taskHis.setRemark("执行中断，可能存在未确认发送结果；不会自动补发");
                    taskHis.setRetryable(0);
                    taskHis.setEndTime(SqliteUtil.nowDateForSqlite());
                    taskHisMapper.updateByPrimaryKey(taskHis);
                }
                throw e;
            } finally {
                running = false;
                if (taskHis != null && taskHis.getId() != null) infinityTaskRunThreadMap.remove(taskHis.getId(), this);
                if(logWriter != null){ try { ConsoleUtil.flushLog(logWriter); logWriter.close(); } catch(IOException e){ logger.error(e); } }
                com.fangxuele.tool.push.update.ClassicUpdateGuard.finishTask();
            }
        }
    }

    private void runTask() {
        if (preparedRecipients == null) throw new IllegalStateException("必须使用已准备的执行快照");
        // 准备推送


        try {
            String nowTime = DateUtil.now().replace(":", "_").replace(" ", "_");

            logFilePath = SystemUtil.CONFIG_HOME + "data" + File.separator +
                    "push_log" + File.separator + "task-" + taskId + "_" + nowTime + "_" + UUID.randomUUID() +
                    ".log";
            FileUtil.touch(logFilePath);
            logWriter = new BufferedWriter(new FileWriter(logFilePath));
        } catch (IOException e) {
            logger.error(e);
        }

        preparePushRun();

        running = true;

        taskHis.setStatus(TaskStatusEnum.RUNNING_CODE);
        taskHisMapper.updateByPrimaryKey(taskHis);

        ConsoleUtil.pushLog(logWriter, "推送开始……");
        ConsoleUtil.pushLog(logWriter, "推送过程中可随时拖拽下方滑动条调整线程数量，以达到最佳推送速度。");
        // 虚拟线程并发初始化

        httpMetricsStart = HttpClientRegistry.snapshotAccount(tMsg.getAccountId());

        maxThreadCount = tTask.getMaxThreadCnt();
        int initThreadCount = tTask.getThreadCnt();
        adjustThreadCount(initThreadCount);

        infinityTaskRunThreadMap.put(taskHis.getId(), this);
        // 时间监控
        timeMonitor();

        infinityTaskRunThreadMap.remove(taskHis.getId());
    }

    /**
     * 准备推送
     */
    private void preparePushRun() {

        // 初始化任务历史表
        taskHis = new TTaskHis();

        taskHis.setTaskId(tTask.getId());

        // 设置是否空跑
        taskHis.setDryRun(dryRun);

        taskHis.setTaskMode(tTask.getTaskMode());

        taskHis.setLogFilePath(logFilePath);

        // 重置推送数据
        resetLocalData();

        startTime = System.currentTimeMillis();

        // 拷贝准备的目标用户（尽快释放 ORM 行对象）
        if (preparedRecipients != null) { toSendConcurrentLinkedQueue.addAll(preparedRecipients); preparedRecipients = null; }
        else {
            List<TPeopleData> rows = peopleDataMapper.selectByPeopleId(tTask.getPeopleId());
            for (TPeopleData row : rows) toSendConcurrentLinkedQueue.add(JSON.parseObject(row.getVarData(), String[].class));
        }
        // 总记录数
        totalRecords = toSendConcurrentLinkedQueue.size();
        taskHis.setTotalCnt((int) totalRecords);

        ConsoleUtil.pushLog(logWriter, "消息总数：" + totalRecords);
        ConsoleUtil.pushLog(logWriter, "可用处理器核心：" + Runtime.getRuntime().availableProcessors());

        taskHis.setStatus(TaskStatusEnum.INIT_CODE);
        taskHis.setSuccessCnt(0);taskHis.setFailCnt(0);taskHis.setUnknownCnt(0);

        String nowDateForSqlite = SqliteUtil.nowDateForSqlite();
        taskHis.setStartTime(nowDateForSqlite);
        taskHis.setCreateTime(nowDateForSqlite);
        taskHis.setModifiedTime(nowDateForSqlite);

        taskHisMapper.insert(taskHis);

        refreshUi(() -> {
            TaskForm taskForm = TaskForm.getInstance();
            int selectedRow = taskForm.getTaskListTable().getSelectedRow();
            if (selectedRow > -1) {
                Integer selectedTaskId = (Integer) taskForm.getTaskListTable().getValueAt(selectedRow, 0);
                if (selectedTaskId.equals(taskId)) {
                    TaskForm.initTaskHisListTable(taskId);
                }
            }
        });
    }


    /**
     * 动态调整并发虚拟线程数量
     *
     * @param targetCount 目标线程数
     */
    synchronized public void adjustThreadCount(int targetCount) {
        if (!running) return;
        if (targetCount < 0) {
            targetCount = 0;
        }
        if (maxThreadCount > 0 && targetCount > maxThreadCount) {
            targetCount = maxThreadCount;
        }
        this.targetThreadCount = targetCount;

        while (activeThreadConcurrentLinkedQueue.size() < targetCount) {
            IMsgSender msgSender = preparedSenders.poll();
            if (msgSender == null) break; // never reload mutable message/account settings during a run
            String workerName = "IT-" + virtualThreadSeq.incrementAndGet();
            MsgInfinitySendThread msgInfinitySendThread = new MsgInfinitySendThread(msgSender, this, workerName);
            Thread.ofVirtual().name(workerName).start(msgInfinitySendThread);
        }
        while (activeThreadConcurrentLinkedQueue.size() > targetCount) {
            String threadName = activeThreadConcurrentLinkedQueue.poll();
            if (threadName != null) {
                threadStatusMap.put(threadName, false);
            }
        }
    }

    /**
     * 当前活跃（仍在调度中的）线程数
     */
    public int getActiveThreadCount() {
        return activeThreadConcurrentLinkedQueue.size();
    }

    private synchronized boolean canFinish() {
        boolean terminal = (!running || processedRecords.sum() >= totalRecords || (targetThreadCount > 0 && inFlightWorkers.get() == 0)) && inFlightWorkers.get() == 0;
        if (terminal) running = false; // prohibit further slider-driven workers before artifact persistence
        return terminal;
    }

    /**
     * 时间监控
     */
    private void timeMonitor() {
        // 计时
        while (true) {
            if (canFinish()) {
                endTime = System.currentTimeMillis();
                taskHis.setEndTime(SqliteUtil.nowDateForSqlite());
                taskHis.setSuccessCnt(successRecords.intValue());
                taskHis.setFailCnt(failRecords.intValue());
            taskHis.setUnknownCnt(unknownRecords.intValue());
                taskHis.setStatus(unknownRecords.sum()>0 ? TaskStatusEnum.INTERRUPTED_CODE : (processedRecords.sum() < totalRecords ? TaskStatusEnum.STOP_CODE : TaskStatusEnum.FINISH_CODE));



                if (App.trayIcon != null && SystemUtil.isWindowsOs()) {
                    App.trayIcon.displayMessage("WePush", tTask.getTitle() + " 发送完毕！", TrayIcon.MessageType.INFO);
                }

                // 保存停止前的数据
                try {
                    // 空跑控制
                    if (dryRun == 0) {
                        ConsoleUtil.pushLog(logWriter, "正在保存结果数据……");
                        savePushData();
                        ConsoleUtil.pushLog(logWriter, "结果数据保存完毕！");
                    }
                } catch (IOException e) {
                    logger.error(e); taskHis.setRetryable(0);taskHis.setStatus(TaskStatusEnum.INTERRUPTED_CODE);
                } finally {
                    ConsoleUtil.pushLog(logWriter, "推送结束！");
                }

                taskHisMapper.updateByPrimaryKey(taskHis);
                refreshUi(() -> updateTaskHisTableUi(true));
                String metrics = HttpClientRegistry.formatAccountDelta(tMsg.getAccountId(), httpMetricsStart);
                if (!metrics.isEmpty()) {
                    ConsoleUtil.pushLog(logWriter, metrics);
                }

                // 关闭logWriter
                if (logWriter != null) {
                    try {
                        ConsoleUtil.flushLog(logWriter);
                        logWriter.close();
                    } catch (IOException e) {
                        logger.error(e);
                    }
                }

                running = false;
                break;
            }

            taskHis.setSuccessCnt(successRecords.intValue());
            taskHis.setFailCnt(failRecords.intValue());
            taskHis.setUnknownCnt(unknownRecords.intValue());
            taskHisMapper.updateByPrimaryKey(taskHis);

            refreshUi(() -> updateTaskHisTableUi(false));
            ThreadUtil.safeSleep(500);
        }
    }

    private void refreshUi(Runnable action) { if (!GraphicsEnvironment.isHeadless()) UiThreadUtil.runOnUi(action); }

    /**
     * 在 EDT 上刷新任务历史表格行
     */
    private void updateTaskHisTableUi(boolean finished) {
        TaskForm taskForm = TaskForm.getInstance();
        int selectedRow = taskForm.getTaskListTable().getSelectedRow();
        if (selectedRow < 0) {
            return;
        }
        Integer selectedTaskId = (Integer) taskForm.getTaskListTable().getValueAt(selectedRow, 0);
        if (!selectedTaskId.equals(taskId)) {
            return;
        }
        int taskHisId = taskHis.getId();
        int taskHisListTableRows = taskForm.getTaskHisListTable().getRowCount();
        int taskHisListTableRow = -1;
        for (int i = 0; i < taskHisListTableRows; i++) {
            int taskHisIdInTable = (int) taskForm.getTaskHisListTable().getValueAt(i, 0);
            if (taskHisId == taskHisIdInTable) {
                taskHisListTableRow = i;
                break;
            }
        }
        if (taskHisListTableRow == -1) {
            return;
        }
        taskForm.getTaskHisListTable().getModel().setValueAt(taskHis.getSuccessCnt(), taskHisListTableRow, 5);
        taskForm.getTaskHisListTable().getModel().setValueAt(taskHis.getFailCnt(), taskHisListTableRow, 6);
        taskForm.getTaskHisListTable().getModel().setValueAt(TaskStatusEnum.getDescByCode(taskHis.getStatus()), taskHisListTableRow, 7);
        taskForm.getTaskHisListTable().getModel().setValueAt(taskHis.getUnknownCnt(), taskHisListTableRow, 8);
        taskForm.getTaskHisListTable().getModel().setValueAt(taskHis.getRetryable(), taskHisListTableRow, 9);
        if (finished) {
            taskForm.getTaskHisListTable().getModel().setValueAt(taskHis.getEndTime(), taskHisListTableRow, 3);
        }
    }

    /**
     * 成功数+1
     */
    public void increaseSuccess() {
        successRecords.add(1);
    }

    /**
     * 失败数+1
     */
    public void increaseFail() {
        failRecords.add(1);
    }

    /**
     * 已处理数+1
     */
    public void increaseProcessed() {
        processedRecords.add(1);
    }

    private void savePushData() throws IOException {
        if (!toSendConcurrentLinkedQueue.isEmpty()) {
            toSendList = new ArrayList<>(toSendConcurrentLinkedQueue);
        }

        File pushHisDir = new File(SystemUtil.CONFIG_HOME + "data" + File.separator + "push_his");
        if (!pushHisDir.exists()) {
            boolean mkdirs = pushHisDir.mkdirs();
        }

        String taskName = "task-"+taskId+"-run-"+taskHis.getId();
        String nowTime = DateUtil.now().replace(":", "_").replace(" ", "_");
        CSVWriter writer;
        int msgType = tTask.getMsgType();

        List<File> fileList = new ArrayList<>();
        // 保存已发送
        if (sendSuccessList.size() > 0) {
            File sendSuccessFile = new File(SystemUtil.CONFIG_HOME + "data" +
                    File.separator + "push_his" + File.separator + MessageTypeEnum.getName(msgType) + "-" + taskName +
                    "-发送成功-" + nowTime + ".csv");
            FileUtil.touch(sendSuccessFile);
            writer = new CSVWriter(new FileWriter(sendSuccessFile));

            for (String[] str : sendSuccessList) {
                writer.writeNext(str);
            }
            writer.close();

            taskHis.setSuccessFilePath(sendSuccessFile.getAbsolutePath());
            fileList.add(sendSuccessFile);
            // 保存累计推送总数
            App.config.setPushTotal(App.config.getPushTotal() + sendSuccessList.size());
            App.config.save();
        }

        boolean httpSaveResult = msgType == MessageTypeEnum.HTTP_CODE && Objects.equals(tTask.getSaveResult(),1);
        // Only queued rows were never attempted; workers already removed attempted rows.
        if (!sendUnknownList.isEmpty()) {
            File unknownFile = new File(pushHisDir, taskName + "-结果待核对-" + nowTime + ".csv");
            try (CSVWriter unknownWriter = new CSVWriter(new FileWriter(unknownFile))) { for (String[] row : sendUnknownList) unknownWriter.writeNext(row); }
            taskHis.setUnknownFilePath(unknownFile.getAbsolutePath());
        }
        taskHis.setRetryable(0);

        if (toSendList.size() > 0) {
            File unSendFile = new File(SystemUtil.CONFIG_HOME + "data" + File.separator +
                    "push_his" + File.separator + MessageTypeEnum.getName(msgType) + "-" + taskName + "-未发送-" + nowTime +
                    ".csv");
            FileUtil.touch(unSendFile);
            writer = new CSVWriter(new FileWriter(unSendFile));
            for (String[] str : toSendList) {
                writer.writeNext(str);
            }
            writer.close();

            taskHis.setNoSendFilePath(unSendFile.getAbsolutePath());
            fileList.add(unSendFile);
        }

        // 保存发送失败
        if (sendFailList.size() > 0) {
            File failSendFile = new File(SystemUtil.CONFIG_HOME + "data" + File.separator +
                    "push_his" + File.separator + MessageTypeEnum.getName(msgType) + "-" + taskName + "-发送失败-" + nowTime + ".csv");
            FileUtil.touch(failSendFile);
            writer = new CSVWriter(new FileWriter(failSendFile));
            for (String[] str : sendFailList) {
                writer.writeNext(str);
            }
            writer.close();

            taskHis.setFailFilePath(failSendFile.getAbsolutePath());
            if(retryFingerprint!=null) { taskHis.setRemark("retry:"+retryFingerprint+":"+TaskRetry.digest(failSendFile.toPath())); taskHis.setRetryable(1); }
            fileList.add(failSendFile);
        }

        // 发送推送结果邮件
        if (Objects.equals(tTask.getResultAlert(),1)) {
            ConsoleUtil.pushLog(logWriter, "发送推送结果邮件开始");
            String mailResultTo = tTask.getAlertEmails().replace("；", ";").replace(" ", "");
            String[] mailTos = mailResultTo.split(";");
            ArrayList<String> mailToList = new ArrayList<>(Arrays.asList(mailTos));

            MailMsgSender mailMsgSender = new MailMsgSender();
            String title = "WePush推送结果：【" + taskName
                    + "】" + sendSuccessList.size() + "成功；" + sendFailList.size() + "失败；"
                    + toSendList.size() + "未发送";
            StringBuilder contentBuilder = new StringBuilder();
            contentBuilder.append("<h2>WePush推送结果</h2>");
            contentBuilder.append("<p>消息类型：").append(MessageTypeEnum.getName(tTask.getMsgType())).append("</p>");
            contentBuilder.append("<p>消息名称：").append(taskName).append("</p>");
            contentBuilder.append("<br/>");

            contentBuilder.append("<p style='color:green'><strong>成功数：").append(sendSuccessList.size()).append("</strong></p>");
            contentBuilder.append("<p style='color:red'><strong>失败数：").append(sendFailList.size()).append("</strong></p>");
            contentBuilder.append("<p>结果待核对（不要重发）：").append(sendUnknownList.size()).append("</p>");
            contentBuilder.append("<p>未推送数：").append(toSendList.size()).append("</p>");
            contentBuilder.append("<br/>");

            contentBuilder.append("<p>开始时间：").append(DateFormatUtils.format(new Date(startTime), "yyyy-MM-dd HH:mm:ss")).append("</p>");
            contentBuilder.append("<p>完毕时间：").append(DateFormatUtils.format(new Date(endTime), "yyyy-MM-dd HH:mm:ss")).append("</p>");
            contentBuilder.append("<p>总耗时：").append(DateUtil.formatBetween(endTime - startTime, BetweenFormatter.Level.SECOND)).append("</p>");
            contentBuilder.append("<br/>");

            contentBuilder.append("<p>详情请查看附件</p>");

            contentBuilder.append("<br/>");
            contentBuilder.append("<hr/>");
            contentBuilder.append("<p>来自WePush，一款专注于批量推送的小而美的工具</p>");
            contentBuilder.append("<img alt=\"WePush\" src=\"" + UiConsts.INTRODUCE_QRCODE_URL + "\">");

            File[] files = new File[fileList.size()];
            fileList.toArray(files);
            mailMsgSender.sendPushResultMail(mailToList, title, contentBuilder.toString(), files);
            ConsoleUtil.pushLog(logWriter, "发送推送结果邮件结束");
        }
    }

    void resetLocalData() {
        running = false;
        processedRecords.reset();
        successRecords.reset();
        failRecords.reset();
        threadCount = 0;
        toSendList = Collections.synchronizedList(new ArrayList<>());
        toSendConcurrentLinkedQueue = new ConcurrentLinkedQueue<>();
        activeThreadConcurrentLinkedQueue = new ConcurrentLinkedQueue<>();
        threadStatusMap = new ConcurrentHashMap<>(100);
        sendSuccessList = Collections.synchronizedList(new ArrayList<>());
        sendFailList = Collections.synchronizedList(new ArrayList<>());
        startTime = 0L;
        endTime = 0;
        httpMetricsStart = null;
    }
}
