package com.fangxuele.tool.push.util;

import org.junit.Test;
import java.time.LocalDateTime;
import java.util.List;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class MessageTemplatePreviewTest {
    @Test public void replacesOnlyWhitelistedSimpleTokensAndDoesNotExecuteLogic() {
        LocalDateTime now = LocalDateTime.of(2026, 12, 27, 8, 9, 10);
        String rendered = MessageTemplatePreview.render(
                "$var0 / ${var1} / $var9 / ${NICK_NAME} / ${DATE_TIME} / \\$var2 / #if($unknown)raw#end / $arbitrary.method()",
                List.of("模拟$1\\", "样例"), now);
        assertTrue(rendered.contains("模拟$1\\ / 样例 / 〔缺少第10列〕 / 示例用户 / 2026-12-27 08:09:10"));
        assertTrue(rendered.contains("\\$var2 / #if($unknown)raw#end / $arbitrary.method()"));
        assertEquals("样例\n2026-12-27", MessageTemplatePreview.render("$var0${ENTER}$DATE", List.of("样例"), now));
    }
}
