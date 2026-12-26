// SRC: android/app/src/main/java/tw/momotune/StandbyLayout.java
package tw.momotune;

import java.util.Random;

/** 待機版面：文字不重疊、區塊不重疊。字寬用近似值（全形 1em、半形 0.6em），比實際字型略寬。 */
public class StandbyLayoutTest {
    static final StandbyLayout.Measure M = (s, size, bold) -> {
        float w = 0;
        for (int i = 0; i < s.length(); i++) w += s.charAt(i) < 0x2000 ? (s.charAt(i) == ' ' ? .3f : .6f) : 1;
        return w * size * (bold ? 1.03f : 1);
    };
    static final float L = 120, R = 1184;

    static void ok(boolean b, String msg) { if (!b) throw new AssertionError(msg); }
    static void eq(Object a, Object b) { ok(a.equals(b), "預期 " + b + "，得到 " + a); }

    static StandbyLayout.Reading read(int today, int week, int streak, int goal) {
        StandbyLayout.Reading r = StandbyLayout.reading(today, week, streak, goal, L, R, M);
        String at = today + "/" + week + "/" + streak + "/" + goal + " → " + r.head + "|" + r.goal + "|" + r.sub;
        float end = r.headX + M.width(r.head, r.headSize, true);
        if (!r.goal.isEmpty()) { ok(end + 20 * r.headSize / 64 <= r.goalX, "標題碰到目標：" + at); end = r.goalX + M.width(r.goal, r.goalSize, false); }
        if (!r.sub.isEmpty()) { ok(end + 20 <= r.subX, "碰到近 7 天：" + at); end = r.subX + M.width(r.sub, r.subSize, false); }
        ok(end <= R + 0.5f, "超出右邊：" + at);
        ok(r.head.contains(String.valueOf(today)) || r.head.contains(StandbyLayout.hm(today)), "今日分鐘不完整：" + at);
        return r;
    }

    static void plan(boolean msg, boolean wx, boolean card, int rows, boolean reading, int due) {
        StandbyLayout.Plan p = StandbyLayout.plan(msg, wx, card, rows, reading, due);
        String at = "msg=" + msg + " wx=" + wx + " card=" + card + " rows=" + rows + " read=" + reading + " due=" + due + " end=" + p.end;
        ok(p.end <= StandbyLayout.LIMIT, "超出底線：" + at);
        ok(due == 0 ? p.due == 0 : p.due >= 1 && p.due <= due, "到期書本數：" + at);
        ok(p.rows >= Math.min(rows, 1) && p.rows <= rows, "列數：" + at);
        float y = p.lineY;
        if (card) {
            ok(p.titleY - 66 > y, "標題壓到橫線：" + at);
            float k = p.scale, last = p.firstRowY + p.rowH * (Math.max(p.rows, 1) - 1);
            ok(p.boxTop > p.titleY + 18, "框壓到標題：" + at);
            ok(p.firstRowY - 56 * k > p.boxTop, "第一列壓到框：" + at);
            ok(p.rowH > (20 + 52) * k * .98f, "列與列重疊：" + at);
            ok(last + 20 * k < p.boxBottom, "最後一列壓到框：" + at);
            y = p.boxBottom;
        }
        if (reading) {
            ok(p.readY - 58 > y, "閱讀壓到上面：" + at);
            y = p.readY + 16;
            if (p.chart) { ok(p.chartTop - 42 >= y, "長條數字壓到標題：" + at); ok(p.chartH >= 50, "長條圖太矮：" + at); y = p.chartTop + p.chartH + 56; }
        }
        if (due > 0) ok(p.dueTop > y, "到期書壓到上面：" + at);
    }

