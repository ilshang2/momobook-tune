package tw.momotune;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

/**
 * 「HA 狀態卡」桌面小工具：顯示 ha-report.sh 每 5 分鐘送來的一張文字卡（例如畜舍溫溼度）。
 * App 本身不連網、不存權杖；資料由 root 腳本用
 *   am broadcast -n tw.momotune/.HaCardWidget -a tw.momotune.HA_CARD --es title … --es body … --es time …
 * 送進來（body 用 | 分行、兩個全形空白分左右欄），這裡只負責存下最後一筆並畫出來。
 */
public class HaCardWidget extends AppWidgetProvider {
    static final String ACTION = "tw.momotune.HA_CARD";

    @Override public void onReceive(Context c, Intent i) {
        if (ACTION.equals(i.getAction())) {
            SharedPreferences.Editor e = c.getSharedPreferences("hacard", Context.MODE_PRIVATE).edit();
            for (String k : new String[]{"title", "body", "time", "weather", "battery", "holiday", "r7", "r30", "message", "next"}) if (i.hasExtra(k)) e.putString(k, i.getStringExtra(k));
            if (i.hasExtra("streak")) e.putInt("streak", i.getIntExtra("streak", 0));
            if (i.hasExtra("cap")) e.putInt("cap", i.getIntExtra("cap", 100));
            e.commit();
            if (i.getBooleanExtra("standby", false)) {
                try { Standby.render(c); } catch (Exception ex) { android.util.Log.e("momotune", "待機圖", ex); }
            }
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            onUpdate(c, m, m.getAppWidgetIds(new ComponentName(c, HaCardWidget.class)));
            return;
        }
        super.onReceive(c, i);
    }

    /** 開頭是 ! 的項目（超過警示值）用紅色粗體。 */
    private static void add(android.text.SpannableStringBuilder b, String item) {
        if (!item.startsWith("!")) { b.append(item); return; }
        int st = b.length();
        b.append(item.substring(1));
        b.setSpan(new android.text.style.ForegroundColorSpan(0xFFC82828), st, b.length(), 0);
        b.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), st, b.length(), 0);
    }

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        SharedPreferences p = c.getSharedPreferences("hacard", Context.MODE_PRIVATE);
        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.ha_card);
        String msg = p.getString("message", "");
        if (msg.isEmpty()) {
            v.setTextViewText(R.id.title, p.getString("title", "HA 狀態卡"));
        } else {
            android.text.SpannableStringBuilder t = new android.text.SpannableStringBuilder(p.getString("title", "HA 狀態卡") + "　");
            int st = t.length();
            t.append("📌 ").append(msg);
            t.setSpan(new android.text.style.ForegroundColorSpan(0xFFC82828), st, t.length(), 0);
            t.setSpan(new android.text.style.RelativeSizeSpan(0.8f), st, t.length(), 0);
            v.setTextViewText(R.id.title, t);
        }
        // body 每行用 | 分隔，一行裡用兩個全形空白分成左右兩欄，分別放進兩個 TextView 才會對齊
        android.text.SpannableStringBuilder left = new android.text.SpannableStringBuilder(), right = new android.text.SpannableStringBuilder();
        for (String line : p.getString("body", "等待閱讀器送來第一筆資料（最多 5 分鐘）").split("\\|")) {
            String[] col = line.split("　　", 2);
            if (left.length() > 0) { left.append('\n'); right.append('\n'); }
            add(left, col[0].trim());
            add(right, col.length > 1 ? col[1].trim() : "");
        }
        v.setTextViewText(R.id.body, left);
        v.setTextViewText(R.id.body2, right);
        String t = p.getString("time", "");
        v.setTextViewText(R.id.time, t.isEmpty() ? "" : "更新 " + t);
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
            v.setTextViewText(R.id.time, t.isEmpty() ? sh : sh + " · " + t);
        }
        for (int id : ids) m.updateAppWidget(id, v);
    }
}
