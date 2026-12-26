// SRC: android/app/src/main/java/tw/momotune/DueItem.java android/app/src/main/java/tw/momotune/DueRemind.java
package tw.momotune;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 借書到期：天數、排序、提醒時機。 */
public class DueTest {
    static void eq(Object a, Object b) { if (!java.util.Objects.equals(a, b)) throw new AssertionError("預期 " + b + "，得到 " + a); }

    /** 從 from 起每天醒一次（skip 的日子沒醒），回傳提醒過的日期。 */
    static String run(LocalDate from, int days, Set<Integer> skip, DueItem book) {
        Set<String> sent = new HashSet<>();
        List<DueItem> items = List.of(book);
        StringBuilder r = new StringBuilder();
        for (int i = 0; i < days; i++) {
            LocalDate d = from.plusDays(i);
            if (skip.contains(i)) continue;
            for (int twice = 0; twice < 2; twice++) {
                if (!DueRemind.pending(items, d, sent).isEmpty()) r.append(d.getDayOfMonth()).append(' ');
                sent = DueRemind.record(items, d, sent);
            }
        }
        return r.toString().trim();
    }

    public static void main(String[] a) {
        LocalDate t = LocalDate.of(2026, 12, 30);
        DueItem i = DueItem.parse(" 書\n名 ", null, "2027-01-02");
        eq(i.title, "書 名"); eq(i.library, ""); eq(i.days(t), 3); eq(i.left(t), "剩 3 天"); eq(i.urgent(t), true); eq(i.dateText(t), "2027/1/2");
        eq(i.left(t.plusDays(3)), "今天到期"); eq(i.left(t.plusDays(5)), "逾期 2 天"); eq(i.urgent(t.minusDays(1)), false);
        eq(DueItem.parse("", "館", "2027-01-02"), null); eq(DueItem.parse("書", "館", "2027-02-30"), null); eq(DueItem.parse("書", "館", null), null);
        eq(DueItem.parse("書", "館", "2028-02-29").days(LocalDate.of(2028, 3, 1)), -1);
        eq(DueItem.clean("字".repeat(200)).length(), 80); eq(new DueItem("一二三四五", "", t).shortTitle(3), "一二…");

        List<DueItem> l = new ArrayList<>(List.of(new DueItem("乙", "", t.plusDays(9)), new DueItem("甲", "", t.minusDays(1)), i));
        eq(DueItem.sorted(l).get(0).title, "甲"); eq(DueItem.sorted(l).get(2).title, "乙");

        DueItem b = new DueItem("書", "館", LocalDate.of(2026, 12, 20));
        eq(run(LocalDate.of(2026, 12, 10), 15, Set.of(), b), "17 19 20");              // 前 3 天、1 天、當天各一次，逾期不再吵
        eq(run(LocalDate.of(2026, 12, 10), 15, Set.of(7, 9, 10), b), "18 21");         // 沒醒的日子錯過就補上
        // 續借（改到期日）會重新提醒；刪掉的書清掉紀錄
        Set<String> sent = DueRemind.record(List.of(b), LocalDate.of(2026, 12, 20), Set.of());
        eq(DueRemind.pending(List.of(new DueItem("書", "館", LocalDate.of(2026, 12, 23))), LocalDate.of(2026, 12, 20), sent).size(), 1);
        eq(DueRemind.record(List.of(), t, sent).size(), 0);

        eq(DueRemind.next(LocalDateTime.of(2026, 12, 31, 0, 1)), LocalDateTime.of(2026, 12, 31, 9, 0));
        eq(DueRemind.next(LocalDateTime.of(2026, 12, 31, 9, 0)), LocalDateTime.of(2027, 1, 1, 0, 1));
        System.out.println("DueTest OK");
    }
}
