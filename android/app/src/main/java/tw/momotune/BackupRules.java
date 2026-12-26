// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 設定檔的白名單、範圍檢查與差異比較。不依賴 Android：輸入是由 JSON 轉成的 Map。
 * 檔案是外來的，所以沒列在這裡的欄位一律不收，超出範圍的值也不收，不自動修正。
 */
final class BackupRules {
    private BackupRules() {}

    static final String FORMAT = "momotune-backup";
    static final int VERSION = 1, MAX_APPS = 500, MAX_BYTES = 1024 * 1024;

    /** 白名單：鍵、顯示名稱、允許值（用 | 分隔）或整數範圍 min..max。套用順序就是這個順序。 */
    private static final String[][] SETTINGS = {
            {"global.eink_mode", "全域刷新", "default|0|1|2"},
            {"global.auto_light", "自動調光", "0|1"},
            {"global.mono", "整台黑白顯示（實驗）", "0|1"},
            {"root.fast", "翻頁加速", "0|1"},
            {"root.contrast", "彩色對比", "32..128"},
            {"root.dash", "待機儀表板", "-1..1440"},
            {"root.keys", "音量鍵翻頁", "0|1"},
            {"root.gesture", "關螢幕手勢", "0|1"},
            {"standby.style", "待機樣式", "dashboard|cover"},
            {"reading.goal", "每日閱讀目標", "0..600"},
            {"due.notify", "到期提醒通知", "0|1"},
            {"panel.right", "側邊面板在右邊", "0|1"},
            {"panel.low", "側邊面板在下方", "0|1"},
            {"panel.line", "側邊面板顯示細線", "0|1"},
            {"panel.refreshSwitch", "換 App 後自動全刷", "0|1"},
            {"panel.refreshWake", "螢幕點亮後自動全刷", "0|1"},
    };
    private static final Pattern PKG = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+");
    private static final Pattern INT = Pattern.compile("-?\\d{1,6}");

    static List<String> keys() {
        List<String> r = new ArrayList<>();
        for (String[] s : SETTINGS) r.add(s[0]);
        return r;
    }

    static String label(String key) {
        for (String[] s : SETTINGS) if (s[0].equals(key)) return s[1];
        return key;
    }

    /** 給人看的值。 */
    static String show(String key, String v) {
        if (v == null) return "未知";
        switch (key) {
            case "global.eink_mode": return v.equals("default") ? "原廠" : v.equals("2") ? "快速" : "清楚";
            case "root.contrast": return v.equals("64") ? "原廠 64" : v;
            case "root.dash": return v.equals("-1") ? "關（原廠）" : v.equals("0") ? "開" : "開＋立架 " + v + " 分";
            case "standby.style": return v.equals("cover") ? "書封" : "儀表板";
            case "reading.goal": return v.equals("0") ? "不設" : v + " 分";
            default: return v.equals("1") ? "開" : v.equals("0") ? "關" : v;
        }
    }

    static boolean settingOk(String key, String v) {
        for (String[] s : SETTINGS) {
            if (!s[0].equals(key)) continue;
            int d = s[2].indexOf("..");
            if (d < 0) return List.of(s[2].split("\\|")).contains(v);
            return INT.matcher(v).matches() && between(v, Integer.parseInt(s[2].substring(0, d)), Integer.parseInt(s[2].substring(d + 2)));
        }
        return false;
    }

    private static boolean between(String v, int lo, int hi) {
        int n = Integer.parseInt(v);
        return n >= lo && n <= hi;
    }

    static boolean pkgOk(String p) { return p != null && p.length() <= 200 && PKG.matcher(p).matches(); }

    /**
     * 設定表一列的 encode() 字串。前五欄（DPI、開關、刷新、全刷間隔、開關）逐欄檢查；
     * 之後的欄位（較新的版本可能會加）只限制成小整數。刷新模式 4 會讓畫面停住，不收。
     */
    static boolean rowOk(String enc) {
        if (enc == null) return false;
        String[] p = enc.split(" ", -1);
        if (p.length < 5 || p.length > 16) return false;
        for (String s : p) if (!INT.matcher(s).matches() || !between(s, -1, 1000)) return false;
        int dpi = Integer.parseInt(p[0]);
        return (dpi <= 0 || dpi >= 80 && dpi <= 640)
                && List.of("0", "1").contains(p[1])
                && List.of("-1", "0", "1", "2", "3", "7", "9", "12", "14").contains(p[2])
                && List.of("0", "1").contains(p[4]);
    }

