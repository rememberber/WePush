package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.ui.component.UpdateInstallPromptPanel;
import com.fangxuele.tool.push.ui.component.ClassicUi;
import com.fangxuele.tool.push.ui.component.WindowLayoutState;
import com.fangxuele.tool.push.util.SystemUtil;
import com.formdev.flatlaf.util.SystemInfo;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import lombok.Getter;

import javax.swing.*;
import javax.swing.plaf.FontUIResource;
import javax.swing.text.StyleContext;
import java.awt.*;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.Locale;

/**
 * <pre>
 * 主界面
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2017/6/7.
 */
@Getter
public class MainWindow {
    private JPanel mainPanel;
    private JTabbedPane tabbedPane;
    private JSplitPane messagePanel;
    private JPanel messageEditPanel;
    private JPanel messageManagePanel;
    private JPanel messageTypePanel;
    private JSplitPane accountPanel;
    private JPanel accountManagePanel;
    private JPanel accountEditPanel;
    private JSplitPane peoplePanel;
    private JPanel peopleManagePanel;
    private JPanel peopleEditPanel;
    private JPanel taskPanel;
    private JPanel aboutPanel;
    private WorkbenchPanel workbench;
    private JPanel navigation;
    private WindowLayoutState layoutState;
    public static final int HOME_TAB = 0, CHANNEL_TAB = 1, ACCOUNT_TAB = 2, MESSAGE_TAB = 3,
            PEOPLE_TAB = 4, TASK_TAB = 5, WORKBENCH_TAB = 6;

    private static MainWindow mainWindow;

    private MainWindow() {
    }

    public static MainWindow getInstance() {
        if (mainWindow == null) {
            mainWindow = new MainWindow();
        }
        return mainWindow;
    }

