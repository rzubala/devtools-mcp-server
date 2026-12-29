package io.github.rzubala.devtools.mcp.jira;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ImageContent;
import io.modelcontextprotocol.spec.McpSchema.TextContent;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

import io.github.rzubala.devtools.mcp.ToolResults;

@Component
public class JiraTools {

    private static final String ISSUE_FIELDS = String.join(",",
            "summary", "status", "issuetype", "priority", "resolution", "assignee", "reporter", "created", "updated",
            "duedate", "labels", "components", "fixVersions", "parent", "subtasks", "issuelinks", "attachment", "description");

    private static final Set<String> INLINE_IMAGE_TYPES = Set.of("image/png", "image/jpeg", "image/gif", "image/webp");

    private static final Set<String> TEXT_TYPES = Set.of("application/json", "application/xml", "application/x-yaml",
            "application/yaml", "application/sql", "application/x-sh", "application/javascript");

    private static final Set<String> TEXT_EXTENSIONS = Set.of("txt", "log", "csv", "tsv", "json", "xml", "yml", "yaml",
            "sql", "md", "properties", "ini", "sh", "html", "htm");

    private static final int COMMENT_PAGE_SIZE = 100;

    private final JiraClient client;
    private final JiraProperties properties;

    public JiraTools(JiraClient client, JiraProperties properties) {
        this.client = client;
        this.properties = properties;
    }

    @McpTool(name = "get_jira_issue",
            description = "Reads a Jira issue: summary, status, people, dates, description, linked issues, sub-tasks, attachments "
                    + "(with ids for get_jira_attachment) and comments, rendered as Markdown. Accepts an issue key (ABC-123) or any Jira URL containing one.")
    public CallToolResult getJiraIssueTool(
            @McpToolParam(description = "Issue key such as ABC-123, or a Jira URL containing the key") String issueKeyOrUrl,
            @McpToolParam(required = false, description = "Include comments; default true") Boolean includeComments) {
        return ToolResults.run(() -> getJiraIssue(issueKeyOrUrl, includeComments));
    }

    String getJiraIssue(String issueKeyOrUrl, Boolean includeComments) {
        String key = IssueKeys.extract(issueKeyOrUrl);
        JsonNode issue = client.getJson("/rest/api/3/issue/" + key, Map.of("fields", ISSUE_FIELDS));
        JsonNode f = issue.path("fields");

        StringBuilder md = new StringBuilder();
        md.append("# ").append(issue.path("key").asString(key)).append(": ").append(text(f.path("summary"))).append("\n\n");

        Map<String, String> meta = new LinkedHashMap<>();
        meta.put("URL", client.browseUrl(key));
        meta.put("Type", text(f.path("issuetype").path("name")));
        meta.put("Status", text(f.path("status").path("name")));
        meta.put("Resolution", text(f.path("resolution").path("name")));
        meta.put("Priority", text(f.path("priority").path("name")));
        meta.put("Assignee", text(f.path("assignee").path("displayName")));
        meta.put("Reporter", text(f.path("reporter").path("displayName")));
        meta.put("Created", date(f.path("created")));
        meta.put("Updated", date(f.path("updated")));
        meta.put("Due", text(f.path("duedate")));
        meta.put("Labels", join(f.path("labels"), null));
        meta.put("Components", join(f.path("components"), "name"));
        meta.put("Fix versions", join(f.path("fixVersions"), "name"));
        if (!f.path("parent").isMissingNode() && !f.path("parent").isNull()) {
            meta.put("Parent", text(f.path("parent").path("key")) + " " + text(f.path("parent").path("fields").path("summary")));
        }
        meta.forEach((k, v) -> {
            if (!v.isBlank()) {
                md.append("- **").append(k).append(":** ").append(v).append('\n');
            }
        });

        md.append("\n## Description\n\n");
        String description = AdfRenderer.render(f.path("description"));
        md.append(description.isEmpty() ? "_No description._" : description).append("\n");

        appendLinks(md, f.path("issuelinks"));
        appendSubtasks(md, f.path("subtasks"));
        appendAttachments(md, f.path("attachment"));

        if (includeComments == null || includeComments) {
            appendComments(md, key);
        }
        return md.toString().stripTrailing() + "\n";
    }