    public static void main(String[] a) {
        // 任務指定的例子：今日 95 分、近 7 天 12.5 小時、連續 12 天、目標 120，三項都要在
        StandbyLayout.Reading r = read(95, 750, 12, 120);
        ok(r.goal.contains("120") && r.sub.contains("12.5 小時") && r.sub.contains("12 天"), "三項資訊都要在：" + r.goal + "|" + r.sub);
        // 放得下就用最長寫法
        r = read(5, 30, 0, 30);
        eq(r.head, "今日閱讀 5 分"); eq(r.goal, "目標 30 分"); eq(r.sub, "近 7 天 30 分");
        eq(read(40, 40, 0, 30).goal, "達成 30 分目標");
        eq(read(40, 40, 0, 0).goal, "");
        Random rnd = new Random(1);
        for (int i = 0; i < 20000; i++) {
            int t = rnd.nextInt(1441);
            read(t, t + rnd.nextInt(8641), rnd.nextInt(4) == 0 ? rnd.nextInt(3000) : rnd.nextInt(30), new int[]{0, 15, 30, 60, 120, 1440}[rnd.nextInt(6)]);
        }
        eq(StandbyLayout.hours(750), "12.5 小時"); eq(StandbyLayout.hours(720), "12 小時"); eq(StandbyLayout.hours(59), "59 分"); eq(StandbyLayout.hours(119), "2 小時");

        // 沒有到期書、4 列以內：座標跟 0.5.2 一樣
        StandbyLayout.Plan p = StandbyLayout.plan(false, true, true, 4, true, 0);
        eq(p.titleY, 590f); eq(p.boxTop, 640f); eq(p.firstRowY, 750f); eq(p.boxBottom, 1080f); eq(p.readY, 1185f); eq(p.chartH, 140f);
        ok(StandbyLayout.plan(false, true, true, 4, true, 3).due == 3, "一般情況要列得下 3 本");
        for (int m = 0; m < 16; m++) for (int rows = 0; rows <= 20; rows++) for (int due = 0; due <= 3; due++)
            plan((m & 1) > 0, (m & 2) > 0, (m & 4) > 0, (m & 4) > 0 ? rows : 0, (m & 8) > 0, due);

        // 單行文字、左右兩段
        ok(M.width(StandbyLayout.ellipsize("很長的書名𠮷𠮷𠮷𠮷𠮷", 44, 300, false, M), 44, false) <= 300, "截斷後仍太寬");
        eq(StandbyLayout.fit("短", 60, .6f, 500, true, M).size, 60f);
        String[] q = StandbyLayout.pair(new String[]{"待機畫面 10:00 更新，下次 10:30", "10:00 更新"}, new String[]{"電量 85% 未充電，約可用 12 天", "電量 85% 未充電"}, 44, 1104, M);
        ok(M.width(q[0], 44, false) + M.width(q[1], 44, false) + 24 <= 1104, "底部兩段重疊");

        // 狀態卡項目
        StandbyLayout.Item i = new StandbyLayout.Item("?CO₂ —");
        ok(i.offline && !i.alert, "離線旗標"); eq(i.text(), "CO₂ 離線");
        eq(new StandbyLayout.Item("?溫度 23.6°C").text(), "溫度 23.6°C 離線");
        eq(new StandbyLayout.Item("?VPN").text(), "VPN 離線");
        eq(new StandbyLayout.Item("!溫度 35°C").text(), "溫度 35°C");
        eq(new StandbyLayout.Item("正常").text(), "正常");
        eq(StandbyLayout.alertText("牧場", "!CO₂ 2800 ppm　　溫度 20°C|?濕度 —　　!VPN 斷線"), "牧場：CO₂ 2800 ppm、VPN 斷線");
        eq(StandbyLayout.alertText("牧場", "?CO₂ —"), "");
        eq(StandbyLayout.shorten("牧場：甲 1、乙 2、丙 3", 10, 1000, M), "牧場：甲 1、乙 2、丙 3");
        eq(StandbyLayout.shorten("牧場：甲 1、乙 2、丙 3", 10, 100, M), "牧場：甲 1 等 3 項");
        eq(StandbyLayout.dataTime(true, "14:05", "", "資料 "), "資料停在 14:05");
        eq(StandbyLayout.dataTime(true, "14:05", "12/25 ", "資料 "), "資料停在 12/25 14:05");
        eq(StandbyLayout.dataTime(false, "14:05", "12/25 ", "資料 "), "資料 14:05");
        System.out.println("StandbyLayoutTest OK");
    }
}
