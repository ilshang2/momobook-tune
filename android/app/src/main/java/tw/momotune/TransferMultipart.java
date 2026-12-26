package tw.momotune;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * 串流式 multipart/form-data 解析：固定 64 KB 緩衝，記憶體用量不隨檔案變大。
 * 用法：while (next()) { 看 field／filename; copy(out); }。
 * next() 只有在真的讀到結尾分界（--boundary--）時才回傳 false；資料提早結束一律丟例外。
 */
final class TransferMultipart {
    private static final int SIZE = 65536;
    private final InputStream in;
    private final byte[] delim, buf = new byte[SIZE];
    private int pos, lim;
    private boolean inPart = true; // 一開始在「前言」裡，當成一段要略過的內容
    private boolean last;
    String field = "";
    /** 不是檔案欄位時是 null；使用者沒選檔時是空字串。 */
    String filename;

    TransferMultipart(InputStream in, String boundary) {
        this.in = in;
        delim = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        // 第一個分界前面沒有換行，先補一個，就能和後面的分界用同一套比對
        buf[0] = '\r'; buf[1] = '\n'; lim = 2;
    }

    /** 從 Content-Type 取分界字串。 */
    static String boundary(String type) throws TransferHttp.Problem {
        if (type.toLowerCase(Locale.ROOT).startsWith("multipart/form-data")) {
            for (String p : type.split(";")) {
                p = p.trim();
                if (p.length() > 9 && p.substring(0, 9).equalsIgnoreCase("boundary=")) {
                    String b = p.substring(9);
                    if (b.length() > 1 && b.startsWith("\"") && b.endsWith("\"")) b = b.substring(1, b.length() - 1);
                    if (b.matches("[0-9A-Za-z'()+_,./:=? -]{0,69}[0-9A-Za-z'()+_,./:=?-]")) return b;
                }
            }
        }
        throw new TransferHttp.Problem(400, "上傳格式錯誤");
    }

    boolean next() throws IOException {
        if (inPart) copy(null);
        if (last) return false;
        field = ""; filename = null;
        int total = 0;
        while (true) {
            String h = line();
            if (h.isEmpty()) break;
            if ((total += h.length()) > TransferHttp.MAX_LINE) throw new TransferHttp.Problem(431, "檔案標頭太長");
            if (h.toLowerCase(Locale.ROOT).startsWith("content-disposition:")) {
                String n = param(h, "name");
                field = n == null ? "" : n;
                filename = param(h, "filename");
            }
        }
        // 空內容時分界緊接在標頭後面，標頭的換行就是分界的換行，所以把它退回去
        pos -= 2; buf[pos] = '\r'; buf[pos + 1] = '\n';
        atStart = true;
        inPart = true;
        return true;
    }

    private boolean atStart;

    /** 把這一段的內容寫到 out（null＝丟掉），停在下一個分界後面，回傳位元組數。 */
    long copy(OutputStream out) throws IOException {
        long n = 0;
        int skip = atStart ? 2 : 0; // 退回去的換行不算內容
        atStart = false;
        while (true) {
            int need = delim.length + 2, i = pos;
            for (; i + need <= lim; i++) {
                if (buf[i] != '\r' || !match(i)) continue;
                int a = buf[i + delim.length], b = buf[i + delim.length + 1];
                boolean end = a == '-' && b == '-';
                // 後面接的不是換行或 --，代表只是內容剛好長得像分界
                if (!end && !(a == '\r' && b == '\n')) continue;
                n += emit(out, i, skip);
                pos = i + need;
                last = end;
                inPart = false;
                return n;
            }
            // 最後 need-1 個位元組可能是半個分界，留到下一輪再判斷
            if (i - pos >= skip) { n += emit(out, i, skip); skip = 0; pos = i; }
            fill();
        }
    }

    private int emit(OutputStream out, int end, int skip) throws IOException {
        int from = pos + skip, len = end - from;
        if (len <= 0) return 0;
        if (out != null) out.write(buf, from, len);
        return len;
    }

    private boolean match(int i) {
        for (int k = 1; k < delim.length; k++) if (buf[i + k] != delim[k]) return false;
        return true;
    }

    private void fill() throws IOException {
        // 前面留 2 個位元組，next() 才能把換行退回去
        if (pos > 2) { System.arraycopy(buf, pos, buf, 2, lim - pos); lim = lim - pos + 2; pos = 2; }
        if (lim == buf.length) throw new TransferHttp.Problem(431, "檔案標頭太長");
        int r = in.read(buf, lim, buf.length - lim);
        if (r < 0) throw new TransferHttp.Problem(400, "檔案不完整（沒有收到結尾），請重傳");
        lim += r;
    }

    private String line() throws IOException {
        int i = pos;
        while (true) {
            for (; i + 1 < lim; i++) {
                if (buf[i] == '\r' && buf[i + 1] == '\n') {
                    String s = new String(buf, pos, i - pos, StandardCharsets.UTF_8);
                    pos = i + 2;
                    return s;
                }
            }
            if (i - pos > TransferHttp.MAX_LINE) throw new TransferHttp.Problem(431, "檔案標頭太長");
            int rel = i - pos;
            fill();
            i = pos + rel;
        }
    }

    /** 取 Content-Disposition 的參數；瀏覽器會把引號編成 %22（舊版用 \"），其他反斜線照原樣。 */
    static String param(String h, String key) {
        int i = h.indexOf(';');
        while (i >= 0 && i < h.length()) {
            i++;
            while (i < h.length() && h.charAt(i) == ' ') i++;
            int e = h.indexOf('=', i);
            if (e < 0) return null;
            String k = h.substring(i, e).trim();
            StringBuilder v = new StringBuilder();
            i = e + 1;
            if (i < h.length() && h.charAt(i) == '"') {
                for (i++; i < h.length() && h.charAt(i) != '"'; i++) {
                    if (h.charAt(i) == '\\' && i + 1 < h.length() && h.charAt(i + 1) == '"') i++;
                    v.append(h.charAt(i));
                }
                i = h.indexOf(';', i);
            } else {
                int s = h.indexOf(';', i);
                v.append(h, i, s < 0 ? h.length() : s);
                i = s;
            }
            if (k.equalsIgnoreCase(key)) return v.toString().trim();
        }
        return null;
    }
}
