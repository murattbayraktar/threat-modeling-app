package com.bank.tm.core;

import com.bank.tm.core.domain.LlmMode;
import com.bank.tm.core.domain.Review;
import com.bank.tm.core.domain.Stage;
import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmHttpException;
import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmResponse;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.llm.MockLlmClient;
import com.bank.tm.core.pipeline.SourceImages;
import com.bank.tm.core.service.ReviewService;
import com.bank.tm.core.service.TmCore;
import com.bank.tm.core.settings.SwitchableLlmClient;
import com.bank.tm.core.settings.SystemSettings;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SourceImagesPipelineTest {

    private static final byte[] JPEG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0x00, 0x01};

    /** Mock çıktı üretir; model çıkarımında kaç görsel aldığını kaydeder. */
    private static final class VisionClient implements LlmClient {
        final MockLlmClient mock = new MockLlmClient();
        final List<Integer> imageCounts = new ArrayList<>();
        final int rejectImagesWith;

        VisionClient(int rejectImagesWith) { this.rejectImagesWith = rejectImagesWith; }

        public String name() { return "vision-test"; }

        public String model() { return "vision-test"; }

        public boolean supportsImages() { return true; }

        public LlmResponse complete(LlmRequest request) {
            if (request.task() == LlmTask.MODEL_EXTRACTION) {
                imageCounts.add(request.imageDataUrls().size());
                if (rejectImagesWith > 0 && !request.imageDataUrls().isEmpty()) {
                    throw new LlmHttpException(rejectImagesWith, "reddedildi");
                }
            }
            return mock.complete(request);
        }
    }

    private static TmCore core(LlmClient client, boolean enabled, int max) {
        TmCore core = Fixtures.core();
        SystemSettings d = core.systemSettings.current();
        SystemSettings.Extraction x = d.extraction();
        core.systemSettings.update(new SystemSettings(d.llm(), d.embedding(), d.browserLlm(),
                new SystemSettings.Extraction(x.browserPdfText(), x.ocrMode(), x.ocrLanguages(), "", "", "", enabled, max),
                d.pipeline()), "admin");
        // Ayar kaydı istemcileri yeniden kurduğu için test istemcisi sonradan takılır
        ((SwitchableLlmClient) core.llm.serverClient()).replace(client, Map.of());
        core.llm.setMaxAttempts(1);
        return core;
    }

    private static Review create(TmCore core, LlmMode mode, int imageCount) {
        List<SourceImages.Image> images = new ArrayList<>();
        for (int i = 1; i <= imageCount; i++) images.add(new SourceImages.Image(0, i, JPEG));
        byte[] md = "# Mimari\nMobil uygulama API gateway üzerinden müşteri veritabanına bağlanır."
                .getBytes(StandardCharsets.UTF_8);
        return core.reviews.create(new ReviewService.CreateReview("Görsel testi", null, null, null, null, "analist", mode,
                        Map.of()), List.of(new ReviewService.UploadedFile("tasarim.md", "text/markdown", md, null, null)),
                "analist", null, new SourceImages(images, 3));
    }

    private static String message(TmCore core, Review r) {
        return core.reviews.detail(r.id()).steps().stream()
                .filter(s -> String.valueOf(s).contains(Stage.MODEL_EXTRACTION.name())).findFirst().orElseThrow().toString();
    }

    @Test
    void imagesAreSentButNotPersistedInLlmCalls() {
        VisionClient client = new VisionClient(0);
        TmCore core = core(client, true, 4);
        Review r = create(core, LlmMode.SERVER, 2);

        assertEquals(List.of(2), client.imageCounts);
        assertTrue(core.store.listLlmCalls(r.id()).stream().allMatch(c -> c.request().imageDataUrls().isEmpty()));
        assertTrue(message(core, r).contains("2 görsel gönderildi (3 sayfa"), message(core, r));
    }

    @Test
    void rejectedImagesFallBackToTextWithoutConsumingAttempts() {
        VisionClient client = new VisionClient(400);
        TmCore core = core(client, true, 4);
        Review r = create(core, LlmMode.SERVER, 2);

        // Deneme hakkı 1 olsa da metinle yeniden denenir
        assertEquals(List.of(2, 0), client.imageCounts);
        assertTrue(message(core, r).contains("model görseli reddetti"), message(core, r));
        assertTrue(core.reviews.model(r.id()).editable());
    }

    @Test
    void serverErrorDoesNotDropImages() {
        VisionClient client = new VisionClient(500);
        create(core(client, true, 4), LlmMode.SERVER, 1);

        assertEquals(List.of(1), client.imageCounts);
    }

    @Test
    void disabledSettingIgnoresImages() {
        VisionClient client = new VisionClient(0);
        TmCore core = core(client, false, 4);
        Review r = create(core, LlmMode.SERVER, 2);

        assertEquals(List.of(0), client.imageCounts);
        assertTrue(!message(core, r).contains("görsel"), message(core, r));
    }

    @Test
    void providerWithoutImageSupportUsesTextOnly() {
        TmCore core = core(new MockLlmClient(), true, 4);
        Review r = create(core, LlmMode.SERVER, 1);

        assertTrue(message(core, r).contains("görsel desteklemiyor"), message(core, r));
    }

    @Test
    void limitIsEnforcedOnServer() {
        TmCore core = core(new VisionClient(0), true, 1);

        assertThrows(IllegalArgumentException.class, () -> create(core, LlmMode.SERVER, 2));
        assertTrue(core.reviews.list().isEmpty());
    }
}
