package com.bank.tm.app.export;

import com.bank.tm.core.domain.Mitigation;
import com.bank.tm.core.service.ReportBuilder;
import com.bank.tm.core.service.ThreatContext;
import com.bank.tm.core.service.Views;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.VerticalAlignment;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * İnceleme çıktısı (.xlsx): Özet, Tehditler (reddedilenler dahil tümü), Önlemler, Açık sorular.
 * Değerler her zaman metin veya sayı hücresine yazılır; "=" ile başlayan metin formül olarak çalışmaz.
 */
public final class ExcelExporter {

    private static final int MAX_CELL = 32_767;

    private static final Map<String, String> STRIDE = Map.of("SPOOFING", "Kimlik sahteciliği", "TAMPERING", "Veri değiştirme",
            "REPUDIATION", "İnkâr", "INFORMATION_DISCLOSURE", "Bilgi ifşası", "DENIAL_OF_SERVICE", "Hizmet engelleme",
            "ELEVATION_OF_PRIVILEGE", "Yetki yükseltme");
    private static final Map<String, String> LEVEL =
            Map.of("LOW", "Düşük", "MEDIUM", "Orta", "HIGH", "Yüksek", "CRITICAL", "Kritik");
    private static final Map<String, String> DECISION = Map.of("PENDING", "Bekliyor", "ACCEPTED", "Kabul",
            "REJECTED", "Red", "FALSE_POSITIVE", "Yanlış pozitif");

    private ExcelExporter() {
    }

    public static byte[] write(ReportBuilder.Report report, List<Views.ThreatView> threats) {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Font bold = wb.createFont();
            bold.setBold(true);
            CellStyle head = wb.createCellStyle();
            head.setFont(bold);
            CellStyle wrap = wb.createCellStyle();
            wrap.setWrapText(true);
            wrap.setVerticalAlignment(VerticalAlignment.TOP);

            Sheet summary = sheet(wb, head, "Özet", new String[]{"Alan", "Değer"}, new int[]{28, 90});
            row(summary, wrap, "İnceleme", report.review().code());
            row(summary, wrap, "Başlık", report.review().title());
            row(summary, wrap, "Talep eden birim", report.review().businessUnit());
            row(summary, wrap, "Durum", report.review().expertReviewCompleted() ? "Tamamlandı" : "Taslak (uzman incelemesi tamamlanmadı)");
            row(summary, wrap, "Oluşturma", report.generatedAt().toString());
            row(summary, wrap, "Toplam tehdit", threats.size());
            report.decisions().forEach((k, v) -> row(summary, wrap, "Karar: " + DECISION.getOrDefault(k, k), v));
            report.levelDistribution().forEach((k, v) -> row(summary, wrap, "Risk: " + LEVEL.getOrDefault(k, k), v));
            row(summary, wrap, "Not", report.disclaimer());

            Sheet list = sheet(wb, head, "Tehditler", new String[]{"ID", "Tehdit", "Açıklama", "STRIDE", "Hedef", "Olasılık",
                            "Etki", "Skor", "Risk", "Risk açıklaması", "Karar", "AI: uygulanır", "Dayanak", "Doküman", "Bölüm",
                            "Hedefin dokümandaki alıntısı", "Kaynaklar", "Uzman notu"},
                    new int[]{8, 45, 70, 20, 30, 10, 8, 8, 10, 60, 14, 12, 14, 24, 22, 60, 30, 40});
            Sheet actions = sheet(wb, head, "Önlemler",
                    new String[]{"Tehdit ID", "Tehdit", "Karar", "Risk", "Önlem", "Açıklama", "Kaynaklar", "Öneren"},
                    new int[]{10, 45, 14, 10, 40, 80, 30, 10});
            for (Views.ThreatView t : threats.stream()
                    .sorted(Comparator.comparing((Views.ThreatView t) -> t.score() == null ? 0 : t.score()).reversed()).toList()) {
                ThreatContext.TargetEvidence e = t.evidence();
                String decision = DECISION.getOrDefault(t.decision().name(), t.decision().name());
                String level = t.level() == null ? null : LEVEL.getOrDefault(t.level(), t.level());
                row(list, wrap, t.code(), t.title(), t.description(), STRIDE.getOrDefault(t.stride().name(), t.stride().name()),
                        t.targetName(), t.likelihood(), t.impact(), t.score(), level, t.riskSummary(), decision,
                        t.ai().applicable() ? "Evet" : "Hayır", e.documented() ? "Dokümanda" : "Varsayım", e.document(),
                        e.section(), e.quote(), String.join(", ", t.sources().stream().map(s -> s.id()).toList()),
                        t.expert().note());
                for (Mitigation m : t.mitigations()) {
                    row(actions, wrap, t.code(), t.title(), decision, level, m.title(), m.description(),
                            String.join(", ", m.sourceIds()), m.origin());
                }
            }

            Sheet questions = sheet(wb, head, "Açık sorular", new String[]{"Soru", "İlgili öğe"}, new int[]{100, 16});
            report.openQuestions().forEach(q -> row(questions, wrap, q.question(), q.relatedElementId()));

            for (Sheet s : List.of(list, actions)) {
                s.setAutoFilter(new CellRangeAddress(0, s.getLastRowNum(), 0, s.getRow(0).getLastCellNum() - 1));
            }
            wb.write(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
        s.createFreezePane(0, 1);
        return s;
    }

    private static void row(Sheet s, CellStyle wrap, Object... values) {
        Row r = s.createRow(s.getLastRowNum() + 1);
        for (int i = 0; i < values.length; i++) {
            Cell c = r.createCell(i);
            c.setCellStyle(wrap);
            if (values[i] instanceof Number n) {
                c.setCellValue(n.doubleValue());
            } else if (values[i] != null) {
                String v = values[i].toString();
                c.setCellValue(v.length() > MAX_CELL ? v.substring(0, MAX_CELL) : v);
            }
        }
    }
}
