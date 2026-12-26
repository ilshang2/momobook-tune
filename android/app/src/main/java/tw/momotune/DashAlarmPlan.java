// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

/** 立架模式鬧鐘的判斷，不依賴 Android。 */
final class DashAlarmPlan {
    static final int MIN = 5, MAX = 1440;

    private DashAlarmPlan() {}

    /** 0（或負數）＝關閉，其他限制在 5–1440 分鐘。 */
    static int clamp(int minutes) { return minutes <= 0 ? 0 : Math.max(MIN, Math.min(MAX, minutes)); }

    /** 接著電源、或設定了「沒插電也重畫」，才值得把裝置叫醒。 */
    static boolean wake(boolean plugged, boolean always) { return plugged || always; }
}
