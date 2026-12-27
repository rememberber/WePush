package com.fangxuele.tool.push.ui.form;

import cn.hutool.core.io.FileUtil;
import cn.hutool.cron.pattern.CronPattern;
import cn.hutool.cron.pattern.CronPatternUtil;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.*;
import com.fangxuele.tool.push.domain.TTask;
import com.fangxuele.tool.push.domain.TTaskHis;
import com.fangxuele.tool.push.logic.*;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.domain.TPeople;
import com.fangxuele.tool.push.util.JTableUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.fangxuele.tool.push.util.UndoUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import lombok.Getter;
import org.apache.commons.compress.utils.Lists;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.apache.commons.lang3.time.DateUtils;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import javax.swing.table.DefaultTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import javax.swing.text.StyleContext;
import java.awt.*;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * <pre>
 * 推送任务
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">Zhou Bo</a>
 * @since 2021/5/14.
 */
@Getter
public class TaskForm {
    private JPanel mainPanel;
    private JTable taskListTable;
    private JButton newTaskButton;
    private JScrollPane taskListScrollPane;
    private JButton deleteButton;
    private JButton modifyButton;
    private JButton startDryRunButton;
    private JButton startButton;
    private final JButton copyTaskButton=new JButton("复制任务");
    private final JButton toggleScheduleButton=new JButton("启用/暂停");
    private final JButton retryFailedButton=new JButton("重试明确失败");
    private JTable taskHisListTable;
    private JButton stopButton;
    private JButton hisDeleteButton;
    private JButton taskHisDetailButton;
    private JLabel jvmMemoryLabel;
    private JLabel availableProcessorLabel;
    private JLabel scheduleDetailLabel;
    private JPanel pushUpPanel;
    private JLabel taskTitle;
    private JSplitPane mainSplitPane;
    private JLabel msgTypeLabel;
    private JLabel msgNameLabel;
    private JLabel peopleNameLabel;
    private JLabel schedulePlanDetailLabel;
    private JLabel plan1Label;
    private JLabel plan2Label;
    private JLabel plan3Label;
    private JLabel plan4Label;
    private JLabel plan5Label;
    private JLabel planToContinueLabel;
    private JLabel modeLabel;
    private JLabel threadCntLabel;

    private static TaskForm taskForm;

    private static TTaskMapper taskMapper = MybatisUtil.getSqlSession().getMapper(TTaskMapper.class);
    private static TTaskHisMapper taskHisMapper = MybatisUtil.getSqlSession().getMapper(TTaskHisMapper.class);
    private static TTaskExtMapper taskExtMapper = MybatisUtil.getSqlSession().getMapper(TTaskExtMapper.class);
    private static TPeopleMapper peopleMapper = MybatisUtil.getSqlSession().getMapper(TPeopleMapper.class);

