package com.bank.tm.core.pipeline;

import com.bank.tm.core.domain.PipelineStep;
import com.bank.tm.core.domain.Review;
import com.bank.tm.core.domain.ReviewStatus;
import com.bank.tm.core.domain.Stage;
import com.bank.tm.core.domain.StepStatus;
import com.bank.tm.core.llm.LlmGateway;
import com.bank.tm.core.store.ReviewStore;
import com.bank.tm.core.util.Clock;

import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Akışın orkestratörü. Adımları sırayla çalıştırır; kullanıcı onayı veya tarayıcı LLM çıktısı beklenen adımda
 * durur. Tetiklendiğinde (onay, LLM sonucu, yeniden dene) ilk tamamlanmamış adımdan devam eder.
 * Aynı inceleme için aynı anda tek çalıştırma olur. Bir adım sürerken akış geriye sarılırsa (modele dönüş),
 * o adımın sonucu atılır.
 */
public class PipelineOrchestrator {

    private static final Logger LOG = Logger.getLogger(PipelineOrchestrator.class.getName());

    private final ReviewStore store;
    private final Map<Stage, StageHandler> handlers = new EnumMap<>(Stage.class);
    private final Executor executor;
    private final LlmGateway gateway;
    private final Map<String, RunState> states = new ConcurrentHashMap<>();

    private static final class RunState {
        final AtomicBoolean running = new AtomicBoolean(false);
        final AtomicBoolean requested = new AtomicBoolean(false);
        /** Her geriye sarmada artar; RunState kilidi altında okunur ve yazılır. */
        long resets;
        Stage lastResetFrom;
        /** Kullanıcı akışı durdurdu; yeni bir tetikleme (devam et / baştan çalıştır) gelene kadar adım başlatılmaz. */
        volatile boolean stopped;
    }

    private RunState state(String reviewId) {
        return states.computeIfAbsent(reviewId, k -> new RunState());
    }

    public PipelineOrchestrator(ReviewStore store, List<StageHandler> stageHandlers, Executor executor,
                                LlmGateway gateway) {
        this.store = store;
        this.executor = executor;
        this.gateway = gateway;
        stageHandlers.forEach(h -> handlers.put(h.stage(), h));
        for (Stage s : Stage.values()) {
            if (!handlers.containsKey(s)) throw new IllegalStateException("Adım için handler yok: " + s);
        }
    }

    public void initialize(String reviewId) {
        for (Stage s : Stage.values()) store.upsertStep(PipelineStep.pending(reviewId, s));
    }

    /** Akışı (arka planda) ilerletir. */
    public void trigger(String reviewId) {
        RunState st = state(reviewId);
        st.stopped = false;
        st.requested.set(true);
        if (st.running.compareAndSet(false, true)) {
            executor.execute(() -> loop(reviewId, st));
        }
    }

    /**
     * Akışı durdurur. Adım senkron çalıştığı için o an süren adım bitince sonucu atılır ve adım bekliyor durumuna döner.
     * Bekleyen tarayıcı LLM çağrıları da geçersiz kılınır.
     */
    public void cancel(String reviewId) {
        RunState st = state(reviewId);
        st.stopped = true;
        st.requested.set(false);
        if (!st.running.get()) {
            Stage current = store.listSteps(reviewId).stream().filter(s -> s.status() != StepStatus.DONE)
                    .map(PipelineStep::stage).findFirst().orElse(null);
            if (current != null) gateway.supersedeFrom(reviewId, current);
        }
    }

    public boolean isStopped(String reviewId) {
        RunState st = states.get(reviewId);
        return st != null && st.stopped;
    }

    public boolean isRunning(String reviewId) {
        RunState st = states.get(reviewId);
        return st != null && st.running.get();
    }

    /** Belirtilen adım ve sonrasını sıfırlar (ara çıktılar ve LLM çağrıları geçersiz olur). */
    public void resetFrom(String reviewId, Stage from) {
        RunState st = state(reviewId);
        synchronized (st) {
            st.resets++;
            st.lastResetFrom = from;
            invalidateFrom(reviewId, from);
        }
    }

    /** Analist adımını akışı beklemeden "onay bekliyor" yapar (arkada eski bir adım hâlâ sürüyor olabilir). */
    public void awaitAnalyst(String reviewId, Stage stage, String message) {
        setStep(reviewId, stage, StepStatus.WAITING_USER, message, Map.of(), null);
    }

    /** Analistin onayladığı adımı akışı beklemeden tamamlanmış yapar. */
    public void completeAnalystStep(String reviewId, Stage stage, String message, Map<String, Object> metrics) {
        setStep(reviewId, stage, StepStatus.DONE, message, metrics, Clock.now());
    }

    private void setStep(String reviewId, Stage stage, StepStatus status, String message, Map<String, Object> metrics,
                         Instant finishedAt) {
        synchronized (state(reviewId)) {
            Instant started = store.listSteps(reviewId).stream().filter(s -> s.stage() == stage)
                    .map(PipelineStep::startedAt).filter(Objects::nonNull).findFirst().orElseGet(Clock::now);
            store.upsertStep(new PipelineStep(reviewId, stage, status, message, metrics, started, finishedAt));
            refreshStatus(reviewId);
        }
    }

