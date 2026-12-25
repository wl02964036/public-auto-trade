package com.autotrade.controller;

import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.autotrade.dto.HealthResponse;

@RestController
@RequestMapping("/api")
public class HealthController {

    private final String applicationName;
    private final String version;

    public HealthController(
            @Value("${spring.application.name}") String applicationName,
            @Value("${app.version:dev}") String version) {
        this.applicationName = applicationName;
        this.version = version;
    }

    @GetMapping("/health")
    public HealthResponse health() {
        return new HealthResponse("UP", applicationName, version, "後端服務運作正常", Instant.now());
    }
}
