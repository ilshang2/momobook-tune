// SRC: android/app/src/main/java/tw/momotune/EinkRow.java android/app/src/main/java/tw/momotune/PresetRules.java
package tw.momotune;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 設定表欄位的編碼、只寫有變更的欄位、情境組。 */
public class EinkRowTest {
    static void eq(Object a, Object b) { if (!java.util.Objects.equals(a, b)) throw new AssertionError("預期 " + b + "，得到 " + a); }

    static EinkRow row(String pkg, String s) { EinkRow r = new EinkRow(); r.pkg = pkg; r.fill(s); return r; }

    static void bad(String s) {
        try { row("a.b", s); } catch (RuntimeException e) { return; }
        throw new AssertionError("應該拒收：" + s);
    }

    public static void main(String[] a) {
        // 舊的五欄格式照原樣讀寫；多的欄位略過；壞的拒收，而且不會只填一半
        eq(row("a.b", "270 1 0 5 1").encode(), "270 1 0 5 1");
        eq(row("a.b", "270 1 0 5 1 9 9").encode(), "270 1 0 5 1");
        eq(new EinkRow().encode(), "-1 0 -1 -1 0");
        bad(""); bad("1 2 3 4"); bad("1 2 3 x 5");
        EinkRow half = row("a.b", "270 1 0 5 1");
        try { half.fill("300 0 2 x 0"); } catch (RuntimeException ignored) {}
        eq(half.encode(), "270 1 0 5 1");

        // 只列出有變的欄位
        EinkRow o = row("a.b", "-1 0 -1 -1 0"), r = row("a.b", o.encode());
        eq(r.changes(o), Map.of());
        r.setDpi(330);
        eq(r.changes(o), Map.of("app_dpi", 330, "is_dpi_setting", 1));
        eq(r.effectiveDpi(), 330);
        eq(o.effectiveDpi(), -1);
        r.dpiOriginal(o);
        eq(r.changes(o), Map.of());

        // 只設全刷間隔：開關要打開，刷新仍跟隨全域
        r.setFreq(5);
        eq(r.encode(), "-1 0 -1 5 1");
        eq(r.describe(), "每 5 次更新全刷");
        // 刷新改回原廠時，全刷間隔還在，開關不能關
        r.setRefresh(2);
        r.refreshOriginal(o);
        eq(r.encode(), "-1 0 -1 5 1");
        r.freqOriginal(o);
        eq(r.encode(), o.encode());
        eq(row("a.b", "300 1 2 10 1").describe(), "快速・每 10 次更新全刷・DPI 300");

        // 內建組：不改 DPI、不用會停住的模式、可以還原
        List<PresetRules.Custom> c = new ArrayList<>();
        eq(PresetRules.names(c).length, PresetRules.builtInCount());
        eq(PresetRules.names(c)[0], "小說");
        for (int i = 0; i < PresetRules.builtInCount(); i++) {
            EinkRow p = row("a.b", "270 1 -1 -1 0");
            eq(PresetRules.apply(p, i, c), true);
            eq(p.dpi, 270);
            eq(PresetRules.rowOk(p.encode()), true);
            eq(p.freq > 0 && p.refreshOn == 1, true);
            EinkRow k = row("org.koreader.launcher", "300 1 -1 0 1");
            eq(PresetRules.apply(k, i, c), true);
            eq(k.freq, 0);
        }
        EinkRow same = row("a.b", "270 1 -1 -1 0");
        eq(PresetRules.apply(same, -1, c), false);
        eq(PresetRules.apply(same, PresetRules.builtInCount(), c), false);
        eq(same.encode(), "270 1 -1 -1 0");

        // 自訂組：儲存、同名取代、存檔來回、KOReader 不動全刷間隔、上限
        eq(PresetRules.put(c, "睡前", "330 1 0 5 1"), true);
        eq(PresetRules.put(c, "睡前", "360 1 0 20 1"), true);
        eq(c.size(), 1);
        eq(PresetRules.put(c, "停住", "-1 0 4 5 1"), false);
        c = PresetRules.parse(PresetRules.format(c));
        eq(c.get(0).name + "|" + c.get(0).row, "睡前|360 1 0 20 1");
        int idx = PresetRules.builtInCount();
        eq(PresetRules.names(c)[idx], "睡前");
        eq(PresetRules.apply(same, idx, c), true);
        eq(same.encode(), "360 1 0 20 1");
        EinkRow k = row("org.koreader.launcher", "300 1 -1 0 1");
        PresetRules.apply(k, idx, c);
        eq(k.encode(), "360 1 0 0 1");
        for (int i = 0; i < 20; i++) PresetRules.put(c, "n" + i, "-1 0 0 5 1");
        eq(c.size(), PresetRules.MAX_CUSTOM);
        eq(PresetRules.parse("壞\t1 2\n沒有分隔\n\t1 0 0 5 1\n好\t-1 0 2 5 1\n").size(), 1);

        eq(PresetRules.cleanName("  a\tb\n "), "a b");
        eq(PresetRules.cleanName("小說"), null);
        eq(PresetRules.cleanName(" \n"), null);
        eq(PresetRules.cleanName("一二三四五六七八九十十一十二"), "一二三四五六七八九十十一");
        System.out.println("EinkRowTest OK");
    }
}
