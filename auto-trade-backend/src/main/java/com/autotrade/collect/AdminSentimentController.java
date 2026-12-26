package com.autotrade.collect;

import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 市場情緒（管理員專用：小台與外資部位是用管理員 FinMind token 收的） */
@RestController
@RequestMapping("/api/admin/sentiment")
public class AdminSentimentController {

    private final SentimentRepository repository;

    public AdminSentimentController(SentimentRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return repository.latest(60);
    }
}
