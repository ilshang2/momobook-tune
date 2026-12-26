// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;

import org.json.JSONObject;

import java.util.List;
import java.util.Map;

/** 系統健康頁：唯讀盤點，可匯出、分享去識別化的報告。 */
public class HealthActivity extends Activity {
    private HealthReport report;
    private String advanced;
    private boolean busy;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        load(false);
    }

    private void load(boolean root) {
        if (busy) return;
        busy = true;
        render(root ? "進階檢查中…如果跳出 root 授權視窗，請按「允許」。" : "讀取中…");
        new Thread(() -> {
            if (root) advanced = Health.advanced();
            HealthReport r = Health.collect(getApplicationContext(), advanced);
            runOnUiThread(() -> {
                busy = false;
                report = r;
                if (!isDestroyed()) render(null);
            });
        }).start();
    }

    private void render(String wait) {
        Ui ui = new Ui(this);
        ui.title("系統健康");
        ui.note("只讀取、不更改任何設定。讀不到的項目顯示「未知」。");
        ui.button("◀ 返回", this::finish);
        if (wait != null) { ui.section(wait); ui.show(0); return; }

        int bad = report.count(HealthReport.Level.DANGER), warn = report.count(HealthReport.Level.WARN);
        ui.section(bad > 0 ? "⛔ 有 " + bad + " 項紅線，請先處理" : warn > 0 ? "⚠ 有 " + warn + " 項要注意" : "沒有發現問題");
        for (List<HealthReport.Item> l : report.sections().values())
            for (HealthReport.Item i : l) if (i.level == HealthReport.Level.DANGER || i.level == HealthReport.Level.WARN) ui.note(i.line());

        ui.button("重新讀取", () -> load(false));
        ui.button("進階檢查（會要求 root，只讀取）", () -> load(true));
        if (Environment.isExternalStorageManager()) ui.button("匯出報告到 /sdcard/momotune", this::export);
        else ui.button("匯出需要檔案存取權：前往授權", () -> openFileAccess(this));
        ui.button("分享報告（文字）", this::share);
        ui.note("報告不含序號、MAC、IP、Wi-Fi 名稱、權杖，但會列出已安裝的閱讀 App 與無障礙服務名稱。分享前請自己看一遍。");

        for (Map.Entry<String, List<HealthReport.Item>> e : report.sections().entrySet()) {
            ui.section(e.getKey());
            for (HealthReport.Item i : e.getValue()) ui.note(i.line());
        }
        ui.show(0);
    }

    private void export() {
        HealthReport r = report;
        new Thread(() -> {
            String msg;
            try {
                String n = "health-" + BackupCore.stamp();
                BackupCore.write(n + ".txt", r.toText());
                BackupCore.write(n + ".json", new JSONObject(r.toMap()).toString(2) + "\n");
                msg = "已存成 /sdcard/momotune/" + n + ".txt 和 .json";
            } catch (Exception e) {
                msg = "匯出失敗，請檢查檔案存取權與儲存空間";
            }
            String m = msg;
            runOnUiThread(() -> android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_LONG).show());
        }).start();
    }

    private void share() {
        Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "momotune 健康報告").putExtra(Intent.EXTRA_TEXT, report.toText());
        try { startActivity(Intent.createChooser(i, "分享報告")); } catch (android.content.ActivityNotFoundException e) {
            android.widget.Toast.makeText(this, "沒有可以分享的 App，請改用匯出", android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** 開啟這個 App 的「所有檔案存取權」設定頁；系統沒有那一頁就退到清單頁。 */
    static void openFileAccess(Activity a) {
        try {
            a.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + a.getPackageName())));
        } catch (android.content.ActivityNotFoundException e) {
            try { a.startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); } catch (android.content.ActivityNotFoundException x) {
                android.widget.Toast.makeText(a, "請用電腦授權：adb shell appops set " + a.getPackageName() + " MANAGE_EXTERNAL_STORAGE allow", android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }
}
