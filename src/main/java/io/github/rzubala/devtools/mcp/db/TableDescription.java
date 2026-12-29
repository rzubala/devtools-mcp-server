package io.github.rzubala.devtools.mcp.db;

public record TableDescription(QueryResult columns, QueryResult constraints, QueryResult indexes) {
}
