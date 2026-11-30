package com.bank.tm.core;

import com.bank.tm.core.ingestion.UploadGuard;
import com.bank.tm.core.ingestion.ZipExpander;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.bank.tm.core.IngestionTestSupport.docx;
import static com.bank.tm.core.IngestionTestSupport.docxWithMacro;
import static com.bank.tm.core.IngestionTestSupport.pdf;
import static com.bank.tm.core.IngestionTestSupport.text;
import static com.bank.tm.core.IngestionTestSupport.zip;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class UploadGuardTest {

    private final UploadGuard guard = new UploadGuard(UploadGuard.Limits.defaults());

    @Test
    void acceptsPlainFormats() {
        assertTrue(guard.check("review.docx", docx("merhaba"), false).ok());
        assertTrue(guard.check("liste.md", text("# Başlık"), false).ok());
        assertTrue(guard.check("not.txt", text("düz metin"), false).ok());
        assertTrue(guard.check("tasarim.pdf", pdf("1 0 obj <<>> endobj"), false).ok());
        assertTrue(guard.check("sema.png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 1}, false).ok());
        assertTrue(guard.check("foto.JPG", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1}, false).ok());
    }

    @Test
    void rejectsMacroOffice() {
        UploadGuard.Verdict v = guard.check("review.docx", docxWithMacro(), false);
        assertFalse(v.ok());
        assertTrue(v.reason().contains("Makro"));
        assertFalse(guard.check("review.docm", docx("x"), false).ok());
        assertFalse(guard.check("tablo.xlsm", docx("x"), false).ok());
    }

    @Test
    void rejectsPasswordProtectedOfficeAndPdf() {
        byte[] ole = new byte[64];
        ole[0] = (byte) 0xD0;
        ole[1] = (byte) 0xCF;
        ole[2] = 0x11;
        ole[3] = (byte) 0xE0;
        UploadGuard.Verdict office = guard.check("gizli.docx", ole, false);
        assertFalse(office.ok());
        assertTrue(office.reason().contains("Parola"));

        UploadGuard.Verdict pdf = guard.check("gizli.pdf", pdf("trailer << /Encrypt 5 0 R >>"), false);
        assertFalse(pdf.ok());
        assertTrue(pdf.reason().contains("Parola"));
    }

    @Test
    void warnsOnActivePdfContentButAccepts() {
        UploadGuard.Verdict v = guard.check("a.pdf", pdf("<< /JavaScript (app.alert(1)) >>"), false);
        assertTrue(v.ok());
        assertEquals(1, v.warnings().size());
    }

    @Test
    void rejectsContentThatDoesNotMatchExtension() {
        assertFalse(guard.check("a.docx", text("düz metin"), false).ok());
        assertFalse(guard.check("a.docx", zip(Map.of("x.txt", new byte[]{1})), false).ok());
        assertFalse(guard.check("a.pdf", text("pdf değil"), false).ok());
        assertFalse(guard.check("a.png", text("png değil"), false).ok());
        assertFalse(guard.check("a.txt", new byte[]{'a', 0, 'b'}, false).ok());
    }

    @Test
    void rejectsByNameAndSize() {
        assertFalse(guard.check("calistir.exe", new byte[]{1}, false).ok());
        assertFalse(guard.check("uzantisiz", new byte[]{1}, false).ok());
        assertFalse(guard.check("bos.txt", new byte[0], false).ok());
        assertFalse(guard.check("..\\..\\", new byte[]{1}, false).ok());
        UploadGuard small = new UploadGuard(new UploadGuard.Limits(10, 5, 100));
        assertFalse(small.check("buyuk.txt", text("bu metin on bayttan uzun"), false).ok());
        // .zip yalnızca üst düzeyde kabul edilir
        assertTrue(guard.check("paket.zip", zip(Map.of("a.txt", text("a"))), true).ok());
        assertFalse(guard.check("paket.zip", zip(Map.of("a.txt", text("a"))), false).ok());
    }

    @Test
    void stripsPathFromFileName() {
        assertEquals("review.docx", UploadGuard.baseName("C:\\Users\\x\\review.docx"));
        assertEquals("review.docx", UploadGuard.baseName("klasor/review.docx"));
        assertNull(UploadGuard.baseName("   "));
    }

    @Test
    void detectsZipBombInsideOffice() {
        byte[] big = new byte[2000];
        Map<String, byte[]> m = new LinkedHashMap<>();
        m.put("[Content_Types].xml", text("<Types/>"));
        m.put("word/document.xml", big);
        UploadGuard tight = new UploadGuard(new UploadGuard.Limits(1_000_000, 10, 500));
        UploadGuard.Verdict v = tight.check("bomba.docx", zip(m), false);
        assertFalse(v.ok());
        assertTrue(v.reason().contains("zip bomb"));
    }

    @Test
    void expanderSkipsNoiseAndFlagsUnsafeEntries() {
        Map<String, byte[]> m = new LinkedHashMap<>();
        m.put("iyi/review.txt", text("içerik"));
        m.put("__MACOSX/iyi/._review.txt", text("gürültü"));
        m.put(".DS_Store", text("gürültü"));
        m.put("../kacak.txt", text("kötü"));
        m.put("ic.zip", zip(Map.of("a.txt", text("a"))));
        List<ZipExpander.Entry> out = new ZipExpander(UploadGuard.Limits.defaults()).expand(zip(m));
        assertEquals(3, out.size());
        assertNull(out.get(0).reject());
        assertNotNull(out.get(1).reject());
        assertTrue(out.get(1).reject().contains("gezintisi"));
        assertTrue(out.get(2).reject().contains("İç içe"));
    }

    @Test
    void expanderEnforcesEntryAndSizeLimits() {
        Map<String, byte[]> many = new LinkedHashMap<>();
        for (int i = 0; i < 6; i++) many.put("f" + i + ".txt", text("x"));
        ZipExpander fewEntries = new ZipExpander(new UploadGuard.Limits(1000, 5, 100_000));
        assertThrows(IllegalArgumentException.class, () -> fewEntries.expand(zip(many)));

        ZipExpander tinyTotal = new ZipExpander(new UploadGuard.Limits(1000, 50, 100));
        assertThrows(IllegalArgumentException.class, () -> tinyTotal.expand(zip(Map.of("a.txt", new byte[500]))));

        ZipExpander tinyFile = new ZipExpander(new UploadGuard.Limits(10, 50, 100_000));
        List<ZipExpander.Entry> out = tinyFile.expand(zip(Map.of("a.txt", new byte[500])));
        assertEquals(1, out.size());
        assertTrue(out.get(0).reject().contains("boyut"));
    }
}
