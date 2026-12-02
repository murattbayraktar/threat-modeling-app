package com.bank.tm.core.rules;

import com.bank.tm.core.model.Stride;
import com.bank.tm.core.service.ConflictException;
import com.bank.tm.core.service.NotFoundException;
import com.bank.tm.core.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Kural ve metodoloji kayıtlarının ekrandan eklenmesi, güncellenmesi, silinmesi ve toplu yüklenmesi.
 * Her kayıt yazılmadan önce sözlüğe ({@link RuleCatalog}) göre doğrulanır; dosya sürümü "+rN" ile artırılır,
 * böylece raporlardaki sürüm bilgisi hangi kurallarla hesaplandığını gösterir.
 */
public class RuleAdminService {

    public enum Kind {
        THREAT(RuleRepository.THREATS), RISK(RuleRepository.RISKS);

        private final String file;

        Kind(String file) {
            this.file = file;
        }
    }

    public enum Mode {
        /** Dosyadaki kayıtlar eklenir veya güncellenir; diğerlerine dokunulmaz. */
        MERGE,
        /** Dosyada sayfası bulunan kural listesi dosyadaki haliyle değiştirilir; dosyada olmayan kayıtlar silinir. */
        REPLACE
    }

    public record Row(int number, ObjectNode record) {
    }

    /** Toplu yükleme içeriği; dosyada bulunmayan sayfa null'dır. */
    public record ImportData(List<Row> threats, List<Row> risks, List<Row> levels, List<Row> stride, List<RowError> errors) {
    }

    public record RowError(String sheet, Integer row, String message) {
    }

    public record Section(String name, List<String> added, List<String> updated, List<String> deleted, int unchanged) {
        boolean changed() {
            return !added.isEmpty() || !updated.isEmpty() || !deleted.isEmpty();
        }
    }

    public record ImportResult(boolean applied, List<Section> sections, List<RowError> errors) {
    }

    /** Okunurken hata almış satır: hatası zaten raporlandı; yalnızca kimliği "dosyada var" sayılır. */
    public static final String INVALID = "_invalid";

    public static final String SHEET_THREATS = "Aday tehdit kuralları";
    public static final String SHEET_RISKS = "Risk kuralları";
    public static final String SHEET_LEVELS = "Risk seviyeleri";
    public static final String SHEET_STRIDE = "STRIDE varsayılanları";

    private static final Pattern ID = Pattern.compile("[A-Za-z0-9_.-]{1,40}");
    private static final Pattern VERSION = Pattern.compile("(.*)\\+r(\\d{1,9})");
    private static final List<String> LEVEL_ORDER = List.of("LOW", "MEDIUM", "HIGH", "CRITICAL");
    private static final int MAX_TEXT = 2000;

    private final RuleRepository repo;
    private final RuleCatalog catalog;
    private final ConditionText conditions;

    public RuleAdminService(RuleRepository repo, RuleCatalog catalog) {
        this.repo = repo;
        this.catalog = catalog;
        this.conditions = new ConditionText(catalog);
    }

    public synchronized void create(Kind kind, JsonNode input, String user) {
        ObjectNode rule = normalize(kind, input);
        ObjectNode doc = repo.document(kind.file);
        ArrayNode rules = rules(doc);
        String id = rule.get("id").asText();
        if (indexOf(rules, id) >= 0) throw new ConflictException("Bu ID ile bir kural zaten var: " + id);
        rules.add(rule);
        save(Map.of(kind.file, doc), user);
    }

    public synchronized void update(Kind kind, String id, JsonNode input, String user) {
        ObjectNode copy = input.deepCopy();
        copy.put("id", id);
        ObjectNode rule = normalize(kind, copy);
        ObjectNode doc = repo.document(kind.file);
        ArrayNode rules = rules(doc);
        rules.set(require(rules, id), rule);
        save(Map.of(kind.file, doc), user);
    }

    public synchronized void delete(Kind kind, String id, String user) {
        ObjectNode doc = repo.document(kind.file);
        ArrayNode rules = rules(doc);
        rules.remove(require(rules, id));
        save(Map.of(kind.file, doc), user);
    }

