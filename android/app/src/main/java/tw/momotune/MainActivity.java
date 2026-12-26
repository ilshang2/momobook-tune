// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;

/** 主畫面：常用的開關在這裡，其餘功能各自一頁。白底黑字、大按鈕、沒有動畫。 */
public class MainActivity extends Activity {
    private static final int PAGE = 8;
    private static final String GRANT = "需要先用電腦授權一次（見本頁最下面）";
    private Store store;
    private Ui ui;
    private List<ResolveInfo> apps;
    private int page;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    // ---------------------------------------------------------------- 畫面

    private void render() {
        if (isFinishing() || isDestroyed()) return;
        int y = ui == null ? 0 : ui.scroll.getScrollY();
        ui = new Ui(this);
        ui.title("momotune");
        ui.note("momoBOOK 電子紙調校。設定會保留到下次修改。");

        LinearLayout r = ui.row();
        ui.choice(r, "全螢幕刷新", false, Eink::fullRefresh);
        ui.choice(r, "側邊面板與按鍵", false, () -> open(PanelActivity.class));
        r = ui.row();
        ui.choice(r, "圖書館到期提醒", false, () -> open(DueActivity.class));
        ui.choice(r, "健康檢查", false, () -> open(HealthActivity.class));
        r = ui.row();
        ui.choice(r, "備份與匯入", false, () -> open(BackupActivity.class));
        ui.choice(r, "全部還原", false, this::confirmReset);

        ui.section("圖書館一鍵登入（HyRead）");
        ui.button("圖書館一鍵登入（HyRead）", () -> startActivity(io.github.ilshang2.hyreadbatch.app.Host.intent(this)));
        ui.note("輸入一次帳號密碼，自動在 HyRead 逐館「新增圖書館＋登入」。各館要用同一組帳密；要先開啟它自己的無障礙服務。併入 momotune 後未在實機驗證。");

        ui.section("每個 App");
        ui.note("點 App 設定刷新、字的大小、全刷間隔，或一次套用「小說／漫畫／網頁」等情境。App 至少要打開過一次。");
        appList();

        transfer();
        display();
        standby();

        ui.section("閱讀紀錄（近 30 天）");
        readingLog();
        goal();

        ui.section("說明");
        ui.note("「全域刷新」和「自動調光」需要用電腦授權一次（全域刷新也可以用原廠的「刷新模式」磚）：\nadb shell pm grant tw.momotune android.permission.WRITE_SECURE_SETTINGS\n\n"
                + "標「需 root」的功能，第一次使用前先打開一次 Magisk App，再按開關並選「允許」。\n\n"
                + "原廠的「清除記憶體」會停掉 momotune（側邊面板、到期提醒、立架更新會跟著停），再打開一次 momotune 就會恢復鬧鐘。");
        ui.show(y);
    }

    private void transfer() {
        ui.section("無線傳書");
        if (!Transfer.hasStorageAccess(this)) {
            ui.note("要把書存到 /sdcard/Books，需要先允許「所有檔案存取權」。");
            ui.button("去授權", () -> {
                try { startActivity(Transfer.storageAccessIntent(this)); }
                catch (android.content.ActivityNotFoundException e) {
                    alert("這台沒有授權畫面", "請用電腦執行一次：\nadb shell appops set tw.momotune MANAGE_EXTERNAL_STORAGE allow");
                }
            });
            return;
        }
        LinearLayout r = ui.row();
        ui.choice(r, "關", !Transfer.running, () -> { Transfer.stop(this); later(500); });
        ui.choice(r, "開", Transfer.running, () -> { Transfer.start(this); later(800); later(2500); });
        if (Transfer.running) {
            ui.note("手機或電腦連同一個 Wi-Fi，掃 QR code 或用瀏覽器打開：\n" + Transfer.url + "\n驗證碼：" + Transfer.pin + "\n可以上傳，也可以下載書和 KOReader 書摘。閒置 30 分鐘自動關閉。");
            ImageView v = new ImageView(this);
            v.setImageBitmap(TransferQr.render(Transfer.url, ui.dp(200)));
            ui.root.addView(v, new LinearLayout.LayoutParams(ui.dp(200), ui.dp(200)));
        } else {
            ui.note("打開後，用手機或電腦的瀏覽器傳書到 /sdcard/Books，不用接線。");
        }
        String err = Transfer.error;
        if (err != null && !err.isEmpty()) ui.note("⚠ " + err);
        ui.note("連線沒有加密，只在家裡等信任的 Wi-Fi 使用，用完就關。");
    }

