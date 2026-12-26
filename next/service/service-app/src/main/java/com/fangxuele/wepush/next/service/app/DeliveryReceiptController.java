package com.fangxuele.wepush.next.service.app;

import com.fangxuele.wepush.next.core.api.ConfigDocument;
import com.fangxuele.wepush.next.service.api.DeliveryReceiptApi.Observation;
import com.fangxuele.wepush.next.provider.standard.AliyunSmsReceiptQuery;
import com.fangxuele.wepush.next.service.application.*;
import com.fangxuele.wepush.next.service.domain.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/runs/{runId}/receipt-check")
final class DeliveryReceiptController {
    private final JdbcTemplate jdbc;
    private final RunRepository runs;
    private final SecretStore secrets;
    private final JsonCodec json;
    private final Clock clock;
    @FunctionalInterface interface ReceiptQuery {
        String query(ConfigDocument configuration, com.fangxuele.wepush.next.core.api.SecretResolver resolver,
                     String phone, String reference, String template, Instant completedAt, Instant now);
    }
    private final ReceiptQuery providerQuery;
    private final Semaphore queries = new Semaphore(1);

    @org.springframework.beans.factory.annotation.Autowired
    DeliveryReceiptController(JdbcTemplate jdbc, RunRepository runs, SecretStore secrets, JsonCodec json, Clock clock) {
        this(jdbc,runs,secrets,json,clock,new AliyunSmsReceiptQuery()::query);
    }
    DeliveryReceiptController(JdbcTemplate jdbc, RunRepository runs, SecretStore secrets, JsonCodec json, Clock clock, ReceiptQuery providerQuery) {
        this.jdbc=jdbc; this.runs=runs; this.secrets=secrets; this.json=json; this.clock=clock; this.providerQuery=providerQuery;
    }

    record Query(String itemId) {}

    @PostMapping
    Observation refresh(@PathVariable String workspaceId,@PathVariable String runId,@RequestBody Query query) {
        WorkspaceId ws = new WorkspaceId(workspaceId);
        if(query.itemId()==null || query.itemId().isBlank() || query.itemId().length()>1024)
            throw bad("INVALID_ITEM","Invalid item identifier");
        var run=runs.findById(ws,runId).orElseThrow(()->missing());
        if(run.dryRun() || !run.status().terminal()) throw bad("RECEIPT_NOT_ELIGIBLE","Receipt checks require a completed live run");
        var snapshot=runs.findSnapshot(ws,runId).orElseThrow(()->missing());
        if(!snapshot.provider().providerId().equals("wepush.sms.aliyun") || !snapshot.provider().implementationVersion().equals("0.1.0"))
            throw bad("RECEIPT_NOT_SUPPORTED","Authenticated receipt checks support Aliyun mainland SMS only");
        var rows=jdbc.queryForList("""
            SELECT r.attempts,r.completed_at,r.metadata_json,a.fields_json
            FROM run_item_result r JOIN audience_recipient a
            ON a.workspace_id=r.workspace_id AND a.item_id=r.item_id AND a.snapshot_id=?
            WHERE r.workspace_id=? AND r.run_id=? AND r.item_id=? AND r.state='SUCCEEDED' AND r.provider_code='ALIYUN_OK'
            """,snapshot.audienceSnapshotId(),workspaceId,runId,query.itemId());
        if(rows.size()!=1) throw missing();
        var row=rows.getFirst();
        int attempts=((Number)row.get("attempts")).intValue();
        Map<?,?> metadata=json.read(new JsonDocument((String)row.get("metadata_json")),Map.class);
        String reference=metadata.get("bizId") instanceof String s?s:"";
        if(!reference.matches("[A-Za-z0-9._:/=+,-]{1,256}")) throw bad("RECEIPT_NOT_ELIGIBLE","No valid channel reference");
        var fields=json.read(new JsonDocument((String)row.get("fields_json")),Map.class);
        var message=json.read(snapshot.messageContent(),Map.class);
        if(!(fields.get("phoneNumber") instanceof String phone) || !(message.get("templateCode") instanceof String template))
            throw bad("RECEIPT_NOT_ELIGIBLE","Frozen recipient or template unavailable");
        try { AliyunSmsReceiptQuery.domesticPhone(phone); } catch(IllegalArgumentException ex) {
            throw bad("RECEIPT_NOT_SUPPORTED","Only mainland SMS receipt checks are supported");
        }
        // Do not allow refresh storms; never hold a database transaction over network I/O.
        if(!queries.tryAcquire()) throw bad("RECEIPT_BUSY","Another receipt check is in progress");
        try {
            Instant now=clock.instant();
            Observation previous=lookup(workspaceId,runId,query.itemId(),attempts,reference);
            if(previous!=null && (!previous.deliveryStatus().equals("UNKNOWN")
                    || Instant.parse(previous.checkedAt()).plusSeconds(30).isAfter(now))) return previous;
            var configuration=new ConfigDocument("wepush/run-snapshot/account","1",ConfigDocument.JSON_MEDIA_TYPE,
                    snapshot.accountConfiguration().value().getBytes(StandardCharsets.UTF_8));
            String status=providerQuery.query(configuration,ref->secrets.resolve(ws,ref),phone,
                    reference,template,Instant.parse((String)row.get("completed_at")),now);
            String checked=clock.instant().toString();
            jdbc.update("""
                INSERT INTO verified_delivery_receipt(run_id,workspace_id,item_id,attempts,reference,delivery_status,checked_at)
                VALUES(?,?,?,?,?,?,?) ON CONFLICT(run_id,item_id) DO UPDATE SET
                attempts=excluded.attempts,reference=excluded.reference,delivery_status=excluded.delivery_status,checked_at=excluded.checked_at
                WHERE verified_delivery_receipt.workspace_id=excluded.workspace_id AND
                (verified_delivery_receipt.attempts<>excluded.attempts OR verified_delivery_receipt.reference<>excluded.reference
                OR (verified_delivery_receipt.delivery_status='UNKNOWN' AND verified_delivery_receipt.checked_at<=excluded.checked_at))
                """,runId,workspaceId,query.itemId(),attempts,reference,status,checked);
            return lookup(workspaceId,runId,query.itemId(),attempts,reference);
        } finally {queries.release();}
    }

