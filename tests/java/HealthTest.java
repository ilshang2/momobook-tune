// SRC: android/app/src/main/java/tw/momotune/HealthFilter.java android/app/src/main/java/tw/momotune/HealthReport.java android/app/src/main/java/tw/momotune/HealthLogic.java android/app/src/main/java/tw/momotune/CompatLogic.java
package tw.momotune;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 健康報告：去識別化、判斷規則、版本比較。測試用的位址與序號都是假的。 */
public class HealthTest {
    static void eq(Object want, Object got) { if (!java.util.Objects.equals(want, got)) throw new AssertionError("要 " + want + "，得到 " + got); }
    static void yes(boolean b, String m) { if (!b) throw new AssertionError(m); }

    static void hidden(String s, String secret) {
        String r = HealthFilter.text(s);
        yes(!r.contains(secret), "沒有遮掉：" + s + " → " + r);
        yes(r.contains(HealthFilter.MASK), "沒有標示已隱藏：" + r);
    }
    static void kept(String s) { eq(s, HealthFilter.text(s)); }

    public static void main(String[] a) {
        filter(); report(); logic(); versions();
        System.out.println("HealthTest OK");
    }

    static void filter() {
        hidden("wlan0 02:00:5e:10:00:fe up", "5e:10");
        hidden("addr 02-00-5E-10-00-FE", "5E-10");
        hidden("inet 192.0.2.15/24", "192.0.2.15");
        hidden("192.0.2.15", "192");
        hidden("inet6 2001:db8:0:1:2:3:4:5", "2001");
        hidden("gw fe80::1%wlan0 dev", "fe80");
        hidden("位址2001:db8::7", "db8");
        hidden("SSID: \"My Home\" rssi=-40", "My Home");
        hidden("ssid=Cafe_5G", "Cafe");
        hidden("serialno=XY12", "XY12");
        hidden("Authorization: Bearer abc.def", "abc.def");
        hidden("token：短權杖", "短權杖");
        hidden("看 http://ha.example.lan:8123/api?x=1 這裡", "example");
        hidden("寄到 someone@example.com", "someone");
        hidden("eyJhbGciOi.eyJpc3MiOi.c2lnbmF0", "eyJ");
        hidden("0123456789abcdef0123456789abcdef", "0123456789");
        hidden("裝置 ZZ001122334455667 接上", "ZZ0011");
        // 不能誤傷
        kept("MOMO_EPD108_A06_T111_V05");
        kept("com.android.systemui.moan.eink.EinkSettingsActivity");
        kept("arm64-v8a、armeabi-v7a、armeabi");
        kept("s2idle [deep] lite ultra");
        kept("2026-12-26 08:30:15");
        kept("可用 1234 MB／共 25600 MB");
        kept("android.permission.WRITE_SECURE_SETTINGS");
        kept("momotune-keys.sh momotune-fast.sh momobook-ha.sh");
        eq(null, HealthFilter.text(null));
        // 四段版本號不是 IP，但權杖還是要遮
        eq("8.154.0.100", HealthFilter.version("8.154.0.100"));
        eq("153.0.8010.37", HealthFilter.version("153.0.8010.37"));
        yes(!HealthFilter.version("ssid=Cafe").contains("Cafe"), "不像版本的字串要走一般規則");
        for (String k : new String[]{"ro.serialno", "序號", "Wi-Fi MAC", "SSID", "HA token", "android_id", "PIN"}) yes(HealthFilter.secretKey(k), k);
        for (String k : new String[]{"韌體", "Magisk", "ZRAM 裝置", "自動調光"}) yes(!HealthFilter.secretKey(k), k);
    }

    static void report() {
        HealthReport r = new HealthReport("2026-12-26 08:00");
        r.section("裝置").add("韌體", null, HealthReport.Level.WARN);
        r.add("空白", "  ");
        r.add("序號", "ZZ001122334455667");
        r.add("其他", "連到 192.0.2.7", HealthReport.Level.DANGER);
        r.addVersion("Kindle", "8.154.0.100", "（他人回報）", HealthReport.Level.INFO);
        String t = r.toText(), m = r.toMap().toString();
        yes(t.contains("韌體：未知") && t.contains("空白：未知"), "缺值要顯示未知");
        eq(0, r.count(HealthReport.Level.WARN)); // 未知不能算成警告或正常
        eq(1, r.count(HealthReport.Level.DANGER));
        for (String s : new String[]{t, m}) yes(!s.contains("ZZ0011") && !s.contains("192.0.2.7"), "報告含私人資料");
        yes(t.contains("Kindle：8.154.0.100（他人回報）"), t);
        yes(m.contains("value=unknown"), m);
    }

