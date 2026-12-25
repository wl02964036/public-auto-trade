package com.autotrade.collect;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 資料庫各資料表的筆數與日期範圍（只有管理員） */
@RestController
@RequestMapping("/api/admin/data-status")
public class AdminDataStatusController {

    private final MarketDataRepository repository;

    public AdminDataStatusController(MarketDataRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<Map<String, Object>> status() {
        return repository.status();
    }
}
