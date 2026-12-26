// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.ActivityManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.webkit.WebView;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 唯讀盤點：只讀不寫，也不會自己呼叫 su；進階檢查由使用者按下按鈕才執行。都要在背景執行緒呼叫。 */
final class Health {
    private Health() {}

    private static final String[] OTA = {"com.abupdate.fota_demo_iot", "android.rockchip.update.service"};
    private static final String[] LOG_PROPS = {"persist.debug.moanlog", "persist.debug.logcat.enable",
            "persist.debug.kernel_log.enable", "persist.debug.logpersistd"};
    /** 全部唯讀。每行「鍵=值」。 */
    private static final String ADVANCED = "echo uid=$(id -u); echo magisk=$(magisk -v 2>/dev/null); echo mem_sleep=$(cat /sys/power/mem_sleep 2>/dev/null);"
            + " echo cpu=$(cat /sys/devices/system/cpu/cpufreq/policy0/scaling_min_freq 2>/dev/null);"
            + " echo gpu=$(cat /sys/class/devfreq/fde60000.gpu/min_freq 2>/dev/null);"
            + " echo contrast=$(getprop persist.vendor.rkcfa.contgain);"
            + " echo swaps=$(grep -c zram /proc/swaps 2>/dev/null);"
            + " echo scripts=$(ls /data/adb/service.d 2>/dev/null | tr '\\n' ' ');"
            + " echo modules=$(ls /data/adb/modules 2>/dev/null | tr '\\n' ' ')";

