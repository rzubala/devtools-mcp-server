package io.github.rzubala.devtools.mcp.jira;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Component
public class JiraClient {

    private static final int MAX_REDIRECTS = 5;

    private final JiraProperties properties;
    private final HttpClient http;
    private final JsonMapper json = JsonMapper.builder().build();

    public JiraClient(JiraProperties properties) {
        this.properties = properties;
        this.http = HttpClient.newBuilder()
                .connectTimeout(properties.requestTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public JsonNode getJson(String path, Map<String, String> query) {
        URI uri = uri(path, query);
        HttpResponse<byte[]> response = send(uri, true, "application/json");
        try {
            return json.readTree(response.body());
        } catch (JacksonException e) {
            throw new JiraException("Jira returned invalid JSON for " + uri.getPath(), e);
        }
    }

    public byte[] getBytes(String path) {
        URI uri = uri(path, Map.of());
        URI base = URI.create(baseUrl());
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            boolean sameHost = sameOrigin(base, uri);
            HttpResponse<byte[]> response = send(uri, sameHost, "*/*");
            int status = response.statusCode();
            if (status >= 300 && status < 400) {
                String location = response.headers().firstValue("Location")
                        .orElseThrow(() -> new JiraException("Jira redirect without Location header"));
                uri = uri.resolve(location);
                continue;
            }
            return response.body();
        }
        throw new JiraException("Too many redirects while downloading " + path);
    }

    public String browseUrl(String issueKey) {
        return baseUrl() + "/browse/" + issueKey;
    }

    private HttpResponse<byte[]> send(URI uri, boolean authenticate, String accept) {
        HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .timeout(properties.requestTimeout())
                .header("Accept", accept)
                .GET();
        if (authenticate) {
            String credentials = properties.email() + ":" + properties.apiToken();
            request.header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8)));
        }
        HttpResponse<byte[]> response;
        try {
            response = http.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException e) {
            throw new JiraException("Cannot reach Jira at " + uri.getHost() + ": " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new JiraException("Interrupted while calling Jira", e);
        }
        int status = response.statusCode();
        if (status >= 400) {
            throw new JiraException(describeError(status, response.body(), uri));
        }
        return response;
    }

    private String describeError(int status, byte[] body, URI uri) {
        String detail = errorMessages(body);
        String prefix = switch (status) {
            case 401 -> "Jira rejected the credentials (401); check JIRA_EMAIL and JIRA_API_TOKEN";
            case 403 -> "Access denied by Jira (403)";
            case 404 -> "Not found in Jira, or no permission to view it (404): " + uri.getPath();
            case 429 -> "Jira rate limit exceeded (429); try again later";
            default -> "Jira request failed with HTTP " + status + ": " + uri.getPath();
        };
        return detail.isEmpty() ? prefix : prefix + " - " + detail;
    }

    private String errorMessages(byte[] body) {
        if (body == null || body.length == 0) {
            return "";
        }
        try {
            JsonNode node = json.readTree(body);
            List<String> messages = new ArrayList<>();
            node.path("errorMessages").values().forEach(m -> messages.add(m.asString()));
            node.path("errors").properties().forEach(e -> messages.add(e.getKey() + ": " + e.getValue().asString()));
            return String.join("; ", messages);
        } catch (JacksonException e) {
            return "";
        }
    }

    private URI uri(String path, Map<String, String> query) {
        StringBuilder sb = new StringBuilder(baseUrl()).append(path);
        if (!query.isEmpty()) {
            sb.append('?');
            List<String> pairs = new ArrayList<>();
            query.forEach((k, v) -> pairs.add(URLEncoder.encode(k, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(v, StandardCharsets.UTF_8)));
            sb.append(String.join("&", pairs));
        }
        return URI.create(sb.toString());
    }

    private String baseUrl() {
        if (!properties.configured()) {
            throw new JiraException("Jira is not configured: set JIRA_BASE_URL, JIRA_EMAIL and JIRA_API_TOKEN in the server environment");
        }
        String url = properties.baseUrl().strip();
        while (url.endsWith("/")) {
            url = url.substring(0, url.length() - 1);
        }
        return url;
    }

    private static boolean sameOrigin(URI a, URI b) {
        return a.getScheme().equalsIgnoreCase(b.getScheme())
                && a.getHost().equalsIgnoreCase(b.getHost())
                && a.getPort() == b.getPort();
    }
}
