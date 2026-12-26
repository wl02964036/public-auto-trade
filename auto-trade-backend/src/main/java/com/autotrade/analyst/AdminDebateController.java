package com.autotrade.analyst;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** 多空辯論與辯論帳戶（管理員專用） */
@RestController
@RequestMapping("/api/admin/debates")
public class AdminDebateController {

    private final DebateService debates;

    public AdminDebateController(DebateService debates) {
        this.debates = debates;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return debates.list(60);
    }

    @GetMapping("/{id}")
    public Map<String, Object> get(@PathVariable long id) {
        return debates.get(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "找不到這篇辯論"));
    }

    @GetMapping("/account")
    public Map<String, Object> account(@AuthenticationPrincipal Jwt jwt) {
        return debates.account(Long.parseLong(jwt.getSubject()));
    }
}
