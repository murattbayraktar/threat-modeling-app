package com.bank.tm.core.rag.ingest;

import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmResponse;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.llm.PromptLibrary;
import com.bank.tm.core.llm.SchemaRegistry;
import com.bank.tm.core.llm.StructuredOutput;
import com.bank.tm.core.parsing.DocumentParsingService;
import com.bank.tm.core.parsing.ParsedDocument;
import com.bank.tm.core.rag.KnowledgeChunk;
import com.bank.tm.core.settings.SwitchableLlmClient;
import com.bank.tm.core.util.Json;
import com.bank.tm.core.util.Text;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Bankaya özel geçmiş review dokümanlarının bilgi tabanına alınması:
 * yükle -> (arka planda) ayrıştır + LLM ile kayıt çıkar -> kullanıcı önizleme/onay -> BANK kapsamlı JSONL.
 * İş durumu {knowledgeDir}/jobs/{id}.json dosyalarında tutulur (sunucu yeniden başlasa da önizleme kaybolmaz);
 * yayınlanan kayıtlar {knowledgeDir}/bank/past-reviews-{jobId}.jsonl dosyasına yazılır. Ham dosya onay/ret sonrası silinir.
 */
public class BankReviewIngestService {

    public static final String PROCESSING = "PROCESSING";
    public static final String WAITING_USER = "WAITING_USER";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String REJECTED = "REJECTED";
    public static final String REVOKED = "REVOKED";
    public static final String FAILED = "FAILED";

    private static final int WINDOW_CHARS = 12000;
    private static final int MAX_WINDOWS = 20;
    private static final int MAX_FILES = 10;
    private static final Set<String> RISKS = Set.of("LOW", "MEDIUM", "HIGH", "CRITICAL", "UNKNOWN");

    /** Önizlemedeki tek kayıt; kullanıcı düzenleyebilir. selected=false olanlar yayınlanmaz. */
    public record Rec(String id, boolean selected, String title, String component, String description, List<String> stride,
                      String risk, String decision, String mitigation, List<String> tags) {
        public Rec {
            stride = stride == null ? List.of() : List.copyOf(stride);
            tags = tags == null ? List.of() : List.copyOf(tags);
            title = title == null ? "" : title;
            component = component == null ? "" : component;
            description = description == null ? "" : description;
            decision = decision == null ? "" : decision;
            mitigation = mitigation == null ? "" : mitigation;
            risk = risk == null || !RISKS.contains(risk) ? "UNKNOWN" : risk;
        }
    }

    public record Job(String id, String status, String createdBy, String createdAt, String updatedAt, String project,
                      String reviewDate, List<String> files, int total, int done, List<Rec> records,
                      List<String> warnings, String error, int published, boolean llmAssisted) {
        public Job {
            files = files == null ? List.of() : List.copyOf(files);
            records = records == null ? List.of() : List.copyOf(records);
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
        }

        Job with(String status, int total, int done, List<Rec> records, List<String> warnings, String error, int published) {
            return new Job(id, status, createdBy, createdAt, Instant.now().toString(), project, reviewDate,
                    files, total, done, records, warnings, error, published, llmAssisted);
        }
    }

    public record Upload(String fileName, String contentType, byte[] content) {
    }

