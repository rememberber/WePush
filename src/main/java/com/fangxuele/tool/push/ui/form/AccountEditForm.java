package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.ui.form.account.AccountFormFactory;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import com.fangxuele.tool.push.ui.form.account.IAccountForm;
import com.fangxuele.tool.push.util.UndoUtil;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import lombok.Getter;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import javax.swing.text.StyleContext;
import java.awt.*;
import java.util.Locale;

/**
 * <pre>
 * AccountEditForm
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2021/3/19.
 */
@Getter
public class AccountEditForm {
    private JPanel accountEditPanel;
    private JLabel accountNameLabel;
    private JTextField accountNameField;
    private JButton accountSaveButton;
    private JPanel accountEditorPanel;
    private JScrollPane accountEditScrollPane;

    private final JLabel context = new JLabel("新建账号");
    private final JLabel guidance = new JLabel("填写当前渠道的账号配置；保存后可进入消息步骤。");
    private final JCheckBox revealSecrets = new JCheckBox("显示敏感字段");
    private String loadedAccountName;
    private String loadedFields;
    private final java.util.Map<JPasswordField, Character> echoChars = new java.util.WeakHashMap<>();
    private static AccountEditForm accountEditForm;

    private AccountEditForm() {
        buildModernLayout();
        UndoUtil.register(this);
    }

    public static AccountEditForm getInstance() {
        if (accountEditForm == null) {
            accountEditForm = new AccountEditForm();
        }
        return accountEditForm;
    }

