package io.github.rzubala.devtools.mcp.db;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;

import io.github.rzubala.devtools.mcp.ToolException;
import io.github.rzubala.devtools.mcp.ToolResults;

@Component
public class DatabaseTools {

    private static final int SCHEMA_ROW_LIMIT = 2000;

    private static final String TABLES_SQL = """
            select n.nspname as schema,
                   c.relname as name,
                   case c.relkind when 'r' then 'table' when 'p' then 'partitioned table' when 'v' then 'view'
                                  when 'm' then 'materialized view' when 'f' then 'foreign table' end as type,
                   greatest(c.reltuples, 0)::bigint as estimated_rows,
                   obj_description(c.oid, 'pg_class') as comment
            from pg_class c
            join pg_namespace n on n.oid = c.relnamespace
            where c.relkind in ('r', 'p', 'v', 'm', 'f')
              and n.nspname not in ('pg_catalog', 'information_schema')
              and n.nspname not like 'pg_toast%'
              and (cast(? as text) is null or n.nspname = ?)
            order by 1, 2
            """;

    private static final String COLUMNS_SQL = """
            select n.nspname as schema,
                   a.attname as column,
                   format_type(a.atttypid, a.atttypmod) as type,
                   not a.attnotnull as nullable,
                   pg_get_expr(d.adbin, d.adrelid) as default,
                   col_description(c.oid, a.attnum) as comment
            from pg_attribute a
            join pg_class c on c.oid = a.attrelid
            join pg_namespace n on n.oid = c.relnamespace
            left join pg_attrdef d on d.adrelid = a.attrelid and d.adnum = a.attnum
            where c.relname = ?
              and (cast(? as text) is null or n.nspname = ?)
              and a.attnum > 0 and not a.attisdropped
            order by n.nspname, a.attnum
            """;

    private static final String CONSTRAINTS_SQL = """
            select n.nspname as schema, con.conname as name, pg_get_constraintdef(con.oid) as definition
            from pg_constraint con
            join pg_class c on c.oid = con.conrelid
            join pg_namespace n on n.oid = c.relnamespace
            where c.relname = ?
              and (cast(? as text) is null or n.nspname = ?)
              and con.contype in ('p', 'f', 'u', 'c')
            order by n.nspname, con.contype, con.conname
            """;

    private static final String INDEXES_SQL = """
            select schemaname as schema, indexname as name, indexdef as definition
            from pg_indexes
            where tablename = ?
              and (cast(? as text) is null or schemaname = ?)
            order by schemaname, indexname
            """;

    private final PostgresConnector connector;

    public DatabaseTools(PostgresConnector connector) {
        this.connector = connector;
    }

    @McpTool(name = "check_connectivity",
            description = "Checks whether the configured PostgreSQL database is reachable over the network (e.g. whether the VPN is connected) "
                    + "and whether the configured credentials are accepted. Use it when a query fails with a connection error.")
    public CallToolResult checkConnectivityTool() {
        return ToolResults.run(this::checkConnectivity);
    }

