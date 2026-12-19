// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 電子紙友善的設定畫面：白底黑字、大按鈕、沒有動畫。 */
public class MainActivity extends Activity {
    private static final int PAGE = 8;
    private Store store;
    private LinearLayout root;
    private List<ResolveInfo> apps;
    private int page;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        store = new Store(this);
        getWindow().setWindowAnimations(0);
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    // ---------------------------------------------------------------- 畫面

    private void render() {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.WHITE);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setVerticalScrollBarEnabled(false);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(20);
        root.setPadding(p, p, p, p);
        sv.addView(root);

        title("momotune", 30);
        note("momoBOOK 電子紙調校。設定會保留到下次修改，重開機也有效。");

        section("全域刷新");
        int g = Eink.getGlobalMode(this);
        LinearLayout row = hrow();
        row.addView(choice("清楚", g == 0 || g == 1 || g == -1, () -> global(0)));
        row.addView(choice("快速", g == 2, () -> global(2)));
        row.addView(choice("原廠", false, () -> global(null)));
        root.addView(row);
        note("清楚＝GC16（閱讀用）；快速＝DU（捲動、瀏覽，灰階較少）。有自己設定的 App 以 App 為準。切換 App 後生效。");

        LinearLayout frow = hrow();
        frow.addView(weighted(button("全螢幕刷新", Eink::fullRefresh)));
        root.addView(frow);
        note("彩色的飽和度、亮度、深度，請用原廠下拉選單的「彩色模式」磚調整；刷新與全域模式也可以用原廠的「刷新」「刷新模式」磚。");

        section("前光");
        boolean auto = android.provider.Settings.Global.getInt(getContentResolver(), "mogu_auto_light_status", 0) == 1;
        LinearLayout lrow = hrow();
        lrow.addView(choice("自動調光 開", auto, () -> autoLight(true)));
        lrow.addView(choice("關（手動）", !auto, () -> autoLight(false)));
        root.addView(lrow);
        note("原廠隱藏的功能：依光感測器自動調整亮度與色溫。重新開機後生效。需要先授權一次（見最下面）。");

        section("翻頁加速（需 root）");
        boolean fast = Root.fastOn(this);
        LinearLayout fr2 = hrow();
        fr2.addView(choice("開", fast, () -> fast(true)));
        fr2.addView(choice("關（原廠）", !fast, () -> fast(false)));
        root.addView(fr2);
        note("把 CPU 最低頻率拉到 1104 MHz、GPU 拉到 600 MHz（仍是最低電壓，不升壓），翻頁開始刷新快約 30%。開機自動套用。\n第一次使用前，先打開一次 Magisk App，之後按這裡才會跳出 root 授權視窗，按「允許」（如果沒有跳出視窗，見 GitHub 文件的「root App 授權」）。用電腦 momotune.sh 開關過的話，這裡的顯示可能不同步。");

        section("彩色對比（需 root）");
        int ct = Root.contrast(this);
        LinearLayout crow = hrow();
        crow.addView(choice("原廠 64", ct == 64, () -> contrast(64)));
        crow.addView(choice("80", ct == 80, () -> contrast(80)));
        crow.addView(choice("96", ct == 96, () -> contrast(96)));
        root.addView(crow);
        note("Rockchip 彩色處理的對比（原廠的「彩色模式」磚沒有這一項）。調高文字更黑、畫面更銳利；盲測時 80 最好（看得到數字時會覺得 96 更好），112 就太硬。立即生效，重開機保留。");

