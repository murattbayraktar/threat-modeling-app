package com.bank.tm.core;

import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmResponse;
import com.bank.tm.core.llm.MockLlmClient;
import com.bank.tm.core.llm.PromptLibrary;
import com.bank.tm.core.parsing.DocumentParsingService;
import com.bank.tm.core.rag.KnowledgeBase;
import com.bank.tm.core.rag.KnowledgeChunk;
import com.bank.tm.core.rag.ingest.BankReviewIngestService;
import com.bank.tm.core.rag.ingest.BankReviewIngestService.Job;
import com.bank.tm.core.rag.ingest.BankReviewIngestService.Rec;
import com.bank.tm.core.rag.ingest.BankReviewIngestService.Upload;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

class BankReviewIngestServiceTest {

    @TempDir
    Path tmp;

    private static final String DOC = "# Ödeme API incelemesi\n\n## Kimlik doğrulama\nServisler arası çağrılarda kimlik doğrulama yoktu; "
            + "saldırgan iç ağdan kimliğe bürünerek ödeme isteği gönderebilirdi. Karar: mTLS ile azaltma yapıldı.\n\n"
            + "## Loglama\nDenetim kayıtları değiştirilebilir durumdaydı ve işlemler inkar edilebilirdi; merkezi log sistemine alındı.\n";

    private static LlmClient fakeLlm(AtomicInteger calls) {
        return new LlmClient() {
            public String name() { return "fake"; }
            public String model() { return "fake"; }
            public LlmResponse complete(LlmRequest r) {
                calls.incrementAndGet();
                return new LlmResponse("{\"records\":[{\"title\":\"Servisler arası kimlik doğrulama eksik\",\"component\":\"Ödeme API\","
                        + "\"description\":\"İç ağdan kimliğe bürünme riski.\",\"stride\":[\"SPOOFING\"],\"risk\":\"HIGH\","
                        + "\"decision\":\"mTLS ile azaltma\",\"mitigation\":\"mTLS\",\"tags\":[\"mtls\"]}]}", "fake", 1);
            }
        };
    }

    private BankReviewIngestService svc(Supplier<LlmClient> llm, Runnable onChange) {
        return new BankReviewIngestService(tmp.resolve("knowledge"), DocumentParsingService.withDefaults(List.of()), llm,
                new PromptLibrary(), 2, onChange);
    }

    private Job await(BankReviewIngestService s, String id) throws Exception {
        for (int i = 0; i < 100; i++) {
            Job j = s.get(id);
            if (!BankReviewIngestService.PROCESSING.equals(j.status())) return j;
            Thread.sleep(50);
        }
        fail("işlem zaman aşımına uğradı");
        return null;
    }

    private Upload doc() { return new Upload("inceleme.md", "text/markdown", DOC.getBytes(StandardCharsets.UTF_8)); }

    @Test
    void uploadExtractApprovePublishAndRevoke() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        int[] changes = {0};
        BankReviewIngestService s = svc(() -> fakeLlm(calls), () -> changes[0]++);
        Job submitted = s.submit(List.of(doc()), "Ödeme Platformu", "2025-03-01", "ayse");
        Job ready = await(s, submitted.id());

        assertEquals(BankReviewIngestService.WAITING_USER, ready.status());
        assertTrue(ready.llmAssisted());
        assertEquals(1, ready.records().size());
        assertEquals("r1", ready.records().get(0).id());
        assertFalse(Files.exists(tmp.resolve("knowledge/bank")), "onaydan önce bilgi tabanına hiçbir şey yazılmamalı");

        Rec r = ready.records().get(0);
        Rec edited = new Rec(r.id(), true, r.title() + " (düzenlendi)", r.component(), r.description(), r.stride(), r.risk(), r.decision(), r.mitigation(), r.tags());
        Job published = s.approve(ready.id(), List.of(edited));
        assertEquals(BankReviewIngestService.PUBLISHED, published.status());
        assertEquals(1, published.published());
        assertEquals(1, changes[0]);
        assertFalse(Files.exists(tmp.resolve("knowledge/bank-uploads").resolve(ready.id())), "ham dosya onaydan sonra silinmeli");

