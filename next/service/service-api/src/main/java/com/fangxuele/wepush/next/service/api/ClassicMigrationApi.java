package com.fangxuele.wepush.next.service.api;

import java.util.List;

/** Public DTOs contain only a sanitized migration plan, never source configurations or contact data. */
public final class ClassicMigrationApi {
    private ClassicMigrationApi() { }
    public record Entry(String kind, long classicId, String name, String providerId, String providerVersion,
                        String status, String reason, int recipientCount) { }
    public record Preview(String sha256, String fingerprint, List<Entry> entries, int readyCount,
                          int skippedCount, int duplicateCount) { }
    public record Result(int imported, int accounts, int messages, int audiences, int jobs, int schedules) {
        public Result(int imported,int accounts,int messages,int audiences){this(imported,accounts,messages,audiences,0,0);}
    }
}
