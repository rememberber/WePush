package com.fangxuele.tool.push.logic.msgsender;

/** A successful submission is provider acceptance, not proof of physical delivery.
 * Simulation is intentionally separate. Unknown outcomes cannot safely be resent.
 */
public class SendResult {
    public enum Outcome { ACCEPTED, SIMULATED, REJECTED, NOT_SENT, UNKNOWN }

    private Outcome outcome = Outcome.NOT_SENT;
    private boolean dispatched;
    private String info;
    private Integer httpStatus;
    private Long retryAfterMillis;

    /** Set immediately before an operation that may deliver a message. */
    public void markDispatched() { dispatched = true; }
    public boolean isDispatched() { return dispatched; }
    public Outcome getOutcome() { return outcome; }
    public void setOutcome(Outcome outcome) {
        this.outcome = java.util.Objects.requireNonNull(outcome);
    }

    /** Legacy success is maintained for existing sender/UI interfaces. */
    public boolean isSuccess() { return outcome == Outcome.ACCEPTED || outcome == Outcome.SIMULATED; }
    public void setSuccess(boolean success) {
        if (success) setOutcome(Outcome.ACCEPTED);
        else setOutcome(dispatched ? Outcome.UNKNOWN : Outcome.NOT_SENT);
    }
    public boolean isUnknown() { return outcome == Outcome.UNKNOWN; }
    public boolean isSafeToRetry() { return outcome == Outcome.REJECTED || outcome == Outcome.NOT_SENT; }
    public void simulated() { setOutcome(Outcome.SIMULATED); }
    public void rejected(String diagnostic) { setOutcome(Outcome.REJECTED); setInfo(diagnostic); }
    public void unknown(String diagnostic) { setOutcome(Outcome.UNKNOWN); setInfo(diagnostic); }

    /** No raw exception messages: they can contain signed URLs, passwords and recipient data. */
    public void failure(Throwable failure) {
        if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
        setSuccess(false);
        setInfo((dispatched ? "提交结果未知，请核对供应商记录，勿直接重发" : "本地校验或准备失败，未提交")
                + "（" + failure.getClass().getSimpleName() + "）");
    }

    /** Known WeChat provider rejections. Transport/system busy/unknown exceptions remain UNKNOWN. */
    public void wxFailure(Throwable failure) {
        if (dispatched && failure instanceof me.chanjar.weixin.common.error.WxErrorException e && e.getError() != null) {
            int code = e.getError().getErrorCode();
            if (java.util.Set.of(40003, 40013, 40014, 40125, 41001, 42001, 43004, 45009, 45015, 45047, 48001).contains(code)) {
                rejected("微信明确拒绝提交（errcode=" + code + "）");
                return;
            }
        }
        failure(failure);
    }

    /** A provider error envelope is definitive only if it is complete and expressly rejected. */
    public void responseFailure(boolean explicitRejection) {
        if (explicitRejection && httpStatus != null && httpStatus >= 200 && httpStatus < 300) {
            rejected("供应商明确拒绝提交");
        } else {
            unknown("提交结果未知（HTTP " + httpStatus + "），请核对供应商记录，勿直接重发");
        }
    }
    public String getInfo() { return info; }
    public void setInfo(String info) { this.info = info; }
    public Integer getHttpStatus() { return httpStatus; }
    public void setHttpStatus(Integer httpStatus) { this.httpStatus = httpStatus; }
    public Long getRetryAfterMillis() { return retryAfterMillis; }
    public void setRetryAfterMillis(Long retryAfterMillis) { this.retryAfterMillis = retryAfterMillis; }
    @Override public String toString() {
        return "SendResult(outcome=" + outcome + ", httpStatus=" + httpStatus + ")";
    }
}
