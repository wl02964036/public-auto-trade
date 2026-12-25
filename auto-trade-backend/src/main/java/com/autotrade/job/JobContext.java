package com.autotrade.job;

import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** 工作執行中可以用來記錄進度，內容會存進執行紀錄 */
public class JobContext {

    /** 紀錄最多保留開頭 HEAD_LINES 行與最後 TAIL_LINES 行，中間省略（開頭通常是最重要的錯誤） */
    private static final int HEAD_LINES = 60;
    private static final int TAIL_LINES = 240;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    private final List<String> head = new ArrayList<>();
    private final java.util.ArrayDeque<String> tail = new java.util.ArrayDeque<>();
    private int omitted;
    private final Consumer<String> onUpdate;

    public JobContext(Consumer<String> onUpdate) {
        this.onUpdate = onUpdate;
    }

    public synchronized void log(String message) {
        String line = LocalTime.now(TAIPEI).format(TIME) + " " + message;
        if (head.size() < HEAD_LINES) {
            head.add(line);
        } else {
            if (tail.size() >= TAIL_LINES) {
                tail.removeFirst();
                omitted++;
            }
            tail.addLast(line);
        }
        onUpdate.accept(text());
    }

    /** 接續之前的紀錄（例如 AI 報告準備步驟寫的），原樣放在最前面，不觸發更新 */
    public synchronized void restore(String previous) {
        if (previous == null || previous.isBlank()) {
            return;
        }
        for (String line : previous.strip().split("\n")) {
            if (head.size() < HEAD_LINES) {
                head.add(line);
            }
        }
    }

    public synchronized String text() {
        List<String> all = new ArrayList<>(head);
        if (omitted > 0) {
            all.add("…（中間省略 " + omitted + " 行）…");
        }
        all.addAll(tail);
        return String.join("\n", all);
    }
}
