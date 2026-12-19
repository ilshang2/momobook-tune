package tw.momotune;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.icu.util.ChineseCalendar;
import java.io.File;
import java.io.FileOutputStream;
import java.util.Calendar;

/**
 * 待機儀表板：把日期、農曆、天氣、HA 狀態卡畫成 1264×1680 PNG（momoBOOK 待機圖規格）。
 * 輸出到 files/standby.png；root 腳本把它複製到 /data/mogu/，螢幕關閉時 hwcomposer 會畫出來。
 */
final class Standby {
    static final int W = 1264, H = 1680;
    private static final String[] WEEK = {"日", "一", "二", "三", "四", "五", "六"};
    private static final String[] NUM = {"", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二"};
    private static final int ACCENT = Color.rgb(200, 40, 40);

    static File render(Context c) throws Exception {
        SharedPreferences p = c.getSharedPreferences("hacard", Context.MODE_PRIVATE);
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(Color.WHITE);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(Color.BLACK);
        Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
        int x = 80;

        Calendar now = Calendar.getInstance();
        File cover = pickCover(c);
        Bitmap cb = "cover".equals(p.getString("style", "")) && cover.length() > 0
                ? android.graphics.BitmapFactory.decodeFile(cover.getPath()) : null;
        String alert = alertText(p.getString("title", ""), p.getString("body", ""));
        if (cb != null) { coverPage(cv, t, bold, p, now, cb); cb.recycle(); if (!alert.isEmpty()) alarm(cv, t, bold, alert); return save(c, b); }

        // 日期
        t.setTypeface(bold); t.setTextSize(150);
        cv.drawText((now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日", x, 230, t);
        t.setTextSize(90);
        cv.drawText("週" + WEEK[now.get(Calendar.DAY_OF_WEEK) - 1], W - x - t.measureText("週六"), 230, t);
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(52);
        cv.drawText("農曆" + lunar(now), x, 320, t);
        String hol = p.getString("holiday", "");
        if (!hol.isEmpty()) { t.setTextSize(46); cv.drawText(hol, W - x - t.measureText(hol), 320, t); }

        // HA 留言：紅底白字橫幅（電量低時改成充電提醒）
        String msg = p.getString("message", "");
        String batS = p.getString("battery", "");
        if (p.getInt("cap", 100) < 20 && batS.contains("未充電")) msg = "電量 " + p.getInt("cap", 100) + "%，請充電";
        float shift = 0;
        if (!msg.isEmpty()) {
            Paint band = new Paint(); band.setColor(ACCENT);
            cv.drawRect(0, 350, W, 440, band);
            t.setTypeface(bold); t.setTextSize(60); t.setColor(Color.WHITE);
            String m = msg.length() > 22 ? msg.substring(0, 21) + "…" : msg;
            cv.drawText(m, x, 418, t);
            t.setColor(Color.BLACK);
            shift = 90;
        }

        // 天氣
        String wx = p.getString("weather", "");
        float y = 430 + shift;
        if (!wx.isEmpty()) {
            t.setTextSize(60); t.setTypeface(bold);
            cv.drawText(wx, x, y, t);
            y += 40;
        }
        line(cv, y + 10);

        // 狀態卡
        String title = p.getString("title", "");
        String body = p.getString("body", "");
        y += 120;
        if (!title.isEmpty()) {
            Paint bar = new Paint(); bar.setColor(ACCENT);
            cv.drawRect(x, y - 70, x + 16, y + 6, bar);
            t.setTypeface(bold); t.setTextSize(78);
            cv.drawText(title, x + 40, y, t);
            String time = p.getString("time", "");
            if (!time.isEmpty()) {
                t.setTypeface(Typeface.DEFAULT); t.setTextSize(44);
                String s = "資料 " + time;
                cv.drawText(s, W - x - t.measureText(s), y, t);
            }
            y += 50;
            Paint box = new Paint(Paint.ANTI_ALIAS_FLAG); box.setStyle(Paint.Style.STROKE); box.setStrokeWidth(5); box.setColor(Color.BLACK);
            String[] lines = body.isEmpty() ? new String[0] : body.split("\\|");
            float rowH = shift > 0 ? 92 : 100, top = y, bottom = top + 40 + rowH * Math.max(lines.length, 1);
            cv.drawRoundRect(new RectF(x, top, W - x, bottom), 28, 28, box);
            float ry = top + 40 + 70;
            for (String line : lines) {
                String[] col = line.split("　　", 2);
                cell(cv, t, bold, col[0].trim(), x + 50, ry);
                if (col.length > 1) cell(cv, t, bold, col[1].trim(), W / 2f + 20, ry);
                ry += rowH;
            }
            y = bottom;
        }

        // 閱讀
        String r7 = p.getString("r7", "");
        if (!r7.isEmpty()) y = reading(cv, t, bold, r7, p.getInt("streak", 0), p.getInt("goal", 30), y + 105, shift > 0 ? 110 : 140);

        // 底部
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(44);
        String upd = String.format("待機畫面 %02d:%02d 更新", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
        String next = p.getString("next", "");
        if (!next.isEmpty()) upd += "，下次 " + next;
        String bat = p.getString("battery", "");
        line(cv, H - 150);
        cv.drawText(upd, x, H - 80, t);
        if (!bat.isEmpty()) cv.drawText(bat, W - x - t.measureText(bat), H - 80, t);

        if (!alert.isEmpty()) alarm(cv, t, bold, alert);
        return save(c, b);
    }

    /** 狀態卡裡有警示（前面有 !）的項目，例如「牧場：CO₂ 2800 ppm、VPN 斷線」；沒有就回傳空字串。 */
    static String alertText(String title, String body) {
        StringBuilder a = new StringBuilder();
        for (String row : body.split("\\|")) for (String it : row.split("　　")) {
            it = it.trim();
            if (it.startsWith("!")) a.append(a.length() > 0 ? "、" : "").append(it.substring(1));
        }
        return a.length() == 0 ? "" : (title.isEmpty() ? "" : title + "：") + a;
    }

    /** 警示：整個畫面加紅框，最下方一條紅底白字（取代更新時間列）。 */
    private static void alarm(Canvas cv, Paint t, Typeface bold, String text) {
        Paint red = new Paint(); red.setColor(ACCENT); red.setStyle(Paint.Style.STROKE); red.setStrokeWidth(36);
        cv.drawRect(18, 18, W - 18, H - 18, red);
        red.setStyle(Paint.Style.FILL);
        cv.drawRect(0, H - 150, W, H, red);                 // 蓋掉最底下的更新時間列
        t.setTypeface(bold); t.setTextSize(56); t.setColor(Color.WHITE);
        String s = "⚠ " + text;
        while (t.measureText(s) > W - 120 && s.length() > 4) s = s.substring(0, s.length() - 2) + "…";
        cv.drawText(s, 60, H - 62, t);
        t.setColor(Color.BLACK);
    }

    /** 書封模式：HyRead 最後閱讀的封面放大置中（彩色），下方一條日期、閱讀、電量。 */
    private static void coverPage(Canvas cv, Paint t, Typeface bold, SharedPreferences p, Calendar now, Bitmap cb) {
        int x = 80, barTop = H - 250;
        float sc = Math.min((W - 2f * 40) / cb.getWidth(), (barTop - 2f * 40) / cb.getHeight());
        float w = cb.getWidth() * sc, h = cb.getHeight() * sc, l = (W - w) / 2, top = (barTop - h) / 2;
        Paint f = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
        cv.drawBitmap(cb, null, new RectF(l, top, l + w, top + h), f);
        line(cv, barTop);
        t.setColor(Color.BLACK); t.setTypeface(bold); t.setTextSize(64);
        String date = (now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日 週" + WEEK[now.get(Calendar.DAY_OF_WEEK) - 1];
        cv.drawText(date, x, barTop + 100, t);
        String r7 = p.getString("r7", "");
        if (!r7.isEmpty()) {
            String[] d = r7.split(",");
            int today = 0; try { today = Integer.parseInt(d[d.length - 1].trim()); } catch (NumberFormatException ignored) {}
            int goal = p.getInt("goal", 30);
            String rd = "今日閱讀 " + today + " 分" + (goal > 0 ? (today >= goal ? " ✓" : "／" + goal) : "");
            t.setTextSize(52); t.setColor(goal > 0 && today >= goal ? ACCENT : Color.BLACK);
            cv.drawText(rd, W - x - t.measureText(rd), barTop + 100, t);
        }
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(42); t.setColor(Color.BLACK);
        String msg = p.getString("message", ""), bat = p.getString("battery", "");
        if (p.getInt("cap", 100) < 20 && bat.contains("未充電")) msg = "電量 " + p.getInt("cap", 100) + "%，請充電";
        String left = msg.isEmpty() ? lunar(now).isEmpty() ? "" : "農曆" + lunar(now) : msg;
        if (!msg.isEmpty()) t.setColor(ACCENT);
        cv.drawText(left, x, barTop + 190, t);
        t.setColor(Color.BLACK);
        if (!bat.isEmpty()) cv.drawText(bat, W - x - t.measureText(bat), barTop + 190, t);
    }

    /**
     * 書封模式要用哪本書：HyRead 的最後閱讀封面（檔案時間＝HyRead 記下的時間），
     * 或 momoBOOK Reader 書櫃資料庫裡 lastReadTime 最新的那本（腳本把資料庫複本放在 files/momo.db）。
     */
    static File pickCover(Context c) {
        File dir = c.getFilesDir(), hy = new File(dir, "cover.jpg");
        long hyT = hy.length() > 0 ? hy.lastModified() : 0;
        File db = new File(dir, "momo.db");
        if (!db.exists()) return hy;
        try (android.database.sqlite.SQLiteDatabase d = android.database.sqlite.SQLiteDatabase.openDatabase(db.getPath(), null,
                android.database.sqlite.SQLiteDatabase.OPEN_READWRITE);
             android.database.Cursor q = d.rawQuery("SELECT coverPath, cover, lastReadTime FROM Book WHERE lastReadTime > 0 ORDER BY lastReadTime DESC LIMIT 1", null)) {
            if (!q.moveToFirst()) return hy;
            String path = q.getString(0);
            if (path == null || path.isEmpty()) path = q.getString(1);
            long t = q.getLong(2);
            if (t > 0 && t < 100_000_000_000L) t *= 1000; // 秒 → 毫秒
            if (path != null && !path.isEmpty()) {
                try (FileOutputStream o = new FileOutputStream(new File(dir, "momo_cover_path"))) { o.write(path.getBytes("UTF-8")); }
            }
            File m = new File(dir, "cover_momo.jpg");
            return t > hyT && m.length() > 0 ? m : hy;
        } catch (Exception e) {
            return hy;
        }
    }

    private static File save(Context c, Bitmap b) throws Exception {
        File f = new File(c.getFilesDir(), "standby.png");
        File tmp = new File(c.getFilesDir(), "standby.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        tmp.renameTo(f);
        f.setReadable(true, false);
        b.recycle();
        return f;
    }

    /** 今日閱讀分鐘、連續天數、近 7 天長條圖（今天用強調色）。 */
    private static float reading(Canvas cv, Paint t, Typeface bold, String r7, int streak, int goal, float y, float h) {
        int x = 80;
        String[] parts = r7.split(",");
        int[] m = new int[parts.length];
        int max = Math.max(30, goal), week = 0;
        for (int i = 0; i < parts.length; i++) {
            try { m[i] = Integer.parseInt(parts[i].trim()); } catch (NumberFormatException e) { m[i] = 0; }
            max = Math.max(max, m[i]); week += m[i];
        }
        Paint bar = new Paint(); bar.setColor(ACCENT);
        cv.drawRect(x, y - 62, x + 16, y + 4, bar);
        t.setColor(Color.BLACK); t.setTypeface(bold); t.setTextSize(64);
        int today = m[m.length - 1];
        String head = "今日閱讀 " + fmt(today);
        cv.drawText(head, x + 40, y, t);
        if (goal > 0) {
            t.setTypeface(Typeface.DEFAULT); t.setTextSize(40);
            String g = today >= goal ? "達成 " + goal + " 分目標" : "目標 " + goal + " 分";
            float gx = x + 40 + measure(t, bold, 64, head) + 24;
            cv.drawText(g, gx, y - 4, t);
        }
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(44);
        String sub = "近 7 天 " + fmt(week) + (streak > 1 ? "　連續 " + streak + " 天" : "");
        cv.drawText(sub, W - x - t.measureText(sub), y, t);

        float top = y + 70, bw = (W - 2 * x) / (float) m.length;
        Calendar d = Calendar.getInstance();
        d.add(Calendar.DAY_OF_MONTH, -(m.length - 1));
        Paint gray = new Paint(); gray.setColor(Color.rgb(90, 90, 90));
        if (goal > 0) {
            Paint dash = new Paint(); dash.setColor(Color.BLACK); dash.setStrokeWidth(3);
            dash.setPathEffect(new android.graphics.DashPathEffect(new float[]{18, 12}, 0));
            float gy = top + h - h * goal / max;
            cv.drawLine(x, gy, W - x, gy, dash);
        }
        for (int i = 0; i < m.length; i++) {
            float bh = m[i] == 0 ? 4 : Math.max(10, h * m[i] / max);
            float l = x + i * bw + bw * 0.18f, r = x + (i + 1) * bw - bw * 0.18f;
            cv.drawRect(l, top + h - bh, r, top + h, i == m.length - 1 ? bar : gray);
            t.setTextSize(36); t.setColor(Color.DKGRAY);
            String lab = "週" + WEEK[d.get(Calendar.DAY_OF_WEEK) - 1];
            cv.drawText(lab, (l + r) / 2 - t.measureText(lab) / 2, top + h + 46, t);
            if (m[i] > 0) { String v = String.valueOf(m[i]); cv.drawText(v, (l + r) / 2 - t.measureText(v) / 2, top + h - bh - 10, t); }
            d.add(Calendar.DAY_OF_MONTH, 1);
        }
        t.setColor(Color.BLACK);
        return top + h + 60;
    }

    private static float measure(Paint t, Typeface tf, float size, String s) {
        Typeface old = t.getTypeface(); float os = t.getTextSize();
        t.setTypeface(tf); t.setTextSize(size);
        float w = t.measureText(s);
        t.setTypeface(old); t.setTextSize(os);
        return w;
    }

    private static String fmt(int min) {
        return min < 60 ? min + " 分" : (min / 60) + " 小時" + (min % 60 > 0 ? " " + (min % 60) + " 分" : "");
    }

    /** 「溫度 23.6°C」：標籤用一般字，數值用粗體。 */
    private static void cell(Canvas cv, Paint t, Typeface bold, String s, float x, float y) {
        boolean alert = s.startsWith("!");
        if (alert) s = s.substring(1);
        int sp = s.indexOf(' ');
        String lab = sp > 0 ? s.substring(0, sp) : "", val = sp > 0 ? s.substring(sp + 1) : s;
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(46); t.setColor(Color.DKGRAY);
        cv.drawText(lab, x, y, t);
        float w = t.measureText(lab) + 22;
        t.setTypeface(bold); t.setTextSize(62); t.setColor(alert ? ACCENT : Color.BLACK);
        cv.drawText(val, x + w, y, t);
        if (alert) { Paint u = new Paint(); u.setColor(ACCENT); cv.drawRect(x + w, y + 12, x + w + t.measureText(val), y + 20, u); }
        t.setColor(Color.BLACK);
    }

    private static void line(Canvas cv, float y) {
        Paint l = new Paint(); l.setColor(Color.BLACK); l.setStrokeWidth(5);
        cv.drawLine(80, y, W - 80, y, l);
    }

    static String lunar(Calendar now) {
        ChineseCalendar cc = new ChineseCalendar(now.getTime());
        int m = cc.get(ChineseCalendar.MONTH) + 1, d = cc.get(ChineseCalendar.DAY_OF_MONTH);
        boolean leap = cc.get(ChineseCalendar.IS_LEAP_MONTH) == 1;
        String month = (leap ? "閏" : "") + (m == 1 ? "正" : NUM[m]) + "月";
        String day = d <= 10 ? "初" + NUM[d] : d < 20 ? "十" + NUM[d - 10] : d == 20 ? "二十" : d < 30 ? "廿" + NUM[d - 20] : "三十";
        return month + day;
    }
}
