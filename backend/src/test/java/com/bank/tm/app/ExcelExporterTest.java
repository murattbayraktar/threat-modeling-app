package com.bank.tm.app;

import com.bank.tm.app.export.ExcelExporter;
import com.bank.tm.core.Fixtures;
import com.bank.tm.core.domain.Decision;
import com.bank.tm.core.domain.LlmMode;
import com.bank.tm.core.domain.Review;
import com.bank.tm.core.service.ReviewService;
import com.bank.tm.core.service.TmCore;
import org.apache.poi.ss.usermodel.CellType;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class ExcelExporterTest {

    @Test
    void workbookListsAllThreatsAndKeepsFormulaLikeTextAsText() throws Exception {
        TmCore core = Fixtures.core();
        Review r = core.reviews.createFromSample("kurumsal-talimat-api", "test", LlmMode.SERVER, null);
        core.reviews.approveModel(r.id(), "test");
        var first = core.reviews.threats(r.id()).get(0);
        core.reviews.updateThreat(r.id(), first.id(), new ReviewService.ThreatUpdate(Decision.REJECTED, null, null,
                null, null, null, null, null, "=1+1"), "test");
        var threats = core.reviews.threats(r.id());

        byte[] bytes = ExcelExporter.write(core.reviews.report(r.id()), threats);
        try (var wb = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            var sheet = wb.getSheet("Tehditler");
            assertEquals(threats.size(), sheet.getLastRowNum(), "Reddedilenler dahil tüm tehditler");
            assertNotNull(wb.getSheet("Özet"));
            assertNotNull(wb.getSheet("Önlemler"));
            assertNotNull(wb.getSheet("Açık sorular"));
            int note = sheet.getRow(0).getLastCellNum() - 1;
            boolean found = false;
            for (var row : sheet) {
                var cell = row.getCell(note);
                if (cell != null && cell.getCellType() == CellType.STRING && "=1+1".equals(cell.getStringCellValue())) found = true;
            }
            assertEquals(true, found, "Uzman notu formül değil metin olmalı");
        }
    }
}
