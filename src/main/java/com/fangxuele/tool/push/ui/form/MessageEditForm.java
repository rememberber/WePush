package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.logic.MessageTypeEnum;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.ui.component.MessageEditorSupport;
import com.fangxuele.tool.push.ui.form.msg.*;
import com.fangxuele.tool.push.util.UndoUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import lombok.Getter;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import javax.swing.text.StyleContext;
import java.awt.*;
import java.util.Locale;

/**
 * <pre>
 * MessageEditForm
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/5/6.
 */
@Getter
public class MessageEditForm {
    private JPanel messageEditPanel;
    private JLabel msgNameLabel;
    private JTextField msgNameField;
    private JLabel previewMemberLabel;
    private JTextField previewUserField;
    private JButton previewMsgButton;
    private JButton msgSaveButton;
    private JPanel msgEditorPanel;
    private JLabel msgTypeName;
    private JLabel previewUserHelpLabel;
    private JScrollPane msgEditScrollPane;

    private final JLabel context = new JLabel("新建消息");
    private final JButton localPreviewButton = new JButton("本地预览");
    private final JButton variableButton = new JButton("插入变量…");
    private javax.swing.text.JTextComponent focusedEditor;
    private Integer loadedMessageId;
    private String loadedName = "";
    private String loadedFields;
    private String loadedPreviewTarget = "";
    private static MessageEditForm messageEditForm;

    private MessageEditForm() {
        buildModernLayout();
        UndoUtil.register(this);
    }

    public static MessageEditForm getInstance() {
        if (messageEditForm == null) {
            messageEditForm = new MessageEditForm();
        }
        return messageEditForm;
    }

    private void buildModernLayout() {
        messageEditPanel.removeAll();
        messageEditPanel.setLayout(new BorderLayout(0, 8));
        messageEditPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JPanel header = new JPanel(new BorderLayout(0, 6));
        JPanel title = new JPanel(new BorderLayout(8, 0));
        msgTypeName.setFont(msgTypeName.getFont().deriveFont(Font.BOLD, 20f));
        msgTypeName.setForeground(UIManager.getColor("Label.foreground"));
        title.add(msgTypeName, BorderLayout.WEST);
        title.add(context, BorderLayout.CENTER);
        header.add(title, BorderLayout.NORTH);
        JPanel name = new JPanel(new BorderLayout(8, 0));
        msgNameField.putClientProperty("JTextField.placeholderText", "例如：系统告警模板");
        name.add(msgNameLabel, BorderLayout.WEST);
        name.add(msgNameField, BorderLayout.CENTER);
        header.add(name, BorderLayout.CENTER);
        JLabel hint = new JLabel("编辑消息 → 本地预览 → 保存 → 准备目标人群");
        header.add(hint, BorderLayout.SOUTH);
        messageEditPanel.add(header, BorderLayout.NORTH);
        msgEditScrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        messageEditPanel.add(msgEditScrollPane, BorderLayout.CENTER);
        JPanel actions = new JPanel(new BorderLayout(0, 5));
        JPanel primary = new JPanel(new FlowLayout(FlowLayout.RIGHT, 5, 0));
        variableButton.setToolTipText("将模板变量插入光标位置，也可使用 Ctrl+Space");
        variableButton.addActionListener(e -> MessageEditorSupport.showVariables(variableButton, focusedEditor));
        localPreviewButton.setToolTipText("本地替换样例变量，不发送请求或消息");
        localPreviewButton.addActionListener(e -> MessageEditorSupport.showPreview(messageEditPanel, msgEditorPanel));
        JButton next = new JButton("目标人群 →");
        next.addActionListener(e -> MainWindow.getInstance().getTabbedPane().setSelectedComponent(MainWindow.getInstance().getPeoplePanel()));
        JButton task = new JButton("推送任务 →");
        task.addActionListener(e -> MainWindow.getInstance().getTabbedPane().setSelectedComponent(MainWindow.getInstance().getTaskPanel()));
        primary.add(variableButton); primary.add(localPreviewButton);
        primary.add(msgSaveButton); primary.add(next); primary.add(task);
        actions.add(primary, BorderLayout.NORTH);
        JPanel real = new JPanel(new BorderLayout(8, 0));
        JPanel realLabel = new JPanel(new FlowLayout(FlowLayout.LEFT, 3, 0));
        realLabel.add(previewMemberLabel); realLabel.add(previewUserHelpLabel);
        previewUserField.putClientProperty("JTextField.placeholderText", "真实目标/变量（; 分隔多条，| 分隔列）");
        real.add(realLabel, BorderLayout.WEST); real.add(previewUserField, BorderLayout.CENTER);
        previewMsgButton.setText("实际测试发送");
        previewMsgButton.setToolTipText("会实际调用渠道；只能发送已保存的模板，且必须再次确认");
        previewMsgButton.setEnabled(false);
        MessageEditorSupport.installChangeTracking(msgNameField, this::deferContextRefresh);
        real.add(previewMsgButton, BorderLayout.EAST);
        actions.add(real, BorderLayout.CENTER);
        messageEditPanel.add(actions, BorderLayout.SOUTH);
    }

