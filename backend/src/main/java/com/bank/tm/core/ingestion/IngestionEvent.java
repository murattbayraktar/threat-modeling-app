package com.bank.tm.core.ingestion;

import java.time.Instant;

/** İthalat denetim izi: kim, ne zaman, hangi dosyada ne yaptı (iş ve dosya düzeyi). */
public record IngestionEvent(
        String id,
        String jobId,
        String fileId,
        String actor,
        String action,
        String detail,
        Instant createdAt) {
}
