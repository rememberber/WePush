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

    ClassicMigrationService(ObjectMapper objectMapper, AccountApplicationService accounts,
                            MessageApplicationService messages, AudienceApplicationService audiences,
                            SecretApplicationService secrets, ProviderRegistry providers, JsonCodec json,
                            TransactionRunner transactions, JdbcTemplate jdbc) {
        this.mapper=new ClassicMigrationMapper(objectMapper);this.accounts=accounts;this.messages=messages;
        this.audiences=audiences;this.secrets=secrets;this.providers=providers;this.json=json;
        this.transactions=transactions;this.jdbc=jdbc;
    }

    Preview preview(WorkspaceId workspace, ClassicMigrationReader.Source source) {
        return plan(workspace,source).preview();
    }

    Result commit(WorkspaceId workspace, ClassicMigrationReader.Source source, String fingerprint, boolean backupConfirmed) {
        if(!backupConfirmed || fingerprint==null || !fingerprint.matches("[0-9a-f]{64}"))
            throw new ApplicationProblem(ApplicationProblem.Kind.BAD_REQUEST,"CLASSIC_CONFIRMATION_REQUIRED","Confirm a saved backup and a current preview first");
        // The no-op workspace update obtains a database write lock before rechecking duplicates.
        // Concurrent commits in different Service processes cannot both import the same source.
        return transactions.required(() -> {
            int locked=jdbc.update("UPDATE workspace SET version = version WHERE id = ?",workspace.value());
            if(locked!=1) throw new ApplicationProblem(ApplicationProblem.Kind.NOT_FOUND,"WORKSPACE_NOT_FOUND","Workspace was not found");
            Plan current=plan(workspace,source);
            if(!MessageDigest.isEqual(fingerprint.getBytes(StandardCharsets.US_ASCII),current.preview().fingerprint().getBytes(StandardCharsets.US_ASCII)))
                throw new ApplicationProblem(ApplicationProblem.Kind.CONFLICT,"CLASSIC_PREVIEW_CHANGED","The source file or destination conflicts changed. Preview again before importing");
            int accountCount=0,messageCount=0,audienceCount=0;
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
                            accountCount++;
                        }
                        case "MESSAGE" -> {
                            messages.create(workspace,new MessageApplicationService.CreateMessage(entry.name(),entry.providerId(),entry.providerVersion(),candidate.mapped().value()));messageCount++;
                        }
                        case "AUDIENCE" -> {
                            audiences.create(workspace,new AudienceApplicationService.CreateAudience(entry.name(),candidate.recipients()));audienceCount++;
                        }
                        default -> throw new IllegalStateException("unknown migration resource");
                    }
                } catch(RuntimeException error) {
                    // Don't echo provider diagnostics or source data. Propagation marks the enclosing transaction rollback-only.
                    throw new ApplicationProblem(ApplicationProblem.Kind.CONFLICT,"CLASSIC_IMPORT_ROLLED_BACK", "Could not import " + entry.kind() + " #"+entry.classicId()+"; all imported data has been rolled back. Preview again.");
                }
            }
            return new Result(accountCount+messageCount+audienceCount,accountCount,messageCount,audienceCount);
        });
    }

    private Plan plan(WorkspaceId workspace, ClassicMigrationReader.Source source) {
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
        List<Entry> entries=candidates.stream().map(Candidate::entry).toList();
        int ready=(int)entries.stream().filter(entry->entry.status().equals("READY")).count();
        int duplicates=(int)entries.stream().filter(entry->entry.status().equals("DUPLICATE")).count();
        // File hash plus the exact workspace, ruleset version, and visible plan; never include plaintext configurations.
        String fingerprint=sha256(json.canonicalize(List.of("classic-migration-v1",workspace.value(),source.sha256(),entries)).value());
        return new Plan(new Preview(source.sha256(),fingerprint,entries,ready,entries.size()-ready-duplicates,duplicates),candidates);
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
                return new Candidate(new Entry(kind,row.id(),name,provider,version,"READY",mapped.reason(),0),mapped,List.of());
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
