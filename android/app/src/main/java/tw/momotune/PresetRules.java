// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.ArrayList;
import java.util.List;

/**
 * 情境組的內容與規則，不依賴 Android。
 * 只用每個 App 各自儲存、可以還原的欄位；飽和度、對比等全域參數不在這裡改。
 * 內建組的數值是起始建議，還沒有逐一目視比較過。
 */
final class PresetRules {
    static final int MAX_CUSTOM = 10, MAX_NAME = 12;

    /** 名稱、刷新（0 清楚、2 快速）、每幾次局部刷新全刷一次。內建組不動字的大小。 */
    private static final Object[][] BUILT_IN = {
            {"小說", 0, 10},
            {"漫畫", 0, 5},
            {"繪本", 0, 3},
            {"網頁／瀏覽", 2, 20},
            {"PDF", 0, 8},
    };

    /** 使用者自訂組：名稱＋設定表的五個欄位。 */
    static final class Custom {
        final String name, row;
        Custom(String name, String row) { this.name = name; this.row = row; }
    }

    private PresetRules() {}

    static int builtInCount() { return BUILT_IN.length; }

    static String[] names(List<Custom> custom) {
        String[] n = new String[BUILT_IN.length + custom.size()];
        for (int i = 0; i < n.length; i++)
            n[i] = i < BUILT_IN.length ? (String) BUILT_IN[i][0] : custom.get(i - BUILT_IN.length).name;
        return n;
    }

    /** KOReader 自己會管全刷，再由系統設間隔會重複閃。 */
    static boolean ownsFullRefresh(String pkg) { return pkg != null && pkg.startsWith("org.koreader.launcher"); }

    /** 把第 index 組套到 r 上。index 超出範圍或自訂組壞掉回傳 false，r 不變。 */
    static boolean apply(EinkRow r, int index, List<Custom> custom) {
        if (index < 0 || index >= BUILT_IN.length + custom.size()) return false;
        boolean keepFreq = ownsFullRefresh(r.pkg);
        if (index < BUILT_IN.length) {
            r.setRefresh((Integer) BUILT_IN[index][1]);
            if (!keepFreq) r.setFreq((Integer) BUILT_IN[index][2]);
            return true;
        }
        String row = custom.get(index - BUILT_IN.length).row;
        if (!rowOk(row)) return false;
        int freq = r.freq;
        r.fill(row);
        if (keepFreq) r.freq = freq;
        return true;
    }

    static boolean rowOk(String row) {
        EinkRow r = new EinkRow();
        try { r.fill(row); } catch (RuntimeException e) { return false; }
        return r.refresh >= -1 && r.refresh <= 2 && r.freq >= -1 && r.freq <= 500
                && (r.dpi == -1 || r.dpi == 0 || r.dpi >= 80 && r.dpi <= 640)
                && (r.dpiOn == 0 || r.dpiOn == 1) && (r.refreshOn == 0 || r.refreshOn == 1);
    }

    /** 整理名稱：控制字元換成空白、去頭尾、限制長度。不能用（空的或和內建組同名）回傳 null。 */
    static String cleanName(String s) {
        if (s == null) return null;
        s = s.replaceAll("\\p{Cntrl}+", " ").trim();
        if (s.codePointCount(0, s.length()) > MAX_NAME) s = s.substring(0, s.offsetByCodePoints(0, MAX_NAME)).trim();
        if (s.isEmpty()) return null;
        for (Object[] b : BUILT_IN) if (b[0].equals(s)) return null;
        return s;
    }

    /** 新增或取代同名的自訂組；超過上限或內容不合格回傳 false。 */
    static boolean put(List<Custom> list, String name, String row) {
        if (!rowOk(row)) return false;
        Custom c = new Custom(name, row);
        for (int i = 0; i < list.size(); i++) if (list.get(i).name.equals(name)) { list.set(i, c); return true; }
        if (list.size() >= MAX_CUSTOM) return false;
        list.add(c);
        return true;
    }

    /** 存檔格式：一行一組，名稱 Tab 設定。 */
    static String format(List<Custom> list) {
        StringBuilder b = new StringBuilder();
        for (Custom c : list) b.append(c.name).append('\t').append(c.row).append('\n');
        return b.toString();
    }

    static List<Custom> parse(String s) {
        List<Custom> l = new ArrayList<>();
        for (String line : s.split("\n")) {
            int t = line.indexOf('\t');
            if (t > 0 && rowOk(line.substring(t + 1)) && l.size() < MAX_CUSTOM) l.add(new Custom(line.substring(0, t), line.substring(t + 1)));
        }
        return l;
    }
}
