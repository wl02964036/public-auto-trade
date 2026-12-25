package com.autotrade.collect;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 找出「應該有、但資料庫還沒有」的日期，合併成少數幾個查詢區間。
 * - expected：應該有資料的日期（交易日），由小到大
 * - 相鄰的缺口會合併成同一個區間，但一個區間最長 maxSpanDays 天（FinMind 對很長的區間比較慢）
 * - 區間中間夾到已經有的日期沒關係：寫入是「只新增不覆蓋」，只會算成「已存在」
 */
final class GapPlanner {

    record Range(LocalDate start, LocalDate end, int missingDays) {
        @Override
        public String toString() {
            return start.equals(end) ? start.toString() : start + "~" + end;
        }
    }

    /**
     * 最近幾天（日曆天）查不到的資料不記成已知缺口：FinMind 有時晚一點才補上當天或前一天的資料，
     * 記成缺口會變成永久的洞（例：2026-10-14 一批普通股缺日 K，之後的季線、2M 指標全部算不出來）。
     */
    static final int RECENT_DAYS = 7;

    private GapPlanner() {
    }

    /** 只留下夠舊、可以放心記成已知缺口的日期 */
    static List<LocalDate> settled(Collection<LocalDate> dates, LocalDate today) {
        LocalDate cutoff = today.minusDays(RECENT_DAYS);
        return dates.stream().filter(d -> d.isBefore(cutoff)).toList();
    }

    static List<Range> plan(Collection<LocalDate> expected, Set<LocalDate> present, int maxSpanDays) {
        List<Range> ranges = new ArrayList<>();
        LocalDate start = null;
        LocalDate end = null;
        int missing = 0;
        for (LocalDate d : expected.stream().sorted().toList()) {
            if (present.contains(d)) {
                continue;
            }
            if (start != null && d.isAfter(start.plusDays(maxSpanDays - 1L))) {
                ranges.add(new Range(start, end, missing));
                start = null;
            }
            if (start == null) {
                start = d;
                missing = 0;
            }
            end = d;
            missing++;
        }
        if (start != null) {
            ranges.add(new Range(start, end, missing));
        }
        return ranges;
    }

    static int missingDays(List<Range> ranges) {
        return ranges.stream().mapToInt(Range::missingDays).sum();
    }
}
