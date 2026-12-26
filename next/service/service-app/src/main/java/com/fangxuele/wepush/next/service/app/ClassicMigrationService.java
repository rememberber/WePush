package com.fangxuele.wepush.next.service.app;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fangxuele.wepush.next.core.api.ConfigDocument;
import com.fangxuele.wepush.next.provider.spi.ProviderFactory;
import com.fangxuele.wepush.next.service.api.ClassicMigrationApi.Entry;
import com.fangxuele.wepush.next.service.api.ClassicMigrationApi.Preview;
import com.fangxuele.wepush.next.service.api.ClassicMigrationApi.Result;
import com.fangxuele.wepush.next.service.application.AccountApplicationService;
import com.fangxuele.wepush.next.service.application.ApplicationProblem;
import com.fangxuele.wepush.next.service.application.AudienceApplicationService;
import com.fangxuele.wepush.next.service.application.JsonCodec;
import com.fangxuele.wepush.next.service.application.MessageApplicationService;
import com.fangxuele.wepush.next.service.application.ProviderRegistry;
import com.fangxuele.wepush.next.service.application.SecretApplicationService;
import com.fangxuele.wepush.next.service.application.TransactionRunner;
import com.fangxuele.wepush.next.service.domain.WorkspaceId;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import com.fangxuele.wepush.next.service.domain.JobDefinition;
import com.fangxuele.wepush.next.service.domain.ScheduleDefinition;
import com.fangxuele.wepush.next.service.domain.JobRepository;
import com.fangxuele.wepush.next.service.domain.ScheduleRepository;
import com.fangxuele.wepush.next.service.application.ResourceIdGenerator;
import org.springframework.scheduling.support.CronExpression;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
final class ClassicMigrationService {
    private final ClassicMigrationMapper mapper;
    private final AccountApplicationService accounts;
    private final MessageApplicationService messages;
    private final AudienceApplicationService audiences;
    private final SecretApplicationService secrets;
    private final ProviderRegistry providers;
    private final JsonCodec json;
    private final TransactionRunner transactions;
    private final JdbcTemplate jdbc;
    private final JobRepository jobs;
    private final ScheduleRepository schedules;
    private final ResourceIdGenerator ids;
    private final Clock clock;

    ClassicMigrationService(ObjectMapper objectMapper, AccountApplicationService accounts,
                            MessageApplicationService messages, AudienceApplicationService audiences,
                            SecretApplicationService secrets, ProviderRegistry providers, JsonCodec json,
                            TransactionRunner transactions, JdbcTemplate jdbc, JobRepository jobs, ScheduleRepository schedules, ResourceIdGenerator ids, Clock clock) {
        this.mapper=new ClassicMigrationMapper(objectMapper);this.accounts=accounts;this.messages=messages;
        this.audiences=audiences;this.secrets=secrets;this.providers=providers;this.json=json;
        this.transactions=transactions;this.jdbc=jdbc;this.jobs=jobs;this.schedules=schedules;this.ids=ids;this.clock=clock;
    }

    Preview preview(WorkspaceId workspace, ClassicMigrationReader.Source source,String scheduleTimezone) {
        return plan(workspace,source,zone(scheduleTimezone)).preview();
    }

