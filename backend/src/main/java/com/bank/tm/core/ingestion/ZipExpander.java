package com.bank.tm.core.ingestion;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Toplu yüklemedeki ZIP'i güvenli biçimde açar: dosya sayısı ve açılmış boyut sınırı (zip bomb), yol gezintisi
 * (../ ve mutlak yol), iç içe arşiv, gizli sistem dosyaları. Sınır aşılırsa tüm ZIP reddedilir
 * ({@link IllegalArgumentException}); tek tek sorunlu girdiler reddedildi işaretiyle listede kalır.
 */
public final class ZipExpander {

    /** reject doluysa girdi reddedilir ve content boştur. */
    public record Entry(String path, byte[] content, String reject) {
    }

    private final UploadGuard.Limits limits;

    public ZipExpander(UploadGuard.Limits limits) {
        this.limits = limits;
    }

    public List<Entry> expand(byte[] zip) {
        List<Entry> out = new ArrayList<>();
        long total = 0;
        int count = 0;
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String path = e.getName().replace('\\', '/');
                if (skip(path)) continue;
                if (++count > limits.maxZipEntries()) {
                    throw new IllegalArgumentException("ZIP en çok " + limits.maxZipEntries() + " dosya içerebilir");
                }
                String bad = badPath(path);
                if (bad == null && UploadGuard.isArchiveName(path)) bad = "İç içe arşiv kabul edilmez";
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                long entryBytes = 0;
                int r;
                boolean tooBig = false;
                while ((r = zin.read(buf)) > 0) {
                    total += r;
                    entryBytes += r;
                    if (total > limits.maxZipTotalBytes()) {
                        throw new IllegalArgumentException("ZIP açılmış boyut sınırını aşıyor (zip bomb şüphesi)");
                    }
                    if (!tooBig && entryBytes > limits.maxFileBytes()) {
                        tooBig = true;
                        bos.reset();
                    }
                    if (!tooBig) bos.write(buf, 0, r);
                }
                if (bad == null && tooBig) {
                    bad = "Dosya boyut sınırını aşıyor (" + limits.maxFileBytes() / (1024 * 1024) + " MB)";
                }
                out.add(bad != null ? new Entry(path, new byte[0], bad) : new Entry(path, bos.toByteArray(), null));
            }
        } catch (ZipException e) {
            throw new IllegalArgumentException("ZIP bozuk veya parola korumalı: " + e.getMessage());
        } catch (IOException e) {
            throw new IllegalArgumentException("ZIP okunamadı: " + e.getMessage());
        }
        return out;
    }

    private static boolean skip(String path) {
        String base = path.substring(path.lastIndexOf('/') + 1);
        return path.startsWith("__MACOSX/") || path.contains("/__MACOSX/") || base.equals(".DS_Store")
                || base.equalsIgnoreCase("Thumbs.db") || base.startsWith("~$");
    }

    private static String badPath(String path) {
        if (path.startsWith("/") || path.matches("^[A-Za-z]:.*")) return "Mutlak yol içeren ZIP girdisi reddedildi";
        for (String seg : path.split("/")) {
            if (seg.equals("..")) return "Yol gezintisi (../) içeren ZIP girdisi reddedildi";
        }
        return null;
    }
}
