package com.bank.tm.core.rag.ingest;

import com.bank.tm.core.util.Text;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** LLM olmadan çalışan basit anahtar kelime tabanlı STRIDE etiketleyici (normalize aşamasında eksik etiketleri doldurur). */
final class StrideHeuristics {

    private static final Map<String, String[]> RULES = new LinkedHashMap<>();

    static {
        RULES.put("SPOOFING", new String[]{"spoof", "impersonat", "credential", "phishing", "authenticat", "kimlik doğrulama", "taklit", "valid account", "session hijack"});
        RULES.put("TAMPERING", new String[]{"tamper", "injection", "modify", "manipulat", "integrity", "poison", "değiştir", "enjeksiyon", "bütünlük"});
        RULES.put("REPUDIATION", new String[]{"repudiat", "audit log", "logging", "non-repudiation", "inkar", "denetim kaydı", "log tamper", "indicator removal"});
        RULES.put("INFORMATION_DISCLOSURE", new String[]{"disclos", "leak", "exposure", "exfiltrat", "sensitive", "confidential", "sızıntı", "ifşa", "gizlilik", "eavesdrop", "sniff"});
        RULES.put("DENIAL_OF_SERVICE", new String[]{"denial of service", "dos ", "ddos", "exhaust", "resource consumption", "flood", "availability", "hizmet aksatma", "erişilebilirlik"});
        RULES.put("ELEVATION_OF_PRIVILEGE", new String[]{"privilege", "escalat", "authorization", "access control", "yetki", "yetkisiz", "broken access", "admin"});
    }

    private StrideHeuristics() {
    }

    static Set<String> tagsFor(String text) {
        String t = Text.fold(text == null ? "" : text) + " ";
        Set<String> out = new LinkedHashSet<>();
        RULES.forEach((cat, words) -> {
            for (String w : words) {
                if (t.contains(Text.fold(w))) {
                    out.add(cat);
                    break;
                }
            }
        });
        return out;
    }
}