    Result commit(WorkspaceId workspace, ClassicMigrationReader.Source source, String fingerprint, boolean backupConfirmed,String scheduleTimezone) {
        if(!backupConfirmed || fingerprint==null || !fingerprint.matches("[0-9a-f]{64}"))
            throw new ApplicationProblem(ApplicationProblem.Kind.BAD_REQUEST,"CLASSIC_CONFIRMATION_REQUIRED","Confirm a saved backup and a current preview first");
        // The no-op workspace update obtains a database write lock before rechecking duplicates.
        // Concurrent commits in different Service processes cannot both import the same source.
        return transactions.required(() -> {
            int locked=jdbc.update("UPDATE workspace SET version = version WHERE id = ?",workspace.value());
            if(locked!=1) throw new ApplicationProblem(ApplicationProblem.Kind.NOT_FOUND,"WORKSPACE_NOT_FOUND","Workspace was not found");
            ZoneId timezone=zone(scheduleTimezone);
            Plan current=plan(workspace,source,timezone);
            if(!MessageDigest.isEqual(fingerprint.getBytes(StandardCharsets.US_ASCII),current.preview().fingerprint().getBytes(StandardCharsets.US_ASCII)))
                throw new ApplicationProblem(ApplicationProblem.Kind.CONFLICT,"CLASSIC_PREVIEW_CHANGED","The source file or destination conflicts changed. Preview again before importing");
            int accountCount=0,messageCount=0,audienceCount=0,jobCount=0,scheduleCount=0;
            Map<String,String> importedIds=new HashMap<>();
            Map<Long,ClassicMigrationReader.Task> taskRows=new HashMap<>();
            source.tasks().forEach(t->taskRows.put(t.row().id(),t));
            for(Candidate candidate:current.candidates()) {
                Entry entry=candidate.entry();
                if(!"READY".equals(entry.status())) continue;
                try {
                    switch(entry.kind()) {
                        case "ACCOUNT" -> {
                            // Fresh random SecretRefs are never shared with existing Accounts.
                            for(var item:candidate.mapped().secrets().entrySet())
                                secrets.replace(workspace,item.getKey(),item.getValue().toCharArray());
                            var account=accounts.create(workspace,new AccountApplicationService.CreateAccount(entry.name(),entry.providerId(),entry.providerVersion(),candidate.mapped().value()));
                            accounts.update(workspace,account.id(),new AccountApplicationService.UpdateAccount(null,null,"DISABLED"));
                            importedIds.put("ACCOUNT:"+entry.classicId(),account.id());accountCount++;
                        }
                        case "MESSAGE" -> {
                            var created=messages.create(workspace,new MessageApplicationService.CreateMessage(entry.name(),entry.providerId(),entry.providerVersion(),candidate.mapped().value()));importedIds.put("MESSAGE:"+entry.classicId(),created.id());messageCount++;
                        }
                        case "AUDIENCE" -> {
                            var created=audiences.create(workspace,new AudienceApplicationService.CreateAudience(entry.name(),candidate.recipients()));importedIds.put("AUDIENCE:"+entry.classicId(),created.id());audienceCount++;
                        }
                        case "JOB" -> {
                            var task=taskRows.get(entry.classicId());
                            var now=clock.instant();
                            // Repository insertion is deliberately limited to disabled jobs whose exact imported dependencies were validated in the plan.
                            var job=new JobDefinition(ids.next("job"),workspace,entry.name(),importedIds.get("ACCOUNT:"+task.row().accountId()),importedIds.get("MESSAGE:"+task.messageId()),importedIds.get("AUDIENCE:"+task.audienceId()),json.canonicalize(Map.of()),false,false,now,now,0);
                            jobs.create(job);importedIds.put("JOB:"+entry.classicId(),job.id());jobCount++;
                        }
                        case "SCHEDULE" -> {
                            var task=taskRows.get(entry.classicId());var now=clock.instant();
                            var next=CronExpression.parse(task.cron()).next(now.atZone(timezone));
                            if(next==null) throw new IllegalArgumentException("invalid schedule");
                            schedules.create(new ScheduleDefinition(ids.next("schedule"),workspace,importedIds.get("JOB:"+entry.classicId()),entry.name(),task.cron(),timezone.getId(),ScheduleDefinition.MisfirePolicy.SKIP,false,next.toInstant(),null,now,now,0));
                            scheduleCount++;
                        }
                        default -> throw new IllegalStateException("unknown migration resource");
                    }
                } catch(RuntimeException error) {
                    // Don't echo provider diagnostics or source data. Propagation marks the enclosing transaction rollback-only.
                    throw new ApplicationProblem(ApplicationProblem.Kind.CONFLICT,"CLASSIC_IMPORT_ROLLED_BACK", "Could not import " + entry.kind() + " #"+entry.classicId()+"; all imported data has been rolled back. Preview again.");
                }
            }
            return new Result(accountCount+messageCount+audienceCount+jobCount+scheduleCount,accountCount,messageCount,audienceCount,jobCount,scheduleCount);
        });
    }

