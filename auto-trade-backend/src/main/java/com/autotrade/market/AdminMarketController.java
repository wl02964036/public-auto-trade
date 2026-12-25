package com.autotrade.market;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * 管理員的行情資料：從資料庫讀（排程用管理員自己的 FinMind token 收集的資料），只給管理員看。
 * 參數與回應格式跟 FinMind 的 /api/v4/data 一樣，前端用同一套程式處理；會員則用自己的 token 直接查 FinMind。
 */
@RestController
@RequestMapping("/api/admin/market")
public class AdminMarketController {

    /** 單次查詢最多幾天：前端個股頁最長要 6 年月營收，留一年餘裕 */
    static final int MAX_DAYS = 7 * 366;
    private static final Pattern DATA_ID = Pattern.compile("[0-9A-Za-z]{2,10}");

    private final MarketQueryRepository repository;

    public AdminMarketController(MarketQueryRepository repository) {
        this.repository = repository;
    }

    /** 與 FinMind 回應同格式：{ msg, status, data } */
    public record DataResponse(String msg, int status, List<Map<String, Object>> data) {
    }

    @GetMapping("/data")
    public DataResponse data(@RequestParam String dataset,
            @RequestParam(name = "data_id", required = false) String dataId,
            @RequestParam(name = "start_date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate start,
            @RequestParam(name = "end_date", required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate end) {
        String id = dataId == null || dataId.isBlank() ? null : dataId.trim();
        if (id != null && !DATA_ID.matcher(id).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "data_id 格式不正確");
        }
        LocalDate to = end == null ? LocalDate.now() : end;
        LocalDate from = start == null ? to : start;
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > MAX_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "日期區間不正確");
        }
        List<Map<String, Object>> rows = switch (dataset) {
            case "TaiwanStockPrice" -> repository.price(require(id), from, to);
            case "TaiwanStockInstitutionalInvestorsBuySell" -> repository.stockInstitutional(require(id), from, to);
            case "TaiwanStockTotalInstitutionalInvestors" -> repository.marketInstitutional(from, to);
            case "TaiwanStockMarginPurchaseShortSale" -> repository.stockMargin(require(id), from, to);
            case "TaiwanStockTotalMarginPurchaseShortSale" -> repository.marketMargin(from, to);
            case "TaiwanStockPER" -> repository.valuation(require(id), from, to);
            case "TaiwanStockShareholding" -> repository.shareholding(require(id), from, to);
            case "TaiwanDailyShortSaleBalances" -> repository.shortBalance(require(id), from, to);
            case "TaiwanStockMonthRevenue" -> repository.revenue(require(id), from, to);
            // 不帶代號 = 全部股票（搜尋選單用），跟 FinMind 的回傳格式一樣
            case "TaiwanStockInfo" -> id == null ? repository.allStockInfo() : repository.stockInfo(id);
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "資料庫沒有這個 dataset：" + dataset);
        };
        return new DataResponse("success", 200, rows);
    }

    private static String require(String id) {
        if (id == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "需要 data_id");
        }
        return id;
    }
}