    @McpTool(name = "get_jira_attachment",
            description = "Fetches one Jira attachment by id (ids are listed by get_jira_issue). Images (PNG, JPEG, GIF, WebP) are returned "
                    + "inline so they can be viewed; small text files are returned as text; other files (PDF, Office documents, archives, "
                    + "large files) are saved to the local download directory and the absolute file path is returned so it can be opened from disk.")
    public CallToolResult getJiraAttachment(
            @McpToolParam(description = "Numeric attachment id") String attachmentId,
            @McpToolParam(required = false, description = "Also save the file to the download directory when it is returned inline; default false") Boolean saveToDisk) {
        try {
            String id = attachmentId == null ? "" : attachmentId.strip();
            if (!id.matches("\\d+")) {
                throw new JiraException("Attachment id must be numeric, got: " + attachmentId);
            }
            JsonNode meta = client.getJson("/rest/api/3/attachment/" + id, Map.of());
            String filename = meta.path("filename").asString("attachment-" + id);
            String mimeType = meta.path("mimeType").asString("application/octet-stream").toLowerCase(Locale.ROOT);
            byte[] content = client.getBytes("/rest/api/3/attachment/content/" + id);
            String summary = filename + " (" + mimeType + ", " + humanSize(content.length) + ")";
            boolean save = Boolean.TRUE.equals(saveToDisk);

            CallToolResult.Builder result = CallToolResult.builder();
            if (INLINE_IMAGE_TYPES.contains(mimeType) && content.length <= properties.maxInlineBytes()) {
                result.addContent(new TextContent(summary + (save ? "\nSaved to: " + save(id, filename, content) : "")));
                result.addContent(new ImageContent(null, Base64.getEncoder().encodeToString(content), mimeType));
                return result.build();
            }
            if (isText(mimeType, filename)) {
                String text = new String(content, StandardCharsets.UTF_8);
                boolean truncated = text.length() > properties.maxInlineTextChars();
                StringBuilder sb = new StringBuilder(summary);
                if (save || truncated) {
                    sb.append("\nSaved to: ").append(save(id, filename, content));
                }
                if (truncated) {
                    sb.append("\nShowing the first ").append(properties.maxInlineTextChars()).append(" of ").append(text.length())
                            .append(" characters; read the saved file for the rest.");
                    text = text.substring(0, properties.maxInlineTextChars());
                }
                sb.append("\n\n").append(text);
                return result.addTextContent(sb.toString()).build();
            }
            return result.addTextContent(summary + "\nSaved to: " + save(id, filename, content)).build();
        } catch (JiraException e) {
            return ToolResults.error(e.getMessage());
        }
    }

    private void appendLinks(StringBuilder md, JsonNode links) {
        List<String> lines = new ArrayList<>();
        for (JsonNode link : links.values()) {
            boolean outward = link.has("outwardIssue");
            JsonNode other = outward ? link.path("outwardIssue") : link.path("inwardIssue");
            String relation = text(link.path("type").path(outward ? "outward" : "inward"));
            lines.add("- " + relation + " " + issueLine(other));
        }
        section(md, "Linked issues", lines);
    }

    private void appendSubtasks(StringBuilder md, JsonNode subtasks) {
        List<String> lines = new ArrayList<>();
        for (JsonNode sub : subtasks.values()) {
            lines.add("- " + issueLine(sub));
        }
        section(md, "Sub-tasks", lines);
    }

    private void appendAttachments(StringBuilder md, JsonNode attachments) {
        List<String> lines = new ArrayList<>();
        for (JsonNode a : attachments.values()) {
            lines.add("- id `" + text(a.path("id")) + "`: " + text(a.path("filename")) + " (" + text(a.path("mimeType")) + ", "
                    + humanSize(a.path("size").asLong(0)) + ", " + text(a.path("author").path("displayName")) + ", "
                    + date(a.path("created")) + ")");
        }
        section(md, "Attachments", lines);
    }

