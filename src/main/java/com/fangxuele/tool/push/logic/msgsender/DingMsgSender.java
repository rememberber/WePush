package com.fangxuele.tool.push.logic.msgsender;

import cn.hutool.cache.CacheUtil;
import cn.hutool.cache.impl.TimedCache;
import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.fangxuele.tool.push.bean.account.DingAccountConfig;
import com.fangxuele.tool.push.dao.TAccountMapper;
import com.fangxuele.tool.push.dao.TMsgMapper;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.domain.TMsgDing;
import com.fangxuele.tool.push.logic.msgmaker.DingMsgMaker;
import com.fangxuele.tool.push.util.DingTalkApiUtil;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.HttpClientRegistry;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.exception.ExceptionUtils;

import java.net.URLEncoder;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import okhttp3.OkHttpClient;

/**
 * <pre>
 * 钉钉消息发送器
 * 接口文档：https://open.dingtalk.com/document/orgapp-server/asynchronous-sending-of-enterprise-session-messages
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/9/5.
 */
@Slf4j
public class DingMsgSender implements IMsgSender {
    /**
     * 获取access_token接口地址
     */
    private static final String GET_TOKEN_URL = "https://oapi.dingtalk.com/gettoken";

    /**
     * 工作通知消息接口地址
     */
    private static final String WORK_MSG_URL = "https://oapi.dingtalk.com/topapi/message/corpconversation/asyncsend_v2";

    private DingMsgMaker dingMsgMaker;

    private record TokenKey(int accountId, String fingerprint) {}
    private static final Map<TokenKey, TimedCache<String, String>> timedCacheMap = new ConcurrentHashMap<>();

    private static TAccountMapper accountMapper = MybatisUtil.getSqlSession().getMapper(TAccountMapper.class);
    private static TMsgMapper msgMapper = MybatisUtil.getSqlSession().getMapper(TMsgMapper.class);

    private Integer dryRun;

    private DingAccountConfig dingAccountConfig;

    private TAccount tAccount;

    private TMsgDing tMsgDing;

    private final OkHttpClient httpClient;


    public DingMsgSender(Integer msgId, Integer dryRun) {
        TMsg tMsg = msgMapper.selectByPrimaryKey(msgId);
        dingMsgMaker = new DingMsgMaker(tMsg);
        this.dryRun = dryRun;

        tAccount = accountMapper.selectByPrimaryKey(tMsg.getAccountId());
        String accountConfig = tAccount.getAccountConfig();
        dingAccountConfig = JSON.parseObject(accountConfig, DingAccountConfig.class);

        tMsgDing = JSON.parseObject(tMsg.getContent(), TMsgDing.class);
        httpClient = HttpClientRegistry.get(MessageTypeEnum.DING_CODE, tMsg.getAccountId());
    }

    public static void removeAccount(Integer account1Id) {
        timedCacheMap.keySet().removeIf(k -> k.accountId() == account1Id);
        HttpClientRegistry.invalidate(MessageTypeEnum.DING_CODE, account1Id);
        ProviderTrafficController.invalidate(MessageTypeEnum.DING_CODE, account1Id);
    }

    @Override
    public SendResult send(String[] msgData) {
        if ("work".equals(tMsgDing.getRadioType())) {
            return sendWorkMsg(msgData);
        } else {
            return sendRobotMsg(msgData);
        }
    }

