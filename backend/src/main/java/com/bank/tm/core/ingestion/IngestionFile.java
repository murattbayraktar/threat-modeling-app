package com.bank.tm.core.ingestion;

import java.time.Instant;

/** Bir ithalat işindeki tek dosya. REJECTED ve DUPLICATE kayıtlarında storagePath boştur (dosya saklanmaz). */
public record IngestionFile(
        String id,
        String jobId,
        String fileName,
        String contentType,
        long sizeBytes,
        String sha256,
        String storagePath,
        IngestionStatus status,
        String statusMessage,
        String duplicateOf,
        ReviewMetadata metadata,
        Instant createdAt,
        Instant updatedAt) {

    public IngestionFile withStatus(IngestionStatus s, String message, Instant at) {
        return new IngestionFile(id, jobId, fileName, contentType, sizeBytes, sha256, storagePath, s, message,
                duplicateOf, metadata, createdAt, at);
    }
}
