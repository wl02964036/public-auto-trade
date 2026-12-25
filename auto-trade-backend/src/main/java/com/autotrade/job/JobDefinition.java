package com.autotrade.job;

/**
 * 一個可以被排程或手動執行的工作。
 * 新增排程：寫一個 @Component 實作這個介面即可，啟動時會自動出現在「排程管理」。
 */
public interface JobDefinition {

    /** 唯一代碼，例如 twse-market-daily（存在資料庫，建立後不要改） */
    String key();

    /** 顯示名稱 */
    String name();

    /** 說明 */
    String description();

    /** 預設排程（Spring cron：秒 分 時 日 月 星期，台灣時間）；"-" 代表只能手動執行 */
    String defaultCron();

    /** 實際要做的事。丟出例外代表失敗。 */
    void run(JobContext context) throws Exception;
}
