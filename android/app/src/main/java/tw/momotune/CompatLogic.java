// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** App 版本比較與相容判斷（只提醒，不下載、不降版）。 */
final class CompatLogic {
    private CompatLogic() {}

    private static final Pattern HEAD = Pattern.compile("^[vV]?(\\d+(?:\\.\\d+)*)");

    /** 取開頭的數字段：v2026.07.1 → [2026,7,1]；「153.0.8010.37-abc」的 - 後面不算。不是數字開頭回傳空表。 */
    static List<BigInteger> parts(String v) {
        List<BigInteger> r = new ArrayList<>();
        Matcher m = HEAD.matcher(v == null ? "" : v.trim());
        if (m.find()) for (String s : m.group(1).split("\\.")) r.add(new BigInteger(s));
        return r;
    }

    /** 逐段比較，缺的段當 0。回傳負、0、正。 */
    static int compare(String a, String b) {
        List<BigInteger> x = parts(a), y = parts(b);
        for (int i = 0; i < Math.max(x.size(), y.size()); i++) {
            int c = (i < x.size() ? x.get(i) : BigInteger.ZERO).compareTo(i < y.size() ? y.get(i) : BigInteger.ZERO);
            if (c != 0) return c;
        }
        return 0;
    }

    /** 只比到 known 寫到的那幾段：known＝153 時，153.0.8010.37 算同一版。 */
    static int compareTo(String installed, String known) {
        int n = parts(known).size();
        List<BigInteger> x = parts(installed);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < Math.min(n, x.size()); i++) b.append(i > 0 ? "." : "").append(x.get(i));
        return compare(b.toString(), known);
    }

    static final class Verdict {
        final String text;
        final boolean warn;
        Verdict(String t, boolean w) { text = t; warn = w; }
    }

    static Verdict judge(String installed, String known, int minSdk, int sdk) {
        if (minSdk > 0 && sdk < minSdk) return new Verdict("需要比這台更新的 Android（API " + minSdk + " 以上）", true);
        if (known == null || known.isEmpty()) return new Verdict("沒有已知可用版本的紀錄，無法比對", false);
        if (parts(installed).isEmpty()) return new Verdict("版本格式看不懂，無法和 " + known + " 比對", false);
        int c = compareTo(installed, known);
        if (c == 0) return new Verdict("與已知可用版本 " + known + " 相同", false);
        return c > 0
                ? new Verdict("比已知可用版本 " + known + " 新，還沒有這一版的紀錄", true)
                : new Verdict("比已知可用版本 " + known + " 舊", true);
    }
}
