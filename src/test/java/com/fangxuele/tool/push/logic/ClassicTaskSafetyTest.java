package com.fangxuele.tool.push.logic;

import com.fangxuele.tool.push.dao.*;
import com.fangxuele.tool.push.domain.*;
import com.fangxuele.tool.push.logic.msgsender.*;
import com.fangxuele.tool.push.util.*;
import org.junit.*;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public class ClassicTaskSafetyTest {
    @Rule public TemporaryFolder temp=new TemporaryFolder();
    @Test public void leaseIsExclusiveAndFenced(){
        TaskExecutionGuard.Lease first=TaskExecutionGuard.tryAcquire(123456);
        assertNotNull(first);assertFalse(com.fangxuele.tool.push.update.ClassicUpdateGuard.beginUpdate());assertNull(TaskExecutionGuard.tryAcquire(123456));assertTrue(TaskExecutionGuard.isActive(123456));
        first.close();TaskExecutionGuard.Lease second=TaskExecutionGuard.tryAcquire(123456);assertNotNull(second);first.close();assertTrue(TaskExecutionGuard.isActive(123456));second.close();assertFalse(TaskExecutionGuard.isActive(123456));
        assertTrue(com.fangxuele.tool.push.update.ClassicUpdateGuard.beginUpdate());try{assertNull(TaskExecutionGuard.tryAcquire(123456));}finally{com.fangxuele.tool.push.update.ClassicUpdateGuard.cancelUpdate();}
    }
    @Test public void isolatedWorkersAndRecovery()throws Exception{
        Path home=temp.newFolder().toPath(), log=home.resolve("result.log");
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        Process child=new ProcessBuilder(java,"-Djava.awt.headless=true","-Duser.home="+home,"-cp",System.getProperty("surefire.test.class.path",System.getProperty("java.class.path")),getClass().getName()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
        boolean done=child.waitFor(45,TimeUnit.SECONDS);if(!done)child.destroyForcibly();assertTrue(Files.readString(log),done);assertEquals(Files.readString(log),0,child.exitValue());assertTrue(Files.readString(log).contains("CLASSIC_TASK_SAFETY_OK"));
    }
    private static <T>T mapper(Class<T> type){return MybatisUtil.getSqlSession().getMapper(type);}
    public static void main(String[] args)throws Exception{
        UpgradeUtil.smoothUpgrade();
        try{
            TAccount account=new TAccount();account.setId(1);account.setMsgType(MessageTypeEnum.HTTP_CODE);account.setAccountName("Synthetic account");account.setAccountConfig("{}");mapper(TAccountMapper.class).insert(account);
            TMsg msg=new TMsg();msg.setId(1);msg.setAccountId(1);msg.setMsgType(MessageTypeEnum.HTTP_CODE);msg.setMsgName("Fixture");msg.setContent("{}");mapper(TMsgMapper.class).insert(msg);
            TPeople people=new TPeople();people.setId(1);people.setAccountId(1);people.setMsgType(MessageTypeEnum.HTTP_CODE);people.setPeopleName("Fixture");mapper(TPeopleMapper.class).insert(people);
            List<String[]> rows=List.of(new String[]{"accepted"},new String[]{"rejected"},new String[]{"unknown"});
            for(String[] row:rows){TPeopleData d=new TPeopleData();d.setPeopleId(1);d.setVarData(com.alibaba.fastjson.JSON.toJSONString(row));mapper(TPeopleDataMapper.class).insert(d);}
            IMsgSender fake=new IMsgSender(){public SendResult send(String[] row){SendResult r=new SendResult();switch(row[0]){case "accepted"->r.setOutcome(SendResult.Outcome.ACCEPTED);case "rejected"->r.setOutcome(SendResult.Outcome.REJECTED);default->r.setOutcome(SendResult.Outcome.UNKNOWN);}return r;}public SendResult asyncSend(String[] row){return send(row);}};
            for(int mode:new int[]{TaskModeEnum.FIX_THREAD_TASK_CODE,TaskModeEnum.INFINITY_TASK_CODE}){
                TTask task=new TTask();task.setTitle("Synthetic task "+mode);task.setMsgType(MessageTypeEnum.HTTP_CODE);task.setAccountId(1);task.setMessageId(1);task.setPeopleId(1);task.setTaskMode(mode);task.setTaskPeriod(TaskTypeEnum.MANUAL_TASK_CODE);task.setThreadCnt(2);task.setMaxThreadCnt(2);task.setResultAlert(0);task.setIntervalPush(0);task.setSaveResult(0);task.setReimportPeople(0);mapper(TTaskMapper.class).insert(task);
                TaskPreparation.Snapshot snapshot=TaskPreparation.snapshot(task.getId());
                if(mode==TaskModeEnum.FIX_THREAD_TASK_CODE){TaskRunThread run=new TaskRunThread(task,msg,rows,List.of(fake,fake),0);run.setRetryFingerprint(snapshot.fingerprint());run.run();}
                else{InfinityTaskRunThread run=new InfinityTaskRunThread(task,msg,rows,List.of(fake,fake),0);run.setRetryFingerprint(snapshot.fingerprint());run.run();}
                TTaskHis h=mapper(TTaskHisMapper.class).selectByTaskId(task.getId()).getFirst();
                assertEquals(Integer.valueOf(1),h.getSuccessCnt());assertEquals(Integer.valueOf(1),h.getFailCnt());assertEquals(Integer.valueOf(1),h.getUnknownCnt());assertEquals(Integer.valueOf(TaskStatusEnum.INTERRUPTED_CODE),h.getStatus());
                assertEquals("rejected",TaskRetry.verifiedRows(h,snapshot).getFirst()[0]);assertTrue(Files.readString(Path.of(h.getUnknownFilePath())).contains("unknown"));assertFalse(Files.readString(Path.of(h.getFailFilePath())).contains("unknown"));assertNull(h.getNoSendFilePath());
                Files.writeString(Path.of(h.getFailFilePath()),"tampered");assertThrows(IllegalStateException.class,()->TaskRetry.verifiedRows(h,snapshot));
                TTaskHis unfinished=new TTaskHis();unfinished.setTaskId(task.getId());unfinished.setTaskMode(mode);unfinished.setStatus(TaskStatusEnum.RUNNING_CODE);unfinished.setDryRun(0);mapper(TTaskHisMapper.class).insert(unfinished);
                assertEquals(1,mapper(TTaskHisMapper.class).recoverInterrupted());assertEquals(Integer.valueOf(TaskStatusEnum.INTERRUPTED_CODE),mapper(TTaskHisMapper.class).selectByPrimaryKey(unfinished.getId()).getStatus());
            }
            System.out.println("CLASSIC_TASK_SAFETY_OK");
        }finally{HttpClientRegistry.shutdown();MybatisUtil.getSqlSession().close();}
    }
}
