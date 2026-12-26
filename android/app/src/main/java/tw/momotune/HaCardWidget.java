package tw.momotune;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.view.View;
import android.widget.RemoteViews;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

/**
 * 「HA 狀態卡」桌面小工具：顯示 ha-report.sh 定期送來的一張文字卡（例如畜舍溫溼度）。
 * App 本身不連網、不存權杖；資料由 root 腳本用
 *   am broadcast -n tw.momotune/.HaCardWidget -a tw.momotune.HA_CARD --es title … --es body … --es time …
 * 送進來（body 用 | 分行、兩個全形空白分左右欄），這裡只負責存下最後一筆並畫出來。
 */
public class HaCardWidget extends AppWidgetProvider {
    static final String ACTION = "tw.momotune.HA_CARD";

    @Override public void onReceive(Context c, Intent i) {
        if (ACTION.equals(i.getAction())) {
            SharedPreferences.Editor e = c.getSharedPreferences("hacard", Context.MODE_PRIVATE).edit();
            // stale＝HA 連不上：從 HA 來的資料（狀態卡、留言）保留上一次的，其他是裝置自己的，照常更新
            boolean stale = i.getBooleanExtra("stale", false);
            if (!stale) for (String k : new String[]{"title", "body", "time", "message"}) if (i.hasExtra(k)) e.putString(k, i.getStringExtra(k));
            for (String k : new String[]{"weather", "battery", "holiday", "r7", "r30", "next"}) if (i.hasExtra(k)) e.putString(k, i.getStringExtra(k));
            if (stale || i.hasExtra("stale") || i.hasExtra("title")) e.putBoolean("stale", stale);
            if (!stale && i.hasExtra("time")) e.putLong("time_at", System.currentTimeMillis());
            if (i.hasExtra("streak")) e.putInt("streak", i.getIntExtra("streak", 0));
            if (i.hasExtra("cap")) e.putInt("cap", i.getIntExtra("cap", 100));
            e.commit();
            if (i.getBooleanExtra("standby", false)) {
                try { Standby.render(c); } catch (Exception ex) { android.util.Log.e("momotune", "待機圖", ex); }
            }
            DashAlarm.powerCheck(c);
            refresh(c);
            return;
        }
        super.onReceive(c, i);
    }

    /** 用目前存下的資料重畫桌面上所有狀態卡（改每日目標、借書清單後呼叫）。 */
    static void refresh(Context c) {
        AppWidgetManager m = AppWidgetManager.getInstance(c);
        int[] ids = m.getAppWidgetIds(new ComponentName(c, HaCardWidget.class));
        if (ids != null && ids.length > 0) draw(c, m, ids);
    }

    /** 狀態卡的時間文字；HA 連不上時是「資料停在 HH:MM」，不是今天的資料連日期一起寫。 */
    static String dataTime(SharedPreferences p, String prefix) {
        if (!p.getBoolean("stale", false) && p.getString("title", "").isEmpty()) return ""; // 沒有設定狀態卡
        long at = p.getLong("time_at", 0);
        LocalDate d = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate();
        String day = at == 0 || d.equals(LocalDate.now()) ? "" : d.getMonthValue() + "/" + d.getDayOfMonth() + " ";
        return StandbyLayout.dataTime(p.getBoolean("stale", false), p.getString("time", ""), day, prefix);
    }

