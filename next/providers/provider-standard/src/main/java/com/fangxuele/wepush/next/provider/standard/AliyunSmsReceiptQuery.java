package com.fangxuele.wepush.next.provider.standard;

import com.fangxuele.wepush.next.core.api.ConfigDocument;
import com.fangxuele.wepush.next.core.api.SecretResolver;
import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Explicit authenticated, read-only QuerySendDetails for mainland SMS. */
public final class AliyunSmsReceiptQuery {
    private final URI endpoint;
    public AliyunSmsReceiptQuery() { this(URI.create("https://dysmsapi.aliyuncs.com/")); }
    AliyunSmsReceiptQuery(URI fixture) { endpoint = fixture; }
    private static final ZoneId CHINA = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DATE = DateTimeFormatter.BASIC_ISO_DATE;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss");
    public static String domesticPhone(String value) {
        String phone = value.replace(" ", "").replace("-", "");
        if (phone.startsWith("+86")) phone = phone.substring(3);
        if (!phone.matches("1[0-9]{10}")) throw new IllegalArgumentException("Only domestic SMS receipt queries are supported");
        return phone;
    }

    public String query(ConfigDocument configuration, SecretResolver secrets, String recipient,
                        String bizId, String template, Instant completedAt, Instant now) {
        try {
            String phone = domesticPhone(recipient);
            if (!bizId.matches("[A-Za-z0-9._:/=+,-]{1,256}") || !template.matches("[A-Za-z0-9_-]{1,100}")
                    || completedAt.isAfter(now) || completedAt.isBefore(now.minus(Duration.ofDays(29)))) return "UNKNOWN";
            var account = AliyunSmsProviderConfig.account(configuration);
            var params = new TreeMap<String,String>();
            params.put("Action","QuerySendDetails");
            params.put("Version","2017-05-25");
            params.put("Format","JSON");
            params.put("RegionId",account.regionId());
            params.put("AccessKeyId",account.accessKeyId());
            params.put("SignatureMethod","HMAC-SHA1");
            params.put("SignatureVersion","1.0");
            params.put("Timestamp",DateTimeFormatter.ISO_INSTANT.format(now));
            params.put("SignatureNonce",UUID.randomUUID().toString());
            params.put("PhoneNumber",phone);
            params.put("BizId",bizId);
            params.put("SendDate",completedAt.atZone(CHINA).toLocalDate().format(DATE));
            params.put("PageSize","10"); params.put("CurrentPage","1");
            URI uri = AliyunSmsProviderSession.signedUri(endpoint,params,AbstractBotProviderFactory.resolve(secrets,account.accessKeySecret()));
            try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                    .connectTimeout(Duration.ofSeconds(5)).build()) {
                var response = client.send(HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12)).GET().build(),
                    HttpResponse.BodyHandlers.limiting(HttpResponse.BodyHandlers.ofByteArray(),65536));
                if (response.statusCode() != 200) return "UNKNOWN";
                return classify(StandardProviderSupport.JSON.readTree(response.body()),phone,template,completedAt);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); return "UNKNOWN";
        } catch (Exception failure) { return "UNKNOWN"; } // Never echo request URLs, provider bodies or credentials.
    }

    static String classify(JsonNode root,String phone,String template,Instant completedAt) {
        try {
            if (!"OK".equals(root.path("Code").asText()) || root.path("TotalCount").asLong(-1)!=1) return "UNKNOWN";
            JsonNode row = root.path("SmsSendDetailDTOs").path("SmsSendDetailDTO");
            if (row.isArray()) { if (row.size()!=1) return "UNKNOWN"; row=row.get(0); }
            if (!row.isObject() || !phone.equals(domesticPhone(row.path("PhoneNum").asText()))
                    || !template.equals(row.path("TemplateCode").asText())) return "UNKNOWN";
            Instant sent = LocalDateTime.parse(row.path("SendDate").asText(),TIME).atZone(CHINA).toInstant();
            if (sent.isBefore(completedAt.minus(Duration.ofMinutes(5))) || sent.isAfter(completedAt.plusSeconds(5))) return "UNKNOWN";
            return switch (row.path("SendStatus").asInt(-1)) {
                case 3 -> "DELIVERED";
                case 2 -> "DELIVERY_FAILED";
                default -> "UNKNOWN";
            };
        } catch (RuntimeException invalid) { return "UNKNOWN"; }
    }
}
