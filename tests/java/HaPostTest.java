// SRC: ha/HaPost.java
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.Executors;
import javax.net.ssl.*;

/** HaPost 批次模式：解析、跳脫、憑證釘選、連線重用、失敗就停、總時間上限。用本機假的 HTTPS 伺服器，不碰真的 HA。 */
public class HaPostTest {
    static int n;
    static void is(String name, Object got, Object want) {
        n++;
        if (!Objects.equals(got, want)) throw new AssertionError(name + "：預期 " + want + "，得到 " + got);
    }

    static final List<String> log = Collections.synchronizedList(new ArrayList<>());
    static final Set<Integer> ports = Collections.synchronizedSet(new HashSet<>());

    static String run(HaPost h, String in, int max, int wantRc) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        log.clear(); ports.clear();
        int rc = h.batch(new BufferedReader(new StringReader(in)), new PrintStream(b, true, "UTF-8"), max);
        is("結束代碼（" + in.split("\n")[0] + "）", rc, wantRc);
        return new String(b.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    public static void main(String[] a) throws Exception {
        // ── 不用網路的部分 ──
        is("一般", HaPost.line("sensor.t", 200, "{\"entity_id\":\"sensor.t\",\"state\":\"25.3\",\"attributes\":{\"state\":\"x\",\"unit_of_measurement\":\"\\u00b0C\"},\"context\":{\"id\":null}}"), "sensor.t\t200\t=25.3\t=°C");
        is("跳脫、換行、tab、中文", HaPost.line("a.b", 200, "{\"attributes\":{},\"state\":\"他說\\\"好\\\"\\n\\t\\\\下一行\\ud83d\\udcd6\"}"), "a.b\t200\t=他說\"好\" \\下一行📖\t=");
        is("屬性在前也不會抓錯 state", HaPost.line("a.b", 200, "{\"attributes\":{\"l\":[1,-2.5e3,true,{\"state\":\"錯\"}]},\"state\":\"對\"}"), "a.b\t200\t=對\t=");
        is("不是 JSON", HaPost.line("a.b", 200, "<html>"), "a.b\t0\t=\t=");
        is("404", HaPost.line("a.b", 404, ""), "a.b\t404\t=\t=");
        List<HaPost.Req> q = HaPost.parse(new BufferedReader(new StringReader("G\ta.b\n\n# x\nG\t../config\nP\ta.b\t{\"x\":\"1\t2\"}\nW\t{}\nP\ta.b\n")));
        is("略過看不懂的行", q.size(), 3);
        is("JSON 裡的 tab 不切開", q.get(1).json, "{\"x\":\"1\t2\"}");

        // ── 假伺服器 ──
        Path dir = Files.createTempDirectory("hapost");
        HttpsServer s = null;
        try {
            File ks = dir.resolve("k.p12").toFile();
            Process p = new ProcessBuilder(System.getProperty("java.home") + "/bin/keytool", "-genkeypair", "-alias", "x", "-keyalg", "EC",
                    "-dname", "CN=test", "-validity", "2", "-storetype", "PKCS12", "-storepass", "test123", "-keystore", ks.getPath())
                    .redirectErrorStream(true).redirectOutput(dir.resolve("k.log").toFile()).start();
            is("keytool", p.waitFor(), 0);
            KeyStore k = KeyStore.getInstance("PKCS12");
            try (InputStream in = new FileInputStream(ks)) { k.load(in, "test123".toCharArray()); }
            KeyManagerFactory f = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            f.init(k, "test123".toCharArray());
            SSLContext c = SSLContext.getInstance("TLS"); c.init(f.getKeyManagers(), null, null);
            s = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.setHttpsConfigurator(new HttpsConfigurator(c));
            s.setExecutor(Executors.newCachedThreadPool(r -> { Thread t = new Thread(r); t.setDaemon(true); return t; }));
            s.createContext("/", x -> {
                String path = x.getRequestURI().getPath();
                String body = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                log.add(x.getRequestMethod() + " " + path + " " + x.getRequestHeaders().getFirst("Authorization") + " " + body);
                ports.add(x.getRemoteAddress().getPort());
                int code = 200; String out = "{\"state\":\"晴\",\"attributes\":{\"unit_of_measurement\":\"分\"}}";
                if (path.endsWith("missing")) { code = 404; out = "{\"message\":\"Entity not found.\"}"; }
                if (path.endsWith("bad")) { code = 400; out = "{}"; }
                if (path.endsWith("denied")) { code = 401; out = "401: Unauthorized"; }
                if (path.endsWith("moved")) { code = 302; x.getResponseHeaders().add("Location", "/api/states/sensor.elsewhere"); out = "x"; }
                if (path.endsWith("slow")) try { Thread.sleep(3000); } catch (InterruptedException ignored) {}
                byte[] b = out.getBytes(StandardCharsets.UTF_8);
                x.sendResponseHeaders(code, b.length); x.getResponseBody().write(b); x.close();
            });
            s.start();
            StringBuilder pin = new StringBuilder();
            for (byte b : MessageDigest.getInstance("SHA-256").digest(k.getCertificate("x").getEncoded())) pin.append(String.format("%02X", b));
            put(dir, "url", "https://127.0.0.1:" + s.getAddress().getPort() + "/\n"); put(dir, "token", "TOK\n"); put(dir, "pin", pin + "\n");

            HaPost h = new HaPost(dir.toString());
            is("批次輸出", run(h, "P\tsensor.a\t{\"state\":\"電量\"}\nG\tsensor.b\nG\tsensor.missing\nG\tsensor.c\n", 20000, HaPost.OK),
                    "sensor.b\t200\t=晴\t=分\nsensor.missing\t404\t=\t=\nsensor.c\t200\t=晴\t=分\n");
            is("連線重用", ports.size(), 1);
            is("寫入內容與權杖", log.get(0), "POST /api/states/sensor.a Bearer TOK {\"state\":\"電量\"}");
            run(h, "P\tsensor.bad\t{}\nG\tsensor.b\n", 20000, HaPost.SOME);
            is("單筆失敗繼續送", log.size(), 2);
            run(h, "G\tsensor.denied\nG\tsensor.b\n", 20000, HaPost.DOWN);
            is("權杖被拒就停", log.size(), 1);
            run(h, "G\tsensor.moved\n", 20000, HaPost.SOME);
            is("不跟隨轉址", log.size(), 1);
            long t = System.nanoTime();
            run(h, "G\tsensor.slow\nG\tsensor.b\n", 1000, HaPost.DOWN);
            is("總時間上限", (System.nanoTime() - t) / 1_000_000 < 2500, true);
            run(h, "W\t{}\n", 20000, HaPost.SOME);
            is("沒設 webhook 不送", log.size(), 0);
            put(dir, "webhook", "hook1");
            run(new HaPost(dir.toString()), "W\t{\"a\":1}\n", 20000, HaPost.OK);
            is("webhook 不帶權杖", log.get(0), "POST /api/webhook/hook1 null {\"a\":1}");

            put(dir, "pin", "00" + pin.substring(2));
            run(new HaPost(dir.toString()), "G\tsensor.a\nG\tsensor.b\n", 20000, HaPost.DOWN);
            is("指紋不符：什麼都沒送出去", log.size(), 0);
            put(dir, "pin", pin.toString());
            put(dir, "url", "http://127.0.0.1:1");
            try { new HaPost(dir.toString()); throw new AssertionError("http 應該被拒絕"); } catch (IOException ok) { n++; }
            put(dir, "url", "https://127.0.0.1:" + s.getAddress().getPort());
            s.stop(0); s = null;
            run(new HaPost(dir.toString()), "G\tsensor.a\nG\tsensor.b\n", 20000, HaPost.DOWN);
        } finally {
            if (s != null) s.stop(0);
            File[] fs = dir.toFile().listFiles();
            if (fs != null) for (File f : fs) f.delete();
            Files.deleteIfExists(dir);
        }
        System.out.println("HaPost：" + n + " 項通過");
        System.exit(0);
    }

    static void put(Path d, String name, String v) throws IOException { Files.write(d.resolve(name), v.getBytes(StandardCharsets.UTF_8)); }
}
