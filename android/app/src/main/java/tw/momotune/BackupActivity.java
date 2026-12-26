// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Environment;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** 設定的匯出、匯入（先預覽差異）、全部還原，以及送修前的提醒。 */
public class BackupActivity extends Activity {
    private static final int MAX_FILES = 8;
    private boolean busy, atHome;

    private interface Job<T> { T run() throws Exception; }
    private interface Done<T> { void run(T v); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        home();
    }

    @Override
    protected void onRestart() {
        super.onRestart();
        if (atHome) home(); // 從授權頁回來時更新按鈕；預覽與結果頁不動
    }

    /** 背景執行，期間只顯示等待畫面，避免重複按。 */
    private <T> void work(String wait, Job<T> job, Done<T> done) {
        if (busy) return;
        busy = true;
        atHome = false;
        Ui ui = new Ui(this);
        ui.title("備份與還原");
        ui.section(wait);
        ui.show(0);
        new Thread(() -> {
            T v = null;
            Exception err = null;
            try { v = job.run(); } catch (Exception e) { err = e; android.util.Log.w(Eink.TAG, wait, e); }
            T r = v;
            boolean ok = err == null;
            runOnUiThread(() -> {
                busy = false;
                if (isDestroyed()) return;
                if (ok) done.run(r);
                else result("沒有完成", List.of(BackupCore.FAIL + "動作中途出錯，請檢查檔案存取權與儲存空間後再試"));
            });
        }).start();
    }

    @Override
    public void onBackPressed() { if (!busy) super.onBackPressed(); }

    private void home() {
        atHome = true;
        Ui ui = new Ui(this);
        ui.title("備份與還原");
        ui.button("◀ 返回", this::finish);

        boolean files = Environment.isExternalStorageManager();
        ui.section("匯出設定");
        if (files) ui.button("匯出到 /sdcard/momotune", () -> work("匯出中…", () -> BackupCore.export(getApplicationContext(), "backup"),
                f -> result("已匯出", List.of(BackupCore.OK + "/sdcard/momotune/" + f.getName()))));
        else ui.button("需要檔案存取權：前往授權", () -> HealthActivity.openFileAccess(this));
        ui.note("包含：全域刷新、自動調光、翻頁加速、彩色對比、待機、按鍵、面板外觀、閱讀目標、自訂情境組、每個 App 的設定與原值。\n不包含：側邊面板的開關（無障礙服務要自己在這台開）、Home Assistant 位址與權杖、留言、狀態卡、到期清單、閱讀紀錄。");

        ui.section("匯入設定");
        List<File> l = files ? BackupCore.files() : new ArrayList<>();
        if (l.isEmpty()) ui.note(files ? "/sdcard/momotune 裡沒有設定檔。" : "授權後才看得到設定檔。");
        for (File f : l.subList(0, Math.min(MAX_FILES, l.size()))) ui.button(f.getName(), () -> preview(f));
        if (l.size() > MAX_FILES) ui.note("只列出最新 " + MAX_FILES + " 個，共 " + l.size() + " 個。");
        ui.note("選檔案後會先檢查並列出差異，按「套用」才會改。");

        ui.section("全部還原");
        ui.button("全部還原成修改前", () -> new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                .setTitle("全部還原？")
                .setMessage("全域刷新、自動調光、翻頁加速、對比、黑白顯示、待機畫面、音量鍵、手勢、側邊面板，以及每個改過的 App，都會回到第一次修改前。")
                .setPositiveButton("還原", (d, w) -> work("還原中…需要 root 的項目可能會跳出授權視窗。",
                        () -> BackupCore.resetAll(getApplicationContext()), r -> result("還原結果", r)))
                .setNegativeButton("取消", null).show());
        ui.note("逐項執行並讀回確認。失敗的項目會保留原值，可以再按一次。");

        ui.section("送修前");
        ui.note("1. 先匯出設定，並把 /sdcard/momotune 整個資料夾複製到電腦。\n"
                + "2. 按「全部還原」，看結果有沒有失敗的項目。\n"
                + "3. 自己另外備份：/sdcard/Books 的書、KOReader 的 /sdcard/koreader（閱讀進度、劃線、字型、字典）、各書城 App 的劃線與筆記（用它們自己的匯出或雲端同步）。\n"
                + "4. 記下各圖書館與書城的帳號。momotune 不保管、也不會匯出帳號密碼。\n"
                + "5. 送修時機器可能會被重置，留在機器裡的檔案不保證還在。改過 boot（root）的機器會影響保固，要不要先刷回自己備份的原廠 boot，見 GUIDE 第 11 步。");
        ui.show(0);
    }

    private static final class Preview {
        BackupRules.Plan plan;
        List<BackupRules.Change> diff = new ArrayList<>();
    }

    private void preview(File f) {
        work("檢查檔案中…", () -> {
            Preview v = new Preview();
            v.plan = BackupCore.read(f);
            if (v.plan.fatal == null) v.diff = BackupCore.diff(getApplicationContext(), v.plan);
            return v;
        }, v -> {
            Ui ui = new Ui(this);
            ui.title("匯入預覽");
            ui.note(f.getName());
            ui.button("◀ 取消", this::home);
            if (v.plan.fatal != null) { ui.section("不能匯入"); ui.note(v.plan.fatal); ui.show(0); return; }
            ui.section(v.diff.isEmpty() ? "和目前的設定一樣" : "會改變 " + v.diff.size() + " 項");
            for (BackupRules.Change x : v.diff) ui.note(line(x));
            if (!v.plan.rejected.isEmpty()) {
                ui.section("不會匯入的欄位");
                for (String s : v.plan.rejected) ui.note(s);
            }
            if (!v.plan.isEmpty()) {
                ui.button("套用", () -> work("套用中…需要 root 的項目可能會跳出授權視窗。",
                        () -> BackupCore.apply(getApplicationContext(), v.plan), r -> result("匯入結果", r)));
                ui.note("套用前會先把目前的設定存成 before-import 檔，並記下每個 App 的原值。");
            }
            ui.show(0);
        });
    }

    private static String line(BackupRules.Change x) {
        if (x.kind == BackupRules.Kind.SETTING)
            return BackupRules.label(x.key) + "：" + BackupRules.show(x.key, x.from) + " → " + BackupRules.show(x.key, x.to);
        if (x.kind == BackupRules.Kind.KEY) return "按鍵設定 " + x.key + "：" + (x.from == null ? "沒有設定" : x.from) + " → " + x.to;
        if (x.kind == BackupRules.Kind.PRESET) return "情境組「" + x.key + "」：" + (x.from == null ? "沒有" : row("", x.from)) + " → " + row("", x.to);
        return x.key + "：" + (x.from == null ? "設定表裡還沒有，套用時會略過" : row(x.key, x.from) + " → " + row(x.key, x.to));
    }

    private static String row(String pkg, String enc) {
        String s = Eink.Row.decode(pkg, enc).describe();
        return s.isEmpty() ? "原廠樣式" : s;
    }

    private void result(String title, List<String> lines) {
        Ui ui = new Ui(this);
        ui.title(title);
        int bad = 0;
        for (String s : lines) if (s.startsWith(BackupCore.FAIL)) bad++;
        if (bad > 0) ui.section("有 " + bad + " 項失敗");
        for (String s : lines) ui.note(s);
        ui.button("回到備份與還原", this::home);
        ui.show(0);
    }
}
