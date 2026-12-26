// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collections;
import java.util.List;

/** 情境組：一次套用刷新與全刷間隔。內容見 PresetRules；第一次修改前的原值由 Store 記住，可以還原。 */
final class Presets {
    private Presets() {}

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("presets", Context.MODE_PRIVATE); }

    static List<PresetRules.Custom> custom(Context c) { return PresetRules.parse(prefs(c).getString("custom", "")); }

    /** 內建組的名稱，順序就是 apply() 的 index。 */
    static String[] names() { return PresetRules.names(Collections.emptyList()); }

    /** 內建組後面接使用者自訂組。 */
    static String[] names(Context c) { return PresetRules.names(custom(c)); }

    /** 套用一組。App 沒開過、原值記不下來或寫入失敗都回傳 false。 */
    static boolean apply(Context c, String pkg, int index) {
        Eink.Row cur = Eink.read(c, pkg);
        if (cur == null) return false;
        Eink.Row r = Eink.Row.decode(pkg, cur.encode());
        if (!PresetRules.apply(r, index, custom(c))) return false;
        return new Store(c).change(cur, r);
    }

    /** 把 row 存成自訂組，同名的會取代。name 要先經過 PresetRules.cleanName()。 */
    static boolean save(Context c, String name, Eink.Row row) {
        List<PresetRules.Custom> l = custom(c);
        return PresetRules.put(l, name, row.encode()) && prefs(c).edit().putString("custom", PresetRules.format(l)).commit();
    }

    static boolean delete(Context c, String name) {
        List<PresetRules.Custom> l = custom(c);
        return l.removeIf(x -> x.name.equals(name)) && prefs(c).edit().putString("custom", PresetRules.format(l)).commit();
    }
}
