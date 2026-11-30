package com.bank.tm.core.ingestion;

import com.bank.tm.core.pipeline.DocumentStorage;
import com.bank.tm.core.service.ConflictException;
import com.bank.tm.core.service.NotFoundException;
import com.bank.tm.core.util.Clock;
import com.bank.tm.core.util.Ids;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Bankaya özel geçmiş review'ların toplu yüklenmesi (docs: bilgi-tabani-ithalat-plani, Akış 1, adım 1-2).
 * Bu sınıf yalnızca "yükleme + kabul" kısmını yapar: dosyayı güvenlik kapısından geçirir, üst veriyi doğrular,
 * içerik tekrarını (SHA-256) yakalar, saklar ve durum/denetim kaydı tutar. Ayrıştırma, yapılandırma, maskeleme,
 * doğrulama ve indeksleme sonraki adımlardır ve {@link #transition} ile durumu ilerletir.
 */
public class ReviewIngestionService {

    /** Yüklenen ham dosya. */
    public record UploadItem(String fileName, String contentType, byte[] content) {
    }

    /**
     * @param defaults tüm dosyalara uygulanan ortak üst veri ("toplu uygula")
     * @param files    dosya adı (veya ZIP içi yol) → o dosyaya özel üst veri; boş alanlar defaults'tan dolar
     */
    public record BatchRequest(String note, ReviewMetadata defaults, Map<String, ReviewMetadata> files) {
    }

    public record JobView(IngestionJob job, List<IngestionFile> files, Map<IngestionStatus, Long> counts) {
    }

    public record JobSummary(String id, IngestionKind kind, String createdBy, String note, Instant createdAt,
                             Instant updatedAt, int fileCount, Map<IngestionStatus, Long> counts) {
    }

    public record PrecheckItem(String fileName, String sha256) {
    }

    public record PrecheckResult(String fileName, String sha256, boolean duplicate, String duplicateOfFileId,
                                 String duplicateOfFileName) {
    }

    private final IngestionStore store;
    private final DocumentStorage storage;
    private final UploadGuard guard;
    private final ZipExpander zip;
    private final Object uploadLock = new Object();

    public ReviewIngestionService(IngestionStore store, DocumentStorage storage, UploadGuard guard) {
        this.store = store;
        this.storage = storage;
        this.guard = guard;
        this.zip = new ZipExpander(guard.limits());
    }

    // ================================================================ Yükleme

    public JobView createBatch(String actor, BatchRequest request, List<UploadItem> items) {
        if (items == null || items.isEmpty()) throw new IllegalArgumentException("En az bir dosya gerekli");
        BatchRequest req = request == null ? new BatchRequest(null, null, Map.of()) : request;
        Map<String, ReviewMetadata> perFile = req.files() == null ? Map.of() : req.files();
        Instant now = Clock.now();
        IngestionJob job = new IngestionJob(Ids.uuid(), IngestionKind.REVIEW_BATCH, actor, req.note(), now, now);
        store.insertJob(job);
        event(job.id(), null, actor, "JOB_CREATED", items.size() + " dosya yüklendi");

        for (UploadItem item : items) {
            String name = UploadGuard.baseName(item.fileName());
            if (name != null && "zip".equals(UploadGuard.extension(name))) {
                processArchive(job.id(), actor, item, name, req.defaults(), perFile);
            } else {
                processFile(job.id(), actor, item.fileName(), item.contentType(), item.content(), null, null,
                        lookup(perFile, item.fileName(), req.defaults()));
            }
        }
        store.touchJob(job.id(), Clock.now());
        return job(job.id());
    }

    private void processArchive(String jobId, String actor, UploadItem item, String name, ReviewMetadata defaults,
                                Map<String, ReviewMetadata> perFile) {
        UploadGuard.Verdict v = guard.check(name, item.content(), true);
        if (!v.ok()) {
            recordRejected(jobId, actor, name, item, v.reason(), null);
            return;
        }
        List<ZipExpander.Entry> entries;
        try {
            entries = zip.expand(item.content());
        } catch (IllegalArgumentException e) {
            recordRejected(jobId, actor, name, item, e.getMessage(), null);
            return;
        }
        if (entries.isEmpty()) {
            recordRejected(jobId, actor, name, item, "ZIP içinde işlenecek dosya yok", null);
            return;
        }
        for (ZipExpander.Entry e : entries) {
            String entryName = UploadGuard.baseName(e.path());
            ReviewMetadata md = lookupByPath(perFile, e.path(), entryName, defaults);
            processFile(jobId, actor, entryName == null ? e.path() : entryName, null, e.content(), e.reject(),
                    "ZIP: " + name, md);
        }
    }

    private void processFile(String jobId, String actor, String rawName, String contentType, byte[] content,
                             String preRejected, String origin, ReviewMetadata rawMetadata) {
        String name = UploadGuard.baseName(rawName);
        String display = name == null ? "(geçersiz ad)" : name;
        ReviewMetadata md = rawMetadata == null ? ReviewMetadata.empty() : rawMetadata.normalized();
        byte[] bytes = content == null ? new byte[0] : content;
        String sha = bytes.length == 0 ? null : sha256(bytes);
        Instant now = Clock.now();
        String id = Ids.uuid();

        String reason = preRejected;
        List<String> warnings = new ArrayList<>();
        if (reason == null) {
            UploadGuard.Verdict v = guard.check(rawName, bytes, false);
            if (!v.ok()) reason = v.reason();
            else warnings.addAll(v.warnings());
        }
        if (reason == null) {
            List<String> problems = md.problems();
            if (!problems.isEmpty()) reason = "Üst veri eksik veya geçersiz: " + String.join(", ", problems);
        }
        if (reason != null) {
            store.insertFile(new IngestionFile(id, jobId, display, contentType, bytes.length, sha, null,
                    IngestionStatus.REJECTED, withOrigin(reason, origin), null, md, now, now));
            event(jobId, id, actor, "FILE_REJECTED", display + ": " + reason);
            return;
        }

        synchronized (uploadLock) {
            Optional<IngestionFile> owner = store.findContentOwner(sha);
            if (owner.isPresent()) {
                IngestionFile o = owner.get();
                store.insertFile(new IngestionFile(id, jobId, display, contentType, bytes.length, sha, null,
                        IngestionStatus.DUPLICATE, withOrigin("Aynı içerik zaten yüklenmiş: " + o.fileName(), origin),
                        o.id(), md, now, now));
                event(jobId, id, actor, "FILE_DUPLICATE", display + " = " + o.id());
                return;
            }
            String path = storage.save(jobId, id.substring(0, 8), display, bytes);
            String message = withOrigin(warnings.isEmpty() ? null : String.join("; ", warnings), origin);
            store.insertFile(new IngestionFile(id, jobId, display, contentType, bytes.length, sha, path,
                    IngestionStatus.UPLOADED, message, null, md, now, now));
            event(jobId, id, actor, "FILE_UPLOADED", display + " (" + bytes.length + " bayt)");
        }
    }

    private void recordRejected(String jobId, String actor, String name, UploadItem item, String reason, String origin) {
        Instant now = Clock.now();
        byte[] c = item.content() == null ? new byte[0] : item.content();
        String id = Ids.uuid();
        store.insertFile(new IngestionFile(id, jobId, name, item.contentType(), c.length, c.length == 0 ? null : sha256(c),
                null, IngestionStatus.REJECTED, withOrigin(reason, origin), null, ReviewMetadata.empty(), now, now));
        event(jobId, id, actor, "FILE_REJECTED", name + ": " + reason);
    }

    private static String withOrigin(String message, String origin) {
        if (origin == null) return message;
        return message == null ? origin : message + " (" + origin + ")";
    }

    private static ReviewMetadata lookup(Map<String, ReviewMetadata> perFile, String fileName, ReviewMetadata defaults) {
        String base = UploadGuard.baseName(fileName);
        ReviewMetadata m = perFile.get(fileName);
        if (m == null && base != null) m = perFile.get(base);
        return (m == null ? ReviewMetadata.empty() : m).withDefaults(defaults);
    }

    private static ReviewMetadata lookupByPath(Map<String, ReviewMetadata> perFile, String path, String base,
                                               ReviewMetadata defaults) {
        ReviewMetadata m = perFile.get(path);
        if (m == null && base != null) m = perFile.get(base);
        return (m == null ? ReviewMetadata.empty() : m).withDefaults(defaults);
    }

    /** Sihirbaz adım 1: dosya içeriği gönderilmeden, istemcide hesaplanan hash ile tekrar kontrolü. */
    public List<PrecheckResult> precheck(List<PrecheckItem> items) {
        List<PrecheckResult> out = new ArrayList<>();
        for (PrecheckItem it : items == null ? List.<PrecheckItem>of() : items) {
            String sha = it.sha256() == null ? "" : it.sha256().strip().toLowerCase();
            if (!sha.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Geçersiz SHA-256: " + it.fileName());
            }
            Optional<IngestionFile> o = store.findContentOwner(sha);
            out.add(new PrecheckResult(it.fileName(), sha, o.isPresent(), o.map(IngestionFile::id).orElse(null),
                    o.map(IngestionFile::fileName).orElse(null)));
        }
        return out;
    }

    // ================================================================ Sorgular

    public JobView job(String id) {
        IngestionJob j = store.findJob(id).orElseThrow(() -> new NotFoundException("İthalat işi bulunamadı: " + id));
        List<IngestionFile> files = store.listFiles(id);
        return new JobView(j, files, counts(files));
    }

    public List<JobSummary> jobs() {
        List<JobSummary> out = new ArrayList<>();
        for (IngestionJob j : store.listJobs()) {
            List<IngestionFile> files = store.listFiles(j.id());
            out.add(new JobSummary(j.id(), j.kind(), j.createdBy(), j.note(), j.createdAt(), j.updatedAt(), files.size(),
                    counts(files)));
        }
        return out;
    }

    public IngestionFile file(String id) {
        return store.findFile(id).orElseThrow(() -> new NotFoundException("Dosya bulunamadı: " + id));
    }

    public List<IngestionFile> filesByStatus(IngestionStatus status) {
        return store.listFilesByStatus(status);
    }

    public List<IngestionEvent> events(String jobId) {
        store.findJob(jobId).orElseThrow(() -> new NotFoundException("İthalat işi bulunamadı: " + jobId));
        return store.listEvents(jobId);
    }

    // ================================================================ Durum geçişi

    /**
     * Sonraki ithalat adımlarının durumu ilerletme yolu. Geçersiz geçiş ve değerlendirme seti/RAG izni olmayan
     * kaydın INDEXED olması {@link ConflictException} ile reddedilir (değerlendirme seti sızıntısı kapısı).
     */
    public IngestionFile transition(String fileId, IngestionStatus to, String message, String actor) {
        IngestionFile f = file(fileId);
        if (!f.status().canMoveTo(to)) {
            throw new ConflictException("Geçersiz durum geçişi: " + f.status() + " → " + to);
        }
        if (to == IngestionStatus.INDEXED && !indexable(f)) {
            throw new ConflictException(f.metadata() != null && f.metadata().holdout()
                    ? "Değerlendirme setindeki review indekse alınamaz"
                    : "Bu review için RAG kullanım izni yok");
        }
        IngestionFile updated = f.withStatus(to, message, Clock.now());
        store.updateFile(updated);
        store.touchJob(f.jobId(), updated.updatedAt());
        event(f.jobId(), f.id(), actor, "STATUS_" + to.name(), f.status() + " → " + to + (message == null ? "" : ": " + message));
        return updated;
    }

    /** İndekse alınabilir: doğrulanmış, RAG izni var ve değerlendirme setinde değil. */
    public static boolean indexable(IngestionFile f) {
        return f.status() == IngestionStatus.VERIFIED && f.metadata() != null && f.metadata().ragEffective();
    }

    // ================================================================ Yardımcılar

    private void event(String jobId, String fileId, String actor, String action, String detail) {
        store.insertEvent(new IngestionEvent(Ids.uuid(), jobId, fileId, actor, action, detail, Clock.now()));
    }

    private static Map<IngestionStatus, Long> counts(List<IngestionFile> files) {
        Map<IngestionStatus, Long> m = new EnumMap<>(IngestionStatus.class);
        for (IngestionFile f : files) m.merge(f.status(), 1L, Long::sum);
        return m;
    }

    static String sha256(byte[] b) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
