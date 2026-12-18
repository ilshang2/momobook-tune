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
                  + " 'echo 1104000 > " + CPU + "'"
                  + " 'echo 600000000 > " + GPU + "' > " + FAST
                  + " && chmod 755 " + FAST
                  + " && echo 1104000 > " + CPU + " && echo 600000000 > " + GPU
                : "rm -f " + FAST + " && echo 216000 > " + CPU + " && echo 100000000 > " + GPU;
        boolean ok = su(cmd);
        if (ok) c.getSharedPreferences("root", Context.MODE_PRIVATE).edit().putBoolean("fast", on).apply();
        return ok;
    }

    private static boolean su(String cmd) {
        try {
            Process p = new ProcessBuilder("su", "-c", cmd).redirectErrorStream(true).start();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
