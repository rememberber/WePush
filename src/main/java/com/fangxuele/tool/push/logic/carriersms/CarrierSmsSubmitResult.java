package com.fangxuele.tool.push.logic.carriersms;

/** Submission result: definitive refusal must cover every fragment; partial/absent acknowledgement is unknown. */
public record CarrierSmsSubmitResult(boolean success, String info, boolean definitiveRejection) {
    public CarrierSmsSubmitResult(boolean success, String info) { this(success, info, false); }
}
