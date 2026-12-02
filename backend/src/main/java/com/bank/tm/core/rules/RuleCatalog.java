package com.bank.tm.core.rules;

import com.bank.tm.core.model.AuthMethod;
import com.bank.tm.core.model.ComponentType;
import com.bank.tm.core.model.DataClass;
import com.bank.tm.core.model.ElementKind;
import com.bank.tm.core.model.Stride;
import com.bank.tm.core.model.Zone;
import com.bank.tm.core.util.Text;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Kural koşullarında kullanılabilen alanların, operatörlerin ve değerlerin Türkçe sözlüğü. Ekrandaki koşul
 * düzenleyici ve Excel toplu yükleme aynı sözlüğü kullanır. {@link Facts}'e yeni anahtar eklenirse buraya da eklenir.
 */
public class RuleCatalog {

    public enum FieldType { BOOL, ENUM, LIST, TEXT, NUMBER }

    /** Alanın anlamlı olduğu yer: bileşen adayı, veri akışı adayı, risk kuralı. */
    public enum Scope { COMPONENT, DATA_FLOW, RISK }

    public record Option(String value, String label) {
    }

    public record Field(String key, String label, String group, FieldType type, List<Option> options, Set<Scope> scopes) {
    }

    /** arity: NONE (değer almaz), ONE, MANY. */
    public record Op(String name, String label, String arity, Set<FieldType> types) {
    }

    public record Placeholder(String key, String label, Set<Scope> scopes) {
    }

