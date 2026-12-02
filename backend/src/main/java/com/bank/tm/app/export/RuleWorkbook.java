package com.bank.tm.app.export;

import com.bank.tm.core.model.Stride;
import com.bank.tm.core.rules.ConditionText;
import com.bank.tm.core.rules.RuleAdminService;
import com.bank.tm.core.rules.RuleAdminService.ImportData;
import com.bank.tm.core.rules.RuleAdminService.RowError;
import com.bank.tm.core.rules.RuleCatalog;
import com.bank.tm.core.rules.RuleRepository;
import com.bank.tm.core.util.Json;
import com.bank.tm.core.util.Text;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.DataValidation;
import org.apache.poi.ss.usermodel.DataValidationHelper;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.ss.util.CellRangeAddressList;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Kuralların Excel karşılığı: mevcut kurallar indirilir, düzenlenir ve toplu olarak geri yüklenir.
 * Sütunlar başlık adına göre okunur; kod yerine Türkçe etiketler kullanılır.
 */
public final class RuleWorkbook {

    private static final int MAX_ROWS = 2000;
    private static final String[] THREAT_COLS = {"Kural ID", "Etkin", "Uygulandığı", "STRIDE", "Başlık", "Tehdit başlığı",
            "Tehdit açıklaması", "Olasılık", "Etki", "Koşul", "Bilgi tabanı arama ifadesi", "Etiketler"};
    private static final String[] RISK_COLS = {"Kural ID", "Etkin", "Sıra", "Açıklama", "Gerekçe", "Koşul",
            "Olasılık işlemi", "Olasılık değeri", "Etki işlemi", "Etki değeri"};
    private static final String[] LEVEL_COLS = {"Seviye", "En düşük skor", "En yüksek skor"};
    private static final String[] STRIDE_COLS = {"STRIDE", "Olasılık", "Etki"};

    private static final Map<String, String> APPLIES = ordered("COMPONENT", "Bileşen", "DATA_FLOW", "Veri akışı");
    private static final Map<String, String> RISK_OPS = ordered("set", "Değeri ata", "min", "En az", "max", "En fazla",
            "add", "Ekle/çıkar");
    private static final Map<String, String> LEVELS = ordered("LOW", "Düşük", "MEDIUM", "Orta", "HIGH", "Yüksek",
            "CRITICAL", "Kritik");

    private final RuleCatalog catalog;
    private final ConditionText conditions;

    public RuleWorkbook(RuleCatalog catalog) {
        this.catalog = catalog;
        this.conditions = new ConditionText(catalog);
    }

    // ---- dışa aktarım ----

    public byte[] write(RuleRepository repo) {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            head.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
            head.setFillPattern(FillPatternType.SOLID_FOREGROUND);
            CellStyle wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);

            Sheet threats = sheet(wb, head, RuleAdminService.SHEET_THREATS, THREAT_COLS,
                    new int[]{14, 8, 13, 20, 36, 44, 60, 10, 8, 70, 36, 24});
            for (JsonNode r : repo.document(RuleRepository.THREATS).path("rules")) {
                List<String> tags = new ArrayList<>();
                r.path("tags").forEach(t -> tags.add(t.asText()));
                row(threats, wrap, r.path("id").asText(), yesNo(r.path("enabled").asBoolean(true)),
                        APPLIES.get(r.path("appliesTo").asText()), strideLabel(r.path("stride").asText()),
                        r.path("title").asText(), catalog.templateToText(r.path("titleTemplate").asText()),
                        catalog.templateToText(r.path("descriptionTemplate").asText()),
                        r.path("defaultLikelihood").asInt(), r.path("defaultImpact").asInt(),
                        conditions.format(r.get("when")), r.path("ragQuery").asText(), String.join(", ", tags));
            }
            list(threats, 1, "Evet", "Hayır");
            list(threats, 2, APPLIES.values().toArray(String[]::new));
            list(threats, 3, catalog.stride().stream().map(RuleCatalog.Option::label).toArray(String[]::new));