    static HealthReport collect(Context c, String advanced) {
        HealthReport r = new HealthReport(new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.ROOT).format(new java.util.Date()));
        Map<String, String> p = HealthLogic.props(getprop());
        section(r, "裝置與韌體", () -> device(r, p));
        section(r, "桌面（同時只能啟用一個）", () -> homes(c, r));
        section(r, "電子紙", () -> eink(c, r));
        section(r, "記憶體與儲存", () -> memory(c, r));
        section(r, "WebView", () -> {
            PackageInfo w = WebView.getCurrentWebViewPackage();
            r.addVersion("目前的 WebView", w == null ? null : w.versionName, w == null ? null : "（" + w.packageName + "）", HealthReport.Level.INFO);
        });
        section(r, "系統更新（OTA）", () -> {
            for (String pkg : OTA) {
                ApplicationInfo a = app(c, pkg);
                r.add(pkg, a == null ? null : a.enabled ? "啟用中：更新會切換開機槽，root 會失效（GUIDE 第 7 步）" : "已停用",
                        a != null && a.enabled ? HealthReport.Level.WARN : HealthReport.Level.OK);
            }
        });
        section(r, "權限", () -> permissions(c, r));
        section(r, "系統設定", () -> {
            for (String[] k : new String[][]{{"window_animation_scale", "視窗動畫"}, {"transition_animation_scale", "轉場動畫"}, {"animator_duration_scale", "動畫長度"}}) {
                String v = Settings.Global.getString(c.getContentResolver(), k[0]);
                r.add(k[1] + "比例", v == null ? "沒有設定（系統預設）" : v);
            }
            for (String k : LOG_PROPS) r.add(k, p.get(k));
            r.add("說明", "上面四個除錯日誌屬性原廠都是 true，這裡只顯示，不提供修改");
        });
        section(r, "感測器與藍牙", () -> {
            PackageManager pm = c.getPackageManager();
            String on = Settings.Global.getString(c.getContentResolver(), "bluetooth_on");
            r.add("藍牙", !pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH) ? "系統沒有宣告藍牙" : on == null ? null : on.equals("0") ? "有，關閉中" : "有，開啟中");
            r.add("低功耗藍牙（BLE）", pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE) ? "有" : "系統沒有宣告");
            List<Sensor> l = c.getSystemService(SensorManager.class).getSensorList(Sensor.TYPE_ALL);
            r.add("感測器數量", String.valueOf(l.size()));
            for (Sensor s : l) r.add(s.getStringType(), s.getName());
        });
        section(r, "電池", () -> battery(c, r));
        section(r, "momotune 目前的改動", () -> {
            List<String> ch = BackupCore.changes(c);
            if (ch.isEmpty()) r.add("改動", "沒有（以本 App 的紀錄為準；用電腦 momotune.sh 改的不在內）");
            for (int i = 0; i < ch.size(); i++) r.add("改動 " + (i + 1), ch.get(i));
        });
        section(r, "與其他桌面專案的衝突", () -> {
            List<String> in = new ArrayList<>();
            for (String[] v : HealthLogic.RIVALS) if (app(c, v[0]) != null) in.add(v[0]);
            Map<String, Boolean> on = new LinkedHashMap<>();
            on.put("翻頁加速", Root.fastOn(c));
            on.put("彩色對比", Root.contrast(c) != 64);
            on.put("待機畫面", Root.dash(c) >= 0);
            on.put("音量鍵翻頁", Root.feature(c, "keys"));
            on.put("關螢幕手勢", Root.feature(c, "gesture"));
            on.put("單一 App 刷新／DPI", !new Store(c).allOriginals().isEmpty());
            List<String> x = HealthLogic.conflicts(in, on);
            if (x.isEmpty()) r.add("molauncher 等桌面", "沒有安裝", HealthReport.Level.OK);
            for (String s : x) r.add("功能重疊", s, on.containsValue(true) ? HealthReport.Level.WARN : HealthReport.Level.INFO);
        });
        section(r, "閱讀 App 相容", () -> Compat.report(c, r));
        section(r, "root", () -> root(r, advanced));
        return r;
    }

    private interface Part { void run() throws Exception; }

    /** 一段讀取失敗不影響其他段，也不猜值。 */
    private static void section(HealthReport r, String name, Part part) {
        r.section(name);
        try { part.run(); } catch (Throwable t) {
            android.util.Log.w(Eink.TAG, "健康檢查 " + name, t);
            r.add("這一段讀取失敗", null);
        }
    }

    private static void device(HealthReport r, Map<String, String> p) {
        String fw = p.get("ro.fota.version");
        if (HealthLogic.board(fw) == null && HealthLogic.board(p.get("ro.build.display.id")) != null) fw = p.get("ro.build.display.id");
        r.add("韌體", fw);
        r.add("機型推測", HealthLogic.model(fw));
        boolean ok = HealthLogic.verified(fw);
        r.add("本專案驗證狀態", ok ? "已測（彩色 A06 V05）" : "未驗證：目前只實測過彩色 A06 V05，其他韌體或機型的行為可能不同",
                ok ? HealthReport.Level.OK : HealthReport.Level.WARN);
        r.add("型號", Build.MODEL);
        r.add("Android", Build.VERSION.RELEASE + "（API " + Build.VERSION.SDK_INT + "）");
        r.add("安全性更新", Build.VERSION.SECURITY_PATCH);
        r.add("組建類型", p.get("ro.build.type"));
        r.add("目前開機槽", p.get("ro.boot.slot_suffix"));
        r.add("CPU 指令集（abilist）", String.join("、", Build.SUPPORTED_ABIS));
    }

    private static void homes(Context c, HealthReport r) {
        PackageManager pm = c.getPackageManager();
        Map<String, HealthLogic.Home> h = new LinkedHashMap<>();
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        for (ResolveInfo x : pm.queryIntentActivities(i, PackageManager.MATCH_DEFAULT_ONLY)) {
            ApplicationInfo a = x.activityInfo.applicationInfo;
            h.put(a.packageName, new HealthLogic.Home(a.packageName, (a.flags & ApplicationInfo.FLAG_SYSTEM) != 0));
        }
        for (HealthLogic.Home x : h.values())
            if (!x.pkg.equals(HealthLogic.FALLBACK_HOME)) r.add(x.system ? "系統桌面" : "第三方桌面", x.pkg);
        r.add("判斷", HealthLogic.homeVerdict(h.values()), HealthLogic.homeLevel(h.values()));
    }

    private static void eink(Context c, HealthReport r) {
        try (Cursor q = c.getContentResolver().query(Eink.TABLE, null, null, null, null)) {
            r.add("每個 App 的設定表", q == null ? "不存在：每個 App 的刷新、DPI 設定不能用" : "存在，" + q.getCount() + " 列",
                    q == null ? HealthReport.Level.WARN : HealthReport.Level.OK);
            if (q != null) r.add("設定表欄位", String.join("、", q.getColumnNames()));
        }
        int g = Eink.getGlobalMode(c);
        r.add("全域刷新", g == -1 ? "原廠" : g == 2 ? "快速（DU）" : "清楚（GC16）");
        r.add("整台黑白顯示", Eink.mono(c) ? "開" : "關（以上次在 momotune 選的為準）");
        r.add("自動調光", Settings.Global.getInt(c.getContentResolver(), "mogu_auto_light_status", 0) == 1 ? "開" : "關");
    }

    private static void memory(Context c, HealthReport r) throws Exception {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        c.getSystemService(ActivityManager.class).getMemoryInfo(m);
        r.add("記憶體總量", HealthLogic.mb(m.totalMem));
        r.add("可用記憶體", HealthLogic.mb(m.availMem) + (m.lowMemory ? "（系統判定不足）" : ""), m.lowMemory ? HealthReport.Level.WARN : HealthReport.Level.INFO);
        String mi = new String(Files.readAllBytes(new File("/proc/meminfo").toPath()), StandardCharsets.UTF_8);
        long st = HealthLogic.meminfo(mi, "SwapTotal"), sf = HealthLogic.meminfo(mi, "SwapFree");
        r.add("ZRAM（交換空間）", st < 0 ? null : st == 0 ? "沒有開" : (st / 1024) + " MB，已用 " + (sf < 0 ? HealthReport.UNKNOWN : (st - sf) / 1024 + " MB"));
        StatFs s = new StatFs(Environment.getDataDirectory().getPath());
        r.add("儲存空間", "可用 " + HealthLogic.mb(s.getAvailableBytes()) + "／共 " + HealthLogic.mb(s.getTotalBytes()));
    }

    private static void permissions(Context c, HealthReport r) {
        boolean w = c.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
        r.add("WRITE_SECURE_SETTINGS", w ? "已授權" : "沒有：全域刷新、自動調光不能改（授權指令在主畫面最下面）", w ? HealthReport.Level.OK : HealthReport.Level.WARN);
        boolean f = Environment.isExternalStorageManager();
        r.add("檔案存取權", f ? "已授權" : "沒有：不能匯出到 /sdcard/momotune、不能存傳書檔案", f ? HealthReport.Level.OK : HealthReport.Level.WARN);
        String acc = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        r.add("已啟用的無障礙服務", acc == null || acc.isEmpty() ? "沒有" : acc.replace(":", "、"));
        String adb = Settings.Global.getString(c.getContentResolver(), Settings.Global.ADB_ENABLED);
        boolean on = "1".equals(adb);
        r.add("USB 偵錯", adb == null ? null : on ? "開啟中：改完機建議關閉（GUIDE 第 11 步）" : "關閉", on ? HealthReport.Level.WARN : HealthReport.Level.OK);
    }

    private static void battery(Context c, HealthReport r) {
        Intent b = c.registerReceiver(null, new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if (b == null) { r.add("電量", null); return; }
        int lv = b.getIntExtra(BatteryManager.EXTRA_LEVEL, -1), sc = b.getIntExtra(BatteryManager.EXTRA_SCALE, 0);
        r.add("電量", lv < 0 || sc <= 0 ? null : lv * 100 / sc + "%");
        int st = b.getIntExtra(BatteryManager.EXTRA_STATUS, 0);
        r.add("充電", st == BatteryManager.BATTERY_STATUS_CHARGING ? "充電中" : st == BatteryManager.BATTERY_STATUS_FULL ? "已充滿"
                : st == BatteryManager.BATTERY_STATUS_DISCHARGING || st == BatteryManager.BATTERY_STATUS_NOT_CHARGING ? "沒有充電" : null);
        int t = b.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Integer.MIN_VALUE), h = b.getIntExtra(BatteryManager.EXTRA_HEALTH, 0);
        r.add("溫度", t == Integer.MIN_VALUE ? null : t / 10.0 + "°C");
        r.add("系統回報的電池狀況", h == BatteryManager.BATTERY_HEALTH_GOOD ? "良好" : h == BatteryManager.BATTERY_HEALTH_OVERHEAT ? "過熱"
                : h == BatteryManager.BATTERY_HEALTH_DEAD ? "損壞" : h == BatteryManager.BATTERY_HEALTH_COLD ? "過冷" : null);
    }

    private static void root(HealthReport r, String adv) {
        boolean found = false;
        for (String d : new String[]{"/system_ext/bin", "/system/bin", "/system/xbin", "/debug_ramdisk", "/sbin"}) found |= new File(d, "su").exists();
        r.add("su 程式", found ? "有找到（還沒有執行）" : "一般權限看不到，不代表沒有 root");
        if (adv == null) { r.add("root 權限", "沒有檢查：按「進階檢查」才會要求 root"); return; }
        Map<String, String> m = new LinkedHashMap<>();
        for (String l : adv.split("\\r?\\n")) { int k = l.indexOf('='); if (k > 0) m.put(l.substring(0, k), l.substring(k + 1).trim()); }
        boolean ok = "0".equals(m.get("uid"));
        r.add("root 權限", ok ? "可用" : "不可用：沒有 root，或 Magisk 沒有授權給 momotune（FINDINGS 第 14 節）", ok ? HealthReport.Level.OK : HealthReport.Level.WARN);
        if (!ok) return;
        r.addVersion("Magisk", m.get("magisk"), null, HealthReport.Level.INFO);
        r.add("睡眠模式（mem_sleep，中括號是目前）", m.get("mem_sleep"));
        r.add("CPU 最低頻率", m.get("cpu"));
        r.add("GPU 最低頻率", m.get("gpu"));
        r.add("彩色對比屬性", m.getOrDefault("contrast", "").isEmpty() ? "沒有設定（原廠 64）" : m.get("contrast"));
        String z = m.get("swaps");
        r.add("ZRAM 裝置", z == null || z.isEmpty() ? null : z.equals("0") ? "沒有" : z + " 個");
        r.add("開機腳本", m.getOrDefault("scripts", "").isEmpty() ? "沒有" : m.get("scripts"));
        r.add("Magisk 模組", m.getOrDefault("modules", "").isEmpty() ? "沒有" : m.get("modules"));
        for (String s : HealthLogic.scriptConflicts(Arrays.asList(m.getOrDefault("scripts", "").split(" ")))) r.add("腳本衝突", s, HealthReport.Level.WARN);
    }

    /** 使用者按下「進階檢查」才呼叫。回傳空字串代表沒有 root。 */
    static String advanced() { String s = Root.suOut(ADVANCED); return s == null ? "" : s; }

    static ApplicationInfo app(Context c, String pkg) {
        try { return c.getPackageManager().getApplicationInfo(pkg, 0); } catch (PackageManager.NameNotFoundException e) { return null; }
    }

    private static String getprop() {
        try { return RootShell.run(10_000, "getprop").out; }
        catch (java.io.IOException e) { return ""; }
        catch (InterruptedException e) { Thread.currentThread().interrupt(); return ""; }
    }
}
