package com.bank.tm.core.rules;

import com.bank.tm.core.model.Stride;
import com.bank.tm.core.risk.JsonRiskRule;
import com.bank.tm.core.risk.RiskEffect;
import com.bank.tm.core.risk.RiskMethodology;
import com.bank.tm.core.risk.RiskRule;
import com.bank.tm.core.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Kural dosyalarını (datasets/rules; ekrandan değiştirilmişse kalıcı veri dizinindeki kopyayı) yükler ve doğrular. Dosyalar değiştirildiğinde {@link #reload()} ile uygulama
 * yeniden başlatılmadan güncellenir. Hatalı bir dosya yüklenmez; önceki geçerli kurallar kullanılmaya devam eder.
 */
public class RuleRepository {

    public static final String THREATS = "threat-rules.json";
    public static final String RISKS = "risk-rules.json";
    public static final String METHODOLOGY = "risk-methodology.json";

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final Path rulesDir;
    private final Path overrideDir;
    private final ConditionParser parser;
    private final ConditionEvaluator evaluator;

    private volatile Snapshot snapshot;

    private record Snapshot(String threatRulesVersion, List<ThreatRule> threatRules, String riskRulesVersion,
                            List<RiskRule> riskRules, RiskMethodology methodology) {
    }

    public RuleRepository(Path rulesDir, OperatorRegistry operators) {
        this(rulesDir, null, operators);
    }

    /** overrideDir: ekrandan yapılan değişikliklerin yazıldığı kalıcı dizin; buradaki dosya varsayılanın yerine geçer. */
    public RuleRepository(Path rulesDir, Path overrideDir, OperatorRegistry operators) {
        this.rulesDir = rulesDir;
        this.overrideDir = overrideDir;
        this.parser = new ConditionParser(operators);
        this.evaluator = new ConditionEvaluator(operators);
        reload();
    }

    public synchronized void reload() {
        snapshot = build(document(THREATS), document(RISKS), document(METHODOLOGY));
    }

    /** Dosyanın geçerli hali: ekrandan değiştirildiyse kalıcı dizindeki, aksi halde varsayılan. */
    public synchronized ObjectNode document(String name) {
        Path file = customized(name) ? overrideDir.resolve(name) : rulesDir.resolve(name);
        try {
            if (Json.MAPPER.readTree(Files.readString(file)) instanceof ObjectNode o) return o;
            throw new IllegalStateException("Kural dosyası bir nesne içermeli: " + file);
        } catch (IOException e) {
            throw new IllegalStateException("Kural dosyaları okunamadı: " + file + " – " + e.getMessage(), e);
        }
    }

    public boolean customized(String name) {
        return overrideDir != null && Files.exists(overrideDir.resolve(name));
    }

    /**
     * Verilen dosyaları kalıcı dizine yazar. Önce tamamı doğrulanır; hata varsa hiçbir dosya değişmez.
     * Yazılmadan önceki halleri {@code history/} altında saklanır.
     */
    public synchronized void save(Map<String, ObjectNode> changes, String user) {
        requireWritable();
        Snapshot next = build(changes.getOrDefault(THREATS, document(THREATS)),
                changes.getOrDefault(RISKS, document(RISKS)),
                changes.getOrDefault(METHODOLOGY, document(METHODOLOGY)));
        try {
            Files.createDirectories(overrideDir);
            for (var c : changes.entrySet()) {
                backup(c.getKey(), user, "kaydet");
                Path tmp = overrideDir.resolve(c.getKey() + ".tmp");
                Files.writeString(tmp, Json.pretty(c.getValue()));
                Files.move(tmp, overrideDir.resolve(c.getKey()), StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Kurallar kaydedilemedi: " + e.getMessage(), e);
        }
        snapshot = next;
    }

    /** Ekrandan yapılan değişiklikleri kaldırıp uygulamayla gelen varsayılan dosyaya döner. */
    public synchronized void reset(String name, String user) {
        requireWritable();
        if (!customized(name)) return;
        try {
            backup(name, user, "varsayilana-don");
            Files.delete(overrideDir.resolve(name));
        } catch (IOException e) {
            throw new IllegalStateException("Varsayılana dönülemedi: " + e.getMessage(), e);
        }
        reload();
    }

    private void requireWritable() {
        if (overrideDir == null) throw new IllegalStateException("Bu ortamda kural düzenleme tanımlı değil");
    }

    private void backup(String name, String user, String action) throws IOException {
        Path history = overrideDir.resolve("history");
        Files.createDirectories(history);
        String stamp = LocalDateTime.now().format(STAMP);
        ObjectNode before = document(name);
        Files.writeString(history.resolve(stamp + "-" + name), Json.pretty(before));
        Files.writeString(history.resolve("changes.log"),
                stamp + "\t" + user.replaceAll("\\s+", " ") + "\t" + action + "\t" + name + "\n",
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private Snapshot build(JsonNode threats, JsonNode risk, JsonNode methodologyNode) {
        RiskMethodology methodology;
        try {
            methodology = Json.MAPPER.treeToValue(methodologyNode, RiskMethodology.class);
        } catch (IOException e) {
            throw new IllegalArgumentException("risk-methodology okunamadı: " + e.getMessage(), e);
        }
        validateMethodology(methodology);
        return new Snapshot(threats.path("version").asText("?"), parseThreatRules(threats),
                risk.path("version").asText("?"), parseRiskRules(risk), methodology);
    }

    public List<ThreatRule> threatRules() { return snapshot.threatRules(); }

    public List<RiskRule> riskRules() { return snapshot.riskRules(); }

    public RiskMethodology methodology() { return snapshot.methodology(); }

    public String threatRulesVersion() { return snapshot.threatRulesVersion(); }

    public String riskRulesVersion() { return snapshot.riskRulesVersion(); }

    public ConditionEvaluator evaluator() { return evaluator; }

    public Path rulesDir() { return rulesDir; }

    private List<ThreatRule> parseThreatRules(JsonNode root) {
        List<ThreatRule> out = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        for (JsonNode r : root.path("rules")) {
            String id = required(r, "id", "threat-rules");
            if (!ids.add(id)) throw new IllegalArgumentException("threat-rules: tekrar eden kural id " + id);
            List<String> tags = new ArrayList<>();
            r.path("tags").forEach(t -> tags.add(t.asText()));
            out.add(new ThreatRule(id, r.path("enabled").asBoolean(true),
                    ThreatRule.Target.valueOf(required(r, "appliesTo", id)),
                    Stride.valueOf(required(r, "stride", id)),
                    r.path("title").asText(id), required(r, "titleTemplate", id),
                    r.path("descriptionTemplate").asText(""),
                    scale(r.path("defaultLikelihood").asInt(3), id), scale(r.path("defaultImpact").asInt(3), id),
                    r.path("ragQuery").asText(""), tags, parser.parse(r.get("when"), id)));
        }
        return List.copyOf(out);
    }

    private List<RiskRule> parseRiskRules(JsonNode root) {
        List<RiskRule> out = new ArrayList<>();
        for (JsonNode r : root.path("rules")) {
            String id = required(r, "id", "risk-rules");
            JsonNode then = r.path("then");
            RiskEffect.Adjustment l = adjustment(then.get("likelihood"), id);
            RiskEffect.Adjustment i = adjustment(then.get("impact"), id);
            if (l == null && i == null) throw new IllegalArgumentException(id + ": then.likelihood veya then.impact gerekli");
            out.add(new JsonRiskRule(id, r.path("order").asInt(100), r.path("enabled").asBoolean(true),
                    r.path("description").asText(id), r.path("rationale").asText(""), parser.parse(r.get("when"), id),
                    l, i, evaluator));
        }
        return List.copyOf(out);
    }

    private static RiskEffect.Adjustment adjustment(JsonNode n, String id) {
        if (n == null || n.isNull()) return null;
        String op = n.path("op").asText();
        if (!List.of("set", "min", "max", "add").contains(op)) {
            throw new IllegalArgumentException(id + ": geçersiz op '" + op + "' (set|min|max|add)");
        }
        return new RiskEffect.Adjustment(op, n.path("value").asInt());
    }

    private static void validateMethodology(RiskMethodology m) {
        if (m.levels() == null || m.levels().isEmpty()) throw new IllegalArgumentException("risk-methodology: levels boş");
        int max = m.scale().max() * m.scale().max();
        for (int s = m.scale().min() * m.scale().min(); s <= max; s++) m.levelFor(s);
        for (Stride s : Stride.values()) {
            if (m.strideDefaults() == null || !m.strideDefaults().containsKey(s.name())) {
                throw new IllegalArgumentException("risk-methodology: strideDefaults eksik " + s);
            }
        }
    }

    private static int scale(int v, String id) {
        if (v < 1 || v > 5) throw new IllegalArgumentException(id + ": olasılık/etki 1-5 aralığında olmalı");
        return v;
    }

    private static String required(JsonNode n, String field, String ctx) {
        String v = n.path(field).asText(null);
        if (v == null || v.isBlank()) throw new IllegalArgumentException(ctx + ": '" + field + "' alanı zorunlu");
        return v;
    }
}
