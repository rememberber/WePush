package com.fangxuele.tool.push.util;

import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Validation and immutable revision comparisons for a confirmed actual test send. */
public final class PreviewSendPlan {
    private PreviewSendPlan() {}
    public static List<String[]> targets(int type, boolean dingRobot, String expression) {
        List<String[]> result = new ArrayList<>();
        String input = expression == null ? "" : expression;
        for (String part : input.split(";", -1)) {
            if (part.isBlank()) continue;
            String[] columns = part.split("\\|", -1);
            if (type == MessageTypeEnum.MA_TEMPLATE_CODE &&
                    (columns.length < 2 || columns[0].isBlank() || columns[1].isBlank())) {
                throw new IllegalArgumentException("小程序模板测试目标须为 openid|formId");
            }
            result.add(columns);
        }
        boolean allowsEmpty = type == MessageTypeEnum.HTTP_CODE || type == MessageTypeEnum.FEISHU_CODE ||
                type == MessageTypeEnum.DING_CODE && dingRobot;
        if (result.isEmpty()) {
            if (!allowsEmpty) throw new IllegalArgumentException("请填写真实测试目标");
            result.add(new String[]{""});
        }
        if (result.size() > 20) throw new IllegalArgumentException("实际测试最多 20 条；批量发送请使用推送任务");
        return List.copyOf(result);
    }

    public static boolean sameMessage(TMsg expected, TMsg actual) {
        return expected != null && actual != null && Objects.equals(expected.getId(), actual.getId())
                && Objects.equals(expected.getMsgType(), actual.getMsgType())
                && Objects.equals(expected.getAccountId(), actual.getAccountId())
                && Objects.equals(expected.getMsgName(), actual.getMsgName())
                && Objects.equals(expected.getModifiedTime(), actual.getModifiedTime())
                && Objects.equals(expected.getContent(), actual.getContent());
    }

    public static boolean sameAccount(TAccount expected, TAccount actual) {
        return expected != null && actual != null && Objects.equals(expected.getId(), actual.getId())
                && Objects.equals(expected.getMsgType(), actual.getMsgType())
                && Objects.equals(expected.getAccountName(), actual.getAccountName())
                && Objects.equals(expected.getModifiedTime(), actual.getModifiedTime())
                && Objects.equals(expected.getAccountConfig(), actual.getAccountConfig());
    }
}
