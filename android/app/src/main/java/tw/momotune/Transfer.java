package tw.momotune;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

/**
 * 無線傳書：在區網開一個網頁（http://閱讀器IP:8080），手機或電腦選檔上傳到 /sdcard/Books。
 * 需要輸入閱讀器畫面上顯示的 4 位數驗證碼；閒置 30 分鐘自動關閉。
 */
public class Transfer extends Service {
    static final int PORT = 8080;
    static final File DIR = new File("/sdcard/Books");
    static volatile boolean running;
    static volatile String pin = "", url = "";
    private ServerSocket server;
    private volatile long lastUse;

    static void start(Context c) { c.startForegroundService(new Intent(c, Transfer.class)); }
    static void stop(Context c) { c.stopService(new Intent(c, Transfer.class)); }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (running) return START_NOT_STICKY;
        pin = String.format(Locale.ROOT, "%04d", new SecureRandom().nextInt(10000));
        url = "http://" + ip() + ":" + PORT;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("transfer", "無線傳書", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "transfer")
                .setSmallIcon(R.drawable.ic_tile)
                .setContentTitle("無線傳書 " + url)
                .setContentText("驗證碼 " + pin + "　閒置 30 分鐘自動關閉")
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
                .build();
        startForeground(1, n);
        running = true;
        lastUse = System.currentTimeMillis();
        new Thread(this::serve, "transfer").start();
        new Thread(() -> {
            while (running) {
                try { Thread.sleep(60_000); } catch (InterruptedException e) { return; }
                if (System.currentTimeMillis() - lastUse > 30 * 60_000L) { stopSelf(); return; }
            }
        }, "transfer-idle").start();
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    private String ip() {
        int a = ((WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE)).getConnectionInfo().getIpAddress();
        return (a & 255) + "." + (a >> 8 & 255) + "." + (a >> 16 & 255) + "." + (a >> 24 & 255);
    }

    private void serve() {
        try (ServerSocket s = new ServerSocket(PORT)) {
            server = s;
            while (running) {
                Socket c = s.accept();
                new Thread(() -> handle(c)).start();
            }
        } catch (IOException e) {
            if (running) stopSelf();
        }
    }

