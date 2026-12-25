package com.autotrade.analyst;

import java.util.Map;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI 分析師（管理員專用，規則在 SecurityConfig 的 /api/admin/**）：
 * 資料包用管理員自己的自選股、持股與預算，加上排程用管理員 FinMind token 收集的資料。
 */
@RestController
@RequestMapping("/api/admin/analyst")
public class AdminAnalystController {

    private final DataPackService packs;
    private final ReportService reports;
    private final AnalystRepository repository;
    private final ChatService chat;
    private final SimService sims;
    private final ScorecardService scorecard;

    public AdminAnalystController(DataPackService packs, ReportService reports, AnalystRepository repository,
            ChatService chat, SimService sims, ScorecardService scorecard) {
        this.sims = sims;
        this.scorecard = scorecard;
        this.packs = packs;
        this.reports = reports;
        this.repository = repository;
        this.chat = chat;
    }

    /** AI 成績單：判斷的勝率（依動作、信心、報告種類、月份）與 AI 帳戶跟 0050 的比賽 */
    @GetMapping("/scorecard")
    public Map<String, Object> scorecard(@AuthenticationPrincipal Jwt jwt) {
        Map<String, Object> m = new java.util.LinkedHashMap<>(scorecard.scorecard(Long.parseLong(jwt.getSubject())));
        // 長期評分只給這頁，不放進 scorecard()（週報資料包會讀那個）
        m.put("longTerm", scorecard.longTerm());
        return m;
    }

    /** AI 帳戶：現金、持股、每日總資產（對照 0050）、掛單與成交紀錄 */
    @GetMapping("/sim")
    public Map<String, Object> sim(@AuthenticationPrincipal Jwt jwt) {
        java.time.LocalDate d = packs.dataDate();
        // 打開頁面不開戶（開戶在第一次結算：今晚的盤後報告或 AI 帳戶結算排程）
        return sims.snapshotIfOpened(Long.parseLong(jwt.getSubject()),
                d == null ? java.time.LocalDate.now(java.time.ZoneId.of("Asia/Taipei")) : d, 400, 100)
                .map(m -> {
                    Map<String, Object> out = new java.util.LinkedHashMap<>(m);
                    out.put("plans", repository.latestSimPlans());
                    return (Map<String, Object>) out;
                })
                .orElse(Map.of("opened", false));
    }

    /**
     * 「今天」首頁的摘要：大盤、自己的持股（基準日收盤估值）、AI 帳戶。用驗證用的輕量資料包，不建候選股。
     */
    @GetMapping("/overview")
    @SuppressWarnings("unchecked")
    public Map<String, Object> overview(@AuthenticationPrincipal Jwt jwt) {
        Map<String, Object> pack = packs.build(Long.parseLong(jwt.getSubject()), false);
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("dataDate", pack.get("dataDate"));
        out.put("market", pack.get("market"));
        Map<String, Object> portfolio = (Map<String, Object>) pack.get("portfolio");
        if (portfolio != null) {
            Map<String, Object> p = new java.util.LinkedHashMap<>(portfolio);
            p.remove("broker");
            out.put("portfolio", p);
        }
        java.util.List<Map<String, Object>> holdings = new java.util.ArrayList<>();
        for (Map<String, Object> st : (java.util.List<Map<String, Object>>) pack.getOrDefault("stocks",
                java.util.List.of())) {
            if (st.get("holding") instanceof Map<?, ?> h) {
                Map<String, Object> x = new java.util.LinkedHashMap<>();
                x.put("stockId", st.get("stockId"));
                x.put("name", st.get("name"));
                x.put("close", st.get("close"));
                x.put("change", st.get("change"));
                x.put("changePct", st.get("changePct"));
                x.put("shares", h.get("shares"));
                x.put("cost", h.get("cost"));
                x.put("value", h.get("value"));
                x.put("pnl", h.get("pnl"));
                x.put("pnlPct", h.get("pnlPct"));
                holdings.add(x);
            }
        }
        out.put("holdings", holdings);
        Map<String, Object> sim = (Map<String, Object>) pack.get("simAccount");
        if (sim != null && !Boolean.FALSE.equals(sim.get("opened"))) {
            Map<String, Object> x = new java.util.LinkedHashMap<>();
            x.put("total", sim.get("total"));
            x.put("returnPct", sim.get("returnPct"));
            x.put("benchmark", sim.get("benchmark"));
            x.put("openOrders", ((java.util.List<?>) sim.getOrDefault("openOrders", java.util.List.of())).size());
            x.put("holdings", ((java.util.List<?>) sim.getOrDefault("holdings", java.util.List.of())).size());
            out.put("sim", x);
        } else {
            out.put("sim", null);
        }
        return out;
    }

