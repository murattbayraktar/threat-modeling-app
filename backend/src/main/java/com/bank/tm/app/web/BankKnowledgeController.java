package com.bank.tm.app.web;

import com.bank.tm.app.config.TmProperties;
import com.bank.tm.core.rag.ingest.BankReviewIngestService;
import com.bank.tm.core.service.TmCore;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bankaya özel geçmiş review'ların bilgi tabanına alınması: yükle -> önizleme -> onayla/reddet -> geri al.
 * Bu veri gizlidir; tüm uçlar tm.security.settings-admins listesindeki kullanıcılarla sınırlıdır (liste boşsa herkes).
 */
@RestController
@RequestMapping("/api/knowledge/bank")
public class BankKnowledgeController {

    private static final String USER = "X-User";

    private final TmCore core;
    private final List<String> admins;

    public BankKnowledgeController(TmCore core, TmProperties props) {
        this.core = core;
        this.admins = props.security() == null || props.security().settingsAdmins() == null ? List.of() : props.security().settingsAdmins();
    }

    private String requireAdmin(String header) {
        String user = CurrentUser.of(header);
        if (!admins.isEmpty() && !admins.contains(user)) throw new ForbiddenException("Banka bilgi tabanı yönetimi için yetkiniz yok (" + user + ")");
        return user;
    }

    private BankReviewIngestService svc() {
        if (core.bankIngest == null) throw new IllegalStateException("Banka geçmiş review yükleme bu ortamda tanımlı değil");
        return core.bankIngest;
    }

    @GetMapping("/jobs")
    public List<BankReviewIngestService.Job> jobs(@RequestHeader(value = USER, required = false) String user) {
        requireAdmin(user);
        return svc().list();
    }

    @GetMapping("/jobs/{id}")
    public BankReviewIngestService.Job job(@PathVariable("id") String id, @RequestHeader(value = USER, required = false) String user) {
        requireAdmin(user);
        return svc().get(id);
    }

    @PostMapping(value = "/reviews", consumes = "multipart/form-data")
    public BankReviewIngestService.Job upload(@RequestParam("files") List<MultipartFile> files,
                                              @RequestParam(value = "project", required = false) String project,
                                              @RequestParam(value = "reviewDate", required = false) String reviewDate,
                                              @RequestHeader(value = USER, required = false) String user) throws IOException {
        String u = requireAdmin(user);
        List<BankReviewIngestService.Upload> uploads = new ArrayList<>();
        for (MultipartFile f : files) {
            if (f.isEmpty()) continue;
            uploads.add(new BankReviewIngestService.Upload(f.getOriginalFilename() == null ? "dosya" : f.getOriginalFilename(),
                    f.getContentType(), f.getBytes()));
        }
        return svc().submit(uploads, project, reviewDate, u);
    }

    /** Gövde: kullanıcının düzenlediği kayıtlar (selected=true olanlar yayınlanır). */
    @PostMapping("/jobs/{id}/approve")
    public BankReviewIngestService.Job approve(@PathVariable("id") String id,
                                               @RequestBody(required = false) Map<String, List<BankReviewIngestService.Rec>> body,
                                               @RequestHeader(value = USER, required = false) String user) {
        requireAdmin(user);
        return svc().approve(id, body == null ? null : body.get("records"));
    }

    @PostMapping("/jobs/{id}/reject")
    public BankReviewIngestService.Job reject(@PathVariable("id") String id, @RequestHeader(value = USER, required = false) String user) {
        requireAdmin(user);
        return svc().reject(id);
    }

    /** Yayınlanmış yüklemeyi bilgi tabanından kaldırır. */
    @DeleteMapping("/jobs/{id}")
    public BankReviewIngestService.Job revoke(@PathVariable("id") String id, @RequestHeader(value = USER, required = false) String user) {
        requireAdmin(user);
        return svc().revoke(id);
    }
}
