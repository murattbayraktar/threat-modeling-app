package com.bank.tm.core.rag;

import com.bank.tm.core.util.Json;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Bir veya daha fazla dizindeki *.jsonl dosyalarını yükler. Her satır bir {@link KnowledgeChunk}.
 * Dizinler sırayla okunur; sonraki dizindeki aynı id'li kayıt öncekini geçersiz kılar (ör. zenginleştirilmiş
 * kayıt ham kaydın yerine geçer). Aynı dizin içinde tekrar eden id uyarı olarak raporlanır. Olmayan dizin atlanır.
 */
public class KnowledgeBase {

    private final List<Path> dirs;
    private volatile List<KnowledgeChunk> chunks = List.of();
    private volatile Map<String, KnowledgeChunk> byId = Map.of();
    private volatile List<String> loadWarnings = List.of();

    public KnowledgeBase(Path dir) {
        this(List.of(dir));
    }

    public KnowledgeBase(List<Path> dirs) {
        this.dirs = List.copyOf(dirs);
        reload();
    }

    public List<Path> dirs() { return dirs; }

    public synchronized void reload() {
        Map<String, KnowledgeChunk> map = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) continue;
            Map<String, Boolean> seenInDir = new LinkedHashMap<>();
            try (Stream<Path> files = Files.list(dir)) {
                for (Path f : files.filter(p -> p.toString().endsWith(".jsonl")).sorted().toList()) {
                    int lineNo = 0;
                    for (String line : Files.readAllLines(f)) {
                        lineNo++;
                        if (line.isBlank()) continue;
                        try {
                            KnowledgeChunk c = Json.read(line, KnowledgeChunk.class);
                            if (c.id() == null || seenInDir.put(c.id(), true) != null) {
                                warnings.add(f.getFileName() + ":" + lineNo + " id eksik veya tekrar ediyor");
                                continue;
                            }
                            map.put(c.id(), c);
                        } catch (RuntimeException e) {
                            warnings.add(f.getFileName() + ":" + lineNo + " okunamadı: " + e.getMessage());
                        }
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException("Bilgi tabanı okunamadı: " + dir, e);
            }
        }
        chunks = List.copyOf(map.values());
        byId = map;
        loadWarnings = List.copyOf(warnings);
    }

    public List<KnowledgeChunk> all() { return chunks; }

    public Optional<KnowledgeChunk> get(String id) { return Optional.ofNullable(byId.get(id)); }

    public List<String> loadWarnings() { return loadWarnings; }

    public Map<String, Long> countsBySource() {
        Map<String, Long> m = new LinkedHashMap<>();
        chunks.forEach(c -> m.merge(c.source(), 1L, Long::sum));
        return m;
    }

    public Map<String, Long> countsByScope() {
        Map<String, Long> m = new LinkedHashMap<>();
        chunks.forEach(c -> m.merge(c.scope(), 1L, Long::sum));
        return m;
    }
}
