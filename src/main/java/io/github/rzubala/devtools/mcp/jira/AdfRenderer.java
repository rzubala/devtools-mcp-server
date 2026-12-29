package io.github.rzubala.devtools.mcp.jira;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import tools.jackson.databind.JsonNode;

final class AdfRenderer {

    private AdfRenderer() {
    }

    static String render(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return "";
        }
        if (node.isString()) {
            return node.stringValue().strip();
        }
        return block(node).replaceAll("\n{3,}", "\n\n").strip();
    }

    private static String blocks(JsonNode parent, String separator) {
        List<String> parts = new ArrayList<>();
        for (JsonNode child : parent.path("content").values()) {
            String rendered = block(child);
            if (!rendered.isBlank()) {
                parts.add(rendered);
            }
        }
        return String.join(separator, parts);
    }

    private static String block(JsonNode node) {
        String type = node.path("type").asString();
        JsonNode attrs = node.path("attrs");
        return switch (type) {
            case "doc", "layoutSection", "layoutColumn", "bodiedExtension" -> blocks(node, "\n\n");
            case "paragraph" -> inline(node);
            case "heading" -> "#".repeat(Math.max(1, Math.min(6, attrs.path("level").asInt(1)))) + " " + inline(node);
            case "bulletList" -> list(node, false);
            case "orderedList" -> list(node, true);
            case "taskList" -> tasks(node);
            case "decisionList" -> prefixLines(blocks(node, "\n"), "- ");
            case "listItem", "taskItem", "decisionItem" -> blocks(node, "\n").isEmpty() ? inline(node) : blocks(node, "\n");
            case "codeBlock" -> "```" + attrs.path("language").asString("") + "\n" + plainText(node) + "\n```";
            case "blockquote" -> prefixLines(blocks(node, "\n\n"), "> ");
            case "panel" -> prefixLines("**" + capitalize(attrs.path("panelType").asString("note")) + ":** " + blocks(node, "\n\n"), "> ");
            case "expand", "nestedExpand" -> "**" + attrs.path("title").asString("Details") + "**\n" + blocks(node, "\n\n");
            case "rule" -> "---";
            case "table" -> table(node);
            case "mediaSingle", "mediaGroup" -> blocks(node, "\n");
            case "media" -> media(node);
            case "blockCard", "embedCard" -> attrs.path("url").asString("");
            case "extension" -> "[extension: " + attrs.path("extensionKey").asString("") + "]";
            default -> node.has("content") ? blocks(node, "\n\n") : inlineNode(node);
        };
    }

    private static String list(JsonNode node, boolean ordered) {
        int number = node.path("attrs").path("order").asInt(1);
        List<String> items = new ArrayList<>();
        for (JsonNode item : node.path("content").values()) {
            String marker = ordered ? (number++) + ". " : "- ";
            items.add(hangingIndent(block(item), marker));
        }
        return String.join("\n", items);
    }

    private static String tasks(JsonNode node) {
        List<String> items = new ArrayList<>();
        for (JsonNode item : node.path("content").values()) {
            if ("taskList".equals(item.path("type").asString())) {
                items.add(prefixLines(tasks(item), "  "));
                continue;
            }
            String marker = "DONE".equals(item.path("attrs").path("state").asString()) ? "- [x] " : "- [ ] ";
            items.add(hangingIndent(block(item), marker));
        }
        return String.join("\n", items);
    }

    private static String table(JsonNode node) {
        List<List<String>> rows = new ArrayList<>();
        for (JsonNode row : node.path("content").values()) {
            List<String> cells = new ArrayList<>();
            for (JsonNode cell : row.path("content").values()) {
                cells.add(blocks(cell, " ").replace("\n", " ").replace("|", "\\|").strip());
            }
            rows.add(cells);
        }
        if (rows.isEmpty()) {
            return "";
        }
        int width = rows.stream().mapToInt(List::size).max().orElse(0);
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < rows.size(); r++) {
            List<String> cells = new ArrayList<>(rows.get(r));
            while (cells.size() < width) {
                cells.add("");
            }
            sb.append("| ").append(String.join(" | ", cells)).append(" |\n");
            if (r == 0) {
                sb.append("|").append(" --- |".repeat(width)).append("\n");
            }
        }
        return sb.toString().stripTrailing();
    }

    private static String inline(JsonNode node) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode child : node.path("content").values()) {
            sb.append(inlineNode(child));
        }
        return sb.toString();
    }

    private static String inlineNode(JsonNode node) {
        String type = node.path("type").asString();
        JsonNode attrs = node.path("attrs");
        return switch (type) {
            case "text" -> marks(node.path("text").asString(""), node.path("marks"));
            case "hardBreak" -> "\n";
            case "mention" -> {
                String text = attrs.path("text").asString("");
                yield text.startsWith("@") ? text : "@" + text;
            }
            case "emoji" -> attrs.path("text").asString(attrs.path("shortName").asString(""));
            case "inlineCard" -> attrs.path("url").asString("");
            case "status" -> "[" + attrs.path("text").asString("") + "]";
            case "date" -> formatTimestamp(attrs.path("timestamp").asString(""));
            case "mediaInline", "media" -> media(node);
            case "placeholder" -> "";
            default -> node.has("content") ? inline(node) : node.path("text").asString("");
        };
    }

    private static String marks(String text, JsonNode marks) {
        String result = text;
        String link = null;
        for (JsonNode mark : marks.values()) {
            switch (mark.path("type").asString()) {
                case "code" -> result = "`" + result + "`";
                case "strong" -> result = "**" + result + "**";
                case "em" -> result = "*" + result + "*";
                case "strike" -> result = "~~" + result + "~~";
                case "link" -> link = mark.path("attrs").path("href").asString(null);
                default -> {
                }
            }
        }
        return link == null || link.equals(text) ? result : "[" + result + "](" + link + ")";
    }

    private static String media(JsonNode node) {
        JsonNode attrs = node.path("attrs");
        String name = attrs.path("alt").asString("");
        if (name.isEmpty()) {
            name = attrs.path("url").asString(attrs.path("id").asString("media"));
        }
        return "[attachment: " + name + "]";
    }

    private static String plainText(JsonNode node) {
        StringBuilder sb = new StringBuilder();
        for (JsonNode child : node.path("content").values()) {
            if ("hardBreak".equals(child.path("type").asString())) {
                sb.append('\n');
            } else {
                sb.append(child.path("text").asString(""));
            }
        }
        return sb.toString();
    }

    private static String hangingIndent(String text, String marker) {
        String indent = " ".repeat(marker.length());
        String[] lines = text.split("\n", -1);
        StringBuilder sb = new StringBuilder(marker).append(lines[0]);
        for (int i = 1; i < lines.length; i++) {
            sb.append('\n').append(lines[i].isEmpty() ? "" : indent + lines[i]);
        }
        return sb.toString();
    }

    private static String prefixLines(String text, String prefix) {
        return String.join("\n", text.lines().map(l -> prefix + l).toList());
    }

    private static String formatTimestamp(String millis) {
        try {
            return Instant.ofEpochMilli(Long.parseLong(millis)).atZone(ZoneOffset.UTC).toLocalDate().toString();
        } catch (NumberFormatException e) {
            return millis;
        }
    }

    private static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
