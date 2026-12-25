package com.autotrade.config;

import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 對應 application.yml 的 app.cors.*
 */
@ConfigurationProperties(prefix = "app.cors")
public record CorsProperties(List<String> allowedOrigins) {

    public CorsProperties {
        allowedOrigins = allowedOrigins == null ? List.of() : List.copyOf(allowedOrigins);
    }
}
