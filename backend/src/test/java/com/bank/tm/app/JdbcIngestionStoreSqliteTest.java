package com.bank.tm.app;

import com.bank.tm.core.ingestion.IngestionEvent;
import com.bank.tm.core.ingestion.IngestionFile;
import com.bank.tm.core.ingestion.IngestionJob;
import com.bank.tm.core.ingestion.IngestionKind;
import com.bank.tm.core.ingestion.IngestionStatus;
import com.bank.tm.core.ingestion.ReviewIngestionService;
import com.bank.tm.core.ingestion.ReviewIngestionService.BatchRequest;
import com.bank.tm.core.ingestion.ReviewIngestionService.UploadItem;
import com.bank.tm.core.ingestion.ReviewMetadata;
import com.bank.tm.core.ingestion.UploadGuard;
import com.bank.tm.core.pipeline.DocumentStorage;
import com.bank.tm.core.store.JdbcIngestionStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static com.bank.tm.core.IngestionTestSupport.docx;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** İthalat tablolarını gerçek SQLite dosyasıyla sınar: kayıt, geri okuma, kalıcılık, tekrar tespiti. */
class JdbcIngestionStoreSqliteTest {

    @TempDir
    Path tmp;

    private SQLiteDataSource ds() {
        SQLiteDataSource ds = new SQLiteDataSource();
        ds.setUrl("jdbc:sqlite:" + tmp.resolve("tm.db"));
        return ds;
    }

    @Test
    void persistsJobsFilesAndEvents() {
        SQLiteDataSource ds = ds();
        JdbcIngestionStore store = new JdbcIngestionStore(ds, "sqlite");
        Instant now = Instant.parse("2026-11-30T10:00:00Z");
        store.insertJob(new IngestionJob("j1", IngestionKind.REVIEW_BATCH, "murat", "pilot", now, now));
        ReviewMetadata md = new ReviewMetadata("PRJ-1", "Proje", "2023-05-10", "web", "ayse", "Gizli", "Kabul", true, false);
        store.insertFile(new IngestionFile("f1", "j1", "a.docx", "application/octet-stream", 123L, "a".repeat(64), "j1/f1-a.docx",
                IngestionStatus.UPLOADED, null, null, md, now, now));
        store.insertEvent(new IngestionEvent("e1", "j1", "f1", "murat", "FILE_UPLOADED", "a.docx", now));

        // Aynı veritabanı dosyasıyla yeni bir depo: veriler kalıcı olmalı, şema ikinci açılışta yeniden kurulmamalı
        JdbcIngestionStore reopened = new JdbcIngestionStore(ds, "sqlite");
        assertEquals("pilot", reopened.findJob("j1").orElseThrow().note());
        IngestionFile f = reopened.findFile("f1").orElseThrow();
        assertEquals(123L, f.sizeBytes());
        assertEquals("PRJ-1", f.metadata().projectCode());
        assertTrue(f.metadata().ragEffective());
        assertEquals(1, reopened.listFiles("j1").size());
        assertEquals(1, reopened.listFilesByStatus(IngestionStatus.UPLOADED).size());
        assertEquals("FILE_UPLOADED", reopened.listEvents("j1").get(0).action());

        reopened.updateFile(f.withStatus(IngestionStatus.PARSED, "ayrıştırıldı", now.plusSeconds(5)));
        assertEquals(IngestionStatus.PARSED, reopened.findFile("f1").orElseThrow().status());
        assertEquals("ayrıştırıldı", reopened.findFile("f1").orElseThrow().statusMessage());
    }

    @Test
    void contentOwnerIgnoresFailedRejectedAndDuplicateRows() {
        JdbcIngestionStore store = new JdbcIngestionStore(ds(), "sqlite");
        Instant t = Instant.parse("2026-11-30T10:00:00Z");
        store.insertJob(new IngestionJob("j", IngestionKind.REVIEW_BATCH, "m", null, t, t));
        String sha = "b".repeat(64);
        ReviewMetadata md = ReviewMetadata.empty();
        store.insertFile(new IngestionFile("f-failed", "j", "x", null, 1, sha, null, IngestionStatus.FAILED, null, null, md, t, t));
        store.insertFile(new IngestionFile("f-dup", "j", "x", null, 1, sha, null, IngestionStatus.DUPLICATE, null, null, md, t.plusSeconds(1), t));
        assertFalse(store.findContentOwner(sha).isPresent());
        store.insertFile(new IngestionFile("f-ok", "j", "x", null, 1, sha, "p", IngestionStatus.UPLOADED, null, null, md, t.plusSeconds(2), t));
        assertEquals("f-ok", store.findContentOwner(sha).orElseThrow().id());
    }

    @Test
    void serviceRunsOnJdbcStore() {
        JdbcIngestionStore store = new JdbcIngestionStore(ds(), "sqlite");
        ReviewIngestionService s = new ReviewIngestionService(store, new DocumentStorage(tmp.resolve("ing")),
                new UploadGuard(UploadGuard.Limits.defaults()));
        ReviewMetadata md = new ReviewMetadata("PRJ-1", "Proje", null, "web", null, "Gizli", null, true, false);
        byte[] same = docx("aynı");
        var v = s.createBatch("murat", new BatchRequest("not", md, null),
                List.of(new UploadItem("a.docx", null, same), new UploadItem("b.docx", null, same)));
        assertEquals(1L, v.counts().get(IngestionStatus.UPLOADED));
        assertEquals(1L, v.counts().get(IngestionStatus.DUPLICATE));
        assertEquals(3, s.events(v.job().id()).size());
        assertEquals(1, s.jobs().size());
    }
}
