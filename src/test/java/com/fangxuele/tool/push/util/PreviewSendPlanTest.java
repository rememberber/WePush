package com.fangxuele.tool.push.util;
import com.fangxuele.tool.push.domain.TAccount;
import com.fangxuele.tool.push.domain.TMsg;
import com.fangxuele.tool.push.logic.MessageTypeEnum;
import org.junit.Test;
import static org.junit.Assert.*;

public class PreviewSendPlanTest {
    @Test public void boundsRealTestTargetsAndValidatesMultiColumns() {
        assertEquals(1, PreviewSendPlan.targets(MessageTypeEnum.HTTP_CODE, false, "").size());
        assertArrayEquals(new String[]{"sample", "", "v2"}, PreviewSendPlan.targets(MessageTypeEnum.EMAIL_CODE, false, "sample||v2;").get(0));
        assertThrows(IllegalArgumentException.class, () -> PreviewSendPlan.targets(MessageTypeEnum.EMAIL_CODE, false, ";;;"));
        assertThrows(IllegalArgumentException.class, () -> PreviewSendPlan.targets(MessageTypeEnum.MA_TEMPLATE_CODE, false, "a|"));
        assertThrows(IllegalArgumentException.class, () -> PreviewSendPlan.targets(MessageTypeEnum.DING_CODE, true, "a;".repeat(21)));
    }
    @Test public void exactContentAndAccountConfigChangeInvalidateConfirmationEvenWithinOneTimestamp() {
        TMsg first = new TMsg(), second = new TMsg();
        first.setId(1); second.setId(1);
        first.setContent("first"); second.setContent("first");
        assertTrue(PreviewSendPlan.sameMessage(first, second));
        second.setContent("changed");
        assertFalse(PreviewSendPlan.sameMessage(first, second));
        TAccount a = new TAccount(), b = new TAccount();
        a.setId(2); b.setId(2);
        a.setAccountConfig("synthetic"); b.setAccountConfig("synthetic");
        assertTrue(PreviewSendPlan.sameAccount(a,b));
        b.setAccountConfig("different");
        assertFalse(PreviewSendPlan.sameAccount(a,b));
    }
}
