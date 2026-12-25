package com.autotrade.mystock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.autotrade.mystock.MyStockModels.Broker;
import com.autotrade.mystock.MyStockModels.Dividend;
import com.autotrade.mystock.MyStockModels.LotKind;
import com.autotrade.mystock.MyStockModels.Side;
import com.autotrade.mystock.MyStockModels.Trade;
import com.autotrade.mystock.MyStockModels.TradeStatus;
import com.autotrade.mystock.MyStockModels.UserStock;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 本人的自選股、持股、交易紀錄、定期定額與券商設定（登入即可，規則在 SecurityConfig 的 /api/**）。
 * 使用者一律取自登入憑證，網址上沒有 user id，不可能讀寫到別人的資料。
 * 只回傳使用者自己填的內容；股票名稱與價格由前端用會員自己的 FinMind token 查。
 */
@RestController
@RequestMapping("/api/me")
public class MyStockController {

    private final MyStockService service;

    public MyStockController(MyStockService service) {
        this.service = service;
    }

    // ---------------------------------------------------------------- 自選股

    @GetMapping("/stocks")
    public List<UserStock> list(@AuthenticationPrincipal Jwt jwt) {
        return service.list(userId(jwt));
    }

    @PutMapping("/stocks/{stockId}")
    public UserStock save(@AuthenticationPrincipal Jwt jwt, @PathVariable String stockId,
            @Valid @RequestBody NoteRequest request) {
        return service.saveStock(userId(jwt), stockId, blankToNull(request.note()));
    }

    @DeleteMapping("/stocks/{stockId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@AuthenticationPrincipal Jwt jwt, @PathVariable String stockId) {
        service.removeStock(userId(jwt), stockId);
    }

    // ---------------------------------------------------------------- 持股

    @PutMapping("/stocks/{stockId}/lots/{kind}")
    public UserStock saveLot(@AuthenticationPrincipal Jwt jwt, @PathVariable String stockId,
            @PathVariable LotKind kind, @Valid @RequestBody LotRequest request) {
        return service.saveLot(userId(jwt), stockId, kind, request.shares(), request.cost());
    }

    @DeleteMapping("/stocks/{stockId}/lots/{kind}")
    public UserStock removeLot(@AuthenticationPrincipal Jwt jwt, @PathVariable String stockId,
            @PathVariable LotKind kind) {
        return service.removeLot(userId(jwt), stockId, kind);
    }

    // ---------------------------------------------------------------- 定期定額

    @PutMapping("/stocks/{stockId}/dca")
    public UserStock savePlan(@AuthenticationPrincipal Jwt jwt, @PathVariable String stockId,
            @Valid @RequestBody PlanRequest request) {
        return service.savePlan(userId(jwt), stockId, request.amount(), request.dayOfMonth());
    }

    @DeleteMapping("/stocks/{stockId}/dca")
    public UserStock removePlan(@AuthenticationPrincipal Jwt jwt, @PathVariable String stockId) {
        return service.removePlan(userId(jwt), stockId);
    }

    // ---------------------------------------------------------------- 交易

    @GetMapping("/trades")
    public List<Trade> trades(@AuthenticationPrincipal Jwt jwt,
            @RequestParam(required = false) String stockId, @RequestParam(defaultValue = "100") int limit) {
        return service.trades(userId(jwt), stockId, limit);
    }

    /** 新增交易；定期定額預填該月已經有了回傳 204（不重複預填） */
    @PostMapping("/trades")
    public ResponseEntity<Trade> addTrade(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody TradeRequest r) {
        Trade t = service.addTrade(userId(jwt), r.stockId(), r.kind(), r.side(), r.tradeDate(), r.shares(),
                r.amount(), r.fee(), r.tax() == null ? 0 : r.tax(),
                r.status() == null ? TradeStatus.CONFIRMED : r.status(), r.planPeriod());
        return t == null ? ResponseEntity.noContent().build() : ResponseEntity.status(HttpStatus.CREATED).body(t);
    }

    @PostMapping("/trades/{id}/confirm")
    public Trade confirm(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
            @Valid @RequestBody ConfirmRequest r) {
        return service.confirm(userId(jwt), id, r.tradeDate(), r.shares(), r.amount(), r.fee());
    }

    @DeleteMapping("/trades/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTrade(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean keepLot) {
        service.deleteTrade(userId(jwt), id, keepLot);
    }

    // ---------------------------------------------------------------- 除權息

    @GetMapping("/dividends")
    public List<Dividend> dividends(@AuthenticationPrincipal Jwt jwt) {
        return service.dividends(userId(jwt));
    }

