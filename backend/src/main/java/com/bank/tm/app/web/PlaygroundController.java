package com.bank.tm.app.web;

import com.bank.tm.core.domain.LlmMode;
import com.bank.tm.core.llm.LlmGateway;
import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.PromptLibrary;
import com.bank.tm.core.parsing.ParsedDocument;
import com.bank.tm.core.pipeline.ModelExtractionPrompt;
import com.bank.tm.core.service.TmCore;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Test ekranı: tek bir belgeyi inceleme kaydı açmadan adım adım çalıştırır.
 * 1) /parse: metin çıkarma (istemci OCR metni varsa o kullanılır), 2) /extract: model çıkarımı (LLM).
 * Hiçbir şey kalıcı olarak kaydedilmez.
 */
@RestController
@RequestMapping("/api/playground")
public class PlaygroundController {

    public record ExtractRequest(String systemName, List<ParsedDocument> documents, List<String> sourceImages) {
    }

    private static final int MAX_SOURCE_IMAGES = 4;
    private static final int MAX_IMAGE_DATA_URL_LENGTH = 2_000_000;

    private final TmCore core;
    private final PromptLibrary prompts = new PromptLibrary();

    public PlaygroundController(TmCore core) {
        this.core = core;
    }

    @PostMapping(value = "/parse", consumes = "multipart/form-data")
    public Map<String, Object> parse(@RequestParam("file") MultipartFile file,
                                     @RequestParam(value = "clientText", required = false) String clientText,
                                     @RequestParam(value = "clientMethod", required = false) String clientMethod)
            throws IOException {
        boolean hasClient = clientText != null && !clientText.isBlank();
        String name = file.getOriginalFilename() == null ? "belge" : file.getOriginalFilename();
        long t0 = System.currentTimeMillis();
        ParsedDocument parsed = core.parsingService().parse("D1", name, file.getContentType(), file.getBytes(),
                hasClient ? clientText : null, hasClient ? clientMethod : null);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("parsed", parsed);
        out.put("charCount", parsed.charCount());
        out.put("ocrSupplied", hasClient);
        out.put("durationMs", System.currentTimeMillis() - t0);
        return out;
    }

    @PostMapping("/extract")
    public Map<String, Object> extract(@RequestBody ExtractRequest body) {
        List<ParsedDocument> docs = body.documents() == null ? List.of() : body.documents().stream()
                .filter(p -> p != null && p.sections() != null && !p.sections().isEmpty()).toList();
        if (docs.isEmpty()) throw new IllegalArgumentException("LLM'e gönderilecek metin yok.");
        String systemName = body.systemName() == null || body.systemName().isBlank() ? "Test sistemi" : body.systemName();
        ModelExtractionPrompt.Built built = ModelExtractionPrompt.build(prompts, systemName, docs, Map.of(), Map.of(),
                "", core.settings().maxChars(LlmMode.SERVER), core.settings().temperature());
        LlmRequest req = built.request();
        List<String> images = body.sourceImages() == null ? List.of() : body.sourceImages();
        if (images.size() > MAX_SOURCE_IMAGES) {
            throw new IllegalArgumentException("En fazla " + MAX_SOURCE_IMAGES + " görsel gönderilebilir.");
        }
        for (String image : images) {
            if (image == null || image.length() > MAX_IMAGE_DATA_URL_LENGTH
                    || !image.matches("data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/]+={0,2}")) {
                throw new IllegalArgumentException("Görsel verisi geçersiz veya izin verilen boyutu aşıyor.");
            }
        }
        if (!images.isEmpty()) {
            if (!core.llm.supportsImages(req)) {
                throw new IllegalArgumentException("Seçili LLM istemcisi görsel göndermeyi desteklemiyor.");
            }
            req = req.withImages(images, "Kaynak görsel(ler) bu isteğe eklenmiştir. OCR metnini esas al; "
                    + "görselleri özellikle tablo, yerleşim, bağlantı/ok yönü ve OCR belirsizliklerini doğrulamak "
                    + "için kullan. Görselde olmayan bilgiyi çıkarma; belirsizliği eksik bilgi veya varsayım olarak belirt.");
        }
        LlmGateway.AdHocResult r = core.llm.completeAdHoc(req);
        JsonNode json = r.json();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("systemPrompt", req.systemPrompt());
        out.put("userPrompt", req.userPrompt());
        out.put("rawOutput", r.rawOutput());
        out.put("json", json);
        out.put("valid", r.valid());
        out.put("errors", r.errors());
        out.put("model", r.model());
        out.put("client", r.client());
        out.put("attempts", r.attempts());
        out.put("durationMs", r.durationMs());
        out.put("truncated", built.truncated());
        out.put("imageCount", images.size());
        return out;
    }
}