    public SendResult sendWorkMsg(String[] msgData) {
        SendResult sendResult = new SendResult();

        try {
            String userId = msgData[0];

            TMsgDing dingMsg = dingMsgMaker.makeMsg(msgData);

            if (dryRun == 1) {
                sendResult.simulated();
                return sendResult;
            } else {
                JSONObject requestJson = new JSONObject();
                requestJson.put("userid_list", userId);
                requestJson.put("agent_id", Long.valueOf(dingAccountConfig.getAgentId()));
                requestJson.put("to_all_user", false);
                requestJson.put("msg", buildWorkMsg(dingMsg));

                String accessToken = getAccessTokenTimedCache(tAccount.getId(), dingAccountConfig, httpClient).get("accessToken");
                sendResult.markDispatched();
                DingTalkApiUtil.JsonResponse apiResponse = DingTalkApiUtil.postJsonResponse(
                        httpClient, WORK_MSG_URL + "?access_token=" + accessToken, requestJson);
                sendResult.setHttpStatus(apiResponse.statusCode());
                sendResult.setRetryAfterMillis(apiResponse.retryAfterMillis());
                JSONObject response = apiResponse.body();
                if (apiResponse.statusCode() < 200 || apiResponse.statusCode() >= 300 || !response.containsKey("errcode") || response.getIntValue("errcode") != 0) {
                    sendResult.responseFailure(response.containsKey("errcode") && response.getIntValue("errcode") != 0);
                    return sendResult;
                }
            }
        } catch (Exception e) {
            sendResult.failure(e);
            log.warn("钉钉提交失败：{}", sendResult.getInfo());
            return sendResult;
        }

        sendResult.setSuccess(true);
        return sendResult;
    }

    public SendResult sendRobotMsg(String[] msgData) {
        SendResult sendResult = new SendResult();

        try {
            TMsgDing dingMsg = dingMsgMaker.makeMsg(msgData);
            JSONObject requestJson = new JSONObject();
            if ("文本消息".equals(tMsgDing.getDingMsgType())) {
                requestJson.put("msgtype", "text");
                JSONObject text = new JSONObject();
                text.put("content", dingMsg.getContent());
                requestJson.put("text", text);
                JSONObject at = new JSONObject();
                if (msgData != null && StringUtils.isNotBlank(msgData[0])) {
                    JSONArray atMobiles = new JSONArray();
                    atMobiles.add(msgData[0]);
                    at.put("atMobiles", atMobiles);
                } else {
                    at.put("isAtAll", true);
                }
                requestJson.put("at", at);
            } else if ("链接消息".equals(tMsgDing.getDingMsgType())) {
                requestJson.put("msgtype", "link");
                JSONObject link = new JSONObject();
                link.put("messageUrl", dingMsg.getUrl());
                link.put("picUrl", dingMsg.getPicUrl());
                link.put("title", dingMsg.getMsgTitle());
                link.put("text", dingMsg.getContent());
                requestJson.put("link", link);
            } else if ("markdown消息".equals(tMsgDing.getDingMsgType())) {
                requestJson.put("msgtype", "markdown");
                JSONObject markdown = new JSONObject();
                markdown.put("title", dingMsg.getMsgTitle());
                markdown.put("text", dingMsg.getContent());
                requestJson.put("markdown", markdown);
            } else if ("卡片消息".equals(tMsgDing.getDingMsgType())) {
                requestJson.put("msgtype", "actionCard");
                JSONObject actionCard = new JSONObject();
                actionCard.put("title", dingMsg.getMsgTitle());
                actionCard.put("text", dingMsg.getContent());
                actionCard.put("singleTitle", dingMsg.getBtnTxt());
                actionCard.put("singleURL", dingMsg.getBtnUrl());
                requestJson.put("actionCard", actionCard);
            }

            if (dryRun == 1) {
                sendResult.simulated();
                return sendResult;
            } else {
                sendResult.markDispatched();
                DingTalkApiUtil.JsonResponse apiResponse = DingTalkApiUtil.postJsonResponse(
                        httpClient, tMsgDing.getWebHook(), requestJson);
                sendResult.setHttpStatus(apiResponse.statusCode());
                sendResult.setRetryAfterMillis(apiResponse.retryAfterMillis());
                JSONObject response = apiResponse.body();
                if (apiResponse.statusCode() < 200 || apiResponse.statusCode() >= 300 || !response.containsKey("errcode") || response.getIntValue("errcode") != 0) {
                    sendResult.responseFailure(response.containsKey("errcode") && response.getIntValue("errcode") != 0);
                    return sendResult;
                }
            }
        } catch (Exception e) {
            sendResult.failure(e);
            log.warn("钉钉提交失败：{}", sendResult.getInfo());
            return sendResult;
        }

        sendResult.setSuccess(true);
        return sendResult;
    }

