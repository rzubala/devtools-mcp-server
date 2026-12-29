package io.github.rzubala.devtools.mcp.jira;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class IssueKeys {

    private static final Pattern KEY = Pattern.compile("(?<![A-Za-z0-9_])([A-Za-z][A-Za-z0-9_]*-\\d+)(?![A-Za-z0-9_-])");

    private IssueKeys() {
    }

    static String extract(String keyOrUrl) {
        if (keyOrUrl == null || keyOrUrl.isBlank()) {
            throw new JiraException("Issue key or URL is empty");
        }
        String input = keyOrUrl.strip();
        String candidate = null;
        Matcher matcher = KEY.matcher(input);
        while (matcher.find()) {
            candidate = matcher.group(1);
        }
        if (candidate == null) {
            throw new JiraException("No Jira issue key (like ABC-123) found in: " + input);
        }
        return candidate.toUpperCase(Locale.ROOT);
    }
}
