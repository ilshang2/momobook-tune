// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/** 執行一個外部指令：有逾時、不會因為輸出太多而卡住。不依賴 Android，方便在電腦上測試。 */
final class RootShell {
    private static final int MAX_OUTPUT = 1 << 20;

    static final class Result {
        final int code;
        final boolean timeout;
        final String out;

        Result(int code, boolean timeout, String out) {
            this.code = code;
            this.timeout = timeout;
            this.out = out;
        }

        boolean ok() { return code == 0 && !timeout; }
    }

    private RootShell() {}

    /** 逾時會結束程序；輸出（含錯誤訊息）最多留 1 MB。程式不存在時丟 IOException。 */
    static Result run(long timeoutMs, String... cmd) throws IOException, InterruptedException {
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        Thread reader = new Thread(() -> {
            byte[] b = new byte[8192];
            try (InputStream in = p.getInputStream()) {
                for (int n; (n = in.read(b)) > 0; ) {
                    synchronized (buf) { if (buf.size() < MAX_OUTPUT) buf.write(b, 0, Math.min(n, MAX_OUTPUT - buf.size())); }
                }
            } catch (IOException ignored) {}
        }, "root-output");
        reader.setDaemon(true);
        reader.start();
        boolean done;
        try {
            p.getOutputStream().close();
            done = p.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            p.destroyForcibly();
            throw e;
        }
        if (!done) p.destroyForcibly();
        // 背景子程序可能還握著輸出管道，最多再等一秒就不等了
        reader.join(1000);
        String s;
        synchronized (buf) { s = new String(buf.toByteArray(), StandardCharsets.UTF_8); }
        return new Result(done ? p.exitValue() : -1, !done, s.trim());
    }
}
