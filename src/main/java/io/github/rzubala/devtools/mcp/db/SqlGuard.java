package io.github.rzubala.devtools.mcp.db;

import java.util.Locale;
import java.util.Set;

import io.github.rzubala.devtools.mcp.ToolException;

final class SqlGuard {

    private static final Set<String> ALLOWED_FIRST_KEYWORDS = Set.of("SELECT", "WITH", "EXPLAIN", "SHOW", "TABLE", "VALUES");

    private SqlGuard() {
    }

    static String validate(String sql) {
        if (sql == null || sql.isBlank()) {
            throw new ToolException("SQL statement is empty");
        }
        String code = stripCommentsAndLiterals(sql).strip();
        while (code.endsWith(";")) {
            code = code.substring(0, code.length() - 1).strip();
        }
        if (code.isEmpty()) {
            throw new ToolException("SQL statement is empty");
        }
        if (code.indexOf(';') >= 0) {
            throw new ToolException("Only a single SQL statement is allowed");
        }
        String firstKeyword = code.replaceFirst("^[\\s(]+", "").split("[\\s(]+", 2)[0].toUpperCase(Locale.ROOT);
        if (!ALLOWED_FIRST_KEYWORDS.contains(firstKeyword)) {
            throw new ToolException("Only read-only statements are allowed (" + String.join(", ", ALLOWED_FIRST_KEYWORDS.stream().sorted().toList()) + "), got: " + firstKeyword);
        }
        String trimmed = sql.strip();
        while (trimmed.endsWith(";")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).strip();
        }
        return trimmed;
    }

    static String stripCommentsAndLiterals(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        int i = 0;
        int n = sql.length();
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int eol = sql.indexOf('\n', i);
                i = eol < 0 ? n : eol;
                out.append(' ');
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int depth = 1;
                i += 2;
                while (i < n && depth > 0) {
                    if (sql.startsWith("/*", i)) {
                        depth++;
                        i += 2;
                    } else if (sql.startsWith("*/", i)) {
                        depth--;
                        i += 2;
                    } else {
                        i++;
                    }
                }
                out.append(' ');
            } else if (c == '\'' || c == '"') {
                i = skipQuoted(sql, i, c);
                out.append(c == '\'' ? "''" : "\"\"");
            } else if (c == '$') {
                int tagEnd = dollarTagEnd(sql, i);
                if (tagEnd > 0) {
                    String tag = sql.substring(i, tagEnd + 1);
                    int close = sql.indexOf(tag, tagEnd + 1);
                    i = close < 0 ? n : close + tag.length();
                    out.append("''");
                } else {
                    out.append(c);
                    i++;
                }
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static int skipQuoted(String sql, int start, char quote) {
        int i = start + 1;
        while (i < sql.length()) {
            if (sql.charAt(i) == quote) {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return sql.length();
    }

    private static int dollarTagEnd(String sql, int start) {
        if (start > 0 && Character.isLetterOrDigit(sql.charAt(start - 1))) {
            return -1;
        }
        int i = start + 1;
        while (i < sql.length()) {
            char c = sql.charAt(i);
            if (c == '$') {
                return i;
            }
            if (!(Character.isLetterOrDigit(c) || c == '_') || (i == start + 1 && Character.isDigit(c))) {
                return -1;
            }
            i++;
        }
        return -1;
    }
}