    public static void updateContext() {
        MessageEditForm form = getInstance();
        Object account = MessageManageForm.getInstance().getAccountComboBox().getSelectedItem();
        form.context.setText("账号：" + (account == null ? "未配置" : account) +
                (form.loadedMessageId == null ? " · 新建草稿" : form.isSavedSelection(form.loadedMessageId) ? " · 已保存消息" : " · 有未保存修改"));
        form.refreshTestButton();
    }

    public static void clearDraft() {
        MessageEditForm form = getInstance();
        form.loadedMessageId = null;
        form.loadedName = "";
        form.loadedPreviewTarget = "";
        form.focusedEditor = null;
        form.msgNameField.setText("");
        form.previewUserField.setText("");
        MsgFormFactory.getMsgForm().clearAllField();
        form.loadedFields = MessageEditorSupport.fingerprint(form.msgEditorPanel);
        UndoUtil.clearHistory(form.messageEditPanel);
        updateContext();
    }

    public static void markCopy(String name) {
        MessageEditForm form = getInstance();
        form.loadedMessageId = null;
        form.loadedName = "";
        form.loadedFields = MessageEditorSupport.fingerprint(form.msgEditorPanel);
        form.loadedPreviewTarget = "";
        form.msgNameField.setText(name);
        form.previewUserField.setText("");
        updateContext();
        form.msgNameField.requestFocusInWindow();
    }

    public boolean isSavedSelection(Integer id) {
        return id != null && id.equals(loadedMessageId)
                && loadedName.equals(msgNameField.getText())
                && java.util.Objects.equals(loadedFields, MessageEditorSupport.fingerprint(msgEditorPanel));
    }

    public boolean hasUnsavedChanges() {
        if (loadedFields == null) return false;
        return !loadedName.equals(msgNameField.getText())
                || !loadedPreviewTarget.equals(previewUserField.getText())
                || !loadedFields.equals(MessageEditorSupport.fingerprint(msgEditorPanel));
    }

    public boolean confirmDiscard(Component parent) {
        if (!MessageEditorSupport.commitTableEdits(msgEditorPanel)) return false;
        if (!hasUnsavedChanges()) return true;
        Object[] choices = {"继续编辑", "放弃未保存修改"};
        return JOptionPane.showOptionDialog(parent, "当前消息有未保存修改，是否放弃？", "未保存消息",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, choices, choices[0]) == 1;
    }

    public void refreshTestButton() {
        Integer selectedId = MessageManageForm.getInstance().getListSupport().selectedId();
        previewMsgButton.setEnabled(isSavedSelection(selectedId)
                && MessageManageForm.selectedAccountId() != null
                && !Boolean.TRUE.equals(previewMsgButton.getClientProperty("wepush.test.busy")));
    }

    private boolean contextRefreshPending;
    private void deferContextRefresh() {
        if (contextRefreshPending) return;
        contextRefreshPending = true;
        SwingUtilities.invokeLater(() -> {
            contextRefreshPending = false;
            updateContext();
        });
    }

    public void setTestBusy(boolean busy) {
        previewMsgButton.putClientProperty("wepush.test.busy", busy);
        refreshTestButton();
    }