    private static final GridConstraints GRID_CONSTRAINTS = new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, new Dimension(200, 200), null, 0, false);

    public void init() {
        mainWindow = getInstance();
        mainWindow.getMainPanel().updateUI();

        // 主区域：页签 + 底部「新版本已就绪」安装提示
        mainPanel.removeAll();
        mainPanel.setLayout(new BorderLayout());
        if (SystemUtil.isMacOs() && SystemInfo.isMacFullWindowContentSupported) {
            mainPanel.setBorder(BorderFactory.createEmptyBorder(25, 0, 0, 0));
        }
        mainPanel.add(tabbedPane, BorderLayout.CENTER);
        mainPanel.add(new UpdateInstallPromptPanel(), BorderLayout.SOUTH);

        mainWindow.getAboutPanel().add(AboutForm.getInstance().getAboutPanel(), GRID_CONSTRAINTS);
        mainWindow.getAccountPanel().setDividerLocation((int) (App.mainFrame.getWidth() / 5));
        mainWindow.getMessagePanel().setDividerLocation((int) (App.mainFrame.getWidth() / 5));
        mainWindow.getPeoplePanel().setDividerLocation((int) (App.mainFrame.getWidth() / 5));
        mainWindow.getAccountManagePanel().add(AccountManageForm.getInstance().getAccountManagePanel(), GRID_CONSTRAINTS);
        mainWindow.getAccountEditPanel().add(AccountEditForm.getInstance().getAccountEditPanel(), GRID_CONSTRAINTS);
        mainWindow.getMessageEditPanel().add(MessageEditForm.getInstance().getMessageEditPanel(), GRID_CONSTRAINTS);
        mainWindow.getMessageManagePanel().add(MessageManageForm.getInstance().getMessageManagePanel(), GRID_CONSTRAINTS);
        mainWindow.getPeopleManagePanel().add(PeopleManageForm.getInstance().getPeopleManagePanel(), GRID_CONSTRAINTS);
        mainWindow.getPeopleEditPanel().add(PeopleEditForm.getInstance().getMainPanel(), GRID_CONSTRAINTS);
        mainWindow.getTaskPanel().add(TaskForm.getInstance().getMainPanel(), GRID_CONSTRAINTS);
        mainWindow.getMessageTypePanel().setMinimumSize(new Dimension(0, 0));
        mainWindow.getMessageTypePanel().add(MessageTypeForm.getInstance().getMessageTypePanel(), GRID_CONSTRAINTS);
        // Keep original home and all existing component indices (0–5).
        if (workbench == null) {
            workbench = new WorkbenchPanel(tabbedPane);
            tabbedPane.addTab("工作台", workbench);
            tabbedPane.setToolTipTextAt(WORKBENCH_TAB, "只读本地摘要与离线安全演练");
            configureNavigation();
        }
        layoutState = new WindowLayoutState(App.mainFrame);
        layoutState.addDivider("account", accountPanel, .25);
        layoutState.addDivider("message", messagePanel, .25);
        layoutState.addDivider("people", peoplePanel, .25);
        layoutState.addDivider("task", TaskForm.getInstance().getMainSplitPane(), .5);
        layoutState.install();
        mainWindow.getMainPanel().updateUI();
    }

    private void configureNavigation() {
        navigation = ClassicUi.panel(new BorderLayout(0, 8), 10);
        JPanel items = ClassicUi.column();
        JLabel heading = ClassicUi.heading("推送流程");
        heading.setAlignmentX(Component.LEFT_ALIGNMENT);
        items.add(heading);
        items.add(Box.createVerticalStrut(12));
        String[] labels = {"首页", "① 选择渠道", "② 设置账号", "③ 编辑消息", "④ 准备人群", "⑤ 推送任务", "工作台"};
        JToggleButton[] buttons = new JToggleButton[labels.length];
        ButtonGroup group = new ButtonGroup();
        int modifier = Toolkit.getDefaultToolkit().getMenuShortcutKeyMaskEx() | InputEvent.ALT_DOWN_MASK;
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            JToggleButton button = new JToggleButton(labels[i]);
            button.setHorizontalAlignment(SwingConstants.LEADING);
            button.setAlignmentX(Component.LEFT_ALIGNMENT);
            button.setMaximumSize(new Dimension(Integer.MAX_VALUE, button.getPreferredSize().height + 6));
            button.getAccessibleContext().setAccessibleDescription("打开" + labels[i]);
            button.setToolTipText("打开" + labels[i]);
            button.addActionListener(e -> tabbedPane.setSelectedIndex(index));
            group.add(button);
            items.add(button);
            items.add(Box.createVerticalStrut(5));
            buttons[i] = button;
            String action = "classic.navigate." + index;
            mainPanel.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).put(KeyStroke.getKeyStroke(KeyEvent.VK_1 + i, modifier), action);
            mainPanel.getActionMap().put(action, new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent e) {
                    tabbedPane.setSelectedIndex(index);
                }
            });
        }
        items.add(Box.createVerticalGlue());
        navigation.add(items, BorderLayout.NORTH);
        mainPanel.add(navigation, BorderLayout.WEST);
        Runnable update = () -> {
            int selected = tabbedPane.getSelectedIndex();
            if (selected >= 0 && selected < buttons.length) {
                buttons[selected].setSelected(true);
                boolean showSidebar = selected != HOME_TAB && mainPanel.getWidth() >= 1180;
                navigation.setVisible(showSidebar);
                workbench.setSidebarVisible(showSidebar);
            }
        };
        tabbedPane.addChangeListener(e -> {
            update.run();
            if (tabbedPane.getSelectedIndex() == WORKBENCH_TAB) workbench.refresh();
            if (tabbedPane.getSelectedIndex() == CHANNEL_TAB) MessageTypeForm.getInstance().refreshAvailability();
        });
        mainPanel.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { update.run(); }
        });
        update.run();
    }

    public void saveLayout() {
        if (layoutState != null) layoutState.saveNow();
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
        mainPanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        mainPanel.setMinimumSize(new Dimension(-1, -1));
        tabbedPane = new JTabbedPane();
        tabbedPane.setDoubleBuffered(true);
        Font tabbedPaneFont = this.$$$getFont$$$(null, -1, -1, tabbedPane.getFont());
        if (tabbedPaneFont != null) tabbedPane.setFont(tabbedPaneFont);
        tabbedPane.setTabLayoutPolicy(1);
        mainPanel.add(tabbedPane, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, new Dimension(200, 200), null, 0, false));
        aboutPanel = new JPanel();
        aboutPanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        tabbedPane.addTab("WePush", aboutPanel);
        messageTypePanel = new JPanel();
        messageTypePanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        messageTypePanel.setMinimumSize(new Dimension(-1, -1));
        tabbedPane.addTab("①选择消息类型", messageTypePanel);
        accountPanel = new JSplitPane();
        accountPanel.setContinuousLayout(true);
        accountPanel.setDividerLocation(250);
        accountPanel.setDividerSize(10);
        tabbedPane.addTab("②设置账号", accountPanel);
        accountManagePanel = new JPanel();
        accountManagePanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        accountPanel.setLeftComponent(accountManagePanel);
        accountEditPanel = new JPanel();
        accountEditPanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        accountPanel.setRightComponent(accountEditPanel);
        messagePanel = new JSplitPane();
        messagePanel.setContinuousLayout(true);
        messagePanel.setDividerLocation(250);
        messagePanel.setDividerSize(10);
        messagePanel.setDoubleBuffered(true);
        messagePanel.setLastDividerLocation(-1);
        messagePanel.setMinimumSize(new Dimension(-1, -1));
        tabbedPane.addTab("③编辑消息", messagePanel);
        messageEditPanel = new JPanel();
        messageEditPanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        messageEditPanel.setMaximumSize(new Dimension(-1, -1));
        messageEditPanel.setMinimumSize(new Dimension(-1, -1));
        messageEditPanel.setPreferredSize(new Dimension(-1, -1));
        messagePanel.setRightComponent(messageEditPanel);
        messageManagePanel = new JPanel();
        messageManagePanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        messageManagePanel.setMaximumSize(new Dimension(-1, -1));
        messageManagePanel.setMinimumSize(new Dimension(-1, -1));
        messageManagePanel.setPreferredSize(new Dimension(280, -1));
        messagePanel.setLeftComponent(messageManagePanel);
        peoplePanel = new JSplitPane();
        peoplePanel.setContinuousLayout(true);
        peoplePanel.setDividerLocation(250);
        peoplePanel.setDividerSize(10);
        tabbedPane.addTab("④准备目标人群", peoplePanel);
        peopleManagePanel = new JPanel();
        peopleManagePanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        peoplePanel.setLeftComponent(peopleManagePanel);
        peopleEditPanel = new JPanel();
        peopleEditPanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        peoplePanel.setRightComponent(peopleEditPanel);
        taskPanel = new JPanel();
        taskPanel.setLayout(new GridLayoutManager(1, 1, new Insets(0, 0, 0, 0), -1, -1));
        tabbedPane.addTab("⑤推送任务", taskPanel);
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

}
