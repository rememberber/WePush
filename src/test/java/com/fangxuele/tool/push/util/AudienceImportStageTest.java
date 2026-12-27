package com.fangxuele.tool.push.util;

import cn.hutool.json.JSONUtil;
import com.fangxuele.tool.push.dao.TPeopleDataMapper;
import com.fangxuele.tool.push.dao.TPeopleImportConfigMapper;
import com.fangxuele.tool.push.domain.TPeopleData;
import com.fangxuele.tool.push.domain.TPeopleImportConfig;
import org.apache.ibatis.io.Resources;
import org.apache.ibatis.session.*;
import org.junit.*;
import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import static org.junit.Assert.*;

public class AudienceImportStageTest {
    private Path db;
    private SqlSessionFactory factory;
    @Before public void setup()throws Exception{
        db=Files.createTempFile("wepush-audience-test-", ".db");
        String url="jdbc:sqlite:"+db;
        try(Connection c=DriverManager.getConnection(url);Statement st=c.createStatement();InputStream in=Resources.getResourceAsStream("db_init.sql")){
            for(String sql:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8).split(";"))if(!sql.isBlank())st.execute(sql);
            st.execute("insert into t_people(id,msg_type,account_id,people_name) values(1,1,1,'fixture')");
            st.execute("insert into t_people_data(people_id,pin,var_data,data_version) values(1,'old','[\"old\"]','v0')");
            st.execute("insert into t_people_import_config(people_id,last_way,last_data_version) values(1,'1','v0')");
        }
        Properties props=new Properties();props.setProperty("url",url);
        try(InputStream in=Resources.getResourceAsStream("mybatis-config.xml")){factory=new SqlSessionFactoryBuilder().build(in,props);}
    }
    @After public void cleanup()throws Exception{
        // SqlSession.close returns connections to the MyBatis pool, which still holds
        // the SQLite file open. Windows correctly rejects deletion until the pool closes.
        if(factory!=null && factory.getConfiguration().getEnvironment().getDataSource()
                instanceof org.apache.ibatis.datasource.pooled.PooledDataSource pool) pool.forceCloseAll();
        if(db!=null) {
            Files.deleteIfExists(db);
            Files.deleteIfExists(Path.of(db+"-wal"));
            Files.deleteIfExists(Path.of(db+"-shm"));
        }
    }
    private static TPeopleImportConfig config(){
        TPeopleImportConfig c=new TPeopleImportConfig();c.setPeopleId(1);c.setLastWay("1");c.setLastDataVersion("v1");return c;
    }
    private static TPeopleData row(String pin,String value){
        TPeopleData d=new TPeopleData();d.setPeopleId(1);d.setPin(pin);d.setVarData(JSONUtil.toJsonStr(new String[]{pin,value}));d.setDataVersion("v1");return d;
    }
    private void assertOld(){
        try(SqlSession s=factory.openSession()){
            assertEquals("old",s.getMapper(TPeopleDataMapper.class).selectByPeopleId(1).get(0).getPin());
            assertEquals("v0",s.getMapper(TPeopleImportConfigMapper.class).selectByPeopleId(1).getLastDataVersion());
        }
    }
    @Test public void replacementCommitAndDedupe(){
        try(AudienceImportStage stage=new AudienceImportStage(config(),true);SqlSession s=factory.openSession(false)){
            stage.add(row("new","a"));stage.add(row("new","a"));assertEquals(1,stage.count());assertEquals(1,stage.duplicates());
            stage.publish(s,true);s.commit();
        }
        try(SqlSession s=factory.openSession()){
            assertEquals(List.of("new"),s.getMapper(TPeopleDataMapper.class).selectByPeopleId(1).stream().map(TPeopleData::getPin).toList());
            assertEquals("v1",s.getMapper(TPeopleImportConfigMapper.class).selectByPeopleId(1).getLastDataVersion());
        }
    }
    @Test public void exceptionAfterDeleteRollsBackOldRowsAndConfig()throws Exception{
        try(Connection c=DriverManager.getConnection("jdbc:sqlite:"+db);Statement st=c.createStatement()){
            st.execute("create trigger reject_new before insert on t_people_data when new.pin='bad' begin select raise(abort,'fixture failure'); end");
        }
        try(AudienceImportStage stage=new AudienceImportStage(config(),true);SqlSession s=factory.openSession(false)){
            for(int i=0;i<201;i++)stage.add(row("valid-"+i,"x"));
            stage.add(row("bad","x"));
            assertThrows(RuntimeException.class,()->stage.publish(s,true));
            s.rollback();
        }
        assertOld();
    }
    @Test public void cancellationConflictAndEmptyDoNotPublish(){
        try(AudienceImportStage stage=new AudienceImportStage(config(),true)){
            stage.add(row("new","a"));
            assertThrows(IllegalArgumentException.class,()->stage.add(row("new","b")));
        }
        assertOld();
        try(AudienceImportStage empty=new AudienceImportStage(config(),true);SqlSession s=factory.openSession(false)){
            assertThrows(IllegalStateException.class,()->empty.publish(s,true));
        }
        assertOld();
    }
    @Test public void manualCancellationDiscardsStage(){
        try(AudienceImportStage stage=new AudienceImportStage(config(),false)){
            stage.add(row("new","a"));assertTrue(AudienceImportStage.cancelManual(1));
            assertThrows(java.util.concurrent.CancellationException.class,()->stage.add(row("new2","b")));
        }
        assertFalse(AudienceImportStage.cancelManual(1));assertOld();
    }
    @Test public void appendDisablesUnsafeRefresh(){
        try(AudienceImportStage stage=new AudienceImportStage(config(),false);SqlSession s=factory.openSession(false)){
            stage.add(row("new","a"));stage.publish(s,false);s.commit();
        }
        try(SqlSession s=factory.openSession()){
            assertEquals(Long.valueOf(2),s.getMapper(TPeopleDataMapper.class).countByPeopleId(1));
            assertEquals(Long.valueOf(1),s.getMapper(TPeopleDataMapper.class).countVersionMismatch(1,"v1"));
            assertThrows(IllegalStateException.class,()->AudienceImportStage.requireReplayable(s.getMapper(TPeopleImportConfigMapper.class).selectByPeopleId(1)));
        }
    }
    @Test public void legacyMpMetadataFailsClosed(){
        assertThrows(IllegalStateException.class,()->com.fangxuele.tool.push.ui.dialog.importway.config.WxMpImportConfig.fromReplayMetadata("{\"userType\":1}"));
        assertThrows(IllegalStateException.class,()->com.fangxuele.tool.push.ui.dialog.importway.config.WxMpImportConfig.fromReplayMetadata("{\"userType\":3,\"importBasicInfo\":true,\"importAvatar\":false}"));
        var metadata=com.fangxuele.tool.push.ui.dialog.importway.config.WxMpImportConfig.fromReplayMetadata("{\"userType\":2,\"tagId\":123,\"importBasicInfo\":true,\"importAvatar\":false}");
        assertEquals(Long.valueOf(123),metadata.getTagId());assertTrue(metadata.isImportBasicInfo());assertFalse(metadata.isImportAvatar());
        assertTrue(com.fangxuele.tool.push.ui.dialog.importway.config.WxMpImportConfig.fromReplayMetadata(JSONUtil.toJsonStr(metadata)).isImportBasicInfo());
    }
    @Test public void paginationFindsBeyondFirstPage(){
        try(AudienceImportStage stage=new AudienceImportStage(config(),true);SqlSession s=factory.openSession(false)){
            for(int i=0;i<205;i++)stage.add(row("synthetic"+i,"%_literal"));
            stage.publish(s,true);s.commit();
        }
        try(SqlSession s=factory.openSession()){
            TPeopleDataMapper mapper=s.getMapper(TPeopleDataMapper.class);
            assertEquals(Long.valueOf(205),mapper.countSearch(1,"%_literal"));
            assertEquals(5,mapper.selectPage(1,"%_literal",100,200).size());
            assertEquals(Long.valueOf(1),mapper.countSearch(1,"synthetic204"));
        }
    }
}
