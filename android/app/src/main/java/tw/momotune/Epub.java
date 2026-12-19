package tw.momotune;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 把一段純文字包成最小的 EPUB 2（一章、每行一段），KOReader 會用排版引擎與預設字型顯示。 */
final class Epub {
    static byte[] make(String title, String text) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            // mimetype 必須是第一個、不壓縮
            byte[] mt = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
            ZipEntry e = new ZipEntry("mimetype");
            e.setMethod(ZipEntry.STORED); e.setSize(mt.length);
            CRC32 crc = new CRC32(); crc.update(mt); e.setCrc(crc.getValue());
            z.putNextEntry(e); z.write(mt); z.closeEntry();
            put(z, "META-INF/container.xml", "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                    + "<rootfiles><rootfile full-path=\"content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
            String t = esc(title);
            put(z, "content.opf", "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"id\">"
                    + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>" + t + "</dc:title><dc:language>zh-TW</dc:language>"
                    + "<dc:identifier id=\"id\">urn:uuid:" + UUID.randomUUID() + "</dc:identifier></metadata>"
                    + "<manifest><item id=\"t\" href=\"text.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/></manifest>"
                    + "<spine toc=\"ncx\"><itemref idref=\"t\"/></spine></package>");
            put(z, "toc.ncx", "<?xml version=\"1.0\" encoding=\"utf-8\"?><ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><head/><docTitle><text>" + t
                    + "</text></docTitle><navMap><navPoint id=\"p1\" playOrder=\"1\"><navLabel><text>" + t + "</text></navLabel><content src=\"text.xhtml\"/></navPoint></navMap></ncx>");
            StringBuilder b = new StringBuilder();
            boolean head = true;
            for (String line : text.replace("\r", "").split("\n")) {
                String l = line.trim();
                if (l.isEmpty()) continue;
                // 第一行（書名）當標題
                b.append(head ? "<h2>" : "<p>").append(esc(l)).append(head ? "</h2>\n" : "</p>\n");
                head = false;
            }
            put(z, "text.xhtml", "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"zh-TW\"><head><title>" + t
                    + "</title></head><body>\n" + b + "</body></html>");
        }
        return bo.toByteArray();
    }

    private static void put(ZipOutputStream z, String name, String s) throws Exception {
        z.putNextEntry(new ZipEntry(name)); z.write(s.getBytes(StandardCharsets.UTF_8)); z.closeEntry();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
