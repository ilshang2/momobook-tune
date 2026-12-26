import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.pdf.PdfRenderer;
import android.os.ParcelFileDescriptor;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Locale;
import java.util.TimeZone;
import javax.net.ssl.HttpsURLConnection;

/**
 * 查各閱讀 App「最後讀的是哪本書」，給待機圖的書封用（裝置上沒有 sqlite3）。由 ha-report.sh 用 root 執行：
 *   CLASSPATH=lastread.dex app_process /system/bin LastRead <模式> …
 *     momo    <m_database> <mybook-room.db>   印出：最後閱讀（秒）、書名、封面（本機路徑或網址），tab 分開
 *     readmoo <db>                            同上
 *     kobo    <Kobo> <*_database>             同上
 *     pdf     <in.pdf> <out>                  PDF 第 1 頁畫成 PNG
 *     fetch   <https 網址> <out>              下載封面（驗證憑證，最大 8 MB）
 * 只讀腳本先複製好的資料庫「複本」，不碰各 App 的原始檔。
 *
 * 讀墨、Kobo 的查詢與 PDF 縮圖改自 YCH81/kichhalauncher 的 standby/LastRead.java
 * （Apache-2.0，https://github.com/YCH81/kichhalauncher，見該資料夾的 LICENSE-Apache-2.0）；
 * 修改：改輸出秒數、合併兩種 Kobo 資料庫、加 momo 與 fetch、拿掉待機圖與桌面相關功能。
 */
public class LastRead {
    private static long best = 0;
    private static String title = "", cover = "";

    public static void main(String[] a) {
        int rc = 0;
        try {
            switch (a.length == 0 ? "" : a[0]) {
                case "momo":
                    query(a[1], "SELECT openTime, title, cover FROM m_books WHERE openTime > 0 ORDER BY openTime DESC LIMIT 1");
                    if (a.length > 2) query(a[2], "SELECT lastReadTime, title, CASE WHEN coverPath <> '' THEN coverPath ELSE cover END FROM Book WHERE lastReadTime > 0 ORDER BY lastReadTime DESC LIMIT 1");
                    break;
                case "readmoo":
                    query(a[1], "SELECT r.TOUCHED_AT, b.BOOK_TITLE, b.COVER_URL, r.POSITION_UPDATED_AT FROM USER_READING r JOIN USER_BOOKS b ON b.BOOK_ID = r.BOOK_ID");
                    break;
                case "kobo":
                    query(a[1], "SELECT r.LastTimeStartedReading, c.Title, " + KOBO + "c.ImageID" + KOBO_END + " FROM Reading_States r "
                            + "JOIN Readable_Entitlements e ON e.EntitlementId = r.EntitlementId "
                            + "JOIN Contents c ON c.CrossRevisionId = e.CrossRevisionId "
                            + "WHERE r.LastTimeStartedReading > 0 AND c.ImageID <> '' ORDER BY r.LastTimeStartedReading DESC LIMIT 1");
                    // Kobo 11 以後改記在另一個 Room 資料庫（檔名結尾 _database）
                    if (a.length > 2) query(a[2], "SELECT MAX(COALESCE(status_lastTimeStartedReading, 0), COALESCE(status_lastModified, 0)) AS t, title, "
                            + KOBO + "imageId" + KOBO_END + " FROM LibraryBooks WHERE isRemoved = 0 AND imageId <> '' ORDER BY t DESC LIMIT 1");
                    break;
                case "pdf": pdf(a[1], a[2]); break;
                case "fetch": fetch(a[1], a[2]); break;
                default: System.err.println("用法見 LastRead.java 檔頭"); rc = 2;
            }
            if (best > 0) {
                PrintStream o = new PrintStream(System.out, true, "UTF-8");
                o.println(best / 1000 + "\t" + clean(title) + "\t" + clean(cover));
            }
        } catch (Throwable t) {
            System.err.println("LastRead: " + t);
            rc = 1;
        }
        System.exit(rc);
    }

    private static final String KOBO = "'https://cdn.kobo.com/book-images/' || ", KOBO_END = " || '/600/900/90/False/cover.jpg'";

    /** 欄位順序：時間、書名、封面、（第二個時間）。留下最新的一筆；資料表不存在就略過，換下一個資料庫。 */
    private static void query(String db, String sql) {
        if (!new File(db).exists()) return;
        // 複本才能用讀寫開啟：這樣 SQLite 會把 -wal 裡還沒合併的最新紀錄一起算進來
        try (SQLiteDatabase d = SQLiteDatabase.openDatabase(db, null, SQLiteDatabase.OPEN_READWRITE | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
             Cursor c = d.rawQuery(sql, null)) {
            while (c.moveToNext()) {
                long t = toMs(c.getString(0));
                if (c.getColumnCount() > 3) t = Math.max(t, toMs(c.getString(3)));
                if (t > best) { best = t; title = c.getString(1); cover = c.getString(2); }
            }
        } catch (Exception e) { System.err.println("LastRead: " + e.getClass().getSimpleName()); }
    }

    private static String clean(String s) { return s == null ? "" : s.replaceAll("\\p{Cc}+", " ").trim(); }

    /** 數字（秒或毫秒）或 ISO-8601 → 毫秒；看不懂回 0。 */
    static long toMs(String s) {
        if (s == null) return 0;
        s = s.trim();
        if (s.matches("\\d+(\\.\\d+)?([eE]\\+?\\d+)?")) {
            double v = Double.parseDouble(s);
            return (long) (v < 1e11 ? v * 1000 : v);
        }
        for (String f : new String[]{"yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd HH:mm:ss"}) {
            try {
                SimpleDateFormat p = new SimpleDateFormat(f, Locale.US);
                p.setTimeZone(TimeZone.getTimeZone("UTC"));
                return p.parse(s).getTime();
            } catch (java.text.ParseException ignored) { }
        }
        return 0;
    }

    private static void pdf(String in, String out) throws Exception {
        try (PdfRenderer r = new PdfRenderer(ParcelFileDescriptor.open(new File(in), ParcelFileDescriptor.MODE_READ_ONLY));
             PdfRenderer.Page p = r.openPage(0)) {
            float k = Math.min(600f / p.getWidth(), 1200f / p.getHeight());
            Bitmap b = Bitmap.createBitmap(Math.max(1, Math.round(p.getWidth() * k)), Math.max(1, Math.round(p.getHeight() * k)), Bitmap.Config.ARGB_8888);
            b.eraseColor(Color.WHITE);
            p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            try (OutputStream o = new FileOutputStream(out)) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        }
    }

    private static void fetch(String url, String out) throws Exception {
        if (!url.startsWith("https://")) throw new Exception("只下載 https");
        HttpsURLConnection c = (HttpsURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000); c.setReadTimeout(12000);
        if (c.getResponseCode() != 200) throw new Exception("HTTP " + c.getResponseCode());
        try (InputStream i = c.getInputStream(); OutputStream o = new FileOutputStream(out)) {
            byte[] buf = new byte[8192]; int n; long sum = 0;
            while ((n = i.read(buf)) > 0) { if ((sum += n) > 8 << 20) throw new Exception("太大"); o.write(buf, 0, n); }
        }
    }
}
