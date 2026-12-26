// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 側邊面板不依賴 Android 的判斷：前景 App 記錄、事件全刷節流、無障礙服務清單增刪、觸發手勢、字級。 */
final class PanelLogic {
    static final long DELAY_MS = 400, MIN_GAP_MS = 2500;
    private static final int MAX_RECENT = 12;
    /** 原廠介面允許 300～540；更小的 240、270 實測可用。 */
    private static final int[] DPI = {240, 270, 300, 330, 360, 390, 420, 450, 480, 510, 540};
    private static final Set<String> SYSTEM = Set.of("android", "com.android.systemui", "com.moan.floatball",
            "com.android.permissioncontroller", "com.android.mgs.pinyin",
            "com.sohu.inputmethod.sogou.oem", "com.sogou.inputmethod.iot");

    /** 同一個 App 裡的登入助手，套件名稱和 momotune 不同。 */
    private static final String LOGIN = "io.github.ilshang2.hyreadbatch.";

    private final String self;
    private final List<String> recent = new ArrayList<>();
    private String current = "";
    private boolean refreshed;
    private long lastRefresh;

    PanelLogic(String self) { this.self = self; }

    /**
     * 收到「視窗狀態改變」。ime＝輸入法套件。回傳 true 代表真的切到另一個 App。
     * 自己的面板也會送出事件，所以 momotune 只有 Activity 才算。
     */
    boolean onWindow(String pkg, String cls, Set<String> ime) {
        if (pkg == null || pkg.isEmpty() || SYSTEM.contains(pkg) || ime.contains(pkg)) return false;
        if (pkg.equals(self) && (cls == null || !(cls.startsWith(self + ".") || cls.startsWith(LOGIN)) || !cls.endsWith("Activity"))) return false;
        if (pkg.equals(current)) return false;
        boolean first = current.isEmpty();
        current = pkg;
        recent.remove(pkg);
        recent.add(0, pkg);
        if (recent.size() > MAX_RECENT) recent.remove(MAX_RECENT);
        return !first;
    }

    String current() { return current; }

    /** 最近用過的其他 App，新的在前；目前 App 與 momotune 自己不算。挑選（有沒有圖示、是不是桌面）由呼叫端做。 */
    List<String> recent() {
        List<String> r = new ArrayList<>(recent);
        r.remove(current);
        r.remove(self);
        return r;
    }

    /** 事件發生後要等多久再全刷：至少 400 毫秒等畫面畫好，而且跟上一次至少隔 2.5 秒。 */
    long refreshDelay(long now) {
        return refreshed ? Math.max(DELAY_MS, lastRefresh + MIN_GAP_MS - now) : DELAY_MS;
    }

    void onRefreshed(long now) { refreshed = true; lastRefresh = now; }

    /** 手指在觸發區放開或移動時要不要展開：幾乎沒動＝點一下（只在放開時算），往螢幕內滑＝展開。 */
    static boolean opens(float dx, float dy, boolean right, boolean up, float slop) {
        float in = right ? -dx : dx;
        if (in > slop * 2 && in > Math.abs(dy)) return true;
        return up && Math.abs(dx) <= slop && Math.abs(dy) <= slop;
    }

    /** 下一級字的大小；沒自訂時從 base 算起，到頂或到底回傳原值。 */
    static int dpi(int now, int base, boolean bigger) {
        int d = now > 0 ? now : base;
        if (bigger) {
            for (int v : DPI) if (v > d) return v;
        } else {
            for (int i = DPI.length - 1; i >= 0; i--) if (DPI[i] < d) return DPI[i];
        }
        return d;
    }

    // ---------------------------------------------------------------- enabled_accessibility_services

    private static List<String> split(String list) {
        List<String> r = new ArrayList<>();
        if (list != null && !list.equals("null")) for (String s : list.split(":")) if (!s.trim().isEmpty()) r.add(s.trim());
        return r;
    }

    /** 「套件/.類別」和「套件/套件.類別」是同一個服務。 */
    private static String full(String s) {
        int i = s.indexOf('/');
        return i > 0 && s.startsWith("/.", i) ? s.substring(0, i + 1) + s.substring(0, i) + s.substring(i + 1) : s;
    }

    static boolean enabled(String list, String service) {
        for (String s : split(list)) if (full(s).equals(full(service))) return true;
        return false;
    }

    /** 加入服務，其他服務原樣保留、順序不變。 */
    static String add(String list, String service) {
        if (enabled(list, service)) return String.join(":", split(list));
        List<String> l = split(list);
        l.add(service);
        return String.join(":", l);
    }

    static String remove(String list, String service) {
        List<String> l = split(list);
        l.removeIf(s -> full(s).equals(full(service)));
        return String.join(":", l);
    }

    /** 給 shell 用的單引號字串（服務名稱可能有 $）。 */
    static String quote(String s) { return "'" + s.replace("'", "'\\''") + "'"; }
}
