package com.fangxuele.tool.push.ui.listener;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.*;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.logic.msgsender.MsgSenderFactory;
import com.fangxuele.tool.push.ui.form.*;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;

import javax.swing.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public final class AccountManageListener {
    private static final TAccountMapper accountMapper = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);
    private static final TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);
    private static final TPeopleMapper peopleMapper = MybatisUtil.getSqlSession().getMapper(TPeopleMapper.class);
    private static final TTaskMapper taskMapper = MybatisUtil.getSqlSession().getMapper(TTaskMapper.class);

    public static void addListeners() {
        AccountManageForm form = AccountManageForm.getInstance();
        JTable table = form.getAccountListTable();
        JSplitPane panel = MainWindow.getInstance().getAccountPanel();

        boolean[] restoringSelection = {false};
        table.getSelectionModel().addListSelectionListener(e -> {
            if (e.getValueIsAdjusting() || restoringSelection[0] || table.getSelectedRowCount() != 1) return;
            Object value = table.getValueAt(table.getSelectedRow(), 0);
            AccountEditForm editor = AccountEditForm.getInstance();
            if (value == null || Objects.equals(value.toString(), editor.getLoadedAccountName())) return;
            if (!editor.confirmDiscard(panel)) {
                restoringSelection[0] = true;
                try {
                    table.clearSelection();
                    String original = editor.getLoadedAccountName();
                    for (int row = 0; original != null && row < table.getModel().getRowCount(); row++) {
                        if (original.equals(table.getModel().getValueAt(row, 0))) {
                            int visible = table.convertRowIndexToView(row);
                            if (visible >= 0) table.setRowSelectionInterval(visible, visible);
                            break;
                        }
                    }
                } finally { restoringSelection[0] = false; }
                return;
            }
            try { AccountEditForm.init(value.toString()); }
            catch (RuntimeException failure) {
                JOptionPane.showMessageDialog(panel, "账号读取失败，请刷新账号列表。", "账号", JOptionPane.WARNING_MESSAGE);
                AccountEditForm.clear();
                AccountManageForm.initMessageList();
            }
        });

        form.getAccountListTableDeleteButton().addActionListener(e -> {
            int[] rows = table.getSelectedRows();
            if (rows.length == 0) return;
            List<Integer> ids = new ArrayList<>();
            for (int row : rows) {
                Object id = table.getModel().getValueAt(table.convertRowIndexToModel(row), 1);
                if (id instanceof Integer selectedId) ids.add(selectedId);
            }
            if (ids.isEmpty() || JOptionPane.showConfirmDialog(panel,
                    "确认删除所选 " + ids.size() + " 个账号？\n若其他消息、人群或任务仍使用账号，将阻止删除。",
                    "删除账号", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE) != JOptionPane.YES_OPTION) return;
            int type = App.config.getMsgType();
            form.getAccountListTableDeleteButton().setEnabled(false);
            UiThreadUtil.runOffUi(() -> {
                try {
                    MybatisUtil.withSessionLock(() -> {
                        // Validate ALL selections first, before performing any delete.
                        List<TAccount> accounts = new ArrayList<>();
                        for (Integer id : ids) {
                            TAccount account = accountMapper.selectByPrimaryKey(id);
                            if (account == null || !Objects.equals(account.getMsgType(), type)) {
                                throw new IllegalStateException("账号列表已变化，请刷新后重试");
                            }
                            if (!msgMapper.selectByMsgTypeAndAccountId(type, id).isEmpty()
                                    || !peopleMapper.selectByMsgTypeAndAccountId(String.valueOf(type), id).isEmpty()
                                    || taskMapper.selectAll().stream().anyMatch(task -> Objects.equals(task.getAccountId(), id))) {
                                throw new IllegalStateException("存在引用该账号的消息、人群或任务，请先解除引用");
                            }
                            accounts.add(account);
                        }
                        for (TAccount account : accounts) {
                            accountMapper.deleteByPrimaryKey(account.getId());
                            MsgSenderFactory.removeAccount(type, account.getId());
                        }
                        return null;
                    });
                    UiThreadUtil.runOnUi(() -> {
                        if (type == App.config.getMsgType()) {
                            AccountEditForm.clear();
                            AccountManageForm.initMessageList();
                            MessageManageForm.init();
                            PeopleManageForm.init();
                        }
                    });
                } catch (Exception failure) {
                    UiThreadUtil.runOnUi(() -> {
                        JOptionPane.showMessageDialog(panel, "删除未完成。请确认没有消息、人群或任务引用账号，然后刷新重试。",
                                "删除账号", JOptionPane.WARNING_MESSAGE);
                        if (type == App.config.getMsgType()) AccountManageForm.initMessageList();
                    });
                }
            });
        });

        form.getCreateAccountButton().addActionListener(e -> {
            if (!AccountEditForm.getInstance().confirmDiscard(panel)) return;
            table.clearSelection();
            AccountEditForm.clear();
            AccountEditForm.getInstance().getAccountNameField().requestFocusInWindow();
        });
        form.getListSupport().getDuplicateButton().addActionListener(e -> {
            int selected = table.getSelectedRow();
            if (selected < 0 || table.getSelectedRowCount() != 1 || !AccountEditForm.getInstance().confirmDiscard(panel)) return;
            String name = String.valueOf(table.getValueAt(selected, 0));
            AccountEditForm.init(name);
            table.clearSelection();
            AccountEditForm.markCopy(name + "（副本）");
        });
    }
}
