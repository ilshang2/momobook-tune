package tw.momotune;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** 無線傳書用的最小 HTTP/1.1 請求解析（不依賴 Android，可單獨測試）。 */
final class TransferHttp {
    static final int MAX_LINE = 8192, MAX_HEAD = 16384, MAX_HEADERS = 60;

    /** 可以直接顯示給使用者看的錯誤；code 是 HTTP 狀態碼。 */
    static class Problem extends IOException {
        final int code;
        Problem(int code, String msg) { super(msg); this.code = code; }
    }

    static final class Request {
        String method = "", path = "", query = "";
        final Map<String, String> headers = new HashMap<>();
        /** 沒有帶 Content-Length 時是 -1。 */
        long length = -1;

        String header(String k) { String v = headers.get(k); return v == null ? "" : v; }

        String cookie(String name) {
            for (String kv : header("cookie").split(";")) {
                int e = kv.indexOf('=');
                if (e > 0 && kv.substring(0, e).trim().equals(name)) return kv.substring(e + 1).trim();
            }
            return "";
        }
    }

    /** 讀請求行與標頭；對方沒送任何資料就關閉時回傳 null。 */
    static Request parse(InputStream in) throws IOException {
        int[] budget = {MAX_HEAD};
        String first = line(in, budget);
        if (first == null) return null;
        String[] p = first.split(" ", -1);
        if (p.length != 3 || !p[2].startsWith("HTTP/1.") || !p[1].startsWith("/")) throw new Problem(400, "請求格式錯誤");
        Request r = new Request();
        r.method = p[0];
        int q = p[1].indexOf('?');
        r.path = q < 0 ? p[1] : p[1].substring(0, q);
        r.query = q < 0 ? "" : p[1].substring(q + 1);
        int n = 0;
        while (true) {
            String h = line(in, budget);
            if (h == null) throw new Problem(400, "標頭不完整");
            if (h.isEmpty()) break;
            if (++n > MAX_HEADERS) throw new Problem(431, "標頭太多");
            int c = h.indexOf(':');
            if (c <= 0 || h.charAt(0) == ' ' || h.charAt(0) == '\t' || h.charAt(c - 1) == ' ') throw new Problem(400, "標頭格式錯誤");
            String k = h.substring(0, c).toLowerCase(Locale.ROOT), v = h.substring(c + 1).trim();
            String old = r.headers.put(k, v);
            if (old != null && (k.equals("host") || k.equals("content-length") || k.equals("origin") || k.equals("cookie")))
                throw new Problem(400, "標頭重複：" + k);
        }
        if (r.headers.containsKey("transfer-encoding")) throw new Problem(411, "不支援分塊傳送，請改用一般瀏覽器上傳");
        String len = r.headers.get("content-length");
        if (len != null) {
            if (!len.matches("[0-9]{1,18}")) throw new Problem(400, "Content-Length 格式錯誤");
            r.length = Long.parseLong(len);
        }
        return r;
    }

    private static String line(InputStream in, int[] budget) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream(128);
        int c;
        while ((c = in.read()) != -1) {
            if (--budget[0] < 0 || b.size() > MAX_LINE) throw new Problem(431, "標頭太長");
            if (c == '\n') {
                byte[] a = b.toByteArray();
                int n = a.length > 0 && a[a.length - 1] == '\r' ? a.length - 1 : a.length;
                return new String(a, 0, n, StandardCharsets.UTF_8);
            }
            b.write(c);
        }
        if (b.size() == 0) return null;
        throw new Problem(400, "標頭不完整");
    }

    /** 從 a=1&b=2 取一個值，沒有就回傳空字串。 */
    static String arg(String q, String key) throws Problem {
        for (String kv : q.split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && kv.substring(0, e).equals(key)) {
                try { return URLDecoder.decode(kv.substring(e + 1), "UTF-8"); }
                catch (Exception ex) { throw new Problem(400, "網址編碼錯誤"); }
            }
        }
        return "";
    }

    /** 只讀 Content-Length 說好的長度；提早斷線要丟錯誤，不可以當成正常結束。 */
    static final class Body extends InputStream {
        private final InputStream in;
        long left;
        Body(InputStream in, long len) { this.in = in; left = len; }
        @Override public int read() throws IOException {
            byte[] b = new byte[1];
            return read(b, 0, 1) < 0 ? -1 : b[0] & 255;
        }
        @Override public int read(byte[] b, int off, int n) throws IOException {
            if (n == 0) return 0;
            if (left <= 0) return -1;
            int r = in.read(b, off, (int) Math.min(n, left));
            if (r < 0) throw new Problem(400, "傳到一半連線中斷，請重傳");
            left -= r;
            return r;
        }
    }

    /** 讀小表單；超過上限直接拒絕，不截斷。 */
    static String form(InputStream body, long len, int max) throws IOException {
        if (len > max) throw new Problem(413, "表單內容太長");
        byte[] b = new byte[(int) len];
        for (int off = 0, r; off < b.length; off += r)
            if ((r = body.read(b, off, b.length - off)) < 0) throw new Problem(400, "表單不完整");
        return new String(b, StandardCharsets.UTF_8);
    }

    /** 文字與屬性值都能用的 HTML 跳脫。 */
    static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }

    /** RFC 3986 百分比編碼（只留 unreserved），網址參數與 filename* 共用。 */
    static String pct(String s) {
        StringBuilder o = new StringBuilder();
        for (byte x : s.getBytes(StandardCharsets.UTF_8)) {
            int c = x & 255;
            if (c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_' || c == '.' || c == '~') o.append((char) c);
            else o.append(String.format(Locale.ROOT, "%%%02X", c));
        }
        return o.toString();
    }

    private TransferHttp() {}
}
