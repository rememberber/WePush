package com.fangxuele.wepush.next.service.application;

import com.fangxuele.wepush.next.core.api.ItemState;
import com.fangxuele.wepush.next.service.domain.JsonDocument;
import com.fangxuele.wepush.next.service.domain.RunItemResultRecord;
import com.fangxuele.wepush.next.service.domain.WorkspaceId;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RunDeliveryEvidenceTest {
    @Test void dryRunAndSubmissionAreNotRecipientDeliveryProof() {
        var accepted = item(ItemState.SUCCEEDED, "ALIYUN_OK", "request");
        assertEquals(new RunDeliveryEvidence("VALIDATED", "NOT_APPLICABLE", ""),
                RunDeliveryEvidence.from(accepted, true, Map.of("bizId", "biz1")));
        assertEquals(new RunDeliveryEvidence("ACCEPTED", "NOT_VERIFIED", "biz1"),
                RunDeliveryEvidence.from(accepted, false, Map.of("bizId", "biz1")));
        assertEquals(new RunDeliveryEvidence("ACCEPTED", "NOT_VERIFIED", "sid-1"),
                RunDeliveryEvidence.from(item(ItemState.SUCCEEDED, "KSYUN_OK", "request"), false, Map.of("sid", "sid-1")));
        assertEquals(new RunDeliveryEvidence("ACCEPTED", "NOT_VERIFIED", "carrier:1"),
                RunDeliveryEvidence.from(item(ItemState.SUCCEEDED, "CMPP_OK", "carrier:1"), false,
                        Map.of("acceptance", "gateway", "protocol", "CMPP")));
    }

    @Test void invalidOrAbsentReferenceCannotBecomeReceiptEvidence() {
        var accepted = item(ItemState.SUCCEEDED, "HTTP_OK", "request-correlation-not-receipt");
        assertEquals("", RunDeliveryEvidence.from(accepted, false, Map.of()).receiptReference());
        assertEquals("", RunDeliveryEvidence.from(accepted, false, Map.of("receiptReference", "line\nsecret")).receiptReference());
        assertEquals("", RunDeliveryEvidence.from(accepted, false, Map.of("receiptReference", "x".repeat(257))).receiptReference());
        assertEquals("sms-1", RunDeliveryEvidence.from(accepted, false, Map.of("receiptReference", "sms-1")).receiptReference());
        assertEquals(new RunDeliveryEvidence("UNKNOWN", "UNKNOWN", ""),
                RunDeliveryEvidence.from(item(ItemState.UNKNOWN, "TIMEOUT", "request"), false,
                        Map.of("receiptReference", "sms-1")));
        assertEquals(new RunDeliveryEvidence("FAILED", "NOT_APPLICABLE", ""),
                RunDeliveryEvidence.from(item(ItemState.FAILED, "DENIED", ""), false, Map.of()));
    }

    private static RunItemResultRecord item(ItemState state, String code, String id) {
        return new RunItemResultRecord("run", new WorkspaceId("ws_default"), "item", 1,
                state, code, "", id, Instant.EPOCH, new JsonDocument("{}"));
    }
}
