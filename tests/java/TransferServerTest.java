// SRC: android/app/src/main/java/tw/momotune/TransferServer.java android/app/src/main/java/tw/momotune/TransferPage.java android/app/src/main/java/tw/momotune/TransferHttp.java android/app/src/main/java/tw/momotune/TransferMultipart.java android/app/src/main/java/tw/momotune/TransferAuth.java android/app/src/main/java/tw/momotune/TransferFiles.java android/app/src/main/java/tw/momotune/Epub.java
package tw.momotune;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** 真的開一個本機伺服器，用 Socket 送請求，檢查登入、來源檢查、上傳、斷線與下載。 */
public class TransferServerTest {
    static void eq(Object a, Object b, String what) { if (!java.util.Objects.equals(a, b)) throw new AssertionError(what + "\n  預期 " + a + "\n  實際 " + b); }
    static void ok(boolean b, String what) { if (!b) throw new AssertionError(what); }
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    static final InetAddress IP = InetAddress.getLoopbackAddress();
    static final long[] skew = {0};
    static volatile long space = 10L << 30;
    static TransferServer srv;
    static File books, notes;
    static String cookie = "", csrf = "";

    static final class Res {
        int code; String head, text; byte[] body;
        String h(String k) { for (String l : head.split("\r\n")) if (l.toLowerCase().startsWith(k + ":")) return l.substring(k.length() + 1).trim(); return ""; }
    }

    static Res read(Socket s) throws IOException {
        s.setSoTimeout(20_000);
        byte[] all = s.getInputStream().readAllBytes();
        String t = new String(all, StandardCharsets.ISO_8859_1);
        int i = t.indexOf("\r\n\r\n");
        ok(i > 0, "沒有回應");
        Res r = new Res();
        r.head = t.substring(0, i); r.body = Arrays.copyOfRange(all, i + 4, all.length); r.text = new String(r.body, StandardCharsets.UTF_8);
        r.code = Integer.parseInt(r.head.substring(9, 12));
        if (r.head.contains("Content-Length: ")) eq(r.h("content-length"), "" + r.body.length, "Content-Length");
        return r;
    }

    static Res raw(byte[]... parts) throws IOException {
        try (Socket s = new Socket(IP, srv.port)) {
            for (byte[] p : parts) s.getOutputStream().write(p);
            s.getOutputStream().flush();
            return read(s);
        }
    }

