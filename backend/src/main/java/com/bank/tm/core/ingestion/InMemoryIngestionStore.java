package com.bank.tm.core.ingestion;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Testler için bellek içi uygulama. Eşzamanlı kullanım için yöntemler senkronizedir. */
public class InMemoryIngestionStore implements IngestionStore {

    private final Map<String, IngestionJob> jobs = new LinkedHashMap<>();
    private final Map<String, IngestionFile> files = new LinkedHashMap<>();
    private final List<IngestionEvent> events = new ArrayList<>();

    @Override
    public synchronized void insertJob(IngestionJob job) {
        jobs.put(job.id(), job);
    }

    @Override
    public synchronized void touchJob(String jobId, Instant at) {
        IngestionJob j = jobs.get(jobId);
        if (j != null) jobs.put(jobId, new IngestionJob(j.id(), j.kind(), j.createdBy(), j.note(), j.createdAt(), at));
    }

    @Override
    public synchronized Optional<IngestionJob> findJob(String id) {
        return Optional.ofNullable(jobs.get(id));
    }

    @Override
    public synchronized List<IngestionJob> listJobs() {
        List<IngestionJob> l = new ArrayList<>(jobs.values());
        l.sort(Comparator.comparing(IngestionJob::createdAt).reversed());
        return l;
    }

    @Override
    public synchronized void insertFile(IngestionFile file) {
        files.put(file.id(), file);
    }

    @Override
    public synchronized void updateFile(IngestionFile file) {
        files.put(file.id(), file);
    }

    @Override
    public synchronized Optional<IngestionFile> findFile(String id) {
        return Optional.ofNullable(files.get(id));
    }

    @Override
    public synchronized List<IngestionFile> listFiles(String jobId) {
        return files.values().stream().filter(f -> f.jobId().equals(jobId))
                .sorted(Comparator.comparing(IngestionFile::createdAt)).toList();
    }

    @Override
    public synchronized List<IngestionFile> listFilesByStatus(IngestionStatus status) {
        return files.values().stream().filter(f -> f.status() == status)
                .sorted(Comparator.comparing(IngestionFile::createdAt)).toList();
    }

    @Override
    public synchronized Optional<IngestionFile> findContentOwner(String sha256) {
        return files.values().stream()
                .filter(f -> sha256.equals(f.sha256()) && f.status().occupiesContent())
                .min(Comparator.comparing(IngestionFile::createdAt));
    }

    @Override
    public synchronized void insertEvent(IngestionEvent event) {
        events.add(event);
    }

    @Override
    public synchronized List<IngestionEvent> listEvents(String jobId) {
        return events.stream().filter(e -> e.jobId().equals(jobId)).toList();
    }
}
