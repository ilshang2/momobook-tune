// SRC: PanelLogic.java PanelKeys.java RootShell.java
package tw.momotune;

import java.util.List;
import java.util.Set;

public class PanelTest {
    static void eq(Object want, Object got) {
        if (!want.equals(got)) throw new AssertionError("預期 " + want + "，得到 " + got);
    }

    public static void main(String[] a) throws Exception {
        events();
        gesture();
        services();
        keys();
        shell();
        System.out.println("OK");
    }

    static void events() {
        Set<String> ime = Set.of("my.ime");
        PanelLogic l = new PanelLogic("tw.momotune");
        eq(false, l.onWindow("a", "a.Main", ime));           // 第一個 App 不算切換
        eq(false, l.onWindow("a", "a.Dialog", ime));
        eq(false, l.onWindow("my.ime", "x", ime));
        eq(false, l.onWindow("com.android.systemui", "x", ime));
        eq(false, l.onWindow("tw.momotune", "android.widget.FrameLayout", ime));   // 自己的面板
        eq(false, l.onWindow(null, null, ime));
        eq("a", l.current());
        eq(true, l.onWindow("b", null, ime));
        eq(false, l.onWindow("b", "b.X", ime));
        eq(true, l.onWindow("c", "c.X", ime));
        eq(true, l.onWindow("a", "a.Main", ime));
        eq(List.of("c", "b"), l.recent());
        eq(true, l.onWindow("tw.momotune", "tw.momotune.MainActivity", ime));
        eq(List.of("a", "c", "b"), l.recent());
        l.onWindow("a", "a.Main", ime);
        eq(false, l.onWindow("tw.momotune", "android.app.AlertDialog", ime));
        eq(true, l.onWindow("tw.momotune", "io.github.ilshang2.hyreadbatch.app.MainActivity", ime));   // 登入助手的頁面
        eq(List.of("a", "c", "b"), l.recent());
        for (int i = 0; i < 50; i++) l.onWindow("p" + i, null, ime);
        eq(true, l.recent().size() <= 12);

        PanelLogic t = new PanelLogic("x");
        eq(400L, t.refreshDelay(0));       // 開機後第一次不必等
        t.onRefreshed(1000);
        eq(2400L, t.refreshDelay(1100));
        eq(400L, t.refreshDelay(3400));
    }

    static void gesture() {
        eq(true, PanelLogic.opens(0, 3, true, true, 10));     // 點一下
        eq(false, PanelLogic.opens(0, 3, true, false, 10));   // 還沒放開
        eq(true, PanelLogic.opens(-30, 5, true, false, 10));  // 右緣往左滑
        eq(false, PanelLogic.opens(30, 5, true, true, 10));
        eq(true, PanelLogic.opens(30, 5, false, false, 10));
        eq(false, PanelLogic.opens(-30, 80, true, true, 10)); // 直向滑過
        eq(330, PanelLogic.dpi(-1, 300, true));
        eq(270, PanelLogic.dpi(-1, 300, false));
        eq(330, PanelLogic.dpi(310, 300, true));
        eq(540, PanelLogic.dpi(540, 300, true));
        eq(240, PanelLogic.dpi(240, 300, false));
    }

    static void services() {
        String me = "tw.momotune/tw.momotune.PanelService", other = "x.y/.S$1:z.w/z.w.T";
        eq(me, PanelLogic.add(null, me));
        eq(me, PanelLogic.add("null", me));
        eq(other + ":" + me, PanelLogic.add(other, me));
        eq(other + ":tw.momotune/.PanelService", PanelLogic.add(other + ":tw.momotune/.PanelService", me));
        eq(other, PanelLogic.remove("x.y/.S$1:tw.momotune/.PanelService:z.w/z.w.T:" + me, me));
        eq("", PanelLogic.remove(me, me));
        eq(true, PanelLogic.enabled("tw.momotune/.PanelService", me));
        eq(false, PanelLogic.enabled("tw.momotune.x/tw.momotune.PanelService", me));
        eq("'a'\\''b$'", PanelLogic.quote("a'b$"));
    }

    static void keys() {
        PanelKeys k = new PanelKeys("# 註解\r\na.b=normal\r\ntw.edu.nlpi.reader=auto # x\nlong_press_ms=800\na.b=reverse\norg.koreader.launcher=reverse\n\n");
        eq("reverse", k.get("a.b"));
        eq("auto", k.direction("tw.edu.nlpi.reader"));
        eq("auto", k.direction("com.hyread.reader.v3"));
        eq("normal", k.direction("com.readmoo.mooreader.v2"));
        k.set("a.b", "auto");
        eq("normal", k.direction("a.b"));      // 不支援 auto 的 App
        k.set("fast_tap", "1");
        eq("# 註解\na.b=auto\ntw.edu.nlpi.reader=auto # x\nlong_press_ms=800\norg.koreader.launcher=reverse\nfast_tap=1\n", k.text());
        eq(6, k.apps().size());
        eq("a.b", k.apps().get(5));
        eq("", new PanelKeys("").get("x"));
        try { k.set("a b", "x"); } catch (IllegalArgumentException ok) { return; }
        throw new AssertionError("應該拒絕");
    }

    static void shell() throws Exception {
        RootShell.Result r = RootShell.run(20000, "sh", "-c", "echo hi; echo err >&2; exit 3");
        eq(3, r.code); eq("hi\nerr", r.out.replace("\r", "")); eq(false, r.ok());
        r = RootShell.run(30000, "sh", "-c", "i=0; while [ $i -lt 9000 ]; do echo 0123456789012345678901234567890123456789; i=$((i+1)); done");
        eq(true, r.ok()); eq(true, r.out.length() > 200000);      // 比管道緩衝區大也不會卡住
        long t = System.nanoTime();
        r = RootShell.run(1500, "sh", "-c", "echo begin; exec sleep 25");
        eq(true, r.timeout); eq(false, r.ok());
        eq(true, System.nanoTime() - t < 15_000_000_000L);
        try { RootShell.run(1000, "no-such-su"); } catch (java.io.IOException ok) { return; }
        throw new AssertionError("應該失敗");
    }
}