    private Plan plan(WorkspaceId workspace, ClassicMigrationReader.Source source,ZoneId timezone) {
        Set<String> accountNames=new HashSet<>(), messageNames=new HashSet<>(), audienceNames=new HashSet<>();
        accounts.list(workspace).forEach(account -> accountNames.add(account.name()));
        messages.list(workspace).forEach(message -> messageNames.add(message.name()));
        audiences.list(workspace).forEach(audience -> audienceNames.add(audience.name()));
        Map<Long,ClassicMigrationReader.Row> sourceAccounts=new HashMap<>();
        source.accounts().forEach(row->sourceAccounts.put(row.id(),row));
        List<Candidate> candidates=new ArrayList<>();
        for(var row:source.accounts()) candidates.add(candidate("ACCOUNT",row,source,sourceAccounts,accountNames));
        for(var row:source.messages()) candidates.add(candidate("MESSAGE",row,source,sourceAccounts,messageNames));
        for(var row:source.audiences()) candidates.add(candidate("AUDIENCE",row,source,sourceAccounts,audienceNames));
        Map<String,Candidate> byId=new HashMap<>();
        candidates.forEach(c->byId.put(c.entry().kind()+":"+c.entry().classicId(),c));
        Set<String> jobNames=new HashSet<>(),scheduleNames=new HashSet<>();
        jobs.list(workspace).forEach(j->jobNames.add(j.name())); schedules.list(workspace).forEach(j->scheduleNames.add(j.name()));
        Map<Long,ClassicMigrationReader.Row> messageRows=new HashMap<>(), audienceRows=new HashMap<>();
        source.messages().forEach(r->messageRows.put(r.id(),r));source.audiences().forEach(r->audienceRows.put(r.id(),r));
        for(var task:source.tasks()) {
            var row=task.row();String name=importName(row),provider=ClassicMigrationMapper.provider(row.type());
            String reason=null;
            var message=messageRows.get(task.messageId());var audience=audienceRows.get(task.audienceId());
            if(task.mode()!=1 || task.period()<1 || task.period()>2 || task.reimport() || task.alert() || task.interval())
                reason="变速/触发/重新导入/邮件告警/间隔推送任务需手动重建";
            else if(message==null||audience==null||message.type()!=row.type()||audience.type()!=row.type()||message.accountId()!=row.accountId()||audience.accountId()!=row.accountId()
                    || !ready(byId,"ACCOUNT:"+row.accountId())||!ready(byId,"MESSAGE:"+task.messageId())||!ready(byId,"AUDIENCE:"+task.audienceId()))
                reason="依赖不是本次明确可导入的同账号同渠道资源，不自动绑定既有同名资源";
            Candidate job=jobNames.contains(name)||jobNames.contains(row.name())?new Candidate(new Entry("JOB",row.id(),name,provider,ClassicMigrationMapper.VERSION,"DUPLICATE","已有同名任务，不覆盖",0),null,List.of()):
                reason!=null?skipped("JOB",row,name,provider,ClassicMigrationMapper.VERSION,reason):
                new Candidate(new Entry("JOB",row.id(),name,provider,ClassicMigrationMapper.VERSION,"READY","任务默认停用，使用 Next 保守默认执行策略；不迁移线程、历史或推送",0),null,List.of());
            candidates.add(job);
            if(task.period()==2) {
                String sn=name+" · 调度";
                boolean valid=false;
                try {
                    // Classic local timezone is not stored; require explicit source-zone selection.
                    valid=timezone!=null && (task.periodType()==2 && task.cron()!=null && task.cron().matches("[0-9]{1,2} [0-9]{1,2} [0-9]{1,2} \\* \\* \\?") ||
                           task.periodType()==3 && task.cron()!=null && task.cron().matches("[0-9]{1,2} [0-9]{1,2} [0-9]{1,2} \\? \\* (MON|TUE|WED|THU|FRI|SAT|SUN)"))
                          && CronExpression.parse(task.cron()).next(clock.instant().atZone(timezone))!=null;
                }catch(RuntimeException ignored){}
                candidates.add(scheduleNames.contains(sn)?new Candidate(new Entry("SCHEDULE",row.id(),sn,provider,ClassicMigrationMapper.VERSION,"DUPLICATE","已有调度，不覆盖",0),null,List.of()):
                    job.entry().status().equals("READY")&&valid?new Candidate(new Entry("SCHEDULE",row.id(),sn,provider,ClassicMigrationMapper.VERSION,"READY","日/周 Cron 保留，默认停用；已选择原时区 "+timezone.getId()+"，启用前请确认",0),null,List.of()):
                    skipped("SCHEDULE",row,sn,provider,ClassicMigrationMapper.VERSION,"仅本次新任务的明确日/周 Cron 且已选择原时区支持迁移；单次、任意 Cron 与重复依赖需手动处理"));
            }
        }
        List<Entry> entries=candidates.stream().map(Candidate::entry).toList();
        int ready=(int)entries.stream().filter(entry->entry.status().equals("READY")).count();
        int duplicates=(int)entries.stream().filter(entry->entry.status().equals("DUPLICATE")).count();
        // File hash plus the exact workspace, ruleset version, and visible plan; never include plaintext configurations.
        String fingerprint=sha256(json.canonicalize(List.of("classic-migration-v2",workspace.value(),source.sha256(),timezone==null?"":timezone.getId(),entries)).value());
        return new Plan(new Preview(source.sha256(),fingerprint,entries,ready,entries.size()-ready-duplicates,duplicates),candidates);
    }