    /** 音量鍵設定檔的一行：套件＝normal／reverse／auto，或兩個數值選項。值會寫進 root 讀的檔案，所以只收固定字詞。 */
    static boolean keyOk(String k, String v) {
        if (k.equals("long_press_ms")) return INT.matcher(v).matches() && between(v, 300, 5000);
        if (k.equals("fast_tap")) return v.equals("0") || v.equals("1");
        return pkgOk(k) && List.of("normal", "reverse", "auto").contains(v);
    }

    /** 讀設定檔內容，只取合格的行；重複時後面的優先（和腳本一致）。 */
    static Map<String, String> parseKeys(String conf) {
        Map<String, String> m = new LinkedHashMap<>();
        for (String l : conf.split("\\r?\\n")) {
            int c = l.indexOf('#'), q = l.indexOf('=');
            if (q <= 0 || c >= 0 && c < q) continue;
            String k = l.substring(0, q).trim(), v = (c < 0 ? l.substring(q + 1) : l.substring(q + 1, c)).trim();
            if (keyOk(k, v)) { m.remove(k); m.put(k, v); }
        }
        return m;
    }

    /** 驗證後可以套用的內容。 */
    static final class Plan {
        final Map<String, String> settings = new LinkedHashMap<>();
        /** 套件 → {目前值, 原值或 null}。 */
        final Map<String, String[]> apps = new LinkedHashMap<>();
        /** 音量鍵設定檔（momotune-keys.conf）的「鍵＝值」。 */
        final Map<String, String> keys = new LinkedHashMap<>();
        /** 自訂情境組：名稱 → 設定列。 */
        final Map<String, String> presets = new LinkedHashMap<>();
        final List<String> rejected = new ArrayList<>();
        /** 整份檔案不能用的原因；null＝可以。 */
        String fatal;
        boolean isEmpty() { return settings.isEmpty() && apps.isEmpty() && keys.isEmpty() && presets.isEmpty(); }
    }

    static Plan validate(Map<?, ?> file) {
        Plan p = new Plan();
        if (file == null || !FORMAT.equals(file.get("format"))) { p.fatal = "這不是 momotune 的設定檔"; return p; }
        if (!String.valueOf(VERSION).equals(scalar(file.get("version")))) { p.fatal = "設定檔版本不支援（只支援 " + VERSION + "）"; return p; }
        for (Object k : file.keySet())
            if (!List.of("format", "version", "created", "app", "settings", "keys", "presets", "apps").contains(String.valueOf(k))) p.rejected.add("不認得的欄位 " + clip(k));

        Object st = file.get("settings");
        if (st instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) st;
            for (Object k : m.keySet()) if (!keys().contains(String.valueOf(k))) p.rejected.add("不認得的設定 " + clip(k));
            for (String k : keys()) {
                if (!m.containsKey(k)) continue;
                String v = scalar(m.get(k));
                if (v != null && settingOk(k, v)) p.settings.put(k, v);
                else p.rejected.add(label(k) + "：值超出允許範圍（" + clip(m.get(k)) + "）");
            }
        } else if (st != null) p.rejected.add("settings 格式不對");

