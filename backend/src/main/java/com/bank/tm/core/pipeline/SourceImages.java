package com.bank.tm.core.pipeline;

import java.util.List;

/**
 * İncelemeye eklenen kaynak görselleri (PDF sayfaları, görsel dosyalar). Tarayıcıda küçültülmüş JPEG olarak gelir.
 * omitted: sınır nedeniyle gönderilmeyen sayfa/görsel sayısı.
 */
public record SourceImages(List<Image> images, int omitted) {

    /** fileIndex: yükleme sırasındaki dosya (0 tabanlı), page: o dosyadaki sayfa (1 tabanlı). */
    public record Image(int fileIndex, int page, byte[] jpeg) {
    }

    private static final int MAX_BYTES = 1_500_000;

    public static SourceImages none() {
        return new SourceImages(List.of(), 0);
    }

    public void validate(int maxImages, int fileCount) {
        if (images.size() > maxImages) {
            throw new IllegalArgumentException("En fazla " + maxImages + " kaynak görsel gönderilebilir.");
        }
        for (Image i : images) {
            byte[] b = i.jpeg();
            boolean jpeg = b != null && b.length > 3 && b.length <= MAX_BYTES
                    && (b[0] & 0xff) == 0xff && (b[1] & 0xff) == 0xd8 && (b[2] & 0xff) == 0xff;
            if (!jpeg || i.fileIndex() < 0 || i.fileIndex() >= fileCount || i.page() < 1 || i.page() > 9999) {
                throw new IllegalArgumentException("Görsel verisi geçersiz veya izin verilen boyutu aşıyor.");
            }
        }
    }
}
