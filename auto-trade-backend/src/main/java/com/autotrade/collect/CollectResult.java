package com.autotrade.collect;

/**
 * 一次收集的結果
 *
 * @param received 從 FinMind 收到幾列
 * @param inserted 新寫入幾列
 * @param existing 已存在、跳過幾列（只新增不覆蓋）
 * @param rejected 驗證不過、不寫入幾列
 */
public record CollectResult(int received, int inserted, int existing, int rejected) {

    public static final CollectResult EMPTY = new CollectResult(0, 0, 0, 0);

    public CollectResult plus(CollectResult other) {
        return new CollectResult(received + other.received, inserted + other.inserted, existing + other.existing,
                rejected + other.rejected);
    }

    @Override
    public String toString() {
        return "收到 " + received + "、新增 " + inserted + "、已存在 " + existing + "、驗證不過 " + rejected;
    }
}
