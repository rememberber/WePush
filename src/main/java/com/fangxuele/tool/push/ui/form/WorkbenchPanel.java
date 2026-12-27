package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.ui.component.ClassicUi;
import com.fangxuele.tool.push.ui.component.ClassicUiSnapshot;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.List;
import java.util.concurrent.ExecutionException;

/** Independent tab; does not change the original WePush home. */
public final class WorkbenchPanel extends JPanel {
    private final JTabbedPane tabs;
    private final JLabel accounts = ClassicUi.emphasis("—", 5), messages = ClassicUi.emphasis("—", 5),
            audiences = ClassicUi.emphasis("—", 5), tasks = ClassicUi.emphasis("—", 5);
    private final JPanel shortcuts = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 2));
    private final CardLayout recentCards = new CardLayout();
    private final JPanel recentArea = new JPanel(recentCards);
    private final JLabel state = new JLabel("进入工作台时读取本地摘要");
    private final JButton refresh;
    private final DefaultTableModel model = new DefaultTableModel(
            new String[]{"任务名称", "渠道", "类型", "最近运行", "运行结果（非送达凭证）"}, 0) {
        @Override public boolean isCellEditable(int row, int column) { return false; }
    };
    private final JTable table = new JTable(model);
    private List<ClassicUiSnapshot.RecentTask> recent = List.of();
    private SwingWorker<ClassicUiSnapshot, Void> worker;

    public WorkbenchPanel(JTabbedPane tabs) {
        super(new BorderLayout(0, ClassicUi.PAD));
        this.tabs = tabs;
        setBorder(BorderFactory.createEmptyBorder(ClassicUi.SECTION, ClassicUi.SECTION, ClassicUi.SECTION, ClassicUi.SECTION));
        JPanel top = ClassicUi.column();
        JPanel heading = new JPanel(new BorderLayout(ClassicUi.GAP, 0));
        heading.add(ClassicUi.emphasis("工作台", 5), BorderLayout.WEST);
        refresh = ClassicUi.button("刷新", "重新读取本地账号和任务摘要", this::refresh);
        heading.add(refresh, BorderLayout.EAST);
        top.add(heading);
        top.add(Box.createVerticalStrut(8));
        JPanel stats = new JPanel(new GridLayout(1, 4, ClassicUi.GAP, ClassicUi.GAP));
        String[] metricNames = {"本地账号", "消息模板", "目标人群", "推送任务"};
        JLabel[] metricValues = {accounts, messages, audiences, tasks};
        for (int i = 0; i < metricValues.length; i++) {
            JPanel card = ClassicUi.panel(new BorderLayout(0, 4), ClassicUi.PAD);
            card.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createEtchedBorder(),
                    BorderFactory.createEmptyBorder(9, 12, 9, 12)));
            card.add(new JLabel(metricNames[i]), BorderLayout.NORTH);
            card.add(metricValues[i], BorderLayout.CENTER);
            metricValues[i].getAccessibleContext().setAccessibleName(metricNames[i]);
            stats.add(card);
        }
        top.add(stats);
        top.add(Box.createVerticalStrut(8));
        String[] names = {"选择渠道", "设置账号", "编辑消息", "准备人群", "推送任务"};
        for (int i = 0; i < names.length; i++) {
            final int tab = i + 1;
            shortcuts.add(ClassicUi.button(names[i], "打开" + names[i] + "步骤", () -> tabs.setSelectedIndex(tab)));
        }
        top.add(shortcuts);
        JPanel practice = new JPanel(new BorderLayout(ClassicUi.GAP, ClassicUi.GAP));
        practice.add(ClassicUi.description("安全演练：使用虚构收件人和本地模板体验变量替换。不配置账号、不创建任务、不连接服务、不发送消息。"), BorderLayout.CENTER);
        practice.add(ClassicUi.button("体验示例", "离线安全演练（不进行真实发送）", this::showPractice), BorderLayout.EAST);
        top.add(practice);
        add(top, BorderLayout.NORTH);
        JPanel middle = new JPanel(new BorderLayout(0, 6));
        JPanel recentHeading = new JPanel(new BorderLayout());
        recentHeading.add(ClassicUi.heading("最近编辑的任务"), BorderLayout.WEST);
        JButton open = ClassicUi.button("打开任务步骤", "打开所选任务；不会开始或重跑", this::openTask);
        recentHeading.add(open, BorderLayout.EAST);
        middle.add(recentHeading, BorderLayout.NORTH);
        ClassicUi.styleTable(table);
        table.setAutoCreateRowSorter(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_ALL_COLUMNS);
        int[] widths = {190, 150, 105, 165, 320};
        for (int i = 0; i < widths.length; i++) table.getColumnModel().getColumn(i).setPreferredWidth(widths[i]);
        table.getAccessibleContext().setAccessibleName("最近编辑的任务，仅供查看");
        JScrollPane scroll = ClassicUi.scroll(table);
        recentArea.add(scroll, "table");
        JPanel empty = new JPanel(new GridBagLayout());
        JPanel emptyBody = ClassicUi.column();
        JLabel emptyHeading = ClassicUi.heading("还没有推送任务");
        emptyHeading.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyBody.add(emptyHeading);
        emptyBody.add(Box.createVerticalStrut(8));
        JLabel emptyHint = new JLabel("按步骤配置渠道、消息和人群；正式发送前请先空跑验证。");
        emptyHint.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyBody.add(emptyHint);
        emptyBody.add(Box.createVerticalStrut(10));
        JButton begin = ClassicUi.button("开始配置渠道", "打开渠道步骤，不会自动发送", () -> tabs.setSelectedIndex(1));
        begin.setAlignmentX(Component.CENTER_ALIGNMENT);
        emptyBody.add(begin);
        empty.add(emptyBody);
        recentArea.add(empty, "empty");
        recentCards.show(recentArea, "table");
        middle.add(recentArea);
        middle.add(state, BorderLayout.SOUTH);
        add(middle, BorderLayout.CENTER);
    }

    public void setSidebarVisible(boolean visible) {
        shortcuts.setVisible(!visible);
    }

    public void refresh() {
        if (worker != null && !worker.isDone()) return;
        refresh.setEnabled(false);
        state.setText("正在读取本地摘要…");
        worker = new SwingWorker<>() {
            @Override protected ClassicUiSnapshot doInBackground() { return ClassicUiSnapshot.load(); }
            @Override protected void done() {
                refresh.setEnabled(true);
                try {
                    ClassicUiSnapshot snapshot = get();
                    accounts.setText(Long.toString(snapshot.accounts()));
                    messages.setText(Long.toString(snapshot.messages()));
                    audiences.setText(Long.toString(snapshot.audiences()));
                    tasks.setText(Long.toString(snapshot.tasks()));
                    recent = snapshot.recent();
                    model.setRowCount(0);
                    for (var row : recent) model.addRow(new Object[]{row.title(), row.channel(), row.kind(), row.lastRun(), row.outcome()});
                    recentCards.show(recentArea, recent.isEmpty() ? "empty" : "table");
                    state.setText(recent.isEmpty() ? "离线演练不保存数据，也不会连接服务。" : "最近 " + recent.size() + " 项 · 历史成功不等于终端实际送达");
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    state.setText("读取已取消");
                } catch (ExecutionException e) {
                    state.setText("无法读取摘要，请稍后刷新；不会修改本地数据。");
                }
            }
        };
        worker.execute();
    }

    private void openTask() {
        int row = table.getSelectedRow();
        int selectedId = row >= 0 ? recent.get(table.convertRowIndexToModel(row)).id() : -1;
        tabs.setSelectedIndex(5);
        if (selectedId < 0) return;
        JTable taskTable = TaskForm.getInstance().getTaskListTable();
        // The existing task list's hidden first model column is ID.
        for (int i = 0; i < taskTable.getModel().getRowCount(); i++) {
            if (taskTable.getModel().getValueAt(i, 0) instanceof Number id && id.intValue() == selectedId) {
                int view = taskTable.convertRowIndexToView(i);
                if (view >= 0) {
                    taskTable.setRowSelectionInterval(view, view);
                    if (taskTable.getColumnCount() > 0) taskTable.scrollRectToVisible(taskTable.getCellRect(view, 0, true));
                }
                break;
            }
        }
    }

    static String practicePreview() {
        StringBuilder text = new StringBuilder("离线示例 · 模板：你好，${name}，订单 ${order} 已准备完成。\n\n");
        for (int i = 1; i <= 3; i++) {
            String template = "你好，${name}，订单 ${order} 已准备完成。";
            text.append("demo").append(i).append("@example.invalid  →\n")
                    .append(template.replace("${name}", "示例用户" + i).replace("${order}", "DEMO-00" + i)).append("\n\n");
        }
        return text.append("仅本地预览 3 条合成记录。实际提交：0；未使用真实账号或收件人。").toString();
    }

    private void showPractice() {
        JTextArea output = new JTextArea(practicePreview(), 12, 42);
        output.setEditable(false);
        output.setLineWrap(true);
        output.setWrapStyleWord(true);
        output.setCaretPosition(0);
        JOptionPane.showMessageDialog(this, ClassicUi.scroll(output), "新手安全演练 · 仅离线预览", JOptionPane.INFORMATION_MESSAGE);
    }
}
