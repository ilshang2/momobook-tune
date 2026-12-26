package tw.momotune;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.icu.util.ChineseCalendar;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 待機儀表板：把日期、農曆、天氣、HA 狀態卡畫成 1264×1680 PNG（momoBOOK 待機圖規格）。
 * 座標與長短寫法由 StandbyLayout 決定，這裡只負責畫。
 * 輸出到 files/standby.png；root 腳本把它複製到 /data/mogu/，螢幕關閉時 hwcomposer 會畫出來。
 */
final class Standby {
    static final int W = StandbyLayout.W, H = StandbyLayout.H;
    private static final String[] WEEK = {"日", "一", "二", "三", "四", "五", "六"};
    private static final String[] NUM = {"", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十", "十一", "十二"};
    private static final int ACCENT = Color.rgb(200, 40, 40), GRAY = Color.rgb(120, 120, 120);

    /** 廣播和設定畫面可能同時重畫，一次只畫一張。 */
    static synchronized File render(Context c) throws Exception {
        SharedPreferences p = c.getSharedPreferences("hacard", Context.MODE_PRIVATE);
        Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(Color.WHITE);
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
        t.setColor(Color.BLACK);
        Typeface bold = Typeface.create(Typeface.DEFAULT, Typeface.BOLD);
        int x = 80;

        Calendar now = Calendar.getInstance();
        LocalDate day = LocalDate.now();
        List<DueItem> due = DueStore.load(c);
        String alert = StandbyLayout.alertText(p.getString("title", ""), p.getString("body", ""));
        Bitmap cb = "cover".equals(p.getString("style", "")) ? cover(c) : null;
        if (cb != null) {
            coverPage(cv, t, bold, p, now, cb, due, day, !alert.isEmpty());
            cb.recycle();
            if (!alert.isEmpty()) alarm(cv, t, alert);
            return save(c, b);
        }

        // 日期
        t.setTypeface(bold); t.setTextSize(150);
        cv.drawText((now.get(Calendar.MONTH) + 1) + "月" + now.get(Calendar.DAY_OF_MONTH) + "日", x, 230, t);
        t.setTextSize(90);
        cv.drawText("週" + WEEK[now.get(Calendar.DAY_OF_WEEK) - 1], W - x - t.measureText("週六"), 230, t);
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(52);
        cv.drawText("農曆" + lunar(now), x, 320, t);
        String hol = p.getString("holiday", "");
        if (!hol.isEmpty()) right(cv, t, false, hol, 46, W - 2 * x - t.measureText("農曆" + lunar(now)) - 24, 320);

        // HA 留言：紅底白字橫幅（電量低時改成充電提醒）
        String msg = p.getString("message", "");
        String batS = p.getString("battery", "");
        if (p.getInt("cap", 100) < 20 && batS.contains("未充電")) msg = "電量 " + p.getInt("cap", 100) + "%，請充電";
        String wx = p.getString("weather", ""), title = p.getString("title", ""), body = p.getString("body", ""), r7 = p.getString("r7", "");
        String[] lines = body.isEmpty() ? new String[0] : body.split("\\|");
        StandbyLayout.Plan pl = StandbyLayout.plan(!msg.isEmpty(), !wx.isEmpty(), !title.isEmpty(), lines.length, !r7.isEmpty(), Math.min(3, due.size()));
        if (!msg.isEmpty()) {
            Paint band = new Paint(); band.setColor(ACCENT);
            cv.drawRect(0, 350, W, 440, band);
            t.setColor(Color.WHITE);
            left(cv, t, true, msg, 60, x, W - 2 * x, 418);
            t.setColor(Color.BLACK);
        }

        // 天氣
        if (!wx.isEmpty()) left(cv, t, true, wx, 60, x, W - 2 * x, pl.weatherY);
        line(cv, pl.lineY);

        // 狀態卡
        if (!title.isEmpty()) {
            Paint bar = new Paint(); bar.setColor(ACCENT);
            cv.drawRect(x, pl.titleY - 70, x + 16, pl.titleY + 6, bar);
            String s = HaCardWidget.dataTime(p, "資料 ");
            if (pl.rows < lines.length) s += (s.isEmpty() ? "" : "，") + "另 " + (lines.length - pl.rows) + " 列放不下";
            float tw = right(cv, t, false, s, 44, W / 2f, pl.titleY);
            left(cv, t, true, title, 78, x + 40, W - 2 * x - 40 - tw - 24, pl.titleY);
            Paint box = new Paint(Paint.ANTI_ALIAS_FLAG); box.setStyle(Paint.Style.STROKE); box.setStrokeWidth(5); box.setColor(Color.BLACK);
            cv.drawRoundRect(new RectF(x, pl.boxTop, W - x, pl.boxBottom), 28, 28, box);
            for (int i = 0; i < pl.rows && i < lines.length; i++) {
                float ry = pl.firstRowY + i * pl.rowH;
                String[] col = lines[i].split("　　", 2);
                boolean two = col.length > 1 && !col[1].trim().isEmpty();
                cell(cv, t, col[0], x + 50, (two ? W / 2f - 10 : W - x - 30) - (x + 50), ry, pl.scale);
                if (two) cell(cv, t, col[1], W / 2f + 20, W / 2f - x - 50, ry, pl.scale);
            }
        }

        // 閱讀、借書到期
        if (!r7.isEmpty()) reading(cv, t, r7, p.getInt("streak", 0), p.getInt("goal", 30), pl);
        for (int i = 0; i < pl.due; i++) {
            float top = pl.dueTop + i * StandbyLayout.DUE_ROW;
            Paint bar = new Paint(); bar.setColor(due.get(i).urgent(day) ? ACCENT : Color.BLACK);
            cv.drawRect(x, top + 6, x + 16, top + StandbyLayout.DUE_ROW - 6, bar);
            int more = i == pl.due - 1 ? due.size() - pl.due : 0;
            dueRow(cv, t, due.get(i), more, day, x + 40, W - 2 * x - 40, top + 47);
        }

        // 底部
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(44);
        String clock = String.format("%02d:%02d 更新", now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE));
        String next = p.getString("next", "");
        if (!next.isEmpty()) next = "，下次 " + next;
        String[] foot = StandbyLayout.pair(new String[]{"待機畫面 " + clock + next, clock + next, clock}, battery(batS), 44, W - 2 * x, measure(t));
        line(cv, H - 150);
        cv.drawText(foot[0], x, H - 80, t);
        right(cv, t, false, foot[1], 44, W, H - 80);

        if (!alert.isEmpty()) alarm(cv, t, alert);
        return save(c, b);
    }