    private void handle(Socket sock) {
        lastUse = System.currentTimeMillis();
        try (Socket c = sock) {
            c.setSoTimeout(60_000);
            InputStream in = new BufferedInputStream(c.getInputStream(), 65536);
            OutputStream out = c.getOutputStream();
            String req = line(in);
            if (req == null) return;
            long len = 0; String type = "";
            for (String h; (h = line(in)) != null && !h.isEmpty(); ) {
                String k = h.toLowerCase(Locale.ROOT);
                if (k.startsWith("content-length:")) len = Long.parseLong(h.substring(15).trim());
                if (k.startsWith("content-type:")) type = h.substring(13).trim();
            }
            String[] r = req.split(" ");
            if (r.length < 2) return;
            String q = r[1].contains("?") ? r[1].substring(r[1].indexOf('?') + 1) : "";
            String given = arg(q, "pin");
            if (r[0].equals("POST") && (r[1].startsWith("/text") || r[1].startsWith("/delete"))) {
                if (!given.equals(pin)) { reply(out, 403, "驗證碼錯誤"); return; }
                byte[] body = readN(in, (int) Math.min(len, 2_000_000));
                String form = new String(body, StandardCharsets.UTF_8);
                if (r[1].startsWith("/delete")) {
                    String name = new File(arg(form, "name")).getName();
                    File f = new File(DIR, name);
                    reply(out, 200, !name.isEmpty() && f.isFile() && f.delete() ? "已刪除：" + name : "找不到檔案");
                } else {
                    String text = arg(form, "t");
                    if (text.trim().isEmpty()) { reply(out, 400, "沒有內容"); return; }
                    String first = text.trim().split("\n", 2)[0].replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "").trim();
                    if (first.length() > 20) first = first.substring(0, 20);
                    DIR.mkdirs();
                    String title = first.isEmpty() ? "筆記" : first;
                    File f = unique(title + ".epub");
                    try (OutputStream o = new FileOutputStream(f)) { o.write(Epub.make(title, text)); }
                    reply(out, 200, "已存成：" + f.getName());
                }
                return;
            }
            if (r[0].equals("POST") && r[1].startsWith("/upload")) {
                if (!given.equals(pin)) { reply(out, 403, "驗證碼錯誤"); return; }
                int b = type.indexOf("boundary=");
                if (b < 0) { reply(out, 400, "格式錯誤"); return; }
                String saved = multipart(in, type.substring(b + 9).replace("\"", ""), len);
                reply(out, 200, saved.isEmpty() ? "沒有收到檔案" : "已傳到閱讀器：" + saved);
            } else {
                page(out);
            }
        } catch (Exception ignored) {}
    }

    /** 逐段讀 multipart，每個檔案直接寫到 /sdcard/Books，回傳存好的檔名。 */
    private String multipart(InputStream in, String boundary, long len) throws IOException {
        byte[] delim = ("\r\n--" + boundary).getBytes(StandardCharsets.ISO_8859_1);
        DIR.mkdirs();
        StringBuilder saved = new StringBuilder();
        line(in); // 第一個 --boundary
        while (true) {
            String name = null;
            for (String h; (h = line(in)) != null && !h.isEmpty(); ) {
                int f = h.indexOf("filename=\"");
                if (f >= 0) name = h.substring(f + 10, h.indexOf('"', f + 10));
            }
            OutputStream o = null;
            File tmp = null, dst = null;
            if (name != null && !name.isEmpty()) {
                name = new File(name.replace('\\', '/')).getName().replaceAll("[\\x00-\\x1f]", "");
                dst = unique(name);
                tmp = new File(DIR, "." + dst.getName() + ".part");
                o = new BufferedOutputStream(new FileOutputStream(tmp), 65536);
            }
            boolean more = copyUntil(in, delim, o);
            if (o != null) {
                o.close();
                if (tmp.length() > 0 && tmp.renameTo(dst)) saved.append(saved.length() > 0 ? "、" : "").append(dst.getName());
                else tmp.delete();
            }
            lastUse = System.currentTimeMillis();
            if (!more) break;
        }
        return saved.toString();
    }

    /** 把資料複製到 out，直到遇到 delim；回傳後面還有沒有下一段。 */
    private static boolean copyUntil(InputStream in, byte[] delim, OutputStream out) throws IOException {
        int n = delim.length, matched = 0;
        byte[] pend = new byte[n];
        int c;
        while ((c = in.read()) != -1) {
            if (c == (delim[matched] & 255)) {
                pend[matched++] = (byte) c;
                if (matched == n) {
                    int a = in.read(), b = in.read(); // "\r\n" = 下一段，"--" = 結束
                    return !(a == '-' && b == '-');
                }
            } else {
                if (matched > 0) {
                    // 回頭找最長的可能前綴（delim 開頭是 \r，簡單處理：整段寫出後重新比對這個字元）
                    if (out != null) out.write(pend, 0, matched);
                    matched = 0;
                    if (c == (delim[0] & 255)) { pend[matched++] = (byte) c; continue; }
                }
                if (out != null) out.write(c);
            }
        }
        return false;
    }

    private static String arg(String q, String key) {
        for (String kv : q.split("&")) {
            int e = kv.indexOf('=');
            if (e > 0 && kv.substring(0, e).equals(key)) {
                try { return URLDecoder.decode(kv.substring(e + 1), "UTF-8"); } catch (Exception ex) { return ""; }
            }
        }
        return "";
    }

    private static byte[] readN(InputStream in, int n) throws IOException {
        byte[] b = new byte[Math.max(n, 0)];
        int off = 0, r;
        while (off < n && (r = in.read(b, off, n - off)) > 0) off += r;
        return off == n ? b : Arrays.copyOf(b, off);
    }

    private static File unique(String name) {
        File f = new File(DIR, name);
        if (!f.exists()) return f;
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 2; ; i++) { f = new File(DIR, base + " (" + i + ")" + ext); if (!f.exists()) return f; }
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        int c;
        while ((c = in.read()) != -1) {
            if (c == '\n') break;
            if (c != '\r') b.write(c);
            if (b.size() > 8192) break;
        }
        if (c == -1 && b.size() == 0) return null;
        return b.toString("UTF-8");
    }

    private static void reply(OutputStream out, int code, String msg) throws IOException {
        String html = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<body style='font:20px sans-serif;margin:2em'><p>" + esc(msg) + "</p><p><a href='/'>再傳一個</a></p>";
        send(out, code, html);
    }

    private void page(OutputStream out) throws IOException {
        StringBuilder list = new StringBuilder();
        File[] fs = DIR.listFiles();
        if (fs != null) {
            Arrays.sort(fs, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File f : fs) if (!f.getName().startsWith(".")) list.append("<li>").append(esc(f.getName()))
                    .append(String.format(Locale.ROOT, " <small>(%.1f MB)</small> ", f.length() / 1048576.0))
                    .append("<form method=post style='display:inline' onsubmit=\"if(!confirm('刪除？'))return false;this.action='/delete?pin='+encodeURIComponent(document.forms[0].p.value)\">")
                    .append("<input type=hidden name=name value=\"").append(esc(f.getName()).replace("\"", "&quot;")).append("\"><button>刪除</button></form></li>");
        }
        String html = "<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
                + "<title>傳書到 momoBOOK</title><body style='font:20px sans-serif;margin:1.5em;max-width:40em'>"
                + "<h1>傳書到 momoBOOK</h1>"
                + "<form method=post enctype=multipart/form-data onsubmit=\"this.action='/upload?pin='+encodeURIComponent(this.p.value);document.getElementById('s').textContent='傳送中…'\">"
                + "<p>驗證碼（閱讀器通知列上的 4 位數）<br><input name=p inputmode=numeric maxlength=4 style='font-size:28px;width:5em'></p>"
                + "<p><input type=file name=f multiple accept='.epub,.pdf,.txt,.mobi,.azw3,.cbz,.fb2,.djvu' style='font-size:20px'></p>"
                + "<p><button style='font-size:24px;padding:.4em 1.5em'>傳送</button> <span id=s></span></p></form>"
                + "<h2>傳一段文字</h2><form method=post onsubmit=\"this.action='/text?pin='+encodeURIComponent(document.forms[0].p.value)\">"
                + "<textarea name=t rows=6 style='width:100%;font-size:18px' placeholder='貼上文章或筆記，會變成一本 EPUB 電子書（第一行當書名）'></textarea>"
                + "<p><button style='font-size:20px'>存到閱讀器</button>（驗證碼用上面那一格）</p></form>"
                + "<p>檔案會放在閱讀器的 <b>/sdcard/Books</b>，用 KOReader 或 momoBOOK「本機書」開啟。</p>"
                + "<h2>已經在閱讀器上的檔案</h2><ul>" + list + "</ul>";
        send(out, 200, html);
    }

    private static void send(OutputStream out, int code, String html) throws IOException {
        byte[] b = html.getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + code + " OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
        out.write(b);
        out.flush();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
