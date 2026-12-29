package io.github.rzubala.devtools.mcp.db;

public record ConnectivityStatus(
        String host,
        int port,
        boolean networkReachable,
        Long tcpConnectMs,
        boolean databaseOk,
        String database,
        String user,
        Boolean readOnly,
        String serverVersion,
        String error,
        String hint) {
}
