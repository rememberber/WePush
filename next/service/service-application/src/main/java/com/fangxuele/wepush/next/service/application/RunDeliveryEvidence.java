package com.fangxuele.wepush.next.service.application;

import com.fangxuele.wepush.next.core.api.ItemState;
import com.fangxuele.wepush.next.service.domain.RunItemResultRecord;

import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Read-only interpretation of a persisted submission. No provider acknowledgement
 * (including an SMS gateway message ID) is proof of recipient delivery.
 */
public record RunDeliveryEvidence(String submissionStatus, String deliveryStatus, String receiptReference) {
    // Only bounded identifiers, never arbitrary provider response text or recipient addresses.
    private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9._:/=+,-]{1,256}");
    private static final Set<String> CARRIER_PROTOCOLS = Set.of("CMPP", "SGIP", "SMGP", "SMPP");

    public static RunDeliveryEvidence from(RunItemResultRecord item, boolean dryRun, Object metadata) {
        String submission = item.state() == ItemState.SUCCEEDED
                ? (dryRun ? "VALIDATED" : "ACCEPTED") : item.state().name();
        String delivery = dryRun ? "NOT_APPLICABLE" : switch (item.state()) {
            case SUCCEEDED -> "NOT_VERIFIED";
            case UNKNOWN -> "UNKNOWN";
            default -> "NOT_APPLICABLE";
        };
        String reference = "";
        if (!dryRun && item.state() == ItemState.SUCCEEDED && metadata instanceof Map<?, ?> map) {
            reference = safe(map.get("receiptReference"));
            // Backward compatibility with records created before 1.5.
            if (reference.isEmpty() && "ALIYUN_OK".equals(item.providerCode())) reference = safe(map.get("bizId"));
            if (reference.isEmpty() && "KSYUN_OK".equals(item.providerCode())) reference = safe(map.get("sid"));
            if (reference.isEmpty() && "gateway".equals(map.get("acceptance"))
                    && map.get("protocol") instanceof String protocol && CARRIER_PROTOCOLS.contains(protocol)) {
                reference = safe(item.externalRequestId());
            }
        }
        return new RunDeliveryEvidence(submission, delivery, reference);
    }

    private static String safe(Object value) {
        return value instanceof String reference && REFERENCE.matcher(reference).matches() ? reference : "";
    }
}
