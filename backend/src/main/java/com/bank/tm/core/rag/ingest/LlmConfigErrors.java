package com.bank.tm.core.rag.ingest;

import com.bank.tm.core.llm.LlmClient;
import com.bank.tm.core.llm.LlmTask;
import com.bank.tm.core.settings.SwitchableLlmClient;

import java.util.regex.Pattern;

/**
 * Yapılandırma kaynaklı LLM hatalarını (model yok, yetki yok, hatalı istek: HTTP 400/401/403/404) ayırt eder.
 * Bu hatalar her grup için tekrarlanır; denemeye devam etmek yerine hemen durup ayarı düzeltmeyi söylemek gerekir.
 */
final class LlmConfigErrors {

    private static final Pattern HTTP = Pattern.compile("uç noktası (400|401|403|404) döndü");

    private LlmConfigErrors() {
    }

    static boolean isConfigError(Throwable e) {
        return e != null && e.getMessage() != null && HTTP.matcher(e.getMessage()).find();
    }

    /** Kullanıcıya gösterilecek, hangi ayarın düzeltileceğini söyleyen mesaj. */
    static String explain(LlmClient client, LlmTask task, String taskLabel, Throwable e) {
        LlmClient eff = client instanceof SwitchableLlmClient s ? s.forTask(task) : client;
        String model = eff == null ? "?" : eff.model();
        String detail = e.getMessage() == null ? "" : e.getMessage().replaceAll("\\s+", " ");
        if (detail.length() > 220) detail = detail.substring(0, 220) + "…";
        return "LLM ayarı hatalı olabilir: '" + taskLabel + "' görevi '" + model + "' modelini kullanıyor. "
                + "Sistem parametreleri > LLM bölümünde bu görev için geçerli bir model seçin. Ayrıntı: " + detail;
    }
}
