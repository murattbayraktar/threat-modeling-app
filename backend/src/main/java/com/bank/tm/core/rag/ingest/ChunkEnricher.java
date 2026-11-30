package com.bank.tm.core.rag.ingest;

import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmResponse;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.llm.PromptLibrary;
import com.bank.tm.core.llm.SchemaRegistry;
import com.bank.tm.core.llm.StructuredOutput;
import com.bank.tm.core.rag.KnowledgeChunk;
import com.bank.tm.core.util.Json;
import com.bank.tm.core.util.Text;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Normalize edilmiş kayıtları LLM ile zenginleştirir: STRIDE + bileşen türü etiketi, eksik mitigation, anahtar kelime.
 * Sonuç ham kayıttan ayrı dosyaya yazılır; kayıt içeriği (contentHash) değişmediyse yeniden çağrılmaz.
 */
final class ChunkEnricher {

    static final int BATCH_SIZE = 8;
    private static final int MAX_TEXT = 600;
    private static final int MAX_CONSECUTIVE_FAILURES = 3;

    interface Progress {
        void advance(int done);

        void error(String message);
    }

    private final LlmClient client;
    private final PromptLibrary prompts;
    private final int maxAttempts;

    ChunkEnricher(LlmClient client, PromptLibrary prompts, int maxAttempts) {
        this.client = client;
        this.prompts = prompts;
        this.maxAttempts = Math.max(1, maxAttempts);
    }

    /** Zenginleştirilmesi gereken kayıtlar: zenginleştirilmiş sürümü yok veya hash'i eski. */
    static List<KnowledgeChunk> pending(List<KnowledgeChunk> normalized, Map<String, KnowledgeChunk> enriched) {
        List<KnowledgeChunk> out = new ArrayList<>();
        for (KnowledgeChunk c : normalized) {
            KnowledgeChunk e = enriched.get(c.id());
            if (e == null || e.enrichedAt() == null || !java.util.Objects.equals(e.contentHash(), c.contentHash())) out.add(c);
        }
        return out;
    }

    /**
     * Bekleyen kayıtları sırayla işler; her başarılı grupta {@code sink} çağrılır (kısmi ilerleme diske yazılabilsin).
     * Üst üste 3 grup başarısız olursa durur (sağlayıcı erişilemiyor olabilir).
     */
    void enrich(List<KnowledgeChunk> pending, java.util.function.Consumer<List<KnowledgeChunk>> sink, Progress progress) {
        int failures = 0;
        for (int i = 0; i < pending.size(); i += BATCH_SIZE) {
            List<KnowledgeChunk> batch = pending.subList(i, Math.min(pending.size(), i + BATCH_SIZE));
            try {
                List<KnowledgeChunk> done = enrichBatch(batch);
                sink.accept(done);
                progress.advance(batch.size());
                failures = 0;
            } catch (Exception e) {
                if (LlmConfigErrors.isConfigError(e)) { // aynı hata her grupta tekrarlanır: hemen dur
                    progress.error(LlmConfigErrors.explain(client, LlmTask.KNOWLEDGE_ENRICHMENT, "Bilgi tabanı zenginleştirme", e));
                    return;
                }
                progress.error(batch.get(0).id() + "…: " + e.getMessage());
                progress.advance(batch.size());
                if (++failures >= MAX_CONSECUTIVE_FAILURES) {
                    progress.error("Üst üste " + MAX_CONSECUTIVE_FAILURES + " grup başarısız; zenginleştirme durduruldu.");
                    return;
                }
            }
        }
    }

    List<KnowledgeChunk> enrichBatch(List<KnowledgeChunk> batch) throws Exception {
        ArrayNode records = Json.MAPPER.createArrayNode();
        for (KnowledgeChunk c : batch) {
            records.addObject().put("id", c.id()).put("source", c.source()).put("title", c.title())
                    .put("text", Text.truncate(c.text(), MAX_TEXT)).put("mitigation", c.mitigation())
                    .set("tags", Json.toTree(c.tags()));
        }
        PromptLibrary.Prompt p = prompts.get("knowledge-enrich.v1");
        JsonNode schema = SchemaRegistry.load(SchemaRegistry.KNOWLEDGE_ENRICHMENT);
        LlmRequest req = new LlmRequest(LlmTask.KNOWLEDGE_ENRICHMENT, p.version(), p.system(),
                p.renderUser(Map.of("records", Json.write(records))), "knowledge_enrichment", schema, 0.1, null,
                Json.MAPPER.createObjectNode());
        List<String> errors = List.of();
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            LlmResponse res = client.complete(req);
            StructuredOutput.Result r = StructuredOutput.parse(res.text(), schema);
            if (r.valid()) return merge(batch, r.json());
            errors = r.errors();
            req = req.withRepair(res.text(), errors);
        }
        throw new IllegalStateException("LLM çıktısı geçersiz: " + String.join("; ", errors.subList(0, Math.min(3, errors.size()))));
    }

    static List<KnowledgeChunk> merge(List<KnowledgeChunk> batch, JsonNode output) {
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        for (JsonNode it : output.path("items")) byId.put(it.path("id").asText(), it);
        String now = Instant.now().toString();
        List<KnowledgeChunk> out = new ArrayList<>();
        for (KnowledgeChunk c : batch) {
            JsonNode it = byId.get(c.id());
            if (it == null) continue; // LLM bu kaydı atladı: bekleyen kalır, sonraki çalıştırmada denenir
            Set<String> tags = new LinkedHashSet<>(c.tags());
            it.path("stride").forEach(n -> tags.add(n.asText()));
            it.path("componentTypes").forEach(n -> tags.add(n.asText()));
            int kw = 0;
            for (JsonNode n : it.path("keywords")) {
                if (kw++ >= 8) break;
                String k = Text.squash(n.asText()).toLowerCase();
                if (!k.isBlank()) tags.add(k);
            }
            String mitigation = c.mitigation().isBlank() ? Text.squash(it.path("mitigation").asText("")) : c.mitigation();
            out.add(c.withEnrichment(mitigation, List.copyOf(tags), now));
        }
        return out;
    }
}