    static HealthLogic.Home h(String p, boolean sys) { return new HealthLogic.Home(p, sys); }

    static void logic() {
        Map<String, String> p = HealthLogic.props("[ro.a]: [x [1]]\r\n[ro.empty]: []\nnoise\n[persist.debug.moanlog]: [true]\n");
        eq("x [1]", p.get("ro.a")); eq(null, p.get("ro.empty")); eq("true", p.get("persist.debug.moanlog"));
        eq(1572860L, HealthLogic.meminfo("MemTotal:  1 kB\nSwapTotal:   1572860 kB\n", "SwapTotal"));
        eq(-1L, HealthLogic.meminfo("", "SwapTotal"));

        String v05 = "MOMO_EPD108_A06_T111_V05";
        yes(HealthLogic.model(v05).startsWith("彩色") && HealthLogic.model(v05).contains("推測"), "A06");
        yes(HealthLogic.model("MOMO_EPD108_A03_T111_V05").startsWith("黑白"), "A03");
        eq(null, HealthLogic.model(null)); eq(null, HealthLogic.model("RK3566 A064"));
        yes(HealthLogic.verified(v05), "V05");
        for (String f : new String[]{null, "", "MOMO_EPD108_A06_T114_V06", "MOMO_EPD108_A03_T111_V05", "MOMO_EPD108_A06_T1_V051", "MOMO_EPD108_A06"})
            yes(!HealthLogic.verified(f), "不該算已測：" + f);

        HealthLogic.Home fb = h("com.android.settings", true), x = h("app.a", false), y = h("app.b", false), s = h("com.sys.home", true);
        eq(HealthReport.Level.DANGER, HealthLogic.homeLevel(List.of(x, y, fb)));
        eq(HealthReport.Level.WARN, HealthLogic.homeLevel(List.of(x, s)));
        eq(HealthReport.Level.OK, HealthLogic.homeLevel(List.of(x, fb)));
        eq(null, HealthLogic.homeVerdict(List.of())); // 查不到桌面＝未知，不說沒問題

        Map<String, Boolean> on = new LinkedHashMap<>();
        on.put("音量鍵翻頁", true); on.put("翻頁加速", false);
        eq(0, HealthLogic.conflicts(List.of("other"), on).size());
        String c = HealthLogic.conflicts(List.of("local.momobook.dashboard"), on).get(0);
        yes(c.contains("音量鍵翻頁") && !c.contains("翻頁加速"), c);
        eq(1, HealthLogic.scriptConflicts(List.of("momotune-keys.sh", "momo-keys.sh", "momo-gesture.sh")).size());
    }

    static void versions() {
        eq(new ArrayList<>(), CompatLogic.parts("beta"));
        yes(CompatLogic.compare("2.10", "2.9") > 0, "要用數字比，不是字串");
        eq(0, CompatLogic.compare("v2026.07.1", "2026.7.1"));
        eq(0, CompatLogic.compare("1.2", "1.2.0"));
        yes(CompatLogic.compare("6.2.3.202611250929", "6.2.3.99999999999999999999") < 0, "大數字");
        eq(0, CompatLogic.compareTo("153.0.8010.37-abc", "153"));
        yes(CompatLogic.compareTo("154.0", "153") > 0, "較新");
        yes(CompatLogic.compareTo("2026", "2026.07.1") < 0, "段數不足");
        yes(!CompatLogic.judge("3.2.5", "", 24, 30).warn && CompatLogic.judge("3.2.5", "", 24, 30).text.contains("無法比對"), "沒有紀錄");
        yes(CompatLogic.judge("1", "", 31, 30).warn, "Android 太舊");
        yes(!CompatLogic.judge("0.12.26", "0.12.26", 26, 30).warn, "相同");
        yes(CompatLogic.judge("0.13", "0.12.26", 26, 30).warn && CompatLogic.judge("0.12.1", "0.12.26", 26, 30).warn, "不同要提醒");
    }
}
