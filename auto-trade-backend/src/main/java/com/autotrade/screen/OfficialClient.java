package com.autotrade.screen;

import java.util.Map;

/** 證交所／櫃買中心的公開 JSON 端點（測試時換成假的） */
public interface OfficialClient {

    /**
     * 送出一個 GET，回傳整個 JSON 物件。
     *
     * @throws OfficialException 連線失敗、HTTP 錯誤（403／429 代表被擋，要立刻停止）
     */
    Map<String, Object> get(String url);
}
