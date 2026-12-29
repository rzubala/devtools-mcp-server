package io.github.rzubala.devtools.mcp.db;

import java.util.List;

public record QueryResult(List<String> columns, List<List<Object>> rows, int rowCount, boolean truncated, long elapsedMs) {
}
