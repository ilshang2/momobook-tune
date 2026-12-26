// SRC: android/app/src/main/java/tw/momotune/TransferHttp.java android/app/src/main/java/tw/momotune/TransferMultipart.java android/app/src/main/java/tw/momotune/TransferAuth.java android/app/src/main/java/tw/momotune/TransferFiles.java android/app/src/main/java/tw/momotune/TransferQrCode.java android/app/src/main/java/tw/momotune/Epub.java
package tw.momotune;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** 無線傳書的純邏輯：HTTP 解析、multipart、鎖定、檔名、QR、EPUB。 */
public class TransferPartsTest {
    static void eq(Object a, Object b, String what) { if (!java.util.Objects.equals(a, b)) throw new AssertionError(what + "\n  預期 " + a + "\n  實際 " + b); }
    static void ok(boolean b, String what) { if (!b) throw new AssertionError(what); }
    interface Act { void run() throws Exception; }
    static void problem(int code, Act a, String what) throws Exception {
        try { a.run(); } catch (TransferHttp.Problem e) { eq(code, e.code, what); return; }
        throw new AssertionError(what + "：應該要被拒絕");
    }
    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    /** 每次最多吐 step 個位元組，模擬網路把分界切成好幾段。 */
    static InputStream drip(byte[] d, int step) {
        return new ByteArrayInputStream(d) {
            @Override public synchronized int read(byte[] x, int o, int n) { return super.read(x, o, Math.min(n, step)); }
        };
    }

    public static void main(String[] a) throws Exception {
        http(); multipart(); bigStream(); lock(); names(); files(); epub(); qr();
        System.out.println("TransferPartsTest 通過");
    }

    static TransferHttp.Request req(String s) throws IOException { return TransferHttp.parse(new ByteArrayInputStream(b(s))); }

    static void http() throws Exception {
        TransferHttp.Request r = req("GET /download?from=books&name=%E6%9B%B8+1.epub HTTP/1.1\r\nHost: 1.2.3.4:8080\r\nCookie: a=b; momotune=xyz\r\n\r\n");
        eq("/download", r.path, "路徑"); eq("xyz", r.cookie("momotune"), "cookie"); eq(-1L, r.length, "沒有長度");
        eq("書 1.epub", TransferHttp.arg(r.query, "name"), "參數解碼");
        eq(null, req(""), "空連線");
        problem(400, () -> req("GET http://evil/ HTTP/1.1\r\n\r\n"), "絕對網址");
        problem(400, () -> req("GET / HTTP/1.1\r\nHost: a\r\nHost: b\r\n\r\n"), "重複 Host");
        problem(400, () -> req("GET / HTTP/1.1\r\nHost: a\r\n"), "標頭沒收完");
        problem(400, () -> req("POST / HTTP/1.1\r\nContent-Length: -5\r\n\r\n"), "負的長度");
        problem(411, () -> req("POST / HTTP/1.1\r\nTransfer-Encoding: chunked\r\n\r\n"), "分塊");
        problem(431, () -> req("GET / HTTP/1.1\r\nA: " + "x".repeat(9000) + "\r\n\r\n"), "單行太長");
        problem(431, () -> req("GET / HTTP/1.1\r\n" + ("A: " + "x".repeat(4000) + "\r\n").repeat(5) + "\r\n"), "標頭總長");
        problem(431, () -> req("GET / HTTP/1.1\r\n" + "A: 1\r\n".repeat(61) + "\r\n"), "標頭數量");
        problem(400, () -> TransferHttp.arg("a=%zz", "a"), "壞的百分比編碼");
        problem(400, () -> new TransferHttp.Body(new ByteArrayInputStream(new byte[3]), 5).readAllBytes(), "內容比說好的短");
        eq("&lt;a href=&quot;&#39;&amp;", TransferHttp.esc("<a href=\"'&"), "HTML 跳脫");
    }

