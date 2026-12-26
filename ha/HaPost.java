import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.net.ssl.*;

/**
 * 跟 Home Assistant 交換狀態的小程式，用 app_process 執行，不需要安裝 App。
 *
 * 單筆（舊用法）：
 *   CLASSPATH=hapost.dex app_process /system/bin HaPost <設定資料夾> <entity_id> [JSON]
 *   有 JSON 是寫入（POST /api/states/…），沒有是讀取（GET），把 HA 回的 JSON 印出來。
 *
 * 批次：一個程序、連線重用，一次送完整輪：
 *   … HaPost --batch <設定資料夾> [--max 秒] [檔案]        沒給檔案就讀標準輸入
 *   輸入每行一筆，欄位用 tab 分開：
 *     P <entity_id> <JSON>    寫入狀態
 *     G <entity_id>           讀取狀態
 *     W <JSON>                送到 webhook（ID 放在設定資料夾的 webhook 檔）
 *   只有 G 會輸出，一行一筆：entity_id、HTTP 代碼、=狀態、=單位（tab 分開）。
 *   狀態與單位前面固定加「=」，這樣空字串不會讓 shell 的 read 少算一欄；控制字元已換成空白。
 *   結束代碼：0 全部成功；1 有幾筆失敗，但 HA 有回應；3 連不上、逾時、權杖被拒或 HA 5xx，後面的都不送了。
 *
 * 設定資料夾裡要有 url、token（長期存取權杖）、pin（HA 憑證 DER 的 SHA-256，十六進位）。
 * 只信任 pin 指定的那一張憑證，所以 HA 用自簽憑證也安全；不跟隨轉址，權杖不會送到別的地方。
 */
public class HaPost {
    static final int OK = 0, SOME = 1, USAGE = 2, DOWN = 3;
    private static final int STEP_MS = 8000;

    private final String url, token, webhook;
    private final SSLSocketFactory sockets;
    // 同一個物件重複用，連線池才會把後面的要求接在同一條連線上
    private final HostnameVerifier anyHost = (h, s) -> true; // 已用憑證指紋釘選，IP 位址不必比對主機名稱
    private long deadline = Long.MAX_VALUE;