    /** Gövde: {"levels":[{"id","min","max"}], "strideDefaults":{"SPOOFING":{"likelihood","impact"}}, "description"} */
    public synchronized void updateMethodology(JsonNode input, String user) {
        ObjectNode doc = repo.document(RuleRepository.METHODOLOGY);
        if (input.hasNonNull("description")) doc.put("description", text(input, "description", "Açıklama", false));
        if (input.has("levels")) input.get("levels").forEach(l -> applyLevel(doc, l));
        if (input.has("strideDefaults")) {
            input.get("strideDefaults").properties().forEach(e -> applyStride(doc, e.getKey(), e.getValue()));
        }
        checkLevels(doc);
        save(Map.of(RuleRepository.METHODOLOGY, doc), user);
    }

    public synchronized void reset(String file, String user) {
        repo.reset(file, user);
    }

    /** Toplu yükleme. apply=false yalnızca önizleme döner. Tek bir hata varsa hiçbir şey uygulanmaz. */
    public synchronized ImportResult importData(ImportData data, Mode mode, boolean apply, String user) {
        List<RowError> errors = new ArrayList<>(data.errors());
        List<Section> sections = new ArrayList<>();
        Map<String, ObjectNode> changes = new LinkedHashMap<>();
        if (data.threats() != null) merge(Kind.THREAT, SHEET_THREATS, data.threats(), mode, errors, sections, changes);
        if (data.risks() != null) merge(Kind.RISK, SHEET_RISKS, data.risks(), mode, errors, sections, changes);
        if (data.levels() != null || data.stride() != null) mergeMethodology(data, errors, sections, changes);
        if (sections.isEmpty() && errors.isEmpty()) {
            errors.add(new RowError("-", null, "Dosyada tanınan bir sayfa yok. Beklenen sayfalar: " + SHEET_THREATS + ", "
                    + SHEET_RISKS + ", " + SHEET_LEVELS + ", " + SHEET_STRIDE));
        }
        boolean applied = apply && errors.isEmpty() && !changes.isEmpty();
        if (applied) save(changes, user);
        return new ImportResult(applied, sections, errors);
    }

    private void merge(Kind kind, String sheet, List<Row> rows, Mode mode, List<RowError> errors, List<Section> sections,
                       Map<String, ObjectNode> changes) {
        if (rows.isEmpty() && mode == Mode.REPLACE) {
            errors.add(new RowError(sheet, null, "Sayfa boş. 'Listeyi değiştir' modunda bu, tüm kayıtları siler; işlem yapılmadı."));
            return;
        }
        ObjectNode doc = repo.document(kind.file);
        Map<String, JsonNode> current = new LinkedHashMap<>();
        rules(doc).forEach(r -> current.put(r.path("id").asText(), r));
        Map<String, JsonNode> result = new LinkedHashMap<>(current);
        Set<String> seen = new LinkedHashSet<>();
        List<String> added = new ArrayList<>(), updated = new ArrayList<>(), deleted = new ArrayList<>();
        int unchanged = 0;
        for (Row row : rows) {
            if (row.record().path(INVALID).asBoolean()) {
                seen.add(row.record().path("id").asText().strip());
                continue;
            }
            ObjectNode rule;
            try {
                rule = normalize(kind, row.record());
            } catch (IllegalArgumentException e) {
                errors.add(new RowError(sheet, row.number(), e.getMessage()));
                // Hatalı satır "dosyada yok" sayılıp silinecekler listesine girmesin
                seen.add(row.record().path("id").asText().strip());
                continue;
            }
            String id = rule.get("id").asText();
            if (!seen.add(id)) {
                errors.add(new RowError(sheet, row.number(), "Kural ID dosyada tekrar ediyor: " + id));
                continue;
            }
            JsonNode old = current.get(id);
            if (old == null) {
                added.add(id);
                result.put(id, rule);
            } else if (same(old, rule)) {
                unchanged++;
            } else {
                updated.add(id);
                result.put(id, rule);
            }
        }
        if (mode == Mode.REPLACE) {
            current.keySet().stream().filter(id -> !seen.contains(id)).forEach(id -> {
                deleted.add(id);
                result.remove(id);
            });
        }
        Section section = new Section(sheet, added, updated, deleted, unchanged);
        sections.add(section);
        if (section.changed()) {
            doc.putArray("rules").addAll(result.values());
            changes.put(kind.file, doc);
        }
    }