    private static TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);

    private static final AtomicInteger taskListLoadSeq = new AtomicInteger(0);

    private static final AtomicInteger taskHisListLoadSeq = new AtomicInteger(0);
    private static final String[] HISTORY_HEADERS={"id","模式","开始时间","结束时间","总量","受理/模拟","明确失败","状态","待核对","retryable"};
    private boolean refreshingSelection;
    private boolean selectedSchedule;
    private final JLabel resourceSummary = new JLabel("资源：--");

    /** Empty states never create a fake selectable data row. */
    private static class TaskTable extends JTable {
        private final String emptyText;
        TaskTable(String emptyText){this.emptyText=emptyText;setFillsViewportHeight(true);setSelectionMode(ListSelectionModel.SINGLE_SELECTION);}
        @Override protected void paintComponent(Graphics g){
            super.paintComponent(g);if(getRowCount()!=0)return;
            Graphics2D copy=(Graphics2D)g.create();try{
                Color color=UIManager.getColor("Label.foreground");copy.setColor(color==null?getForeground():color);
                FontMetrics metrics=copy.getFontMetrics();int y=Math.max(metrics.getHeight()+12,Math.min(getHeight()/2,100));
                Rectangle visible=getVisibleRect();copy.drawString(emptyText,visible.x+Math.max(12,(visible.width-metrics.stringWidth(emptyText))/2),visible.y+y);
            }finally{copy.dispose();}
        }
        @Override public String getToolTipText(java.awt.event.MouseEvent event){int row=rowAtPoint(event.getPoint()),col=columnAtPoint(event.getPoint());return row>=0&&col>=0?java.util.Objects.toString(getValueAt(row,col),""):getRowCount()==0?emptyText:null;}
    }
    private static void setLabelText(JLabel label,String text){label.setText(text);label.setToolTipText(text);}
    private static void fitColumn(JTable table,int modelIndex,int preferred,int minimum){
        int index=table.convertColumnIndexToView(modelIndex);if(index<0)return;
        TableColumn c=table.getColumnModel().getColumn(index);c.setMinWidth(minimum);c.setPreferredWidth(preferred);
    }
    private static void configureTaskColumns(JTable table){
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);JTableUtil.hideColumn(table,0);
        fitColumn(table,1,160,100);fitColumn(table,2,95,80);fitColumn(table,3,155,90);fitColumn(table,4,150,95);fitColumn(table,5,125,85);
    }
    private static void configureHistoryColumns(JTable table){
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);JTableUtil.hideColumn(table,0);JTableUtil.hideColumn(table,9);
        // Keep status and unknown results visible before times, which are fully available via horizontal scroll.
        int[] order={0,1,7,8,4,5,6,2,3,9};
        for(int i=0;i<order.length;i++){int view=table.convertColumnIndexToView(order[i]);if(view!=i)table.getColumnModel().moveColumn(view,i);}
        fitColumn(table,1,78,65);fitColumn(table,7,122,90);fitColumn(table,8,72,65);fitColumn(table,4,64,58);
        fitColumn(table,5,100,88);fitColumn(table,6,88,78);fitColumn(table,2,166,150);fitColumn(table,3,166,150);
    }
    private static DefaultTableModel tableModel(String[] headers){return new DefaultTableModel(null,headers){@Override public boolean isCellEditable(int row,int col){return false;}};}
    private void updateActionState(){
        int selected=taskListTable.getSelectedRow();Integer id=selected<0?null:(Integer)taskListTable.getValueAt(selected,0);
        boolean active=id!=null && TaskExecutionGuard.isActive(id);
        newTaskButton.setEnabled(true);copyTaskButton.setEnabled(id!=null);modifyButton.setEnabled(id!=null&&!active);
        deleteButton.setEnabled(id!=null&&!active);startDryRunButton.setEnabled(id!=null&&!active);startButton.setEnabled(id!=null&&!active);toggleScheduleButton.setEnabled(id!=null&&selectedSchedule);
        int his=taskHisListTable.getSelectedRow();Integer historyId=his<0?null:(Integer)taskHisListTable.getValueAt(his,0);
        boolean running=historyId!=null&&(TaskRunThread.taskRunThreadMap.containsKey(historyId)||InfinityTaskRunThread.infinityTaskRunThreadMap.containsKey(historyId));
        taskHisDetailButton.setEnabled(historyId!=null);stopButton.setEnabled(running);hisDeleteButton.setEnabled(historyId!=null&&!active);
        retryFailedButton.setEnabled(historyId!=null&&!active&&taskHisListTable.getModel().getColumnCount()>9&&java.util.Objects.equals(taskHisListTable.getModel().getValueAt(taskHisListTable.convertRowIndexToModel(his),9),1));
    }
    private static void clearSelectionDetails(){
        taskForm.selectedSchedule=false;
        setLabelText(taskForm.taskTitle,"请选择任务");
        for(JLabel label:new JLabel[]{taskForm.msgTypeLabel,taskForm.msgNameLabel,taskForm.peopleNameLabel,taskForm.modeLabel,taskForm.threadCntLabel})setLabelText(label,"—");
        setLabelText(taskForm.schedulePlanDetailLabel,"执行计划：—");hidePlanLabel();
        taskForm.taskHisListTable.setModel(tableModel(HISTORY_HEADERS));configureHistoryColumns(taskForm.taskHisListTable);
        taskForm.updateActionState();
    }


    private static void responsiveActions(JPanel panel, JButton... buttons) {
        panel.removeAll();
        GridLayout layout = new GridLayout(0, 3, 4, 4);
        panel.setLayout(layout);
        panel.setMinimumSize(new Dimension(0, 0));
        for (JButton button : buttons) panel.add(button);
        Runnable adjust = () -> {
            int width = panel.getWidth();
            if (width <= 0) return;
            int preferred = 1;
            for (JButton button : buttons) preferred = Math.max(preferred, button.getPreferredSize().width);
            int columns = Math.max(1, Math.min(4, (width + 4) / (preferred + 4)));
            if (columns != layout.getColumns()) {
                layout.setColumns(columns);
                panel.revalidate();
                panel.repaint();
            }
        };
        panel.addComponentListener(new java.awt.event.ComponentAdapter() {
            @Override public void componentResized(java.awt.event.ComponentEvent event) { adjust.run(); }
            @Override public void componentShown(java.awt.event.ComponentEvent event) { adjust.run(); }
        });
        SwingUtilities.invokeLater(adjust);
    }

    private TaskForm() {
        JPanel taskTools=(JPanel)newTaskButton.getParent();
        startButton.setText("真实发送");
        responsiveActions(taskTools,newTaskButton,modifyButton,copyTaskButton,deleteButton,startDryRunButton,startButton,toggleScheduleButton);
        JPanel historyTools=(JPanel)taskHisDetailButton.getParent();
        responsiveActions(historyTools,taskHisDetailButton,retryFailedButton,stopButton,hisDeleteButton);
        // Windows with larger UI fonts can otherwise force both split panes wider
        // than the entire window, hiding destructive/stop controls at the edge.
        mainPanel.setMinimumSize(new Dimension(0,0));
        mainSplitPane.setMinimumSize(new Dimension(0,0));
        mainSplitPane.getLeftComponent().setMinimumSize(new Dimension(0,0));
        mainSplitPane.getRightComponent().setMinimumSize(new Dimension(0,0));
        retryFailedButton.setToolTipText("仅新版本已核验的明确失败记录；不会重试未知结果或重复提交");
        mainSplitPane.setResizeWeight(0.46);
        // Compact header: use the theme's default label foreground rather than fixed yellow.
        pushUpPanel.removeAll();pushUpPanel.setLayout(new BorderLayout(6,4));pushUpPanel.setMinimumSize(new Dimension(0,104));
        taskTitle.setFont(UIManager.getFont("Label.font").deriveFont(Font.BOLD,18f));taskTitle.setForeground(UIManager.getColor("Label.foreground"));
        pushUpPanel.add(taskTitle,BorderLayout.NORTH);
        JPanel details=new JPanel(new GridLayout(0,2,8,3));
        for(JLabel label:new JLabel[]{msgTypeLabel,msgNameLabel,peopleNameLabel,modeLabel,threadCntLabel,schedulePlanDetailLabel})details.add(label);
        pushUpPanel.add(details,BorderLayout.CENTER);
        JPanel footer=new JPanel(new BorderLayout(6,2));footer.add(plan1Label,BorderLayout.CENTER);
        resourceSummary.setHorizontalAlignment(SwingConstants.TRAILING);footer.add(resourceSummary,BorderLayout.EAST);pushUpPanel.add(footer,BorderLayout.SOUTH);
        resourceSummary.setToolTipText("应用资源监控");
        taskHisListTable.getTableHeader().setToolTipText("横向滚动查看完整开始/结束时间及其他统计");resourceSummary.setFont(UIManager.getFont("Label.font").deriveFont(Math.max(12f,UIManager.getFont("Label.font").getSize2D()-1)));
        taskListTable.getSelectionModel().addListSelectionListener(e->{if(e.getValueIsAdjusting()||refreshingSelection)return;int row=taskListTable.getSelectedRow();if(row<0){clearSelectionDetails();return;}selectedSchedule=false;taskHisListTable.setModel(tableModel(HISTORY_HEADERS));configureHistoryColumns(taskHisListTable);updateActionState();Integer id=(Integer)taskListTable.getValueAt(row,0);initTaskHisListTable(id);loadAndFillSchedulePlan(id);});
        taskHisListTable.getSelectionModel().addListSelectionListener(e->{if(!e.getValueIsAdjusting())updateActionState();});
        taskHisListTable.setModel(tableModel(HISTORY_HEADERS));configureHistoryColumns(taskHisListTable);
        taskListTable.getAccessibleContext().setAccessibleName("任务列表，可横向滚动");
        taskHisListTable.getAccessibleContext().setAccessibleName("任务历史，状态和待核对优先，横向滚动查看全部时间");
        updateActionState();
        UndoUtil.register(this);
    }

    public static TaskForm getInstance() {
        if (taskForm == null) {
            taskForm = new TaskForm();
        }
        return taskForm;
    }

    public static void init() {
        taskForm = getInstance();

        hidePlanLabel();

        taskForm.getDeleteButton().setIcon(new FlatSVGIcon("icon/remove.svg"));
        taskForm.getHisDeleteButton().setIcon(new FlatSVGIcon("icon/remove.svg"));
        taskForm.getStartButton().setIcon(new FlatSVGIcon("icon/send.svg"));
        taskForm.getNewTaskButton().setIcon(new FlatSVGIcon("icon/add.svg"));
        taskForm.getModifyButton().setIcon(new FlatSVGIcon("icon/modify.svg"));
        taskForm.getStartDryRunButton().setIcon(new FlatSVGIcon("icon/debug.svg"));
        taskForm.getTaskHisDetailButton().setIcon(new FlatSVGIcon("icon/detail.svg"));
        taskForm.getStopButton().setIcon(new FlatSVGIcon("icon/stop.svg"));

        taskForm.getTaskListTable().setRowHeight(UiConsts.TABLE_ROW_HEIGHT);
        taskForm.getTaskHisListTable().setRowHeight(UiConsts.TABLE_ROW_HEIGHT);
        JTableUtil.setTableHeaderLeftAlignment(taskForm.getTaskListTable());
        JTableUtil.setTableHeaderLeftAlignment(taskForm.getTaskHisListTable());
        taskForm.getTaskListTable().setShowHorizontalLines(true);
        taskForm.getTaskHisListTable().setShowHorizontalLines(true);
        taskForm.getTaskListTable().setShowVerticalLines(true);
        taskForm.getTaskHisListTable().setShowVerticalLines(true);
        taskForm.getMainSplitPane().setDividerLocation((int) (App.mainFrame.getWidth() * 0.46));

        initTaskListTable();

        // 每秒钟刷新一次
        new Timer(1000, e -> {
            // 可用处理器核心
            taskForm.getAvailableProcessorLabel().setText("可用处理器核心：" + Runtime.getRuntime().availableProcessors());
            // JVM内存占用
            Runtime runtime=Runtime.getRuntime();
            String heap=FileUtil.readableFileSize(runtime.totalMemory()-runtime.freeMemory());
            taskForm.resourceSummary.setText("资源 · "+heap);
            taskForm.resourceSummary.setToolTipText("处理器核心："+runtime.availableProcessors()+" · JVM 已使用："+heap+" · 已分配："+FileUtil.readableFileSize(runtime.totalMemory())+" · 上限："+FileUtil.readableFileSize(runtime.maxMemory()));
            taskForm.taskTitle.setForeground(UIManager.getColor("Label.foreground"));
            taskForm.updateActionState();
        }).start();
    }

    public static void initTaskListTable() {
        final int loadSeq = taskListLoadSeq.incrementAndGet();
        UiThreadUtil.runOffUi(() -> {
            List<TTask> taskList = taskExtMapper.selectAll();
            List<Object[]> rows = new ArrayList<>(taskList.size());
            for (TTask task : taskList) {
                Object[] data = new Object[6];
                data[0] = task.getId();
                data[1] = task.getTitle();
                data[2] = MessageTypeEnum.getName(task.getMsgType());
                data[3] = getTaskType(task);
                data[4] = getMsgName(task.getMessageId());
                data[5] = getPeopleName(task.getPeopleId());
                rows.add(data);
            }
            final TTask firstTask = taskList.isEmpty() ? null : taskList.get(0);
            final String firstMsgName = firstTask == null ? "" : getMsgName(firstTask.getMessageId());
            final String firstPeopleName = firstTask == null ? "" : getPeopleName(firstTask.getPeopleId());
            UiThreadUtil.runOnUi(() -> {
                if (loadSeq != taskListLoadSeq.get()) {
                    return;
                }
                JTable taskListTable = taskForm.getTaskListTable();
                Integer previousId=taskListTable.getSelectedRow()<0?null:(Integer)taskListTable.getValueAt(taskListTable.getSelectedRow(),0);
                taskForm.refreshingSelection=true;
                String[] headerNames = {"id", "任务名称", "消息类型", "周期", "消息名称", "人群"};
                DefaultTableModel model = new DefaultTableModel(null, headerNames){@Override public boolean isCellEditable(int row,int col){return false;}};
                taskListTable.setModel(model);
                taskListTable.getTableHeader().setReorderingAllowed(false);
                for (Object[] row : rows) {
                    model.addRow(row);
                }
                configureTaskColumns(taskListTable);

                if (taskListTable.getRowCount() > 0 && firstTask != null) {
                    int row=0;for(int i=0;i<rows.size();i++)if(java.util.Objects.equals(previousId,rows.get(i)[0])){row=i;break;}
                    taskListTable.setRowSelectionInterval(row,row);taskForm.refreshingSelection=false;
                    Integer currentId=(Integer) taskListTable.getValueAt(row,0);
                    initTaskHisListTable(currentId);
                    if(row==0)fillSchedulePlan(firstTask,firstMsgName,firstPeopleName);else loadAndFillSchedulePlan(currentId);
                } else {
                    taskForm.refreshingSelection=false;clearSelectionDetails();
                }
                taskForm.updateActionState();
            });
        });
    }

    /**
     * 在后台查库后回填任务计划（供异步加载使用）。
     */
    public static void loadAndFillSchedulePlan(Integer taskId) {
        if (taskId == null) {
            return;
        }
        UiThreadUtil.runOffUi(() -> {
            TTask tTask = taskMapper.selectByPrimaryKey(taskId);
            if (tTask == null) {
                return;
            }
            String msgName = getMsgName(tTask.getMessageId());
            String peopleName = getPeopleName(tTask.getPeopleId());
            UiThreadUtil.runOnUi(() -> {int row=taskForm.getTaskListTable().getSelectedRow();if(row>=0&&taskId.equals(taskForm.getTaskListTable().getValueAt(row,0)))fillSchedulePlan(tTask, msgName, peopleName);});
        });
    }

    /**
     * 回填任务计划详情。msgName/peopleName 须由调用方在非 EDT 查好后传入。
     */
    public static void fillSchedulePlan(TTask tTask, String msgName, String peopleName) {
        setLabelText(taskForm.taskTitle,tTask.getTitle());
        setLabelText(taskForm.getMsgNameLabel(),"消息名称：" + (msgName == null ? "" : msgName));
        setLabelText(taskForm.getMsgTypeLabel(),"消息类型：" + MessageTypeEnum.getName(tTask.getMsgType()));
        setLabelText(taskForm.getPeopleNameLabel(),"人群：" + (peopleName == null ? "" : peopleName));
        setLabelText(taskForm.getModeLabel(),"模式：" + TaskModeEnum.getDescByCode(tTask.getTaskMode()));
        setLabelText(taskForm.getThreadCntLabel(),"线程数：" + tTask.getThreadCnt());

        hidePlanLabel();
        boolean enabled=java.util.Objects.equals(tTask.getScheduleEnabled(),1);
        taskForm.getToggleScheduleButton().setText(enabled?"暂停计划":"启用计划");
        taskForm.selectedSchedule=java.util.Objects.equals(tTask.getTaskPeriod(),TaskTypeEnum.SCHEDULE_TASK_CODE);taskForm.updateActionState();
        if (tTask.getTaskPeriod() == TaskTypeEnum.SCHEDULE_TASK_CODE && StringUtils.isNotBlank(tTask.getCron())) {
            if(!enabled){taskForm.getSchedulePlanDetailLabel().setText("执行计划：已暂停");return;}
            List<String> latest5RunTimeList = Lists.newArrayList();
            Date now = new Date();
            try{
                if(PeriodTypeEnum.RUN_AT_THIS_TIME_TASK_CODE == tTask.getPeriodType()) {
                    latest5RunTimeList.add(tTask.getPeriodTime().compareTo(DateFormatUtils.format(now,"yyyy-MM-dd HH:mm:ss"))>0?tTask.getPeriodTime():"已过期，未补发");
                }else{
                    CronPattern pattern=new CronPattern(tTask.getCron());
                    Date cursor=now;
                    for(int i=0;i<5;i++){Date date=CronPatternUtil.nextDateAfter(pattern,cursor,true);if(date==null)break;latest5RunTimeList.add(DateFormatUtils.format(date,"yyyy-MM-dd HH:mm:ss"));cursor=new Date(date.getTime()+1000);}
                }
            }catch(RuntimeException e){taskForm.getSchedulePlanDetailLabel().setText("执行计划：规则无效，请修改后启用");return;}
            taskForm.getSchedulePlanDetailLabel().setText("下次执行（本机时区）");
            taskForm.getSchedulePlanDetailLabel().setToolTipText("错过/重叠时点跳过，不补发；后续执行："+String.join(" / ",latest5RunTimeList));
            taskForm.getPlan1Label().setToolTipText(String.join(" / ",latest5RunTimeList));
            if (latest5RunTimeList.size() > 0) {
                taskForm.getPlan1Label().setText(latest5RunTimeList.get(0) == null ? "" : latest5RunTimeList.get(0));
            }
            if (latest5RunTimeList.size() > 1) {
                taskForm.getPlan2Label().setText(latest5RunTimeList.get(1) == null ? "" : latest5RunTimeList.get(1));
            }
            if (latest5RunTimeList.size() > 2) {
                taskForm.getPlan3Label().setText(latest5RunTimeList.get(2) == null ? "" : latest5RunTimeList.get(2));
            }
            if (latest5RunTimeList.size() > 3) {
                taskForm.getPlan4Label().setText(latest5RunTimeList.get(3) == null ? "" : latest5RunTimeList.get(3));
            }
            if (latest5RunTimeList.size() > 4) {
                taskForm.getPlan5Label().setText(latest5RunTimeList.get(4) == null ? "" : latest5RunTimeList.get(4));
            }
            taskForm.getPlanToContinueLabel().setText("……");
        } else {
            taskForm.getSchedulePlanDetailLabel().setText("执行计划：无");
            hidePlanLabel();
        }
    }

    private static void hidePlanLabel() {
        taskForm.getPlan1Label().setText("");
        taskForm.getPlan2Label().setText("");
        taskForm.getPlan3Label().setText("");
        taskForm.getPlan4Label().setText("");
        taskForm.getPlan5Label().setText("");
        taskForm.getPlanToContinueLabel().setText("");
        taskForm.getPlan1Label().setToolTipText(null);
        taskForm.getSchedulePlanDetailLabel().setToolTipText(null);
    }

    private static String getTaskType(TTask task) {
        if (TaskTypeEnum.SCHEDULE_TASK.getCode() == task.getTaskPeriod()) {
            return (java.util.Objects.equals(task.getScheduleEnabled(),1)?"已启用 · ":"已暂停 · ")+task.getCron();
        } else {
            return TaskTypeEnum.getDescByCode(task.getTaskPeriod());
        }
    }

    private static String getMsgName(Integer messageId) {
        TMsg msg = msgMapper.selectByPrimaryKey(messageId);
        return msg == null ? "" : msg.getMsgName();
    }

    private static String getPeopleName(Integer peopleId) {
        TPeople people = peopleMapper.selectByPrimaryKey(peopleId);
        return people == null ? "" : people.getPeopleName();
    }

    {
// GUI initializer generated by IntelliJ IDEA GUI Designer
// >>> IMPORTANT!! <<<
// DO NOT EDIT OR ADD ANY CODE HERE!
        $$$setupUI$$$();
    }

    /**
     * Method generated by IntelliJ IDEA GUI Designer
     * >>> IMPORTANT!! <<<
     * DO NOT edit this method OR call it in your code!
     *
     * @noinspection ALL
     */
    private void $$$setupUI$$$() {
        mainPanel = new JPanel();
        mainPanel.setLayout(new GridLayoutManager(1, 1, new Insets(10, 10, 10, 10), -1, -1));
        mainSplitPane = new JSplitPane();
        mainSplitPane.setContinuousLayout(true);
        mainSplitPane.setDividerLocation(516);
        mainSplitPane.setDoubleBuffered(true);
        mainPanel.add(mainSplitPane, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, new Dimension(200, 200), null, 0, false));
        final JPanel panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(2, 1, new Insets(0, 0, 0, 0), -1, -1));
        mainSplitPane.setLeftComponent(panel1);
        taskListScrollPane = new JScrollPane();
        panel1.add(taskListScrollPane, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        taskListTable = new TaskTable("暂无任务，点击下方“新建”开始");
        taskListTable.setDragEnabled(false);
        taskListScrollPane.setViewportView(taskListTable);
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(1, 6, new Insets(0, 0, 0, 0), -1, -1));
        panel1.add(panel2, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        newTaskButton = new JButton();
        newTaskButton.setText("新建");
        panel2.add(newTaskButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        deleteButton = new JButton();
        deleteButton.setText("删除");
        panel2.add(deleteButton, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        modifyButton = new JButton();
        modifyButton.setText("修改");
        panel2.add(modifyButton, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        startDryRunButton = new JButton();
        startDryRunButton.setText("空跑测试");
        panel2.add(startDryRunButton, new GridConstraints(0, 3, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        startButton = new JButton();
        startButton.setText("立即执行");
        panel2.add(startButton, new GridConstraints(0, 4, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        panel2.add(spacer1, new GridConstraints(0, 5, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(2, 1, new Insets(0, 0, 0, 0), -1, -1));
        mainSplitPane.setRightComponent(panel3);
        final JPanel panel4 = new JPanel();
        panel4.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        panel3.add(panel4, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        pushUpPanel = new JPanel();
        pushUpPanel.setLayout(new GridLayoutManager(1, 5, new Insets(5, 5, 5, 5), -1, -1));
        panel4.add(pushUpPanel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JSeparator separator1 = new JSeparator();
        separator1.setOrientation(1);
        pushUpPanel.add(separator1, new GridConstraints(0, 3, 1, 1, GridConstraints.ANCHOR_EAST, GridConstraints.FILL_VERTICAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        final JPanel panel5 = new JPanel();
        panel5.setLayout(new GridLayoutManager(4, 1, new Insets(0, 0, 0, 0), -1, -1));
        pushUpPanel.add(panel5, new GridConstraints(0, 4, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        jvmMemoryLabel = new JLabel();
        jvmMemoryLabel.setText("JVM内存占用：--");
        panel5.add(jvmMemoryLabel, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        availableProcessorLabel = new JLabel();
        availableProcessorLabel.setText("可用处理器核心：--");
        panel5.add(availableProcessorLabel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        scheduleDetailLabel = new JLabel();

        scheduleDetailLabel.setText("");
        panel5.add(scheduleDetailLabel, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer2 = new Spacer();
        panel5.add(spacer2, new GridConstraints(3, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_VERTICAL, 1, GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        final JPanel panel6 = new JPanel();
        panel6.setLayout(new GridLayoutManager(7, 1, new Insets(0, 0, 0, 0), -1, -1));
        pushUpPanel.add(panel6, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        taskTitle = new JLabel();
        Font taskTitleFont = this.$$$getFont$$$(null, -1, 24, taskTitle.getFont());
        if (taskTitleFont != null) taskTitle.setFont(taskTitleFont);

        taskTitle.setText("任务标题");
        panel6.add(taskTitle, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer3 = new Spacer();
        panel6.add(spacer3, new GridConstraints(6, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_VERTICAL, 1, GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        msgTypeLabel = new JLabel();
        msgTypeLabel.setText("消息类型：");
        panel6.add(msgTypeLabel, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        msgNameLabel = new JLabel();
        msgNameLabel.setText("消息名称：");
        panel6.add(msgNameLabel, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        peopleNameLabel = new JLabel();
        peopleNameLabel.setText("人群：");
        panel6.add(peopleNameLabel, new GridConstraints(3, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        modeLabel = new JLabel();
        modeLabel.setText("模式：");
        panel6.add(modeLabel, new GridConstraints(4, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        threadCntLabel = new JLabel();
        threadCntLabel.setText("线程数：");
        panel6.add(threadCntLabel, new GridConstraints(5, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JPanel panel7 = new JPanel();
        panel7.setLayout(new GridLayoutManager(8, 1, new Insets(0, 0, 0, 0), -1, -1));
        pushUpPanel.add(panel7, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        schedulePlanDetailLabel = new JLabel();
        schedulePlanDetailLabel.setText("执行计划：");
        panel7.add(schedulePlanDetailLabel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer4 = new Spacer();
        panel7.add(spacer4, new GridConstraints(7, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_VERTICAL, 1, GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        plan1Label = new JLabel();
        plan1Label.setText("");
        panel7.add(plan1Label, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        plan2Label = new JLabel();
        plan2Label.setText("");
        panel7.add(plan2Label, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        plan3Label = new JLabel();
        plan3Label.setText("");
        panel7.add(plan3Label, new GridConstraints(3, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        plan4Label = new JLabel();
        plan4Label.setText("");
        panel7.add(plan4Label, new GridConstraints(4, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        plan5Label = new JLabel();
        plan5Label.setText("");
        panel7.add(plan5Label, new GridConstraints(5, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        planToContinueLabel = new JLabel();
        planToContinueLabel.setText("……");
        panel7.add(planToContinueLabel, new GridConstraints(6, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JSeparator separator2 = new JSeparator();
        separator2.setOrientation(1);
        pushUpPanel.add(separator2, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_EAST, GridConstraints.FILL_VERTICAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        final JPanel panel8 = new JPanel();
        panel8.setLayout(new GridLayoutManager(2, 1, new Insets(0, 0, 0, 0), -1, -1));
        panel3.add(panel8, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JScrollPane scrollPane1 = new JScrollPane();
        panel8.add(scrollPane1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        taskHisListTable = new TaskTable("暂无执行记录，先进行空跑测试");
        scrollPane1.setViewportView(taskHisListTable);
        final JPanel panel9 = new JPanel();
        panel9.setLayout(new GridLayoutManager(1, 4, new Insets(0, 0, 0, 0), -1, -1));
        panel8.add(panel9, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        stopButton = new JButton();
        stopButton.setText("停止");
        panel9.add(stopButton, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        hisDeleteButton = new JButton();
        hisDeleteButton.setText("删除");
        panel9.add(hisDeleteButton, new GridConstraints(0, 3, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer5 = new Spacer();
        panel9.add(spacer5, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        taskHisDetailButton = new JButton();
        taskHisDetailButton.setText("详情");
        panel9.add(taskHisDetailButton, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
    }

    /**
     * @noinspection ALL
     */
    private Font $$$getFont$$$(String fontName, int style, int size, Font currentFont) {
        if (currentFont == null) return null;
        String resultName;
        if (fontName == null) {
            resultName = currentFont.getName();
        } else {
            Font testFont = new Font(fontName, Font.PLAIN, 10);
            if (testFont.canDisplay('a') && testFont.canDisplay('1')) {
                resultName = fontName;
            } else {
                resultName = currentFont.getName();
            }
        }
        Font font = new Font(resultName, style >= 0 ? style : currentFont.getStyle(), size >= 0 ? size : currentFont.getSize());
        boolean isMac = System.getProperty("os.name", "").toLowerCase(Locale.ENGLISH).startsWith("mac");
        Font fontWithFallback = isMac ? new Font(font.getFamily(), font.getStyle(), font.getSize()) : new StyleContext().getFont(font.getFamily(), font.getStyle(), font.getSize());
        return fontWithFallback instanceof FontUIResource ? fontWithFallback : new FontUIResource(fontWithFallback);
    }

    /**
     * @noinspection ALL
     */
    public JComponent $$$getRootComponent$$$() {
        return mainPanel;
    }

    public static void initTaskHisListTable(Integer selectedTaskId) {
        final int loadSeq = taskHisListLoadSeq.incrementAndGet();
        UiThreadUtil.runOffUi(() -> {
            List<TTaskHis> taskHisList = taskHisMapper.selectByTaskId(selectedTaskId);
            List<Object[]> rows = new ArrayList<>(taskHisList.size());
            for (TTaskHis taskHis : taskHisList) {
                Object[] data = new Object[10];
                data[0] = taskHis.getId();
                data[1] = taskHis.getDryRun() == 1 ? "空跑" : "真实发送";
                data[2] = taskHis.getStartTime();
                data[3] = taskHis.getEndTime();
                data[4] = taskHis.getTotalCnt();
                data[5] = taskHis.getSuccessCnt();
                data[6] = taskHis.getFailCnt();
                data[7] = TaskStatusEnum.getDescByCode(taskHis.getStatus());
                data[8] = java.util.Objects.requireNonNullElse(taskHis.getUnknownCnt(),0);
                data[9] = java.util.Objects.requireNonNullElse(taskHis.getRetryable(),0);
                rows.add(data);
            }
            UiThreadUtil.runOnUi(() -> {
                if (loadSeq != taskHisListLoadSeq.get()) {
                    return;
                }
                JTable taskHisListTable = taskForm.getTaskHisListTable();
                DefaultTableModel model = tableModel(HISTORY_HEADERS);
                taskHisListTable.setModel(model);
                taskHisListTable.getTableHeader().setReorderingAllowed(false);
                for (Object[] row : rows) {
                    model.addRow(row);
                }
                configureHistoryColumns(taskHisListTable);
                if (taskHisListTable.getRowCount() > 0) {
                    taskHisListTable.setRowSelectionInterval(0, 0);
                }
                taskForm.updateActionState();
            });
        });
    }
}
