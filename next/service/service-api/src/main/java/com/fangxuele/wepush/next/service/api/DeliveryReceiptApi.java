package com.fangxuele.wepush.next.service.api;

/** Additive receipt query contract; does not send or retry messages. */
public final class DeliveryReceiptApi {
    private DeliveryReceiptApi() { }
    public record Observation(String deliveryStatus, String checkedAt) { }
}
