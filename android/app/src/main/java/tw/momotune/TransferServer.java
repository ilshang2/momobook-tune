package tw.momotune;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.function.ToLongFunction;

/**
 * 無線傳書的網頁伺服器本體（不依賴 Android，可在電腦上測試）。
 * 走明文 HTTP：同網段的人仍可能竊聽到驗證碼與檔案內容，只適合可信任的家用網路，用完就關。
 */
final class TransferServer implements Closeable {
    static final long GB = 1L << 30, RESERVE = 300L << 20;
    static final int MAX_CONN = 12, MAX_TEXT = 5 << 20, HEAD_MS = 15_000, STALL_MS = 60_000;
    static final String COOKIE = "momotune";
    private static final long OVERHEAD = 1 << 20; // multipart 標頭與分界的餘裕
    private static final Object TEXT_LOCK = new Object();

    /** 單檔上限與時限；測試會調小。 */
    long maxFile = 2 * GB;
    int stallMs = STALL_MS, headMs = HEAD_MS;
    final TransferAuth auth;
    final int port;
    /** 瀏覽器必須用這個位址開，Host 不符就拒絕（擋 DNS rebinding）。 */
    final String host;
    /** 登入後最近一次動作的時間，閒置關閉用；沒登入的連線不會延長它。 */
    volatile long lastUse;
    /** 最近一次傳書結果，給閱讀器畫面看。 */
    volatile String lastResult = "";

    private final File books, notes;
    private final LongSupplier clock;
    private final ToLongFunction<File> free;
    private final ServerSocket server;
    private final Set<Conn> conns = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    /** 依序試 ports，全部被占用時丟 BindException。free 回傳某個資料夾所在磁碟的可用空間。 */
    TransferServer(InetAddress ip, int[] ports, File books, File notes, String pin, LongSupplier clock, ToLongFunction<File> free) throws IOException {
        this.books = books; this.notes = notes; this.clock = clock; this.free = free;
        auth = new TransferAuth(pin, clock);
        lastUse = clock.getAsLong();
        ServerSocket s = null;
        for (int p : ports) {
            ServerSocket t = new ServerSocket();
            try {
                t.setReuseAddress(true);
                t.bind(new InetSocketAddress(ip, p), 16);
                s = t;
                break;
            } catch (BindException e) { t.close(); }
            catch (IOException e) { t.close(); throw e; }
        }
        if (s == null) throw new BindException("連接埠 " + ports[0] + "–" + ports[ports.length - 1] + " 都不能用，請先關掉其他傳檔程式");
        server = s;
        port = s.getLocalPort();
        host = ip.getHostAddress() + ":" + port;
    }

    /** 一直接連線，直到 close()。 */
    void serve() throws IOException {
        TransferFiles.sweep(books);
        while (!closed) {
            Socket s;
            try { s = server.accept(); } catch (IOException e) { if (closed) return; throw e; }
            Conn c = new Conn(s);
            if (conns.size() >= MAX_CONN * 2) { c.kill(); continue; } // 超過 MAX_CONN 先回說明，再多就直接切斷
            conns.add(c);
            if (closed) { c.kill(); return; }
            Thread t = new Thread(() -> { try { handle(c); } finally { c.kill(); conns.remove(c); } }, "transfer-conn");
            t.setDaemon(true);
            t.start();
        }
    }

    /** 定期呼叫：切掉卡住不動的連線（對方不收資料時，寫入本身沒有逾時）。 */
    void reap() {
        long now = clock.getAsLong();
        for (Conn c : conns) if (now - c.progress > stallMs + 5000L) c.kill();
    }

    @Override public void close() {
        closed = true;
        try { server.close(); } catch (IOException ignored) {}
        for (Conn c : conns) c.kill();
    }

    /** 一條連線：讀取有「多久沒動靜」與「標頭總時間」兩種時限。 */
    private final class Conn extends InputStream {
        final Socket sock;
        volatile long progress = clock.getAsLong();
        boolean authed;
        private long deadline = progress + headMs;

        Conn(Socket s) { sock = s; }

        void kill() { try { sock.close(); } catch (IOException ignored) {} }

        /** 標頭收完、確認身分後才放寬總時間。 */
        void longBody() { deadline = Long.MAX_VALUE; }

