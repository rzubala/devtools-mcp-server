package io.github.rzubala.devtools.mcp.jira;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JiraToolsTest {

    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};
    private static final String EXPECTED_AUTH = "Basic " + Base64.getEncoder().encodeToString("me@example.com:secret".getBytes(StandardCharsets.UTF_8));

    @TempDir
    Path downloads;

    private HttpServer server;
    private final Map<String, String> authHeaders = new ConcurrentHashMap<>();
    private JiraTools tools;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/rest/api/3/issue/ABC-1", ex -> json(ex, issueJson()));
        server.createContext("/rest/api/3/issue/ABC-1/comment", ex -> json(ex, commentsJson(ex)));
        server.createContext("/rest/api/3/issue/ABC-404", ex -> respond(ex, 404, "application/json",
                "{\"errorMessages\":[\"Issue does not exist or you do not have permission to see it.\"]}".getBytes()));
        server.createContext("/rest/api/3/attachment/100", ex -> json(ex, "{\"id\":\"100\",\"filename\":\"screen.png\",\"mimeType\":\"image/png\",\"size\":7}"));
        server.createContext("/rest/api/3/attachment/200", ex -> json(ex, "{\"id\":\"200\",\"filename\":\"report.pdf\",\"mimeType\":\"application/pdf\",\"size\":4}"));
        server.createContext("/rest/api/3/attachment/300", ex -> json(ex, "{\"id\":\"300\",\"filename\":\"server.log\",\"mimeType\":\"application/octet-stream\",\"size\":30}"));
        server.createContext("/rest/api/3/attachment/content/100", ex -> redirect(ex, "/media/100"));
        server.createContext("/rest/api/3/attachment/content/200", ex -> respond(ex, 200, "application/pdf", "%PDF".getBytes()));
        server.createContext("/rest/api/3/attachment/content/300", ex -> respond(ex, 200, "text/plain", "line 1\nline 2\nline 3 is longer".getBytes()));
        server.createContext("/media/100", ex -> respond(ex, 200, "image/png", PNG));
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/";
        JiraProperties props = new JiraProperties(baseUrl, "me@example.com", "secret", downloads, Duration.ofSeconds(5), 3, 1_000_000, 20);
        tools = new JiraTools(new JiraClient(props), props);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void rendersIssueWithCommentsAndAttachments() {
        String md = tools.getJiraIssue("http://127.0.0.1/browse/abc-1", null);

        assertThat(md).startsWith("# ABC-1: Login fails\n");
        assertThat(md).contains("- **Status:** In Progress", "- **Assignee:** Jane Doe", "- **Labels:** backend, urgent",
                "- **Created:** 2026-01-10 09:15", "- **URL:** http://127.0.0.1:" + server.getAddress().getPort() + "/browse/ABC-1");
        assertThat(md).contains("## Description\n\nUsers see **error 500**.");
        assertThat(md).contains("## Linked issues\n\n- is blocked by ABC-2 Fix auth [Done]");
        assertThat(md).contains("## Attachments\n\n- id `100`: screen.png (image/png, 7 B, Jane Doe, 2026-01-10 09:20)");
        assertThat(md).contains("## Comments (4)", "### John Roe - 2026-01-11 10:00", "comment 1", "comment 3");
        assertThat(md).doesNotContain("comment 4");
        assertThat(md).contains("1 more comments not shown");
        assertThat(authHeaders.get("/rest/api/3/issue/ABC-1")).isEqualTo(EXPECTED_AUTH);
    }

    @Test
    void skipsCommentsWhenAsked() {
        assertThat(tools.getJiraIssue("ABC-1", false)).doesNotContain("## Comments");
    }

    @Test
    void reportsMissingIssue() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> tools.getJiraIssue("ABC-404", false))
                .isInstanceOf(JiraException.class)
                .hasMessageContaining("404")
                .hasMessageContaining("does not exist");
    }

    @Test
    void returnsImageInlineFollowingRedirect() {
        CallToolResult result = tools.getJiraAttachment("100", null);

        assertThat(result.isError()).isNotEqualTo(Boolean.TRUE);
        assertThat(result.content()).hasSize(2);
        assertThat(((TextContent) result.content().get(0)).text()).startsWith("screen.png (image/png, 7 B)");
        ImageContent image = (ImageContent) result.content().get(1);
        assertThat(image.mimeType()).isEqualTo("image/png");
        assertThat(Base64.getDecoder().decode(image.data())).isEqualTo(PNG);
        assertThat(downloads).isEmptyDirectory();
    }

    @Test
    void savesBinaryFilesToDisk() throws IOException {
        CallToolResult result = tools.getJiraAttachment("200", null);

        Path saved = downloads.resolve("200-report.pdf");
        assertThat(((TextContent) result.content().get(0)).text()).contains("Saved to: " + saved);
        assertThat(Files.readAllBytes(saved)).isEqualTo("%PDF".getBytes());
    }

    @Test
    void returnsTruncatedTextAndSavesFullFile() throws IOException {
        CallToolResult result = tools.getJiraAttachment("300", null);

        String text = ((TextContent) result.content().get(0)).text();
        assertThat(text).contains("Showing the first 20 of 30 characters").endsWith("line 1\nline 2\nline 3");
        assertThat(Files.readString(downloads.resolve("300-server.log"))).endsWith("longer");
    }

    @Test
    void rejectsNonNumericAttachmentId() {
        CallToolResult result = tools.getJiraAttachment("../../etc", null);
        assertThat(result.isError()).isTrue();
    }

    @Test
    void reportsMissingConfiguration() {
        JiraProperties empty = new JiraProperties("", "", "", downloads, Duration.ofSeconds(1), 10, 1000, 100);
        JiraTools unconfigured = new JiraTools(new JiraClient(empty), empty);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> unconfigured.getJiraIssue("ABC-1", false))
                .hasMessageContaining("JIRA_BASE_URL");
    }

    @Test
    void sanitizesFileNames() {
        assertThat(JiraTools.sanitize("../../etc/passwd")).isEqualTo("_.._etc_passwd");
        assertThat(JiraTools.sanitize("zrzut ekranu ąę.png")).isEqualTo("zrzut_ekranu___.png");
    }

    private String issueJson() {
        return """
                {"key":"ABC-1","fields":{
                  "summary":"Login fails",
                  "status":{"name":"In Progress"},
                  "issuetype":{"name":"Bug"},
                  "priority":{"name":"High"},
                  "resolution":null,
                  "assignee":{"displayName":"Jane Doe"},
                  "reporter":{"displayName":"John Roe"},
                  "created":"2026-01-10T09:15:00.000+0100",
                  "updated":"2026-01-12T11:00:00.000+0100",
                  "labels":["backend","urgent"],
                  "components":[],
                  "fixVersions":[],
                  "subtasks":[],
                  "issuelinks":[{"type":{"inward":"is blocked by","outward":"blocks"},
                                 "inwardIssue":{"key":"ABC-2","fields":{"summary":"Fix auth","status":{"name":"Done"}}}}],
                  "attachment":[{"id":"100","filename":"screen.png","mimeType":"image/png","size":7,
                                 "author":{"displayName":"Jane Doe"},"created":"2026-01-10T09:20:00.000+0100"}],
                  "description":{"type":"doc","version":1,"content":[{"type":"paragraph","content":[
                    {"type":"text","text":"Users see "},{"type":"text","text":"error 500","marks":[{"type":"strong"}]},{"type":"text","text":"."}]}]}
                }}
                """;
    }

    private String commentsJson(HttpExchange ex) {
        String query = ex.getRequestURI().getQuery();
        int startAt = Integer.parseInt(query.replaceAll(".*startAt=(\\d+).*", "$1"));
        List<String> all = List.of(comment(1), comment(2), comment(3), comment(4));
        List<String> page = all.subList(Math.min(startAt, all.size()), Math.min(startAt + 2, all.size()));
        return "{\"startAt\":" + startAt + ",\"maxResults\":2,\"total\":4,\"comments\":[" + String.join(",", page) + "]}";
    }

    private static String comment(int n) {
        return "{\"author\":{\"displayName\":\"John Roe\"},\"created\":\"2026-01-11T10:00:00.000+0100\",\"updated\":\"2026-01-11T10:00:00.000+0100\","
                + "\"body\":{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\",\"content\":[{\"type\":\"text\",\"text\":\"comment " + n + "\"}]}]}}";
    }

    private void json(HttpExchange ex, String body) throws IOException {
        respond(ex, 200, "application/json", body.getBytes(StandardCharsets.UTF_8));
    }

    private void redirect(HttpExchange ex, String location) throws IOException {
        record(ex);
        ex.getResponseHeaders().add("Location", location);
        ex.sendResponseHeaders(302, -1);
        ex.close();
    }

    private void respond(HttpExchange ex, int status, String contentType, byte[] body) throws IOException {
        record(ex);
        ex.getResponseHeaders().add("Content-Type", contentType);
        ex.sendResponseHeaders(status, body.length);
        ex.getResponseBody().write(body);
        ex.close();
    }

    private void record(HttpExchange ex) {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        authHeaders.put(ex.getRequestURI().getPath(), auth == null ? "" : auth);
    }
}
