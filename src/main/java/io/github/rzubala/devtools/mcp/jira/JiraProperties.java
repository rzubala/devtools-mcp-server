package io.github.rzubala.devtools.mcp.jira;

import java.nio.file.Path;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("devtools.jira")
public record JiraProperties(
        String baseUrl,
        String email,
        String apiToken,
        Path downloadDir,
        Duration requestTimeout,
        int maxComments,
        long maxInlineBytes,
        int maxInlineTextChars) {

    public boolean configured() {
        return hasText(baseUrl) && hasText(email) && hasText(apiToken);
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