    private void mergeMethodology(ImportData data, List<RowError> errors, List<Section> sections,
                                  Map<String, ObjectNode> changes) {
        ObjectNode doc = repo.document(RuleRepository.METHODOLOGY);
        boolean changed = false;
        if (data.levels() != null) {
            List<String> updated = new ArrayList<>();
            int unchanged = 0;
            for (Row row : data.levels()) {
                String before = doc.toString();
                try {
                    applyLevel(doc, row.record());
                } catch (IllegalArgumentException e) {
                    errors.add(new RowError(SHEET_LEVELS, row.number(), e.getMessage()));
                    continue;
                }
                if (before.equals(doc.toString())) unchanged++;
                else updated.add(row.record().path("id").asText());
            }
            sections.add(new Section(SHEET_LEVELS, List.of(), updated, List.of(), unchanged));
            changed = !updated.isEmpty();
        }
        if (data.stride() != null) {
            List<String> updated = new ArrayList<>();
            int unchanged = 0;
            for (Row row : data.stride()) {
                String before = doc.toString();
                String stride = row.record().path("stride").asText();
                try {
                    applyStride(doc, stride, row.record());
                } catch (IllegalArgumentException e) {
                    errors.add(new RowError(SHEET_STRIDE, row.number(), e.getMessage()));
                    continue;
                }
                if (before.equals(doc.toString())) unchanged++;
                else updated.add(stride);
            }
            sections.add(new Section(SHEET_STRIDE, List.of(), updated, List.of(), unchanged));
            changed |= !updated.isEmpty();
        }
        try {
            checkLevels(doc);
        } catch (IllegalArgumentException e) {
            errors.add(new RowError(SHEET_LEVELS, null, e.getMessage()));
            return;
        }
        if (changed) changes.put(RuleRepository.METHODOLOGY, doc);
    }

    private boolean same(JsonNode old, ObjectNode next) {
        ObjectNode a = old.deepCopy();
        ObjectNode b = next.deepCopy();
        if (!a.has("enabled")) a.put("enabled", true);
        JsonNode whenA = a.remove("when");
        JsonNode whenB = b.remove("when");
        return a.equals(b) && conditions.same(whenA, whenB);
    }

    /** Girdiyi doğrular ve dosyadaki alan sırasıyla temiz bir kayıt üretir. */
    ObjectNode normalize(Kind kind, JsonNode in) {
        String id = text(in, "id", "Kural ID", true);
        if (!ID.matcher(id).matches()) {
            throw new IllegalArgumentException("Kural ID en fazla 40 karakter olmalı; harf, rakam, '-', '_' ve '.' içerebilir: " + id);
        }
        ObjectNode out = Json.MAPPER.createObjectNode();
        out.put("id", id);
        RuleCatalog.Scope scope;
        if (kind == Kind.THREAT) {
            out.put("enabled", in.path("enabled").asBoolean(true));
            String appliesTo = text(in, "appliesTo", "Uygulandığı", true);
            if (!appliesTo.equals("COMPONENT") && !appliesTo.equals("DATA_FLOW")) {
                throw new IllegalArgumentException("Uygulandığı alanı bileşen veya veri akışı olmalı");
            }
            scope = RuleCatalog.Scope.valueOf(appliesTo);
            out.put("appliesTo", appliesTo);
            out.put("stride", stride(text(in, "stride", "STRIDE kategorisi", true)).name());
            out.put("title", text(in, "title", "Başlık", true));
            out.put("titleTemplate", catalog.templateFromText(text(in, "titleTemplate", "Tehdit başlığı", true), scope));
            out.put("descriptionTemplate", catalog.templateFromText(text(in, "descriptionTemplate", "Tehdit açıklaması", false), scope));
            out.put("defaultLikelihood", number(in, "defaultLikelihood", "Olasılık", 1, 5));
            out.put("defaultImpact", number(in, "defaultImpact", "Etki", 1, 5));
            out.put("ragQuery", text(in, "ragQuery", "Bilgi tabanı arama ifadesi", false));
            ArrayNode tags = out.putArray("tags");
            Set<String> unique = new LinkedHashSet<>();
            in.path("tags").forEach(t -> {
                if (!t.asText().isBlank()) unique.add(t.asText().strip());
            });
            unique.forEach(tags::add);
        } else {
            scope = RuleCatalog.Scope.RISK;
            out.put("order", number(in, "order", "Sıra", 0, 100_000));
            out.put("enabled", in.path("enabled").asBoolean(true));
            out.put("description", text(in, "description", "Açıklama", true));
            out.put("rationale", text(in, "rationale", "Gerekçe", false));
        }
        JsonNode when = in.get("when");
        if (when != null && !when.isNull()) out.set("when", condition(when, scope, 0));
        if (kind == Kind.RISK) {
            ObjectNode then = Json.MAPPER.createObjectNode();
            adjustment(then, in.path("then"), "likelihood", "Olasılık");
            adjustment(then, in.path("then"), "impact", "Etki");
            if (then.isEmpty()) throw new IllegalArgumentException("Kural olasılık veya etkiden en az birini ayarlamalı");
            out.set("then", then);
        }
        return out;
    }