        @Override public int read() throws IOException { byte[] b = new byte[1]; return read(b, 0, 1) < 0 ? -1 : b[0] & 255; }

        @Override public int read(byte[] b, int off, int n) throws IOException {
            long left = deadline - clock.getAsLong();
            if (left <= 0) throw new TransferHttp.Problem(408, "等太久，連線逾時");
            sock.setSoTimeout((int) Math.min(stallMs, left));
            try {
                int r = sock.getInputStream().read(b, off, n);
                touch();
                return r;
            } catch (SocketTimeoutException e) {
                throw new TransferHttp.Problem(408, "太久沒有收到資料，連線逾時，請重傳");
            }
        }

        void touch() { progress = clock.getAsLong(); if (authed) lastUse = progress; }

        void write(byte[] b, int n) throws IOException { sock.getOutputStream().write(b, 0, n); touch(); }
    }

    private void handle(Conn c) {
        TransferHttp.Request r = null;
        TransferHttp.Body body = null;
        try {
            if (conns.size() > MAX_CONN) throw new TransferHttp.Problem(503, "同時連線太多，請稍後再試");
            InputStream in = new BufferedInputStream(c, 65536);
            r = TransferHttp.parse(in);
            if (r == null) return;
            if (!r.header("host").equals(host)) throw new TransferHttp.Problem(403, "網址不正確，請用閱讀器畫面上的網址開啟");
            boolean post = r.method.equals("POST");
            if (!post && !r.method.equals("GET")) throw new TransferHttp.Problem(405, "不支援的動作");
            body = new TransferHttp.Body(in, Math.max(0, r.length));
            if (post) {
                if (r.headers.containsKey("origin") && !r.header("origin").equals("http://" + host)) throw new TransferHttp.Problem(403, "來源網站不符，已拒絕");
                if (r.length < 0) throw new TransferHttp.Problem(411, "缺少內容長度");
            }
            route(c, r, body, post);
        } catch (TransferHttp.Problem e) {
            fail(c, r, body, e);
        } catch (OutOfMemoryError e) {
            fail(c, r, body, new TransferHttp.Problem(500, "閱讀器記憶體不足，沒有存檔"));
        } catch (IOException | RuntimeException e) {
            fail(c, r, body, new TransferHttp.Problem(500, "連線中斷或閱讀器處理失敗，沒有存檔，請再試一次"));
        }
    }

    private void fail(Conn c, TransferHttp.Request r, TransferHttp.Body body, TransferHttp.Problem e) {
        if (closed) return;
        if (r != null && c.authed && (r.path.equals("/upload") || r.path.equals("/text"))) lastResult = e.getMessage();
        try {
            reply(c, r, e.code, e.getMessage());
            // 對方還在送就直接關，瀏覽器只會看到「連線重設」而看不到原因，所以先收掉一小段再關
            c.sock.shutdownOutput();
            if (body != null && body.left == 0) return;
            byte[] b = new byte[65536];
            c.sock.setSoTimeout(1000);
            InputStream in = c.sock.getInputStream();
            long end = System.nanoTime() + 3_000_000_000L;
            while (System.nanoTime() < end && in.read(b) > 0) { /* 丟掉 */ }
        } catch (IOException ignored) {}
    }