    /**
     * 组装工作通知消息体
     */
    private JSONObject buildWorkMsg(TMsgDing dingMsg) {
        JSONObject msg = new JSONObject();
        if ("文本消息".equals(tMsgDing.getDingMsgType())) {
            msg.put("msgtype", "text");
            JSONObject text = new JSONObject();
            text.put("content", dingMsg.getContent());
            msg.put("text", text);
        } else if ("链接消息".equals(tMsgDing.getDingMsgType())) {
            msg.put("msgtype", "link");
            JSONObject link = new JSONObject();
            link.put("title", dingMsg.getMsgTitle());
            link.put("text", dingMsg.getContent());
            link.put("messageUrl", dingMsg.getUrl());
            link.put("picUrl", dingMsg.getPicUrl());
            msg.put("link", link);
        } else if ("markdown消息".equals(tMsgDing.getDingMsgType())) {
            msg.put("msgtype", "markdown");
            JSONObject markdown = new JSONObject();
            markdown.put("text", dingMsg.getContent());
            markdown.put("title", dingMsg.getMsgTitle());
            msg.put("markdown", markdown);
        } else if ("卡片消息".equals(tMsgDing.getDingMsgType())) {
            msg.put("msgtype", "action_card");
            JSONObject actionCard = new JSONObject();
            actionCard.put("title", dingMsg.getMsgTitle());
            actionCard.put("markdown", dingMsg.getContent());
            actionCard.put("single_title", dingMsg.getBtnTxt());
            actionCard.put("single_url", dingMsg.getBtnUrl());
            msg.put("action_card", actionCard);
        }
        return msg;
    }

    @Override
    public SendResult asyncSend(String[] msgData) {
        return null;
    }

    public static TimedCache<String, String> getAccessTokenTimedCache(Integer accountId) {
        TAccount account = accountMapper.selectByPrimaryKey(accountId);
        if (account == null) throw new IllegalArgumentException("钉钉账号不存在");
        DingAccountConfig config = JSON.parseObject(account.getAccountConfig(), DingAccountConfig.class);
        return getAccessTokenTimedCache(accountId, config, HttpClientRegistry.get(MessageTypeEnum.DING_CODE, accountId));
    }

    private static TimedCache<String, String> getAccessTokenTimedCache(
            Integer accountId, DingAccountConfig config, OkHttpClient httpClient) {
        // Fingerprint only, never store credentials in cache key or log. Prepared senders keep their
        // exact config when the UI edits a different revision of the same account.
        TokenKey key = new TokenKey(accountId, cn.hutool.crypto.digest.DigestUtil.sha256Hex(
                config.getAppKey() + "\u0000" + config.getAppSecret()));
        return timedCacheMap.compute(key, (ignored, cached) -> {
            if (cached != null && cached.get("accessToken") != null) return cached;
            try {
                String url = GET_TOKEN_URL + "?appkey=" + URLEncoder.encode(config.getAppKey(), "UTF-8")
                        + "&appsecret=" + URLEncoder.encode(config.getAppSecret(), "UTF-8");
                JSONObject response = DingTalkApiUtil.get(httpClient, url);
                if (!response.containsKey("errcode") || response.getIntValue("errcode") != 0
                        || StringUtils.isBlank(response.getString("access_token"))) {
                    throw new IllegalStateException("钉钉拒绝认证");
                }
                TimedCache<String, String> accessTokenTimedCache = CacheUtil.newTimedCache(
                        Math.max(1, response.getLongValue("expires_in") - 60) * 1000);
                accessTokenTimedCache.put("accessToken", response.getString("access_token"));
                return accessTokenTimedCache;
            } catch (Exception e) {
                log.warn("钉钉认证失败（{}）", e.getClass().getSimpleName());
                throw new IllegalStateException("钉钉认证失败");
            }
        });
    }
}
