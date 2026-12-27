package com.fangxuele.tool.push.ui.form;

import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import com.fangxuele.tool.push.ui.component.ClassicUi;
import com.fangxuele.tool.push.ui.component.ClassicUiSnapshot;
import com.formdev.flatlaf.extras.FlatSVGIcon;
import com.intellij.uiDesigner.core.GridConstraints;
import com.intellij.uiDesigner.core.GridLayoutManager;
import com.intellij.uiDesigner.core.Spacer;
import lombok.Getter;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.util.*;
import java.util.List;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;

/**
 * <pre>
 * MessageTypeForm
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/5/7.
 */
@Getter
public class MessageTypeForm {
    private JPanel messageTypePanel;
    private JRadioButton mpTemplateRadioButton;
    private JRadioButton maTemplateRadioButton;
    private JRadioButton kefuRadioButton;
    private JRadioButton kefuPriorityRadioButton;
    private JRadioButton aliYunRadioButton;
    private JRadioButton txYunRadioButton;
    private JRadioButton yunPianRadioButton;
    private JRadioButton upYunRadioButton;
    private JRadioButton hwYunRadioButton;
    private JRadioButton eMailRadioButton;
    private JPanel msgTypeListPanel;
    private JRadioButton 网易云信短信RadioButton;
    private JRadioButton 榛子云短信RadioButton;
    private JRadioButton luosimao短信RadioButton;
    private JRadioButton 极光短信RadioButton;
    private JRadioButton 极光推送RadioButton;
    private JRadioButton wxCpRadioButton;
    private JRadioButton dingRadioButton;
    private JScrollPane messageTypeScrollPane;
    private JLabel kefuPriorityTipsLabel;
    private JRadioButton httpRadioButton;
    private JRadioButton qiniuRadioButton;
    private JRadioButton bdYunRadioButton;
    private JRadioButton wxUniformMessageRadioButton;
    private JRadioButton maSubscribeRadioButton;
    private JRadioButton mpSubscribeRadioButton;
    private JRadioButton txYun3RadioButton;
    private JRadioButton feishuRadioButton;
    private JRadioButton carrierSmsRadioButton;

    private static MessageTypeForm messageTypeForm;

    private JRadioButton ksYunRadioButton;

    private final Map<Integer, JRadioButton> channels = new LinkedHashMap<>();
    private final Map<Integer, String> categories = new LinkedHashMap<>();
    private final Set<Integer> favoriteChannels = new LinkedHashSet<>();
    private Map<Integer, Integer> configured = Map.of();
    private boolean availabilityKnown;
    private final ButtonGroup channelGroup = new ButtonGroup();
    private JTextField channelSearch;
    private JCheckBox favoriteOnly;
    private JLabel channelSummary;
    private SwingWorker<Map<Integer, Integer>, Void> availabilityWorker;

