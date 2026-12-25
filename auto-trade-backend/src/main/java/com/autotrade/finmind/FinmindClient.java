package com.autotrade.finmind;

import java.util.List;
import java.util.Map;

/** 呼叫 FinMind API，回傳 data 陣列（每列是欄名 → 值） */
public interface FinmindClient {

    List<Map<String, Object>> fetch(String dataset, Map<String, String> params);

    /** 這個程式啟動以來實際送出的請求次數（用來核對 FinMind 的用量計算） */
    default long requestCount() {
        return 0;
    }
}
