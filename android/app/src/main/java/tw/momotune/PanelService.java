// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.accessibilityservice.AccessibilityService;
import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.ilshang2.hyreadbatch.app.Host;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 側邊面板：螢幕邊緣一條細長觸發區，點一下或往內滑展開常用按鈕。
 * 只接收視窗狀態改變（哪個 App 到前景），沒有讀取畫面內容的權限；不輪詢，面板展開時才建立、收合就釋放。
 */
@SuppressLint("ClickableViewAccessibility")
public class PanelService extends AccessibilityService {
    static final String PREFS = "panel";
    private static final int STRIP_DP = 16, STRIP_HEIGHT_DP = 96;

    private static PanelService instance;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refreshNow;
    private PanelLogic logic;
    private WindowManager wm;
    private View strip, panel;
    private Set<String> ime = new HashSet<>();
    private String imeSetting = "";
    private boolean onSwitch;
    private BroadcastReceiver wake;
    /** 圖書館登入批次進行中：收起觸發區與面板、不自動全刷，免得登入助手的手勢點到面板按鈕。 */
    private boolean held;

    static boolean running() { return instance != null; }

    /** PanelActivity 改了選項後立即套用。 */
    static void reload() { if (instance != null) instance.applyPrefs(); }

    /** 不需要任何權限就能把自己關掉；沒在執行時回傳 false。 */
    static boolean stop() {
        if (instance == null) return false;
        instance.disableSelf();
        return true;
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, MODE_PRIVATE); }

    // ---------------------------------------------------------------- 生命週期

    @Override
    protected void onServiceConnected() {
        instance = this;
        if (logic == null) logic = new PanelLogic(getPackageName());
        wm = getSystemService(WindowManager.class);
        held = Host.batchRunning();
        Host.setListener(this::syncBatch);
        applyPrefs();
    }

    private void syncBatch() {
        boolean busy = Host.batchRunning();
        if (instance != this || busy == held) return;
        held = busy;
        closePanel();
        if (busy) { h.removeCallbacks(refresh); removeStrip(); } else addStrip();
    }

    @Override
    public boolean onUnbind(Intent i) {
        teardown();
        return false;
    }

    @Override
    public void onDestroy() {
        teardown();
        super.onDestroy();
    }

    private void teardown() {
        if (instance == this) { instance = null; Host.setListener(null); }
        h.removeCallbacksAndMessages(null);
        listenWake(false);
        closePanel();
        removeStrip();
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (instance != this) return;
        closePanel();
        addStrip();   // 轉向後高度不同，重新算位置
    }

    private void applyPrefs() {
        SharedPreferences p = prefs(this);
        onSwitch = p.getBoolean("refreshSwitch", false);
        listenWake(p.getBoolean("refreshWake", false));
        closePanel();
        addStrip();
    }

    // ---------------------------------------------------------------- 事件

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (logic == null || e.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return;
        CharSequence pkg = e.getPackageName(), cls = e.getClassName();
        if (pkg == null) return;
        if (logic.onWindow(pkg.toString(), cls == null ? null : cls.toString(), inputMethods()) && onSwitch) scheduleRefresh();
    }

    /** 已啟用的輸入法套件；設定沒變就用上次的結果。 */
    private Set<String> inputMethods() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_INPUT_METHODS);
        if (s == null) s = "";
        if (!s.equals(imeSetting)) {
            Set<String> n = new HashSet<>();
            for (String one : s.split(":")) {
                int i = one.indexOf('/');
                if (i > 0) n.add(one.substring(0, i));
            }
            ime = n;
            imeSetting = s;
        }
        return ime;
    }

    private void listenWake(boolean on) {
        if (on && wake == null) {
            wake = new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { scheduleRefresh(); }
            };
            registerReceiver(wake, new IntentFilter(Intent.ACTION_SCREEN_ON));
        } else if (!on && wake != null) {
            unregisterReceiver(wake);
            wake = null;
        }
    }

    private void scheduleRefresh() {
        h.removeCallbacks(refresh);
        if (held) return;
        h.postDelayed(refresh, logic.refreshDelay(SystemClock.uptimeMillis()));
    }

    private void refreshNow() {
        logic.onRefreshed(SystemClock.uptimeMillis());
        Eink.fullRefresh();
    }

    // ---------------------------------------------------------------- 觸發區

    private boolean right() { return prefs(this).getBoolean("right", true); }

    private void addStrip() {
        removeStrip();
        if (held) return;
        boolean right = right(), line = prefs(this).getBoolean("line", true);
        int w = dp(STRIP_DP), height = dp(STRIP_HEIGHT_DP);
        View v = new View(this) {
            @Override
            protected void onDraw(Canvas c) {
                if (!line) return;
                Paint p = new Paint();
                p.setColor(Color.BLACK);
                int t = dp(2);
                c.drawRect(right ? getWidth() - t : 0, 0, right ? getWidth() : t, getHeight(), p);
            }
        };
        float slop = dp(8);
        float[] down = new float[2];
        boolean[] opened = new boolean[1];
        v.setOnTouchListener((x, e) -> {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) {
                down[0] = e.getRawX(); down[1] = e.getRawY(); opened[0] = false;
            } else if ((a == MotionEvent.ACTION_MOVE || a == MotionEvent.ACTION_UP) && !opened[0]
                    && PanelLogic.opens(e.getRawX() - down[0], e.getRawY() - down[1], right, a == MotionEvent.ACTION_UP, slop)) {
                opened[0] = true;
                h.post(this::openPanel);
            }
            return true;
        });
        // 這一小段不要觸發系統的邊緣「返回」手勢，否則往內滑會同時展開面板又返回
        v.setSystemGestureExclusionRects(java.util.Collections.singletonList(new android.graphics.Rect(0, 0, w, height)));
        WindowManager.LayoutParams lp = window(w, height);
        lp.gravity = Gravity.TOP | (right ? Gravity.RIGHT : Gravity.LEFT);
        // 中間高度是音量鍵翻頁點擊的位置，所以只放在上方或下方四分之一處
        int pct = prefs(this).getBoolean("low", false) ? 75 : 25;
        DisplayMetrics m = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(m);
        lp.y = m.heightPixels * pct / 100 - height / 2;
        try {
            wm.addView(v, lp);
            strip = v;
        } catch (RuntimeException ex) {
            Log.w(Eink.TAG, "panel strip", ex);
        }
    }

    private void removeStrip() {
        if (strip != null) { try { wm.removeViewImmediate(strip); } catch (RuntimeException ignored) {} }
        strip = null;
    }

    private WindowManager.LayoutParams window(int w, int height) {
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(w, height,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.windowAnimations = 0;
        lp.setTitle("momotune panel");
        return lp;
    }

    // ---------------------------------------------------------------- 面板

    private void closePanel() {
        if (panel != null) { try { wm.removeViewImmediate(panel); } catch (RuntimeException ignored) {} }
        panel = null;
    }

    /** 先收合再執行；delay 讓面板從畫面上消失（截圖、全刷、返回需要）。 */
    private void then(long delay, Runnable r) {
        closePanel();
        h.postDelayed(r, delay);
    }

    private void openPanel() {
        if (panel != null || held) return;
        String pkg = logic.current();
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(8), dp(8), dp(8), dp(8));

        row(col, button("全刷", false, () -> then(300, this::refreshNow)),
                button("返回", false, () -> then(200, () -> performGlobalAction(GLOBAL_ACTION_BACK))));
        if (!pkg.isEmpty()) appButtons(col, pkg);
        else label(col, "切換一次 App 後，這裡會多出該 App 的設定");
        recents(col);
        row(col, button("截圖", false, () -> then(600, () -> performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT))),
                button("鎖定", false, () -> then(200, () -> performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN))));
        boolean t = Transfer.running;
        row(col, button(t ? "傳書：開" : "傳書：關", t, () -> then(0, this::toggleTransfer)),
                button("關閉", false, this::closePanel));

        ScrollView sv = new ScrollView(this);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setVerticalScrollBarEnabled(false);
        sv.setBackground(box(Color.WHITE));
        sv.setClickable(true);   // 按到按鈕之間的空白不要關閉
        sv.addView(col);
        FrameLayout all = new FrameLayout(this);
        all.setOnClickListener(v -> closePanel());   // 點面板外面＝收合，不會誤觸翻頁
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(300), FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL | (right() ? Gravity.RIGHT : Gravity.LEFT));
        fp.setMargins(dp(8), dp(8), dp(8), dp(8));
        all.addView(sv, fp);
        try {
            wm.addView(all, window(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT));
            panel = all;
        } catch (RuntimeException e) {
            Log.w(Eink.TAG, "panel open", e);
        }
    }

    /** 目前 App 的刷新、情境組、字的大小。 */
    private void appButtons(LinearLayout col, String pkg) {
        Eink.Row cur = Eink.read(this, pkg);
        label(col, name(pkg) + (cur == null ? "" : "　" + (cur.describe().isEmpty() ? "原廠" : cur.describe())));
        if (cur != null) {
            boolean quick = cur.refreshOn == 1 && (cur.refresh == 2 || cur.refresh == 3);
            boolean clear = cur.refreshOn == 1 && (cur.refresh == 0 || cur.refresh == 1);
            row(col, button("清楚", clear, () -> change(pkg, r -> r.setRefresh(0), "刷新")),
                    button("快速", quick, () -> change(pkg, r -> r.setRefresh(2), "刷新")));
            int base = DisplayMetrics.DENSITY_DEVICE_STABLE;
            row(col, button("字小一點", false, () -> change(pkg, r -> r.setDpi(PanelLogic.dpi(r.effectiveDpi(), base, false)), "字的大小")),
                    button("字大一點", false, () -> change(pkg, r -> r.setDpi(PanelLogic.dpi(r.effectiveDpi(), base, true)), "字的大小")));
            String[] names = Presets.names(this);
            for (int i = 0; i < names.length; i += 2) {
                Button b = i + 1 < names.length ? preset(pkg, names, i + 1) : null;
                row(col, preset(pkg, names, i), b);
            }
        }
        row(col, button("App 設定", false, () -> then(0, () -> open(new Intent(this, AppSettingsActivity.class).putExtra("pkg", pkg)))), null);
    }

    private Button preset(String pkg, String[] names, int i) {
        return button(names[i], false, () -> then(0, () -> toast(Presets.apply(this, pkg, i)
                ? "已套用「" + names[i] + "」，切到別的 App 再切回來生效" : "套用失敗")));
    }

    private interface Edit { void on(Eink.Row r); }

    private void change(String pkg, Edit edit, String what) {
        closePanel();
        Eink.Row cur = Eink.read(this, pkg), next = Eink.read(this, pkg);
        if (cur == null || next == null) { toast("讀不到這個 App 的設定"); return; }
        edit.on(next);
        if (next.encode().equals(cur.encode())) { toast("已經是這個設定"); return; }
        if (!new Store(this).change(cur, next)) { toast("寫入失敗"); return; }
        toast(what.equals("刷新") ? "已設定，切到別的 App 再切回來生效"
                : "已設為 DPI " + next.dpi + "，把這個 App 關掉重開後生效");
    }

    private void recents(LinearLayout col) {
        PackageManager pm = getPackageManager();
        Set<String> homes = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0))
            homes.add(r.activityInfo.packageName);
        List<Button> b = new ArrayList<>();
        for (String p : logic.recent()) {
            Intent i = homes.contains(p) ? null : pm.getLaunchIntentForPackage(p);
            if (i == null) continue;
            b.add(button(name(p), false, () -> then(0, () -> open(i))));
            if (b.size() == 4) break;
        }
        if (b.isEmpty()) return;
        label(col, "最近的 App");
        for (int k = 0; k < b.size(); k += 2) row(col, b.get(k), k + 1 < b.size() ? b.get(k + 1) : null);
    }

    private void toggleTransfer() {
        if (Transfer.running) { Transfer.stop(this); toast("無線傳書已關閉"); return; }
        if (!Transfer.hasStorageAccess(this)) { open(new Intent(this, MainActivity.class)); toast("請先在 momotune 開啟一次無線傳書並允許存取檔案"); return; }
        Transfer.start(this);
        h.postDelayed(() -> toast(Transfer.running ? Transfer.url + "\n驗證碼 " + Transfer.pin : "無線傳書沒有開啟，請到 momotune 查看"), 1200);
    }

    private void open(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException e) {
            Log.w(Eink.TAG, "panel start", e);
            toast("打不開");
        }
    }

    // ---------------------------------------------------------------- 元件（Ui.java 需要 Activity，這裡是服務）

    private String name(String pkg) {
        try {
            PackageManager pm = getPackageManager();
            ApplicationInfo a = pm.getApplicationInfo(pkg, 0);
            return a.loadLabel(pm).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    private void label(LinearLayout col, String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(Color.BLACK);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setPadding(dp(4), dp(8), dp(4), 0);
        col.addView(t);
    }

    private void row(LinearLayout col, View a, View b) {
        LinearLayout l = new LinearLayout(this);
        for (View v : new View[]{a, b}) {
            if (v == null) continue;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            l.addView(v, lp);
        }
        col.addView(l);
    }

    private Button button(String s, boolean on, Runnable r) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(s);
        b.setMaxLines(2);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        b.setTextColor(on ? Color.WHITE : Color.BLACK);
        b.setBackground(box(on ? Color.BLACK : Color.WHITE));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(50));
        b.setMinimumHeight(dp(50));
        b.setPadding(dp(4), dp(4), dp(4), dp(4));
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private GradientDrawable box(int fill) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setStroke(dp(2), Color.BLACK);
        d.setCornerRadius(dp(8));
        return d;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }
}