    private MessageTypeForm() {
        ksYunRadioButton = new JRadioButton("金山云短信");
        register("微信消息", MessageTypeEnum.MP_TEMPLATE_CODE, mpTemplateRadioButton);
        register("微信消息", MessageTypeEnum.MP_SUBSCRIBE_CODE, mpSubscribeRadioButton);
        register("微信消息", MessageTypeEnum.MA_TEMPLATE_CODE, maTemplateRadioButton);
        register("微信消息", MessageTypeEnum.MA_SUBSCRIBE_CODE, maSubscribeRadioButton);
        register("微信消息", MessageTypeEnum.KEFU_CODE, kefuRadioButton);
        register("微信消息", MessageTypeEnum.KEFU_PRIORITY_CODE, kefuPriorityRadioButton);
        register("微信消息", MessageTypeEnum.WX_UNIFORM_MESSAGE_CODE, wxUniformMessageRadioButton);
        register("企业协作", MessageTypeEnum.WX_CP_CODE, wxCpRadioButton);
        register("企业协作", MessageTypeEnum.DING_CODE, dingRadioButton);
        register("企业协作", MessageTypeEnum.FEISHU_CODE, feishuRadioButton);
        register("短信", MessageTypeEnum.ALI_YUN_CODE, aliYunRadioButton);
        register("短信", MessageTypeEnum.TX_YUN_3_CODE, txYun3RadioButton);
        register("短信", MessageTypeEnum.TX_YUN_CODE, txYunRadioButton);
        register("短信", MessageTypeEnum.HW_YUN_CODE, hwYunRadioButton);
        register("短信", MessageTypeEnum.KS_YUN_CODE, ksYunRadioButton);
        register("短信", MessageTypeEnum.BD_YUN_CODE, bdYunRadioButton);
        register("短信", MessageTypeEnum.YUN_PIAN_CODE, yunPianRadioButton);
        register("短信", MessageTypeEnum.UP_YUN_CODE, upYunRadioButton);
        register("短信", MessageTypeEnum.QI_NIU_YUN_CODE, qiniuRadioButton);
        register("短信", MessageTypeEnum.NETEASE_YUN_XIN_CODE, 网易云信短信RadioButton);
        register("短信", MessageTypeEnum.ZHENZI_YUN_CODE, 榛子云短信RadioButton);
        register("短信", MessageTypeEnum.LUOSIMAO_CODE, luosimao短信RadioButton);
        register("短信", MessageTypeEnum.JIGUANG_CODE, 极光短信RadioButton);
        register("短信", MessageTypeEnum.CARRIER_SMS_CODE, carrierSmsRadioButton);
        register("应用推送", MessageTypeEnum.JIGUANG_PUSH_CODE, 极光推送RadioButton);
        register("通用集成", MessageTypeEnum.EMAIL_CODE, eMailRadioButton);
        register("通用集成", MessageTypeEnum.HTTP_CODE, httpRadioButton);
        String saved = App.config.getProps("classic.channel.favorites");
        if (saved != null) for (String code : saved.split(",")) {
            try { int id = Integer.parseInt(code.trim()); if (channels.containsKey(id)) favoriteChannels.add(id); }
            catch (NumberFormatException ignored) {}
        }
        buildChannelBrowser();
    }

    private void register(String category, int code, JRadioButton button) {
        channels.put(code, button);
        categories.put(code, category);
        channelGroup.add(button);
        button.getAccessibleContext().setAccessibleDescription("选择" + button.getText() + "渠道");
        if (code == MessageTypeEnum.TX_YUN_CODE || code == MessageTypeEnum.MA_TEMPLATE_CODE)
            button.setToolTipText("旧版接口：是否可用取决于服务商现行规则，优先核对官方文档");
    }

    /** Existing radio instances and message-type codes are intentionally retained. */
    public Map<Integer, JRadioButton> channelButtons() { return Collections.unmodifiableMap(channels); }

    /** Restore only the visual selection after a cancelled channel switch.
     * Never reinitialize editors or overwrite unsaved drafts. */
    public void restoreChannelSelection(int code) {
        channelGroup.clearSelection();
        JRadioButton previous = channels.get(code);
        if (previous != null) previous.setSelected(true);
        rebuildChannelRows();
    }

