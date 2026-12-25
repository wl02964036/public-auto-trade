package com.autotrade.events;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 公開資訊觀測站「法人說明會一覽表」（t100sb02_1，官方）的 HTML 表格解析。
 * 欄位：公司代號、公司名稱、召開法人說明會日期（民國 115/10/21，跨日寫「115/10/21 至 115/10/22」）、時間、地點、擇要訊息…
 */
public final class MopsConferences {

    public static final String PAGE_URL = "https://mopsov.twse.com.tw/mops/web/t100sb02_1";
    public static final String QUERY_URL = "https://mopsov.twse.com.tw/mops/web/ajax_t100sb02_1";

    public record Conference(String stockId, String name, LocalDate start, LocalDate end, String time, String place,
            String summary) {
    }

    private static final Pattern ROW = Pattern.compile("<tr[^>]*>(.*?)</tr>", Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern CELL = Pattern.compile("<t[dh][^>]*>(.*?)</t[dh]>",
            Pattern.DOTALL | Pattern.CASE_INSENSITIVE);
    private static final Pattern ROC_DATE = Pattern.compile("(\\d{2,3})/(\\d{1,2})/(\\d{1,2})");
    private static final Pattern CODE = Pattern.compile("[0-9]{4}[0-9A-Z]{0,2}");

    private MopsConferences() {
    }

    /** POST 的表單（TYPEK：sii 上市、otc 上櫃；year：民國年） */
    public static String form(String typek, int rocYear) {
        return "step=1&firstin=ture&off=1&TYPEK=" + typek + "&year=" + rocYear + "&month=&co_id=";
    }

    /**
     * 解析表格。找不到「召開法人說明會日期」表頭就當作格式變了，丟 IllegalStateException（不要亂猜）。
     */
    public static List<Conference> parse(String html) {
        // 這一年還沒有任何法說會（例：12 月先查隔年）：觀測站回一頁「查無資料」，當成空清單
        if (html != null && !html.contains("召開法人說明會日期") && html.contains("查無資料")) {
            return List.of();
        }
        if (html == null || !html.contains("召開法人說明會日期")) {
            throw new IllegalStateException("法人說明會表格格式不對（找不到表頭）");
        }
        List<Conference> out = new ArrayList<>();
        Matcher rows = ROW.matcher(html);
        while (rows.find()) {
            List<String> cells = new ArrayList<>();
            Matcher c = CELL.matcher(rows.group(1));
            while (c.find()) {
                cells.add(text(c.group(1)));
            }
            if (cells.size() < 6 || !CODE.matcher(cells.get(0)).matches()) {
                continue; // 表頭或空列
            }
            List<LocalDate> dates = new ArrayList<>();
            Matcher d = ROC_DATE.matcher(cells.get(2));
            while (d.find()) {
                dates.add(LocalDate.of(Integer.parseInt(d.group(1)) + 1911, Integer.parseInt(d.group(2)),
                        Integer.parseInt(d.group(3))));
            }
            if (dates.isEmpty()) {
                continue;
            }
            LocalDate start = dates.get(0);
            LocalDate end = dates.get(dates.size() - 1);
            out.add(new Conference(cells.get(0), cells.get(1), start, end.isBefore(start) ? start : end, cells.get(3),
                    cells.get(4), cells.get(5)));
        }
        return out;
    }

    /** 拿掉標籤、HTML 字元、多餘空白 */
    static String text(String html) {
        String t = html.replaceAll("(?is)<script.*?</script>", "").replaceAll("<[^>]+>", " ")
                .replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'");
        return t.replaceAll("\\s+", " ").strip();
    }
}