        section("待機儀表板（需 root＋HA 回報）");
        int dv = Root.dash(this);
        LinearLayout drow = hrow();
        drow.addView(choice("關（原廠）", dv < 0, () -> dash(-1)));
        drow.addView(choice("開", dv == 0, () -> dash(0)));
        drow.addView(choice("開＋立架 30 分", dv > 0, () -> dash(30)));
        root.addView(drow);
        String style = getSharedPreferences("hacard", MODE_PRIVATE).getString("style", "");
        LinearLayout srow = hrow();
        srow.addView(choice("樣式：儀表板", !"cover".equals(style), () -> style("")));
        srow.addView(choice("書封", "cover".equals(style), () -> style("cover")));
        root.addView(srow);
        note("螢幕關閉時顯示日期、農曆、天氣、HA 狀態卡、今日閱讀時間。使用中每 5 分鐘更新；「立架」在接著電源時每 30 分鐘自動叫醒重畫一次（會閃一下）。「書封」改成顯示 HyRead 最後讀的那本書封面（彩色），下方一條日期與閱讀進度。需要先裝好 ha/ 的回報腳本。");

        section("閱讀紀錄（近 30 天）");
        readingLog();

        section("每日閱讀目標");
        int goal = getSharedPreferences("hacard", MODE_PRIVATE).getInt("goal", 30);
        LinearLayout gl = hrow();
        for (int gv : new int[]{0, 15, 30, 60}) gl.addView(choice(gv == 0 ? "不設" : gv + " 分", goal == gv, () -> {
            getSharedPreferences("hacard", MODE_PRIVATE).edit().putInt("goal", gv).commit();
            sendBroadcast(new Intent(this, HaCardWidget.class).setAction(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_UPDATE));
            render();
        }));
        root.addView(gl);
        note("桌面小工具與待機儀表板會顯示今天讀了多久、有沒有達成目標（閱讀時間由 ha/ 回報腳本統計）。");

        section("實體按鍵與手勢（需 root）");
        boolean kOn = Root.feature(this, "keys"), gOn = Root.feature(this, "gesture");
        LinearLayout krow = hrow();
        krow.addView(choice("音量鍵翻頁：關", !kOn, () -> feature("keys", false)));
        krow.addView(choice("開", kOn, () -> feature("keys", true)));
        root.addView(krow);
        LinearLayout grow = hrow();
        grow.addView(choice("關螢幕手勢：關", !gOn, () -> feature("gesture", false)));
        grow.addView(choice("開", gOn, () -> feature("gesture", true)));
        root.addView(grow);
        note("音量鍵翻頁：在閱讀 App 裡音量下＝下一頁、音量上＝上一頁，其他地方照常調音量。\n關螢幕手勢：螢幕關著時畫 O（晶片常認成 U、C，也算）開 HyRead、畫 M 開 momoBOOK、往上滑回桌面（對應表 /data/adb/momotune-gesture.conf）。");

        section("無線傳書");
        LinearLayout trow = hrow();
        trow.addView(choice("關", !Transfer.running, () -> { Transfer.stop(this); sv.postDelayed(this::render, 500); }));
        trow.addView(choice("開", Transfer.running, () -> { Transfer.start(this); sv.postDelayed(this::render, 800); }));
        root.addView(trow);
        note(Transfer.running
                ? "手機或電腦（同一個 Wi-Fi）用瀏覽器打開：\n" + Transfer.url + "\n驗證碼：" + Transfer.pin + "\n檔案會存到 /sdcard/Books。閒置 30 分鐘自動關閉。"
                : "打開後，用手機或電腦的瀏覽器把 EPUB／PDF 傳到閱讀器（/sdcard/Books），不用接線。");

        section("每個 App");
        note("點 App 設定刷新模式、字的大小（DPI）、每幾頁全刷一次。App 至少要打開過一次。");
        appList();

        section("還原");
        root.addView(button("全部還原（全域、自動調光、翻頁加速、對比、所有改過的 App）", this::resetAll));

        section("說明");
        note("「全域刷新」和「前光」需要用電腦授權一次（全域刷新也可以用原廠的「刷新模式」磚）：\nadb shell pm grant tw.momotune android.permission.WRITE_SECURE_SETTINGS");