    private void route(Conn c, TransferHttp.Request r, TransferHttp.Body body, boolean post) throws IOException {
        if (r.path.equals("/favicon.ico")) throw new TransferHttp.Problem(404, "沒有圖示");
        if (r.path.equals("/login") && post) { login(c, TransferHttp.form(body, r.length, 4096)); return; }
        String sid = r.cookie(COOKIE), csrf = auth.csrf(sid);
        if (csrf == null) {
            if (!post && r.path.equals("/")) { html(c, 200, TransferPage.login(auth.loginToken, locked()), ""); return; }
            throw new TransferHttp.Problem(401, "還沒登入或登入已失效，請輸入閱讀器上的驗證碼");
        }
        c.authed = true;
        c.touch();
        if (!post) {
            if (r.path.equals("/")) html(c, 200, TransferPage.main(csrf, TransferFiles.list(books), TransferFiles.list(notes), room(), maxFile), "");
            else if (r.path.equals("/download")) download(c, r);
            else if (r.path.matches("/(login|upload|text|delete|logout)")) throw new TransferHttp.Problem(405, "這個動作只能從網頁按鈕執行");
            else throw new TransferHttp.Problem(404, "找不到這一頁");
            return;
        }
        switch (r.path) {
            case "/upload": case "/text": {
                boolean text = r.path.equals("/text");
                if (r.length > (text ? MAX_TEXT + 65536L : maxFile + OVERHEAD))
                    throw new TransferHttp.Problem(413, text ? tooLong() : "檔案太大，一次上限 " + size(maxFile));
                if (r.length > room()) throw noRoom();
                String token = r.header("x-csrf");
                if (!token.isEmpty() && !TransferAuth.same(csrf, token)) throw badCsrf();
                TransferMultipart m = new TransferMultipart(body, TransferMultipart.boundary(r.header("content-type")));
                if (r.header("expect").equalsIgnoreCase("100-continue")) {
                    byte[] go = "HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII);
                    c.write(go, go.length);
                }
                c.longBody();
                String msg = text ? text(m, body, csrf, !token.isEmpty()) : upload(m, body, csrf, !token.isEmpty());
                lastResult = msg;
                reply(c, r, 200, msg);
                return;
            }
            case "/delete": {
                String f = TransferHttp.form(body, r.length, 8192);
                if (!TransferAuth.same(csrf, TransferHttp.arg(f, "csrf"))) throw badCsrf();
                String name = TransferHttp.arg(f, "name");
                File x = TransferFiles.resolve(books, name);
                if (x == null) throw new TransferHttp.Problem(404, "找不到檔案");
                if (!x.delete()) throw new TransferHttp.Problem(500, "刪除失敗：" + name);
                reply(c, r, 200, "已刪除：" + name);
                return;
            }
            case "/logout": {
                if (!TransferAuth.same(csrf, TransferHttp.arg(TransferHttp.form(body, r.length, 4096), "csrf"))) throw badCsrf();
                auth.logout(sid);
                html(c, 200, TransferPage.login(auth.loginToken, "已登出"), "Set-Cookie: " + COOKIE + "=; Max-Age=0; Path=/; HttpOnly; SameSite=Strict\r\n");
                return;
            }
            default: throw new TransferHttp.Problem(404, "找不到這一頁");
        }
    }

    private static TransferHttp.Problem badCsrf() { return new TransferHttp.Problem(403, "頁面已過期，請重新整理後再試"); }

    private String locked() {
        long ms = auth.lockedMs();
        return ms <= 0 ? "" : "錯太多次，已鎖定，請 " + (ms + 59_999) / 60_000 + " 分鐘後再試";
    }

    private void login(Conn c, String form) throws IOException {
        if (!TransferAuth.same(auth.loginToken, TransferHttp.arg(form, "t"))) {
            html(c, 403, TransferPage.login(auth.loginToken, "頁面已過期，請再輸入一次"), "");
            return;
        }
        String s = auth.login(TransferHttp.arg(form, "pin").trim());
        if (s != null) {
            c.authed = true;
            head(c, 303, "text/plain; charset=utf-8", 0, "Location: /\r\nSet-Cookie: " + COOKIE + "=" + s + "; Path=/; HttpOnly; SameSite=Strict\r\n");
            return;
        }
        String l = locked();
        if (l.isEmpty()) html(c, 403, TransferPage.login(auth.loginToken, "驗證碼錯誤，還可以試 " + auth.triesLeft() + " 次"), "");
        else html(c, 429, TransferPage.login(auth.loginToken, l), "Retry-After: " + (auth.lockedMs() / 1000 + 1) + "\r\n");
    }

    // ---- 存檔 ----

    /** 扣掉保留空間後還能放多少。 */
    private long room() {
        File d = books;
        while (d != null && !d.exists()) d = d.getParentFile();
        return Math.max(0, (d == null ? 0 : free.applyAsLong(d)) - RESERVE);
    }

    private static TransferHttp.Problem noRoom() { return new TransferHttp.Problem(507, "閱讀器空間不足（要保留 300 MB），沒有存檔"); }

    private static String tooLong() { return "文字太長，上限 " + size(MAX_TEXT) + "（約 170 萬個中文字），沒有存檔；請分段，或存成 .txt 用檔案上傳"; }