    private void buildModernLayout() {
        accountEditPanel.removeAll();
        accountEditPanel.setLayout(new BorderLayout(0, 10));
        accountEditPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JPanel header = new JPanel(new BorderLayout(0, 6));
        context.setFont(context.getFont().deriveFont(Font.BOLD, context.getFont().getSize2D() + 4));
        header.add(context, BorderLayout.NORTH);
        JPanel name = new JPanel(new BorderLayout(8, 0));
        name.add(accountNameLabel, BorderLayout.WEST);
        name.add(accountNameField, BorderLayout.CENTER);
        accountNameField.putClientProperty("JTextField.placeholderText", "例如：生产通知账号");
        header.add(name, BorderLayout.CENTER);
        header.add(guidance, BorderLayout.SOUTH);
        accountEditPanel.add(header, BorderLayout.NORTH);
        accountEditScrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        accountEditPanel.add(accountEditScrollPane, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        actions.add(revealSecrets);
        JButton next = new JButton("前往消息 →");
        next.addActionListener(e -> MainWindow.getInstance().getTabbedPane().setSelectedComponent(MainWindow.getInstance().getMessagePanel()));
        actions.add(next); actions.add(accountSaveButton);
        accountEditPanel.add(actions, BorderLayout.SOUTH);
        revealSecrets.setToolTipText("仅临时显示当前账号字段。切换账号或渠道会重新遮盖。");
        revealSecrets.addActionListener(e -> setSecretVisibility(revealSecrets.isSelected()));
        accountEditPanel.addHierarchyListener(e -> {
            if ((e.getChangeFlags() & java.awt.event.HierarchyEvent.SHOWING_CHANGED) != 0 && !accountEditPanel.isShowing()) {
                revealSecrets.setSelected(false);
                setSecretVisibility(false);
            }
        });
    }

    private void setSecretVisibility(boolean visible) {
        for (JPasswordField field : echoChars.keySet()) {
            Character original = echoChars.get(field);
            field.setEchoChar(visible ? (char) 0 : original == null || original == 0 ? '•' : original);
        }
    }
    private void updateSecretFields(Component component) {
        if (component instanceof JPasswordField field) {
            echoChars.putIfAbsent(field, field.getEchoChar());
            field.setEchoChar(echoChars.get(field) == 0 ? '•' : echoChars.get(field));
        }
        if (component instanceof Container container)
            for (Component child : container.getComponents()) updateSecretFields(child);
    }
    private void resetSecretVisibility() {
        revealSecrets.setSelected(false);
        setSecretVisibility(false);
        echoChars.clear();
        updateSecretFields(accountEditorPanel);
        revealSecrets.setEnabled(!echoChars.isEmpty());
    }

    public boolean hasUnsavedChanges() {
        return loadedFields != null && (!java.util.Objects.equals(loadedAccountName == null ? "" : loadedAccountName, accountNameField.getText())
                || !loadedFields.equals(com.fangxuele.tool.push.ui.component.MessageEditorSupport.fingerprint(accountEditorPanel)));
    }

    public boolean confirmDiscard(Component parent) {
        if (!hasUnsavedChanges()) return true;
        Object[] choices = {"继续编辑", "放弃未保存修改"};
        return JOptionPane.showOptionDialog(parent, "当前账号有未保存修改，是否放弃？", "未保存账号",
                JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null, choices, choices[0]) == 1;
    }

    public static void markCopy(String name) {
        AccountEditForm form = getInstance();
        form.loadedAccountName = null;
        form.accountNameField.setText(name);
        form.context.setText(MessageTypeEnum.getName(App.config.getMsgType()) + " · 副本草稿");
        form.resetSecretVisibility();
        form.accountNameField.requestFocusInWindow();
    }

    /**
     * 初始化tab
     */
    public static void init(String selectedAccountName) {
        accountEditForm = getInstance();
        // 设置滚动条速度
        accountEditForm.getAccountEditScrollPane().getVerticalScrollBar().setUnitIncrement(15);
        accountEditForm.getAccountEditScrollPane().getVerticalScrollBar().setDoubleBuffered(true);

        accountEditForm.getAccountNameField().setText(selectedAccountName);
        accountEditForm.context.setText(MessageTypeEnum.getName(App.config.getMsgType()) +
                (selectedAccountName == null ? " · 新建账号" : " · 正在编辑账号"));
        IAccountForm accountForm = AccountFormFactory.getAccountForm();
        accountForm.clear();
        accountForm.init(selectedAccountName);
        accountEditForm.resetSecretVisibility();
        accountEditForm.loadedAccountName = selectedAccountName;
        accountEditForm.loadedFields = com.fangxuele.tool.push.ui.component.MessageEditorSupport.fingerprint(accountEditForm.accountEditorPanel);
        UndoUtil.clearHistory(accountEditForm.accountEditPanel);

        accountEditForm.getAccountSaveButton().setIcon(new FlatSVGIcon("icon/save.svg"));
    }

    /**
     * 清空表单
     */
    public static void clear() {
        init(null);
    }

    public static void switchMainPanel() {
        accountEditForm = getInstance();
        accountEditForm.loadedAccountName = null;
        accountEditForm.loadedFields = null;
        accountEditForm.getAccountEditorPanel().removeAll();
        GridConstraints gridConstraintsRow0 = new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false);
        accountEditForm.getAccountEditorPanel().add(AccountFormFactory.getAccountMainPanelAndInit(null), gridConstraintsRow0);
        accountEditForm.getAccountEditorPanel().revalidate();
        accountEditForm.getAccountEditorPanel().repaint();
        accountEditForm.resetSecretVisibility();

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
        accountEditPanel = new JPanel();
        accountEditPanel.setLayout(new GridLayoutManager(3, 1, new Insets(10, 0, 10, 10), -1, -1));
        accountEditPanel.setMaximumSize(new Dimension(-1, -1));
        accountEditPanel.setMinimumSize(new Dimension(-1, -1));
        accountEditPanel.setPreferredSize(new Dimension(-1, -1));
        panel1.add(accountEditPanel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JPanel panel2 = new JPanel();
        panel2.setLayout(new GridLayoutManager(1, 2, new Insets(0, 0, 0, 0), -1, -1));
        accountEditPanel.add(panel2, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        accountNameLabel = new JLabel();
        Font accountNameLabelFont = this.$$$getFont$$$(null, Font.BOLD, -1, accountNameLabel.getFont());
        if (accountNameLabelFont != null) accountNameLabel.setFont(accountNameLabelFont);
        accountNameLabel.setText("账号名称 *");
        accountNameLabel.setToolTipText("");
        panel2.add(accountNameLabel, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        accountNameField = new JTextField();
        accountNameField.setToolTipText("");
        panel2.add(accountNameField, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_FIXED, null, new Dimension(150, -1), null, 0, false));
        final JPanel panel3 = new JPanel();
        panel3.setLayout(new GridLayoutManager(1, 2, new Insets(0, 0, 0, 0), -1, -1));
        accountEditPanel.add(panel3, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        accountSaveButton = new JButton();
        accountSaveButton.setText("保存");
        panel3.add(accountSaveButton, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        panel3.add(spacer1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        accountEditScrollPane = new JScrollPane();
        accountEditPanel.add(accountEditScrollPane, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        accountEditorPanel = new JPanel();
        accountEditorPanel.setLayout(new GridLayoutManager(1, 1, new Insets(5, 5, 0, 5), -1, -1, true, false));
        accountEditScrollPane.setViewportView(accountEditorPanel);
        accountNameLabel.setLabelFor(accountNameField);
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
