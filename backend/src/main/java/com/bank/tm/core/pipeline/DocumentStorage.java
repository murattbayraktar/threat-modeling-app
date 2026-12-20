package com.bank.tm.core.pipeline;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;

/** Yüklenen dosyaları dosya sisteminde saklar: {root}/{reviewId}/{docKey}-{güvenli ad}. */
public class DocumentStorage {

    private final Path root;

    public DocumentStorage(Path root) {
        this.root = root;
    }

    /** Yüklenen tüm inceleme klasörlerini siler. */
    public void deleteAll() {
        if (!Files.isDirectory(root)) return;
        try (Stream<Path> children = Files.list(root)) {
            for (Path child : children.toList()) {
                try (Stream<Path> s = Files.walk(child)) {
                    s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public String save(String reviewId, String docKey, String fileName, byte[] content) {
        try {
            Path dir = root.resolve(reviewId);
            Files.createDirectories(dir);
            String safe = fileName.replaceAll("[^\\p{L}\\p{N}._-]", "_");
            Path file = dir.resolve(docKey + "-" + safe);
            Files.write(file, content);
            return root.relativize(file).toString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static final String IMAGE_DIR = "source-images";
    private static final String OMITTED_FILE = "omitted";

    /** Kaynak görseller {root}/{reviewId}/source-images/ altında; dosya adı yükleme sırasını korur. */
    public void saveSourceImages(String reviewId, SourceImages images) {
        if (images.images().isEmpty()) return;
        try {
            Path dir = root.resolve(reviewId).resolve(IMAGE_DIR);
            Files.createDirectories(dir);
            for (SourceImages.Image i : images.images()) {
                Files.write(dir.resolve(String.format("%03d-%04d.jpg", i.fileIndex() + 1, i.page())), i.jpeg());
            }
            Files.writeString(dir.resolve(OMITTED_FILE), String.valueOf(images.omitted()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<String> sourceImageDataUrls(String reviewId) {
        Path dir = root.resolve(reviewId).resolve(IMAGE_DIR);
        if (!Files.isDirectory(dir)) return List.of();
        try (Stream<Path> files = Files.list(dir)) {
            List<String> urls = new ArrayList<>();
            for (Path f : files.filter(f -> f.toString().endsWith(".jpg")).sorted().toList()) {
                urls.add("data:image/jpeg;base64," + Base64.getEncoder().encodeToString(Files.readAllBytes(f)));
            }
            return urls;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public int omittedSourceImages(String reviewId) {
        Path file = root.resolve(reviewId).resolve(IMAGE_DIR).resolve(OMITTED_FILE);
        if (!Files.exists(file)) return 0;
        try {
            return Integer.parseInt(Files.readString(file).strip());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public byte[] read(String relativePath) {
        try {
            Path p = root.resolve(relativePath).normalize();
            if (!p.startsWith(root.normalize())) throw new IllegalArgumentException("Geçersiz yol");
            return Files.readAllBytes(p);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
