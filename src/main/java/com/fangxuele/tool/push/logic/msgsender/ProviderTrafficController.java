package com.fangxuele.tool.push.logic.msgsender;

import com.fangxuele.tool.push.App;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * 按平台和账号共享的并发闸门，避免同时运行多个任务时把各自线程数叠加到第三方 API。
 */
public final class ProviderTrafficController {
    private static final Map<Key, Gate> LIMITERS = new ConcurrentHashMap<>();

    private ProviderTrafficController() {
    }

    public static IMsgSender limit(IMsgSender delegate, int messageType, int accountId) {
        int providerType = com.fangxuele.tool.push.logic.MessageTypeEnum.isWxMpType(messageType)
                ? com.fangxuele.tool.push.logic.MessageTypeEnum.MP_TEMPLATE_CODE
                : com.fangxuele.tool.push.logic.MessageTypeEnum.isWxMaType(messageType)
                    ? com.fangxuele.tool.push.logic.MessageTypeEnum.MA_SUBSCRIBE_CODE : messageType;
        int permits = configuredPermits(providerType);
        Gate gate = LIMITERS.computeIfAbsent(new Key(providerType, accountId),
                ignored -> new Gate(new AdjustableSemaphore(permits), new AtomicInteger(permits), new AtomicLong(System.nanoTime())));
        gate.updatePermits(permits);
        return new LimitedMsgSender(delegate, gate);
    }

    public static void invalidate(int messageType, int accountId) {
        // Keep the gate while retired sender instances may still be running. Reset at app shutdown.
    }

    public static void invalidateAccount(int accountId) {
        // Keep the gate while retired sender instances may still be running. Reset at app shutdown.
    }

    public static void resetAll() {
        LIMITERS.clear();
    }

    private static int configuredPermits(int messageType) {
        String override = System.getProperty("wepush.http.maxConcurrency." + messageType);
        if (override != null) {
            try {
                return Math.min(1000, Math.max(1, Integer.parseInt(override.trim())));
            } catch (NumberFormatException ignored) {
                // 使用全局设置。
            }
        }
        try {
            return Math.min(1000, Math.max(1, App.config.getMaxThreads()));
        } catch (Exception ignored) {
            return 100;
        }
    }

    private record Key(int messageType, int accountId) {
    }

    private record Gate(AdjustableSemaphore semaphore,
                        AtomicInteger configuredPermits,
                        AtomicLong blockedUntilNanos) {
        synchronized void updatePermits(int permits) {
            int previous = configuredPermits.getAndSet(permits);
            int difference = permits - previous;
            if (difference > 0) {
                semaphore.release(difference);
            } else if (difference < 0) {
                semaphore.reduce(-difference);
            }
        }
    }

    private static final class AdjustableSemaphore extends Semaphore {
        private AdjustableSemaphore(int permits) {
            super(permits, true);
        }

        private void reduce(int permits) {
            reducePermits(permits);
        }
    }

    private static final class LimitedMsgSender implements IMsgSender {
        private final IMsgSender delegate;
        private final Gate gate;

        private LimitedMsgSender(IMsgSender delegate, Gate gate) {
            this.delegate = delegate;
            this.gate = gate;
        }

        @Override
        public SendResult send(String[] msgData) {
            boolean acquired = false;
            try {
                acquired = acquireBeforeDeadline();
                if (!acquired) return waitingFailure();
                if (Thread.currentThread().isInterrupted()) return waitingFailure();
                SendResult result = delegate.send(msgData);
                if (result == null) return unknownResult();
                updateThrottleWindow(result);
                return result;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return waitingFailure();
            } catch (RuntimeException unexpected) {
                return unknownResult();
            } finally {
                if (acquired) gate.semaphore().release();
            }
        }

        @Override public SendResult asyncSend(String[] msgData) { return send(msgData); }
        @Override public int recommendedBatchSize() { return delegate.recommendedBatchSize(); }

        @Override
        public List<SendResult> sendBatch(List<String[]> batch) {
            if (batch.isEmpty()) return List.of();
            boolean acquired = false;
            try {
                acquired = acquireBeforeDeadline();
                if (!acquired || Thread.currentThread().isInterrupted()) return uniform(batch.size(), false);
                List<SendResult> results = delegate.sendBatch(batch);
                // No trustworthy mapping: do not mark unmatched recipients as definitely rejected.
                if (results == null || results.size() != batch.size()) return uniform(batch.size(), true);
                List<SendResult> checked = new ArrayList<>(results.size());
                for (SendResult result : results) {
                    SendResult item = result == null ? unknownResult() : result;
                    updateThrottleWindow(item);
                    checked.add(item);
                }
                return checked;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return uniform(batch.size(), false);
            } catch (RuntimeException unexpected) {
                return uniform(batch.size(), true);
            } finally {
                if (acquired) gate.semaphore().release();
            }
        }

        private static List<SendResult> uniform(int size, boolean unknown) {
            List<SendResult> results = new ArrayList<>(size);
            for (int i=0;i<size;i++) results.add(unknown ? unknownResult() : waitingFailure());
            return results;
        }

        private static SendResult unknownResult() {
            SendResult result = new SendResult();
            result.unknown("供应商提交结果缺失或未知，请核对记录，勿直接重发");
            return result;
        }

        private static SendResult waitingFailure() {
            SendResult result = new SendResult();
            result.setInfo("等待供应商配额超时或任务被取消，未提交此消息");
            return result;
        }

        private boolean acquireBeforeDeadline() throws InterruptedException {
            long waitMs = Math.max(1, Math.min(120_000L,
                    Long.getLong("wepush.http.maxQueueWaitMillis", 30_000L)));
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs);
            for (;;) {
                long now = System.nanoTime(), remaining = deadline - now;
                if (remaining <= 0) return false;
                long throttled = gate.blockedUntilNanos().get() - now;
                if (throttled > 0) {
                    if (throttled > remaining) return false;
                    LockSupport.parkNanos(Math.min(throttled, TimeUnit.SECONDS.toNanos(1)));
                    if (Thread.interrupted()) throw new InterruptedException();
                    continue;
                }
                if (!gate.semaphore().tryAcquire(remaining, TimeUnit.NANOSECONDS)) return false;
                // Throttle may have changed while waiting for an in-flight request to finish.
                if (gate.blockedUntilNanos().get() <= System.nanoTime()) return true;
                gate.semaphore().release();
            }
        }

        private void updateThrottleWindow(SendResult result) {
            if (result == null || (!Integer.valueOf(429).equals(result.getHttpStatus())
                    && result.getRetryAfterMillis() == null)) {
                return;
            }
            long delayMillis = result.getRetryAfterMillis() == null
                    ? 1_000 : Math.max(1, Math.min(com.fangxuele.tool.push.util.OkHttpRequestUtil.MAX_RETRY_AFTER_MILLIS, result.getRetryAfterMillis()));
            long blockedUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(delayMillis);
            gate.blockedUntilNanos().accumulateAndGet(blockedUntil, Math::max);
        }
    }
}
