package com.autotrade.events;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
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

/** 市場大事（管理員專用）：手動記、請 AI 查、確認、修改、刪除 */
@RestController
@RequestMapping("/api/admin/market-notes")
public class AdminMarketNoteController {

    private final MarketNoteService notes;

    public AdminMarketNoteController(MarketNoteService notes) {
        this.notes = notes;
    }

    public record Research(String query) {
    }

    @GetMapping
    public List<Map<String, Object>> list(@AuthenticationPrincipal Jwt jwt) {
        return notes.list(user(jwt));
    }

    @PostMapping("/research")
    public Map<String, Object> research(@AuthenticationPrincipal Jwt jwt, @RequestBody Research body) {
        return notes.research(user(jwt), jwt.getClaimAsString("email"), body == null ? null : body.query());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Map<String, Object> create(@AuthenticationPrincipal Jwt jwt, @RequestBody MarketNoteService.NoteInput body) {
        return notes.create(user(jwt), body);
    }

    @PutMapping("/{id}")
    public Map<String, Object> update(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
            @RequestBody MarketNoteService.NoteInput body, @RequestParam(defaultValue = "false") boolean confirm) {
        return notes.update(user(jwt), id, body, confirm);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
        notes.delete(user(jwt), id);
    }

    private static long user(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}
