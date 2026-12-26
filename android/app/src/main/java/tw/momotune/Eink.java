// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.ActivityManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.provider.Settings;
import android.util.Log;

import java.util.Map;

/**
 * momoBOOK（墨案系統）電子紙控制。全部不需要 root：
 * - eink 服務（android.os.IEinkManager）交易碼 5 = setProperty，以 system 身分寫屬性、沒有權限檢查
 * - SystemUI 設定表 content://com.android.systemui.eink/einksettings，一般 App 可讀寫
 * - package 服務的墨案擴充：201 setAppDpiToMap(pkg, dpi)、202 getAppDpiMap()、203 getAppDpi(pkg)。
 *   201 只改系統記憶體，重開機就不見，所以開機後要呼叫 reapplyDpi()
 * - Settings.Global.moan_eink_mode（需要 WRITE_SECURE_SETTINGS）
 * 實測與注意事項見 docs/FINDINGS.md。
 */
final class Eink {
    static final String TAG = "momotune";
    static final Uri TABLE = Uri.parse("content://com.android.systemui.eink/einksettings");

    /** 原廠「刷新模式」視窗裡「黑白顯示模式」開關用的屬性：1 黑白、0 彩色。 */
    private static final String MONO = "persist.sys.mogu.eink_type";

    private Eink() {}

    private static IBinder service(String name) {
        try {
            return (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, name);
        } catch (Throwable t) {
            Log.w(TAG, "getService " + name, t);
            return null;
        }
    }

    /** 只允許白名單屬性；refresh_type 等可能讓畫面停住的屬性一律不寫。 */
    static boolean setProperty(String key, String value) {
        boolean ok = key.equals("sys.eink.one_full_mode_timeline")
                || key.equals(MONO) && (value.equals("0") || value.equals("1"));
        if (!ok) throw new IllegalArgumentException("不允許寫入 " + key);
        IBinder b = service("eink");
        if (b == null) return false;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("android.os.IEinkManager");
            data.writeString(key);
            data.writeString(value);
            b.transact(5, data, reply, 0);
            reply.readException();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "setProperty " + key, t);
            return false;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    static boolean fullRefresh() {
        return setProperty("sys.eink.one_full_mode_timeline",
                Long.toString((android.os.SystemClock.uptimeMillis() / 100) % 1_000_000));
    }

    /**
     * 整台黑白顯示。和原廠的開關相同，重開機也有效；不能只套用在一個 App。
     * 一般 App 寫得進去（經 eink 服務）但讀不回來（SELinux 擋），所以自己記下最後一次設定的值；
     * 從原廠開關改的，這裡看不到。
     */
    static boolean setMono(Context c, boolean on) {
        return setProperty(MONO, on ? "1" : "0")
                && c.getSharedPreferences("display", Context.MODE_PRIVATE).edit().putBoolean("mono", on).commit();
    }

    static boolean mono(Context c) { return c.getSharedPreferences("display", Context.MODE_PRIVATE).getBoolean("mono", false); }

