// SPDX-License-Identifier: Apache-2.0
package tw.momotune;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/** 一本圖書館借書：書名、圖書館、到期日。只存日期，剩幾天每次顯示時才算。不依賴 Android。 */
final class DueItem {
    /** 剩這麼多天以內（含逾期）用警示樣式。 */
    static final int URGENT = 3;
    static final int MAX_TEXT = 80;

    final String title, library;
    final LocalDate due;

    DueItem(String title, String library, LocalDate due) {
        this.title = clean(title); this.library = clean(library); this.due = due;
    }

    /** 從檔案讀到的一筆；書名空白或日期不對回傳 null（略過）。 */
    static DueItem parse(String title, String library, String due) {
        LocalDate d = date(due);
        return d == null || clean(title).isEmpty() ? null : new DueItem(title, library, d);
    }

    static LocalDate date(String s) {
        try { return s == null ? null : LocalDate.parse(s.trim()); } catch (DateTimeParseException e) { return null; }
    }

    /** 換行、控制字元變空白，太長截斷。 */
    static String clean(String s) {
        if (s == null) return "";
        s = s.replaceAll("[\\p{Cntrl}\\s　]+", " ").trim();
        return s.codePointCount(0, s.length()) <= MAX_TEXT ? s : s.substring(0, s.offsetByCodePoints(0, MAX_TEXT));
    }

    int days(LocalDate today) { return (int) ChronoUnit.DAYS.between(today, due); }

    boolean urgent(LocalDate today) { return days(today) <= URGENT; }

    String left(LocalDate today) {
        int d = days(today);
        return d < 0 ? "逾期 " + -d + " 天" : d == 0 ? "今天到期" : "剩 " + d + " 天";
    }

    /** 「12/29」；不同年才寫年份。 */
    String dateText(LocalDate today) {
        return (due.getYear() == today.getYear() ? "" : due.getYear() + "/") + due.getMonthValue() + "/" + due.getDayOfMonth();
    }

    String shortTitle(int max) {
        return title.codePointCount(0, title.length()) <= max ? title : title.substring(0, title.offsetByCodePoints(0, max - 1)) + "…";
    }

    /** 到期日由近到遠（逾期最久的在最前面）。 */
    static List<DueItem> sorted(List<DueItem> l) {
        List<DueItem> r = new ArrayList<>(l);
        r.sort((a, b) -> { int c = a.due.compareTo(b.due); return c != 0 ? c : a.title.compareTo(b.title); });
        return r;
    }

    boolean same(DueItem o) { return title.equals(o.title) && library.equals(o.library) && due.equals(o.due); }
}
