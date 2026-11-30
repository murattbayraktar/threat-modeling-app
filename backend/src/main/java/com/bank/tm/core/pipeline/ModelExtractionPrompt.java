package com.bank.tm.core.pipeline;

import com.bank.tm.core.llm.LlmRequest;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.llm.PromptLibrary;
import com.bank.tm.core.llm.SchemaRegistry;
import com.bank.tm.core.parsing.ParsedDocument;
import com.bank.tm.core.util.Json;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.List;
import java.util.Map;

/**
 * Model çıkarımı (MODEL_EXTRACTION) isteğini kurar. Hem akış adımı hem test ekranı (playground) aynı prompt'u
 * kullansın diye ayrı tutulur.
 */
public final class ModelExtractionPrompt {

    private ModelExtractionPrompt() {
    }

    /** İsteğe kaynak görsel eklendiğinde prompt'a eklenen talimat. */
    public static final String IMAGE_INSTRUCTION = "Kaynak görsel(ler) bu isteğe eklenmiştir. OCR metnini esas al; "
            + "görselleri özellikle tablo, yerleşim, bağlantı/ok yönü ve OCR belirsizliklerini doğrulamak "
            + "için kullan. Görselde olmayan bilgiyi çıkarma; belirsizliği eksik bilgi veya varsayım olarak belirt.";

    public record Built(LlmRequest request, boolean truncated) {
    }

    /**
     * @param intakeView   prompt'a giren başvuru bilgileri (düz metin olarak serileştirilir)
     * @param intakeForMock mock istemcisinin okuduğu ham başvuru cevapları
     */
    public static Built build(PromptLibrary prompts, String systemName, List<ParsedDocument> docs, Object intakeView,
                              Object intakeForMock, String analystNote, int maxChars, double temperature) {
        StringBuilder text = new StringBuilder();
        boolean truncated = false;
        for (ParsedDocument d : docs) {
            for (ParsedDocument.Section sec : d.sections()) {
                String block = "[" + d.documentKey() + "#" + sec.id() + "] " + sec.heading() + "\n" + sec.text() + "\n\n";
                if (text.length() + block.length() > maxChars) {
                    truncated = true;
                    break;
                }
                text.append(block);
            }
        }
        PromptLibrary.Prompt p = prompts.get("model-extraction.v1");
        ObjectNode input = Json.MAPPER.createObjectNode();
        input.put("systemName", systemName);
        input.set("documents", Json.toTree(docs));
        input.set("intake", Json.toTree(intakeForMock));
        String note = analystNote == null || analystNote.isBlank() ? "-" : analystNote;
        LlmRequest req = new LlmRequest(LlmTask.MODEL_EXTRACTION, p.version(), p.system(),
                p.renderUser(Map.of("systemName", systemName, "intake", Json.write(intakeView),
                        "analystNote", note, "documents", text.toString().strip())),
                "model_extraction", SchemaRegistry.load(SchemaRegistry.MODEL_EXTRACTION), temperature, null, input);
        return new Built(req, truncated);
    }
}