    /** 全域刷新：0 清楚、2 快速、null 原廠。回傳 false 代表沒有 WRITE_SECURE_SETTINGS。 */
    static boolean setGlobalMode(Context c, Integer mode) {
        if (mode != null && mode == EinkRow.REFRESH_FREEZE) return false;
        try {
            ContentResolver cr = c.getContentResolver();
            if (mode == null) Settings.Global.putString(cr, "moan_eink_mode", null);
            else Settings.Global.putInt(cr, "moan_eink_mode", mode);
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    static int getGlobalMode(Context c) {
        return Settings.Global.getInt(c.getContentResolver(), "moan_eink_mode", -1);
    }

    /** 設定表的一列；欄位與規則在 EinkRow。 */
    static final class Row extends EinkRow {
        static Row decode(String pkg, String s) {
            Row r = new Row();
            r.pkg = pkg;
            r.fill(s);
            return r;
        }
    }

    private static Cursor query(Context c, String pkg) {
        return c.getContentResolver().query(TABLE,
                new String[]{"app_dpi", "is_dpi_setting", "refresh_mode", "refresh_frequency", "is_refresh_setting"},
                "package_name=?", new String[]{pkg}, null);
    }

    /** 讀一個 App 的設定。沒有就回傳 null，原因用 whyMissing() 問。 */
    static Row read(Context c, String pkg) {
        try (Cursor cur = query(c, pkg)) {
            if (cur == null || !cur.moveToFirst()) return null;
            Row r = new Row();
            r.pkg = pkg;
            r.dpi = cur.getInt(0);
            r.dpiOn = cur.getInt(1);
            r.refresh = cur.getInt(2);
            r.freq = cur.getInt(3);
            r.refreshOn = cur.getInt(4);
            return r;
        } catch (Throwable t) {
            Log.w(TAG, "read " + pkg, t);
            return null;
        }
    }

    enum Missing { NONE, NOT_OPENED, NO_TABLE }

    /** read() 為什麼是 null：App 還沒開過（系統在第一次開啟時才建立那一列），或這台機器根本沒有設定表。 */
    static Missing whyMissing(Context c, String pkg) {
        try (Cursor cur = query(c, pkg)) {
            if (cur == null) return Missing.NO_TABLE;
            return cur.getCount() > 0 ? Missing.NONE : Missing.NOT_OPENED;
        } catch (Throwable t) {
            Log.w(TAG, "whyMissing " + pkg, t);
            return Missing.NO_TABLE;
        }
    }

    /** 只寫有變更的欄位，並確認 DPI 真的套用。會讓畫面停住的刷新模式不寫。切到別的 App 再切回來才生效。 */
    static boolean write(Context c, Row r) {
        Row cur = read(c, r.pkg);
        if (cur == null) return false;
        Map<String, Integer> diff = r.changes(cur);
        if (Integer.valueOf(EinkRow.REFRESH_FREEZE).equals(diff.get("refresh_mode"))) return false;
        try {
            if (!diff.isEmpty()) {
                ContentValues v = new ContentValues();
                for (Map.Entry<String, Integer> e : diff.entrySet()) v.put(e.getKey(), e.getValue());
                if (c.getContentResolver().update(TABLE, v, "package_name=?", new String[]{r.pkg}) <= 0) return false;
            }
        } catch (Throwable t) {
            Log.w(TAG, "write " + r.pkg, t);
            return false;
        }
        // 不自訂 DPI 的 App，切換過去時系統會自己清掉 DPI，所以這裡沒套用成功也沒關係；
        // 有自訂的就要回報失敗，讓原值紀錄留著可以再試
        return applyDpi(r.pkg, r.effectiveDpi()) || r.effectiveDpi() == -1;
    }

    /** 墨案 PackageManager 擴充：App 下次建立畫面時套用。-1 代表不自訂。寫完用 203 讀回，一致才回傳 true。 */
    static boolean applyDpi(String pkg, int dpi) {
        if (dpi <= 0) dpi = -1;
        Integer now = packageCall(203, pkg, null);
        if (now != null && now == dpi) return true;
        if (packageCall(201, pkg, dpi) == null) {
            packageCall(202, null, null);   // 剛開機時系統的對照表可能還沒載入，讀一次就會載入
            if (packageCall(201, pkg, dpi) == null) return false;
        }
        now = packageCall(203, pkg, null);
        return now != null && now == dpi;
    }

    /** 呼叫墨案擴充交易碼。失敗（沒有這個交易碼或系統丟例外）回傳 null；203 回傳 DPI，其他回傳 0。 */
    private static Integer packageCall(int code, String pkg, Integer dpi) {
        IBinder b = service("package");
        if (b == null) return null;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("android.content.pm.IPackageManager");
            if (pkg != null) data.writeString(pkg);
            if (dpi != null) data.writeInt(dpi);
            if (!b.transact(code, data, reply, 0)) return null;
            reply.readException();
            return code == 203 ? reply.readInt() : 0;
        } catch (Throwable t) {
            Log.w(TAG, "package " + code + " " + pkg, t);
            return null;
        } finally {
            data.recycle();
            reply.recycle();
        }
    }

    /** 開機後把 momotune 設過的 DPI 重新交給系統（系統只記在記憶體）。回傳沒有成功的 App 數。 */
    static int reapplyDpi(Context c) {
        int bad = 0;
        for (String pkg : new Store(c).allOriginals().keySet()) {
            Row r = read(c, pkg);
            if (r != null && r.effectiveDpi() > 0 && !applyDpi(pkg, r.effectiveDpi())) bad++;
        }
        return bad;
    }

    /** 關掉背景中的 App，下次打開才會用新的 DPI。正在前景的 App 不會被關。 */
    static void restart(Context c, String pkg) {
        try {
            c.getSystemService(ActivityManager.class).killBackgroundProcesses(pkg);
        } catch (Throwable t) {
            Log.w(TAG, "restart " + pkg, t);
        }
    }
}