    /** 警示：整個畫面加紅框，最下方一條紅底白字（取代更新時間列）。 */
    private static void alarm(Canvas cv, Paint t, String text) {
        Paint red = new Paint(); red.setColor(ACCENT); red.setStyle(Paint.Style.STROKE); red.setStrokeWidth(36);
        cv.drawRect(18, 18, W - 18, H - 18, red);
        red.setStyle(Paint.Style.FILL);
        cv.drawRect(0, H - 150, W, H, red);                 // 蓋掉最底下的更新時間列
        t.setColor(Color.WHITE);
        left(cv, t, true, "⚠ " + StandbyLayout.shorten(text, 56 * .6f, W - 180, measure(t)), 56, 60, W - 120, H - 62);
        t.setColor(Color.BLACK);
    }

    /** 書封模式：最後閱讀的封面放大置中（彩色），下方一條日期、閱讀、電量；有登記借書時多一行最近到期的。 */
    private static void coverPage(Canvas cv, Paint t, Typeface bold, SharedPreferences p, Calendar now, Bitmap cb, List<DueItem> due, LocalDate day, boolean alarm) {
        int x = 80, barTop = H - (due.isEmpty() && !alarm ? 250 : 330); // 有警示時往上讓，日期才不會被紅條切到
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
            float room = W - 2 * x - t.measureText(date) - 24;
            t.setColor(goal > 0 && today >= goal ? ACCENT : Color.BLACK);
            right(cv, t, true, rd, 52, room, barTop + 100);
        }
        if (!due.isEmpty()) dueRow(cv, t, due.get(0), due.size() - 1, day, x, W - 2 * x, barTop + 166);
        t.setTypeface(Typeface.DEFAULT); t.setTextSize(42); t.setColor(Color.BLACK);
        String msg = p.getString("message", ""), bat = p.getString("battery", "");
        if (p.getInt("cap", 100) < 20 && bat.contains("未充電")) msg = "電量 " + p.getInt("cap", 100) + "%，請充電";
        String[] foot = StandbyLayout.pair(new String[]{msg.isEmpty() ? "農曆" + lunar(now) : msg}, battery(bat), 42, W - 2 * x, measure(t));
        if (!msg.isEmpty()) t.setColor(ACCENT);
        cv.drawText(foot[0], x, H - 60, t);
        t.setColor(Color.BLACK);
        right(cv, t, false, foot[1], 42, W, H - 60);
    }

    /** 「電量 80% 未充電，約可用 12 天」放不下時，後半段可以省略。 */
    private static String[] battery(String s) {
        int i = s.indexOf('，');
        return i > 0 ? new String[]{s, s.substring(0, i)} : new String[]{s};
    }

    /** 一本借書：左邊書名（放得下再加圖書館），右邊到期日與剩餘天數；3 天內與逾期用紅色粗體加 ⚠。 */
    private static void dueRow(Canvas cv, Paint t, DueItem i, int more, LocalDate day, float x, float w, float y) {
        boolean hot = i.urgent(day);
        String when = (hot ? "⚠ " : "") + i.dateText(day) + "　" + i.left(day);
        StandbyLayout.Measure m = measure(t);
        String tail = more > 0 ? "　另 " + more + " 本" : "";
        float room = w - m.width(when, 44, hot) - m.width(tail, 36, false) - 24;
        String name = StandbyLayout.ellipsize("《" + i.title + "》", 44, room, hot, m);
        t.setColor(Color.BLACK);
        float end = x + left(cv, t, hot, name, 44, x, room, y);
        if (!i.library.isEmpty() && end + 12 + m.width(i.library, 36, false) <= x + room) {
            t.setColor(Color.DKGRAY);
            end += 12 + left(cv, t, false, i.library, 36, end + 12, room, y);
        }
        t.setColor(Color.DKGRAY);
        left(cv, t, false, tail, 36, end, w, y);
        t.setColor(hot ? ACCENT : Color.BLACK);
        Typeface tf = hot ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT;
        t.setTypeface(tf); t.setTextSize(44);
        cv.drawText(when, x + w - t.measureText(when), y, t);
        t.setColor(Color.BLACK);
    }

    /** 書封模式的圖：各閱讀 App 最後閱讀的封面裡最新的一張；壞圖就換下一個來源，全部不能用回傳 null。 */
    private static Bitmap cover(Context c) {
        File dir = c.getFilesDir();
        Map<String, Long> known = new HashMap<>();
        long momo = momoLastRead(dir);
        if (momo > 0) known.put("momo", momo);
        for (File f : StandbyCovers.candidates(dir, known)) {
            Bitmap b = decode(f);
            if (b != null) return b;
        }
        return null;
    }

    /** 先看尺寸再決定縮小幾倍，避免超大封面吃光記憶體。 */
    private static Bitmap decode(File f) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getPath(), o);
            o.inSampleSize = StandbyCovers.sampleSize(o.outWidth, o.outHeight, W - 80, H - 250 - 80);
            if (o.inSampleSize == 0) return null;
            o.inJustDecodeBounds = false;
            return BitmapFactory.decodeFile(f.getPath(), o);
        } catch (Exception | OutOfMemoryError e) {
            android.util.Log.w("momotune", "封面讀不出來：" + f.getName(), e);
            return null;
        }
    }

    /**
     * momoBOOK Reader 最後閱讀時間（毫秒，0＝不知道）：查腳本複製過來的書櫃資料庫
     * momo.db（Book 表）與 momo2.db（m_books 表），取較新的一本，並把封面路徑寫進 momo_cover_path 讓腳本去拿圖。
     */
    private static long momoLastRead(File dir) {
        String[] path = {null}, p2 = {null};
        long t = lastRead(new File(dir, "momo.db"), "Book", path);
        long t2 = lastRead(new File(dir, "momo2.db"), "m_books", p2);
        if (t2 > t) { t = t2; path = p2; }
        if (t <= 0 || path[0] == null) return t;
        try {
            File f = new File(dir, "momo_cover_path"), tmp = new File(dir, "momo_cover_path.tmp");
            byte[] want = path[0].getBytes(StandardCharsets.UTF_8);
            if (!f.exists() || !java.util.Arrays.equals(want, Files.readAllBytes(f.toPath()))) {
                Files.write(tmp.toPath(), want);
                tmp.renameTo(f);
            }
        } catch (java.io.IOException e) { android.util.Log.w("momotune", "momo_cover_path", e); }
        return t;
    }

    /** 表或欄位不存在（App 改版）就回傳 0，不影響其他來源。 */
    private static long lastRead(File db, String table, String[] path) {
        if (db.length() == 0) return 0;
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(db.getPath(), null, SQLiteDatabase.OPEN_READWRITE)) {
            List<String> have = new ArrayList<>();
            try (Cursor q = d.rawQuery("PRAGMA table_info(" + table + ")", null)) {
                int n = q.getColumnIndex("name");
                while (n >= 0 && q.moveToNext()) have.add(q.getString(n));
            }
            String time = StandbyCovers.column(have, "lastReadTime", "openTime");
            String c1 = StandbyCovers.column(have, "coverPath", "cover"), c2 = StandbyCovers.column(have, "cover", "coverPath");
            if (time == null || c1 == null) return 0;
            try (Cursor q = d.rawQuery("SELECT " + c1 + ", " + c2 + ", " + time + " FROM " + table
                    + " WHERE " + time + " > 0 ORDER BY " + time + " DESC LIMIT 1", null)) {
                if (!q.moveToFirst()) return 0;
                String s = q.getString(0);
                if (s == null || s.isEmpty()) s = q.getString(1);
                if (s != null && !s.isEmpty()) path[0] = s;
                return StandbyCovers.millis(q.getLong(2));
            }
        } catch (Exception e) {
            android.util.Log.w("momotune", "讀 " + db.getName(), e);
            return 0;
        }
    }

    /** 先寫暫存檔、確認寫完才改名，腳本複製時不會拿到半張圖。 */
    private static File save(Context c, Bitmap b) throws Exception {
        File f = new File(c.getFilesDir(), "standby.png");
        File tmp = new File(c.getFilesDir(), "standby.tmp");
        try (FileOutputStream o = new FileOutputStream(tmp)) {
            if (!b.compress(Bitmap.CompressFormat.PNG, 100, o)) throw new java.io.IOException("待機圖寫檔失敗");
            o.getFD().sync();
        }
        tmp.setReadable(true, false);
        if (!tmp.renameTo(f)) throw new java.io.IOException("待機圖改名失敗");
        b.recycle();
        return f;
    }

    /** 今日閱讀分鐘、連續天數、近 7 天長條圖（今天用強調色）。 */
    private static void reading(Canvas cv, Paint t, String r7, int streak, int goal, StandbyLayout.Plan pl) {
        int x = 80;
        float y = pl.readY, h = pl.chartH;
        String[] parts = r7.split(",");
        int[] m = new int[parts.length];
        int max = Math.max(30, goal), week = 0;
        for (int i = 0; i < parts.length; i++) {
            try { m[i] = Math.max(0, Integer.parseInt(parts[i].trim())); } catch (NumberFormatException e) { m[i] = 0; }
            max = Math.max(max, m[i]); week += m[i];
        }
        Paint bar = new Paint(); bar.setColor(ACCENT);
        cv.drawRect(x, y - 62, x + 16, y + 4, bar);
        t.setColor(Color.BLACK);
        // 標題、目標、近 7 天三段字：StandbyLayout 量過寬度，選出不會重疊的寫法
        StandbyLayout.Reading r = StandbyLayout.reading(m[m.length - 1], week, streak, goal, x + 40, W - x, measure(t));
        left(cv, t, true, r.head, r.headSize, r.headX, W, y);
        left(cv, t, false, r.goal, r.goalSize, r.goalX, W, y - 4);
        left(cv, t, false, r.sub, r.subSize, r.subX, W, y);
        if (!pl.chart) return;

        float top = pl.chartTop, bw = (W - 2 * x) / (float) m.length;
        Calendar d = Calendar.getInstance();
        d.add(Calendar.DAY_OF_MONTH, -(m.length - 1));
        Paint gray = new Paint(), white = new Paint(); gray.setColor(Color.rgb(90, 90, 90)); white.setColor(Color.WHITE);
        t.setTypeface(Typeface.DEFAULT);
        if (goal > 0) {
            Paint dash = new Paint(); dash.setColor(Color.BLACK); dash.setStrokeWidth(3);
            dash.setPathEffect(new android.graphics.DashPathEffect(new float[]{18, 12}, 0));
            float gy = top + h - h * goal / max;
            cv.drawLine(x, gy, W - x, gy, dash);
        }
        for (int i = 0; i < m.length; i++) {
            float bh = m[i] == 0 ? 4 : Math.max(10, h * m[i] / max);
            float l = x + i * bw + bw * 0.18f, e = x + (i + 1) * bw - bw * 0.18f;
            cv.drawRect(l, top + h - bh, e, top + h, i == m.length - 1 ? bar : gray);
            t.setTextSize(36); t.setColor(Color.DKGRAY);
            String lab = "週" + WEEK[d.get(Calendar.DAY_OF_WEEK) - 1];
            cv.drawText(lab, (l + e) / 2 - t.measureText(lab) / 2, top + h + 46, t);
            if (m[i] > 0) {
                String v = String.valueOf(m[i]);
                float vw = t.measureText(v), vx = (l + e) / 2 - vw / 2, vy = top + h - bh - 10;
                cv.drawRect(vx - 4, vy - 30, vx + vw + 4, vy + 3, white); // 目標虛線不要穿過數字
                cv.drawText(v, vx, vy, t);
            }
            d.add(Calendar.DAY_OF_MONTH, 1);
        }
        t.setColor(Color.BLACK);
    }

    /** 用同一枝筆量字寬，量完還原。 */
    private static StandbyLayout.Measure measure(Paint t) {
        return (s, size, bold) -> {
            Typeface old = t.getTypeface(); float os = t.getTextSize();
            t.setTypeface(bold ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT); t.setTextSize(size);
            float w = t.measureText(s);
            t.setTypeface(old); t.setTextSize(os);
            return w;
        };
    }

    /** 靠左寫一行，放不下就縮小、再不行才截斷；回傳寬度。 */
    private static float left(Canvas cv, Paint t, boolean bold, String s, float size, float x, float room, float y) {
        return put(cv, t, bold, s, size, x, room, y, false);
    }

    /** 靠右（對齊右邊界）寫一行，其餘同上。 */
    private static float right(Canvas cv, Paint t, boolean bold, String s, float size, float room, float y) {
        return put(cv, t, bold, s, size, W - 80, room, y, true);
    }

    private static float put(Canvas cv, Paint t, boolean bold, String s, float size, float x, float room, float y, boolean toRight) {
        if (s.isEmpty()) return 0;
        StandbyLayout.Fit f = StandbyLayout.fit(s, size, .6f, room, bold, measure(t));
        t.setTypeface(bold ? Typeface.create(Typeface.DEFAULT, Typeface.BOLD) : Typeface.DEFAULT); t.setTextSize(f.size);
        float w = t.measureText(f.s);
        cv.drawText(f.s, toRight ? x - w : x, y, t);
        return w;
    }

    /** 「溫度 23.6°C」：標籤用一般字，數值用粗體；警示紅字加底線，離線灰字。太長時整格縮小，不會蓋到隔壁欄。 */
    private static void cell(Canvas cv, Paint t, String s, float x, float room, float y, float scale) {
        StandbyLayout.Item it = new StandbyLayout.Item(s);
        StandbyLayout.Measure m = measure(t);
        float k = scale, gap = it.label.isEmpty() ? 0 : 22;
        while (k > scale * .5f && m.width(it.label, 46 * k, false) + gap + m.width(it.value, 62 * k, true) > room) k -= .05f;
        float vw = Math.min(m.width(it.value, 62 * k, true), room), lw = Math.max(0, room - vw - gap);
        String lab = StandbyLayout.ellipsize(it.label, 46 * k, lw, false, m);
        t.setColor(it.offline ? GRAY : Color.DKGRAY);
        float w = left(cv, t, false, lab, 46 * k, x, lw, y);
        if (w > 0) w += gap;
        t.setColor(it.alert ? ACCENT : it.offline ? GRAY : Color.BLACK);
        vw = left(cv, t, true, it.value, 62 * k, x + w, room - w, y);
        if (it.alert) { Paint u = new Paint(); u.setColor(ACCENT); cv.drawRect(x + w, y + 12 * scale, x + w + vw, y + 20 * scale, u); }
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
