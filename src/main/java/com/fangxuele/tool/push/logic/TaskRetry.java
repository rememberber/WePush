package com.fangxuele.tool.push.logic;

import com.fangxuele.tool.push.domain.TTaskHis;
import com.fangxuele.tool.push.util.SystemUtil;
import com.opencsv.CSVReader;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Retry only a newly recorded, verified definite rejection artifact, never legacy/unknown rows. */
public final class TaskRetry {
    private TaskRetry() { }
    public static String digest(Path path) throws IOException {
        try(InputStream in=Files.newInputStream(path)){MessageDigest md=MessageDigest.getInstance("SHA-256");in.transferTo(new java.security.DigestOutputStream(OutputStream.nullOutputStream(),md));return HexFormat.of().formatHex(md.digest());}
        catch(java.security.NoSuchAlgorithmException e){throw new IOException(e);}
    }
    public static List<String[]> verifiedRows(TTaskHis history,TaskPreparation.Snapshot snapshot) throws Exception {
        if(!Objects.equals(history.getRetryable(),1)||!Objects.equals(history.getDryRun(),0)||history.getFailFilePath()==null||history.getRemark()==null||!history.getRemark().startsWith("retry:"+snapshot.fingerprint()+":"))throw new IllegalStateException("此历史无可校验的明确失败快照，或任务配置已修改；禁止自动重试");
        Path source=Path.of(history.getFailFilePath()),root=Path.of(SystemUtil.CONFIG_HOME,"data","push_his").toRealPath();
        if(Files.isSymbolicLink(source)||!Files.isRegularFile(source)||!source.toRealPath().getParent().equals(root)||!history.getRemark().equals("retry:"+snapshot.fingerprint()+":"+digest(source)))throw new IllegalStateException("失败文件已变化或位置不安全");
        Map<List<String>,Integer> remaining=new HashMap<>();for(String[] row:snapshot.recipients())remaining.merge(Arrays.asList(row),1,Integer::sum);
        List<String[]> rows=new ArrayList<>();try(CSVReader reader=new CSVReader(new FileReader(source.toFile()))){String[] row;while((row=reader.readNext())!=null){if(snapshot.task().getMsgType()==MessageTypeEnum.HTTP_CODE&&Objects.equals(snapshot.task().getSaveResult(),1)){if(row.length==0)throw new IllegalStateException("结果格式无效");row=Arrays.copyOf(row,row.length-1);}List<String> key=Arrays.asList(row);int count=remaining.getOrDefault(key,0);if(count<=0)throw new IllegalStateException("失败人群与原快照不一致");remaining.put(key,count-1);rows.add(row);}}
        if(rows.isEmpty()||rows.size()!=history.getFailCnt())throw new IllegalStateException("失败结果记录数不一致");return rows;
    }
}
