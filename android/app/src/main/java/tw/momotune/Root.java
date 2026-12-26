// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.Context;

/** 需要 root 的設定：透過 Magisk 的 su 寫入開機腳本與 sysfs。 */
final class Root {
    private static final String FAST = "/data/adb/service.d/momotune-fast.sh";
    private static final String CPU = "/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq";
    private static final String GPU = "/sys/class/devfreq/fde60000.gpu/min_freq";

    private static final long TIMEOUT_MS = 20_000, FEATURE_TIMEOUT_MS = 60_000;

    /** 最近一次失敗的原因（給使用者看的文字）；成功時是空字串。 */
    static volatile String lastError = "";

    private Root() {}

    static boolean fastOn(Context c) {
        return c.getSharedPreferences("root", Context.MODE_PRIVATE).getBoolean("fast", false);
    }

    /** 與 momotune.sh fast on/off 寫入相同的開機腳本，兩邊可以互相關閉。 */
    static boolean setFast(Context c, boolean on) {
        String cmd = on
                ? "mkdir -p /data/adb/service.d && printf '%s\\n' '#!/system/bin/sh'"
                  + " '# momotune 翻頁加速：CPU 最低 1104 MHz、GPU 最低 600 MHz（仍在 825 mV，不升壓）'"
                  + " 'while [ \"$(getprop sys.boot_completed)\" != 1 ]; do sleep 5; done'"
                  + " '# 原廠 init.rk30board.rc 在 boot_completed 時會把 scaling_min_freq 寫回 0，等它寫完再套用'"
                  + " 'sleep 15'"
                  + " 'echo 1104000 > " + CPU + "'"
                  + " 'echo 600000000 > " + GPU + "' > " + FAST
                  + " && chmod 755 " + FAST
                  + " && echo 1104000 > " + CPU + " && echo 600000000 > " + GPU
                : "rm -f " + FAST + " && echo 216000 > " + CPU + " && echo 100000000 > " + GPU;
        boolean ok = su(cmd);
        if (ok) c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putBoolean("fast", on).apply();
        return ok;
    }

    /** 目前的彩色對比（App 記住的值；原廠 64）。 */
    static int contrast(Context c) {
        return c.getSharedPreferences("root", Context.MODE_PRIVATE).getInt("contrast", 64);
    }

    /**
     * Rockchip CFA 的對比 persist.vendor.rkcfa.contgain，每一格都重新讀取、重開機保留。
     * 64 = 刪除屬性回到原廠。SELinux 不讓 system_server 寫 vendor 屬性，所以要 root。
     * 不要碰 persist.vendor.rkcfa.decolor：設成 1 會把畫面變成黑白。
     */
    static boolean setContrast(Context c, int v) {
        if (v < 32 || v > 128) return false;
        String cmd = v == 64
                // 屬性本來就不存在時 resetprop 會回傳失敗，所以看結果
                ? "resetprop -p --delete persist.vendor.rkcfa.contgain; [ -z \"$(getprop persist.vendor.rkcfa.contgain)\" ]"
                : "setprop persist.vendor.rkcfa.contgain " + v;
        boolean ok = su(cmd);
        if (ok) c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putInt("contrast", v).apply();
        return ok;
    }

    /** 待機儀表板：-1 = 關（原廠待機圖），0 = 開（使用中定期更新），>0 = 開＋立架模式每幾分鐘叫醒重畫。 */
    static int dash(Context c) {
        return c.getSharedPreferences("root", Context.MODE_PRIVATE).getInt("dash", -1);
    }

    /** HA 回報腳本不是 momotune 的版本時不變更，lastError 說明由誰管理。 */
    static boolean setDash(Context c, int v) {
        boolean ok = script(c, TIMEOUT_MS, "dash " + (v < 0 ? -1 : v));
        // 腳本由別的工具管理時，「關」只收掉 momotune 自己的排程與記錄（鬧鐘不需要 root）
        if (ok || (v < 0 && dash(c) >= 0 && lastError.contains("管理"))) {
            c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putInt("dash", v).apply();
            c.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putInt("minutes", Math.max(v, 0)).apply();
            DashAlarm.schedule(c, Math.max(v, 0));
            ok = true;
        }
        return ok;
    }

    /** 音量鍵翻頁、關螢幕手勢：腳本放在 assets，開啟時用 root 安裝到 /data/adb/service.d 並立即啟動。 */
    static boolean feature(Context c, String name) {
        return c.getSharedPreferences("root", Context.MODE_PRIVATE).getBoolean(name, false);
    }

    /**
     * 開關「keys」（音量鍵翻頁）或「gesture」（關螢幕手勢）。安裝步驟在 assets/momotune-feature.sh：
     * 每一步都檢查，別的工具已經裝了同類腳本時拒絕，失敗會回復原狀；原因在 lastError。要在背景執行緒呼叫。
     */
    static boolean setFeature(Context c, String name, boolean on) {
        if (!name.equals("keys") && !name.equals("gesture")) return false;
        boolean ok = script(c, FEATURE_TIMEOUT_MS, name + (on ? " on" : " off"));
        if (ok) c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putBoolean(name, on).apply();
        return ok;
    }

    private static boolean script(Context c, long timeoutMs, String args) {
        String dir;
        try {
            dir = copyAssets(c);
        } catch (java.io.IOException e) {
            lastError = "無法取出安裝腳本：" + e.getMessage();
            return false;
        }
        return exec("sh " + dir + "/momotune-feature.sh " + args, timeoutMs) != null;
    }

    private static synchronized String copyAssets(Context c) throws java.io.IOException {
        java.io.File dir = new java.io.File(c.getCacheDir(), "scripts");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new java.io.IOException("無法建立資料夾");
        String[] names = c.getAssets().list("");
        if (names == null) throw new java.io.IOException("讀不到素材");
        for (String n : names) {
            if (!n.startsWith("momotune-") && !n.endsWith(".kl")) continue;
            try (java.io.InputStream in = c.getAssets().open(n);
                 java.io.OutputStream o = new java.io.FileOutputStream(new java.io.File(dir, n))) {
                byte[] b = new byte[8192]; int r;
                while ((r = in.read(b)) > 0) o.write(b, 0, r);
            }
        }
        return dir.getAbsolutePath();
    }

    /** 用 root 執行，結束碼 0 才算成功；20 秒逾時。失敗原因在 lastError。 */
    static boolean su(String cmd) { return exec(cmd, TIMEOUT_MS) != null; }

    /** 用 root 執行並取得輸出（含錯誤訊息，去掉頭尾空白）；沒有 root、逾時或結束碼不是 0 時回傳 null。 */
    static String suOut(String cmd) { return exec(cmd, TIMEOUT_MS); }

    private static String exec(String cmd, long timeoutMs) {
        try {
            RootShell.Result r = RootShell.run(timeoutMs, "su", "-c", cmd);
            if (r.ok()) { lastError = ""; return r.out; }
            lastError = r.timeout ? "執行逾時（" + timeoutMs / 1000 + " 秒），已中止"
                    : r.out.isEmpty() || r.out.contains("Permission denied") || r.out.contains("rejected")
                    ? "沒有 root 權限，或指令失敗（結束碼 " + r.code + "）" : r.out;
        } catch (java.io.IOException e) {
            lastError = "這台機器沒有 root（找不到 su）";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            lastError = "已中斷";
        }
        return null;
    }
}
