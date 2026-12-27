package com.fangxuele.tool.push.util;

import cn.hutool.json.JSONUtil;
import com.fangxuele.tool.push.dao.TPeopleDataMapper;
import com.fangxuele.tool.push.dao.TPeopleImportConfigMapper;
import com.fangxuele.tool.push.dao.TPeopleMapper;
import com.fangxuele.tool.push.domain.TPeopleData;
import com.fangxuele.tool.push.domain.TPeopleImportConfig;
import org.apache.ibatis.session.SqlSession;

import javax.swing.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** Validate and stage a complete source before publishing any data. Closing an uncommitted stage discards it. */
public final class AudienceImportStage implements AutoCloseable {
    public static final String MIXED_APPEND = "WEPUSH_MIXED_APPEND_NOT_REPLAYABLE";
    public static final String NON_REPLAYABLE = "WEPUSH_MANUAL_NOT_REPLAYABLE";
    private static final int MAX_ROWS = 500_000;
    private static final long MAX_CHARS = 32L * 1024 * 1024;
    private static final Map<Integer, ReentrantLock> LOCKS = new ConcurrentHashMap<>();
    private static final Map<Integer, AudienceImportStage> MANUAL_STAGES=new ConcurrentHashMap<>();
    private final java.util.concurrent.atomic.AtomicBoolean cancelled=new java.util.concurrent.atomic.AtomicBoolean();
    private final TPeopleImportConfig config;
    private final ReentrantLock lease;
    private final boolean silent;
    private final LinkedHashMap<String, TPeopleData> rows = new LinkedHashMap<>();
    private long chars;
    private int duplicates;
    private int rowNumber;
    private boolean committed;