    private static ZoneId zone(String value) {
        if(value==null||value.isBlank())return null;
        try {
            if(!ZoneId.getAvailableZoneIds().contains(value))throw new IllegalArgumentException();
            return ZoneId.of(value);
        }catch(RuntimeException e){throw new ApplicationProblem(ApplicationProblem.Kind.BAD_REQUEST,"CLASSIC_TIMEZONE_INVALID","Select a valid source IANA timezone");}
    }

    private static boolean ready(Map<String,Candidate> byId,String id) {
        Candidate c=byId.get(id);return c!=null && c.entry().status().equals("READY");
    }

    private Candidate candidate(String kind,ClassicMigrationReader.Row row,ClassicMigrationReader.Source source,
                                Map<Long,ClassicMigrationReader.Row> sourceAccounts,Set<String> names) {
        String provider=ClassicMigrationMapper.provider(row.type());
        String name=importName(row);
        if(provider.isBlank()) return skipped(kind,row,name,provider,"",ClassicMigrationMapper.unsupported(row.type()));
        var factory=providers.find(provider,ClassicMigrationMapper.VERSION).orElse(null);
        if(factory==null) return skipped(kind,row,name,provider,ClassicMigrationMapper.VERSION,"目标 Provider 版本未安装");
        String version=factory.descriptor().implementationVersion();
        if(names.contains(name) || names.contains(row.name()))
            return new Candidate(new Entry(kind,row.id(),name,provider,version,"DUPLICATE","已有相同名称或迁移标识的资源，不覆盖",0),null,List.of());
        try {
            if("ACCOUNT".equals(kind)) {
                var mapped=mapper.account(row,source.messages());
                requireValid(factory,mapped.value(),true);
                return new Candidate(new Entry(kind,row.id(),name,provider,version,"READY",mapped.reason(),0),mapped,List.of());
            }
            var account=sourceAccounts.get(row.accountId());
            if(account!=null && account.type()!=row.type()) throw ClassicMigrationMapper.skip("Classic 账号和资源渠道不一致，需手动修复源数据");
            if("MESSAGE".equals(kind)) {
                var mapped=mapper.message(row,account);
                requireValid(factory,mapped.value(),false);
                var vars=new java.util.TreeSet<String>();
                var match=java.util.regex.Pattern.compile("\\{\\{(var[0-9]+)}}").matcher(json.canonicalize(mapped.value()).value());
                while(match.find()) vars.add(match.group(1));
                String preview=mapped.reason()+"；静态转换预览："+(vars.isEmpty()?"无位置变量":String.join(", ",vars.stream().limit(32).map(v->"$"+v+"→{{"+v+"}}").toList())+(vars.size()>32?"…":""));
                return new Candidate(new Entry(kind,row.id(),name,provider,version,"READY",preview,0),mapped,List.of());
            }
            if(row.type()==24) {
                var linked=source.messages().stream().filter(m->m.type()==24&&m.accountId()==row.accountId()).toList();
                if(linked.isEmpty()||linked.stream().anyMatch(m->{try{mapper.message(m,account);return false;}catch(RuntimeException e){return true;}}))
                    throw ClassicMigrationMapper.skip("极光名单不能确定仅用于 registration_id，需手动核对");
            }
            var recipients=mapper.audience(row,source.recipients().getOrDefault(row.id(),List.of()));
            long distinct=recipients.stream().map(recipient -> ((Map<?,?>)recipient.fields()).get("var0")).distinct().count();
            String reason="名单保留原始各列 var0、var1…，首列按合法格式映射为渠道收件人；不执行导入 SQL 或重导入配置";
            if(row.type()==14 || row.type()==25) reason+="；无法识别的首列仍保留为变量，不用于机器人提醒";
            if(distinct<recipients.size()) reason+="；含 "+(recipients.size()-distinct)+" 个重复首列，原样保留，请发送前核对";
            return new Candidate(new Entry(kind,row.id(),name,provider,version,"READY",reason,recipients.size()),null,recipients);
        } catch(ClassicMigrationMapper.Skip problem) {
            return skipped(kind,row,name,provider,version,problem.getMessage());
        } catch(RuntimeException failure) {
            return skipped(kind,row,name,provider,version,"Classic 数据或目标校验不兼容，需手动配置");
        }
    }

