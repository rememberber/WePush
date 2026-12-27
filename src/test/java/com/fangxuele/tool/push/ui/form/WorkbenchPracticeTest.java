package com.fangxuele.tool.push.ui.form;

import org.junit.Test;
import static org.junit.Assert.*;

public class WorkbenchPracticeTest {
    @Test public void practiceIsPureSyntheticPreview() {
        String preview = WorkbenchPanel.practicePreview();
        for (int i=1;i<=3;i++) {
            assertTrue(preview.contains("demo" + i + "@example.invalid"));
            assertTrue(preview.contains("DEMO-00" + i));
        }
        assertTrue(preview.contains("实际提交：0"));
    }
}
