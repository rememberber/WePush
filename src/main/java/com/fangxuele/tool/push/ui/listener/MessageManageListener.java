package com.fangxuele.tool.push.ui.listener;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TMsgMapper;
import com.fangxuele.tool.push.dao.TTaskMapper;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.ui.form.*;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;

import javax.swing.*;
import java.awt.event.ItemEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class MessageManageListener {
    private static final TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);
    private static final TTaskMapper taskMapper = MybatisUtil.getSqlSession().getMapper(TTaskMapper.class);

    public static void addListeners() {
        MessageManageForm form = MessageManageForm.getInstance();
        JTable table = form.getMsgHistable();
        JSplitPane panel = MainWindow.getInstance().getMessagePanel();

        boolean[] restoringSelection = {false};
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || restoringSelection[0]) return;
            MessageEditForm editor = MessageEditForm.getInstance();
            if (table.getSelectedRowCount() != 1) {
                editor.refreshTestButton();
                return;
            }
            Integer id = form.getListSupport().selectedId();
            if (id == null || Objects.equals(id, editor.getLoadedMessageId())) {
                editor.refreshTestButton();
                return; // filtering or resorting same resource must not discard a draft.
            }
            if (!editor.confirmDiscard(panel)) {
                restoringSelection[0] = true;
                try {
                    table.clearSelection();
                    form.getListSupport().selectId(editor.getLoadedMessageId());
                } finally { restoringSelection[0] = false; }
                editor.refreshTestButton();
                return;
            }
            try {
                MessageEditForm.init(id);
            } catch (RuntimeException failure) {
                JOptionPane.showMessageDialog(panel, "消息读取失败，请刷新消息列表。", "消息", JOptionPane.WARNING_MESSAGE);
                MessageEditForm.clearDraft();
                MessageManageForm.initMessageList();
            }
        });

        form.getMsgHisTableDeleteButton().addActionListener(e -> {
            int[] rows = table.getSelectedRows();
            if (rows.length == 0) return;
            List<Integer> ids = new ArrayList<>();
            for (int row : rows) {
                Object id = table.getModel().getValueAt(table.convertRowIndexToModel(row), 1);
                if (id instanceof Integer selectedId) ids.add(selectedId);
            }
            if (ids.isEmpty() || JOptionPane.showConfirmDialog(panel,
                    "确认删除所选 " + ids.size() + " 条消息？\n若已有任务使用这些消息，将阻止删除。",
                    "删除消息", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
            int type = App.config.getMsgType();
            Integer accountId = MessageManageForm.selectedAccountId();
            form.getMsgHisTableDeleteButton().setEnabled(false);
            UiThreadUtil.runOffUi(() -> {
                try {
                    MybatisUtil.withSessionLock(() -> {
                        for (Integer id : ids) {
                            TMsg message = msgMapper.selectByPrimaryKey(id);
                            if (message == null || !Objects.equals(message.getMsgType(), type)
                                    || !Objects.equals(message.getAccountId(), accountId)) {
                                throw new IllegalStateException("消息列表已变化");
                            }
                            if (taskMapper.selectAll().stream().anyMatch(task -> Objects.equals(task.getMessageId(), id))) {
                                throw new IllegalStateException("消息正在被任务引用");
                            }
                        }
                        for (Integer id : ids) msgMapper.deleteByPrimaryKey(id);
                        return null;
                    });
                    UiThreadUtil.runOnUi(() -> {
                        if (type == App.config.getMsgType() && Objects.equals(accountId, MessageManageForm.selectedAccountId())) {
                            MessageEditForm.clearDraft();
                            MessageManageForm.initMessageList();
                        }
                    });
                } catch (Exception failure) {
                    UiThreadUtil.runOnUi(() -> {
                        JOptionPane.showMessageDialog(panel, "删除未完成。请检查是否有任务引用消息，并刷新后重试。",
                                "删除消息", JOptionPane.WARNING_MESSAGE);
                        if (type == App.config.getMsgType() && Objects.equals(accountId, MessageManageForm.selectedAccountId())) {
                            MessageManageForm.initMessageList();
                        }
                    });
                }
            });
        });

        form.getCreateMsgButton().addActionListener(e -> {
            if (!MessageEditForm.getInstance().confirmDiscard(panel)) return;
            table.clearSelection();
            MessageEditForm.clearDraft();
            MessageEditForm.getInstance().getMsgNameField().requestFocusInWindow();
        });
        form.getListSupport().getDuplicateButton().addActionListener(e -> {
            Integer id = form.getListSupport().selectedId();
            if (id == null || table.getSelectedRowCount() != 1 || !MessageEditForm.getInstance().confirmDiscard(panel)) return;
            MessageEditForm.init(id);
            String name = MessageEditForm.getInstance().getMsgNameField().getText();
            table.clearSelection();
            MessageEditForm.markCopy(name + "（副本）");
        });
        form.getAccountComboBox().addItemListener(e -> {
            if (!MessageManageForm.accountSwitchComboBoxListenIgnore && e.getStateChange() == ItemEvent.SELECTED) {
                if (!MessageEditForm.getInstance().confirmDiscard(panel)) {
                    MessageManageForm.accountSwitchComboBoxListenIgnore = true;
                    try { form.getAccountComboBox().setSelectedItem(form.getActiveAccountName()); }
                    finally { MessageManageForm.accountSwitchComboBoxListenIgnore = false; }
                    return;
                }
                MessageEditForm.clearDraft();
                MessageManageForm.initMessageList();
            }
        });
    }
}
