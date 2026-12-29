package io.github.rzubala.devtools.mcp.db;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("devtools.db")
public record DatabaseProperties(
        String url,
        String username,
        String password,
        Duration connectTimeout,
        Duration statementTimeout,
        int maxRows,
        int maxCellLength) {

    public boolean configured() {
        return url != null && !url.isBlank();
    }
}
