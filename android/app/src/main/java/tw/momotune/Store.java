// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Map;

/**
 * 每個 App 第一次被修改前的原始設定記在這裡，「還原」時寫回原值，
 * 不會清掉墨案出廠就設好的 App。
 */
final class Store {
    private final SharedPreferences orig;

    Store(Context c) {
        orig = c.getSharedPreferences("original_rows", Context.MODE_PRIVATE);
    }

    /** 第一次修改前記下原始值；已記過就不覆蓋。 */
    void remember(Eink.Row r) {
        if (!orig.contains(r.pkg)) orig.edit().putString(r.pkg, r.encode()).commit();
    }

    boolean changed(String pkg) { return orig.contains(pkg); }

    Eink.Row original(String pkg) {
        String s = orig.getString(pkg, null);
        return s == null ? null : Eink.Row.decode(pkg, s);
    }

    Map<String, ?> allOriginals() { return orig.getAll(); }

    void forget(String pkg) { orig.edit().remove(pkg).commit(); }
}