    record StoredReceipt(int attempts, String reference, Observation observation) {
        Observation match(int expectedAttempts, String expectedReference) {
            return attempts == expectedAttempts && reference.equals(expectedReference) ? observation : null;
        }
    }

    Map<String, StoredReceipt> lookupPage(String ws,String run,List<RunItemResultRecord> items) {
        var ids = items.stream().filter(item -> item.providerCode().equals("ALIYUN_OK"))
                .map(RunItemResultRecord::itemId).distinct().toList();
        if(ids.isEmpty()) return Map.of();
        if(ids.size()>500) throw new IllegalArgumentException("Receipt page limit exceeded");
        var args=new ArrayList<Object>(); args.add(ws); args.add(run); args.addAll(ids);
        String marks=String.join(",",Collections.nCopies(ids.size(),"?"));
        Map<String,StoredReceipt> found=new HashMap<>();
        jdbc.query("SELECT item_id,attempts,reference,delivery_status,checked_at FROM verified_delivery_receipt WHERE workspace_id=? AND run_id=? AND item_id IN ("+marks+")",
            row->{found.put(row.getString(1),new StoredReceipt(row.getInt(2),row.getString(3),new Observation(row.getString(4),row.getString(5))));},args.toArray());
        return found;
    }

    Observation lookup(String ws,String run,String item,int attempts,String reference) {
        return jdbc.query("""
            SELECT delivery_status,checked_at FROM verified_delivery_receipt
            WHERE workspace_id=? AND run_id=? AND item_id=? AND attempts=? AND reference=?
            """,(row,n)->new Observation(row.getString(1),row.getString(2)),ws,run,item,attempts,reference).stream().findFirst().orElse(null);
    }
    private static ApplicationProblem missing(){return new ApplicationProblem(ApplicationProblem.Kind.NOT_FOUND,"RECEIPT_ITEM_NOT_FOUND","Eligible run item not found");}
    private static ApplicationProblem bad(String code,String message){return new ApplicationProblem(ApplicationProblem.Kind.BAD_REQUEST,code,message);}
}
