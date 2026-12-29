package io.github.rzubala.devtools.mcp.db;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.postgresql.util.PGobject;

final class QueryExecutor {

    private final int maxCellLength;

    QueryExecutor(int maxCellLength) {
        this.maxCellLength = maxCellLength;
    }

    QueryResult run(Connection connection, String sql, List<?> params, int limit) throws SQLException {
        long start = System.nanoTime();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setMaxRows(limit + 1);
            statement.setFetchSize(Math.min(limit + 1, 500));
            for (int i = 0; i < params.size(); i++) {
                Object param = params.get(i);
                if (param == null || param instanceof String) {
                    statement.setString(i + 1, (String) param);
                } else {
                    statement.setObject(i + 1, param);
                }
            }
            boolean hasResultSet = statement.execute();
            if (!hasResultSet) {
                return new QueryResult(List.of("updateCount"), List.of(List.of(statement.getUpdateCount())), 1, false, elapsedMs(start));
            }
            try (ResultSet rs = statement.getResultSet()) {
                ResultSetMetaData meta = rs.getMetaData();
                int columnCount = meta.getColumnCount();
                List<String> columns = new ArrayList<>(columnCount);
                for (int c = 1; c <= columnCount; c++) {
                    columns.add(meta.getColumnLabel(c));
                }
                List<List<Object>> rows = new ArrayList<>();
                boolean truncated = false;
                while (rs.next()) {
                    if (rows.size() == limit) {
                        truncated = true;
                        break;
                    }
                    List<Object> row = new ArrayList<>(columnCount);
                    for (int c = 1; c <= columnCount; c++) {
                        row.add(toJsonValue(rs.getObject(c)));
                    }
                    rows.add(row);
                }
                return new QueryResult(columns, rows, rows.size(), truncated, elapsedMs(start));
            }
        }
    }

    private Object toJsonValue(Object value) throws SQLException {
        if (value == null || value instanceof Boolean || value instanceof Number) {
            return value;
        }
        if (value instanceof Timestamp ts) {
            return ts.toLocalDateTime().toString();
        }
        if (value instanceof byte[] bytes) {
            return "<" + bytes.length + " bytes>";
        }
        if (value instanceof Array array) {
            Object elements = array.getArray();
            return truncate(elements instanceof Object[] objects ? Arrays.deepToString(objects) : String.valueOf(elements));
        }
        if (value instanceof PGobject pg) {
            return truncate(pg.getValue());
        }
        return truncate(value.toString());
    }

    private String truncate(String s) {
        if (s == null || s.length() <= maxCellLength) {
            return s;
        }
        return s.substring(0, maxCellLength) + "…[truncated, " + s.length() + " chars]";
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
