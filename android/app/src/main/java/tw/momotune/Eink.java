// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.IBinder;
import android.os.Parcel;
import android.provider.Settings;
import android.util.Log;

/**
 * momoBOOK（墨案系統）電子紙控制。全部不需要 root：
 * - eink 服務（android.os.IEinkManager）交易碼 5 = setProperty，以 system 身分寫屬性、沒有權限檢查
 * - SystemUI 設定表 content://com.android.systemui.eink/einksettings，一般 App 可讀寫
 * - package 服務的墨案擴充交易碼 201 = setAppDpiToMap(pkg, dpi)
 * - Settings.Global.moan_eink_mode（需要 WRITE_SECURE_SETTINGS）
 * 實測與注意事項見 docs/FINDINGS.md。
 */
final class Eink {
    static final String TAG = "momotune";
    static final Uri TABLE = Uri.parse("content://com.android.systemui.eink/einksettings");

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
        boolean ok = key.equals("sys.eink.one_full_mode_timeline");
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

    /** 全域刷新：0 清楚、2 快速、null 原廠。回傳 false 代表沒有 WRITE_SECURE_SETTINGS。 */
    static boolean setGlobalMode(Context c, Integer mode) {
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

    /** 設定表的一列。 */
    static final class Row {
        String pkg;
        int dpi = -1, dpiOn, refresh = -1, freq = -1, refreshOn;

        String encode() { return dpi + " " + dpiOn + " " + refresh + " " + freq + " " + refreshOn; }

        static Row decode(String pkg, String s) {
            String[] p = s.split(" ");
            Row r = new Row();
            r.pkg = pkg;
            r.dpi = Integer.parseInt(p[0]);
            r.dpiOn = Integer.parseInt(p[1]);
            r.refresh = Integer.parseInt(p[2]);
            r.freq = Integer.parseInt(p[3]);
            r.refreshOn = Integer.parseInt(p[4]);
            return r;
        }

        String describe() {
            StringBuilder b = new StringBuilder();
            if (refreshOn == 1 && refresh == 2) b.append("快速");
            else if (refreshOn == 1 && refresh >= 0) b.append("清楚");
            if (refreshOn == 1 && freq > 0) b.append(b.length() > 0 ? "・" : "").append("每 ").append(freq).append(" 頁全刷");
            if (dpiOn == 1 && dpi > 0) b.append(b.length() > 0 ? "・" : "").append("DPI ").append(dpi);
            return b.toString();
        }
    }

    static Row read(Context c, String pkg) {
        try (Cursor cur = c.getContentResolver().query(TABLE,
                new String[]{"app_dpi", "is_dpi_setting", "refresh_mode", "refresh_frequency", "is_refresh_setting"},
                "package_name=?", new String[]{pkg}, null)) {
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

    static boolean write(Context c, Row r) {
        ContentValues v = new ContentValues();
        v.put("app_dpi", r.dpi);
        v.put("is_dpi_setting", r.dpiOn);
        v.put("refresh_mode", r.refresh);
        v.put("refresh_frequency", r.freq);
        v.put("is_refresh_setting", r.refreshOn);
        try {
            int n = c.getContentResolver().update(TABLE, v, "package_name=?", new String[]{r.pkg});
            applyDpi(r.pkg, r.dpiOn == 1 ? r.dpi : -1);
            return n > 0;
        } catch (Throwable t) {
            Log.w(TAG, "write " + r.pkg, t);
            return false;
        }
    }

    /** 墨案 PackageManager 擴充：setAppDpiToMap(pkg, dpi)，App 下次建立畫面時套用。 */
    static void applyDpi(String pkg, int dpi) {
        IBinder b = service("package");
        if (b == null) return;
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken("android.content.pm.IPackageManager");
            data.writeString(pkg);
            data.writeInt(dpi);
            b.transact(201, data, reply, 0);
        } catch (Throwable t) {
            Log.w(TAG, "applyDpi " + pkg, t);
        } finally {
            data.recycle();
            reply.recycle();
        }
    }
}
