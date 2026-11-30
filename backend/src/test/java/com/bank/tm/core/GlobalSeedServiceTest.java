package com.bank.tm.core;

import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmResponse;
import com.bank.tm.core.llm.PromptLibrary;
import com.bank.tm.core.rag.KnowledgeBase;
import com.bank.tm.core.rag.KnowledgeChunk;
import com.bank.tm.core.rag.ingest.GlobalSeedService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class GlobalSeedServiceTest {

    @TempDir
    Path tmp;

    private Path rawWith(String csv) throws Exception {
        Path raw = Files.createDirectories(tmp.resolve("raw"));
        Files.writeString(raw.resolve("sources.json"),
                "{\"sources\":[{\"file\":\"t.csv\",\"format\":\"csv\",\"source\":\"TEST_SRC\",\"idPrefix\":\"X-\",\"reference\":\"http://r\"}]}");
        Files.writeString(raw.resolve("t.csv"), csv);
        return raw;
    }

    /** Her kayıt için sabit zenginleştirme döndüren sahte LLM; çağrı sayısını sayar. */
    private static LlmClient fakeLlm(AtomicInteger calls) {
        return new LlmClient() {
            public String name() { return "fake"; }
            public String model() { return "fake"; }
            public LlmResponse complete(LlmRequest r) {
                calls.incrementAndGet();
                var items = new StringBuilder();
                com.bank.tm.core.util.Json.tree(r.userPrompt().substring(r.userPrompt().indexOf('['), r.userPrompt().lastIndexOf(']') + 1))
                        .forEach(n -> items.append(items.length() > 0 ? "," : "").append("{\"id\":\"").append(n.get("id").asText())
                                .append("\",\"stride\":[\"TAMPERING\"],\"componentTypes\":[\"API\"],\"mitigation\":\"onlem\",\"keywords\":[\"Anahtar\"]}"));
                return new LlmResponse("{\"items\":[" + items + "]}", "fake", 1);
            }
        };
    }

    @Test
    void seedsNormalizesAndIsIdempotent() throws Exception {
        Path raw = rawWith("id,title,text,mitigation,tags,reference\n"
                + "1,Başlık bir,\"metin, virgüllü\",,INFORMATION_DISCLOSURE;API,\n"
                + "2,Enjeksiyon,SQL injection ile veri değiştirme,,,http://own\n");
        Path kdir = tmp.resolve("knowledge");
        int[] reloads = {0};
        GlobalSeedService svc = new GlobalSeedService(raw, kdir, () -> fakeLlm(new AtomicInteger()), new PromptLibrary(), 2, () -> reloads[0]++);

        svc.runSeedBlocking();
        KnowledgeBase kb = new KnowledgeBase(List.of(kdir.resolve("global")));
        assertEquals(2, kb.all().size());
        KnowledgeChunk c1 = kb.get("X-1").orElseThrow();
        assertEquals("TEST_SRC", c1.source());
        assertEquals("metin, virgüllü", c1.text());
        assertEquals("http://r", c1.reference());
        assertEquals(KnowledgeChunk.GLOBAL, c1.scope());
        assertNotNull(c1.contentHash());
        assertTrue(kb.get("X-2").orElseThrow().tags().contains("TAMPERING"), "etiketsiz kayıt kural tabanlı STRIDE almalı");

        svc.runSeedBlocking();
        assertEquals(1, reloads[0], "değişmeyen ham dosya yeniden işlenmemeli");
    }

    @Test
    void enrichesOnceAndOverridesRawChunk() throws Exception {
        Path raw = rawWith("id,title,text,mitigation,tags,reference\n1,A,metin bir,,,\n2,B,metin iki,var olan önlem,,\n");
        Path kdir = tmp.resolve("knowledge");
        AtomicInteger calls = new AtomicInteger();
        GlobalSeedService svc = new GlobalSeedService(raw, kdir, () -> fakeLlm(calls), new PromptLibrary(), 2, () -> { });
        svc.runSeedBlocking();
        svc.runEnrichBlocking();
        assertEquals(1, calls.get());

        KnowledgeBase kb = new KnowledgeBase(List.of(kdir.resolve("global"), kdir.resolve("global-enriched")));
        assertEquals(2, kb.all().size(), "zenginleştirilmiş kayıt ham kaydın yerine geçmeli, çoğalmamalı");
        KnowledgeChunk e1 = kb.get("X-1").orElseThrow();
        assertNotNull(e1.enrichedAt());
        assertEquals("onlem", e1.mitigation());
        assertTrue(e1.tags().contains("anahtar") && e1.tags().contains("API"));
        assertEquals("var olan önlem", kb.get("X-2").orElseThrow().mitigation(), "dolu mitigation korunmalı");

        svc.runEnrichBlocking();
        assertEquals(1, calls.get(), "içerik değişmediyse LLM tekrar çağrılmamalı");
    }

    @Test
    void configErrorStopsAfterFirstCallWithActionableMessage() throws Exception {
        Path raw = rawWith("id,title,text,mitigation,tags,reference\n" + java.util.stream.IntStream.rangeClosed(1, 20)
                .mapToObj(i -> i + ",T" + i + ",metin " + i + ",,,").collect(java.util.stream.Collectors.joining("\n")) + "\n");
        AtomicInteger calls = new AtomicInteger();
        LlmClient broken = new LlmClient() {
            public String name() { return "openai-compatible"; }
            public String model() { return "kurum-ici-model"; }
            public LlmResponse complete(LlmRequest r) {
                calls.incrementAndGet();
                throw new IllegalStateException("LLM uç noktası 404 döndü: {\"error\":{\"code\":\"model_not_found\"}}");
            }
        };
        GlobalSeedService svc = new GlobalSeedService(raw, tmp.resolve("knowledge"), () -> broken, new PromptLibrary(), 2, () -> { });
        svc.runSeedBlocking();
        svc.runEnrichBlocking();
        assertEquals(1, calls.get(), "yapılandırma hatasında diğer gruplar denenmemeli");
        @SuppressWarnings("unchecked") List<String> errs = (List<String>) svc.status().get("errors");
        assertEquals(1, errs.size());
        assertTrue(errs.get(0).contains("kurum-ici-model") && errs.get(0).contains("Sistem parametreleri"));
    }

    @Test
    void mockLlmSkipsEnrichment() throws Exception {
        Path raw = rawWith("id,title,text,mitigation,tags,reference\n1,A,metin,,,\n");
        Path kdir = tmp.resolve("knowledge");
        GlobalSeedService svc = new GlobalSeedService(raw, kdir, com.bank.tm.core.llm.MockLlmClient::new, new PromptLibrary(), 2, () -> { });
        svc.runSeedBlocking();
        svc.runEnrichBlocking();
        assertFalse(Files.exists(kdir.resolve("global-enriched")));
    }

    @Test
    void brokenRawFileDoesNotStopOthers() throws Exception {
        Path raw = rawWith("yanlis,baslik\n1,2\n");
        GlobalSeedService svc = new GlobalSeedService(raw, tmp.resolve("k"), () -> fakeLlm(new AtomicInteger()), new PromptLibrary(), 2, () -> { });
        assertDoesNotThrow(svc::runSeedBlocking);
    }
}
