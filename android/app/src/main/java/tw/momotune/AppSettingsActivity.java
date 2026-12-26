// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.LinearLayout;

import java.util.List;
import java.util.function.Consumer;

/** 單一 App 的顯示設定。用 putExtra("pkg", 套件名) 開啟。只放切換 App 時真的會套用、而且能還原的項目。 */
public class AppSettingsActivity extends Activity {
    private static final int[] DPI = {240, 270, 300, 330, 360}, FREQ = {3, 5, 10, 20};
    private String pkg;
    private Store store;
    private Ui ui;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        pkg = getIntent().getStringExtra("pkg");
        store = new Store(this);
        if (pkg == null || pkg.isEmpty()) finish();
    }

    /** 每次回到畫面都重讀，因為使用者可能剛去把 App 打開過。 */
    @Override protected void onResume() {
        super.onResume();
        if (!isFinishing()) render();
    }

    private void render() {
        int y = ui == null ? 0 : ui.scroll.getScrollY();
        ui = new Ui(this);
        ui.title(label());
        Eink.Row cur = Eink.read(this, pkg);
        if (cur == null) missing();
        else settings(cur);
        ui.section("");
        ui.button("返回", this::finish);
        ui.show(y);
    }

    private void missing() {
        if (Eink.whyMissing(this, pkg) == Eink.Missing.NOT_OPENED) {
            ui.note("這個 App 還沒有開過，系統還沒建立它的設定。打開一次再回來。");
            Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) ui.button("打開 " + label(), () -> startActivity(i));
        } else {
            ui.note("這台機器沒有墨案的顯示設定表，或不讓 momotune 讀取，所以不能調整單一 App。");
        }
    }

    private void settings(Eink.Row cur) {
        boolean changed = store.changed(pkg);
        Eink.Row orig = changed ? store.original(pkg) : cur;
        String d = cur.describe();
        ui.note("目前：" + (d.isEmpty() ? "跟隨全域設定" : d) + (changed ? "" : "（還沒有用 momotune 改過）"));
        if (orig == null) {
            ui.note("這個 App 的原值紀錄讀不出來，為了避免不能還原，先不開放修改。");
            return;
        }
        boolean ownsFull = PresetRules.ownsFullRefresh(pkg);

        ui.section("情境組（實驗）");
        ui.note("一次設好刷新與全刷間隔，不會改字的大小。數值是起始建議，還沒有逐一比較過。"
                + (ownsFull ? "KOReader 自己會管全刷，所以只改刷新。" : ""));
        String[] names = Presets.names(this);
        LinearLayout row = null;
        for (int i = 0; i < names.length; i++) {
            if (i % 3 == 0) row = ui.row();
            int index = i;
            ui.choice(row, names[i], false, () -> done(Presets.apply(this, pkg, index)));
        }
        ui.button("把目前設定存成自訂組", () -> askName(cur));
        List<PresetRules.Custom> custom = Presets.custom(this);
        if (!custom.isEmpty()) ui.button("刪除自訂組", () -> askDelete(custom));

        ui.section("刷新");
        row = ui.row();
        boolean own = cur.refreshOn == 1 && cur.refresh >= 0;
        boolean stock = cur.refresh == orig.refresh;
        ui.choice(row, "原廠", stock, () -> edit(cur, r -> r.refreshOriginal(orig)));
        ui.choice(row, "清楚（閱讀）", !stock && own && cur.refresh < 2, () -> edit(cur, r -> r.setRefresh(0)));
        ui.choice(row, "快速（捲動）", !stock && own && cur.refresh >= 2, () -> edit(cur, r -> r.setRefresh(2)));

        ui.section("全刷間隔");
        if (ownsFull) {
            ui.note("KOReader 自己會管全刷，請在 KOReader 的選單設定。");
        } else {
            ui.note("畫面每局部更新幾次就全刷一次，清掉殘影（翻一頁可能更新不只一次）。數字越小越乾淨，也越常閃。");
            row = ui.row();
            ui.choice(row, "原廠", cur.freq == orig.freq, () -> edit(cur, r -> r.freqOriginal(orig)));
            for (int n : FREQ) ui.choice(row, "" + n, cur.freq == n && cur.freq != orig.freq, () -> edit(cur, r -> r.setFreq(n)));
        }

        ui.section("字的大小（DPI）");
        ui.note("數字越大，字和按鈕越大。原廠是 300。");
        row = ui.row();
        boolean dpiStock = cur.effectiveDpi() == orig.effectiveDpi();
        ui.choice(row, "原廠", dpiStock, () -> edit(cur, r -> r.dpiOriginal(orig)));
        for (int n : DPI) ui.choice(row, "" + n, !dpiStock && cur.effectiveDpi() == n, () -> edit(cur, r -> r.setDpi(n)));

        ui.section("還原");
        if (changed) ui.button("還原這個 App", () -> done(store.restore(pkg)));
        else ui.note("目前就是原本的設定。");
        ui.note("對比、漂白、文字加粗在這台是整台一起變，不能只設定一個 App，所以沒有放在這裡。");
    }

    private void edit(Eink.Row cur, Consumer<Eink.Row> change) {
        Eink.Row r = Eink.Row.decode(pkg, cur.encode());
        change.accept(r);
        done(store.change(cur, r));
    }

    private void done(boolean ok) {
        ui.toast(ok ? "已設定。切到別的 App 再切回來就會套用" : "沒有設定成功，請再試一次");
        render();
    }

    // ---------------------------------------------------------------- 自訂組

    private void askName(Eink.Row cur) {
        EditText in = new EditText(this);
        in.setSingleLine();
        in.setHint("最多 " + PresetRules.MAX_NAME + " 個字");
        dialog("自訂組名稱").setView(in)
                .setPositiveButton("儲存", (d, w) -> {
                    String name = PresetRules.cleanName(in.getText().toString());
                    if (name == null) ui.toast("名稱不能空白，也不能和內建組相同");
                    else ui.toast(Presets.save(this, name, cur) ? "已儲存「" + name + "」" : "沒有存成功，自訂組最多 " + PresetRules.MAX_CUSTOM + " 個");
                    render();
                })
                .setNegativeButton("取消", null).show();
    }

    private void askDelete(List<PresetRules.Custom> custom) {
        String[] n = new String[custom.size()];
        for (int i = 0; i < n.length; i++) n[i] = custom.get(i).name;
        dialog("要刪除哪一個？").setItems(n, (d, w) -> {
            ui.toast(Presets.delete(this, n[w]) ? "已刪除「" + n[w] + "」，已經套用的 App 不受影響" : "沒有刪除成功");
            render();
        }).setNegativeButton("取消", null).show();
    }

    private AlertDialog.Builder dialog(String title) {
        return new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert).setTitle(title);
    }

    private String label() {
        try {
            PackageManager pm = getPackageManager();
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }
}
