package com.autotrade.watch;

import java.util.List;
import java.util.regex.Pattern;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.collect.MarketDataRepository;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** 追蹤清單管理（只有管理員，規則在 SecurityConfig 的 /api/admin/**） */
@RestController
@RequestMapping("/api/admin/watchlist")
public class AdminWatchlistController {

    private static final Pattern STOCK_ID = Pattern.compile("[0-9A-Z]{4,6}");

    private final WatchlistRepository repository;
    private final MarketDataRepository marketData;

    public AdminWatchlistController(WatchlistRepository repository, MarketDataRepository marketData) {
        this.repository = repository;
        this.marketData = marketData;
    }

    @GetMapping
    public List<WatchStock> list() {
        return repository.findAll();
    }

    /** 新增前用資料庫的股票清單（參考資料排程從 FinMind 抓的全部上市櫃股票）確認代號存在，不即時呼叫 FinMind */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public WatchStock add(@Valid @RequestBody AddRequest request) {
        String stockId = request.stockId().trim().toUpperCase();
        if (!STOCK_ID.matcher(stockId).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "股票代號格式不正確");
        }
        if (repository.find(stockId).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "已經在追蹤清單中");
        }
        if (marketData.stockInfoCount() < 1000) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "股票清單尚未建立，請先執行一次「參考資料」排程");
        }
        if (!marketData.stockExists(stockId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "查無此代號（股票清單由「參考資料」排程每週更新）");
        }
        repository.insert(stockId, request.tier(), blankToNull(request.note()));
        return repository.find(stockId).orElseThrow();
    }

    @PatchMapping("/{stockId}")
    public WatchStock update(@PathVariable String stockId, @Valid @RequestBody UpdateRequest request) {
        if (!repository.update(stockId, request.tier(), blankToNull(request.note()))) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "不在追蹤清單中");
        }
        return repository.find(stockId).orElseThrow();
    }

    /** 移出追蹤清單（已收集的歷史資料不會刪除） */
    @DeleteMapping("/{stockId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable String stockId) {
        if (!repository.delete(stockId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "不在追蹤清單中");
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public record AddRequest(@NotBlank String stockId, @NotNull WatchTier tier, @Size(max = 500) String note) {
    }

    public record UpdateRequest(@NotNull WatchTier tier, @Size(max = 500) String note) {
    }
}
