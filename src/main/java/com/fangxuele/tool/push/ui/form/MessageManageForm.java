package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.ui.component.ResourceListPanel;
import com.fangxuele.tool.push.dao.TMsgMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.ui.form.msg.MsgFormFactory;
import com.fangxuele.tool.push.util.JTableUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.google.common.collect.Maps;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import lombok.Getter;

import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * <pre>
 * MessageManageForm
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/5/6.
 */
@Getter
public class MessageManageForm {

    private JPanel messageManagePanel;
    private JTable msgHistable;
    private JButton msgHisTableDeleteButton;
    private JButton createMsgButton;
    private JComboBox accountComboBox;
    private JPanel panel1;

    private final ResourceListPanel listSupport;
    private String activeAccountName;
    private static MessageManageForm messageManageForm;

    public static Map<String, Integer> accountMap = Maps.newHashMap();

    private static TAccountMapper accountMapper = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);

    private static TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);

    public static boolean accountSwitchComboBoxListenIgnore = false;

    private static final AtomicInteger accountComboLoadSeq = new AtomicInteger(0);

    private static final AtomicInteger messageListLoadSeq = new AtomicInteger(0);

    private MessageManageForm() {
        listSupport = new ResourceListPanel(messageManagePanel, msgHistable, accountComboBox,
                createMsgButton, msgHisTableDeleteButton, "消息", "message");
    }

    public static MessageManageForm getInstance() {
        if (messageManageForm == null) {
            messageManageForm = new MessageManageForm();
        }
        return messageManageForm;
    }

    /**
     * 初始化消息列表
     */
    public static void init() {
        messageManageForm = getInstance();

        messageManageForm.getCreateMsgButton().setIcon(new FlatSVGIcon("icon/add.svg"));
        messageManageForm.getMsgHisTableDeleteButton().setIcon(new FlatSVGIcon("icon/remove.svg"));

        MessageEditForm.clearDraft();
        initAccountComboBox(null);
    }

    public static void initForAccount(String accountName) {
        messageManageForm = getInstance();
        MessageEditForm.clearDraft();
        initAccountComboBox(accountName);
    }

    public static Integer selectedAccountId() {
        Object selection = getInstance().accountComboBox.getSelectedItem();
        return selection == null ? null : accountMap.get(selection.toString());
    }

    private static void initAccountComboBox(String requestedAccountName) {
        int msgType = App.config.getMsgType();
        final int loadSeq = accountComboLoadSeq.incrementAndGet();
        messageListLoadSeq.incrementAndGet();
        String previous = requestedAccountName == null ? (String) messageManageForm.accountComboBox.getSelectedItem() : requestedAccountName;
        messageManageForm.listSupport.setLoading();
        messageManageForm.accountComboBox.setEnabled(false);
        messageManageForm.createMsgButton.setEnabled(false);
        MessageEditForm.getInstance().getMsgSaveButton().setEnabled(false);
        UiThreadUtil.runOffUi(() -> {
            try {
                List<TAccount> accounts = accountMapper.selectByMsgType(msgType);
                UiThreadUtil.runOnUi(() -> {
                    if (loadSeq != accountComboLoadSeq.get() || msgType != App.config.getMsgType()) return;
                    accountMap = Maps.newHashMap();
                    accountSwitchComboBoxListenIgnore = true;
                    try {
                        messageManageForm.accountComboBox.removeAllItems();
                        for (TAccount account : accounts) {
                            String name = account.getAccountName();
                            accountMap.put(name, account.getId());
                            messageManageForm.accountComboBox.addItem(name);
                        }
                        if (accountMap.containsKey(previous)) messageManageForm.accountComboBox.setSelectedItem(previous);
                    } finally { accountSwitchComboBoxListenIgnore = false; }
                    messageManageForm.accountComboBox.setEnabled(!accounts.isEmpty());
                    initMessageList();
                });
            } catch (Exception failure) {
                UiThreadUtil.runOnUi(() -> {
                    if (loadSeq == accountComboLoadSeq.get()) messageManageForm.listSupport.setError("账号加载失败，请切换渠道重试");
                });
            }
        });
    }

    public static void initMessageList() { initMessageList(null); }

    public static void initMessageList(Integer selectId) {
        messageManageForm = getInstance();
        int msgType = App.config.getMsgType();
        Integer selectedAccountId = selectedAccountId();
        messageManageForm.activeAccountName = (String) messageManageForm.accountComboBox.getSelectedItem();
        final int loadSeq = messageListLoadSeq.incrementAndGet();
        messageManageForm.listSupport.setLoading();
        MessageEditForm.updateContext();
        boolean hasAccount = selectedAccountId != null;
        messageManageForm.createMsgButton.setEnabled(hasAccount);
        MessageEditForm.getInstance().getMsgSaveButton().setEnabled(hasAccount);
        if (!hasAccount) {
            messageManageForm.listSupport.setError("请先在账号步骤新建账号");
            return;
        }
        UiThreadUtil.runOffUi(() -> {
            try {
                List<TMsg> messages = msgMapper.selectByMsgTypeAndAccountId(msgType, selectedAccountId);
                List<Object[]> rows = new ArrayList<>(messages.size());
                for (TMsg msg : messages) rows.add(new Object[]{msg.getMsgName(), msg.getId()});
                UiThreadUtil.runOnUi(() -> {
                    if (loadSeq != messageListLoadSeq.get() || msgType != App.config.getMsgType()
                            || !java.util.Objects.equals(selectedAccountId, selectedAccountId())) return;
                    messageManageForm.listSupport.showRows(rows);
                    messageManageForm.listSupport.selectId(selectId);
                });
            } catch (Exception failure) {
                UiThreadUtil.runOnUi(() -> {
                    if (loadSeq == messageListLoadSeq.get()) messageManageForm.listSupport.setError("消息加载失败，请切换账号重试");
                });
            }
        });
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
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        messageManagePanel = new JPanel();
        messageManagePanel.setLayout(new GridLayoutManager(3, 1, new Insets(10, 10, 10, 0), -1, -1));
        messageManagePanel.setMaximumSize(new Dimension(-1, -1));
        messageManagePanel.setMinimumSize(new Dimension(-1, -1));
        messageManagePanel.setPreferredSize(new Dimension(280, -1));
        panel2.add(messageManagePanel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JScrollPane scrollPane1 = new JScrollPane();
        messageManagePanel.add(scrollPane1, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        msgHistable = new JTable();
        msgHistable.setGridColor(new Color(-12236470));
        msgHistable.setRowHeight(36);
        msgHistable.setShowVerticalLines(false);
        scrollPane1.setViewportView(msgHistable);
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(1, 3, new Insets(0, 0, 0, 0), -1, -1));
        messageManagePanel.add(panel3, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        msgHisTableDeleteButton = new JButton();
        msgHisTableDeleteButton.setText("删除");
        panel3.add(msgHisTableDeleteButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        panel3.add(spacer1, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        createMsgButton = new JButton();
        createMsgButton.setEnabled(true);
        createMsgButton.setText("新建");
        panel3.add(createMsgButton, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        messageManagePanel.add(panel1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        accountComboBox = new JComboBox();
        panel1.add(accountComboBox, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
    }
}
