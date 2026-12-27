package com.fangxuele.tool.push.ui.listener;

import cn.hutool.log.Log;
import cn.hutool.log.LogFactory;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.dao.TMsgMapper;
import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.logic.msgsender.IMsgSender;
import com.fangxuele.tool.push.logic.msgsender.MsgSenderFactory;
import com.fangxuele.tool.push.util.PreviewSendPlan;
import com.fangxuele.tool.push.ui.component.MessageEditorSupport;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import com.fangxuele.tool.push.logic.msgsender.HttpSendResult;
import com.fangxuele.tool.push.logic.msgsender.SendResult;
import com.fangxuele.tool.push.ui.UiConsts;
import com.fangxuele.tool.push.ui.dialog.CommonTipsDialog;
import com.fangxuele.tool.push.ui.form.HttpResultForm;
import com.fangxuele.tool.push.ui.form.MainWindow;
import com.fangxuele.tool.push.ui.form.MessageEditForm;
import com.fangxuele.tool.push.ui.form.MessageManageForm;
import com.fangxuele.tool.push.ui.form.msg.DingMsgForm;
import com.fangxuele.tool.push.ui.form.msg.MsgFormFactory;
import com.fangxuele.tool.push.ui.frame.HttpResultFrame;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.UiThreadUtil;
import org.apache.commons.lang3.StringUtils;

import javax.swing.*;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

/**
 * <pre>
 * 编辑消息tab相关事件监听
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2017/6/18.
 */
public class MessageEditListener {
    private static final Log logger = LogFactory.get();

