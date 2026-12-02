package com.bank.tm.core;

import com.bank.tm.app.export.RuleWorkbook;
import com.bank.tm.core.rules.ConditionText;
import com.bank.tm.core.rules.OperatorRegistry;
import com.bank.tm.core.rules.RuleAdminService;
import com.bank.tm.core.rules.RuleAdminService.Kind;
import com.bank.tm.core.rules.RuleAdminService.Mode;
import com.bank.tm.core.rules.RuleCatalog;
import com.bank.tm.core.rules.RuleRepository;
import com.bank.tm.core.service.ConflictException;
import com.bank.tm.core.util.Json;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuleAdminTest {

    private final OperatorRegistry operators = new OperatorRegistry();
    private final RuleCatalog catalog = new RuleCatalog(operators);
    private final RuleWorkbook workbook = new RuleWorkbook(catalog);

    @TempDir
    Path tmp;

    private RuleRepository repo() {
        return new RuleRepository(Fixtures.datasets().resolve("rules"), tmp, operators);
    }

    @Test
    void shippedRulesSurviveExcelRoundTripUnchanged() {
        RuleRepository repo = repo();
        var admin = new RuleAdminService(repo, catalog);
        var data = workbook.read(workbook.write(repo));
        var result = admin.importData(data, Mode.REPLACE, true, "test");
        assertEquals(List.of(), result.errors());
        result.sections().forEach(s -> {
            assertEquals(List.of(), s.added(), s.name());
            assertEquals(List.of(), s.updated(), s.name());
            assertEquals(List.of(), s.deleted(), s.name());
        });
        assertFalse(result.applied());
        assertFalse(repo.customized(RuleRepository.THREATS));
    }

    @Test
    void shippedRulesPassEditorValidation() {
        RuleRepository repo = repo();
        var admin = new RuleAdminService(repo, catalog);
        for (Kind kind : Kind.values()) {
            String file = kind == Kind.THREAT ? RuleRepository.THREATS : RuleRepository.RISKS;
            for (JsonNode r : repo.document(file).path("rules")) {
                admin.update(kind, r.path("id").asText(), r, "test");
            }
        }
    }

    @Test
    void createUpdateDeletePersistAndReset() {
        RuleRepository repo = repo();
        var admin = new RuleAdminService(repo, catalog);
        int count = repo.riskRules().size();
        JsonNode rule = Json.tree("""
                {"id":"RR-X","order":999,"description":"deneme","when":{"fact":"element.zone","op":"eq","value":"DMZ"},
                 "then":{"impact":{"op":"add","value":-1}}}""");
        admin.create(Kind.RISK, rule, "ayşe");
        assertThrows(ConflictException.class, () -> admin.create(Kind.RISK, rule, "ayşe"));
        assertEquals(count + 1, repo().riskRules().size(), "kalıcı dizinden yeniden okunur");
        assertTrue(repo.riskRulesVersion().endsWith("+r1"));

        ObjectNode changed = rule.deepCopy();
        changed.put("description", "yeni");
        admin.update(Kind.RISK, "RR-X", changed, "ayşe");
        assertTrue(repo.riskRulesVersion().endsWith("+r2"));
        admin.delete(Kind.RISK, "RR-X", "ayşe");
        assertEquals(count, repo.riskRules().size());

        admin.reset(RuleRepository.RISKS, "ayşe");
        assertFalse(repo.customized(RuleRepository.RISKS));
        assertFalse(repo.riskRulesVersion().contains("+r"));
        assertTrue(Files.exists(tmp.resolve("history/changes.log")));
    }

    @Test
    void invalidInputIsRejectedWithoutWriting() {
        RuleRepository repo = repo();
        var admin = new RuleAdminService(repo, catalog);
        for (String bad : List.of(
                "{\"fact\":\"element.zone\",\"op\":\"eq\",\"value\":\"AY\"}",
                "{\"fact\":\"yok\",\"op\":\"eq\",\"value\":\"x\"}",
                "{\"fact\":\"element.name\",\"op\":\"matches\",\"value\":\"(\"}",
                "{\"all\":[]}")) {
            JsonNode rule = Json.tree("{\"id\":\"RR-Y\",\"order\":1,\"description\":\"d\",\"when\":" + bad
                    + ",\"then\":{\"impact\":{\"op\":\"set\",\"value\":3}}}");
            assertThrows(IllegalArgumentException.class, () -> admin.create(Kind.RISK, rule, "t"), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> admin.updateMethodology(
                Json.tree("{\"levels\":[{\"id\":\"LOW\",\"min\":1,\"max\":6}]}"), "t"));
        assertFalse(repo.customized(RuleRepository.RISKS));
        assertFalse(repo.customized(RuleRepository.METHODOLOGY));
    }

    @Test
    void conditionTextHandlesNesting() {
        var text = new ConditionText(catalog);
        String s = "([Öğe: bölge] şunlardan biri \"İnternet\", \"DMZ\" VEYA DEĞİL [Öğe: internete açık] evet) "
                + "VE [Öğe: ad] desene uyar \"\\botp\\b|\"\"giris\"\"\"";
        JsonNode parsed = text.parse(s);
        assertEquals("INTERNET", parsed.at("/all/0/any/0/value/0").asText());
        assertEquals(s, text.format(parsed));
        assertThrows(IllegalArgumentException.class, () -> text.parse("[Öğe: bölge] eşittir \"Ay\""));
        assertThrows(IllegalArgumentException.class, () -> text.parse("([Öğe: internete açık] evet"));
    }

    @Test
    void importPreviewsThenAppliesAndReportsRowErrors() throws IOException {
        RuleRepository repo = repo();
        var admin = new RuleAdminService(repo, catalog);
        int count = repo.threatRules().size();
        byte[] edited = edit(workbook.write(repo), sheet -> {
            sheet.getRow(1).getCell(4).setCellValue("Yeni başlık");
            sheet.shiftRows(3, sheet.getLastRowNum(), -1); // 2. kural silinir
        });
        var preview = admin.importData(workbook.read(edited), Mode.REPLACE, false, "t");
        assertEquals(List.of(), preview.errors());
        assertEquals(1, preview.sections().get(0).updated().size());
        assertEquals(1, preview.sections().get(0).deleted().size());
        assertEquals(count, repo.threatRules().size());

        byte[] broken = edit(edited, sheet -> sheet.getRow(1).getCell(9).setCellValue("[Olmayan alan] evet"));
        var failed = admin.importData(workbook.read(broken), Mode.REPLACE, true, "t");
        assertEquals(1, failed.errors().size(), failed.errors().toString());
        assertEquals(1, failed.sections().get(0).deleted().size(), "hatalı satır silinecekler arasında sayılmaz");
        assertFalse(failed.applied());

        assertTrue(admin.importData(workbook.read(edited), Mode.REPLACE, true, "t").applied());
        assertEquals(count - 1, repo.threatRules().size());
    }

    private static byte[] edit(byte[] content, Consumer<Sheet> change) throws IOException {
        try (Workbook wb = WorkbookFactory.create(new ByteArrayInputStream(content)); var out = new ByteArrayOutputStream()) {
            change.accept(wb.getSheet(RuleAdminService.SHEET_THREATS));
            wb.write(out);
            return out.toByteArray();
        }
    }
}
