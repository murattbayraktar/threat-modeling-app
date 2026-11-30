package com.bank.tm.app.web;

import com.bank.tm.app.config.TmProperties;
import com.bank.tm.core.rag.RetrievedChunk;
import com.bank.tm.core.rag.Retriever;
import com.bank.tm.core.service.TmCore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Bilgi tabanı: LLM'e gitmeden arama (RAG'in getirme katmanı). */
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {

    private final TmCore core;
    private final List<String> admins;

    public KnowledgeController(TmCore core, TmProperties props) {
        this.core = core;
        this.admins = props.security() == null || props.security().settingsAdmins() == null ? List.of() : props.security().settingsAdmins();
    }

    private void requireAdmin(String header) {
        String user = CurrentUser.of(header);
        if (!admins.isEmpty() && !admins.contains(user)) throw new ForbiddenException("Bilgi tabanı yönetimi için yetkiniz yok (" + user + ")");
    }

    /** Global ham dosyaların yüklenme/zenginleştirme durumu. */
    @GetMapping("/global/status")
    public Map<String, Object> globalStatus() {
        if (core.globalSeed == null) return Map.of("enabled", false);
        Map<String, Object> m = new LinkedHashMap<>(core.globalSeed.status());
        m.put("enabled", true);
        return m;
    }

    /** Ham dosyaları yeniden tarar (değişenleri normalize eder); enrich=true ise ardından zenginleştirir. */
    @PostMapping("/global/seed")
    public Map<String, Object> globalSeed(@RequestParam(value = "enrich", defaultValue = "true") boolean enrich,
                                          @RequestHeader(value = "X-User", required = false) String user) {
        requireAdmin(user);
        if (core.globalSeed == null) throw new IllegalStateException("Global yükleme bu ortamda tanımlı değil");
        core.globalSeed.start(enrich);
        return globalStatus();
    }

    /** Yalnızca zenginleştirme (bekleyen kayıtlar). */
    @PostMapping("/global/enrich")
    public Map<String, Object> globalEnrich(@RequestHeader(value = "X-User", required = false) String user) {
        requireAdmin(user);
        if (core.globalSeed == null) throw new IllegalStateException("Global yükleme bu ortamda tanımlı değil");
        core.globalSeed.startEnrich();
        return globalStatus();
    }

    @GetMapping("/sources")
    public Map<String, Object> sources() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("mode", core.retriever.mode());
        m.put("counts", core.knowledgeBase.countsBySource());
        m.put("scopes", core.knowledgeBase.countsByScope());
        m.put("total", core.knowledgeBase.all().size());
        m.put("warnings", core.knowledgeBase.loadWarnings());
        return m;
    }

    @GetMapping("/search")
    public List<RetrievedChunk> search(@RequestParam("q") String q,
                                       @RequestParam(value = "sources", required = false) List<String> sources,
                                       @RequestParam(value = "tags", required = false) List<String> tags,
                                       @RequestParam(value = "k", defaultValue = "8") int k) {
        return core.retriever.search(new Retriever.Query(q, tags == null ? Set.of() : Set.copyOf(tags),
                sources == null || sources.isEmpty() ? null : Set.copyOf(sources), Math.min(Math.max(k, 1), 30), 0));
    }

    @PostMapping("/reload")
    public Map<String, Object> reload() {
        core.knowledgeBase.reload();
        core.retriever.rebuild();
        return sources();
    }
}
