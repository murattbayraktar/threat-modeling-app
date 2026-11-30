package com.bank.tm.core.ingestion;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Yüklenen dosyaların içeriğe girmeden önce geçtiği güvenlik kapısı (docs: ithalat-ekranlari-ve-yukleme,
 * "Yükleme kuralları"). Yalnızca JDK kullanır. Antivirüs/CDR taraması bankanın standart aracıyla ayrıca yapılır;
 * bu sınıf onun yerine geçmez, biçim ve yapı doğrulaması yapar:
 * uzantı izin listesi, boyut, içerik imzası (magic), makro, parolalı dosya, zip bomb.
 */
public final class UploadGuard {

    /** Sonuç: ok değilse reason kullanıcıya gösterilir; warnings kaydı engellemez, durum mesajına yazılır. */
    public record Verdict(boolean ok, String reason, List<String> warnings) {
        static Verdict accept(List<String> warnings) {
            return new Verdict(true, null, warnings);
        }

        static Verdict reject(String reason) {
            return new Verdict(false, reason, List.of());
        }
    }

    public record Limits(long maxFileBytes, int maxZipEntries, long maxZipTotalBytes) {
        public static Limits defaults() {
            return new Limits(25L * 1024 * 1024, 500, 200L * 1024 * 1024);
        }
    }

    public static final Set<String> ALLOWED = Set.of("docx", "xlsx", "pdf", "png", "jpg", "jpeg", "md", "txt", "zip");
    private static final Set<String> MACRO_EXT = Set.of("docm", "xlsm", "xlsb", "pptm", "dotm", "xltm");
    private static final Set<String> ARCHIVE_EXT = Set.of("zip", "7z", "rar", "gz", "tgz", "tar", "bz2");

    private final Limits limits;

    public UploadGuard(Limits limits) {
        this.limits = limits == null ? Limits.defaults() : limits;
    }

    public Limits limits() {
        return limits;
    }