    private void appendComments(StringBuilder md, String key) {
        List<JsonNode> comments = new ArrayList<>();
        int total = 0;
        int startAt = 0;
        while (comments.size() < properties.maxComments()) {
            JsonNode page = client.getJson("/rest/api/3/issue/" + key + "/comment", Map.of(
                    "startAt", Integer.toString(startAt),
                    "maxResults", Integer.toString(COMMENT_PAGE_SIZE),
                    "orderBy", "created"));
            total = page.path("total").asInt(0);
            List<JsonNode> batch = new ArrayList<>(page.path("comments").values());
            if (batch.isEmpty()) {
                break;
            }
            for (JsonNode c : batch) {
                if (comments.size() < properties.maxComments()) {
                    comments.add(c);
                }
            }
            startAt += batch.size();
            if (startAt >= total) {
                break;
            }
        }
        md.append("\n## Comments (").append(total).append(")\n");
        if (comments.isEmpty()) {
            md.append("\n_No comments._\n");
            return;
        }
        for (JsonNode c : comments) {
            md.append("\n### ").append(text(c.path("author").path("displayName"))).append(" - ").append(date(c.path("created")));
            String updated = date(c.path("updated"));
            if (!updated.isEmpty() && !updated.equals(date(c.path("created")))) {
                md.append(" (edited ").append(updated).append(")");
            }
            md.append("\n\n").append(AdfRenderer.render(c.path("body"))).append('\n');
        }
        if (total > comments.size()) {
            md.append("\n_").append(total - comments.size()).append(" more comments not shown (limit ").append(properties.maxComments()).append(")._\n");
        }
    }

    private static String issueLine(JsonNode issue) {
        String status = text(issue.path("fields").path("status").path("name"));
        return text(issue.path("key")) + " " + text(issue.path("fields").path("summary")) + (status.isEmpty() ? "" : " [" + status + "]");
    }

    private static void section(StringBuilder md, String title, List<String> lines) {
        if (!lines.isEmpty()) {
            md.append("\n## ").append(title).append("\n\n");
            lines.forEach(l -> md.append(l).append('\n'));
        }
    }

    private Path save(String id, String filename, byte[] content) {
        try {
            Path dir = properties.downloadDir().toAbsolutePath();
            Files.createDirectories(dir);
            Path target = dir.resolve(id + "-" + sanitize(filename)).normalize();
            if (!target.startsWith(dir)) {
                throw new JiraException("Refusing to write outside the download directory: " + filename);
            }
            Files.write(target, content);
            return target;
        } catch (IOException e) {
            throw new JiraException("Cannot save attachment to " + properties.downloadDir() + ": " + e.getMessage(), e);
        }
    }

    static String sanitize(String filename) {
        String name = filename.replaceAll("[^A-Za-z0-9._-]", "_").replaceAll("^[.]+", "");
        if (name.isEmpty()) {
            name = "attachment";
        }
        return name.length() > 150 ? name.substring(name.length() - 150) : name;
    }

    private static boolean isText(String mimeType, String filename) {
        if (mimeType.startsWith("text/") || TEXT_TYPES.contains(mimeType)) {
            return true;
        }
        int dot = filename.lastIndexOf('.');
        return dot >= 0 && TEXT_EXTENSIONS.contains(filename.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    private static String text(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull() || node.isContainer()) {
            return "";
        }
        return node.asString();
    }

    private static String date(JsonNode node) {
        String value = text(node);
        return value.length() >= 16 ? value.substring(0, 16).replace('T', ' ') : value;
    }

    private static String join(JsonNode array, String field) {
        List<String> values = new ArrayList<>();
        for (JsonNode n : array.values()) {
            values.add(text(field == null ? n : n.path(field)));
        }
        return String.join(", ", values);
    }

    static String humanSize(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024));
    }
}