    private void display() {
        ui.section("全域刷新");
        int g = Eink.getGlobalMode(this);
        LinearLayout r = ui.row();
        ui.choice(r, "清楚", g == 0 || g == 1, () -> global(0));
        ui.choice(r, "快速", g == 2, () -> global(2));
        ui.choice(r, "原廠", g == -1, () -> global(null));
        ui.note("清楚＝GC16（閱讀用）；快速＝DU（捲動、瀏覽，灰階較少）。有自己設定的 App 以 App 為準，切換 App 後生效。\n"
                + "⚠ 原廠「刷新模式」磚裡的「清晰模式」請不要選：它寫入的值在這台實測會讓畫面停住。");

        ui.section("黑白顯示");
        boolean mono = Eink.mono(this);
        r = ui.row();
        ui.choice(r, "彩色（原廠）", !mono, () -> mono(false));
        ui.choice(r, "黑白", mono, () -> mono(true));
        ui.note("和原廠「刷新模式」磚的「黑白顯示模式」相同，整台一起切換，不需要 root。系統不讓 App 讀回目前的值，這裡顯示的是上次在 momotune 選的；用原廠磚改過的話，以畫面為準。");

        ui.section("前光");
        boolean auto = android.provider.Settings.Global.getInt(getContentResolver(), "mogu_auto_light_status", 0) == 1;
        r = ui.row();
        ui.choice(r, "自動調光 開", auto, () -> autoLight(true));
        ui.choice(r, "關（手動）", !auto, () -> autoLight(false));
        ui.note("原廠隱藏的功能：依光感測器自動調整亮度與色溫。重新開機後生效。");

        ui.section("翻頁加速（需 root）");
        boolean fast = Root.fastOn(this);
        r = ui.row();
        ui.choice(r, "開", fast, () -> root(() -> Root.setFast(this, true), "已開啟翻頁加速"));
        ui.choice(r, "關（原廠）", !fast, () -> root(() -> Root.setFast(this, false), "已關閉翻頁加速"));
        ui.note("CPU 最低 1104 MHz、GPU 最低 600 MHz（仍是最低電壓，不升壓），翻頁開始刷新快約 30%。開機自動套用。用電腦 momotune.sh 開關過的話，這裡的顯示可能不同步。");

        ui.section("彩色對比（需 root）");
        int ct = Root.contrast(this);
        r = ui.row();
        for (int v : new int[]{64, 80, 96})
            ui.choice(r, v == 64 ? "原廠 64" : "" + v, ct == v, () -> root(() -> Root.setContrast(this, v), "對比已設為 " + v));
        ui.note("調高文字更黑、畫面更銳利；盲測時 80 最好。立即生效，重開機保留。");
    }

    private void standby() {
        ui.section("待機儀表板（需 root＋回報腳本）");
        int dv = Root.dash(this);
        LinearLayout r = ui.row();
        ui.choice(r, "關（原廠）", dv < 0, () -> dash(-1));
        ui.choice(r, "開", dv == 0, () -> dash(0));
        ui.choice(r, "開＋立架 30 分", dv > 0, () -> dash(30));
        String style = getSharedPreferences("hacard", MODE_PRIVATE).getString("style", "");
        r = ui.row();
        ui.choice(r, "樣式：儀表板", !"cover".equals(style), () -> style(""));
        ui.choice(r, "書封", "cover".equals(style), () -> style("cover"));
        ui.note("關螢幕時顯示日期、天氣、HA 狀態卡、今日閱讀、圖書館到期。「立架」在接著電源時每 30 分鐘叫醒重畫一次（會閃一下）。「書封」顯示最近讀的那本書。\n"
                + "休眠中不會更新：HA 警示要等下次醒來才會出現，不可以當安全警報用。");
    }