    private final Path knowledgeDir;
    private final DocumentParsingService parsing;
    private final Supplier<LlmClient> llm;
    private final PromptLibrary prompts;
    private final int maxAttempts;
    private final Runnable onChange;
    private final Map<String, Job> jobs = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "tm-bank-ingest");
        t.setDaemon(true);
        return t;
    });

    public BankReviewIngestService(Path knowledgeDir, DocumentParsingService parsing, Supplier<LlmClient> llm,
                                   PromptLibrary prompts, int maxAttempts, Runnable onChange) {
        this.knowledgeDir = knowledgeDir;
        this.parsing = parsing;
        this.llm = llm;
        this.prompts = prompts;
        this.maxAttempts = Math.max(1, maxAttempts);
        this.onChange = onChange;
        loadJobs();
    }

    private Path jobsDir() { return knowledgeDir.resolve("jobs"); }

    private Path bankFile(String id) { return knowledgeDir.resolve("bank").resolve("past-reviews-" + id + ".jsonl"); }

    private Path uploadDir(String id) { return knowledgeDir.resolve("bank-uploads").resolve(id); }

    private void loadJobs() {
        if (!Files.isDirectory(jobsDir())) return;
        try (Stream<Path> s = Files.list(jobsDir())) {
            for (Path f : s.filter(p -> p.toString().endsWith(".json")).toList()) {
                try {
                    Job j = Json.read(Files.readString(f), Job.class);
                    // Yeniden başlatmayla yarım kalan işler başarısız sayılır; kullanıcı yeniden yükleyebilir.
                    if (PROCESSING.equals(j.status())) {
                        j = j.with(FAILED, j.total(), j.done(), List.of(), j.warnings(), "Sunucu yeniden başlatıldığı için işlem yarım kaldı; dosyayı yeniden yükleyin.", 0);
                    }
                    jobs.put(j.id(), j);
                } catch (Exception ignored) {
                    // bozuk iş dosyası atlanır
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private synchronized Job save(Job j) {
        jobs.put(j.id(), j);
        try {
            Files.createDirectories(jobsDir());
            Files.writeString(jobsDir().resolve(j.id() + ".json"), Json.pretty(j));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return j;
    }

    public List<Job> list() {
        return jobs.values().stream().sorted(Comparator.comparing(Job::createdAt).reversed()).toList();
    }

    public Job get(String id) {
        Job j = jobs.get(id);
        if (j == null) throw new com.bank.tm.core.service.NotFoundException("Yükleme bulunamadı: " + id);
        return j;
    }

    /** Dosyaları saklar, işi başlatır ve hemen döner; ilerleme {@link #get} ile izlenir. */
    public Job submit(List<Upload> uploads, String project, String reviewDate, String user) {
        if (uploads == null || uploads.isEmpty()) throw new IllegalArgumentException("En az bir dosya gerekli");
        if (uploads.size() > MAX_FILES) throw new IllegalArgumentException("En fazla " + MAX_FILES + " dosya yüklenebilir");
        String id = UUID.randomUUID().toString();
        try {
            Files.createDirectories(uploadDir(id));
            int i = 0;
            for (Upload u : uploads) {
                String safe = u.fileName().replaceAll("[^\\p{L}\\p{N}._-]", "_");
                Files.write(uploadDir(id).resolve((++i) + "-" + safe), u.content());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String now = Instant.now().toString();
        Job job = save(new Job(id, PROCESSING, user, now, now, blankToNull(project), blankToNull(reviewDate),
                uploads.stream().map(Upload::fileName).toList(), 0, 0, List.of(), List.of(), null, 0, false));
        executor.submit(() -> process(id, uploads));
        return job;
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.strip(); }

    // ---------------------------------------------------------------- işleme

    private record Window(String fileName, String text) { }

    void process(String id, List<Upload> uploads) {
        try {
            List<String> warnings = new ArrayList<>();
            List<Window> windows = new ArrayList<>();
            List<ParsedDocument.Section> sectionsForFallback = new ArrayList<>();
            int docNo = 0;
            for (Upload u : uploads) {
                ParsedDocument doc = parsing.parse("D" + (++docNo), u.fileName(), u.contentType(), u.content(), null, null);
                doc.warnings().forEach(w -> warnings.add(u.fileName() + ": " + w));
                StringBuilder cur = new StringBuilder();
                for (ParsedDocument.Section sec : doc.sections()) {
                    sectionsForFallback.add(sec);
                    String block = sec.heading() + "\n" + sec.text() + "\n\n";
                    if (cur.length() + block.length() > WINDOW_CHARS && cur.length() > 0) {
                        windows.add(new Window(u.fileName(), cur.toString().strip()));
                        cur.setLength(0);
                    }
                    cur.append(block.length() > WINDOW_CHARS ? block.substring(0, WINDOW_CHARS) : block);
                }
                if (cur.length() > 0) windows.add(new Window(u.fileName(), cur.toString().strip()));
            }
            if (windows.isEmpty()) {
                save(get(id).with(FAILED, 0, 0, List.of(), warnings, "Dokümanlardan okunabilir metin çıkarılamadı.", 0));
                return;
            }
            if (windows.size() > MAX_WINDOWS) {
                warnings.add("Doküman çok uzun; yalnızca ilk " + MAX_WINDOWS + " bölüm işlendi.");
                windows = new ArrayList<>(windows.subList(0, MAX_WINDOWS));
            }
            LlmClient client = llm.get();
            LlmClient effective = client instanceof SwitchableLlmClient s ? s.forTask(LlmTask.BANK_REVIEW_EXTRACTION) : client;
            boolean mock = effective == null || "mock".equals(effective.name());
            Job base = get(id);
            save(new Job(id, PROCESSING, base.createdBy(), base.createdAt(), Instant.now().toString(), base.project(),
                    base.reviewDate(), base.files(), windows.size(), 0, List.of(), warnings, null, 0, !mock));

            List<Rec> records = new ArrayList<>();
            int failed = 0;
            for (int i = 0; i < windows.size(); i++) {
                Window w = windows.get(i);
                try {
                    List<Rec> got = mock ? fallback(w.text()) : extract(client, base.project(), w);
                    records.addAll(got);
                } catch (Exception e) {
                    if (LlmConfigErrors.isConfigError(e)) { // her bölümde aynı hata: işi hemen başarısız say
                        save(get(id).with(FAILED, windows.size(), i, List.of(), warnings,
                                LlmConfigErrors.explain(client, LlmTask.BANK_REVIEW_EXTRACTION, "Banka geçmiş review çıkarımı", e), 0));
                        return;
                    }
                    failed++;
                    warnings.add(w.fileName() + " (bölüm " + (i + 1) + "): " + e.getMessage());
                }
                Job cur = get(id);
                save(cur.with(PROCESSING, windows.size(), i + 1, number(dedupe(records)), warnings, null, 0));
            }
            if (mock) warnings.add("Gerçek bir LLM tanımlı olmadığı için bölüm bazlı taslak kayıtlar üretildi; onaydan önce gözden geçirin.");
            List<Rec> finalRecs = number(dedupe(records));
            Job cur = get(id);
            if (finalRecs.isEmpty() && failed == windows.size()) {
                save(cur.with(FAILED, windows.size(), windows.size(), List.of(), warnings, "LLM çıkarımı başarısız oldu.", 0));
            } else {
                save(cur.with(WAITING_USER, windows.size(), windows.size(), finalRecs, warnings, null, 0));
            }
        } catch (Exception e) {
            save(get(id).with(FAILED, get(id).total(), get(id).done(), List.of(), get(id).warnings(), "Beklenmeyen hata: " + e, 0));
        }
    }

    private List<Rec> extract(LlmClient client, String project, Window w) throws Exception {
        PromptLibrary.Prompt p = prompts.get("bank-review-extract.v1");
        JsonNode schema = SchemaRegistry.load(SchemaRegistry.BANK_REVIEW_EXTRACTION);
        LlmRequest req = new LlmRequest(LlmTask.BANK_REVIEW_EXTRACTION, p.version(), p.system(),
                p.renderUser(Map.of("project", project == null ? "-" : project, "document", w.text())),
                "bank_review_extraction", schema, 0.1, null, Json.MAPPER.createObjectNode());
        List<String> errors = List.of();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            LlmResponse res = client.complete(req);
            StructuredOutput.Result r = StructuredOutput.parse(res.text(), schema);
            if (r.valid()) {
                List<Rec> out = new ArrayList<>();
                for (JsonNode n : r.json().path("records")) {
                    out.add(new Rec(null, true, n.path("title").asText(), n.path("component").asText(),
                            n.path("description").asText(), strings(n.path("stride")), n.path("risk").asText("UNKNOWN"),
                            n.path("decision").asText(), n.path("mitigation").asText(), strings(n.path("tags"))));
                }
                return out;
            }
            errors = r.errors();
            req = req.withRepair(res.text(), errors);
        }
        throw new IllegalStateException("LLM çıktısı geçersiz: " + String.join("; ", errors.subList(0, Math.min(3, errors.size()))));
    }

    private static List<String> strings(JsonNode arr) {
        List<String> out = new ArrayList<>();
        arr.forEach(n -> out.add(n.asText()));
        return out;
    }

    /** LLM yokken: her bölüm blok başlığıyla tek taslak kayıt; STRIDE etiketleri kural tabanlı. Kullanıcı onayda düzenler. */
    private static List<Rec> fallback(String windowText) {
        List<Rec> out = new ArrayList<>();
        for (String block : windowText.split("\n\n+")) {
            String t = Text.squash(block);
            if (t.length() < 40) continue;
            String title = Text.truncate(t.split("(?<=[.!?:])\\s", 2)[0], 90);
            out.add(new Rec(null, false, title, "", Text.truncate(t, 400), List.copyOf(StrideHeuristics.tagsFor(t)),
                    "UNKNOWN", "", "", List.of()));
        }
        return out;
    }

    private static List<Rec> dedupe(List<Rec> in) {
        Set<String> seen = new LinkedHashSet<>();
        List<Rec> out = new ArrayList<>();
        for (Rec r : in) {
            if (Text.fold(r.title() + "|" + r.component()).isBlank() || !seen.add(Text.fold(r.title() + "|" + r.component() + "|" + r.description()))) continue;
            out.add(r);
        }
        return out;
    }

    private static List<Rec> number(List<Rec> in) {
        List<Rec> out = new ArrayList<>();
        for (int i = 0; i < in.size(); i++) {
            Rec r = in.get(i);
            out.add(new Rec("r" + (i + 1), r.selected(), r.title(), r.component(), r.description(), r.stride(), r.risk(),
                    r.decision(), r.mitigation(), r.tags()));
        }
        return out;
    }

    // ---------------------------------------------------------------- onay / ret / geri alma

    /** Kullanıcının düzenleyip seçtiği kayıtları BANK kapsamlı JSONL'e yazar ve bilgi tabanını tazeler. */
    public Job approve(String id, List<Rec> edited) {
        Job job = get(id);
        if (!WAITING_USER.equals(job.status())) throw new IllegalStateException("Yükleme onay beklemiyor (durum: " + job.status() + ")");
        List<Rec> chosen = (edited == null ? job.records() : edited).stream().filter(Rec::selected)
                .filter(r -> !r.title().isBlank() && !r.description().isBlank()).toList();
        if (chosen.isEmpty()) throw new IllegalArgumentException("Yayınlanacak en az bir kayıt seçilmeli (başlık ve açıklama dolu olmalı)");

        Set<String> existing = new LinkedHashSet<>();
        for (Path f : bankFiles()) JsonlFiles.read(f).forEach(c -> existing.add(c.contentHash()));
        String project = job.project();
        String ref = "Geçmiş review" + (project == null ? "" : ": " + project) + (job.reviewDate() == null ? "" : " (" + job.reviewDate() + ")");
        String now = Instant.now().toString();
        List<KnowledgeChunk> chunks = new ArrayList<>();
        int n = 0;
        for (Rec r : chosen) {
            Set<String> tags = new LinkedHashSet<>(r.stride());
            if (!r.component().isBlank()) tags.add(r.component().toLowerCase());
            r.tags().forEach(t -> tags.add(t.toLowerCase()));
            tags.add("geçmiş-review");
            StringBuilder text = new StringBuilder(Text.squash(r.description()));
            if (!r.component().isBlank()) text.append(" Bileşen: ").append(r.component()).append('.');
            if (!"UNKNOWN".equals(r.risk())) text.append(" Risk: ").append(r.risk()).append('.');
            if (!r.decision().isBlank()) text.append(" Karar: ").append(Text.squash(r.decision()));
            KnowledgeChunk base = new KnowledgeChunk("BANKREV-" + id.substring(0, 8) + "-" + (++n), "PAST_REVIEW",
                    Text.squash(r.title()), text.toString(), Text.squash(r.mitigation()), List.copyOf(tags), ref,
                    KnowledgeChunk.BANK, null, now);
            String hash = JsonlFiles.contentHash(new KnowledgeChunk("", base.source(), base.title(), base.text(), base.mitigation(), List.of(), null));
            if (!existing.add(hash)) continue; // daha önce yayınlanmış aynı kayıt
            chunks.add(base.withHash(hash));
        }
        if (chunks.isEmpty()) throw new IllegalArgumentException("Seçilen kayıtların tümü bilgi tabanında zaten mevcut");
        JsonlFiles.write(bankFile(id), chunks);
        deleteUploads(id);
        Job done = save(job.with(PUBLISHED, job.total(), job.done(), edited == null ? job.records() : number(edited), job.warnings(), null, chunks.size()));
        onChange.run();
        return done;
    }

    public Job reject(String id) {
        Job job = get(id);
        if (!WAITING_USER.equals(job.status()) && !FAILED.equals(job.status())) {
            throw new IllegalStateException("Yükleme reddedilemez (durum: " + job.status() + ")");
        }
        deleteUploads(id);
        return save(job.with(REJECTED, job.total(), job.done(), List.of(), job.warnings(), job.error(), 0));
    }

    /** Yayınlanmış yüklemenin kayıtlarını bilgi tabanından kaldırır; iş kaydı denetim için kalır. */
    public Job revoke(String id) {
        Job job = get(id);
        if (!PUBLISHED.equals(job.status())) throw new IllegalStateException("Yalnızca yayınlanmış yükleme geri alınabilir (durum: " + job.status() + ")");
        try {
            Files.deleteIfExists(bankFile(id));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Job done = save(job.with(REVOKED, job.total(), job.done(), job.records(), job.warnings(), null, 0));
        onChange.run();
        return done;
    }

    private List<Path> bankFiles() {
        Path dir = knowledgeDir.resolve("bank");
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.toString().endsWith(".jsonl")).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void deleteUploads(String id) {
        Path dir = uploadDir(id);
        if (!Files.isDirectory(dir)) return;
        try (Stream<Path> s = Files.walk(dir)) {
            s.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        } catch (IOException ignored) {
            // temizlik başarısızsa iş sonucu etkilenmez
        }
    }
}
