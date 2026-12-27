package com.fangxuele.tool.push.logic;

import com.alibaba.fastjson.JSON;
import com.fangxuele.tool.push.dao.*;
import com.fangxuele.tool.push.domain.*;
import com.fangxuele.tool.push.logic.msgsender.IMsgSender;
import com.fangxuele.tool.push.logic.msgsender.MsgSenderFactory;
import com.fangxuele.tool.push.util.MybatisUtil;
import com.fangxuele.tool.push.util.AudienceImportStage;
import com.fangxuele.tool.push.ui.dialog.importway.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Confirmation binds exact task, message, account configuration and audience revisions. No credentials in preview. */
public final class TaskPreparation {
    private TaskPreparation() { }
    public record Snapshot(TTask task, TMsg message, TAccount account, TPeople people, List<String[]> recipients, String fingerprint) {
        public String preview() {
            String sample = recipients.stream().limit(3).map(row -> mask(row[0]) + "（"+row.length+"列）").reduce((a,b)->a+"\n"+b).orElse("无");
            return "任务："+task.getTitle()+"\n渠道："+MessageTypeEnum.getName(task.getMsgType())+"\n账号："+account.getAccountName()+"\n消息模板："+message.getMsgName()+"\n人群："+people.getPeopleName()+"（"+recipients.size()+"条）\n线程："+ task.getThreadCnt()+"\n消息内容预览（敏感字段隐藏）：\n"+templatePreview(message.getContent())+"\n脱敏人群预览：\n"+sample+(Objects.equals(task.getResultAlert(),1)?"\n注意：本任务还配置了结果邮件提醒。":"");
        }
    }
    private static String templatePreview(String content) {
        try {
            Object parsed=JSON.parse(content);String text=JSON.toJSONString(redact(parsed));
            return text.length()>400?text.substring(0,400)+"…":text;
        } catch(RuntimeException e){return "无法安全显示结构化模板；请在消息编辑页核对。";}
    }
    private static Object redact(Object value){
        if(value instanceof Map<?,?> map){Map<String,Object> out=new LinkedHashMap<>();map.forEach((k,v)->{String key=String.valueOf(k);out.put(key,key.toLowerCase(Locale.ROOT).matches(".*(password|secret|token|authorization|cookie|header|webhook|credential|url|host|accesskey|appkey|signature).*")?"[已隐藏]":redact(v));});return out;}
        if(value instanceof List<?> list)return list.stream().map(TaskPreparation::redact).toList();
        return value;
    }
    private static String mask(String value){if(value==null||value.isEmpty())return "[空]";return value.codePointCount(0,value.length())>4?value.substring(0,value.offsetByCodePoints(0,2))+"***":"***";}
    private static <T>T mapper(Class<T> t){return MybatisUtil.getSqlSession().getMapper(t);}
    private static <T>T required(T x,String label){if(x==null)throw new IllegalStateException(label+"不存在");return x;}
    private static String fingerprint(Object...items){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.toJSONString(items).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException("无法生成准备快照",e);}}
    public static Snapshot snapshot(int id){return MybatisUtil.withSessionLock(()->read(id));}
    private static <T>T copy(T item,Class<T> type){return JSON.parseObject(JSON.toJSONString(item),type);}
    private static Snapshot read(int id){
        TTask t=required(mapper(TTaskMapper.class).selectByPrimaryKey(id),"任务");
        TMsg m=required(mapper(TMsgMapper.class).selectByPrimaryKey(t.getMessageId()),"消息");
        TAccount a=required(mapper(TAccountMapper.class).selectByPrimaryKey(t.getAccountId()),"账号");
        TPeople p=required(mapper(TPeopleMapper.class).selectByPrimaryKey(t.getPeopleId()),"人群");
        if(!Objects.equals(t.getAccountId(),m.getAccountId())||!Objects.equals(t.getAccountId(),p.getAccountId())||!Objects.equals(t.getMsgType(),m.getMsgType())||!Objects.equals(t.getMsgType(),p.getMsgType()))throw new IllegalStateException("任务、账号、消息与人群不匹配");
        List<TPeopleData> rows=mapper(TPeopleDataMapper.class).selectByPeopleId(p.getId()).stream().sorted(Comparator.comparing(TPeopleData::getId)).toList();
        List<String[]> recipients=rows.stream().map(r->JSON.parseObject(r.getVarData(),String[].class)).toList();
        if(recipients.isEmpty()||recipients.stream().anyMatch(row->row==null||row.length==0||row[0]==null||row[0].isBlank()))throw new IllegalStateException("目标人群为空或有无效记录");
        if(t.getThreadCnt()==null||t.getThreadCnt()<1||t.getThreadCnt()>1000)throw new IllegalStateException("线程数必须在 1～1000 之间");
        if(Objects.equals(t.getTaskMode(),TaskModeEnum.INFINITY_TASK_CODE)&&(t.getMaxThreadCnt()==null||t.getMaxThreadCnt()<t.getThreadCnt()||t.getMaxThreadCnt()>1000))throw new IllegalStateException("性能模式最大并发必须在初始线程数～1000之间");
        if(Objects.equals(t.getIntervalPush(),1)&&(t.getIntervalTime()==null||t.getIntervalTime()<0))throw new IllegalStateException("推送间隔无效");
        return new Snapshot(copy(t,TTask.class),copy(m,TMsg.class),copy(a,TAccount.class),copy(p,TPeople.class),recipients,fingerprint(t,m,a,p,rows));
    }
    public static Thread prepare(int id,String approvedFingerprint,boolean dryRun,List<String[]> subset){
        TaskExecutionGuard.Lease lease=TaskExecutionGuard.tryAcquire(id);if(lease==null)throw new IllegalStateException("任务已运行或正在准备，本次执行已跳过");
        try {return prepareReserved(id,approvedFingerprint,dryRun,subset,lease);}catch(RuntimeException e){lease.close();throw e;}
    }
    private static Thread prepareReserved(int id,String approvedFingerprint,boolean dryRun,List<String[]> subset,TaskExecutionGuard.Lease lease){return MybatisUtil.withSessionLock(()->{
        Snapshot s=read(id);
        if(!s.fingerprint().equals(approvedFingerprint))throw new IllegalStateException("任务、消息、账号或人群已发生变化，请重新确认");
        if(subset!=null){Map<List<String>,Integer> available=new HashMap<>();for(String[] row:s.recipients())available.merge(Arrays.asList(row),1,Integer::sum);for(String[] row:subset){List<String> key=Arrays.asList(row);int left=available.getOrDefault(key,0);if(left<1)throw new IllegalStateException("重试目标不属于已确认人群");available.put(key,left-1);}}
        List<String[]> recipients=(subset==null?s.recipients():subset).stream().map(String[]::clone).toList();
        if(recipients.isEmpty())throw new IllegalStateException("没有可以执行的目标记录");
        boolean infinity=Objects.equals(s.task().getTaskMode(),TaskModeEnum.INFINITY_TASK_CODE);
        int count=infinity?s.task().getMaxThreadCnt():Math.min(s.task().getThreadCnt(),recipients.size());
        List<IMsgSender> senders=new ArrayList<>(count);
        for(int i=0;i<count;i++){IMsgSender sender;try{sender=MsgSenderFactory.getMsgSender(s.message().getId(),dryRun?1:0);}catch(RuntimeException e){throw new IllegalStateException("无法准备渠道发送器，请检查账号及模板配置");}if(sender==null)throw new IllegalStateException("不支持此消息渠道");senders.add(sender);}
        if(infinity){InfinityTaskRunThread runner=new InfinityTaskRunThread(s.task(),s.message(),recipients,senders,dryRun?1:0);runner.reserve(lease); runner.setRetryFingerprint(s.fingerprint()); return runner;}
        TaskRunThread runner=new TaskRunThread(s.task(),s.message(),recipients,senders,dryRun?1:0);runner.reserve(lease);runner.setRetryFingerprint(s.fingerprint());return runner;
    });}
    /** A single per-job and per-audience lease protects refresh and freezing; failed refresh cannot send stale rows. */
    public static Thread prepareScheduled(int id){
        TaskExecutionGuard.Lease lease=TaskExecutionGuard.tryAcquire(id); if(lease==null)return null;
        try{
            TTask task=required(mapper(TTaskMapper.class).selectByPrimaryKey(id),"任务");
            if(!Objects.equals(task.getScheduleEnabled(),1)||!Objects.equals(task.getTaskPeriod(),TaskTypeEnum.SCHEDULE_TASK_CODE)){lease.close();return null;}
            return AudienceImportStage.withAudienceLock(task.getPeopleId(),()->{
                if(Objects.equals(task.getReimportPeople(),1)){
                    TPeopleImportConfig config=required(mapper(TPeopleImportConfigMapper.class).selectByPeopleId(task.getPeopleId()),"重导入配置");
                    switch(Integer.parseInt(config.getLastWay())){
                        case PeopleImportWayEnum.BY_FILE_CODE -> new ImportByFile(task.getPeopleId()).reImport();
                        case PeopleImportWayEnum.BY_SQL_CODE -> new ImportBySQL(task.getPeopleId()).reImport();
                        case PeopleImportWayEnum.BY_NUM_CODE -> new ImportByNum(task.getPeopleId()).reImport();
                        case PeopleImportWayEnum.BY_WX_MP_CODE -> new ImportByWxMp(task.getPeopleId()).reImport();
                        case PeopleImportWayEnum.BY_WX_CP_CODE -> new ImportByWxCp(task.getPeopleId()).reImport();
                        case PeopleImportWayEnum.BY_DING_CODE -> new ImportByDing(task.getPeopleId()).reImport();
                        default -> throw new IllegalStateException("不支持的自动重导入方式");
                    }
                }
                Snapshot snapshot=snapshot(id);
                if(!Objects.equals(snapshot.task().getScheduleEnabled(),1)||!Objects.equals(snapshot.task().getPeopleId(),task.getPeopleId())){lease.close();return null;}
                return prepareReserved(id,snapshot.fingerprint(),false,null,lease);
            });
        }catch(RuntimeException e){lease.close();throw e;}
    }
}