    private void goal() {
        ui.section("每日閱讀目標");
        int goal = getSharedPreferences("hacard", MODE_PRIVATE).getInt("goal", 30);
        LinearLayout r = ui.row();
        for (int gv : new int[]{0, 15, 30, 60}) ui.choice(r, gv == 0 ? "不設" : gv + " 分", goal == gv, () -> {
            getSharedPreferences("hacard", MODE_PRIVATE).edit().putInt("goal", gv).commit();
            HaCardWidget.refresh(this);
            render();
        });
    }

    private void appList() {
        PackageManager pm = getPackageManager();
        if (apps == null) {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            apps = new ArrayList<>(pm.queryIntentActivities(i, 0));
            java.util.Set<String> seen = new java.util.HashSet<>();
            apps.removeIf(x -> x.activityInfo.packageName.equals(getPackageName()) || !seen.add(x.activityInfo.packageName));
            Collator col = Collator.getInstance(Locale.TAIWAN);
            apps.sort((a, b2) -> col.compare(a.loadLabel(pm).toString(), b2.loadLabel(pm).toString()));
        }
        int pages = Math.max(1, (apps.size() + PAGE - 1) / PAGE);
        page = Math.min(page, pages - 1);
        java.util.Map<String, Integer> names = new java.util.HashMap<>();
        for (ResolveInfo x : apps) names.merge(x.loadLabel(pm).toString(), 1, Integer::sum);
        for (int k = page * PAGE; k < Math.min(apps.size(), (page + 1) * PAGE); k++) {
            ResolveInfo x = apps.get(k);
            String pkg = x.activityInfo.packageName;
            Eink.Row row = Eink.read(this, pkg);
            String desc;
            if (row == null) desc = Eink.whyMissing(this, pkg) == Eink.Missing.NO_TABLE ? "這台沒有設定表" : "尚未開過";
            else desc = store.changed(pkg) ? row.describe() : "原廠";
            if (desc.isEmpty()) desc = "原廠";
            String label = x.loadLabel(pm).toString();
            if (names.getOrDefault(label, 0) > 1) label += "（" + pkg + "）";
            Button btn = ui.button(label + "　—　" + desc, () -> startActivity(new Intent(this, AppSettingsActivity.class).putExtra("pkg", pkg)));
            btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        }
        LinearLayout nav = ui.row();
        ui.choice(nav, "◀ 上一頁", false, () -> { if (page > 0) { page--; render(); } });
        TextView t = ui.text((page + 1) + " / " + pages, 18, false);
        t.setGravity(Gravity.CENTER);
        nav.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        ui.choice(nav, "下一頁 ▶", false, () -> { if (page < pages - 1) { page++; render(); } });
    }

