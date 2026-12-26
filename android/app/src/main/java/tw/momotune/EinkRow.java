// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 設定表一列的內容與修改規則，不依賴 Android，方便在電腦上測試。
 *
 * 只收切換 App 時真的會套用的五欄。表裡另有 app_contrast、app_anim_filter、app_bleach_*，
 * 但 EinkSettingsProvider 切換 App 時不會套用它們（對比、漂白、文字加粗實際上都是全域設定），
 * 所以不讀、不寫，也不放進介面。
 */
class EinkRow {
    /** 會讓畫面停住的刷新模式：provider 會把它原封不動寫進 refresh_type。 */
    static final int REFRESH_FREEZE = 4;

    String pkg;
    int dpi = -1, dpiOn, refresh = -1, freq = -1, refreshOn;

    final String encode() { return dpi + " " + dpiOn + " " + refresh + " " + freq + " " + refreshOn; }

    /** 讀回 encode() 的字串。多出來的欄位略過（較新的版本可能會加），少於五欄或不是數字就丟例外。 */
    final void fill(String s) {
        String[] p = s.trim().split(" +");
        if (p.length < 5) throw new IllegalArgumentException("設定欄位不足：" + s);
        int[] v = new int[5];
        for (int i = 0; i < 5; i++) v[i] = Integer.parseInt(p[i]);
        dpi = v[0];
        dpiOn = v[1];
        refresh = v[2];
        freq = v[3];
        refreshOn = v[4];
    }

    /** 和 before 不同的欄位（欄名 → 新值）；寫入時只送這些，不碰其他欄位。 */
    final Map<String, Integer> changes(EinkRow before) {
        Map<String, Integer> m = new LinkedHashMap<>();
        if (dpi != before.dpi) m.put("app_dpi", dpi);
        if (dpiOn != before.dpiOn) m.put("is_dpi_setting", dpiOn);
        if (refresh != before.refresh) m.put("refresh_mode", refresh);
        if (freq != before.freq) m.put("refresh_frequency", freq);
        if (refreshOn != before.refreshOn) m.put("is_refresh_setting", refreshOn);
        return m;
    }

    /** 這一列應該讓系統用的 DPI；-1 代表不自訂。 */
    final int effectiveDpi() { return dpiOn == 1 && dpi > 0 ? dpi : -1; }

    // ---------------------------------------------------------------- 修改

    final void setRefresh(int mode) { refresh = mode; refreshOn = 1; }

    /** is_refresh_setting=0 時系統會把全刷間隔當成 0，所以要一起打開；refresh 是 -1 就仍跟隨全域。 */
    final void setFreq(int n) { freq = n; refreshOn = 1; }

    final void setDpi(int n) { dpi = n; dpiOn = 1; }

    final void refreshOriginal(EinkRow o) { refresh = o.refresh; settleRefreshOn(o); }

    final void freqOriginal(EinkRow o) { freq = o.freq; settleRefreshOn(o); }

    final void dpiOriginal(EinkRow o) { dpi = o.dpi; dpiOn = o.dpiOn; }

    /** 刷新與全刷間隔共用一個開關：兩個都回到原值才還原開關，否則另一個設定會失效。 */
    private void settleRefreshOn(EinkRow o) { refreshOn = refresh == o.refresh && freq == o.freq ? o.refreshOn : 1; }

    final String describe() {
        StringBuilder b = new StringBuilder();
        if (refreshOn == 1 && (refresh == 2 || refresh == 3)) b.append("快速");
        else if (refreshOn == 1 && refresh >= 0) b.append("清楚");
        if (refreshOn == 1 && freq > 0) b.append(b.length() > 0 ? "・" : "").append("每 ").append(freq).append(" 次更新全刷");
        if (dpiOn == 1 && dpi > 0) b.append(b.length() > 0 ? "・" : "").append("DPI ").append(dpi);
        return b.toString();
    }
}
