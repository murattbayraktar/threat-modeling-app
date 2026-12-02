package com.bank.tm.app.web;

import com.bank.tm.app.config.TmProperties;
import com.bank.tm.app.export.RuleWorkbook;
import com.bank.tm.core.rules.RuleAdminService;
import com.bank.tm.core.rules.RuleRepository;
import com.bank.tm.core.service.NotFoundException;
import com.bank.tm.core.service.TmCore;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Kurallar ve risk metodolojisi: listeleme, tekil kayıt ekleme/güncelleme/silme, Excel ile toplu yükleme.
 * Okuma herkese açıktır; değişiklik tm.security.settings-admins listesindeki kullanıcılarla sınırlıdır (liste boşsa herkes).
 */
@RestController
@RequestMapping("/api/rules")
public class RulesController {

    private static final String USER = "X-User";
    private static final Map<String, String> SECTIONS = Map.of("threat", RuleRepository.THREATS,
            "risk", RuleRepository.RISKS, "methodology", RuleRepository.METHODOLOGY);

    private final TmCore core;
    private final List<String> admins;

    public RulesController(TmCore core, TmProperties props) {
        this.core = core;
        this.admins = props.security() == null || props.security().settingsAdmins() == null ? List.of() : props.security().settingsAdmins();
    }

    @GetMapping
    public Map<String, Object> rules(@RequestHeader(value = USER, required = false) String user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("threatRules", core.rules.document(RuleRepository.THREATS));
        m.put("riskRules", core.rules.document(RuleRepository.RISKS));
        m.put("methodology", core.rules.document(RuleRepository.METHODOLOGY));
        m.put("customized", Map.of("threat", core.rules.customized(RuleRepository.THREATS),
                "risk", core.rules.customized(RuleRepository.RISKS),
                "methodology", core.rules.customized(RuleRepository.METHODOLOGY)));
        m.put("catalog", Map.of("fields", core.ruleCatalog.fields(), "operators", core.ruleCatalog.operators(),
                "placeholders", core.ruleCatalog.placeholders()));
        m.put("loaded", Map.of("threatRules", core.rules.threatRules().size(), "riskRules", core.rules.riskRules().size()));
        m.put("canEdit", canEdit(CurrentUser.of(user)));
        return m;
    }

    /** Dosyalar sunucuda elle değiştirildiğinde yeniden yükler; hatalıysa önceki kurallar geçerli kalır. */
    @PostMapping("/reload")
    public Map<String, Object> reload(@RequestHeader(value = USER, required = false) String user) {
        core.rules.reload();
        return rules(user);
    }

    @PostMapping("/{kind}")
    public Map<String, Object> create(@PathVariable("kind") String kind, @RequestBody JsonNode rule,
                                      @RequestHeader(value = USER, required = false) String user) {
        core.ruleAdmin.create(kind(kind), rule, requireAdmin(user));
        return rules(user);
    }

    @PutMapping("/{kind}/{id}")
    public Map<String, Object> update(@PathVariable("kind") String kind, @PathVariable("id") String id,
                                      @RequestBody JsonNode rule, @RequestHeader(value = USER, required = false) String user) {
        if (!rule.isObject()) throw new IllegalArgumentException("Kural gövdesi bir nesne olmalı");
        core.ruleAdmin.update(kind(kind), id, rule, requireAdmin(user));
        return rules(user);
    }

    @DeleteMapping("/{kind}/{id}")
    public Map<String, Object> delete(@PathVariable("kind") String kind, @PathVariable("id") String id,
                                      @RequestHeader(value = USER, required = false) String user) {
        core.ruleAdmin.delete(kind(kind), id, requireAdmin(user));
        return rules(user);
    }

    @PutMapping("/methodology")
    public Map<String, Object> methodology(@RequestBody JsonNode body, @RequestHeader(value = USER, required = false) String user) {
        core.ruleAdmin.updateMethodology(body, requireAdmin(user));
        return rules(user);
    }

    /** section: threat | risk | methodology */
    @PostMapping("/{section}/reset")
    public Map<String, Object> reset(@PathVariable("section") String section, @RequestHeader(value = USER, required = false) String user) {
        String file = SECTIONS.get(section);
        if (file == null) throw new NotFoundException("Bilinmeyen bölüm: " + section);
        core.ruleAdmin.reset(file, requireAdmin(user));
        return rules(user);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export() {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"kurallar-ve-risk.xlsx\"")
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(new RuleWorkbook(core.ruleCatalog).write(core.rules));
    }

    /** apply=false: yalnızca önizleme. mode: MERGE (ekle/güncelle) | REPLACE (listeyi dosyadakiyle değiştir). */
    @PostMapping(value = "/import", consumes = "multipart/form-data")
    public RuleAdminService.ImportResult importFile(@RequestParam("file") MultipartFile file,
                                                    @RequestParam(value = "mode", defaultValue = "MERGE") String mode,
                                                    @RequestParam(value = "apply", defaultValue = "false") boolean apply,
                                                    @RequestHeader(value = USER, required = false) String user) throws IOException {
        String u = requireAdmin(user);
        var data = new RuleWorkbook(core.ruleCatalog).read(file.getBytes());
        return core.ruleAdmin.importData(data, RuleAdminService.Mode.valueOf(mode), apply, u);
    }

    private static RuleAdminService.Kind kind(String kind) {
        return switch (kind) {
            case "threat" -> RuleAdminService.Kind.THREAT;
            case "risk" -> RuleAdminService.Kind.RISK;
            default -> throw new NotFoundException("Bilinmeyen kural türü: " + kind);
        };
    }

    private boolean canEdit(String user) {
        return admins.isEmpty() || admins.contains(user);
    }

    private String requireAdmin(String header) {
        String user = CurrentUser.of(header);
        if (!canEdit(user)) throw new ForbiddenException("Kuralları değiştirme yetkiniz yok (" + user + ")");
        return user;
    }
}
