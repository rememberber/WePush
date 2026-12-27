package com.fangxuele.tool.push.util;

import okhttp3.Headers;
import okhttp3.Interceptor;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

import java.io.IOException;
import java.time.Duration;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Safe single-attempt HTTP submissions; no redirect or implicit retry after a possible write. */
public final class OkHttpRequestUtil {
    public static final long MAX_RETRY_AFTER_MILLIS = 86_400_000L;
    private static final long MAX_RESPONSE_BYTES = 4L * 1024 * 1024;
    private OkHttpRequestUtil() {}

    private static final class Attempt {
        final AtomicBoolean sent = new AtomicBoolean();
    }

    // OkHttp can replay e.g. an HTTP 503 with Retry-After: 0 even with connection retries disabled.
    // Application interceptor creates a fresh per-call fence, network interceptor rejects replay.
    public static final Interceptor SINGLE_ATTEMPT_START = chain ->
            chain.proceed(chain.request().newBuilder().tag(Attempt.class, new Attempt()).build());

    public static final Interceptor SINGLE_ATTEMPT_FENCE = chain -> {
        Attempt attempt = chain.request().tag(Attempt.class);
        if (attempt == null || !attempt.sent.compareAndSet(false, true)) {
            throw new IOException("HTTP submission replay refused");
        }
        return chain.proceed(chain.request());
    };

    public static ResponseData execute(OkHttpClient client, Request request) throws IOException {
        OkHttpClient safeClient = client;
        if (!client.interceptors().contains(SINGLE_ATTEMPT_START)
                || !client.networkInterceptors().contains(SINGLE_ATTEMPT_FENCE)) {
            safeClient = client.newBuilder().retryOnConnectionFailure(false)
                    .followRedirects(false).followSslRedirects(false)
                    .addInterceptor(SINGLE_ATTEMPT_START).addNetworkInterceptor(SINGLE_ATTEMPT_FENCE).build();
        }
        try (Response response = safeClient.newCall(request).execute()) {
            // Bound the actual decoded bytes, including chunked/compressed bodies.
            String body = "";
            if (response.body() != null) {
                var source = response.body().source();
                if (source.request(MAX_RESPONSE_BYTES + 1)) {
                    throw new IOException("HTTP response exceeds safe size");
                }
                body = response.body().string();
            }
            return new ResponseData(response.code(), body, response.headers(), response.protocol());
        }
    }

    public record ResponseData(int statusCode, String body, Headers headers, Protocol protocol) {
        public boolean isSuccessful() { return statusCode >= 200 && statusCode < 300; }

        public Long retryAfterMillis() {
            String retryAfter = headers.get("Retry-After");
            if (retryAfter == null) return null;
            try {
                return Math.min(MAX_RETRY_AFTER_MILLIS,
                        Math.max(0, TimeUnit.SECONDS.toMillis(Long.parseLong(retryAfter.trim()))));
            } catch (NumberFormatException ignored) {
                try {
                    long millis = Duration.between(ZonedDateTime.now(), ZonedDateTime.parse(
                            retryAfter.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)).toMillis();
                    return Math.min(MAX_RETRY_AFTER_MILLIS, Math.max(0, millis));
                } catch (Exception invalidDate) { return null; }
            }
        }
    }
}
