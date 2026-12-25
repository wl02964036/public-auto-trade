package com.autotrade.screen;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import com.autotrade.screen.ScreenEngine.Backtest;

/**
 * 選股清單（管理員）：今天的熱門股清單與指標、排序方法的回測。
 * 指標來自管理員帳號收集的 FinMind 資料，所以只給管理員看。
 */
@RestController
@RequestMapping("/api/admin/screen")
public class AdminScreenController {

    private final ScreenService service;

    public AdminScreenController(ScreenService service) {
        this.service = service;
    }

    @GetMapping("/today")
    public ScreenService.Today today() {
        return service.today();
    }

    /** horizon = 持有幾個交易日（5／10／20） */
    @GetMapping("/backtest")
    public Backtest backtest(@RequestParam(defaultValue = "10") int horizon) {
        if (horizon != 5 && horizon != 10 && horizon != 20) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "horizon 只能是 5、10、20");
        }
        return service.backtest(horizon);
    }
}