    /**
     * 初始化消息tab
     */
    public static void init(Integer msgId) {
        messageEditForm = getInstance();
        // 设置滚动条速度
        messageEditForm.getMsgEditScrollPane().getVerticalScrollBar().setUnitIncrement(15);
        messageEditForm.getMsgEditScrollPane().getVerticalScrollBar().setDoubleBuffered(true);

        if (msgId == null) {
            clearDraft();
            return;
        }
        MsgFormFactory.getMsgForm().init(msgId);
        messageEditForm.loadedMessageId = msgId;
        messageEditForm.loadedName = messageEditForm.msgNameField.getText();
        messageEditForm.loadedFields = MessageEditorSupport.fingerprint(messageEditForm.msgEditorPanel);
        messageEditForm.loadedPreviewTarget = messageEditForm.previewUserField.getText();
        UndoUtil.clearHistory(messageEditForm.messageEditPanel);
        updateContext();

        messageEditForm.getMsgSaveButton().setIcon(new FlatSVGIcon("icon/save.svg"));
        messageEditForm.getPreviewMsgButton().setIcon(new FlatSVGIcon("icon/send.svg"));
        messageEditForm.getPreviewUserHelpLabel().setIcon(new FlatSVGIcon("icon/help.svg"));
    }

    /**
     * 根据消息类型转换界面显示
     *
     * @param msgType
     */
    public static void switchMsgType(int msgType) {
        messageEditForm = getInstance();
        messageEditForm.getMsgEditorPanel().removeAll();
        messageEditForm.getMsgEditorPanel().setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        messageEditForm.loadedMessageId = null;
        messageEditForm.loadedFields = null;
        messageEditForm.focusedEditor = null;
        GridConstraints gridConstraintsRow0 = new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false);
        GridConstraints gridConstraintsRow1 = new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false);

        switch (msgType) {
            case MessageTypeEnum.MP_TEMPLATE_CODE:
                messageEditForm.getMsgEditorPanel().add(MpTemplateMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.MP_SUBSCRIBE_CODE:
                messageEditForm.getMsgEditorPanel().add(MpSubscribeMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.MA_TEMPLATE_CODE:
            case MessageTypeEnum.MA_SUBSCRIBE_CODE:
                messageEditForm.getMsgEditorPanel().add(MaSubscribeMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.KEFU_CODE:
                messageEditForm.getMsgEditorPanel().add(KefuMsgForm.getInstance().getKefuMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.KEFU_PRIORITY_CODE:
                messageEditForm.getMsgEditorPanel().setLayout(new GridLayoutManager(2, 1, new Insets(0, 0, 0, 0), -1, -1));
                messageEditForm.getMsgEditorPanel().add(KefuMsgForm.getInstance().getKefuMsgPanel(), gridConstraintsRow0);
                messageEditForm.getMsgEditorPanel().add(MpTemplateMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow1);
                break;
            case MessageTypeEnum.WX_UNIFORM_MESSAGE_CODE:
                messageEditForm.getMsgEditorPanel().setLayout(new GridLayoutManager(2, 1, new Insets(0, 0, 0, 0), -1, -1));
                messageEditForm.getMsgEditorPanel().add(MaSubscribeMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                messageEditForm.getMsgEditorPanel().add(MpTemplateMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow1);
                break;
            case MessageTypeEnum.KS_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(KsYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.ALI_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(AliYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.TX_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(TxYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.TX_YUN_3_CODE:
                messageEditForm.getMsgEditorPanel().add(TxYun3MsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.QI_NIU_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(QiNiuYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.NETEASE_YUN_XIN_CODE:
                messageEditForm.getMsgEditorPanel().add(NeteaseYunXinMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.ZHENZI_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(ZhenziYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.LUOSIMAO_CODE:
                messageEditForm.getMsgEditorPanel().add(LuosimaoMsgForm.getInstance().getLuosimaoMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.JIGUANG_CODE:
                messageEditForm.getMsgEditorPanel().add(JiguangMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.JIGUANG_PUSH_CODE:
                messageEditForm.getMsgEditorPanel().add(JiguangPushMsgForm.getInstance().getPushMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.UP_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(UpYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.HW_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(HwYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.YUN_PIAN_CODE:
                messageEditForm.getMsgEditorPanel().add(YunpianMsgForm.getInstance().getYunpianMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.EMAIL_CODE:
                messageEditForm.getMsgEditorPanel().add(MailMsgForm.getInstance().getMailPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.WX_CP_CODE:
                messageEditForm.getMsgEditorPanel().add(WxCpMsgForm.getInstance().getWxCpMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.HTTP_CODE:
                messageEditForm.getMsgEditorPanel().add(HttpMsgForm.getInstance().getHttpPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.DING_CODE:
                messageEditForm.getMsgEditorPanel().add(DingMsgForm.getInstance().getDingMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.FEISHU_CODE:
                messageEditForm.getMsgEditorPanel().add(FeishuMsgForm.getInstance().getFeishuMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.BD_YUN_CODE:
                messageEditForm.getMsgEditorPanel().add(BdYunMsgForm.getInstance().getTemplateMsgPanel(), gridConstraintsRow0);
                break;
            case MessageTypeEnum.CARRIER_SMS_CODE:
                messageEditForm.getMsgEditorPanel().add(CarrierSmsMsgForm.getInstance().getMainPanel(), gridConstraintsRow0);
                break;
            default:
                break;
        }

        MessageEditorSupport.installVariables(messageEditForm.msgEditorPanel, editor -> messageEditForm.focusedEditor = editor);
        MessageEditorSupport.installChangeTracking(messageEditForm.msgEditorPanel, messageEditForm::deferContextRefresh);
        messageEditForm.msgEditorPanel.revalidate();
        messageEditForm.msgEditorPanel.repaint();
        messageEditForm.previewMsgButton.setText(msgType == MessageTypeEnum.HTTP_CODE ? "实际发送请求" : "实际测试发送");
        messageEditForm.getMsgSaveButton().setIcon(new FlatSVGIcon("icon/save.svg"));
        messageEditForm.getPreviewMsgButton().setIcon(new FlatSVGIcon("icon/send.svg"));
        messageEditForm.getPreviewUserHelpLabel().setIcon(new FlatSVGIcon("icon/help.svg"));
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
        final JPanel panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        messageEditPanel = new JPanel();
        messageEditPanel.setLayout(new GridLayoutManager(3, 1, new Insets(10, 0, 10, 10), -1, -1));
        messageEditPanel.setMaximumSize(new Dimension(-1, -1));
        messageEditPanel.setMinimumSize(new Dimension(-1, -1));
        messageEditPanel.setPreferredSize(new Dimension(-1, -1));
        panel1.add(messageEditPanel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(2, 2, new Insets(0, 0, 0, 0), -1, -1));
        messageEditPanel.add(panel2, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        panel2.add(panel3, new GridConstraints(0, 0, 1, 2, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        msgTypeName = new JLabel();
        Font msgTypeNameFont = this.$$$getFont$$$(null, -1, 28, msgTypeName.getFont());
        if (msgTypeNameFont != null) msgTypeName.setFont(msgTypeNameFont);
        msgTypeName.setForeground(new Color(-276358));
        msgTypeName.setText("消息类型");
        panel3.add(msgTypeName, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        msgNameLabel = new JLabel();
        Font msgNameLabelFont = this.$$$getFont$$$(null, Font.BOLD, -1, msgNameLabel.getFont());
        if (msgNameLabelFont != null) msgNameLabel.setFont(msgNameLabelFont);
        msgNameLabel.setText("消息名称 *");
        msgNameLabel.setToolTipText("给本次推送任务起个名字");
        panel2.add(msgNameLabel, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        msgNameField = new JTextField();
        msgNameField.setToolTipText("给本次推送任务起个名字");
        panel2.add(msgNameField, new GridConstraints(1, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_FIXED, null, new Dimension(150, -1), null, 0, false));
        final JPanel panel4 = new JPanel();
        panel4.setLayout(new GridLayoutManager(1, 5, new Insets(0, 0, 0, 0), -1, -1));
        messageEditPanel.add(panel4, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        previewMemberLabel = new JLabel();
        previewMemberLabel.setText("预览用户");
        previewMemberLabel.setToolTipText("多个以半角分号分隔");
        panel4.add(previewMemberLabel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        previewUserField = new JTextField();
        previewUserField.setToolTipText("多个以半角分号分隔");
        panel4.add(previewUserField, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_FIXED, null, new Dimension(150, -1), null, 0, false));
        previewMsgButton = new JButton();
        previewMsgButton.setText("预览");
        panel4.add(previewMsgButton, new GridConstraints(0, 3, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        msgSaveButton = new JButton();
        msgSaveButton.setText("保存");
        panel4.add(msgSaveButton, new GridConstraints(0, 4, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        previewUserHelpLabel = new JLabel();
        previewUserHelpLabel.setText("");
        panel4.add(previewUserHelpLabel, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        msgEditScrollPane = new JScrollPane();
        messageEditPanel.add(msgEditScrollPane, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        msgEditorPanel = new JPanel();
        msgEditorPanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1, true, false));
        msgEditScrollPane.setViewportView(msgEditorPanel);
        msgNameLabel.setLabelFor(msgNameField);
        previewMemberLabel.setLabelFor(previewUserField);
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

}
