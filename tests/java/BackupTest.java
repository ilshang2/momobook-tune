// SRC: android/app/src/main/java/tw/momotune/BackupRules.java android/app/src/main/java/tw/momotune/PresetRules.java android/app/src/main/java/tw/momotune/EinkRow.java
package tw.momotune;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 設定檔匯入：白名單、範圍、差異、原值規則。 */
public class BackupTest {
    static void eq(Object want, Object got) { if (!java.util.Objects.equals(want, got)) throw new AssertionError("要 " + want + "，得到 " + got); }
    static void yes(boolean b, String m) { if (!b) throw new AssertionError(m); }

    static Map<String, Object> file(Object settings, Object keys, Object apps) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("format", "momotune-backup"); m.put("version", 1);
        if (settings != null) m.put("settings", settings);
        if (keys != null) m.put("keys", keys);
        if (apps != null) m.put("apps", apps);
        return m;
    }

    public static void main(String[] a) {
        String row = "300 1 2 5 1", factory = "-1 0 -1 -1 0";
        yes(BackupRules.validate(null).fatal != null, "空");
        yes(BackupRules.validate(Map.of("format", "x", "version", 1)).fatal != null, "格式");
        yes(BackupRules.validate(Map.of("format", "momotune-backup", "version", 2)).fatal != null, "版本");

        // 合格的全部收下
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("root.contrast", 80); s.put("global.eink_mode", "2"); s.put("root.fast", true); s.put("reading.goal", "30");
        BackupRules.Plan p = BackupRules.validate(file(s, Map.of("app.a", "reverse", "long_press_ms", 800), Map.of("app.a", Map.of("current", row, "original", factory))));
        eq(null, p.fatal); eq(List.of(), p.rejected);
        eq("80", p.settings.get("root.contrast")); eq("1", p.settings.get("root.fast")); eq("reverse", p.keys.get("app.a"));
        eq(factory, p.apps.get("app.a")[1]);

        // 不在白名單、超出範圍、型別不對：一項都不收，也要列出來
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("root.contrast", 129); bad.put("root.dash", 99999); bad.put("reading.goal", 1.5); bad.put("global.eink_mode", 4);
        bad.put("root.fast", "1; reboot"); bad.put("ha.token", "abc"); bad.put("persist.vendor.rkcfa.decolor", 1); bad.put("root.keys", null);
        p = BackupRules.validate(file(bad, null, null));
        yes(p.settings.isEmpty() && p.isEmpty(), "不該收：" + p.settings); eq(8, p.rejected.size());
        p = BackupRules.validate(file("x", "x", List.of()));
        eq(3, p.rejected.size());
        Map<String, Object> extra = file(null, null, null); extra.put("message", "留言");
        eq(1, BackupRules.validate(extra).rejected.size());

        // 套件名與列
        for (String x : new String[]{"app", "a b.c", "a.b'; reboot", "../x.y", "a.b/c", ""}) yes(!BackupRules.pkgOk(x), x);
        for (String x : new String[]{factory, row, row + " 40 1", "0 0 14 1000 1"}) yes(BackupRules.rowOk(x), x);
        for (String x : new String[]{null, "", "300 1 2 5", "300 1 4 5 1", "300 2 2 5 1", "20 1 2 5 1", "300 1 2 1001 1", "300 1 2 5 1 x", "300  1 2 5 1", "300 1 2 5 1 5000"})
            yes(!BackupRules.rowOk(x), String.valueOf(x));
        p = BackupRules.validate(file(null, null, Map.of("app.a", Map.of("current", "300 1 4 5 1"), "app.b", Map.of("current", row, "original", "bad"), "app.c", "x")));
        eq(1, p.apps.size()); eq(null, p.apps.get("app.b")[1]); eq(3, p.rejected.size());
        Map<String, Object> many = new HashMap<>();
        for (int i = 0; i <= BackupRules.MAX_APPS; i++) many.put("app.x" + i, Map.of("current", row));
        yes(BackupRules.validate(file(null, null, many)).fatal != null, "數量上限");

        // 按鍵設定檔
        for (String[] x : new String[][]{{"app.a", "left"}, {"app.a", "normal\nx=1"}, {"long_press_ms", "10"}, {"fast_tap", "2"}, {"other", "1"}}) yes(!BackupRules.keyOk(x[0], x[1]), x[0]);
        String conf = "# 說明 a=b\napp.a=auto  # 註解\r\napp.b=normal\nbad=1\nfast_tap=0\napp.b=reverse\n";
        Map<String, String> k = BackupRules.parseKeys(conf);
        eq(Map.of("app.a", "auto", "app.b", "reverse", "fast_tap", "0"), k);

        // 自訂情境組
        Map<String, Object> pre = file(null, null, null);
        pre.put("presets", Map.of("我的小說", "270 1 0 10 1", "小說", row, "壞\t名", row, "停住", "300 1 4 5 1", "超界", "300 1 0 900 1"));
        p = BackupRules.validate(pre);
        eq(Map.of("我的小說", "270 1 0 10 1"), p.presets); eq(4, p.rejected.size());

        // 差異：一樣的不列；這台沒有的 from 是 null
        s.clear(); s.put("root.contrast", 80); s.put("root.fast", 1);
        p = BackupRules.validate(file(s, Map.of("app.a", "normal"), Map.of("app.a", Map.of("current", row), "app.b", Map.of("current", row))));
        List<BackupRules.Change> d = BackupRules.diff(p, Map.of("root.contrast", "64", "root.fast", "1"), Map.of("app.a", "normal"), Map.of(), Map.of("app.a", row));
        eq(2, d.size()); eq("root.contrast", d.get(0).key); eq("64", d.get(0).from); eq("app.b", d.get(1).key); eq(null, d.get(1).from);

        // 原值
        eq(null, BackupRules.originalFor(true, row, row, factory));
        eq(factory, BackupRules.originalFor(false, row, row, factory));
        eq("300 0 0 -1 0", BackupRules.originalFor(false, "300 0 0 -1 0", row, factory));
        eq(row, BackupRules.originalFor(false, row, row, null));

        for (String key : BackupRules.keys()) yes(!BackupRules.label(key).equals(key), key);
        System.out.println("BackupTest OK");
    }
}
