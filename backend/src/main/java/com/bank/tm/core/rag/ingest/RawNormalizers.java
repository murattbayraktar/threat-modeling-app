package com.bank.tm.core.rag.ingest;

import com.bank.tm.core.rag.KnowledgeChunk;
import com.bank.tm.core.util.Json;
import com.bank.tm.core.util.Text;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Ham global dosyaları (csv / jsonl / stix) {@link KnowledgeChunk} listesine çevirir. Tags boşsa STRIDE etiketleri
 * kural tabanlı doldurulur; kalan zenginleştirme {@link ChunkEnricher}'a bırakılır.
 */
final class RawNormalizers {

    /** sources.json içindeki tek kaynak tanımı. */
    record Spec(String file, String format, String source, String idPrefix, String reference) {
    }

    private static final Pattern MD_LINK = Pattern.compile("\\[([^\\]]+)]\\([^)]*\\)");
    private static final Pattern CITATION = Pattern.compile("\\(Citation:[^)]*\\)");
    private static final int MAX_TEXT = 700;

    private RawNormalizers() {
    }

    static List<KnowledgeChunk> normalize(Path raw, Spec spec) {
        String format = spec.format() == null ? "" : spec.format().toLowerCase();
        List<KnowledgeChunk> out = switch (format) {
            case "csv" -> csv(raw, spec);
            case "jsonl" -> jsonl(raw, spec);
            case "stix" -> stix(raw, spec);
            default -> throw new IllegalArgumentException("Desteklenmeyen format: " + spec.format() + " (csv|jsonl|stix)");
        };
        return out.stream().map(c -> c.withHash(JsonlFiles.contentHash(c))).toList();
    }

    private static String read(Path p) {
        try {
            return Files.readString(p, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static KnowledgeChunk build(Spec spec, String id, String title, String text, String mitigation,
                                        Set<String> tags, String reference) {
        Set<String> t = new LinkedHashSet<>(tags);
        if (t.stream().noneMatch(RawNormalizers::isStride)) t.addAll(StrideHeuristics.tagsFor(title + " " + text));
        String ref = reference == null || reference.isBlank() ? spec.reference() : reference;
        return new KnowledgeChunk(prefix(spec) + id, spec.source(), title, text, mitigation, List.copyOf(t), ref,
                KnowledgeChunk.GLOBAL, null, null);
    }

    private static String prefix(Spec s) { return s.idPrefix() == null ? "" : s.idPrefix(); }

    private static boolean isStride(String tag) {
        return Set.of("SPOOFING", "TAMPERING", "REPUDIATION", "INFORMATION_DISCLOSURE", "DENIAL_OF_SERVICE",
                "ELEVATION_OF_PRIVILEGE").contains(tag);
    }

    /** Sütunlar: id, title, text, mitigation, tags (; ile ayrılmış), reference. Başlık satırı zorunlu. */
    private static List<KnowledgeChunk> csv(Path raw, Spec spec) {
        List<List<String>> rows = Csv.parse(read(raw));
        if (rows.isEmpty()) return List.of();
        List<String> header = rows.get(0).stream().map(h -> h.strip().toLowerCase()).toList();
        for (String required : List.of("id", "title", "text")) {
            if (!header.contains(required)) throw new IllegalArgumentException(raw.getFileName() + ": '" + required + "' sütunu yok");
        }
        List<KnowledgeChunk> out = new ArrayList<>();
        for (List<String> r : rows.subList(1, rows.size())) {
            String id = cell(r, header, "id");
            if (id.isBlank()) continue;
            Set<String> tags = new LinkedHashSet<>();
            for (String t : cell(r, header, "tags").split(";")) if (!t.isBlank()) tags.add(t.strip());
            out.add(build(spec, id, cell(r, header, "title"), Text.squash(cell(r, header, "text")),
                    Text.squash(cell(r, header, "mitigation")), tags, cell(r, header, "reference")));
        }
        return out;
    }

    private static String cell(List<String> row, List<String> header, String name) {
        int i = header.indexOf(name);
        return i < 0 || i >= row.size() ? "" : row.get(i).strip();
    }

    /** Zaten KnowledgeChunk şeklindeki satırlar; id öneki ve eksik STRIDE etiketleri uygulanır, kaynak adı spec'ten gelir. */
    private static List<KnowledgeChunk> jsonl(Path raw, Spec spec) {
        List<KnowledgeChunk> out = new ArrayList<>();
        for (String line : read(raw).split("\n")) {
            if (line.isBlank()) continue;
            KnowledgeChunk c = Json.read(line, KnowledgeChunk.class);
            if (c.id() == null) continue;
            out.add(build(spec, c.id(), c.title(), c.text(), c.mitigation(), new LinkedHashSet<>(c.tags()), c.reference()));
        }
        return out;
    }

    /** MITRE ATT&CK STIX 2.x paketi: attack-pattern nesneleri (revoked/deprecated hariç). */
    private static List<KnowledgeChunk> stix(Path raw, Spec spec) {
        JsonNode bundle = Json.tree(read(raw));
        List<KnowledgeChunk> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode o : bundle.path("objects")) {
            if (!"attack-pattern".equals(o.path("type").asText())) continue;
            if (o.path("revoked").asBoolean(false) || o.path("x_mitre_deprecated").asBoolean(false)) continue;
            String extId = null, url = null;
            for (JsonNode ref : o.path("external_references")) {
                if ("mitre-attack".equals(ref.path("source_name").asText())) {
                    extId = ref.path("external_id").asText(null);
                    url = ref.path("url").asText(null);
                    break;
                }
            }
            if (extId == null || !seen.add(extId)) continue;
            String desc = CITATION.matcher(MD_LINK.matcher(o.path("description").asText("")).replaceAll("$1")).replaceAll("");
            desc = Text.truncate(Text.squash(desc), MAX_TEXT);
            Set<String> tags = new LinkedHashSet<>();
            for (JsonNode k : o.path("kill_chain_phases")) tags.add(k.path("phase_name").asText().toLowerCase());
            for (JsonNode p : o.path("x_mitre_platforms")) tags.add(p.asText().toLowerCase());
            out.add(build(spec, extId, extId + " " + o.path("name").asText(), desc, "", tags, url));
        }
        return out;
    }

}
