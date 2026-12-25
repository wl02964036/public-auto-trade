package com.autotrade.collect;

import java.time.LocalDate;
import java.time.MonthDay;

/**
 * 季報的日期規則。季底日 03-31 / 06-30 / 09-30 / 12-31。
 * 申報期限（一般上市櫃，金控另計）：Q1 5/15、Q2 8/14、Q3 11/14、Q4（年報）隔年 3/31；
 * FinMind 收錄會晚一點，所以「應該要有」再多給 2 天。
 */
public final class Quarters {

    private Quarters() {
    }

    /** 今天以前最近一個已經結束的季底日（10/15 → 09-30；09-30 當天 → 06-30） */
    public static LocalDate lastEnded(LocalDate today) {
        LocalDate d = today.minusDays(1);
        int q = (d.getMonthValue() - 1) / 3; // 0..3，所在季
        LocalDate end = LocalDate.of(d.getYear(), q * 3 + 3, 1);
        end = end.withDayOfMonth(end.lengthOfMonth());
        return end.isAfter(d) ? previous(end) : end;
    }

    /** 依申報期限，基準日當天應該已經有的最新一季 */
    public static LocalDate expected(LocalDate d) {
        int y = d.getYear();
        MonthDay md = MonthDay.from(d);
        if (!md.isBefore(MonthDay.of(11, 16))) {
            return LocalDate.of(y, 9, 30);
        }
        if (!md.isBefore(MonthDay.of(8, 16))) {
            return LocalDate.of(y, 6, 30);
        }
        if (!md.isBefore(MonthDay.of(5, 17))) {
            return LocalDate.of(y, 3, 31);
        }
        if (!md.isBefore(MonthDay.of(4, 2))) {
            return LocalDate.of(y - 1, 12, 31);
        }
        return LocalDate.of(y - 1, 9, 30);
    }

    public static LocalDate previous(LocalDate quarterEnd) {
        LocalDate p = quarterEnd.withDayOfMonth(1).minusMonths(3);
        return p.withDayOfMonth(p.lengthOfMonth());
    }

    /** 2026-06-30 → "2026Q2" */
    public static String label(LocalDate quarterEnd) {
        return quarterEnd.getYear() + "Q" + ((quarterEnd.getMonthValue() + 2) / 3);
    }
}