    /** 開頭是 ! 的項目（超過警示值）用紅色粗體；? 是感測器離線，用灰字加「離線」。 */
    private static void add(android.text.SpannableStringBuilder b, String item) {
        StandbyLayout.Item it = new StandbyLayout.Item(item);
        int st = b.length();
        b.append(it.text());
        if (!it.alert && !it.offline) return;
        b.setSpan(new android.text.style.ForegroundColorSpan(it.alert ? 0xFFC82828 : 0xFF777777), st, b.length(), 0);
        if (it.alert) b.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, b.length(), 0);
    }

    /** 借書到期一行：「《書名》剩 3 天　《書名》今天到期」。 */
    private static String dueLine(List<DueItem> l, LocalDate today) {
        StringBuilder b = new StringBuilder();
        for (DueItem i : l) b.append(b.length() > 0 ? "　" : "").append("《").append(i.shortTitle(l.size() > 1 ? 8 : 16)).append("》").append(i.left(today));
        return b.toString();
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) { draw(c, m, ids); }

    private static void draw(Context c, AppWidgetManager m, int[] ids) {
        SharedPreferences p = c.getSharedPreferences("hacard", Context.MODE_PRIVATE);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.ha_card);
        String msg = p.getString("message", ""), title = p.getString("title", "");
        if (title.isEmpty()) title = "HA 狀態卡";
        if (msg.isEmpty()) {
            v.setTextViewText(R.id.title, title);
        } else {
            android.text.SpannableStringBuilder t = new android.text.SpannableStringBuilder(title + "　");
            int st = t.length();
            t.append("📌 ").append(msg);
            t.setSpan(new android.text.style.ForegroundColorSpan(0xFFC82828), st, t.length(), 0);
            t.setSpan(new android.text.style.RelativeSizeSpan(0.8f), st, t.length(), 0);
            v.setTextViewText(R.id.title, t);
        }
        // body 每行用 | 分隔，一行裡用兩個全形空白分成左右兩欄，分別放進兩個 TextView 才會對齊
        android.text.SpannableStringBuilder left = new android.text.SpannableStringBuilder(), right = new android.text.SpannableStringBuilder();
        for (String line : p.getString("body", "等待閱讀器送來第一筆資料（可能要等十幾分鐘）").split("\\|")) {
            String[] col = line.split("　　", 2);
            if (left.length() > 0) { left.append('\n'); right.append('\n'); }
            add(left, col[0].trim());
            add(right, col.length > 1 ? col[1].trim() : "");
        }
        v.setTextViewText(R.id.body, left);
        v.setTextViewText(R.id.body2, right);
        String t = dataTime(p, "更新 ");
        v.setTextViewText(R.id.time, t);
        String r7 = p.getString("r7", "");
        if (!r7.isEmpty()) {
            String[] d = r7.split(",");
            int today = 0, week = 0;
            for (int k = 0; k < d.length; k++) { int n = 0; try { n = Integer.parseInt(d[k].trim()); } catch (NumberFormatException ignored) {} week += n; if (k == d.length - 1) today = n; }
            int streak = p.getInt("streak", 0);
            int goal = p.getInt("goal", 30);
            String g = goal <= 0 ? "" : today >= goal ? "（達成目標）" : "／目標 " + goal;
            v.setTextViewText(R.id.reading, "今日閱讀 " + today + " 分" + g + "　近 7 天 " + week + " 分" + (streak > 1 ? "　連續 " + streak + " 天" : ""));
            // 桌面小工具格子高度有限，第 4 行以後的閱讀列會被切掉：右上角也放一份簡短版
            String sh = "閱讀 " + today + (goal > 0 ? "/" + goal : "") + " 分" + (goal > 0 && today >= goal ? " ✓" : "");
            v.setTextViewText(R.id.time, t.isEmpty() ? sh : sh + " · " + dataTime(p, ""));
        }
        // 借書到期最多 3 本：3 天內與逾期的放在狀態卡上面（格子再矮也看得到），其餘放最下面；沒有登記就不佔位
        LocalDate today = LocalDate.now();
        List<DueItem> due = DueStore.load(c), hot = new ArrayList<>(), later = new ArrayList<>();
        for (DueItem i : due.subList(0, Math.min(3, due.size()))) (i.urgent(today) ? hot : later).add(i);
        v.setTextViewText(R.id.due_hot, hot.isEmpty() ? "" : "⚠ " + dueLine(hot, today));
        v.setViewVisibility(R.id.due_hot, hot.isEmpty() ? View.GONE : View.VISIBLE);
        v.setTextViewText(R.id.due_later, dueLine(later, today));
        v.setViewVisibility(R.id.due_later, later.isEmpty() ? View.GONE : View.VISIBLE);
        for (int id : ids) m.updateAppWidget(id, v);
    }
}