    private void adjustment(ObjectNode then, JsonNode in, String field, String label) {
        JsonNode a = in.get(field);
        if (a == null || a.isNull()) return;
        String op = a.path("op").asText();
        ObjectNode n = then.putObject(field);
        n.put("op", op);
        switch (op) {
            case "set", "min", "max" -> n.put("value", number(a, "value", label + " değeri", 1, 5));
            case "add" -> n.put("value", number(a, "value", label + " değeri", -4, 4));
            default -> throw new IllegalArgumentException(label + " işlemi geçersiz: " + op);
        }
    }

    private ObjectNode condition(JsonNode n, RuleCatalog.Scope scope, int depth) {
        if (depth > 12) throw new IllegalArgumentException("Koşul çok fazla iç içe");
        ObjectNode out = Json.MAPPER.createObjectNode();
        if (n.has("all") || n.has("any")) {
            String kind = n.has("all") ? "all" : "any";
            if (!n.get(kind).isArray() || n.get(kind).isEmpty()) throw new IllegalArgumentException("Boş koşul grubu olamaz");
            ArrayNode arr = out.putArray(kind);
            n.get(kind).forEach(c -> arr.add(condition(c, scope, depth + 1)));
            return out;
        }
        if (n.has("not")) {
            out.set("not", condition(n.get("not"), scope, depth + 1));
            return out;
        }
        String key = n.path("fact").asText("");
        if (key.isBlank()) throw new IllegalArgumentException("Koşulda alan seçilmemiş");
        RuleCatalog.Field f = catalog.field(key);
        if (f == null) throw new IllegalArgumentException("Bilinmeyen koşul alanı: " + key);
        if (!f.scopes().contains(scope)) {
            throw new IllegalArgumentException("'" + f.label() + "' alanı bu kural türünde kullanılamaz");
        }
        String opName = n.path("op").asText("eq");
        RuleCatalog.Op op = catalog.operator(opName);
        if (op == null || !op.types().contains(f.type())) {
            throw new IllegalArgumentException("'" + f.label() + "' için geçersiz karşılaştırma: " + (op == null ? opName : op.label()));
        }
        out.put("fact", key);
        out.put("op", opName);
        if ("NONE".equals(op.arity())) return out;
        JsonNode v = n.get("value");
        if (v == null || v.isNull() || (v.isTextual() && v.asText().isBlank()) || (v.isArray() && v.isEmpty())) {
            throw new IllegalArgumentException("'" + f.label() + " " + op.label() + "' için değer gerekli");
        }
        if ("MANY".equals(op.arity())) {
            ArrayNode arr = out.putArray("value");
            if (v.isArray()) v.forEach(x -> arr.add(value(f, x)));
            else arr.add(value(f, v));
        } else {
            if (v.isArray()) throw new IllegalArgumentException("'" + f.label() + " " + op.label() + "' tek değer alır");
            JsonNode single = value(f, v);
            if ("matches".equals(opName)) {
                try {
                    Pattern.compile(single.asText());
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException("Geçersiz desen (regex): " + single.asText());
                }
            }
            out.set("value", single);
        }
        return out;
    }

    private JsonNode value(RuleCatalog.Field f, JsonNode v) {
        var nodes = Json.MAPPER.getNodeFactory();
        String s = v.asText();
        if (f.type() == RuleCatalog.FieldType.BOOL) {
            if (!s.equals("true") && !s.equals("false")) throw new IllegalArgumentException("'" + f.label() + "' evet veya hayır olmalı");
            return nodes.booleanNode(Boolean.parseBoolean(s));
        }
        if (f.type() == RuleCatalog.FieldType.NUMBER) {
            if (!s.strip().matches("-?\\d{1,9}")) throw new IllegalArgumentException("'" + f.label() + "' tam sayı olmalı");
            return nodes.numberNode(Integer.parseInt(s.strip()));
        }
        if (f.options() != null && f.options().stream().noneMatch(o -> o.value().equals(s))) {
            throw new IllegalArgumentException("'" + f.label() + "' için geçersiz değer: " + s);
        }
        if (s.length() > MAX_TEXT) throw new IllegalArgumentException("Koşul değeri çok uzun");
        return nodes.textNode(s);
    }