    private void buildChannelBrowser() {
        messageTypePanel.removeAll();
        messageTypePanel.setLayout(new BorderLayout(0, 10));
        messageTypePanel.setMinimumSize(new Dimension(0, 0));
        messageTypePanel.setPreferredSize(new Dimension(500, 400));
        messageTypePanel.setBorder(BorderFactory.createEmptyBorder(14, 16, 14, 16));
        JPanel heading = new JPanel(new BorderLayout(0, 7));
        heading.setMinimumSize(new Dimension(0, 0));
        heading.add(ClassicUi.heading("选择消息渠道"), BorderLayout.NORTH);
        JPanel filters = new JPanel(new BorderLayout(8, 0));
        channelSearch = new JTextField(16);
        channelSearch.setMinimumSize(new Dimension(0, channelSearch.getPreferredSize().height));
        channelSearch.putClientProperty("JTextField.placeholderText", "搜索渠道，例如 微信、短信、HTTP");
        channelSearch.getAccessibleContext().setAccessibleName("搜索渠道");
        favoriteOnly = new JCheckBox("仅收藏");
        favoriteOnly.addActionListener(e -> rebuildChannelRows());
        filters.add(channelSearch);
        filters.add(favoriteOnly, BorderLayout.EAST);
        heading.add(filters, BorderLayout.CENTER);
        channelSearch.getDocument().addDocumentListener(new DocumentListener() {
            public void insertUpdate(DocumentEvent e) { rebuildChannelRows(); }
            public void removeUpdate(DocumentEvent e) { rebuildChannelRows(); }
            public void changedUpdate(DocumentEvent e) { rebuildChannelRows(); }
        });
        channelSummary = new JLabel();
        heading.add(channelSummary, BorderLayout.SOUTH);
        messageTypePanel.add(heading, BorderLayout.NORTH);
        msgTypeListPanel.removeAll();
        msgTypeListPanel = new ChannelListPanel();
        msgTypeListPanel.setLayout(new BoxLayout(msgTypeListPanel, BoxLayout.Y_AXIS));
        messageTypeScrollPane.setBorder(BorderFactory.createEmptyBorder());
        messageTypeScrollPane.setMinimumSize(new Dimension(0, 0));
        messageTypeScrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        messageTypeScrollPane.setViewportView(msgTypeListPanel);
        messageTypePanel.add(messageTypeScrollPane, BorderLayout.CENTER);
        JPanel footer = new JPanel(new BorderLayout(0, 4));
        footer.add(ClassicUi.description("WePush 是各类官方 SDK 的实现。使用前请核对服务商规则、频率和接口状态。已建账号不表示认证或连通性已验证。"), BorderLayout.CENTER);
        JPanel footerActions = new JPanel(new FlowLayout(FlowLayout.TRAILING, 0, 0));
        footerActions.add(ClassicUi.button("下一步：设置账号", "打开账号设置步骤，不会发送消息",
                () -> MainWindow.getInstance().getTabbedPane().setSelectedIndex(2)));
        footer.add(footerActions, BorderLayout.SOUTH);
        messageTypePanel.add(footer, BorderLayout.SOUTH);
        rebuildChannelRows();
    }