    static String head(String method, String path, String extra) {
        return method + " " + path + " HTTP/1.1\r\nHost: " + srv.host + "\r\n" + (cookie.isEmpty() ? "" : "Cookie: momotune=" + cookie + "\r\n") + extra;
    }
    static Res get(String path) throws IOException { return raw(b(head("GET", path, "\r\n"))); }
    static Res post(String path, String extra, byte[] body) throws IOException { return raw(b(head("POST", path, extra + "Content-Length: " + body.length + "\r\n\r\n")), body); }
    static Res form(String path, String... kv) throws IOException {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < kv.length; i += 2) s.append(i > 0 ? "&" : "").append(kv[i]).append('=').append(TransferHttp.pct(kv[i + 1]));
        return post(path, "Content-Type: application/x-www-form-urlencoded\r\n", b(s.toString()));
    }

    static final String B = "BoUnD", MP = "Content-Type: multipart/form-data; boundary=" + B + "\r\n";
    static byte[] part(String name, String file, byte[] d) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.writeBytes(b("--" + B + "\r\nContent-Disposition: form-data; name=\"" + name + "\"" + (file == null ? "" : "; filename=\"" + file + "\"") + "\r\n\r\n"));
        o.writeBytes(d); o.writeBytes(b("\r\n"));
        return o.toByteArray();
    }
    static byte[] mp(byte[]... p) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] x : p) o.writeBytes(x);
        o.writeBytes(b("--" + B + "--\r\n"));
        return o.toByteArray();
    }
    static String xc() { return MP + "X-CSRF: " + csrf + "\r\n"; }

    static List<String> dir() { String[] l = books.list(); Arrays.sort(l); return Arrays.asList(l); }
    static void noPart(String what) throws Exception {
        for (int i = 0; i < 100; i++) { if (dir().stream().noneMatch(n -> n.endsWith(".part"))) return; Thread.sleep(50); }
        throw new AssertionError(what + "：留下殘檔 " + dir());
    }

    static void login() throws IOException {
        cookie = "";
        Res r = form("/login", "t", srv.auth.loginToken, "pin", srv.auth.pin);
        eq(303, r.code, "登入");
        String c = r.h("set-cookie");
        ok(c.contains("HttpOnly") && c.contains("SameSite=Strict"), "cookie 屬性 " + c);
        cookie = c.substring(c.indexOf('=') + 1, c.indexOf(';'));
        csrf = srv.auth.csrf(cookie);
    }

    static void open() throws IOException {
        srv = new TransferServer(IP, new int[]{0}, books, notes, "123456", () -> System.nanoTime() / 1_000_000 + skew[0], f -> space);
        TransferServer s = srv;
        Thread t = new Thread(() -> { try { s.serve(); } catch (IOException e) { e.printStackTrace(); } });
        t.setDaemon(true); t.start();
    }

    public static void main(String[] a) throws Exception {
        File tmp = Files.createTempDirectory("mts").toFile();
        books = new File(tmp, "Books"); notes = new File(tmp, "clipboard");
        try {
            notes.mkdir();
            Files.write(new File(tmp, "secret.txt").toPath(), b("secret"));
            open();
            access(); upload(); broken(); text(); download(); limits(); ports(); lock();
            srv.close();
        } finally { wipe(tmp); }
        System.out.println("TransferServerTest 通過");
    }

    static void access() throws Exception {
        Res r = get("/");
        eq(200, r.code, "登入頁");
        ok(r.text.contains("驗證碼") && !r.text.contains(srv.auth.pin) && !r.text.contains("http://"), "登入頁不露驗證碼、不引用外部資源");
        ok(r.h("content-security-policy").contains("default-src 'none'"), "CSP");
        eq(401, get("/download?from=books&name=a.epub").code, "沒登入下載");
        for (String p : new String[]{"/upload", "/text", "/delete", "/logout"}) eq(401, form(p, "a", "b").code, "沒登入 " + p);
        eq(403, raw(b("GET / HTTP/1.1\r\nHost: evil.example:" + srv.port + "\r\n\r\n")).code, "DNS rebinding");
        eq(403, raw(b("GET / HTTP/1.1\r\n\r\n")).code, "沒有 Host");
        eq(403, form("/login", "t", "bad", "pin", srv.auth.pin).code, "登入權杖不對");
        eq(5, srv.auth.triesLeft(), "登入權杖不對時不算次數");
        long idle = srv.lastUse; Thread.sleep(20); get("/"); eq(idle, srv.lastUse, "沒登入不延長閒置時間");
        login();
        ok(srv.lastUse > idle, "登入後更新使用時間");
        eq(405, get("/delete?name=a").code, "刪除只能 POST");
        eq(405, raw(b(head("PUT", "/", "\r\n"))).code, "其他動作");
        byte[] f = mp(part("csrf", null, b(csrf)), part("f", "a.epub", b("x")));
        for (String o : new String[]{"http://evil.example", "null", "https://" + srv.host}) eq(403, post("/upload", MP + "Origin: " + o + "\r\n", f).code, "Origin " + o);
        eq(403, post("/upload", MP, mp(part("f", "a.epub", b("x")))).code, "沒有 CSRF");
        eq(403, post("/upload", MP, mp(part("f", "a.epub", b("x")), part("csrf", null, b(csrf)))).code, "CSRF 排在檔案後面");
        eq(403, post("/upload", MP + "X-CSRF: bad\r\n", f).code, "錯的 CSRF");
        eq(403, form("/delete", "name", "a.epub").code, "刪除沒有 CSRF");
        eq(411, raw(b(head("POST", "/upload", MP + "\r\n"))).code, "沒有長度");
        ok(!books.exists() || dir().isEmpty(), "被拒絕的都沒存檔");
        eq(200, post("/upload", MP + "Origin: http://" + srv.host + "\r\n", f).code, "正常表單上傳");
        eq("[a.epub]", dir().toString(), "存好");
    }

    static void upload() throws Exception {
        byte[] big = new byte[40 << 20];
        new Random(2).nextBytes(big);
        Res r = post("/upload", xc(), mp(part("f", "大檔.pdf", big), part("f", "../../逃.txt", b("1")), part("f", "a.epub", b("2")), part("f", "x.apk", b("3")), part("f", "空.txt", b("")), part("f", "", b(""))));
        eq(200, r.code, "多檔");
        eq("不支援的格式，沒有存檔：x.apk\n空檔案，沒有存檔：空.txt\n已傳到閱讀器：大檔.pdf\n已傳到閱讀器：逃.txt\n已傳到閱讀器：a (2).epub", r.text, "結果列表");
        ok(Arrays.equals(big, Files.readAllBytes(new File(books, "大檔.pdf").toPath())), "大檔內容一致");
        eq("x", new String(Files.readAllBytes(new File(books, "a.epub").toPath())), "沒有覆蓋");
        eq(415, post("/upload", xc(), mp(part("f", "x.apk", b("3")))).code, "全部不支援");
        r = post("/upload", MP, mp(part("csrf", null, b(csrf)), part("f", "<img src=x onerror=1>.txt", b("1"))));
        ok(r.code == 200 && !r.text.contains("<img"), "結果頁跳脫");
        Files.write(new File(books, "a&b' onx='1.txt").toPath(), b("1"));
        r = get("/");
        ok(r.text.contains("a&amp;b&#39; onx=&#39;1.txt") && !r.text.contains("b' onx"), "書單跳脫");
        ok(!r.text.contains("http://"), "不引用外部資源");
        eq(200, form("/delete", "csrf", csrf, "name", "a&b' onx='1.txt").code, "刪除");
        eq(404, form("/delete", "csrf", csrf, "name", "../secret.txt").code, "刪除不能跑出資料夾");
        ok(new File(books.getParentFile(), "secret.txt").exists(), "外面的檔案還在");
        noPart("上傳");
    }

    static void broken() throws Exception {
        List<String> before = dir();
        byte[] body = mp(part("f", "半.epub", new byte[3 << 20]), part("f", "後.epub", new byte[1 << 20]));
        // 分別斷在：第一個檔中間、第一個檔收完之後、結尾分界的最後幾個位元組
        for (int cut : new int[]{1 << 20, (3 << 20) + 500, body.length - 4, body.length - 1}) {
            try (Socket s = new Socket(IP, srv.port)) {
                s.getOutputStream().write(b(head("POST", "/upload", xc() + "Content-Length: " + body.length + "\r\n\r\n")));
                s.getOutputStream().write(body, 0, cut);
                s.shutdownOutput();
                Res r = read(s);
                ok(r.code == 400 && r.text.contains("中斷"), "斷線訊息 " + r.code + r.text);
            }
            noPart("斷在 " + cut);
            eq(before, dir(), "斷線不留檔 " + cut);
        }
        // 直接切斷（不等回應）
        Socket k = new Socket(IP, srv.port);
        k.getOutputStream().write(b(head("POST", "/upload", xc() + "Content-Length: " + body.length + "\r\n\r\n")));
        k.getOutputStream().write(body, 0, 2 << 20);
        k.setSoLinger(true, 0); k.close();
        noPart("重設連線");
        // 停在半路不動
        srv.stallMs = 400;
        try (Socket s = new Socket(IP, srv.port)) {
            s.getOutputStream().write(b(head("POST", "/upload", xc() + "Content-Length: " + body.length + "\r\n\r\n")));
            s.getOutputStream().write(body, 0, 1 << 20);
            Res r = read(s);
            ok(r.code == 408 && r.text.contains("逾時"), "逾時訊息");
        }
        srv.stallMs = TransferServer.STALL_MS;
        noPart("逾時");
        eq(before, dir(), "逾時不留檔");
        // Content-Length 比實際短：結尾分界收不到
        try { eq(400, raw(b(head("POST", "/upload", xc() + "Content-Length: 500\r\n\r\n")), body).code, "長度不符"); }
        catch (IOException e) { /* 多送的資料沒人收，連線被切斷也算拒絕 */ }
        noPart("長度不符"); eq(before, dir(), "長度不符不留檔");
        // 空間：一開始就不夠、寫到一半才不夠
        space = TransferServer.RESERVE + 1000;
        Res r = post("/upload", xc(), body);
        ok(r.code == 507 && r.text.contains("空間不足"), "一開始空間不足");
        space = 10L << 30;
        try (Socket s = new Socket(IP, srv.port)) {
            byte[] w = mp(part("f", "滿.epub", new byte[12 << 20]));
            OutputStream o = s.getOutputStream();
            o.write(b(head("POST", "/upload", xc() + "Content-Length: " + w.length + "\r\n\r\n")));
            o.write(w, 0, 2 << 20);
            Thread.sleep(300);
            space = TransferServer.RESERVE;
            o.write(w, 2 << 20, w.length - (2 << 20));
            r = read(s);
            ok(r.code == 507 && r.text.contains("空間不足"), "寫到一半空間不足 " + r.code);
        }
        space = 10L << 30;
        noPart("空間不足");
        srv.maxFile = 1 << 20;
        eq(413, post("/upload", xc(), mp(part("f", "太大.epub", new byte[(1 << 20) + 1]))).code, "單檔上限");
        eq(413, post("/upload", xc(), body).code, "總長上限");
        srv.maxFile = 2 * TransferServer.GB;
        noPart("超過上限");
        eq(before, dir(), "失敗的都沒存檔");
    }

    static void text() throws Exception {
        Res r = post("/text", xc(), mp(part("t", null, b("我的筆記/一\r\n內容 <b>"))));
        eq("已存成：我的筆記_一.epub", r.text, "文字");
        r = post("/text", MP, mp(part("csrf", null, b(csrf)), part("t", null, b("我的筆記/一\r\n第二份"))));
        ok(r.text.contains("我的筆記_一 (2).epub"), "沒有 JavaScript 的表單");
        eq(400, post("/text", xc(), mp(part("t", null, b(" \r\n")))).code, "空白");
        eq(403, post("/text", MP, mp(part("t", null, b("x")))).code, "文字沒有 CSRF");
        List<String> before = dir();
        byte[] max = new byte[TransferServer.MAX_TEXT + 1];
        Arrays.fill(max, (byte) 'a');
        r = post("/text", xc(), mp(part("t", null, max)));
        ok(r.code == 413 && r.text.contains("上限") && r.text.contains("沒有存檔"), "超過上限要說明");
        eq(413, post("/text", xc(), mp(part("t", null, new byte[7 << 20]))).code, "超過很多");
        eq(before, dir(), "超過上限不會存半份");
        eq(200, post("/text", xc(), mp(part("t", null, Arrays.copyOf(max, max.length - 1)))).code, "剛好上限");
        eq(400, post("/text", xc(), mp(part("t", null, new byte[]{(byte) 0xff, 'a'}))).code, "不是 UTF-8");
        noPart("文字");
    }

    static void download() throws Exception {
        Files.write(new File(notes, "書摘 1.md").toPath(), b("# 筆記"));
        ok(get("/").text.contains("from=notes&amp;name=%E6%9B%B8%E6%91%98%201.md"), "列出書摘");
        Res r = get("/download?from=notes&name=" + TransferHttp.pct("書摘 1.md"));
        eq("# 筆記", r.text, "下載書摘");
        ok(r.h("content-disposition").equals("attachment; filename=\"__ 1.md\"; filename*=UTF-8''%E6%9B%B8%E6%91%98%201.md"), "下載檔名");
        eq(40 << 20, get("/download?from=books&name=" + TransferHttp.pct("大檔.pdf")).body.length, "下載大檔");
        for (String q : new String[]{"from=books&name=..%2Fsecret.txt", "from=books&name=%2Fetc%2Fpasswd", "from=etc&name=a", "from=notes&name=..%2FBooks%2Fa.epub", "name=a.epub", ""})
            eq(404, get("/download?" + q).code, "不能下載 " + q);
        eq(404, form("/delete", "csrf", csrf, "name", "../clipboard/書摘 1.md").code, "書摘不能刪");
    }

    static void limits() throws Exception {
        List<Socket> l = new ArrayList<>();
        for (int i = 0; i < TransferServer.MAX_CONN; i++) l.add(new Socket(IP, srv.port));
        Thread.sleep(300);
        eq(503, get("/").code, "同時連線上限");
        for (Socket s : l) s.close();
        Thread.sleep(300);
        eq(200, get("/").code, "釋放後恢復");
        srv.headMs = 300;
        try (Socket s = new Socket(IP, srv.port)) {
            s.getOutputStream().write(b("GET / HTTP/1.1\r\n"));
            eq(408, read(s).code, "標頭送太慢");
        }
        srv.headMs = TransferServer.HEAD_MS;
        eq(431, raw(b(head("GET", "/", "X: " + "y".repeat(20_000) + "\r\n\r\n"))).code, "標頭太長");
    }

    static void ports() throws Exception {
        try (ServerSocket used = new ServerSocket(0, 1, IP)) {
            int p = used.getLocalPort();
            try (TransferServer s = new TransferServer(IP, new int[]{p, 0}, books, notes, "1", () -> 0, f -> 0)) { ok(s.port != p, "改用下一個連接埠"); }
            try { new TransferServer(IP, new int[]{p, p}, books, notes, "1", () -> 0, f -> 0); throw new AssertionError("應該開不起來"); }
            catch (BindException e) { ok(e.getMessage().contains("都不能用"), "占用訊息"); }
        }
    }

    static void lock() throws Exception {
        String keep = cookie;
        cookie = "";
        for (int i = 0; i < 4; i++) eq(403, form("/login", "t", srv.auth.loginToken, "pin", "000000").code, "錯碼");
        Res r = form("/login", "t", srv.auth.loginToken, "pin", "000000");
        ok(r.code == 429 && r.text.contains("5 分鐘") && !r.h("retry-after").isEmpty(), "鎖定");
        eq(429, form("/login", "t", srv.auth.loginToken, "pin", srv.auth.pin).code, "鎖定中正確的碼也不收");
        cookie = keep;
        ok(get("/").text.contains("閱讀器上的書"), "已登入的不受影響");
        skew[0] += 300_000;
        login();
        eq(200, form("/logout", "csrf", csrf).code, "登出");
        eq(401, get("/download?from=books&name=a.epub").code, "登出後失效");
    }

    static void wipe(File f) { File[] l = f.listFiles(); if (l != null) for (File x : l) wipe(x); f.delete(); }
}