    public AudienceImportStage(TPeopleImportConfig config, boolean silent) {
        this.config = Objects.requireNonNull(config);
        this.silent = silent;
        this.lease = lock(config.getPeopleId());
        if (!lease.tryLock()) throw new IllegalStateException("该人群正在导入或执行任务，请稍后重试");
        if(!silent) MANUAL_STAGES.put(config.getPeopleId(),this);
    }
    public static boolean canCancelManual(Integer peopleId){
        if(peopleId==null)return false;
        AudienceImportStage stage=MANUAL_STAGES.get(peopleId);
        if(stage==null)return false;
        synchronized(stage){return !stage.committed&&!stage.cancelled.get();}
    }
    public static boolean manualInProgress(Integer id){return id!=null&&MANUAL_STAGES.containsKey(id);}
    public static boolean cancelManual(Integer peopleId){
        if(peopleId==null)return false;
        AudienceImportStage stage=MANUAL_STAGES.get(peopleId);
        if(stage==null)return false;
        synchronized(stage){if(stage.committed)return false;stage.cancelled.set(true);return true;}
    }
    private void checkCancelled(){
        if(cancelled.get()||Thread.currentThread().isInterrupted())throw new CancellationException("导入已取消，原人群未修改");
    }
    private static ReentrantLock lock(Integer id) {
        return LOCKS.computeIfAbsent(Objects.requireNonNull(id, "未选择人群"), ignored -> new ReentrantLock());
    }
    public static <T> T withAudienceLock(Integer id, Supplier<T> work) {
        ReentrantLock lock = lock(id);
        if (!lock.tryLock()) throw new IllegalStateException("该人群正在导入或执行任务，请稍后重试");
        try { return work.get(); } finally { lock.unlock(); }
    }
    public static TPeopleImportConfig requireReplayable(TPeopleImportConfig config) {
        if (config == null) throw new IllegalStateException("未配置人群刷新来源");
        if (MIXED_APPEND.equals(config.getRemark()) || NON_REPLAYABLE.equals(config.getRemark()))
            throw new IllegalStateException("人群包含手工或追加来源，无法安全自动刷新；请重新完整导入并选择替换");
        // Legacy manual imports silently appended and saved only the latest source. Do not
        // replace a mixed or previously interrupted audience on automatic refresh.
        if (!"WEPUSH_REPLAYABLE".equals(config.getRemark())) {
            String version=config.getLastDataVersion();
            if(version==null||version.isBlank()||MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class)
                    .countVersionMismatch(config.getPeopleId(),version)>0)
                throw new IllegalStateException("旧版人群来源可能混合或不完整，请重新导入并确认替换后再启用刷新");
        }
        return config;
    }
    public void add(TPeopleData data) {
        ++rowNumber;
        if(rowNumber>MAX_ROWS)throw AudienceImportReport.invalid(rowNumber,"数据规模","超过单次导入 50 万行上限（含重复行）");
        checkCancelled();
        if (!Objects.equals(config.getPeopleId(), data.getPeopleId()))
            throw new IllegalArgumentException("导入人群已变化");
        String pin = data.getPin();
        if (pin == null || pin.isBlank() || pin.codePoints().anyMatch(Character::isISOControl)) throw AudienceImportReport.invalid(rowNumber,"接收人","标识为空或含控制字符");
        if (data.getVarData() == null || !JSONUtil.isTypeJSONArray(data.getVarData()))
            throw AudienceImportReport.invalid(rowNumber,"变量","变量不是有效数组");
        cn.hutool.json.JSONArray vars;
        try{vars=JSONUtil.parseArray(data.getVarData());}
        catch(RuntimeException ex){throw AudienceImportReport.invalid(rowNumber,"变量","变量数组无法解析");}
        if(vars.isEmpty()||!Objects.equals(pin,vars.getStr(0)))
            throw AudienceImportReport.invalid(rowNumber,"接收人/变量首列","映射值不一致");
        TPeopleData prior = rows.get(pin);
        if (prior != null) {
            if (!Objects.equals(prior.getVarData(), data.getVarData()))
                throw AudienceImportReport.invalid(rowNumber,"接收人","重复标识的变量不一致；请修正来源");
            ++duplicates;
            return;
        }
        chars += pin.length() + data.getVarData().length();
        if (rows.size() >= MAX_ROWS || chars > MAX_CHARS)
            throw AudienceImportReport.invalid(rowNumber,"数据规模","超过单次导入上限（50 万行或 32 M 字符）");
        rows.put(pin, data);
    }
    public int count() { return rows.size(); }
    public int duplicates() { return duplicates; }

    public void commit() { commit(false); }
    public void commitReplacementWithPreview(){ commit(true); }
    private void commit(boolean replacementOnly) {
        if (committed) throw new IllegalStateException("导入已提交");
        if (rows.isEmpty()) throw AudienceImportReport.invalid(-1,"来源","没有有效接收人记录");
        checkCancelled();
        Long current = MybatisUtil.getSqlSession().getMapper(TPeopleDataMapper.class).countByPeopleId(config.getPeopleId());
        long before = current == null ? 0 : current;
        boolean replace = silent;
        if (!silent) replace = chooseMode(before,replacementOnly);
        checkCancelled();
        final boolean replaceData = replace;
        MybatisUtil.withSessionLock(() -> {
            try (SqlSession session = MybatisUtil.openTransactionSession()) {
                publish(session, replaceData);
                synchronized(this){checkCancelled();session.commit();committed=true;}
                return null;
            }
        });
    }

    /** Caller owns and commits the transaction; exceptions leave it rollbackable. */
    void publish(SqlSession session, boolean replace) {
        if (rows.isEmpty()) throw new IllegalStateException("来源没有有效数据");
        TPeopleMapper people = session.getMapper(TPeopleMapper.class);
        TPeopleDataMapper data = session.getMapper(TPeopleDataMapper.class);
        TPeopleImportConfigMapper cfg = session.getMapper(TPeopleImportConfigMapper.class);
        if (people.selectByPrimaryKey(config.getPeopleId()) == null) throw new IllegalStateException("人群已删除");
        long before = Optional.ofNullable(data.countByPeopleId(config.getPeopleId())).orElse(0L);
        Set<String> skip = new HashSet<>();
        if (replace) data.deleteByPeopleId(config.getPeopleId());
        else if (before > 0) {
            // Keep existing recipients and reject conflicts rather than silently rewriting personalization.
            for(long offset=0;offset<before;offset+=2000){
                checkCancelled();
                for(TPeopleData old:data.selectPage(config.getPeopleId(),"",2000,offset)){
                    TPeopleData staged=rows.get(old.getPin());
                    if(staged!=null){
                        if(!Objects.equals(old.getVarData(),staged.getVarData()))
                            throw AudienceImportReport.invalid(-1,"接收人","与现有人群的变量冲突；请修正来源或选择替换");
                        skip.add(old.getPin());
                    }
                }
            }
        }
        try (PeopleDataBatchInserter batcher = new PeopleDataBatchInserter(data)) {
            for (TPeopleData row : rows.values()) {
                checkCancelled();
                if (!skip.contains(row.getPin())) batcher.add(row);
            }
        }
        if (!replace && before > 0) config.setRemark(MIXED_APPEND);
        else if (!NON_REPLAYABLE.equals(config.getRemark())) config.setRemark("WEPUSH_REPLAYABLE");
        TPeopleImportConfig old = cfg.selectByPeopleId(config.getPeopleId());
        if (old == null) {
            config.setCreateTime(config.getModifiedTime());
            if (cfg.insert(config) != 1) throw new IllegalStateException("无法保存导入配置");
        } else {
            config.setId(old.getId());
            config.setCreateTime(old.getCreateTime());
            // All source-specific fields are replaced so stale SQL/file metadata cannot be reused.
            if (cfg.updateByPrimaryKey(config) != 1) throw new IllegalStateException("无法保存导入配置");
        }
    }

    private boolean chooseMode(long before,boolean replacementOnly) {
        AtomicInteger choice = new AtomicInteger(-1);
        Runnable show = () -> {
            StringBuilder preview = new StringBuilder("已完整校验 ").append(rows.size()).append(" 条接收人，完全相同重复行 ").append(duplicates)
                    .append(" 条已去重。现有人群 ").append(before).append(" 条。\n预览（最多 5 条；标识/变量仅本机显示）:\n");
            rows.values().stream().limit(5).forEach(row -> {
                String vars = row.getVarData();
                preview.append(row.getPin()).append("  ").append(vars, 0, Math.min(vars.length(), 180)).append('\n');
            });
            preview.append("\n追加保留原数据（存在不同来源时将禁止自动刷新）；替换将整体更新。取消不会修改人群。");
            JTextArea message = new JTextArea(preview.toString(), 12, 65);
            message.setEditable(false);
            message.setLineWrap(true);
            choice.set(JOptionPane.showOptionDialog(null, new JScrollPane(message), "确认导入人群", JOptionPane.DEFAULT_OPTION, JOptionPane.QUESTION_MESSAGE,
                    null,replacementOnly?new String[]{"替换全部","取消"}:new String[]{"追加", "替换全部", "取消"}, "取消"));
        };
        try {
            if (SwingUtilities.isEventDispatchThread()) show.run();
            else SwingUtilities.invokeAndWait(show);
        } catch (Exception e) { throw new CancellationException("导入预览已取消"); }
        if(replacementOnly){if(choice.get()!=0)throw new CancellationException("导入已取消，原人群未修改");return true;}
        if (choice.get() != 0 && choice.get() != 1) throw new CancellationException("导入已取消，原人群未修改");
        return choice.get() == 1;
    }

    @Override public void close() { MANUAL_STAGES.remove(config.getPeopleId(),this); rows.clear(); lease.unlock(); }
}