        KnowledgeBase kb = new KnowledgeBase(List.of(tmp.resolve("knowledge/bank")));
        KnowledgeChunk c = kb.all().get(0);
        assertEquals(KnowledgeChunk.BANK, c.scope());
        assertEquals("PAST_REVIEW", c.source());
        assertTrue(c.title().endsWith("(düzenlendi)"));
        assertTrue(c.tags().contains("SPOOFING") && c.tags().contains("geçmiş-review"));
        assertTrue(c.reference().contains("Ödeme Platformu"));
        assertFalse(c.text().contains("# Ödeme API incelemesi"), "ham doküman metni JSONL'e yazılmamalı");

        Job revoked = s.revoke(ready.id());
        assertEquals(BankReviewIngestService.REVOKED, revoked.status());
        assertEquals(0, new KnowledgeBase(List.of(tmp.resolve("knowledge/bank"))).all().size());
    }

    @Test
    void publishedBankRecordIsRetrievableAndBoosted() throws Exception {
        BankReviewIngestService s = svc(() -> fakeLlm(new AtomicInteger()), () -> { });
        Job j = await(s, s.submit(List.of(doc()), "Ödeme Platformu", null, "u").id());
        s.approve(j.id(), null);
        KnowledgeBase kb = new KnowledgeBase(List.of(Fixtures.datasets().resolve("knowledge-base"), tmp.resolve("knowledge/bank")));
        var hits = new com.bank.tm.core.rag.Retriever(kb, null).search(new com.bank.tm.core.rag.Retriever.Query(
                "servisler arası kimlik doğrulama eksik mTLS", java.util.Set.of("SPOOFING"), null, 5, 0));
        assertFalse(hits.isEmpty());
        assertTrue(hits.stream().anyMatch(h -> h.chunk().isBank()), "banka kaydı arama sonucunda yer almalı");
        assertTrue(hits.get(0).chunk().isBank(), "eşleşen banka emsali en üstte olmalı");
    }

    @Test
    void duplicatePublishIsRejected() throws Exception {
        BankReviewIngestService s = svc(() -> fakeLlm(new AtomicInteger()), () -> { });
        Job a = await(s, s.submit(List.of(doc()), null, null, "u").id());
        s.approve(a.id(), null);
        Job b = await(s, s.submit(List.of(doc()), null, null, "u").id());
        assertThrows(IllegalArgumentException.class, () -> s.approve(b.id(), null), "aynı kayıtlar ikinci kez yayınlanmamalı");
    }

    @Test
    void mockLlmProducesUnselectedDraftsAndWarns() throws Exception {
        BankReviewIngestService s = svc(MockLlmClient::new, () -> { });
        Job j = await(s, s.submit(List.of(doc()), null, null, "u").id());
        assertEquals(BankReviewIngestService.WAITING_USER, j.status());
        assertFalse(j.llmAssisted());
        assertFalse(j.records().isEmpty());
        assertTrue(j.records().stream().noneMatch(Rec::selected), "taslak kayıtlar kullanıcı seçmeden yayınlanmamalı");
        assertTrue(j.warnings().stream().anyMatch(w -> w.contains("taslak")));
    }

    @Test
    void rejectDeletesUploadsAndStateSurvivesRestart() throws Exception {
        BankReviewIngestService s = svc(() -> fakeLlm(new AtomicInteger()), () -> { });
        Job j = await(s, s.submit(List.of(doc()), null, null, "u").id());
        s.reject(j.id());
        assertFalse(Files.exists(tmp.resolve("knowledge/bank-uploads").resolve(j.id())));
        BankReviewIngestService again = svc(() -> fakeLlm(new AtomicInteger()), () -> { });
        assertEquals(BankReviewIngestService.REJECTED, again.get(j.id()).status());
        assertThrows(IllegalStateException.class, () -> again.approve(j.id(), null));
    }

    @Test
    void emptyUploadIsRefused() {
        BankReviewIngestService s = svc(() -> fakeLlm(new AtomicInteger()), () -> { });
        assertThrows(IllegalArgumentException.class, () -> s.submit(List.of(), null, null, "u"));
    }
}
