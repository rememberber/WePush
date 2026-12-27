package com.fangxuele.tool.push.logic.msgsender;

/**
 * <pre>
 * 微信客服消息优先消息发送器
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/6/15.
 */
public class WxKefuPriorMsgSender implements IMsgSender {

    private WxMpTemplateMsgSender wxMpTemplateMsgSender;
    private WxKefuMsgSender wxKefuMsgSender;

    public WxKefuPriorMsgSender(Integer msgId, Integer dryRun) {
        wxMpTemplateMsgSender = new WxMpTemplateMsgSender(msgId, dryRun);
        wxKefuMsgSender = new WxKefuMsgSender(msgId, dryRun);
    }

    @Override
    public SendResult send(String[] msgData) {
        SendResult first = wxKefuMsgSender.send(msgData);
        if (first != null && first.getOutcome() == SendResult.Outcome.REJECTED) {
            // Fallback is allowed only on an explicit provider rejection. A timeout may already
            // have delivered the customer-service message; sending a template would duplicate it.
            return wxMpTemplateMsgSender.send(msgData);
        }
        return first;
    }

    @Override
    public SendResult asyncSend(String[] msgData) {
        return null;
    }
}
