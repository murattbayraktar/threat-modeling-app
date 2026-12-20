package com.bank.tm.core;

import com.bank.tm.core.domain.LlmMode;
import com.bank.tm.core.domain.Review;
import com.bank.tm.core.domain.ReviewStatus;
import com.bank.tm.core.domain.Stage;
import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmResponse;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.llm.MockLlmClient;
import com.bank.tm.core.service.TmCore;
import com.bank.tm.core.service.TmSettings;
import com.bank.tm.core.service.Views;
import com.bank.tm.core.store.InMemoryReviewStore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tehdit üretimi sürerken "Modele dön" denmesi: süren çalıştırmanın sonucu atılmalı. */
class BackToModelWhileRunningTest {

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    /** İlk tehdit üretim çağrısı, test bırakana kadar bekler. */
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void stop() {
        release.countDown();
        executor.shutdownNow();
    }

    private LlmClient slowThreatClient() {
        MockLlmClient mock = new MockLlmClient();
        AtomicBoolean first = new AtomicBoolean(true);
        return new LlmClient() {
            public String name() { return mock.name(); }
            public String model() { return mock.model(); }
            public LlmResponse complete(LlmRequest request) throws Exception {
                if (request.task() == LlmTask.THREAT_GENERATION && first.getAndSet(false)) {
                    started.countDown();
                    release.await(10, TimeUnit.SECONDS);
                }
                return mock.complete(request);
            }
        };
    }

    private TmCore core() throws Exception {
        return TmCore.create(new TmCore.Config(Fixtures.datasets(), Files.createTempDirectory("tm-uploads"),
                new InMemoryReviewStore(), slowThreatClient(), null, executor, TmSettings.defaults(), 2, List.of(),
                List.of(), List.of()));
    }

    private static void await(String what, BooleanSupplier condition) throws InterruptedException {
        for (int i = 0; i < 500; i++) {
            if (condition.getAsBoolean()) return;
            Thread.sleep(20);
        }
        throw new AssertionError("Zaman aşımı: " + what);
    }

    private static ReviewStatus status(TmCore core, String id) {
        return core.reviews.detail(id).review().status();
    }

    private static String step(TmCore core, String id, Stage stage) {
        return core.reviews.detail(id).steps().stream().filter(s -> s.stage().equals(stage.name())).findFirst()
                .orElseThrow().status();
    }

    private Review approvedAndGenerating(TmCore core) throws Exception {
        Review r = core.reviews.createFromSample("tedarikci-fatura-entegrasyonu", "analist", LlmMode.SERVER, null);
        await("model onayı", () -> status(core, r.id()) == ReviewStatus.WAITING_MODEL_APPROVAL);
        core.reviews.approveModel(r.id(), "analist");
        assertTrue(started.await(10, TimeUnit.SECONDS), "Tehdit üretimi başlamalı");
        return r;
    }

    @Test
    void modelIsEditableImmediatelyAndStaleOutputIsDiscarded() throws Exception {
        TmCore core = core();
        Review r = approvedAndGenerating(core);

        core.reviews.backToModel(r.id(), "analist");
        // LLM hâlâ sürüyor; analist beklemeden modeli düzenleyebilmeli
        assertEquals(ReviewStatus.WAITING_MODEL_APPROVAL, status(core, r.id()));
        assertTrue(core.reviews.model(r.id()).editable(), "Model hemen düzenlenebilir olmalı");

        release.countDown();
        await("akış durmalı", () -> !core.reviews.detail(r.id()).running());
        assertEquals(ReviewStatus.WAITING_MODEL_APPROVAL, status(core, r.id()));
        assertEquals("PENDING", step(core, r.id(), Stage.THREAT_GENERATION));
        assertTrue(core.reviews.llmCalls(r.id()).stream()
                .filter(c -> c.stage().equals(Stage.THREAT_GENERATION.name()))
                .allMatch(c -> c.status().equals("SUPERSEDED")), "Eski çağrı yeniden kullanılmamalı");
    }

    @Test
    void reapprovingWhileOldCallRunsGeneratesFromNewModel() throws Exception {
        TmCore core = core();
        Review r = approvedAndGenerating(core);

        core.reviews.backToModel(r.id(), "analist");
        core.reviews.approveModel(r.id(), "analist");
        release.countDown();

        await("uzman incelemesi", () -> status(core, r.id()) == ReviewStatus.IN_EXPERT_REVIEW);
        List<Views.LlmCallView> calls = core.reviews.llmCalls(r.id()).stream()
                .filter(c -> c.stage().equals(Stage.THREAT_GENERATION.name())).toList();
        assertTrue(calls.stream().anyMatch(c -> c.status().equals("COMPLETED")), "Yeni model için yeni çağrı yapılmalı");
        assertTrue(calls.stream().anyMatch(c -> c.status().equals("SUPERSEDED")));
        int version = core.reviews.detail(r.id()).modelVersion();
        assertEquals(2, version);
        assertTrue(core.reviews.threats(r.id()).stream().allMatch(t -> t.modelVersion() == version));
    }

    @Test
    void stopDiscardsRunningStepAndResumeContinues() throws Exception {
        TmCore core = core();
        Review r = approvedAndGenerating(core);

        core.reviews.stop(r.id(), "analist");
        assertTrue(core.reviews.detail(r.id()).stopped());
        release.countDown();
        await("akış durmalı", () -> !core.reviews.detail(r.id()).running());
        assertEquals("PENDING", step(core, r.id(), Stage.THREAT_GENERATION), "Süren adımın sonucu atılmalı");

        core.reviews.resume(r.id(), "analist");
        assertTrue(!core.reviews.detail(r.id()).stopped());
        await("uzman incelemesi", () -> status(core, r.id()) == ReviewStatus.IN_EXPERT_REVIEW);
        assertTrue(core.reviews.detail(r.id()).llmCallCount() > 0);
    }

    @Test
    void restartResetsFromParsing() throws Exception {
        TmCore core = core();
        Review r = approvedAndGenerating(core);
        release.countDown();
        await("uzman incelemesi", () -> status(core, r.id()) == ReviewStatus.IN_EXPERT_REVIEW);

        core.reviews.restart(r.id(), "analist");
        await("model onayı", () -> status(core, r.id()) == ReviewStatus.WAITING_MODEL_APPROVAL);
        assertEquals("PENDING", step(core, r.id(), Stage.THREAT_GENERATION));
        assertEquals(0, core.reviews.detail(r.id()).threats());
    }
}
