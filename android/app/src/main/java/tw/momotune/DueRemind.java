// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 到期提醒的時機：前 3 天、前 1 天、當天各一次。裝置剛好沒醒而錯過，下次醒來補上。不依賴 Android。 */
final class DueRemind {
    /** 每天幾點以後才跳提醒。 */
    static final int HOUR = 9;

    private DueRemind() {}

    /** 現在屬於哪一次提醒：3、1、0；還早＝-1。剩 2 天才醒來算補上前 3 天那次；逾期算當天那次。 */
    static int stage(int days) { return days <= 0 ? 0 : days == 1 ? 1 : days <= 3 ? 3 : -1; }

    /** 到期日也算在內，續借改日期後會重新提醒。 */
    static String key(DueItem i, int stage) { return stage + "|" + i.due + "|" + i.title + "|" + i.library; }

    /** 現在該提醒、而且還沒提醒過的書。 */
    static List<DueItem> pending(List<DueItem> items, LocalDate today, Set<String> sent) {
        List<DueItem> r = new ArrayList<>();
        for (DueItem i : DueItem.sorted(items)) {
            int s = stage(i.days(today));
            if (s >= 0 && !sent.contains(key(i, s))) r.add(i);
        }
        return r;
    }

    /** 提醒完要存回去的紀錄；已還掉（刪除）的書順便清掉。 */
    static Set<String> record(List<DueItem> items, LocalDate today, Set<String> sent) {
        Set<String> r = new HashSet<>();
        for (DueItem i : items) {
            for (int s : new int[]{3, 1, 0}) if (sent.contains(key(i, s))) r.add(key(i, s));
            int s = stage(i.days(today));
            if (s >= 0) r.add(key(i, s));
        }
        return r;
    }

    /** 下一次檢查：跨日後（更新剩餘天數）或早上 9 點（提醒），看哪個先到。 */
    static LocalDateTime next(LocalDateTime now) {
        LocalDateTime nine = now.toLocalDate().atTime(HOUR, 0);
        return now.isBefore(nine) ? nine : now.toLocalDate().plusDays(1).atTime(0, 1);
    }
}