        Object ks = file.get("keys");
        if (ks instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) ks).entrySet()) {
                String k = String.valueOf(e.getKey()), v = scalar(e.getValue());
                if (v != null && p.keys.size() < MAX_APPS && keyOk(k, v)) p.keys.put(k, v);
                else p.rejected.add("按鍵設定 " + clip(k) + "：不認得或超出範圍");
            }
        } else if (ks != null) p.rejected.add("keys 格式不對");

        Object ps = file.get("presets");
        if (ps instanceof Map) {
            for (Map.Entry<?, ?> e : ((Map<?, ?>) ps).entrySet()) {
                String n = String.valueOf(e.getKey()), v = scalar(e.getValue());
                if (v != null && p.presets.size() < PresetRules.MAX_CUSTOM && n.equals(PresetRules.cleanName(n)) && rowOk(v) && PresetRules.rowOk(v)) p.presets.put(n, v);
                else p.rejected.add("情境組 " + clip(n) + "：名稱或設定值不合格，或超過 " + PresetRules.MAX_CUSTOM + " 組");
            }
        } else if (ps != null) p.rejected.add("presets 格式不對");

        Object ap = file.get("apps");
        if (ap instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) ap;
            if (m.size() > MAX_APPS) { p.fatal = "App 數量太多（" + m.size() + "）"; return p; }
            for (Map.Entry<?, ?> e : m.entrySet()) {
                String pkg = String.valueOf(e.getKey());
                if (!pkgOk(pkg)) { p.rejected.add("套件名格式不對 " + clip(pkg)); continue; }
                Object cur = e.getValue() instanceof Map ? ((Map<?, ?>) e.getValue()).get("current") : null;
                Object org = e.getValue() instanceof Map ? ((Map<?, ?>) e.getValue()).get("original") : null;
                if (!(cur instanceof String) || !rowOk((String) cur)) { p.rejected.add(pkg + "：設定值超出允許範圍"); continue; }
                String o = org instanceof String && rowOk((String) org) ? (String) org : null;
                if (org != null && o == null) p.rejected.add(pkg + "：檔案裡的原值不合格，改用這台目前的值當原值");
                p.apps.put(pkg, new String[]{(String) cur, o});
            }
        } else if (ap != null) p.rejected.add("apps 格式不對");
        return p;
    }

    /** JSON 的數字、布林、字串統一成字串；其他型別回傳 null。小數不收。 */
    private static String scalar(Object v) {
        if (v instanceof Boolean) return (Boolean) v ? "1" : "0";
        if (v instanceof String || v instanceof Integer || v instanceof Long) return v.toString();
        return null;
    }

    private static String clip(Object o) {
        String s = String.valueOf(o).replaceAll("\\p{Cntrl}", " ");
        return s.length() > 40 ? s.substring(0, 40) + "…" : s;
    }

    enum Kind { SETTING, KEY, PRESET, APP }

    static final class Change {
        final Kind kind;
        final String key, from, to;
        Change(Kind d, String k, String f, String t) { kind = d; key = k; from = f; to = t; }
    }

    /** 只列出真的會變的項目。其餘參數是這台目前的值；沒有那一項時 from 是 null。 */
    static List<Change> diff(Plan p, Map<String, String> now, Map<String, String> keys,
                             Map<String, String> presets, Map<String, String> rows) {
        List<Change> r = new ArrayList<>();
        diff(r, Kind.SETTING, p.settings, now);
        diff(r, Kind.KEY, p.keys, keys);
        diff(r, Kind.PRESET, p.presets, presets);
        Map<String, String> to = new LinkedHashMap<>();
        for (Map.Entry<String, String[]> e : p.apps.entrySet()) to.put(e.getKey(), e.getValue()[0]);
        diff(r, Kind.APP, to, rows);
        return r;
    }

    private static void diff(List<Change> out, Kind kind, Map<String, String> to, Map<String, String> now) {
        for (Map.Entry<String, String> e : to.entrySet())
            if (!e.getValue().equals(now.get(e.getKey()))) out.add(new Change(kind, e.getKey(), now.get(e.getKey()), e.getValue()));
    }

    /**
     * 匯入前要記下的原值。這台已經記過就不動（回傳 null）；目前值和檔案的目前值一樣，
     * 代表同一台、只是 App 資料被清掉，才採用檔案裡的原值；其他情況一律用這台現在的值。
     */
    static String originalFor(boolean known, String deviceNow, String fileCurrent, String fileOriginal) {
        if (known) return null;
        return deviceNow.equals(fileCurrent) && fileOriginal != null ? fileOriginal : deviceNow;
    }
}
