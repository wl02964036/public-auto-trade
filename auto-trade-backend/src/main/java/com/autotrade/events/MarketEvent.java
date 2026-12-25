package com.autotrade.events;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * 行事曆上的一件事。
 *
 * @param kind     EX_DIVIDEND（除息）、EX_RIGHT（除權）、DIV_PAY（現金股利發放）、CONFERENCE（法說會）、
 *                 REVENUE（月營收公布截止）、FINANCIAL（財報公布截止）、HOLIDAY（休市）、FOMC、US_CPI、CBC（台灣央行理監事會）、
 *                 ELECTION（台灣與美國的全國性選舉投票日）
 * @param stockId  個股事件的代號；大盤與總經事件為空字串
 * @param amount   除息：每股現金股利（元）；除權：每股配幾股；其他為 null
 * @param timeText 例：14:00、台灣時間隔天凌晨 02:00
 */
public record MarketEvent(LocalDate date, String kind, String stockId, String title, String detail,
        BigDecimal amount, String timeText, String source, String url) {

    public static final String EX_DIVIDEND = "EX_DIVIDEND";
    public static final String EX_RIGHT = "EX_RIGHT";
    public static final String DIV_PAY = "DIV_PAY";
    public static final String CONFERENCE = "CONFERENCE";
    public static final String REVENUE = "REVENUE";
    public static final String FINANCIAL = "FINANCIAL";
    public static final String HOLIDAY = "HOLIDAY";
    public static final String FOMC = "FOMC";
    public static final String US_CPI = "US_CPI";
    public static final String CBC = "CBC";
    public static final String ELECTION = "ELECTION";
}
