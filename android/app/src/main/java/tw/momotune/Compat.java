// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** 讀 assets/compat.json，列出已安裝的閱讀 App 並和表比對。只提醒，不下載、不降版。 */
final class Compat {
    private Compat() {}

    static JSONObject load(Context c) throws Exception {
        try (InputStream in = c.getAssets().open("compat.json")) {
            return new JSONObject(new String(BackupCore.readAll(in, BackupRules.MAX_BYTES), StandardCharsets.UTF_8));
        }
    }

    static void report(Context c, HealthReport r) throws Exception {
        JSONObject d = load(c);
        r.add("相容表查證日期", d.getString("checked"));
        JSONArray a = d.getJSONArray("apps");
        int n = 0;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.getJSONObject(i);
            PackageInfo p;
            try { p = c.getPackageManager().getPackageInfo(o.getString("package"), 0); } catch (PackageManager.NameNotFoundException e) { continue; }
            n++;
            CompatLogic.Verdict v = CompatLogic.judge(p.versionName, o.optString("knownGood"), o.optInt("minSdk"), Build.VERSION.SDK_INT);
            r.addVersion(o.getString("name"), p.versionName, "（" + o.getString("status") + "）" + v.text, v.warn ? HealthReport.Level.WARN : HealthReport.Level.INFO);
            JSONArray is = o.getJSONArray("issues");
            for (int k = 0; k < is.length(); k++)
                r.add("　已知問題", is.getJSONObject(k).getString("problem") + "　→　" + is.getJSONObject(k).getString("fix"));
        }
        if (n == 0) r.add("已安裝的閱讀 App", "表裡的 App 都沒有安裝");
    }
}
