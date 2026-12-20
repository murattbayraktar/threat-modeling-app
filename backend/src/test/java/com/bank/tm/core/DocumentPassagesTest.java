package com.bank.tm.core;

import com.bank.tm.core.domain.LlmMode;
import com.bank.tm.core.domain.Review;
import com.bank.tm.core.domain.ReviewStatus;
import com.bank.tm.core.rag.DocumentSearch;
import com.bank.tm.core.service.TmCore;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Model öğesi başına dokümandan getirilen bölümler: yalnızca gösterim, akışı etkilemez. */
class DocumentPassagesTest {

    @Test
    void returnsPassagesPerModelElementWithoutChangingTheFlow() {
        TmCore core = Fixtures.core();
        Review r = core.reviews.createFromSample("tedarikci-fatura-entegrasyonu", "analist", LlmMode.SERVER, null);
        assertEquals(ReviewStatus.WAITING_MODEL_APPROVAL, core.reviews.detail(r.id()).review().status());

        Map<String, List<DocumentSearch.Passage>> p = core.reviews.documentPassages(r.id());
        var model = core.reviews.model(r.id()).current().model();
        assertEquals(model.components().size() + model.dataFlows().size(), p.size(), "Her öğe için bir kayıt dönmeli");
        assertTrue(p.values().stream().anyMatch(l -> !l.isEmpty()), "En az bir öğe için bölüm bulunmalı");
        p.values().forEach(l -> {
            assertTrue(l.size() <= DocumentSearch.PER_ELEMENT);
            l.forEach(x -> assertTrue(x.score() > 0 && x.text().length() <= 610));
        });
        // LLM çağrısı veya ara çıktı eklenmedi; akış hâlâ model onayında
        assertEquals(ReviewStatus.WAITING_MODEL_APPROVAL, core.reviews.detail(r.id()).review().status());
    }
}
