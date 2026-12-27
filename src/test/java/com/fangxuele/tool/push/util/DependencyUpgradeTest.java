package com.fangxuele.tool.push.util;

import cn.hutool.poi.excel.ExcelUtil;
import com.alibaba.fastjson.JSON;
import com.fangxuele.tool.push.bean.VersionSummary;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import java.io.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import static org.junit.Assert.*;

public class DependencyUpgradeTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void charsetDetectionPreservesUnicodeAndGb18030()throws Exception{
        String sample="姓名,手机号,金额\n你好世界,测试账号,正常导入\n中文数据,文件内容,字符集检测\n".repeat(20);
        for(Charset encoding:List.of(StandardCharsets.UTF_8,Charset.forName("GB18030"),StandardCharsets.UTF_16)){
            File file=temp.newFile();Files.writeString(file.toPath(),sample,encoding);Charset detected=FileCharSetUtil.getCharSet(file);assertEquals(encoding+" detected "+detected,sample,Files.readString(file.toPath(),detected));
        }
    }
    @Test public void realExcelXlsxWriteAndStreamingRead()throws Exception{
        File file=new File(temp.getRoot(),"sample.xlsx");try(var writer=ExcelUtil.getBigWriter(file)){writer.write(List.of(List.of("姓名","值"),List.of("测试",123)));}
        List<List<Object>> rows=new ArrayList<>();ClassicExcelReader.readFirstSheet(file,(sheet,row,cells)->rows.add(new ArrayList<>(cells)));assertEquals(2,rows.size());assertEquals("测试",rows.get(1).get(0));assertEquals("123",rows.get(1).get(1).toString());
    }
    @Test public void legacyExcelXlsAndSparseColumns()throws Exception{
        File file=new File(temp.getRoot(),"legacy.xls");try(var book=new org.apache.poi.hssf.usermodel.HSSFWorkbook();var out=new FileOutputStream(file)){var sheet=book.createSheet("first");sheet.createRow(0).createCell(0).setCellValue("姓名");var row=sheet.createRow(1);row.createCell(0).setCellValue("测试");row.createCell(2).setCellValue("第三列");book.write(out);}
        List<List<Object>> rows=new ArrayList<>();ClassicExcelReader.readFirstSheet(file,(sheet,row,cells)->rows.add(new ArrayList<>(cells)));assertEquals(2,rows.size());assertEquals("测试",rows.get(1).get(0));assertEquals("第三列",rows.get(1).get(2));
    }
    @Test public void classicVersionIndexRemainsCompatibleWithFastjson2()throws Exception{
        try(var input=getClass().getResourceAsStream("/version_summary.json")){assertNotNull(input);VersionSummary s=JSON.parseObject(new String(input.readAllBytes(),StandardCharsets.UTF_8),VersionSummary.class);assertNotNull(s.getVersionIndex());Map<?,?> indices=JSON.parseObject(s.getVersionIndex(),Map.class);assertTrue(indices.containsKey(s.getCurrentVersion()));}
    }
    @Test public void actualDatabaseDriversAndPoolConfigurationWithoutConnections()throws Exception{
        assertTrue(new com.mysql.cj.jdbc.Driver().acceptsURL("jdbc:mysql://127.0.0.1:3306/synthetic"));assertTrue(new com.microsoft.sqlserver.jdbc.SQLServerDriver().acceptsURL("jdbc:sqlserver://127.0.0.1:1433"));assertTrue(new org.sqlite.JDBC().acceptsURL("jdbc:sqlite::memory:"));
        try(HikariDataSource ds=new HikariDataSource()){HikariUtil.configureDataSource(ds,HikariUtil.DB_TYPE_MYSQL,"127.0.0.1:3306/synthetic","fixture","fixture");assertEquals("jdbc:mysql://127.0.0.1:3306/synthetic",ds.getJdbcUrl());assertEquals("fixture",ds.getUsername());}
    }
    @Test public void groupedSettingsKeepOriginalKeys()throws Exception{
        File file=temp.newFile();Files.writeString(file.toPath(),"[setting.normal]\nbeforeVersion=v_5.1.4\nautoCheckUpdate=false\n");
        var setting=new cn.hutool.setting.Setting(file,StandardCharsets.UTF_8,false);setting.putByGroup("beforeVersion","setting.normal","v_5.1.5");setting.store(file);
        var reopened=new cn.hutool.setting.Setting(file,StandardCharsets.UTF_8,false);assertEquals("v_5.1.5",reopened.getStr("beforeVersion","setting.normal",""));assertFalse(reopened.getBool("autoCheckUpdate","setting.normal",true));
    }

}
