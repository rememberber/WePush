package com.fangxuele.tool.push.util;

import cn.hutool.core.date.DateUtil;
import com.fangxuele.tool.push.logic.PushControl;
import com.fangxuele.tool.push.logic.msgsender.WxMpTemplateMsgSender;
import me.chanjar.weixin.common.error.WxErrorException;
import me.chanjar.weixin.mp.api.WxMpService;
import org.apache.velocity.VelocityContext;
import org.apache.velocity.app.VelocityEngine;

import java.io.StringWriter;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <pre>
 * 模板工具
 * </pre>
 *
 * @author <a href="https://github.com/rememberber">RememBerBer</a>
 * @since 2019/1/5.
 */
public class TemplateUtil {

    private static final VelocityEngine velocityEngine;

    /**
     * openId → nickname，避免推送热路径每条同步打微信 API。
     */
    private record NickKey(WxMpService service, String openId) {}
    private record RenderContext(boolean offline, WxMpService service) {}
    private static final Map<NickKey, String> NICK_NAME_CACHE = new ConcurrentHashMap<>();
    private static final ThreadLocal<RenderContext> RENDER_CONTEXT = new ThreadLocal<>();

    /** Scope lasts for one dispatch, including batch rendering, and is always removed from reused workers. */
    public interface Scope extends AutoCloseable { @Override void close(); }
    public static Scope scope(boolean offline, WxMpService service) {
        RenderContext before = RENDER_CONTEXT.get();
        RENDER_CONTEXT.set(new RenderContext(offline, service));
        return () -> {
            if (before == null) RENDER_CONTEXT.remove(); else RENDER_CONTEXT.set(before);
        };
    }

    static {
        velocityEngine = new VelocityEngine();
        velocityEngine.init();
    }

    public static String evaluate(String content, VelocityContext velocityContext) {

        if (content == null) return "";
        if (content.contains("NICK_NAME")) {
            String nickName = resolveNickName(velocityContext);
            velocityContext.put("NICK_NAME", nickName);
        }

        velocityContext.put("ENTER", "\n");
        Date now = new Date();
        velocityContext.put("DATE", DateUtil.today());
        velocityContext.put("TIME", DateUtil.formatTime(now));
        velocityContext.put("DATE_TIME", DateUtil.formatDateTime(now));

        StringWriter writer = new StringWriter();
        velocityEngine.evaluate(velocityContext, writer, "", content);

        return writer.toString();
    }

    private static String resolveNickName(VelocityContext velocityContext) {
        RenderContext context = RENDER_CONTEXT.get();
        // No configured global account lookup: previews and unknown callers are offline by default.
        if (context == null || context.offline()) return "示例用户";
        if (context.service() == null) return "";
        Object openIdObj = velocityContext.get(PushControl.TEMPLATE_VAR_PREFIX + "0");
        if (openIdObj == null || openIdObj.toString().isEmpty()) return "";
        NickKey key = new NickKey(context.service(), openIdObj.toString());
        // Bounded cache, separated by exact frozen WeChat service identity.
        if (NICK_NAME_CACHE.size() >= 10_000) NICK_NAME_CACHE.clear();
        return NICK_NAME_CACHE.computeIfAbsent(key, candidate -> {
            try {
                return java.util.Objects.toString(candidate.service().getUserService().userInfo(candidate.openId()).getNickname(), "");
            } catch (Exception failure) {
                return "";
            }
        });
    }

    /**
     * 账号切换等场景可清空缓存。
     */
    public static void clearNickNameCache() {
        NICK_NAME_CACHE.clear();
    }
}
