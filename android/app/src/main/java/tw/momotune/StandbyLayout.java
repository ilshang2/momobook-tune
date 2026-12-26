// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.ArrayList;
import java.util.List;

/**
 * 待機儀表板與狀態卡的排版計算：不依賴 Android，量字寬由外面傳入，方便在電腦上測試。
 * 原則：放不下先換短寫法，再縮小字，最後才截斷文字；數字絕不互相重疊。
 */
final class StandbyLayout {
    static final int W = 1264, H = 1680, X = 80;
    /** 底部更新時間列的橫線在 H-150，內容只能畫到這裡。 */
    static final float LIMIT = H - 150 - 12;
    /** 同一列兩段字之間至少留這麼寬。 */
    static final float GAP = 24;

    private StandbyLayout() {}

    interface Measure { float width(String s, float size, boolean bold); }

    // ───────── 單行文字 ─────────

    static final class Fit {
        final String s; final float size;
        Fit(String s, float size) { this.s = s; this.size = size; }
    }

    /** 先縮小字（最小到 size×minScale），還放不下才從後面截斷加「…」。 */
    static Fit fit(String s, float size, float minScale, float width, boolean bold, Measure m) {
        for (float k = 1; k >= minScale - 0.001f; k -= 0.05f)
            if (m.width(s, size * k, bold) <= width) return new Fit(s, size * k);
        float z = size * minScale;
        return new Fit(ellipsize(s, z, width, bold, m), z);
    }

    static String ellipsize(String s, float size, float width, boolean bold, Measure m) {
        if (m.width(s, size, bold) <= width) return s;
        int n = s.codePointCount(0, s.length());
        while (n > 0) {
            String t = s.substring(0, s.offsetByCodePoints(0, --n)) + "…";
            if (m.width(t, size, bold) <= width) return t;
        }
        return "";
    }

    /** 左右各一段字：從寫法清單（長到短）挑出放得下的最長組合；都放不下就用最短的並截斷左邊。 */
    static String[] pair(String[] left, String[] right, float size, float width, Measure m) {
        for (int sum = 0; sum <= left.length + right.length - 2; sum++)
            for (int j = Math.min(sum, right.length - 1); j >= 0; j--) {
                int i = sum - j;
                if (i >= left.length) continue;
                float r = m.width(right[j], size, false);
                if (m.width(left[i], size, false) + r + (r > 0 ? GAP : 0) <= width) return new String[]{left[i], right[j]};
            }
        String r = ellipsize(right[right.length - 1], size, width, false, m);
        return new String[]{ellipsize(left[left.length - 1], size, Math.max(0, width - m.width(r, size, false) - GAP), false, m), r};
    }

    // ───────── 閱讀列 ─────────

    /** 閱讀列的三段字；goal／sub 是空字串＝放不下，不畫。 */
    static final class Reading {
        String head, goal, sub;
        float headSize, goalSize, subSize, headX, goalX, subX;
    }

    static String hm(int min) {
        return min < 60 ? min + " 分" : (min / 60) + " 小時" + (min % 60 > 0 ? " " + (min % 60) + " 分" : "");
    }

    /** 小時取到小數一位：750 分 → 12.5 小時。 */
    static String hours(int min) {
        if (min < 60) return min + " 分";
        int t = Math.round(min / 6f);
        return t / 10 + (t % 10 > 0 ? "." + t % 10 : "") + " 小時";
    }

