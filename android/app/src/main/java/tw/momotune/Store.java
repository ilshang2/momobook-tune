// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.util.Map;

/**
 * 每個 App 第一次被修改前的原始設定記在這裡，「還原」時寫回原值，
 * 不會清掉墨案出廠就設好的 App。
 */
final class Store {
    private final Context c;
    private final SharedPreferences orig;

    Store(Context c) {
        this.c = c;
        orig = c.getSharedPreferences("original_rows", Context.MODE_PRIVATE);
    }

    /** 第一次修改前記下原始值；已記過就不覆蓋。回傳 false 代表沒存成功，這時不要改設定。 */
    boolean remember(Eink.Row r) {
        return orig.contains(r.pkg) || orig.edit().putString(r.pkg, r.encode()).commit();
    }

    boolean changed(String pkg) { return orig.contains(pkg); }

    /** 沒有紀錄，或紀錄壞掉讀不出來，都回傳 null。 */
    Eink.Row original(String pkg) {
        String s = orig.getString(pkg, null);
        try {
            return s == null ? null : Eink.Row.decode(pkg, s);
        } catch (RuntimeException e) {
            Log.w(Eink.TAG, "original " + pkg, e);
            return null;
        }
    }

    /** 記住原值後寫入新設定；cur 是修改前讀到的列。 */
    boolean change(Eink.Row cur, Eink.Row next) {
        if (!remember(cur)) return false;
        boolean ok = Eink.write(c, next);
        if (ok && next.effectiveDpi() != cur.effectiveDpi()) Eink.restart(c, next.pkg);
        return ok;
    }

    /** 寫回原值。寫入並讀回確認後才刪掉紀錄；失敗時紀錄還在，可以再試一次。 */
    boolean restore(String pkg) {
        Eink.Row o = original(pkg);
        if (o == null || !Eink.write(c, o)) return false;
        Eink.Row now = Eink.read(c, pkg);
        if (now == null || !now.encode().equals(o.encode())) return false;
        forget(pkg);
        Eink.restart(c, pkg);
        return true;
    }

    Map<String, ?> allOriginals() { return orig.getAll(); }

    void forget(String pkg) { orig.edit().remove(pkg).commit(); }
}