            Sheet risks = sheet(wb, head, RuleAdminService.SHEET_RISKS, RISK_COLS,
                    new int[]{14, 8, 8, 50, 60, 70, 16, 15, 16, 12});
            for (JsonNode r : repo.document(RuleRepository.RISKS).path("rules")) {
                JsonNode l = r.path("then").path("likelihood"), i = r.path("then").path("impact");
                row(risks, wrap, r.path("id").asText(), yesNo(r.path("enabled").asBoolean(true)), r.path("order").asInt(100),
                        r.path("description").asText(), r.path("rationale").asText(), conditions.format(r.get("when")),
                        RISK_OPS.get(l.path("op").asText()), l.has("value") ? l.get("value").asInt() : null,
                        RISK_OPS.get(i.path("op").asText()), i.has("value") ? i.get("value").asInt() : null);
            }
            list(risks, 1, "Evet", "Hayır");
            list(risks, 6, RISK_OPS.values().toArray(String[]::new));
            list(risks, 8, RISK_OPS.values().toArray(String[]::new));

            JsonNode methodology = repo.document(RuleRepository.METHODOLOGY);
            Sheet levels = sheet(wb, head, RuleAdminService.SHEET_LEVELS, LEVEL_COLS, new int[]{16, 16, 16});
            for (JsonNode l : methodology.path("levels")) {
                row(levels, wrap, LEVELS.getOrDefault(l.path("id").asText(), l.path("id").asText()),
                        l.path("min").asInt(), l.path("max").asInt());
            }
            Sheet stride = sheet(wb, head, RuleAdminService.SHEET_STRIDE, STRIDE_COLS, new int[]{24, 12, 12});
            for (Stride s : Stride.values()) {
                JsonNode d = methodology.path("strideDefaults").path(s.name());
                row(stride, wrap, strideLabel(s.name()), d.path("likelihood").asInt(), d.path("impact").asInt());
            }
            help(wb, head, wrap);
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void help(Workbook wb, CellStyle head, CellStyle wrap) {
        Sheet s = sheet(wb, head, "Yardım", new String[]{"Konu", "Açıklama"}, new int[]{46, 120});
        row(s, wrap, "Toplu yükleme", "Satırları düzenleyin veya yeni satır ekleyin, sonra ekrandan bu dosyayı yükleyin. "
                + "Kayıtlar Kural ID ile eşleşir. Yüklemeden önce önizleme gösterilir.");
        row(s, wrap, "Koşul yazımı", "[Alan] karşılaştırma \"değer\". Birden çok değer virgülle ayrılır. Koşullar VE, VEYA, "
                + "DEĞİL ve parantez ile birleştirilir. Boş hücre: kural her zaman uygulanır.");
        row(s, wrap, "Örnek", "[Öğe: STRIDE sınıfı] eşittir \"Süreç\" VE [Öğe: internete açık] evet");
        row(s, wrap, "Örnek", "([Kaynak: bölge] şunlardan biri \"İnternet\", \"DMZ\" VEYA [Öğe: güven sınırı geçiyor] evet) "
                + "VE [Öğe: ilişkili veri sınıfları] en az birini içerir \"Kart\", \"Finansal\"");
        row(s, wrap, "Yer tutucular", String.join(", ", catalog.placeholders().stream().map(p -> "{" + p.label() + "}").toList()));
        for (RuleCatalog.FieldType type : RuleCatalog.FieldType.values()) {
            row(s, wrap, "Karşılaştırmalar: " + typeLabel(type), String.join(", ", catalog.operators().stream()
                    .filter(o -> o.types().contains(type)).map(RuleCatalog.Op::label).toList()));
        }
        for (RuleCatalog.Field f : catalog.fields()) {
            String detail = typeLabel(f.type()) + (f.options() == null ? "" : ": "
                    + String.join(", ", f.options().stream().map(RuleCatalog.Option::label).toList()));
            row(s, wrap, "[" + f.label() + "]", detail);
        }
    }

    private static String typeLabel(RuleCatalog.FieldType t) {
        return switch (t) {
            case BOOL -> "evet/hayır";
            case ENUM -> "seçenek";
            case LIST -> "çoklu seçenek";
            case TEXT -> "metin";
            case NUMBER -> "sayı";
        };
    }

    // ---- içe aktarım ----

