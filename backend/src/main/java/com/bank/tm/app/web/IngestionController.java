package com.bank.tm.app.web;

import com.bank.tm.core.ingestion.IngestionEvent;
import com.bank.tm.core.ingestion.IngestionFile;
import com.bank.tm.core.ingestion.IngestionStatus;
import com.bank.tm.core.ingestion.ReviewIngestionService;
import com.bank.tm.core.ingestion.ReviewIngestionService.BatchRequest;
import com.bank.tm.core.ingestion.ReviewIngestionService.JobSummary;
import com.bank.tm.core.ingestion.ReviewIngestionService.JobView;
import com.bank.tm.core.ingestion.ReviewIngestionService.PrecheckItem;
import com.bank.tm.core.ingestion.ReviewIngestionService.PrecheckResult;
import com.bank.tm.core.ingestion.ReviewIngestionService.UploadItem;
import com.bank.tm.core.util.Json;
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

/** Geçmiş review ithalatı: toplu yükleme, tekrar ön kontrolü, iş ve dosya durumu (ekranlar R1-R4). */
@RestController
@RequestMapping("/api/ingestion")
public class IngestionController {

    private static final String USER = "X-User";

    private final ReviewIngestionService ingestion;

    public IngestionController(ReviewIngestionService ingestion) {
        this.ingestion = ingestion;
    }

    /**
     * Çok parçalı yükleme. {@code meta}: {@link BatchRequest} JSON'u ({"note", "defaults", "files": {ad: üstveri}});
     * {@code files}: dosyalar (ZIP olabilir).
     */
    @PostMapping(value = "/review-batches", consumes = "multipart/form-data")
    public JobView createBatch(@RequestParam("meta") String metaJson,
                               @RequestParam("files") List<MultipartFile> files,
                               @RequestHeader(value = USER, required = false) String user) throws IOException {
        BatchRequest meta;
        try {
            meta = Json.read(metaJson, BatchRequest.class);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("meta alanı geçerli bir JSON değil");
        }
        List<UploadItem> items = new ArrayList<>();
        for (MultipartFile f : files) {
            String name = f.getOriginalFilename() == null ? "dosya" : f.getOriginalFilename();
            items.add(new UploadItem(name, f.getContentType(), f.getBytes()));
        }
        return ingestion.createBatch(CurrentUser.of(user), meta, items);
    }

    /** Sihirbaz adım 1: istemcide hesaplanan SHA-256 ile tekrar kontrolü (dosya gönderilmez). */
    @PostMapping("/precheck")
    public List<PrecheckResult> precheck(@RequestBody List<PrecheckItem> items) {
        return ingestion.precheck(items);
    }

    @GetMapping("/jobs")
    public List<JobSummary> jobs() {
        return ingestion.jobs();
    }

    @GetMapping("/jobs/{id}")
    public JobView job(@PathVariable String id) {
        return ingestion.job(id);
    }

    @GetMapping("/jobs/{id}/events")
    public List<IngestionEvent> events(@PathVariable String id) {
        return ingestion.events(id);
    }

    @GetMapping("/files")
    public List<IngestionFile> files(@RequestParam("status") IngestionStatus status) {
        return ingestion.filesByStatus(status);
    }

    @GetMapping("/files/{id}")
    public IngestionFile file(@PathVariable String id) {
        return ingestion.file(id);
    }
}
