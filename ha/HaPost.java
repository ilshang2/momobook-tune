import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import javax.net.ssl.*;

/**
 * 把一個狀態送到 Home Assistant：POST {url}/api/states/{entity_id}；
 * 只給 entity_id、不給 JSON 時改成讀取（GET），把 HA 回的 JSON 印出來。
 * 用 app_process 執行，不需要安裝 App：
 *   CLASSPATH=hapost.dex app_process /system/bin HaPost <設定資料夾> <entity_id> [JSON]
 * 設定資料夾裡要有 url、token（長期存取權杖）、pin（HA 憑證 DER 的 SHA-256，十六進位）。
 * 只信任 pin 指定的那一張憑證，所以 HA 用自簽憑證也安全。
 */
public class HaPost {
    public static void main(String[] a) throws Exception {
        if (a.length != 2 && a.length != 3) { System.err.println("用法：HaPost <設定資料夾> <entity_id> [JSON]"); System.exit(2); }
        boolean get = a.length == 2;
        String url = read(a[0], "url").replaceAll("/+$", "");
        String token = read(a[0], "token");
        final String pin = read(a[0], "pin").toLowerCase();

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

        HttpsURLConnection c = (HttpsURLConnection) new URL(url + "/api/states/" + a[1]).openConnection();
        c.setSSLSocketFactory(ctx.getSocketFactory());
        c.setHostnameVerifier((h, s) -> true); // 已用憑證指紋釘選，IP 位址不必比對主機名稱
        c.setConnectTimeout(8000); c.setReadTimeout(8000);
        c.setRequestProperty("Authorization", "Bearer " + token);
        if (get) {
            c.setRequestMethod("GET");
        } else {
            c.setRequestMethod("POST"); c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = c.getOutputStream()) { o.write(a[2].getBytes(StandardCharsets.UTF_8)); }
        }
        int code = c.getResponseCode();
        if (get && code == 200) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = c.getInputStream()) { byte[] buf = new byte[4096]; int n; while ((n = in.read(buf)) > 0) b.write(buf, 0, n); }
            System.out.println(new String(b.toByteArray(), StandardCharsets.UTF_8));
        } else {
            System.out.println(a[1] + " " + code);
        }
        System.exit(code == 200 || code == 201 ? 0 : 1);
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
