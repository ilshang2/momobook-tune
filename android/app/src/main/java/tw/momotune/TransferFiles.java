package tw.momotune;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 無線傳書的檔名清理、白名單資料夾與存檔（不依賴 Android）。 */
final class TransferFiles {
    static final int MAX_NAME_BYTES = 200, MAX_LIST = 500, MAX_DEPTH = 4;
    static final String PART = ".momotune-";
    /** KOReader 打得開的常見格式（對照 KOReader 的 credocument／pdfdocument／djvudocument）。 */
    static final Set<String> EXT = new HashSet<>(Arrays.asList(
            "epub", "epub3", "pdf", "txt", "mobi", "azw", "azw3", "prc", "pdb", "fb2", "fb3", "djvu", "djv",
            "cbz", "cbr", "cbt", "zip", "doc", "docx", "rtf", "odt", "htm", "html", "xhtml", "md", "chm", "xps", "tcr"));

    static String ext(String name) {
        int d = name.lastIndexOf('.');
        return d < 0 ? "" : name.substring(d + 1).toLowerCase(Locale.ROOT);
    }

    static boolean allowed(String name) { return EXT.contains(ext(name)); }

    /** 把對方給的檔名變成安全的單一檔名：去路徑、控制字元、隱藏檔開頭、Windows 保留字，並限制長度。 */
    static String clean(String raw) {
        String s = raw.replace("%22", "_").replace("%0D", "").replace("%0A", "").replace('\\', '/');
        s = s.substring(s.lastIndexOf('/') + 1);
        s = Normalizer.normalize(s, Normalizer.Form.NFC); // iPhone／Mac 會送拆開的字
        StringBuilder b = new StringBuilder();
        s.codePoints().forEach(c -> {
            int t = Character.getType(c);
            // 控制字元、看不見的格式字元（含左右顛倒的 U+202E）、落單的代理字元
            if (t == Character.CONTROL || t == Character.FORMAT || t == Character.SURROGATE
                    || t == Character.LINE_SEPARATOR || t == Character.PARAGRAPH_SEPARATOR) return;
            if (":*?\"<>|".indexOf(c) >= 0) b.append('_'); else b.appendCodePoint(c);
        });
        s = b.toString().replaceAll("^[.\\s]+", "").replaceAll("[.\\s]+$", "");
        int d = s.lastIndexOf('.');
        String base = d < 0 ? s : s.substring(0, d), ext = d < 0 ? "" : s.substring(d);
        // 只有副檔名（例如「.epub」）時，開頭的點已經被拿掉，補一個主檔名
        if (d < 0 && EXT.contains(s.toLowerCase(Locale.ROOT))) { base = "未命名"; ext = "." + s; }
        if (base.isEmpty()) base = "未命名";
        if (bytes(ext) > 20) { base += ext; ext = ""; }
        String stem = base.split("\\.", 2)[0].trim().toUpperCase(Locale.ROOT);
        if (stem.matches("CON|PRN|AUX|NUL|CONIN\\$|CONOUT\\$|(COM|LPT)[0-9¹²³]")) base = "_" + base;
        return cut(base, MAX_NAME_BYTES - bytes(ext)) + ext;
    }

    private static int bytes(String s) { return s.getBytes(StandardCharsets.UTF_8).length; }

    /** 截到指定的 UTF-8 位元組數以內，不會切壞一個字。 */
    static String cut(String s, int max) {
        while (bytes(s) > max) s = s.substring(0, s.offsetByCodePoints(s.length(), -1));
        return s;
    }

    static File newPart(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new TransferHttp.Problem(500, "無法建立資料夾 " + dir.getName());
        return new File(dir, PART + TransferAuth.token() + ".part");
    }

    /** 清掉上次被強制關閉時留下的殘檔（只認自己的命名）。 */
    static void sweep(File dir) {
        File[] fs = dir.listFiles((d, n) -> n.startsWith(PART) && n.endsWith(".part"));
        if (fs != null) for (File f : fs) f.delete();
    }

    /** 把收完的暫存檔改成正式檔名；同名加序號，絕不覆蓋。 */
    static synchronized File commit(File part, File dir, String name) throws IOException {
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            File f = new File(dir, i == 1 ? name : base + " (" + i + ")" + ext);
            if (f.exists()) continue;
            try { Files.move(part.toPath(), f.toPath()); return f; } catch (FileAlreadyExistsException e) { /* 剛好被占走，換下一號 */ }
        }
    }

    /** 相對路徑 → 白名單資料夾裡真的存在的檔案；跑出資料夾、隱藏檔、資料夾都回傳 null。 */
    static File resolve(File root, String rel) throws IOException {
        if (rel.isEmpty() || rel.indexOf('\0') >= 0 || rel.indexOf('\\') >= 0) return null;
        for (String s : rel.split("/", -1)) if (s.isEmpty() || s.startsWith(".")) return null;
        File base = root.getCanonicalFile(), f = new File(base, rel).getCanonicalFile();
        return f.getPath().startsWith(base.getPath() + File.separator) && f.isFile() ? f : null;
    }

    static final class Entry {
        final String path; final long size, time;
        Entry(String path, long size, long time) { this.path = path; this.size = size; this.time = time; }
    }

    /** 列出資料夾內的檔案（新的在前）；略過隱藏檔和 KOReader 的 .sdr 進度資料夾。 */
    static List<Entry> list(File root) {
        List<Entry> l = new ArrayList<>();
        walk(root, "", 0, l);
        l.sort((a, b) -> Long.compare(b.time, a.time));
        return l;
    }

    private static void walk(File dir, String prefix, int depth, List<Entry> l) {
        File[] fs = dir.listFiles();
        if (fs == null) return;
        for (File f : fs) {
            String n = f.getName();
            if (n.startsWith(".") || Files.isSymbolicLink(f.toPath())) continue;
            if (f.isFile()) l.add(new Entry(prefix + n, f.length(), f.lastModified()));
            else if (depth < MAX_DEPTH && !n.endsWith(".sdr")) walk(f, prefix + n + "/", depth + 1, l);
        }
    }

    private TransferFiles() {}
}
