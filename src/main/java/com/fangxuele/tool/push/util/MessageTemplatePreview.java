package com.fangxuele.tool.push.util;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Offline template sample renderer. Intentionally substitutes only the documented
 * simple tokens: never invokes Velocity, provider APIs, scripts or network.
 */
public final class MessageTemplatePreview {
    private static final Pattern TOKEN = Pattern.compile(
            "(?<![\\\\])\\$(?:\\{(var\\d+|NICK_NAME|ENTER|DATE_TIME|DATE|TIME)}|(var\\d+|NICK_NAME|ENTER|DATE_TIME|DATE|TIME)(?![\\w]))");
    private MessageTemplatePreview() {}

    public static String render(String source, List<String> sampleColumns, LocalDateTime now) {
        if (source == null) return "";
        Map<String, String> builtins = Map.of("NICK_NAME", "示例用户", "ENTER", "\n",
                "DATE", now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd")),
                "TIME", now.format(DateTimeFormatter.ofPattern("HH:mm:ss")),
                "DATE_TIME", now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")));
        Matcher matcher = TOKEN.matcher(source);
        StringBuilder output = new StringBuilder();
        while (matcher.find()) {
            String key = matcher.group(1) == null ? matcher.group(2) : matcher.group(1);
            String replacement = builtins.get(key);
            if (replacement == null && key.startsWith("var")) {
                try {
                    int index = Integer.parseInt(key.substring(3));
                    replacement = index < sampleColumns.size() ? sampleColumns.get(index) : "〔缺少第" + (index + 1L) + "列〕";
                } catch (NumberFormatException overflow) { replacement = "〔变量索引无效〕"; }
            }
            matcher.appendReplacement(output, Matcher.quoteReplacement(replacement == null ? matcher.group() : replacement));
        }
        matcher.appendTail(output);
        return output.toString();
    }
}