    /** 近 30 天每天幾分鐘：一行一天的文字長條（電子紙上清楚、不用畫圖）。 */
    private void readingLog() {
        String r30 = getSharedPreferences("hacard", MODE_PRIVATE).getString("r30", "");
        if (r30.isEmpty()) { ui.note("還沒有資料：需要 ha/ 回報腳本（沒有 Home Assistant 也能用）。"); return; }
        String[] d = r30.split(",");
        int[] m = new int[d.length];
        int week = 0, month = 0, best = 0, run = 0, max = 1;
        for (int i = 0; i < d.length; i++) {
            try { m[i] = Integer.parseInt(d[i].trim()); } catch (NumberFormatException e) { m[i] = 0; }
            month += m[i]; if (i >= d.length - 7) week += m[i];
            run = m[i] >= 5 ? run + 1 : 0; best = Math.max(best, run); max = Math.max(max, m[i]);
        }
        ui.note("本週 " + week + " 分　近 30 天 " + month + " 分（約 " + (month / 60) + " 小時）　最長連續 " + best + " 天");
        StringBuilder sb = new StringBuilder();
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.add(java.util.Calendar.DAY_OF_MONTH, -(m.length - 1));
        for (int i = 0; i < m.length; i++) {
            if (m[i] > 0 || i >= m.length - 7) {
                int bars = (int) Math.round(20.0 * m[i] / max);
                sb.append(String.format(java.util.Locale.ROOT, "%2d/%02d ", c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH)))
                  .append("█".repeat(bars)).append(m[i] > 0 ? " " + m[i] + " 分" : " —").append('\n');
            }
            c.add(java.util.Calendar.DAY_OF_MONTH, 1);
        }
        TextView tv = new TextView(this);
        tv.setText(sb.toString().trim());
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextSize(16);
        tv.setTextColor(0xFF000000);
        tv.setPadding(8, 4, 8, 12);
        ui.root.addView(tv);
    }


    // ---------------------------------------------------------------- 動作

    private void open(Class<? extends Activity> c) { startActivity(new Intent(this, c)); }

    private void later(int ms) { ui.scroll.postDelayed(this::render, ms); }

    private void alert(String title, String msg) {
        if (isFinishing() || isDestroyed()) return;
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(title).setMessage(msg).setPositiveButton("知道了", null).show();
    }

    private void global(Integer mode) {
        if (!Eink.setGlobalMode(this, mode)) { ui.toast(GRANT); return; }
        render();
    }

    private void mono(boolean on) {
        ui.toast(Eink.setMono(this, on) ? (on ? "已切換黑白" : "已切換彩色") : "沒有切換成功");
        Eink.fullRefresh();
        render();
    }

    private void autoLight(boolean on) {
        try {
            android.content.ContentResolver cr = getContentResolver();
            for (String k : new String[]{"mogu_auto_light_status", "mogu_auto_warm_status"})
                android.provider.Settings.Global.putString(cr, k, on ? "1" : null);
            ui.toast("已設定，重新開機後生效");
        } catch (SecurityException e) {
            ui.toast(GRANT);
        }
        render();
    }

    /** 在背景執行需要 root 的動作；失敗時顯示 Root.lastError。 */
    private void root(BooleanSupplier act, String done) {
        ui.toast("設定中…");
        new Thread(() -> {
            boolean ok = act.getAsBoolean();
            String err = Root.lastError;
            runOnUiThread(() -> {
                if (ok) ui.toast(done);
                else alert("沒有完成", err == null || err.isEmpty() ? "沒有 root 權限：請先打開一次 Magisk App，再按一次並選「允許」。" : err);
                render();
            });
        }).start();
    }

    private void dash(int v) {
        root(() -> Root.setDash(this, v), v < 0 ? "已改回原廠待機圖" : "待機儀表板已開啟，下一次更新時生效");
    }

    private void style(String v) {
        getSharedPreferences("hacard", MODE_PRIVATE).edit().putString("style", v).commit();
        if (Root.dash(this) >= 0) new Thread(() -> {
            // 先用手邊的資料重畫，再交給 root 放到待機圖位置；最新書封由回報腳本下一輪補上
            try { Standby.render(this); } catch (Exception e) { android.util.Log.w(Eink.TAG, "待機圖", e); return; }
            Root.su("cp /data/data/tw.momotune/files/standby.png /data/mogu/dash.tmp && mv /data/mogu/dash.tmp /data/mogu/dash.png && chown system:system /data/mogu/dash.png && chmod 644 /data/mogu/dash.png");
        }).start();
        render();
    }

    private void confirmReset() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("全部還原？")
                .setMessage("會把 momotune 改過的刷新、字的大小、黑白、調光、翻頁加速、對比、待機圖、按鍵與手勢，改回第一次修改前的值。書和閱讀紀錄不會刪除。")
                .setNegativeButton("取消", null)
                .setPositiveButton("還原", (d, w) -> {
                    ui.toast("還原中…");
                    new Thread(() -> {
                        List<String> out = BackupCore.resetAll(this);
                        runOnUiThread(() -> { render(); alert("還原結果", String.join("\n", out)); });
                    }).start();
                }).show();
    }
}
