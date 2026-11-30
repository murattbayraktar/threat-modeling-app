package com.bank.tm.core.ingestion;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Geçmiş review dosyasının üst verisi (yükleme sihirbazı adım 2 ve 3).
 * Alanlar boş olabilir; {@link #withDefaults} ile toplu varsayılan değerlerle birleştirilir, {@link #problems()}
 * birleştirilmiş kaydın zorunlu alanlarını denetler.
 *
 * @param ragAllowed  Review RAG ve few-shot örneği olarak kullanılabilir mi (boşsa güvenli varsayılan: hayır)
 * @param evalHoldout Değerlendirme setinde mi. Evet ise hiçbir zaman RAG'e girmez, ragAllowed ne yazılırsa yazılsın
 *                    geçersiz sayılır.
 */
public record ReviewMetadata(
        String projectCode,
        String projectName,
        String reviewDate,
        String projectType,
        String analyst,
        String dataClassification,
        String outcome,
        Boolean ragAllowed,
        Boolean evalHoldout) {

    public static ReviewMetadata empty() {
        return new ReviewMetadata(null, null, null, null, null, null, null, null, null);
    }

    /** Boş alanları verilen varsayılanlardan doldurur. */
    public ReviewMetadata withDefaults(ReviewMetadata d) {
        if (d == null) return this;
        return new ReviewMetadata(
                firstNonBlank(projectCode, d.projectCode), firstNonBlank(projectName, d.projectName),
                firstNonBlank(reviewDate, d.reviewDate), firstNonBlank(projectType, d.projectType),
                firstNonBlank(analyst, d.analyst), firstNonBlank(dataClassification, d.dataClassification),
                firstNonBlank(outcome, d.outcome), ragAllowed != null ? ragAllowed : d.ragAllowed,
                evalHoldout != null ? evalHoldout : d.evalHoldout);
    }

    /** Boşlukları temizler, bayrakları kesinleştirir; evalHoldout ise ragAllowed false olur. */
    public ReviewMetadata normalized() {
        boolean holdout = Boolean.TRUE.equals(evalHoldout);
        boolean rag = !holdout && Boolean.TRUE.equals(ragAllowed);
        return new ReviewMetadata(clean(projectCode), clean(projectName), clean(reviewDate), clean(projectType),
                clean(analyst), clean(dataClassification), clean(outcome), rag, holdout);
    }

    public boolean ragEffective() {
        return Boolean.TRUE.equals(ragAllowed) && !Boolean.TRUE.equals(evalHoldout);
    }

    public boolean holdout() {
        return Boolean.TRUE.equals(evalHoldout);
    }

    /** Zorunlu alan ve biçim hataları (Türkçe, kullanıcıya gösterilir). Boş liste: geçerli. */
    public List<String> problems() {
        List<String> p = new ArrayList<>();
        if (blank(projectCode)) p.add("proje kodu");
        else if (projectCode.strip().length() > 100) p.add("proje kodu (en çok 100 karakter)");
        if (blank(projectName)) p.add("proje adı");
        else if (projectName.strip().length() > 300) p.add("proje adı (en çok 300 karakter)");
        if (blank(projectType)) p.add("proje türü");
        if (blank(dataClassification)) p.add("veri sınıfı");
        if (!blank(reviewDate)) {
            try {
                if (LocalDate.parse(reviewDate.strip()).isAfter(LocalDate.now().plusDays(1))) {
                    p.add("review tarihi (gelecekte olamaz)");
                }
            } catch (DateTimeException e) {
                p.add("review tarihi (YYYY-AA-GG biçiminde olmalı)");
            }
        }
        return p;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String clean(String s) {
        return blank(s) ? null : s.strip();
    }

    private static String firstNonBlank(String a, String b) {
        return blank(a) ? b : a;
    }
}