    private void requireValid(ProviderFactory factory,Map<String,Object> value,boolean account) {
        ConfigDocument schema=account?factory.descriptor().accountSchema():factory.descriptor().messageSchema();
        ConfigDocument doc=new ConfigDocument(schema.schemaId(),schema.schemaVersion(),schema.mediaType(),json.canonicalize(value).value().getBytes(StandardCharsets.UTF_8));
        var validation=account?factory.validateAccount(doc):factory.validateMessage(doc);
        if(!validation.validResult()) throw ClassicMigrationMapper.skip("目标 Provider 校验未通过，请手动调整相应字段");
    }

    private static Candidate skipped(String kind,ClassicMigrationReader.Row row,String name,String provider,String version,String reason) {
        return new Candidate(new Entry(kind,row.id(),name,provider,version,"SKIP",reason,0),null,List.of());
    }
    private static String importName(ClassicMigrationReader.Row row) {
        String base=row.name()==null?"未命名":row.name().replaceAll("[\\p{Cntrl}]"," ").trim();
        if(base.isBlank())base="未命名";
        int end=base.offsetByCodePoints(0,Math.min(120,base.codePointCount(0,base.length())));
        return "Classic · "+base.substring(0,end)+" (#"+row.id()+")";
    }
    private static String sha256(String data) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data.getBytes(StandardCharsets.UTF_8)));}
        catch(NoSuchAlgorithmException impossible){throw new IllegalStateException("SHA-256 unavailable");}
    }
    private record Candidate(Entry entry,ClassicMigrationMapper.Mapped mapped,List<AudienceApplicationService.RecipientInput> recipients) {
        @Override public String toString(){return "ClassicCandidate[redacted]";}
    }
    private record Plan(Preview preview,List<Candidate> candidates) {}
}
