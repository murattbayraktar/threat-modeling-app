package com.bank.tm.core.rag;

import com.bank.tm.core.model.Component;
import com.bank.tm.core.model.DataFlow;
import com.bank.tm.core.model.AuthMethod;
import com.bank.tm.core.model.SystemModel;
import com.bank.tm.core.parsing.ParsedDocument;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Bir incelemenin kendi dokümanlarında (bölüm bölüm) model öğesi başına ilgili bölümleri arar. Yalnızca bilgi
 * göstermek içindir: sonuç LLM'e verilmez, ara çıktı olarak saklanmaz; her çağrıda hesaplanır. Arama BM25'tir.
 */
public final class DocumentSearch {

    public static final int PER_ELEMENT = 3;
    private static final int MAX_QUERY = 600;
    private static final int MAX_TEXT = 600;

    private DocumentSearch() {
    }

    public record Passage(String documentKey, String fileName, String sectionId, String heading, String text, double score) {
    }

    /** Öğe kimliği (bileşen veya akış) → en ilgili doküman bölümleri; bölüm bulunamayan öğe listede boş döner. */
    public static Map<String, List<Passage>> search(List<ParsedDocument> docs, SystemModel model) {
        List<KnowledgeChunk> chunks = new ArrayList<>();
        Map<String, Passage> byId = new LinkedHashMap<>();
        for (ParsedDocument d : docs) {
            for (ParsedDocument.Section s : d.sections()) {
                if (s.text() == null || s.text().isBlank()) continue;
                String id = d.documentKey() + "#" + s.id();
                chunks.add(new KnowledgeChunk(id, d.documentKey(), s.heading() == null ? "" : s.heading(), s.text(), "", List.of(), ""));
                byId.put(id, new Passage(d.documentKey(), d.fileName(), s.id(), s.heading(), s.text().strip(), 0));
            }
        }
        Map<String, List<Passage>> out = new LinkedHashMap<>();
        if (chunks.isEmpty()) {
            model.components().forEach(c -> out.put(c.id(), List.of()));
            model.dataFlows().forEach(f -> out.put(f.id(), List.of()));
            return out;
        }
        Bm25Index index = new Bm25Index(chunks);
        for (Component c : model.components()) out.put(c.id(), top(index, byId, componentQuery(c)));
        for (DataFlow f : model.dataFlows()) out.put(f.id(), top(index, byId, flowQuery(model, f)));
        return out;
    }

    private static List<Passage> top(Bm25Index index, Map<String, Passage> byId, String query) {
        double[] s = index.scores(query);
        List<Integer> order = new ArrayList<>();
        for (int i = 0; i < s.length; i++) if (s[i] > 0) order.add(i);
        order.sort((a, b) -> Double.compare(s[b], s[a]));
        List<Passage> out = new ArrayList<>();
        for (int i : order.subList(0, Math.min(PER_ELEMENT, order.size()))) {
            Passage p = byId.get(index.docs().get(i).id());
            out.add(new Passage(p.documentKey(), p.fileName(), p.sectionId(), p.heading(), snippet(p.text(), query), Math.round(s[i] * 1000) / 1000.0));
        }
        return out;
    }

    static String componentQuery(Component c) {
        List<String> parts = new ArrayList<>();
        parts.add(c.name());
        parts.add(c.type().name().toLowerCase().replace('_', ' '));
        parts.add(c.technology());
        parts.add(c.description());
        if (Boolean.TRUE.equals(c.internetFacing())) parts.add("internete açık");
        if (c.authentication() != AuthMethod.NONE && c.authentication() != AuthMethod.UNKNOWN) parts.add(c.authentication().name());
        return join(parts);
    }

    static String flowQuery(SystemModel model, DataFlow f) {
        List<String> parts = new ArrayList<>();
        parts.add(model.elementName(f.source()));
        parts.add(model.elementName(f.target()));
        parts.add(f.protocol());
        f.dataClasses().forEach(d -> parts.add(d.name()));
        parts.add(f.description());
        if (Boolean.FALSE.equals(f.encrypted())) parts.add("şifrelenmemiş trafik");
        if (f.authentication() == AuthMethod.NONE) parts.add("kimlik doğrulaması olmayan çağrı");
        return join(parts);
    }

    private static String join(List<String> parts) {
        String q = parts.stream().filter(p -> p != null && !p.isBlank()).collect(Collectors.joining(" "));
        return q.length() > MAX_QUERY ? q.substring(0, MAX_QUERY) : q;
    }

    /**
     * Uzun bölümde sorguyla en çok örtüşen satırı ve çevresini alır (en çok MAX_TEXT karakter); böylece görünen
     * metin bölümün başı değil, eşleşen yerdir.
     */
    static String snippet(String text, String query) {
        if (text.length() <= MAX_TEXT) return text;
        java.util.Set<String> q = new java.util.HashSet<>(Tokenizer.tokens(query));
        String[] lines = text.split("\\R");
        int best = 0, bestScore = -1;
        for (int i = 0; i < lines.length; i++) {
            int sc = 0;
            for (String t : Tokenizer.tokens(lines[i])) if (q.contains(t)) sc++;
            if (sc > bestScore) { bestScore = sc; best = i; }
        }
        int from = best, to = best;
        int len = lines[best].length();
        while (len < MAX_TEXT && (from > 0 || to < lines.length - 1)) {
            if (to < lines.length - 1 && len + lines[to + 1].length() + 1 <= MAX_TEXT) { to++; len += lines[to].length() + 1; }
            else if (from > 0 && len + lines[from - 1].length() + 1 <= MAX_TEXT) { from--; len += lines[from].length() + 1; }
            else break;
        }
        String out = String.join("\n", java.util.Arrays.copyOfRange(lines, from, to + 1)).strip();
        if (out.length() > MAX_TEXT) out = out.substring(0, MAX_TEXT);
        return (from > 0 ? "… " : "") + out + (to < lines.length - 1 || out.length() < text.strip().length() ? " …" : "");
    }
}