    private void applyLevel(ObjectNode doc, JsonNode in) {
        String id = in.path("id").asText();
        for (JsonNode l : doc.path("levels")) {
            if (l.path("id").asText().equals(id)) {
                ((ObjectNode) l).put("min", number(in, "min", "En düşük skor", 1, 25));
                ((ObjectNode) l).put("max", number(in, "max", "En yüksek skor", 1, 25));
                return;
            }
        }
        throw new IllegalArgumentException("Bilinmeyen risk seviyesi: " + id);
    }

    private void applyStride(ObjectNode doc, String stride, JsonNode in) {
        String key = stride(stride).name();
        ObjectNode n = ((ObjectNode) doc.get("strideDefaults")).putObject(key);
        n.put("likelihood", number(in, "likelihood", "Olasılık", 1, 5));
        n.put("impact", number(in, "impact", "Etki", 1, 5));
    }

    /** Seviyeler Düşük → Kritik sırasıyla, boşluksuz ve çakışmasız biçimde 1–25 aralığını kaplamalıdır. */
    private static void checkLevels(JsonNode doc) {
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        doc.path("levels").forEach(l -> byId.put(l.path("id").asText(), l));
        int expected = 1;
        for (String id : LEVEL_ORDER) {
            JsonNode l = byId.get(id);
            if (l == null) throw new IllegalArgumentException("Risk seviyesi eksik: " + id);
            int min = l.path("min").asInt(), max = l.path("max").asInt();
            String label = l.path("label").asText(id);
            if (min != expected) throw new IllegalArgumentException(label + " seviyesi " + expected + " skorundan başlamalı (boşluk veya çakışma var)");
            if (max < min) throw new IllegalArgumentException(label + " seviyesinde en yüksek skor en düşükten küçük olamaz");
            expected = max + 1;
        }
        if (expected != 26) throw new IllegalArgumentException("Kritik seviyesi 25 skorunda bitmeli");
    }

    private void save(Map<String, ObjectNode> changes, String user) {
        changes.values().forEach(doc -> {
            String version = doc.path("version").asText("v");
            Matcher m = VERSION.matcher(version);
            doc.put("version", m.matches() ? m.group(1) + "+r" + (Long.parseLong(m.group(2)) + 1) : version + "+r1");
        });
        repo.save(changes, user);
    }

    private static Stride stride(String value) {
        try {
            return Stride.valueOf(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Geçersiz STRIDE kategorisi: " + value);
        }
    }

    private static ArrayNode rules(ObjectNode doc) {
        if (doc.get("rules") instanceof ArrayNode a) return a;
        return doc.putArray("rules");
    }

    private static int indexOf(ArrayNode rules, String id) {
        for (int i = 0; i < rules.size(); i++) if (rules.get(i).path("id").asText().equals(id)) return i;
        return -1;
    }

    private static int require(ArrayNode rules, String id) {
        int i = indexOf(rules, id);
        if (i < 0) throw new NotFoundException("Kural bulunamadı: " + id);
        return i;
    }

    private static String text(JsonNode n, String field, String label, boolean required) {
        String v = n.path(field).isValueNode() && !n.path(field).isNull() ? n.path(field).asText().strip() : "";
        if (required && v.isEmpty()) throw new IllegalArgumentException(label + " alanı zorunlu");
        if (v.length() > MAX_TEXT) throw new IllegalArgumentException(label + " en fazla " + MAX_TEXT + " karakter olabilir");
        return v;
    }

    private static int number(JsonNode n, String field, String label, int min, int max) {
        String v = n.path(field).asText("").strip();
        if (!v.matches("-?\\d{1,9}") || Integer.parseInt(v) < min || Integer.parseInt(v) > max) {
            throw new IllegalArgumentException(label + " " + min + "–" + max + " aralığında tam sayı olmalı");
        }
        return Integer.parseInt(v);
    }
}