    ConnectivityStatus checkConnectivity() {
        PostgresTarget target = connector.target();
        int timeoutMs = (int) connector.properties().connectTimeout().toMillis();
        long tcpStart = System.nanoTime();
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(target.host(), target.port()), timeoutMs);
        } catch (UnknownHostException e) {
            return unreachable(target, "Unknown host " + target.host(),
                    "The host name cannot be resolved. If it is only resolvable inside a VPN, connect the VPN.");
        } catch (IOException e) {
            return unreachable(target, e.getClass().getSimpleName() + ": " + e.getMessage(),
                    "The database host is not reachable. Check that the VPN is connected.");
        }
        long tcpMs = (System.nanoTime() - tcpStart) / 1_000_000;

        try (Connection connection = connector.openReadOnly();
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "select current_database(), current_user, current_setting('transaction_read_only'), version()")) {
            rs.next();
            ConnectivityStatus status = new ConnectivityStatus(target.host(), target.port(), true, tcpMs, true,
                    rs.getString(1), rs.getString(2), "on".equals(rs.getString(3)), rs.getString(4), null, null);
            connection.rollback();
            return status;
        } catch (SQLException e) {
            return new ConnectivityStatus(target.host(), target.port(), true, tcpMs, false, null, null, null, null,
                    sqlError(e), hintFor(e));
        }
    }

    @McpTool(name = "query_database",
            description = "Runs one read-only SQL statement (SELECT, WITH, EXPLAIN, SHOW, TABLE or VALUES) against the configured PostgreSQL "
                    + "database and returns column names and rows as JSON. The session is read-only and has a statement timeout. "
                    + "Results are capped at maxRows; 'truncated' is true when more rows exist, so narrow the query with WHERE, ORDER BY and LIMIT.")
    public CallToolResult queryDatabaseTool(
            @McpToolParam(description = "A single read-only SQL statement") String sql,
            @McpToolParam(required = false, description = "Maximum number of rows to return; defaults to the server limit") Integer maxRows) {
        return ToolResults.run(() -> queryDatabase(sql, maxRows));
    }

    QueryResult queryDatabase(String sql, Integer maxRows) {
        String statement = SqlGuard.validate(sql);
        int serverLimit = connector.properties().maxRows();
        int limit = maxRows == null || maxRows <= 0 ? serverLimit : Math.min(maxRows, serverLimit);
        return execute(statement, List.of(), limit);
    }

    @McpTool(name = "describe_schema",
            description = "Describes the database structure. Without 'table' it lists tables and views (optionally within one schema) with "
                    + "estimated row counts and comments. With 'table' it returns that table's columns, constraints and indexes.")
    public CallToolResult describeSchemaTool(
            @McpToolParam(required = false, description = "Schema name, e.g. public") String schema,
            @McpToolParam(required = false, description = "Table or view name, optionally schema-qualified (schema.table)") String table) {
        return ToolResults.run(() -> describeSchema(schema, table));
    }

    Object describeSchema(String schema, String table) {
        String schemaName = blankToNull(schema);
        String tableName = blankToNull(table);
        if (tableName == null) {
            return execute(TABLES_SQL, Arrays.asList(schemaName, schemaName), SCHEMA_ROW_LIMIT);
        }
        if (schemaName == null && tableName.contains(".")) {
            schemaName = tableName.substring(0, tableName.indexOf('.'));
            tableName = tableName.substring(tableName.indexOf('.') + 1);
        }
        List<String> params = Arrays.asList(tableName, schemaName, schemaName);
        try (Connection connection = connector.openReadOnly()) {
            QueryExecutor executor = executor();
            QueryResult columns = executor.run(connection, COLUMNS_SQL, params, SCHEMA_ROW_LIMIT);
            if (columns.rowCount() == 0) {
                throw new ToolException("Table not found: " + (schemaName == null ? "" : schemaName + ".") + tableName);
            }
            QueryResult constraints = executor.run(connection, CONSTRAINTS_SQL, params, SCHEMA_ROW_LIMIT);
            QueryResult indexes = executor.run(connection, INDEXES_SQL, params, SCHEMA_ROW_LIMIT);
            connection.rollback();
            return new TableDescription(columns, constraints, indexes);
        } catch (SQLException e) {
            throw new ToolException(sqlError(e) + hintSuffix(e), e);
        }
    }

    private QueryResult execute(String sql, List<?> params, int limit) {
        try (Connection connection = connector.openReadOnly()) {
            QueryResult result = executor().run(connection, sql, params, limit);
            connection.rollback();
            return result;
        } catch (SQLException e) {
            throw new ToolException(sqlError(e) + hintSuffix(e), e);
        }
    }

    private QueryExecutor executor() {
        return new QueryExecutor(connector.properties().maxCellLength());
    }

    private static ConnectivityStatus unreachable(PostgresTarget target, String error, String hint) {
        return new ConnectivityStatus(target.host(), target.port(), false, null, false, null, null, null, null, error, hint);
    }

    private static String sqlError(SQLException e) {
        List<String> parts = new ArrayList<>();
        if (e.getSQLState() != null) {
            parts.add("[SQLState " + e.getSQLState() + "]");
        }
        parts.add(e.getMessage());
        return String.join(" ", parts);
    }

    private static String hintSuffix(SQLException e) {
        String hint = hintFor(e);
        return hint == null ? "" : " Hint: " + hint;
    }

    private static String hintFor(SQLException e) {
        String state = e.getSQLState();
        if (state == null) {
            return null;
        }
        if (state.startsWith("08")) {
            return "Cannot connect to the database; run check_connectivity (the VPN may be disconnected).";
        }
        if (state.startsWith("28")) {
            return "Authentication failed; check DB_USER and DB_PASSWORD.";
        }
        if ("25006".equals(state)) {
            return "The session is read-only; only queries are allowed.";
        }
        if ("57014".equals(state)) {
            return "The statement timed out; narrow the query or add a LIMIT.";
        }
        if ("3D000".equals(state)) {
            return "The database in DB_URL does not exist.";
        }
        return null;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