    /** İnceleme formundan eklenen, sözlükte olmayan yanıt alanları serbest metin olarak kabul edilir. */
    public static final String ANSWERS_PREFIX = "review.answers.";

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([^{}]+)}");
    private static final Set<Scope> ALL = Set.of(Scope.COMPONENT, Scope.DATA_FLOW, Scope.RISK);
    private static final Set<Scope> COMPONENT = Set.of(Scope.COMPONENT, Scope.RISK);
    private static final Set<Scope> FLOW = Set.of(Scope.DATA_FLOW, Scope.RISK);
    private static final Set<Scope> RISK = Set.of(Scope.RISK);

    private final Map<String, Field> fields = new LinkedHashMap<>();
    private final Map<String, Op> operators = new LinkedHashMap<>();
    private final List<Placeholder> placeholders = new ArrayList<>();

    public RuleCatalog(OperatorRegistry registry) {
        List<Option> types = options(ComponentType.values(), Map.ofEntries(
                Map.entry("USER", "Kullanıcı"), Map.entry("EXTERNAL_SYSTEM", "Dış sistem"),
                Map.entry("THIRD_PARTY_SYSTEM", "Üçüncü taraf sistem"), Map.entry("WEB_APP", "Web uygulaması"),
                Map.entry("MOBILE_APP", "Mobil uygulama"), Map.entry("API_GATEWAY", "API gateway"), Map.entry("API", "API"),
                Map.entry("SERVICE", "Servis"), Map.entry("BATCH_JOB", "Toplu iş"), Map.entry("DATABASE", "Veritabanı"),
                Map.entry("FILE_STORAGE", "Dosya deposu"), Map.entry("MESSAGE_QUEUE", "Mesaj kuyruğu"),
                Map.entry("CORE_BANKING", "Çekirdek bankacılık"), Map.entry("IDENTITY_PROVIDER", "Kimlik sağlayıcı"),
                Map.entry("OTHER", "Diğer")));
        List<Option> elementKinds = options(ElementKind.values(),
                Map.of("EXTERNAL_ENTITY", "Dış varlık", "PROCESS", "Süreç", "DATA_STORE", "Veri deposu"));
        List<Option> kindsWithFlow = new ArrayList<>(elementKinds);
        kindsWithFlow.add(new Option("DATA_FLOW", "Veri akışı"));
        List<Option> zones = options(Zone.values(), Map.of("INTERNET", "İnternet", "DMZ", "DMZ", "INTERNAL", "İç ağ",
                "THIRD_PARTY", "Üçüncü taraf", "UNKNOWN", "Bilinmiyor"));
        List<Option> auth = options(AuthMethod.values(), Map.of("NONE", "Yok", "JWT", "JWT", "OAUTH2", "OAuth 2.0",
                "MTLS", "mTLS", "SSO", "Kurumsal SSO", "API_KEY", "API anahtarı", "BASIC", "Kullanıcı adı/parola",
                "SERVICE_ACCOUNT", "Servis hesabı", "UNKNOWN", "Bilinmiyor"));
        List<Option> data = options(DataClass.values(), Map.of("PUBLIC", "Açık", "INTERNAL", "Kurum içi",
                "PII", "Kişisel veri", "CUSTOMER", "Müşteri", "FINANCIAL", "Finansal", "CARD", "Kart",
                "CREDENTIAL", "Kimlik bilgisi"));
        List<Option> stride = options(Stride.values(), Map.of("SPOOFING", "Kimlik sahteciliği",
                "TAMPERING", "Veri değiştirme", "REPUDIATION", "İnkâr", "INFORMATION_DISCLOSURE", "Bilgi ifşası",
                "DENIAL_OF_SERVICE", "Hizmet engelleme", "ELEVATION_OF_PRIVILEGE", "Yetki yükseltme"));

        String g = "Öğe";
        field("element.type", "Öğe: bileşen tipi", g, FieldType.ENUM, types, COMPONENT);
        field("element.kind", "Öğe: STRIDE sınıfı", g, FieldType.ENUM, kindsWithFlow, ALL);
        field("element.isFlow", "Öğe: veri akışı mı", g, FieldType.BOOL, null, ALL);
        field("element.zone", "Öğe: bölge", g, FieldType.ENUM, zones, COMPONENT);
        field("element.internetFacing", "Öğe: internete açık", g, FieldType.BOOL, null, COMPONENT);
        field("element.authentication", "Öğe: kimlik doğrulama", g, FieldType.ENUM, auth, ALL);
        field("element.dataClasses", "Öğe: veri sınıfları", g, FieldType.LIST, data, ALL);
        field("element.relatedDataClasses", "Öğe: ilişkili veri sınıfları", g, FieldType.LIST, data, ALL);
        field("element.protocol", "Öğe: protokol", g, FieldType.TEXT, null, FLOW);
        field("element.encrypted", "Öğe: şifreli iletişim", g, FieldType.BOOL, null, FLOW);
        field("element.crossesTrustBoundary", "Öğe: güven sınırı geçiyor", g, FieldType.BOOL, null, FLOW);
        field("element.technology", "Öğe: teknoloji", g, FieldType.TEXT, null, COMPONENT);
        field("element.name", "Öğe: ad", g, FieldType.TEXT, null, ALL);
        field("element.nameFolded", "Öğe: ad (küçük harf, Türkçe karaktersiz)", g, FieldType.TEXT, null, COMPONENT);
        field("element.ai", "Öğe: yapay zekâ bileşeni", g, FieldType.BOOL, null, COMPONENT);
        field("element.payment", "Öğe: ödeme bileşeni", g, FieldType.BOOL, null, COMPONENT);
        field("element.id", "Öğe: kimlik numarası", g, FieldType.TEXT, null, ALL);

        for (String[] end : new String[][]{{"source", "Kaynak"}, {"target", "Hedef"}}) {
            String p = end[0] + ".", l = end[1] + ": ";
            field(p + "type", l + "bileşen tipi", end[1], FieldType.ENUM, types, FLOW);
            field(p + "kind", l + "STRIDE sınıfı", end[1], FieldType.ENUM, elementKinds, FLOW);
            field(p + "zone", l + "bölge", end[1], FieldType.ENUM, zones, FLOW);
            field(p + "internetFacing", l + "internete açık", end[1], FieldType.BOOL, null, FLOW);
            field(p + "authentication", l + "kimlik doğrulama", end[1], FieldType.ENUM, auth, FLOW);
            field(p + "dataClasses", l + "veri sınıfları", end[1], FieldType.LIST, data, FLOW);
            field(p + "technology", l + "teknoloji", end[1], FieldType.TEXT, null, FLOW);
            field(p + "name", l + "ad", end[1], FieldType.TEXT, null, FLOW);
            field(p + "nameFolded", l + "ad (küçük harf, Türkçe karaktersiz)", end[1], FieldType.TEXT, null, FLOW);
            field(p + "ai", l + "yapay zekâ bileşeni", end[1], FieldType.BOOL, null, FLOW);
            field(p + "payment", l + "ödeme bileşeni", end[1], FieldType.BOOL, null, FLOW);
            field(p + "id", l + "kimlik numarası", end[1], FieldType.TEXT, null, FLOW);
        }

        field("system.dataClasses", "Sistem: veri sınıfları", "Sistem", FieldType.LIST, data, ALL);
        field("system.componentCount", "Sistem: bileşen sayısı", "Sistem", FieldType.NUMBER, null, ALL);
        field("system.ai", "Sistem: yapay zekâ kullanılıyor", "Sistem", FieldType.BOOL, null, ALL);
        field("system.payment", "Sistem: ödeme işlemi var", "Sistem", FieldType.BOOL, null, ALL);

        g = "İnceleme formu";
        field("review.projectType", "İnceleme: proje tipi", g, FieldType.ENUM, List.of(
                new Option("NEW_APPLICATION", "Yeni uygulama"), new Option("INTEGRATION", "Entegrasyon"),
                new Option("INFRASTRUCTURE", "Altyapı değişikliği"), new Option("THIRD_PARTY", "Üçüncü taraf ürün")), ALL);
        field("review.dataClassification", "İnceleme: veri gizlilik sınıfı", g, FieldType.ENUM, List.of(
                new Option("GIZLI", "Gizli"), new Option("KISISEL", "Kişisel veri"),
                new Option("KURUM_ICI", "Kurum içi"), new Option("ACIK", "Açık")), ALL);
        field(ANSWERS_PREFIX + "internetFacing", "Form: internete açık", g, FieldType.BOOL, null, ALL);
        field(ANSWERS_PREFIX + "personalData", "Form: kişisel veri işleniyor", g, FieldType.BOOL, null, ALL);
        field(ANSWERS_PREFIX + "thirdParty", "Form: üçüncü taraf var", g, FieldType.BOOL, null, ALL);
        field(ANSWERS_PREFIX + "usesAi", "Form: yapay zekâ kullanılıyor", g, FieldType.BOOL, null, ALL);
        field(ANSWERS_PREFIX + "payment", "Form: ödeme işlemi var", g, FieldType.BOOL, null, ALL);
        field(ANSWERS_PREFIX + "authMethod", "Form: kimlik doğrulama yöntemi", g, FieldType.ENUM, auth, ALL);

        field("threat.stride", "Tehdit: STRIDE kategorisi", "Tehdit", FieldType.ENUM, stride, RISK);
        field("threat.ruleId", "Tehdit: kaynak kural ID", "Tehdit", FieldType.TEXT, null, RISK);
        field("threat.aiAdditional", "Tehdit: yapay zekâ ek önerisi", "Tehdit", FieldType.BOOL, null, RISK);

        Set<FieldType> scalar = Set.of(FieldType.BOOL, FieldType.ENUM, FieldType.TEXT, FieldType.NUMBER);
        Set<FieldType> choice = Set.of(FieldType.ENUM, FieldType.TEXT);
        Set<FieldType> nullable = Set.of(FieldType.BOOL, FieldType.ENUM, FieldType.TEXT);
        Set<FieldType> list = Set.of(FieldType.LIST);
        op("eq", "eşittir", "ONE", scalar);
        op("ne", "eşit değildir", "ONE", scalar);
        op("in", "şunlardan biri", "MANY", choice);
        op("notIn", "şunlardan hiçbiri", "MANY", choice);
        op("isTrue", "evet", "NONE", Set.of(FieldType.BOOL));
        op("isFalse", "hayır", "NONE", Set.of(FieldType.BOOL));
        op("contains", "içerir", "ONE", list);
        op("containsAny", "en az birini içerir", "MANY", list);
        op("containsAll", "tümünü içerir", "MANY", list);
        op("matches", "desene uyar", "ONE", Set.of(FieldType.TEXT));
        op("gt", "büyüktür", "ONE", Set.of(FieldType.NUMBER));
        op("gte", "en az", "ONE", Set.of(FieldType.NUMBER));
        op("lt", "küçüktür", "ONE", Set.of(FieldType.NUMBER));
        op("lte", "en fazla", "ONE", Set.of(FieldType.NUMBER));
        op("isNull", "bilinmiyor", "NONE", nullable);
        op("notNull", "biliniyor", "NONE", nullable);
        op("isEmpty", "boş", "NONE", Set.of(FieldType.LIST, FieldType.TEXT));
        op("notEmpty", "dolu", "NONE", Set.of(FieldType.LIST, FieldType.TEXT));
        // Java ile eklenen operatörler her alan türünde, kendi adlarıyla kullanılabilir
        for (String name : registry.names()) {
            if (!operators.containsKey(name)) {
                op(name, name, registry.get(name).requiresValue() ? "ONE" : "NONE", Set.of(FieldType.values()));
            }
        }

        placeholders.add(new Placeholder("element.name", "Öğe adı", Set.of(Scope.COMPONENT, Scope.DATA_FLOW)));
        placeholders.add(new Placeholder("element.technology", "Öğe teknolojisi", Set.of(Scope.COMPONENT)));
        placeholders.add(new Placeholder("element.protocol", "Protokol", Set.of(Scope.DATA_FLOW)));
        placeholders.add(new Placeholder("source.name", "Kaynak adı", Set.of(Scope.DATA_FLOW)));
        placeholders.add(new Placeholder("target.name", "Hedef adı", Set.of(Scope.DATA_FLOW)));
        placeholders.add(new Placeholder("source.technology", "Kaynak teknolojisi", Set.of(Scope.DATA_FLOW)));
        placeholders.add(new Placeholder("target.technology", "Hedef teknolojisi", Set.of(Scope.DATA_FLOW)));
    }

    public List<Field> fields() { return List.copyOf(fields.values()); }

    public List<Op> operators() { return List.copyOf(operators.values()); }

    public List<Placeholder> placeholders() { return List.copyOf(placeholders); }

    public List<Option> stride() { return fields.get("threat.stride").options(); }

    /** Sözlükteki alan; tanımsız form yanıtı serbest metin sayılır, diğer bilinmeyen anahtarlar null döner. */
    public Field field(String key) {
        Field f = fields.get(key);
        if (f == null && key != null && key.startsWith(ANSWERS_PREFIX)) {
            return new Field(key, key, "İnceleme formu", FieldType.TEXT, null, ALL);
        }
        return f;
    }

    public Op operator(String name) { return operators.get(name); }

    /** Excel'den okunan Türkçe etiketi (veya teknik anahtarı) alana çevirir. */
    public Field fieldByLabel(String text) {
        Field f = match(fields.values().stream().toList(), text, Field::key, Field::label);
        return f != null ? f : field(text.strip());
    }

    public Op operatorByLabel(String text, FieldType type) {
        List<Op> candidates = operators.values().stream().filter(o -> o.types().contains(type)).toList();
        return match(candidates, text, Op::name, Op::label);
    }

    public static <T> T match(List<T> items, String text, Function<T, String> code, Function<T, String> label) {
        String t = text.strip();
        for (T i : items) if (code.apply(i).equals(t) || label.apply(i).equals(t)) return i;
        String folded = Text.fold(t);
        for (T i : items) if (Text.fold(label.apply(i)).equals(folded) || Text.fold(code.apply(i)).equals(folded)) return i;
        return null;
    }

    /** "{element.name} …" → "{Öğe adı} …" */
    public String templateToText(String template) {
        return replace(template, key -> placeholders.stream().filter(p -> p.key().equals(key)).map(Placeholder::label)
                .findFirst().orElse(key));
    }

    /** "{Öğe adı} …" → "{element.name} …"; tanınmayan yer tutucu hata verir. */
    public String templateFromText(String text, Scope scope) {
        return replace(text, name -> {
            Placeholder p = match(placeholders, name, Placeholder::key, Placeholder::label);
            if (p != null && p.scopes().contains(scope)) return p.key();
            Field f = field(name);
            if (f != null && f.scopes().contains(scope)) return f.key();
            throw new IllegalArgumentException("Şablonda kullanılamayan yer tutucu: {" + name + "}. Kullanılabilenler: "
                    + String.join(", ", placeholders.stream().filter(x -> x.scopes().contains(scope))
                    .map(x -> "{" + x.label() + "}").toList()));
        });
    }

    private static String replace(String text, Function<String, String> mapper) {
        if (text == null) return "";
        Matcher m = PLACEHOLDER.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) m.appendReplacement(sb, Matcher.quoteReplacement("{" + mapper.apply(m.group(1).strip()) + "}"));
        m.appendTail(sb);
        return sb.toString();
    }

    private void field(String key, String label, String group, FieldType type, List<Option> options, Set<Scope> scopes) {
        List<Option> o = type == FieldType.BOOL ? List.of(new Option("true", "Evet"), new Option("false", "Hayır")) : options;
        fields.put(key, new Field(key, label, group, type, o, scopes));
    }

    private void op(String name, String label, String arity, Set<FieldType> types) {
        operators.put(name, new Op(name, label, arity, types));
    }

    private static List<Option> options(Enum<?>[] values, Map<String, String> labels) {
        List<Option> out = new ArrayList<>();
        for (Enum<?> v : values) out.add(new Option(v.name(), labels.getOrDefault(v.name(), v.name())));
        return out;
    }
}