    static Reading reading(int today, int week, int streak, int goal, float left, float right, Measure m) {
        String[] heads = {"今日閱讀 " + hm(today), "今日閱讀 " + today + " 分", "今日 " + today + " 分"};
        int[] headCost = {0, 1, 3};
        String[] goals = goal <= 0 ? new String[]{""}
                : today >= goal ? new String[]{"達成 " + goal + " 分目標", "達成目標", "✓", ""}
                : new String[]{"目標 " + goal + " 分", "／" + goal + " 分", ""};
        String s1 = "近 7 天 ", h = hours(week);
        List<String> subs = new ArrayList<>();
        List<Integer> subCost = new ArrayList<>();
        if (streak > 1) {
            add(subs, subCost, s1 + hm(week) + "　連續 " + streak + " 天", 0);
            add(subs, subCost, s1 + h + "　連續 " + streak + " 天", 1);
            add(subs, subCost, "7 天 " + h + "・連續 " + streak + " 天", 2);
            add(subs, subCost, "7 天 " + h + "・連 " + streak + " 天", 3);
        }
        int drop = streak > 1 ? 30 : 0; // 拿掉整個項目比換短寫法差很多
        add(subs, subCost, s1 + hm(week), drop);
        add(subs, subCost, s1 + h, drop + 1);
        add(subs, subCost, "7 天 " + h, drop + 2);
        add(subs, subCost, "", 60);

        for (float k = 1; ; k -= 0.1f) {
            Reading best = null; int bestCost = Integer.MAX_VALUE;
            for (int i = 0; i < heads.length; i++) for (int j = 0; j < goals.length; j++) for (int n = 0; n < subs.size(); n++) {
                boolean noGoal = goal > 0 && goals[j].isEmpty();
                int cost = headCost[i] + (noGoal ? 20 : j) + subCost.get(n);
                if (cost >= bestCost) continue;
                Reading r = place(heads[i], goals[j], subs.get(n), k, left, right, m);
                if (r != null) { best = r; bestCost = cost; }
            }
            if (best != null) return best;
            if (k < 0.35f) { // 理論上不會到這裡：連最短標題都放不下就只留標題
                Reading r = new Reading();
                r.headX = left; r.headSize = 64 * k; r.head = ellipsize(heads[2], r.headSize, right - left, true, m);
                r.goal = r.sub = "";
                return r;
            }
        }
    }

    private static void add(List<String> s, List<Integer> c, String v, int cost) { s.add(v); c.add(cost); }

    private static Reading place(String head, String goal, String sub, float k, float left, float right, Measure m) {
        Reading r = new Reading();
        r.head = head; r.goal = goal; r.sub = sub;
        r.headSize = 64 * k; r.goalSize = 40 * k; r.subSize = 44 * k;
        r.headX = left;
        float end = left + m.width(head, r.headSize, true);
        if (!goal.isEmpty()) { r.goalX = end + GAP; end = r.goalX + m.width(goal, r.goalSize, false); }
        r.subX = sub.isEmpty() ? right : right - m.width(sub, r.subSize, false);
        return end + (sub.isEmpty() ? 0 : GAP) <= r.subX ? r : null;
    }

    // ───────── 直向版面 ─────────

    /** 各區塊的座標。*Y 是文字基線，*Top／*Bottom 是框線位置。 */
    static final class Plan {
        float weatherY, lineY, titleY, boxTop, boxBottom, firstRowY, rowH, scale;
        float readY, chartTop, chartH, dueTop, end;
        /** 實際畫得下的狀態卡列數、到期書本數；chart＝閱讀長條圖畫得下。 */
        int rows, due;
        boolean chart;
    }

    static final float DUE_ROW = 62;
    private static final float[] G = {1, .93f, .87f, .8f, .75f}, ROW = {100, 90, 80, 72, 62}, CHART = {140, 110, 90, 70, 60};

    /**
     * 決定每個區塊放哪裡。沒有到期書時跟原本版面一樣；放不下時依序：
     * 壓縮間距與長條圖 → 少列幾本到期書（至少留 1 本）→ 不畫長條圖 → 少列幾行狀態卡。
     */
    static Plan plan(boolean message, boolean weather, boolean card, int rows, boolean reading, int due) {
        Plan p;
        int least = Math.min(due, 1);
        for (int n = due; n >= least; n--)
            for (int s = 0; s <= (n == least ? 4 : 3); s++)
                if ((p = at(message, weather, card, rows, reading, true, n, s)).end <= LIMIT) return p;
        for (int s = 0; s <= 4; s++)
            if ((p = at(message, weather, card, rows, reading, false, least, s)).end <= LIMIT) return p;
        for (int r = rows - 1; r > 0; r--)
            if ((p = at(message, weather, card, r, reading, false, least, 4)).end <= LIMIT) return p;
        return at(message, weather, card, Math.min(rows, 1), reading, false, least, 4);
    }

