package com.bank.tm.core.rag.ingest;

import com.bank.tm.core.rag.KnowledgeChunk;
import com.bank.tm.core.util.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

/** JSONL okuma/yazma yardımcıları. Yazma geçici dosya + atomik taşıma ile yapılır (yarım dosya okunmaz). */
final class JsonlFiles {

    private JsonlFiles() {
    }

    static List<KnowledgeChunk> read(Path file) {
        List<KnowledgeChunk> out = new ArrayList<>();
        if (!Files.exists(file)) return out;
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) continue;
                try {
                    out.add(Json.read(line, KnowledgeChunk.class));
                } catch (RuntimeException ignored) {
                    // bozuk satır: KnowledgeBase yükleme uyarısı olarak raporlar
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    static void write(Path file, List<KnowledgeChunk> chunks) {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
            StringBuilder sb = new StringBuilder();
            for (KnowledgeChunk c : chunks) sb.append(Json.write(c)).append('\n');
            Files.writeString(tmp, sb.toString(), StandardCharsets.UTF_8);
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException e) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String sha256(Path file) {
        try {
            return sha256(Files.readAllBytes(file));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Zenginleştirmeye esas olan içerik özeti (id + kaynak + başlık + metin + mitigation). */
    static String contentHash(KnowledgeChunk c) {
        String s = c.id() + "|" + c.source() + "|" + c.title() + "|" + c.text() + "|" + c.mitigation();
        return sha256(s.getBytes(StandardCharsets.UTF_8)).substring(0, 16);
    }
}
