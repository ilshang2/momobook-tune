// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * 設定的匯出、匯入與全部還原。會呼叫 su 並等待，全部要在背景執行緒執行。
 * 匯出檔不含 HA 位址、權杖、留言、狀態卡內容、到期清單與閱讀紀錄。
 */
final class BackupCore {
    private BackupCore() {}

    static final String OK = "成功：", FAIL = "失敗：", INFO = "提醒：";
    private static final String[] PANEL = {"right", "low", "line", "refreshSwitch", "refreshWake"};

    // ---------------------------------------------------------------- 現況

    /** 目前的設定，鍵與 BackupRules 的白名單相同。 */
    static Map<String, String> settings(Context c) {
        Map<String, String> m = new LinkedHashMap<>();
        int g = Eink.getGlobalMode(c);
        m.put("global.eink_mode", g == -1 ? "default" : String.valueOf(g));
        m.put("global.auto_light", autoLight(c) ? "1" : "0");
        m.put("global.mono", bit(Eink.mono(c)));
        m.put("root.fast", bit(Root.fastOn(c)));
        m.put("root.contrast", String.valueOf(Root.contrast(c)));
        m.put("root.dash", String.valueOf(Root.dash(c)));
        m.put("root.keys", bit(Root.feature(c, "keys")));
        m.put("root.gesture", bit(Root.feature(c, "gesture")));
        SharedPreferences h = prefs(c, "hacard");
        m.put("standby.style", "cover".equals(h.getString("style", "")) ? "cover" : "dashboard");
        m.put("reading.goal", String.valueOf(h.getInt("goal", 30)));
        m.put("due.notify", bit(DueAlarm.enabled(c)));
        for (String k : PANEL) m.put("panel." + k, bit(PanelService.prefs(c).getBoolean(k, k.equals("right") || k.equals("line"))));
        return m;
    }

