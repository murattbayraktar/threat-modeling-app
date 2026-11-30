package com.bank.tm.core.rag.ingest;

import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.llm.PromptLibrary;
import com.bank.tm.core.rag.KnowledgeChunk;
import com.bank.tm.core.settings.SwitchableLlmClient;
import com.bank.tm.core.util.Json;
import com.fasterxml.jackson.core.type.TypeReference;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/**
 * Global (açık kaynak) bilgi dosyalarının ilk yüklemesi ve zenginleştirmesi; vektör DB'siz, yalnızca JSONL.
 * <pre>
 *   datasets/global-raw/sources.json + ham dosyalar   (repoda, versiyonlu)
 *     -> {knowledgeDir}/global/{ad}.jsonl             (normalize; ham dosya sha256 değişince yeniden üretilir)
 *     -> {knowledgeDir}/global-enriched/{ad}.jsonl    (LLM zenginleştirmesi; içerik hash'i değişmedikçe yeniden çağrılmaz)
 * </pre>
 * İşler tek iş parçacığında arka planda yürür; ilerleme {@link #status()} ile izlenir.
 */
public class GlobalSeedService {

    private final Path rawDir;
    private final Path knowledgeDir;
    private final Supplier<LlmClient> llm;
    private final PromptLibrary prompts;
    private final int maxAttempts;
    private final Runnable onChange;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "tm-knowledge-seed");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean running = new AtomicBoolean();

    private volatile String phase = "IDLE";
    private volatile String message = "";
    private volatile int total;
    private volatile int done;
    private volatile String startedAt;
    private volatile String finishedAt;
    private final List<String> errors = java.util.Collections.synchronizedList(new ArrayList<>());

    /** onChange: bilgi tabanı yeniden yüklensin ve indeks tazelensin diye dosyalar değişince çağrılır. */
    public GlobalSeedService(Path rawDir, Path knowledgeDir, Supplier<LlmClient> llm, PromptLibrary prompts,
                             int maxAttempts, Runnable onChange) {
        this.rawDir = rawDir;
        this.knowledgeDir = knowledgeDir;
        this.llm = llm;
        this.prompts = prompts;
        this.maxAttempts = maxAttempts;
        this.onChange = onChange;
    }

    /** Normalize + zenginleştirme zincirini arka planda başlatır. Zaten çalışıyorsa false. */
    public boolean start(boolean enrich) {
        if (!running.compareAndSet(false, true)) return false;
        executor.submit(() -> {
            try {
                begin("SEED");
                seed();
                if (enrich) enrich();
            } catch (Exception e) {
                errors.add("Beklenmeyen hata: " + e);
            } finally {
                phase = "IDLE";
                finishedAt = Instant.now().toString();
                running.set(false);
            }
        });
        return true;
    }

    /** Yalnızca zenginleştirme (admin tetiklemesi). */
    public boolean startEnrich() {
        if (!running.compareAndSet(false, true)) return false;
        executor.submit(() -> {
            try {
                begin("ENRICH");
                enrich();
            } catch (Exception e) {
                errors.add("Beklenmeyen hata: " + e);
            } finally {
                phase = "IDLE";
                finishedAt = Instant.now().toString();
                running.set(false);
            }
        });
        return true;
    }

    private void begin(String p) {
        phase = p;
        message = "";
        total = 0;
        done = 0;
        errors.clear();
        startedAt = Instant.now().toString();
        finishedAt = null;
    }

    public Map<String, Object> status() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("running", running.get());
        m.put("phase", phase);
        m.put("message", message);
        m.put("total", total);
        m.put("done", done);
        m.put("startedAt", startedAt);
        m.put("finishedAt", finishedAt);
        synchronized (errors) {
            m.put("errors", List.copyOf(errors));
        }
        return m;
    }

    private Path manifestFile() { return knowledgeDir.resolve("manifest.json"); }

    private Map<String, String> loadManifest() {
        try {
            if (Files.exists(manifestFile())) {
                return Json.read(Files.readString(manifestFile()), new TypeReference<LinkedHashMap<String, String>>() { });
            }
        } catch (Exception ignored) {
            // bozuk manifest: baştan üret
        }
        return new LinkedHashMap<>();
    }

    private void saveManifest(Map<String, String> m) throws java.io.IOException {
        Files.createDirectories(knowledgeDir);
        Files.writeString(manifestFile(), Json.pretty(m));
    }

    private List<RawNormalizers.Spec> specs() {
        Path f = rawDir.resolve("sources.json");
        if (!Files.exists(f)) return List.of();
        try {
            return Json.read(Files.readString(f), new TypeReference<Map<String, List<RawNormalizers.Spec>>>() { })
                    .getOrDefault("sources", List.of());
        } catch (Exception e) {
            errors.add("sources.json okunamadı: " + e.getMessage());
            return List.of();
        }
    }

    private static String stem(RawNormalizers.Spec s) {
        String f = s.file();
        int dot = f.lastIndexOf('.');
        return (dot > 0 ? f.substring(0, dot) : f).replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /** Ham dosyaları normalize eder; değişmeyenleri atlar. Tek dosyadaki hata diğerlerini durdurmaz. */
    void seed() {
        List<RawNormalizers.Spec> specs = specs();
        total = specs.size();
        Map<String, String> manifest = loadManifest();
        boolean changed = false;
        for (RawNormalizers.Spec spec : specs) {
            message = spec.file();
            try {
                Path raw = rawDir.resolve(spec.file()).normalize();
                if (!raw.startsWith(rawDir.normalize()) || !Files.isRegularFile(raw)) {
                    errors.add(spec.file() + ": ham dosya bulunamadı");
                    continue;
                }
                Path out = knowledgeDir.resolve("global").resolve(stem(spec) + ".jsonl");
                String sha = JsonlFiles.sha256(raw);
                if (sha.equals(manifest.get(spec.file())) && Files.exists(out)) continue;
                List<KnowledgeChunk> chunks = RawNormalizers.normalize(raw, spec);
                JsonlFiles.write(out, chunks);
                Files.deleteIfExists(knowledgeDir.resolve("global-enriched").resolve(out.getFileName())); // eski zenginleştirme geçersiz
                manifest.put(spec.file(), sha);
                saveManifest(manifest);
                changed = true;
            } catch (Exception e) {
                errors.add(spec.file() + ": " + e.getMessage());
            } finally {
                done++;
            }
        }
        if (changed) onChange.run();
    }

    /** Normalize edilmiş dosyalardaki zenginleştirilmemiş kayıtları LLM ile zenginleştirir (devam edilebilir). */
    void enrich() {
        LlmClient client = llm.get();
        LlmClient effective = client instanceof SwitchableLlmClient s ? s.forTask(LlmTask.KNOWLEDGE_ENRICHMENT) : client;
        if (effective == null || "mock".equals(effective.name())) {
            message = "Zenginleştirme atlandı: gerçek bir LLM sağlayıcısı tanımlı değil (mock).";
            return;
        }
        phase = "ENRICH";
        ChunkEnricher enricher = new ChunkEnricher(client, prompts, maxAttempts);
        List<Path> files = new ArrayList<>();
        Path globalDir = knowledgeDir.resolve("global");
        if (Files.isDirectory(globalDir)) {
            try (var s = Files.list(globalDir)) {
                s.filter(p -> p.toString().endsWith(".jsonl")).sorted().forEach(files::add);
            } catch (java.io.IOException e) {
                errors.add("global dizini okunamadı: " + e.getMessage());
                return;
            }
        }
        record Work(Path enrichedFile, Map<String, KnowledgeChunk> enriched, List<KnowledgeChunk> pending) { }
        List<Work> works = new ArrayList<>();
        for (Path f : files) {
            Path ef = knowledgeDir.resolve("global-enriched").resolve(f.getFileName());
            Map<String, KnowledgeChunk> enriched = new LinkedHashMap<>();
            JsonlFiles.read(ef).forEach(c -> enriched.put(c.id(), c));
            List<KnowledgeChunk> normalized = JsonlFiles.read(f);
            // Normalize dosyada artık olmayan kayıtların zenginleştirilmiş kopyası düşer.
            java.util.Set<String> ids = new java.util.HashSet<>();
            normalized.forEach(c -> ids.add(c.id()));
            enriched.keySet().removeIf(id -> !ids.contains(id));
            works.add(new Work(ef, enriched, ChunkEnricher.pending(normalized, enriched)));
        }
        total = works.stream().mapToInt(w -> w.pending().size()).sum();
        done = 0;
        boolean[] stop = {false};
        for (Work w : works) {
            if (stop[0]) break;
            if (w.pending().isEmpty()) continue;
            message = w.enrichedFile().getFileName().toString();
            enricher.enrich(w.pending(), batch -> {
                batch.forEach(c -> w.enriched().put(c.id(), c));
                JsonlFiles.write(w.enrichedFile(), new ArrayList<>(w.enriched().values()));
                onChange.run();
            }, new ChunkEnricher.Progress() {
                @Override
                public void advance(int n) { done += n; }

                @Override
                public void error(String msg) {
                    errors.add(msg);
                    if (msg.startsWith("LLM ayarı hatalı")) stop[0] = true; // sonraki dosyalarda da aynı hata olur
                }
            });
        }
    }

    /** Test/yan kullanım: senkron çalıştırma. */
    public void runSeedBlocking() { seed(); }

    public void runEnrichBlocking() { enrich(); }
}
