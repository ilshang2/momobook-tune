// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.ArrayList;
import java.util.List;

/** 音量鍵設定檔 /data/adb/momotune-keys.conf 的讀寫：保留註解與其他行，規則跟 momotune-keys.sh 一致（後面的行優先）。 */
final class PanelKeys {
    static final String PATH = "/data/adb/momotune-keys.conf";
    static final String NORMAL = "normal", REVERSE = "reverse", AUTO = "auto";
    /** 腳本內建支援的閱讀 App。 */
    static final String[] READERS = {"com.hyread.reader.v3", "tw.edu.nlpi.reader", "tw.ebookservice.voler",
            "com.readmoo.mooreader.v2", "com.moan.momoeinkreader"};

    private final List<String> lines = new ArrayList<>();

    PanelKeys(String text) {
        for (String l : text.split("\n")) {
            l = l.endsWith("\r") ? l.substring(0, l.length() - 1) : l;
            lines.add(l);
        }
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
    }

    String get(String key) {
        String v = "";
        for (String l : lines) {
            if (!l.startsWith(key + "=")) continue;
            v = l.substring(key.length() + 1);
            int i = v.indexOf('#');
            if (i >= 0) v = v.substring(0, i);
            i = v.indexOf(' ');
            if (i >= 0) v = v.substring(0, i);
        }
        return v;
    }

    void set(String key, String value) {
        if (!key.matches("[A-Za-z0-9_.]+") || !value.matches("[A-Za-z0-9_]+")) throw new IllegalArgumentException(key);
        int at = -1;
        for (int i = lines.size() - 1; i >= 0; i--) {
            if (lines.get(i).startsWith(key + "=")) { lines.remove(i); at = i; }
        }
        lines.add(at < 0 ? lines.size() : at, key + "=" + value);
    }

    /** 設定檔裡的方向；沒寫就是腳本的預設，不認得的值當 normal。 */
    String direction(String pkg) {
        String v = get(pkg);
        if (v.isEmpty()) return canAuto(pkg) ? AUTO : NORMAL;
        if (v.equals(REVERSE)) return REVERSE;
        return v.equals(AUTO) && canAuto(pkg) ? AUTO : NORMAL;
    }

    static boolean canAuto(String pkg) { return pkg.equals("com.hyread.reader.v3") || pkg.equals("tw.edu.nlpi.reader"); }

    /** 內建的閱讀 App，加上設定檔裡自己加的。 */
    List<String> apps() {
        List<String> r = new ArrayList<>(List.of(READERS));
        for (String l : lines) {
            int i = l.indexOf('=');
            if (i <= 0 || l.startsWith("#")) continue;
            String k = l.substring(0, i);
            if (k.contains(".") && !k.startsWith("org.koreader.") && !r.contains(k)) r.add(k);
        }
        return r;
    }

    String text() { return String.join("\n", lines) + "\n"; }
}
