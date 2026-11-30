package com.bank.tm.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** İthalat testleri için bellekte örnek dosya üreticileri. */
public final class IngestionTestSupport {

    private IngestionTestSupport() {
    }

    public static byte[] zip(Map<String, byte[]> entries) {
        try (ByteArrayOutputStream bos = new ByteArrayOutputStream(); ZipOutputStream z = new ZipOutputStream(bos)) {
            for (Map.Entry<String, byte[]> e : entries.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue());
                z.closeEntry();
            }
            z.finish();
            return bos.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Geçerli yapıda en küçük docx (içeriği anlamlı değildir; yalnızca yapı denetimi için). */
    public static byte[] docx(String text) {
        Map<String, byte[]> m = new LinkedHashMap<>();
        m.put("[Content_Types].xml", "<Types/>".getBytes(StandardCharsets.UTF_8));
        m.put("word/document.xml", ("<w:document>" + text + "</w:document>").getBytes(StandardCharsets.UTF_8));
        return zip(m);
    }

    public static byte[] docxWithMacro() {
        Map<String, byte[]> m = new LinkedHashMap<>();
        m.put("[Content_Types].xml", "<Types/>".getBytes(StandardCharsets.UTF_8));
        m.put("word/document.xml", "<w:document/>".getBytes(StandardCharsets.UTF_8));
        m.put("word/vbaProject.bin", new byte[]{1, 2, 3});
        return zip(m);
    }

    public static byte[] pdf(String body) {
        return ("%PDF-1.7\n" + body + "\n%%EOF").getBytes(StandardCharsets.ISO_8859_1);
    }

    public static byte[] text(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }
}