    private static final TAccountMapper accountMapper = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);
    private static final java.util.concurrent.atomic.AtomicBoolean testing = new java.util.concurrent.atomic.AtomicBoolean();
    private static TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);

    public static void addListeners() {
        JSplitPane messagePanel = MainWindow.getInstance().getMessagePanel();
        MessageEditForm messageEditForm = MessageEditForm.getInstance();
        MessageManageForm messageManageForm = MessageManageForm.getInstance();

        // 保存按钮事件
        messageEditForm.getMsgSaveButton().addActionListener(e -> {
            String selectedAccountName = (String) messageManageForm.getAccountComboBox().getSelectedItem();
            Integer selectedAccountId = MessageManageForm.selectedAccountId();
            if (selectedAccountId == null || StringUtils.isBlank(selectedAccountName)) {
                JOptionPane.showMessageDialog(messagePanel, "请选择账号！\n\n", "失败",
                        JOptionPane.ERROR_MESSAGE);
                return;
            }

            String msgName = messageEditForm.getMsgNameField().getText().strip();
            if (StringUtils.isBlank(msgName)) {
                JOptionPane.showMessageDialog(messagePanel, "请填写消息名称！\n\n", "失败",
                        JOptionPane.ERROR_MESSAGE);
                return;
            }

            if (!MessageEditorSupport.commitTableEdits(messageEditForm.getMsgEditorPanel())) {
                JOptionPane.showMessageDialog(messagePanel, "请先完成当前表格字段的编辑。");
                return;
            }
            try {
                TMsg before = msgMapper.selectByUnique(App.config.getMsgType(), selectedAccountId, msgName);
                MsgFormFactory.getMsgForm().save(selectedAccountId, msgName);
                TMsg after = msgMapper.selectByUnique(App.config.getMsgType(), selectedAccountId, msgName);
                // Channel-specific save dialogs retain their overwrite confirmation.
                // A canceled overwrite must not clear the draft.
                if (after != null && (before == null || !PreviewSendPlan.sameMessage(before, after)
                        || !java.util.Objects.equals(before.getPreviewUser(), after.getPreviewUser()))) {
                    MessageEditForm.init(after.getId());
                    messageManageForm.getListSupport().resetSearch();
                    MessageManageForm.initMessageList(after.getId());
                }
            } catch (Exception e1) {
                JOptionPane.showMessageDialog(messagePanel, "保存失败，请检查必填字段和配置格式。", "失败",
                        JOptionPane.ERROR_MESSAGE);
                logger.error("message save failed: {}", e1.getClass().getSimpleName());
            }

        });

        // Real test transmission is intentionally distinct from the offline preview.
        messageEditForm.getPreviewMsgButton().addActionListener(e -> {
            Integer selectedId = messageManageForm.getListSupport().selectedId();
            Integer accountId = MessageManageForm.selectedAccountId();
            if (!MessageEditorSupport.commitTableEdits(messageEditForm.getMsgEditorPanel())
                    || !messageEditForm.isSavedSelection(selectedId) || accountId == null
                    || messageManageForm.getMsgHistable().getSelectedRowCount() != 1) {
                JOptionPane.showMessageDialog(messagePanel, "请先保存修改并选择该消息。本地预览不需要保存。",
                        "实际测试发送", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            if (!testing.compareAndSet(false, true)) return;
            messageEditForm.setTestBusy(true);
            try {
                final TMsg expectedMessage = msgMapper.selectByPrimaryKey(selectedId);
                final TAccount expectedAccount = accountMapper.selectByPrimaryKey(accountId);
                if (expectedMessage == null || expectedAccount == null
                        || !java.util.Objects.equals(expectedMessage.getAccountId(), accountId)
                        || !java.util.Objects.equals(expectedMessage.getMsgType(), App.config.getMsgType())
                        || !java.util.Objects.equals(expectedAccount.getMsgType(), expectedMessage.getMsgType())) {
                    throw new IllegalArgumentException("消息或账号上下文已变化，请重新选择");
                }
                String target = messageEditForm.getPreviewUserField().getText();
                boolean dingRobot = expectedMessage.getMsgType() == MessageTypeEnum.DING_CODE
                        && DingMsgForm.getInstance().getRobotRadioButton().isSelected();
                List<String[]> targets = PreviewSendPlan.targets(expectedMessage.getMsgType(), dingRobot, target);
                JTextArea details = new JTextArea("渠道：" + MessageTypeEnum.getName(expectedMessage.getMsgType())
                        + "\n账号：" + expectedAccount.getAccountName() + "\n已保存消息：" + expectedMessage.getMsgName()
                        + "\n实际调用次数：" + targets.size() + "\n测试目标/变量：" + (target.isBlank() ? "（机器人/HTTP 请求，无独立收件人）" : target)
                        + "\n\n此操作可能产生真实消息、外部 HTTP 请求或费用；请确认目标和内容。", 9, 44);
                details.setEditable(false); details.setLineWrap(true); details.setWrapStyleWord(true);
                Object[] choices = {"取消", "确认实际发送"};
                if (JOptionPane.showOptionDialog(messagePanel, new JScrollPane(details),
                        "确认实际测试发送（非本地预览）", JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE,
                        null, choices, choices[0]) != 1) {
                    testing.set(false); messageEditForm.setTestBusy(false); return;
                }
                UiThreadUtil.runOffUi(() -> {
                    boolean possibleSubmission = false;
                    try {
                        // Freeze sender configuration from the exact confirmed account/message.
                        // No provider call is made during local preview or the confirmation dialog.
                        IMsgSender sender = MybatisUtil.withSessionLock(() -> {
                            TMsg actualMessage = msgMapper.selectByPrimaryKey(selectedId);
                            TAccount actualAccount = accountMapper.selectByPrimaryKey(accountId);
                            if (!PreviewSendPlan.sameMessage(expectedMessage, actualMessage)
                                    || !PreviewSendPlan.sameAccount(expectedAccount, actualAccount)) return null;
                            return MsgSenderFactory.getMsgSender(selectedId, 0);
                        });
                        if (sender == null) {
                            UiThreadUtil.runOnUi(() -> JOptionPane.showMessageDialog(messagePanel,
                                    "已保存消息或账号发生变化，或当前渠道不支持测试。未发送，请刷新并重新确认。",
                                    "未发送", JOptionPane.WARNING_MESSAGE));
                            return;
                        }
                        List<SendResult> sendResultList = new java.util.ArrayList<>();
                        for (String[] columns : targets) {
                            SendResult result;
                            possibleSubmission = true;
                            try {
                                result = sender.send(columns);
                                if (result == null) {
                                    result = new SendResult(); result.unknown("提交结果未知");
                                }
                            } catch (RuntimeException failure) {
                                result = new SendResult(); result.unknown("提交结果未知");
                            }
                            sendResultList.add(result);
                            // Do not continue additional test submissions after an ambiguous result.
                            if (result.getOutcome() == SendResult.Outcome.UNKNOWN) break;
                        }
                        long accepted = sendResultList.stream().filter(result -> result.getOutcome() == SendResult.Outcome.ACCEPTED).count();
                        long unknown = sendResultList.stream().filter(result -> result.getOutcome() == SendResult.Outcome.UNKNOWN).count();
                        long other = sendResultList.size() - accepted - unknown;
                        int notAttempted = targets.size() - sendResultList.size();
                        String summary = "供应商已受理：" + accepted + "；拒绝/未发送：" + other + "；结果未知：" + unknown
                                + "；未尝试：" + notAttempted + "\n受理不代表最终送达。"
                                + (unknown > 0 ? "\n存在未知结果，禁止直接重复推送，请先核对供应商记录。" : "");
                        if (accepted > 0) {
                            try {
                                synchronized (App.config) {
                                    App.config.setPushTotal(App.config.getPushTotal() + accepted);
                                    App.config.save();
                                }
                            } catch (RuntimeException failure) {
                                logger.warn("actual test accepted but local counter save failed");
                            }
                        }
                        boolean showHttp = expectedMessage.getMsgType() == MessageTypeEnum.HTTP_CODE
                                && accepted == 1 && targets.size() == 1 && sendResultList.get(0) instanceof HttpSendResult;
                        HttpSendResult httpResult = showHttp ? (HttpSendResult) sendResultList.get(0) : null;
                        UiThreadUtil.runOnUi(() -> {
                            if (showHttp) {
                                HttpResultForm.getInstance().getBodyTextArea().setText(httpResult.getBody());
                                HttpResultForm.getInstance().getBodyTextArea().setCaretPosition(0);
                                HttpResultForm.getInstance().getHeadersTextArea().setText(httpResult.getHeaders());
                                HttpResultForm.getInstance().getHeadersTextArea().setCaretPosition(0);
                                HttpResultForm.getInstance().getCookiesTextArea().setText(httpResult.getCookies());
                                HttpResultForm.getInstance().getCookiesTextArea().setCaretPosition(0);
                                HttpResultFrame.showResultWindow();
                            } else JOptionPane.showMessageDialog(messagePanel, summary, "实际测试结果",
                                    unknown > 0 || other > 0 ? JOptionPane.WARNING_MESSAGE : JOptionPane.INFORMATION_MESSAGE);
                        });
                    } catch (Exception failure) {
                        String message = possibleSubmission ? "测试结果可能未知，请核对供应商记录，勿直接重发。"
                                : "未能初始化测试发送，请检查已保存的账号和消息。";
                        logger.error("actual test error: {}", failure.getClass().getSimpleName());
                        UiThreadUtil.runOnUi(() -> JOptionPane.showMessageDialog(messagePanel, message,
                                "实际测试", JOptionPane.WARNING_MESSAGE));
                    } finally {
                        testing.set(false);
                        UiThreadUtil.runOnUi(() -> messageEditForm.setTestBusy(false));
                    }
                });
            } catch (Exception failure) {
                testing.set(false); messageEditForm.setTestBusy(false);
                JOptionPane.showMessageDialog(messagePanel, failure instanceof IllegalArgumentException
                                ? failure.getMessage() : "无法读取已保存配置，请刷新后重试。",
                        "未发送", JOptionPane.WARNING_MESSAGE);
            }
        });

        messageEditForm.getPreviewUserHelpLabel().addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                CommonTipsDialog dialog = new CommonTipsDialog();

                int msgType = App.config.getMsgType();
                String fillParaName = "";
                String paraDemo = "";
                if (MessageTypeEnum.isWxMaOrMpType(msgType)) {
                    fillParaName = "实际测试用户的openId";
                    paraDemo = "ox_kxwS_gGt63adS-zemlETtuvw1;ox_kxwS_gGt63adS-zemlETtuvw2";
                } else if (msgType == MessageTypeEnum.MA_TEMPLATE_CODE) {
                    fillParaName = "实际测试用户的openId|formId";
                    paraDemo = "opd-aswadfasdfasdfasdf|fi291834543;opd-aswadfasdfasdfasdf2|fi2918345432";
                } else if (msgType == MessageTypeEnum.EMAIL_CODE) {
                    fillParaName = "实际测试用户的邮箱地址";
                    paraDemo = "abc@163.com;def@163.com";
                } else if (msgType == MessageTypeEnum.WX_CP_CODE) {
                    fillParaName = "实际测试用户的UserId（小程序通知消息不支持@all）";
                    paraDemo = "zhoubo;rememberber";
                } else if (msgType == MessageTypeEnum.HTTP_CODE) {
                    fillParaName = "消息变量(如果是变量消息)";
                    paraDemo = "变量0|变量1|变量2";
                } else if (msgType == MessageTypeEnum.DING_CODE) {
                    fillParaName = "实际测试用户的UserId(如果是聊天机器人消息，填写需要@ 的用户的手机号，如果@所有人 可不填写)";
                    paraDemo = "manager9115|manager9116|manager9117";
                } else if (msgType == MessageTypeEnum.FEISHU_CODE) {
                    fillParaName = "消息变量（第 1 列是 $var0；若消息选择“@数据第1列open_id”，第 1 列须填写飞书 open_id）";
                    paraDemo = "ou_xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx|变量1|变量2";
                } else if (msgType == MessageTypeEnum.KS_YUN_CODE || msgType == MessageTypeEnum.ALI_YUN_CODE || msgType == MessageTypeEnum.TX_YUN_CODE
                        || msgType == MessageTypeEnum.TX_YUN_3_CODE
                        || msgType == MessageTypeEnum.HW_YUN_CODE || msgType == MessageTypeEnum.BD_YUN_CODE
                        || msgType == MessageTypeEnum.UP_YUN_CODE || msgType == MessageTypeEnum.YUN_PIAN_CODE
                        || msgType == MessageTypeEnum.QI_NIU_YUN_CODE
                        || msgType == MessageTypeEnum.NETEASE_YUN_XIN_CODE
                        || msgType == MessageTypeEnum.ZHENZI_YUN_CODE
                        || msgType == MessageTypeEnum.LUOSIMAO_CODE
                        || msgType == MessageTypeEnum.JIGUANG_CODE
                        || msgType == MessageTypeEnum.CARRIER_SMS_CODE) {
                    fillParaName = "实际测试用户的手机号";
                    paraDemo = "13910733521;13910733522";
                } else if (msgType == MessageTypeEnum.JIGUANG_PUSH_CODE) {
                    fillParaName = "实际测试用户的别名（alias）或RegistrationId（与消息的目标类型对应）";
                    paraDemo = "alias1;alias2";
                }
                StringBuilder tipsBuilder = new StringBuilder();
                tipsBuilder.append("<h1>实际测试目标如何填写？</h1><p>会真实调用接口或发送消息；本地样例请使用“本地预览”。</p>");
                tipsBuilder.append("<h2>此处填写").append(fillParaName).append("</h2>");
                if (msgType != MessageTypeEnum.HTTP_CODE) {
                    tipsBuilder.append("<p>如有多个，请以半角分号分隔</p>");
                }
                tipsBuilder.append("<p>示例：</p>");
                tipsBuilder.append("<p>").append(paraDemo).append("</p>");

                dialog.setHtmlText(tipsBuilder.toString());
                dialog.pack();
                dialog.setVisible(true);

                super.mousePressed(e);
            }

            @Override
            public void mouseEntered(MouseEvent e) {
                JLabel label = (JLabel) e.getComponent();
                label.setCursor(new Cursor(Cursor.HAND_CURSOR));
                label.setIcon(UiConsts.HELP_FOCUSED_ICON);
                super.mouseEntered(e);
            }

            @Override
            public void mouseExited(MouseEvent e) {
                JLabel label = (JLabel) e.getComponent();
                label.setIcon(UiConsts.HELP_ICON);
                super.mouseExited(e);
            }
        });
    }
}
