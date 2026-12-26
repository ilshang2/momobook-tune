// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.LinearLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/** 側邊面板與音量鍵翻頁方向的設定。 */
public class PanelActivity extends Activity {
    private static final String KEY = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES;
    private Ui ui;
    /** 音量鍵設定檔；null＝還沒讀到。 */
    private PanelKeys keys;
    private String keysError = "";

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Root.feature(this, "keys")) loadKeys();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    static String service(Context c) { return c.getPackageName() + "/" + PanelService.class.getName(); }

    static boolean enabled(Context c) {
        return PanelLogic.enabled(Settings.Secure.getString(c.getContentResolver(), KEY), service(c));
    }

    private void render() {
        int y = ui == null ? 0 : ui.scroll.getScrollY();
        ui = new Ui(this);
        SharedPreferences p = PanelService.prefs(this);
        ui.title("側邊面板與按鍵");
        ui.button("◀ 返回", this::finish);

        ui.section("側邊面板");
        boolean on = enabled(this);
        if (!on && p.getBoolean("want", false))
            ui.note("⚠ 面板原本是開的，但系統把它停掉了（最常見的原因是按了原廠的「清除記憶體」）。按「開」重新啟用。");
        else if (on && !PanelService.running())
            ui.note("⚠ 已啟用但服務沒有在執行。請先關再開一次。");
        LinearLayout r = ui.row();
        ui.choice(r, "關", !on, () -> enable(false));
        ui.choice(r, "開", on, () -> enable(true));
        ui.note("螢幕邊緣會有一條細線，點一下或往內滑就展開按鈕：全刷、清楚／快速、情境組、字的大小、最近 4 個 App、返回、截圖、鎖定、App 設定、無線傳書。點面板外面就收合。");
        ui.button("打開系統的無障礙設定（手動啟用）", () -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (RuntimeException e) { ui.toast("這台機器打不開無障礙設定，請用上面的「開」（需要 root 或授權）"); }
        });
        ui.note("面板是一個無障礙服務，只接收「換到哪個 App」的通知，沒有要求讀取畫面內容的權限，看不到書的內容、輸入的文字或密碼。最近的 App 只記在記憶體，不存檔、不外傳。\n「開」「關」只增減 momotune 自己這一項，其他無障礙服務會保留。\n原廠的「清除記憶體」會強制停止 momotune（白名單寫死在系統裡，無法加入），面板也會跟著關掉，要回到這裡重新開。");

        ui.section("觸發區位置");
        boolean right = p.getBoolean("right", true), low = p.getBoolean("low", false), line = p.getBoolean("line", true);
        r = ui.row();
        ui.choice(r, "右邊", right, () -> put("right", true));
        ui.choice(r, "左邊", !right, () -> put("right", false));
        r = ui.row();
        ui.choice(r, "上方", !low, () -> put("low", false));
        ui.choice(r, "下方", low, () -> put("low", true));
        r = ui.row();
        ui.choice(r, "顯示細線", line, () -> put("line", true));
        ui.choice(r, "隱藏", !line, () -> put("line", false));
        ui.note("那一小塊（約寬 16、高 96 dp）點下去是展開面板，不會翻頁；其他地方照常。");

        ui.section("自動全刷");
        boolean sw = p.getBoolean("refreshSwitch", false), wk = p.getBoolean("refreshWake", false);
        r = ui.row();
        ui.choice(r, "換 App 後：關", !sw, () -> put("refreshSwitch", false));
        ui.choice(r, "開", sw, () -> put("refreshSwitch", true));
        r = ui.row();
        ui.choice(r, "螢幕點亮後：關", !wk, () -> put("refreshWake", false));
        ui.choice(r, "開", wk, () -> put("refreshWake", true));
        ui.note("清掉上一個畫面的殘影，畫面會閃一下。需要先開啟側邊面板。輸入法、系統視窗和同一個 App 裡換頁不會觸發，連續切換時至少隔 2.5 秒。");

        ui.section("音量鍵翻頁（需 root）");
        boolean k = Root.feature(this, "keys"), g = Root.feature(this, "gesture");
        r = ui.row();
        ui.choice(r, "關", !k, () -> feature("keys", false));
        ui.choice(r, "開", k, () -> feature("keys", true));
        ui.note("在閱讀 App 裡音量下＝下一頁、音量上＝上一頁，其他地方照常調音量。更新 momotune 之後要再按一次「開」，才會換成新版。");
        keysSection();

        ui.section("關螢幕手勢（實驗，需 root）");
        r = ui.row();
        ui.choice(r, "關", !g, () -> feature("gesture", false));
        ui.choice(r, "開", g, () -> feature("gesture", true));
        ui.note("螢幕關著時畫 O 開 HyRead、畫 M 開 momoBOOK。實測辨識率低，不建議使用。");
        ui.show(y);
    }

    private void keysSection() {
        if (!Root.feature(this, "keys")) {
            return;
        }
        if (keys == null) {
            ui.note(keysError.isEmpty() ? "讀取中…" : "讀不到設定：" + keysError);
            if (!keysError.isEmpty()) ui.button("重新讀取", () -> { keysError = ""; loadKeys(); render(); });
            return;
        }
        ui.note("一般＝音量下點右緣；直排＝音量下點左緣（由右往左翻的書）。「自動」會看書檔標示的方向，看不出來就當一般（未在實機驗證）。\n看書時長按音量鍵約 1 秒後放開，也可以把目前 App 的方向反過來，畫面會全刷一次。KOReader 自己會處理方向。");
        for (String pkg : keys.apps()) {
            String d = keys.direction(pkg);
            ui.root.addView(ui.text(label(pkg), 18, false));
            LinearLayout r = ui.row();
            if (PanelKeys.canAuto(pkg)) ui.choice(r, "自動", d.equals(PanelKeys.AUTO), () -> setKey(pkg, PanelKeys.AUTO));
            ui.choice(r, "一般", d.equals(PanelKeys.NORMAL), () -> setKey(pkg, PanelKeys.NORMAL));
            ui.choice(r, "直排", d.equals(PanelKeys.REVERSE), () -> setKey(pkg, PanelKeys.REVERSE));
        }
        boolean fast = keys.get("fast_tap").equals("1");
        ui.root.addView(ui.text("快速點擊（實驗）", 18, false));
        LinearLayout r = ui.row();
        ui.choice(r, "關", !fast, () -> setKey("fast_tap", "0"));
        ui.choice(r, "開", fast, () -> setKey("fast_tap", "1"));
        ui.note("直接寫入觸控事件，不經過系統的 input 指令，預期每次翻頁少等約 1 秒。還沒在實機驗證：可能沒反應，或干擾正在進行的觸控。有問題就關掉；螢幕旋轉或觸控晶片規格不符時會自動改回原本的方式。");
    }

    private String label(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    // ---------------------------------------------------------------- 動作

    /** 音量鍵、手勢開關：安裝腳本可能要幾十秒，在背景執行。 */
    private void feature(String name, boolean on) {
        ui.toast("設定中，最多約 1 分鐘…");
        new Thread(() -> {
            boolean ok = Root.setFeature(this, name, on);
            String err = Root.lastError;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                ui.toast(ok ? (on ? "已開啟" : "已關閉") : "沒有完成：" + err);
                if (ok && on && name.equals("keys")) { keys = null; keysError = ""; loadKeys(); }
                render();
            });
        }).start();
    }

    private void put(String key, boolean v) {
        PanelService.prefs(this).edit().putBoolean(key, v).apply();
        PanelService.reload();
        render();
    }

    /** 開關服務：先用 WRITE_SECURE_SETTINGS 授權，沒有再用 root；都沒有就引導到系統設定。 */
    private void enable(boolean on) {
        PanelService.prefs(this).edit().putBoolean("want", on).apply();
        // 關閉時服務可以自己停用，不需要任何權限
        if (!on && PanelService.stop()) { ui.scroll.postDelayed(this::render, 500); return; }
        new Thread(() -> {
            // 寫入前才讀，避免蓋掉別的服務剛做的變更
            String now = Settings.Secure.getString(getContentResolver(), KEY);
            String next = on ? PanelLogic.add(now, service(this)) : PanelLogic.remove(now, service(this));
            boolean ok;
            try {
                ok = Settings.Secure.putString(getContentResolver(), KEY, next)
                        && (!on || Settings.Secure.putInt(getContentResolver(), Settings.Secure.ACCESSIBILITY_ENABLED, 1));
            } catch (SecurityException e) {
                ok = Root.su("settings put secure " + KEY + " " + PanelLogic.quote(next)
                        + (on ? " && settings put secure accessibility_enabled 1" : ""));
            }
            boolean done = ok && enabled(this) == on;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (!done) ui.toast("沒有權限自動" + (on ? "開啟" : "關閉") + "，請用下面的「打開系統的無障礙設定」手動操作");
                ui.scroll.postDelayed(this::render, 800);
            });
        }).start();
    }

    private void loadKeys() {
        new Thread(() -> {
            PanelKeys k = readKeys();
            String err = k == null ? Root.lastError : "";
            runOnUiThread(() -> { if (!isDestroyed()) { keys = k; keysError = err; render(); } });
        }).start();
    }

    private static PanelKeys readKeys() {
        String s = Root.suOut("[ ! -f " + PanelKeys.PATH + " ] || cat " + PanelKeys.PATH);
        return s == null ? null : new PanelKeys(s);
    }

    private void setKey(String key, String value) {
        new Thread(() -> {
            PanelKeys k = readKeys();   // 長按音量鍵也會改這個檔，所以重新讀
            boolean ok = false;
            if (k != null) {
                k.set(key, value);
                File f = new File(getCacheDir(), "momotune-keys.conf");
                try (FileOutputStream o = new FileOutputStream(f)) {
                    o.write(k.text().getBytes(StandardCharsets.UTF_8));
                    o.close();
                    String t = PanelKeys.PATH + ".app";
                    ok = Root.su("cp " + f.getPath() + " " + t + " && chown root:root " + t + " && chmod 644 " + t + " && mv " + t + " " + PanelKeys.PATH);
                } catch (IOException ignored) {}
            }
            boolean done = ok;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (done) keys = k; else ui.toast("寫入失敗：" + Root.lastError);
                render();
            });
        }).start();
    }
}