    /** 新增除權息；預填的同一個除權息日已經有了回傳 204 */
    @PostMapping("/dividends")
    public ResponseEntity<Dividend> addDividend(@AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody DividendRequest r) {
        Dividend d = service.addDividend(userId(jwt), r.stockId(), r.exDate(), r.payDate(), r.sharesHeld(),
                r.cashPerShare(), r.stockPerShare(), r.cashAmount(), r.stockShares(),
                r.lotKind() == null ? LotKind.NORMAL : r.lotKind(),
                r.status() == null ? TradeStatus.CONFIRMED : r.status());
        return d == null ? ResponseEntity.noContent().build() : ResponseEntity.status(HttpStatus.CREATED).body(d);
    }

    @PostMapping("/dividends/{id}/confirm")
    public Dividend confirmDividend(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
            @Valid @RequestBody DividendConfirmRequest r) {
        return service.confirmDividend(userId(jwt), id, r.payDate(), r.cashAmount(), r.stockShares());
    }

    @DeleteMapping("/dividends/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteDividend(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
            @RequestParam(defaultValue = "false") boolean keepLot) {
        service.deleteDividend(userId(jwt), id, keepLot);
    }

    // ---------------------------------------------------------------- 券商設定

    @GetMapping("/broker")
    public Broker broker(@AuthenticationPrincipal Jwt jwt) {
        return service.broker(userId(jwt));
    }

    @PutMapping("/broker")
    public Broker saveBroker(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BrokerRequest r) {
        return service.saveBroker(userId(jwt), r.broker(), r.feeDiscount(), r.minFee());
    }

    // ---------------------------------------------------------------- 預算

    public record Budget(Long amount) {
    }

    @GetMapping("/budget")
    public Budget budget(@AuthenticationPrincipal Jwt jwt) {
        return new Budget(service.budget(userId(jwt)));
    }

    @PutMapping("/budget")
    public Budget saveBudget(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody BudgetRequest r) {
        return new Budget(service.saveBudget(userId(jwt), r.amount()));
    }

    public record BudgetRequest(@NotNull @Min(0) @Max(100_000_000_000L) Long amount) {
    }

    // ---------------------------------------------------------------- 請求格式

    public record NoteRequest(@Size(max = 200) String note) {
    }

    public record LotRequest(@NotNull @Min(1) @Max(1_000_000_000L) Long shares,
            @NotNull @DecimalMin("0") @DecimalMax("100000000000") BigDecimal cost) {
    }

    public record PlanRequest(@NotNull @Min(100) @Max(10_000_000) Integer amount,
            @NotNull @Min(1) @Max(31) Integer dayOfMonth) {
    }

    public record TradeRequest(@NotNull String stockId, @NotNull LotKind kind, @NotNull Side side,
            @NotNull LocalDate tradeDate, @NotNull @Min(1) @Max(1_000_000_000L) Long shares,
            @NotNull @Min(0) @Max(100_000_000_000L) Long amount, @NotNull @Min(0) @Max(100_000_000) Integer fee,
            @Min(0) @Max(100_000_000) Integer tax, TradeStatus status, String planPeriod) {
    }

    public record ConfirmRequest(@NotNull LocalDate tradeDate, @NotNull @Min(1) @Max(1_000_000_000L) Long shares,
            @NotNull @Min(0) @Max(100_000_000_000L) Long amount, @NotNull @Min(0) @Max(100_000_000) Integer fee) {
    }

    public record DividendRequest(@NotNull String stockId, @NotNull LocalDate exDate, LocalDate payDate,
            @NotNull @Min(1) @Max(1_000_000_000L) Long sharesHeld,
            @NotNull @jakarta.validation.constraints.DecimalMin("0") @jakarta.validation.constraints.DecimalMax("10000") BigDecimal cashPerShare,
            @NotNull @jakarta.validation.constraints.DecimalMin("0") @jakarta.validation.constraints.DecimalMax("10") BigDecimal stockPerShare,
            @NotNull @Min(0) @Max(100_000_000_000L) Long cashAmount, @NotNull @Min(0) @Max(1_000_000_000L) Long stockShares,
            LotKind lotKind, TradeStatus status) {
    }

    public record DividendConfirmRequest(LocalDate payDate, @NotNull @Min(0) @Max(100_000_000_000L) Long cashAmount,
            @NotNull @Min(0) @Max(1_000_000_000L) Long stockShares) {
    }

    public record BrokerRequest(@NotNull @Pattern(regexp = "CATHAY|CUSTOM") String broker,
            @NotNull @DecimalMin(value = "0.01") @DecimalMax("1") BigDecimal feeDiscount,
            @NotNull @Min(0) @Max(100) Integer minFee) {
    }

    private static long userId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
