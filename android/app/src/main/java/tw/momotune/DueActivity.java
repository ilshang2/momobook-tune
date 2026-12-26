// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.app.NotificationManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputFilter;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.IOException;
import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** 圖書館借書到期：手動登記書名、圖書館、到期日，顯示在待機儀表板與桌面小工具。 */
public class DueActivity extends Activity {
    private static final String[] WEEK = {"一", "二", "三", "四", "五", "六", "日"};
    private boolean form;
    private DueItem editing;   // null＝新增
    private LocalDate date;
    private TextView dateView;
    private EditText title, library;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        DueAlarm.schedule(this);
    }

    @Override protected void onResume() {
        super.onResume();
        if (!form) list(); // 放著過夜再打開，天數要重算
    }

    @Override public void onBackPressed() { if (form) list(); else finish(); }

    private void list() {
        form = false;
        LocalDate today = LocalDate.now();
        List<DueItem> items = DueStore.load(this);
        Ui ui = new Ui(this);
        ui.title("借書到期");
        ui.note("登記借了哪些書，待機儀表板和「HA 狀態卡」小工具會顯示最近到期的幾本。資料存在這台閱讀器；有設定 HA 回報時，也會送到你自己的 HA。");
        ui.button("＋ 新增一本", () -> edit(null));
        if (items.isEmpty()) ui.note("目前沒有登記。");
        for (DueItem i : items) {
            boolean urgent = i.urgent(today);
            Button b = ui.button((urgent ? "⚠ " : "") + i.left(today) + "（" + i.dateText(today) + "）　" + i.title
                    + (i.library.isEmpty() ? "" : "\n" + i.library), () -> edit(i));
            if (urgent) b.setTypeface(Typeface.DEFAULT_BOLD);
        }
        ui.section("到期通知");
        ui.note("到期前 3 天、1 天和當天，早上 9 點以後各提醒一次。不會把休眠中的閱讀器叫醒，下次打開時才跳出來。");
        LinearLayout r = ui.row();
        boolean on = DueAlarm.enabled(this);
        ui.choice(r, "開", on, () -> { DueAlarm.setEnabled(this, true); list(); });
        ui.choice(r, "關", !on, () -> { DueAlarm.setEnabled(this, false); list(); });
        if (on && !getSystemService(NotificationManager.class).areNotificationsEnabled())
            ui.note("⚠ 系統設定裡 momotune 的通知是關閉的，不會跳出提醒。");
        ui.show(0);
    }

    private void edit(DueItem item) {
        form = true;
        editing = item;
        Ui ui = new Ui(this);
        ui.title(item == null ? "新增借書" : "編輯借書");
        ui.section("書名");
        title = field(ui, item == null ? "" : item.title);
        ui.section("圖書館（可不填）");
        library = field(ui, item == null ? "" : item.library);
        Set<String> known = libraries();
        if (!known.isEmpty()) {
            LinearLayout libs = ui.row();
            for (String s : known) ui.choice(libs, s, false, () -> library.setText(s));
        }

        ui.section("到期日");
        dateView = ui.text("", 26, true);
        ui.root.addView(dateView);
        ui.note("從今天算起：");
        LinearLayout quick = ui.row();
        for (int n : new int[]{14, 21, 30}) ui.choice(quick, "＋" + n + " 天", false, () -> set(LocalDate.now().plusDays(n)));
        ui.note("微調：");
        LinearLayout minus = ui.row();
        ui.choice(minus, "−1 月", false, () -> set(date.minusMonths(1)));
        ui.choice(minus, "−7 天", false, () -> set(date.minusDays(7)));
        ui.choice(minus, "−1 天", false, () -> set(date.minusDays(1)));
        LinearLayout plus = ui.row();
        ui.choice(plus, "＋1 月", false, () -> set(date.plusMonths(1)));
        ui.choice(plus, "＋7 天", false, () -> set(date.plusDays(7)));
        ui.choice(plus, "＋1 天", false, () -> set(date.plusDays(1)));
        set(item == null ? LocalDate.now().plusDays(14) : item.due);

        ui.section("");
        ui.button("儲存", () -> save(ui));
        if (item != null) {
            Button[] del = new Button[1];
            boolean[] sure = {false};
            del[0] = ui.button("刪除（已還書）", () -> {
                if (sure[0]) { store(ui, null); return; }
                sure[0] = true;
                del[0].setText("再按一次確定刪除");
            });
        }
        ui.button("取消", this::list);
        ui.show(0);
    }

    private EditText field(Ui ui, String value) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT);
        e.setFilters(new InputFilter[]{new InputFilter.LengthFilter(DueItem.MAX_TEXT)});
        e.setText(value);
        e.setTextSize(20);
        e.setTextColor(Color.BLACK);
        e.setBackground(ui.box(Color.WHITE));
        int p = ui.dp(12);
        e.setPadding(p, p, p, p);
        ui.root.addView(e);
        return e;
    }

    /** 之前登記過的圖書館，最多 3 間，點一下就帶入。 */
    private Set<String> libraries() {
        Set<String> r = new LinkedHashSet<>();
        for (DueItem i : DueStore.load(this)) if (!i.library.isEmpty() && r.size() < 3) r.add(i.library);
        return r;
    }

    private void set(LocalDate d) {
        date = d;
        dateView.setText(d.getYear() + " 年 " + d.getMonthValue() + " 月 " + d.getDayOfMonth() + " 日（週"
                + WEEK[d.getDayOfWeek().getValue() - 1] + "）　" + new DueItem("", "", d).left(LocalDate.now()));
    }

    private void save(Ui ui) {
        DueItem n = new DueItem(title.getText().toString(), library.getText().toString(), date);
        if (n.title.isEmpty()) { ui.toast("請先填書名"); return; }
        store(ui, n);
    }

    /** 用 replacement 取代正在編輯的那筆；null＝刪除。 */
    private void store(Ui ui, DueItem replacement) {
        List<DueItem> items = DueStore.load(this);
        if (editing != null) for (int k = 0; k < items.size(); k++) if (items.get(k).same(editing)) { items.remove(k); break; }
        if (replacement != null) items.add(replacement);
        try {
            DueStore.save(this, items);
        } catch (IOException e) {
            ui.toast("沒有存成功：" + e.getMessage());
            return;
        }
        if (editing != null) DueAlarm.cancel(this, editing);
        DueAlarm.schedule(this);
        HaCardWidget.refresh(this);
        list();
    }
}