    private static Plan at(boolean message, boolean weather, boolean card, int rows, boolean reading, boolean chart, int due, int s) {
        Plan p = new Plan();
        p.rows = rows; p.due = due; p.chart = chart && reading;
        float g = G[s], y = 430 + (message ? 90 : 0);
        p.weatherY = y;
        if (weather) y += 40;
        p.lineY = y + 10;
        y += 120 * g;
        p.rowH = Math.min(ROW[s], message ? 92 : 100);
        p.scale = Math.min(1, p.rowH / 92);
        if (card) {
            p.titleY = y;
            p.boxTop = y + 50;
            p.firstRowY = p.boxTop + 40 * g + p.rowH * .7f;
            p.boxBottom = y = p.boxTop + 40 * g + p.rowH * Math.max(rows, 1);
        }
        if (reading) {
            p.readY = y + 105 * g;
            y = p.readY + 20;
            if (p.chart) {
                p.chartTop = p.readY + Math.max(60, 70 * g);
                p.chartH = Math.min(CHART[s], message ? 110 : 140);
                y = p.chartTop + p.chartH + 60;
            }
        }
        if (due > 0) { p.dueTop = y + 24; y = p.dueTop + DUE_ROW * due; }
        p.end = y;
        return p;
    }

    // ───────── 狀態卡項目 ─────────

    /** 狀態卡的一個項目：「!溫度 35°C」＝警示，「?溫度 —」＝感測器離線。 */
    static final class Item {
        final boolean alert, offline;
        final String label, value;

        Item(String s) {
            boolean a = false, o = false;
            s = s.trim();
            while (s.startsWith("!") || s.startsWith("?")) {
                if (s.charAt(0) == '!') a = true; else o = true;
                s = s.substring(1).trim();
            }
            int sp = s.indexOf(' ');
            alert = a; offline = o;
            label = sp > 0 ? s.substring(0, sp) : o ? s : "";
            String v = sp > 0 ? s.substring(sp + 1).trim() : o ? "" : s;
            value = !o ? v : v.isEmpty() || v.equals("—") || v.equals("離線") ? "離線" : v + " 離線";
        }

        String text() { return label.isEmpty() ? value : label + " " + value; }
    }

    /** 狀態卡裡的警示項目，例如「牧場：CO₂ 2800 ppm、VPN 斷線」；沒有就回傳空字串。資料停住（stale）不影響警示。 */
    static String alertText(String title, String body) {
        StringBuilder a = new StringBuilder();
        for (String row : body.split("\\|")) for (String it : row.split("　　")) {
            Item i = new Item(it);
            if (i.alert) a.append(a.length() > 0 ? "、" : "").append(i.text());
        }
        return a.length() == 0 ? "" : (title.isEmpty() ? "" : title + "：") + a;
    }

    /** 警示太多寫不下時整項省略（「…等 5 項」），不把數字切一半。 */
    static String shorten(String alert, float size, float width, Measure m) {
        String[] it = alert.split("、");
        String s = alert;
        for (int n = it.length - 1; n > 0 && m.width(s, size, true) > width; n--)
            s = String.join("、", java.util.Arrays.copyOf(it, n)) + " 等 " + it.length + " 項";
        return s;
    }

    /** 狀態卡右上角的時間；停住的資料如果不是今天的，連日期一起寫（day＝「12/25 」，今天的是空字串）。 */
    static String dataTime(boolean stale, String time, String day, String prefix) {
        if (stale) return time.isEmpty() ? "HA 連不上" : "資料停在 " + day + time;
        return time.isEmpty() ? "" : prefix + time;
    }
}
