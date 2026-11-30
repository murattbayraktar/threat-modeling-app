package com.bank.tm.core;

import com.bank.tm.core.ingestion.IngestionFile;
import com.bank.tm.core.ingestion.IngestionStatus;
import com.bank.tm.core.ingestion.InMemoryIngestionStore;
import com.bank.tm.core.ingestion.ReviewIngestionService;
import com.bank.tm.core.ingestion.ReviewIngestionService.BatchRequest;
import com.bank.tm.core.ingestion.ReviewIngestionService.JobView;
import com.bank.tm.core.ingestion.ReviewIngestionService.PrecheckItem;
import com.bank.tm.core.ingestion.ReviewIngestionService.UploadItem;
import com.bank.tm.core.ingestion.ReviewMetadata;
import com.bank.tm.core.ingestion.UploadGuard;
import com.bank.tm.core.pipeline.DocumentStorage;
import com.bank.tm.core.service.ConflictException;
import com.bank.tm.core.service.NotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.bank.tm.core.IngestionTestSupport.docx;
import static com.bank.tm.core.IngestionTestSupport.text;
import static com.bank.tm.core.IngestionTestSupport.zip;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReviewIngestionServiceTest {

    @TempDir
    Path tmp;

    private ReviewIngestionService service() {
        return new ReviewIngestionService(new InMemoryIngestionStore(), new DocumentStorage(tmp),
                new UploadGuard(UploadGuard.Limits.defaults()));
    }

    private static ReviewMetadata defaults() {
        return new ReviewMetadata("PRJ-2023-014", "Kurumsal Talimat API", "2023-05-10", "web", "ayse", "Gizli",
                "Kabul edildi", true, false);
    }

    private static IngestionFile byName(JobView v, String name) {
        return v.files().stream().filter(f -> f.fileName().equals(name)).findFirst().orElseThrow();
    }

    @Test
    void storesFilesWithMergedMetadata() {
        ReviewIngestionService s = service();
        ReviewMetadata override = new ReviewMetadata("PRJ-2022-077", "Mobil Şube", null, "mobil", null, null, null, null, null);
        byte[] a = docx("birinci");
        JobView v = s.createBatch("murat", new BatchRequest("pilot", defaults(), Map.of("b.txt", override)),
                List.of(new UploadItem("a.docx", null, a), new UploadItem("b.txt", "text/plain", text("ikinci"))));

        assertEquals(2, v.files().size());
        assertEquals(Map.of(IngestionStatus.UPLOADED, 2L), v.counts());
        IngestionFile fa = byName(v, "a.docx");
        assertEquals("PRJ-2023-014", fa.metadata().projectCode());
        assertTrue(fa.metadata().ragEffective());
        assertArrayEquals(a, new DocumentStorage(tmp).read(fa.storagePath()));
        IngestionFile fb = byName(v, "b.txt");
        assertEquals("PRJ-2022-077", fb.metadata().projectCode());
        assertEquals("mobil", fb.metadata().projectType());
        assertEquals("Gizli", fb.metadata().dataClassification(), "boş alan varsayılandan dolar");
        assertEquals(64, fa.sha256().length());
        assertEquals("murat", v.job().createdBy());
    }

    @Test
    void marksDuplicateContentWithinAndAcrossBatches() {
        ReviewIngestionService s = service();
        byte[] same = docx("aynı içerik");
        JobView first = s.createBatch("m", new BatchRequest(null, defaults(), null),
                List.of(new UploadItem("a.docx", null, same), new UploadItem("kopya.docx", null, same)));
        assertEquals(IngestionStatus.UPLOADED, byName(first, "a.docx").status());
        IngestionFile dup = byName(first, "kopya.docx");
        assertEquals(IngestionStatus.DUPLICATE, dup.status());
        assertEquals(byName(first, "a.docx").id(), dup.duplicateOf());
        assertNull(dup.storagePath());

        JobView second = s.createBatch("m", new BatchRequest(null, defaults(), null),
                List.of(new UploadItem("yeniden.docx", null, same)));
        assertEquals(IngestionStatus.DUPLICATE, second.files().get(0).status());

        var pre = s.precheck(List.of(new PrecheckItem("x.docx", byName(first, "a.docx").sha256()),
                new PrecheckItem("y.docx", "0".repeat(64))));
        assertTrue(pre.get(0).duplicate());
        assertEquals("a.docx", pre.get(0).duplicateOfFileName());
        assertFalse(pre.get(1).duplicate());
        assertThrows(IllegalArgumentException.class, () -> s.precheck(List.of(new PrecheckItem("z", "kısa"))));
    }

    @Test
    void failedOrRejectedFilesDoNotBlockReupload() {
        ReviewIngestionService s = service();
        byte[] c = docx("tekrar yüklenecek");
        JobView first = s.createBatch("m", new BatchRequest(null, defaults(), null), List.of(new UploadItem("a.docx", null, c)));
        IngestionFile f = first.files().get(0);
        s.transition(f.id(), IngestionStatus.FAILED, "ayrıştırma hatası", "sistem");
        JobView again = s.createBatch("m", new BatchRequest(null, defaults(), null), List.of(new UploadItem("a.docx", null, c)));
        assertEquals(IngestionStatus.UPLOADED, again.files().get(0).status());
    }

    @Test
    void rejectsMissingMetadataAndUnsafeFilesWithoutStoringThem() {
        ReviewIngestionService s = service();
        ReviewMetadata partial = new ReviewMetadata("PRJ-1", null, null, null, null, null, null, null, null);
        JobView v = s.createBatch("m", new BatchRequest(null, partial, null), List.of(
                new UploadItem("eksik.docx", null, docx("içerik"))));
        IngestionFile eksik = v.files().get(0);
        assertEquals(IngestionStatus.REJECTED, eksik.status());
        assertTrue(eksik.statusMessage().contains("proje adı"));
        assertTrue(eksik.statusMessage().contains("veri sınıfı"));
        assertNull(eksik.storagePath());

        JobView v2 = s.createBatch("m", new BatchRequest(null, defaults(), null), List.of(
                new UploadItem("zararli.exe", null, new byte[]{1, 2}),
                new UploadItem("makro.docx", null, IngestionTestSupport.docxWithMacro())));
        assertEquals(Map.of(IngestionStatus.REJECTED, 2L), v2.counts());
        assertTrue(v2.files().stream().allMatch(f -> f.storagePath() == null));
    }

    @Test
    void emptyBatchIsBadRequest() {
        assertThrows(IllegalArgumentException.class, () -> service().createBatch("m", null, List.of()));
    }

    @Test
    void expandsZipAndRejectsUnsafeEntries() {
        ReviewIngestionService s = service();
        Map<String, byte[]> entries = new LinkedHashMap<>();
        entries.put("2023/talimat.txt", text("talimat review"));
        entries.put("2023/mobil.md", text("# mobil review"));
        entries.put("../kacak.txt", text("kötü"));
        JobView v = s.createBatch("m", new BatchRequest("toplu", defaults(), null),
                List.of(new UploadItem("arsiv.zip", "application/zip", zip(entries))));
        assertEquals(3, v.files().size());
        IngestionFile t = byName(v, "talimat.txt");
        assertEquals(IngestionStatus.UPLOADED, t.status());
        assertTrue(t.statusMessage().contains("arsiv.zip"));
        assertEquals("PRJ-2023-014", t.metadata().projectCode());
        assertEquals(1, v.files().stream().filter(f -> f.status() == IngestionStatus.REJECTED).count());
    }

    @Test
    void holdoutNeverBecomesIndexable() {
        ReviewIngestionService s = service();
        ReviewMetadata holdout = new ReviewMetadata(null, null, null, null, null, null, null, true, true);
        JobView v = s.createBatch("m", new BatchRequest(null, defaults(), Map.of("deger.docx", holdout)),
                List.of(new UploadItem("deger.docx", null, docx("değerlendirme seti"))));
        IngestionFile f = v.files().get(0);
        assertTrue(f.metadata().holdout());
        assertFalse(f.metadata().ragEffective(), "evalHoldout ise ragAllowed ne yazılırsa yazılsın kapalıdır");
        walkTo(s, f.id(), IngestionStatus.VERIFIED);
        ConflictException e = assertThrows(ConflictException.class,
                () -> s.transition(f.id(), IngestionStatus.INDEXED, null, "m"));
        assertTrue(e.getMessage().contains("Değerlendirme"));
    }

    @Test
    void ragAllowedFileFollowsFullLifecycle() {
        ReviewIngestionService s = service();
        JobView v = s.createBatch("m", new BatchRequest(null, defaults(), null),
                List.of(new UploadItem("a.docx", null, docx("yaşam döngüsü"))));
        String id = v.files().get(0).id();
        assertThrows(ConflictException.class, () -> s.transition(id, IngestionStatus.INDEXED, null, "m"));
        walkTo(s, id, IngestionStatus.VERIFIED);
        assertTrue(ReviewIngestionService.indexable(s.file(id)));
        assertEquals(IngestionStatus.INDEXED, s.transition(id, IngestionStatus.INDEXED, null, "m").status());
        assertThrows(ConflictException.class, () -> s.transition(id, IngestionStatus.UPLOADED, null, "m"));
        assertTrue(s.events(v.job().id()).stream().anyMatch(e -> e.action().equals("STATUS_INDEXED")));
    }

    @Test
    void noRagPermissionBlocksIndexing() {
        ReviewIngestionService s = service();
        ReviewMetadata noRag = new ReviewMetadata(null, null, null, null, null, null, null, false, false);
        JobView v = s.createBatch("m", new BatchRequest(null, defaults(), Map.of("a.docx", noRag)),
                List.of(new UploadItem("a.docx", null, docx("izinsiz"))));
        String id = v.files().get(0).id();
        walkTo(s, id, IngestionStatus.VERIFIED);
        assertThrows(ConflictException.class, () -> s.transition(id, IngestionStatus.INDEXED, null, "m"));
    }

    @Test
    void unknownIdsAreNotFound() {
        ReviewIngestionService s = service();
        assertThrows(NotFoundException.class, () -> s.job("yok"));
        assertThrows(NotFoundException.class, () -> s.file("yok"));
        assertThrows(NotFoundException.class, () -> s.events("yok"));
    }

    @Test
    void jobSummaryListsNewestFirstWithCounts() {
        ReviewIngestionService s = service();
        s.createBatch("m", new BatchRequest("ilk", defaults(), null), List.of(new UploadItem("a.txt", null, text("a"))));
        s.createBatch("m", new BatchRequest("ikinci", defaults(), null), List.of(new UploadItem("b.txt", null, text("b"))));
        var jobs = s.jobs();
        assertEquals(2, jobs.size());
        assertNotNull(jobs.get(0).counts().get(IngestionStatus.UPLOADED));
        assertEquals(1, jobs.get(0).fileCount());
    }

    private static void walkTo(ReviewIngestionService s, String id, IngestionStatus target) {
        for (IngestionStatus st : List.of(IngestionStatus.PARSED, IngestionStatus.STRUCTURED, IngestionStatus.MASKED,
                IngestionStatus.VERIFIED)) {
            s.transition(id, st, null, "sistem");
            if (st == target) return;
        }
    }
}