    /** Width tracks its viewport, so the badges/favorite controls stay on screen. */
    private static final class ChannelListPanel extends JPanel implements Scrollable {
        @Override public Dimension getPreferredScrollableViewportSize() { return new Dimension(480, 360); }
        @Override public int getScrollableUnitIncrement(Rectangle visible, int orientation, int direction) { return 16; }
        @Override public int getScrollableBlockIncrement(Rectangle visible, int orientation, int direction) {
            return Math.max(16, visible.height - 32);
        }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }
    }

    private void rebuildChannelRows() {
        String query = channelSearch.getText().strip().toLowerCase(Locale.ROOT);
        msgTypeListPanel.removeAll();
        String lastCategory = null;
        int visible = 0;
        for (var entry : channels.entrySet()) {
            int code = entry.getKey();
            JRadioButton radio = entry.getValue();
            String category = categories.get(code);
            if ((favoriteOnly.isSelected() && !favoriteChannels.contains(code)) ||
                    !(radio.getText() + " " + category + " " + MessageTypeEnum.getName(code))
                            .toLowerCase(Locale.ROOT).contains(query)) continue;
            if (!category.equals(lastCategory)) {
                JLabel header = ClassicUi.heading(category);
                header.setBorder(BorderFactory.createEmptyBorder(10, 3, 4, 3));
                header.setAlignmentX(Component.LEFT_ALIGNMENT);
                msgTypeListPanel.add(header);
                lastCategory = category;
            }
            JPanel row = new JPanel(new BorderLayout(8, 0)) {
                @Override public Dimension getMaximumSize() {
                    return new Dimension(Integer.MAX_VALUE, getPreferredSize().height);
                }
            };
            row.setBorder(BorderFactory.createEmptyBorder(3, 6, 3, 6));
            JPanel title = new JPanel(new FlowLayout(FlowLayout.LEADING, 4, 0));
            title.add(radio);
            if (code == MessageTypeEnum.KEFU_PRIORITY_CODE) {
                title.add(kefuPriorityTipsLabel);
                JButton help = ClassicUi.button("说明", "客服优先发送方式说明",
                        () -> JOptionPane.showMessageDialog(messageTypePanel,
                                "先尝试客服消息；失败再尝试模板消息。需同时配置两种消息。", "客服消息优先", JOptionPane.INFORMATION_MESSAGE));
                title.add(help);
            }
            row.add(title, BorderLayout.CENTER);
            JPanel status = new JPanel(new FlowLayout(FlowLayout.TRAILING, 5, 0));
            JLabel availability = new JLabel(!radio.isEnabled() ? "暂不可用" : !availabilityKnown ? "账号状态待查询" :
                    configured.getOrDefault(code, 0) > 0 ? "已建账号 " + configured.get(code) : "待设置账号");
            availability.setToolTipText("本地账号数量；不代表已验证服务商接口");
            status.add(availability);
            boolean favorite = favoriteChannels.contains(code);
            JButton star = ClassicUi.button(favorite ? "★ 收藏" : "☆ 收藏",
                    favorite ? "取消收藏 " + radio.getText() : "收藏 " + radio.getText(), () -> {
                        if (!favoriteChannels.add(code)) favoriteChannels.remove(code);
                        App.config.setProps("classic.channel.favorites", favoriteChannels.stream().map(String::valueOf)
                                .collect(java.util.stream.Collectors.joining(",")));
                        App.config.save();
                        rebuildChannelRows();
                    });
            status.add(star);
            row.add(status, BorderLayout.EAST);
            row.setAlignmentX(Component.LEFT_ALIGNMENT);

            msgTypeListPanel.add(row);
            visible++;
        }
        channelSummary.setText("显示 " + visible + " / " + channels.size() + " 个渠道 · 当前：" + MessageTypeEnum.getName(App.config.getMsgType()));
        if (visible == 0) msgTypeListPanel.add(new JLabel("没有匹配渠道，请修改搜索条件或取消仅收藏。"));
        msgTypeListPanel.add(Box.createVerticalGlue());
        msgTypeListPanel.revalidate(); msgTypeListPanel.repaint();
    }

    public void refreshAvailability() {
        if (availabilityWorker != null && !availabilityWorker.isDone()) return;
        availabilityWorker = new SwingWorker<>() {
            @Override protected Map<Integer, Integer> doInBackground() { return ClassicUiSnapshot.configuredChannels(); }
            @Override protected void done() {
                try { configured = get(); availabilityKnown = true; }
                catch (Exception e) { availabilityKnown = false; }
                rebuildChannelRows();
            }
        };
        availabilityWorker.execute();
    }

    public static MessageTypeForm getInstance() {
        if (messageTypeForm == null) {
            messageTypeForm = new MessageTypeForm();
        }
        return messageTypeForm;
    }

    /**
     * 初始化消息类型tab
     */
    public static void init() {
        messageTypeForm = getInstance();

        messageTypeForm.getMessageTypeScrollPane().getVerticalScrollBar().setUnitIncrement(15);
        messageTypeForm.getMessageTypeScrollPane().getVerticalScrollBar().setDoubleBuffered(true);

        int msgType = App.config.getMsgType();
        clearAllSelected();

        switch (msgType) {
            case MessageTypeEnum.MP_TEMPLATE_CODE:
                messageTypeForm.getMpTemplateRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.MP_SUBSCRIBE_CODE:
                messageTypeForm.getMpSubscribeRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.MA_TEMPLATE_CODE:
                messageTypeForm.getMaTemplateRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.MA_SUBSCRIBE_CODE:
                messageTypeForm.getMaSubscribeRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.KEFU_CODE:
                messageTypeForm.getKefuRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.KEFU_PRIORITY_CODE:
                messageTypeForm.getKefuPriorityRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.WX_UNIFORM_MESSAGE_CODE:
                messageTypeForm.getWxUniformMessageRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.KS_YUN_CODE:
                messageTypeForm.getKsYunRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.ALI_YUN_CODE:
                messageTypeForm.getAliYunRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.TX_YUN_CODE:
                messageTypeForm.getTxYunRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.QI_NIU_YUN_CODE:
                messageTypeForm.getQiniuRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.NETEASE_YUN_XIN_CODE:
                messageTypeForm.get网易云信短信RadioButton().setSelected(true);
                break;
            case MessageTypeEnum.ZHENZI_YUN_CODE:
                messageTypeForm.get榛子云短信RadioButton().setSelected(true);
                break;
            case MessageTypeEnum.LUOSIMAO_CODE:
                messageTypeForm.getLuosimao短信RadioButton().setSelected(true);
                break;
            case MessageTypeEnum.JIGUANG_CODE:
                messageTypeForm.get极光短信RadioButton().setSelected(true);
                break;
            case MessageTypeEnum.JIGUANG_PUSH_CODE:
                messageTypeForm.get极光推送RadioButton().setSelected(true);
                break;
            case MessageTypeEnum.YUN_PIAN_CODE:
                messageTypeForm.getYunPianRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.UP_YUN_CODE:
                messageTypeForm.getUpYunRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.HW_YUN_CODE:
                messageTypeForm.getHwYunRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.EMAIL_CODE:
                messageTypeForm.getEMailRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.WX_CP_CODE:
                messageTypeForm.getWxCpRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.HTTP_CODE:
                messageTypeForm.getHttpRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.DING_CODE:
                messageTypeForm.getDingRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.BD_YUN_CODE:
                messageTypeForm.getBdYunRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.TX_YUN_3_CODE:
                messageTypeForm.getTxYun3RadioButton().setSelected(true);
                break;
            case MessageTypeEnum.FEISHU_CODE:
                messageTypeForm.getFeishuRadioButton().setSelected(true);
                break;
            case MessageTypeEnum.CARRIER_SMS_CODE:
                messageTypeForm.getCarrierSmsRadioButton().setSelected(true);
                break;

            default:
        }
        AccountEditForm.switchMainPanel();
        AccountManageForm.init();
        AccountEditForm.init(null);
        initMessageEditFormLayOut(msgType);
        MessageEditForm.switchMsgType(msgType);
        MessageEditForm.getInstance().getMsgTypeName().setText(MessageTypeEnum.getName(msgType));
        MessageManageForm.init();
        MessageEditForm.getInstance().getMsgNameField().setText("");
        PeopleManageForm.init();
        PeopleEditForm.init(null);

        messageTypeForm.getKefuPriorityTipsLabel().setIcon(new FlatSVGIcon("icon/help.svg"));
        messageTypeForm.rebuildChannelRows();
        messageTypeForm.refreshAvailability();
    }

    private static void initMessageEditFormLayOut(int msgType) {
        if (msgType == MessageTypeEnum.HTTP_CODE) {
            MessageEditForm.getInstance().getPreviewMemberLabel().setText("消息变量");
            MessageEditForm.getInstance().getPreviewMsgButton().setText("实际发送请求");
        } else {
            MessageEditForm.getInstance().getPreviewMemberLabel().setText("预览用户");
            MessageEditForm.getInstance().getPreviewMsgButton().setText("实际测试发送");
        }
    }

    /**
     * 清除所有radio选中状态
     */
    public static void clearAllSelected() {
        messageTypeForm = getInstance();

        messageTypeForm.channelGroup.clearSelection();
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
        messageTypePanel = new JPanel();
        messageTypePanel.setLayout(new GridLayoutManager(2, 2, new Insets(10, 10, 10, 10), -1, -1));
        messageTypePanel.setAutoscrolls(false);
        messageTypeScrollPane = new JScrollPane();
        messageTypeScrollPane.setAutoscrolls(true);
        messageTypePanel.add(messageTypeScrollPane, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        messageTypeScrollPane.setBorder(BorderFactory.createTitledBorder(BorderFactory.createEmptyBorder(), null, TitledBorder.DEFAULT_JUSTIFICATION, TitledBorder.DEFAULT_POSITION, null, null));
        msgTypeListPanel = new JPanel();
        msgTypeListPanel.setLayout(new GridLayoutManager(26, 3, new Insets(10, 0, 0, 0), -1, -1));
        msgTypeListPanel.setAutoscrolls(true);
        messageTypeScrollPane.setViewportView(msgTypeListPanel);
        mpTemplateRadioButton = new JRadioButton();
        mpTemplateRadioButton.setEnabled(true);
        mpTemplateRadioButton.setText("公众号-模板消息");
        msgTypeListPanel.add(mpTemplateRadioButton, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        mpSubscribeRadioButton = new JRadioButton();
        mpSubscribeRadioButton.setEnabled(true);
        mpSubscribeRadioButton.setText("公众号-订阅通知");
        msgTypeListPanel.add(mpSubscribeRadioButton, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        maTemplateRadioButton = new JRadioButton();
        maTemplateRadioButton.setEnabled(false);
        maTemplateRadioButton.setText("小程序-模板消息");
        msgTypeListPanel.add(maTemplateRadioButton, new GridConstraints(3, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        maSubscribeRadioButton = new JRadioButton();
        maSubscribeRadioButton.setText("小程序-订阅消息");
        msgTypeListPanel.add(maSubscribeRadioButton, new GridConstraints(4, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        kefuRadioButton = new JRadioButton();
        kefuRadioButton.setText("公众号-客服消息");
        msgTypeListPanel.add(kefuRadioButton, new GridConstraints(5, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        kefuPriorityRadioButton = new JRadioButton();
        kefuPriorityRadioButton.setText("公众号-客服消息优先");
        kefuPriorityRadioButton.setToolTipText("优先尝试发送客服消息，如果失败则发送模板消息");
        msgTypeListPanel.add(kefuPriorityRadioButton, new GridConstraints(6, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        aliYunRadioButton = new JRadioButton();
        aliYunRadioButton.setText("阿里云短信");
        msgTypeListPanel.add(aliYunRadioButton, new GridConstraints(10, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        txYunRadioButton = new JRadioButton();
        txYunRadioButton.setText("腾讯云短信");
        msgTypeListPanel.add(txYunRadioButton, new GridConstraints(11, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        txYun3RadioButton = new JRadioButton();
        txYun3RadioButton.setText("腾讯云短信3.0");
        msgTypeListPanel.add(txYun3RadioButton, new GridConstraints(12, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        yunPianRadioButton = new JRadioButton();
        yunPianRadioButton.setText("云片网短信");
        msgTypeListPanel.add(yunPianRadioButton, new GridConstraints(15, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        网易云信短信RadioButton = new JRadioButton();
        网易云信短信RadioButton.setEnabled(true);
        网易云信短信RadioButton.setText("网易云信短信");
        msgTypeListPanel.add(网易云信短信RadioButton, new GridConstraints(19, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        榛子云短信RadioButton = new JRadioButton();
        榛子云短信RadioButton.setEnabled(true);
        榛子云短信RadioButton.setText("榛子云短信");
        msgTypeListPanel.add(榛子云短信RadioButton, new GridConstraints(20, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        luosimao短信RadioButton = new JRadioButton();
        luosimao短信RadioButton.setEnabled(true);
        luosimao短信RadioButton.setText("Luosimao短信");
        msgTypeListPanel.add(luosimao短信RadioButton, new GridConstraints(21, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        极光短信RadioButton = new JRadioButton();
        极光短信RadioButton.setEnabled(true);
        极光短信RadioButton.setText("极光短信");
        msgTypeListPanel.add(极光短信RadioButton, new GridConstraints(22, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        极光推送RadioButton = new JRadioButton();
        极光推送RadioButton.setEnabled(true);
        极光推送RadioButton.setText("极光推送");
        msgTypeListPanel.add(极光推送RadioButton, new GridConstraints(23, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        kefuPriorityTipsLabel = new JLabel();
        kefuPriorityTipsLabel.setText("");
        msgTypeListPanel.add(kefuPriorityTipsLabel, new GridConstraints(6, 1, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        eMailRadioButton = new JRadioButton();
        eMailRadioButton.setEnabled(true);
        eMailRadioButton.setText("E-Mail（BETA）");
        msgTypeListPanel.add(eMailRadioButton, new GridConstraints(18, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        wxCpRadioButton = new JRadioButton();
        wxCpRadioButton.setEnabled(true);
        wxCpRadioButton.setText("企业号/企业微信");
        msgTypeListPanel.add(wxCpRadioButton, new GridConstraints(8, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        httpRadioButton = new JRadioButton();
        httpRadioButton.setEnabled(true);
        httpRadioButton.setText("HTTP请求");
        msgTypeListPanel.add(httpRadioButton, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final Spacer spacer1 = new Spacer();
        msgTypeListPanel.add(spacer1, new GridConstraints(0, 2, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_HORIZONTAL, GridConstraints.SIZEPOLICY_WANT_GROW, 1, null, null, null, 0, false));
        dingRadioButton = new JRadioButton();
        dingRadioButton.setEnabled(true);
        dingRadioButton.setText("钉钉");
        msgTypeListPanel.add(dingRadioButton, new GridConstraints(9, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        hwYunRadioButton = new JRadioButton();
        hwYunRadioButton.setEnabled(true);
        hwYunRadioButton.setText("华为云短信（BETA）");
        msgTypeListPanel.add(hwYunRadioButton, new GridConstraints(13, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        bdYunRadioButton = new JRadioButton();
        bdYunRadioButton.setEnabled(true);
        bdYunRadioButton.setText("百度云短信（BETA）");
        msgTypeListPanel.add(bdYunRadioButton, new GridConstraints(14, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        upYunRadioButton = new JRadioButton();
        upYunRadioButton.setEnabled(true);
        upYunRadioButton.setText("又拍云短信（BETA）");
        msgTypeListPanel.add(upYunRadioButton, new GridConstraints(16, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        qiniuRadioButton = new JRadioButton();
        qiniuRadioButton.setEnabled(true);
        qiniuRadioButton.setText("七牛云短信（BETA）");
        msgTypeListPanel.add(qiniuRadioButton, new GridConstraints(17, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        wxUniformMessageRadioButton = new JRadioButton();
        wxUniformMessageRadioButton.setText("小程序-统一服务消息（BETA）");
        msgTypeListPanel.add(wxUniformMessageRadioButton, new GridConstraints(7, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        feishuRadioButton = new JRadioButton();
        feishuRadioButton.setEnabled(true);
        feishuRadioButton.setText("飞书机器人");
        msgTypeListPanel.add(feishuRadioButton, new GridConstraints(24, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        carrierSmsRadioButton = new JRadioButton();
        carrierSmsRadioButton.setEnabled(true);
        carrierSmsRadioButton.setText("运营商协议短信");
        msgTypeListPanel.add(carrierSmsRadioButton, new GridConstraints(25, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JPanel panel1 = new JPanel();
        panel1.setLayout(new GridLayoutManager(3, 1, new Insets(10, 0, 0, 0), -1, -1));
        messageTypePanel.add(panel1, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, GridConstraints.SIZEPOLICY_CAN_SHRINK | GridConstraints.SIZEPOLICY_CAN_GROW, null, null, null, 0, false));
        final JLabel label1 = new JLabel();
        label1.setText("WePush目前仅是各类消息官方SDK的一种实现，");
        panel1.add(label1, new GridConstraints(1, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JLabel label2 = new JLabel();
        label2.setText("使用前请仔细查看该消息平台官网的使用规则和开发文档，尤其是发送频率限制等，避免造成不必要的麻烦");
        panel1.add(label2, new GridConstraints(2, 0, 1, 1, GridConstraints.ANCHOR_WEST, GridConstraints.FILL_NONE, GridConstraints.SIZEPOLICY_FIXED, GridConstraints.SIZEPOLICY_FIXED, null, null, null, 0, false));
        final JSeparator separator1 = new JSeparator();
        panel1.add(separator1, new GridConstraints(0, 0, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_BOTH, GridConstraints.SIZEPOLICY_WANT_GROW, GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
        final Spacer spacer2 = new Spacer();
        messageTypePanel.add(spacer2, new GridConstraints(0, 1, 1, 1, GridConstraints.ANCHOR_CENTER, GridConstraints.FILL_VERTICAL, 1, GridConstraints.SIZEPOLICY_WANT_GROW, null, null, null, 0, false));
    }

    /**
     * @noinspection ALL
     */
    public JComponent $$$getRootComponent$$$() {
        return messageTypePanel;
    }

}