    /** 重設 AI 帳戶（不可逆）：清空後用最新交易日重新開戶 */
    @org.springframework.web.bind.annotation.PostMapping("/sim/reset")
    public Map<String, Object> resetSim(@AuthenticationPrincipal Jwt jwt) {
        long owner = Long.parseLong(jwt.getSubject());
        sims.reset(owner);
        return sim(jwt);
    }

    /** 資料包預覽：AI 會讀到的完全一樣的內容 */
    @GetMapping("/pack")
    public Map<String, Object> pack(@AuthenticationPrincipal Jwt jwt) {
        return packs.build(Long.parseLong(jwt.getSubject()));
    }

    /**
     * 今日推薦：最新一份已發布的報告（內容與判斷）、還在期間內的觀察清單、成績合計、待核准規則數。
     * 還沒有報告時 report 為 null。
     */
    @GetMapping("/today")
    public Map<String, Object> today() {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        Long id = repository.latestPublished();
        out.put("report", id == null ? null : report(id));
        // 上一份報告每檔的判斷（畫面標「跟上一份一樣」，把沒變的收起來）
        out.put("previous", id == null ? Map.of() : repository.previousCalls(id));
        out.put("watching", repository.openCalls(50).stream().filter(c -> "WATCH".equals(c.get("action"))).toList());
        out.put("totals", repository.totals());
        out.put("pendingRules", repository.pendingRules());
        return out;
    }

    /** AI 對話：最近 30 則（舊到新） */
    @GetMapping("/chat")
    public java.util.List<Map<String, Object>> chat(@AuthenticationPrincipal Jwt jwt) {
        return chat.history(Long.parseLong(jwt.getSubject()), 30);
    }

    public record Question(@jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(max = ChatService.MAX_LENGTH) String question) {
    }

    @org.springframework.web.bind.annotation.PostMapping("/chat")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.ACCEPTED)
    public Map<String, Object> ask(@AuthenticationPrincipal Jwt jwt,
            @jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody Question q) {
        return chat.ask(Long.parseLong(jwt.getSubject()), jwt.getClaimAsString("email"), q.question());
    }

    /** 報告列表（新到舊） */
    @GetMapping("/reports")
    public java.util.List<Map<String, Object>> reports() {
        return repository.reports(60);
    }

    /** 一份報告：內容、驗證結果、判斷與對答案 */
    @GetMapping("/reports/{id}")
    public Map<String, Object> report(@org.springframework.web.bind.annotation.PathVariable long id) {
        Map<String, Object> r = repository.report(id);
        if (r == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.NOT_FOUND);
        }
        var parser = org.springframework.boot.json.JsonParserFactory.getJsonParser();
        Map<String, Object> out = new java.util.LinkedHashMap<>(r);
        out.put("content", parser.parseMap((String) r.get("content")));
        out.put("validation", parser.parseList((String) r.get("validation")));
        out.put("calls", repository.calls(id));
        return out;
    }

    /** 手動匯入報告（同排程：先驗證再存） */
    @org.springframework.web.bind.annotation.PostMapping("/reports")
    public ReportService.Stored store(@org.springframework.web.bind.annotation.RequestBody Map<String, Object> body) {
        return reports.store(body);
    }

    /** 筆記本 */
    @GetMapping("/lessons")
    public java.util.List<Map<String, Object>> lessons() {
        return repository.lessons();
    }

    public record Decision(@jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.Pattern(regexp = "APPROVED|REJECTED|RETIRED") String status) {
    }

    /** 核准／駁回規則、封存筆記 */
    @org.springframework.web.bind.annotation.PutMapping("/lessons/{id}")
    public org.springframework.http.ResponseEntity<Void> decide(
            @org.springframework.web.bind.annotation.PathVariable long id,
            @jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody Decision d) {
        if (!repository.decideLesson(id, d.status())) {
            throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.CONFLICT, "狀態不允許這個變更");
        }
        return org.springframework.http.ResponseEntity.noContent().build();
    }
}
