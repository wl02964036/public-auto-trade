package com.autotrade.job;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 排程管理 API（只有管理員可以呼叫，規則寫在 SecurityConfig 的 /api/admin/**） */
@RestController
@RequestMapping("/api/admin/jobs")
public class AdminJobController {

    private final JobService jobService;

    public AdminJobController(JobService jobService) {
        this.jobService = jobService;
    }

    @GetMapping
    public List<JobView> list() {
        return jobService.list();
    }

    @GetMapping("/runs")
    public List<JobRunView> runs(@RequestParam(required = false) String jobKey,
            @RequestParam(defaultValue = "50") int limit) {
        return jobService.runs(jobKey, limit);
    }

    @GetMapping("/runs/{id}")
    public JobRunView run(@PathVariable long id) {
        return jobService.run(id);
    }

    /** 立即執行 */
    @PostMapping("/{key}/run")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, Long> runNow(@PathVariable String key, @AuthenticationPrincipal Jwt jwt) {
        return Map.of("runId", jobService.runNow(key, jwt.getClaimAsString("email")));
    }

    /** 修改啟用狀態或排程時間 */
    @PatchMapping("/{key}")
    public JobView update(@PathVariable String key, @RequestBody UpdateJobRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        return jobService.update(key, request.enabled(), request.cron(), jwt.getClaimAsString("email"));
    }

    public record UpdateJobRequest(Boolean enabled, String cron) {
    }
}