    static final String B = "----XyZ";
    static byte[] part(String name, String file, byte[] data) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(b("--" + B + "\r\nContent-Disposition: form-data; name=\"" + name + "\"" + (file == null ? "" : "; filename=\"" + file + "\"\r\nContent-Type: x/y") + "\r\n\r\n"));
        o.write(data); o.write(b("\r\n"));
        return o.toByteArray();
    }
    static byte[] join(byte[]... p) throws IOException { ByteArrayOutputStream o = new ByteArrayOutputStream(); for (byte[] x : p) o.write(x); return o.toByteArray(); }

    static void multipart() throws Exception {
        byte[] rnd = new byte[200_000];
        new Random(1).nextBytes(rnd);
        // 內容裡放很像分界、但不是分界的字串
        byte[] tricky = b("\r\n--" + B.substring(0, 5) + "\r\n\r\n--" + B + "x\r\n--" + B + "-\r\r\n\r\n--" + B + "\r");
        byte[] body = join(part("csrf", null, b("tok")), part("f", "書.epub", rnd), part("f", "空.txt", new byte[0]), part("f", "t.txt", tricky), b("--" + B + "--\r\n"));
        for (int step : new int[]{1, 2, 3, 7, 13, 1000, 65535, 65536, 1 << 20}) {
            TransferMultipart m = new TransferMultipart(drip(body, step), B);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            ok(m.next(), "第一段"); eq("csrf", m.field, "欄位名"); eq(null, m.filename, "不是檔案");
            m.copy(o); eq("tok", o.toString("UTF-8"), "欄位內容");
            ok(m.next(), "第二段"); eq("書.epub", m.filename, "檔名"); o.reset();
            eq((long) rnd.length, m.copy(o), "長度"); ok(Arrays.equals(rnd, o.toByteArray()), "二進位內容 step=" + step);
            ok(m.next(), "第三段"); eq(0L, m.copy(null), "空檔");
            ok(m.next(), "第四段"); o.reset(); m.copy(o); ok(Arrays.equals(tricky, o.toByteArray()), "類似分界的內容 step=" + step);
            ok(!m.next(), "結尾");
        }
        // 讓分界落在 64 KB 緩衝區邊界的每個位置
        for (int n = 65536 - 200; n < 65536 + 20; n++) {
            byte[] d = Arrays.copyOf(rnd, n);
            TransferMultipart m = new TransferMultipart(new ByteArrayInputStream(join(part("f", "a", d), b("--" + B + "--"))), B);
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            ok(m.next(), "有檔案"); m.copy(o); ok(!m.next() && Arrays.equals(d, o.toByteArray()), "跨緩衝區 " + n);
        }
        // 沒讀內容就跳下一段，也要能略過
        TransferMultipart s = new TransferMultipart(new ByteArrayInputStream(body), B);
        int c = 0; while (s.next()) c++;
        eq(4, c, "略過內容");
        // 結尾分界之前的任何地方斷掉都要丟錯誤
        byte[] small = join(part("f", "a.txt", b("hello")), b("--" + B + "--"));
        for (int n = 0; n < small.length; n++) {
            byte[] cut = Arrays.copyOf(small, n);
            problem(400, () -> { TransferMultipart m = new TransferMultipart(new ByteArrayInputStream(cut), B); while (m.next()) m.copy(null); }, "斷在 " + n);
        }
        eq("a\"b.txt", TransferMultipart.param("Content-Disposition: form-data; name=\"f\"; filename=\"a\\\"b.txt\"", "filename"), "跳脫引號");
        eq("C:\\x\\a;b.txt", TransferMultipart.param("Content-Disposition: form-data; filename=\"C:\\x\\a;b.txt\"; name=f", "filename"), "反斜線與分號");
        eq("f", TransferMultipart.param("Content-Disposition: form-data; filename=\"name=x\"; name=f", "name"), "檔名裡有 name=");
        eq("abc", TransferMultipart.boundary("multipart/form-data; boundary=\"abc\""), "分界引號");
        problem(400, () -> TransferMultipart.boundary("text/plain"), "不是 multipart");
        problem(400, () -> TransferMultipart.boundary("multipart/form-data; boundary=" + "x".repeat(71)), "分界太長");
        problem(431, () -> new TransferMultipart(new ByteArrayInputStream(b("--" + B + "\r\nX: " + "y".repeat(100_000))), B).next(), "檔案標頭太長");
    }

    /** 256 MB 串流，整段只能配置很少的記憶體。 */
    static void bigStream() throws Exception {
        long size = 256L << 20;
        byte[] head = b("--" + B + "\r\nContent-Disposition: form-data; name=\"f\"; filename=\"big.pdf\"\r\n\r\n"), tail = b("\r\n--" + B + "--\r\n");
        InputStream in = new InputStream() {
            long pos;
            @Override public int read() { throw new IllegalStateException(); }
            @Override public int read(byte[] x, int o, int n) {
                long total = head.length + size + tail.length;
                if (pos >= total) return -1;
                if (pos < head.length) { n = (int) Math.min(n, head.length - pos); System.arraycopy(head, (int) pos, x, o, n); }
                else if (pos < head.length + size) { n = (int) Math.min(n, head.length + size - pos); Arrays.fill(x, o, o + n, (byte) '\r'); }
                else { int t = (int) (pos - head.length - size); n = Math.min(n, tail.length - t); System.arraycopy(tail, t, x, o, n); }
                pos += n;
                return n;
            }
        };
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long id = Thread.currentThread().getId(), before = mx.getThreadAllocatedBytes(id);
        TransferMultipart m = new TransferMultipart(in, B);
        ok(m.next(), "大檔");
        eq(size, m.copy(OutputStream.nullOutputStream()), "大檔長度");
        ok(!m.next(), "大檔結尾");
        long used = mx.getThreadAllocatedBytes(id) - before;
        ok(used < 1 << 20, "大檔配置了 " + used + " 位元組，應該和檔案大小無關");
    }

    static void lock() {
        long[] t = {1000};
        TransferAuth au = new TransferAuth("012345", () -> t[0]);
        String s = au.login("012345");
        ok(s != null && s.length() == 48, "登入");
        ok(au.csrf(s) != null && !au.csrf(s).equals(s), "CSRF 與工作階段不同");
        eq(null, au.csrf(""), "空 cookie"); eq(null, au.csrf(s + "0"), "錯 cookie");
        for (int i = 0; i < 4; i++) eq(null, au.login("000000"), "錯碼");
        eq(1, au.triesLeft(), "剩一次"); eq(0L, au.lockedMs(), "還沒鎖");
        eq(null, au.login("12345"), "少一位也算錯");
        eq(300_000L, au.lockedMs(), "鎖 5 分鐘");
        eq(null, au.login("012345"), "鎖定中正確的碼也不收");
        ok(au.csrf(s) != null, "已登入的人不受影響");
        t[0] += 299_999; eq(null, au.login("012345"), "還差一毫秒");
        t[0] += 1; ok(au.login("012345") != null, "時間到可以登入");
        for (int i = 0; i < 5; i++) au.login("x");
        eq(600_000L, au.lockedMs(), "第二次鎖 10 分鐘（登入成功不會重算）");
        for (int r = 0; r < 40; r++) { t[0] += au.lockedMs(); for (int i = 0; i < 5; i++) au.login("x"); ok(au.lockedMs() > 0 && au.lockedMs() <= TransferAuth.LOCK_MAX_MS, "鎖定時間不會溢位"); }
        au.logout(s); eq(null, au.csrf(s), "登出");
        for (int i = 0; i < 200; i++) ok(TransferAuth.newPin().matches("[0-9]{6}"), "6 位數");
    }

    static void names() {
        String[][] t = {
                {"書.epub", "書.epub"}, {"../../etc/passwd.txt", "passwd.txt"}, {"C:\\Users\\a\\b.pdf", "b.pdf"}, {"..\\..\\x.epub", "x.epub"},
                {".hidden.epub", "hidden.epub"}, {"...", "未命名"}, {"", "未命名"}, {".epub", "未命名.epub"}, {"a\u0000\n\u202Eb.epub", "ab.epub"},
                {"CON.txt", "_CON.txt"}, {"com1.tar.zip", "_com1.tar.zip"}, {"console.txt", "console.txt"}, {"a<b>:c?.epub", "a_b__c_.epub"},
                {"a.epub. . ", "a.epub"}, {"e\u0301.epub", "\u00e9.epub"}, {"\uD800x.epub", "x.epub"}, {"a%22b.epub", "a_b.epub"}};
        for (String[] x : t) eq(x[1], TransferFiles.clean(x[0]), "檔名 " + x[0]);
        String l = TransferFiles.clean("😀書".repeat(200) + ".epub");
        ok(b(l).length <= TransferFiles.MAX_NAME_BYTES && l.endsWith(".epub") && !l.contains("?") && new String(b(l), StandardCharsets.UTF_8).equals(l), "過長檔名");
        for (String e : "epub pdf txt mobi azw3 cbz cbr zip fb2 djvu".split(" ")) ok(TransferFiles.allowed("a." + e.toUpperCase()), e);
        for (String n : new String[]{"a.apk", "a.sh", "epub", "a.epub.exe", "a"}) ok(!TransferFiles.allowed(n), n);
    }

    static void files() throws Exception {
        File tmp = Files.createTempDirectory("mt").toFile(), root = new File(tmp, "Books"), other = new File(tmp, "Books2");
        try {
            ok(new File(root, "sub").mkdirs() && new File(root, "a.sdr").mkdir() && other.mkdir(), "建資料夾");
            for (String f : new String[]{"Books/a.epub", "Books/sub/b.epub", "Books/.x", "Books/a.sdr/meta.lua", "Books2/s.txt", "s.txt"}) Files.write(new File(tmp, f).toPath(), b("x"));
            ok(TransferFiles.resolve(root, "a.epub") != null && TransferFiles.resolve(root, "sub/b.epub") != null, "正常檔案");
            for (String p : new String[]{"", "../s.txt", "../Books2/s.txt", "sub/../../s.txt", "sub", ".x", "/a.epub", "sub//b.epub", "..\\s.txt", "a.epub\0", "沒有.epub", "./a.epub"})
                eq(null, TransferFiles.resolve(root, p), "路徑穿越 " + p);
            java.util.TreeSet<String> l = new java.util.TreeSet<>();
            for (TransferFiles.Entry e : TransferFiles.list(root)) l.add(e.path);
            eq("[a.epub, sub/b.epub]", l.toString(), "列表");
            for (int i = 1; i <= 3; i++) {
                File p = TransferFiles.newPart(root);
                Files.write(p.toPath(), b("新" + i));
                eq(i == 1 ? "a (2).epub" : "a (" + (i + 1) + ").epub", TransferFiles.commit(p, root, "a.epub").getName(), "同名加序號");
            }
            eq("x", new String(Files.readAllBytes(new File(root, "a.epub").toPath())), "原檔沒被覆蓋");
            Files.write(TransferFiles.newPart(root).toPath(), b("x")); Files.write(new File(root, ".other.part").toPath(), b("x"));
            TransferFiles.sweep(root);
            eq(1, root.list((d, n) -> n.endsWith(".part")).length, "只清自己的殘檔");
        } finally { wipe(tmp); }
    }

    static void wipe(File f) { File[] l = f.listFiles(); if (l != null) for (File x : l) wipe(x); f.delete(); }

    static void epub() throws Exception {
        byte[] z = Epub.make("書名 <&>", "書名 <&>\r\n第一段 \u0001\u000b\"引號\" 😀\r\n\r\n第二段");
        String x = null; int n = 0;
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(z))) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; n++) {
                byte[] d = in.readAllBytes();
                if (n == 0) { eq("mimetype", e.getName(), "第一個檔"); continue; }
                javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
                f.newDocumentBuilder().parse(new ByteArrayInputStream(d)); // 每個 XML 都要合法
                if (e.getName().equals("text.xhtml")) x = new String(d, StandardCharsets.UTF_8);
            }
        }
        eq(5, n, "檔案數");
        ok(x.contains("<h2>書名 &lt;&amp;&gt;</h2>\n<p>第一段 &quot;引號&quot; 😀</p>\n<p>第二段</p>"), x);
    }

    static String rows(boolean[][] q) {
        StringBuilder s = new StringBuilder();
        for (boolean[] r : q) { java.math.BigInteger v = java.math.BigInteger.ZERO; for (boolean c : r) v = v.shiftLeft(1).add(c ? java.math.BigInteger.ONE : java.math.BigInteger.ZERO); s.append(v.toString(16)).append(' '); }
        return s.toString().trim();
    }

    static void qr() throws Exception {
        // 固定向量：矩陣已用 OpenCV 解碼，並和 python-qrcode 逐格比對相同（版本 2、3、3、7、10）
        String[][] v = {
                {"http://192.168.1.2:8080", "1fc297f 1055841 175315d 1756f5d 174dc5d 1045941 1fd557f 1c000 105cbce 1bb9e 1fdc26b 4319 3455c1 12ac602 104b2ab 152a515 13669f4 11f14 1fced59 104d112 1745bff 174006b 174b085 1046371 1fd1f49"},
                {"http://192.168.100.100:8085", "1fcc4b7f 10598241 174c255d 1746935d 17559b5d 104e7a41 1fd5557f a2a00 154a1c12 39fbc69 1de074f7 294daea 3da6c6b 419646d 1d558503 1ea3299a fd61f43 cafbce5 1274718b f2bdeea 11de65f0 126117 1fc08b5b 10432319 175d11f8 1746ba98 175a359d 1047dd8a 1fda65cb"},
                {"傳書 http://10.0.0.5:8081/", "1fc0ea7f 104cfd41 1754a55d 175d6d5d 17553a5d 10560441 1fd5557f 1b5700 17ce1e7c a9ae2db 16fff445 1495a445 fc46daa 1d303ad5 1051045f 1f175757 2641eae 1f23e276 16c9f493 179ba030 11486df4 163f13 1fcc0b51 105b511a 175015f5 1755eda4 17507b72 104bed9a 1fd920bc"},
                {"http://a/Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-A", "1fc6e888e97f 1045f5d10241 17529ca39a5d 1750dd58e35d 175611f0ef5d 1059e91a4841 1fd55555557f 1223117600 17c40bfe847c c2164b35337 aecda160b7a 18f8c325924 18c50ed506c1 83364537904 a4af4fd8c52 1fb4ba734936 bc526aa2c4b 1a3533496905 c46536b7ee aa8923e491e 9fae7f4e1f0 11bc91ce31f 350e5513d54 1317cd1f991d ffdc7f8e3f8 f224e98e3a9 cee10a24dbe b9e252746d 4fda48e80d7 49291d050e5 679b6960b28 1c854fe15a67 1476c68684f0 12a4966379a4 170dd8e0d92 f15f2135a26 137711fa0dfb 1dc1117b1d 1fc1555a8756 10576f124b1e 175515f8eff8 175deea8ea25 1756df1535ce 1041ad9e980c 1fdbfa38e152"},
                {"http://a/Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-Ab3-A", "1fc5a3f858fe67f 104e7e768517241 175ff81d6835e5d 175cec2ac1eaa5d 175fdd97e21625d 105d4a8c4d60c41 1fd55555555557f 1e6e147524500 17c39687cf4357c bb8c013d705387 d06b6e0adbb1c 148ec9d09b35a3d 1eeb4056c18e4c0 1aab28acf386b09 1cfdd7064d6cf6e 199b27ed45d795d 1fff2602a3a0e66 5259b5363b5937 10c63dee3a28468 163232539805915 156659d627ac0e0 1782dd71ab0f121 2c3ca364da0f64 11a3fce24ad851f 1f545c4cbdae268 2ac447058be134 13fe5cb7f5279fa 1b1727dc5836b16 1358b26561e8153 b17849c6a16115 dfc2e0fc160df2 1719899939287e6 b5de4f74e42038 f367314180a3a7 3d0bbf446d799d 11216f52983586c 3c466a2418a4e0 131b3995f286889 470bc83cd60f8e 683875d05e7a1e 104d45c7a350cf4 18a68054e3f59cf 10e605a4fa18504 15bcd6d26835a6d 13c26699478c0d8 1f0fd736eb8fa89 14f70bbb4d60bac 1f3a5362c6d8a0f 54f807edafdf4 1229fc64bdb14 1fc19235792755a 105c9f145b35916 17588e17e5ec1f3 1753d32fab17234 17502802cd6cdc0 10461ee9fa28404 1fd4428a4d4e16a"}
        };
        for (String[] x : v) eq(x[1], rows(TransferQrCode.encode(x[0])), "QR " + x[0]);
        eq(21, TransferQrCode.encode("x".repeat(14)).length, "版本 1 上限"); eq(25, TransferQrCode.encode("x".repeat(15)).length, "版本 2");
        eq(57, TransferQrCode.encode("x".repeat(213)).length, "版本 10 上限");
        try { TransferQrCode.encode("x".repeat(214)); throw new AssertionError("太長應該要拒絕"); } catch (IllegalArgumentException e) { /* 正確 */ }
    }
}
