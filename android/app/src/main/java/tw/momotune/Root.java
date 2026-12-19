package tw.momotune;

import android.content.Context;

/** 需要 root 的設定：透過 Magisk 的 su 寫入開機腳本與 sysfs。 */
final class Root {
    private static final String FAST = "/data/adb/service.d/momotune-fast.sh";
    private static final String CPU = "/sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq";
    private static final String GPU = "/sys/class/devfreq/fde60000.gpu/min_freq";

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
                ? "resetprop -p --delete persist.vendor.rkcfa.contgain"
                : "setprop persist.vendor.rkcfa.contgain " + v;
        boolean ok = su(cmd);
        if (ok) c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putInt("contrast", v).apply();
        return ok;
    }

    /** 待機儀表板：-1 = 關（原廠待機圖），0 = 開（使用中每 5 分鐘更新），>0 = 開＋立架模式每幾分鐘叫醒重畫。 */
    static int dash(Context c) {
        return c.getSharedPreferences("root", Context.MODE_PRIVATE).getInt("dash", -1);
    }

    static boolean setDash(Context c, int v) {
        String d = "/data/adb/momobook-ha";
        String cmd = v < 0
                ? "rm -f " + d + "/dash; resetprop -p --delete persist.sys.mogu.wallpaper"
                : "[ -d " + d + " ] && echo " + v + " > " + d + "/dash";
        boolean ok = su(cmd);
        if (ok) {
            c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putInt("dash", v).apply();
            c.getSharedPreferences("dash", Context.MODE_PRIVATE).edit().putInt("minutes", Math.max(v, 0)).apply();
            DashAlarm.schedule(c, Math.max(v, 0));
        }
        return ok;
    }

    /** 音量鍵翻頁、關螢幕手勢：腳本放在 assets，開啟時用 root 安裝到 /data/adb/service.d 並立即啟動。 */
    static boolean feature(Context c, String name) {
        return c.getSharedPreferences("root", Context.MODE_PRIVATE).getBoolean(name, false);
    }

    static boolean setFeature(Context c, String name, boolean on) {
        String tmp;
        try { tmp = copyAssets(c); } catch (Exception e) { return false; }
        String sd = "/data/adb/service.d/", kl = "/data/system/devices/keylayout/";
        String rebind = "echo gpio-keys > /sys/bus/platform/drivers/gpio-keys/unbind; sleep 1; echo gpio-keys > /sys/bus/platform/drivers/gpio-keys/bind; ";
        String gm = "/sys/devices/platform/fe5a0000.i2c/i2c-1/1-0038/fts_gesture_mode";
        String cmd;
        if (name.equals("keys")) {
            cmd = on
                ? "mkdir -p " + kl + " && cp " + tmp + "/gpio-keys.kl " + kl + " && chown -R system:system /data/system/devices && chmod 644 " + kl + "gpio-keys.kl && restorecon -R /data/system/devices && "
                  + "cp " + tmp + "/momotune-keys.sh " + sd + " && chmod 755 " + sd + "momotune-keys.sh && " + rebind
                  + "(nohup sh " + sd + "momotune-keys.sh >/dev/null 2>&1 &)"
                // 檔名拆成變數：指令列若出現完整的「service.d/momotune-keys」，pkill -f 會連自己這個 shell 一起殺掉
                : "n=momotune-key; pkill -f 'service.d/momotune-key[s]'; rm -f " + kl + "gpio-keys.kl " + sd + "${n}s.sh; " + rebind + "true";
        } else if (name.equals("gesture")) {
            cmd = on
                ? "cp " + tmp + "/momotune-gesture.sh " + sd + " && chmod 755 " + sd + "momotune-gesture.sh && "
                  + "{ [ -f /data/adb/momotune-gesture.conf ] || cp " + tmp + "/momotune-gesture.conf /data/adb/; } && "
                  + "(nohup sh " + sd + "momotune-gesture.sh >/dev/null 2>&1 &)"
                : "n=momotune-gestur; pkill -f 'service.d/momotune-gestur[e]'; rm -f " + sd + "${n}e.sh; echo 0 > " + gm + "; true";
        } else return false;
        boolean ok = su(cmd);
        if (ok) c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putBoolean(name, on).apply();
        return ok;
    }

    private static String copyAssets(Context c) throws java.io.IOException {
        java.io.File dir = new java.io.File(c.getCacheDir(), "scripts");
        dir.mkdirs();
        for (String n : c.getAssets().list("")) {
            if (!n.contains(".")) continue;
            try (java.io.InputStream in = c.getAssets().open(n);
                 java.io.OutputStream o = new java.io.FileOutputStream(new java.io.File(dir, n))) {
                byte[] b = new byte[8192]; int r;
                while ((r = in.read(b)) > 0) o.write(b, 0, r);
            }
        }
        return dir.getAbsolutePath();
    }

    static boolean su(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
