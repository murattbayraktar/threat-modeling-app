package com.bank.tm.core.rag;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Bilgi tabanındaki tek kayıt (*.jsonl satırı).
 * scope: GLOBAL (açık kaynak) | BANK (bankaya özel). Eski satırlarda yoksa GLOBAL sayılır.
 * contentHash: içerik değişimini yakalamak için (zenginleştirmeyi idempotent yapar). enrichedAt: ISO zaman; boşsa zenginleştirilmemiş.
 */
public record KnowledgeChunk(String id, String source, String title, String text, String mitigation,
                             List<String> tags, String reference, String scope, String contentHash, String enrichedAt) {

    public static final String GLOBAL = "GLOBAL";
    public static final String BANK = "BANK";

    @JsonCreator
    public KnowledgeChunk(@JsonProperty("id") String id, @JsonProperty("source") String source,
                          @JsonProperty("title") String title, @JsonProperty("text") String text,
                          @JsonProperty("mitigation") String mitigation, @JsonProperty("tags") List<String> tags,
                          @JsonProperty("reference") String reference, @JsonProperty("scope") String scope,
                          @JsonProperty("contentHash") String contentHash, @JsonProperty("enrichedAt") String enrichedAt) {
        this.id = id;
        this.source = source;
        this.title = title;
        this.text = text;
        this.mitigation = mitigation == null ? "" : mitigation;
        this.tags = tags == null ? List.of() : List.copyOf(tags);
        this.reference = reference;
        this.scope = scope == null || scope.isBlank() ? GLOBAL : scope;
        this.contentHash = contentHash;
        this.enrichedAt = enrichedAt;
    }

    /** Eski 7 alanlı kullanım (testler, el yazımı kayıtlar). */
    public KnowledgeChunk(String id, String source, String title, String text, String mitigation, List<String> tags,
                          String reference) {
        this(id, source, title, text, mitigation, tags, reference, GLOBAL, null, null);
    }

    public boolean isBank() { return BANK.equals(scope); }

    public KnowledgeChunk withEnrichment(String newMitigation, List<String> newTags, String at) {
        return new KnowledgeChunk(id, source, title, text, newMitigation, newTags, reference, scope, contentHash, at);
    }

    public KnowledgeChunk withHash(String hash) {
        return new KnowledgeChunk(id, source, title, text, mitigation, tags, reference, scope, hash, enrichedAt);
    }

    public String searchableText() {
        return title + " " + text + " " + mitigation + " " + String.join(" ", tags);
    }
}
