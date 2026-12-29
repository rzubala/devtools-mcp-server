package io.github.rzubala.devtools.mcp.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Properties;

import org.springframework.stereotype.Component;

import io.github.rzubala.devtools.mcp.ToolException;

@Component
public class PostgresConnector {

    private final DatabaseProperties properties;

    public PostgresConnector(DatabaseProperties properties) {
        this.properties = properties;
    }

    public DatabaseProperties properties() {
        return properties;
    }

    public PostgresTarget target() {
        requireConfigured();
        return PostgresTarget.fromJdbcUrl(properties.url());
    }

    public Connection openReadOnly() throws SQLException {
        requireConfigured();
        Properties p = new Properties();
        if (hasText(properties.username())) {
            p.setProperty("user", properties.username());
        }
        if (hasText(properties.password())) {
            p.setProperty("password", properties.password());
        }
        long connectSeconds = Math.max(1, properties.connectTimeout().toSeconds());
        Duration statementTimeout = properties.statementTimeout();
        p.setProperty("ApplicationName", "devtools-mcp-server");
        p.setProperty("connectTimeout", Long.toString(connectSeconds));
        p.setProperty("loginTimeout", Long.toString(connectSeconds));
        p.setProperty("socketTimeout", Long.toString(statementTimeout.toSeconds() + 15));
        p.setProperty("readOnly", "true");
        p.setProperty("readOnlyMode", "always");
        p.setProperty("options", "-c default_transaction_read_only=on -c statement_timeout=" + statementTimeout.toMillis());
        Connection connection = DriverManager.getConnection(properties.url(), p);
        try {
            connection.setAutoCommit(false);
            connection.setReadOnly(true);
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return connection;
    }

    private void requireConfigured() {
        if (!properties.configured()) {
            throw new ToolException("Database is not configured: set DB_URL (and DB_USER, DB_PASSWORD) in the server environment");
        }
    }

    private static boolean hasText(String s) {
        return s != null && !s.isBlank();
    }
}