    private void invalidateFrom(String reviewId, Stage from) {
        for (PipelineStep s : store.listSteps(reviewId)) {
            if (s.stage().isAfterOrEqual(from)) store.upsertStep(PipelineStep.pending(reviewId, s.stage()));
        }
        store.deleteArtifactsFrom(reviewId, from);
        gateway.supersedeFrom(reviewId, from);
        if (Stage.EXPERT_REVIEW.isAfterOrEqual(from)) {
            store.findReview(reviewId).ifPresent(r -> store.updateReview(r.withExpertReviewCompleted(false, Clock.now())));
        }
        if (!from.isAfterOrEqual(Stage.RISK_ASSESSMENT)) store.replaceThreats(reviewId, List.of());
        refreshStatus(reviewId);
    }

    private void loop(String reviewId, RunState st) {
        try {
            while (st.requested.getAndSet(false)) runOnce(reviewId, st);
        } catch (RuntimeException e) {
            LOG.log(Level.SEVERE, "Akış hatası: " + reviewId, e);
        } finally {
            st.running.set(false);
            if (st.requested.get()) trigger(reviewId);
        }
    }

    private void runOnce(String reviewId, RunState st) {
        while (true) {
            Review review;
            PipelineStep step;
            Instant started;
            long resets;
            synchronized (st) {
                resets = st.resets;
                review = store.findReview(reviewId).orElseThrow();
                step = store.listSteps(reviewId).stream().filter(s -> s.status() != StepStatus.DONE)
                        .findFirst().orElse(null);
                if (step == null) {
                    refreshStatus(reviewId);
                    return;
                }
                if (st.stopped) return;
                started = step.startedAt() != null ? step.startedAt() : Clock.now();
                if (step.stage().actor() != Stage.Actor.ANALYST) {
                    store.upsertStep(new PipelineStep(reviewId, step.stage(), StepStatus.RUNNING, "Çalışıyor…",
                            step.metrics(), started, null));
                    refreshStatus(reviewId);
                }
            }
            StageResult result = null;
            Exception failure = null;
            try {
                result = handlers.get(step.stage()).run(review);
            } catch (Exception e) {
                failure = e;
            }
            synchronized (st) {
                if (st.resets != resets) {
                    // Adım sürerken akış geriye sarıldı: bu arada yazdıkları geçersiz, güncel durumdan devam et
                    invalidateFrom(reviewId, st.lastResetFrom);
                    continue;
                }
                if (st.stopped) {
                    // Durdurulduysa süren adımın sonucu atılır; adım yeniden başlatılabilir kalır
                    store.upsertStep(PipelineStep.pending(reviewId, step.stage()));
                    gateway.supersedeFrom(reviewId, step.stage());
                    refreshStatus(reviewId);
                    return;
                }
                if (failure != null) {
                    LOG.log(Level.WARNING, "Adım başarısız: " + step.stage() + " / " + reviewId, failure);
                    store.upsertStep(new PipelineStep(reviewId, step.stage(), StepStatus.FAILED,
                            failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage(),
                            step.metrics(), started, Clock.now()));
                    refreshStatus(reviewId);
                    return;
                }
                switch (result.outcome()) {
                    case DONE -> store.upsertStep(new PipelineStep(reviewId, step.stage(), StepStatus.DONE,
                            result.message(), result.metrics(), started, Clock.now()));
                    case WAIT_USER -> store.upsertStep(new PipelineStep(reviewId, step.stage(), StepStatus.WAITING_USER,
                            result.message(), result.metrics(), started, null));
                    case WAIT_LLM -> store.upsertStep(new PipelineStep(reviewId, step.stage(), StepStatus.WAITING_LLM,
                            result.message(), result.metrics(), started, null));
                }
                refreshStatus(reviewId);
                if (result.outcome() != StageResult.Outcome.DONE) return;
            }
        }
    }

    public void refreshStatus(String reviewId) {
        Review r = store.findReview(reviewId).orElse(null);
        if (r == null) return;
        List<PipelineStep> steps = store.listSteps(reviewId);
        PipelineStep current = steps.stream().filter(s -> s.status() != StepStatus.DONE).findFirst().orElse(null);
        ReviewStatus status;
        Stage stage;
        if (current == null) {
            status = ReviewStatus.COMPLETED;
            stage = Stage.REPORT;
        } else {
            stage = current.stage();
            status = switch (current.status()) {
                case FAILED -> ReviewStatus.FAILED;
                case WAITING_LLM -> ReviewStatus.WAITING_LLM;
                case WAITING_USER -> stage == Stage.MODEL_REVIEW ? ReviewStatus.WAITING_MODEL_APPROVAL
                        : ReviewStatus.IN_EXPERT_REVIEW;
                default -> ReviewStatus.IN_PROGRESS;
            };
        }
        if (r.status() != status || r.currentStage() != stage) store.updateReview(r.withState(status, stage, Clock.now()));
    }
}
