package com.bank.tm.core.ingestion;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * İthalat kalıcılık portu. ReviewStore'dan ayrıdır: ithalat çatısı (geçmiş review, ileride global kaynak paketleri)
 * incelemeler olmadan da çalışabilmeli. Uygulamalar: {@link InMemoryIngestionStore} (test),
 * com.bank.tm.core.store.JdbcIngestionStore (SQLite/PostgreSQL/Oracle).
 */
public interface IngestionStore {

    void insertJob(IngestionJob job);

    void touchJob(String jobId, Instant at);

    Optional<IngestionJob> findJob(String id);

    /** En yeni iş en başta. */
    List<IngestionJob> listJobs();

    void insertFile(IngestionFile file);

    void updateFile(IngestionFile file);

    Optional<IngestionFile> findFile(String id);

    /** Yüklenme sırasıyla. */
    List<IngestionFile> listFiles(String jobId);

    List<IngestionFile> listFilesByStatus(IngestionStatus status);

    /**
     * Aynı içeriğe (SHA-256) sahip, içerik sahibi sayılan en eski kayıt (bkz. {@link IngestionStatus#occupiesContent()}).
     */
    Optional<IngestionFile> findContentOwner(String sha256);

    void insertEvent(IngestionEvent event);

    /** Eskiden yeniye. */
    List<IngestionEvent> listEvents(String jobId);
}
