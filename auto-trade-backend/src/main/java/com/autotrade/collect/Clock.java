package com.autotrade.collect;

import java.time.LocalDate;
import java.time.ZoneId;

/** 台灣時間的「今天」 */
final class Clock {

    static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private Clock() {
    }

    static LocalDate today() {
        return LocalDate.now(TAIPEI);
    }
}
