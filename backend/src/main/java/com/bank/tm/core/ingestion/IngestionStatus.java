package com.bank.tm.core.ingestion;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Yüklenen bir dosyanın bilgi tabanına giriş yolculuğundaki durumu (docs: bilgi-tabani-ithalat-plani, "Durum modeli").
 * <pre>
 * UPLOADED → PARSED → STRUCTURED → MASKED → VERIFIED → INDEXED
 * </pre>
 * Her aşamada FAILED, ayrıca gen AI ortamı gibi dış bir hizmete ulaşılamadığında WAITING olabilir.
 * REJECTED (yükleme kuralı veya analist reddi) ve DUPLICATE (aynı içerik zaten var) son durumlardır.
 */
public enum IngestionStatus {
    UPLOADED, WAITING, PARSED, STRUCTURED, MASKED, VERIFIED, INDEXED, FAILED, REJECTED, DUPLICATE;

    private static final Map<IngestionStatus, Set<IngestionStatus>> NEXT = new EnumMap<>(IngestionStatus.class);

    static {
        NEXT.put(UPLOADED, EnumSet.of(PARSED, WAITING, FAILED));
        NEXT.put(WAITING, EnumSet.of(UPLOADED, PARSED, STRUCTURED, MASKED, FAILED));
        NEXT.put(PARSED, EnumSet.of(STRUCTURED, WAITING, FAILED));
        NEXT.put(STRUCTURED, EnumSet.of(MASKED, WAITING, FAILED));
        NEXT.put(MASKED, EnumSet.of(VERIFIED, REJECTED, FAILED));
        NEXT.put(VERIFIED, EnumSet.of(INDEXED, REJECTED, FAILED));
        NEXT.put(FAILED, EnumSet.of(UPLOADED));
        NEXT.put(INDEXED, EnumSet.noneOf(IngestionStatus.class));
        NEXT.put(REJECTED, EnumSet.noneOf(IngestionStatus.class));
        NEXT.put(DUPLICATE, EnumSet.noneOf(IngestionStatus.class));
    }

    public boolean canMoveTo(IngestionStatus target) {
        return NEXT.get(this).contains(target);
    }

    public Set<IngestionStatus> next() {
        return Set.copyOf(NEXT.get(this));
    }

    public boolean terminal() {
        return NEXT.get(this).isEmpty();
    }

    /**
     * Aynı içerik (SHA-256) tekrar yüklenirse "zaten var" sayılması için gereken durumlar: başarısız, reddedilmiş
     * veya zaten tekrar olarak işaretlenmiş kayıtlar içerik sahibi sayılmaz; yeniden yüklenebilir.
     */
    public boolean occupiesContent() {
        return this != FAILED && this != REJECTED && this != DUPLICATE;
    }
}