    public static void main(String[] a) throws Exception {
        PrintStream out = new PrintStream(new FileOutputStream(FileDescriptor.out), true, "UTF-8");
        int rc;
        if (a.length >= 2 && a[0].equals("--batch")) {
            int max = 25; String file = null;
            for (int i = 2; i < a.length; i++) {
                if (a[i].equals("--max") && i + 1 < a.length) max = Integer.parseInt(a[++i]); else file = a[i];
            }
            final int limit = max * 1000;
            // 名稱解析或 TLS 卡住時，連線逾時管不到，所以另外用一條執行緒保證總時間
            Thread dog = new Thread(() -> {
                try { Thread.sleep(limit + 1000L); } catch (InterruptedException e) { return; }
                Runtime.getRuntime().halt(DOWN);
            });
            dog.setDaemon(true); dog.start();
            try (InputStream in = file == null ? System.in : new FileInputStream(file)) {
                rc = new HaPost(a[1]).batch(new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8)), out, limit);
            } catch (IOException e) { System.err.println("讀不到設定或輸入：" + e); rc = USAGE; }
        } else if (a.length == 2 || a.length == 3) {
            rc = new HaPost(a[0]).single(a[1], a.length == 3 ? a[2] : null, out);
        } else {
            System.err.println("用法：HaPost <設定資料夾> <entity_id> [JSON]\n　　　HaPost --batch <設定資料夾> [--max 秒] [檔案]");
            rc = USAGE;
        }
        out.flush();
        System.exit(rc);
    }

    HaPost(String dir) throws Exception {
        url = read(dir, "url").replaceAll("/+$", "");
        if (!url.startsWith("https://")) throw new IOException("url 要以 https:// 開頭");
        token = read(dir, "token");
        webhook = new File(dir, "webhook").exists() ? read(dir, "webhook") : "";
        final String pin = read(dir, "pin").toLowerCase();
        TrustManager tm = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] c, String t) {}
            public void checkServerTrusted(X509Certificate[] c, String t) throws java.security.cert.CertificateException {
                try {
                    String h = hex(MessageDigest.getInstance("SHA-256").digest(c[0].getEncoded()));
                    if (!h.equals(pin)) throw new java.security.cert.CertificateException("憑證指紋不符：" + h);
                } catch (java.security.NoSuchAlgorithmException e) { throw new java.security.cert.CertificateException(e); }
            }
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, new TrustManager[]{tm}, null);
        sockets = ctx.getSocketFactory();
    }

    private int single(String entity, String json, PrintStream out) throws IOException {
        Reply r = send("/api/states/" + entity, json, true);
        out.println(json == null && r.code == 200 ? r.body : entity + " " + r.code);
        return r.code == 200 || r.code == 201 ? OK : SOME;
    }

    int batch(BufferedReader in, PrintStream out, int maxMs) throws IOException {
        deadline = System.nanoTime() / 1_000_000 + maxMs;
        int rc = OK;
        for (Req q : parse(in)) {
            if (q.kind == 'W' && webhook.isEmpty()) { rc = SOME; continue; }
            Reply r;
            try {
                r = q.kind == 'W' ? send("/api/webhook/" + webhook, q.json, false) : send("/api/states/" + q.entity, q.json, true);
            } catch (IOException e) {
                System.err.println("連不上 HA：" + e.getClass().getSimpleName()); // 訊息可能帶位址，不印
                return DOWN;
            }
            // 權杖被拒就停：一直重試會被 HA 的登入失敗封鎖鎖住；5xx 是 HA 還沒起來
            if (r.code == 401 || r.code == 403 || r.code >= 500) { System.err.println("HA 回 " + r.code); return DOWN; }
            boolean good = r.code == 200 || r.code == 201;
            if (q.kind == 'G') out.println(line(q.entity, r.code, good ? r.body : ""));
            else if (!good) System.err.println((q.entity == null ? "webhook" : q.entity) + " " + r.code);
            if (!good && !(q.kind == 'G' && r.code == 404)) rc = SOME;
        }
        return rc;
    }

    private Reply send(String path, String json, boolean auth) throws IOException {
        long left = deadline == Long.MAX_VALUE ? STEP_MS : deadline - System.nanoTime() / 1_000_000;
        if (left <= 0) throw new java.net.SocketTimeoutException("超過總時間");
        int ms = (int) Math.min(STEP_MS, left);
        HttpsURLConnection c = (HttpsURLConnection) new URL(url + path).openConnection();
        c.setSSLSocketFactory(sockets);
        c.setHostnameVerifier(anyHost);
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(ms); c.setReadTimeout(ms);
        if (auth) c.setRequestProperty("Authorization", "Bearer " + token);
        if (json == null) {
            c.setRequestMethod("GET");
        } else {
            byte[] b = json.getBytes(StandardCharsets.UTF_8);
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
        }
        int code = c.getResponseCode();
        // 回應一定要讀完，連線才能給下一筆用
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in != null) try (InputStream s = in) { byte[] buf = new byte[4096]; int n; while ((n = s.read(buf)) > 0) b.write(buf, 0, n); }
        return new Reply(code, new String(b.toByteArray(), StandardCharsets.UTF_8));
    }

    // ── 以下不碰網路，tests/java/HaPostTest.java 直接測 ──

    static final class Reply {
        final int code; final String body;
        Reply(int code, String body) { this.code = code; this.body = body; }
    }

    static final class Req {
        final char kind; final String entity, json;
        Req(char kind, String entity, String json) { this.kind = kind; this.entity = entity; this.json = json; }
    }

    /** 看不懂的行（空行、# 註解、entity_id 格式不對）直接略過。 */
    static List<Req> parse(BufferedReader in) throws IOException {
        List<Req> l = new ArrayList<>();
        for (String s; (s = in.readLine()) != null; ) {
            String[] f = s.split("\t", 3);
            if (f.length == 2 && f[0].equals("G") && entity(f[1].trim())) l.add(new Req('G', f[1].trim(), null));
            else if (f.length == 3 && f[0].equals("P") && entity(f[1].trim())) l.add(new Req('P', f[1].trim(), f[2]));
            else if (f.length >= 2 && f[0].equals("W")) l.add(new Req('W', null, s.substring(2)));
        }
        return l;
    }

    static boolean entity(String s) { return s.matches("[a-z0-9_]+\\.[a-z0-9_]+"); }

    /** 一筆 GET 結果 → 一行。 */
    static String line(String entity, int code, String body) {
        String state = "", unit = "";
        try {
            Object o = body.isEmpty() ? null : new Json(body).value();
            if (o instanceof Map) {
                Map<?, ?> m = (Map<?, ?>) o;
                state = clean(m.get("state"));
                if (m.get("attributes") instanceof Map) unit = clean(((Map<?, ?>) m.get("attributes")).get("unit_of_measurement"));
            }
        } catch (RuntimeException e) { code = 0; } // 不是 JSON，當作沒拿到
        return entity + "\t" + code + "\t=" + state + "\t=" + unit;
    }

    /** 控制字元與換行類字元換成空白，前後修掉，最長 255 字（HA 狀態的上限）。 */
    static String clean(Object o) {
        if (o == null) return "";
        String s = o.toString().replaceAll("[\\p{Cc}\\u2028\\u2029]+", " ").trim();
        return s.length() > 255 ? s.substring(0, 255) : s;
    }

    /** 最小的 JSON 解析器：org.json 在電腦上沒有，自己寫才能在 JDK 測。數字與 true/false 保留原字串。 */
    static final class Json {
        private final String s; private int i;
        Json(String s) { this.s = s; }

        Object value() {
            char c = next();
            if (c == '{') {
                Map<String, Object> m = new LinkedHashMap<>();
                i++;
                if (next() == '}') { i++; return m; }
                while (true) {
                    next(); String k = string();
                    if (next() != ':') throw bad();
                    i++; m.put(k, value());
                    char e = next(); i++;
                    if (e == '}') return m;
                    if (e != ',') throw bad();
                }
            }
            if (c == '[') {
                List<Object> l = new ArrayList<>();
                i++;
                if (next() == ']') { i++; return l; }
                while (true) {
                    l.add(value());
                    char e = next(); i++;
                    if (e == ']') return l;
                    if (e != ',') throw bad();
                }
            }
            if (c == '"') return string();
            int b = i;
            while (i < s.length() && ("+-.".indexOf(s.charAt(i)) >= 0 || Character.isLetterOrDigit(s.charAt(i)))) i++;
            if (b == i) throw bad();
            String w = s.substring(b, i);
            return w.equals("null") ? null : w;
        }

        private char next() {
            while (i < s.length() && s.charAt(i) <= ' ') i++;
            if (i >= s.length()) throw bad();
            return s.charAt(i);
        }

        private String string() {
            if (s.charAt(i) != '"') throw bad();
            StringBuilder b = new StringBuilder();
            for (i++; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '"') { i++; return b.toString(); }
                if (c != '\\') { b.append(c); continue; }
                c = s.charAt(++i);
                switch (c) {
                    case 'n': b.append('\n'); break;
                    case 't': b.append('\t'); break;
                    case 'r': b.append('\r'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'u': b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16)); i += 4; break;
                    default: b.append(c);
                }
            }
            throw bad();
        }

        private RuntimeException bad() { return new IllegalArgumentException("JSON 第 " + i + " 字"); }
    }

    private static String read(String dir, String name) throws IOException {
        return new String(Files.readAllBytes(Paths.get(dir, name)), StandardCharsets.UTF_8).trim();
    }

    private static String hex(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }
}