    static String size(long b) {
        if (b < 1 << 20) return (b + 1023) / 1024 + " KB";
        return b >= GB ? String.format(Locale.ROOT, "%.1f GB", b / (double) GB) : String.format(Locale.ROOT, "%.1f MB", b / 1048576.0);
    }

    /** 寫暫存檔，同時檢查單檔上限與剩餘空間；寫入失敗換成看得懂的訊息。 */
    private final class PartOut extends OutputStream {
        final File part = TransferFiles.newPart(books);
        private final FileOutputStream out;
        private long n, nextCheck;

        PartOut() throws IOException { out = new FileOutputStream(part); }

        @Override public void write(int b) throws IOException { write(new byte[]{(byte) b}, 0, 1); }

        @Override public void write(byte[] b, int off, int len) throws IOException {
            if ((n += len) > maxFile) throw new TransferHttp.Problem(413, "檔案太大，單檔上限 " + size(maxFile));
            if (n > nextCheck) { if (room() < len) throw noRoom(); nextCheck = n + (4 << 20); }
            try { out.write(b, off, len); }
            catch (IOException e) { throw room() < (8 << 20) ? noRoom() : new TransferHttp.Problem(500, "寫入閱讀器失敗，沒有存檔"); }
        }

        @Override public void close() throws IOException { out.close(); }

        /** 確定寫進儲存空間才改名，避免突然沒電留下壞檔。 */
        void sync() throws IOException { out.getFD().sync(); }
    }

    /** multipart 結尾後面只該剩一個換行；要收到 Content-Length 說好的長度才算完整。 */
    private static void finish(TransferHttp.Body body) throws IOException {
        if (body.left > 65536) throw new TransferHttp.Problem(400, "上傳格式錯誤");
        byte[] b = new byte[1024];
        while (body.read(b, 0, b.length) > 0) { /* 丟掉 */ }
    }

    private String upload(TransferMultipart m, TransferHttp.Body body, String csrf, boolean ok) throws IOException {
        List<File> parts = new ArrayList<>(); // 收完、等著改名
        List<String> names = new ArrayList<>(), log = new ArrayList<>();
        File now = null; // 正在寫的
        try {
            while (m.next()) {
                if (m.filename == null) {
                    if (!m.field.equals("csrf")) { m.copy(null); continue; }
                    if (!TransferAuth.same(csrf, field(m, 256))) throw badCsrf();
                    ok = true;
                    continue;
                }
                if (!ok) throw badCsrf(); // 權杖必須排在檔案前面
                if (m.filename.isEmpty()) { m.copy(null); continue; }
                String name = TransferFiles.clean(m.filename);
                if (!TransferFiles.allowed(name)) { m.copy(null); log.add("不支援的格式，沒有存檔：" + name); continue; }
                if (parts.size() >= 100) throw new TransferHttp.Problem(413, "一次最多 100 個檔案");
                PartOut o = new PartOut();
                now = o.part;
                long n;
                try (o) { n = m.copy(o); o.sync(); }
                if (n == 0) { now.delete(); log.add("空檔案，沒有存檔：" + name); }
                else { parts.add(now); names.add(name); }
                now = null;
            }
            finish(body);
            // 走到這裡代表整份 multipart 都收完了，才換成正式檔名
            int bad = log.size();
            for (int i = 0; i < parts.size(); i++) log.add("已傳到閱讀器：" + TransferFiles.commit(parts.get(i), books, names.get(i)).getName());
            if (log.isEmpty()) throw new TransferHttp.Problem(400, "沒有收到檔案");
            String msg = String.join("\n", log);
            if (bad == log.size()) throw new TransferHttp.Problem(415, msg);
            return msg;
        } finally {
            if (now != null) now.delete();
            for (File f : parts) f.delete(); // 已改名的不在了，剩下的都是殘檔
        }
    }

