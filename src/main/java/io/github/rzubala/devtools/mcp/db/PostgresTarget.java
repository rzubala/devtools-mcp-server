package io.github.rzubala.devtools.mcp.db;

import io.github.rzubala.devtools.mcp.ToolException;

record PostgresTarget(String host, int port) {

    private static final String PREFIX = "jdbc:postgresql:";
    private static final int DEFAULT_PORT = 5432;

    static PostgresTarget fromJdbcUrl(String url) {
        if (url == null || !url.startsWith(PREFIX)) {
            throw new ToolException("DB_URL must be a PostgreSQL JDBC URL (jdbc:postgresql://host:port/database)");
        }
        String rest = url.substring(PREFIX.length());
        if (!rest.startsWith("//")) {
            return new PostgresTarget("localhost", DEFAULT_PORT);
        }
        rest = rest.substring(2);
        int end = firstIndexOf(rest, '/', '?');
        String hosts = end < 0 ? rest : rest.substring(0, end);
        String first = hosts.split(",", 2)[0];
        if (first.isEmpty()) {
            return new PostgresTarget("localhost", DEFAULT_PORT);
        }
        if (first.startsWith("[")) {
            int close = first.indexOf(']');
            String host = first.substring(1, close);
            String portPart = first.substring(close + 1);
            return new PostgresTarget(host, portPart.startsWith(":") ? parsePort(portPart.substring(1)) : DEFAULT_PORT);
        }
        int colon = first.lastIndexOf(':');
        if (colon < 0) {
            return new PostgresTarget(first, DEFAULT_PORT);
        }
        return new PostgresTarget(first.substring(0, colon), parsePort(first.substring(colon + 1)));
    }

    private static int firstIndexOf(String s, char a, char b) {
        int ia = s.indexOf(a);
        int ib = s.indexOf(b);
        if (ia < 0) {
            return ib;
        }
        if (ib < 0) {
            return ia;
        }
        return Math.min(ia, ib);
    }

    private static int parsePort(String port) {
        try {
            return Integer.parseInt(port);
        } catch (NumberFormatException e) {
            throw new ToolException("Invalid port in DB_URL: " + port);
        }
    }
}
