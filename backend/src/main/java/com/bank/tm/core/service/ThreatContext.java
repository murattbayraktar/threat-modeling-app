package com.bank.tm.core.service;

import com.bank.tm.core.domain.ModelVersion;
import com.bank.tm.core.domain.ReviewDocument;
import com.bank.tm.core.domain.RiskTraceStep;
import com.bank.tm.core.domain.ThreatRecord;
import com.bank.tm.core.model.Evidence;
import com.bank.tm.core.parsing.ParsedDocument;
import com.bank.tm.core.store.ReviewStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Tehdidin okuma anında türetilen bağlamı: hedef öğenin dokümandaki dayanağı ve risk skorunun kısa açıklaması.
 * Kalıcı alan eklemez; tehdidin üretildiği model sürümünden hesaplanır.
 */
public final class ThreatContext {

    /**
     * Hedef bileşen veya akışın dokümandaki alıntısı. Tehdidin kendisini kanıtlamaz; öğenin dokümanda geçtiğini
     * gösterir. documented=false: alıntı yok veya dokümanda bulunamadı (varsayım).
     */
    public record TargetEvidence(boolean documented, String document, String section, String quote) {
        static final TargetEvidence NONE = new TargetEvidence(false, null, null, null);
    }

    private static final Map<String, String> LEVELS =
            Map.of("LOW", "Düşük", "MEDIUM", "Orta", "HIGH", "Yüksek", "CRITICAL", "Kritik");

    private final List<ModelVersion> versions;
    private final List<ParsedDocument> documents;

    private ThreatContext(List<ModelVersion> versions, List<ParsedDocument> documents) {
        this.versions = versions;
        this.documents = documents;
    }

    public static ThreatContext load(ReviewStore store, String reviewId) {
        return new ThreatContext(store.listModelVersions(reviewId), store.listDocuments(reviewId).stream()
                .map(ReviewDocument::parsed).filter(p -> p != null).toList());
    }

    public TargetEvidence evidence(ThreatRecord t) {
        ModelVersion v = versions.stream().filter(m -> m.version() == t.modelVersion()).findFirst().orElse(null);
        if (v == null) return TargetEvidence.NONE;
        Evidence e = v.model().component(t.targetId()).map(c -> c.evidence())
                .or(() -> v.model().flow(t.targetId()).map(f -> f.evidence())).orElse(null);
        if (e == null || e.quote() == null || e.quote().isBlank()) return TargetEvidence.NONE;
        boolean found = v.issues().stream()
                .noneMatch(i -> "EVIDENCE_NOT_FOUND".equals(i.code()) && t.targetId().equals(i.elementId()));
        ParsedDocument doc = documents.stream().filter(d -> d.documentKey().equals(e.documentId())).findFirst().orElse(null);
        String section = doc == null ? e.section() : doc.sections().stream().filter(s -> s.id().equals(e.section()))
                .map(ParsedDocument.Section::heading).findFirst().orElse(e.section());
        return new TargetEvidence(found, doc == null ? e.documentId() : doc.fileName(), section, e.quote());
    }

    /** Ör. "Olasılık 4 × etki 5 = 20 (Kritik). Olasılık 3 → 4: İnternete açık hedeflerde olasılık en az 4." */
    public static String riskSummary(ThreatRecord t) {
        if (t.finalScore() == null) return null;
        StringBuilder sb = new StringBuilder("Olasılık " + t.finalLikelihood() + " × etki " + t.finalImpact() + " = "
                + t.finalScore() + " (" + LEVELS.getOrDefault(t.finalLevel(), String.valueOf(t.finalLevel())) + ").");
        if (t.expert().likelihood() != null || t.expert().impact() != null) {
            sb.append(" Uzman değeri");
            if (t.system() != null) {
                sb.append(" (sistem hesabı ").append(t.system().likelihood()).append(" × ").append(t.system().impact()).append(')');
            }
            if (t.expert().rationale() != null) sb.append(": ").append(t.expert().rationale());
            return sb.toString();
        }
        if (t.system() == null) return sb.toString();
        List<String> reasons = new ArrayList<>();
        for (RiskTraceStep s : t.system().trace()) {
            if (s.before() == s.after()) continue;
            reasons.add(("likelihood".equals(s.field()) ? "Olasılık " : "Etki ") + s.before() + " → " + s.after() + ": "
                    + s.description());
        }
        sb.append(reasons.isEmpty()
                ? " Başlangıç değeri değişmedi."
                : " " + String.join("; ", reasons) + ".");
        return sb.toString();
    }
}
