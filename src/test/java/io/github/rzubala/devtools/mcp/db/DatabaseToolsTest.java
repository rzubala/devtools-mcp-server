package io.github.rzubala.devtools.mcp.db;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.ServerSocket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.Duration;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import io.github.rzubala.devtools.mcp.ToolException;

@Testcontainers(disabledWithoutDocker = true)
class DatabaseToolsTest {

    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    @BeforeAll
    static void createSchema() throws Exception {
        try (Connection c = DriverManager.getConnection(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement s = c.createStatement()) {
            s.execute("create table app_log (id serial primary key, level text not null, message text, created timestamp default now())");
            s.execute("comment on table app_log is 'Application log'");
            s.execute("create index app_log_level_idx on app_log(level)");
            s.execute("insert into app_log(level, message) select case when g % 2 = 0 then 'INFO' else 'ERROR' end, 'message ' || g from generate_series(1, 30) g");
            s.execute("insert into app_log(level, message) values ('DEBUG', repeat('x', 100))");
        }
    }

    private static DatabaseTools tools(String url, int maxRows) {
        DatabaseProperties props = new DatabaseProperties(url, POSTGRES.getUsername(), POSTGRES.getPassword(),
                Duration.ofSeconds(2), Duration.ofSeconds(2), maxRows, 20);
        return new DatabaseTools(new PostgresConnector(props));
    }

    private static DatabaseTools tools() {
        return tools(POSTGRES.getJdbcUrl(), 10);
    }

    @Test
    void reportsHealthyConnection() {
        ConnectivityStatus status = tools().checkConnectivity();
        assertThat(status.networkReachable()).isTrue();
        assertThat(status.databaseOk()).isTrue();
        assertThat(status.readOnly()).isTrue();
        assertThat(status.user()).isEqualTo(POSTGRES.getUsername());
    }

    @Test
    void reportsUnreachableHost() throws Exception {
        int freePort;
        try (ServerSocket socket = new ServerSocket(0)) {
            freePort = socket.getLocalPort();
        }
        ConnectivityStatus status = tools("jdbc:postgresql://127.0.0.1:" + freePort + "/test", 10).checkConnectivity();
        assertThat(status.networkReachable()).isFalse();
        assertThat(status.hint()).contains("VPN");
    }

    @Test
    void reportsBadCredentials() {
        DatabaseProperties props = new DatabaseProperties(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), "wrong",
                Duration.ofSeconds(2), Duration.ofSeconds(2), 10, 20);
        ConnectivityStatus status = new DatabaseTools(new PostgresConnector(props)).checkConnectivity();
        assertThat(status.networkReachable()).isTrue();
        assertThat(status.databaseOk()).isFalse();
        assertThat(status.hint()).contains("DB_PASSWORD");
        assertThat(status.error()).doesNotContain("wrong");
    }

    @Test
    void runsQueryAndCapsRows() {
        QueryResult result = tools().queryDatabase("select id, level from app_log order by id", null);
        assertThat(result.columns()).containsExactly("id", "level");
        assertThat(result.rowCount()).isEqualTo(10);
        assertThat(result.truncated()).isTrue();
        assertThat(result.rows().get(0)).containsExactly(1, "ERROR");
    }

    @Test
    void honoursSmallerRequestedLimit() {
        QueryResult result = tools().queryDatabase("select id from app_log where level = 'INFO'", 3);
        assertThat(result.rowCount()).isEqualTo(3);
        assertThat(result.truncated()).isTrue();
    }

    @Test
    void doesNotExceedServerLimit() {
        assertThat(tools().queryDatabase("select id from app_log", 1000).rowCount()).isEqualTo(10);
    }

    @Test
    void truncatesLongValues() {
        QueryResult result = tools().queryDatabase("select message from app_log where level = 'DEBUG'", null);
        assertThat((String) result.rows().get(0).get(0)).startsWith("x".repeat(20)).contains("truncated, 100 chars");
    }

    @Test
    void blocksWritesHiddenInCte() {
        assertThatThrownBy(() -> tools().queryDatabase("with d as (delete from app_log returning *) select count(*) from d", null))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("25006");
        assertThat(tools().queryDatabase("select count(*) from app_log", null).rows().get(0).get(0)).isEqualTo(31L);
    }

    @Test
    void blocksWriteStatements() {
        assertThatThrownBy(() -> tools().queryDatabase("delete from app_log", null)).isInstanceOf(ToolException.class);
    }

    @Test
    void enforcesStatementTimeout() {
        assertThatThrownBy(() -> tools().queryDatabase("select pg_sleep(5)", null))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("57014");
    }

    @Test
    void reportsSqlErrors() {
        assertThatThrownBy(() -> tools().queryDatabase("select * from missing_table", null))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("42P01");
    }

    @Test
    void listsTables() {
        QueryResult tables = (QueryResult) tools().describeSchema("public", null);
        assertThat(tables.columns()).contains("schema", "name", "type", "comment");
        assertThat(tables.rows()).anySatisfy(row -> assertThat(row).contains("app_log", "table", "Application log"));
    }

    @Test
    void describesTable() {
        TableDescription table = (TableDescription) tools().describeSchema(null, "public.app_log");
        assertThat(table.columns().rows()).extracting(row -> row.get(1)).containsExactly("id", "level", "message", "created");
        assertThat(table.constraints().rows()).anySatisfy(row -> assertThat((String) row.get(2)).startsWith("PRIMARY KEY"));
        assertThat(table.indexes().rows()).extracting(row -> row.get(1)).contains("app_log_level_idx");
    }

    @Test
    void reportsMissingTable() {
        assertThatThrownBy(() -> tools().describeSchema(null, "nope")).isInstanceOf(ToolException.class).hasMessageContaining("not found");
    }

    @Test
    void requiresConfiguration() {
        assertThatThrownBy(() -> tools("", 10).queryDatabase("select 1", null))
                .isInstanceOf(ToolException.class)
                .hasMessageContaining("DB_URL");
    }
}
