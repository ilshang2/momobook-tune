// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 健康頁的判斷規則，不依賴 Android，方便在電腦上測試。 */
final class HealthLogic {
    private HealthLogic() {}

    private static final Pattern PROP = Pattern.compile("^\\[([^\\]]+)\\]: \\[(.*)\\]$");
    private static final Pattern BOARD = Pattern.compile("(?i)(?:^|[^A-Z0-9])A(0[36])(?:[^0-9]|$)");
    private static final Pattern FW = Pattern.compile("(?i)_V(\\d{2,})(?:[^0-9]|$)");

    /** getprop 的輸出 → 表；空值當成沒有。 */
    static Map<String, String> props(String out) {
        Map<String, String> m = new HashMap<>();
        for (String l : out.split("\\r?\\n")) {
            Matcher x = PROP.matcher(l);
            if (x.matches() && !x.group(2).isEmpty()) m.put(x.group(1), x.group(2));
        }
        return m;
    }

    /** /proc/meminfo 的一項，單位 kB；沒有就 -1。 */
    static long meminfo(String text, String key) {
        Matcher x = Pattern.compile("(?m)^" + Pattern.quote(key) + ":\\s+(\\d+)\\s*kB").matcher(text == null ? "" : text);
        return x.find() ? Long.parseLong(x.group(1)) : -1;
    }

    static String board(String firmware) {
        Matcher x = BOARD.matcher(firmware == null ? "" : firmware);
        return x.find() ? "A" + x.group(1) : null;
    }

    /** 機型是由韌體代號推測的，所以字面上一定要寫「推測」。 */
    static String model(String firmware) {
        String b = board(firmware);
        if (b == null) return null;
        return b.equals("A06") ? "彩色機（由韌體代號 A06 推測）" : "黑白機（由韌體代號 A03 推測）";
    }

    /** 只有彩色 A06 的 V05 是本專案實測過的。 */
    static boolean verified(String firmware) {
        Matcher x = FW.matcher(firmware == null ? "" : firmware);
        return "A06".equals(board(firmware)) && x.find() && Integer.parseInt(x.group(1)) == 5;
    }

    /** 一個已啟用、可當預設的桌面。 */
    static final class Home {
        final String pkg;
        final boolean system;
        Home(String p, boolean s) { pkg = p; system = s; }
    }

    static final String FALLBACK_HOME = "com.android.settings";

    static HealthReport.Level homeLevel(Collection<Home> homes) {
        int third = 0, sys = 0;
        for (Home h : homes) {
            if (h.pkg.equals(FALLBACK_HOME)) continue;
            if (h.system) sys++; else third++;
        }
        if (third >= 2) return HealthReport.Level.DANGER;
        return third + sys >= 2 ? HealthReport.Level.WARN : HealthReport.Level.OK;
    }

    static String homeVerdict(Collection<Home> homes) {
        switch (homeLevel(homes)) {
            case DANGER: return "有兩個以上第三方桌面同時啟用：這台系統會當機重啟。請只留一個，用同一行指令停用舊的、啟用新的（GUIDE 8.1）";
            case WARN: return "有兩個以上桌面可當預設，可能反覆跳選擇視窗而當機，建議只留一個（GUIDE 8.1）";
            default: return homes.isEmpty() ? null : "沒有衝突";
        }
    }

    /** 功能重疊、會互相覆蓋的桌面專案。 */
    static final String[][] RIVALS = {
            {"local.momobook.dashboard", "molauncher／moobook-888-launcher"},
            {"local.momobook.borderlauncher", "momobook-border-launcher"},
            {"tw.kichha.launcher", "kichhalauncher"}};

    /**
     * 與 molauncher 重疊的功能。那個桌面有自己的一份開關，這裡只列出 momotune 這邊開著、
     * 兩邊都開就會互相覆蓋的項目；對方有沒有開，一般權限看不到。
     */
    static List<String> conflicts(Collection<String> installed, Map<String, Boolean> on) {
        List<String> r = new ArrayList<>();
        for (String[] v : RIVALS) {
            if (!installed.contains(v[0])) continue;
            List<String> both = new ArrayList<>();
            for (Map.Entry<String, Boolean> e : on.entrySet()) if (Boolean.TRUE.equals(e.getValue())) both.add(e.getKey());
            r.add("已安裝 " + v[1] + (both.isEmpty()
                    ? "：momotune 這邊沒有開啟會重疊的功能"
                    : "：請確認它那邊沒有同時開啟 " + String.join("、", both) + "，兩邊各寫一份會互相覆蓋"));
        }
        return r;
    }

    /** 進階檢查讀到的開機腳本：同一個功能有兩份在跑。 */
    static List<String> scriptConflicts(Collection<String> files) {
        List<String> r = new ArrayList<>();
        String[][] pairs = {{"momotune-keys.sh", "momo-keys.sh", "音量鍵翻頁"}, {"momotune-gesture.sh", "momo-gesture.sh", "關螢幕手勢"}};
        for (String[] p : pairs)
            if (files.contains(p[0]) && files.contains(p[1])) r.add(p[2] + "有兩份腳本同時存在（" + p[0] + "、" + p[1] + "），會重複動作，請關掉其中一邊");
        return r;
    }

    static String mb(long bytes) { return bytes < 0 ? null : (bytes / 1024 / 1024) + " MB"; }
}