        setContentView(sv);
    }

    private void appList() {
        if (apps == null) {
            Intent i = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            PackageManager pm = getPackageManager();
            apps = new ArrayList<>(pm.queryIntentActivities(i, 0));
            java.util.Set<String> seen = new java.util.HashSet<>();
            apps.removeIf(r -> r.activityInfo.packageName.equals(getPackageName()) || !seen.add(r.activityInfo.packageName));
            Collator col = Collator.getInstance(Locale.TAIWAN);
            apps.sort((a, b2) -> col.compare(a.loadLabel(pm).toString(), b2.loadLabel(pm).toString()));
        }
        int pages = Math.max(1, (apps.size() + PAGE - 1) / PAGE);
        page = Math.min(page, pages - 1);
        PackageManager pm = getPackageManager();
        java.util.Map<String, Integer> names = new java.util.HashMap<>();
        for (ResolveInfo r : apps) names.merge(r.loadLabel(pm).toString(), 1, Integer::sum);
        for (int k = page * PAGE; k < Math.min(apps.size(), (page + 1) * PAGE); k++) {
            ResolveInfo r = apps.get(k);
            String pkg = r.activityInfo.packageName;
            Eink.Row row = Eink.read(this, pkg);
            String desc = row == null ? "尚未開過" : (store.changed(pkg) ? row.describe() : "原廠");
            if (desc.isEmpty()) desc = "原廠";
            String label = r.loadLabel(pm).toString();
            if (names.getOrDefault(label, 0) > 1) label = label + "（" + pkg + "）";
            String shown = label;
            Button btn = button(shown + "　—　" + desc, () -> appDialog(shown, pkg));
            btn.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            root.addView(btn);
        }
        LinearLayout nav = hrow();
        nav.addView(weighted(button("◀ 上一頁", () -> { if (page > 0) { page--; render(); } })));
        TextView t = text((page + 1) + " / " + pages, 18, false);
        t.setGravity(Gravity.CENTER);
        nav.addView(t, new LinearLayout.LayoutParams(0, dp(56), 1));
        nav.addView(weighted(button("下一頁 ▶", () -> { if (page < pages - 1) { page++; render(); } })));
        root.addView(nav);
    }

    // ---------------------------------------------------------------- 動作

    private void global(Integer mode) {
        if (!Eink.setGlobalMode(this, mode)) {
            Toast.makeText(this, "需要先授權一次（見本頁最下面）", Toast.LENGTH_LONG).show();
            return;
        }
        render();
    }

    private void autoLight(boolean on) {
        try {
            android.content.ContentResolver cr = getContentResolver();
            if (on) {
                android.provider.Settings.Global.putInt(cr, "mogu_auto_light_status", 1);
                android.provider.Settings.Global.putInt(cr, "mogu_auto_warm_status", 1);
            } else {
                android.provider.Settings.Global.putString(cr, "mogu_auto_light_status", null);
                android.provider.Settings.Global.putString(cr, "mogu_auto_warm_status", null);
            }
            Toast.makeText(this, "已設定，重新開機後生效", Toast.LENGTH_LONG).show();
        } catch (SecurityException e) {
            Toast.makeText(this, "需要先授權一次（見本頁最下面）", Toast.LENGTH_LONG).show();
        }
        render();
    }

    private void fast(boolean on) {
        Toast.makeText(this, "設定中…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            boolean ok = Root.setFast(this, on);
            runOnUiThread(() -> {
                Toast.makeText(this, ok ? (on ? "已開啟翻頁加速" : "已關閉翻頁加速") : "沒有 root 權限：請先打開一次 Magisk App，再按一次並選「允許」", Toast.LENGTH_LONG).show();
                render();
            });
        }).start();
    }

    private void style(String v) {
        getSharedPreferences("hacard", MODE_PRIVATE).edit().putString("style", v).commit();
        if (Root.dash(this) >= 0) {
            // 立刻重畫並交給 root 複製到待機圖位置
            new Thread(() -> {
                if ("cover".equals(v)) Root.su("f=$(sed -n 's:.*<string name=\"LastReadCover\">\\(.*\\)</string>.*:\\1:p' /data/data/com.hyread.reader.v3/shared_prefs/HIBERNATE_PIC.xml); d=/data/data/tw.momotune/files; [ -s \"$f\" ] && cp \"$f\" $d/cover.jpg && chown $(stat -c %u:%g $d) $d/cover.jpg && chmod 600 $d/cover.jpg");
                try { Standby.render(this); } catch (Exception ignored) {}
                Root.su("cp /data/data/tw.momotune/files/standby.png /data/mogu/dash.tmp && mv /data/mogu/dash.tmp /data/mogu/dash.png && chown system:system /data/mogu/dash.png && chmod 644 /data/mogu/dash.png");
            }).start();
        }
        render();
    }

    /** 近 30 天每天幾分鐘：一行一天的文字長條（電子紙上清楚、不用畫圖）。 */
    private void readingLog() {
        String r30 = getSharedPreferences("hacard", MODE_PRIVATE).getString("r30", "");
        if (r30.isEmpty()) { note("還沒有資料：需要 ha/ 回報腳本，閱讀 App 在前景時每 5 分鐘累計一次。"); return; }
        String[] d = r30.split(",");
        int[] m = new int[d.length];
        int week = 0, month = 0, best = 0, run = 0, max = 1;
        for (int i = 0; i < d.length; i++) {
            try { m[i] = Integer.parseInt(d[i].trim()); } catch (NumberFormatException e) { m[i] = 0; }
            month += m[i]; if (i >= d.length - 7) week += m[i];
            run = m[i] >= 5 ? run + 1 : 0; best = Math.max(best, run); max = Math.max(max, m[i]);
        }
        note("本週 " + week + " 分　近 30 天 " + month + " 分（約 " + (month / 60) + " 小時）　最長連續 " + best + " 天");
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
        root.addView(tv);
    }

    private void feature(String name, boolean on) {
        new Thread(() -> {
            boolean ok = Root.setFeature(this, name, on);
            runOnUiThread(() -> {
                Toast.makeText(this, ok ? (on ? "已開啟" : "已關閉") : "沒有 root 權限", Toast.LENGTH_SHORT).show();
                render();
            });
        }).start();
    }

    private void dash(int v) {
        new Thread(() -> {
            boolean ok = Root.setDash(this, v);
            runOnUiThread(() -> {
                Toast.makeText(this, ok ? (v < 0 ? "已改回原廠待機圖" : "待機儀表板已開啟，下一輪（5 分鐘內）生效") : "沒有 root 權限，或還沒裝 HA 回報腳本", Toast.LENGTH_LONG).show();
                render();
            });
        }).start();
    }

    private void contrast(int v) {
        new Thread(() -> {
            boolean ok = Root.setContrast(this, v);
            runOnUiThread(() -> {
                Toast.makeText(this, ok ? "對比已設為 " + v : "沒有 root 權限：請先打開一次 Magisk App，再按一次並選「允許」", Toast.LENGTH_LONG).show();
                render();
            });
        }).start();
    }

    private void appDialog(String label, String pkg) {
        Eink.Row cur = Eink.read(this, pkg);
        if (cur == null) {
            Toast.makeText(this, "請先把「" + label + "」打開一次", Toast.LENGTH_LONG).show();
            return;
        }
        String[] items = {
                "刷新：清楚（閱讀）", "刷新：快速（捲動、瀏覽）", "刷新：原廠",
                "字小一點（DPI 270）", "字再小一點（DPI 240）", "字大一點（DPI 330）", "字的大小：原廠",
                "每 5 頁全刷一次", "每 10 頁全刷一次", "全刷：原廠",
                "還原這個 App"};
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle(label)
                .setItems(items, (d, w) -> {
                    store.remember(cur);
                    Eink.Row r = Eink.read(this, pkg);
                    if (r == null) return;
                    switch (w) {
                        case 0: r.refresh = 0; r.refreshOn = 1; break;
                        case 1: r.refresh = 2; r.refreshOn = 1; break;
                        case 2: refreshOriginal(r); break;
                        case 3: r.dpi = 270; r.dpiOn = 1; break;
                        case 4: r.dpi = 240; r.dpiOn = 1; break;
                        case 5: r.dpi = 330; r.dpiOn = 1; break;
                        case 6: dpiOriginal(r); break;
                        case 7: r.freq = 5; r.refreshOn = 1; break;
                        case 8: r.freq = 10; r.refreshOn = 1; break;
                        case 9: r.freq = store.original(pkg).freq; break;
                        case 10: r = store.original(pkg); store.forget(pkg); break;
                    }
                    boolean ok = Eink.write(this, r);
                    if (w >= 3 && w <= 6 || w == 10) restart(pkg);
                    Toast.makeText(this, ok ? "已設定，下次切到這個 App 時生效" : "寫入失敗", Toast.LENGTH_SHORT).show();
                    render();
                })
                .show();
    }

    private void refreshOriginal(Eink.Row r) {
        Eink.Row o = store.original(r.pkg);
        r.refresh = o.refresh;
        r.freq = o.freq;
        r.refreshOn = o.refreshOn;
    }

    private void dpiOriginal(Eink.Row r) {
        Eink.Row o = store.original(r.pkg);
        r.dpi = o.dpi;
        r.dpiOn = o.dpiOn;
    }

    /** DPI 只在 App 建立畫面時讀取，所以關掉它，下次打開就是新大小。 */
    private void restart(String pkg) {
        try {
            android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
            am.killBackgroundProcesses(pkg);
        } catch (Throwable ignored) {}
    }

    private void resetAll() {
        Eink.setGlobalMode(this, null);
        try {
            android.provider.Settings.Global.putString(getContentResolver(), "mogu_auto_light_status", null);
            android.provider.Settings.Global.putString(getContentResolver(), "mogu_auto_warm_status", null);
        } catch (SecurityException ignored) {}
        if (Root.fastOn(this)) new Thread(() -> Root.setFast(this, false)).start();
        if (Root.contrast(this) != 64) new Thread(() -> Root.setContrast(this, 64)).start();
        int n = 0;
        for (String pkg : new ArrayList<>(store.allOriginals().keySet())) {
            Eink.Row o = store.original(pkg);
            if (o != null && Eink.write(this, o)) { store.forget(pkg); n++; }
        }
        Toast.makeText(this, "已還原，含 " + n + " 個 App", Toast.LENGTH_LONG).show();
        render();
    }

    // ---------------------------------------------------------------- 元件

    private Button choice(String s, boolean on, Runnable r) {
        Button b = button(s, r);
        if (on) {
            b.setTextColor(Color.WHITE);
            b.setBackground(box(Color.BLACK));
        }
        b.setLayoutParams(new LinearLayout.LayoutParams(0, dp(56), 1));
        return b;
    }

    private Button button(String s, Runnable r) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(s);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        b.setTextColor(Color.BLACK);
        b.setBackground(box(Color.WHITE));
        b.setStateListAnimator(null);
        b.setOnClickListener(v -> r.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setMinHeight(dp(56));
        b.setLayoutParams(lp);
        return b;
    }

    private LinearLayout.LayoutParams fixed(int w) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(w), dp(56));
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        return lp;
    }

    private Button weighted(Button b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        lp.setMargins(dp(4), dp(4), dp(4), dp(4));
        b.setLayoutParams(lp);
        return b;
    }

    private GradientDrawable box(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(2), Color.BLACK);
        d.setCornerRadius(dp(10));
        return d;
    }

    private LinearLayout hrow() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private void title(String s, int sp) { root.addView(text(s, sp, true)); }

    private void section(String s) {
        TextView t = text(s, 22, true);
        t.setPadding(0, dp(24), 0, dp(6));
        root.addView(t);
    }

    private void note(String s) {
        TextView t = text(s, 15, false);
        t.setPadding(0, dp(4), 0, dp(4));
        root.addView(t);
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.BLACK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