    public ImportData read(byte[] content) {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content))) {
            List<RowError> errors = new ArrayList<>();
            return new ImportData(
                    rows(wb, RuleAdminService.SHEET_THREATS, THREAT_COLS, errors, this::threat),
                    rows(wb, RuleAdminService.SHEET_RISKS, RISK_COLS, errors, this::risk),
                    rows(wb, RuleAdminService.SHEET_LEVELS, LEVEL_COLS, errors, (c, n) -> {
                        n.put("id", code(LEVELS, c.get("Seviye"), "Seviye"));
                        n.put("min", c.get("En düşük skor"));
                        n.put("max", c.get("En yüksek skor"));
                    }),
                    rows(wb, RuleAdminService.SHEET_STRIDE, STRIDE_COLS, errors, (c, n) -> {
                        n.put("stride", strideCode(c.get("STRIDE")));
                        n.put("likelihood", c.get("Olasılık"));
                        n.put("impact", c.get("Etki"));
                    }),
                    errors);
        } catch (IOException | RuntimeException e) {
            throw new IllegalArgumentException("Excel dosyası okunamadı. .xlsx biçiminde bir dosya yükleyin.", e);
        }
    }

    private void threat(Map<String, String> c, ObjectNode n) {
        n.put("id", c.get("Kural ID"));
        n.put("enabled", bool(c.get("Etkin")));
        String applies = code(APPLIES, c.get("Uygulandığı"), "Uygulandığı");
        n.put("appliesTo", applies);
        n.put("stride", strideCode(c.get("STRIDE")));
        n.put("title", c.get("Başlık"));
        n.put("titleTemplate", c.get("Tehdit başlığı"));
        n.put("descriptionTemplate", c.get("Tehdit açıklaması"));
        n.put("defaultLikelihood", c.get("Olasılık"));
        n.put("defaultImpact", c.get("Etki"));
        n.put("ragQuery", c.get("Bilgi tabanı arama ifadesi"));
        var tags = n.putArray("tags");
        Arrays.stream(c.get("Etiketler").split("[,;]")).map(String::strip).filter(t -> !t.isEmpty()).forEach(tags::add);
        n.set("when", conditions.parse(c.get("Koşul")));
    }

    private void risk(Map<String, String> c, ObjectNode n) {
        n.put("id", c.get("Kural ID"));
        n.put("enabled", bool(c.get("Etkin")));
        n.put("order", c.get("Sıra"));
        n.put("description", c.get("Açıklama"));
        n.put("rationale", c.get("Gerekçe"));
        n.set("when", conditions.parse(c.get("Koşul")));
        ObjectNode then = n.putObject("then");
        for (String[] side : new String[][]{{"likelihood", "Olasılık"}, {"impact", "Etki"}}) {
            String op = c.get(side[1] + " işlemi"), value = c.get(side[1] + " değeri");
            if (op.isEmpty() && value.isEmpty()) continue;
            ObjectNode a = then.putObject(side[0]);
            a.put("op", code(RISK_OPS, op, side[1] + " işlemi"));
            a.put("value", value);
        }
    }

    private interface Mapper extends BiConsumer<Map<String, String>, ObjectNode> {
    }

    /** @return sayfa yoksa null. Hatalı satır errors'a yazılır; kimliği okunabildiyse boş kayıtla listede kalır. */
    private List<RuleAdminService.Row> rows(Workbook wb, String name, String[] columns, List<RowError> errors, Mapper mapper) {
        Sheet sheet = null;
        for (Sheet s : wb) if (Text.fold(s.getSheetName().strip()).equals(Text.fold(name))) sheet = s;
        if (sheet == null) return null;
        DataFormatter format = new DataFormatter(java.util.Locale.ROOT);
        Row header = sheet.getRow(sheet.getFirstRowNum());
        Map<String, Integer> index = new LinkedHashMap<>();
        if (header != null) {
            for (Cell cell : header) index.put(Text.fold(format.formatCellValue(cell).strip()), cell.getColumnIndex());
        }
        List<String> missing = Arrays.stream(columns).filter(c -> !index.containsKey(Text.fold(c))).toList();
        if (!missing.isEmpty()) {
            errors.add(new RowError(name, 1, "Eksik sütun: " + String.join(", ", missing)));
            return null;
        }
        if (sheet.getLastRowNum() > MAX_ROWS) {
            errors.add(new RowError(name, null, "Sayfada en fazla " + MAX_ROWS + " satır olabilir"));
            return null;
        }
        List<RuleAdminService.Row> out = new ArrayList<>();
        for (int i = header.getRowNum() + 1; i <= sheet.getLastRowNum(); i++) {
            Row row = sheet.getRow(i);
            if (row == null) continue;
            Map<String, String> cells = new LinkedHashMap<>();
            for (String c : columns) {
                Cell cell = row.getCell(index.get(Text.fold(c)));
                cells.put(c, cell == null ? "" : format.formatCellValue(cell).strip());
            }
            if (cells.values().stream().allMatch(String::isEmpty)) continue;
            ObjectNode n = Json.MAPPER.createObjectNode();
            try {
                mapper.accept(cells, n);
                out.add(new RuleAdminService.Row(i + 1, n));
            } catch (IllegalArgumentException e) {
                errors.add(new RowError(name, i + 1, e.getMessage()));
                // Hatalı satırdaki kural "dosyada yok" sayılıp silinecekler listesine girmesin diye kimliği korunur
                if (cells.containsKey("Kural ID") && !cells.get("Kural ID").isEmpty()) {
                    ObjectNode stub = Json.MAPPER.createObjectNode();
                    stub.put("id", cells.get("Kural ID"));
                    stub.put(RuleAdminService.INVALID, true);
                    out.add(new RuleAdminService.Row(i + 1, stub));
                }
            }
        }
        return out;
    }

    private static boolean bool(String v) {
        String f = Text.fold(v);
        if (f.isEmpty() || f.equals("evet") || f.equals("true") || f.equals("1")) return true;
        if (f.equals("hayir") || f.equals("false") || f.equals("0")) return false;
        throw new IllegalArgumentException("Etkin sütunu Evet veya Hayır olmalı: " + v);
    }

    private static String code(Map<String, String> labels, String value, String column) {
        var match = RuleCatalog.match(List.copyOf(labels.entrySet()), value, Map.Entry::getKey, Map.Entry::getValue);
        if (match == null) {
            throw new IllegalArgumentException(column + " için geçersiz değer '" + value + "'. Geçerli değerler: "
                    + String.join(", ", labels.values()));
        }
        return match.getKey();
    }

    private String strideCode(String value) {
        var o = RuleCatalog.match(catalog.stride(), value, RuleCatalog.Option::value, RuleCatalog.Option::label);
        if (o == null) throw new IllegalArgumentException("Geçersiz STRIDE değeri: '" + value + "'");
        return o.value();
    }

    private String strideLabel(String code) {
        return catalog.stride().stream().filter(o -> o.value().equals(code)).map(RuleCatalog.Option::label).findFirst().orElse(code);
    }

    private static String yesNo(boolean b) {
        return b ? "Evet" : "Hayır";
    }

    private static Sheet sheet(Workbook wb, CellStyle head, String name, String[] columns, int[] widths) {
        Sheet s = wb.createSheet(name);
        Row r = s.createRow(0);
        for (int i = 0; i < columns.length; i++) {
            Cell c = r.createCell(i);
            c.setCellValue(columns[i]);
            c.setCellStyle(head);
            s.setColumnWidth(i, widths[i] * 256);
        }
        s.createFreezePane(1, 1);
        s.setAutoFilter(new CellRangeAddress(0, 0, 0, columns.length - 1));
        return s;
    }

    /** Değerler metin veya sayı hücresine yazılır; "=" ile başlayan metin formül olarak çalışmaz. */
    private static void row(Sheet s, CellStyle style, Object... values) {
        Row r = s.createRow(s.getLastRowNum() + 1);
        for (int i = 0; i < values.length; i++) {
            Cell c = r.createCell(i);
            if (values[i] instanceof Number n) c.setCellValue(n.doubleValue());
            else if (values[i] != null) c.setCellValue(values[i].toString());
            c.setCellStyle(style);
        }
    }

    private static void list(Sheet s, int column, String... values) {
        DataValidationHelper helper = s.getDataValidationHelper();
        DataValidation v = helper.createValidation(helper.createExplicitListConstraint(values),
                new CellRangeAddressList(1, MAX_ROWS, column, column));
        v.setShowErrorBox(true);
        s.addValidationData(v);
    }

    private static Map<String, String> ordered(String... pairs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put(pairs[i], pairs[i + 1]);
        return m;
    }
}
