package com.bank.tm.core.ingestion;

import java.time.Instant;

public record IngestionJob(
        String id,
        IngestionKind kind,
        String createdBy,
        String note,
        Instant createdAt,
        Instant updatedAt) {
}