    private String text(TransferMultipart m, TransferHttp.Body body, String csrf, boolean ok) throws IOException {
        synchronized (TEXT_LOCK) { // 一次處理一篇，記憶體用量才有上限
            String t = null;
            while (m.next()) {
                if (m.field.equals("csrf")) { if (!TransferAuth.same(csrf, field(m, 256))) throw badCsrf(); ok = true; }
                else if (m.field.equals("t")) { if (!ok) throw badCsrf(); t = field(m, MAX_TEXT).trim(); }
                else m.copy(null);
            }
            finish(body);
            if (!ok) throw badCsrf();
            if (t == null || t.isEmpty()) throw new TransferHttp.Problem(400, "沒有內容");
            int nl = t.indexOf('\n');
            String first = (nl < 0 ? t : t.substring(0, nl)).trim();
            if (first.codePointCount(0, first.length()) > 20) first = first.substring(0, first.offsetByCodePoints(0, 20));
            String name = TransferFiles.clean(first.replace('/', '_').replace('\\', '_') + ".epub");
            PartOut o = new PartOut();
            try {
                try (o; OutputStream b = new java.io.BufferedOutputStream(o, 65536)) { Epub.write(b, first, t); b.flush(); o.sync(); }
                return "已存成：" + TransferFiles.commit(o.part, books, name).getName();
            } finally { o.part.delete(); }
        }
    }

    private static final class TooLong extends RuntimeException {}

    /** 讀一個文字欄位；超過上限就拒絕，不會只存前半段。 */
    private static String field(TransferMultipart m, int max) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream() {
            @Override public synchronized void write(byte[] a, int off, int len) {
                if (count + len > max) throw new TooLong();
                super.write(a, off, len);
            }
        };
        try { m.copy(b); } catch (TooLong e) { throw new TransferHttp.Problem(413, max == MAX_TEXT ? tooLong() : "欄位太長"); }
        try { return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(b.toByteArray())).toString(); }
        catch (CharacterCodingException e) { throw new TransferHttp.Problem(400, "文字編碼不是 UTF-8"); }
    }

    // ---- 回應 ----

    private void download(Conn c, TransferHttp.Request r) throws IOException {
        String from = TransferHttp.arg(r.query, "from");
        File dir = from.equals("books") ? books : from.equals("notes") ? notes : null;
        File f = dir == null ? null : TransferFiles.resolve(dir, TransferHttp.arg(r.query, "name"));
        if (f == null) throw new TransferHttp.Problem(404, "找不到檔案");
        try (InputStream in = new FileInputStream(f)) {
            long left = f.length();
            String ascii = f.getName().replaceAll("[^A-Za-z0-9._ -]", "_");
            head(c, 200, "application/octet-stream", left, "Content-Disposition: attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + TransferHttp.pct(f.getName()) + "\r\n");
            byte[] b = new byte[65536];
            for (int n; left > 0 && (n = in.read(b, 0, (int) Math.min(b.length, left))) > 0; left -= n) c.write(b, n);
        } catch (IOException e) { c.kill(); } // 標頭已送出，只能直接斷線，瀏覽器會顯示下載失敗
    }

    /** 網頁上的程式要純文字；沒有 JavaScript 時給一頁結果。 */
    private void reply(Conn c, TransferHttp.Request r, int code, String msg) throws IOException {
        if (r != null && r.headers.containsKey("x-csrf")) {
            byte[] b = msg.getBytes(StandardCharsets.UTF_8);
            head(c, code, "text/plain; charset=utf-8", b.length, "");
            c.write(b, b.length);
        } else html(c, code, code == 401 ? TransferPage.login(auth.loginToken, msg) : TransferPage.result(msg), "");
    }

    private void html(Conn c, int code, String html, String extra) throws IOException {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        head(c, code, "text/html; charset=utf-8", b.length, extra);
        c.write(b, b.length);
    }

    private void head(Conn c, int code, String type, long len, String extra) throws IOException {
        String n = "'nonce-" + TransferPage.NONCE + "'";
        // Referrer-Policy 不能用 no-referrer：那會讓瀏覽器送 Origin: null，被自己的檢查擋掉
        byte[] b = ("HTTP/1.1 " + code + (code < 400 ? " OK" : " Error") + "\r\nContent-Type: " + type + "\r\nContent-Length: " + len
                + "\r\nConnection: close\r\nCache-Control: no-store\r\nX-Content-Type-Options: nosniff\r\nX-Frame-Options: DENY\r\nReferrer-Policy: same-origin"
                + "\r\nContent-Security-Policy: default-src 'none'; style-src " + n + "; script-src " + n
                + "; connect-src 'self'; form-action 'self'; base-uri 'none'; frame-ancestors 'none'\r\n" + extra + "\r\n").getBytes(StandardCharsets.ISO_8859_1);
        c.write(b, b.length);
    }
}