    /** Yol bileşenlerini atar ve dosya adını döndürür; geçersizse null. */
    public static String baseName(String rawName) {
        if (rawName == null) return null;
        String n = rawName.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1).strip();
        if (n.isEmpty() || n.length() > 255) return null;
        for (int i = 0; i < n.length(); i++) {
            if (Character.isISOControl(n.charAt(i))) return null;
        }
        return n;
    }

    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static boolean isArchiveName(String name) {
        return ARCHIVE_EXT.contains(extension(name));
    }

    /**
     * @param allowZip true ise .zip dosyası kabul edilir (üst düzey yükleme); ZIP içinden çıkan dosyalarda false
     *                 verilerek iç içe arşiv engellenir.
     */
    public Verdict check(String rawName, byte[] content, boolean allowZip) {
        String name = baseName(rawName);
        if (name == null) return Verdict.reject("Geçersiz dosya adı");
        String ext = extension(name);
        if (MACRO_EXT.contains(ext)) return Verdict.reject("Makro içeren Office dosyası kabul edilmez: ." + ext);
        if (ext.equals("zip") && !allowZip) return Verdict.reject("İç içe arşiv kabul edilmez");
        if (!ALLOWED.contains(ext)) {
            return Verdict.reject(ext.isEmpty() ? "Dosya uzantısı yok" : "Desteklenmeyen dosya türü: ." + ext);
        }
        if (content == null || content.length == 0) return Verdict.reject("Dosya boş");
        if (content.length > limits.maxFileBytes()) {
            return Verdict.reject("Dosya boyut sınırını aşıyor (" + limits.maxFileBytes() / (1024 * 1024) + " MB)");
        }
        return switch (ext) {
            case "docx" -> checkOoxml(content, "word/");
            case "xlsx" -> checkOoxml(content, "xl/");
            case "pdf" -> checkPdf(content);
            case "png" -> startsWith(content, 0x89, 0x50, 0x4E, 0x47) ? Verdict.accept(List.of())
                    : Verdict.reject("Dosya içeriği .png ile uyuşmuyor");
            case "jpg", "jpeg" -> startsWith(content, 0xFF, 0xD8, 0xFF) ? Verdict.accept(List.of())
                    : Verdict.reject("Dosya içeriği ." + ext + " ile uyuşmuyor");
            case "md", "txt" -> hasNul(content) ? Verdict.reject("Metin dosyası ikili içerik barındırıyor")
                    : Verdict.accept(List.of());
            case "zip" -> startsWith(content, 0x50, 0x4B, 0x03, 0x04) ? Verdict.accept(List.of())
                    : Verdict.reject("Dosya içeriği .zip ile uyuşmuyor");
            default -> Verdict.reject("Desteklenmeyen dosya türü: ." + ext);
        };
    }

    private Verdict checkOoxml(byte[] c, String mainFolder) {
        if (startsWith(c, 0xD0, 0xCF, 0x11, 0xE0)) {
            return Verdict.reject("Parola korumalı (şifreli) Office dosyası kabul edilmez");
        }
        if (!startsWith(c, 0x50, 0x4B, 0x03, 0x04)) return Verdict.reject("Dosya geçerli bir Office (OOXML) dosyası değil");
        boolean contentTypes = false;
        boolean mainPart = false;
        long total = 0;
        int count = 0;
        byte[] buf = new byte[8192];
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(c))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (++count > 10_000) return Verdict.reject("Dosya yapısı olağan dışı (çok fazla parça)");
                String n = e.getName();
                String lower = n.toLowerCase(Locale.ROOT);
                if (lower.endsWith("vbaproject.bin")) return Verdict.reject("Makro (VBA) içeren Office dosyası kabul edilmez");
                if (n.equals("[Content_Types].xml")) contentTypes = true;
                if (n.startsWith(mainFolder)) mainPart = true;
                int r;
                while ((r = zin.read(buf)) > 0) {
                    total += r;
                    if (total > limits.maxZipTotalBytes()) {
                        return Verdict.reject("Açılmış boyut sınırı aşıldı (zip bomb şüphesi)");
                    }
                }
            }
        } catch (ZipException e) {
            return Verdict.reject("Dosya bozuk veya parola korumalı: " + e.getMessage());
        } catch (IOException e) {
            return Verdict.reject("Dosya okunamadı: " + e.getMessage());
        }
        if (!contentTypes || !mainPart) return Verdict.reject("Dosya geçerli bir Office (OOXML) dosyası değil");
        return Verdict.accept(List.of());
    }

    private Verdict checkPdf(byte[] c) {
        int head = Math.min(c.length, 1024);
        if (indexOf(c, "%PDF-".getBytes(StandardCharsets.ISO_8859_1), 0, head) < 0) {
            return Verdict.reject("Dosya içeriği .pdf ile uyuşmuyor");
        }
        if (indexOf(c, "/Encrypt".getBytes(StandardCharsets.ISO_8859_1), 0, c.length) >= 0) {
            return Verdict.reject("Parola korumalı (şifreli) PDF kabul edilmez");
        }
        List<String> warnings = new ArrayList<>();
        for (String active : List.of("/JavaScript", "/JS", "/Launch", "/EmbeddedFile")) {
            if (indexOf(c, active.getBytes(StandardCharsets.ISO_8859_1), 0, c.length) >= 0) {
                warnings.add("PDF etkin içerik barındırıyor (" + active + "); yalnızca metin çıkarılır");
                break;
            }
        }
        return Verdict.accept(warnings);
    }

    private static boolean startsWith(byte[] c, int... magic) {
        if (c.length < magic.length) return false;
        for (int i = 0; i < magic.length; i++) {
            if ((c[i] & 0xFF) != magic[i]) return false;
        }
        return true;
    }

    private static boolean hasNul(byte[] c) {
        int n = Math.min(c.length, 8192);
        for (int i = 0; i < n; i++) {
            if (c[i] == 0) return true;
        }
        return false;
    }

    static int indexOf(byte[] data, byte[] needle, int from, int to) {
        int last = Math.min(to, data.length) - needle.length;
        outer:
        for (int i = from; i <= last; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (data[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }
}
