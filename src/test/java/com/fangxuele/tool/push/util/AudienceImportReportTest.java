package com.fangxuele.tool.push.util;
import org.junit.Test;
import static org.junit.Assert.*;
public class AudienceImportReportTest {
    @Test public void invalidRowReportHasSafeStructuredDetails(){
        Exception failure=assertThrows(IllegalArgumentException.class,()->AudienceFileSource.readPaste(
            "pin,name\n,synthetic-sensitive-note",new AudienceFileSource.Options(true,"pin","UTF-8"),',',ignored->{}));
        String report=AudienceImportReport.text(failure);
        assertTrue(report.contains("记录序号）：2"));
        assertTrue(report.contains("字段：接收人"));assertTrue(report.contains("接收人为空"));
        assertFalse(report.contains("synthetic-sensitive-note"));assertTrue(report.contains("首个"));
    }
    @Test public void providerAndSqlExceptionsDoNotLeakRawMessage(){
        String report=AudienceImportReport.text(new RuntimeException("jdbc:password=secret value user=private-recipient"));
        assertFalse(report.contains("secret"));assertFalse(report.contains("private-recipient"));
        assertTrue(report.contains("行号：未知"));assertTrue(report.contains("原人群保持不变"));
    }
}