    /** momotune 改過的 App → 設定表目前的值（讀不到的略過）。 */
    static Map<String, String> rows(Context c, Iterable<String> pkgs) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String p : pkgs) {
            Eink.Row r = Eink.read(c, p);
            if (r != null) m.put(p, r.encode());
        }
        return m;
    }

    private static List<String> changedApps(Context c) { return new ArrayList<>(new TreeSet<>(new Store(c).allOriginals().keySet())); }

    /** 音量鍵設定檔。沒開音量鍵翻頁就不讀，避免只是看一眼就跳出 root 授權。 */
    private static String keysConf(Context c) {
        if (!Root.feature(c, "keys")) return "";
        String s = Root.suOut("[ ! -f " + PanelKeys.PATH + " ] || cat " + PanelKeys.PATH);
        return s == null ? "" : s;
    }

    private static Map<String, String> presets(Context c) {
        Map<String, String> m = new LinkedHashMap<>();
        for (PresetRules.Custom p : Presets.custom(c)) m.put(p.name, p.row);
        return m;
    }

    /** 目前和原廠不同的項目，給人看的。 */
    static List<String> changes(Context c) {
        List<String> l = new ArrayList<>();
        Map<String, String> s = settings(c);
        Map<String, String> factory = Map.of("global.eink_mode", "default", "global.auto_light", "0", "global.mono", "0", "root.fast", "0", "root.contrast", "64",
                "root.dash", "-1", "root.keys", "0", "root.gesture", "0");
        for (Map.Entry<String, String> e : s.entrySet())
            if (factory.containsKey(e.getKey()) && !factory.get(e.getKey()).equals(e.getValue()))
                l.add(BackupRules.label(e.getKey()) + "：" + BackupRules.show(e.getKey(), e.getValue()));
        if (PanelActivity.enabled(c)) l.add("側邊面板：開");
        for (String p : changedApps(c)) {
            Eink.Row r = Eink.read(c, p);
            String d = r == null ? "" : r.describe();
            l.add(p + "：" + (r == null ? "讀不到目前的值" : d.isEmpty() ? "已改回原廠樣式" : d));
        }
        return l;
    }

    // ---------------------------------------------------------------- 匯出

    static File dir() { return new File(Environment.getExternalStorageDirectory(), "momotune"); }

    static String stamp() { return new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new Date()); }

    static File export(Context c, String prefix) throws Exception {
        JSONObject o = new JSONObject();
        o.put("format", BackupRules.FORMAT);
        o.put("version", BackupRules.VERSION);
        o.put("created", new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new Date()));
        o.put("app", c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName);
        o.put("settings", new JSONObject(settings(c)));
        o.put("keys", new JSONObject(BackupRules.parseKeys(keysConf(c))));
        o.put("presets", new JSONObject(presets(c)));
        JSONObject apps = new JSONObject();
        Store st = new Store(c);
        for (Map.Entry<String, String> e : rows(c, changedApps(c)).entrySet()) {
            Eink.Row org = st.original(e.getKey());
            apps.put(e.getKey(), new JSONObject().put("current", e.getValue()).put("original", org == null ? null : org.encode()));
        }
        o.put("apps", apps);
        return write(prefix + "-" + stamp() + ".json", o.toString(2) + "\n");
    }

    /** 先寫暫存檔再改名，中途失敗不會留下壞檔。 */
    static File write(String name, String text) throws IOException {
        File d = dir(), f = new File(d, name), tmp = new File(d, name + ".tmp");
        if (!d.isDirectory() && !d.mkdirs()) throw new IOException("不能建立 " + d);
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            o.write(text.getBytes(StandardCharsets.UTF_8));
            o.getFD().sync();
        }
        if (!tmp.renameTo(f)) throw new IOException("不能寫入 " + f);
        return f;
    }

    // ---------------------------------------------------------------- 匯入

    /** 資料夾裡可以匯入的設定檔，新的在前。 */
    static List<File> files() {
        File[] a = dir().listFiles((d, n) -> n.endsWith(".json") && !n.startsWith("health-"));
        if (a == null) return new ArrayList<>();
        Arrays.sort(a, (x, y) -> Long.compare(y.lastModified(), x.lastModified()));
        return new ArrayList<>(Arrays.asList(a));
    }

    static BackupRules.Plan read(File f) {
        try (InputStream in = new FileInputStream(f)) {
            return BackupRules.validate((Map<?, ?>) plain(new JSONObject(new String(readAll(in, BackupRules.MAX_BYTES), StandardCharsets.UTF_8))));
        } catch (Exception | StackOverflowError e) {
            BackupRules.Plan p = new BackupRules.Plan();
            p.fatal = "檔案讀不出來，或不是正確的 JSON";
            return p;
        }
    }

    static List<BackupRules.Change> diff(Context c, BackupRules.Plan p) {
        return BackupRules.diff(p, settings(c), BackupRules.parseKeys(p.keys.isEmpty() ? "" : keysConf(c)), presets(c), rows(c, p.apps.keySet()));
    }

    /** 套用匯入的設定。先把現況存成檔案，存不下來就不動任何設定。 */
    static List<String> apply(Context c, BackupRules.Plan p) {
        background();
        List<String> log = new ArrayList<>();
        try {
            log.add(INFO + "匯入前的設定已存成 " + export(c, "before-import").getName() + "，要反悔就匯入這個檔");
        } catch (Exception e) {
            log.add(FAIL + "匯入前的設定存不下來，沒有更改任何設定（檢查檔案存取權與儲存空間）");
            return log;
        }
        Store st = new Store(c);
        for (BackupRules.Change x : diff(c, p)) {
            if (x.kind == BackupRules.Kind.KEY) continue;
            if (x.kind == BackupRules.Kind.SETTING) {
                boolean ok = set(c, x.key, x.to);
                String what = BackupRules.label(x.key) + " → " + BackupRules.show(x.key, x.to);
                add(log, ok, x.key.startsWith("root.") ? why(ok, what) : x.key.startsWith("global.") && !ok ? what + "（需要 WRITE_SECURE_SETTINGS 授權）" : what);
                continue;
            }
            if (x.kind == BackupRules.Kind.PRESET) {
                add(log, Presets.save(c, x.key, Eink.Row.decode("", x.to)), "情境組「" + x.key + "」");
                continue;
            }
            Eink.Row now = Eink.read(c, x.key);
            if (now == null) {
                log.add(FAIL + x.key + (Eink.whyMissing(c, x.key) == Eink.Missing.NO_TABLE ? "：這台沒有設定表，不能設定" : "：設定表裡還沒有這個 App，先安裝並打開一次再匯入"));
                continue;
            }
            String[] v = p.apps.get(x.key);
            String org = BackupRules.originalFor(st.changed(x.key), now.encode(), v[0], v[1]);
            Eink.Row next = Eink.Row.decode(x.key, v[0]);
            boolean ok = (org == null || st.remember(Eink.Row.decode(x.key, org))) && st.change(now, next);
            Eink.Row got = ok ? Eink.read(c, x.key) : null;
            add(log, got != null && got.encode().equals(next.encode()), x.key + " 的刷新／DPI 設定");
        }
        // 同一台重裝 App 後：目前值本來就一樣，不在差異裡，但原值要補記，之後才還原得回去
        for (Map.Entry<String, String[]> e : p.apps.entrySet()) {
            Eink.Row now = Eink.read(c, e.getKey());
            if (now == null || st.changed(e.getKey()) || !now.encode().equals(e.getValue()[0]) || e.getValue()[1] == null) continue;
            add(log, st.remember(Eink.Row.decode(e.getKey(), e.getValue()[1])), e.getKey() + " 的原值補記");
        }
        if (!p.keys.isEmpty()) {
            if (Root.feature(c, "keys")) add(log, writeKeys(c, p.keys), "音量鍵的翻頁方向設定");
            else log.add(INFO + "音量鍵翻頁沒有開，翻頁方向設定沒有匯入；開啟後再匯入一次");
        }
        if (log.size() == 1) log.add(INFO + "檔案裡的設定和目前一樣，沒有要改的");
        return log;
    }

    private static boolean set(Context c, String key, String v) {
        switch (key) {
            case "global.eink_mode":
                Integer m = v.equals("default") ? null : Integer.valueOf(v);
                return Eink.setGlobalMode(c, m) && Eink.getGlobalMode(c) == (m == null ? -1 : m);
            case "global.auto_light": return setAutoLight(c, v.equals("1"));
            case "global.mono": return Eink.setMono(c, v.equals("1"));
            case "root.fast": return Root.setFast(c, v.equals("1"));
            case "root.contrast": return Root.setContrast(c, Integer.parseInt(v));
            case "root.dash": return Root.setDash(c, Integer.parseInt(v));
            case "root.keys": return Root.setFeature(c, "keys", v.equals("1"));
            case "root.gesture": return Root.setFeature(c, "gesture", v.equals("1"));
            case "standby.style": return prefs(c, "hacard").edit().putString("style", v.equals("cover") ? "cover" : "").commit();
            case "reading.goal":
                boolean ok = prefs(c, "hacard").edit().putInt("goal", Integer.parseInt(v)).commit();
                c.sendBroadcast(new Intent(c, HaCardWidget.class).setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE));
                return ok;
            case "due.notify": DueAlarm.setEnabled(c, v.equals("1")); return DueAlarm.enabled(c) == v.equals("1");
            default:
                if (!key.startsWith("panel.")) return false;
                boolean done = PanelService.prefs(c).edit().putBoolean(key.substring(6), v.equals("1")).commit();
                new android.os.Handler(Looper.getMainLooper()).post(PanelService::reload);
                return done;
        }
    }

    /** 併進現有設定檔（保留註解與其他行），寫完讀回確認。 */
    private static boolean writeKeys(Context c, Map<String, String> keys) {
        PanelKeys k = new PanelKeys(keysConf(c));
        for (Map.Entry<String, String> e : keys.entrySet()) k.set(e.getKey(), e.getValue());
        File f = new File(c.getCacheDir(), "import-keys.conf");
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(k.text().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) { return false; }
        String t = PanelKeys.PATH + ".import";
        boolean ok = Root.su("cp " + f.getPath() + " " + t + " && chown root:root " + t + " && chmod 644 " + t + " && mv " + t + " " + PanelKeys.PATH);
        f.delete();
        return ok && BackupRules.parseKeys(keysConf(c)).entrySet().containsAll(keys.entrySet());
    }

    // ---------------------------------------------------------------- 全部還原

    /**
     * 把 momotune 改過的東西全部改回原樣，每一項回報「成功：」「失敗：」或「提醒：」。
     * 寫入後會讀回比對；失敗的項目保留原值紀錄，修好問題後可以再按一次。要在背景執行緒呼叫。
     */
    static List<String> resetAll(Context c) {
        background();
        List<String> log = new ArrayList<>();
        if (Eink.getGlobalMode(c) != -1) add(log, Eink.setGlobalMode(c, null) && Eink.getGlobalMode(c) == -1, "全域刷新改回原廠");
        if (autoLight(c)) add(log, setAutoLight(c, false), "自動調光改回原廠（關），重新開機後生效");
        if (Eink.mono(c)) add(log, Eink.setMono(c, false), "整台黑白顯示改回彩色");
        if (Root.fastOn(c)) root(c, log, "fast", true, Root.setFast(c, false) && Root.su("[ ! -e /data/adb/service.d/momotune-fast.sh ]"), "關閉翻頁加速");
        if (Root.contrast(c) != 64) root(c, log, "contrast", Root.contrast(c), Root.setContrast(c, 64), "彩色對比改回原廠 64");
        if (Root.dash(c) >= 0) root(c, log, "dash", Root.dash(c), Root.setDash(c, -1),
                "關閉待機儀表板" + (Root.lastError.contains("管理") ? "（" + Root.lastError + "）" : ""));
        if (Root.feature(c, "keys")) root(c, log, "keys", true, Root.setFeature(c, "keys", false) && Root.su("[ ! -e /data/adb/service.d/momotune-keys.sh ]"), "關閉音量鍵翻頁");
        if (Root.feature(c, "gesture")) root(c, log, "gesture", true, Root.setFeature(c, "gesture", false) && Root.su("[ ! -e /data/adb/service.d/momotune-gesture.sh ]"), "關閉關螢幕手勢");

        if (PanelActivity.enabled(c)) {
            boolean off = stopPanel(c);
            add(log, off, "關閉側邊面板" + (off ? "" : "（請到「側邊面板與按鍵」或系統的無障礙設定手動關閉）"));
        }

        Store st = new Store(c);
        for (String pkg : changedApps(c)) {
            if (st.original(pkg) == null) { log.add(FAIL + pkg + "：原值紀錄讀不出來"); continue; }
            if (Eink.whyMissing(c, pkg) == Eink.Missing.NOT_OPENED && Health.app(c, pkg) == null) {
                st.forget(pkg);
                log.add(OK + pkg + "：App 已移除，設定表也沒有它，不用還原");
                continue;
            }
            boolean ok = st.restore(pkg);   // 寫入、讀回比對，成功才刪掉原值紀錄
            add(log, ok, pkg + (ok ? " 改回第一次修改前的設定" : " 沒有還原成功，原值還留著，可以再試一次"));
        }
        if (log.isEmpty()) log.add(INFO + "沒有需要還原的項目");
        log.add(INFO + "閱讀目標、待機樣式、情境組、翻頁方向、到期清單是 App 自己的資料，沒有清除");
        log.add(INFO + "用電腦 momotune.sh 改的項目，請在電腦執行 momotune.sh reset");
        return log;
    }

    /** 服務自己停用不需要權限，但要在主執行緒；最多等 3 秒看系統設定有沒有更新。 */
    private static boolean stopPanel(Context c) {
        PanelService.prefs(c).edit().putBoolean("want", false).commit();
        new android.os.Handler(Looper.getMainLooper()).post(PanelService::stop);
        for (int i = 0; i < 15 && PanelActivity.enabled(c); i++) android.os.SystemClock.sleep(200);
        if (PanelActivity.enabled(c)) try { // 服務沒在執行時不能自己停用；有 WRITE_SECURE_SETTINGS 就直接從清單拿掉自己這一項
            String k = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
            Settings.Secure.putString(c.getContentResolver(), k, PanelLogic.remove(Settings.Secure.getString(c.getContentResolver(), k), PanelActivity.service(c)));
        } catch (SecurityException ignored) {}
        return !PanelActivity.enabled(c);
    }

    /** Root 的方法在指令成功時就會更新紀錄；讀回確認失敗時把紀錄改回來，下次還原才會再試。 */
    private static void root(Context c, List<String> log, String key, Object old, boolean ok, String what) {
        if (!ok) {
            SharedPreferences.Editor e = prefs(c, "root").edit();
            if (old instanceof Boolean) e.putBoolean(key, (Boolean) old); else e.putInt(key, (Integer) old);
            e.commit();
        }
        add(log, ok, why(ok, what));
    }

    // ---------------------------------------------------------------- 小工具

    private static boolean autoLight(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), "mogu_auto_light_status", 0) == 1
                || Settings.Global.getInt(c.getContentResolver(), "mogu_auto_warm_status", 0) == 1;
    }

    private static boolean setAutoLight(Context c, boolean on) {
        try {
            for (String k : new String[]{"mogu_auto_light_status", "mogu_auto_warm_status"})
                Settings.Global.putString(c.getContentResolver(), k, on ? "1" : null);
            return autoLight(c) == on;
        } catch (SecurityException e) { return false; }
    }

    private static void add(List<String> log, boolean ok, String what) { log.add((ok ? OK : FAIL) + what); }

    /** 需要 root 的項目失敗時，附上 Root 記下的原因。 */
    private static String why(boolean ok, String what) { return ok || Root.lastError.isEmpty() ? what : what + "（" + Root.lastError + "）"; }

    private static String bit(boolean b) { return b ? "1" : "0"; }

    private static SharedPreferences prefs(Context c, String n) { return c.getSharedPreferences(n, Context.MODE_PRIVATE); }

    private static void background() {
        if (Looper.myLooper() == Looper.getMainLooper()) throw new IllegalStateException("要在背景執行緒呼叫");
    }

    static byte[] readAll(InputStream in, int max) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        for (int n; (n = in.read(b)) > 0; ) {
            o.write(b, 0, n);
            if (o.size() > max) throw new IOException("檔案太大");
        }
        return o.toByteArray();
    }

    /** JSONObject／JSONArray → Map／List，讓驗證邏輯不必依賴 org.json。 */
    private static Object plain(Object v) throws org.json.JSONException {
        if (v instanceof JSONObject) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (java.util.Iterator<String> i = ((JSONObject) v).keys(); i.hasNext(); ) { String k = i.next(); m.put(k, plain(((JSONObject) v).get(k))); }
            return m;
        }
        if (v instanceof JSONArray) {
            List<Object> l = new ArrayList<>();
            for (int i = 0; i < ((JSONArray) v).length(); i++) l.add(plain(((JSONArray) v).get(i)));
            return l;
        }
        return v == JSONObject.NULL ? null : v;
    }
}
