package com.fangxuele.tool.push.logic.msgsender;

import com.fangxuele.tool.push.logic.msgsender.ClassicMailTransport.Account;
import com.alibaba.fastjson.JSON;
import com.fangxuele.tool.push.App;
import com.fangxuele.tool.push.bean.account.EmailAccountConfig;
import com.fangxuele.tool.push.bean.msg.MailMsg;
import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.dao.TMsgMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.logic.msgmaker.MailMsgMaker;
import com.fangxuele.tool.push.util.MybatisUtil;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.utils.Lists;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;

/**
 * <pre>
 * E-Mail发送器
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/6/23.
 */
@Slf4j
public class MailMsgSender implements IMsgSender {

    private MailMsgMaker mailMsgMaker;

    private static TAccountMapper accountMapper = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);
    private static TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);

    private Integer dryRun;

    private static Map<Integer, Account> mailAccountMap = new ConcurrentHashMap<>();

    private volatile Account mailAccount;

    public MailMsgSender() {
    }

    public MailMsgSender(Integer msgId, Integer dryRun) {
        TMsg tMsg = msgMapper.selectByPrimaryKey(msgId);
        mailMsgMaker = new MailMsgMaker(tMsg);
        mailAccount = getMailAccount(tMsg.getAccountId());
        this.dryRun = dryRun;
    }

    public static void removeAccount(Integer account1Id) {
        mailAccountMap.remove(account1Id);
    }

    @Override
    public SendResult send(String[] msgData) {
        SendResult sendResult = new SendResult();

        try {
            MailMsg mailMsg = mailMsgMaker.makeMsg(msgData);
            List<String> tos = Lists.newArrayList();
            tos.add(msgData[0]);
            List<String> ccList = null;
            if (StringUtils.isNotBlank(mailMsg.getMailCc())) {
                ccList = Lists.newArrayList();
                ccList.add(mailMsg.getMailCc());
            }
            File[] attachments = mailMsg.getMailFiles()==null ? null : mailMsg.getMailFiles().toArray(new File[0]);
            if (dryRun == 1) {
                // Build MIME and validate addresses locally; no SMTP connection/authentication.
                ClassicMailTransport.message(mailAccount, tos, ccList, mailMsg.getMailTitle(), mailMsg.getMailContent(), attachments);
                sendResult.simulated();
                return sendResult;
            } else {
                sendResult.markDispatched();
                ClassicMailTransport.send(mailAccount, tos, ccList, mailMsg.getMailTitle(), mailMsg.getMailContent(), attachments);
                sendResult.setSuccess(true);
            }
        } catch (Exception e) {
            sendResult.failure(e);
            log.warn("供应商提交失败：{}", sendResult.getInfo());
        }

        return sendResult;
    }

    @Override
    public SendResult asyncSend(String[] msgData) {
        return null;
    }

    /**
     * 发送推送结果
     *
     * @param tos
     * @return
     */
    public SendResult sendPushResultMail(List<String> tos, String title, String content, File[] files) {
        SendResult sendResult = new SendResult();

        try {
            sendResult.markDispatched();
            ClassicMailTransport.send(getMailAccount(), tos, null, title, content, files);
            sendResult.setSuccess(true);
        } catch (Exception e) {
            sendResult.failure(e);
            log.warn("供应商提交失败：{}", sendResult.getInfo());
        }

        return sendResult;
    }

    /**
     * 获取E-Mail发送客户端
     *
     * @return MailAccount
     */
    private Account getMailAccount() {
        if(mailAccount==null) synchronized(MailMsgSender.class){
            if(mailAccount==null)mailAccount=new Account(App.config.getMailHost(),Integer.parseInt(App.config.getMailPort()),App.config.getMailFrom(),App.config.getMailUser(),App.config.getMailPassword(),App.config.isMailUseSSL(),App.config.isMailUseStartTLS());
        }return mailAccount;
    }

    private Account getMailAccount(Integer accountId) {
        return mailAccountMap.computeIfAbsent(accountId,id->{
            TAccount account=accountMapper.selectByPrimaryKey(id);
            return ClassicMailTransport.account(JSON.parseObject(account.getAccountConfig(),EmailAccountConfig.class));
        });
    }

    public SendResult sendTestMail(EmailAccountConfig emailAccountConfig, String tos) {
        SendResult sendResult = new SendResult();

        try {
            sendResult.markDispatched();
            ClassicMailTransport.send(ClassicMailTransport.account(emailAccountConfig), List.of(tos), null,
                    "这是一封来自WePush的测试邮件",
                    "<h1>恭喜，配置正确，邮件发送成功！</h1><p>来自WePush，一款专注于批量推送的小而美的工具。</p>", null);
            sendResult.setSuccess(true);
        } catch (Exception e) {
            sendResult.failure(e);
            log.warn("供应商提交失败：{}", sendResult.getInfo());
        }

        return sendResult;
    }
}
