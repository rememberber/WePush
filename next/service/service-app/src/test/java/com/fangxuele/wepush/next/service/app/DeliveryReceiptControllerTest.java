package com.fangxuele.wepush.next.service.app;

import com.fangxuele.wepush.next.core.api.*;
import com.fangxuele.wepush.next.service.application.*;
import com.fangxuele.wepush.next.service.domain.*;
import com.fangxuele.wepush.next.service.infrastructure.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DeliveryReceiptControllerTest {
    @TempDir Path temp;
    @Test void preciselyCorrelatesAndPersistsFinalEvidenceWithoutChangingSubmission() throws Exception {
        Instant now=Instant.parse("2026-12-26T12:00:00Z");
        WorkspaceId ws=new WorkspaceId("ws_default");
        try(var db=SQLiteDatabase.create(temp.resolve("receipt.db"))) {
            JdbcTemplate jdbc=new JdbcTemplate(db);
            jdbc.execute("CREATE TABLE workspace(id TEXT PRIMARY KEY)");
            jdbc.execute("CREATE TABLE run_item_result(run_id TEXT,workspace_id TEXT,item_id TEXT,attempts INT,completed_at TEXT,metadata_json TEXT,state TEXT,provider_code TEXT,PRIMARY KEY(run_id,item_id))");
            jdbc.execute("CREATE TABLE audience_recipient(snapshot_id TEXT,workspace_id TEXT,item_id TEXT,fields_json TEXT)");
            try(var migration=getClass().getResourceAsStream("/db/migration/sqlite/V18__verified_delivery_receipt.sql")){
                jdbc.execute(new String(Objects.requireNonNull(migration).readAllBytes(),java.nio.charset.StandardCharsets.UTF_8));
            }
            jdbc.update("INSERT INTO workspace VALUES (?)",ws.value());
            jdbc.update("INSERT INTO workspace VALUES ('other')");
            jdbc.update("INSERT INTO run_item_result VALUES (?,?,?,?,?,?,?,?)","run1",ws.value(),"item1",1,now.toString(),"{\"bizId\":\"biz1\"}","SUCCEEDED","ALIYUN_OK");
            jdbc.update("INSERT INTO audience_recipient VALUES (?,?,?,?)","snapshot",ws.value(),"item1","{\"phoneNumber\":\"13800138000\"}");
            jdbc.update("INSERT INTO audience_recipient VALUES (?,?,?,?)","snapshot","other","item1","{\"phoneNumber\":\"13800138001\"}");
            RunRepository runs=mock(RunRepository.class);
            RunDefinition run=new RunDefinition("run1",ws,"job",RunStatus.SUCCEEDED,"",false,null,"",1,1,0,0,0,0,0,now,now,now,now,0);
            var snapshot=new RunSnapshot("snap","run1",ws,new ProviderRef("wepush.sms.aliyun","0.1.0"),
                new JsonDocument("{}"),new JsonDocument("{\"templateCode\":\"SMS_TEST\"}"),new JsonDocument("{}"),"snapshot","hash");
            when(runs.findById(ws,"run1")).thenReturn(Optional.of(run));
            when(runs.findSnapshot(ws,"run1")).thenReturn(Optional.of(snapshot));
            SecretStore store=mock(SecretStore.class);
            var count=new AtomicInteger();
            var controller=new DeliveryReceiptController(jdbc,runs,store,new JacksonJsonCodec(),Clock.fixed(now,ZoneOffset.UTC),
                    (config,resolver,phone,reference,template,completed,checked)-> {
                        count.incrementAndGet();
                        assertEquals("13800138000",phone);assertEquals("biz1",reference);assertEquals("SMS_TEST",template);
                        return "DELIVERED";
                    });
            var query=new DeliveryReceiptController.Query("item1");
            assertThrows(ApplicationProblem.class,()->controller.refresh("other","run1",query));
            assertEquals(0,count.get());
            assertEquals("DELIVERED",controller.refresh(ws.value(),"run1",query).deliveryStatus());
            assertEquals("DELIVERED",controller.refresh(ws.value(),"run1",query).deliveryStatus());
            assertEquals(1,count.get());
            var restarted=new DeliveryReceiptController(jdbc,runs,store,new JacksonJsonCodec(),Clock.fixed(now,ZoneOffset.UTC),
                    (config,resolver,phone,reference,template,completed,checked)->{throw new AssertionError("No new provider request");});
            var item=new RunItemResultRecord("run1",ws,"item1",1,ItemState.SUCCEEDED,"ALIYUN_OK","","req",now,new JsonDocument("{\"bizId\":\"biz1\"}"));
            var persisted=restarted.lookupPage(ws.value(),"run1",List.of(item)).get("item1");
            assertEquals("DELIVERED",persisted.match(1,"biz1").deliveryStatus());
            assertNull(persisted.match(2,"biz1")); assertNull(persisted.match(1,"tampered"));
            assertTrue(restarted.lookupPage("other","run1",List.of(item)).isEmpty());
            assertEquals("SUCCEEDED",jdbc.queryForObject("SELECT state FROM run_item_result WHERE run_id='run1'",String.class));
            jdbc.update("DELETE FROM run_item_result WHERE run_id='run1'");
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM verified_delivery_receipt",Integer.class));
        }
    }
}
