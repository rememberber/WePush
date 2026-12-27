package com.fangxuele.tool.push.util;

import com.fangxuele.tool.push.dao.*;
import com.fangxuele.tool.push.domain.TPeopleData;
import java.util.*;

/** All audience edits share the same lease used by import and task snapshots. */
public final class AudienceMutation {
    private AudienceMutation(){}
    public static void deleteMembers(Integer peopleId,List<Integer> ids){
        mutate(peopleId,session->{
            TPeopleDataMapper data=session.getMapper(TPeopleDataMapper.class);
            for(Integer id:ids){
                TPeopleData row=data.selectByPrimaryKey(id);
                if(row==null||!Objects.equals(row.getPeopleId(),peopleId))throw new IllegalStateException("选择的数据已经变化，请刷新后重试");
                data.deleteByPrimaryKey(id);
            }
            invalidateRefresh(session,peopleId);
        });
    }
    public static void clear(Integer id){
        mutate(id,session->{session.getMapper(TPeopleDataMapper.class).deleteByPeopleId(id);invalidateRefresh(session,id);});
    }
    public static void deletePeople(Integer id){
        mutate(id,session->{
            // Reject dangling task references; user can explicitly edit or delete those tasks first.
            if(session.getMapper(TTaskMapper.class).selectAll().stream().anyMatch(t->Objects.equals(t.getPeopleId(),id)))
                throw new IllegalStateException("人群仍被任务引用，请先调整相关任务");
            session.getMapper(TPeopleDataMapper.class).deleteByPeopleId(id);
            TPeopleImportConfigMapper config=session.getMapper(TPeopleImportConfigMapper.class);
            var old=config.selectByPeopleId(id);
            if(old!=null)config.deleteByPrimaryKey(old.getId());
            session.getMapper(TPeopleMapper.class).deleteByPrimaryKey(id);
        });
    }
    private static void invalidateRefresh(org.apache.ibatis.session.SqlSession session,Integer id){
        TPeopleImportConfigMapper config=session.getMapper(TPeopleImportConfigMapper.class);
        var old=config.selectByPeopleId(id);
        if(old!=null){old.setRemark(AudienceImportStage.NON_REPLAYABLE);config.updateByPrimaryKeySelective(old);}
    }
    private static void mutate(Integer id,java.util.function.Consumer<org.apache.ibatis.session.SqlSession> change){
        AudienceImportStage.withAudienceLock(id,()->MybatisUtil.withSessionLock(()->{
            try(var session=MybatisUtil.openTransactionSession()){
                if(session.getMapper(TPeopleMapper.class).selectByPrimaryKey(id)==null)throw new IllegalStateException("人群已不存在");
                change.accept(session);session.commit();return null;
            }
        }));
    }
}
